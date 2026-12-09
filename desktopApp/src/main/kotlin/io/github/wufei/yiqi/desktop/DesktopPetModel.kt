@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import kotlin.time.Instant

/** 意栖桌面端 6 位 2.5D 桌宠角色。 */
enum class PetCharacter(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val themeHex: Long,
    val greeting: String,
    val pokeLines: List<String>,
    val petLines: List<String>,
) {
    DEEPSEEK(
        id = "deepseek",
        displayName = "DeepSeek",
        subtitle = "深海女仆",
        themeHex = 0xFF5B9BFF,
        greeting = "咕噜咕噜~ 今天也要一起认真推进吗？",
        pokeLines = listOf("唔哇！戳到呆毛啦~", "干嘛呀，我在认真值班呢！", "咕噜？要喝水还是开番茄钟？"),
        petLines = listOf("呼噜呼噜~ 好开心呀 ♥", "摸摸头充能完毕，继续加油！"),
    ),
    CLAUDE(
        id = "claude",
        displayName = "Claude",
        subtitle = "象牙书页",
        themeHex = 0xFFD89062,
        greeting = "很高兴见到你，今天的任务我会认真陪你完成。",
        pokeLines = listOf("嗯？是需要我帮忙梳理待办吗？", "轻轻戳一下就好啦，我在呢~", "要记得适时休息眼睛哦。"),
        petLines = listOf("谢谢你的摸头，感觉又充满动力了。", "慢慢来，每一件小事都算数 ♥"),
    ),
    GPT(
        id = "gpt",
        displayName = "GPT",
        subtitle = "白龙",
        themeHex = 0xFF8FBAC8,
        greeting = "嗨！番茄钟和今日待办随时交给我调度吧~",
        pokeLines = listOf("收到信号！随时准备开启专注模式~", "龙角可不能随便捏哦~", "今天有什么计划要安排吗？"),
        petLines = listOf("呼~ 白龙也很喜欢被夸奖呢 ♥", "状态极佳，一起把待办清零吧！"),
    ),
    GEMINI(
        id = "gemini",
        displayName = "Gemini",
        subtitle = "星光猫",
        themeHex = 0xFF9B8CF5,
        greeting = "你来啦~ 今天的心情会是什么颜色呢？",
        pokeLines = listOf("喵呜！吓我一跳~", "星光猫雷达已锁定：该喝口水啦！", "要一起记一条新想法吗？"),
        petLines = listOf("喵~ 呼噜呼噜最舒服了 ♥", "星光能量满满，陪你一起专注~"),
    ),
    QWEN(
        id = "qwen",
        displayName = "Qwen",
        subtitle = "青花瓷",
        themeHex = 0xFF6D8CE0,
        greeting = "来，慢慢理清今天的小目标吧~",
        pokeLines = listOf("哎呀，折扇差点掉啦~", "静心凝神，一件事一件事来。", "需要看看今天的习惯打卡吗？"),
        petLines = listOf("温润如玉，心里暖暖的 ♥", "有你作伴，时光都变温柔了。"),
    ),
    DOUBAO(
        id = "doubao",
        displayName = "豆包",
        subtitle = "晴空云朵",
        themeHex = 0xFF6BA8EB,
        greeting = "嘿嘿我来啦！需要专注计时还是提醒喝水？",
        pokeLines = listOf("嘿嘿！怀里的小云朵也在打招呼~", "再戳就要原地起飞啦！", "别忘了站起来伸个懒腰哦~"),
        petLines = listOf("贴贴~ 今天也要元气满满 ♥", "软绵绵的云朵心情送给你！"),
    );

    val spriteResourcePath: String get() = "pets/${id}_sprite.png"
    val portraitResourcePath: String get() = "pets/${id}_portrait.png"

    companion object {
        fun fromId(id: String?): PetCharacter =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DEEPSEEK

        fun matchAlias(hint: String?): PetCharacter? {
            val h = hint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return when {
                "deepseek" in h -> DEEPSEEK
                "claude" in h || "anthropic" in h -> CLAUDE
                "gpt" in h || "openai" in h || "chatgpt" in h -> GPT
                "gemini" in h || "google" in h || "antigravity" in h -> GEMINI
                "qwen" in h || "tongyi" in h || "通义" in h -> QWEN
                "doubao" in h || "豆包" in h || "bytedance" in h -> DOUBAO
                else -> entries.firstOrNull { it.id.equals(h, ignoreCase = true) }
            }
        }
    }
}

