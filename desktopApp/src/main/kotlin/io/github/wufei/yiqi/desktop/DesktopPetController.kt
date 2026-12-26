@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.awt.Desktop
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.swing.SwingUtilities
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * 意栖桌面桌宠运行时控制器：
 * - 1s 心跳：驱动番茄专注倒计时与自定义间隔/每日提醒调度；
 * - 1.5s 巡检：全屏游戏/视频自动隐身；
 * - 14s 自主漫步：任务栏上方随机散步与打盹；
 * - 双向联动 DesktopApp：待办/习惯提醒气泡播报、完成/打卡庆祝与队列同步。
 */
object DesktopPetController {

    const val BASE_WINDOW_WIDTH = 276
    const val BASE_WINDOW_HEIGHT = 304
    const val PET_SPRITE_SIZE_DP = 186f
    const val PET_SPRITE_BOTTOM_PADDING_DP = 28f

    /** 顶部为气泡预留的固定高度，不随桌宠缩放档位变化，避免长气泡压住头顶/按钮。 */
    private const val PET_BUBBLE_HEADROOM_DP = 140

    val enabled = mutableStateOf(true)
    val hideWhileWriting = mutableStateOf(false)
    val writing = mutableStateOf(false)
    val offerPet = mutableStateOf(false)
    val fullscreenHidden = mutableStateOf(false)
    val character = mutableStateOf(PetCharacter.DEEPSEEK)
    val behavior = mutableStateOf(PetBehaviorState.IDLE)
    val facingLeft = mutableStateOf(false)
    val bubbleText = mutableStateOf<String?>(null)
    val activeAlert = mutableStateOf<PetBubbleAlert?>(null)
    val pomodoro = mutableStateOf(PomodoroState())
    val panelOpen = mutableStateOf(false)
    val panelTab = mutableStateOf(PetPanelTab.REMINDER)
    val panelPinned = mutableStateOf(false)
    val petScale = mutableStateOf(1.0f)
    val autoRoam = mutableStateOf(true)
    val hideOnFullscreen = mutableStateOf(true)
    val bubbleForYiqiReminders = mutableStateOf(true)
    val playSoundForCustomReminders = mutableStateOf(true)
    val quietHoursEnabled = mutableStateOf(false)
    val quietStartMin = mutableStateOf(22 * 60)
    val quietEndMin = mutableStateOf(8 * 60 + 30)
    val reminders = mutableStateOf<List<PetCustomReminder>>(emptyList())
    val windowX = mutableStateOf(0)
    val windowY = mutableStateOf(0)
    val dragging = mutableStateOf(false)

    /** 抛掷过程中的身体倾斜角（度），由速度驱动、松手后归零。 */
    val flingTilt = mutableStateOf(0f)

    /** 最近一次落地的时间戳，用于在脚下画一圈尘土。 */
    val landingPulse = mutableStateOf(0L)

    /** 指针是否正压在桌宠上（由悬浮窗回填），用于决策整窗是否保持可点击。 */
    val pointerOverPet = mutableStateOf(false)

    /** 是否允许拖到窗口上沿时坐上去。 */
    val sitOnWindows = mutableStateOf(true)

    /** 当前是否正坐在某个窗口上。 */
    val seated = mutableStateOf(false)

    /** 3D 渲染模式（实验）：加载用户导入的 VRM 模型。 */
    val render3d = mutableStateOf(false)

    /** 已导入的 VRM 绝对路径（可为空）。 */
    val vrmPath = mutableStateOf<String?>(null)

    val webhookEnabled = mutableStateOf(true)
    val webhookPort = mutableStateOf(18742)
    val webhookAutoSwitchCharacter = mutableStateOf(true)
    val webhookToken = mutableStateOf("")
    val webhookRunning = mutableStateOf(false)
    val webhookStatusText = mutableStateOf("未启动")
    val recentAiResults = mutableStateOf<List<PetBubbleAlert.AiResult>>(emptyList())
    val thinkingSource = mutableStateOf<String?>(null)
    val spritePackVersion = mutableStateOf(0L)

    val externalPetsDir: File get() = File(DesktopApp.dataDir, "pets")

    private lateinit var store: PetConfigStore
    private var webhookServer: DesktopPetWebhookServer? = null
    private var executor: ScheduledExecutorService? = null
    private var behaviorResetFuture: ScheduledFuture<*>? = null
    private var bubbleResetFuture: ScheduledFuture<*>? = null
    private var saveFuture: ScheduledFuture<*>? = null
    private var roamStepFuture: ScheduledFuture<*>? = null
    private val roamSessionCounter = AtomicLong(0L)
    @Volatile private var lastPetRewardMs: Long = 0L
    @Volatile private var initialized = false
    @Volatile private var petHwnd: Long = 0L
    @Volatile private var clickThrough: Boolean? = null

    private val velocitySampler = PetVelocitySampler()
    @Volatile private var flingState: PetMotionState? = null
    @Volatile private var flingLastNanos: Long = 0L
    private var flingFuture: ScheduledFuture<*>? = null

    @Volatile private var petWindowRef: java.awt.Window? = null
    @Volatile private var seatHwnd: Long = 0L
    @Volatile private var seatDx: Int = 0
    @Volatile private var seatDy: Int = 0
    @Volatile private var lastSeatX: Int = Int.MIN_VALUE
    @Volatile private var lastSeatY: Int = Int.MIN_VALUE
    @Volatile private var lastZOrderFixMs: Long = 0L
    private var seatFollowFuture: ScheduledFuture<*>? = null

    fun windowWidthPx(): Int = (BASE_WINDOW_WIDTH * petScale.value).roundToInt()

    fun windowHeightForScale(scale: Float): Int = maxOf(
        (BASE_WINDOW_HEIGHT * scale).roundToInt(),
        ((PET_SPRITE_SIZE_DP + PET_SPRITE_BOTTOM_PADDING_DP) * scale).roundToInt() + PET_BUBBLE_HEADROOM_DP,
    )

    fun windowHeightPx(): Int = windowHeightForScale(petScale.value)

    fun isPetWindowVisible(): Boolean =
        enabled.value && !fullscreenHidden.value && !(hideWhileWriting.value && writing.value)

    // --- 透明像素点击穿透 ---

    /** 悬浮窗创建/销毁时回填原生句柄；返回 false 表示窗口 peer 还没创建好。 */
    fun attachPetWindow(window: java.awt.Window): Boolean {
        petWindowRef = window
        petHwnd = DesktopPetWin32.windowHandle(window)
        clickThrough = null
        lastClickCursor = null
        lastClickStateKey = null
        if (petHwnd == 0L) return false
        refreshClickThrough()
        return true
    }

    fun detachPetWindow() {
        leaveSeat(restoreTopmost = false)
        petWindowRef = null
        petHwnd = 0L
        clickThrough = null
        lastClickCursor = null
        lastClickStateKey = null
        onEdt { dragging.value = false }
    }

