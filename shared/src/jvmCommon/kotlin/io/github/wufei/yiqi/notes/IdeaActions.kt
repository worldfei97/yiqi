package io.github.wufei.yiqi.notes

import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Tasks
import java.util.UUID

/**
 * 方案 A（「想法」= 无日期待办）的核心跨模型读写与转换逻辑：
 * 统一承载 `tasks(due=null, done=0)` 与遗留/带附件的 `notes(list_id=null)`，
 * 保证完成打勾、一键排期、优先级设置与转入 Markdown 记事的事务一致性。
 */
object IdeaActions {

    /** 统计顶部「想法」徽标总数：未完成无日期待办 + 未归类想法。 */
    fun countUnifiedIdeas(db: Db): Int {
        val noDateTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            .count { it.deleted == 0L && it.done == 0L && it.due == null }
        val unfiledIdeas = db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .count { it.deleted == 0L && it.list_id == null }
        return noDateTasks + unfiledIdeas
    }

    /** 将待办备注与子任务列表拼装为标准 Markdown 正文（子任务转为 `- [ ]` / `- [x]`）。 */
    fun taskToMarkdownNoteBody(note: String, subs: List<Pair<String, Boolean>>): String {
        val cleanNote = note.trim()
        val checklist = subs
            .mapNotNull { (title, done) ->
                val t = title.trim()
                if (t.isEmpty()) null else if (done) "- [x] $t" else "- [ ] $t"
            }
            .joinToString("\n")
        return when {
            cleanNote.isEmpty() -> checklist
            checklist.isEmpty() -> cleanNote
            else -> "$cleanNote\n\n$checklist"
        }
    }

    /** 快速新建想法（纯文本直接落为无日期待办；若带附件则写入 `notes(list_id=null)` 并关联附件）。 */
    fun createQuickIdea(
        db: Db,
        rawText: String,
        attachments: List<Triple<String, String, Long>>,
        nowMillis: Long,
        uuid: String = UUID.randomUUID().toString(),
    ): Long? {
        val text = rawText.trim()
        if (text.isEmpty() && attachments.isEmpty()) return null
        return if (attachments.isEmpty()) {
            val (title, noteBody) = MarkdownEditorLogic.splitIdeaToMarkdownNote(text, "")
            var newTaskId = -1L
            db.yiqi.transaction {
                db.yiqi.tasksQueries.insertOneOff(title, noteBody, 0L, 0L, nowMillis, null, null, null, uuid, nowMillis)
                newTaskId = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
            }
            newTaskId
        } else {
            var newNoteId = -1L
            db.yiqi.transaction {
                db.yiqi.notesQueries.insertNote(null, text, "", null, nowMillis, nowMillis, uuid, nowMillis)
                newNoteId = db.yiqi.notesQueries.selectNoteIdByUuid(uuid).executeAsOne()
                attachments.forEachIndexed { idx, (path, mime, size) ->
                    db.yiqi.attachmentsQueries.insertAttachment(newNoteId, path, mime, size, 0L, idx.toLong())
                }
            }
            newNoteId
        }
    }

    /**
     * 检查记事型想法是否允许转换为待办：`tasks` 表不承载附件，
     * 只要 `attachments` 表中仍存在关联该记事的记录就必须拒绝转换，防止软删原记事导致附件变孤儿。
     */
    fun canConvertNoteToTask(db: Db, noteId: Long): Boolean =
        db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList().isEmpty()

    /** 勾选完成无日期待办：标记为已完成，移入「待办 → 已完成」。 */
    fun completeNoDateTask(db: Db, taskId: Long, nowMillis: Long) {
        db.yiqi.tasksQueries.markCompleted(nowMillis, nowMillis, taskId)
    }

    /**
     * 勾选完成 `notes(list_id=null)` 想法：在事务内创建已完成待办并软删原想法记录。
     * 若原想法存在任意附件（如语音/图片/文件），拒绝转换并返回 `null`（不新建待办、不软删记事、不改数据）。
     */
    fun completeIdeaNoteAsTask(
        db: Db,
        idea: Notes,
        nowMillis: Long,
        uuid: String = UUID.randomUUID().toString(),
    ): Long? {
        if (!canConvertNoteToTask(db, idea._id)) return null
        val (title, noteBody) = MarkdownEditorLogic.splitIdeaToMarkdownNote(idea.title, idea.body)
        val effectiveTitle = title.ifBlank { "（无标题想法）" }
        var taskId = -1L
        db.yiqi.transaction {
            db.yiqi.tasksQueries.insertOneOff(effectiveTitle, noteBody, 0L, 0L, idea.created, null, null, null, uuid, nowMillis)
            taskId = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
            db.yiqi.tasksQueries.markCompleted(nowMillis, nowMillis, taskId)
            db.yiqi.notesQueries.softDeleteNote(nowMillis, nowMillis, idea._id)
        }
        return taskId
    }

