package io.github.wufei.yiqi.db

import app.cash.sqldelight.db.SqlDriver

/**
 * 旧库 v11（旧 app 0.23 的 tasks.db）→ 新基线：仅补原有 v11->v12 同步地基列与索引，以及 v8 新增项。
 * 4.sqm（重建 attachments 使 note 可空等）与 6.sqm（subs.parent_id/priority）等结构变更
 * 必须继续由 `SchemaMigrations.openAndMigrate` 按顺序执行，绝不可在此提前建表/加列绕过。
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
        "UPDATE tasks SET exec_status = 3 WHERE done <> 0",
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
        "CREATE TABLE projects (_id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', color INTEGER NOT NULL, icon INTEGER NOT NULL DEFAULT 0, target_date INTEGER, status INTEGER NOT NULL DEFAULT 0, pin INTEGER NOT NULL DEFAULT 0, sort INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0, default_view TEXT NOT NULL DEFAULT 'list')",
        "CREATE UNIQUE INDEX sync_uuid_projects ON projects(uuid) WHERE uuid IS NOT NULL",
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
