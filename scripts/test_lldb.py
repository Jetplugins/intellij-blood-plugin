"""Test Blood's emitted DWARF and the exact summaries shipped in the plugin."""
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PROGRAM = r'''namespace hello

pub struct Line { qty: u64 }

pub fn Line.total(l: Line) -> u64 { l.qty * 3 }

pub trait Total {
    fn total(l: Self) -> u64
}

impl Total for Line {
    fn total(l: Line) -> u64 { Line.total(l) }
}

pub fn main() needs { std.sys.Stdio } fails { std.sys.IoError } {
    let line = Line { qty: 3 }
    let count = line.total()
    let message = "count $count"
    let long_text = "The quick brown fox jumps over the lazy dog"
    let items = Vec.with_capacity<u64>(7)
    items.push(11)
    items.push(27)
    let opt = Option.Some(12u64)
    let lookup = Map.new<str, u64>()
    std.sys.Stdio.write_out(message)?
    assert items.len() == 2
}
'''


class DebuggerTest(unittest.TestCase):
    def test_summaries(self):
        with tempfile.TemporaryDirectory(prefix="blood debugger ") as temp:
            root = Path(temp)
            shutil.copy(ROOT / "samples/hello/package.blood", root)
            (root / "main.blood").write_text(PROGRAM)
            subprocess.run(["blood", "build", "--dev", "--symbols", "-o", "demo"],
                           cwd=root, check=True, timeout=120)
            script = ROOT / "src/main/resources/blood_lldb.py"
            line = next(i for i, text in enumerate(PROGRAM.splitlines(), 1) if "write_out" in text)
            cmd = ["lldb", "--batch", "-o", f'command script import "{script}"',
                   "-o", f"breakpoint set -f main.blood -l {line}",
                   "-o", "run", "-o", "frame variable -T -D 0", "-o", "thread step-over",
                   "-o", "continue", "./demo"]
            result = subprocess.run(cmd, cwd=root, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                    text=True, timeout=60)
            output = result.stdout
            self.assertEqual(result.returncode, 0, output)
            for expected in ['message = "count 9"', 'long_text = "The quick brown fox jumps over the lazy dog"',
                             "items = [11, 27]  len = 2, cap = 7", "opt = Some(12)",
                             "lookup = len = 0, cap = 0", "stop reason = step over",
                             "exited with status = 0"]:
                self.assertIn(expected, output)


if __name__ == "__main__":
    unittest.main()
