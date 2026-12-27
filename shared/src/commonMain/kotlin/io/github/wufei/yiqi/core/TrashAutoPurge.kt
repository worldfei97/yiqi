package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db

/**
 * 回收站自动清理：永久移除软删除超过保留天数（默认 30 天）的项目、任务、记事、想法与习惯，
 * 并同步清理其子任务/提醒/标签/打卡记录/附件记录，以及不再被任何附件引用的媒体文件。
 * 过期软删项目先 `project_id = NULL` 解绑名下任务，避免悬空外键。
 */
object TrashAutoPurge {

    const val DEFAULT_RETENTION_DAYS = 30
    const val DEFAULT_RETENTION_MS = DEFAULT_RETENTION_DAYS * 24L * 60L * 60L * 1000L

    data class Result(
        val purgedTasks: Int,
        val purgedNotes: Int,
        val purgedAttachments: Int,
        val purgedIdeas: Int = 0,
        val purgedHabits: Int = 0,
        val purgedProjects: Int = 0,
    ) {
        val totalPurged: Int
            get() = purgedTasks + purgedNotes + purgedIdeas + purgedHabits + purgedProjects
    }

    /**
     * 扫描并硬删满足 `deleted > 0 && nowMillis - deleted >= retentionMs` 的软删记录。
     * 数据库事务完成后，再对已无任何附件行引用的路径回调 [deleteMedia]，避免误删共享媒体。
     */
    fun purgeExpired(
        db: Db,
        nowMillis: Long,
        retentionMs: Long = DEFAULT_RETENTION_MS,
        deleteMedia: (String) -> Unit = {},
    ): Result {
        require(retentionMs >= 0L) { "retentionMs must be non-negative" }

        val expiredProjects = db.yiqi.projectsQueries.selectAllProjects().executeAsList()
            .filter { it.deleted > 0L && nowMillis - it.deleted >= retentionMs }
        val expiredTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            .filter { it.deleted > 0L && nowMillis - it.deleted >= retentionMs }
        val expiredNotes = db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .filter { it.deleted > 0L && nowMillis - it.deleted >= retentionMs }
        val expiredIdeas = db.yiqi.ideasQueries.selectAllIdeas().executeAsList()
            .filter { it.deleted > 0L && nowMillis - it.deleted >= retentionMs }
        val expiredHabits = db.yiqi.habitsQueries.selectAllHabits().executeAsList()
            .filter { it.deleted > 0L && nowMillis - it.deleted >= retentionMs }
        val expiredProjectNotes = db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList()
            .filter { it.deleted > 0L && nowMillis - it.deleted >= retentionMs }
        val expiredProjectTemplates = db.yiqi.project_templatesQueries.selectAllProjectTemplates().executeAsList()
            .filter { it.deleted > 0L && nowMillis - it.deleted >= retentionMs }

        val allAttachments = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
        val expiredStandaloneAttachments = allAttachments
            .filter { it.deleted > 0L && nowMillis - it.deleted >= retentionMs }

        if (expiredProjects.isEmpty() && expiredTasks.isEmpty() && expiredNotes.isEmpty() &&
            expiredIdeas.isEmpty() && expiredHabits.isEmpty() &&
            expiredStandaloneAttachments.isEmpty() &&
            expiredProjectNotes.isEmpty() && expiredProjectTemplates.isEmpty()
        ) {
            return Result(0, 0, 0, 0, 0, 0)
        }

        val expiredNoteIds = expiredNotes.mapTo(HashSet(expiredNotes.size)) { it._id }
        val expiredIdeaIds = expiredIdeas.mapTo(HashSet(expiredIdeas.size)) { it._id }

        val deletedAttachmentRows = allAttachments.filter { att ->
            (att.note != null && att.note in expiredNoteIds) ||
                (att.idea != null && att.idea in expiredIdeaIds) ||
                (att.deleted > 0L && nowMillis - att.deleted >= retentionMs)
        }
        val candidatePaths = deletedAttachmentRows.map { it.path }

        db.yiqi.transaction {
            for (p in expiredProjects) {
                // 硬删项目时绝不把未排期任务解绑为 project_id=NULL && due=NULL 的孤儿任务
                val projectTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
                    .filter { it.project_id == p._id }
                for (t in projectTasks) {
                    if (t.deleted != 0L) {
                        db.yiqi.remindersQueries.deleteForTask(t._id)
                        db.yiqi.subsQueries.deleteForTask(t._id)
                        db.yiqi.tagsQueries.deleteForTask(t._id)
                        db.yiqi.tasksQueries.deleteTaskHard(t._id)
                    } else if (t.due == null) {
                        val subs = db.yiqi.subsQueries.selectForTask(t._id).executeAsList()
                        val checklist = subs.mapNotNull { s ->
                            val st = s.title.trim()
                            if (st.isEmpty()) null else if (s.done != 0L) "- [x] $st" else "- [ ] $st"
                        }.joinToString("\n")
                        val content = listOf(t.title.trim(), t.note.trim(), checklist)
                            .filter { it.isNotEmpty() }
                            .joinToString("\n")
                        if (content.isNotBlank()) {
                            @OptIn(kotlin.uuid.ExperimentalUuidApi::class)
                            db.yiqi.ideasQueries.insertIdea(
                                content = content,
                                created = t.created,
                                uuid = kotlin.uuid.Uuid.random().toString(),
                                updated_at = nowMillis,
                            )
                        }
                        db.yiqi.remindersQueries.deleteForTask(t._id)
                        db.yiqi.subsQueries.deleteForTask(t._id)
                        db.yiqi.tagsQueries.deleteForTask(t._id)
                        db.yiqi.tasksQueries.deleteTaskHard(t._id)
                    } else {
                        db.yiqi.tasksQueries.setTaskProject(null, nowMillis, t._id)
                        db.yiqi.tasksQueries.setTaskSort(0L, nowMillis, t._id)
                    }
                }
                db.yiqi.project_notesQueries.deleteForProjectHard(p._id)
                db.yiqi.projectsQueries.deleteProjectHard(p._id)
            }
            for (t in expiredTasks) {
                db.yiqi.remindersQueries.deleteForTask(t._id)
                db.yiqi.subsQueries.deleteForTask(t._id)
                db.yiqi.tagsQueries.deleteForTask(t._id)
                db.yiqi.tasksQueries.deleteTaskHard(t._id)
            }
            for (n in expiredNotes) {
                db.yiqi.attachmentsQueries.deleteForNote(n._id)
                db.yiqi.project_notesQueries.deleteForNoteHard(n._id)
                db.yiqi.notesQueries.deleteNoteHard(n._id)
            }
            for (i in expiredIdeas) {
                db.yiqi.attachmentsQueries.deleteForIdea(i._id)
                db.yiqi.ideasQueries.deleteIdeaHard(i._id)
            }
            for (h in expiredHabits) {
                db.yiqi.habit_logsQueries.deleteForHabit(h._id)
                db.yiqi.habitsQueries.deleteHabitHard(h._id)
            }
            for (a in expiredStandaloneAttachments) {
                db.yiqi.attachmentsQueries.deleteAttachment(a._id)
            }
            for (pn in expiredProjectNotes) {
                db.yiqi.project_notesQueries.deleteProjectNoteHard(pn._id)
            }
            for (tpl in expiredProjectTemplates) {
                db.yiqi.project_templatesQueries.deleteProjectTemplateHard(tpl._id)
            }
        }

        if (candidatePaths.isNotEmpty()) {
            val stillReferenced = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
                .mapTo(HashSet()) { it.path }
            for (path in candidatePaths.distinct()) {
                if (path.isNotBlank() && path !in stillReferenced) {
                    runCatching { deleteMedia(path) }
                }
            }
        }

        return Result(
            purgedTasks = expiredTasks.size,
            purgedNotes = expiredNotes.size,
            purgedAttachments = deletedAttachmentRows.size,
            purgedIdeas = expiredIdeas.size,
            purgedHabits = expiredHabits.size,
            purgedProjects = expiredProjects.size,
        )
    }
}