enum class PetBehaviorState {
    IDLE,
    WALK,
    HOP,
    LOOK_AROUND,
    SPIN,
    STRETCH,
    PET,
    POKE,
    DRAG,
    FOCUS,
    THINKING,
    SPEAKING,
    REMIND,
    HAPPY,
    SLEEP,
    SIT,
}

enum class PetPanelTab(val label: String) {
    REMINDER("提醒"),
    TODAY("今日"),
    POMODORO("专注"),
    CHARACTER("角色"),
}

enum class PetReminderKind {
    INTERVAL,
    DAILY,
}

data class PetCustomReminder(
    val id: String,
    val title: String,
    val kind: PetReminderKind,
    val intervalMinutes: Int = 45,
    val dailyTime: String = "15:00",
    val enabled: Boolean = true,
    val nextTriggerAt: Long,
)

sealed class PetBubbleAlert {
    data class Custom(val reminderId: String, val title: String) : PetBubbleAlert()
    data class Yiqi(val alert: ReminderAlert, val isStrongCoDisplay: Boolean) : PetBubbleAlert()
    data class Pomodoro(val finishedFocus: Boolean, val title: String) : PetBubbleAlert()
    data class AiResult(
        val id: String,
        val source: String,
        val title: String,
        val summary: String,
        val fullText: String = "",
        val isError: Boolean = false,
        val timestampMs: Long = System.currentTimeMillis(),
    ) : PetBubbleAlert()
}

/**
 * 桌宠自定义提醒与免打扰纯函数调度器（与系统时钟解耦，便于毫秒级单测）。
 */
object PetReminderScheduler {

    fun parseDailyMinutes(hhmm: String): Int? {
        val parts = hhmm.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    fun formatMinutesOfDay(minutes: Int): String {
        val clamped = ((minutes % 1440) + 1440) % 1440
        return "%02d:%02d".format(clamped / 60, clamped % 60)
    }

    fun computeNextIntervalTrigger(nowMillis: Long, intervalMinutes: Int): Long {
        val safeMinutes = intervalMinutes.coerceIn(1, 480)
        return nowMillis + safeMinutes * 60_000L
    }

    fun computeNextDailyTrigger(nowMillis: Long, dailyTime: String, zone: TimeZone): Long {
        val mins = parseDailyMinutes(dailyTime) ?: (15 * 60)
        val hh = mins / 60
        val mm = mins % 60
        val localNow = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone)
        var targetMillis = localNow.date.atTime(hh, mm).toInstant(zone).toEpochMilliseconds()
        if (targetMillis <= nowMillis) {
            targetMillis = localNow.date.plus(DatePeriod(days = 1)).atTime(hh, mm).toInstant(zone).toEpochMilliseconds()
        }
        return targetMillis
    }

    fun isInQuietHours(
        nowMillis: Long,
        quietStartMin: Int,
        quietEndMin: Int,
        zone: TimeZone,
    ): Boolean {
        val start = quietStartMin.coerceIn(0, 1439)
        val end = quietEndMin.coerceIn(0, 1439)
        if (start == end) return false
        val localNow = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone)
        val nowMin = localNow.hour * 60 + localNow.minute
        return if (start < end) {
            nowMin in start until end
        } else {
            nowMin >= start || nowMin < end
        }
    }

    fun nextQuietEndMillis(nowMillis: Long, quietEndMin: Int, zone: TimeZone): Long {
        val end = quietEndMin.coerceIn(0, 1439)
        val localNow = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone)
        var target = localNow.date.atTime(end / 60, end % 60).toInstant(zone).toEpochMilliseconds()
        if (target <= nowMillis) {
            target = localNow.date.plus(DatePeriod(days = 1)).atTime(end / 60, end % 60).toInstant(zone).toEpochMilliseconds()
        }
        return target
    }

    data class DueEvalResult(
        val fired: List<PetCustomReminder>,
        val updated: List<PetCustomReminder>,
        val changed: Boolean,
    )

    fun evaluateDueReminders(
        reminders: List<PetCustomReminder>,
        nowMillis: Long,
        zone: TimeZone,
        quietEnabled: Boolean,
        quietStartMin: Int,
        quietEndMin: Int,
    ): DueEvalResult {
        val quiet = quietEnabled && isInQuietHours(nowMillis, quietStartMin, quietEndMin, zone)
        val fired = mutableListOf<PetCustomReminder>()
        var changed = false
        val updated = reminders.map { r ->
            if (!r.enabled || nowMillis < r.nextTriggerAt) {
                r
            } else if (quiet) {
                changed = true
                val quietEnd = nextQuietEndMillis(nowMillis, quietEndMin, zone)
                val deferred = when (r.kind) {
                    PetReminderKind.INTERVAL -> quietEnd
                    PetReminderKind.DAILY -> computeNextDailyTrigger(maxOf(nowMillis, quietEnd - 1L), r.dailyTime, zone)
                }
                r.copy(nextTriggerAt = deferred)
            } else {
                changed = true
                fired += r
                val nextAt = when (r.kind) {
                    PetReminderKind.INTERVAL -> computeNextIntervalTrigger(nowMillis, r.intervalMinutes)
                    PetReminderKind.DAILY -> computeNextDailyTrigger(nowMillis, r.dailyTime, zone)
                }
                r.copy(nextTriggerAt = nextAt)
            }
        }
        return DueEvalResult(fired = fired, updated = updated, changed = changed)
    }

    fun todayYmdString(nowMillis: Long, zone: TimeZone): String {
        val d = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
        return "%04d%02d%02d".format(d.year, d.month.number, d.day)
    }
}

