"""Exercise the LLDB DAP requests behind breakpoints, watches and library stepping."""
import json
from pathlib import Path
from queue import Queue
import shutil
import subprocess
import tempfile
from threading import Thread
import unittest

ROOT = Path(__file__).resolve().parents[1]
MAIN = """namespace hello

pub fn main() {
    let first = twice(2)
    let second = twice(7)
    assert first + second == 18
}
"""
LIB = """namespace hello

pub fn twice(input: u64) -> u64 {
    let doubled = input * 2
    doubled
}
"""


def read_messages(stream, messages):
    while True:
        line = stream.readline()
        if not line:
            messages.put(None)
            return
        if line.startswith(b"Content-Length:"):
            length = int(line.split(b":")[1])
            while stream.readline() not in (b"\r\n", b"\n", b""):
                pass
            messages.put(json.loads(stream.read(length)))


class DebugProtocolTest(unittest.TestCase):
    def request(self, name, **arguments):
        self.seq += 1
        packet = json.dumps(dict(seq=self.seq, command=name, type="request", arguments=arguments)).encode()
        self.process.stdin.write(f"Content-Length: {len(packet)}\r\n\r\n".encode() + packet)
        self.process.stdin.flush()
        return self.seq

    def wait(self, **fields):
        while True:
            match = next((item for item in self.pending if all(item.get(k) == v for k, v in fields.items())), None)
            if match:
                self.pending.remove(match)
                return match
            packet = self.messages.get(timeout=25)
            self.assertIsNotNone(packet, str(self.pending)[-1500:])
            self.pending.append(packet)

    def response(self, seq):
        packet = self.wait(request_seq=seq)
        self.assertTrue(packet["success"], packet)
        return packet.get("body", {})

    def stop(self):
        event = self.wait(event="stopped")["body"]
        frames = self.response(self.request("stackTrace", threadId=event["threadId"]))["stackFrames"]
        return event, frames[0]

    def test_conditional_watch_and_library(self):
        with tempfile.TemporaryDirectory(prefix="blood adapter ") as directory:
            root = Path(directory).resolve()
            shutil.copy(ROOT / "samples/hello/package.blood", root)
            (root / "main.blood").write_text(MAIN)
            library = root / "arithmetic.blood"
            library.write_text(LIB)
            subprocess.run(["blood", "build", "--dev", "--symbols", "-o", "demo"], cwd=root,
                           check=True, timeout=90)
            self.messages, self.pending, self.seq = Queue(), [], 0
            with subprocess.Popen(["xcrun", "lldb-dap"], cwd=root, stdin=subprocess.PIPE,
                                  stdout=subprocess.PIPE) as self.process:
                Thread(target=read_messages, args=(self.process.stdout, self.messages), daemon=True).start()
                try:
                    self.exercise(root, library)
                finally:
                    if self.process.poll() is None:
                        self.request("disconnect", terminateDebuggee=True)
                        try:
                            self.process.wait(timeout=5)
                        except subprocess.TimeoutExpired:
                            self.process.kill()

    def exercise(self, root, library):
        capabilities = self.response(self.request("initialize", adapterID="lldb", pathFormat="path", linesStartAt1=True, columnsStartAt1=True))
        self.assertTrue(capabilities["supportsConditionalBreakpoints"])
        launch = self.request("launch", program=str(root / "demo"), cwd=str(root))
        self.wait(event="initialized")
        points = self.response(self.request("setBreakpoints", source={"path": str(library)},
                                            breakpoints=[dict(line=4, condition="input == 7")]))
        self.assertTrue(points["breakpoints"][0]["verified"], points)
        self.response(self.request("configurationDone"))
        self.response(launch)
        event, frame = self.stop()
        self.assertEqual("breakpoint", event["reason"])
        self.assertEqual(str(library), frame["source"]["path"])
        self.assertEqual(4, frame["line"])
        watched = self.response(self.request("evaluate", frameId=frame["id"], expression="input", context="watch"))
        self.assertEqual("7", watched["result"])
        self.response(self.request("next", threadId=event["threadId"]))
        event, frame = self.stop()
        watched = self.response(self.request("evaluate", frameId=frame["id"], expression="doubled", context="watch"))
        self.assertEqual("14", watched["result"])
        self.response(self.request("stepOut", threadId=event["threadId"]))
        event, frame = self.stop()
        self.assertEqual("main.blood", Path(frame["source"]["path"]).name)
        self.response(self.request("continue", threadId=event["threadId"]))
        self.assertEqual(0, self.wait(event="exited")["body"]["exitCode"])


if __name__ == "__main__":
    unittest.main()
