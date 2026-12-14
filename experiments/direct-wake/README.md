# C2 · Android 直接发送 APNs 唤醒

**阶段：离线验证。** 本分支以 [v0.9.10](../../docs/releases/0.9.10.md) 为基线。现有 Android 和 iOS 程序的运行方式保持不变。原型仅连接本机模拟服务，无法直接接听电话或发送真实推送。

目标是在 Android Standalone 中按需生成通知，由 Apple APNs 唤醒已配对的 iPhone。拨号、接听、双向音频与短信正文走经设备认证的 VoWLAN，可经 Tailscale 连接。计划关闭 AirSIM Relay 注册、心跳和云媒体，保留现有纯本地模式。Tailscale 在直连失败时仍可能使用加密中继。

## 复验

使用 JDK 17+、Node.js 20+ 和支持 `-addext` 的 OpenSSL 3。无需 npm 安装、开发者账号、真实密钥或手机。在仓库根目录运行以下命令。

```sh
node experiments/direct-wake/check.mjs
```

预期看到 23 行 `OK`，最后一行以 `PASS TLS + HTTP/2` 开头。默认包含针对 [CloudCallTarget](../../android/phone-control-app/src/com/airsim/phonecontrol/CloudCallTarget.java) 的三项匹配检查。脚本先核对该文件的摘要再编译。上游文件变更后，先审阅身份匹配逻辑再更新基线。若只运行独立原型，传入 `--standalone`。

## 测试内容

| 文件 | 验证内容 |
| --- | --- |
| [DirectWake.java](DirectWake.java) | 单个配对端、单通来电、注册版本、通话身份、通知构造、P-256 签名 |
| [Smoke.java](Smoke.java) | 模拟重复响铃、快速重拨、取消、过期、解绑和令牌失效。桌面 Java HTTP 客户端只连接回环地址 |
| [Upstream.java](Upstream.java) | 用上游的通话匹配类验证当前通话、上一通和错误代次 |
| [check.mjs](check.mjs) 与 [Run.java](Run.java) | 临时证书、本地 TLS 与 HTTP/2、独立 ES256 验签、主题与载荷白名单检查，运行后清理临时文件 |

模拟服务依次接受 VoIP 和普通通知，第三次请求模拟 410。测试只使用虚构设备令牌。临时私钥不入库。来电载荷含固定的 Agent 标识、通话 ID、代次和过期时间。普通通知只显示“有新短信，点按查看”。两者均不包含电话号码、短信正文、验证码、音频或通话密钥。

## 接入两端前的工作

1. [iOS 登记](../../iOS/AirSIM/VoIPPushController.swift) 与 [CallKit](../../iOS/AirSIM/CallKitController.swift) 需要将独立唤醒开关与 Relay 访问权限分开。认证配对后再同步 VoIP 和普通通知令牌，处理轮换和解绑。收到真实 VoIP 推送立即上报 CallKit，并行验证本地来电。
2. [Android 网关](../../android/phone-control-app/src/com/airsim/phonecontrol/StandaloneAgentGateway.java) 需要独立的事件队列与登记存储。发送前复查 Telecom 状态，接听前核对当前设备、通话身份及代次。避免进入旧的云媒体启动路径。
3. 为实际 Android 网络层和 Keystore 增加适配。限制签名凭据的 App、环境及用途。禁止在 APK、仓库、日志中保存 APNs 私钥、JWT 或设备令牌。生产实现还需处理时钟、限时重试、服务重启及并发。
4. 在真机上验证 PushKit 冷启动、锁屏接听、挂断后重拨、双方有声、跨网恢复和短信收发。当前测试无法验证 Apple 是否接受推送、运营商语音、设备权限或零 Relay 流量。

更多背景可参阅 [Apple PushKit](https://developer.apple.com/documentation/pushkit/responding-to-voip-notifications-from-pushkit)、[APNs 请求格式](https://developer.apple.com/documentation/usernotifications/sending-notification-requests-to-apns) 和 [Tailscale DERP](https://tailscale.com/docs/reference/derp-servers)。

## 自动构建

推送到 `c2/direct-wake` 后，在 [GitHub Actions](https://github.com/flyingImer/AirSIM/actions) 查看同一提交的三个独立任务。新的推送会取消上一次未完成的任务。该分支不在 `main` 上安装手动触发器。首次使用 fork 时可能需要在 Actions 页面启用工作流。

| 任务 | 验证范围 | 从仓库根目录复现 |
| --- | --- | --- |
| C2 | 模拟 APNs 和通话身份，检查模拟器选择逻辑 | `node experiments/direct-wake/check.mjs` 和 `python3 -B scripts/ci/test_iphone.py` |
| Android | Standalone 测试、调试包构建、签名及应用 ID | 在 JDK 21、Android SDK 35、Build Tools 35.0.0 和最新命令行工具环境中运行 `bash scripts/ci/android.sh` |
| iOS | 工程结构、PushKit 与 CallKit 处理、模拟器编译和 AirSIMTests | 安装 Xcode 27 和 iOS 模拟器后，按工作流顺序运行三个检查脚本和 `bash scripts/ci/ios.sh` |

Android 任务成功后，在该次运行的 Artifacts 里下载 `Android-debug-<commit>`，保留 7 天。解压后用 `shasum -a 256 -c SHA256SUMS` 校验。调试包与原版使用相同应用 ID，每台新 runner 会生成临时签名，通常不能覆盖原版或上次的包。请勿为安装测试包直接删除正在使用的配对和短信数据。

工作流只读仓库，不发布 Release，不需要开发者密钥。iOS 不生成可安装的 IPA。三项检查都通过也不能证明实机来电、双向音质、验证码权限和 APNs 送达。当前的 C2 推送实现仍在独立原型中。
