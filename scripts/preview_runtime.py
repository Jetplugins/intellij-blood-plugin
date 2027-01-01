"""Provision Blood's UI sources and LLVM Wasm linker for the three desktop runners."""
import hashlib
import os
from pathlib import Path
import subprocess
import urllib.request

root = Path(os.environ["RUNNER_TEMP"]) / "blood-ui"
root.mkdir(exist_ok=True)
archive = root / "30.zip"
urllib.request.urlretrieve("https://codeload.github.com/anomalyco/blood/zip/refs/tags/v0.0.30", archive)
with archive.open("rb") as source:
    if hashlib.file_digest(source, "sha256").hexdigest() != "1b5791c3b9250ccbdb58b9088da42429eff1aabea235282da04bb669cad0db5a":
        raise ValueError("Blood UI source checksum mismatch")

# Rust's LLVM distribution includes an LLD 23 wrapper on all three hosts.
subprocess.run(["rustup", "toolchain", "install", "1.100.1", "--profile", "minimal"], check=True)
lib = Path(subprocess.check_output(["rustc", "+1.100.1", "--print", "target-libdir"], text=True).strip())
linker = lib.parent / "bin" / "gcc-ld" / ("wasm-ld.exe" if os.name == "nt" else "wasm-ld")
subprocess.run([linker, "--version"], check=True)
with open(os.environ["GITHUB_ENV"], "a", encoding="utf-8") as env:
    print(f"BLOOD_UI_ARCHIVES={root}", file=env)
    print(f"BLOOD_WASM_LD={linker}", file=env)
