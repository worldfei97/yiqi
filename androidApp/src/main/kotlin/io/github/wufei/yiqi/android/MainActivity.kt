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
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.wufei.yiqi.core.Recurrence
import java.util.UUID

/** 三 tab 壳：待办 / 记事 / 日历；抽屉放固定五条与自定义清单；设置与回收站从顶栏与抽屉进。 */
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
    val dark = when (app.prefs.getInt("theme_mode", 0)) {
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
    var tab by remember { mutableIntStateOf(0) } // 0 待办 1 记事 2 日历
    var focusSignal by remember { mutableIntStateOf(if (quickAdd) 1 else 0) }
    var listKey by remember { mutableStateOf("inbox") }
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
        if (key.startsWith("note:")) tab = 1 else if (tab == 1) tab = 0
    }

    BackHandler(enabled = editorTaskId != null || noteId != null) {
        editorTaskId = null
        noteId = null
    }

    val lists = remember(dataVersion) {
        app.db.yiqi.listsQueries.selectAllLists().executeAsList().filter { it.deleted == 0L }
    }
    val inboxCount = remember(dataVersion) { app.db.yiqi.listsQueries.countInbox().executeAsOne() }
    val todoSorted = lists.filter { it.default_kind == 1L }.sortedWith(compareByDescending<io.github.wufei.yiqi.db.Lists> { it.pin }.thenBy { it.sort })
    val noteSorted = lists.filter { it.default_kind == 2L }.sortedWith(compareByDescending<io.github.wufei.yiqi.db.Lists> { it.pin }.thenBy { it.sort })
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
                Spacer(Modifier.height(12.dp))
                Text("意栖", fontSize = 20.sp, modifier = Modifier.padding(horizontal = 20.dp))
                Text("想法有落脚处", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp))
                Spacer(Modifier.height(8.dp))
                listOf(
                    "inbox" to "收集箱", "today" to "今天", "week" to "最近7天", "plan" to "计划", "done" to "已完成",
                ).forEach { (key, name) ->
                    NavigationDrawerItem(
                        label = { Text(name) },
                        selected = listKey == key && !showSettings && !showTrash && tab == 0,
                        onClick = { open(key); tab = 0; scope.launch { drawerState.close() } },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
                HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                DraggableListSection(
                    lists = todoSorted, selectedKey = if (tab == 0) listKey else "", keyPrefix = "list:", dark = dark,
                    onSelect = { open(it); tab = 0; scope.launch { drawerState.close() } },
                    onMenu = { menuList = it },
                    onReorder = { persistSort(it) },
                )
                Text("记事清单", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                DraggableListSection(
                    lists = noteSorted, selectedKey = if (tab == 1) listKey else "", keyPrefix = "note:", dark = dark,
                    onSelect = { open(it); tab = 1; scope.launch { drawerState.close() } },
                    onMenu = { menuList = it },
                    onReorder = { persistSort(it) },
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { showSettings = true; scope.launch { drawerState.close() } }, modifier = Modifier.padding(start = 8.dp)) {
                    Icon(Icons.Filled.Settings, "设置")
                }
                TextButton(
                    onClick = { showNewList = true; scope.launch { drawerState.close() } },
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(4.dp)); Text("新建清单") }
                Spacer(Modifier.height(8.dp))
            }
        },
    ) {
        Scaffold(
            bottomBar = {
                if (!showSettings && !showTrash) NavigationBar {
                    NavigationBarItem(tab == 0, { tab = 0 }, label = { Text("待办") }, icon = { Icon(Icons.Filled.Check, null) })
                    NavigationBarItem(tab == 1, { tab = 1 }, label = { Text("记事") }, icon = { Icon(Icons.Filled.Create, null) })
                    NavigationBarItem(tab == 2, { tab = 2 }, label = { Text("日历") }, icon = { Icon(Icons.Filled.DateRange, null) })
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when {
                    showSettings -> SettingsScreen(dark, dataVersion, onBump = bump, onOpenTrash = { showSettings = false; showTrash = true }, onClose = { showSettings = false })
                    showTrash -> TrashScreen(dataVersion, onBump = bump, onClose = { showTrash = false; showSettings = true })
                    tab == 0 -> TasksScreen(
                        dark, listKey, dataVersion, drawerState, focusSignal,
                        onBump = bump,
                        onOpenSettings = { showSettings = true },
                        onOpenList = { open(it) },
                        onEdit = { id, prefill -> editorTaskId = id; editorPrefillDue = prefill },
                    )
                    tab == 1 -> NotesScreen(listKey, dataVersion, onBump = bump, onEdit = { noteId = it })
                    tab == 2 -> CalendarScreen(dataVersion, onBump = bump, onEdit = { id, prefill -> editorTaskId = id; editorPrefillDue = prefill })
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
    var kind by remember { mutableIntStateOf(1) }
    var colorIndex by remember { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建清单") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, placeholder = { Text("清单名称") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(kind == 1, { kind = 1 }, label = { Text("待办清单") })
                    FilterChip(kind == 2, { kind = 2 }, label = { Text("记事清单") })
                }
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
                        name.trim(), Pal.listColors[colorIndex].toArgb().toLong(), 0L, kind.toLong(),
                        UUID.randomUUID().toString(), System.currentTimeMillis(),
                    )
                    onCreated()
                } else onDismiss()
            }) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
