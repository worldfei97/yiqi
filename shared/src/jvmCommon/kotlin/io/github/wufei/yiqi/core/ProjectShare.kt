@file:OptIn(ExperimentalTime::class, kotlin.io.encoding.ExperimentalEncodingApi::class)

package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.db.randomUuid
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.io.encoding.Base64
import kotlin.math.max
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * 离线项目分享核心引擎（Android / Windows 双端共用）：
 * - 三种载体：`.yiqi-project` JSON 文件（主）、`yiqi://project/v1/<b64>` 剪贴板口令（辅）、Markdown 清单（降级）；
 * - 子任务采用扁平列表 + `parentKey` 父引用，杜绝深层嵌套 JSON 递归爆栈；
 * - 使用 `kotlinx.serialization.json` DOM API 编解码（与 Backup/SyncEngine 一致，无需额外序列化插件）；
 * - 导入时全量重签新 UUID 与本地 `_id`，避免与既有数据或同服同步产生碰撞。
 */
object ProjectShare {

    const val FORMAT = "yiqi.project.share"
    const val VERSION = 1
    const val TOKEN_PREFIX = "yiqi://project/v1/"
    const val FILE_EXTENSION = "yiqi-project"
    const val MAX_JSON_BYTES = 2 * 1024 * 1024
    const val MAX_TOKEN_LENGTH = 16 * 1024
    const val MAX_TOTAL_NODES = 5000

    private val TOKEN_REGEX = Regex("""yiqi://project/v1/[A-Za-z0-9_-]+=*""")
    private val INVALID_FILE_CHARS = Regex("""[\\/:*?"<>|\r\n\t]+""")
    private val jsonCodec = Json { ignoreUnknownKeys = true }

    enum class ExportDateMode {
        KEEP_ABSOLUTE,
        RELATIVE_ONLY,
        UNSCHEDULED,
    }

    enum class ImportDateStrategy {
        KEEP_ORIGINAL,
        SHIFT_TO_BASE_DATE,
        CLEAR_TO_UNSCHEDULED,
    }

    data class ExportOptions(
        val taskIds: Set<Long>? = null,
        val dateMode: ExportDateMode = ExportDateMode.KEEP_ABSOLUTE,
        val resetCompletion: Boolean = true,
        val includeNotes: Boolean = true,
        val includeReminders: Boolean = true,
    )

    sealed interface ImportTarget {
        data class NewProject(
            val title: String,
            val description: String = "",
            val color: Long = 0xFF4778E8L,
            val icon: Long = 0L,
        ) : ImportTarget

        data class ExistingProject(val projectId: Long) : ImportTarget
    }

    data class ImportOptions(
        val target: ImportTarget,
        val dateStrategy: ImportDateStrategy = ImportDateStrategy.KEEP_ORIGINAL,
        val baseDate: LocalDate,
        val resetCompletion: Boolean = false,
        val copyReminders: Boolean = true,
    )

    data class SharedProjectMeta(
        val title: String,
        val description: String = "",
        val color: Long,
        val icon: Long,
        val defaultView: String = ProjectMath.ProjectView.LIST,
        val targetDateYmd: Long? = null,
        val anchorDateYmd: Long? = null,
    )

    data class SharedSubtaskItem(
        val key: String,
        val parentKey: String? = null,
        val title: String,
        val priority: Long = 0L,
        val done: Boolean = false,
        val sort: Long = 0L,
    )

    data class SharedTaskItem(
        val key: String,
        val title: String,
        val note: String = "",
        val priority: Long = 0L,
        val done: Boolean = false,
        val execStatus: Long = 0L,
        val dueMillis: Long? = null,
        val endMillis: Long? = null,
        val dayOffset: Int? = null,
        val startHour: Int? = null,
        val startMinute: Int? = null,
        val durationMinutes: Int? = null,
        val reminderMinutes: List<Int> = emptyList(),
        val sort: Long = 0L,
        val subtasks: List<SharedSubtaskItem> = emptyList(),
    )

    data class ProjectShareBundle(
        val format: String = FORMAT,
        val version: Int = VERSION,
        val exportedAtMillis: Long,
        val shareGroupId: String,
        val project: SharedProjectMeta,
        val tasks: List<SharedTaskItem>,
    )

    data class SharePreviewSummary(
        val projectTitle: String,
        val taskCount: Int,
        val subtaskCount: Int,
        val scheduledTaskCount: Int,
        val unscheduledTaskCount: Int,
        val maxSubtaskDepth: Int,
        val hasCompletedItems: Boolean,
        val hasReminders: Boolean,
        val earliestDueMillis: Long?,
        val latestDueMillis: Long?,
    )

    data class ImportResult(
        val projectId: Long,
        val createdProject: Boolean,
        val importedTasks: Int,
        val importedSubtasks: Int,
        val importedReminders: Int,
    )

