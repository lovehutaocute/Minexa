package com.mineserve.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.vm.GuidedSetupLogic

/**
 * 将带 Minecraft 颜色码（§ / &）的 MOTD 渲染为富文本 AnnotatedString。
 */
@Composable
fun rememberMinecraftMotdAnnotated(
    raw: String,
    defaultColor: Color = Color(0xFFD0D5DD)
): AnnotatedString = remember(raw, defaultColor) {
    val segments = GuidedSetupLogic.parseMinecraftMotd(raw)
    buildAnnotatedString {
        if (segments.isEmpty()) {
            withStyle(SpanStyle(color = defaultColor)) { append("A Minecraft Server") }
            return@buildAnnotatedString
        }
        segments.forEach { seg ->
            val col = seg.colorRgb?.let { Color(0xFF000000L or it.toLong()) } ?: defaultColor
            val dec = when {
                seg.underline && seg.strikethrough -> TextDecoration.combine(
                    listOf(TextDecoration.Underline, TextDecoration.LineThrough)
                )
                seg.underline -> TextDecoration.Underline
                seg.strikethrough -> TextDecoration.LineThrough
                else -> TextDecoration.None
            }
            withStyle(
                SpanStyle(
                    color = col,
                    fontWeight = if (seg.bold) FontWeight.Bold else FontWeight.Normal,
                    fontStyle = if (seg.italic) FontStyle.Italic else FontStyle.Normal,
                    textDecoration = dec
                )
            ) {
                append(seg.text)
            }
        }
    }
}

@Composable
fun MinecraftMotdText(
    raw: String,
    fontSize: TextUnit = 13.sp,
    maxLines: Int = 2,
    defaultColor: Color = Color(0xFFD0D5DD),
    modifier: Modifier = Modifier
) {
    val annotated = rememberMinecraftMotdAnnotated(raw = raw, defaultColor = defaultColor)
    Text(
        text = annotated,
        fontSize = fontSize,
        lineHeight = (fontSize.value + 4f).sp,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

/**
 * 仿 Minecraft 客户端多人游戏服务器列表样式的预览卡片。
 */
@Composable
fun McServerListPreviewCard(
    serverName: String,
    motd: String,
    maxPlayers: Int,
    coreLabel: String,
    modifier: Modifier = Modifier
) {
    val plateShape = RoundedCornerShape(16.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(plateShape)
            .background(
                Brush.horizontalGradient(
                    listOf(Color(0xFF181C24), Color(0xFF1F2633))
                )
            )
            .border(1.dp, Color(0xFF343E52), plateShape)
            .padding(14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            // 仿 64×64 服务器图标方块
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF3B82F6), Color(0xFF10B981))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Dns,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = serverName.ifBlank { "我的 Minecraft 服务器" },
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "0/$maxPlayers",
                        color = Color(0xFF9AA4B2),
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Outlined.SignalCellularAlt,
                        contentDescription = null,
                        tint = Mint,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Spacer(Modifier.height(4.dp))
                MinecraftMotdText(
                    raw = motd,
                    fontSize = 12.5.sp,
                    maxLines = 2
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = coreLabel,
                    color = Color(0xFF7D899C),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private data class MotdColorChip(val code: String, val label: String, val swatch: Color?)

private val MOTD_CHIPS = listOf(
    MotdColorChip("§a", "亮绿", Color(0xFF55FF55)),
    MotdColorChip("§b", "青蓝", Color(0xFF55FFFF)),
    MotdColorChip("§e", "明黄", Color(0xFFFFFF55)),
    MotdColorChip("§6", "金色", Color(0xFFFFAA00)),
    MotdColorChip("§c", "亮红", Color(0xFFFF5555)),
    MotdColorChip("§d", "粉紫", Color(0xFFFF55FF)),
    MotdColorChip("§f", "纯白", Color(0xFFFFFFFF)),
    MotdColorChip("§l", "粗体", null),
    MotdColorChip("§r", "重置", null)
)

/** 一键插入常用 Minecraft 颜色与格式码的工具条 */
@Composable
fun MotdQuickColorBar(
    onInsertCode: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MOTD_CHIPS.forEach { chip ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                    .border(0.8.dp, Line, RoundedCornerShape(8.dp))
                    .clickable { onInsertCode(chip.code) }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (chip.swatch != null) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(chip.swatch)
                            .border(0.6.dp, Color.Black.copy(alpha = 0.25f), CircleShape)
                    )
                }
                Text(
                    text = chip.label,
                    fontSize = 11.sp,
                    color = if (chip.swatch == null) Indigo else Muted,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}
