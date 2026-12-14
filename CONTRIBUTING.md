# 夜空英语 v1.1 构建与发布指南

安装、使用和换机步骤见[用户指南](README.md)。本页供维护者复现构建、验证词库和核对发布文件。

## 发布标识

| 项目 | v1.1 的取值 |
| --- | --- |
| 应用名称与应用 ID | 夜空英语 · `io.github.wordbar` |
| 版本名与 Git 标签 | `v1.1` |
| Android 版本码 | `8` |
| 最低系统 / 目标 API / 编译 API | Android 8.0（API 26） / 35 / 36 |
| 安装包和校验文件 | `wordbar-v1.1.apk`、`wordbar-v1.1.apk.sha256` |

[应用构建配置](app/build.gradle.kts)中的 `versionName` 已含前缀 `v`。设置页和「关于应用」都读取 `BuildConfig.VERSION_NAME`。创建标签或命名文件时，直接使用完整版本名。后续发布需递增 `versionCode`，同时更新版本名、标签和文档。

调试构建沿用同一版本名，显示为「夜空英语·测试」，应用 ID 为 `io.github.wordbar.debug`。两个应用的数据相互独立。正式版使用专用签名，升级时须保持应用 ID 和签名一致。

## 本地构建

使用 JDK 21、Android SDK Platform 36 和仓库附带的 Gradle Wrapper。设置 `JAVA_HOME` 和 `ANDROID_HOME`，或在本机的 `local.properties` 中用 `sdk.dir` 指定 SDK 目录。Java 和 Kotlin 的目标字节码版本均为 17。

在项目根目录执行下列命令。macOS 和 Linux 可将 `.\gradlew.bat` 换成 `sh ./gradlew`，将 `python` 换成 `python3`。

```powershell
python -B -m unittest tools/test_build_dict_db.py -v
.\gradlew.bat testDebugUnitTest testReleaseUnitTest
.\gradlew.bat lintDebug lintRelease
.\gradlew.bat assembleDebug
```

词库测试使用 Python 3.12 标准库。两个构建都直接打包[预装数据库](app/src/main/assets/databases/word_catalog.db)，单独构建 APK 无需 Python 或重新下载词书。调试包生成在 `app/build/outputs/apk/debug/app-debug.apk`。

运行设备测试时，只连接空白模拟器或专用测试机。先用 `.\gradlew.bat installDebug` 安装「夜空英语·测试」，在设备的系统设置中允许该应用显示在其他应用上层，再运行 `.\gradlew.bat connectedDebugAndroidTest`。该任务会安装和卸载测试应用。核对测试报告中的通过和跳过数量，未授权悬浮窗时对应测试会跳过。

## 签名与验收

正式密钥库保存在仓库外。通过受保护的构建环境提供下列变量，避免在代码、命令历史、构建日志或发布附件中写入密码。

| 环境变量 | 用途 |
| --- | --- |
| `WORDBAR_KEYSTORE` | 正式密钥库文件的路径 |
| `WORDBAR_STORE_PASSWORD` | 打开密钥库 |
| `WORDBAR_KEY_ALIAS` | 选择正式签名密钥 |
| `WORDBAR_KEY_PASSWORD` | 使用签名密钥 |

将 Android SDK Build Tools 加入 `PATH`，在同一环境中执行下列命令。

```powershell
.\gradlew.bat --no-daemon assembleRelease
$apk = 'app/build/outputs/apk/release/app-release.apk'
apksigner verify --verbose --print-certs $apk
aapt dump badging $apk | Select-String '^package:|^sdkVersion:|^targetSdkVersion:'
Get-FileHash -Algorithm SHA256 -LiteralPath $apk
```

未提供 `WORDBAR_KEYSTORE` 时，Gradle 只生成 `app-release-unsigned.apk`。该文件不能直接安装。请核对正式包的应用 ID、版本名、版本码和签名证书。

**正式签名证书 SHA-256**

```text
78e1b399bc09c42eb1542ee314bcee46a0fd820a34a7fed1b302d1e012e707dd
```

证书指纹用于确认签名身份。每个 APK 文件另有独立的 SHA-256，用于验证下载内容。本地交付目录 `release/` 不纳入 Git，清理构建目录前请先归档同一次构建的文件。

