@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.e2e

import io.github.wufei.yiqi.backup.AutoBackup
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.core.TrashAutoPurge
import io.github.wufei.yiqi.db.DataMigrator
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.e2e.E2ETestSupport.DAY_MS
import io.github.wufei.yiqi.e2e.E2ETestSupport.FIXED_NOW
import io.github.wufei.yiqi.e2e.E2ETestSupport.HOUR_MS
import io.github.wufei.yiqi.e2e.E2ETestSupport.SHANGHAI
import io.github.wufei.yiqi.e2e.E2ETestSupport.UTC
import io.github.wufei.yiqi.e2e.E2ETestSupport.buildZipBackup
import io.github.wufei.yiqi.e2e.E2ETestSupport.buildZipWithRawEntries
import io.github.wufei.yiqi.e2e.E2ETestSupport.createPngBytes
import io.github.wufei.yiqi.e2e.E2ETestSupport.createWavBytes
import io.github.wufei.yiqi.e2e.E2ETestSupport.millisAt
import io.github.wufei.yiqi.e2e.E2ETestSupport.openRawFileDriver
import io.github.wufei.yiqi.e2e.E2ETestSupport.seedLegacyV02Schema
import io.github.wufei.yiqi.e2e.E2ETestSupport.useFileDb
import io.github.wufei.yiqi.e2e.E2ETestSupport.withTempDir
import io.github.wufei.yiqi.e2e.E2ETestSupport.ymd
import io.github.wufei.yiqi.notes.IdeaActions
import io.github.wufei.yiqi.notes.Markdown
import io.github.wufei.yiqi.notes.NoteUtils
import kotlinx.datetime.LocalDate
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class Tier2BoundaryE2ETest {

    // =========================================================================
    // Group 1: Ideas Boundaries & Negative Inputs
    // =========================================================================

    @Test
    fun T2_G1_01_blankAndWhitespaceOnlyIdeasRejected() = withTempDir("t2g1-01-") { dir ->
        useFileDb(dir) { db ->
            assertNull(IdeaActions.createIdea(db, "", emptyList(), FIXED_NOW))
            assertNull(IdeaActions.createIdea(db, "   ", emptyList(), FIXED_NOW + 1))
            assertNull(IdeaActions.createIdea(db, "\n\t\r ", emptyList(), FIXED_NOW + 2))
            assertEquals(0, IdeaActions.countIdeas(db))
            assertTrue(db.yiqi.ideasQueries.selectAllIdeas().executeAsList().isEmpty())
        }
    }

    @Test
    fun T2_G1_02_attachmentOnlyIdeaAllowedAndPreservedOnArchive() = withTempDir("t2g1-02-") { dir ->
        val wav = createWavBytes(300)
        val sha = NoteUtils.sha256(wav)
        useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("语音箱", 1L, 0L, 2L, "list-v", FIXED_NOW)
            val lId = db.yiqi.listsQueries.selectListIdByUuid("list-v").executeAsOne()

            val ideaId = IdeaActions.createIdea(
                db = db,
                content = "   ",
                attachments = listOf(IdeaActions.IdeaAttachmentInput("only-voice.wav", "audio/wav", wav.size.toLong(), 300L, sha)),
                nowMillis = FIXED_NOW,
            )
            assertNotNull(ideaId)
            assertEquals(1, IdeaActions.countIdeas(db))
            assertEquals("", db.yiqi.ideasQueries.selectIdeaById(ideaId).executeAsOne().content)

            val noteId = IdeaActions.archiveIdeaToNote(db, ideaId, lId, FIXED_NOW + 1000L)!!
            val note = db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == noteId }
            assertEquals("", note.title)
            val atts = db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList()
            assertEquals(1, atts.size)
            assertEquals("only-voice.wav", atts.single().path)
            assertEquals(sha, atts.single().sha256)
        }
    }

    @Test
    fun T2_G1_03_attachmentGuardBlocksConvertToTaskUnlessExplicitlyDropped() = withTempDir("t2g1-03-") { dir ->
        val png = createPngBytes("guard")
        useFileDb(dir) { db ->
            val ideaId = IdeaActions.createIdea(
                db = db,
                content = "带截图的想法\n需要排期",
                attachments = listOf(IdeaActions.IdeaAttachmentInput("shot.png", "image/png", png.size.toLong(), 0L, NoteUtils.sha256(png))),
                nowMillis = FIXED_NOW,
            )!!

            assertFalse(IdeaActions.canConvertIdeaToTask(db, ideaId))
            assertNull(
                IdeaActions.convertIdeaToTask(
                    db = db,
                    ideaId = ideaId,
                    dueMillis = FIXED_NOW + HOUR_MS,
                    allowDropAttachments = false,
                    nowMillis = FIXED_NOW + 100L,
                )
            )
            // Idea & attachment must remain active
            assertEquals(1, IdeaActions.countIdeas(db))
            assertEquals(1, db.yiqi.attachmentsQueries.selectForIdea(ideaId).executeAsList().size)
            assertEquals(0L, db.yiqi.tasksQueries.countAliveTasks().executeAsOne())

            // Explicit discard succeeds & soft-deletes attachment + idea
            val taskId = IdeaActions.convertIdeaToTask(
                db = db,
                ideaId = ideaId,
                dueMillis = FIXED_NOW + HOUR_MS,
                allowDropAttachments = true,
                nowMillis = FIXED_NOW + 200L,
            )
            assertNotNull(taskId)
            assertEquals(0, IdeaActions.countIdeas(db))
            assertTrue(db.yiqi.attachmentsQueries.selectForIdea(ideaId).executeAsList().isEmpty())
            val allAtts = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
            assertEquals(1, allAtts.size)
            assertEquals(FIXED_NOW + 200L, allAtts.single().deleted)
        }
    }

    @Test
    fun T2_G1_06_droppedAndDeletedIdeaAttachmentsStayDeletedAcrossTrashRestore() = withTempDir("t2g1-06-") { dir ->
        val mediaDir = File(dir, "media").apply { mkdirs() }
        val dropPng = createPngBytes("drop-att")
        val keepPng = createPngBytes("keep-att")
        val singleDelPng = createPngBytes("single-del-att")
        File(mediaDir, "drop.png").writeBytes(dropPng)
        File(mediaDir, "keep.png").writeBytes(keepPng)
        File(mediaDir, "single-del.png").writeBytes(singleDelPng)

        useFileDb(dir) { db ->
            // 1. Idea converted to Task with allowDropAttachments = true -> Trash restore must NOT resurrect dropped attachment
            val ideaDrop = IdeaActions.createIdea(
                db = db,
                content = "带附件转待办后恢复",
                attachments = listOf(
                    IdeaActions.IdeaAttachmentInput("drop.png", "image/png", dropPng.size.toLong(), 0L, NoteUtils.sha256(dropPng)),
                ),
                nowMillis = FIXED_NOW,
            )!!
            assertNotNull(
                IdeaActions.convertIdeaToTask(
                    db = db,
                    ideaId = ideaDrop,
                    dueMillis = FIXED_NOW + HOUR_MS,
                    allowDropAttachments = true,
                    nowMillis = FIXED_NOW + 100L,
                )
            )
            db.yiqi.transaction {
                IdeaActions.restoreIdea(db, ideaDrop, FIXED_NOW + 200L)
                db.yiqi.attachmentsQueries.restoreForIdea(FIXED_NOW + 200L, ideaDrop)
            }
            assertTrue(db.yiqi.attachmentsQueries.selectForIdea(ideaDrop).executeAsList().isEmpty())
            assertTrue(db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().single { it.path == "drop.png" }.deleted > 0L)

            // 2. Individually deleted attachment stays deleted across Idea soft-delete + Trash restore,
            //    while disk media is preserved until TrashAutoPurge deletes the DB row.
            val idea2 = IdeaActions.createIdea(
                db = db,
                content = "保留与单删附件",
                attachments = listOf(
                    IdeaActions.IdeaAttachmentInput("keep.png", "image/png", keepPng.size.toLong(), 0L, NoteUtils.sha256(keepPng)),
                    IdeaActions.IdeaAttachmentInput("single-del.png", "image/png", singleDelPng.size.toLong(), 0L, NoteUtils.sha256(singleDelPng)),
                ),
                nowMillis = FIXED_NOW,
            )!!
            val singleDelRow = db.yiqi.attachmentsQueries.selectForIdea(idea2).executeAsList().single { it.path == "single-del.png" }
            db.yiqi.attachmentsQueries.softDeleteDetachedAttachment(FIXED_NOW + 150L, FIXED_NOW + 150L, singleDelRow._id)
            assertEquals(0, NoteUtils.deleteUnusedMediaFiles(db, mediaDir, listOf("single-del.png")))
            assertTrue(File(mediaDir, "single-del.png").isFile, "Media file referenced by Trash tombstone must stay on disk until purge")

            IdeaActions.softDeleteIdea(db, idea2, FIXED_NOW + 250L)
            db.yiqi.transaction {
                IdeaActions.restoreIdea(db, idea2, FIXED_NOW + 300L)
                db.yiqi.attachmentsQueries.restoreForIdea(FIXED_NOW + 300L, idea2)
            }
            val activeAfterRestore = db.yiqi.attachmentsQueries.selectForIdea(idea2).executeAsList()
            assertEquals(listOf("keep.png"), activeAfterRestore.map { it.path })

            // Once retention expires, TrashAutoPurge removes standalone tombstones and disk files
            val purged = TrashAutoPurge.purgeExpired(db, FIXED_NOW + 150L + 30 * DAY_MS) { rel ->
                File(mediaDir, rel).delete()
            }
            assertTrue(purged.purgedAttachments >= 2)
            assertFalse(File(mediaDir, "single-del.png").exists())
            assertFalse(File(mediaDir, "drop.png").exists())
            assertTrue(File(mediaDir, "keep.png").isFile)
        }
    }

    @Test
    fun T2_G1_04_convertMissingOrDeletedIdeaReturnsNull() = withTempDir("t2g1-04-") { dir ->
        useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("工作", 1L, 0L, 2L, "l-w", FIXED_NOW)
            val lId = db.yiqi.listsQueries.selectListIdByUuid("l-w").executeAsOne()

            // Non-existent idea ID
            assertNull(IdeaActions.convertIdeaToTask(db, 9999L, FIXED_NOW + HOUR_MS, nowMillis = FIXED_NOW))
            assertNull(IdeaActions.convertIdeaToHabit(db, 9999L, startDate = 20261125L, nowMillis = FIXED_NOW))
            assertNull(IdeaActions.archiveIdeaToNote(db, 9999L, lId, nowMillis = FIXED_NOW))

            // Soft-deleted idea ID
            val ideaId = IdeaActions.createIdea(db, "已删想法", nowMillis = FIXED_NOW)!!
            IdeaActions.softDeleteIdea(db, ideaId, FIXED_NOW + 100L)
            assertNull(IdeaActions.convertIdeaToTask(db, ideaId, FIXED_NOW + HOUR_MS, nowMillis = FIXED_NOW + 200L))
            assertNull(IdeaActions.convertIdeaToHabit(db, ideaId, startDate = 20261125L, nowMillis = FIXED_NOW + 200L))
            assertNull(IdeaActions.archiveIdeaToNote(db, ideaId, lId, nowMillis = FIXED_NOW + 200L))
        }
    }

    @Test
    fun T2_G1_05_convertIdeaToHabitCoercesInvalidTargetCountAndBlankTitle() = withTempDir("t2g1-05-") { dir ->
        val wav = createWavBytes(100)
        useFileDb(dir) { db ->
            val ideaId = IdeaActions.createIdea(
                db = db,
                content = "",
                attachments = listOf(IdeaActions.IdeaAttachmentInput("a.wav", "audio/wav", wav.size.toLong())),
                nowMillis = FIXED_NOW,
            )!!
            val habitId = IdeaActions.convertIdeaToHabit(
                db = db,
                ideaId = ideaId,
                title = "   ",
                targetCount = -5L,
                unit = "   ",
                startDate = 20261125L,
                nowMillis = FIXED_NOW + 100L,
            )!!
            val habit = db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOne()
            assertEquals("新习惯", habit.title)
            assertEquals(1L, habit.target_count)
            assertEquals("次", habit.unit)
        }
    }

    // =========================================================================
    // Group 2: Tasks & QuickAdd Boundaries
    // =========================================================================

    @Test
    fun T2_G2_01_quickAddRejectsInvalidCalendarAndPastTokens() {
        val feb30 = QuickAdd.parse("2月30日 纪念日", FIXED_NOW, SHANGHAI)
        assertEquals(0L, feb30.due)
        assertEquals("2月30日 纪念日", feb30.title)

        val nonLeap = QuickAdd.parse("2026-02-29 闰年不存在", FIXED_NOW, SHANGHAI)
        assertEquals(0L, nonLeap.due)
        assertEquals("2026-02-29 闰年不存在", nonLeap.title)

        val yesterday = QuickAdd.parse("昨天 忘了", FIXED_NOW, SHANGHAI)
        assertEquals(0L, yesterday.due)
        assertEquals("昨天 忘了", yesterday.title)

        val blank = QuickAdd.parse("   ", FIXED_NOW, SHANGHAI)
        assertEquals(0L, blank.due)
        assertEquals("", blank.title)
        assertEquals(0, blank.priority)
    }

    @Test
    fun T2_G2_02_quickAddRetiresLowPriorityAndWrapsPastMonthDay() {
        val lowCn = QuickAdd.parse("顺手的事 !低", FIXED_NOW, SHANGHAI)
        assertEquals(0, lowCn.priority)
        assertEquals("顺手的事", lowCn.title)

        val lowNum = QuickAdd.parse("顺手的事 !1", FIXED_NOW, SHANGHAI)
        assertEquals(0, lowNum.priority)
        assertEquals("顺手的事", lowNum.title)

        // FIXED_NOW is 2026-11-25 -> 11/1 is in the past -> wraps to 2027-11-01 09:00
        val wrapped = QuickAdd.parse("11/1 出差", FIXED_NOW, SHANGHAI)
        assertEquals(millisAt(2027, 11, 1, 9, 0, SHANGHAI), wrapped.due)
        assertEquals("出差", wrapped.title)
    }

    @Test
    fun T2_G2_03_quickAddAndIdeaConvertDropEndWhenNotAfterDue() = withTempDir("t2g2-03-") { dir ->
        val reverseRange = QuickAdd.parse("今天 15:00-14:00 会议", FIXED_NOW, SHANGHAI)
        assertEquals(millisAt(2026, 11, 25, 15, 0, SHANGHAI), reverseRange.due)
        assertEquals(0L, reverseRange.end)
        assertEquals("会议", reverseRange.title)

        useFileDb(dir) { db ->
            val idea1 = IdeaActions.createIdea(db, "等于开始时间", nowMillis = FIXED_NOW)!!
            val t1 = IdeaActions.convertIdeaToTask(db, idea1, dueMillis = FIXED_NOW, endMillis = FIXED_NOW, nowMillis = FIXED_NOW + 10)!!
            assertNull(db.yiqi.tasksQueries.selectTaskById(t1).executeAsOne().end)

            val idea2 = IdeaActions.createIdea(db, "早于开始时间", nowMillis = FIXED_NOW + 1)!!
            val t2 = IdeaActions.convertIdeaToTask(db, idea2, dueMillis = FIXED_NOW, endMillis = FIXED_NOW - 1000L, nowMillis = FIXED_NOW + 20)!!
            assertNull(db.yiqi.tasksQueries.selectTaskById(t2).executeAsOne().end)
        }
    }

    @Test
    fun T2_G2_04_spanMidnightTaskNotOverdueWhenEndToday() = withTempDir("t2g2-04-") { dir ->
        val twoDaysAgo = millisAt(2026, 11, 23, 10, 0, SHANGHAI)
        val tonight = millisAt(2026, 11, 25, 23, 0, SHANGHAI)

        useFileDb(dir) { db ->
            db.yiqi.tasksQueries.insertOneOff("跨天进行中", "", 2L, 0L, twoDaysAgo, twoDaysAgo, tonight, null, "t-span", FIXED_NOW)
            val tasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L }
            val grouped = TaskGrouper.group(tasks, "today", SHANGHAI, FIXED_NOW)
            assertEquals(listOf("今天"), grouped.map { it.first })
            assertEquals("跨天进行中", grouped.single().second.single().title)
        }
    }

    @Test
    fun T2_G2_05_returnTaskToIdeaExcludesDeletedSubtasksAndMissingTaskReturnsNull() = withTempDir("t2g2-05-") { dir ->
        useFileDb(dir) { db ->
            assertNull(IdeaActions.returnTaskToIdea(db, 8888L, FIXED_NOW))

            db.yiqi.tasksQueries.insertOneOff("测试退回", "主备注", 0L, 0L, FIXED_NOW, FIXED_NOW + HOUR_MS, null, null, "t-sub", FIXED_NOW)
            val tId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-sub").executeAsOne()
            db.yiqi.subsQueries.insertSub(tId, "活跃已完成", 1L, 0L)
            db.yiqi.subsQueries.insertSub(tId, "活跃未完成", 0L, 1L)
            db.yiqi.subsQueries.insertSubFull(tId, "已软删子项", 0L, 2L, FIXED_NOW, "sub-del", FIXED_NOW)

            val ideaId = IdeaActions.returnTaskToIdea(db, tId, FIXED_NOW + 1000L)!!
            val content = db.yiqi.ideasQueries.selectIdeaById(ideaId).executeAsOne().content
            assertTrue(content.contains("- [x] 活跃已完成"))
            assertTrue(content.contains("- [ ] 活跃未完成"))
            assertFalse(content.contains("已软删子项"))

            // Calling again on now-deleted task returns null
            assertNull(IdeaActions.returnTaskToIdea(db, tId, FIXED_NOW + 2000L))
        }
    }

    // =========================================================================
    // Group 3: Habits Boundaries
    // =========================================================================

    @Test
    fun T2_G3_01_missedDaysCreateZeroOverdueBacklogAndResetCurrentStreak() = withTempDir("t2g3-01-") { dir ->
        val start = LocalDate(2026, 11, 16)
        val day6 = LocalDate(2026, 11, 25) // missed Nov 20..24 (5 days) after Nov 16..19 (4 days)

        useFileDb(dir) { db ->
            db.yiqi.habitsQueries.insertHabit("背单词", "", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, ymd(start), 0L, 0L, FIXED_NOW, "h-miss", FIXED_NOW)
            val hId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-miss").executeAsOne()
            for (d in 16..19) {
                db.yiqi.habit_logsQueries.insertLog(hId, "h-miss", ymd(LocalDate(2026, 11, d)), 1L, "", FIXED_NOW, "hl-$d", FIXED_NOW)
            }

            val habit = db.yiqi.habitsQueries.selectHabitById(hId).executeAsOne()
            val logs = db.yiqi.habit_logsQueries.selectLogsForHabit(hId).executeAsList()
            val status = HabitMath.statusOnDate(habit, logs, day6)
            assertEquals(HabitMath.TodayBucket.DUE_PENDING, status.bucket)
            assertEquals(0, status.todayCount)

            val stats = HabitMath.computeStats(habit, logs, day6)
            assertEquals(0, stats.currentDayStreak)
            assertEquals(4, stats.bestStreak)
            assertEquals(4, stats.totalCompletedDays)
        }
    }

    @Test
    fun T2_G3_02_inProgressTodayInheritsPreviousStreakUntilDayEnds() = withTempDir("t2g3-02-") { dir ->
        val start = LocalDate(2026, 11, 22)
        val today = LocalDate(2026, 11, 25) // Nov 22, 23, 24 checked in; Nov 25 pending

        useFileDb(dir) { db ->
            db.yiqi.habitsQueries.insertHabit("日更写作", "", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, ymd(start), 0L, 0L, FIXED_NOW, "h-prog", FIXED_NOW)
            val hId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-prog").executeAsOne()
            for (d in 22..24) {
                db.yiqi.habit_logsQueries.insertLog(hId, "h-prog", ymd(LocalDate(2026, 11, d)), 1L, "", FIXED_NOW, "hl-p-$d", FIXED_NOW)
            }
            val habit = db.yiqi.habitsQueries.selectHabitById(hId).executeAsOne()
            val logs = db.yiqi.habit_logsQueries.selectLogsForHabit(hId).executeAsList()
            assertEquals(HabitMath.TodayBucket.DUE_PENDING, HabitMath.statusOnDate(habit, logs, today).bucket)
            assertEquals(3, HabitMath.computeStats(habit, logs, today).currentDayStreak)
        }
    }

    @Test
    fun T2_G3_03_smartReminderSuppressedWhenCompletedQuotaMetOrArchived() = withTempDir("t2g3-03-") { dir ->
        val wed = LocalDate(2026, 11, 25)
        val thu = LocalDate(2026, 11, 26)
        val nowWedMorning = millisAt(2026, 11, 25, 8, 0, SHANGHAI)

        useFileDb(dir) { db ->
            // 1. Daily habit completed today -> reminder skips to tomorrow
            db.yiqi.habitsQueries.insertHabit("晨跑", "", 0L, 1L, 1L, 1L, 1L, 1L, "次", 9 * 60L, ymd(wed), 0L, 0L, FIXED_NOW, "h-s1", FIXED_NOW)
            val h1Id = db.yiqi.habitsQueries.selectHabitIdByUuid("h-s1").executeAsOne()
            db.yiqi.habit_logsQueries.insertLog(h1Id, "h-s1", ymd(wed), 1L, "", FIXED_NOW, "hl-s1", FIXED_NOW)
            val h1 = db.yiqi.habitsQueries.selectHabitById(h1Id).executeAsOne()
            val h1Logs = db.yiqi.habit_logsQueries.selectLogsForHabit(h1Id).executeAsList()
            assertFalse(HabitMath.shouldFireHabitReminder(h1, h1Logs.single(), wed))
            assertEquals(millisAt(2026, 11, 26, 9, 0, SHANGHAI), HabitMath.nextReminderTriggerMillis(h1, h1Logs, nowWedMorning, SHANGHAI))

            // 2. WEEKLY_QUOTA = 3 met Mon..Wed -> suppressed Thu..Sun, next trigger jumps to next Mon
            db.yiqi.habitsQueries.insertHabit("健身", "", 0L, 1L, 0L, 3L, 3L, 1L, "次", 18 * 60L, 20261123L, 0L, 0L, FIXED_NOW, "h-s2", FIXED_NOW)
            val h2Id = db.yiqi.habitsQueries.selectHabitIdByUuid("h-s2").executeAsOne()
            for (d in 23..25) {
                db.yiqi.habit_logsQueries.insertLog(h2Id, "h-s2", ymd(LocalDate(2026, 11, d)), 1L, "", FIXED_NOW, "hl-s2-$d", FIXED_NOW)
            }
            val h2 = db.yiqi.habitsQueries.selectHabitById(h2Id).executeAsOne()
            val h2Logs = db.yiqi.habit_logsQueries.selectLogsForHabit(h2Id).executeAsList()
            assertFalse(HabitMath.shouldFireHabitReminder(h2, null, thu, weekCompletedDays = 3))
            assertEquals(millisAt(2026, 11, 30, 18, 0, SHANGHAI), HabitMath.nextReminderTriggerMillis(h2, h2Logs, millisAt(2026, 11, 26, 8, 0, SHANGHAI), SHANGHAI))

            // 3. Archived habit -> never fires
            db.yiqi.habitsQueries.setHabitArchived(1L, FIXED_NOW + 100L, h1Id)
            val h1Archived = db.yiqi.habitsQueries.selectHabitById(h1Id).executeAsOne()
            assertFalse(HabitMath.shouldFireHabitReminder(h1Archived, null, thu))
            assertNull(HabitMath.nextReminderTriggerMillis(h1Archived, h1Logs, nowWedMorning, SHANGHAI))
        }
    }

    @Test
    fun T2_G3_04_zeroBitmaskAndOutOfRangeRemindTimeNeverLoopOrCrash() = withTempDir("t2g3-04-") { dir ->
        val today = LocalDate(2026, 11, 25)
        useFileDb(dir) { db ->
            db.yiqi.habitsQueries.insertHabit("零掩码", "", 0L, 1L, 0L, 2L, 0L, 1L, "次", 540L, ymd(today), 0L, 0L, FIXED_NOW, "h-zero", FIXED_NOW)
            val zHabit = db.yiqi.habitsQueries.selectHabitById(db.yiqi.habitsQueries.selectHabitIdByUuid("h-zero").executeAsOne()).executeAsOne()
            val stats = HabitMath.computeStats(zHabit, emptyList(), today)
            assertEquals(0, stats.currentDayStreak)
            assertEquals(0, stats.bestStreak)
            assertNull(HabitMath.nextReminderTriggerMillis(zHabit, emptyList(), FIXED_NOW, SHANGHAI))

            db.yiqi.habitsQueries.insertHabit("负提醒", "", 0L, 1L, 0L, 1L, 1L, 1L, "次", -1L, ymd(today), 0L, 0L, FIXED_NOW, "h-neg", FIXED_NOW)
            val negHabit = db.yiqi.habitsQueries.selectHabitById(db.yiqi.habitsQueries.selectHabitIdByUuid("h-neg").executeAsOne()).executeAsOne()
            assertFalse(HabitMath.shouldFireHabitReminder(negHabit, null, today))
            assertNull(HabitMath.nextReminderTriggerMillis(negHabit, emptyList(), FIXED_NOW, SHANGHAI))

            db.yiqi.habitsQueries.insertHabit("超界提醒", "", 0L, 1L, 0L, 1L, 1L, 1L, "次", 1440L, ymd(today), 0L, 0L, FIXED_NOW, "h-over", FIXED_NOW)
            val overHabit = db.yiqi.habitsQueries.selectHabitById(db.yiqi.habitsQueries.selectHabitIdByUuid("h-over").executeAsOne()).executeAsOne()
            assertFalse(HabitMath.shouldFireHabitReminder(overHabit, null, today))
            assertNull(HabitMath.nextReminderTriggerMillis(overHabit, emptyList(), FIXED_NOW, SHANGHAI))
        }
    }

    @Test
    fun T2_G3_05_futureStartDateAndArchivePreserveLogs() = withTempDir("t2g3-05-") { dir ->
        val today = LocalDate(2026, 11, 25)
        val tomorrow = LocalDate(2026, 11, 26)

        useFileDb(dir) { db ->
            db.yiqi.habitsQueries.insertHabit("明日启动", "", 0L, 1L, 0L, 1L, 1L, 4L, "次", 10 * 60L, ymd(tomorrow), 0L, 0L, FIXED_NOW, "h-fut", FIXED_NOW)
            val hId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-fut").executeAsOne()
            // Even if a pre-start log exists (e.g. synced/imported), heatmap and status clamp/gate properly
            db.yiqi.habit_logsQueries.insertLog(hId, "h-fut", ymd(today), 4L, "", FIXED_NOW, "hl-pre", FIXED_NOW)

            val habit = db.yiqi.habitsQueries.selectHabitById(hId).executeAsOne()
            val logs = db.yiqi.habit_logsQueries.selectLogsForHabit(hId).executeAsList()
            assertEquals(HabitMath.TodayBucket.NOT_STARTED, HabitMath.statusOnDate(habit, logs, today).bucket)
            assertFalse(HabitMath.shouldFireHabitReminder(habit, null, today))
            assertEquals(millisAt(2026, 11, 26, 10, 0, SHANGHAI), HabitMath.nextReminderTriggerMillis(habit, logs, FIXED_NOW, SHANGHAI))

            val heatmap = HabitMath.yearHeatmap(habit, logs, endDate = today, weeks = 2).flatten().associateBy { it.ymd }
            assertEquals(0, heatmap[20261125]?.level)
            assertEquals(0f, heatmap[20261125]?.ratio)
            assertFalse(heatmap[20261125]?.completed ?: true)

            // Archiving retains logs in DB
            db.yiqi.habitsQueries.setHabitArchived(1L, FIXED_NOW + 100L, hId)
            val archived = db.yiqi.habitsQueries.selectHabitById(hId).executeAsOne()
            assertEquals(HabitMath.TodayBucket.ARCHIVED, HabitMath.statusOnDate(archived, logs, tomorrow).bucket)
            assertEquals(1, db.yiqi.habit_logsQueries.selectLogsForHabit(hId).executeAsList().size)
        }
    }

    // =========================================================================
    // Group 4: Notes & Media Boundaries
    // =========================================================================

    @Test
    fun T2_G4_01_backupSafeNameStripsTraversalAndRejectsIllegalFilenames() {
        assertEquals("屏幕截图 2026-11-19 (2).png", Backup.safeName("media/屏幕截图 2026-11-19 (2).png"))
        assertEquals("会议纪要.m4a", Backup.safeName("..\\voice\\会议纪要.m4a"))
        assertEquals("evil.png", Backup.safeName("../../evil.png"))

        assertFailsWith<IllegalArgumentException> { Backup.safeName(null) }
        assertFailsWith<IllegalArgumentException> { Backup.safeName("   ") }
        assertFailsWith<IllegalArgumentException> { Backup.safeName(".") }
        assertFailsWith<IllegalArgumentException> { Backup.safeName("..") }
        assertFailsWith<IllegalArgumentException> { Backup.safeName("bad:name.png") }
        assertFailsWith<IllegalArgumentException> { Backup.safeName("bad*name?.png") }
        assertFailsWith<IllegalArgumentException> { Backup.safeName("ctrl\u0007.png") }
        assertFailsWith<IllegalArgumentException> { Backup.safeName("a".repeat(241) + ".png") }
    }

    @Test
    fun T2_G4_02_sharedMediaDeleteProtectionPreservesSharedFile() = withTempDir("t2g4-02-") { dir ->
        val mediaDir = File(dir, "media").apply { mkdirs() }
        val sharedFile = File(mediaDir, "shared.png").apply { writeBytes(createPngBytes("shared")) }
        val orphanFile = File(mediaDir, "orphan.png").apply { writeBytes(createPngBytes("orphan")) }

        useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("记事", 1L, 0L, 2L, "l-n", FIXED_NOW)
            val lId = db.yiqi.listsQueries.selectListIdByUuid("l-n").executeAsOne()

            db.yiqi.notesQueries.insertNote(lId, "N1", "body", null, FIXED_NOW, FIXED_NOW, "n-1", FIXED_NOW)
            val n1 = db.yiqi.notesQueries.selectNoteIdByUuid("n-1").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(n1, "shared.png", "image/png", 10L, 0L, 0L, "", "a1", FIXED_NOW)
            db.yiqi.attachmentsQueries.insertNoteAttachment(n1, "orphan.png", "image/png", 10L, 0L, 1L, "", "a2", FIXED_NOW)

            db.yiqi.notesQueries.insertNote(lId, "N2", "body", null, FIXED_NOW, FIXED_NOW, "n-2", FIXED_NOW)
            val n2 = db.yiqi.notesQueries.selectNoteIdByUuid("n-2").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(n2, "shared.png", "image/png", 10L, 0L, 0L, "", "a3", FIXED_NOW)

            // Permanently delete N1 -> orphan.png deleted, shared.png kept
            db.yiqi.attachmentsQueries.deleteForNote(n1)
            db.yiqi.notesQueries.deleteNoteHard(n1)
            val removed1 = NoteUtils.deleteUnusedMediaFiles(db, mediaDir, listOf("shared.png", "orphan.png"))
            assertEquals(1, removed1)
            assertFalse(orphanFile.exists())
            assertTrue(sharedFile.exists())

            // Permanently delete N2 -> shared.png now deleted
            db.yiqi.attachmentsQueries.deleteForNote(n2)
            db.yiqi.notesQueries.deleteNoteHard(n2)
            val removed2 = NoteUtils.deleteUnusedMediaFiles(db, mediaDir, listOf("shared.png"))
            assertEquals(1, removed2)
            assertFalse(sharedFile.exists())
        }
    }

    @Test
    fun T2_G4_03_missingOrCorruptMediaDoesNotBreakBackupExportOrSha256() = withTempDir("t2g4-03-") { dir ->
        val emptySha = NoteUtils.sha256(ByteArray(0))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", emptySha)

        val zipBytes = useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("记事", 1L, 0L, 2L, "l-miss", FIXED_NOW)
            val lId = db.yiqi.listsQueries.selectListIdByUuid("l-miss").executeAsOne()
            db.yiqi.notesQueries.insertNote(lId, "缺失媒体", "正文", null, FIXED_NOW, FIXED_NOW, "n-miss", FIXED_NOW)
            val nId = db.yiqi.notesQueries.selectNoteIdByUuid("n-miss").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(nId, "missing.wav", "audio/wav", 0L, 0L, 0L, emptySha, "a-miss", FIXED_NOW)

            val out = ByteArrayOutputStream()
            // mediaLoader returns null for missing disk file -> export skips media entry cleanly without exception
            Backup.exportTo(out, db) { null }
            out.toByteArray()
        }

        val restoreDir = File(dir, "restore").apply { mkdirs() }
        useFileDb(restoreDir) { db2 ->
            val res = Backup.importFrom(zipBytes, db2, File(restoreDir, "media"))
            assertEquals(1, res.notes)
            val att = db2.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().single()
            assertEquals("missing.wav", att.path)
            assertEquals(emptySha, att.sha256)
        }
    }

    @Test
    fun T2_G4_04_untitledMarkdownNoteExportDefaultsToYiqiNoteFilename() {
        assertEquals("记事.md", NoteUtils.sanitizeExportFileName(""))
        assertEquals("记事.md", NoteUtils.sanitizeExportFileName("   \t "))
        assertEquals("_____.md", NoteUtils.sanitizeExportFileName("/*?<>"))

        val bodyOnly = NoteUtils.buildMarkdownExportContent("   ", "无标题但有正文")
        assertEquals("无标题但有正文", bodyOnly)
        assertFalse(bodyOnly.startsWith("#"))
    }

    @Test
    fun T2_G4_05_markdownChecklistAndAttachmentReferenceCleanup() {
        val md = """
            前文说明
            
            ![图片](media/pic%20(1).png)
            
            行内 ![另一张](media/pic%20(1).png) 保留文字
            
            ```markdown
            - [ ] 代码块内假任务不应计入进度
            ```
            - [x] 真实已完成
            - [ ] 真实待办
        """.trimIndent()

        assertEquals(1 to 2, Markdown.checklistStats(md))
        val cleaned = Markdown.removeAttachmentReferences(md, "pic (1).png")
        assertFalse(cleaned.contains("media/pic%20(1).png"))
        assertTrue(cleaned.contains("前文说明"))
        assertTrue(cleaned.contains("行内  保留文字"))
    }

    // =========================================================================
    // Group 5: 4-Domain Search & Trash Boundaries
    // =========================================================================

    @Test
    fun T2_G5_01_softDeletedItemsExcludedFromGlobalSearch() = withTempDir("t2g5-01-") { dir ->
        useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("工作", 1L, 0L, 2L, "l-s", FIXED_NOW)
            val lId = db.yiqi.listsQueries.selectListIdByUuid("l-s").executeAsOne()

            val iId = IdeaActions.createIdea(db, "秘密关键字想法", nowMillis = FIXED_NOW)!!
            db.yiqi.tasksQueries.insertOneOff("秘密关键字待办", "", 0L, 0L, FIXED_NOW, FIXED_NOW, null, null, "t-s", FIXED_NOW)
            val tId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-s").executeAsOne()
            db.yiqi.habitsQueries.insertHabit("秘密关键字习惯", "", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, 20261125L, 0L, 0L, FIXED_NOW, "h-s", FIXED_NOW)
            val hId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-s").executeAsOne()
            db.yiqi.notesQueries.insertNote(lId, "秘密关键字记事", "内容", null, FIXED_NOW, FIXED_NOW, "n-s", FIXED_NOW)
            val nId = db.yiqi.notesQueries.selectNoteIdByUuid("n-s").executeAsOne()

            assertFalse(NoteUtils.searchAcrossDomains(db, "秘密关键字").isEmpty)

            IdeaActions.softDeleteIdea(db, iId, FIXED_NOW + 10)
            db.yiqi.tasksQueries.softDeleteTask(FIXED_NOW + 10, FIXED_NOW + 10, tId)
            db.yiqi.habitsQueries.softDeleteHabit(FIXED_NOW + 10, FIXED_NOW + 10, hId)
            db.yiqi.notesQueries.softDeleteNote(FIXED_NOW + 10, FIXED_NOW + 10, nId)

            val res = NoteUtils.searchAcrossDomains(db, "秘密关键字")
            assertTrue(res.isEmpty)
        }
    }

    @Test
    fun T2_G5_02_emptyWhitespaceAndLikeWildcardCharactersInSearch() = withTempDir("t2g5-02-") { dir ->
        useFileDb(dir) { db ->
            IdeaActions.createIdea(db, "包含字面 100%_test\\ 标记", nowMillis = FIXED_NOW)
            IdeaActions.createIdea(db, "干扰项 100xxtesta 不应命中", nowMillis = FIXED_NOW + 1)

            assertTrue(NoteUtils.searchAcrossDomains(db, "").isEmpty)
            assertTrue(NoteUtils.searchAcrossDomains(db, "   \n\t ").isEmpty)

            val literal = NoteUtils.searchAcrossDomains(db, "100%_test\\")
            assertEquals(1, literal.ideas.size)
            assertEquals("包含字面 100%_test\\ 标记", literal.ideas.single().content)
        }
    }

    @Test
    fun T2_G5_03_searchCapsEachDomainAtLimitPerGroup25() = withTempDir("t2g5-03-") { dir ->
        useFileDb(dir) { db ->
            for (i in 1..30) {
                db.yiqi.habitsQueries.insertHabit("打卡目标-$i", "", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, 20261125L, 0L, i.toLong(), FIXED_NOW + i, "h-cap-$i", FIXED_NOW + i)
            }
            IdeaActions.createIdea(db, "打卡目标灵感-1", nowMillis = FIXED_NOW)
            IdeaActions.createIdea(db, "打卡目标灵感-2", nowMillis = FIXED_NOW + 1)

            val res = NoteUtils.searchAcrossDomains(db, "打卡目标")
            assertEquals(25, res.habits.size)
            assertEquals(2, res.ideas.size)
        }
    }

    @Test
    fun T2_G5_04_trashAutoPurgeProtectsSharedMediaAndNegativeRetentionThrows() = withTempDir("t2g5-04-") { dir ->
        val expiredAt = FIXED_NOW - 30 * DAY_MS
        useFileDb(dir) { db ->
            assertFailsWith<IllegalArgumentException> {
                TrashAutoPurge.purgeExpired(db, FIXED_NOW, retentionMs = -1L)
            }

            db.yiqi.notesQueries.insertNote(null, "活跃记事", "", null, expiredAt, FIXED_NOW, "n-keep", FIXED_NOW)
            val keepId = db.yiqi.notesQueries.selectNoteIdByUuid("n-keep").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(keepId, "shared.jpg", "image/jpeg", 10L, 0L, 0L, "", "att-keep", FIXED_NOW)

            db.yiqi.notesQueries.insertNote(null, "过期记事", "", null, expiredAt, expiredAt, "n-drop", expiredAt)
            val dropId = db.yiqi.notesQueries.selectNoteIdByUuid("n-drop").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(dropId, "shared.jpg", "image/jpeg", 10L, 0L, 0L, "", "att-drop-s", expiredAt)
            db.yiqi.attachmentsQueries.insertNoteAttachment(dropId, "orphan.jpg", "image/jpeg", 10L, 0L, 1L, "", "att-drop-o", expiredAt)
            db.yiqi.notesQueries.softDeleteNote(expiredAt, expiredAt, dropId)

            val deletedPaths = mutableListOf<String>()
            val res = TrashAutoPurge.purgeExpired(db, FIXED_NOW) { deletedPaths.add(it) }
            assertEquals(1, res.purgedNotes)
            assertEquals(listOf("orphan.jpg"), deletedPaths)
        }
    }

    @Test
    fun T2_G5_05_trashAutoPurgeCleansStandaloneExpiredAttachmentAndIgnoresRecent() = withTempDir("t2g5-05-") { dir ->
        val expiredAt = FIXED_NOW - 30 * DAY_MS
        val recentAt = FIXED_NOW - 29 * DAY_MS

        useFileDb(dir) { db ->
            val activeIdea = IdeaActions.createIdea(db, "活跃想法", nowMillis = expiredAt)!!
            db.yiqi.attachmentsQueries.insertIdeaAttachment(activeIdea, "standalone-old.png", "image/png", 10L, 0L, 0L, "", "att-old", expiredAt)
            val oldAttId = db.yiqi.attachmentsQueries.selectAttachmentIdByUuid("att-old").executeAsOne()
            db.yiqi.attachmentsQueries.softDeleteAttachment(expiredAt, expiredAt, oldAttId)

            db.yiqi.attachmentsQueries.insertIdeaAttachment(activeIdea, "standalone-new.png", "image/png", 10L, 0L, 1L, "", "att-new", recentAt)
            val newAttId = db.yiqi.attachmentsQueries.selectAttachmentIdByUuid("att-new").executeAsOne()
            db.yiqi.attachmentsQueries.softDeleteAttachment(recentAt, recentAt, newAttId)

            val deletedPaths = mutableListOf<String>()
            val res = TrashAutoPurge.purgeExpired(db, FIXED_NOW) { deletedPaths.add(it) }
            assertEquals(0, res.totalPurged)
            assertEquals(1, res.purgedAttachments)
            assertEquals(listOf("standalone-old.png"), deletedPaths)
            assertEquals(listOf("standalone-new.png"), db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().map { it.path })
        }
    }

    // =========================================================================
    // Group 6: Migration & Backup Boundaries
    // =========================================================================

    @Test
    fun T2_G6_01_migrationAndBackfillStrictlyIdempotentAcrossReopens() = withTempDir("t2g6-01-") { dir ->
        val dbFile = File(dir, "idemp.db")
        val raw = openRawFileDriver(dbFile)
        try {
            seedLegacyV02Schema(raw, targetSchemaVersion = 4L, reportedUserVersion = 0L)
            raw.execute(null, "INSERT INTO tasks (title, done, created) VALUES ('无日期', 0, 100)", 0, null)
            raw.execute(null, "INSERT INTO series (title, note, priority, private, start, frequency, interval, zone, notify) VALUES ('日习惯', '', 0, 0, $FIXED_NOW, 1, 1, 'Asia/Shanghai', 0)", 0, null)
        } finally {
            raw.close()
        }

        useFileDb(dir, "idemp.db") { db ->
            assertEquals(1, IdeaActions.countIdeas(db))
            assertEquals(1L, db.yiqi.habitsQueries.countAliveHabits().executeAsOne())
            assertEquals(0, DataMigrator.migrate(db, FIXED_NOW + 1000L).totalChanges)
            assertEquals(0, SchemaMigrations.backfillUuids(db, FIXED_NOW + 1000L))
        }

        useFileDb(dir, "idemp.db", nowMillis = FIXED_NOW + 5000L) { db ->
            assertEquals(1, IdeaActions.countIdeas(db))
            assertEquals(1L, db.yiqi.habitsQueries.countAliveHabits().executeAsOne())
            assertEquals(0, DataMigrator.migrate(db, FIXED_NOW + 6000L).totalChanges)
        }
    }

    @Test
    fun T2_G6_02_inactiveLegacyItemsExcludedFromMigration() = withTempDir("t2g6-02-") { dir ->
        val dbFile = File(dir, "inactive.db")
        val raw = openRawFileDriver(dbFile)
        try {
            seedLegacyV02Schema(raw, targetSchemaVersion = 4L, reportedUserVersion = 4L)
            // Undated done=1 task
            raw.execute(null, "INSERT INTO tasks (title, done, created, completed, uuid, updated_at) VALUES ('已完成无日期', 1, 100, 200, 't-done', 200)", 0, null)
            // Undated deleted>0 task
            raw.execute(null, "INSERT INTO tasks (title, done, created, deleted, uuid, updated_at) VALUES ('已删无日期', 0, 100, 300, 't-del', 300)", 0, null)
            // Unfiled deleted>0 note
            raw.execute(null, "INSERT INTO notes (list_id, title, body, created, updated, deleted, uuid, updated_at) VALUES (NULL, '已删闪念', '', 100, 100, 400, 'n-del', 400)", 0, null)
            // Deleted series
            raw.execute(null, "INSERT INTO series (title, note, priority, private, start, frequency, interval, zone, notify, deleted, uuid, updated_at) VALUES ('已删系列', '', 0, 0, $FIXED_NOW, 1, 1, 'UTC', 0, 500, 's-del', 500)", 0, null)
        } finally {
            raw.close()
        }

        useFileDb(dir, "inactive.db") { db ->
            assertEquals(0, IdeaActions.countIdeas(db))
            assertEquals(0L, db.yiqi.habitsQueries.countAliveHabits().executeAsOne())
            assertEquals(setOf("t-done", "t-del"), db.yiqi.tasksQueries.selectAllTasks().executeAsList().map { it.uuid }.toSet())
            assertEquals(setOf("n-del"), db.yiqi.notesQueries.selectAllNotes().executeAsList().map { it.uuid }.toSet())
        }
    }

    @Test
    fun T2_G6_03_downgradeRejectionOnHigherUserVersionAndBackupSchema() = withTempDir("t2g6-03-") { dir ->
        val dbFile = File(dir, "future.db")
        val raw = openRawFileDriver(dbFile)
        try {
            seedLegacyV02Schema(raw, targetSchemaVersion = 4L, reportedUserVersion = 99L)
        } finally {
            raw.close()
        }

        val futureDriver = openRawFileDriver(dbFile)
        try {
            assertFailsWith<IllegalStateException> {
                SchemaMigrations.openAndMigrate(futureDriver, FIXED_NOW)
            }
        } finally {
            futureDriver.close()
        }

        // Backup schema > 14 rejected without mutating existing DB
        useFileDb(dir, "normal.db") { db ->
            IdeaActions.createIdea(db, "保持不变", nowMillis = FIXED_NOW)
            val futureBackup = """{"app":"yiqi","format":1,"schema":99,"tables":{"tasks":[]}}""".toByteArray()
            assertFailsWith<IllegalArgumentException> {
                Backup.importFrom(futureBackup, db, File(dir, "media"))
            }
            assertEquals(1, IdeaActions.countIdeas(db))
        }
    }

    @Test
    fun T2_G6_04_corruptNonYiqiMissingTablesAndPathTraversalBackupRejected() = withTempDir("t2g6-04-") { dir ->
        val mediaDir = File(dir, "media").apply { mkdirs() }
        val existingMedia = File(mediaDir, "keep.txt").apply { writeText("intact") }

        useFileDb(dir) { db ->
            IdeaActions.createIdea(db, "受保护数据", nowMillis = FIXED_NOW)

            // 1. Wrong app
            assertFailsWith<IllegalArgumentException> {
                Backup.importFrom("""{"app":"other","format":1,"schema":14,"tables":{"tasks":[]}}""".toByteArray(), db, mediaDir)
            }
            // 2. Missing data.json in ZIP
            assertFailsWith<IllegalArgumentException> {
                Backup.importFrom(buildZipWithRawEntries(mapOf("media/a.png" to byteArrayOf(1, 2))), db, mediaDir)
            }
            // 3. Missing tables.tasks
            assertFailsWith<IllegalArgumentException> {
                Backup.importFrom(buildZipBackup("""{"app":"yiqi","format":1,"schema":14,"tables":{"lists":[]}}"""), db, mediaDir)
            }
            // 4. ZIP entry with illegal filename `media/..`
            assertFailsWith<IllegalArgumentException> {
                Backup.importFrom(
                    buildZipWithRawEntries(
                        mapOf(
                            "data.json" to """{"app":"yiqi","format":1,"schema":14,"tables":{"tasks":[]}}""".toByteArray(),
                            "media/.." to byteArrayOf(1),
                        )
                    ),
                    db,
                    mediaDir,
                )
            }

            assertEquals(1, IdeaActions.countIdeas(db))
            assertTrue(existingMedia.exists())
            assertEquals("intact", existingMedia.readText())
        }
    }

    @Test
    fun T2_G6_05_emptyOrAllDeletedDbSkipsAutoBackup() = withTempDir("t2g6-05-") { dir ->
        val backupDir = File(dir, "auto").apply { mkdirs() }
        useFileDb(dir) { db ->
            // Completely empty DB
            assertNull(AutoBackup.runIfDue(backupDir, db, FIXED_NOW, lastBackupMillis = 0L))
            assertTrue(AutoBackup.list(backupDir).isEmpty())

            // Only soft-deleted items across all 4 domains
            val iId = IdeaActions.createIdea(db, "删想法", nowMillis = FIXED_NOW)!!
            IdeaActions.softDeleteIdea(db, iId, FIXED_NOW + 10L)
            db.yiqi.tasksQueries.insertOneOff("删待办", "", 0L, 0L, FIXED_NOW, FIXED_NOW, null, null, "t-d", FIXED_NOW)
            db.yiqi.tasksQueries.softDeleteTask(FIXED_NOW + 10L, FIXED_NOW + 10L, db.yiqi.tasksQueries.selectTaskIdByUuid("t-d").executeAsOne())

            assertNull(AutoBackup.runIfDue(backupDir, db, FIXED_NOW + DAY_MS, lastBackupMillis = 0L))
            assertTrue(AutoBackup.list(backupDir).isEmpty())

            // Alive item exists, but interval not yet elapsed -> skipped
            IdeaActions.createIdea(db, "活跃想法", nowMillis = FIXED_NOW + DAY_MS)
            assertNull(
                AutoBackup.runIfDue(
                    backupDir = backupDir,
                    db = db,
                    nowMillis = FIXED_NOW + DAY_MS + HOUR_MS,
                    lastBackupMillis = FIXED_NOW + DAY_MS,
                )
            )
            assertTrue(AutoBackup.list(backupDir).isEmpty())
        }
    }
}
