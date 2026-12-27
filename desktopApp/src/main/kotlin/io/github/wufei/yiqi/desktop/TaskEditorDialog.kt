@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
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
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.focus.onFocusChanged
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
import androidx.compose.ui.text.TextRange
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
import io.github.wufei.yiqi.core.PickerDate
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.SubtaskBaseline
import io.github.wufei.yiqi.core.SubtaskEdit
import io.github.wufei.yiqi.core.SubtaskEditing
import io.github.wufei.yiqi.core.TaskEditMerge
import io.github.wufei.yiqi.core.TaskEditPatch
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.core.TaskTime
import io.github.wufei.yiqi.db.Notes
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.notes.IdeaActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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


internal data class SubDraft(
    val key: String = UUID.randomUUID().toString(),
    val existingId: Long? = null,
    val parentKey: String? = null,
    val title: String,
    val done: Boolean = false,
    val priority: Long = 0L,
)

/** 统一任务完成态判定：数据库 done 为 null（新建任务）或 0 均视为未完成。 */
internal fun isTaskDoneFlag(done: Long?): Boolean = (done ?: 0L) != 0L

private fun effectiveParentKey(subs: List<SubDraft>, s: SubDraft, keys: Set<String>): String? =
    s.parentKey?.takeIf { it in keys && it != s.key }

internal fun orderedDraftTree(subs: List<SubDraft>): List<Pair<SubDraft, Int>> {
    if (subs.isEmpty()) return emptyList()
    val keys = subs.mapTo(HashSet()) { it.key }
    val byParent = subs.groupBy { s -> effectiveParentKey(subs, s, keys) }
    val out = ArrayList<Pair<SubDraft, Int>>(subs.size)
    val visited = HashSet<String>()
    // 严格迭代式前序遍历（ArrayDeque 栈），避免超深草稿子任务链递归栈溢出
    val stack = ArrayDeque<Pair<SubDraft, Int>>()
    val rootChildren = byParent[null].orEmpty()
    for (i in rootChildren.indices.reversed()) {
        stack.addLast(rootChildren[i] to 0)
    }
    while (stack.isNotEmpty()) {
        val (s, depth) = stack.removeLast()
        if (!visited.add(s.key)) continue
        out += s to depth
        val children = byParent[s.key].orEmpty()
        for (i in children.indices.reversed()) {
            stack.addLast(children[i] to (depth + 1))
        }
    }
    // 防环兜底：若有孤立环节点未被访问，平铺追加
    for (s in subs) {
        if (visited.add(s.key)) out += s to 0
    }
    return out
}

private fun preorderDraftSubs(subs: List<SubDraft>): List<SubDraft> =
    orderedDraftTree(subs).map { it.first }

