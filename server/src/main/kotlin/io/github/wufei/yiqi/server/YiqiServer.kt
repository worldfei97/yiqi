package io.github.wufei.yiqi.server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class YiqiServer(
    val config: ServerConfig = ServerConfig(),
) : AutoCloseable {
    private val db = ServerDatabase(config.dataDir)
    private val secret = Crypto.loadOrCreateSecret(config.dataDir, config.jwtSecret)
    private val tokenService = Crypto.TokenService(secret)
    private val authService = AuthService(db, tokenService, config)
    private val syncService = SyncService(db, config)
    private val mediaService = MediaService(db, config)

    private var httpServer: HttpServer? = null
    private var executor: ExecutorService? = null

    val port: Int
        get() = httpServer?.address?.port ?: config.port

    fun start(): YiqiServer {
        val server = HttpServer.create(InetSocketAddress(config.host, config.port), 128)
        val pool = Executors.newFixedThreadPool(maxOf(8, Runtime.getRuntime().availableProcessors() * 2))
        server.executor = pool
        server.createContext("/") { exchange -> handleExchange(exchange) }
        server.start()
        httpServer = server
        executor = pool
        return this
    }

    fun stop() {
        httpServer?.stop(0)
        httpServer = null
        executor?.let { pool ->
            pool.shutdown()
            if (!pool.awaitTermination(5, TimeUnit.SECONDS)) {
                pool.shutdownNow()
            }
        }
        executor = null
        db.close()
    }

    override fun close() {
        stop()
    }

    private fun handleExchange(exchange: HttpExchange) {
        try {
            val rawPath = exchange.requestURI.rawPath ?: "/"
            val method = exchange.requestMethod.uppercase()
            when {
                rawPath == "/health" -> {
                    requireMethod(method, "GET")
                    handleHealth(exchange)
                }
                rawPath == "/api/v1/meta" -> {
                    requireMethod(method, "GET")
                    sendJson(exchange, 200, metaJson())
                }
                rawPath == "/api/v1/auth/register" -> {
                    requireMethod(method, "POST")
                    val body = readJsonBody(exchange)
                    sendJson(exchange, 201, authService.register(body))
                }
                rawPath == "/api/v1/auth/login" -> {
                    requireMethod(method, "POST")
                    val body = readJsonBody(exchange)
                    sendJson(exchange, 200, authService.login(body))
                }
                rawPath == "/api/v1/auth/refresh" -> {
                    requireMethod(method, "POST")
                    val body = readJsonBody(exchange)
                    sendJson(exchange, 200, authService.refresh(body))
                }
                rawPath == "/api/v1/auth/devices" -> {
                    requireMethod(method, "GET")
                    val auth = authenticate(exchange)
                    sendJson(exchange, 200, authService.listDevices(auth))
                }
                rawPath.startsWith("/api/v1/auth/devices/") -> {
                    requireMethod(method, "DELETE")
                    val auth = authenticate(exchange)
                    val encodedId = rawPath.removePrefix("/api/v1/auth/devices/")
                    if (encodedId.isEmpty() || encodedId.contains('/')) {
                        badRequest("Invalid deviceId path")
                    }
                    val deviceId = URLDecoder.decode(encodedId, StandardCharsets.UTF_8)
                    sendJson(exchange, 200, authService.revokeDevice(auth, deviceId))
                }
                rawPath == "/api/v1/sync/pull" -> {
                    requireMethod(method, "GET")
                    val auth = authenticate(exchange)
                    val params = parseQueryParams(exchange.requestURI.rawQuery)
                    val sinceSeq = params["since_seq"]?.let { raw ->
                        raw.toLongOrNull()?.takeIf { it >= 0L }
                            ?: badRequest("Query param 'since_seq' must be a non-negative integer")
                    } ?: 0L
                    val limit = params["limit"]?.let { raw ->
                        raw.toIntOrNull()?.takeIf { it > 0 }
                            ?: badRequest("Query param 'limit' must be a positive integer")
                    } ?: 500
                    sendJson(exchange, 200, syncService.pull(auth, sinceSeq, limit))
                }
                rawPath == "/api/v1/sync/push" -> {
                    requireMethod(method, "POST")
                    val auth = authenticate(exchange)
                    val body = readJsonBody(exchange)
                    sendJson(exchange, 200, syncService.push(auth, body))
                }
                rawPath == "/api/v1/media/exists" -> {
                    requireMethod(method, "POST")
                    val auth = authenticate(exchange)
                    val body = readJsonBody(exchange)
                    sendJson(exchange, 200, mediaService.exists(auth, body))
                }
                rawPath.startsWith("/api/v1/media/") -> {
                    val sha256 = rawPath.removePrefix("/api/v1/media/")
                    if (sha256.isEmpty() || sha256.contains('/')) {
                        badRequest("Invalid media sha256 path")
                    }
                    when (method) {
                        "PUT" -> {
                            val auth = authenticate(exchange)
                            val contentLength = exchange.requestHeaders.getFirst("Content-Length")
                            val result = mediaService.put(auth, sha256, contentLength, exchange.requestBody)
                            sendJson(exchange, 200, result)
                        }
                        "GET" -> {
                            val auth = authenticate(exchange)
                            val (filePath, size) = mediaService.resolveForDownload(auth, sha256)
                            sendFile(exchange, filePath, size)
                        }
                        else -> methodNotAllowed("Method $method not allowed for $rawPath")
                    }
                }
                else -> notFound("Unknown endpoint: $rawPath")
            }
        } catch (e: ApiException) {
            sendError(exchange, e.status, e.code, e.message)
        } catch (e: Throwable) {
            sendError(exchange, 500, "internal_error", e.message ?: "Internal server error")
        } finally {
            exchange.close()
        }
    }

    private fun metaJson(): JsonObject = buildJsonObject {
        put("product", "yiqi-sync")
        put("protocol", PROTOCOL_VERSION)
        put("min_protocol", PROTOCOL_VERSION)
        put("features", "project-guard-v1,project-keep-v1")
    }

    private fun handleHealth(exchange: HttpExchange) {
        if (db.healthCheck()) {
            sendJson(
                exchange,
                200,
                buildJsonObject {
                    put("ok", true)
                    put("status", "ok")
                    put("version", "1.0.0")
                    put("db", "ok")
                },
            )
        } else {
            sendRawJson(
                exchange,
                503,
                JsonHelpers.errorJson("service_unavailable", "database check failed", extraOk = false),
            )
        }
    }

    private fun authenticate(exchange: HttpExchange): AuthContext {
        val header = exchange.requestHeaders.getFirst("Authorization")
        return authService.authenticate(header)
    }

    private fun requireMethod(actual: String, expected: String) {
        if (actual != expected) {
            methodNotAllowed("Method $actual not allowed; expected $expected")
        }
    }

    private fun readJsonBody(exchange: HttpExchange): JsonObject {
        val bytes = readAllLimited(exchange.requestBody, MAX_JSON_BODY_BYTES)
        val raw = String(bytes, StandardCharsets.UTF_8)
        return JsonHelpers.parseObject(raw)
    }

    private fun readAllLimited(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                payloadTooLarge("JSON body exceeds maximum size")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val key = if (eq >= 0) pair.substring(0, eq) else pair
            val value = if (eq >= 0) pair.substring(eq + 1) else ""
            map[URLDecoder.decode(key, StandardCharsets.UTF_8)] = URLDecoder.decode(value, StandardCharsets.UTF_8)
        }
        return map
    }

    private fun sendJson(exchange: HttpExchange, status: Int, obj: JsonObject) {
        sendRawJson(exchange, status, obj.toString())
    }

    private fun sendError(exchange: HttpExchange, status: Int, code: String, message: String) {
        drainRequestBodyQuietly(exchange.requestBody, MAX_ERROR_DRAIN_BYTES)
        sendRawJson(exchange, status, JsonHelpers.errorJson(code, message))
    }

    private fun drainRequestBodyQuietly(input: InputStream, maxBytes: Long) {
        try {
            val buf = ByteArray(8192)
            var drained = 0L
            while (drained < maxBytes) {
                val read = input.read(buf)
                if (read == -1) break
                drained += read
            }
        } catch (_: Throwable) {
        }
    }

    private fun sendRawJson(exchange: HttpExchange, status: Int, json: String) {
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        if (status == 413) {
            exchange.responseHeaders.set("Connection", "close")
        }
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun sendFile(exchange: HttpExchange, filePath: java.nio.file.Path, size: Long) {
        exchange.responseHeaders.set("Content-Type", "application/octet-stream")
        if (size == 0L) {
            exchange.responseHeaders.set("Content-Length", "0")
            exchange.sendResponseHeaders(200, -1L)
            return
        }
        exchange.sendResponseHeaders(200, size)
        Files.newInputStream(filePath).use { input ->
            exchange.responseBody.use { out ->
                val buf = ByteArray(65_536)
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    out.write(buf, 0, read)
                }
            }
        }
    }

    companion object {
        /** 同步协议版本：v2 增加项目墓碑/任务解绑保护与 `project_keep`。 */
        const val PROTOCOL_VERSION = 2L
        private const val MAX_JSON_BODY_BYTES = 16 * 1024 * 1024
        private const val MAX_ERROR_DRAIN_BYTES = 2L * 1024 * 1024
    }
}
