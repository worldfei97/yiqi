@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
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

class ProjectShareTest {

    private val zone = TimeZone.of("Asia/Shanghai")
    private val now = LocalDateTime(2026, 12, 10, 10, 0).toInstant(zone).toEpochMilliseconds()
    private val day1Due = LocalDateTime(2026, 12, 11, 14, 30).toInstant(zone).toEpochMilliseconds()
    private val day1End = day1Due + 90 * 60_000L
    private val day3Due = LocalDateTime(2026, 12, 13, 9, 0).toInstant(zone).toEpochMilliseconds()

    private fun withDb(block: (Db) -> Unit) {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            block(db)
        } finally {
            driver.close()
        }
    }

    @Test
    fun exportFiltersDeletedAndPrivateAndRoundTripsWithNewUuids() {
        withDb { db ->
            val pId = ProjectActions.createProject(
                db = db,
                title = "季度上线计划",
                description = "发给协作同事的项目结构",
                color = 0xFF4778E8L,
                icon = 2L,
                targetDate = 20261220L,
                nowMillis = now,
            )!!
            val t1 = ProjectActions.addMainTask(
                db, pId, "需求评审", note = "对齐验收口径", priority = 3L,
                due = day1Due, end = day1End, nowMillis = now,
            )!!
            Reminds.replace(db, t1, listOf(15, 60), now)
            val s1 = ProjectActions.addSubtask(db, t1, "整理需求列表", now, priority = 2L)!!
            val s2 = ProjectActions.addSubtask(db, t1, "确认排期", now, parentId = s1, priority = 3L)!!
            db.yiqi.subsQueries.toggleSubDone(1L, now, s2)
            val sDeleted = ProjectActions.addSubtask(db, t1, "已删子任务", now)!!
            ProjectActions.softDeleteSubtaskCascade(db, sDeleted, now)

            val t2 = ProjectActions.addMainTask(
                db, pId, "联调验收", priority = 2L, due = day3Due, nowMillis = now,
            )!!
            ProjectActions.setTaskExecStatus(db, t2, ProjectMath.TaskExecStatus.DONE, now)

            val tDeleted = ProjectActions.addMainTask(db, pId, "已删主任务", due = day1Due, nowMillis = now)!!
            ProjectActions.softDeleteMainTask(db, tDeleted, now)

            // 私密任务不得出现在导出包中
            db.yiqi.tasksQueries.insertOneOff(
                "私密任务", "secret", 3L, 1L, now, day1Due, null, null, "priv-uuid", now,
            )
            val privId = db.yiqi.tasksQueries.selectTaskIdByUuid("priv-uuid").executeAsOne()
            db.yiqi.tasksQueries.setTaskProject(pId, now, privId)

            val bundle = ProjectShare.exportFromDb(
                db = db,
                projectId = pId,
                options = ProjectShare.ExportOptions(
                    dateMode = ProjectShare.ExportDateMode.KEEP_ABSOLUTE,
                    resetCompletion = true,
                    includeNotes = true,
                    includeReminders = true,
                ),
                zone = zone,
                nowMillis = now,
            )
            assertNotNull(bundle)
            assertEquals(listOf("需求评审", "联调验收"), bundle.tasks.map { it.title })
            assertEquals(2, bundle.tasks[0].subtasks.size)
            assertFalse(bundle.tasks[0].subtasks.any { it.title == "已删子任务" })
            assertFalse(bundle.tasks[1].done)
            assertEquals(listOf(15, 60), bundle.tasks[0].reminderMinutes)

            val preview = ProjectShare.inspect(bundle)
            assertEquals(2, preview.taskCount)
            assertEquals(2, preview.subtaskCount)
            assertEquals(2, preview.maxSubtaskDepth)
            assertTrue(preview.hasReminders)
            assertFalse(preview.hasCompletedItems)

            // JSON 编解码往返
            val json = ProjectShare.encodeJson(bundle)
            val decoded = ProjectShare.decodeJson(json).getOrThrow()
            assertEquals(bundle.project.title, decoded.project.title)
            assertEquals(2, decoded.tasks.size)

            // 导入为新项目，校验全部重签新 UUID 与保留绝对日期/提醒
            val origProjectUuid = ProjectActions.selectProject(db, pId)!!.uuid
            val origTaskUuid = db.yiqi.tasksQueries.selectTaskById(t1).executeAsOne().uuid
            val origSubUuid = db.yiqi.subsQueries.selectSubById(s1).executeAsOne().uuid

            val importResult = ProjectShare.importIntoDb(
                db = db,
                bundle = decoded,
                options = ProjectShare.ImportOptions(
                    target = ProjectShare.ImportTarget.NewProject(
                        title = "接收的上线计划",
                        description = decoded.project.description,
                        color = decoded.project.color,
                        icon = decoded.project.icon,
                    ),
                    dateStrategy = ProjectShare.ImportDateStrategy.KEEP_ORIGINAL,
                    baseDate = LocalDate(2027, 1, 1),
                    resetCompletion = false,
                    copyReminders = true,
                ),
                zone = zone,
                nowMillis = now + 5_000L,
            )
            assertNotNull(importResult)
            assertTrue(importResult.createdProject)
            assertEquals(2, importResult.importedTasks)
            assertEquals(2, importResult.importedSubtasks)
            val expectedReminders = bundle.tasks.sumOf { it.reminderMinutes.size }
            assertEquals(expectedReminders, importResult.importedReminders)

            val newProj = ProjectActions.selectProject(db, importResult.projectId)!!
            assertNotEquals(origProjectUuid, newProj.uuid)
            assertEquals(20261220L, newProj.target_date)
            val newTasks = db.yiqi.tasksQueries.selectTasksByProject(newProj._id).executeAsList()
            val newT1 = newTasks.first { it.title == "需求评审" }
            assertNotEquals(origTaskUuid, newT1.uuid)
            assertEquals(day1Due, newT1.due)
            assertEquals(day1End, newT1.end)
            assertEquals("对齐验收口径", newT1.note)
            assertEquals(listOf(15, 60), Reminds.load(db, newT1._id))
            val newSubs = db.yiqi.subsQueries.selectForTask(newT1._id).executeAsList()
            val newS1 = newSubs.first { it.title == "整理需求列表" }
            val newS2 = newSubs.first { it.title == "确认排期" }
            assertNotEquals(origSubUuid, newS1.uuid)
            assertEquals(newS1._id, newS2.parent_id)
        }
    }

    @Test
    fun singleTaskSubtreeExportAndThreeDateStrategies() {
        withDb { db ->
            val pId = ProjectActions.createProject(db, "总项目", "", 0xFF3FAE7AL, nowMillis = now)!!
            val targetTask = ProjectActions.addMainTask(
                db, pId, "独立子模块", priority = 3L, due = day1Due, end = day1End, nowMillis = now,
            )!!
            ProjectActions.addMainTask(db, pId, "无关任务", due = day3Due, nowMillis = now)
            val r1 = ProjectActions.addSubtask(db, targetTask, "步骤1", now)!!
            ProjectActions.addSubtask(db, targetTask, "步骤1.1", now, parentId = r1)

            val bundle = ProjectShare.exportFromDb(
                db = db,
                projectId = pId,
                options = ProjectShare.ExportOptions(
                    taskIds = setOf(targetTask),
                    resetCompletion = false,
                ),
                zone = zone,
                nowMillis = now,
            )!!
            assertEquals(1, bundle.tasks.size)
            assertEquals("独立子模块", bundle.project.title)
            assertEquals(2, bundle.tasks[0].subtasks.size)

            // 顺延到 2027-01-05
            val shiftBase = LocalDate(2027, 1, 5)
            val shifted = ProjectShare.importIntoDb(
                db = db,
                bundle = bundle,
                options = ProjectShare.ImportOptions(
                    target = ProjectShare.ImportTarget.ExistingProject(pId),
                    dateStrategy = ProjectShare.ImportDateStrategy.SHIFT_TO_BASE_DATE,
                    baseDate = shiftBase,
                ),
                zone = zone,
                nowMillis = now + 1000L,
            )!!
            assertFalse(shifted.createdProject)
            val shiftedTasks = db.yiqi.tasksQueries.selectTasksByProject(pId).executeAsList()
            val addedShifted = shiftedTasks.first { it._id != targetTask && it.title == "独立子模块" }
            assertEquals(shiftBase.atTime(14, 30).toInstant(zone).toEpochMilliseconds(), addedShifted.due)
            assertEquals(90 * 60_000L, addedShifted.end!! - addedShifted.due!!)

            // 全部转为待排期
            val unscheduledRes = ProjectShare.importIntoDb(
                db = db,
                bundle = bundle,
                options = ProjectShare.ImportOptions(
                    target = ProjectShare.ImportTarget.NewProject(title = "待排期副本"),
                    dateStrategy = ProjectShare.ImportDateStrategy.CLEAR_TO_UNSCHEDULED,
                    baseDate = shiftBase,
                    copyReminders = true,
                ),
                zone = zone,
                nowMillis = now + 2000L,
            )!!
            val unschedTask = db.yiqi.tasksQueries.selectTasksByProject(unscheduledRes.projectId).executeAsList().single()
            assertNull(unschedTask.due)
            assertEquals(0, unscheduledRes.importedReminders)
        }
    }

    @Test
    fun keepCompletionWhenResetDisabled() {
        withDb { db ->
            val pId = ProjectActions.createProject(db, "进度快照", "", 0xFF4778E8L, nowMillis = now)!!
            val tId = ProjectActions.addMainTask(db, pId, "已完成任务", due = day1Due, nowMillis = now)!!
            ProjectActions.setTaskExecStatus(db, tId, ProjectMath.TaskExecStatus.DONE, now)
            val sId = ProjectActions.addSubtask(db, tId, "已完成子任务", now)!!
            db.yiqi.subsQueries.toggleSubDone(1L, now, sId)

            val bundle = ProjectShare.exportFromDb(
                db, pId,
                options = ProjectShare.ExportOptions(resetCompletion = false),
                zone = zone,
                nowMillis = now,
            )!!
            assertTrue(ProjectShare.inspect(bundle).hasCompletedItems)

            val kept = ProjectShare.importIntoDb(
                db, bundle,
                options = ProjectShare.ImportOptions(
                    target = ProjectShare.ImportTarget.NewProject("保留进度"),
                    baseDate = LocalDate(2026, 12, 10),
                    resetCompletion = false,
                ),
                zone = zone,
                nowMillis = now + 1000L,
            )!!
            val keptTask = db.yiqi.tasksQueries.selectTasksByProject(kept.projectId).executeAsList().single()
            assertEquals(1L, keptTask.done)
            assertEquals(ProjectMath.TaskExecStatus.DONE, keptTask.exec_status)
            assertEquals(1L, db.yiqi.subsQueries.selectForTask(keptTask._id).executeAsList().single().done)

            val reset = ProjectShare.importIntoDb(
                db, bundle,
                options = ProjectShare.ImportOptions(
                    target = ProjectShare.ImportTarget.NewProject("重置进度"),
                    baseDate = LocalDate(2026, 12, 10),
                    resetCompletion = true,
                ),
                zone = zone,
                nowMillis = now + 2000L,
            )!!
            val resetTask = db.yiqi.tasksQueries.selectTasksByProject(reset.projectId).executeAsList().single()
            assertEquals(0L, resetTask.done)
            assertEquals(ProjectMath.TaskExecStatus.TODO, resetTask.exec_status)
            assertEquals(0L, db.yiqi.subsQueries.selectForTask(resetTask._id).executeAsList().single().done)
        }
    }

    @Test
    fun deepSubtree500LevelsRoundTripsWithoutStackOverflow() {
        withDb { db ->
            val pId = ProjectActions.createProject(db, "深树项目", "", 0xFF4778E8L, nowMillis = now)!!
            val tId = ProjectActions.addMainTask(db, pId, "深树主任务", due = day1Due, nowMillis = now)!!
            var parentId: Long? = null
            repeat(500) { idx ->
                parentId = ProjectActions.addSubtask(db, tId, "L${idx + 1}", now, parentId = parentId)
            }

            val bundle = ProjectShare.exportFromDb(db, pId, zone = zone, nowMillis = now)!!
            val preview = ProjectShare.inspect(bundle)
            assertEquals(500, preview.subtaskCount)
            assertEquals(500, preview.maxSubtaskDepth)

            val decoded = ProjectShare.decodeJson(ProjectShare.encodeJson(bundle)).getOrThrow()
            val imported = ProjectShare.importIntoDb(
                db, decoded,
                options = ProjectShare.ImportOptions(
                    target = ProjectShare.ImportTarget.NewProject("深树副本"),
                    baseDate = LocalDate(2026, 12, 10),
                ),
                zone = zone,
                nowMillis = now + 1000L,
            )!!
            assertEquals(500, imported.importedSubtasks)
            val newTask = db.yiqi.tasksQueries.selectTasksByProject(imported.projectId).executeAsList().single()
            val newSubs = db.yiqi.subsQueries.selectForTask(newTask._id).executeAsList()
            assertEquals(500, newSubs.size)
            assertEquals(1, newSubs.count { it.parent_id == null })
        }
    }

    @Test
    fun tokenEncodeExtractDecodeAndMarkdownRender() {
        withDb { db ->
            val pId = ProjectActions.createProject(db, "口令测试项目", "简短说明", 0xFF4778E8L, targetDate = 20261225L, nowMillis = now)!!
            val tId = ProjectActions.addMainTask(db, pId, "发邮件确认", note = "抄送负责人", priority = 3L, due = day1Due, nowMillis = now)!!
            ProjectActions.addSubtask(db, tId, "准备附件", now, priority = 2L)

            val bundle = ProjectShare.exportFromDb(db, pId, zone = zone, nowMillis = now)!!
            val encoded = ProjectShare.encodeToken(bundle)
            assertTrue(encoded is ProjectShare.TokenEncodeResult.Success)
            val token = encoded.token
            assertTrue(token.startsWith(ProjectShare.TOKEN_PREFIX))

            val chatMsg = "这是项目结构，复制后打开意栖即可导入：\n$token\n谢谢！"
            assertEquals(token, ProjectShare.extractTokenFromText(chatMsg))
            val decoded = ProjectShare.decodeFromTextOrJson(chatMsg).getOrThrow()
            assertEquals("口令测试项目", decoded.project.title)
            assertEquals("准备附件", decoded.tasks.single().subtasks.single().title)

            val md = ProjectShare.renderMarkdown(bundle, zone)
            assertTrue(md.contains("# 口令测试项目"))
            assertTrue(md.contains("- [ ] 发邮件确认"))
            assertTrue(md.contains("  - [ ] 准备附件"))
            assertTrue(md.contains("2026-12-11 14:30"))
            assertEquals("口令测试项目.yiqi-project", ProjectShare.suggestedFileName("口令测试项目"))
            assertEquals("a_b_c.yiqi-project", ProjectShare.suggestedFileName("a/b:c"))
        }
    }

    @Test
    fun rejectsMalformedOversizedOrUnsupportedBundles() {
        assertTrue(ProjectShare.decodeJson("not json").isFailure)
        assertTrue(ProjectShare.decodeJson("""{"format":"other","version":1,"project":{"title":"x"}}""").isFailure)
        assertTrue(ProjectShare.decodeJson("""{"format":"${ProjectShare.FORMAT}","version":99,"project":{"title":"x"}}""").isFailure)
        assertTrue(ProjectShare.decodeJson("""{"format":"${ProjectShare.FORMAT}","version":1,"project":{"title":"  "}}""").isFailure)
        assertTrue(ProjectShare.decodeToken("yiqi://project/v1/not-valid-gzip").isFailure)
        assertNull(ProjectShare.extractTokenFromText("普通聊天文本，不含任何分享口令"))

        val hugeTasks = (1..(ProjectShare.MAX_TOTAL_NODES + 5)).joinToString(",") { """{"title":"t$it"}""" }
        val hugeJson = """{"format":"${ProjectShare.FORMAT}","version":1,"project":{"title":"大项目"},"tasks":[$hugeTasks]}"""
        assertTrue(ProjectShare.decodeJson(hugeJson).isFailure)
    }
}
