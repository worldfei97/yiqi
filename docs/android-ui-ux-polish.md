# Android 端功能、界面显示与配色改进任务书

> **适用模块**：`androidApp`（必要时可复用 `shared` 已有能力，不破坏数据库 Schema 与同步契约）
> **基线环境**：基于当前仓库 `v1.0` 代码与模拟器（AVD `ReminderTest`，1080×2400，420dpi，Android 15）浅色/深色双模式实机巡检整理。

---

## 执行约束与验证要求（交接必读）

1. **离线构建**：所有 Gradle 命令一律带 `--offline`，环境路径遵循根目录 `AGENTS.md`：
   - `GRADLE_USER_HOME=F:\20_projects\tools\gradle-user`
   - `F:\20_projects\tools\gradle-8.9\bin\gradle.bat -p "F:\20_projects\yiqi" ... --offline`
2. **安装与保数据**：使用 `:androidApp:assembleRelease --offline` 产出带 `yiqi.keystore` 签名的 APK 覆盖安装，**不要使用 AGP `connected*` 任务**（会卸载清数据）。
3. **测试与验收**：
   - 修改完成后需跑通 `:shared:jvmTest --offline`（如有共享层改动）及 `:androidApp:assembleRelease --offline`。
   - 如涉及仪器测试或模拟器 UI 验收，需在 **浅色模式** 与 **深色模式**（`adb shell cmd uimode night no|yes`）下分别截图核验，并切换非蓝色强调色（如橙色/绿色）检查配色一致性。
   - **验收截图禁止入仓**（不要留在仓库内提交）。
4. **文档同步**：仅 UI/交互细节打磨无需改 `README.md`；若新增明显可见能力（如想法发图、待办自定义提醒），检查 `README.md` 描述是否保持一致。

---

## P0：显性 Bug、深色模式可读性与沉浸式显示修复

### P0-1. 修复全屏 `Dialog` 未启用边到边导致的状态栏/导航条深灰遮罩带

- **涉及文件**：
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/GlobalSearchDialog.kt`（约 L98–L106）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/HabitDetailSheet.kt`（约 L121–L126）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/NoteImages.kt`（约 L127–L131）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/NoteVideo.kt`（约 L127–L130）
- **现状问题**：
  - 四个全屏 `Dialog` 均使用 `DialogProperties(usePlatformDefaultWidth = false)` 但未设置 `decorFitsSystemWindows = false`，导致弹窗顶部状态栏与底部手势条区域露出深灰色 window scrim，与主界面沉浸式边到边体验割裂。
- **修改方案**：
  - 为上述四个全屏 `Dialog` 显式设置 `decorFitsSystemWindows = false`。
  - 确保弹窗根容器已正确处理 `statusBarsPadding()` 与 `navigationBarsPadding()`（以及 `GlobalSearchDialog` 的 `imePadding()`），并在 `Dialog` 的 `DialogWindowProvider` 窗口上同步系统栏图标深浅色（浅色页面用深色状态栏图标，纯黑的图片/视频查看器保持浅色状态栏图标）。
- **验收标准**：浅色与深色模式下打开全局搜索、习惯详情、图片预览、视频播放，状态栏与底部导航区均与页面背景无缝衔接，无灰黑遮罩带。

---

### P0-2. 修复深色模式多处「深字配暗底」低对比度与糖果色刺眼/发脏问题

