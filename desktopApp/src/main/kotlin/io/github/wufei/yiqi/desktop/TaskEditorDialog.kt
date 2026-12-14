@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.notes.IdeaActions
import kotlinx.coroutines.delay
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import java.util.UUID
import kotlin.time.ExperimentalTime
import kotlin.time.Instant


private data class SubDraft(
    val key: String = UUID.randomUUID().toString(),
    val existingId: Long? = null,
    val parentKey: String? = null,
    val title: String,
    val done: Boolean = false,
    val priority: Long = 0L,
)

private fun orderedDraftTree(subs: List<SubDraft>): List<Pair<SubDraft, Int>> {
    if (subs.isEmpty()) return emptyList()
    val keys = subs.mapTo(HashSet()) { it.key }
    val byParent = subs.groupBy { s -> s.parentKey?.takeIf { it in keys && it != s.key } }
    val out = ArrayList<Pair<SubDraft, Int>>(subs.size)
    val visited = HashSet<String>()
    fun walk(parentKey: String?, depth: Int) {
        for (s in byParent[parentKey].orEmpty()) {
            if (!visited.add(s.key)) continue
            out += s to depth
            walk(s.key, depth + 1)
        }
    }
    walk(null, 0)
    // 防环兜底：若有孤立环节点未被访问，平铺追加
    for (s in subs) {
        if (visited.add(s.key)) out += s to 0
    }
    return out
}

