package io.github.wufei.yiqi.server

import java.nio.file.Path
import java.nio.file.Paths

data class ServerConfig(
    val host: String = DEFAULT_HOST,
    val port: Int = DEFAULT_PORT,
    val dataDir: Path = Paths.get(DEFAULT_DATA_DIR),
    val jwtSecret: String? = null,
    val accessTtlMs: Long = DEFAULT_ACCESS_TTL_MS,
    val refreshTtlMs: Long = DEFAULT_REFRESH_TTL_MS,
    val maxMediaBytes: Long = DEFAULT_MAX_MEDIA_BYTES,
    val clock: () -> Long = System::currentTimeMillis,
) {
    companion object {
        const val DEFAULT_HOST = "0.0.0.0"
        const val DEFAULT_PORT = 8742
        const val DEFAULT_DATA_DIR = "./data"
        const val DEFAULT_ACCESS_TTL_MS = 3_600_000L
        const val DEFAULT_REFRESH_TTL_MS = 2_592_000_000L
        const val DEFAULT_MAX_MEDIA_BYTES = 104_857_600L

        fun fromEnv(env: Map<String, String> = System.getenv()): ServerConfig {
            val host = env["YIQI_HOST"]?.takeIf { it.isNotBlank() } ?: DEFAULT_HOST
            val portRaw = env["YIQI_PORT"]?.takeIf { it.isNotBlank() }
            val port = if (portRaw != null) {
                portRaw.toIntOrNull()?.takeIf { it in 0..65535 }
                    ?: throw IllegalArgumentException("Invalid YIQI_PORT: $portRaw")
            } else {
                DEFAULT_PORT
            }
            val dataDir = Paths.get(env["YIQI_DATA_DIR"]?.takeIf { it.isNotBlank() } ?: DEFAULT_DATA_DIR)
            val jwtSecret = env["YIQI_JWT_SECRET"]?.takeIf { it.isNotBlank() }
                ?: env["YIQI_TOKEN_SECRET"]?.takeIf { it.isNotBlank() }
            val accessTtlMs = parsePositiveLong(env["YIQI_ACCESS_TTL_MS"], DEFAULT_ACCESS_TTL_MS, "YIQI_ACCESS_TTL_MS")
            val refreshTtlMs = parsePositiveLong(env["YIQI_REFRESH_TTL_MS"], DEFAULT_REFRESH_TTL_MS, "YIQI_REFRESH_TTL_MS")
            val maxMediaBytes = parsePositiveLong(env["YIQI_MAX_MEDIA_BYTES"], DEFAULT_MAX_MEDIA_BYTES, "YIQI_MAX_MEDIA_BYTES")
            return ServerConfig(
                host = host,
                port = port,
                dataDir = dataDir,
                jwtSecret = jwtSecret,
                accessTtlMs = accessTtlMs,
                refreshTtlMs = refreshTtlMs,
                maxMediaBytes = maxMediaBytes,
            )
        }

        private fun parsePositiveLong(raw: String?, default: Long, name: String): Long {
            if (raw.isNullOrBlank()) return default
            return raw.toLongOrNull()?.takeIf { it > 0L }
                ?: throw IllegalArgumentException("Invalid $name: $raw")
        }
    }
}
