package io.github.wufei.yiqi.notes

import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TimelineDragMath
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.memDb
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 安卓与桌面对齐（A–D）共享逻辑回归测试：重复备注/子任务保留、清日期清提醒、记事排序/置顶/导出/媒体清理、三域全局搜索、时间轴拖拽。 */
class AndroidParityTest {

    private val now = 1_800_000_000_000L

    private fun fakeNote(
        id: Long,
        title: String,
        created: Long,
        updated: Long,
        pin: Long = 0L,
    ) = Notes(
        _id = id,
        list_id = 1L,
        title = title,
        body = "",
        url = null,
        created = created,
        updated = updated,
        deleted = 0L,
        uuid = "n-$id",
        updated_at = updated,
        body_format = Markdown.FORMAT,
        pin = pin,
    )

    @Test
    fun `记事排序始终置顶优先并支持更新创建标题三种排序`() {
        val a = fakeNote(1, "Beta", created = 100L, updated = 500L, pin = 0L)
        val b = fakeNote(2, "alpha", created = 300L, updated = 200L, pin = 0L)
        val c = fakeNote(3, "Zeta", created = 50L, updated = 100L, pin = 1L)

        assertEquals(listOf(3L, 1L, 2L), NoteUtils.sortNotes(listOf(a, b, c), NoteUtils.SORT_UPDATED).map { it._id })
        assertEquals(listOf(3L, 2L, 1L), NoteUtils.sortNotes(listOf(a, b, c), NoteUtils.SORT_CREATED).map { it._id })
        assertEquals(listOf(3L, 2L, 1L), NoteUtils.sortNotes(listOf(a, b, c), NoteUtils.SORT_TITLE).map { it._id })
    }

    @Test
    fun `Markdown导出保留标题与media相对引用并清洗非法文件名`() {
        val content = NoteUtils.buildMarkdownExportContent("项目周报", "正文内容\n\n![](media/pic%201.jpg)")
        assertEquals("# 项目周报\n\n正文内容\n\n![](media/pic%201.jpg)", content)
        assertEquals("仅正文", NoteUtils.buildMarkdownExportContent("   ", "仅正文"))
        assertEquals("a_b_c.md", NoteUtils.sanitizeExportFileName("a/b:c"))
        assertEquals("记事.md", NoteUtils.sanitizeExportFileName("   "))
    }

