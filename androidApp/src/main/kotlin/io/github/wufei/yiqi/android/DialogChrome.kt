package io.github.wufei.yiqi.android

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/**
 * 全屏 Dialog 的系统栏适配：透明状态栏/导航条 + 与页面背景相匹配的图标深浅色。
 * 配合 `DialogProperties(decorFitsSystemWindows = false)` 使用，消除状态栏和手势条下方的灰黑遮罩带。
 *
 * @param darkBackground 弹窗背景是否为深色/纯黑（图片、视频查看器恒为 true）
 */
@Composable
internal fun DialogSystemBars(darkBackground: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !darkBackground
            isAppearanceLightNavigationBars = !darkBackground
        }
    }
}
