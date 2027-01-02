package io.github.wufei.yiqi.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.ProjectShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun copyAndroidText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun readAndroidClipboardText(context: Context): String {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
    val item = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return ""
    return item.coerceToText(context)?.toString().orEmpty()
}

private fun shareProjectFile(
    context: Context,
    title: String,
    json: String,
) {
    val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
    val outFile = File(exportDir, ProjectShare.suggestedFileName(title))
    outFile.writeText(json, Charsets.UTF_8)
    val uri = FileProvider.getUriForFile(context, "io.github.wufei.yiqi.fileprovider", outFile)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/octet-stream"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TITLE, title)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "分享项目：$title"))
}

private fun flattenAndroidPreviewSubtasks(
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
private fun AndroidShareTreePreview(
    bundle: ProjectShare.ProjectShareBundle,
    dark: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (bundle.tasks.isEmpty()) {
            Text("（无任务）", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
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
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            textDecoration = if (task.done) TextDecoration.LineThrough else null,
                            color = if (task.done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val schedule = task.dueMillis?.let { Ui.dueTag(it) }
                            ?: task.dayOffset?.let { off -> if (off >= 0) "D+$off" else "D$off" }
                            ?: "待排期"
                        Spacer(Modifier.width(6.dp))
                        Text(schedule, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    val subs = remember(task.subtasks) { flattenAndroidPreviewSubtasks(task.subtasks) }
                    subs.forEach { (sub, depth) ->
                        val indent = (14 + (depth - 1).coerceAtMost(4) * 14).dp
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = indent),
                        ) {
                            Text(if (sub.done) "☑" else "☐", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.width(5.dp))
                            Text(
                                sub.title,
                                fontSize = 12.5.sp,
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

/** Android 项目 / 任务子树导出分享面板：发送 `.yiqi-project` 文件、复制口令或复制 Markdown。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ProjectShareExportSheet(
    projectId: Long,
    projectTitle: String,
    singleTaskId: Long? = null,
    singleTaskTitle: String? = null,
    dark: Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.app
    var dateMode by remember(projectId, singleTaskId) { mutableStateOf(ProjectShare.ExportDateMode.KEEP_ABSOLUTE) }
    var resetCompletion by remember(projectId, singleTaskId) { mutableStateOf(true) }
    var includeNotes by remember(projectId, singleTaskId) { mutableStateOf(true) }
    var includeReminders by remember(projectId, singleTaskId) { mutableStateOf(true) }
    var showMarkdown by remember { mutableStateOf(false) }

    val bundle = remember(projectId, singleTaskId, dateMode, resetCompletion, includeNotes, includeReminders) {
        ProjectShare.exportFromDb(
            db = app.db,
            projectId = projectId,
            options = ProjectShare.ExportOptions(
                taskIds = singleTaskId?.let(::setOf),
                dateMode = dateMode,
                resetCompletion = resetCompletion,
                includeNotes = includeNotes,
                includeReminders = includeReminders,
            ),
            zone = Ui.zone,
            nowMillis = System.currentTimeMillis(),
        )
    }
    val summary = remember(bundle) { bundle?.let(ProjectShare::inspect) }
    val tokenResult = remember(bundle) { bundle?.let(ProjectShare::encodeToken) }
    val markdown = remember(bundle) { bundle?.let { ProjectShare.renderMarkdown(it, Ui.zone) }.orEmpty() }
    val displayTitle = singleTaskTitle?.takeIf { it.isNotBlank() } ?: projectTitle

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { ToySheetDragHandle() },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EditorHeading(if (singleTaskId != null) "分享任务子树" else "分享项目")
            if (bundle == null || summary == null) {
                Text("无法导出：项目不存在或任务为私密/已删除。", color = MaterialTheme.colorScheme.error, fontSize = 13.5.sp)
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("关闭") }
            } else {
                Text(
                    "「$displayTitle」· ${summary.taskCount} 主任务 · ${summary.subtaskCount} 子任务 · " +
                        "已排期 ${summary.scheduledTaskCount}" +
                        if (summary.hasReminders) " · 含提醒" else "",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ToyChoicePill("保留原排期", dateMode == ProjectShare.ExportDateMode.KEEP_ABSOLUTE, {
                        dateMode = ProjectShare.ExportDateMode.KEEP_ABSOLUTE
                    }, Toy.macaronBlue, Toy.macaronBlueDeep)
                    ToyChoicePill("转为待排期", dateMode == ProjectShare.ExportDateMode.UNSCHEDULED, {
                        dateMode = ProjectShare.ExportDateMode.UNSCHEDULED
                    }, Toy.macaronBlue, Toy.macaronBlueDeep)
                    ToyChoicePill("重置未完成", resetCompletion, { resetCompletion = true }, Toy.macaronMint, Toy.macaronMintDeep)
                    ToyChoicePill("保留状态", !resetCompletion, { resetCompletion = false }, Toy.macaronMint, Toy.macaronMintDeep)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { includeNotes = !includeNotes }) {
                        Checkbox(checked = includeNotes, onCheckedChange = { includeNotes = it })
                        Text("包含备注", fontSize = 13.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { includeReminders = !includeReminders }) {
                        Checkbox(checked = includeReminders, onCheckedChange = { includeReminders = it })
                        Text("包含提醒", fontSize = 13.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ToyChoicePill("任务树", !showMarkdown, { showMarkdown = false }, Toy.macaronBlue, Toy.macaronBlueDeep)
                    ToyChoicePill("Markdown", showMarkdown, { showMarkdown = true }, Toy.macaronBlue, Toy.macaronBlueDeep)
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = Pal.softCardBorder(MaterialTheme.colorScheme),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 210.dp),
                ) {
                    if (!showMarkdown) {
                        AndroidShareTreePreview(bundle, dark)
                    } else {
                        Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
                            Text(markdown, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                if (tokenResult is ProjectShare.TokenEncodeResult.TooLarge) {
                    Text(
                        "结构较大，请使用「发送分享文件」。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(onClick = {
                        copyAndroidText(context, "意栖项目 Markdown", markdown)
                        Toast.makeText(context, "已复制 Markdown 清单", Toast.LENGTH_SHORT).show()
                    }) { Text("复制 MD") }
                    OutlinedButton(
                        enabled = tokenResult is ProjectShare.TokenEncodeResult.Success,
                        onClick = {
                            val token = (tokenResult as? ProjectShare.TokenEncodeResult.Success)?.token ?: return@OutlinedButton
                            copyAndroidText(context, "意栖项目分享口令", token)
                            Toast.makeText(context, "已复制分享口令", Toast.LENGTH_SHORT).show()
                        },
                    ) { Text("复制口令") }
                    Button(onClick = {
                        runCatching {
                            shareProjectFile(context, displayTitle, ProjectShare.encodeJson(bundle))
                            onDismiss()
                        }.onFailure {
                            Toast.makeText(context, "分享失败：${it.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("发送文件") }
                }
            }
        }
    }
}

/** Android 手动导入入口：自动探测剪贴板口令或通过 SAF 选择 `.yiqi-project` 文件。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProjectManualImportSheet(
    onBundleReady: (ProjectShare.ProjectShareBundle) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rawText by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val clip = readAndroidClipboardText(context)
        if (ProjectShare.extractTokenFromText(clip) != null) {
            rawText = clip
        }
    }

    val openFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) { ShareIntake.readProjectShareFile(context, uri) }
                res.onSuccess { b ->
                    onDismiss()
                    onBundleReady(b)
                }.onFailure { err ->
                    errorMsg = err.message ?: "不支持的文件格式"
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { ToySheetDragHandle() },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EditorHeading("导入项目分享")
            Text(
                "粘贴分享口令（yiqi://project/v1/...），或选择收到的 .yiqi-project 文件。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextField(
                value = rawText,
                onValueChange = { rawText = it; errorMsg = "" },
                placeholder = { Text("粘贴分享口令或 JSON 内容", fontSize = 13.5.sp) },
                minLines = 3,
                maxLines = 5,
                shape = RoundedCornerShape(16.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            if (errorMsg.isNotBlank()) {
                Text(errorMsg, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.error)
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { openFileLauncher.launch(arrayOf("*/*")) }) {
                    Text("选择文件")
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("取消") }
                Spacer(Modifier.width(6.dp))
                Button(
                    enabled = rawText.isNotBlank(),
                    onClick = {
                        ProjectShare.decodeFromTextOrJson(rawText)
                            .onSuccess { b ->
                                onDismiss()
                                onBundleReady(b)
                            }
                            .onFailure { err ->
                                errorMsg = err.message ?: "未识别到有效的分享内容"
                            }
                    },
                ) { Text("解析预览") }
            }
        }
    }
}

/** Android 导入预览与确认面板（外部 ShareIntake 与手动导入共用）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProjectImportPreviewSheet(
    bundle: ProjectShare.ProjectShareBundle,
    dark: Boolean,
    onImported: (ProjectShare.ImportResult) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    val summary = remember(bundle) { ProjectShare.inspect(bundle) }
    val activeProjects = remember(bundle) {
        ProjectMath.sortProjects(
            app.db.yiqi.projectsQueries.selectAliveProjects().executeAsList()
                .filter { it.status == ProjectMath.ProjectStatus.ACTIVE },
        )
    }

    var createNew by remember { mutableStateOf(true) }
    var newTitle by remember(bundle) { mutableStateOf(bundle.project.title) }
    var targetProjectId by remember(activeProjects) { mutableStateOf(activeProjects.firstOrNull()?._id) }
    var projectMenuOpen by remember { mutableStateOf(false) }
    var dateStrategy by remember { mutableStateOf(ProjectShare.ImportDateStrategy.KEEP_ORIGINAL) }
    var resetCompletion by remember { mutableStateOf(false) }
    var copyReminders by remember { mutableStateOf(true) }
    var importing by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = { if (!importing) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { ToySheetDragHandle() },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EditorHeading("确认导入项目")
            Text(
                "${summary.taskCount} 主任务 · ${summary.subtaskCount} 子任务 · " +
                    "已排期 ${summary.scheduledTaskCount} · 待排期 ${summary.unscheduledTaskCount}",
                fontSize = 12.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = Pal.softCardBorder(MaterialTheme.colorScheme),
                modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp, max = 180.dp),
            ) {
                AndroidShareTreePreview(bundle, dark)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ToyChoicePill("新建为项目", createNew, { createNew = true }, Toy.macaronBlue, Toy.macaronBlueDeep)
                if (activeProjects.isNotEmpty()) {
                    ToyChoicePill("追加到已有项目", !createNew, { createNew = false }, Toy.macaronBlue, Toy.macaronBlueDeep)
                }
            }
            if (createNew) {
                TextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    placeholder = { Text("项目名称") },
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
            } else if (activeProjects.isNotEmpty()) {
                val chosen = activeProjects.firstOrNull { it._id == targetProjectId } ?: activeProjects.first()
                Box {
                    OutlinedButton(onClick = { projectMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(chosen.title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    DropdownMenu(expanded = projectMenuOpen, onDismissRequest = { projectMenuOpen = false }) {
                        activeProjects.forEach { p ->
                            DropdownMenuItem(
                                text = { Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                onClick = { targetProjectId = p._id; projectMenuOpen = false },
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ToyChoicePill("保留原排期", dateStrategy == ProjectShare.ImportDateStrategy.KEEP_ORIGINAL, {
                    dateStrategy = ProjectShare.ImportDateStrategy.KEEP_ORIGINAL
                }, Toy.macaronMint, Toy.macaronMintDeep)
                ToyChoicePill("顺延至今日", dateStrategy == ProjectShare.ImportDateStrategy.SHIFT_TO_BASE_DATE, {
                    dateStrategy = ProjectShare.ImportDateStrategy.SHIFT_TO_BASE_DATE
                }, Toy.macaronMint, Toy.macaronMintDeep)
                ToyChoicePill("全部待排期", dateStrategy == ProjectShare.ImportDateStrategy.CLEAR_TO_UNSCHEDULED, {
                    dateStrategy = ProjectShare.ImportDateStrategy.CLEAR_TO_UNSCHEDULED
                }, Toy.macaronMint, Toy.macaronMintDeep)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { resetCompletion = !resetCompletion }) {
                    Checkbox(checked = resetCompletion, onCheckedChange = { resetCompletion = it })
                    Text("重置未完成", fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { copyReminders = !copyReminders }) {
                    Checkbox(checked = copyReminders, onCheckedChange = { copyReminders = it })
                    Text("复制提醒", fontSize = 13.sp)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.weight(1f))
                TextButton(enabled = !importing, onClick = onDismiss) { Text("取消") }
                Spacer(Modifier.width(8.dp))
                val canImport = !importing && (if (createNew) newTitle.isNotBlank() else targetProjectId != null)
                Button(
                    enabled = canImport,
                    onClick = {
                        importing = true
                        val target = if (createNew) {
                            ProjectShare.ImportTarget.NewProject(
                                title = newTitle.trim(),
                                description = bundle.project.description,
                                color = bundle.project.color,
                                icon = bundle.project.icon,
                            )
                        } else {
                            ProjectShare.ImportTarget.ExistingProject(targetProjectId!!)
                        }
                        val opts = ProjectShare.ImportOptions(
                            target = target,
                            dateStrategy = dateStrategy,
                            baseDate = Ui.local(System.currentTimeMillis()).date,
                            resetCompletion = resetCompletion,
                            copyReminders = copyReminders,
                        )
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching {
                                    ProjectShare.importIntoDb(app.db, bundle, opts, Ui.zone, System.currentTimeMillis())
                                }.getOrNull()
                            }
                            importing = false
                            if (res != null) {
                                if (res.importedReminders > 0) Reminders.rescheduleAll(app)
                                Toast.makeText(
                                    context,
                                    "已导入 ${res.importedTasks} 条主任务、${res.importedSubtasks} 条子任务",
                                    Toast.LENGTH_SHORT,
                                ).show()
                                onImported(res)
                            } else {
                                Toast.makeText(context, "导入失败", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                ) {
                    Icon(Icons.Filled.Check, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (importing) "导入中…" else "确认导入")
                }
            }
        }
    }
}
