# 第三方组件与资源说明

本文件记录仓库内直接分发的第三方 JAR、美术资源与测试夹具的来源。**未确认来源或许可的条目不猜测、不编造**；请维护者在公开发布前核实并补充。

## 已确认

### `desktopApp/libs/gdx-gltf-2.3.0.jar`

| 项 | 内容 |
|---|---|
| 用途 | Windows 3D 桌宠（VRM）的 glTF/GLB 加载与 PBR 材质渲染（实验功能，默认关闭） |
| 来源 | <https://github.com/mgsx-dev/gdx-gltf>（JitPack `com.github.mgsx-dev.gdx-gltf:gltf:2.3.0`） |
| 版本 | 2.3.0 |
| 许可 | Apache License 2.0（依 `desktopApp/libs/README.md` 记录与上游项目页面） |
| SHA-256 | `efbd4e7c351f1a23f70dfb46aea99516551ee4d2d55e4cc47fe100a2fbf4c874` |
| 入库原因 | 该库仅发布在 JitPack，收进仓库后 `--offline` 也能构建；升级时替换同名 JAR 并同步 `desktopApp/build.gradle.kts` 与哈希 |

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
| `desktopApp/src/main/resources/pets/{claude,deepseek,doubao,gemini,gpt,qwen}_{portrait,sprite}.png` | 内置 6 位 2.5D 桌宠形象与立绘（DeepSeek / Claude / GPT / Gemini / Qwen / 豆包） | 仓库内没有这些美术资源的作者、生成工具、来源链接与许可记录；其中名称涉及第三方品牌，公开发布前需确认是否拥有再分发权或替换为原创形象 |
| `desktopApp/src/test/resources/test-tone.m4a` | 单元测试用极短音频夹具 | 未找到来源说明；请确认是否为项目合成音频，并在 `e2e/fixtures/README.md` 或本文件补充说明 |
| `docs/` 中引用的历史截图文件名 | 仅作记录标识，图片本身未入库（`.gitignore` 已忽略根目录与 `docs/` 下的 png） | 无需分发 |

## 通过 Maven 解析的依赖（不随仓库分发）

`shared`、`androidApp`、`desktopApp`、`server` 的依赖由 Gradle 从 Maven Central / Google Maven 解析（见 `shared/build.gradle.kts`、`androidApp/build.gradle.kts`、`desktopApp/build.gradle.kts`、`server/build.gradle.kts`），其许可归各上游项目所有，包括但不限于 Kotlin 标准库、kotlinx.coroutines、kotlinx.serialization、kotlinx-datetime、Compose Multiplatform / Jetpack Compose、Material 3、SQLDelight、SQLite JDBC、JNA、libGDX、JUnit。打包产物（`desktopApp` 可分发包中的 jlink runtime 与 `app/` 依赖）自带上游许可文件；分发二进制前请一并复核。本文件不替代各依赖自带的 LICENSE/NOTICE。
