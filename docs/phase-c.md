# 阶段 C · Android 端 Compose 重写

2026-11-13。第一批交付**核心闭环**：待办页 → 编辑器 → 提醒链路 → 抽屉清单 → 日历月视图 → 记事 → 设置/回收站。全部在模拟器（AVD ReminderTest，Android 15）实机驱动验收，仪器套件 PASS。同日第二批交付**功能对齐**（见文末），第一批 defer 清单全部清零。

## 第一批已验收（对照 legacy.md「已实现」清单）

| 屏/链路 | 状态 | 验收证据 |
|---|---|---|
| 待办页：快速添加 + 分组列表 | ✅ | 输入 `2026/12/25 15:00 meeting` → 预览「12月25日 15:00」→ 落「计划」组；行内 HH:mm |
| 编辑器 | ✅ | 全字段渲染；提醒对话框即时落库（行值当场变「提前 5 分钟」）；开始/结束/优先级/清单/重复 |
| 抽屉 | ✅ | 品牌区 + 固定五条 + 自定义清单（Work 创建即现）+ 记事清单区块 + 设置/新建清单 |
| 记事页 | ✅ | FAB 新建「hello note」→ 卡片列表 |
| 日历月视图 | ✅ | 6 行网格 + 今天高亮 + 圆点容量逻辑 + 选中日列表 + FAB（选中日预填） |
| 设置 | ✅ | 主题三档 / 通知标题开关（含状态行）/ 回收站入口（条数）/ 导入导出备份 |
| 回收站 | ✅ | 长按删除 → 软删 → 回收站「1 项」→ 恢复 → 回列表（「计划」组） |
| **提醒链路** | ✅ | 真机闹钟准点触发（22:19）→ 通知「意栖 / 你有一条提醒」带「完成 / 延后 10 分钟」；接收器三分支仪器 PASS |

仪器套件（`CoreInstrumentation`，`am instrument`）：schema v12 + 月末/DST + 展开去重 + 完成独立性 + 贪睡隔离 + **接收器 post/complete/snooze 分支** 全 PASS。

## 已知问题与环境结论

1. **模拟器激进冻结进程**（cached apps freezer）：应用后台数十秒即冻结，闹钟广播延迟投递到解冻。这是环境特性（真机前台/解锁使用模式不受影响），但**后续批次应评估 WorkManager 兜底或前台服务**——旧版同样场景依赖 setAndAllowWhileIdle，行为等价。
2. **导航互斥 bug（已修）**：设置 → 回收站时 `showSettings` 未清，`when{}` 先命中设置分支导致回收站进不去。教训：互斥页面状态用 `when` 命中序要跟状态转移一起设计。
3. uiautomator 看不到通知栏内容（SystemUI 排除），通知按钮验收只能截图定位坐标。
4. `am broadcast` 从 shell 无法投递 non-exported 接收器（静默丢弃）——测试接收器要走仪器内直接调用。
5. JetBrains icons 已从 CMP 1.8 退役：Android 模块直接用 `androidx.compose.material:material-icons-core:1.7.8`。

## 第一批明确 defer 的（下一批继续）

- 清单样式面板（HSV 色圈 / 20 图标 / 吸附规则）、置顶、拖动排序
- 批量操作（长按多选 / 改期 / 移动）、分组折叠、标题搜索
- 日历周视图与时间轴（时长色块）、月视图圆点已做但周/日时间轴未做
- 记事媒体附件（图片/视频/录音 + FileProvider 查看）
- 强调色四档、启动图标、「记一笔」快捷方式（长按桌面图标）
- 备份 SAF 层的 UI 端到端（备份 ZIP 逻辑已被 JVM 往返测试覆盖，仅剩系统文件选择器的人机验收）
- 开机恢复（BootReceiver 已注册实现，待重启场景实测）
- 通知标题开关的正文切换（逻辑同旧版全局开关，仪器未覆盖此分支断言）

## 结构

