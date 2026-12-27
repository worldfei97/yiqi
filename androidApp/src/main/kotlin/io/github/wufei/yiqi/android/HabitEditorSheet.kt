package io.github.wufei.yiqi.android

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.notes.IdeaActions
import java.util.UUID

/**
 * 习惯编辑器：支持新建、编辑已有习惯，以及从「想法 → 转习惯」预填转换保存。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HabitEditorSheet(
    dark: Boolean,
    habitId: Long?,
    sourceIdeaId: Long? = null,
    prefillTitle: String = "",
    prefillDescription: String = "",
    dataVersion: Int,
    onBump: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.app
    val existing = remember(habitId, dataVersion) {
        habitId?.let { app.db.yiqi.habitsQueries.selectHabitById(it).executeAsOneOrNull() }
    }
    val today = remember { HabitMath.todayDate(System.currentTimeMillis(), Ui.zone) }

    var title by remember(habitId, sourceIdeaId) {
        mutableStateOf(existing?.title ?: prefillTitle)
    }
    var description by remember(habitId, sourceIdeaId) {
        mutableStateOf(existing?.description ?: prefillDescription)
    }
    var icon by remember(habitId) { mutableStateOf(existing?.icon ?: 0L) }
    var color by remember(habitId) {
        mutableStateOf(existing?.let { Color(it.color.toInt()) } ?: Pal.listColors.first())
    }
    var periodTag by remember(habitId) { mutableIntStateOf(existing?.period_tag?.toInt() ?: HabitMath.PeriodTag.ANY) }
    var freqType by remember(habitId) { mutableIntStateOf(existing?.freq_type?.toInt() ?: HabitMath.FreqType.DAILY) }
    var weeklyDaysMask by remember(habitId) {
        val initial = if (existing?.freq_type?.toInt() == HabitMath.FreqType.WEEKLY_DAYS) {
            existing.freq_value.toInt().takeIf { (it and 0x7F) != 0 } ?: 31
        } else 31
        mutableIntStateOf(initial)
    }
    var weeklyQuota by remember(habitId) {
        val initial = if (existing?.freq_type?.toInt() == HabitMath.FreqType.WEEKLY_QUOTA) {
            existing.freq_value.toInt().coerceIn(1, 7)
        } else 3
        mutableIntStateOf(initial)
    }
    var targetCount by remember(habitId) { mutableIntStateOf(existing?.target_count?.toInt()?.coerceAtLeast(1) ?: 1) }
    var unit by remember(habitId) { mutableStateOf(existing?.unit ?: "次") }
    var unitCustom by remember(habitId) {
        mutableStateOf(existing?.unit?.let { it.isNotBlank() && it !in listOf("次", "杯", "页", "分钟") } == true)
    }
    var remindMinutes by remember(habitId) { mutableStateOf(existing?.remind_time?.toInt()) }
    var archived by remember(habitId) { mutableStateOf((existing?.archived ?: 0L) != 0L) }

    var showStyle by remember { mutableStateOf(false) }
    var showTimePick by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    var noteExpanded by rememberSaveable(habitId) { mutableStateOf(description.isNotBlank()) }
    var remindExpanded by rememberSaveable(habitId) { mutableStateOf(remindMinutes != null) }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(habitId, sourceIdeaId) {
        if (habitId == null && sourceIdeaId == null) {
            kotlinx.coroutines.delay(150)
            runCatching { titleFocus.requestFocus() }
        }
    }

    val effectiveFreqValue = when (freqType) {
        HabitMath.FreqType.WEEKLY_DAYS -> weeklyDaysMask.takeIf { (it and 0x7F) != 0 } ?: HabitMath.dayBit(today)
        HabitMath.FreqType.WEEKLY_QUOTA -> weeklyQuota.coerceIn(1, 7)
        else -> 1
    }.toLong()

    val canSave = title.isNotBlank() &&
        (freqType != HabitMath.FreqType.WEEKLY_DAYS || (weeklyDaysMask and 0x7F) != 0)

    // 未保存退出拦截：新建有任意字段改动即算草稿（含图标/颜色/频率/提醒），编辑则与库中原值逐项比较
    val hasDraft = if (existing == null) {
        title.isNotBlank() || description.isNotBlank() ||
            icon != 0L || color.toArgb().toLong() != Pal.listColors.first().toArgb().toLong() ||
            periodTag != HabitMath.PeriodTag.ANY || freqType != HabitMath.FreqType.DAILY ||
            effectiveFreqValue != 1L || targetCount != 1 || unit.trim() != "次" ||
            remindMinutes != null || archived
    } else {
        title.trim() != existing.title || description.trim() != existing.description ||
            color.toArgb().toLong() != existing.color || icon != existing.icon ||
            periodTag.toLong() != existing.period_tag || freqType.toLong() != existing.freq_type ||
            effectiveFreqValue != existing.freq_value || targetCount.toLong() != existing.target_count ||
            unit.trim() != existing.unit || remindMinutes?.toLong() != existing.remind_time ||
            archived != (existing.archived != 0L)
    }
    val currentHasDraft by rememberUpdatedState(hasDraft)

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
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Box(Modifier.weight(1f)) {
                    EditorHeading(
                        when {
                            sourceIdeaId != null -> "转为习惯"
                            existing == null -> "新建习惯"
                            else -> "编辑习惯"
                        },
                    )
                }
                SheetPeekMascot(kind = ToyKind.MINT)
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                // 名称：无边框奶蓝填充，去掉表单框线压字感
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
                                        "习惯名称，例如：早起喝水",
                                        fontSize = 17.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }
                Spacer(Modifier.height(10.dp))

                // 图标与颜色：更明显的圆润徽章实时预览
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = Pal.softCardBorder(MaterialTheme.colorScheme),
                    modifier = Modifier.fillMaxWidth().clickable { showStyle = true },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("图标与颜色", style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "点按更换图标与马卡龙色",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                        val badgeShape = RoundedCornerShape(18.dp)
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .toyShadow(badgeShape, 3.dp)
                                .clip(badgeShape)
                                // 不透明混色替代半透明填充：toyShadow 不再透过底色发灰
                                .background(
                                    Toy.blend(
                                        Pal.paint(color, dark),
                                        MaterialTheme.colorScheme.surfaceContainerLow,
                                        if (dark) 0.22f else 0.16f,
                                    ),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(listIcon(icon), null, Modifier.size(32.dp), tint = Pal.paint(color, dark))
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text("执行时段", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        HabitMath.PeriodTag.ANY to "任意时段",
                        HabitMath.PeriodTag.MORNING to "晨间",
                        HabitMath.PeriodTag.NOON to "午间",
                        HabitMath.PeriodTag.EVENING to "晚间",
                    ).forEach { (tag, label) ->
                        ToyChoicePill(
                            label = label,
                            selected = periodTag == tag,
                            onClick = { periodTag = tag },
                            selectedFill = Toy.mint,
                            selectedText = Toy.macaronMintDeep,
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text("打卡周期", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        HabitMath.FreqType.DAILY to "每天",
                        HabitMath.FreqType.WEEKLY_DAYS to "每周指定日",
                        HabitMath.FreqType.WEEKLY_QUOTA to "每周 N 次",
                    ).forEach { (ft, label) ->
                        ToyChoicePill(
                            label = label,
                            selected = freqType == ft,
                            onClick = { freqType = ft },
                            selectedFill = Toy.mint,
                            selectedText = Toy.macaronMintDeep,
                        )
                    }
                }
                if (freqType == HabitMath.FreqType.WEEKLY_DAYS) {
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        HabitCheckIn.weekdayNames.forEachIndexed { dayIdx, label ->
                            val bit = 1 shl dayIdx
                            val selected = (weeklyDaysMask and bit) != 0
                            ToyChoicePill(
                                label = "周$label",
                                selected = selected,
                                onClick = {
                                    val candidate = weeklyDaysMask xor bit
                                    if ((candidate and 0x7F) != 0) weeklyDaysMask = candidate
                                },
                                selectedFill = Toy.mint,
                                selectedText = Toy.macaronMintDeep,
                            )
                        }
                    }
                } else if (freqType == HabitMath.FreqType.WEEKLY_QUOTA) {
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (1..7).forEach { q ->
                            ToyChoicePill(
                                label = "${q}天",
                                selected = weeklyQuota == q,
                                onClick = { weeklyQuota = q },
                                selectedFill = Toy.mint,
                                selectedText = Toy.macaronMintDeep,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text("单日目标", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = Pal.softCardBorder(MaterialTheme.colorScheme),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("目标次数", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            StepRoundButton("−", enabled = targetCount > 1) { targetCount-- }
                            Text(
                                "$targetCount",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.width(42.dp),
                            )
                            StepRoundButton("+") { targetCount = (targetCount + 1).coerceAtMost(99) }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("次", "杯", "页", "分钟").forEach { preset ->
                                HabitPill(preset, selected = !unitCustom && unit == preset) {
                                    unit = preset
                                    unitCustom = false
                                }
                            }
                            HabitPill("自定义", selected = unitCustom) {
                                unitCustom = true
                                if (unit in listOf("次", "杯", "页", "分钟")) unit = ""
                            }
                        }
                        if (unitCustom) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (dark) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f) else Toy.inputFill,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                BasicTextField(
                                    value = unit,
                                    onValueChange = { unit = it.take(8) },
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                    textStyle = TextStyle(fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface),
                                    singleLine = true,
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    decorationBox = { inner ->
                                        Box {
                                            if (unit.isEmpty()) {
                                                Text("自定义单位，如：公里", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                                            }
                                            inner()
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                // 可选/进阶项收拢成一行轻量工具胶囊，降低首屏密度
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    HabitToolPill(
                        label = "备注",
                        active = description.isNotBlank() || noteExpanded,
                        icon = Icons.Filled.Edit,
                        onClick = { noteExpanded = !noteExpanded },
                    )
                    HabitToolPill(
                        label = if (remindMinutes != null) "提醒 ${HabitCheckIn.remindLabel(remindMinutes?.toLong())}" else "提醒",
                        active = remindMinutes != null,
                        icon = Icons.Filled.Notifications,
                        onClick = { remindExpanded = !remindExpanded },
                    )
                }
                if (noteExpanded) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (dark) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f) else Toy.inputFill,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        BasicTextField(
                            value = description,
                            onValueChange = { description = it },
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurface),
                            minLines = 2,
                            maxLines = 4,
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            decorationBox = { inner ->
                                Box(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                    if (description.isEmpty()) {
                                        Text(
                                            "备注或动机（可选）",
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
                if (remindExpanded) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("未达标智能提醒", style = MaterialTheme.typography.bodyMedium)
                                    Text("当天已达标或休息日将自动静默跳过", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                }
                                ToySwitch(
                                    checked = remindMinutes != null,
                                    onCheckedChange = { on ->
                                        if (on) {
                                            if (remindMinutes == null) remindMinutes = 9 * 60
                                            showTimePick = true
                                        } else {
                                            remindMinutes = null
                                        }
                                    },
                                )
                            }
                            if (remindMinutes != null) {
                                EditorRow("提醒时间", HabitCheckIn.remindLabel(remindMinutes?.toLong())) {
                                    showTimePick = true
                                }
                            }
                        }
                    }
                }
                if (existing != null) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = Pal.softCardBorder(MaterialTheme.colorScheme),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).heightIn(min = 48.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("暂停并归档", style = MaterialTheme.typography.bodyMedium)
                                Text("暂停后不在今日打卡页出现，历史统计保留", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            }
                            ToySwitch(checked = archived, onCheckedChange = { archived = it })
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            HorizontalDivider(Modifier.padding(top = 4.dp, bottom = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (existing != null) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(6.dp))
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.weight(1f))
                ToySavePill(
                    enabled = canSave,
                    onClick = {
                        val now = System.currentTimeMillis()
                        val cleanTitle = title.trim()
                        val cleanDesc = description.trim()
                        val cleanUnit = unit.trim().ifEmpty { "次" }
                        val colorLong = color.toArgb().toLong()
                        val remindLong = remindMinutes?.toLong()
                        val startYmd = existing?.start_date ?: HabitMath.toYmd(today).toLong()
                        // 想法转习惯成功后的轻提示；带附件时提示附件已移除，与转待办路径对称
                        var convertedToast: String? = null
                        when {
                            sourceIdeaId != null -> {
                                val hadAttachments = app.db.yiqi.attachmentsQueries.selectForIdea(sourceIdeaId)
                                    .executeAsList().isNotEmpty()
                                IdeaActions.convertIdeaToHabit(
                                    db = app.db,
                                    ideaId = sourceIdeaId,
                                    title = cleanTitle,
                                    description = cleanDesc,
                                    icon = icon,
                                    color = colorLong,
                                    periodTag = periodTag.toLong(),
                                    freqType = freqType.toLong(),
                                    freqValue = effectiveFreqValue,
                                    targetCount = targetCount.toLong(),
                                    unit = cleanUnit,
                                    remindTime = remindLong,
                                    startDate = startYmd,
                                    nowMillis = now,
                                )
                                convertedToast = "已转为习惯" + if (hadAttachments) " · 附件已移除" else ""
                            }
                            existing == null -> {
                                app.db.yiqi.habitsQueries.insertHabit(
                                    title = cleanTitle,
                                    description = cleanDesc,
                                    icon = icon,
                                    color = colorLong,
                                    period_tag = periodTag.toLong(),
                                    freq_type = freqType.toLong(),
                                    freq_value = effectiveFreqValue,
                                    target_count = targetCount.toLong(),
                                    unit = cleanUnit,
                                    remind_time = remindLong,
                                    start_date = startYmd,
                                    archived = 0L,
                                    sort = 0L,
                                    created = now,
                                    uuid = UUID.randomUUID().toString(),
                                    updated_at = now,
                                )
                            }
                            else -> {
                                app.db.yiqi.transaction {
                                    app.db.yiqi.habitsQueries.updateHabit(
                                        title = cleanTitle,
                                        description = cleanDesc,
                                        icon = icon,
                                        color = colorLong,
                                        period_tag = periodTag.toLong(),
                                        freq_type = freqType.toLong(),
                                        freq_value = effectiveFreqValue,
                                        target_count = targetCount.toLong(),
                                        unit = cleanUnit,
                                        remind_time = remindLong,
                                        start_date = startYmd,
                                        updated_at = now,
                                        _id = existing._id,
                                    )
                                    val newArchived = if (archived) 1L else 0L
                                    if (newArchived != existing.archived) {
                                        app.db.yiqi.habitsQueries.setHabitArchived(newArchived, now, existing._id)
                                    }
                                }
                            }
                        }
                        Reminders.rescheduleAll(app)
                        convertedToast?.let {
                            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
                        }
                        onBump()
                        onClose()
                    },
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (confirmExit) AlertDialog(
        onDismissRequest = { confirmExit = false },
        title = { Text("放弃本次编辑？") },
        text = { Text("还有未保存的修改，离开后将丢失。") },
        confirmButton = {
            TextButton(onClick = { confirmExit = false; onClose() }) {
                Text("放弃修改", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("继续编辑") } },
    )

    if (showStyle) {
        StylePanelDialog(
            initialColor = color,
            initialIcon = icon,
            onConfirm = { c, ic ->
                color = c
                icon = ic
                showStyle = false
            },
            onDismiss = { showStyle = false },
        )
    }

    if (showTimePick) {
        val currentMin = remindMinutes ?: (9 * 60)
        val state = rememberTimePickerState(
            initialHour = currentMin / 60,
            initialMinute = currentMin % 60,
            is24Hour = true,
        )
        var useDial by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showTimePick = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(26.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("习惯提醒时间", modifier = Modifier.weight(1f))
                    TextButton(onClick = { useDial = !useDial }) {
                        Text(if (useDial) "键盘输入" else "表盘选择")
                    }
                }
            },
            text = { if (useDial) TimePicker(state) else ToyTimeInput(state) },
            confirmButton = {
                ToyDialogConfirm {
                    remindMinutes = state.hour * 60 + state.minute
                    showTimePick = false
                }
            },
            dismissButton = { TextButton(onClick = { showTimePick = false }) { Text("取消") } },
        )
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除习惯") },
            text = { Text("将「${existing.title}」移入回收站？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val now = System.currentTimeMillis()
                    app.db.yiqi.habitsQueries.softDeleteHabit(now, now, existing._id)
                    Reminders.rescheduleAll(app)
                    onBump()
                    onClose()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}

/** 全圆角糖果胶囊：单日目标单位 / 自定义单位等点选项，域色与上方周期胶囊同归薄荷绿。 */
@Composable
private fun HabitPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    val interaction = remember { MutableInteractionSource() }
    val solid = toyKindSolid(ToyKind.MINT)
    Box(
        modifier = Modifier
            .bouncyPress(interaction, pressedScale = 0.92f)
            .clip(shape)
            .background(if (selected) solid.fill else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) solid.content else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 可选/进阶项工具胶囊：备注与提醒。 */
@Composable
private fun HabitToolPill(
    label: String,
    active: Boolean,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    val interaction = remember { MutableInteractionSource() }
    val tint = toyTint(ToyKind.MINT)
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
        Icon(icon, null, Modifier.size(14.dp), tint = fg)
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1)
    }
}

/** 圆润加粗的 − / + 步进按钮：薄荷绿与单位胶囊同色；禁用态补描边并提高文字对比。 */
@Composable
private fun StepRoundButton(symbol: String, enabled: Boolean = true, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val tint = toyKindSolid(ToyKind.MINT)
    Box(
        modifier = Modifier
            .size(32.dp)
            .bouncyPress(interaction, enabled = enabled, pressedScale = 0.9f)
            .clip(RoundedCornerShape(50))
            .background(
                if (enabled) tint.fill else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            )
            .border(
                1.dp,
                if (enabled) tint.border else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f),
                RoundedCornerShape(50),
            )
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            symbol,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            color = if (enabled) tint.content else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
        )
    }
}
