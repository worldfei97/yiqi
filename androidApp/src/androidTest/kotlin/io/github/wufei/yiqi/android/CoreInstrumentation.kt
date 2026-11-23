package io.github.wufei.yiqi.android

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.os.Bundle
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.YiqiDatabase
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * 仪器层冒烟（旧版 CoreInstrumentation 的 DB 断言平移）：真机 SQLite 上验证
 * schema v12、展开去重、完成独立性、提醒替换、月末/夏令时。
 * 与 shared 的 jvmTest 同源；实跑走 `am instrument` + 同密钥重签流程（见 AGENTS 验证纪律）。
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
            val shanghai = TimeZone.of("Asia/Shanghai")

            // 月末钳制与锚点复原、夏令时本地钟点
            val jan31 = LocalDateTime(2026, 1, 31, 9, 0).toInstant(shanghai).toEpochMilliseconds()
            check(
                Instant.fromEpochMilliseconds(Recurrence.occurrence(jan31, "Asia/Shanghai", 3, 1, 1))
                    .toLocalDateTime(shanghai).dayOfMonth == 28, "monthly February"
            )
            check(
                Instant.fromEpochMilliseconds(Recurrence.occurrence(jan31, "Asia/Shanghai", 3, 1, 2))
                    .toLocalDateTime(shanghai).dayOfMonth == 31, "monthly anchor restored"
            )
            val dst = LocalDateTime(2026, 3, 7, 9, 0).toInstant(TimeZone.of("America/New_York")).toEpochMilliseconds()
            check(
                Instant.fromEpochMilliseconds(Recurrence.occurrence(dst, "America/New_York", 1, 1, 1))
                    .toLocalDateTime(TimeZone.of("America/New_York")).hour == 9, "DST local hour"
            )

            // 规则 → 实例：独立生成 + 补跑去重 + 继承全部提醒偏移
            db.yiqi.seriesQueries.insertSeries("Repeat", "", 0, 1, now, 1, 1, now + 4 * day, "UTC", 0, 0, null, "0,15")
            val sid = db.yiqi.seriesQueries.selectAllSeries().executeAsList().last()._id
            Recurrence.expand(db, now)
            Recurrence.expand(db, now)
            check(db.yiqi.tasksQueries.countAliveTasks().executeAsOne() == 5L, "independent occurrences and deduplication")
            check(db.yiqi.remindersQueries.countRemindersForSeries(sid).executeAsOne() == 10L, "instances inherit every reminder offset")

            // 完成状态独立于补跑；物理删的实例不复活（游标已越过）
            val first = db.yiqi.tasksQueries.selectInstanceId(sid, 0).executeAsOne()
            db.yiqi.tasksQueries.markCompleted(now, now, first)
            db.driver.execute(null, "DELETE FROM tasks WHERE series=? AND slot=?", 2) {
                bindLong(0, sid)
                bindLong(1, 1)
            }
            Recurrence.expand(db, now)
            check(db.yiqi.tasksQueries.countAliveTasks().executeAsOne() == 4L, "deleted occurrence not resurrected")
            check(db.yiqi.tasksQueries.countNotDoneAlive().executeAsOne() == 3L, "completion independent")

            // 提醒整组替换 + 贪睡只落在单条上
            val t = db.yiqi.tasksQueries.selectAllTasks().executeAsList().first { it.series == sid && it.slot == 2L }
            Reminds.replace(db, t._id, listOf(0, 1440))
            check(Reminds.load(db, t._id) == listOf(0, 1440), "batch reminders written")
            val rows = db.yiqi.remindersQueries.selectForTask(t._id).executeAsList()
            db.yiqi.remindersQueries.setSnooze(now + 10 * 60000, rows[0]._id)
            check(db.yiqi.remindersQueries.selectForTask(t._id).executeAsList()[1].snooze == null, "snooze leaves the other reminder untouched")

            // 提醒接收器三分支（真实 app.db 上建临时数据，跑完即清）
            val appDb = context.app.db
            val probeNow = System.currentTimeMillis()
            appDb.yiqi.tasksQueries.insertOneOff("Receiver probe", "", 0, 0, probeNow, probeNow + 3600000, null, null, null, probeNow)
            val probeId = appDb.yiqi.tasksQueries.selectAllTasks().executeAsList().last()._id
            Reminds.replace(appDb, probeId, listOf(0))
            val rid = appDb.yiqi.remindersQueries.selectForTask(probeId).executeAsList().first()._id
            // post 分支先行（任务未完成才有通知）
            AlarmReceiver().onReceive(context, android.content.Intent().setData(android.net.Uri.parse("task://reminder/$rid")))
            val nm = context.getSystemService(android.app.NotificationManager::class.java)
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
            appDb.yiqi.remindersQueries.deleteForTask(probeId)
            appDb.yiqi.tasksQueries.deleteTaskHard(probeId)

            // 通知标题开关两分支：读真实通知正文断言
            val probe2Now = System.currentTimeMillis()
            appDb.yiqi.tasksQueries.insertOneOff("Title probe", "", 0, 0, probe2Now, probe2Now + 3600000, null, null, null, probe2Now)
            val p2 = appDb.yiqi.tasksQueries.selectAllTasks().executeAsList().last()._id
            Reminds.replace(appDb, p2, listOf(0))
            val rid2 = appDb.yiqi.remindersQueries.selectForTask(p2).executeAsList().first()._id
            val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            prefs.edit().putBoolean("show_title", true).apply()
            AlarmReceiver().onReceive(context, android.content.Intent().setData(android.net.Uri.parse("task://reminder/$rid2")))
            var body = nm.activeNotifications.first { it.tag == "task" && it.id == rid2.toInt() }.notification.extras.getString(android.app.Notification.EXTRA_TEXT)
            check(body == "Title probe", "show_title=true shows task title")
            prefs.edit().putBoolean("show_title", false).apply()
            AlarmReceiver().onReceive(context, android.content.Intent().setData(android.net.Uri.parse("task://reminder/$rid2")))
            body = nm.activeNotifications.first { it.tag == "task" && it.id == rid2.toInt() }.notification.extras.getString(android.app.Notification.EXTRA_TEXT)
            check(body == "你有一条提醒", "show_title=false hides title")
            check(Reminders.bodyText(true, "X") == "X" && Reminders.bodyText(false, "X") == "你有一条提醒", "bodyText branches")
            nm.cancel("task", rid2.toInt())
            appDb.yiqi.remindersQueries.deleteForTask(p2)
            appDb.yiqi.tasksQueries.deleteTaskHard(p2)

            result.putString("result", "PASS: schema v12, month-end, DST, recurring instances, deduplication, completion independence, snooze isolation, receiver complete/snooze/post, notification title branches")
            finish(Activity.RESULT_OK, result)
        } catch (error: Throwable) {
            result.putString("result", "FAIL: $error")
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
