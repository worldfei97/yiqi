package io.github.wufei.yiqi.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.wufei.yiqi.core.Recurrence
import io.github.wufei.yiqi.core.TaskGrouper
import java.util.UUID

/** 三 tab 壳：想法 / 待办 / 记事；抽屉放待办五条固定视图与记事清单（未分类固定首位）；新建清单（左）与设置（右）固定在抽屉底部一行。 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val quickAdd = intent.getBooleanExtra(EXTRA_QUICK_ADD, false)
        setContent { Root(quickAdd) }
    }

    companion object {
        const val EXTRA_QUICK_ADD = "io.github.wufei.yiqi.QUICK_ADD"
    }
}

@Composable
fun Root(quickAdd: Boolean = false) {
    val app = LocalContext.current.app
    var dataVersion by remember { mutableIntStateOf(0) }
    // 主题/强调色经全局状态即时生效；此处从 prefs 同步一次以覆盖冷启动与外部变更
    Pal.themeMode = app.prefs.getInt("theme_mode", 0)
    val dark = when (Pal.themeMode) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    Pal.applyAccent(app.prefs.getInt("accent", 0), dark)
    MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = Pal.accent) else lightColorScheme(primary = Pal.accent)) {
        MainScaffold(dark, dataVersion, quickAdd) { dataVersion++ }
    }
    NotificationPermission()
}

@Composable
private fun NotificationPermission() {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScaffold(dark: Boolean, dataVersion: Int, quickAdd: Boolean, bump: () -> Unit) {
    val app = LocalContext.current.app
    var tab by remember { mutableIntStateOf(0) } // 0 想法 1 待办 2 记事
    var focusSignal by remember { mutableIntStateOf(if (quickAdd) 1 else 0) }
    var listKey by remember { mutableStateOf("today") }
    var editorTaskId by remember { mutableStateOf<Long?>(null) } // -1 = 新建
    var editorPrefillDue by remember { mutableStateOf<Long?>(null) }
    var noteId by remember { mutableStateOf<Long?>(null) } // -1 = 新建
    var showSettings by remember { mutableStateOf(false) }
    var showTrash by remember { mutableStateOf(false) }
    var showNewList by remember { mutableStateOf(false) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    fun open(key: String) {
        listKey = key
        showSettings = false
        showTrash = false
        if (key.startsWith("note:")) tab = 2 else tab = 1
    }

    BackHandler(enabled = editorTaskId != null || noteId != null) {
        editorTaskId = null
        noteId = null
    }

    val lists = remember(dataVersion) {
        app.db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L }
    }
    val noteSorted = lists.filter { it.default_kind == 2L && it.uuid != UNFILED_LIST_UUID }
        .sortedWith(compareByDescending<io.github.wufei.yiqi.db.Lists> { it.pin }.thenBy { it.sort })
    val unfiledId = remember(dataVersion) { app.unfiledListId() }
    // 想法角标：未消化的想法数（未归类记事）
    val ideaCount = remember(dataVersion) {
        app.db.yiqi.notesQueries.selectAllNotes().executeAsList().count { it.deleted == 0L && it.list_id == null }
    }
    var menuList by remember { mutableStateOf<io.github.wufei.yiqi.db.Lists?>(null) }
    fun persistSort(ids: List<Long>) {
        val now = System.currentTimeMillis()
        ids.forEachIndexed { i, id -> app.db.yiqi.listsQueries.setListSort(i.toLong(), now, id) }
        bump()
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 16.dp, end = 20.dp, top = 6.dp, bottom = 10.dp),
                ) {
                    Box(
                        Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(BrandTileBrush),
                        contentAlignment = Alignment.Center,
                    ) {
                        // 品牌标含黄点，不能走 Icon 的单色 tint，用 Image 原样渲染
                        Image(painter = rememberVectorPainter(IcBrandMark), contentDescription = "意栖", modifier = Modifier.size(40.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("意栖", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(1.dp))
                        Text("想法有落脚处", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
                val smartCounts = remember(dataVersion) {
                    TaskGrouper.counts(
                        app.db.yiqi.tasksQueries.selectAllTasks().executeAsList().filter { it.deleted == 0L },
                        Ui.zone, System.currentTimeMillis(),
                    )
                }
                listOf(
                    Triple("today", "今天", IcToday),
                    Triple("week", "最近7天", IcWeek7),
                    Triple("plan", "计划", IcPlan),
                    Triple("nodate", "无日期", IcInbox),
                    Triple("done", "已完成", IcDone),
                ).forEach { (key, name, ic) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp).fillMaxWidth()
                            .height(48.dp)
                            .background(
                                if (listKey == key && !showSettings && !showTrash && tab == 1) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                                RoundedCornerShape(8.dp),
                            )
                            .clickable { open(key); scope.launch { drawerState.close() } }
                            .padding(horizontal = 12.dp),
                    ) {
                        Icon(ic, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(10.dp))
                        Text(name, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        if (key != "done") Text((smartCounts[key] ?: 0).toString(), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                ) {
                    Text("记事", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.weight(1f))
                    IconButton(
                        onClick = { showNewList = true; scope.launch { drawerState.close() } },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(Icons.Filled.Add, "新建记事清单", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
                // 未分类：固定系统清单，首位展示，不参与拖排与清单菜单
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 8.dp).fillMaxWidth()
                        .height(48.dp)
                        .background(
                            if (listKey == "note:$unfiledId" && !showSettings && !showTrash && tab == 2) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                            RoundedCornerShape(8.dp),
                        )
                        .clickable { open("note:$unfiledId"); scope.launch { drawerState.close() } }
                        .padding(horizontal = 12.dp),
                ) {
                    Icon(listIcon(0), null, Modifier.size(18.dp), tint = Pal.paint(Color(0xFF8E8E93), dark))
                    Spacer(Modifier.width(10.dp))
                    Text("未分类", fontSize = 14.sp, modifier = Modifier.weight(1f))
                }
                DraggableListSection(
                    lists = noteSorted, selectedKey = if (tab == 2) listKey else "", keyPrefix = "note:", dark = dark,
                    onSelect = { open(it); scope.launch { drawerState.close() } },
                    onMenu = { menuList = it },
                    onReorder = { persistSort(it) },
                )
                Spacer(Modifier.weight(1f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.height(48.dp)
                            .clickable { showNewList = true; scope.launch { drawerState.close() } }
                            .padding(horizontal = 12.dp),
                    ) {
                        Icon(Icons.Filled.Add, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Text("新建清单", fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { showSettings = true; scope.launch { drawerState.close() } }) {
                        Icon(Icons.Filled.Settings, "设置")
                    }
                }
            }
        },
    ) {
        Scaffold(
            bottomBar = {
                if (!showSettings && !showTrash) NavigationBar {
                    NavigationBarItem(tab == 0, { tab = 0 }, label = { Text("想法") }, icon = {
                        if (ideaCount > 0) {
                            BadgedBox(badge = { Badge(containerColor = Pal.accent, contentColor = Color.White) { Text("$ideaCount") } }) {
                                Icon(IcIdea, null)
                            }
                        } else Icon(IcIdea, null)
                    })
                    NavigationBarItem(tab == 1, { tab = 1 }, label = { Text("待办") }, icon = { Icon(IcDone, null) })
                    NavigationBarItem(tab == 2, { tab = 2 }, label = { Text("记事") }, icon = { Icon(IcNote, null) })
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when {
                    showSettings -> SettingsScreen(dark, dataVersion, onBump = bump, onOpenTrash = { showSettings = false; showTrash = true }, onClose = { showSettings = false })
                    showTrash -> TrashScreen(dataVersion, onBump = bump, onClose = { showTrash = false; showSettings = true })
                    tab == 0 -> IdeasScreen(
                        dataVersion, drawerState, focusSignal,
                        onBump = bump,
                    )
                    tab == 1 -> TasksScreen(
                        dark, listKey, dataVersion, drawerState,
                        onBump = bump,
                        onOpenList = { open(it) },
                        onEdit = { id, prefill, plist -> editorTaskId = id; editorPrefillDue = prefill },
                    )
                    tab == 2 -> NotesScreen(listKey, dataVersion, drawerState, onBump = bump, onEdit = { noteId = it })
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
        NoteEditorSheet(noteId!!.takeIf { it > 0 }, dataVersion, bump) { noteId = null }
    }
    if (showNewList) {
        NewListDialog(onCreated = { bump(); showNewList = false }, onDismiss = { showNewList = false })
    }
    menuList?.let { l ->
        ListMenuDialog(l, onDismiss = { menuList = null }, onBump = bump)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NewListDialog(onCreated: () -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    var name by remember { mutableStateOf("") }
    var colorIndex by remember { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建记事清单") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, placeholder = { Text("清单名称") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pal.listColors.forEachIndexed { i, c ->
                        Box(
                            Modifier.size(24.dp)
                                .background(c, CircleShape)
                                .combinedClickable(onClick = { colorIndex = i }),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (i == colorIndex) Box(Modifier.size(12.dp).background(Color.White.copy(alpha = 0.7f), CircleShape))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isNotBlank()) {
                    app.db.yiqi.listsQueries.insertList(
                        name.trim(), Pal.listColors[colorIndex].toArgb().toLong(), 0L, 2L,
                        UUID.randomUUID().toString(), System.currentTimeMillis(),
                    )
                    onCreated()
                } else onDismiss()
            }) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
