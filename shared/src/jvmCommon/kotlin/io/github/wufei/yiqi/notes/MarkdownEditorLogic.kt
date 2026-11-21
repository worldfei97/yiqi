package io.github.wufei.yiqi.notes

/**
 * Pure text/selection editing operations for the desktop Markdown editor.
 * Kept in `shared` so all keyboard and toolbar behaviors are unit-tested on JVM.
 */
object MarkdownEditorLogic {

    data class EditResult(
        val text: String,
        val selectionStart: Int,
        val selectionEnd: Int,
    )

    enum class LinePrefixKind {
        HEADING_1,
        HEADING_2,
        HEADING_3,
        BULLET,
        ORDERED,
        TASK,
        QUOTE,
    }

    /** Toggle an inline wrap delimiter (`**`, `*`, `` ` ``, `~~`) without stacking duplicates. */
    fun toggleInline(text: String, selStart: Int, selEnd: Int, marker: String): EditResult {
        val start = minOf(selStart, selEnd).coerceIn(0, text.length)
        val end = maxOf(selStart, selEnd).coerceIn(0, text.length)
        val mLen = marker.length

        // Case 1: Empty selection inside an empty pair like `**|**` -> remove pair
        if (start == end) {
            if (hasExactMarkerBefore(text, start, marker) && hasExactMarkerAfter(text, end, marker)) {
                val updated = text.removeRange(start - mLen, end + mLen)
                val pos = start - mLen
                return EditResult(updated, pos, pos)
            }
            val updated = text.replaceRange(start, end, marker + marker)
            val pos = start + mLen
            return EditResult(updated, pos, pos)
        }

        // Case 2: Selection is wrapped right outside by marker: `**selected**`
        if (hasExactMarkerBefore(text, start, marker) && hasExactMarkerAfter(text, end, marker)) {
            val updated = text.substring(0, start - mLen) +
                text.substring(start, end) +
                text.substring(end + mLen)
            return EditResult(updated, start - mLen, end - mLen)
        }

        // Case 3: Selection itself includes the wrapping marker: `**selected**`
        val selected = text.substring(start, end)
        if (selected.length >= mLen * 2 &&
            selected.startsWith(marker) &&
            selected.endsWith(marker) &&
            !(marker == "*" && selected.startsWith("**") && selected.endsWith("**"))
        ) {
            val inner = selected.substring(mLen, selected.length - mLen)
            val updated = text.replaceRange(start, end, inner)
            return EditResult(updated, start, start + inner.length)
        }

        // Case 4: Wrap selection
        val updated = text.replaceRange(start, end, marker + selected + marker)
        return EditResult(updated, start + mLen, start + mLen + selected.length)
    }

    private fun hasExactMarkerBefore(text: String, index: Int, marker: String): Boolean {
        val mLen = marker.length
        if (index < mLen) return false
        if (!text.regionMatches(index - mLen, marker, 0, mLen)) return false
        if (marker == "*") {
            val beforePrev = text.getOrNull(index - 2)
            val afterHere = text.getOrNull(index)
            if (beforePrev == '*' || afterHere == '*') return false
        }
        return true
    }

    private fun hasExactMarkerAfter(text: String, index: Int, marker: String): Boolean {
        val mLen = marker.length
        if (index + mLen > text.length) return false
        if (!text.regionMatches(index, marker, 0, mLen)) return false
        if (marker == "*") {
            val beforeHere = text.getOrNull(index - 1)
            val afterNext = text.getOrNull(index + 1)
            if (beforeHere == '*' || afterNext == '*') return false
        }
        return true
    }

    private val headingPrefixRe = Regex("^([ \\t]*)(#{1,6})\\s+")
    private val taskPrefixRe = Regex("^([ \\t]*)(?:[-+*]\\s+\\[[ xX]]\\s+)")
    private val bulletPrefixRe = Regex("^([ \\t]*)(?:[-+*]\\s+)")
    private val orderedPrefixRe = Regex("^([ \\t]*)(?:\\d+[.)]\\s+)")
    private val quotePrefixRe = Regex("^([ \\t]*)(?:>\\s?)")

