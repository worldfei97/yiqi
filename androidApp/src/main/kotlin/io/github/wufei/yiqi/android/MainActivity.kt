@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package io.github.wufei.yiqi.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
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
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.TaskGrouper
import io.github.wufei.yiqi.notes.IdeaActions
import java.util.UUID

private data class HabitEditorRequest(
    val habitId: Long? = null,
    val sourceIdeaId: Long? = null,
    val prefillTitle: String = "",
    val prefillDescription: String = "",
)

private val HabitEditorRequestSaver = androidx.compose.runtime.saveable.Saver<HabitEditorRequest?, List<Any>>(
    save = { req ->
        if (req == null) emptyList()
        else listOf(req.habitId ?: -1L, req.sourceIdeaId ?: -1L, req.prefillTitle, req.prefillDescription)
    },
    restore = { values ->
        if (values.isEmpty()) null
        else HabitEditorRequest(
            habitId = (values[0] as? Long)?.takeIf { it >= 0L },
            sourceIdeaId = (values[1] as? Long)?.takeIf { it >= 0L },
            prefillTitle = values[2] as? String ?: "",
            prefillDescription = values[3] as? String ?: "",
        )
    },
)

/** 四个标签页共用抽屉。清单区可滚动，新建清单和设置固定在底部。 */
class MainActivity : ComponentActivity() {
    private var quickAddSignal by mutableIntStateOf(0)
    private var newTaskSignal by mutableIntStateOf(0)
    private var openTasksSignal by mutableIntStateOf(0)
    private var openHabitsSignal by mutableIntStateOf(0)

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
        consumeIntent(intent, isCreate = true)
        setContent { Root(quickAddSignal, newTaskSignal, openTasksSignal, openHabitsSignal, 0) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        consumeIntent(intent, isCreate = false)
    }