    fun setPointerOverPet(over: Boolean) {
        if (pointerOverPet.value == over) return
        onEdt { if (pointerOverPet.value != over) pointerOverPet.value = over }
    }

    private var lastClickCursor: Pair<Int, Int>? = null
    private var lastClickStateKey: String? = null

    private fun refreshClickThrough() {
        val hwnd = petHwnd
        if (hwnd == 0L) return
        val cursor = DesktopPetWin32.cursorScreenPoint()
        val stateKey = "${enabled.value}:${fullscreenHidden.value}:${dragging.value}:${pointerOverPet.value}:${bubbleText.value != null}:${activeAlert.value != null}:${pomodoro.value.status}:${windowX.value}:${windowY.value}:${facingLeft.value}:${petScale.value}"
        if (cursor == lastClickCursor && stateKey == lastClickStateKey) return
        lastClickCursor = cursor
        lastClickStateKey = stateKey
        val through = computeClickThrough(cursor)
        if (through == clickThrough) return
        clickThrough = through
        DesktopPetWin32.setClickThrough(hwnd, through)
    }

    /**
     * 命中规则（自上而下短路）：
     * 1. 拖拽中 / 指针已进入桌宠 → 整窗可点；
     * 2. 气泡显示时顶部留白区可点（否则气泡上的按钮点不到）；
     * 3. 其余交给立绘 alpha 掩码，压在角色身上才算命中。
     */
    private fun computeClickThrough(cursor: Pair<Int, Int>? = DesktopPetWin32.cursorScreenPoint()): Boolean {
        if (!isPetWindowVisible()) return true
        if (dragging.value) return false

        val cur = cursor ?: return true
        val winW = windowWidthPx()
        val winH = windowHeightPx()
        val localX = cur.first - windowX.value
        val localY = cur.second - windowY.value
        val inside = localX in 0 until winW && localY in 0 until winH

        if (pointerOverPet.value && inside) return false
        if (!inside) {
            // 窗口变穿透后 AWT 不一定能收到 mouseExited，这里兜底清掉悬停态，避免工具栏卡住
            setPointerOverPet(false)
            return true
        }

        val bubbleVisible = bubbleText.value != null ||
            activeAlert.value != null ||
            pomodoro.value.status != PomodoroStatus.IDLE
        if (bubbleVisible) {
            val headroomPx = (winH - (PET_SPRITE_SIZE_DP + PET_SPRITE_BOTTOM_PADDING_DP) * petScale.value)
                .toInt()
                .coerceAtLeast(0)
            if (localY <= headroomPx) return false
        }

        val scale = petScale.value
        val uv = PetPointerMath.spriteUv(
            localX = localX,
            localY = localY,
            winW = winW,
            winH = winH,
            spriteSize = PET_SPRITE_SIZE_DP * scale,
            bottomPadding = PET_SPRITE_BOTTOM_PADDING_DP * scale,
        ) ?: return true
        val sampleU = if (facingLeft.value) 1f - uv.first else uv.first
        // null（掩码未就绪）时按可点处理，与 PetHitMask 文档一致
        return PetHitMask.isOpaque(sampleU, uv.second) == false
    }

