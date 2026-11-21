package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.memDb
import kotlin.test.Test
import kotlin.test.assertEquals

/** 旧版 CoreInstrumentation 的重复实例断言平移：独立生成、补跑去重、完成/删除不复活。 */
class RecurrenceExpandTest {

    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun seedSeries(
        db: io.github.wufei.yiqi.db.Db,
        until: Long?,
        zone: String = "UTC",
        minutes: String = "",
        listId: Long? = null,
        frequency: Int = 1,
        interval: Int = 1,
    ): Long {
        db.yiqi.seriesQueries.insertSeries(
            "Repeat validation", "", 0, 1, now, frequency.toLong(), interval.toLong(),
            until, zone, 0, 0, listId, minutes,
        )
        return db.yiqi.seriesQueries.selectAllSeries().executeAsList().last()._id
    }

    @Test fun `独立实例与补跑去重`() {
        val db = memDb()
        seedSeries(db, until = now + 4 * day)
        Recurrence.expand(db, now)
        Recurrence.expand(db, now)
        assertEquals(5L, db.yiqi.tasksQueries.countAliveTasks().executeAsOne())
    }

    @Test fun `完成与删除不会被复活`() {
        val db = memDb()
        val sid = seedSeries(db, until = now + 4 * day)
        Recurrence.expand(db, now)
        val first = db.yiqi.tasksQueries.selectInstanceId(sid, 0).executeAsOne()
        db.yiqi.tasksQueries.markCompleted(now, now, first) // (completed, updated_at, _id)
        db.driver.execute(null, "DELETE FROM tasks WHERE series=? AND slot=?", 2) {
            bindLong(0, sid)
            bindLong(1, 1)
        }
        Recurrence.expand(db, now)
        assertEquals(3L, db.yiqi.tasksQueries.countNotDoneAlive().executeAsOne())
        // 4 条活实例（5 - 1 物理删），少一条即说明复活了
        assertEquals(4L, db.yiqi.tasksQueries.countAliveTasks().executeAsOne())
    }

    @Test fun `实例继承清单与全部提醒偏移`() {
        val db = memDb()
        db.yiqi.listsQueries.insertList("Plan", 1, 0, 1L, null, 0L)
        val listId = db.yiqi.listsQueries.selectListByName("Plan").executeAsOne()._id
        db.yiqi.seriesQueries.insertSeries(
            "Listed repeat", "", 0, 0, now, 1, 1, now + 2 * day, "UTC", 1, 0, listId, "0,15",
        )
        val sid = db.yiqi.seriesQueries.selectAllSeries().executeAsList().last()._id
        Recurrence.expand(db, now)
        assertEquals(3L, db.yiqi.listsQueries.countAliveInList(listId).executeAsOne())
        assertEquals(6L, db.yiqi.remindersQueries.countRemindersForSeries(sid).executeAsOne())
    }

    @Test fun `编辑器形状的规则插入满足全部非空列`() {
        val db = memDb()
        db.yiqi.seriesQueries.insertSeries(
            "Editor-shaped rule", "", 0, 0, now, 2, 1, null, "Asia/Shanghai", 0, 0, null, "",
        )
        assertEquals(1, db.yiqi.seriesQueries.selectAllSeries().executeAsList().size)
    }

    @Test fun `游标推进到视野边界`() {
        val db = memDb()
        val sid = seedSeries(db, until = null, zone = "UTC")
        Recurrence.expand(db, now)
        // 32 天视野内逐日实例：0..32 共 33 条
        assertEquals(33L, db.yiqi.tasksQueries.countAliveTasks().executeAsOne())
        assertEquals(33L, db.yiqi.seriesQueries.selectAllSeries().executeAsList().single().cursor)
    }

