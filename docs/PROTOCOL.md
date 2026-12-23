# 局域网协议（实验性）

设备只在 br0 的 192.168.0.1:29482 TCP TLS 地址监听，拒绝非 192.168.0.0/24 客户端。iOS 强制 Wi-Fi 接口并校验网关 X.509 DER 证书 SHA-256 指纹。不支持云端、远程回退、匿名访问或公网转发。

连接建立后服务端发送 32 字节随机 nonce。客户端返回两个大端 uint16 长度字段：P-256 公钥 SPKI DER，以及对 nonce 的 ECDSA SHA-256 DER 签名。网关校验配置的公钥指纹与签名。

消息：

- 双向控制帧：大端 uint16 长度及 ASCII 控制内容（最多 64 字节）；音频帧使用长度零表示随后的 640 字节 PCM（16kHz、16-bit、单声道、20ms）。
- 客户端：dial:号码、answer、end、pong、sim?、history:游标、calls:游标。
- 服务端：idle、ring、dialing、connecting、active、ended、busy、nosim、invalid、ping、sim:状态。
- 短信发送：post:小写UUID 后跟两个大端 uint16 长度的 UTF-8 字段：收件人与正文。服务端回复 sms:UUID:状态，sent 只表示运营商提交。
- 短信历史：0xffff + uint32 大端字节长度 + UTF-8 JSON 数组；通话历史：0xfffe + uint32 大端字节长度 + UTF-8 JSON 数组；每页最多 24 条、65536 字节，游标为最新确认行 ID。
- 会话断开时不会重拨、重发；下一次连接需要重新认证，通话过程按设备状态结束或恢复显示。

目前同时最多一通电话，短信同步和发送在空闲期间进行。配对密钥更换需通过受信任管理通道，禁止将私钥发送到任何第三方。
