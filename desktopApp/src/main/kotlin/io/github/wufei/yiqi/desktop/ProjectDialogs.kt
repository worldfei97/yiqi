@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.wufei.yiqi.core.PickerDate
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.ProjectTemplates
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.number
import java.time.Instant as JavaInstant
import java.time.ZoneOffset
import kotlin.time.ExperimentalTime

/** 桌面端跨面板/抽屉共享的撤销提示横幅数据。 */
data class DesktopUndoBanner(
    val message: String,
    val warning: String? = null,
    val undoLabel: String = "撤销",
    val onUndo: (() -> Unit)? = null,
)

@Composable
fun UndoNoticeBanner(
    banner: DesktopUndoBanner,
    dark: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val warningColor = Pal.priorityColor(2L, dark)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(DesignTokens.card),
        color = if (banner.warning != null) {
            warningColor.copy(alpha = if (dark) 0.22f else 0.12f)
        } else {
            Candy.soft(DomainKind.TASK, dark)
        },
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            (if (banner.warning != null) warningColor else Candy.main(DomainKind.TASK)).copy(alpha = 0.45f),
        ),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    banner.message,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (banner.warning != null) MaterialTheme.colorScheme.onSurface else Candy.ink(DomainKind.TASK, dark),
                    modifier = Modifier.weight(1f),
                )
                if (banner.onUndo != null) {
                    TextButton(
                        onClick = {
                            banner.onUndo.invoke()
                            onDismiss()
                        },
                        modifier = Modifier.heightIn(min = 28.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text(banner.undoLabel, fontSize = 12.sp, maxLines = 1, softWrap = false)
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Filled.Close, "关闭提示", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                }
            }
            banner.warning?.let { warn ->
                Text(
                    warn,
                    fontSize = 12.sp,
                    color = Pal.priorityColor(2L, dark),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

internal fun projectColorLong(color: Color): Long = color.toArgb().toLong()
internal fun projectTint(project: Projects, dark: Boolean): Color =
    Pal.paint(Color(project.color.toInt()), dark)

internal fun projectTargetText(targetDate: Long?): String {
    val v = targetDate ?: return "未设置"
    val y = (v / 10000L).toInt()
    val m = ((v % 10000L) / 100L).toInt()
    val d = (v % 100L).toInt()
    return "%04d-%02d-%02d".format(y, m, d)
}

private fun targetDateToUtcMillis(yyyyMMdd: Long): Long? = runCatching {
    LocalDate(
        (yyyyMMdd / 10000L).toInt(),
        ((yyyyMMdd % 10000L) / 100L).toInt(),
        (yyyyMMdd % 100L).toInt(),
    ).atTime(0, 0).toInstant(kotlinx.datetime.TimeZone.UTC).toEpochMilliseconds()
}.getOrNull()

private fun utcMillisToTargetDate(millis: Long): Long {
    val ld = JavaInstant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
    return ld.year * 10000L + ld.monthValue * 100L + ld.dayOfMonth
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectEditorDialog(
    projectId: Long?,
    onSaved: (Long) -> Unit,
    onClose: () -> Unit,
    dark: Boolean = false,
) {
    val db = DesktopApp.db
    val existing = remember(projectId) {
        projectId?.let { db.yiqi.projectsQueries.selectProjectById(it).executeAsOneOrNull() }
    }
    var title by remember(projectId) { mutableStateOf(existing?.title.orEmpty()) }
    var description by remember(projectId) { mutableStateOf(existing?.description.orEmpty()) }
    var color by remember(projectId) {
        mutableStateOf(existing?.let { Color(it.color.toInt()) } ?: Pal.listColors.first())
    }
    var icon by remember(projectId) { mutableStateOf(existing?.icon ?: 0L) }
    var targetDate by remember(projectId) { mutableStateOf(existing?.target_date) }
    var pinned by remember(projectId) { mutableStateOf(existing?.pin != 0L) }
    var showDatePick by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(DesignTokens.panel),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 6.dp,
            modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 12.dp),
        ) {
            Column(Modifier.padding(22.dp).verticalScroll(rememberScrollState())) {
                Text(if (existing == null) "新建项目" else "编辑项目", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    shape = RoundedCornerShape(DesignTokens.panel),
                    placeholder = { Text("项目名称（必填）") },
                    modifier = Modifier.fillMaxWidth().trackTextFocus(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    shape = RoundedCornerShape(DesignTokens.panel),
                    placeholder = { Text("项目描述（可选）") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth().trackTextFocus(),
                )
                Spacer(Modifier.height(12.dp))
                Text("项目颜色", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                ) {
                    Pal.listColors.forEach { c ->
                        val selected = c.toArgb() == color.toArgb()
                        Box(
                            Modifier.size(26.dp)
                                .clip(CircleShape)
                                .background(c)
                                .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                                .clickable { color = c },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("项目图标", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                ) {
                    listIcons.indices.forEach { idx ->
                        val selected = icon == idx.toLong()
                        Box(
                            Modifier.size(32.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(
                                    if (selected) projectColorLong(color).let { Pal.paint(Color(it.toInt()), dark) }.copy(alpha = 0.2f)
                                    else MaterialTheme.colorScheme.surfaceContainerLow,
                                )
                                .border(
                                    1.dp,
                                    if (selected) projectColorLong(color).let { Pal.paint(Color(it.toInt()), dark) }
                                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                                    RoundedCornerShape(9.dp),
                                )
                                .clickable { icon = idx.toLong() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(listIcon(idx.toLong()), null, Modifier.size(16.dp), tint = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).clickable { showDatePick = true }.padding(vertical = 8.dp, horizontal = 4.dp),
                ) {
                    Text("目标日期", fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (targetDate != null) projectTargetText(targetDate) else "可选（点击选择）",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (targetDate != null) {
                        IconButton(onClick = { targetDate = null }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Filled.Close, "清除目标日期", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).clickable { pinned = !pinned }.padding(vertical = 8.dp, horizontal = 4.dp),
                ) {
                    Text("置顶项目", fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.weight(1f))
                    Checkbox(checked = pinned, onCheckedChange = { pinned = it })
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("取消") }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        enabled = title.isNotBlank(),
                        onClick = {
                            val now = System.currentTimeMillis()
                            val colorLong = projectColorLong(color)
                            if (existing == null) {
                                val id = ProjectActions.createProject(
                                    db = db,
                                    title = title,
                                    description = description,
                                    color = colorLong,
                                    icon = icon,
                                    targetDate = targetDate,
                                    pin = if (pinned) 1L else 0L,
                                    nowMillis = now,
                                )
                                if (id != null && id > 0) {
                                    DesktopApp.bump()
                                    onClose()
                                    onSaved(id)
                                }
                            } else {
                                ProjectActions.updateProject(
                                    db = db,
                                    projectId = existing._id,
                                    title = title,
                                    description = description,
                                    color = colorLong,
                                    icon = icon,
                                    targetDate = targetDate,
                                    nowMillis = now,
                                )
                                if (pinned != (existing.pin != 0L)) {
                                    ProjectActions.setProjectPin(db, existing._id, if (pinned) 1L else 0L, now)
                                }
                                DesktopApp.bump()
                                onClose()
                                onSaved(existing._id)
                            }
                        },
                    ) { Text(if (existing == null) "创建项目" else "保存") }
                }
            }
        }
    }

    if (showDatePick) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = targetDate?.let { targetDateToUtcMillis(it) }
                ?: PickerDate.localMillisToUtcPickerMillis(System.currentTimeMillis()),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePick = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { targetDate = utcMillisToTargetDate(it) }
                    showDatePick = false
                }) { Text("确定") }
            },
            dismissButton = {
                Row {
                    if (targetDate != null) {
                        TextButton(onClick = { targetDate = null; showDatePick = false }) { Text("清除") }
                    }
                    TextButton(onClick = { showDatePick = false }) { Text("取消") }
                }
            },
        ) { DatePicker(state) }
    }
}

@Composable
fun ArchiveProjectDialog(
    project: Projects,
    impact: ProjectActions.ArchiveProjectImpact? = null,
    onClose: () -> Unit,
) {
    val db = DesktopApp.db
    val effectiveImpact = remember(project._id, impact) {
        impact ?: ProjectActions.inspectArchiveProjectImpact(db, project._id)
    }
    var disableReminders by remember(project._id) { mutableStateOf(false) }

    if (effectiveImpact.incompleteTaskCount <= 0) {
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text("归档项目") },
            text = { Text("将「${project.title}」归档？归档后仍可在「已归档」中恢复进行中。") },
            confirmButton = {
                TextButton(onClick = {
                    ProjectActions.archiveProject(db, project._id, disableIncompleteTaskReminders = false, nowMillis = System.currentTimeMillis())
                    DesktopApp.bump()
                    onClose()
                }) { Text("归档") }
            },
            dismissButton = { TextButton(onClick = onClose) { Text("取消") } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("归档项目 · 处理未完成任务") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("「${project.title}」还有未完成内容，请明确选择归档后如何处理提醒：")
                Text(
                    "未完成待办 ${effectiveImpact.incompleteTaskCount} 条 · 带有效提醒 ${effectiveImpact.activeReminderTaskCount} 条 · 待排期 ${effectiveImpact.unscheduledTaskCount} 条",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DesignTokens.chip)).clickable { disableReminders = false }.padding(vertical = 4.dp),
                ) {
                    RadioButton(selected = !disableReminders, onClick = { disableReminders = false })
                    Spacer(Modifier.width(4.dp))
                    Column {
                        Text("归档并保留未完成任务提醒", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Text("默认选项：已有提醒与排期保持不变", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
                if (effectiveImpact.activeReminderTaskCount > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DesignTokens.chip)).clickable { disableReminders = true }.padding(vertical = 4.dp),
                    ) {
                        RadioButton(selected = disableReminders, onClick = { disableReminders = true })
                        Spacer(Modifier.width(4.dp))
                        Column {
                            Text("归档并关闭未完成任务提醒", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            Text("将关闭 ${effectiveImpact.activeReminderTaskCount} 条未完成任务的提醒", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                ProjectActions.archiveProject(
                    db = db,
                    projectId = project._id,
                    disableIncompleteTaskReminders = disableReminders && effectiveImpact.activeReminderTaskCount > 0,
                    nowMillis = System.currentTimeMillis(),
                )
                DesktopApp.bump()
                onClose()
            }) { Text(if (disableReminders) "归档并关闭提醒" else "归档并保留提醒") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } },
    )
}

@Composable
fun DeleteProjectDialog(
    project: Projects,
    onClose: () -> Unit,
    onDeleted: (Long) -> Unit = {},
) {
    val db = DesktopApp.db
    val dark = MaterialTheme.colorScheme.background.red < 0.3f
    var deleteTasks by remember(project._id) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("删除项目") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("「${project.title}」将被删除，请选择名下待办的处理方式：")
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DesignTokens.chip)).clickable { deleteTasks = false }.padding(vertical = 4.dp),
                ) {
                    RadioButton(selected = !deleteTasks, onClick = { deleteTasks = false })
                    Spacer(Modifier.width(4.dp))
                    Column {
                        Text("A.（默认）仅删除项目，保留其待办", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Text("已排期任务将转为普通待办；待排期未完成任务将退回「想法」以保留入口，不会丢失。", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DesignTokens.chip)).clickable { deleteTasks = true }.padding(vertical = 4.dp),
                ) {
                    RadioButton(selected = deleteTasks, onClick = { deleteTasks = true })
                    Spacer(Modifier.width(4.dp))
                    Column {
                        Text("B. 删除项目及其全部待办", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Text("项目与名下主任务将同批移入回收站，可在回收站联动恢复。", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val id = project._id
                ProjectActions.deleteProject(db, id, deleteTasks, System.currentTimeMillis())
                DesktopApp.bump()
                onClose()
                onDeleted(id)
            }) { Text(if (deleteTasks) "删除项目及全部待办" else "仅删除项目", color = Pal.dangerColor(dark)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } },
    )
}

@Composable
fun MoveTasksToProjectDialog(
    taskIds: List<Long>,
    dark: Boolean = false,
    onClose: () -> Unit,
    onApplied: (ProjectActions.TaskProjectMoveSnapshot) -> Unit = {},
) {
    val db = DesktopApp.db
    val projects = remember(taskIds) { db.yiqi.projectsQueries.selectAliveProjects().executeAsList() }
    val allTasks = remember(taskIds) { db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L } }
    var showNewProject by remember { mutableStateOf(false) }

    fun applyMove(targetProjectId: Long?) {
        val snapshot = ProjectActions.moveTasksToProject(db, taskIds, targetProjectId, System.currentTimeMillis())
        DesktopApp.bump()
        onClose()
        onApplied(snapshot)
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(DesignTokens.panel),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 6.dp,
            modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(horizontal = 12.dp),
        ) {
            Column(Modifier.padding(20.dp)) {
                Text("移动至项目", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text("已选 ${taskIds.size} 条待办", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.height(10.dp))
                Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DesignTokens.button)).clickable { applyMove(null) }.padding(horizontal = 8.dp, vertical = 9.dp),
                    ) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outline))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("移出项目（转为普通待办）", fontSize = 13.5.sp)
                            Text("待排期且未完成的任务会跳过，请先设置日期", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                    ProjectMath.sortProjects(projects).forEach { p ->
                        val openCount = allTasks.count { it.project_id == p._id && it.done == 0L }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DesignTokens.button)).clickable { applyMove(p._id) }.padding(horizontal = 8.dp, vertical = 9.dp),
                        ) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(projectTint(p, dark)))
                            Spacer(Modifier.width(8.dp))
                            Text(p.title, fontSize = 13.5.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("未完成 $openCount", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DesignTokens.button)).clickable { showNewProject = true }.padding(horizontal = 8.dp, vertical = 9.dp),
                    ) {
                        Icon(Icons.Filled.Add, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(6.dp))
                        Text("新建项目并移入", fontSize = 13.5.sp, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text("取消") }
                }
            }
        }
    }

    if (showNewProject) {
        ProjectEditorDialog(
            projectId = null,
            dark = dark,
            onSaved = { newId ->
                showNewProject = false
                applyMove(newId)
            },
            onClose = { showNewProject = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromoteSubtaskDialog(
    sub: Subs,
    parentTask: Tasks?,
    onClose: () -> Unit,
    onPromoted: (ProjectActions.PromotedSubtaskSnapshot) -> Unit = {},
) {
    val db = DesktopApp.db
    val dark = MaterialTheme.colorScheme.background.red < 0.3f
    val inheritedProject = remember(sub._id, parentTask) {
        parentTask?.project_id?.let { pid ->
            db.yiqi.projectsQueries.selectProjectById(pid).executeAsOneOrNull()?.takeIf { it.deleted == 0L }
        }
    }
    val descendantCount = remember(sub._id) { ProjectActions.countSubtaskDescendants(db, sub._id) }
    val today = remember { local(System.currentTimeMillis()).date }
    val defaultTodayMillis = remember { TaskTime.defaultTodayDueMillis(System.currentTimeMillis(), desktopZone) }
    val defaultTodayTime = remember(defaultTodayMillis) {
        local(defaultTodayMillis).let { LocalTime(it.hour, it.minute) }
    }
    var dueDate by remember(sub._id) {
        mutableStateOf(if (inheritedProject == null) today else null)
    }
    var startTime by remember(sub._id) {
        mutableStateOf(if (inheritedProject == null) defaultTodayTime else LocalTime(9, 0))
    }
    var endTime by remember(sub._id) { mutableStateOf<LocalTime?>(null) }
    var reminders by remember(sub._id) { mutableStateOf(listOf(0)) }
    var showDatePick by remember { mutableStateOf(false) }
    var pickStart by remember { mutableStateOf(false) }
    var pickEnd by remember { mutableStateOf(false) }

    val dueMillis = dueDate?.let { d ->
        d.atTime(startTime.hour, startTime.minute).toInstant(desktopZone).toEpochMilliseconds()
    }
    val endMillis = if (dueMillis != null && endTime != null) {
        val et = endTime!!
        var end = dueDate!!.atTime(et.hour, et.minute).toInstant(desktopZone).toEpochMilliseconds()
        if (end <= dueMillis) {
            end = dueDate!!.plus(DatePeriod(days = 1)).atTime(et.hour, et.minute)
                .toInstant(desktopZone).toEpochMilliseconds()
        }
        end
    } else null
    val canConfirm = inheritedProject != null || dueDate != null

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("提升为独立待办") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text("原子任务：${sub.title}", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text("原优先级：${Pal.priorityFullLabel(sub.priority)} · 下级子任务随迁 $descendantCount 条", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                val projectLabel = inheritedProject?.let { "将继承所属项目：${it.title}" } ?: "无所属项目 · 需选择日期"
                Text(projectLabel, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (inheritedProject != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf(
                            "待排期" to null,
                            "今天" to today,
                            "明天" to today.plus(DatePeriod(days = 1)),
                        ).forEach { (label, date) ->
                            val selected = dueDate == date
                            Box(
                                Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                                    .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)
                                    .clickable {
                                        dueDate = date
                                        if (date == null) endTime = null
                                        if (date == today) startTime = defaultTodayTime
                                    }
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) { Text(label, fontSize = 12.sp, color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        Box(
                            Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .clickable { showDatePick = true }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) { Text("选日期…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf(
                            "今天" to today,
                            "明天" to today.plus(DatePeriod(days = 1)),
                        ).forEach { (label, date) ->
                            val selected = dueDate == date
                            Box(
                                Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                                    .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)
                                    .clickable {
                                        dueDate = date
                                        if (date == today) startTime = defaultTodayTime
                                    }
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) { Text(label, fontSize = 12.sp, color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        Box(
                            Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .clickable { showDatePick = true }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) { Text("选日期…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                if (dueDate != null) {
                    Text("执行日期：${dueDate!!.year}-${"%02d".format(dueDate!!.month.number)}-${"%02d".format(dueDate!!.day)}", fontSize = 12.5.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("开始时间", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.outline)
                        TextButton(onClick = { pickStart = true }, modifier = Modifier.height(28.dp)) {
                            Text("%02d:%02d".format(startTime.hour, startTime.minute), fontSize = 12.5.sp)
                        }
                        Text("结束时间", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.outline)
                        TextButton(onClick = { pickEnd = true }, modifier = Modifier.height(28.dp)) {
                            Text(endTime?.let { "%02d:%02d".format(it.hour, it.minute) } ?: "（可选）", fontSize = 12.5.sp)
                        }
                    }
                    Text("可选提醒偏移", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf(0 to "准点", 5 to "5分", 15 to "15分", 30 to "30分", 60 to "1小时").forEach { (m, label) ->
                            val on = m in reminders
                            Box(
                                Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                                    .background(if (on) Candy.soft(DomainKind.TASK, dark) else MaterialTheme.colorScheme.surfaceContainerLow)
                                    .border(
                                        1.dp,
                                        if (on) Candy.iconTint(DomainKind.TASK, dark) else MaterialTheme.colorScheme.outline,
                                        RoundedCornerShape(Pal.radiusCapsule),
                                    )
                                    .clickable { reminders = if (on) reminders - m else (reminders + m).distinct().sorted() }
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    label,
                                    fontSize = 12.sp,
                                    color = if (on) Candy.ink(DomainKind.TASK, dark) else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    Text("待排期（不设日期）：提升后可稍后在项目内排期，不触发提醒", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = canConfirm, onClick = {
                val snapshot = ProjectActions.promoteSubtaskToTask(
                    db = db,
                    subId = sub._id,
                    due = dueMillis,
                    end = endMillis,
                    reminders = if (dueMillis != null) reminders else emptyList(),
                    nowMillis = System.currentTimeMillis(),
                )
                if (snapshot != null) {
                    DesktopApp.bump()
                    onClose()
                    onPromoted(snapshot)
                }
            }) { Text("提升为独立待办") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } },
    )

    if (showDatePick) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = PickerDate.localMillisToUtcPickerMillis(System.currentTimeMillis()),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePick = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { picked ->
                        val ld = JavaInstant.ofEpochMilli(picked).atZone(ZoneOffset.UTC).toLocalDate()
                        val pickedDate = LocalDate(ld.year, ld.monthValue, ld.dayOfMonth)
                        dueDate = pickedDate
                        if (pickedDate == today) startTime = defaultTodayTime
                    }
                    showDatePick = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showDatePick = false }) { Text("取消") } },
        ) { DatePicker(state) }
    }
    if (pickStart) {
        DesktopTimePickDialog(
            title = "开始时间",
            initialHour = startTime.hour,
            initialMinute = startTime.minute,
            onConfirm = { h, m -> startTime = LocalTime(h, m); pickStart = false },
            onDismiss = { pickStart = false },
        )
    }
    if (pickEnd) {
        DesktopTimePickDialog(
            title = "结束时间",
            initialHour = endTime?.hour ?: startTime.hour,
            initialMinute = endTime?.minute ?: startTime.minute,
            allowClear = true,
            onClear = { endTime = null; pickEnd = false },
            onConfirm = { h, m -> endTime = LocalTime(h, m); pickEnd = false },
            onDismiss = { pickEnd = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DesktopTimePickDialog(
    title: String,
    initialHour: Int,
    initialMinute: Int,
    onConfirm: (Int, Int) -> Unit,
    onDismiss: () -> Unit,
    allowClear: Boolean = false,
    onClear: (() -> Unit)? = null,
) {
    val state = rememberTimePickerState(initialHour = initialHour, initialMinute = initialMinute, is24Hour = true)
    var useDial by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(title, modifier = Modifier.weight(1f))
                TextButton(onClick = { useDial = !useDial }) { Text(if (useDial) "键盘输入" else "表盘选择") }
            }
        },
        text = { if (useDial) TimePicker(state) else TimeInput(state) },
        confirmButton = {
            TextButton(onClick = { onConfirm(state.hour, state.minute) }) { Text("确定") }
        },
        dismissButton = {
            Row {
                if (allowClear && onClear != null) {
                    TextButton(onClick = onClear) { Text("清除") }
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

@Composable
fun LegacyConvertToProjectDialog(
    candidateTaskIds: List<Long>,
    preselectedIds: Set<Long> = candidateTaskIds.toSet(),
    onClose: () -> Unit,
    onConverted: (ProjectActions.LegacyConversionResult) -> Unit = {},
) {
    val db = DesktopApp.db
    val previews = remember(candidateTaskIds) {
        ProjectActions.previewLegacyTasksToProjects(db, candidateTaskIds)
    }
    var selected by remember(candidateTaskIds) { mutableStateOf(preselectedIds) }
    var result by remember { mutableStateOf<ProjectActions.LegacyConversionResult?>(null) }

    if (result != null) {
        val r = result!!
        AlertDialog(
            onDismissRequest = { result = null; onClose() },
            title = { Text("转换完成") },
            text = {
                Text("新建项目 ${r.createdProjectIds.size} 个，已转换待办 ${r.convertedTaskIds.size} 条，跳过 ${r.skippedTaskIds.size} 条（已归属项目或已删除）。")
            },
            confirmButton = {
                TextButton(onClick = { result = null; onClose() }) { Text("知道了") }
            },
        )
        return
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(DesignTokens.panel),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 6.dp,
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 12.dp),
        ) {
            Column(Modifier.padding(20.dp)) {
                Text("待办批量转项目", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "将包含子任务的普通待办升级为独立项目；不会改动原日期、完成记录与提醒，已归属项目将自动跳过。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("已选 ${selected.size} / ${previews.size} 条", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        selected = if (selected.size == previews.size) emptySet() else previews.map { it.taskId }.toSet()
                    }) { Text(if (selected.size == previews.size) "取消全选" else "全选") }
                }
                Column(Modifier.heightIn(max = 330.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    previews.forEach { p ->
                        val checked = p.taskId in selected
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).clickable {
                                selected = if (checked) selected - p.taskId else selected + p.taskId
                            }.padding(vertical = 3.dp),
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Spacer(Modifier.width(4.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "子任务 ${p.completedSubtaskCount}/${p.subtaskCount}" +
                                        (if (p.hasReminders) " · 有提醒" else "") +
                                        (if (p.taskDone) " · 已完成" else "") +
                                        (if (p.alreadyInProject) " · 已归属项目（将跳过）" else ""),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) { Text("取消") }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        enabled = selected.isNotEmpty(),
                        onClick = {
                            val r = ProjectActions.convertLegacyTasksToProjects(
                                db = db,
                                taskIds = selected.toList(),
                                nowMillis = System.currentTimeMillis(),
                            )
                            DesktopApp.bump()
                            result = r
                            onConverted(r)
                        },
                    ) { Text("转换为项目 (${selected.size})") }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Phase 5.4 项目模板 UI
// ---------------------------------------------------------------------------

private data class ProjectTemplateChoice(
    val key: String,
    val title: String,
    val description: String,
    val color: Long,
    val icon: Long,
    val payload: ProjectTemplates.TemplatePayload,
    val taskCount: Int,
    val subtaskCount: Int,
    val hasReminders: Boolean,
    val userTemplateId: Long? = null,
)

private fun countTemplateSubtasks(roots: List<ProjectTemplates.TemplateSubItem>): Int {
    var count = 0
    val stack = ArrayDeque<ProjectTemplates.TemplateSubItem>()
    roots.forEach { stack.addLast(it) }
    while (stack.isNotEmpty()) {
        val item = stack.removeLast()
        count++
        item.children.forEach { stack.addLast(it) }
    }
    return count
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectTemplatePickerDialog(
    dark: Boolean,
    onCreated: (Long) -> Unit,
    onClose: () -> Unit,
) {
    val db = DesktopApp.db
    val version = DesktopApp.dataVersion.value
    val today = remember { local(System.currentTimeMillis()).date }
    val builtIns = remember {
        ProjectTemplates.BUILT_IN.map { t ->
            var subtaskCount = 0
            var hasReminders = false
            t.payload.tasks.forEach { task ->
                if (task.reminderMinutes.isNotEmpty()) hasReminders = true
                subtaskCount += countTemplateSubtasks(task.subtasks)
            }
            ProjectTemplateChoice(
                key = "builtin:${t.key}",
                title = t.title,
                description = t.description,
                color = t.color,
                icon = t.icon,
                payload = t.payload,
                taskCount = t.payload.tasks.size,
                subtaskCount = subtaskCount,
                hasReminders = hasReminders,
            )
        }
    }
    val userTemplates = remember(version) {
        ProjectTemplates.listUserTemplates(db).map { s ->
            ProjectTemplateChoice(
                key = "user:${s.template._id}",
                title = s.template.title,
                description = s.template.description,
                color = s.template.color,
                icon = s.template.icon,
                payload = s.payload,
                taskCount = s.taskCount,
                subtaskCount = s.subtaskCount,
                hasReminders = s.hasReminders,
                userTemplateId = s.template._id,
            )
        }
    }
    val allChoices = builtIns + userTemplates
    var selectedKey by remember { mutableStateOf(builtIns.first().key) }
    val selected = allChoices.firstOrNull { it.key == selectedKey } ?: builtIns.first()
    var title by remember(selectedKey) { mutableStateOf(selected.title) }
    var description by remember(selectedKey) { mutableStateOf(selected.description) }
    var color by remember(selectedKey) { mutableStateOf(Color(selected.color.toInt())) }
    var icon by remember(selectedKey) { mutableStateOf(selected.icon) }
    var anchorDate by remember { mutableStateOf(today) }
    var copyReminders by remember { mutableStateOf(true) }
    var showDatePick by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var pendingDeleteTemplate by remember { mutableStateOf<ProjectTemplateChoice?>(null) }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(DesignTokens.panel),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 6.dp,
            modifier = Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(horizontal = 12.dp),
        ) {
            Column(Modifier.heightIn(max = 680.dp).padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("从模板新建项目", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Filled.Close, "关闭", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // 左侧模板列表
                    Column(
                        modifier = Modifier.width(290.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("内置模板", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        builtIns.forEach { choice ->
                            TemplateChoiceRow(
                                choice = choice,
                                selected = selected.key == choice.key,
                                dark = dark,
                                onClick = { selectedKey = choice.key },
                            )
                        }
                        if (userTemplates.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text("我的模板", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            userTemplates.forEach { choice ->
                                TemplateChoiceRow(
                                    choice = choice,
                                    selected = selected.key == choice.key,
                                    dark = dark,
                                    onClick = { selectedKey = choice.key },
                                    onDelete = { pendingDeleteTemplate = choice },
                                )
                            }
                        }
                    }
                    Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)))
                    // 右侧编辑区
                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(selected.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "任务 ${selected.taskCount} · 子任务 ${selected.subtaskCount} · 默认视图 ${ProjectViewMode.fromKey(selected.payload.defaultView).label}" +
                                if (selected.hasReminders) " · 含提醒" else " · 无提醒",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it },
                            singleLine = true,
                            shape = RoundedCornerShape(DesignTokens.panel),
                            placeholder = { Text("项目名称（必填）") },
                            modifier = Modifier.fillMaxWidth().trackTextFocus(),
                        )
                        OutlinedTextField(
                            value = description,
                            onValueChange = { description = it },
                            shape = RoundedCornerShape(DesignTokens.panel),
                            placeholder = { Text("项目描述（可选）") },
                            minLines = 2,
                            maxLines = 3,
                            modifier = Modifier.fillMaxWidth().trackTextFocus(),
                        )
                        Text("项目颜色", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        ) {
                            Pal.listColors.forEach { c ->
                                val sel = c.toArgb() == color.toArgb()
                                Box(
                                    Modifier.size(24.dp).clip(CircleShape).background(c)
                                        .border(if (sel) 3.dp else 1.dp, if (sel) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                                        .clickable { color = c },
                                )
                            }
                        }
                        Text("项目图标", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        ) {
                            val iconTint = Pal.projectTextTint(color, dark)
                            listIcons.indices.forEach { idx ->
                                val sel = icon == idx.toLong()
                                Box(
                                    Modifier.size(28.dp).clip(RoundedCornerShape(8.dp))
                                        .background(if (sel) Pal.paint(color, dark).copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceContainerLow)
                                        .border(1.dp, if (sel) iconTint else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                                        .clickable { icon = idx.toLong() },
                                    contentAlignment = Alignment.Center,
                                ) { Icon(listIcons[idx], null, Modifier.size(15.dp), tint = if (sel) iconTint else MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("起始基准日", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            TextButton(onClick = { showDatePick = true }) {
                                Text("${anchorDate.year}-${anchorDate.monthNumber.toString().padStart(2, '0')}-${anchorDate.dayOfMonth.toString().padStart(2, '0')}", fontSize = 12.sp)
                            }
                            TextButton(onClick = { anchorDate = today }) { Text("今天", fontSize = 12.sp) }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = copyReminders, onCheckedChange = { copyReminders = it })
                            Text("复制模板中的提醒", fontSize = 12.5.sp)
                        }
                        if (feedback.isNotBlank()) {
                            Text(feedback, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("取消") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = title.isNotBlank(),
                        onClick = {
                            val newId = ProjectTemplates.createProjectFromTemplate(
                                db = db,
                                payload = selected.payload,
                                title = title,
                                description = description,
                                color = color.toArgb().toLong(),
                                icon = icon,
                                defaultView = selected.payload.defaultView,
                                anchorDate = anchorDate,
                                zone = desktopZone,
                                copyReminders = copyReminders,
                                nowMillis = System.currentTimeMillis(),
                            )
                            if (newId != null) {
                                DesktopApp.bump()
                                onCreated(newId)
                                onClose()
                            } else {
                                feedback = "创建失败：请检查项目名称"
                            }
                        },
                        shape = RoundedCornerShape(Pal.radiusCapsule),
                    ) { Text("从模板创建", maxLines = 1, softWrap = false) }
                }
            }
        }
    }

    pendingDeleteTemplate?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteTemplate = null },
            title = { Text("删除我的模板") },
            text = { Text("确定要删除模板「${target.title}」吗？删除后无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteTemplate = null
                    target.userTemplateId?.let { id ->
                        ProjectTemplates.deleteUserTemplate(db, id, System.currentTimeMillis())
                        if (selectedKey == target.key) {
                            selectedKey = builtIns.first().key
                        }
                        DesktopApp.bump()
                        feedback = "已删除模板「${target.title}」"
                    }
                }) { Text("删除", color = Pal.dangerColor(dark)) }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteTemplate = null }) { Text("取消") } },
        )
    }
    if (showDatePick) {
        val state = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { showDatePick = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { picked ->
                        anchorDate = JavaInstant.ofEpochMilli(picked).atZone(ZoneOffset.UTC).toLocalDate().let {
                            LocalDate(it.year, it.monthValue, it.dayOfMonth)
                        }
                    }
                    showDatePick = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showDatePick = false }) { Text("取消") } },
        ) { DatePicker(state) }
    }
}

@Composable
private fun TemplateChoiceRow(
    choice: ProjectTemplateChoice,
    selected: Boolean,
    dark: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val tint = Pal.paint(Color(choice.color.toInt()), dark)
    Surface(
        shape = RoundedCornerShape(DesignTokens.card),
        color = if (selected) tint.copy(alpha = if (dark) 0.2f else 0.12f) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, if (selected) tint else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Icon(listIcon(choice.icon), null, Modifier.size(14.dp), tint = tint)
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(choice.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "任务 ${choice.taskCount} · 子任务 ${choice.subtaskCount}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Filled.Close, "删除模板", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

@Composable
fun SaveProjectTemplateDialog(
    projectId: Long,
    defaultTitle: String,
    defaultDescription: String,
    dark: Boolean,
    onSaved: (String) -> Unit,
    onClose: () -> Unit,
) {
    val db = DesktopApp.db
    var title by remember(projectId) { mutableStateOf(defaultTitle) }
    var description by remember(projectId) { mutableStateOf(defaultDescription) }
    var error by remember { mutableStateOf("") }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(DesignTokens.panel),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 6.dp,
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(horizontal = 12.dp),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("保存为项目模板", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text("只保存任务结构与相对排期，不复制完成态、UUID 或历史记录。", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    shape = RoundedCornerShape(DesignTokens.panel),
                    placeholder = { Text("模板名称（必填）") },
                    modifier = Modifier.fillMaxWidth().trackTextFocus(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    shape = RoundedCornerShape(DesignTokens.panel),
                    placeholder = { Text("模板说明（可选）") },
                    minLines = 2,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth().trackTextFocus(),
                )
                if (error.isNotBlank()) Text(error, fontSize = 12.sp, color = Pal.dangerColor(dark))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("取消") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = title.isNotBlank(),
                        onClick = {
                            val clean = title.trim()
                            val id = ProjectTemplates.saveProjectAsTemplate(
                                db = db,
                                projectId = projectId,
                                title = clean,
                                description = description,
                                nowMillis = System.currentTimeMillis(),
                                zone = desktopZone,
                            )
                            if (id != null) {
                                DesktopApp.bump()
                                onSaved(clean)
                                onClose()
                            } else {
                                error = "保存失败：项目不存在或名称为空"
                            }
                        },
                        shape = RoundedCornerShape(Pal.radiusCapsule),
                    ) { Text("保存模板", maxLines = 1, softWrap = false) }
                }
            }
        }
    }
}

@Composable
fun LinkNoteToProjectDialog(
    projectId: Long,
    dark: Boolean,
    onLinked: (Notes) -> Unit,
    onClose: () -> Unit,
) {
    val db = DesktopApp.db
    val version = DesktopApp.dataVersion.value
    var query by remember { mutableStateOf("") }
    var allUnlinked by remember { mutableStateOf<List<Notes>>(emptyList()) }
    var loadedUnlinked by remember { mutableStateOf(false) }
    val linkedIds = remember(version, projectId) {
        ProjectActions.selectLinkedNotesForProject(db, projectId).mapTo(HashSet()) { it._id }
    }
    LaunchedEffect(version, projectId, linkedIds) {
        val rows = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            db.yiqi.notesQueries.selectAllNotes().executeAsList()
                .filter { it.deleted == 0L && it._id !in linkedIds }
                .sortedByDescending { it.updated }
        }
        allUnlinked = rows
        loadedUnlinked = true
    }
    var selectedIds by remember { mutableStateOf(setOf<Long>()) }
    val candidates = remember(allUnlinked, query) {
        val q = query.trim()
        if (q.isEmpty()) allUnlinked
        else allUnlinked.filter { n ->
            n.title.contains(q, ignoreCase = true) || n.body.contains(q, ignoreCase = true)
        }
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(DesignTokens.panel),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 6.dp,
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 12.dp),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("关联已有记事", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Filled.Close, "关闭", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    shape = RoundedCornerShape(DesignTokens.panel),
                    placeholder = { Text("搜索未关联的记事") },
                    modifier = Modifier.fillMaxWidth().trackTextFocus(),
                )
                if (!loadedUnlinked) {
                    Text("正在加载记事…", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(vertical = 12.dp))
                } else if (candidates.isEmpty()) {
                    Text("没有可关联的记事", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(vertical = 12.dp))
                } else {
                    val listScroll = rememberScrollState()
                    Box(Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
                        Column(
                            modifier = Modifier.fillMaxWidth().verticalScroll(listScroll).padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            candidates.forEach { note ->
                                val checked = note._id in selectedIds
                                Surface(
                                    shape = RoundedCornerShape(DesignTokens.card),
                                    color = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        selectedIds = if (checked) selectedIds - note._id else selectedIds + note._id
                                    },
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { on -> selectedIds = if (on) selectedIds + note._id else selectedIds - note._id },
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Text(note.title.ifBlank { "无标题记事" }, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("更新于 ${dateHead(note.updated)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                        DesktopVerticalScrollbar(listScroll)
                    }
                    Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = onClose) { Text("取消") }
                        Spacer(Modifier.width(6.dp))
                        Button(
                            enabled = selectedIds.isNotEmpty(),
                            onClick = {
                                val now = System.currentTimeMillis()
                                var lastLinked: Notes? = null
                                allUnlinked.filter { it._id in selectedIds }.forEach { note ->
                                    if (ProjectActions.linkNoteToProject(db, projectId, note._id, now) != null) {
                                        lastLinked = note
                                    }
                                }
                                if (lastLinked != null) {
                                    DesktopApp.bump()
                                    onLinked(lastLinked!!)
                                }
                                onClose()
                            },
                        ) { Text(if (selectedIds.isNotEmpty()) "关联 (${selectedIds.size})" else "关联") }
                    }
                }
            }
        }
    }
}
