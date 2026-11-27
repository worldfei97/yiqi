package io.github.wufei.yiqi.android

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.os.Bundle
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.YiqiDatabase
import io.github.wufei.yiqi.notes.IdeaActions
import kotlinx.datetime.LocalDate
import java.util.UUID

/**
 * 仪器层冒烟（v1.0 四域验证）：在真机 SQLite 上验证
 * schema v5 (`PRAGMA user_version == 5`)、`ideas` / `IdeaActions` 三向流转与 `returnTaskToIdea`、
 * `habits` / `habit_logs` / `HabitMath`（含 12 月跨年日历）、`Reminds.replace` 墓碑与 `setSnooze`、
 * 以及 `AlarmReceiver` 通知/完成/延后/标题隐私分支。
 * 实跑走 `am instrument` + 同密钥重签流程（见 AGENTS 验证纪律）。
 */
class CoreInstrumentation : Instrumentation() {
    private var editorUiMode: String? = null

    private fun check(ok: Boolean, message: String) { if (!ok) throw AssertionError(message) }

    override fun onCreate(args: Bundle?) {
        super.onCreate(args)
        editorUiMode = args?.getString("editorUiMode")
        start()
    }

    override fun onStart() {
        editorUiMode?.let {
            EditorUiValidation.run(this, it)
            return
        }
        val result = Bundle()
        val context: Context = targetContext
        context.deleteDatabase("core_validation.db")
        val driver: SqlDriver = AndroidSqliteDriver(YiqiDatabase.Schema, context, "core_validation.db")
        val db = Db(driver)
        try {
            val now = 1_800_000_000_000L
            val day = 86_400_000L

            // 1. Schema v5 & user_version
            check(YiqiDatabase.Schema.version == SchemaMigrations.CURRENT_VERSION, "schema version is 5")
            check(SchemaMigrations.readUserVersion(driver) == SchemaMigrations.CURRENT_VERSION, "user_version == 5")

            // 2. Ideas & IdeaActions 三向转化 + 附件保留/拒绝策略 + returnTaskToIdea
            val listUuid = UUID.randomUUID().toString()
            db.yiqi.listsQueries.insertList("默认记事", 0xFF4778E8L, 0L, 2L, listUuid, now)
            val listId = db.yiqi.listsQueries.selectListIdByUuid(listUuid).executeAsOne()

            val ideaWithAttId = IdeaActions.createIdea(
                db = db,
                content = "带图想法\n详细内容",
                attachments = listOf(
                    IdeaActions.IdeaAttachmentInput(
                        path = "idea-pic.jpg",
                        mime = "image/jpeg",
                        size = 1024L,
                        duration = 0L,
                        sha256 = "a".repeat(64),
                    ),
                ),
                nowMillis = now,
            ) ?: throw AssertionError("createIdea with attachment failed")
            check(IdeaActions.countIdeas(db) == 1, "one alive idea")
            check(!IdeaActions.canConvertIdeaToTask(db, ideaWithAttId), "cannot convert idea with attachments silently")
            check(
                IdeaActions.convertIdeaToTask(db, ideaWithAttId, now + day, allowDropAttachments = false, nowMillis = now + 10) == null,
                "convertIdeaToTask rejects attachments when allowDropAttachments=false",
            )
            val archivedNoteId = IdeaActions.archiveIdeaToNote(db, ideaWithAttId, listId, now + 20)
                ?: throw AssertionError("archiveIdeaToNote failed")
            check(db.yiqi.ideasQueries.selectIdeaById(ideaWithAttId).executeAsOne().deleted > 0L, "archived idea tombstoned")
            val noteAtts = db.yiqi.attachmentsQueries.selectForNote(archivedNoteId).executeAsList()
            check(noteAtts.size == 1 && noteAtts[0].idea == null && noteAtts[0].sha256 == "a".repeat(64), "attachment reassigned to note")

            val plainIdeaId = IdeaActions.createIdea(db, "待办候选\n- [ ] 子步骤", emptyList(), now + 30)
                ?: throw AssertionError("createIdea plain failed")
            val convertedTaskId = IdeaActions.convertIdeaToTask(
                db = db,
                ideaId = plainIdeaId,
                dueMillis = now + day,
                reminders = listOf(0, 15),
                nowMillis = now + 40,
            ) ?: throw AssertionError("convertIdeaToTask plain failed")
            check(db.yiqi.tasksQueries.selectTaskById(convertedTaskId).executeAsOne().due == now + day, "task has fixed due")
            check(Reminds.load(db, convertedTaskId) == listOf(0, 15), "reminders inherited on task")

            // 提醒整组替换：软删旧行 + 新行带 uuid 与 updated_at，贪睡更新 updated_at
            Reminds.replace(db, convertedTaskId, listOf(30), now + 50)
            check(Reminds.load(db, convertedTaskId) == listOf(30), "reminds replaced")
            val allTaskRems = db.yiqi.remindersQueries.selectAllReminders().executeAsList().filter { it.task == convertedTaskId }
            check(allTaskRems.count { it.deleted > 0L } == 2 && allTaskRems.count { it.deleted == 0L } == 1, "old reminders tombstoned")
            val activeRem = allTaskRems.first { it.deleted == 0L }
            check(!activeRem.uuid.isNullOrBlank() && activeRem.updated_at == now + 50, "new reminder has uuid and updated_at")
            db.yiqi.remindersQueries.setSnooze(now + 10 * 60000L, now + 60, activeRem._id)
            val snoozedRem = db.yiqi.remindersQueries.selectAllReminders().executeAsList().first { it._id == activeRem._id }
            check(snoozedRem.snooze == now + 10 * 60000L && snoozedRem.updated_at == now + 60, "setSnooze updates snooze and updated_at")

            val returnedIdeaId = IdeaActions.returnTaskToIdea(db, convertedTaskId, now + 70)
                ?: throw AssertionError("returnTaskToIdea failed")
            check(db.yiqi.tasksQueries.selectTaskById(convertedTaskId).executeAsOne().deleted > 0L, "returned task tombstoned")
            check(db.yiqi.ideasQueries.selectIdeaById(returnedIdeaId).executeAsOne().deleted == 0L, "returned idea alive")

            // 3. Habits & HabitMath (含 12 月跨年日历)
            val habitUuid = UUID.randomUUID().toString()
            db.yiqi.habitsQueries.insertHabit(
                title = "喝水",
                description = "每天 2 次",
                icon = 0L,
                color = 0xFF4778E8L,
                period_tag = 0L,
                freq_type = HabitMath.FreqType.DAILY.toLong(),
                freq_value = 1L,
                target_count = 2L,
                unit = "杯",
                remind_time = 9 * 60L,
                start_date = 20261201L,
                archived = 0L,
                sort = 0L,
                created = now,
                uuid = habitUuid,
                updated_at = now,
            )
            val habit = db.yiqi.habitsQueries.selectHabitById(
                db.yiqi.habitsQueries.selectHabitIdByUuid(habitUuid).executeAsOne(),
            ).executeAsOne()
            db.yiqi.habit_logsQueries.insertLog(
                habit = habit._id,
                habit_uuid = habitUuid,
                log_date = 20261225L,
                count = 2L,
                memo = "",
                created = now,
                uuid = UUID.randomUUID().toString(),
                updated_at = now,
            )
            val logs = db.yiqi.habit_logsQueries.selectLogsForHabit(habit._id).executeAsList()
            val dec25 = LocalDate(2026, 12, 25)
            val status = HabitMath.statusOnDate(habit, logs, dec25)
            check(status.isTodayCompleted && status.todayCount == 2, "habit status completed on Dec 25")
            val stats = HabitMath.computeStats(habit, logs, dec25)
            check(stats.currentDayStreak == 1 && stats.totalCompletedDays == 1, "habit streak computed")
            val decCells = HabitMath.monthCalendar(habit, logs, 2026, 12, dec25)
            check(decCells.count { it.inMonth } == 31 && decCells.any { it.ymd == 20261225 && it.completed }, "December monthCalendar valid")

            val convertedHabitId = IdeaActions.convertIdeaToHabit(
                db = db,
                ideaId = returnedIdeaId,
                title = "每日复盘",
                startDate = 20261225L,
                nowMillis = now + 80,
            ) ?: throw AssertionError("convertIdeaToHabit failed")
            check(db.yiqi.habitsQueries.selectHabitById(convertedHabitId).executeAsOne().deleted == 0L, "converted habit alive")
            check(db.yiqi.ideasQueries.selectIdeaById(returnedIdeaId).executeAsOne().deleted > 0L, "idea tombstoned after habit conversion")

            // 4. 提醒接收器三分支（真实 app.db 上建临时数据，跑完即清）
            val appDb = context.app.db
            val nm = context.getSystemService(android.app.NotificationManager::class.java)
            val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            val prevAlarmStrong = prefs.getBoolean(Reminders.PREF_ALARM_STRONG, true)
            val prevShowTitle = prefs.getBoolean("show_title", false)
            val probeNow = System.currentTimeMillis()
            val probeUuid = UUID.randomUUID().toString()
            appDb.yiqi.tasksQueries.insertOneOff("Receiver probe", "", 0, 0, probeNow, probeNow + 3600000, null, null, probeUuid, probeNow)
            val probeId = appDb.yiqi.tasksQueries.selectTaskIdByUuid(probeUuid).executeAsOne()
            Reminds.replace(appDb, probeId, listOf(0), probeNow)
            val rid = appDb.yiqi.remindersQueries.selectForTask(probeId).executeAsList().first()._id
            try {
                // 测试普通通知分支（Reminders.post -> tag="task"），需关闭强提醒前台服务开关
                prefs.edit().putBoolean(Reminders.PREF_ALARM_STRONG, false).commit()
                // post 分支先行（任务未完成才有通知）
                AlarmReceiver().onReceive(context, android.content.Intent().setData(android.net.Uri.parse("task://reminder/$rid")))
                check(nm.activeNotifications.any { it.tag == "task" && it.id == rid.toInt() }, "post branch shows notification")
                AlarmReceiver().onReceive(context, android.content.Intent(Reminders.ACTION_COMPLETE).setData(android.net.Uri.parse("task://reminder/$rid")))
                check(appDb.yiqi.tasksQueries.selectTaskById(probeId).executeAsOne().done == 1L, "complete action writes done")
                var cancelled = false
                for (i in 0 until 20) {
                    cancelled = nm.activeNotifications.none { it.tag == "task" && it.id == rid.toInt() }
                    if (cancelled) break
                    Thread.sleep(100)
                }
                check(cancelled, "complete cancels notification")
                AlarmReceiver().onReceive(context, android.content.Intent(Reminders.ACTION_SNOOZE).setData(android.net.Uri.parse("task://reminder/$rid")))
                check(appDb.yiqi.remindersQueries.selectForTask(probeId).executeAsList()[0].snooze!! > probeNow, "snooze action stores snooze")
            } finally {
                nm.cancel("task", rid.toInt())
                appDb.yiqi.remindersQueries.deleteForTask(probeId)
                appDb.yiqi.tasksQueries.deleteTaskHard(probeId)
                prefs.edit().putBoolean(Reminders.PREF_ALARM_STRONG, prevAlarmStrong).commit()
            }

            // 通知标题开关两分支：读真实通知正文断言
            val probe2Now = System.currentTimeMillis()
            val probe2Uuid = UUID.randomUUID().toString()
            appDb.yiqi.tasksQueries.insertOneOff("Title probe", "", 0, 0, probe2Now, probe2Now + 3600000, null, null, probe2Uuid, probe2Now)
            val p2 = appDb.yiqi.tasksQueries.selectTaskIdByUuid(probe2Uuid).executeAsOne()
            Reminds.replace(appDb, p2, listOf(0), probe2Now)
            val rid2 = appDb.yiqi.remindersQueries.selectForTask(p2).executeAsList().first()._id
            try {
                prefs.edit().putBoolean(Reminders.PREF_ALARM_STRONG, false).putBoolean("show_title", true).commit()
                AlarmReceiver().onReceive(context, android.content.Intent().setData(android.net.Uri.parse("task://reminder/$rid2")))
                var body = nm.activeNotifications.first { it.tag == "task" && it.id == rid2.toInt() }.notification.extras.getString(android.app.Notification.EXTRA_TEXT)
                check(body == "Title probe", "show_title=true shows task title")
                prefs.edit().putBoolean("show_title", false).commit()
                AlarmReceiver().onReceive(context, android.content.Intent().setData(android.net.Uri.parse("task://reminder/$rid2")))
                body = nm.activeNotifications.first { it.tag == "task" && it.id == rid2.toInt() }.notification.extras.getString(android.app.Notification.EXTRA_TEXT)
                check(body == "你有一条提醒", "show_title=false hides title")
                check(Reminders.bodyText(true, "X") == "X" && Reminders.bodyText(false, "X") == "你有一条提醒", "bodyText branches")
            } finally {
                prefs.edit()
                    .putBoolean(Reminders.PREF_ALARM_STRONG, prevAlarmStrong)
                    .putBoolean("show_title", prevShowTitle)
                    .commit()
                nm.cancel("task", rid2.toInt())
                appDb.yiqi.remindersQueries.deleteForTask(p2)
                appDb.yiqi.tasksQueries.deleteTaskHard(p2)
            }

            result.putString("result", "PASS: schema v5, IdeaActions 3-way & returnTaskToIdea, HabitMath dec-calendar, Reminds tombstones, AlarmReceiver branches")
            finish(Activity.RESULT_OK, result)
        } catch (error: Throwable) {
            result.putString("result", "FAIL: $error")
            finish(Activity.RESULT_CANCELED, result)
        } finally {
            driver.close()
        }
    }
}
