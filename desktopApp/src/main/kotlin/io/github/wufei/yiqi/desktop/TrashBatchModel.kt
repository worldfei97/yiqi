package io.github.wufei.yiqi.desktop

import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.notes.IdeaActions

enum class TrashDomain(val label: String) {
    ALL("全部"),
    IDEA("想法"),
    TASK("待办"),
    PROJECT("项目"),
    HABIT("习惯"),
    NOTE("记事"),
}

data class TrashItemKey(
    val domain: TrashDomain,
    val id: Long,
)

internal data class UnifiedTrashItem(
    val key: TrashItemKey,
    val title: String,
    val searchText: String,
    val deletedAt: Long,
    val domainKind: DomainKind,
    val projectCandidate: DeletedProjectCandidate? = null,
)

internal data class TrashBatchPurgeResult(
    val purgedCount: Int,
    val candidateMediaPaths: List<String>,
)

internal fun filterTrashItems(
    items: List<UnifiedTrashItem>,
    domain: TrashDomain,
    query: String,
): List<UnifiedTrashItem> {
    val q = query.trim()
    return items
        .filter { item ->
            val domainMatch = domain == TrashDomain.ALL || item.key.domain == domain
            val queryMatch = q.isEmpty() ||
                item.title.contains(q, ignoreCase = true) ||
                item.searchText.contains(q, ignoreCase = true)
            domainMatch && queryMatch
        }
        .sortedWith(compareByDescending<UnifiedTrashItem> { it.deletedAt }.thenByDescending { it.key.id })
}

internal fun restoreTrashItemsBatch(
    db: Db,
    keys: Collection<TrashItemKey>,
    restoreCoDeletedProjectTasks: Boolean,
    nowMillis: Long,
): Int {
    if (keys.isEmpty()) return 0
    val ideaIds = keys.filter { it.domain == TrashDomain.IDEA }.map { it.id }.distinct()
    val taskIds = keys.filter { it.domain == TrashDomain.TASK }.map { it.id }.distinct()
    val projectIds = keys.filter { it.domain == TrashDomain.PROJECT }.map { it.id }.distinct()
    val habitIds = keys.filter { it.domain == TrashDomain.HABIT }.map { it.id }.distinct()
    val noteIds = keys.filter { it.domain == TrashDomain.NOTE }.map { it.id }.distinct()
    var restored = 0
    db.yiqi.transaction {
        ideaIds.forEach { id ->
            IdeaActions.restoreIdea(db, id, nowMillis)
            db.yiqi.attachmentsQueries.restoreForIdea(nowMillis, id)
            restored++
        }
        taskIds.forEach { id ->
            ProjectActions.restoreMainTask(db, id, nowMillis)
            restored++
        }
        habitIds.forEach { id ->
            db.yiqi.habitsQueries.restoreHabit(nowMillis, id)
            restored++
        }
        noteIds.forEach { id ->
            db.yiqi.notesQueries.restoreNote(nowMillis, id)
            restored++
        }
    }
    if (projectIds.isNotEmpty()) {
        restored += restoreSelectedProjects(
            db = db,
            projectIds = projectIds,
            restoreCoDeletedTasks = restoreCoDeletedProjectTasks,
            nowMillis = nowMillis,
        )
    }
    return restored
}

internal fun purgeTrashItemsBatch(
    db: Db,
    keys: Collection<TrashItemKey>,
): TrashBatchPurgeResult {
    if (keys.isEmpty()) return TrashBatchPurgeResult(0, emptyList())
    val ideaIds = keys.filter { it.domain == TrashDomain.IDEA }.map { it.id }.distinct()
    val taskIds = keys.filter { it.domain == TrashDomain.TASK }.map { it.id }.distinct()
    val projectIds = keys.filter { it.domain == TrashDomain.PROJECT }.map { it.id }.distinct()
    val habitIds = keys.filter { it.domain == TrashDomain.HABIT }.map { it.id }.distinct()
    val noteIds = keys.filter { it.domain == TrashDomain.NOTE }.map { it.id }.distinct()
    val ideaIdSet = ideaIds.toHashSet()
    val noteIdSet = noteIds.toHashSet()

    val candidateMediaPaths = if (ideaIdSet.isEmpty() && noteIdSet.isEmpty()) {
        emptyList()
    } else {
        db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
            .filter { (it.idea != null && it.idea in ideaIdSet) || (it.note != null && it.note in noteIdSet) }
            .map { it.path }
            .distinct()
    }

    var purged = 0
    db.yiqi.transaction {
        ideaIds.forEach { id ->
            db.yiqi.attachmentsQueries.deleteForIdea(id)
            db.yiqi.ideasQueries.deleteIdeaHard(id)
            purged++
        }
        taskIds.forEach { id ->
            db.yiqi.remindersQueries.deleteForTask(id)
            db.yiqi.subsQueries.deleteForTask(id)
            db.yiqi.tagsQueries.deleteForTask(id)
            db.yiqi.tasksQueries.deleteTaskHard(id)
            purged++
        }
        // 永久删除项目时绝不静默删除其任务：同批任务留在待办回收站，存活任务保持原样
        projectIds.forEach { id ->
            db.yiqi.project_notesQueries.deleteForProjectHard(id)
            db.yiqi.projectsQueries.deleteProjectHard(id)
            purged++
        }
        habitIds.forEach { id ->
            db.yiqi.habit_logsQueries.deleteForHabit(id)
            db.yiqi.habitsQueries.deleteHabitHard(id)
            purged++
        }
        noteIds.forEach { id ->
            db.yiqi.project_notesQueries.deleteForNoteHard(id)
            db.yiqi.attachmentsQueries.deleteForNote(id)
            db.yiqi.notesQueries.deleteNoteHard(id)
            purged++
        }
    }
    return TrashBatchPurgeResult(purgedCount = purged, candidateMediaPaths = candidateMediaPaths)
}
