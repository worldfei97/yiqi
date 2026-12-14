@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * 旧版 `CoreInstrumentation` 里的 25 条 QuickAdd 用例 + 1 条时间段用例，逐条平移。
 * 参照时刻与旧版一致：2026-11-08（周日）10:00 上海时区。
 */
class QuickAddTest {

    private val shanghai = TimeZone.of("Asia/Shanghai")
    private val sunday = LocalDateTime(2026, 11, 8, 10, 0).toInstant(shanghai).toEpochMilliseconds()

    private fun quick(input: String, expectDate: String, expectTitle: String, expectPriority: Int) {
        val parsed = QuickAdd.parse(input, sunday, shanghai)
        val got = if (parsed.due == 0L) "none" else text(parsed.due)
        assertEquals(expectDate, got, "$input -> 日期 $got，应为 $expectDate")
        assertEquals(expectTitle, parsed.title, "$input -> 标题「${parsed.title}」，应为「$expectTitle」")
        assertEquals(expectPriority, parsed.priority, "$input -> 优先级 ${parsed.priority}，应为 $expectPriority")
    }

    private fun text(millis: Long): String {
        val t = Instant.fromEpochMilliseconds(millis).toLocalDateTime(shanghai)
        return "%04d-%02d-%02d %02d:%02d".format(t.year, t.monthNumber, t.dayOfMonth, t.hour, t.minute)
    }

    @Test fun `明天下午3点`() = quick("明天下午3点 项目会议", "2026-11-09 15:00", "项目会议", 0)
    @Test fun `今天下午4点半`() = quick("今天下午4点半 复盘", "2026-11-08 16:30", "复盘", 0)
    @Test fun `冒号时刻`() = quick("15:30 电话会议", "2026-11-08 15:30", "电话会议", 0)
    @Test fun `裸点不带时段`() = quick("3点 晨会", "2026-11-08 03:00", "晨会", 0)
    @Test fun `单独的中午`() = quick("中午 午餐", "2026-11-08 12:00", "午餐", 0)
    @Test fun `中午1点进位`() = quick("中午1点 签约", "2026-11-08 13:00", "签约", 0)
    @Test fun `晚上8点15`() = quick("晚上8点15 观影", "2026-11-08 20:15", "观影", 0)
    @Test fun `标签原样保留`() = quick("早上7点 跑步 #健康", "2026-11-08 07:00", "跑步 #健康", 0)
    @Test fun `后天默认上午九点`() = quick("后天 交报告", "2026-11-10 09:00", "交报告", 0)
    @Test fun `大后天上午10点`() = quick("大后天上午10点 面试", "2026-11-11 10:00", "面试", 0)
    @Test fun `周一顺延`() = quick("周一 例会", "2026-11-09 09:00", "例会", 0)
    @Test fun `下周三下午2点`() = quick("下周三下午2点 评审", "2026-11-11 14:00", "评审", 0)
    @Test fun `周五带优先级`() = quick("周五 17:00 周报 #工作 !中", "2026-11-13 17:00", "周报 #工作", 2)
    @Test fun `中文月日`() = quick("12月25日 圣诞", "2026-12-25 09:00", "圣诞", 0)
    @Test fun `斜杠日期加冒号`() = quick("12/25 15:00 team meeting", "2026-12-25 15:00", "team meeting", 0)
    @Test fun `过去日期自动跨年`() = quick("11/1 出差", "2027-11-01 09:00", "出差", 0)
    @Test fun `全格式年月日`() = quick("2027年3月1日 提交", "2027-03-01 09:00", "提交", 0)
    @Test fun `无日期无优先级`() = quick("整理相册", "none", "整理相册", 0)
    @Test fun `高优先级`() = quick("写周报 !高", "none", "写周报", 3)
    @Test fun `数字3是高优先级`() = quick("打发票 #财务 !3", "none", "打发票 #财务", 3)
    @Test fun `数字2是中优先级`() = quick("整理相册 !2", "none", "整理相册", 2)
    @Test fun `退役低档视为无`() = quick("顺手的事 !低", "none", "顺手的事", 0)
    @Test fun `退役数字1视为无`() = quick("顺手的事 !1", "none", "顺手的事", 0)
    @Test fun `不存在的日期留在标题`() = quick("2月30日 纪念日", "none", "2月30日 纪念日", 0)
    @Test fun `昨天不识别`() = quick("昨天 忘了", "none", "昨天 忘了", 0)

