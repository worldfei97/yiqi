package io.github.wufei.yiqi.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged

/**
 * 全局文本输入焦点计数：所有输入框通过 [trackTextFocus] 注册焦点状态，
 * 窗口级裸 `?` 快捷键据此判断是否让路给文本输入（Ctrl + / 仍可随时呼出速查面板）。
 */
object DesktopTextFocusTracker {
    private var focusedCount = 0
    val isTextInputFocused: Boolean get() = focusedCount > 0

    internal fun onFocus() { focusedCount++ }
    internal fun onBlur() { if (focusedCount > 0) focusedCount-- }
    internal fun reset() { focusedCount = 0 }
}

/** 将输入框焦点登记到 [DesktopTextFocusTracker]；焦点离开或组件销毁时自动注销。 */
fun Modifier.trackTextFocus(): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            if (focused) DesktopTextFocusTracker.onBlur()
            focused = false
        }
    }
    this.onFocusChanged { state ->
        if (state.isFocused != focused) {
            focused = state.isFocused
            if (focused) DesktopTextFocusTracker.onFocus() else DesktopTextFocusTracker.onBlur()
        }
    }
}
