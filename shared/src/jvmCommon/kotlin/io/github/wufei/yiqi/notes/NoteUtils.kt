package io.github.wufei.yiqi.notes

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Habits
import io.github.wufei.yiqi.db.Ideas
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Tasks
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * 记事排序、Markdown 导出、无引用媒体清理、SHA-256 指纹与四域全局搜索的共享工具（桌面与安卓共用同一口径）。
 */
object NoteUtils {

    const val SORT_UPDATED = "updated"
    const val SORT_CREATED = "created"
    const val SORT_TITLE = "title"

    /** 跨「想法 / 待办 / 习惯 / 记事」四域全局搜索分组结果（含项目直达；兼容保留遗留 `ideaTasks` / `ideaNotes`）。 */
    data class GlobalSearchResult(
        val ideas: List<Ideas> = emptyList(),
        val tasks: List<Tasks> = emptyList(),
        val habits: List<Habits> = emptyList(),
        val notes: List<Notes> = emptyList(),
        val projects: List<Projects> = emptyList(),
        @Deprecated("Legacy Plan-A compatibility field; will be removed after M2/M3 UI migration")
        val ideaTasks: List<Tasks> = emptyList(),
        @Deprecated("Legacy Plan-A compatibility field; will be removed after M2/M3 UI migration")
        val ideaNotes: List<Notes> = emptyList(),
    ) {
        val totalIdeas: Int get() = ideas.size + ideaTasks.size + ideaNotes.size
        val isEmpty: Boolean
            get() = totalIdeas == 0 && tasks.isEmpty() && habits.isEmpty() && notes.isEmpty() && projects.isEmpty()
    }

