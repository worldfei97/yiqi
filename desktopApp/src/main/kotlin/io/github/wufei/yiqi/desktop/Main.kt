package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.wufei.yiqi.core.QuickAdd
import kotlinx.datetime.TimeZone

/**
 * 阶段 A 的验证窗：空窗口 + 输入框，用于 Windows 实机验证中文 IME（微软拼音/搜狗），
 * 同时走一遍 shared 的 QuickAdd 解析链路。
 */
fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "意栖 · 阶段 A 验证窗",
        state = rememberWindowState(width = 640.dp, height = 420.dp),
    ) {
        MaterialTheme {
            QuickAddPanel()
        }
    }
}

@Composable
private fun QuickAddPanel() {
    var input by remember { mutableStateOf("") }
    val parsed = remember(input) {
        QuickAdd.parse(input, System.currentTimeMillis(), TimeZone.currentSystemDefault())
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("想法有落脚处", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            placeholder = { Text("例如：明天下午3点 项目会议 !2") },
            singleLine = true,
        )
        if (input.isNotBlank()) {
            Info("标题", parsed.title)
            Info("时间", if (parsed.due == 0L) "（未识别）" else parsed.summary)
        }
    }
}

@Composable
private fun Info(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