    @Test fun `时间段起止`() {
        val span = QuickAdd.parse("明天10:00-11:30 评审", sunday, shanghai)
        assertEquals(
            LocalDateTime(2026, 11, 9, 10, 0).toInstant(shanghai).toEpochMilliseconds(),
            span.due, "段首应为起"
        )
        assertEquals(
            LocalDateTime(2026, 11, 9, 11, 30).toInstant(shanghai).toEpochMilliseconds(),
            span.end, "段尾应为止"
        )
        assertEquals("评审", span.title, "段与日期都应摘净，只剩标题")
    }

    @Test fun `非法24点不误匹配4点`() {
        quick("测试 24:00", "none", "测试 24:00", 0)
        quick("测试 25点", "none", "测试 25点", 0)
    }

    @Test fun `富解析三大规范样例`() {
        val projects = listOf(
            ProjectOption(1L, "官网改版"),
            ProjectOption(2L, "客户交付"),
            ProjectOption(3L, "家庭装修"),
        )

        val first = QuickAdd.parseRich(
            "明天下午3点 确认设计稿 #官网改版 !高", sunday, shanghai, projects,
        )
        assertEquals("确认设计稿", first.title)
        assertEquals("2026-11-09 15:00", text(first.due))
        assertEquals(0L, first.end)
        assertEquals(3, first.priority)
        assertTrue(first.hasExplicitDateOrTime)
        assertTrue(first.hasExplicitPriority)
        assertEquals(ProjectMatchState.MATCHED, first.projectMention.state)
        assertEquals(1L, first.projectMention.matchedProjectId)
        assertEquals("官网改版", first.projectMention.matchedProjectTitle)
        assertEquals("官网改版", first.projectMention.rawQuery)
        assertTrue(first.summary.contains("11月9日"))
        assertTrue(first.summary.contains("高优先级"))

        val second = QuickAdd.parseRich(
            "周五上午10点 提交验收报告 #客户交付", sunday, shanghai, projects,
        )
        assertEquals("提交验收报告", second.title)
        assertEquals("2026-11-13 10:00", text(second.due))
        assertEquals(0L, second.end)
        assertEquals(0, second.priority)
        assertTrue(second.hasExplicitDateOrTime)
        assertEquals(false, second.hasExplicitPriority)
        assertEquals(ProjectMatchState.MATCHED, second.projectMention.state)
        assertEquals(2L, second.projectMention.matchedProjectId)

        val third = QuickAdd.parseRich(
            "明天14:00-15:30 现场测量 #家庭装修", sunday, shanghai, projects,
        )
        assertEquals("现场测量", third.title)
        assertEquals("2026-11-09 14:00", text(third.due))
        assertEquals("2026-11-09 15:30", text(third.end))
        assertEquals(ProjectMatchState.MATCHED, third.projectMention.state)
        assertEquals(3L, third.projectMention.matchedProjectId)
    }

