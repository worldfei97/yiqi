package io.github.wufei.yiqi.backup

import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.memDb
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject

/** 旧版备份协议验收：ZIP 往返、旧 schema 兼容、非法输入拒绝。 */
class BackupTest {

    private val now = 1_800_000_000_000L

    private fun tmpDir(): File =
        File(System.getProperty("java.io.tmpdir"), "yiqi-bak-" + System.nanoTime()).apply { mkdirs() }

    private fun seed(): io.github.wufei.yiqi.db.Db {
        val db = memDb()
        db.yiqi.listsQueries.insertList("Work", 4, 0, 1L, null, 0L)
        val listId = db.yiqi.listsQueries.selectListByName("Work").executeAsOne()._id
        db.yiqi.tasksQueries.insertOneOff("往返任务", "", 2, 1, now, now, null, listId, "uuid-1", now)
        db.yiqi.notesQueries.insertNote(null, "便签", "正文", null, now, now, "uuid-n", now)
        val noteId = db.yiqi.notesQueries.selectAllNotes().executeAsList().single()._id
        db.yiqi.attachmentsQueries.insertAttachment(noteId, "img/photo.png", "image/png", 3, 0, 0)
        return db
    }

    @Test fun `导出导入往返`() {
        val db = seed()
        val media = "PNGDATA-8f3a".toByteArray()
        val settings = buildJsonObject { put("list_color:work", 5) }
        val out = ByteArrayOutputStream()
        Backup.exportTo(out, db, settings) { name -> if (name == "photo.png") media else null }
        val bytes = out.toByteArray()

        val db2 = memDb()
        val mediaDir = tmpDir()
        try {
            val result = Backup.importFrom(bytes, db2, mediaDir, safety = "pre-import.zip")
            assertEquals(1, result.tasks)
            assertEquals(1, result.notes)
            assertEquals("pre-import.zip", result.safety)
            assertEquals(5L, result.settings?.get("list_color:work")?.jsonPrimitive?.longOrNull)

            val t = db2.yiqi.tasksQueries.selectAllTasks().executeAsList().single()
            assertEquals("往返任务", t.title)
            assertEquals("uuid-1", t.uuid)
            assertEquals(2L, t.priority)
            assertEquals(1L, t.list_id) // 备份保留本地 _id，两库一致
            assertEquals(now, t.updated_at)

            assertEquals("image/png", db2.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().single().mime)
            kotlin.test.assertTrue(media.contentEquals(File(mediaDir, "photo.png").readBytes()), "媒体文件字节应一致")
        } finally {
            mediaDir.deleteRecursively()
        }
    }

