package io.github.wufei.yiqi.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap

/**
 * 立绘 alpha 掩码。
 *
 * 把角色贴图降采样成 64 列布尔栅格，判断光标是否真的压在角色身上；
 * 透明像素不拦鼠标，是桌宠「不挡事」的关键。
 *
 * 栅格构建只做一次（换角色 / 重载帧时），命中判定是 O(1) 数组查表。
 */
object PetHitMask {

    private const val GRID_W = 64
    private const val ALPHA_THRESHOLD = 0.12f

    @Volatile
    private var grid: ByteArray? = null

    @Volatile
    private var gridH: Int = 0

    fun clear() {
        grid = null
        gridH = 0
    }

    fun buildFromBitmap(bitmap: ImageBitmap?) {
        if (bitmap == null || bitmap.width <= 0 || bitmap.height <= 0) {
            clear()
            return
        }
        val pixels = bitmap.toPixelMap()
        buildGrid(bitmap.width, bitmap.height) { x, y -> pixels[x, y].alpha }
    }

    /** 纯函数核心：便于用合成 alpha 源做单测。 */
    fun buildGrid(srcW: Int, srcH: Int, alphaAt: (Int, Int) -> Float) {
        if (srcW <= 0 || srcH <= 0) {
            clear()
            return
        }
        val gh = (GRID_W.toLong() * srcH / srcW).toInt().coerceIn(1, GRID_W * 4)
        val cells = ByteArray(GRID_W * gh)
        for (gy in 0 until gh) {
            val sy = (((gy + 0.5f) / gh) * srcH).toInt().coerceIn(0, srcH - 1)
            for (gx in 0 until GRID_W) {
                val sx = (((gx + 0.5f) / GRID_W) * srcW).toInt().coerceIn(0, srcW - 1)
                cells[gy * GRID_W + gx] = if (alphaAt(sx, sy) >= ALPHA_THRESHOLD) 1 else 0
            }
        }
        grid = cells
        gridH = gh
    }

    /**
     * @return true 命中角色，false 命中透明留白，null 表示没有掩码
     *         （此时调用方应退化为「整个立绘方框都可点」）。
     */
    fun isOpaque(u: Float, v: Float): Boolean? {
        val cells = grid ?: return null
        val gh = gridH
        if (gh <= 0) return null
        val gx = (u.coerceIn(0f, 0.9999f) * GRID_W).toInt()
        val gy = (v.coerceIn(0f, 0.9999f) * gh).toInt()
        return cells[gy * GRID_W + gx] != 0.toByte()
    }
}