private fun collectDraftSubtreeKeys(subs: List<SubDraft>, rootKey: String): Set<String> {
    val byParent = subs.groupBy { it.parentKey }
    val result = HashSet<String>()
    val queue = ArrayDeque<String>()
    queue.add(rootKey)
    result.add(rootKey)
    while (queue.isNotEmpty()) {
        val cur = queue.removeFirst()
        for (child in byParent[cur].orEmpty()) {
            if (result.add(child.key)) queue.add(child.key)
        }
    }
    return result
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorDialog(
    taskId: Long?,
    prefillDue: Long?,
    prefillTitle: String? = null,
    prefillNote: String? = null,
    prefillPriority: Long? = null,
    prefillEnd: Long? = null,
    prefillProjectId: Long? = null,
    focusSubtaskInput: Boolean = false,
    sourceIdeaId: Long? = null,
    allowDropAttachments: Boolean = true,
    drawer: Boolean = false,
    drawerWidth: Dp = 420.dp,
    drawerOverlay: Boolean = false,
    dismissSignal: Int = 0,
    onDirtyChange: (Boolean) -> Unit = {},
    onSaved: (() -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
    onSubtaskPromoted: (ProjectActions.PromotedSubtaskSnapshot, String) -> Unit = { _, _ -> },
    onClose: () -> Unit,
) {
    val db = DesktopApp.db
    val existing = remember(taskId) { taskId?.let { db.yiqi.tasksQueries.selectTaskById(it).executeAsOneOrNull() } }
    val initialSubs = remember(existing) {
        existing?.let {
            val raw = db.yiqi.subsQueries.selectForTask(it._id).executeAsList()
            val aliveIds = raw.mapTo(HashSet()) { s -> s._id }
            raw.map { s ->
                SubDraft(
                    key = "sub-${s._id}",
                    existingId = s._id,
                    parentKey = s.parent_id?.takeIf { pid -> pid in aliveIds }?.let { pid -> "sub-$pid" },
                    title = s.title,
                    done = s.done != 0L,
                    priority = Pal.normalizePriority(s.priority),
                )
            }
        } ?: emptyList()
    }
    val initialTitle = remember(existing, prefillTitle) { existing?.title ?: prefillTitle ?: "" }
    val initialNote = remember(existing, prefillNote) { existing?.note ?: prefillNote ?: "" }
    // 项目主任务允许 due = null（待排期）；普通待办维持 due 必填（默认今天时间）
    val initialProjectId = remember(existing, prefillProjectId) { existing?.project_id ?: prefillProjectId }
    val initialDue = remember(existing, prefillDue, initialProjectId) {
        existing?.due ?: prefillDue ?: if (initialProjectId == null) TaskTime.defaultTodayDueMillis(System.currentTimeMillis(), desktopZone) else null
    }
    val initialEnd = remember(existing, prefillEnd) {
        existing?.end?.takeIf { it > 0L } ?: prefillEnd?.takeIf { it > 0L }
    }
    val initialPriority = remember(existing, prefillPriority) { existing?.priority ?: prefillPriority ?: 0L }

    var title by remember(existing, prefillTitle) { mutableStateOf(initialTitle) }
    var note by remember(existing, prefillNote) { mutableStateOf(initialNote) }
    var subs by remember(existing) { mutableStateOf(initialSubs) }
    var baselineSubs by remember(existing) { mutableStateOf(initialSubs) }
    var newSubText by remember(existing) { mutableStateOf(TextFieldValue("")) }
    var addingChildParentKey by remember(existing) { mutableStateOf<String?>(null) }
    var childSubText by remember(existing) { mutableStateOf(TextFieldValue("")) }
    var due by remember(existing, prefillDue, initialProjectId) { mutableStateOf(initialDue) }
    var end by remember(existing, prefillEnd) { mutableStateOf(initialEnd) }
    var priority by remember(existing, prefillPriority) { mutableStateOf(initialPriority) }
    val childSubThrottle = remember { SubmitThrottle() }
    val newSubThrottle = remember { SubmitThrottle() }
    var projectId by remember(existing, prefillProjectId) { mutableStateOf(initialProjectId) }
    var selectedListId by remember(existing) { mutableStateOf(existing?.list_id) }
    val taskLists = remember {
        db.yiqi.listsQueries.selectAllLists().executeAsList()
            .filter { it.deleted == 0L && it.default_kind != 2L }
    }
    var showListMenu by remember { mutableStateOf(false) }
    var showProjectMenu by remember { mutableStateOf(false) }
    var showNewProjectDialog by remember { mutableStateOf(false) }
    var orphanDateWarning by remember { mutableStateOf(false) }
    var highlightDateRow by remember { mutableStateOf(false) }
    var projectOptions by remember(existing) {
        mutableStateOf(db.yiqi.projectsQueries.selectAliveProjects().executeAsList())
    }
    var promotingSub by remember { mutableStateOf<io.github.wufei.yiqi.db.Subs?>(null) }
    var promoteNotice by remember { mutableStateOf<String?>(null) }
    var datePick by remember { mutableStateOf(false) }
    var timePick by remember { mutableStateOf(false) }
    var endPick by remember { mutableStateOf(false) }
    var showPriority by remember { mutableStateOf(false) }
    var showReminders by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    val titleFocus = remember { FocusRequester() }
    val dialogScroll = rememberScrollState()
    val originalReminders = remember(existing) {
        existing?.let { Reminds.load(db, it._id) } ?: listOf(0)
    }
    var reminders by remember(existing) { mutableStateOf(originalReminders) }

    val hasChanges = title != initialTitle ||
        note != initialNote ||
        due != initialDue ||
        end != initialEnd ||
        priority != initialPriority ||
        projectId != initialProjectId ||
        selectedListId != existing?.list_id ||
        reminders != originalReminders ||
        newSubText.text.isNotBlank() ||
        subs.map { listOf(it.key, it.parentKey, it.title, it.done, it.priority) } !=
        baselineSubs.map { listOf(it.key, it.parentKey, it.title, it.done, it.priority) }

    LaunchedEffect(hasChanges) { onDirtyChange(hasChanges) }
    DisposableEffect(Unit) {
        onDispose { onDirtyChange(false) }
    }
    LaunchedEffect(Unit) {
        delay(50)
        runCatching { titleFocus.requestFocus() }
    }

    val nowLocal = remember { local(System.currentTimeMillis()) }
    val todayDate = nowLocal.date
    val tomorrowDate = remember(todayDate) { todayDate.plus(DatePeriod(days = 1)) }
    val weekendDate = remember(todayDate) {
        when (todayDate.dayOfWeek) {
            DayOfWeek.SATURDAY -> todayDate.plus(DatePeriod(days = 1))
            DayOfWeek.SUNDAY -> todayDate.plus(DatePeriod(days = 6))
            else -> todayDate.plus(DatePeriod(days = DayOfWeek.SATURDAY.ordinal - todayDate.dayOfWeek.ordinal))
        }
    }

    fun applyQuickDate(target: LocalDate, isTodayChip: Boolean) {
        val oldDue = due
        if (oldDue != null) {
            val pair = TaskTime.shiftToDate(oldDue, end, target, desktopZone)
            due = pair.due
            end = pair.end
        } else {
            due = if (isTodayChip) {
                TaskTime.defaultTodayDueMillis(System.currentTimeMillis(), desktopZone)
            } else {
                TaskTime.defaultDateDueMillis(target, desktopZone)
            }
            end = null
        }
        orphanDateWarning = false
        highlightDateRow = false
    }

    fun promoteDraftSub(sub: SubDraft) {
        if (hasChanges) {
            promoteNotice = "请先保存当前修改后再提升子任务"
            return
        }
        val sid = sub.existingId ?: return
        val row = db.yiqi.subsQueries.selectSubById(sid).executeAsOneOrNull() ?: return
        promotingSub = row
    }

    fun appendNewSub() {
        val clean = newSubText.text.trim()
        if (clean.isNotEmpty()) {
            subs = subs + SubDraft(title = clean, done = false)
            newSubText = TextFieldValue("")
        }
    }

    fun toggleDraftSubCascade(targetKey: String, checked: Boolean) {
        val subtree = collectDraftSubtreeKeys(subs, targetKey)
        val byKey = subs.associateBy { it.key }
        val ancestorsToUncheck = HashSet<String>()
        if (!checked) {
            var pKey = byKey[targetKey]?.parentKey
            val visited = HashSet<String>().apply { add(targetKey) }
            while (pKey != null && visited.add(pKey)) {
                ancestorsToUncheck += pKey
                pKey = byKey[pKey]?.parentKey
            }
        }
        subs = subs.map { s ->
            when {
                s.key in subtree -> s.copy(done = checked)
                s.key in ancestorsToUncheck -> s.copy(done = false)
                else -> s
            }
        }
    }

    val doSave = {
        if (title.isNotBlank()) {
            val finalSubs = buildList {
                addAll(subs.filter { it.title.isNotBlank() })
                val pending = newSubText.text.trim()
                if (pending.isNotEmpty()) add(SubDraft(title = pending, done = false))
            }
            // 待排期主任务（due = null）不写提醒与结束时间
            val effectiveDue = due ?: if (projectId == null) {
                TaskTime.defaultTodayDueMillis(System.currentTimeMillis(), desktopZone)
            } else null
            val effectiveEnd = if (effectiveDue == null) null else end?.takeIf { it > effectiveDue }
            val effectiveReminders = if (effectiveDue == null) emptyList() else reminders
            saveTask(
                existing, title.trim(), note.trimEnd(), priority, effectiveDue, effectiveEnd,
                selectedListId, projectId, effectiveReminders, originalReminders, finalSubs, sourceIdeaId, allowDropAttachments,
            )
            onSaved?.invoke()
            DesktopApp.bump()
            onClose()
        }
    }

    val requestClose = {
        if (hasChanges) confirmExit = true else {
            onCancel?.invoke()
            onClose()
        }
    }

    // 覆盖式抽屉点击遮罩：走同一关闭/草稿保护确认路径
    var handledDismissSignal by remember { mutableIntStateOf(dismissSignal) }
    LaunchedEffect(dismissSignal) {
        if (dismissSignal != handledDismissSignal) {
            handledDismissSignal = dismissSignal
            if (dismissSignal > 0) requestClose()
        }
    }

    @Composable
    fun Panel(surfaceModifier: Modifier, columnModifier: Modifier, shadowElevation: Dp = 0.dp) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = Pal.softCardBorder(MaterialTheme.colorScheme),
            tonalElevation = 6.dp,
            shadowElevation = shadowElevation,
            modifier = surfaceModifier.onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) {
                    when {
                        ev.isCtrlPressed && ev.key == Key.Enter -> {
                            doSave()
                            true
                        }
                        ev.isCtrlPressed && ev.key == Key.S -> {
                            doSave()
                            true
                        }
                        ev.key == Key.Escape -> {
                            requestClose()
                            true
                        }
                        else -> false
                    }
                } else false
            },
        ) {
            Column(columnModifier) {
                Text(if (existing == null) "新建待办" else "编辑待办", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))

                Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().verticalScroll(dialogScroll).padding(end = 10.dp)) {
                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().focusRequester(titleFocus),
                            placeholder = { Text("待办内容（Enter 换行，Ctrl+Enter 保存）") },
                            minLines = 1,
                            maxLines = 4,
                        )
                        val firstLine = remember(title) { title.substringBefore('\n') }
                        val restLines = remember(title) {
                            val nl = title.indexOf('\n')
                            if (nl >= 0) title.substring(nl) else ""
                        }
                        val parsed = remember(firstLine, existing) {
                            if (existing == null && firstLine.isNotBlank()) QuickAdd.parse(firstLine, System.currentTimeMillis(), desktopZone) else null
                        }
                        if (parsed != null && (parsed.due > 0L || parsed.priority > 0) && parsed.title.isNotBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(top = 8.dp).fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f))
                                    .clickable {
                                        title = parsed.title + restLines
                                        if (parsed.due > 0L) due = parsed.due
                                        if (parsed.end > 0L) end = parsed.end else if (parsed.due > 0L) end = null
                                        if (parsed.priority > 0) priority = parsed.priority.toLong()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text("识别：${parsed.summary}（点击应用）", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                        }

                        // 备注输入（tasks.note）
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("备注（可选，支持多行说明）") },
                            minLines = 2,
                            maxLines = 5,
                        )

                        // 所属项目选择（2.4）：支持无项目 / 各存活项目 / 新建项目并关联
                        Spacer(Modifier.height(6.dp))
                        val currentProject = projectOptions.firstOrNull { it._id == projectId }
                        Box {
                            EditorRow(
                                label = "所属项目",
                                value = currentProject?.title ?: "无所属项目（普通待办）",
                            ) { showProjectMenu = true }
                            DropdownMenu(
                                expanded = showProjectMenu,
                                onDismissRequest = { showProjectMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("无所属项目（普通待办）") },
                                    onClick = {
                                        showProjectMenu = false
                                        projectId = null
                                        if (due == null) {
                                            due = TaskTime.defaultTodayDueMillis(System.currentTimeMillis(), desktopZone)
                                            orphanDateWarning = true
                                            highlightDateRow = true
                                        }
                                    },
                                )
                                projectOptions.sortedWith(
                                    compareByDescending<io.github.wufei.yiqi.db.Projects> { it.pin }
                                        .thenBy { it.sort },
                                ).forEach { p ->
                                    DropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Box(Modifier.size(9.dp).clip(CircleShape).background(projectTint(p, false)))
                                                Spacer(Modifier.width(7.dp))
                                                Text(p.title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                if (p.status != ProjectMath.ProjectStatus.ACTIVE) {
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(
                                                        if (p.status == ProjectMath.ProjectStatus.ARCHIVED) "已归档" else "已完成",
                                                        fontSize = 11.sp,
                                                        color = MaterialTheme.colorScheme.outline,
                                                    )
                                                }
                                            }
                                        },
                                        onClick = {
                                            showProjectMenu = false
                                            projectId = p._id
                                            orphanDateWarning = false
                                            highlightDateRow = false
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("+ 新建项目并关联", color = MaterialTheme.colorScheme.primary) },
                                    onClick = {
                                        showProjectMenu = false
                                        showNewProjectDialog = true
                                    },
                                )
                            }
                        }
                        if (orphanDateWarning) {
                            Spacer(Modifier.height(4.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Pal.priorityMid.copy(alpha = 0.14f))
                                    .border(1.dp, Pal.priorityMid.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    "普通待办必须设置日期，请确认或修改执行日期",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Pal.priorityMid,
                                )
                            }
                        }

                        // 子任务管理（subs）
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("子任务", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.outline)
                            if (subs.isNotEmpty()) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "${subs.count { it.done }}/${subs.size}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "子任务独立于项目，不会自动创建项目",
                                fontSize = 11.sp,
                                color = if (focusSubtaskInput) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.8f),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                            val orderedSubs = remember(subs) { orderedDraftTree(subs) }
                            orderedSubs.forEach { (sub, depth) ->
                                val subAccent = Pal.priorityRing(sub.priority, false)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(start = (depth.coerceAtMost(4) * 18).dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                        .padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                                ) {
                                    Checkbox(
                                        checked = sub.done,
                                        onCheckedChange = { checked -> toggleDraftSubCascade(sub.key, checked) },
                                        modifier = Modifier.size(30.dp),
                                    )
                                    OutlinedTextField(
                                        value = sub.title,
                                        onValueChange = { value ->
                                            subs = subs.map { if (it.key == sub.key) it.copy(title = value) else it }
                                        },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            fontSize = 13.5.sp,
                                            textDecoration = if (sub.done) TextDecoration.LineThrough else null,
                                            color = if (sub.done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                        ),
                                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                                    )
                                    DesktopTooltip("切换优先级（高/中/低）") {
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(subAccent.copy(alpha = 0.14f))
                                                .clickable {
                                                    val next = when (Pal.normalizePriority(sub.priority)) {
                                                        0L -> 2L
                                                        2L -> 3L
                                                        else -> 0L
                                                    }
                                                    subs = subs.map { if (it.key == sub.key) it.copy(priority = next) else it }
                                                }
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        ) {
                                            Text(Pal.priorityLabel(sub.priority), fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = subAccent)
                                        }
                                    }
                                    if (existing != null && sub.existingId != null) {
                                        DesktopTooltip("提升为独立待办") {
                                            IconButton(
                                                onClick = { promoteDraftSub(sub) },
                                                modifier = Modifier.size(24.dp),
                                            ) {
                                                Icon(Icons.Filled.Share, "提升为独立待办", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                            }
                                        }
                                    }
                                    DesktopTooltip("添加下级子任务") {
                                        IconButton(
                                            onClick = { addingChildParentKey = sub.key; childSubText = TextFieldValue("") },
                                            modifier = Modifier.size(24.dp),
                                        ) {
                                            Icon(Icons.Filled.Add, "添加下级", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                    DesktopTooltip("删除子任务（含下级）") {
                                        IconButton(
                                            onClick = {
                                                val removeKeys = collectDraftSubtreeKeys(subs, sub.key)
                                                subs = subs.filterNot { it.key in removeKeys }
                                                if (addingChildParentKey in removeKeys) addingChildParentKey = null
                                            },
                                            modifier = Modifier.size(24.dp),
                                        ) {
                                            Icon(Icons.Filled.Close, "删除子任务", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                                        }
                                    }
                                }
                                if (addingChildParentKey == sub.key) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth().padding(start = ((depth + 1).coerceAtMost(4) * 18).dp),
                                    ) {
                                        OutlinedTextField(
                                            value = childSubText,
                                            onValueChange = { childSubText = it },
                                            singleLine = true,
                                            shape = RoundedCornerShape(10.dp),
                                            placeholder = { Text("输入下级子任务（回车新增）", fontSize = 12.sp) },
                                            modifier = Modifier.weight(1f).onPreviewKeyEvent { ev ->
                                                if (ev.shouldCommitOnEnter(childSubText.composition)) {
                                                    val clean = childSubText.text.trim()
                                                    if (clean.isNotEmpty() && childSubThrottle.tryAcquire(clean, System.currentTimeMillis())) {
                                                        subs = subs + SubDraft(parentKey = sub.key, title = clean, done = false)
                                                    }
                                                    addingChildParentKey = null
                                                    childSubText = TextFieldValue("")
                                                    true
                                                } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                                                    addingChildParentKey = null
                                                    childSubText = TextFieldValue("")
                                                    true
                                                } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                                                    false
                                                } else false
                                            },
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        TextButton(onClick = {
                                            val clean = childSubText.text.trim()
                                            if (clean.isNotEmpty()) {
                                                subs = subs + SubDraft(parentKey = sub.key, title = clean, done = false)
                                            }
                                            addingChildParentKey = null
                                            childSubText = TextFieldValue("")
                                        }) { Text("添加") }
                                    }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = newSubText,
                                    onValueChange = { newSubText = it },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    placeholder = { Text("添加子任务（回车新增）", fontSize = 13.sp) },
                                    modifier = Modifier.weight(1f).onPreviewKeyEvent { ev ->
                                        if (ev.shouldCommitOnEnter(newSubText.composition)) {
                                            val clean = newSubText.text.trim()
                                            if (clean.isEmpty() || newSubThrottle.tryAcquire(clean, System.currentTimeMillis())) {
                                                appendNewSub()
                                            }
                                            true
                                        } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                                            false
                                        } else false
                                    },
                                )
                                Spacer(Modifier.width(6.dp))
                                TextButton(enabled = newSubText.text.isNotBlank(), onClick = { appendNewSub() }) { Text("添加") }
                            }
                        }

                        // 快捷日期胶囊：项目主任务可「暂不排期」（due = null 只出现在项目视图）
                        val selectedDate = due?.let { local(it).date }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            QuickDateChip(
                                label = "今天",
                                selected = selectedDate == todayDate,
                                onClick = { applyQuickDate(todayDate, isTodayChip = true) },
                            )
                            QuickDateChip(
                                label = "明天",
                                selected = selectedDate == tomorrowDate,
                                onClick = { applyQuickDate(tomorrowDate, isTodayChip = false) },
                            )
                            QuickDateChip(
                                label = "本周末",
                                selected = selectedDate == weekendDate,
                                onClick = { applyQuickDate(weekendDate, isTodayChip = false) },
                            )
                            if (projectId != null) {
                                QuickDateChip(
                                    label = "暂不排期",
                                    selected = due == null,
                                    onClick = {
                                        due = null
                                        end = null
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Box(
                            Modifier.fillMaxWidth().then(
                                if (highlightDateRow) {
                                    Modifier.clip(RoundedCornerShape(9.dp))
                                        .border(1.5.dp, Pal.priorityMid, RoundedCornerShape(9.dp))
                                } else Modifier,
                            ),
                        ) {
                            EditorRow(
                                label = "日期",
                                value = due?.let { dateHead(it) } ?: "暂不排期（项目内）",
                            ) {
                                if (due == null) {
                                    due = TaskTime.defaultTodayDueMillis(System.currentTimeMillis(), desktopZone)
                                } else {
                                    datePick = true
                                }
                            }
                        }
                        val currentDue = due
                        if (currentDue != null) {
                            EditorRow("开始时间", timeOf(currentDue)) { timePick = true }
                            EditorRow("结束时间", end?.let { timeOf(it) } ?: "（可选）") { endPick = true }
                        }
                        if (currentDue != null) {
                            val d = local(currentDue)
                            val dateStr = "${d.month.number}月${d.day}日 ${timeOf(currentDue)}"
                            val remindText = when {
                                reminders.isEmpty() -> "不提醒"
                                reminders.none { it > 0 } -> "将于 $dateStr 准时提醒"
                                else -> "将于 $dateStr 提醒（${Reminds.label(reminders)}）"
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .padding(top = 4.dp, bottom = 4.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                                    .clickable { showReminders = true }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Notifications,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    remindText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("修改", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                            }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .padding(top = 4.dp, bottom = 4.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    "待排期主任务不进入「今天 / 计划 / 日历」，也不触发提醒",
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                        Box {
                            EditorRow(
                                "清单",
                                taskLists.firstOrNull { it._id == selectedListId }?.name ?: "无清单",
                            ) { showListMenu = true }
                            DropdownMenu(
                                expanded = showListMenu,
                                onDismissRequest = { showListMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("无清单") },
                                    onClick = {
                                        selectedListId = null
                                        showListMenu = false
                                    },
                                )
                                taskLists.forEach { list ->
                                    DropdownMenuItem(
                                        text = { Text(list.name) },
                                        onClick = {
                                            selectedListId = list._id
                                            showListMenu = false
                                        },
                                    )
                                }
                            }
                        }
                        EditorRow("优先级", Pal.priorityLabel(priority)) { showPriority = true }
                    }
                    DesktopVerticalScrollbar(dialogScroll)
                }

                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (existing != null) {
                        TextButton(onClick = {
                            val now = System.currentTimeMillis()
                            db.yiqi.tasksQueries.softDeleteTask(now, now, existing._id)
                            DesktopApp.bump()
                            onClose()
                        }) {
                            Icon(Icons.Filled.Delete, null, tint = Pal.danger, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("删除", color = Pal.danger, maxLines = 1, softWrap = false)
                        }
                        if (existing.done == 0L) {
                            TextButton(onClick = {
                                val now = System.currentTimeMillis()
                                IdeaActions.returnTaskToIdea(db, existing._id, now)
                                DesktopApp.bump()
                                onClose()
                            }) {
                                Icon(IcIdea, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("退回想法", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = requestClose) { Text("取消", maxLines = 1, softWrap = false) }
                    Button(enabled = title.isNotBlank(), onClick = doSave) { Text("保存", maxLines = 1, softWrap = false) }
                }
            }
        }
    }

    if (drawer) {
        Box(
            modifier = Modifier.fillMaxHeight().fillMaxWidth(),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Panel(
                surfaceModifier = Modifier.fillMaxHeight().width(drawerWidth).padding(vertical = 10.dp),
                columnModifier = Modifier.fillMaxSize().padding(22.dp),
                shadowElevation = if (drawerOverlay) 16.dp else 6.dp,
            )
        }
    } else {
        Dialog(
            onDismissRequest = requestClose,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Panel(
                surfaceModifier = Modifier.padding(horizontal = 12.dp),
                columnModifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().heightIn(max = 760.dp).padding(22.dp),
            )
        }
    }

    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("有未保存的修改") },
            text = { Text("是否保存当前待办的改动？") },
            confirmButton = {
                TextButton(enabled = title.isNotBlank(), onClick = { confirmExit = false; doSave() }) { Text("保存") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { confirmExit = false }) { Text("继续编辑") }
                    TextButton(onClick = { confirmExit = false; onCancel?.invoke(); onClose() }) { Text("放弃", color = Pal.danger) }
                }
            },
        )
    }

    if (datePick) {
        val state = rememberDatePickerState(initialSelectedDateMillis = due ?: System.currentTimeMillis())
        DatePickerDialog(
            onDismissRequest = { datePick = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { picked ->
                        val d = Instant.fromEpochMilliseconds(picked).toLocalDateTime(TimeZone.UTC).date
                        val pair = TaskTime.shiftToDate(due, end, d, desktopZone)
                        due = pair.due
                        end = pair.end
                        orphanDateWarning = false
                        highlightDateRow = false
                    }
                    datePick = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { datePick = false }) { Text("取消") } },
        ) { DatePicker(state) }
    }
    if (timePick && due != null) {
        val base = local(due!!)
        val state = rememberTimePickerState(initialHour = base.hour, initialMinute = base.minute, is24Hour = true)
        var useDial by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { timePick = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("开始时间", modifier = Modifier.weight(1f))
                    TextButton(onClick = { useDial = !useDial }) {
                        Text(if (useDial) "键盘输入" else "表盘选择")
                    }
                }
            },
            text = { if (useDial) TimePicker(state) else TimeInput(state) },
            confirmButton = {
                TextButton(onClick = {
                    val d = local(due!!).date
                    val newDue = d.atTime(LocalTime(state.hour, state.minute)).toInstant(desktopZone).toEpochMilliseconds()
                    val pair = TaskTime.shiftStartKeepingDuration(due, end, newDue)
                    due = pair.due
                    end = pair.end
                    timePick = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { timePick = false }) { Text("取消") } },
        )
    }
    if (endPick && due != null) {
        val base = end?.let { local(it) } ?: local(due!!)
        val state = rememberTimePickerState(initialHour = base.hour, initialMinute = base.minute, is24Hour = true)
        var useDial by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { endPick = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("结束时间", modifier = Modifier.weight(1f))
                    TextButton(onClick = { useDial = !useDial }) {
                        Text(if (useDial) "键盘输入" else "表盘选择")
                    }
                }
            },
            text = { if (useDial) TimePicker(state) else TimeInput(state) },
            confirmButton = {
                TextButton(onClick = {
                    val day = local(due!!).date
                    val picked = day.atTime(LocalTime(state.hour, state.minute)).toInstant(desktopZone).toEpochMilliseconds()
                    if (picked > due!!) end = picked
                    endPick = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { end = null; endPick = false }) { Text("清除") } },
        )
    }
    if (showPriority) {
        val currentPriority = Pal.normalizePriority(priority)
        AlertDialog(
            onDismissRequest = { showPriority = false },
            title = { Text("优先级") },
            text = {
                Column {
                    listOf(3L to "高", 2L to "中", 0L to "低").forEach { (v, name) ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { priority = v; showPriority = false }) {
                            RadioButton(v == currentPriority, onClick = { priority = v; showPriority = false })
                            Box(Modifier.size(10.dp).background(Pal.priority(v), CircleShape))
                            Spacer(Modifier.width(8.dp))
                            Text(name)
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }
    if (showReminders) {
        val options = listOf(
            0 to "准点提醒",
            5 to "提前 5 分钟",
            15 to "提前 15 分钟",
            30 to "提前 30 分钟",
            60 to "提前 1 小时",
            1440 to "提前 1 天",
        )
        AlertDialog(
            onDismissRequest = { showReminders = false },
            title = { Text("提醒") },
            text = {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { reminders = emptyList() }
                            .padding(horizontal = 4.dp),
                    ) {
                        RadioButton(selected = reminders.isEmpty(), onClick = { reminders = emptyList() })
                        Spacer(Modifier.width(6.dp))
                        Text("不提醒", fontSize = 14.sp)
                    }
                    options.forEach { (minutes, label) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    reminders = if (minutes in reminders) {
                                        reminders - minutes
                                    } else {
                                        (reminders + minutes).distinct().sorted()
                                    }
                                }
                                .padding(horizontal = 4.dp),
                        ) {
                            Checkbox(checked = minutes in reminders, onCheckedChange = null)
                            Spacer(Modifier.width(6.dp))
                            Text(label, fontSize = 14.sp)
                        }
                    }
                    Text(
                        "可多选；到达设定时刻前按所选偏移推送提醒",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showReminders = false }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = {
                    reminders = originalReminders
                    showReminders = false
                }) { Text("重置") }
            },
        )
    }
    if (showNewProjectDialog) {
        ProjectEditorDialog(
            projectId = null,
            onSaved = { newId ->
                projectOptions = db.yiqi.projectsQueries.selectAliveProjects().executeAsList()
                projectId = newId
                orphanDateWarning = false
                highlightDateRow = false
                showNewProjectDialog = false
            },
            onClose = { showNewProjectDialog = false },
        )
    }
    promoteNotice?.let { notice ->
        AlertDialog(
            onDismissRequest = { promoteNotice = null },
            title = { Text("暂时无法提升子任务") },
            text = { Text(notice) },
            confirmButton = { TextButton(onClick = { promoteNotice = null }) { Text("知道了") } },
        )
    }
    promotingSub?.let { sub ->
        PromoteSubtaskDialog(
            sub = sub,
            parentTask = existing,
            onClose = { promotingSub = null },
            onPromoted = { snapshot ->
                val key = "sub-${sub._id}"
                val removedKeys = collectDraftSubtreeKeys(subs, key)
                val nextSubs = subs.filterNot { it.key in removedKeys }
                subs = nextSubs
                baselineSubs = baselineSubs.filterNot { it.key in removedKeys }
                promotingSub = null
                onSubtaskPromoted(snapshot, sub.title)
                DesktopApp.bump()
            },
        )
    }
}

