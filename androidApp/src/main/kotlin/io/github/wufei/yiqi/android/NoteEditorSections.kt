package io.github.wufei.yiqi.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.db.Attachments
import io.github.wufei.yiqi.db.Lists
import io.github.wufei.yiqi.notes.Markdown
import java.io.File

private const val EDITOR_RECORDINGS_PER_PAGE = 3

/** Markdown 快捷工具条：一键切换编辑/预览，并提供常用清单与基础格式快捷插入。 */
@Composable
internal fun MarkdownQuickBar(
    reading: Boolean,
    onSetReading: (Boolean) -> Unit,
    onInsertSnippet: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(bottom = 8.dp),
    ) {
        QuickFormatPill(
            label = if (reading) "编辑" else "预览/勾选",
            highlighted = reading,
            onClick = { onSetReading(!reading) },
        )
        if (!reading) {
            QuickFormatPill("☐ 清单") { onInsertSnippet("- [ ] ") }
            QuickFormatPill("# 标题") { onInsertSnippet("## ") }
            QuickFormatPill("B 加粗") { onInsertSnippet("**文字**") }
            QuickFormatPill("• 列表") { onInsertSnippet("- ") }
            QuickFormatPill("`代码`") { onInsertSnippet("`代码`") }
        }
    }
}

@Composable
private fun QuickFormatPill(
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (highlighted) colors.primaryContainer else colors.surfaceVariant.copy(alpha = 0.65f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            color = if (highlighted) colors.onPrimaryContainer else colors.onSurfaceVariant,
        )
    }
}

/** 常驻的 Markdown 阅读/编辑切换胶囊：一眼可见，无需展开「格式与更多操作」。 */
@Composable
internal fun MarkdownReadingPill(reading: Boolean, onClick: () -> Unit) {
    QuickFormatPill(
        label = if (reading) "编辑" else "阅读",
        highlighted = reading,
        onClick = onClick,
    )
}

/** 录音进行中的计时横条。 */
@Composable
internal fun NoteRecordingBanner(recording: Boolean, recordStart: Long) {
    var elapsedSec by remember { mutableStateOf(0L) }
    LaunchedEffect(recordStart, recording) {
        while (recording) {
            elapsedSec = ((System.currentTimeMillis() - recordStart) / 1000).coerceAtLeast(0L)
            kotlinx.coroutines.delay(250)
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 10.dp).fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.error, CircleShape))
        Text(
            "正在录音  %d:%02d".format(elapsedSec / 60, elapsedSec % 60),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.weight(1f),
        )
        Text(
            "点击「停止录音」保存",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
        )
    }
}

