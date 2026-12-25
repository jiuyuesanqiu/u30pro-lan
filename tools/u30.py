"""Build local clients and provision a single, explicitly selected USB gateway."""
import argparse
import base64
import hashlib
import io
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import shutil
import subprocess
import sys
import tarfile
import tempfile

from qrcodegen import QrCode

ROOT = Path(__file__).resolve().parents[1]
HOME = Path.home()
DATA = Path(os.environ.get("XDG_DATA_HOME", HOME / ".local/share")).absolute() / "u30lan"
IOS = ROOT / "app/ios"


def run(*cmd, capture=False, **options):
    p = subprocess.run(cmd, check=True, stdout=subprocess.PIPE if capture else None, **options)
    return p.stdout.decode().strip() if capture else None


def require(*tools):
    for tool in tools:
        if not shutil.which(tool):
            sys.exit(f"缺少 {tool}，请参阅 docs/INSTALL.md 安装构建工具。")


def android_tools():
    candidates = [os.getenv("ANDROID_HOME"), os.getenv("ANDROID_SDK_ROOT"),
                  HOME / "Library/Android/sdk", HOME / "Android/Sdk",
                  "/opt/homebrew/share/android-commandlinetools", "/usr/local/share/android-commandlinetools"]
    sdk = next((Path(p).resolve() for p in candidates if p and Path(p).is_dir()), None)
    if not sdk:
        sys.exit("未找到 Android SDK。请先设置 ANDROID_HOME，见 docs/INSTALL.md。")
    os.environ["ANDROID_HOME"] = str(sdk)
    java = os.getenv("JAVA_HOME")
    if not java and sys.platform == "darwin":
        for path in ("/opt/homebrew/opt/openjdk@17", "/usr/local/opt/openjdk@17",
                     "/Applications/Android Studio.app/Contents/jbr/Contents/Home"):
            if Path(path, "bin/javac").is_file():
                java = path
                break
    if java:
        os.environ["JAVA_HOME"] = java
        os.environ["PATH"] = java + "/bin:" + os.environ["PATH"]
    os.environ["PATH"] += ":" + str(sdk / "platform-tools")
    require("javac", "keytool", "openssl", "shasum")
    v = run("javac", "-version", capture=True, stderr=subprocess.STDOUT)
    if not re.search(r"javac (1[7-9]|[2-9]\d)\.", v):
        sys.exit("需要 JDK 17 或更新版本。请设置 JAVA_HOME。")
    if not (sdk / "platforms/android-35/android.jar").is_file() or not (sdk / "build-tools/35.0.0/d8").is_file():
        manager = sdk / "cmdline-tools/latest/bin/sdkmanager"
        if not manager.is_file():
            sys.exit("请在 Android Studio → SDK Manager 安装 Android SDK Platform 35 和 Build Tools 35.0.0。")
        run(manager, "--sdk_root=" + str(sdk), "platforms;android-35", "build-tools;35.0.0")


def ios(build_only):
    if sys.platform != "darwin":
        sys.exit("iOS 构建需要装有 Xcode 的 Mac。")
    if Path("/Applications/Xcode.app").exists():
        os.environ.setdefault("DEVELOPER_DIR", "/Applications/Xcode.app/Contents/Developer")
    require("xcodebuild", "xcrun")
    run("xcodebuild", "-quiet", "-project", "U30LAN.xcodeproj", "-scheme", "U30LAN",
        "-configuration", "Debug", "-destination", "generic/platform=iOS Simulator",
        "-derivedDataPath", ".derived", "CODE_SIGNING_ALLOWED=NO", "build", cwd=IOS)
    app = IOS / ".derived/Build/Products/Debug-iphonesimulator/U30LAN.app"
    if build_only:
        print(app)
        return
    devices = json.loads(run("xcrun", "simctl", "list", "devices", "available", "-j", capture=True))["devices"]
    phones = [d for runtime, group in devices.items()
              if (m := re.search(r"\.iOS-(\d+)", runtime)) and int(m[1]) >= 17
              for d in group if "iPhone" in d.get("deviceTypeIdentifier", "")]
    if not phones:
        sys.exit("已构建。请从 Xcode → Settings → Components 安装 iOS 17 或以上模拟器并创建一台 iPhone。")
    phone = next((p for p in phones if p["state"] == "Booted"), phones[-1])
    udid = phone["udid"]
    run("xcrun", "simctl", "bootstatus", udid, "-b")
    run("xcrun", "simctl", "install", udid, app)
    run("xcrun", "simctl", "launch", "--terminate-running-process", udid, "org.u30lan.client")
    # LaunchServices may not index apps inside Xcode on first use.
    developer = os.getenv("DEVELOPER_DIR") or run("xcode-select", "-p", capture=True)
    hub = Path(developer).parent / "Applications/DeviceHub.app"
    simulator = Path(developer) / "Applications/Simulator.app"
    viewer = [hub] if hub.exists() else [simulator, "--args", "-CurrentDeviceUDID", udid]
    print(f"应用已在 {phone['name']} 启动。")
    if subprocess.run(["open", *viewer]).returncode:
        print("请在 Xcode → Open Developer Tool 中打开 Device Hub 或 Simulator 查看。")


