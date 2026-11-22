package io.github.wufei.yiqi.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TimelineDragMathTest {

    @Test fun snapDeltaMinutesRoundsTo15MinStep() {
        // 1px == 1min
        assertEquals(0, TimelineDragMath.snapDeltaMinutes(7f, 1f))
        assertEquals(15, TimelineDragMath.snapDeltaMinutes(8f, 1f))
        assertEquals(30, TimelineDragMath.snapDeltaMinutes(28f, 1f))
        assertEquals(-15, TimelineDragMath.snapDeltaMinutes(-10f, 1f))
        assertEquals(-45, TimelineDragMath.snapDeltaMinutes(-40f, 1f))
    }

    @Test fun moveRangeWithoutEndClampsTo0000And2345() {
        // 09:00 (540) + 45 min -> 09:45 (585)
        val moved = TimelineDragMath.moveRange(540, null, 45f, 1f)
        assertEquals(585, moved.startMinute)
        assertNull(moved.endMinute)

        // Clamp top to 00:00
        val topClamped = TimelineDragMath.moveRange(30, null, -120f, 1f)
        assertEquals(0, topClamped.startMinute)
        assertNull(topClamped.endMinute)

        // Clamp bottom to 23:45 (1425)
        val bottomClamped = TimelineDragMath.moveRange(1380, null, 120f, 1f)
        assertEquals(1425, bottomClamped.startMinute)
        assertNull(bottomClamped.endMinute)
    }

    @Test fun moveRangeWithEndPreservesDurationAndClampsAtMidnight() {
        // 10:00-11:30 (90 min) moved down by 30 min -> 10:30-12:00
        val moved = TimelineDragMath.moveRange(600, 690, 30f, 1f)
        assertEquals(630, moved.startMinute)
        assertEquals(720, moved.endMinute)

        // 22:00-23:30 (90 min) dragged far down -> clamped to 22:30-24:00 (1350..1440)
        val clamped = TimelineDragMath.moveRange(1320, 1410, 180f, 1f)
        assertEquals(1350, clamped.startMinute)
        assertEquals(1440, clamped.endMinute)
    }

    @Test fun resizeEndSnapsAndRespectsMin15AndMax2400() {
        // 14:00-15:00 extended by 30 min -> 14:00-15:30
        val extended = TimelineDragMath.resizeEnd(840, 900, deltaPx = 32f, pxPerMin = 1f)
        assertEquals(840, extended.startMinute)
        assertEquals(930, extended.endMinute)

        // Shortened below 15 min -> clamped to start + 15 min (14:15)
        val minClamped = TimelineDragMath.resizeEnd(840, 900, deltaPx = -120f, pxPerMin = 1f)
        assertEquals(840, minClamped.startMinute)
        assertEquals(855, minClamped.endMinute)

        // Task without end resized up from default 45 min + 15 min -> 14:00-15:00
        val fromNoEnd = TimelineDragMath.resizeEnd(840, null, defaultDurationMinutes = 45, deltaPx = 15f, pxPerMin = 1f)
        assertEquals(840, fromNoEnd.startMinute)
        assertEquals(900, fromNoEnd.endMinute)

        // Extended past midnight -> clamped to 24:00 (1440)
        val maxClamped = TimelineDragMath.resizeEnd(1380, 1410, deltaPx = 90f, pxPerMin = 1f)
        assertEquals(1380, maxClamped.startMinute)
        assertEquals(1440, maxClamped.endMinute)
    }

    @Test fun formatMinutesFormatsClockStrings() {
        assertEquals("00:00", TimelineDragMath.formatMinutes(0))
        assertEquals("09:05", TimelineDragMath.formatMinutes(545))
        assertEquals("23:45", TimelineDragMath.formatMinutes(1425))
        assertEquals("24:00", TimelineDragMath.formatMinutes(1440))
    }
}