    /** 给无日期待办一键排期（设为指定日期时间，并补默认准时提醒 0 分钟）。 */
    fun scheduleNoDateTask(db: Db, taskId: Long, dueMillis: Long, nowMillis: Long) {
        db.yiqi.transaction {
            db.yiqi.tasksQueries.setTaskDue(dueMillis, null, nowMillis, taskId)
            if (Reminds.load(db, taskId).isEmpty()) {
                Reminds.replace(db, taskId, listOf(0))
            }
        }
    }

    /**
     * 给 `notes(list_id=null)` 想法一键排期：事务内转为带日期与准时提醒的待办，并软删原想法。
     * 若原想法存在任意附件，拒绝转换并返回 `null`（不新建待办、不软删记事、不写提醒）。
     */
    fun scheduleIdeaNoteToTask(
        db: Db,
        idea: Notes,
        dueMillis: Long,
        nowMillis: Long,
        priority: Long = 0L,
        uuid: String = UUID.randomUUID().toString(),
    ): Long? {
        if (!canConvertNoteToTask(db, idea._id)) return null
        val (title, noteBody) = MarkdownEditorLogic.splitIdeaToMarkdownNote(idea.title, idea.body)
        val effectiveTitle = title.ifBlank { "（无标题想法）" }
        var taskId = -1L
        db.yiqi.transaction {
            db.yiqi.tasksQueries.insertOneOff(effectiveTitle, noteBody, priority, 0L, idea.created, dueMillis, null, null, uuid, nowMillis)
            taskId = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
            Reminds.replace(db, taskId, listOf(0))
            db.yiqi.notesQueries.softDeleteNote(nowMillis, nowMillis, idea._id)
        }
        return taskId
    }

    /**
     * 将 `notes(list_id=null)` 想法转为无日期待办并设置优先级。
     * 若原想法存在任意附件，拒绝转换并返回 `null`（不新建待办、不软删记事）。
     */
    fun promoteIdeaNotePriority(
        db: Db,
        idea: Notes,
        priority: Long,
        nowMillis: Long,
        uuid: String = UUID.randomUUID().toString(),
    ): Long? {
        if (!canConvertNoteToTask(db, idea._id)) return null
        val (title, noteBody) = MarkdownEditorLogic.splitIdeaToMarkdownNote(idea.title, idea.body)
        val effectiveTitle = title.ifBlank { "（无标题想法）" }
        var taskId = -1L
        db.yiqi.transaction {
            db.yiqi.tasksQueries.insertOneOff(effectiveTitle, noteBody, priority, 0L, idea.created, null, null, null, uuid, nowMillis)
            taskId = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
            db.yiqi.notesQueries.softDeleteNote(nowMillis, nowMillis, idea._id)
        }
        return taskId
    }

    /** 将无日期待办归入指定记事清单：标题为 task.title，正文整合 note 与 subs（转 Markdown 清单），并软删原待办。 */
    fun archiveTaskToNote(
        db: Db,
        task: Tasks,
        targetListId: Long,
        nowMillis: Long,
        uuid: String = UUID.randomUUID().toString(),
    ): Long {
        val subs = db.yiqi.subsQueries.selectForTask(task._id).executeAsList().map { it.title to (it.done != 0L) }
        val body = taskToMarkdownNoteBody(task.note, subs)
        var noteId = -1L
        db.yiqi.transaction {
            db.yiqi.notesQueries.insertNote(targetListId, task.title.trim(), body, null, task.created, nowMillis, uuid, nowMillis)
            noteId = db.yiqi.notesQueries.selectNoteIdByUuid(uuid).executeAsOne()
            db.yiqi.notesQueries.setNoteFormat(Markdown.FORMAT, nowMillis, noteId)
            db.yiqi.tasksQueries.softDeleteTask(nowMillis, nowMillis, task._id)
        }
        return noteId
    }

    /** 将 `notes(list_id=null)` 想法归入指定记事清单：首行标题 + 其余 Markdown 正文，保留全部附件。 */
    fun archiveIdeaNoteToNote(
        db: Db,
        idea: Notes,
        targetListId: Long,
        nowMillis: Long,
    ) {
        val (newTitle, newBody) = MarkdownEditorLogic.splitIdeaToMarkdownNote(idea.title, idea.body)
        db.yiqi.transaction {
            db.yiqi.notesQueries.updateNote(newTitle, newBody, nowMillis, nowMillis, idea._id)
            db.yiqi.notesQueries.setNoteFormat(Markdown.FORMAT, nowMillis, idea._id)
            db.yiqi.notesQueries.setNoteList(targetListId, nowMillis, idea._id)
        }
    }
}