    /** Apply or remove a line-start prefix across the current line or all selected lines without blank lines. */
    fun toggleLinePrefix(text: String, selStart: Int, selEnd: Int, kind: LinePrefixKind): EditResult {
        val start = minOf(selStart, selEnd).coerceIn(0, text.length)
        val end = maxOf(selStart, selEnd).coerceIn(0, text.length)

        val blockStart = text.lastIndexOf('\n', (start - 1).coerceAtLeast(0)).let { if (start == 0 || it < 0) 0 else it + 1 }
        val effectiveEnd = if (end > start && text.getOrNull(end - 1) == '\n') end - 1 else end
        val blockEnd = text.indexOf('\n', effectiveEnd).let { if (it < 0) text.length else it }

        val segment = text.substring(blockStart, blockEnd)
        val lines = segment.split('\n')
        val nonBlankLines = lines.filter { it.isNotBlank() }.ifEmpty { lines }

        val allHaveTarget = nonBlankLines.all { lineHasKind(it, kind) }
        var orderedCounter = 1
        val transformed = lines.map { line ->
            if (lines.size > 1 && line.isBlank()) {
                line
            } else if (allHaveTarget) {
                removeKindPrefix(line, kind)
            } else {
                addOrReplaceKindPrefix(line, kind, orderedCounter++)
            }
        }
        val replacement = transformed.joinToString("\n")
        val updated = text.replaceRange(blockStart, blockEnd, replacement)
        return if (start == end && lines.size == 1) {
            val delta = replacement.length - segment.length
            val newPos = (start + delta).coerceIn(blockStart, blockStart + replacement.length)
            EditResult(updated, newPos, newPos)
        } else {
            EditResult(updated, blockStart, blockStart + replacement.length)
        }
    }

    private fun lineHasKind(line: String, kind: LinePrefixKind): Boolean = when (kind) {
        LinePrefixKind.HEADING_1 -> Regex("^[ \\t]*#\\s+").containsMatchIn(line)
        LinePrefixKind.HEADING_2 -> Regex("^[ \\t]*##\\s+").containsMatchIn(line)
        LinePrefixKind.HEADING_3 -> Regex("^[ \\t]*###\\s+").containsMatchIn(line)
        LinePrefixKind.TASK -> taskPrefixRe.containsMatchIn(line)
        LinePrefixKind.BULLET -> bulletPrefixRe.containsMatchIn(line) && !taskPrefixRe.containsMatchIn(line)
        LinePrefixKind.ORDERED -> orderedPrefixRe.containsMatchIn(line)
        LinePrefixKind.QUOTE -> quotePrefixRe.containsMatchIn(line)
    }

    private fun removeKindPrefix(line: String, kind: LinePrefixKind): String = when (kind) {
        LinePrefixKind.HEADING_1, LinePrefixKind.HEADING_2, LinePrefixKind.HEADING_3 ->
            headingPrefixRe.replaceFirst(line, "$1")
        LinePrefixKind.TASK -> taskPrefixRe.replaceFirst(line, "$1")
        LinePrefixKind.BULLET -> bulletPrefixRe.replaceFirst(line, "$1")
        LinePrefixKind.ORDERED -> orderedPrefixRe.replaceFirst(line, "$1")
        LinePrefixKind.QUOTE -> quotePrefixRe.replaceFirst(line, "$1")
    }

    private fun addOrReplaceKindPrefix(line: String, kind: LinePrefixKind, orderNum: Int): String {
        val indent = line.takeWhile { it == ' ' || it == '\t' }
        val rest = line.substring(indent.length)
        val targetPrefix = when (kind) {
            LinePrefixKind.HEADING_1 -> "# "
            LinePrefixKind.HEADING_2 -> "## "
            LinePrefixKind.HEADING_3 -> "### "
            LinePrefixKind.BULLET -> "- "
            LinePrefixKind.ORDERED -> "$orderNum. "
            LinePrefixKind.TASK -> "- [ ] "
            LinePrefixKind.QUOTE -> "> "
        }
        val stripped = when (kind) {
            LinePrefixKind.HEADING_1, LinePrefixKind.HEADING_2, LinePrefixKind.HEADING_3 ->
                rest.replaceFirst(Regex("^#{1,6}\\s+"), "")
            LinePrefixKind.BULLET, LinePrefixKind.ORDERED, LinePrefixKind.TASK ->
                rest.replaceFirst(Regex("^(?:[-+*]\\s+\\[[ xX]]\\s+|[-+*]\\s+|\\d+[.)]\\s+)"), "")
            LinePrefixKind.QUOTE -> rest
        }
        return indent + targetPrefix + stripped
    }

