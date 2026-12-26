package io.github.wufei.yiqi.notes

import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Tasks
import java.util.UUID

/**
 * 「想法」域（独立 `ideas` 表 + `attachments.idea`）核心读写与三向转化引擎，
 * 同时保留 M1 期间供未迁移的双端 UI 与旧测试使用的 `@Deprecated` 方案 A 桥接方法。
 */
object IdeaActions {

    data class IdeaAttachmentInput(
        val path: String,
        val mime: String,
        val size: Long,
        val duration: Long = 0L,
        val sha256: String = "",
    )

    // region v1.0 四域模型 `ideas` 表 API

    fun countIdeas(db: Db): Int =
        db.yiqi.ideasQueries.countAliveIdeas().executeAsOne().toInt()

    fun createIdea(
        db: Db,
        content: String,
        attachments: List<IdeaAttachmentInput> = emptyList(),
        nowMillis: Long,
        uuid: String = UUID.randomUUID().toString(),
    ): Long? {
        val text = content.trim()
        if (text.isEmpty() && attachments.isEmpty()) return null
        var ideaId = -1L
        db.yiqi.transaction {
            db.yiqi.ideasQueries.insertIdea(text, nowMillis, uuid, nowMillis)
            ideaId = db.yiqi.ideasQueries.selectIdeaIdByUuid(uuid).executeAsOne()
            attachments.forEachIndexed { idx, att ->
                db.yiqi.attachmentsQueries.insertIdeaAttachment(
                    idea = ideaId,
                    path = att.path,
                    mime = att.mime,
                    size = att.size,
                    duration = att.duration,
                    sort = idx.toLong(),
                    sha256 = att.sha256,
                    uuid = UUID.randomUUID().toString(),
                    updated_at = nowMillis,
                )
            }
        }
        return ideaId
    }

    fun updateIdea(db: Db, ideaId: Long, content: String, nowMillis: Long) {
        db.yiqi.ideasQueries.updateIdea(content.trim(), nowMillis, ideaId)
    }

    fun softDeleteIdea(db: Db, ideaId: Long, nowMillis: Long) {
        db.yiqi.ideasQueries.softDeleteIdea(nowMillis, nowMillis, ideaId)
    }

    fun restoreIdea(db: Db, ideaId: Long, nowMillis: Long) {
        db.yiqi.ideasQueries.restoreIdea(nowMillis, ideaId)
    }

    fun canConvertIdeaToTask(db: Db, ideaId: Long): Boolean =
        db.yiqi.attachmentsQueries.selectForIdea(ideaId).executeAsList().isEmpty()

    /**
     * 想法 → 待办（普通待办强制带日期 `dueMillis`；项目主任务 [projectId] != null 时允许 `dueMillis = null` 待排期）：
     * 默认若想法带有附件且 `allowDropAttachments = false`，拒绝转换并返回 `null`；
     * 若 `allowDropAttachments = true`，软删该想法的附件后转为待办。
     */
    fun convertIdeaToTask(
        db: Db,
        ideaId: Long,
        dueMillis: Long?,
        endMillis: Long? = null,
        priority: Long = 0L,
        reminders: List<Int> = listOf(0),
        allowDropAttachments: Boolean = false,
        nowMillis: Long,
        projectId: Long? = null,
        taskUuid: String = UUID.randomUUID().toString(),
    ): Long? {
        val idea = db.yiqi.ideasQueries.selectIdeaById(ideaId).executeAsOneOrNull() ?: return null
        if (idea.deleted != 0L) return null
        val activeAttachments = db.yiqi.attachmentsQueries.selectForIdea(ideaId).executeAsList()
        if (activeAttachments.isNotEmpty() && !allowDropAttachments) return null
        // 普通待办（无项目归属）维持 due 必填口径
        if (projectId == null && dueMillis == null) return null

        val (splitTitle, splitBody) = MarkdownEditorLogic.splitIdeaToMarkdownNote(idea.content, "")
        val effectiveTitle = splitTitle.ifBlank { "（无标题想法）" }
        val validEnd = if (dueMillis != null) endMillis?.takeIf { it > dueMillis } else null

        var taskId = -1L
        db.yiqi.transaction {
            if (activeAttachments.isNotEmpty() && allowDropAttachments) {
                db.yiqi.attachmentsQueries.dropForIdea(nowMillis, nowMillis, ideaId)
            }
            if (projectId == null) {
                db.yiqi.tasksQueries.insertOneOff(
                    title = effectiveTitle,
                    note = splitBody,
                    priority = priority,
                    private_ = 0L,
                    created = idea.created,
                    due = dueMillis,
                    end = validEnd,
                    list_id = null,
                    uuid = taskUuid,
                    updated_at = nowMillis,
                )
            } else {
                val sort = (db.yiqi.tasksQueries.selectMaxSortInProject(projectId).executeAsOneOrNull()?.MAX ?: 0L) + 1L
                db.yiqi.tasksQueries.insertProjectTask(
                    title = effectiveTitle,
                    note = splitBody,
                    priority = priority,
                    created = idea.created,
                    due = dueMillis,
                    end = validEnd,
                    project_id = projectId,
                    sort = sort,
                    uuid = taskUuid,
                    updated_at = nowMillis,
                )
            }
            taskId = db.yiqi.tasksQueries.selectTaskIdByUuid(taskUuid).executeAsOne()
            if (dueMillis != null && reminders.isNotEmpty()) {
                Reminds.replace(db, taskId, reminders, nowMillis)
            }
            db.yiqi.ideasQueries.softDeleteIdea(nowMillis, nowMillis, ideaId)
        }
        return taskId
    }

