package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.LegacyDataGuard
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.db.SchemaMigrations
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

    /** 持久化项目默认视图（非法值统一回退 list）。 */
    fun setProjectDefaultView(db: Db, projectId: Long, view: String, nowMillis: Long) {
        val normalized = ProjectMath.ProjectView.normalize(view)
        db.yiqi.projectsQueries.setProjectDefaultView(normalized, nowMillis, projectId)
    }

    fun selectProject(db: Db, projectId: Long): Projects? =
        db.yiqi.projectsQueries.selectProjectById(projectId).executeAsOneOrNull()

    // ------------------------------------------------------------------
    // 状态看板 / 跟进日期 / 项目内重排（Phase 5.1–5.2）
    // ------------------------------------------------------------------

    /**
     * 切换任务状态看板 4 状态，并严格维护 `done <-> exec_status` 一致性：
     * - DONE：done = 1，completed 保留原值或写 nowMillis，exec_status = 3；
     * - TODO / IN_PROGRESS / WAITING：done = 0，completed = NULL，exec_status = 目标状态；
     * - 绝不动 due / end / reminders / priority / project_id / subs / uuid。
     * 返回 false 表示任务不存在/已软删或目标状态非法。
     */
    fun setTaskExecStatus(
        db: Db,
        taskId: Long,
        targetExecStatus: Long,
        nowMillis: Long,
        followUpDate: Long? = null,
        updateFollowUp: Boolean = false,
    ): Boolean {
        if (targetExecStatus !in 0L..3L) return false
        var applied = false
        db.yiqi.transaction {
            applied = applyTaskExecStatusInTx(db, taskId, targetExecStatus, nowMillis, followUpDate, updateFollowUp)
        }
        return applied
    }

    private fun applyTaskExecStatusInTx(
        db: Db,
        taskId: Long,
        targetExecStatus: Long,
        nowMillis: Long,
        followUpDate: Long?,
        updateFollowUp: Boolean,
    ): Boolean {
        val existing = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull() ?: return false
        if (existing.deleted != 0L) return false
        if (targetExecStatus !in 0L..3L) return false
        val toDone = targetExecStatus == ProjectMath.TaskExecStatus.DONE
        val done = if (toDone) 1L else 0L
        val completed = if (toDone) (existing.completed ?: nowMillis) else null
        db.yiqi.tasksQueries.setTaskExecStatus(
            exec_status = targetExecStatus,
            done = done,
            completed = completed,
            updated_at = nowMillis,
            _id = taskId,
        )
        if (updateFollowUp) {
            db.yiqi.tasksQueries.setTaskFollowUpDate(followUpDate, nowMillis, taskId)
        }
        return true
    }

    /** 仅更新等待反馈跟进日期与 updated_at，不触碰提醒、排期或状态。 */
    fun setTaskFollowUpDate(db: Db, taskId: Long, followUpDate: Long?, nowMillis: Long): Boolean {
        var applied = false
        db.yiqi.transaction {
            val existing = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()
            if (existing != null && existing.deleted == 0L) {
                db.yiqi.tasksQueries.setTaskFollowUpDate(followUpDate, nowMillis, taskId)
                applied = true
            }
        }
        return applied
    }

    /**
     * 重排项目内存活主任务 sort = 1..N：先按 [orderedTaskIds] 顺序写入，
     * 未列出的同项目存活任务按原有相对顺序排在后面；跳过已删或不属于该项目的任务。
     */
    fun reorderProjectTasks(
        db: Db,
        projectId: Long,
        orderedTaskIds: List<Long>,
        nowMillis: Long,
    ) {
        db.yiqi.transaction {
            reorderProjectTasksInTx(db, projectId, orderedTaskIds, nowMillis, targetOrderOnly = null)
        }
    }

    /**
     * 看板跨栏移动（单事务原子）：更新 exec_status（维护 done <-> exec_status 一致性并保留全部排期/提醒/子任务）
     * 并按目标栏顺序重排项目内 sort；非目标列任务保持原有相对顺序。
     */
    fun moveTaskInKanban(
        db: Db,
        projectId: Long,
        taskId: Long,
        targetExecStatus: Long,
        orderedTargetColumnTaskIds: List<Long>,
        nowMillis: Long,
        followUpDate: Long? = null,
        updateFollowUp: Boolean = false,
    ): Boolean {
        if (targetExecStatus !in 0L..3L) return false
        var applied = false
        db.yiqi.transaction {
            val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull() ?: return@transaction
            if (task.deleted != 0L || task.project_id != projectId) return@transaction
            if (!applyTaskExecStatusInTx(db, taskId, targetExecStatus, nowMillis, followUpDate, updateFollowUp)) {
                return@transaction
            }
            reorderProjectTasksInTx(
                db = db,
                projectId = projectId,
                orderedTaskIds = orderedTargetColumnTaskIds,
                nowMillis = nowMillis,
                targetOrderOnly = targetExecStatus,
            )
            applied = true
        }
        return applied
    }

    private fun reorderProjectTasksInTx(
        db: Db,
        projectId: Long,
        orderedTaskIds: List<Long>,
        nowMillis: Long,
        targetOrderOnly: Long?,
    ) {
        val aliveTasks = db.yiqi.tasksQueries.selectTasksByProject(projectId).executeAsList()
            .filter { it.deleted == 0L }
        if (aliveTasks.isEmpty()) return
        val aliveById = aliveTasks.associateBy { it._id }
        val currentOrder = aliveTasks.sortedWith(compareBy<Tasks> { it.sort }.thenBy { it._id })

        val finalOrder: List<Tasks> = if (targetOrderOnly == null) {
            val seen = HashSet<Long>()
            val ordered = ArrayList<Tasks>(currentOrder.size)
            for (id in orderedTaskIds) {
                if (seen.add(id)) {
                    aliveById[id]?.let { ordered += it }
                }
            }
            for (task in currentOrder) {
                if (task._id !in seen) {
                    ordered += task
                }
            }
            ordered
        } else {
            // 先确定目标栏顺序：显式给出的目标栏任务优先，其余目标栏任务保持原有相对顺序
            val targetTasks = currentOrder.filter {
                ProjectMath.TaskExecStatus.normalize(it.exec_status, it.done) == targetOrderOnly
            }
            val targetById = targetTasks.associateBy { it._id }
            val seenTarget = HashSet<Long>()
            val desiredTarget = ArrayList<Tasks>(targetTasks.size)
            for (id in orderedTaskIds) {
                if (seenTarget.add(id)) {
                    targetById[id]?.let { desiredTarget += it }
                }
            }
            for (task in targetTasks) {
                if (task._id !in seenTarget) desiredTarget += task
            }
            // 将原顺序中的目标栏位置依次替换为 desiredTarget，非目标栏相对顺序保持不变
            val injected = desiredTarget.iterator()
            currentOrder.map { task ->
                val isTarget = ProjectMath.TaskExecStatus.normalize(task.exec_status, task.done) == targetOrderOnly
                if (isTarget && injected.hasNext()) injected.next() else task
            }
        }

        finalOrder.forEachIndexed { idx, task ->
            val newSort = (idx + 1).toLong()
            db.yiqi.tasksQueries.setTaskSort(newSort, nowMillis, task._id)
        }
    }

    // ------------------------------------------------------------------
    // 项目手动排序（2.2）
    // ------------------------------------------------------------------

    /**
     * 项目上移/下移：在「同状态且同置顶桶（pin 是否非零）」内按 `ProjectMath.sortProjects`
     * 视觉顺序与相邻项交换并重排 sort，单事务完成；绝不跨置顶/未置顶边界交换或污染对方 sort。
     */
    fun moveProject(db: Db, projectId: Long, up: Boolean, nowMillis: Long) {
        db.yiqi.transaction {
            val target = db.yiqi.projectsQueries.selectProjectById(projectId).executeAsOneOrNull()
                ?: return@transaction
            if (target.deleted != 0L) return@transaction
            val targetPinned = target.pin != 0L
            val group = ProjectMath.sortProjects(
                db.yiqi.projectsQueries.selectAliveProjects().executeAsList()
                    .filter { it.status == target.status && (it.pin != 0L) == targetPinned },
            )
            val index = group.indexOfFirst { it._id == projectId }
            if (index < 0) return@transaction
            val neighbor = if (up) index - 1 else index + 1
            if (neighbor < 0 || neighbor >= group.size) return@transaction
            val reordered = group.toMutableList()
            reordered[index] = group[neighbor]
            reordered[neighbor] = group[index]
            reordered.forEachIndexed { idx, p ->
                val newSort = (idx + 1).toLong()
                if (p.sort != newSort || p._id == projectId || p._id == group[neighbor]._id) {
                    db.yiqi.projectsQueries.setProjectSort(newSort, nowMillis, p._id)
                }
            }
        }
    }

    /** 按给定顺序重排项目 `sort = 1..N`（桌面端拖拽重排），单事务完成。 */
    fun reorderProjects(db: Db, orderedProjectIds: List<Long>, nowMillis: Long) {
        db.yiqi.transaction {
            val seen = HashSet<Long>()
            var nextSort = 1L
            for (id in orderedProjectIds) {
                if (!seen.add(id)) continue
                val project = db.yiqi.projectsQueries.selectProjectById(id).executeAsOneOrNull() ?: continue
                if (project.deleted != 0L) continue
                db.yiqi.projectsQueries.setProjectSort(nextSort, nowMillis, id)
                nextSort++
            }
        }
    }

    // ------------------------------------------------------------------
    // 项目归档影响检查与显式归档（2.2）
    // ------------------------------------------------------------------

    data class ArchiveProjectImpact(
        val incompleteTaskCount: Int,
        val activeReminderTaskCount: Int,
        val unscheduledTaskCount: Int,
    )

    /** 只读统计项目归档影响：未完成主任务数、带有效提醒的未完成主任务数、待规划未完成任务数。 */
    fun inspectArchiveProjectImpact(db: Db, projectId: Long): ArchiveProjectImpact {
        val tasks = db.yiqi.tasksQueries.selectTasksByProject(projectId).executeAsList()
            .filter { it.done == 0L }
        val activeReminder = tasks.count { Reminds.load(db, it._id).isNotEmpty() }
        val unscheduled = tasks.count { it.due == null }
        return ArchiveProjectImpact(
            incompleteTaskCount = tasks.size,
            activeReminderTaskCount = activeReminder,
            unscheduledTaskCount = unscheduled,
        )
    }

    /**
     * 归档项目。默认 `disableIncompleteTaskReminders = false`，绝不隐式取消未完成任务提醒；
     * 仅当调用方在用户明确确认后传入 `true` 时，才软删未完成任务的提醒（保留墓碑供同步）。
     */
    fun archiveProject(
        db: Db,
        projectId: Long,
        disableIncompleteTaskReminders: Boolean = false,
        nowMillis: Long,
    ) {
        db.yiqi.transaction {
            val project = db.yiqi.projectsQueries.selectProjectById(projectId).executeAsOneOrNull()
            if (project == null || project.deleted != 0L) return@transaction
            db.yiqi.projectsQueries.setProjectStatus(ProjectMath.ProjectStatus.ARCHIVED, nowMillis, projectId)
            if (disableIncompleteTaskReminders) {
                val incomplete = db.yiqi.tasksQueries.selectTasksByProject(projectId).executeAsList()
                    .filter { it.done == 0L }
                for (task in incomplete) {
                    db.yiqi.remindersQueries.softDeleteForTask(nowMillis, nowMillis, task._id)
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 待办归属批量移动与撤销（2.4）
    // ------------------------------------------------------------------

    data class TaskProjectMoveEntry(
        val taskId: Long,
        val previousProjectId: Long?,
        val previousSort: Long,
    )

    data class TaskProjectMoveSnapshot(
        val targetProjectId: Long?,
        val entries: List<TaskProjectMoveEntry>,
        val skippedUnscheduledTaskIds: List<Long> = emptyList(),
    )

    /**
     * 批量移动待办归属：仅修改 `project_id` / `sort` / `updated_at`，绝不触碰日期、优先级、子任务、
     * 提醒、UUID、创建时间、完成态与清单。挂入目标项目时按 `maxSort + 1` 递增；移出项目时 sort 归零。
     * 未完成待规划任务（`due == null && done == 0`）移向 `targetProjectId == null` 会成为孤儿，
     * 因此跳过写入并记入 `skippedUnscheduledTaskIds`（绝不静默补今天日期）。
     */
    fun moveTasksToProject(
        db: Db,
        taskIds: Collection<Long>,
        targetProjectId: Long?,
        nowMillis: Long,
    ): TaskProjectMoveSnapshot {
        if (targetProjectId != null) {
            val project = db.yiqi.projectsQueries.selectProjectById(targetProjectId).executeAsOneOrNull()
            if (project == null || project.deleted != 0L) {
                return TaskProjectMoveSnapshot(targetProjectId, emptyList())
            }
        }
        val entries = ArrayList<TaskProjectMoveEntry>()
        val skippedUnscheduled = ArrayList<Long>()
        db.yiqi.transaction {
            var nextSort = if (targetProjectId != null) {
                (db.yiqi.tasksQueries.selectMaxSortInProject(targetProjectId).executeAsOneOrNull()?.MAX ?: 0L) + 1L
            } else {
                0L
            }
            val seen = HashSet<Long>()
            for (taskId in taskIds) {
                if (!seen.add(taskId)) continue
                val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull() ?: continue
                if (task.deleted != 0L) continue
                if (task.project_id == targetProjectId) continue
                if (targetProjectId == null && task.due == null && task.done == 0L) {
                    skippedUnscheduled += task._id
                    continue
                }
                entries += TaskProjectMoveEntry(
                    taskId = task._id,
                    previousProjectId = task.project_id,
                    previousSort = task.sort,
                )
                val newSort = if (targetProjectId != null) nextSort++ else 0L
                db.yiqi.tasksQueries.setTaskProject(targetProjectId, nowMillis, task._id)
                db.yiqi.tasksQueries.setTaskSort(newSort, nowMillis, task._id)
            }
        }
        return TaskProjectMoveSnapshot(targetProjectId, entries, skippedUnscheduled)
    }

    /** 撤销批量移动：恢复仍存活任务的原项目与原 sort；若原项目已被删除或会还原成无日期孤儿则跳过。 */
    fun undoMoveTasksToProject(
        db: Db,
        snapshot: TaskProjectMoveSnapshot,
        nowMillis: Long,
    ): Int {
        var restored = 0
        db.yiqi.transaction {
            for (entry in snapshot.entries) {
                val previousProjectId = entry.previousProjectId
                if (previousProjectId != null) {
                    val project = db.yiqi.projectsQueries.selectProjectById(previousProjectId).executeAsOneOrNull()
                    if (project == null || project.deleted != 0L) continue
                }
                val task = db.yiqi.tasksQueries.selectTaskById(entry.taskId).executeAsOneOrNull() ?: continue
                if (task.deleted != 0L) continue
                if (previousProjectId == null && task.due == null && task.done == 0L) continue
                db.yiqi.tasksQueries.setTaskProject(previousProjectId, nowMillis, task._id)
                db.yiqi.tasksQueries.setTaskSort(entry.previousSort, nowMillis, task._id)
                restored++
            }
        }
        return restored
    }

    // ------------------------------------------------------------------
    // 子任务提升为独立待办与原子撤销（2.5）
    // ------------------------------------------------------------------

    data class PromotedSubtaskSnapshot(
        val promotedSubId: Long,
        val originalTaskId: Long,
        val originalParentId: Long?,
        val originalSort: Long,
        val newTaskId: Long,
        val movedDescendantSubIds: List<Long>,
        val directChildSubIds: List<Long>,
    )

    /**
     * 将子任务原子提升为独立主任务：
     * - 继承父任务项目（无项目且未指定日期时拒绝，维持普通待办必带日期口径）；
     * - 保留标题/优先级/完成态，生成全新 UUID，迁移全部后代子树并保留其 UUID/优先级/完成态；
     * - 原原子任务软删保留同步墓碑，避免重复记录。
     */
    fun promoteSubtaskToTask(
        db: Db,
        subId: Long,
        due: Long?,
        end: Long? = null,
        reminders: List<Int> = emptyList(),
        nowMillis: Long,
    ): PromotedSubtaskSnapshot? {
        var snapshot: PromotedSubtaskSnapshot? = null
        db.yiqi.transaction {
            val sub = db.yiqi.subsQueries.selectSubById(subId).executeAsOneOrNull() ?: return@transaction
            if (sub.deleted != 0L) return@transaction
            val parentTask = db.yiqi.tasksQueries.selectTaskById(sub.task).executeAsOneOrNull() ?: return@transaction
            if (parentTask.deleted != 0L) return@transaction
            val inheritedProjectId = parentTask.project_id?.takeIf { pid ->
                val project = db.yiqi.projectsQueries.selectProjectById(pid).executeAsOneOrNull()
                project != null && project.deleted == 0L
            }
            if (inheritedProjectId == null && due == null) return@transaction
            val normalizedEnd = if (due != null) end?.takeIf { it > due } else null

            val newUuid = UUID.randomUUID().toString()
            val newSort = if (inheritedProjectId != null) {
                (db.yiqi.tasksQueries.selectMaxSortInProject(inheritedProjectId).executeAsOneOrNull()?.MAX ?: 0L) + 1L
            } else {
                0L
            }
            db.yiqi.tasksQueries.insertProjectTask(
                title = sub.title,
                note = "",
                priority = sub.priority,
                created = nowMillis,
                due = due,
                end = normalizedEnd,
                project_id = inheritedProjectId,
                sort = newSort,
                uuid = newUuid,
                updated_at = nowMillis,
            )
            val newTaskId = db.yiqi.tasksQueries.selectTaskIdByUuid(newUuid).executeAsOne()
            if (sub.done != 0L) {
                db.yiqi.tasksQueries.markCompleted(nowMillis, nowMillis, newTaskId)
            }
            if (due != null && reminders.isNotEmpty()) {
                Reminds.replace(db, newTaskId, reminders.distinct().sorted(), nowMillis)
            }

            val allSubs = db.yiqi.subsQueries.selectForTask(parentTask._id).executeAsList()
            val byId = allSubs.associateBy { it._id }
            val descendantIds = collectSubtreeIds(db, parentTask._id, subId)
                .filter { it != subId && byId.containsKey(it) }
            val directChildren = descendantIds.filter { byId[it]?.parent_id == subId }
            for (descId in descendantIds) {
                val desc = byId[descId] ?: continue
                val newParentId = if (desc.parent_id == subId) null else desc.parent_id
                db.yiqi.subsQueries.reparentSubToTask(
                    task = newTaskId,
                    parent_id = newParentId,
                    sort = desc.sort,
                    updated_at = nowMillis,
                    _id = desc._id,
                )
            }
            db.yiqi.subsQueries.softDeleteSub(nowMillis, nowMillis, subId)
            snapshot = PromotedSubtaskSnapshot(
                promotedSubId = subId,
                originalTaskId = parentTask._id,
                originalParentId = sub.parent_id,
                originalSort = sub.sort,
                newTaskId = newTaskId,
                movedDescendantSubIds = descendantIds,
                directChildSubIds = directChildren,
            )
        }
        return snapshot
    }

    /**
     * 撤销子任务提升：将后代子树迁回原任务并还原直系子节点 parent_id，恢复原子任务，
     * 软删提升生成的新任务及其提醒。
     */
    fun undoPromoteSubtask(
        db: Db,
        snapshot: PromotedSubtaskSnapshot,
        nowMillis: Long,
    ): Boolean {
        var ok = false
        db.yiqi.transaction {
            val original = db.yiqi.tasksQueries.selectTaskById(snapshot.originalTaskId).executeAsOneOrNull()
                ?: return@transaction
            val created = db.yiqi.tasksQueries.selectTaskById(snapshot.newTaskId).executeAsOneOrNull()
                ?: return@transaction
            if (original.deleted != 0L || created.deleted != 0L) return@transaction
            val directChildren = snapshot.directChildSubIds.toHashSet()
            for (descId in snapshot.movedDescendantSubIds) {
                val desc = db.yiqi.subsQueries.selectSubById(descId).executeAsOneOrNull() ?: continue
                val restoredParentId = if (descId in directChildren) snapshot.promotedSubId else desc.parent_id
                db.yiqi.subsQueries.reparentSubToTask(
                    task = snapshot.originalTaskId,
                    parent_id = restoredParentId,
                    sort = desc.sort,
                    updated_at = nowMillis,
                    _id = desc._id,
                )
            }
            db.yiqi.subsQueries.restoreSub(nowMillis, snapshot.promotedSubId)
            softDeleteMainTask(db, snapshot.newTaskId, nowMillis)
            ok = true
        }
        return ok
    }

    // ------------------------------------------------------------------
    // 旧版「有子任务即项目」待办转换为正式项目（2.6）
    // ------------------------------------------------------------------

    data class LegacyTaskProjectPreview(
        val taskId: Long,
        val title: String,
        val alreadyInProject: Boolean,
        val subtaskCount: Int,
        val completedSubtaskCount: Int,
        val hasReminders: Boolean,
        val taskDone: Boolean,
    )

    /** 只读预览旧版待办转换为项目的结果，供用户在转换前确认范围。 */
    fun previewLegacyTasksToProjects(
        db: Db,
        taskIds: Collection<Long>,
    ): List<LegacyTaskProjectPreview> {
        val result = ArrayList<LegacyTaskProjectPreview>()
        val seen = HashSet<Long>()
        for (taskId in taskIds) {
            if (!seen.add(taskId)) continue
            val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull() ?: continue
            if (task.deleted != 0L) continue
            val project = task.project_id?.let {
                db.yiqi.projectsQueries.selectProjectById(it).executeAsOneOrNull()
            }
            val alreadyInProject = project != null && project.deleted == 0L
            val subs = db.yiqi.subsQueries.selectForTask(task._id).executeAsList()
            result += LegacyTaskProjectPreview(
                taskId = task._id,
                title = task.title,
                alreadyInProject = alreadyInProject,
                subtaskCount = subs.size,
                completedSubtaskCount = subs.count { it.done != 0L },
                hasReminders = Reminds.load(db, task._id).isNotEmpty(),
                taskDone = task.done != 0L,
            )
        }
        return result
    }

    data class LegacyConversionResult(
        val createdProjectIds: List<Long>,
        val convertedTaskIds: List<Long>,
        val skippedTaskIds: List<Long>,
    )

    /**
     * 将旧版「有子任务即项目」的待办转换为正式项目（单事务、严格幂等）：
     * 已归属存活项目、不存在或已软删的任务进入 `skippedTaskIds`；绝不改动完成记录、日期、优先级、
     * 提醒与 UUID，也不产生重复提醒。
     */
    fun convertLegacyTasksToProjects(
        db: Db,
        taskIds: Collection<Long>,
        defaultColor: Long = 0xFF4778E8L,
        nowMillis: Long,
    ): LegacyConversionResult {
        val createdProjects = ArrayList<Long>()
        val convertedTasks = ArrayList<Long>()
        val skippedTasks = ArrayList<Long>()
        db.yiqi.transaction {
            val seen = HashSet<Long>()
            for (taskId in taskIds) {
                if (!seen.add(taskId)) continue
                val task = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()
                if (task == null || task.deleted != 0L) {
                    skippedTasks += taskId
                    continue
                }
                val existingProjectId = task.project_id
                if (existingProjectId != null) {
                    val project = db.yiqi.projectsQueries.selectProjectById(existingProjectId).executeAsOneOrNull()
                    if (project != null && project.deleted == 0L) {
                        skippedTasks += taskId
                        continue
                    }
                }
                val newUuid = UUID.randomUUID().toString()
                val sort = (db.yiqi.projectsQueries.maxProjectSort().executeAsOneOrNull()?.MAX ?: 0L) + 1L
                db.yiqi.projectsQueries.insertProject(
                    title = task.title,
                    description = "",
                    color = defaultColor,
                    icon = 0L,
                    target_date = null,
                    status = ProjectMath.ProjectStatus.ACTIVE,
                    pin = 0L,
                    sort = sort,
                    created = nowMillis,
                    uuid = newUuid,
                    updated_at = nowMillis,
                )
                val newProjectId = db.yiqi.projectsQueries.selectProjectIdByUuid(newUuid).executeAsOne()
                db.yiqi.tasksQueries.setTaskProject(newProjectId, nowMillis, taskId)
                db.yiqi.tasksQueries.setTaskSort(1L, nowMillis, taskId)
                createdProjects += newProjectId
                convertedTasks += taskId
            }
        }
        return LegacyConversionResult(
            createdProjectIds = createdProjects,
            convertedTaskIds = convertedTasks,
            skippedTaskIds = skippedTasks,
        )
    }

    // ------------------------------------------------------------------
    // 项目关联记事（Phase 5.5）
    // ------------------------------------------------------------------

    /**
     * 关联已有记事到项目（幂等）：项目与记事都必须存活；
     * 同一 (project_id, note_id) 再次关联时复活原行（符合唯一索引，不创建重复行）。
     */
    fun linkNoteToProject(
        db: Db,
        projectId: Long,
        noteId: Long,
        nowMillis: Long,
        uuid: String = UUID.randomUUID().toString(),
    ): Long? {
        val project = db.yiqi.projectsQueries.selectProjectById(projectId).executeAsOneOrNull()
        if (project == null || project.deleted != 0L) return null
        val note = db.yiqi.notesQueries.selectAllNotes().executeAsList().firstOrNull { it._id == noteId }
        if (note == null || note.deleted != 0L) return null
        var linkId: Long? = null
        db.yiqi.transaction {
            val existing = db.yiqi.project_notesQueries.selectProjectNoteByPair(projectId, noteId).executeAsOneOrNull()
            if (existing != null) {
                if (existing.deleted == 0L) {
                    linkId = existing._id
                } else {
                    db.yiqi.project_notesQueries.reviveProjectNote(nowMillis, nowMillis, existing._id)
                    linkId = existing._id
                }
            } else {
                db.yiqi.project_notesQueries.insertProjectNote(
                    project_id = projectId,
                    note_id = noteId,
                    created = nowMillis,
                    uuid = uuid,
                    updated_at = nowMillis,
                )
                linkId = db.yiqi.project_notesQueries.selectProjectNoteIdByUuid(uuid).executeAsOneOrNull()
                    ?: db.yiqi.project_notesQueries.selectProjectNoteByPair(projectId, noteId).executeAsOneOrNull()?._id
            }
        }
        return linkId
    }

    /** 解除项目-记事关联：仅软删 project_notes 行，绝不触碰 notes / attachments / 媒体文件。 */
    fun unlinkNoteFromProject(db: Db, projectId: Long, noteId: Long, nowMillis: Long): Boolean {
        var unlinked = false
        db.yiqi.transaction {
            val existing = db.yiqi.project_notesQueries.selectProjectNoteByPair(projectId, noteId).executeAsOneOrNull()
            if (existing != null && existing.deleted == 0L) {
                db.yiqi.project_notesQueries.softDeleteProjectNote(nowMillis, nowMillis, existing._id)
                unlinked = true
            }
        }
        return unlinked
    }

    /** 在项目下新建记事并自动建立关联（单事务）；清单无效/为空时归入未分类清单。 */
    fun createNoteForProject(
        db: Db,
        projectId: Long,
        title: String,
        body: String = "",
        listId: Long? = null,
        bodyFormat: String = "plain",
        nowMillis: Long,
    ): Long? {
        var noteId: Long? = null
        db.yiqi.transaction {
            val project = db.yiqi.projectsQueries.selectProjectById(projectId).executeAsOneOrNull()
            if (project == null || project.deleted != 0L) return@transaction
            val allLists = db.yiqi.listsQueries.selectAllLists().executeAsList()
            val validListId = listId?.takeIf { id -> allLists.any { it._id == id && it.deleted == 0L } }
            val resolvedListId = validListId ?: ensureUnfiledListIdInTx(db, nowMillis)
            val noteUuid = UUID.randomUUID().toString()
            db.yiqi.notesQueries.insertNote(
                list_id = resolvedListId,
                title = title.trim(),
                body = body,
                url = null,
                created = nowMillis,
                updated = nowMillis,
                uuid = noteUuid,
                updated_at = nowMillis,
            )
            val createdId = db.yiqi.notesQueries.selectNoteIdByUuid(noteUuid).executeAsOne()
            if (bodyFormat != "plain") {
                db.yiqi.notesQueries.setNoteFormat(bodyFormat, nowMillis, createdId)
            }
            db.yiqi.project_notesQueries.insertProjectNote(
                project_id = projectId,
                note_id = createdId,
                created = nowMillis,
                uuid = UUID.randomUUID().toString(),
                updated_at = nowMillis,
            )
            noteId = createdId
        }
        return noteId
    }

    private fun ensureUnfiledListIdInTx(db: Db, nowMillis: Long): Long {
        val existing = db.yiqi.listsQueries.selectAllLists().executeAsList()
            .firstOrNull { it.uuid == SchemaMigrations.UNFILED_LIST_UUID }
        if (existing != null) {
            if (existing.deleted != 0L) {
                db.driver.execute(
                    null,
                    "UPDATE lists SET deleted = 0, updated_at = ? WHERE _id = ?",
                    2,
                ) {
                    bindLong(0, nowMillis)
                    bindLong(1, existing._id)
                }
            }
            return existing._id
        }
        db.yiqi.listsQueries.insertList(
            name = "未分类",
            color = 0xFF8E8E93L,
            icon = 0L,
            default_kind = 2L,
            uuid = SchemaMigrations.UNFILED_LIST_UUID,
            updated_at = nowMillis,
        )
        return db.yiqi.listsQueries.selectListIdByUuid(SchemaMigrations.UNFILED_LIST_UUID).executeAsOne()
    }

    /** 查询项目关联的存活记事（关联与记事本身均未软删），按置顶/更新/ID 倒序。 */
    fun selectLinkedNotesForProject(db: Db, projectId: Long): List<Notes> =
        db.yiqi.project_notesQueries.selectLinkedNotesForProject(projectId).executeAsList()

    /** 查询记事关联的存活项目（关联与项目本身均未软删），按项目统一排序口径。 */
    fun selectLinkedProjectsForNote(db: Db, noteId: Long): List<Projects> =
        ProjectMath.sortProjects(
            db.yiqi.project_notesQueries.selectLinkedProjectsForNote(noteId).executeAsList(),
        )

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
            val affected = db.yiqi.tasksQueries.selectTasksByProject(projectId).executeAsList()
            // 用户显式删除：解除旧版误删/解绑保护，真实删除意图必须能正常同步
            LegacyDataGuard.clearProjectProtection(db, project.uuid)
            affected.forEach { LegacyDataGuard.clearTaskProtection(db, it.uuid) }
            if (deleteTasks) {
                db.yiqi.projectsQueries.softDeleteProject(nowMillis, nowMillis, projectId)
                db.yiqi.tasksQueries.softDeleteProjectTasks(nowMillis, nowMillis, projectId)
                db.yiqi.project_notesQueries.softDeleteForProject(nowMillis, nowMillis, projectId)
            } else {
                val tasks = db.yiqi.tasksQueries.selectTasksByProject(projectId).executeAsList()
                db.yiqi.tasksQueries.unassignProjectTasks(nowMillis, projectId)
                for (t in tasks) {
                    if (t.due == null && t.done == 0L) {
                        returnTaskToIdeaInTx(db, t, nowMillis)
                    }
                }
                db.yiqi.projectsQueries.softDeleteProject(nowMillis, nowMillis, projectId)
                db.yiqi.project_notesQueries.softDeleteForProject(nowMillis, nowMillis, projectId)
            }
        }
    }

    /** 恢复项目；[restoreDeletedTasks] = true 时联动恢复同墓碑（`deleted == project.deleted`）的主任务及其同时间戳软删的提醒。 */
    fun restoreProject(db: Db, projectId: Long, restoreDeletedTasks: Boolean, nowMillis: Long) {
        db.yiqi.transaction {
            val project = db.yiqi.projectsQueries.selectProjectById(projectId).executeAsOneOrNull()
                ?: return@transaction
            if (project.deleted == 0L) return@transaction
            LegacyDataGuard.clearProjectProtection(db, project.uuid)
            db.yiqi.projectsQueries.restoreProject(nowMillis, projectId)
            db.yiqi.project_notesQueries.restoreForProjectByTimestamp(nowMillis, projectId, project.deleted)
            if (restoreDeletedTasks) {
                val coDeletedTaskIds = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
                    .filter { it.project_id == projectId && it.deleted == project.deleted }
                    .map { it._id }
                db.yiqi.tasksQueries.restoreProjectTasksByTimestamp(nowMillis, projectId, project.deleted)
                for (taskId in coDeletedTaskIds) {
                    db.yiqi.remindersQueries.restoreForTaskByTimestamp(nowMillis, taskId, project.deleted)
                }
            }
        }
    }

    /**
     * 仅删项目策略下，待排期未完成主任务退回想法（合并标题、备注与未删子任务），软删源行与子表保留同步墓碑。
     */
    private fun returnTaskToIdeaInTx(db: Db, task: Tasks, nowMillis: Long) {
        insertIdeaFromTaskInTx(db, task, nowMillis)
        db.yiqi.remindersQueries.softDeleteForTask(nowMillis, nowMillis, task._id)
        db.yiqi.subsQueries.softDeleteForTask(nowMillis, nowMillis, task._id)
        db.yiqi.tagsQueries.softDeleteForTask(nowMillis, nowMillis, task._id)
        db.yiqi.tasksQueries.softDeleteTask(nowMillis, nowMillis, task._id)
    }

    /** 将主任务标题、备注与未删子任务合并为一条想法写入 ideas 表。 */
    private fun insertIdeaFromTaskInTx(db: Db, task: Tasks, nowMillis: Long) {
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
    }

    // ------------------------------------------------------------------
    // 回收站永久删除项目（Phase 双端统一清理）
    // ------------------------------------------------------------------

    data class PurgeProjectResult(
        val purgedTasks: Int = 0,
        val convertedToIdeas: Int = 0,
        val unassignedTasks: Int = 0,
    )

    /**
     * 彻底删除已软删项目（回收站单删 / 批量删除 / 清空）：
     * - 项目名下已软删主任务连同提醒/子任务/标签一并硬删；
     * - 存活已排期主任务解除 `project_id` 转为普通待办；
     * - 存活未排期主任务转回想法并硬删，绝不制造 `project_id = NULL && due = NULL` 孤儿任务；
     * - 清理 `project_notes` 关联行并硬删项目本身。
     * 对存活项目调用直接返回空结果，绝不误删。
     */
    fun purgeProjectHard(db: Db, projectId: Long, nowMillis: Long): PurgeProjectResult {
        var result = PurgeProjectResult()
        db.yiqi.transaction {
            result = purgeProjectHardInTx(db, projectId, nowMillis)
        }
        return result
    }

    /** 事务内版本：供回收站批量 / 清空复用外层事务。 */
    fun purgeProjectHardInTx(db: Db, projectId: Long, nowMillis: Long): PurgeProjectResult {
        val project = db.yiqi.projectsQueries.selectProjectById(projectId).executeAsOneOrNull()
            ?: return PurgeProjectResult()
        if (project.deleted == 0L) return PurgeProjectResult()
        val tasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
            .filter { it.project_id == projectId }
        var purged = 0
        var converted = 0
        var unassigned = 0
        for (t in tasks) {
            if (t.deleted != 0L) {
                db.yiqi.remindersQueries.deleteForTask(t._id)
                db.yiqi.subsQueries.deleteForTask(t._id)
                db.yiqi.tagsQueries.deleteForTask(t._id)
                db.yiqi.tasksQueries.deleteTaskHard(t._id)
                purged++
            } else if (t.due == null) {
                insertIdeaFromTaskInTx(db, t, nowMillis)
                db.yiqi.remindersQueries.deleteForTask(t._id)
                db.yiqi.subsQueries.deleteForTask(t._id)
                db.yiqi.tagsQueries.deleteForTask(t._id)
                db.yiqi.tasksQueries.deleteTaskHard(t._id)
                converted++
            } else {
                db.yiqi.tasksQueries.setTaskProject(null, nowMillis, t._id)
                db.yiqi.tasksQueries.setTaskSort(0L, nowMillis, t._id)
                unassigned++
            }
        }
        db.yiqi.project_notesQueries.deleteForProjectHard(projectId)
        db.yiqi.projectsQueries.deleteProjectHard(projectId)
        return PurgeProjectResult(purgedTasks = purged, convertedToIdeas = converted, unassignedTasks = unassigned)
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
            // 用户显式移动/解绑：解除旧版解绑保护
            LegacyDataGuard.clearTaskProtection(db, db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()?.uuid)
            if (projectId == null) {
                db.yiqi.tasksQueries.setTaskProject(null, nowMillis, taskId)
            } else {
                val sort = (db.yiqi.tasksQueries.selectMaxSortInProject(projectId).executeAsOneOrNull()?.MAX ?: 0L) + 1L
                db.yiqi.tasksQueries.setTaskSort(sort, nowMillis, taskId)
                db.yiqi.tasksQueries.setTaskProject(projectId, nowMillis, taskId)
            }
        }
    }

    /** 软删主任务（进回收站，连带提醒软删保留墓碑）；用户显式删除同时解除旧版保护。 */
    fun softDeleteMainTask(db: Db, taskId: Long, nowMillis: Long) {
        db.yiqi.transaction {
            LegacyDataGuard.clearTaskProtection(db, db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()?.uuid)
            db.yiqi.tasksQueries.softDeleteTask(nowMillis, nowMillis, taskId)
            db.yiqi.remindersQueries.softDeleteForTask(nowMillis, nowMillis, taskId)
        }
    }

    /**
     * 从回收站恢复主任务：显式恢复视为用户意图，解除旧版保护并推进真实版本；
     * 同时恢复与任务同一毫秒墓碑软删的提醒（更早被单独删除的旧提醒保持墓碑，不误复活）。
     */
    fun restoreMainTask(db: Db, taskId: Long, nowMillis: Long) {
        db.yiqi.transaction {
            val existing = db.yiqi.tasksQueries.selectTaskById(taskId).executeAsOneOrNull()
            LegacyDataGuard.clearTaskProtection(db, existing?.uuid)
            val deletedTs = existing?.deleted ?: 0L
            db.yiqi.tasksQueries.restoreTask(nowMillis, taskId)
            if (deletedTs != 0L) {
                db.yiqi.remindersQueries.restoreForTaskByTimestamp(nowMillis, taskId, deletedTs)
            }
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