enum class PomodoroStatus {
    IDLE,
    RUNNING,
    PAUSED,
}

enum class PomodoroMode {
    FOCUS,
    BREAK,
}

enum class PomodoroEvent {
    FOCUS_COMPLETED,
    BREAK_COMPLETED,
}

data class PomodoroState(
    val status: PomodoroStatus = PomodoroStatus.IDLE,
    val mode: PomodoroMode = PomodoroMode.FOCUS,
    val focusMinutes: Int = 25,
    val breakMinutes: Int = 5,
    val remainingSeconds: Int = 25 * 60,
    val completedDateYmd: String = "",
    val completedToday: Int = 0,
) {
    fun normalizeDate(todayYmd: String): PomodoroState =
        if (completedDateYmd == todayYmd) this
        else copy(completedDateYmd = todayYmd, completedToday = 0)

    fun start(todayYmd: String): PomodoroState =
        normalizeDate(todayYmd).copy(status = PomodoroStatus.RUNNING)

    fun pause(): PomodoroState =
        if (status == PomodoroStatus.RUNNING) copy(status = PomodoroStatus.PAUSED) else this

    fun reset(): PomodoroState =
        copy(
            status = PomodoroStatus.IDLE,
            mode = PomodoroMode.FOCUS,
            remainingSeconds = focusMinutes * 60,
        )

    fun withDurations(focusMin: Int, breakMin: Int): PomodoroState {
        val f = focusMin.coerceIn(1, 120)
        val b = breakMin.coerceIn(1, 60)
        return copy(
            status = PomodoroStatus.IDLE,
            mode = PomodoroMode.FOCUS,
            focusMinutes = f,
            breakMinutes = b,
            remainingSeconds = f * 60,
        )
    }

    fun tick(todayYmd: String): Pair<PomodoroState, PomodoroEvent?> {
        val normalized = normalizeDate(todayYmd)
        if (normalized.status != PomodoroStatus.RUNNING) return normalized to null
        if (normalized.remainingSeconds > 1) {
            return normalized.copy(remainingSeconds = normalized.remainingSeconds - 1) to null
        }
        return if (normalized.mode == PomodoroMode.FOCUS) {
            normalized.copy(
                status = PomodoroStatus.IDLE,
                mode = PomodoroMode.BREAK,
                remainingSeconds = normalized.breakMinutes * 60,
                completedDateYmd = todayYmd,
                completedToday = normalized.completedToday + 1,
            ) to PomodoroEvent.FOCUS_COMPLETED
        } else {
            normalized.copy(
                status = PomodoroStatus.IDLE,
                mode = PomodoroMode.FOCUS,
                remainingSeconds = normalized.focusMinutes * 60,
            ) to PomodoroEvent.BREAK_COMPLETED
        }
    }
}