internal fun collectDraftSubtreeKeys(subs: List<SubDraft>, rootKey: String): Set<String> {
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

/**
 * 同级上移/下移：只在同一父节点下的兄弟之间交换顺序（连同各自子树整体移动），
 * 不跨父节点，首项上移 / 末项下移时原样返回。
 */
internal fun moveDraftSubSibling(subs: List<SubDraft>, key: String, up: Boolean): List<SubDraft> {
    if (subs.isEmpty()) return subs
    val keys = subs.mapTo(HashSet()) { it.key }
    val node = subs.firstOrNull { it.key == key } ?: return subs
    val parent = effectiveParentKey(subs, node, keys)
    val ordered = orderedDraftTree(subs).map { it.first }
    val siblings = ordered.filter { effectiveParentKey(subs, it, keys) == parent }
    val idx = siblings.indexOfFirst { it.key == key }
    if (idx < 0) return subs
    val swapIdx = if (up) idx - 1 else idx + 1
    if (swapIdx !in siblings.indices) return subs
    val current = siblings[idx]
    val other = siblings[swapIdx]
    val currentBlock = collectDraftSubtreeKeys(subs, current.key)
    val otherBlock = collectDraftSubtreeKeys(subs, other.key)
    val seq = ordered.map { it.key }
    val currentSeq = seq.filter { it in currentBlock }
    val otherSeq = seq.filter { it in otherBlock }
    val insertAt = minOf(
        seq.indexOfFirst { it in currentBlock },
        seq.indexOfFirst { it in otherBlock },
    )
    val rest = seq.filterNot { it in currentBlock || it in otherBlock }.toMutableList()
    val blocks = if (up) currentSeq + otherSeq else otherSeq + currentSeq
    rest.addAll(insertAt, blocks)
    val byKey = subs.associateBy { it.key }
    return rest.mapNotNull { byKey[it] }
}

/**
 * 缩进为下级：把节点挂到同级前一个兄弟下作为其最后一个子节点，保留原子树；
 * 已是首项、找不到前一个兄弟或前一个兄弟位于自身子树中（可能成环）时保持原样。
 */
internal fun indentDraftSub(subs: List<SubDraft>, key: String): List<SubDraft> {
    if (subs.isEmpty()) return subs
    val keys = subs.mapTo(HashSet()) { it.key }
    val node = subs.firstOrNull { it.key == key } ?: return subs
    val parent = effectiveParentKey(subs, node, keys)
    val ordered = orderedDraftTree(subs).map { it.first }
    val siblings = ordered.filter { effectiveParentKey(subs, it, keys) == parent }
    val idx = siblings.indexOfFirst { it.key == key }
    if (idx <= 0) return subs
    val prev = siblings[idx - 1]
    val subtree = collectDraftSubtreeKeys(subs, key)
    if (prev.key in subtree) return subs
    val updated = subs.map { if (it.key == key) it.copy(parentKey = prev.key) else it }
    // 将挂接后的节点移到父节点子列表末尾（byParent 保持输入顺序）
    val moved = updated.filterNot { it.key == key } + updated.first { it.key == key }
    return preorderDraftSubs(moved)
}

/**
 * 升级一级：把节点的父节点改为原父节点的 parentKey；根级节点保持不变。
 * 自动避免把节点挂到自身或自身后代下形成环。
 */
internal fun outdentDraftSub(subs: List<SubDraft>, key: String): List<SubDraft> {
    if (subs.isEmpty()) return subs
    val keys = subs.mapTo(HashSet()) { it.key }
    val node = subs.firstOrNull { it.key == key } ?: return subs
    val parentKey = effectiveParentKey(subs, node, keys) ?: return subs
    val parent = subs.firstOrNull { it.key == parentKey } ?: return subs
    val subtree = collectDraftSubtreeKeys(subs, key)
    val grandParent = effectiveParentKey(subs, parent, keys)?.takeIf { it !in subtree && it != key }
    val updated = subs.map { if (it.key == key) it.copy(parentKey = grandParent) else it }
    return preorderDraftSubs(updated)
}

/** 关联记事匹配：按任务标题分词与所属项目名在存活 notes 中检索，最多返回 5 条。 */
internal fun matchRelatedNotes(notes: List<Notes>, taskTitle: String, projectTitle: String?): List<Notes> {
    val delimiters = Regex("[\\s,，。.;；:：!！?？、/\\\\|\\-—()（）\\[\\]【】#]+")
    val cjkRun = Regex("[\\u4e00-\\u9fff]+")
    val stopChars = "与和的及在对中为了于之把被将从向给按"
    val stopCharRegex = Regex("[$stopChars]+")
    fun strongTokensOf(text: String?): List<String> {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        if (raw.length >= 2) out += raw
        out += raw.split(delimiters).map { it.trim() }.filter { it.length >= 2 }
        return out
    }
    fun cjkGramsOf(text: String?): List<String> {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        raw.split(delimiters).forEach { part ->
            cjkRun.findAll(part).forEach { match ->
                // 虚词/连接字作为边界切开，避免跨停用字组成无意义 2-gram
                val chunks = match.value.split(stopCharRegex)
                chunks.forEach { chunk ->
                    if (chunk.length >= 2) {
                        for (i in 0 until chunk.length - 1) out += chunk.substring(i, i + 2)
                    }
                }
            }
        }
        return out
    }
    val strongTokens = (strongTokensOf(taskTitle) + strongTokensOf(projectTitle)).distinct()
    val cjkGrams = (cjkGramsOf(taskTitle) + cjkGramsOf(projectTitle)).distinct()
    if (strongTokens.isEmpty() && cjkGrams.isEmpty()) return emptyList()
    return notes.asSequence()
        .filter { it.deleted == 0L }
        .mapNotNull { note ->
            val strongTitle = strongTokens.count { note.title.contains(it, ignoreCase = true) }
            val strongBody = strongTokens.count { note.body.contains(it, ignoreCase = true) }
            val gramTitleHits = cjkGrams.count { note.title.contains(it) }
            val gramBodyHits = cjkGrams.count { note.body.contains(it) }
            val distinctGramHits = cjkGrams.count { note.title.contains(it) || note.body.contains(it) }
            if ((strongTitle + strongBody) < 1 && distinctGramHits < 2) return@mapNotNull null
            val score = strongTitle * 4 + strongBody * 2 + gramTitleHits * 2 + gramBodyHits
            note to score
        }
        .sortedWith(compareByDescending<Pair<Notes, Int>> { it.second }.thenByDescending { it.first.updated })
        .map { it.first }
        .take(5)
        .toList()
}


/** 主窗口只挂载一个待办编辑器，托盘退出和抽屉切换读取同一份状态。 */
class TaskDraftController {
    @Volatile var hasChanges = false
        internal set
    internal var commitSave: (() -> Unit)? = null
    internal var requestReturn: (() -> Unit)? = null

    internal fun clear() {
        hasChanges = false
        commitSave = null
        requestReturn = null
    }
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
    dark: Boolean = false,
    focusSubtaskInput: Boolean = false,
    sourceIdeaId: Long? = null,
    allowDropAttachments: Boolean = true,
    drawer: Boolean = false,
    drawerWidth: Dp = 420.dp,
    drawerOverlay: Boolean = false,
    dismissSignal: Int = 0,
    draftController: TaskDraftController? = null,
    onSaved: (() -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
    onSubtaskPromoted: (ProjectActions.PromotedSubtaskSnapshot, String) -> Unit = { _, _ -> },
    onClose: () -> Unit,
    onOpenNote: ((Long) -> Unit)? = null,
    onToggleTaskDone: ((Long, Boolean) -> Unit)? = null,
    onTextInputFocusChange: (Boolean) -> Unit = {},
) {
    val db = DesktopApp.db
    val dataVersion = DesktopApp.dataVersion.value
    val minuteTick = DesktopApp.minuteTick.value
    val existing = remember(taskId) { taskId?.let { db.yiqi.tasksQueries.selectTaskById(it).executeAsOneOrNull() } }
    var focusedInputKeys by remember { mutableStateOf(emptySet<String>()) }
    fun setInputFocused(key: String, focused: Boolean) {
        val next = if (focused) focusedInputKeys + key else focusedInputKeys - key
        if (next != focusedInputKeys) {
            focusedInputKeys = next
            onTextInputFocusChange(next.isNotEmpty())
        }
    }
    DisposableEffect(Unit) { onDispose { onTextInputFocusChange(false) } }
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
    // 子任务编辑起点快照：保存时只写用户真正改过/删除的行，绝不覆盖并发新增/修改
    var subsBaseline by remember(existing) { mutableStateOf(existing?.let { SubtaskEditing.capture(db, it._id) }) }
    var initialTitle by remember(existing, prefillTitle) { mutableStateOf(existing?.title ?: prefillTitle ?: "") }
    var initialNote by remember(existing, prefillNote) { mutableStateOf(existing?.note ?: prefillNote ?: "") }
    // 项目主任务允许 due = null（待排期）；普通待办维持 due 必填（默认今天时间）
    var initialProjectId by remember(existing, prefillProjectId) { mutableStateOf(existing?.project_id ?: prefillProjectId) }
    var initialDue by remember(existing, prefillDue, initialProjectId) {
        mutableStateOf(existing?.due ?: prefillDue ?: if (initialProjectId == null) TaskTime.defaultTodayDueMillis(System.currentTimeMillis(), desktopZone) else null)
    }
    var initialEnd by remember(existing, prefillEnd) {
        mutableStateOf(existing?.end?.takeIf { it > 0L } ?: prefillEnd?.takeIf { it > 0L })
    }
    var initialPriority by remember(existing, prefillPriority) { mutableStateOf(existing?.priority ?: prefillPriority ?: 0L) }
    var initialListId by remember(existing) { mutableStateOf(existing?.list_id) }

    var title by remember(existing, prefillTitle) { mutableStateOf(initialTitle) }
    var note by remember(existing, prefillNote) { mutableStateOf(initialNote) }
    var initialExecStatus by remember(existing) {
        mutableStateOf(
            if (existing == null) ProjectMath.TaskExecStatus.TODO
            else ProjectMath.TaskExecStatus.normalize(existing.exec_status, existing.done),
        )
    }
    var doneDraft by remember(existing) { mutableStateOf(isTaskDoneFlag(existing?.done)) }
    var execStatusDraft by remember(existing) { mutableStateOf(initialExecStatus) }
    var initialFollowUpDate by remember(existing) { mutableStateOf(existing?.follow_up_date) }
    var followUpDateDraft by remember(existing) { mutableStateOf(initialFollowUpDate) }
    var followUpPick by remember { mutableStateOf(false) }
    var followUpDatePick by remember { mutableStateOf(false) }
    var subs by remember(existing) { mutableStateOf(initialSubs) }
    var baselineSubs by remember(existing) { mutableStateOf(initialSubs) }
    var newSubText by remember(existing) { mutableStateOf(TextFieldValue("")) }
    var addingChildParentKey by remember(existing) { mutableStateOf<String?>(null) }
    var childSubText by remember(existing) { mutableStateOf(TextFieldValue("")) }
    var subsCollapsed by remember(existing) { mutableStateOf(false) }
    var editingSubKey by remember(existing) { mutableStateOf<String?>(null) }
    var editingSubValue by remember(existing) { mutableStateOf(TextFieldValue("")) }
    var subMenuOpenKey by remember(existing) { mutableStateOf<String?>(null) }
    var pendingSubDelete by remember(existing) { mutableStateOf<Pair<SubDraft, Int>?>(null) }
    var confirmReturn by remember(existing) { mutableStateOf(false) }
    var confirmDelete by remember(existing) { mutableStateOf(false) }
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
    var showReminders by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    val titleFocus = remember { FocusRequester() }
    val newSubFocus = remember { FocusRequester() }
    val editingSubFocus = remember { FocusRequester() }
    val childSubFocus = remember { FocusRequester() }
    val dialogScroll = rememberScrollState()
    var originalReminders by remember(existing) {
        mutableStateOf(existing?.let { Reminds.load(db, it._id) } ?: listOf(0))
    }
    var reminders by remember(existing) { mutableStateOf(originalReminders) }
    val currentProject = projectOptions.firstOrNull { it._id == projectId }
    var aliveNotes by remember(existing?._id) { mutableStateOf<List<Notes>>(emptyList()) }
    LaunchedEffect(existing?._id) {
        aliveNotes = withContext(Dispatchers.IO) {
            db.yiqi.notesQueries.selectAllNotes().executeAsList().filter { it.deleted == 0L }
        }
    }
    var relatedNotes by remember(existing?._id) { mutableStateOf<List<Notes>>(emptyList()) }
    LaunchedEffect(aliveNotes, title, currentProject?.title) {
        val snapshotNotes = aliveNotes
        val queryTitle = title
        val projTitle = currentProject?.title
        if (snapshotNotes.isEmpty() || (queryTitle.isBlank() && projTitle.isNullOrBlank())) {
            relatedNotes = emptyList()
            return@LaunchedEffect
        }
        delay(80)
        relatedNotes = withContext(Dispatchers.Default) {
            matchRelatedNotes(snapshotNotes, queryTitle, projTitle)
        }
    }
    var initialDone by remember(existing) { mutableStateOf(isTaskDoneFlag(existing?.done)) }
    // 用户显式触碰标记：即使重新选回原值/「无项目」，也视为主动意图，优先于并发远端值
    var projectTouchedFlag by remember(existing) { mutableStateOf(false) }
    var dueTouchedFlag by remember(existing) { mutableStateOf(false) }
    var endTouchedFlag by remember(existing) { mutableStateOf(false) }
    var priorityTouchedFlag by remember(existing) { mutableStateOf(false) }
    var remindersTouchedFlag by remember(existing) { mutableStateOf(false) }

    var taskDeletedExternally by remember(taskId) { mutableStateOf(false) }
    var taskPermanentlyDeleted by remember(taskId) { mutableStateOf(false) }
    val hasChanges = title != initialTitle ||
        note != initialNote ||
        doneDraft != initialDone ||
        execStatusDraft != initialExecStatus ||
        followUpDateDraft != initialFollowUpDate ||
        due != initialDue ||
        end != initialEnd ||
        priority != initialPriority ||
        projectId != initialProjectId ||
        selectedListId != initialListId ||
        reminders != originalReminders ||
        newSubText.text.isNotBlank() || childSubText.text.isNotBlank() ||
        (editingSubKey != null && editingSubValue.text.trim() != subs.firstOrNull { it.key == editingSubKey }?.title) ||
        subs.map { listOf(it.key, it.parentKey, it.title, it.done, it.priority) } !=
        baselineSubs.map { listOf(it.key, it.parentKey, it.title, it.done, it.priority) }

    LaunchedEffect(focusSubtaskInput) {
        delay(50)
        if (focusSubtaskInput) {
            runCatching { dialogScroll.animateScrollTo(dialogScroll.maxValue) }
            runCatching { newSubFocus.requestFocus() }
        } else {
            runCatching { titleFocus.requestFocus() }
        }
    }
    LaunchedEffect(editingSubKey) {
        if (editingSubKey != null) {
            delay(30)
            runCatching { editingSubFocus.requestFocus() }
        }
    }
    LaunchedEffect(addingChildParentKey) {
        if (addingChildParentKey != null) {
            delay(30)
            runCatching { childSubFocus.requestFocus() }
        }
    }
    // 远端同步/外部更新到达时：仅同步未改动（!hasChanges）的字段并同步推进基线，避免污染 hasChanges
    LaunchedEffect(dataVersion) {
        val id = existing?._id ?: return@LaunchedEffect
        val fresh = db.yiqi.tasksQueries.selectTaskById(id).executeAsOneOrNull()
        if (fresh == null) {
            if (!hasChanges) onClose() else {
                taskPermanentlyDeleted = true
                taskDeletedExternally = false
            }
            return@LaunchedEffect
        }
        if (fresh.deleted != 0L) {
            if (!hasChanges) onClose() else {
                taskDeletedExternally = true
                taskPermanentlyDeleted = false
            }
            return@LaunchedEffect
        }
        taskDeletedExternally = false
        taskPermanentlyDeleted = false
        if (!hasChanges) {
            val freshDone = isTaskDoneFlag(fresh.done)
            val freshExec = ProjectMath.TaskExecStatus.normalize(fresh.exec_status, fresh.done)
            val freshEnd = fresh.end?.takeIf { it > 0L }
            val freshReminders = Reminds.load(db, id)
            val rawSubs = db.yiqi.subsQueries.selectForTask(id).executeAsList()
            val aliveIds = rawSubs.mapTo(HashSet()) { s -> s._id }
            val freshSubs = rawSubs.map { s ->
                SubDraft(
                    key = "sub-${s._id}",
                    existingId = s._id,
                    parentKey = s.parent_id?.takeIf { pid -> pid in aliveIds }?.let { pid -> "sub-$pid" },
                    title = s.title,
                    done = s.done != 0L,
                    priority = Pal.normalizePriority(s.priority),
                )
            }

            initialTitle = fresh.title
            initialNote = fresh.note
            initialDone = freshDone
            initialExecStatus = freshExec
            initialFollowUpDate = fresh.follow_up_date
            initialListId = fresh.list_id
            title = fresh.title
            note = fresh.note
            doneDraft = freshDone
            execStatusDraft = freshExec
            followUpDateDraft = fresh.follow_up_date
            selectedListId = fresh.list_id
            if (!dueTouchedFlag) {
                initialDue = fresh.due
                due = fresh.due
            }
            if (!endTouchedFlag) {
                initialEnd = freshEnd
                end = freshEnd
            }
            if (!priorityTouchedFlag) {
                initialPriority = fresh.priority
                priority = fresh.priority
            }
            if (!projectTouchedFlag) {
                initialProjectId = fresh.project_id
                projectId = fresh.project_id
            }
            if (!remindersTouchedFlag) {
                originalReminders = freshReminders
                reminders = freshReminders
            }
            projectOptions = db.yiqi.projectsQueries.selectAliveProjects().executeAsList()
            subsBaseline = SubtaskEditing.capture(db, id)
            baselineSubs = freshSubs
            subs = freshSubs
        }
    }

    val nowLocal = remember(minuteTick) { local(System.currentTimeMillis()) }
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
        dueTouchedFlag = true
        endTouchedFlag = true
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

    fun setDraftSubPriority(targetKey: String, priorityValue: Long) {
        subs = subs.map { s -> if (s.key == targetKey) s.copy(priority = priorityValue) else s }
    }

    fun startEditingSub(sub: SubDraft) {
        editingSubKey = sub.key
        editingSubValue = TextFieldValue(sub.title, TextRange(sub.title.length))
    }

    fun commitEditingSub() {
        val key = editingSubKey ?: return
        val clean = editingSubValue.text.trim()
        if (clean.isNotEmpty()) {
            subs = subs.map { if (it.key == key) it.copy(title = clean) else it }
        }
        editingSubKey = null
        editingSubValue = TextFieldValue("")
    }

    fun stopEditingSub() {
        editingSubKey = null
        editingSubValue = TextFieldValue("")
    }

    fun removeDraftSubtree(key: String) {
        val removeKeys = collectDraftSubtreeKeys(subs, key)
        subs = subs.filterNot { it.key in removeKeys }
        if (addingChildParentKey in removeKeys) {
            addingChildParentKey = null
            childSubText = TextFieldValue("")
        }
        if (editingSubKey in removeKeys) stopEditingSub()
        if (subMenuOpenKey in removeKeys) subMenuOpenKey = null
    }

    fun requestDeleteDraftSub(sub: SubDraft) {
        val descendants = (collectDraftSubtreeKeys(subs, sub.key).size - 1).coerceAtLeast(0)
        if (descendants > 0) {
            pendingSubDelete = sub to descendants
        } else {
            removeDraftSubtree(sub.key)
        }
    }

    fun appendPendingChild() {
        val parent = addingChildParentKey ?: return
        val clean = childSubText.text.trim()
        if (clean.isNotEmpty()) subs = subs + SubDraft(parentKey = parent, title = clean)
        childSubText = TextFieldValue("")
        addingChildParentKey = null
    }

    fun saveDraft(returnToIdeas: Boolean = false) {
        if (existing != null) {
            // 保存前重新确认目标行仍存活：已移入回收站或已永久删除时不在墓碑上静默覆盖，改为提示对应处理
            val fresh = db.yiqi.tasksQueries.selectTaskById(existing._id).executeAsOneOrNull()
            if (fresh == null) {
                taskPermanentlyDeleted = true
                taskDeletedExternally = false
                return
            }
            if (fresh.deleted != 0L) {
                taskDeletedExternally = true
                taskPermanentlyDeleted = false
                return
            }
        }
        if (title.isNotBlank()) {
            commitEditingSub()
            appendPendingChild()
            val finalSubs = buildList {
                addAll(subs.filter { it.title.isNotBlank() })
                val pending = newSubText.text.trim()
                if (pending.isNotEmpty()) add(SubDraft(title = pending, done = false))
            }
            val wasDone = isTaskDoneFlag(existing?.done)
            if (existing != null) {
                // 既有任务：按打开时快照做字段级合并，未触碰字段取保存时库内最新值
                val patch = TaskEditPatch(
                    title = title.trim(),
                    titleTouched = title.trim() != initialTitle.trim(),
                    note = note.trimEnd(),
                    noteTouched = note.trimEnd() != initialNote,
                    priority = priority,
                    priorityTouched = priorityTouchedFlag || priority != initialPriority,
                    due = due,
                    dueTouched = dueTouchedFlag || due != initialDue,
                    end = end,
                    endTouched = endTouchedFlag || end != initialEnd,
                    listId = selectedListId,
                    listTouched = selectedListId != initialListId,
                    projectId = projectId,
                    projectTouched = projectTouchedFlag || projectId != initialProjectId,
                    done = doneDraft,
                    doneTouched = doneDraft != initialDone,
                    execStatus = execStatusDraft,
                    execTouched = execStatusDraft != initialExecStatus,
                    followUpDate = followUpDateDraft,
                    followUpTouched = followUpDateDraft != initialFollowUpDate,
                    reminders = reminders,
                    remindersTouched = remindersTouchedFlag || reminders != originalReminders,
                )
                var mergedOk = true
                db.yiqi.transaction {
                    mergedOk = saveTaskMerged(existing, patch, subsBaseline, finalSubs, sourceIdeaId, allowDropAttachments)
                    if (mergedOk && returnToIdeas) {
                        IdeaActions.returnTaskToIdea(db, existing._id, System.currentTimeMillis())
                    }
                }
                if (!mergedOk) {
                    val freshAfter = db.yiqi.tasksQueries.selectTaskById(existing._id).executeAsOneOrNull()
                    taskPermanentlyDeleted = freshAfter == null
                    taskDeletedExternally = freshAfter != null && freshAfter.deleted != 0L
                    return
                }
            } else {
                val effectiveDue = due ?: if (projectId == null) {
                    TaskTime.defaultTodayDueMillis(System.currentTimeMillis(), desktopZone)
                } else null
                val effectiveEnd = if (effectiveDue == null) null else end?.takeIf { it > effectiveDue }
                val effectiveReminders = if (effectiveDue == null) emptyList() else reminders
                saveTask(
                    existing, title.trim(), note.trimEnd(), priority, effectiveDue, effectiveEnd,
                    selectedListId, projectId, effectiveReminders, originalReminders, finalSubs, sourceIdeaId, allowDropAttachments,
                    done = doneDraft,
                    execStatus = if (doneDraft) ProjectMath.TaskExecStatus.DONE else ProjectMath.TaskExecStatus.normalize(execStatusDraft, 0L),
                    followUpDate = followUpDateDraft,
                )
            }
            if (!returnToIdeas && existing != null && doneDraft != wasDone) {
                onToggleTaskDone?.invoke(existing._id, doneDraft)
                if (doneDraft) DesktopPetController.onYiqiGoalCompleted(title.trim())
            }
            onSaved?.invoke()
            DesktopApp.bump()
            onClose()
        }
    }

    val doSave = { saveDraft() }
    fun restoreAndSave() {
        val id = existing?._id ?: return
        if (title.isBlank()) return
        ProjectActions.restoreMainTask(db, id, System.currentTimeMillis())
        taskDeletedExternally = false
        taskPermanentlyDeleted = false
        saveDraft()
    }
    fun saveAsNewTask() {
        if (title.isBlank()) return
        commitEditingSub()
        appendPendingChild()
        val finalSubs = buildList {
            addAll(subs.filter { it.title.isNotBlank() }.map { it.copy(existingId = null) })
            val pending = newSubText.text.trim()
            if (pending.isNotEmpty()) add(SubDraft(title = pending, done = false))
        }
        val effectiveDue = due ?: if (projectId == null) {
            TaskTime.defaultTodayDueMillis(System.currentTimeMillis(), desktopZone)
        } else null
        val effectiveEnd = if (effectiveDue == null) null else end?.takeIf { it > effectiveDue }
        val effectiveReminders = if (effectiveDue == null) emptyList() else reminders
        saveTask(
            existing = null,
            title = title.trim(),
            note = note.trimEnd(),
            priority = priority,
            due = effectiveDue,
            end = effectiveEnd,
            listId = selectedListId,
            projectId = projectId,
            reminders = effectiveReminders,
            originalReminders = emptyList(),
            subs = finalSubs,
            sourceIdeaId = sourceIdeaId,
            allowDropAttachments = allowDropAttachments,
            done = doneDraft,
            execStatus = if (doneDraft) ProjectMath.TaskExecStatus.DONE else ProjectMath.TaskExecStatus.normalize(execStatusDraft, 0L),
            followUpDate = followUpDateDraft,
        )
        onSaved?.invoke()
        DesktopApp.bump()
        onClose()
    }
    fun returnOriginalToIdeas() {
        val id = existing?._id ?: return
        IdeaActions.returnTaskToIdea(db, id, System.currentTimeMillis())
        DesktopApp.bump()
        onClose()
    }

    fun requestReturnToIdeas() {
        if (hasChanges) confirmReturn = true else returnOriginalToIdeas()
    }

    SideEffect {
        draftController?.commitSave = doSave.takeIf { title.isNotBlank() }
        draftController?.requestReturn = ::requestReturnToIdeas
        draftController?.hasChanges = hasChanges
    }
    DisposableEffect(draftController) {
        onDispose { draftController?.clear() }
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
            shape = RoundedCornerShape(DesignTokens.panel),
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
                            val activeComp = when {
                                editingSubKey != null -> editingSubValue.composition
                                addingChildParentKey != null -> childSubText.composition
                                else -> null
                            }
                            if (ev.imeComposing(activeComp)) {
                                false
                            } else if (editingSubKey != null) {
                                stopEditingSub()
                                true
                            } else if (addingChildParentKey != null) {
                                addingChildParentKey = null
                                childSubText = TextFieldValue("")
                                true
                            } else {
                                requestClose()
                                true
                            }
                        }
                        else -> false
                    }
                } else false
            },
        ) {
            Column(columnModifier) {
                if (taskPermanentlyDeleted || taskDeletedExternally) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Text(
                                if (taskPermanentlyDeleted) "该待办已被永久删除" else "该待办已移入回收站",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Text(
                                if (taskPermanentlyDeleted) {
                                    "当前修改尚未保存。可另存为新待办以保留内容，或放弃修改并关闭。"
                                } else {
                                    "当前修改尚未保存。可恢复该待办并保存修改，或放弃修改并关闭。"
                                },
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (taskPermanentlyDeleted) {
                                    TextButton(enabled = title.isNotBlank(), onClick = { saveAsNewTask() }) { Text("另存为新待办") }
                                } else {
                                    TextButton(enabled = title.isNotBlank(), onClick = { restoreAndSave() }) { Text("恢复并保存") }
                                }
                                TextButton(onClick = { onCancel?.invoke(); onClose() }) { Text("放弃并关闭") }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (existing == null) "新建待办" else "编辑待办",
                        fontSize = DesignTokens.sectionTitle,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    if (existing != null) {
                        var headerMenuOpen by remember { mutableStateOf(false) }
                        Box {
                            DesktopToolbarIconButton(
                                tooltip = "更多操作",
                                icon = Icons.Filled.MoreVert,
                                dark = dark,
                                onClick = { headerMenuOpen = true },
                            )
                            DesktopContextMenu(
                                expanded = headerMenuOpen,
                                offset = DpOffset((-130).dp, 4.dp),
                                onDismissRequest = { headerMenuOpen = false },
                            ) {
                                if (existing.done == 0L) {
                                    DesktopMenuItem("退回想法", IcIdea) {
                                        headerMenuOpen = false
                                        requestReturnToIdeas()
                                    }
                                }
                                DesktopMenuItem("删除待办", Icons.Filled.Delete, color = Pal.dangerColor(dark)) {
                                    headerMenuOpen = false
                                    confirmDelete = true
                                }
                            }
                        }
                    }
                    DesktopToolbarIconButton(
                        tooltip = "关闭",
                        shortcut = "Esc",
                        icon = Icons.Filled.Close,
                        dark = dark,
                        onClick = requestClose,
                    )
                }
                Spacer(Modifier.height(8.dp))

                Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().verticalScroll(dialogScroll).padding(end = 10.dp)) {
                        // 1. 完成状态及任务标题
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (existing != null) {
                                val doneInteraction = remember { MutableInteractionSource() }
                                val doneFill = Pal.successColor(dark)
                                DesktopTooltip(if (doneDraft) "标记为未完成" else "标记为已完成") {
                                    Box(
                                        Modifier.padding(top = 12.dp, end = 10.dp)
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(if (doneDraft) doneFill else Color.Transparent)
                                            .border(
                                                width = if (priority == 3L) 2.5.dp else 2.dp,
                                                color = if (doneDraft) doneFill else Pal.priorityColor(priority, dark),
                                                shape = CircleShape,
                                            )
                                            .clickable(interactionSource = doneInteraction, indication = null) {
                                                val next = !doneDraft
                                                doneDraft = next
                                                execStatusDraft = if (next) {
                                                    ProjectMath.TaskExecStatus.DONE
                                                } else if (execStatusDraft == ProjectMath.TaskExecStatus.DONE) {
                                                    ProjectMath.TaskExecStatus.TODO
                                                } else execStatusDraft
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (doneDraft) {
                                            Icon(
                                                Icons.Filled.Check,
                                                null,
                                                Modifier.size(14.dp),
                                                tint = Pal.onAccent(doneFill),
                                            )
                                        }
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = title,
                                onValueChange = { title = it },
                                singleLine = false,
                                shape = RoundedCornerShape(DesignTokens.card),
                                modifier = Modifier.weight(1f).focusRequester(titleFocus)
                                    .onFocusChanged { setInputFocused("title", it.isFocused) }.trackTextFocus(),
                                placeholder = { Text("待办内容（Enter 换行，Ctrl+Enter 保存）") },
                                minLines = 1,
                                maxLines = 4,
                            )
                        }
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
                                    .clip(RoundedCornerShape(DesignTokens.button))
                                    .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f))
                                    .clickable {
                                        title = parsed.title + restLines
                                        if (parsed.due > 0L) { due = parsed.due; dueTouchedFlag = true }
                                        if (parsed.end > 0L) { end = parsed.end; endTouchedFlag = true }
                                        else if (parsed.due > 0L) { end = null; endTouchedFlag = true }
                                        if (parsed.priority > 0) { priority = parsed.priority.toLong(); priorityTouchedFlag = true }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text("识别：${parsed.summary}（点击应用）", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                        }

                        // 2. 紧凑属性区（日期快捷 + 响应式两列/单列属性触发器）
                        Spacer(Modifier.height(10.dp))
                        val selectedDate = due?.let { local(it).date }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                                        dueTouchedFlag = true
                                        endTouchedFlag = true
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        val currentDue = due
                        val dateSummaryValue = if (currentDue != null) {
                            val d = local(currentDue)
                            val endSuffix = end?.let { "–${timeOf(it)}" } ?: ""
                            "${d.month.number}月${d.day}日 ${timeOf(currentDue)}$endSuffix"
                        } else {
                            "暂不排期"
                        }
                        val remindSummaryValue = when {
                            currentDue == null -> "待排期不提醒"
                            reminders.isEmpty() -> "不提醒"
                            reminders.none { it > 0 } -> "准时提醒"
                            else -> Reminds.label(reminders)
                        }
                        var showPriorityMenu by remember { mutableStateOf(false) }
                        var showDateDetailMenu by remember { mutableStateOf(false) }

                        val dateTrigger: @Composable (Modifier) -> Unit = { mod ->
                            Box(mod) {
                                DesktopPropertyTrigger(
                                    label = "日期",
                                    value = dateSummaryValue,
                                    icon = Icons.Filled.DateRange,
                                    dark = dark,
                                    highlighted = highlightDateRow,
                                    onClick = {
                                        if (currentDue == null) {
                                            datePick = true
                                        } else {
                                            showDateDetailMenu = true
                                        }
                                    },
                                )
                                DropdownMenu(expanded = showDateDetailMenu, onDismissRequest = { showDateDetailMenu = false }) {
                                    DropdownMenuItem(text = { Text("修改日期（${due?.let { dateHead(it) } ?: "未设"}）") }, onClick = { showDateDetailMenu = false; datePick = true })
                                    DropdownMenuItem(text = { Text("开始时间（${due?.let { timeOf(it) } ?: "--:--"}）") }, onClick = { showDateDetailMenu = false; timePick = true })
                                    DropdownMenuItem(text = { Text("结束时间（${end?.let { timeOf(it) } ?: "可选"}）") }, onClick = { showDateDetailMenu = false; endPick = true })
                                    if (end != null) {
                                        DropdownMenuItem(text = { Text("清除结束时间") }, onClick = { showDateDetailMenu = false; end = null; endTouchedFlag = true })
                                    }
                                }
                            }
                        }
                        val remindTrigger: @Composable (Modifier) -> Unit = { mod ->
                            DesktopPropertyTrigger(
                                label = "提醒",
                                value = remindSummaryValue,
                                icon = Icons.Filled.Notifications,
                                valueColor = if (currentDue == null) MaterialTheme.colorScheme.outline else null,
                                dark = dark,
                                modifier = mod,
                                enabled = currentDue != null,
                                onClick = { if (currentDue != null) showReminders = true },
                            )
                        }
                        val priorityTrigger: @Composable (Modifier) -> Unit = { mod ->
                            Box(mod) {
                                DesktopPropertyTrigger(
                                    label = "优先级",
                                    value = Pal.priorityFullLabel(priority),
                                    leadingDotColor = Pal.priorityColor(priority, dark),
                                    valueColor = Pal.priorityColor(priority, dark),
                                    dark = dark,
                                    onClick = { showPriorityMenu = true },
                                )
                                DropdownMenu(expanded = showPriorityMenu, onDismissRequest = { showPriorityMenu = false }) {
                                    listOf(3L to "高优先级", 2L to "中优先级", 0L to "低优先级").forEach { (v, label) ->
                                        DropdownMenuItem(
                                            text = { Text(label, color = Pal.priorityColor(v, dark)) },
                                            onClick = {
                                                showPriorityMenu = false
                                                priority = v
                                                priorityTouchedFlag = true
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        val projectTrigger: @Composable (Modifier) -> Unit = { mod ->
                            Box(mod) {
                                DesktopPropertyTrigger(
                                    label = "项目",
                                    value = currentProject?.title ?: "无项目",
                                    leadingDotColor = currentProject?.let { projectTint(it, dark) },
                                    valueColor = currentProject?.let { Pal.projectTextTint(Color(it.color.toInt()), dark) },
                                    dark = dark,
                                    onClick = { showProjectMenu = true },
                                )
                                DropdownMenu(
                                    expanded = showProjectMenu,
                                    onDismissRequest = { showProjectMenu = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("无所属项目（普通待办）") },
                                        onClick = {
                                            showProjectMenu = false
                                            projectId = null
                                            projectTouchedFlag = true
                                            if (due == null) {
                                                due = TaskTime.defaultTodayDueMillis(System.currentTimeMillis(), desktopZone)
                                                end = null
                                                dueTouchedFlag = true
                                                endTouchedFlag = true
                                                orphanDateWarning = true
                                                highlightDateRow = true
                                            }
                                        },
                                    )
                                    ProjectMath.sortProjects(projectOptions).forEach { p ->
                                        DropdownMenuItem(
                                            text = {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Box(Modifier.size(9.dp).clip(CircleShape).background(projectTint(p, dark)))
                                                    Spacer(Modifier.width(7.dp))
                                                    Text(
                                                        p.title,
                                                        modifier = Modifier.weight(1f),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        color = Pal.projectTextTint(Color(p.color.toInt()), dark),
                                                    )
                                                    if (p.status != ProjectMath.ProjectStatus.ACTIVE) {
                                                        Spacer(Modifier.width(6.dp))
                                                        Text(
                                                            if (p.status == ProjectMath.ProjectStatus.ARCHIVED) "已归档" else "已完成",
                                                            fontSize = 12.sp,
                                                            color = MaterialTheme.colorScheme.outline,
                                                        )
                                                    }
                                                }
                                            },
                                            onClick = {
                                                showProjectMenu = false
                                                projectId = p._id
                                                projectTouchedFlag = true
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
                        }

                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val twoColumns = maxWidth >= 360.dp
                            if (twoColumns) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        dateTrigger(Modifier.weight(1f))
                                        remindTrigger(Modifier.weight(1f))
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        priorityTrigger(Modifier.weight(1f))
                                        projectTrigger(Modifier.weight(1f))
                                    }
                                }
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    dateTrigger(Modifier.fillMaxWidth())
                                    remindTrigger(Modifier.fillMaxWidth())
                                    priorityTrigger(Modifier.fillMaxWidth())
                                    projectTrigger(Modifier.fillMaxWidth())
                                }
                            }
                        }
                        if (orphanDateWarning) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(DesignTokens.button))
                                    .background(Pal.prioritySoftBg(3L, dark))
                                    .border(1.dp, Pal.priorityColor(3L, dark).copy(alpha = 0.55f), RoundedCornerShape(DesignTokens.button))
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    "普通待办必须设置日期，请确认或修改执行日期",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Pal.priorityColor(3L, dark),
                                )
                            }
                        }

                        // 若为等待反馈/有跟进日期/非默认执行状态，主动展示状态条以便用户直接关注与调整
                        val hasNotableExecStatus = execStatusDraft == ProjectMath.TaskExecStatus.WAITING ||
                            followUpDateDraft != null ||
                            (execStatusDraft != ProjectMath.TaskExecStatus.TODO && !(doneDraft && execStatusDraft == ProjectMath.TaskExecStatus.DONE))
                        if (hasNotableExecStatus) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            ) {
                                Text("状态", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                listOf(
                                    ProjectMath.TaskExecStatus.TODO to "待处理",
                                    ProjectMath.TaskExecStatus.IN_PROGRESS to "进行中",
                                    ProjectMath.TaskExecStatus.WAITING to "等待反馈",
                                    ProjectMath.TaskExecStatus.DONE to "已完成",
                                ).forEach { (status, label) ->
                                    val selected = execStatusDraft == status
                                    val accent = when (status) {
                                        ProjectMath.TaskExecStatus.DONE -> Pal.successColor(dark)
                                        ProjectMath.TaskExecStatus.WAITING -> Pal.priorityColor(2L, dark)
                                        ProjectMath.TaskExecStatus.IN_PROGRESS -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    Box(
                                        Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                                            .background(if (selected) accent.copy(alpha = if (dark) 0.24f else 0.14f) else Pal.subtleSurfaceBg(dark))
                                            .clickable {
                                                execStatusDraft = status
                                                doneDraft = status == ProjectMath.TaskExecStatus.DONE
                                            }
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Text(label, fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            if (execStatusDraft == ProjectMath.TaskExecStatus.WAITING) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                ) {
                                    DesktopPropertyTrigger(
                                        label = "跟进日期",
                                        value = followUpDateDraft?.let { followUpDateText(it) } ?: "未设置（不影响排期与提醒）",
                                        dark = dark,
                                        modifier = Modifier.weight(1f),
                                        onClick = { followUpPick = true },
                                    )
                                    if (followUpDateDraft != null) {
                                        TextButton(onClick = { followUpDateDraft = null }) {
                                            Text("清除", fontSize = 12.sp, maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }

                        // 6. 子任务（可折叠 + 排序 + 层级调整 + 窄抽屉宽文本不截断）
                        Spacer(Modifier.height(12.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(DesignTokens.button))
                                .clickable { subsCollapsed = !subsCollapsed }
                                .padding(vertical = 4.dp),
                        ) {
                            Text(if (subsCollapsed) "▸" else "▾", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.width(5.dp))
                            Text("子任务", fontSize = DesignTokens.body, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                            if (subs.isNotEmpty()) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "${subs.count { it.done }}/${subs.size}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            if (focusSubtaskInput) {
                                Text(
                                    "在此添加子任务",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (!subsCollapsed) {
                            Spacer(Modifier.height(4.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                                val orderedSubs = remember(subs) { orderedDraftTree(subs) }
                                orderedSubs.forEach { (sub, depth) ->
                                    Column(Modifier.fillMaxWidth()) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth()
                                                .padding(start = (depth.coerceAtMost(4) * 16).dp)
                                                .clip(RoundedCornerShape(DesignTokens.button))
                                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                                .padding(start = 4.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                                        ) {
                                            if (depth > 0) {
                                                Box(
                                                    Modifier.width(2.dp).height(28.dp)
                                                        .clip(RoundedCornerShape(1.dp))
                                                        .background(MaterialTheme.colorScheme.outlineVariant),
                                                )
                                                Spacer(Modifier.width(4.dp))
                                            }
                                            Checkbox(
                                                checked = sub.done,
                                                onCheckedChange = { checked -> toggleDraftSubCascade(sub.key, checked) },
                                                modifier = Modifier.size(32.dp),
                                            )
                                            if (editingSubKey == sub.key) {
                                                OutlinedTextField(
                                                    value = editingSubValue,
                                                    onValueChange = { value -> editingSubValue = value },
                                                    singleLine = false,
                                                    minLines = 1,
                                                    maxLines = 3,
                                                    shape = RoundedCornerShape(DesignTokens.button),
                                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                                        fontSize = DesignTokens.body,
                                                        textDecoration = if (sub.done) TextDecoration.LineThrough else null,
                                                        color = if (sub.done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                                    ),
                                                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
                                                        .focusRequester(editingSubFocus)
                                                        .onFocusChanged { setInputFocused("editSub", it.isFocused) }
                                                        .onPreviewKeyEvent { ev ->
                                                            if (ev.shouldCommitOnEnter(editingSubValue.composition)) {
                                                                commitEditingSub()
                                                                true
                                                            } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape && !ev.imeComposing(editingSubValue.composition)) {
                                                                stopEditingSub()
                                                                true
                                                            } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                                                                false
                                                            } else false
                                                        }.trackTextFocus(),
                                                )
                                            } else {
                                                Box(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                                                    DesktopTooltip("点击就地编辑子任务") {
                                                        Text(
                                                            sub.title,
                                                            fontSize = DesignTokens.body,
                                                            lineHeight = 18.sp,
                                                            textDecoration = if (sub.done) TextDecoration.LineThrough else null,
                                                            color = if (sub.done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.fillMaxWidth()
                                                                .clip(RoundedCornerShape(DesignTokens.chip))
                                                                .clickable { startEditingSub(sub) },
                                                        )
                                                    }
                                                }
                                            }
                                            Box(
                                                Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                                                    .background(Pal.prioritySoftBg(sub.priority, dark))
                                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                                            ) {
                                                Text(
                                                    Pal.priorityLabel(sub.priority),
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = Pal.priorityColor(sub.priority, dark),
                                                )
                                            }
                                            Box {
                                                DesktopTooltip("子任务操作") {
                                                    IconButton(
                                                        onClick = { subMenuOpenKey = if (subMenuOpenKey == sub.key) null else sub.key },
                                                        modifier = Modifier.size(28.dp),
                                                    ) {
                                                        Icon(
                                                            Icons.Filled.MoreVert,
                                                            "子任务操作",
                                                            modifier = Modifier.size(17.dp),
                                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        )
                                                    }
                                                }
                                                DesktopContextMenu(
                                                    expanded = subMenuOpenKey == sub.key,
                                                    offset = DpOffset((-170).dp, 4.dp),
                                                    onDismissRequest = { if (subMenuOpenKey == sub.key) subMenuOpenKey = null },
                                                ) {
                                                    DesktopMenuItem("同级上移", Icons.Filled.KeyboardArrowUp) {
                                                        subMenuOpenKey = null
                                                        subs = moveDraftSubSibling(subs, sub.key, true)
                                                    }
                                                    DesktopMenuItem("同级下移", Icons.Filled.KeyboardArrowDown) {
                                                        subMenuOpenKey = null
                                                        subs = moveDraftSubSibling(subs, sub.key, false)
                                                    }
                                                    DesktopMenuDivider()
                                                    DesktopMenuItem("缩进为下级", null) {
                                                        subMenuOpenKey = null
                                                        subs = indentDraftSub(subs, sub.key)
                                                    }
                                                    DesktopMenuItem("升级（提升一级）", null) {
                                                        subMenuOpenKey = null
                                                        subs = outdentDraftSub(subs, sub.key)
                                                    }
                                                    DesktopMenuDivider()
                                                    DesktopMenuItem("高优先级", color = Pal.priorityColor(3L, dark)) {
                                                        subMenuOpenKey = null
                                                        setDraftSubPriority(sub.key, 3L)
                                                    }
                                                    DesktopMenuItem("中优先级", color = Pal.priorityColor(2L, dark)) {
                                                        subMenuOpenKey = null
                                                        setDraftSubPriority(sub.key, 2L)
                                                    }
                                                    DesktopMenuItem("低优先级", color = Pal.priorityColor(0L, dark)) {
                                                        subMenuOpenKey = null
                                                        setDraftSubPriority(sub.key, 0L)
                                                    }
                                                    DesktopMenuDivider()
                                                    DesktopMenuItem("添加下级子任务", Icons.Filled.Add) {
                                                        subMenuOpenKey = null
                                                        stopEditingSub()
                                                        if (addingChildParentKey != sub.key) {
                                                            appendPendingChild()
                                                            addingChildParentKey = sub.key
                                                        }
                                                    }
                                                    if (existing != null && sub.existingId != null) {
                                                        DesktopMenuItem("提升为独立待办", Icons.Filled.Share) {
                                                            subMenuOpenKey = null
                                                            promoteDraftSub(sub)
                                                        }
                                                    }
                                                    DesktopMenuItem("删除子任务", Icons.Filled.Delete, color = Pal.dangerColor(dark)) {
                                                        subMenuOpenKey = null
                                                        requestDeleteDraftSub(sub)
                                                    }
                                                }
                                            }
                                        }
                                        if (addingChildParentKey == sub.key) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.fillMaxWidth()
                                                    .padding(start = ((depth + 1).coerceAtMost(4) * 16 + 4).dp, top = 2.dp),
                                            ) {
                                                OutlinedTextField(
                                                    value = childSubText,
                                                    onValueChange = { childSubText = it },
                                                    singleLine = true,
                                                    shape = RoundedCornerShape(DesignTokens.button),
                                                    placeholder = { Text("输入下级子任务（回车新增）", fontSize = 12.sp) },
                                                    modifier = Modifier.weight(1f)
                                                        .focusRequester(childSubFocus)
                                                        .onFocusChanged { setInputFocused("childSub", it.isFocused) }
                                                        .onPreviewKeyEvent { ev ->
                                                        if (ev.shouldCommitOnEnter(childSubText.composition)) {
                                                            val clean = childSubText.text.trim()
                                                            if (clean.isEmpty() || childSubThrottle.tryAcquire(clean, System.currentTimeMillis())) {
                                                                appendPendingChild()
                                                            }
                                                            true
                                                        } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                                                            addingChildParentKey = null
                                                            childSubText = TextFieldValue("")
                                                            true
                                                        } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                                                            false
                                                        } else false
                                                    }.trackTextFocus(),
                                                )
                                                Spacer(Modifier.width(4.dp))
                                                TextButton(onClick = ::appendPendingChild) { Text("添加", fontSize = 12.sp) }
                                            }
                                        }
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    OutlinedTextField(
                                        value = newSubText,
                                        onValueChange = { newSubText = it },
                                        singleLine = true,
                                        shape = RoundedCornerShape(DesignTokens.card),
                                        placeholder = { Text("添加子任务（回车新增）", fontSize = 13.sp) },
                                        modifier = Modifier.weight(1f)
                                            .focusRequester(newSubFocus)
                                            .onFocusChanged { setInputFocused("newSub", it.isFocused) }
                                            .onPreviewKeyEvent { ev ->
                                            if (ev.shouldCommitOnEnter(newSubText.composition)) {
                                                val clean = newSubText.text.trim()
                                                if (clean.isEmpty() || newSubThrottle.tryAcquire(clean, System.currentTimeMillis())) {
                                                    appendNewSub()
                                                }
                                                true
                                            } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                                                false
                                            } else false
                                        }.trackTextFocus(),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    TextButton(enabled = newSubText.text.isNotBlank(), onClick = { appendNewSub() }) { Text("添加") }
                                }
                            }
                        }

                        // 7. 备注
                        EditorSectionLabel("备注", Modifier.padding(top = 14.dp))
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it },
                            shape = RoundedCornerShape(DesignTokens.card),
                            modifier = Modifier.fillMaxWidth()
                                .onFocusChanged { setInputFocused("note", it.isFocused) }.trackTextFocus(),
                            placeholder = { Text("备注（可选，支持多行说明）") },
                            minLines = 3,
                            maxLines = 6,
                        )

                        // 5. 更多属性（默认折叠；执行状态/跟进日期/清单归属/关联记事）
                        var morePropsExpanded by remember(taskId) { mutableStateOf(relatedNotes.isNotEmpty()) }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(DesignTokens.listRowRadius))
                                .clickable { morePropsExpanded = !morePropsExpanded }
                                .padding(vertical = 5.dp),
                        ) {
                            Text(if (morePropsExpanded) "▾" else "▸", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.width(5.dp))
                            Text("更多属性", fontSize = DesignTokens.body, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (relatedNotes.isNotEmpty() && !morePropsExpanded) {
                                Spacer(Modifier.width(6.dp))
                                Text("关联记事 ${relatedNotes.size}", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                        if (morePropsExpanded) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(DesignTokens.card))
                                    .background(Pal.subtleSurfaceBg(dark).copy(alpha = 0.65f))
                                    .padding(10.dp),
                            ) {
                                if (!hasNotableExecStatus) {
                                    Text("执行状态", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    ) {
                                        listOf(
                                            ProjectMath.TaskExecStatus.TODO to "待处理",
                                            ProjectMath.TaskExecStatus.IN_PROGRESS to "进行中",
                                            ProjectMath.TaskExecStatus.WAITING to "等待反馈",
                                            ProjectMath.TaskExecStatus.DONE to "已完成",
                                        ).forEach { (status, label) ->
                                            val selected = execStatusDraft == status
                                            val accent = when (status) {
                                                ProjectMath.TaskExecStatus.DONE -> Pal.successColor(dark)
                                                ProjectMath.TaskExecStatus.WAITING -> Pal.priorityColor(2L, dark)
                                                ProjectMath.TaskExecStatus.IN_PROGRESS -> MaterialTheme.colorScheme.primary
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                            Box(
                                                Modifier.clip(RoundedCornerShape(DesignTokens.chip))
                                                    .background(if (selected) accent.copy(alpha = if (dark) 0.24f else 0.14f) else MaterialTheme.colorScheme.surface)
                                                    .clickable {
                                                        execStatusDraft = status
                                                        doneDraft = status == ProjectMath.TaskExecStatus.DONE
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                            ) {
                                                Text(label, fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                                Box {
                                    EditorRow(
                                        label = "清单",
                                        value = taskLists.firstOrNull { it._id == selectedListId }?.name ?: "无清单",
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
                                if (relatedNotes.isNotEmpty()) {
                                    Text("关联记事", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        relatedNotes.forEach { noteItem ->
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.fillMaxWidth()
                                                    .clip(RoundedCornerShape(DesignTokens.chip))
                                                    .clickable { onOpenNote?.invoke(noteItem._id) }
                                                    .padding(horizontal = 6.dp, vertical = 5.dp),
                                            ) {
                                                Box(
                                                    Modifier.size(6.dp).clip(CircleShape)
                                                        .background(Candy.iconTint(DomainKind.NOTE, dark)),
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    noteItem.title.ifBlank { "（无标题记事）" },
                                                    fontSize = DesignTokens.body,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                if (onOpenNote != null) {
                                                    Text("打开", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    Text(
                                        "暂无关联记事，可在记事页按标题整理",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                    )
                                }
                            }
                        }
                    }
                    DesktopVerticalScrollbar(dialogScroll)
                }

                HorizontalDivider(
                    Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                )
                val compactFooter = drawer && drawerWidth < 400.dp
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(if (compactFooter) 4.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (existing != null) {
                        if (compactFooter) {
                            DesktopTooltip("删除") {
                                IconButton(
                                    onClick = { confirmDelete = true },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        "删除",
                                        tint = Pal.dangerColor(dark),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            if (existing.done == 0L) {
                                DesktopTooltip("退回想法") {
                                    IconButton(
                                        onClick = ::requestReturnToIdeas,
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            IcIdea,
                                            "退回想法",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        } else {
                            TextButton(
                                onClick = { confirmDelete = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Filled.Delete, null, tint = Pal.dangerColor(dark), modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("删除", color = Pal.dangerColor(dark), maxLines = 1, softWrap = false)
                            }
                            if (existing.done == 0L) {
                                TextButton(
                                    onClick = ::requestReturnToIdeas,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Icon(IcIdea, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("退回想法", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = requestClose,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) { Text("取消", maxLines = 1, softWrap = false) }
                    Button(
                        enabled = title.isNotBlank(),
                        onClick = doSave,
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                    ) { Text("保存", maxLines = 1, softWrap = false) }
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

    if (confirmReturn) {
        AlertDialog(
            onDismissRequest = { confirmReturn = false },
            title = { Text("退回想法前保存修改？") },
            text = { Text("保存后将使用修改后的标题、备注和子任务生成想法。") },
            confirmButton = {
                TextButton(enabled = title.isNotBlank(), onClick = {
                    confirmReturn = false
                    saveDraft(returnToIdeas = true)
                }) { Text("保存并退回") }
            },
            dismissButton = {
                TextButton(onClick = { confirmReturn = false }) { Text("继续编辑") }
                TextButton(onClick = { confirmReturn = false; returnOriginalToIdeas() }) {
                    Text("放弃修改并退回", color = Pal.dangerColor(dark))
                }
            },
        )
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
                    TextButton(onClick = { confirmExit = false; onCancel?.invoke(); onClose() }) { Text("放弃", color = Pal.dangerColor(dark)) }
                }
            },
        )
    }

    if (followUpPick) {
        val today = remember { local(System.currentTimeMillis()).date }
        AlertDialog(
            onDismissRequest = { followUpPick = false },
            title = { Text("等待反馈跟进日期") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        "明天" to today.plus(DatePeriod(days = 1)),
                        "3天后" to today.plus(DatePeriod(days = 3)),
                        "下周" to today.plus(DatePeriod(days = 7)),
                    ).forEach { (label, date) ->
                        TextButton(onClick = {
                            followUpDateDraft = followUpMillisAt(date)
                            followUpPick = false
                        }) { Text(label) }
                    }
                    TextButton(onClick = {
                        followUpPick = false
                        followUpDatePick = true
                    }) { Text("自定义日期…") }
                    if (followUpDateDraft != null) {
                        TextButton(onClick = {
                            followUpDateDraft = null
                            followUpPick = false
                        }) { Text("清除跟进日期", color = Pal.dangerColor(dark)) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { followUpPick = false }) { Text("取消") } },
        )
    }
    if (followUpDatePick) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = PickerDate.localMillisToUtcPickerMillis(
                followUpDateDraft ?: System.currentTimeMillis(),
            ),
        )
        DatePickerDialog(
            onDismissRequest = { followUpDatePick = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { picked ->
                        val d = Instant.fromEpochMilliseconds(picked).toLocalDateTime(TimeZone.UTC).date
                        followUpDateDraft = followUpMillisAt(d)
                    }
                    followUpDatePick = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { followUpDatePick = false }) { Text("取消") } },
        ) { DatePicker(state) }
    }
    if (datePick) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = PickerDate.localMillisToUtcPickerMillis(
                due ?: System.currentTimeMillis(),
            ),
        )
        DatePickerDialog(
            onDismissRequest = { datePick = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { picked ->
                        val d = Instant.fromEpochMilliseconds(picked).toLocalDateTime(TimeZone.UTC).date
                        val pair = TaskTime.shiftToDate(due, end, d, desktopZone)
                        due = pair.due
                        end = pair.end
                        dueTouchedFlag = true
                        endTouchedFlag = true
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
                    dueTouchedFlag = true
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
        var endError by remember { mutableStateOf<String?>(null) }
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
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (useDial) TimePicker(state) else TimeInput(state)
                    endError?.let { msg ->
                        Text(msg, fontSize = 12.sp, color = Pal.dangerColor(dark))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val day = local(due!!).date
                    val picked = day.atTime(LocalTime(state.hour, state.minute)).toInstant(desktopZone).toEpochMilliseconds()
                    if (picked <= due!!) {
                        endError = "结束时间需晚于开始时间（${timeOf(due!!)}）"
                    } else {
                        end = picked
                        endTouchedFlag = true
                        endPick = false
                    }
                }) { Text("确定") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (end != null) {
                        TextButton(onClick = { end = null; endTouchedFlag = true; endPick = false }) { Text("清除", color = Pal.dangerColor(dark)) }
                    }
                    TextButton(onClick = { endPick = false }) { Text("取消") }
                }
            },
        )
    }
    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除待办") },
            text = {
                Text(
                    "将「${title.trim().ifBlank { existing.title }}」移入回收站？可在回收站恢复。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val now = System.currentTimeMillis()
                    ProjectActions.softDeleteMainTask(db, existing._id, now)
                    DesktopApp.bump()
                    onClose()
                }) { Text("删除", color = Pal.dangerColor(dark)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
            },
        )
    }

    pendingSubDelete?.let { (sub, descendants) ->
        AlertDialog(
            onDismissRequest = { pendingSubDelete = null },
            title = { Text("删除子任务") },
            text = { Text("将连同 $descendants 条下级子任务删除？") },
            confirmButton = {
                TextButton(onClick = {
                    pendingSubDelete = null
                    removeDraftSubtree(sub.key)
                }) { Text("删除", color = Pal.dangerColor(dark)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingSubDelete = null }) { Text("取消") }
            },
        )
    }

    if (showReminders) {
        val snapshotReminders = remember { reminders }
        val snapshotTouched = remember { remindersTouchedFlag }
        val options = listOf(
            0 to "准点提醒",
            5 to "提前 5 分钟",
            15 to "提前 15 分钟",
            30 to "提前 30 分钟",
            60 to "提前 1 小时",
            1440 to "提前 1 天",
        )
        AlertDialog(
            onDismissRequest = {
                reminders = snapshotReminders
                remindersTouchedFlag = snapshotTouched
                showReminders = false
            },
            title = { Text("提醒") },
            text = {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(DesignTokens.button))
                            .clickable { reminders = emptyList(); remindersTouchedFlag = true }
                            .padding(horizontal = 4.dp),
                    ) {
                        RadioButton(selected = reminders.isEmpty(), onClick = { reminders = emptyList(); remindersTouchedFlag = true })
                        Spacer(Modifier.width(6.dp))
                        Text("不提醒", fontSize = 14.sp)
                    }
                    options.forEach { (minutes, label) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(DesignTokens.button))
                                .clickable {
                                    reminders = if (minutes in reminders) {
                                        reminders - minutes
                                    } else {
                                        (reminders + minutes).distinct().sorted()
                                    }
                                    remindersTouchedFlag = true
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
                    reminders = snapshotReminders
                    remindersTouchedFlag = snapshotTouched
                    showReminders = false
                }) { Text("取消") }
            },
        )
    }
    if (showNewProjectDialog) {
        ProjectEditorDialog(
            projectId = null,
            dark = dark,
            onSaved = { newId ->
                projectOptions = db.yiqi.projectsQueries.selectAliveProjects().executeAsList()
                projectId = newId
                projectTouchedFlag = true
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

/**
 * 既有任务保存入口（真实 Compose 保存按钮最终调用）：
 * - 主任务走 [TaskEditMerge] 字段级合并，未触碰字段取库内最新值、无变化零写入；
 * - 子任务走 [SubtaskEditing] 快照差分，不删除并发新增、不覆盖并发修改。
 */
private fun saveTaskMerged(
    existing: Tasks,
    patch: TaskEditPatch,
    subsBaseline: SubtaskBaseline?,
    subs: List<SubDraft>,
    sourceIdeaId: Long? = null,
    allowDropAttachments: Boolean = true,
): Boolean {
    val db = DesktopApp.db
    val now = System.currentTimeMillis()
    if (TaskEditMerge.apply(db, existing._id, patch, now) == null) return false
    val edits = orderedDraftTree(subs).map { (s, _) ->
        SubtaskEdit(
            key = s.key,
            parentKey = s.parentKey,
            existingId = s.existingId,
            title = s.title.trim(),
            done = s.done,
            priority = Pal.normalizePriority(s.priority),
        )
    }
    SubtaskEditing.saveEditor(db, existing._id, subsBaseline, edits, now)
    return true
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
    done: Boolean = false,
    execStatus: Long = ProjectMath.TaskExecStatus.TODO,
    followUpDate: Long? = null,
) {
    val db = DesktopApp.db
    val now = System.currentTimeMillis()
    fun replaceSubs(taskId: Long) {
        // 兼容旧调用入口：以保存时快照为基线（不删除未提交行），新草稿按临时键建立层级
        val baseline = SubtaskEditing.capture(db, taskId)
        val edits = orderedDraftTree(subs).map { (s, _) ->
            SubtaskEdit(
                key = s.key,
                parentKey = s.parentKey,
                existingId = s.existingId,
                title = s.title,
                done = s.done,
                priority = Pal.normalizePriority(s.priority),
            )
        }
        SubtaskEditing.save(db, taskId, baseline, edits, now, legacyDraft = false)
    }
    if (existing != null) {
        db.yiqi.transaction {
            db.yiqi.tasksQueries.updateTaskWithProject(title, note, priority, due, end, listId, projectId, now, existing._id)
            if (done && existing.done == 0L) {
                db.yiqi.tasksQueries.markCompleted(now, now, existing._id)
            } else if (!done && existing.done != 0L) {
                db.yiqi.tasksQueries.unmarkTask(now, existing._id)
            }
            val finalExec = if (done) ProjectMath.TaskExecStatus.DONE else ProjectMath.TaskExecStatus.normalize(execStatus, 0L)
            db.yiqi.tasksQueries.setTaskExecStatus(
                exec_status = finalExec,
                done = if (done) 1L else 0L,
                completed = if (done) (existing.completed ?: now) else null,
                updated_at = now,
                _id = existing._id,
            )
            if (followUpDate != existing.follow_up_date) {
                db.yiqi.tasksQueries.setTaskFollowUpDate(followUpDate, now, existing._id)
            }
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
            val sanitizedReminders = if (due != null) reminders.distinct().sorted() else emptyList()
            val convertedId = if (sourceIdeaId != null) {
                IdeaActions.convertIdeaToTask(
                    db = db,
                    ideaId = sourceIdeaId,
                    dueMillis = due,
                    endMillis = end,
                    priority = priority,
                    reminders = sanitizedReminders,
                    allowDropAttachments = allowDropAttachments,
                    projectId = projectId,
                    nowMillis = now,
                    taskUuid = uuid,
                )
            } else null
            if (convertedId != null) {
                // 转换以编辑器里最终确认的标题/备注/清单/项目覆盖想法原文；
                // 提醒已在 convertIdeaToTask 内按 sanitizedReminders 一次落库，避免重复软删重建墓碑
                db.yiqi.tasksQueries.updateTaskWithProject(title, note, priority, due, end, listId, projectId, now, convertedId)
                replaceSubs(convertedId)
            } else if (projectId != null) {
                // 新建项目主任务：sort = max + 1；待排期（due = null）不写提醒
                val sort = (db.yiqi.tasksQueries.selectMaxSortInProject(projectId).executeAsOneOrNull()?.MAX ?: 0L) + 1L
                db.yiqi.tasksQueries.insertProjectTask(title, note, priority, now, due, end, projectId, sort, uuid, now)
                val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
                if (due != null && reminders.isNotEmpty()) Reminds.replace(db, id, reminders)
                val finalExec = if (done) ProjectMath.TaskExecStatus.DONE else ProjectMath.TaskExecStatus.normalize(execStatus, 0L)
                if (finalExec != ProjectMath.TaskExecStatus.TODO || followUpDate != null) {
                    db.yiqi.tasksQueries.setTaskExecStatus(
                        exec_status = finalExec,
                        done = if (done) 1L else 0L,
                        completed = if (done) now else null,
                        updated_at = now,
                        _id = id,
                    )
                    if (followUpDate != null) db.yiqi.tasksQueries.setTaskFollowUpDate(followUpDate, now, id)
                }
                replaceSubs(id)
            } else {
                db.yiqi.tasksQueries.insertOneOff(title, note, priority, 0, now, due!!, end, listId, uuid, now)
                val id = db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
                if (reminders.isNotEmpty()) Reminds.replace(db, id, reminders)
                val finalExec = if (done) ProjectMath.TaskExecStatus.DONE else ProjectMath.TaskExecStatus.normalize(execStatus, 0L)
                if (finalExec != ProjectMath.TaskExecStatus.TODO || followUpDate != null) {
                    db.yiqi.tasksQueries.setTaskExecStatus(
                        exec_status = finalExec,
                        done = if (done) 1L else 0L,
                        completed = if (done) now else null,
                        updated_at = now,
                        _id = id,
                    )
                    if (followUpDate != null) db.yiqi.tasksQueries.setTaskFollowUpDate(followUpDate, now, id)
                }
                replaceSubs(id)
            }
        }
    }
}

@Composable
private fun EditorSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.outline,
        modifier = modifier.padding(bottom = 4.dp),
    )
}

@Composable
private fun QuickDateChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(DesignTokens.chip)
    Box(
        modifier = Modifier
            .clip(shape)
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
                shape = shape,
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
private fun EditorRow(
    label: String,
    value: String,
    leadingDotColor: Color? = null,
    valueColor: Color? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(DesignTokens.button)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clip(shape)
            .background(
                when {
                    focused -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                    hovered -> MaterialTheme.colorScheme.surfaceContainerLow
                    else -> Color.Transparent
                }
            )
            .then(
                if (focused) Modifier.border(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), shape)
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
        Text(label, fontSize = DesignTokens.body, color = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.weight(1f))
        if (leadingDotColor != null) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(leadingDotColor))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            value,
            fontSize = DesignTokens.body,
            color = valueColor ?: MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
