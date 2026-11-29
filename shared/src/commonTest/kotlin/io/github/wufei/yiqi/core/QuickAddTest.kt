@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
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
}