def sign_gateway():
    if os.getenv("SMS_KEYSTORE") or os.getenv("SMS_PASSWORD_FILE"):
        for var in ("SMS_KEYSTORE", "SMS_PASSWORD_FILE"):
            if not os.getenv(var) or not Path(os.environ[var]).is_file():
                sys.exit(f"需要设置有效的 {var}。")
            os.environ[var] = str(Path(os.environ[var]).resolve())
        return
    keys = DATA / "gateway"
    keys.mkdir(parents=True, exist_ok=True, mode=0o700)
    store, password = keys / "signing.p12", keys / "password"
    if not store.exists() and not password.exists():
        with password.open("x") as f:
            f.write(secrets.token_hex(32) + "\n")
        run("keytool", "-genkeypair", "-alias", "u30lan", "-keystore", store, "-storetype", "PKCS12",
            "-storepass:file", password, "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
            "-dname", "CN=U30 LAN Local Gateway")
    if not store.is_file() or not password.is_file():
        sys.exit(f"签名文件不完整，请从备份恢复 {keys}。")
    os.environ.update(SMS_KEYSTORE=str(store), SMS_PASSWORD_FILE=str(password))


def gateway():
    sign_gateway()
    for part in ("gateway/voice", "device/ims", "gateway/voice/sender", "device/overlay"):
        run("sh", part + "/build.sh")


def digest(data):
    return base64.b64encode(hashlib.sha256(data).digest()).decode("ascii")


def pairing_card(directory, cert):
    token = secrets.token_bytes(32)
    code = "u30lan:1:" + digest(cert) + ":" + base64.b64encode(token).decode("ascii")
    qr = QrCode.encode_text(code, QrCode.Ecc.MEDIUM)
    n = qr.get_size()
    path = "".join(f"M{x} {y}h1v1h-1z" for y in range(n) for x in range(n) if qr.get_module(x, y))
    card = directory / "pairing.html"
    with card.open("x", encoding="utf8") as f:
        f.write(f"""<!doctype html><html lang="zh-CN"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'">
<title>配对 U30 Pro</title>
<style>
:root{{color-scheme:light dark;--blue:#0066d6;--secondary:#606067;--field:#f2f2f7}}
@media(prefers-color-scheme:dark){{:root{{--blue:#69b2ff;--secondary:#b8b8c0;--field:#262629}}}}
body{{font:17px/1.55 -apple-system,system-ui,sans-serif;max-width:24rem;margin:4vh auto;padding:1rem;text-align:center}}
h1{{font-size:2rem;letter-spacing:-.04em;margin:.6rem auto}}
svg{{display:block;width:min(100%,340px);height:auto;margin:1.25rem auto;border-radius:16px}}
svg+p{{font-size:15px;color:var(--secondary)}}
summary{{color:var(--blue);cursor:pointer;padding:.5rem}}
code{{display:block;user-select:all;overflow-wrap:anywhere;padding:1rem;background:var(--field);border-radius:14px}}
</style>
<h1>配对 U30 Pro</h1>
<p>重启设备，手机连上它的热点。在拨号盘上方点「连接 U30 Pro」，选择「扫码配对」。</p>
<svg viewBox="-4 -4 {n+8} {n+8}" shape-rendering="crispEdges" xmlns="http://www.w3.org/2000/svg"><rect x="-4" y="-4" width="100%" height="100%" fill="white"/><path d="{path}"/></svg>
<p>仅可绑定一部手机，网关首次启动后 15 分钟内有效。请勿分享，配对成功后删除本文件。</p>
<details><summary>无法扫码？复制配对码</summary><code>{code}</code></details></html>""")
    return digest(token)


