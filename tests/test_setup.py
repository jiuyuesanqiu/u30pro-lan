"""Exercise the host wizard without connecting to any device."""
import base64
import hashlib
import io
import re
import sys
import tarfile
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import u30


class Wizard(unittest.TestCase):
    @patch("u30.usb")
    @patch("u30.run")
    def test_usb_and_line(self, run, usb):
        run.return_value = "List of devices attached\nusbA device usb:1\nremote:5555 device product:device"
        usb.return_value = "42\n12345,"
        self.assertEqual(u30.probe(None), ("usbA", "42", "12345"))
        for bad in ["-1\n12345,", "42\n12345,12346", "42\nunknown", "42\n12345,\n42"]:
            usb.return_value = bad
            with self.assertRaises(SystemExit):
                u30.probe("usbA")
        run.return_value += "\nusbB device usb:2"
        with self.assertRaises(SystemExit):
            u30.probe(None)

    @patch("u30.gateway")
    @patch("u30.deploy")
    @patch("u30.require")
    @patch("u30.probe", return_value=("test", "42", "12345"))
    @patch("builtins.input", return_value="no")
    def test_cancel(self, _, probe, require, deploy, gateway):
        with self.assertRaises(SystemExit):
            u30.setup(None)
        gateway.assert_not_called()
        deploy.assert_not_called()

    def test_private_card_and_archive(self):
        real = u30.run
        def stage_stub(*cmd, **kwargs):
            if cmd[1] == "device/stage.sh":
                cmd[2].mkdir()
                (cmd[2] / "gateway.properties.example").touch()
            else:
                real(*cmd, **kwargs)
        with tempfile.TemporaryDirectory() as tmp, patch("u30.run", stage_stub), patch("u30.usb") as usb:
            folder = Path(tmp)
            stage = folder / "stage"
            u30.prepare(stage, folder, "7", "12345")
            html = (folder / "pairing.html").read_text()
            code = re.search("<code>([^<]+)</code>", html)[1]
            prefix, version, cert, token = code.split(":")
            self.assertEqual((prefix, version), ("u30lan", "1"))
            self.assertEqual(cert, u30.digest((stage / "cert.der").read_bytes()))
            self.assertEqual(len(base64.b64decode(token)), 32)
            self.assertEqual((stage / "pairing.sha256").read_text().strip(), u30.digest(base64.b64decode(token)))
            self.assertEqual((stage / "gateway.properties").read_text(), "subscriptionId=7\noperator=12345\n")
            usb.return_value = "U30_INSTALLED"
            u30.deploy("test", stage)
            payload = usb.call_args.args[2]
            self.assertNotIn(token.encode(), payload)
            with tarfile.open(fileobj=io.BytesIO(payload)) as archive:
                self.assertNotIn("pairing.html", archive.getnames())
                for line in archive.extractfile("SHA256SUMS").read().splitlines():
                    checksum, name = line.decode().split()
                    self.assertEqual(hashlib.sha256(archive.extractfile(name).read()).hexdigest(), checksum)

    def test_qr_to_gateway(self):
        jar = ROOT / "app/android/out/zxing.jar"
        if not jar.exists():
            self.skipTest("Build ./u30 android to run QR interop")
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            pending = u30.pairing_card(directory, b"test certificate")
            html = (directory / "pairing.html").read_text()
            (directory / "code").write_text(re.search("<code>([^<]+)</code>", html)[1])
            (directory / "pairing.sha256").write_text(pending + "\n")
            n = int(re.search('viewBox="-4 -4 ([0-9]+)', html)[1]) - 8
            pixels = [["0"] * n for _ in range(n)]
            for x, y in re.findall(r"M(\d+) (\d+)h1v1h-1z", html):
                pixels[int(y)][int(x)] = "1"
            (directory / "pixels").write_text("\n".join("".join(row) for row in pixels))
            u30.run("javac", "--release", "8", "-cp", jar, "-d", directory,
                    ROOT / "tests/ClientProof.java", ROOT / "tests/VerifyProof.java",
                    ROOT / "app/android/src/Protocol.java", ROOT / "gateway/voice/Pairing.java")
            for name in ("org.u30lan.client.ClientProof", "one.u30.voice.VerifyProof"):
                u30.run("java", "-ea", "-cp", ".:" + str(jar), name, cwd=directory)