    /** 计算字节数组的 lowercase 64 位十六进制 SHA-256 摘要。 */
    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return toHexLower(digest)
    }

    /** 流式计算输入流的 lowercase 64 位十六进制 SHA-256 摘要（64 KB 缓冲区）。 */
    fun sha256(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            md.update(buf, 0, read)
        }
        return toHexLower(md.digest())
    }

    /** 流式计算文件的 lowercase 64 位十六进制 SHA-256 摘要。 */
    fun sha256(file: File): String = file.inputStream().use { sha256(it) }

    private fun toHexLower(bytes: ByteArray): String {
        val hex = "0123456789abcdef"
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val b = bytes[i].toInt() and 0xFF
            out[i * 2] = hex[b ushr 4]
            out[i * 2 + 1] = hex[b and 0x0F]
        }
        return String(out)
    }

    /** 按桌面一致口径对记事列表排序：置顶始终最前，其次按更新时间 / 创建时间 / 标题排序。 */
    fun sortNotes(notes: List<Notes>, sortMode: String): List<Notes> {
        val comparator = when (sortMode) {
            SORT_CREATED -> compareByDescending<Notes> { it.pin }
                .thenByDescending { it.created }
                .thenByDescending { it._id }
            SORT_TITLE -> compareByDescending<Notes> { it.pin }
                .thenBy { it.title.lowercase() }
                .thenByDescending { it.updated }
                .thenByDescending { it._id }
            else -> compareByDescending<Notes> { it.pin }
                .thenByDescending { it.updated }
                .thenByDescending { it._id }
        }
        return notes.sortedWith(comparator)
    }

    /** 拼装导出的标准 Markdown 文本（保留正文中的 `media/...` 相对引用）。 */
    fun buildMarkdownExportContent(title: String, body: String): String = buildString {
        if (title.isNotBlank()) {
            append("# ").append(title.trim())
            if (body.isNotBlank()) append("\n\n")
        }
        append(body)
    }

    /** 清理导出文件名中的非法路径字符并附加 `.md` 扩展名。 */
    fun sanitizeExportFileName(title: String): String {
        val clean = title.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").take(60)
        return (clean.ifBlank { "记事" }) + ".md"
    }

    /**
     * 安全清理 media 目录下已无任何附件记录引用的磁盘文件，返回实际删除的文件数。
     * 先在数据库删除附件行后再调用本方法，避免误删被其他记事/想法共享引用的同名文件。
     */
    fun deleteUnusedMediaFiles(db: Db, mediaDir: File, candidatePaths: Collection<String>): Int {
        if (candidatePaths.isEmpty()) return 0
        val stillReferenced = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
            .mapTo(HashSet()) { it.path }
        var deleted = 0
        candidatePaths.distinct().forEach { rel ->
            if (rel.isNotBlank() && rel !in stillReferenced) {
                val f = File(mediaDir, rel)
                if (f.isFile && runCatching { f.delete() }.getOrDefault(false)) {
                    deleted++
                }
            }
        }
        return deleted
    }

    /** 清除待办排期（清空 due 与 end 并移除残留提醒行），使未完成待办回流「想法」域。 */
    @Deprecated("Use IdeaActions.returnTaskToIdea(db, taskId, nowMillis) after M2/M3 UI migration")
    fun clearTaskSchedule(db: Db, taskId: Long, nowMillis: Long) {
        db.yiqi.transaction {
            db.yiqi.tasksQueries.setTaskDue(null, null, nowMillis, taskId)
            db.yiqi.remindersQueries.deleteForTask(taskId)
        }
    }

    /**
     * 四域全局搜索：
     * - 想法：`ideas(deleted=0)` 按创建时间倒序（兼容保留未迁移的 `ideaTasks` / `ideaNotes`）；
     * - 待办：`tasks(deleted=0, due!=null || done!=0 || project_id!=null)`，并匹配名下未删子任务标题；
     * - 项目：`projects(deleted=0)` 匹配 `title` 或 `description`；
     * - 习惯：`habits(deleted=0)` 匹配 `title` 或 `description`；
     * - 记事：`notes(deleted=0, list_id!=null)`，Markdown 正文按纯文本检索。
     */
    fun searchAcrossDomains(db: Db, rawQuery: String, limitPerGroup: Int = 25): GlobalSearchResult {
        val q = rawQuery.trim()
        if (q.isEmpty()) {
            return GlobalSearchResult()
        }
        val allIdeas = db.yiqi.ideasQueries.selectAliveIdeas().executeAsList()
        val allTasks = db.yiqi.tasksQueries.selectAliveTasks().executeAsList()
        val allHabits = db.yiqi.habitsQueries.selectAliveHabits().executeAsList()
        val allNotes = db.yiqi.notesQueries.selectAliveNotes().executeAsList()
        val allProjects = db.yiqi.projectsQueries.selectAliveProjects().executeAsList()
        val allSubs = db.yiqi.subsQueries.selectAliveSubs().executeAsList()
        // 单趟扫描命中子任务，只记录命中的主任务 ID，避免 20k 子任务 groupBy 产生大量临时列表
        val matchedSubTaskIds = HashSet<Long>()
        for (sub in allSubs) {
            if (sub.title.contains(q, ignoreCase = true)) matchedSubTaskIds.add(sub.task)
        }

        val ideas = allIdeas
            .filter { it.content.contains(q, ignoreCase = true) }
            .take(limitPerGroup)

        val ideaTasks = allTasks
            .filter {
                it.due == null && it.done == 0L && it.project_id == null &&
                    (it.title.contains(q, true) || it.note.contains(q, true))
            }
            .sortedByDescending { it.created }
            .take(limitPerGroup)

        val ideaNotes = allNotes
            .filter { it.list_id == null && (it.title.contains(q, true) || it.body.contains(q, true)) }
            .sortedByDescending { it.created }
            .take(limitPerGroup)

        val tasks = allTasks
            .filter {
                (it.due != null || it.done != 0L || it.project_id != null) && (
                    it.title.contains(q, true) || it.note.contains(q, true) ||
                        it._id in matchedSubTaskIds
                    )
            }
            .sortedWith(compareBy<Tasks> { it.done != 0L }.thenBy { it.due == null }.thenByDescending { it.due ?: 0L })
            .take(limitPerGroup)

        val projects = allProjects
            .filter { it.title.contains(q, ignoreCase = true) || it.description.contains(q, ignoreCase = true) }
            .take(limitPerGroup)

        val habits = allHabits
            .filter { it.title.contains(q, ignoreCase = true) || it.description.contains(q, ignoreCase = true) }
            .take(limitPerGroup)

        val notes = sortNotes(
            allNotes.filter { n ->
                if (n.list_id == null) return@filter false
                if (n.title.contains(q, true)) return@filter true
                val searchableBody = if (n.body_format == Markdown.FORMAT) Markdown.plainText(n.body) else n.body
                searchableBody.contains(q, true)
            },
            SORT_UPDATED,
        ).take(limitPerGroup)

        return GlobalSearchResult(
            ideas = ideas,
            tasks = tasks,
            habits = habits,
            notes = notes,
            projects = projects,
            ideaTasks = ideaTasks,
            ideaNotes = ideaNotes,
        )
    }
}
