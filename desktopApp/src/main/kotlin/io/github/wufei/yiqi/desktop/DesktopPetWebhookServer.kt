package io.github.wufei.yiqi.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

data class WebhookThinkingPayload(
    val source: String,
    val message: String,
    val characterHint: String?,
)

data class WebhookAnswerPayload(
    val source: String,
    val title: String,
    val summary: String,
    val fullText: String,
    val characterHint: String?,
    val isError: Boolean,
    val sound: Boolean,
)

data class WebhookNotifyPayload(
    val text: String,
    val action: String?,
    val characterHint: String?,
    val durationMs: Long,
    val sound: Boolean,
)

interface PetWebhookHandler {
    fun statusJson(): JsonObject
    fun onThinking(payload: WebhookThinkingPayload)
    fun onAnswer(payload: WebhookAnswerPayload)
    fun onNotify(payload: WebhookNotifyPayload)
    fun onIdle()
}

/**
 * 意栖桌宠本机 Loopback HTTP Webhook 服务（仅绑定 127.0.0.1）：
 * - GET  /health, /pet/status
 * - POST /pet/thinking  { source, message, character/model }
 * - POST /pet/answer    { source, title, summary/text, fullText, character/model, isError, sound }
 * - POST /pet/notify    { text, action, character/model, durationMs, sound }
 * - POST /pet/idle
 */
