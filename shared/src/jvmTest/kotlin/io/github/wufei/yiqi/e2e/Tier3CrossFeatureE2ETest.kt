@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.e2e

import io.github.wufei.yiqi.backup.AutoBackup
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.ReminderScanner
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.core.TrashAutoPurge
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.e2e.E2ETestSupport.DAY_MS
import io.github.wufei.yiqi.e2e.E2ETestSupport.FIXED_NOW
import io.github.wufei.yiqi.e2e.E2ETestSupport.HOUR_MS
import io.github.wufei.yiqi.e2e.E2ETestSupport.SHANGHAI
import io.github.wufei.yiqi.e2e.E2ETestSupport.UTC
import io.github.wufei.yiqi.e2e.E2ETestSupport.createPngBytes
import io.github.wufei.yiqi.e2e.E2ETestSupport.createWavBytes
import io.github.wufei.yiqi.e2e.E2ETestSupport.millisAt
import io.github.wufei.yiqi.e2e.E2ETestSupport.openRawFileDriver
import io.github.wufei.yiqi.e2e.E2ETestSupport.parseWavHeader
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class Tier3CrossFeatureE2ETest {

    @Test
    fun T3_01_ideaWithWavGuardedOnTaskArchiveToNotePlainTextSearchAndSoftDeleteRestore() = withTempDir("t3-01-") { dir ->
        val wav = createWavBytes(400)
        val wavSha = NoteUtils.sha256(wav)
        val mediaDir = File(dir, "media").apply { mkdirs() }
        File(mediaDir, "voice-note.wav").writeBytes(wav)

        val noteId = useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("产品设计", 1L, 0L, 2L, "l-pd", FIXED_NOW)
            val listId = db.yiqi.listsQueries.selectListIdByUuid("l-pd").executeAsOne()

            val ideaId = IdeaActions.createIdea(
                db = db,
                content = "架构笔记\n实现 **意栖** 跨端录音播放",
                attachments = listOf(IdeaActions.IdeaAttachmentInput("voice-note.wav", "audio/wav", wav.size.toLong(), 400L, wavSha)),
                nowMillis = FIXED_NOW,
            )!!

            // Attachment guard blocks converting to task without explicit drop
            assertFalse(IdeaActions.canConvertIdeaToTask(db, ideaId))
            assertNull(IdeaActions.convertIdeaToTask(db, ideaId, FIXED_NOW + HOUR_MS, allowDropAttachments = false, nowMillis = FIXED_NOW + 10))

            // Archive into Note preserves attachment & Markdown
            val nId = IdeaActions.archiveIdeaToNote(db, ideaId, listId, FIXED_NOW + 20)!!
            assertEquals(0, IdeaActions.countIdeas(db))

            // 4-domain search matches plain text (not Markdown syntax)
            val hit = NoteUtils.searchAcrossDomains(db, "实现 意栖 跨端")
            assertEquals(1, hit.notes.size)
            assertEquals(nId, hit.notes.single()._id)

            // Soft-delete Note -> disappears from search
            db.yiqi.notesQueries.softDeleteNote(FIXED_NOW + 30, FIXED_NOW + 30, nId)
            assertTrue(NoteUtils.searchAcrossDomains(db, "意栖").isEmpty)

            // Restore Note -> returns to search with attachment intact
            db.yiqi.notesQueries.restoreNote(FIXED_NOW + 40, nId)
            nId
        }

        useFileDb(dir) { db ->
            val hitAfter = NoteUtils.searchAcrossDomains(db, "意栖")
            assertEquals(1, hitAfter.notes.size)
            val att = db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList().single()
            assertEquals(wavSha, att.sha256)
            assertEquals(16000, parseWavHeader(File(mediaDir, att.path).readBytes()).sampleRate)
        }
    }

    @Test
    fun T3_02_taskWithRemindersAndSubtasksReturnToIdeaAndConvertToHabit() = withTempDir("t3-02-") { dir ->
        val due = FIXED_NOW + 2 * HOUR_MS
        val today = LocalDate(2026, 11, 25)

        val (taskId, habitId) = useFileDb(dir) { db ->
            db.yiqi.tasksQueries.insertOneOff("晚间拉伸复盘", "保持呼吸节奏", 2L, 0L, FIXED_NOW, due, null, null, "t-conv", FIXED_NOW)
            val tId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-conv").executeAsOne()
            Reminds.replace(db, tId, listOf(5, 30))
            db.yiqi.subsQueries.insertSub(tId, "肩颈放松", 1L, 0L)
            db.yiqi.subsQueries.insertSub(tId, "记录体感", 0L, 1L)

            val task = db.yiqi.tasksQueries.selectTaskById(tId).executeAsOne()
            val activeRems = db.yiqi.remindersQueries.selectForTask(tId).executeAsList()
            assertEquals(2, activeRems.size)
            assertTrue(activeRems.all { ReminderScanner.triggerOf(task, it) != null })

            // Return Task -> Idea
            val ideaId = IdeaActions.returnTaskToIdea(db, tId, FIXED_NOW + 1000L)!!
            val deletedTask = db.yiqi.tasksQueries.selectTaskById(tId).executeAsOne()
            val allTaskRems = db.yiqi.remindersQueries.selectAllReminders().executeAsList().filter { it.task == tId }
            assertTrue(allTaskRems.all { ReminderScanner.triggerOf(deletedTask, it) == null })

            // Convert Idea -> WEEKLY_QUOTA Habit
            val hId = IdeaActions.convertIdeaToHabit(
                db = db,
                ideaId = ideaId,
                periodTag = HabitMath.PeriodTag.EVENING.toLong(),
                freqType = HabitMath.FreqType.WEEKLY_QUOTA.toLong(),
                freqValue = 3L,
                targetCount = 1L,
                unit = "次",
                remindTime = 20 * 60L,
                startDate = ymd(today),
                nowMillis = FIXED_NOW + 2000L,
            )!!
            tId to hId
        }

        useFileDb(dir) { db ->
            assertEquals(0, IdeaActions.countIdeas(db))
            assertEquals(0L, db.yiqi.tasksQueries.countAliveTasks().executeAsOne())
            val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertTrue(task.deleted > 0L)

            val habit = db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOne()
            assertEquals("晚间拉伸复盘", habit.title)
            assertTrue(habit.description.contains("- [x] 肩颈放松"))
            assertTrue(habit.description.contains("- [ ] 记录体感"))
            assertEquals(HabitMath.TodayBucket.DUE_PENDING, HabitMath.statusOnDate(habit, emptyList(), today).bucket)
        }
    }

    @Test
    fun T3_03_habitCheckInSuppressesSmartReminderAndSurvivesBackupRoundtrip() = withTempDir("t3-03-") { dir ->
        val srcDir = File(dir, "src").apply { mkdirs() }
        val dstDir = File(dir, "dst").apply { mkdirs() }
        val today = LocalDate(2026, 11, 25)
        val remindMinutes = 20 * 60L

        val zipBytes = useFileDb(srcDir) { db ->
            db.yiqi.habitsQueries.insertHabit("冥想", "", 0L, 1L, 3L, 1L, 1L, 1L, "次", remindMinutes, ymd(today), 0L, 0L, FIXED_NOW, "h-med", FIXED_NOW)
            val hId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-med").executeAsOne()
            val habit = db.yiqi.habitsQueries.selectHabitById(hId).executeAsOne()

            assertTrue(HabitMath.shouldFireHabitReminder(habit, null, today))
            assertEquals(millisAt(2026, 11, 25, 20, 0, SHANGHAI), HabitMath.nextReminderTriggerMillis(habit, emptyList(), FIXED_NOW, SHANGHAI))

            db.yiqi.habit_logsQueries.insertLog(hId, "h-med", ymd(today), 1L, "完成", FIXED_NOW + 5000L, "hl-med", FIXED_NOW + 5000L)
            val logs = db.yiqi.habit_logsQueries.selectLogsForHabit(hId).executeAsList()
            assertFalse(HabitMath.shouldFireHabitReminder(habit, logs.single(), today))
            assertEquals(millisAt(2026, 11, 26, 20, 0, SHANGHAI), HabitMath.nextReminderTriggerMillis(habit, logs, FIXED_NOW, SHANGHAI))

            val out = ByteArrayOutputStream()
            Backup.exportTo(out, db)
            out.toByteArray()
        }

        useFileDb(dstDir) { db2 ->
            val res = Backup.importFrom(zipBytes, db2, File(dstDir, "media"))
            assertEquals(1, res.habits)
            val h2 = db2.yiqi.habitsQueries.selectAliveHabits().executeAsList().single()
            val logs2 = db2.yiqi.habit_logsQueries.selectLogsForHabit(h2._id).executeAsList()
            assertFalse(HabitMath.shouldFireHabitReminder(h2, logs2.single(), today))
            assertEquals(millisAt(2026, 11, 26, 20, 0, SHANGHAI), HabitMath.nextReminderTriggerMillis(h2, logs2, FIXED_NOW, SHANGHAI))
        }
    }

    @Test
    fun T3_04_v02DesktopUpgradePlusDataMigrationPlusBackupV14And4DomainSearch() = withTempDir("t3-04-") { dir ->
        val legacyDir = File(dir, "legacy").apply { mkdirs() }
        val freshDir = File(dir, "fresh").apply { mkdirs() }
        val dbFile = File(legacyDir, "yiqi.db")

        val raw = openRawFileDriver(dbFile)
        try {
            seedLegacyV02Schema(raw, targetSchemaVersion = 4L, reportedUserVersion = 0L)
            raw.execute(null, "INSERT INTO lists (name, color, default_kind) VALUES ('项目', 1, 2)", 0, null)
            raw.execute(null, "INSERT INTO tasks (title, done, created) VALUES ('意栖想法迁移项', 0, 100)", 0, null)
            raw.execute(null, "INSERT INTO series (title, note, priority, private, start, frequency, interval, zone, notify) VALUES ('意栖习惯迁移项', '', 0, 0, $FIXED_NOW, 1, 1, 'UTC', 0)", 0, null)
            raw.execute(null, "INSERT INTO notes (list_id, title, body, created, updated) VALUES (1, '意栖记事迁移项', '**核心** 内容', 200, 200)", 0, null)
            raw.execute(null, "UPDATE notes SET body_format = 'markdown' WHERE _id = 1", 0, null)
        } finally {
            raw.close()
        }

        val zipBytes = useFileDb(legacyDir) { db ->
            assertEquals(6L, SchemaMigrations.readUserVersion(db.driver))
            val out = ByteArrayOutputStream()
            Backup.exportTo(out, db)
            out.toByteArray()
        }

        useFileDb(freshDir) { db2 ->
            Backup.importFrom(zipBytes, db2, File(freshDir, "media"))
            val search = NoteUtils.searchAcrossDomains(db2, "意栖")
            assertEquals(1, search.ideas.size)
            assertEquals(1, search.habits.size)
            assertEquals(1, search.notes.size)
            assertEquals(0, search.tasks.size)
        }
    }

    @Test
    fun T3_05_sharedMediaAcrossTwoNotesAndTrash30DayPurgeProtection() = withTempDir("t3-05-") { dir ->
        val mediaDir = File(dir, "media").apply { mkdirs() }
        val sharedPng = createPngBytes("shared-t3")
        File(mediaDir, "shared-t3.png").writeBytes(sharedPng)
        File(mediaDir, "unique-t3.png").writeBytes(createPngBytes("unique-t3"))

        val t0 = FIXED_NOW
        useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("图库", 1L, 0L, 2L, "l-img", t0)
            val lId = db.yiqi.listsQueries.selectListIdByUuid("l-img").executeAsOne()

            db.yiqi.notesQueries.insertNote(lId, "记事A", "", null, t0, t0, "n-a", t0)
            val nA = db.yiqi.notesQueries.selectNoteIdByUuid("n-a").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(nA, "shared-t3.png", "image/png", 10L, 0L, 0L, "", "att-a1", t0)
            db.yiqi.attachmentsQueries.insertNoteAttachment(nA, "unique-t3.png", "image/png", 10L, 0L, 1L, "", "att-a2", t0)

            db.yiqi.notesQueries.insertNote(lId, "记事B", "", null, t0, t0, "n-b", t0)
            val nB = db.yiqi.notesQueries.selectNoteIdByUuid("n-b").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(nB, "shared-t3.png", "image/png", 10L, 0L, 0L, "", "att-b1", t0)

            // Soft-delete A at t0, purge at t0 + 30d -> unique-t3.png removed, shared-t3.png kept
            db.yiqi.notesQueries.softDeleteNote(t0, t0, nA)
            val res1 = TrashAutoPurge.purgeExpired(db, t0 + 30 * DAY_MS) { rel -> File(mediaDir, rel).delete() }
            assertEquals(1, res1.purgedNotes)
            assertFalse(File(mediaDir, "unique-t3.png").exists())
            assertTrue(File(mediaDir, "shared-t3.png").exists())

            // Soft-delete B at t0 + 30d, purge at t0 + 60d -> shared-t3.png now removed
            db.yiqi.notesQueries.softDeleteNote(t0 + 30 * DAY_MS, t0 + 30 * DAY_MS, nB)
            val res2 = TrashAutoPurge.purgeExpired(db, t0 + 60 * DAY_MS) { rel -> File(mediaDir, rel).delete() }
            assertEquals(1, res2.purgedNotes)
            assertFalse(File(mediaDir, "shared-t3.png").exists())
        }
    }

    @Test
    fun T3_06_autoBackupRetentionIgnoresManualAndManagesPreSyncBackups() = withTempDir("t3-06-") { dir ->
        val backupDir = File(dir, "backups").apply { mkdirs() }
        val manual = File(backupDir, "yiqi-backup-20261125-090000.zip").apply { writeText("manual-data") }
        val preSyncOld = File(backupDir, "pre-sync-20261125-090100.zip").apply { writeText("presync-old") }

        useFileDb(dir) { db ->
            IdeaActions.createIdea(db, "保留手工并纳管同步前安全副本", nowMillis = FIXED_NOW)
            for (i in 0 until 8) {
                AutoBackup.runNow(backupDir, db, FIXED_NOW + i * DAY_MS, maxKeep = 7)
            }
            assertEquals(7, AutoBackup.list(backupDir).size)
            assertTrue(manual.exists())
            assertEquals("manual-data", manual.readText())
            assertFalse(preSyncOld.exists(), "Older pre-sync safety backup should be rolled by AutoBackup retention")

            val preSyncFresh = AutoBackup.writeSafetyCopy(backupDir, db, FIXED_NOW + 9 * DAY_MS, "pre-sync", maxKeep = 7)
            val listed = AutoBackup.list(backupDir)
            assertEquals(7, listed.size)
            assertEquals(preSyncFresh.name, listed.first().name)
            assertTrue(AutoBackup.displayName(preSyncFresh).startsWith("同步前安全副本"))
            assertTrue(manual.exists())
        }
    }

    @Test
    fun T3_07_listDeletionFallsBackToUnfiledListUuidWhilePreservingMediaAndSearch() = withTempDir("t3-07-") { dir ->
        val wav = createWavBytes(200)
        val wavSha = NoteUtils.sha256(wav)

        useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("未分类", 0xFF8E8E93L, 0L, 2L, SchemaMigrations.UNFILED_LIST_UUID, FIXED_NOW)
            val unfiledId = db.yiqi.listsQueries.selectListIdByUuid(SchemaMigrations.UNFILED_LIST_UUID).executeAsOne()

            db.yiqi.listsQueries.insertList("临时清单", 1L, 0L, 2L, "l-tmp", FIXED_NOW)
            val tmpId = db.yiqi.listsQueries.selectListIdByUuid("l-tmp").executeAsOne()

            db.yiqi.notesQueries.insertNote(tmpId, "迁移录音记事", "包含关键词搜索", null, FIXED_NOW, FIXED_NOW, "n-mov", FIXED_NOW)
            val noteId = db.yiqi.notesQueries.selectNoteIdByUuid("n-mov").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(noteId, "clip.wav", "audio/wav", wav.size.toLong(), 200L, 0L, wavSha, "att-mov", FIXED_NOW)

            // Delete list -> move notes to UNFILED_LIST_UUID
            db.yiqi.transaction {
                db.yiqi.notesQueries.moveNotesList(unfiledId, FIXED_NOW + 100L, tmpId)
                db.yiqi.listsQueries.tombstoneList(FIXED_NOW + 100L, FIXED_NOW + 100L, tmpId)
            }

            val hit = NoteUtils.searchAcrossDomains(db, "关键词搜索")
            assertEquals(1, hit.notes.size)
            assertEquals(unfiledId, hit.notes.single().list_id)
            assertEquals(wavSha, db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList().single().sha256)
        }
    }

    @Test
    fun T3_08_quickAddParsedTaskReturnedToIdeaArchivedToNoteAndExported() = withTempDir("t3-08-") { dir ->
        val parsed = QuickAdd.parse("后天 14:00-15:00 架构/评审 !高", FIXED_NOW, SHANGHAI)
        assertEquals("架构/评审", parsed.title)

        useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("归档", 1L, 0L, 2L, "l-arc", FIXED_NOW)
            val listId = db.yiqi.listsQueries.selectListIdByUuid("l-arc").executeAsOne()

            db.yiqi.tasksQueries.insertOneOff(parsed.title, "会前准备材料", parsed.priority.toLong(), 0L, FIXED_NOW, parsed.due, parsed.end, null, "t-qa", FIXED_NOW)
            val tId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-qa").executeAsOne()
            db.yiqi.subsQueries.insertSub(tId, "整理流程图", 1L, 0L)
            db.yiqi.subsQueries.insertSub(tId, "核对接口", 0L, 1L)

            val grouped = TaskGrouper.group(db.yiqi.tasksQueries.selectAllTasks().executeAsList(), "week", SHANGHAI, FIXED_NOW)
            assertEquals(listOf("未来 7 天"), grouped.map { it.first })

            val ideaId = IdeaActions.returnTaskToIdea(db, tId, FIXED_NOW + 1000L)!!
            val noteId = IdeaActions.archiveIdeaToNote(db, ideaId, listId, FIXED_NOW + 2000L)!!
            val note = db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == noteId }

            assertEquals("架构/评审", note.title)
            assertEquals(1 to 2, Markdown.checklistStats(note.body))

            val exportName = NoteUtils.sanitizeExportFileName(note.title)
            val exportBody = NoteUtils.buildMarkdownExportContent(note.title, note.body)
            assertEquals("架构_评审.md", exportName)
            assertTrue(exportBody.startsWith("# 架构/评审\n\n"))
            assertTrue(exportBody.contains("- [x] 整理流程图"))
            assertTrue(exportBody.contains("- [ ] 核对接口"))
        }
    }
}
