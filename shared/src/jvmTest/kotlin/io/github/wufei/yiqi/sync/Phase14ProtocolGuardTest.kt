package io.github.wufei.yiqi.sync

import com.sun.net.httpserver.HttpServer
import io.github.wufei.yiqi.db.memDb
import io.github.wufei.yiqi.server.ServerConfig
import io.github.wufei.yiqi.server.YiqiServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 发布前回归（对照 windows-review-81dde02/ServerCheck）：每轮同步检查 /api/v1/meta 并支持 project_keep。 */
class Phase14ProtocolGuardTest {

    private class MockServer {
        @Volatile var old = false
        @Volatile var minProtocol = 2L
        val paths = CopyOnWriteArrayList<String>()
        val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        init {
            server.createContext("/") { ex ->
                val path = ex.requestURI.path
                paths += path
                ex.requestBody.readAllBytes()
                var status = 200
                val body = when (path) {
                    "/api/v1/meta" -> {
                        if (old) { status = 404; "{}" } else """{"protocol":2,"min_protocol":$minProtocol}"""
                    }
                    "/api/v1/auth/login" ->
                        """{"account_id":"a","email":"x@example.com","access_token":"t","refresh_token":"r","expires_at":9999999999999}"""
                    "/api/v1/sync/pull" -> """{"changes":[],"latest_seq":0,"has_more":false}"""
                    else -> """{"accepted":[],"rejected":[]}"""
                }
                val bytes = body.toByteArray(StandardCharsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(status, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            server.start()
        }

        val url: String get() = "http://127.0.0.1:${server.address.port}"
        fun stop() = server.stop(0)
    }

    private fun engine(): SyncEngine {
        val root = Files.createTempDirectory("yiqi-p14-protocol-").toFile()
        return SyncEngine(
            db = memDb(),
            mediaDir = File(root, "media").apply { mkdirs() },
            stateDir = File(root, "sync").apply { mkdirs() },
            deviceId = "dev",
            deviceName = "dev",
            clock = System::currentTimeMillis,
        )
    }

    @Test
    fun `同地址服务端降级后同一实例立即停止同步且不请求数据接口`() {
        val mock = MockServer()
        try {
            val en = engine()
            en.login(mock.url, "x@example.com", "secret123")
            en.syncNow(includeMedia = false)
            mock.old = true
            mock.paths.clear()
            val error = assertFailsWith<SyncException> { en.syncNow(includeMedia = false) }
            assertEquals("server_upgrade_required", error.code)
            assertTrue(mock.paths.none { it.startsWith("/api/v1/sync/") }, "协议不通过时不得请求 pull/push")

            // 新实例同样拒绝
            val fresh = engine()
            fresh.login(mock.url, "x@example.com", "secret123")
            val err2 = assertFailsWith<SyncException> { fresh.syncNow(includeMedia = false) }
            assertEquals("server_upgrade_required", err2.code)
        } finally {
            mock.stop()
        }
    }

    @Test
    fun `服务端最低协议高于客户端时要求升级客户端`() {
        val mock = MockServer()
        try {
            val en = engine()
            en.login(mock.url, "x@example.com", "secret123")
            mock.minProtocol = 3L
            mock.paths.clear()
            val error = assertFailsWith<SyncException> { en.syncNow(includeMedia = false) }
            assertEquals("client_upgrade_required", error.code)
            assertTrue(mock.paths.none { it.startsWith("/api/v1/sync/") })
        } finally {
            mock.stop()
        }
    }

    @Test
    fun `真实服务端暴露协议能力并保留 project_keep 的服务端项目归属`() {
        val root = Files.createTempDirectory("yiqi-p14-keep-").toFile()
        val server = YiqiServer(ServerConfig(host = "127.0.0.1", port = 0, dataDir = File(root, "server").toPath())).start()
        try {
            val baseUrl = "http://127.0.0.1:${server.port}"
            val meta = Json.parseToJsonElement(http("GET", "$baseUrl/api/v1/meta", null, null)).jsonObject
            assertEquals(2L, meta["protocol"]!!.jsonPrimitive.content.toLong())
            assertEquals(2L, meta["min_protocol"]!!.jsonPrimitive.content.toLong())

            val regBody = """{"email":"keep14@example.com","password":"secret123","device_id":"windows-14","device_name":"Windows"}"""
            val reg = Json.parseToJsonElement(http("POST", "$baseUrl/api/v1/auth/register", regBody, null)).jsonObject
            val token = reg["access_token"]!!.jsonPrimitive.content

            fun taskData(title: String, projectUuid: String?, keep: Boolean = false) = buildJsonObject {
                put("title", title); put("done", 0L); put("created", 100L)
                put("due", JsonNull); put("end", JsonNull); put("note", "")
                put("priority", 2L); put("completed", JsonNull); put("list_uuid", JsonNull)
                put("remind", JsonNull); put("private", 0L)
                if (projectUuid == null) put("project_uuid", JsonNull) else put("project_uuid", projectUuid)
                put("sort", 1L)
                put("exec_status", 0L); put("follow_up_date", JsonNull)
                if (keep) put("project_keep", true)
            }
            fun change(table: String, uuid: String, updated: Long, deleted: Long, data: JsonObject) = buildJsonObject {
                put("table", table); put("uuid", uuid); put("updated_at", updated); put("deleted", deleted); put("data", data)
            }
            fun push(changes: List<JsonObject>): JsonObject {
                val body = buildJsonObject {
                    put("device_id", "windows-14")
                    put("protocol_version", 2L)
                    put("changes", buildJsonArray { changes.forEach { add(it) } })
                }
                return Json.parseToJsonElement(http("POST", "$baseUrl/api/v1/sync/push", body.toString(), token)).jsonObject
            }

            val project = buildJsonObject {
                put("title", "受保护项目"); put("description", ""); put("color", 1L); put("icon", 0L)
                put("target_date", JsonNull); put("status", 0L); put("pin", 0L); put("sort", 1L)
                put("created", 100L); put("default_view", "list")
            }
            push(
                listOf(
                    change("projects", "p-keep", 100L, 0L, project),
                    change("tasks", "t-keep", 101L, 0L, taskData("原任务", "p-keep")),
                ),
            )
            // 受损设备只改标题：带空归属 + project_keep，服务端必须保留归属
            push(listOf(change("tasks", "t-keep", 102L, 0L, taskData("改名任务", null, keep = true))))
            var pulled = Json.parseToJsonElement(http("GET", "$baseUrl/api/v1/sync/pull?since_seq=0&limit=100", null, token)).jsonObject
            var task = pulled["changes"]!!.jsonArray.map { it.jsonObject }.single { it["table"]!!.jsonPrimitive.content == "tasks" }
            assertEquals("p-keep", task["data"]!!.jsonObject["project_uuid"]!!.jsonPrimitive.content)
            assertEquals("改名任务", task["data"]!!.jsonObject["title"]!!.jsonPrimitive.content)

            // 用户明确解绑（不带 project_keep）仍生效
            push(listOf(change("tasks", "t-keep", 103L, 0L, taskData("改名任务", null, keep = false))))
            pulled = Json.parseToJsonElement(http("GET", "$baseUrl/api/v1/sync/pull?since_seq=0&limit=100", null, token)).jsonObject
            task = pulled["changes"]!!.jsonArray.map { it.jsonObject }.single { it["table"]!!.jsonPrimitive.content == "tasks" }
            assertEquals(JsonNull, task["data"]!!.jsonObject["project_uuid"])
        } finally {
            server.stop()
            root.deleteRecursively()
        }
    }

    private fun http(method: String, url: String, body: String?, token: String?): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                val bytes = body.toByteArray(StandardCharsets.UTF_8)
                setFixedLengthStreamingMode(bytes.size)
                outputStream.use { it.write(bytes) }
            }
        }
        try {
            val status = conn.responseCode
            val text = (if (status in 200..299) conn.inputStream else conn.errorStream)
                ?.use { String(it.readBytes(), StandardCharsets.UTF_8) } ?: ""
            if (status !in 200..299) error("HTTP $status: $text")
            return text
        } finally {
            conn.disconnect()
        }
    }
}
