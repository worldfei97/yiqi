package io.github.wufei.yiqi.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File

data class SpriteAnimationClip(
    val action: String,
    val sheet: ImageBitmap?,
    val frames: List<ImageBitmap>,
    val frameCount: Int,
    val frameWidth: Int,
    val frameHeight: Int,
    val fps: Float = 12f,
    val loop: Boolean = true,
) {
    fun frameIndexAt(elapsedSeconds: Float): Int {
        if (frameCount <= 1) return 0
        val safeFps = fps.coerceIn(1f, 60f)
        val raw = (elapsedSeconds.coerceAtLeast(0f) * safeFps).toInt().coerceAtLeast(0)
        return if (loop) raw % frameCount else raw.coerceAtMost(frameCount - 1)
    }
}

data class CharacterSpritePack(
    val clips: Map<String, SpriteAnimationClip> = emptyMap(),
) {
    fun resolve(behavior: PetBehaviorState): SpriteAnimationClip? {
        if (clips.isEmpty()) return null
        val candidates = when (behavior) {
            PetBehaviorState.WALK -> listOf("walk", "idle")
            PetBehaviorState.THINKING -> listOf("thinking", "focus", "idle")
            PetBehaviorState.SPEAKING -> listOf("speaking", "remind", "happy", "idle")
            PetBehaviorState.REMIND -> listOf("remind", "speaking", "happy", "idle")
            PetBehaviorState.HAPPY -> listOf("happy", "hop", "idle")
            PetBehaviorState.HOP -> listOf("hop", "happy", "idle")
            PetBehaviorState.SPIN -> listOf("spin", "happy", "idle")
            PetBehaviorState.STRETCH -> listOf("stretch", "idle")
            PetBehaviorState.LOOK_AROUND -> listOf("look_around", "idle")
            PetBehaviorState.PET -> listOf("pet", "happy", "idle")
            PetBehaviorState.POKE -> listOf("poke", "idle")
            PetBehaviorState.DRAG -> listOf("drag", "idle")
            PetBehaviorState.SLEEP -> listOf("sleep", "idle")
            PetBehaviorState.SIT -> listOf("sit", "idle")
            PetBehaviorState.FOCUS -> listOf("focus", "thinking", "idle")
            PetBehaviorState.IDLE -> listOf("idle")
        }
        for (key in candidates) {
            val found = clips[key]
            if (found != null) return found
        }
        return null
    }

    fun loadedActionNames(): List<String> = clips.keys.sorted()

    companion object {
        val EMPTY = CharacterSpritePack()
    }
}

object PetSpriteSheetParser {

    data class StripSpec(
        val action: String,
        val frames: Int?,
        val fps: Float?,
        val loop: Boolean?,
    )

    private val STRIP_REGEX = Regex("""^([a-z0-9_]+?)(?:_(\d+)f)?(?:_(\d+)fps)?$""")

    fun parseStripFileName(fileName: String): StripSpec? {
        val lower = fileName.lowercase()
        if (!lower.endsWith(".png")) return null
        val stem = lower.removeSuffix(".png")
        val match = STRIP_REGEX.matchEntire(stem) ?: return null
        val action = match.groupValues[1].trim('_')
        if (action.isEmpty()) return null
        val frames = match.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull()?.takeIf { it > 0 }
        val fps = match.groupValues[3].takeIf { it.isNotEmpty() }?.toFloatOrNull()?.takeIf { it > 0f }
        val loop = when (action) {
            "poke", "spin", "stretch" -> false
            else -> null
        }
        return StripSpec(action = action, frames = frames, fps = fps, loop = loop)
    }

    fun inferFrameCount(width: Int, height: Int, explicitFrames: Int?): Int {
        if (explicitFrames != null && explicitFrames > 0) return explicitFrames
        if (height > 0 && width >= height * 2 && width % height == 0) {
            return width / height
        }
        return 1
    }

    fun defaultLoopFor(action: String): Boolean = when (action.lowercase()) {
        "poke", "spin", "stretch" -> false
        else -> true
    }
}

object PetSpriteSheetLoader {

    private val IMAGE_EXTS = setOf("png", "webp", "jpg", "jpeg")

    private fun decodeBitmap(file: File): ImageBitmap? = runCatching {
        file.readBytes().decodeToImageBitmap()
    }.getOrNull()

