@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.github.wufei.yiqi.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.PickerDate
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.QuickAdd
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.SubtaskBaseline
import io.github.wufei.yiqi.core.SubtaskEdit
import io.github.wufei.yiqi.core.SubtaskEditing
import io.github.wufei.yiqi.core.TaskDraftRecovery
import io.github.wufei.yiqi.core.TaskEditMerge
import io.github.wufei.yiqi.core.TaskEditPatch
import io.github.wufei.yiqi.notes.IdeaActions
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private data class SubDraft(
    val uid: String = UUID.randomUUID().toString(),
    val title: String,
    val done: Boolean = false,
    val existingId: Long? = null,
    val parentId: Long? = null,
    val parentUid: String? = null,
    val priority: Long = 0L,
    val uuid: String? = null,
)

/** 纯迭代防环扁平化编辑器子任务草稿树。 */
private fun flattenSubDrafts(drafts: List<SubDraft>): List<Pair<SubDraft, Int>> {
    if (drafts.isEmpty()) return emptyList()
    val byUid = drafts.associateBy { it.uid }
    val idToUid = drafts.mapNotNull { d -> d.existingId?.let { it to d.uid } }.toMap()
    val children = HashMap<String?, MutableList<SubDraft>>()
    for (d in drafts) {
        val rawParent = d.parentUid?.takeIf { it != d.uid && it in byUid }
            ?: d.parentId?.let { idToUid[it] }?.takeIf { it != d.uid && it in byUid }
        children.getOrPut(rawParent) { ArrayList() }.add(d)
    }
    val out = ArrayList<Pair<SubDraft, Int>>(drafts.size)
    val visited = HashSet<String>(drafts.size)
    val stack = ArrayDeque<Pair<SubDraft, Int>>()
    val roots = children[null].orEmpty()
    for (i in roots.indices.reversed()) {
        stack.addLast(roots[i] to 0)
    }
    while (stack.isNotEmpty()) {
        val (node, depth) = stack.removeLast()
        if (!visited.add(node.uid)) continue
        out.add(node to depth)
        val kids = children[node.uid].orEmpty()
        for (i in kids.indices.reversed()) {
            if (kids[i].uid !in visited) stack.addLast(kids[i] to (depth + 1))
        }
    }
    for (d in drafts) {
        if (visited.add(d.uid)) out.add(d to 0)
    }
    return out
}

/** 收集某草稿及其全部后代 uid（迭代式防环）。 */
private fun collectSubDraftSubtreeUids(drafts: List<SubDraft>, rootUid: String): Set<String> {
    val idToUid = drafts.mapNotNull { d -> d.existingId?.let { it to d.uid } }.toMap()
    val children = HashMap<String?, MutableList<SubDraft>>()
    for (d in drafts) {
        val pUid = d.parentUid ?: d.parentId?.let { idToUid[it] }
        children.getOrPut(pUid) { ArrayList() }.add(d)
    }
    val doomed = HashSet<String>()
    val q = ArrayDeque<String>()
    q.addLast(rootUid)
    doomed.add(rootUid)
    while (q.isNotEmpty()) {
        val cur = q.removeFirst()
        for (c in children[cur].orEmpty()) {
            if (doomed.add(c.uid)) q.addLast(c.uid)
        }
    }
    return doomed
}

/** 默认今天排期时间戳（今天下一个整点，至少 09:00、至多 23:00）。 */
internal fun defaultTodayDueMillis(nowMillis: Long = System.currentTimeMillis()): Long {
    val now = Ui.local(nowMillis)
    val hour = if (now.hour >= 9) (now.hour + 1).coerceAtMost(23) else 9
    return now.date.atTime(hour, 0).toInstant(Ui.zone).toEpochMilliseconds()
}

