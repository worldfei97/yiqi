# Windows 桌面端 UI/UX 优化与信息层级重构

> **适用模块**：`desktopApp`（Windows / Compose for Desktop）
> **版本口径**：源码 `1.0.0`、数据库 Schema v9、离线备份 schema 19、同步协议 v2。
> **范围边界**：本次仅重构桌面端 UI/UX 与纯逻辑布局策略，未修改数据库 Schema、迁移、shared 业务逻辑、server、同步协议、备份格式、Android UI、应用图标源文件或依赖版本。
> **配套文档**：[Windows 端 UI 设计与交互规范（Phase 3–6）](windows-ui-guidelines.md)、[Windows 端多项目管理指南](windows-project-management.md)、[测试与验证](development/testing.md)。

---

## 一、设计目标

围绕「内容优先、高频直达、低频收纳、降低视觉噪音」对意栖（yiqi）Windows 桌面端完成信息层级与视觉重构：

1. 打开页面即可看到主要工作内容，减少顶部工具条与教学横幅堆叠。
2. 保留温暖、柔和、圆润的品牌气质及四域颜色身份（想法 / 待办 / 习惯 / 记事）。
3. 合并重复导航入口，精简左侧栏信息密度。
4. 默认取消普通列表项与卡片的完整重描边，改用背景色阶、间距与细分隔线。
5. 确保所有被收纳或移动的既有业务功能均有明确、可发现的替代入口，不产生功能回退。

---

## 二、统一视觉规范与对比度修复

### 2.1 设计令牌（`DesignTokens.kt`）

在完全保留原有令牌数值与现有测试约束的前提下，补充了统一的中性间距、圆角与动效常量：

- 新增：`groupTitle = 13.5.sp`、`listRowRadius = 8.dp`、`controlGap = 6.dp`、`blockGap = 14.dp`、`MOTION_FAST_MS = 140`、`MOTION_NORMAL_MS = 160`。
- 保留：`pageTitle = 22.sp`、`sectionTitle = 16.sp`、`taskTitle = 14.5.sp`、`body = 13.5.sp`、`caption = 12.sp`、`button = 10.dp`、`card = 12.dp`、`panel = 14.dp`、`chip = 8.dp`、`comfortableRowMinHeight = 54.dp`、`compactRowMinHeight = 40.dp`。

### 2.2 轻量表面色阶（`Pal.kt`）

新增无边框/轻边框组件共用的表面色阶与分割线：

| 语义 | 浅色 | 深色 | 说明 |
|---|---|---|---|
| `subtleSurfaceBg` | `#F3F0E9` | `#231E18` | 搜索框、轻量筛选按钮、属性触发器默认底色 |
| `hoverSurfaceBg` | `#ECE7DD` | `#2B251E` | 无框列表行与按钮悬停底色 |
| `pressedSurfaceBg` | `#E8E2D8` | `#332C24` | 按下态底色 |
| `subtleCardBorder` | `outlineVariant @ 0.50` | `outlineVariant @ 0.50` | 浮层/设置组弱描边 |
| `hairlineDivider` | `outlineVariant @ 0.55` | `outlineVariant @ 0.55` | 极细列表分隔线 |

> **实际修复的对比度问题**：初版浅色 `pressedSurfaceBg` 为 `#E2DCD0`，对次要文字 `#6B6459` 对比度仅 `4.28:1`（未达 WCAG AA `4.5:1`）。经 `DesktopUiRefinementTest.settingsCategoriesAndSubtleSurfaceContrastPass` 检出后调整为 `#F3F0E9`（`5.14:1`）/ `#ECE7DD`（`4.74:1`）/ `#E8E2D8`（`4.54:1`），浅深双主题下 `onSurface` 与 `onSurfaceVariant` 均 `>= 4.5:1`。

### 2.3 新增纯逻辑策略与通用组件

