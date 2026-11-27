package io.github.wufei.yiqi.db

import java.util.UUID

actual fun randomUuid(): String = UUID.randomUUID().toString()

actual fun currentTimeMillis(): Long = System.currentTimeMillis()
