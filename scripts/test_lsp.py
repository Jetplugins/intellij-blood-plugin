"""Exercise a real Blood stdio server in a disposable workspace."""
import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from shutil import copytree
from threading import Timer


class LanguageServerTest(unittest.TestCase):
    def send(self, method, params, ident=None):
        message = {"jsonrpc": "2.0", "method": method, "params": params}
        if ident is not None:
            message["id"] = ident
        payload = json.dumps(message).encode()
        self.server.stdin.write(b"Content-Length: %d\r\n\r\n" % len(payload) + payload)
        self.server.stdin.flush()

    def receive(self, ident):
        while True:
            header = self.server.stdout.readline()
            self.assertTrue(header, "Blood LSP closed the connection")
            length = int(header.split(b":")[1])
            while self.server.stdout.readline().strip():
                pass
            response = json.loads(self.server.stdout.read(length))
            if response.get("id") == ident:
                self.assertNotIn("error", response)
                return response["result"]

    def test_workspace(self):
        with tempfile.TemporaryDirectory() as directory:
            root = copytree("samples/hello", Path(directory, "sample space")).resolve()
            with subprocess.Popen(["blood", "lsp"], cwd=root, stdin=subprocess.PIPE,
                                  stdout=subprocess.PIPE) as self.server:
                timer = Timer(60, self.server.kill)
                timer.start()
                try:
                    self.send("initialize", {"processId": None, "rootUri": root.as_uri(), "capabilities": {}}, 1)
                    capabilities = self.receive(1)["capabilities"]
                    for feature in ["definitionProvider", "hoverProvider", "documentSymbolProvider"]:
                        self.assertTrue(capabilities[feature])
                    self.send("initialized", {})
                    source = root / "main.blood"
                    doc = {"uri": source.as_uri()}
                    self.send("textDocument/didOpen", {"textDocument": dict(doc, languageId="blood", version=1, text=source.read_text())})
                    self.send("textDocument/documentSymbol", {"textDocument": doc}, 2)
                    self.assertIn("greet", json.dumps(self.receive(2)))
                    self.send("textDocument/definition", {"textDocument": doc, "position": {"line": 7, "character": 31}}, 3)
                    self.assertTrue(self.receive(3))
                    self.send("shutdown", None, 4)
                    self.receive(4)
                    self.send("exit", None)
                    self.assertEqual(self.server.wait(10), 0)
                finally:
                    timer.cancel()
                    if self.server.poll() is None:
                        self.server.kill()


if __name__ == "__main__":
    unittest.main()