    sealed interface TokenEncodeResult {
        data class Success(val token: String) : TokenEncodeResult
        data class TooLarge(val tokenLength: Int, val maxLength: Int) : TokenEncodeResult
    }

    /**
     * 从本地数据库导出项目（或单个/指定主任务子树）为可跨端流转的分享快照。
     * 始终过滤已软删记录（`deleted != 0`）与私密任务（`private_ != 0`）。
     */
    fun exportFromDb(
        db: Db,
        projectId: Long,
        options: ExportOptions = ExportOptions(),
        zone: TimeZone = TimeZone.currentSystemDefault(),
        nowMillis: Long = System.currentTimeMillis(),
    ): ProjectShareBundle? {
        val project = db.yiqi.projectsQueries.selectProjectById(projectId).executeAsOneOrNull()
            ?: return null
        if (project.deleted != 0L) return null

        val taskFilter = options.taskIds
        val aliveTasks = db.yiqi.tasksQueries.selectTasksByProject(projectId).executeAsList()
            .filter { t ->
                t.deleted == 0L &&
                    t.private_ == 0L &&
                    (taskFilter == null || t._id in taskFilter)
            }
            .sortedWith(compareBy<Tasks> { it.sort }.thenBy { it._id })

        val earliestScheduledDate = aliveTasks
            .mapNotNull { it.due }
            .minOrNull()
            ?.let { TaskTime.localDateOf(it, zone) }
        val anchorDate = earliestScheduledDate ?: TaskTime.localDateOf(project.created, zone)
        val anchorDateYmd = if (options.dateMode == ExportDateMode.UNSCHEDULED) null else ymdOf(anchorDate)

        val sharedTasks = aliveTasks.mapIndexed { idx, task ->
            val taskKey = "t${idx + 1}"
            val done = if (options.resetCompletion) false else task.done != 0L
            val execStatus = if (options.resetCompletion) {
                ProjectMath.TaskExecStatus.TODO
            } else {
                ProjectMath.TaskExecStatus.normalize(task.exec_status, task.done)
            }

            var dueMillis: Long? = null
            var endMillis: Long? = null
            var dayOffset: Int? = null
            var startHour: Int? = null
            var startMinute: Int? = null
            var durationMinutes: Int? = null
            var reminderMinutes: List<Int> = emptyList()

            val origDue = task.due
            if (origDue != null && options.dateMode != ExportDateMode.UNSCHEDULED) {
                val local = Instant.fromEpochMilliseconds(origDue).toLocalDateTime(zone)
                dayOffset = (local.date.toEpochDays() - anchorDate.toEpochDays()).toInt()
                startHour = local.hour
                startMinute = local.minute
                val origEnd = task.end
                if (origEnd != null && origEnd > origDue) {
                    val mins = ((origEnd - origDue + 59_999L) / 60_000L).toInt()
                    if (mins > 0) durationMinutes = mins
                }
                if (options.dateMode == ExportDateMode.KEEP_ABSOLUTE) {
                    dueMillis = origDue
                    endMillis = origEnd?.takeIf { it > origDue }
                }
                if (options.includeReminders) {
                    reminderMinutes = Reminds.load(db, task._id).distinct().sorted()
                }
            }

            val aliveSubs = db.yiqi.subsQueries.selectForTask(task._id).executeAsList()
                .filter { it.deleted == 0L }
            val flatSubs = flattenSubsForShare(taskKey, aliveSubs, options.resetCompletion)

            SharedTaskItem(
                key = taskKey,
                title = task.title,
                note = if (options.includeNotes) task.note else "",
                priority = task.priority,
                done = done,
                execStatus = execStatus,
                dueMillis = dueMillis,
                endMillis = endMillis,
                dayOffset = dayOffset,
                startHour = startHour,
                startMinute = startMinute,
                durationMinutes = durationMinutes,
                reminderMinutes = reminderMinutes,
                sort = if (task.sort > 0L) task.sort else (idx + 1L),
                subtasks = flatSubs,
            )
        }

        val targetDateYmd = when {
            taskFilter != null -> null
            options.dateMode == ExportDateMode.UNSCHEDULED -> null
            else -> project.target_date?.takeIf { it > 0L }
        }

        val metaTitle = if (taskFilter != null && taskFilter.size == 1 && sharedTasks.size == 1) {
            sharedTasks.first().title
        } else {
            project.title
        }
        val metaDescription = if (taskFilter != null) "" else project.description

        return ProjectShareBundle(
            format = FORMAT,
            version = VERSION,
            exportedAtMillis = nowMillis,
            shareGroupId = randomUuid(),
            project = SharedProjectMeta(
                title = metaTitle,
                description = metaDescription,
                color = project.color,
                icon = project.icon,
                defaultView = ProjectMath.ProjectView.normalize(project.default_view),
                targetDateYmd = targetDateYmd,
                anchorDateYmd = anchorDateYmd,
            ),
            tasks = sharedTasks,
        )
    }

