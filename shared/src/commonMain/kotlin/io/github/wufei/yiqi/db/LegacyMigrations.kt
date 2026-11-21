package io.github.wufei.yiqi.db

import app.cash.sqldelight.db.SqlDriver

/**
 * 旧库 v11（旧 app 0.23 的 tasks.db）→ 新基线 v12：补同步地基列与索引。
 * 新安装由 SQLDelight 直接建 v12；升级安装沿用旧 DB 文件时先跑这里的 DDL（阶段 C 接驱动时挂上）。
 * apply 之后由调用方把 PRAGMA user_version 置为 SQLDelight 的当前版本。
 */
object LegacyMigrations {
    const val LEGACY_VERSION = 11L

    val SQL_11_TO_12: List<String> = listOf(
        "ALTER TABLE lists ADD COLUMN uuid TEXT",
        "ALTER TABLE lists ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE lists ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE series ADD COLUMN uuid TEXT",
        "ALTER TABLE series ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE series ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE series ADD COLUMN subs_json TEXT NOT NULL DEFAULT ''",
        "ALTER TABLE tasks ADD COLUMN uuid TEXT",
        "ALTER TABLE tasks ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE reminders ADD COLUMN uuid TEXT",
        "ALTER TABLE reminders ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE subs ADD COLUMN uuid TEXT",
        "ALTER TABLE subs ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE tags ADD COLUMN uuid TEXT",
        "ALTER TABLE tags ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE notes ADD COLUMN uuid TEXT",
        "ALTER TABLE notes ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE notes ADD COLUMN body_format TEXT NOT NULL DEFAULT 'plain'",
        "ALTER TABLE notes ADD COLUMN pin INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE attachments ADD COLUMN uuid TEXT",
        "ALTER TABLE attachments ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
        "CREATE UNIQUE INDEX sync_uuid_lists ON lists(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_series ON series(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_tasks ON tasks(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_reminders ON reminders(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_subs ON subs(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_tags ON tags(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_notes ON notes(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_attachments ON attachments(uuid) WHERE uuid IS NOT NULL",
    )

    fun apply(driver: SqlDriver) {
        SQL_11_TO_12.forEach { sql -> driver.execute(null, sql, 0, null) }
    }
}
