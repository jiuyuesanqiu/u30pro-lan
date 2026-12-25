"""Run the actual gateway enrollment parser with fresh client keys and no sockets."""
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path


@unittest.skipUnless(shutil.which("javac") and shutil.which("java"), "host JDK required")
class PairingTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.out = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.out.cleanup)
        root = Path(__file__).resolve().parents[1]
        subprocess.run([
            "javac", "--release", "8", "-d", cls.out.name,
            str(root / "gateway/voice/Pairing.java"),
            str(root / "tests/test_pairing.java"),
        ], check=True, timeout=30)

    def run_case(self, name):
        with tempfile.TemporaryDirectory() as directory:
            subprocess.run(["java", "-ea", "-cp", self.out.name, "one.u30.voice.PairingChecks", name],
                           cwd=directory, check=True, timeout=15)

    def test_enrollment_retry_and_legacy(self):
        self.run_case("enroll")

    def test_invalid_proofs_and_replay(self):
        self.run_case("reject")

    def test_restart_preserves_deadline(self):
        self.run_case("deadline")

    def test_racing_clients(self):
        self.run_case("race")


class StagedInstallTests(unittest.TestCase):
    def test_first_install_guards_and_start(self):
        import base64
        import hashlib
        import os

        device = Path(__file__).resolve().parents[1] / "device"
        with tempfile.TemporaryDirectory() as tmp:
            stage = Path(tmp)
            adb = stage / "test-adb"
            (adb / "magisk").mkdir(parents=True)
            busybox = adb / "magisk/busybox"
            busybox.touch()
            busybox.chmod(0o700)
            for name in ("router.jar sender.apk ims.jar voice-capable.apk env u30-ims.sh "
                         "module.prop key.der cert.der").split():
                (stage / name).write_text(name)
            (stage / "start.sh").write_text("echo started\n")
            (stage / "gateway.properties").write_text("subscriptionId=7\noperator=12345\n")
            (stage / "pairing.sha256").write_bytes(base64.b64encode(os.urandom(32)) + b"\n")
            (stage / "SHA256SUMS").write_text(hashlib.sha256(b"sender.apk").hexdigest() + "  sender.apk\n")
            # Relocate all paths and stub every Android service, including calls to pm.
            mocks = """
id() { echo 0; }
getprop() {
    case "$1" in
        ro.product.model) echo MU5358;;
        ro.build.version.sdk) echo 35;;
        gsm.sim.state) echo LOADED,ABSENT;;
        gsm.sim.operator.numeric) echo 12345,;;
        sys.boot_completed) echo 1;;
        *) exit 1;;
    esac
}
settings() { echo 7; }
timeout() { printf '%s\\n' "mCallState=$CALL_STATE" 'mCallState=0'; }
cmd() {
    case "$*" in
        'package list packages -U'*) echo 'package:one.u30.lan.sender uid:10033';;
        'package list packages -u'*) :;;
        *) exit 1;;
    esac
}
pm() {
    case "$*" in
        'install --user 0 -S 10') [ "$(cat)" = sender.apk ];;
        'grant --user 0 one.u30.lan.sender android.permission.SEND_SMS') :;;
        *) exit 1;;
    esac
}
ip() { echo 'inet 192.168.0.1/24 brd 192.168.0.255 scope global br0'; }
sleep() { exit 1; }
"""
            if not shutil.which("sha256sum"):
                mocks += "sha256sum() { shasum -a 256 \"$@\"; }\n"
            for name in ["install-on-device.sh", "start-lan.sh"]:
                script = (device / name).read_text().replace("/data/adb", "$FAKE_ROOT")
                (stage / name).write_text(mocks + script)

            def run(*args, call_state="0"):
                return subprocess.run(["sh", *args], cwd=stage, timeout=5, capture_output=True,
                                      env=dict(os.environ, FAKE_ROOT=str(adb), CALL_STATE=call_state))

            install = ("install-on-device.sh", "--confirm-fresh-install")
            root = adb / "u30-lan"
            self.assertNotEqual(run("install-on-device.sh").returncode, 0)
            self.assertNotEqual(run(*install, call_state="2").returncode, 0)
            self.assertFalse(root.exists())
            result = run(*install)
            self.assertEqual(result.returncode, 0, (result.stdout, result.stderr))
            self.assertEqual((root / "sender.uid").read_text(), "10033\n")
            self.assertEqual((root / "pairing.sha256").read_bytes(), (stage / "pairing.sha256").read_bytes())
            self.assertFalse((root / "iphone.pin").exists())
            self.assertNotEqual(run(*install).returncode, 0)
            boot = str(adb / "service.d/u30-lan-gateway.sh")
            self.assertEqual(run(boot).stdout, b"")
            (root / "enabled").touch()
            self.assertEqual(run(boot).stdout, b"started\n")