    fun loadCharacterPack(externalPetsDir: File, characterId: String): CharacterSpritePack {
        val dir = File(externalPetsDir, characterId)
        if (!dir.isDirectory) return CharacterSpritePack.EMPTY

        val clips = LinkedHashMap<String, SpriteAnimationClip>()

        // 1. manifest.json (highest priority)
        val manifestFile = File(dir, "manifest.json")
        if (manifestFile.isFile) {
            val root = runCatching {
                Json.parseToJsonElement(manifestFile.readText(Charsets.UTF_8)).jsonObject
            }.getOrNull()
            root?.forEach { (rawAction, el) ->
                val action = rawAction.trim().lowercase()
                val obj = (el as? JsonObject) ?: return@forEach
                val fileRel = (obj["file"] as? JsonPrimitive)?.content ?: return@forEach
                val target = File(dir, fileRel)
                val framesHint = (obj["frames"] as? JsonPrimitive)?.intOrNull
                val fps = ((obj["fps"] as? JsonPrimitive)?.floatOrNull ?: 12f).coerceIn(1f, 60f)
                val loop = (obj["loop"] as? JsonPrimitive)?.booleanOrNull
                    ?: PetSpriteSheetParser.defaultLoopFor(action)
                if (target.isFile) {
                    val sheet = decodeBitmap(target) ?: return@forEach
                    val count = PetSpriteSheetParser.inferFrameCount(sheet.width, sheet.height, framesHint)
                    clips[action] = SpriteAnimationClip(
                        action = action,
                        sheet = sheet,
                        frames = emptyList(),
                        frameCount = count,
                        frameWidth = (sheet.width / count).coerceAtLeast(1),
                        frameHeight = sheet.height,
                        fps = fps,
                        loop = loop,
                    )
                } else if (target.isDirectory) {
                    loadFolderClip(action, target, fps, loop)?.let { clips[action] = it }
                }
            }
        }

        // 2. Auto-discover frame folders (e.g. walk/01.png, 02.png...)
        dir.listFiles()?.filter { it.isDirectory }?.forEach { sub ->
            val action = sub.name.trim().lowercase()
            if (action !in clips) {
                loadFolderClip(action, sub, fps = 12f, loop = PetSpriteSheetParser.defaultLoopFor(action))?.let {
                    clips[action] = it
                }
            }
        }

        // 3. Auto-discover horizontal strip PNGs (e.g. walk.png, walk_8f.png, thinking_6f_10fps.png)
        dir.listFiles()?.filter { it.isFile && it.extension.equals("png", ignoreCase = true) }?.forEach { file ->
            val spec = PetSpriteSheetParser.parseStripFileName(file.name) ?: return@forEach
            if (spec.action in clips) return@forEach
            val sheet = decodeBitmap(file) ?: return@forEach
            val count = PetSpriteSheetParser.inferFrameCount(sheet.width, sheet.height, spec.frames)
            if (count <= 1 && spec.frames == null) return@forEach
            clips[spec.action] = SpriteAnimationClip(
                action = spec.action,
                sheet = sheet,
                frames = emptyList(),
                frameCount = count,
                frameWidth = (sheet.width / count).coerceAtLeast(1),
                frameHeight = sheet.height,
                fps = spec.fps ?: 12f,
                loop = spec.loop ?: PetSpriteSheetParser.defaultLoopFor(spec.action),
            )
        }

        return CharacterSpritePack(clips)
    }

    private fun loadFolderClip(
        action: String,
        folder: File,
        fps: Float,
        loop: Boolean,
    ): SpriteAnimationClip? {
        val files = folder.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in IMAGE_EXTS }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()
        if (files.isEmpty()) return null
        val bitmaps = files.mapNotNull(::decodeBitmap)
        if (bitmaps.isEmpty()) return null
        return SpriteAnimationClip(
            action = action,
            sheet = null,
            frames = bitmaps,
            frameCount = bitmaps.size,
            frameWidth = bitmaps.first().width,
            frameHeight = bitmaps.first().height,
            fps = fps,
            loop = loop,
        )
    }

    fun ensureExternalPetsGuide(externalPetsDir: File) {
        runCatching {
            externalPetsDir.mkdirs()
            PetCharacter.entries.forEach { File(externalPetsDir, it.id).mkdirs() }
            val readme = File(externalPetsDir, "README.txt")
            if (!readme.exists()) {
                readme.writeText(
                    """
                    意栖桌宠 · 多帧动作精灵表扩展目录
                    ====================================

                    把对应角色的透明动作帧放入各自子目录（如 deepseek/、claude/、gpt/、gemini/、qwen/、doubao/），
                    然后在桌宠「角色」面板点击「重新加载帧」即可热生效！

                    支持三种放入方式（任选其一）：
                    1. 水平序列长条图（推荐）：
                       例如 walk_8f_12fps.png（宽 = 帧数 × 单帧宽，如 8 帧正方形可简写为 walk.png）。
                    2. 帧序列子目录（适合 ffmpeg 抽帧）：
                       例如 walk/01.png, walk/02.png, ..., walk/08.png。
                    3. manifest.json 精确配置：
                       {
                         "walk": { "file": "walk.png", "frames": 8, "fps": 12, "loop": true },
                         "thinking": { "file": "thinking.png", "frames": 6, "fps": 8, "loop": true },
                         "speaking": { "file": "speaking.png", "frames": 6, "fps": 12, "loop": true }
                       }

                    支持的动作名：
                    - idle（待机呼吸/眨眼）
                    - walk（迈腿摆手走路）
                    - thinking（AI 思考中）
                    - speaking（AI 回答播报中）
                    - remind（闹钟/提醒招手）
                    - happy / hop / spin / stretch / look_around / pet / poke / drag / sleep
                    """.trimIndent(),
                    Charsets.UTF_8,
                )
            }
        }
    }
}
