package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Tasks
import java.util.UUID

/**
 * 项目域统一事务 API（Android / Windows 双端共用）：
 * - 三层结构：projects → tasks(project_id) → subs；
 * - 主任务：排期（`due != null`）才写提醒；待排期（`due == null`）只出现在项目视图；
 * - 删除双策略：连同主任务同毫秒墓碑软删（可联动恢复）或仅删项目保留任务；
 * - 子任务：行内勾选 / 重命名 / 排序一律写入新 `updated_at`，新增子任务发 UUID v4，
 *   保证 SyncEngine 增量推送不漏行。
 */
object ProjectActions {

    // ------------------------------------------------------------------
    // 项目 CRUD
    // ------------------------------------------------------------------

    fun createProject(
        db: Db,
        title: String,
        description: String = "",
        color: Long,
        icon: Long = 0L,
        targetDate: Long? = null,
        pin: Long = 0L,
        nowMillis: Long,
        uuid: String = UUID.randomUUID().toString(),
    ): Long? {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return null
        var projectId = -1L
        db.yiqi.transaction {
            val sort = (db.yiqi.projectsQueries.maxProjectSort().executeAsOneOrNull()?.MAX ?: 0L) + 1L
            db.yiqi.projectsQueries.insertProject(
                title = cleanTitle,
                description = description.trim(),
                color = color,
                icon = icon,
                target_date = targetDate,
                status = ProjectMath.ProjectStatus.ACTIVE,
                pin = pin,
                sort = sort,
                created = nowMillis,
                uuid = uuid,
                updated_at = nowMillis,
            )
            projectId = db.yiqi.projectsQueries.selectProjectIdByUuid(uuid).executeAsOne()
        }
        return projectId
    }

    fun updateProject(
        db: Db,
        projectId: Long,
        title: String,
        description: String,
        color: Long,
        icon: Long,
        targetDate: Long?,
        nowMillis: Long,
    ) {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return
        db.yiqi.projectsQueries.updateProject(
            title = cleanTitle,
            description = description.trim(),
            color = color,
            icon = icon,
            target_date = targetDate,
            updated_at = nowMillis,
            _id = projectId,
        )
    }

    fun setProjectStatus(db: Db, projectId: Long, status: Long, nowMillis: Long) {
        db.yiqi.projectsQueries.setProjectStatus(status, nowMillis, projectId)
    }

    fun setProjectPin(db: Db, projectId: Long, pin: Long, nowMillis: Long) {
        db.yiqi.projectsQueries.setProjectPin(pin, nowMillis, projectId)
    }

    fun selectProject(db: Db, projectId: Long): Projects? =
        db.yiqi.projectsQueries.selectProjectById(projectId).executeAsOneOrNull()

    // ------------------------------------------------------------------
    // 删除与恢复（双策略）
    // ------------------------------------------------------------------

    /**
     * 删除项目：
     * - [deleteTasks] = true（默认）：项目与名下未删主任务使用同一毫秒墓碑 `deleted = nowMillis` 软删，
     *   [restoreProject] 可按墓碑值一键联动恢复；
     * - [deleteTasks] = false：仅删项目——已排期主任务 `project_id = NULL` 转为普通待办；
     *   待排期未完成主任务退回「想法」（标题 + 备注 + 未删子任务合并），已完成主任务保留为历史待办。
     */
    fun deleteProject(db: Db, projectId: Long, deleteTasks: Boolean, nowMillis: Long) {
        db.yiqi.transaction {
            val project = db.yiqi.projectsQueries.selectProjectById(projectId).executeAsOneOrNull()
                ?: return@transaction
            if (deleteTasks) {
                db.yiqi.projectsQueries.softDeleteProject(nowMillis, nowMillis, projectId)
                db.yiqi.tasksQueries.softDeleteProjectTasks(nowMillis, nowMillis, projectId)
            } else {
                val tasks = db.yiqi.tasksQueries.selectTasksByProject(projectId).executeAsList()
                db.yiqi.tasksQueries.unassignProjectTasks(nowMillis, projectId)
                for (t in tasks) {
                    if (t.due == null && t.done == 0L) {
                        returnTaskToIdeaInTx(db, t, nowMillis)
                    }
                }
                db.yiqi.projectsQueries.softDeleteProject(nowMillis, nowMillis, projectId)
            }
        }
    }