data class PetConfig(
    val enabled: Boolean = true,
    val activeCharacterId: String = PetCharacter.DEEPSEEK.id,
    val autoRoam: Boolean = true,
    val hideOnFullscreen: Boolean = true,
    val sitOnWindows: Boolean = true,
    val renderer3d: Boolean = false,
    val vrmPath: String? = null,
    val petScale: Float = 1.0f,
    val posX: Int? = null,
    val posY: Int? = null,
    val bubbleForYiqiReminders: Boolean = true,
    val playSoundForCustomReminders: Boolean = true,
    val quietHoursEnabled: Boolean = false,
    val quietStartMin: Int = 22 * 60,
    val quietEndMin: Int = 8 * 60 + 30,
    val pomodoroFocusMin: Int = 25,
    val pomodoroBreakMin: Int = 5,
    val pomodoroDateYmd: String = "",
    val pomodoroCompletedToday: Int = 0,
    val webhookEnabled: Boolean = true,
    val webhookPort: Int = 18742,
    val webhookAutoSwitchCharacter: Boolean = true,
    val webhookToken: String = "",
    val reminders: List<PetCustomReminder> = emptyList(),
) {
    companion object {
        fun default(nowMillis: Long): PetConfig = PetConfig(
            reminders = listOf(
                PetCustomReminder(
                    id = "rem-water",
                    title = "记得喝口水润润嗓子~",
                    kind = PetReminderKind.INTERVAL,
                    intervalMinutes = 45,
                    dailyTime = "15:00",
                    enabled = true,
                    nextTriggerAt = nowMillis + 45 * 60_000L,
                ),
                PetCustomReminder(
                    id = "rem-stretch",
                    title = "坐太久啦，起来伸个懒腰活动一下！",
                    kind = PetReminderKind.INTERVAL,
                    intervalMinutes = 60,
                    dailyTime = "16:00",
                    enabled = false,
                    nextTriggerAt = nowMillis + 60 * 60_000L,
                ),
            ),
        )
    }
}

object PetConfigCodec {

    private val prettyJson = Json { prettyPrint = true; ignoreUnknownKeys = true }

    fun encode(config: PetConfig): String {
        val obj = buildJsonObject {
            put("enabled", config.enabled)
            put("activeCharacterId", config.activeCharacterId)
            put("autoRoam", config.autoRoam)
            put("hideOnFullscreen", config.hideOnFullscreen)
            put("sitOnWindows", config.sitOnWindows)
            put("renderer3d", config.renderer3d)
            if (config.vrmPath != null) put("vrmPath", config.vrmPath)
            put("petScale", config.petScale)
            if (config.posX != null) put("posX", config.posX)
            if (config.posY != null) put("posY", config.posY)
            put("bubbleForYiqiReminders", config.bubbleForYiqiReminders)
            put("playSoundForCustomReminders", config.playSoundForCustomReminders)
            put("quietHoursEnabled", config.quietHoursEnabled)
            put("quietStartMin", config.quietStartMin)
            put("quietEndMin", config.quietEndMin)
            put("pomodoroFocusMin", config.pomodoroFocusMin)
            put("pomodoroBreakMin", config.pomodoroBreakMin)
            put("pomodoroDateYmd", config.pomodoroDateYmd)
            put("pomodoroCompletedToday", config.pomodoroCompletedToday)
            put("webhookEnabled", config.webhookEnabled)
            put("webhookPort", config.webhookPort)
            put("webhookAutoSwitchCharacter", config.webhookAutoSwitchCharacter)
            put("webhookToken", config.webhookToken)
            put("reminders", buildJsonArray {
                config.reminders.forEach { r ->
                    add(buildJsonObject {
                        put("id", r.id)
                        put("title", r.title)
                        put("kind", r.kind.name)
                        put("intervalMinutes", r.intervalMinutes)
                        put("dailyTime", r.dailyTime)
                        put("enabled", r.enabled)
                        put("nextTriggerAt", r.nextTriggerAt)
                    })
                }
            })
        }
        return prettyJson.encodeToString(JsonObject.serializer(), obj)
    }

