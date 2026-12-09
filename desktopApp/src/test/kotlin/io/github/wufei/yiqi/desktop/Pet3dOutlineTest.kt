package io.github.wufei.yiqi.desktop

import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Pet3dOutlineTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun `描边只落在透明轮廓上`() {
        val img = BufferedImage(9, 9, BufferedImage.TYPE_INT_ARGB)
        // 中心一个不透明像素
        img.setRGB(4, 4, argb(255, 255, 255, 255))

        Pet3dRenderer.applyOutline(img)

        // 中心保持原样
        assertEquals(argb(255, 255, 255, 255), img.getRGB(4, 4))

        // 相邻像素变成深色描边（颜色分量应很低，alpha 接近不透明）
        val edge = img.getRGB(5, 4)
        assertTrue(((edge ushr 24) and 0xFF) > 200, "描边 alpha 应较高")
        assertTrue(((edge ushr 16) and 0xFF) < 40, "描边应是深色")
        assertTrue(((edge ushr 8) and 0xFF) < 40, "描边应是深色")

        // 远处保持透明
        assertEquals(0, (img.getRGB(0, 0) ushr 24))
    }

    @Test
    fun `透明图不会被描边`() {
        val img = BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
        Pet3dRenderer.applyOutline(img)
        assertEquals(0, (img.getRGB(3, 3) ushr 24))
    }
}
