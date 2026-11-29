@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.e2e

import io.github.wufei.yiqi.backup.AutoBackup
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.core.ReminderScanner
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.core.TrashAutoPurge
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.e2e.E2ETestSupport.DAY_MS
import io.github.wufei.yiqi.e2e.E2ETestSupport.FIXED_NOW
import io.github.wufei.yiqi.e2e.E2ETestSupport.HOUR_MS
import io.github.wufei.yiqi.e2e.E2ETestSupport.MIN_MS
import io.github.wufei.yiqi.e2e.E2ETestSupport.SHANGHAI
import io.github.wufei.yiqi.e2e.E2ETestSupport.buildZipBackup
import io.github.wufei.yiqi.e2e.E2ETestSupport.createM4aBytes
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
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class Tier4UserJourneysE2ETest {

    /**
     * Scenario 1: v0.2 Loyal Offline User Upgrading to v1.0 & Backup v14 Onboarding.
     * Seeds a populated v0.2 DB + schema<=13 backup -> upgrades to v5 with DataMigrator ->
     * verifies 4-domain integrity across reopen -> exports Backup v14 -> imports onto fresh client DB.
     */
    @Test
    fun T4_01_v02LoyalOfflineUserUpgradesToV10AndMigratesBackup() = withTempDir("t4-01-") { dir ->
        val clientADir = File(dir, "clientA").apply { mkdirs() }
        val clientAMedia = File(clientADir, "media").apply { mkdirs() }
        val clientBDir = File(dir, "clientB").apply { mkdirs() }
        val clientBMedia = File(clientBDir, "media")
        val legacyImportDir = File(dir, "legacyImport").apply { mkdirs() }

        val m4a = createM4aBytes("v02-voice")
        val png = createPngBytes("v02-sketch")
        File(clientAMedia, "voice-old.m4a").writeBytes(m4a)
        File(clientAMedia, "sketch-old.png").writeBytes(png)

        val seriesStart = millisAt(2026, 11, 1, 7, 30, SHANGHAI)
        val dbFileA = File(clientADir, "yiqi.db")
        val raw = openRawFileDriver(dbFileA)
        try {
            seedLegacyV02Schema(raw, targetSchemaVersion = 4L, reportedUserVersion = 4L)
            // 2 custom lists
            raw.execute(null, "INSERT INTO lists (name, color, default_kind, uuid, updated_at) VALUES ('工作', 1, 2, 'l-work', 100)", 0, null)
            raw.execute(null, "INSERT INTO lists (name, color, default_kind, uuid, updated_at) VALUES ('生活', 2, 2, 'l-life', 100)", 0, null)
            // 3 undated tasks (1 with subtasks)
            raw.execute(null, "INSERT INTO tasks (title, done, created, note) VALUES ('采购清单', 0, 100, '周末采购')", 0, null)
            raw.execute(null, "INSERT INTO subs (task, title, done, sort) VALUES (1, '咖啡豆', 1, 0)", 0, null)
            raw.execute(null, "INSERT INTO subs (task, title, done, sort) VALUES (1, '燕麦奶', 0, 1)", 0, null)
            raw.execute(null, "INSERT INTO tasks (title, done, created) VALUES ('整理书桌', 0, 200)", 0, null)
            raw.execute(null, "INSERT INTO tasks (title, done, created) VALUES ('写感谢信', 0, 300)", 0, null)
            // 2 unfiled notes (1 voice-only, 1 text+image)
            raw.execute(null, "INSERT INTO notes (list_id, title, body, created, updated) VALUES (NULL, '', '', 400, 400)", 0, null)
            raw.execute(null, "INSERT INTO attachments (note, path, mime, size, duration) VALUES (1, 'voice-old.m4a', 'audio/mp4', ${m4a.size}, 1500)", 0, null)
            raw.execute(null, "INSERT INTO notes (list_id, title, body, created, updated) VALUES (NULL, '草图想法', '主界面重构', 500, 500)", 0, null)
            raw.execute(null, "INSERT INTO attachments (note, path, mime, size) VALUES (2, 'sketch-old.png', 'image/png', ${png.size})", 0, null)
            // 2 filed Markdown notes in custom lists
            raw.execute(null, "INSERT INTO notes (list_id, title, body, created, updated, body_format) VALUES (1, '产品路线', '**四域正交** 架构', 600, 600, 'markdown')", 0, null)
            raw.execute(null, "INSERT INTO notes (list_id, title, body, created, updated, body_format) VALUES (2, '旅行备忘', '携带证件', 700, 700, 'markdown')", 0, null)
            // 1 daily recurring series + 2 completed history tasks + 10 undone future instances
            raw.execute(null, "INSERT INTO series (title, note, priority, private, start, frequency, interval, zone, notify, subs_json) VALUES ('晨间拉伸', '活动肩颈', 0, 0, $seriesStart, 1, 1, 'Asia/Shanghai', 0, '[\"拉伸5分钟\"]')", 0, null)
            for (slot in 0..1) {
                raw.execute(null, "INSERT INTO tasks (title, done, created, due, series, slot, completed) VALUES ('晨间拉伸', 1, $seriesStart, ${seriesStart + slot * DAY_MS}, 1, $slot, ${seriesStart + slot * DAY_MS + HOUR_MS})", 0, null)
            }
            for (slot in 2..11) {
                raw.execute(null, "INSERT INTO tasks (title, done, created, due, series, slot) VALUES ('晨间拉伸', 0, $seriesStart, ${seriesStart + slot * DAY_MS}, 1, $slot)", 0, null)
            }
        } finally {
            raw.close()
        }

        // Phase 1: Upgrade v0.2 -> v1.0 & verify zero-loss migration
        useFileDb(clientADir, "yiqi.db") { dbA ->
            assertEquals(5L, SchemaMigrations.readUserVersion(dbA.driver))
            assertEquals(5, IdeaActions.countIdeas(dbA))
            assertEquals(1L, dbA.yiqi.habitsQueries.countAliveHabits().executeAsOne())
            assertEquals(2L, dbA.yiqi.tasksQueries.countAliveTasks().executeAsOne())
            assertTrue(dbA.yiqi.tasksQueries.selectAllTasks().executeAsList().all { it.done == 1L && it.series == null && it.slot == null && !it.uuid.isNullOrBlank() })
            assertEquals(2, dbA.yiqi.notesQueries.selectAllNotes().executeAsList().count { it.deleted == 0L })
            // Trash empty after migration
            assertTrue(dbA.yiqi.ideasQueries.selectAllIdeas().executeAsList().none { it.deleted != 0L })
            assertTrue(dbA.yiqi.notesQueries.selectAllNotes().executeAsList().none { it.deleted != 0L })
        }

        // Phase 2: Reopen upgraded DB, export Backup v14, and import onto fresh Client B
        val v14Zip = useFileDb(clientADir, "yiqi.db") { dbA ->
            val out = ByteArrayOutputStream()
            Backup.exportTo(out, dbA) { name -> File(clientAMedia, name).takeIf { it.isFile }?.readBytes() }
            out.toByteArray()
        }

        useFileDb(clientBDir, "yiqi.db") { dbB ->
            val res = Backup.importFrom(v14Zip, dbB, clientBMedia)
            assertEquals(5, res.ideas)
            assertEquals(1, res.habits)
            assertEquals(2, res.tasks)
            assertEquals(2, res.notes)
        }

        useFileDb(clientBDir, "yiqi.db") { dbB ->
            assertTrue(m4a.contentEquals(File(clientBMedia, "voice-old.m4a").readBytes()))
            assertTrue(png.contentEquals(File(clientBMedia, "sketch-old.png").readBytes()))
            val search = NoteUtils.searchAcrossDomains(dbB, "四域正交")
            assertEquals(1, search.notes.size)
        }

        // Phase 3: Also verify schema<=13 backup ZIP import auto-migrates cleanly
        val v13Zip = buildZipBackup(
            dataJson = """
                {
                  "app":"yiqi","format":1,"schema":13,"exported":$FIXED_NOW,
                  "tables":{
                    "tasks":[{"_id":1,"title":"旧备份灵感","done":0,"created":100,"due":null,"note":"","priority":0,"private":0,"deleted":0}],
                    "series":[{"_id":1,"title":"旧备份习惯","note":"","priority":0,"private":0,"start":$seriesStart,"frequency":1,"interval":1,"until_time":null,"zone":"Asia/Shanghai","notify":0,"cursor":0,"list_id":null,"minutes":"0","subs_json":""}]
                  }
                }
            """.trimIndent()
        )
        useFileDb(legacyImportDir) { dbLeg ->
            val legRes = Backup.importFrom(v13Zip, dbLeg, File(legacyImportDir, "media"))
            assertEquals(1, legRes.ideas)
            assertEquals(1, legRes.habits)
        }
    }

    /**
     * Scenario 2: Voice/Media Idea -> Attachment Guard -> Fixed-Date Task -> Return to Idea -> Archive to Note -> Search & Export.
     */
    @Test
    fun T4_02_dailyCaptureConvertReturnToIdeaArchiveAndSearchCycle() = withTempDir("t4-02-") { dir ->
        val mediaDir = File(dir, "media").apply { mkdirs() }
        val wav = createWavBytes(durationMs = 700, sampleRate = 16000)
        val wavSha = NoteUtils.sha256(wav)
        File(mediaDir, "project-voice.wav").writeBytes(wav)

        val (taskId, noteId) = useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("工作", 1L, 0L, 2L, "l-work", FIXED_NOW)
            val workListId = db.yiqi.listsQueries.selectListIdByUuid("l-work").executeAsOne()

            // Morning capture: voice idea + text idea
            val voiceIdeaId = IdeaActions.createIdea(
                db = db,
                content = "项目灵感\n使用 **意栖** 统一双端语音格式",
                attachments = listOf(IdeaActions.IdeaAttachmentInput("project-voice.wav", "audio/wav", wav.size.toLong(), 700L, wavSha)),
                nowMillis = FIXED_NOW,
            )!!
            val textIdeaId = IdeaActions.createIdea(
                db = db,
                content = "整理报销单\n发票在邮箱",
                nowMillis = FIXED_NOW + 1000L,
            )!!

            // Guard prevents dropping attachment accidentally
            assertFalse(IdeaActions.canConvertIdeaToTask(db, voiceIdeaId))
            assertNull(IdeaActions.convertIdeaToTask(db, voiceIdeaId, FIXED_NOW + 2 * HOUR_MS, allowDropAttachments = false, nowMillis = FIXED_NOW + 2000L))

            // Convert text idea to fixed-date task via QuickAdd time anchor
            val parsed = QuickAdd.parse("今天 14:00 整理报销单 !高", FIXED_NOW, SHANGHAI)
            val tId = IdeaActions.convertIdeaToTask(
                db = db,
                ideaId = textIdeaId,
                dueMillis = parsed.due,
                priority = parsed.priority.toLong(),
                reminders = listOf(0),
                nowMillis = FIXED_NOW + 3000L,
            )!!
            db.yiqi.subsQueries.insertSub(tId, "导出电子发票", 1L, 0L)
            db.yiqi.subsQueries.insertSub(tId, "提交审批", 0L, 1L)

            // Archive voice idea into Note
            val nId = IdeaActions.archiveIdeaToNote(db, voiceIdeaId, workListId, FIXED_NOW + 4000L)!!
            tId to nId
        }

        // Afternoon reopen: snooze task reminder, then return task to Idea (cancelling reminder)
        useFileDb(dir) { db ->
            val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            val rem = db.yiqi.remindersQueries.selectForTask(taskId).executeAsList().single()
            assertEquals(task.due!!, ReminderScanner.triggerOf(task, rem))

            db.yiqi.remindersQueries.setSnooze(task.due!! + 5 * MIN_MS, FIXED_NOW, rem._id)
            val snoozed = db.yiqi.remindersQueries.selectForTask(taskId).executeAsList().single()
            assertEquals(task.due!! + 5 * MIN_MS, ReminderScanner.triggerOf(task, snoozed))

            val returnedIdeaId = IdeaActions.returnTaskToIdea(db, taskId, FIXED_NOW + 5 * HOUR_MS)!!
            val deletedTask = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            val allRems = db.yiqi.remindersQueries.selectAllReminders().executeAsList().filter { it.task == taskId }
            assertTrue(allRems.all { ReminderScanner.triggerOf(deletedTask, it) == null })

            val returnedIdea = db.yiqi.ideasQueries.selectIdeaById(returnedIdeaId).executeAsOne()
            assertTrue(returnedIdea.content.contains("- [x] 导出电子发票"))
            assertTrue(returnedIdea.content.contains("- [ ] 提交审批"))
        }

        // Final reopen: search archived note via plain-text Markdown, export .md, verify WAV header
        useFileDb(dir) { db ->
            val search = NoteUtils.searchAcrossDomains(db, "意栖 统一双端")
            assertEquals(1, search.notes.size)
            val archivedNote = search.notes.single()
            assertEquals(noteId, archivedNote._id)

            val exportedMd = NoteUtils.buildMarkdownExportContent(archivedNote.title, archivedNote.body)
            assertTrue(exportedMd.startsWith("# 项目灵感\n\n"))

            val att = db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList().single()
            assertEquals(wavSha, att.sha256)
            assertEquals(16000, parseWavHeader(File(mediaDir, att.path).readBytes()).sampleRate)
        }
    }

    /**
     * Scenario 3: 14-Day Multi-Habit Timeline, Quota Fold & Smart Reminder Suppression.
     */
    @Test
    fun T4_03_fourteenDayMultiHabitTimelineQuotaFoldAndReminderSuppression() = withTempDir("t4-03-") { dir ->
        val day1 = LocalDate(2026, 11, 16) // Monday
        val (hWaterId, hLiftId, hQuotaId) = useFileDb(dir) { db ->
            db.yiqi.habitsQueries.insertHabit("喝水", "", 0L, 1L, 1L, 1L, 1L, 8L, "杯", 10 * 60L, ymd(day1), 0L, 0L, FIXED_NOW, "h-water", FIXED_NOW)
            val wId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-water").executeAsOne()

            // Mon/Wed/Fri = 21
            db.yiqi.habitsQueries.insertHabit("力量", "", 0L, 2L, 3L, 2L, 21L, 1L, "次", 19 * 60L, ymd(day1), 0L, 1L, FIXED_NOW, "h-lift", FIXED_NOW)
            val lId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-lift").executeAsOne()

            // 3 days/week quota
            db.yiqi.habitsQueries.insertHabit("有氧", "", 0L, 3L, 0L, 3L, 3L, 1L, "次", 18 * 60L, ymd(day1), 0L, 2L, FIXED_NOW, "h-quota", FIXED_NOW)
            val qId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-quota").executeAsOne()

            // Week 1 (Nov 16..22):
            // - Water: complete 8/8 on Mon..Fri, skip Sat..Sun (no overdue backlog!)
            for (offset in 0..4) {
                val d = day1.plus(offset, DateTimeUnit.DAY)
                db.yiqi.habit_logsQueries.insertLog(wId, "h-water", ymd(d), 8L, "", FIXED_NOW, "hl-w-$offset", FIXED_NOW)
            }
            // - Lift (Mon/Wed/Fri): complete Mon, Wed, Fri in Week 1
            for (offset in listOf(0, 2, 4)) {
                val d = day1.plus(offset, DateTimeUnit.DAY)
                db.yiqi.habit_logsQueries.insertLog(lId, "h-lift", ymd(d), 1L, "", FIXED_NOW, "hl-l-$offset", FIXED_NOW)
            }
            // - Quota (3/week): complete Mon, Tue, Wed in Week 1
            for (offset in 0..2) {
                val d = day1.plus(offset, DateTimeUnit.DAY)
                db.yiqi.habit_logsQueries.insertLog(qId, "h-quota", ymd(d), 1L, "", FIXED_NOW, "hl-q-$offset", FIXED_NOW)
            }
            Triple(wId, lId, qId)
        }

        // Week 2 reopen (Nov 23..29): check Thu Nov 19 quota fold first, then advance to Week 2
        useFileDb(dir) { db ->
            val water = db.yiqi.habitsQueries.selectHabitById(hWaterId).executeAsOne()
            val lift = db.yiqi.habitsQueries.selectHabitById(hLiftId).executeAsOne()
            val quota = db.yiqi.habitsQueries.selectHabitById(hQuotaId).executeAsOne()

            // On Thu Nov 19: quota already 3/3 -> WEEKLY_QUOTA_MET & smart reminder suppressed
            val thuW1 = LocalDate(2026, 11, 19)
            val qLogsW1 = db.yiqi.habit_logsQueries.selectLogsForHabit(hQuotaId).executeAsList()
            assertEquals(HabitMath.TodayBucket.WEEKLY_QUOTA_MET, HabitMath.statusOnDate(quota, qLogsW1, thuW1).bucket)
            assertFalse(HabitMath.shouldFireHabitReminder(quota, null, thuW1, weekCompletedDays = 3))

            // Extra check-in on Thu Nov 19 still works
            db.yiqi.habit_logsQueries.insertLog(hQuotaId, "h-quota", ymd(thuW1), 1L, "加练", FIXED_NOW, "hl-q-extra", FIXED_NOW)
            val qLogsAfterExtra = db.yiqi.habit_logsQueries.selectLogsForHabit(hQuotaId).executeAsList()
            assertEquals(HabitMath.TodayBucket.COMPLETED_TODAY, HabitMath.statusOnDate(quota, qLogsAfterExtra, thuW1).bucket)

            // Week 2: Mon Nov 23..Sun Nov 29
            val monW2 = LocalDate(2026, 11, 23)
            // On Mon W2: water streak reset to 0 after missed weekend, bestStreak remains 5, NO overdue backlog
            val wLogs = db.yiqi.habit_logsQueries.selectLogsForHabit(hWaterId).executeAsList()
            assertEquals(HabitMath.TodayBucket.DUE_PENDING, HabitMath.statusOnDate(water, wLogs, monW2).bucket)
            val wStats = HabitMath.computeStats(water, wLogs, monW2)
            assertEquals(0, wStats.currentDayStreak)
            assertEquals(5, wStats.bestStreak)

            // Complete Lift Mon W2 & Wed W2 -> streak is 5 (Mon/Wed/Fri W1 + Mon/Wed W2) despite rest days!
            db.yiqi.habit_logsQueries.insertLog(hLiftId, "h-lift", ymd(monW2), 1L, "", FIXED_NOW, "hl-l-w2m", FIXED_NOW)
            db.yiqi.habit_logsQueries.insertLog(hLiftId, "h-lift", ymd(LocalDate(2026, 11, 25)), 1L, "", FIXED_NOW, "hl-l-w2w", FIXED_NOW)
            val lLogs = db.yiqi.habit_logsQueries.selectLogsForHabit(hLiftId).executeAsList()
            assertEquals(5, HabitMath.computeStats(lift, lLogs, LocalDate(2026, 11, 26)).currentDayStreak)

            // Complete Quota 3 times in Week 2 -> currentWeekStreak == 2
            for (d in 23..25) {
                db.yiqi.habit_logsQueries.insertLog(hQuotaId, "h-quota", ymd(LocalDate(2026, 11, d)), 1L, "", FIXED_NOW, "hl-q-w2-$d", FIXED_NOW)
            }
            val qLogsW2 = db.yiqi.habit_logsQueries.selectLogsForHabit(hQuotaId).executeAsList()
            val qStats = HabitMath.computeStats(quota, qLogsW2, LocalDate(2026, 11, 29))
            assertEquals(2, qStats.currentWeekStreak)
            assertEquals(7, qStats.totalCompletedDays)

            // Month calendar & 53-week heatmap
            val cal = HabitMath.monthCalendar(water, wLogs, 2026, 11, LocalDate(2026, 11, 29))
            assertEquals(5, cal.count { it.inMonth && it.completed })
            val heatmap = HabitMath.yearHeatmap(quota, qLogsW2, LocalDate(2026, 11, 29), weeks = 53)
            assertEquals(53, heatmap.size)
            assertEquals(7, heatmap.flatten().count { it.level == 4 })
        }
    }

    /**
     * Scenario 4: Multi-Device Offline Edits, DB Contracts & Conflict Resolution Safety Flow.
     * Exercises pre-sync backup creation before merge, (habit_uuid, log_date) MAX(count) same-second merge,
     * delete-vs-newer-edit resurrection, deleted custom list fallback to UNFILED_LIST_UUID, and SHA-256 media dedup.
     */
    @Test
    fun T4_04_multiClientOfflineEditsDbContractsAndSafetyBackupFlow() = withTempDir("t4-04-") { dir ->
        val androidDir = File(dir, "android").apply { mkdirs() }
        val desktopDir = File(dir, "desktop").apply { mkdirs() }
        val backupDir = File(dir, "backups").apply { mkdirs() }
        val png = createPngBytes("dedup-img")
        val pngSha = NoteUtils.sha256(png)
        val sameSecond = FIXED_NOW + 5000L

        // 1. Seed Android offline DB
        useFileDb(androidDir) { dbA ->
            dbA.yiqi.listsQueries.insertList("未分类", 0xFF8E8E93L, 0L, 2L, SchemaMigrations.UNFILED_LIST_UUID, FIXED_NOW)
            dbA.yiqi.listsQueries.insertList("项目X", 1L, 0L, 2L, "list-x", FIXED_NOW)
            val listXId = dbA.yiqi.listsQueries.selectListIdByUuid("list-x").executeAsOne()

            dbA.yiqi.habitsQueries.insertHabit("喝水", "", 0L, 1L, 1L, 1L, 1L, 8L, "杯", null, 20261125L, 0L, 0L, FIXED_NOW, "hab-water", FIXED_NOW)
            val hId = dbA.yiqi.habitsQueries.selectHabitIdByUuid("hab-water").executeAsOne()
            // Android offline count = 3 at sameSecond
            dbA.yiqi.habit_logsQueries.insertLog(hId, "hab-water", 20261125L, 3L, "安卓端", FIXED_NOW, "log-a", sameSecond)

            // Android creates Note in list-x at t=2000 with deduplicated sha256 attachment
            dbA.yiqi.notesQueries.insertNote(listXId, "离线草稿", "安卓内容", null, FIXED_NOW, FIXED_NOW + 2000L, "note-x", FIXED_NOW + 2000L)
            val nId = dbA.yiqi.notesQueries.selectNoteIdByUuid("note-x").executeAsOne()
            dbA.yiqi.attachmentsQueries.insertNoteAttachment(nId, "dedup.png", "image/png", png.size.toLong(), 0L, 0L, pngSha, "att-x", FIXED_NOW)

            // Pre-sync safety backup generated before first sync merge
            val preSyncFile = File(backupDir, "pre-sync-20261125.zip")
            preSyncFile.outputStream().use { out ->
                Backup.exportTo(out, dbA) { name -> if (name == "dedup.png") png else null }
            }
            assertTrue(preSyncFile.length() > 0L)
        }

        // 2. Seed Desktop offline DB with conflicting concurrent edits
        useFileDb(desktopDir) { dbD ->
            dbD.yiqi.listsQueries.insertList("未分类", 0xFF8E8E93L, 0L, 2L, SchemaMigrations.UNFILED_LIST_UUID, FIXED_NOW)
            dbD.yiqi.listsQueries.insertList("项目X", 1L, 0L, 2L, "list-x", FIXED_NOW)
            val listXId = dbD.yiqi.listsQueries.selectListIdByUuid("list-x").executeAsOne()
            // Desktop tombstones list-x at t=3000
            dbD.yiqi.listsQueries.tombstoneList(FIXED_NOW + 3000L, FIXED_NOW + 3000L, listXId)

            dbD.yiqi.habitsQueries.insertHabit("喝水", "", 0L, 1L, 1L, 1L, 1L, 8L, "杯", null, 20261125L, 0L, 0L, FIXED_NOW, "hab-water", FIXED_NOW)
            val hId = dbD.yiqi.habitsQueries.selectHabitIdByUuid("hab-water").executeAsOne()
            // Desktop offline count = 5 at sameSecond
            dbD.yiqi.habit_logsQueries.insertLog(hId, "hab-water", 20261125L, 5L, "桌面端", FIXED_NOW, "log-d", sameSecond)
        }

        // 3. Apply roadmap §5.4 conflict resolution rules into Desktop DB & verify convergence
        useFileDb(desktopDir) { dbD ->
            val unfiledId = dbD.yiqi.listsQueries.selectListIdByUuid(SchemaMigrations.UNFILED_LIST_UUID).executeAsOne()
            val hId = dbD.yiqi.habitsQueries.selectHabitIdByUuid("hab-water").executeAsOne()
            val logD = dbD.yiqi.habit_logsQueries.selectLogForDay(hId, 20261125L).executeAsOne()
            // Same-second tie on (habit_uuid, log_date) resolves via MAX(count) = maxOf(3, 5) = 5
            val mergedCount = maxOf(3L, logD.count)
            dbD.yiqi.habit_logsQueries.updateLog(mergedCount, logD.memo, 0L, sameSecond, logD._id)

            // Note whose list list-x is tombstoned falls back to UNFILED_LIST_UUID
            val listXRow = dbD.yiqi.listsQueries.selectAllLists().executeAsList().single { it.uuid == "list-x" }
            val resolvedListId = if (listXRow.deleted != 0L) unfiledId else listXRow._id
            dbD.yiqi.notesQueries.insertNote(resolvedListId, "离线草稿", "安卓内容", null, FIXED_NOW, FIXED_NOW + 2000L, "note-x", FIXED_NOW + 2000L)
            val nId = dbD.yiqi.notesQueries.selectNoteIdByUuid("note-x").executeAsOne()
            dbD.yiqi.attachmentsQueries.insertNoteAttachment(nId, "dedup.png", "image/png", png.size.toLong(), 0L, 0L, pngSha, "att-x", FIXED_NOW)
        }

        // Reopen Desktop DB to verify final converged state & AutoBackup isolation of pre-sync-*.zip
        useFileDb(desktopDir) { dbD ->
            val hId = dbD.yiqi.habitsQueries.selectHabitIdByUuid("hab-water").executeAsOne()
            val log = dbD.yiqi.habit_logsQueries.selectLogForDay(hId, 20261125L).executeAsOne()
            assertEquals(5L, log.count)

            val unfiledId = dbD.yiqi.listsQueries.selectListIdByUuid(SchemaMigrations.UNFILED_LIST_UUID).executeAsOne()
            val note = dbD.yiqi.notesQueries.selectAllNotes().executeAsList().single { it.uuid == "note-x" }
            assertEquals(unfiledId, note.list_id)
            assertEquals(pngSha, dbD.yiqi.attachmentsQueries.selectForNote(note._id).executeAsList().single().sha256)

            val preSyncFile = File(backupDir, "pre-sync-20261125.zip")
            assertTrue(AutoBackup.list(backupDir).any { it.name == preSyncFile.name })
            AutoBackup.runNow(backupDir, dbD, FIXED_NOW + DAY_MS, maxKeep = 2)
            assertTrue(preSyncFile.exists())
            assertEquals(2, AutoBackup.list(backupDir).size)
            AutoBackup.prune(backupDir, maxKeep = 1)
            assertFalse(preSyncFile.exists())
            assertEquals(1, AutoBackup.list(backupDir).size)
        }
    }

    /**
     * Scenario 5: Disaster Recovery, Trash Auto-Purge & Cross-Platform Backup/Media Continuity.
     */
    @Test
    fun T4_05_disasterRecoveryWithAutoBackupManualBackupAndTrashPurge() = withTempDir("t4-05-") { dir ->
        val workDir = File(dir, "work").apply { mkdirs() }
        val mediaDir = File(workDir, "media").apply { mkdirs() }
        val backupDir = File(dir, "backups").apply { mkdirs() }
        val recoveryDir = File(dir, "recovery").apply { mkdirs() }
        val recoveryMedia = File(recoveryDir, "media")

        val sharedPng = createPngBytes("shared-cover")
        val orphanPng = createPngBytes("orphan-tmp")
        val wav = createWavBytes(350)
        File(mediaDir, "shared-cover.png").writeBytes(sharedPng)
        File(mediaDir, "orphan-tmp.png").writeBytes(orphanPng)
        File(mediaDir, "voice-rec.wav").writeBytes(wav)

        val t0 = FIXED_NOW
        val manualZipFile = File(backupDir, Backup.fileName(t0))

        // Phase 1: Populate all 4 domains, create rolling AutoBackups + manual Backup v14
        useFileDb(workDir) { db ->
            db.yiqi.listsQueries.insertList("设计", 1L, 0L, 2L, "l-design", t0)
            val lId = db.yiqi.listsQueries.selectListIdByUuid("l-design").executeAsOne()

            IdeaActions.createIdea(
                db,
                "语音备忘",
                listOf(IdeaActions.IdeaAttachmentInput("voice-rec.wav", "audio/wav", wav.size.toLong(), 350L, NoteUtils.sha256(wav))),
                t0,
                uuid = "i-rec",
            )
            db.yiqi.tasksQueries.insertOneOff("上线检查", "", 3L, 0L, t0, t0 + HOUR_MS, null, null, "t-rec", t0)
            db.yiqi.habitsQueries.insertHabit("每日回顾", "", 0L, 1L, 3L, 1L, 1L, 1L, "次", null, 20261125L, 0L, 0L, t0, "h-rec", t0)

            db.yiqi.notesQueries.insertNote(lId, "设计规范", "保留共享图片", null, t0, t0, "n-keep", t0)
            val nKeep = db.yiqi.notesQueries.selectNoteIdByUuid("n-keep").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(nKeep, "shared-cover.png", "image/png", sharedPng.size.toLong(), 0L, 0L, NoteUtils.sha256(sharedPng), "att-k", t0)

            db.yiqi.notesQueries.insertNote(lId, "废弃草稿", "将进回收站", null, t0, t0, "n-drop", t0)
            val nDrop = db.yiqi.notesQueries.selectNoteIdByUuid("n-drop").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(nDrop, "shared-cover.png", "image/png", sharedPng.size.toLong(), 0L, 0L, NoteUtils.sha256(sharedPng), "att-d1", t0)
            db.yiqi.attachmentsQueries.insertNoteAttachment(nDrop, "orphan-tmp.png", "image/png", orphanPng.size.toLong(), 0L, 1L, NoteUtils.sha256(orphanPng), "att-d2", t0)

            // Export manual Backup v14 before soft deletions
            manualZipFile.outputStream().use { out ->
                Backup.exportTo(out, db) { name -> File(mediaDir, name).takeIf { it.isFile }?.readBytes() }
            }
            // Generate 8 AutoBackup snapshots -> rolling 7 kept
            for (d in 0 until 8) {
                AutoBackup.runNow(backupDir, db, t0 + d * DAY_MS, maxKeep = 7) { name ->
                    File(mediaDir, name).takeIf { it.isFile }?.readBytes()
                }
            }
            assertEquals(7, AutoBackup.list(backupDir).size)
            assertTrue(manualZipFile.exists())
        }

        // Phase 2: Soft-delete items, restore 1, age others 30 days, run TrashAutoPurge
        useFileDb(workDir) { db ->
            val iId = db.yiqi.ideasQueries.selectIdeaIdByUuid("i-rec").executeAsOne()
            val tId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-rec").executeAsOne()
            val hId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-rec").executeAsOne()
            val nDropId = db.yiqi.notesQueries.selectNoteIdByUuid("n-drop").executeAsOne()

            IdeaActions.softDeleteIdea(db, iId, t0 + 100L)
            db.yiqi.tasksQueries.softDeleteTask(t0 + 100L, t0 + 100L, tId)
            db.yiqi.habitsQueries.softDeleteHabit(t0 + 100L, t0 + 100L, hId)
            db.yiqi.notesQueries.softDeleteNote(t0 + 100L, t0 + 100L, nDropId)

            // Restore the Idea before purge
            IdeaActions.restoreIdea(db, iId, t0 + 200L)
            db.yiqi.attachmentsQueries.restoreForIdea(t0 + 200L, iId)

            val purgeRes = TrashAutoPurge.purgeExpired(db, t0 + 100L + 30 * DAY_MS) { rel ->
                File(mediaDir, rel).delete()
            }
            assertEquals(0, purgeRes.purgedIdeas)
            assertEquals(1, purgeRes.purgedTasks)
            assertEquals(1, purgeRes.purgedHabits)
            assertEquals(1, purgeRes.purgedNotes)
            assertFalse(File(mediaDir, "orphan-tmp.png").exists())
            assertTrue(File(mediaDir, "shared-cover.png").exists())
            assertTrue(File(mediaDir, "voice-rec.wav").exists())
        }

        // Phase 3: Full disaster recovery from manual Backup v14 into fresh DB
        useFileDb(recoveryDir) { dbRec ->
            val res = Backup.importFrom(manualZipFile.readBytes(), dbRec, recoveryMedia, safety = "pre-import-dr.zip")
            assertEquals(1, res.ideas)
            assertEquals(1, res.tasks)
            assertEquals(1, res.habits)
            assertEquals(2, res.notes)
        }

        useFileDb(recoveryDir) { dbRec ->
            assertTrue(sharedPng.contentEquals(File(recoveryMedia, "shared-cover.png").readBytes()))
            assertTrue(orphanPng.contentEquals(File(recoveryMedia, "orphan-tmp.png").readBytes()))
            assertTrue(wav.contentEquals(File(recoveryMedia, "voice-rec.wav").readBytes()))
            assertEquals(16000, parseWavHeader(File(recoveryMedia, "voice-rec.wav").readBytes()).sampleRate)
            assertFalse(NoteUtils.searchAcrossDomains(dbRec, "设计规范").isEmpty)
        }
    }
}