    @Test fun `富解析支持含空格项目名并按最长标题前缀匹配`() {
        val projects = listOf(
            ProjectOption(9L, "家庭"),
            ProjectOption(10L, "家庭 年度 预算"),
            ProjectOption(11L, "官网 改版"),
        )
        val parsed = QuickAdd.parseRich(
            "明天 整理 年度预算 #家庭 年度 预算 !高", sunday, shanghai, projects,
        )
        assertEquals("整理 年度预算", parsed.title)
        assertEquals("2026-11-09 09:00", text(parsed.due))
        assertEquals(3, parsed.priority)
        assertTrue(parsed.hasExplicitPriority)
        assertEquals(ProjectMatchState.MATCHED, parsed.projectMention.state)
        assertEquals(10L, parsed.projectMention.matchedProjectId)
        assertEquals("家庭 年度 预算", parsed.projectMention.matchedProjectTitle)
        assertEquals("家庭 年度 预算", parsed.projectMention.rawQuery)

        val quoted = QuickAdd.parseRich("整理资料 #\"官网 改版\"", sunday, shanghai, projects)
        assertEquals("整理资料", quoted.title)
        assertEquals(ProjectMatchState.MATCHED, quoted.projectMention.state)
        assertEquals(11L, quoted.projectMention.matchedProjectId)
    }

    @Test fun `重名项目歧义与显式选择消除歧义`() {
        val projects = listOf(
            ProjectOption(21L, "官网改版"),
            ProjectOption(22L, "官网改版"),
            ProjectOption(23L, "客户交付"),
        )
        val ambiguous = QuickAdd.parseRich("整理首页 #官网改版 !中", sunday, shanghai, projects)
        assertEquals(ProjectMatchState.AMBIGUOUS, ambiguous.projectMention.state)
        assertNull(ambiguous.projectMention.matchedProjectId)
        assertEquals(listOf(21L, 22L), ambiguous.projectMention.candidates.map { it.id })
        assertEquals("整理首页 #官网改版", ambiguous.title)
        assertTrue(ambiguous.title.contains("#官网改版"), "歧义时保留片段供用户确认")
        assertEquals(2, ambiguous.priority)

        val chosen = QuickAdd.parseRich(
            "整理首页 #官网改版 !中", sunday, shanghai, projects, explicitProjectId = 22L,
        )
        assertEquals(ProjectMatchState.MATCHED, chosen.projectMention.state)
        assertEquals(22L, chosen.projectMention.matchedProjectId)
        assertEquals("官网改版", chosen.projectMention.matchedProjectTitle)
        assertEquals("整理首页", chosen.title)

        val quotedAmbiguous = QuickAdd.parseRich(
            "#\"官网改版\" 改首页", sunday, shanghai, projects,
        )
        assertEquals(ProjectMatchState.AMBIGUOUS, quotedAmbiguous.projectMention.state)
        assertEquals("官网改版", quotedAmbiguous.projectMention.rawQuery)
        assertTrue(quotedAmbiguous.title.contains("#\"官网改版\""))

        val quotedChosen = QuickAdd.parseRich(
            "#\"官网改版\" 改首页", sunday, shanghai, projects, explicitProjectId = 21L,
        )
        assertEquals(ProjectMatchState.MATCHED, quotedChosen.projectMention.state)
        assertEquals(21L, quotedChosen.projectMention.matchedProjectId)
        assertEquals("改首页", quotedChosen.title)
    }

    @Test fun `未匹配项目不静默创建且完整保留原文`() {
        val projects = listOf(ProjectOption(1L, "官网改版"))
        val parsed = QuickAdd.parseRich(
            "明天 交报告 #未创建 !中", sunday, shanghai, projects,
        )
        assertEquals(ProjectMatchState.UNMATCHED, parsed.projectMention.state)
        assertNull(parsed.projectMention.matchedProjectId)
        assertTrue(parsed.projectMention.candidates.isEmpty())
        assertEquals("未创建", parsed.projectMention.rawQuery)
        assertEquals("2026-11-09 09:00", text(parsed.due))
        assertEquals(2, parsed.priority)
        assertEquals("交报告 #未创建", parsed.title)
        assertTrue(parsed.title.contains("#未创建"))

        // 继续保留后续非时间文本，不丢字
        val keepAll = QuickAdd.parseRich("开会 #未创建 讨论方案", sunday, shanghai, projects)
        assertEquals(ProjectMatchState.UNMATCHED, keepAll.projectMention.state)
        assertEquals("开会 #未创建 讨论方案", keepAll.title)

        // 无任何已知项目时也不静默创建
        val empty = QuickAdd.parseRich("写周报 #新项目", sunday, shanghai, emptyList())
        assertEquals(ProjectMatchState.UNMATCHED, empty.projectMention.state)
        assertEquals("写周报 #新项目", empty.title)

        // 没有 # 时状态为 NONE
        val none = QuickAdd.parseRich("整理相册", sunday, shanghai, projects)
        assertEquals(ProjectMatchState.NONE, none.projectMention.state)
        assertEquals(-1, none.projectMention.start)
        assertEquals(-1, none.projectMention.end)
    }