    /** 恢复项目；[restoreDeletedTasks] = true 时联动恢复同墓碑（`deleted == project.deleted`）的主任务。 */
    fun restoreProject(db: Db, projectId: Long, restoreDeletedTasks: Boolean, nowMillis: Long) {
        db.yiqi.transaction {
            val project = db.yiqi.projectsQueries.selectProjectById(projectId).executeAsOneOrNull()
                ?: return@transaction
            if (project.deleted == 0L) return@transaction
            db.yiqi.projectsQueries.restoreProject(nowMillis, projectId)
            if (restoreDeletedTasks) {
                db.yiqi.tasksQueries.restoreProjectTasksByTimestamp(nowMillis, projectId, project.deleted)
            }
        }
    }

    /** 仅删项目策略下，待排期未完成主任务退回想法（合并标题、备注与未删子任务），软删源行与子表保留同步墓碑。 */
    private fun returnTaskToIdeaInTx(db: Db, task: Tasks, nowMillis: Long) {
        val subs = db.yiqi.subsQueries.selectForTask(task._id).executeAsList()
            .map { it.title to (it.done != 0L) }
        val checklist = subs.mapNotNull { (title, done) ->
            val t = title.trim()
            if (t.isEmpty()) null else if (done) "- [x] $t" else "- [ ] $t"
        }.joinToString("\n")
        val content = listOf(task.title.trim(), task.note.trim(), checklist)
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        if (content.isNotBlank()) {
            db.yiqi.ideasQueries.insertIdea(
                content = content,
                created = task.created,
                uuid = UUID.randomUUID().toString(),
                updated_at = nowMillis,
            )
        }
        db.yiqi.remindersQueries.softDeleteForTask(nowMillis, nowMillis, task._id)
        db.yiqi.subsQueries.softDeleteForTask(nowMillis, nowMillis, task._id)
        db.yiqi.tagsQueries.softDeleteForTask(nowMillis, nowMillis, task._id)
        db.yiqi.tasksQueries.softDeleteTask(nowMillis, nowMillis, task._id)
    }

    // ------------------------------------------------------------------
    // 主任务（项目内 tasks）
    // ------------------------------------------------------------------

    /**
     * 新建项目主任务：`sort = max + 1`；仅 `due != null`（已排期）时挂默认提醒（准时），
     * 待排期主任务不写 reminders，绝不触发提醒。
     */
    fun addMainTask(
        db: Db,
        projectId: Long,
        title: String,
        note: String = "",
        priority: Long = 0L,
        due: Long? = null,
        end: Long? = null,
        nowMillis: Long,
        uuid: String = UUID.randomUUID().toString(),
    ): Long? {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return null
        var taskId = -1L
        db.yiqi.transaction {
            val sort = (db.yiqi.tasksQueries.selectMaxSortInProject(projectId).executeAsOneOrNull()?.MAX ?: 0L) + 1L
            db.yiqi.tasksQueries.insertProjectTask(
                title = cleanTitle,
                note = note.trim(),
                priority = priority,
                created = nowMillis,
                due = due,
                end = end?.takeIf { it > 0L },
                project_id = projectId,
                sort = sort,
                uuid = uuid,
                updated_at = nowMillis,
            )
            taskId = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
            if (due != null && Reminds.load(db, taskId).isEmpty()) {
                Reminds.replace(db, taskId, listOf(0), nowMillis)
            }
        }
        return taskId
    }

    /** 编辑器保存路径：标题/备注/优先级/日期/清单/项目归属一并落库。 */
    fun updateMainTask(
        db: Db,
        taskId: Long,
        title: String,
        note: String,
        priority: Long,
        due: Long?,
        end: Long?,
        listId: Long?,
        projectId: Long?,
        nowMillis: Long,
    ) {
        val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull() ?: return
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return
        db.yiqi.transaction {
            db.yiqi.tasksQueries.updateTaskWithProject(
                title = cleanTitle,
                note = note.trim(),
                priority = priority,
                due = due,
                end = end?.takeIf { it > 0L },
                list_id = listId,
                project_id = projectId,
                updated_at = nowMillis,
                _id = taskId,
            )
            // 排期变化联动提醒：无日期清空提醒；首次排期补默认提醒；原有提醒保留
            when {
                due == null -> db.yiqi.remindersQueries.softDeleteForTask(nowMillis, nowMillis, taskId)
                task.due == null && Reminds.load(db, taskId).isEmpty() ->
                    Reminds.replace(db, taskId, listOf(0), nowMillis)
            }
        }
    }

