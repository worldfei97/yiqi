package io.github.wufei.yiqi.desktop

import kotlin.test.Test
import kotlin.test.assertEquals

/** 第二批修复：记事替换索引推进、桌面文本焦点追踪与回收站批量清理回归。 */
class BatchFixesTest {

    @Test
    fun replaceWithQueryContainingTextAdvancesPastReplacedMatch() {
        val text = "TODO one TODO two TODO"
        val matches = findNoteMatches(text, "TODO", matchCase = false)
        assertEquals(3, matches.size)

        // 将第一处 TODO 替换为 [TODO]：替换结果自身包含查询词，绝不能停留在刚替换出的第一处
        val (nextText, replacedRange) = replaceMatchAt(text, matches[0], "[TODO]")
        assertEquals("[TODO] one TODO two TODO", nextText)
        val remaining = findNoteMatches(nextText, "TODO", matchCase = false)
        val nextIdx = nextMatchIndexAfterReplace(remaining, replacedRange)
        assertEquals(1, nextIdx)
        assertEquals(11, remaining[nextIdx].start)

        // 连续替换剩余两处可正常推进到末尾并回绕
        val (secondText, secondRange) = replaceMatchAt(nextText, remaining[nextIdx], "[TODO]")
        val afterSecond = findNoteMatches(secondText, "TODO", matchCase = false)
        val secondIdx = nextMatchIndexAfterReplace(afterSecond, secondRange)
        assertEquals(2, secondIdx)
        val (thirdText, thirdRange) = replaceMatchAt(secondText, afterSecond[secondIdx], "[TODO]")
        assertEquals("[TODO] one [TODO] two [TODO]", thirdText)
        val afterThird = findNoteMatches(thirdText, "TODO", matchCase = false)
        // 仅剩替换词内部的 3 处，且替换最后一处后回绕到索引 0
        assertEquals(3, afterThird.size)
        assertEquals(0, nextMatchIndexAfterReplace(afterThird, thirdRange))

        // 无匹配返回 -1
        assertEquals(-1, nextMatchIndexAfterReplace(emptyList(), replacedRange))
    }

    @Test
    fun desktopTextFocusTrackerCountsNestedFocusAndReset() {
        DesktopTextFocusTracker.reset()
        assertEquals(false, DesktopTextFocusTracker.isTextInputFocused)
        // 通过内部方法验证计数语义（真实焦点事件由 UI 层触发）
        DesktopTextFocusTracker.onFocus()
        DesktopTextFocusTracker.onFocus()
        assertEquals(true, DesktopTextFocusTracker.isTextInputFocused)
        DesktopTextFocusTracker.onBlur()
        assertEquals(true, DesktopTextFocusTracker.isTextInputFocused)
        DesktopTextFocusTracker.onBlur()
        assertEquals(false, DesktopTextFocusTracker.isTextInputFocused)
        // 多余的 onBlur 不会把计数压成负数
        DesktopTextFocusTracker.onBlur()
        assertEquals(false, DesktopTextFocusTracker.isTextInputFocused)
    }
}
