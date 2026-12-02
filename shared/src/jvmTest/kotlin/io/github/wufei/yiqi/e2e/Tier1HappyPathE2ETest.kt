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
import io.github.wufei.yiqi.db.DataMigrator
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.e2e.E2ETestSupport.DAY_MS
import io.github.wufei.yiqi.e2e.E2ETestSupport.FIXED_NOW
import io.github.wufei.yiqi.e2e.E2ETestSupport.HOUR_MS
import io.github.wufei.yiqi.e2e.E2ETestSupport.MIN_MS
import io.github.wufei.yiqi.e2e.E2ETestSupport.SHANGHAI
import io.github.wufei.yiqi.e2e.E2ETestSupport.UTC
import io.github.wufei.yiqi.e2e.E2ETestSupport.buildZipBackup
import io.github.wufei.yiqi.e2e.E2ETestSupport.createM4aBytes
import io.github.wufei.yiqi.e2e.E2ETestSupport.createMp4Bytes
import io.github.wufei.yiqi.e2e.E2ETestSupport.createPngBytes
import io.github.wufei.yiqi.e2e.E2ETestSupport.createWavBytes
import io.github.wufei.yiqi.e2e.E2ETestSupport.fileDb
import io.github.wufei.yiqi.e2e.E2ETestSupport.millisAt
import io.github.wufei.yiqi.e2e.E2ETestSupport.openRawFileDriver
import io.github.wufei.yiqi.e2e.E2ETestSupport.parseWavHeader
import io.github.wufei.yiqi.e2e.E2ETestSupport.reopenFileDb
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class Tier1HappyPathE2ETest {

    // =========================================================================
    // Group 1: Ideas Capture & 3-Way Conversion
    // =========================================================================

    @Test
    fun T1_G1_01_textIdeaCaptureNewestFirstOrderingAndReopenPersistence() = withTempDir("t1g1-01-") { dir ->
        useFileDb(dir) { db ->
            val id1 = IdeaActions.createIdea(db, "第一条灵感", nowMillis = FIXED_NOW)
            val id2 = IdeaActions.createIdea(db, "第二条灵感\n补充描述", nowMillis = FIXED_NOW + 1_000L)
            val id3 = IdeaActions.createIdea(db, "第三条灵感", nowMillis = FIXED_NOW + 2_000L)
            assertNotNull(id1)
            assertNotNull(id2)
            assertNotNull(id3)
            assertEquals(3, IdeaActions.countIdeas(db))
        }

        useFileDb(dir) { db ->
            assertEquals(3, IdeaActions.countIdeas(db))
            val ordered = db.yiqi.ideasQueries.selectAliveIdeas().executeAsList()
            assertEquals(listOf("第三条灵感", "第二条灵感\n补充描述", "第一条灵感"), ordered.map { it.content })
            assertTrue(ordered.all { !it.uuid.isNullOrBlank() && it.deleted == 0L })
        }
    }

    @Test
    fun T1_G1_02_multimodalIdeaWithWavAndPngSha256Persisted() = withTempDir("t1g1-02-") { dir ->
        val mediaDir = File(dir, "media").apply { mkdirs() }
        val wavBytes = createWavBytes(durationMs = 600, sampleRate = 16000)
        val pngBytes = createPngBytes("screenshot")
        val wavSha = NoteUtils.sha256(wavBytes)
        val pngSha = NoteUtils.sha256(pngBytes)
        File(mediaDir, "voice-idea.wav").writeBytes(wavBytes)
        File(mediaDir, "shot.png").writeBytes(pngBytes)

        val ideaId = useFileDb(dir) { db ->
            IdeaActions.createIdea(
                db = db,
                content = "语音与截图想法",
                attachments = listOf(
                    IdeaActions.IdeaAttachmentInput("voice-idea.wav", "audio/wav", wavBytes.size.toLong(), 600L, wavSha),
                    IdeaActions.IdeaAttachmentInput("shot.png", "image/png", pngBytes.size.toLong(), 0L, pngSha),
                ),
                nowMillis = FIXED_NOW,
            )!!
        }

        useFileDb(dir) { db ->
            val atts = db.yiqi.attachmentsQueries.selectForIdea(ideaId).executeAsList()
            assertEquals(2, atts.size)
            assertEquals(listOf("voice-idea.wav", "shot.png"), atts.map { it.path })
            assertTrue(atts.all { it.note == null && it.idea == ideaId })
            assertEquals(listOf(wavSha, pngSha), atts.map { it.sha256 })

            val diskWav = File(mediaDir, atts[0].path).readBytes()
            val header = parseWavHeader(diskWav)
            assertEquals("RIFF", header.riffId)
            assertEquals("WAVE", header.waveId)
            assertEquals(1, header.audioFormat)
            assertEquals(1, header.channels)
            assertEquals(16000, header.sampleRate)
            assertEquals(16, header.bitsPerSample)
            assertEquals(wavSha, NoteUtils.sha256(diskWav))
        }
    }

    @Test
    fun T1_G1_03_convertTextIdeaToFixedDateTask() = withTempDir("t1g1-03-") { dir ->
        val due = millisAt(2026, 11, 26, 10, 0, SHANGHAI)
        val end = millisAt(2026, 11, 26, 11, 0, SHANGHAI)

        val (ideaId, taskId) = useFileDb(dir) { db ->
            val iId = IdeaActions.createIdea(db, "提交项目周报\n补充本周同步进展", nowMillis = FIXED_NOW)!!
            assertTrue(IdeaActions.canConvertIdeaToTask(db, iId))
            val tId = IdeaActions.convertIdeaToTask(
                db = db,
                ideaId = iId,
                dueMillis = due,
                endMillis = end,
                priority = 2L,
                reminders = listOf(5, 30),
                nowMillis = FIXED_NOW + 1_000L,
            )!!
            iId to tId
        }

        useFileDb(dir) { db ->
            assertEquals(0, IdeaActions.countIdeas(db))
            val sourceIdea = db.yiqi.ideasQueries.selectIdeaById(ideaId).executeAsOne()
            assertEquals(FIXED_NOW + 1_000L, sourceIdea.deleted)

            val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals("提交项目周报", task.title)
            assertEquals("补充本周同步进展", task.note)
            assertEquals(due, task.due)
            assertEquals(end, task.end)
            assertEquals(2L, task.priority)
            assertNull(task.series)

            val grouped = TaskGrouper.group(
                db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L },
                listKey = "week",
                zone = SHANGHAI,
                nowMillis = FIXED_NOW,
            )
            assertEquals(listOf("明天"), grouped.map { it.first })

            assertEquals(listOf(5, 30), Reminds.load(db, taskId))
            val rem = db.yiqi.remindersQueries.selectForTask(taskId).executeAsList()
            assertEquals(listOf(due - 5 * MIN_MS, due - 30 * MIN_MS), rem.mapNotNull { ReminderScanner.triggerOf(task, it) })
        }
    }

    @Test
    fun T1_G1_04_convertIdeaToCountHabit() = withTempDir("t1g1-04-") { dir ->
        val today = LocalDate(2026, 11, 25)
        val (ideaId, habitId) = useFileDb(dir) { db ->
            val iId = IdeaActions.createIdea(db, "每天喝水\n保持 8 杯水", nowMillis = FIXED_NOW)!!
            val hId = IdeaActions.convertIdeaToHabit(
                db = db,
                ideaId = iId,
                periodTag = HabitMath.PeriodTag.MORNING.toLong(),
                freqType = HabitMath.FreqType.DAILY.toLong(),
                freqValue = 1L,
                targetCount = 8L,
                unit = "杯",
                remindTime = 9 * 60L,
                startDate = ymd(today),
                nowMillis = FIXED_NOW + 500L,
            )!!
            iId to hId
        }

        useFileDb(dir) { db ->
            assertEquals(0, IdeaActions.countIdeas(db))
            assertTrue(db.yiqi.ideasQueries.selectIdeaById(ideaId).executeAsOne().deleted > 0L)

            val habit = db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOne()
            assertEquals("每天喝水", habit.title)
            assertEquals("保持 8 杯水", habit.description)
            assertEquals(HabitMath.PeriodTag.MORNING.toLong(), habit.period_tag)
            assertEquals(8L, habit.target_count)
            assertEquals("杯", habit.unit)

            val status = HabitMath.statusOnDate(habit, emptyList(), today)
            assertEquals(HabitMath.TodayBucket.DUE_PENDING, status.bucket)
            assertEquals(0, status.todayCount)
            assertEquals(8, status.targetCount)
        }
    }

    @Test
    fun T1_G1_05_archiveIdeaWithAudioToCustomNoteList() = withTempDir("t1g1-05-") { dir ->
        val wavBytes = createWavBytes(durationMs = 400)
        val sha = NoteUtils.sha256(wavBytes)

        val (ideaId, listId, noteId) = useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("工作", 0xFF4778E8L, 1L, 2L, "list-work", FIXED_NOW)
            val lId = db.yiqi.listsQueries.selectListIdByUuid("list-work").executeAsOne()
            val iId = IdeaActions.createIdea(
                db = db,
                content = "设计会议纪要\n- 确认四域模型\n- 对齐同步协议",
                attachments = listOf(
                    IdeaActions.IdeaAttachmentInput("meeting.wav", "audio/wav", wavBytes.size.toLong(), 400L, sha),
                ),
                nowMillis = FIXED_NOW,
            )!!
            val nId = IdeaActions.archiveIdeaToNote(db, iId, lId, FIXED_NOW + 2_000L)!!
            Triple(iId, lId, nId)
        }

        useFileDb(dir) { db ->
            assertEquals(0, IdeaActions.countIdeas(db))
            assertTrue(db.yiqi.ideasQueries.selectIdeaById(ideaId).executeAsOne().deleted > 0L)
            assertTrue(db.yiqi.attachmentsQueries.selectForIdea(ideaId).executeAsList().isEmpty())

            val note = db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == noteId }
            assertEquals(listId, note.list_id)
            assertEquals("设计会议纪要", note.title)
            assertEquals("- 确认四域模型\n- 对齐同步协议", note.body)
            assertEquals(Markdown.FORMAT, note.body_format)

            val noteAtts = db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList()
            assertEquals(1, noteAtts.size)
            assertEquals("meeting.wav", noteAtts.single().path)
            assertNull(noteAtts.single().idea)
            assertEquals(noteId, noteAtts.single().note)
            assertEquals(sha, noteAtts.single().sha256)
        }
    }

    // =========================================================================
    // Group 2: Fixed-Date Tasks & `退回想法`
    // =========================================================================

    @Test
    fun T1_G2_01_quickAddParsesChineseDateRangeAndPriorityIntoTaskGrouper() = withTempDir("t1g2-01-") { dir ->
        val parsed = QuickAdd.parse("明天10:00-11:30 项目评审 !高", FIXED_NOW, SHANGHAI)
        assertEquals("项目评审", parsed.title)
        assertEquals(millisAt(2026, 11, 26, 10, 0, SHANGHAI), parsed.due)
        assertEquals(millisAt(2026, 11, 26, 11, 30, SHANGHAI), parsed.end)
        assertEquals(3, parsed.priority)
        assertTrue(parsed.summary.contains("11月26日 10:00 – 11:30"))
        assertTrue(parsed.summary.contains("高优先级"))

        useFileDb(dir) { db ->
            db.yiqi.tasksQueries.insertOneOff(
                title = parsed.title,
                note = "",
                priority = parsed.priority.toLong(),
                private_ = 0L,
                created = FIXED_NOW,
                due = parsed.due,
                end = parsed.end,
                list_id = null,
                uuid = "qa-task-1",
                updated_at = FIXED_NOW,
            )
            val taskId = db.yiqi.tasksQueries.selectTaskIdByUuid("qa-task-1").executeAsOne()
            Reminds.replace(db, taskId, listOf(0))
        }

        useFileDb(dir) { db ->
            val tasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L }
            val groups = TaskGrouper.group(tasks, "week", SHANGHAI, FIXED_NOW)
            assertEquals(1, groups.size)
            assertEquals("明天", groups[0].first)
            assertEquals("项目评审", groups[0].second.single().title)
            assertEquals(3L, groups[0].second.single().priority)
        }
    }

    @Test
    fun T1_G2_02_taskLifecycleEditCompleteUncompleteAndCounts() = withTempDir("t1g2-02-") { dir ->
        val todayDue = millisAt(2026, 11, 25, 18, 0, SHANGHAI)
        val tomorrowDue = millisAt(2026, 11, 26, 9, 30, SHANGHAI)

        val taskId = useFileDb(dir) { db ->
            db.yiqi.tasksQueries.insertOneOff("准备演示稿", "初版", 0L, 0L, FIXED_NOW, todayDue, null, null, "t-life", FIXED_NOW)
            val id = db.yiqi.tasksQueries.selectTaskIdByUuid("t-life").executeAsOne()
            Reminds.replace(db, id, listOf(15))
            id
        }

        useFileDb(dir) { db ->
            // Edit due, end, priority
            db.yiqi.tasksQueries.updateOneOff("准备演示稿 v2", "终版", 3L, tomorrowDue, tomorrowDue + HOUR_MS, null, FIXED_NOW + 1_000L, taskId)
            val edited = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            val countsAfterEdit = TaskGrouper.counts(listOf(edited), SHANGHAI, FIXED_NOW)
            assertEquals(0, countsAfterEdit["today"])
            assertEquals(1, countsAfterEdit["week"])
            assertEquals(1, countsAfterEdit["plan"])
            assertEquals(0, countsAfterEdit["done"])

            // Complete task -> ReminderScanner yields null
            db.yiqi.tasksQueries.markCompleted(FIXED_NOW + 2_000L, FIXED_NOW + 2_000L, taskId)
            val completedTask = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            val rem = db.yiqi.remindersQueries.selectForTask(taskId).executeAsList().single()
            assertNull(ReminderScanner.triggerOf(completedTask, rem))
            assertEquals("已完成", TaskGrouper.group(listOf(completedTask), "done", SHANGHAI, FIXED_NOW).single().first)

            // Uncomplete -> returns to 明天 & ReminderScanner re-arms
            db.yiqi.tasksQueries.unmarkTask(FIXED_NOW + 3_000L, taskId)
            val reopenedTask = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals(tomorrowDue - 15 * MIN_MS, ReminderScanner.triggerOf(reopenedTask, rem))
            assertEquals("明天", TaskGrouper.group(listOf(reopenedTask), "plan", SHANGHAI, FIXED_NOW).single().first)
        }
    }

    @Test
    fun T1_G2_03_returnTaskWithNoteAndSubtasksToIdea() = withTempDir("t1g2-03-") { dir ->
        val due = millisAt(2026, 11, 26, 14, 0, SHANGHAI)
        val (taskId, ideaId) = useFileDb(dir) { db ->
            db.yiqi.tasksQueries.insertOneOff("调研本地大模型", "先对比内存占用", 2L, 0L, FIXED_NOW, due, null, null, "t-ret", FIXED_NOW)
            val tId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-ret").executeAsOne()
            db.yiqi.subsQueries.insertSub(tId, "下载测试权重", 1L, 0L)
            db.yiqi.subsQueries.insertSub(tId, "记录推理延迟", 0L, 1L)
            Reminds.replace(db, tId, listOf(5, 30))
            db.yiqi.tagsQueries.insertTag(tId, "技术")

            val iId = IdeaActions.returnTaskToIdea(db, tId, FIXED_NOW + 5_000L)!!
            tId to iId
        }

        useFileDb(dir) { db ->
            val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            assertEquals(FIXED_NOW + 5_000L, task.deleted)
            assertTrue(db.yiqi.remindersQueries.selectForTask(taskId).executeAsList().isEmpty())
            assertTrue(db.yiqi.subsQueries.selectForTask(taskId).executeAsList().isEmpty())
            assertTrue(db.yiqi.tagsQueries.selectForTask(taskId).executeAsList().isEmpty())

            // Even with old reminder rows inspected directly, ReminderScanner returns null
            val rawRems = db.yiqi.remindersQueries.selectAllReminders().executeAsList().filter { it.task == taskId }
            assertEquals(2, rawRems.size)
            assertTrue(rawRems.all { ReminderScanner.triggerOf(task, it) == null })

            val idea = db.yiqi.ideasQueries.selectIdeaById(ideaId).executeAsOne()
            assertEquals(0L, idea.deleted)
            assertEquals("调研本地大模型\n先对比内存占用\n\n- [x] 下载测试权重\n- [ ] 记录推理延迟", idea.content)
        }
    }

    @Test
    fun T1_G2_04_taskReminderPresetsAndSnoozeReschedule() = withTempDir("t1g2-04-") { dir ->
        val due = millisAt(2026, 11, 25, 15, 0, SHANGHAI)
        val taskId = useFileDb(dir) { db ->
            db.yiqi.tasksQueries.insertOneOff("电话回访", "", 2L, 0L, FIXED_NOW, due, due + HOUR_MS, null, "t-rem", FIXED_NOW)
            val id = db.yiqi.tasksQueries.selectTaskIdByUuid("t-rem").executeAsOne()
            Reminds.replace(db, id, listOf(5, 60))
            id
        }

        assertEquals(listOf(5, 60), Reminds.parse("5, 60"))
        assertEquals("提前 5 分钟 · 提前 1 小时", Reminds.label(listOf(5, 60)))
        assertEquals("准时", Reminds.name(0))

        useFileDb(dir) { db ->
            val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            val rems = db.yiqi.remindersQueries.selectForTask(taskId).executeAsList()
            assertEquals(listOf(due - 5 * MIN_MS, due - 60 * MIN_MS), rems.map { ReminderScanner.triggerOf(task, it) })

            val snoozeAt = due + 10 * MIN_MS
            db.yiqi.remindersQueries.setSnooze(snoozeAt, FIXED_NOW, rems[0]._id)
        }

        useFileDb(dir) { db ->
            val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            val rems = db.yiqi.remindersQueries.selectForTask(taskId).executeAsList()
            assertEquals(snoozeAtTrigger(due), ReminderScanner.triggerOf(task, rems[0]))
            assertEquals(due - 60 * MIN_MS, ReminderScanner.triggerOf(task, rems[1]))
        }
    }

    private fun snoozeAtTrigger(due: Long): Long = due + 10 * MIN_MS

    @Test
    fun T1_G2_05_taskGrouperMultiBucketOrderingAndPrioritySort() = withTempDir("t1g2-05-") { dir ->
        useFileDb(dir) { db ->
            db.yiqi.tasksQueries.insertOneOff("逾期高", "", 3L, 0L, FIXED_NOW - 2 * DAY_MS, millisAt(2026, 11, 24, 9, 0, SHANGHAI), null, null, "t-over-hi", FIXED_NOW)
            db.yiqi.tasksQueries.insertOneOff("今天低先", "", 0L, 0L, FIXED_NOW, millisAt(2026, 11, 25, 10, 0, SHANGHAI), null, null, "t-tod-lo", FIXED_NOW)
            db.yiqi.tasksQueries.insertOneOff("今天高晚", "", 3L, 0L, FIXED_NOW, millisAt(2026, 11, 25, 18, 0, SHANGHAI), null, null, "t-tod-hi", FIXED_NOW)
            db.yiqi.tasksQueries.insertOneOff("明天任务", "", 2L, 0L, FIXED_NOW, millisAt(2026, 11, 26, 10, 0, SHANGHAI), null, null, "t-tom", FIXED_NOW)
            db.yiqi.tasksQueries.insertOneOff("未来七天", "", 0L, 0L, FIXED_NOW, millisAt(2026, 11, 29, 10, 0, SHANGHAI), null, null, "t-7d", FIXED_NOW)
            db.yiqi.tasksQueries.insertOneOff("远期计划", "", 0L, 0L, FIXED_NOW, millisAt(2026, 12, 10, 10, 0, SHANGHAI), null, null, "t-plan", FIXED_NOW)
            db.yiqi.tasksQueries.insertOneOff("已完成早", "", 0L, 0L, FIXED_NOW, millisAt(2026, 11, 25, 8, 0, SHANGHAI), null, null, "t-done1", FIXED_NOW)
            val d1 = db.yiqi.tasksQueries.selectTaskIdByUuid("t-done1").executeAsOne()
            db.yiqi.tasksQueries.markCompleted(FIXED_NOW - 10_000L, FIXED_NOW - 10_000L, d1)
            db.yiqi.tasksQueries.insertOneOff("已完成晚", "", 0L, 0L, FIXED_NOW, millisAt(2026, 11, 25, 8, 30, SHANGHAI), null, null, "t-done2", FIXED_NOW)
            val d2 = db.yiqi.tasksQueries.selectTaskIdByUuid("t-done2").executeAsOne()
            db.yiqi.tasksQueries.markCompleted(FIXED_NOW - 1_000L, FIXED_NOW - 1_000L, d2)

            val all = db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L }
            val grouped = TaskGrouper.group(all, "inbox", SHANGHAI, FIXED_NOW)
            assertEquals(listOf("逾期", "今天", "明天", "未来 7 天", "计划", "已完成"), grouped.map { it.first })
            assertEquals(listOf("今天高晚", "今天低先"), grouped[1].second.map { it.title })
            assertEquals(listOf("已完成晚", "已完成早"), grouped[5].second.map { it.title })
        }
    }

    // =========================================================================
    // Group 3: Habits Engine & Smart Reminders
    // =========================================================================

    @Test
    fun T1_G3_01_dailySingleTapHabitCheckInAndStreakPersistence() = withTempDir("t1g3-01-") { dir ->
        val day1 = LocalDate(2026, 11, 23)
        val day2 = LocalDate(2026, 11, 24)
        val day3 = LocalDate(2026, 11, 25)

        val habitId = useFileDb(dir) { db ->
            db.yiqi.habitsQueries.insertHabit(
                title = "早起阅读",
                description = "20分钟",
                icon = 1L,
                color = 0xFF4778E8L,
                period_tag = HabitMath.PeriodTag.MORNING.toLong(),
                freq_type = HabitMath.FreqType.DAILY.toLong(),
                freq_value = 1L,
                target_count = 1L,
                unit = "次",
                remind_time = 7 * 60L + 30L,
                start_date = ymd(day1),
                archived = 0L,
                sort = 0L,
                created = FIXED_NOW - 2 * DAY_MS,
                uuid = "h-daily-1",
                updated_at = FIXED_NOW,
            )
            val id = db.yiqi.habitsQueries.selectHabitIdByUuid("h-daily-1").executeAsOne()
            listOf(day1, day2, day3).forEachIndexed { idx, d ->
                db.yiqi.habit_logsQueries.insertLog(id, "h-daily-1", ymd(d), 1L, "", FIXED_NOW + idx, "hl-$idx", FIXED_NOW + idx)
            }
            id
        }

        useFileDb(dir) { db ->
            val habit = db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOne()
            val logs = db.yiqi.habit_logsQueries.selectLogsForHabit(habitId).executeAsList()
            val status = HabitMath.statusOnDate(habit, logs, day3)
            assertEquals(HabitMath.TodayBucket.COMPLETED_TODAY, status.bucket)
            assertTrue(status.isTodayCompleted)

            val stats = HabitMath.computeStats(habit, logs, day3)
            assertEquals(3, stats.currentDayStreak)
            assertEquals(3, stats.bestStreak)
            assertEquals(3, stats.totalCompletedDays)
        }
    }

    @Test
    fun T1_G3_02_countBasedHabitProgressRingAndMemo() = withTempDir("t1g3-02-") { dir ->
        val today = LocalDate(2026, 11, 25)
        val habitId = useFileDb(dir) { db ->
            db.yiqi.habitsQueries.insertHabit(
                title = "喝水",
                description = "保持水分",
                icon = 2L,
                color = 0xFF2AA876L,
                period_tag = HabitMath.PeriodTag.ANY.toLong(),
                freq_type = HabitMath.FreqType.DAILY.toLong(),
                freq_value = 1L,
                target_count = 8L,
                unit = "杯",
                remind_time = 15 * 60L,
                start_date = ymd(today),
                archived = 0L,
                sort = 0L,
                created = FIXED_NOW,
                uuid = "h-water",
                updated_at = FIXED_NOW,
            )
            val id = db.yiqi.habitsQueries.selectHabitIdByUuid("h-water").executeAsOne()
            db.yiqi.habit_logsQueries.insertLog(id, "h-water", ymd(today), 7L, "", FIXED_NOW, "hl-water", FIXED_NOW)
            id
        }

        useFileDb(dir) { db ->
            val habit = db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOne()
            val before = HabitMath.statusOnDate(habit, db.yiqi.habit_logsQueries.selectLogsForHabit(habitId).executeAsList(), today)
            assertEquals(HabitMath.TodayBucket.DUE_PENDING, before.bucket)
            assertEquals(7, before.todayCount)
            assertEquals(8, before.targetCount)
            assertFalse(before.isTodayCompleted)

            val log = db.yiqi.habit_logsQueries.selectLogForDay(habitId, ymd(today)).executeAsOne()
            db.yiqi.habit_logsQueries.updateLog(8L, "达成", 0L, FIXED_NOW + 10_000L, log._id)
        }

        useFileDb(dir) { db ->
            val habit = db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOne()
            val logs = db.yiqi.habit_logsQueries.selectLogsForHabit(habitId).executeAsList()
            assertEquals(1, logs.size)
            assertEquals("达成", logs.single().memo)
            val after = HabitMath.statusOnDate(habit, logs, today)
            assertEquals(HabitMath.TodayBucket.COMPLETED_TODAY, after.bucket)
            assertEquals(8, after.todayCount)
            assertTrue(after.isTodayCompleted)
        }
    }

    @Test
    fun T1_G3_03_weeklyDaysBitmaskAndRestDayContinuity() = withTempDir("t1g3-03-") { dir ->
        // Mon=bit0(1), Wed=bit2(4), Fri=bit4(16) => 21
        val mon = LocalDate(2026, 11, 23)
        val tue = LocalDate(2026, 11, 24)
        val wed = LocalDate(2026, 11, 25)
        val fri = LocalDate(2026, 11, 27)
        val sat = LocalDate(2026, 11, 28)

        useFileDb(dir) { db ->
            db.yiqi.habitsQueries.insertHabit(
                title = "力量训练",
                description = "",
                icon = 0L,
                color = 0xFFE86F52L,
                period_tag = HabitMath.PeriodTag.EVENING.toLong(),
                freq_type = HabitMath.FreqType.WEEKLY_DAYS.toLong(),
                freq_value = 21L,
                target_count = 1L,
                unit = "次",
                remind_time = 19 * 60L,
                start_date = ymd(mon),
                archived = 0L,
                sort = 0L,
                created = FIXED_NOW,
                uuid = "h-mwf",
                updated_at = FIXED_NOW,
            )
            val hId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-mwf").executeAsOne()
            listOf(mon, wed, fri).forEachIndexed { idx, d ->
                db.yiqi.habit_logsQueries.insertLog(hId, "h-mwf", ymd(d), 1L, "", FIXED_NOW + idx, "hl-mwf-$idx", FIXED_NOW + idx)
            }

            val habit = db.yiqi.habitsQueries.selectHabitById(hId).executeAsOne()
            val logs = db.yiqi.habit_logsQueries.selectLogsForHabit(hId).executeAsList()
            assertEquals(HabitMath.TodayBucket.REST_DAY, HabitMath.statusOnDate(habit, logs, tue).bucket)
            assertEquals(HabitMath.TodayBucket.REST_DAY, HabitMath.statusOnDate(habit, logs, sat).bucket)
            assertEquals(HabitMath.TodayBucket.COMPLETED_TODAY, HabitMath.statusOnDate(habit, logs, wed).bucket)

            val statsOnSat = HabitMath.computeStats(habit, logs, sat)
            assertEquals(3, statsOnSat.currentDayStreak)
            assertEquals(3, statsOnSat.bestStreak)
            assertEquals(3, statsOnSat.totalCompletedDays)
        }
    }

    @Test
    fun T1_G3_04_weeklyQuotaEarlyCompletionFoldAndExtraCheckIn() = withTempDir("t1g3-04-") { dir ->
        val mon = LocalDate(2026, 11, 23)
        val tue = LocalDate(2026, 11, 24)
        val wed = LocalDate(2026, 11, 25)
        val thu = LocalDate(2026, 11, 26)
        val nextMon = LocalDate(2026, 11, 30)

        useFileDb(dir) { db ->
            db.yiqi.habitsQueries.insertHabit(
                title = "每周运动",
                description = "",
                icon = 0L,
                color = 0xFF4778E8L,
                period_tag = HabitMath.PeriodTag.ANY.toLong(),
                freq_type = HabitMath.FreqType.WEEKLY_QUOTA.toLong(),
                freq_value = 3L,
                target_count = 1L,
                unit = "次",
                remind_time = 18 * 60L,
                start_date = ymd(mon),
                archived = 0L,
                sort = 0L,
                created = FIXED_NOW,
                uuid = "h-quota",
                updated_at = FIXED_NOW,
            )
            val hId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-quota").executeAsOne()
            listOf(mon, tue, wed).forEachIndexed { idx, d ->
                db.yiqi.habit_logsQueries.insertLog(hId, "h-quota", ymd(d), 1L, "", FIXED_NOW + idx, "hl-q-$idx", FIXED_NOW + idx)
            }

            val habit = db.yiqi.habitsQueries.selectHabitById(hId).executeAsOne()
            var logs = db.yiqi.habit_logsQueries.selectLogsForHabit(hId).executeAsList()
            val thuBefore = HabitMath.statusOnDate(habit, logs, thu)
            assertEquals(HabitMath.TodayBucket.WEEKLY_QUOTA_MET, thuBefore.bucket)
            assertEquals(3, thuBefore.weekCompletedDays)
            assertEquals(3, thuBefore.weeklyQuota)

            // Extra check-in on Thursday still allowed
            db.yiqi.habit_logsQueries.insertLog(hId, "h-quota", ymd(thu), 1L, "加练", FIXED_NOW + 10L, "hl-q-thu", FIXED_NOW + 10L)
            logs = db.yiqi.habit_logsQueries.selectLogsForHabit(hId).executeAsList()
            val thuAfter = HabitMath.statusOnDate(habit, logs, thu)
            assertEquals(HabitMath.TodayBucket.COMPLETED_TODAY, thuAfter.bucket)
            assertEquals(4, thuAfter.weekCompletedDays)

            val stats = HabitMath.computeStats(habit, logs, thu)
            assertEquals(1, stats.currentWeekStreak)
            assertEquals(4, stats.totalCompletedDays)

            // Next Monday resets to DUE_PENDING
            val nextMonStatus = HabitMath.statusOnDate(habit, logs, nextMon)
            assertEquals(HabitMath.TodayBucket.DUE_PENDING, nextMonStatus.bucket)
            assertEquals(0, nextMonStatus.weekCompletedDays)
        }
    }

    @Test
    fun T1_G3_05_habitDetailCalendarAnd53WeekHeatmapLevels() = withTempDir("t1g3-05-") { dir ->
        val start = LocalDate(2026, 11, 1)
        val today = LocalDate(2026, 11, 25)

        useFileDb(dir) { db ->
            db.yiqi.habitsQueries.insertHabit(
                title = "阅读页数",
                description = "",
                icon = 0L,
                color = 0xFF4778E8L,
                period_tag = HabitMath.PeriodTag.EVENING.toLong(),
                freq_type = HabitMath.FreqType.DAILY.toLong(),
                freq_value = 1L,
                target_count = 10L,
                unit = "页",
                remind_time = null,
                start_date = ymd(start),
                archived = 0L,
                sort = 0L,
                created = FIXED_NOW,
                uuid = "h-read",
                updated_at = FIXED_NOW,
            )
            val hId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-read").executeAsOne()
            // 1->level1 (<0.25), 3->level2 (<0.5), 7->level3 (<1.0), 10->level4 (>=1.0)
            val samples = listOf(
                LocalDate(2026, 11, 10) to 1L,
                LocalDate(2026, 11, 11) to 3L,
                LocalDate(2026, 11, 12) to 7L,
                LocalDate(2026, 11, 13) to 10L,
            )
            samples.forEachIndexed { idx, (d, c) ->
                db.yiqi.habit_logsQueries.insertLog(hId, "h-read", ymd(d), c, "", FIXED_NOW + idx, "hl-r-$idx", FIXED_NOW + idx)
            }

            val habit = db.yiqi.habitsQueries.selectHabitById(hId).executeAsOne()
            val logs = db.yiqi.habit_logsQueries.selectLogsForHabit(hId).executeAsList()

            val cal = HabitMath.monthCalendar(habit, logs, 2026, 11, today)
            assertTrue(cal.size in 28..42)
            assertEquals(0, cal.size % 7)
            assertEquals(30, cal.count { it.inMonth })
            val nov13 = cal.single { it.ymd == 20261113 }
            assertTrue(nov13.completed)
            assertEquals(10, nov13.count)

            val heatmap = HabitMath.yearHeatmap(habit, logs, endDate = today, weeks = 53)
            assertEquals(53, heatmap.size)
            assertTrue(heatmap.all { it.size == 7 })
            val flat = heatmap.flatten().associateBy { it.ymd }
            assertEquals(1, flat[20261110]?.level)
            assertEquals(2, flat[20261111]?.level)
            assertEquals(3, flat[20261112]?.level)
            assertEquals(4, flat[20261113]?.level)
            assertEquals(0, flat[20261114]?.level)
        }
    }

    // =========================================================================
    // Group 4: Notes & Cross-Platform Audio/Media
    // =========================================================================

    @Test
    fun T1_G4_01_customListCreationPinningAndNoteSortingModes() = withTempDir("t1g4-01-") { dir ->
        useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("读书笔记", 0xFF6B5CE7L, 5L, 2L, "list-books", FIXED_NOW)
            val listId = db.yiqi.listsQueries.selectListIdByUuid("list-books").executeAsOne()

            db.yiqi.notesQueries.insertNote(listId, "Beta", "B", null, 100L, 500L, "n-beta", 500L)
            db.yiqi.notesQueries.insertNote(listId, "Alpha", "A", null, 300L, 300L, "n-alpha", 300L)
            db.yiqi.notesQueries.insertNote(listId, "ZetaPinned", "Z", null, 50L, 100L, "n-zeta", 100L)
            val zetaId = db.yiqi.notesQueries.selectNoteIdByUuid("n-zeta").executeAsOne()
            db.yiqi.notesQueries.setNotePin(1L, 600L, zetaId)
            db.yiqi.notesQueries.setNoteFormat(Markdown.FORMAT, 600L, zetaId)
        }

        useFileDb(dir) { db ->
            val list = db.yiqi.listsQueries.selectListByName("读书笔记").executeAsOne()
            assertEquals(2L, list.default_kind)
            assertEquals(5L, list.icon)

            val notes = db.yiqi.notesQueries.selectAllNotes().executeAsList().filter { it.deleted == 0L && it.list_id == list._id }
            assertEquals(listOf("ZetaPinned", "Beta", "Alpha"), NoteUtils.sortNotes(notes, NoteUtils.SORT_UPDATED).map { it.title })
            assertEquals(listOf("ZetaPinned", "Alpha", "Beta"), NoteUtils.sortNotes(notes, NoteUtils.SORT_CREATED).map { it.title })
            assertEquals(listOf("ZetaPinned", "Alpha", "Beta"), NoteUtils.sortNotes(notes, NoteUtils.SORT_TITLE).map { it.title })
        }
    }

    @Test
    fun T1_G4_02_imageVideoAudioAttachmentsAndSha256Verification() = withTempDir("t1g4-02-") { dir ->
        val mediaDir = File(dir, "media").apply { mkdirs() }
        val png = createPngBytes("img-1")
        val mp4 = createMp4Bytes("vid-1")
        val wav = createWavBytes(durationMs = 300)

        val pngFile = File(mediaDir, "photo.png").apply { writeBytes(png) }
        val mp4File = File(mediaDir, "clip.mp4").apply { writeBytes(mp4) }
        val wavFile = File(mediaDir, "memo.wav").apply { writeBytes(wav) }

        val noteId = useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("多媒体", 1L, 0L, 2L, "list-mm", FIXED_NOW)
            val lId = db.yiqi.listsQueries.selectListIdByUuid("list-mm").executeAsOne()
            db.yiqi.notesQueries.insertNote(lId, "三类附件", "图+视频+录音", null, FIXED_NOW, FIXED_NOW, "n-mm", FIXED_NOW)
            val nId = db.yiqi.notesQueries.selectNoteIdByUuid("n-mm").executeAsOne()

            listOf(
                Triple("photo.png", "image/png", pngFile),
                Triple("clip.mp4", "video/mp4", mp4File),
                Triple("memo.wav", "audio/wav", wavFile),
            ).forEachIndexed { idx, (name, mime, file) ->
                val sha = NoteUtils.sha256(file)
                assertEquals(NoteUtils.sha256(file.readBytes()), sha)
                assertEquals(64, sha.length)
                assertTrue(sha.all { it in '0'..'9' || it in 'a'..'f' })
                db.yiqi.attachmentsQueries.insertNoteAttachment(
                    note = nId,
                    path = name,
                    mime = mime,
                    size = file.length(),
                    duration = if (mime == "audio/wav") 300L else 0L,
                    sort = idx.toLong(),
                    sha256 = sha,
                    uuid = "att-mm-$idx",
                    updated_at = FIXED_NOW,
                )
            }
            nId
        }

        useFileDb(dir) { db ->
            val atts = db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList()
            assertEquals(listOf("photo.png", "clip.mp4", "memo.wav"), atts.map { it.path })
            assertEquals(NoteUtils.sha256(png), atts[0].sha256)
            assertEquals(NoteUtils.sha256(mp4), atts[1].sha256)
            assertEquals(NoteUtils.sha256(wav), atts[2].sha256)
        }
    }

    @Test
    fun T1_G4_03_crossPlatformAudioM4aAndWavInteropViaBackup() = withTempDir("t1g4-03-") { dir ->
        val srcDir = File(dir, "src").apply { mkdirs() }
        val dstDir = File(dir, "dst").apply { mkdirs() }
        val dstMedia = File(dstDir, "media")

        val androidM4a = createM4aBytes("android-voice")
        val desktopWav = createWavBytes(durationMs = 500, sampleRate = 16000, freqHz = 523)

        val zipBytes = useFileDb(srcDir) { db ->
            db.yiqi.listsQueries.insertList("语音箱", 1L, 0L, 2L, "list-audio", FIXED_NOW)
            val lId = db.yiqi.listsQueries.selectListIdByUuid("list-audio").executeAsOne()
            db.yiqi.notesQueries.insertNote(lId, "双端音频互通", "包含m4a与wav", null, FIXED_NOW, FIXED_NOW, "n-audio", FIXED_NOW)
            val nId = db.yiqi.notesQueries.selectNoteIdByUuid("n-audio").executeAsOne()

            db.yiqi.attachmentsQueries.insertNoteAttachment(nId, "android.m4a", "audio/mp4", androidM4a.size.toLong(), 1200L, 0L, "", "att-m4a", FIXED_NOW)
            db.yiqi.attachmentsQueries.insertNoteAttachment(nId, "desktop.wav", "audio/wav", desktopWav.size.toLong(), 500L, 1L, "", "att-wav", FIXED_NOW)

            val out = ByteArrayOutputStream()
            Backup.exportTo(out, db) { name ->
                when (name) {
                    "android.m4a" -> androidM4a
                    "desktop.wav" -> desktopWav
                    else -> null
                }
            }
            out.toByteArray()
        }

        useFileDb(dstDir) { db2 ->
            val res = Backup.importFrom(zipBytes, db2, dstMedia)
            assertEquals(1, res.notes)

            val atts = db2.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().sortedBy { it.sort }
            assertEquals(listOf("android.m4a", "desktop.wav"), atts.map { it.path })
            assertEquals(NoteUtils.sha256(androidM4a), atts[0].sha256)
            assertEquals(NoteUtils.sha256(desktopWav), atts[1].sha256)

            val restoredM4a = File(dstMedia, "android.m4a").readBytes()
            val restoredWav = File(dstMedia, "desktop.wav").readBytes()
            assertTrue(androidM4a.contentEquals(restoredM4a))
            assertTrue(desktopWav.contentEquals(restoredWav))

            val wavHeader = parseWavHeader(restoredWav)
            assertEquals(16000, wavHeader.sampleRate)
            assertEquals(1, wavHeader.channels)
            assertEquals(16, wavHeader.bitsPerSample)
        }
    }

    @Test
    fun T1_G4_04_markdownExportContentAndFilenameSanitization() = withTempDir("t1g4-04-") { dir ->
        val rawTitle = "项目/架构:总结?"
        val body = "## 待办事项\n- [x] 模型设计\n- [ ] 联调测试\n\n![图](media/diagram.png)"
        val fileName = NoteUtils.sanitizeExportFileName(rawTitle)
        assertEquals("项目_架构_总结_.md", fileName)

        val content = NoteUtils.buildMarkdownExportContent(rawTitle, body)
        assertTrue(content.startsWith("# 项目/架构:总结?\n\n"))
        assertTrue(content.contains("![图](media/diagram.png)"))
        assertEquals(1 to 2, Markdown.checklistStats(body))

        val exported = File(dir, fileName)
        exported.writeText(content)
        assertEquals(content, exported.readText())
    }

    @Test
    fun T1_G4_05_customListDeletionFallbackPreservesNotesUnfiled() = withTempDir("t1g4-05-") { dir ->
        val (customListId, unfiledListId) = useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("未分类", 0xFF8E8E93L, 0L, 2L, SchemaMigrations.UNFILED_LIST_UUID, FIXED_NOW)
            val uId = db.yiqi.listsQueries.selectListIdByUuid(SchemaMigrations.UNFILED_LIST_UUID).executeAsOne()

            db.yiqi.listsQueries.insertList("临时项目", 1L, 0L, 2L, "list-temp", FIXED_NOW)
            val cId = db.yiqi.listsQueries.selectListIdByUuid("list-temp").executeAsOne()

            db.yiqi.notesQueries.insertNote(cId, "笔记一", "内容1", null, FIXED_NOW, FIXED_NOW, "n-c1", FIXED_NOW)
            db.yiqi.notesQueries.insertNote(cId, "笔记二", "内容2", null, FIXED_NOW, FIXED_NOW, "n-c2", FIXED_NOW)

            // Delete custom list -> move notes to UNFILED_LIST_UUID & tombstone list
            db.yiqi.transaction {
                db.yiqi.notesQueries.moveNotesList(uId, FIXED_NOW + 1_000L, cId)
                db.yiqi.listsQueries.tombstoneList(FIXED_NOW + 1_000L, FIXED_NOW + 1_000L, cId)
            }
            cId to uId
        }

        useFileDb(dir) { db ->
            val deletedList = db.yiqi.listsQueries.selectAllLists().executeAsList().single { it._id == customListId }
            assertTrue(deletedList.deleted > 0L)

            val notes = db.yiqi.notesQueries.selectAllNotes().executeAsList().filter { it.deleted == 0L }
            assertEquals(2, notes.size)
            assertTrue(notes.all { it.list_id == unfiledListId })
        }
    }

    // =========================================================================
    // Group 5: 4-Domain Search & Trash
    // =========================================================================

    @Test
    fun T1_G5_01_globalSearchHitsAllFourDomains() = withTempDir("t1g5-01-") { dir ->
        useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("文档", 1L, 0L, 2L, "list-doc", FIXED_NOW)
            val lId = db.yiqi.listsQueries.selectListIdByUuid("list-doc").executeAsOne()

            IdeaActions.createIdea(db, "意栖桌面端热键优化", nowMillis = FIXED_NOW)
            db.yiqi.tasksQueries.insertOneOff("测试意栖同步", "验证推送", 2L, 0L, FIXED_NOW, FIXED_NOW + HOUR_MS, null, null, "t-yq", FIXED_NOW)
            db.yiqi.habitsQueries.insertHabit("意栖每日打卡", "保持习惯", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, 20261125L, 0L, 0L, FIXED_NOW, "h-yq", FIXED_NOW)
            db.yiqi.notesQueries.insertNote(lId, "架构记录", "关于意栖四域模型", null, FIXED_NOW, FIXED_NOW, "n-yq", FIXED_NOW)
        }

        useFileDb(dir) { db ->
            val res = NoteUtils.searchAcrossDomains(db, "意栖")
            assertFalse(res.isEmpty)
            assertEquals(1, res.ideas.size)
            assertEquals(1, res.tasks.size)
            assertEquals(1, res.habits.size)
            assertEquals(1, res.notes.size)
            assertEquals("意栖桌面端热键优化", res.ideas.single().content)
            assertEquals("测试意栖同步", res.tasks.single().title)
            assertEquals("意栖每日打卡", res.habits.single().title)
            assertEquals("架构记录", res.notes.single().title)
        }
    }

    @Test
    fun T1_G5_02_markdownPlainTextSearchMatchesRenderedTextNotSyntax() = withTempDir("t1g5-02-") { dir ->
        useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("技术", 1L, 0L, 2L, "list-tech", FIXED_NOW)
            val lId = db.yiqi.listsQueries.selectListIdByUuid("list-tech").executeAsOne()

            db.yiqi.notesQueries.insertNote(
                lId,
                "同步方案",
                "这里介绍 **意栖** 同步与 [文档](https://example.com/spec)",
                null,
                FIXED_NOW,
                FIXED_NOW,
                "n-md",
                FIXED_NOW,
            )
            val nId = db.yiqi.notesQueries.selectNoteIdByUuid("n-md").executeAsOne()
            db.yiqi.notesQueries.setNoteFormat(Markdown.FORMAT, FIXED_NOW, nId)

            val plainHit = NoteUtils.searchAcrossDomains(db, "介绍 意栖 同步")
            assertEquals(1, plainHit.notes.size)

            val syntaxMiss = NoteUtils.searchAcrossDomains(db, "**意栖**")
            assertEquals(0, syntaxMiss.notes.size)

            val urlMiss = NoteUtils.searchAcrossDomains(db, "https://example.com/spec")
            assertEquals(0, urlMiss.notes.size)
        }
    }

    @Test
    fun T1_G5_03_fourDomainSoftDeleteAndRestore() = withTempDir("t1g5-03-") { dir ->
        val (ideaId, taskId, habitId, noteId) = useFileDb(dir) { db ->
            db.yiqi.listsQueries.insertList("日常", 1L, 0L, 2L, "list-daily", FIXED_NOW)
            val lId = db.yiqi.listsQueries.selectListIdByUuid("list-daily").executeAsOne()

            val iId = IdeaActions.createIdea(
                db,
                "语音想法",
                listOf(IdeaActions.IdeaAttachmentInput("v.wav", "audio/wav", 44L, 100L, "sha-v")),
                FIXED_NOW,
            )!!
            db.yiqi.tasksQueries.insertOneOff("待办事项", "", 1L, 0L, FIXED_NOW, FIXED_NOW + HOUR_MS, null, null, "t-del", FIXED_NOW)
            val tId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-del").executeAsOne()
            Reminds.replace(db, tId, listOf(5))

            db.yiqi.habitsQueries.insertHabit("跑步", "", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, 20261125L, 0L, 0L, FIXED_NOW, "h-del", FIXED_NOW)
            val hId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-del").executeAsOne()
            db.yiqi.habit_logsQueries.insertLog(hId, "h-del", 20261125L, 1L, "", FIXED_NOW, "hl-del", FIXED_NOW)

            db.yiqi.notesQueries.insertNote(lId, "笔记", "正文", null, FIXED_NOW, FIXED_NOW, "n-del", FIXED_NOW)
            val nId = db.yiqi.notesQueries.selectNoteIdByUuid("n-del").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(nId, "pic.png", "image/png", 10L, 0L, 0L, "sha-p", "att-n-del", FIXED_NOW)

            // Soft-delete all 4
            IdeaActions.softDeleteIdea(db, iId, FIXED_NOW + 1_000L)
            db.yiqi.tasksQueries.softDeleteTask(FIXED_NOW + 1_000L, FIXED_NOW + 1_000L, tId)
            db.yiqi.habitsQueries.softDeleteHabit(FIXED_NOW + 1_000L, FIXED_NOW + 1_000L, hId)
            db.yiqi.notesQueries.softDeleteNote(FIXED_NOW + 1_000L, FIXED_NOW + 1_000L, nId)

            assertEquals(0, IdeaActions.countIdeas(db))
            assertEquals(0L, db.yiqi.tasksQueries.countAliveTasks().executeAsOne())
            assertEquals(0L, db.yiqi.habitsQueries.countAliveHabits().executeAsOne())
            assertTrue(db.yiqi.notesQueries.selectAllNotes().executeAsList().none { it.deleted == 0L })

            // Restore all 4
            val restoreAt = FIXED_NOW + 2_000L
            IdeaActions.restoreIdea(db, iId, restoreAt)
            db.yiqi.attachmentsQueries.restoreForIdea(restoreAt, iId)
            db.yiqi.tasksQueries.restoreTask(restoreAt, tId)
            db.yiqi.habitsQueries.restoreHabit(restoreAt, hId)
            db.yiqi.notesQueries.restoreNote(restoreAt, nId)

            listOf(iId, tId, hId, nId)
        }.let { list -> Tuple4(list[0], list[1], list[2], list[3]) }

        useFileDb(dir) { db ->
            assertEquals(1, IdeaActions.countIdeas(db))
            assertEquals(1, db.yiqi.attachmentsQueries.selectForIdea(ideaId).executeAsList().size)
            assertEquals(1L, db.yiqi.tasksQueries.countAliveTasks().executeAsOne())
            assertEquals(listOf(5), Reminds.load(db, taskId))
            assertEquals(1L, db.yiqi.habitsQueries.countAliveHabits().executeAsOne())
            assertEquals(1, db.yiqi.habit_logsQueries.selectLogsForHabit(habitId).executeAsList().size)
            assertEquals(1, db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList().size)
        }
    }

    private data class Tuple4<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    @Test
    fun T1_G5_04_trashAutoPurge30DayThresholdAndChildCleanup() = withTempDir("t1g5-04-") { dir ->
        val mediaDir = File(dir, "media").apply { mkdirs() }
        val expiredAt = FIXED_NOW - 30 * DAY_MS
        val recentAt = FIXED_NOW - 29 * DAY_MS

        File(mediaDir, "exp-idea.wav").writeBytes(createWavBytes(100))
        File(mediaDir, "exp-note.png").writeBytes(createPngBytes("exp"))
        File(mediaDir, "rec-note.png").writeBytes(createPngBytes("rec"))

        useFileDb(dir) { db ->
            // Expired & recent per domain
            val expI = IdeaActions.createIdea(db, "过期想法", listOf(IdeaActions.IdeaAttachmentInput("exp-idea.wav", "audio/wav", 10L)), expiredAt - 1000L)!!
            IdeaActions.softDeleteIdea(db, expI, expiredAt)
            val recI = IdeaActions.createIdea(db, "近期想法", emptyList(), recentAt - 1000L)!!
            IdeaActions.softDeleteIdea(db, recI, recentAt)

            db.yiqi.tasksQueries.insertOneOff("过期待办", "", 0L, 0L, expiredAt - 1000L, expiredAt, null, null, "t-exp", expiredAt)
            val expT = db.yiqi.tasksQueries.selectTaskIdByUuid("t-exp").executeAsOne()
            Reminds.replace(db, expT, listOf(5))
            db.yiqi.subsQueries.insertSub(expT, "子项", 0L, 0L)
            db.yiqi.tagsQueries.insertTag(expT, "标签")
            db.yiqi.tasksQueries.softDeleteTask(expiredAt, expiredAt, expT)

            db.yiqi.tasksQueries.insertOneOff("近期待办", "", 0L, 0L, recentAt - 1000L, recentAt, null, null, "t-rec", recentAt)
            val recT = db.yiqi.tasksQueries.selectTaskIdByUuid("t-rec").executeAsOne()
            db.yiqi.tasksQueries.softDeleteTask(recentAt, recentAt, recT)

            db.yiqi.habitsQueries.insertHabit("过期习惯", "", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, 20261001L, 0L, 0L, expiredAt - 1000L, "h-exp", expiredAt)
            val expH = db.yiqi.habitsQueries.selectHabitIdByUuid("h-exp").executeAsOne()
            db.yiqi.habit_logsQueries.insertLog(expH, "h-exp", 20261001L, 1L, "", expiredAt, "hl-exp", expiredAt)
            db.yiqi.habitsQueries.softDeleteHabit(expiredAt, expiredAt, expH)

            db.yiqi.habitsQueries.insertHabit("近期习惯", "", 0L, 1L, 0L, 1L, 1L, 1L, "次", null, 20261001L, 0L, 0L, recentAt - 1000L, "h-rec", recentAt)
            val recH = db.yiqi.habitsQueries.selectHabitIdByUuid("h-rec").executeAsOne()
            db.yiqi.habitsQueries.softDeleteHabit(recentAt, recentAt, recH)

            db.yiqi.notesQueries.insertNote(null, "过期记事", "", null, expiredAt - 1000L, expiredAt, "n-exp", expiredAt)
            val expN = db.yiqi.notesQueries.selectNoteIdByUuid("n-exp").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(expN, "exp-note.png", "image/png", 10L, 0L, 0L, "", "att-n-exp", expiredAt)
            db.yiqi.notesQueries.softDeleteNote(expiredAt, expiredAt, expN)

            db.yiqi.notesQueries.insertNote(null, "近期记事", "", null, recentAt - 1000L, recentAt, "n-rec", recentAt)
            val recN = db.yiqi.notesQueries.selectNoteIdByUuid("n-rec").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(recN, "rec-note.png", "image/png", 10L, 0L, 0L, "", "att-n-rec", recentAt)
            db.yiqi.notesQueries.softDeleteNote(recentAt, recentAt, recN)

            val res = TrashAutoPurge.purgeExpired(db, FIXED_NOW) { rel ->
                File(mediaDir, rel).delete()
            }
            assertEquals(1, res.purgedIdeas)
            assertEquals(1, res.purgedTasks)
            assertEquals(1, res.purgedHabits)
            assertEquals(1, res.purgedNotes)
            assertEquals(2, res.purgedAttachments)
            assertEquals(4, res.totalPurged)

            assertFalse(File(mediaDir, "exp-idea.wav").exists())
            assertFalse(File(mediaDir, "exp-note.png").exists())
            assertTrue(File(mediaDir, "rec-note.png").exists())
            assertTrue(db.yiqi.remindersQueries.selectAllReminders().executeAsList().isEmpty())
            assertTrue(db.yiqi.subsQueries.selectAllSubs().executeAsList().isEmpty())
            assertTrue(db.yiqi.tagsQueries.selectAllTags().executeAsList().isEmpty())
            assertTrue(db.yiqi.habit_logsQueries.selectAllLogs().executeAsList().isEmpty())
        }
    }

    @Test
    fun T1_G5_05_trashRestoreReArmsTaskReminderAndHabitReminder() = withTempDir("t1g5-05-") { dir ->
        val futureDue = FIXED_NOW + 3 * HOUR_MS // 12:00
        val (taskId, habitId) = useFileDb(dir) { db ->
            db.yiqi.tasksQueries.insertOneOff("恢复后提醒", "", 2L, 0L, FIXED_NOW, futureDue, null, null, "t-arm", FIXED_NOW)
            val tId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-arm").executeAsOne()
            Reminds.replace(db, tId, listOf(15))
            db.yiqi.tasksQueries.softDeleteTask(FIXED_NOW + 1000L, FIXED_NOW + 1000L, tId)

            db.yiqi.habitsQueries.insertHabit("晚间冥想", "", 0L, 1L, 3L, 1L, 1L, 1L, "次", 21 * 60L, 20261125L, 0L, 0L, FIXED_NOW, "h-arm", FIXED_NOW)
            val hId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-arm").executeAsOne()
            db.yiqi.habitsQueries.softDeleteHabit(FIXED_NOW + 1000L, FIXED_NOW + 1000L, hId)
            tId to hId
        }

        useFileDb(dir) { db ->
            val deletedTask = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            val rem = db.yiqi.remindersQueries.selectForTask(taskId).executeAsList().single()
            assertNull(ReminderScanner.triggerOf(deletedTask, rem))

            val deletedHabit = db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOne()
            assertNull(HabitMath.nextReminderTriggerMillis(deletedHabit, emptyList(), FIXED_NOW, SHANGHAI))

            db.yiqi.tasksQueries.restoreTask(FIXED_NOW + 2000L, taskId)
            db.yiqi.habitsQueries.restoreHabit(FIXED_NOW + 2000L, habitId)

            val restoredTask = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOne()
            val restoredHabit = db.yiqi.habitsQueries.selectHabitById(habitId).executeAsOne()
            assertEquals(futureDue - 15 * MIN_MS, ReminderScanner.triggerOf(restoredTask, rem))
            assertEquals(millisAt(2026, 11, 25, 21, 0, SHANGHAI), HabitMath.nextReminderTriggerMillis(restoredHabit, emptyList(), FIXED_NOW, SHANGHAI))
        }
    }

    // =========================================================================
    // Group 6: Schema v5, v0.2 Migration & Backup v14
    // =========================================================================

    @Test
    fun T1_G6_01_upgradeLegacyV02AndroidV4AndDesktopV0FileDbsToV5() = withTempDir("t1g6-01-") { dir ->
        for ((label, reportedVersion) in listOf("android-v4.db" to 4L, "desktop-v0.db" to 0L)) {
            val dbFile = File(dir, label)
            val raw = openRawFileDriver(dbFile)
            try {
                seedLegacyV02Schema(raw, targetSchemaVersion = 4L, reportedUserVersion = reportedVersion)
                raw.execute(null, "INSERT INTO lists (name, color, default_kind) VALUES ('工作', 1, 2)", 0, null)
                raw.execute(null, "INSERT INTO notes (list_id, title, body, created, updated) VALUES (1, '旧笔记', '正文', 100, 100)", 0, null)
                raw.execute(null, "INSERT INTO attachments (note, path, mime, size) VALUES (1, 'old.png', 'image/png', 88)", 0, null)
            } finally {
                raw.close()
            }

            useFileDb(dir, label) { db ->
                assertEquals(6L, SchemaMigrations.readUserVersion(db.driver))
                assertTrue(SchemaMigrations.tableExists(db.driver, "ideas"))
                assertTrue(SchemaMigrations.tableExists(db.driver, "habits"))
                assertTrue(SchemaMigrations.tableExists(db.driver, "habit_logs"))

                val note = db.yiqi.notesQueries.selectAllNotes().executeAsList().single()
                assertEquals("旧笔记", note.title)
                assertFalse(note.uuid.isNullOrBlank())

                val att = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().single()
                assertFalse(att.uuid.isNullOrBlank())
                assertNull(att.idea)
                assertEquals(1L, att.note)
            }
        }
    }

    @Test
    fun T1_G6_02_dataMigratorZeroLossFourDomainAlignment() = withTempDir("t1g6-02-") { dir ->
        val dbFile = File(dir, "legacy-data.db")
        val raw = openRawFileDriver(dbFile)
        try {
            seedLegacyV02Schema(raw, targetSchemaVersion = 4L, reportedUserVersion = 4L)
            raw.execute(null, "INSERT INTO lists (name, color, default_kind, uuid, updated_at) VALUES ('工作', 1, 2, 'l-work', 100)", 0, null)
            // 2 undated active tasks (1 with 2 subs)
            raw.execute(null, "INSERT INTO tasks (title, done, created, note) VALUES ('买牛奶', 0, 100, '低脂')", 0, null)
            raw.execute(null, "INSERT INTO subs (task, title, done, sort) VALUES (1, '选巴氏杀菌', 0, 0)", 0, null)
            raw.execute(null, "INSERT INTO tasks (title, done, created) VALUES ('写致谢', 0, 200)", 0, null)
            // 2 unfiled notes (1 voice-only, 1 text+image)
            raw.execute(null, "INSERT INTO notes (list_id, title, body, created, updated) VALUES (NULL, '', '', 300, 300)", 0, null)
            raw.execute(null, "INSERT INTO attachments (note, path, mime, size) VALUES (1, 'voice.m4a', 'audio/mp4', 120)", 0, null)
            raw.execute(null, "INSERT INTO notes (list_id, title, body, created, updated) VALUES (NULL, '灵感标题', '补充', 400, 400)", 0, null)
            raw.execute(null, "INSERT INTO attachments (note, path, mime, size) VALUES (2, 'sketch.png', 'image/png', 240)", 0, null)
            // 3 active series (daily/weekly/monthly) + 1 deleted series + 1 done task + 5 undone tasks
            val sStart = millisAt(2026, 11, 1, 8, 0, UTC)
            raw.execute(null, "INSERT INTO series (title, note, priority, private, start, frequency, interval, zone, notify) VALUES ('早起', '', 0, 0, $sStart, 1, 1, 'UTC', 0)", 0, null)
            raw.execute(null, "INSERT INTO series (title, note, priority, private, start, frequency, interval, zone, notify) VALUES ('周报', '', 0, 0, $sStart, 2, 1, 'UTC', 0)", 0, null)
            raw.execute(null, "INSERT INTO series (title, note, priority, private, start, frequency, interval, zone, notify) VALUES ('月度盘点', '', 0, 0, $sStart, 3, 1, 'UTC', 0)", 0, null)
            raw.execute(null, "INSERT INTO series (title, note, priority, private, start, frequency, interval, zone, notify, deleted) VALUES ('废弃规则', '', 0, 0, $sStart, 1, 1, 'UTC', 0, 555)", 0, null)
            raw.execute(null, "INSERT INTO tasks (title, done, created, due, series, slot, completed) VALUES ('早起', 1, $sStart, $sStart, 1, 0, ${sStart + 60000})", 0, null)
            for (slot in 1..5) {
                raw.execute(null, "INSERT INTO tasks (title, done, created, due, series, slot) VALUES ('早起', 0, $sStart, ${sStart + slot * DAY_MS}, 1, $slot)", 0, null)
            }
        } finally {
            raw.close()
        }

        useFileDb(dir, "legacy-data.db") { db ->
            assertEquals(4, IdeaActions.countIdeas(db))
            assertEquals(3L, db.yiqi.habitsQueries.countAliveHabits().executeAsOne())

            val tasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            assertEquals(1, tasks.size)
            assertEquals(1L, tasks.single().done)
            assertNull(tasks.single().series)
            assertNull(tasks.single().slot)

            // Trash must be empty (no polluted tombstones on tasks/notes/ideas/habits)
            assertTrue(db.yiqi.ideasQueries.selectAllIdeas().executeAsList().none { it.deleted != 0L })
            assertTrue(db.yiqi.habitsQueries.selectAllHabits().executeAsList().none { it.deleted != 0L })
            assertTrue(db.yiqi.notesQueries.selectAllNotes().executeAsList().none { it.deleted != 0L })
        }
    }

    @Test
    fun T1_G6_03_backupV14FullFourDomainRoundtripOnFileDb() = withTempDir("t1g6-03-") { dir ->
        val srcDir = File(dir, "src").apply { mkdirs() }
        val dstDir = File(dir, "dst").apply { mkdirs() }
        val dstMedia = File(dstDir, "media")
        val wav = createWavBytes(250)
        val png = createPngBytes("v14")
        val settings = buildJsonObject { put("show_title", true); put("theme", "soft") }

        val zipBytes = useFileDb(srcDir) { db ->
            db.yiqi.listsQueries.insertList("工作", 1L, 2L, 2L, "l-w", FIXED_NOW)
            val lId = db.yiqi.listsQueries.selectListIdByUuid("l-w").executeAsOne()

            val iId = IdeaActions.createIdea(
                db,
                "想法音频",
                listOf(IdeaActions.IdeaAttachmentInput("i.wav", "audio/wav", wav.size.toLong(), 250L, NoteUtils.sha256(wav))),
                FIXED_NOW,
                uuid = "i-v14",
            )!!
            assertTrue(iId > 0)

            db.yiqi.tasksQueries.insertOneOff("待办v14", "备注", 3L, 0L, FIXED_NOW, FIXED_NOW + HOUR_MS, null, null, "t-v14", FIXED_NOW)
            val tId = db.yiqi.tasksQueries.selectTaskIdByUuid("t-v14").executeAsOne()
            Reminds.replace(db, tId, listOf(5))
            db.yiqi.subsQueries.insertSub(tId, "子任务1", 1L, 0L)

            db.yiqi.habitsQueries.insertHabit("习惯v14", "", 0L, 1L, 1L, 1L, 1L, 8L, "杯", 540L, 20261125L, 0L, 0L, FIXED_NOW, "h-v14", FIXED_NOW)
            val hId = db.yiqi.habitsQueries.selectHabitIdByUuid("h-v14").executeAsOne()
            db.yiqi.habit_logsQueries.insertLog(hId, "h-v14", 20261125L, 6L, "打卡中", FIXED_NOW, "hl-v14", FIXED_NOW)

            db.yiqi.notesQueries.insertNote(lId, "记事v14", "# 标题", null, FIXED_NOW, FIXED_NOW, "n-v14", FIXED_NOW)
            val nId = db.yiqi.notesQueries.selectNoteIdByUuid("n-v14").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(nId, "n.png", "image/png", png.size.toLong(), 0L, 0L, NoteUtils.sha256(png), "att-n-v14", FIXED_NOW)

            // Tombstone item in Trash
            val delIdea = IdeaActions.createIdea(db, "回收站想法", emptyList(), FIXED_NOW - 1000L, uuid = "i-trash")!!
            IdeaActions.softDeleteIdea(db, delIdea, FIXED_NOW)

            val out = ByteArrayOutputStream()
            Backup.exportTo(out, db, settings) { name ->
                when (name) {
                    "i.wav" -> wav
                    "n.png" -> png
                    else -> null
                }
            }
            out.toByteArray()
        }

        useFileDb(dstDir) { db2 ->
            val res = Backup.importFrom(zipBytes, db2, dstMedia, safety = "pre-import-test.zip")
            assertEquals(1, res.ideas)
            assertEquals(1, res.tasks)
            assertEquals(1, res.habits)
            assertEquals(1, res.notes)
            assertEquals("pre-import-test.zip", res.safety)
            assertEquals("soft", res.settings?.get("theme")?.jsonPrimitive?.content)
        }

        // Reopen destination DB from disk to prove persisted state
        reopenFileDb(dstDir).use { db2 ->
            assertEquals(1, IdeaActions.countIdeas(db2))
            assertEquals(2, db2.yiqi.ideasQueries.selectAllIdeas().executeAsList().size) // 1 alive + 1 tombstone
            assertEquals(6L, db2.yiqi.habit_logsQueries.selectAllLogs().executeAsList().single().count)
            assertEquals(listOf(5), Reminds.load(db2, db2.yiqi.tasksQueries.selectTaskIdByUuid("t-v14").executeAsOne()))
            assertTrue(wav.contentEquals(File(dstMedia, "i.wav").readBytes()))
            assertTrue(png.contentEquals(File(dstMedia, "n.png").readBytes()))
        }
    }

    @Test
    fun T1_G6_04_legacySchema13ZipBackupImportAutoMigrates() = withTempDir("t1g6-04-") { dir ->
        val wav = createWavBytes(300)
        val expectedSha = NoteUtils.sha256(wav)
        val v13Json = """
            {
              "app":"yiqi","format":1,"schema":13,"exported":1800000000000,
              "tables":{
                "lists":[{"_id":1,"name":"随笔","color":1,"icon":0,"grp":"","sort":0,"pin":0,"default_kind":0,"uuid":"l-1","deleted":0,"updated_at":100}],
                "series":[{"_id":1,"title":"晚间复盘","note":"","priority":0,"private":0,"start":1700006400000,"frequency":1,"interval":1,"until_time":null,"zone":"UTC","notify":0,"cursor":1,"list_id":null,"minutes":"0","subs_json":"","uuid":"s-1","deleted":0,"updated_at":100}],
                "tasks":[
                  {"_id":1,"title":"无日期待办","done":0,"created":100,"due":null,"remind":null,"note":"备注","priority":0,"private":0,"series":null,"slot":null,"completed":null,"list_id":null,"end":null,"deleted":0,"uuid":"t-1","updated_at":100},
                  {"_id":2,"title":"晚间复盘","done":1,"created":100,"due":1700006400000,"remind":null,"note":"","priority":0,"private":0,"series":1,"slot":0,"completed":1700010000000,"list_id":null,"end":null,"deleted":0,"uuid":null,"updated_at":0}
                ],
                "notes":[
                  {"_id":1,"list_id":null,"title":"语音灵感","body":"","url":null,"created":100,"updated":100,"deleted":0,"uuid":"n-1","updated_at":100,"body_format":"plain","pin":0}
                ],
                "attachments":[
                  {"_id":1,"note":1,"path":"legacy.wav","mime":"audio/wav","size":${wav.size},"duration":300,"sort":0,"uuid":"att-1","updated_at":100}
                ]
              }
            }
        """.trimIndent()
        val zipBytes = buildZipBackup(v13Json, mapOf("legacy.wav" to wav))
        val mediaDir = File(dir, "media")

        useFileDb(dir) { db ->
            val res = Backup.importFrom(zipBytes, db, mediaDir, safety = "pre-import-v13.zip")
            assertEquals(2, res.ideas)
            assertEquals(1, res.habits)
            assertEquals(1, res.tasks)
            assertEquals(0, res.notes)

            // lists.default_kind=0 normalized to 1
            assertEquals(1L, db.yiqi.listsQueries.selectAllLists().executeAsList().single().default_kind)

            // sha256 backfilled from ZIP media bytes
            val att = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().single()
            assertEquals(expectedSha, att.sha256)
            assertNull(att.note)
            assertNotNull(att.idea)
            assertTrue(wav.contentEquals(File(mediaDir, "legacy.wav").readBytes()))
        }
    }

    @Test
    fun T1_G6_05_autoBackupRolling7RetentionPreservesManualZips() = withTempDir("t1g6-05-") { dir ->
        val backupDir = File(dir, "backups").apply { mkdirs() }
        val manualZip = File(backupDir, "yiqi-backup-manual.zip").apply { writeText("manual-sentinel") }
        val settings = buildJsonObject { put("auto_bak", 1L) }

        useFileDb(dir) { db ->
            IdeaActions.createIdea(db, "自动备份内容", nowMillis = FIXED_NOW)
            var last = 0L
            for (day in 0 until 9) {
                val now = FIXED_NOW + day * DAY_MS
                val created = AutoBackup.runIfDue(
                    backupDir = backupDir,
                    db = db,
                    nowMillis = now,
                    lastBackupMillis = last,
                    maxKeep = AutoBackup.DEFAULT_MAX_KEEP,
                    settings = settings,
                )
                assertNotNull(created)
                last = now
            }

            val autoList = AutoBackup.list(backupDir)
            assertEquals(7, autoList.size)
            assertTrue(manualZip.exists())
            assertEquals("manual-sentinel", manualZip.readText())

            // Latest auto-backup imports cleanly into a fresh DB
            val restoreDir = File(dir, "restore").apply { mkdirs() }
            useFileDb(restoreDir) { db2 ->
                val res = Backup.importFrom(autoList.first().readBytes(), db2, File(restoreDir, "media"))
                assertEquals(1, res.ideas)
                assertEquals(1L, res.settings?.get("auto_bak")?.jsonPrimitive?.longOrNull)
            }
        }
    }
}

private inline fun <T> io.github.wufei.yiqi.db.Db.use(block: (io.github.wufei.yiqi.db.Db) -> T): T =
    try {
        block(this)
    } finally {
        driver.close()
    }
