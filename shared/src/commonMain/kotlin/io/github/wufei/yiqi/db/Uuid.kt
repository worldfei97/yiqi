package io.github.wufei.yiqi.db

/** 跨平台生成 UUID v4 字符串。 */
expect fun randomUuid(): String

/** 跨平台获取当前毫秒时间戳。 */
expect fun currentTimeMillis(): Long
