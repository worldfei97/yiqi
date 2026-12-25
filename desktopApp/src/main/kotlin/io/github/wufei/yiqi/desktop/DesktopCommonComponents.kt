package io.github.wufei.yiqi.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 固定尺寸工具栏图标按钮：悬停仅变化底色，不产生尺寸跳动。 */
@Composable
fun DesktopToolbarIconButton(
    tooltip: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    contentDescription: String = tooltip,
    shortcut: String? = null,
    dark: Boolean = MaterialTheme.colorScheme.background.red < 0.3f,
    active: Boolean = false,
    badgeCount: Int = 0,
    tint: Color = if (active) Pal.selectedTextColor(dark) else MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val bg = when {
        pressed -> Pal.pressedSurfaceBg(dark)
        active -> Pal.selectedBgColor(dark)
        hovered -> Pal.hoverSurfaceBg(dark)
        else -> Color.Transparent
    }
    DesktopTooltip(tooltip, shortcut) {
        Box(
            modifier = modifier
                .size(34.dp)
                .clip(RoundedCornerShape(DesignTokens.button))
                .background(bg)
                .hoverable(interaction)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription, Modifier.size(18.dp), tint = tint)
            if (badgeCount > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd)
                        .padding(top = 3.dp, end = 3.dp)
                        .size(if (badgeCount > 9) 14.dp else 13.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (badgeCount > 9) "9+" else badgeCount.toString(),
                        fontSize = 9.sp,
                        lineHeight = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
    }
}

/** 无重边框轻量工具栏按钮（筛选、视图、关联记事等）。 */
@Composable
fun DesktopSubtleButton(
    label: String,
    dark: Boolean,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    active: Boolean = false,
    badgeCount: Int = 0,
    contentColor: Color? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val bg = when {
        pressed -> Pal.pressedSurfaceBg(dark)
        active -> Pal.selectedBgColor(dark)
        hovered -> Pal.hoverSurfaceBg(dark)
        else -> Color.Transparent
    }
    val fg = contentColor ?: if (active) Pal.selectedTextColor(dark) else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(DesignTokens.button))
            .background(bg)
            .then(
                if (focused) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(DesignTokens.button))
                else Modifier,
            )
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp),
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(16.dp), tint = fg)
        }
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        if (badgeCount > 0) {
            Box(
                Modifier.clip(RoundedCornerShape(Pal.radiusCapsule))
                    .background(
                        if (active) MaterialTheme.colorScheme.primary
                        else Pal.subtleSurfaceBg(dark),
                    )
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    badgeCount.toString(),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** 可单独关闭的已选筛选条件标签。 */
@Composable
fun DesktopRemovableFilterChip(
    label: String,
    dark: Boolean,
    onRemove: () -> Unit,
) {
    val closeInteraction = remember { MutableInteractionSource() }
    val closeHovered by closeInteraction.collectIsHoveredAsState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .height(26.dp)
            .clip(RoundedCornerShape(DesignTokens.chip))
            .background(Pal.selectedBgColor(dark))
            .padding(start = 8.dp, end = 4.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = Pal.selectedTextColor(dark),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 150.dp),
        )
        Box(
            Modifier.size(18.dp)
                .clip(CircleShape)
                .background(if (closeHovered) Pal.selectedTextColor(dark).copy(alpha = 0.14f) else Color.Transparent)
                .hoverable(closeInteraction)
                .clickable(interactionSource = closeInteraction, indication = null, onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.Close,
                "移除筛选 $label",
                Modifier.size(12.dp),
                tint = Pal.selectedTextColor(dark),
            )
        }
    }
}

/** 轻量分组头（13.5sp SemiBold，可选计数、折叠箭头和尾随控件）。 */
@Composable
fun DesktopSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    count: Int? = null,
    collapsed: Boolean? = null,
    accentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onToggle: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val rowMod = if (onToggle != null) {
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(DesignTokens.listRowRadius))
            .clickable(onClick = onToggle)
            .padding(horizontal = 4.dp, vertical = 5.dp)
    } else {
        modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 5.dp)
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = rowMod) {
        if (collapsed != null) {
            Icon(
                if (collapsed) Icons.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown,
                if (collapsed) "展开$title" else "收起$title",
                Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.outline,
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            title,
            fontSize = DesignTokens.groupTitle,
            fontWeight = FontWeight.SemiBold,
            color = accentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (count != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                count.toString(),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                softWrap = false,
            )
        }
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

/** 轻量帮助问号图标（承载原常驻教学提示）。 */
@Composable
fun DesktopHelpTooltipIcon(
    helpText: String,
    dark: Boolean = MaterialTheme.colorScheme.background.red < 0.3f,
) {
    DesktopToolbarIconButton(
        tooltip = helpText,
        icon = Icons.Filled.Info,
        contentDescription = "使用提示",
        dark = dark,
        tint = MaterialTheme.colorScheme.outline,
        onClick = {},
    )
}

/** 底部悬浮反馈层（承载撤销横幅或短暂状态提示，避免挤压上方主列表导致布局跳动）。 */
@Composable
fun DesktopFloatingFeedbackHost(
    undoBanner: DesktopUndoBanner?,
    statusNotice: String,
    dark: Boolean,
    onDismissUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (undoBanner == null && statusNotice.isBlank()) return
    androidx.compose.foundation.layout.Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (statusNotice.isNotBlank()) {
            Surface(
                modifier = Modifier.widthIn(max = 520.dp),
                shape = RoundedCornerShape(DesignTokens.card),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 6.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
            ) {
                Text(
                    statusNotice,
                    fontSize = 12.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }
        if (undoBanner != null) {
            UndoNoticeBanner(
                banner = undoBanner,
                dark = dark,
                onDismiss = onDismissUndo,
                modifier = Modifier.widthIn(max = 560.dp),
            )
        }
    }
}

/** 紧凑属性选择触发器（用于待办编辑器两列/单列响应式属性区）。 */
@Composable
fun DesktopPropertyTrigger(
    label: String,
    value: String,
    dark: Boolean,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    leadingDotColor: Color? = null,
    valueColor: Color? = null,
    highlighted: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val bg = when {
        !enabled -> Pal.subtleSurfaceBg(dark).copy(alpha = 0.5f)
        pressed -> Pal.pressedSurfaceBg(dark)
        hovered -> Pal.hoverSurfaceBg(dark)
        else -> Pal.subtleSurfaceBg(dark)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(DesignTokens.button))
            .background(bg)
            .then(
                if (highlighted) Modifier.border(1.5.dp, Pal.priorityColor(3L, dark), RoundedCornerShape(DesignTokens.button))
                else Modifier,
            )
            .hoverable(interaction, enabled = enabled)
            .clickable(enabled = enabled, interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.outline,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(8.dp))
        if (leadingDotColor != null) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(leadingDotColor))
            Spacer(Modifier.width(5.dp))
        } else if (icon != null) {
            Icon(icon, null, Modifier.size(14.dp), tint = valueColor ?: MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(4.dp))
        }
        Text(
            value,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = valueColor ?: MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}
