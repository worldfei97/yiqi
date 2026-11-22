package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db

/**
 * 回收站自动清理：永久移除软删除超过保留天数（默认 30 天）的任务与记事，
 * 并同步清理其子任务/提醒/标签/附件记录，以及不再被其他记事引用的媒体文件。
 */
object TrashAutoPurge {

    const val DEFAULT_RETENTION_DAYS = 30
    const val DEFAULT_RETENTION_MS = DEFAULT_RETENTION_DAYS * 24L * 60L * 60L * 1000L

    data class Result(
        val purgedTasks: Int,
        val purgedNotes: Int,
        val purgedAttachments: Int,
    ) {
        val totalPurged: Int get() = purgedTasks + purgedNotes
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

        val expiredTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            .filter { it.deleted > 0L && nowMillis - it.deleted >= retentionMs }
        val expiredNotes = db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .filter { it.deleted > 0L && nowMillis - it.deleted >= retentionMs }

        if (expiredTasks.isEmpty() && expiredNotes.isEmpty()) {
            return Result(0, 0, 0)
        }

        val expiredNoteIds = expiredNotes.mapTo(HashSet(expiredNotes.size)) { it._id }
        val candidatePaths = if (expiredNoteIds.isEmpty()) {
            emptyList()
        } else {
            db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
                .filter { it.note in expiredNoteIds }
                .map { it.path }
        }

        db.yiqi.transaction {
            for (t in expiredTasks) {
                db.yiqi.remindersQueries.deleteForTask(t._id)
                db.yiqi.subsQueries.deleteForTask(t._id)
                db.yiqi.tagsQueries.deleteForTask(t._id)
                db.yiqi.tasksQueries.deleteTaskHard(t._id)
            }
            for (n in expiredNotes) {
                db.yiqi.attachmentsQueries.deleteForNote(n._id)
                db.yiqi.notesQueries.deleteNoteHard(n._id)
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
            purgedAttachments = candidatePaths.size,
        )
    }
}