    @Test fun `清单删除的规则实例随之回落收件箱`() {
        val db = memDb()
        db.yiqi.listsQueries.insertList("Plan", 1, 0, 1L, null, 0L)
        val listId = db.yiqi.listsQueries.selectListByName("Plan").executeAsOne()._id
        val before = db.yiqi.listsQueries.countInbox().executeAsOne()
        seedSeries(db, until = now + 2 * day, listId = listId)
        Recurrence.expand(db, now)
        assertEquals(3L, db.yiqi.listsQueries.countAliveInList(listId).executeAsOne())
        db.yiqi.listsQueries.unassignTasks(now, listId)
        db.yiqi.listsQueries.tombstoneList(now, now, listId)
        assertEquals(before + 3, db.yiqi.listsQueries.countInbox().executeAsOne())
    }

    @Test fun `新建带子任务的重复待办保留全部实例子任务且跨天继续继承`() {
        val db = memDb()
        val subs = listOf("准备会议材料" to true, "同步进度给团队" to false)
        val sid = Recurrence.createSeriesWithSubs(
            db = db,
            title = "每日站会",
            note = "10分钟同步",
            priority = 2L,
            start = now,
            frequency = 1,
            zone = "UTC",
            listId = null,
            reminders = listOf(0),
            subs = subs,
            nowMillis = now,
        )
        val instances = db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.series == sid && it.deleted == 0L }
        assertEquals(33, instances.size)
        // 首条实例保留子任务内容与预设勾选状态
        val first = instances.first { it.slot == 0L }
        val firstSubs = db.yiqi.subsQueries.selectForTask(first._id).executeAsList()
        assertEquals(listOf("准备会议材料", "同步进度给团队"), firstSubs.map { it.title })
        assertEquals(listOf(1L, 0L), firstSubs.map { it.done })
        // 其余实例完整保留子任务模板（初始均未完成）
        val second = instances.first { it.slot == 1L }
        val secondSubs = db.yiqi.subsQueries.selectForTask(second._id).executeAsList()
        assertEquals(listOf("准备会议材料", "同步进度给团队"), secondSubs.map { it.title })
        assertEquals(listOf(0L, 0L), secondSubs.map { it.done })
        // 跨天后继续展开的新实例也自动继承子任务模板
        Recurrence.expand(db, now + 5 * day)
        val futureInstance = db.yiqi.tasksQueries.selectInstanceId(sid, 35L).executeAsOne()
        val futureSubs = db.yiqi.subsQueries.selectForTask(futureInstance).executeAsList()
        assertEquals(listOf("准备会议材料", "同步进度给团队"), futureSubs.map { it.title })
    }

    @Test fun `一次性带子任务待办改为重复待办后子任务完整保留`() {
        val db = memDb()
        db.yiqi.tasksQueries.insertOneOff("周报整理", "周五下午", 2L, 0L, now, now, null, null, "oneoff-sub-1", now)
        val oldId = db.yiqi.tasksQueries.selectTaskIdByUuid("oneoff-sub-1").executeAsOne()
        db.yiqi.subsQueries.insertSub(oldId, "汇总本周进展", 0L, 0L)
        db.yiqi.subsQueries.insertSub(oldId, "列出下周计划", 0L, 1L)

        val sid = Recurrence.convertOneOffToSeries(
            db = db,
            existingTaskId = oldId,
            title = "周报整理",
            note = "周五下午",
            priority = 2L,
            start = now,
            frequency = 2,
            zone = "UTC",
            listId = null,
            reminders = listOf(0),
            subs = listOf("汇总本周进展" to false, "列出下周计划" to false),
            nowMillis = now,
        )
        // 旧一次性待办进入回收站（软删）
        assertEquals(now, db.yiqi.tasksQueries.selectTaskById(oldId).executeAsOne().deleted)
        // 生成的每周重复实例全部拥有 2 条子任务
        val activeInstances = db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.series == sid && it.deleted == 0L }
        assertEquals(5, activeInstances.size)
        activeInstances.forEach { inst ->
            val instSubs = db.yiqi.subsQueries.selectForTask(inst._id).executeAsList()
            assertEquals(listOf("汇总本周进展", "列出下周计划"), instSubs.map { it.title })
        }
    }
}