    /** 将存活子任务按迭代拓扑序展平为扁平列表，孤儿或环引用自动回落为根节点（`parentKey = null`）。 */
    private fun flattenSubsForShare(
        taskKey: String,
        aliveSubs: List<Subs>,
        resetCompletion: Boolean,
    ): List<SharedSubtaskItem> {
        if (aliveSubs.isEmpty()) return emptyList()
        val ordered = aliveSubs.sortedWith(compareBy<Subs> { it.sort }.thenBy { it._id })
        val byId = ordered.associateBy { it._id }
        val keyById = HashMap<Long, String>(ordered.size * 2)
        ordered.forEachIndexed { idx, sub -> keyById[sub._id] = "${taskKey}_s${idx + 1}" }

        val childrenByParent = HashMap<Long?, MutableList<Subs>>()
        for (sub in ordered) {
            val pid = sub.parent_id?.takeIf { it in byId && it != sub._id }
            childrenByParent.getOrPut(pid) { ArrayList() }.add(sub)
        }

        val visited = HashSet<Long>(ordered.size * 2)
        val result = ArrayList<SharedSubtaskItem>(ordered.size)

        fun emitFrom(root: Subs, forceRootParent: Boolean) {
            val stack = ArrayDeque<Pair<Subs, String?>>()
            val initialParentKey = if (forceRootParent) null else root.parent_id?.let { pid ->
                if (pid in byId && pid != root._id && pid in visited) keyById[pid] else null
            }
            stack.addLast(root to initialParentKey)
            while (stack.isNotEmpty()) {
                val (cur, parentKey) = stack.removeLast()
                if (!visited.add(cur._id)) continue
                val curKey = keyById.getValue(cur._id)
                result += SharedSubtaskItem(
                    key = curKey,
                    parentKey = parentKey,
                    title = cur.title,
                    priority = cur.priority,
                    done = if (resetCompletion) false else cur.done != 0L,
                    sort = cur.sort,
                )
                val kids = childrenByParent[cur._id].orEmpty()
                for (i in kids.indices.reversed()) {
                    val kid = kids[i]
                    if (kid._id !in visited) {
                        stack.addLast(kid to curKey)
                    }
                }
            }
        }

        childrenByParent[null].orEmpty().forEach { emitFrom(it, forceRootParent = true) }
        // 处理成环导致无法从根节点到达的子任务：破环为根，绝不丢节点
        for (sub in ordered) {
            if (sub._id !in visited) {
                emitFrom(sub, forceRootParent = true)
            }
        }
        return result
    }

    // ------------------------------------------------------------------
    // JSON / 剪贴板口令 / Markdown 编解码
    // ------------------------------------------------------------------

    fun encodeJson(bundle: ProjectShareBundle): String {
        val obj = buildJsonObject {
            put("format", bundle.format)
            put("version", bundle.version)
            put("exportedAtMillis", bundle.exportedAtMillis)
            put("shareGroupId", bundle.shareGroupId)
            put("project", buildJsonObject {
                put("title", bundle.project.title)
                put("description", bundle.project.description)
                put("color", bundle.project.color)
                put("icon", bundle.project.icon)
                put("defaultView", bundle.project.defaultView)
                putNullableLong("targetDateYmd", bundle.project.targetDateYmd)
                putNullableLong("anchorDateYmd", bundle.project.anchorDateYmd)
            })
            put("tasks", buildJsonArray {
                for (task in bundle.tasks) {
                    add(buildJsonObject {
                        put("key", task.key)
                        put("title", task.title)
                        put("note", task.note)
                        put("priority", task.priority)
                        put("done", task.done)
                        put("execStatus", task.execStatus)
                        putNullableLong("dueMillis", task.dueMillis)
                        putNullableLong("endMillis", task.endMillis)
                        putNullableInt("dayOffset", task.dayOffset)
                        putNullableInt("startHour", task.startHour)
                        putNullableInt("startMinute", task.startMinute)
                        putNullableInt("durationMinutes", task.durationMinutes)
                        put("reminderMinutes", buildJsonArray {
                            task.reminderMinutes.forEach { add(JsonPrimitive(it)) }
                        })
                        put("sort", task.sort)
                        put("subtasks", buildJsonArray {
                            for (sub in task.subtasks) {
                                add(buildJsonObject {
                                    put("key", sub.key)
                                    putNullableString("parentKey", sub.parentKey)
                                    put("title", sub.title)
                                    put("priority", sub.priority)
                                    put("done", sub.done)
                                    put("sort", sub.sort)
                                })
                            }
                        })
                    })
                }
            })
        }
        return obj.toString()
    }

    fun decodeJson(raw: String): Result<ProjectShareBundle> = runCatching {
        val bytes = raw.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_JSON_BYTES) { "分享文件过大（超过 2 MB 上限）" }
        val trimmed = raw.trim()
        require(trimmed.startsWith("{")) { "不是有效的意栖项目分享 JSON" }

