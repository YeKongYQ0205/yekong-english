# 应用内更新与极光推送

从 v1.4 开始，夜空英语支持应用内更新。v1.3 和更早的正式版需要手动覆盖升级一次。可使用已验签的 v1.4 安装包，也可在[正式版本发布页](https://github.com/YeKongYQ0205/yekong-english/releases/latest)获取已发布的新版。保留原应用，升级前建议先导出加密备份。

## 手机端

- 在「设置 → 系统与数据 → 关于应用」可随时检查更新。正式版默认在进入前台时检查，成功后 1 小时内不重复自动查询。另有约每 6 小时一次的联网后台检查，实际时机由 [Android WorkManager](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work) 安排。
- 带极光的版本首次打开会询问是否接收推送。选择「不开启」不影响 GitHub 自动检查或手动下载。在「关于应用」可重新开启或关闭。关闭自动检查会同时关闭推送。
- 收到新版提示后，应用会重新读取 GitHub 最新正式版。正在使用应用时显示更新内容，后台则使用「版本更新」通知渠道。同一版本默认只发一次系统通知。未获通知权限时，下次回到前台再提醒。点「稍后提醒」后，24 小时后可再次提醒，更新的版本不受影响。旧的检查结果不会阻止查询。下载或等待安装时发现更高版本，会等当前操作结束再显示。
- 点击「立即更新」才会下载 APK，使用移动网络时会消耗流量。校验通过后按系统提示授权并点「继续安装」。授权期间若系统回收了应用进程，重新打开会先在本机复验已经下载的 APK。缓存被清理或文件校验失败时需要重新下载。授权只需在安装时使用，可在安装后关闭。系统安装页面仍需用户确认。
- 手机省电限制、断网、进程被结束、[极光自定义消息的连接状态](https://docs.jiguang.cn/jpush/server/push/rest_api_v3_push) 和 GitHub 可用性都会影响到达时间。当前使用极光自有通道，未单独配置各手机厂商的推送服务。极光受理消息不代表每台设备已经收到。

## 联网和数据

检查版本只向 [GitHub Releases API](https://docs.github.com/en/rest/releases/releases#get-the-latest-release) 请求固定公开仓库的最新正式发布。GitHub 会接收到网络请求及 IP 地址等常规连接信息。版本比较、通知去重和验签均在本机完成。更新设置单独保存在设备上，不会通过学习备份迁移。

启用「接收新版推送」后，深圳市和讯华谷信息技术有限公司的极光推送 SDK 会通过自动采集方式处理设备标识符、设备硬件与操作系统信息、应用信息、网络及连接信息，用于消息投递、服务稳定性和安全保障。详见[极光隐私政策](https://www.jiguang.cn/license/privacy)及[极光合规说明](https://docs.jiguang.cn/jpush/practice/compliance)。应用不向推送服务提交词书、学习记录、收藏、头像或备份，不为更新申请定位、读取手机状态、扫描应用列表或访问外部存储的权限。撤回后调用极光停止推送接口，取消待处理的推送检查。

## 维护者配置

1. 在极光控制台为正式包 `io.github.wordbar` 创建独立 Android 应用。只用于夜空英语的版本提醒。发送端使用该应用的 Android 全体受众，客户端只在用户同意后启用服务。
2. 正式包构建环境仅需要客户端 `JPUSH_APP_KEY`。本机打包时由本地凭据管理工具注入该环境变量。AppKey 会写入正式 APK。不要在代码、聊天记录或命令历史中保存凭据。未配置时构建只包含 GitHub 检查和下载，包内没有极光 SDK。调试版始终不接入极光，默认关闭自动检查，不能直接覆盖正式版。
3. 在仓库 **Settings → Secrets and variables → Actions** 的 Repository secrets 中分别配置 `JPUSH_APP_KEY` 和 `JPUSH_MASTER_SECRET`。前者与客户端一致。后者只供提醒步骤调用极光 API，绝不能放入 Gradle、APK、版本说明或日志。无需在手机端提供 GitHub 令牌。
4. 首次真实联调请使用专门的测试应用和测试设备隔离受众。确认 SDK 注册、前台和后台收件、系统通知、关闭开关后停止推送及重新开启后恢复收件，再启用正式应用。若状态查询超时、注册或恢复失败，应用会关闭推送开关，继续从 GitHub 自动检查。未配置两项 Secrets 时，提醒工作流仍会核对发布信息，跳过推送。仅配置其中一项时，云端发布前检查会停止。

### 发布契约

- 每次递增 `versionCode` 和 `versionName`，使用 `v主.次` 或 `v主.次.修订` 的正式标签，例如 `v1.4`。标签与 APK 版本名必须完全相同。比较时缺省修订号按零计算，`v1.3.0` 与 `v1.3` 等价。保留[正式签名](../CONTRIBUTING.md#签名与验收)和应用 ID。若计划轮换证书，先通过旧签名版本部署迁移方案。
- 云端发布前会核对 Gradle 输出的应用 ID、版本名和版本码，以上一正式版 Git 标签中的 `app/build.gradle.kts` 为基准。本机发布也可提前执行 `python -B tools/notify_release.py v1.4 --check-build app/build/outputs/apk/release/output-metadata.json`，将 v1.4 替换为实际待发布标签。此步骤需要联网，版本名或版本码未递增或上版信息无法确认时会停止。版本声明方式变化时请同步更新读取逻辑。
- 发布说明建议在开头写清本次改动，把安装说明放在 `## 安装与升级` 之后。应用截取前面的更新内容，完整说明可从 GitHub 打开。
- 随正式发布上传 `yekong-english-<标签>.apk` 和同名附加 `.sha256` 的校验文件。校验文件为单行 `<64 位 SHA-256>  <APK 文件名>`。应用只读取该仓库内约定的下载地址，校验文件大小、GitHub 摘要和配套校验值，再核对包名、正式签名、版本名和递增版本码。
- 从 GitHub 网页或本机发布时，先准备好草稿、校验文件和说明，公开正式版后由[发布提醒工作流](../.github/workflows/notify-release.yml)触发。使用仓库的 [Release APK](../.github/workflows/release.yml) 工作流时，发布成功后直接调用同一提醒流程，规避 [GITHUB_TOKEN 事件触发限制](https://docs.github.com/en/actions/how-tos/write-workflows/choose-when-workflows-run/trigger-a-workflow)。
- 提醒脚本只为最新正式版发送消息。它根据正式发布的 Git 标签复核版本递增，并下载配套的 `.sha256` 文件，将内容中的文件名和摘要与 GitHub APK 元数据比对。手工上传时请另行核对 APK 内部版本和签名，提醒脚本不会下载完整 APK。草稿、预发布、旧标签、缺少配套文件或来自其他仓库的发布不会触发群发。推送内容只有 `yekong-release:<标签>`，离线保留 24 小时。手机不采用消息中的下载地址。网络错误只重试读取发布信息。若发布已成功但未取得推送回执，先核对极光控制台的记录，避免重复发送。

### 本地验证

```powershell
python -B -m unittest discover -s tools -v
python -B tools/notify_release.py v1.3
.\gradlew.bat testDebugUnitTest testReleaseUnitTest lintDebug lintRelease
.\gradlew.bat assembleDebug assembleRelease
```

第二条命令的标签应改成当前最新正式版。它只核对公开发布信息，不发送消息。Python 单元测试使用模拟网络。推送流程只在显式启用发送参数时调用外部服务。

分别验证未设置 AppKey 的构建和带 AppKey 的 Release 构建。检查最终清单的权限、接收器、服务及 FileProvider 范围。极光 6.3.1 的部分预混淆字节码会产生 R8 栈映射表警告，升级构建工具或 SDK 时需重新验证混淆包的真实收件行为。设备端界面和文件分享测试见 [UpdateUiTest](../app/src/androidTest/java/io/github/wordbar/update/UpdateUiTest.kt)。
