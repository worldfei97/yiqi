package io.github.wufei.yiqi.notes

import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.db.memDb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IdeaActionsNewTest {

    private val now = 1_800_000_000_000L

    @Test fun `新建、编辑、软删与恢复想法保留附件与计数`() {
        val db = memDb()
        try {
            assertNull(IdeaActions.createIdea(db, "   ", emptyList(), now))

            val id1 = assertNotNull(
                IdeaActions.createIdea(
                    db = db,
                    content = "语音速记\n补充一点细节",
                    attachments = listOf(
                        IdeaActions.IdeaAttachmentInput("voice.m4a", "audio/mp4", 4096L, 2500L, "sha-voice"),
                    ),
                    nowMillis = now,
                    uuid = "idea-1",
                )
            )
            // 纯媒体空文本也允许创建
            val id2 = assertNotNull(
                IdeaActions.createIdea(
                    db = db,
                    content = "",
                    attachments = listOf(
                        IdeaActions.IdeaAttachmentInput("shot.png", "image/png", 1024L, 0L, "sha-shot"),
                    ),
                    nowMillis = now + 1000,
                    uuid = "idea-2",
                )
            )
            assertEquals(2, IdeaActions.countIdeas(db))

            IdeaActions.updateIdea(db, id1, "更新后的想法", now + 2000)
            assertEquals("更新后的想法", db.yiqi.ideasQueries.selectIdeaById(id1).executeAsOne().content)

            IdeaActions.softDeleteIdea(db, id1, now + 3000)
            assertEquals(1, IdeaActions.countIdeas(db))
            assertNotEquals(0L, db.yiqi.ideasQueries.selectIdeaById(id1).executeAsOne().deleted)

            IdeaActions.restoreIdea(db, id1, now + 4000)
            assertEquals(2, IdeaActions.countIdeas(db))
            val atts = db.yiqi.attachmentsQueries.selectForIdea(id1).executeAsList()
            assertEquals(1, atts.size)
            assertEquals("sha-voice", atts.single().sha256)
            assertNull(atts.single().note)
            assertEquals(id1, atts.single().idea)
            assertEquals(id2, db.yiqi.ideasQueries.selectIdeaIdByUuid("idea-2").executeAsOne())
        } finally {
            db.driver.close()
        }
    }

    @Test fun `想法转待办校验强制日期与附件保护并支持丢弃附件强转`() {
        val db = memDb()
        try {
            val plainId = IdeaActions.createIdea(db, "明天交电费\n记得看账单", emptyList(), now, "idea-plain")!!
            assertTrue(IdeaActions.canConvertIdeaToTask(db, plainId))

            val taskId = assertNotNull(
                IdeaActions.convertIdeaToTask(
                    db = db,
                    ideaId = plainId,
                    dueMillis = now + 86_400_000L,
                    endMillis = now + 90_000_000L,
                    priority = 2L,
                    reminders = listOf(0, 15),
                    nowMillis = now + 1000,
                    taskUuid = "task-from-idea",
                )
            )
            val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals("明天交电费", task.title)
            assertEquals("记得看账单", task.note)
            assertEquals(now + 86_400_000L, task.due)
            assertEquals(now + 90_000_000L, task.end)
            assertEquals(2L, task.priority)
            assertEquals(listOf(0, 15), Reminds.load(db, taskId))
            assertEquals(0, IdeaActions.countIdeas(db))

            // 带附件的想法默认拒绝转为待办
            val mediaId = IdeaActions.createIdea(
                db = db,
                content = "带图想法",
                attachments = listOf(IdeaActions.IdeaAttachmentInput("p.png", "image/png", 10L)),
                nowMillis = now,
                uuid = "idea-media",
            )!!
            assertFalse(IdeaActions.canConvertIdeaToTask(db, mediaId))
            assertNull(IdeaActions.convertIdeaToTask(db, mediaId, dueMillis = now + 3600_000L, nowMillis = now + 1000))
            assertEquals(1, IdeaActions.countIdeas(db))

            // allowDropAttachments = true 时软删附件并转换
            val droppedTaskId = assertNotNull(
                IdeaActions.convertIdeaToTask(
                    db = db,
                    ideaId = mediaId,
                    dueMillis = now + 3600_000L,
                    allowDropAttachments = true,
                    nowMillis = now + 2000,
                    taskUuid = "task-dropped-att",
                )
            )
            assertEquals("带图想法", db.yiqi.tasksQueries.selectTaskById(droppedTaskId).executeAsOne().title)
            assertTrue(db.yiqi.attachmentsQueries.selectForIdea(mediaId).executeAsList().isEmpty())
            assertTrue(db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().single().deleted > 0L)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `想法转习惯与归入记事及待办退回想法`() {
        val db = memDb()
        try {
            // 1. 想法 -> 习惯
            val ideaHabitId = IdeaActions.createIdea(db, "每天喝水\n保持 8 杯", emptyList(), now, "idea-h")!!
            val habitId = assertNotNull(
                IdeaActions.convertIdeaToHabit(
                    db = db,
                    ideaId = ideaHabitId,
                    periodTag = HabitMath.PeriodTag.MORNING.toLong(),
                    freqType = HabitMath.FreqType.DAILY.toLong(),
                    freqValue = 1L,
                    targetCount = 8L,
                    unit = "杯",
                    remindTime = 9 * 60L,
                    startDate = 20261125L,
                    nowMillis = now + 1000,
                    habitUuid = "hab-from-idea",
                )
            )
            val habit = db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOne()
            assertEquals("每天喝水", habit.title)
            assertEquals("保持 8 杯", habit.description)
            assertEquals(8L, habit.target_count)
            assertEquals("杯", habit.unit)
            assertNotEquals(0L, db.yiqi.ideasQueries.selectIdeaById(ideaHabitId).executeAsOne().deleted)

            // 2. 想法 -> 归入记事（附件无缝改挂 note）
            db.yiqi.listsQueries.insertList("灵感箱", 1L, 0L, 2L, "list-notes", now)
            val listId = db.yiqi.listsQueries.selectListIdByUuid("list-notes").executeAsOne()
            val ideaNoteId = IdeaActions.createIdea(
                db = db,
                content = "会议记录\n重点总结",
                attachments = listOf(IdeaActions.IdeaAttachmentInput("rec.wav", "audio/wav", 2048L, 5000L, "sha-wav")),
                nowMillis = now,
                uuid = "idea-n",
            )!!
            val noteId = assertNotNull(IdeaActions.archiveIdeaToNote(db, ideaNoteId, listId, now + 2000, "note-from-idea"))
            val note = db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == noteId }
            assertEquals(listId, note.list_id)
            assertEquals("会议记录", note.title)
            assertEquals("重点总结", note.body)
            assertEquals(Markdown.FORMAT, note.body_format)
            val movedAtt = db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList().single()
            assertEquals("sha-wav", movedAtt.sha256)
            assertNull(movedAtt.idea)
            assertEquals(noteId, movedAtt.note)
            assertNotEquals(0L, db.yiqi.ideasQueries.selectIdeaById(ideaNoteId).executeAsOne().deleted)

            // 3. 待办 -> 退回想法（带备注、子任务与提醒）
            db.yiqi.tasksQueries.insertOneOff("准备分享", "整理幻灯片", 2L, 0L, now, now + 7200_000L, null, null, "t-return", now)
            val taskId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-return").executeAsOne()
            Reminds.replace(db, taskId, listOf(0, 15))
            db.yiqi.subsQueries.insertSub(taskId, "搜集素材", 1L, 0L)
            db.yiqi.subsQueries.insertSub(taskId, "演练一遍", 0L, 1L)

            val returnedIdeaId = assertNotNull(IdeaActions.returnTaskToIdea(db, taskId, now + 3000, "idea-returned"))
            val returnedIdea = db.yiqi.ideasQueries.selectIdeaById(returnedIdeaId).executeAsOne()
            assertEquals("准备分享\n整理幻灯片\n\n- [x] 搜集素材\n- [ ] 演练一遍", returnedIdea.content)
            assertNotEquals(0L, db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne().deleted)
            assertTrue(Reminds.load(db, taskId).isEmpty())
            assertTrue(db.yiqi.subsQueries.selectForTask(taskId).executeAsList().isEmpty())
        } finally {
            db.driver.close()
        }
    }

    @Test fun `想法转习惯会软删附件避免孤儿记录`() {
        val db = memDb()
        try {
            val ideaId = assertNotNull(
                IdeaActions.createIdea(
                    db = db,
                    content = "夜跑半小时\n周末也保持",
                    attachments = listOf(
                        IdeaActions.IdeaAttachmentInput("run.jpg", "image/jpeg", 2048L, 0L, "sha-run"),
                    ),
                    nowMillis = now,
                    uuid = "idea-habit-att",
                )
            )
            val habitId = assertNotNull(
                IdeaActions.convertIdeaToHabit(
                    db = db,
                    ideaId = ideaId,
                    freqType = HabitMath.FreqType.DAILY.toLong(),
                    freqValue = 1L,
                    targetCount = 1L,
                    unit = "次",
                    startDate = 20261125L,
                    nowMillis = now + 1000,
                    habitUuid = "hab-drop-att",
                )
            )
            assertEquals("夜跑半小时", db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOne().title)
            // 习惯域不承载附件：转换后附件行随想法一并软删，不能悬挂为孤儿
            assertTrue(db.yiqi.attachmentsQueries.selectForIdea(ideaId).executeAsList().isEmpty())
            assertTrue(db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().single().deleted > 0L)
            assertNotEquals(0L, db.yiqi.ideasQueries.selectIdeaById(ideaId).executeAsOne().deleted)
        } finally {
            db.driver.close()
        }
    }
}
