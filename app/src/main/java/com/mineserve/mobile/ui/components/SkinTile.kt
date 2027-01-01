package com.mineserve.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape

/**
 * 兼容垫片：旧版 21 槽位组件贴图与九宫格绘制已随主题引擎 v2 重构移除。
 * 保留极简零开销透传函数，避免大量业务页面产生无意义改动。
 */
@Composable
fun Modifier.skinSurface(
    slot: String,
    fallback: Color,
    shape: Shape,
    tint: Color? = null
): Modifier = background(fallback, shape)

@Composable
fun Modifier.skinTileOverlay(
    slot: String,
    shape: Shape,
    tint: Color? = null
): Modifier = this

@Composable
fun hasSkinTile(slot: String): Boolean = false