- `DesktopRefinedUiPolicy.kt`（零 Compose/AWT 依赖，可独立单测）：工具栏宽窄分级 `resolveTasksToolbarLayout`、筛选摘要与可关闭标签 `summarizeTaskFilters`、五态空态判断 `resolveTaskEmptyKind`、快速添加展开与预设摘要 `shouldExpandQuickAddControls` / `quickAddPresetSummary`、侧栏选中态语义 `isSidebarHabitsActive` / `isSidebarProjectsOverviewActive` / `isSidebarProjectActive`、记事专注会话 `NoteFocusSession`、设置分类 `SettingsCategory`（7 项）与 `isWideSettingsLayout`。
- `DesktopCommonComponents.kt`：`DesktopToolbarIconButton`、`DesktopSubtleButton`、`DesktopRemovableFilterChip`、`DesktopSectionHeader`、`DesktopHelpTooltipIcon`、`DesktopFloatingFeedbackHost`、`DesktopPropertyTrigger`。

---

## 三、各页面调整与入口迁移对照

### 3.1 左侧导航栏（`Main.kt`）

- 品牌头精简为 **Logo + 意栖 + 折叠按钮（`Ctrl+\`）**；标语「意有所栖，行有所归」保留于设置页「关于意栖」，移除品牌头常驻动画小栖（保留空态与桌宠）。
- 合并重复项目入口为单一「**项目**」分组：左箭头折叠/展开（复用 `"projects"` 偏好）、名称进入全部项目总览、右侧 `+` 新建项目；保留前 8 项与「展开剩余 (N)」、拖拽排序、置顶与右键菜单。
- 合并习惯为单一「**习惯**」入口（今日/全部视图均保持选中），页面内提供「今日 / 全部」切换。
- 移除记事底部重复「新建记事清单」行，保留分组头 `+` 与紧凑侧栏入口。
- 未选中导航项移除彩色图标背景块，数量角标降噪为轻量文字。
- 底部改为单行状态区（`本地模式` / `已同步 HH:mm` / `正在同步…` / 红色 `同步失败` 含完整错误 Tooltip），点击失败状态直达设置页「账号与同步」。

### 3.2 待办首页（`TasksPane.kt`）

- 单行顶栏：标题（+轻量计数）、计划页「优先级 / 列表」切换与帮助 Tooltip、页面搜索（窄窗折叠为图标，`Ctrl+F` 自动展开）、筛选按钮（带激活数徽标）、统一「视图」菜单、`新建待办`。
- 「今天」「未来 7 天」「计划」的组合筛选按需展开，已选条件可单独移除。切出这些视图时清理组合筛选。「已完成」提供独立的「有子任务」开关。
- 五态空态：明确区分无待办、搜索无匹配、筛选无匹配、搜索+筛选共同无匹配、全部完成；提供「清空搜索 / 清除筛选」操作；无筛选时保留未来 7 天空日拖拽目标。
- 单行 40dp 快速添加条：未聚焦且空白时隐藏预设胶囊；聚焦、有草稿、非默认预设、菜单或 `#项目` 补全打开时行内展开日期/项目选择（保留 IME 组合态保护与防连击）。
- 待办行使用细分隔线、悬停浅底色和键盘焦点描边，标题前保留今日重点星标。宽列表为悬停操作预留位置，窄列表可通过行尾菜单操作，时间和提醒保持可见。
- 右键/更多菜单：改期（今天/明天/+1h/下周/自选）与优先级（高/中/低）改为菜单内横排快捷芯片，减少菜单垂直长度。
- 底部悬浮 `DesktopFloatingFeedbackHost` 承接撤销条与状态提示，不挤压上方列表。

### 3.3 项目总览与项目详情（`ProjectsPane.kt` / `ProjectDetailLayoutPolicy.kt`）

