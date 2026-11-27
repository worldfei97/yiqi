package io.github.wufei.yiqi.notes

import java.net.URLDecoder
import java.net.URLEncoder

/** Portable note format and local attachment references used by both platforms. */
object Markdown {
    const val FORMAT = "markdown"
    const val PLAIN_FORMAT = "plain"

    data class Block(
        val kind: String,
        val text: String,
        val level: Int = 0,
        val meta: String = "",
        val checked: Boolean? = null,
        val lineIndex: Int = -1,
        val rows: List<List<String>> = emptyList(),
    )

    sealed class InlineNode {
        data class Text(val text: String) : InlineNode()
        data class Code(val text: String) : InlineNode()
        data class Bold(val children: List<InlineNode>) : InlineNode()
        data class Italic(val children: List<InlineNode>) : InlineNode()
        data class Strike(val children: List<InlineNode>) : InlineNode()
        data class Link(val label: String, val url: String) : InlineNode()
    }

    private val headingRegex = Regex("^(#{1,6})\\s+(.+)$")
    private val listRegex = Regex("^(?:[-+*]|\\d+[.)])\\s+(.*)$")
    private val taskPrefixRegex = Regex("^\\[([ xX])](?:\\s+(.*))?$")
    // 允许目标路径中出现成对括号（如「截图 (1).png」），Markdown 链接/图片目标才不会被截断。
    private val linkTargetPattern = "(?:[^()]|\\([^()]*\\))+"
    private val imageRegex = Regex("^!\\[([^]]*)]\\(($linkTargetPattern)\\)$")
    private val ruleRegex = Regex("^([-*_])(?:\\s*\\1){2,}$")
    private val inlineLinkRegex = Regex("^\\[([^]]+)]\\(($linkTargetPattern)\\)")
    private val inlineDelimiters = listOf("**", "__", "~~", "`", "*", "_")
    private val tableSepCellRegex = Regex("^:?-{2,}:?$")

    fun attachment(path: String): String =
        "media/" + URLEncoder.encode(path, "UTF-8").replace("+", "%20")

    fun attachmentPath(target: String): String? {
        if (!target.startsWith("media/")) return null
        val name = runCatching { URLDecoder.decode(target.removePrefix("media/"), "UTF-8") }.getOrNull()
            ?: return null
        return name.takeIf { it.isNotEmpty() && it != "." && it != ".." && '/' !in it && '\\' !in it }
    }

