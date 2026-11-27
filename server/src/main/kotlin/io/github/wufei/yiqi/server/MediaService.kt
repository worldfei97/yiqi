package io.github.wufei.yiqi.server

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

class MediaService(
    private val db: ServerDatabase,
    private val config: ServerConfig,
) {
    private val mediaRoot: Path = config.dataDir.resolve("media")
    private val tmpDir: Path = mediaRoot.resolve("tmp")

    init {
        Files.createDirectories(tmpDir)
    }

    fun exists(auth: AuthContext, body: JsonObject): JsonObject {
        val arr = JsonHelpers.run { body.reqArray("sha256s") }
        val unique = LinkedHashSet<String>(arr.size)
        for (el in arr) {
            val prim = el as? JsonPrimitive ?: badRequest("Each entry in 'sha256s' must be a string")
            if (!prim.isString) badRequest("Each entry in 'sha256s' must be a string")
            val hash = prim.content
            validateSha256(hash)
            unique += hash
        }

        val existingList = ArrayList<String>()
        val missingList = ArrayList<String>()

        if (unique.isNotEmpty()) {
            val owned = db.inRead { conn ->
                val set = HashSet<String>()
                conn.prepareStatement("SELECT sha256 FROM media_blobs WHERE account_id = ?").use { ps ->
                    ps.setString(1, auth.accountId)
                    ps.executeQuery().use { rs ->
                        while (rs.next()) {
                            set += rs.getString(1)
                        }
                    }
                }
                set
            }
            for (hash in unique) {
                if (hash in owned && Files.isRegularFile(blobPath(hash))) {
                    existingList += hash
                } else {
                    missingList += hash
                }
            }
        }

        return buildJsonObject {
            put("existing", buildJsonArray { existingList.forEach { add(JsonPrimitive(it)) } })
            put("missing", buildJsonArray { missingList.forEach { add(JsonPrimitive(it)) } })
        }
    }

    fun put(
        auth: AuthContext,
        sha256: String,
        contentLengthHeader: String?,
        bodyStream: InputStream,
    ): JsonObject {
        validateSha256(sha256)

        val declaredLength: Long? = if (contentLengthHeader != null) {
            val parsed = contentLengthHeader.trim().toLongOrNull()
                ?: badRequest("Invalid Content-Length header")
            if (parsed < 0L) badRequest("Content-Length must not be negative")
            if (parsed > config.maxMediaBytes) {
                payloadTooLarge("Media payload exceeds limit of ${config.maxMediaBytes} bytes")
            }
            parsed
        } else {
            null
        }

        Files.createDirectories(tmpDir)
        val tmpFile = tmpDir.resolve("${UUID.randomUUID()}.upload")
        val digest = MessageDigest.getInstance("SHA-256")
        var totalBytes = 0L

        try {
            try {
                Files.newOutputStream(tmpFile).use { out ->
                    val buffer = ByteArray(65_536)
                    while (true) {
                        val read = bodyStream.read(buffer)
                        if (read == -1) break
                        if (read == 0) continue
                        totalBytes += read
                        if (totalBytes > config.maxMediaBytes) {
                            payloadTooLarge("Media payload exceeds limit of ${config.maxMediaBytes} bytes")
                        }
                        digest.update(buffer, 0, read)
                        out.write(buffer, 0, read)
                    }
                }
            } catch (e: java.io.IOException) {
                badRequest("Incomplete or invalid media upload stream: ${e.message}")
            }

            if (declaredLength != null && totalBytes != declaredLength) {
                badRequest("Content-Length mismatch: declared $declaredLength, received $totalBytes")
            }

            val actualSha256 = Crypto.toHex(digest.digest())
            if (actualSha256 != sha256) {
                badRequest("SHA-256 mismatch: expected $sha256, computed $actualSha256")
            }

            val target = blobPath(sha256)
            Files.createDirectories(target.parent)
            if (!Files.isRegularFile(target)) {
                try {
                    Files.move(tmpFile, target, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: Exception) {
                    if (!Files.isRegularFile(target)) {
                        Files.move(tmpFile, target, StandardCopyOption.REPLACE_EXISTING)
                    }
                }
            }

            val now = config.clock()
            db.inWriteTx { conn ->
                conn.prepareStatement(
                    "INSERT OR IGNORE INTO media_blobs(account_id, sha256, size, created_at) VALUES (?, ?, ?, ?)"
                ).use { ps ->
                    ps.setString(1, auth.accountId)
                    ps.setString(2, sha256)
                    ps.setLong(3, totalBytes)
                    ps.setLong(4, now)
                    ps.executeUpdate()
                }
            }

            return buildJsonObject {
                put("sha256", sha256)
                put("size", totalBytes)
            }
        } finally {
            try {
                Files.deleteIfExists(tmpFile)
            } catch (_: Throwable) {
            }
        }
    }

    fun resolveForDownload(auth: AuthContext, sha256: String): Pair<Path, Long> {
        validateSha256(sha256)
        val hasOwnership = db.inRead { conn ->
            conn.prepareStatement(
                "SELECT 1 FROM media_blobs WHERE account_id = ? AND sha256 = ?"
            ).use { ps ->
                ps.setString(1, auth.accountId)
                ps.setString(2, sha256)
                ps.executeQuery().use { rs -> rs.next() }
            }
        }
        if (!hasOwnership) notFound("Media blob not found")
        val path = blobPath(sha256)
        if (!Files.isRegularFile(path)) notFound("Media blob not found on disk")
        return path to Files.size(path)
    }

    private fun blobPath(sha256: String): Path {
        val prefix = sha256.substring(0, 2)
        return mediaRoot.resolve(prefix).resolve(sha256)
    }

    companion object {
        private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")

        fun validateSha256(sha256: String) {
            if (!SHA256_REGEX.matches(sha256)) {
                badRequest("Invalid sha256 format: must be 64 lowercase hex characters")
            }
        }
    }
}
