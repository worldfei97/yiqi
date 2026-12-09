package io.github.wufei.yiqi.desktop

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PetPointerMathTest {

    @AfterTest
    fun tearDown() {
        PetHitMask.clear()
    }

    @Test
    fun `光标在正中心时视线为零`() {
        val (x, y) = PetPointerMath.normalizedLook(500.0, 400.0, 500.0, 400.0, 400.0)
        assertEquals(0f, x)
        assertEquals(0f, y)
    }

    @Test
    fun `半径一半处得到半偏`() {
        val (x, y) = PetPointerMath.normalizedLook(700.0, 400.0, 500.0, 400.0, 400.0)
        assertEquals(0.5f, x)
        assertEquals(0f, y)
    }

    @Test
    fun `超出半径被钳制到正负一`() {
        val (x, y) = PetPointerMath.normalizedLook(-10_000.0, 10_000.0, 500.0, 400.0, 400.0)
        assertEquals(-1f, x)
        assertEquals(1f, y)
    }

    @Test
    fun `半径为非法值时视线归零`() {
        val (x, y) = PetPointerMath.normalizedLook(900.0, 900.0, 0.0, 0.0, 0.0)
        assertEquals(0f, x)
        assertEquals(0f, y)
    }

    @Test
    fun `立绘方框中心映射到 uv 中点`() {
        // 窗口 276x354，立绘 186 见方，底部留白 28
        val uv = PetPointerMath.spriteUv(
            localX = 138,
            localY = 354 - 28 - 93,
            winW = 276,
            winH = 354,
            spriteSize = 186f,
            bottomPadding = 28f,
        )
        assertEquals(0.5f, uv!!.first, 0.001f)
        assertEquals(0.5f, uv.second, 0.001f)
    }

    @Test
    fun `立绘方框外返回 null`() {
        // 正上方（气泡留白区）
        assertNull(
            PetPointerMath.spriteUv(
                localX = 138, localY = 40,
                winW = 276, winH = 354, spriteSize = 186f, bottomPadding = 28f,
            ),
        )
        // 底部留白区
        assertNull(
            PetPointerMath.spriteUv(
                localX = 138, localY = 350,
                winW = 276, winH = 354, spriteSize = 186f, bottomPadding = 28f,
            ),
        )
        // 左侧空白
        assertNull(
            PetPointerMath.spriteUv(
                localX = 10, localY = 260,
                winW = 276, winH = 354, spriteSize = 186f, bottomPadding = 28f,
            ),
        )
    }

    @Test
    fun `缩放后立绘方框仍然居中`() {
        // 1.25 倍：窗口 345x408，立绘 232.5，底部留白 35
        val uv = PetPointerMath.spriteUv(
            localX = 172,
            localY = 257,
            winW = 345,
            winH = 408,
            spriteSize = 232.5f,
            bottomPadding = 35f,
        )
        assertEquals(0.5f, uv!!.first, 0.01f)
        assertEquals(0.5f, uv.second, 0.01f)
    }

    @Test
    fun `全不透明贴图任意位置都命中`() {
        PetHitMask.buildGrid(2, 2) { _, _ -> 1f }
        assertEquals(true, PetHitMask.isOpaque(0.5f, 0.5f))
        assertEquals(true, PetHitMask.isOpaque(0.01f, 0.99f))
    }

    @Test
    fun `透明区域不命中且越界 uv 会被钳制`() {
        // 左半边不透明，右半边透明
        PetHitMask.buildGrid(2, 2) { x, _ -> if (x == 0) 1f else 0f }
        assertEquals(true, PetHitMask.isOpaque(0.2f, 0.5f))
        assertEquals(false, PetHitMask.isOpaque(0.8f, 0.5f))
        // 越界不应抛异常
        assertEquals(false, PetHitMask.isOpaque(2f, -1f))
    }

    @Test
    fun `没有掩码时返回 null 以退化为整框可点`() {
        PetHitMask.clear()
        assertNull(PetHitMask.isOpaque(0.5f, 0.5f))
    }

    @Test
    fun `真实 ImageBitmap 构建掩码并按 alpha 命中`() {
        val bitmap = ImageBitmap(16, 16)
        val canvas = Canvas(bitmap)
        canvas.drawRect(0f, 0f, 8f, 16f, Paint().apply { color = Color.Red })
        PetHitMask.buildFromBitmap(bitmap)
        // 左半边不透明、右半边全透明
        assertEquals(true, PetHitMask.isOpaque(0.2f, 0.5f))
        assertEquals(false, PetHitMask.isOpaque(0.8f, 0.5f))
    }

    @Test
    fun `零尺寸贴图不建立掩码`() {
        PetHitMask.buildGrid(0, 0) { _, _ -> 1f }
        assertTrue(PetHitMask.isOpaque(0.5f, 0.5f) == null)
    }
}