    /**
     * 快捷排期：
     * - 首次排期（原 `due == null`）：写入 due/end，并仅在提醒为空时补默认准时提醒；
     * - 已排期任务改期：未显式传入有效结束时间时自动保留原持续时长，清除旧 snooze；
     *   绝不因提醒为空而重新启用已关闭的提醒。
     */
    fun scheduleMainTask(
        db: Db,
        taskId: Long,
        dueMillis: Long,
        endMillis: Long? = null,
        nowMillis: Long,
    ) {
        val existing = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull() ?: return
        val oldDue = existing.due
        val oldEnd = existing.end
        db.yiqi.transaction {
            if (oldDue == null) {
                db.yiqi.tasksQueries.setTaskDue(dueMillis, endMillis?.takeIf { it > 0L }, nowMillis, taskId)
                if (Reminds.load(db, taskId).isEmpty()) {
                    Reminds.replace(db, taskId, listOf(0), nowMillis)
                }
                db.yiqi.remindersQueries.clearSnoozeForTask(nowMillis, taskId)
            } else {
                val explicitEnd = endMillis?.takeIf { it > dueMillis }
                val targetEnd = explicitEnd ?: if (oldEnd != null && oldEnd > oldDue) {
                    TaskTime.shiftStartKeepingDuration(oldDue, oldEnd, dueMillis).end
                } else {
                    null
                }
                db.yiqi.tasksQueries.setTaskDue(dueMillis, targetEnd, nowMillis, taskId)
                db.yiqi.remindersQueries.clearSnoozeForTask(nowMillis, taskId)
            }
        }
    }

    /** 取消排期：清空 due/end 并软删提醒行（待排期主任务绝不触发提醒）。 */
    fun unscheduleMainTask(db: Db, taskId: Long, nowMillis: Long) {
        db.yiqi.transaction {
            db.yiqi.tasksQueries.setTaskDue(null, null, nowMillis, taskId)
            db.yiqi.remindersQueries.softDeleteForTask(nowMillis, nowMillis, taskId)
        }
    }

    /** 主任务完成 / 取消完成（子任务全勾选不强制完成主任务，由 UI 提供一键完成）。 */
    fun setMainTaskDone(db: Db, taskId: Long, done: Boolean, nowMillis: Long) {
        if (done) {
            db.yiqi.tasksQueries.markCompleted(nowMillis, nowMillis, taskId)
        } else {
            db.yiqi.tasksQueries.unmarkTask(nowMillis, taskId)
        }
    }

    /** 主任务上移/下移：按当前视觉顺序（ProjectMath.sortProjectTasks）重排或交换 sort，避免同 sort 失效。 */
    fun moveMainTask(db: Db, projectId: Long, taskId: Long, up: Boolean, nowMillis: Long) {
        db.yiqi.transaction {
            val tasks = ProjectMath.sortProjectTasks(
                db.yiqi.tasksQueries.selectTasksByProject(projectId).executeAsList().filter { it.done == 0L },
            )
            val index = tasks.indexOfFirst { it._id == taskId }
            if (index < 0) return@transaction
            val target = if (up) index - 1 else index + 1
            if (target < 0 || target >= tasks.size) return@transaction
            val a = tasks[index]
            val b = tasks[target]
            if (a.sort != b.sort) {
                db.yiqi.tasksQueries.setTaskSort(b.sort, nowMillis, a._id)
                db.yiqi.tasksQueries.setTaskSort(a.sort, nowMillis, b._id)
            } else {
                val reordered = tasks.toMutableList()
                reordered[index] = b
                reordered[target] = a
                reordered.forEachIndexed { idx, t ->
                    val newSort = (idx + 1).toLong()
                    if (t.sort != newSort || t._id == a._id || t._id == b._id) {
                        db.yiqi.tasksQueries.setTaskSort(newSort, nowMillis, t._id)
                    }
                }
            }
        }
    }

