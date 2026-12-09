package io.github.wufei.yiqi.desktop

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * 表情计划：哪些 morph target 要保留、每个 mesh 上「表情名 → 权重下标」怎么映射。
 *
 * 保留的 target 会按原始 morph 下标排序，所以排序后的位置就是着色器里的权重下标。
 */
data class ExpressionPlan(
    val keep: Set<Pair<Int, Int>>,
    val indexByMesh: Map<Int, Map<String, Int>>,
    val expressions: List<String>,
)

/**
 * 从 VRM 里解析表情绑定。
 *
 * - VRM 1.0：`extensions.VRMC_vrm.expressions.preset.<name>.morphTargetBinds`
 * - VRM 0.x：`extensions.VRM.blendShapeMaster.blendShapeGroups[].presetName + binds`
 */
object VrmExpressions {

    val DEFAULT_PRIORITY = listOf("blink", "happy", "relaxed", "aa", "angry", "sad")

    fun blinkBinds(vrm: File): Set<Pair<Int, Int>> = allPresets(vrm)["blink"].orEmpty()

    /** 解析全部预设表情 → (meshIndex, morphIndex) 集合。 */
    fun allPresets(vrm: File): Map<String, Set<Pair<Int, Int>>> {
        val root = VrmPreprocessor.readJson(vrm) ?: return emptyMap()
        val nodes = (root["nodes"] as? JsonArray)?.map { it.jsonObject } ?: return emptyMap()
        val extensions = root["extensions"]?.jsonObject ?: return emptyMap()

        (extensions["VRMC_vrm"] as? kotlinx.serialization.json.JsonObject)?.let { vrm1 ->
            val preset = vrm1["expressions"]?.jsonObject?.get("preset")?.jsonObject
                ?: return@let
            val out = HashMap<String, Set<Pair<Int, Int>>>()
            for ((name, value) in preset) {
                val binds = value.jsonObject["morphTargetBinds"] as? JsonArray ?: continue
                val set = binds.mapNotNull { b ->
                    val o = b.jsonObject
                    val nodeIdx = o["node"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                    val morph = o["index"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                    val mesh = nodes.getOrNull(nodeIdx)?.get("mesh")?.jsonPrimitive?.intOrNull
                        ?: return@mapNotNull null
                    mesh to morph
                }.toSet()
                if (set.isNotEmpty()) out[name] = set
            }
            if (out.isNotEmpty()) return out
        }

        val vrm0 = extensions["VRM"]?.jsonObject ?: return emptyMap()
        val groups = vrm0["blendShapeMaster"]?.jsonObject?.get("blendShapeGroups") as? JsonArray
            ?: return emptyMap()
        val out = HashMap<String, Set<Pair<Int, Int>>>()
        for (group in groups) {
            val o = group.jsonObject
            val name = o["presetName"]?.jsonPrimitive?.contentOrNull ?: continue
            val binds = o["binds"] as? JsonArray ?: continue
            val set = binds.mapNotNull { b ->
                val bo = b.jsonObject
                val mesh = bo["mesh"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                val morph = bo["index"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                mesh to morph
            }.toSet()
            if (set.isNotEmpty()) out[name] = set
        }
        return out
    }

    /**
     * 按优先级挑表情，保证每个 mesh 保留的 target 不超过 [maxPerMesh]
     * （libGDX 顶点属性上限 16，基础属性已占 6~8 个）。
     */
    fun plan(
        vrm: File,
        priority: List<String> = DEFAULT_PRIORITY,
        maxPerMesh: Int = 4,
    ): ExpressionPlan {
        val presets = allPresets(vrm)
        val chosen = LinkedHashMap<String, Set<Pair<Int, Int>>>()
        for (name in priority) {
            val binds = presets[name] ?: continue
            val merged = chosen.values.flatten().toMutableSet()
            merged += binds
            val perMeshMax = merged.groupBy { it.first }.values.maxOf { it.size }
            if (perMeshMax > maxPerMesh) continue
            chosen[name] = binds
        }

        val keep = chosen.values.flatten().toSet()
        val indexByMesh = keep.groupBy { it.first }.mapValues { (mesh, pairs) ->
            val sorted = pairs.map { it.second }.distinct().sorted()
            val map = HashMap<String, Int>()
            for ((name, binds) in chosen) {
                val idx = binds.firstOrNull { it.first == mesh }?.second ?: continue
                val pos = sorted.indexOf(idx)
                if (pos >= 0) map[name] = pos
            }
            map
        }
        return ExpressionPlan(keep = keep, indexByMesh = indexByMesh, expressions = chosen.keys.toList())
    }
}