    /** Insert a Markdown link: wraps selected text and selects the URL part so the user can type/paste immediately. */
    fun insertLink(text: String, selStart: Int, selEnd: Int, defaultUrl: String = "https://"): EditResult {
        val start = minOf(selStart, selEnd).coerceIn(0, text.length)
        val end = maxOf(selStart, selEnd).coerceIn(0, text.length)
        val selected = text.substring(start, end)
        val isUrl = selected.startsWith("http://", true) || selected.startsWith("https://", true)
        return if (isUrl) {
            val inserted = "[]($selected)"
            val updated = text.replaceRange(start, end, inserted)
            EditResult(updated, start + 1, start + 1)
        } else {
            val label = selected.ifEmpty { "链接" }
            val inserted = "[$label]($defaultUrl)"
            val updated = text.replaceRange(start, end, inserted)
            val urlStart = start + 1 + label.length + 2
            EditResult(updated, urlStart, urlStart + defaultUrl.length)
        }
    }

    /** Insert a fenced code block cleanly around selection or at cursor. */
    fun insertCodeBlock(text: String, selStart: Int, selEnd: Int): EditResult {
        val start = minOf(selStart, selEnd).coerceIn(0, text.length)
        val end = maxOf(selStart, selEnd).coerceIn(0, text.length)
        val selected = text.substring(start, end)
        val needLeadingNl = start > 0 && text[start - 1] != '\n'
        val needTrailingNl = end < text.length && text[end] != '\n'
        val prefix = (if (needLeadingNl) "\n" else "") + "```\n"
        val suffix = "\n```" + (if (needTrailingNl) "\n" else "")
        val updated = text.replaceRange(start, end, prefix + selected + suffix)
        val codeStart = start + prefix.length
        return EditResult(updated, codeStart, codeStart + selected.length)
    }

    private val listContinueRe = Regex("^([ \\t]*)(?:([-+*])\\s+\\[([ xX])]([ \\t]*)|([-+*])([ \\t]+)|(\\d+)([.)])([ \\t]+)|(>+)([ \\t]*))(.*)$")

    /**
     * Auto-continue bullet, ordered, task, and quote lines on Enter.
     * Pressing Enter on an empty list/quote prefix clears the prefix and exits the list.
     * Returns null for ordinary lines so default Enter handling runs untouched.
     */
    fun handleEnter(text: String, selStart: Int, selEnd: Int): EditResult? {
        if (selStart != selEnd) return null
        val cursor = selStart.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', (cursor - 1).coerceAtLeast(0)).let { if (cursor == 0 || it < 0) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', cursor).let { if (it < 0) text.length else it }
        val line = text.substring(lineStart, lineEnd)
        val m = listContinueRe.matchEntire(line) ?: return null

        val indent = m.groupValues[1]
        val taskBullet = m.groupValues[2]
        val taskSpace = m.groupValues[4]
        val plainBullet = m.groupValues[5]
        val bulletSpace = m.groupValues[6]
        val orderNum = m.groupValues[7]
        val orderDelim = m.groupValues[8]
        val orderSpace = m.groupValues[9]
        val quoteMarkers = m.groupValues[10]
        val quoteSpace = m.groupValues[11]
        val content = m.groupValues[12]

        val prefixLen = line.length - content.length
        val col = cursor - lineStart
        if (col < prefixLen) return null

        // Empty list item -> clear prefix to exit the list cleanly
        if (content.isBlank() && cursor == lineEnd) {
            val updated = text.replaceRange(lineStart, lineEnd, "")
            return EditResult(updated, lineStart, lineStart)
        }