    /** 把普通待办挂入项目（保留 due；编辑器「所属项目」选择路径）。 */
    fun assignTaskToProject(db: Db, taskId: Long, projectId: Long?, nowMillis: Long) {
        db.yiqi.transaction {
            if (projectId == null) {
                db.yiqi.tasksQueries.setTaskProject(null, nowMillis, taskId)
            } else {
                val sort = (db.yiqi.tasksQueries.selectMaxSortInProject(projectId).executeAsOneOrNull()?.MAX ?: 0L) + 1L
                db.yiqi.tasksQueries.setTaskSort(sort, nowMillis, taskId)
                db.yiqi.tasksQueries.setTaskProject(projectId, nowMillis, taskId)
            }
        }
    }

    /** 软删主任务（进回收站，连带提醒软删保留墓碑）。 */
    fun softDeleteMainTask(db: Db, taskId: Long, nowMillis: Long) {
        db.yiqi.transaction {
            db.yiqi.tasksQueries.softDeleteTask(nowMillis, nowMillis, taskId)
            db.yiqi.remindersQueries.softDeleteForTask(nowMillis, nowMillis, taskId)
        }
    }

    // ------------------------------------------------------------------
    // 子任务（subs，支持任意层级 parent_id 与 高/中/低 priority）
    // ------------------------------------------------------------------

    fun normalizeSubPriority(priority: Long): Long = when (priority) {
        3L -> 3L
        2L -> 2L
        else -> 0L
    }

    /** 新增子任务：`sort = 同级 max + 1`，带 UUID v4 与 updated_at（SyncEngine 增量推送依赖）。 */
    fun addSubtask(
        db: Db,
        taskId: Long,
        title: String,
        nowMillis: Long,
        uuid: String = UUID.randomUUID().toString(),
        parentId: Long? = null,
        priority: Long = 0L,
    ): Long? {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return null
        val normPrio = normalizeSubPriority(priority)
        var subId = -1L
        db.yiqi.transaction {
            val maxSort = if (parentId == null) {
                db.yiqi.subsQueries.selectMaxSortForRoot(taskId).executeAsOneOrNull()?.MAX ?: 0L
            } else {
                db.yiqi.subsQueries.selectMaxSortForParent(taskId, parentId).executeAsOneOrNull()?.MAX ?: 0L
            }
            db.yiqi.subsQueries.insertSubTree(
                task = taskId,
                parent_id = parentId,
                title = cleanTitle,
                done = 0L,
                priority = normPrio,
                sort = maxSort + 1L,
                deleted = 0L,
                uuid = uuid,
                updated_at = nowMillis,
            )
            subId = db.yiqi.subsQueries.selectSubIdByUuid(uuid).executeAsOne()
        }
        return subId
    }

    fun setSubtaskPriority(db: Db, subId: Long, priority: Long, nowMillis: Long) {
        db.yiqi.subsQueries.updateSubPriority(normalizeSubPriority(priority), nowMillis, subId)
    }

