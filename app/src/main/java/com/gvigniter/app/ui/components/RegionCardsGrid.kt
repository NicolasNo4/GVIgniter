package com.gvigniter.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gvigniter.app.model.RegionCardState
import com.gvigniter.app.model.RegionCode
import com.gvigniter.app.ui.theme.LocalIgniterPalette
import com.gvigniter.app.ui.theme.TabularMonoStyle
import com.gvigniter.app.ui.theme.TabularSansStyle

@Composable
fun RegionCardsGrid(
    regionCards: Map<RegionCode, RegionCardState>,
    activeRegion: RegionCode?,
    ignitingRegion: RegionCode?,
    onCardClick: (RegionCode) -> Unit,
    onCardLongClick: (RegionCode) -> Unit,
    modifier: Modifier = Modifier
) {
    val rows = RegionCode.entries.chunked(2)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        rows.forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                pair.forEach { region ->
                    val state = regionCards[region] ?: RegionCardState(region)
                    RegionGlassCard(
                        state = state,
                        isSelected = activeRegion == region,
                        isIgniting = ignitingRegion == region,
                        onClick = { onCardClick(region) },
                        onLongClick = { onCardLongClick(region) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RegionGlassCard(
    state: RegionCardState,
    isSelected: Boolean,
    isIgniting: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIgniterPalette.current
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.955f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "cardPressScale"
    )

    val infinite = rememberInfiniteTransition(label = "cardFlowBorder")
    val borderAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing)
        ),
        label = "borderAngle"
    )

    val shape = RoundedCornerShape(22.dp)
    val accent = when {
        isIgniting -> palette.amberIgniting
        isSelected && state.directOnlyMode -> palette.glacierCyan
        isSelected -> palette.emeraldConnected
        else -> palette.primaryAccent
    }

    val bestLatency = state.bestLatencyMs
    val signalBars = state.activeNode?.signalBars ?: 0

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .drawBehind {
                if (isSelected || isIgniting) {
                    drawRoundRect(
                        color = accent.copy(alpha = 0.16f),
                        topLeft = Offset(-3.dp.toPx(), -3.dp.toPx()),
                        size = size.copy(
                            width = size.width + 6.dp.toPx(),
                            height = size.height + 6.dp.toPx()
                        ),
                        cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx())
                    )
                }
            }
            .clip(shape)
            .background(
                brush = Brush.radialGradient(
                    colors = listOf(
                        if (isSelected) accent.copy(alpha = 0.14f) else palette.cardInnerGlow,
                        if (isSelected) palette.cardGlassSelected else palette.cardGlass
                    ),
                    center = Offset(60f, 40f),
                    radius = 420f
                )
            )
            .border(
                width = 1.dp,
                brush = if (isSelected) {
                    Brush.linearGradient(
                        listOf(accent.copy(alpha = 0.78f), accent.copy(alpha = 0.22f))
                    )
                } else {
                    // 1dp specular metallic rim: top-left rgba(255,255,255,0.14) -> bottom-right rgba(255,255,255,0.03)
                    Brush.linearGradient(
                        colors = listOf(palette.borderHighlightTop, palette.borderHighlightBottom),
                        start = Offset.Zero,
                        end = Offset(420f, 320f)
                    )
                },
                shape = shape
            )
            .drawWithContent {
                drawContent()
                if (isIgniting) {
                    val strokePx = 2.dp.toPx()
                    val rad = Math.toRadians(borderAngle.toDouble())
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val radius = maxOf(size.width, size.height) * 0.75f
                    val sx = cx + (radius * kotlin.math.cos(rad)).toFloat()
                    val sy = cy + (radius * kotlin.math.sin(rad)).toFloat()
                    val ex = cx - (radius * kotlin.math.cos(rad)).toFloat()
                    val ey = cy - (radius * kotlin.math.sin(rad)).toFloat()
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                palette.amberIgniting,
                                palette.primaryAccent,
                                Color.Transparent,
                                palette.amberIgniting.copy(alpha = 0.35f)
                            ),
                            start = Offset(sx, sy),
                            end = Offset(ex, ey)
                        ),
                        cornerRadius = CornerRadius(22.dp.toPx(), 22.dp.toPx()),
                        style = Stroke(width = strokePx)
                    )
                }
            }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                }
            )
            .padding(horizontal = 15.dp, vertical = 14.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Top Row: Vector Flag + Mode / Status Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                RegionVectorFlag(region = state.region, sizeDp = 32.dp)

                if (state.isRefreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 1.8.dp,
                        color = palette.primaryAccent
                    )
                } else if (state.directOnlyMode) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(palette.glacierCyan.copy(alpha = 0.16f))
                            .border(0.7.dp, palette.glacierCyan.copy(alpha = 0.45f), RoundedCornerShape(50))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "仅直连",
                            color = palette.glacierCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                } else if (isSelected) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(palette.emeraldConnected.copy(alpha = 0.18f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "GV 已接管",
                            color = palette.emeraldConnected,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Middle Row: Wide-tracked EN Region Code + Semi-bold CN Name
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text(
                    text = state.region.cnName,
                    color = palette.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = state.region.code,
                    color = palette.textSecondary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 2.0.sp,
                    modifier = Modifier.padding(bottom = 1.5.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Bottom Row: Alive Node Count + 3-Bar Signal Indicator + Tabular ms Capsule
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${state.aliveCount} 可用",
                    style = TabularSansStyle,
                    color = if (state.aliveCount > 0) palette.textSecondary else palette.textMuted,
                    fontSize = 11.5.sp
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SignalQualityBars(bars = signalBars)

                    val latencyBg = when {
                        bestLatency <= 0 -> palette.trackBg
                        bestLatency < 280 -> palette.emeraldConnected.copy(alpha = 0.16f)
                        bestLatency < 650 -> palette.amberIgniting.copy(alpha = 0.16f)
                        else -> palette.coralError.copy(alpha = 0.16f)
                    }
                    val latencyFg = when {
                        bestLatency <= 0 -> palette.textMuted
                        bestLatency < 280 -> palette.emeraldConnected
                        bestLatency < 650 -> palette.amberIgniting
                        else -> palette.coralError
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(latencyBg)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (bestLatency > 0) "${bestLatency}ms" else "-- ms",
                            style = TabularMonoStyle,
                            color = latencyFg,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SignalQualityBars(bars: Int) {
    val palette = LocalIgniterPalette.current
    val activeColor = when (bars) {
        3 -> palette.emeraldConnected
        2 -> palette.amberIgniting
        1 -> palette.coralError
        else -> palette.textMuted.copy(alpha = 0.35f)
    }
    Canvas(modifier = Modifier.width(14.dp).height(11.dp)) {
        val barW = 2.8.dp.toPx()
        val gap = 2.2.dp.toPx()
        val heights = listOf(0.42f, 0.70f, 1.0f)
        heights.forEachIndexed { i, ratio ->
            val h = size.height * ratio
            val x = i * (barW + gap)
            val color = if (i < bars) activeColor else palette.trackBg
            drawRoundRect(
                color = color,
                topLeft = Offset(x, size.height - h),
                size = androidx.compose.ui.geometry.Size(barW, h),
                cornerRadius = CornerRadius(2f, 2f)
            )
        }
    }
}