    @Test fun `项目自动补全定位前缀优先与非法上下文返回空`() {
        val projects = listOf(
            ProjectOption(1L, "新版官网"),
            ProjectOption(2L, "官网改版"),
            ProjectOption(3L, "官网"),
            ProjectOption(4L, "客户交付"),
        )
        val ctx = QuickAdd.findProjectAutocomplete("明天 写 #官网", 8, projects)
        assertNotNull(ctx)
        assertEquals(5, ctx.hashStart)
        assertEquals(8, ctx.replaceEnd)
        assertEquals("官网", ctx.query)
        assertEquals(listOf("官网改版", "官网", "新版官网"), ctx.suggestions.map { it.title })

        val emptyQuery = QuickAdd.findProjectAutocomplete("明天 #", 4, projects)
        assertNotNull(emptyQuery)
        assertEquals("", emptyQuery.query)
        assertEquals(projects, emptyQuery.suggestions)

        val spaced = QuickAdd.findProjectAutocomplete("写 #官网 改版", 8, projects)
        assertNotNull(spaced)
        assertEquals("官网 改版", spaced.query)
        assertTrue(spaced.suggestions.isEmpty())

        assertNull(QuickAdd.findProjectAutocomplete("C# 语言", 6, projects))
        assertNull(QuickAdd.findProjectAutocomplete("写 #官网\n下一行", 7, projects))
        assertNull(QuickAdd.findProjectAutocomplete("写 #官网 !高", 8, projects))
        assertNull(QuickAdd.findProjectAutocomplete("写 #\"官网\" 尾巴", 7, projects))
    }

    @Test fun `接受补全后光标正确且可无损重解析匹配项目`() {
        val projects = listOf(
            ProjectOption(5L, "家庭 装修"),
            ProjectOption(6L, "客户交付"),
        )
        val original = "明天下午3点 确认方案 #家"
        val ctx = QuickAdd.findProjectAutocomplete(original, original.length, projects)
        assertNotNull(ctx)
        val (updated, cursor) = QuickAdd.applyProjectAutocomplete(original, ctx, projects[0])
        assertEquals("明天下午3点 确认方案 #家庭 装修 ", updated)
        assertEquals(updated.length, cursor)

        val reparsed = QuickAdd.parseRich(updated, sunday, shanghai, projects)
        assertEquals("确认方案", reparsed.title)
        assertEquals("2026-11-09 15:00", text(reparsed.due))
        assertEquals(ProjectMatchState.MATCHED, reparsed.projectMention.state)
        assertEquals(5L, reparsed.projectMention.matchedProjectId)

        // 在中间位置补全：保留后半段文本
        val midText = "写 #客然后开会"
        val midCtx = QuickAdd.findProjectAutocomplete(midText, 4, projects)
        assertNotNull(midCtx)
        val (midUpdated, midCursor) = QuickAdd.applyProjectAutocomplete(midText, midCtx, projects[1])
        assertEquals("写 #客户交付 然后开会", midUpdated)
        assertEquals(8, midCursor)
        assertEquals(ProjectMatchState.MATCHED, QuickAdd.parseRich(midUpdated, sunday, shanghai, projects).projectMention.state)
    }
}
