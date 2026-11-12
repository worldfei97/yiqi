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
}