        val nextPrefix = when {
            taskBullet.isNotEmpty() -> "$indent$taskBullet [ ]${if (taskSpace.isEmpty()) " " else taskSpace}"
            plainBullet.isNotEmpty() -> "$indent$plainBullet$bulletSpace"
            orderNum.isNotEmpty() -> {
                val nextNum = (orderNum.toIntOrNull() ?: 1) + 1
                "$indent$nextNum$orderDelim$orderSpace"
            }
            quoteMarkers.isNotEmpty() -> "$indent$quoteMarkers${if (quoteSpace.isEmpty()) " " else quoteSpace}"
            else -> return null
        }

        val insertion = "\n$nextPrefix"
        val updated = text.replaceRange(cursor, cursor, insertion)
        val nextPos = cursor + insertion.length
        return EditResult(updated, nextPos, nextPos)
    }

    /** Indent (`Tab`) or outdent (`Shift+Tab`) current/selected lines or list items without losing editor focus. */
    fun handleTab(text: String, selStart: Int, selEnd: Int, shift: Boolean, spaces: Int = 2): EditResult {
        val start = minOf(selStart, selEnd).coerceIn(0, text.length)
        val end = maxOf(selStart, selEnd).coerceIn(0, text.length)
        val indentStr = " ".repeat(spaces)

        val blockStart = text.lastIndexOf('\n', (start - 1).coerceAtLeast(0)).let { if (start == 0 || it < 0) 0 else it + 1 }
        val effectiveEnd = if (end > start && text.getOrNull(end - 1) == '\n') end - 1 else end
        val blockEnd = text.indexOf('\n', effectiveEnd).let { if (it < 0) text.length else it }
        val segment = text.substring(blockStart, blockEnd)
        val lines = segment.split('\n')

        val isSingleLineNonList = lines.size == 1 && start == end && !shift && !listContinueRe.matches(segment)
        if (isSingleLineNonList) {
            val updated = text.replaceRange(start, end, indentStr)
            return EditResult(updated, start + indentStr.length, start + indentStr.length)
        }

        val transformed = if (shift) {
            lines.map { line ->
                when {
                    line.startsWith("\t") -> line.drop(1)
                    line.startsWith(indentStr) -> line.drop(spaces)
                    line.startsWith(" ") -> line.drop(1)
                    else -> line
                }
            }
        } else {
            lines.map { line -> indentStr + line }
        }
        val replacement = transformed.joinToString("\n")
        val updated = text.replaceRange(blockStart, blockEnd, replacement)
        return if (start == end && lines.size == 1) {
            val delta = replacement.length - segment.length
            val nextPos = (start + delta).coerceIn(blockStart, blockStart + replacement.length)
            EditResult(updated, nextPos, nextPos)
        } else {
            EditResult(updated, blockStart, blockStart + replacement.length)
        }
    }

    /** Insert Markdown block snippet (e.g. `![](media/...)`) at the current cursor position. */
    fun insertAtCursor(text: String, selStart: Int, selEnd: Int, snippet: String): EditResult {
        val start = minOf(selStart, selEnd).coerceIn(0, text.length)
        val end = maxOf(selStart, selEnd).coerceIn(0, text.length)
        val before = text.substring(0, start)
        val after = text.substring(end)
        val lead = when {
            before.isEmpty() -> ""
            before.endsWith("\n\n") -> ""
            before.endsWith("\n") -> ""
            else -> "\n"
        }
        val trail = when {
            after.isEmpty() -> ""
            after.startsWith("\n") -> ""
            else -> "\n"
        }
        val full = lead + snippet + trail
        val updated = before + full + after
        val cursor = before.length + lead.length + snippet.length
        return EditResult(updated, cursor, cursor)
    }

    /** Split an Idea into (title, markdownBody) when archiving into Notes: first line -> title, rest -> body. */
    fun splitIdeaToMarkdownNote(ideaTitle: String, ideaBody: String): Pair<String, String> {
        val combined = listOf(ideaTitle, ideaBody)
            .map { it.replace("\r\n", "\n").replace("\r", "\n") }
            .filter { it.isNotBlank() }
            .joinToString("\n")
            .trim()
        if (combined.isEmpty()) return "" to ""
        val nl = combined.indexOf('\n')
        if (nl < 0) return combined to ""
        val firstLine = combined.substring(0, nl).trim()
        val rest = combined.substring(nl + 1).trimStart('\n').trimEnd()
        return firstLine to rest
    }
}
