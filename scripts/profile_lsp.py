"""Measure one isolated Blood LSP process. Run once per workspace size on macOS/Linux."""
import argparse
import json
import os
import resource
import statistics
import subprocess
import sys
import tempfile
from pathlib import Path
from threading import Timer
from time import perf_counter

from test_lsp import LanguageServerTest


def profile(files, edits):
    with tempfile.TemporaryDirectory() as folder:
        root = Path(folder).resolve()
        (root / "package.blood").write_text(
            'Package { name: "catalog", version: "0.1.0", entry: "catalog.main" }\n'
        )
        for i in range(files):
            lines = ["namespace catalog"]
            for j in range(40):
                name = f"rareMatch{j}" if i == 0 and j < 2 else f"compute_{i}_{j}"
                lines.append(f"pub fn {name}(value: u64) -> u64 {{ value + {j} }}")
            (root / f"lib{i}.blood").write_text("\n".join(lines) + "\n")
        main = root / "main.blood"
        original = "namespace catalog\npub fn main() {\n    let value = rareMatch0(42)\n}\n"
        main.write_text(original)
        doc = {"uri": main.as_uri()}
        query = {"textDocument": doc, "position": {"line": 2, "character": 18}}
        rpc = LanguageServerTest()
        start = perf_counter()
        with subprocess.Popen(
            ["blood", "lsp"], cwd=root, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            env={**os.environ, "BLOOD_TOOLCHAIN_AUTO": "0", "BLOOD_OFFLINE": "1"},
        ) as rpc.server:
            timer = Timer(90, rpc.server.kill)
            timer.start()
            try:
                rpc.send("initialize", {"processId": None, "rootUri": root.as_uri(), "capabilities": {}}, 1)
                caps = rpc.receive(1)["capabilities"]
                sync = caps.get("textDocumentSync")
                incremental = (sync.get("change") if isinstance(sync, dict) else sync) == 2
                rpc.send("initialized", {})
                initialized = perf_counter()
                rpc.send("textDocument/didOpen", {"textDocument": dict(
                    doc, languageId="blood", version=1, text=original)})
                latencies = []
                for i in range(edits + 1):
                    begin = perf_counter()
                    if i:
                        change = {"text": original.replace("42", str(42 + i % 2))}
                        if incremental:
                            change["range"] = {"start": {"line": 0, "character": 0},
                                               "end": {"line": 4, "character": 0}}
                        rpc.send("textDocument/didChange", {
                            "textDocument": dict(doc, version=i + 1), "contentChanges": [change]})
                    rpc.send("textDocument/definition", query, i + 2)
                    target = rpc.receive(i + 2)
                    end = perf_counter()
                    if "lib0.blood" not in json.dumps(target):
                        raise RuntimeError(f"Unexpected definition response: {target}")
                    if i == 0:
                        first = end - initialized
                    else:
                        latencies.append(1000 * (end - begin))
                rpc.send("textDocument/didClose", {"textDocument": doc})
                rpc.send("shutdown", None, edits + 3)
                rpc.receive(edits + 3)
                rpc.send("exit", None)
                if rpc.server.wait(10) != 0:
                    raise RuntimeError("Blood LSP did not exit cleanly")
            finally:
                timer.cancel()
                if rpc.server.poll() is None:
                    rpc.server.kill()
        usage = resource.getrusage(resource.RUSAGE_CHILDREN)
        print(json.dumps(dict(
            files=files, edits=edits, initialize_ms=round(1000 * (initialized - start), 2),
            open_definition_ms=round(1000 * first, 2),
            edit_definition_median_ms=round(statistics.median(latencies), 2),
            edit_definition_max_ms=round(max(latencies), 2),
            cpu_ms=round(1000 * (usage.ru_utime + usage.ru_stime), 2),
            peak_rss_mib=round(usage.ru_maxrss / (1048576 if sys.platform == "darwin" else 1024), 2),
        )))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("files", type=int, help="library files, each containing 40 functions")
    parser.add_argument("--edits", type=int, default=20)
    args = parser.parse_args()
    if args.files < 1 or args.edits < 1:
        parser.error("files and edits must be positive")
    profile(args.files, args.edits)
