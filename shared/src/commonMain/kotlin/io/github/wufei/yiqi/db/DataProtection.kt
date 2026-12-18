package io.github.wufei.yiqi.db

import app.cash.sqldelight.db.QueryResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 旧版 Windows 启动清理的取证与保护（v9 起按稳定 UUID 记录）。
 *
 * 旧版 1.2 / 早期开发版会在启动时把所有项目软删并解绑任务，随后一次性迁移会把
 * 无日期任务迁入想法并删除。即使已没有任务，旧包中的整批项目墓碑仍可能来自清理。
 * 升级、导入时把涉及的项目/任务 UUID 和可识别的自动清理快照记入 app_meta：
 * - 受保护项目不向服务端推送软删墓碑；
 * - 同批自动清理的任务和从属步骤、提醒等待远端原件，其他受保护任务携带 project_keep；
 * - 收到原件后逐字段合并并解除保护。用户明确移动、解绑或恢复也可解除保护。
 */
object LegacyDataGuard {

    const val META_BLOCKED_PROJECTS = "legacy_blocked_project_uuids"
    const val META_BLOCKED_TASKS = "legacy_blocked_task_uuids"
    private const val REPLAY = "legacy_replay_pending"

    internal fun requestReplay(db: Db) = db.yiqi.app_metaQueries.upsertMeta(REPLAY, "1")
    internal fun needsReplay(db: Db) = db.yiqi.app_metaQueries.selectMeta(REPLAY).executeAsOneOrNull() != null
    internal fun finishReplay(db: Db) = db.yiqi.app_metaQueries.deleteMeta(REPLAY)

    data class Damage(
        val projectUuids: Set<String>,
        val taskUuids: Set<String>,
    ) {
        val isEmpty: Boolean get() = projectUuids.isEmpty() && taskUuids.isEmpty()
    }

    /**
     * 只读识别旧版清理遗留（仅在旧库升级或旧备份导入时调用）：
     * - 存在 `deleted == updated_at` 的软删项目（旧版同一毫秒清理签名）；
     * - 且所有项目都已被删除（旧版 cleanup 总是删光全部项目），或存在同毫秒无日期未归属任务。
     */
    fun detect(db: Db): Damage {
        val projects = db.yiqi.projectsQueries.selectAllProjects().executeAsList()
        if (projects.isEmpty()) return Damage(emptySet(), emptySet())
        val candidates = projects.filter {
            it.deleted > 0L && it.deleted == it.updated_at && !it.uuid.isNullOrBlank()
        }
        if (candidates.isEmpty()) return Damage(emptySet(), emptySet())
        val aliveProjects = projects.count { it.deleted == 0L }
        val unassignedAlive = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            .filter { it.deleted == 0L && it.project_id == null && !it.uuid.isNullOrBlank() }
        val cleanupTimes = candidates.mapTo(HashSet()) { it.deleted }
        val sameMsUndated = unassignedAlive.any { it.due == null && it.updated_at in cleanupTimes }
        if (aliveProjects > 0 && !sameMsUndated) return Damage(emptySet(), emptySet())
        return Damage(
            projectUuids = candidates.mapNotNullTo(LinkedHashSet()) { it.uuid },
            taskUuids = unassignedAlive.mapNotNullTo(LinkedHashSet()) { it.uuid },
        )
    }

    /** 识别并写入保护表（只增不减、规范化为纯 UUID）；返回本次识别结果。 */
    fun detectAndProtect(db: Db, nowMillis: Long): Damage {
        val damage = detect(db)
        if (!damage.isEmpty) {
            appendMetaCsv(db, META_BLOCKED_PROJECTS, damage.projectUuids.toList())
            appendMetaCsv(db, META_BLOCKED_TASKS, damage.taskUuids.toList())
            requestReplay(db)
            rememberCleanupBases(db)
        }
        return damage
    }

    /**
     * 兼容历史开发版 v8 的多余 `tasks.pending` 列（当前 schema 不含该列）：
     * pending = 1 的任务是旧版待规划保护记录，升级时必须保留并加入保护表，避免被后续迁移吞掉。
     */
    fun protectLegacyPendingTasks(db: Db) {
        val uuids = db.driver.executeQuery(
            identifier = null,
            sql = "SELECT uuid FROM tasks WHERE pending = 1 AND uuid IS NOT NULL AND uuid <> ''",
            mapper = { cursor ->
                val out = ArrayList<String>()
                while (cursor.next().value) cursor.getString(0)?.let(out::add)
                QueryResult.Value(out)
            },
            parameters = 0,
            binders = null,
        ).value
        if (uuids.isNotEmpty()) {
            appendMetaCsv(db, META_BLOCKED_TASKS, uuids)
            rememberCleanupBases(db, uuids.toSet())
        }
    }

    // 项目先恢复时也不能丢掉识别自动清理所需的任务快照。
    private const val BASE_PREFIX = "legacy_task_base/"

    internal fun taskFields(task: Tasks, listUuid: String?): JsonObject = buildJsonObject {
        put("title", task.title); put("note", task.note); put("priority", task.priority)
        put("done", task.done); put("completed", task.completed); put("exec_status", task.exec_status)
        put("follow_up_date", task.follow_up_date); put("due", task.due); put("end", task.end)
        put("remind", task.remind); put("private", task.private_); put("list_uuid", listUuid)
        put("sort", task.sort); put("deleted", task.deleted)
    }