    @Test fun `加密备份往返错误密码与篡改检测`() {
        val db = seed()
        val media = "PNGDATA-enc".toByteArray()
        val out = ByteArrayOutputStream()
        Backup.exportTo(out, db, password = "意栖-密码-123") { name -> if (name == "photo.png") media else null }
        val bytes = out.toByteArray()
        assertTrue(Backup.isEncrypted(bytes), "应识别为加密备份")
        assertFalse(bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte(), "加密包不应暴露 ZIP 头")

        val db2 = memDb()
        val mediaDir = tmpDir()
        try {
            assertFailsWith<Backup.PasswordRequiredException> {
                Backup.importFrom(bytes, db2, mediaDir)
            }
            assertFailsWith<IllegalArgumentException> {
                Backup.importFrom(bytes, db2, mediaDir, password = "wrong-pass")
            }
            val result = Backup.importFrom(bytes, db2, mediaDir, password = "意栖-密码-123")
            assertEquals(1, result.tasks)
            assertEquals(1, result.notes)
            assertTrue(media.contentEquals(File(mediaDir, "photo.png").readBytes()), "加密包媒体字节应一致")
        } finally {
            mediaDir.deleteRecursively()
        }

        val tampered = bytes.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0x7F).toByte() }
        val tamperDir = tmpDir()
        try {
            assertFailsWith<IllegalArgumentException> {
                Backup.importFrom(tampered, memDb(), tamperDir, password = "意栖-密码-123")
            }
        } finally {
            tamperDir.deleteRecursively()
        }
    }

    @Test fun `旧版备份仍可读（缺新列落默认值并自动归位）`() {
        val db = memDb()
        val legacy = """
            {"app":"yiqi","format":1,"schema":10,"exported":1000,
             "tables":{"tasks":[{"_id":1,"title":"旧任务","done":0,"created":123,"note":"","priority":0,"private":0,"deleted":0}]}}
        """.trimIndent()
        val mediaDir = tmpDir()
        try {
            val result = Backup.importFrom(legacy.toByteArray(), db, mediaDir)
            assertEquals(0, result.tasks)
            assertEquals(1, result.ideas)
            val idea = db.yiqi.ideasQueries.selectAllIdeas().executeAsList().single()
            assertEquals("旧任务", idea.content)
            kotlin.test.assertFalse(idea.uuid.isNullOrBlank())
            kotlin.test.assertTrue(idea.updated_at > 0L)
        } finally {
            mediaDir.deleteRecursively()
        }
    }

    @Test fun `布尔值按一或零进库`() {
        val db = memDb()
        val legacy = """
            {"app":"yiqi","format":1,"schema":10,
             "tables":{"tasks":[{"_id":1,"title":"布", "done": true, "created": 5}]}}
        """.trimIndent()
        val mediaDir = tmpDir()
        try {
            Backup.importFrom(legacy.toByteArray(), db, mediaDir)
            assertEquals(1L, db.yiqi.tasksQueries.selectAllTasks().executeAsList().single().done)
        } finally {
            mediaDir.deleteRecursively()
        }
    }

    @Test fun `非意栖备份拒绝`() {
        val dir = tmpDir()
        try {
            assertFailsWith<IllegalArgumentException> {
                Backup.importFrom("""{"app":"other","format":1}""".toByteArray(), memDb(), dir)
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun `高版本备份拒绝`() {
        val dir = tmpDir()
        try {
            assertFailsWith<IllegalArgumentException> {
                Backup.importFrom("""{"app":"yiqi","format":1,"schema":99,"tables":{"tasks":[]}}""".toByteArray(), memDb(), dir)
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun `缺任务表拒绝`() {
        val dir = tmpDir()
        try {
            assertFailsWith<IllegalArgumentException> {
                Backup.importFrom("""{"app":"yiqi","format":1,"schema":10,"tables":{"lists":[]}}""".toByteArray(), memDb(), dir)
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun `文件名清洗防路径穿越`() {
        assertEquals("a.png", Backup.safeName("img/a.png"))
        assertEquals("a.png", Backup.safeName("a.png"))
        // 取最后一段即化解正反斜杠路径穿越
        assertEquals("a.png", Backup.safeName("../a.png"))
        assertEquals("a.png", Backup.safeName("..\\dir\\a.png"))
        // 允许两端保留的中文、空格、(2) 括号重名后缀
        assertEquals("会议纪要.pdf", Backup.safeName("会议纪要.pdf"))
        assertEquals("屏幕截图 2026-11-19 (2).png", Backup.safeName("media/屏幕截图 2026-11-19 (2).png"))
        assertFailsWith<IllegalArgumentException> { Backup.safeName("") }
        assertFailsWith<IllegalArgumentException> { Backup.safeName("..") }
        assertFailsWith<IllegalArgumentException> { Backup.safeName("../..") }
        assertFailsWith<IllegalArgumentException> { Backup.safeName("bad:name.png") }
        assertFailsWith<IllegalArgumentException> { Backup.safeName("bad\u0000.png") }
    }

    @Test fun `中文与空格括号附件跨端往返并覆盖已有媒体目录`() {
        val db = memDb()
        val unfiledUuid = "7c3a1d9e-4b2f-4c6a-8d5e-1f0a2b3c4d5e"
        db.yiqi.listsQueries.insertList("未分类", 0xFF8E8E93.toInt().toLong(), 0L, 2L, unfiledUuid, now)
        val unfiledId = db.yiqi.listsQueries.selectAllLists().executeAsList().first { it.uuid == unfiledUuid }._id
        db.yiqi.notesQueries.insertNote(unfiledId, "跨端记事", "含中文和重名附件", null, now, now, "uuid-note-cn", now)
        val noteId = db.yiqi.notesQueries.selectAllNotes().executeAsList().single()._id
        val imgName = "屏幕截图 2026-11-19 (2).png"
        val pdfName = "会议纪要.pdf"
        val imgBytes = "PNG-CN-BYTES".toByteArray()
        val pdfBytes = "PDF-CN-BYTES".toByteArray()
        db.yiqi.attachmentsQueries.insertAttachment(noteId, imgName, "image/png", imgBytes.size.toLong(), 0, 0)
        db.yiqi.attachmentsQueries.insertAttachment(noteId, pdfName, "application/pdf", pdfBytes.size.toLong(), 0, 1)

        val out = ByteArrayOutputStream()
        Backup.exportTo(out, db) { name ->
            when (name) {
                imgName -> imgBytes
                pdfName -> pdfBytes
                else -> null
            }
        }

        val db2 = memDb()
        val mediaDir = tmpDir()
        // 预先在目标目录放一个旧文件，验证覆盖恢复路径正常
        File(mediaDir, "old.txt").writeText("stale")
        try {
            val res = Backup.importFrom(out.toByteArray(), db2, mediaDir)
            assertEquals(0, res.tasks)
            assertEquals(1, res.notes)
            val atts = db2.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
            assertEquals(listOf(imgName, pdfName), atts.map { it.path })
            kotlin.test.assertTrue(imgBytes.contentEquals(File(mediaDir, imgName).readBytes()))
            kotlin.test.assertTrue(pdfBytes.contentEquals(File(mediaDir, pdfName).readBytes()))
        } finally {
            mediaDir.deleteRecursively()
        }
    }

    @Test fun `v14四域完整备份导出导入往返（含想法、习惯、打卡与sha256）`() {
        val db = memDb()
        db.yiqi.ideasQueries.insertIdea("想法随记\n附语音", now, "idea-u1", now)
        val ideaId = db.yiqi.ideasQueries.selectIdeaIdByUuid("idea-u1").executeAsOne()
        val audioBytes = "M4A-AUDIO-DATA".toByteArray()
        val expectedSha = io.github.wufei.yiqi.notes.NoteUtils.sha256(audioBytes)
        db.yiqi.attachmentsQueries.insertIdeaAttachment(
            idea = ideaId,
            path = "voice.m4a",
            mime = "audio/mp4",
            size = audioBytes.size.toLong(),
            duration = 3200L,
            sort = 0L,
            sha256 = "",
            uuid = "att-idea-u1",
            updated_at = now,
        )

        db.yiqi.habitsQueries.insertHabit(
            title = "喝水",
            description = "每天8杯",
            icon = 1L,
            color = 0xFF4778E8L,
            period_tag = 1L,
            freq_type = 1L,
            freq_value = 1L,
            target_count = 8L,
            unit = "杯",
            remind_time = 9 * 60L,
            start_date = 20261101L,
            archived = 0L,
            sort = 0L,
            created = now,
            uuid = "hab-u1",
            updated_at = now,
        )
        val habitId = db.yiqi.habitsQueries.selectHabitIdByUuid("hab-u1").executeAsOne()
        db.yiqi.habit_logsQueries.insertLog(habitId, "hab-u1", 20261125L, 5L, "下午继续", now, "hlog-u1", now)

        db.yiqi.tasksQueries.insertOneOff("固定待办", "", 2L, 0L, now, now + 3600_000L, null, null, "task-u1", now)
        val taskId = db.yiqi.tasksQueries.selectTaskIdByUuid("task-u1").executeAsOne()
        db.yiqi.remindersQueries.insertReminderFull(taskId, 15L, null, 123L, "rem-del-u1", now)

        val out = ByteArrayOutputStream()
        Backup.exportTo(out, db) { name -> if (name == "voice.m4a") audioBytes else null }

        val db2 = memDb()
        val mediaDir = tmpDir()
        try {
            val res = Backup.importFrom(out.toByteArray(), db2, mediaDir)
            assertEquals(1, res.ideas)
            assertEquals(1, res.habits)
            assertEquals(1, res.tasks)
            assertEquals(0, res.notes)

            val restoredIdea = db2.yiqi.ideasQueries.selectAliveIdeas().executeAsList().single()
            assertEquals("idea-u1", restoredIdea.uuid)
            val restoredAtt = db2.yiqi.attachmentsQueries.selectForIdea(restoredIdea._id).executeAsList().single()
            assertEquals("voice.m4a", restoredAtt.path)
            assertEquals(expectedSha, restoredAtt.sha256)
            assertNull(restoredAtt.note)

            val restoredHabit = db2.yiqi.habitsQueries.selectAliveHabits().executeAsList().single()
            assertEquals("喝水", restoredHabit.title)
            assertEquals(8L, restoredHabit.target_count)
            val restoredLog = db2.yiqi.habit_logsQueries.selectLogsForHabit(restoredHabit._id).executeAsList().single()
            assertEquals(5L, restoredLog.count)
            assertEquals("下午继续", restoredLog.memo)

            val restoredRem = db2.yiqi.remindersQueries.selectAllReminders().executeAsList().single()
            assertEquals(123L, restoredRem.deleted)
        } finally {
            mediaDir.deleteRecursively()
        }
    }

    @Test fun `schema13旧备份导入自动归位四域并保留附件与已完成历史`() {
        val db = memDb()
        val v13 = """
            {
              "app":"yiqi","format":1,"schema":13,"exported":1800000000000,
              "tables":{
                "lists":[{"_id":1,"name":"工作","color":1,"icon":0,"grp":"","sort":0,"pin":0,"default_kind":1,"uuid":"list-1","deleted":0,"updated_at":100}],
                "series":[{"_id":1,"title":"早起","note":"喝水","priority":0,"private":0,"start":1700006400000,"frequency":1,"interval":1,"until_time":null,"zone":"UTC","notify":0,"cursor":1,"list_id":null,"minutes":"0","subs_json":"","uuid":"ser-1","deleted":0,"updated_at":100}],
                "tasks":[
                  {"_id":1,"title":"无日期待办","done":0,"created":100,"due":null,"remind":null,"note":"备注","priority":0,"private":0,"series":null,"slot":null,"completed":null,"list_id":null,"end":null,"deleted":0,"uuid":"t-undated","updated_at":100},
                  {"_id":2,"title":"未完成重复实例","done":0,"created":100,"due":1700092800000,"remind":null,"note":"","priority":0,"private":0,"series":1,"slot":1,"completed":null,"list_id":null,"end":null,"deleted":0,"uuid":null,"updated_at":0},
                  {"_id":3,"title":"早起","done":1,"created":100,"due":1700006400000,"remind":null,"note":"","priority":0,"private":0,"series":1,"slot":0,"completed":1700010000000,"list_id":null,"end":null,"deleted":0,"uuid":null,"updated_at":0}
                ],
                "notes":[
                  {"_id":1,"list_id":null,"title":"闪念语音","body":"","url":null,"created":100,"updated":100,"deleted":0,"uuid":"n-unfiled","updated_at":100,"body_format":"plain","pin":0},
                  {"_id":2,"list_id":1,"title":"工作笔记","body":"正文","url":null,"created":100,"updated":100,"deleted":0,"uuid":"n-filed","updated_at":100,"body_format":"markdown","pin":0}
                ],
                "attachments":[
                  {"_id":1,"note":1,"path":"voice.m4a","mime":"audio/mp4","size":12,"duration":1000,"sort":0,"uuid":"att-1","updated_at":100}
                ]
              }
            }
        """.trimIndent()
        val mediaDir = tmpDir()
        try {
            val res = Backup.importFrom(v13.toByteArray(), db, mediaDir)
            assertEquals(2, res.ideas)
            assertEquals(1, res.habits)
            assertEquals(1, res.tasks) // 仅剩已完成的历史实例
            assertEquals(1, res.notes) // 仅剩已归清单的记事

            val doneHistory = db.yiqi.tasksQueries.selectAllTasks().executeAsList().single()
            assertEquals(1L, doneHistory.done)
            assertNull(doneHistory.series)
            assertNull(doneHistory.slot)
            kotlin.test.assertFalse(doneHistory.uuid.isNullOrBlank())

            val migratedAtt = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().single()
            assertNull(migratedAtt.note)
            kotlin.test.assertNotNull(migratedAtt.idea)
        } finally {
            mediaDir.deleteRecursively()
        }
    }

    @Test fun `schema14空白uuid导入时自动补全且非JSON损坏输入抛出清晰中文错误`() {
        val db = memDb()
        val v14BlankUuid = """
            {
              "app":"yiqi","format":1,"schema":14,"exported":1800000000000,
              "tables":{
                "ideas":[{"_id":1,"content":"无uuid想法","created":100,"deleted":0,"uuid":"","updated_at":0}],
                "tasks":[]
              }
            }
        """.trimIndent()
        val mediaDir = tmpDir()
        try {
            val res = Backup.importFrom(v14BlankUuid.toByteArray(), db, mediaDir)
            assertEquals(1, res.ideas)
            val idea = db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().single()
            kotlin.test.assertFalse(idea.uuid.isNullOrBlank(), "schema=14 blank uuid should be backfilled on import")
            kotlin.test.assertTrue(idea.updated_at > 0L)

            val corruptErr = assertFailsWith<IllegalArgumentException> {
                Backup.importFrom("corrupt-not-a-zip-or-json".toByteArray(), db, mediaDir)
            }
            assertEquals("备份文件格式无效", corruptErr.message)
        } finally {
            mediaDir.deleteRecursively()
        }
    }

    @Test fun `v15项目三层数据ZIP往返（项目-主任务-子任务含待排期与排序）`() {
        val db = memDb()
        try {
            db.yiqi.projectsQueries.insertProject(
                title = "装修", description = "三室两厅", color = 0xFF3FAE7AL, icon = 7L,
                target_date = 20261231L, status = 0L, pin = 1L, sort = 0L,
                created = now, uuid = "pj-round", updated_at = now,
            )
            val pid = db.yiqi.projectsQueries.selectProjectIdByUuid("pj-round").executeAsOne()

            // 待排期主任务
            db.yiqi.tasksQueries.insertProjectTask("选瓷砖", "浅色系", 0L, now, null, null, pid, 0L, "pt-round-1", now)
            // 已排期主任务 + 子任务
            db.yiqi.tasksQueries.insertProjectTask("约师傅", "", 2L, now, now + 86_400_000L, null, pid, 1L, "pt-round-2", now)
            val scheduledId = db.yiqi.tasksQueries.selectTaskIdByUuid("pt-round-2").executeAsOne()
            db.yiqi.subsQueries.insertSubFull(scheduledId, "水电验收", 1L, 0L, 0L, "sub-round-a", now)
            db.yiqi.subsQueries.insertSubFull(scheduledId, "防水闭水", 0L, 1L, 0L, "sub-round-b", now)

            val out = ByteArrayOutputStream()
            Backup.exportTo(out, db)

            val db2 = memDb()
            val mediaDir = tmpDir()
            try {
                val res = Backup.importFrom(out.toByteArray(), db2, mediaDir)
                assertEquals(1, res.projects)
                assertEquals(2, res.tasks)

                val restoredProject = db2.yiqi.projectsQueries.selectAliveProjects().executeAsList().single()
                assertEquals("装修", restoredProject.title)
                assertEquals(1L, restoredProject.pin)
                assertEquals(20261231L, restoredProject.target_date)

                val restoredTasks = db2.yiqi.tasksQueries.selectTasksByProject(restoredProject._id).executeAsList()
                assertEquals(2, restoredTasks.size)
                val unscheduled = restoredTasks.first { it.uuid == "pt-round-1" }
                assertEquals(0L, unscheduled.sort)
                assertNull(unscheduled.due, "待排期主任务 due 应保持 NULL")
                val scheduled = restoredTasks.first { it.uuid == "pt-round-2" }
                assertEquals(now + 86_400_000L, scheduled.due)

                val subs = db2.yiqi.subsQueries.selectForTask(scheduled._id).executeAsList()
                assertEquals(listOf("水电验收" to 1L, "防水闭水" to 0L), subs.map { it.title to it.done })

                // Phase 5.3 进度口径双端一致：两条有效主任务均未完成 → 项目总进度 0，子任务进度 1/2
                val summary = ProjectMath.summarizeProject(
                    restoredProject, restoredTasks,
                    db2.yiqi.subsQueries.selectAllSubs().executeAsList().filter { it.deleted == 0L }.groupBy { it.task },
                    kotlinx.datetime.TimeZone.UTC, now,
                )
                assertEquals(0f, summary.progress)
                assertEquals(0.5f, summary.subtaskProgress)
            } finally {
                mediaDir.deleteRecursively()
                db2.driver.close()
            }
        } finally {
            db.driver.close()
        }
    }

    @Test fun `v14旧备份向下兼容-缺projects表与tasks项目列时安全落默认值`() {
        val db = memDb()
        // 模拟 v14 备份：tasks 行没有 project_id / sort，tables 里没有 projects
        val v14 = """
            {
              "app":"yiqi","format":1,"schema":14,"exported":1800000000000,
              "tables":{
                "tasks":[{"_id":1,"title":"旧普通待办","done":0,"created":100,"due":200,"remind":null,"note":"","priority":0,"private":0,"series":null,"slot":null,"completed":null,"list_id":null,"end":null,"deleted":0,"uuid":"t-v14","updated_at":100}]
              }
            }
        """.trimIndent()
        val mediaDir = tmpDir()
        try {
            val res = Backup.importFrom(v14.toByteArray(), db, mediaDir)
            assertEquals(1, res.tasks)
            assertEquals(0, res.projects)
            val t = db.yiqi.tasksQueries.selectAllTasks().executeAsList().single()
            assertEquals("旧普通待办", t.title)
            assertNull(t.project_id, "旧备份缺列应落默认 NULL")
            assertEquals(0L, t.sort)
        } finally {
            mediaDir.deleteRecursively()
        }
    }

    private data class BackupProjection(
        val projects: Map<String, String>,
        val tasks: Map<String, String>,
        val subs: Map<String, String>,
        val reminders: Map<String, String>,
    )

    private fun projectSnapshot(db: Db): BackupProjection {
        val projects = db.yiqi.projectsQueries.selectAllProjects().executeAsList()
        val projectUuidById = projects.associate { it._id to (it.uuid ?: "") }
        val tasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
        val taskUuidById = tasks.associate { it._id to (it.uuid ?: "") }
        val subs = db.yiqi.subsQueries.selectAllSubs().executeAsList()
        val subUuidById = subs.associate { it._id to (it.uuid ?: "") }
        return BackupProjection(
            projects = projects.associate { p ->
                (p.uuid ?: "") to listOf(
                    p.title, p.description, p.color, p.icon, p.target_date, p.status, p.pin, p.sort,
                    p.created, p.deleted, p.updated_at,
                ).joinToString("|")
            },
            tasks = tasks.associate { t ->
                (t.uuid ?: "") to listOf(
                    t.title, t.done, t.created, t.due, t.end, t.note, t.priority, t.completed,
                    t.list_id, t.project_id?.let { projectUuidById[it] }, t.sort, t.deleted, t.updated_at,
                ).joinToString("|")
            },
            subs = subs.associate { s ->
                (s.uuid ?: "") to listOf(
                    taskUuidById[s.task], s.parent_id?.let { subUuidById[it] }, s.title, s.done,
                    s.priority, s.sort, s.deleted, s.updated_at,
                ).joinToString("|")
            },
            reminders = db.yiqi.remindersQueries.selectAllReminders().executeAsList().associate { r ->
                (r.uuid ?: "") to listOf(
                    taskUuidById[r.task], r.minutes, r.snooze, r.deleted, r.updated_at,
                ).joinToString("|")
            },
        )
    }

    @Test fun `v16多项目ZIP往返-项目UUID任务归属多级子任务优先级与提醒完全一致`() {
        val db = memDb()
        try {
            val projectIds = ArrayList<Long>()
            for (i in 1..5) {
                val pid = ProjectActions.createProject(
                    db,
                    title = "备份项目$i",
                    description = "项目描述$i",
                    color = 0xFF100000L + i,
                    icon = i.toLong(),
                    targetDate = 20261231L + i,
                    pin = if (i == 1) 1L else 0L,
                    nowMillis = now + i,
                )!!
                projectIds += pid
                val scheduled = ProjectActions.addMainTask(
                    db, pid, "已排期任务$i", note = "备注$i", priority = (i % 3).toLong(),
                    due = now + i * 86_400_000L, end = now + i * 86_400_000L + 1_800_000L,
                    nowMillis = now + 100 + i,
                )!!
                val unscheduled = ProjectActions.addMainTask(
                    db, pid, "待规划任务$i", priority = 1L, nowMillis = now + 200 + i,
                )!!
                Reminds.replace(db, scheduled, listOf(5, 30 + i), now + 300 + i)
                val level1 = ProjectActions.addSubtask(
                    db, scheduled, "一级子任务$i", nowMillis = now + 400 + i, priority = 2L,
                )!!
                ProjectActions.addSubtask(
                    db, scheduled, "二级子任务$i", nowMillis = now + 500 + i, parentId = level1, priority = 3L,
                )
                ProjectActions.addSubtask(db, unscheduled, "待规划子任务$i", nowMillis = now + 600 + i)
            }

            // 提升项目1中带下级子树的子任务为独立待办
            val p1Scheduled = db.yiqi.tasksQueries.selectTasksByProject(projectIds[0]).executeAsList()
                .first { it.uuid?.startsWith("noop") != true && it.title == "已排期任务1" }
            val rootSub = db.yiqi.subsQueries.selectForTask(p1Scheduled._id).executeAsList()
                .first { it.title == "一级子任务1" }
            val promoted = ProjectActions.promoteSubtaskToTask(
                db, rootSub._id, due = now + 900_000L, end = now + 1_800_000L,
                reminders = listOf(10, 60), nowMillis = now + 10_000,
            )!!
            // 让三级树更深一层，覆盖多级 parent_id 往返
            val child = db.yiqi.subsQueries.selectForTask(promoted.newTaskId).executeAsList()
                .first { it.parent_id == null }
            ProjectActions.addSubtask(
                db, promoted.newTaskId, "三级深层子任务", nowMillis = now + 11_000, parentId = child._id, priority = 2L,
            )

            // 跨项目移动一条任务，覆盖项目归属与 sort
            val movedTask = db.yiqi.tasksQueries.selectTasksByProject(projectIds[1]).executeAsList()
                .first { it.due != null }
            ProjectActions.moveTasksToProject(db, listOf(movedTask._id), projectIds[3], now + 12_000)

            // 无项目普通待办与带提醒
            db.yiqi.tasksQueries.insertOneOff(
                "普通待办", "普通备注", 1L, 0L, now + 13_000, now + 86_400_000L, null, null,
                "backup-plain-task", now + 13_000,
            )
            val plainId = db.yiqi.tasksQueries.selectTaskIdByUuid("backup-plain-task").executeAsOne()
            Reminds.replace(db, plainId, listOf(1440), now + 14_000)
            ProjectActions.addSubtask(db, plainId, "普通待办子任务", nowMillis = now + 15_000)

            val before = projectSnapshot(db)
            assertTrue(before.projects.size >= 5)
            assertTrue(before.subs.values.any { it.contains("三级深层子任务") })

            val out = ByteArrayOutputStream()
            Backup.exportTo(out, db)

            val db2 = memDb()
            val mediaDir = tmpDir()
            try {
                val res = Backup.importFrom(out.toByteArray(), db2, mediaDir)
                val aliveProjects = db.yiqi.projectsQueries.selectAliveProjects().executeAsList().size
                assertEquals(aliveProjects, res.projects)
                assertTrue(res.projects >= 5)
                val after = projectSnapshot(db2)
                assertEquals(before.projects, after.projects, "项目 UUID 与全部字段应一致")
                assertEquals(before.tasks, after.tasks, "任务归属/日期/优先级/完成态/UUID 应一致")
                assertEquals(before.subs, after.subs, "多级 parent_id/priority/UUID 应一致")
                assertEquals(before.reminders, after.reminders, "提醒与墓碑应一致")
            } finally {
                mediaDir.deleteRecursively()
                db2.driver.close()
            }
        } finally {
            db.driver.close()
        }
    }
}
