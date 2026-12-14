package io.github.wufei.yiqi.server

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class YiqiServerIntegrationTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var dataDir: Path
    private lateinit var server: YiqiServer
    private val http: HttpClient = HttpClient.newBuilder().build()
    private val clockNow = AtomicLong(1_764_000_000_000L)

    @Before
    fun setUp() {
        dataDir = tempFolder.newFolder("yiqi-data").toPath()
        server = startServer(dataDir)
    }

    @After
    fun tearDown() {
        server.stop()
    }

    private fun startServer(dir: Path, maxMediaBytes: Long = 1024L * 1024L): YiqiServer {
        return YiqiServer(
            ServerConfig(
                host = "127.0.0.1",
                port = 0,
                dataDir = dir,
                maxMediaBytes = maxMediaBytes,
                clock = { clockNow.get() },
            )
        ).start()
    }

    private fun baseUrl(s: YiqiServer = server): String = "http://127.0.0.1:${s.port}"

    private fun request(
        method: String,
        path: String,
        body: String? = null,
        token: String? = null,
        targetServer: YiqiServer = server,
    ): Pair<Int, JsonObject> {
        val builder = HttpRequest.newBuilder()
            .uri(URI.create("${baseUrl(targetServer)}$path"))
        if (token != null) {
            builder.header("Authorization", "Bearer $token")
        }
        if (body != null) {
            builder.header("Content-Type", "application/json; charset=utf-8")
            builder.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody())
        }
        val resp = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
        val json = Json.parseToJsonElement(resp.body()).jsonObject
        return resp.statusCode() to json
    }

    private fun register(
        email: String,
        password: String = "secret123",
        deviceId: String = "dev-1",
        deviceName: String = "Windows 11",
        targetServer: YiqiServer = server,
    ): JsonObject {
        val payload = buildJsonObject {
            put("email", email)
            put("password", password)
            put("device_id", deviceId)
            put("device_name", deviceName)
        }.toString()
        val (status, json) = request("POST", "/api/v1/auth/register", payload, targetServer = targetServer)
        assertEquals(201, status, "Register failed: $json")
        return json
    }

    private fun login(
        email: String,
        password: String = "secret123",
        deviceId: String,
        deviceName: String = "Device $deviceId",
        targetServer: YiqiServer = server,
    ): JsonObject {
        val payload = buildJsonObject {
            put("email", email)
            put("password", password)
            put("device_id", deviceId)
            put("device_name", deviceName)
        }.toString()
        val (status, json) = request("POST", "/api/v1/auth/login", payload, targetServer = targetServer)
        assertEquals(200, status, "Login failed: $json")
        return json
    }

    private fun pushChanges(
        token: String,
        deviceId: String,
        changes: JsonArray,
        protocolVersion: Long? = null,
    ): JsonObject {
        val payload = buildJsonObject {
            put("device_id", deviceId)
            if (protocolVersion != null) put("protocol_version", protocolVersion)
            put("changes", changes)
        }.toString()
        val (status, json) = request("POST", "/api/v1/sync/push", payload, token = token)
        assertEquals(200, status, "Push failed: $json")
        return json
    }

    private fun pullChanges(token: String, sinceSeq: Long = 0L, limit: Int = 500): JsonObject {
        val (status, json) = request("GET", "/api/v1/sync/pull?since_seq=$sinceSeq&limit=$limit", token = token)
        assertEquals(200, status, "Pull failed: $json")
        return json
    }

    // 1. Health & Server Lifecycle
    @Test
    fun healthRoutingAndRestartPersistence() {
        val (status, health) = request("GET", "/health")
        assertEquals(200, status)
        assertTrue(health["ok"]!!.jsonPrimitive.boolean)
        assertEquals("ok", health["status"]!!.jsonPrimitive.content)
        assertEquals("1.0.0", health["version"]!!.jsonPrimitive.content)
        assertEquals("ok", health["db"]!!.jsonPrimitive.content)

        val (notFoundStatus, notFoundBody) = request("GET", "/no/such/route")
        assertEquals(404, notFoundStatus)
        assertEquals("not_found", notFoundBody["error"]!!.jsonPrimitive.content)

        val (methodStatus, methodBody) = request("POST", "/health", "{}")
        assertEquals(405, methodStatus)
        assertEquals("method_not_allowed", methodBody["error"]!!.jsonPrimitive.content)

        val reg = register("persist@example.com")
        val token = reg["access_token"]!!.jsonPrimitive.content
        pushChanges(
            token,
            "dev-1",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("table", "ideas")
                        put("uuid", "idea-persist-1")
                        put("updated_at", 1000L)
                        put("deleted", 0L)
                        put("data", buildJsonObject {
                            put("content", "remember me")
                            put("created", 900L)
                        })
                    }
                )
            },
        )

        // Restart server on same dataDir
        server.stop()
        server = startServer(dataDir)

        // Existing token remains valid (server.secret persisted) and seq_counter/data persisted
        val pulled = pullChanges(token, sinceSeq = 0L)
        assertEquals(1L, pulled["latest_seq"]!!.jsonPrimitive.long)
        assertEquals(1, pulled["changes"]!!.jsonArray.size)
        assertEquals("idea-persist-1", pulled["changes"]!!.jsonArray[0].jsonObject["uuid"]!!.jsonPrimitive.content)
    }

    // 2. Auth, Crypto & Device Revocation
    @Test
    fun authRefreshRotationAndDeviceRevocation() {
        val (badEmailStatus, _) = request(
            "POST",
            "/api/v1/auth/register",
            """{"email":"invalid","password":"secret123","device_id":"d1"}""",
        )
        assertEquals(400, badEmailStatus)

        val (shortPwStatus, _) = request(
            "POST",
            "/api/v1/auth/register",
            """{"email":"a@b.com","password":"123","device_id":"d1"}""",
        )
        assertEquals(400, shortPwStatus)

        val regA = register("alice@example.com", deviceId = "dev-a", deviceName = "Pixel 9")
        val tokenA = regA["access_token"]!!.jsonPrimitive.content

        val (dupStatus, dupJson) = request(
            "POST",
            "/api/v1/auth/register",
            """{"email":"ALICE@example.com","password":"secret123","device_id":"dev-x"}""",
        )
        assertEquals(409, dupStatus)
        assertEquals("email_exists", dupJson["error"]!!.jsonPrimitive.content)

        val (badLoginStatus, _) = request(
            "POST",
            "/api/v1/auth/login",
            """{"email":"alice@example.com","password":"wrong","device_id":"dev-b"}""",
        )
        assertEquals(401, badLoginStatus)

        val loginB = login("alice@example.com", deviceId = "dev-b", deviceName = "Windows 11")
        val tokenB = loginB["access_token"]!!.jsonPrimitive.content
        val refreshB1 = loginB["refresh_token"]!!.jsonPrimitive.content

        // Refresh rotation: old refresh token must fail after use
        val (refStatus, refJson) = request(
            "POST",
            "/api/v1/auth/refresh",
            """{"refresh_token":"$refreshB1","device_id":"dev-b"}""",
        )
        assertEquals(200, refStatus)
        val tokenB2 = refJson["access_token"]!!.jsonPrimitive.content
        val refreshB2 = refJson["refresh_token"]!!.jsonPrimitive.content
        assertNotEquals(refreshB1, refreshB2)

        val (reuseStatus, _) = request(
            "POST",
            "/api/v1/auth/refresh",
            """{"refresh_token":"$refreshB1","device_id":"dev-b"}""",
        )
        assertEquals(401, reuseStatus)

        // Device list marks current=true only for caller
        val (devStatus, devJson) = request("GET", "/api/v1/auth/devices", token = tokenA)
        assertEquals(200, devStatus)
        val devices = devJson["devices"]!!.jsonArray
        assertEquals(2, devices.size)
        val byId = devices.associateBy { it.jsonObject["device_id"]!!.jsonPrimitive.content }
        assertTrue(byId["dev-a"]!!.jsonObject["current"]!!.jsonPrimitive.boolean)
        assertFalse(byId["dev-b"]!!.jsonObject["current"]!!.jsonPrimitive.boolean)

        // Revoke dev-b from dev-a -> immediate 401 on dev-b's still-unexpired access_token & refresh_token
        val (revStatus, revJson) = request("DELETE", "/api/v1/auth/devices/dev-b", token = tokenA)
        assertEquals(200, revStatus)
        assertTrue(revJson["ok"]!!.jsonPrimitive.boolean)

        assertEquals(401, request("GET", "/api/v1/sync/pull?since_seq=0", token = tokenB2).first)
        assertEquals(
            401,
            request("POST", "/api/v1/sync/push", """{"device_id":"dev-b","changes":[]}""", token = tokenB2).first,
        )
        assertEquals(
            401,
            request("POST", "/api/v1/media/exists", """{"sha256s":[]}""", token = tokenB2).first,
        )
        assertEquals(
            401,
            request("POST", "/api/v1/auth/refresh", """{"refresh_token":"$refreshB2","device_id":"dev-b"}""").first,
        )
        assertEquals(401, request("GET", "/api/v1/sync/pull?since_seq=0", token = tokenB).first)

        // Re-login on dev-b clears revoked_at and works again
        val reloginB = login("alice@example.com", deviceId = "dev-b", deviceName = "Windows 11")
        assertEquals(200, request("GET", "/api/v1/sync/pull?since_seq=0", token = reloginB["access_token"]!!.jsonPrimitive.content).first)
    }

    // 3. Full 9-Table Round-Trip & Column Fidelity
    @Test
    fun allNineTablesRoundTripWithExactColumnsAndUuidFks() {
        val unfiledListUuid = "7c3a1d9e-4b2f-4c6a-8d5e-1f0a2b3c4d5e"
        val dev1 = register("nine@example.com", deviceId = "dev-1")
        val dev2 = login("nine@example.com", deviceId = "dev-2")
        val t1 = dev1["access_token"]!!.jsonPrimitive.content
        val t2 = dev2["access_token"]!!.jsonPrimitive.content

        val listUuid = "uuid-list-1"
        val ideaUuid = "uuid-idea-1"
        val taskUuid = "uuid-task-1"
        val remUuid = "uuid-rem-1"
        val subUuid = "uuid-sub-1"
        val habitUuid = "uuid-habit-1"
        val habitLogUuid = "uuid-log-1"
        val noteUuid = "uuid-note-1"
        val attNoteUuid = "uuid-att-note"
        val attIdeaUuid = "uuid-att-idea"
        val dummySha = "a".repeat(64)

        val changes = buildJsonArray {
            add(buildJsonObject {
                put("table", "lists")
                put("uuid", listUuid)
                put("updated_at", 101L)
                put("deleted", 0L)
                put("data", buildJsonObject {
                    put("name", "工作清单")
                    put("color", 0xFF336699L)
                    put("icon", 3L)
                    put("grp", "默认")
                    put("sort", 10L)
                    put("pin", 1L)
                    put("default_kind", 0L)
                })
            })
            add(buildJsonObject {
                put("table", "ideas")
                put("uuid", ideaUuid)
                put("updated_at", 102L)
                put("deleted", 0L)
                put("data", buildJsonObject {
                    put("content", "随手记灵感")
                    put("created", 100L)
                })
            })
            add(buildJsonObject {
                put("table", "tasks")
                put("uuid", taskUuid)
                put("updated_at", 103L)
                put("deleted", 0L)
                put("data", buildJsonObject {
                    put("title", "买牛奶")
                    put("done", 0L)
                    put("created", 100L)
                    put("due", 2000L)
                    put("end", 3000L)
                    put("note", "全脂")
                    put("priority", 2L)
                    put("completed", JsonNull)
                    put("list_uuid", listUuid)
                    put("remind", 1950L)
                    put("private", 1L)
                })
            })
            add(buildJsonObject {
                put("table", "reminders")
                put("uuid", remUuid)
                put("updated_at", 104L)
                put("deleted", 0L)
                put("data", buildJsonObject {
                    put("task_uuid", taskUuid)
                    put("minutes", 15L)
                    put("snooze", 5L)
                })
            })
            add(buildJsonObject {
                put("table", "subs")
                put("uuid", subUuid)
                put("updated_at", 105L)
                put("deleted", 0L)
                put("data", buildJsonObject {
                    put("task_uuid", taskUuid)
                    put("title", "去超市")
                    put("done", 1L)
                    put("sort", 0L)
                })
            })
            add(buildJsonObject {
                put("table", "habits")
                put("uuid", habitUuid)
                put("updated_at", 106L)
                put("deleted", 0L)
                put("data", buildJsonObject {
                    put("title", "喝水")
                    put("description", "每天8杯")
                    put("icon", 5L)
                    put("color", 0xFF00AAFFL)
                    put("period_tag", 1L)
                    put("freq_type", 1L)
                    put("freq_value", 1L)
                    put("target_count", 8L)
                    put("unit", "杯")
                    put("remind_time", 540L)
                    put("start_date", 20261125L)
                    put("archived", 0L)
                    put("sort", 2L)
                    put("created", 100L)
                })
            })
            add(buildJsonObject {
                put("table", "habit_logs")
                put("uuid", habitLogUuid)
                put("updated_at", 107L)
                put("deleted", 0L)
                put("data", buildJsonObject {
                    put("habit_uuid", habitUuid)
                    put("log_date", 20261125L)
                    put("count", 4L)
                    put("memo", "上午完成4杯")
                    put("created", 105L)
                })
            })
            add(buildJsonObject {
                put("table", "notes")
                put("uuid", noteUuid)
                put("updated_at", 108L)
                put("deleted", 0L)
                put("data", buildJsonObject {
                    put("list_uuid", unfiledListUuid)
                    put("title", "会议纪要")
                    put("body", "# 重点")
                    put("url", "https://example.com")
                    put("created", 100L)
                    put("updated", 108L)
                    put("body_format", "markdown")
                    put("pin", 1L)
                })
            })
            add(buildJsonObject {
                put("table", "attachments")
                put("uuid", attNoteUuid)
                put("updated_at", 109L)
                put("deleted", 0L)
                put("data", buildJsonObject {
                    put("note_uuid", noteUuid)
                    put("idea_uuid", JsonNull)
                    put("path", "audio/rec.wav")
                    put("mime", "audio/wav")
                    put("size", 1024L)
                    put("duration", 4200L)
                    put("sort", 0L)
                    put("sha256", dummySha)
                })
            })
            add(buildJsonObject {
                put("table", "attachments")
                put("uuid", attIdeaUuid)
                put("updated_at", 110L)
                put("deleted", 0L)
                put("data", buildJsonObject {
                    put("note_uuid", JsonNull)
                    put("idea_uuid", ideaUuid)
                    put("path", "images/pic.png")
                    put("mime", "image/png")
                    put("size", 2048L)
                    put("duration", 0L)
                    put("sort", 1L)
                    put("sha256", dummySha)
                })
            })
        }

        val pushResp = pushChanges(t1, "dev-1", changes)
        assertEquals(10L, pushResp["latest_seq"]!!.jsonPrimitive.long)
        assertEquals(10, pushResp["accepted"]!!.jsonArray.size)
        assertEquals(0, pushResp["rejected"]!!.jsonArray.size)

        val pulled = pullChanges(t2, sinceSeq = 0L)
        assertEquals(10L, pulled["latest_seq"]!!.jsonPrimitive.long)
        assertFalse(pulled["has_more"]!!.jsonPrimitive.boolean)
        val rows = pulled["changes"]!!.jsonArray.map { it.jsonObject }
        assertEquals(10, rows.size)

        // Ensure strictly monotonic server_seq and zero _id leakage
        assertEquals((1L..10L).toList(), rows.map { it["server_seq"]!!.jsonPrimitive.long })
        for (row in rows) {
            val data = row["data"]!!.jsonObject
            assertFalse("_id" in data)
            assertFalse("task" in data)
            assertFalse("habit" in data)
            assertFalse("note" in data && row["table"]!!.jsonPrimitive.content == "attachments")
            assertFalse("idea" in data)
            assertFalse("list_id" in data)
        }

        val byUuid = rows.associateBy { it["uuid"]!!.jsonPrimitive.content }
        val taskData = byUuid[taskUuid]!!["data"]!!.jsonObject
        assertEquals("买牛奶", taskData["title"]!!.jsonPrimitive.content)
        assertEquals(3000L, taskData["end"]!!.jsonPrimitive.long)
        assertEquals(JsonNull, taskData["completed"])
        assertEquals(listUuid, taskData["list_uuid"]!!.jsonPrimitive.content)

        val noteData = byUuid[noteUuid]!!["data"]!!.jsonObject
        assertEquals(unfiledListUuid, noteData["list_uuid"]!!.jsonPrimitive.content)
        assertEquals("markdown", noteData["body_format"]!!.jsonPrimitive.content)
        assertEquals(1L, noteData["pin"]!!.jsonPrimitive.long)

        val attNoteData = byUuid[attNoteUuid]!!["data"]!!.jsonObject
        assertEquals(noteUuid, attNoteData["note_uuid"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, attNoteData["idea_uuid"])
        assertEquals(dummySha, attNoteData["sha256"]!!.jsonPrimitive.content)
    }

    // 4. Clock-Skew / server_seq Monotonic Pull & Pagination
    @Test
    fun clockSkewPreventedAndPaginationCursorWorks() {
        val devA = register("skew@example.com", deviceId = "dev-a")["access_token"]!!.jsonPrimitive.content
        val devB = login("skew@example.com", deviceId = "dev-b")["access_token"]!!.jsonPrimitive.content

        // Device A pushes with updated_at = 2000 -> server_seq = 1
        val p1 = pushChanges(
            devA,
            "dev-a",
            buildJsonArray {
                add(ideaChange("idea-a", "future clock", updatedAt = 2000L, created = 2000L))
            },
        )
        assertEquals(1L, p1["latest_seq"]!!.jsonPrimitive.long)

        // Device B has skewed clock in the past (updated_at = 500 < 2000) -> server_seq = 2
        val p2 = pushChanges(
            devB,
            "dev-b",
            buildJsonArray {
                add(ideaChange("idea-b", "past clock", updatedAt = 500L, created = 500L))
            },
        )
        assertEquals(2L, p2["latest_seq"]!!.jsonPrimitive.long)

        // Device A pulls since_seq = 1 -> must receive idea-b despite 500 < 2000
        val pullA = pullChanges(devA, sinceSeq = 1L)
        val changesA = pullA["changes"]!!.jsonArray
        assertEquals(1, changesA.size)
        assertEquals("idea-b", changesA[0].jsonObject["uuid"]!!.jsonPrimitive.content)

        // Push 13 more items (total 15) and paginate with limit = 6 -> 6, 6, 3
        val batch = buildJsonArray {
            for (i in 1..13) {
                add(ideaChange("idea-page-$i", "item $i", updatedAt = 3000L + i, created = 3000L + i))
            }
        }
        pushChanges(devA, "dev-a", batch)

        val collected = ArrayList<String>()
        var cursor = 0L
        val page1 = pullChanges(devB, sinceSeq = cursor, limit = 6)
        assertTrue(page1["has_more"]!!.jsonPrimitive.boolean)
        assertEquals(6L, page1["latest_seq"]!!.jsonPrimitive.long)
        page1["changes"]!!.jsonArray.forEach { collected += it.jsonObject["uuid"]!!.jsonPrimitive.content }
        cursor = page1["latest_seq"]!!.jsonPrimitive.long

        val page2 = pullChanges(devB, sinceSeq = cursor, limit = 6)
        assertTrue(page2["has_more"]!!.jsonPrimitive.boolean)
        assertEquals(12L, page2["latest_seq"]!!.jsonPrimitive.long)
        page2["changes"]!!.jsonArray.forEach { collected += it.jsonObject["uuid"]!!.jsonPrimitive.content }
        cursor = page2["latest_seq"]!!.jsonPrimitive.long

        val page3 = pullChanges(devB, sinceSeq = cursor, limit = 6)
        assertFalse(page3["has_more"]!!.jsonPrimitive.boolean)
        assertEquals(15L, page3["latest_seq"]!!.jsonPrimitive.long)
        page3["changes"]!!.jsonArray.forEach { collected += it.jsonObject["uuid"]!!.jsonPrimitive.content }

        assertEquals(15, collected.size)
        assertEquals(15, collected.toSet().size)
    }

    // 5. LWW, Tombstone & Resurrection, Tie-Break, Idempotency & Atomic Rollback
    @Test
    fun lwwTombstoneTieBreakIdempotencyAndBatchRollback() {
        val token = register("lww@example.com")["access_token"]!!.jsonPrimitive.content

        // Initial push (seq = 1)
        val first = pushChanges(
            token,
            "dev-1",
            buildJsonArray {
                add(ideaChange("idea-1", "v1", updatedAt = 1000L, created = 100L))
            },
        )
        assertEquals(1L, first["latest_seq"]!!.jsonPrimitive.long)

        // Idempotent retry (same updated_at and canonical payload) -> accepted WITHOUT bumping server_seq
        val retry = pushChanges(
            token,
            "dev-1",
            buildJsonArray {
                add(ideaChange("idea-1", "v1", updatedAt = 1000L, created = 100L))
            },
        )
        assertEquals(1L, retry["latest_seq"]!!.jsonPrimitive.long)
        assertEquals(1, retry["accepted"]!!.jsonArray.size)
        assertEquals(1L, retry["accepted"]!!.jsonArray[0].jsonObject["server_seq"]!!.jsonPrimitive.long)

        // Older updated_at rejected with server's authoritative row
        val stale = pushChanges(
            token,
            "dev-1",
            buildJsonArray {
                add(ideaChange("idea-1", "stale", updatedAt = 900L, created = 100L))
            },
        )
        assertEquals(0, stale["accepted"]!!.jsonArray.size)
        assertEquals(1, stale["rejected"]!!.jsonArray.size)
        assertEquals("v1", stale["rejected"]!!.jsonArray[0].jsonObject["data"]!!.jsonObject["content"]!!.jsonPrimitive.content)

        // Equal updated_at with differing payload: deterministic lexicographical tie-break ("v2" > "v1")
        val tieWin = pushChanges(
            token,
            "dev-1",
            buildJsonArray {
                add(ideaChange("idea-1", "v2", updatedAt = 1000L, created = 100L))
            },
        )
        assertEquals(1, tieWin["accepted"]!!.jsonArray.size)
        assertEquals(2L, tieWin["latest_seq"]!!.jsonPrimitive.long)

        val tieLose = pushChanges(
            token,
            "dev-1",
            buildJsonArray {
                add(ideaChange("idea-1", "v0", updatedAt = 1000L, created = 100L))
            },
        )
        assertEquals(1, tieLose["rejected"]!!.jsonArray.size)
        assertEquals("v2", tieLose["rejected"]!!.jsonArray[0].jsonObject["data"]!!.jsonObject["content"]!!.jsonPrimitive.content)

        // Tombstone at 2000 wins, then resurrection (deleted=0) at 3000 wins
        pushChanges(
            token,
            "dev-1",
            buildJsonArray {
                add(ideaChange("idea-1", "v2", updatedAt = 2000L, created = 100L, deleted = 2000L))
            },
        )
        val afterDelete = pullChanges(token, sinceSeq = 2L)["changes"]!!.jsonArray.single().jsonObject
        assertEquals(2000L, afterDelete["deleted"]!!.jsonPrimitive.long)

        pushChanges(
            token,
            "dev-1",
            buildJsonArray {
                add(ideaChange("idea-1", "resurrected", updatedAt = 3000L, created = 100L, deleted = 0L))
            },
        )
        val afterResurrect = pullChanges(token, sinceSeq = 3L)["changes"]!!.jsonArray.single().jsonObject
        assertEquals(0L, afterResurrect["deleted"]!!.jsonPrimitive.long)
        assertEquals("resurrected", afterResurrect["data"]!!.jsonObject["content"]!!.jsonPrimitive.content)

        // Invalid table name in batch ("tags") must return 400 and roll back the valid first item in the same batch
        val badBatch = buildJsonObject {
            put("device_id", "dev-1")
            put("changes", buildJsonArray {
                add(ideaChange("idea-rollback", "should not persist", updatedAt = 4000L, created = 100L))
                add(buildJsonObject {
                    put("table", "tags")
                    put("uuid", "tag-1")
                    put("updated_at", 4000L)
                    put("deleted", 0L)
                    put("data", buildJsonObject { put("name", "bad") })
                })
            })
        }.toString()
        val (badStatus, _) = request("POST", "/api/v1/sync/push", badBatch, token = token)
        assertEquals(400, badStatus)

        val postRollback = pullChanges(token, sinceSeq = 4L)
        assertEquals(0, postRollback["changes"]!!.jsonArray.size)
        assertEquals(4L, postRollback["latest_seq"]!!.jsonPrimitive.long)
    }

    // 6. habit_logs Concurrent MAX(count) & Divergent UUID Merge
    @Test
    fun habitLogsConcurrentMaxCountAndDivergentUuidMerge() {
        val devA = register("habit@example.com", deviceId = "dev-a")["access_token"]!!.jsonPrimitive.content
        val devB = login("habit@example.com", deviceId = "dev-b")["access_token"]!!.jsonPrimitive.content

        // Case 1: L_A (count=2 @ t=1000), then L_B (count=5 @ t=1400) -> L_B accepted with canonical_uuid = L_A, count=5
        val rA1 = pushChanges(
            devA,
            "dev-a",
            buildJsonArray {
                add(habitLogChange("L_A", "H_1", 20261125L, count = 2L, updatedAt = 1000L))
            },
        )
        assertEquals(1, rA1["accepted"]!!.jsonArray.size)

        val rB1 = pushChanges(
            devB,
            "dev-b",
            buildJsonArray {
                add(habitLogChange("L_B", "H_1", 20261125L, count = 5L, updatedAt = 1400L))
            },
        )
        assertEquals(1, rB1["accepted"]!!.jsonArray.size)
        val accB1 = rB1["accepted"]!!.jsonArray[0].jsonObject
        assertEquals("L_B", accB1["uuid"]!!.jsonPrimitive.content)
        assertEquals("L_A", accB1["canonical_uuid"]!!.jsonPrimitive.content)

        // Only 1 row exists on server for (H_1, 20261125), with uuid = L_A and count = 5
        val pullAfter1 = pullChanges(devA, sinceSeq = 1L)
        val logs1 = pullAfter1["changes"]!!.jsonArray
        assertEquals(1, logs1.size)
        assertEquals("L_A", logs1[0].jsonObject["uuid"]!!.jsonPrimitive.content)
        assertEquals(5L, logs1[0].jsonObject["data"]!!.jsonObject["count"]!!.jsonPrimitive.long)

        // Case 2: L_C (count=5 @ t=1000), then L_D (count=2 @ t=1400) -> L_D rejected with canonical uuid L_C & client_uuid L_D
        pushChanges(
            devA,
            "dev-a",
            buildJsonArray {
                add(habitLogChange("L_C", "H_2", 20261125L, count = 5L, updatedAt = 1000L))
            },
        )
        val rD = pushChanges(
            devB,
            "dev-b",
            buildJsonArray {
                add(habitLogChange("L_D", "H_2", 20261125L, count = 2L, updatedAt = 1400L))
            },
        )
        assertEquals(0, rD["accepted"]!!.jsonArray.size)
        assertEquals(1, rD["rejected"]!!.jsonArray.size)
        val rejD = rD["rejected"]!!.jsonArray[0].jsonObject
        assertEquals("L_C", rejD["uuid"]!!.jsonPrimitive.content)
        assertEquals("L_D", rejD["client_uuid"]!!.jsonPrimitive.content)
        assertEquals(5L, rejD["data"]!!.jsonObject["count"]!!.jsonPrimitive.long)

        // Case 3: Outside 1000ms window -> standard LWW applies (explicit decrement from 5 to 2 at t=5000)
        val rDec = pushChanges(
            devA,
            "dev-a",
            buildJsonArray {
                add(habitLogChange("L_C", "H_2", 20261125L, count = 2L, updatedAt = 5000L))
            },
        )
        assertEquals(1, rDec["accepted"]!!.jsonArray.size)
        val pulledH2 = pullChanges(devB, sinceSeq = 4L)["changes"]!!.jsonArray.single().jsonObject
        assertEquals(2L, pulledH2["data"]!!.jsonObject["count"]!!.jsonPrimitive.long)
    }

    // 7. Multi-Account Isolation
    @Test
    fun multiAccountStrictIsolation() {
        val accA = register("userA@example.com", deviceId = "dev-a")["access_token"]!!.jsonPrimitive.content
        val accB = register("userB@example.com", deviceId = "dev-b")["access_token"]!!.jsonPrimitive.content

        val sharedUuid = "same-uuid-across-tenants"
        pushChanges(
            accA,
            "dev-a",
            buildJsonArray { add(ideaChange(sharedUuid, "A private", updatedAt = 2000L, created = 100L)) },
        )
        pushChanges(
            accB,
            "dev-b",
            buildJsonArray { add(ideaChange(sharedUuid, "B private", updatedAt = 1000L, created = 100L)) },
        )

        val pullA = pullChanges(accA)["changes"]!!.jsonArray
        val pullB = pullChanges(accB)["changes"]!!.jsonArray
        assertEquals(1, pullA.size)
        assertEquals(1, pullB.size)
        assertEquals("A private", pullA[0].jsonObject["data"]!!.jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals("B private", pullB[0].jsonObject["data"]!!.jsonObject["content"]!!.jsonPrimitive.content)

        // Account B cannot revoke Account A's device
        assertEquals(404, request("DELETE", "/api/v1/auth/devices/dev-a", token = accB).first)

        // Media isolation: A uploads blob, B sees missing and gets 404 on GET
        val blob = "tenant-a-secret-audio".toByteArray()
        val sha = sha256Hex(blob)
        val (putStatus, _) = putMedia(accA, sha, blob)
        assertEquals(200, putStatus)

        val (exBStatus, exBJson) = request(
            "POST",
            "/api/v1/media/exists",
            """{"sha256s":["$sha"]}""",
            token = accB,
        )
        assertEquals(200, exBStatus)
        assertEquals(0, exBJson["existing"]!!.jsonArray.size)
        assertEquals(sha, exBJson["missing"]!!.jsonArray[0].jsonPrimitive.content)

        val (getBStatus, _) = getMedia(accB, sha)
        assertEquals(404, getBStatus)
    }

    // 8. Concurrent Multi-Device Stress
    @Test
    fun concurrentMultiDevicePushAndPullStress() {
        val tokens = (0 until 4).map { idx ->
            if (idx == 0) {
                register("stress@example.com", deviceId = "dev-$idx")["access_token"]!!.jsonPrimitive.content
            } else {
                login("stress@example.com", deviceId = "dev-$idx")["access_token"]!!.jsonPrimitive.content
            }
        }
        val otherToken = register("stress2@example.com", deviceId = "dev-x")["access_token"]!!.jsonPrimitive.content

        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = ArrayList<Callable<Unit>>()
            // 4 pusher threads (each pushes 15 ideas across 5 batches)
            for (worker in 0 until 4) {
                tasks += Callable {
                    val tok = tokens[worker]
                    for (b in 0 until 5) {
                        val arr = buildJsonArray {
                            for (j in 0 until 3) {
                                val id = "stress-$worker-$b-$j"
                                add(ideaChange(id, "payload-$id", updatedAt = 10_000L + b * 10 + j, created = 5_000L))
                            }
                        }
                        val res = pushChanges(tok, "dev-$worker", arr)
                        assertEquals(3, res["accepted"]!!.jsonArray.size)
                    }
                }
            }
            // 4 puller threads hammering pull concurrently (3 on same account, 1 on other account)
            for (worker in 0 until 4) {
                tasks += Callable {
                    val tok = if (worker < 3) tokens[worker] else otherToken
                    var lastSeen = 0L
                    repeat(12) {
                        val res = pullChanges(tok, sinceSeq = lastSeen, limit = 10)
                        val seq = res["latest_seq"]!!.jsonPrimitive.long
                        assertTrue(seq >= lastSeen, "latest_seq regressed: $seq < $lastSeen")
                        lastSeen = seq
                        if (worker == 3) {
                            assertEquals(0, res["changes"]!!.jsonArray.size)
                        }
                    }
                }
            }
            val futures = pool.invokeAll(tasks)
            for (f in futures) {
                f.get()
            }
        } finally {
            pool.shutdownNow()
        }

        // Verify all 60 items exist with strictly unique sequential server_seq 1..60
        val finalPull = pullChanges(tokens[0], sinceSeq = 0L, limit = 100)
        assertEquals(60L, finalPull["latest_seq"]!!.jsonPrimitive.long)
        assertFalse(finalPull["has_more"]!!.jsonPrimitive.boolean)
        val seqs = finalPull["changes"]!!.jsonArray.map { it.jsonObject["server_seq"]!!.jsonPrimitive.long }
        assertEquals((1L..60L).toList(), seqs)
    }

    // 9. Media SHA-256 Check, Streaming Put/Get & Integrity
    @Test
    fun mediaExistsStreamingPutGetAndValidation() {
        // Use a dedicated server with 256 KB max media limit to test 413 cleanly
        server.stop()
        val smallDir = tempFolder.newFolder("media-limit-data").toPath()
        server = startServer(smallDir, maxMediaBytes = 300_000L)

        val token = register("media@example.com")["access_token"]!!.jsonPrimitive.content

        // Binary payload > 256 KB (larger than 64 KB server streaming buffer)
        val bytes = Random(42).nextBytes(280_000)
        val sha = sha256Hex(bytes)

        // exists before upload -> missing
        val (ex1Status, ex1Json) = request("POST", "/api/v1/media/exists", """{"sha256s":["$sha","$sha"]}""", token = token)
        assertEquals(200, ex1Status)
        assertEquals(0, ex1Json["existing"]!!.jsonArray.size)
        assertEquals(1, ex1Json["missing"]!!.jsonArray.size)
        assertEquals(sha, ex1Json["missing"]!!.jsonArray[0].jsonPrimitive.content)

        // Bad hashes -> 400
        assertEquals(400, putMedia(token, "not-a-hash", bytes).first)
        assertEquals(400, putMedia(token, sha.uppercase(), bytes).first)
        assertEquals(400, putMedia(token, "../$sha", bytes).first)

        // Digest mismatch -> 400
        val wrongSha = if (sha.startsWith("0")) "1" + sha.substring(1) else "0" + sha.substring(1)
        val (mismatchStatus, _) = putMedia(token, wrongSha, bytes)
        assertEquals(400, mismatchStatus)

        // Wrong Content-Length over raw socket -> 400
        val rawStatus = sendPutWithExplicitContentLength(
            port = server.port,
            token = token,
            sha256 = sha,
            declaredLength = bytes.size + 100L,
            actualBytes = bytes.copyOf(1024),
        )
        assertEquals(400, rawStatus)

        // Oversized payload (> 300_000) -> 413
        val oversized = Random(99).nextBytes(310_000)
        val oversizedSha = sha256Hex(oversized)
        val (tooLargeStatus, tooLargeBody) = putMedia(token, oversizedSha, oversized)
        assertEquals(413, tooLargeStatus)
        assertEquals("payload_too_large", Json.parseToJsonElement(tooLargeBody).jsonObject["error"]!!.jsonPrimitive.content)

        // Valid upload -> 200
        val (putStatus, putBody) = putMedia(token, sha, bytes)
        assertEquals(200, putStatus)
        val putJson = Json.parseToJsonElement(putBody).jsonObject
        assertEquals(sha, putJson["sha256"]!!.jsonPrimitive.content)
        assertEquals(bytes.size.toLong(), putJson["size"]!!.jsonPrimitive.long)

        // exists after upload -> existing
        val (ex2Status, ex2Json) = request("POST", "/api/v1/media/exists", """{"sha256s":["$sha"]}""", token = token)
        assertEquals(200, ex2Status)
        assertEquals(sha, ex2Json["existing"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals(0, ex2Json["missing"]!!.jsonArray.size)

        // GET streams exact 280,000 bytes
        val (getStatus, downloaded) = getMedia(token, sha)
        assertEquals(200, getStatus)
        assertContentEquals(bytes, downloaded)
    }

    // 10. Tier 5 Adversarial Tests (G3, G5, G7)
    @Test
    fun habitLogsTombstoneInside1000msWindowIsNotResurrected() {
        val devA = register("hl-tomb@example.com", deviceId = "dev-a")["access_token"]!!.jsonPrimitive.content
        val devB = login("hl-tomb@example.com", deviceId = "dev-b")["access_token"]!!.jsonPrimitive.content

        // Active check-in count=5 @ t=20_000
        val p1 = pushChanges(
            devA,
            "dev-a",
            buildJsonArray {
                add(habitLogChange("log-x", "h1", 20261127L, count = 5L, updatedAt = 20_000L, deleted = 0L))
            },
        )
        assertEquals(1, p1["accepted"]!!.jsonArray.size)

        // Newer explicit tombstone within 200ms (< 1000ms) must NOT be resurrected
        val p2 = pushChanges(
            devB,
            "dev-b",
            buildJsonArray {
                add(habitLogChange("log-x", "h1", 20261127L, count = 0L, updatedAt = 20_200L, deleted = 20_200L))
            },
        )
        assertEquals(1, p2["accepted"]!!.jsonArray.size)
        val afterDelete = pullChanges(devA, sinceSeq = 1L)["changes"]!!.jsonArray.single().jsonObject
        assertEquals(20_200L, afterDelete["deleted"]!!.jsonPrimitive.long)

        // Older active push arriving AFTER newer tombstone must be rejected and keep tombstone
        val stale = pushChanges(
            devA,
            "dev-a",
            buildJsonArray {
                add(habitLogChange("log-y", "h1", 20261127L, count = 5L, updatedAt = 20_000L, deleted = 0L))
            },
        )
        assertEquals(1, stale["rejected"]!!.jsonArray.size)
        assertEquals(20_200L, stale["rejected"]!!.jsonArray[0].jsonObject["deleted"]!!.jsonPrimitive.long)
    }

    @Test
    fun attachmentPathTraversalAndUnfiledListTombstoneRejectedSafely() {
        val token = register("sec@example.com", deviceId = "dev-a")["access_token"]!!.jsonPrimitive.content
        val sha = "b".repeat(64)

        for (badPath in listOf("../../escape.txt", "/etc/passwd", "C:\\evil.png", "sub/../evil.txt", "..", "")) {
            val payload = buildJsonObject {
                put("device_id", "dev-a")
                put("changes", buildJsonArray {
                    add(buildJsonObject {
                        put("table", "attachments")
                        put("uuid", "att-bad-${badPath.hashCode()}")
                        put("updated_at", 1000L)
                        put("deleted", 0L)
                        put("data", buildJsonObject {
                            put("note_uuid", JsonNull)
                            put("idea_uuid", "idea-1")
                            put("path", badPath)
                            put("mime", "text/plain")
                            put("size", 10L)
                            put("duration", 0L)
                            put("sort", 0L)
                            put("sha256", sha)
                        })
                    })
                })
            }.toString()
            val (status, _) = request("POST", "/api/v1/sync/push", payload, token = token)
            assertEquals(400, status, "Unsafe attachment path '$badPath' should return 400")
        }

        // UNFILED_LIST_UUID tombstone push is rejected and stays deleted=0
        val unfiledUuid = SyncService.UNFILED_LIST_UUID
        val res = pushChanges(
            token,
            "dev-a",
            buildJsonArray {
                add(buildJsonObject {
                    put("table", "lists")
                    put("uuid", unfiledUuid)
                    put("updated_at", 50_000L)
                    put("deleted", 50_000L)
                    put("data", buildJsonObject {
                        put("name", "未分类")
                        put("color", 0L)
                        put("icon", 0L)
                        put("grp", "")
                        put("sort", 0L)
                        put("pin", 0L)
                        put("default_kind", 2L)
                    })
                })
            },
        )
        assertEquals(0, res["accepted"]!!.jsonArray.size)
        assertEquals(1, res["rejected"]!!.jsonArray.size)
        assertEquals(0L, res["rejected"]!!.jsonArray[0].jsonObject["deleted"]!!.jsonPrimitive.long)
    }

    private fun projectSyncChange(
        uuid: String,
        title: String,
        updatedAt: Long,
        deleted: Long = 0L,
        created: Long = updatedAt,
    ): JsonObject = buildJsonObject {
        put("table", "projects")
        put("uuid", uuid)
        put("updated_at", updatedAt)
        put("deleted", deleted)
        put("data", buildJsonObject {
            put("title", title)
            put("description", "")
            put("color", 1L)
            put("icon", 0L)
            put("target_date", JsonNull)
            put("status", 0L)
            put("pin", 0L)
            put("sort", 0L)
            put("created", created)
        })
    }

    private fun taskSyncChange(
        uuid: String,
        title: String,
        updatedAt: Long,
        deleted: Long = 0L,
        projectUuid: String?,
        created: Long = updatedAt,
    ): JsonObject = buildJsonObject {
        put("table", "tasks")
        put("uuid", uuid)
        put("updated_at", updatedAt)
        put("deleted", deleted)
        put("data", buildJsonObject {
            put("title", title)
            put("done", 0L)
            put("created", created)
            put("due", JsonNull)
            put("end", JsonNull)
            put("note", "")
            put("priority", 0L)
            put("completed", JsonNull)
            put("list_uuid", JsonNull)
            put("remind", JsonNull)
            put("private", 0L)
            if (projectUuid == null) put("project_uuid", JsonNull) else put("project_uuid", projectUuid)
            put("sort", 0L)
        })
    }

    @Test
    fun legacyWindowsClientCannotDeleteProjectsOrUnlinkProjectTasks() {
        val seedReg = register("mixed@example.com", deviceId = "android-legacy-1", deviceName = "Pixel 9")
        val oldAndroidToken = seedReg["access_token"]!!.jsonPrimitive.content
        val legacyWinLogin = login("mixed@example.com", deviceId = "windows-legacy-1", deviceName = "Windows 11")
        val legacyWinToken = legacyWinLogin["access_token"]!!.jsonPrimitive.content

        // 旧 Android（device_id 不以 windows- 开头、设备名不含 windows、无 protocol_version）创建项目与关联任务
        val seeded = pushChanges(
            oldAndroidToken,
            "android-legacy-1",
            buildJsonArray {
                add(projectSyncChange("p-mixed-safe", "安全项目", updatedAt = 1000L, created = 1000L))
                add(taskSyncChange("t-mixed-safe", "原始任务", updatedAt = 1001L, projectUuid = "p-mixed-safe"))
            },
        )
        assertEquals(2, seeded["accepted"]!!.jsonArray.size)
        assertEquals(0, seeded["rejected"]!!.jsonArray.size)

        // 旧 Windows 启动清理：推送项目软删墓碑 + 任务 project_uuid = null，两项均应被拒绝并返回存活原行
        val rejected = pushChanges(
            legacyWinToken,
            "windows-legacy-1",
            buildJsonArray {
                add(projectSyncChange("p-mixed-safe", "安全项目", updatedAt = 9000L, deleted = 9000L, created = 1000L))
                add(taskSyncChange("t-mixed-safe", "原始任务", updatedAt = 9001L, projectUuid = null))
            },
        )
        assertEquals(0, rejected["accepted"]!!.jsonArray.size)
        val rejectedRows = rejected["rejected"]!!.jsonArray
        assertEquals(2, rejectedRows.size)
        val rejectedProject = rejectedRows.single {
            it.jsonObject["table"]!!.jsonPrimitive.content == "projects"
        }.jsonObject
        assertEquals("p-mixed-safe", rejectedProject["uuid"]!!.jsonPrimitive.content)
        assertEquals(0L, rejectedProject["deleted"]!!.jsonPrimitive.long)
        assertEquals(1000L, rejectedProject["updated_at"]!!.jsonPrimitive.long)
        assertEquals("安全项目", rejectedProject["data"]!!.jsonObject["title"]!!.jsonPrimitive.content)
        val rejectedTask = rejectedRows.single {
            it.jsonObject["table"]!!.jsonPrimitive.content == "tasks"
        }.jsonObject
        assertEquals("t-mixed-safe", rejectedTask["uuid"]!!.jsonPrimitive.content)
        assertEquals(1001L, rejectedTask["updated_at"]!!.jsonPrimitive.long)
        assertEquals("p-mixed-safe", rejectedTask["data"]!!.jsonObject["project_uuid"]!!.jsonPrimitive.content)

        // 旧 Windows 对普通任务字段的正常编辑（保留原 project_uuid）必须放行
        val edited = pushChanges(
            legacyWinToken,
            "windows-legacy-1",
            buildJsonArray {
                add(taskSyncChange("t-mixed-safe", "旧 Windows 改标题", updatedAt = 10_000L, projectUuid = "p-mixed-safe"))
            },
        )
        assertEquals(1, edited["accepted"]!!.jsonArray.size)
        assertEquals(0, edited["rejected"]!!.jsonArray.size)

        // 仅凭 device_name 含 windows 的旧客户端同样被识别为旧版 Windows
        val nameOnlyLogin = login("mixed@example.com", deviceId = "desktop-name-only-1", deviceName = "My Windows PC")
        val nameOnlyToken = nameOnlyLogin["access_token"]!!.jsonPrimitive.content
        val nameOnlyRejected = pushChanges(
            nameOnlyToken,
            "desktop-name-only-1",
            buildJsonArray {
                add(projectSyncChange("p-mixed-safe", "安全项目", updatedAt = 11_000L, deleted = 11_000L, created = 1000L))
                add(taskSyncChange("t-mixed-safe", "旧 Windows 改标题", updatedAt = 11_001L, projectUuid = null))
            },
        )
        assertEquals(0, nameOnlyRejected["accepted"]!!.jsonArray.size)
        assertEquals(2, nameOnlyRejected["rejected"]!!.jsonArray.size)

        val afterProtected = pullChanges(oldAndroidToken, sinceSeq = 0L)
        val pulledProject = afterProtected["changes"]!!.jsonArray.map { it.jsonObject }
            .single { it["table"]!!.jsonPrimitive.content == "projects" && it["uuid"]!!.jsonPrimitive.content == "p-mixed-safe" }
        assertEquals(0L, pulledProject["deleted"]!!.jsonPrimitive.long)
        val pulledTask = afterProtected["changes"]!!.jsonArray.map { it.jsonObject }
            .single { it["table"]!!.jsonPrimitive.content == "tasks" && it["uuid"]!!.jsonPrimitive.content == "t-mixed-safe" }
        assertEquals(10_000L, pulledTask["updated_at"]!!.jsonPrimitive.long)
        assertEquals("旧 Windows 改标题", pulledTask["data"]!!.jsonObject["title"]!!.jsonPrimitive.content)
        assertEquals("p-mixed-safe", pulledTask["data"]!!.jsonObject["project_uuid"]!!.jsonPrimitive.content)

        // 新版 Windows（protocol_version = 2）显式删除项目/解绑任务应正常放行
        val newWinLogin = login("mixed@example.com", deviceId = "windows-new-1", deviceName = "Windows 11")
        val newWinToken = newWinLogin["access_token"]!!.jsonPrimitive.content
        val newWinPush = pushChanges(
            newWinToken,
            "windows-new-1",
            buildJsonArray {
                add(projectSyncChange("p-mixed-safe", "安全项目", updatedAt = 20_000L, deleted = 20_000L, created = 1000L))
                add(taskSyncChange("t-mixed-safe", "旧 Windows 改标题", updatedAt = 20_001L, projectUuid = null))
            },
            protocolVersion = 2L,
        )
        assertEquals(2, newWinPush["accepted"]!!.jsonArray.size)
        assertEquals(0, newWinPush["rejected"]!!.jsonArray.size)

        // 旧 Android（device_id = android-legacy-1、设备名 Pixel 9、无 protocol_version）显式删除项目/解绑任务也应放行
        val oldAndroidSeed = pushChanges(
            oldAndroidToken,
            "android-legacy-1",
            buildJsonArray {
                add(projectSyncChange("p-mixed-android", "Android 项目", updatedAt = 30_000L, created = 30_000L))
                add(taskSyncChange("t-mixed-android", "Android 任务", updatedAt = 30_001L, projectUuid = "p-mixed-android"))
            },
        )
        assertEquals(2, oldAndroidSeed["accepted"]!!.jsonArray.size)
        val oldAndroidDelete = pushChanges(
            oldAndroidToken,
            "android-legacy-1",
            buildJsonArray {
                add(projectSyncChange("p-mixed-android", "Android 项目", updatedAt = 31_000L, deleted = 31_000L, created = 30_000L))
                add(taskSyncChange("t-mixed-android", "Android 任务", updatedAt = 31_001L, projectUuid = null))
            },
        )
        assertEquals(2, oldAndroidDelete["accepted"]!!.jsonArray.size)
        assertEquals(0, oldAndroidDelete["rejected"]!!.jsonArray.size)

        val finalPulled = pullChanges(oldAndroidToken, sinceSeq = 0L)["changes"]!!.jsonArray.map { it.jsonObject }
        val finalProject = finalPulled.single {
            it["table"]!!.jsonPrimitive.content == "projects" && it["uuid"]!!.jsonPrimitive.content == "p-mixed-safe"
        }
        assertEquals(20_000L, finalProject["deleted"]!!.jsonPrimitive.long)
        val finalTask = finalPulled.single {
            it["table"]!!.jsonPrimitive.content == "tasks" && it["uuid"]!!.jsonPrimitive.content == "t-mixed-safe"
        }
        assertTrue(finalTask["data"]!!.jsonObject["project_uuid"] is JsonNull)
        val finalAndroidProject = finalPulled.single {
            it["table"]!!.jsonPrimitive.content == "projects" && it["uuid"]!!.jsonPrimitive.content == "p-mixed-android"
        }
        assertEquals(31_000L, finalAndroidProject["deleted"]!!.jsonPrimitive.long)
        val finalAndroidTask = finalPulled.single {
            it["table"]!!.jsonPrimitive.content == "tasks" && it["uuid"]!!.jsonPrimitive.content == "t-mixed-android"
        }
        assertTrue(finalAndroidTask["data"]!!.jsonObject["project_uuid"] is JsonNull)
    }

    private fun ideaChange(
        uuid: String,
        content: String,
        updatedAt: Long,
        created: Long,
        deleted: Long = 0L,
    ): JsonObject = buildJsonObject {
        put("table", "ideas")
        put("uuid", uuid)
        put("updated_at", updatedAt)
        put("deleted", deleted)
        put("data", buildJsonObject {
            put("content", content)
            put("created", created)
        })
    }

    private fun habitLogChange(
        uuid: String,
        habitUuid: String,
        logDate: Long,
        count: Long,
        updatedAt: Long,
        memo: String = "",
        created: Long = updatedAt,
        deleted: Long = 0L,
    ): JsonObject = buildJsonObject {
        put("table", "habit_logs")
        put("uuid", uuid)
        put("updated_at", updatedAt)
        put("deleted", deleted)
        put("data", buildJsonObject {
            put("habit_uuid", habitUuid)
            put("log_date", logDate)
            put("count", count)
            put("memo", memo)
            put("created", created)
        })
    }

    private fun putMedia(token: String, sha256: String, bytes: ByteArray): Pair<Int, String> {
        val req = HttpRequest.newBuilder()
            .uri(URI.create("${baseUrl()}/api/v1/media/$sha256"))
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/octet-stream")
            .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes))
            .build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
        return resp.statusCode() to resp.body()
    }

    private fun getMedia(token: String, sha256: String): Pair<Int, ByteArray> {
        val req = HttpRequest.newBuilder()
            .uri(URI.create("${baseUrl()}/api/v1/media/$sha256"))
            .header("Authorization", "Bearer $token")
            .GET()
            .build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray())
        return resp.statusCode() to resp.body()
    }

    private fun sendPutWithExplicitContentLength(
        port: Int,
        token: String,
        sha256: String,
        declaredLength: Long,
        actualBytes: ByteArray,
    ): Int {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5000
            val out = socket.getOutputStream()
            val headers = buildString {
                append("PUT /api/v1/media/$sha256 HTTP/1.1\r\n")
                append("Host: 127.0.0.1:$port\r\n")
                append("Authorization: Bearer $token\r\n")
                append("Content-Length: $declaredLength\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(headers.toByteArray(StandardCharsets.US_ASCII))
            out.write(actualBytes)
            out.flush()
            socket.shutdownOutput()

            val respBytes = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            val input = socket.getInputStream()
            while (true) {
                val n = input.read(buf)
                if (n == -1) break
                respBytes.write(buf, 0, n)
            }
            val statusLine = String(respBytes.toByteArray(), StandardCharsets.US_ASCII).lineSequence().firstOrNull() ?: ""
            return statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: -1
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return Crypto.toHex(digest)
    }

    @Test
    fun legacyServerDbWithoutProjectColumnsIsUpgradedInPlace() {
        // 造一个"旧版服务端库"：tasks 无 project_uuid / sort，且没有 projects 表
        val legacyDir = tempFolder.newFolder("legacy-server").toPath()
        java.sql.DriverManager.getConnection("jdbc:sqlite:${legacyDir.resolve("yiqi-server.db")}").use { conn ->
            conn.createStatement().use { st ->
                st.execute("PRAGMA journal_mode=WAL")
                st.execute(
                    "CREATE TABLE accounts (id TEXT PRIMARY KEY, email TEXT NOT NULL UNIQUE, password_hash TEXT NOT NULL, created_at INTEGER NOT NULL)",
                )
                st.execute(
                    "CREATE TABLE devices (account_id TEXT NOT NULL, device_id TEXT NOT NULL, device_name TEXT NOT NULL DEFAULT '', refresh_token_hash TEXT NOT NULL DEFAULT '', refresh_expires_at INTEGER NOT NULL DEFAULT 0, last_sync_at INTEGER NOT NULL DEFAULT 0, last_seen_at INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, revoked_at INTEGER, PRIMARY KEY (account_id, device_id))",
                )
                st.execute("CREATE TABLE seq_counter (account_id TEXT PRIMARY KEY, last_seq INTEGER NOT NULL DEFAULT 0)")
                st.execute(
                    "CREATE TABLE tasks (account_id TEXT NOT NULL, uuid TEXT NOT NULL, server_seq INTEGER NOT NULL, updated_at INTEGER NOT NULL DEFAULT 0, deleted INTEGER NOT NULL DEFAULT 0, title TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL, due INTEGER, \"end\" INTEGER, note TEXT NOT NULL DEFAULT '', priority INTEGER NOT NULL DEFAULT 0, completed INTEGER, list_uuid TEXT, remind INTEGER, private INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (account_id, uuid))",
                )
                st.execute("CREATE INDEX idx_tasks_seq ON tasks(account_id, server_seq)")
                st.execute(
                    "INSERT INTO tasks (account_id, uuid, server_seq, updated_at, deleted, title, done, created, due, note, priority, private) " +
                        "VALUES ('acc-old', 't-old', 5, 100, 0, '旧任务', 0, 100, 200, '', 0, 0)",
                )
                st.execute("INSERT INTO seq_counter (account_id, last_seq) VALUES ('acc-old', 5)")
            }
        }

        // 用新版代码打开同一 DB：initSchema 应幂等补列 + 补建 projects 表
        val upgraded = startServer(legacyDir)
        try {
            java.sql.DriverManager.getConnection("jdbc:sqlite:${legacyDir.resolve("yiqi-server.db")}").use { conn ->
                conn.createStatement().use { st ->
                    val cols = HashSet<String>()
                    st.executeQuery("PRAGMA table_info(tasks)").use { rs ->
                        while (rs.next()) cols += rs.getString(2)
                    }
                    assertTrue("project_uuid" in cols, "旧库 tasks 应自动补 project_uuid 列: $cols")
                    assertTrue("sort" in cols, "旧库 tasks 应自动补 sort 列: $cols")
                    st.executeQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='projects'").use { rs ->
                        assertTrue(rs.next(), "projects 表应被补建")
                    }
                    st.executeQuery("SELECT title FROM tasks WHERE uuid='t-old'").use { rs ->
                        assertTrue(rs.next())
                        assertEquals("旧任务", rs.getString(1), "存量行升级后原样保留")
                    }
                }
            }

            // 升级后的库可正常收 projects 与带 project_uuid/sort 的 tasks
            val reg = register("legacy-upgrade@example.com", targetServer = upgraded)
            val token = reg["access_token"]!!.jsonPrimitive.content
            val payload = buildJsonObject {
                put("device_id", "dev-legacy")
                put("changes", buildJsonArray {
                    add(buildJsonObject {
                        put("table", "projects")
                        put("uuid", "pj-legacy")
                        put("updated_at", 300L)
                        put("deleted", 0L)
                        put("data", buildJsonObject {
                            put("title", "旧库上的新项目")
                            put("description", "")
                            put("color", 1L)
                            put("icon", 0L)
                            put("target_date", JsonNull)
                            put("status", 0L)
                            put("pin", 0L)
                            put("sort", 0L)
                            put("created", 300L)
                        })
                    })
                    add(buildJsonObject {
                        put("table", "tasks")
                        put("uuid", "t-legacy-proj")
                        put("updated_at", 301L)
                        put("deleted", 0L)
                        put("data", buildJsonObject {
                            put("title", "项目主任务")
                            put("done", 0L)
                            put("created", 301L)
                            put("due", JsonNull)
                            put("end", JsonNull)
                            put("note", "")
                            put("priority", 0L)
                            put("completed", JsonNull)
                            put("list_uuid", JsonNull)
                            put("remind", JsonNull)
                            put("private", 0L)
                            put("project_uuid", "pj-legacy")
                            put("sort", 1L)
                        })
                    })
                })
            }.toString()
            val (status, json) = request("POST", "/api/v1/sync/push", payload, token = token, targetServer = upgraded)
            assertEquals(200, status, "升级后的旧库应能接受项目主任务: $json")
            assertEquals(2, json["accepted"]!!.jsonArray.size, "projects 与 tasks 均应接受: $json")
        } finally {
            upgraded.stop()
        }
    }
}
