package io.github.wufei.yiqi.server

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object Crypto {
    private const val PBKDF2_PREFIX = "pbkdf2_sha256"
    private const val PBKDF2_ITERATIONS = 120_000
    private const val PBKDF2_SALT_BYTES = 16
    private const val PBKDF2_KEY_BITS = 256

    private val random = SecureRandom()
    private val b64UrlEncoder = Base64.getUrlEncoder().withoutPadding()
    private val b64UrlDecoder = Base64.getUrlDecoder()
    private val hexChars = "0123456789abcdef".toCharArray()

    fun hashPassword(password: String): String {
        val salt = ByteArray(PBKDF2_SALT_BYTES)
        random.nextBytes(salt)
        val derived = pbkdf2(password, salt, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS)
        return "$PBKDF2_PREFIX$$PBKDF2_ITERATIONS$${b64UrlEncoder.encodeToString(salt)}$${b64UrlEncoder.encodeToString(derived)}"
    }

    fun verifyPassword(password: String, stored: String): Boolean {
        val parts = stored.split('$')
        if (parts.size != 4 || parts[0] != PBKDF2_PREFIX) return false
        val iterations = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return false
        val salt = try { b64UrlDecoder.decode(parts[2]) } catch (_: Exception) { return false }
        val expected = try { b64UrlDecoder.decode(parts[3]) } catch (_: Exception) { return false }
        if (expected.isEmpty()) return false
        val actual = pbkdf2(password, salt, iterations, expected.size * 8)
        return MessageDigest.isEqual(actual, expected)
    }

    private fun pbkdf2(password: String, salt: ByteArray, iterations: Int, keyBits: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, keyBits)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun generateRefreshToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return b64UrlEncoder.encodeToString(bytes)
    }

    fun sha256Hex(bytes: ByteArray): String =
        toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun sha256Hex(text: String): String =
        sha256Hex(text.toByteArray(StandardCharsets.UTF_8))

    fun toHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }

    fun loadOrCreateSecret(dataDir: Path, configuredSecret: String?): ByteArray {
        if (!configuredSecret.isNullOrBlank()) {
            return configuredSecret.toByteArray(StandardCharsets.UTF_8)
        }
        Files.createDirectories(dataDir)
        val secretFile = dataDir.resolve("server.secret")
        if (Files.isRegularFile(secretFile)) {
            val existing = Files.readString(secretFile, StandardCharsets.UTF_8).trim()
            if (existing.isNotEmpty()) {
                return existing.toByteArray(StandardCharsets.UTF_8)
            }
        }
        val raw = ByteArray(32)
        random.nextBytes(raw)
        val hex = toHex(raw)
        val tmp = dataDir.resolve("server.secret.tmp.${System.nanoTime()}")
        Files.writeString(tmp, hex, StandardCharsets.UTF_8)
        try {
            Files.move(tmp, secretFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            Files.move(tmp, secretFile, StandardCopyOption.REPLACE_EXISTING)
        }
        return hex.toByteArray(StandardCharsets.UTF_8)
    }

    data class AccessClaims(
        val accountId: String,
        val deviceId: String,
        val iat: Long,
        val exp: Long,
    )

    class TokenService(private val secret: ByteArray) {
        private val headerB64 = b64UrlEncoder.encodeToString(
            """{"alg":"HS256","typ":"JWT"}""".toByteArray(StandardCharsets.UTF_8)
        )

        fun issueAccessToken(accountId: String, deviceId: String, nowMs: Long, ttlMs: Long): Pair<String, Long> {
            val exp = nowMs + ttlMs
            val payloadJson = buildJsonObject {
                put("sub", accountId)
                put("did", deviceId)
                put("iat", nowMs)
                put("exp", exp)
            }.toString()
            val payloadB64 = b64UrlEncoder.encodeToString(payloadJson.toByteArray(StandardCharsets.UTF_8))
            val signingInput = "$headerB64.$payloadB64"
            val sigB64 = b64UrlEncoder.encodeToString(hmacSha256(signingInput.toByteArray(StandardCharsets.UTF_8)))
            return "$signingInput.$sigB64" to exp
        }

        fun verifyAccessToken(token: String, nowMs: Long): AccessClaims? {
            val parts = token.split('.')
            if (parts.size != 3) return null
            val signingInput = "${parts[0]}.${parts[1]}"
            val actualSig = hmacSha256(signingInput.toByteArray(StandardCharsets.UTF_8))
            val providedSig = try {
                b64UrlDecoder.decode(parts[2])
            } catch (_: Exception) {
                return null
            }
            if (!MessageDigest.isEqual(actualSig, providedSig)) return null

            val payloadObj = try {
                val decoded = String(b64UrlDecoder.decode(parts[1]), StandardCharsets.UTF_8)
                JsonHelpers.parseElement(decoded) as? kotlinx.serialization.json.JsonObject ?: return null
            } catch (_: Exception) {
                return null
            }
            val sub = (payloadObj["sub"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            val did = (payloadObj["did"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            val iat = (payloadObj["iat"] as? JsonPrimitive)?.longOrNull ?: return null
            val exp = (payloadObj["exp"] as? JsonPrimitive)?.longOrNull ?: return null
            if (exp <= nowMs) return null
            return AccessClaims(sub, did, iat, exp)
        }

        private fun hmacSha256(input: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret, "HmacSHA256"))
            return mac.doFinal(input)
        }
    }
}
