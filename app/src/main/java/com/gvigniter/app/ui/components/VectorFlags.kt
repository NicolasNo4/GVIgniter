package com.gvigniter.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gvigniter.app.model.RegionCode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Custom crisp vector emblem for GV Igniter top bar.
 */
@Composable
fun IgniterBrandEmblem(
    accentColor: Color,
    secondaryColor: Color,
    modifier: Modifier = Modifier.size(30.dp)
) {
    Canvas(modifier = modifier) {
        val r = size.minDimension / 2f
        val center = Offset(size.width / 2f, size.height / 2f)

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accentColor.copy(alpha = 0.25f), Color.Transparent),
                center = center,
                radius = r
            ),
            radius = r
        )

        drawArc(
            brush = Brush.sweepGradient(
                listOf(accentColor, secondaryColor, accentColor.copy(alpha = 0.25f), accentColor)
            ),
            startAngle = -215f,
            sweepAngle = 290f,
            useCenter = false,
            style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
        )

        val bolt = Path().apply {
            moveTo(size.width * 0.54f, size.height * 0.20f)
            lineTo(size.width * 0.34f, size.height * 0.53f)
            lineTo(size.width * 0.49f, size.height * 0.53f)
            lineTo(size.width * 0.44f, size.height * 0.80f)
            lineTo(size.width * 0.67f, size.height * 0.46f)
            lineTo(size.width * 0.52f, size.height * 0.46f)
            close()
        }
        drawPath(
            path = bolt,
            brush = Brush.linearGradient(listOf(secondaryColor, accentColor))
        )
    }
}

/**
 * High-precision vector circular country flags for JP, TW, SG, US, IN, TR.
 */
@Composable
fun RegionVectorFlag(
    region: RegionCode,
    sizeDp: Dp = 32.dp,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .size(sizeDp)
            .clip(CircleShape)
            .border(0.8.dp, Color(0x33FFFFFF), CircleShape)
    ) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f

        when (region) {
            RegionCode.JP -> {
                drawRect(Color(0xFFF8FAFC))
                drawCircle(
                    color = Color(0xFFBC002D),
                    radius = w * 0.28f,
                    center = Offset(cx, cy)
                )
            }

            RegionCode.TW -> {
                drawRect(Color(0xFFDE2110))
                drawRect(
                    color = Color(0xFF000095),
                    topLeft = Offset.Zero,
                    size = Size(w * 0.54f, h * 0.54f)
                )
                val sunCenter = Offset(w * 0.28f, h * 0.28f)
                drawStarPolygon(sunCenter, outerR = w * 0.145f, innerR = w * 0.075f, points = 12, color = Color.White)
                drawCircle(Color(0xFF000095), radius = w * 0.082f, center = sunCenter)
                drawCircle(Color.White, radius = w * 0.068f, center = sunCenter)
            }

            RegionCode.SG -> {
                drawRect(Color(0xFFEF3340), topLeft = Offset.Zero, size = Size(w, h * 0.5f))
                drawRect(Color(0xFFF8FAFC), topLeft = Offset(0f, h * 0.5f), size = Size(w, h * 0.5f))
                // Crescent + stars
                drawCircle(Color.White, radius = w * 0.14f, center = Offset(w * 0.30f, h * 0.26f))
                drawCircle(Color(0xFFEF3340), radius = w * 0.125f, center = Offset(w * 0.35f, h * 0.26f))
                for (i in 0 until 5) {
                    val angle = (i * 72.0 - 90.0) * PI / 180.0
                    val sx = w * 0.40f + (w * 0.075f * cos(angle)).toFloat()
                    val sy = h * 0.26f + (h * 0.075f * sin(angle)).toFloat()
                    drawCircle(Color.White, radius = w * 0.018f, center = Offset(sx, sy))
                }
            }

            RegionCode.US -> {
                drawRect(Color(0xFFF8FAFC))
                val stripeH = h / 7f
                for (i in 0 until 7) {
                    if (i % 2 == 0) {
                        drawRect(
                            color = Color(0xFFB22234),
                            topLeft = Offset(0f, i * stripeH),
                            size = Size(w, stripeH)
                        )
                    }
                }
                drawRect(
                    color = Color(0xFF3C3B6E),
                    topLeft = Offset.Zero,
                    size = Size(w * 0.52f, h * 0.54f)
                )
                for (row in 0..2) {
                    for (col in 0..2) {
                        drawCircle(
                            color = Color.White,
                            radius = w * 0.022f,
                            center = Offset(w * (0.14f + col * 0.12f), h * (0.15f + row * 0.13f))
                        )
                    }
                }
            }

            RegionCode.IN -> {
                val band = h / 3f
                drawRect(Color(0xFFFF9933), topLeft = Offset(0f, 0f), size = Size(w, band))
                drawRect(Color(0xFFF8FAFC), topLeft = Offset(0f, band), size = Size(w, band))
                drawRect(Color(0xFF138808), topLeft = Offset(0f, band * 2f), size = Size(w, band))
                drawCircle(
                    color = Color(0xFF000080),
                    radius = w * 0.12f,
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.6.dp.toPx())
                )
                drawCircle(Color(0xFF000080), radius = w * 0.032f, center = Offset(cx, cy))
            }

            RegionCode.TR -> {
                drawRect(Color(0xFFE30A17))
                drawCircle(Color.White, radius = w * 0.21f, center = Offset(w * 0.43f, cy))
                drawCircle(Color(0xFFE30A17), radius = w * 0.17f, center = Offset(w * 0.485f, cy))
                drawStarPolygon(
                    center = Offset(w * 0.67f, cy),
                    outerR = w * 0.10f,
                    innerR = w * 0.042f,
                    points = 5,
                    color = Color.White
                )
            }
        }

        // Subtle glass specular sheen across top of flag circle
        drawRect(
            brush = Brush.verticalGradient(
                listOf(Color(0x26FFFFFF), Color.Transparent)
            ),
            size = Size(w, h * 0.45f)
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawStarPolygon(
    center: Offset,
    outerR: Float,
    innerR: Float,
    points: Int,
    color: Color
) {
    val path = Path()
    val totalVertices = points * 2
    for (i in 0 until totalVertices) {
        val r = if (i % 2 == 0) outerR else innerR
        val angle = (i * PI / points) - (PI / 2.0)
        val x = center.x + (r * cos(angle)).toFloat()
        val y = center.y + (r * sin(angle)).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, color = color)
}
