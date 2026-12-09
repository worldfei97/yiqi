package io.github.wufei.yiqi.desktop

/**
 * 桌宠指针几何的纯函数部分。
 *
 * 与 Compose / Win32 解耦，全部使用 AWT 用户空间（= Compose dp）单位，
 * 这样可以在 JVM 单测里直接验证边界，不必起窗口。
 */
object PetPointerMath {

    /**
     * 光标相对桌宠中心的归一化视线方向。
     *
     * @param radius 视线满偏半径：光标离中心超过这个距离后方向被钳制到 ±1，
     *               避免远处鼠标让角色一直扭到最大角度。
     */
    fun normalizedLook(
        cursorX: Double,
        cursorY: Double,
        centerX: Double,
        centerY: Double,
        radius: Double,
    ): Pair<Float, Float> {
        if (radius <= 1e-3) return 0f to 0f
        val nx = ((cursorX - centerX) / radius).coerceIn(-1.0, 1.0).toFloat()
        val ny = ((cursorY - centerY) / radius).coerceIn(-1.0, 1.0).toFloat()
        return nx to ny
    }

    /**
     * 窗口内坐标 → 立绘贴图的归一化 uv；落在立绘方框外返回 null。
     *
     * 方框布局与 `DesktopPetWindow` 保持一致：底部居中、底部留
     * [bottomPadding]、边长 [spriteSize]。
     */
    fun spriteUv(
        localX: Int,
        localY: Int,
        winW: Int,
        winH: Int,
        spriteSize: Float,
        bottomPadding: Float,
    ): Pair<Float, Float>? {
        if (spriteSize <= 0f || winW <= 0 || winH <= 0) return null
        val left = (winW - spriteSize) / 2f
        val bottom = winH - bottomPadding
        val top = bottom - spriteSize
        if (localX < left || localX > left + spriteSize) return null
        if (localY < top || localY > bottom) return null
        return ((localX - left) / spriteSize) to ((localY - top) / spriteSize)
    }
}
