@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectShare
import io.github.wufei.yiqi.db.SchemaMigrations
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class ProjectShareDesktopTest {

    private val zone = TimeZone.of("Asia/Shanghai")
    private val now = LocalDateTime(2027, 1, 2, 10, 0).toInstant(zone).toEpochMilliseconds()
    private val due = LocalDateTime(2027, 1, 4, 15, 0).toInstant(zone).toEpochMilliseconds()

    @Test
    fun importedProjectAppearsInExplicitProjectModelAndMatchesHierarchyGraph() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            val srcId = ProjectActions.createProject(db, "桌面导出项目", "协作测试", 0xFF4778E8L, nowMillis = now)!!
            val tId = ProjectActions.addMainTask(db, srcId, "前端联调", priority = 3L, due = due, nowMillis = now)!!
            val s1 = ProjectActions.addSubtask(db, tId, "接口校验", now, priority = 2L)!!
            ProjectActions.addSubtask(db, tId, "异常文案", now, parentId = s1, priority = 0L)

            val bundle = ProjectShare.exportFromDb(db, srcId, zone = zone, nowMillis = now)!!
            val token = (ProjectShare.encodeToken(bundle) as ProjectShare.TokenEncodeResult.Success).token
            val decoded = ProjectShare.decodeFromTextOrJson("发给你：\n$token").getOrThrow()

            val res = ProjectShare.importIntoDb(
                db = db,
                bundle = decoded,
                options = ProjectShare.ImportOptions(
                    target = ProjectShare.ImportTarget.NewProject(
                        title = "接收项目",
                        description = decoded.project.description,
                        color = decoded.project.color,
                        icon = decoded.project.icon,
                    ),
                    dateStrategy = ProjectShare.ImportDateStrategy.KEEP_ORIGINAL,
                    baseDate = LocalDate(2027, 1, 2),
                ),
                zone = zone,
                nowMillis = now + 5_000L,
            )
            assertNotNull(res)
            val summaries = ExplicitProjectModel.summarizeProjects(
                db.yiqi.projectsQueries.selectAllProjects().executeAsList(),
                db.yiqi.tasksQueries.selectAllTasks().executeAsList(),
                db.yiqi.subsQueries.selectAllSubs().executeAsList(),
                zone,
                now,
            )
            val importedSummary = summaries.first { it.summary.project._id == res.projectId }
            assertEquals("接收项目", importedSummary.summary.project.title)
            assertEquals(1, importedSummary.summary.totalTasks)
            assertEquals(2, importedSummary.summary.totalSubs)

            val graph = ProjectGraphLayout.computeForProjects(listOf(importedSummary), emptySet(), res.projectId)
            assertEquals(1, graph.nodes.count { it.kind == GraphNodeKind.PROJECT_GROUP })
            assertEquals(1, graph.nodes.count { it.kind == GraphNodeKind.TASK })
            assertEquals(2, graph.nodes.count { it.kind == GraphNodeKind.SUBTASK })
            assertTrue(graph.nodes.none { it.kind == GraphNodeKind.ADD_SUBTASK })
        } finally {
            driver.close()
        }
    }
}
