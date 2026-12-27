package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Habits
import io.github.wufei.yiqi.db.Ideas
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.notes.Markdown
import io.github.wufei.yiqi.notes.NoteUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private sealed interface SearchRow {
    data class More(val title: String, val remaining: Int) : SearchRow
    data class Header(val title: String, val count: Int) : SearchRow
    data class TaskRow(val task: Tasks) : SearchRow
    data class ProjectRow(val project: Projects) : SearchRow
    data class IdeaRow(val idea: Ideas) : SearchRow
    data class HabitRow(val habit: Habits) : SearchRow
    data class NoteRow(val note: Notes) : SearchRow
    data class CommandRow(val command: DesktopCommand) : SearchRow
}

private fun SearchRow.key(): String? = when (this) {
    is SearchRow.More -> "more-$title"
    is SearchRow.Header -> null
    is SearchRow.TaskRow -> "t-${task._id}"
    is SearchRow.ProjectRow -> "p-${project._id}"
    is SearchRow.IdeaRow -> "i-${idea._id}"
    is SearchRow.HabitRow -> "h-${habit._id}"
    is SearchRow.NoteRow -> "n-${note._id}"
    is SearchRow.CommandRow -> "cmd-${command.id}"
}

/**
 * 全局搜索与命令面板：输入 `>` 切换命令模式；支持 ↑/↓ 选择、Enter 执行/打开、Esc/Ctrl+K 关闭；
 * 想法结果直接打开对应编辑弹窗，而不是只切到想法页。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopGlobalSearchDialog(
    onOpenTask: (Long) -> Unit,
    onOpenHabit: (Long) -> Unit,
    onOpenNote: (Long) -> Unit,
    onOpenIdea: (Long) -> Unit,
    onOpenProject: (Long) -> Unit = {},
    commands: List<DesktopCommand> = emptyList(),
    onExecuteCommand: (String) -> Unit = {},
    onClose: () -> Unit,
) {
    val db = DesktopApp.db
    var query by remember { mutableStateOf(TextFieldValue("")) }
    var domainFilter by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.3f
    var recentSearches by remember {
        mutableStateOf(
            DesktopApp.prefValue("recent_global_searches", "")
                .split('\n').map { it.trim() }.filter { it.isNotEmpty() }.take(8),
        )
    }
    fun recordRecent(term: String) {
        val clean = term.trim()
        if (clean.isEmpty()) return
        val next = (listOf(clean) + recentSearches.filterNot { it.equals(clean, ignoreCase = true) }).take(8)
        recentSearches = next
        DesktopApp.setPref("recent_global_searches", next.joinToString("\n"))
    }
    LaunchedEffect(Unit) {
        delay(50)
        runCatching { focus.requestFocus() }
    }
    val commandMode = isCommandPaletteQuery(query.text)
    val cmdQuery = if (commandMode) stripCommandPrefix(query.text) else ""
    val q = if (commandMode) "" else query.text.trim()
    var result by remember { mutableStateOf(NoteUtils.GlobalSearchResult()) }
    var subCountsByTask by remember { mutableStateOf(emptyMap<Long, Pair<Int, Int>>()) }
    var projectResults by remember { mutableStateOf(emptyList<Projects>()) }
    var completedQuery by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }

    val version = DesktopApp.dataVersion.value
    LaunchedEffect(commandMode, q, version) {
        if (commandMode || q.isEmpty()) {
            result = NoteUtils.GlobalSearchResult()
            subCountsByTask = emptyMap()
            projectResults = emptyList()
            completedQuery = ""
            searching = false
            return@LaunchedEffect
        }
        searching = true
        delay(100)
        val loaded = withContext(Dispatchers.IO) {
            val res = NoteUtils.searchAcrossDomains(db, q, limitPerGroup = Int.MAX_VALUE)
            val now = System.currentTimeMillis()
            val ranked = res.copy(tasks = rankSearchTasks(res.tasks, q, now))
            // 与主窗口共用快照，避免大结果集触发 SQLite IN 参数上限。
            Triple(ranked, DesktopDataCache.getOrLoad(db, version).subCountsByTask, ProjectMath.sortProjects(res.projects))
        }
        result = loaded.first
        subCountsByTask = loaded.second
        projectResults = loaded.third
        completedQuery = q
        searching = false
    }
    val searchPending = !commandMode && q.isNotEmpty() && (searching || completedQuery != q)
    val filteredCommands = remember(commandMode, commands, cmdQuery) {
        if (!commandMode) emptyList() else filterDesktopCommands(commands, cmdQuery)
    }
    val effectiveResult = result
    val effectiveSubCounts = subCountsByTask
    val effectiveProjectResults = projectResults
    val showIdeas = domainFilter == 0 || domainFilter == 1
    val showTasks = domainFilter == 0 || domainFilter == 2
    val showProjects = domainFilter == 0 || domainFilter == 5
    val showHabits = domainFilter == 0 || domainFilter == 3
    val showNotes = domainFilter == 0 || domainFilter == 4

    var expanded by remember(q, domainFilter, commandMode) { mutableStateOf(emptySet<String>()) }
    val rows = remember(commandMode, cmdQuery, filteredCommands, q, domainFilter, effectiveResult, effectiveProjectResults, expanded, searchPending) {
        buildList<SearchRow> {
            if (commandMode) {
                DesktopCommandCategory.entries.forEach { category ->
                    val matches = filteredCommands.filter { it.category == category }
                    if (matches.isNotEmpty()) {
                        add(SearchRow.Header(category.label, matches.size))
                        matches.forEach { add(SearchRow.CommandRow(it)) }
                    }
                }
                return@buildList
            }
            if (q.isEmpty() || searchPending) return@buildList
            fun <T> group(title: String, matches: List<T>, toRow: (T) -> SearchRow) {
                if (matches.isEmpty()) return
                add(SearchRow.Header(title, matches.size))
                val count = if (title in expanded) matches.size else minOf(20, matches.size)
                for (i in 0 until count) add(toRow(matches[i]))
                if (count < matches.size) add(SearchRow.More(title, matches.size - count))
            }
            if (showTasks) group("待办", effectiveResult.tasks, SearchRow::TaskRow)
            if (showProjects) group("项目", effectiveProjectResults, SearchRow::ProjectRow)
            if (showIdeas) group("想法", effectiveResult.ideas, SearchRow::IdeaRow)
            if (showHabits) group("习惯", effectiveResult.habits, SearchRow::HabitRow)
            if (showNotes) group("记事", effectiveResult.notes, SearchRow::NoteRow)
        }
    }
    val selectableKeys = remember(rows) { rows.mapNotNull { it.key() } }
    var selectedKey by remember(commandMode, cmdQuery, q, domainFilter) { mutableStateOf<String?>(null) }
    var revealIndex by remember(commandMode, cmdQuery, q, domainFilter) { mutableStateOf<Int?>(null) }
    LaunchedEffect(selectableKeys) {
        val next = revealIndex
        revealIndex = null
        if (next != null) selectedKey = selectableKeys.getOrNull(next)
        if (selectedKey !in selectableKeys) selectedKey = selectableKeys.firstOrNull()
    }
    val listState = rememberLazyListState()
    LaunchedEffect(selectedKey) {
        val key = selectedKey ?: return@LaunchedEffect
        val idx = rows.indexOfFirst { it.key() == key }
        if (idx >= 0) listState.animateScrollToItem(if (idx == 1) 0 else idx)
    }

    fun moveSelection(delta: Int) {
        val keys = selectableKeys
        if (keys.isEmpty()) return
        val current = keys.indexOf(selectedKey)
        val next = if (current < 0) {
            if (delta > 0) 0 else keys.lastIndex
        } else {
            (current + delta).coerceIn(0, keys.lastIndex)
        }
        selectedKey = keys[next]
    }

    fun activate(key: String?) {
        if (key == null || searchPending) return
        if (key.startsWith("more-")) {
            revealIndex = selectableKeys.indexOf(key)
            expanded = expanded + key.removePrefix("more-")
            return
        }
        onClose()
        if (key.startsWith("cmd-")) {
            onExecuteCommand(key.removePrefix("cmd-"))
            return
        }
        if (q.isNotEmpty()) recordRecent(q)
        when {
            key.startsWith("t-") -> onOpenTask(key.removePrefix("t-").toLongOrNull() ?: return)
            key.startsWith("p-") -> onOpenProject(key.removePrefix("p-").toLongOrNull() ?: return)
            key.startsWith("i-") -> onOpenIdea(key.removePrefix("i-").toLongOrNull() ?: return)
            key.startsWith("h-") -> onOpenHabit(key.removePrefix("h-").toLongOrNull() ?: return)
            key.startsWith("n-") -> onOpenNote(key.removePrefix("n-").toLongOrNull() ?: return)
        }
    }

    fun keyHandler(ev: androidx.compose.ui.input.key.KeyEvent): Boolean {
        if (ev.type != KeyEventType.KeyDown) return false
        return when {
            ev.key == Key.DirectionDown -> {
                if (ev.imeComposing(query.composition)) return false
                moveSelection(1)
                true
            }
            ev.key == Key.DirectionUp -> {
                if (ev.imeComposing(query.composition)) return false
                moveSelection(-1)
                true
            }
            ev.key == Key.Enter -> {
                if (ev.shouldCommitOnEnter(query.composition)) {
                    activate(selectedKey)
                    true
                } else {
                    false
                }
            }
            ev.key == Key.Escape -> {
                if (ev.imeComposing(query.composition)) return false
                onClose()
                true
            }
            ev.isCtrlPressed && ev.key == Key.K -> {
                onClose()
                true
            }
            else -> false
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 8.dp,
            modifier = Modifier.onPreviewKeyEvent { keyHandler(it) },
        ) {
            Column(Modifier.width(560.dp).heightIn(max = 520.dp).padding(20.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).trackTextFocus(),
                    placeholder = { Text(if (commands.isNotEmpty()) "搜索全部内容，或输入 > 执行命令" else "搜索全部内容") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, null, Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (query.text.isNotEmpty()) {
                            IconButton(onClick = { query = TextFieldValue("", TextRange(0)) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Filled.Close, contentDescription = "清空搜索", modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                )
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (commands.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (commandMode) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainerLow,
                                )
                                .clickable {
                                    if (commandMode) {
                                        val rest = stripCommandPrefix(query.text)
                                        query = TextFieldValue(rest, TextRange(rest.length))
                                    } else {
                                        val next = if (query.text.isBlank()) "> " else "> ${query.text.trimStart()}"
                                        query = TextFieldValue(next, TextRange(next.length))
                                    }
                                    runCatching { focus.requestFocus() }
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                "> 命令",
                                fontSize = 12.sp,
                                fontWeight = if (commandMode) FontWeight.Medium else FontWeight.Normal,
                                color = if (commandMode) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (!commandMode) listOf(
                        0 to "全部",
                        1 to "想法${if (q.isNotEmpty() && !searchPending) " (${effectiveResult.ideas.size})" else ""}",
                        2 to "待办${if (q.isNotEmpty() && !searchPending) " (${effectiveResult.tasks.size})" else ""}",
                        5 to "项目${if (q.isNotEmpty() && !searchPending) " (${effectiveProjectResults.size})" else ""}",
                        3 to "习惯${if (q.isNotEmpty() && !searchPending) " (${effectiveResult.habits.size})" else ""}",
                        4 to "记事${if (q.isNotEmpty() && !searchPending) " (${effectiveResult.notes.size})" else ""}",
                    ).forEach { (idx, label) ->
                        val active = domainFilter == idx
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (active) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainerLow,
                                )
                                .clickable { domainFilter = idx }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                label,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                    if (!commandMode && q.isEmpty()) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "输入关键词即可同时检索想法、待办、项目、习惯与记事",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.outline,
                            )
                            if (commands.isNotEmpty()) {
                                Text(
                                    "提示：输入 > 可切换命令面板，直接新建或切页",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (recentSearches.isNotEmpty()) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Text("最近搜索", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.weight(1f))
                                    TextButton(
                                        onClick = {
                                            recentSearches = emptyList()
                                            DesktopApp.setPref("recent_global_searches", "")
                                        },
                                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    ) { Text("清空", fontSize = 12.sp) }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    recentSearches.forEach { term ->
                                        QuickDatePill(
                                            label = term,
                                            selected = false,
                                            dark = dark,
                                            onClick = { query = TextFieldValue(term, TextRange(term.length)) },
                                        )
                                    }
                                }
                            }
                        }
                    } else if (searchPending) {
                        Text(
                            "搜索中…",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(12.dp),
                        )
                    } else if (rows.isEmpty()) {
                        EmptyMascotState(if (commandMode) "没有匹配的命令" else "没有找到「$q」")
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxWidth().padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            itemsIndexed(
                                rows,
                                key = { _, row ->
                                    when (row) {
                                        is SearchRow.Header -> "h-${row.title}"
                                        else -> row.key()!!
                                    }
                                },
                            ) { _, row ->
                                when (row) {
                                    is SearchRow.More -> SearchResultRow(
                                        selected = selectedKey == row.key(),
                                        onClick = { activate(row.key()) },
                                    ) {
                                        Text("查看剩余 ${row.remaining} 条${row.title}", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                                    }
                                    is SearchRow.Header -> Text(
                                        "${row.title} (${row.count})",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.outline,
                                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                                    )
                                    is SearchRow.TaskRow -> {
                                        val t = row.task
                                        val subProg = effectiveSubCounts[t._id]
                                        SearchResultRow(
                                            selected = selectedKey == row.key(),
                                            onClick = { activate(row.key()) },
                                        ) {
                                            Box(Modifier.size(8.dp).background(Pal.priorityColor(t.priority, dark), CircleShape))
                                            Spacer(Modifier.width(10.dp))
                                            Text(rememberHighlightedText(t.title, q, MaterialTheme.colorScheme.primary), fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (subProg != null && subProg.second > 0) {
                                                Text(
                                                    "子任务 ${subProg.first}/${subProg.second}",
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.outline,
                                                    modifier = Modifier.padding(end = 8.dp),
                                                )
                                            }
                                            if (t.due != null) {
                                                val nowMs = System.currentTimeMillis()
                                                val todayDate = local(nowMs).date
                                                val badge = formatTaskTimeBadge(
                                                    TaskTime.classify(t.done != 0L, t.due, t.end, desktopZone, nowMs),
                                                    t.due,
                                                    t.end,
                                                    todayDate,
                                                    desktopZone,
                                                )
                                                Text(
                                                    badge.text,
                                                    fontSize = 12.sp,
                                                    color = when (badge.tone) {
                                                        TaskTimeBadgeTone.DANGER -> Pal.dangerColor(dark)
                                                        TaskTimeBadgeTone.WARNING -> Pal.priorityColor(2L, dark)
                                                        TaskTimeBadgeTone.ACCENT -> Candy.ink(DomainKind.TASK, dark)
                                                        TaskTimeBadgeTone.NORMAL, TaskTimeBadgeTone.MUTED -> MaterialTheme.colorScheme.outline
                                                    },
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                    }
                                    is SearchRow.ProjectRow -> {
                                        val p = row.project
                                        val tint = projectTint(p, dark)
                                        val statusText = when (p.status) {
                                            ProjectMath.ProjectStatus.ARCHIVED -> "已归档"
                                            ProjectMath.ProjectStatus.COMPLETED -> "已完成"
                                            else -> "进行中"
                                        }
                                        SearchResultRow(
                                            selected = selectedKey == row.key(),
                                            onClick = { activate(row.key()) },
                                        ) {
                                            Box(Modifier.size(9.dp).clip(CircleShape).background(tint))
                                            Spacer(Modifier.width(10.dp))
                                            Text(rememberHighlightedText(p.title, q, MaterialTheme.colorScheme.primary), fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (p.description.isNotBlank()) {
                                                Text(
                                                    p.description,
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.outline,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.width(150.dp).padding(end = 8.dp),
                                                )
                                            }
                                            Text(statusText, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(end = 4.dp))
                                        }
                                    }
                                    is SearchRow.IdeaRow -> {
                                        val idea = row.idea
                                        val preview = idea.content.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().ifBlank { "（附件想法）" }
                                        SearchResultRow(
                                            selected = selectedKey == row.key(),
                                            onClick = { activate(row.key()) },
                                        ) {
                                            Icon(IcIdea, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                rememberHighlightedText(preview, q, MaterialTheme.colorScheme.primary),
                                                fontSize = 14.sp,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    is SearchRow.HabitRow -> {
                                        val h = row.habit
                                        SearchResultRow(
                                            selected = selectedKey == row.key(),
                                            onClick = { activate(row.key()) },
                                        ) {
                                            Icon(listIcon(h.icon), null, Modifier.size(16.dp), tint = Pal.paint(Color(h.color.toInt()), dark))
                                            Spacer(Modifier.width(10.dp))
                                            Text(rememberHighlightedText(h.title, q, MaterialTheme.colorScheme.primary), fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (h.archived != 0L) {
                                                Text("已归档", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                            }
                                        }
                                    }
                                    is SearchRow.NoteRow -> {
                                        val n = row.note
                                        val plainBody = remember(n._id, n.updated, n.body, n.body_format) {
                                            if (n.body_format == Markdown.FORMAT) Markdown.plainText(n.body) else n.body
                                        }
                                        val preview = n.title.ifBlank { plainBody.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty() }.ifBlank { "（空记事）" }
                                        SearchResultRow(
                                            selected = selectedKey == row.key(),
                                            onClick = { activate(row.key()) },
                                        ) {
                                            Icon(IcNote, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                rememberHighlightedText(preview, q, MaterialTheme.colorScheme.primary),
                                                fontSize = 14.sp,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    is SearchRow.CommandRow -> {
                                        val cmd = row.command
                                        SearchResultRow(
                                            selected = selectedKey == row.key(),
                                            onClick = { activate(row.key()) },
                                        ) {
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                                Text(
                                                    rememberHighlightedText(cmd.title, cmdQuery, MaterialTheme.colorScheme.primary),
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                if (cmd.subtitle.isNotBlank()) {
                                                    Text(
                                                        rememberHighlightedText(cmd.subtitle, cmdQuery, MaterialTheme.colorScheme.primary),
                                                        fontSize = 12.sp,
                                                        color = MaterialTheme.colorScheme.outline,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                            cmd.shortcut?.let { sc ->
                                                Spacer(Modifier.width(10.dp))
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = Pal.subtleSurfaceBg(dark),
                                                ) {
                                                    Text(
                                                        sc,
                                                        fontSize = 11.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                        maxLines = 1,
                                                        softWrap = false,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    DesktopVerticalScrollbar(listState)
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    Text(if (commandMode) "↑↓ 选择 · Enter 执行" else "↑↓ 选择 · Enter 打开", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("关闭", maxLines = 1, softWrap = false) }
                }
            }
        }
    }
}

internal fun findHighlightRanges(text: String, query: String): List<IntRange> {
    if (text.isEmpty() || query.isBlank()) return emptyList()
    val ranges = ArrayList<IntRange>()
    var start = 0
    while (start < text.length) {
        val idx = text.indexOf(query, startIndex = start, ignoreCase = true)
        if (idx < 0) break
        val endExclusive = (idx + query.length).coerceAtMost(text.length)
        if (endExclusive > idx) {
            ranges.add(idx until endExclusive)
            start = endExclusive
        } else {
            break
        }
    }
    return ranges
}

@Composable
private fun rememberHighlightedText(
    text: String,
    query: String,
    accent: Color,
) = remember(text, query, accent) {
    if (query.isBlank()) buildAnnotatedString { append(text) }
    else buildAnnotatedString {
        val ranges = findHighlightRanges(text, query)
        var cursor = 0
        for (range in ranges) {
            if (range.first > cursor) append(text.substring(cursor, range.first))
            withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold, background = accent.copy(alpha = 0.14f))) {
                append(text.substring(range.first, range.last + 1))
            }
            cursor = range.last + 1
        }
        if (cursor < text.length) append(text.substring(cursor))
    }
}

@Composable
private fun SearchResultRow(
    selected: Boolean,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        content = content,
    )
}

/** 优先精确标题，其次未完成的今天和近期日程，待排期独立排序。 */
internal fun rankSearchTasks(tasks: List<Tasks>, query: String, now: Long): List<Tasks> {
    val today = local(now).date
    return tasks.sortedWith(
        compareByDescending<Tasks> { it.title.equals(query, ignoreCase = true) }
            .thenBy { it.done != 0L }
            .thenBy { it.due == null }
            .thenBy { it.due?.let { ms -> local(ms).date != today } }
            .thenBy { it.due?.let { ms -> kotlin.math.abs(ms - now) } }
            .thenBy { it._id },
    )
}
