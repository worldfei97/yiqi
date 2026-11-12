# 阶段 C · Android 端 Compose 重写（第一批）

2026-11-13。第一批交付**核心闭环**：待办页 → 编辑器 → 提醒链路 → 抽屉清单 → 日历月视图 → 记事 → 设置/回收站。全部在模拟器（AVD ReminderTest，Android 15）实机驱动验收，仪器套件 PASS。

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
