@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.CompletionFilter
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.notes.Markdown
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class DesktopUiRefinementTest {

    @Test
    fun dirtyTaskDrawerGuardsNewTaskAndReplacementDrawers() {
        assertTrue(shouldConfirmTaskReplacement(42L, true, -1L))
        assertTrue(shouldConfirmTaskReplacement(42L, true, 43L))
        assertTrue(shouldConfirmTaskReplacement(42L, true, null))
        assertFalse(shouldConfirmTaskReplacement(42L, true, 42L))
        assertFalse(shouldConfirmTaskReplacement(42L, false, -1L))
        assertFalse(shouldConfirmTaskReplacement(null, false, -1L))
    }

    @Test
    fun lowProjectWindowKeepsScrollableOverview() {
        val short = ProjectDetailLayoutPolicy.forViewport(460f, 776f, ProjectViewMode.LIST, overviewExpanded = true)
        assertTrue(short.allowOverviewExpanded)
        assertTrue(short.overviewMaxHeightDp >= 64f)
        assertTrue(short.overviewMaxHeightDp + short.minTaskAreaDp + 178f <= 460f)
    }

    @Test
    fun activeNoteSurvivesFocusAndResizeAndSavesActualEdits() {
        val now = System.currentTimeMillis()
        val previous = runCatching { DesktopApp.db }.getOrNull()
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            DesktopApp.db = db
            db.yiqi.listsQueries.insertList("工作笔记与个人收藏清单测试长标题", 0xFF4778E8L, 0L, 2L, "resize-list", now)
            val list = db.yiqi.listsQueries.selectAllLists().executeAsList().first { it.uuid == "resize-list" }
            val notes = db.yiqi.notesQueries
            notes.insertNote(list._id, "会议纪要", "正文", null, now, now, "resize-note", now)
            val id = notes.selectAllNotes().executeAsList().first { it.uuid == "resize-note" }._id
            notes.setNoteFormat(Markdown.FORMAT, now, id)
            DesktopApp.bump()
            val width = mutableStateOf(1074)
            val focus = mutableStateOf(false)
            val controller = NoteEditorController()
            val search = FocusRequester()
            val scene = ImageComposeScene(
                width = 1074, height = 720, density = Density(1f), coroutineContext = Dispatchers.Unconfined,
            ) {
                MaterialTheme(colorScheme = Pal.colorScheme(false)) {
                    Box(Modifier.width(width.value.dp)) {
                        NotesPane(
                            dark = false, listKey = "note:all", version = DesktopApp.dataVersion.value,
                            searchQuery = "", onSearchChange = {}, searchFocus = search,
                            focusMode = focus.value, onToggleFocusMode = { focus.value = !focus.value },
                            onEdit = {}, editorController = controller,
                        )
                    }
                }
            }
            try {
                var tick = 1_000_000_000L
                fun render() {
                    repeat(4) {
                        tick += 200_000_000L
                        scene.render(tick).close()
                    }
                }
                fun click(x: Float, y: Float) {
                    scene.sendPointerEvent(PointerEventType.Press, Offset(x, y))
                    scene.sendPointerEvent(PointerEventType.Release, Offset(x, y))
                    render()
                }
                render()
                click(825f, 48f) // 编辑
                click(406f, 159f) // H2
                assertTrue(controller.hasChanges)
                focus.value = true
                render()
                width.value = 776
                render()
                focus.value = false
                render()
                assertTrue(controller.hasChanges, "窄窗退出专注时必须保留草稿")
                width.value = 1074
                render()
                assertTrue(controller.hasChanges)
                assertNotNull(controller.commitSave).invoke(false)
                render()
                assertEquals("## 正文", notes.selectAllNotes().executeAsList().first { it._id == id }.body)
            } finally {
                scene.close()
            }
        } finally {
            if (previous != null) DesktopApp.db = previous
            driver.close()
        }
    }

    @Test
    fun tasksToolbarLayoutAdaptsAcrossDesktopWidths() {
        val narrow = resolveTasksToolbarLayout(520f, isPlanView = false)
        assertTrue(narrow.compactSearch)
        assertTrue(narrow.compactActions)

        val mid = resolveTasksToolbarLayout(660f, isPlanView = false)
        assertTrue(mid.compactSearch)
        assertFalse(mid.compactActions)

        val wide = resolveTasksToolbarLayout(1000f, isPlanView = false)
        assertFalse(wide.compactSearch)
        assertFalse(wide.compactActions)

        val planMid = resolveTasksToolbarLayout(760f, isPlanView = true)
        assertTrue(planMid.compactSearch)
        assertFalse(planMid.compactActions)

        val planWide = resolveTasksToolbarLayout(900f, isPlanView = true)
        assertFalse(planWide.compactSearch)
        assertFalse(planWide.compactActions)
    }

    @Test
    fun taskFilterSummaryCountsAndBuildsRemovableTags() {
        val empty = summarizeTaskFilters(TaskGrouper.TaskFilterSpec())
        assertTrue(empty.isDefault)
        assertEquals(0, empty.activeCount)
        assertTrue(empty.tags.isEmpty())

        val spec = TaskGrouper.TaskFilterSpec(
            projectId = 7L,
            onlyNoProject = false,
            priority = 3L,
            onlyWithReminders = true,
            onlyWithSubtasks = true,
            completionFilter = CompletionFilter.INCOMPLETE,
        )
        val summary = summarizeTaskFilters(spec, projectName = "产品发布")
        assertFalse(summary.isDefault)
        assertEquals(5, summary.activeCount)
        assertEquals(
            listOf("项目：产品发布", "高优先级", "有提醒", "有子任务", "未完成"),
            summary.tags.map { it.label },
        )

        val noProj = summarizeTaskFilters(TaskGrouper.TaskFilterSpec(onlyNoProject = true))
        assertEquals(1, noProj.activeCount)
        assertEquals("无项目", noProj.tags.single().label)
    }

    @Test
    fun taskEmptyKindNeverMisreportsEmptyWhenFilteredOrSearching() {
        assertEquals(
            TaskEmptyKind.NO_TASKS,
            resolveTaskEmptyKind("today", "", hasActiveFilters = false, totalInViewBeforeFilterAndSearch = 0, visibleTaskCount = 0, allCompletedInView = false),
        )
        assertEquals(
            TaskEmptyKind.NO_FILTER_MATCH,
            resolveTaskEmptyKind("today", "", hasActiveFilters = true, totalInViewBeforeFilterAndSearch = 8, visibleTaskCount = 0, allCompletedInView = false),
        )
        assertEquals(
            TaskEmptyKind.NO_SEARCH_MATCH,
            resolveTaskEmptyKind("today", "会议", hasActiveFilters = false, totalInViewBeforeFilterAndSearch = 8, visibleTaskCount = 0, allCompletedInView = false),
        )
        assertEquals(
            TaskEmptyKind.NO_SEARCH_AND_FILTER_MATCH,
            resolveTaskEmptyKind("today", "会议", hasActiveFilters = true, totalInViewBeforeFilterAndSearch = 8, visibleTaskCount = 0, allCompletedInView = false),
        )
        assertEquals(
            TaskEmptyKind.ALL_COMPLETED,
            resolveTaskEmptyKind("today", "", hasActiveFilters = false, totalInViewBeforeFilterAndSearch = 4, visibleTaskCount = 0, allCompletedInView = true),
        )
    }

    @Test
    fun quickAddExpansionAndPresetSummaryRespectMenusAndProjectDefaults() {
        assertFalse(shouldExpandQuickAddControls(focused = false, hasText = false, hasNonDefaultPreset = false, menuOpen = false, autocompleteVisible = false))
        assertTrue(shouldExpandQuickAddControls(focused = true, hasText = false, hasNonDefaultPreset = false, menuOpen = false, autocompleteVisible = false))
        assertTrue(shouldExpandQuickAddControls(focused = false, hasText = true, hasNonDefaultPreset = false, menuOpen = false, autocompleteVisible = false))
        assertTrue(shouldExpandQuickAddControls(focused = false, hasText = false, hasNonDefaultPreset = true, menuOpen = false, autocompleteVisible = false))
        // 失焦打开日期/项目菜单时绝不可提前收起
        assertTrue(shouldExpandQuickAddControls(focused = false, hasText = false, hasNonDefaultPreset = false, menuOpen = true, autocompleteVisible = false))
        assertTrue(shouldExpandQuickAddControls(focused = false, hasText = false, hasNonDefaultPreset = false, menuOpen = false, autocompleteVisible = true))

        assertNull(quickAddPresetSummary(isProjectScope = false, dayMode = 0, projectName = null))
        assertEquals("明天 · 发布", quickAddPresetSummary(isProjectScope = false, dayMode = 1, projectName = "发布"))
        assertNull(quickAddPresetSummary(isProjectScope = true, dayMode = 0, projectName = null))
        assertEquals("今天", quickAddPresetSummary(isProjectScope = true, dayMode = 1, projectName = null))
    }

    @Test
    fun sidebarSelectionAndFocusModePreservePreferences() {
        assertTrue(isSidebarHabitsActive("habits"))
        assertFalse(isSidebarHabitsActive("tasks"))
        assertTrue(isSidebarProjectsOverviewActive("projects", null))
        assertFalse(isSidebarProjectsOverviewActive("projects", 3L))
        assertTrue(isSidebarProjectActive("projects", 3L, 3L))
        assertFalse(isSidebarProjectActive("projects", 4L, 3L))

        val normal = computeAdaptiveShellLayout(1280f, userCollapsedSidebar = false, drawerOpen = false, sidebarWidthOverrideDp = 240f)
        assertEquals(240, normal.sidebarWidthDp)
        val focus = computeAdaptiveShellLayout(1280f, userCollapsedSidebar = false, drawerOpen = true, sidebarWidthOverrideDp = 240f, focusMode = true)
        assertEquals(0, focus.sidebarWidthDp)
        assertEquals(0, focus.drawerWidthDp)
        assertEquals(1280, focus.contentWidthDp)
        assertFalse(focus.drawerOverlay)
        // 退出专注模式后恢复用户原本的宽度偏好
        val restored = computeAdaptiveShellLayout(1280f, userCollapsedSidebar = false, drawerOpen = false, sidebarWidthOverrideDp = 240f, focusMode = false)
        assertEquals(240, restored.sidebarWidthDp)

        val session = NoteFocusSession()
        val entered = session.enter(42L)
        assertTrue(entered.active)
        assertEquals(42L, entered.savedNoteId)
        val exited = entered.exit()
        assertFalse(exited.active)
        assertEquals(42L, exited.savedNoteId)
    }

    @Test
    fun projectDetailViewportPolicyProtectsWorkspaceHeight() {
        val small = ProjectDetailLayoutPolicy.forViewport(520f, 720f, ProjectViewMode.LIST, overviewExpanded = false)
        assertTrue(small.compactHeader)
        assertTrue(small.minTaskAreaDp >= 200f)

        val hd = ProjectDetailLayoutPolicy.forViewport(720f, 1080f, ProjectViewMode.LIST, overviewExpanded = false)
        assertFalse(hd.compactHeader)
        assertTrue(hd.allowOverviewExpanded)
        assertTrue(hd.minTaskAreaDp >= 720f * 0.65f)

        val board = ProjectDetailLayoutPolicy.forViewport(720f, 1080f, ProjectViewMode.KANBAN, overviewExpanded = true)
        assertNotNull(board.overviewMaxHeightDp)
        assertTrue(board.overviewMaxHeightDp <= 220f)
    }

    @Test
    fun settingsCategoriesAndSubtleSurfaceContrastPass() {
        assertEquals(7, SettingsCategory.entries.size)
        assertFalse(isWideSettingsLayout(720f))
        assertTrue(isWideSettingsLayout(780f))
        assertTrue(isWideSettingsLayout(1280f))

        for (dark in listOf(false, true)) {
            val scheme = Pal.colorScheme(dark)
            val subtleBgs = listOf(
                "subtle" to Pal.subtleSurfaceBg(dark),
                "hover" to Pal.hoverSurfaceBg(dark),
                "pressed" to Pal.pressedSurfaceBg(dark),
            )
            for ((name, bg) in subtleBgs) {
                val rPrimary = WcagContrast.contrastRatio(scheme.onSurface, bg)
                val rVariant = WcagContrast.contrastRatio(scheme.onSurfaceVariant, bg)
                assertTrue(rPrimary >= 4.5, "dark=$dark $name onSurface contrast=$rPrimary < 4.5")
                assertTrue(rVariant >= 4.5, "dark=$dark $name onSurfaceVariant contrast=$rVariant < 4.5")
            }
        }
    }

    @Test
    fun offscreenRenderRefinedPanesAcrossResolutionsAndDensities() {
        val now = 1_797_000_000_000L
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val prevDbInitialized = runCatching { DesktopApp.db }.getOrNull()
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            DesktopApp.db = db
            val pid = ProjectActions.createProject(db, "演示项目", color = 0xFF4778E8L, nowMillis = now)!!
            ProjectActions.addMainTask(db, pid, "待规划任务", priority = 2L, due = null, nowMillis = now + 1)
            ProjectActions.addMainTask(db, pid, "今日重点任务", priority = 3L, due = now + 3_600_000L, nowMillis = now + 2)
            DesktopApp.bump()

            val cases = listOf(
                Triple(840, 580, 1.0f),
                Triple(1280, 720, 1.0f),
                Triple(1280, 720, 1.25f),
                Triple(1280, 720, 1.5f),
                Triple(1920, 1080, 1.0f),
            )
            for ((w, h, d) in cases) {
                for (dark in listOf(false, true)) {
                    val scene = ImageComposeScene(
                        width = w,
                        height = h,
                        density = Density(d),
                        coroutineContext = Dispatchers.Unconfined,
                    ) {
                        MaterialTheme(colorScheme = Pal.colorScheme(dark)) {
                            TasksPane(
                                dark = dark,
                                listKey = "today",
                                version = DesktopApp.dataVersion.value,
                                searchQuery = "",
                                onSearchChange = {},
                                searchFocus = FocusRequester(),
                                onEdit = { _, _, _ -> },
                            )
                        }
                    }
                    try {
                        scene.render(1_000_000_000L).close()
                        scene.render(1_200_000_000L).close()
                    } finally {
                        scene.close()
                    }
                }
            }
        } finally {
            if (prevDbInitialized != null) {
                DesktopApp.db = prevDbInitialized
            }
            driver.close()
        }
    }

    @Test
    fun offscreenRenderSecondaryAndDetailPanes() {
        val now = 1_797_000_000_000L
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val prevDbInitialized = runCatching { DesktopApp.db }.getOrNull()
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            DesktopApp.db = db
            val pid = ProjectActions.createProject(db, "演示项目", color = 0xFF4778E8L, nowMillis = now)!!
            ProjectActions.addMainTask(db, pid, "待规划任务", priority = 2L, due = null, nowMillis = now + 1)
            ProjectActions.addMainTask(db, pid, "已排期任务", priority = 3L, due = now + 3_600_000L, nowMillis = now + 2)
            db.yiqi.ideasQueries.insertIdea("一个新灵感", now, "idea-uuid-1", now)
            db.yiqi.habitsQueries.insertHabit(
                title = "晨读 20 分钟",
                description = "",
                icon = 0L,
                color = 0xFF10B981L,
                period_tag = 1L,
                freq_type = 1L,
                freq_value = 1L,
                target_count = 1L,
                unit = "次",
                remind_time = null,
                start_date = now,
                archived = 0L,
                sort = 0L,
                created = now,
                uuid = "habit-uuid-1",
                updated_at = now,
            )
            db.yiqi.listsQueries.insertList("工作笔记", 0xFF4778E8L, 0L, 1L, "list-uuid-1", now)
            val listId = db.yiqi.listsQueries.selectAllLists().executeAsList().first()._id
            db.yiqi.notesQueries.insertNote(listId, "会议纪要", "# 议程\n- 优化桌面端", null, now, now, "note-uuid-1", now)
            DesktopApp.bump()

            val cases = listOf(840 to 580, 1280 to 720)
            val version = DesktopApp.dataVersion.value

            fun renderOnce(w: Int, h: Int, dark: Boolean, content: @androidx.compose.runtime.Composable () -> Unit) {
                val scene = ImageComposeScene(
                    width = w,
                    height = h,
                    density = Density(1f),
                    coroutineContext = Dispatchers.Unconfined,
                ) {
                    MaterialTheme(colorScheme = Pal.colorScheme(dark)) { content() }
                }
                try {
                    scene.render(1_000_000_000L).close()
                    scene.render(1_200_000_000L).close()
                } finally {
                    scene.close()
                }
            }

            for ((w, h) in cases) {
                for (dark in listOf(false, true)) {
                    renderOnce(w, h, dark) {
                        ProjectsPane(
                            dark = dark,
                            version = version,
                            searchQuery = "",
                            onSearchChange = {},
                            searchFocus = FocusRequester(),
                            focusedTaskId = null,
                            onFocusTaskChange = {},
                            onEditTask = { _, _, _, _ -> },
                            selectedProjectId = null,
                        )
                    }
                    renderOnce(w, h, dark) {
                        ProjectsPane(
                            dark = dark,
                            version = version,
                            searchQuery = "",
                            onSearchChange = {},
                            searchFocus = FocusRequester(),
                            focusedTaskId = null,
                            onFocusTaskChange = {},
                            onEditTask = { _, _, _, _ -> },
                            selectedProjectId = pid,
                        )
                    }
                    renderOnce(w, h, dark) {
                        NotesPane(
                            dark = dark,
                            listKey = "all",
                            version = version,
                            searchQuery = "",
                            onSearchChange = {},
                            searchFocus = FocusRequester(),
                            focusMode = false,
                            onEdit = {},
                        )
                    }
                    renderOnce(w, h, dark) {
                        NotesPane(
                            dark = dark,
                            listKey = "all",
                            version = version,
                            searchQuery = "",
                            onSearchChange = {},
                            searchFocus = FocusRequester(),
                            focusMode = true,
                            onEdit = {},
                        )
                    }
                    renderOnce(w, h, dark) {
                        IdeasPane(
                            dark = dark,
                            version = version,
                            searchQuery = "",
                            onSearchChange = {},
                            searchFocus = FocusRequester(),
                            quickAddFocus = FocusRequester(),
                            focusSignal = 0L,
                            onConvertToTask = { _, _, _ -> },
                            onConvertToHabit = {},
                            onOpenNote = {},
                        )
                    }
                    renderOnce(w, h, dark) {
                        HabitsPane(
                            dark = dark,
                            version = version,
                            filterMode = 0,
                            onEdit = {},
                            onOpenDetail = {},
                        )
                    }
                    renderOnce(w, h, dark) {
                        CalendarPane(
                            dark = dark,
                            version = version,
                            onEdit = { _, _ -> },
                        )
                    }
                }
            }
        } finally {
            if (prevDbInitialized != null) {
                DesktopApp.db = prevDbInitialized
            }
            driver.close()
        }
    }

    @Test
    fun brandWindowIconsAndVectorMatchOfficialIconSpec() {
        val expectedSizes = listOf(16, 20, 24, 32, 48, 64)
        val icons = renderBrandWindowIcons()
        assertEquals(expectedSizes.size, icons.size)
        icons.zip(expectedSizes).forEach { (img, size) ->
            val bi = img as java.awt.image.BufferedImage
            assertEquals(size, bi.width)
            assertEquals(size, bi.height)
            val topCenter = bi.getRGB(size / 2, 1)
            val r = (topCenter shr 16) and 0xFF
            val g = (topCenter shr 8) and 0xFF
            val b = topCenter and 0xFF
            assertTrue(b > r && b > 180, "size=$size topCenter rgb=($r,$g,$b) should be official brand blue")
            assertTrue(g in 110..150, "size=$size topCenter rgb=($r,$g,$b) should match #4F83F2 gradient")
        }
        assertEquals(1024f, IcBrandMark.viewportWidth)
        assertEquals(1024f, IcBrandMark.viewportHeight)
    }
}