    /**
     * 想法 → 习惯：写入 `habits` 表并软删原想法。
     * 习惯域不承载多媒体附件：转换时一并软删该想法名下的附件行（与转待办 allowDropAttachments 同口径），
     * 避免附件记录悬挂在已软删想法上成为孤儿。
     */
    fun convertIdeaToHabit(
        db: Db,
        ideaId: Long,
        title: String? = null,
        description: String? = null,
        icon: Long = 0L,
        color: Long = 0xFF4778E8L,
        periodTag: Long = 0L,
        freqType: Long = 1L,
        freqValue: Long = 1L,
        targetCount: Long = 1L,
        unit: String = "次",
        remindTime: Long? = null,
        startDate: Long,
        nowMillis: Long,
        habitUuid: String = UUID.randomUUID().toString(),
    ): Long? {
        val idea = db.yiqi.ideasQueries.selectIdeaById(ideaId).executeAsOneOrNull() ?: return null
        if (idea.deleted != 0L) return null
        val (splitTitle, splitBody) = MarkdownEditorLogic.splitIdeaToMarkdownNote(idea.content, "")
        val effectiveTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: splitTitle.ifBlank { "新习惯" }
        val effectiveDesc = description ?: splitBody

        var habitId = -1L
        db.yiqi.transaction {
            db.yiqi.attachmentsQueries.dropForIdea(nowMillis, nowMillis, ideaId)
            db.yiqi.habitsQueries.insertHabit(
                title = effectiveTitle,
                description = effectiveDesc,
                icon = icon,
                color = color,
                period_tag = periodTag,
                freq_type = freqType,
                freq_value = freqValue,
                target_count = targetCount.coerceAtLeast(1L),
                unit = unit.ifBlank { "次" },
                remind_time = remindTime,
                start_date = startDate,
                archived = 0L,
                sort = 0L,
                created = idea.created,
                uuid = habitUuid,
                updated_at = nowMillis,
            )
            habitId = db.yiqi.habitsQueries.selectHabitIdByUuid(habitUuid).executeAsOne()
            db.yiqi.ideasQueries.softDeleteIdea(nowMillis, nowMillis, ideaId)
        }
        return habitId
    }

    /** 想法 → 归入记事：写入 Markdown 记事并把想法名下所有附件改挂至新记事，随后软删原想法。 */
    fun archiveIdeaToNote(
        db: Db,
        ideaId: Long,
        targetListId: Long,
        nowMillis: Long,
        noteUuid: String = UUID.randomUUID().toString(),
    ): Long? {
        val idea = db.yiqi.ideasQueries.selectIdeaById(ideaId).executeAsOneOrNull() ?: return null
        if (idea.deleted != 0L) return null
        val (splitTitle, splitBody) = MarkdownEditorLogic.splitIdeaToMarkdownNote(idea.content, "")

        var noteId = -1L
        db.yiqi.transaction {
            db.yiqi.notesQueries.insertNote(
                list_id = targetListId,
                title = splitTitle,
                body = splitBody,
                url = null,
                created = idea.created,
                updated = nowMillis,
                uuid = noteUuid,
                updated_at = nowMillis,
            )
            noteId = db.yiqi.notesQueries.selectNoteIdByUuid(noteUuid).executeAsOne()
            db.yiqi.notesQueries.setNoteFormat(Markdown.FORMAT, nowMillis, noteId)
            db.yiqi.attachmentsQueries.reassignIdeaToNote(noteId, nowMillis, ideaId)
            db.yiqi.ideasQueries.softDeleteIdea(nowMillis, nowMillis, ideaId)
        }
        return noteId
    }