/** 记事附件展示区：图片缩略图、视频海报、分页录音与普通文件行。 */
@Composable
internal fun NoteAttachmentsSection(
    mediaDir: File,
    imageFiles: List<File>,
    savedVideos: List<Attachments>,
    stagedVideos: List<StagedFile>,
    recordings: List<Pair<File, Long>>,
    displayedRecordingPage: Int,
    lastRecordingPage: Int,
    otherSaved: List<Attachments>,
    otherStaged: List<StagedFile>,
    playback: AudioPlayback,
    onOpenImage: (Int) -> Unit,
    onOpenVideo: (File) -> Unit,
    onRequestDeleteRecording: (Int) -> Unit,
    onChangeRecordingPage: (Int) -> Unit,
    onOpenSavedAttachment: (Attachments) -> Unit,
    onDeleteSavedAttachment: (Attachments) -> Unit,
    onDeleteStagedAttachment: (StagedFile) -> Unit,
) {
    NoteImageThumbnails(imageFiles, onOpen = onOpenImage, modifier = Modifier.padding(top = 8.dp))
    savedVideos.forEach { a ->
        val file = File(mediaDir, a.path)
        NoteVideoPoster(
            file, 1,
            onPlay = { onOpenVideo(file) },
            modifier = Modifier.padding(top = 8.dp),
        )
    }
    stagedVideos.forEach { s ->
        val file = File(mediaDir, s.name)
        NoteVideoPoster(
            file, 1,
            onPlay = { onOpenVideo(file) },
            modifier = Modifier.padding(top = 8.dp),
        )
    }
    if (recordings.isNotEmpty()) {
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val first = displayedRecordingPage * EDITOR_RECORDINGS_PER_PAGE
            recordings.drop(first).take(EDITOR_RECORDINGS_PER_PAGE).forEachIndexed { offset, (file, duration) ->
                AudioPlaybackRow(file, duration, playback) {
                    IconButton(
                        onClick = { onRequestDeleteRecording(first + offset) },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(Icons.Filled.Delete, "删除录音", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (lastRecordingPage > 0) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { onChangeRecordingPage(displayedRecordingPage - 1) },
                        enabled = displayedRecordingPage > 0,
                    ) { Text("上一组") }
                    Text(
                        "${displayedRecordingPage + 1} / ${lastRecordingPage + 1}",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    TextButton(
                        onClick = { onChangeRecordingPage(displayedRecordingPage + 1) },
                        enabled = displayedRecordingPage < lastRecordingPage,
                    ) { Text("下一组") }
                }
            }
        }
    }
    otherSaved.forEach { a ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 6.dp).fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                .padding(start = 12.dp, end = 4.dp),
        ) {
            Icon(
                if (a.mime.startsWith("video/")) Icons.Filled.PlayArrow else IcFile,
                null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            Text(a.path, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            TextButton(onClick = {
                if (a.mime.startsWith("video/")) onOpenVideo(File(mediaDir, a.path))
                else onOpenSavedAttachment(a)
            }) { Text("查看") }
            TextButton(onClick = { onDeleteSavedAttachment(a) }) { Text("删除", color = MaterialTheme.colorScheme.error) }
        }
    }
    otherStaged.forEach { s ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 6.dp).fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                .padding(start = 12.dp, end = 4.dp),
        ) {
            Icon(
                if (s.mime.startsWith("video/")) Icons.Filled.PlayArrow else IcFile,
                null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            Text(s.name, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (s.mime.startsWith("video/")) {
                TextButton(onClick = { onOpenVideo(File(mediaDir, s.name)) }) { Text("查看") }
            }
            TextButton(onClick = { onDeleteStagedAttachment(s) }) { Text("删除", color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** 记事清单选择弹窗。 */
@Composable
internal fun NoteListPickerDialog(
    noteLists: List<Lists>,
    selectedId: Long?,
    dark: Boolean,
    unfiledOptionId: Long? = null,
    unfiledOptionLabel: String = "无清单（仅全部记事）",
    onSelect: (Long) -> Unit,
    onCreateNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("清单") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (unfiledOptionId != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .clickable { onSelect(unfiledOptionId) }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                    ) {
                        RadioButton(selectedId == unfiledOptionId, onClick = { onSelect(unfiledOptionId) })
                        Spacer(Modifier.width(4.dp))
                        Icon(IcNote, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            unfiledOptionLabel, fontSize = 15.sp, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                    }
                }
                noteLists.forEach { l ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .clickable { onSelect(l._id) }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                    ) {
                        RadioButton(selectedId == l._id, onClick = { onSelect(l._id) })
                        Spacer(Modifier.width(4.dp))
                        Icon(listIcon(l.icon), null, Modifier.size(18.dp), tint = Pal.paint(Color(l.color.toInt()), dark))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            l.name, fontSize = 15.sp, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onCreateNew) { Text("+ 新建清单") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 为上传文件在媒体目录内生成不重名的文件名。 */
internal fun uniqueMediaName(dir: File, name: String): String {
    if (!File(dir, name).exists()) return name
    val dot = name.lastIndexOf('.')
    val base = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    var i = 1
    while (true) {
        val candidate = "$base ($i)$ext"
        if (!File(dir, candidate).exists()) return candidate
        i++
    }
}

/** 记事卡片上的清单勾选进度小胶囊（仅含 Markdown 待办清单时展示）。 */
@Composable
internal fun NoteChecklistBadge(body: String, bodyFormat: String) {
    if (bodyFormat != Markdown.FORMAT) return
    val (done, total) = remember(body) { Markdown.checklistStats(body) }
    if (total <= 0) return
    val allDone = done == total
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(50))
            .background(if (allDone) colors.primaryContainer.copy(alpha = 0.7f) else colors.surfaceVariant.copy(alpha = 0.75f))
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(
            "清单 $done/$total",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (allDone) colors.onPrimaryContainer else colors.onSurfaceVariant,
        )
    }
}
