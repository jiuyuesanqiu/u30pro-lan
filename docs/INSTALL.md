# 安装与排错

打开应用就能输入号码。点拨号盘上方的「连接 U30 Pro」→「离线体验」，可以查看示例通话记录和短信。真实通信需要先安装网关并配对。请先确认有设备备份、可信的本地管理入口和恢复方法。

## 构建工具

- **Android 手机端或网关**需要 macOS 或 Linux、Python 3.9+、JDK 17、Android SDK、OpenSSL、curl、shasum。安装 Android Studio 后，在 SDK Manager 选择 Android SDK Platform 35、Build Tools 35.0.0、Platform Tools。若已安装最新 Command-line Tools，构建命令也会尝试用 sdkmanager 安装缺少的平台和构建工具。按提示查看许可。
- **iOS 手机端**只需 Mac、Xcode 26 或更新版本和 iOS 17+。直接打开 `app/ios/U30LAN.xcodeproj`。模拟器无需开发团队，真机需在 Signing & Capabilities 里选择自己的 Team 并设置唯一 Bundle ID。工程由 XcodeGen 生成，仅当修改工程结构时需要在 `app/ios` 运行 `xcodegen generate`。
- **USB 首装**还需 adb、已授权的 root 和支持 Magisk 的 U30 Pro。本仓库不提供 ROM、获取 root 的工具或刷机镜像。

Android SDK 默认查找 `~/Library/Android/sdk`、`~/Android/Sdk` 或常见 Homebrew 安装位置。若安装在别处，请把 `ANDROID_HOME` 设成 SDK 根目录，把 `JAVA_HOME` 设成 JDK 根目录。例如：

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk"
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
```

以下命令在仓库根目录独立执行，按需要选择。

```sh
./u30 android           # 已签名 APK，输出至 app/android/out/U30LAN.apk
./u30 ios               # 在 iPhone 模拟器上启动
./u30 ios --build-only  # 只构建模拟器应用
./u30 gateway           # 只构建网关 JAR、IMS JAR、短信 APK 和语音覆盖 APK
```

Android 9+ 可在手机上打开 APK 安装。已授权 ADB 时也可执行 `adb -s 手机序列号 install -r app/android/out/U30LAN.apk`。APK 要装在手机上。iOS 模拟器包不能装到 iPhone。

**升级前请保留原签名。** Android 预览包使用 CI 临时签名，不同构建无法直接覆盖。已配对的手机请勿直接卸载，卸载会删除本机密钥。自行构建时请沿用原签名，iPhone 同时保留原 Bundle ID。

## 首次安装网关

1. 确认设备为 MU5358、Android 15、已安装 Magisk，卡槽 0 单 SIM，默认语音订阅对应该卡，热点已开启且 br0 地址是 `192.168.0.1/24`。确认无其他语音模块或网关、无通话。请勿在生产线路上直接试装。
2. 使用可信 USB 数据线连接 U30 Pro，允许本机 ADB 与 root。执行 `./u30 setup`，多台 USB 设备时用 `./u30 setup --serial 序列号`。若 ADB 不显示 USB 标记，请只连接一台设备。
3. 核对检测到的语音订阅 ID 和运营商编号。在提示处输入 `INSTALL` 才会构建并写入。安装器复查机型、系统、空闲状态、订阅和已有安装，使用本地生成的网关证书与签名，校验传输文件，安装短信服务并授予 SEND_SMS，安装语音覆盖模块及开机服务，启用下次启动时的网关。不会自动重启、拨号或发短信。
4. 保存终端显示的本机配对页路径。手动重启 U30 Pro，确认热点恢复、系统识别语音能力、IMS 已注册。用手机连接该热点，在拨号盘上方点「连接 U30 Pro」→「扫码配对」，或在电脑上展开配对页的复制选项，粘贴到手机。iPhone 首次使用请允许本地网络访问。扫码需要相机权限，通话需要麦克风。
5. 确认连接成功后，删除电脑上的配对 HTML 文件，勿截图分享。只有持有该二维码并连接热点的人才能进行首次绑定，先完成绑定的手机独占授权。配对码从网关首次启动算起 15 分钟内有效。已过期且尚未绑定时，用同一 USB 管理方式运行 `./u30 renew`，核对设备并输入 `RENEW`，再手动重启、扫码。已绑定的网关拒绝续期。

签名保存在 `${XDG_DATA_HOME:-$HOME/.local/share}/u30lan/` 下的 `android` 和 `gateway` 目录，配对页位于 `pairing` 子目录。请保护并备份签名和密码，避免将它们放入仓库。也可成对提供 `ANDROID_KEYSTORE`、`ANDROID_PASSWORD_FILE` 或 `SMS_KEYSTORE`、`SMS_PASSWORD_FILE` 的绝对路径。密码文件仅限本人读取。CI 预览 APK 使用临时签名，不保证跨版本覆盖安装。正式配对前建议用自己的签名构建并保留。

## 已有设备与旧版客户端

- 已手动配置 `iphone.pin` 的网关仍接受对应手机。手机端手动输入网关证书的 SHA-256 标准 Base64 指纹即可。网关文件名沿用旧版，两端使用相同认证协议。请勿将客户端公钥指纹填入网关证书一栏。
- 在手机上移除设备仅清除本机连接设置。卸载、改变 Bundle ID 或更换手机可能丢失密钥。需要换机时先确认网关空闲，停用并重启，备份配置，在新手机的手动配对界面复制公钥指纹。通过可信 root 通道核对后替换 `/data/adb/u30-lan/iphone.pin`（单行、权限 0600），移除残留的 `pairing.sha256`，恢复启用并重启。原手机将不再能够连接。网关证书指纹可在可信电脑上用 `openssl dgst -sha256 -binary cert.der | openssl base64 -A` 从导出的公开证书计算。不要导出网关私钥。
- 原来的手工安装入口仍保留。构建后执行 `sh device/stage.sh /绝对路径/新目录`，使用 `sh device/generate-pairing.sh /绝对路径/新密钥目录` 生成证书。把 `key.der`、`cert.der`、手机公钥指纹文件 `iphone.pin` 加入私有安装目录。根据 `preflight.sh` 的检查结果填写 `gateway.properties` 中的 `subscriptionId` 和 `operator`。用可信通道传到设备私有目录，核对内容及校验值后以 root 执行 `sh ./install-on-device.sh --confirm-fresh-install`。确认无冲突再创建 `/data/adb/u30-lan/enabled`，手动重启。完成后安全清理临时安装目录。

## 服务码与通话按键

- 通话接通后打开「键盘」拨分机或操作语音菜单，静音不会屏蔽按键。客户端将双音多频信号（DTMF）放进原有通话上行，0.2.1 网关也可使用。只支持带内音频，运营商的语音编码、降噪或只接收带外按键的线路可能影响识别。未接通、离线体验和通话结束后均不会发送按键。
- 首页可编辑 `*` 和 `#`。0.2.2 网关支持一次性 USSD 请求，格式为 `*`、`#` 或 `*#` 开头，后接 2 至 6 位数字，再以 `#` 结束。仅使用自己的运营商确认支持的服务码。点拨号后需再次确认，可能变更业务或产生费用。不能用它代替本机工程指令、PIN 修改、交互式菜单或包含分机的电话号码。
- 服务码由 U30 Pro 的指定 SIM 提交，取决于系统权限、固件及运营商。断线或超时不会自动重试。结果未知时先核实账单或业务状态，避免重复提交。

