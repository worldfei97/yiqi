package io.github.wufei.yiqi.db

import app.cash.sqldelight.db.SqlDriver

/** 驱动与数据库的持有者。平台各自造驱动（Android SQLite / 桌面 JDBC），业务层只认这一个。 */
class Db(val driver: SqlDriver) {
    val yiqi: YiqiDatabase = YiqiDatabase(driver)

    companion object {
        const val UNFILED_LIST_UUID = SchemaMigrations.UNFILED_LIST_UUID
    }
}