class DesktopPetWebhookServer(
    private val handler: PetWebhookHandler,
    private val tokenProvider: () -> String = { "" },
) {
    private var server: HttpServer? = null
    private var executor: ExecutorService? = null

    @Volatile
    var boundPort: Int = -1
        private set

    fun start(port: Int): Result<Int> = runCatching {
        stop()
        val srv = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 16)
        val threadCounter = AtomicInteger(0)
        val exec = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "yiqi-pet-webhook-${threadCounter.incrementAndGet()}").apply { isDaemon = true }
        }
        srv.executor = exec

        srv.createContext("/health") { ex -> handleStatus(ex) }
        srv.createContext("/pet/status") { ex -> handleStatus(ex) }
        srv.createContext("/pet/thinking") { ex -> handlePost(ex, ::dispatchThinking) }
        srv.createContext("/pet/answer") { ex -> handlePost(ex, ::dispatchAnswer) }
        srv.createContext("/pet/notify") { ex -> handlePost(ex, ::dispatchNotify) }
        srv.createContext("/pet/idle") { ex -> handleIdle(ex) }

        srv.start()
        server = srv
        executor = exec
        boundPort = srv.address.port
        boundPort
    }

    fun stop() {
        runCatching { server?.stop(0) }
        server = null
        runCatching { executor?.shutdownNow() }
        executor = null
        boundPort = -1
    }

    private fun handleStatus(ex: HttpExchange) {
        try {
            if (!ex.requestMethod.equals("GET", ignoreCase = true)) {
                sendJson(ex, 405, buildJsonObject { put("ok", false); put("error", "method not allowed") })
                return
            }
            val payload = buildJsonObject {
                put("ok", true)
                handler.statusJson().forEach { (k, v) -> put(k, v) }
            }
            sendJson(ex, 200, payload)
        } catch (_: Throwable) {
            runCatching { sendJson(ex, 500, buildJsonObject { put("ok", false); put("error", "internal error") }) }
        } finally {
            runCatching { ex.close() }
        }
    }

    private fun handleIdle(ex: HttpExchange) {
        try {
            if (!ex.requestMethod.equals("POST", ignoreCase = true)) {
                sendJson(ex, 405, buildJsonObject { put("ok", false); put("error", "method not allowed") })
                return
            }
            if (!checkOriginAndMediaType(ex, checkContentType = false)) return
            if (!checkAuth(ex)) return
            readLimitedBody(ex) // drain body cleanly
            handler.onIdle()
            sendJson(ex, 200, buildJsonObject { put("ok", true) })
        } catch (_: Throwable) {
            runCatching { sendJson(ex, 500, buildJsonObject { put("ok", false); put("error", "internal error") }) }
        } finally {
            runCatching { ex.close() }
        }
    }

    private fun handlePost(ex: HttpExchange, action: (JsonObject) -> Unit) {
        try {
            if (!ex.requestMethod.equals("POST", ignoreCase = true)) {
                sendJson(ex, 405, buildJsonObject { put("ok", false); put("error", "method not allowed") })
                return
            }
            if (!checkOriginAndMediaType(ex, checkContentType = true)) return
            if (!checkAuth(ex)) return
            val raw = readLimitedBody(ex)
            if (raw == null) {
                sendJson(ex, 413, buildJsonObject { put("ok", false); put("error", "payload too large") })
                return
            }
            val obj = runCatching {
                if (raw.isBlank()) JsonObject(emptyMap())
                else Json.parseToJsonElement(raw).jsonObject
            }.getOrNull()
            if (obj == null) {
                sendJson(ex, 400, buildJsonObject { put("ok", false); put("error", "invalid json") })
                return
            }
            action(obj)
            sendJson(ex, 200, buildJsonObject { put("ok", true) })
        } catch (_: Throwable) {
            runCatching { sendJson(ex, 500, buildJsonObject { put("ok", false); put("error", "internal error") }) }
        } finally {
            runCatching { ex.close() }
        }
    }

    private fun checkOriginAndMediaType(ex: HttpExchange, checkContentType: Boolean): Boolean {
        val origin = ex.requestHeaders.getFirst("Origin")?.trim().orEmpty()
        if (origin.isNotEmpty()) {
            sendJson(ex, 403, buildJsonObject { put("ok", false); put("error", "forbidden origin") })
            return false
        }
        val secFetchSite = ex.requestHeaders.getFirst("Sec-Fetch-Site")?.trim().orEmpty()
        if (secFetchSite.isNotEmpty() && !secFetchSite.equals("none", ignoreCase = true)) {
            sendJson(ex, 403, buildJsonObject { put("ok", false); put("error", "forbidden origin") })
            return false
        }
        if (checkContentType) {
            val ct = ex.requestHeaders.getFirst("Content-Type")?.trim()?.lowercase().orEmpty()
            if (ct.isNotEmpty() && !ct.startsWith("application/json")) {
                sendJson(ex, 415, buildJsonObject { put("ok", false); put("error", "unsupported media type") })
                return false
            }
        }
        return true
    }

    private fun checkAuth(ex: HttpExchange): Boolean {
        val expected = tokenProvider().trim()
        if (expected.isEmpty()) return true
        val authHeader = ex.requestHeaders.getFirst("Authorization")?.trim().orEmpty()
        val xToken = ex.requestHeaders.getFirst("X-Pet-Token")?.trim().orEmpty()
        val bearer = if (authHeader.startsWith("Bearer ", ignoreCase = true)) {
            authHeader.substring(7).trim()
        } else ""
        if (xToken == expected || bearer == expected) return true
        sendJson(ex, 401, buildJsonObject { put("ok", false); put("error", "unauthorized") })
        return false
    }

    private fun dispatchThinking(obj: JsonObject) {
        val source = str(obj, "source") ?: str(obj, "model") ?: "AI"
        val msg = str(obj, "message") ?: str(obj, "text") ?: "$source 正在思考…"
        val hint = str(obj, "character") ?: str(obj, "model") ?: source
        handler.onThinking(WebhookThinkingPayload(source = source, message = msg, characterHint = hint))
    }

    private fun dispatchAnswer(obj: JsonObject) {
        val source = str(obj, "source") ?: str(obj, "model") ?: "AI"
        val title = str(obj, "title") ?: "$source 回答完成"
        val summary = str(obj, "summary") ?: str(obj, "text") ?: str(obj, "message") ?: title
        val fullText = str(obj, "fullText") ?: str(obj, "full_text") ?: ""
        val hint = str(obj, "character") ?: str(obj, "model") ?: source
        val isError = bool(obj, "isError") ?: bool(obj, "error") ?: false
        val sound = bool(obj, "sound") ?: true
        handler.onAnswer(
            WebhookAnswerPayload(
                source = source,
                title = title,
                summary = summary,
                fullText = fullText,
                characterHint = hint,
                isError = isError,
                sound = sound,
            ),
        )
    }

    private fun dispatchNotify(obj: JsonObject) {
        val text = str(obj, "text") ?: str(obj, "message") ?: ""
        val action = str(obj, "action")
        val hint = str(obj, "character") ?: str(obj, "model")
        val durationMs = (longVal(obj, "durationMs") ?: 3600L).coerceIn(500L, 15_000L)
        val sound = bool(obj, "sound") ?: false
        handler.onNotify(
            WebhookNotifyPayload(
                text = text,
                action = action,
                characterHint = hint,
                durationMs = durationMs,
                sound = sound,
            ),
        )
    }

    private fun str(obj: JsonObject, key: String): String? =
        (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    private fun bool(obj: JsonObject, key: String): Boolean? =
        (obj[key] as? JsonPrimitive)?.booleanOrNull

    private fun longVal(obj: JsonObject, key: String): Long? =
        (obj[key] as? JsonPrimitive)?.longOrNull

    private fun readLimitedBody(ex: HttpExchange, maxBytes: Int = 256 * 1024): String? {
        val buf = ByteArray(4096)
        val out = ByteArrayOutputStream()
        var total = 0
        ex.requestBody.use { inp ->
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) return null
                out.write(buf, 0, n)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun sendJson(ex: HttpExchange, status: Int, body: JsonObject) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }
}
