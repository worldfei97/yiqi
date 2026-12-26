package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.LegacyDataGuard
import io.github.wufei.yiqi.db.memDb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 发布前回归（对照 windows-review-81dde02/HttpRace 与旧版草稿）：字段级合并与子任务增量保存。 */
class Phase14EditorMergeTest {
    @Test
    fun androidLegacyJsonRestoresAllStepsWithoutWritingRemoteState() {
        val db = memDb()
        try {
            val (_, task, ids) = setupTree(db)
            val (parent, child) = ids
            val added = ProjectActions.addSubtask(db, task, "子", 1500L, "new-root", priority = 1L)!!
            db.yiqi.subsQueries.toggleSubDone(1L, 1700L, child)
            val live = SubtaskEditing.capture(db, task)
            val known = """{"uid":"sub-root-u","existingId":$parent,"title":"父","done":false}"""
            val stale = """{"title":"子","parentId":$parent,"done":false}"""
            for (subs in listOf("[]", "[$known]", "[$stale]", "[$known,$stale]")) {
                val raw = """{"title":"仅改主标题","due":null,"projectId":null,"subs":$subs}"""
                val recovered = TaskDraftRecovery.restore(raw, live)
                assertEquals(null, recovered.nullableLong("due", 7000L))
                assertEquals(null, recovered.nullableLong("projectId", 12L))
                assertEquals(12L, recovered.nullableLong("baseProjectId", 12L))
                assertEquals(setOf(parent, child, added), recovered.edits.map { it.existingId }.toSet())
                val result = SubtaskEditing.saveEditor(db, task, recovered.baseline, recovered.edits, 2000L)
                assertEquals(0, result.inserted + result.updated + result.deleted, raw)
                assertEquals(live, SubtaskEditing.capture(db, task))
            }
            val draft = TaskDraftRecovery.restore("""{"subs":[{"title":"新输入","done":false}]}""", live)
            SubtaskEditing.save(db, task, draft.baseline, draft.edits, 3000L)
            assertEquals(4, SubtaskEditing.capture(db, task).rows.size)
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun androidJsonAfterAutosavePreservesNewerStepsAndAllowsExplicitDelete() {
        val db = memDb()
        try {
            val (_, task, ids) = setupTree(db)
            val legacy = TaskDraftRecovery.restore("""{"subs":[]}""", SubtaskEditing.capture(db, task))
            val (parent, child) = ids
            assertEquals(2, legacy.edits.size)
            val base = """[{"id":$parent,"uuid":"sub-root-u","title":"父","priority":3,"sort":1},
                {"id":$child,"uuid":"sub-child-u","parentId":$parent,"title":"子","priority":2,"sort":1}]"""
            val raw = """{"subsBase":$base,"subs":[{"uid":"sub-root-u","existingId":$parent,"title":"父","priority":3,"done":false}]}"""
            val added = ProjectActions.addSubtask(db, task, "远端新增", 1800L, "remote")!!
            db.yiqi.subsQueries.toggleSubDone(1L, 1900L, parent)
            val recovered = TaskDraftRecovery.restore(raw, SubtaskEditing.capture(db, task))
            SubtaskEditing.saveEditor(db, task, recovered.baseline, recovered.edits, 2000L)
            val after = SubtaskEditing.capture(db, task).rows
            assertTrue(after.getValue(parent).done)
            assertEquals(setOf(parent, added), after.keys)
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun legacyDraftMustNotUncheckRemoteStep() {
        val db = memDb()
        try {
            val (_, tid, ids) = setupTree(db)
            db.yiqi.subsQueries.toggleSubDone(1L, 2000L, ids.first)
            val baseline = SubtaskEditing.capture(db, tid)
            SubtaskEditing.save(db, tid, baseline, listOf(SubtaskEdit(title = "父")), 3000L, legacyDraft = true)
            assertTrue(SubtaskEditing.capture(db, tid).rows.getValue(ids.first).done)
        } finally {
            db.driver.close()
        }
    }


    private fun setupTask(db: Db): Pair<Long, Long> {
        val pid = ProjectActions.createProject(db, "项目", "", 1L, nowMillis = 1000L)!!
        val uuid = "task-merge-1"
        db.yiqi.tasksQueries.insertOneOff("原标题", "原备注", 2L, 0L, 1000L, 5000L, null, null, uuid, 1000L)
        val tid = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
        return pid to tid
    }

    @Test
    fun `无修改保存零写入且不推进任务版本`() {
        val db = memDb()
        try {
            val (_, tid) = setupTask(db)
            val before = db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne()
            val result = TaskEditMerge.apply(
                db, tid,
                TaskEditPatch(
                    title = before.title, titleTouched = true,
                    note = before.note, noteTouched = true,
                    priority = before.priority, priorityTouched = true,
                    due = before.due, dueTouched = true,
                    end = before.end, endTouched = true,
                    projectId = before.project_id, projectTouched = false,
                    listId = before.list_id, listTouched = true,
                    done = false, doneTouched = true,
                    execStatus = before.exec_status, execTouched = true,
                    followUpDate = before.follow_up_date, followUpTouched = true,
                    reminders = emptyList(), remindersTouched = false,
                ),
                3000L,
            )!!
            assertFalse(result.wroteTask)
            val after = db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne()
            assertEquals(before.updated_at, after.updated_at)
            assertEquals(1000L, after.updated_at)
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun `无修改或仅改标题不撤销并发项目移动`() {
        val db = memDb()
        try {
            val (pid, tid) = setupTask(db)
            // 另一设备远端把任务移入项目（2000 较新）
            db.yiqi.tasksQueries.updateTaskWithProject(
                "原标题", "原备注", 2L, 5000L, null, null, pid, 2000L, tid,
            )
            // 编辑器仍以打开时快照（projectId=null，1000）直接保存：未触碰 project
            val untouched = TaskEditMerge.apply(
                db, tid,
                TaskEditPatch(
                    title = "原标题", titleTouched = true,
                    note = "原备注", noteTouched = true,
                    priority = 2L, priorityTouched = true,
                    due = 5000L, dueTouched = true,
                    projectId = null, projectTouched = false,
                    remindersTouched = false,
                ),
                3000L,
            )!!
            assertFalse(untouched.wroteTask, "完全未变化不得写库")
            assertEquals(pid, db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne().project_id)

            // 只改标题：保留远端项目与 due
            val titleOnly = TaskEditMerge.apply(
                db, tid,
                TaskEditPatch(
                    title = "本地改标题", titleTouched = true,
                    note = "原备注", noteTouched = false,
                    priority = 2L, priorityTouched = false,
                    due = 5000L, dueTouched = false,
                    projectId = null, projectTouched = false,
                    remindersTouched = false,
                ),
                3500L,
            )!!
            assertTrue(titleOnly.wroteTask)
            val after = db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne()
            assertEquals("本地改标题", after.title)
            assertEquals(pid, after.project_id, "普通编辑不得解绑")
            assertEquals(3500L, after.updated_at)
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun `用户显式移动或解绑优先于并发值并清理旧版保护`() {
        val db = memDb()
        try {
            val (pid, tid) = setupTask(db)
            val uuid = db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne().uuid!!
            db.yiqi.tasksQueries.updateTaskWithProject("原标题", "原备注", 2L, 5000L, null, null, pid, 2000L, tid)
            LegacyDataGuard.protectTask(db, uuid)
            // 打开时无项目，远端已移入项目；用户主动重新选择「无项目」
            TaskEditMerge.apply(
                db, tid,
                TaskEditPatch(
                    title = "原标题", titleTouched = false,
                    projectId = null, projectTouched = true,
                    due = 5000L, dueTouched = false,
                    remindersTouched = false,
                ),
                4000L,
            )
            val after = db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne()
            assertNull(after.project_id, "显式解绑必须生效")
            assertEquals(4000L, after.updated_at)
            assertTrue(LegacyDataGuard.protectedTaskUuids(db).isEmpty(), "显式解绑后清除旧版保护")
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun `改期清 snooze 且保留提醒关闭状态不被首次排期默认值覆盖`() {
        val db = memDb()
        try {
            val (_, tid) = setupTask(db)
            Reminds.replace(db, tid, listOf(30), 1500L)
            val rem = db.yiqi.remindersQueries.selectForTask(tid).executeAsList().single()
            db.yiqi.remindersQueries.setSnooze(1800L, 1800L, rem._id)
            val due2 = 10_000L
            TaskEditMerge.apply(
                db, tid,
                TaskEditPatch(
                    title = "原标题", titleTouched = false,
                    due = due2, dueTouched = true,
                    projectId = null, projectTouched = false,
                    remindersTouched = false,
                ),
                3000L,
            )
            val row = db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne()
            assertEquals(due2, row.due)
            assertNull(db.yiqi.remindersQueries.selectForTask(tid).executeAsOne().snooze, "改期必须清贪睡")
            assertEquals(listOf(30), Reminds.load(db, tid), "改期尊重原提醒偏移")

            // 用户选择「不提醒」后再次改期，不得被默认准时重新开启
            TaskEditMerge.apply(
                db, tid,
                TaskEditPatch(
                    title = "原标题", titleTouched = false,
                    due = 12_000L, dueTouched = true,
                    reminders = emptyList(), remindersTouched = true,
                    projectId = null, projectTouched = false,
                ),
                4000L,
            )
            assertEquals(emptyList(), Reminds.load(db, tid))
            TaskEditMerge.apply(
                db, tid,
                TaskEditPatch(
                    title = "原标题", titleTouched = false,
                    due = 14_000L, dueTouched = true,
                    remindersTouched = false,
                    projectId = null, projectTouched = false,
                ),
                5000L,
            )
            assertEquals(emptyList(), Reminds.load(db, tid), "已关闭提醒不得被重新开启")
            assertEquals(14_000L, db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne().due)
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun `完成状态与执行状态联动并保留完成时间`() {
        val db = memDb()
        try {
            val (_, tid) = setupTask(db)
            TaskEditMerge.apply(
                db, tid,
                TaskEditPatch(title = "原标题", titleTouched = false, done = true, doneTouched = true, execStatus = ProjectMath.TaskExecStatus.DONE, execTouched = true),
                3000L,
            )
            var row = db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne()
            assertEquals(1L, row.done)
            assertEquals(ProjectMath.TaskExecStatus.DONE, row.exec_status)
            assertEquals(3000L, row.completed)
            TaskEditMerge.apply(
                db, tid,
                TaskEditPatch(title = "原标题", titleTouched = false, done = false, doneTouched = true, execStatus = ProjectMath.TaskExecStatus.IN_PROGRESS, execTouched = true),
                4000L,
            )
            row = db.yiqi.tasksQueries.selectTaskById(tid).executeAsOne()
            assertEquals(0L, row.done)
            assertEquals(ProjectMath.TaskExecStatus.IN_PROGRESS, row.exec_status)
            assertNull(row.completed)
        } finally {
            db.driver.close()
        }
    }

    // ------------------------------------------------------------------
    // 子任务增量保存
    // ------------------------------------------------------------------

    private fun setupTree(db: Db): Triple<Long, Long, Pair<Long, Long>> {
        val pid = ProjectActions.createProject(db, "项目", "", 1L, nowMillis = 1000L)!!
        val tid = ProjectActions.addMainTask(db, pid, "主任务", "", 2L, null, null, 1000L)!!
        val root = ProjectActions.addSubtask(db, tid, "父", 1000L, "sub-root-u", null, 3L)!!
        val child = ProjectActions.addSubtask(db, tid, "子", 1000L, "sub-child-u", root, 2L)!!
        return Triple(pid, tid, root to child)
    }

    private fun draftsFrom(db: Db, tid: Long): List<SubtaskEdit> =
        db.yiqi.subsQueries.selectForTask(tid).executeAsList().map { s ->
            SubtaskEdit(
                key = "sub-${s._id}",
                parentKey = s.parent_id?.let { "sub-$it" },
                existingId = s._id,
                title = s.title,
                done = s.done != 0L,
                priority = s.priority,
                parentId = s.parent_id,
            )
        }

    @Test
    fun `仅编辑主任务时子任务零写入`() {
        val db = memDb()
        try {
            val (_, tid, _) = setupTree(db)
            val before = db.yiqi.subsQueries.selectForTask(tid).executeAsList()
            val baseline = SubtaskEditing.capture(db, tid)
            val result = SubtaskEditing.save(db, tid, baseline, draftsFrom(db, tid), 3000L, legacyDraft = false)
            assertEquals(0, result.inserted)
            assertEquals(0, result.updated)
            assertEquals(0, result.deleted)
            val after = db.yiqi.subsQueries.selectForTask(tid).executeAsList()
            assertEquals(before.map { it.uuid }, after.map { it.uuid })
            assertEquals(before.map { it.updated_at }, after.map { it.updated_at })
            assertEquals(before.map { it.parent_id }, after.map { it.parent_id })
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun `编辑期间另一端新增或修改的子任务不被覆盖而用户明确删除生效`() {
        val db = memDb()
        try {
            val (_, tid, ids) = setupTree(db)
            val (root, child) = ids
            val baseline = SubtaskEditing.capture(db, tid)
            val draft = draftsFrom(db, tid)
            // 另一设备并发新增 + 改名子任务
            ProjectActions.addSubtask(db, tid, "远端新增", 1500L, "sub-remote", priority = 1L)
            db.yiqi.subsQueries.updateSubTitle("远端改名", 1600L, child)
            // 本地用户只改父标题，子任务保持草稿原样
            val edited = draft.map { if (it.existingId == root) it.copy(title = "父（本地改）") else it }
            val result = SubtaskEditing.save(db, tid, baseline, edited, 3000L, legacyDraft = false)
            assertEquals(0, result.deleted)
            val after = db.yiqi.subsQueries.selectForTask(tid).executeAsList()
            assertEquals(3, after.size, "并发新增行必须保留")
            assertEquals("远端改名", after.single { it._id == child }.title, "并发改名不得被旧草稿覆盖")
            assertEquals("父（本地改）", after.single { it._id == root }.title)
            assertTrue(after.any { it.uuid == "sub-remote" })

            // 用户明确删除子任务：仅软删被移除的基线行
            val withoutChild = edited.filterNot { it.existingId == child }
            // 旧接口收到部分列表时，缺项不代表用户删除。完整编辑器提交才允许删除。
            val partial = SubtaskEditing.save(db, tid, baseline, withoutChild, 3900L, legacyDraft = false)
            assertEquals(0, partial.deleted)
            SubtaskEditing.saveEditor(db, tid, baseline, withoutChild, 4000L)
            val afterDelete = db.yiqi.subsQueries.selectForTask(tid).executeAsList()
            assertTrue(afterDelete.none { it._id == child })
            assertTrue(afterDelete.any { it.uuid == "sub-remote" })
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun `同次新增多级父子子任务按临时键关联且重开不变`() {
        val db = memDb()
        try {
            val (_, tid, _) = setupTree(db)
            val baseline = SubtaskEditing.capture(db, tid)
            val drafts = draftsFrom(db, tid) + listOf(
                SubtaskEdit(key = "p", parentKey = null, existingId = null, title = "新父", priority = 3L),
                SubtaskEdit(key = "c", parentKey = "p", existingId = null, title = "新子", priority = 2L),
                SubtaskEdit(key = "g", parentKey = "c", existingId = null, title = "新孙", priority = 0L),
            )
            SubtaskEditing.save(db, tid, baseline, drafts, 3000L, legacyDraft = false)
            val rows = db.yiqi.subsQueries.selectForTask(tid).executeAsList()
            val p = rows.single { it.title == "新父" }
            val c = rows.single { it.title == "新子" }
            val g = rows.single { it.title == "新孙" }
            assertNull(p.parent_id)
            assertEquals(p._id, c.parent_id)
            assertEquals(c._id, g.parent_id)
            assertEquals(listOf(3L, 2L, 0L), listOf(p.priority, c.priority, g.priority))
            // 重开快照后再保存相同草稿（键使用真实子键）保持不变
            val baseline2 = SubtaskEditing.capture(db, tid)
            val stable = draftsFrom(db, tid)
            val result = SubtaskEditing.save(db, tid, baseline2, stable, 4000L, legacyDraft = false)
            assertEquals(0, result.inserted + result.updated + result.deleted)
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun `旧版无 ID 草稿保守合并保留原树与优先级且重复恢复幂等`() {
        val db = memDb()
        try {
            val (_, tid, ids) = setupTree(db)
            val (root, child) = ids
            val before = db.yiqi.subsQueries.selectForTask(tid).executeAsList()
            val baseline = SubtaskEditing.capture(db, tid)
            val legacy = listOf(
                SubtaskEdit(key = "old-1", existingId = null, title = "父", done = true, priority = 0L),
                SubtaskEdit(key = "old-2", existingId = null, title = "子", done = false, priority = 0L),
                SubtaskEdit(key = "old-3", existingId = null, title = "草稿里新增的改名项", done = false, priority = 2L),
            )
            val result = SubtaskEditing.save(db, tid, baseline, legacy, 3000L, legacyDraft = true)
            val after = db.yiqi.subsQueries.selectForTask(tid).executeAsList()
            assertEquals(before.map { it.uuid }.toSet(), after.take(2).map { it.uuid }.toSet(), "原 UUID 必须保留")
            assertNull(after.single { it.uuid == "sub-root-u" }.parent_id)
            assertEquals(root, after.single { it.uuid == "sub-child-u" }.parent_id)
            assertEquals(3L, after.single { it.uuid == "sub-root-u" }.priority)
            assertEquals(2L, after.single { it.uuid == "sub-child-u" }.priority)
            assertEquals(1L, after.single { it.uuid == "sub-root-u" }.done)
            assertEquals(3, after.size, "无法认领的用户输入追加一次")
            assertEquals(1, result.inserted)

            // 再次恢复同一份旧草稿：新追加条目可按精确标题认领，不重复追加
            SubtaskEditing.save(db, tid, baseline, legacy, 4000L, legacyDraft = true)
            assertEquals(3, db.yiqi.subsQueries.selectForTask(tid).executeAsList().size, "重复恢复必须幂等")
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun `重开草稿使用保存的旧基线保护并发新增与改名`() {
        val db = memDb()
        try {
            val (_, tid, ids) = setupTree(db)
            val (root, child) = ids
            // 打开编辑器时的基线（草稿保存的起点）
            val base = SubtaskEditing.capture(db, tid)
            val draft = draftsFrom(db, tid)
            // 草稿挂起期间另一端新增 + 改名
            ProjectActions.addSubtask(db, tid, "挂起期间新增", 1500L, "sub-new")
            db.yiqi.subsQueries.updateSubTitle("远端改了子任务", 1600L, child)
            // 恢复草稿后用户把父标题改了，子任务保持旧草稿值
            val resumed = draft.map { if (it.existingId == root) it.copy(title = "恢复后改父") else it }
            SubtaskEditing.save(db, tid, base, resumed, 3000L, legacyDraft = false)
            val after = db.yiqi.subsQueries.selectForTask(tid).executeAsList()
            assertEquals(3, after.size)
            assertEquals("远端改了子任务", after.single { it._id == child }.title, "过期草稿不得覆盖并发改名")
            assertEquals("恢复后改父", after.single { it._id == root }.title)
            assertTrue(after.any { it.uuid == "sub-new" }, "挂起期间新增子任务不得因过期草稿被删除")
        } finally {
            db.driver.close()
        }
    }

    @Test
    fun androidDraftRecoveryPreservesParentKeyForNewNestedSubtasks() {
        val db = memDb()
        try {
            val (_, tid, ids) = setupTree(db)
            val (root, child) = ids
            val base = """[{"id":$root,"uuid":"sub-root-u","title":"父","priority":3,"sort":1},
                {"id":$child,"uuid":"sub-child-u","parentId":$root,"title":"子","priority":2,"sort":1}]"""
            val raw = """{"subsBase":$base,"subs":[
                {"uid":"sub-root-u","existingId":$root,"title":"父","priority":3,"done":false},
                {"uid":"sub-child-u","existingId":$child,"parentId":$root,"parentKey":"sub-root-u","title":"子","priority":2,"done":false},
                {"uid":"new-parent-k","title":"新父级","priority":0,"done":false},
                {"uid":"new-child-k","parentKey":"new-parent-k","title":"新下级","priority":2,"done":false}
            ]}"""
            val recovered = TaskDraftRecovery.restore(raw, SubtaskEditing.capture(db, tid))
            assertEquals("new-parent-k", recovered.edits.single { it.key == "new-child-k" }.parentKey)
            SubtaskEditing.saveEditor(db, tid, recovered.baseline, recovered.edits, 3000L)
            val after = db.yiqi.subsQueries.selectForTask(tid).executeAsList()
            val newParent = after.single { it.title == "新父级" }
            val newChild = after.single { it.title == "新下级" }
            assertEquals(newParent._id, newChild.parent_id)
            assertEquals(2L, newChild.priority)
        } finally {
            db.driver.close()
        }
    }
}
