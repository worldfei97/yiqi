package io.github.wufei.yiqi.sync

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlPreparedStatement
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.LegacyDataGuard
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.notes.NoteUtils
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/**
 * 自托管账号同步引擎（阶段 H）。
 *
 * - 账号：邮箱 + 密码注册/登录，短效 access_token + 设备绑定 refresh_token 自动续期；
 * - 增量：`server_seq` 单调游标拉取 + 客户端 `updated_at` LWW 合并；
 * - 媒体：附件 SHA-256 内容寻址，批量 `exists` 后流式上传，缺失文件后台下载并校验哈希；
 * - 逃生：首次同步前自动导出一份 `pre-sync-*.zip` 本地完整备份。
 *
 * 引擎只操作本地 SQLDelight 库与 `media/` 目录，平台层负责提供目录与设备标识。
 */
class SyncEngine(
    private val db: Db,
    private val mediaDir: File,
    private val stateDir: File,
    private val deviceId: String,
    private val deviceName: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val sessionFile = File(stateDir, "sync-session.json")
    private val stateFile = File(stateDir, "sync-state.json")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    @Volatile
    private var session: SyncSession? = loadSessionFile()

    @Volatile
    private var state: SyncState = loadStateFile()

    /** 当前登录会话；未登录返回 null（本地数据始终可用）。 */
    @Synchronized
    fun currentSession(): SyncSession? = session

    @Synchronized
    fun currentState(): SyncState = state

    /**
     * 整库恢复（导入备份）后重置本地同步游标与已推送修订缓存，但保留登录会话：
     * 下一次同步从游标 0 重新拉取并按恢复后的库重新推送，避免沿用旧库游标误判增量。
     */
    @Synchronized
    fun resetLocalSyncState() {
        state = SyncState()
        saveStateFile(state)
    }

    // ---------------------------------------------------------------------
    // 账号与认证
    // ---------------------------------------------------------------------

    @Synchronized
    fun register(serverUrl: String, email: String, password: String): SyncSession =
        authRequest(serverUrl, "/api/v1/auth/register", email, password)

    @Synchronized
    fun login(serverUrl: String, email: String, password: String): SyncSession =
        authRequest(serverUrl, "/api/v1/auth/login", email, password)

    private fun authRequest(serverUrl: String, path: String, email: String, password: String): SyncSession {
        val base = normalizeBaseUrl(serverUrl)
        val body = buildJsonObject {
            put("email", email.trim())
            put("password", password)
            put("device_id", deviceId)
            put("device_name", deviceName)
        }
        val resp = request(base, null, "POST", path, body, authorized = false)
        val obj = ensureOk(resp)
        val newSession = SyncSession(
            serverUrl = base,
            accountId = obj.string("account_id", ""),
            email = obj.string("email", email.trim()),
            deviceId = deviceId,
            deviceName = deviceName,
            accessToken = obj.string("access_token", ""),
            refreshToken = obj.string("refresh_token", ""),
            expiresAt = obj.long("expires_at", 0L),
        )
        if (newSession.accessToken.isEmpty() || newSession.refreshToken.isEmpty()) {
            throw SyncException(resp.status, "auth_error", "服务器未返回有效令牌")
        }
        val previousAccount = session?.accountId
        session = newSession
        saveSessionFile(newSession)
        if (!previousAccount.isNullOrBlank() && previousAccount != newSession.accountId) {
            // 切换账号：游标与已推送修订属于旧账号，必须重置；本地数据保留并参与首次合并
            state = SyncState()
            saveStateFile(state)
        }
        return newSession
    }

    /** 退出登录：清除令牌但保留本地数据（重新登录会重新合并，不丢本地内容）。 */
    @Synchronized
    fun logout() {
        session = null
        if (sessionFile.isFile) sessionFile.delete()
        // 游标与已推送修订都属于账号会话，退出后重置；本地 SQLite 与 media 原样保留
        state = SyncState()
        saveStateFile(state)
    }

    /** 刷新 access_token（refresh_token 轮换）；失败时保留本地数据并抛出异常。 */
    @Synchronized
    fun refreshSession(): SyncSession {
        val current = session ?: throw SyncException(401, "not_logged_in", "尚未登录")
        val resp = request(
            current.serverUrl,
            current,
            "POST",
            "/api/v1/auth/refresh",
            buildJsonObject {
                put("refresh_token", current.refreshToken)
                put("device_id", current.deviceId)
            },
            authorized = false,
        )
        if (resp.status == 401 || resp.status == 403) {
            // refresh_token 失效/设备被远程注销：清掉会话，避免后台每 5 分钟无意义重试
            logout()
            throw SyncException(resp.status, "device_revoked", "此设备已被远程注销，请重新登录")
        }
        val obj = ensureOk(resp)
        val updated = current.copy(
            accessToken = obj.string("access_token", current.accessToken),
            refreshToken = obj.string("refresh_token", current.refreshToken),
            expiresAt = obj.long("expires_at", current.expiresAt),
        )
        session = updated
        saveSessionFile(updated)
        return updated
    }

    private fun ensureFreshToken(): SyncSession {
        val current = session ?: throw SyncException(401, "not_logged_in", "请先登录账号")
        if (current.expiresAt > 0 && current.expiresAt - clock() < 60_000L) {
            return runCatching { refreshSession() }.getOrElse { current }
        }
        return current
    }

    @Synchronized
    fun listDevices(): List<SyncDevice> {
        val current = ensureFreshToken()
        val obj = ensureOk(request(current.serverUrl, current, "GET", "/api/v1/auth/devices"))
        return obj.array("devices").mapNotNull { el ->
            val d = el as? JsonObject ?: return@mapNotNull null
            SyncDevice(
                deviceId = d.string("device_id", ""),
                deviceName = d.string("device_name", ""),
                lastSyncAt = d.long("last_sync_at", 0L),
                current = d.bool("current", false),
            )
        }
    }

    @Synchronized
    fun revokeDevice(targetDeviceId: String) {
        val current = ensureFreshToken()
        val encoded = URLEncoder.encode(targetDeviceId, StandardCharsets.UTF_8).replace("+", "%20")
        ensureOk(request(current.serverUrl, current, "DELETE", "/api/v1/auth/devices/$encoded"), requireNonEmptyJson = false)
        if (targetDeviceId == current.deviceId) {
            session = null
            if (sessionFile.isFile) sessionFile.delete()
        }
    }

    // ---------------------------------------------------------------------
    // 增量同步
    // ---------------------------------------------------------------------

    /**
     * 执行一次完整同步：Pull -> Push -> 媒体上下行。
     *
     * 首次同步（本地已有数据）会在 [preSyncBackupDir] 生成 `pre-sync-*.zip`，
     * 保证任何云端合并前都有可回滚的本地完整副本。
     *
     * 失败时把友好错误与连续失败次数落盘，供自动同步退避与设置页展示；成功则清零。
     */
    @Synchronized
    fun syncNow(preSyncBackupDir: File? = null, includeMedia: Boolean = true): SyncResult =
        try {
            syncNowInternal(preSyncBackupDir, includeMedia)
        } catch (e: Throwable) {
            recordSyncFailure(e)
            throw e
        }

    /** 连续失败后的自动同步退避间隔（毫秒）；无失败时返回基础间隔。 */
    fun retryDelayMs(): Long = SyncBackoff.delayMs(state.consecutiveFailures)

    @Synchronized
    private fun recordSyncFailure(error: Throwable) {
        // 未登录/设备被注销属于会话状态，不是可重试的网络失败；不写入失败历史
        if (error is SyncException && error.code in NON_RETRYABLE_ERRORS) return
        val message = SyncErrorText.sync(error)
        state = state.copy(
            lastError = message.take(200),
            lastErrorAt = clock(),
            consecutiveFailures = (state.consecutiveFailures + 1).coerceAtMost(99),
        )
        saveStateFile(state)
    }

    private fun syncNowInternal(preSyncBackupDir: File?, includeMedia: Boolean): SyncResult {
        val current = ensureFreshToken()
        // 每轮同步前重新确认服务端能力（不按 URL 缓存）：旧服务端缺少 /meta 或协议不足时
        // 立即停止数据交换，保留离线使用；同地址后期降级也能被同一实例发现。
        ensureServerProtocol(current.serverUrl)
        val now = clock()
        SchemaMigrations.backfillUuids(db, now)
        refreshAttachmentHashes(now)

        var preSyncBackup: String? = null
        if (state.lastSyncAt == 0L && hasLocalData()) {
            preSyncBackup = runCatching { createPreSyncBackup(preSyncBackupDir ?: stateDir, now) }.getOrNull()
        }

        val appliedKeys = HashSet<String>()
        var pulled = 0
        var rejectedApplied = 0
        var overwrittenLocal = 0
        // 导入旧库不会更换账号。原游标之前的健康项目和任务也必须重新拉取一次。
        val replay = LegacyDataGuard.needsReplay(db)
        val pendingDeferred = if (replay) emptyList() else state.deferred

        // Step 1 · Pull：按 server_seq 翻页拉全，再与上次挂起变更合并后统一落库（父表优先）
        // 游标 since 仅在本地推进；只有整轮 Pull 翻页并落库成功后才提交到 state.lastPulledSeq，避免翻页中途失败丢页。
        var since = if (replay) 0L else state.lastPulledSeq
        val collected = ArrayList<SyncChange>()
        while (true) {
            val obj = ensureOk(
                request(
                    current.serverUrl,
                    current,
                    "GET",
                    "/api/v1/sync/pull?since_seq=$since&limit=500",
                ),
            )
            val changes = obj.array("changes")
            for (el in changes) {
                val o = el as? JsonObject ?: continue
                collected += SyncChange(
                    table = o.string("table", ""),
                    serverSeq = o.long("server_seq", 0L),
                    uuid = o.string("uuid", ""),
                    updatedAt = o.long("updated_at", 0L),
                    deleted = o.long("deleted", 0L),
                    data = o["data"] as? JsonObject ?: JsonObject(emptyMap()),
                )
            }
            val nextSince = obj.long("latest_seq", since)
            val hasMore = obj.bool("has_more", false)
            if (!hasMore) {
                since = nextSince
                break
            }
            if (nextSince <= since) {
                throw SyncException(200, "invalid_response", "服务端同步游标未推进，请稍后重试")
            }
            since = nextSince
        }

        val mergedIncoming = LinkedHashMap<String, SyncChange>(pendingDeferred.size + collected.size)
        for (ch in pendingDeferred) {
            val key = "${ch.table}:${ch.uuid}"
            val prev = mergedIncoming[key]
            if (prev == null || ch.updatedAt >= prev.updatedAt) {
                mergedIncoming[key] = ch
            }
        }
        for (ch in collected) {
            val key = "${ch.table}:${ch.uuid}"
            val prev = mergedIncoming[key]
            if (prev == null || ch.updatedAt >= prev.updatedAt) {
                mergedIncoming[key] = ch
            }
        }
        guardProjects = LegacyDataGuard.protectedProjectUuids(db)
        guardTasks = LegacyDataGuard.protectedTaskUuids(db)
        val resolvingLegacy = mergedIncoming.values.any {
            (it.table == "projects" && it.uuid in guardProjects && it.deleted == 0L) ||
                (it.table == "tasks" && it.uuid in guardTasks)
        }
        // 清理与用户删除无法完全区分。替换任何一方之前保留可恢复的本地版本，失败时不推进游标。
        if (resolvingLegacy && preSyncBackup == null) {
            preSyncBackup = createPreSyncBackup(preSyncBackupDir ?: stateDir, now)
        }
        val applied = applyAll(mergedIncoming.values.toList(), appliedKeys)
        pulled = applied.count
        overwrittenLocal += applied.overwrittenLocal
        state = state.copy(lastPulledSeq = since, deferred = applied.deferred)
        saveStateFile(state)
        if (replay) LegacyDataGuard.finishReplay(db)

        // Step 2 · Push：按「每行已同步修订号」增量推送，避免整库回推与时钟漂移影响
        val (localChanges, protectedProjects, awaitingOriginal) = pendingPush(appliedKeys)
        var pushed = 0
        var rejected = 0
        for (batch in localChanges.chunked(PUSH_BATCH)) {
            val batchRevisions = batch.associate { "${it.table}:${it.uuid}" to it.updatedAt }
            val payload = buildJsonObject {
                put("device_id", current.deviceId)
                put("protocol_version", SYNC_PROTOCOL_VERSION)
                put("changes", buildJsonArray { batch.forEach { add(it.toJson()) } })
            }
            val obj = ensureOk(request(current.serverUrl, current, "POST", "/api/v1/sync/push", payload))
            val accepted = obj.array("accepted")
            val updatedPushed = state.pushed.toMutableMap()
            for (el in accepted) {
                val a = el as? JsonObject ?: continue
                val key = "${a.string("table", "")}:${a.string("uuid", "")}"
                val rev = batchRevisions[key] ?: 0L
                updatedPushed[key] = maxOf(updatedPushed[key] ?: Long.MIN_VALUE, rev)
                if (a.string("table", "") == "habit_logs") {
                    val canonical = a.string("canonical_uuid", "")
                    if (canonical.isNotEmpty()) {
                        mergeHabitLogCanonical(a.string("uuid", ""), canonical)
                        updatedPushed["habit_logs:$canonical"] = maxOf(updatedPushed["habit_logs:$canonical"] ?: Long.MIN_VALUE, rev)
                    }
                }
                pushed++
            }
            for (el in obj.array("rejected")) {
                val r = el as? JsonObject ?: continue
                val change = SyncChange(
                    table = r.string("table", ""),
                    serverSeq = r.long("server_seq", 0L),
                    uuid = r.string("uuid", ""),
                    updatedAt = r.long("updated_at", 0L),
                    deleted = r.long("deleted", 0L),
                    data = r["data"] as? JsonObject ?: JsonObject(emptyMap()),
                )
                val outcome = applyRemote(change)
                if (outcome != ApplyOutcome.DEFERRED) {
                    appliedKeys += "${change.table}:${change.uuid}"
                    rejectedApplied++
                    if (outcome == ApplyOutcome.APPLIED && change.table != "habit_logs") {
                        overwrittenLocal++
                    }
                }
                val key = "${change.table}:${change.uuid}"
                updatedPushed[key] = maxOf(updatedPushed[key] ?: Long.MIN_VALUE, change.updatedAt)
                rejected++
            }
            state = state.copy(pushed = updatedPushed)
        }

        // Step 3 · 媒体（非阻塞语义：调用方应在后台线程运行整个 syncNow）
        var uploaded = 0
        var downloaded = 0
        var failedMediaUploads = 0
        var failedMediaDownloads = 0
        if (includeMedia) {
            val media = syncMediaInternal(current)
            uploaded = media.uploaded
            downloaded = media.downloaded
            failedMediaUploads = media.failedUploads
            failedMediaDownloads = media.failedDownloads
        }

        val mediaFailed = failedMediaUploads > 0 || failedMediaDownloads > 0
        val summary = buildString {
            append("拉取 $pulled · 推送 $pushed · 媒体 ↑$uploaded ↓$downloaded")
            if (resolvingLegacy) append(" · 已核对旧版记录，原数据保存在同步前备份")
            if (awaitingOriginal.isNotEmpty() || protectedProjects.isNotEmpty()) {
                append(" · 旧版记录待确认（项目 ${protectedProjects.size}、待办 ${awaitingOriginal.size}），请同步其他设备或手动确认项目归属")
            }
            if (mediaFailed) {
                append(" · 失败 ↑$failedMediaUploads ↓$failedMediaDownloads")
            }
            if (overwrittenLocal > 0) {
                append(" · 覆盖本地 $overwrittenLocal 处")
            }
        }
        val finishedAt = clock()
        state = state.copy(
            lastSyncAt = if (mediaFailed) state.lastSyncAt else finishedAt,
            // 仅在真正拉到远端新内容（行变更或媒体下载）时推进，
            // 供桌面端「收到手机端的新内容啦」气泡判断，避免每 5 分钟空同步误弹。
            lastContentAt = if (!mediaFailed && (pulled > 0 || downloaded > 0)) finishedAt else state.lastContentAt,
            lastSyncResult = summary,
            lastConflictAt = if (overwrittenLocal > 0) finishedAt else state.lastConflictAt,
            lastConflictCount = overwrittenLocal,
            lastError = "",
            lastErrorAt = 0L,
            consecutiveFailures = 0,
        )
        saveStateFile(state)
        return SyncResult(
            pulled = pulled,
            pushed = pushed,
            rejected = rejected + rejectedApplied,
            uploadedMedia = uploaded,
            downloadedMedia = downloaded,
            preSyncBackup = preSyncBackup,
            lastSeq = state.lastPulledSeq,
            syncedAt = state.lastSyncAt,
            deferred = state.deferred.size,
            lastSyncResult = state.lastSyncResult,
            failedMediaUploads = failedMediaUploads,
            failedMediaDownloads = failedMediaDownloads,
            overwrittenLocal = overwrittenLocal,
        )
    }

    /** 后台队列重试：仅处理上次未完成的媒体传输（离线恢复后调用）。 */
    @Synchronized
    fun flushPendingMedia(): Pair<Int, Int> {
        val current = ensureFreshToken()
        val media = syncMediaInternal(current)
        return media.uploaded to media.downloaded
    }

    private data class ApplySummary(
        val count: Int,
        val deferred: List<SyncChange>,
        val overwrittenLocal: Int,
    )

    /**
     * 判断本轮远端变更是否会覆盖一条「本地已改但尚未推送」的行。
     * `habit_logs` 走 MAX(count) 合并，不算覆盖；其余表按 LWW 远端较新即覆盖。
     */
    private fun unpushedLocalUpdatedAt(table: String, uuid: String): Long? {
        if (table == "habit_logs") return null
        val meta = localMeta(table, uuid) ?: return null
        val pushedRev = state.pushed["$table:$uuid"] ?: Long.MIN_VALUE
        return meta.first.takeIf { it > pushedRev }
    }

    private fun applyAll(changes: List<SyncChange>, appliedKeys: MutableSet<String>): ApplySummary {
        var totalApplied = 0
        var overwrittenLocal = 0
        var pending = changes.sortedWith(compareBy({ TABLE_PRIORITY[it.table] ?: 99 }, { it.serverSeq }))
        while (pending.isNotEmpty()) {
            var passApplied = 0
            val nextDeferred = ArrayList<SyncChange>()
            for (change in pending) {
                val dirtyLocalRev = unpushedLocalUpdatedAt(change.table, change.uuid)
                when (applyRemote(change)) {
                    ApplyOutcome.APPLIED -> {
                        passApplied++
                        totalApplied++
                        if (dirtyLocalRev != null && change.updatedAt >= dirtyLocalRev) {
                            overwrittenLocal++
                        }
                        val key = "${change.table}:${change.uuid}"
                        val local = localMeta(change.table, change.uuid)
                        // 远端行已按 LWW 落库时不再回推；若本地合并后时间戳更新（如打卡 MAX 合并），则留给本轮 Push
                        if (local == null || local.first <= change.updatedAt) {
                            appliedKeys += key
                        }
                        val rev = state.pushed[key] ?: Long.MIN_VALUE
                        if (change.updatedAt > rev) {
                            state = state.copy(pushed = state.pushed + (key to change.updatedAt))
                        }
                    }
                    ApplyOutcome.STALE -> Unit
                    ApplyOutcome.DEFERRED -> nextDeferred += change
                }
            }
            if (passApplied == 0 || nextDeferred.isEmpty()) {
                return ApplySummary(totalApplied, nextDeferred, overwrittenLocal)
            }
            pending = nextDeferred
        }
        return ApplySummary(totalApplied, emptyList(), overwrittenLocal)
    }

    // ---------------------------------------------------------------------
    // 远端变更落库（LWW）
    // ---------------------------------------------------------------------

    private enum class ApplyOutcome { APPLIED, STALE, DEFERRED }

    private fun applyRemote(change: SyncChange): ApplyOutcome {
        if (change.uuid.isBlank()) return ApplyOutcome.APPLIED
        return when (change.table) {
            "projects" -> applyProjects(change)
            "lists" -> applyLists(change)
            "ideas" -> applyIdeas(change)
            "tasks" -> applyTasks(change)
            "habits" -> applyHabits(change)
            "notes" -> applyNotes(change)
            "reminders" -> applyReminders(change)
            "subs" -> applySubs(change)
            "habit_logs" -> applyHabitLogs(change)
            "attachments" -> applyAttachments(change)
            "project_notes" -> applyProjectNotes(change)
            "project_templates" -> applyProjectTemplates(change)
            else -> ApplyOutcome.APPLIED
        }
    }

    private fun localMeta(table: String, uuid: String): Pair<Long, Long>? = readAll(
        "SELECT updated_at, deleted FROM $table WHERE uuid = ? LIMIT 1",
        1,
        { bindString(0, uuid) },
    ) { cursor -> (cursor.getLong(0) ?: 0L) to (cursor.getLong(1) ?: 0L) }.firstOrNull()

    private fun shouldApply(table: String, change: SyncChange, allowEqual: Boolean = true): Boolean {
        val meta = localMeta(table, change.uuid) ?: return true
        return if (allowEqual) change.updatedAt >= meta.first else change.updatedAt > meta.first
    }

    private fun shouldApplyAliased(table: String, uuid: String, updatedAt: Long, deleted: Long): Boolean {
        val meta = localMeta(table, uuid) ?: return true
        return updatedAt >= meta.first
    }

    private fun applyLists(c: SyncChange): ApplyOutcome {
        if (!shouldApply("lists", c)) return ApplyOutcome.STALE
        val effectiveDeleted = if (c.uuid == SchemaMigrations.UNFILED_LIST_UUID) 0L else c.deleted
        val d = c.data
        val values = listOf(
            d.text("name"), d.long("color", 0L), d.long("icon", 0L), d.text("grp"),
            d.long("sort", 0L), d.long("pin", 0L), d.long("default_kind", 0L),
        )
        val existing = idOf("lists", c.uuid)
        if (existing == null) {
            exec(
                "INSERT INTO lists (name, color, icon, grp, sort, pin, default_kind, uuid, deleted, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
                10,
            ) {
                bindString(0, values[0] as String); bindLong(1, values[1] as Long); bindLong(2, values[2] as Long)
                bindString(3, values[3] as String); bindLong(4, values[4] as Long); bindLong(5, values[5] as Long)
                bindLong(6, values[6] as Long); bindString(7, c.uuid); bindLong(8, effectiveDeleted); bindLong(9, c.updatedAt)
            }
        } else {
            exec(
                "UPDATE lists SET name=?, color=?, icon=?, grp=?, sort=?, pin=?, default_kind=?, deleted=?, updated_at=? WHERE _id=?",
                10,
            ) {
                bindString(0, values[0] as String); bindLong(1, values[1] as Long); bindLong(2, values[2] as Long)
                bindString(3, values[3] as String); bindLong(4, values[4] as Long); bindLong(5, values[5] as Long)
                bindLong(6, values[6] as Long); bindLong(7, effectiveDeleted); bindLong(8, c.updatedAt); bindLong(9, existing)
            }
            if (effectiveDeleted > 0L && c.uuid != SchemaMigrations.UNFILED_LIST_UUID) {
                val hasAliveNotes = readAll(
                    "SELECT 1 FROM notes WHERE list_id = ? AND deleted = 0 LIMIT 1",
                    1,
                    { bindLong(0, existing) },
                ) { 1 }.isNotEmpty()
                if (hasAliveNotes) {
                    val moveAt = maxOf(clock(), c.updatedAt)
                    val unfiledId = ensureUnfiledListId(moveAt)
                    exec(
                        "UPDATE notes SET list_id = ?, updated_at = MAX(?, updated_at + 1) WHERE list_id = ? AND deleted = 0",
                        3,
                    ) {
                        bindLong(0, unfiledId)
                        bindLong(1, moveAt)
                        bindLong(2, existing)
                    }
                }
                val hasAliveTasks = readAll(
                    "SELECT 1 FROM tasks WHERE list_id = ? AND deleted = 0 LIMIT 1",
                    1,
                    { bindLong(0, existing) },
                ) { 1 }.isNotEmpty()
                if (hasAliveTasks) {
                    val moveAt = maxOf(clock(), c.updatedAt)
                    exec(
                        "UPDATE tasks SET list_id = NULL, updated_at = MAX(?, updated_at + 1) WHERE list_id = ? AND deleted = 0",
                        2,
                    ) {
                        bindLong(0, moveAt)
                        bindLong(1, existing)
                    }
                }
            }
        }
        return ApplyOutcome.APPLIED
    }

    private fun applyIdeas(c: SyncChange): ApplyOutcome {
        if (!shouldApply("ideas", c)) return ApplyOutcome.STALE
        val content = c.data.text("content")
        val created = c.data.long("created", c.updatedAt)
        val existing = idOf("ideas", c.uuid)
        if (existing == null) {
            exec("INSERT INTO ideas (content, created, uuid, deleted, updated_at) VALUES (?,?,?,?,?)", 5) {
                bindString(0, content); bindLong(1, created); bindString(2, c.uuid)
                bindLong(3, c.deleted); bindLong(4, c.updatedAt)
            }
        } else {
            exec("UPDATE ideas SET content=?, created=?, deleted=?, updated_at=? WHERE _id=?", 5) {
                bindString(0, content); bindLong(1, created); bindLong(2, c.deleted)
                bindLong(3, c.updatedAt); bindLong(4, existing)
            }
        }
        return ApplyOutcome.APPLIED
    }

    private fun applyProjects(c: SyncChange): ApplyOutcome {
        // 旧版误删保护：远端项目仍存活时强制恢复本地（即使本地软删时间戳更新）
        val restoreProtected = c.uuid in guardProjects && c.deleted == 0L
        if (!restoreProtected && !shouldApply("projects", c)) return ApplyOutcome.STALE
        val d = c.data
        val defaultView = ProjectMath.ProjectView.normalize(d.textOrNull("default_view"))
        val existing = idOf("projects", c.uuid)
        if (existing == null) {
            exec(
                "INSERT INTO projects (title, description, color, icon, target_date, status, pin, sort, created, default_view, uuid, deleted, updated_at) " +
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                13,
            ) {
                bindString(0, d.text("title")); bindString(1, d.text("description"))
                bindLong(2, d.long("color", 0L)); bindLong(3, d.long("icon", 0L))
                bindLong(4, d.longOrNull("target_date")); bindLong(5, d.long("status", 0L))
                bindLong(6, d.long("pin", 0L)); bindLong(7, d.long("sort", 0L))
                bindLong(8, d.long("created", c.updatedAt)); bindString(9, defaultView)
                bindString(10, c.uuid); bindLong(11, c.deleted); bindLong(12, c.updatedAt)
            }
        } else {
            exec(
                "UPDATE projects SET title=?, description=?, color=?, icon=?, target_date=?, status=?, pin=?, sort=?, created=?, default_view=?, deleted=?, updated_at=? WHERE _id=?",
                13,
            ) {
                bindString(0, d.text("title")); bindString(1, d.text("description"))
                bindLong(2, d.long("color", 0L)); bindLong(3, d.long("icon", 0L))
                bindLong(4, d.longOrNull("target_date")); bindLong(5, d.long("status", 0L))
                bindLong(6, d.long("pin", 0L)); bindLong(7, d.long("sort", 0L))
                bindLong(8, d.long("created", c.updatedAt)); bindString(9, defaultView)
                bindLong(10, c.deleted); bindLong(11, c.updatedAt); bindLong(12, existing)
            }
        }
        if (restoreProtected) {
            LegacyDataGuard.clearProjectProtection(db, c.uuid)
            guardProjects = guardProjects - c.uuid
        }
        return ApplyOutcome.APPLIED
    }

    // 把恢复后的实际更改叠加到远端原件。没有变化的清理字段绝不参与时间戳仲裁。
    private fun mergeCleanup(remote: SyncChange, base: JsonObject, id: Long): SyncChange {
        val task = db.yiqi.tasksQueries.selectTaskById(id).executeAsOne()
        if (task.updated_at <= remote.updatedAt) return remote
        val listUuid = task.list_id?.let { key ->
            db.yiqi.listsQueries.selectAllLists().executeAsList().firstOrNull { it._id == key }?.uuid
        }
        val local = LegacyDataGuard.taskFields(task, listUuid)
        val edits = local.keys.filterTo(mutableSetOf()) { it in base && local[it] != base[it] }
        if (edits.isEmpty()) return remote
        // 日期区间和完成状态各自保持一致。仅改优先级不会复活远端已删除的任务。
        val status = setOf("done", "completed", "exec_status", "follow_up_date")
        if (edits.any { it in status }) edits.addAll(status)
        if ("due" in edits || "end" in edits) edits.addAll(listOf("due", "end"))
        return remote.copy(
            updatedAt = task.updated_at,
            deleted = if ("deleted" in edits) task.deleted else remote.deleted,
            data = JsonObject(remote.data + local.filterKeys { it in edits && it != "deleted" }),
        )
    }

    private fun applyTasks(incoming: SyncChange): ApplyOutcome {
        val existing = idOf("tasks", incoming.uuid)
        val protected = incoming.uuid in guardTasks
        val base = if (protected) LegacyDataGuard.cleanupBase(db, incoming.uuid) else null
        val c = if (base != null && existing != null) mergeCleanup(incoming, base, existing) else incoming
        val d = c.data
        val listId = d.textOrNull("list_uuid")?.let { activeListId(it) }
        val projectUuid = d.textOrNull("project_uuid")
        // 项目主任务：project_uuid 解析不到（项目行未到达）时挂起等待重放
        val projectId = projectUuid?.let { idOf("projects", it) } ?: run {
            if (projectUuid != null) return ApplyOutcome.DEFERRED else null
        }
        // 旧版解绑保护：远端带有权威项目归属时，
        // - 本地较新（真实编辑/删除）：保留本地内容与删除状态，只补回 project_id，不推进 updated_at，随后按真实版本推送；
        // - 远端较新或相同：走完整 LWW 落库（标题/备注/优先级/完成/删除/归属全部应用）并解除保护。
        val forceLink = protected && (projectId != null || base != null) && existing != null
        if (forceLink && base == null) {
            val localUpdatedAt = localMeta("tasks", c.uuid)?.first
            if (localUpdatedAt != null && localUpdatedAt > c.updatedAt) {
                exec("UPDATE tasks SET project_id=? WHERE _id=?", 2) {
                    bindLong(0, projectId); bindLong(1, existing)
                }
                LegacyDataGuard.clearTaskProtection(db, c.uuid)
                guardTasks = guardTasks - c.uuid
                return ApplyOutcome.APPLIED
            }
        }
        if (!forceLink && !shouldApply("tasks", c)) return ApplyOutcome.STALE
        val done = d.long("done", 0L)
        val rawExecStatus = d.longOrNull("exec_status")
            ?: if (done != 0L) ProjectMath.TaskExecStatus.DONE else ProjectMath.TaskExecStatus.TODO
        val execStatus = ProjectMath.TaskExecStatus.normalize(rawExecStatus, done)
        val followUpDate = d.longOrNull("follow_up_date")
        if (existing == null) {
            exec(
                "INSERT INTO tasks (title, done, created, due, \"end\", note, priority, completed, list_id, remind, private, project_id, sort, exec_status, follow_up_date, uuid, deleted, updated_at) " +
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                18,
            ) {
                bindString(0, d.text("title")); bindLong(1, done); bindLong(2, d.long("created", c.updatedAt))
                bindLong(3, d.longOrNull("due")); bindLong(4, d.longOrNull("end")?.takeIf { it > 0L })
                bindString(5, d.text("note")); bindLong(6, d.long("priority", 0L))
                bindLong(7, d.longOrNull("completed")); bindLong(8, listId)
                bindLong(9, d.longOrNull("remind")); bindLong(10, d.long("private", 0L))
                bindLong(11, projectId); bindLong(12, d.long("sort", 0L))
                bindLong(13, execStatus); bindLong(14, followUpDate)
                bindString(15, c.uuid); bindLong(16, c.deleted); bindLong(17, c.updatedAt)
            }
        } else {
            exec(
                "UPDATE tasks SET title=?, done=?, created=?, due=?, \"end\"=?, note=?, priority=?, completed=?, list_id=?, remind=?, private=?, project_id=?, sort=?, exec_status=?, follow_up_date=?, deleted=?, updated_at=? WHERE _id=?",
                18,
            ) {
                bindString(0, d.text("title")); bindLong(1, done); bindLong(2, d.long("created", c.updatedAt))
                bindLong(3, d.longOrNull("due")); bindLong(4, d.longOrNull("end")?.takeIf { it > 0L })
                bindString(5, d.text("note")); bindLong(6, d.long("priority", 0L))
                bindLong(7, d.longOrNull("completed")); bindLong(8, listId)
                bindLong(9, d.longOrNull("remind")); bindLong(10, d.long("private", 0L))
                bindLong(11, projectId); bindLong(12, d.long("sort", 0L))
                bindLong(13, execStatus); bindLong(14, followUpDate)
                bindLong(15, c.deleted); bindLong(16, c.updatedAt); bindLong(17, existing)
            }
        }
        if (protected && (projectId != null || base != null)) {
            LegacyDataGuard.clearTaskProtection(db, c.uuid)
            guardTasks = guardTasks - c.uuid
        }
        return ApplyOutcome.APPLIED
    }

    private fun applyProjectNotes(c: SyncChange): ApplyOutcome {
        val d = c.data
        val projectUuid = d.text("project_uuid")
        val noteUuid = d.text("note_uuid")
        val projectId = idOf("projects", projectUuid) ?: return ApplyOutcome.DEFERRED
        val noteId = idOf("notes", noteUuid) ?: return ApplyOutcome.DEFERRED
        val created = d.long("created", c.updatedAt)

        // 先按 uuid 查
        val existingByUuid = readAll(
            "SELECT _id, updated_at FROM project_notes WHERE uuid = ? LIMIT 1",
            1,
            { bindString(0, c.uuid) },
        ) { cursor -> (cursor.getLong(0) ?: 0L) to (cursor.getLong(1) ?: 0L) }.firstOrNull()
        if (existingByUuid != null) {
            val (id, updatedAt) = existingByUuid
            if (c.updatedAt < updatedAt) return ApplyOutcome.STALE
            exec(
                "UPDATE project_notes SET project_id=?, note_id=?, created=?, deleted=?, updated_at=? WHERE _id=?",
                6,
            ) {
                bindLong(0, projectId); bindLong(1, noteId); bindLong(2, created)
                bindLong(3, c.deleted); bindLong(4, c.updatedAt); bindLong(5, id)
            }
            return ApplyOutcome.APPLIED
        }

        // 再按业务唯一键 (project_id, note_id) 查（不同设备离线新建同一对关联时 uuid 不同）
        val existingByPair = readAll(
            "SELECT _id, uuid, updated_at FROM project_notes WHERE project_id = ? AND note_id = ? LIMIT 1",
            2,
            { bindLong(0, projectId); bindLong(1, noteId) },
        ) { cursor ->
            Triple(cursor.getLong(0) ?: 0L, cursor.getString(1) ?: "", cursor.getLong(2) ?: 0L)
        }.firstOrNull()
        if (existingByPair != null) {
            val (id, localUuid, localUpdatedAt) = existingByPair
            // 确定性收敛：先比 updated_at，再比 uuid 字典序，保证双端最终保留同一行且不触发 UNIQUE 崩溃
            val incomingWins = when {
                c.updatedAt != localUpdatedAt -> c.updatedAt > localUpdatedAt
                else -> c.uuid > localUuid
            }
            if (!incomingWins) return ApplyOutcome.STALE
            exec(
                "UPDATE project_notes SET project_id=?, note_id=?, created=?, uuid=?, deleted=?, updated_at=? WHERE _id=?",
                7,
            ) {
                bindLong(0, projectId); bindLong(1, noteId); bindLong(2, created)
                bindString(3, c.uuid); bindLong(4, c.deleted); bindLong(5, c.updatedAt); bindLong(6, id)
            }
            return ApplyOutcome.APPLIED
        }

        exec(
            "INSERT INTO project_notes (project_id, note_id, created, uuid, deleted, updated_at) VALUES (?,?,?,?,?,?)",
            6,
        ) {
            bindLong(0, projectId); bindLong(1, noteId); bindLong(2, created)
            bindString(3, c.uuid); bindLong(4, c.deleted); bindLong(5, c.updatedAt)
        }
        return ApplyOutcome.APPLIED
    }

    private fun applyProjectTemplates(c: SyncChange): ApplyOutcome {
        if (!shouldApply("project_templates", c)) return ApplyOutcome.STALE
        val d = c.data
        val existing = idOf("project_templates", c.uuid)
        if (existing == null) {
            exec(
                "INSERT INTO project_templates (title, description, color, icon, payload_json, created, deleted, uuid, updated_at) " +
                    "VALUES (?,?,?,?,?,?,?,?,?)",
                9,
            ) {
                bindString(0, d.text("title")); bindString(1, d.text("description"))
                bindLong(2, d.long("color", 0L)); bindLong(3, d.long("icon", 0L))
                bindString(4, d.text("payload_json", "{}")); bindLong(5, d.long("created", c.updatedAt))
                bindLong(6, c.deleted); bindString(7, c.uuid); bindLong(8, c.updatedAt)
            }
        } else {
            exec(
                "UPDATE project_templates SET title=?, description=?, color=?, icon=?, payload_json=?, created=?, deleted=?, updated_at=? WHERE _id=?",
                9,
            ) {
                bindString(0, d.text("title")); bindString(1, d.text("description"))
                bindLong(2, d.long("color", 0L)); bindLong(3, d.long("icon", 0L))
                bindString(4, d.text("payload_json", "{}")); bindLong(5, d.long("created", c.updatedAt))
                bindLong(6, c.deleted); bindLong(7, c.updatedAt); bindLong(8, existing)
            }
        }
        return ApplyOutcome.APPLIED
    }

    private fun applyHabits(c: SyncChange): ApplyOutcome {
        if (!shouldApply("habits", c)) return ApplyOutcome.STALE
        val d = c.data
        val existing = idOf("habits", c.uuid)
        if (existing == null) {
            exec(
                "INSERT INTO habits (title, description, icon, color, period_tag, freq_type, freq_value, target_count, unit, " +
                    "remind_time, start_date, archived, sort, created, uuid, deleted, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                17,
            ) {
                bindString(0, d.text("title")); bindString(1, d.text("description")); bindLong(2, d.long("icon", 0L))
                bindLong(3, d.long("color", 0L)); bindLong(4, d.long("period_tag", 0L)); bindLong(5, d.long("freq_type", 1L))
                bindLong(6, d.long("freq_value", 1L)); bindLong(7, d.long("target_count", 1L)); bindString(8, d.text("unit", "次"))
                bindLong(9, d.longOrNull("remind_time")); bindLong(10, d.long("start_date", 0L))
                bindLong(11, d.long("archived", 0L)); bindLong(12, d.long("sort", 0L)); bindLong(13, d.long("created", c.updatedAt))
                bindString(14, c.uuid); bindLong(15, c.deleted); bindLong(16, c.updatedAt)
            }
        } else {
            exec(
                "UPDATE habits SET title=?, description=?, icon=?, color=?, period_tag=?, freq_type=?, freq_value=?, target_count=?, " +
                    "unit=?, remind_time=?, start_date=?, archived=?, sort=?, created=?, deleted=?, updated_at=? WHERE _id=?",
                17,
            ) {
                bindString(0, d.text("title")); bindString(1, d.text("description")); bindLong(2, d.long("icon", 0L))
                bindLong(3, d.long("color", 0L)); bindLong(4, d.long("period_tag", 0L)); bindLong(5, d.long("freq_type", 1L))
                bindLong(6, d.long("freq_value", 1L)); bindLong(7, d.long("target_count", 1L)); bindString(8, d.text("unit", "次"))
                bindLong(9, d.longOrNull("remind_time")); bindLong(10, d.long("start_date", 0L))
                bindLong(11, d.long("archived", 0L)); bindLong(12, d.long("sort", 0L)); bindLong(13, d.long("created", c.updatedAt))
                bindLong(14, c.deleted); bindLong(15, c.updatedAt); bindLong(16, existing)
            }
        }
        return ApplyOutcome.APPLIED
    }

    private fun applyNotes(c: SyncChange): ApplyOutcome {
        if (!shouldApply("notes", c)) return ApplyOutcome.STALE
        val d = c.data
        val listUuid = d.textOrNull("list_uuid")
        val listId = listUuid?.let { activeListId(it) }
            ?: ensureUnfiledListId(maxOf(clock(), c.updatedAt))
        val existing = idOf("notes", c.uuid)
        if (existing == null) {
            exec(
                "INSERT INTO notes (list_id, title, body, url, created, updated, body_format, pin, uuid, deleted, updated_at) " +
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                11,
            ) {
                bindLong(0, listId)
                bindString(1, d.text("title")); bindString(2, d.text("body"))
                bindString(3, d.textOrNull("url")); bindLong(4, d.long("created", c.updatedAt))
                bindLong(5, d.long("updated", c.updatedAt)); bindString(6, d.text("body_format", "plain"))
                bindLong(7, d.long("pin", 0L)); bindString(8, c.uuid); bindLong(9, c.deleted); bindLong(10, c.updatedAt)
            }
        } else {
            exec(
                "UPDATE notes SET list_id=?, title=?, body=?, url=?, created=?, updated=?, body_format=?, pin=?, deleted=?, updated_at=? WHERE _id=?",
                11,
            ) {
                bindLong(0, listId)
                bindString(1, d.text("title")); bindString(2, d.text("body"))
                bindString(3, d.textOrNull("url")); bindLong(4, d.long("created", c.updatedAt))
                bindLong(5, d.long("updated", c.updatedAt)); bindString(6, d.text("body_format", "plain"))
                bindLong(7, d.long("pin", 0L)); bindLong(8, c.deleted); bindLong(9, c.updatedAt); bindLong(10, existing)
            }
        }
        return ApplyOutcome.APPLIED
    }

    private fun applyReminders(c: SyncChange): ApplyOutcome {
        val taskUuid = c.data.text("task_uuid")
        val taskId = idOf("tasks", taskUuid) ?: return ApplyOutcome.DEFERRED
        if (!shouldApply("reminders", c)) return ApplyOutcome.STALE
        val minutes = c.data.long("minutes", 0L)
        val snooze = c.data.longOrNull("snooze")
        val existing = idOf("reminders", c.uuid)
        if (existing == null) {
            exec("INSERT INTO reminders (task, minutes, snooze, uuid, deleted, updated_at) VALUES (?,?,?,?,?,?)", 6) {
                bindLong(0, taskId); bindLong(1, minutes); bindLong(2, snooze)
                bindString(3, c.uuid); bindLong(4, c.deleted); bindLong(5, c.updatedAt)
            }
        } else {
            exec("UPDATE reminders SET task=?, minutes=?, snooze=?, deleted=?, updated_at=? WHERE _id=?", 6) {
                bindLong(0, taskId); bindLong(1, minutes); bindLong(2, snooze)
                bindLong(3, c.deleted); bindLong(4, c.updatedAt); bindLong(5, existing)
            }
        }
        return ApplyOutcome.APPLIED
    }

    private fun applySubs(c: SyncChange): ApplyOutcome {
        val taskUuid = c.data.text("task_uuid")
        val taskId = idOf("tasks", taskUuid) ?: return ApplyOutcome.DEFERRED
        val parentUuid = c.data.textOrNull("parent_uuid")
        val resolvedParentId = if (parentUuid != null) {
            idOf("subs", parentUuid) ?: return ApplyOutcome.DEFERRED
        } else null
        if (!shouldApply("subs", c)) return ApplyOutcome.STALE
        val existing = idOf("subs", c.uuid)
        val safeParentId = if (resolvedParentId != null && resolvedParentId == existing) null else resolvedParentId
        val priority = c.data.long("priority", 0L)
        if (existing == null) {
            exec("INSERT INTO subs (task, parent_id, title, done, priority, sort, uuid, deleted, updated_at) VALUES (?,?,?,?,?,?,?,?,?)", 9) {
                bindLong(0, taskId); bindLong(1, safeParentId); bindString(2, c.data.text("title"))
                bindLong(3, c.data.long("done", 0L)); bindLong(4, priority)
                bindLong(5, c.data.long("sort", 0L)); bindString(6, c.uuid)
                bindLong(7, c.deleted); bindLong(8, c.updatedAt)
            }
        } else {
            exec("UPDATE subs SET task=?, parent_id=?, title=?, done=?, priority=?, sort=?, deleted=?, updated_at=? WHERE _id=?", 9) {
                bindLong(0, taskId); bindLong(1, safeParentId); bindString(2, c.data.text("title"))
                bindLong(3, c.data.long("done", 0L)); bindLong(4, priority)
                bindLong(5, c.data.long("sort", 0L)); bindLong(6, c.deleted)
                bindLong(7, c.updatedAt); bindLong(8, existing)
            }
        }
        return ApplyOutcome.APPLIED
    }

    private fun applyHabitLogs(c: SyncChange): ApplyOutcome {
        val habitUuid = c.data.text("habit_uuid")
        val habitId = idOf("habits", habitUuid) ?: return ApplyOutcome.DEFERRED
        val logDate = c.data.long("log_date", 0L)
        val remoteCount = c.data.long("count", 0L)
        val memo = c.data.text("memo")
        val created = c.data.long("created", c.updatedAt)

        // 先按 uuid 找，再按业务唯一键 (habit, log_date) 找（不同设备同日生成的 uuid 不同）
        var existingRow = readAll(
            "SELECT _id, uuid, updated_at, count, deleted, memo, created FROM habit_logs WHERE uuid = ? LIMIT 1",
            1,
            { bindString(0, c.uuid) },
        ) { cursor ->
            HabitLogMeta(
                id = cursor.getLong(0) ?: 0L,
                uuid = cursor.getString(1) ?: "",
                updatedAt = cursor.getLong(2) ?: 0L,
                count = cursor.getLong(3) ?: 0L,
                deleted = cursor.getLong(4) ?: 0L,
                memo = cursor.getString(5) ?: "",
                created = cursor.getLong(6) ?: 0L,
            )
        }.firstOrNull()
        if (existingRow == null) {
            existingRow = readAll(
                "SELECT _id, uuid, updated_at, count, deleted, memo, created FROM habit_logs WHERE habit = ? AND log_date = ? LIMIT 1",
                2,
                { bindLong(0, habitId); bindLong(1, logDate) },
            ) { cursor ->
                HabitLogMeta(
                    id = cursor.getLong(0) ?: 0L,
                    uuid = cursor.getString(1) ?: "",
                    updatedAt = cursor.getLong(2) ?: 0L,
                    count = cursor.getLong(3) ?: 0L,
                    deleted = cursor.getLong(4) ?: 0L,
                    memo = cursor.getString(5) ?: "",
                    created = cursor.getLong(6) ?: 0L,
                )
            }.firstOrNull()
        }
        if (existingRow == null) {
            exec("INSERT INTO habit_logs (habit, habit_uuid, log_date, count, memo, created, uuid, deleted, updated_at) VALUES (?,?,?,?,?,?,?,?,?)", 9) {
                bindLong(0, habitId); bindString(1, habitUuid); bindLong(2, logDate); bindLong(3, remoteCount)
                bindString(4, memo); bindLong(5, created); bindString(6, c.uuid); bindLong(7, c.deleted); bindLong(8, c.updatedAt)
            }
            return ApplyOutcome.APPLIED
        }

        val delta = c.updatedAt - existingRow.updatedAt
        val concurrentWindow = abs(delta) < 1000L
        if (concurrentWindow) {
            if (c.deleted == 0L && existingRow.deleted == 0L) {
                // 同一自然日 1000ms 并发窗口内双端均活跃打卡：取 MAX(count) 防漏计次；
                // 若本地胜出导致合并结果大于远端，抬高 updated_at 以便本轮回推收敛双端与服务端。
                val mergedCount = maxOf(remoteCount, existingRow.count)
                val mergedCreated = minOf(created, existingRow.created)
                val mergedMemo = when {
                    c.updatedAt == existingRow.updatedAt && memo.isNotBlank() && existingRow.memo.isNotBlank() ->
                        maxOf(memo, existingRow.memo)
                    c.updatedAt >= existingRow.updatedAt && memo.isNotBlank() -> memo
                    existingRow.memo.isNotBlank() -> existingRow.memo
                    else -> memo
                }
                val needsRePush = mergedCount != remoteCount || mergedMemo != memo || mergedCreated != created
                val finalUpdatedAt = if (needsRePush) maxOf(c.updatedAt, existingRow.updatedAt) + 1L else c.updatedAt
                exec("UPDATE habit_logs SET habit=?, habit_uuid=?, log_date=?, count=?, memo=?, created=?, uuid=?, deleted=?, updated_at=? WHERE _id=?", 10) {
                    bindLong(0, habitId); bindString(1, habitUuid); bindLong(2, logDate); bindLong(3, mergedCount)
                    bindString(4, mergedMemo); bindLong(5, mergedCreated); bindString(6, c.uuid)
                    bindLong(7, 0L); bindLong(8, finalUpdatedAt); bindLong(9, existingRow.id)
                }
                return ApplyOutcome.APPLIED
            }
            // 至少一方存在删除墓碑：按更晚 updated_at 裁决，同毫秒下墓碑优先，避免复活已明确删除的记录
            val remoteWins = when {
                delta > 0L -> true
                delta < 0L -> false
                else -> c.deleted > existingRow.deleted || (c.deleted == existingRow.deleted && remoteCount >= existingRow.count)
            }
            if (!remoteWins) return ApplyOutcome.STALE
            exec("UPDATE habit_logs SET habit=?, habit_uuid=?, log_date=?, count=?, memo=?, created=?, uuid=?, deleted=?, updated_at=? WHERE _id=?", 10) {
                bindLong(0, habitId); bindString(1, habitUuid); bindLong(2, logDate); bindLong(3, remoteCount)
                bindString(4, memo); bindLong(5, minOf(created, existingRow.created)); bindString(6, c.uuid)
                bindLong(7, c.deleted); bindLong(8, c.updatedAt); bindLong(9, existingRow.id)
            }
            return ApplyOutcome.APPLIED
        }

        if (delta < 0L) return ApplyOutcome.STALE
        exec("UPDATE habit_logs SET habit=?, habit_uuid=?, log_date=?, count=?, memo=?, created=?, uuid=?, deleted=?, updated_at=? WHERE _id=?", 10) {
            bindLong(0, habitId); bindString(1, habitUuid); bindLong(2, logDate); bindLong(3, remoteCount)
            bindString(4, memo); bindLong(5, minOf(created, existingRow.created)); bindString(6, c.uuid)
            bindLong(7, c.deleted); bindLong(8, c.updatedAt); bindLong(9, existingRow.id)
        }
        return ApplyOutcome.APPLIED
    }

    private fun applyAttachments(c: SyncChange): ApplyOutcome {
        val noteUuid = c.data.textOrNull("note_uuid")
        val ideaUuid = c.data.textOrNull("idea_uuid")
        val noteId = noteUuid?.let { idOf("notes", it) }
        val ideaId = ideaUuid?.let { idOf("ideas", it) }
        if (noteUuid != null && noteId == null) return ApplyOutcome.DEFERRED
        if (ideaUuid != null && ideaId == null) return ApplyOutcome.DEFERRED
        if (!shouldApply("attachments", c)) return ApplyOutcome.STALE
        val d = c.data
        val safePath = sanitizeAttachmentFileName(d.text("path"), d.text("sha256"), c.uuid)
        val existing = idOf("attachments", c.uuid)
        if (existing == null) {
            exec(
                "INSERT INTO attachments (note, idea, path, mime, size, duration, sort, sha256, uuid, deleted, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                11,
            ) {
                bindLong(0, noteId)
                bindLong(1, ideaId)
                bindString(2, safePath); bindString(3, d.text("mime")); bindLong(4, d.long("size", 0L))
                bindLong(5, d.long("duration", 0L)); bindLong(6, d.long("sort", 0L)); bindString(7, d.text("sha256"))
                bindString(8, c.uuid); bindLong(9, c.deleted); bindLong(10, c.updatedAt)
            }
        } else {
            exec(
                "UPDATE attachments SET note=?, idea=?, path=?, mime=?, size=?, duration=?, sort=?, sha256=?, deleted=?, updated_at=? WHERE _id=?",
                11,
            ) {
                bindLong(0, noteId)
                bindLong(1, ideaId)
                bindString(2, safePath); bindString(3, d.text("mime")); bindLong(4, d.long("size", 0L))
                bindLong(5, d.long("duration", 0L)); bindLong(6, d.long("sort", 0L)); bindString(7, d.text("sha256"))
                bindLong(8, c.deleted); bindLong(9, c.updatedAt); bindLong(10, existing)
            }
        }
        return ApplyOutcome.APPLIED
    }

    /** 服务端把不同设备同日打卡合并到 canonical uuid 时，本地对齐并删除重复行。 */
    private fun mergeHabitLogCanonical(clientUuid: String, canonicalUuid: String) {
        if (clientUuid == canonicalUuid) return
        val client = idOf("habit_logs", clientUuid) ?: return
        val canonical = idOf("habit_logs", canonicalUuid)
        if (canonical == null) {
            exec("UPDATE habit_logs SET uuid = ? WHERE _id = ?", 2) { bindString(0, canonicalUuid); bindLong(1, client) }
        } else if (client != canonical) {
            val clientCount = readAll("SELECT \"count\" FROM habit_logs WHERE _id = ?", 1, { bindLong(0, client) }) {
                it.getLong(0) ?: 0L
            }.firstOrNull() ?: 0L
            val canonicalCount = readAll("SELECT \"count\" FROM habit_logs WHERE _id = ?", 1, { bindLong(0, canonical) }) {
                it.getLong(0) ?: 0L
            }.firstOrNull() ?: 0L
            exec("UPDATE habit_logs SET count = ?, updated_at = ? WHERE _id = ?", 3) {
                bindLong(0, maxOf(clientCount, canonicalCount)); bindLong(1, clock()); bindLong(2, canonical)
            }
            exec("DELETE FROM habit_logs WHERE _id = ?", 1) { bindLong(0, client) }
        }
    }

    // ---------------------------------------------------------------------
    // 本地变更收集（uuid 外键化）
    // ---------------------------------------------------------------------

    /** 与实际推送共用修订与旧数据保护规则。不触发网络请求，不计算媒体文件数。 */
    fun pendingPushCount(): Int = pendingPush(emptySet()).changes.size

    private data class PendingPush(
        val changes: List<SyncChange>,
        val protectedProjects: Set<String>,
        val awaitingOriginal: Set<String>,
    )

    private fun pendingPush(appliedKeys: Set<String>): PendingPush {
        // 旧版误删/解绑保护按稳定 UUID 生效：受保护项目不推送墓碑；受保护任务带 project_keep。
        val protectedProjects = LegacyDataGuard.protectedProjectUuids(db)
        val protectedTasks = LegacyDataGuard.protectedTaskUuids(db)
        // 受损端可能先登录空账号。此时不能先把清理时间写到服务端，否则健康端首次拉取就会丢数据。
        val awaitingOriginal = protectedTasks.filterTo(HashSet()) { LegacyDataGuard.cleanupBase(db, it) != null }
        val changes = collectLocalChanges()
            .filterNot {
                when (it.table) {
                    "projects" -> it.uuid in protectedProjects
                    "tasks" -> it.uuid in awaitingOriginal
                    "subs", "reminders" -> it.data.text("task_uuid") in awaitingOriginal
                    "project_notes" -> it.data.text("project_uuid") in protectedProjects
                    else -> false
                }
            }
            .map { change ->
                if (change.table == "tasks" && change.uuid in protectedTasks) {
                    change.copy(
                        data = buildJsonObject {
                            change.data.forEach { (k, v) -> put(k, v) }
                            put("project_keep", true)
                        },
                    )
                } else {
                    change
                }
            }
            .filter { it.updatedAt > (state.pushed["${it.table}:${it.uuid}"] ?: Long.MIN_VALUE) && "${it.table}:${it.uuid}" !in appliedKeys }
        return PendingPush(changes, protectedProjects, awaitingOriginal)
    }

    private fun collectLocalChanges(): List<SyncChange> {
        val result = ArrayList<SyncChange>()
        result += readAll(
            "SELECT uuid, updated_at, deleted, name, color, icon, grp, sort, pin, default_kind FROM lists WHERE uuid IS NOT NULL AND uuid <> ''",
        ) { c ->
            val data = buildJsonObject {
                put("name", c.getString(3) ?: ""); put("color", c.getLong(4) ?: 0L); put("icon", c.getLong(5) ?: 0L)
                put("grp", c.getString(6) ?: ""); put("sort", c.getLong(7) ?: 0L); put("pin", c.getLong(8) ?: 0L)
                put("default_kind", c.getLong(9) ?: 0L)
            }
            SyncChange("lists", 0, c.getString(0) ?: "", c.getLong(1) ?: 0L, c.getLong(2) ?: 0L, data)
        }
        result += readAll(
            "SELECT uuid, updated_at, deleted, content, created FROM ideas WHERE uuid IS NOT NULL AND uuid <> ''",
        ) { c ->
            val data = buildJsonObject {
                put("content", c.getString(3) ?: ""); put("created", c.getLong(4) ?: 0L)
            }
            SyncChange("ideas", 0, c.getString(0) ?: "", c.getLong(1) ?: 0L, c.getLong(2) ?: 0L, data)
        }
        result += readAll(
            """
            SELECT uuid, updated_at, deleted, title, description, color, icon, target_date, status, pin, sort, created, default_view
            FROM projects WHERE uuid IS NOT NULL AND uuid <> ''
            """.trimIndent(),
        ) { c ->
            val data = buildJsonObject {
                put("title", c.getString(3) ?: ""); put("description", c.getString(4) ?: "")
                put("color", c.getLong(5) ?: 0L); put("icon", c.getLong(6) ?: 0L)
                put("target_date", c.getLong(7)); put("status", c.getLong(8) ?: 0L)
                put("pin", c.getLong(9) ?: 0L); put("sort", c.getLong(10) ?: 0L)
                put("created", c.getLong(11) ?: 0L)
                put("default_view", ProjectMath.ProjectView.normalize(c.getString(12)))
            }
            SyncChange("projects", 0, c.getString(0) ?: "", c.getLong(1) ?: 0L, c.getLong(2) ?: 0L, data)
        }
        result += readAll(
            """
            SELECT t.uuid, t.updated_at, t.deleted, t.title, t.done, t.created, t.due, t."end", t.note, t.priority,
                   t.completed, l.uuid AS list_uuid, t.remind, t.private, p.uuid AS project_uuid, t.sort,
                   t.exec_status, t.follow_up_date
            FROM tasks t LEFT JOIN lists l ON l._id = t.list_id LEFT JOIN projects p ON p._id = t.project_id
            WHERE t.uuid IS NOT NULL AND t.uuid <> ''
            """.trimIndent(),
        ) { c ->
            val done = c.getLong(4) ?: 0L
            val rawExecStatus = c.getLong(16) ?: if (done != 0L) ProjectMath.TaskExecStatus.DONE else ProjectMath.TaskExecStatus.TODO
            val data = buildJsonObject {
                put("title", c.getString(3) ?: ""); put("done", done); put("created", c.getLong(5) ?: 0L)
                put("due", c.getLong(6)); put("end", c.getLong(7)?.takeIf { it > 0L }); put("note", c.getString(8) ?: "")
                put("priority", c.getLong(9) ?: 0L); put("completed", c.getLong(10)); put("list_uuid", c.getString(11))
                put("remind", c.getLong(12)); put("private", c.getLong(13) ?: 0L)
                put("project_uuid", c.getString(14)); put("sort", c.getLong(15) ?: 0L)
                put("exec_status", ProjectMath.TaskExecStatus.normalize(rawExecStatus, done))
                put("follow_up_date", c.getLong(17))
            }
            SyncChange("tasks", 0, c.getString(0) ?: "", c.getLong(1) ?: 0L, c.getLong(2) ?: 0L, data)
        }
        result += readAll(
            """
            SELECT r.uuid, r.updated_at, r.deleted, t.uuid AS task_uuid, r.minutes, r.snooze
            FROM reminders r JOIN tasks t ON t._id = r.task
            WHERE r.uuid IS NOT NULL AND r.uuid <> ''
            """.trimIndent(),
        ) { c ->
            val data = buildJsonObject {
                put("task_uuid", c.getString(3) ?: ""); put("minutes", c.getLong(4) ?: 0L); put("snooze", c.getLong(5))
            }
            SyncChange("reminders", 0, c.getString(0) ?: "", c.getLong(1) ?: 0L, c.getLong(2) ?: 0L, data)
        }
        result += readAll(
            """
            SELECT s.uuid, s.updated_at, s.deleted, t.uuid AS task_uuid, p.uuid AS parent_uuid, s.title, s.done, s.priority, s.sort
            FROM subs s
            JOIN tasks t ON t._id = s.task
            LEFT JOIN subs p ON p._id = s.parent_id
            WHERE s.uuid IS NOT NULL AND s.uuid <> ''
            """.trimIndent(),
        ) { c ->
            val data = buildJsonObject {
                put("task_uuid", c.getString(3) ?: "")
                put("parent_uuid", c.getString(4))
                put("title", c.getString(5) ?: "")
                put("done", c.getLong(6) ?: 0L)
                put("priority", c.getLong(7) ?: 0L)
                put("sort", c.getLong(8) ?: 0L)
            }
            SyncChange("subs", 0, c.getString(0) ?: "", c.getLong(1) ?: 0L, c.getLong(2) ?: 0L, data)
        }
        result += readAll(
            """
            SELECT uuid, updated_at, deleted, title, description, icon, color, period_tag, freq_type, freq_value,
                   target_count, unit, remind_time, start_date, archived, sort, created
            FROM habits WHERE uuid IS NOT NULL AND uuid <> ''
            """.trimIndent(),
        ) { c ->
            val data = buildJsonObject {
                put("title", c.getString(3) ?: ""); put("description", c.getString(4) ?: ""); put("icon", c.getLong(5) ?: 0L)
                put("color", c.getLong(6) ?: 0L); put("period_tag", c.getLong(7) ?: 0L); put("freq_type", c.getLong(8) ?: 1L)
                put("freq_value", c.getLong(9) ?: 1L); put("target_count", c.getLong(10) ?: 1L); put("unit", c.getString(11) ?: "次")
                put("remind_time", c.getLong(12)); put("start_date", c.getLong(13) ?: 0L); put("archived", c.getLong(14) ?: 0L)
                put("sort", c.getLong(15) ?: 0L); put("created", c.getLong(16) ?: 0L)
            }
            SyncChange("habits", 0, c.getString(0) ?: "", c.getLong(1) ?: 0L, c.getLong(2) ?: 0L, data)
        }
        result += readAll(
            """
            SELECT uuid, updated_at, deleted, habit_uuid, log_date, count, memo, created
            FROM habit_logs WHERE uuid IS NOT NULL AND uuid <> ''
            """.trimIndent(),
        ) { c ->
            val data = buildJsonObject {
                put("habit_uuid", c.getString(3) ?: ""); put("log_date", c.getLong(4) ?: 0L)
                put("count", c.getLong(5) ?: 0L); put("memo", c.getString(6) ?: ""); put("created", c.getLong(7) ?: 0L)
            }
            SyncChange("habit_logs", 0, c.getString(0) ?: "", c.getLong(1) ?: 0L, c.getLong(2) ?: 0L, data)
        }
        result += readAll(
            """
            SELECT n.uuid, n.updated_at, n.deleted, l.uuid AS list_uuid, n.title, n.body, n.url, n.created, n.updated,
                   n.body_format, n.pin
            FROM notes n LEFT JOIN lists l ON l._id = n.list_id
            WHERE n.uuid IS NOT NULL AND n.uuid <> ''
            """.trimIndent(),
        ) { c ->
            val data = buildJsonObject {
                put("list_uuid", c.getString(3)); put("title", c.getString(4) ?: ""); put("body", c.getString(5) ?: "")
                put("url", c.getString(6)); put("created", c.getLong(7) ?: 0L); put("updated", c.getLong(8) ?: 0L)
                put("body_format", c.getString(9) ?: "plain"); put("pin", c.getLong(10) ?: 0L)
            }
            SyncChange("notes", 0, c.getString(0) ?: "", c.getLong(1) ?: 0L, c.getLong(2) ?: 0L, data)
        }
        result += readAll(
            """
            SELECT a.uuid, a.updated_at, a.deleted, n.uuid AS note_uuid, i.uuid AS idea_uuid,
                   a.path, a.mime, a.size, a.duration, a.sort, a.sha256
            FROM attachments a LEFT JOIN notes n ON n._id = a.note LEFT JOIN ideas i ON i._id = a.idea
            WHERE a.uuid IS NOT NULL AND a.uuid <> ''
            """.trimIndent(),
        ) { c ->
            val data = buildJsonObject {
                put("note_uuid", c.getString(3)); put("idea_uuid", c.getString(4)); put("path", c.getString(5) ?: "")
                put("mime", c.getString(6) ?: ""); put("size", c.getLong(7) ?: 0L); put("duration", c.getLong(8) ?: 0L)
                put("sort", c.getLong(9) ?: 0L); put("sha256", c.getString(10) ?: "")
            }
            SyncChange("attachments", 0, c.getString(0) ?: "", c.getLong(1) ?: 0L, c.getLong(2) ?: 0L, data)
        }
        result += readAll(
            """
            SELECT pn.uuid, pn.updated_at, pn.deleted, p.uuid AS project_uuid, n.uuid AS note_uuid, pn.created
            FROM project_notes pn
            JOIN projects p ON p._id = pn.project_id
            JOIN notes n ON n._id = pn.note_id
            WHERE pn.uuid IS NOT NULL AND pn.uuid <> ''
            """.trimIndent(),
        ) { c ->
            val data = buildJsonObject {
                put("project_uuid", c.getString(3) ?: "")
                put("note_uuid", c.getString(4) ?: "")
                put("created", c.getLong(5) ?: 0L)
            }
            SyncChange("project_notes", 0, c.getString(0) ?: "", c.getLong(1) ?: 0L, c.getLong(2) ?: 0L, data)
        }
        result += readAll(
            """
            SELECT uuid, updated_at, deleted, title, description, color, icon, payload_json, created
            FROM project_templates WHERE uuid IS NOT NULL AND uuid <> ''
            """.trimIndent(),
        ) { c ->
            val data = buildJsonObject {
                put("title", c.getString(3) ?: ""); put("description", c.getString(4) ?: "")
                put("color", c.getLong(5) ?: 0L); put("icon", c.getLong(6) ?: 0L)
                put("payload_json", c.getString(7) ?: "{}"); put("created", c.getLong(8) ?: 0L)
            }
            SyncChange("project_templates", 0, c.getString(0) ?: "", c.getLong(1) ?: 0L, c.getLong(2) ?: 0L, data)
        }
        return result
    }

    // ---------------------------------------------------------------------
    // 媒体同步
    // ---------------------------------------------------------------------

    private fun refreshAttachmentHashes(now: Long) {
        val attachments = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
        for (att in attachments) {
            if (att.sha256.isNotBlank()) continue
            val file = safeResolveInMediaDir(mediaDir, att.path) ?: continue
            if (!file.isFile) continue
            val hash = runCatching { NoteUtils.sha256(file) }.getOrNull() ?: continue
            db.yiqi.attachmentsQueries.setAttachmentSha256(hash, now, att._id)
        }
    }

    private data class MediaSyncOutcome(
        val uploaded: Int,
        val downloaded: Int,
        val failedUploads: Int,
        val failedDownloads: Int,
    )

    private fun syncMediaInternal(current: SyncSession): MediaSyncOutcome {
        val attachments = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
        val localByHash = HashMap<String, File>()
        for (att in attachments) {
            if (att.sha256.isBlank()) continue
            val file = safeResolveInMediaDir(mediaDir, att.path) ?: continue
            if (file.isFile && localByHash[att.sha256] == null) localByHash[att.sha256] = file
        }
        if (attachments.isEmpty()) return MediaSyncOutcome(0, 0, 0, 0)

        // 上行：只上传服务端尚未持有的内容
        var uploaded = 0
        var failedUploads = 0
        val uploadHashes = attachments
            .filter { it.deleted == 0L && it.sha256.isNotBlank() }
            .map { it.sha256 }
            .filter { localByHash.containsKey(it) }
            .distinct()
        if (uploadHashes.isNotEmpty()) {
            val existsResp = ensureOk(
                request(
                    current.serverUrl,
                    current,
                    "POST",
                    "/api/v1/media/exists",
                    buildJsonObject { put("sha256s", buildJsonArray { uploadHashes.forEach { add(JsonPrimitive(it)) } }) },
                ),
            )
            val missing = existsResp.array("missing").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            for (hash in missing) {
                val file = localByHash[hash] ?: continue
                val bytes = runCatching { file.readBytes() }.getOrNull()
                if (bytes == null) {
                    failedUploads++
                    continue
                }
                val ok = runCatching {
                    ensureOk(
                        request(
                            current.serverUrl,
                            current,
                            "PUT",
                            "/api/v1/media/$hash",
                            raw = bytes,
                            contentType = "application/octet-stream",
                        ),
                        requireNonEmptyJson = false,
                    )
                }.isSuccess
                if (ok) uploaded++ else failedUploads++
            }
        }

        // 下行：本地缺失的每个附件逐一按安全路径落盘（同 SHA-256 仅下载一次并缓存复用）
        var downloaded = 0
        var failedDownloads = 0
        val cachedBytesBySha = HashMap<String, ByteArray>()
        val failedDownloadShas = HashSet<String>()
        val activeWithSha = attachments.filter { it.deleted == 0L && it.sha256.isNotBlank() }
        for (att in activeWithSha) {
            val safeName = sanitizeAttachmentFileName(att.path, att.sha256, att.uuid ?: "")
            val existingTarget = safeResolveInMediaDir(mediaDir, safeName)
            if (existingTarget != null && existingTarget.isFile &&
                runCatching { sha256Hex(existingTarget.readBytes()) }.getOrNull() == att.sha256
            ) {
                if (att.path != safeName) {
                    exec("UPDATE attachments SET path = ?, updated_at = ? WHERE _id = ?", 3) {
                        bindString(0, safeName); bindLong(1, clock()); bindLong(2, att._id)
                    }
                }
                localByHash.putIfAbsent(att.sha256, existingTarget)
                continue
            }

            if (att.sha256 in failedDownloadShas) {
                failedDownloads++
                continue
            }

            var bytes = cachedBytesBySha[att.sha256]
            if (bytes == null) {
                val localSource = localByHash[att.sha256]
                if (localSource != null && localSource.isFile) {
                    val localBytes = runCatching { localSource.readBytes() }.getOrNull()
                    if (localBytes != null && sha256Hex(localBytes) == att.sha256) {
                        bytes = localBytes
                        cachedBytesBySha[att.sha256] = localBytes
                    }
                }
            }
            if (bytes == null) {
                val fetched = runCatching {
                    val resp = request(current.serverUrl, current, "GET", "/api/v1/media/${att.sha256}")
                    if (resp.status !in 200..299) throw SyncException(resp.status, "media_error", "媒体下载失败")
                    resp.rawBody ?: ByteArray(0)
                }.getOrNull()
                if (fetched == null || sha256Hex(fetched) != att.sha256) {
                    failedDownloadShas += att.sha256
                    failedDownloads++
                    continue
                }
                bytes = fetched
                cachedBytesBySha[att.sha256] = fetched
            }

            val target = uniqueMediaTarget(mediaDir, safeName, att.sha256)
            val written = runCatching {
                target.parentFile?.mkdirs()
                if (!target.isFile || runCatching { sha256Hex(target.readBytes()) }.getOrNull() != att.sha256) {
                    target.writeBytes(bytes)
                }
                val rel = mediaDir.canonicalFile.toPath().relativize(target.canonicalFile.toPath())
                    .toString().replace('\\', '/')
                if (rel != att.path) {
                    exec("UPDATE attachments SET path = ?, updated_at = ? WHERE _id = ?", 3) {
                        bindString(0, rel); bindLong(1, clock()); bindLong(2, att._id)
                    }
                }
            }.isSuccess
            if (written) {
                localByHash.putIfAbsent(att.sha256, target)
                downloaded++
            } else {
                failedDownloads++
            }
        }
        return MediaSyncOutcome(uploaded, downloaded, failedUploads, failedDownloads)
    }

    private fun createPreSyncBackup(dir: File, now: Long): String {
        dir.mkdirs()
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
            .format(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()))
        val file = File.createTempFile("pre-sync-$stamp-", ".zip", dir)
        try {
            file.outputStream().use { out ->
                Backup.exportTo(out, db) { name ->
                    safeResolveInMediaDir(mediaDir, name)?.takeIf { it.isFile }?.readBytes()
                }
            }
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
        return file.absolutePath
    }

    private fun hasLocalData(): Boolean {
        for (table in SYNC_TABLES) {
            val count = readAll("SELECT COUNT(*) FROM $table") { it.getLong(0) ?: 0L }.firstOrNull() ?: 0L
            if (count > 0L) return true
        }
        return false
    }

    private fun sanitizeAttachmentFileName(rawPath: String, sha256: String, uuid: String): String {
        val cleaned = runCatching { Backup.safeName(rawPath) }.getOrNull()
        if (cleaned != null) return cleaned
        val suffix = sha256.take(12).ifBlank { uuid.take(12).ifBlank { "file" } }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        return "media-$suffix.bin"
    }

    private fun safeResolveInMediaDir(mediaDir: File, relPath: String): File? {
        val cleaned = runCatching { Backup.safeName(relPath) }.getOrNull() ?: return null
        val rootPath = mediaDir.canonicalFile.toPath()
        val resolved = File(mediaDir.canonicalFile, cleaned).canonicalFile.toPath()
        if (!resolved.startsWith(rootPath) || resolved == rootPath) return null
        return resolved.toFile()
    }

    private fun uniqueMediaTarget(mediaDir: File, relPath: String, sha256: String): File {
        val safeName = sanitizeAttachmentFileName(relPath, sha256, "")
        val rootPath = mediaDir.canonicalFile.toPath()
        val candidate = safeResolveInMediaDir(mediaDir, safeName)
            ?: throw SecurityException("Unsafe media target path: $relPath")
        if (!candidate.isFile) return candidate
        if (runCatching { sha256Hex(candidate.readBytes()) }.getOrNull() == sha256) return candidate
        val dot = safeName.lastIndexOf('.')
        val base = if (dot > 0) safeName.substring(0, dot) else safeName
        val ext = if (dot > 0) safeName.substring(dot) else ""
        var n = 1
        while (true) {
            val name = "$base-sync$n$ext"
            val f = File(mediaDir.canonicalFile, name).canonicalFile
            if (!f.toPath().startsWith(rootPath) || f.toPath() == rootPath) {
                throw SecurityException("Unsafe media target path: $name")
            }
            if (!f.isFile) return f
            n++
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    // ---------------------------------------------------------------------
    // HTTP / 序列化基础设施
    // ---------------------------------------------------------------------

    private class HttpResponse(
        val status: Int,
        val body: String,
        val rawBody: ByteArray? = null,
    )

    /** 本轮 Pull 的旧版误删/解绑保护快照（按稳定 UUID）。 */
    private var guardProjects: Set<String> = emptySet()
    private var guardTasks: Set<String> = emptySet()

    /**
     * 每轮同步前检查服务端能力：旧服务端缺少 `/api/v1/meta`（404）或协议 < 2 时拒绝同步；
     * 服务端 `min_protocol` 高于本客户端协议时要求升级客户端。绝不缓存按 URL 的检测结果。
     */
    private fun ensureServerProtocol(baseUrl: String) {
        val resp = request(baseUrl, null, "GET", "/api/v1/meta", authorized = false)
        if (resp.status == 404 || resp.status == 405) {
            throw SyncException(
                426,
                "server_upgrade_required",
                "服务端版本过低或未启用项目保护协议。已拒绝同步以保护项目数据；请先升级自建服务端（yiqi-sync 1.3+）。",
            )
        }
        if (resp.status !in 200..299) {
            throw SyncException(resp.status, "meta_error", "无法确认服务端同步协议（HTTP ${resp.status}）")
        }
        val meta = runCatching { Json.parseToJsonElement(resp.body).jsonObject }.getOrNull()
            ?: throw SyncException(200, "invalid_response", "服务端返回了无效的协议信息")
        val protocol = meta.long("protocol", 0L)
        val minProtocol = meta.long("min_protocol", protocol)
        if (protocol < SYNC_PROTOCOL_VERSION) {
            throw SyncException(
                426,
                "server_upgrade_required",
                "服务端协议版本 $protocol 低于客户端要求的 $SYNC_PROTOCOL_VERSION。已拒绝同步以保护项目数据；请先升级服务端。",
            )
        }
        if (minProtocol > SYNC_PROTOCOL_VERSION) {
            throw SyncException(
                426,
                "client_upgrade_required",
                "服务端要求协议版本 $minProtocol，高于当前客户端支持的 $SYNC_PROTOCOL_VERSION。请升级客户端后再同步。",
            )
        }
    }

    private fun request(
        baseUrl: String,
        current: SyncSession?,
        method: String,
        path: String,
        jsonBody: JsonObject? = null,
        raw: ByteArray? = null,
        contentType: String = "application/json",
        authorized: Boolean = true,
    ): HttpResponse {
        var attempt = 0
        while (true) {
            val url = URL(baseUrl.trimEnd('/') + path)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 15_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("X-Yiqi-Protocol", SYNC_PROTOCOL_VERSION.toString())
                if (authorized) {
                    val token = (session ?: current)?.accessToken
                    if (token != null) setRequestProperty("Authorization", "Bearer $token")
                }
                if (jsonBody != null || raw != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", contentType)
                }
            }
            val payload = raw ?: jsonBody?.toString()?.toByteArray(StandardCharsets.UTF_8)
            try {
                if (payload != null) {
                    conn.setFixedLengthStreamingMode(payload.size)
                    conn.outputStream.use { it.write(payload) }
                }
                val status = conn.responseCode
                val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
                val resp = HttpResponse(status, String(bytes, StandardCharsets.UTF_8), bytes)
                if (status == 401 && authorized && attempt == 0) {
                    attempt++
                    val refreshed = runCatching { refreshSession() }
                    if (refreshed.isSuccess) continue
                    val refreshError = refreshed.exceptionOrNull()
                    if (refreshError is SyncException && refreshError.code == "device_revoked") {
                        throw refreshError
                    }
                }
                return resp
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun ensureOk(resp: HttpResponse, requireNonEmptyJson: Boolean = true): JsonObject {
        val body = resp.body
        if (resp.status in 200..299) {
            if (body.isBlank()) {
                if (requireNonEmptyJson) {
                    throw SyncException(resp.status, "invalid_response", "服务器返回空响应，请确认地址指向 yiqi-sync 服务")
                }
                return JsonObject(emptyMap())
            }
            return runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
                ?: throw SyncException(resp.status, "invalid_response", "服务器返回了无法识别的数据，请确认地址指向 yiqi-sync 服务")
        }
        var code = "http_${resp.status}"
        var message = body.take(300)
        runCatching {
            val obj = Json.parseToJsonElement(body).jsonObject
            code = obj.string("error", code)
            message = obj.string("message", message)
        }
        throw SyncException(resp.status, code, message.ifBlank { "HTTP ${resp.status}" })
    }

    private fun normalizeBaseUrl(raw: String): String {
        val error = SyncServerUrl.validationError(raw)
        if (error != null) throw SyncException(0, "invalid_server", error)
        return SyncServerUrl.normalize(raw)
    }

    private fun loadSessionFile(): SyncSession? = runCatching {
        if (!sessionFile.isFile) return null
        SyncSession.fromJson(Json.parseToJsonElement(sessionFile.readText(StandardCharsets.UTF_8)).jsonObject)
    }.getOrNull()

    private fun saveSessionFile(value: SyncSession) {
        stateDir.mkdirs()
        sessionFile.writeText(json.encodeToString(JsonObject.serializer(), value.toJson()), StandardCharsets.UTF_8)
    }

    private fun loadStateFile(): SyncState = runCatching {
        if (!stateFile.isFile) return SyncState()
        SyncState.fromJson(Json.parseToJsonElement(stateFile.readText(StandardCharsets.UTF_8)).jsonObject)
    }.getOrDefault(SyncState())

    private fun saveStateFile(value: SyncState) {
        stateDir.mkdirs()
        stateFile.writeText(json.encodeToString(JsonObject.serializer(), value.toJson()), StandardCharsets.UTF_8)
    }

    // ---------------------------------------------------------------------
    // SQLDelight 轻量封装
    // ---------------------------------------------------------------------

    private fun idOf(table: String, uuid: String): Long? = readAll(
        "SELECT _id FROM $table WHERE uuid = ? LIMIT 1",
        1,
        { bindString(0, uuid) },
    ) { it.getLong(0) }.firstOrNull()

    private fun activeListId(uuid: String): Long? = readAll(
        "SELECT _id FROM lists WHERE uuid = ? AND deleted = 0 LIMIT 1",
        1,
        { bindString(0, uuid) },
    ) { it.getLong(0) }.firstOrNull()

    private fun ensureUnfiledListId(now: Long): Long {
        val existing = readAll(
            "SELECT _id, deleted, updated_at FROM lists WHERE uuid = ? LIMIT 1",
            1,
            { bindString(0, SchemaMigrations.UNFILED_LIST_UUID) },
        ) { Triple(it.getLong(0) ?: 0L, it.getLong(1) ?: 0L, it.getLong(2) ?: 0L) }.firstOrNull()
        if (existing != null) {
            val (id, deleted, updatedAt) = existing
            if (deleted != 0L) {
                val resurrectedAt = maxOf(now, updatedAt + 1L)
                exec("UPDATE lists SET deleted = 0, updated_at = ? WHERE _id = ?", 2) {
                    bindLong(0, resurrectedAt)
                    bindLong(1, id)
                }
            }
            return id
        }
        db.yiqi.listsQueries.insertList(
            name = "未分类",
            color = 0xFF8E8E93L,
            icon = 0L,
            default_kind = 2L,
            uuid = SchemaMigrations.UNFILED_LIST_UUID,
            updated_at = now,
        )
        return idOf("lists", SchemaMigrations.UNFILED_LIST_UUID)!!
    }

    private fun <T> readAll(
        sql: String,
        parameters: Int = 0,
        binders: (SqlPreparedStatement.() -> Unit)? = null,
        map: (SqlCursor) -> T,
    ): List<T> = db.driver.executeQuery(
        identifier = null,
        sql = sql,
        mapper = { cursor ->
            val out = ArrayList<T>()
            while (cursor.next().value) out += map(cursor)
            QueryResult.Value(out)
        },
        parameters = parameters,
        binders = binders,
    ).value

    private fun exec(sql: String, parameters: Int = 0, binders: SqlPreparedStatement.() -> Unit) {
        db.driver.execute(null, sql, parameters, binders)
    }

    private data class HabitLogMeta(
        val id: Long,
        val uuid: String,
        val updatedAt: Long,
        val count: Long,
        val deleted: Long,
        val memo: String = "",
        val created: Long = 0L,
    )

    companion object {
        private const val PUSH_BATCH = 200

        /** 同步推送协议版本：2 起表示客户端已具备项目保护能力（不再在启动时清理项目）。 */
        const val SYNC_PROTOCOL_VERSION = 2L

        /** 会话类错误（未登录/设备被注销）不进入失败退避，避免无效重试与误报。 */
        private val NON_RETRYABLE_ERRORS = setOf("not_logged_in", "device_revoked")

        private val SYNC_TABLES = listOf(
            "projects", "lists", "ideas", "tasks", "reminders", "subs",
            "habits", "habit_logs", "notes", "attachments",
            "project_notes", "project_templates",
        )

        /** 落库顺序：父表先于子表，避免外键 uuid 解析失败。 */
        private val TABLE_PRIORITY = mapOf(
            "projects" to 0,
            "lists" to 0,
            "project_templates" to 0,
            "ideas" to 1,
            "tasks" to 2,
            "habits" to 3,
            "notes" to 4,
            "project_notes" to 5,
            "reminders" to 5,
            "subs" to 6,
            "habit_logs" to 7,
            "attachments" to 8,
        )
    }
}

/** 已登录会话（持久化到 `sync-session.json`）。 */
data class SyncSession(
    val serverUrl: String = "",
    val accountId: String = "",
    val email: String = "",
    val deviceId: String = "",
    val deviceName: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAt: Long = 0L,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("serverUrl", serverUrl)
        put("accountId", accountId)
        put("email", email)
        put("deviceId", deviceId)
        put("deviceName", deviceName)
        put("accessToken", accessToken)
        put("refreshToken", refreshToken)
        put("expiresAt", expiresAt)
    }

    companion object {
        fun fromJson(o: JsonObject): SyncSession = SyncSession(
            serverUrl = o.string("serverUrl"),
            accountId = o.string("accountId"),
            email = o.string("email"),
            deviceId = o.string("deviceId"),
            deviceName = o.string("deviceName"),
            accessToken = o.string("accessToken"),
            refreshToken = o.string("refreshToken"),
            expiresAt = o.long("expiresAt"),
        )
    }
}

/** 增量游标与同步状态（持久化到 `sync-state.json`）。 */
data class SyncState(
    val lastPulledSeq: Long = 0L,
    val lastPushedAt: Long = 0L,
    val lastSyncAt: Long = 0L,
    /** 最近一次真正拉到远端新内容（行变更或媒体下载）的时间；空同步不推进。 */
    val lastContentAt: Long = 0L,
    val lastSyncResult: String = "",
    /** 最近一次同步发生「本地未推送修改被远端较新版本覆盖」的时间与条数（0 表示最近一次同步无覆盖）。 */
    val lastConflictAt: Long = 0L,
    val lastConflictCount: Int = 0,
    /** 最近一次同步失败的友好原因与时间；成功同步后清空。 */
    val lastError: String = "",
    val lastErrorAt: Long = 0L,
    /** 当前连续失败次数，用于自动同步指数退避。 */
    val consecutiveFailures: Int = 0,
    /** 每行已同步的服务端修订号：`table:uuid -> updated_at`，用于精确增量推送。 */
    val pushed: Map<String, Long> = emptyMap(),
    val deferred: List<SyncChange> = emptyList(),
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("lastPulledSeq", lastPulledSeq)
        put("lastPushedAt", lastPushedAt)
        put("lastSyncAt", lastSyncAt)
        put("lastContentAt", lastContentAt)
        put("lastSyncResult", lastSyncResult)
        put("lastConflictAt", lastConflictAt)
        put("lastConflictCount", lastConflictCount)
        put("lastError", lastError)
        put("lastErrorAt", lastErrorAt)
        put("consecutiveFailures", consecutiveFailures)
        put("pushed", buildJsonObject { pushed.forEach { (k, v) -> put(k, v) } })
        put("deferred", buildJsonArray { deferred.forEach { add(it.toJson()) } })
    }

    companion object {
        fun fromJson(o: JsonObject): SyncState = SyncState(
            lastPulledSeq = o.long("lastPulledSeq"),
            lastPushedAt = o.long("lastPushedAt"),
            lastSyncAt = o.long("lastSyncAt"),
            lastContentAt = o.long("lastContentAt"),
            lastSyncResult = o.string("lastSyncResult"),
            lastConflictAt = o.long("lastConflictAt"),
            lastConflictCount = o.long("lastConflictCount").toInt(),
            lastError = o.string("lastError"),
            lastErrorAt = o.long("lastErrorAt"),
            consecutiveFailures = o.long("consecutiveFailures").toInt(),
            pushed = (o["pushed"] as? JsonObject)?.mapNotNull { (k, v) ->
                (v as? JsonPrimitive)?.contentOrNull?.toLongOrNull()?.let { k to it }
            }?.toMap().orEmpty(),
            deferred = o.array("deferred").mapNotNull { (it as? JsonObject)?.let(SyncChange::fromJson) },
        )
    }
}

/** 单行同步变更（传输外键均为 uuid，不含本地自增 _id）。 */
data class SyncChange(
    val table: String,
    val serverSeq: Long = 0L,
    val uuid: String,
    val updatedAt: Long,
    val deleted: Long = 0L,
    val data: JsonObject = JsonObject(emptyMap()),
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("table", table)
        put("uuid", uuid)
        put("updated_at", updatedAt)
        put("deleted", deleted)
        put("data", data)
    }

    companion object {
        fun fromJson(o: JsonObject): SyncChange = SyncChange(
            table = o.string("table"),
            serverSeq = o.long("server_seq"),
            uuid = o.string("uuid"),
            updatedAt = o.long("updated_at"),
            deleted = o.long("deleted"),
            data = o["data"] as? JsonObject ?: JsonObject(emptyMap()),
        )
    }
}

/** 同步结果（用于设置页展示）。 */
data class SyncResult(
    val pulled: Int,
    val pushed: Int,
    val rejected: Int,
    val uploadedMedia: Int,
    val downloadedMedia: Int,
    val preSyncBackup: String?,
    val lastSeq: Long,
    val syncedAt: Long,
    val deferred: Int,
    val lastSyncResult: String = "",
    val failedMediaUploads: Int = 0,
    val failedMediaDownloads: Int = 0,
    /** 本轮被远端较新版本覆盖的本地未推送修改条数。 */
    val overwrittenLocal: Int = 0,
)

data class SyncDevice(
    val deviceId: String,
    val deviceName: String,
    val lastSyncAt: Long,
    val current: Boolean,
)

class SyncException(
    val status: Int,
    val code: String,
    message: String,
) : Exception(message)

// -------------------------------------------------------------------------
// JSON 小工具
// -------------------------------------------------------------------------

internal fun JsonObject.string(name: String, default: String = ""): String =
    (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull ?: default

internal fun JsonObject.text(name: String, default: String = ""): String = string(name, default)

internal fun JsonObject.textOrNull(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }

internal fun JsonObject.long(name: String, default: Long = 0L): Long =
    (this[name] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: default

internal fun JsonObject.longOrNull(name: String): Long? =
    (this[name] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

internal fun JsonObject.bool(name: String, default: Boolean = false): Boolean =
    (this[name] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: default

internal fun JsonObject.array(name: String): JsonArray = (this[name] as? JsonArray) ?: JsonArray(emptyList())