```
androidApp/src/main/kotlin/io/github/wufei/yiqi/android/
├── App.kt              应用单例（驱动/偏好/渠道/每日维护闹钟）
├── Reminders.kt        调度器 + AlarmReceiver（post/完成/延后/维护）+ BootReceiver
├── MainActivity.kt     三 tab 壳 + 抽屉 + 新建清单
├── Pal.kt / Ui.kt      语义色表 / 时刻格式化
├── TasksScreen.kt      快速添加 + 分组列表 + 任务行
├── EditorSheet.kt      共用详情 + ReminderDialog
├── CalendarScreen.kt   月视图 + 当日列表
├── NotesScreen.kt      记事卡片 + NoteEditorSheet
└── SettingsScreen.kt   设置 + TrashScreen + SAF 备份
```

## 命令

```bash
# 仪器套件（真机/模拟器）
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
adb install -r androidApp/build/outputs/apk/androidTest/debug/androidApp-debug-androidTest.apk
adb shell am force-stop io.github.wufei.yiqi
adb shell am instrument -w io.github.wufei.yiqi.test/io.github.wufei.yiqi.android.CoreInstrumentation
```

## 第二批已验收（2026-11-13 同日，第一批 defer 清零）

| 项 | 状态 | 验收证据（c2-* 截图已不入仓，文件名仅作记录标识） |
|---|---|---|
| 清单样式面板 | ✅ | c2-style/c2-icons：颜色页 8 预设 + HSV 色圈 + 明度滑条 + hex 输入；图标页 20 图标网格；确认后抽屉行即变绿星（c2-styled），落库持久 |
| 置顶 / 拖动排序 | ✅ | c2-pin「置顶」标签；c2-drag 拖柄下移一行交换，关抽屉重开顺序保持（sort 落库） |
| 批量操作 / 折叠 / 搜索 | ✅ | c2-batch 长按多选 + 底栏 全选/改期/移动/完成/删除；c2-collapse 逾期组折叠箭头翻向；c2-search 标题搜索扁平排序（第一批会话已验） |
| 周视图 / 日时间轴 | ✅ | c2-week2 周七列 12/25 列 15:00 色块；c2-day2 日视图小时网格 + 自动滚到首任务前一小时 + 块内标题 |
| 记事媒体附件 | ✅ | c2-note 编辑页 jpg/m4a/mp4 三附件行；SAF 选图/选视频（Downloads）、录音权限弹窗→停止→落附件；m4a  MediaPlayer 播放、mp4 FileProvider 跳 Photos 播放；c2-notecard 卡片元信息「1 张图片 · 1 段视频 · 1 段录音」 |
| 强调色 / 启动图标 / 记一笔 | ✅ | c2-accent2/3 四档对话框、持久化、**不重启即时换色**；c2-shortcut 长按桌面图标出「记一笔」；c2-quickadd 快捷方式直达快速添加聚焦 |
| 备份 SAF 端到端 | ✅ | 导出→系统保存框 Downloads/yiqi-backup.zip（66.5KB）→「已导出」；导入→选同包→「已导入 5 条任务、2 条记事」+ 导入前安全副本路径 |
| 开机恢复 | ✅ | `adb reboot` 后 BOOT_COMPLETED 投递 BootReceiver（dumpsys broadcasts +34s），DAILY_MAINTENANCE 与 12/25 提醒闹钟重建（dumpsys alarm） |
| 通知标题分支 | ✅ | 仪器套件新增双分支断言（show_title 开/关 → EXTRA_TEXT 标题/「你有一条提醒」）PASS |

### 第二批修掉的三个真 bug

1. **拖动排序手势中途死亡**：行循环无 `key(id)`，交换后组合槽位移导致 `pointerInput` 协程重启，`onDragEnd` 永不触发→不落库。修：`key(id)` 包裹行；阈值改用 `LocalDensity` 换算的像素行高（原来拿 dp 数比像素）。
2. **日视图打开在 0:00 且无小时刻度**：15:00 的块在首屏外，整屏空白。修：`DayView` 自动滚到首任务前一小时（无任务 8:00），`DayTimeline` 日视图加 24 条小时线 + 刻度。
3. **强调色不即时生效**：`Pal.accent` 是普通 var，Compose 不订阅。修：改 `mutableStateOf` 支撑，设置页 bump 后全 UI 即时换色。