**从 0.2.1 升级网关**　仅在需要发送服务码时才需要更新设备端。确认设备空闲，按下方「停用和升级」先停用服务并备份。在可信管理环境中校验发布页网关 JAR 的 SHA-256，或用 `./u30 gateway` 自行构建 `gateway/voice/out/router.jar`。仅替换设备上的 `/data/adb/u30-lan/router.jar`，保持 root 属主和 0400 权限。保留原证书、绑定、签名、配置和短信应用，勿重跑首次安装。恢复原 `enabled` 标记，重启后检查连接。如无法恢复，停用后还原备份的 JAR，再启用并重启。

## 常见问题

| 现象 | 处理 |
| --- | --- |
| 模拟器缺失 | 在 Xcode 的 Settings → Components 安装 iOS 运行时，在 [Device Hub](https://developer.apple.com/documentation/xcode/managing-your-simulated-and-physical-devices-in-device-hub/) 或旧版 Devices and Simulators 中创建 iPhone。 |
| 配对失败 | 先确认连的是 U30 自身热点，允许本地网络，手机未切换到其他 Wi-Fi，网关已启动。确认二维码有效且未绑定其他手机。 |
| 已连接，SIM 不可用 | 核对默认语音订阅、卡槽和运营商。换卡后在停用时重新核对网关配置，不会自动切换线路。 |
| 无法拨号或没有声音 | 确认 IMS/VoLTE 注册、麦克风权限、线路和号码。仅支持部分中国大陆手机、固话和服务号码，不能用于紧急呼叫。不要盲目启用 IMS 恢复脚本。 |
| 发送超时或断线 | 先核对短信记录。结果不明时不要重复发送。「已提交运营商」不表示对方已收到。 |
| 后台收不到电话 | 两端仅支持前台使用。离开前台或连接中断可能结束通话，请核对设备状态。 |
| 安装中断 | 请检查已有网关目录、短信应用、语音模块及开机脚本。不要重复覆盖、直接清数据或卸载短信服务。 |

## 停用和升级

确认没有通话或待发送短信。通过受信任的 root 通道移除 `/data/adb/u30-lan/enabled`，手动重启后确认网关已停止。需要回退语音覆盖时，在 Magisk 中禁用 `u30lanvoicecapable` 并重启。保留原始备份、本地管理通道以及短信发送账本。升级前备份 JAR、APK、配对文件和配置，保持相同签名。当前向导仅用于全新安装，不会覆盖旧服务，未提供自动升级或完整回退。

实机通信、不同固件的音频路由、重启恢复和完整回退尚未验证。可选的 IMS 恢复脚本默认关闭，需要额外的 `enable-ims` 标记并核对设备及运营商条件。不要将测试号码、短信、签名材料或配对码上传到 Issue。