- 项目详情头部精简：单一色点标题行、单行摘要行（主任务/子任务/待规划/逾期/目标日期）与「**概览 ▾**」按需展开区（含描述、双进度条、统计与下一项待办，按视口高度上限独立滚动）、视图切换（列表/看板/日历/优先级/连接图）+ 「**关联记事**」按钮 + `新建待办`、项目快速添加（**默认待规划 `due = null`，未排期不进日程也不触发提醒**）。
- 新增右侧资料抽屉 `ProjectLinkedNotesDrawer`（接入 `Main.kt` 右抽屉槽位，与待办/习惯抽屉互斥并遵守草稿确认）：支持查看、关联已有、新建并关联、解除关联（带撤销，不删原始记事与附件）。
- `ProjectDetailLayoutPolicy` 保留既有 `forHeight`，新增 `forViewport(heightDp, widthDp, viewMode, overviewExpanded, notesDrawerOpen)` 保护工作区占比与低高度/窄窗口可读性。
- 项目总览卡片与筛选胶囊降框减线，保留完整创建/编辑/模板/归档/完成/恢复/删除能力；原「旧版待办转项目」文案去历史化为「**待办批量转项目**」，从状态筛选行与待办「视图」菜单移入项目总览右上角 `⋯` 菜单（有候选且总览为空时亦在空态提供轻量按钮）。

### 3.4 待办编辑器（`TaskEditorDialog.kt`）

- 顶部整合 `⋯` 更多菜单与 `×` 关闭按钮。
- 常用属性改为快捷日期标签 + 响应式 2 列 / 1 列 `DesktopPropertyTrigger`（日期与时段详情、提醒、优先级、所属项目），紧接子任务与备注。
- 当执行状态为「等待反馈」、已设跟进日期或为非默认状态时主动显示；常规执行状态、清单归属与关联记事收纳于「**更多属性**」（已有匹配记事时自动展开）。
- 保存时一并提交下级子任务输入框中的非空内容并保留父级。退回想法前如有修改，可保存并退回、放弃修改并退回或继续编辑。批量退回包含当前编辑任务时，需先关闭编辑器。
- 托盘退出时统一检查待办与记事草稿，支持保存并退出、放弃并退出或继续编辑。点击主窗口关闭按钮仍会隐藏到托盘。

### 3.5 记事编辑器与专注写作（`NotesPane.kt` / `NoteEditorPanel.kt`）

- 当内容区窄于 820dp 时，正在编辑的记事保持打开，点击「返回记事列表」可保存、放弃修改或继续编辑。清单名过长时省略显示，悬停可查看全名。

- 记事顶栏收敛为单行：所属清单、置顶标识（已置顶时）、`MD`/`TXT` 格式标识、保存状态、编辑/分栏/阅读切换、`专注`/`退出专注`、`⋯` 更多菜单。
- 新增临时专注写作模式（快捷键 **`Ctrl+Shift+F`**，仅在记事页且无模态弹窗时生效）：隐藏左侧全局导航与中间记事列表，居中扩展正文宽度（单列编辑最大 `860dp`）；不覆盖持久化侧栏偏好；不卸载 `NoteEditorPanel`，保留光标、选区、滚动与未保存草稿。
- `Esc` 优先关闭抽屉与弹窗，再退出专注模式，不绕过未保存确认。
- 记事列表为时间与操作按钮留出空间，清单名省略时可悬停查看。删除记事统一收进编辑器右上角更多菜单，删除前需要确认。阅读模式下隐藏编辑工具；编辑/分栏模式下 Markdown 工具栏改为单行可折叠并带溢出菜单；移除阅读态常驻教学提示。

### 3.6 其他页面视觉降噪

