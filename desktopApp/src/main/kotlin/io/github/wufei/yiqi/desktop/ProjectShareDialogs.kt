@file:OptIn(ExperimentalTime::class, ExperimentalLayoutApi::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.ProjectShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import kotlinx.datetime.toLocalDateTime
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

internal fun copyTextToSystemClipboard(text: String): Boolean = try {
    val cb = Toolkit.getDefaultToolkit().systemClipboard
    cb.setContents(StringSelection(text), null)
    true
} catch (_: Throwable) {
    false
}

@Composable
private fun ShareOptionChip(
    label: String,
    selected: Boolean,
    dark: Boolean,
    onClick: () -> Unit,
) {
    FilterPill(label = label, selected = selected, dark = dark, onClick = onClick)
}

@Composable
private fun SharedBundleTreePreview(
    bundle: ProjectShare.ProjectShareBundle,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (bundle.tasks.isEmpty()) {
            Text("（无任务）", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.outline)
        } else {
            bundle.tasks.forEach { task ->
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(6.dp).clip(CircleShape)
                                .background(Pal.priorityRing(task.priority, dark)),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            task.title,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            textDecoration = if (task.done) TextDecoration.LineThrough else null,
                            color = if (task.done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val scheduleLabel = task.dueMillis?.let { due ->
                            val dt = Instant.fromEpochMilliseconds(due).toLocalDateTime(desktopZone)
                            "${dt.month.ordinal + 1}/${dt.day} ${dt.hour.toString().padStart(2, '0')}:${dt.minute.toString().padStart(2, '0')}"
                        } ?: task.dayOffset?.let { off -> if (off >= 0) "D+$off" else "D$off" } ?: "待排期"
                        Spacer(Modifier.width(8.dp))
                        Text(scheduleLabel, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    val flatSubPreview = remember(task.subtasks) { flattenPreviewSubtasks(task.subtasks) }
                    flatSubPreview.forEach { (sub, depth) ->
                        val indent = (14 + (depth - 1).coerceAtMost(5) * 14).dp
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = indent),
                        ) {
                            Text(if (sub.done) "☑" else "☐", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.width(5.dp))
                            Text(
                                sub.title,
                                fontSize = 12.sp,
                                textDecoration = if (sub.done) TextDecoration.LineThrough else null,
                                color = if (sub.done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun flattenPreviewSubtasks(
    subtasks: List<ProjectShare.SharedSubtaskItem>,
): List<Pair<ProjectShare.SharedSubtaskItem, Int>> {
    if (subtasks.isEmpty()) return emptyList()
    val byKey = subtasks.associateBy { it.key }
    val childrenMap = HashMap<String?, MutableList<ProjectShare.SharedSubtaskItem>>()
    for (s in subtasks) {
        val pKey = s.parentKey?.takeIf { it in byKey && it != s.key }
        childrenMap.getOrPut(pKey) { ArrayList() }.add(s)
    }
    val visited = HashSet<String>(subtasks.size * 2)
    val out = ArrayList<Pair<ProjectShare.SharedSubtaskItem, Int>>(subtasks.size)
    fun walk(root: ProjectShare.SharedSubtaskItem) {
        val stack = ArrayDeque<Pair<ProjectShare.SharedSubtaskItem, Int>>()
        stack.addLast(root to 1)
        while (stack.isNotEmpty()) {
            val (cur, depth) = stack.removeLast()
            if (!visited.add(cur.key)) continue
            out += cur to depth
            val kids = childrenMap[cur.key].orEmpty()
            for (i in kids.indices.reversed()) {
                if (kids[i].key !in visited) stack.addLast(kids[i] to (depth + 1))
            }
        }
    }
    childrenMap[null].orEmpty().forEach(::walk)
    subtasks.forEach { if (it.key !in visited) walk(it) }
    return out
}

@Composable
fun ProjectShareExportDialog(
    projectId: Long,
    projectTitle: String,
    singleTaskId: Long? = null,
    singleTaskTitle: String? = null,
    dark: Boolean,
    onNotice: (String) -> Unit,
    onClose: () -> Unit,
) {
    val db = DesktopApp.db
    val scope = rememberCoroutineScope()
    var dateMode by remember(projectId, singleTaskId) { mutableStateOf(ProjectShare.ExportDateMode.KEEP_ABSOLUTE) }
    var resetCompletion by remember(projectId, singleTaskId) { mutableStateOf(true) }
    var includeNotes by remember(projectId, singleTaskId) { mutableStateOf(true) }
    var includeReminders by remember(projectId, singleTaskId) { mutableStateOf(true) }
    var previewMode by remember { mutableStateOf(0) } // 0=任务树 1=Markdown
    var inlineFeedback by remember { mutableStateOf("") }

    val bundle = remember(projectId, singleTaskId, dateMode, resetCompletion, includeNotes, includeReminders) {
        ProjectShare.exportFromDb(
            db = db,
            projectId = projectId,
            options = ProjectShare.ExportOptions(
                taskIds = singleTaskId?.let(::setOf),
                dateMode = dateMode,
                resetCompletion = resetCompletion,
                includeNotes = includeNotes,
                includeReminders = includeReminders,
            ),
            zone = desktopZone,
            nowMillis = System.currentTimeMillis(),
        )
    }
    val summary = remember(bundle) { bundle?.let(ProjectShare::inspect) }
    val tokenResult = remember(bundle) { bundle?.let(ProjectShare::encodeToken) }
    val markdown = remember(bundle) { bundle?.let { ProjectShare.renderMarkdown(it, desktopZone) }.orEmpty() }
    val displayTitle = singleTaskTitle?.takeIf { it.isNotBlank() } ?: projectTitle

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(DesignTokens.panel),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 6.dp,
            modifier = Modifier.widthIn(max = 580.dp).fillMaxWidth().padding(horizontal = 16.dp),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Share, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (singleTaskId != null) "分享任务子树" else "分享项目",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.Close, "关闭", Modifier.size(17.dp))
                    }
                }

                if (bundle == null || summary == null) {
                    Text("无法导出：项目不存在或任务为私密/已删除。", fontSize = 13.sp, color = Pal.dangerColor(dark))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onClose) { Text("关闭") }
                    }
                } else {
                    Text(
                        "「$displayTitle」· ${summary.taskCount} 主任务 · ${summary.subtaskCount} 子任务 · " +
                            "已排期 ${summary.scheduledTaskCount}" +
                            if (summary.hasReminders) " · 含提醒" else "",
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ShareOptionChip(
                            label = "保留原排期",
                            selected = dateMode == ProjectShare.ExportDateMode.KEEP_ABSOLUTE,
                            dark = dark,
                            onClick = { dateMode = ProjectShare.ExportDateMode.KEEP_ABSOLUTE },
                        )
                        ShareOptionChip(
                            label = "转为待排期",
                            selected = dateMode == ProjectShare.ExportDateMode.UNSCHEDULED,
                            dark = dark,
                            onClick = { dateMode = ProjectShare.ExportDateMode.UNSCHEDULED },
                        )
                        Spacer(Modifier.width(6.dp))
                        ShareOptionChip(
                            label = "重置为未完成",
                            selected = resetCompletion,
                            dark = dark,
                            onClick = { resetCompletion = true },
                        )
                        ShareOptionChip(
                            label = "保留当前状态",
                            selected = !resetCompletion,
                            dark = dark,
                            onClick = { resetCompletion = false },
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { includeNotes = !includeNotes },
                        ) {
                            Checkbox(checked = includeNotes, onCheckedChange = { includeNotes = it })
                            Text("包含备注", fontSize = 12.5.sp)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { includeReminders = !includeReminders },
                        ) {
                            Checkbox(checked = includeReminders, onCheckedChange = { includeReminders = it })
                            Text("包含提醒", fontSize = 12.5.sp)
                        }
                        Spacer(Modifier.weight(1f))
                        Text("已自动过滤私密与已删任务", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.outline)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ShareOptionChip("任务树预览", previewMode == 0, dark) { previewMode = 0 }
                        ShareOptionChip("Markdown 预览", previewMode == 1, dark) { previewMode = 1 }
                    }

                    Surface(
                        shape = RoundedCornerShape(DesignTokens.card),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 230.dp),
                    ) {
                        if (previewMode == 0) {
                            SharedBundleTreePreview(bundle = bundle, dark = dark)
                        } else {
                            Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
                                Text(
                                    markdown,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }

                    if (tokenResult is ProjectShare.TokenEncodeResult.TooLarge) {
                        Text(
                            "结构较大（${tokenResult.tokenLength} 字符 > ${tokenResult.maxLength}），请使用「保存分享文件」发送。",
                            fontSize = 12.sp,
                            color = Pal.priorityColor(2L, dark),
                        )
                    }
                    if (inlineFeedback.isNotBlank()) {
                        Text(inlineFeedback, fontSize = 12.sp, color = Pal.successColor(dark))
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (copyTextToSystemClipboard(markdown)) {
                                    inlineFeedback = "已复制 Markdown 清单"
                                    onNotice("已复制 Markdown 清单")
                                }
                            },
                            shape = RoundedCornerShape(Pal.radiusCapsule),
                        ) { Text("复制 Markdown", fontSize = 12.5.sp, maxLines = 1, softWrap = false) }

                        OutlinedButton(
                            enabled = tokenResult is ProjectShare.TokenEncodeResult.Success,
                            onClick = {
                                val token = (tokenResult as? ProjectShare.TokenEncodeResult.Success)?.token ?: return@OutlinedButton
                                if (copyTextToSystemClipboard(token)) {
                                    inlineFeedback = "已复制分享口令，可直接发到聊天窗口"
                                    onNotice("已复制项目分享口令")
                                }
                            },
                            shape = RoundedCornerShape(Pal.radiusCapsule),
                        ) { Text("复制分享口令", fontSize = 12.5.sp, maxLines = 1, softWrap = false) }

                        Button(
                            onClick = {
                                val defaultName = ProjectShare.suggestedFileName(displayTitle)
                                val json = ProjectShare.encodeJson(bundle)
                                val file = WindowsMedia.pickSaveFile(
                                    title = "保存项目分享文件",
                                    defaultFileName = defaultName,
                                )
                                if (file != null) {
                                    scope.launch(Dispatchers.Swing) {
                                        val ok = withContext(Dispatchers.IO) {
                                            runCatching { file.writeText(json, Charsets.UTF_8) }.isSuccess
                                        }
                                        if (ok) {
                                            onNotice("已导出分享文件：${file.name}")
                                            onClose()
                                        } else {
                                            inlineFeedback = "写入文件失败，请检查目标目录权限"
                                        }
                                    }
                                }
                            },
                            shape = RoundedCornerShape(Pal.radiusCapsule),
                        ) { Text("保存分享文件", fontSize = 12.5.sp, maxLines = 1, softWrap = false) }
                    }
                }
            }
        }
    }
}