    @Test
    fun `永久删除记事时仅清理无引用的media磁盘文件`() {
        val db = memDb()
        val tempDir = Files.createTempDirectory("yiqi-media-test").toFile()
        try {
            val sharedFile = tempDir.resolve("shared.jpg").apply { writeText("shared") }
            val orphanFile = tempDir.resolve("orphan.jpg").apply { writeText("orphan") }

            db.yiqi.notesQueries.insertNote(1L, "记事1", "", null, now, now, "n-1", now)
            db.yiqi.notesQueries.insertNote(1L, "记事2", "", null, now, now, "n-2", now)
            val n1 = db.yiqi.notesQueries.selectNoteIdByUuid("n-1").executeAsOne()
            val n2 = db.yiqi.notesQueries.selectNoteIdByUuid("n-2").executeAsOne()
            db.yiqi.attachmentsQueries.insertAttachment(n1, "shared.jpg", "image/jpeg", 6L, 0L, 0L)
            db.yiqi.attachmentsQueries.insertAttachment(n1, "orphan.jpg", "image/jpeg", 6L, 0L, 1L)
            db.yiqi.attachmentsQueries.insertAttachment(n2, "shared.jpg", "image/jpeg", 6L, 0L, 0L)

            val paths = db.yiqi.attachmentsQueries.selectForNote(n1).executeAsList().map { it.path }
            db.yiqi.attachmentsQueries.deleteForNote(n1)
            db.yiqi.notesQueries.deleteNoteHard(n1)

            val removed = NoteUtils.deleteUnusedMediaFiles(db, tempDir, paths)
            assertEquals(1, removed)
            assertFalse(orphanFile.exists())
            assertTrue(sharedFile.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `清除待办时间同步删除提醒并回流想法计数`() {
        val db = memDb()
        db.yiqi.tasksQueries.insertOneOff("开会", "带电脑", 2L, 0L, now, now + 3600_000L, now + 7200_000L, null, "t-due-1", now)
        val tid = db.yiqi.tasksQueries.selectTaskIdByUuid("t-due-1").executeAsOne()
        Reminds.replace(db, tid, listOf(0, 15))
        assertEquals(0, IdeaActions.countUnifiedIdeas(db))
        assertEquals(listOf(0, 15), Reminds.load(db, tid))

        NoteUtils.clearTaskSchedule(db, tid, now + 1000L)
        val updated = db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne()
        assertNull(updated.due)
        assertNull(updated.end)
        assertTrue(Reminds.load(db, tid).isEmpty())
        assertEquals(1, IdeaActions.countUnifiedIdeas(db))
    }

    @Test
    fun `一次性待办转重复规则保留note与subs_json及展开实例内容`() {
        val db = memDb()
        db.yiqi.tasksQueries.insertOneOff("每日复盘", "写下三件收获", 3L, 0L, now, now, null, null, "oneoff-note-sub", now)
        val oldId = db.yiqi.tasksQueries.selectTaskIdByUuid("oneoff-note-sub").executeAsOne()
        db.yiqi.subsQueries.insertSub(oldId, "回顾今日目标", 1L, 0L)
        db.yiqi.subsQueries.insertSub(oldId, "规划明日重点", 0L, 1L)

        val sid = Recurrence.convertOneOffToSeries(
            db = db,
            existingTaskId = oldId,
            title = "每日复盘",
            note = "写下三件收获",
            priority = 3L,
            start = now,
            frequency = 1,
            zone = "UTC",
            listId = null,
            reminders = listOf(0),
            subs = listOf("回顾今日目标" to true, "规划明日重点" to false),
            nowMillis = now,
        )

        val series = db.yiqi.seriesQueries.selectAllSeries().executeAsList().single { it._id == sid }
        assertEquals("写下三件收获", series.note)
        assertEquals(listOf("回顾今日目标", "规划明日重点"), Recurrence.decodeSubTemplates(series.subs_json))

        val instances = db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.series == sid && it.deleted == 0L }
        assertTrue(instances.size >= 2)
        instances.forEach { inst ->
            assertEquals("写下三件收获", inst.note)
            val instSubs = db.yiqi.subsQueries.selectForTask(inst._id).executeAsList()
            assertEquals(listOf("回顾今日目标", "规划明日重点"), instSubs.map { it.title })
        }
        val slot0 = instances.first { it.slot == 0L }
        assertEquals(listOf(1L, 0L), db.yiqi.subsQueries.selectForTask(slot0._id).executeAsList().map { it.done })
    }

    @Test
    fun `全局三域搜索按想法待办记事分组且不重复归类无日期待办`() {
        val db = memDb()
        // 1. 想法域：无日期未完成待办 + 未归类记事
        IdeaActions.createQuickIdea(db, "意栖同步方案\n补充细节", emptyList(), now, "idea-t1")
        db.yiqi.notesQueries.insertNote(null, "语音意栖灵感", "", null, now + 1, now + 1, "idea-n1", now + 1)
        // 2. 待办域：有日期待办 + 已完成无日期待办
        db.yiqi.tasksQueries.insertOneOff("意栖发布日", "准备包体", 2L, 0L, now, now + 3600_000L, null, null, "task-1", now)
        db.yiqi.tasksQueries.insertOneOff("已完成意栖项", "", 0L, 0L, now, null, null, null, "task-done", now)
        val doneId = db.yiqi.tasksQueries.selectTaskIdByUuid("task-done").executeAsOne()
        db.yiqi.tasksQueries.markCompleted(now, now, doneId)
        // 3. 记事域：已归清单 Markdown 记事（仅正文含关键词）
        db.yiqi.notesQueries.insertNote(1L, "设计文档", "包含 **意栖** 架构说明", null, now, now, "note-1", now)
        val noteId = db.yiqi.notesQueries.selectNoteIdByUuid("note-1").executeAsOne()
        db.yiqi.notesQueries.setNoteFormat(Markdown.FORMAT, now, noteId)

        val hit = NoteUtils.searchAcrossDomains(db, "意栖")
        assertEquals(1, hit.ideaTasks.size)
        assertEquals("意栖同步方案", hit.ideaTasks.single().title)
        assertEquals(1, hit.ideaNotes.size)
        assertEquals("语音意栖灵感", hit.ideaNotes.single().title)
        assertEquals(2, hit.totalIdeas)
        assertEquals(2, hit.tasks.size)
        assertTrue(hit.tasks.none { it.due == null && it.done == 0L })
        assertEquals(1, hit.notes.size)
        assertEquals("设计文档", hit.notes.single().title)
    }

    @Test
    fun `时间轴拖拽数学复用校验15分钟吸附与底边最短时长`() {
        val moved = TimelineDragMath.moveRange(origStartMinute = 9 * 60, origEndMinute = 10 * 60, deltaPx = 32f, pxPerMin = 64f / 60f)
        assertEquals(9 * 60 + 30, moved.startMinute)
        assertEquals(10 * 60 + 30, moved.endMinute)

        val resized = TimelineDragMath.resizeEnd(origStartMinute = 9 * 60, origEndMinute = 9 * 60 + 30, deltaPx = -100f, pxPerMin = 64f / 60f)
        assertEquals(9 * 60, resized.startMinute)
        assertEquals(9 * 60 + 15, resized.endMinute)
    }

    @Test
    fun `带附件的想法拒绝转为待办不产生孤儿附件且无附件想法行为不变`() {
        val db = memDb()
        try {
            // 1. 带音频附件的想法（语音速记）
            val voiceNoteId = IdeaActions.createQuickIdea(
                db = db,
                rawText = "语音速记 14:00",
                attachments = listOf(Triple("voice-1.m4a", "audio/mp4", 4096L)),
                nowMillis = now,
                uuid = "voice-idea-1",
            )!!
            val voiceNote = db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == voiceNoteId }
            assertFalse(IdeaActions.canConvertNoteToTask(db, voiceNoteId))

            assertNull(IdeaActions.completeIdeaNoteAsTask(db, voiceNote, now + 1000, "should-not-create-1"))
            assertNull(IdeaActions.scheduleIdeaNoteToTask(db, voiceNote, now + 3600_000L, now + 2000, uuid = "should-not-create-2"))
            assertNull(IdeaActions.promoteIdeaNotePriority(db, voiceNote, 3L, now + 3000, "should-not-create-3"))

            // 确认：无新任务、原记事未被软删、附件仍指向原记事、无残留提醒
            assertTrue(db.yiqi.tasksQueries.selectAllTasks().executeAsList().isEmpty())
            val noteAfter = db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == voiceNoteId }
            assertEquals(0L, noteAfter.deleted)
            val attsAfter = db.yiqi.attachmentsQueries.selectForNote(voiceNoteId).executeAsList()
            assertEquals(1, attsAfter.size)
            assertEquals(voiceNoteId, attsAfter.single().note)
            assertEquals(1, IdeaActions.countUnifiedIdeas(db))

            // 2. 无附件的遗留记事想法：三个转换函数仍正常工作
            db.yiqi.notesQueries.insertNote(null, "纯文字遗留想法1", "", null, now, now, "plain-idea-1", now)
            db.yiqi.notesQueries.insertNote(null, "纯文字遗留想法2", "", null, now, now, "plain-idea-2", now)
            db.yiqi.notesQueries.insertNote(null, "纯文字遗留想法3", "", null, now, now, "plain-idea-3", now)
            val allNotes = db.yiqi.notesQueries.selectAllNotes().executeAsList()
            val n1 = allNotes.single { it.uuid == "plain-idea-1" }
            val n2 = allNotes.single { it.uuid == "plain-idea-2" }
            val n3 = allNotes.single { it.uuid == "plain-idea-3" }
            assertTrue(IdeaActions.canConvertNoteToTask(db, n1._id))

            val doneTaskId = IdeaActions.completeIdeaNoteAsTask(db, n1, now + 4000, "ok-done")
            val schedTaskId = IdeaActions.scheduleIdeaNoteToTask(db, n2, now + 7200_000L, now + 5000, uuid = "ok-sched")
            val prioTaskId = IdeaActions.promoteIdeaNotePriority(db, n3, 2L, now + 6000, "ok-prio")
            assertTrue(doneTaskId != null && schedTaskId != null && prioTaskId != null)
            assertEquals(1L, db.yiqi.tasksQueries.selectTaskById(doneTaskId).executeAsOne().done)
            assertEquals(now + 7200_000L, db.yiqi.tasksQueries.selectTaskById(schedTaskId).executeAsOne().due)
            assertEquals(listOf(0), Reminds.load(db, schedTaskId))
            assertEquals(2L, db.yiqi.tasksQueries.selectTaskById(prioTaskId).executeAsOne().priority)
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun `带附件的想法归入记事清单保留原ID与全部附件`() {
        val db = memDb()
        try {
            db.yiqi.listsQueries.insertList("灵感归档", 0xFF4778E8.toInt().toLong(), 0L, 2L, "list-archive", now)
            val targetListId = db.yiqi.listsQueries.selectListIdByUuid("list-archive").executeAsOne()

            val voiceNoteId = IdeaActions.createQuickIdea(
                db = db,
                rawText = "开会录音要点\n后续整理",
                attachments = listOf(Triple("meeting.m4a", "audio/mp4", 8192L)),
                nowMillis = now,
                uuid = "voice-archive-1",
            )!!
            val voiceNote = db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == voiceNoteId }

            IdeaActions.archiveIdeaNoteToNote(db, voiceNote, targetListId, now + 2000)

            val archived = db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == voiceNoteId }
            assertEquals(targetListId, archived.list_id)
            assertEquals(0L, archived.deleted)
            assertEquals(Markdown.FORMAT, archived.body_format)
            assertEquals("开会录音要点", archived.title)
            assertEquals("后续整理", archived.body)
            val atts = db.yiqi.attachmentsQueries.selectForNote(voiceNoteId).executeAsList()
            assertEquals(1, atts.size)
            assertEquals("meeting.m4a", atts.single().path)
            assertEquals(0, IdeaActions.countUnifiedIdeas(db))
        } finally {
            db.driver.close()
        }
    }
}