- **涉及文件**：
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/ToyStyle.kt`（L58–L108、L310–L448）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/HabitEditorSheet.kt`（L618–L693）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/CalendarScreen.kt`（L140–L234）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/CalendarTimeline.kt`（L394–L413）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/EditorSheet.kt`（L819–L899）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/NoteEditorSheet.kt`（L840–L862）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/NotesScreen.kt`（L540–L572）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/IdeasScreen.kt`（L608–L625）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/HabitsScreen.kt`（L143–L184、L581–L645）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/HabitDetailSheet.kt`（L287–L320）
- **现状问题**：
  1. **深字配暗底（严重可读性缺陷）**：
     - `StepRoundButton`（`HabitEditorSheet.kt` L675/L690）：深色下背景为 `Toy.sky.copy(alpha = 0.25f)`（暗灰蓝），文字却硬编码 `Toy.macaronBlueDeep` (`#12405F`)，实机上 `+` 号几乎不可见。
     - `CalendarScreen` 今日未选中态（`CalendarScreen.kt` L210/L229）：深色下 `Toy.sky.copy(alpha = 0.45f)` 叠暗底却配 `Toy.macaronBlueDeep` 深藏青字。
     - `EditorToolPill`、`HabitToolPill`、`NoteToolPill` 激活态与 `CloudBubble`：深色下均用半透明浅底叠黑底配深色文字（`macaronBlueDeep` / `macaronMintDeep` / `#6B4E12`），对比度差且观感发灰发脏。
  2. **记事编辑器附件四色块发脏**：
     - `AttachAction`（`NotesScreen.kt` L553）深色下用 `fill.copy(alpha = 0.7f)` 配深色文字，实机呈现灰暗土黄/浊绿块。
  3. **深色下高亮度粉彩块光晕刺眼**：
     - `ToyFab`、`ToyChoicePill`（习惯页「今日」）、日历「月/周/日」与选中日、`DayPill`、`HabitPill`、`ToySavePill`、`ToyDialogConfirm` 在深色下直接复用浅色高明度粉彩（`#93CFF7` / `#CCEFDC` / `#9FDCBE` / `#FFB4A8`），与 `#111317` 近黑背景反差过强。
  4. **亮色习惯打卡对比度不足**：
     - `HabitCheckButton`（`HabitsScreen.kt` L607）与 `HabitDetailSheet` 月历已打卡格（`HabitDetailSheet.kt` L295）固定白色前景，若用户选择黄色 `#F2C94C` 或自定义浅色，白字/白勾难以辨认。
- **修改方案**：
  - 在 `Toy` 中为糖果色补齐成对的深浅色辅助方法（例如 `toyPillColors(kind, dark)`、`toyFabColors(kind, dark)`、`toyAttachColors(fill, ink, dark)`）：
    - **浅色模式**：保持现有柔和马卡龙底 + 深色字。
    - **深色模式**：
      - 半透明态控件（`StepRoundButton`、`AttachAction`、`EditorToolPill`、`HabitToolPill`、`NoteToolPill`、`CloudBubble`、日历「今日」未选中圆环）：参考 `FloatingPillBottomBar` 与 `IdeaActionChip`，统一用 **低透明度糖果底 (`0.18f–0.24f`) + 1dp 中透明度描边 + 明亮同色系文字/图标（如 `sky` / `mint` / `sunny` / `lavender` 或 `onSurface`）**，确保 WCAG AA（≥ 4.5:1）对比度。
      - 实心主控件（`ToyFab`、`ToySavePill`、选中胶囊、日历选中日）：深色下适当压低明度与饱和度，或使用深色主题色阶（见 P2-1 色彩体系收口），配高对比前景色。
  - `HabitCheckButton` 与 `HabitDetailSheet` 月历已打卡格的前景色改为根据 `habitColor.luminance()` 动态计算：`if (habitColor.luminance() > 0.55f) Color(0xFF1E2230) else Color.White`。
- **验收标准**：深色模式下巡检全部 4 个 Tab、三大编辑器（含展开工具栏与步进按钮）、日历（选中非今日日期看今日圆环）、想法摸头气泡与亮黄色习惯打卡，所有文字与图标清晰可读、无刺眼块与脏色块。

---

### P0-3. 修复 `TaskMascot` 旗面对勾越界与深色手臂色差

- **涉及文件**：
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/ToyStyle.kt`（L238–L300）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/YiqiMascot.kt`（L73–L78，供配色对齐参考）
- **现状问题**：
  1. 旗面三角形上斜边在 `x = px + 0.215w` 处纵坐标约 `top + 0.060h`，但对勾末端画到了 `top + 0.038h`，黑线直接穿出旗面顶边。
  2. `TaskMascot` 手臂/小手/旗面色写死 `0.5f + p * 0.5f`，未对齐 `YiqiMascot` 的 `bodyTop = blend(White, primary, 0.35f)` / `bodyBottom = blend(primary, primaryContainer, 0.25f)`，深色模式下手臂与暗蓝云朵身体形成明显发白接缝。
- **修改方案**：
  - 将对勾坐标完整收敛进三角形旗面内部（例如从 `(px + w * 0.045f, top + h * 0.072f)` → `(px + w * 0.082f, top + h * 0.102f)` → `(px + w * 0.155f, top + h * 0.056f)`，或适当加宽旗面高度并缩小对勾）。
  - 提取公共的云朵主体色计算（与 `YiqiMascot` 底部/中部一致，或同用 `bodyTop -> bodyBottom` 渐变/中值色），确保浅色与深色下小手臂与云朵无缝衔接；旗面填色可单独采用协调的浅底/描边并保证对勾对比度。
