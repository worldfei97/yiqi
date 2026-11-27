package io.github.wufei.yiqi.android

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.io.File
import java.util.UUID

/** 只操作专用验收记录，供 UI 回归核对保存、回滚与共享附件清理。 */
internal object EditorUiValidation {
    fun run(instrumentation: Instrumentation, mode: String) {
        instrumentation.runOnMainSync { }
        val app = instrumentation.targetContext.app
        val queries = app.db.yiqi
        val fixture = app.getSharedPreferences("editor_ui_validation", 0)
        val noteId = fixture.getLong("note", -1)
        val sharedName = "ui-five-shared.txt"
        val removedName = "ui-five-remove.txt"
        val result = Bundle()
        try {
            when (mode) {
                "counts" -> {
                    val prefix = "ui-five-count-" + UUID.randomUUID().toString()
                    fixture.edit().putString("countPrefix", prefix).commit()
                    val now = System.currentTimeMillis()
                    queries.transaction {
                        repeat(100) { index ->
                            queries.notesQueries.insertNote(null, "UI-count", "", null, now, now, "$prefix-$index", now)
                        }
                    }
                }
                "seed" -> {
                    check(noteId == -1L) { "Previous fixture requires cleanup" }
                    val now = System.currentTimeMillis()
                    val listUuid = UUID.randomUUID().toString()
                    queries.listsQueries.insertList(
                        "用于大字号布局验收的超长清单名称".repeat(4),
                        0xFF4778E8, 0, 2, listUuid, now,
                    )
                    val listId = queries.listsQueries.selectAllLists().executeAsList().first { it.uuid == listUuid }._id
                    val noteUuid = UUID.randomUUID().toString()
                    queries.notesQueries.insertNote(listId, "UI-transaction-note", "Original body", null, now, now, noteUuid, now)
                    val id = queries.notesQueries.selectNoteIdByUuid(noteUuid).executeAsOne()
                    queries.notesQueries.setNoteFormat("plain", now, id)
                    val otherUuid = UUID.randomUUID().toString()
                    queries.notesQueries.insertNote(listId, "UI-shared-reference", "Shared attachment", null, now, now, otherUuid, now)
                    val otherId = queries.notesQueries.selectNoteIdByUuid(otherUuid).executeAsOne()
                    File(app.mediaDir, sharedName).writeText("Shared attachment")
                    File(app.mediaDir, removedName).writeText("Removed on commit")
                    queries.attachmentsQueries.insertAttachment(id, sharedName, "text/plain", 17, 0, 0)
                    queries.attachmentsQueries.insertAttachment(id, removedName, "text/plain", 17, 0, 1)
                    queries.attachmentsQueries.insertAttachment(otherId, sharedName, "text/plain", 17, 0, 0)
                    fixture.edit().putLong("note", id).putLong("other", otherId).putLong("list", listId).commit()
                }
                "unchanged", "rolled-back" -> {
                    val note = queries.notesQueries.selectAllNotes().executeAsList().first { it._id == noteId }
                    check(note.body == "Original body" && note.pin == 0L)
                    check(queries.attachmentsQueries.selectForNote(noteId).executeAsList().map { it.path }.toSet() ==
                        setOf(sharedName, removedName))
                    check(File(app.mediaDir, sharedName).isFile && File(app.mediaDir, removedName).isFile)
                }
                "fail-save" -> app.db.driver.execute(
                    null,
                    "CREATE TRIGGER ui_five_fail BEFORE INSERT ON attachments WHEN NEW.note = $noteId BEGIN SELECT RAISE(ABORT, 'UI rollback probe'); END",
                    0,
                )
                "allow-save" -> app.db.driver.execute(null, "DROP TRIGGER IF EXISTS ui_five_fail", 0)
                "saved" -> {
                    val note = queries.notesQueries.selectAllNotes().executeAsList().first { it._id == noteId }
                    check(note.body == "Edited body" && note.pin == 1L)
                    val files = queries.attachmentsQueries.selectForNote(noteId).executeAsList()
                    check(files.size == 1 && files.single().path.startsWith("ui-five-added"))
                    check(File(app.mediaDir, files.single().path).isFile)
                    val removedRow = queries.attachmentsQueries.selectAllAttachments().executeAsList()
                        .firstOrNull { it.note == noteId && it.path == removedName }
                    check(removedRow != null && removedRow.deleted > 0L)
                    check(File(app.mediaDir, removedName).isFile)
                    check(File(app.mediaDir, sharedName).isFile)
                }
                "cleanup" -> {
                    app.db.driver.execute(null, "DROP TRIGGER IF EXISTS ui_five_fail", 0)
                    fixture.getString("countPrefix", null)?.let { prefix ->
                        app.db.driver.execute(null, "DELETE FROM notes WHERE uuid LIKE ?", 1) {
                            bindString(0, "$prefix-%")
                        }
                    }
                    val otherId = fixture.getLong("other", -1)
                    val paths = queries.attachmentsQueries.selectAllAttachments().executeAsList()
                        .filter { it.note == noteId || it.note == otherId }.map { it.path }
                    app.db.yiqi.transaction {
                        queries.attachmentsQueries.deleteForNote(noteId)
                        queries.attachmentsQueries.deleteForNote(otherId)
                        app.db.driver.execute(null, "DELETE FROM notes WHERE _id IN (?, ?)", 2) {
                            bindLong(0, noteId)
                            bindLong(1, otherId)
                        }
                        app.db.driver.execute(null, "DELETE FROM lists WHERE _id = ?", 1) {
                            bindLong(0, fixture.getLong("list", -1))
                        }
                    }
                    io.github.wufei.yiqi.notes.NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, paths)
                    app.getSharedPreferences("editor_drafts", 0).edit().remove("note:$noteId").commit()
                    fixture.edit().clear().commit()
                }
                else -> error("Unknown mode $mode")
            }
            result.putString("stream", "PASS $mode")
            instrumentation.finish(Activity.RESULT_OK, result)
        } catch (error: Throwable) {
            result.putString("stream", "FAIL $mode " + error.stackTraceToString())
            instrumentation.finish(Activity.RESULT_CANCELED, result)
        }
    }
}