    private fun consumeIntent(intent: Intent?, isCreate: Boolean) {
        if (intent == null) return
        val incoming = ShareIntake.extractIncoming(intent)
        if (incoming != null) {
            ShareIntake.clearIntent(intent)
            val app = applicationContext.app
            when (incoming) {
                is IncomingShare.ProjectToken -> {
                    app.appScope.launch {
                        val decoded = io.github.wufei.yiqi.core.ProjectShare.decodeToken(incoming.token)
                        decoded.onSuccess { bundle ->
                            app.postPendingProjectShare(bundle)
                        }.onFailure { err ->
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                Toast.makeText(
                                    applicationContext,
                                    err.message ?: "无法解析项目分享口令",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    }
                }
                is IncomingShare.ProjectFile -> {
                    app.appScope.launch {
                        val decoded = ShareIntake.readProjectShareFile(applicationContext, incoming.uri)
                        decoded.onSuccess { bundle ->
                            app.postPendingProjectShare(bundle)
                        }.onFailure { err ->
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                Toast.makeText(
                                    applicationContext,
                                    err.message ?: "不支持的分享文件格式",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    }
                }
                is IncomingShare.Idea -> {
                    // 应用级 IO 作用域：Activity 旋转重建不会取消图片拷贝与写库
                    app.appScope.launch {
                        val created = runCatching {
                            ShareIntake.commitSharedIdea(applicationContext, app, incoming.payload)
                        }.getOrNull()
                        if (created != null) {
                            app.notifySharedImported()
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                Toast.makeText(applicationContext, "已存入想法", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        }
        if (intent.getBooleanExtra(EXTRA_QUICK_ADD, false)) {
            if (isCreate) quickAddSignal = 1 else quickAddSignal++
            intent.removeExtra(EXTRA_QUICK_ADD)
        }
        if (intent.getBooleanExtra(EXTRA_NEW_TASK, false)) {
            if (isCreate) newTaskSignal = 1 else newTaskSignal++
            intent.removeExtra(EXTRA_NEW_TASK)
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_TASKS, false)) {
            if (isCreate) openTasksSignal = 1 else openTasksSignal++
            intent.removeExtra(EXTRA_OPEN_TASKS)
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_HABITS, false)) {
            if (isCreate) openHabitsSignal = 1 else openHabitsSignal++
            intent.removeExtra(EXTRA_OPEN_HABITS)
        }
    }

    companion object {
        const val EXTRA_QUICK_ADD = "io.github.wufei.yiqi.QUICK_ADD"
        const val EXTRA_NEW_TASK = "io.github.wufei.yiqi.NEW_TASK"
        const val EXTRA_OPEN_TASKS = "io.github.wufei.yiqi.OPEN_TASKS"
        const val EXTRA_OPEN_HABITS = "io.github.wufei.yiqi.OPEN_HABITS"
    }
}

@Composable
fun Root(
    quickAddSignal: Int = 0,
    newTaskSignal: Int = 0,
    openTasksSignal: Int = 0,
    openHabitsSignal: Int = 0,
    sharedImportedSignal: Int = 0,
) {
    val app = LocalContext.current.app
    var dataVersion by remember { mutableIntStateOf(0) }
    val bump: () -> Unit = {
        AndroidDataCache.invalidate(app.db)
        dataVersion++
    }
    LaunchedEffect(app.syncVersion.intValue) {
        if (app.syncVersion.intValue > 0) {
            AndroidDataCache.invalidate(app.db)
            dataVersion++
        }
    }
    LaunchedEffect(app.dataChangedVersion.intValue) {
        if (app.dataChangedVersion.intValue > 0) {
            AndroidDataCache.invalidate(app.db)
            dataVersion++
        }
    }
    val effectiveSharedImportedSignal = maxOf(sharedImportedSignal, app.sharedImportedVersion.intValue)
    LaunchedEffect(effectiveSharedImportedSignal) {
        if (effectiveSharedImportedSignal > 0) {
            AndroidDataCache.invalidate(app.db)
            dataVersion++
        }
    }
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
        MainScaffold(dark, dataVersion, quickAddSignal, newTaskSignal, openTasksSignal, openHabitsSignal, effectiveSharedImportedSignal, bump)
    }
    // 回到前台即触发节流增量同步（30 秒冷却 + 并发互斥，避免与冷启动轮询重复）
    val lifecycleOwner = LocalLifecycleOwner.current
    val syncScope = rememberCoroutineScope()
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME &&
                app.isAutoSyncEnabled() &&
                app.syncEngine.currentSession() != null
            ) {
                syncScope.launch {
                    val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        app.runAutoSyncIfDue(minIntervalMs = 30_000L)
                    }
                    if (result?.isSuccess == true) {
                        dataVersion++
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // 前台定时自动同步：未登录或关闭自动同步时完全静默，不打扰本地使用
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(4_000)
        while (true) {
            if (app.isAutoSyncEnabled() && app.syncEngine.currentSession() != null) {
                val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    app.runAutoSyncIfDue(minIntervalMs = 30_000L)
                }
                if (result?.isSuccess == true) {
                    dataVersion++
                }
            }
            kotlinx.coroutines.delay(5 * 60_000L)
        }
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
fun MainScaffold(
    dark: Boolean,
    dataVersion: Int,
    quickAddSignal: Int,
    newTaskSignal: Int = 0,
    openTasksSignal: Int = 0,
    openHabitsSignal: Int = 0,
    sharedImportedSignal: Int = 0,
    bump: () -> Unit,
) {
    val app = LocalContext.current.app
    var tab by rememberSaveable {
        mutableIntStateOf(
            when {
                openHabitsSignal > 0 -> 2
                openTasksSignal > 0 || newTaskSignal > 0 -> 1
                else -> 0
            },
        )
    } // 0 想法 1 待办 2 习惯 3 记事
    var focusSignal by remember { mutableIntStateOf(0) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var expandSyncInSettings by remember { mutableStateOf(false) }
    var showTrash by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(quickAddSignal) {
        if (quickAddSignal > 0) {
            tab = 0
            showSettings = false
            showTrash = false
            focusSignal = quickAddSignal
        }
    }
    var consumedShared by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(sharedImportedSignal) {
        if (sharedImportedSignal > consumedShared) {
            consumedShared = sharedImportedSignal
            tab = 0
            showSettings = false
            showTrash = false
        }
    }
    var listKey by rememberSaveable { mutableStateOf("today") }
    var noteListId by rememberSaveable { mutableStateOf<Long?>(null) }
    var editorTaskId by rememberSaveable { mutableStateOf<Long?>(null) } // -1 = 新建
    var editorPrefillDue by rememberSaveable { mutableStateOf<Long?>(null) }
    var editorPrefillPriority by rememberSaveable { mutableStateOf<Long?>(null) }
    var editorPrefillProjectId by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(newTaskSignal) {
        if (newTaskSignal > 0) {
            tab = 1
            showSettings = false
            showTrash = false
            editorTaskId = -1L
            editorPrefillDue = null
            editorPrefillPriority = null
            editorPrefillProjectId = null
        }
    }
    var noteId by rememberSaveable { mutableStateOf<Long?>(null) } // -1 = 新建
    var notePrefillListId by rememberSaveable { mutableStateOf<Long?>(null) }
    var openIdeaId by remember { mutableStateOf<Long?>(null) }
    var habitEditor by rememberSaveable(stateSaver = HabitEditorRequestSaver) { mutableStateOf<HabitEditorRequest?>(null) }
    var habitDetailId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showGlobalSearch by rememberSaveable { mutableStateOf(false) }
    var showNewList by rememberSaveable { mutableStateOf(false) }
    var tasksCollapsed by remember { mutableStateOf(app.prefs.getBoolean("drawer_sec_tasks_collapsed", false)) }
    var habitsCollapsed by remember { mutableStateOf(app.prefs.getBoolean("drawer_sec_habits_collapsed", false)) }
    var notesCollapsed by remember { mutableStateOf(app.prefs.getBoolean("drawer_sec_notes_collapsed", false)) }
    // 抽屉快捷项目：长按菜单与项目编辑器 / 删除弹窗宿主（-1 = 新建）
    var drawerMenuProject by remember { mutableStateOf<io.github.wufei.yiqi.db.Projects?>(null) }
    var drawerProjectEditorId by rememberSaveable { mutableStateOf<Long?>(null) }
    var drawerArchiveProject by remember { mutableStateOf<io.github.wufei.yiqi.db.Projects?>(null) }
    var drawerDeleteProject by remember { mutableStateOf<io.github.wufei.yiqi.db.Projects?>(null) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val screenStateHolder = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()

    if (listKey == "nodate") listKey = "today"

    LaunchedEffect(openTasksSignal) {
        if (openTasksSignal > 0) {
            tab = 1
            showSettings = false
            showTrash = false
        }
    }
    LaunchedEffect(openHabitsSignal) {
        if (openHabitsSignal > 0) {
            tab = 2
            showSettings = false
            showTrash = false
        }
    }

    fun open(key: String) {
        when {
            key == "habits" -> tab = 2
            key.startsWith("note:") -> {
                noteListId = key.removePrefix("note:").toLongOrNull()
                tab = 3
            }
            else -> {
                listKey = if (key == "nodate") "today" else key
                tab = 1
            }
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

    val snapshot = remember(dataVersion) { AndroidDataCache.getOrLoad(app.db, dataVersion) }
    val lists = snapshot.aliveLists
    val noteSorted = lists.filter { it.default_kind == 2L && it.uuid != UNFILED_LIST_UUID }
        .sortedWith(compareByDescending<io.github.wufei.yiqi.db.Lists> { it.pin }.thenBy { it.sort })
    val unfiledId = remember(dataVersion) { app.unfiledListId() }
    val ideaCount = snapshot.ideaCount
    val habitPendingCount = remember(snapshot) {
        val now = System.currentTimeMillis()
        val today = HabitMath.todayDate(now, Ui.zone)
        snapshot.activeHabits.count { h ->
            HabitMath.statusOnDate(h, snapshot.habitLogsByHabit[h._id].orEmpty(), today).bucket == HabitMath.TodayBucket.DUE_PENDING
        }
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
                    val taskTint = toyTint(ToyKind.SKY)
                    val habitTint = toyTint(ToyKind.MINT)
                    val noteTint = toyTint(ToyKind.CORAL)
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        // 不透明混色：半透明底 + toyShadow 会在浅深色下都产生透底色带/合成接缝
                        color = Toy.blend(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.background,
                            0.5f,
                        ),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp)
                            .toyShadow(RoundedCornerShape(24.dp), 3.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        ) {
                            Box(
                                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(BrandTileBrush)
                                    .toyShadow(RoundedCornerShape(14.dp), 2.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(painter = rememberVectorPainter(IcBrandMark), contentDescription = null, modifier = Modifier.size(44.dp))
                            }
                            Spacer(Modifier.width(13.dp))
                            Column(Modifier.weight(1f)) {
                                Text("意栖", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    "意有所栖，行有所归",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                                )
                            }
                            YiqiMascot(mood = MascotMood.HAPPY, size = 48.dp, active = drawerState.isOpen)
                            IconButton(
                                onClick = { scope.launch { drawerState.close() } },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                    "收起抽屉",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                                )
                            }
                        }
                    }
                    val smartCounts = remember(snapshot) {
                        TaskGrouper.counts(snapshot.aliveTasks, Ui.zone, System.currentTimeMillis())
                    }
                    // 项目入口徽标 + 活跃项目快捷列表（彩色圆点 + 未完成主任务数）
                    val projectCount = snapshot.activeProjects.size
                    val quickProjects = remember(snapshot) {
                        val undoneByProject = snapshot.aliveTasks
                            .filter { it.project_id != null }
                            .groupBy { it.project_id!! }
                            .mapValues { (_, list) -> list.count { it.done == 0L } }
                        snapshot.activeProjects.map { it to (undoneByProject[it._id] ?: 0) }
                    }
                    val drawerAnimDuration = if (Pal.dynamicMotion) 180 else 0
                    DrawerSectionLabel(
                        text = "待办",
                        collapsed = tasksCollapsed,
                        badgeCount = smartCounts["today"] ?: 0,
                        onToggle = {
                            val next = !tasksCollapsed
                            tasksCollapsed = next
                            app.prefs.edit().putBoolean("drawer_sec_tasks_collapsed", next).apply()
                        },
                    )
                    AnimatedVisibility(
                        visible = !tasksCollapsed,
                        enter = expandVertically(tween(drawerAnimDuration)) + fadeIn(tween(drawerAnimDuration)),
                        exit = shrinkVertically(tween(drawerAnimDuration)) + fadeOut(tween(drawerAnimDuration)),
                    ) {
                        DrawerGroup {
                            listOf(
                                Triple("today", "今天", IcToday),
                                Triple("week", "最近7天", IcWeek7),
                                Triple("plan", "计划", IcPlan),
                                Triple("done", "已完成", IcDone),
                            ).forEach { (key, name, ic) ->
                                val active = listKey == key && !showSettings && !showTrash && tab == 1
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp).fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (active) taskTint.fill else Color.Transparent)
                                        .clickable { open(key); scope.launch { drawerState.close() } }
                                        .padding(horizontal = 12.dp),
                                ) {
                                    Icon(
                                        ic, null, Modifier.size(20.dp),
                                        tint = if (active) taskTint.content else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        name, fontSize = 15.sp,
                                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                        color = if (active) taskTint.content else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (key != "done") {
                                        DrawerCountBadge(smartCounts[key] ?: 0, active, taskTint)
                                    }
                                }
                            }
                            // 「项目」入口：待办域内的一级结构化视图（底部 4 Tab 不变）
                            run {
                                val active = listKey == "projects" && !showSettings && !showTrash && tab == 1
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp).fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (active) taskTint.fill else Color.Transparent)
                                        .clickable { open("projects"); scope.launch { drawerState.close() } }
                                        .padding(horizontal = 12.dp),
                                ) {
                                    Icon(
                                        IcProject, null, Modifier.size(20.dp),
                                        tint = if (active) taskTint.content else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        "项目", fontSize = 15.sp,
                                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                        color = if (active) taskTint.content else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (projectCount > 0) {
                                        DrawerCountBadge(projectCount, active, taskTint)
                                    }
                                }
                            }
                            // 活跃项目快捷列表：彩色圆点 + 名称 + 未完成主任务数；长按弹菜单
                            quickProjects.forEach { (p, undone) ->
                                val active = listKey == "project:${p._id}" && !showSettings && !showTrash && tab == 1
                                val dotColor = Pal.paint(Color(p.color.toInt()), dark)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp).fillMaxWidth()
                                        .heightIn(min = 42.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (active) taskTint.fill else Color.Transparent)
                                        .combinedClickable(
                                            onClick = { open("project:${p._id}"); scope.launch { drawerState.close() } },
                                            onLongClick = { drawerMenuProject = p },
                                        )
                                        .padding(horizontal = 12.dp),
                                ) {
                                    Box(Modifier.size(10.dp).background(dotColor, CircleShape))
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        p.title, fontSize = 14.sp,
                                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                        color = if (active) taskTint.content else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (undone > 0) {
                                        DrawerCountBadge(undone, active, taskTint)
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    DrawerSectionLabel(
                        text = "习惯",
                        collapsed = habitsCollapsed,
                        badgeCount = habitPendingCount,
                        onToggle = {
                            val next = !habitsCollapsed
                            habitsCollapsed = next
                            app.prefs.edit().putBoolean("drawer_sec_habits_collapsed", next).apply()
                        },
                    )
                    AnimatedVisibility(
                        visible = !habitsCollapsed,
                        enter = expandVertically(tween(drawerAnimDuration)) + fadeIn(tween(drawerAnimDuration)),
                        exit = shrinkVertically(tween(drawerAnimDuration)) + fadeOut(tween(drawerAnimDuration)),
                    ) {
                        DrawerGroup {
                            val active = !showSettings && !showTrash && tab == 2
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp).fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (active) habitTint.fill else Color.Transparent)
                                    .clickable { open("habits"); scope.launch { drawerState.close() } }
                                    .padding(horizontal = 12.dp),
                            ) {
                                Icon(
                                    IcHabit, null, Modifier.size(20.dp),
                                    tint = if (active) habitTint.content else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    "今日打卡", fontSize = 15.sp,
                                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                    color = if (active) habitTint.content else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                DrawerCountBadge(habitPendingCount, active, habitTint)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    DrawerSectionLabel(
                        text = "记事清单",
                        collapsed = notesCollapsed,
                        badgeCount = noteSorted.size,
                        onToggle = {
                            val next = !notesCollapsed
                            notesCollapsed = next
                            app.prefs.edit().putBoolean("drawer_sec_notes_collapsed", next).apply()
                        },
                    )
                    AnimatedVisibility(
                        visible = !notesCollapsed,
                        enter = expandVertically(tween(drawerAnimDuration)) + fadeIn(tween(drawerAnimDuration)),
                        exit = shrinkVertically(tween(drawerAnimDuration)) + fadeOut(tween(drawerAnimDuration)),
                    ) {
                        DrawerGroup {
                            run {
                                val active = noteListId == null && !showSettings && !showTrash && tab == 3
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp).fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (active) noteTint.fill else Color.Transparent)
                                        .clickable { open("note:all"); scope.launch { drawerState.close() } }
                                        .padding(horizontal = 12.dp),
                                ) {
                                    Icon(
                                        IcNote, null, Modifier.size(20.dp),
                                        tint = if (active) noteTint.content else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        "全部记事", fontSize = 15.sp,
                                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                        color = if (active) noteTint.content else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            DraggableListSection(
                                lists = noteSorted, selectedKey = if (tab == 3) "note:$noteListId" else "", keyPrefix = "note:", dark = dark,
                                selectedFill = noteTint.fill,
                                selectedContent = noteTint.content,
                                onSelect = { open(it); scope.launch { drawerState.close() } },
                                onMenu = { menuList = it },
                                onDragActiveChange = { reorderingNoteLists = it },
                                onReorder = { persistSort(it) },
                            )
                        }
                    }
                }
                DrawerSyncStatusRow(
                    dataVersion = dataVersion,
                    dark = dark,
                    onOpenSyncSettings = {
                        expandSyncInSettings = true
                        showSettings = true
                        showTrash = false
                        scope.launch { drawerState.close() }
                    },
                    onQuickSync = {
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            app.runAutoSyncIfDue(minIntervalMs = 0L, ignoreAutoToggle = true)
                        }
                    },
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                            .clickable { showNewList = true; scope.launch { drawerState.close() } }
                            .padding(horizontal = 14.dp),
                    ) {
                        Icon(Icons.Filled.Add, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Text("新建记事清单", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier.size(48.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f))
                            .clickable { expandSyncInSettings = false; showSettings = true; scope.launch { drawerState.close() } },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Settings, "设置", modifier = Modifier.size(25.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
            val keyboardPadding = if ((tab == 0 || showSettings) && !showTrash) {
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
                    screenStateHolder.SaveableStateProvider(key) {
                    when (key) {
                        "settings" -> SettingsScreen(
                            dark = dark,
                            dataVersion = dataVersion,
                            expandSyncInitially = expandSyncInSettings,
                            onBump = bump,
                            onOpenTrash = { showSettings = false; showTrash = true },
                            onClose = { expandSyncInSettings = false; showSettings = false },
                        )
                        "trash" -> TrashScreen(dataVersion, onBump = bump, onClose = { showTrash = false; showSettings = true })
                        "tab:0" -> IdeasScreen(
                            dark = dark,
                            dataVersion = dataVersion,
                            drawerState = drawerState,
                            focusSignal = focusSignal,
                            openIdeaId = openIdeaId,
                            onConsumedOpenIdea = { openIdeaId = null },
                            onConvertToHabit = { ideaId, prefillTitle, prefillDescription ->
                                habitEditor = HabitEditorRequest(
                                    habitId = null,
                                    sourceIdeaId = ideaId,
                                    prefillTitle = prefillTitle,
                                    prefillDescription = prefillDescription,
                                )
                            },
                            onOpenGlobalSearch = { showGlobalSearch = true },
                            onBump = bump,
                        )
                        "tab:1" -> TasksScreen(
                            dark = dark,
                            listKey = listKey,
                            dataVersion = dataVersion,
                            drawerState = drawerState,
                            editorOpen = editorTaskId != null,
                            onBump = bump,
                            onOpenList = { open(it) },
                            onOpenGlobalSearch = { showGlobalSearch = true },
                            onOpenNote = { id ->
                                notePrefillListId = noteListId
                                noteId = id
                            },
                            onEdit = { id, prefill, prio, projectId ->
                                editorTaskId = id
                                editorPrefillDue = prefill
                                editorPrefillPriority = prio
                                editorPrefillProjectId = projectId
                            },
                        )
                        "tab:2" -> HabitsScreen(
                            dark = dark,
                            dataVersion = dataVersion,
                            drawerState = drawerState,
                            onBump = bump,
                            onOpenGlobalSearch = { showGlobalSearch = true },
                            onOpenDetail = { id -> habitDetailId = id },
                            onEditHabit = { id -> habitEditor = HabitEditorRequest(habitId = id) },
                        )
                        else -> {
                            val effectiveNoteListId = noteListId?.takeIf { it != unfiledId }
                            val selectedList = noteSorted.firstOrNull { it._id == effectiveNoteListId }
                            // 选中清单已被删除：回退「全部记事」，避免标题显示全部却渲染空列表
                            val resolvedNoteListId = if (effectiveNoteListId != null && selectedList == null) null else effectiveNoteListId
                            NotesScreen(
                                listId = resolvedNoteListId,
                                listName = selectedList?.name ?: "全部记事",
                                dataVersion = dataVersion,
                                drawerState = drawerState,
                                onBump = bump,
                                onOpenGlobalSearch = { showGlobalSearch = true },
                                onOpenProject = { pid -> open("project:$pid") },
                                onEdit = { id ->
                                    notePrefillListId = resolvedNoteListId
                                    noteId = id
                                },
                            )
                        }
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
            prefillPriority = editorPrefillPriority,
            prefillProjectId = editorPrefillProjectId,
            dataVersion = dataVersion,
            onBump = bump,
            onClose = {
                editorTaskId = null
                editorPrefillDue = null
                editorPrefillPriority = null
                editorPrefillProjectId = null
            },
        )
    }
    if (noteId != null) {
        NoteEditorSheet(noteId!!.takeIf { it > 0 }, notePrefillListId, dark, dataVersion, bump) { noteId = null }
    }
    habitDetailId?.let { hid ->
        HabitDetailSheet(
            dark = dark,
            habitId = hid,
            dataVersion = dataVersion,
            onBump = bump,
            onEdit = { habitEditor = HabitEditorRequest(habitId = hid) },
            onClose = { habitDetailId = null },
        )
    }
    habitEditor?.let { req ->
        HabitEditorSheet(
            dark = dark,
            habitId = req.habitId,
            sourceIdeaId = req.sourceIdeaId,
            prefillTitle = req.prefillTitle,
            prefillDescription = req.prefillDescription,
            dataVersion = dataVersion,
            onBump = bump,
            onClose = { habitEditor = null },
        )
    }
    if (showGlobalSearch) {
        GlobalSearchDialog(
            dark = dark,
            dataVersion = dataVersion,
            onOpenIdea = { id ->
                showSettings = false
                showTrash = false
                tab = 0
                openIdeaId = id
            },
            onOpenTask = { id ->
                showSettings = false
                showTrash = false
                tab = 1
                editorTaskId = id
                editorPrefillDue = null
                editorPrefillPriority = null
                editorPrefillProjectId = null
            },
            onOpenHabit = { id ->
                showSettings = false
                showTrash = false
                tab = 2
                habitDetailId = id
            },
            onOpenNote = { id ->
                showSettings = false
                showTrash = false
                tab = 3
                notePrefillListId = noteListId
                noteId = id
            },
            onOpenProject = { id ->
                showSettings = false
                showTrash = false
                open("project:$id")
            },
            onClose = { showGlobalSearch = false },
        )
    }
    if (showNewList) {
        NewListDialog(dark, onCreated = { id ->
            notesCollapsed = false
            app.prefs.edit().putBoolean("drawer_sec_notes_collapsed", false).apply()
            open("note:$id")
            bump()
            showNewList = false
        }, onDismiss = { showNewList = false })
    }
    // 抽屉快捷项目：长按菜单（编辑/置顶/完成/归档/删除）与编辑器 / 删除双选项弹窗宿主
    drawerMenuProject?.let { p ->
        val moveGroup = remember(snapshot, p._id, p.pin, p.status) {
            ProjectMath.sortProjects(
                snapshot.activeProjects.filter { it.status == p.status && (it.pin != 0L) == (p.pin != 0L) },
            )
        }
        val moveIndex = moveGroup.indexOfFirst { it._id == p._id }
        ProjectMenuDialog(
            project = p,
            onDismiss = { drawerMenuProject = null },
            onEdit = {
                drawerMenuProject = null
                drawerProjectEditorId = p._id
            },
            onTogglePin = {
                val now = System.currentTimeMillis()
                ProjectActions.setProjectPin(app.db, p._id, if (p.pin == 0L) 1L else 0L, now)
                drawerMenuProject = null
                bump()
            },
            onComplete = {
                ProjectActions.setProjectStatus(app.db, p._id, ProjectMath.ProjectStatus.COMPLETED, System.currentTimeMillis())
                drawerMenuProject = null
                bump()
            },
            onArchive = {
                drawerMenuProject = null
                drawerArchiveProject = p
            },
            onReopen = {
                ProjectActions.setProjectStatus(app.db, p._id, ProjectMath.ProjectStatus.ACTIVE, System.currentTimeMillis())
                drawerMenuProject = null
                bump()
            },
            onMoveUp = {
                ProjectActions.moveProject(app.db, p._id, up = true, nowMillis = System.currentTimeMillis())
                drawerMenuProject = null
                bump()
            },
            onMoveDown = {
                ProjectActions.moveProject(app.db, p._id, up = false, nowMillis = System.currentTimeMillis())
                drawerMenuProject = null
                bump()
            },
            canMoveUp = moveIndex > 0,
            canMoveDown = moveIndex in 0 until moveGroup.lastIndex,
            onDelete = {
                drawerMenuProject = null
                drawerDeleteProject = p
            },
        )
    }
    drawerArchiveProject?.let { p ->
        ArchiveProjectDialog(
            project = p,
            onBump = bump,
            onDismiss = { drawerArchiveProject = null },
        )
    }
    drawerDeleteProject?.let { p ->
        DeleteProjectDialog(
            project = p,
            onBump = bump,
            onDeleted = {
                if (listKey == "project:${p._id}") open("projects")
            },
            onDismiss = { drawerDeleteProject = null },
        )
    }
    drawerProjectEditorId?.let { id ->
        ProjectEditorSheet(
            projectId = id.takeIf { it > 0 },
            dark = dark,
            dataVersion = dataVersion,
            onBump = bump,
            onClose = { drawerProjectEditorId = null },
        )
    }
    app.pendingProjectShare.value?.let { pendingBundle ->
        ProjectImportPreviewSheet(
            bundle = pendingBundle,
            dark = dark,
            onImported = { res ->
                app.pendingProjectShare.value = null
                bump()
                open("project:${res.projectId}")
            },
            onDismiss = { app.pendingProjectShare.value = null },
        )
    }
    menuList?.let { l ->
        ListMenuDialog(l, onDismiss = { menuList = null }, onBump = bump, onDeleted = {
            if (noteListId == l._id) noteListId = null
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
    val dark = colors.background.luminance() < 0.4f
    val barShape = RoundedCornerShape(28.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Surface(
            shape = barShape,
            color = colors.surface,
            border = Pal.softCardBorder(colors),
            modifier = Modifier.fillMaxWidth().toyShadow(barShape, 6.dp, dark),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val items = listOf(0 to "想法", 1 to "待办", 2 to "习惯", 3 to "记事")
                items.forEach { (idx, label) ->
                    val selected = tab == idx
                    val candy = when (idx) {
                        0 -> Toy.sunny
                        1 -> Toy.sky
                        2 -> Toy.mint
                        else -> Toy.coral
                    }
                    val candyLine = when (idx) {
                        0 -> Toy.sunnyLine
                        1 -> Toy.skyLine
                        2 -> Toy.mintLine
                        else -> Toy.coralLine
                    }
                    val tint = if (selected) colors.onSurface else colors.onSurfaceVariant
                    val itemShape = RoundedCornerShape(18.dp)
                    val interaction = remember { MutableInteractionSource() }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 54.dp)
                            .bouncyPress(interaction, pressedScale = 0.9f)
                            .clip(itemShape)
                            .background(
                                if (selected) candy.copy(alpha = if (dark) 0.22f else 0.5f) else Color.Transparent,
                            )
                            .then(
                                if (selected) {
                                    Modifier.border(1.dp, candyLine.copy(alpha = 0.45f), itemShape)
                                } else Modifier,
                            )
                            .clickable(
                                interactionSource = interaction,
                                indication = LocalIndication.current,
                            ) { onSelect(idx) }
                            .padding(horizontal = 4.dp, vertical = 5.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            CandyTabIcon(kind = idx, size = 22.dp, dark = dark)
                            if (idx == 0 && ideaCount > 0) {
                                Spacer(Modifier.width(4.dp))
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
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = tint,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerSyncStatusRow(
    dataVersion: Int,
    dark: Boolean,
    onOpenSyncSettings: () -> Unit,
    onQuickSync: () -> Unit,
) {
    val app = LocalContext.current.app
    val syncVer = app.syncVersion.intValue
    val running = app.syncRunning.value
    val session = remember(dataVersion, syncVer) { app.syncEngine.currentSession() }
    val state = remember(dataVersion, syncVer) { app.syncEngine.currentState() }
    val failed = session != null && !running && state.consecutiveFailures > 0 && state.lastError.isNotBlank()
    val dotColor = when {
        running -> MaterialTheme.colorScheme.primary
        session == null -> MaterialTheme.colorScheme.outline
        failed -> MaterialTheme.colorScheme.error
        state.lastSyncAt > 0L -> if (dark) Color(0xFF6FCF97) else Color(0xFF10B981)
        else -> MaterialTheme.colorScheme.primary
    }
    val text = when {
        running -> "正在同步…"
        session == null -> "本地模式 · 离线可用"
        failed -> "同步失败 · 点按查看"
        state.lastSyncAt > 0L -> "已同步 ${Ui.time(state.lastSyncAt)}"
        else -> "已登录 · 点按同步"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (failed) MaterialTheme.colorScheme.errorContainer.copy(alpha = if (dark) 0.35f else 0.65f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            )
            .clickable(onClick = onOpenSyncSettings)
            .padding(start = 12.dp, end = if (session != null && !running) 6.dp else 12.dp),
    ) {
        Box(Modifier.size(8.dp).background(dotColor, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 12.5.sp,
            fontWeight = if (failed) FontWeight.SemiBold else FontWeight.Medium,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (session != null && !running) {
            TextButton(
                onClick = onQuickSync,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.heightIn(min = 32.dp),
            ) {
                Text("同步", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun DrawerGroup(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.62f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f), shape)
            .padding(vertical = 4.dp),
    ) {
        content()
    }
}

@Composable
private fun DrawerCountBadge(count: Int, active: Boolean, tint: ToyTint) {
    if (count <= 0) return
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (active) tint.content.copy(alpha = 0.16f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
            )
            .padding(horizontal = 8.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            count.toString(),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (active) tint.content else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DrawerSectionLabel(
    text: String,
    collapsed: Boolean,
    badgeCount: Int = 0,
    onToggle: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (collapsed && badgeCount > 0) {
            Box(
                Modifier
                    .padding(end = 6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f))
                    .padding(horizontal = 7.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    badgeCount.toString(),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
            if (collapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown,
            if (collapsed) "展开$text" else "收起$text",
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.outline,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { ToySheetDragHandle() },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding(),
        ) {
            EditorHeading("新建记事清单")
            TextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text("清单名称，例如：读书笔记", fontSize = 14.sp) },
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
            Spacer(Modifier.height(8.dp))
            MenuRow(listIcon(icon), "样式", iconTint = Pal.paint(color, dark)) { showStyle = true }
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("取消") }
                Spacer(Modifier.width(8.dp))
                ToySavePill(
                    enabled = name.isNotBlank(),
                    label = "创建",
                    onClick = {
                        val uuid = UUID.randomUUID().toString()
                        val lists = app.db.yiqi.listsQueries
                        lists.insertList(name.trim(), color.toArgb().toLong(), icon, 2L, uuid, System.currentTimeMillis())
                        onCreated(lists.selectListIdByUuid(uuid).executeAsOne())
                    },
                )
            }
        }
    }
}
