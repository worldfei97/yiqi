package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.CompletionFilter
import io.github.wufei.yiqi.core.TaskFilterSpec
import io.github.wufei.yiqi.db.Projects
import kotlinx.serialization.json.*

/** 仅保存本机筛选偏好。项目用 UUID 关联，恢复备份后不按旧行号误选其他项目。 */
data class SavedTaskView(
    val name: String,
    val scope: String,
    val query: String,
    val filter: TaskFilterSpec,
    val projectUuid: String?,
) {
    fun resolve(projects: List<Projects>): TaskFilterSpec? {
        if (projectUuid == null) return filter
        val project = projects.firstOrNull { it.uuid == projectUuid && it.deleted == 0L } ?: return null
        return filter.copy(projectId = project._id)
    }
}

internal object SavedTaskViews {
    private const val KEY = "task_views_v1"
    var items by mutableStateOf(emptyList<SavedTaskView>())
        private set

    fun load() { items = decode(DesktopApp.prefValue(KEY, "[]")) }

    fun update(next: List<SavedTaskView>) {
        DesktopApp.setPref(KEY, encode(next))
        items = next
    }

    fun encode(views: List<SavedTaskView>) = buildJsonArray {
        views.forEach { view ->
            addJsonObject {
                put("name", view.name)
                put("scope", view.scope)
                put("query", view.query)
                view.projectUuid?.let { put("project", it) }
                with(view.filter) {
                    put("unassigned", onlyNoProject)
                    priority?.let { put("priority", it) }
                    put("reminders", onlyWithReminders)
                    put("subtasks", onlyWithSubtasks)
                    put("completion", completionFilter.name)
                }
            }
        }
    }.toString()

    fun decode(raw: String): List<SavedTaskView> {
        val array = runCatching { Json.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { entry ->
            runCatching {
                val obj = entry.jsonObject
                fun field(key: String) = obj.getValue(key).jsonPrimitive.content
                val name = field("name").trim()
                val scope = field("scope")
                require(name.isNotEmpty() && scope in setOf("today", "week", "plan"))
                val spec = TaskFilterSpec(
                    onlyNoProject = field("unassigned").toBooleanStrict(),
                    priority = obj["priority"]?.jsonPrimitive?.long,
                    onlyWithReminders = field("reminders").toBooleanStrict(),
                    onlyWithSubtasks = field("subtasks").toBooleanStrict(),
                    completionFilter = CompletionFilter.valueOf(field("completion")),
                )
                SavedTaskView(name, scope, field("query"), spec, obj["project"]?.jsonPrimitive?.content)
            }.getOrNull()
        }.distinctBy { it.name }
    }
}

@Composable
internal fun SavedViewsDialog(
    current: SavedTaskView?,
    projects: List<Projects>,
    onApply: (SavedTaskView) -> Unit,
    onClose: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val views = SavedTaskViews.items
    val duplicate = views.any { it.name == name.trim() }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("自定义视图") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (current != null) {
                    Text("保存当前页面的搜索词和筛选条件，仅在本机使用。", fontSize = 13.sp)
                    OutlinedTextField(
                        value = name, onValueChange = { name = it.take(32) },
                        label = { Text("视图名称") }, singleLine = true, isError = duplicate,
                        modifier = Modifier.fillMaxWidth().trackTextFocus(),
                    )
                    if (duplicate) Text("名称已存在，请换一个名称", color = MaterialTheme.colorScheme.error)
                } else {
                    Text("先输入搜索词或选择筛选条件，即可保存为视图。", fontSize = 13.sp)
                }
                views.forEach { view ->
                    val available = view.resolve(projects) != null
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            enabled = available, onClick = { onApply(view) }, modifier = Modifier.weight(1f),
                        ) {
                            Text(view.name + " · " + if (available) taskListPageTitle(view.scope) else "项目已失效",
                                modifier = Modifier.fillMaxWidth(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { SavedTaskViews.update(views - view) }) { Text("移除") }
                    }
                }
            }
        },
        confirmButton = {
            if (current != null) {
                Button(enabled = name.isNotBlank() && !duplicate, onClick = {
                    SavedTaskViews.update(views + current.copy(name = name.trim()))
                    onClose()
                }) { Text("保存视图") }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("关闭") } },
    )
}