    fun init(configFile: File = File(DesktopApp.dataDir, "pet.json")) {
        if (initialized) return
        initialized = true
        store = PetConfigStore(configFile)
        val now = System.currentTimeMillis()
        val loaded = store.load(now)
        val cfg = if (offerPet.value) loaded.copy(enabled = false) else loaded
        val todayYmd = PetReminderScheduler.todayYmdString(now, desktopZone)

        val winW = (BASE_WINDOW_WIDTH * cfg.petScale).roundToInt()
        val winH = windowHeightForScale(cfg.petScale)
        val (initX, initY) = if (cfg.posX != null && cfg.posY != null) {
            val area = DesktopPetWin32.workAreaForPoint(cfg.posX, cfg.posY)
            DesktopPetWin32.snapPetPosition(cfg.posX, cfg.posY, winW, winH, area)
        } else {
            DesktopPetWin32.defaultBottomRightPosition(winW, winH)
        }

        val initialPomodoro = PomodoroState(
            status = PomodoroStatus.IDLE,
            mode = PomodoroMode.FOCUS,
            focusMinutes = cfg.pomodoroFocusMin,
            breakMinutes = cfg.pomodoroBreakMin,
            remainingSeconds = cfg.pomodoroFocusMin * 60,
            completedDateYmd = cfg.pomodoroDateYmd,
            completedToday = cfg.pomodoroCompletedToday,
        ).normalizeDate(todayYmd)

        onEdt {
            enabled.value = cfg.enabled
            character.value = PetCharacter.fromId(cfg.activeCharacterId)
            autoRoam.value = cfg.autoRoam
            hideOnFullscreen.value = cfg.hideOnFullscreen
            sitOnWindows.value = cfg.sitOnWindows
            petScale.value = cfg.petScale
            bubbleForYiqiReminders.value = cfg.bubbleForYiqiReminders
            playSoundForCustomReminders.value = cfg.playSoundForCustomReminders
            quietHoursEnabled.value = cfg.quietHoursEnabled
            quietStartMin.value = cfg.quietStartMin
            quietEndMin.value = cfg.quietEndMin
            reminders.value = cfg.reminders
            pomodoro.value = initialPomodoro
            windowX.value = initX
            windowY.value = initY
            webhookEnabled.value = cfg.webhookEnabled
            webhookPort.value = cfg.webhookPort
            webhookAutoSwitchCharacter.value = cfg.webhookAutoSwitchCharacter
            webhookToken.value = cfg.webhookToken
            if (cfg.enabled) {
                showBubble(character.value.greeting, 3200L)
            }
        }

        PetSpriteSheetLoader.ensureExternalPetsGuide(externalPetsDir)
        PetAssetCache.reloadExternalPacks(externalPetsDir)
        onEdt { spritePackVersion.value = spritePackVersion.value + 1L }

        if (cfg.webhookEnabled) {
            startWebhookServer(cfg.webhookPort)
        }

        // 3D：配置里的模型 / 调试参数 -Dyiqi.vrm=<path>
        val debugVrm = System.getProperty("yiqi.vrm")?.takeIf { it.isNotBlank() && File(it).isFile }
        val modelPath = debugVrm ?: cfg.vrmPath
        val want3d = (cfg.renderer3d || System.getenv("YIQI_PET3D") == "1" || System.getProperty("yiqi.pet3d") == "1") &&
            modelPath != null
        onEdt {
            vrmPath.value = modelPath
            render3d.value = want3d
        }
        if (want3d && modelPath != null) {
            Pet3dRenderer.start(modelPath)
        }

        val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "yiqi-pet").apply { isDaemon = true }
        }
        executor = exec
        exec.scheduleAtFixedRate({ runCatching { tickOneSecond() } }, 1, 1, TimeUnit.SECONDS)
        exec.scheduleAtFixedRate({ runCatching { pollFullscreen() } }, 1500, 1500, TimeUnit.MILLISECONDS)
        exec.scheduleAtFixedRate({ runCatching { triggerAutonomousRoam() } }, 14, 14, TimeUnit.SECONDS)
        // 低开销命中测试：仅在指针坐标或桌宠状态变化时重新评估 Win32 穿透位
        exec.scheduleAtFixedRate({ runCatching { refreshClickThrough() } }, 150, 80, TimeUnit.MILLISECONDS)
    }

    fun shutdown() {
        if (!initialized) return
        initialized = false
        webhookServer?.stop()
        webhookServer = null
        roamStepFuture?.cancel(false)
        behaviorResetFuture?.cancel(false)
        bubbleResetFuture?.cancel(false)
        saveFuture?.cancel(false)
        stopFling()
        leaveSeat(restoreTopmost = false)
        Pet3dRenderer.stop()
        saveNow()
        runCatching { executor?.shutdownNow() }
        executor = null
        petHwnd = 0L
        clickThrough = null
    }

    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) {
            Snapshot.withMutableSnapshot { block() }
        } else {
            SwingUtilities.invokeLater {
                Snapshot.withMutableSnapshot { block() }
            }
        }
    }

    private fun currentConfigSnapshot(): PetConfig = PetConfig(
        enabled = enabled.value,
        activeCharacterId = character.value.id,
        autoRoam = autoRoam.value,
        hideOnFullscreen = hideOnFullscreen.value,
        sitOnWindows = sitOnWindows.value,
        renderer3d = render3d.value,
        vrmPath = vrmPath.value,
        petScale = petScale.value,
        posX = windowX.value,
        posY = windowY.value,
        bubbleForYiqiReminders = bubbleForYiqiReminders.value,
        playSoundForCustomReminders = playSoundForCustomReminders.value,
        quietHoursEnabled = quietHoursEnabled.value,
        quietStartMin = quietStartMin.value,
        quietEndMin = quietEndMin.value,
        pomodoroFocusMin = pomodoro.value.focusMinutes,
        pomodoroBreakMin = pomodoro.value.breakMinutes,
        pomodoroDateYmd = pomodoro.value.completedDateYmd,
        pomodoroCompletedToday = pomodoro.value.completedToday,
        webhookEnabled = webhookEnabled.value,
        webhookPort = webhookPort.value,
        webhookAutoSwitchCharacter = webhookAutoSwitchCharacter.value,
        webhookToken = webhookToken.value,
        reminders = reminders.value,
    )

    private fun scheduleSave() {
        val exec = executor ?: run {
            saveNow()
            return
        }
        saveFuture?.cancel(false)
        saveFuture = exec.schedule({ saveNow() }, 200, TimeUnit.MILLISECONDS)
    }

    private fun saveNow() {
        if (!::store.isInitialized) return
        store.save(currentConfigSnapshot())
    }

    /** 当前应回落到哪个「静态」行为：坐在窗口上 > 专注中 > 待机。 */
    private fun restingBehavior(): PetBehaviorState = when {
        seated.value -> PetBehaviorState.SIT
        pomodoro.value.status == PomodoroStatus.RUNNING && pomodoro.value.mode == PomodoroMode.FOCUS ->
            PetBehaviorState.FOCUS
        else -> PetBehaviorState.IDLE
    }

    private fun setBehaviorTemp(next: PetBehaviorState, durationMs: Long? = null) {
        behaviorResetFuture?.cancel(false)
        behaviorResetFuture = null
        behavior.value = next
        if (durationMs != null && durationMs > 0L) {
            behaviorResetFuture = executor?.schedule({
                onEdt {
                    if (dragging.value) return@onEdt
                    behavior.value = restingBehavior()
                }
            }, durationMs, TimeUnit.MILLISECONDS)
        }
    }

    fun showBubble(text: String, durationMs: Long = 3200L) {
        bubbleResetFuture?.cancel(false)
        bubbleResetFuture = null
        onEdt { bubbleText.value = text }
        if (durationMs > 0L) {
            bubbleResetFuture = executor?.schedule({
                onEdt {
                    if (activeAlert.value == null) {
                        bubbleText.value = null
                    }
                }
            }, durationMs, TimeUnit.MILLISECONDS)
        }
    }

    private fun tickOneSecond() {
        val now = System.currentTimeMillis()
        val todayYmd = PetReminderScheduler.todayYmdString(now, desktopZone)

        // 1. Pomodoro tick
        val curPom = pomodoro.value
        if (curPom.status == PomodoroStatus.RUNNING) {
            val (nextPom, evt) = curPom.tick(todayYmd)
            onEdt {
                pomodoro.value = nextPom
                when (evt) {
                    PomodoroEvent.FOCUS_COMPLETED -> {
                        setBehaviorTemp(PetBehaviorState.HAPPY, 4200L)
                        activeAlert.value = PetBubbleAlert.Pomodoro(
                            finishedFocus = true,
                            title = "专注完成！已累计 ${nextPom.completedToday} 轮，休息一下吧~",
                        )
                        bubbleText.value = "专注完成！休息 ${nextPom.breakMinutes} 分钟吧~"
                        scheduleSave()
                        if (playSoundForCustomReminders.value) {
                            executor?.execute { runCatching { WindowsAudio.playAlertTone() } }
                        }
                    }
                    PomodoroEvent.BREAK_COMPLETED -> {
                        setBehaviorTemp(PetBehaviorState.HAPPY, 3000L)
                        activeAlert.value = PetBubbleAlert.Pomodoro(
                            finishedFocus = false,
                            title = "休息结束，随时可以开启下一轮专注！",
                        )
                        bubbleText.value = "休息结束，准备好了就继续专注吧~"
                        if (playSoundForCustomReminders.value) {
                            executor?.execute { runCatching { WindowsAudio.playAlertTone() } }
                        }
                    }
                    null -> Unit
                }
            }
        }

        // 2. Custom reminders tick (only fire when pet is enabled)
        if (!enabled.value) return
        val eval = PetReminderScheduler.evaluateDueReminders(
            reminders = reminders.value,
            nowMillis = now,
            zone = desktopZone,
            quietEnabled = quietHoursEnabled.value,
            quietStartMin = quietStartMin.value,
            quietEndMin = quietEndMin.value,
        )
        if (eval.changed) {
            onEdt {
                reminders.value = eval.updated
                if (eval.fired.isNotEmpty() && !fullscreenHidden.value) {
                    val combinedTitle = if (eval.fired.size == 1) {
                        eval.fired.first().title
                    } else {
                        eval.fired.joinToString(" · ") { it.title }
                    }
                    val first = eval.fired.first().copy(title = combinedTitle)
                    presentCustomReminderOnEdt(first)
                }
            }
            scheduleSave()
        }
    }

    private fun presentCustomReminderOnEdt(reminder: PetCustomReminder) {
        bubbleResetFuture?.cancel(false)
        setBehaviorTemp(PetBehaviorState.REMIND, 5500L)
        activeAlert.value = PetBubbleAlert.Custom(reminder.id, reminder.title)
        bubbleText.value = reminder.title
        if (playSoundForCustomReminders.value) {
            executor?.execute { runCatching { WindowsAudio.playAlertTone() } }
        }
    }

    private fun pollFullscreen() {
        val shouldHide = enabled.value && hideOnFullscreen.value && DesktopPetWin32.isFullscreenAppActive()
        if (shouldHide != fullscreenHidden.value) {
            onEdt {
                fullscreenHidden.value = shouldHide
                if (shouldHide) {
                    panelOpen.value = false
                }
            }
        }
    }

    fun chooseRoamDirection(
        currentX: Int,
        minX: Int,
        maxX: Int,
        randomRoll: Double = Random.nextDouble(),
    ): Int {
        if (maxX <= minX) return -1
        val distLeft = currentX - minX
        val distRight = maxX - currentX
        return when {
            distRight < 260 && distLeft > 120 -> -1
            distLeft < 260 && distRight > 120 -> 1
            else -> {
                val centerBias = if (currentX > (minX + maxX) / 2) 0.35 else 0.65
                if (randomRoll < centerBias) 1 else -1
            }
        }
    }

    private fun triggerAutonomousRoam() {
        if (!isPetWindowVisible() || !autoRoam.value) return
        if (dragging.value || panelOpen.value || activeAlert.value != null) return
        if (behavior.value != PetBehaviorState.IDLE) return
        if (pomodoro.value.status == PomodoroStatus.RUNNING) return

        val roll = Random.nextDouble()
        when {
            roll < 0.48 -> startWalkSession()
            roll < 0.85 -> triggerRandomPlayfulAction(withStretchBubble = true)
            else -> onEdt { setBehaviorTemp(PetBehaviorState.SLEEP, 5500L) }
        }
    }

    fun triggerWalkNow() {
        if (!isPetWindowVisible() || dragging.value) return
        startWalkSession()
    }

    fun triggerRandomPlayfulAction(withStretchBubble: Boolean = true) {
        if (!isPetWindowVisible() || dragging.value) return
        val pick = Random.nextInt(4)
        when (pick) {
            0 -> onEdt { setBehaviorTemp(PetBehaviorState.HOP, 1800L) }
            1 -> {
                val origLeft = facingLeft.value
                onEdt {
                    facingLeft.value = !origLeft
                    setBehaviorTemp(PetBehaviorState.LOOK_AROUND, 2600L)
                }
                executor?.schedule({
                    onEdt {
                        if (behavior.value == PetBehaviorState.LOOK_AROUND) {
                            facingLeft.value = origLeft
                        }
                    }
                }, 1300L, TimeUnit.MILLISECONDS)
            }
            2 -> onEdt { setBehaviorTemp(PetBehaviorState.SPIN, 1400L) }
            else -> {
                onEdt {
                    setBehaviorTemp(PetBehaviorState.STRETCH, 2400L)
                    if (withStretchBubble && activeAlert.value == null && Random.nextDouble() < 0.45) {
                        showBubble("伸个懒腰，活动一下~", 2200L)
                    }
                }
            }
        }
    }

    private fun startWalkSession() {
        leaveSeat()
        val winW = windowWidthPx()
        val winH = windowHeightPx()
        val startX = windowX.value
        val startY = windowY.value
        val area = DesktopPetWin32.workAreaForPoint(startX + winW / 2, startY + winH / 2)
        val minX = area.x
        val maxX = (area.x + area.width - winW).coerceAtLeast(minX)
        if (maxX <= minX) {
            onEdt { setBehaviorTemp(PetBehaviorState.HOP, 1600L) }
            return
        }

        val initialDir = chooseRoamDirection(startX, minX, maxX)
        val distancePx = Random.nextInt(240, 541)
        val durationMs = Random.nextLong(2600L, 4601L)
        val totalSteps = (durationMs / 20L).toInt().coerceAtLeast(30)
        val sessionId = roamSessionCounter.incrementAndGet()

        onEdt {
            facingLeft.value = initialDir < 0
            setBehaviorTemp(PetBehaviorState.WALK, durationMs + 160L)
        }

        roamStepFuture?.cancel(false)
        var step = 0
        var curX = startX.toDouble()
        var curDir = initialDir
        var prevProgress = 0.0
        val clampedY = startY.coerceIn(area.y, (area.y + area.height - winH).coerceAtLeast(area.y))

        roamStepFuture = executor?.scheduleAtFixedRate({
            if (roamSessionCounter.get() != sessionId || dragging.value || !isPetWindowVisible()) {
                roamStepFuture?.cancel(false)
                return@scheduleAtFixedRate
            }
            step += 1
            if (step > totalSteps) {
                roamStepFuture?.cancel(false)
                scheduleSave()
                return@scheduleAtFixedRate
            }
            val u = step.toDouble() / totalSteps
            // Smooth cosine ease-in-out progress
            val progress = (1.0 - cos(PI * u)) * 0.5
            val delta = (progress - prevProgress) * distancePx
            prevProgress = progress

            curX += curDir * delta
            if (curX <= minX) {
                curX = minX.toDouble()
                curDir = 1
            } else if (curX >= maxX) {
                curX = maxX.toDouble()
                curDir = -1
            }
            val nx = curX.roundToInt().coerceIn(minX, maxX)
            val flipLeft = curDir < 0
            onEdt {
                facingLeft.value = flipLeft
                windowX.value = nx
                windowY.value = clampedY
            }
        }, 20, 20, TimeUnit.MILLISECONDS)
    }

    // --- Interactions ---

    fun triggerPet() {
        val now = System.currentTimeMillis()
        onEdt {
            setBehaviorTemp(PetBehaviorState.PET, 1800L)
            if (now - lastPetRewardMs > 3200L) {
                lastPetRewardMs = now
                val line = character.value.petLines.random()
                showBubble(line, 2400L)
            }
        }
    }

    fun triggerPoke() {
        onEdt {
            setBehaviorTemp(PetBehaviorState.POKE, 1000L)
            val line = character.value.pokeLines.random()
            showBubble(line, 2400L)
        }
    }

    fun selectCharacter(ch: PetCharacter) {
        onEdt {
            character.value = ch
            setBehaviorTemp(PetBehaviorState.HAPPY, 1800L)
            showBubble(ch.greeting, 3200L)
        }
        scheduleSave()
    }

    fun setPetScale(scale: Float) {
        if (seated.value) leaveSeat()
        val normalized = when {
            scale <= 0.85f -> 0.75f
            scale >= 1.15f -> 1.25f
            else -> 1.0f
        }
        onEdt {
            petScale.value = normalized
            val winW = (BASE_WINDOW_WIDTH * normalized).roundToInt()
            val winH = windowHeightForScale(normalized)
            val area = DesktopPetWin32.workAreaForPoint(windowX.value, windowY.value)
            val (sx, sy) = DesktopPetWin32.snapPetPosition(windowX.value, windowY.value, winW, winH, area)
            windowX.value = sx
            windowY.value = sy
        }
        scheduleSave()
    }

    fun setEnabled(on: Boolean) {
        if (offerPet.value) {
            offerPet.value = false
            DesktopApp.setPref("pet_choice_pending", "false")
        }
        if (!on) leaveSeat()
        onEdt {
            enabled.value = on
            if (!on) {
                panelOpen.value = false
                activeAlert.value = null
                bubbleText.value = null
            }
        }
        scheduleSave()
    }

    fun toggleAutoRoam() {
        onEdt { autoRoam.value = !autoRoam.value }
        scheduleSave()
    }

    fun setHideOnFullscreen(on: Boolean) {
        onEdt {
            hideOnFullscreen.value = on
            if (!on) fullscreenHidden.value = false
        }
        scheduleSave()
    }

    fun setBubbleForYiqiReminders(on: Boolean) {
        onEdt { bubbleForYiqiReminders.value = on }
        scheduleSave()
    }

    fun setPlaySoundForCustomReminders(on: Boolean) {
        onEdt { playSoundForCustomReminders.value = on }
        scheduleSave()
    }

    fun setQuietHours(enabledFlag: Boolean, startMin: Int, endMin: Int) {
        onEdt {
            quietHoursEnabled.value = enabledFlag
            quietStartMin.value = startMin.coerceIn(0, 1439)
            quietEndMin.value = endMin.coerceIn(0, 1439)
        }
        scheduleSave()
    }

    fun startDragging() {
        leaveSeat()
        stopFling()
        velocitySampler.reset()
        velocitySampler.record(System.nanoTime(), windowX.value, windowY.value)
        roamStepFuture?.cancel(false)
        onEdt {
            dragging.value = true
            behavior.value = PetBehaviorState.DRAG
        }
    }

    fun updateDragPosition(x: Int, y: Int) {
        velocitySampler.record(System.nanoTime(), x, y)
        onEdt {
            windowX.value = x
            windowY.value = y
        }
    }

    fun finishDragAndSnap(x: Int, y: Int) {
        val winW = windowWidthPx()
        val winH = windowHeightPx()
        val area = DesktopPetWin32.workAreaForPoint(x + winW / 2, y + winH / 2)
        val (sx, sy) = DesktopPetWin32.snapPetPosition(x, y, winW, winH, area)
        onEdt {
            dragging.value = false
            windowX.value = sx
            windowY.value = sy
            behavior.value = restingBehavior()
        }
        scheduleSave()
    }

    // --- 松手抛掷（惯性 / 重力 / 回弹） ---

    /**
     * 拖拽松手：速度足够就进入物理飞行，否则直接落地吸附。
     * 速度取自最近 100ms 的拖动采样，停顿后再松手不会被误判成「甩」。
     */
    fun endDragWithFling(x: Int, y: Int) {
        velocitySampler.record(System.nanoTime(), x, y)
        val (vx, vy) = velocitySampler.velocity()
        velocitySampler.reset()

        // 先看落点是不是某个窗口的上沿，是就直接坐上去
        if (sitOnWindows.value && trySeat(x, y)) return

        if (abs(vx) < 40.0 && abs(vy) < 40.0) {
            finishDragAndSnap(x, y)
            return
        }

        startFling(x, y, vx, vy)
    }

    private fun startFling(x: Int, y: Int, vx: Double, vy: Double) {
        onEdt { dragging.value = false }
        flingState = PetMotionState(x.toDouble(), y.toDouble(), vx, vy)
        flingLastNanos = System.nanoTime()
        onEdt { setBehaviorTemp(PetBehaviorState.DRAG, 10_000L) }
        flingFuture?.cancel(false)
        flingFuture = executor?.scheduleAtFixedRate({ runCatching { tickFling() } }, 0, 16, TimeUnit.MILLISECONDS)
    }

    private fun tickFling() {
        val current = flingState ?: return
        if (!isPetWindowVisible()) {
            stopFling()
            return
        }

        val now = System.nanoTime()
        val dt = ((now - flingLastNanos) / 1_000_000_000.0).coerceIn(0.0, PetMotionMath.MAX_DT)
        flingLastNanos = now

        val winW = windowWidthPx()
        val winH = windowHeightPx()
        // 每帧按当前中心重新定位工作区：跨屏抛掷时地面高度会跟着换
        val area = DesktopPetWin32.workAreaForPoint(
            (current.x + winW / 2.0).toInt(),
            (current.y + winH / 2.0).toInt(),
        )
        val bounds = PetMotionMath.Bounds(area.x, area.y, area.x + area.width, area.y + area.height)
        val step = PetMotionMath.step(current, winW, winH, bounds, dt)
        flingState = step.state

        val tilt = (-step.state.vx * 0.02).coerceIn(-12.0, 12.0).toFloat()
        onEdt {
            windowX.value = step.state.x.roundToInt()
            windowY.value = step.state.y.roundToInt()
            flingTilt.value = tilt
        }

        if (step.bouncedFloor && step.impactSpeed > 600.0) {
            onEdt { landingPulse.value = System.currentTimeMillis() }
        }

        if (step.settled) {
            val sx = step.state.x.roundToInt()
            val sy = step.state.y.roundToInt()
            stopFling()
            finishDragAndSnap(sx, sy)
        }
    }

    private fun stopFling() {
        flingFuture?.cancel(false)
        flingFuture = null
        flingState = null
        if (flingTilt.value != 0f) onEdt { flingTilt.value = 0f }
    }

    // --- 坐在窗口上沿 ---

    /**
     * 落点附近有窗口上沿就坐上去。
     * 枚举在鼠标松开时抛到后台线程做，避免一次性 1~3ms 的 Win32 调用卡住渲染帧。
     */
    private fun trySeat(x: Int, y: Int): Boolean {
        val window = petWindowRef ?: return false
        val hwnd = petHwnd
        if (hwnd == 0L) return false
        val winW = windowWidthPx()
        val winH = windowHeightPx()
        val feetOffset = (PET_SPRITE_BOTTOM_PADDING_DP * petScale.value).roundToInt()
        val area = DesktopPetWin32.workAreaForPoint(x + winW / 2, y + winH / 2)
        // 角色是「坐」在窗口上沿的，头顶还要占掉一个立绘的高度，太靠上的窗口会出屏
        val spritePx = (PET_SPRITE_SIZE_DP * petScale.value).roundToInt()
        val candidates = DesktopPetWin32.listSeatWindows(window, hwnd, ProcessHandle.current().pid())
        val seat = PetSeatMath.findSeat(
            petX = x,
            petY = y,
            winW = winW,
            winH = winH,
            feetOffsetFromBottom = feetOffset,
            minSeatTop = area.y + spritePx,
            verticalTolerance = 36,
            candidates = candidates,
        ) ?: return false
        applySeat(seat)
        return true
    }

    private fun applySeat(seat: PetSeat) {
        stopFling()
        seatHwnd = seat.hwnd
        seatDx = seat.dx
        seatDy = seat.dy
        lastSeatX = seat.x
        lastSeatY = seat.y
        lastZOrderFixMs = 0L
        onEdt {
            dragging.value = false
            windowX.value = seat.x
            windowY.value = seat.y
            seated.value = true
            behavior.value = PetBehaviorState.SIT
            // 取消置顶后再插到目标窗口正下方，遮挡由系统 z 序免费实现
            petWindowRef?.let { w ->
                w.isAlwaysOnTop = false
                if (petHwnd != 0L) DesktopPetWin32.placeDirectlyBelow(petHwnd, seat.hwnd)
            }
        }
        seatFollowFuture?.cancel(false)
        seatFollowFuture = executor?.scheduleAtFixedRate({ runCatching { tickSeat() } }, 60, 60, TimeUnit.MILLISECONDS)
        scheduleSave()
    }

    private fun tickSeat() {
        val hwnd = seatHwnd
        if (hwnd == 0L) return
        if (!isPetWindowVisible() || dragging.value) {
            leaveSeat()
            return
        }
        val window = petWindowRef ?: return
        if (!DesktopPetWin32.isWindowAlive(hwnd) || DesktopPetWin32.isMinimized(hwnd)) {
            dropFromSeat()
            return
        }
        if (!DesktopPetWin32.sameMonitor(petHwnd, hwnd)) {
            dropFromSeat()
            return
        }

        val rect = DesktopPetWin32.windowSeatRect(window, petHwnd, hwnd)
        if (rect == null || rect.right - rect.left < 140 || rect.bottom - rect.top < 60) {
            dropFromSeat()
            return
        }

        val nx = rect.left + seatDx
        val ny = rect.top + seatDy
        if (nx != lastSeatX || ny != lastSeatY) {
            lastSeatX = nx
            lastSeatY = ny
            onEdt {
                windowX.value = nx
                windowY.value = ny
            }
        }

        // 目标窗口可能被别的操作顶掉 z 序；限频纠偏，避免每帧 SetWindowPos
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastZOrderFixMs > 250 && DesktopPetWin32.windowAbove(petHwnd) != hwnd) {
            lastZOrderFixMs = nowMs
            DesktopPetWin32.placeDirectlyBelow(petHwnd, hwnd)
        }
    }

    /** 目标窗口消失/最小化/换屏：脱离并做一次自由落体。 */
    private fun dropFromSeat() {
        val x = windowX.value
        val y = windowY.value
        leaveSeat(restoreTopmost = true)
        startFling(x, y, 0.0, 200.0)
    }

    fun leaveSeat(restoreTopmost: Boolean = true) {
        seatFollowFuture?.cancel(false)
        seatFollowFuture = null
        val hadSeat = seatHwnd != 0L
        seatHwnd = 0L
        seatDx = 0
        seatDy = 0
        lastSeatX = Int.MIN_VALUE
        lastSeatY = Int.MIN_VALUE
        if (!hadSeat) return
        onEdt {
            seated.value = false
            if (restoreTopmost) {
                petWindowRef?.let { runCatching { it.isAlwaysOnTop = true } }
            }
            if (behavior.value == PetBehaviorState.SIT) {
                behavior.value = restingBehavior()
            }
        }
    }

    fun toggleSitOnWindows() {
        val next = !sitOnWindows.value
        onEdt { sitOnWindows.value = next }
        if (!next) leaveSeat()
        scheduleSave()
    }

    fun toggle3d() {
        val next = !render3d.value
        if (next) {
            val path = vrmPath.value
            if (path == null || !File(path).isFile) {
                showBubble("先在「角色」面板导入一个 VRM 模型吧~", 3200L)
                return
            }
            Pet3dRenderer.start(path)
        } else {
            Pet3dRenderer.stop()
        }
        onEdt { render3d.value = next }
        scheduleSave()
    }

    fun remove3dModel() {
        Pet3dRenderer.stop()
        onEdt {
            render3d.value = false
            vrmPath.value = null
        }
        showBubble("已移除 3D 模型", 2200L)
        scheduleSave()
    }

    /** 导入 VRM：选文件 → 复制到 dataDir/pets3d → 立即切换 3D。 */
    fun importVrmModel() {
        onEdt {
            val dialog = java.awt.FileDialog(null as java.awt.Frame?, "选择 VRM 模型", java.awt.FileDialog.LOAD)
            dialog.setFilenameFilter { _, name -> name.endsWith(".vrm", ignoreCase = true) }
            dialog.isMultipleMode = false
            dialog.isVisible = true
            val name = dialog.file ?: return@onEdt
            val src = File(dialog.directory ?: "", name)
            if (!src.isFile) return@onEdt

            val dir = File(DesktopApp.dataDir, "pets3d").apply { mkdirs() }
            val dst = File(dir, "imported.vrm")
            showBubble("正在导入 ${name.take(20)}…", 2400L)
            executor?.execute {
                val err = runCatching { src.copyTo(dst, overwrite = true) }.exceptionOrNull()
                onEdt {
                    if (err != null) {
                        showBubble("复制模型失败：${err.message?.take(30)}", 3200L)
                    } else {
                        Pet3dRenderer.start(dst.absolutePath, forceReload = true)
                        vrmPath.value = dst.absolutePath
                        render3d.value = true
                        scheduleSave()
                        showBubble("已导入 ${name.take(20)}，3D 模式启动~", 2800L)
                    }
                }
            }
        }
    }

    fun resetToBottomRight() {
        leaveSeat()
        val winW = windowWidthPx()
        val winH = windowHeightPx()
        val (rx, ry) = DesktopPetWin32.defaultBottomRightPosition(winW, winH)
        onEdt {
            windowX.value = rx
            windowY.value = ry
            setBehaviorTemp(PetBehaviorState.HAPPY, 1400L)
        }
        scheduleSave()
    }

    // --- Panel ---

    fun openPanel(tab: PetPanelTab? = null) {
        onEdt {
            if (tab != null) panelTab.value = tab
            panelOpen.value = true
        }
    }

    fun togglePanel(tab: PetPanelTab? = null) {
        onEdt {
            if (tab != null) {
                if (panelOpen.value && panelTab.value == tab) {
                    panelOpen.value = false
                } else {
                    panelTab.value = tab
                    panelOpen.value = true
                }
            } else {
                panelOpen.value = !panelOpen.value
            }
        }
    }

    fun closePanel() {
        onEdt { panelOpen.value = false }
    }

    fun setPanelTab(tab: PetPanelTab) {
        onEdt { panelTab.value = tab }
    }

    fun togglePanelPinned() {
        onEdt { panelPinned.value = !panelPinned.value }
    }

    // --- Custom Reminders ---

    fun addCustomReminder(
        title: String,
        kind: PetReminderKind,
        intervalMinutes: Int = 45,
        dailyTime: String = "15:00",
    ) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        val now = System.currentTimeMillis()
        val safeInterval = intervalMinutes.coerceIn(1, 480)
        val safeDaily = PetReminderScheduler.parseDailyMinutes(dailyTime)
            ?.let { PetReminderScheduler.formatMinutesOfDay(it) } ?: "15:00"
        val nextAt = when (kind) {
            PetReminderKind.INTERVAL -> PetReminderScheduler.computeNextIntervalTrigger(now, safeInterval)
            PetReminderKind.DAILY -> PetReminderScheduler.computeNextDailyTrigger(now, safeDaily, desktopZone)
        }
        val item = PetCustomReminder(
            id = "pet-rem-${UUID.randomUUID().toString().take(8)}",
            title = trimmed,
            kind = kind,
            intervalMinutes = safeInterval,
            dailyTime = safeDaily,
            enabled = true,
            nextTriggerAt = nextAt,
        )
        onEdt {
            reminders.value = listOf(item) + reminders.value
        }
        scheduleSave()
    }

    fun toggleCustomReminder(id: String) {
        val now = System.currentTimeMillis()
        onEdt {
            reminders.value = reminders.value.map { r ->
                if (r.id != id) r
                else {
                    val nextEnabled = !r.enabled
                    val nextAt = if (nextEnabled) {
                        when (r.kind) {
                            PetReminderKind.INTERVAL -> PetReminderScheduler.computeNextIntervalTrigger(now, r.intervalMinutes)
                            PetReminderKind.DAILY -> PetReminderScheduler.computeNextDailyTrigger(now, r.dailyTime, desktopZone)
                        }
                    } else r.nextTriggerAt
                    r.copy(enabled = nextEnabled, nextTriggerAt = nextAt)
                }
            }
        }
        scheduleSave()
    }

    fun deleteCustomReminder(id: String) {
        onEdt {
            reminders.value = reminders.value.filterNot { it.id == id }
        }
        scheduleSave()
    }

    fun triggerTestCustomReminder(id: String) {
        val target = reminders.value.firstOrNull { it.id == id } ?: return
        onEdt {
            presentCustomReminderOnEdt(target)
        }
    }

    fun snoozeCustomReminder(id: String, minutes: Int) {
        val nextAt = System.currentTimeMillis() + minutes * 60_000L
        onEdt {
            reminders.value = reminders.value.map { r ->
                if (r.id == id) r.copy(nextTriggerAt = nextAt) else r
            }
            activeAlert.value = null
            setBehaviorTemp(PetBehaviorState.IDLE)
            showBubble("好的，${minutes} 分钟后再提醒你~", 2200L)
        }
        scheduleSave()
    }

    fun dismissActiveBubbleAlert() {
        val current = activeAlert.value
        if (current is PetBubbleAlert.Yiqi) {
            DesktopApp.dismissYiqiAlertFromPet()
            return
        }
        onEdt {
            activeAlert.value = null
            bubbleText.value = null
            setBehaviorTemp(restingBehavior())
        }
    }

    // --- Pomodoro ---

    fun startPomodoro() {
        val todayYmd = PetReminderScheduler.todayYmdString(System.currentTimeMillis(), desktopZone)
        onEdt {
            val next = pomodoro.value.start(todayYmd)
            pomodoro.value = next
            if (activeAlert.value is PetBubbleAlert.Pomodoro) {
                activeAlert.value = null
            }
            if (next.mode == PomodoroMode.FOCUS) {
                setBehaviorTemp(PetBehaviorState.FOCUS)
                showBubble("专注模式开启，我会安静陪着你~", 2500L)
            } else {
                setBehaviorTemp(PetBehaviorState.IDLE)
                showBubble("放松休息时间到~", 2200L)
            }
        }
        scheduleSave()
    }

    fun pausePomodoro() {
        onEdt {
            pomodoro.value = pomodoro.value.pause()
            setBehaviorTemp(PetBehaviorState.IDLE)
        }
    }

    fun resetPomodoro() {
        onEdt {
            pomodoro.value = pomodoro.value.reset()
            setBehaviorTemp(PetBehaviorState.IDLE)
        }
    }

    fun setPomodoroDurations(focusMinutes: Int, breakMinutes: Int) {
        onEdt {
            pomodoro.value = pomodoro.value.withDurations(focusMinutes, breakMinutes)
            setBehaviorTemp(PetBehaviorState.IDLE)
        }
        scheduleSave()
    }

    // --- Yiqi Bidirectional Bridge ---

    /**
     * 当意栖待办/习惯提醒触发时调用。
     * @return true 表示桌宠已接管弱提醒呈现（无需再弹右下角 Toast）。
     */
    fun presentYiqiReminder(alert: ReminderAlert, strongMode: Boolean): Boolean {
        if (!isPetWindowVisible() || !bubbleForYiqiReminders.value) return false
        onEdt {
            bubbleResetFuture?.cancel(false)
            setBehaviorTemp(PetBehaviorState.REMIND, 5500L)
            activeAlert.value = PetBubbleAlert.Yiqi(alert, isStrongCoDisplay = strongMode)
            bubbleText.value = alert.title
        }
        return !strongMode
    }

    fun hasActiveYiqiReminder(): Boolean = activeAlert.value is PetBubbleAlert.Yiqi

    fun syncClearYiqiReminder() {
        if (activeAlert.value !is PetBubbleAlert.Yiqi) return
        onEdt {
            if (activeAlert.value is PetBubbleAlert.Yiqi) {
                activeAlert.value = null
                bubbleText.value = null
                setBehaviorTemp(restingBehavior())
            }
        }
    }

    fun onYiqiGoalCompleted(label: String) {
        if (!isPetWindowVisible() || activeAlert.value != null) return
        val shortTitle = label.trim().take(18).let { if (label.trim().length > 18) "$it…" else it }
        onEdt {
            setBehaviorTemp(PetBehaviorState.HAPPY, 2600L)
            showBubble(if (shortTitle.isNotEmpty()) "太棒啦！完成「$shortTitle」✨" else "太棒啦！又完成一项小目标 ✨", 2800L)
        }
    }

    // --- AI States, Sprite Sheet Reload & Local Webhook ---

    private fun startWebhookServer(port: Int) {
        val srv = DesktopPetWebhookServer(
            handler = object : PetWebhookHandler {
                override fun statusJson(): JsonObject = buildJsonObject {
                    put("enabled", enabled.value)
                    put("character", character.value.id)
                    put("behavior", behavior.value.name)
                    put("thinkingSource", thinkingSource.value ?: "")
                    put("port", webhookPort.value)
                }

                override fun onThinking(payload: WebhookThinkingPayload) {
                    onAiThinking(payload.source, payload.message, payload.characterHint)
                }

                override fun onAnswer(payload: WebhookAnswerPayload) {
                    onAiAnswerReady(
                        source = payload.source,
                        title = payload.title,
                        summary = payload.summary,
                        fullText = payload.fullText,
                        characterHint = payload.characterHint,
                        isError = payload.isError,
                        sound = payload.sound,
                    )
                }

                override fun onNotify(payload: WebhookNotifyPayload) {
                    onWebhookNotify(payload)
                }

                override fun onIdle() {
                    onAiIdle()
                }
            },
            tokenProvider = { webhookToken.value },
        )
        webhookServer = srv
        val res = srv.start(port)
        onEdt {
            res.onSuccess { actualPort ->
                webhookRunning.value = true
                webhookStatusText.value = "运行中 · http://127.0.0.1:$actualPort"
            }.onFailure { err ->
                webhookRunning.value = false
                webhookStatusText.value = "启动失败：${err.message?.take(40) ?: "端口被占用"}"
            }
        }
    }

    fun setWebhookEnabled(on: Boolean) {
        onEdt { webhookEnabled.value = on }
        if (on) {
            startWebhookServer(webhookPort.value)
        } else {
            webhookServer?.stop()
            webhookServer = null
            onEdt {
                webhookRunning.value = false
                webhookStatusText.value = "已关闭"
            }
        }
        scheduleSave()
    }

    fun setWebhookAutoSwitch(on: Boolean) {
        onEdt { webhookAutoSwitchCharacter.value = on }
        scheduleSave()
    }

    fun onAiThinking(source: String, message: String, characterHint: String? = null) {
        roamStepFuture?.cancel(false)
        val matched = if (webhookAutoSwitchCharacter.value) PetCharacter.matchAlias(characterHint ?: source) else null
        onEdt {
            if (matched != null && matched != character.value) {
                character.value = matched
            }
            thinkingSource.value = source
            activeAlert.value = null
            setBehaviorTemp(PetBehaviorState.THINKING, 600_000L)
            showBubble(message.ifBlank { "$source 正在思考…" }, 4000L)
        }
    }

    fun onAiAnswerReady(
        source: String,
        title: String,
        summary: String,
        fullText: String = "",
        characterHint: String? = null,
        isError: Boolean = false,
        sound: Boolean = true,
    ) {
        roamStepFuture?.cancel(false)
        val matched = if (webhookAutoSwitchCharacter.value) PetCharacter.matchAlias(characterHint ?: source) else null
        val item = PetBubbleAlert.AiResult(
            id = "ai-${UUID.randomUUID().toString().take(8)}",
            source = source.ifBlank { "AI" },
            title = title.ifBlank { "回答完成" },
            summary = summary.ifBlank { title.ifBlank { "回答已完成" } },
            fullText = fullText,
            isError = isError,
        )
        onEdt {
            if (matched != null && matched != character.value) {
                character.value = matched
            }
            thinkingSource.value = null
            recentAiResults.value = (listOf(item) + recentAiResults.value).take(10)
            bubbleResetFuture?.cancel(false)
            activeAlert.value = item
            bubbleText.value = item.summary
            setBehaviorTemp(if (isError) PetBehaviorState.REMIND else PetBehaviorState.SPEAKING, 6500L)
        }
        if (sound && playSoundForCustomReminders.value) {
            executor?.execute { runCatching { WindowsAudio.playAlertTone() } }
        }
    }

    fun onAiIdle() {
        onEdt {
            thinkingSource.value = null
            if (behavior.value == PetBehaviorState.THINKING || behavior.value == PetBehaviorState.SPEAKING) {
                setBehaviorTemp(restingBehavior())
            }
        }
    }

    fun onWebhookNotify(payload: WebhookNotifyPayload) {
        val matched = if (webhookAutoSwitchCharacter.value) PetCharacter.matchAlias(payload.characterHint) else null
        onEdt {
            if (matched != null && matched != character.value) {
                character.value = matched
            }
            when (payload.action?.trim()?.lowercase()) {
                "walk" -> startWalkSession()
                "hop" -> setBehaviorTemp(PetBehaviorState.HOP, 1800L)
                "spin" -> setBehaviorTemp(PetBehaviorState.SPIN, 1400L)
                "stretch" -> setBehaviorTemp(PetBehaviorState.STRETCH, 2400L)
                "happy" -> setBehaviorTemp(PetBehaviorState.HAPPY, 2400L)
                "sleep" -> setBehaviorTemp(PetBehaviorState.SLEEP, 5500L)
                "thinking" -> setBehaviorTemp(PetBehaviorState.THINKING, 120_000L)
                "speaking" -> setBehaviorTemp(PetBehaviorState.SPEAKING, payload.durationMs)
                "remind" -> setBehaviorTemp(PetBehaviorState.REMIND, payload.durationMs)
                else -> setBehaviorTemp(PetBehaviorState.HAPPY, 2200L)
            }
            if (payload.text.isNotBlank()) {
                showBubble(payload.text, payload.durationMs)
            }
        }
        if (payload.sound && playSoundForCustomReminders.value) {
            executor?.execute { runCatching { WindowsAudio.playAlertTone() } }
        }
    }

    fun reloadExternalSprites(): Int {
        PetSpriteSheetLoader.ensureExternalPetsGuide(externalPetsDir)
        PetAssetCache.reloadExternalPacks(externalPetsDir)
        val count = PetAssetCache.packOf(character.value).clips.size
        onEdt {
            spritePackVersion.value = spritePackVersion.value + 1L
            showBubble(
                if (count > 0) "已加载 ${character.value.displayName} 的 $count 套动作帧 ✨"
                else "未检测到动作帧，继续使用 2.5D 立绘",
                2600L,
            )
        }
        return count
    }

    fun openExternalPetsFolder() {
        PetSpriteSheetLoader.ensureExternalPetsGuide(externalPetsDir)
        runCatching {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().open(externalPetsDir)
            }
        }
    }

    fun buildWebhookPowerShellExample(): String {
        val port = webhookPort.value
        return "Invoke-RestMethod -Uri 'http://127.0.0.1:$port/pet/answer' -Method Post -ContentType 'application/json; charset=utf-8' -Body '{\"source\":\"DeepSeek\",\"title\":\"回答完成\",\"summary\":\"代码分析已完成，点击查看详情！\"}'"
    }
}
