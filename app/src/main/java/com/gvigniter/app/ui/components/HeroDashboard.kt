package com.gvigniter.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gvigniter.app.model.ConnectionStage
import com.gvigniter.app.model.ExitIpInfo
import com.gvigniter.app.model.RegionCode
import com.gvigniter.app.ui.theme.LocalIgniterPalette
import com.gvigniter.app.ui.theme.TabularMonoStyle
import com.gvigniter.app.ui.theme.TabularSansStyle

@Composable
fun HeroDashboard(
    stage: ConnectionStage,
    activeRegion: RegionCode?,
    ignitingRegion: RegionCode?,
    exitIpInfo: ExitIpInfo?,
    lastSyncTimeText: String,
    modifier: Modifier = Modifier
) {
    val palette = LocalIgniterPalette.current
    val shape = RoundedCornerShape(26.dp)

    val stageAccent by animateColorAsState(
        targetValue = when (stage) {
            ConnectionStage.IDLE -> palette.primaryAccent
            ConnectionStage.PROBING_PREHOP, ConnectionStage.DISCONNECTING_GV -> palette.amberIgniting
            ConnectionStage.WAKING_GV -> Color(0xFF38BDF8)
            ConnectionStage.GV_CONNECTED -> palette.emeraldConnected
            ConnectionStage.DIRECT_CONNECTED -> palette.glacierCyan
            ConnectionStage.ERROR -> palette.coralError
        },
        animationSpec = tween(600),
        label = "heroAccent"
    )

    val infinite = rememberInfiniteTransition(label = "heroRadar")
    val radarPulse by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radarPulse"
    )
    val orbitAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (stage == ConnectionStage.PROBING_PREHOP || stage == ConnectionStage.WAKING_GV) 2200 else 7000,
                easing = LinearEasing
            )
        ),
        label = "orbitAngle"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        palette.cardGlassSelected.copy(alpha = 0.88f),
                        palette.cardGlass
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        stageAccent.copy(alpha = 0.42f),
                        palette.borderHighlightTop,
                        palette.borderHighlightBottom
                    ),
                    start = Offset.Zero,
                    end = Offset(900f, 520f)
                ),
                shape = shape
            )
            .padding(horizontal = 20.dp, vertical = 18.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Precision Orbital Radar Halo Gauge
                Box(
                    modifier = Modifier.size(72.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(72.dp)) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val maxR = size.minDimension / 2f

                        // Breathing radar ripple wave
                        drawCircle(
                            color = stageAccent.copy(alpha = (1f - radarPulse) * 0.28f),
                            radius = maxR * (0.52f + radarPulse * 0.48f),
                            center = center
                        )
                        drawCircle(
                            color = stageAccent.copy(alpha = 0.14f),
                            radius = maxR * 0.78f,
                            center = center,
                            style = Stroke(width = 1.dp.toPx())
                        )

                        // Rotating precision orbital sweep ring
                        rotate(orbitAngle, pivot = center) {
                            drawArc(
                                brush = Brush.sweepGradient(
                                    listOf(
                                        Color.Transparent,
                                        stageAccent.copy(alpha = 0.35f),
                                        stageAccent
                                    )
                                ),
                                startAngle = 0f,
                                sweepAngle = 240f,
                                useCenter = false,
                                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                    }

                    val displayRegion = ignitingRegion ?: activeRegion
                    if (displayRegion != null && (stage == ConnectionStage.GV_CONNECTED || stage == ConnectionStage.DIRECT_CONNECTED)) {
                        RegionVectorFlag(region = displayRegion, sizeDp = 36.dp)
                    } else {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(stageAccent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            val icon = when (stage) {
                                ConnectionStage.IDLE -> Icons.Rounded.Shield
                                ConnectionStage.PROBING_PREHOP, ConnectionStage.DISCONNECTING_GV, ConnectionStage.WAKING_GV -> Icons.Rounded.Bolt
                                ConnectionStage.GV_CONNECTED -> Icons.Rounded.CheckCircle
                                ConnectionStage.DIRECT_CONNECTED -> Icons.Rounded.Public
                                ConnectionStage.ERROR -> Icons.Rounded.ErrorOutline
                            }
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = stageAccent,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stage.title,
                            color = palette.textPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.3.sp
                        )

                        if (exitIpInfo != null && (stage == ConnectionStage.GV_CONNECTED || stage == ConnectionStage.DIRECT_CONNECTED)) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(stageAccent.copy(alpha = 0.16f))
                                    .border(0.8.dp, stageAccent.copy(alpha = 0.45f), RoundedCornerShape(50))
                                    .padding(horizontal = 10.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = "${exitIpInfo.latencyMs} ms",
                                    style = TabularMonoStyle,
                                    color = stageAccent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    if (exitIpInfo != null && (stage == ConnectionStage.GV_CONNECTED || stage == ConnectionStage.DIRECT_CONNECTED)) {
                        val regionLabel = RegionCode.fromCode(exitIpInfo.countryCode)?.cnName ?: exitIpInfo.countryCode
                        Text(
                            text = "$regionLabel (${exitIpInfo.countryCode}) · ${exitIpInfo.city}",
                            color = palette.textPrimary.copy(alpha = 0.92f),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "出口 IP  ${exitIpInfo.ip}",
                            style = TabularMonoStyle,
                            color = stageAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else {
                        val targetHint = ignitingRegion?.let { "[${it.cnName} ${it.code}] " }.orEmpty()
                        Text(
                            text = "$targetHint${stage.subtitle}",
                            color = palette.textSecondary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 4-Stage Full-Chain Flowing Light Progress Bar: 待机 -> 前置测通 -> 唤醒 GV -> 已接管
            PipelineProgressTrack(
                stage = stage,
                accentColor = stageAccent
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (stage == ConnectionStage.GV_CONNECTED) {
                        "通道架构: 原生 IPsec IKEv2 · 前置零残留"
                    } else if (stage == ConnectionStage.DIRECT_CONNECTED) {
                        "通道架构: Xray v26 TUN 直连 · DoH 防污染"
                    } else {
                        "点火模式: 地区感知 · 前置代理按需接管 provisioning"
                    },
                    color = palette.textMuted,
                    fontSize = 11.sp
                )
                Text(
                    text = "同步: $lastSyncTimeText",
                    style = TabularSansStyle,
                    color = palette.textMuted,
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun PipelineProgressTrack(
    stage: ConnectionStage,
    accentColor: Color
) {
    val palette = LocalIgniterPalette.current
    val steps = listOf("待机", "前置测通", "唤醒 GV", "已接管")
    val activeIdx = stage.stepIndex

    val targetFraction = when (stage) {
        ConnectionStage.IDLE, ConnectionStage.ERROR -> 0.08f
        ConnectionStage.PROBING_PREHOP, ConnectionStage.DISCONNECTING_GV -> 0.40f
        ConnectionStage.WAKING_GV -> 0.72f
        ConnectionStage.GV_CONNECTED, ConnectionStage.DIRECT_CONNECTED -> 1.0f
    }
    val progress by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(650, easing = FastOutSlowInEasing),
        label = "pipelineFraction"
    )

    val infinite = rememberInfiniteTransition(label = "beamShimmer")
    val shimmerShift by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing)),
        label = "shimmerShift"
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(50))
                .background(palette.trackBg)
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val barW = size.width * progress
                val shimmerX = barW * shimmerShift
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            accentColor.copy(alpha = 0.55f),
                            accentColor,
                            Color.White.copy(alpha = if (stage == ConnectionStage.PROBING_PREHOP || stage == ConnectionStage.WAKING_GV) 0.85f else 0.35f),
                            accentColor
                        ),
                        startX = (shimmerX - 180f).coerceAtLeast(0f),
                        endX = shimmerX + 180f
                    ),
                    size = size.copy(width = barW)
                )
            }
        }

        Spacer(modifier = Modifier.height(7.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            steps.forEachIndexed { idx, label ->
                val reached = idx <= activeIdx && stage != ConnectionStage.ERROR
                Text(
                    text = label,
                    color = if (reached) accentColor else palette.textMuted,
                    fontSize = 11.sp,
                    fontWeight = if (idx == activeIdx) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }
    }
}