        val root = jsonCodec.parseToJsonElement(trimmed).jsonObject
        val format = root.stringOrNull("format")
        require(format == FORMAT) { "不支持的文件格式" }
        val version = root.intOrNull("version") ?: 0
        require(version in 1..VERSION) { "不支持的分享格式版本：v$version" }

        val projObj = (root["project"] as? JsonObject) ?: error("缺少项目信息")
        val projTitle = projObj.stringOrNull("title")?.trim().orEmpty()
        require(projTitle.isNotEmpty()) { "项目名称为空" }

        val project = SharedProjectMeta(
            title = projTitle,
            description = projObj.stringOrNull("description").orEmpty(),
            color = projObj.longOrNull("color") ?: 0xFF4778E8L,
            icon = projObj.longOrNull("icon") ?: 0L,
            defaultView = ProjectMath.ProjectView.normalize(projObj.stringOrNull("defaultView")),
            targetDateYmd = projObj.longOrNull("targetDateYmd"),
            anchorDateYmd = projObj.longOrNull("anchorDateYmd"),
        )

        val tasksArr = (root["tasks"] as? JsonArray) ?: JsonArray(emptyList())
        var totalNodes = 1
        val tasks = ArrayList<SharedTaskItem>(tasksArr.size)
        for ((idx, el) in tasksArr.withIndex()) {
            val tObj = el as? JsonObject ?: continue
            totalNodes++
            require(totalNodes <= MAX_TOTAL_NODES) { "任务节点数量超过上限（$MAX_TOTAL_NODES）" }
            val tTitle = tObj.stringOrNull("title")?.trim().orEmpty()
            if (tTitle.isEmpty()) continue
            val tKey = tObj.stringOrNull("key")?.takeIf { it.isNotBlank() } ?: "t${idx + 1}"
            val reminderMinutes = (tObj["reminderMinutes"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
                ?.filter { it >= 0 }
                ?.distinct()
                ?.sorted()
                .orEmpty()
            val subsArr = (tObj["subtasks"] as? JsonArray) ?: JsonArray(emptyList())
            val subtasks = ArrayList<SharedSubtaskItem>(subsArr.size)
            for ((sIdx, sEl) in subsArr.withIndex()) {
                val sObj = sEl as? JsonObject ?: continue
                totalNodes++
                require(totalNodes <= MAX_TOTAL_NODES) { "任务节点数量超过上限（$MAX_TOTAL_NODES）" }
                val sTitle = sObj.stringOrNull("title")?.trim().orEmpty()
                if (sTitle.isEmpty()) continue
                val sKey = sObj.stringOrNull("key")?.takeIf { it.isNotBlank() } ?: "${tKey}_s${sIdx + 1}"
                subtasks += SharedSubtaskItem(
                    key = sKey,
                    parentKey = sObj.stringOrNull("parentKey")?.takeIf { it.isNotBlank() },
                    title = sTitle,
                    priority = sObj.longOrNull("priority") ?: 0L,
                    done = sObj.booleanOrNull("done") ?: false,
                    sort = sObj.longOrNull("sort") ?: (sIdx + 1L),
                )
            }
            tasks += SharedTaskItem(
                key = tKey,
                title = tTitle,
                note = tObj.stringOrNull("note").orEmpty(),
                priority = tObj.longOrNull("priority") ?: 0L,
                done = tObj.booleanOrNull("done") ?: false,
                execStatus = tObj.longOrNull("execStatus") ?: 0L,
                dueMillis = tObj.longOrNull("dueMillis"),
                endMillis = tObj.longOrNull("endMillis"),
                dayOffset = tObj.intOrNull("dayOffset"),
                startHour = tObj.intOrNull("startHour"),
                startMinute = tObj.intOrNull("startMinute"),
                durationMinutes = tObj.intOrNull("durationMinutes"),
                reminderMinutes = reminderMinutes,
                sort = tObj.longOrNull("sort") ?: (idx + 1L),
                subtasks = subtasks,
            )
        }

        ProjectShareBundle(
            format = format,
            version = version,
            exportedAtMillis = root.longOrNull("exportedAtMillis") ?: 0L,
            shareGroupId = root.stringOrNull("shareGroupId")?.takeIf { it.isNotBlank() } ?: randomUuid(),
            project = project,
            tasks = tasks,
        )
    }

    fun encodeToken(bundle: ProjectShareBundle): TokenEncodeResult {
        val jsonBytes = encodeJson(bundle).toByteArray(Charsets.UTF_8)
        val compressed = ByteArrayOutputStream().use { out ->
            GZIPOutputStream(out).use { gzip -> gzip.write(jsonBytes) }
            out.toByteArray()
        }
        val b64 = Base64.UrlSafe.encode(compressed).trimEnd('=')
        val token = TOKEN_PREFIX + b64
        return if (token.length > MAX_TOKEN_LENGTH) {
            TokenEncodeResult.TooLarge(token.length, MAX_TOKEN_LENGTH)
        } else {
            TokenEncodeResult.Success(token)
        }
    }

    fun extractTokenFromText(text: String): String? =
        TOKEN_REGEX.find(text)?.value

    fun decodeToken(rawToken: String): Result<ProjectShareBundle> = runCatching {
        val token = extractTokenFromText(rawToken) ?: error("未识别到有效的意栖项目分享口令")
        val payloadB64 = token.removePrefix(TOKEN_PREFIX)
        val padded = when (payloadB64.length % 4) {
            2 -> "$payloadB64=="
            3 -> "$payloadB64="
            else -> payloadB64
        }
        val compressed = Base64.UrlSafe.decode(padded)
        val jsonBytes = ByteArrayOutputStream().use { out ->
            GZIPInputStream(ByteArrayInputStream(compressed)).use { gzip ->
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = gzip.read(buf)
                    if (read <= 0) break
                    total += read
                    require(total <= MAX_JSON_BYTES) { "解压后数据超过 2 MB 上限" }
                    out.write(buf, 0, read)
                }
            }
            out.toByteArray()
        }
        decodeJson(jsonBytes.toString(Charsets.UTF_8)).getOrThrow()
    }

