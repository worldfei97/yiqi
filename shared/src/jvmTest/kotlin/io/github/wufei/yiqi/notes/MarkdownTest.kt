package io.github.wufei.yiqi.notes

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.backup.Backup
import io.github.wufei.yiqi.db.YiqiDatabase
import io.github.wufei.yiqi.db.memDb
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarkdownTest {
    @Test fun blocksAndLiteralCode() {
        val blocks = Markdown.blocks("# 发布\r\n\r\n- [ ] 验收\n> 说明\n```kotlin\n# literal\n**code**\n```\n尾段")
        assertEquals(listOf("heading", "list", "quote", "code", "paragraph"), blocks.map { it.kind })
        assertEquals("☐ 验收", blocks[1].text)
        assertEquals(false, blocks[1].checked)
        assertEquals(2, blocks[1].lineIndex)
        assertEquals("# literal\n**code**", blocks[3].text)
        assertEquals("kotlin", blocks[3].meta)
        assertEquals("**unfinished", Markdown.blocks("```\n**unfinished").single().text)
    }

    @Test fun nestedListsPreserveIndentLevel() {
        val md = "- 一级\n  - 二级\n    - 三级\n\t- Tab二级\n  - [x] 子任务"
        val blocks = Markdown.blocks(md)
        assertEquals(5, blocks.size)
        assertEquals(listOf(0, 1, 2, 1, 1), blocks.map { it.level })
        assertEquals(listOf(null, null, null, null, true), blocks.map { it.checked })
        assertEquals("☑ 子任务", blocks[4].text)
    }

    @Test fun gfmTableParsingAndPlainText() {
        val md = """
            | 功能 | 状态 | 备注 |
            | --- | :---: | ---: |
            | 嵌套列表 | **已完成** | 支持缩进 |
            | 表格 | `GFM` | [文档](https://example.com) |
        """.trimIndent()
        val blocks = Markdown.blocks(md)
        assertEquals(1, blocks.size)
        val table = blocks.single()
        assertEquals("table", table.kind)
        assertEquals(3, table.rows.size)
        assertEquals(listOf("功能", "状态", "备注"), table.rows[0])
        assertEquals(listOf("嵌套列表", "**已完成**", "支持缩进"), table.rows[1])
        assertEquals(listOf("表格", "`GFM`", "[文档](https://example.com)"), table.rows[2])
        val plain = Markdown.plainText(md)
        assertTrue("嵌套列表 | 已完成 | 支持缩进" in plain)
        assertTrue("表格 | GFM | 文档" in plain)
        assertTrue("**" !in plain && "https://" !in plain)
    }

    @Test fun multilineBlockquoteWithBlankQuoteLine() {
        val md = "> 第一行\n>\n> > 嵌套引用\n>>> 三层引用"
        val blocks = Markdown.blocks(md)
        assertEquals(1, blocks.size)
        assertEquals("quote", blocks[0].kind)
        assertEquals("第一行\n\n嵌套引用\n三层引用", blocks[0].text)
    }

    @Test fun underscoreWordBoundary() {
        val literal = Markdown.parseInline("变量 foo_bar_baz 和 body_format_id 以及 a__b__c")
        assertTrue(literal.none { it is Markdown.InlineNode.Italic || it is Markdown.InlineNode.Bold })
        assertEquals("变量 foo_bar_baz 和 body_format_id 以及 a__b__c", Markdown.plainText("变量 foo_bar_baz 和 body_format_id 以及 a__b__c"))

        val emphasized = Markdown.parseInline("前缀 _斜体_ 和 __粗体__ 结尾")
        assertTrue(emphasized.any { it is Markdown.InlineNode.Italic })
        assertTrue(emphasized.any { it is Markdown.InlineNode.Bold })
        assertEquals("前缀 斜体 和 粗体 结尾", Markdown.plainText("前缀 _斜体_ 和 __粗体__ 结尾"))
    }

    @Test fun checklistToggleWriteback() {
        val src = "# 清单\n- [ ] 第一项\n  - [x] 子项\n普通行"
        val toggled1 = Markdown.toggleChecklistLine(src, 1)
        assertEquals("# 清单\n- [x] 第一项\n  - [x] 子项\n普通行", toggled1)
        val toggled2 = Markdown.toggleChecklistLine(toggled1, 2)
        assertEquals("# 清单\n- [x] 第一项\n  - [ ] 子项\n普通行", toggled2)
        // Non-checklist line remains unchanged
        assertEquals(toggled2, Markdown.toggleChecklistLine(toggled2, 3))
    }

    @Test fun removeAttachmentReferencesCleansBody() {
        val img = Markdown.attachment("截图 (1).png")
        val src = "第一段\n\n![]($img)\n\n第二段"
        assertEquals("第一段\n\n第二段", Markdown.removeAttachmentReferences(src, "截图 (1).png"))
    }

    @Test fun editorToggleInlineAndLinePrefixes() {
        // Bold toggle on -> off without stacking ****
        val boldOn = MarkdownEditorLogic.toggleInline("hello world", 6, 11, "**")
        assertEquals("hello **world**", boldOn.text)
        assertEquals(8, boldOn.selectionStart)
        assertEquals(13, boldOn.selectionEnd)

        val boldOff = MarkdownEditorLogic.toggleInline(boldOn.text, boldOn.selectionStart, boldOn.selectionEnd, "**")
        assertEquals("hello world", boldOff.text)
        assertEquals(6, boldOff.selectionStart)
        assertEquals(11, boldOff.selectionEnd)

        // Multi-line bullet prefix toggle without extra blank lines
        val multi = "甲\n乙\n丙"
        val bulOn = MarkdownEditorLogic.toggleLinePrefix(multi, 0, multi.length, MarkdownEditorLogic.LinePrefixKind.BULLET)
        assertEquals("- 甲\n- 乙\n- 丙", bulOn.text)
        val bulOff = MarkdownEditorLogic.toggleLinePrefix(bulOn.text, bulOn.selectionStart, bulOn.selectionEnd, MarkdownEditorLogic.LinePrefixKind.BULLET)
        assertEquals("甲\n乙\n丙", bulOff.text)

        // Link insertion selects URL portion
        val link = MarkdownEditorLogic.insertLink("看官网", 1, 3)
        assertEquals("看[官网](https://)", link.text)
        assertEquals("https://", link.text.substring(link.selectionStart, link.selectionEnd))
    }

    @Test fun editorEnterContinueAndExitAndTabIndent() {
        // Unordered list continue
        val u1 = MarkdownEditorLogic.handleEnter("- 第一项", 5, 5)
        assertNotNull(u1)
        assertEquals("- 第一项\n- ", u1.text)
        // Empty bullet exits list
        val uExit = MarkdownEditorLogic.handleEnter(u1.text, u1.selectionStart, u1.selectionEnd)
        assertNotNull(uExit)
        assertEquals("- 第一项\n", uExit.text)

        // Ordered list auto-increment
        val o1 = MarkdownEditorLogic.handleEnter("1. 需求", 5, 5)
        assertNotNull(o1)
        assertEquals("1. 需求\n2. ", o1.text)

        // Completed task continues as unchecked task
        val t1 = MarkdownEditorLogic.handleEnter("- [x] 完成项", 9, 9)
        assertNotNull(t1)
        assertEquals("- [x] 完成项\n- [ ] ", t1.text)

        // Quote continue & empty quote exit
        val q1 = MarkdownEditorLogic.handleEnter("> 引用", 4, 4)
        assertNotNull(q1)
        assertEquals("> 引用\n> ", q1.text)
        val qExit = MarkdownEditorLogic.handleEnter(q1.text, q1.selectionStart, q1.selectionEnd)
        assertNotNull(qExit)
        assertEquals("> 引用\n", qExit.text)

        // Tab & Shift+Tab indent/outdent
        val indented = MarkdownEditorLogic.handleTab("- 子项", 4, 4, shift = false)
        assertEquals("  - 子项", indented.text)
        val outdented = MarkdownEditorLogic.handleTab(indented.text, indented.selectionStart, indented.selectionEnd, shift = true)
        assertEquals("- 子项", outdented.text)

        // Insert image at cursor
        val inserted = MarkdownEditorLogic.insertAtCursor("前文后文", 2, 2, "![](media/a.png)")
        assertEquals("前文\n![](media/a.png)\n后文", inserted.text)

        // Split idea to Markdown note
        val (ideaTitle, ideaBody) = MarkdownEditorLogic.splitIdeaToMarkdownNote("周会纪要\n- 确认需求\n- 对齐排期", "")
        assertEquals("周会纪要", ideaTitle)
        assertEquals("- 确认需求\n- 对齐排期", ideaBody)
    }

    @Test fun readableSummary() {
        assertEquals("标题\n正文 链接", Markdown.plainText("## 标题\n\n**正文** [链接](https://example.com)"))
    }

    @Test fun portableAttachmentNames() {
        val name = "中文截图 (2)+ #.png"
        assertEquals(name, Markdown.attachmentPath(Markdown.attachment(name)))
        assertNull(Markdown.attachmentPath("media/..%2Fsecret"))
        assertNull(Markdown.attachmentPath("media/%"))
        assertNull(Markdown.attachmentPath("https://example.com/image.png"))
    }

    @Test fun existingDatabaseKeepsPlainTextAndPinMigration() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            driver.execute(null, "CREATE TABLE notes (_id INTEGER PRIMARY KEY, body TEXT)", 0)
            driver.execute(null, "INSERT INTO notes VALUES (1, '# literal **text**')", 0)
            YiqiDatabase.Schema.migrate(driver, 1, 2).value
            val format = driver.executeQuery(null, "SELECT body_format FROM notes", { cursor ->
                cursor.next()
                app.cash.sqldelight.db.QueryResult.Value(cursor.getString(0))
            }, 0).value
            assertEquals("plain", format)

            YiqiDatabase.Schema.migrate(driver, 2, 3).value
            val pin = driver.executeQuery(null, "SELECT pin FROM notes", { cursor ->
                cursor.next()
                app.cash.sqldelight.db.QueryResult.Value(cursor.getLong(0))
            }, 0).value
            assertEquals(0L, pin)

            driver.execute(null, "CREATE TABLE series (_id INTEGER PRIMARY KEY, title TEXT)", 0)
            driver.execute(null, "INSERT INTO series VALUES (1, 'daily')", 0)
            YiqiDatabase.Schema.migrate(driver, 3, 4).value
            val subsJson = driver.executeQuery(null, "SELECT subs_json FROM series", { cursor ->
                cursor.next()
                app.cash.sqldelight.db.QueryResult.Value(cursor.getString(0))
            }, 0).value
            assertEquals("", subsJson)
        } finally { driver.close() }
    }

    @Test fun markdownBackupRoundTripAndOldBackupDefaults() {
        val source = memDb()
        val target = memDb()
        val dir = Files.createTempDirectory("yiqi-markdown").toFile()
        try {
            val filename = "中文截图 (2)+ #.png"
            val body = "## 正文\n\n![](${Markdown.attachment(filename)})"
            val media = byteArrayOf(1, 2, 3)
            source.yiqi.notesQueries.insertNote(null, "标题", body, null, 1, 1, "md-test", 1)
            val id = source.yiqi.notesQueries.selectNoteIdByUuid("md-test").executeAsOne()
            source.yiqi.notesQueries.setNoteFormat(Markdown.FORMAT, 1, id)
            source.yiqi.notesQueries.setNotePin(1L, 1, id)
            source.yiqi.attachmentsQueries.insertAttachment(id, filename, "image/png", 3, 0, 0)
            val output = ByteArrayOutputStream()
            Backup.exportTo(output, source, null) { media }
            Backup.importFrom(output.toByteArray(), target, dir)
            val note = target.yiqi.notesQueries.selectAllNotes().executeAsList().single()
            assertEquals(Markdown.FORMAT, note.body_format)
            assertEquals(1L, note.pin)
            assertEquals(body, note.body)
            val restoredPath = Markdown.attachmentPath(Markdown.blocks(note.body).last().text)
            assertEquals(filename, restoredPath)
            kotlin.test.assertContentEquals(media, dir.resolve(restoredPath!!).readBytes())
            val legacy = """{"app":"yiqi","format":1,"schema":12,"tables":{"lists":[{"_id":1,"name":"默认","color":1}],"tasks":[],"notes":[{"_id":1,"list_id":1,"body":"# literal","created":1,"updated":1}]}}"""
            Backup.importFrom(legacy.toByteArray(), target, dir)
            val legacyNote = target.yiqi.notesQueries.selectAllNotes().executeAsList().single()
            assertEquals("plain", legacyNote.body_format)
            assertEquals(0L, legacyNote.pin)
        } finally {
            source.driver.close()
            target.driver.close()
            dir.deleteRecursively()
        }
    }

    @Test fun checklistStatsAndSnippet() {
        val md = "# 标题\n- [ ] 待做1\n- [x] 已完成1\n  - [X] 已完成2\n```md\n- [ ] 代码块里不算\n```\n- 普通列表"
        assertEquals(2 to 3, Markdown.checklistStats(md))
        assertEquals(0 to 0, Markdown.checklistStats("纯文字段落"))
        assertEquals("- [ ] ", Markdown.appendLineSnippet("", "- [ ] "))
        assertEquals("第一行\n- [ ] ", Markdown.appendLineSnippet("第一行", "- [ ] "))
        assertEquals("第一行\n- [ ] ", Markdown.appendLineSnippet("第一行\n", "- [ ] "))
    }
}
