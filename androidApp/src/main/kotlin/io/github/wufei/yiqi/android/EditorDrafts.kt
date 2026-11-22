package io.github.wufei.yiqi.android

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** 编辑器私有草稿与正式数据分开保存，重新打开同一条目时恢复。 */
internal class EditorDraft(context: Context, private val key: String) {
    private val prefs = context.getSharedPreferences("editor_drafts", Context.MODE_PRIVATE)
    val restored: JSONObject? = prefs.getString(key, null)?.let { raw ->
        runCatching { JSONObject(raw) }.getOrNull()
    }
    private var lastValue = prefs.getString(key, null)
    private var finished = false

    fun write(value: JSONObject?) {
        if (finished) return
        val text = value?.toString()
        if (text == lastValue) return
        lastValue = text
        val editor = prefs.edit()
        if (text == null) editor.remove(key) else editor.putString(key, text)
        editor.apply()
    }

    fun clear() {
        prefs.edit().remove(key).apply()
        finished = true
    }
}

internal fun JSONObject.nullableLong(name: String): Long? =
    if (isNull(name)) null else getLong(name)

@Composable
internal fun DraftExitDialog(onKeep: () -> Unit, onDiscard: () -> Unit, onContinue: () -> Unit) {
    AlertDialog(
        onDismissRequest = onContinue,
        title = { Text("保留这次编辑？") },
        text = { Text("保留草稿后，下次打开会恢复本次内容。") },
        confirmButton = { TextButton(onClick = onKeep) { Text("保留草稿") } },
        dismissButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onContinue) { Text("继续编辑") }
                TextButton(onClick = onDiscard) {
                    Text("放弃修改", color = MaterialTheme.colorScheme.error)
                }
            }
        },
    )
}

@Composable
internal fun EditorSection(label: String, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
            .clickable(onClick = onToggle).padding(vertical = 8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Icon(
            if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