    /** 统一内容嗅探入口：优先识别分享口令，否则按分享 JSON 解析。 */
    fun decodeFromTextOrJson(raw: String): Result<ProjectShareBundle> {
        val token = extractTokenFromText(raw)
        return if (token != null) decodeToken(token) else decodeJson(raw)
    }

    fun renderMarkdown(
        bundle: ProjectShareBundle,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): String {
        val sb = StringBuilder()
        sb.append("# ").append(bundle.project.title).append('\n')
        if (bundle.project.description.isNotBlank()) {
            sb.append('\n').append(bundle.project.description.trim()).append('\n')
        }
        bundle.project.targetDateYmd?.let { ymd ->
            parseYmdOrNull(ymd)?.let { d ->
                sb.append("\n目标日期：").append(d).append('\n')
            }
        }
        if (bundle.tasks.isNotEmpty()) sb.append('\n')
        for (task in bundle.tasks) {
            val mark = if (task.done) "x" else " "
            sb.append("- [").append(mark).append("] ").append(task.title)
            val meta = buildList {
                priorityLabelOrNull(task.priority)?.let { add("[$it]") }
                task.dueMillis?.let { due ->
                    val dt = Instant.fromEpochMilliseconds(due).toLocalDateTime(zone)
                    add("${dt.date} ${dt.hour.toString().padStart(2, '0')}:${dt.minute.toString().padStart(2, '0')}")
                } ?: task.dayOffset?.let { offset ->
                    add(if (offset >= 0) "D+$offset" else "D$offset")
                }
            }
            if (meta.isNotEmpty()) sb.append("  ").append(meta.joinToString(" "))
            sb.append('\n')
            if (task.note.isNotBlank()) {
                for (line in task.note.trim().lines()) {
                    sb.append("  > ").append(line).append('\n')
                }
            }
            appendSubtaskMarkdown(sb, task.subtasks)
        }
        return sb.toString().trimEnd() + "\n"
    }

    private fun appendSubtaskMarkdown(sb: StringBuilder, subtasks: List<SharedSubtaskItem>) {
        if (subtasks.isEmpty()) return
        val byKey = subtasks.associateBy { it.key }
        val childrenMap = HashMap<String?, MutableList<SharedSubtaskItem>>()
        for (s in subtasks) {
            val pKey = s.parentKey?.takeIf { it in byKey && it != s.key }
            childrenMap.getOrPut(pKey) { ArrayList() }.add(s)
        }
        val visited = HashSet<String>(subtasks.size * 2)

        fun walk(root: SharedSubtaskItem) {
            val stack = ArrayDeque<Pair<SharedSubtaskItem, Int>>()
            stack.addLast(root to 1)
            while (stack.isNotEmpty()) {
                val (cur, depth) = stack.removeLast()
                if (!visited.add(cur.key)) continue
                repeat(depth) { sb.append("  ") }
                sb.append("- [").append(if (cur.done) "x" else " ").append("] ").append(cur.title)
                priorityLabelOrNull(cur.priority)?.let { sb.append(" [").append(it).append(']') }
                sb.append('\n')
                val kids = childrenMap[cur.key].orEmpty()
                for (i in kids.indices.reversed()) {
                    if (kids[i].key !in visited) stack.addLast(kids[i] to (depth + 1))
                }
            }
        }

        childrenMap[null].orEmpty().forEach(::walk)
        subtasks.forEach { if (it.key !in visited) walk(it) }
    }

    // ------------------------------------------------------------------
    // 预览摘要 & 事务入库
    // ------------------------------------------------------------------

