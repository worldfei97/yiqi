package io.github.wufei.yiqi.backup

import io.github.wufei.yiqi.db.memDb
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject

/** 旧版备份协议验收：ZIP 往返、旧 schema 兼容、非法输入拒绝。 */
class BackupTest {

    private val now = 1_800_000_000_000L

    private fun tmpDir(): File =
        File(System.getProperty("java.io.tmpdir"), "yiqi-bak-" + System.nanoTime()).apply { mkdirs() }

    private fun seed(): io.github.wufei.yiqi.db.Db {
        val db = memDb()
        db.yiqi.listsQueries.insertList("Work", 4, 0, 1L, null, 0L)
        val listId = db.yiqi.listsQueries.selectListByName("Work").executeAsOne()._id
        db.yiqi.tasksQueries.insertOneOff("往返任务", "", 2, 1, now, now, null, listId, "uuid-1", now)
        db.yiqi.notesQueries.insertNote(null, "便签", "正文", null, now, now, "uuid-n", now)
        val noteId = db.yiqi.notesQueries.selectAllNotes().executeAsList().single()._id
        db.yiqi.attachmentsQueries.insertAttachment(noteId, "img/photo.png", "image/png", 3, 0, 0)
        return db
    }

    @Test fun `导出导入往返`() {
        val db = seed()
        val media = "PNGDATA-8f3a".toByteArray()
        val settings = buildJsonObject { put("list_color:work", 5) }
        val out = ByteArrayOutputStream()
        Backup.exportTo(out, db, settings) { name -> if (name == "photo.png") media else null }
        val bytes = out.toByteArray()

        val db2 = memDb()
        val mediaDir = tmpDir()
        try {
            val result = Backup.importFrom(bytes, db2, mediaDir, safety = "pre-import.zip")
            assertEquals(1, result.tasks)
            assertEquals(1, result.notes)
            assertEquals("pre-import.zip", result.safety)
            assertEquals(5L, result.settings?.get("list_color:work")?.jsonPrimitive?.longOrNull)

            val t = db2.yiqi.tasksQueries.selectAllTasks().executeAsList().single()
            assertEquals("往返任务", t.title)
            assertEquals("uuid-1", t.uuid)
            assertEquals(2L, t.priority)
            assertEquals(1L, t.list_id) // 备份保留本地 _id，两库一致
            assertEquals(now, t.updated_at)

            assertEquals("image/png", db2.yiqi.attachmentsQueries.selectAllAttachments().executeAsList().single().mime)
            kotlin.test.assertTrue(media.contentEquals(File(mediaDir, "photo.png").readBytes()), "媒体文件字节应一致")
        } finally {
            mediaDir.deleteRecursively()
        }
    }

    @Test fun `旧版备份仍可读（缺新列落默认值）`() {
        val db = memDb()
        val legacy = """
            {"app":"yiqi","format":1,"schema":10,"exported":1000,
             "tables":{"tasks":[{"_id":1,"title":"旧任务","done":0,"created":123,"note":"","priority":0,"private":0,"deleted":0}]}}
        """.trimIndent()
        val mediaDir = tmpDir()
        try {
            val result = Backup.importFrom(legacy.toByteArray(), db, mediaDir)
            assertEquals(1, result.tasks)
            val t = db.yiqi.tasksQueries.selectAllTasks().executeAsList().single()
            assertEquals("旧任务", t.title)
            assertNull(t.uuid)
            assertEquals(0L, t.updated_at)
        } finally {
            mediaDir.deleteRecursively()
        }
    }

    @Test fun `布尔值按一或零进库`() {
        val db = memDb()
        val legacy = """
            {"app":"yiqi","format":1,"schema":10,
             "tables":{"tasks":[{"_id":1,"title":"布", "done": true, "created": 5}]}}
        """.trimIndent()
        val mediaDir = tmpDir()
        try {
            Backup.importFrom(legacy.toByteArray(), db, mediaDir)
            assertEquals(1L, db.yiqi.tasksQueries.selectAllTasks().executeAsList().single().done)
        } finally {
            mediaDir.deleteRecursively()
        }
    }

    @Test fun `非意栖备份拒绝`() {
        val dir = tmpDir()
        try {
            assertFailsWith<IllegalArgumentException> {
                Backup.importFrom("""{"app":"other","format":1}""".toByteArray(), memDb(), dir)
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun `高版本备份拒绝`() {
        val dir = tmpDir()
        try {
            assertFailsWith<IllegalArgumentException> {
                Backup.importFrom("""{"app":"yiqi","format":1,"schema":99,"tables":{"tasks":[]}}""".toByteArray(), memDb(), dir)
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun `缺任务表拒绝`() {
        val dir = tmpDir()
        try {
            assertFailsWith<IllegalArgumentException> {
                Backup.importFrom("""{"app":"yiqi","format":1,"schema":10,"tables":{"lists":[]}}""".toByteArray(), memDb(), dir)
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun `文件名清洗防路径穿越`() {
        assertEquals("a.png", Backup.safeName("img/a.png"))
        assertEquals("a.png", Backup.safeName("a.png"))
        // 取最后一段即化解穿越，旧版语义如此
        assertEquals("a.png", Backup.safeName("../a.png"))
        assertFailsWith<IllegalArgumentException> { Backup.safeName("") }
        assertFailsWith<IllegalArgumentException> { Backup.safeName("白名单外.png") }
    }
}