- **验收标准**：浅色与深色下待办空态截图，对勾完全位于旗面内，手臂与云朵无色差断层。

---

### P0-4. 修复日历页 `+` 未预填当前选中日期与子任务计数漏过滤软删

- **涉及文件**：
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/TasksScreen.kt`（L111–L188）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/CalendarScreen.kt`（L68–L85）
- **现状问题**：
  1. `CalendarScreen` 的 `selected` 日期私有在内部，`TasksScreen` 的 FAB 写死 `onEdit(-1L, null, null)`，导致日历选中其他日期后点 `+` 仍默认创建「今天」的待办，违背空态提示「点右下角 + 给这一天安排件小事」。
  2. `CalendarScreen.kt` L78 `selectAllSubs().executeAsList()` 未过滤 `.filter { it.deleted == 0L }`，已删除子任务被计入进度。
- **修改方案**：
  - 将日历当前选中日期 `selectedDate: LocalDate` 状态提升至 `TasksScreen`（或通过回调 `onSelectedDateChange` 同步给 `TasksScreen`）。
  - 当 `calendarMode == true` 时，FAB 点击按 `selectedDate` 构造默认 `prefillDue`（若为今天沿用 `defaultTodayDueMillis()`，若为其他日期取该日 `09:00`），传给 `onEdit(-1L, prefillDue, null)`。
  - 在 `CalendarScreen.kt` L78 补齐 `.filter { it.deleted == 0L }`。
  - （顺手增强）在日历顶部标题行或月/周/日切换栏旁增加「今天」快捷按钮（当当前视图不在今日或未选中今日时显示，一键跳回今日）；周/日时间轴中当日增加当前时刻横线指示器。
- **验收标准**：日历月视图点选任意未来/过去日期（如本月 20 日）后点右下角 `+`，新建待办弹窗的开始日期自动为该选中日期；切换回列表视图点 `+` 仍默认今天。

---

### P0-5. 修复记事编辑器 Markdown 阅读态切换隐蔽、重复按钮与键盘 Next 崩溃

- **涉及文件**：
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/NoteEditorSheet.kt`（L143–L150、L488–L631）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/NoteEditorSections.kt`（L52–L79）
- **现状问题**：
  1. 标题框 `KeyboardActions(onNext = { bodyFocus.requestFocus() })` 在 `reading == true` 时正文框未渲染，`bodyFocus` 未绑定会抛出 `IllegalStateException`。
  2. 打开已有 Markdown 记事默认进入阅读态，但「编辑」切换藏在默认折叠的「格式与更多操作」内部，且展开后 `MarkdownQuickBar`（L67）与 `FlowRow`（L577–L586）重复展示两套编辑/阅读切换按钮。
- **修改方案**：
  - 标题栏 `onNext` 中：若 `reading && bodyFormat == Markdown.FORMAT`，先将 `reading = false` 再延后聚焦，或仅在 `!reading` 时调用 `runCatching { bodyFocus.requestFocus() }`（`imeAction` 在阅读态下设为 `ImeAction.Done`）。
  - 当 `bodyFormat == Markdown.FORMAT` 时，将轻量的「阅读 / 编辑」切换胶囊直接放在标题/正文附近的常驻操作行（与「格式与更多操作」并排），无需展开即可一键切入编辑；并在正文阅读区点击空白/正文时提供便捷进入编辑的方式（不干扰清单 Checkbox 勾选与文本选择）。
  - 移除 `FlowRow` 中与 `MarkdownQuickBar` 重复的「编辑 / 阅读」两个 `TextButton`，只保留一处状态清晰的切换入口。
- **验收标准**：打开已有 Markdown 记事可一眼看到「编辑」入口；在标题栏按软键盘下一项/完成不会崩溃；展开「格式与更多操作」无重复的编辑/阅读按钮。

---

## P1：核心功能闭环与交互一致性补齐

### P1-1. 为「想法」底部捕获条补齐发图/拍照入口并完善编辑边界