    fun inspect(bundle: ProjectShareBundle): SharePreviewSummary {
        var subtaskCount = 0
        var scheduledCount = 0
        var maxDepth = 0
        var hasCompleted = false
        var hasReminders = false
        var earliestDue: Long? = null
        var latestDue: Long? = null

        for (task in bundle.tasks) {
            if (task.done || task.execStatus == ProjectMath.TaskExecStatus.DONE) hasCompleted = true
            if (task.reminderMinutes.isNotEmpty()) hasReminders = true
            if (task.dueMillis != null || task.dayOffset != null) {
                scheduledCount++
                task.dueMillis?.let { due ->
                    earliestDue = if (earliestDue == null) due else minOf(earliestDue, due)
                    latestDue = if (latestDue == null) due else maxOf(latestDue, due)
                }
            }
            subtaskCount += task.subtasks.size
            if (task.subtasks.any { it.done }) hasCompleted = true
            maxDepth = max(maxDepth, computeMaxSubtaskDepth(task.subtasks))
        }

        return SharePreviewSummary(
            projectTitle = bundle.project.title,
            taskCount = bundle.tasks.size,
            subtaskCount = subtaskCount,
            scheduledTaskCount = scheduledCount,
            unscheduledTaskCount = bundle.tasks.size - scheduledCount,
            maxSubtaskDepth = maxDepth,
            hasCompletedItems = hasCompleted,
            hasReminders = hasReminders,
            earliestDueMillis = earliestDue,
            latestDueMillis = latestDue,
        )
    }

    private fun computeMaxSubtaskDepth(subtasks: List<SharedSubtaskItem>): Int {
        if (subtasks.isEmpty()) return 0
        val byKey = subtasks.associateBy { it.key }
        val childrenMap = HashMap<String?, MutableList<SharedSubtaskItem>>()
        for (s in subtasks) {
            val pKey = s.parentKey?.takeIf { it in byKey && it != s.key }
            childrenMap.getOrPut(pKey) { ArrayList() }.add(s)
        }
        val visited = HashSet<String>(subtasks.size * 2)
        var maxDepth = 1

        fun walk(root: SharedSubtaskItem) {
            val stack = ArrayDeque<Pair<SharedSubtaskItem, Int>>()
            stack.addLast(root to 1)
            while (stack.isNotEmpty()) {
                val (cur, depth) = stack.removeLast()
                if (!visited.add(cur.key)) continue
                if (depth > maxDepth) maxDepth = depth
                val kids = childrenMap[cur.key].orEmpty()
                for (i in kids.indices.reversed()) {
                    if (kids[i].key !in visited) stack.addLast(kids[i] to (depth + 1))
                }
            }
        }

        childrenMap[null].orEmpty().forEach(::walk)
        subtasks.forEach { if (it.key !in visited) walk(it) }
        return maxDepth
    }

