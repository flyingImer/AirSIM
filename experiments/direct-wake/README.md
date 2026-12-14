# C2 · Android 直连 Apple 唤醒 iPhone

**当前是双端真机测试版，默认关闭。** 在 [AirSIM v0.9.11](../../docs/releases/0.9.11.md) 上增加了独立的 Android APNs 发送端和 iOS 开关。日常只运行两台手机。Mac 只负责 iOS 编译、签名和续签。通话音频、拨号、接听和短信查询使用原来的 VoWLAN。只支持一对设备、一次一通来电，初测只启用一张 SIM。

| 路径 | 经过的服务 |
|---|---|
| Android 真实来电 | Android → Apple APNs → iPhone PushKit → CallKit。仅包含固定 Android 标识、随机通话 ID、代次、过期时间和事件类型。先上报系统，再通过已配对通道验证具体来电 |
| Android 新短信 | Android → Apple APNs → 普通通知“有新短信，点按查看”。推送无号码、正文和验证码。打开 AirSIM 经 VoWLAN 读取，必要时手动刷新 |
| 控制、双向音频、短信内容 | 两台手机通过 Tailscale 连接，无需额外 AirSIM Relay。无法直连时 Tailscale 可能通过 DERP 转发加密包。Apple 能看到推送的元数据和载荷 |

## 从旧版本升级

- 两端使用同一 C2 分支。上游原版 APK 和 IPA 不含这个开关。升级先保留现有配对，确认 VoWLAN 在线。网关暂时离线也可能显示配对成功。
- C2 要求两端各一条有效配对。新版本会轮换同一安装的凭据，旧版没有安装标识的配对可能独立保留。凭据变化时 C2 暂停，保持隐藏短信预览。确认只有一个对端后，在 Android 重新导入专用密钥，再在 iPhone 关闭并重新开启 C2。不要为排障直接清除应用数据。
- 调试 APK 的签名随新构建环境变化。已有安装先核对签名。若不同，保留已有版本，使用原签名自行构建或换测试设备，避免卸载丢失短信、配对及签名密钥。

## 先测前台，再准备 Apple 密钥

