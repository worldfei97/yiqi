package io.github.wufei.yiqi.notes

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Tasks
import java.io.File

/**
 * 记事排序、Markdown 导出、无引用媒体清理、任务清日期与三域全局搜索的共享工具（桌面与安卓共用同一口径）。
 */
object NoteUtils {

    const val SORT_UPDATED = "updated"
    const val SORT_CREATED = "created"
    const val SORT_TITLE = "title"

    /** 跨「想法（无日期待办 + 未归类记事）/ 待办 / 记事」全局搜索分组结果。 */
    data class GlobalSearchResult(
        val ideaTasks: List<Tasks>,
        val ideaNotes: List<Notes>,
        val tasks: List<Tasks>,
        val notes: List<Notes>,
    ) {
        val totalIdeas: Int get() = ideaTasks.size + ideaNotes.size
        val isEmpty: Boolean get() = totalIdeas == 0 && tasks.isEmpty() && notes.isEmpty()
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
     * 先在数据库删除附件行后再调用本方法，避免误删被其他记事共享引用的同名文件。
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
    fun clearTaskSchedule(db: Db, taskId: Long, nowMillis: Long) {
        db.yiqi.transaction {
            db.yiqi.tasksQueries.setTaskDue(null, null, nowMillis, taskId)
            db.yiqi.remindersQueries.deleteForTask(taskId)
        }
    }

    /**
     * 三域全局搜索（与桌面端 GlobalSearchDialog 分组口径严格一致）：
     * - 想法：未完成且无日期的待办 `tasks(deleted=0, done=0, due=null)` + 未归类想法 `notes(deleted=0, list_id=null)`；
     * - 待办：有日期或已完成的待办 `tasks(deleted=0, due!=null || done!=0)`；
     * - 记事：已归清单的记事 `notes(deleted=0, list_id!=null)`，Markdown 正文按纯文本检索。
     */
    fun searchAcrossDomains(db: Db, rawQuery: String, limitPerGroup: Int = 25): GlobalSearchResult {
        val q = rawQuery.trim()
        if (q.isEmpty()) {
            return GlobalSearchResult(emptyList(), emptyList(), emptyList(), emptyList())
        }
        val allTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L }
        val allNotes = db.yiqi.notesQueries.selectAllNotes().executeAsList().filter { it.deleted == 0L }

        val ideaTasks = allTasks
            .filter { it.due == null && it.done == 0L && (it.title.contains(q, true) || it.note.contains(q, true)) }
            .sortedByDescending { it.created }
            .take(limitPerGroup)

        val ideaNotes = allNotes
            .filter { it.list_id == null && (it.title.contains(q, true) || it.body.contains(q, true)) }
            .sortedByDescending { it.created }
            .take(limitPerGroup)

        val tasks = allTasks
            .filter { (it.due != null || it.done != 0L) && (it.title.contains(q, true) || it.note.contains(q, true)) }
            .sortedWith(compareBy<Tasks> { it.done != 0L }.thenBy { it.due == null }.thenByDescending { it.due ?: 0L })
            .take(limitPerGroup)

        val notes = sortNotes(
            allNotes.filter { n ->
                if (n.list_id == null) return@filter false
                val searchableBody = if (n.body_format == Markdown.FORMAT) Markdown.plainText(n.body) else n.body
                n.title.contains(q, true) || searchableBody.contains(q, true)
            },
            SORT_UPDATED,
        ).take(limitPerGroup)

        return GlobalSearchResult(
            ideaTasks = ideaTasks,
            ideaNotes = ideaNotes,
            tasks = tasks,
            notes = notes,
        )
    }
}
