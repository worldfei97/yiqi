# 测试与验证

## 1. 自动化测试分层

| 层 | 命令 | 说明 |
|---|---|---|
| 共享核心 JVM 单测 | `.\gradlew.bat :shared:jvmTest` | `commonTest` 与 `jvmTest`：QuickAdd、HabitMath、Recurrence、TaskTime、TaskGrouper、TaskActions、ProjectMath/ProjectActions/ProjectTemplates、Schema 迁移、Backup（含加密与旧备份）、SyncEngine（含真实 `:server` 集成）与分层 E2E（Tier1–4） |
| 服务端测试 | `.\gradlew.bat :server:test` | 配置/加密与 HTTP 集成（账号、同步协议 v2、项目保护、媒体） |
| Windows 桌面测试 | `.\gradlew.bat :desktopApp:test` | 纯逻辑、内存 SQLite、性能/兼容测试与离屏 Compose 交互测试；不读写真实 `%APPDATA%\yiqi` |
| 服务端 HTTP E2E | `powershell -NoProfile -File .\e2e\run-e2e.ps1 -Mode server -Tier all -SkipGradle` | 自动启动本地隔离服务端，执行 `e2e/server-e2e.ps1` 12 项用例 |
| 共享层 E2E | `powershell -NoProfile -File .\e2e\run-e2e.ps1 -Mode shared -Tier all` | 运行 `io.github.wufei.yiqi.e2e.*` 分层用例 |
| 产物契约检查 | `powershell -NoProfile -File .\e2e\artifacts-e2e.ps1` | 校验版本号对齐、签名 APK、MSI、jlink 模块、Docker 文件与夹具；缺少签名/WiX 时对应条目按脚本规则失败或跳过 |

测试使用 JUnit XML 输出：`shared/build/test-results/jvmTest/`、`desktopApp/build/test-results/test/`、`server/build/test-results/test/`。验收统计以这些 XML 为准，不只看历史数字。

### 隔离与数据安全

- 桌面端测试全部使用 `JdbcSqliteDriver(IN_MEMORY)` 或临时目录，绝不触碰真实用户数据库。
- 离屏 UI 测试使用 `ImageComposeScene`（Compose for Desktop），不创建真实窗口、不依赖显示器。
- 仪器测试（Android）单独纪律见下节；自动化脚本统一使用隔离的 `%APPDATA%` 与临时服务。

使用独立构建目录时，给 `artifacts-e2e.ps1` 传入 `-DesktopBuildDir <目录>`，确保 MSI、运行时和版本文件来自同一批 Windows 构建。默认目录为 `desktopApp/build`。

## 2. 本地统一验证入口

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify.ps1
```

`scripts/verify.ps1` 复用 Gradle Wrapper 与现有 e2e 脚本，按顺序执行：

1. `scripts/doc-check.ps1 -SelfTest` 和 `scripts/doc-check.ps1`（文档链接、锚点、图片、路径大小写、版本口径与反向样例自测）
2. `scripts/yaml-check.ps1`（工作流 / Issue 模板 / Dependabot YAML 语法与结构，存在 `actionlint` 时同时运行）
3. Gradle：`:shared:jvmTest`、`:server:test`、`:desktopApp:test`、`:androidApp:assembleDebug`、`:desktopApp:createDistributable`、`:server:installDist`
4. `e2e/run-e2e.ps1 -Mode server -Tier all -SkipGradle`
5. `scripts/release/rehearse-release.ps1`（打包演练与反向校验）
6. `git diff --check`

默认验证入口通过 `scripts/verify-desktop.gradle` 将 Windows 测试报告与分发目录隔离在 `build/verification/desktop/`，不需要关闭默认目录中正在运行的意栖。构建失败后跳过依赖产物的步骤。演练针对本次 Windows 便携包，MSI 和签名 APK 由发布流程单独处理。

输出会分别标记 `[PASS]`、`[FAIL]`、`[SKIP]`、`[UNVERIFIED]` 并写入 `build/reports/verify/verify-summary.txt`；任何必需步骤失败时以非零退出码结束。缺少可选依赖（例如 WiX、签名材料、真实 Android 设备）记为 `SKIP`，**不会**计为通过；缺少必需依赖（JDK、Gradle Wrapper、Python 等）会记为失败。

## 3. 文档与 YAML 检查

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\doc-check.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\doc-check.ps1 -SelfTest
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\yaml-check.ps1
```

- `doc-check.ps1` 校验 Markdown 相对链接、GitHub 风格标题锚点、本地图片、路径大小写一致性以及当前文档的关键版本口径（源码版本、`SchemaMigrations.CURRENT_VERSION = 9`、`Backup.SCHEMA = 19`、`protocol_version = 2`）。历史文档（`docs/archive/`、`docs/legacy.md`、`docs/phase-*.md`、`docs/android-ui-ux-polish.md`、`docs/desktop-ui-ux-polish.md`）仅检查链接/图片，不做当前版本断言。外部 `http(s)` 链接不发起网络请求，避免网络波动阻断 PR。
- `-SelfTest` 在临时目录生成正反样例，证明断链、断锚点、大小写错误、缺失图片与版本不符都会导致失败。
- `yaml-check.ps1` 调用 `scripts/yaml_check.py`（Python 标准库实现）：解析 `.github/workflows/*.yml`、`.github/ISSUE_TEMPLATE/*.yml`、`.github/dependabot.yml`，校验缩进/语法、工作流结构、顶层与作业权限、禁止 `pull_request_target`、禁止把 `inputs` 直接拼进 `run` 脚本、Dependabot 覆盖 Actions 与 Gradle；可选运行 `actionlint`。

## 4. Android 仪器测试纪律

- 主包用 `yiqi.keystore` 出 release 覆盖安装以保留数据（debug 包对 release 机器会 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`）。
- 测试 APK 用同一密钥重签（`apksigner`）后通过 `am instrument` 执行。
- **不要使用 AGP 的 `connected` 任务**——它会卸载重装并清空应用数据。
- Git Bash 下的 adb 脚本一律带 `MSYS_NO_PATHCONV=1`；`uiautomator dump` 需等转场动画结束。

## 5. 已验证与未验证范围

已验证（由本轮或既有自动化覆盖）：

- 三端 JVM 测试（desktop / shared / server）与本地服务端 HTTP 端到端 12 项；
- `:androidApp:assembleDebug`、`:desktopApp:createDistributable`、`:server:installDist` 构建；
- 文档/YAML 检查与反向样例、Windows 便携包打包与校验演练、Compose 离屏界面在 `840×580` 深色与 `1024×768` 浅色下的渲染。

未在本轮自动化中验证（需对应环境）：

- GitHub 远程 Actions 实际运行（仅在本地校验 YAML 与脚本）；
- Android 真机/模拟器仪器测试与真实中文输入法；
- 具备签名材料与 WiX 的 MSI/签名 APK 实际构建与覆盖安装；
- 125%–200% 系统 DPI 缩放与多显示器切换；
- 真实发布（标签、Release、GitHub 设置变更由维护者单独操作）。