def prepare(stage, directory, subscription, operator):
    run("sh", "device/stage.sh", stage, capture=True)
    keys = directory / "identity"
    run("sh", str(ROOT / "device/generate-pairing.sh"), keys, capture=True)
    for name in ("key.der", "cert.der"):
        shutil.move(keys / name, stage / name)
    pending = pairing_card(directory, (stage / "cert.der").read_bytes())
    (stage / "pairing.sha256").write_text(pending + "\n")
    (stage / "gateway.properties").write_text(f"subscriptionId={subscription}\noperator={operator}\n")
    (stage / "gateway.properties.example").unlink()
    sums = [f"{hashlib.sha256(f.read_bytes()).hexdigest()}  {f.name}\n"
            for f in sorted(stage.iterdir()) if f.name != "SHA256SUMS"]
    (stage / "SHA256SUMS").write_text("".join(sums))


def usb(serial, script, payload=None):
    # One explicitly selected target. Binary input uses shell v2 without a PTY.
    return run("adb", "-s", serial, "shell", "-T", "su -c " + shlex.quote("set -eu\n" + script),
               input=payload or b"", capture=True, timeout=120)


def select_usb(serial):
    run("adb", "start-server")
    devices = run("adb", "devices", "-l", capture=True).splitlines()
    candidates = [d.split()[0] for d in devices if re.match(r"^\S+\s+device\s", d)
                  and "usb:" in d and (not serial or d.split()[0] == serial)]
    if len(candidates) == 1:
        return candidates[0]
    # Some platform-tools versions omit the usb: tag. -d only matches USB hardware.
    if not candidates:
        physical = run("adb", "-d", "get-serialno", capture=True)
        if physical and physical != "unknown" and (not serial or physical == serial):
            return physical
    sys.exit("请通过 USB 连接并授权一台 U30 Pro，或用 --serial 指定 USB 设备序列号。")


def probe(serial):
    serial = select_usb(serial)
    result = usb(serial, """
[ "$(id -u)" = 0 ] && [ "$(getprop ro.product.model)" = MU5358 ] &&
[ "$(getprop ro.build.version.sdk)" = 35 ] && [ -x /data/adb/magisk/busybox ] ||
  { echo "需要 MU5358、Android 15、Magisk 和 root 授权" >&2; exit 1; }
[ "$(getprop gsm.sim.state)" = LOADED,ABSENT ] ||
  { echo "仅支持卡槽 0 的单 SIM" >&2; exit 1; }
ip -4 addr show br0 | grep -q 'inet 192[.]168[.]0[.]1/24 ' ||
  { echo "请先开启热点，确认 br0 地址为 192.168.0.1/24" >&2; exit 1; }
for path in /data/adb/u30-lan /data/adb/modules/u30voicecapable /data/adb/modules/u30lanvoicecapable /data/adb/service.d/u30-lan-gateway.sh; do
    [ ! -e "$path" ] || { echo "检测到已有安装，不能覆盖" >&2; exit 1; }
done
settings get global multi_sim_voice_call
getprop gsm.sim.operator.numeric
""")
    match = re.fullmatch(r"([0-9]{1,10})\s+([0-9]{5,6}),", result)
    if not match or int(match[1]) > 2147483647:
        sys.exit("无法确认默认语音订阅或运营商。请核对 SIM 和默认语音卡。")
    return serial, match[1], match[2]


