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

    val enabled = mutableStateOf(true)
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

    fun windowWidthPx(): Int = (BASE_WINDOW_WIDTH * petScale.value).roundToInt()
    fun windowHeightPx(): Int = (BASE_WINDOW_HEIGHT * petScale.value).roundToInt()

    fun isPetWindowVisible(): Boolean = enabled.value && !fullscreenHidden.value

    fun init(configFile: File = File(DesktopApp.dataDir, "pet.json")) {
        if (initialized) return
        initialized = true
        store = PetConfigStore(configFile)
        val now = System.currentTimeMillis()
        val cfg = store.load(now)
        val todayYmd = PetReminderScheduler.todayYmdString(now, desktopZone)

        val winW = (BASE_WINDOW_WIDTH * cfg.petScale).roundToInt()
        val winH = (BASE_WINDOW_HEIGHT * cfg.petScale).roundToInt()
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

        val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "yiqi-pet").apply { isDaemon = true }
        }
        executor = exec
        exec.scheduleAtFixedRate({ runCatching { tickOneSecond() } }, 1, 1, TimeUnit.SECONDS)
        exec.scheduleAtFixedRate({ runCatching { pollFullscreen() } }, 1500, 1500, TimeUnit.MILLISECONDS)
        exec.scheduleAtFixedRate({ runCatching { triggerAutonomousRoam() } }, 4, 6, TimeUnit.SECONDS)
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
        saveNow()
        runCatching { executor?.shutdownNow() }
        executor = null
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

    private fun setBehaviorTemp(next: PetBehaviorState, durationMs: Long? = null) {
        behaviorResetFuture?.cancel(false)
        behaviorResetFuture = null
        behavior.value = next
        if (durationMs != null && durationMs > 0L) {
            behaviorResetFuture = executor?.schedule({
                onEdt {
                    if (dragging.value) return@onEdt
                    val p = pomodoro.value
                    behavior.value = if (p.status == PomodoroStatus.RUNNING && p.mode == PomodoroMode.FOCUS) {
                        PetBehaviorState.FOCUS
                    } else {
                        PetBehaviorState.IDLE
                    }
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
                            runCatching { WindowsAudio.playAlertTone() }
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
                            runCatching { WindowsAudio.playAlertTone() }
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
                    val first = eval.fired.first()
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
        val normalized = when {
            scale <= 0.85f -> 0.75f
            scale >= 1.15f -> 1.25f
            else -> 1.0f
        }
        onEdt {
            petScale.value = normalized
            val winW = (BASE_WINDOW_WIDTH * normalized).roundToInt()
            val winH = (BASE_WINDOW_HEIGHT * normalized).roundToInt()
            val area = DesktopPetWin32.workAreaForPoint(windowX.value, windowY.value)
            val (sx, sy) = DesktopPetWin32.snapPetPosition(windowX.value, windowY.value, winW, winH, area)
            windowX.value = sx
            windowY.value = sy
        }
        scheduleSave()
    }

    fun setEnabled(on: Boolean) {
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
        roamStepFuture?.cancel(false)
        onEdt {
            dragging.value = true
            behavior.value = PetBehaviorState.DRAG
        }
    }

    fun updateDragPosition(x: Int, y: Int) {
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
            val p = pomodoro.value
            behavior.value = if (p.status == PomodoroStatus.RUNNING && p.mode == PomodoroMode.FOCUS) {
                PetBehaviorState.FOCUS
            } else {
                PetBehaviorState.IDLE
            }
        }
        scheduleSave()
    }

    fun resetToBottomRight() {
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
            val p = pomodoro.value
            setBehaviorTemp(
                if (p.status == PomodoroStatus.RUNNING && p.mode == PomodoroMode.FOCUS) {
                    PetBehaviorState.FOCUS
                } else {
                    PetBehaviorState.IDLE
                },
            )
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
                val p = pomodoro.value
                setBehaviorTemp(
                    if (p.status == PomodoroStatus.RUNNING && p.mode == PomodoroMode.FOCUS) {
                        PetBehaviorState.FOCUS
                    } else {
                        PetBehaviorState.IDLE
                    },
                )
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
                val p = pomodoro.value
                setBehaviorTemp(
                    if (p.status == PomodoroStatus.RUNNING && p.mode == PomodoroMode.FOCUS) {
                        PetBehaviorState.FOCUS
                    } else {
                        PetBehaviorState.IDLE
                    },
                )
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
