@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.core.Reminds
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class DataMigratorTest {

    private val now = 1_800_000_000_000L

    @Test fun `无日期待办与未归类闪念零丢失迁入ideas并保留附件且不污染回收站`() {
        val db = memDb()
        try {
            // 1. 无日期未完成待办（含活跃子任务、已软删子任务、提醒、标签）
            db.yiqi.tasksQueries.insertOneOff("买咖啡豆", "注意产地", 0L, 0L, 1000L, null, null, null, null, 0L)
            val undatedId = db.yiqi.tasksQueries.selectAllTasks().executeAsList().single()._id
            db.yiqi.subsQueries.insertSub(undatedId, "选浅烘", 1L, 0L)
            db.yiqi.subsQueries.insertSub(undatedId, "看日期", 0L, 1L)
            db.yiqi.subsQueries.insertSubFull(undatedId, "已删子任务", 0L, 2L, 999L, "sub-del", 999L)
            Reminds.replace(db, undatedId, listOf(0))
            db.yiqi.tagsQueries.insertTag(undatedId, "采购")

            // 2. 无日期但已完成 / 已软删待办不应迁入 ideas
            db.yiqi.tasksQueries.insertOneOff("已完成无日期", "", 0L, 0L, 1000L, null, null, null, "t-done", 1000L)
            val doneId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-done").executeAsOne()
            db.yiqi.tasksQueries.markCompleted(2000L, 2000L, doneId)

            db.yiqi.tasksQueries.insertOneOff("回收站待办", "", 0L, 0L, 1000L, null, null, null, "t-trash", 1000L)
            val trashTaskId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-trash").executeAsOne()
            db.yiqi.tasksQueries.softDeleteTask(3000L, 3000L, trashTaskId)

            // 3. 有日期待办保持不变
            db.yiqi.tasksQueries.insertOneOff("固定日程", "", 2L, 0L, 1000L, now + 3600_000L, null, null, "t-due", 1000L)

            // 4. 未归类记事（纯语音空文字 + 文本带图），以及已归类/已软删记事
            db.yiqi.listsQueries.insertList("工作", 1L, 0L, 2L, "list-work", 1000L)
            val workListId = db.yiqi.listsQueries.selectListIdByUuid("list-work").executeAsOne()

            db.yiqi.notesQueries.insertNote(null, "", "", null, 2000L, 2000L, "n-voice", 2000L)
            val voiceNoteId = db.yiqi.notesQueries.selectNoteIdByUuid("n-voice").executeAsOne()
            db.yiqi.attachmentsQueries.insertAttachment(voiceNoteId, "voice.m4a", "audio/mp4", 512L, 4000L, 0L)

            db.yiqi.notesQueries.insertNote(null, "灵感标题", "灵感正文", null, 3000L, 3000L, "n-text", 3000L)
            val textNoteId = db.yiqi.notesQueries.selectNoteIdByUuid("n-text").executeAsOne()
            db.yiqi.attachmentsQueries.insertAttachment(textNoteId, "pic.png", "image/png", 1024L, 0L, 0L)

            db.yiqi.notesQueries.insertNote(workListId, "工作笔记", "保留", null, 4000L, 4000L, "n-filed", 4000L)
            db.yiqi.notesQueries.insertNote(null, "回收站闪念", "保留在回收站", null, 5000L, 5000L, "n-trash", 5000L)
            val trashNoteId = db.yiqi.notesQueries.selectNoteIdByUuid("n-trash").executeAsOne()
            db.yiqi.notesQueries.softDeleteNote(5500L, 5500L, trashNoteId)

            val res = DataMigrator.migrate(db, now)
            assertEquals(1, res.migratedUndatedTasks)
            assertEquals(2, res.migratedUnfiledNotes)

            val ideas = db.yiqi.ideasQueries.selectAliveIdeas().executeAsList()
            assertEquals(3, ideas.size)

            val coffeeIdea = ideas.single { it.content.startsWith("买咖啡豆") }
            assertTrue(coffeeIdea.content.contains("注意产地"))
            assertTrue(coffeeIdea.content.contains("- [x] 选浅烘"))
            assertTrue(coffeeIdea.content.contains("- [ ] 看日期"))
            assertFalse(coffeeIdea.content.contains("已删子任务"))

            val voiceIdea = ideas.single { it.content == "" }
            val voiceAtts = db.yiqi.attachmentsQueries.selectForIdea(voiceIdea._id).executeAsList()
            assertEquals(1, voiceAtts.size)
            assertEquals("voice.m4a", voiceAtts.single().path)
            assertNull(voiceAtts.single().note)

            val textIdea = ideas.single { it.content == "灵感标题\n灵感正文" }
            assertEquals(listOf("pic.png"), db.yiqi.attachmentsQueries.selectForIdea(textIdea._id).executeAsList().map { it.path })

            // 原迁移行被硬删（不污染回收站），未迁移行保留
            val remainingTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            assertEquals(setOf("t-done", "t-trash", "t-due"), remainingTasks.map { it.uuid }.toSet())
            assertTrue(db.yiqi.subsQueries.selectAllSubs().executeAsList().isEmpty())
            assertTrue(db.yiqi.remindersQueries.selectAllReminders().executeAsList().isEmpty())
            assertTrue(db.yiqi.tagsQueries.selectAllTags().executeAsList().isEmpty())

            val remainingNotes = db.yiqi.notesQueries.selectAllNotes().executeAsList()
            assertEquals(setOf("n-filed", "n-trash"), remainingNotes.map { it.uuid }.toSet())
        } finally {
            db.driver.close()
        }
    }

    @Test fun `重复规则转习惯并清理未完成实例且保留已完成历史且严格幂等`() {
        val db = memDb()
        try {
            val shanghai = TimeZone.of("Asia/Shanghai")
            // 2026-11-25 07:30 Asia/Shanghai (周三 -> bit2 = 4)
            val startWed = LocalDateTime(2026, 11, 25, 7, 30, 0).toInstant(shanghai).toEpochMilliseconds()
            // 2026-11-26 21:15 UTC (周四)
            val startThuUtc = LocalDateTime(2026, 11, 26, 21, 15, 0).toInstant(TimeZone.UTC).toEpochMilliseconds()

            // 1. 每天重复系列（带 subs_json）+ 1条已完成实例 + 2条未完成实例
            val dailyId = Recurrence.createSeriesWithSubs(
                db = db,
                title = "晨间拉伸",
                note = "打开窗帘",
                priority = 1L,
                start = startWed,
                frequency = 1,
                zone = "Asia/Shanghai",
                listId = null,
                reminders = listOf(0),
                subs = listOf("肩颈" to true, "腰背" to false),
                nowMillis = startWed,
            )
            val dailySlot0 = db.yiqi.tasksQueries.selectInstanceId(dailyId, 0L).executeAsOne()
            db.yiqi.tasksQueries.markCompleted(startWed + 3600_000L, startWed + 3600_000L, dailySlot0)

            // 2. 每周重复系列（周三）
            db.yiqi.seriesQueries.insertSeries("每周复盘", "", 0L, 0L, startWed, 2L, 1L, null, "Asia/Shanghai", 0L, 0L, null, "")

            // 3. 每月重复系列
            db.yiqi.seriesQueries.insertSeries("缴房租", "查看水电", 0L, 0L, startThuUtc, 3L, 1L, null, "UTC", 0L, 0L, null, "")

            // 4. 已软删系列不应迁为习惯
            db.yiqi.seriesQueries.insertSeries("已删系列", "", 0L, 0L, startThuUtc, 1L, 1L, null, "UTC", 0L, 0L, null, "")
            val delSeriesId = db.yiqi.seriesQueries.selectAllSeries().executeAsList().first { it.title == "已删系列" }._id
            db.yiqi.seriesQueries.tombstoneSeries(now - 5000L, now - 5000L, delSeriesId)

            val res1 = DataMigrator.migrate(db, now)
            assertEquals(3, res1.migratedSeries)
            assertEquals(1, res1.detachedDoneRecurringTasks)
            assertTrue(res1.cleanedRecurringTasks >= 1)

            val habits = db.yiqi.habitsQueries.selectAliveHabits().executeAsList()
            assertEquals(3, habits.size)

            val dailyHabit = habits.single { it.title == "晨间拉伸" }
            assertEquals(HabitMath.FreqType.DAILY.toLong(), dailyHabit.freq_type)
            assertEquals(7 * 60L + 30L, dailyHabit.remind_time)
            assertEquals(20261125L, dailyHabit.start_date)
            assertTrue(dailyHabit.description.contains("打开窗帘"))
            assertTrue(dailyHabit.description.contains("- [ ] 肩颈"))

            val weeklyHabit = habits.single { it.title == "每周复盘" }
            assertEquals(HabitMath.FreqType.WEEKLY_DAYS.toLong(), weeklyHabit.freq_type)
            assertEquals(4L, weeklyHabit.freq_value) // 周三 = bit2 = 4

            val monthlyHabit = habits.single { it.title == "缴房租" }
            assertEquals(HabitMath.FreqType.WEEKLY_QUOTA.toLong(), monthlyHabit.freq_type)
            assertEquals(1L, monthlyHabit.freq_value)
            assertEquals(21 * 60L + 15L, monthlyHabit.remind_time)
            assertTrue(monthlyHabit.description.contains("每月"))

            // 已完成历史实例保留且摘除 series/slot
            val tasksAfter = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            assertEquals(1, tasksAfter.size)
            val keptDone = tasksAfter.single()
            assertEquals(1L, keptDone.done)
            assertNull(keptDone.series)
            assertNull(keptDone.slot)
            assertFalse(keptDone.uuid.isNullOrBlank())

            // 所有 series 均已软删
            assertTrue(db.yiqi.seriesQueries.selectAllSeries().executeAsList().all { it.deleted > 0L })

            // 严格幂等：二次运行零变更
            val res2 = DataMigrator.migrate(db, now + 10_000L)
            assertEquals(0, res2.totalChanges)
            assertEquals(3, db.yiqi.habitsQueries.selectAliveHabits().executeAsList().size)
            assertEquals(1, db.yiqi.tasksQueries.selectAllTasks().executeAsList().size)
        } finally {
            db.driver.close()
        }
    }

    @Test fun `项目内待排期主任务在反复迁移后保持原样不被迁入ideas`() {
        val db = memDb()
        try {
            val pid = db.yiqi.projectsQueries.insertProject(
                title = "装修", description = "", color = 1L, icon = 0L, target_date = null,
                status = 0L, pin = 0L, sort = 0L, created = 1000L, uuid = "p-1", updated_at = 1000L,
            ).let { db.yiqi.projectsQueries.selectProjectIdByUuid("p-1").executeAsOne() }

            // 项目内待排期主任务（due = null）——绝不可被 DataMigrator 吞掉转想法
            db.yiqi.tasksQueries.insertProjectTask("选瓷砖", "", 0L, 1000L, null, null, pid, 0L, "pt-1", 1000L)
            // 项目内已排期主任务
            db.yiqi.tasksQueries.insertProjectTask("约师傅", "", 2L, 1000L, now + 3600_000L, null, pid, 1L, "pt-2", 1000L)
            // 项目内已软删主任务
            db.yiqi.tasksQueries.insertProjectTask("废弃项", "", 0L, 1000L, null, null, pid, 2L, "pt-3", 1000L)
            val trashed = db.yiqi.tasksQueries.selectTaskIdByUuid("pt-3").executeAsOne()
            db.yiqi.tasksQueries.softDeleteTask(2000L, 2000L, trashed)

            // 普通无日期待办仍按口径迁入想法
            db.yiqi.tasksQueries.insertOneOff("普通无日期", "", 0L, 0L, 1000L, null, null, null, "t-plain", 1000L)

            val res1 = DataMigrator.migrate(db, now)
            assertEquals(1, res1.migratedUndatedTasks, "仅普通无日期待办迁入想法")
            assertEquals(1, db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().single().let { if (it.content == "普通无日期") 1 else 0 })

            // 项目主任务原样保留（反复迁移幂等）
            repeat(3) { DataMigrator.migrate(db, now + it * 100L) }
            val remaining = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            assertEquals(setOf("pt-1", "pt-2", "pt-3"), remaining.map { it.uuid }.toSet())
            assertNull(remaining.first { it.uuid == "pt-1" }.due)
            assertEquals(now + 3600_000L, remaining.first { it.uuid == "pt-2" }.due)
            assertEquals(1, db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().size, "想法不再增加")
        } finally {
            db.driver.close()
        }
    }

    @Test fun `无日期无项目但带未删子任务的任务在反复迁移后仍完整保留`() {
        val db = memDb()
        try {
            // 1. 曾被旧版解绑的无日期任务，但拥有未删多级子任务 -> 必须保留
            db.yiqi.tasksQueries.insertOneOff("带子任务无日期", "备注", 2L, 0L, 1000L, null, null, null, "t-with-subs", 1500L)
            val keepId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-with-subs").executeAsOne()
            db.yiqi.subsQueries.insertSubFull(keepId, "父级子任务", 0L, 0L, 0L, "s-parent", 1500L)
            val parentSubId = db.yiqi.subsQueries.selectSubIdByUuid("s-parent").executeAsOne()
            db.yiqi.subsQueries.insertSubTree(
                task = keepId,
                parent_id = parentSubId,
                title = "孙级子任务",
                done = 0L,
                priority = 2L,
                sort = 0L,
                deleted = 0L,
                uuid = "s-child",
                updated_at = 1500L,
            )

            // 2. 无日期、无项目且无活跃子任务的普通任务 -> 仍按既有规则迁入想法
            db.yiqi.tasksQueries.insertOneOff("普通无日期", "", 0L, 0L, 1000L, null, null, null, "t-plain", 1000L)
            // 3. 仅有已软删子任务的无日期任务不享受保护，仍应迁入想法
            db.yiqi.tasksQueries.insertOneOff("仅删除子任务的无日期", "", 0L, 0L, 1000L, null, null, null, "t-deleted-sub", 1000L)
            val deletedSubTaskId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-deleted-sub").executeAsOne()
            db.yiqi.subsQueries.insertSubFull(deletedSubTaskId, "已删子任务", 0L, 0L, 777L, "s-deleted", 777L)

            repeat(3) { round ->
                val res = DataMigrator.migrate(db, now + round * 1_000L, preserveUndatedTasksWithSubs = true)
                assertEquals(if (round == 0) 2 else 0, res.migratedUndatedTasks)
            }

            val remaining = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            assertEquals(setOf("t-with-subs"), remaining.map { it.uuid }.toSet())
            val kept = remaining.single()
            assertEquals("带子任务无日期", kept.title)
            assertEquals("备注", kept.note)
            assertEquals(2L, kept.priority)
            assertNull(kept.due)
            assertNull(kept.project_id)
            assertEquals(0L, kept.deleted)
            assertEquals("t-with-subs", kept.uuid)
            assertEquals(1000L, kept.created)

            val keptSubs = db.yiqi.subsQueries.selectForTask(keepId).executeAsList()
            assertEquals(setOf("s-parent", "s-child"), keptSubs.map { it.uuid }.toSet())
            val child = keptSubs.single { it.uuid == "s-child" }
            assertEquals(parentSubId, child.parent_id)
            assertEquals(2L, child.priority)

            val ideas = db.yiqi.ideasQueries.selectAliveIdeas().executeAsList()
            assertEquals(2, ideas.size)
            assertTrue(ideas.any { it.content == "普通无日期" })
            assertTrue(ideas.any { it.content == "仅删除子任务的无日期" })
        } finally {
            db.driver.close()
        }
    }

    @Test fun `已升级到v7的数据库反复openAndMigrate保护带子任务无日期任务并继续迁移普通无日期任务`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            var db = SchemaMigrations.openAndMigrate(driver, now)
            assertEquals(7L, SchemaMigrations.readUserVersion(driver))

            db.yiqi.tasksQueries.insertOneOff("带未删子任务", "备注", 2L, 0L, 1000L, null, null, null, "t-v7-subs", 1000L)
            val withSubsId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-v7-subs").executeAsOne()
            db.yiqi.subsQueries.insertSubFull(withSubsId, "父任务", 0L, 0L, 0L, "s-v7-parent", 1000L)
            val parentId = db.yiqi.subsQueries.selectSubIdByUuid("s-v7-parent").executeAsOne()
            db.yiqi.subsQueries.insertSubTree(
                task = withSubsId,
                parent_id = parentId,
                title = "子任务",
                done = 0L,
                priority = 2L,
                sort = 0L,
                deleted = 0L,
                uuid = "s-v7-child",
                updated_at = 1000L,
            )
            db.yiqi.tasksQueries.insertOneOff("普通无日期", "", 0L, 0L, 1000L, null, null, null, "t-v7-plain", 1000L)

            repeat(3) { round ->
                db = SchemaMigrations.openAndMigrate(driver, now + (round + 1) * 1_000L)
                assertEquals(7L, SchemaMigrations.readUserVersion(driver))
                val tasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
                assertEquals(setOf("t-v7-subs"), tasks.map { it.uuid }.toSet())
                val kept = tasks.single()
                assertEquals(2L, kept.priority)
                assertNull(kept.due)
                assertNull(kept.project_id)
                assertEquals(0L, kept.deleted)
                assertEquals(1000L, kept.created)
                val subs = db.yiqi.subsQueries.selectForTask(withSubsId).executeAsList()
                assertEquals(setOf("s-v7-parent", "s-v7-child"), subs.map { it.uuid }.toSet())
                assertEquals(parentId, subs.single { it.uuid == "s-v7-child" }.parent_id)
                assertEquals(2L, subs.single { it.uuid == "s-v7-child" }.priority)
                val ideas = db.yiqi.ideasQueries.selectAliveIdeas().executeAsList()
                assertEquals(1, ideas.size)
                assertEquals("普通无日期", ideas.single().content)
            }
        } finally {
            driver.close()
        }
    }
}
