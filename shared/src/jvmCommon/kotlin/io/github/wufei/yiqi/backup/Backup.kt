@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.backup

import io.github.wufei.yiqi.db.Attachments
import io.github.wufei.yiqi.db.DataMigrator
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Habit_logs
import io.github.wufei.yiqi.db.Habits
import io.github.wufei.yiqi.db.Ideas
import io.github.wufei.yiqi.db.LegacyDataGuard
import io.github.wufei.yiqi.db.Lists
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Project_notes
import io.github.wufei.yiqi.db.Project_templates
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Reminders
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.Series
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tags
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.notes.NoteUtils
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * 完整备份：data.json + 全部被引用的媒体文件（ZIP：`data.json + media/`，`app=yiqi`，`schema=19`）。
 * - schema 19 在 `protection` 中携带旧版误删/解绑保护 UUID；
 * - 旧版 schema <= 18 的 ZIP/JSON 仍可读：未知列（如历史开发版的 `pending`）按目标表现有列安全忽略，
 *   旧备份缺 `projects.default_view` / `tasks.exec_status/follow_up_date` / `project_notes` / `project_templates`
 *   时安全落默认值；schema < 19 导入时重新识别旧版清理并写入保护。
 */
object Backup {
    const val MIME = "application/zip"
    const val APP = "yiqi"
    const val FORMAT = 1L
    const val SCHEMA = 19L
    private const val BLOB_PREFIX = "\u0001b64:"
    private val COLUMN = Regex("[A-Za-z_][A-Za-z0-9_]*")
    val TABLES = listOf(
        "lists", "ideas", "habits", "habit_logs", "series",
        "projects", "tasks", "reminders", "subs", "tags", "notes", "attachments",
        "project_notes", "project_templates",
    )
    val CLEAR_ORDER = listOf(
        "project_notes", "project_templates",
        "attachments", "habit_logs", "habits", "ideas", "notes",
        "reminders", "subs", "tags", "tasks", "projects", "series", "lists",
    )

    class Result(
        val tasks: Int,
        val notes: Int,
        val safety: String?,
        val settings: JsonObject?,
        val ideas: Int = 0,
        val habits: Int = 0,
        val projects: Int = 0,
    )

    /** 导入加密备份但调用方未提供密码时抛出，UI 据此弹出密码输入。 */
    class PasswordRequiredException : IllegalArgumentException("该备份已加密，请输入密码")

    /** 是否为 AES-GCM 加密备份（明文 ZIP / JSON 返回 false）。 */
    fun isEncrypted(bytes: ByteArray): Boolean = BackupCrypto.isEncrypted(bytes)

    fun fileName(nowMillis: Long): String {
        val t = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(TimeZone.currentSystemDefault())
        return "yiqi-backup-" + "%04d%02d%02d-%02d%02d%02d".format(
            t.year, t.month.number, t.day, t.hour, t.minute, t.second,
        ) + ".zip"
    }

    /**
     * 导出。媒体内容经 mediaLoader 注入（平台层负责把附件名读成字节），读不到的条目跳过。
     * [password] 非空时整包 AES-GCM 加密；为空保持原有明文 ZIP，旧客户端与自动备份不受影响。
     */
    fun exportTo(
        output: OutputStream,
        db: Db,
        settings: JsonObject? = null,
        password: String? = null,
        mediaLoader: (String) -> ByteArray? = { null },
    ) {
        val plainZip: (OutputStream) -> Unit = { target -> writeZip(target, db, settings, mediaLoader) }
        if (password.isNullOrEmpty()) {
            plainZip(output)
        } else {
            BackupCrypto.encryptTo(output, password, plainZip)
        }
    }

