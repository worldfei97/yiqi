package io.github.wufei.yiqi.server

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

data class AuthContext(
    val accountId: String,
    val deviceId: String,
)

class AuthService(
    private val db: ServerDatabase,
    private val tokenService: Crypto.TokenService,
    private val config: ServerConfig,
) {
    fun register(body: JsonObject): JsonObject {
        val email = normalizeAndValidateEmail(JsonHelpers.run { body.reqString("email") })
        val password = JsonHelpers.run { body.reqString("password") }
        validatePassword(password)
        val deviceId = validateDeviceId(JsonHelpers.run { body.reqString("device_id") })
        val deviceName = JsonHelpers.run { body.optString("device_name", "") }.trim().take(128)

        val now = config.clock()
        val accountId = UUID.randomUUID().toString()
        val passwordHash = Crypto.hashPassword(password)
        val refreshToken = Crypto.generateRefreshToken()
        val refreshHash = Crypto.sha256Hex(refreshToken)
        val refreshExpiresAt = now + config.refreshTtlMs

        db.inWriteTx { conn ->
            conn.prepareStatement("SELECT 1 FROM accounts WHERE email = ?").use { ps ->
                ps.setString(1, email)
                ps.executeQuery().use { rs ->
                    if (rs.next()) conflict("email_exists", "Email is already registered")
                }
            }
            conn.prepareStatement(
                "INSERT INTO accounts(id, email, password_hash, created_at) VALUES (?, ?, ?, ?)"
            ).use { ps ->
                ps.setString(1, accountId)
                ps.setString(2, email)
                ps.setString(3, passwordHash)
                ps.setLong(4, now)
                ps.executeUpdate()
            }
            conn.prepareStatement(
                "INSERT OR IGNORE INTO seq_counter(account_id, last_seq) VALUES (?, 0)"
            ).use { ps ->
                ps.setString(1, accountId)
                ps.executeUpdate()
            }
            upsertDevice(conn, accountId, deviceId, deviceName, refreshHash, refreshExpiresAt, now)
        }

        val (accessToken, expiresAt) = tokenService.issueAccessToken(accountId, deviceId, now, config.accessTtlMs)
        return buildJsonObject {
            put("account_id", accountId)
            put("email", email)
            put("access_token", accessToken)
            put("refresh_token", refreshToken)
            put("expires_at", expiresAt)
        }
    }

    fun login(body: JsonObject): JsonObject {
        val email = JsonHelpers.run { body.reqString("email") }.trim().lowercase()
        if (email.isEmpty()) badRequest("Field 'email' must not be blank")
        val password = JsonHelpers.run { body.reqString("password") }
        if (password.isEmpty()) badRequest("Field 'password' must not be empty")
        val deviceId = validateDeviceId(JsonHelpers.run { body.reqString("device_id") })
        val deviceName = JsonHelpers.run { body.optString("device_name", "") }.trim().take(128)

        val account = db.inRead { conn ->
            conn.prepareStatement("SELECT id, email, password_hash FROM accounts WHERE email = ?").use { ps ->
                ps.setString(1, email)
                ps.executeQuery().use { rs ->
                    if (rs.next()) {
                        Triple(rs.getString(1), rs.getString(2), rs.getString(3))
                    } else {
                        null
                    }
                }
            }
        } ?: unauthorized("Invalid email or password")

        if (!Crypto.verifyPassword(password, account.third)) {
            unauthorized("Invalid email or password")
        }

        val now = config.clock()
        val refreshToken = Crypto.generateRefreshToken()
        val refreshHash = Crypto.sha256Hex(refreshToken)
        val refreshExpiresAt = now + config.refreshTtlMs

        db.inWriteTx { conn ->
            upsertDevice(conn, account.first, deviceId, deviceName, refreshHash, refreshExpiresAt, now)
        }

        val (accessToken, expiresAt) = tokenService.issueAccessToken(account.first, deviceId, now, config.accessTtlMs)
        return buildJsonObject {
            put("account_id", account.first)
            put("email", account.second)
            put("access_token", accessToken)
            put("refresh_token", refreshToken)
            put("expires_at", expiresAt)
        }
    }

    fun refresh(body: JsonObject): JsonObject {
        val refreshToken = JsonHelpers.run { body.reqString("refresh_token") }.trim()
        if (refreshToken.isEmpty()) badRequest("Field 'refresh_token' must not be blank")
        val deviceId = validateDeviceId(JsonHelpers.run { body.reqString("device_id") })

        val now = config.clock()
        val incomingHash = Crypto.sha256Hex(refreshToken)
        val newRefreshToken = Crypto.generateRefreshToken()
        val newRefreshHash = Crypto.sha256Hex(newRefreshToken)
        val newRefreshExpiresAt = now + config.refreshTtlMs

        val accountId = db.inWriteTx { conn ->
            val found = conn.prepareStatement(
                """
                SELECT account_id, refresh_token_hash, refresh_expires_at, revoked_at
                FROM devices
                WHERE device_id = ? AND refresh_token_hash = ?
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, deviceId)
                ps.setString(2, incomingHash)
                ps.executeQuery().use { rs ->
                    if (rs.next()) {
                        RefreshRow(
                            accountId = rs.getString(1),
                            tokenHash = rs.getString(2),
                            expiresAt = rs.getLong(3),
                            revokedAt = rs.getObject(4)?.let { (it as Number).toLong() },
                        )
                    } else {
                        null
                    }
                }
            } ?: unauthorized("Invalid refresh token")

            val hashMatches = found.tokenHash.isNotEmpty() && MessageDigest.isEqual(
                found.tokenHash.toByteArray(StandardCharsets.UTF_8),
                incomingHash.toByteArray(StandardCharsets.UTF_8),
            )
            if (!hashMatches || found.revokedAt != null || found.expiresAt <= now) {
                unauthorized("Refresh token is expired or revoked")
            }

            conn.prepareStatement(
                """
                UPDATE devices
                SET refresh_token_hash = ?, refresh_expires_at = ?, last_seen_at = ?
                WHERE account_id = ? AND device_id = ?
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, newRefreshHash)
                ps.setLong(2, newRefreshExpiresAt)
                ps.setLong(3, now)
                ps.setString(4, found.accountId)
                ps.setString(5, deviceId)
                ps.executeUpdate()
            }
            found.accountId
        }

        val (accessToken, expiresAt) = tokenService.issueAccessToken(accountId, deviceId, now, config.accessTtlMs)
        return buildJsonObject {
            put("access_token", accessToken)
            put("refresh_token", newRefreshToken)
            put("expires_at", expiresAt)
        }
    }

    fun authenticate(authHeader: String?): AuthContext {
        if (authHeader.isNullOrBlank()) unauthorized("Missing Authorization header")
        val prefix = "Bearer "
        if (!authHeader.regionMatches(0, prefix, 0, prefix.length, ignoreCase = true)) {
            unauthorized("Authorization header must use Bearer scheme")
        }
        val token = authHeader.substring(prefix.length).trim()
        if (token.isEmpty()) unauthorized("Missing Bearer token")

        val now = config.clock()
        val claims = tokenService.verifyAccessToken(token, now) ?: unauthorized("Invalid or expired access token")

        val active = db.inRead { conn ->
            conn.prepareStatement(
                "SELECT revoked_at FROM devices WHERE account_id = ? AND device_id = ?"
            ).use { ps ->
                ps.setString(1, claims.accountId)
                ps.setString(2, claims.deviceId)
                ps.executeQuery().use { rs ->
                    rs.next() && rs.getObject(1) == null
                }
            }
        }
        if (!active) unauthorized("Device session is revoked or missing")
        return AuthContext(claims.accountId, claims.deviceId)
    }

    fun listDevices(auth: AuthContext): JsonObject {
        val rows = db.inRead { conn ->
            conn.prepareStatement(
                """
                SELECT device_id, device_name, last_sync_at
                FROM devices
                WHERE account_id = ? AND revoked_at IS NULL
                ORDER BY last_seen_at DESC, created_at DESC
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, auth.accountId)
                ps.executeQuery().use { rs ->
                    val list = ArrayList<JsonObject>()
                    while (rs.next()) {
                        val did = rs.getString(1)
                        val dname = rs.getString(2)
                        val lastSyncAt = rs.getLong(3)
                        list += buildJsonObject {
                            put("device_id", did)
                            put("device_name", dname)
                            put("last_sync_at", lastSyncAt)
                            put("current", did == auth.deviceId)
                        }
                    }
                    list
                }
            }
        }
        return buildJsonObject {
            put("devices", buildJsonArray { rows.forEach { add(it) } })
        }
    }

    fun revokeDevice(auth: AuthContext, targetDeviceId: String): JsonObject {
        val cleaned = targetDeviceId.trim()
        if (cleaned.isEmpty() || cleaned.contains('/')) {
            badRequest("Invalid deviceId")
        }
        val now = config.clock()
        val updated = db.inWriteTx { conn ->
            conn.prepareStatement(
                """
                UPDATE devices
                SET revoked_at = ?, refresh_token_hash = ''
                WHERE account_id = ? AND device_id = ? AND revoked_at IS NULL
                """.trimIndent()
            ).use { ps ->
                ps.setLong(1, now)
                ps.setString(2, auth.accountId)
                ps.setString(3, cleaned)
                ps.executeUpdate()
            }
        }
        if (updated == 0) {
            notFound("Active device not found")
        }
        return buildJsonObject { put("ok", true) }
    }

    private fun upsertDevice(
        conn: java.sql.Connection,
        accountId: String,
        deviceId: String,
        deviceName: String,
        refreshHash: String,
        refreshExpiresAt: Long,
        now: Long,
    ) {
        conn.prepareStatement(
            """
            INSERT INTO devices(
              account_id, device_id, device_name, refresh_token_hash,
              refresh_expires_at, last_sync_at, last_seen_at, created_at, revoked_at
            )
            VALUES (?, ?, ?, ?, ?, 0, ?, ?, NULL)
            ON CONFLICT(account_id, device_id) DO UPDATE SET
              device_name = CASE WHEN excluded.device_name <> '' THEN excluded.device_name ELSE devices.device_name END,
              refresh_token_hash = excluded.refresh_token_hash,
              refresh_expires_at = excluded.refresh_expires_at,
              last_seen_at = excluded.last_seen_at,
              revoked_at = NULL
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, accountId)
            ps.setString(2, deviceId)
            ps.setString(3, deviceName)
            ps.setString(4, refreshHash)
            ps.setLong(5, refreshExpiresAt)
            ps.setLong(6, now)
            ps.setLong(7, now)
            ps.executeUpdate()
        }
    }

    private fun normalizeAndValidateEmail(raw: String): String {
        val email = raw.trim().lowercase()
        if (email.isEmpty() || email.length > 254 || email.any { it.isWhitespace() }) {
            badRequest("Invalid email address")
        }
        val at = email.indexOf('@')
        if (at <= 0 || at != email.lastIndexOf('@') || at == email.lastIndex) {
            badRequest("Invalid email address")
        }
        val domain = email.substring(at + 1)
        if (!domain.contains('.') || domain.startsWith('.') || domain.endsWith('.')) {
            badRequest("Invalid email address")
        }
        return email
    }

    private fun validatePassword(password: String) {
        if (password.isBlank() || password.length < 6) {
            badRequest("Password must be at least 6 characters")
        }
    }

    private fun validateDeviceId(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 128 || trimmed.contains('/')) {
            badRequest("Invalid device_id")
        }
        return trimmed
    }

    private data class RefreshRow(
        val accountId: String,
        val tokenHash: String,
        val expiresAt: Long,
        val revokedAt: Long?,
    )
}