private fun saveTask(
    existing: Tasks?,
    title: String,
    note: String,
    priority: Long,
    due: Long?,
    end: Long?,
    listId: Long?,
    projectId: Long?,
    reminders: List<Int>,
    originalReminders: List<Int>,
    subs: List<SubDraft>,
    sourceIdeaId: Long? = null,
    allowDropAttachments: Boolean = true,
) {
    val db = DesktopApp.db
    val now = System.currentTimeMillis()
    fun replaceSubs(taskId: Long) {
        val prevSubs = db.yiqi.subsQueries.selectForTask(taskId).executeAsList()
        val keptIds = subs.mapNotNullTo(HashSet()) { it.existingId }
        for (old in prevSubs) {
            if (old._id !in keptIds) {
                db.yiqi.subsQueries.softDeleteSub(now, now, old._id)
            }
        }
        val keyToDbId = HashMap<String, Long>()
        for (s in subs) {
            s.existingId?.let { keyToDbId[s.key] = it }
        }
        val ordered = orderedDraftTree(subs)
        val siblingIndexByParent = HashMap<String?, Long>()
        for ((s, _) in ordered) {
            val resolvedParentId = s.parentKey?.let { keyToDbId[it] }
            val sort = siblingIndexByParent[s.parentKey] ?: 0L
            siblingIndexByParent[s.parentKey] = sort + 1L
            val normPrio = Pal.normalizePriority(s.priority)
            val doneFlag = if (s.done) 1L else 0L
            if (s.existingId != null) {
                db.yiqi.subsQueries.updateSubFull(
                    parent_id = resolvedParentId,
                    title = s.title.trim(),
                    done = doneFlag,
                    priority = normPrio,
                    sort = sort,
                    updated_at = now,
                    _id = s.existingId,
                )
            } else {
                val uuid = UUID.randomUUID().toString()
                db.yiqi.subsQueries.insertSubTree(
                    task = taskId,
                    parent_id = resolvedParentId,
                    title = s.title.trim(),
                    done = doneFlag,
                    priority = normPrio,
                    sort = sort,
                    deleted = 0L,
                    uuid = uuid,
                    updated_at = now,
                )
                keyToDbId[s.key] = db.yiqi.subsQueries.selectSubIdByUuid(uuid).executeAsOne()
            }
        }
    }
    if (existing != null) {
        db.yiqi.transaction {
            db.yiqi.tasksQueries.updateTaskWithProject(title, note, priority, due, end, listId, projectId, now, existing._id)
            if (reminders != originalReminders || (due == null && originalReminders.isNotEmpty())) {
                Reminds.replace(db, existing._id, if (due != null) reminders else emptyList(), now)
            }
            if (due != existing.due) {
                db.yiqi.remindersQueries.clearSnoozeForTask(now, existing._id)
            }
            replaceSubs(existing._id)
        }
    } else {
        val uuid = UUID.randomUUID().toString()
        db.yiqi.transaction {
            val convertedId = if (sourceIdeaId != null) {
                IdeaActions.convertIdeaToTask(
                    db = db,
                    ideaId = sourceIdeaId,
                    dueMillis = due,
                    endMillis = end,
                    priority = priority,
                    reminders = reminders,
                    allowDropAttachments = allowDropAttachments,
                    projectId = projectId,
                    nowMillis = now,
                    taskUuid = uuid,
                )
            } else null
            if (convertedId != null) {
                // 转换以编辑器里最终确认的标题/备注/清单/项目覆盖想法原文
                db.yiqi.tasksQueries.updateTaskWithProject(title, note, priority, due, end, listId, projectId, now, convertedId)
                Reminds.replace(db, convertedId, if (due != null) reminders else emptyList())
                replaceSubs(convertedId)
            } else if (projectId != null) {
                // 新建项目主任务：sort = max + 1；待排期（due = null）不写提醒
                val sort = (db.yiqi.tasksQueries.selectMaxSortInProject(projectId).executeAsOneOrNull()?.MAX ?: 0L) + 1L
                db.yiqi.tasksQueries.insertProjectTask(title, note, priority, now, due, end, projectId, sort, uuid, now)
                val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
                if (due != null && reminders.isNotEmpty()) Reminds.replace(db, id, reminders)
                replaceSubs(id)
            } else {
                db.yiqi.tasksQueries.insertOneOff(title, note, priority, 0, now, due!!, end, listId, uuid, now)
                val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
                if (reminders.isNotEmpty()) Reminds.replace(db, id, reminders)
                replaceSubs(id)
            }
        }
    }
}

