package io.github.wufei.yiqi.desktop

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/** 一根弹簧骨链上的一个关节。 */
data class SpringJointSpec(
    val nodeName: String,
    val stiffness: Float = 1f,
    val dragForce: Float = 0.4f,
    val gravityPower: Float = 0f,
    val gravityX: Float = 0f,
    val gravityY: Float = -1f,
    val gravityZ: Float = 0f,
)

/**
 * 从 VRM 的 glTF JSON 扩展里读弹簧骨配置。
 *
 * - VRM 1.0：`extensions.VRMC_springBone.springs[].joints[]`
 * - VRM 0.x：`extensions.VRM.secondaryAnimation.boneGroups[]`
 *
 * 只读骨骼链和物理参数，碰撞体先忽略（头发穿身体一点可接受）。
 */
object VrmSpringBones {

    fun parse(vrm: File): List<List<SpringJointSpec>> {
        val root = VrmPreprocessor.readJson(vrm) ?: return emptyList()
        val names = (root["nodes"] as? JsonArray)
            ?.map { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull.orEmpty() }
            ?: return emptyList()
        val extensions = root["extensions"]?.jsonObject ?: return emptyList()

        (extensions["VRMC_springBone"] as? JsonObject)?.let { spring ->
            val springs = spring["springs"] as? JsonArray ?: return@let
            val chains = springs.mapNotNull { it.springV1(names) }
            if (chains.isNotEmpty()) return chains
        }

        val vrm = extensions["VRM"] as? JsonObject ?: return emptyList()
        val groups = vrm["secondaryAnimation"]?.jsonObject?.get("boneGroups") as? JsonArray
            ?: return emptyList()
        return groups.mapNotNull { it.springV0(names) }
    }

    private fun kotlinx.serialization.json.JsonElement.springV1(names: List<String>): List<SpringJointSpec>? {
        val joints = jsonObject["joints"] as? JsonArray ?: return null
        val specs = joints.mapNotNull { j ->
            val o = j.jsonObject
            val idx = o["node"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val name = names.getOrNull(idx) ?: return@mapNotNull null
            val g = o["gravityDir"] as? JsonArray
            SpringJointSpec(
                nodeName = name,
                stiffness = o["stiffness"]?.jsonPrimitive?.floatOrNull ?: 1f,
                dragForce = o["dragForce"]?.jsonPrimitive?.floatOrNull ?: 0.4f,
                gravityPower = o["gravityPower"]?.jsonPrimitive?.floatOrNull ?: 0f,
                gravityX = g?.getOrNull(0)?.jsonPrimitive?.floatOrNull ?: 0f,
                gravityY = g?.getOrNull(1)?.jsonPrimitive?.floatOrNull ?: -1f,
                gravityZ = g?.getOrNull(2)?.jsonPrimitive?.floatOrNull ?: 0f,
            )
        }
        return specs.takeIf { it.isNotEmpty() }
    }

    private fun kotlinx.serialization.json.JsonElement.springV0(names: List<String>): List<SpringJointSpec>? {
        val o = jsonObject
        val bones = o["bones"] as? JsonArray ?: return null
        val g = o["gravityDir"] as? JsonArray
        val stiffness = o["stiffiness"]?.jsonPrimitive?.floatOrNull
            ?: o["stiffness"]?.jsonPrimitive?.floatOrNull ?: 1f
        val specs = bones.mapNotNull { b ->
            val idx = b.jsonPrimitive.intOrNull ?: return@mapNotNull null
            val name = names.getOrNull(idx) ?: return@mapNotNull null
            SpringJointSpec(
                nodeName = name,
                stiffness = stiffness,
                dragForce = o["dragForce"]?.jsonPrimitive?.floatOrNull ?: 0.4f,
                gravityPower = o["gravityPower"]?.jsonPrimitive?.floatOrNull ?: 0f,
                gravityX = g?.getOrNull(0)?.jsonPrimitive?.floatOrNull ?: 0f,
                gravityY = g?.getOrNull(1)?.jsonPrimitive?.floatOrNull ?: -1f,
                gravityZ = g?.getOrNull(2)?.jsonPrimitive?.floatOrNull ?: 0f,
            )
        }
        return specs.takeIf { it.isNotEmpty() }
    }
}
