@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.awt.image.BufferedImage
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopPetTest {

    private val zone = TimeZone.of("Asia/Shanghai")

    private fun epoch(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime(year, month, day, hour, minute, 0, 0).toInstant(zone).toEpochMilliseconds()

    @Test
    fun intervalAndDailyTriggerCalculation() {
        val now = epoch(2026, 12, 2, 14, 0)
        assertEquals(now + 45 * 60_000L, PetReminderScheduler.computeNextIntervalTrigger(now, 45))
        assertEquals(now + 1 * 60_000L, PetReminderScheduler.computeNextIntervalTrigger(now, 0))
        assertEquals(now + 480 * 60_000L, PetReminderScheduler.computeNextIntervalTrigger(now, 999))

        // 15:00 today is still ahead of 14:00
        assertEquals(
            epoch(2026, 12, 2, 15, 0),
            PetReminderScheduler.computeNextDailyTrigger(now, "15:00", zone),
        )
        // 13:00 today has passed, schedules tomorrow 13:00
        assertEquals(
            epoch(2026, 12, 3, 13, 0),
            PetReminderScheduler.computeNextDailyTrigger(now, "13:00", zone),
        )
    }

    @Test
    fun quietHoursSupportsSameDayAndCrossMidnight() {
        val startCross = 22 * 60
        val endCross = 8 * 60 + 30
        assertFalse(PetReminderScheduler.isInQuietHours(epoch(2026, 12, 2, 21, 59), startCross, endCross, zone))
        assertTrue(PetReminderScheduler.isInQuietHours(epoch(2026, 12, 2, 22, 0), startCross, endCross, zone))
        assertTrue(PetReminderScheduler.isInQuietHours(epoch(2026, 12, 3, 1, 15), startCross, endCross, zone))
        assertTrue(PetReminderScheduler.isInQuietHours(epoch(2026, 12, 3, 8, 29), startCross, endCross, zone))
        assertFalse(PetReminderScheduler.isInQuietHours(epoch(2026, 12, 3, 8, 30), startCross, endCross, zone))

        val startDay = 12 * 60
        val endDay = 14 * 60
        assertTrue(PetReminderScheduler.isInQuietHours(epoch(2026, 12, 2, 12, 30), startDay, endDay, zone))
        assertFalse(PetReminderScheduler.isInQuietHours(epoch(2026, 12, 2, 14, 0), startDay, endDay, zone))
    }

    @Test
    fun evaluateDueRemindersDefersDuringQuietHoursAndSkipsDisabled() {
        val t1 = epoch(2026, 12, 2, 23, 0)
        val reminders = listOf(
            PetCustomReminder("r1", "喝水", PetReminderKind.INTERVAL, 45, "15:00", enabled = true, nextTriggerAt = t1 - 1000L),
            PetCustomReminder("r2", "禁用", PetReminderKind.INTERVAL, 30, "15:00", enabled = false, nextTriggerAt = t1 - 1000L),
        )

        val quietEval = PetReminderScheduler.evaluateDueReminders(
            reminders = reminders,
            nowMillis = t1,
            zone = zone,
            quietEnabled = true,
            quietStartMin = 22 * 60,
            quietEndMin = 8 * 60 + 30,
        )
        assertTrue(quietEval.fired.isEmpty())
        assertTrue(quietEval.changed)
        assertEquals(epoch(2026, 12, 3, 8, 30), quietEval.updated.first { it.id == "r1" }.nextTriggerAt)

        val awakeTime = epoch(2026, 12, 3, 9, 0)
        val normalEval = PetReminderScheduler.evaluateDueReminders(
            reminders = quietEval.updated,
            nowMillis = awakeTime,
            zone = zone,
            quietEnabled = true,
            quietStartMin = 22 * 60,
            quietEndMin = 8 * 60 + 30,
        )
        assertEquals(1, normalEval.fired.size)
        assertEquals("r1", normalEval.fired.first().id)
        assertEquals(awakeTime + 45 * 60_000L, normalEval.updated.first { it.id == "r1" }.nextTriggerAt)
    }

    @Test
    fun pomodoroStateTransitionsAndDailyReset() {
        var state = PomodoroState(
            status = PomodoroStatus.IDLE,
            mode = PomodoroMode.FOCUS,
            focusMinutes = 1,
            breakMinutes = 1,
            remainingSeconds = 2,
            completedDateYmd = "20261201",
            completedToday = 3,
        )
        // New day resets completedToday
        state = state.start("20261202")
        assertEquals(0, state.completedToday)
        assertEquals(PomodoroStatus.RUNNING, state.status)

        val (s1, e1) = state.tick("20261202")
        assertEquals(1, s1.remainingSeconds)
        assertEquals(null, e1)

        val (s2, e2) = s1.tick("20261202")
        assertEquals(PomodoroEvent.FOCUS_COMPLETED, e2)
        assertEquals(PomodoroMode.BREAK, s2.mode)
        assertEquals(PomodoroStatus.IDLE, s2.status)
        assertEquals(1, s2.completedToday)
        assertEquals(60, s2.remainingSeconds)

        // Break finishes -> back to FOCUS
        val brk = s2.copy(status = PomodoroStatus.RUNNING, remainingSeconds = 1)
        val (s3, e3) = brk.tick("20261202")
        assertEquals(PomodoroEvent.BREAK_COMPLETED, e3)
        assertEquals(PomodoroMode.FOCUS, s3.mode)
        assertEquals(60, s3.remainingSeconds)
    }

    @Test
    fun configCodecRoundTripAndCorruptFallback() {
        val now = epoch(2026, 12, 2, 10, 0)
        val cfg = PetConfig(
            enabled = false,
            activeCharacterId = PetCharacter.GEMINI.id,
            autoRoam = false,
            hideOnFullscreen = false,
            petScale = 1.25f,
            posX = 1200,
            posY = 640,
            bubbleForYiqiReminders = false,
            playSoundForCustomReminders = false,
            quietHoursEnabled = true,
            quietStartMin = 23 * 60,
            quietEndMin = 7 * 60 + 45,
            pomodoroFocusMin = 45,
            pomodoroBreakMin = 10,
            pomodoroDateYmd = "20261202",
            pomodoroCompletedToday = 2,
            reminders = listOf(
                PetCustomReminder("custom-1", "护眼", PetReminderKind.DAILY, 30, "16:30", true, now + 3600_000L),
            ),
        )
        val encoded = PetConfigCodec.encode(cfg)
        val decoded = PetConfigCodec.decode(encoded, now)
        assertEquals(cfg, decoded)

        val fallback = PetConfigCodec.decode("{not-valid-json", now)
        assertTrue(fallback.enabled)
        assertEquals(PetCharacter.DEEPSEEK.id, fallback.activeCharacterId)
        assertEquals(2, fallback.reminders.size)

        val tmpDir = Files.createTempDirectory("yiqi-pet-cfg").toFile()
        try {
            val store = PetConfigStore(File(tmpDir, "pet.json"))
            store.save(cfg)
            assertEquals(cfg, store.load(now))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun snapPetPositionClampsAndSnapsToTaskbar() {
        val area = ScreenWorkArea(0, 0, 1920, 1032)
        val (sx, sy) = DesktopPetWin32.snapPetPosition(2500, 700, 260, 304, area)
        assertEquals(1920 - 260, sx)
        assertEquals(1032 - 304, sy) // 728 - 700 = 28 <= 80 -> snapped

        val (ex, ey) = DesktopPetWin32.snapPetPosition(-50, 400, 260, 304, area)
        assertEquals(0, ex)
        assertEquals(400, ey) // outside 80px snap threshold
    }

    @Test
    fun rectCoveringMonitorDetectsTrueFullscreenOnly() {
        // Exact monitor match
        assertTrue(DesktopPetWin32.isRectCoveringMonitor(0, 0, 2560, 1440, 0, 0, 2560, 1440))
        // Borderless fullscreen slightly oversized
        assertTrue(DesktopPetWin32.isRectCoveringMonitor(-1, -1, 2561, 1441, 0, 0, 2560, 1440))
        // Normal maximized window leaving taskbar (bottom 48px) uncovered -> not fullscreen
        assertFalse(DesktopPetWin32.isRectCoveringMonitor(0, 0, 2560, 1392, 0, 0, 2560, 1440))
        // Floating window
        assertFalse(DesktopPetWin32.isRectCoveringMonitor(100, 100, 1380, 940, 0, 0, 2560, 1440))
    }

    @Test
    fun chooseRoamDirectionAvoidsEdges() {
        // Near right edge -> always walk left (-1)
        assertEquals(-1, DesktopPetController.chooseRoamDirection(currentX = 2250, minX = 0, maxX = 2300, randomRoll = 0.0))
        assertEquals(-1, DesktopPetController.chooseRoamDirection(currentX = 2250, minX = 0, maxX = 2300, randomRoll = 0.99))
        // Near left edge -> always walk right (+1)
        assertEquals(1, DesktopPetController.chooseRoamDirection(currentX = 50, minX = 0, maxX = 2300, randomRoll = 0.0))
        assertEquals(1, DesktopPetController.chooseRoamDirection(currentX = 50, minX = 0, maxX = 2300, randomRoll = 0.99))
    }

    @Test
    fun characterMatchAliasResolvesModelNames() {
        assertEquals(PetCharacter.DEEPSEEK, PetCharacter.matchAlias("DeepSeek-R1"))
        assertEquals(PetCharacter.CLAUDE, PetCharacter.matchAlias("claude-3.7-sonnet"))
        assertEquals(PetCharacter.CLAUDE, PetCharacter.matchAlias("Anthropic"))
        assertEquals(PetCharacter.GPT, PetCharacter.matchAlias("OpenAI GPT-4o"))
        assertEquals(PetCharacter.GEMINI, PetCharacter.matchAlias("Gemini-2.5-Pro"))
        assertEquals(PetCharacter.QWEN, PetCharacter.matchAlias("qwen-max"))
        assertEquals(PetCharacter.DOUBAO, PetCharacter.matchAlias("豆包大模型"))
        assertEquals(null, PetCharacter.matchAlias("unknown-model"))
    }

    @Test
    fun spriteSheetParserAndLoaderHandleStripsAndFolders() {
        val spec1 = PetSpriteSheetParser.parseStripFileName("walk.png")
        assertNotNull(spec1)
        assertEquals("walk", spec1.action)
        assertEquals(null, spec1.frames)

        val spec2 = PetSpriteSheetParser.parseStripFileName("thinking_6f_10fps.png")
        assertNotNull(spec2)
        assertEquals("thinking", spec2.action)
        assertEquals(6, spec2.frames)
        assertEquals(10f, spec2.fps)

        assertEquals(4, PetSpriteSheetParser.inferFrameCount(1024, 256, null))
        assertEquals(8, PetSpriteSheetParser.inferFrameCount(1000, 200, 8))

        val tmpDir = Files.createTempDirectory("yiqi-sprite-pack").toFile()
        try {
            val charDir = File(tmpDir, "deepseek").apply { mkdirs() }
            // 1. Horizontal strip: walk.png (512x128 -> 4 frames)
            val stripImg = BufferedImage(512, 128, BufferedImage.TYPE_INT_ARGB)
            ImageIO.write(stripImg, "PNG", File(charDir, "walk.png"))

            // 2. Folder frames: speaking/01.png, 02.png
            val speakDir = File(charDir, "speaking").apply { mkdirs() }
            ImageIO.write(BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB), "PNG", File(speakDir, "01.png"))
            ImageIO.write(BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB), "PNG", File(speakDir, "02.png"))

            // 3. Manifest clip: thinking_custom.png
            ImageIO.write(BufferedImage(384, 128, BufferedImage.TYPE_INT_ARGB), "PNG", File(charDir, "thinking_custom.png"))
            File(charDir, "manifest.json").writeText(
                """{"thinking":{"file":"thinking_custom.png","frames":3,"fps":6,"loop":false}}""",
                Charsets.UTF_8,
            )

            val pack = PetSpriteSheetLoader.loadCharacterPack(tmpDir, "deepseek")
            val walkClip = pack.resolve(PetBehaviorState.WALK)
            assertNotNull(walkClip)
            assertEquals(4, walkClip.frameCount)
            assertEquals(128, walkClip.frameWidth)
            assertEquals(0, walkClip.frameIndexAt(0f))
            assertEquals(0, walkClip.frameIndexAt(4f / 12f)) // loops

            val speakClip = pack.resolve(PetBehaviorState.SPEAKING)
            assertNotNull(speakClip)
            assertEquals(2, speakClip.frameCount)

            val thinkClip = pack.resolve(PetBehaviorState.THINKING)
            assertNotNull(thinkClip)
            assertEquals(3, thinkClip.frameCount)
            assertFalse(thinkClip.loop)
            assertEquals(2, thinkClip.frameIndexAt(5f)) // clamped when loop=false
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun webhookServerHandlesStatusThinkingAnswerAndAuth() {
        var thinkingCalled = false
        var lastAnswer: WebhookAnswerPayload? = null
        var idleCalled = false
        var token = ""

        val server = DesktopPetWebhookServer(
            handler = object : PetWebhookHandler {
                override fun statusJson(): JsonObject = buildJsonObject { put("character", "deepseek") }
                override fun onThinking(payload: WebhookThinkingPayload) { thinkingCalled = true }
                override fun onAnswer(payload: WebhookAnswerPayload) { lastAnswer = payload }
                override fun onNotify(payload: WebhookNotifyPayload) {}
                override fun onIdle() { idleCalled = true }
            },
            tokenProvider = { token },
        )

        val port = server.start(0).getOrThrow()
        try {
            fun call(method: String, path: String, body: String? = null, authToken: String? = null): Pair<Int, String> {
                val conn = (URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = 2000
                    readTimeout = 2000
                    if (authToken != null) setRequestProperty("X-Pet-Token", authToken)
                    if (body != null) {
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    }
                }
                val code = conn.responseCode
                val stream = if (code < 400) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.readText().orEmpty()
                conn.disconnect()
                return code to text
            }

            val (sCode, sBody) = call("GET", "/pet/status")
            assertEquals(200, sCode)
            assertTrue("\"ok\":true" in sBody)

            val (tCode, _) = call("POST", "/pet/thinking", """{"source":"Claude","message":"正在思考"}""")
            assertEquals(200, tCode)
            assertTrue(thinkingCalled)

            val (aCode, _) = call("POST", "/pet/answer", """{"source":"DeepSeek","title":"完成","summary":"全部搞定","fullText":"详细内容"}""")
            assertEquals(200, aCode)
            assertEquals("DeepSeek", lastAnswer?.source)
            assertEquals("全部搞定", lastAnswer?.summary)
            assertEquals("详细内容", lastAnswer?.fullText)

            val (iCode, _) = call("POST", "/pet/idle", "{}")
            assertEquals(200, iCode)
            assertTrue(idleCalled)

            val (badCode, _) = call("POST", "/pet/answer", "{broken-json")
            assertEquals(400, badCode)

            // Token protection check
            token = "secret-123"
            val (unauthCode, _) = call("POST", "/pet/idle", "{}")
            assertEquals(401, unauthCode)
            val (authOkCode, _) = call("POST", "/pet/idle", "{}", authToken = "secret-123")
            assertEquals(200, authOkCode)
        } finally {
            server.stop()
        }
    }

    @Test
    fun petWindowReservesHeadroomForLongBubbles() {
        var previous = 0
        for (scale in listOf(0.75f, 1.0f, 1.25f)) {
            val height = DesktopPetController.windowHeightForScale(scale)
            val spriteBottom =
                (DesktopPetController.PET_SPRITE_SIZE_DP + DesktopPetController.PET_SPRITE_BOTTOM_PADDING_DP) * scale
            assertTrue(height > previous, "Window should grow with pet scale")
            assertTrue(
                height >= DesktopPetController.BASE_WINDOW_HEIGHT * scale,
                "Window should never be shorter than the legacy size",
            )
            assertTrue(
                height - spriteBottom >= 139.0,
                "scale=$scale leaves only ${height - spriteBottom}dp above the sprite; " +
                    "a 3-line AI bubble with buttons needs ~112dp",
            )
            previous = height
        }
    }

    @Test
    fun allSixCharacterSpritesAndPortraitsLoadWithTransparency() {
        val loader = DesktopPetTest::class.java.classLoader
        for (ch in PetCharacter.entries) {
            val spriteStream = loader.getResourceAsStream(ch.spriteResourcePath)
            assertNotNull(spriteStream, "Missing sprite for ${ch.id}")
            val spriteImg = spriteStream.use { ImageIO.read(it) }
            assertNotNull(spriteImg, "Unreadable sprite for ${ch.id}")
            assertEquals(512, spriteImg.width, "Sprite width for ${ch.id}")
            assertEquals(512, spriteImg.height, "Sprite height for ${ch.id}")
            assertTrue(spriteImg.colorModel.hasAlpha(), "Sprite alpha channel missing for ${ch.id}")
            val topLeftAlpha = (spriteImg.getRGB(0, 0) ushr 24) and 0xFF
            val topRightAlpha = (spriteImg.getRGB(511, 0) ushr 24) and 0xFF
            assertEquals(0, topLeftAlpha, "Top-left corner should be transparent for ${ch.id}")
            assertEquals(0, topRightAlpha, "Top-right corner should be transparent for ${ch.id}")

            // Art QA: no baked ground shadow / leftover background blocks.
            val pixels = IntArray(512 * 512)
            spriteImg.getRGB(0, 0, 512, 512, pixels, 0, 512)
            var opaqueCount = 0
            var maxOpaqueY = -1
            var bottomLeftOpaque = 0
            var bottomRightOpaque = 0
            for (i in pixels.indices) {
                val alpha = (pixels[i] ushr 24) and 0xFF
                if (alpha <= 8) continue
                opaqueCount++
                val y = i / 512
                if (y > maxOpaqueY) maxOpaqueY = y
                if (y >= 440) {
                    val x = i % 512
                    if (x < 80) bottomLeftOpaque++
                    if (x > 460) bottomRightOpaque++
                }
            }
            assertTrue(opaqueCount > 20_000, "Sprite looks empty for ${ch.id}")
            assertTrue(
                maxOpaqueY in 480..505,
                "Feet baseline for ${ch.id} should be ~497, was $maxOpaqueY",
            )
            assertEquals(0, bottomLeftOpaque, "Leftover background block at bottom-left for ${ch.id}")
            assertEquals(0, bottomRightOpaque, "Leftover background block at bottom-right for ${ch.id}")

            val portraitStream = loader.getResourceAsStream(ch.portraitResourcePath)
            assertNotNull(portraitStream, "Missing portrait for ${ch.id}")
            val portraitImg = portraitStream.use { ImageIO.read(it) }
            assertNotNull(portraitImg, "Unreadable portrait for ${ch.id}")
            assertEquals(160, portraitImg.width, "Portrait width for ${ch.id}")
            assertEquals(160, portraitImg.height, "Portrait height for ${ch.id}")
        }
    }
}