def deploy(serial, stage):
    archive = io.BytesIO()
    with tarfile.open(fileobj=archive, mode="w", format=tarfile.USTAR_FORMAT) as tar:
        for f in sorted(stage.iterdir()):
            tar.add(f, arcname=f.name, recursive=False)
    result = usb(serial, """
umask 077
tmp=$(mktemp -d /data/adb/u30-install.XXXXXXXX)
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
tar xf -
sha256sum -c SHA256SUMS >/dev/null
sh ./install-on-device.sh --confirm-fresh-install
touch /data/adb/u30-lan/enabled
echo U30_INSTALLED
""", archive.getvalue())
    if not result.endswith("U30_INSTALLED"):
        sys.exit("未确认安装完成。请检查设备状态，勿重复覆盖。")


def renewal(serial):
    require("adb")
    serial = select_usb(serial)
    check = """
[ "$(id -u)" = 0 ] && [ "$(getprop ro.product.model)" = MU5358 ] || exit 1
cd /data/adb/u30-lan
[ ! -e iphone.pin ] || { echo "已有绑定，不能通过续期更换手机" >&2; exit 1; }
deadline=$(sed -n '2p' pairing.sha256)
case "$deadline" in ""|*[!0-9]*) exit 1;; esac
[ "$deadline" -le "$(date +%s)000" ] || { echo "配对码尚未过期" >&2; exit 1; }
"""
    cert = base64.b64decode(usb(serial, check + "base64 cert.der"))
    if not cert or input("将为尚未绑定的网关生成新配对码。输入 RENEW 继续：") != "RENEW":
        sys.exit("已取消。")
    folder = DATA / "pairing"
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    private = Path(tempfile.mkdtemp(dir=folder))
    pending = pairing_card(private, cert)
    usb(serial, check + """
umask 077
tmp=$(mktemp .renew.XXXXXXXX)
cat > "$tmp"
mv "$tmp" pairing.sha256
""", (pending + "\n").encode("ascii"))
    print("请手动重启 U30 Pro，使用新配对文件", private / "pairing.html")
    if sys.platform == "darwin":
        run("open", private / "pairing.html")


def setup(serial):
    require("adb")
    serial, sub, operator = probe(serial)
    print(f"MU5358 · Android 15 · 语音订阅 {sub} · 运营商 {operator}")
    print("将首次安装短信服务、语音覆盖和开机网关。请确认当前空闲，已有备份且无其他网关。")
    if input("输入 INSTALL 继续，其他输入取消：") != "INSTALL":
        sys.exit("已取消，未安装。")
    gateway()
    folder = DATA / "pairing"
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    private = Path(tempfile.mkdtemp(dir=folder))
    with tempfile.TemporaryDirectory() as temp:
        stage = Path(temp) / "stage"
        prepare(stage, private, sub, operator)
        card = private / "pairing.html"
        print("配对文件（仅本人保管）", card)
        deploy(serial, stage)
    print("安装完成。请手动重启 U30 Pro，再连接热点并扫码。")
    if sys.platform == "darwin":
        run("open", card)


def main():
    os.umask(0o077)
    os.chdir(ROOT)
    parser = argparse.ArgumentParser(prog="./u30", description="U30 Pro 局域网电话与短信")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("android", help="构建已签名的 Android 客户端 APK")
    apple = commands.add_parser("ios", help="构建并在 iPhone 模拟器打开客户端")
    apple.add_argument("--build-only", action="store_true", help="只构建模拟器应用")
    commands.add_parser("gateway", help="构建设备组件，不连接设备")
    install = commands.add_parser("setup", help="通过 USB 检查并首次安装网关，写入前需确认")
    install.add_argument("--serial", help="ADB USB 序列号")
    renew = commands.add_parser("renew", help="为未绑定的网关更新已过期的配对码")
    renew.add_argument("--serial", help="ADB USB 序列号")
    args = parser.parse_args()
    if args.command == "ios":
        ios(args.build_only)
        return
    if args.command == "renew":
        renewal(args.serial)
        return
    android_tools()
    if args.command == "android":
        require("curl")
        run("sh", "app/android/build.sh")
    elif args.command == "gateway":
        gateway()
    else:
        setup(args.serial)


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as e:
        if e.stdout:
            print(e.stdout.decode(errors="replace"), file=sys.stderr)
        sys.exit(f"{e.cmd[0]} 执行失败（{e.returncode}），请检查上方提示。")
    except (OSError, subprocess.TimeoutExpired, EOFError, KeyboardInterrupt) as e:
        sys.exit(f"操作中止：{e}")