@Composable
private fun QuickDateChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(
                when {
                    selected -> MaterialTheme.colorScheme.primaryContainer
                    hovered -> MaterialTheme.colorScheme.surfaceContainerHigh
                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                }
            )
            .border(
                width = if (focused || selected) 1.2.dp else 1.dp,
                color = when {
                    focused -> MaterialTheme.colorScheme.primary
                    selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                },
                shape = RoundedCornerShape(9.dp),
            )
            .hoverable(interaction)
            .focusable(interactionSource = interaction)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && !ev.isCtrlPressed && (ev.key == Key.Enter || ev.key == Key.Spacebar)) {
                    onClick()
                    true
                } else false
            }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EditorRow(label: String, value: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(
                when {
                    focused -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                    hovered -> MaterialTheme.colorScheme.surfaceContainerLow
                    else -> Color.Transparent
                }
            )
            .then(
                if (focused) Modifier.border(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), RoundedCornerShape(9.dp))
                else Modifier
            )
            .hoverable(interaction)
            .focusable(interactionSource = interaction)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && !ev.isCtrlPressed && (ev.key == Key.Enter || ev.key == Key.Spacebar)) {
                    onClick()
                    true
                } else false
            }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 8.dp),
    ) {
        Text(label, fontSize = 14.sp, color = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.weight(1f))
        Text(value, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}
