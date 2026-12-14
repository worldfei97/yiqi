@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.db.SchemaMigrations
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class Phase3ShellLayoutTest {

    private val now = 1_797_000_000_000L

    @Test
    fun fourTierBreakpointsCoverDesktopWidths() {
        val widths = listOf(840f, 959f, 960f, 1024f, 1199f, 1200f, 1280f, 1439f, 1440f, 1920f, 2560f)
        for (w in widths) {
            val compact = w < 1200f
            val sidebar = when {
                compact -> 64
                w >= 1440f -> 220
                else -> 200
            }
            val drawer = if (w >= 1440f) 420 else 360

            val closed = computeAdaptiveShellLayout(w, userCollapsedSidebar = false, drawerOpen = false)
            assertEquals(compact, closed.sidebarCompact, "compact @ $w")
            assertEquals(sidebar, closed.sidebarWidthDp, "sidebar @ $w")
            assertFalse(closed.drawerOverlay, "closed overlay @ $w")
            assertEquals(0, closed.drawerWidthDp, "closed drawer @ $w")
            assertEquals(w.toInt() - sidebar, closed.contentWidthDp, "closed content @ $w")
            assertTrue(closed.contentWidthDp >= 520, "closed content >=520 @ $w")

            val open = computeAdaptiveShellLayout(w, userCollapsedSidebar = false, drawerOpen = true)
            assertEquals(compact, open.sidebarCompact, "open compact @ $w")
            assertEquals(sidebar, open.sidebarWidthDp, "open sidebar @ $w")
            val expectedOverlay = w < 960f
            assertEquals(expectedOverlay, open.drawerOverlay, "overlay @ $w")
            assertEquals(drawer, open.drawerWidthDp, "drawer @ $w")
            val expectedContent = if (expectedOverlay) w.toInt() - sidebar else w.toInt() - sidebar - drawer
            assertEquals(expectedContent, open.contentWidthDp, "open content @ $w")
            assertTrue(open.contentWidthDp >= DesignTokens.MAIN_CONTENT_MIN_DOCKED_DP.toInt(), "open content >=520 @ $w")

            val userCollapsedOpen = computeAdaptiveShellLayout(w, userCollapsedSidebar = true, drawerOpen = true)
            assertEquals(64, userCollapsedOpen.sidebarWidthDp, "user collapsed sidebar @ $w")
            assertTrue(userCollapsedOpen.contentWidthDp >= 520, "user collapsed content >=520 @ $w")
        }
    }

    @Test
    fun sidebarAndDrawerOverridesAreClamped() {
        // 非紧凑展开态：侧栏 180..320dp
        assertEquals(180, computeAdaptiveShellLayout(1440f, false, false, sidebarWidthOverrideDp = 90f).sidebarWidthDp)
        assertEquals(320, computeAdaptiveShellLayout(1440f, false, false, sidebarWidthOverrideDp = 999f).sidebarWidthDp)
        assertEquals(260, computeAdaptiveShellLayout(1440f, false, false, sidebarWidthOverrideDp = 260f).sidebarWidthDp)
        assertEquals(260, computeAdaptiveShellLayout(1280f, false, false, sidebarWidthOverrideDp = 260f).sidebarWidthDp)
        // 紧凑态与用户收起态忽略自定义宽度
        assertEquals(64, computeAdaptiveShellLayout(1199f, false, false, sidebarWidthOverrideDp = 280f).sidebarWidthDp)
        assertEquals(64, computeAdaptiveShellLayout(1440f, true, false, sidebarWidthOverrideDp = 280f).sidebarWidthDp)

        // 详情栏 320..540dp
        assertEquals(320, computeAdaptiveShellLayout(1920f, false, true, drawerWidthOverrideDp = 100f).drawerWidthDp)
        assertEquals(540, computeAdaptiveShellLayout(1920f, false, true, drawerWidthOverrideDp = 999f).drawerWidthDp)
        assertEquals(460, computeAdaptiveShellLayout(1920f, false, true, drawerWidthOverrideDp = 460f).drawerWidthDp)
        assertEquals(460, computeAdaptiveShellLayout(840f, false, true, drawerWidthOverrideDp = 460f).drawerWidthDp)
        val overlayAt840 = computeAdaptiveShellLayout(840f, false, true, drawerWidthOverrideDp = 999f)
        assertTrue(overlayAt840.drawerOverlay)
        assertTrue(overlayAt840.drawerWidthDp <= (840f - 48f).toInt())
        assertTrue(overlayAt840.contentWidthDp >= 520)

        // 边界组合：1200 - 320 - 360 = 520 恰好可停靠；再宽即回退覆盖式
        val exactDock = computeAdaptiveShellLayout(1200f, false, true, sidebarWidthOverrideDp = 320f, drawerWidthOverrideDp = 360f)
        assertFalse(exactDock.drawerOverlay)
        assertEquals(520, exactDock.contentWidthDp)
        val fallback = computeAdaptiveShellLayout(1200f, false, true, sidebarWidthOverrideDp = 320f, drawerWidthOverrideDp = 540f)
        assertTrue(fallback.drawerOverlay)
        assertEquals(880, fallback.contentWidthDp)
        assertTrue(fallback.contentWidthDp >= 520)
    }

    @Test
    fun wideningBothSidebarAndDrawerFallsBackToOverlayWithReadableContent() {
        val cases = listOf(
            Triple(840f, 320f, 540f),
            Triple(959f, 320f, 540f),
            Triple(960f, 320f, 540f),
            Triple(1024f, 320f, 540f),
            Triple(1100f, 320f, 540f),
            Triple(1200f, 320f, 540f),
            Triple(1280f, 320f, 540f),
        )
        for ((w, sidebarOverride, drawerOverride) in cases) {
            val layout = computeAdaptiveShellLayout(
                windowWidthDp = w,
                userCollapsedSidebar = false,
                drawerOpen = true,
                sidebarWidthOverrideDp = sidebarOverride,
                drawerWidthOverrideDp = drawerOverride,
            )
            assertTrue(layout.drawerOverlay, "expected overlay @ $w with sidebar=$sidebarOverride drawer=$drawerOverride")
            assertTrue(layout.contentWidthDp >= 520, "content >=520 @ $w -> ${layout.contentWidthDp}")
            assertTrue(layout.drawerWidthDp in 320..540)
            assertTrue(layout.sidebarWidthDp == 64 || layout.sidebarWidthDp in 180..320)
        }
    }

    @Test
    fun exhaustiveWidthsAndOverridesNeverSqueezeContentBelow520() {
        var w = 840f
        while (w <= 2560f) {
            val sidebarOverrides = listOf<Float?>(null, 180f, 320f)
            val drawerOverrides = listOf<Float?>(null, 320f, 540f)
            for (collapsed in listOf(false, true)) {
                for (drawerOpen in listOf(false, true)) {
                    for (sidebarOverride in sidebarOverrides) {
                        for (drawerOverride in drawerOverrides) {
                            val layout = computeAdaptiveShellLayout(
                                windowWidthDp = w,
                                userCollapsedSidebar = collapsed,
                                drawerOpen = drawerOpen,
                                sidebarWidthOverrideDp = sidebarOverride,
                                drawerWidthOverrideDp = drawerOverride,
                            )
                            assertTrue(
                                layout.contentWidthDp >= 520,
                                "width=$w collapsed=$collapsed drawerOpen=$drawerOpen sidebar=$sidebarOverride drawer=$drawerOverride -> ${layout.contentWidthDp}",
                            )
                            assertTrue(layout.sidebarWidthDp == 64 || layout.sidebarWidthDp in 180..320)
                            if (drawerOpen) {
                                assertTrue(layout.drawerWidthDp in 320..540)
                                if (layout.drawerOverlay) {
                                    assertTrue(layout.drawerWidthDp <= (w - 48f).coerceAtLeast(300f).toInt())
                                }
                            } else {
                                assertEquals(0, layout.drawerWidthDp)
                            }
                        }
                    }
                }
            }
            w += 8f
        }
    }

    @Test
    fun desktopAppLayoutPreferencesAndProjectReorderConsistency() {
        val settingsFile = File(DesktopApp.dataDir, "settings.properties")
        val originalBytes = if (settingsFile.exists()) settingsFile.readBytes() else null
        val savedSidebar = DesktopApp.sidebarWidthOverrideDp.value
        val savedDrawer = DesktopApp.drawerWidthOverrideDp.value
        val savedCollapsed = DesktopApp.sidebarCollapsedState.value
        try {
            DesktopApp.setSidebarWidthDp(250f)
            assertEquals(250f, DesktopApp.sidebarWidthOverrideDp.value)
            DesktopApp.setSidebarWidthDp(999f)
            assertEquals(320f, DesktopApp.sidebarWidthOverrideDp.value)
            DesktopApp.setSidebarWidthDp(10f)
            assertEquals(180f, DesktopApp.sidebarWidthOverrideDp.value)
            DesktopApp.setDrawerWidthDp(400f)
            assertEquals(400f, DesktopApp.drawerWidthOverrideDp.value)
            DesktopApp.setDrawerWidthDp(999f)
            assertEquals(540f, DesktopApp.drawerWidthOverrideDp.value)
            DesktopApp.setDrawerWidthDp(10f)
            assertEquals(320f, DesktopApp.drawerWidthOverrideDp.value)
            DesktopApp.setSidebarCollapsed(true)
            assertTrue(DesktopApp.sidebarCollapsedState.value)

            val custom = computeAdaptiveShellLayout(
                windowWidthDp = 1280f,
                userCollapsedSidebar = DesktopApp.sidebarCollapsedState.value,
                drawerOpen = true,
                sidebarWidthOverrideDp = DesktopApp.sidebarWidthOverrideDp.value,
                drawerWidthOverrideDp = DesktopApp.drawerWidthOverrideDp.value,
            )
            assertEquals(64, custom.sidebarWidthDp)

            DesktopApp.resetLayoutDefaults()
            assertNull(DesktopApp.sidebarWidthOverrideDp.value)
            assertNull(DesktopApp.drawerWidthOverrideDp.value)
            assertFalse(DesktopApp.sidebarCollapsedState.value)
            val restored = computeAdaptiveShellLayout(
                windowWidthDp = 1440f,
                userCollapsedSidebar = DesktopApp.sidebarCollapsedState.value,
                drawerOpen = true,
                sidebarWidthOverrideDp = DesktopApp.sidebarWidthOverrideDp.value,
                drawerWidthOverrideDp = DesktopApp.drawerWidthOverrideDp.value,
            )
            assertEquals(220, restored.sidebarWidthDp)
            assertEquals(420, restored.drawerWidthDp)
            assertFalse(restored.drawerOverlay)
            assertEquals(800, restored.contentWidthDp)
        } finally {
            DesktopApp.sidebarWidthOverrideDp.value = savedSidebar
            DesktopApp.drawerWidthOverrideDp.value = savedDrawer
            DesktopApp.sidebarCollapsedState.value = savedCollapsed
            if (originalBytes != null) settingsFile.writeBytes(originalBytes) else settingsFile.delete()
        }

        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            repeat(10) { i ->
                ProjectActions.createProject(
                    db = db,
                    title = "侧栏项目-${i + 1}",
                    description = "",
                    color = Pal.listColors[i % Pal.listColors.size].let { projectColorLong(it) },
                    pin = if (i < 2) 1L else 0L,
                    nowMillis = now + i,
                )
            }
            fun activeSorted() = ProjectMath.sortProjects(
                db.yiqi.projectsQueries.selectAliveProjects().executeAsList()
                    .filter { it.status == ProjectMath.ProjectStatus.ACTIVE },
            )
            val initial = activeSorted()
            assertEquals(10, initial.size)
            assertEquals(8, initial.take(8).size)

            // 模拟侧栏「我的项目」列表内垂直拖动：仅在同置顶桶内调整顺序
            val reordered = initial.toMutableList()
            val from = 5
            val to = 2
            val moved = reordered.removeAt(from)
            reordered.add(to, moved)
            ProjectActions.reorderProjects(db, reordered.map { it._id }, now + 100L)
            assertEquals(reordered.map { it._id }, activeSorted().map { it._id })
            assertEquals(initial.take(2).map { it._id }, activeSorted().take(2).map { it._id })

            val firstEight = activeSorted().take(8)
            assertEquals(reordered.take(8).map { it._id }, firstEight.map { it._id })
        } finally {
            driver.close()
        }
    }
}
