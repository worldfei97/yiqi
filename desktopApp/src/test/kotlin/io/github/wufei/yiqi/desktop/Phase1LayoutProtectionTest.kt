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
        assertEquals(440, w840.drawerWidthDp)
        assertTrue(w840.contentWidthDp >= 776)

        val w960 = computeAdaptiveShellLayout(960f, userCollapsedSidebar = false, drawerOpen = true)
        assertTrue(w960.sidebarCompact)
        assertEquals(64, w960.sidebarWidthDp)
        assertTrue(w960.drawerOverlay)
        assertEquals(896, w960.contentWidthDp)
        assertEquals(440, w960.drawerWidthDp)
        assertTrue(w960.contentWidthDp >= 776)

        val w1024 = computeAdaptiveShellLayout(1024f, userCollapsedSidebar = false, drawerOpen = true)
        assertTrue(w1024.sidebarCompact)
        assertEquals(64, w1024.sidebarWidthDp)
        assertTrue(w1024.drawerOverlay)
        assertEquals(960, w1024.contentWidthDp)

        val w1200 = computeAdaptiveShellLayout(1200f, userCollapsedSidebar = false, drawerOpen = true)
        assertTrue(w1200.drawerOverlay)
        assertTrue(w1200.contentWidthDp >= 540)
    }

    @Test
    fun sidebarCompactBreakpointIs1080() {
        assertTrue(computeAdaptiveShellLayout(1079f, userCollapsedSidebar = false, drawerOpen = false).sidebarCompact)
        assertEquals(64, computeAdaptiveShellLayout(1079f, userCollapsedSidebar = false, drawerOpen = false).sidebarWidthDp)
        assertFalse(computeAdaptiveShellLayout(1080f, userCollapsedSidebar = false, drawerOpen = false).sidebarCompact)
        assertEquals(232, computeAdaptiveShellLayout(1080f, userCollapsedSidebar = false, drawerOpen = false).sidebarWidthDp)
        assertEquals(64, computeAdaptiveShellLayout(1080f, userCollapsedSidebar = true, drawerOpen = false).sidebarWidthDp)
    }

    @Test
    fun wideWindowsFollowUserCollapsedSidebarPreference() {
        for (w in listOf(1080f, 1280f, 1440f, 1920f)) {
            val expanded = computeAdaptiveShellLayout(w, userCollapsedSidebar = false, drawerOpen = false)
            assertEquals(232, expanded.sidebarWidthDp)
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
        assertEquals(232, layout.sidebarWidthDp)
        // 1280 展开侧栏：中屏 380dp 抽屉可安全并排（中栏 668dp >= 540dp）
        assertFalse(layout.drawerOverlay)
        assertEquals(380, layout.drawerWidthDp)
        assertEquals(1280 - 232 - 380, layout.contentWidthDp)
        assertTrue(layout.contentWidthDp >= 540)
    }

    @Test
    fun wideWindowsDockDrawerSideBySideWithRoomForContent() {
        val w1440 = computeAdaptiveShellLayout(1440f, userCollapsedSidebar = false, drawerOpen = true)
        assertFalse(w1440.drawerOverlay)
        assertEquals(420, w1440.drawerWidthDp)
        assertEquals(1440 - 232 - 420, w1440.contentWidthDp)
        assertTrue(w1440.contentWidthDp >= 540)

        val w1920 = computeAdaptiveShellLayout(1920f, userCollapsedSidebar = false, drawerOpen = true)
        assertFalse(w1920.drawerOverlay)
        assertEquals(420, w1920.drawerWidthDp)
        assertEquals(1920 - 232 - 420, w1920.contentWidthDp)
        assertTrue(w1920.contentWidthDp >= 540)

        val w1440Collapsed = computeAdaptiveShellLayout(1440f, userCollapsedSidebar = true, drawerOpen = true)
        assertFalse(w1440Collapsed.drawerOverlay)
        assertEquals(1440 - 64 - 420, w1440Collapsed.contentWidthDp)
    }

    @Test
    fun anyLegalWindowWidthKeepsAtLeast540dpContent() {
        var w = 840f
        while (w <= 2560f) {
            for (collapsed in listOf(false, true)) {
                for (drawerOpen in listOf(false, true)) {
                    val layout = computeAdaptiveShellLayout(w, collapsed, drawerOpen)
                    assertTrue(
                        layout.contentWidthDp >= 540,
                        "width=$w collapsed=$collapsed drawerOpen=$drawerOpen -> ${layout.contentWidthDp}",
                    )
                    assertTrue(layout.sidebarWidthDp == 64 || layout.sidebarWidthDp == 232)
                    if (drawerOpen) {
                        assertTrue(layout.drawerWidthDp in 320..440, "drawer width out of range: $layout")
                    }
                }
            }
            w += 16f
        }
    }
}
