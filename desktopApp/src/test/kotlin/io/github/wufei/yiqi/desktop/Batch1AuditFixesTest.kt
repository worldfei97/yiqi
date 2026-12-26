@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.TaskActions
import io.github.wufei.yiqi.db.SchemaMigrations
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.Socket
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Batch1AuditFixesTest {

    private val zone = TimeZone.of("Asia/Shanghai")

    private fun ms(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime(year, month, day, hour, minute).toInstant(zone).toEpochMilliseconds()

    @Test
    fun taskUndoStackSupportsAutoRedoAndBannerRedo() {
        val now = ms(2026, 12, 26, 10, 0)
        val db = SchemaMigrations.openAndMigrate(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY), now)
        try {
            val uuid = UUID.randomUUID().toString()
            db.yiqi.tasksQueries.insertOneOff("写周报", "", 0L, 0L, now, now + 3_600_000L, null, null, uuid, now)
            val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()

            val stack = TaskUndoStack()

            // 1) 批量完成 -> Ctrl+Z 撤销 -> Ctrl+Y 重做 -> 再 Ctrl+Z 撤销
            val (doneUpdated, doneUndo) = TaskActions.setTasksDone(db, listOf(id), true, now + 10)
            assertEquals(1, doneUpdated)
            stack.pushAction(doneUndo)
            assertTrue(stack.canUndo)
            assertFalse(stack.canRedo)

            assertTrue(stack.popAndUndo(db, now + 20))
            assertEquals(0L, db.yiqi.tasksQueries.selectTaskById(id).executeAsOne().done)
            assertTrue(stack.canRedo)

            assertTrue(stack.popAndRedo())
            assertEquals(1L, db.yiqi.tasksQueries.selectTaskById(id).executeAsOne().done)
            assertTrue(stack.canUndo)

            assertTrue(stack.popAndUndo(db, now + 30))
            assertEquals(0L, db.yiqi.tasksQueries.selectTaskById(id).executeAsOne().done)

            // 2) 横幅撤销 -> Ctrl+Y 重做
            val (prioUpdated, prioUndo) = TaskActions.setTasksPriority(db, listOf(id), 3L, now + 40)
            assertEquals(1, prioUpdated)
            stack.pushAction(prioUndo)
            stack.undoActionFromBanner(db, prioUndo, now + 50)
            assertEquals(0L, db.yiqi.tasksQueries.selectTaskById(id).executeAsOne().priority)
            assertTrue(stack.canRedo)

            assertTrue(stack.popAndRedo())
            assertEquals(3L, db.yiqi.tasksQueries.selectTaskById(id).executeAsOne().priority)
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun webhookServerRejectsBrowserCsrfOriginsAndNonJsonContentType() {
        var answerCalls = 0
        val server = DesktopPetWebhookServer(
            handler = object : PetWebhookHandler {
                override fun statusJson(): JsonObject = buildJsonObject { put("character", "yiqi") }
                override fun onThinking(payload: WebhookThinkingPayload) {}
                override fun onAnswer(payload: WebhookAnswerPayload) { answerCalls++ }
                override fun onNotify(payload: WebhookNotifyPayload) {}
                override fun onIdle() {}
            },
            tokenProvider = { "" },
        )
        val port = server.start(0).getOrThrow()
        try {
            fun post(path: String, body: String, headers: Map<String, String>): Int {
                val payload = body.toByteArray(Charsets.UTF_8)
                Socket("127.0.0.1", port).use { socket ->
                    socket.soTimeout = 2000
                    val req = buildString {
                        append("POST $path HTTP/1.1\r\n")
                        append("Host: 127.0.0.1:$port\r\n")
                        headers.forEach { (k, v) -> append("$k: $v\r\n") }
                        append("Content-Length: ${payload.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    val out = socket.getOutputStream()
                    out.write(req.toByteArray(Charsets.US_ASCII))
                    out.write(payload)
                    out.flush()
                    val statusLine = socket.getInputStream().bufferedReader(Charsets.US_ASCII).readLine().orEmpty()
                    return statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: -1
                }
            }

            // 浏览器跨站 Origin 必须 403 拒绝
            assertEquals(
                403,
                post(
                    "/pet/answer",
                    """{"title":"spoof"}""",
                    mapOf("Content-Type" to "application/json", "Origin" to "https://evil.example"),
                ),
            )
            // Sec-Fetch-Site 非 none 必须 403 拒绝
            assertEquals(
                403,
                post(
                    "/pet/idle",
                    "{}",
                    mapOf("Sec-Fetch-Site" to "cross-site"),
                ),
            )
            // no-cors 简单请求 Content-Type: text/plain 必须 415 拒绝
            assertEquals(
                415,
                post(
                    "/pet/answer",
                    """{"title":"spoof"}""",
                    mapOf("Content-Type" to "text/plain;charset=UTF-8"),
                ),
            )
            assertEquals(0, answerCalls)

            // 本地 CLI 正常 JSON 请求允许通过
            assertEquals(
                200,
                post(
                    "/pet/answer",
                    """{"title":"ok","summary":"done"}""",
                    mapOf("Content-Type" to "application/json; charset=utf-8"),
                ),
            )
            assertEquals(1, answerCalls)
        } finally {
            server.stop()
        }
    }

    @Test
    fun resolveKanbanDropTargetUsesFullColumnOrderWhenScrolled() {
        val colBounds = mapOf(1L to Rect(0f, 0f, 240f, 400f))
        // 全列 5 个任务：10, 20, 30, 40, 50；滚动后仅 30, 40, 50 在视口内
        val visibleSlots = mapOf(
            1L to listOf(
                30L to Rect(0f, 20f, 240f, 100f),
                40L to Rect(0f, 120f, 240f, 200f),
                50L to Rect(0f, 220f, 240f, 300f),
            ),
        )
        val fullOrder = mapOf(1L to listOf(10L, 20L, 30L, 40L, 50L))

        val before30 = resolveKanbanDropTarget(colBounds, Offset(50f, 40f), visibleSlots, draggedTaskId = 99L, orderedTaskIdsByColumn = fullOrder)
        assertNotNull(before30)
        assertEquals(2, before30.insertIndex)

        val after50 = resolveKanbanDropTarget(colBounds, Offset(50f, 340f), visibleSlots, draggedTaskId = 99L, orderedTaskIdsByColumn = fullOrder)
        assertNotNull(after50)
        assertEquals(5, after50.insertIndex)

        // 拖出同一列内的 10L 到 40L 上方时，移除 10L 后全列为 [20, 30, 40, 50]，插入点应为 2
        val moveWithin = resolveKanbanDropTarget(colBounds, Offset(50f, 140f), visibleSlots, draggedTaskId = 10L, orderedTaskIdsByColumn = fullOrder)
        assertNotNull(moveWithin)
        assertEquals(2, moveWithin.insertIndex)
    }

    @Test
    fun selectUpcomingTodayTasksHandlesLegacyZeroEndAndMultiDayTasks() {
        val now = ms(2026, 12, 26, 14, 0)
        val db = SchemaMigrations.openAndMigrate(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY), now)
        try {
            val ids = listOf(
                // 旧数据 end = 0L，开始于今天 16:00，应出现在「接下来」
                "legacy" to (ms(2026, 12, 26, 16, 0) to 0L),
                // 跨天任务：昨天 18:00 开始，今天 18:00 结束，应出现
                "multiday" to (ms(2026, 12, 25, 18, 0) to ms(2026, 12, 26, 18, 0)),
                // 已过任务：今天 10:00，不应出现
                "past" to (ms(2026, 12, 26, 10, 0) to null),
                // 明天任务：不应出现
                "tomorrow" to (ms(2026, 12, 27, 9, 0) to null),
            ).map { (title, span) ->
                val uuid = UUID.randomUUID().toString()
                db.yiqi.tasksQueries.insertOneOff(title, "", 0L, 0L, now, span.first, span.second, null, uuid, now)
                title to db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
            }
            val tasks = ids.map { (_, id) -> db.yiqi.tasksQueries.selectTaskById(id).executeAsOne() }
            val upcoming = selectUpcomingTodayTasks(tasks, now, zone).map { it.title }
            assertEquals(listOf("multiday", "legacy"), upcoming)
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun findHighlightRangesHandlesUnicodeCaseExpansionSafely() {
        val text = "İstanbul test İ"
        val testRanges = findHighlightRanges(text, "test")
        assertEquals(listOf(9..12), testRanges)
        assertEquals("test", text.substring(testRanges.single().first, testRanges.single().last + 1))

        val iRanges = findHighlightRanges(text, "i")
        assertTrue(iRanges.all { it.first >= 0 && it.last < text.length && it.first <= it.last })
        assertTrue(iRanges.isNotEmpty())
    }
}