    fun blocks(source: String): List<Block> {
        val result = mutableListOf<Block>()
        val paragraph = mutableListOf<String>()
        fun flush() {
            if (paragraph.isNotEmpty()) {
                result += Block("paragraph", paragraph.joinToString("\n"))
                paragraph.clear()
            }
        }
        val lines = source.replace("\r\n", "\n").replace("\r", "\n").split('\n')
        var index = 0
        while (index < lines.size) {
            val lineIdx = index
            val line = lines[index]
            val trimmed = line.trimStart()

            // 1. Fenced code block (with optional language identifier)
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                flush()
                index++
                val marker = trimmed.takeWhile { it == trimmed.first() }
                val lang = trimmed.substring(marker.length).trim()
                val closeRegex = Regex("${Regex.escape(marker.first().toString())}{${marker.length},}")
                val code = mutableListOf<String>()
                while (index < lines.size && !lines[index].trim().matches(closeRegex)) {
                    code += lines[index++]
                }
                if (index < lines.size) index++
                result += Block("code", code.joinToString("\n"), meta = lang, lineIndex = lineIdx)
                continue
            }

            // 2. Blank line
            if (line.isBlank()) {
                flush()
                index++
                continue
            }

            // 3. Heading
            val heading = headingRegex.matchEntire(trimmed)
            if (heading != null) {
                flush()
                index++
                result += Block("heading", heading.groupValues[2], level = heading.groupValues[1].length, lineIndex = lineIdx)
                continue
            }

            // 4. Standalone image
            val image = imageRegex.matchEntire(trimmed)
            if (image != null) {
                flush()
                index++
                result += Block("image", image.groupValues[2], meta = image.groupValues[1], lineIndex = lineIdx)
                continue
            }

            // 5. Horizontal rule
            if (ruleRegex.matches(trimmed)) {
                flush()
                index++
                result += Block("rule", "", lineIndex = lineIdx)
                continue
            }

            // 6. Blockquote (merge consecutive '>' lines, including blank '>' and nested '> >' lines)
            if (trimmed == ">" || trimmed.startsWith(">")) {
                flush()
                val quoteLines = mutableListOf<String>()
                while (index < lines.size) {
                    val qTrim = lines[index].trimStart()
                    if (!qTrim.startsWith(">")) break
                    var rest = qTrim
                    while (rest.startsWith(">")) {
                        rest = rest.drop(1)
                        if (rest.startsWith(" ")) rest = rest.drop(1)
                        rest = rest.trimStart()
                    }
                    quoteLines += rest
                    index++
                }
                result += Block("quote", quoteLines.joinToString("\n"), lineIndex = lineIdx)
                continue
            }

            // 7. GFM Table (header + separator + 0..N rows)
            if (index + 1 < lines.size && '|' in line && isTableSeparator(lines[index + 1])) {
                val headerCells = splitTableRow(line)
                val sepCells = splitTableRow(lines[index + 1])
                if (headerCells.isNotEmpty() && sepCells.isNotEmpty()) {
                    flush()
                    val colCount = maxOf(headerCells.size, sepCells.size)
                    val tableRows = mutableListOf<List<String>>()
                    tableRows += padRow(headerCells, colCount)
                    index += 2
                    while (index < lines.size) {
                        val rowLine = lines[index]
                        if (rowLine.isBlank() || '|' !in rowLine) break
                        tableRows += padRow(splitTableRow(rowLine), colCount)
                        index++
                    }
                    val flat = tableRows.joinToString("\n") { it.joinToString(" | ") }
                    result += Block("table", flat, lineIndex = lineIdx, rows = tableRows)
                    continue
                }
            }

            // 8. List / Task list (preserve leading indentation as nested level)
            val list = listRegex.matchEntire(trimmed)
            if (list != null) {
                flush()
                index++
                val leadingCols = line.takeWhile { it == ' ' || it == '\t' }
                    .sumOf { if (it == '\t') 2 else 1 }
                val indentLevel = (leadingCols / 2).coerceAtMost(8)
                val content = list.groupValues[1]
                val task = taskPrefixRegex.matchEntire(content)
                val isChecked = task?.let { it.groupValues[1] != " " }
                val markerText = when {
                    isChecked == false -> "☐ "
                    isChecked == true -> "☑ "
                    trimmed.first().isDigit() -> trimmed.substringBefore(' ') + " "
                    else -> "• "
                }
                val itemBody = task?.groupValues?.get(2) ?: content
                result += Block(
                    kind = "list",
                    text = markerText + itemBody,
                    level = indentLevel,
                    meta = markerText,
                    checked = isChecked,
                    lineIndex = lineIdx,
                )
                continue
            }

            // 9. Plain paragraph line
            paragraph += line
            index++
        }
        flush()
        return result
    }

    /** Parse inline Markdown spans with ASCII word-boundary checks for `_` / `__`. */
    fun parseInline(source: String, depth: Int = 0): List<InlineNode> {
        if (source.isEmpty()) return emptyList()
        if (depth > 8) return listOf(InlineNode.Text(source))
        val nodes = mutableListOf<InlineNode>()
        val buf = StringBuilder()
        fun flushText() {
            if (buf.isNotEmpty()) {
                nodes += InlineNode.Text(buf.toString())
                buf.setLength(0)
            }
        }
        var index = 0
        while (index < source.length) {
            if (source[index] == '\\' && index + 1 < source.length) {
                buf.append(source[index + 1])
                index += 2
                continue
            }
            if (source[index] == '[') {
                val link = inlineLinkRegex.find(source.substring(index))
                if (link != null) {
                    flushText()
                    nodes += InlineNode.Link(link.groupValues[1], link.groupValues[2])
                    index += link.value.length
                    continue
                }
            }
            val delimiter = inlineDelimiters.firstOrNull { source.startsWith(it, index) }
            if (delimiter != null) {
                val isUnderscore = delimiter == "_" || delimiter == "__"
                val canOpen = if (isUnderscore) {
                    val prev = source.getOrNull(index - 1)
                    val next = source.getOrNull(index + delimiter.length)
                    !isUnderscoreBoundaryBlocker(prev) && next != null && !next.isWhitespace() && next != '_'
                } else {
                    true
                }
                if (canOpen) {
                    val end = findClosingDelimiter(source, delimiter, index + delimiter.length, isUnderscore)
                    if (end > index + delimiter.length) {
                        flushText()
                        val content = source.substring(index + delimiter.length, end)
                        nodes += when (delimiter) {
                            "**", "__" -> InlineNode.Bold(parseInline(content, depth + 1))
                            "~~" -> InlineNode.Strike(parseInline(content, depth + 1))
                            "`" -> InlineNode.Code(content)
                            else -> InlineNode.Italic(parseInline(content, depth + 1))
                        }
                        index = end + delimiter.length
                        continue
                    }
                }
            }
            buf.append(source[index++])
        }
        flushText()
        return nodes
    }

    private fun findClosingDelimiter(text: String, delimiter: String, fromIndex: Int, checkWordBoundary: Boolean): Int {
        var pos = fromIndex
        while (pos <= text.length - delimiter.length) {
            val found = text.indexOf(delimiter, pos)
            if (found < 0) return -1
            if (delimiter == "*" && text.startsWith("**", found)) {
                pos = found + 2
                continue
            }
            if (checkWordBoundary) {
                val prev = text.getOrNull(found - 1)
                val after = text.getOrNull(found + delimiter.length)
                if (prev != null && !prev.isWhitespace() && prev != '_' && !isUnderscoreBoundaryBlocker(after)) {
                    return found
                }
                pos = found + delimiter.length
            } else {
                return found
            }
        }
        return -1
    }

    private fun isUnderscoreBoundaryBlocker(c: Char?): Boolean =
        c != null && (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_')

    private fun isTableSeparator(line: String): Boolean {
        if ('|' !in line && !line.trim().startsWith("-")) return false
        val cells = splitTableRow(line)
        return cells.isNotEmpty() && cells.all { tableSepCellRegex.matches(it) }
    }

    private fun splitTableRow(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith("|")) s = s.drop(1)
        if (s.endsWith("|") && !s.endsWith("\\|")) s = s.dropLast(1)
        val cells = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length && s[i + 1] == '|') {
                cur.append('|')
                i += 2
            } else if (s[i] == '|') {
                cells += cur.toString().trim()
                cur.setLength(0)
                i++
            } else {
                cur.append(s[i++])
            }
        }
        cells += cur.toString().trim()
        return cells
    }

    private fun padRow(cells: List<String>, count: Int): List<String> = when {
        cells.size == count -> cells
        cells.size < count -> cells + List(count - cells.size) { "" }
        else -> cells.take(count)
    }

    private fun flattenInline(nodes: List<InlineNode>): String = buildString {
        for (node in nodes) {
            when (node) {
                is InlineNode.Text -> append(node.text)
                is InlineNode.Code -> append(node.text)
                is InlineNode.Bold -> append(flattenInline(node.children))
                is InlineNode.Italic -> append(flattenInline(node.children))
                is InlineNode.Strike -> append(flattenInline(node.children))
                is InlineNode.Link -> append(node.label)
            }
        }
    }

    fun plainText(source: String): String = blocks(source).mapNotNull { block ->
        when (block.kind) {
            "image", "rule" -> null
            "code" -> block.text
            "table" -> block.rows.joinToString("\n") { row ->
                row.joinToString(" | ") { cell -> flattenInline(parseInline(cell)) }
            }
            else -> flattenInline(parseInline(block.text))
        }
    }.filter { it.isNotBlank() }.joinToString("\n").trim()

    /** Toggle `- [ ]` <-> `- [x]` on the given 0-based source line index while preserving line endings. */
    fun toggleChecklistLine(source: String, lineIndex: Int): String {
        if (lineIndex < 0) return source
        val useCrLf = "\r\n" in source
        val normalized = source.replace("\r\n", "\n")
        val lines = normalized.split('\n').toMutableList()
        if (lineIndex >= lines.size) return source
        val target = lines[lineIndex]
        val regex = Regex("^([ \\t]*(?:[-+*]|\\d+[.)])\\s+\\[)([ xX])(].*)$")
        val match = regex.matchEntire(target) ?: return source
        val toggled = if (match.groupValues[2] == " ") "x" else " "
        lines[lineIndex] = match.groupValues[1] + toggled + match.groupValues[3]
        return lines.joinToString(if (useCrLf) "\r\n" else "\n")
    }

    /** Remove all Markdown image references pointing to the given local attachment filename. */
    fun removeAttachmentReferences(source: String, relPath: String): String {
        if (source.isEmpty() || relPath.isEmpty()) return source
        val useCrLf = "\r\n" in source
        val normalized = source.replace("\r\n", "\n")
        val inlineImgRegex = Regex("!\\[[^]]*]\\(($linkTargetPattern)\\)")
        val keptLines = mutableListOf<String>()
        var removedStandalone = false
        for (line in normalized.split('\n')) {
            val trimmed = line.trim()
            val standalone = imageRegex.matchEntire(trimmed)
            if (standalone != null && attachmentPath(standalone.groupValues[2]) == relPath) {
                removedStandalone = true
                continue
            }
            val cleaned = inlineImgRegex.replace(line) { m ->
                if (attachmentPath(m.groupValues[1]) == relPath) "" else m.value
            }
            if (removedStandalone && cleaned.isBlank() && (keptLines.isEmpty() || keptLines.last().isBlank())) {
                removedStandalone = false
                continue
            }
            removedStandalone = false
            keptLines += cleaned
        }
        val joined = keptLines.joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trimEnd('\n')
        return if (useCrLf) joined.replace("\n", "\r\n") else joined
    }

    /** 统计 Markdown 正文中的待办清单进度（已完成数 to 总数），代码块内的伪清单自动忽略。 */
    fun checklistStats(source: String): Pair<Int, Int> {
        if (source.isBlank()) return 0 to 0
        var done = 0
        var total = 0
        for (block in blocks(source)) {
            if (block.kind == "list" && block.checked != null) {
                total++
                if (block.checked) done++
            }
        }
        return done to total
    }

    /** 在正文末尾（自动处理换行）追加一行轻量 Markdown 语法模板，供移动端快捷工具栏使用。 */
    fun appendLineSnippet(source: String, snippet: String): String {
        if (source.isEmpty()) return snippet
        return if (source.endsWith("\n")) source + snippet else "$source\n$snippet"
    }
}