    /** 批量归档：保留各条想法与附件的一对多关系，目标清单失效时不写入。 */
    fun archiveIdeas(db: Db, ids: Set<Long>, targetListId: Long, now: Long): Int {
        var count = 0
        db.yiqi.transaction {
            val valid = db.yiqi.listsQueries.selectAliveLists().executeAsList()
                .any { it._id == targetListId && it.default_kind == 2L }
            if (valid) ids.forEach { id ->
                if (archiveIdeaToNote(db, id, targetListId, now) != null) count++
            }
        }
        return count
    }

    /** 待办 → 退回想法：将待办标题、备注与未删子任务合并为想法，软删原待办及其子表。 */
    fun returnTaskToIdea(
        db: Db,
        taskId: Long,
        nowMillis: Long,
        ideaUuid: String = UUID.randomUUID().toString(),
    ): Long? {
        val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull() ?: return null
        if (task.deleted != 0L) return null
        val subs = db.yiqi.subsQueries.selectForTask(taskId).executeAsList()
            .map { it.title to (it.done != 0L) }
        val body = taskToMarkdownNoteBody(task.note, subs)
        val content = listOf(task.title.trim(), body.trim())
            .filter { it.isNotEmpty() }
            .joinToString("\n")

        var ideaId = -1L
        db.yiqi.transaction {
            db.yiqi.ideasQueries.insertIdea(content, task.created, ideaUuid, nowMillis)
            ideaId = db.yiqi.ideasQueries.selectIdeaIdByUuid(ideaUuid).executeAsOne()
            db.yiqi.remindersQueries.softDeleteForTask(nowMillis, nowMillis, taskId)
            db.yiqi.subsQueries.softDeleteForTask(nowMillis, nowMillis, taskId)
            db.yiqi.tagsQueries.softDeleteForTask(nowMillis, nowMillis, taskId)
            db.yiqi.tasksQueries.softDeleteTask(nowMillis, nowMillis, taskId)
        }
        return ideaId
    }

    // endregion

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

    // region M1 兼容桥（供未迁移的双端 UI 与既有回归测试使用）

    /** 统计顶部「想法」徽标总数：独立 `ideas` + 兼容旧无日期待办（排除项目待排期主任务） + 兼容旧未归类记事。 */
    @Deprecated("Use countIdeas(db) after M2/M3 UI migration")
    fun countUnifiedIdeas(db: Db): Int {
        val independentIdeas = countIdeas(db)
        val noDateTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            .count { it.deleted == 0L && it.done == 0L && it.due == null && it.project_id == null }
        val unfiledIdeas = db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .count { it.deleted == 0L && it.list_id == null }
        return independentIdeas + noDateTasks + unfiledIdeas
    }

    /** 快速新建想法（纯文本直接落为无日期待办；若带附件则写入 `notes(list_id=null)` 并关联附件）。 */
    @Deprecated("Use createIdea(db, content, attachments, nowMillis) after M2/M3 UI migration")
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

    @Deprecated("Use canConvertIdeaToTask(db, ideaId) after M2/M3 UI migration")
    fun canConvertNoteToTask(db: Db, noteId: Long): Boolean =
        db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList().isEmpty()

    @Deprecated("Legacy Plan-A helper")
    fun completeNoDateTask(db: Db, taskId: Long, nowMillis: Long) {
        db.yiqi.tasksQueries.markCompleted(nowMillis, nowMillis, taskId)
    }

    @Deprecated("Legacy Plan-A helper")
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

    @Deprecated("Legacy Plan-A helper")
    fun scheduleNoDateTask(db: Db, taskId: Long, dueMillis: Long, nowMillis: Long) {
        db.yiqi.transaction {
            db.yiqi.tasksQueries.setTaskDue(dueMillis, null, nowMillis, taskId)
            if (Reminds.load(db, taskId).isEmpty()) {
                Reminds.replace(db, taskId, listOf(0), nowMillis)
            }
        }
    }

    @Deprecated("Use convertIdeaToTask after M2/M3 UI migration")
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
            Reminds.replace(db, taskId, listOf(0), nowMillis)
            db.yiqi.notesQueries.softDeleteNote(nowMillis, nowMillis, idea._id)
        }
        return taskId
    }

    @Deprecated("Legacy Plan-A helper")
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

    @Deprecated("Use archiveIdeaToNote after M2/M3 UI migration")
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

    @Deprecated("Use archiveIdeaToNote after M2/M3 UI migration")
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

    // endregion
}