    private fun writeZip(
        output: OutputStream,
        db: Db,
        settings: JsonObject?,
        mediaLoader: (String) -> ByteArray?,
    ) {
        val zip = ZipOutputStream(output, StandardCharsets.UTF_8)
        zip.use {
            zip.putNextEntry(ZipEntry("data.json"))
            zip.write(snapshot(db, settings).toString().toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
            val written = HashSet<String>()
            db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().forEach { a ->
                val name = safeName(a.path)
                if (!written.add(name)) return@forEach
                val bytes = mediaLoader(name) ?: return@forEach
                zip.putNextEntry(ZipEntry("media/$name"))
                zip.write(bytes)
                zip.closeEntry()
            }
            zip.finish()
        }
    }

    /** 导入。safety 由调用方先导出一份并传入路径（只作回执，不落盘）。加密包需提供 [password]。 */
    fun importFrom(
        bytes: ByteArray,
        db: Db,
        mediaDir: File,
        safety: String? = null,
        password: String? = null,
    ): Result {
        val payload = parse(
            if (isEncrypted(bytes)) {
                val pwd = password?.takeIf { it.isNotEmpty() } ?: throw PasswordRequiredException()
                BackupCrypto.decrypt(bytes, pwd)
            } else {
                bytes
            },
        )
        val root = payload.root
        val app = root.str("app")
        val format = root.lng("format")
        if (app != APP || format != FORMAT) throw IllegalArgumentException("不是意栖备份文件")
        val schema = root.lng("schema") ?: 0L
        if (schema > SCHEMA) throw IllegalArgumentException("备份来自更新版本（schema $schema）")
        val tables = (root["tables"] as? JsonObject)
            ?: throw IllegalArgumentException("备份内容不完整：缺少任务表")
        if (tables["tasks"] !is JsonArray) throw IllegalArgumentException("备份内容不完整：缺少任务表")

        val staging = File(mediaDir.parentFile, "media-import-" + System.currentTimeMillis())
        if (!staging.mkdirs()) throw IOException("无法准备媒体导入目录")
        for ((name, content) in payload.media) {
            File(staging, safeName(name)).writeBytes(content)
        }

        val nowMillis = System.currentTimeMillis()
        var tasks = 0
        var notes = 0
        var ideas = 0
        var habits = 0
        var projects = 0
        db.yiqi.transaction {
            CLEAR_ORDER.forEach { table -> db.driver.execute(null, "DELETE FROM $table", 0, null) }
            for (table in TABLES) {
                val rows = tables[table] as? JsonArray ?: continue
                for (row in rows) {
                    insertRow(db, table, row.jsonObject)
                }
            }
            // 旧备份可能带「跟随输入」清单；现在每个清单只服务一种内容
            db.driver.execute(null, "UPDATE lists SET default_kind=1 WHERE default_kind=0", 0, null)
            // 强制 done <-> exec_status 一致（兼容 schema <= 16 旧备份缺列或矛盾数据）
            db.driver.execute(null, "UPDATE tasks SET exec_status = 3 WHERE done <> 0 AND exec_status <> 3", 0, null)
            db.driver.execute(null, "UPDATE tasks SET exec_status = 0 WHERE done = 0 AND exec_status = 3", 0, null)

            // 导入会整表替换：先清空旧保护状态，再应用随包保护与本包识别结果
            LegacyDataGuard.clearAllProtection(db)
            applyCarriedProtection(db, root)
            if (schema < SCHEMA) {
                // 旧包（含历史开发版 schema 17/18）不带或只带部分保护信息：按稳定 UUID 重新识别
                LegacyDataGuard.detectAndProtect(db, nowMillis)
            } else {
                LegacyDataGuard.rememberCleanupBases(db)
            }

            if (schema <= 13L) {
                DataMigrator.migrate(db, nowMillis, preserveUndatedTasksWithSubs = false)
            } else {
                SchemaMigrations.backfillUuidsInTx(db, nowMillis)
            }

            // 为缺失 sha256 的导入附件补全内容指纹（若随包带有媒体字节）
            db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().forEach { att ->
                if (att.sha256.isBlank()) {
                    val mediaBytes = runCatching { payload.media[safeName(att.path)] }.getOrNull()
                    if (mediaBytes != null) {
                        val digest = NoteUtils.sha256(mediaBytes)
                        db.yiqi.attachmentsQueries.setAttachmentSha256(digest, nowMillis, att._id)
                    }
                }
            }

            tasks = db.yiqi.tasksQueries.countAliveTasks().executeAsOne().toInt()
            notes = db.yiqi.notesQueries.selectAllNotes().executeAsList().count { it.deleted == 0L }
            ideas = db.yiqi.ideasQueries.countAliveIdeas().executeAsOne().toInt()
            habits = db.yiqi.habitsQueries.countAliveHabits().executeAsOne().toInt()
            projects = db.yiqi.projectsQueries.selectAliveProjects().executeAsList().size
        }

        replaceMedia(mediaDir, staging)
        return Result(
            tasks = tasks,
            notes = notes,
            safety = safety,
            settings = root["settings"] as? JsonObject,
            ideas = ideas,
            habits = habits,
            projects = projects,
        )
    }

    private class Payload(val root: JsonObject, val media: MutableMap<String, ByteArray>)

    /**
     * 应用备份携带的保护 UUID（schema 18/19）。只接受导入后仍存在的行，
     * 避免旧状态污染新库；旧开发版 schema 18 的 `protection` 结构同样兼容。
     */
    private fun applyCarriedProtection(db: Db, root: JsonObject) {
        val protection = root["protection"] as? JsonObject ?: return
        val projectUuids = (protection["projects"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .orEmpty()
        val taskUuids = (protection["tasks"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .orEmpty()
        for (uuid in projectUuids) {
            if (db.yiqi.projectsQueries.selectProjectIdByUuid(uuid).executeAsOneOrNull() != null) {
                LegacyDataGuard.protectProject(db, uuid)
            }
        }
        val bases = protection["task_bases"] as? JsonObject
        for (uuid in taskUuids) {
            if (db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOneOrNull() != null) {
                LegacyDataGuard.protectTask(db, uuid)
                (bases?.get(uuid) as? JsonObject)?.let { LegacyDataGuard.putCleanupBase(db, uuid, it) }
            }
        }
        if (LegacyDataGuard.protectedKeys(db).isNotEmpty()) LegacyDataGuard.requestReplay(db)
    }

    private fun parse(bytes: ByteArray): Payload {
        if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            var json: ByteArray? = null
            val media = HashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(bytes), StandardCharsets.UTF_8).use { zip ->
                var entry: ZipEntry? = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        if (entry.name == "data.json") json = zip.readBytes()
                        else if (entry.name.startsWith("media/")) {
                            media[safeName(entry.name.substring(6))] = zip.readBytes()
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            if (json == null) throw IllegalArgumentException("备份内容不完整：缺少 data.json")
            return Payload(parseJsonObject(json), media)
        }
        return Payload(parseJsonObject(bytes), HashMap())
    }

    private fun parseJsonObject(rawBytes: ByteArray): JsonObject {
        val element = try {
            Json.parseToJsonElement(String(rawBytes, StandardCharsets.UTF_8))
        } catch (e: Exception) {
            throw IllegalArgumentException("备份文件格式无效", e)
        }
        return element as? JsonObject ?: throw IllegalArgumentException("备份文件格式无效")
    }

    private fun snapshot(db: Db, settings: JsonObject?): JsonObject = buildJsonObject {
        put("app", APP)
        put("format", FORMAT)
        put("schema", SCHEMA)
        put("exported", System.currentTimeMillis())
        put("tables", buildJsonObject {
            put("lists", JsonArray(db.yiqi.listsQueries.selectAllLists().executeAsList().map(::listJson)))
            put("ideas", JsonArray(db.yiqi.ideasQueries.selectAllIdeas().executeAsList().map(::ideaJson)))
            put("habits", JsonArray(db.yiqi.habitsQueries.selectAllHabits().executeAsList().map(::habitJson)))
            put("habit_logs", JsonArray(db.yiqi.habit_logsQueries.selectAllLogs().executeAsList().map(::habitLogJson)))
            put("series", JsonArray(db.yiqi.seriesQueries.selectAllSeries().executeAsList().map(::seriesJson)))
            put("projects", JsonArray(db.yiqi.projectsQueries.selectAllProjects().executeAsList().map(::projectJson)))
            put("tasks", JsonArray(db.yiqi.tasksQueries.selectAllTasks().executeAsList().map(::taskJson)))
            put("reminders", JsonArray(db.yiqi.remindersQueries.selectAllReminders().executeAsList().map(::reminderJson)))
            put("subs", JsonArray(db.yiqi.subsQueries.selectAllSubs().executeAsList().map(::subJson)))
            put("tags", JsonArray(db.yiqi.tagsQueries.selectAllTags().executeAsList().map(::tagJson)))
            put("notes", JsonArray(db.yiqi.notesQueries.selectAllNotes().executeAsList().map(::noteJson)))
            put("attachments", JsonArray(db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().map(::attachmentJson)))
            put("project_notes", JsonArray(db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList().map(::projectNoteJson)))
            put("project_templates", JsonArray(db.yiqi.project_templatesQueries.selectAllProjectTemplates().executeAsList().map(::projectTemplateJson)))
        })
        put("db_schema", SchemaMigrations.CURRENT_VERSION)
        put("protection", buildJsonObject {
            put("task_bases", buildJsonObject {
                for (uuid in LegacyDataGuard.protectedTaskUuids(db).sorted()) {
                    LegacyDataGuard.cleanupBase(db, uuid)?.let { put(uuid, it) }
                }
            })
            put(
                "projects",
                JsonArray(
                    LegacyDataGuard.protectedProjectUuids(db).sorted().filter { uuid ->
                        db.yiqi.projectsQueries.selectProjectIdByUuid(uuid).executeAsOneOrNull() != null
                    }.map { JsonPrimitive(it) },
                ),
            )
            put(
                "tasks",
                JsonArray(
                    LegacyDataGuard.protectedTaskUuids(db).sorted().filter { uuid ->
                        db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOneOrNull() != null
                    }.map { JsonPrimitive(it) },
                ),
            )
        })
        if (settings != null) put("settings", settings)
    }

    private fun listJson(r: Lists): JsonObject = buildJsonObject {
        put("_id", r._id); put("name", r.name); put("color", r.color); put("icon", r.icon)
        put("grp", r.grp); put("sort", r.sort); put("pin", r.pin); put("default_kind", r.default_kind)
        put("uuid", r.uuid); put("deleted", r.deleted); put("updated_at", r.updated_at)
    }

    private fun ideaJson(r: Ideas): JsonObject = buildJsonObject {
        put("_id", r._id); put("content", r.content); put("created", r.created)
        put("deleted", r.deleted); put("uuid", r.uuid); put("updated_at", r.updated_at)
    }

    private fun habitJson(r: Habits): JsonObject = buildJsonObject {
        put("_id", r._id); put("title", r.title); put("description", r.description)
        put("icon", r.icon); put("color", r.color); put("period_tag", r.period_tag)
        put("freq_type", r.freq_type); put("freq_value", r.freq_value)
        put("target_count", r.target_count); put("unit", r.unit)
        put("remind_time", r.remind_time); put("start_date", r.start_date)
        put("archived", r.archived); put("sort", r.sort); put("created", r.created)
        put("deleted", r.deleted); put("uuid", r.uuid); put("updated_at", r.updated_at)
    }

    private fun habitLogJson(r: Habit_logs): JsonObject = buildJsonObject {
        put("_id", r._id); put("habit", r.habit); put("habit_uuid", r.habit_uuid)
        put("log_date", r.log_date); put("count", r.count); put("memo", r.memo)
        put("created", r.created); put("deleted", r.deleted)
        put("uuid", r.uuid); put("updated_at", r.updated_at)
    }

    private fun seriesJson(r: Series): JsonObject = buildJsonObject {
        put("_id", r._id); put("title", r.title); put("note", r.note); put("priority", r.priority)
        put("private", r.private_); put("start", r.start); put("frequency", r.frequency); put("interval", r.interval)
        put("until_time", r.until_time); put("zone", r.zone); put("notify", r.notify); put("cursor", r.cursor)
        put("list_id", r.list_id); put("minutes", r.minutes); put("subs_json", r.subs_json)
        put("uuid", r.uuid); put("deleted", r.deleted); put("updated_at", r.updated_at)
    }

    private fun projectJson(r: Projects): JsonObject = buildJsonObject {
        put("_id", r._id); put("title", r.title); put("description", r.description)
        put("color", r.color); put("icon", r.icon); put("target_date", r.target_date)
        put("status", r.status); put("pin", r.pin); put("sort", r.sort); put("created", r.created)
        put("deleted", r.deleted); put("uuid", r.uuid); put("updated_at", r.updated_at)
        put("default_view", r.default_view)
    }

    private fun taskJson(r: Tasks): JsonObject = buildJsonObject {
        put("_id", r._id); put("title", r.title); put("done", r.done); put("created", r.created)
        put("due", r.due); put("remind", r.remind); put("note", r.note); put("priority", r.priority)
        put("private", r.private_); put("series", r.series); put("slot", r.slot); put("completed", r.completed)
        put("list_id", r.list_id); put("end", r.end?.takeIf { it > 0L }); put("deleted", r.deleted)
        put("project_id", r.project_id); put("sort", r.sort)
        put("exec_status", r.exec_status); put("follow_up_date", r.follow_up_date)
        put("uuid", r.uuid); put("updated_at", r.updated_at)
    }

    private fun reminderJson(r: Reminders): JsonObject = buildJsonObject {
        put("_id", r._id); put("task", r.task); put("minutes", r.minutes); put("snooze", r.snooze)
        put("deleted", r.deleted); put("uuid", r.uuid); put("updated_at", r.updated_at)
    }

    private fun subJson(r: Subs): JsonObject = buildJsonObject {
        put("_id", r._id); put("task", r.task); put("parent_id", r.parent_id)
        put("title", r.title); put("done", r.done); put("priority", r.priority); put("sort", r.sort)
        put("deleted", r.deleted); put("uuid", r.uuid); put("updated_at", r.updated_at)
    }

    private fun tagJson(r: Tags): JsonObject = buildJsonObject {
        put("_id", r._id); put("task", r.task); put("tag", r.tag)
        put("deleted", r.deleted); put("uuid", r.uuid); put("updated_at", r.updated_at)
    }

    private fun noteJson(r: Notes): JsonObject = buildJsonObject {
        put("body_format", r.body_format)
        put("pin", r.pin)
        put("_id", r._id); put("list_id", r.list_id); put("title", r.title); put("body", r.body)
        put("url", r.url); put("created", r.created); put("updated", r.updated); put("deleted", r.deleted)
        put("uuid", r.uuid); put("updated_at", r.updated_at)
    }

    private fun attachmentJson(r: Attachments): JsonObject = buildJsonObject {
        put("_id", r._id); put("note", r.note); put("idea", r.idea); put("path", r.path); put("mime", r.mime)
        put("size", r.size); put("duration", r.duration); put("sort", r.sort)
        put("sha256", r.sha256); put("deleted", r.deleted)
        put("uuid", r.uuid); put("updated_at", r.updated_at)
    }

    private fun projectNoteJson(r: Project_notes): JsonObject = buildJsonObject {
        put("_id", r._id); put("project_id", r.project_id); put("note_id", r.note_id)
        put("created", r.created); put("deleted", r.deleted)
        put("uuid", r.uuid); put("updated_at", r.updated_at)
    }

    private fun projectTemplateJson(r: Project_templates): JsonObject = buildJsonObject {
        put("_id", r._id); put("title", r.title); put("description", r.description)
        put("color", r.color); put("icon", r.icon); put("payload_json", r.payload_json)
        put("created", r.created); put("deleted", r.deleted)
        put("uuid", r.uuid); put("updated_at", r.updated_at)
    }

    /** 动态插行：列集来自 JSON 本身（旧备份缺新列/带历史多余列也能导入），列名过白名单并按目标表实际列过滤。 */
    private fun insertRow(db: Db, table: String, row: JsonObject) {
        val targetColumns = SchemaMigrations.tableColumns(db.driver, table)
        val cols = ArrayList<String>(row.size)
        val values = ArrayList<Any?>(row.size)
        for ((key, value) in row) {
            if (!COLUMN.matches(key)) throw IllegalArgumentException("非法列名 $key")
            // 历史开发版备份可能带 pending 等当前 schema 不存在的列：安全忽略，绝不报 no such column
            if (key !in targetColumns) continue
            cols.add(key)
            var v: Any? = sqlValue(value)
            // 旧备份/旧客户端可能把「无结束时间」写成 0，导入时归一为 NULL。
            if (table == "tasks" && key == "end" && v is Long && v <= 0L) v = null
            values.add(v)
        }
        if (cols.isEmpty()) throw IllegalArgumentException("空行")
        val sql = StringBuilder("INSERT INTO ").append(table).append(" (")
            .append(cols.joinToString(",")).append(") VALUES (")
            .append(cols.joinToString(",") { "?" }).append(")")
        db.driver.execute(null, sql.toString(), cols.size) {
            values.forEachIndexed { i, v ->
                when (v) {
                    null -> bindString(i, null)
                    is Long -> bindLong(i, v)
                    is Double -> bindDouble(i, v)
                    is String -> bindString(i, v)
                    is ByteArray -> bindBytes(i, v)
                    else -> throw IllegalArgumentException("不支持的值类型 " + cols[i])
                }
            }
        }
    }

    private fun sqlValue(value: JsonElement): Any? = when {
        value is JsonNull -> null
        value is JsonPrimitive && value.isString -> {
            val s = value.content
            if (s.startsWith(BLOB_PREFIX)) Base64.getDecoder().decode(s.substring(BLOB_PREFIX.length)) else s
        }
        value is JsonPrimitive && value.booleanOrNull != null -> if (value.booleanOrNull == true) 1L else 0L
        value is JsonPrimitive && value.longOrNull != null -> value.longOrNull
        value is JsonPrimitive && value.doubleOrNull != null -> value.doubleOrNull
        else -> throw IllegalArgumentException("不支持的值类型")
    }

    private fun replaceMedia(target: File, staging: File) {
        deleteRecursively(target)
        if (!target.exists() && staging.renameTo(target)) return
        if (!target.isDirectory && !target.mkdirs()) throw IOException("无法恢复媒体目录")
        staging.listFiles()?.forEach { source -> source.copyTo(File(target, source.name), overwrite = true) }
        deleteRecursively(staging)
    }

    private fun deleteRecursively(file: File) {
        if (!file.exists()) return
        file.listFiles()?.forEach(::deleteRecursively)
        file.delete()
    }

    /**
     * 媒体文件名清洗：同时兼容两端保留的中文、空格、(2) 重名后缀，
     * 同时剥离正反斜杠路径前缀并拒绝空名 / . / .. / 控制字符 / Windows 非法字符。
     */
    fun safeName(path: String?): String {
        val name = (path ?: "").replace('\\', '/').substringAfterLast('/').trim()
        if (name.isEmpty() || name == "." || name == ".." || name.length > 240) {
            throw IllegalArgumentException("非法媒体文件名")
        }
        if (name.any { it.code < 0x20 || it in ":*?\"<>|" }) {
            throw IllegalArgumentException("非法媒体文件名")
        }
        return name
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.lng(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
}