- **涉及文件**：
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/IdeasScreen.kt`（L428–L604、L942–L972）
- **现状问题**：
  - 空态提示「写句话、发张图或按住说」且源码注释已预留位置，但 `CaptureBar` 缺少图片选择按钮，Android 无法新建带图想法。
  - `EditIdeaDialog` 允许把无附件想法保存成空字符串（显示为「（空想法）」）。
  - 想法转待办/归入记事后卡片直接消失，缺少轻提示反馈。
- **修改方案**：
  - 在 `CaptureBar` 胶囊左侧增加一个紧凑的选图图标按钮（`IcImage`，40dp 触控区），点击调起 `ActivityResultContracts.PickVisualMedia(ImageOnly)`（支持多选或单选）；将选中图片复制到 `app.mediaDir`、计算 `NoteUtils.sha256` 后暂存为 `pendingImages` 缩略图预览条（显示在胶囊上方，支持单张移除）。
  - 输入文字或存在待发图片时右侧切换为发送键，发送时调用 `IdeaActions.createIdea(app.db, input, attachments, now)` 一并落库（支持纯图片想法或图文混合想法）。
  - `EditIdeaDialog` 中，当 `trimmed.isEmpty()` 且该想法无附件时禁用「保存」按钮。
  - 想法成功转为待办/习惯/归入记事时，通过页面内 `SnackbarHost` 或轻提示浮条反馈结果（如「已转为待办」「已归入记事 · 未分类」）。
- **验收标准**：可在「想法」页直接选图发送纯图或图文想法，卡片正常展示缩略图与全屏预览，转记事时图片完整迁移。

---

### P1-2. 为待办编辑器补齐「提醒设置」UI

- **涉及文件**：
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/EditorSheet.kt`（L164–L170、L342–L385、L558）
  - 参考共享层：`shared/src/commonMain/kotlin/io/github/wufei/yiqi/core/Reminds.kt`
- **现状问题**：
  - `EditorSheet` 维护了 `reminders: List<Int>` 状态，但界面上无任何入口展示或修改，保存时永远隐式写成 `reminders.ifEmpty { listOf(0) }`，用户无法设置提前提醒或关闭提醒。
- **修改方案**：
  - 在 `EditorSheet` 的时间卡片（开始时间/结束时间下方）或工具胶囊行新增「提醒」配置项：
    - 默认新建时为 `listOf(0)`（准点提醒），支持多选或快捷选择常用偏移：`不提醒`、`准点 (0)`、`提前 5 分钟 (5)`、`提前 15 分钟 (15)`、`提前 30 分钟 (30)`、`提前 1 小时 (60)`、`提前 1 天 (1440)`。
    - 允许用户明确选择「不提醒」（即允许保存空列表 `emptyList()`，不再在保存时把空列表强制覆盖成 `listOf(0)`，仅在新建默认初始值给 `listOf(0)`）。
    - 卡片行展示当前提醒摘要（如「准点提醒」「提前 15 分钟」「不提醒」或「2 个提醒」）。
- **验收标准**：新建/编辑待办可修改提醒偏移或关闭提醒，重新打开编辑正确回显，保存后 `Reminders.rescheduleAll(app)` 按新偏移调度闹钟。

---

### P1-3. 统一三大编辑器的草稿保护与删除二次确认

- **涉及文件**：
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/HabitEditorSheet.kt`（L124–L151、L461–L467）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/EditorSheet.kt`（L522–L534）
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/NoteEditorSheet.kt`（L714–L724）
- **修改方案**：
  1. 为 `HabitEditorSheet` 接入与 `EditorSheet` / `NoteEditorSheet` 一致的未保存退出拦截（或 `EditorDraft` + `DraftExitDialog` + `BackHandler` + `confirmValueChange`），避免误划丢数据。
  2. 为 `EditorSheet` 与 `NoteEditorSheet` 底部「删除」按钮补上与列表左滑一致的二次确认 `AlertDialog`（提示「可在回收站恢复」），消除误触直接删除的风险。

---

## P2：色彩体系收口与 UI 细节打磨

### P2-1. 收口「强调色 (`Pal.accent`)」与「糖果手账色 (`Toy.*`)」的视觉分工

- **涉及文件**：
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/Pal.kt`
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/ToyStyle.kt`
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/EditorSheet.kt`
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/HabitEditorSheet.kt`
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/CalendarScreen.kt`
  - `androidApp/src/main/kotlin/io/github/wufei/yiqi/android/CalendarTimeline.kt`
- **现状问题**：
  - 切换 8 档强调色（如绿色/橙色/玫红）后，Switch、抽屉头、小栖会变色，但保存按钮 `ToySavePill`、`ToyDialogConfirm`、日历「月/周/日」与选中日、`DayPill`、`HabitPill`、`StepRoundButton` 仍写死 `Toy.macaronBlue`，导致跨色相冲突；默认蓝色下也同时出现靛蓝 `#4778EB` 与青蓝 `#93CFF7` 两种蓝。