/**
 * 共用待办详情：新增、修改、备注、子任务、固定日期与时段、优先级、提醒。
 * - 四域收敛：强制 `due != null`（新建与遗留无日期待办均默认今天），移除重复规则 UI；
 * - 已有待办提供「退回想法」（`IdeaActions.returnTaskToIdea`）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditorSheet(
    dark: Boolean,
    taskId: Long?,
    prefillDue: Long?,
    prefillPriority: Long? = null,
    prefillProjectId: Long? = null,
    dataVersion: Int,
    onBump: () -> Unit,
    onClose: () -> Unit,
) {
    val app = LocalContext.current.app
    val existing = remember(taskId, dataVersion) {
        taskId?.let { app.db.yiqi.tasksQueries.selectTaskById(it).executeAsOneOrNull() }
    }
    val activeProjects = remember(dataVersion) {
        app.db.yiqi.projectsQueries.selectActiveProjects().executeAsList()
    }
    val draft = remember(taskId) { EditorDraft(app, "task:" + (taskId ?: "new")) }
    val restored = draft.restored
    val originalReminders = remember(taskId) {
        existing?.let { Reminds.load(app.db, it._id) } ?: listOf(0)
    }
    val originalSubs = remember(taskId) {
        existing?.let {
            val rows = app.db.yiqi.subsQueries.selectForTask(it._id).executeAsList()
            val idToUid = rows.associate { sub ->
                sub._id to (sub.uuid?.takeIf { u -> u.isNotBlank() } ?: "sub-${sub._id}")
            }
            rows.map { sub ->
                SubDraft(
                    uid = idToUid[sub._id]!!,
                    title = sub.title,
                    done = sub.done != 0L,
                    existingId = sub._id,
                    parentId = sub.parent_id,
                    parentUid = sub.parent_id?.let { pid -> idToUid[pid] },
                    priority = sub.priority,
                    uuid = sub.uuid,
                )
            }
        } ?: emptyList()
    }
    val liveSubsBaseline = remember(taskId) {
        existing?.let { SubtaskEditing.capture(app.db, it._id) }
    }
    // 打开时主任务快照（用于已保存草稿恢复后继续识别「用户真正改过」的字段）
    val initialTaskSnapshot = remember(taskId) { existing }
    val recovered = remember(taskId) {
        restored?.let { TaskDraftRecovery.restore(it.toString(), liveSubsBaseline ?: SubtaskBaseline(emptyMap())) }
    }
    val subsBaseline = recovered?.baseline ?: liveSubsBaseline
    fun draftLong(key: String, fallback: Long?): Long? =
        if (recovered == null) fallback else recovered.nullableLong(key, fallback)
    val initialDue = remember(taskId, existing, prefillDue, prefillProjectId) {
        when {
            existing != null -> existing.due
            prefillDue != null -> prefillDue
            // 在项目里新建：默认待排期（due=null 不挂提醒）
            prefillProjectId != null -> null
            else -> defaultTodayDueMillis()
        }
    }
    var title by remember(taskId) { mutableStateOf(restored?.optString("title") ?: existing?.title.orEmpty()) }
    var note by remember(taskId) { mutableStateOf(restored?.optString("note") ?: existing?.note.orEmpty()) }
    var due by remember(taskId) {
        mutableStateOf(draftLong("due", initialDue))
    }
    var end by remember(taskId) {
        mutableStateOf(
            draftLong("end", existing?.end)?.takeIf { it > 0L }
        )
    }
    val initialPriority = remember(taskId, existing, prefillPriority) {
        existing?.priority ?: prefillPriority ?: 0L
    }
    var priority by remember(taskId, prefillPriority) { mutableStateOf(restored?.optLong("priority") ?: initialPriority) }
    val listId = existing?.list_id
    val initialProjectId = remember(taskId) { existing?.project_id ?: prefillProjectId }
    var projectId by remember(taskId) {
        mutableStateOf(draftLong("projectId", initialProjectId))
    }
    var showProjectPick by remember { mutableStateOf(false) }
    var reminders by remember(taskId) {
        mutableStateOf(
            restored?.optJSONArray("reminders")?.let { values ->
                List(values.length()) { values.getInt(it) }
            } ?: originalReminders,
        )
    }
    var subs by remember(taskId) {
        mutableStateOf(
            recovered?.edits?.let { edits ->
                val idToUid = edits.mapNotNull { e -> e.existingId?.let { it to e.key } }.toMap()
                edits.map { step ->
                    SubDraft(
                        uid = step.key,
                        title = step.title,
                        done = step.done,
                        existingId = step.existingId,
                        parentId = step.parentId,
                        parentUid = step.parentKey ?: step.parentId?.let { idToUid[it] },
                        priority = step.priority,
                        uuid = step.existingId?.let { liveSubsBaseline?.rows?.get(it)?.uuid },
                    )
                }
            } ?: originalSubs,
        )
    }
    var newSubTitle by remember(taskId) { mutableStateOf(restored?.optString("newSubTitle").orEmpty()) }
    var newSubParentUid by remember(taskId) { mutableStateOf<String?>(null) }
    // 恢复草稿时优先使用草稿保存的编辑起点；已有任务始终冻结打开快照避免后台同步污染 TaskEditMerge 基线；新建时以初始预填值为基线
    val defaultBaseDue = if (initialTaskSnapshot != null) initialTaskSnapshot.due else initialDue
    val defaultBaseEnd = if (initialTaskSnapshot != null) initialTaskSnapshot.end else null
    val defaultBasePriority = if (initialTaskSnapshot != null) initialTaskSnapshot.priority else initialPriority
    val defaultBaseProjectId = if (initialTaskSnapshot != null) initialTaskSnapshot.project_id else initialProjectId
    val baseTitle = restored?.optString("baseTitle", initialTaskSnapshot?.title.orEmpty())
        ?: initialTaskSnapshot?.title.orEmpty()
    val baseNote = restored?.optString("baseNote", initialTaskSnapshot?.note.orEmpty())
        ?: initialTaskSnapshot?.note.orEmpty()
    val baseDue = draftLong("baseDue", defaultBaseDue)
    val baseEnd = draftLong("baseEnd", defaultBaseEnd)
    val basePriority = draftLong("basePriority", defaultBasePriority)
    val baseProjectId = draftLong("baseProjectId", defaultBaseProjectId)
    val baseReminders = restored?.optJSONArray("baseReminders")?.let { values ->
        List(values.length()) { values.getInt(it) }
    } ?: originalReminders
    val baseDone = if (restored != null) restored.optBoolean("baseDone", false) else (initialTaskSnapshot?.done ?: 0L) != 0L
    val baseExecStatus = restored?.takeIf { it.has("baseExecStatus") && !it.isNull("baseExecStatus") }?.optLong("baseExecStatus")
        ?: ProjectMath.TaskExecStatus.normalize(initialTaskSnapshot?.exec_status ?: 0L, initialTaskSnapshot?.done ?: 0L)
    val baseFollowUpDate = draftLong("baseFollowUpDate", initialTaskSnapshot?.follow_up_date)
    var execStatus by remember(taskId) {
        mutableStateOf(
            restored?.takeIf { it.has("execStatus") && !it.isNull("execStatus") }?.optLong("execStatus")
                ?: baseExecStatus,
        )
    }
    var followUpDate by remember(taskId) {
        mutableStateOf(draftLong("followUpDate", baseFollowUpDate))
    }
    // 用户显式触碰标记：重新选回原值/「无项目」也算主动意图
    var projectTouchedFlag by remember(taskId) { mutableStateOf(false) }
    var dueTouchedFlag by remember(taskId) { mutableStateOf(false) }
    var endTouchedFlag by remember(taskId) { mutableStateOf(false) }
    var priorityTouchedFlag by remember(taskId) { mutableStateOf(false) }
    var remindersTouchedFlag by remember(taskId) { mutableStateOf(false) }
    var execTouchedFlag by remember(taskId) { mutableStateOf(false) }
    var followUpTouchedFlag by remember(taskId) { mutableStateOf(false) }
    val draftFieldsDiffer = title != baseTitle || note != baseNote ||
        due != baseDue || end != baseEnd || priority != basePriority ||
        projectId != baseProjectId ||
        execStatus != baseExecStatus || followUpDate != baseFollowUpDate ||
        reminders != baseReminders || newSubTitle.isNotEmpty() ||
        subs.map { listOf(it.uid, it.existingId, it.parentId, it.parentUid, it.title, it.done, it.priority, it.uuid) } !=
        originalSubs.map { listOf(it.uid, it.existingId, it.parentId, it.parentUid, it.title, it.done, it.priority, it.uuid) }
    val hasDraft = restored != null || draftFieldsDiffer
    fun subsBaseJson(): JSONArray = JSONArray().apply {
        subsBaseline?.rows?.values?.sortedWith(compareBy({ it.sort }, { it.id }))?.forEach { row ->
            put(
                JSONObject()
                    .put("id", row.id)
                    .put("uuid", row.uuid ?: JSONObject.NULL)
                    .put("parentId", row.parentId ?: JSONObject.NULL)
                    .put("title", row.title)
                    .put("done", row.done)
                    .put("priority", row.priority)
                    .put("sort", row.sort),
            )
        }
    }
    val payload = JSONObject().put("title", title).put("note", note)
        .put("due", due ?: JSONObject.NULL).put("end", end ?: JSONObject.NULL)
        .put("priority", priority).put("reminders", JSONArray(reminders))
        .put("projectId", projectId ?: JSONObject.NULL)
        .put("execStatus", execStatus)
        .put("followUpDate", followUpDate ?: JSONObject.NULL)
        .put("newSubTitle", newSubTitle)
        .put("baseTitle", baseTitle).put("baseNote", baseNote)
        .put("baseDue", baseDue ?: JSONObject.NULL).put("baseEnd", baseEnd ?: JSONObject.NULL)
        .put("basePriority", basePriority)
        .put("baseProjectId", baseProjectId ?: JSONObject.NULL)
        .put("baseReminders", JSONArray(baseReminders))
        .put("baseDone", baseDone)
        .put("baseExecStatus", baseExecStatus)
        .put("baseFollowUpDate", baseFollowUpDate ?: JSONObject.NULL)
        .put("subsBase", subsBaseJson())
        .put("subs", JSONArray().apply {
            subs.forEach {
                put(
                    JSONObject()
                        .put("uid", it.uid)
                        .put("title", it.title)
                        .put("done", it.done)
                        .put("existingId", it.existingId ?: JSONObject.NULL)
                        .put("parentId", it.parentId ?: JSONObject.NULL)
                        .put("parentKey", it.parentUid ?: JSONObject.NULL)
                        .put("priority", it.priority)
                        .put("uuid", it.uuid ?: JSONObject.NULL),
                )
            }
        })
    SideEffect { draft.write(if (hasDraft) payload else null) }
    var confirmExit by remember { mutableStateOf(false) }
    var confirmReturnIdea by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    val currentHasDraft by rememberUpdatedState(hasDraft)
    var noteExpanded by rememberSaveable(taskId) { mutableStateOf(note.isNotBlank()) }
    var subsExpanded by rememberSaveable(taskId) { mutableStateOf(subs.isNotEmpty() || newSubTitle.isNotBlank()) }

    var showDatePick by remember { mutableStateOf(false) }
    var showTimePick by remember { mutableStateOf(false) }
    var showEndPick by remember { mutableStateOf(false) }
    var showPriority by remember { mutableStateOf(false) }
    var showReminders by remember { mutableStateOf(false) }
    var showExecStatus by remember { mutableStateOf(false) }
    var showFollowUp by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // 新建时标题里带日期/优先级但没点「应用」：保存前先确认，避免解析结果被静默丢弃
    var confirmParse by remember { mutableStateOf(false) }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(taskId) {
        if (taskId == null) {
            kotlinx.coroutines.delay(150)
            titleFocus.requestFocus()
        }
    }

    fun reschedule() = Reminders.rescheduleAll(app)

    fun addSubDraft() {
        val clean = newSubTitle.trim()
        if (clean.isNotEmpty()) {
            val parent = newSubParentUid?.takeIf { p -> subs.any { it.uid == p } }
            subs = subs + SubDraft(title = clean, done = false, parentUid = parent)
            newSubTitle = ""
            newSubParentUid = null
        }
    }

    fun persistCurrentTask(): Boolean {
        val finalSubs = buildList {
            subs.forEach { s ->
                val t = s.title.trim()
                if (t.isNotEmpty()) add(s.copy(title = t))
            }
            val pending = newSubTitle.trim()
            if (pending.isNotEmpty()) {
                val parent = newSubParentUid?.takeIf { p -> subs.any { it.uid == p } }
                add(SubDraft(title = pending, done = false, parentUid = parent))
            }
        }
        // 无项目普通待办维持四域口径：必须排期；项目主任务允许待排期（due=null 不写提醒）
        val effectiveDue = when {
            due != null -> due
            projectId == null -> defaultTodayDueMillis()
            else -> null
        }
        val execChanged = execTouchedFlag || execStatus != baseExecStatus
        val outcome = runCatching {
            val patch = if (existing != null) {
                TaskEditPatch(
                    title = title.trim(),
                    titleTouched = title.trim() != baseTitle,
                    note = note.trim(),
                    noteTouched = note.trim() != baseNote,
                    priority = priority,
                    priorityTouched = priorityTouchedFlag || priority != basePriority,
                    due = due,
                    dueTouched = dueTouchedFlag || due != baseDue,
                    end = end,
                    endTouched = endTouchedFlag || end != baseEnd,
                    listId = listId,
                    listTouched = false,
                    projectId = projectId,
                    projectTouched = projectTouchedFlag || projectId != baseProjectId,
                    done = if (execChanged) execStatus == ProjectMath.TaskExecStatus.DONE else baseDone,
                    doneTouched = execChanged,
                    execStatus = execStatus,
                    execTouched = execChanged,
                    followUpDate = followUpDate,
                    followUpTouched = followUpTouchedFlag || followUpDate != baseFollowUpDate,
                    reminders = reminders,
                    remindersTouched = remindersTouchedFlag || reminders != baseReminders,
                )
            } else null
            saveTask(
                app = app,
                existing = existing,
                title = title.trim(),
                note = note.trim(),
                priority = priority,
                due = if (existing != null) due else effectiveDue,
                end = end,
                listId = listId,
                projectId = projectId,
                reminders = reminders,
                subs = finalSubs,
                patch = patch,
                subsBaseline = if (existing != null) subsBaseline else null,
                execStatus = execStatus,
                followUpDate = followUpDate,
            )
            reschedule()
        }
        return outcome.onSuccess {
            saveError = null
        }.onFailure {
            saveError = "保存失败，请重试"
        }.isSuccess
    }

    fun performSave() {
        if (persistCurrentTask()) {
            onBump()
            draft.clear()
            onClose()
        }
    }

    fun executeReturnToIdea() {
        if (existing == null) return
        IdeaActions.returnTaskToIdea(app.db, existing._id, System.currentTimeMillis())
        reschedule()
        onBump()
        draft.clear()
        onClose()
    }

    ModalBottomSheet(
        onDismissRequest = { if (currentHasDraft) confirmExit = true else onClose() },
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = {
                if (it == SheetValue.Hidden && currentHasDraft) {
                    confirmExit = true
                    false
                } else true
            },
        ),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { ToySheetDragHandle() },
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            BackHandler { if (currentHasDraft) confirmExit = true else onClose() }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.weight(1f).padding(bottom = 10.dp)) {
                    Text(
                        if (existing == null) "新建待办" else "编辑待办",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (restored != null) Text(
                        "已恢复上次草稿", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                // 右上角自然漂浮的小云朵，与标题同一视觉水平线
                SheetPeekMascot(kind = ToyKind.SKY)
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (dark) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f) else Toy.inputFill,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    BasicTextField(
                        value = title,
                        onValueChange = { title = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(titleFocus),
                        textStyle = TextStyle(
                            fontSize = 17.sp,
                            lineHeight = 23.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        singleLine = true,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { inner ->
                            Box(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                                if (title.isEmpty()) {
                                    Text(
                                        "写下要做的事…",
                                        fontSize = 17.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }
                val projectOptions = remember(activeProjects) {
                    activeProjects.map { QuickAdd.ProjectOption(it._id, it.title) }
                }
                val parsed = remember(title, existing, projectOptions) {
                    if (existing == null && title.isNotBlank()) {
                        QuickAdd.parseRich(title, System.currentTimeMillis(), Ui.zone, projects = projectOptions)
                    } else null
                }
                val hasMatchedProject = parsed?.projectMention?.state == QuickAdd.ProjectMatchState.MATCHED
                if (parsed != null && (parsed.due > 0L || parsed.priority > 0 || hasMatchedProject) && parsed.title.isNotBlank()) {
                    val hintParts = buildList {
                        if (parsed.summary.isNotBlank()) add(parsed.summary)
                        if (hasMatchedProject) add("#${parsed.projectMention.matchedProjectTitle}")
                    }.joinToString(" · ")
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 8.dp).fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f))
                            .clickable {
                                title = parsed.title
                                if (parsed.due > 0L) { due = parsed.due; dueTouchedFlag = true }
                                if (parsed.end > 0L) { end = parsed.end; endTouchedFlag = true }
                                else if (parsed.due > 0L) { end = null; endTouchedFlag = true }
                                if (parsed.priority > 0) { priority = parsed.priority.toLong(); priorityTouchedFlag = true }
                                if (hasMatchedProject) {
                                    projectId = parsed.projectMention.matchedProjectId
                                    projectTouchedFlag = true
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            "识别：$hintParts",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "应用",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                fun applyQuickDay(daysOffset: Int) {
                    val now = Ui.local(System.currentTimeMillis())
                    val target = now.date.plus(DatePeriod(days = daysOffset))
                    // 待排期（due=null）首次排期：默认取今天下一个整点的时间基准
                    val base = due?.let { Ui.local(it) } ?: Ui.local(defaultTodayDueMillis())
                    val newDue = target.atTime(base.hour, base.minute).toInstant(Ui.zone).toEpochMilliseconds()
                    due = newDue
                    dueTouchedFlag = true
                    if (end != null && end!! <= newDue) { end = null; endTouchedFlag = true }
                }
                val today = Ui.local(System.currentTimeMillis()).date
                val dueDate = due?.let { Ui.local(it).date }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    DayPill("今天", dueDate == today) { applyQuickDay(0) }
                    DayPill("明天", dueDate == today.plus(DatePeriod(days = 1))) { applyQuickDay(1) }
                    DayPill("下周", dueDate == today.plus(DatePeriod(days = 7))) { applyQuickDay(7) }
                    DayPill(
                        "选日期",
                        due != null && dueDate != today && dueDate != today.plus(DatePeriod(days = 1)) && dueDate != today.plus(DatePeriod(days = 7)),
                    ) { showDatePick = true }
                    // 项目主任务开放「暂不排期」：due=null 不写提醒，只出现在项目视图
                    if (projectId != null) {
                        DayPill("暂不排期", due == null) { due = null; end = null; dueTouchedFlag = true; endTouchedFlag = true }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = Pal.softCardBorder(MaterialTheme.colorScheme),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
                        EditorRow("开始时间", due?.let { Ui.dateHead(it) + " " + Ui.time(it) } ?: "暂不排期") {
                            if (due == null) { due = defaultTodayDueMillis(); dueTouchedFlag = true }
                            showTimePick = true
                        }
                        EditorRow("结束时间", end?.let { Ui.time(it) } ?: (if (due == null) "先排开始时间" else "可选"), enabled = due != null) { showEndPick = true }
                    }
                }

                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val currentProject = activeProjects.firstOrNull { it._id == projectId }
                    EditorToolPill(
                        label = currentProject?.title ?: "所属项目",
                        active = projectId != null,
                        icon = currentProject?.let { listIcon(it.icon) } ?: Icons.AutoMirrored.Filled.List,
                        iconTint = currentProject?.let { Pal.paint(Color(it.color.toInt()), dark) },
                        onClick = { showProjectPick = true },
                    )
                    EditorToolPill(
                        label = when {
                            priority == 2L -> "优先级·中"
                            priority == 3L -> "优先级·高"
                            else -> "优先级"
                        },
                        active = priority > 0L,
                        icon = Icons.Filled.Star,
                        iconTint = if (priority > 0L) Pal.priorityInk(priority, dark) else null,
                        onClick = { showPriority = true },
                    )
                    EditorToolPill(
                        label = "备注",
                        active = note.isNotBlank() || noteExpanded,
                        icon = Icons.Filled.Edit,
                        onClick = { noteExpanded = !noteExpanded },
                    )
                    EditorToolPill(
                        label = if (subs.isEmpty()) "子任务" else "子任务 ${subs.count { it.done }}/${subs.size}",
                        active = subs.isNotEmpty() || subsExpanded,
                        icon = Icons.AutoMirrored.Filled.List,
                        onClick = { subsExpanded = !subsExpanded },
                    )
                    EditorToolPill(
                        label = when {
                            reminders.isEmpty() -> "不提醒"
                            reminders.size > 1 -> "提醒 ${reminders.size} 个"
                            else -> "提醒 · ${Reminds.name(reminders.first())}"
                        },
                        active = reminders.isNotEmpty(),
                        icon = Icons.Filled.Notifications,
                        onClick = { showReminders = true },
                    )
                    EditorToolPill(
                        label = "状态 · ${execStatusLabel(execStatus)}",
                        active = execStatus != ProjectMath.TaskExecStatus.TODO,
                        iconTint = execStatusTint(execStatus, dark).second,
                        onClick = { showExecStatus = true },
                    )
                    if (execStatus == ProjectMath.TaskExecStatus.WAITING || followUpDate != null) {
                        EditorToolPill(
                            label = followUpDate?.let { "跟进 · ${followUpDateText(it)}" } ?: "设跟进日",
                            active = followUpDate != null,
                            onClick = { showFollowUp = true },
                        )
                    }
                }
                if (noteExpanded) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (dark) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f) else Toy.inputFill,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        BasicTextField(
                            value = note,
                            onValueChange = { note = it },
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = TextStyle(
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            minLines = 2,
                            maxLines = 5,
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            decorationBox = { inner ->
                                Box(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                    if (note.isEmpty()) {
                                        Text(
                                            "补充说明或细节…",
                                            fontSize = 14.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        )
                                    }
                                    inner()
                                }
                            },
                        )
                    }
                }

                if (subsExpanded) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val flatSubs = remember(subs) { flattenSubDrafts(subs) }
                            flatSubs.forEach { (sub, depth) ->
                                val idx = subs.indexOfFirst { it.uid == sub.uid }
                                if (idx < 0) return@forEach
                                // 同级兄弟：按规范化 parentUid 分组，上移/下移只在同父节点内交换，绝不跨分支乱换
                                fun normalizedParentUid(d: SubDraft): String? =
                                    d.parentUid ?: d.parentId?.let { pid -> subs.firstOrNull { it.existingId == pid }?.uid }
                                val myParentUid = normalizedParentUid(sub)
                                val siblingIndices = subs.indices.filter { i -> normalizedParentUid(subs[i]) == myParentUid }
                                val siblingPos = siblingIndices.indexOf(idx)
                                val prevSiblingIdx = siblingIndices.getOrNull(siblingPos - 1)
                                val nextSiblingIdx = siblingIndices.getOrNull(siblingPos + 1)
                                key(sub.uid) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                            .padding(start = (depth.coerceAtMost(4) * 16).dp),
                                    ) {
                                        if (depth > 0) {
                                            Box(
                                                Modifier.width(2.dp).height(28.dp)
                                                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(1.dp)),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Checkbox(
                                            checked = sub.done,
                                            onCheckedChange = { checked ->
                                                subs = subs.toMutableList().apply { this[idx] = sub.copy(done = checked) }
                                            },
                                        )
                                        OutlinedTextField(
                                            value = sub.title,
                                            onValueChange = { v ->
                                                subs = subs.toMutableList().apply { this[idx] = sub.copy(title = v) }
                                            },
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp),
                                            singleLine = true,
                                            placeholder = { Text("子任务内容", fontSize = 13.sp) },
                                        )
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        if (depth > 4) {
                                            Text(
                                                "L${depth + 1}",
                                                fontSize = 10.5.sp,
                                                color = MaterialTheme.colorScheme.outline,
                                                modifier = Modifier.padding(end = 4.dp),
                                            )
                                        }
                                        TextButton(
                                            onClick = {
                                                val nextPrio = when (sub.priority) {
                                                    0L -> 2L
                                                    2L -> 3L
                                                    else -> 0L
                                                }
                                                subs = subs.toMutableList().apply { this[idx] = sub.copy(priority = nextPrio) }
                                            },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                        ) {
                                            Text(
                                                when (sub.priority) { 3L -> "高"; 2L -> "中"; else -> "优先级" },
                                                fontSize = 11.5.sp,
                                                color = if (sub.priority > 0L) Pal.priorityInk(sub.priority, dark) else MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        TextButton(
                                            onClick = { newSubParentUid = sub.uid },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                        ) { Text("+下级", fontSize = 11.5.sp) }
                                        if (subs.size > 1) {
                                            IconButton(
                                                onClick = {
                                                    if (prevSiblingIdx != null) {
                                                        subs = subs.toMutableList().apply {
                                                            val tmp = this[prevSiblingIdx]
                                                            this[prevSiblingIdx] = this[idx]
                                                            this[idx] = tmp
                                                        }
                                                    }
                                                },
                                                enabled = prevSiblingIdx != null,
                                                modifier = Modifier.size(36.dp),
                                            ) { Icon(Icons.Filled.KeyboardArrowUp, "上移", Modifier.size(16.dp)) }
                                            IconButton(
                                                onClick = {
                                                    if (nextSiblingIdx != null) {
                                                        subs = subs.toMutableList().apply {
                                                            val tmp = this[nextSiblingIdx]
                                                            this[nextSiblingIdx] = this[idx]
                                                            this[idx] = tmp
                                                        }
                                                    }
                                                },
                                                enabled = nextSiblingIdx != null,
                                                modifier = Modifier.size(36.dp),
                                            ) { Icon(Icons.Filled.KeyboardArrowDown, "下移", Modifier.size(16.dp)) }
                                        }
                                        IconButton(
                                            onClick = {
                                                val doomed = collectSubDraftSubtreeUids(subs, sub.uid)
                                                subs = subs.filterNot { it.uid in doomed }
                                                if (newSubParentUid in doomed) newSubParentUid = null
                                            },
                                            modifier = Modifier.size(36.dp),
                                        ) {
                                            Icon(Icons.Filled.Close, "删除子任务", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                            newSubParentUid?.let { pUid ->
                                val parentName = subs.firstOrNull { it.uid == pUid }?.title.orEmpty()
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                ) {
                                    Text(
                                        "作为「${parentName.take(14)}」的下级添加",
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = { newSubParentUid = null }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                                        Text("取消", fontSize = 11.5.sp)
                                    }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                OutlinedTextField(
                                    value = newSubTitle,
                                    onValueChange = { newSubTitle = it },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    singleLine = true,
                                    placeholder = { Text(if (newSubParentUid != null) "添加下级子任务…" else "添加子任务…", fontSize = 13.sp) },
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { addSubDraft() }),
                                )
                                IconButton(onClick = ::addSubDraft, enabled = newSubTitle.isNotBlank()) {
                                    Icon(Icons.Filled.Add, "添加子任务", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            HorizontalDivider(Modifier.padding(top = 4.dp, bottom = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (existing != null) {
                    TextButton(onClick = {
                        confirmDelete = true
                    }) {
                        Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(4.dp))
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                    if (existing.done == 0L) {
                        TextButton(onClick = {
                            if (currentHasDraft) confirmReturnIdea = true else executeReturnToIdea()
                        }) {
                            Text("退回想法")
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (saveError != null) {
                    Text(
                        saveError!!,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        modifier = Modifier.padding(end = 6.dp),
                    )
                }
                ToySavePill(
                    enabled = title.isNotBlank(),
                    onClick = {
                        // 标题里仍能解析出日期/优先级/#项目 = 识别条没被应用：先问一次再落库
                        val quickParsed = if (existing == null && title.isNotBlank()) {
                            QuickAdd.parseRich(
                                title,
                                System.currentTimeMillis(),
                                Ui.zone,
                                projects = activeProjects.map { QuickAdd.ProjectOption(it._id, it.title) },
                            )
                        } else null
                        val parsedProjectHit = quickParsed?.projectMention?.state == QuickAdd.ProjectMatchState.MATCHED
                        if (quickParsed != null && (quickParsed.due > 0L || quickParsed.priority > 0 || parsedProjectHit) && quickParsed.title.isNotBlank()) {
                            confirmParse = true
                        } else {
                            performSave()
                        }
                    },
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (confirmExit) DraftExitDialog(
        onKeep = { draft.write(payload); onClose() },
        onDiscard = { draft.clear(); onClose() },
        onContinue = { confirmExit = false },
    )

    if (confirmReturnIdea && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmReturnIdea = false },
            title = { Text("有未保存修改") },
            text = { Text("退回想法前，如何处理当前修改的标题、备注或子任务？") },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        confirmReturnIdea = false
                        executeReturnToIdea()
                    }) { Text("放弃修改并退回") }
                    TextButton(onClick = {
                        confirmReturnIdea = false
                        if (persistCurrentTask()) executeReturnToIdea()
                    }) { Text("保存并退回", fontWeight = FontWeight.Bold) }
                }
            },
            dismissButton = { TextButton(onClick = { confirmReturnIdea = false }) { Text("继续编辑") } },
        )
    }

    if (showExecStatus) {
        ExecStatusPickerDialog(
            current = execStatus,
            dark = dark,
            onSelect = { next ->
                execStatus = next
                execTouchedFlag = true
                if (next == ProjectMath.TaskExecStatus.WAITING && followUpDate == null) {
                    showFollowUp = true
                }
            },
            onDismiss = { showExecStatus = false },
        )
    }

    if (showFollowUp) {
        FollowUpDatePickerDialog(
            currentMillis = followUpDate,
            onSelect = { next ->
                followUpDate = next
                followUpTouchedFlag = true
            },
            onDismiss = { showFollowUp = false },
        )
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除待办") },
            text = { Text("删掉「${existing.title}」？可在回收站恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val now = System.currentTimeMillis()
                    ProjectActions.softDeleteMainTask(app.db, existing._id, now)
                    reschedule()
                    onBump()
                    draft.clear()
                    onClose()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }

    if (confirmParse) {
        val quickParsed = if (title.isNotBlank()) {
            QuickAdd.parseRich(
                title,
                System.currentTimeMillis(),
                Ui.zone,
                projects = activeProjects.map { QuickAdd.ProjectOption(it._id, it.title) },
            )
        } else null
        val matchedProj = quickParsed?.projectMention?.takeIf { it.state == QuickAdd.ProjectMatchState.MATCHED }
        val descParts = buildList {
            if (!quickParsed?.summary.isNullOrBlank()) add(quickParsed!!.summary)
            if (matchedProj != null) add("#${matchedProj.matchedProjectTitle}")
        }.joinToString(" · ")
        AlertDialog(
            onDismissRequest = { confirmParse = false },
            title = { Text("应用识别结果？") },
            text = {
                Text(
                    quickParsed?.let {
                        "标题里识别到「$descParts」。应用并保存会把标题精简为「${it.title}」并设置对应日期、优先级与项目；按原样保存则保留整句、日期不变。"
                    } ?: "标题里识别到日期或优先级。"
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { confirmParse = false; performSave() }) { Text("按原样保存") }
                    TextButton(onClick = {
                        quickParsed?.let { p ->
                            title = p.title
                            if (p.due > 0L) { due = p.due; dueTouchedFlag = true }
                            if (p.end > 0L) { end = p.end; endTouchedFlag = true }
                            else if (p.due > 0L) { end = null; endTouchedFlag = true }
                            if (p.priority > 0) { priority = p.priority.toLong(); priorityTouchedFlag = true }
                            if (matchedProj != null) { projectId = matchedProj.matchedProjectId; projectTouchedFlag = true }
                        }
                        confirmParse = false
                        performSave()
                    }) { Text("应用并保存", fontWeight = FontWeight.Bold) }
                }
            },
            dismissButton = { TextButton(onClick = { confirmParse = false }) { Text("取消") } },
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
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { reminders = emptyList(); remindersTouchedFlag = true }
                            .padding(horizontal = 4.dp),
                    ) {
                        RadioButton(selected = reminders.isEmpty(), onClick = { reminders = emptyList(); remindersTouchedFlag = true })
                        Spacer(Modifier.width(6.dp))
                        Text("不提醒", fontSize = 15.sp)
                    }
                    options.forEach { (minutes, label) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    reminders = if (minutes in reminders) {
                                        reminders - minutes
                                    } else {
                                        (reminders + minutes).sorted()
                                    }
                                    remindersTouchedFlag = true
                                }
                                .padding(horizontal = 4.dp),
                        ) {
                            Checkbox(checked = minutes in reminders, onCheckedChange = null)
                            Spacer(Modifier.width(6.dp))
                            Text(label, fontSize = 15.sp)
                        }
                    }
                    val nowMs = System.currentTimeMillis()
                    val expiredLabels = options.filter { (m, _) -> m in reminders && (due ?: Long.MAX_VALUE) - m * 60_000L <= nowMs }
                        .map { it.second }
                    if (expiredLabels.isNotEmpty()) {
                        Text(
                            "「${expiredLabels.joinToString("、")}」的提醒时刻已过，保存后将不会响铃",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                        )
                    }
                    Text(
                        "可多选；到达设定时刻前按所选偏移推送提醒",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                    )
                }
            },
            confirmButton = { ToyDialogConfirm { showReminders = false } },
            dismissButton = {
                TextButton(onClick = {
                    reminders = originalReminders
                    remindersTouchedFlag = false
                    showReminders = false
                }) { Text("重置") }
            },
        )
    }

    if (showDatePick) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = PickerDate.localMillisToUtcPickerMillis(due ?: defaultTodayDueMillis()),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePick = false },
            confirmButton = {
                TextButton(onClick = {
                    val picked = state.selectedDateMillis
                    if (picked != null) {
                        val d = PickerDate.utcPickerMillisToLocalDate(picked)
                        val base = due?.let { Ui.local(it) } ?: Ui.local(defaultTodayDueMillis())
                        val newDue = d.atTime(base.hour, base.minute).toInstant(Ui.zone).toEpochMilliseconds()
                        due = newDue
                        dueTouchedFlag = true
                        if (end != null && end!! <= newDue) { end = null; endTouchedFlag = true }
                    }
                    showDatePick = false
                    showTimePick = true
                }) { Text("下一步") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePick = false }) { Text("取消") }
            },
        ) { DatePicker(state) }
    }
    if (showTimePick) {
        val base = due?.let { Ui.local(it) } ?: Ui.local(defaultTodayDueMillis())
        val state = rememberTimePickerState(initialHour = base.hour, initialMinute = base.minute, is24Hour = true)
        var useDial by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showTimePick = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(26.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("开始时间", modifier = Modifier.weight(1f))
                    TextButton(onClick = { useDial = !useDial }) {
                        Text(if (useDial) "键盘输入" else "表盘选择")
                    }
                }
            },
            text = { if (useDial) TimePicker(state) else ToyTimeInput(state) },
            confirmButton = {
                ToyDialogConfirm {
                    val d = (due?.let { Ui.local(it) } ?: Ui.local(defaultTodayDueMillis())).date
                    val newDue = d.atTime(state.hour, state.minute).toInstant(Ui.zone).toEpochMilliseconds()
                    due = newDue
                    dueTouchedFlag = true
                    if (end != null && end!! <= newDue) { end = null; endTouchedFlag = true }
                    showTimePick = false
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showTimePick = false; showDatePick = true }) { Text("改日期") }
                    TextButton(onClick = { showTimePick = false }) { Text("取消") }
                }
            },
        )
    }
    if (showEndPick && due != null) {
        val dueMs = due!!
        val base = end?.let { Ui.local(it) } ?: Ui.local(dueMs)
        val state = rememberTimePickerState(initialHour = base.hour, initialMinute = base.minute, is24Hour = true)
        var useDial by remember { mutableStateOf(false) }
        val day = Ui.local(dueMs).date
        val picked = day.atTime(state.hour, state.minute).toInstant(Ui.zone).toEpochMilliseconds()
        val validEnd = picked > dueMs
        AlertDialog(
            onDismissRequest = { showEndPick = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(26.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("结束时间", modifier = Modifier.weight(1f))
                    TextButton(onClick = { useDial = !useDial }) {
                        Text(if (useDial) "键盘输入" else "表盘选择")
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (useDial) TimePicker(state) else ToyTimeInput(state)
                    if (!validEnd) Text(
                        "结束时间须晚于开始时间",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            },
            confirmButton = {
                ToyDialogConfirm(enabled = validEnd) {
                    end = picked
                    endTouchedFlag = true
                    showEndPick = false
                }
            },
            dismissButton = { TextButton(onClick = { end = null; endTouchedFlag = true; showEndPick = false }) { Text("清除") } },
        )
    }
    if (showPriority) {
        AlertDialog(
            onDismissRequest = { showPriority = false },
            title = { Text("优先级") },
            text = {
                Column {
                    listOf(0L to "无 / 低", 2L to "中", 3L to "高").forEach { (v, name) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { priority = v; priorityTouchedFlag = true; showPriority = false }
                                .padding(vertical = 10.dp),
                        ) {
                            RadioButton(v == priority, onClick = { priority = v; priorityTouchedFlag = true; showPriority = false })
                            Box(Modifier.size(14.dp).background(Pal.priority(v), CircleShape))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                name,
                                color = if (v == 0L) MaterialTheme.colorScheme.onSurface else Pal.priorityInk(v, dark),
                                fontWeight = if (v == priority) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }

    // 「所属项目」选择：无项目 / 项目列表；切回无项目时若待排期自动回填今天默认时刻
    if (showProjectPick) {
        AlertDialog(
            onDismissRequest = { showProjectPick = false },
            title = { Text("所属项目") },
            text = {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                projectId = null
                                projectTouchedFlag = true
                                if (due == null) { due = defaultTodayDueMillis(); dueTouchedFlag = true }
                                showProjectPick = false
                            }
                            .padding(horizontal = 4.dp),
                    ) {
                        RadioButton(
                            selected = projectId == null,
                            onClick = {
                                projectId = null
                                projectTouchedFlag = true
                                if (due == null) { due = defaultTodayDueMillis(); dueTouchedFlag = true }
                                showProjectPick = false
                            },
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("无项目（普通待办，必须排期）", fontSize = 15.sp)
                    }
                    activeProjects.forEach { p ->
                        val pc = Pal.paint(Color(p.color.toInt()), dark)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { projectId = p._id; projectTouchedFlag = true; showProjectPick = false }
                                .padding(horizontal = 4.dp),
                        ) {
                            RadioButton(selected = projectId == p._id, onClick = { projectId = p._id; projectTouchedFlag = true; showProjectPick = false })
                            Spacer(Modifier.width(6.dp))
                            Box(Modifier.size(10.dp).background(pc, CircleShape))
                            Spacer(Modifier.width(8.dp))
                            Text(p.title, fontSize = 15.sp)
                        }
                    }
                    Text(
                        "项目主任务可不排期（只出现在项目视图）；带日期才进「今天 / 最近7天 / 计划」并触发提醒",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                    )
                }
            },
            confirmButton = { ToyDialogConfirm { showProjectPick = false } },
        )
    }
}

private fun saveTask(
    app: App,
    existing: io.github.wufei.yiqi.db.Tasks?,
    title: String,
    note: String,
    priority: Long,
    due: Long?,
    end: Long?,
    listId: Long?,
    projectId: Long?,
    reminders: List<Int>,
    subs: List<SubDraft>,
    patch: TaskEditPatch?,
    subsBaseline: SubtaskBaseline?,
    execStatus: Long = ProjectMath.TaskExecStatus.TODO,
    followUpDate: Long? = null,
) {
    val now = System.currentTimeMillis()
    fun saveSubs(taskId: Long, baseline: SubtaskBaseline?) {
        val edits = subs.map { sub ->
            SubtaskEdit(
                key = sub.uid,
                parentKey = sub.parentUid,
                existingId = sub.existingId,
                title = sub.title,
                done = sub.done,
                priority = sub.priority,
                parentId = sub.parentId,
            )
        }
        SubtaskEditing.saveEditor(app.db, taskId, baseline, edits, now)
    }
    if (existing != null) {
        // 主任务字段级合并：未触碰字段取库内最新值；若任务在保存前已被外部删进回收站则直接中止，不污染其子任务
        if (patch != null && TaskEditMerge.apply(app.db, existing._id, patch, now) == null) return
        saveSubs(existing._id, subsBaseline)
    } else if (projectId != null) {
        // 新任务直接建在项目里：sort=max+1，仅排期时挂默认提醒
        val id = ProjectActions.addMainTask(app.db, projectId, title, note, priority, due, end, now) ?: return
        app.db.yiqi.transaction {
            saveSubs(id, null)
            if (due != null && reminders != listOf(0)) {
                Reminds.replace(app.db, id, reminders, now)
            }
            if (execStatus != ProjectMath.TaskExecStatus.TODO) {
                ProjectActions.setTaskExecStatus(app.db, id, execStatus, now, followUpDate, updateFollowUp = followUpDate != null)
            } else if (followUpDate != null) {
                ProjectActions.setTaskFollowUpDate(app.db, id, followUpDate, now)
            }
        }
    } else {
        val uuid = UUID.randomUUID().toString()
        app.db.yiqi.transaction {
            app.db.yiqi.tasksQueries.insertOneOff(
                title, note, priority, 0, now,
                requireNotNull(due) { "普通待办必须排期" }, end, listId, uuid, now,
            )
            val id = app.db.yiqi.tasksQueries.selectTaskIdByUuid(uuid).executeAsOne()
            saveSubs(id, null)
            if (reminders.isNotEmpty()) Reminds.replace(app.db, id, reminders, now)
            if (execStatus != ProjectMath.TaskExecStatus.TODO) {
                ProjectActions.setTaskExecStatus(app.db, id, execStatus, now, followUpDate, updateFollowUp = followUpDate != null)
            } else if (followUpDate != null) {
                ProjectActions.setTaskFollowUpDate(app.db, id, followUpDate, now)
            }
        }
    }
}

/** 时间输入：两张 16dp 圆角卡片 + 居中冒号，替换系统 TimeInput 的方框样式。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToyTimeInput(state: TimePickerState, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TimeNumberCard(state.hour, 23) { state.hour = it }
        Text(
            ":",
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp),
        )
        TimeNumberCard(state.minute, 59) { state.minute = it }
    }
}

@Composable
private fun TimeNumberCard(value: Int, max: Int, onChange: (Int) -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.4f
    val shape = RoundedCornerShape(16.dp)
    var text by remember { mutableStateOf(value.toString().padStart(2, '0')) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(value, editing) {
        if (!editing) text = value.toString().padStart(2, '0')
    }
    Box(
        modifier = Modifier
            .size(width = 88.dp, height = 68.dp)
            .clip(shape)
            .background(if (dark) MaterialTheme.colorScheme.surfaceVariant else Toy.inputFill)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), shape)
            .onFocusChanged {
                if (editing && !it.isFocused) text = value.toString().padStart(2, '0')
                editing = it.isFocused
            },
        contentAlignment = Alignment.Center,
    ) {
        BasicTextField(
            value = text,
            onValueChange = { raw ->
                val digits = raw.filter { it.isDigit() }.take(2)
                if (digits.isEmpty()) {
                    text = ""
                    return@BasicTextField
                }
                val n = digits.toIntOrNull() ?: return@BasicTextField
                if (n <= max) {
                    text = digits
                    onChange(n)
                }
            },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(
                fontSize = 30.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface,
            ),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        )
    }
}

/** 时间弹窗的确定键：马卡龙天蓝胶囊，和主弹窗保存键呼应。 */
@Composable
internal fun ToyDialogConfirm(text: String = "确定", enabled: Boolean = true, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val tint = toySolid()
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(50),
        colors = ButtonDefaults.buttonColors(
            containerColor = tint.fill,
            contentColor = tint.content,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = if (enabled) 2.dp else 0.dp,
            pressedElevation = 0.dp,
            disabledElevation = 0.dp,
        ),
        interactionSource = interaction,
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 8.dp),
        modifier = Modifier.bouncyPress(interaction, pressedScale = 0.95f),
    ) {
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 日期快捷胶囊：全圆角，选中态用待办域的天蓝（与提醒胶囊同色相），轻微抬起。 */
@Composable
private fun DayPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    val interaction = remember { MutableInteractionSource() }
    val lift by animateDpAsState(if (selected) 1.5.dp else 0.dp, label = "dayPillLift")
    val solid = toyKindSolid(ToyKind.SKY)
    Box(
        modifier = Modifier
            .toyShadow(shape, lift)
            .bouncyPress(interaction, pressedScale = 0.9f)
            .clip(shape)
            .background(if (selected) solid.fill else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(
                1.dp,
                if (selected) solid.border else MaterialTheme.colorScheme.outlineVariant,
                shape,
            )
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) solid.content else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 轻量工具条小胶囊：优先级 / 备注 / 子任务，替代原来两行折叠标题。 */
@Composable
private fun EditorToolPill(
    label: String,
    active: Boolean,
    icon: ImageVector? = null,
    iconTint: Color? = null,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    val interaction = remember { MutableInteractionSource() }
    val tint = toyTint(ToyKind.SKY)
    val fg = if (active) tint.content else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .bouncyPress(interaction, pressedScale = 0.92f)
            .clip(shape)
            .background(if (active) tint.fill else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(1.dp, if (active) tint.border else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f), shape)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(14.dp), tint = iconTint ?: fg)
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1)
    }
}

/** 保存键：亮天蓝胶囊，输入内容后抬高投影形成「弹起」感。 */
@Composable
internal fun EditorHeading(title: String) {
    Text(
        title,
        modifier = Modifier.padding(bottom = 12.dp),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
internal fun EditorRow(label: String, value: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val labelColor = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.55f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = labelColor, modifier = Modifier.weight(0.35f))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) colors.onSurface else labelColor,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.65f),
        )
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = labelColor)
    }
}
