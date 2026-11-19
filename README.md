# 意栖（yiqi）

> 想法有落脚处

跨 **Android + Windows** 双平台的纯单机个人想法、待办与记事工具，基于 Kotlin Multiplatform 与 Compose Multiplatform 构建。

## 核心特性

- **三域信息流**：
  - **想法**：随时文字捕获、按住说话语音速记（支持波形预览与上滑取消）。
  - **待办**：自然语言快速解析、优先级、重复规则（每天 / 每周 / 每月）、日历月/周/日视图与时间轴。
  - **记事**：Keep 式卡片列表，支持图片、视频、录音附件与自定义清单分类、置顶、拖拽排序。
- **闹钟级强提醒（Android）**：
  - 系统闹钟级调度，支持锁屏全屏弹出、持续响铃震动（30 / 60 / 120 秒可调）、后台常驻守护与 15 分钟周期兜底巡检。
- **柔彩界面与双动效模式**：
  - 8 档强调色 + 跟随系统 / 浅色 / 深色模式；
  - 矢量小角色「小栖」随强调色与状态互动；
  - 支持**动态 / 静态**一键切换（静态模式与系统“移除动画”无障碍设置自动降级）；
  - 卡片删除支持原生粒子消散效果（Android 13+ AGSL 着色器，低版本 Canvas 网格粒子降级）。
- **单机优先与完整备份**：
  - 本地 SQLite 存储，支持 ZIP 整库与媒体附件一键导出/导入备份（`data.json + media/`）。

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
