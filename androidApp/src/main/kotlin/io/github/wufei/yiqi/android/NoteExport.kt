package io.github.wufei.yiqi.android

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.github.wufei.yiqi.notes.NoteUtils
import java.io.File

/** 记事导出为 `.md`：支持系统分享或保存到系统「下载（Downloads）」目录，正文保留 `media/...` 相对引用。 */
@Composable
internal fun NoteExportDialog(
    title: String,
    body: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val fileName = NoteUtils.sanitizeExportFileName(title)
    // API 26-28 直写公共 Downloads 需要运行时存储权限；拒绝时明确提示而不是让写入静默失败
    val storagePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            saveNoteMarkdownToDownloads(context, title, body)
        } else {
            Toast.makeText(context, "未授予存储权限，无法保存到下载目录", Toast.LENGTH_SHORT).show()
        }
        onDismiss()
    }
    fun saveToDownloads() {
        val legacyGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || legacyGranted) {
            saveNoteMarkdownToDownloads(context, title, body)
            onDismiss()
        } else {
            // 等权限回调后再关闭弹窗，避免用户还没授权弹窗就消失
            storagePermissionLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导出 Markdown") },
        text = {
            Column {
                Text(
                    "文件名：$fileName（含标题与正文，保留 media/... 引用）",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            onDismiss()
                            shareNoteMarkdown(context, title, body)
                        }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                ) {
                    Icon(Icons.Filled.Share, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text("系统分享 .md 文件", fontSize = 15.sp)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            saveToDownloads()
                        }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                ) {
                    Icon(IcFile, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text("保存到下载目录 (Downloads)", fontSize = 15.sp)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

internal fun shareNoteMarkdown(context: Context, title: String, body: String) {
    runCatching {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val fileName = NoteUtils.sanitizeExportFileName(title)
        val outFile = File(exportDir, fileName)
        outFile.writeText(NoteUtils.buildMarkdownExportContent(title, body), Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "io.github.wufei.yiqi.fileprovider", outFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title.ifBlank { "记事" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "导出 Markdown"))
    }.onFailure { err ->
        Toast.makeText(context, "导出失败：${err.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
    }
}

internal fun saveNoteMarkdownToDownloads(context: Context, title: String, body: String) {
    val fileName = NoteUtils.sanitizeExportFileName(title)
    val content = NoteUtils.buildMarkdownExportContent(title, body)
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "text/markdown")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("无法创建下载文件")
            resolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
            } ?: error("无法写入文件内容")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
            File(dir, fileName).writeText(content, Charsets.UTF_8)
        }
        Toast.makeText(context, "已保存到下载目录：$fileName", Toast.LENGTH_SHORT).show()
    }.onFailure { err ->
        Toast.makeText(context, "保存失败：${err.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
    }
}
