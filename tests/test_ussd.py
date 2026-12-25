"""Exercise the real USSD dispatcher and its replay ledger without a radio."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

VOICE = Path(__file__).resolve().parents[1] / "gateway/voice"


class ServiceCodes(unittest.TestCase):
    @unittest.skipUnless(shutil.which("javac") and shutil.which("java"), "host JDK required")
    def test_single_request(self):
        with tempfile.TemporaryDirectory() as d:
            subprocess.run(["javac", "--release", "8", "-d", d, VOICE / "Ussd.java",
                            Path(__file__).with_name("ServiceCodes.java")], check=True, timeout=20)
            subprocess.run(["java", "-ea", "-cp", d, "one.u30.voice.ServiceCodes"],
                           cwd=d, check=True, timeout=12)
