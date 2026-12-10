package io.github.wufei.yiqi.backup

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 备份整包加密：PBKDF2-HMAC-SHA256 派生 256 位密钥 + AES-GCM。
 *
 * 文件布局（大端）：
 * ```
 * magic("YQENC001") | version(1) | kdf(1=PBKDF2-SHA256) | iterations(4) |
 * saltLen(1) | salt(saltLen) | ivLen(1) | iv(ivLen) | ciphertext + 16B GCM tag
 * ```
 * 头部同时作为 GCM 的 AAD，任何参数被篡改都会导致解密失败。
 *
 * 全部使用 JDK / Android 自带加密实现，不引入第三方依赖。
 */
object BackupCrypto {
    private val MAGIC = "YQENC001".toByteArray(StandardCharsets.US_ASCII)
    const val VERSION: Int = 1
    private const val KDF_PBKDF2_SHA256: Int = 1
    private const val ITERATIONS: Int = 210_000
    private const val SALT_BYTES: Int = 16
    private const val IV_BYTES: Int = 12
    private const val TAG_BITS: Int = 128
    private const val KEY_BITS: Int = 256
    private const val MIN_ITERATIONS: Int = 10_000
    private const val MAX_ITERATIONS: Int = 2_000_000

    /** 通过文件头判断是否为加密备份；明文 ZIP / JSON 返回 false。 */
    fun isEncrypted(bytes: ByteArray): Boolean {
        if (bytes.size < MAGIC.size) return false
        return MAGIC.indices.all { bytes[it] == MAGIC[it] }
    }

    /**
     * 将明文备份写入 [output] 并就地加密。会关闭 [output]。
     * [writePlain] 拿到的是加密流，直接往里写 ZIP 即可。
     */
    fun encryptTo(output: OutputStream, password: String, writePlain: (OutputStream) -> Unit) {
        require(password.isNotEmpty()) { "备份密码不能为空" }
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val iterations = ITERATIONS
        val header = buildHeader(salt, iv, iterations)
        output.write(header)
        output.flush()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, deriveKey(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
            updateAAD(header)
        }
        CipherOutputStream(output, cipher).use { encrypted ->
            writePlain(encrypted)
        }
    }

    /** 解密整包备份；密码错误或文件被篡改时抛出带中文说明的 [IllegalArgumentException]。 */
    fun decrypt(encrypted: ByteArray, password: String): ByteArray {
        require(password.isNotEmpty()) { "备份密码不能为空" }
        if (!isEncrypted(encrypted)) throw IllegalArgumentException("不是加密备份文件")
        var offset = MAGIC.size
        fun need(count: Int) {
            if (offset + count > encrypted.size) throw IllegalArgumentException("加密备份文件不完整")
        }
        need(1)
        val version = encrypted[offset++].toInt() and 0xFF
        if (version != VERSION) throw IllegalArgumentException("不支持的加密备份版本（$version）")
        need(1)
        val kdf = encrypted[offset++].toInt() and 0xFF
        if (kdf != KDF_PBKDF2_SHA256) throw IllegalArgumentException("不支持的备份密钥派生方式")
        need(4)
        val iterations = ((encrypted[offset].toInt() and 0xFF) shl 24) or
            ((encrypted[offset + 1].toInt() and 0xFF) shl 16) or
            ((encrypted[offset + 2].toInt() and 0xFF) shl 8) or
            (encrypted[offset + 3].toInt() and 0xFF)
        offset += 4
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) throw IllegalArgumentException("加密备份参数异常")
        need(1)
        val saltLen = encrypted[offset++].toInt() and 0xFF
        need(saltLen)
        val salt = encrypted.copyOfRange(offset, offset + saltLen)
        offset += saltLen
        need(1)
        val ivLen = encrypted[offset++].toInt() and 0xFF
        need(ivLen)
        val iv = encrypted.copyOfRange(offset, offset + ivLen)
        offset += ivLen
        val header = encrypted.copyOfRange(0, offset)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, deriveKey(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
            updateAAD(header)
        }
        return try {
            cipher.doFinal(encrypted, offset, encrypted.size - offset)
        } catch (e: Exception) {
            throw IllegalArgumentException("备份密码不正确或文件已损坏", e)
        }
    }

    private fun buildHeader(salt: ByteArray, iv: ByteArray, iterations: Int): ByteArray {
        val header = ByteArrayOutputStream(MAGIC.size + 1 + 1 + 4 + 1 + salt.size + 1 + iv.size)
        header.write(MAGIC)
        header.write(VERSION)
        header.write(KDF_PBKDF2_SHA256)
        header.write((iterations ushr 24) and 0xFF)
        header.write((iterations ushr 16) and 0xFF)
        header.write((iterations ushr 8) and 0xFF)
        header.write(iterations and 0xFF)
        header.write(salt.size)
        header.write(salt)
        header.write(iv.size)
        header.write(iv)
        return header.toByteArray()
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec)
                .encoded
            try {
                SecretKeySpec(bytes, "AES")
            } finally {
                bytes.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }
}
