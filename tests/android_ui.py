"""Offline emulator smoke test. Does not install, clear data, pair, or send anything."""
import argparse
import re
import subprocess
import time
from xml.etree import ElementTree

PACKAGE = "org.u30lan.client"


def exercise(serial):
    if not re.fullmatch(r"emulator-\d+", serial):
        raise SystemExit("Choose a dedicated Android emulator, not a phone.")

    def adb(*args):
        return subprocess.check_output(
            ["adb", "-s", serial, *args], timeout=25, stdin=subprocess.DEVNULL
        ).decode("utf-8", errors="replace").strip()

    if adb("shell", "getprop", "ro.kernel.qemu") != "1":
        raise SystemExit("Android emulator required.")

    def screen():
        time.sleep(0.35)
        raw = adb("exec-out", "uiautomator", "dump", "/dev/tty")
        end = "</hierarchy>"
        if end not in raw:
            raise RuntimeError("Cannot read emulator UI")
        xml = raw[raw.index("<hierarchy"):raw.index(end) + len(end)]
        nodes = {}
        for node in ElementTree.fromstring(xml).iter("node"):
            if node.get("package") != PACKAGE:
                continue
            for field in ("text", "content-desc"):
                value = node.get(field)
                if value:
                    nodes[value] = node.get("bounds")
        return nodes

    def tap(nodes, name):
        if name not in nodes:
            raise AssertionError(f"Control not found: {name}")
        x, y, right, bottom = map(int, re.findall(r"\d+", nodes[name]))
        adb("shell", "input", "tap", str((x + right) // 2), str((y + bottom) // 2))

    adb("shell", "am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
    keys = screen()
    if "连接 U30 Pro" not in keys or "删除号码" in keys:
        raise SystemExit("Start on an empty, unpaired dial pad.")
    assert {"通话记录", "拨号", "短信"} <= keys.keys() and "设备" not in keys
    assert set("0123456789*#") <= keys.keys()
    for digit in "*123#5":
        tap(keys, digit)
    tap(screen(), "删除号码")
    entered = screen()
    assert "*123#" in entered and "连接 U30 Pro" in entered
    # Only exercise the unpaired sheet. Do not confirm or submit a request.
    tap(entered, "拨打")
    panel = screen()
    assert {"扫码配对", "手动输入配对码", "离线体验"} <= panel.keys()
    tap(panel, "关闭")
    pad = screen()
    assert "*123#" in pad
    tap(pad, "连接 U30 Pro")
    tap(screen(), "离线体验")
    tap(screen(), "通话记录")
    calls = screen()
    assert {"未接", "全部", "10086", "10010"} <= calls.keys()
    tap(calls, "未接")
    missed = screen()
    assert "10086" in missed and "10010" not in missed
    tap(missed, "10086")
    after_call = screen()
    assert "未接" in after_call and "查询流量" not in after_call
    tap(after_call, "发短信给 10086")
    shortcut = screen()
    assert "查询流量" in shortcut
    tap(shortcut, "返回")
    tap(screen(), "短信")
    tap(screen(), "10086")
    thread = screen()
    assert "查询流量" in thread
    tap(thread, "返回")
    tap(screen(), "拨号")
    tap(screen(), "离线体验")
    tap(screen(), "退出体验")
    assert "连接 U30 Pro" in screen()
    print("Unpaired 12-key pad, service code editing, connection sheet, missed filter and SMS conversation passed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial", help="serial of the dedicated emulator running a fresh build")
    exercise(parser.parse_args().serial)
