package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.memDb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 旧版 CoreInstrumentation 的提醒/子任务/标签/清单断言平移。 */
class RemindsDbTest {

    private val now = 1_800_000_000_000L

    private fun insertTask(db: Db, title: String, due: Long? = now + 3000): Long {
        db.yiqi.tasksQueries.insertOneOff(title, "", 0, 1, now, due, null, null, null, now)
        return db.yiqi.tasksQueries.selectAllTasks().executeAsList().first { it.title == title }._id
    }

    @Test fun `整组替换提醒`() {
        val db = memDb()
        val id = insertTask(db, "标题可见测试")
        Reminds.replace(db, id, listOf(0, 10), now + 1)
        assertEquals(listOf(0, 10), Reminds.load(db, id))
        Reminds.replace(db, id, listOf(30), now + 2)
        assertEquals(listOf(30), Reminds.load(db, id))
        val all = db.yiqi.remindersQueries.selectAllReminders().executeAsList().filter { it.task == id }
        assertEquals(3, all.size)
        assertEquals(2, all.count { it.deleted == now + 2 && it.updated_at == now + 2 })
        val alive = all.single { it.deleted == 0L }
        assertEquals(30L, alive.minutes)
        assertEquals(now + 2, alive.updated_at)
        kotlin.test.assertFalse(alive.uuid.isNullOrBlank())
    }

    @Test fun `贪睡只落在单条提醒上`() {
        val db = memDb()
        val id = insertTask(db, "贪睡")
        Reminds.replace(db, id, listOf(0, 10), now)
        val rows = db.yiqi.remindersQueries.selectForTask(id).executeAsList()
        db.yiqi.remindersQueries.setSnooze(now + 10 * 60000, now + 500, rows[0]._id) // (snooze, updated_at, _id)
        val after = db.yiqi.remindersQueries.selectForTask(id).executeAsList()
        assertEquals(now + 10 * 60000, after[0].snooze)
        assertEquals(now + 500, after[0].updated_at)
        assertNull(after[1].snooze)
        assertEquals(now, after[1].updated_at)
    }

    @Test fun `修改清单颜色更新 updated_at`() {
        val db = memDb()
        db.yiqi.listsQueries.insertList("Work", 4, 0, 1L, "list-color-1", now)
        val listId = db.yiqi.listsQueries.selectListIdByUuid("list-color-1").executeAsOne()
        db.yiqi.listsQueries.setListColor(0xFF123456L, now + 700, listId)
        val updated = db.yiqi.listsQueries.selectAllLists().executeAsList().single { it._id == listId }
        assertEquals(0xFF123456L, updated.color)
        assertEquals(now + 700, updated.updated_at)
    }

    @Test fun `完成盖时间戳`() {
        val db = memDb()
        val id = insertTask(db, "完成")
        db.yiqi.tasksQueries.markCompleted(now + 5, now + 5, id)
        val t = db.yiqi.tasksQueries.selectAllTasks().executeAsList().first { it._id == id }
        assertEquals(1L, t.done)
        assertEquals(now + 5, t.completed)
    }

    @Test fun `end 列往返`() {
        val db = memDb()
        db.yiqi.tasksQueries.insertOneOff("Ongoing task", "", 0, 0, now, now - 2 * 86400000L, now + 3600000L, null, null, now)
        val t = db.yiqi.tasksQueries.selectAllTasks().executeAsList().single()
        assertEquals(now - 2 * 86400000L, t.due)
        assertEquals(now + 3600000L, t.end)
    }

    @Test fun `物理删除带走全部从属行`() {
        val db = memDb()
        val id = insertTask(db, "With extras", due = null)
        db.yiqi.subsQueries.insertSub(id, "step one", 1, 0)
        db.yiqi.subsQueries.insertSub(id, "step two", 0, 1)
        db.yiqi.tagsQueries.insertTag(id, "work")
        db.yiqi.tagsQueries.insertTag(id, "work") // tag_once 唯一索引吞重复
        Reminds.replace(db, id, listOf(0, 30))
        assertEquals(2, db.yiqi.subsQueries.selectForTask(id).executeAsList().size)
        assertEquals(1, db.yiqi.tagsQueries.selectForTask(id).executeAsList().size)
        assertEquals(2, Reminds.load(db, id).size)
        db.yiqi.remindersQueries.deleteForTask(id)
        db.yiqi.subsQueries.deleteForTask(id)
        db.yiqi.tagsQueries.deleteForTask(id)
        db.yiqi.tasksQueries.deleteTaskHard(id)
        assertEquals(0L, db.yiqi.remindersQueries.countOrphans().executeAsOne())
        assertEquals(0L, db.yiqi.subsQueries.countOrphans().executeAsOne())
        assertEquals(0L, db.yiqi.tagsQueries.countOrphans().executeAsOne())
    }

    @Test fun `清单墓碑与任务回落收件箱`() {
        val db = memDb()
        db.yiqi.listsQueries.insertList("Work", 4, 0, 1L, null, 0L)
        val listId = db.yiqi.listsQueries.selectListByName("Work").executeAsOne()._id
        val before = db.yiqi.listsQueries.countInbox().executeAsOne()
        db.yiqi.tasksQueries.insertOneOff("Assigned task", "", 0, 0, now, now, null, listId, null, now)
        assertEquals(1L, db.yiqi.listsQueries.countAliveInList(listId).executeAsOne())
        assertEquals(before, db.yiqi.listsQueries.countInbox().executeAsOne())
        db.yiqi.listsQueries.unassignTasks(now, listId)
        db.yiqi.listsQueries.tombstoneList(now, now, listId)
        assertEquals(before + 1, db.yiqi.listsQueries.countInbox().executeAsOne())
        val l = db.yiqi.listsQueries.selectListByName("Work").executeAsOne()
        assertEquals(now, l.deleted)
    }
}
