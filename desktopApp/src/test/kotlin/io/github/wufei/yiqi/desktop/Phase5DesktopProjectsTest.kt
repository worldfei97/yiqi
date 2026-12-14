@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.ProjectTemplates
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TaskActions
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.SchemaMigrations
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

/**
 * Phase 5 桌面端项目管理增强纯逻辑与内存库回归：
 * 全部使用纯函数 / JdbcSqliteDriver(IN_MEMORY)，绝不读写真实 %APPDATA%\yiqi 下的任何文件。
 */
class Phase5DesktopProjectsTest {

    private val zone = TimeZone.of("Asia/Shanghai")
    private val now = LocalDateTime(2026, 12, 15, 10, 0).toInstant(zone).toEpochMilliseconds()
    private val day = 24L * 60L * 60L * 1000L

    private fun withDb(block: (Db) -> Unit) {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            block(db)
        } finally {
            driver.close()
        }
    }

    private fun projectSummary(db: Db, projectId: Long, at: Long = now): DesktopProjectSummary {
        val all = ExplicitProjectModel.summarizeProjects(
            db.yiqi.projectsQueries.selectAllProjects().executeAsList(),
            db.yiqi.tasksQueries.selectAllTasks().executeAsList(),
            db.yiqi.subsQueries.selectAllSubs().executeAsList(),
            zone,
            at,
        )
        return all.first { it.summary.project._id == projectId }
    }

    private fun projectTask(db: Db, id: Long) =
        db.yiqi.tasksQueries.selectTaskById(id).executeAsOne()

    // ------------------------------------------------------------------
    // 5.1 / 5.3 五视图独立持久化与归一化恢复
    // ------------------------------------------------------------------

    @Test
    fun projectViewsPersistIndependentlyAndNormalizeInvalidValues() {
        withDb { db ->
            val p1 = ProjectActions.createProject(db, "项目一", color = 1L, nowMillis = now)!!
            val p2 = ProjectActions.createProject(db, "项目二", color = 2L, nowMillis = now + 1)!!

            assertEquals(ProjectMath.ProjectView.LIST, ProjectActions.selectProject(db, p1)!!.default_view)
            ProjectActions.setProjectDefaultView(db, p1, ProjectMath.ProjectView.KANBAN, now + 2)
            ProjectActions.setProjectDefaultView(db, p2, ProjectMath.ProjectView.CALENDAR, now + 3)
            assertEquals(ProjectMath.ProjectView.KANBAN, ProjectActions.selectProject(db, p1)!!.default_view)
            assertEquals(ProjectMath.ProjectView.CALENDAR, ProjectActions.selectProject(db, p2)!!.default_view)

            ProjectActions.setProjectDefaultView(db, p1, ProjectMath.ProjectView.PRIORITY, now + 4)
            ProjectActions.setProjectDefaultView(db, p2, ProjectMath.ProjectView.GRAPH, now + 5)
            assertEquals(ProjectViewMode.PRIORITY, ProjectViewMode.fromKey(ProjectActions.selectProject(db, p1)!!.default_view))
            assertEquals(ProjectViewMode.GRAPH, ProjectViewMode.fromKey(ProjectActions.selectProject(db, p2)!!.default_view))

            // 非法值统一回退 list；全部 5 视图均可恢复
            ProjectActions.setProjectDefaultView(db, p1, "unknown-view", now + 6)
            assertEquals(ProjectMath.ProjectView.LIST, ProjectActions.selectProject(db, p1)!!.default_view)
            assertEquals(ProjectViewMode.LIST, ProjectViewMode.fromKey(" "))
            ProjectMath.ProjectView.ALL.forEach { key ->
                assertEquals(key, ProjectViewMode.fromKey(key).key)
            }
            assertEquals(
                listOf("list", "kanban", "calendar", "priority", "graph"),
                ProjectViewMode.entries.map { it.key },
            )
        }
    }

    // ------------------------------------------------------------------
    // 5.2 看板纯函数：跨栏 / 同栏重排 / 局部幽灵坐标
    // ------------------------------------------------------------------

    @Test
    fun kanbanPureDropTargetAndColumnOrderSupportCrossAndSameColumnReorder() {
        withDb { db ->
            val pid = ProjectActions.createProject(db, "看板", color = 1L, nowMillis = now)!!
            val a = ProjectActions.addMainTask(db, pid, "A", nowMillis = now + 1)!!
            val b = ProjectActions.addMainTask(db, pid, "B", nowMillis = now + 2)!!
            val c = ProjectActions.addMainTask(db, pid, "C", nowMillis = now + 3)!!
            val summary = projectSummary(db, pid)
            val col0 = summary.tasksInExecStatus(ProjectMath.TaskExecStatus.TODO)
            assertEquals(listOf(a, b, c), col0.map { it.task._id })

            val columns = mapOf(
                ProjectMath.TaskExecStatus.TODO to Rect(0f, 0f, 200f, 600f),
                ProjectMath.TaskExecStatus.IN_PROGRESS to Rect(200f, 0f, 400f, 600f),
            )
            val slots = mapOf(
                ProjectMath.TaskExecStatus.TODO to listOf(
                    a to Rect(0f, 0f, 200f, 80f),
                    b to Rect(0f, 90f, 200f, 170f),
                    c to Rect(0f, 180f, 200f, 260f),
                ),
                ProjectMath.TaskExecStatus.IN_PROGRESS to listOf(
                    // 跨栏目标栏已有任务槽
                    999L to Rect(200f, 0f, 400f, 100f),
                ),
            )

            // 同栏：把 A 拖到 B 中心下方 → 插到 B 之后
            val same = resolveKanbanDropTarget(columns, Offset(100f, 140f), slots, a)!!
            assertEquals(ProjectMath.TaskExecStatus.TODO, same.targetStatus)
            assertEquals(1, same.insertIndex)
            assertEquals(listOf(b, a, c), computeKanbanColumnOrder(col0, a, same.insertIndex))

            // 同栏：拖到顶部 → 插到第一位
            val top = resolveKanbanDropTarget(columns, Offset(100f, 10f), slots, c)!!
            assertEquals(0, top.insertIndex)
            assertEquals(listOf(c, a, b), computeKanbanColumnOrder(col0, c, top.insertIndex))

            // 同栏：拖到底部 → 追加到末尾
            val bottom = resolveKanbanDropTarget(columns, Offset(100f, 500f), slots, a)!!
            assertEquals(2, bottom.insertIndex)
            assertEquals(listOf(b, c, a), computeKanbanColumnOrder(col0, a, bottom.insertIndex))

            // 跨栏：落到进行中栏顶部
            val cross = resolveKanbanDropTarget(columns, Offset(300f, 20f), slots, b)!!
            assertEquals(ProjectMath.TaskExecStatus.IN_PROGRESS, cross.targetStatus)
            assertEquals(0, cross.insertIndex)

            // 栏外返回 null
            assertNull(resolveKanbanDropTarget(columns, Offset(700f, 20f), slots, a))

            // 幽灵浮层使用局部坐标：无论侧栏/顶栏偏移如何，相对看板原点的位置一致
            val boardOrigin = Offset(220f, 64f)
            val local = kanbanGhostLocalOffset(Offset(500f, 300f), boardOrigin)
            assertEquals(Offset(292f, 246f), local)
            // 校验同一 root 坐标在不同窗口偏移下换算为一致的局部坐标
            val shiftedBoard = Offset(120f, 20f)
            assertEquals(
                280f,
                kanbanGhostLocalOffset(Offset(400f, 260f), shiftedBoard).x - 12f,
            )
        }
    }

    @Test
    fun kanbanMovePreservesScheduleRemindersSubtasksAndDoneConsistency() {
        withDb { db ->
            val pid = ProjectActions.createProject(db, "看板事务", color = 1L, nowMillis = now)!!
            val due = now + 2 * day
            val end = due + 3_600_000L
            val t1 = ProjectActions.addMainTask(
                db, pid, "已排期任务", note = "备注", priority = 2L,
                due = due, end = end, nowMillis = now + 1,
            )!!
            val t2 = ProjectActions.addMainTask(db, pid, "待规划任务", nowMillis = now + 2)!!
            Reminds.replace(db, t1, listOf(15, 60), now + 3)
            val subId = ProjectActions.addSubtask(db, t1, "子任务", nowMillis = now + 4, priority = 3L)!!
            val subtaskId2 = ProjectActions.addSubtask(db, t1, "下级子任务", nowMillis = now + 5, parentId = subId)!!
            val remindersBefore = Reminds.load(db, t1)
            val subsBefore = db.yiqi.subsQueries.selectForTask(t1).executeAsList()

            val ok = ProjectActions.moveTaskInKanban(
                db, pid, t1, ProjectMath.TaskExecStatus.IN_PROGRESS, listOf(t1, t2), now + 10,
            )
            assertTrue(ok)
            var task = projectTask(db, t1)
            assertEquals(ProjectMath.TaskExecStatus.IN_PROGRESS, task.exec_status)
            assertEquals(0L, task.done)
            assertNull(task.completed)
            assertEquals(due, task.due)
            assertEquals(end, task.end)
            assertEquals(2L, task.priority)
            assertEquals("备注", task.note)
            assertEquals(remindersBefore, Reminds.load(db, t1))
            assertEquals(subsBefore, db.yiqi.subsQueries.selectForTask(t1).executeAsList())
            assertNotNull(subtaskId2)

            // 拖到已完成：done/exec_status 同步为完成
            assertTrue(
                ProjectActions.moveTaskInKanban(
                    db, pid, t1, ProjectMath.TaskExecStatus.DONE, listOf(t1), now + 20,
                ),
            )
            task = projectTask(db, t1)
            assertEquals(1L, task.done)
            assertEquals(ProjectMath.TaskExecStatus.DONE, task.exec_status)
            assertEquals(now + 20, task.completed)
            assertEquals(due, task.due)
            assertEquals(end, task.end)
            assertEquals(remindersBefore, Reminds.load(db, t1))
            assertEquals(subsBefore, db.yiqi.subsQueries.selectForTask(t1).executeAsList())

            // 拖回等待反馈：取消完成态但保留全部排期/提醒/子任务
            assertTrue(
                ProjectActions.moveTaskInKanban(
                    db, pid, t1, ProjectMath.TaskExecStatus.WAITING, listOf(t1), now + 30,
                    followUpDate = now + 3 * day, updateFollowUp = true,
                ),
            )
            task = projectTask(db, t1)
            assertEquals(0L, task.done)
            assertEquals(ProjectMath.TaskExecStatus.WAITING, task.exec_status)
            assertNull(task.completed)
            assertEquals(now + 3 * day, task.follow_up_date)
            assertEquals(due, task.due)
            assertEquals(end, task.end)
            assertEquals(remindersBefore, Reminds.load(db, t1))
            assertEquals(subsBefore, db.yiqi.subsQueries.selectForTask(t1).executeAsList())
        }
    }

    // ------------------------------------------------------------------
    // 5.2 WAITING 跟进日期绝不删改提醒
    // ------------------------------------------------------------------

    @Test
    fun waitingFollowUpSetAndClearNeverTouchesRemindersOrSchedule() {
        withDb { db ->
            val pid = ProjectActions.createProject(db, "等待反馈", color = 1L, nowMillis = now)!!
            val due = now + day
            val taskId = ProjectActions.addMainTask(db, pid, "等客户反馈", due = due, nowMillis = now + 1)!!
            Reminds.replace(db, taskId, listOf(5, 30), now + 2)
            val remindersBefore = db.yiqi.remindersQueries.selectAllReminders().executeAsList()

            assertTrue(
                ProjectActions.setTaskExecStatus(
                    db, taskId, ProjectMath.TaskExecStatus.WAITING, now + 10,
                    followUpDate = now + 2 * day, updateFollowUp = true,
                ),
            )
            var t = projectTask(db, taskId)
            assertEquals(ProjectMath.TaskExecStatus.WAITING, t.exec_status)
            assertEquals(now + 2 * day, t.follow_up_date)
            assertEquals(due, t.due)
            assertEquals(remindersBefore, db.yiqi.remindersQueries.selectAllReminders().executeAsList())

            assertTrue(ProjectActions.setTaskFollowUpDate(db, taskId, now + 4 * day, now + 20))
            t = projectTask(db, taskId)
            assertEquals(now + 4 * day, t.follow_up_date)
            assertEquals(listOf(5, 30), Reminds.load(db, taskId))
            assertEquals(remindersBefore, db.yiqi.remindersQueries.selectAllReminders().executeAsList())

            // 清除跟进日期也不触碰提醒与排期
            assertTrue(ProjectActions.setTaskFollowUpDate(db, taskId, null, now + 30))
            t = projectTask(db, taskId)
            assertNull(t.follow_up_date)
            assertEquals(due, t.due)
            assertEquals(ProjectMath.TaskExecStatus.WAITING, t.exec_status)
            assertEquals(remindersBefore, db.yiqi.remindersQueries.selectAllReminders().executeAsList())

            // 跟进日期文本与 millis 均为本地日 09:00
            val date = LocalDate(2026, 12, 20)
            val millis = followUpMillisAt(date)
            assertEquals(date.atTime(9, 0).toInstant(TimeZone.currentSystemDefault()), kotlin.time.Instant.fromEpochMilliseconds(millis))
            assertEquals("2026-12-20", followUpDateText(millis))
            assertEquals("", followUpDateText(null))
        }
    }

    // ------------------------------------------------------------------
    // 5.3 空项目「暂无任务」/ 全部完成提示不强制归档 / nextTask
    // ------------------------------------------------------------------

    @Test
    fun projectSummaryEmptyLabelAllDonePromptAndNextTaskSelection() {
        withDb { db ->
            val pid = ProjectActions.createProject(db, "进度口径", color = 1L, nowMillis = now)!!
            val empty = projectSummary(db, pid)
            assertEquals(0, empty.summary.totalTasks)
            assertEquals(0f, empty.summary.progress)
            assertFalse(empty.summary.allMainTasksDone)
            assertNull(empty.summary.nextTask)
            assertEquals("暂无任务", projectProgressText(0, 0f))
            assertEquals("42%", projectProgressText(10, 0.42f))

            val earlyHigh = ProjectActions.addMainTask(
                db, pid, "最早截止高优", priority = 3L, due = now + 1_000L, nowMillis = now + 1,
            )!!
            val later = ProjectActions.addMainTask(
                db, pid, "较晚截止", priority = 3L, due = now + 5_000L, nowMillis = now + 2,
            )!!
            val unscheduled = ProjectActions.addMainTask(
                db, pid, "待规划高优", priority = 3L, due = null, nowMillis = now + 3,
            )!!
            val sub1 = ProjectActions.addSubtask(db, earlyHigh, "子1", now + 4)
            val sub2 = ProjectActions.addSubtask(db, later, "子2", now + 5)
            ProjectActions.addSubtask(db, earlyHigh, "子3", now + 6)
            assertNotNull(sub1)
            assertNotNull(sub2)
            ProjectActions.toggleSubtask(db, sub1, true, now + 7)

            var summary = projectSummary(db, pid)
            assertEquals(3, summary.summary.totalTasks)
            assertEquals(0, summary.summary.doneTasks)
            assertEquals(3, summary.summary.openTasks)
            assertEquals(3, summary.summary.totalSubs)
            assertEquals(1, summary.summary.doneSubs)
            assertEquals(1f / 3f, summary.summary.subtaskProgress)
            assertEquals(earlyHigh, summary.summary.nextTask?.task?._id)
            assertEquals(empty.summary.progress, 0f)

            // 全部主任务完成：只产生提示条件，绝不自动改项目状态
            ProjectActions.setMainTaskDone(db, earlyHigh, true, now + 20)
            ProjectActions.setMainTaskDone(db, later, true, now + 21)
            ProjectActions.setMainTaskDone(db, unscheduled, true, now + 22)
            summary = projectSummary(db, pid)
            assertTrue(summary.summary.allMainTasksDone)
            assertNull(summary.summary.nextTask)
            assertEquals(3, summary.summary.doneTasks)
            assertEquals(0, summary.summary.openTasks)
            assertEquals(ProjectMath.ProjectStatus.ACTIVE, ProjectActions.selectProject(db, pid)!!.status)
            // 仅当用户显式点击「标记项目完成」才更新状态
            ProjectActions.setProjectStatus(db, pid, ProjectMath.ProjectStatus.COMPLETED, now + 30)
            assertEquals(ProjectMath.ProjectStatus.COMPLETED, ProjectActions.selectProject(db, pid)!!.status)

            // 只有待规划未完成时 nextTask 按优先级降序（高优先于低）
            val pid2 = ProjectActions.createProject(db, "待规划下一项", color = 2L, nowMillis = now + 40)!!
            val low = ProjectActions.addMainTask(db, pid2, "低", priority = 0L, due = null, nowMillis = now + 41)!!
            val high = ProjectActions.addMainTask(db, pid2, "高", priority = 3L, due = null, nowMillis = now + 42)!!
            val summary2 = projectSummary(db, pid2)
            assertEquals(high, summary2.summary.nextTask?.task?._id)
            assertNotEquals(low, summary2.summary.nextTask?.task?._id)
        }
    }

    // ------------------------------------------------------------------
    // 5.4 模板创建与保存不产生重复 UUID
    // ------------------------------------------------------------------

    @Test
    fun projectTemplatesCreateAndSaveNeverDuplicateUuids() {
        withDb { db ->
            assertEquals(6, ProjectTemplates.BUILT_IN.size)
            val sourceId = ProjectActions.createProject(
                db, "源项目", "描述", 0xFF4778E8L, icon = 2L, targetDate = 20261231L, nowMillis = now,
            )!!
            val t1 = ProjectActions.addMainTask(
                db, sourceId, "需求", note = "备注", priority = 3L,
                due = now + 2 * day, end = now + 2 * day + 3_600_000L, nowMillis = now + 1,
            )!!
            Reminds.replace(db, t1, listOf(15, 30), now + 2)
            val rootSub = ProjectActions.addSubtask(db, t1, "一级", now + 3, priority = 2L)!!
            ProjectActions.addSubtask(db, t1, "二级", now + 4, parentId = rootSub, priority = 3L)
            ProjectActions.setTaskExecStatus(db, t1, ProjectMath.TaskExecStatus.IN_PROGRESS, now + 5)
            ProjectActions.setProjectDefaultView(db, sourceId, ProjectMath.ProjectView.KANBAN, now + 6)

            val templateId = ProjectTemplates.saveProjectAsTemplate(
                db, sourceId, "我的模板", "模板描述", now + 10, zone,
            )
            assertNotNull(templateId)
            val userTemplates = ProjectTemplates.listUserTemplates(db)
            assertEquals(1, userTemplates.size)
            assertEquals("我的模板", userTemplates.single().template.title)
            assertEquals(1, userTemplates.single().taskCount)
            assertEquals(2, userTemplates.single().subtaskCount)
            assertTrue(userTemplates.single().hasReminders)

            val anchor = LocalDate(2026, 12, 15)
            val templateRow = userTemplates.single().template
            val createdA = ProjectTemplates.createProjectFromTemplate(
                db = db,
                template = templateRow,
                title = "模板项目A",
                anchorDate = anchor,
                zone = zone,
                copyReminders = true,
                nowMillis = now + 20,
            )!!
            val createdB = ProjectTemplates.createProjectFromTemplate(
                db = db,
                template = templateRow,
                title = "模板项目B",
                anchorDate = anchor,
                zone = zone,
                copyReminders = true,
                nowMillis = now + 30,
            )!!
            assertNotEquals(createdA, createdB)
            assertEquals(ProjectMath.ProjectView.KANBAN, ProjectActions.selectProject(db, createdA)!!.default_view)

            val tasksA = db.yiqi.tasksQueries.selectTasksByProject(createdA).executeAsList()
            assertEquals(1, tasksA.size)
            assertEquals(0L, tasksA.single().done)
            assertEquals(ProjectMath.TaskExecStatus.IN_PROGRESS, tasksA.single().exec_status, "模板不复制完成态，保留 IN_PROGRESS 状态")
            val remindersA = Reminds.load(db, tasksA.single()._id)
            assertEquals(listOf(15, 30), remindersA)
            val subsA = db.yiqi.subsQueries.selectForTask(tasksA.single()._id).executeAsList()
            assertEquals(2, subsA.size)
            assertTrue(subsA.any { it.parent_id != null })

            // 不复制提醒时一条提醒也不写入
            val createdC = ProjectTemplates.createProjectFromTemplate(
                db = db,
                payload = userTemplates.single().payload,
                title = "无提醒副本",
                color = 0xFF4778E8L,
                anchorDate = anchor,
                zone = zone,
                copyReminders = false,
                nowMillis = now + 40,
            )!!
            val taskC = db.yiqi.tasksQueries.selectTasksByProject(createdC).executeAsList().single()
            assertTrue(Reminds.load(db, taskC._id).isEmpty())

            // 所有存活/完整实体的 UUID 全部唯一（项目 / 主任务 / 子任务 / 提醒 / 模板）
            val uuids = ArrayList<String>()
            db.yiqi.projectsQueries.selectAllProjects().executeAsList().forEach { it.uuid?.let(uuids::add) }
            db.yiqi.tasksQueries.selectAllTasks().executeAsList().forEach { it.uuid?.let(uuids::add) }
            db.yiqi.subsQueries.selectAllSubs().executeAsList().forEach { it.uuid?.let(uuids::add) }
            db.yiqi.remindersQueries.selectAllReminders().executeAsList().forEach { it.uuid?.let(uuids::add) }
            db.yiqi.project_templatesQueries.selectAllProjectTemplates().executeAsList().forEach { it.uuid?.let(uuids::add) }
            assertEquals(uuids.size, uuids.toSet().size, "模板创建/保存不得产生重复 UUID")
            assertTrue(uuids.size >= 15)

            // 内置模板也可直接创建
            val builtInId = ProjectTemplates.createProjectFromTemplate(
                db = db,
                template = ProjectTemplates.BUILT_IN.first(),
                anchorDate = anchor,
                zone = zone,
                nowMillis = now + 50,
            )!!
            assertNotNull(ProjectActions.selectProject(db, builtInId))
            assertTrue(ProjectTemplates.deleteUserTemplate(db, templateId, now + 60))
        }
    }

    // ------------------------------------------------------------------
    // 5.5 关联记事双向查询与解除后原记事/附件存活
    // ------------------------------------------------------------------

    @Test
    fun linkedNotesBidirectionalUnlinkKeepsNoteAndAttachmentsAlive() {
        withDb { db ->
            val pid = ProjectActions.createProject(db, "关联项目", color = 1L, nowMillis = now)!!
            db.yiqi.notesQueries.insertNote(null, "已有记事", "正文", null, now, now, "note-existing", now)
            val noteId = db.yiqi.notesQueries.selectNoteIdByUuid("note-existing").executeAsOne()
            db.yiqi.attachmentsQueries.insertNoteAttachment(
                noteId, "pic.png", "image/png", 10L, 0L, 0L, "sha-pic", "att-existing", now,
            )
            val linkId = ProjectActions.linkNoteToProject(db, pid, noteId, now + 1)!!
            assertEquals(linkId, ProjectActions.linkNoteToProject(db, pid, noteId, now + 2))
            assertEquals(listOf(noteId), ProjectActions.selectLinkedNotesForProject(db, pid).map { it._id })
            assertEquals(listOf(pid), ProjectActions.selectLinkedProjectsForNote(db, noteId).map { it._id })

            assertTrue(ProjectActions.unlinkNoteFromProject(db, pid, noteId, now + 3))
            assertTrue(ProjectActions.selectLinkedNotesForProject(db, pid).isEmpty())
            assertTrue(ProjectActions.selectLinkedProjectsForNote(db, noteId).isEmpty())
            val noteAfter = db.yiqi.notesQueries.selectAllNotes().executeAsList().single { it._id == noteId }
            assertEquals(0L, noteAfter.deleted, "解除关联绝不删除原记事")
            assertEquals("已有记事", noteAfter.title)
            val attachments = db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList()
            assertEquals(listOf("pic.png"), attachments.map { it.path })
            assertEquals("sha-pic", attachments.single().sha256)

            // 一键撤销重新关联复活同一关联行
            val relink = ProjectActions.linkNoteToProject(db, pid, noteId, now + 4)
            assertEquals(linkId, relink)
            assertEquals(listOf(noteId), ProjectActions.selectLinkedNotesForProject(db, pid).map { it._id })

            // 项目内新建记事自动关联且原记事/附件仍存活
            val createdNoteId = ProjectActions.createNoteForProject(
                db, pid, "项目新记事", body = "**Markdown**",
                bodyFormat = "markdown", nowMillis = now + 5,
            )!!
            val linkedIds = ProjectActions.selectLinkedNotesForProject(db, pid).map { it._id }
            assertTrue(noteId in linkedIds && createdNoteId in linkedIds)
            assertEquals(1, db.yiqi.attachmentsQueries.selectForNote(noteId).executeAsList().size)
        }
    }

    // ------------------------------------------------------------------
    // 5.6 连接图零重叠与视口裁剪
    // ------------------------------------------------------------------

    @Test
    fun graphLayoutFourLayerHasNoOverlapAndViewportCullingIsAccurate() {
        withDb { db ->
            val p1 = ProjectActions.createProject(db, "项目甲", color = 0xFF4778E8L, nowMillis = now)!!
            val p2 = ProjectActions.createProject(db, "项目乙", color = 0xFF3FAE7AL, nowMillis = now + 1)!!
            val t1 = ProjectActions.addMainTask(db, p1, "已排期主任务", due = now + day, nowMillis = now + 2)!!
            val t2 = ProjectActions.addMainTask(db, p1, "待规划主任务", nowMillis = now + 3)!!
            val rootSub = ProjectActions.addSubtask(db, t1, "一级子任务", now + 4)!!
            val childSub = ProjectActions.addSubtask(db, t1, "二级子任务", now + 5, parentId = rootSub, priority = 2L)!!
            val grandSub = ProjectActions.addSubtask(db, t1, "三级子任务", now + 6, parentId = childSub, priority = 3L)!!
            ProjectActions.addSubtask(db, t1, "另一一级子任务", now + 7)
            ProjectActions.addSubtask(db, t2, "待规划子任务", now + 8)
            val p2Task = ProjectActions.addMainTask(db, p2, "项目乙任务", due = now + day, nowMillis = now + 9)!!
            ProjectActions.addSubtask(db, p2Task, "项目乙子任务", now + 10)

            val summaries = ExplicitProjectModel.summarizeProjects(
                db.yiqi.projectsQueries.selectAllProjects().executeAsList(),
                db.yiqi.tasksQueries.selectAllTasks().executeAsList(),
                db.yiqi.subsQueries.selectAllSubs().executeAsList(),
                zone,
                now,
            )
            val focused = ProjectGraphLayout.computeForProjects(
                projects = summaries,
                collapsedNodeIds = emptySet(),
                focusedProjectId = p1,
                addingUnderNodeId = "s-$grandSub",
            )
            assertEquals(1, focused.nodes.count { it.kind == GraphNodeKind.PROJECT_GROUP })
            assertEquals(2, focused.nodes.count { it.kind == GraphNodeKind.TASK })
            assertEquals(5, focused.nodes.count { it.kind == GraphNodeKind.SUBTASK })
            assertTrue(focused.nodes.any { it.subId == grandSub && it.kind == GraphNodeKind.SUBTASK })
            assertZeroOverlap(focused.nodes)
            // 连线端点精确贴合父节点右中点与子节点左中点
            val nodeById = focused.nodes.associateBy { it.id }
            focused.edges.forEach { e ->
                val from = nodeById.getValue(e.fromId)
                val to = nodeById.getValue(e.toId)
                assertEquals(from.x + from.width, e.x1)
                assertEquals(from.y + from.height / 2f, e.y1)
                assertEquals(to.x, e.x2)
                assertEquals(to.y + to.height / 2f, e.y2)
            }

            val overview = ProjectGraphLayout.computeForProjects(
                projects = summaries,
                collapsedNodeIds = emptySet(),
                focusedProjectId = null,
            )
            assertEquals(1, overview.nodes.count { it.kind == GraphNodeKind.ROOT })
            assertEquals(2, overview.nodes.count { it.kind == GraphNodeKind.PROJECT_GROUP })
            assertZeroOverlap(overview.nodes)

            // 视口裁剪纯函数：视口内 / 缓冲带内 / 视口外
            assertTrue(isRectVisibleInViewport(100f, 100f, 200f, 80f, 800f, 600f, 0f, 0f, 1f, 1f))
            assertTrue(isRectVisibleInViewport(-200f, 100f, 100f, 80f, 800f, 600f, 0f, 0f, 1f, 1f), "180dp 缓冲区内仍渲染")
            assertFalse(isRectVisibleInViewport(-400f, 100f, 100f, 80f, 800f, 600f, 0f, 0f, 1f, 1f), "越过缓冲带裁剪")
            assertFalse(isRectVisibleInViewport(1200f, 100f, 200f, 80f, 800f, 600f, 0f, 0f, 1f, 1f))
            assertFalse(isRectVisibleInViewport(100f, 900f, 200f, 80f, 800f, 600f, 0f, 0f, 1f, 1f))
            // 平移可把视口外节点带回可见区域
            assertTrue(isRectVisibleInViewport(1200f, 100f, 200f, 80f, 800f, 600f, -1100f, 0f, 1f, 1f))
            // 缩放与密度参与计算；缓冲带可由 marginDp 收紧
            assertTrue(isRectVisibleInViewport(850f, 100f, 100f, 80f, 800f, 600f, 0f, 0f, 1f, 1f))
            assertFalse(isRectVisibleInViewport(850f, 100f, 100f, 80f, 800f, 600f, 0f, 0f, 1f, 1f, marginDp = 0f))
            assertTrue(isRectVisibleInViewport(100f, 100f, 100f, 80f, 800f, 600f, 0f, 0f, 1f, 2f))
            assertFalse(isRectVisibleInViewport(100f, 100f, 0f, 80f, 800f, 600f, 0f, 0f, 1f, 1f))
            // 连线视口裁剪
            val edgeIn = GraphEdge("a", "b", 10f, 10f, 20f, 10f, 30f, 40f, 40f, 40f, 1L, 0L, false)
            assertTrue(isEdgeVisibleInViewport(edgeIn, 800f, 600f, 0f, 0f, 1f, 1f))
            val edgeOut = edgeIn.copy(x1 = 2000f, cx1 = 2000f, cx2 = 2100f, x2 = 2200f)
            assertFalse(isEdgeVisibleInViewport(edgeOut, 800f, 600f, 0f, 0f, 1f, 1f))
        }
    }

    private fun assertZeroOverlap(nodes: List<GraphNode>) {
        for (i in nodes.indices) {
            for (j in i + 1 until nodes.size) {
                val a = nodes[i]
                val b = nodes[j]
                val overlap = a.x < b.x + b.width && a.x + a.width > b.x &&
                    a.y < b.y + b.height && a.y + a.height > b.y
                assertFalse(overlap, "节点 ${a.id} 与 ${b.id} 不应重叠")
            }
        }
    }

    // ------------------------------------------------------------------
    // 附加：优先级变更保留排期/提醒/子任务且可撤销
    // ------------------------------------------------------------------

    @Test
    fun priorityChangePreservesFieldsAndUndoRestoresPriority() {
        withDb { db ->
            val pid = ProjectActions.createProject(db, "优先级", color = 1L, nowMillis = now)!!
            val due = now + day
            val end = due + 1_800_000L
            val taskId = ProjectActions.addMainTask(
                db, pid, "优先任务", note = "备注", priority = 2L,
                due = due, end = end, nowMillis = now + 1,
            )!!
            Reminds.replace(db, taskId, listOf(15), now + 2)
            val subId = ProjectActions.addSubtask(db, taskId, "子任务", now + 3, priority = 2L)!!
            ProjectActions.setTaskExecStatus(db, taskId, ProjectMath.TaskExecStatus.WAITING, now + 4)
            val (updated, undo) = TaskActions.setTasksPriority(db, listOf(taskId), 3L, now + 10)
            assertEquals(1, updated)
            var task = projectTask(db, taskId)
            assertEquals(3L, task.priority)
            assertEquals(due, task.due)
            assertEquals(end, task.end)
            assertEquals(ProjectMath.TaskExecStatus.WAITING, task.exec_status)
            assertEquals(listOf(15), Reminds.load(db, taskId))
            assertNotNull(subId)

            assertEquals(1, TaskActions.undoBatchAction(db, undo, now + 20))
            task = projectTask(db, taskId)
            assertEquals(2L, task.priority)
            assertEquals(due, task.due)
            assertEquals(end, task.end)
            assertEquals(ProjectMath.TaskExecStatus.WAITING, task.exec_status)
            assertEquals(listOf(15), Reminds.load(db, taskId))
        }
    }

    // ------------------------------------------------------------------
    // 附加：项目日历一键排期调用 scheduleMainTask 写默认准时提醒
    // ------------------------------------------------------------------

    @Test
    fun calendarQuickScheduleWritesDefaultReminderAndKeepsExistingRemindersOnReschedule() {
        withDb { db ->
            val pid = ProjectActions.createProject(db, "日历", color = 1L, nowMillis = now)!!
            val taskId = ProjectActions.addMainTask(db, pid, "待规划", due = null, nowMillis = now + 1)!!
            assertTrue(Reminds.load(db, taskId).isEmpty())
            val target = LocalDate(2026, 12, 20)
            val dueMillis = TaskTime.defaultDateDueMillis(target, zone)
            ProjectActions.scheduleMainTask(db, taskId, dueMillis, null, now + 2)
            var t = projectTask(db, taskId)
            assertEquals(dueMillis, t.due)
            assertEquals(listOf(0), Reminds.load(db, taskId))

            // 改期保留提醒偏移，不新增第二条
            val next = LocalDate(2026, 12, 22)
            val nextDue = TaskTime.defaultDateDueMillis(next, zone)
            ProjectActions.scheduleMainTask(db, taskId, nextDue, null, now + 3)
            t = projectTask(db, taskId)
            assertEquals(nextDue, t.due)
            assertEquals(listOf(0), Reminds.load(db, taskId))
        }
    }
}
