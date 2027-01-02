package io.github.wufei.yiqi.desktop

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.*
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.notes.IdeaActions
import io.github.wufei.yiqi.notes.NoteUtils
import kotlinx.datetime.*
import kotlin.test.*

class DesktopWorkflowTest {
    private val date = LocalDate(2026, 12, 26)
    private val now = TaskTime.defaultDateDueMillis(date, desktopZone)

    @Test fun responsiveWidthsAndCalendarPosition() {
        assertEquals(listOf(1, 2, 2, 3), listOf(699f, 700f, 1039f, 1040f).map(::habitColumnCount))
        assertTrue(showTodayOverview(1300f, "today", false, true))
        assertFalse(showTodayOverview(1299f, "today", false, true))
        assertFalse(showTodayOverview(1600f, "today", true, true))
        assertFalse(showTodayOverview(1600f, "today", false, false))
        assertFalse(showTodayOverview(1600f, "week", false, true))
        assertEquals(680f, timelineStartMinute(true, 780, 420, 300f))
        assertEquals(375f, timelineStartMinute(false, 780, 420, 300f))
        assertEquals(0f, timelineStartMinute(true, 15, null, 600f))
        assertEquals("今天暂无安排", taskListEmptyText("today", ""))
        assertEquals(listOf(SettingsCategory.APPEARANCE), matchingSettings("字号"))
        assertTrue(matchingSettings("vrm").isEmpty())
        assertEquals(listOf(SettingsCategory.BACKUP), matchingSettings("zip"))
    }

    @Test fun searchAndViewsSurviveMoreThanTwentyMatchesAndProjectIdChanges() {
        val db = SchemaMigrations.openAndMigrate(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY), now)
        try {
            val pid = ProjectActions.createProject(db, "冬季活动", color = 1L, nowMillis = now)!!
            repeat(25) { index ->
                ProjectActions.addMainTask(db, pid, "活动 $index", due = now + index * 86400000L, nowMillis = now)
            }
            val matches = NoteUtils.searchAcrossDomains(db, "活动", Int.MAX_VALUE)
            assertEquals(25, matches.tasks.size)
            assertEquals("活动 0", rankSearchTasks(matches.tasks, "活动", now).first().title)
            assertEquals("活动 24", rankSearchTasks(matches.tasks, "活动 24", now).first().title)
            val p = matches.projects.single()
            val view = SavedTaskView("会议", "week", "活动", TaskFilterSpec(priority = 3, onlyWithReminders = true), p.uuid)
            assertEquals(listOf(view), SavedTaskViews.decode(SavedTaskViews.encode(listOf(view))))
            assertTrue(SavedTaskViews.decode("invalid").isEmpty())
            assertNull(view.resolve(emptyList()))
            assertEquals(72L, view.resolve(listOf(p.copy(_id = 72L)))?.projectId)
        } finally { db.driver.close() }
    }

    @Test fun crossProjectGroupsExcludeArchivedDoneAndEighthDay() {
        val db = SchemaMigrations.openAndMigrate(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY), now)
        try {
            val a = ProjectActions.createProject(db, "设计", color = 1L, nowMillis = now)!!
            val b = ProjectActions.createProject(db, "发布", color = 2L, nowMillis = now)!!
            val c = ProjectActions.createProject(db, "历史", color = 3L, nowMillis = now)!!
            val draft = ProjectActions.addMainTask(db, a, "提案", due = null, nowMillis = now)!!
            ProjectActions.setTaskExecStatus(db, draft, ProjectMath.TaskExecStatus.WAITING, now)
            val done = ProjectActions.addMainTask(db, a, "完成", due = null, nowMillis = now)!!
            ProjectActions.setMainTaskDone(db, done, true, now)
            ProjectActions.addMainTask(db, c, "过往", due = null, nowMillis = now)
            ProjectActions.setProjectStatus(db, c, ProjectMath.ProjectStatus.ARCHIVED, now)
            for (i in 6..7) {
                ProjectActions.addMainTask(db, b, "交付$i", due = TaskTime.defaultDateDueMillis(date.plus(DatePeriod(days = i)), desktopZone), nowMillis = now)
            }
            val snap = DesktopDataCache.loadSnapshot(db, 1L)
            val projects = ExplicitProjectModel.summarizeProjects(snap.allProjects, snap.aliveTasks, snap.aliveSubs, desktopZone, now)
            val results = crossProjectTasks(projects, "", date)
            assertEquals(draft, results.getValue(CrossProjectView.UNSCHEDULED).single().task._id)
            assertEquals(draft, results.getValue(CrossProjectView.WAITING).single().task._id)
            assertEquals("交付6", results.getValue(CrossProjectView.UPCOMING).single().task.title)
            assertTrue(crossProjectTasks(projects, "发布", date).getValue(CrossProjectView.UNSCHEDULED).isEmpty())
        } finally { db.driver.close() }
    }
}
