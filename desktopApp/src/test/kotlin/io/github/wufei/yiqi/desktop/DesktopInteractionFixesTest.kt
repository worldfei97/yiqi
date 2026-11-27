package io.github.wufei.yiqi.desktop

import java.awt.event.KeyEvent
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
}
