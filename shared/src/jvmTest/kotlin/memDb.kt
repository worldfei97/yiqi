package io.github.wufei.yiqi.core

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.YiqiDatabase

/** 内存库工厂：每个测试一副新库，与设备上的 SQLite 语义一致。 */
fun memDb(): Db {
    val driver: SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    YiqiDatabase.Schema.create(driver).value
    return Db(driver)
}