- **修改方案**：
  - 明确两层色板职责：
    - **四域身份糖果色**（黄=想法、蓝=待办、绿=习惯、珊瑚=记事）：保留给底部导航栏、想法流转胶囊（转待办/转习惯/归入记事）、四域各自专属 FAB 与空态小装饰。
    - **通用主交互色**（`ToySavePill`、`ToyDialogConfirm`、日历月/周/日切换与选中日、`DayPill`、`HabitPill`、`StepRoundButton`）：改为跟随当前主题 `MaterialTheme.colorScheme.primary / primaryContainer / onPrimary / onPrimaryContainer`（浅色下可使用柔和混白的糖果化派生色，如 `blend(primary, surface, 0.22f)` 配深字，既保留柔和手账感又真正响应 8 档强调色）。
  - 浅色输入框底色 `Toy.inputFill`（`ToyStyle.kt` L79）由冷蓝灰 `#F4F6FA` 调整为暖纸灰（如 `#F4F0E7`），与 `Toy.cream` (`#FAF9F5`) / `Toy.paper` (`#FFFFFEFB`) / `Toy.line` (`#E6DDCC`) 保持暖色调一致。
  - 全局将 UI 层直接引用的 `Pal.danger`（分布于 `TasksScreen`、`IdeasScreen`、`HabitsScreen`、`NotesScreen`、`SettingsAuxScreens`、`SyncSettingsSection`、`ListMenu`）统一替换为 `MaterialTheme.colorScheme.error`，让深色模式自动生效高亮柔和红 `#FF6B6B`。

---

### P2-2. 统一组件语言与局部排版细节

1. **习惯编辑器组件与间距统一**（`HabitEditorSheet.kt`）：
   - 将 L239–L289 的 Material3 `FilterChip` 统一替换为 `ToyChoicePill`（或圆角胶囊），消除同一弹窗内矩形 `FilterChip`、圆角 `HabitPill`、描边 `HabitToolPill` 三种样式混搭。
   - 删除 L227–L229 重复的 `Spacer(12.dp)` + `Spacer(14.dp)`，合并为单一 `Spacer(14.dp)`。
   - 为 `HabitEditorSheet` 与 `NoteEditorSheet` 标题行对齐 `EditorSheet` 的视觉节奏（决定统一保留右上角 `SheetPeekMascot` 或统一精简标题栏）。
2. **记事编辑器附件四按钮均分铺满**（`NoteEditorSheet.kt` L654–L678）：
   - 将拍照/图片/视频/录音改为 `Row(horizontalArrangement = Arrangement.spacedBy(8.dp))` + 每个 `AttachAction` 使用 `Modifier.weight(1f)`，消除右侧约 1/3 留白（大字号下可保留 `maxLines = 1` + 适度内边距防换行）。
3. **抽屉选中态图标与圆角一致**（`MainActivity.kt` L425–L445、`ListMenu.kt` L192）：
   - 「全部记事 / 未分类」选中时图标 `tint` 改为 `if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant`，与待办/习惯行一致。
   - `DraggableListSection` 的条目圆角从 `10.dp` 统一为 `16.dp`，选中底色与系统项统一为 `primaryContainer`。
   - 顺手统一抽屉按钮无障碍描述：`IdeasScreen.kt` L181 的 `"抽屉"` 改为与其他三页一致的 `"打开导航抽屉"`。
4. **设置页与弹窗细节**（`SettingsScreen.kt`、`SyncSettingsSection.kt`、`CalendarTimeline.kt`）：
   - `SettingsScreen.kt` L753–L759 的 `importResult` 弹窗改为简短标题（如 `title = { Text("提示") }`）+ `text = { Text(msg) }`，避免长路径/多行汇总以 24sp 标题字号溢出。
   - `SettingsScreen.kt` L631–L676「强调色」弹窗补上「完成/关闭」按钮，选中色圈与外描边间增加 2dp 间距环更精致。
   - `SyncSettingsSection.kt` L186–L197 操作按钮行改为 `FlowRow` 防止大字号挤压；未配置服务器时占位提示补充局域网示例（如 `http://192.168.1.10:8742`）。
   - `CalendarTimeline.kt` L420–L438、L461–L480 周/日视图空态浮卡补上 `border = Pal.softCardBorder(MaterialTheme.colorScheme)` 与轻微阴影，避免浅色模式下与网格背景融成一片难以分辨边界。

---

## 验收清单

