package io.github.wufei.yiqi.notes

import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.db.memDb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class IdeaActionsTest {

    private val now = 1_800_000_000_000L

    @Test fun unifiedIdeaCountAndQuickCreate() {
        val db = memDb()
        try {
            // 1. 纯文本快记落为无日期待办
            val taskId = IdeaActions.createQuickIdea(db, "调研跨端同步\n对比 SQLite 与对象存储", emptyList(), now, "idea-t1")
            assertNotNull(taskId)
            val createdTask = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals("调研跨端同步", createdTask.title)
            assertEquals("对比 SQLite 与对象存储", createdTask.note)
            assertNull(createdTask.due)
            assertEquals(0L, createdTask.done)

            // 2. 带附件快记落为 notes(list_id=null) 并关联附件
            val noteId = IdeaActions.createQuickIdea(
                db,
                "界面灵感截图",
                listOf(Triple("shot.png", "image/png", 2048L)),
                now + 1000,
                "idea-n1",
            )
            assertNotNull(noteId)
            val atts = db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList()
            assertEquals(1, atts.size)
            assertEquals("shot.png", atts.single().path)

            // 3. 统一计数 = 无日期待办(1) + 未归类想法(1) = 2（有日期或已完成的待办不计入）
            db.yiqi.tasksQueries.insertOneOff("已排期任务", "", 0L, 0L, now, now + 3600_000L, null, null, "sched-1", now)
            assertEquals(2, IdeaActions.countUnifiedIdeas(db))
        } finally {
            db.driver.close()
        }
    }

    @Test fun completeIdeaNoteMovesToDoneTasks() {
        val db = memDb()
        try {
            db.yiqi.notesQueries.insertNote(null, "买咖啡豆\n选浅烘埃塞", "", null, now, now, "legacy-idea-1", now)
            val idea = db.yiqi.notesQueries.selectAllNotes().executeAsList().single()
            assertEquals(1, IdeaActions.countUnifiedIdeas(db))

            val doneTaskId = assertNotNull(IdeaActions.completeIdeaNoteAsTask(db, idea, now + 5000, "done-task-1"))
            val doneTask = db.yiqi.tasksQueries.selectTaskById(doneTaskId).executeAsOne()
            assertEquals("买咖啡豆", doneTask.title)
            assertEquals("选浅烘埃塞", doneTask.note)
            assertEquals(1L, doneTask.done)
            assertEquals(now + 5000, doneTask.completed)
            // 原想法已软删，想法计数归零
            assertNotEquals(0L, db.yiqi.notesQueries.selectAllNotes().executeAsList().single().deleted)
            assertEquals(0, IdeaActions.countUnifiedIdeas(db))
        } finally {
            db.driver.close()
        }
    }

    @Test fun scheduleIdeaAndNoDateTaskAddsReminderAndLeavesIdeas() {
        val db = memDb()
        try {
            // 无日期待办一键排期
            val tId = IdeaActions.createQuickIdea(db, "核对周报", emptyList(), now, "idea-t2")!!
            IdeaActions.scheduleNoDateTask(db, tId, now + 86_400_000L, now + 1000)
            val scheduled = db.yiqi.tasksQueries.selectTaskById(tId).executeAsOne()
            assertEquals(now + 86_400_000L, scheduled.due)
            assertEquals(listOf(0), Reminds.load(db, tId))

            // 遗留 notes 想法一键排期
            db.yiqi.notesQueries.insertNote(null, "预约体检\n记得空腹", "", null, now, now, "legacy-idea-2", now)
            val idea = db.yiqi.notesQueries.selectAllNotes().executeAsList().single()
            val newTaskId = assertNotNull(IdeaActions.scheduleIdeaNoteToTask(db, idea, now + 2 * 86_400_000L, now + 2000, uuid = "sched-idea-2"))
            val created = db.yiqi.tasksQueries.selectTaskById(newTaskId).executeAsOne()
            assertEquals("预约体检", created.title)
            assertEquals("记得空腹", created.note)
            assertEquals(now + 2 * 86_400_000L, created.due)
            assertEquals(listOf(0), Reminds.load(db, newTaskId))
            assertEquals(0, IdeaActions.countUnifiedIdeas(db))
        } finally {
            db.driver.close()
        }
    }

    @Test fun archiveTaskToMarkdownNotePreservesNoteAndChecklistSubs() {
        val db = memDb()
        try {
            db.yiqi.listsQueries.insertList("工作资料", 0xFF4778E8.toInt().toLong(), 0L, 2L, "list-work", now)
            val listId = db.yiqi.listsQueries.selectListIdByUuid("list-work").executeAsOne()

            db.yiqi.tasksQueries.insertOneOff("发布前检查", "确保离线打包可用", 2L, 0L, now, null, null, null, "task-arch-1", now)
            val taskId = db.yiqi.tasksQueries.selectTaskIdByUuid("task-arch-1").executeAsOne()
            db.yiqi.subsQueries.insertSub(taskId, "跑完单元测试", 1L, 0L)
            db.yiqi.subsQueries.insertSub(taskId, "检查 MSI 安装包", 0L, 1L)
            val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()

            val noteId = IdeaActions.archiveTaskToNote(db, task, listId, now + 3000, "archived-note-1")
            val archived = db.yiqi.notesQueries.selectAllNotes().executeAsList().first { it._id == noteId }
            assertEquals(listId, archived.list_id)
            assertEquals("发布前检查", archived.title)
            assertEquals(Markdown.FORMAT, archived.body_format)
            assertEquals("确保离线打包可用\n\n- [x] 跑完单元测试\n- [ ] 检查 MSI 安装包", archived.body)
            // 原待办已软删
            assertNotEquals(0L, db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne().deleted)
        } finally {
            db.driver.close()
        }
    }

    @Test fun taskToMarkdownNoteBodyHandlesEmptyNoteOrEmptySubs() {
        assertEquals("- [ ] 仅子任务", IdeaActions.taskToMarkdownNoteBody("", listOf("仅子任务" to false)))
        assertEquals("仅备注正文", IdeaActions.taskToMarkdownNoteBody("  仅备注正文  ", emptyList()))
        assertEquals("", IdeaActions.taskToMarkdownNoteBody("   ", emptyList()))
    }
}