    private fun collectSubtreeIds(db: Db, taskId: Long, rootSubId: Long): List<Long> {
        val allSubs = db.yiqi.subsQueries.selectForTask(taskId).executeAsList()
        val byParent = allSubs.groupBy { it.parent_id }
        val result = ArrayList<Long>()
        val visited = HashSet<Long>()
        val queue = ArrayDeque<Long>()
        if (allSubs.any { it._id == rootSubId }) {
            queue.add(rootSubId)
            visited.add(rootSubId)
        }
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            result += cur
            for (child in byParent[cur].orEmpty()) {
                if (visited.add(child._id)) {
                    queue.add(child._id)
                }
            }
        }
        return result
    }

    fun countSubtaskDescendants(db: Db, subId: Long): Int {
        val sub = db.yiqi.subsQueries.selectSubById(subId).executeAsOneOrNull() ?: return 0
        if (sub.deleted != 0L) return 0
        val treeIds = collectSubtreeIds(db, sub.task, subId)
        return (treeIds.size - 1).coerceAtLeast(0)
    }

    /** 勾选/取消子任务：必须写入新 updated_at，否则增量同步漏推。 */
    fun toggleSubtask(db: Db, subId: Long, done: Boolean, nowMillis: Long) {
        db.yiqi.subsQueries.toggleSubDone(if (done) 1L else 0L, nowMillis, subId)
    }

    /**
     * 级联勾选/取消子任务：
     * - 勾选/取消勾选自身与全部后代；
     * - 取消勾选时，同步将已完成直系祖先恢复未完成（带防环保护）。
     */
    fun toggleSubtaskCascade(db: Db, subId: Long, done: Boolean, nowMillis: Long) {
        db.yiqi.transaction {
            val target = db.yiqi.subsQueries.selectSubById(subId).executeAsOneOrNull() ?: return@transaction
            if (target.deleted != 0L) return@transaction
            val doneFlag = if (done) 1L else 0L
            val subtree = collectSubtreeIds(db, target.task, subId)
            for (id in subtree) {
                db.yiqi.subsQueries.toggleSubDone(doneFlag, nowMillis, id)
            }
            if (!done) {
                val allById = db.yiqi.subsQueries.selectForTask(target.task).executeAsList().associateBy { it._id }
                val visited = HashSet<Long>().apply { add(subId) }
                var parentId = target.parent_id
                while (parentId != null && visited.add(parentId)) {
                    val parent = allById[parentId] ?: break
                    if (parent.done != 0L) {
                        db.yiqi.subsQueries.toggleSubDone(0L, nowMillis, parent._id)
                    }
                    parentId = parent.parent_id
                }
            }
        }
    }

    fun renameSubtask(db: Db, subId: Long, title: String, nowMillis: Long) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        db.yiqi.subsQueries.updateSubTitle(clean, nowMillis, subId)
    }

    fun softDeleteSubtask(db: Db, subId: Long, nowMillis: Long) {
        db.yiqi.subsQueries.softDeleteSub(nowMillis, nowMillis, subId)
    }

    /** 级联软删自身与全部后代子任务，返回实际删除条数。 */
    fun softDeleteSubtaskCascade(db: Db, subId: Long, nowMillis: Long): Int {
        var count = 0
        db.yiqi.transaction {
            val target = db.yiqi.subsQueries.selectSubById(subId).executeAsOneOrNull() ?: return@transaction
            if (target.deleted != 0L) return@transaction
            val subtree = collectSubtreeIds(db, target.task, subId)
            for (id in subtree) {
                db.yiqi.subsQueries.softDeleteSub(nowMillis, nowMillis, id)
                count++
            }
        }
        return count
    }

    /** 同级子任务上移/下移：仅在相同 parent_id 的兄弟间交换 sort。 */
    fun moveSubtaskSibling(db: Db, taskId: Long, subId: Long, up: Boolean, nowMillis: Long) {
        db.yiqi.transaction {
            val allSubs = db.yiqi.subsQueries.selectForTask(taskId).executeAsList()
            val targetSub = allSubs.firstOrNull { it._id == subId } ?: return@transaction
            val siblings = allSubs.filter { it.parent_id == targetSub.parent_id }
                .sortedWith(compareBy<io.github.wufei.yiqi.db.Subs> { it.sort }.thenBy { it._id })
            val index = siblings.indexOfFirst { it._id == subId }
            if (index < 0) return@transaction
            val swapIndex = if (up) index - 1 else index + 1
            if (swapIndex < 0 || swapIndex >= siblings.size) return@transaction
            val a = siblings[index]
            val b = siblings[swapIndex]
            if (a.sort != b.sort) {
                db.yiqi.subsQueries.updateSubSort(b.sort, nowMillis, a._id)
                db.yiqi.subsQueries.updateSubSort(a.sort, nowMillis, b._id)
            } else {
                val reordered = siblings.toMutableList()
                reordered[index] = b
                reordered[swapIndex] = a
                reordered.forEachIndexed { idx, s ->
                    val newSort = (idx + 1).toLong()
                    if (s.sort != newSort || s._id == a._id || s._id == b._id) {
                        db.yiqi.subsQueries.updateSubSort(newSort, nowMillis, s._id)
                    }
                }
            }
        }
    }

    /** 子任务上移/下移：委托给同级兄弟排序，保证多级树不串层。 */
    fun moveSubtask(db: Db, taskId: Long, subId: Long, up: Boolean, nowMillis: Long) {
        moveSubtaskSibling(db, taskId, subId, up, nowMillis)
    }
}
