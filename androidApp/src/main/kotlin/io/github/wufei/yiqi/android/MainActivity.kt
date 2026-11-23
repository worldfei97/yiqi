package io.github.wufei.yiqi.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.notes.IdeaActions
import java.util.UUID

/** 三个标签页共用抽屉。清单区可滚动，新建清单和设置固定在底部。 */
class MainActivity : ComponentActivity() {
    private var openTasksSignal by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
        super.onCreate(savedInstanceState)
        val quickAdd = intent.getBooleanExtra(EXTRA_QUICK_ADD, false)
        if (intent.getBooleanExtra(EXTRA_OPEN_TASKS, false)) openTasksSignal = 1
        setContent { Root(quickAdd, openTasksSignal) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_TASKS, false)) openTasksSignal++
    }

    companion object {
        const val EXTRA_QUICK_ADD = "io.github.wufei.yiqi.QUICK_ADD"
        const val EXTRA_OPEN_TASKS = "io.github.wufei.yiqi.OPEN_TASKS"
    }
}

@Composable
fun Root(quickAdd: Boolean = false, openTasksSignal: Int = 0) {
    val app = LocalContext.current.app
    var dataVersion by remember { mutableIntStateOf(0) }
    // 主题/强调色/动效经全局状态即时生效；此处从 prefs 同步一次以覆盖冷启动与外部变更
    Pal.themeMode = app.prefs.getInt("theme_mode", 0)
    Pal.dynamicMotion = app.prefs.getBoolean("dynamic_motion", true)
    val dark = when (Pal.themeMode) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    Pal.applyAccent(app.prefs.getInt("accent", 0), dark)
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
            @Suppress("DEPRECATION")
            run {
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
            }
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    MaterialTheme(colorScheme = Pal.colorScheme(dark)) {
        MainScaffold(dark, dataVersion, quickAdd, openTasksSignal) { dataVersion++ }
    }
    NotificationPermission()
}

