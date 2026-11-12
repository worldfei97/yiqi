package io.github.wufei.yiqi.android

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.datetime.atStartOfDayIn
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.db.Tasks
import java.util.UUID

/** 待办页：快速添加（解析预览）+ 分组任务列表。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TasksScreen(
    dark: Boolean,
    listKey: String,
    dataVersion: Int,
    drawerState: androidx.compose.material3.DrawerState,
    onBump: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenList: (String) -> Unit,
    onEdit: (Long, Long?) -> Unit,
) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val all = remember(dataVersion) { app.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L } }
    val lists = remember(dataVersion) { app.db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L } }
    val listId = listKey.removePrefix("list:").toLongOrNull()

    val title = when (listKey) {
        "inbox" -> "收集箱"
        "today" -> "今天"
        "week" -> "最近7天"
        "plan" -> "计划"
        "done" -> "已完成"
        else -> lists.firstOrNull { it._id == listId }?.name ?: "意栖"
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            navigationIcon = {
                IconButton(onClick = { scope.launch { drawerState.open() } }) { Icon(Icons.Filled.Menu, "抽屉") }
            },
            title = { Text(title) },
            actions = {
                IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, "设置") }
            },
        )

        QuickAddRow(listKey, onBump)

        val groups = remember(all, listKey, dataVersion) { groupTasks(all, listKey) }
        LazyColumn(Modifier.fillMaxSize()) {
            groups.forEach { (name, rows) ->
                item(key = "head-$name") {
                    Text(
                        name,
                        fontSize = 13.sp,
                        color = if (name == "逾期") Pal.danger else MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                items(rows.size, key = { "task-${rows[it]._id}" }) { i ->
                    TaskRow(dark, rows[i], onBump, onEdit)
                }
                item(key = "foot-$name") { Spacer(Modifier.height(4.dp)) }
            }
            if (groups.isEmpty()) {
                item { Text("想法有落脚处", color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(32.dp)) }
            }
        }
    }
}

/** 分组口径：逾期（COALESCE(end,due) 的自然日早于今天）→ 今天 → 明天 → 未来7天 → 计划 → 无日期 → 已完成。 */
private fun groupTasks(all: List<Tasks>, listKey: String): List<Pair<String, List<Tasks>>> {
    val now = System.currentTimeMillis()
    val todayStart = Ui.local(now).date.atStartOfDayIn(Ui.zone).toEpochMilliseconds()
    val tomorrowStart = todayStart + 86400000L
    val dayAfter = tomorrowStart + 86400000L
    val weekEnd = todayStart + 7 * 86400000L

    val alive = when (listKey) {
        "inbox" -> all.filter { it.list_id == null }
        "today" -> all.filter { it.done == 0L && it.due != null && (it.end ?: it.due!!) < tomorrowStart }
        "week" -> all.filter { it.done == 0L && it.due != null && (it.end ?: it.due!!) < weekEnd }
        "plan" -> all.filter { it.done == 0L && it.due != null && (it.end ?: it.due!!) >= tomorrowStart }
        "done" -> all.filter { it.done != 0L }
        else -> {
            val id = listKey.removePrefix("list:").toLongOrNull()
            all.filter { it.list_id == id }
        }
    }

    fun deadline(t: Tasks): Long = t.end ?: t.due ?: 0L
    val notDone = alive.filter { it.done == 0L }.sortedWith(
        compareByDescending<Tasks> { it.priority }.thenBy { it.due ?: Long.MAX_VALUE }
    )
    val done = alive.filter { it.done != 0L }.sortedByDescending { it.completed ?: 0L }

    val g = linkedMapOf(
        "逾期" to notDone.filter { it.due != null && deadline(it) > 0 && deadline(it) < todayStart },
        "今天" to notDone.filter { it.due != null && deadline(it) in todayStart until tomorrowStart },
        "明天" to notDone.filter { it.due != null && deadline(it) in tomorrowStart until dayAfter },
        "未来 7 天" to notDone.filter { it.due != null && deadline(it) in dayAfter until weekEnd },
        "计划" to notDone.filter { it.due != null && deadline(it) >= weekEnd },
        "无日期" to notDone.filter { it.due == null },
        "已完成" to done,
    )
    return g.filter { it.value.isNotEmpty() }.map { it.key to it.value }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TaskRow(dark: Boolean, t: Tasks, onBump: () -> Unit, onEdit: (Long, Long?) -> Unit) {
    val app = LocalContext.current.app
    val done = t.done != 0L
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .combinedClickable(onClick = { onEdit(t._id, null) }, onLongClick = {
                app.db.yiqi.tasksQueries.softDeleteTask(System.currentTimeMillis(), System.currentTimeMillis(), t._id)
                Reminders.rescheduleAll(app)
                onBump()
            })
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        // 圆圈：完成=蓝实心勾，未完成=优先级色描边
        val ring = if (done) Pal.accent else Pal.priority(t.priority)
        Box(
            Modifier.size(22.dp)
                .background(if (done) Pal.accent else Color.Transparent, CircleShape)
                .border(if (t.priority == 3L) 3.dp else 2.dp, ring, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (done) Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tint = Color.White)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                t.title,
                fontSize = 16.sp,
                textDecoration = if (done) TextDecoration.LineThrough else null,
                color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
            )
            if (t.due != null && !done) {
                Text(
                    Ui.time(t.due!!) + if (t.end != null) " – " + Ui.time(t.end!!) else "",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
private fun QuickAddRow(listKey: String, onBump: () -> Unit) {
    val app = LocalContext.current.app
    var input by remember { mutableStateOf("") }
    val parsed = remember(input) {
        QuickAdd.parse(input.ifBlank { null }, System.currentTimeMillis(), Ui.zone)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("明天下午3点 项目会议 !2") },
            singleLine = true,
            trailingIcon = {
                IconButton(onClick = {
                    if (input.isBlank()) return@IconButton
                    val now = System.currentTimeMillis()
                    val kindList = listKey.startsWith("list:")
                    // 收集箱按输入判断：带时间或优先级落任务，否则落记事；其余一律落任务
                    if (!kindList && listKey == "inbox" && parsed.due == 0L && parsed.priority == 0) {
                        app.db.yiqi.notesQueries.insertNote(null, parsed.title, "", null, now, now, UUID.randomUUID().toString(), now)
                    } else {
                        app.db.yiqi.tasksQueries.insertOneOff(
                            parsed.title, "", parsed.priority.toLong(), 0, now,
                            parsed.due.takeIf { it > 0 }, parsed.end.takeIf { it > 0 },
                            listKey.removePrefix("list:").toLongOrNull(),
                            UUID.randomUUID().toString(), now,
                        )
                        Reminders.rescheduleAll(app)
                    }
                    input = ""
                    onBump()
                }) { Icon(Icons.Filled.Check, "添加") }
            },
        )
        if (input.isNotBlank()) {
            Text(
                parsed.summary.ifBlank { parsed.title },
                fontSize = 12.sp,
                color = Pal.accent,
                modifier = Modifier.padding(top = 4.dp, start = 8.dp),
            )
        }
    }
}
