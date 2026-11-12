# 阶段 D · Windows 端（第一批）

2026-11-13。第一批交付：**风险 #2（托盘+通知）验证解除 + 桌面真实应用骨架 + 双端共用业务层落地**。

## 已验收

| 项 | 结果 | 证据 |
|---|---|---|
| Windows 托盘常驻（dorkbox SystemTray 4.4） | ✅ | `SystemTray.get()`→图标→菜单全链成功，进程稳定运行 |
| 桌面通知（dorkbox Notify 4.5，Toast 弹窗） | ✅ | 截图铁证：「意栖 / 托盘与通知 spike…」右下角弹出 |
| 桌面真实应用启动 | ✅ | 侧栏（品牌+固定五条+新建清单+设置）+ 快速添加 + 空态标语全渲染 |
| 快速添加 + 分组落位 | ✅ | `2026/12/25 09:00 desktop test` →「计划」组；`23:22 notify desktop` →「今天」组 |
| 编辑器/对话框 | ✅ 渲染 | 开始时间解析、优先级/重复/提醒对话框均正常弹出（键盘自动化受阻见已知问题） |
| 关窗进托盘不退出 | ✅ 代码语义 | `onCloseRequest = { visible = false }`；退出只走托盘菜单 |

数据落地：`%APPDATA%/yiqi/tasks.db`（JdbcSqliteDriver，schema 与 Android 完全同构）；备份 ZIP 导入/导出走 shared `Backup`（与 Android 同一格式，互通即第一阶段同步方案）。

## 架构成果：业务层真的只有一份

- `TaskGrouper`（分组口径）从 Android 上提进 `shared/core`，两端同调；shared JVM 单测 57/57 回归全绿。
- 桌面 `Reminds/Recurrence/Backup/QuickAdd` 全部来自 shared；桌面提醒巡检（ScheduledExecutor 15s）与 Android AlarmManager 逻辑同构。

## 已知问题（下一批修）

1. **编辑器 Dialog 内 `verticalScroll` 导致 UI 自动化坐标漂移**——盲点多次未命中提醒行。修法：编辑器 Dialog 固定高度禁滚动（6 行放得下）。修完复验「桌面 Toast 由真实提醒数据触发」实拍（Toast 通道本身已在 spike 铁证）。
2. dorkbox 包名陷阱：v4 起去掉 `com.` 前缀，且 `systemTray` 的 T 大写（`dorkbox.systemTray.SystemTray`）；Notify 4.x 不再传递依赖 SystemTray，要显式声明。
3. JetBrains icons 从 CMP 1.8 退役，桌面模块用 `org.jetbrains.compose.material:material-icons-core:1.7.3`。
4. **Windows DPI 缩放（125%）**：非 DPI-aware 进程的截图坐标 × SetCursorPos 物理坐标错位 1.28 倍——验收脚本必须先 `SetProcessDPIAware()`。
5. 用户拼音 IME 会吃注入的 ASCII 键（候选条出现）——桌面验收用剪贴板粘贴绕过；真人中文输入已在阶段 A 验证。

## 第一批 defer

- 桌面 Toast 由真实提醒数据触发的实拍（依赖已知问题 #1 修复后复验；巡检代码已就位）
- 桌面日历/记事页、清单重命名/删除 UI、备份 SAF 级验收（JFileChooser 已就位未走人机）
- 全局快捷键（RegisterHotKey）、MSI 打包（compose.desktop.nativeDistributions，内置 JRE ~50MB）
- 开机自启（注册表 Run 键）

## 结构

```
desktopApp/src/main/kotlin/io/github/wufei/yiqi/desktop/
├── DesktopApp.kt   单例（%APPDATA%/yiqi 库 + 托盘 + ScheduledExecutor 巡检 + Properties 偏好）
└── Main.kt         主窗口（侧栏+待办页+快速添加）+ EditorDialog + SettingsDialog（备份）+ NewListDialog
```

命令：`gradle.bat -p F:\20_projects\yiqi :desktopApp:run`（数据在 `%APPDATA%\yiqi\`）。
