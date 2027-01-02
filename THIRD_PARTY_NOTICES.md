# 第三方组件与资源说明

本文件记录仓库内直接分发的第三方 JAR、美术资源与测试夹具的来源。**未确认来源或许可的条目不猜测、不编造**；请维护者在公开发布前核实并补充。

## 已确认

### 项目自身生成或原创资源（MIT，非第三方）

| 资源 | 来源 |
|---|---|
| `design/icon.svg`、`design/tools/GenIcon.java` | 本项目原创图标源稿与生成工具 |
| `desktopApp/icons/yiqi.ico`、`desktopApp/src/main/resources/icon/*.png` | 由 `design/tools/GenIcon.java` 从图标源稿生成 |
| `androidApp/src/main/res/drawable/ic_launcher_*.xml` | 从 `design/icon.svg` 坐标手写的 Android 矢量前景/底色 |
| `desktopApp/installer/GenInstallerArt.java`、`yiqi.wxs`、`exclude-exe.xslt` | 本项目 MSI 打包脚本与品牌位图生成器 |
| `design/showcase/*.png` | 用隔离环境与虚构演示数据对真实界面做离屏渲染并叠加预览版本标注；不含真实用户数据 |
| `e2e/fixtures/sample-16k-mono.wav`、`legacy-schema13-backup.json`、`legacy-schema13-backup.zip` | 本项目为离线端到端测试合成的确定性夹具（见 `e2e/fixtures/README.md`） |
| `scripts/`、`e2e/*.ps1`、`.github/` 下的配置与脚本 | 本项目原创 |

## 待维护者确认（来源/许可未在仓库中记录，暂不声明许可）

| 资源 | 说明 | 待确认内容 |
|---|---|---|
| `desktopApp/src/test/resources/test-tone.m4a` | 单元测试用极短音频夹具 | 未找到来源说明；请确认是否为项目合成音频，并在 `e2e/fixtures/README.md` 或本文件补充说明 |
| `docs/` 中引用的历史截图文件名 | 仅作记录标识，图片本身未入库（`.gitignore` 已忽略根目录与 `docs/` 下的 png） | 无需分发 |

## 通过 Maven 解析的依赖（不随仓库分发）

`shared`、`androidApp`、`desktopApp`、`server` 的依赖由 Gradle 从 Maven Central / Google Maven 解析（见 `shared/build.gradle.kts`、`androidApp/build.gradle.kts`、`desktopApp/build.gradle.kts`、`server/build.gradle.kts`），其许可归各上游项目所有，包括但不限于 Kotlin 标准库、kotlinx.coroutines、kotlinx.serialization、kotlinx-datetime、Compose Multiplatform / Jetpack Compose、Material 3、SQLDelight、SQLite JDBC、JNA、JUnit。打包产物（`desktopApp` 可分发包中的 jlink runtime 与 `app/` 依赖）自带上游许可文件；分发二进制前请一并复核。本文件不替代各依赖自带的 LICENSE/NOTICE。