@Composable
fun ProjectShareImportDialog(
    initialBundle: ProjectShare.ProjectShareBundle? = null,
    initialError: String? = null,
    projects: List<DesktopProjectSummary>,
    dark: Boolean,
    onImported: (ProjectShare.ImportResult, String) -> Unit,
    onClose: () -> Unit,
) {
    val db = DesktopApp.db
    val scope = rememberCoroutineScope()
    var bundle by remember(initialBundle) { mutableStateOf(initialBundle) }
    var rawInput by remember { mutableStateOf("") }
    var errorMsg by remember(initialError) { mutableStateOf(initialError.orEmpty()) }
    var clipboardDetected by remember { mutableStateOf(false) }

    var createNewProject by remember { mutableStateOf(true) }
    var newTitle by remember(initialBundle) { mutableStateOf(initialBundle?.project?.title.orEmpty()) }
    var targetExistingId by remember(projects) {
        mutableStateOf(
            projects.firstOrNull { it.summary.project.status == ProjectMath.ProjectStatus.ACTIVE }?.summary?.project?._id
                ?: projects.firstOrNull()?.summary?.project?._id,
        )
    }
    var projectMenuOpen by remember { mutableStateOf(false) }
    var dateStrategy by remember { mutableStateOf(ProjectShare.ImportDateStrategy.KEEP_ORIGINAL) }
    var resetCompletion by remember { mutableStateOf(false) }
    var copyReminders by remember { mutableStateOf(true) }
    var importing by remember { mutableStateOf(false) }

    val activeProjects = remember(projects) {
        projects.filter { it.summary.project.status == ProjectMath.ProjectStatus.ACTIVE }
    }

    LaunchedEffect(initialBundle) {
        if (initialBundle == null && errorMsg.isBlank()) {
            val clip = WindowsMedia.readClipboardText().orEmpty()
            if (ProjectShare.extractTokenFromText(clip) != null) {
                val parsed = ProjectShare.decodeFromTextOrJson(clip)
                parsed.onSuccess { b ->
                    bundle = b
                    newTitle = b.project.title
                    clipboardDetected = true
                }
            }
        }
    }

    val currentBundle = bundle
    val summary = remember(currentBundle) { currentBundle?.let(ProjectShare::inspect) }

    Dialog(
        onDismissRequest = { if (!importing) onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(DesignTokens.panel),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 6.dp,
            modifier = Modifier.widthIn(max = 580.dp).fillMaxWidth().padding(horizontal = 16.dp),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("导入项目分享", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { if (!importing) onClose() }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.Close, "关闭", Modifier.size(17.dp))
                    }
                }

                if (currentBundle == null || summary == null) {
                    Text(
                        "选择 `.${ProjectShare.FILE_EXTENSION}` 分享文件，或粘贴对方发来的分享口令（`yiqi://project/v1/...`）。也可以直接把文件拖进项目页面。",
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = rawInput,
                        onValueChange = { rawInput = it; errorMsg = "" },
                        placeholder = { Text("粘贴分享口令或 JSON 内容") },
                        minLines = 3,
                        maxLines = 5,
                        shape = RoundedCornerShape(DesignTokens.card),
                        modifier = Modifier.fillMaxWidth().trackTextFocus(),
                    )
                    if (errorMsg.isNotBlank()) {
                        Text(errorMsg, fontSize = 12.sp, color = Pal.dangerColor(dark))
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedButton(
                            onClick = {
                                val files = WindowsMedia.pickOpenFiles(
                                    title = "选择项目分享文件",
                                    extensions = listOf(ProjectShare.FILE_EXTENSION, "json"),
                                    multiSelect = false,
                                )
                                val file = files.firstOrNull() ?: return@OutlinedButton
                                scope.launch(Dispatchers.Swing) {
                                    val decoded = withContext(Dispatchers.IO) {
                                        runCatching {
                                            if (file.length() > ProjectShare.MAX_JSON_BYTES) {
                                                error("分享文件过大（超过 2 MB 上限）")
                                            }
                                            ProjectShare.decodeFromTextOrJson(file.readText(Charsets.UTF_8)).getOrThrow()
                                        }
                                    }
                                    decoded.onSuccess { b ->
                                        bundle = b
                                        newTitle = b.project.title
                                        errorMsg = ""
                                    }.onFailure { err ->
                                        errorMsg = err.message ?: "无法解析该分享文件"
                                    }
                                }
                            },
                            shape = RoundedCornerShape(Pal.radiusCapsule),
                        ) { Text("选择分享文件", fontSize = 12.5.sp) }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onClose) { Text("取消") }
                        Button(
                            enabled = rawInput.isNotBlank(),
                            onClick = {
                                ProjectShare.decodeFromTextOrJson(rawInput)
                                    .onSuccess { b ->
                                        bundle = b
                                        newTitle = b.project.title
                                        errorMsg = ""
                                    }
                                    .onFailure { err ->
                                        errorMsg = err.message ?: "未识别到有效的分享内容"
                                    }
                            },
                            shape = RoundedCornerShape(Pal.radiusCapsule),
                        ) { Text("解析预览", fontSize = 12.5.sp) }
                    }
                } else {
                    if (clipboardDetected) {
                        Text("已自动从剪贴板识别到项目分享口令", fontSize = 12.sp, color = Pal.successColor(dark))
                    }
                    Text(
                        "${summary.taskCount} 主任务 · ${summary.subtaskCount} 子任务 · " +
                            "已排期 ${summary.scheduledTaskCount} · 待排期 ${summary.unscheduledTaskCount}" +
                            if (summary.hasReminders) " · 含提醒" else "",
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Surface(
                        shape = RoundedCornerShape(DesignTokens.card),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 200.dp),
                    ) {
                        SharedBundleTreePreview(bundle = currentBundle, dark = dark)
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ShareOptionChip("新建为项目", createNewProject, dark) { createNewProject = true }
                        ShareOptionChip("追加到已有项目", !createNewProject && activeProjects.isNotEmpty(), dark) {
                            if (activeProjects.isNotEmpty()) {
                                createNewProject = false
                                if (targetExistingId == null) targetExistingId = activeProjects.first().summary.project._id
                            }
                        }
                    }

                    if (createNewProject) {
                        OutlinedTextField(
                            value = newTitle,
                            onValueChange = { newTitle = it },
                            singleLine = true,
                            label = { Text("新项目名称") },
                            shape = RoundedCornerShape(DesignTokens.card),
                            modifier = Modifier.fillMaxWidth().trackTextFocus(),
                        )
                    } else if (activeProjects.isNotEmpty()) {
                        val chosen = activeProjects.firstOrNull { it.summary.project._id == targetExistingId }
                            ?: activeProjects.first()
                        Box {
                            OutlinedButton(
                                onClick = { projectMenuOpen = true },
                                shape = RoundedCornerShape(DesignTokens.card),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(chosen.summary.project.title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            DropdownMenu(expanded = projectMenuOpen, onDismissRequest = { projectMenuOpen = false }) {
                                activeProjects.forEach { p ->
                                    DropdownMenuItem(
                                        text = { Text(p.summary.project.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        onClick = {
                                            targetExistingId = p.summary.project._id
                                            projectMenuOpen = false
                                        },
                                    )
                                }
                            }
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ShareOptionChip(
                            "保留原排期",
                            dateStrategy == ProjectShare.ImportDateStrategy.KEEP_ORIGINAL,
                            dark,
                        ) { dateStrategy = ProjectShare.ImportDateStrategy.KEEP_ORIGINAL }
                        ShareOptionChip(
                            "顺延至今日起算",
                            dateStrategy == ProjectShare.ImportDateStrategy.SHIFT_TO_BASE_DATE,
                            dark,
                        ) { dateStrategy = ProjectShare.ImportDateStrategy.SHIFT_TO_BASE_DATE }
                        ShareOptionChip(
                            "全部待排期",
                            dateStrategy == ProjectShare.ImportDateStrategy.CLEAR_TO_UNSCHEDULED,
                            dark,
                        ) { dateStrategy = ProjectShare.ImportDateStrategy.CLEAR_TO_UNSCHEDULED }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { resetCompletion = !resetCompletion },
                        ) {
                            Checkbox(checked = resetCompletion, onCheckedChange = { resetCompletion = it })
                            Text("重置为未完成", fontSize = 12.5.sp)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { copyReminders = !copyReminders },
                        ) {
                            Checkbox(checked = copyReminders, onCheckedChange = { copyReminders = it })
                            Text("复制提醒", fontSize = 12.5.sp)
                        }
                    }

                    if (errorMsg.isNotBlank()) {
                        Text(errorMsg, fontSize = 12.sp, color = Pal.dangerColor(dark))
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        TextButton(
                            enabled = !importing,
                            onClick = { bundle = null; clipboardDetected = false; errorMsg = "" },
                        ) { Text("重新选择") }
                        Spacer(Modifier.weight(1f))
                        TextButton(enabled = !importing, onClick = onClose) { Text("取消") }
                        Spacer(Modifier.width(8.dp))
                        val canImport = !importing && (if (createNewProject) newTitle.isNotBlank() else targetExistingId != null)
                        Button(
                            enabled = canImport,
                            onClick = {
                                importing = true
                                val target = if (createNewProject) {
                                    ProjectShare.ImportTarget.NewProject(
                                        title = newTitle.trim(),
                                        description = currentBundle.project.description,
                                        color = currentBundle.project.color,
                                        icon = currentBundle.project.icon,
                                    )
                                } else {
                                    ProjectShare.ImportTarget.ExistingProject(targetExistingId!!)
                                }
                                val displayTargetName = if (createNewProject) {
                                    newTitle.trim()
                                } else {
                                    activeProjects.firstOrNull { it.summary.project._id == targetExistingId }?.summary?.project?.title.orEmpty()
                                }
                                val opts = ProjectShare.ImportOptions(
                                    target = target,
                                    dateStrategy = dateStrategy,
                                    baseDate = local(System.currentTimeMillis()).date,
                                    resetCompletion = resetCompletion,
                                    copyReminders = copyReminders,
                                )
                                scope.launch(Dispatchers.Swing) {
                                    val res = withContext(Dispatchers.IO) {
                                        runCatching {
                                            ProjectShare.importIntoDb(db, currentBundle, opts, desktopZone, System.currentTimeMillis())
                                        }.getOrNull()
                                    }
                                    importing = false
                                    if (res != null) {
                                        DesktopApp.bump()
                                        onImported(res, displayTargetName)
                                        onClose()
                                    } else {
                                        errorMsg = "导入失败：目标项目不存在或数据无效"
                                    }
                                }
                            },
                            shape = RoundedCornerShape(Pal.radiusCapsule),
                        ) {
                            Icon(Icons.Filled.Check, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (importing) "导入中…" else "确认导入", fontSize = 12.5.sp)
                        }
                    }
                }
            }
        }
    }
}
