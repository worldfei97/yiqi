package io.github.wufei.yiqi.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.wufei.yiqi.core.QuickAdd
import kotlinx.datetime.TimeZone

/** 阶段 A 的最小可跑界面：一个输入框 + 解析预览，验证 shared 逻辑在 Android 上可用。 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                QuickAddPreview()
            }
        }
    }
}

@Composable
private fun QuickAddPreview() {
    var input by remember { mutableStateOf("") }
    val parsed = remember(input) {
        QuickAdd.parse(input, System.currentTimeMillis(), TimeZone.currentSystemDefault())
    }
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("想法有落脚处", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth(),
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