    /**
     * 单事务导入分享包：全量生成全新 UUID 与本地 `_id`。
     * 目标项目不存在或已软删时返回 `null`。
     */
    fun importIntoDb(
        db: Db,
        bundle: ProjectShareBundle,
        options: ImportOptions,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        nowMillis: Long = System.currentTimeMillis(),
    ): ImportResult? {
        val anchorDate = parseYmdOrNull(bundle.project.anchorDateYmd) ?: options.baseDate
        var result: ImportResult? = null

        db.yiqi.transaction {
            val targetProjectId: Long
            val createdProject: Boolean
            var nextTaskSort: Long

            when (val target = options.target) {
                is ImportTarget.NewProject -> {
                    val cleanTitle = target.title.trim().ifEmpty { bundle.project.title.trim() }
                    if (cleanTitle.isEmpty()) return@transaction
                    val targetDate = resolveTargetDate(bundle.project, options, anchorDate)
                    val projectSort = (db.yiqi.projectsQueries.maxProjectSort().executeAsOneOrNull()?.MAX ?: 0L) + 1L
                    val projectUuid = randomUuid()
                    db.yiqi.projectsQueries.insertProject(
                        title = cleanTitle,
                        description = target.description.trim(),
                        color = target.color,
                        icon = target.icon,
                        target_date = targetDate,
                        status = ProjectMath.ProjectStatus.ACTIVE,
                        pin = 0L,
                        sort = projectSort,
                        created = nowMillis,
                        uuid = projectUuid,
                        updated_at = nowMillis,
                    )
                    targetProjectId = db.yiqi.projectsQueries.selectProjectIdByUuid(projectUuid).executeAsOne()
                    val normalizedView = ProjectMath.ProjectView.normalize(bundle.project.defaultView)
                    if (normalizedView != ProjectMath.ProjectView.LIST) {
                        db.yiqi.projectsQueries.setProjectDefaultView(normalizedView, nowMillis, targetProjectId)
                    }
                    createdProject = true
                    nextTaskSort = 1L
                }
                is ImportTarget.ExistingProject -> {
                    val existing = db.yiqi.projectsQueries.selectProjectById(target.projectId).executeAsOneOrNull()
                    if (existing == null || existing.deleted != 0L) return@transaction
                    targetProjectId = existing._id
                    createdProject = false
                    nextTaskSort = (db.yiqi.tasksQueries.selectMaxSortInProject(targetProjectId).executeAsOneOrNull()?.MAX ?: 0L) + 1L
                }
            }

            var importedTasks = 0
            var importedSubtasks = 0
            var importedReminders = 0

            for (task in bundle.tasks.sortedBy { it.sort }) {
                val cleanTaskTitle = task.title.trim()
                if (cleanTaskTitle.isEmpty()) continue
                val (due, end) = resolveTaskSchedule(task, options.dateStrategy, anchorDate, options.baseDate, zone)
                val taskUuid = randomUuid()
                db.yiqi.tasksQueries.insertProjectTask(
                    title = cleanTaskTitle,
                    note = task.note,
                    priority = task.priority,
                    created = nowMillis,
                    due = due,
                    end = end,
                    project_id = targetProjectId,
                    sort = nextTaskSort++,
                    uuid = taskUuid,
                    updated_at = nowMillis,
                )
                val taskId = db.yiqi.tasksQueries.selectTaskIdByUuid(taskUuid).executeAsOne()
                importedTasks++

                val isDone = !options.resetCompletion && (task.done || task.execStatus == ProjectMath.TaskExecStatus.DONE)
                val resolvedExecStatus = when {
                    options.resetCompletion -> ProjectMath.TaskExecStatus.TODO
                    isDone -> ProjectMath.TaskExecStatus.DONE
                    task.execStatus in ProjectMath.TaskExecStatus.TODO..ProjectMath.TaskExecStatus.WAITING -> task.execStatus
                    else -> ProjectMath.TaskExecStatus.TODO
                }
                if (isDone || resolvedExecStatus != ProjectMath.TaskExecStatus.TODO) {
                    db.yiqi.tasksQueries.setTaskExecStatus(
                        exec_status = resolvedExecStatus,
                        done = if (isDone) 1L else 0L,
                        completed = if (isDone) nowMillis else null,
                        updated_at = nowMillis,
                        _id = taskId,
                    )
                }

                if (options.copyReminders && due != null && task.reminderMinutes.isNotEmpty()) {
                    for (minutes in task.reminderMinutes.distinct().sorted()) {
                        db.yiqi.remindersQueries.insertReminderFull(
                            task = taskId,
                            minutes = minutes.toLong(),
                            snooze = null,
                            deleted = 0L,
                            uuid = randomUuid(),
                            updated_at = nowMillis,
                        )
                        importedReminders++
                    }
                }

                importedSubtasks += insertSharedSubtasks(
                    db = db,
                    taskId = taskId,
                    subtasks = task.subtasks,
                    resetCompletion = options.resetCompletion,
                    nowMillis = nowMillis,
                )
            }

            result = ImportResult(
                projectId = targetProjectId,
                createdProject = createdProject,
                importedTasks = importedTasks,
                importedSubtasks = importedSubtasks,
                importedReminders = importedReminders,
            )
        }
        return result
    }

    private fun insertSharedSubtasks(
        db: Db,
        taskId: Long,
        subtasks: List<SharedSubtaskItem>,
        resetCompletion: Boolean,
        nowMillis: Long,
    ): Int {
        if (subtasks.isEmpty()) return 0
        val byKey = subtasks.associateBy { it.key }
        val childrenMap = HashMap<String?, MutableList<SharedSubtaskItem>>()
        for (s in subtasks) {
            val pKey = s.parentKey?.takeIf { it in byKey && it != s.key }
            childrenMap.getOrPut(pKey) { ArrayList() }.add(s)
        }
        val visited = HashSet<String>(subtasks.size * 2)
        val newIdByKey = HashMap<String, Long>(subtasks.size * 2)
        var inserted = 0

        fun insertFrom(root: SharedSubtaskItem) {
            val stack = ArrayDeque<Pair<SharedSubtaskItem, Long?>>()
            stack.addLast(root to null)
            while (stack.isNotEmpty()) {
                val (cur, parentId) = stack.removeLast()
                if (!visited.add(cur.key)) continue
                val cleanTitle = cur.title.trim()
                if (cleanTitle.isEmpty()) continue
                val uuid = randomUuid()
                db.yiqi.subsQueries.insertSubTree(
                    task = taskId,
                    parent_id = parentId,
                    title = cleanTitle,
                    done = if (!resetCompletion && cur.done) 1L else 0L,
                    priority = cur.priority,
                    sort = cur.sort,
                    deleted = 0L,
                    uuid = uuid,
                    updated_at = nowMillis,
                )
                val newId = db.yiqi.subsQueries.selectSubIdByUuid(uuid).executeAsOne()
                newIdByKey[cur.key] = newId
                inserted++
                val kids = childrenMap[cur.key].orEmpty()
                for (i in kids.indices.reversed()) {
                    val kid = kids[i]
                    if (kid.key !in visited) {
                        stack.addLast(kid to newId)
                    }
                }
            }
        }

        childrenMap[null].orEmpty().forEach(::insertFrom)
        subtasks.forEach { if (it.key !in visited) insertFrom(it) }
        return inserted
    }

