package io.github.wufei.yiqi.sync

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.e2e.E2ETestSupport
import io.github.wufei.yiqi.notes.IdeaActions
import io.github.wufei.yiqi.notes.NoteUtils
import io.github.wufei.yiqi.server.ServerConfig
import io.github.wufei.yiqi.server.YiqiServer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * SyncEngine 与仓库内 :server 的真实 HTTP 集成测试：
 * 注册/登录、增量推拉、LWW 冲突、习惯打卡 MAX(count) 幂等、媒体 SHA-256 双向、首次同步本地备份。
 */
class SyncEngineTest {

    private data class Device(
        val engine: SyncEngine,
        val db: Db,
        val mediaDir: File,
    )

    private fun openDevice(
        root: File,
        name: String,
        deviceId: String,
        now: Long,
        clock: () -> Long = System::currentTimeMillis,
    ): Device {
        val dir = File(root, name).apply { mkdirs() }
        val media = File(dir, "media").apply { mkdirs() }
        val driver = JdbcSqliteDriver("jdbc:sqlite:" + File(dir, "yiqi.db").absolutePath)
        val db = SchemaMigrations.openAndMigrate(driver, now)
        val engine = SyncEngine(
            db = db,
            mediaDir = media,
            stateDir = File(dir, "sync").apply { mkdirs() },
            deviceId = deviceId,
            deviceName = name,
            clock = clock,
        )
        return Device(engine, db, media)
    }