### 环境结论（补充）

- 模拟器上已装包是 **debug 签名**：覆盖安装用 `assembleDebug`；拿旧工作区 yiqi.keystore 签 release 会 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。release+keystore 纪律针对真机旧数据迁移场景。
- `adb reboot` 曾使 swiftshader 模拟器进程段错误（exit 139）——重启模拟器即可，guest 数据不丢；BootReceiver 验收以冷启动为准。
- `adb shell input text` 不支持中文（本镜像 NPE）；中文输入验收改用既有数据或 ASCII。DocumentsUI 的 Recent 不索引 adb push 的文件，走 Show roots → Downloads。
- 新增文件：`ListStyle.kt`（色圈/图标面板）、`ListMenu.kt`（清单菜单 + 可拖抽屉区块）、`CalendarTimeline.kt`（重叠分列 + 周/日时间轴）。

## 后续演进与当前定稿（2026-11-19）

在第一、二批验收基础上，结合真机实测与产品打磨，Android 端结构与交互定稿如下：

1. **三域模型收敛**：
   - 确立「想法 / 待办 / 记事」三域：待办不再划分自定义清单，统一按「今天 / 最近 7 天 / 计划 / 无日期 / 已完成」智能分组与日历管理；自定义清单专属于「记事」域。
   - 待办编辑页移除「提前提醒」多选行，设了开始时间默认按「准时」提醒（`shared` 与备份协议仍保留多提醒字段兼容）；开始/结束时间选择器默认键盘输入精确分钟，支持切换表盘。
2. **提醒口径与强提醒链路升级**：
   - `ReminderScanner.triggerOf` 改为**优先按开始时间 `due` 触发**（即使设置了结束时间 `end` 也以开始时间为准，贪睡 `snooze` 仍优先）。
   - 闹钟调度升级为系统 `AlarmManager.setAlarmClock`；新增 `ReminderAlarmService`（闹钟音频通道持续循环响铃与震动，时长 30/60/120 秒可配，支持在设置中切回普通通知）、`ReminderAlarmActivity`（锁屏亮屏全屏操作页）、`KeepAliveService`（后台常驻守护开关）及 `ReminderMaintenanceJob`（系统 `JobScheduler` 15 分钟周期巡检 + 最近 30 分钟漏提醒补发，替代原评估的 `WorkManager`）。
   - 设置页补齐 Android 12+ 精确闹钟权限（直接查询 `AppOpsManager`）、Android 14+ 锁屏全屏提醒权限、电池优化白名单、应用详情自启动引导及「5 秒强提醒测试」诊断入口。
3. **媒体与视觉体验升级**：
   - 记事视频改为应用内播放器（`NoteVideoViewer`，支持进度条、点击显隐控制与返回键/侧滑返回退出），并统一图片/视频删除与文件名显示。
   - 界面升级为柔彩大圆角卡片 + 悬浮胶囊底栏 + 矢量小角色「小栖」（`YiqiMascot`），8 档强调色实时联动 App 内品牌图标（`BrandTileBrush`）；新增「界面动效」开关（默认动态 / 可切静态）。
   - 新增原生卡片删除粒子消散引擎（`DissolveEngine.kt`：Android 13+ AGSL `RuntimeShader`，API 26–32 自适应网格 `Canvas` 批量粒子降级），仅用于卡片删除，900ms 消散完成后再提交删除与列表补位。
4. **代码拆分**：
   - 记事编辑器拆入 `NoteEditorSheet.kt`；设置辅助项与回收站拆入 `SettingsAuxScreens.kt`。
   - 当前正式包产物命名为 `yiqi-0.2.apk`（`versionName` 后续可随发版同步升级）。
