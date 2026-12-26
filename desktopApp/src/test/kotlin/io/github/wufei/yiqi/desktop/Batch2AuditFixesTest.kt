package io.github.wufei.yiqi.desktop

import androidx.compose.ui.input.key.Key
import io.github.wufei.yiqi.core.HabitMath
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Batch2AuditFixesTest {

    @Test
    fun taskListShortcutsYieldWhenDrawerIsOpen() {
        val blockedKeys = listOf(
            Triple(Key.Delete, false, false),
            Triple(Key.Spacebar, false, false),
            Triple(Key.Enter, false, false),
            Triple(Key.DirectionUp, false, false),
            Triple(Key.DirectionDown, false, false),
            Triple(Key.N, true, false),
            Triple(Key.Z, true, false),
            Triple(Key.Y, true, false),
            Triple(Key.Z, true, true),
            Triple(Key.D, true, false),
            Triple(Key.A, true, false),
        )
        for ((key, ctrl, shift) in blockedKeys) {
            assertEquals(
                TaskListShortcut.NONE,
                resolveTaskListShortcut(
                    key = key,
                    ctrl = ctrl,
                    shift = shift,
                    hasDrawerOpen = true,
                    focusedTaskId = 1L,
                    selectedIds = setOf(1L),
                    canUndo = true,
                    canRedo = true,
                ),
                "Expected $key (ctrl=$ctrl shift=$shift) to be blocked while drawer is open",
            )
        }
        assertEquals(
            TaskListShortcut.ESCAPE,
            resolveTaskListShortcut(key = Key.Escape, hasDrawerOpen = true),
        )
    }

    @Test
    fun clampWindowSizeToWorkAreaRespectsMinimumAndLaptopHeight() {
        // 1080p@150% 笔记本逻辑可用高约 672：默认 1280x840 必须钳制到 1280x672
        assertEquals(1280 to 672, clampWindowSizeToWorkArea(1280, 840, 1280, 672))
        // 极小工作区仍保底 840x580
        assertEquals(840 to 580, clampWindowSizeToWorkArea(1280, 840, 700, 500))
        // 大屏保持用户尺寸
        assertEquals(1440 to 900, clampWindowSizeToWorkArea(1440, 900, 2560, 1400))
    }

    @Test
    fun formatMissedSummaryTextRespectsPrivacyMode() {
        val titles = listOf("秘密会议", "私密待办", "合同审批", "第四条")
        val hidden = formatMissedSummaryText(titles, showTitle = false)
        assertEquals("休眠期间错过 4 条提醒", hidden)
        assertTrue("秘密会议" !in hidden && "私密待办" !in hidden)

        val shown = formatMissedSummaryText(titles, showTitle = true)
        assertEquals("休眠期间错过提醒：秘密会议、私密待办、合同审批 等 4 条", shown)
    }

    @Test
    fun formatHabitHeatmapTooltipDistinguishesStates() {
        val today = LocalDate(2026, 12, 26)
        assertEquals(
            "2026-12-25 · 已打卡 3/8 杯",
            formatHabitHeatmapTooltip(
                HabitMath.HeatmapCell(LocalDate(2026, 12, 25), ymd = 20261225, scheduled = true, count = 3, targetCount = 8, completed = false, level = 2, ratio = 0.375f),
                today,
                targetCount = 8L,
                unit = "杯",
            ),
        )
        assertEquals(
            "2026-12-27 · 未来日期",
            formatHabitHeatmapTooltip(
                HabitMath.HeatmapCell(LocalDate(2026, 12, 27), ymd = 20261227, scheduled = true, count = 0, targetCount = 8, completed = false, level = 0, ratio = 0f),
                today,
                targetCount = 8L,
                unit = "杯",
            ),
        )
        assertEquals(
            "2026-12-24 · 休息日",
            formatHabitHeatmapTooltip(
                HabitMath.HeatmapCell(LocalDate(2026, 12, 24), ymd = 20261224, scheduled = false, count = 0, targetCount = 1, completed = false, level = 0, ratio = 0f),
                today,
                targetCount = 1L,
                unit = "",
            ),
        )
        assertEquals(
            "2026-12-23 · 未打卡",
            formatHabitHeatmapTooltip(
                HabitMath.HeatmapCell(LocalDate(2026, 12, 23), ymd = 20261223, scheduled = true, count = 0, targetCount = 1, completed = false, level = 0, ratio = 0f),
                today,
                targetCount = 1L,
                unit = "",
            ),
        )
    }

    @Test
    fun petVelocitySamplerUsesConsistentWindowCoordinates() {
        val sampler = PetVelocitySampler()
        val t0 = 1_000_000_000L
        sampler.record(t0, 1600, 800)
        sampler.record(t0 + 20_000_000L, 1602, 800)
        val (vx, vy) = sampler.velocity()
        assertTrue(vx in 80.0..120.0, "Expected gentle rightward velocity ~100 px/s, got $vx")
        assertEquals(0.0, vy)
    }
}
