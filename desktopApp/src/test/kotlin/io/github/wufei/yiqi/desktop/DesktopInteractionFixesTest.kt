package io.github.wufei.yiqi.desktop

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.AppInfo
import io.github.wufei.yiqi.db.SchemaMigrations
import java.awt.event.KeyEvent
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopInteractionFixesTest {

    @Test
    fun awtOemKeysMapToWin32VirtualKeys() {
        assertEquals(0xBA, HotkeySpec.fromAwtKeyCode(KeyEvent.VK_SEMICOLON))
        assertEquals(0xBB, HotkeySpec.fromAwtKeyCode(KeyEvent.VK_EQUALS))
        assertEquals(0xBC, HotkeySpec.fromAwtKeyCode(KeyEvent.VK_COMMA))
        assertEquals(0xBD, HotkeySpec.fromAwtKeyCode(KeyEvent.VK_MINUS))
        assertEquals(0xBE, HotkeySpec.fromAwtKeyCode(KeyEvent.VK_PERIOD))
        assertEquals(0xBF, HotkeySpec.fromAwtKeyCode(KeyEvent.VK_SLASH))
        assertEquals(0xDB, HotkeySpec.fromAwtKeyCode(KeyEvent.VK_OPEN_BRACKET))
        assertEquals(0xDC, HotkeySpec.fromAwtKeyCode(KeyEvent.VK_BACK_SLASH))
        assertEquals(0xDD, HotkeySpec.fromAwtKeyCode(KeyEvent.VK_CLOSE_BRACKET))
    }

    @Test
    fun hotkeyLabelKnowsOemKeys() {
        assertEquals(";", HotkeySpec.vkName(0xBA))
        assertEquals("-", HotkeySpec.vkName(0xBD))
        assertEquals("/", HotkeySpec.vkName(0xBF))
    }

    @Test
    fun draftRegistryOnlyReportsLiveChangedEditors() {
        val controller = NoteEditorController()
        NoteDraftRegistry.register(controller)
        try {
            assertFalse(NoteDraftRegistry.anyChanges())
            controller.hasChanges = true
            assertTrue(NoteDraftRegistry.anyChanges())
            assertEquals(1, NoteDraftRegistry.changedControllers().size)
        } finally {
            NoteDraftRegistry.unregister(controller)
        }
        assertFalse(NoteDraftRegistry.anyChanges())
    }

    @Test
    fun windowsMediaPreservesTrashReferencedFilesAndAppInfoReflectsSync() {
        assertFalse(AppInfo.privacyNote.contains("完全离线"))
        assertTrue(AppInfo.privacyNote.contains("同步"))

        val tmp = Files.createTempDirectory("yiqi-win-media-t5-").toFile()
        val mediaDir = File(tmp, "media").apply { mkdirs() }
        val trashFile = File(mediaDir, "trash.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val orphanFile = File(mediaDir, "orphan.png").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val now = 1_800_000_000_000L
            val db = SchemaMigrations.openAndMigrate(driver, now)
            db.yiqi.ideasQueries.insertIdea("想法", now, "i-1", now)
            val ideaId = db.yiqi.ideasQueries.selectIdeaIdByUuid("i-1").executeAsOne()
            db.yiqi.attachmentsQueries.insertIdeaAttachment(ideaId, "trash.png", "image/png", 3L, 0L, 0L, "", "att-t", now)
            val attId = db.yiqi.attachmentsQueries.selectAttachmentIdByUuid("att-t").executeAsOne()
            db.yiqi.attachmentsQueries.softDeleteAttachment(now + 10L, now + 10L, attId)

            WindowsMedia.deleteUnusedMediaFiles(db, listOf("trash.png", "orphan.png"), mediaDir)
            assertTrue(trashFile.isFile, "Soft-deleted Trash attachment file must be preserved until purge")
            assertFalse(orphanFile.exists(), "Unreferenced orphan file must be deleted")

            db.yiqi.attachmentsQueries.deleteAttachment(attId)
            WindowsMedia.deleteUnusedMediaFiles(db, listOf("trash.png"), mediaDir)
            assertFalse(trashFile.exists(), "Once DB row is purged, disk file must be deleted")
        } finally {
            runCatching { driver.close() }
            tmp.deleteRecursively()
        }
    }
}
