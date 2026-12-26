package io.github.wufei.yiqi.android

import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Habit_logs
import io.github.wufei.yiqi.db.Habits
import io.github.wufei.yiqi.db.Ideas
import io.github.wufei.yiqi.db.Lists
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import java.util.WeakHashMap

/** 单一 `dataVersion` 下的共享只读数据快照，消除多页面同版本重复全表 SQL 扫描。 */
data class AndroidDataSnapshot(
    val version: Int,
    val allProjects: List<Projects>,
    val aliveProjects: List<Projects>,
    val activeProjects: List<Projects>,
    val projectsById: Map<Long, Projects>,
    val aliveTasks: List<Tasks>,
    val aliveLists: List<Lists>,
    val aliveSubs: List<Subs>,
    val subCountsByTask: Map<Long, Pair<Int, Int>>,
    val subtaskTaskIds: Set<Long>,
    val reminderTaskIds: Set<Long>,
    val aliveIdeas: List<Ideas>,
    val ideaCount: Int,
    val aliveNotes: List<Notes>,
    val linkedProjectsByNote: Map<Long, List<Projects>>,
    val linkedNotesByProject: Map<Long, List<Notes>>,
    val activeHabits: List<Habits>,
    val aliveHabits: List<Habits>,
    val habitLogsByHabit: Map<Long, List<Habit_logs>>,
)

/**
 * Android 端版本快照缓存（对标桌面端 `DesktopDataCache`）：
 * - 按 `Db` 实例弱引用隔离，仅缓存最新一份快照；
 * - 读取命中同 `(db, version)` 零 SQL 直接返回；
 * - 任何本地写入 `bump()` 或同步落库后调用 [invalidate]。
 */
object AndroidDataCache {
    private val lock = Any()
    private val entries = WeakHashMap<Db, AndroidDataSnapshot>()

    fun loadSnapshot(db: Db, version: Int): AndroidDataSnapshot {
        val allProjects = db.yiqi.projectsQueries.selectAllProjects().executeAsList()
        val aliveProjects = ProjectMath.sortProjects(allProjects.filter { it.deleted == 0L })
        val activeProjects = aliveProjects.filter { it.status == ProjectMath.ProjectStatus.ACTIVE }
        val projectsById = aliveProjects.associateBy { it._id }

        val aliveTasks = db.yiqi.tasksQueries.selectAliveTasks().executeAsList()
        val aliveLists = db.yiqi.listsQueries.selectAliveLists().executeAsList()
        val aliveSubs = db.yiqi.subsQueries.selectAliveSubs().executeAsList()
        val subCountsByTask = aliveSubs
            .groupBy { it.task }
            .mapValues { (_, list) -> list.count { it.done != 0L } to list.size }
        val subtaskTaskIds = aliveSubs.asSequence().map { it.task }.toHashSet()
        val reminderTaskIds = db.yiqi.remindersQueries.selectAliveReminders().executeAsList()
            .asSequence().map { it.task }.toHashSet()

        val aliveIdeas = db.yiqi.ideasQueries.selectAliveIdeas().executeAsList()
        val aliveNotes = db.yiqi.notesQueries.selectAllNotes().executeAsList()
            .filter { it.deleted == 0L }
        val notesById = aliveNotes.associateBy { it._id }

        val aliveProjectNotes = db.yiqi.project_notesQueries.selectAllProjectNotes().executeAsList()
            .filter { it.deleted == 0L }
        val linkedProjectsByNote = aliveProjectNotes
            .mapNotNull { pn -> projectsById[pn.project_id]?.let { pn.note_id to it } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, list) -> ProjectMath.sortProjects(list.distinctBy { it._id }) }
        val linkedNotesByProject = aliveProjectNotes
            .mapNotNull { pn -> notesById[pn.note_id]?.let { pn.project_id to it } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, list) ->
                list.distinctBy { it._id }
                    .sortedWith(compareByDescending<Notes> { it.pin }.thenByDescending { it.updated }.thenByDescending { it._id })
            }

        val aliveHabits = db.yiqi.habitsQueries.selectAliveHabits().executeAsList()
        val activeHabits = aliveHabits.filter { it.archived == 0L }
        val habitLogsByHabit = db.yiqi.habit_logsQueries.selectAllLogs().executeAsList()
            .filter { it.deleted == 0L }
            .groupBy { it.habit }

        return AndroidDataSnapshot(
            version = version,
            allProjects = allProjects,
            aliveProjects = aliveProjects,
            activeProjects = activeProjects,
            projectsById = projectsById,
            aliveTasks = aliveTasks,
            aliveLists = aliveLists,
            aliveSubs = aliveSubs,
            subCountsByTask = subCountsByTask,
            subtaskTaskIds = subtaskTaskIds,
            reminderTaskIds = reminderTaskIds,
            aliveIdeas = aliveIdeas,
            ideaCount = aliveIdeas.size,
            aliveNotes = aliveNotes,
            linkedProjectsByNote = linkedProjectsByNote,
            linkedNotesByProject = linkedNotesByProject,
            activeHabits = activeHabits,
            aliveHabits = aliveHabits,
            habitLogsByHabit = habitLogsByHabit,
        )
    }

    fun getOrLoad(db: Db, version: Int): AndroidDataSnapshot {
        synchronized(lock) {
            val existing = entries[db]
            if (existing != null && existing.version == version) return existing
        }
        val snapshot = loadSnapshot(db, version)
        synchronized(lock) {
            val existing = entries[db]
            if (existing != null && existing.version >= version) return existing
            entries[db] = snapshot
            return snapshot
        }
    }

    fun invalidate(db: Db) {
        synchronized(lock) { entries.remove(db) }
    }
}
