package io.github.wufei.yiqi.desktop

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * VRM/GLB 预处理：去掉 morph target（表情/口型）。
 *
 * libGDX 的顶点属性上限是 16 个，而 VRM 模型动辄 60~90 个 blendShape，
 * gdx-gltf 会给每个 target 建一个顶点属性，直接爆掉。
 * M4.2 还不需要表情，先把 targets 从 glTF JSON 里摘掉，再交给 gdx-gltf 加载。
 */
object VrmPreprocessor {

    private const val GLB_MAGIC = 0x46546C67
    private const val CHUNK_JSON = 0x4E4F534A

    /** 读出 GLB 的 JSON chunk（不处理 BIN）。 */
    fun readJson(src: File): kotlinx.serialization.json.JsonObject? = runCatching {
        val bytes = src.readBytes()
        if (bytes.size < 20) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.int != GLB_MAGIC) return null
        buf.int
        buf.int
        val jsonLen = buf.int
        val jsonType = buf.int
        if (jsonType != CHUNK_JSON || jsonLen <= 0 || jsonLen > bytes.size - 20) return null
        val jsonBytes = ByteArray(jsonLen)
        buf.get(jsonBytes)
        val text = String(jsonBytes, Charsets.UTF_8).trimEnd('\u0000', ' ')
        Json.parseToJsonElement(text).jsonObject
    }.getOrNull()

    fun prepare(src: File, keepTargets: Set<Pair<Int, Int>> = emptySet()): File {
        // 用保留集合的哈希做缓存名，表情计划变了会自动重建
        val tag = keepTargets.hashCode().toUInt().toString(16)
        val dst = File(src.parentFile, "${src.nameWithoutExtension}.$tag.glb")
        if (dst.isFile && dst.lastModified() >= src.lastModified()) return dst
        return runCatching { rewrite(src, dst, keepTargets) ?: src }.getOrDefault(src)
    }

    private fun rewrite(src: File, dst: File, keepTargets: Set<Pair<Int, Int>>): File? {
        val bytes = src.readBytes()
        if (bytes.size < 20) return null

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.int != GLB_MAGIC) return null
        buf.int // version
        buf.int // total length
        val jsonLen = buf.int
        val jsonType = buf.int
        if (jsonType != CHUNK_JSON || jsonLen <= 0 || jsonLen > bytes.size - 20) return null

        val jsonBytes = ByteArray(jsonLen)
        buf.get(jsonBytes)
        val jsonText = String(jsonBytes, Charsets.UTF_8).trimEnd('\u0000', ' ')
        val root = runCatching { Json.parseToJsonElement(jsonText).jsonObject }.getOrNull() ?: return null
        val meshes = root["meshes"]?.jsonArray ?: return null

        var changed = false
        val newMeshes = meshes.mapIndexed { meshIndex, meshEl ->
            val mesh = meshEl.jsonObject
            val prims = mesh["primitives"]?.jsonArray ?: return@mapIndexed meshEl
            val keep = keepTargets.filter { it.first == meshIndex }.map { it.second }.toSet()
            val newPrims = prims.map { primEl ->
                val prim = primEl.jsonObject
                val targets = prim["targets"] as? JsonArray ?: return@map primEl
                changed = true
                val filtered = JsonArray(targets.filterIndexed { idx, _ -> idx in keep })
                if (filtered.isEmpty()) JsonObject(prim - "targets")
                else JsonObject(prim + ("targets" to filtered))
            }
            if (newPrims == prims) meshEl else JsonObject(mesh + ("primitives" to JsonArray(newPrims)))
        }
        if (!changed) return null

        val newJson = JsonObject(root + ("meshes" to JsonArray(newMeshes))).toString()
        val jsonOut = newJson.toByteArray(Charsets.UTF_8)
        val pad = (4 - jsonOut.size % 4) % 4
        val jsonPadded = jsonOut + ByteArray(pad) { 0x20 }

        // 原文件 JSON chunk 之后的内容（BIN chunk）原样保留
        val rest = bytes.copyOfRange(20 + jsonLen, bytes.size)
        val total = 12 + 8 + jsonPadded.size + rest.size
        val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(GLB_MAGIC)
        out.putInt(2)
        out.putInt(total)
        out.putInt(jsonPadded.size)
        out.putInt(CHUNK_JSON)
        out.put(jsonPadded)
        out.put(rest)

        dst.writeBytes(out.array())
        return dst
    }
}
