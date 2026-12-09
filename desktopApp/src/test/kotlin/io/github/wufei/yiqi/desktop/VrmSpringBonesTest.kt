package io.github.wufei.yiqi.desktop

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class VrmSpringBonesTest {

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
        val file = Files.createTempFile("yiqi-spring", ".vrm").toFile()
        file.writeBytes(buf.array())
        file.deleteOnExit()
        return file
    }

    @Test
    fun `解析 VRM1 弹簧骨链`() {
        val file = writeGlb(
            """
            {"nodes":[{"name":"Hair1"},{"name":"Hair2"}],
             "extensions":{"VRMC_springBone":{"springs":[
               {"joints":[
                 {"node":0,"stiffness":0.8,"dragForce":0.3,"gravityPower":0.2,"gravityDir":[0,-1,0]},
                 {"node":1,"stiffness":0.5,"dragForce":0.1,"gravityPower":0.4,"gravityDir":[0,-1,0]}
               ]}
             ]}}}
            """.trimIndent(),
        )
        val chains = VrmSpringBones.parse(file)
        assertEquals(1, chains.size)
        assertEquals(listOf("Hair1", "Hair2"), chains[0].map { it.nodeName })
        assertEquals(0.8f, chains[0][0].stiffness)
        assertEquals(0.3f, chains[0][0].dragForce)
        assertEquals(0.2f, chains[0][0].gravityPower)
        assertEquals(-1f, chains[0][0].gravityY)
    }

    @Test
    fun `解析 VRM0 secondaryAnimation 并兼容拼写错误`() {
        val file = writeGlb(
            """
            {"nodes":[{"name":"A"},{"name":"B"}],
             "extensions":{"VRM":{"secondaryAnimation":{"boneGroups":[
               {"bones":[0,1],"stiffiness":0.45,"gravityPower":0.35,"dragForce":0.6,"gravityDir":[0,-1,0]}
             ]}}}}
            """.trimIndent(),
        )
        val chains = VrmSpringBones.parse(file)
        assertEquals(1, chains.size)
        assertEquals(listOf("A", "B"), chains[0].map { it.nodeName })
        assertEquals(0.45f, chains[0][0].stiffness)
        assertEquals(0.35f, chains[0][0].gravityPower)
    }

    @Test
    fun `没有弹簧骨扩展时返回空`() {
        val file = writeGlb("""{"nodes":[{"name":"A"}]}""")
        assertEquals(0, VrmSpringBones.parse(file).size)
    }
}
