package io.github.wufei.yiqi.core

import kotlin.test.Test
import kotlin.test.assertEquals

class RemindsTest {

    @Test fun `逗号串解析`() {
        assertEquals(listOf(0, 15), Reminds.parse("0,15"))
        assertEquals(listOf(5, 1440), Reminds.parse("5, 1440"))
        assertEquals(emptyList(), Reminds.parse(""))
        assertEquals(emptyList(), Reminds.parse(null))
        assertEquals(listOf(30), Reminds.parse("30,坏值"))
    }

    @Test fun `拼接往返`() {
        val minutes = listOf(0, 15, 10080)
        assertEquals(minutes, Reminds.parse(Reminds.join(minutes)))
        assertEquals("", Reminds.join(emptyList()))
    }

    @Test fun `文案`() {
        assertEquals("无", Reminds.label(emptyList()))
        assertEquals("准时", Reminds.name(0))
        assertEquals("提前 5 分钟", Reminds.name(5))
        assertEquals("提前 1 天", Reminds.name(1440))
        assertEquals("提前 1 周", Reminds.name(10080))
        assertEquals("提前 2 天", Reminds.name(2880))
        assertEquals("提前 90 分钟", Reminds.name(90))
        assertEquals("准时 · 提前 15 分钟", Reminds.label(listOf(0, 15)))
    }
}