    @Test
    fun endToEndAccountSyncAcrossTwoDevices() {
        val root = Files.createTempDirectory("yiqi-sync-test-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_764_000_000_000L
        val deviceA = openDevice(root, "device-a", "dev-a", now)
        val deviceB = openDevice(root, "device-b", "dev-b", now)
        try {
            // ---- 设备 A：离线创建四域数据 + 媒体 ----
            val listId = deviceA.db.yiqi.listsQueries.let { q ->
                q.insertList("笔记", 0xFF00FF00L, 0L, 2L, "list-1", now)
                q.selectListIdByUuid("list-1").executeAsOne()
            }
            IdeaActions.createIdea(deviceA.db, "跨端想法：买咖啡豆", nowMillis = now)
            deviceA.db.yiqi.tasksQueries.insertOneOff(
                "跨端待办", "备注", 1L, 0L, now, now + 3_600_000L, null, null, "task-1", now,
            )
            deviceA.db.yiqi.habitsQueries.insertHabit(
                "喝水", "每天八杯", 0L, 0xFF2196F3L, 0L, 1L, 1L, 8L, "杯", null,
                20261125L, 0L, 0L, now, "habit-1", now,
            )
            val habitIdA = deviceA.db.yiqi.habitsQueries.selectHabitIdByUuid("habit-1").executeAsOne()
            deviceA.db.yiqi.habit_logsQueries.insertLog(habitIdA, "habit-1", 20261125L, 2L, "", now, "log-a", now)

            deviceA.db.yiqi.notesQueries.insertNote(
                listId, "跨端记事", "**Markdown** 正文", null, now, now, "note-1", now,
            )
            val noteIdA = deviceA.db.yiqi.notesQueries.selectNoteIdByUuid("note-1").executeAsOne()
            val voice = E2ETestSupport.createWavBytes(200)
            File(deviceA.mediaDir, "voice.wav").writeBytes(voice)
            val sha = NoteUtils.sha256(voice)
            deviceA.db.yiqi.attachmentsQueries.insertNoteAttachment(
                noteIdA, "voice.wav", "audio/wav", voice.size.toLong(), 200L, 0L, sha, "att-1", now,
            )

            // ---- 注册并首次同步：自动生成 pre-sync 备份 ----
            val sessionA = deviceA.engine.register(baseUrl, "user@example.com", "secret123")
            assertEquals("user@example.com", sessionA.email)
            val expectedPush = deviceA.engine.pendingPushCount()
            val first = deviceA.engine.syncNow(preSyncBackupDir = File(root, "backups"))
            assertEquals(expectedPush, first.pushed)
            assertEquals(0, deviceA.engine.pendingPushCount())
            assertNotNull(first.preSyncBackup, "首次同步应生成 pre-sync 备份")
            assertTrue(File(first.preSyncBackup!!).isFile)
            assertTrue(first.pushed >= 7, "四域实体与附件应全部推送，实际 ${first.pushed}")

            // ---- 设备 B：更换设备登录，全量拉取 ----
            deviceB.engine.login(baseUrl, "user@example.com", "secret123")
            val second = deviceB.engine.syncNow()
            assertNull(second.preSyncBackup, "空设备首次同步无需备份")
            assertEquals(1, deviceB.db.yiqi.ideasQueries.selectAllIdeas().executeAsList().size)
            assertEquals(1, deviceB.db.yiqi.tasksQueries.selectAllTasks().executeAsList().size)
            assertEquals(1, deviceB.db.yiqi.habitsQueries.selectAllHabits().executeAsList().size)
            assertEquals(1, deviceB.db.yiqi.habit_logsQueries.selectAllLogs().executeAsList().size)
            assertEquals(1, deviceB.db.yiqi.notesQueries.selectAllNotes().executeAsList().size)

            // 媒体按 SHA-256 下载并离线可播
            val downloaded = File(deviceB.mediaDir, "voice.wav")
            assertTrue(downloaded.isFile, "媒体文件应下载到设备 B")
            assertEquals(sha, NoteUtils.sha256(downloaded))
            assertEquals(1, second.downloadedMedia)

            // ---- LWW：两端改同一条想法，时间更晚者胜出 ----
            val ideaA = deviceA.db.yiqi.ideasQueries.selectAllIdeas().executeAsList().single()
            val ideaB = deviceB.db.yiqi.ideasQueries.selectAllIdeas().executeAsList().single()
            deviceA.db.yiqi.ideasQueries.updateIdea("A 的修改", now + 100, ideaA._id)
            deviceB.db.yiqi.ideasQueries.updateIdea("B 的修改（更晚）", now + 200, ideaB._id)
            deviceA.engine.syncNow(includeMedia = false)
            deviceB.engine.syncNow(includeMedia = false)
            deviceA.engine.syncNow(includeMedia = false)
            assertEquals(
                "B 的修改（更晚）",
                deviceA.db.yiqi.ideasQueries.selectAllIdeas().executeAsList().single().content,
            )

            // ---- 习惯打卡：同日不同 uuid，服务端 MAX(count) 幂等 ----
            val habitB = deviceB.db.yiqi.habitsQueries.selectAllHabits().executeAsList().single()
            deviceA.db.yiqi.habit_logsQueries.insertLog(
                deviceA.db.yiqi.habitsQueries.selectHabitIdByUuid("habit-1").executeAsOne(),
                "habit-1", 20261126L, 5L, "A", now + 300, "log-a2", now + 300,
            )
            deviceB.db.yiqi.habit_logsQueries.insertLog(habitB._id, "habit-1", 20261126L, 3L, "B", now + 300, "log-b2", now + 300)

            deviceA.engine.syncNow(includeMedia = false)
            deviceB.engine.syncNow(includeMedia = false)
            deviceA.engine.syncNow(includeMedia = false)

            val logsA = deviceA.db.yiqi.habit_logsQueries.selectAllLogs().executeAsList()
                .filter { it.log_date == 20261126L }
            val logsB = deviceB.db.yiqi.habit_logsQueries.selectAllLogs().executeAsList()
                .filter { it.log_date == 20261126L }
            assertEquals(1, logsA.size, "同一习惯同一天只保留一条聚合记录")
            assertEquals(1, logsB.size, "同一习惯同一天只保留一条聚合记录")
            assertEquals(5L, logsA.single().count)
            assertEquals(5L, logsB.single().count)

            // ---- 软删墓碑：B 删除记事，A 拉取后同步删除 ----
            val noteB = deviceB.db.yiqi.notesQueries.selectAllNotes().executeAsList().single()
            deviceB.db.yiqi.notesQueries.softDeleteNote(now + 400, now + 400, noteB._id)
            deviceB.engine.syncNow(includeMedia = false)
            deviceA.engine.syncNow(includeMedia = false)
            assertTrue(deviceA.db.yiqi.notesQueries.selectAllNotes().executeAsList().single().deleted > 0L)

            // ---- 设备管理：在线设备列表可见两台，注销后 B 的令牌立即失效 ----
            val devices = deviceA.engine.listDevices()
            assertEquals(2, devices.size)
            assertTrue(devices.any { it.current && it.deviceId == "dev-a" })
            deviceA.engine.revokeDevice("dev-b")
            val failure = runCatching { deviceB.engine.listDevices() }.exceptionOrNull()
            assertNotNull(failure)
            assertTrue(failure is SyncException)
        } finally {
            runCatching { deviceA.db.driver.close() }
            runCatching { deviceB.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    @Test
    fun offlineRetryKeepsCursorAndLocalData() {
        val root = Files.createTempDirectory("yiqi-sync-offline-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_764_100_000_000L
        val device = openDevice(root, "device-a", "dev-a", now)
        try {
            IdeaActions.createIdea(device.db, "离线也能用", nowMillis = now)
            device.engine.register(baseUrl, "offline@example.com", "secret123")
            device.engine.syncNow(includeMedia = false)
            val seq = device.engine.currentState().lastPulledSeq

            // 本地继续写入，同步失败不应丢本地数据或破坏游标
            IdeaActions.createIdea(device.db, "同步失败时新增的想法", nowMillis = now + 500)
            server.stop()
            val failure = runCatching { device.engine.syncNow(includeMedia = false) }.exceptionOrNull()
            assertNotNull(failure)
            assertEquals(seq, device.engine.currentState().lastPulledSeq)
            assertEquals(2, device.db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().size)

            // 服务恢复后重试（模拟离线队列重试）
            val restarted = YiqiServer(
                ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
            ).start()
            try {
                // 端口变化后需要重新指向新地址；令牌签名密钥持久化在 dataDir，可直接复用
                val newUrl = "http://127.0.0.1:${restarted.port}"
                device.engine.logout()
                // logout 清空会话，重新登录（保留本地数据与游标）
                device.engine.login(newUrl, "offline@example.com", "secret123")
                device.engine.syncNow(includeMedia = false)
            } finally {
                runCatching { restarted.stop() }
            }
            assertEquals(2, device.db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().size)
        } finally {
            runCatching { device.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    @Test
    fun mediaHashRetryAndRejectedRowsAreNotLost() {
        val root = Files.createTempDirectory("yiqi-sync-media-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_764_200_000_000L
        val a = openDevice(root, "a", "dev-a", now)
        val b = openDevice(root, "b", "dev-b", now)
        try {
            a.db.yiqi.listsQueries.insertList("未分类", 0L, 0L, 2L, "list-x", now)
            val listA = a.db.yiqi.listsQueries.selectListIdByUuid("list-x").executeAsOne()
            a.db.yiqi.notesQueries.insertNote(listA, "图片", "![图](media/pic.png)", null, now, now, "note-pic", now)
            val noteA = a.db.yiqi.notesQueries.selectNoteIdByUuid("note-pic").executeAsOne()
            val png = E2ETestSupport.createPngBytes("sync-png")
            File(a.mediaDir, "pic.png").writeBytes(png)
            val sha = NoteUtils.sha256(png)
            // 故意不写 sha256：首次同步前应自动补算并推送
            a.db.yiqi.attachmentsQueries.insertNoteAttachment(noteA, "pic.png", "image/png", png.size.toLong(), 0L, 0L, "", "att-pic", now)

            a.engine.register(baseUrl, "media@example.com", "secret123")
            val resA = a.engine.syncNow()
            assertEquals(1, resA.uploadedMedia)
            assertEquals(sha, a.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().single().sha256)

            b.engine.login(baseUrl, "media@example.com", "secret123")
            val resB = b.engine.syncNow()
            assertEquals(1, resB.downloadedMedia)
            assertTrue(File(b.mediaDir, "pic.png").isFile)
            assertEquals(sha, NoteUtils.sha256(File(b.mediaDir, "pic.png")))
        } finally {
            runCatching { a.db.driver.close() }
            runCatching { b.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    @Test
    fun expiredAccessToken401TriggersRefreshAndRetriesSync() {
        val root = Files.createTempDirectory("yiqi-sync-401-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val t0 = 1_764_300_000_000L
        val serverNow = AtomicLong(t0)
        val clientNow = AtomicLong(t0)
        val server = YiqiServer(
            ServerConfig(
                host = "127.0.0.1",
                port = 0,
                dataDir = serverData.toPath(),
                accessTtlMs = 120_000L,
                clock = { serverNow.get() },
            ),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val deviceA = openDevice(root, "device-a", "dev-a", t0, clock = { clientNow.get() })
        val deviceB = openDevice(root, "device-b", "dev-b", t0, clock = { clientNow.get() })
        try {
            val beforeSession = deviceA.engine.register(baseUrl, "refresh401@example.com", "secret123")
            assertEquals(t0 + 120_000L, beforeSession.expiresAt)

            deviceB.engine.login(baseUrl, "refresh401@example.com", "secret123")
            IdeaActions.createIdea(deviceB.db, "Token过期后拉取的想法", nowMillis = t0)
            deviceB.engine.syncNow(includeMedia = false)

            // 仅推进服务端时钟使 access_token 过期，而客户端时钟仍在 t0（expiresAt - clock == 120s >= 60s），
            // 从而绕过 ensureFreshToken() 主动续期，精准触发 401 -> /api/v1/auth/refresh -> 重试链路。
            serverNow.set(t0 + 130_000L)

            val resA = deviceA.engine.syncNow(includeMedia = false)
            assertEquals(1, resA.pulled)
            assertEquals(
                "Token过期后拉取的想法",
                deviceA.db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().single().content,
            )

            val afterSession = deviceA.engine.currentSession()
            assertNotNull(afterSession)
            assertNotEquals(beforeSession.accessToken, afterSession.accessToken)
            assertNotEquals(beforeSession.refreshToken, afterSession.refreshToken)
            assertTrue(afterSession.expiresAt > beforeSession.expiresAt)
        } finally {
            runCatching { deviceA.db.driver.close() }
            runCatching { deviceB.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    @Test
    fun deletedListFallsBackToUnfiledListForPulledAndLocalNotes() {
        val root = Files.createTempDirectory("yiqi-sync-deleted-list-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_764_400_000_000L
        val clockA = AtomicLong(now + 500L)
        val clockB = AtomicLong(now + 500L)
        val deviceA = openDevice(root, "device-a", "dev-a", now, clock = { clockA.get() })
        val deviceB = openDevice(root, "device-b", "dev-b", now, clock = { clockB.get() })
        try {
            // Part A: A 创建清单 list-x 与记事 note-1，随后软删 list-x 而不迁移 note-1；
            // 全新设备 B（未预置 UNFILED_LIST_UUID）拉取后，应自动创建/落入未分类清单。
            deviceA.db.yiqi.listsQueries.insertList("临时清单", 0xFF112233L, 0L, 2L, "list-x", now)
            val listXId = deviceA.db.yiqi.listsQueries.selectListIdByUuid("list-x").executeAsOne()
            deviceA.db.yiqi.notesQueries.insertNote(listXId, "孤儿记事", "正文", null, now, now, "note-1", now)
            deviceA.db.yiqi.listsQueries.tombstoneList(now + 100L, now + 100L, listXId)

            deviceA.engine.register(baseUrl, "lists@example.com", "secret123")
            deviceA.engine.syncNow(includeMedia = false)

            deviceB.engine.login(baseUrl, "lists@example.com", "secret123")
            deviceB.engine.syncNow(includeMedia = false)

            val unfiledB = deviceB.db.yiqi.listsQueries.selectAllLists().executeAsList()
                .firstOrNull { it.uuid == SchemaMigrations.UNFILED_LIST_UUID }
            assertNotNull(unfiledB, "拉取指向已删清单的记事时应自动创建 UNFILED_LIST_UUID")
            assertEquals(0L, unfiledB.deleted)
            val note1B = deviceB.db.yiqi.notesQueries.selectAllNotes().executeAsList()
                .single { it.uuid == "note-1" }
            assertEquals(unfiledB._id, note1B.list_id)

            // Part B: 两端共享 list-y；A 离线/同步新增 note-local 挂在 list-y；
            // B 软删 list-y 并同步；A 拉取 list-y 墓碑后应自动将本地活记事迁入 UNFILED_LIST_UUID 并上行，无死循环。
            clockA.set(now + 600L)
            clockB.set(now + 600L)
            deviceA.db.yiqi.listsQueries.insertList("共享清单", 0xFF445566L, 0L, 2L, "list-y", now + 200L)
            val listYIdA = deviceA.db.yiqi.listsQueries.selectListIdByUuid("list-y").executeAsOne()
            deviceA.db.yiqi.notesQueries.insertNote(listYIdA, "本地记事", "内容", null, now + 250L, now + 250L, "note-local", now + 250L)
            deviceA.engine.syncNow(includeMedia = false)
            deviceB.engine.syncNow(includeMedia = false)

            val listYIdB = deviceB.db.yiqi.listsQueries.selectListIdByUuid("list-y").executeAsOne()
            deviceB.db.yiqi.listsQueries.tombstoneList(now + 400L, now + 400L, listYIdB)
            deviceB.engine.syncNow(includeMedia = false)

            clockA.set(now + 700L)
            val resA = deviceA.engine.syncNow(includeMedia = false)
            assertTrue(resA.pushed >= 1, "A 迁移 note-local 至未分类后应推送更新")

            val unfiledA = deviceA.db.yiqi.listsQueries.selectAllLists().executeAsList()
                .single { it.uuid == SchemaMigrations.UNFILED_LIST_UUID }
            val noteLocalA = deviceA.db.yiqi.notesQueries.selectAllNotes().executeAsList()
                .single { it.uuid == "note-local" }
            assertEquals(unfiledA._id, noteLocalA.list_id)

            clockB.set(now + 800L)
            deviceB.engine.syncNow(includeMedia = false)
            val noteLocalB = deviceB.db.yiqi.notesQueries.selectAllNotes().executeAsList()
                .single { it.uuid == "note-local" }
            assertEquals(unfiledB._id, noteLocalB.list_id)

            // 验证再同步一轮无推拉死循环
            val loopA = deviceA.engine.syncNow(includeMedia = false)
            val loopB = deviceB.engine.syncNow(includeMedia = false)
            assertEquals(0, loopA.pushed)
            assertEquals(0, loopB.pushed)
        } finally {
            runCatching { deviceA.db.driver.close() }
            runCatching { deviceB.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    @Test
    fun deferredAttachmentResolvesWhenParentNoteArrivesLater() {
        val root = Files.createTempDirectory("yiqi-sync-deferred-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_764_500_000_000L
        val deviceA = openDevice(root, "device-a", "dev-a", now)
        val deviceB = openDevice(root, "device-b", "dev-b", now)
        try {
            val sessionA = deviceA.engine.register(baseUrl, "deferred@example.com", "secret123")
            val png = E2ETestSupport.createPngBytes("deferred-png")
            val sha = NoteUtils.sha256(png)

            // 直接通过 HTTP 上传媒体并在父记事 note-def 存在前推送附件 att-def
            httpPutBytes("$baseUrl/api/v1/media/$sha", sessionA.accessToken, png)
            val pushPayload = buildJsonObject {
                put("device_id", sessionA.deviceId)
                put(
                    "changes",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("table", "attachments")
                                put("uuid", "att-def")
                                put("updated_at", now + 100L)
                                put("deleted", 0L)
                                put(
                                    "data",
                                    buildJsonObject {
                                        put("note_uuid", "note-def")
                                        put("path", "def.png")
                                        put("mime", "image/png")
                                        put("size", png.size.toLong())
                                        put("duration", 0L)
                                        put("sort", 0L)
                                        put("sha256", sha)
                                    },
                                )
                            },
                        )
                    },
                )
            }
            httpPostJson("$baseUrl/api/v1/sync/push", sessionA.accessToken, pushPayload.toString())

            // 设备 B 首轮拉取：父记事尚未到达，附件应进入 deferred 队列
            deviceB.engine.login(baseUrl, "deferred@example.com", "secret123")
            val resB1 = deviceB.engine.syncNow(includeMedia = false)
            assertEquals(1, resB1.deferred)
            assertEquals(1, deviceB.engine.currentState().deferred.size)
            assertTrue(deviceB.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().isEmpty())

            // 设备 A 创建并推送 list-def 与 note-def
            deviceA.db.yiqi.listsQueries.insertList("收件笔记", 0xFF8899AAL, 0L, 2L, "list-def", now + 200L)
            val listDefId = deviceA.db.yiqi.listsQueries.selectListIdByUuid("list-def").executeAsOne()
            deviceA.db.yiqi.notesQueries.insertNote(listDefId, "延迟父记事", "正文", null, now + 200L, now + 200L, "note-def", now + 200L)
            deviceA.engine.syncNow(includeMedia = false)

            // 设备 B 次轮同步：先拉取 note-def，随后合并重试 deferred 的 att-def，并下载媒体
            val resB2 = deviceB.engine.syncNow(includeMedia = true)
            assertEquals(0, resB2.deferred)
            assertTrue(deviceB.engine.currentState().deferred.isEmpty())
            val noteB = deviceB.db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it.uuid == "note-def" }
            val attB = deviceB.db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().single { it.uuid == "att-def" }
            assertEquals(noteB._id, attB.note)
            assertEquals(1, resB2.downloadedMedia)
            assertEquals(sha, NoteUtils.sha256(File(deviceB.mediaDir, attB.path)))
        } finally {
            runCatching { deviceA.db.driver.close() }
            runCatching { deviceB.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    @Test
    fun remindsReplacePropagatesTombstonesAcrossTwoDevices() {
        val root = Files.createTempDirectory("yiqi-sync-reminds-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_764_600_000_000L
        val deviceA = openDevice(root, "device-a", "dev-a", now)
        val deviceB = openDevice(root, "device-b", "dev-b", now)
        try {
            deviceA.db.yiqi.tasksQueries.insertOneOff(
                "带提醒待办", "", 1L, 0L, now, now + 3_600_000L, null, null, "task-r", now,
            )
            val taskIdA = deviceA.db.yiqi.tasksQueries.selectTaskIdByUuid("task-r").executeAsOne()
            Reminds.replace(deviceA.db, taskIdA, listOf(5, 30), now + 100L)

            val initialRemsA = deviceA.db.yiqi.remindersQueries.selectAllReminders().executeAsList()
            assertEquals(2, initialRemsA.size)
            assertTrue(initialRemsA.all { !it.uuid.isNullOrBlank() && it.updated_at == now + 100L && it.deleted == 0L })

            deviceA.engine.register(baseUrl, "reminds@example.com", "secret123")
            deviceA.engine.syncNow(includeMedia = false)

            deviceB.engine.login(baseUrl, "reminds@example.com", "secret123")
            deviceB.engine.syncNow(includeMedia = false)
            val taskIdB = deviceB.db.yiqi.tasksQueries.selectTaskIdByUuid("task-r").executeAsOne()
            assertEquals(listOf(5, 30), Reminds.load(deviceB.db, taskIdB))

            // A 替换提醒为 [60]：旧 2 条应软删保留墓碑并同步到 B，不复活
            Reminds.replace(deviceA.db, taskIdA, listOf(60), now + 200L)
            deviceA.engine.syncNow(includeMedia = false)
            deviceB.engine.syncNow(includeMedia = false)

            assertEquals(listOf(60), Reminds.load(deviceB.db, taskIdB))
            val allRemsB = deviceB.db.yiqi.remindersQueries.selectAllReminders().executeAsList()
                .filter { it.task == taskIdB }
            assertEquals(3, allRemsB.size)
            val tombstoned = allRemsB.filter { it.deleted > 0L }
            val alive = allRemsB.filter { it.deleted == 0L }
            assertEquals(2, tombstoned.size)
            assertEquals(setOf(5L, 30L), tombstoned.map { it.minutes }.toSet())
            assertEquals(1, alive.size)
            assertEquals(60L, alive.single().minutes)
            assertFalse(alive.single().uuid.isNullOrBlank())

            // 验证 setSnooze 更新 updated_at 并跨端同步
            val aliveRemA = deviceA.db.yiqi.remindersQueries.selectForTask(taskIdA).executeAsList().single()
            val snoozeAt = now + 900_000L
            deviceA.db.yiqi.remindersQueries.setSnooze(snoozeAt, now + 300L, aliveRemA._id)
            deviceA.engine.syncNow(includeMedia = false)
            deviceB.engine.syncNow(includeMedia = false)
            assertEquals(snoozeAt, deviceB.db.yiqi.remindersQueries.selectForTask(taskIdB).executeAsList().single().snooze)
        } finally {
            runCatching { deviceA.db.driver.close() }
            runCatching { deviceB.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    // -------------------------------------------------------------------------
    // Tier 5 Adversarial Tests (G1-G7)
    // -------------------------------------------------------------------------

    @Test
    fun habitLogsWithin1000msConvergeRegardlessOfSyncOrderAndRespectNewerTombstone() {
        val root = Files.createTempDirectory("yiqi-sync-t5-hl-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_764_700_000_000L
        val deviceA = openDevice(root, "device-a", "dev-a", now)
        val deviceB = openDevice(root, "device-b", "dev-b", now)
        try {
            // Seed two habits shared across A and B
            deviceA.db.yiqi.habitsQueries.insertHabit("喝水A", "", 0L, 1L, 0L, 1L, 1L, 8L, "杯", null, 20261127L, 0L, 0L, now, "h-1", now)
            deviceA.db.yiqi.habitsQueries.insertHabit("喝水B", "", 0L, 1L, 0L, 1L, 1L, 8L, "杯", null, 20261127L, 0L, 1L, now, "h-2", now)
            deviceA.db.yiqi.habitsQueries.insertHabit("喝水C", "", 0L, 1L, 0L, 1L, 1L, 8L, "杯", null, 20261127L, 0L, 2L, now, "h-3", now)

            deviceA.engine.register(baseUrl, "t5hl@example.com", "secret123")
            deviceA.engine.syncNow(includeMedia = false)
            deviceB.engine.login(baseUrl, "t5hl@example.com", "secret123")
            deviceB.engine.syncNow(includeMedia = false)

            val h1A = deviceA.db.yiqi.habitsQueries.selectHabitIdByUuid("h-1").executeAsOne()
            val h1B = deviceB.db.yiqi.habitsQueries.selectHabitIdByUuid("h-1").executeAsOne()
            val h2A = deviceA.db.yiqi.habitsQueries.selectHabitIdByUuid("h-2").executeAsOne()
            val h2B = deviceB.db.yiqi.habitsQueries.selectHabitIdByUuid("h-2").executeAsOne()
            val h3A = deviceA.db.yiqi.habitsQueries.selectHabitIdByUuid("h-3").executeAsOne()
            val h3B = deviceB.db.yiqi.habitsQueries.selectHabitIdByUuid("h-3").executeAsOne()

            // Case 1 (G1): A has count=5 @ t=20_000, B has count=2 @ t=20_200 -> B syncs first -> A syncs -> B syncs
            deviceA.db.yiqi.habit_logsQueries.insertLog(h1A, "h-1", 20261127L, 5L, "A5", now + 20_000L, "hl-1a", now + 20_000L)
            deviceB.db.yiqi.habit_logsQueries.insertLog(h1B, "h-1", 20261127L, 2L, "B2", now + 20_200L, "hl-1b", now + 20_200L)
            deviceB.engine.syncNow(includeMedia = false)
            deviceA.engine.syncNow(includeMedia = false)
            deviceB.engine.syncNow(includeMedia = false)
            assertEquals(5L, deviceA.db.yiqi.habit_logsQueries.selectLogsForHabit(h1A).executeAsList().single().count)
            assertEquals(5L, deviceB.db.yiqi.habit_logsQueries.selectLogsForHabit(h1B).executeAsList().single().count)

            // Case 2 (G1): Reverse sync order (A syncs first -> B syncs -> A syncs)
            deviceA.db.yiqi.habit_logsQueries.insertLog(h2A, "h-2", 20261127L, 5L, "A5", now + 30_000L, "hl-2a", now + 30_000L)
            deviceB.db.yiqi.habit_logsQueries.insertLog(h2B, "h-2", 20261127L, 2L, "B2", now + 30_200L, "hl-2b", now + 30_200L)
            deviceA.engine.syncNow(includeMedia = false)
            deviceB.engine.syncNow(includeMedia = false)
            deviceA.engine.syncNow(includeMedia = false)
            assertEquals(5L, deviceA.db.yiqi.habit_logsQueries.selectLogsForHabit(h2A).executeAsList().single().count)
            assertEquals(5L, deviceB.db.yiqi.habit_logsQueries.selectLogsForHabit(h2B).executeAsList().single().count)

            // Case 3 (G5): Newer explicit tombstone within <1000ms (count=5 @ t=40_000 vs deleted @ t=40_200)
            deviceA.db.yiqi.habit_logsQueries.insertLog(h3A, "h-3", 20261127L, 5L, "", now + 40_000L, "hl-3a", now + 40_000L)
            deviceB.db.yiqi.habit_logsQueries.insertLog(h3B, "h-3", 20261127L, 0L, "", now + 40_000L, "hl-3b", now + 40_200L)
            deviceB.db.driver.execute(
                null,
                "UPDATE habit_logs SET deleted = ?, updated_at = ? WHERE uuid = 'hl-3b'",
                2,
                { bindLong(0, now + 40_200L); bindLong(1, now + 40_200L) },
            )
            deviceA.engine.syncNow(includeMedia = false)
            deviceB.engine.syncNow(includeMedia = false)
            deviceA.engine.syncNow(includeMedia = false)
            val finalA3 = deviceA.db.yiqi.habit_logsQueries.selectAllLogs().executeAsList().single { it.habit == h3A }
            val finalB3 = deviceB.db.yiqi.habit_logsQueries.selectAllLogs().executeAsList().single { it.habit == h3B }
            assertTrue(finalA3.deleted > 0L, "A should respect newer tombstone within 1000ms")
            assertTrue(finalB3.deleted > 0L, "B should keep newer tombstone within 1000ms")
        } finally {
            runCatching { deviceA.db.driver.close() }
            runCatching { deviceB.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    @Test
    fun pullPaginationFailureDoesNotAdvanceCursorAndRetriesPage1() {
        val root = Files.createTempDirectory("yiqi-sync-t5-g2-").toFile()
        val now = 1_764_710_000_000L
        val device = openDevice(root, "dev", "dev-g2", now)
        val pullQueries = CopyOnWriteArrayList<String>()
        val pullCounter = AtomicInteger(0)
        val mockServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockServer.createContext("/") { ex ->
            val path = ex.requestURI.path
            val query = ex.requestURI.rawQuery ?: ""
            ex.requestBody.use { it.readBytes() }
            when {
                path == "/api/v1/meta" ->
                    respondJson(ex, 200, """{"protocol":2,"min_protocol":2}""")
                path == "/api/v1/auth/login" -> {
                    respondJson(ex, 200, """{"account_id":"acc1","email":"g2@example.com","access_token":"tok","refresh_token":"ref","expires_at":${now + 3_600_000L}}""")
                }
                path == "/api/v1/sync/pull" -> {
                    pullQueries += query
                    val call = pullCounter.incrementAndGet()
                    when (call) {
                        1 -> respondJson(
                            ex,
                            200,
                            """{"latest_seq":5,"has_more":true,"changes":[{"table":"ideas","server_seq":5,"uuid":"idea-p1","updated_at":1000,"deleted":0,"data":{"content":"第一页想法","created":1000}}]}""",
                        )
                        2 -> respondJson(ex, 500, """{"error":"injected_page2_fail","message":"boom"}""")
                        3 -> respondJson(
                            ex,
                            200,
                            """{"latest_seq":5,"has_more":true,"changes":[{"table":"ideas","server_seq":5,"uuid":"idea-p1","updated_at":1000,"deleted":0,"data":{"content":"第一页想法","created":1000}}]}""",
                        )
                        else -> respondJson(ex, 200, """{"latest_seq":5,"has_more":false,"changes":[]}""")
                    }
                }
                path == "/api/v1/sync/push" -> {
                    respondJson(ex, 200, """{"latest_seq":5,"accepted":[],"rejected":[]}""")
                }
                else -> respondJson(ex, 404, """{"error":"not_found"}""")
            }
        }
        mockServer.start()
        try {
            val baseUrl = "http://127.0.0.1:${mockServer.address.port}"
            device.engine.login(baseUrl, "g2@example.com", "secret123")

            assertFailsWith<SyncException> {
                device.engine.syncNow(includeMedia = false)
            }
            assertEquals(0L, device.engine.currentState().lastPulledSeq, "Page 2 failure must not advance in-memory cursor")
            assertEquals(0, device.db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().size)

            val retryRes = device.engine.syncNow(includeMedia = false)
            assertEquals(1, retryRes.pulled)
            assertEquals(5L, device.engine.currentState().lastPulledSeq)
            assertEquals("第一页想法", device.db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().single().content)
            assertTrue(pullQueries.size >= 4)
            assertTrue(pullQueries[2].startsWith("since_seq=0"), "Retry must start from since_seq=0, got ${pullQueries[2]}")
        } finally {
            runCatching { device.db.driver.close() }
            runCatching { mockServer.stop(0) }
            root.deleteRecursively()
        }
    }

    @Test
    fun mediaPathTraversalIsSanitizedAndNeverEscapesMediaDir() {
        val root = Files.createTempDirectory("yiqi-sync-t5-g3-").toFile()
        val isolatedParent = File(root, "isolated").apply { mkdirs() }
        val nestedDir = File(isolatedParent, "nested").apply { mkdirs() }
        val mediaB = File(nestedDir, "mediaB").apply { mkdirs() }
        val stateB = File(nestedDir, "syncB").apply { mkdirs() }
        val now = 1_764_720_000_000L
        val driverB = JdbcSqliteDriver("jdbc:sqlite:" + File(nestedDir, "yiqi.db").absolutePath)
        val dbB = SchemaMigrations.openAndMigrate(driverB, now)
        val engineB = SyncEngine(dbB, mediaB, stateB, "dev-g3", "G3")

        val payload = "safe-media-content".toByteArray()
        val sha = NoteUtils.sha256(payload)
        val mockServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockServer.createContext("/") { ex ->
            val path = ex.requestURI.path
            ex.requestBody.use { it.readBytes() }
            when {
                path == "/api/v1/meta" ->
                    respondJson(ex, 200, """{"protocol":2,"min_protocol":2}""")
                path == "/api/v1/auth/login" -> {
                    respondJson(ex, 200, """{"account_id":"acc1","email":"g3@example.com","access_token":"tok","refresh_token":"ref","expires_at":${now + 3_600_000L}}""")
                }
                path == "/api/v1/sync/pull" -> {
                    respondJson(
                        ex,
                        200,
                        """{"latest_seq":2,"has_more":false,"changes":[
                            {"table":"ideas","server_seq":1,"uuid":"idea-trav","updated_at":1000,"deleted":0,"data":{"content":"恶意路径","created":1000}},
                            {"table":"attachments","server_seq":2,"uuid":"att-trav","updated_at":1001,"deleted":0,"data":{"note_uuid":null,"idea_uuid":"idea-trav","path":"../../escape.txt","mime":"text/plain","size":${payload.size},"duration":0,"sort":0,"sha256":"$sha"}}
                        ]}""",
                    )
                }
                path == "/api/v1/sync/push" -> {
                    respondJson(ex, 200, """{"latest_seq":2,"accepted":[],"rejected":[]}""")
                }
                path == "/api/v1/media/exists" -> {
                    respondJson(ex, 200, """{"existing":["$sha"],"missing":[]}""")
                }
                path == "/api/v1/media/$sha" -> {
                    ex.responseHeaders.add("Content-Type", "application/octet-stream")
                    ex.sendResponseHeaders(200, payload.size.toLong())
                    ex.responseBody.use { it.write(payload) }
                }
                else -> respondJson(ex, 404, """{"error":"not_found"}""")
            }
        }
        mockServer.start()
        try {
            val baseUrl = "http://127.0.0.1:${mockServer.address.port}"
            engineB.login(baseUrl, "g3@example.com", "secret123")
            val res = engineB.syncNow(includeMedia = true)
            assertEquals(1, res.downloadedMedia)
            assertFalse(File(isolatedParent, "escape.txt").exists(), "Must NEVER escape outside mediaDir")
            assertFalse(File(nestedDir, "escape.txt").exists(), "Must NEVER escape into parent dir")
            val safeTarget = File(mediaB, "escape.txt")
            assertTrue(safeTarget.isFile, "Sanitized file should reside strictly inside mediaDir")
            assertEquals(sha, NoteUtils.sha256(safeTarget))
            assertEquals("escape.txt", dbB.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().single().path)
        } finally {
            runCatching { driverB.close() }
            runCatching { mockServer.stop(0) }
            root.deleteRecursively()
        }
    }

    @Test
    fun duplicateSha256AttachmentsMaterializeAllDistinctPathsOnDisk() {
        val root = Files.createTempDirectory("yiqi-sync-t5-g4-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_764_730_000_000L
        val a = openDevice(root, "a", "dev-a", now)
        val b = openDevice(root, "b", "dev-b", now)
        try {
            a.db.yiqi.listsQueries.insertList("笔记", 1L, 0L, 2L, "list-dup", now)
            val listId = a.db.yiqi.listsQueries.selectListIdByUuid("list-dup").executeAsOne()
            a.db.yiqi.notesQueries.insertNote(listId, "N1", "body1", null, now, now, "n-dup-1", now)
            a.db.yiqi.notesQueries.insertNote(listId, "N2", "body2", null, now, now, "n-dup-2", now)
            val n1 = a.db.yiqi.notesQueries.selectNoteIdByUuid("n-dup-1").executeAsOne()
            val n2 = a.db.yiqi.notesQueries.selectNoteIdByUuid("n-dup-2").executeAsOne()

            val png = E2ETestSupport.createPngBytes("identical-bytes")
            val sha = NoteUtils.sha256(png)
            File(a.mediaDir, "a.png").writeBytes(png)
            File(a.mediaDir, "b.png").writeBytes(png)
            a.db.yiqi.attachmentsQueries.insertNoteAttachment(n1, "a.png", "image/png", png.size.toLong(), 0L, 0L, sha, "att-dup-a", now)
            a.db.yiqi.attachmentsQueries.insertNoteAttachment(n2, "b.png", "image/png", png.size.toLong(), 0L, 0L, sha, "att-dup-b", now)

            a.engine.register(baseUrl, "dup@example.com", "secret123")
            val resA = a.engine.syncNow()
            assertEquals(1, resA.uploadedMedia, "Server deduplicates upload per SHA-256")

            b.engine.login(baseUrl, "dup@example.com", "secret123")
            val resB = b.engine.syncNow()
            assertEquals(0, resB.failedMediaDownloads)
            assertTrue(File(b.mediaDir, "a.png").isFile, "a.png must exist on Device B")
            assertTrue(File(b.mediaDir, "b.png").isFile, "b.png must ALSO exist on Device B")
            assertEquals(sha, NoteUtils.sha256(File(b.mediaDir, "a.png")))
            assertEquals(sha, NoteUtils.sha256(File(b.mediaDir, "b.png")))
        } finally {
            runCatching { a.db.driver.close() }
            runCatching { b.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    @Test
    fun nonJson200HtmlPortalResponseThrowsSyncException() {
        val root = Files.createTempDirectory("yiqi-sync-t5-g6a-").toFile()
        val now = 1_764_740_000_000L
        val device = openDevice(root, "dev", "dev-g6a", now)
        val mockServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockServer.createContext("/") { ex ->
            val path = ex.requestURI.path
            ex.requestBody.use { it.readBytes() }
            when (path) {
                "/api/v1/meta", "/api/v1/sync/pull" -> {
                    val html = "<html><body>Captive Portal Login</body></html>".toByteArray(StandardCharsets.UTF_8)
                    ex.responseHeaders.add("Content-Type", "text/html")
                    ex.sendResponseHeaders(200, html.size.toLong())
                    ex.responseBody.use { it.write(html) }
                }
                "/api/v1/auth/login" -> {
                    respondJson(ex, 200, """{"account_id":"acc1","email":"g6@example.com","access_token":"tok","refresh_token":"ref","expires_at":${now + 3_600_000L}}""")
                }
                else -> respondJson(ex, 404, """{"error":"not_found"}""")
            }
        }
        mockServer.start()
        try {
            val baseUrl = "http://127.0.0.1:${mockServer.address.port}"
            device.engine.login(baseUrl, "g6@example.com", "secret123")
            val ex = assertFailsWith<SyncException> {
                device.engine.syncNow(includeMedia = false)
            }
            assertEquals("invalid_response", ex.code)
            assertEquals(0L, device.engine.currentState().lastSyncAt)
        } finally {
            runCatching { device.db.driver.close() }
            runCatching { mockServer.stop(0) }
            root.deleteRecursively()
        }
    }

    @Test
    fun mediaUploadHttp413FailureIsSurfacedAndDoesNotAdvanceLastSyncAt() {
        val root = Files.createTempDirectory("yiqi-sync-t5-g6b-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath(), maxMediaBytes = 16L),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_764_750_000_000L
        val a = openDevice(root, "a", "dev-g6b", now, clock = { now + 5_000L })
        try {
            a.db.yiqi.listsQueries.insertList("笔记", 1L, 0L, 2L, "list-big", now)
            val listId = a.db.yiqi.listsQueries.selectListIdByUuid("list-big").executeAsOne()
            a.db.yiqi.notesQueries.insertNote(listId, "大图", "", null, now, now, "n-big", now)
            val noteId = a.db.yiqi.notesQueries.selectNoteIdByUuid("n-big").executeAsOne()
            val png = E2ETestSupport.createPngBytes("oversized-for-limit-16")
            File(a.mediaDir, "big.png").writeBytes(png)
            a.db.yiqi.attachmentsQueries.insertNoteAttachment(noteId, "big.png", "image/png", png.size.toLong(), 0L, 0L, NoteUtils.sha256(png), "att-big", now)

            a.engine.register(baseUrl, "g6b@example.com", "secret123")
            val res = a.engine.syncNow()
            assertEquals(0, res.uploadedMedia)
            assertEquals(1, res.failedMediaUploads)
            assertEquals(0L, res.syncedAt, "lastSyncAt must not advance when media upload fails")
            assertEquals(0L, a.engine.currentState().lastSyncAt)
            assertTrue(res.lastSyncResult.contains("失败"), "lastSyncResult should indicate failure: ${res.lastSyncResult}")
        } finally {
            runCatching { a.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    @Test
    fun unfiledListUuidImmuneToRemoteTombstone() {
        val root = Files.createTempDirectory("yiqi-sync-t5-g7-").toFile()
        val now = 1_764_760_000_000L
        val device = openDevice(root, "dev", "dev-g7", now)
        device.db.yiqi.listsQueries.insertList("未分类", 0xFF8E8E93L, 0L, 2L, SchemaMigrations.UNFILED_LIST_UUID, now)

        val mockServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockServer.createContext("/") { ex ->
            val path = ex.requestURI.path
            ex.requestBody.use { it.readBytes() }
            when (path) {
                "/api/v1/meta" ->
                    respondJson(ex, 200, """{"protocol":2,"min_protocol":2}""")
                "/api/v1/auth/login" -> {
                    respondJson(ex, 200, """{"account_id":"acc1","email":"g7@example.com","access_token":"tok","refresh_token":"ref","expires_at":${now + 3_600_000L}}""")
                }
                "/api/v1/sync/pull" -> {
                    respondJson(
                        ex,
                        200,
                        """{"latest_seq":1,"has_more":false,"changes":[
                            {"table":"lists","server_seq":1,"uuid":"${SchemaMigrations.UNFILED_LIST_UUID}","updated_at":${now + 50_000L},"deleted":${now + 50_000L},"data":{"name":"未分类","color":-7434605,"icon":0,"grp":"","sort":0,"pin":0,"default_kind":2}}
                        ]}""",
                    )
                }
                "/api/v1/sync/push" -> {
                    respondJson(ex, 200, """{"latest_seq":1,"accepted":[],"rejected":[]}""")
                }
                else -> respondJson(ex, 404, """{"error":"not_found"}""")
            }
        }
        mockServer.start()
        try {
            val baseUrl = "http://127.0.0.1:${mockServer.address.port}"
            device.engine.login(baseUrl, "g7@example.com", "secret123")
            device.engine.syncNow(includeMedia = false)
            val unfiled = device.db.yiqi.listsQueries.selectAllLists().executeAsList()
                .single { it.uuid == SchemaMigrations.UNFILED_LIST_UUID }
            assertEquals(0L, unfiled.deleted, "UNFILED_LIST_UUID must remain deleted=0 despite remote tombstone")
        } finally {
            runCatching { device.db.driver.close() }
            runCatching { mockServer.stop(0) }
            root.deleteRecursively()
        }
    }

    @Test
    fun lastContentAtAdvancesOnlyWhenRemoteChangesArePulled() {
        // 1) SyncState JSON round-trip & legacy fallback
        val serialized = SyncState(lastPulledSeq = 7L, lastSyncAt = 1000L, lastContentAt = 900L).toJson()
        val parsed = SyncState.fromJson(serialized)
        assertEquals(900L, parsed.lastContentAt)

        val legacyJson = buildJsonObject {
            put("lastPulledSeq", 3L)
            put("lastSyncAt", 500L)
        }
        assertEquals(0L, SyncState.fromJson(legacyJson).lastContentAt)

        // 2) Two-device sync: empty sync advances lastSyncAt but NOT lastContentAt; pulling remote data advances both
        val root = Files.createTempDirectory("yiqi-sync-content-at-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_764_800_000_000L
        val tickA = AtomicLong(now + 10_000L)
        val tickB = AtomicLong(now + 20_000L)
        val a = openDevice(root, "a", "dev-ca", now, clock = { tickA.getAndAdd(1_000L) })
        val b = openDevice(root, "b", "dev-cb", now, clock = { tickB.getAndAdd(1_000L) })
        try {
            a.engine.register(baseUrl, "content-at@example.com", "secret123")
            a.engine.syncNow(includeMedia = false)

            b.engine.login(baseUrl, "content-at@example.com", "secret123")
            b.engine.syncNow(includeMedia = false)
            val sync1At = b.engine.currentState().lastSyncAt
            val content1At = b.engine.currentState().lastContentAt
            assertTrue(sync1At > 0L)
            assertEquals(0L, content1At, "Initial empty sync must not advance lastContentAt")

            // Empty sync on B: lastSyncAt advances, lastContentAt stays 0
            b.engine.syncNow(includeMedia = false)
            val sync2At = b.engine.currentState().lastSyncAt
            assertTrue(sync2At > sync1At)
            assertEquals(0L, b.engine.currentState().lastContentAt)

            // Device A creates an idea and pushes; Device B pulls it -> lastContentAt advances
            IdeaActions.createIdea(a.db, "手机端新想法", emptyList(), now + 5_000L)
            a.engine.syncNow(includeMedia = false)

            val pullRes = b.engine.syncNow(includeMedia = false)
            assertTrue(pullRes.pulled > 0)
            assertTrue(b.engine.currentState().lastContentAt > content1At)
        } finally {
            runCatching { a.db.driver.close() }
            runCatching { b.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    @Test
    fun localEditsOverwrittenByRemoteAreReportedAndPersisted() {
        val root = Files.createTempDirectory("yiqi-sync-conflict-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_765_000_000_000L
        val a = openDevice(root, "a", "dev-conflict-a", now, clock = { now + 30_000L })
        val b = openDevice(root, "b", "dev-conflict-b", now, clock = { now + 40_000L })
        try {
            a.engine.register(baseUrl, "conflict@example.com", "secret123")
            val ideaIdA = IdeaActions.createIdea(
                a.db,
                "初始想法",
                nowMillis = now,
                uuid = "idea-conflict",
            )!!
            a.engine.syncNow(includeMedia = false)

            b.engine.login(baseUrl, "conflict@example.com", "secret123")
            b.engine.syncNow(includeMedia = false)
            val ideaIdB = b.db.yiqi.ideasQueries.selectIdeaIdByUuid("idea-conflict").executeAsOne()

            // 两端离线各改一次，B 的时间戳更晚并先推送；A 再拉取时本地修改被覆盖
            IdeaActions.updateIdea(a.db, ideaIdA, "A 的离线修改", now + 1_000L)
            IdeaActions.updateIdea(b.db, ideaIdB, "B 的较新修改", now + 5_000L)
            b.engine.syncNow(includeMedia = false)

            val conflict = a.engine.syncNow(includeMedia = false)
            assertEquals(1, conflict.overwrittenLocal)
            assertTrue(conflict.lastSyncResult.contains("覆盖本地 1 处"), conflict.lastSyncResult)
            assertEquals("B 的较新修改", a.db.yiqi.ideasQueries.selectIdeaById(ideaIdA).executeAsOne().content)

            val conflictState = a.engine.currentState()
            assertEquals(1, conflictState.lastConflictCount)
            assertTrue(conflictState.lastConflictAt > 0L)
            val conflictAt = conflictState.lastConflictAt

            // 下一轮无冲突同步把条数清零，但保留最近一次冲突时间供设置页提示
            val clean = a.engine.syncNow(includeMedia = false)
            assertEquals(0, clean.overwrittenLocal)
            assertEquals(0, a.engine.currentState().lastConflictCount)
            assertEquals(conflictAt, a.engine.currentState().lastConflictAt)
        } finally {
            runCatching { a.db.driver.close() }
            runCatching { b.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    @Test
    fun revokedDeviceClearsSessionAndReportsDeviceRevoked() {
        val root = Files.createTempDirectory("yiqi-sync-revoke-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_765_100_000_000L
        val a = openDevice(root, "a", "dev-revoke-a", now)
        val b = openDevice(root, "b", "dev-revoke-b", now)
        try {
            a.engine.register(baseUrl, "revoke@example.com", "secret123")
            a.engine.syncNow(includeMedia = false)
            b.engine.login(baseUrl, "revoke@example.com", "secret123")
            b.engine.syncNow(includeMedia = false)
            IdeaActions.createIdea(a.db, "远程注销前的内容", nowMillis = now)
            a.engine.syncNow(includeMedia = false)

            a.engine.revokeDevice(b.engine.currentSession()!!.deviceId)

            val error = assertFailsWith<SyncException> {
                b.engine.syncNow(includeMedia = false)
            }
            assertEquals("device_revoked", error.code)
            assertTrue(SyncErrorText.sync(error).contains("远程注销"), SyncErrorText.sync(error))
            assertNull(b.engine.currentSession(), "被远程注销后应清除本地会话")
            assertEquals(0L, b.engine.currentState().lastPulledSeq, "会话清除后同步游标应重置")
            assertEquals("", b.engine.currentState().lastError, "会话类错误不应写入失败退避")
            assertEquals(0, b.engine.currentState().consecutiveFailures)
        } finally {
            runCatching { a.db.driver.close() }
            runCatching { b.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    @Test
    fun syncFailureIsPersistedBacksOffAndClearsAfterSuccess() {
        assertEquals(5 * 60_000L, SyncBackoff.delayMs(0))
        assertEquals(5 * 60_000L, SyncBackoff.delayMs(1))
        assertEquals(10 * 60_000L, SyncBackoff.delayMs(2))
        assertEquals(30 * 60_000L, SyncBackoff.delayMs(3))
        assertEquals(60 * 60_000L, SyncBackoff.delayMs(4))
        assertEquals(60 * 60_000L, SyncBackoff.delayMs(99))

        val root = Files.createTempDirectory("yiqi-sync-backoff-").toFile()
        val now = 1_765_200_000_000L
        val device = openDevice(root, "dev", "dev-backoff", now)
        val pullCounter = AtomicInteger(0)
        val mockServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockServer.createContext("/") { ex ->
            val path = ex.requestURI.path
            ex.requestBody.use { it.readBytes() }
            when (path) {
                "/api/v1/meta" ->
                    respondJson(ex, 200, """{"protocol":2,"min_protocol":2}""")
                "/api/v1/auth/login" -> respondJson(
                    ex,
                    200,
                    """{"account_id":"acc1","email":"backoff@example.com","access_token":"tok","refresh_token":"ref","expires_at":${now + 3_600_000L}}""",
                )
                "/api/v1/sync/pull" -> {
                    if (pullCounter.incrementAndGet() <= 2) {
                        respondJson(ex, 500, """{"error":"injected_fail","message":"网络暂时不可用"}""")
                    } else {
                        respondJson(ex, 200, """{"latest_seq":0,"has_more":false,"changes":[]}""")
                    }
                }
                "/api/v1/sync/push" -> respondJson(ex, 200, """{"latest_seq":0,"accepted":[],"rejected":[]}""")
                else -> respondJson(ex, 404, """{"error":"not_found"}""")
            }
        }
        mockServer.start()
        try {
            val baseUrl = "http://127.0.0.1:${mockServer.address.port}"
            device.engine.login(baseUrl, "backoff@example.com", "secret123")

            assertFailsWith<SyncException> { device.engine.syncNow(includeMedia = false) }
            val firstFailure = device.engine.currentState()
            assertEquals(1, firstFailure.consecutiveFailures)
            assertTrue(firstFailure.lastError.isNotBlank())
            assertTrue(firstFailure.lastErrorAt > 0L)
            assertEquals(5 * 60_000L, device.engine.retryDelayMs())

            // 模拟进程重启：同一状态目录重新创建引擎，失败历史仍在
            val restarted = SyncEngine(
                db = device.db,
                mediaDir = device.mediaDir,
                stateDir = File(File(root, "dev"), "sync"),
                deviceId = "dev-backoff",
                deviceName = "dev",
            )
            assertEquals(1, restarted.currentState().consecutiveFailures)
            assertEquals(firstFailure.lastError, restarted.currentState().lastError)

            assertFailsWith<SyncException> { restarted.syncNow(includeMedia = false) }
            assertEquals(2, restarted.currentState().consecutiveFailures)
            assertEquals(10 * 60_000L, restarted.retryDelayMs())

            restarted.syncNow(includeMedia = false)
            val recovered = restarted.currentState()
            assertEquals(0, recovered.consecutiveFailures)
            assertEquals("", recovered.lastError)
            assertEquals(0L, recovered.lastErrorAt)
            assertEquals(5 * 60_000L, restarted.retryDelayMs())
        } finally {
            runCatching { device.db.driver.close() }
            runCatching { mockServer.stop(0) }
            root.deleteRecursively()
        }
    }

    @Test
    fun projectsThreeTierSyncAcrossTwoDevicesWithDeferredTaskResolution() {
        val root = Files.createTempDirectory("yiqi-sync-projects-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_764_900_000_000L
        val a = openDevice(root, "a", "dev-a", now)
        val b = openDevice(root, "b", "dev-b", now)
        try {
            // ---- 设备 A：项目 + 待排期主任务 + 已排期主任务 + 子任务 ----
            val pid = ProjectActions.createProject(a.db, "装修新家", "三室两厅", 0xFF4778E8L, 3L, 20261231L, nowMillis = now)!!
            val unscheduled = ProjectActions.addMainTask(a.db, pid, "选瓷砖", nowMillis = now)!!
            val scheduled = ProjectActions.addMainTask(a.db, pid, "约师傅", priority = 2L, due = now + 86_400_000L, nowMillis = now + 1)!!
            val subId = ProjectActions.addSubtask(a.db, scheduled, "水电验收", nowMillis = now + 2)!!

            a.engine.register(baseUrl, "projects@example.com", "secret123")
            a.engine.syncNow(includeMedia = false)

            // ---- 设备 B：全量拉取，三层关系与进度一致 ----
            b.engine.login(baseUrl, "projects@example.com", "secret123")
            b.engine.syncNow(includeMedia = false)

            val projectB = b.db.yiqi.projectsQueries.selectAliveProjects().executeAsList().single()
            assertEquals("装修新家", projectB.title)
            assertEquals(20261231L, projectB.target_date)

            val tasksB = b.db.yiqi.tasksQueries.selectTasksByProject(projectB._id).executeAsList()
            assertEquals(2, tasksB.size)
            val unscheduledB = tasksB.first { it.title == "选瓷砖" }
            val scheduledB = tasksB.first { it.title == "约师傅" }
            assertNull(unscheduledB.due, "待排期主任务同步后 due 应保持 NULL")
            assertEquals(now + 86_400_000L, scheduledB.due)
            assertEquals(projectB._id, scheduledB.project_id)

            val subsB = b.db.yiqi.subsQueries.selectForTask(scheduledB._id).executeAsList()
            assertEquals(1, subsB.size)
            assertEquals("水电验收", subsB.single().title)

            // ---- 子任务并发勾选：B 勾选，A 拉取后一致 ----
            ProjectActions.toggleSubtask(b.db, subsB.single()._id, true, now + 100)
            b.engine.syncNow(includeMedia = false)
            a.engine.syncNow(includeMedia = false)
            val subA = a.db.yiqi.subsQueries.selectSubById(subId).executeAsOne()
            assertEquals(1L, subA.done, "A 应看到 B 的子任务勾选")

            // ---- DEFERRED 重放：B 本地丢失项目行后，任务更新挂起直至项目行到达 ----
            b.db.yiqi.projectsQueries.deleteProjectHard(projectB._id)
            ProjectActions.updateMainTask(a.db, scheduled, "约师傅（改期）", "", 2L, now + 200_000_000L, null, null, pid, now + 300)
            a.engine.syncNow(includeMedia = false)
            b.engine.syncNow(includeMedia = false)

            assertEquals(
                "约师傅",
                b.db.yiqi.tasksQueries.selectAllTasks().executeAsList().first { it.title.startsWith("约师傅") }.title,
                "项目行缺失时任务更新应 DEFERRED 而非裸写 project_id",
            )

            // A 更新项目（更晚 updated_at）→ B 拉到项目行后重放挂起的任务变更
            ProjectActions.updateProject(a.db, pid, "装修新家", "三室两厅（预算更新）", 0xFF4778E8L, 3L, 20261231L, now + 400)
            a.engine.syncNow(includeMedia = false)
            b.engine.syncNow(includeMedia = false)

            val restoredProjectB = b.db.yiqi.projectsQueries.selectAliveProjects().executeAsList().single()
            assertEquals("三室两厅（预算更新）", restoredProjectB.description)
            val resolvedTask = b.db.yiqi.tasksQueries.selectAllTasks().executeAsList().first { it.title.startsWith("约师傅") }
            assertEquals("约师傅（改期）", resolvedTask.title)
            assertEquals(restoredProjectB._id, resolvedTask.project_id, "DEFERRED 重放后 project_id 应正确落库")
            assertEquals(0, b.engine.currentState().deferred.size, "挂起队列应已清空")
        } finally {
            runCatching { a.db.driver.close() }
            runCatching { b.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    @Test
    fun projectsSurviveWindowsRepeatedRestartsWithProjectLinksSubtreesAndUuidsIntact() {
        val root = Files.createTempDirectory("yiqi-sync-windows-restart-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_765_000_000_000L
        val a = openDevice(root, "android-a", "android-a", now)
        val winDir = File(root, "windows-b").apply { mkdirs() }
        fun openWindows(at: Long): Device {
            val media = File(winDir, "media").apply { mkdirs() }
            val driver = JdbcSqliteDriver("jdbc:sqlite:" + File(winDir, "yiqi.db").absolutePath)
            val db = SchemaMigrations.openAndMigrate(driver, at)
            val engine = SyncEngine(
                db = db,
                mediaDir = media,
                stateDir = File(winDir, "sync").apply { mkdirs() },
                deviceId = "windows-b-1",
                deviceName = "Windows 11",
                clock = { at },
            )
            return Device(engine, db, media)
        }
        var b = openWindows(now)
        try {
            // ---- Android 创建项目 + 已排期/待排期任务 + 多级子任务 ----
            val pid = ProjectActions.createProject(
                a.db, "跨端项目", "同步后 Windows 重启不得清理", 0xFF4778E8L,
                uuid = "p-sync-restart-1", nowMillis = now,
            )!!
            val t1 = ProjectActions.addMainTask(
                a.db, pid, "主任务一", due = now + 3_600_000L, nowMillis = now + 1, uuid = "t-sync-restart-1",
            )!!
            val rootSub = ProjectActions.addSubtask(
                a.db, t1, "父级子任务", now + 2, uuid = "s-sync-restart-1", priority = 2L,
            )!!
            val childSub = ProjectActions.addSubtask(
                a.db, t1, "孙级子任务", now + 3, uuid = "s-sync-restart-2", parentId = rootSub, priority = 0L,
            )!!
            ProjectActions.addMainTask(
                a.db, pid, "待排期主任务", due = null, nowMillis = now + 4, uuid = "t-sync-restart-2",
            )

            a.engine.register(baseUrl, "restart@example.com", "secret123")
            a.engine.syncNow(includeMedia = false)

            b.engine.login(baseUrl, "restart@example.com", "secret123")
            b.engine.syncNow(includeMedia = false)

            fun assertBothSidesConsistent(device: Device, expectChildDone: Long) {
                val projects = device.db.yiqi.projectsQueries.selectAliveProjects().executeAsList()
                assertEquals(1, projects.size)
                val project = projects.single()
                assertEquals("p-sync-restart-1", project.uuid)
                assertEquals("跨端项目", project.title)

                val tasks = device.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L }
                assertEquals(setOf("t-sync-restart-1", "t-sync-restart-2"), tasks.map { it.uuid }.toSet())
                assertTrue(tasks.all { it.project_id == project._id }, "项目归属不得丢失")
                val scheduled = tasks.single { it.uuid == "t-sync-restart-1" }
                assertEquals(now + 3_600_000L, scheduled.due)
                val unscheduled = tasks.single { it.uuid == "t-sync-restart-2" }
                assertNull(unscheduled.due)

                val subs = device.db.yiqi.subsQueries.selectForTask(scheduled._id).executeAsList()
                assertEquals(setOf("s-sync-restart-1", "s-sync-restart-2"), subs.map { it.uuid }.toSet())
                val rootRow = subs.single { it.uuid == "s-sync-restart-1" }
                val childRow = subs.single { it.uuid == "s-sync-restart-2" }
                assertNull(rootRow.parent_id)
                assertEquals(2L, rootRow.priority)
                assertEquals(rootRow._id, childRow.parent_id)
                assertEquals(expectChildDone, childRow.done)
            }

            // ---- Windows 连续多次重启（关闭再打开同一数据库并反复 openAndMigrate） ----
            repeat(3) { round ->
                b.db.driver.close()
                b = openWindows(now + 10_000L * (round + 1))
                assertBothSidesConsistent(b, expectChildDone = 0L)
            }

            // ---- 重启后 Windows 勾选孙级子任务并再次双向同步 ----
            val taskB = b.db.yiqi.tasksQueries.selectTaskById(
                b.db.yiqi.tasksQueries.selectTaskIdByUuid("t-sync-restart-1").executeAsOne(),
            ).executeAsOne()
            val childB = b.db.yiqi.subsQueries.selectForTask(taskB._id).executeAsList()
                .single { it.uuid == "s-sync-restart-2" }
            ProjectActions.toggleSubtask(b.db, childB._id, true, now + 50_000L)
            b.engine.syncNow(includeMedia = false)
            a.engine.syncNow(includeMedia = false)

            assertBothSidesConsistent(a, expectChildDone = 1L)
            assertBothSidesConsistent(b, expectChildDone = 1L)
            assertEquals(
                a.db.yiqi.projectsQueries.selectAliveProjects().executeAsList().single().uuid,
                b.db.yiqi.projectsQueries.selectAliveProjects().executeAsList().single().uuid,
            )
            val subA = a.db.yiqi.subsQueries.selectSubById(childSub).executeAsOne()
            assertEquals(1L, subA.done)
        } finally {
            runCatching { a.db.driver.close() }
            runCatching { b.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    @Test
    fun multiProjectMoveAndPromotedSubtaskTreeSyncAcrossTwoDevices() {
        val root = Files.createTempDirectory("yiqi-sync-p2-projects-").toFile()
        val serverData = File(root, "server").apply { mkdirs() }
        val server = YiqiServer(
            ServerConfig(host = "127.0.0.1", port = 0, dataDir = serverData.toPath()),
        ).start()
        val baseUrl = "http://127.0.0.1:${server.port}"
        val now = 1_765_000_000_000L
        val a = openDevice(root, "device-a", "dev-a", now)
        val b = openDevice(root, "device-b", "dev-b", now)
        try {
            // ---- 设备 A：多项目 + 任务 + 多级子任务 ----
            val p1 = ProjectActions.createProject(
                a.db, "项目一", "含子树", 0xFF111111L, uuid = "sync-p1", nowMillis = now,
            )!!
            val p2 = ProjectActions.createProject(
                a.db, "项目二", "目标项目", 0xFF222222L, uuid = "sync-p2", nowMillis = now + 1,
            )!!
            val p3 = ProjectActions.createProject(
                a.db, "项目三", "空项目", 0xFF333333L, uuid = "sync-p3", nowMillis = now + 2,
            )!!
            val due = now + 86_400_000L
            val parentTask = ProjectActions.addMainTask(
                a.db, p1, "原父任务", note = "父备注", priority = 1L,
                due = due, end = due + 3_600_000L, nowMillis = now + 10,
                uuid = "sync-parent-task",
            )!!
            val siblingSub = ProjectActions.addSubtask(
                a.db, parentTask, "兄弟子任务", nowMillis = now + 11, uuid = "sync-sub-sibling",
            )!!
            val rootSub = ProjectActions.addSubtask(
                a.db, parentTask, "提升根子任务", nowMillis = now + 12, uuid = "sync-sub-root", priority = 2L,
            )!!
            val childA = ProjectActions.addSubtask(
                a.db, parentTask, "一级A", nowMillis = now + 13, uuid = "sync-sub-child-a",
                parentId = rootSub, priority = 3L,
            )!!
            val childB = ProjectActions.addSubtask(
                a.db, parentTask, "一级B", nowMillis = now + 14, uuid = "sync-sub-child-b",
                parentId = rootSub, priority = 2L,
            )!!
            val grandA = ProjectActions.addSubtask(
                a.db, parentTask, "二级A1", nowMillis = now + 15, uuid = "sync-sub-grand-a",
                parentId = childA, priority = 2L,
            )!!
            val greatA = ProjectActions.addSubtask(
                a.db, parentTask, "三级A1a", nowMillis = now + 16, uuid = "sync-sub-great-a",
                parentId = grandA, priority = 0L,
            )!!
            ProjectActions.toggleSubtask(a.db, childA, true, now + 17)
            ProjectActions.toggleSubtask(a.db, greatA, true, now + 18)
            ProjectActions.toggleSubtask(a.db, rootSub, true, now + 19)

            val moveTask = ProjectActions.addMainTask(
                a.db, p1, "待移动任务", priority = 2L,
                due = due + 60_000L, end = due + 120_000L, nowMillis = now + 20,
                uuid = "sync-move-task",
            )!!
            ProjectActions.addSubtask(a.db, moveTask, "移动任务子任务", nowMillis = now + 21, uuid = "sync-move-sub")

            // ---- 设备 A：初始多项目与 3 级子任务树全量推送 ----
            a.engine.register(baseUrl, "p2-projects@example.com", "secret123")
            a.engine.syncNow(includeMedia = false)

            // ---- 设备 B：首次全量同步建立本地记录 ----
            b.engine.login(baseUrl, "p2-projects@example.com", "secret123")
            b.engine.syncNow(includeMedia = false)

            val projectsB = b.db.yiqi.projectsQueries.selectAliveProjects().executeAsList()
            assertEquals(3, projectsB.size)
            val p1B = projectsB.single { it.uuid == "sync-p1" }
            val p2B = projectsB.single { it.uuid == "sync-p2" }
            val p3B = projectsB.single { it.uuid == "sync-p3" }
            assertEquals("项目一", p1B.title)
            assertEquals("项目二", p2B.title)
            assertEquals("项目三", p3B.title)
            assertTrue(p3B._id != 0L)

            fun subB(uuid: String) = b.db.yiqi.subsQueries.selectAllSubs().executeAsList().single { it.uuid == uuid }
            val parentTaskB = b.db.yiqi.tasksQueries.selectAllTasks().executeAsList()
                .single { it.uuid == "sync-parent-task" }
            assertEquals(2, b.db.yiqi.tasksQueries.selectAllTasks().executeAsList().size)
            val initialMoveB = b.db.yiqi.tasksQueries.selectAllTasks().executeAsList()
                .single { it.uuid == "sync-move-task" }
            assertEquals(p1B._id, initialMoveB.project_id, "增量推送前任务归属仍在原项目")
            val initialSubsB = b.db.yiqi.subsQueries.selectForTask(parentTaskB._id).executeAsList()
            assertEquals(6, initialSubsB.size, "初始父任务下应有兄弟 + 3 级子树共 6 条活跃子任务")
            val initialRootB = subB("sync-sub-root")
            val initialChildAB = subB("sync-sub-child-a")
            val initialGrandAB = subB("sync-sub-grand-a")
            assertEquals(parentTaskB._id, initialRootB.task)
            assertEquals(0L, initialRootB.deleted)
            assertEquals(initialRootB._id, initialChildAB.parent_id)
            assertEquals(initialChildAB._id, initialGrandAB.parent_id)
            assertEquals(initialGrandAB._id, subB("sync-sub-great-a").parent_id)

            // ---- 设备 A 增量操作：移动任务归属 + 提升子任务（含下级子树）----
            val moveSnap = ProjectActions.moveTasksToProject(a.db, listOf(moveTask), p2, now + 30)
            assertEquals(1, moveSnap.entries.size)

            val promoted = ProjectActions.promoteSubtaskToTask(
                a.db, rootSub, due = due + 300_000L, end = due + 600_000L,
                reminders = listOf(30, 5, 30), nowMillis = now + 40,
            )!!
            assertEquals(setOf("sync-sub-child-a", "sync-sub-child-b", "sync-sub-grand-a", "sync-sub-great-a"),
                promoted.movedDescendantSubIds.map { id ->
                    a.db.yiqi.subsQueries.selectSubById(id).executeAsOne().uuid
                }.toSet())
            val newTaskUuidA = a.db.yiqi.tasksQueries.selectTaskById(promoted.newTaskId).executeAsOne().uuid!!

            a.engine.syncNow(includeMedia = false)

            // ---- 设备 B：增量拉取（覆盖 applySubs 的 UPDATE 重挂已有后代子树与墓碑同步）----
            val incrementalB = b.engine.syncNow(includeMedia = false)
            assertTrue(incrementalB.pulled >= 6, "B 应增量拉取任务/提醒/子任务更新，实际 ${incrementalB.pulled}")

            // 任务归属移动结果跨端一致，其他属性不丢
            val movedB = b.db.yiqi.tasksQueries.selectAllTasks().executeAsList()
                .single { it.uuid == "sync-move-task" }
            assertEquals(p2B._id, movedB.project_id)
            assertEquals(1L, movedB.sort)
            assertEquals(due + 60_000L, movedB.due)
            assertEquals(due + 120_000L, movedB.end)
            assertEquals(2L, movedB.priority)

            // 提升后的新独立任务：继承项目、标题/优先级/日期/提醒完整
            val newTaskB = b.db.yiqi.tasksQueries.selectAllTasks().executeAsList()
                .single { it.uuid == newTaskUuidA }
            assertEquals(p1B._id, newTaskB.project_id)
            assertEquals("提升根子任务", newTaskB.title)
            assertEquals(2L, newTaskB.priority)
            assertEquals(1L, newTaskB.done)
            assertEquals(now + 40, newTaskB.completed)
            assertEquals(due + 300_000L, newTaskB.due)
            assertEquals(due + 600_000L, newTaskB.end)
            assertEquals(listOf(5, 30), Reminds.load(b.db, newTaskB._id))
            assertEquals(2, b.db.yiqi.remindersQueries.selectForTask(newTaskB._id).executeAsList().size)

            // 迁走的下级子任务树：同一本地行被 UPDATE 重挂到新任务，直接子节点 parent_id 为空，深层结构保留
            val childAB = subB("sync-sub-child-a")
            val childBB = subB("sync-sub-child-b")
            val grandAB = subB("sync-sub-grand-a")
            val greatAB = subB("sync-sub-great-a")
            assertEquals(initialChildAB._id, childAB._id, "增量同步应更新既有子任务行而非插入重复记录")
            assertEquals(newTaskB._id, childAB.task)
            assertEquals(newTaskB._id, childBB.task)
            assertEquals(newTaskB._id, grandAB.task)
            assertEquals(newTaskB._id, greatAB.task)
            assertNull(childAB.parent_id)
            assertNull(childBB.parent_id)
            assertEquals(childAB._id, grandAB.parent_id)
            assertEquals(grandAB._id, greatAB.parent_id)
            assertEquals(3L, childAB.priority)
            assertEquals(2L, childBB.priority)
            assertEquals(2L, grandAB.priority)
            assertEquals(0L, greatAB.priority)
            assertEquals(1L, childAB.done)
            assertEquals(1L, greatAB.done)
            assertEquals(0L, childBB.done)

            // 原子任务墓碑跨端一致（已有行 UPDATE 为墓碑），且原父任务下只剩兄弟子任务
            val rootSubB = subB("sync-sub-root")
            assertEquals(initialRootB._id, rootSubB._id)
            assertEquals(now + 40, rootSubB.deleted)
            assertTrue(rootSubB.deleted > 0L)
            assertEquals(listOf("sync-sub-sibling"), b.db.yiqi.subsQueries.selectForTask(parentTaskB._id).executeAsList().map { it.uuid })
            assertEquals("sync-sub-sibling", subB("sync-sub-sibling").uuid)
            val siblingB = subB("sync-sub-sibling")
            assertEquals(parentTaskB._id, siblingB.task)
            assertEquals(0L, siblingB.deleted)

            // 无重复记录：活动子任务总数与新任务子树一致；两端任务/子任务/项目/提醒数量一致
            assertEquals(4, b.db.yiqi.subsQueries.selectForTask(newTaskB._id).executeAsList().size)
            assertEquals(1, b.db.yiqi.tasksQueries.selectAllTasks().executeAsList().count { it.title == "提升根子任务" })
            assertEquals(
                a.db.yiqi.tasksQueries.selectAllTasks().executeAsList().size,
                b.db.yiqi.tasksQueries.selectAllTasks().executeAsList().size,
            )
            assertEquals(
                a.db.yiqi.subsQueries.selectAllSubs().executeAsList().size,
                b.db.yiqi.subsQueries.selectAllSubs().executeAsList().size,
            )
            assertEquals(
                a.db.yiqi.projectsQueries.selectAllProjects().executeAsList().size,
                b.db.yiqi.projectsQueries.selectAllProjects().executeAsList().size,
            )
            assertEquals(
                a.db.yiqi.remindersQueries.selectAllReminders().executeAsList().size,
                b.db.yiqi.remindersQueries.selectAllReminders().executeAsList().size,
            )
            // 两端全部子任务行（含墓碑）的结构/优先级/完成态/UUID/parent 关系完全一致
            fun subProjection(device: Device): Map<String, String> {
                val subs = device.db.yiqi.subsQueries.selectAllSubs().executeAsList()
                val taskUuidById = device.db.yiqi.tasksQueries.selectAllTasks().executeAsList()
                    .associate { it._id to (it.uuid ?: "") }
                val subUuidById = subs.associate { it._id to (it.uuid ?: "") }
                return subs.associate { s ->
                    (s.uuid ?: "") to listOf(
                        taskUuidById[s.task], s.parent_id?.let { subUuidById[it] }, s.title,
                        s.done, s.priority, s.sort, s.deleted, s.updated_at,
                    ).joinToString("|")
                }
            }
            assertEquals(subProjection(a), subProjection(b), "两端子任务树与墓碑应逐字段一致")
            // 再同步一轮无重复推拉
            val loopA = a.engine.syncNow(includeMedia = false)
            val loopB = b.engine.syncNow(includeMedia = false)
            assertEquals(0, loopA.pushed)
            assertEquals(0, loopB.pushed)
            assertNotNull(p1)
            assertNotNull(p3)
        } finally {
            runCatching { a.db.driver.close() }
            runCatching { b.db.driver.close() }
            runCatching { server.stop() }
            root.deleteRecursively()
        }
    }

    private fun respondJson(ex: com.sun.net.httpserver.HttpExchange, status: Int, jsonBody: String) {
        val bytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun httpPutBytes(url: String, token: String, bytes: ByteArray) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/octet-stream")
            setFixedLengthStreamingMode(bytes.size)
        }
        try {
            conn.outputStream.use { it.write(bytes) }
            assertEquals(200, conn.responseCode)
        } finally {
            conn.disconnect()
        }
    }

    private fun httpPostJson(url: String, token: String, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setFixedLengthStreamingMode(bytes.size)
        }
        try {
            conn.outputStream.use { it.write(bytes) }
            assertEquals(200, conn.responseCode)
        } finally {
            conn.disconnect()
        }
    }
}
