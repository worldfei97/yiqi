package io.github.wufei.yiqi.desktop

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VrmExpressionsTest {

    private fun writeGlb(json: String): File {
        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        val pad = (4 - jsonBytes.size % 4) % 4
        val padded = jsonBytes + ByteArray(pad) { 0x20 }
        val total = 12 + 8 + padded.size
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0x46546C67)
        buf.putInt(2)
        buf.putInt(total)
        buf.putInt(padded.size)
        buf.putInt(0x4E4F534A)
        buf.put(padded)
        val file = Files.createTempFile("yiqi-expr", ".vrm").toFile()
        file.writeBytes(buf.array())
        file.deleteOnExit()
        return file
    }

    @Test
    fun `VRM1 按 node 映射到 mesh 找到 blink`() {
        val file = writeGlb(
            """
            {"nodes":[{"mesh":0,"name":"Body"},{"mesh":1,"name":"Face"}],
             "extensions":{"VRMC_vrm":{"expressions":{"preset":{
               "blink":{"morphTargetBinds":[{"index":12,"node":1,"weight":1}]}
             }}}}}
            """.trimIndent(),
        )
        assertEquals(setOf(1 to 12), VrmExpressions.blinkBinds(file))
    }

    @Test
    fun `VRM0 从 blendShapeGroups 找到 blink`() {
        val file = writeGlb(
            """
            {"nodes":[],
             "extensions":{"VRM":{"blendShapeMaster":{"blendShapeGroups":[
               {"presetName":"happy","binds":[{"mesh":0,"index":1,"weight":1}]},
               {"presetName":"blink","binds":[{"mesh":0,"index":3,"weight":1}]}
             ]}}}}
            """.trimIndent(),
        )
        assertEquals(setOf(0 to 3), VrmExpressions.blinkBinds(file))
    }

    @Test
    fun `没有表情扩展时返回空集`() {
        val file = writeGlb("""{"nodes":[]}""")
        assertTrue(VrmExpressions.blinkBinds(file).isEmpty())
    }

    @Test
    fun `plan 保留优先级表情并给出权重下标`() {
        val file = writeGlb(
            """
            {"nodes":[{"mesh":0,"name":"Body"},{"mesh":1,"name":"Face"}],
             "extensions":{"VRMC_vrm":{"expressions":{"preset":{
               "blink":{"morphTargetBinds":[{"index":12,"node":1,"weight":1}]},
               "happy":{"morphTargetBinds":[{"index":3,"node":1,"weight":1}]},
               "angry":{"morphTargetBinds":[{"index":7,"node":1,"weight":1}]}
             }}}}}
            """.trimIndent(),
        )
        val plan = VrmExpressions.plan(file, priority = listOf("blink", "happy"), maxPerMesh = 6)
        assertEquals(setOf(1 to 12, 1 to 3), plan.keep)
        assertEquals(listOf("blink", "happy"), plan.expressions)
        // 保留后按原始下标排序：3(happy) → 0，12(blink) → 1
        assertEquals(mapOf("happy" to 0, "blink" to 1), plan.indexByMesh[1])
    }

    @Test
    fun `plan 受每 mesh target 上限约束`() {
        val file = writeGlb(
            """
            {"nodes":[{"mesh":0,"name":"Face"}],
             "extensions":{"VRMC_vrm":{"expressions":{"preset":{
               "blink":{"morphTargetBinds":[{"index":0,"node":0,"weight":1}]},
               "happy":{"morphTargetBinds":[{"index":1,"node":0,"weight":1}]},
               "angry":{"morphTargetBinds":[{"index":2,"node":0,"weight":1}]}
             }}}}}
            """.trimIndent(),
        )
        val plan = VrmExpressions.plan(file, priority = listOf("blink", "happy", "angry"), maxPerMesh = 2)
        assertEquals(listOf("blink", "happy"), plan.expressions)
        assertEquals(setOf(0 to 0, 0 to 1), plan.keep)
    }
}