    private fun resolveTargetDate(
        meta: SharedProjectMeta,
        options: ImportOptions,
        anchorDate: LocalDate,
    ): Long? = when (options.dateStrategy) {
        ImportDateStrategy.KEEP_ORIGINAL -> meta.targetDateYmd?.takeIf { it > 0L }
        ImportDateStrategy.SHIFT_TO_BASE_DATE -> parseYmdOrNull(meta.targetDateYmd)?.let { orig ->
            val offset = (orig.toEpochDays() - anchorDate.toEpochDays()).toInt()
            ymdOf(options.baseDate.plus(DatePeriod(days = offset)))
        }
        ImportDateStrategy.CLEAR_TO_UNSCHEDULED -> null
    }

    private fun resolveTaskSchedule(
        task: SharedTaskItem,
        strategy: ImportDateStrategy,
        anchorDate: LocalDate,
        baseDate: LocalDate,
        zone: TimeZone,
    ): Pair<Long?, Long?> = when (strategy) {
        ImportDateStrategy.CLEAR_TO_UNSCHEDULED -> null to null
        ImportDateStrategy.KEEP_ORIGINAL -> {
            if (task.dueMillis != null) {
                task.dueMillis to task.endMillis?.takeIf { it > task.dueMillis }
            } else if (task.dayOffset != null) {
                buildScheduleFromOffset(anchorDate, task.dayOffset, task.startHour, task.startMinute, task.durationMinutes, zone)
            } else {
                null to null
            }
        }
        ImportDateStrategy.SHIFT_TO_BASE_DATE -> {
            val offset = task.dayOffset ?: task.dueMillis?.let { due ->
                val dueDate = TaskTime.localDateOf(due, zone)
                (dueDate.toEpochDays() - anchorDate.toEpochDays()).toInt()
            }
            if (offset == null) {
                null to null
            } else {
                val origLocal = task.dueMillis?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(zone) }
                val hour = task.startHour ?: origLocal?.hour ?: 9
                val minute = task.startMinute ?: origLocal?.minute ?: 0
                val dur = task.durationMinutes ?: if (task.dueMillis != null && task.endMillis != null && task.endMillis > task.dueMillis) {
                    ((task.endMillis - task.dueMillis + 59_999L) / 60_000L).toInt().takeIf { it > 0 }
                } else null
                buildScheduleFromOffset(baseDate, offset, hour, minute, dur, zone)
            }
        }
    }

    private fun buildScheduleFromOffset(
        originDate: LocalDate,
        dayOffset: Int,
        startHour: Int?,
        startMinute: Int?,
        durationMinutes: Int?,
        zone: TimeZone,
    ): Pair<Long, Long?> {
        val date = originDate.plus(DatePeriod(days = dayOffset))
        val hour = (startHour ?: 9).coerceIn(0, 23)
        val minute = (startMinute ?: 0).coerceIn(0, 59)
        val due = date.atTime(hour, minute).toInstant(zone).toEpochMilliseconds()
        val end = durationMinutes?.takeIf { it > 0 }?.let { due + it * 60_000L }
        return due to end
    }

    fun suggestedFileName(projectTitle: String): String {
        val cleaned = projectTitle.trim()
            .replace(INVALID_FILE_CHARS, "_")
            .trim('.', ' ', '_')
            .take(48)
            .ifEmpty { "yiqi-project" }
        return "$cleaned.$FILE_EXTENSION"
    }

    private fun priorityLabelOrNull(priority: Long): String? = when (priority) {
        3L -> "高"
        2L -> "中"
        else -> null
    }

    private fun ymdOf(date: LocalDate): Long =
        date.year * 10000L + date.month.number * 100L + date.day

    private fun parseYmdOrNull(raw: Long?): LocalDate? {
        if (raw == null || raw <= 0L) return null
        val year = (raw / 10000L).toInt()
        val month = ((raw % 10000L) / 100L).toInt()
        val day = (raw % 100L).toInt()
        return runCatching { LocalDate(year, month, day) }.getOrNull()
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putNullableLong(key: String, value: Long?) {
        if (value == null) put(key, JsonNull) else put(key, value)
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putNullableInt(key: String, value: Int?) {
        if (value == null) put(key, JsonNull) else put(key, value)
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putNullableString(key: String, value: String?) {
        if (value == null) put(key, JsonNull) else put(key, value)
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.longOrNull(key: String): Long? =
        (this[key] as? JsonPrimitive)?.longOrNull

    private fun JsonObject.intOrNull(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.booleanOrNull(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull
}
