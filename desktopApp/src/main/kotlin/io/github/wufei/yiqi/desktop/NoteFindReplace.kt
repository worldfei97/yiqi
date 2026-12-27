package io.github.wufei.yiqi.desktop

internal data class NoteFindMatch(
    val start: Int,
    val endExclusive: Int,
)

internal fun findNoteMatches(
    text: String,
    query: String,
    matchCase: Boolean,
): List<NoteFindMatch> {
    if (text.isEmpty() || query.isEmpty()) return emptyList()
    val matches = ArrayList<NoteFindMatch>()
    var searchFrom = 0
    val ignoreCase = !matchCase
    while (searchFrom <= text.length - query.length) {
        val idx = text.indexOf(query, startIndex = searchFrom, ignoreCase = ignoreCase)
        if (idx < 0) break
        val endExclusive = idx + query.length
        matches.add(NoteFindMatch(idx, endExclusive))
        searchFrom = endExclusive
    }
    return matches
}

internal fun stepMatchIndex(currentIndex: Int, matchCount: Int, delta: Int): Int {
    if (matchCount <= 0) return -1
    if (currentIndex !in 0 until matchCount) {
        return if (delta >= 0) 0 else matchCount - 1
    }
    val mod = (currentIndex + delta) % matchCount
    return if (mod < 0) mod + matchCount else mod
}

internal fun nextMatchIndexAfterReplace(remaining: List<NoteFindMatch>, replacedRange: IntRange): Int {
    if (remaining.isEmpty()) return -1
    val afterReplaced = remaining.indexOfFirst { it.start >= replacedRange.last + 1 }
    return if (afterReplaced >= 0) afterReplaced else 0
}

internal fun replaceMatchAt(
    text: String,
    match: NoteFindMatch,
    replacement: String,
): Pair<String, IntRange> {
    require(match.start in 0..match.endExclusive && match.endExclusive <= text.length) {
        "Match range [${match.start}, ${match.endExclusive}) out of bounds for length ${text.length}"
    }
    val updated = buildString(text.length - (match.endExclusive - match.start) + replacement.length) {
        append(text, 0, match.start)
        append(replacement)
        append(text, match.endExclusive, text.length)
    }
    return updated to (match.start until (match.start + replacement.length))
}

internal fun replaceAllMatches(
    text: String,
    query: String,
    replacement: String,
    matchCase: Boolean,
): Pair<String, Int> {
    val matches = findNoteMatches(text, query, matchCase)
    if (matches.isEmpty()) return text to 0
    val out = StringBuilder(text.length + matches.size * (replacement.length - query.length).coerceAtLeast(0))
    var cursor = 0
    for (match in matches) {
        if (match.start > cursor) {
            out.append(text, cursor, match.start)
        }
        out.append(replacement)
        cursor = match.endExclusive
    }
    if (cursor < text.length) {
        out.append(text, cursor, text.length)
    }
    return out.toString() to matches.size
}

internal fun estimateScrollFractionForOffset(text: String, offset: Int): Float {
    if (text.isEmpty()) return 0f
    val clamped = offset.coerceIn(0, text.length)
    var totalLines = 1
    var targetLine = 0
    for (i in text.indices) {
        if (text[i] == '\n') {
            if (i < clamped) targetLine++
            totalLines++
        }
    }
    if (totalLines <= 1) return 0f
    return (targetLine.toFloat() / (totalLines - 1).toFloat()).coerceIn(0f, 1f)
}