    fun decode(raw: String, nowMillis: Long): PetConfig {
        val def = PetConfig.default(nowMillis)
        val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return def

        fun bool(key: String, fallback: Boolean): Boolean =
            (root[key] as? JsonPrimitive)?.booleanOrNull ?: fallback

        fun int(key: String, fallback: Int): Int =
            (root[key] as? JsonPrimitive)?.intOrNull ?: fallback

        fun intOrNull(key: String): Int? =
            (root[key] as? JsonPrimitive)?.intOrNull

        fun str(key: String, fallback: String): String =
            (root[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fallback

        val scaleRaw = (root["petScale"] as? JsonPrimitive)?.floatOrNull ?: def.petScale
        val scale = when {
            scaleRaw <= 0.85f -> 0.75f
            scaleRaw >= 1.15f -> 1.25f
            else -> 1.0f
        }

        val remindersArray = (root["reminders"] as? JsonArray)
        val reminders = if (remindersArray == null) {
            def.reminders
        } else {
            remindersArray.mapNotNull { el ->
                runCatching {
                    val o = el.jsonObject
                    val id = (o["id"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return@runCatching null
                    val title = (o["title"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return@runCatching null
                    val kindName = (o["kind"] as? JsonPrimitive)?.content ?: PetReminderKind.INTERVAL.name
                    val kind = if (kindName.equals("DAILY", ignoreCase = true)) PetReminderKind.DAILY else PetReminderKind.INTERVAL
                    val interval = ((o["intervalMinutes"] as? JsonPrimitive)?.intOrNull ?: 45).coerceIn(1, 480)
                    val daily = (o["dailyTime"] as? JsonPrimitive)?.content ?: "15:00"
                    val enabled = (o["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true
                    val nextAt = (o["nextTriggerAt"] as? JsonPrimitive)?.longOrNull ?: (nowMillis + interval * 60_000L)
                    PetCustomReminder(
                        id = id,
                        title = title,
                        kind = kind,
                        intervalMinutes = interval,
                        dailyTime = daily,
                        enabled = enabled,
                        nextTriggerAt = nextAt,
                    )
                }.getOrNull()
            }
        }

        return PetConfig(
            enabled = bool("enabled", def.enabled),
            activeCharacterId = PetCharacter.fromId(str("activeCharacterId", def.activeCharacterId)).id,
            autoRoam = bool("autoRoam", def.autoRoam),
            hideOnFullscreen = bool("hideOnFullscreen", def.hideOnFullscreen),
            sitOnWindows = bool("sitOnWindows", def.sitOnWindows),
            renderer3d = bool("renderer3d", def.renderer3d),
            vrmPath = (root["vrmPath"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() },
            petScale = scale,
            posX = intOrNull("posX"),
            posY = intOrNull("posY"),
            bubbleForYiqiReminders = bool("bubbleForYiqiReminders", def.bubbleForYiqiReminders),
            playSoundForCustomReminders = bool("playSoundForCustomReminders", def.playSoundForCustomReminders),
            quietHoursEnabled = bool("quietHoursEnabled", def.quietHoursEnabled),
            quietStartMin = int("quietStartMin", def.quietStartMin).coerceIn(0, 1439),
            quietEndMin = int("quietEndMin", def.quietEndMin).coerceIn(0, 1439),
            pomodoroFocusMin = int("pomodoroFocusMin", def.pomodoroFocusMin).coerceIn(1, 120),
            pomodoroBreakMin = int("pomodoroBreakMin", def.pomodoroBreakMin).coerceIn(1, 60),
            pomodoroDateYmd = str("pomodoroDateYmd", def.pomodoroDateYmd),
            pomodoroCompletedToday = int("pomodoroCompletedToday", def.pomodoroCompletedToday).coerceAtLeast(0),
            webhookEnabled = bool("webhookEnabled", def.webhookEnabled),
            webhookPort = int("webhookPort", def.webhookPort).coerceIn(1024, 65535),
            webhookAutoSwitchCharacter = bool("webhookAutoSwitchCharacter", def.webhookAutoSwitchCharacter),
            webhookToken = str("webhookToken", def.webhookToken),
            reminders = reminders,
        )
    }
}

class PetConfigStore(private val file: File) {

    @Synchronized
    fun load(nowMillis: Long = System.currentTimeMillis()): PetConfig {
        if (!file.isFile) return PetConfig.default(nowMillis)
        return runCatching {
            PetConfigCodec.decode(file.readText(Charsets.UTF_8), nowMillis)
        }.getOrElse {
            PetConfig.default(nowMillis)
        }
    }

    @Synchronized
    fun save(config: PetConfig) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(PetConfigCodec.encode(config), Charsets.UTF_8)
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }
}
