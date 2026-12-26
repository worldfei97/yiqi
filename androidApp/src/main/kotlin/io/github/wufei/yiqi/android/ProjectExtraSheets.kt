package io.github.wufei.yiqi.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectTemplates
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.notes.Markdown
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.number

/** 项目模板选择面板：内置 6 套模板 + 用户自定义模板，支持自定义名称、起始基准日与复制提醒开关。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProjectTemplateSheet(
    dark: Boolean,
    dataVersion: Int,
    onBump: () -> Unit,
    onCreated: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val app = LocalContext.current.app
    val userTemplates = remember(dataVersion) { ProjectTemplates.listUserTemplates(app.db) }
    var selectedBuiltIn by remember { mutableStateOf<ProjectTemplates.BuiltInTemplate?>(null) }
    var selectedUser by remember { mutableStateOf<ProjectTemplates.TemplateSummary?>(null) }
    var projectTitle by remember { mutableStateOf("") }
    var anchorDate by remember { mutableStateOf(Ui.local(System.currentTimeMillis()).date) }
    var copyReminders by remember { mutableStateOf(true) }
    var showAnchorPicker by remember { mutableStateOf(false) }

    val hasSelection = selectedBuiltIn != null || selectedUser != null

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { ToySheetDragHandle() },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp).imePadding(),
        ) {
            EditorHeading(if (hasSelection) "从模板创建项目" else "选择项目模板")
            if (!hasSelection) {
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (userTemplates.isNotEmpty()) {
                        Text(
                            "我的模板",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        userTemplates.forEach { summary ->
                            val t = summary.template
                            val tint = Pal.paint(Color(t.color.toInt()), dark)
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = Pal.softCardBorder(MaterialTheme.colorScheme),
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable {
                                    selectedUser = summary
                                    selectedBuiltIn = null
                                    projectTitle = t.title
                                },
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                                ) {
                                    Box(
                                        Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                                            .background(tint.copy(alpha = if (dark) 0.26f else 0.16f)),
                                        contentAlignment = Alignment.Center,
                                    ) { Icon(listIcon(t.icon), null, Modifier.size(18.dp), tint = tint) }
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(t.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${summary.taskCount} 主任务 · ${summary.subtaskCount} 子任务" +
                                                if (summary.hasReminders) " · 含提醒" else "",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    IconButton(onClick = {
                                        ProjectTemplates.deleteUserTemplate(app.db, t._id, System.currentTimeMillis())
                                        onBump()
                                    }) {
                                        Icon(Icons.Filled.Delete, "删除模板", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(
                        "内置模板",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    ProjectTemplates.BUILT_IN.forEach { tpl ->
                        val tint = Pal.paint(Color(tpl.color.toInt()), dark)
                        val subCount = tpl.payload.tasks.sumOf { t -> countSubTree(t.subtasks) }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = Pal.softCardBorder(MaterialTheme.colorScheme),
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable {
                                selectedBuiltIn = tpl
                                selectedUser = null
                                projectTitle = tpl.title
                            },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Box(
                                    Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                                        .background(tint.copy(alpha = if (dark) 0.26f else 0.16f)),
                                    contentAlignment = Alignment.Center,
                                ) { Icon(listIcon(tpl.icon), null, Modifier.size(18.dp), tint = tint) }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(tpl.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        tpl.description.ifBlank { "${tpl.payload.tasks.size} 主任务 · $subCount 子任务" },
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                val chosenTitle = selectedBuiltIn?.title ?: selectedUser?.template?.title.orEmpty()
                Text("已选模板：$chosenTitle", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                TextField(
                    value = projectTitle,
                    onValueChange = { projectTitle = it },
                    placeholder = { Text("项目名称", fontSize = 14.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = Pal.softCardBorder(MaterialTheme.colorScheme),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
                        EditorRow("起始基准日", "${anchorDate.year}年${anchorDate.month.number}月${anchorDate.day}日") {
                            showAnchorPicker = true
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { copyReminders = !copyReminders },
                        ) {
                            Text("复制模板提醒", fontSize = 14.5.sp, modifier = Modifier.weight(1f))
                            ToySwitch(checked = copyReminders, onCheckedChange = { copyReminders = it })
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { selectedBuiltIn = null; selectedUser = null }) { Text("重选模板") }
                    Spacer(Modifier.weight(1f))
                    ToySavePill(
                        enabled = projectTitle.isNotBlank(),
                        label = "创建项目",
                        onClick = {
                            val now = System.currentTimeMillis()
                            val newId = selectedBuiltIn?.let { tpl ->
                                ProjectTemplates.createProjectFromTemplate(
                                    db = app.db,
                                    template = tpl,
                                    title = projectTitle.trim(),
                                    anchorDate = anchorDate,
                                    zone = Ui.zone,
                                    copyReminders = copyReminders,
                                    nowMillis = now,
                                )
                            } ?: selectedUser?.let { sum ->
                                ProjectTemplates.createProjectFromTemplate(
                                    db = app.db,
                                    template = sum.template,
                                    title = projectTitle.trim(),
                                    anchorDate = anchorDate,
                                    zone = Ui.zone,
                                    copyReminders = copyReminders,
                                    nowMillis = now,
                                )
                            }
                            if (newId != null && newId > 0L) {
                                Reminders.rescheduleAll(app)
                                onBump()
                                onDismiss()
                                onCreated(newId)
                            }
                        },
                    )
                }
            }
        }
    }

    if (showAnchorPicker) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = anchorDate.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
        )
        DatePickerDialog(
            onDismissRequest = { showAnchorPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { millis ->
                        val ld = java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                        anchorDate = LocalDate(ld.year, ld.monthValue, ld.dayOfMonth)
                    }
                    showAnchorPicker = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showAnchorPicker = false }) { Text("取消") } },
        ) { DatePicker(state) }
    }
}

private fun countSubTree(items: List<ProjectTemplates.TemplateSubItem>): Int {
    var total = 0
    val stack = ArrayDeque(items)
    while (stack.isNotEmpty()) {
        val cur = stack.removeLast()
        total++
        cur.children.forEach { stack.addLast(it) }
    }
    return total
}

/** 将当前项目另存为自定义模板。 */
@Composable
internal fun SaveAsTemplateDialog(
    projectId: Long,
    defaultTitle: String,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
) {
    val app = LocalContext.current.app
    var title by remember { mutableStateOf(defaultTitle) }
    var desc by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("存为项目模板") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("将保留任务层级、优先级、相对排期与提醒偏移，不含完成状态。", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextField(
                    value = title,
                    onValueChange = { title = it },
                    placeholder = { Text("模板名称") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextField(
                    value = desc,
                    onValueChange = { desc = it },
                    placeholder = { Text("简介（可选）") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank(),
                onClick = {
                    ProjectTemplates.saveProjectAsTemplate(
                        db = app.db,
                        projectId = projectId,
                        title = title.trim(),
                        description = desc.trim(),
                        nowMillis = System.currentTimeMillis(),
                        zone = Ui.zone,
                    )
                    onSaved()
                    onDismiss()
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 项目关联记事抽屉：查看已关联、新建并关联、从已有记事选择关联、解除关联（不删原记事）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProjectLinkedNotesSheet(
    projectId: Long,
    projectTitle: String,
    dataVersion: Int,
    onBump: () -> Unit,
    onOpenNote: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val app = LocalContext.current.app
    val snapshot = remember(dataVersion) { AndroidDataCache.getOrLoad(app.db, dataVersion) }
    val linked = remember(snapshot, projectId) { snapshot.linkedNotesByProject[projectId].orEmpty() }
    val linkedIds = remember(linked) { linked.mapTo(HashSet()) { it._id } }
    val candidates = remember(snapshot, linkedIds) {
        snapshot.aliveNotes
            .filter { it.list_id != null && it._id !in linkedIds }
            .sortedWith(compareByDescending<Notes> { it.pin }.thenByDescending { it.updated })
    }
    var pickingExisting by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { ToySheetDragHandle() },
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(if (pickingExisting) "选择要关联的记事" else "关联记事", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(projectTitle, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (pickingExisting) {
                    TextButton(onClick = { pickingExisting = false }) { Text("返回") }
                } else {
                    TextButton(onClick = { pickingExisting = true }, enabled = candidates.isNotEmpty()) { Text("关联已有") }
                    TextButton(onClick = {
                        val now = System.currentTimeMillis()
                        val newNoteId = ProjectActions.createNoteForProject(
                            db = app.db,
                            projectId = projectId,
                            title = "",
                            body = "",
                            listId = app.unfiledListId(),
                            bodyFormat = Markdown.FORMAT,
                            nowMillis = now,
                        )
                        if (newNoteId != null) {
                            onBump()
                            onDismiss()
                            onOpenNote(newNoteId)
                        }
                    }) {
                        Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(2.dp))
                        Text("新建")
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            val list = if (pickingExisting) candidates else linked
            if (list.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (pickingExisting) "没有更多可关联的记事" else "还没有关联记事，点右上角新建或关联已有",
                        fontSize = 13.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 10.dp),
                ) {
                    items(list.size, key = { "pn-${list[it]._id}" }) { idx ->
                        val note = list[idx]
                        val plain = if (note.body_format == Markdown.FORMAT) Markdown.plainText(note.body) else note.body
                        val headline = note.title.ifBlank { plain.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty() }.ifBlank { "（无标题记事）" }
                        val snippet = if (note.title.isNotBlank()) plain.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty() else ""
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = Pal.softCardBorder(MaterialTheme.colorScheme),
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable {
                                if (pickingExisting) {
                                    ProjectActions.linkNoteToProject(app.db, projectId, note._id, System.currentTimeMillis())
                                    onBump()
                                    pickingExisting = false
                                } else {
                                    onDismiss()
                                    onOpenNote(note._id)
                                }
                            },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            ) {
                                Icon(IcNote, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(headline, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (snippet.isNotBlank()) {
                                        Text(snippet, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (!pickingExisting) {
                                    IconButton(onClick = {
                                        ProjectActions.unlinkNoteFromProject(app.db, projectId, note._id, System.currentTimeMillis())
                                        onBump()
                                    }) {
                                        Icon(Icons.Filled.Close, "解除关联", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
