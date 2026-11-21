package io.github.wufei.yiqi.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** A native, selectable Markdown reader. Attachments are resolved by the hosting platform. */
@Composable
fun MarkdownBody(
    source: String,
    onToggleChecklist: ((lineIndex: Int) -> Unit)? = null,
    attachment: @Composable (String) -> Unit,
) {
    val blocks = remember(source) { Markdown.blocks(source) }
    val clipboard = LocalClipboardManager.current

    SelectionContainer {
        Column(modifier = Modifier.fillMaxWidth()) {
            blocks.forEachIndexed { idx, block ->
                val prevKind = blocks.getOrNull(idx - 1)?.kind
                val topGap = when {
                    idx == 0 -> 0.dp
                    block.kind == "list" && prevKind == "list" -> 4.dp
                    block.kind == "heading" -> 14.dp
                    else -> 10.dp
                }
                if (topGap > 0.dp) Spacer(Modifier.height(topGap))

                when (block.kind) {
                    "rule" -> HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                    )
                    "image" -> {
                        DisableSelection {
                            val path = Markdown.attachmentPath(block.text)
                            if (path != null) attachment(path)
                            else Text("图片 · ${block.text}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    "code" -> CodeBlockView(
                        language = block.meta,
                        code = block.text,
                        onCopy = { clipboard.setText(AnnotatedString(block.text)) },
                    )
                    "quote" -> QuoteBlockView(block.text)
                    "table" -> TableBlockView(block.rows)
                    "list" -> ListBlockView(
                        block = block,
                        onToggleChecklist = onToggleChecklist,
                    )
                    else -> {
                        Text(
                            markdownInline(block.text),
                            style = when {
                                block.kind == "heading" && block.level == 1 -> MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
                                block.kind == "heading" && block.level == 2 -> MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
                                block.kind == "heading" -> MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                                else -> MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp)
                            },
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeBlockView(
    language: String,
    code: String,
    onCopy: () -> Unit,
) {
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(12.dp)),
    ) {
        DisableSelection {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f))
                    .padding(start = 12.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
            ) {
                Text(
                    language.ifBlank { "code" },
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        onCopy()
                        copied = true
                    },
                ) {
                    Text(
                        if (copied) "已复制 ✓" else "复制代码",
                        fontSize = 12.sp,
                        color = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Box(
            Modifier.fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(12.dp),
        ) {
            Text(
                code,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurface,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun QuoteBlockView(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp, topStart = 4.dp, bottomStart = 4.dp))
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)),
    ) {
        Box(
            Modifier.width(3.5.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)),
        )
        Text(
            markdownInline(text),
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun ListBlockView(
    block: Markdown.Block,
    onToggleChecklist: ((Int) -> Unit)?,
) {
    val indentDp = (block.level * 18).dp
    val isChecked = block.checked
    if (isChecked != null) {
        val labelText = block.text.removePrefix("☐ ").removePrefix("☑ ")
        Row(
            verticalAlignment = Alignment.Top,
            modifier = Modifier.fillMaxWidth().padding(start = indentDp),
        ) {
            DisableSelection {
                val boxColor = if (isChecked) MaterialTheme.colorScheme.primary else Color.Transparent
                val borderColor = if (isChecked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                val clickableMod = if (onToggleChecklist != null && block.lineIndex >= 0) {
                    Modifier.clickable { onToggleChecklist(block.lineIndex) }
                } else {
                    Modifier
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .padding(top = 3.dp, end = 8.dp)
                        .size(17.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(boxColor)
                        .border(1.5.dp, borderColor, RoundedCornerShape(4.dp))
                        .then(clickableMod),
                ) {
                    if (isChecked) {
                        Text("✓", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                    }
                }
            }
            Text(
                markdownInline(labelText),
                style = MaterialTheme.typography.bodyMedium.copy(
                    lineHeight = 22.sp,
                    textDecoration = if (isChecked) TextDecoration.LineThrough else null,
                ),
                color = if (isChecked) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
    } else {
        Text(
            markdownInline(block.text),
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth().padding(start = indentDp),
        )
    }
}

@Composable
private fun TableBlockView(rows: List<List<String>>) {
    if (rows.isEmpty()) return
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    val headerBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    val stripeBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
    Box(
        Modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
    ) {
        Column(
            Modifier.clip(RoundedCornerShape(10.dp))
                .border(1.dp, borderColor, RoundedCornerShape(10.dp)),
        ) {
            rows.forEachIndexed { rowIdx, cells ->
                val isHeader = rowIdx == 0
                val rowBg = when {
                    isHeader -> headerBg
                    rowIdx % 2 == 0 -> stripeBg
                    else -> Color.Transparent
                }
                if (rowIdx > 0) {
                    HorizontalDivider(color = borderColor)
                }
                Row(
                    modifier = Modifier.background(rowBg).height(IntrinsicSize.Min),
                ) {
                    cells.forEachIndexed { colIdx, cell ->
                        if (colIdx > 0) {
                            Box(Modifier.width(1.dp).fillMaxHeight().background(borderColor))
                        }
                        Box(
                            Modifier.widthIn(min = 96.dp, max = 260.dp)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            Text(
                                markdownInline(cell),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    fontWeight = if (isHeader) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun markdownInline(source: String): AnnotatedString {
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
    return remember(source, linkColor, codeBg) {
        val nodes = Markdown.parseInline(source)
        buildAnnotatedString {
            fun appendNodes(list: List<Markdown.InlineNode>) {
                for (node in list) {
                    when (node) {
                        is Markdown.InlineNode.Text -> append(node.text)
                        is Markdown.InlineNode.Code -> withStyle(
                            SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg),
                        ) { append(node.text) }
                        is Markdown.InlineNode.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            appendNodes(node.children)
                        }
                        is Markdown.InlineNode.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            appendNodes(node.children)
                        }
                        is Markdown.InlineNode.Strike -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                            appendNodes(node.children)
                        }
                        is Markdown.InlineNode.Link -> {
                            val target = node.url
                            if (target.startsWith("https://", true) || target.startsWith("http://", true) || target.startsWith("mailto:", true)) {
                                withLink(LinkAnnotation.Url(target, TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)))) {
                                    append(node.label)
                                }
                            } else {
                                append(node.label)
                            }
                        }
                    }
                }
            }
            appendNodes(nodes)
        }
    }
}