- [x] `:shared:jvmTest --offline` 全部通过（含新增 `TaskGrouper` 结束时间回归用例）
- [x] `:androidApp:assembleRelease --offline` 编译签名成功并覆盖安装至模拟器
- [x] **浅色模式（默认蓝色 + 切换到橙色/绿色各测一次）**：想法、待办、日历月/周/日、习惯、记事、三大编辑器、抽屉、全局搜索、设置页截图均无错位/截断/色相割裂
- [x] **深色模式**：重点核验步进按钮 `+`、日历「今日」未选中圆环、记事附件 4 按钮、三大编辑器工具胶囊、`TaskMascot` 旗面与手臂、`GlobalSearchDialog` 与 `HabitDetailSheet` 顶部状态栏/底部导航栏、危险红按钮对比度
- [x] **核心功能链路实测**：
  - [x] 想法页选图发送图文/纯图想法 → 转记事保留图片
  - [x] 日历选中非今日日期点 `+` → 预填该选中日期
  - [x] 待办编辑器设置「提前 15 分钟」与「不提醒」保存并重开回显正确
  - [x] 打开已有 Markdown 记事一键切编辑、标题栏按键盘 Next 不崩溃
  - [x] 习惯编辑器有未保存修改时防误关、待办/记事编辑器点删除有二次确认

---

## 验收记录（2026-11-27）

**环境**：模拟器 AVD `ReminderTest`（Android 15，1080×2400 / 420dpi），release 签名包覆盖安装；浅色、深色、蓝/橙/绿三档强调色。

**自动化**

- `:shared:jvmTest --offline`：通过（含 `SyncEngine` × 真实 `:server` 集成）。
- `:server:test --offline`：通过。
- `e2e\run-e2e.ps1 -Mode all -SkipGradle`：服务端 HTTP 12/12、产物 12/12（产物检查需清除 `JAVA_TOOL_OPTIONS`，否则 JDK 的 “Picked up…” 提示会被脚本误判为失败）。
- `:androidApp:assembleRelease --offline`、`:desktopApp:test --offline`：通过；APK 经 `apksigner verify` 校验。

**界面与交互逐项**

- P0-1：全局搜索、习惯详情、图片查看器均边到边，状态栏/手势条无灰黑遮罩带；视频查看器未单独截图，代码共用同一 `DialogProperties(decorFitsSystemWindows = false)` 路径。
- P0-2：深色下步进按钮 `+`、日历今日圆环、记事附件四按钮、工具胶囊、底部导航均清晰；习惯打卡前景按 `luminance()` 在深/浅墨色间切换。
- P0-3：待办空态旗面内对勾完整，手臂与云朵同色无接缝。
- P0-4：日历选中 11 月 20 日后点 `+`，编辑器开始时间预填「11月20日 09:00」；子任务计数已过滤软删。
- P0-5：Markdown 记事默认阅读态且常驻「编辑」，标题栏按 Next 不崩溃，格式面板无重复切换按钮。
- P1-1：选图 → 记想法 → 卡片缩略图 → 归入记事，图片完整保留，并出现「已归入记事」轻提示。
- P1-2：提醒面板支持不提醒 / 准点 / 5、15、30 分钟 / 1 小时 / 1 天多选；保存后重开回显「2 个」与「不提醒」。
- P1-3：待办、记事、习惯编辑器按返回均弹出未保存拦截；待办与记事删除均有「可在回收站恢复」二次确认。
- P2-1：强调色切换后开关、输入光标、FAB、日历选中态、同步按钮跟随变色；四域身份色保留。
- P2-2：强调色弹窗有「完成」，抽屉圆角/图标一致性、附件四按钮铺满、空态浮卡描边均已落地。

**本次验收发现并修复的问题**

- 桌面端内联快速添加把「无结束时间」写成 `end = 0`，`TaskGrouper` 的 `end ?: due` 因此得到 0，任务不进入任何分组（侧栏计数却为 1），列表显示空态；同一条记录还会显示「15:00–08:00」。
- 修复：分组与展示统一把 `end <= 0` 视为无结束时间；桌面内联添加写 `NULL`；数据库打开时归一历史 `end = 0`；备份导入、同步下发/上行同样归一。新增 `TaskGrouper` 与 `SchemaMigrations` 回归用例。

**未覆盖**

- Docker 镜像构建与 `docker compose up`：本机未安装 Docker，仅校验了 `Dockerfile` / `docker-compose.yml` 契约。
- 视频播放器全屏状态栏肉眼核验（代码路径同图片查看器）。