@Composable
private fun NotificationPermission() {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) KeepAliveService.sync(context)
    }
    LaunchedEffect(Unit) {
        KeepAliveService.sync(context)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScaffold(dark: Boolean, dataVersion: Int, quickAdd: Boolean, openTasksSignal: Int = 0, bump: () -> Unit) {
    val app = LocalContext.current.app
    var tab by rememberSaveable { mutableIntStateOf(if (openTasksSignal > 0) 1 else 0) } // 0 想法 1 待办 2 记事
    var focusSignal by remember { mutableIntStateOf(if (quickAdd) 1 else 0) }
    var listKey by rememberSaveable { mutableStateOf("today") }
    var noteListId by rememberSaveable { mutableStateOf<Long?>(null) }
    var editorTaskId by rememberSaveable { mutableStateOf<Long?>(null) } // -1 = 新建
    var editorPrefillDue by rememberSaveable { mutableStateOf<Long?>(null) }
    var noteId by rememberSaveable { mutableStateOf<Long?>(null) } // -1 = 新建
    var notePrefillListId by rememberSaveable { mutableStateOf<Long?>(null) }
    var openIdeaNoteId by remember { mutableStateOf<Long?>(null) }
    var showGlobalSearch by remember { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showTrash by rememberSaveable { mutableStateOf(false) }
    var showNewList by remember { mutableStateOf(false) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    if (listKey == "nodate") listKey = "today"

    LaunchedEffect(openTasksSignal) {
        if (openTasksSignal > 0) {
            tab = 1
            showSettings = false
            showTrash = false
        }
    }

    fun open(key: String) {
        if (key.startsWith("note:")) {
            noteListId = key.removePrefix("note:").toLongOrNull()
            tab = 2
        } else {
            listKey = if (key == "nodate") "today" else key
            tab = 1
        }
        showSettings = false
        showTrash = false
    }

    BackHandler(enabled = showGlobalSearch || showTrash || showSettings || drawerState.isOpen) {
        when {
            showGlobalSearch -> showGlobalSearch = false
            showTrash -> {
                showTrash = false
                showSettings = true
            }
            showSettings -> showSettings = false
            drawerState.isOpen -> scope.launch { drawerState.close() }
        }
    }

    val lists = remember(dataVersion) {
        app.db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L }
    }
    val noteSorted = lists.filter { it.default_kind == 2L && it.uuid != UNFILED_LIST_UUID }
        .sortedWith(compareByDescending<io.github.wufei.yiqi.db.Lists> { it.pin }.thenBy { it.sort })
    val unfiledId = remember(dataVersion) { app.unfiledListId() }
    // 想法角标：与桌面端一致，统一统计未完成无日期待办 + 未归类记事
    val ideaCount = remember(dataVersion) {
        IdeaActions.countUnifiedIdeas(app.db)
    }
    var menuList by remember { mutableStateOf<io.github.wufei.yiqi.db.Lists?>(null) }
    var reorderingNoteLists by remember { mutableStateOf(false) }
    fun persistSort(ids: List<Long>) {
        val now = System.currentTimeMillis()
        ids.forEachIndexed { i, id -> app.db.yiqi.listsQueries.setListSort(i.toLong(), now, id) }
        bump()
    }

    DissolveOverlayHost {
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerShape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp),
                drawerContainerColor = MaterialTheme.colorScheme.background,
            ) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState(), enabled = !reorderingNoteLists)) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            Box(
                                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(BrandTileBrush),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(painter = rememberVectorPainter(IcBrandMark), contentDescription = null, modifier = Modifier.size(40.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("意栖", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(2.dp))
                                Text("想法有落脚处", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f))
                            }
                            YiqiMascot(mood = MascotMood.IDLE, size = 44.dp)
                        }
                    }
                    val smartCounts = remember(dataVersion) {
                        TaskGrouper.counts(
                            app.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L },
                            Ui.zone, System.currentTimeMillis(),
                        )
                    }
                    DrawerSectionLabel("待办")
                    listOf(
                        Triple("today", "今天", IcToday),
                        Triple("week", "最近7天", IcWeek7),
                        Triple("plan", "计划", IcPlan),
                        Triple("done", "已完成", IcDone),
                    ).forEach { (key, name, ic) ->
                        val active = listKey == key && !showSettings && !showTrash && tab == 1
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp).fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .clickable { open(key); scope.launch { drawerState.close() } }
                                .padding(horizontal = 14.dp),
                        ) {
                            Icon(
                                ic, null, Modifier.size(20.dp),
                                tint = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                name, fontSize = 15.sp,
                                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            if (key != "done") {
                                val c = smartCounts[key] ?: 0
                                Text(
                                    c.toString(), fontSize = 12.sp,
                                    fontWeight = if (c > 0) FontWeight.Medium else FontWeight.Normal,
                                    color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    DrawerSectionLabel("记事清单")
                    listOf(null to "全部记事", unfiledId to "未分类").forEach { (id, label) ->
                        val active = noteListId == id && !showSettings && !showTrash && tab == 2
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp).fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .clickable { open("note:${id ?: "all"}"); scope.launch { drawerState.close() } }
                                .padding(horizontal = 14.dp),
                        ) {
                            Icon(if (id == null) IcNote else listIcon(0), null, Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                label, fontSize = 15.sp,
                                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    DraggableListSection(
                        lists = noteSorted, selectedKey = if (tab == 2) "note:$noteListId" else "", keyPrefix = "note:", dark = dark,
                        onSelect = { open(it); scope.launch { drawerState.close() } },
                        onMenu = { menuList = it },
                        onDragActiveChange = { reorderingNoteLists = it },
                        onReorder = { persistSort(it) },
                    )
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showNewList = true; scope.launch { drawerState.close() } }
                            .padding(horizontal = 12.dp),
                    ) {
                        Icon(Icons.Filled.Add, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Text("新建记事清单", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { showSettings = true; scope.launch { drawerState.close() } }) {
                        Icon(Icons.Filled.Settings, "设置", modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
    ) {
        Scaffold(
            bottomBar = {
                if (!showSettings && !showTrash) {
                    FloatingPillBottomBar(
                        tab = tab,
                        ideaCount = ideaCount,
                        onSelect = { tab = it },
                    )
                }
            },
        ) { padding ->
            val keyboardPadding = if (tab == 0 && !showSettings && !showTrash) {
                Modifier.imePadding()
            } else Modifier
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).then(keyboardPadding)) {
                val screenKey = when {
                    showSettings -> "settings"
                    showTrash -> "trash"
                    else -> "tab:$tab"
                }
                Crossfade(
                    targetState = screenKey,
                    animationSpec = tween(durationMillis = if (Pal.dynamicMotion) 180 else 0),
                    label = "root_screen",
                ) { key ->
                    when (key) {
                        "settings" -> SettingsScreen(dark, dataVersion, onBump = bump, onOpenTrash = { showSettings = false; showTrash = true }, onClose = { showSettings = false })
                        "trash" -> TrashScreen(dataVersion, onBump = bump, onClose = { showTrash = false; showSettings = true })
                        "tab:0" -> IdeasScreen(
                            dark = dark,
                            dataVersion = dataVersion,
                            drawerState = drawerState,
                            focusSignal = focusSignal,
                            openIdeaNoteId = openIdeaNoteId,
                            onConsumedOpenIdeaNote = { openIdeaNoteId = null },
                            onOpenTask = { id -> editorTaskId = id; editorPrefillDue = null },
                            onOpenGlobalSearch = { showGlobalSearch = true },
                            onBump = bump,
                        )
                        "tab:1" -> TasksScreen(
                            dark = dark,
                            listKey = listKey,
                            dataVersion = dataVersion,
                            drawerState = drawerState,
                            onBump = bump,
                            onOpenList = { open(it) },
                            onOpenGlobalSearch = { showGlobalSearch = true },
                            onEdit = { id, prefill, plist -> editorTaskId = id; editorPrefillDue = prefill },
                        )
                        else -> {
                            val selectedList = noteSorted.firstOrNull { it._id == noteListId }
                            NotesScreen(
                                listId = noteListId,
                                listName = selectedList?.name ?: if (noteListId == unfiledId) "未分类" else "全部记事",
                                dataVersion = dataVersion,
                                drawerState = drawerState,
                                onBump = bump,
                                onOpenGlobalSearch = { showGlobalSearch = true },
                                onEdit = { id ->
                                    notePrefillListId = noteListId
                                    noteId = id
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (editorTaskId != null) {
        EditorSheet(
            dark = dark,
            taskId = editorTaskId!!.takeIf { it > 0 },
            prefillDue = editorPrefillDue,
            dataVersion = dataVersion,
            onBump = bump,
            onClose = { editorTaskId = null; editorPrefillDue = null },
        )
    }
    if (noteId != null) {
        NoteEditorSheet(noteId!!.takeIf { it > 0 }, notePrefillListId, dark, dataVersion, bump) { noteId = null }
    }
    if (showGlobalSearch) {
        GlobalSearchDialog(
            dataVersion = dataVersion,
            onOpenIdeaTask = { id ->
                showSettings = false
                showTrash = false
                tab = 0
                editorTaskId = id
                editorPrefillDue = null
            },
            onOpenIdeaNote = { id ->
                showSettings = false
                showTrash = false
                tab = 0
                openIdeaNoteId = id
            },
            onOpenTask = { id ->
                showSettings = false
                showTrash = false
                tab = 1
                editorTaskId = id
                editorPrefillDue = null
            },
            onOpenNote = { id ->
                showSettings = false
                showTrash = false
                tab = 2
                notePrefillListId = noteListId
                noteId = id
            },
            onClose = { showGlobalSearch = false },
        )
    }
    if (showNewList) {
        NewListDialog(dark, onCreated = { id ->
            open("note:$id")
            bump()
            showNewList = false
        }, onDismiss = { showNewList = false })
    }
    menuList?.let { l ->
        ListMenuDialog(l, onDismiss = { menuList = null }, onBump = bump, onDeleted = {
            if (noteListId == l._id) noteListId = unfiledId
        })
    }
    }
}

@Composable
private fun FloatingPillBottomBar(
    tab: Int,
    ideaCount: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = colors.surface,
            tonalElevation = 2.dp,
            shadowElevation = 6.dp,
            border = Pal.softCardBorder(colors),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val items = listOf(
                    Triple(0, "想法", IcIdea),
                    Triple(1, "待办", IcDone),
                    Triple(2, "记事", IcNote),
                )
                items.forEach { (idx, label, ic) ->
                    val selected = tab == idx
                    val tint = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(if (selected) colors.primaryContainer else Color.Transparent)
                            .clickable { onSelect(idx) }
                            .padding(horizontal = 6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(ic, null, Modifier.size(19.dp), tint = tint)
                            if (idx == 0 && ideaCount > 0) {
                                Spacer(Modifier.width(6.dp))
                                Box(
                                    modifier = Modifier
                                        .widthIn(min = 18.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(colors.primary)
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        if (ideaCount > 99) "99+" else "$ideaCount",
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onPrimary,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            label,
                            fontSize = 13.sp,
                            maxLines = 1,
                            softWrap = false,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = tint,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerSectionLabel(text: String) {
    Text(
        text,
        modifier = Modifier.padding(start = 24.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun NewListDialog(dark: Boolean, onCreated: (Long) -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    var name by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(Pal.listColors.first()) }
    var icon by remember { mutableStateOf(0L) }
    var showStyle by remember { mutableStateOf(false) }
    if (showStyle) {
        StylePanelDialog(
            initialColor = color,
            initialIcon = icon,
            onConfirm = { selectedColor, selectedIcon ->
                color = selectedColor
                icon = selectedIcon
                showStyle = false
            },
            onDismiss = { showStyle = false },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建记事清单") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    placeholder = { Text("清单名称") }, singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                MenuRow(listIcon(icon), "样式", iconTint = Pal.paint(color, dark)) { showStyle = true }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                val uuid = UUID.randomUUID().toString()
                val lists = app.db.yiqi.listsQueries
                lists.insertList(name.trim(), color.toArgb().toLong(), icon, 2L, uuid, System.currentTimeMillis())
                onCreated(lists.selectListIdByUuid(uuid).executeAsOne())
            }) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