| 文件 | 用途 |
| --- | --- |
| `release/wordbar-v1.1.apk` | 将验签通过的 `app-release.apk` 复制到此处，供用户安装。 |
| `release/wordbar-v1.1.apk.sha256` | 记录最终文件的 SHA-256 和文件名，随 APK 提供。 |
| `release/internal/wordbar-v1.1-mapping.zip` | 单独压缩保存 `app/build/outputs/mapping/release/mapping.txt`，仅供维护者还原崩溃堆栈。 |

发布前应逐项确认以下行为。

- 全新安装后，「设置 → 系统与数据 → 关于应用」显示目标版本。七本词书均可打开，词条数量与[用户指南](README.md#词书和学习记录)一致。
- 在随身听的「播放设置」中连续选择「手动」和「点击揭晓」，确认面板保持打开。核对主设置、悬浮条及重启后的选中项。临时静音时仅禁用切词方式，解除静音后恢复原选择。
- 点击主设置顶部卡片，验证更换头像、编辑长昵称、保存和取消操作。「系统与数据」中不再重复显示个人信息入口。相关界面测试见 [QuickSettingsUiTest](app/src/androidTest/java/io/github/wordbar/ui/QuickSettingsUiTest.kt)。
- 检查跟读、手动切词、锁屏媒体控制、悬浮条和桌面小组件。确保静音后台轮播不会记为已学。
- 验证加密备份、错误密码、智能合并、覆盖恢复和覆盖前的本机备份。升级时用上一正式包验证覆盖安装，核对学习记录、收藏、设置和导入词书。

## 自动化发布

[Android CI](.github/workflows/ci.yml)检查词库、调试版单元测试和 Lint，并生成调试包。[正式发布工作流](.github/workflows/release.yml)由推送 `v*` 标签触发，具备创建 GitHub Release 的权限。

使用自动发布时，在 Actions Secrets 中配置密钥库的 Base64 内容 `WORDBAR_KEYSTORE_BASE64`，以及上表的两个密码和密钥别名。工作流会在临时目录还原密钥库，签名步骤结束时删除该文件。

工作流运行词库测试、Release 单元测试和 Lint，再构建并验签。只有标签与构建版本名相同、证书指纹与首发证书一致、APK 内的词库与仓库资源逐字节相同时，才会发布 APK 和校验文件。

## 维护词库与数据兼容性

预装词库、用户数据库和备份格式分别维护自己的版本号。调整应用版本名时，保留这些格式编号及迁移链。

| 数据 | 当前格式 | 更新注意事项 |
| --- | --- | --- |
| [预装词库](app/src/main/java/io/github/wordbar/data/catalog/CatalogDatabase.kt) | SQLite 6 | 包内为 `assets/databases/word_catalog.db`，安装后为 `word_catalog_full.db`。替换已安装设备上的词库时，同步更新 Room 和脚本的 `user_version`，检查词条 ID 与播放位置。 |
| [用户数据库](app/src/main/java/io/github/wordbar/data/user/UserDatabase.kt) | SQLite 5 | 保留 [Room 结构快照](app/schemas)与迁移逻辑，检查分书进度、统计和单词本。 |
| [学习备份](app/src/main/java/io/github/wordbar/data/DictImporterExporter.kt) | JSON 4 | 加密备份封装同一份 JSON。变更时验证旧文件读取和新文件往返。 |

仅在更新预装词库时运行重建命令。重建成功后会替换项目中的数据库。

```powershell
python -B tools/build_full_catalog.py
python -B -m unittest tools/test_build_dict_db.py -v
```

[重建脚本](tools/build_full_catalog.py)按[校验清单](tools/full_catalog.lock.json)检查每个词书文件，保留[基础词条](tools/sample_dict.json)的编号和标注，再应用[词头修订](tools/headword_corrections.json)、[释义修订](tools/reviewed_meanings.json)和[分书朗读重点](tools/reviewed_focus.json)。更新后核对词条总数、顺序、编号和每词 1～2 个重点义项。下载缓存 `tools/_cache/` 可随时重建。

## 反馈问题

请在 [GitHub Issues](https://github.com/YeKongYQ0205/yekong-english/issues) 提供应用版本、系统版本、设备型号、复现步骤、预期结果和实际表现。词条问题请附词书名和单词。导入问题可提供能复现问题的最小脱敏样例。请勿上传个人备份、签名密钥或密码。
