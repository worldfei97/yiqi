package io.github.wufei.yiqi.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Phase1LayoutProtectionTest {

    private val widths = listOf(840f, 960f, 1024f, 1200f, 1280f, 1440f, 1920f)

    @Test
    fun narrowWindowsAutoCompactSidebarAndOverlayDrawer() {
        val w840 = computeAdaptiveShellLayout(840f, userCollapsedSidebar = false, drawerOpen = true)
        assertTrue(w840.sidebarCompact)
        assertEquals(64, w840.sidebarWidthDp)
        assertTrue(w840.drawerOverlay)
        assertEquals(776, w840.contentWidthDp)
        assertEquals(360, w840.drawerWidthDp)
        assertTrue(w840.contentWidthDp >= 520)

        val w959 = computeAdaptiveShellLayout(959f, userCollapsedSidebar = false, drawerOpen = true)
        assertTrue(w959.sidebarCompact)
        assertEquals(64, w959.sidebarWidthDp)
        assertTrue(w959.drawerOverlay)
        assertEquals(895, w959.contentWidthDp)
        assertEquals(360, w959.drawerWidthDp)

        val w960 = computeAdaptiveShellLayout(960f, userCollapsedSidebar = false, drawerOpen = true)
        assertTrue(w960.sidebarCompact)
        assertEquals(64, w960.sidebarWidthDp)
        assertFalse(w960.drawerOverlay)
        assertEquals(536, w960.contentWidthDp)
        assertEquals(360, w960.drawerWidthDp)

        val w1024 = computeAdaptiveShellLayout(1024f, userCollapsedSidebar = false, drawerOpen = true)
        assertTrue(w1024.sidebarCompact)
        assertEquals(64, w1024.sidebarWidthDp)
        assertFalse(w1024.drawerOverlay)
        assertEquals(600, w1024.contentWidthDp)

        val w1200 = computeAdaptiveShellLayout(1200f, userCollapsedSidebar = false, drawerOpen = true)
        assertFalse(w1200.sidebarCompact)
        assertEquals(200, w1200.sidebarWidthDp)
        assertFalse(w1200.drawerOverlay)
        assertEquals(360, w1200.drawerWidthDp)
        assertEquals(640, w1200.contentWidthDp)
        assertTrue(w1200.contentWidthDp >= 520)
    }

    @Test
    fun compactWindowsCanTemporarilyExpandSidebar() {
        val collapsed = computeAdaptiveShellLayout(1024f, userCollapsedSidebar = false, drawerOpen = false)
        assertTrue(collapsed.sidebarCompact)
        assertEquals(64, collapsed.sidebarWidthDp)

        val expanded = computeAdaptiveShellLayout(
            1024f, userCollapsedSidebar = false, drawerOpen = false, compactSidebarExpanded = true,
        )
        assertTrue(expanded.sidebarCompact)
        assertEquals(200, expanded.sidebarWidthDp)
        assertEquals(1024 - 200, expanded.contentWidthDp)

        // 持久化偏好为收起时，紧凑档的临时展开仍应生效
        val expandedFromCollapsedPref = computeAdaptiveShellLayout(
            1024f, userCollapsedSidebar = true, drawerOpen = false, compactSidebarExpanded = true,
        )
        assertEquals(200, expandedFromCollapsedPref.sidebarWidthDp)

        // 临时展开后抽屉停靠仍遵守中栏 >= 520dp，必要时转覆盖式
        val withDrawer = computeAdaptiveShellLayout(
            960f, userCollapsedSidebar = false, drawerOpen = true, compactSidebarExpanded = true,
        )
        assertTrue(withDrawer.drawerOverlay)
        assertEquals(960 - 200, withDrawer.contentWidthDp)
        for (w in listOf(840f, 900f, 960f, 1024f, 1199f)) {
            val layout = computeAdaptiveShellLayout(w, false, true, compactSidebarExpanded = true)
            assertTrue(layout.contentWidthDp >= 520, "width=$w -> ${layout.contentWidthDp}")
        }
    }

    @Test
    fun sidebarCompactBreakpointIs1200() {
        assertTrue(computeAdaptiveShellLayout(1199f, userCollapsedSidebar = false, drawerOpen = false).sidebarCompact)
        assertEquals(64, computeAdaptiveShellLayout(1199f, userCollapsedSidebar = false, drawerOpen = false).sidebarWidthDp)
        assertFalse(computeAdaptiveShellLayout(1200f, userCollapsedSidebar = false, drawerOpen = false).sidebarCompact)
        assertEquals(200, computeAdaptiveShellLayout(1200f, userCollapsedSidebar = false, drawerOpen = false).sidebarWidthDp)
        assertEquals(200, computeAdaptiveShellLayout(1439f, userCollapsedSidebar = false, drawerOpen = false).sidebarWidthDp)
        assertEquals(220, computeAdaptiveShellLayout(1440f, userCollapsedSidebar = false, drawerOpen = false).sidebarWidthDp)
        assertEquals(64, computeAdaptiveShellLayout(1200f, userCollapsedSidebar = true, drawerOpen = false).sidebarWidthDp)
    }

    @Test
    fun wideWindowsFollowUserCollapsedSidebarPreference() {
        for (w in listOf(1200f, 1280f, 1440f, 1920f)) {
            val expanded = computeAdaptiveShellLayout(w, userCollapsedSidebar = false, drawerOpen = false)
            assertEquals(if (w >= 1440f) 220 else 200, expanded.sidebarWidthDp)
            assertFalse(expanded.sidebarCompact)
            val collapsed = computeAdaptiveShellLayout(w, userCollapsedSidebar = true, drawerOpen = false)
            assertEquals(64, collapsed.sidebarWidthDp)
            assertFalse(collapsed.drawerOverlay)
            assertEquals(0, collapsed.drawerWidthDp)
        }
    }

    @Test
    fun drawerAt1280WithExpandedSidebarNeverSqueezesContent() {
        val layout = computeAdaptiveShellLayout(1280f, userCollapsedSidebar = false, drawerOpen = true)
        assertFalse(layout.sidebarCompact)
        assertEquals(200, layout.sidebarWidthDp)
        // 1280 展开侧栏（200dp）：中栏 720dp 抽屉 360dp 可安全并排（中栏 >= 520dp）
        assertFalse(layout.drawerOverlay)
        assertEquals(360, layout.drawerWidthDp)
        assertEquals(1280 - 200 - 360, layout.contentWidthDp)
        assertTrue(layout.contentWidthDp >= 520)
    }

    @Test
    fun wideWindowsDockDrawerSideBySideWithRoomForContent() {
        val w1440 = computeAdaptiveShellLayout(1440f, userCollapsedSidebar = false, drawerOpen = true)
        assertFalse(w1440.drawerOverlay)
        assertEquals(220, w1440.sidebarWidthDp)
        assertEquals(420, w1440.drawerWidthDp)
        assertEquals(1440 - 220 - 420, w1440.contentWidthDp)
        assertTrue(w1440.contentWidthDp >= 520)

        val w1920 = computeAdaptiveShellLayout(1920f, userCollapsedSidebar = false, drawerOpen = true)
        assertFalse(w1920.drawerOverlay)
        assertEquals(420, w1920.drawerWidthDp)
        assertEquals(1920 - 220 - 420, w1920.contentWidthDp)
        assertTrue(w1920.contentWidthDp >= 520)

        val w1440Collapsed = computeAdaptiveShellLayout(1440f, userCollapsedSidebar = true, drawerOpen = true)
        assertFalse(w1440Collapsed.drawerOverlay)
        assertEquals(1440 - 64 - 420, w1440Collapsed.contentWidthDp)
    }

    @Test
    fun anyLegalWindowWidthKeepsAtLeast520dpContent() {
        var w = 840f
        while (w <= 2560f) {
            for (collapsed in listOf(false, true)) {
                for (drawerOpen in listOf(false, true)) {
                    val layout = computeAdaptiveShellLayout(w, collapsed, drawerOpen)
                    assertTrue(
                        layout.contentWidthDp >= 520,
                        "width=$w collapsed=$collapsed drawerOpen=$drawerOpen -> ${layout.contentWidthDp}",
                    )
                    assertTrue(layout.sidebarWidthDp == 64 || layout.sidebarWidthDp == 200 || layout.sidebarWidthDp == 220)
                    if (drawerOpen) {
                        assertTrue(layout.drawerWidthDp in 320..540, "drawer width out of range: $layout")
                    }
                }
            }
            w += 16f
        }
    }
}
