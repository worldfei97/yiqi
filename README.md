# 意栖（yiqi）

> 想法有落脚处

跨 **Android + Windows** 双平台的纯单机个人想法、待办与记事工具，基于 Kotlin Multiplatform 与 Compose Multiplatform 构建。

## 核心特性

- **三域信息流**：
  - **想法**：随时文字捕获（Android 支持按住说话语音速记与波形预览；Windows 支持 `Ctrl+Alt+Y` 全局唤起快记），一键转待办或归入记事清单。
  - **待办**：自然语言智能识别、优先级、重复规则（每天 / 每周 / 每月）、日历月/周/日视图与时间轴、分组折叠与批量操作。
  - **记事**：Keep 式柔彩卡片（Windows 宽屏自适应双列），支持图片多图预览、视频封面与播放（Windows 原生提取视频首帧）、文档附件、自定义清单分类（色轮 + 20 图标）、置顶与排序；Windows 编辑器支持 `Ctrl+V` 直接粘贴截图/文件。
- **双端强提醒链路**：
  - **Android**：系统闹钟级调度，支持锁屏全屏弹出、持续响铃震动（30 / 60 / 120 秒可调）、后台常驻守护与 15 分钟周期兜底巡检。
  - **Windows**：单实例托盘常驻、独立置顶强提醒小窗（循环提示音 30 / 60 / 120 秒可调，支持贪睡与直接标记完成）、休眠唤醒 30 分钟补发窗口与开机自启。
- **柔彩界面与双动效模式**：
  - 8 档强调色实时联动品牌图标 + 跟随系统 / 浅色 / 深色模式（Windows 支持系统主题热跟随）；
  - 矢量小角色「小栖」随强调色与状态互动；
  - 双端支持**动态 / 静态**一键切换与原生卡片删除粒子消散效果（Android 13+ AGSL 着色器 / 低版本与桌面端 Canvas 网格粒子引擎）。
- **单机优先与完整备份**：
  - 本地 SQLite 存储，支持 ZIP 整库与媒体附件一键导出/导入备份（`data.json + media/`），双端格式完全互通。

## 技术栈与模块结构

- `shared`：跨端共享业务核心（QuickAdd 解析、重复规则、提醒触发计算、SQLDelight Schema、ZIP 备份序列化）与 JVM 单元测试。
- `androidApp`：Android 客户端（Jetpack Compose + Material 3，`minSdk = 26`，`targetSdk = 35`）。
- `desktopApp`：Windows 桌面客户端（Compose for Desktop，系统托盘常驻、全局热键、开机自启与 MSI 打包）。
- `design`：应用图标源稿与多端导出工具。
- `docs`：迁移路线图与各阶段开发记录。

## 构建与测试

```powershell
# 共享模块单元测试（离线）
gradle.bat -p "F:\20_projects\yiqi" :shared:jvmTest --offline

# Android 调试版与正式版打包（离线）
gradle.bat -p "F:\20_projects\yiqi" :androidApp:assembleDebug :androidApp:assembleRelease --offline

# Windows 桌面端运行与 MSI 打包（离线）
gradle.bat -p "F:\20_projects\yiqi" :desktopApp:run --offline
```

## 相关文档

- [产品与迁移路线图](docs/roadmap.md)
- [图标规范](design/README.md)
- [历史遗产与踩坑记录](docs/legacy.md)
