package io.github.wufei.yiqi.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.wufei.yiqi.notes.Markdown
import io.github.wufei.yiqi.notes.NoteUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 跨「想法 / 待办 / 习惯 / 记事」四域全局搜索页（与桌面端 Ctrl+K 口径一致）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GlobalSearchDialog(
    dark: Boolean = false,
    dataVersion: Int,
    onOpenIdea: (Long) -> Unit,
    onOpenTask: (Long) -> Unit,
    onOpenHabit: (Long) -> Unit,
    onOpenNote: (Long) -> Unit,
    onOpenProject: (Long) -> Unit,
    onClose: () -> Unit,
) {
    val app = LocalContext.current.app
    var query by remember { mutableStateOf("") }
    var scopeFilter by remember { mutableIntStateOf(0) } // 0 全部 1 想法 2 待办 3 习惯 4 记事 5 项目
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { focus.requestFocus() }
    }

    var result by remember { mutableStateOf(NoteUtils.GlobalSearchResult()) }
    LaunchedEffect(query, dataVersion) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            result = NoteUtils.GlobalSearchResult()
            return@LaunchedEffect
        }
        delay(150)
        val fetched = withContext(Dispatchers.IO) {
            NoteUtils.searchAcrossDomains(app.db, trimmed)
        }
        result = fetched
    }

    val showIdeas = scopeFilter == 0 || scopeFilter == 1
    val showTasks = scopeFilter == 0 || scopeFilter == 2
    val showHabits = scopeFilter == 0 || scopeFilter == 3
    val showNotes = scopeFilter == 0 || scopeFilter == 4
    val showProjects = scopeFilter == 0 || scopeFilter == 5

    val visibleCount =
        (if (showIdeas) result.ideas.size else 0) +
            (if (showTasks) result.tasks.size else 0) +
            (if (showHabits) result.habits.size else 0) +
            (if (showNotes) result.notes.size else 0) +
            (if (showProjects) result.projects.size else 0)

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        DialogSystemBars(darkBackground = MaterialTheme.colorScheme.background.luminance() < 0.4f)
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "关闭搜索")
                    }
                    // 无边框暖纸输入条：与各编辑器输入体验一致，不再出现聚焦亮蓝硬描边
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = if (dark) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f) else Toy.inputFill,
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp),
                        ) {
                            Icon(
                                Icons.Filled.Search, null, Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(8.dp))
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = Modifier.weight(1f).focusRequester(focus),
                                textStyle = TextStyle(
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                                singleLine = true,
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                decorationBox = { inner ->
                                    Box(Modifier.padding(vertical = 13.dp)) {
                                        if (query.isEmpty()) {
                                            Text(
                                                "全局搜索想法、待办、习惯、记事…",
                                                fontSize = 14.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                            )
                                        }
                                        inner()
                                    }
                                },
                            )
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Filled.Close, "清空", Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    // 全圆角糖果胶囊 + 四域糖果色（想法黄 / 待办蓝 / 习惯绿 / 记事珊瑚 / 项目同待办天蓝）
                    val scopeCandy = listOf(
                        Toy.lavender to Toy.lavenderDeep,
                        Toy.sunny to Toy.sunnyDeep,
                        Toy.sky to Toy.macaronBlueDeep,
                        Toy.mint to Toy.macaronMintDeep,
                        Toy.coral to Toy.macaronCoralDeep,
                        Toy.sky to Toy.macaronBlueDeep,
                    )
                    listOf(
                        0 to "全部",
                        1 to "想法${if (result.ideas.isNotEmpty()) " ${result.ideas.size}" else ""}",
                        2 to "待办${if (result.tasks.isNotEmpty()) " ${result.tasks.size}" else ""}",
                        3 to "习惯${if (result.habits.isNotEmpty()) " ${result.habits.size}" else ""}",
                        4 to "记事${if (result.notes.isNotEmpty()) " ${result.notes.size}" else ""}",
                        5 to "项目${if (result.projects.isNotEmpty()) " ${result.projects.size}" else ""}",
                    ).forEach { (idx, label) ->
                        val (fill, ink) = scopeCandy[idx]
                        ToyChoicePill(
                            label = label,
                            selected = scopeFilter == idx,
                            onClick = { scopeFilter = idx },
                            selectedFill = fill,
                            selectedText = ink,
                        )
                    }
                }

                val q = query.trim()
                if (q.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        ) {
                            YiqiMascot(mood = MascotMood.IDLE, size = 78.dp)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "输入关键词同时检索想法、待办、习惯与记事",
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else if (visibleCount == 0) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        ) {
                            YiqiMascot(mood = MascotMood.IDLE, size = 78.dp)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "没有找到「$q」",
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (showIdeas && result.ideas.isNotEmpty()) {
                            item(key = "sec-ideas") {
                                SearchGroupHeader("想法", result.ideas.size)
                            }
                            items(result.ideas.size, key = { "gs-idea-${result.ideas[it]._id}" }) { i ->
                                val idea = result.ideas[i]
                                val lines = idea.content.replace("\r\n", "\n").lineSequence()
                                    .map { it.trim() }.filter { it.isNotEmpty() }.toList()
                                val headline = lines.firstOrNull().orEmpty().ifBlank { "（附件想法）" }
                                val snippet = lines.drop(1).firstOrNull().orEmpty()
                                SearchResultCard(
                                    leading = { Icon(IcIdea, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) },
                                    title = headline,
                                    subtitle = snippet,
                                    trailing = Ui.dateHead(idea.created),
                                    onClick = { onClose(); onOpenIdea(idea._id) },
                                )
                            }
                        }

                        if (showTasks && result.tasks.isNotEmpty()) {
                            item(key = "sec-tasks") {
                                SearchGroupHeader("待办", result.tasks.size)
                            }
                            items(result.tasks.size, key = { "gs-t-${result.tasks[it]._id}" }) { i ->
                                val t = result.tasks[i]
                                SearchResultCard(
                                    leading = { Box(Modifier.size(10.dp).background(Pal.priority(t.priority), CircleShape)) },
                                    title = t.title,
                                    subtitle = t.note.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty(),
                                    trailing = t.due?.let { Ui.dueTag(it) } ?: if (t.done != 0L) "已完成" else "",
                                    strikeTitle = t.done != 0L,
                                    onClick = { onClose(); onOpenTask(t._id) },
                                )
                            }
                        }

                        if (showHabits && result.habits.isNotEmpty()) {
                            item(key = "sec-habits") {
                                SearchGroupHeader("习惯", result.habits.size)
                            }
                            items(result.habits.size, key = { "gs-h-${result.habits[it]._id}" }) { i ->
                                val h = result.habits[i]
                                val habitColor = Pal.paint(Color(h.color.toInt()), dark)
                                val freq = HabitCheckIn.freqSummary(h)
                                val subtitle = listOf(freq, h.description.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty())
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                                SearchResultCard(
                                    leading = { Icon(listIcon(h.icon), null, Modifier.size(18.dp), tint = habitColor) },
                                    title = h.title,
                                    subtitle = subtitle,
                                    trailing = if (h.archived != 0L) "已归档" else HabitCheckIn.periodLabel(h.period_tag),
                                    onClick = { onClose(); onOpenHabit(h._id) },
                                )
                            }
                        }

                        if (showNotes && result.notes.isNotEmpty()) {
                            item(key = "sec-notes") {
                                SearchGroupHeader("记事", result.notes.size)
                            }
                            items(result.notes.size, key = { "gs-n-${result.notes[it]._id}" }) { i ->
                                val n = result.notes[i]
                                val plainBody = if (n.body_format == Markdown.FORMAT) Markdown.plainText(n.body) else n.body
                                val headline = n.title.ifBlank {
                                    plainBody.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
                                }.ifBlank { "（空记事）" }
                                val snippet = if (n.title.isNotBlank()) plainBody.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty() else ""
                                SearchResultCard(
                                    leading = { Icon(IcNote, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                                    title = headline,
                                    subtitle = snippet,
                                    trailing = if (n.pin != 0L) "置顶" else "",
                                    onClick = { onClose(); onOpenNote(n._id) },
                                )
                            }
                        }
                        if (showProjects && result.projects.isNotEmpty()) {
                            item(key = "sec-projects") {
                                SearchGroupHeader("项目", result.projects.size)
                            }
                            items(result.projects.size, key = { "gs-p-${result.projects[it]._id}" }) { i ->
                                val p = result.projects[i]
                                val pc = Pal.paint(Color(p.color.toInt()), dark)
                                SearchResultCard(
                                    leading = { Icon(listIcon(p.icon), null, Modifier.size(18.dp), tint = pc) },
                                    title = p.title,
                                    subtitle = p.description,
                                    trailing = when (p.status) {
                                        io.github.wufei.yiqi.core.ProjectMath.ProjectStatus.COMPLETED -> "已完成"
                                        io.github.wufei.yiqi.core.ProjectMath.ProjectStatus.ARCHIVED -> "已归档"
                                        else -> if (p.pin != 0L) "置顶" else ""
                                    },
                                    onClick = { onClose(); onOpenProject(p._id) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchGroupHeader(name: String, count: Int) {
    Text(
        "$name ($count)",
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
    )
}

@Composable
private fun SearchResultCard(
    leading: @Composable () -> Unit,
    title: String,
    subtitle: String,
    trailing: String,
    strikeTitle: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = Pal.softCardBorder(MaterialTheme.colorScheme),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { leading() }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    textDecoration = if (strikeTitle) TextDecoration.LineThrough else null,
                    color = if (strikeTitle) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        subtitle,
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailing.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    trailing,
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                )
            }
        }
    }
}
