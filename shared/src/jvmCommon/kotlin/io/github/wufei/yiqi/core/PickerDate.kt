@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.github.wufei.yiqi.core

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Material3 `DatePicker` / `rememberDatePickerState` 一律按 UTC 自然日解释 `selectedDateMillis`。
 * 直接把本地毫秒（例如 UTC+8 的 00:00–07:59）传进去会落到 UTC 的前一天，导致日期回退一天。
 * 所有日期选择器初始化与回读都必须经过这里。
 */
object PickerDate {

    /** 本地自然日 → DatePicker 需要的 UTC 00:00 毫秒。 */
    fun localDateToUtcPickerMillis(date: LocalDate): Long =
        date.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

    /** 本地毫秒时间戳 → 其所在本地自然日对应的 UTC 00:00 毫秒。 */
    fun localMillisToUtcPickerMillis(
        localMillis: Long,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): Long = localDateToUtcPickerMillis(TaskTime.localDateOf(localMillis, zone))

    /** DatePicker 返回的 UTC 00:00 毫秒 → 对应的本地自然日。 */
    fun utcPickerMillisToLocalDate(utcMillis: Long): LocalDate =
        Instant.fromEpochMilliseconds(utcMillis).toLocalDateTime(TimeZone.UTC).date
}