- `IdeasPane.kt`：有内容时移除常驻「灵感暂存池」大横幅；新增搜索无结果空态（含「清空搜索」）；轻量化卡片与操作芯片描边。
- `HabitsPane.kt`：副标题精简为 `今日 X/Y` + 帮助 Tooltip；轻量化卡片（已完成项降权，编辑/删除在悬停/聚焦/右键菜单可见）；去边框筛选胶囊。
- `CalendarPane.kt`：移除常驻拖拽教学条，改为 `DesktopHelpTooltipIcon`；月历工作区窄于 680dp 时采用上下布局。日视图按每列至少 112dp 计算并排列数，超出时将重叠时段收为一组，点击即可逐条选择编辑。
- `PlanQuadrantsBoard.kt`：列底色改为 `Pal.subtleSurfaceBg(dark)`，仅拖拽高亮时显示边框，轻量化快速添加行（为保护既有离屏点击坐标测试，未改动 `ProjectQuadrantViews.kt`）。

### 3.7 设置页分类重构（`SettingsAndTrashPanes.kt` / `SyncSettingsSection.kt`）

- 拆分为 **7 个分类**：外观与布局、提醒与系统、快捷键（含 `Ctrl + Shift + F`）、桌面桌宠、账号与同步、数据与备份、关于意栖。
- 宽屏（`>= 780dp`）采用 184dp 左侧分类导航 + 右侧可滚动内容；窄屏改为顶部横向分类标签，溢出时可用左右箭头翻页，缩放和切换时自动显示选中项。
- 提升 `SyncSettingsFormState` 与表单状态至 `SettingsPane` 顶层，切换分类不丢失草稿也不打断正在执行的登录/同步/备份协程。

### 3.8 功能入口迁移对照表

| 原入口 | 新入口 |
|---|---|
| 侧栏品牌头标语「意有所栖，行有所归」 | 设置 → 关于意栖 |
| 侧栏「查看全部项目」 | 点击左侧「项目」分组名称 |
| 侧栏底部「新建项目」 | 「项目」分组头右侧 `+` |
| 侧栏底部「新建记事清单」 | 「记事」分组头右侧 `+`（紧凑侧栏亦保留） |
| 侧栏「习惯」子菜单（今日 / 全部） | 合并为单一「习惯」入口，页面内「今日 / 全部」切换 |
| 侧栏底部独立同步状态卡片 | 底部单行状态区（失败时红色「同步失败」，点击直达「账号与同步」） |
| 待办常驻密度切换（舒适 / 紧凑） | 待办顶栏「视图」菜单 |
| 待办常驻多选按钮 | 待办顶栏「视图」菜单 |
| 待办常驻筛选胶囊行 | 待办顶栏「筛选」弹出面板（有生效筛选时显示已选标签） |
| 待办右键菜单平铺改期 / 优先级项 | 右键 / 更多菜单内横排快捷操作芯片 |
| 项目总览筛选行 / 待办「视图」菜单中的「旧版待办转项目」 | 改名「待办批量转项目」并移入项目总览右上角 `⋯` 菜单（有候选且总览为空时在空态展示；单条右键「转换为项目…」保留） |
| 项目详情常驻双进度与下一项待办卡片 | 摘要行「概览 ▾」按需展开区 |
| 项目详情常驻关联记事整行卡片 | 视图行「关联记事」按钮打开右侧资料抽屉 |
| 待办编辑器平铺清单 / 常规执行状态 / 关联记事 | 编辑器「更多属性」（等待反馈、跟进日期与已有匹配记事时自动展开） |
| 记事顶栏常驻格式转换 / 置顶 / 导出 `.md` | 记事顶栏 `⋯` 更多菜单 |
| 记事专注写作 | 记事顶栏「专注」按钮或 `Ctrl+Shift+F` |
| 日历页常驻拖拽教学文案 | 顶栏问号帮助 Tooltip |
| 设置页单页长滚动列表 | 设置页 7 分类导航（宽屏左侧 / 窄屏顶部横向标签） |

---

## 四、响应式策略与自动化验证结果

### 4.1 已执行的验证命令与结果

