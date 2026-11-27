package io.github.wufei.yiqi.notes

import io.github.wufei.yiqi.db.memDb
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NoteUtils4DomainTest {

    private val now = 1_800_000_000_000L

    @Test fun `四域全局搜索命中想法待办习惯记事并过滤软删及限制每组上限`() {
        val db = memDb()
        try {
            // 1. 想法（活跃 vs 软删）
            IdeaActions.createIdea(db, "意栖想法一", emptyList(), now, "i-1")
            val delIdea = IdeaActions.createIdea(db, "意栖已删想法", emptyList(), now + 1, "i-del")!!
            IdeaActions.softDeleteIdea(db, delIdea, now + 2)

            // 2. 待办（有日期活跃 vs 软删）
            db.yiqi.tasksQueries.insertOneOff("意栖待办一", "准备发布", 2L, 0L, now, now + 3600_000L, null, null, "t-1", now)
            db.yiqi.tasksQueries.insertOneOff("意栖已删待办", "", 0L, 0L, now, now + 3600_000L, null, null, "t-del", now)
            val delTaskId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-del").executeAsOne()
            db.yiqi.tasksQueries.softDeleteTask(now + 1, now + 1, delTaskId)

            // 3. 习惯（标题/描述命中 vs 软删）
            db.yiqi.habitsQueries.insertHabit("意栖晨读", "每天十分钟", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, 20261125L, 0L, 0L, now, "h-1", now)
            db.yiqi.habitsQueries.insertHabit("夜跑", "配合意栖打卡", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, 20261125L, 0L, 1L, now, "h-2", now)
            db.yiqi.habitsQueries.insertHabit("意栖已删习惯", "", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, 20261125L, 0L, 2L, now, "h-del", now)
            val delHabitId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-del").executeAsOne()
            db.yiqi.habitsQueries.softDeleteHabit(now + 1, now + 1, delHabitId)

            // 4. 记事（已归清单 Markdown 正文命中 vs 软删）
            db.yiqi.listsQueries.insertList("文档", 1L, 0L, 2L, "l-1", now)
            val listId = db.yiqi.listsQueries.selectListIdByUuid("l-1").executeAsOne()
            db.yiqi.notesQueries.insertNote(listId, "架构", "这里介绍 **意栖** 同步设计", null, now, now, "n-1", now)
            val n1 = db.yiqi.notesQueries.selectNoteIdByUuid("n-1").executeAsOne()
            db.yiqi.notesQueries.setNoteFormat(Markdown.FORMAT, now, n1)
            db.yiqi.notesQueries.insertNote(listId, "意栖已删记事", "不应出现", null, now, now, "n-del", now)
            val nDel = db.yiqi.notesQueries.selectNoteIdByUuid("n-del").executeAsOne()
            db.yiqi.notesQueries.softDeleteNote(now + 1, now + 1, nDel)

            // 空白检索返回空
            assertTrue(NoteUtils.searchAcrossDomains(db, "   ").isEmpty)

            val hit = NoteUtils.searchAcrossDomains(db, "意栖")
            assertEquals(1, hit.ideas.size)
            assertEquals("意栖想法一", hit.ideas.single().content)
            assertEquals(1, hit.tasks.size)
            assertEquals("意栖待办一", hit.tasks.single().title)
            assertEquals(2, hit.habits.size)
            assertEquals(listOf("意栖晨读", "夜跑"), hit.habits.map { it.title })
            assertEquals(1, hit.notes.size)
            assertEquals("架构", hit.notes.single().title)
            assertEquals(1, hit.totalIdeas)

            val limited = NoteUtils.searchAcrossDomains(db, "意栖", limitPerGroup = 1)
            assertEquals(1, limited.habits.size)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `sha256 标准向量与流式文件一致性校验`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            NoteUtils.sha256(ByteArray(0)),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            NoteUtils.sha256("abc".toByteArray()),
        )

        val largePayload = ByteArray(150_000) { i -> (i * 31).toByte() }
        val expected = NoteUtils.sha256(largePayload)
        assertEquals(expected, NoteUtils.sha256(ByteArrayInputStream(largePayload)))

        val tmpDir = File("build/test-sha256-${System.nanoTime()}").apply { mkdirs() }
        try {
            val f = File(tmpDir, "blob.bin").apply { writeBytes(largePayload) }
            assertEquals(expected, NoteUtils.sha256(f))
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
