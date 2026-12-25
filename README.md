# U30 Pro LAN

在局域网内用中兴 U30 Pro（MU5358）的 SIM 卡接打电话、看通话记录、收发短信。手机直连 U30 的 Wi-Fi 热点，无需账号或云服务器。

<img src="docs/screens/ios.png" height="340" alt="iPhone 拨号盘"> <img src="docs/screens/keypad.png" height="340" alt="Android 通话中键盘"> <img src="docs/screens/android.png" height="340" alt="Android 通话记录"> <img src="docs/screens/sms.png" height="340" alt="Android 短信会话">

## 先在手机上打开

[下载预览版](https://github.com/jiuyuesanqiu/u30pro-lan/releases) · [安装网关与排错](docs/INSTALL.md) · [局域网协议](docs/PROTOCOL.md)

打开就是拨号盘。没有 U30 时，点上方的 **连接 U30 Pro → 离线体验**，即可查看示例通话记录和短信。体验模式不会连接网关、拨出电话或发送短信。

**通话时按键**　接通后点「键盘」，即可用 0–9、`*`、`#` 操作语音菜单或拨分机。静音时也可以按键，点「收起」返回通话控制。按键通过语音上行传输，部分运营商可能无法识别。

**发送服务码**　在首页输入运营商提供的单次 USSD 码，点绿色按钮，核对后再确认发送。需要 0.2.2 或更新的网关，可能变更业务或产生费用。[支持范围和网关升级](docs/INSTALL.md#服务码与通话按键)

从源码开始，在 macOS 或 Linux 终端执行以下命令。需要 Git 和 Python 3.9+。

```sh
git clone https://github.com/jiuyuesanqiu/u30pro-lan.git
cd u30pro-lan
```

| 目标 | 准备 | 操作 |
| --- | --- | --- |
| Android 9+ | JDK 17、Android SDK 35 | `./u30 android`，安装 `app/android/out/U30LAN.apk` |
| iPhone 模拟器 | Mac、Xcode 26+、iOS 17+ 模拟器 | `./u30 ios` 自动构建、安装并打开 |
| iPhone 真机 | Mac、Xcode、自己的 Apple 签名 | 打开 [U30LAN.xcodeproj](app/ios/U30LAN.xcodeproj)，选择 Team 和唯一的 Bundle ID，选中手机并运行 |

两端可独立构建。iOS 已包含工程文件，不用先安装 XcodeGen。Android 首次构建会下载并校验扫码库。[构建工具安装说明](docs/INSTALL.md#构建工具)

## 连接自己的 U30 Pro

**实验版。** 仅适用于已取得 Magisk/root 的 MU5358、Android 15、卡槽 0 单 SIM、默认热点 `192.168.0.1/24`。需要运营商提供语音、VoLTE 和短信服务。普通未配置设备不能只靠安装手机 App 开通通话。

1. 备份设备，开启热点，用 USB 连接电脑，授权 ADB 和 root。首次安装需要 Android 构建工具和 ADB，即使用的是 iPhone。
2. 执行 `./u30 setup`。核对检测到的订阅与运营商，确认设备空闲且没有其他网关后输入 `INSTALL`。向导自动签名、生成证书、配置线路、安装网关并生成本地配对页。
3. 手动重启 U30 Pro，手机连接它的 Wi-Fi。网关首次启动后 15 分钟内，点拨号盘上方的 **连接 U30 Pro**，扫码或粘贴配对码。每台网关只绑定一部手机，成功后删除配对页。

首次安装才需要电脑。日常使用保持 App 在前台并允许麦克风和本地网络访问。通话和短信可能产生运营商费用。**不能用于紧急呼叫**，不保证锁屏或后台来电。新组合已做模拟器与离线测试，实机通话、双向音频、短信及重启恢复尚待验证。

## 开发与验证

- [Android 原生客户端](app/android) · [SwiftUI 客户端](app/ios) · [网关](gateway/voice) · [设备配置](device)
- `./u30 gateway` 仅构建设备组件。构建不会连接硬件，CI 不触发真实通话或短信。
- Android 构建后运行 `sh app/android/test.sh` 和 `python3 -m unittest discover -s tests -v`。Mac 上另运行 `sh app/ios/test.sh`，协议互测需要 JDK 17。
- 界面测试使用模拟器。Android 安装后在未配对的空拨号盘运行 `python3 tests/android_ui.py emulator-5554`（替换为实际模拟器序列号）。iOS 在 Xcode 选择 iPhone 模拟器，按 ⌘U。
- [MIT](LICENSE)。Android 扫码使用 [ZXing Core 3.5.3](app/android/assets/NOTICE.txt)（Apache-2.0），配对页使用 [Nayuki QR Code generator 1.8.0](tools/qrcodegen.py)（MIT）。不分发原厂固件或个人密钥。
