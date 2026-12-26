package io.github.wufei.yiqi.desktop

enum class DesktopCommandCategory(val label: String) {
    CREATE("新建"),
    NAVIGATE("跳转"),
    VIEW("外观与布局"),
    SYNC("同步与系统"),
}

data class DesktopCommand(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: DesktopCommandCategory,
    val keywords: List<String> = emptyList(),
    val shortcut: String? = null,
    val available: Boolean = true,
)

internal fun isCommandPaletteQuery(raw: String): Boolean {
    val trimmed = raw.trimStart()
    return trimmed.startsWith('>') || trimmed.startsWith('＞')
}

internal fun stripCommandPrefix(raw: String): String {
    val trimmed = raw.trimStart()
    if (trimmed.isEmpty()) return ""
    return if (trimmed.startsWith('>') || trimmed.startsWith('＞')) {
        trimmed.substring(1).trim()
    } else {
        trimmed.trim()
    }
}

internal fun filterDesktopCommands(
    commands: List<DesktopCommand>,
    query: String,
): List<DesktopCommand> {
    val availableCommands = commands.filter { it.available }
    val normalized = query.trim().lowercase()
    if (normalized.isEmpty()) return availableCommands

    val tokens = normalized.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val indexed = availableCommands.mapIndexedNotNull { originalIndex, cmd ->
        val titleLower = cmd.title.lowercase()
        val subtitleLower = cmd.subtitle.lowercase()
        val categoryLower = cmd.category.label.lowercase()
        val keywordsLower = cmd.keywords.map { it.lowercase() }
        val haystack = buildString {
            append(titleLower).append(' ')
            append(subtitleLower).append(' ')
            append(categoryLower).append(' ')
            keywordsLower.forEach { append(it).append(' ') }
            cmd.shortcut?.lowercase()?.let { append(it) }
        }
        if (tokens.any { it !in haystack }) return@mapIndexedNotNull null

        val score = when {
            titleLower == normalized -> 0
            titleLower.startsWith(normalized) -> 1
            titleLower.contains(normalized) -> 2
            keywordsLower.any { it == normalized || it.startsWith(normalized) } -> 3
            keywordsLower.any { it.contains(normalized) } || categoryLower.contains(normalized) -> 4
            subtitleLower.contains(normalized) -> 5
            else -> 6
        }
        Triple(score, originalIndex, cmd)
    }

    return indexed
        .sortedWith(compareBy<Triple<Int, Int, DesktopCommand>> { it.first }.thenBy { it.second })
        .map { it.third }
}
