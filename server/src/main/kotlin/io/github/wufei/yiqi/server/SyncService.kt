package io.github.wufei.yiqi.server

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Types
import kotlin.math.abs

class SyncService(
    private val db: ServerDatabase,
    private val config: ServerConfig,
) {
    fun pull(auth: AuthContext, sinceSeq: Long, limit: Int): JsonObject {
        val now = config.clock()
        val effectiveLimit = limit.coerceIn(1, MAX_PULL_LIMIT)
        val fetchLimit = effectiveLimit + 1

        val (accountLastSeq, merged) = db.inRead { conn ->
            val lastSeq = db.getLastSeq(conn, auth.accountId)
            val all = ArrayList<PullChange>()
            for (spec in TABLE_SPECS) {
                val sql = """
                    SELECT uuid, server_seq, updated_at, deleted, ${spec.selectSqlColumns}
                    FROM ${spec.name}
                    WHERE account_id = ? AND server_seq > ?
                    ORDER BY server_seq ASC
                    LIMIT ?
                """.trimIndent()
                conn.prepareStatement(sql).use { ps ->
                    ps.setString(1, auth.accountId)
                    ps.setLong(2, sinceSeq)
                    ps.setInt(3, fetchLimit)
                    ps.executeQuery().use { rs ->
                        while (rs.next()) {
                            all += spec.readPullChange(rs)
                        }
                    }
                }
            }
            all.sortBy { it.serverSeq }
            lastSeq to all
        }

        db.inWriteTx { conn ->
            conn.prepareStatement(
                "UPDATE devices SET last_seen_at = ? WHERE account_id = ? AND device_id = ?"
            ).use { ps ->
                ps.setLong(1, now)
                ps.setString(2, auth.accountId)
                ps.setString(3, auth.deviceId)
                ps.executeUpdate()
            }
        }

        val hasMore = merged.size > effectiveLimit
        val page = if (hasMore) merged.subList(0, effectiveLimit) else merged
        val latestSeq = if (hasMore) {
            page.last().serverSeq
        } else {
            maxOf(sinceSeq, accountLastSeq)
        }

        return buildJsonObject {
            put("latest_seq", latestSeq)
            put("has_more", hasMore)
            put("changes", buildJsonArray {
                for (c in page) {
                    add(buildJsonObject {
                        put("table", c.table)
                        put("server_seq", c.serverSeq)
                        put("uuid", c.uuid)
                        put("updated_at", c.updatedAt)
                        put("deleted", c.deleted)
                        put("data", c.data)
                    })
                }
            })
        }
    }

    fun push(auth: AuthContext, body: JsonObject): JsonObject {
        val rawDeviceId = JsonHelpers.run { body.nullableString("device_id") }
        if (rawDeviceId != null && rawDeviceId.isBlank()) {
            badRequest("Field 'device_id' must not be blank")
        }
        val changesArr = JsonHelpers.run { body.reqArray("changes") }
        val protocolVersion = JsonHelpers.run { body.optLong("protocol_version", 1L) }
        val items = ArrayList<PushItem>(changesArr.size)
        for (el in changesArr) {
            val obj = el as? JsonObject ?: badRequest("Each item in 'changes' must be a JSON object")
            items += parsePushItem(obj)
        }

        val now = config.clock()
        val accepted = ArrayList<JsonObject>()
        val rejected = ArrayList<JsonObject>()

        val latestSeq = db.inWriteTx { conn ->
            val legacyWindowsClient = isLegacyWindowsClient(conn, auth, protocolVersion)
            for (item in items) {
                if (item.spec.name == "habit_logs") {
                    processHabitLogPush(conn, auth.accountId, item, accepted, rejected)
                } else {
                    processStandardPush(conn, auth.accountId, item, accepted, rejected, legacyWindowsClient)
                }
            }
            conn.prepareStatement(
                "UPDATE devices SET last_sync_at = ?, last_seen_at = ? WHERE account_id = ? AND device_id = ?"
            ).use { ps ->
                ps.setLong(1, now)
                ps.setLong(2, now)
                ps.setString(3, auth.accountId)
                ps.setString(4, auth.deviceId)
                ps.executeUpdate()
            }
            db.getLastSeq(conn, auth.accountId)
        }

        return buildJsonObject {
            put("latest_seq", latestSeq)
            put("accepted", buildJsonArray { accepted.forEach { add(it) } })
            put("rejected", buildJsonArray { rejected.forEach { add(it) } })
        }
    }

    private fun parsePushItem(obj: JsonObject): PushItem {
        val table = JsonHelpers.run { obj.reqString("table") }
        val spec = TABLE_SPEC_MAP[table] ?: badRequest("Unsupported sync table: '$table'")
        val uuid = JsonHelpers.run { obj.reqString("uuid") }.trim()
        if (uuid.isEmpty() || uuid.length > 128) badRequest("Field 'uuid' must be 1..128 chars")
        val updatedAt = JsonHelpers.run { obj.reqLong("updated_at") }
        if (updatedAt < 0L) badRequest("Field 'updated_at' must be >= 0")
        val deleted = JsonHelpers.run { obj.optLong("deleted", 0L) }
        if (deleted < 0L) badRequest("Field 'deleted' must be >= 0")
        val rawData = JsonHelpers.run { obj.reqObject("data") }
        val keepProject = JsonHelpers.run {
            (rawData["project_keep"] as? JsonPrimitive)?.booleanOrNull == true
        }
        val normalized = spec.normalize(rawData)
        if (spec.name == "attachments") {
            validateAttachmentPath(normalized.values[2] as String)
        }
        return PushItem(spec, uuid, updatedAt, deleted, normalized.values, normalized.json, keepProject)
    }

    private fun validateAttachmentPath(path: String) {
        if (path.isBlank() || path.length > 512) {
            badRequest("Unsafe attachment path")
        }
        if (path.startsWith("/") || path.startsWith("\\") || path.contains(':') ||
            path.any { it.code < 0x20 || it in "*?\"<>|" }
        ) {
            badRequest("Unsafe attachment path")
        }
        val segments = path.replace('\\', '/').split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." || it.length > 240 }) {
            badRequest("Unsafe attachment path")
        }
    }

    /**
     * 旧版 Windows 客户端（协议 < 2 且设备 ID 以 windows- 开头或设备名含 windows）启动时会清理项目并解绑任务，
     * 服务端据此拒绝其通过 LWW 传播项目墓碑与任务 project_uuid 置空，避免污染其他客户端。
     */
    private fun isLegacyWindowsClient(conn: Connection, auth: AuthContext, protocolVersion: Long): Boolean {
        if (protocolVersion >= 2L) return false
        if (auth.deviceId.startsWith("windows-", ignoreCase = true)) return true
        var deviceName = ""
        conn.prepareStatement(
            "SELECT device_name FROM devices WHERE account_id = ? AND device_id = ?"
        ).use { ps ->
            ps.setString(1, auth.accountId)
            ps.setString(2, auth.deviceId)
            ps.executeQuery().use { rs ->
                if (rs.next()) deviceName = rs.getString(1).orEmpty()
            }
        }
        return deviceName.contains("windows", ignoreCase = true)
    }

    private fun processStandardPush(
        conn: Connection,
        accountId: String,
        incoming: PushItem,
        accepted: MutableList<JsonObject>,
        rejected: MutableList<JsonObject>,
        legacyWindowsClient: Boolean = false,
    ) {
        val spec = incoming.spec
        val existing = selectStandardRow(conn, spec, accountId, incoming.uuid)
        // 旧版解绑保护：任务只同步其他字段，项目归属沿用服务端已有值
        val item = if (incoming.keepProject && spec.name == "tasks" && existing != null) {
            incoming.keepingProjectOf(existing)
        } else {
            incoming
        }
        if (legacyWindowsClient) {
            if (spec.name == "projects" && item.deleted > 0L && existing != null && existing.deleted == 0L) {
                rejected += rejectedJson(spec.name, existing)
                return
            }
            if (spec.name == "tasks" && existing != null) {
                val existingProjectUuid = existing.data.nonBlankStringOrNull("project_uuid")
                val incomingProjectUuid = item.normalizedData.nonBlankStringOrNull("project_uuid")
                if (existingProjectUuid != null && incomingProjectUuid == null) {
                    rejected += rejectedJson(spec.name, existing)
                    return
                }
            }
        }
        if (spec.name == "lists" && item.uuid == UNFILED_LIST_UUID && item.deleted > 0L) {
            if (existing == null) {
                val newSeq = db.nextSeq(conn, accountId)
                insertStandardRow(conn, spec, accountId, item.uuid, newSeq, item.updatedAt, 0L, item.values)
                rejected += rejectedJson(
                    spec.name,
                    PullChange(spec.name, newSeq, item.uuid, item.updatedAt, 0L, item.normalizedData),
                )
            } else if (existing.deleted > 0L) {
                val newSeq = db.nextSeq(conn, accountId)
                val healedUpdatedAt = maxOf(item.updatedAt, existing.updatedAt)
                updateStandardRow(conn, spec, accountId, item.uuid, newSeq, healedUpdatedAt, 0L, item.values)
                rejected += rejectedJson(
                    spec.name,
                    PullChange(spec.name, newSeq, item.uuid, healedUpdatedAt, 0L, item.normalizedData),
                )
            } else {
                rejected += rejectedJson(spec.name, existing)
            }
            return
        }
        if (existing == null) {
            val newSeq = db.nextSeq(conn, accountId)
            insertStandardRow(conn, spec, accountId, item.uuid, newSeq, item.updatedAt, item.deleted, item.values)
            accepted += acceptedJson(spec.name, item.uuid, newSeq)
            return
        }

        when {
            item.updatedAt > existing.updatedAt -> {
                val newSeq = db.nextSeq(conn, accountId)
                updateStandardRow(conn, spec, accountId, item.uuid, newSeq, item.updatedAt, item.deleted, item.values)
                accepted += acceptedJson(spec.name, item.uuid, newSeq)
            }
            item.updatedAt < existing.updatedAt -> {
                rejected += rejectedJson(spec.name, existing)
            }
            else -> {
                val incomingCanon = canonicalPayload(item.deleted, item.normalizedData)
                val existingCanon = canonicalPayload(existing.deleted, existing.data)
                when {
                    incomingCanon == existingCanon -> {
                        accepted += acceptedJson(spec.name, item.uuid, existing.serverSeq)
                    }
                    incomingCanon > existingCanon -> {
                        val newSeq = db.nextSeq(conn, accountId)
                        updateStandardRow(conn, spec, accountId, item.uuid, newSeq, item.updatedAt, item.deleted, item.values)
                        accepted += acceptedJson(spec.name, item.uuid, newSeq)
                    }
                    else -> {
                        rejected += rejectedJson(spec.name, existing)
                    }
                }
            }
        }
    }

    private fun processHabitLogPush(
        conn: Connection,
        accountId: String,
        item: PushItem,
        accepted: MutableList<JsonObject>,
        rejected: MutableList<JsonObject>,
    ) {
        val habitUuid = item.values[0] as String
        if (habitUuid.isBlank()) badRequest("Field 'habit_uuid' must not be blank")
        val logDate = item.values[1] as Long
        val count = item.values[2] as Long
        val memo = item.values[3] as String
        val created = item.values[4] as Long

        val existing = selectHabitLogByUuid(conn, accountId, item.uuid)
            ?: selectHabitLogByLogicalKey(conn, accountId, habitUuid, logDate)

        if (existing == null) {
            val newSeq = db.nextSeq(conn, accountId)
            insertHabitLog(
                conn = conn,
                accountId = accountId,
                uuid = item.uuid,
                serverSeq = newSeq,
                updatedAt = item.updatedAt,
                deleted = item.deleted,
                habitUuid = habitUuid,
                logDate = logDate,
                count = count,
                memo = memo,
                created = created,
            )
            accepted += acceptedJson("habit_logs", item.uuid, newSeq)
            return
        }

        val canonicalUuid = existing.uuid
        val divergentUuid = if (canonicalUuid != item.uuid) canonicalUuid else null
        val clientUuidIfDivergent = if (canonicalUuid != item.uuid) item.uuid else null
        val concurrentWindow = abs(item.updatedAt - existing.updatedAt) < 1000L

        if (concurrentWindow) {
            if (item.deleted == 0L && existing.deleted == 0L) {
                val mergedCount = maxOf(count, existing.count)
                val mergedUpdatedAt = maxOf(item.updatedAt, existing.updatedAt)
                val mergedCreated = minOf(created, existing.created)
                val mergedMemo = when {
                    item.updatedAt == existing.updatedAt && memo.isNotBlank() && existing.memo.isNotBlank() ->
                        maxOf(memo, existing.memo)
                    item.updatedAt >= existing.updatedAt && memo.isNotBlank() -> memo
                    existing.memo.isNotBlank() -> existing.memo
                    else -> memo
                }

                val serverChanged =
                    mergedCount != existing.count ||
                        mergedMemo != existing.memo ||
                        mergedCreated != existing.created ||
                        mergedUpdatedAt > existing.updatedAt

                val finalSeq = if (serverChanged) {
                    val newSeq = db.nextSeq(conn, accountId)
                    updateHabitLogByUuid(
                        conn = conn,
                        accountId = accountId,
                        uuid = canonicalUuid,
                        serverSeq = newSeq,
                        updatedAt = mergedUpdatedAt,
                        deleted = 0L,
                        count = mergedCount,
                        memo = mergedMemo,
                        created = mergedCreated,
                    )
                    newSeq
                } else {
                    existing.serverSeq
                }

                val incomingMatchesResult =
                    mergedCount == count &&
                        item.deleted == 0L &&
                        mergedMemo == memo

                if (incomingMatchesResult) {
                    accepted += acceptedJson("habit_logs", item.uuid, finalSeq, divergentUuid)
                } else {
                    rejected += buildJsonObject {
                        put("table", "habit_logs")
                        put("uuid", canonicalUuid)
                        if (clientUuidIfDivergent != null) put("client_uuid", clientUuidIfDivergent)
                        put("server_seq", finalSeq)
                        put("updated_at", mergedUpdatedAt)
                        put("deleted", 0L)
                        put("data", habitLogDataJson(existing.habitUuid, existing.logDate, mergedCount, mergedMemo, mergedCreated))
                    }
                }
            } else {
                val incomingWins = when {
                    item.updatedAt > existing.updatedAt -> true
                    item.updatedAt < existing.updatedAt -> false
                    else -> item.deleted > existing.deleted || (item.deleted == existing.deleted && count >= existing.count)
                }
                if (incomingWins) {
                    val mergedCreated = minOf(created, existing.created)
                    val serverChanged =
                        item.deleted != existing.deleted ||
                            count != existing.count ||
                            memo != existing.memo ||
                            mergedCreated != existing.created ||
                            item.updatedAt > existing.updatedAt
                    val finalSeq = if (serverChanged) {
                        val newSeq = db.nextSeq(conn, accountId)
                        updateHabitLogByUuid(
                            conn = conn,
                            accountId = accountId,
                            uuid = canonicalUuid,
                            serverSeq = newSeq,
                            updatedAt = item.updatedAt,
                            deleted = item.deleted,
                            count = count,
                            memo = memo,
                            created = mergedCreated,
                        )
                        newSeq
                    } else {
                        existing.serverSeq
                    }
                    accepted += acceptedJson("habit_logs", item.uuid, finalSeq, divergentUuid)
                } else {
                    rejected += buildJsonObject {
                        put("table", "habit_logs")
                        put("uuid", canonicalUuid)
                        if (clientUuidIfDivergent != null) put("client_uuid", clientUuidIfDivergent)
                        put("server_seq", existing.serverSeq)
                        put("updated_at", existing.updatedAt)
                        put("deleted", existing.deleted)
                        put("data", habitLogDataJson(existing.habitUuid, existing.logDate, existing.count, existing.memo, existing.created))
                    }
                }
            }
        } else if (item.updatedAt > existing.updatedAt) {
            val newSeq = db.nextSeq(conn, accountId)
            val mergedCreated = minOf(created, existing.created)
            updateHabitLogByUuid(
                conn = conn,
                accountId = accountId,
                uuid = canonicalUuid,
                serverSeq = newSeq,
                updatedAt = item.updatedAt,
                deleted = item.deleted,
                count = count,
                memo = memo,
                created = mergedCreated,
            )
            accepted += acceptedJson("habit_logs", item.uuid, newSeq, divergentUuid)
        } else {
            rejected += buildJsonObject {
                put("table", "habit_logs")
                put("uuid", canonicalUuid)
                if (clientUuidIfDivergent != null) put("client_uuid", clientUuidIfDivergent)
                put("server_seq", existing.serverSeq)
                put("updated_at", existing.updatedAt)
                put("deleted", existing.deleted)
                put("data", habitLogDataJson(existing.habitUuid, existing.logDate, existing.count, existing.memo, existing.created))
            }
        }
    }

    private fun selectStandardRow(conn: Connection, spec: TableSpec, accountId: String, uuid: String): PullChange? {
        val sql = """
            SELECT uuid, server_seq, updated_at, deleted, ${spec.selectSqlColumns}
            FROM ${spec.name}
            WHERE account_id = ? AND uuid = ?
        """.trimIndent()
        conn.prepareStatement(sql).use { ps ->
            ps.setString(1, accountId)
            ps.setString(2, uuid)
            ps.executeQuery().use { rs ->
                return if (rs.next()) spec.readPullChange(rs) else null
            }
        }
    }

    private fun insertStandardRow(
        conn: Connection,
        spec: TableSpec,
        accountId: String,
        uuid: String,
        serverSeq: Long,
        updatedAt: Long,
        deleted: Long,
        values: List<Any?>,
    ) {
        val placeholders = (1..(5 + spec.columns.size)).joinToString(", ") { "?" }
        val sql = """
            INSERT INTO ${spec.name} (account_id, uuid, server_seq, updated_at, deleted, ${spec.insertSqlColumns})
            VALUES ($placeholders)
        """.trimIndent()
        conn.prepareStatement(sql).use { ps ->
            ps.setString(1, accountId)
            ps.setString(2, uuid)
            ps.setLong(3, serverSeq)
            ps.setLong(4, updatedAt)
            ps.setLong(5, deleted)
            bindColumns(ps, 6, spec.columns, values)
            ps.executeUpdate()
        }
    }

    private fun updateStandardRow(
        conn: Connection,
        spec: TableSpec,
        accountId: String,
        uuid: String,
        serverSeq: Long,
        updatedAt: Long,
        deleted: Long,
        values: List<Any?>,
    ) {
        val setClause = spec.columns.joinToString(", ") { "${it.sqlName} = ?" }
        val sql = """
            UPDATE ${spec.name}
            SET server_seq = ?, updated_at = ?, deleted = ?, $setClause
            WHERE account_id = ? AND uuid = ?
        """.trimIndent()
        conn.prepareStatement(sql).use { ps ->
            ps.setLong(1, serverSeq)
            ps.setLong(2, updatedAt)
            ps.setLong(3, deleted)
            val nextIdx = bindColumns(ps, 4, spec.columns, values)
            ps.setString(nextIdx, accountId)
            ps.setString(nextIdx + 1, uuid)
            ps.executeUpdate()
        }
    }

    private fun selectHabitLogByUuid(conn: Connection, accountId: String, uuid: String): HabitLogRow? {
        conn.prepareStatement(
            """
            SELECT uuid, server_seq, updated_at, deleted, habit_uuid, log_date, count, memo, created
            FROM habit_logs
            WHERE account_id = ? AND uuid = ?
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, accountId)
            ps.setString(2, uuid)
            ps.executeQuery().use { rs ->
                return if (rs.next()) readHabitLogRow(rs) else null
            }
        }
    }

    private fun selectHabitLogByLogicalKey(conn: Connection, accountId: String, habitUuid: String, logDate: Long): HabitLogRow? {
        conn.prepareStatement(
            """
            SELECT uuid, server_seq, updated_at, deleted, habit_uuid, log_date, count, memo, created
            FROM habit_logs
            WHERE account_id = ? AND habit_uuid = ? AND log_date = ?
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, accountId)
            ps.setString(2, habitUuid)
            ps.setLong(3, logDate)
            ps.executeQuery().use { rs ->
                return if (rs.next()) readHabitLogRow(rs) else null
            }
        }
    }

    private fun readHabitLogRow(rs: ResultSet): HabitLogRow = HabitLogRow(
        uuid = rs.getString(1),
        serverSeq = rs.getLong(2),
        updatedAt = rs.getLong(3),
        deleted = rs.getLong(4),
        habitUuid = rs.getString(5),
        logDate = rs.getLong(6),
        count = rs.getLong(7),
        memo = rs.getString(8),
        created = rs.getLong(9),
    )

    private fun insertHabitLog(
        conn: Connection,
        accountId: String,
        uuid: String,
        serverSeq: Long,
        updatedAt: Long,
        deleted: Long,
        habitUuid: String,
        logDate: Long,
        count: Long,
        memo: String,
        created: Long,
    ) {
        conn.prepareStatement(
            """
            INSERT INTO habit_logs(
              account_id, uuid, server_seq, updated_at, deleted,
              habit_uuid, log_date, count, memo, created
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, accountId)
            ps.setString(2, uuid)
            ps.setLong(3, serverSeq)
            ps.setLong(4, updatedAt)
            ps.setLong(5, deleted)
            ps.setString(6, habitUuid)
            ps.setLong(7, logDate)
            ps.setLong(8, count)
            ps.setString(9, memo)
            ps.setLong(10, created)
            ps.executeUpdate()
        }
    }

    private fun updateHabitLogByUuid(
        conn: Connection,
        accountId: String,
        uuid: String,
        serverSeq: Long,
        updatedAt: Long,
        deleted: Long,
        count: Long,
        memo: String,
        created: Long,
    ) {
        conn.prepareStatement(
            """
            UPDATE habit_logs
            SET server_seq = ?, updated_at = ?, deleted = ?, count = ?, memo = ?, created = ?
            WHERE account_id = ? AND uuid = ?
            """.trimIndent()
        ).use { ps ->
            ps.setLong(1, serverSeq)
            ps.setLong(2, updatedAt)
            ps.setLong(3, deleted)
            ps.setLong(4, count)
            ps.setString(5, memo)
            ps.setLong(6, created)
            ps.setString(7, accountId)
            ps.setString(8, uuid)
            ps.executeUpdate()
        }
    }

    private fun bindColumns(
        ps: PreparedStatement,
        startIndex: Int,
        columns: List<ColDef>,
        values: List<Any?>,
    ): Int {
        var idx = startIndex
        for (i in columns.indices) {
            val col = columns[i]
            val value = values[i]
            when (col) {
                is ColDef.Str -> {
                    if (value == null) ps.setNull(idx, Types.VARCHAR) else ps.setString(idx, value as String)
                }
                is ColDef.Int64 -> {
                    if (value == null) ps.setNull(idx, Types.INTEGER) else ps.setLong(idx, value as Long)
                }
            }
            idx++
        }
        return idx
    }

    private fun JsonObject.nonBlankStringOrNull(key: String): String? {
        val el = this[key] ?: return null
        if (el is JsonNull) return null
        val prim = el as? JsonPrimitive ?: return null
        return prim.content.takeIf { it.isNotBlank() }
    }

    private fun canonicalPayload(deleted: Long, normalizedData: JsonObject): String {
        val envelope = buildJsonObject {
            put("deleted", deleted)
            put("data", normalizedData)
        }
        return JsonHelpers.canonicalString(envelope)
    }

    private fun acceptedJson(
        table: String,
        uuid: String,
        serverSeq: Long,
        canonicalUuid: String? = null,
    ): JsonObject = buildJsonObject {
        put("table", table)
        put("uuid", uuid)
        put("server_seq", serverSeq)
        if (canonicalUuid != null) {
            put("canonical_uuid", canonicalUuid)
        }
    }

    private fun rejectedJson(table: String, row: PullChange): JsonObject = buildJsonObject {
        put("table", table)
        put("uuid", row.uuid)
        put("server_seq", row.serverSeq)
        put("updated_at", row.updatedAt)
        put("deleted", row.deleted)
        put("data", row.data)
    }

    private fun habitLogDataJson(
        habitUuid: String,
        logDate: Long,
        count: Long,
        memo: String,
        created: Long,
    ): JsonObject = buildJsonObject {
        put("habit_uuid", habitUuid)
        put("log_date", logDate)
        put("count", count)
        put("memo", memo)
        put("created", created)
    }

    private sealed class ColDef(
        val jsonName: String,
        val sqlName: String,
    ) {
        class Str(
            jsonName: String,
            val required: Boolean = false,
            val nullable: Boolean = false,
            val default: String = "",
            sqlName: String = jsonName,
        ) : ColDef(jsonName, sqlName)

        class Int64(
            jsonName: String,
            val required: Boolean = false,
            val nullable: Boolean = false,
            val default: Long = 0L,
            sqlName: String = jsonName,
        ) : ColDef(jsonName, sqlName)
    }

    private data class NormalizedRow(
        val values: List<Any?>,
        val json: JsonObject,
    )

    private class TableSpec(
        val name: String,
        val columns: List<ColDef>,
    ) {
        val selectSqlColumns: String = columns.joinToString(", ") { it.sqlName }
        val insertSqlColumns: String = selectSqlColumns

        fun normalize(obj: JsonObject): NormalizedRow {
            val values = ArrayList<Any?>(columns.size)
            val jsonObj = buildJsonObject {
                for (col in columns) {
                    when (col) {
                        is ColDef.Str -> {
                            val v: String? = when {
                                col.required -> JsonHelpers.run { obj.reqString(col.jsonName) }
                                col.nullable -> JsonHelpers.run { obj.nullableString(col.jsonName) }
                                else -> JsonHelpers.run { obj.optString(col.jsonName, col.default) }
                            }
                            values += v
                            if (v == null) put(col.jsonName, JsonNull) else put(col.jsonName, JsonPrimitive(v))
                        }
                        is ColDef.Int64 -> {
                            val v: Long? = when {
                                col.required -> JsonHelpers.run { obj.reqLong(col.jsonName) }
                                col.nullable -> JsonHelpers.run { obj.nullableLong(col.jsonName) }
                                else -> JsonHelpers.run { obj.optLong(col.jsonName, col.default) }
                            }
                            values += v
                            if (v == null) put(col.jsonName, JsonNull) else put(col.jsonName, JsonPrimitive(v))
                        }
                    }
                }
            }
            return NormalizedRow(values, jsonObj)
        }

        fun readPullChange(rs: ResultSet): PullChange {
            val uuid = rs.getString(1)
            val serverSeq = rs.getLong(2)
            val updatedAt = rs.getLong(3)
            val deleted = rs.getLong(4)
            val data = buildJsonObject {
                for (i in columns.indices) {
                    val col = columns[i]
                    val colIdx = 5 + i
                    when (col) {
                        is ColDef.Str -> {
                            val v = rs.getString(colIdx)
                            if (v == null) put(col.jsonName, JsonNull) else put(col.jsonName, JsonPrimitive(v))
                        }
                        is ColDef.Int64 -> {
                            val raw = rs.getObject(colIdx)
                            if (raw == null) {
                                put(col.jsonName, JsonNull)
                            } else {
                                put(col.jsonName, JsonPrimitive((raw as Number).toLong()))
                            }
                        }
                    }
                }
            }
            return PullChange(name, serverSeq, uuid, updatedAt, deleted, data)
        }
    }

    private data class PullChange(
        val table: String,
        val serverSeq: Long,
        val uuid: String,
        val updatedAt: Long,
        val deleted: Long,
        val data: JsonObject,
    )

    private data class PushItem(
        val spec: TableSpec,
        val uuid: String,
        val updatedAt: Long,
        val deleted: Long,
        val values: List<Any?>,
        val normalizedData: JsonObject,
        val keepProject: Boolean = false,
    ) {
        /**
         * 客户端标记 `project_keep`：旧版解绑保护中的任务只同步其他字段，
         * 项目归属沿用服务端已有值，绝不用本地空归属覆盖。
         */
        fun keepingProjectOf(existing: PullChange): PushItem {
            val idx = spec.columns.indexOfFirst { it.jsonName == "project_uuid" }
            if (idx < 0) return this
            val kept = (existing.data["project_uuid"] as? JsonPrimitive)
                ?.takeIf { it !is JsonNull }?.contentOrNull
            val newValues = values.toMutableList().also { it[idx] = kept }
            val newData = JsonObject(
                normalizedData.toMutableMap().also { map ->
                    map["project_uuid"] = kept?.let { JsonPrimitive(it) } ?: JsonNull
                },
            )
            return copy(values = newValues, normalizedData = newData)
        }
    }

    private data class HabitLogRow(
        val uuid: String,
        val serverSeq: Long,
        val updatedAt: Long,
        val deleted: Long,
        val habitUuid: String,
        val logDate: Long,
        val count: Long,
        val memo: String,
        val created: Long,
    )

    companion object {
        const val MAX_PULL_LIMIT = 1000
        const val UNFILED_LIST_UUID = "7c3a1d9e-4b2f-4c6a-8d5e-1f0a2b3c4d5e"

        private val TABLE_SPECS = listOf(
            TableSpec(
                "lists",
                listOf(
                    ColDef.Str("name", required = true),
                    ColDef.Int64("color", required = true),
                    ColDef.Int64("icon", default = 0L),
                    ColDef.Str("grp", default = ""),
                    ColDef.Int64("sort", default = 0L),
                    ColDef.Int64("pin", default = 0L),
                    ColDef.Int64("default_kind", default = 0L),
                ),
            ),
            TableSpec(
                "ideas",
                listOf(
                    ColDef.Str("content", default = ""),
                    ColDef.Int64("created", required = true),
                ),
            ),
            TableSpec(
                "projects",
                listOf(
                    ColDef.Str("title", required = true),
                    ColDef.Str("description", default = ""),
                    ColDef.Int64("color", required = true),
                    ColDef.Int64("icon", default = 0L),
                    ColDef.Int64("target_date", nullable = true),
                    ColDef.Int64("status", default = 0L),
                    ColDef.Int64("pin", default = 0L),
                    ColDef.Int64("sort", default = 0L),
                    ColDef.Int64("created", required = true),
                    ColDef.Str("default_view", default = "list"),
                ),
            ),
            TableSpec(
                "tasks",
                listOf(
                    ColDef.Str("title", required = true),
                    ColDef.Int64("done", default = 0L),
                    ColDef.Int64("created", required = true),
                    ColDef.Int64("due", nullable = true),
                    ColDef.Int64("end", nullable = true, sqlName = "\"end\""),
                    ColDef.Str("note", default = ""),
                    ColDef.Int64("priority", default = 0L),
                    ColDef.Int64("completed", nullable = true),
                    ColDef.Str("list_uuid", nullable = true),
                    ColDef.Int64("remind", nullable = true),
                    ColDef.Int64("private", default = 0L),
                    ColDef.Str("project_uuid", nullable = true),
                    ColDef.Int64("sort", default = 0L),
                    ColDef.Int64("exec_status", default = 0L),
                    ColDef.Int64("follow_up_date", nullable = true),
                ),
            ),
            TableSpec(
                "reminders",
                listOf(
                    ColDef.Str("task_uuid", required = true),
                    ColDef.Int64("minutes", required = true),
                    ColDef.Int64("snooze", nullable = true),
                ),
            ),
            TableSpec(
                "subs",
                listOf(
                    ColDef.Str("task_uuid", required = true),
                    ColDef.Str("parent_uuid", nullable = true),
                    ColDef.Str("title", required = true),
                    ColDef.Int64("done", default = 0L),
                    ColDef.Int64("priority", default = 0L),
                    ColDef.Int64("sort", default = 0L),
                ),
            ),
            TableSpec(
                "habits",
                listOf(
                    ColDef.Str("title", required = true),
                    ColDef.Str("description", default = ""),
                    ColDef.Int64("icon", default = 0L),
                    ColDef.Int64("color", required = true),
                    ColDef.Int64("period_tag", default = 0L),
                    ColDef.Int64("freq_type", default = 1L),
                    ColDef.Int64("freq_value", default = 1L),
                    ColDef.Int64("target_count", default = 1L),
                    ColDef.Str("unit", default = "次"),
                    ColDef.Int64("remind_time", nullable = true),
                    ColDef.Int64("start_date", required = true),
                    ColDef.Int64("archived", default = 0L),
                    ColDef.Int64("sort", default = 0L),
                    ColDef.Int64("created", required = true),
                ),
            ),
            TableSpec(
                "habit_logs",
                listOf(
                    ColDef.Str("habit_uuid", required = true),
                    ColDef.Int64("log_date", required = true),
                    ColDef.Int64("count", default = 0L),
                    ColDef.Str("memo", default = ""),
                    ColDef.Int64("created", required = true),
                ),
            ),
            TableSpec(
                "notes",
                listOf(
                    ColDef.Str("list_uuid", nullable = true),
                    ColDef.Str("title", default = ""),
                    ColDef.Str("body", default = ""),
                    ColDef.Str("url", nullable = true),
                    ColDef.Int64("created", required = true),
                    ColDef.Int64("updated", required = true),
                    ColDef.Str("body_format", default = "plain"),
                    ColDef.Int64("pin", default = 0L),
                ),
            ),
            TableSpec(
                "attachments",
                listOf(
                    ColDef.Str("note_uuid", nullable = true),
                    ColDef.Str("idea_uuid", nullable = true),
                    ColDef.Str("path", required = true),
                    ColDef.Str("mime", required = true),
                    ColDef.Int64("size", default = 0L),
                    ColDef.Int64("duration", default = 0L),
                    ColDef.Int64("sort", default = 0L),
                    ColDef.Str("sha256", default = ""),
                ),
            ),
            TableSpec(
                "project_notes",
                listOf(
                    ColDef.Str("project_uuid", required = true),
                    ColDef.Str("note_uuid", required = true),
                    ColDef.Int64("created", required = true),
                ),
            ),
            TableSpec(
                "project_templates",
                listOf(
                    ColDef.Str("title", required = true),
                    ColDef.Str("description", default = ""),
                    ColDef.Int64("color", required = true),
                    ColDef.Int64("icon", default = 0L),
                    ColDef.Str("payload_json", default = "{}"),
                    ColDef.Int64("created", required = true),
                ),
            ),
        )

        private val TABLE_SPEC_MAP = TABLE_SPECS.associateBy { it.name }
    }
}
