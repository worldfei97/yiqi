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

## 第二批（D-2，2026-11-13）

| 项 | 结果 |
|---|---|
| 编辑器 Dialog 固定尺寸（440x600dp，禁滚动） | ✅ 六行全可见，坐标确定性恢复，提醒行一次命中 |
| 三 pane 导航（任务/记事/日历）+ 侧栏记事清单区块 | ✅ 日历月视图桌面渲染验证（13 日 3 圆点 + `+2`，选中日列表完整） |
| `ReminderScanner` 触发口径上提 shared（贪睡/结束时间/软删语义） | ✅ 5 用例，JVM 回归 62/62 |
| 提醒 Toast 60s 驻留 | ✅ 提醒场景比 15s 更合理 |
| **MSI 打包** | ✅ `yiqi-0.1.0.msi` 77MB（内置 JRE） |

### MSI/WiX 获取路径（网络受限环境的解法）

GitHub release 资产被网络重置（`downloadWix` 任务失败）。解法：**nuget.org 可达**，`Wix` 3.11.2 包内含完整 WiX3 工具链：

```bash
curl -sL https://api.nuget.org/v3-flatcontainer/wix/3.11.2/wix.3.11.2.nupkg -o wix.nupkg
# 解压 tools/* 到 F:\20_projects\tools\wix3
WIX_PATH="F:\20_projects\tools\wix3" JAVA_TOOL_OPTIONS="-Dcompose.desktop.application.downloadWix=false" \
  gradle.bat :desktopApp:packageMsi
```

### 验收方法教训

1. **`adb shell date` ≠ Windows 主机时钟**（模拟器时钟漂移数小时）——桌面验收必须用 `PowerShell Get-Date`。
2. 活跃真机上 UI 自动化三重干扰：DPI 缩放、拼音 IME 吃注入键、**用户环境焦点漂移**（点击/键盘落进别的窗口）。桌面 Toast 由真实提醒数据触发的实拍留待 D-3：改用 **MSI 安装版人工验收**（双击安装 → 手动输入中文（IME 已在阶段 A 验证）→ 等触发），无 gradle 控制台与焦点竞争。

## 第三批（D-3，2026-11-13）

交付：**清单管理 UI + 开机自启 + 全局快捷键 + 修复打包版启动崩溃**，MSI 重打 74.3MB。

d3-* 截图是验收当时的临时产物、已不入仓，下表里的文件名仅作记录标识。

| 项 | 结果 | 证据 |
|---|---|---|
| 清单管理（重命名/删除，删除回落收集箱） | ✅ | 侧栏「管理清单」入口；建 TestList→改名 Renamed→删除，任务回落收集箱「无日期」组，截图链 d3-created/renamed/delconfirm/fallback3 |
| 开机自启（HKCU Run 键） | ✅ | 设置页开关；开→`Run\yiqi="…\yiqi.exe"`（带引号），关→键删除，PowerShell 读注册表往返取证 |
| 全局快捷键 Ctrl+Alt+Y | ✅ | RegisterHotKey+GetMessage 泵；日历 pane 注入热键→切回收集箱+快速添加聚焦描边，d3-hotkey.png |
| Toast 真实提醒触发（风险 #2 收尾） | ✅ | toastprobe 提前 1 分钟→巡检 `SWEEP firing/fired r=12`→右下角「意栖/你有一条提醒」，d3-toast.png |
| shared 回归 / Android 回归 | ✅ | JVM 62/62；新增 `unassignNotes` 后两端编译通过 |

### 抓到并修复的真 bug：打包 runtime 缺 java.sql

`createRuntimeImage` 的 jlink 模块在 CMP 1.9.0 写死为 `java.base/desktop/logging/jdk.crypto.ec`，**不含 java.sql**→SQLDelight JDBC 在打包版启动即 `NoClassDefFoundError: java/sql/DriverManager`。**D-2 的 MSI 其实一启动就崩**（当时只打包没实跑，故未暴露）。`AbstractJLinkTask.modules` 的 add/set 均不生效（参数写死）。修法：`createRuntimeImage` 加 `doLast`，用宿主 jlink 以含 `java.sql,java.naming,java.management,jdk.unsupported` 的全量模块重链同一输出目录（durable，每次构建生效）。修后 app-image exe 实跑启动+巡检正常，MSI 用同一 runtime 重打。

### 验收方法教训（本批新增）

1. **活跃游戏抢前台+盖屏幕中央**：对话框居中落在游戏覆盖区，点击/截图全落进游戏。对话框级验收必须等安静桌面（用户最小化游戏后一次验完）。
2. 猜坐标不可靠：`GetWindowRect`（按 PID EnumWindows 定位）算关闭按钮精确坐标；侧栏未被盖的左半可可靠点击。
3. PowerShell 坑：`DllImport` 调 `FindWindowW` 必须 `CharSet.Unicode`（默认 ANSI marshaling 致 hwnd=0）；`$Pid` 是只读自动变量；`[uint32]` 不收负数（滚轮用补码 4294966936）；中文窗口标题用码点构造避开无 BOM 编码坑。
4. 中文输入走剪贴板粘贴（`Set-Clipboard`+Ctrl+V）绕过 IME 吃注入键，「今天 20:07」解析正常。

### 结构增量

- `Main.kt`：`ManageListsDialog`（行内重命名+删除确认）、Sidebar「管理清单」、SettingsDialog 自启开关+热键提示、QuickAddRow 聚焦器。
- `DesktopApp.kt`：`startHotkey`（RegisterHotKey/GetMessage）、`launcherPath/autostartEnabled/setAutostart`（Advapi32Util）、`quickAddSignal/onHotkey`。
- `shared/notes.sq`：`unassignNotes`（删记事清单回落）。
- `desktopApp/build.gradle.kts`：JNA（jna-platform-jpms 5.13.0，与 dorkbox 同版）+ createRuntimeImage doLast 重链。
