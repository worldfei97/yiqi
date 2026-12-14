package io.github.wufei.yiqi.db

import app.cash.sqldelight.db.SqlDriver

/**
 * 旧库 v11（旧 app 0.23 的 tasks.db）→ 新基线：补同步地基列与索引（含 v6 项目三层结构、v8 项目视图/状态看板/模板/记事关联）。
 * 新安装由 SQLDelight 直接建 v8；升级安装沿用旧 DB 文件时先跑这里的 DDL（阶段 C 接驱动时挂上）。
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
        "ALTER TABLE tasks ADD COLUMN project_id INTEGER",
        "ALTER TABLE tasks ADD COLUMN sort INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE tasks ADD COLUMN exec_status INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE tasks ADD COLUMN follow_up_date INTEGER",
        "ALTER TABLE reminders ADD COLUMN uuid TEXT",
        "ALTER TABLE reminders ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE reminders ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE subs ADD COLUMN uuid TEXT",
        "ALTER TABLE subs ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE subs ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE subs ADD COLUMN parent_id INTEGER",
        "ALTER TABLE subs ADD COLUMN priority INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE tags ADD COLUMN uuid TEXT",
        "ALTER TABLE tags ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE tags ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE notes ADD COLUMN uuid TEXT",
        "ALTER TABLE notes ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE notes ADD COLUMN body_format TEXT NOT NULL DEFAULT 'plain'",
        "ALTER TABLE notes ADD COLUMN pin INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE attachments ADD COLUMN uuid TEXT",
        "ALTER TABLE attachments ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE attachments ADD COLUMN idea INTEGER",
        "ALTER TABLE attachments ADD COLUMN sha256 TEXT NOT NULL DEFAULT ''",
        "ALTER TABLE attachments ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0",
        "CREATE UNIQUE INDEX sync_uuid_lists ON lists(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_series ON series(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_tasks ON tasks(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_reminders ON reminders(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_subs ON subs(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_tags ON tags(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_notes ON notes(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_attachments ON attachments(uuid) WHERE uuid IS NOT NULL",
        "CREATE INDEX subs_parent ON subs(parent_id) WHERE parent_id IS NOT NULL",
        "CREATE INDEX attachments_idea ON attachments(idea)",
        "CREATE TABLE projects (_id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', color INTEGER NOT NULL, icon INTEGER NOT NULL DEFAULT 0, target_date INTEGER, status INTEGER NOT NULL DEFAULT 0, pin INTEGER NOT NULL DEFAULT 0, sort INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0, default_view TEXT NOT NULL DEFAULT 'list')",
        "CREATE UNIQUE INDEX sync_uuid_projects ON projects(uuid) WHERE uuid IS NOT NULL",
        "CREATE TABLE ideas (_id INTEGER PRIMARY KEY AUTOINCREMENT, content TEXT NOT NULL DEFAULT '', created INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
        "CREATE UNIQUE INDEX sync_uuid_ideas ON ideas(uuid) WHERE uuid IS NOT NULL",
        "CREATE TABLE habits (_id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', icon INTEGER NOT NULL DEFAULT 0, color INTEGER NOT NULL, period_tag INTEGER NOT NULL DEFAULT 0, freq_type INTEGER NOT NULL DEFAULT 1, freq_value INTEGER NOT NULL DEFAULT 1, target_count INTEGER NOT NULL DEFAULT 1, unit TEXT NOT NULL DEFAULT '次', remind_time INTEGER, start_date INTEGER NOT NULL, archived INTEGER NOT NULL DEFAULT 0, sort INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
        "CREATE TABLE habit_logs (_id INTEGER PRIMARY KEY AUTOINCREMENT, habit INTEGER NOT NULL, habit_uuid TEXT NOT NULL DEFAULT '', log_date INTEGER NOT NULL, \"count\" INTEGER NOT NULL DEFAULT 0, memo TEXT NOT NULL DEFAULT '', created INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
        "CREATE UNIQUE INDEX habit_log_day ON habit_logs(habit, log_date)",
        "CREATE UNIQUE INDEX sync_uuid_habit_logs ON habit_logs(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX sync_uuid_habits ON habits(uuid) WHERE uuid IS NOT NULL",
        "CREATE INDEX tasks_project ON tasks(project_id) WHERE project_id IS NOT NULL",
        "CREATE TABLE project_notes (_id INTEGER PRIMARY KEY AUTOINCREMENT, project_id INTEGER NOT NULL, note_id INTEGER NOT NULL, created INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
        "CREATE UNIQUE INDEX sync_uuid_project_notes ON project_notes(uuid) WHERE uuid IS NOT NULL",
        "CREATE UNIQUE INDEX project_notes_pair ON project_notes(project_id, note_id)",
        "CREATE INDEX project_notes_project ON project_notes(project_id)",
        "CREATE INDEX project_notes_note ON project_notes(note_id)",
        "CREATE TABLE project_templates (_id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', color INTEGER NOT NULL, icon INTEGER NOT NULL DEFAULT 0, payload_json TEXT NOT NULL DEFAULT '{}', created INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
        "CREATE UNIQUE INDEX sync_uuid_project_templates ON project_templates(uuid) WHERE uuid IS NOT NULL",
    )

    fun apply(driver: SqlDriver) {
        SQL_11_TO_12.forEach { sql -> driver.execute(null, sql, 0, null) }
    }
}
