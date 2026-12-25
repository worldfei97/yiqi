package io.github.wufei.yiqi.desktop

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Habit_logs
import io.github.wufei.yiqi.db.Habits
import io.github.wufei.yiqi.db.Lists
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.notes.IdeaActions
import java.util.WeakHashMap

/** 单一版本号下的共享只读数据快照：同一轮重组中多面板复用，避免重复 SQLite 全表查询。 */
data class DesktopTaskDataSnapshot(
    val version: Long,
    val allProjects: List<Projects>,
    val aliveProjects: List<Projects>,
    val aliveProjectIds: Set<Long>,
    val projectsById: Map<Long, Projects>,
    val aliveTasks: List<Tasks>,
    val aliveLists: List<Lists>,
    val aliveSubs: List<Subs>,
    val subCountsByTask: Map<Long, Pair<Int, Int>>,
    val subtaskTaskIds: Set<Long>,
    val remindersByTask: Map<Long, List<Int>>,
    val ideaCount: Int = 0,
    val activeHabits: List<Habits> = emptyList(),
    val habitLogsByHabit: Map<Long, List<Habit_logs>> = emptyMap(),
)

/**
 * 桌面端共享版本快照缓存：
 * - 按 Db 实例弱引用隔离（不同测试库互不串扰），每个实例只保留最新一份快照；
 * - 读取命中同 (db, version) 直接零 SQL 返回；
 * - 同步等后台线程可提前 [preload] 下一版本快照，UI 切回主线程后直接命中。
 */
object DesktopDataCache {
    private val lock = Any()
    private val entries = WeakHashMap<Db, DesktopTaskDataSnapshot>()

    fun loadSnapshot(db: Db, version: Long): DesktopTaskDataSnapshot {
        val allProjects = db.yiqi.projectsQueries.selectAllProjects().executeAsList()
        val aliveProjects = allProjects.filter { it.deleted == 0L }
        val aliveProjectIds = aliveProjects.mapTo(HashSet()) { it._id }
        val projectsById = aliveProjects.associateBy { it._id }
        val aliveTasks = db.yiqi.tasksQueries.selectAliveTasks().executeAsList()
        val aliveLists = db.yiqi.listsQueries.selectAliveLists().executeAsList()
        val aliveSubs = db.yiqi.subsQueries.selectAliveSubs().executeAsList()
        val aliveReminders = db.yiqi.remindersQueries.selectAliveReminders().executeAsList()
        val subCountsByTask = aliveSubs
            .groupBy { it.task }
            .mapValues { (_, list) -> list.count { it.done != 0L } to list.size }
        val subtaskTaskIds = aliveSubs.asSequence().map { it.task }.toHashSet()
        val remindersByTask = aliveReminders
            .groupBy({ it.task }, { it.minutes.toInt() })
            .mapValues { (_, mins) -> mins.distinct().sorted() }
        val ideaCount = IdeaActions.countIdeas(db)
        val activeHabits = db.yiqi.habitsQueries.selectActiveHabits().executeAsList()
        val habitLogsByHabit = db.yiqi.habit_logsQueries.selectAllLogs().executeAsList()
            .filter { it.deleted == 0L }
            .groupBy { it.habit }
        return DesktopTaskDataSnapshot(
            version = version,
            allProjects = allProjects,
            aliveProjects = aliveProjects,
            aliveProjectIds = aliveProjectIds,
            projectsById = projectsById,
            aliveTasks = aliveTasks,
            aliveLists = aliveLists,
            aliveSubs = aliveSubs,
            subCountsByTask = subCountsByTask,
            subtaskTaskIds = subtaskTaskIds,
            remindersByTask = remindersByTask,
            ideaCount = ideaCount,
            activeHabits = activeHabits,
            habitLogsByHabit = habitLogsByHabit,
        )
    }

    fun getOrLoad(db: Db, version: Long): DesktopTaskDataSnapshot {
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

    /** 后台线程预加载目标版本快照；不覆盖已被更新的同版本/更高版本快照。 */
    fun preload(db: Db, targetVersion: Long): DesktopTaskDataSnapshot {
        val snapshot = loadSnapshot(db, targetVersion)
        synchronized(lock) {
            val existing = entries[db]
            if (existing == null || existing.version < targetVersion) {
                entries[db] = snapshot
            }
            return entries[db] ?: snapshot
        }
    }

    /** 当前缓存的快照（只读诊断/测试用）。 */
    fun peek(db: Db): DesktopTaskDataSnapshot? = synchronized(lock) { entries[db] }

    /** 使指定库的快照失效（本地数据写入 bump 后调用，确保不会命中旧版本快照）。 */
    fun invalidate(db: Db) {
        synchronized(lock) { entries.remove(db) }
    }

    fun clear() {
        synchronized(lock) { entries.clear() }
    }
}
