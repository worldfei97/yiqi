# 贡献指南

感谢你愿意改进意栖（yiqi）。提交前请先阅读 [AGENTS.md](AGENTS.md)、[docs/README.md](docs/README.md) 与 [架构总览](docs/architecture/overview.md)。

## 1. 开发环境

- JDK 17（`JAVA_HOME`）。
- Android SDK：`ANDROID_HOME` 或根目录 `local.properties` 的 `sdk.dir`（`compileSdk 35` / `build-tools 35`）。
- 使用仓库自带 Gradle Wrapper（Gradle 8.9），不要升级 Kotlin / Gradle / AGP / Compose 等依赖版本，除非任务明确要求并同步更新文档与测试。
- 离线环境可设置 `GRADLE_USER_HOME` 并附加 `--offline`。
- 可选：WiX Toolset 3.11+（MSI）、Python 3（YAML 检查）、`actionlint`。

详细步骤见 [开发环境](docs/development/setup.md)。

## 2. 模块边界

| 模块 | 职责 | 约定 |
|---|---|---|
| `shared` | 跨端业务核心、SQLDelight Schema v9、Backup v19、SyncEngine v2 | 业务规则只写一份并配 JVM 单测；不引入平台专属 API（走 expect/actual 或 `jvmCommon`） |
| `androidApp` | Android 客户端 | 保持 `applicationId = io.github.wufei.yiqi`、签名配置与 `minSdk 26` |
| `desktopApp` | Windows 客户端 | 纯逻辑与 Compose 组件分离到同包文件；不扩大 public API；离屏测试可覆盖的交互优先写行为测试 |
| `server` | `yiqi-sync` 自托管服务端 | SQLite WAL；升级通过幂等 `ALTER TABLE`；不破坏协议 v2 契约 |

不修改 `server` 以外的 Docker 入口；不要提交 `local.properties`、`keystore.properties`、`*.keystore`、`dist/`、`build/`、日志、验收截图或安装包。

## 3. 最小验证

提交 PR 前至少运行与改动相关的测试：

```powershell
# 仅文档改动
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\doc-check.ps1

# 工作流 / 模板改动
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\yaml-check.ps1

# shared 改动
.\gradlew.bat :shared:jvmTest

# server 改动
.\gradlew.bat :server:test

# desktop 改动
.\gradlew.bat :desktopApp:test

# 完整本地验证（含构建、e2e、发布演练）
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify.ps1
```

测试纪律：

- 不删除旧测试、不放宽断言、不跳过失败用例来"通过验收"。
- 业务逻辑测试放 `shared` 的 JVM 测试；桌面纯逻辑放 `desktopApp` 测试并使用内存 SQLite / 隔离目录；离屏 Compose 测试使用 `ImageComposeScene`，不得创建真实用户窗口或访问 `%APPDATA%\yiqi` 真实数据。
- **不要运行 AGP 的 `connected` 任务**（会卸载重装清空数据）；仪器测试流程见 [测试与验证](docs/development/testing.md)。
- CI 会在 Linux 运行 `:shared:jvmTest`、`:server:test`、`:androidApp:assembleDebug` 与文档/YAML 检查，在 Windows 运行 `:desktopApp:test`。

## 4. 提交与 PR

- 一个 PR 聚焦一个主题，避免混入无关格式化或依赖升级。
- 提交说明使用祈使句简述改动原因；涉及数据兼容性时明确写出 Schema / Backup / 协议版本影响。
- PR 模板要求填写：平台、版本、改动摘要、数据兼容性、测试证据、界面变化（附离屏/隔离截图说明，不入库验收截图）。
- 涉及错误修复请附带复现步骤与新增回归测试；涉及界面变化请测试 `840×580` 与 `1024×768` 两种尺寸/深浅色。
- 不要上传数据库、备份 ZIP、令牌、keystore、`server.secret` 或个人日志；示例数据必须是虚构的。

## 5. 文档

- 产品定位、核心特性、技术栈/模块、构建与测试、文档入口变化时同步更新 [README.md](README.md)、[README_EN.md](README_EN.md) 与相关 `docs/`。
- 维护当前文档的版本口径：源码 1.0.0、Schema v9、`Backup.SCHEMA = 19`、同步协议 v2；历史记录放 `docs/archive/` 或原历史文件，不改写既有历史结论。
- 所有相对链接、锚点与图片必须通过 `scripts/doc-check.ps1`。

## 6. 许可证

贡献即表示同意以 [MIT License](LICENSE) 发布你的改动。