- `powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify.ps1 -Offline`：
  - `doc-check self-test`：PASS（`exit=0`）
  - `yaml-check self-test` & `yaml-check repository`：PASS（5 个 YAML 文件，`actionlint` 未安装仅做结构校验）
  - `gradle tests/build`：PASS（`exit=0`；含 `:shared:jvmTest`、`:desktopApp:test`、`:server:test`、`:androidApp:assembleDebug`、`:desktopApp:createDistributable`、`:server:installDist`）
    - `desktopApp`（`build/verification/desktop/test-results/test`）：**25 suites，161/161 通过**（0 失败 / 0 错误 / 0 跳过；其中新增 `DesktopUiRefinementTest` 9/9 通过）
    - `shared`（`shared/build/test-results/jvmTest`）：**38 suites，396/396 通过**（0 失败 / 0 错误 / 0 跳过）
    - `server`（`server/build/test-results/test`）：**2 suites，16/16 通过**（0 失败 / 0 错误 / 0 跳过）
  - `e2e server tier all`：PASS（**12/12 通过**）
  - `release rehearsal`：PASS（**15/15 通过**；签名 APK 与 WiX MSI 因当前为便携包演练/无 WiX 跳过）
  - `git diff --check`：PASS（clean）
  - `doc-check repository`：首次执行因本文件尚未创建而报错 3 条断链，补写本文件后已单独复跑确认通过（见交付记录）。

### 4.2 离屏渲染与纯逻辑覆盖

`DesktopUiRefinementTest.kt` 基于内存 SQLite 与 `ImageComposeScene` 完成了以下自动化覆盖：

- 工具栏宽窄分级、筛选计数与可关闭标签、五态空态判断、快速添加展开条件与预设摘要。
- 侧栏项目/习惯选中语义与 `NoteFocusSession` 状态保持。
- `ProjectDetailLayoutPolicy.forViewport` 工作区高度保护。
- 7 个设置分类、宽窄阈值（`780dp`）及浅/深色 `subtle / hover / pressed` 表面色 WCAG 4.5:1 对比度。
- `TasksPane` 离屏渲染：`840×580@1.0`、`1280×720@1.0 / 1.25 / 1.5`、`1920×1080@1.0`（浅色与深色）。
- `ProjectsPane`（总览与详情）、`NotesPane`（普通与专注模式）、`IdeasPane`、`HabitsPane`、`CalendarPane` 离屏渲染：`840×580` 与 `1280×720`（浅色与深色）。

> 注：`SettingsPane` 会直接调用 `DesktopApp.listAutoBackups()`、`DesktopApp.autostartEnabled()` 与 `DesktopApp.syncEngine` 读取本机 `%APPDATA%\yiqi`，为严守不触碰用户真实数据的约束，刻意未放入无隔离的 JVM 离屏渲染测试。

---

## 五、已知限制与未实测项

1. **真实交互窗口未启动验收**：本次在无交互桌面的自动化环境下未人工启动 `yiqi.exe` 进行真实鼠标拖拽、中文输入法候选上屏、右键菜单边界、托盘退出恢复与视觉截图比对；上述场景仅完成代码检查与 JVM/离屏渲染验证。
2. **多 DPI 与多显示器实机切换未验证**：`1280×720` 下的 `1.0 / 1.25 / 1.5` 缩放仅经 `ImageComposeScene` 离屏渲染验证，真实 Windows 100%/125%/150% DPI 切换与多屏拖拽需在桌面环境补充回归。
3. **量化像素目标未做人工逐项量尺**：如 `1280×720` 下舒适模式可视任务行数（目标 ≥ 7 条）、待办顶栏实测渲染高度（目标 ≤ 120dp）、项目头部实测高度（目标 ≤ 180dp）需在实机窗口中进一步测量确认。
4. **遗留编译警告**：`desktopApp` 仍存在若干既有弃用 API 警告（`Icons.Filled.KeyboardArrow*`、`monthNumber`、`dayOfMonth` 等），本次为控制改动范围未做无关清理。
5. **发布产物边界**：未执行签名 APK、WiX MSI 与 Android 仪器测试（本轮未修改 Android 端，也不操作真实设备）。
