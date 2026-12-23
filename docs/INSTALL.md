# 从源码构建与配置

**实验版本，仅离线构建已验证。** 目标设备是中兴 U30 Pro（MU5358，Android 15，具备可用 Magisk/root 的设备），默认热点 IPv4 地址为 192.168.0.1/24（br0）。目前只对单 SIM 插槽 0、前台 iPhone 客户端和已有实现支持的中国大陆常见号码提供实验性支持。未知固件、其他地区运营商、后台唤醒、紧急呼叫不在验证范围内。

本项目不提供原厂 ROM、刷机镜像或 root 漏洞工具。开始前应从可信设备资料确认自己的固件与 root 方式，备份设备，保持可用的本地管理入口。不要在已有私有网关、相同语音覆盖模块或正在通话的设备上直接覆盖安装。

## 1. 准备构建工具

- JDK 17、Android SDK Platform 35 和 Build Tools 35.0.0。
- Mac、Xcode（包含 iOS SDK）和 XcodeGen；使用自己的 Apple 开发签名。
- OpenSSL、Python 3、ADB（仅用于本地管理设备）。

在仓库根目录：

```sh
export ANDROID_HOME=/path/to/android-sdk
sh gateway/voice/build.sh
sh device/ims/build.sh
python3 -m unittest discover -s tests -v
```

生成或准备自己长期保管的 APK 签名密钥，不要使用 CI 的临时测试密钥作为长期签名，不要将密码写进项目：

```sh
keytool -genkeypair -alias u30lan -keystore /private/path/u30lan.jks -keyalg RSA -keysize 2048 -validity 3650
export SMS_KEYSTORE=/private/path/u30lan.jks
export SMS_PASSWORD_FILE=/private/path/password-file
sh gateway/voice/sender/build.sh
sh device/overlay/build.sh
sh device/stage.sh /absolute/path/to/new-staging
```

密码文件是在本机私有目录自行创建的单行文件，权限 0600。保留签名密钥以支持以后 APK 更新。

## 2. 构建 iPhone 客户端及配对

```sh
cd app/ios
xcodegen generate
open U30LAN.xcodeproj
```

在 Xcode 中选择自己的开发团队（必要时修改 Bundle ID），构建安装至自己的 iPhone。打开 APP 设置，记录“本机配对指纹”。这只是公钥指纹，私钥不会导出，保存在 iOS Keychain。重新安装或改变 Bundle ID 后，如果 Keychain 密钥变化，需要重新配对。

在 Mac 上生成网关专用证书（目录必须尚不存在）：

```sh
sh device/generate-pairing.sh /absolute/private/new-pairing-directory
```

将显示的网关证书 SHA-256 Base64 指纹输入 APP。通过本地可信通道，把 iPhone 公钥指纹以单行文本写入 staging/iphone.pin。把生成的 key.der、cert.der 复制进 staging。网关私钥不可公开、不可复用他人的证书；staging 在宿主机及设备上均需保护。

## 3. 确认设备、SIM 与配置

通过已授权的本地 root 管理通道，在 U30 Pro 执行 `preflight.sh`，检查 MU5358、Android 版本、SIM 状态、运营商数字代码、默认语音订阅 ID 和 br0 地址。必须只有 slot 0 的 SIM 已加载，默认语音订阅必须与其一致。不要打印或上传 IMSI、ICCID 或短信正文。

复制 `gateway.properties.example` 为 staging/gateway.properties，填入实际的 `subscriptionId` 与 `operator`（MCC/MNC 数字代码）。不提供默认值。更换 SIM 后重新核对并更新配置。运营商需要支持当前设备的 IMS/VoLTE 注册，设为开启不等于已经注册。

## 4. 安装设备组件

仅当已确认是新安装、当前无通话、备份完好时进行。通过可信管理通道把 staging 目录传到设备的 root 私有工作目录（权限 0700）。先核对其中的 SHA256SUMS，再以 root 在该目录运行：

```sh
sh ./install-on-device.sh --confirm-fresh-install
```

安装脚本拒绝未知机型、已存在的模块/短信组件、SIM 不匹配或无法确认空闲的设备。它会安装短信辅助 APK、授予 SEND_SMS，记录其 UID，将语音能力覆盖模块和局域网网关文件放到各自目录。网关不会立即启动，也不会发起电话或短信。安装失败不要重复覆盖或清除数据，应检查已完成步骤。

确认此前没有同类网关在运行，设备设置和文件权限无误且空闲后，由设备所有者明确启用网关：

```sh
touch /data/adb/u30-lan/enabled
```

由设备所有者确认并重启设备，让 Magisk 加载资源覆盖。检查设备系统确实识别语音能力、IMS 已注册，然后在热点内测试连接。若设备需要额外恢复高级通话设置，可在核对固件、SIM 和空闲状态后，单独选择执行 `u30-ims.sh`：它必须在 `/data/adb/u30-lan` 有 `enable-ims` 标记才尝试恢复，切勿盲目修改语音设置。可选的开机 IMS 恢复脚本默认未安装为服务。

## 5. 局域网使用

- iPhone 连接 U30 Pro 自身热点；允许 APP 访问本地网络。关闭公网数据并不等于关闭运营商语音网络。
- 确认 APP 已保存网关证书指纹，设备已配置正确的 iPhone 公钥指纹。
- 在 APP 前台观察“已连接 · 空闲”；若无 SIM 或订阅不匹配，则拒绝拨号/发送。
- 按用户实际授权的号码进行测试。禁止使用紧急号码进行试验。
- “已提交运营商”不表示对方已经收到。发送超时或结果不明时先查询记录，不重复发送。

目前仅前台持续连接；iOS 后台会暂停 APP，因此不能保证锁屏来电通知或来电唤醒。呼入状态也可能没有来电号码，结束后再同步通话记录。

## 6. 升级、停用与回退

首次发布前尚未验证自动升级及完整回退流程，不提供自动刷机。升级前核对版本、备份原 JAR/APK、配置、配对文件及发送账本，保持已有 APK 签名，确认设备空闲后由管理员停止网关再替换组件。不要卸载短信 APP 来处理升级错误，避免丢失发送去重账本。

停用：确认空闲，移除 `/data/adb/u30-lan/enabled` 标记，禁用相应 Magisk 模块并移除局域网网关开机脚本，再由设备所有者确认重启。保留设备管理通道和备份；若要改回其他语音设置，按设备确认过的原始配置恢复。不自动删去通话和短信记录。

## 7. 当前验证状态

独立 JAR、短信辅助 APK、IMS 辅助 JAR、语音资源覆盖 APK、iOS 模拟器 SDK 无签名构建及离线模拟测试已通过。尚未在新的设备/APP 组合上完成实机通话、双向音频、短信收发、断网或重启恢复测试；不提供稳定版本下载。