    internal fun cleanupBase(db: Db, uuid: String): JsonObject? =
        db.yiqi.app_metaQueries.selectMeta(BASE_PREFIX + uuid).executeAsOneOrNull()
            ?.let { Json.parseToJsonElement(it) as JsonObject }

    internal fun putCleanupBase(db: Db, uuid: String, fields: JsonObject) {
        db.yiqi.app_metaQueries.upsertMeta(BASE_PREFIX + uuid, fields.toString())
    }

    /** 兼容仅保存保护 UUID 的 v9 库/19 包。只补缺失快照，不能用重开时的值覆盖原始基线。 */
    internal fun rememberCleanupBases(db: Db, pending: Set<String> = emptySet()) {
        val tasks = protectedTaskUuids(db)
        if (tasks.isEmpty()) return
        val projects = protectedProjectUuids(db)
        val times = db.yiqi.projectsQueries.selectAllProjects().executeAsList()
            .filter { it.uuid in projects && it.deleted > 0L && it.deleted == it.updated_at }
            .mapTo(HashSet()) { it.deleted }
        if (times.isEmpty() && pending.isEmpty()) return
        val lists = db.yiqi.listsQueries.selectAllLists().executeAsList().associate { it._id to it.uuid }
        for (task in db.yiqi.tasksQueries.selectAllTasks().executeAsList()) {
            val id = task.uuid ?: continue
            if (id !in tasks || task.project_id != null || task.deleted != 0L) continue
            if (task.updated_at !in times && id !in pending) continue
            if (cleanupBase(db, id) == null) {
                putCleanupBase(db, id, taskFields(task, lists[task.list_id]))
                requestReplay(db)
            }
        }
    }

    /** 被保护的项目 UUID（旧版误删，禁止把墓碑推给服务端）。 */
    fun protectedProjectUuids(db: Db): Set<String> = readUuids(db, META_BLOCKED_PROJECTS)

    /** 被保护的任务 UUID（旧版解绑，禁止把空归属推给服务端）。 */
    fun protectedTaskUuids(db: Db): Set<String> = readUuids(db, META_BLOCKED_TASKS)

    fun protectedKeys(db: Db): Set<String> =
        protectedProjectUuids(db).mapTo(HashSet()) { "projects:$it" } +
            protectedTaskUuids(db).mapTo(HashSet()) { "tasks:$it" }

    /** 兼容旧版调用方：按解析后的 UUID 返回保护表（不再使用时间戳）。 */
    fun blockedLegacyKeys(db: Db): Map<String, Long> {
        val result = HashMap<String, Long>()
        protectedProjectUuids(db).forEach { result["projects:$it"] = 0L }
        protectedTaskUuids(db).forEach { result["tasks:$it"] = 0L }
        return result
    }

    fun protectProject(db: Db, uuid: String) {
        if (uuid.isBlank()) return
        appendMetaCsv(db, META_BLOCKED_PROJECTS, listOf(uuid))
    }

    fun protectTask(db: Db, uuid: String) {
        if (uuid.isBlank()) return
        appendMetaCsv(db, META_BLOCKED_TASKS, listOf(uuid))
    }

    fun clearProjectProtection(db: Db, uuid: String?) {
        if (uuid.isNullOrBlank()) return
        removeMetaCsv(db, META_BLOCKED_PROJECTS, uuid)
    }

    fun clearTaskProtection(db: Db, uuid: String?) {
        if (uuid.isNullOrBlank()) return
        db.yiqi.app_metaQueries.deleteMeta(BASE_PREFIX + uuid)
        removeMetaCsv(db, META_BLOCKED_TASKS, uuid)
    }

    fun clearAllProtection(db: Db) {
        finishReplay(db)
        db.driver.execute(null, "DELETE FROM app_meta WHERE key GLOB 'legacy_task_base/*'", 0, null)
        db.yiqi.app_metaQueries.deleteMeta(META_BLOCKED_PROJECTS)
        db.yiqi.app_metaQueries.deleteMeta(META_BLOCKED_TASKS)
    }

    private fun uuidOf(entry: String): String = entry.trim().substringBefore(':').trim()

    private fun readUuids(db: Db, key: String): Set<String> =
        readMetaCsv(db, key).mapNotNullTo(LinkedHashSet()) { entry ->
            uuidOf(entry).takeIf { it.isNotEmpty() }
        }

    private fun readMetaCsv(db: Db, key: String): List<String> =
        db.yiqi.app_metaQueries.selectMeta(key).executeAsOneOrNull()
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()

    private fun appendMetaCsv(db: Db, key: String, values: List<String>) {
        val existing = LinkedHashSet<String>()
        readMetaCsv(db, key).forEach { raw -> uuidOf(raw).takeIf { it.isNotEmpty() }?.let(existing::add) }
        values.forEach { raw -> uuidOf(raw).takeIf { it.isNotEmpty() }?.let(existing::add) }
        db.yiqi.app_metaQueries.upsertMeta(key, existing.joinToString(","))
    }

    private fun removeMetaCsv(db: Db, key: String, uuid: String) {
        val existing = readMetaCsv(db, key)
            .map { uuidOf(it) }
            .filter { it.isNotEmpty() && it != uuid }
        if (existing.isEmpty()) {
            db.yiqi.app_metaQueries.deleteMeta(key)
        } else {
            db.yiqi.app_metaQueries.upsertMeta(key, existing.distinct().joinToString(","))
        }
    }
}