1. 确认 Android 自己用目标 SIM 能接打电话和收发短信。两台手机登录同一 tailnet。只让自己的 iPhone 访问 Android 所需的 AirSIM 端口。不要向公网暴露配对、调试或媒体端口。初测先停用其他 VPN。
2. Android 14+ 安装对应提交的 Standalone。允许后台运行、授权 Shizuku 和 AirSIM、配置默认电话及短信权限、指定通话与短信 SIM。暂时不用导入密钥。不要覆盖有重要短信的设备。
3. 在已配置 Xcode、Python 3 和开发者账号的 Mac 上运行下方命令。将两个示例值换成自己的 Team ID 和主 App Bundle ID。脚本导出当前提交的临时 iOS 工程，调整四个应用标识、App Group 和 Team，再打开 Xcode。原仓库保持不变。

   ~~~sh
   git clone --branch c2/direct-wake-v0.9.11 --single-branch https://github.com/flyingImer/AirSIM.git
   cd AirSIM
   bash experiments/direct-wake/prepare-ios.sh ABCDE12345 net.yourdomain.airsim
   ~~~

   在 Xcode 核对主 App 的 Push Notifications、VoIP 后台模式和签名，检查各扩展共享的 App Group 和 Keychain 权限，选中真实 iPhone 运行 Debug。脚本不创建开发者平台资源，不生成证书。若自动签名失败，先解决实际 profile 与 entitlements 的差异。详见[上游签名配置](../../iOS/README.md#签名与推送)。C2 不需要填 Relay 地址或设置 Relay 的密钥。
4. iPhone 先开启纯本地模式，再选 **VoWLAN**。本次配对关闭云端通知，通过 Android 的 Tailscale IPv4、配对端口与六位码配对。两边各只保留这一台已授权 VoWLAN 对端。旧云配对请先核实配置，避免直接删除历史。
5. iPhone 关 Wi-Fi，Android 留在 Wi-Fi。先在 AirSIM 前台接听和回拨，核实真实来显、对话双方有声、家中扬声器无漏音、双方都能挂断。再用普通测试短信验证收发。单向无声时先查 Shizuku、默认电话和音频桥，必要时换另一台专用 Android 对照。

## 开启锁屏唤醒

1. 使用自己控制的、尽量限定应用和环境的 APNs 签名密钥。需要该凭据能覆盖主 App 和其 VoIP topic。避免将整个团队共用的密钥放到手机上。不要把 .p8、JWT、推送令牌、配对密钥或验证码发到聊天、日志、仓库或 CI。
2. Android **设置 → 直连 + Apple 唤醒（C2）**。填写 Team ID、Key ID 和主 App Bundle ID。Debug 默认 sandbox。只有签名环境和工程均为 production 才选生产。用本地文件选择器导入专用 .p8。成功后移除手机上的临时文件和回收站副本，安全保管离线原件。应用在导入时读取明文，后续使用 AndroidKeyStore 不可导出的签名句柄。应用进程若被控制，密钥仍可被用于代签。调试包只适合隔离测试。
3. iPhone **设置 → 来电与短信 → 直连 + Apple 唤醒（C2）**，允许通知。等待来电和短信两种令牌均显示已登记。配对未改变、仅重新导入密钥后，点“重新登记本机令牌”。开关灰色时检查纯本地模式、VoWLAN 和单一配对。原来的“云端通知”保持关闭。
4. 锁屏后让熟人打电话。确认能响铃、接听和拒接。让对方挂断后立即重拨，确认旧界面不会操作新来电。测试一次普通短信，再验证本人所需的验证码类型。锁屏不显示验证码，无法保证系统自动填码。不要用虚构 VoIP 消息测试 PushKit。
5. 再次打开 Android 的 C2 设置可看最近一次 APNs 状态。HTTP 200 仅表示 Apple 接受了请求。400 先查 Bundle ID、环境与令牌，403 检查密钥权限、ID 和设备时间，410 会停用对应令牌。网络失败或超时不会自动反复发送旧来电。确认 Android 重启并解锁后 Shizuku、Tailscale 和 AirSIM 都恢复，再重复跨网测试。

**停用**时保持两端在线，先关 iPhone 开关，核实两端停用，再在 Android 选择“停用并删除”。若 Android 离线，单独关闭 iPhone 无法保证 Android 立即停发，请在 Android 本机删除。怀疑密钥泄露时在 Apple 开发者后台撤销。

## 实现与自动验证

- [iPhone 登记](../../iOS/AirSIM/VoIPPushController.swift)与 [CallKit 准入](../../iOS/AirSIM/CallKitController.swift)独立于 Relay。只有选中纯本地和 VoWLAN 并绑定当前配对才启用。令牌通过已签名 VoWLAN POST 传递，两条 C2 路径另用 AES-GCM 加密，响应绑定请求。推送有效期 25 秒。接听和拒接要求当前来电身份，禁止靠号码猜测。
- [Android 发送端](../../android/phone-control-app/src/com/airsim/phonecontrol/DirectWakeProvider.java)只接受单一纯本地配对，保存密文登记和单调版本号。仅响铃中的真实来电与首次入库的短信触发推送。[网络层](../../android/phone-control-app/src/com/airsim/phonecontrol/DirectWakeHttp.java)仅访问固定 Apple 域名，拒绝重定向。原有 Relay、云媒体和第三方通知转发都无需配置，旧设置中自定义的转发请另外关闭。

~~~sh
node experiments/direct-wake/check.mjs
bash scripts/ci/android.sh
~~~

第一条需要 JDK 17+、Node.js 20+ 和 OpenSSL 3。它编译 APK 同一份 [DirectWake.java](../../android/phone-control-app/src/com/airsim/phonecontrol/DirectWake.java) 和加密协议，通过回环 TLS/HTTP2 验证签名、载荷、请求头和身份匹配。第二条需要 Android SDK 35 和 JDK 21，包含[发送端集成测试](ProviderTest.java)，使用虚构设备、临时 P-256 密钥和替代网络层。iOS 测试使用同一组密文向量。模拟测试无法证明真实 AndroidKeyStore 导入、HttpEngine 协商、Apple 权限、iPhone 锁屏送达或运营商音频。

更多背景可参阅 [Apple PushKit](https://developer.apple.com/documentation/pushkit/responding-to-voip-notifications-from-pushkit)、[APNs 请求格式](https://developer.apple.com/documentation/usernotifications/sending-notification-requests-to-apns) 和 [Tailscale DERP](https://tailscale.com/docs/reference/derp-servers)。

## 自动构建

推送到 `c2/direct-wake-v0.9.11` 后，在 [GitHub Actions](https://github.com/flyingImer/AirSIM/actions) 查看同一提交的三个独立任务。新的推送会取消上一次未完成的任务。该分支不在 `main` 上安装手动触发器。首次使用 fork 时可能需要在 Actions 页面启用工作流。

| 任务 | 验证范围 | 从仓库根目录复现 |
| --- | --- | --- |
| C2 | 模拟 APNs 和通话身份，检查模拟器选择逻辑 | `node experiments/direct-wake/check.mjs` 和 `python3 -B scripts/ci/test_iphone.py` |
| Android | Standalone 测试、调试包构建、签名及应用 ID | 在 JDK 21、Android SDK 35、Build Tools 35.0.0 和最新命令行工具环境中运行 `bash scripts/ci/android.sh` |
| iOS | 工程结构、PushKit 与 CallKit 处理、模拟器编译和 AirSIMTests | 安装 Xcode 27 和 iOS 模拟器后，按工作流顺序运行各项检查脚本和 `bash scripts/ci/ios.sh` |

Android 任务成功后，在该次运行的 Artifacts 里下载 `Android-debug-<commit>`，保留 7 天。解压后用 `shasum -a 256 -c SHA256SUMS` 校验。调试包与原版使用相同应用 ID，每台新 runner 会生成临时签名，通常不能覆盖原版或上次的包。请勿为安装测试包直接删除正在使用的配对和短信数据。

工作流只读仓库，不发布 Release，不需要开发者密钥。iOS 不生成可安装的 IPA。三项检查都通过也不能证明实机来电、双向音质、验证码权限和 APNs 送达。
