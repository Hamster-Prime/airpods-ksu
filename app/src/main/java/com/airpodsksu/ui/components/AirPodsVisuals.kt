package com.airpodsksu.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airpodsksu.protocol.aap.BatteryLayout
import com.airpodsksu.protocol.aap.ConnectionState
import com.airpodsksu.ui.theme.MiuixMotion
import com.airpodsksu.ui.theme.batteryCritical
import com.airpodsksu.ui.theme.batteryHealthy
import com.airpodsksu.ui.theme.batteryWarning
import com.airpodsksu.ui.theme.isLightSurface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Smoothly animated AirPods hero illustration with ambient pulse halo and subtle floating motion.
 */
@Composable
fun AirPodsHeroIllustration(
    layout: BatteryLayout,
    isConnected: Boolean,
    isCaseCharging: Boolean,
    aapState: ConnectionState,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val isLight = colors.isLightSurface
    val infinite = rememberInfiniteTransition(label = "airpods_hero_motion")

    val floatOffset by infinite.animateFloat(
        initialValue = -3.2f,
        targetValue = 3.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "float",
    )
    val pulseProgress by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulse",
    )
    val activeScale by animateFloatAsState(
        targetValue = if (isConnected) 1f else 0.94f,
        animationSpec = MiuixMotion.smooth(),
        label = "scale",
    )
    val glowColor by animateColorAsState(
        targetValue = when {
            aapState == ConnectionState.READY -> colors.primary
            aapState == ConnectionState.CONNECTING || aapState == ConnectionState.HANDSHAKING -> colors.batteryWarning
            isConnected -> colors.primary.copy(alpha = 0.7f)
            else -> colors.onSurfaceSecondary
        },
        animationSpec = MiuixMotion.gentle(),
        label = "glow",
    )

    Canvas(
        modifier = modifier.graphicsLayer {
            scaleX = activeScale
            scaleY = activeScale
        },
    ) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.52f
        val scale = minOf(w / 240f, h / 136f)

        // Ambient halo glow
        val haloRadius = 76f * scale
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    glowColor.copy(alpha = if (isConnected) 0.16f else 0.08f),
                    Color.Transparent,
                ),
                center = Offset(cx, cy),
                radius = haloRadius,
            ),
            radius = haloRadius,
            center = Offset(cx, cy),
        )

        // Expanding radar ring when connecting or handshaking
        if (aapState == ConnectionState.CONNECTING || aapState == ConnectionState.HANDSHAKING) {
            val r = (34f + 34f * pulseProgress) * scale
            drawCircle(
                color = glowColor.copy(alpha = (1f - pulseProgress) * 0.35f),
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = 2f * scale),
            )
        }

        // Ground shadow (softens slightly as buds float up)
        val shadowAlpha = if (isLight) 0.07f else 0.28f
        val shadowScale = 1f - (floatOffset / 45f)
        drawOval(
            color = Color.Black.copy(alpha = shadowAlpha),
            topLeft = Offset(cx - 74f * scale * shadowScale, cy + 42f * scale),
            size = Size(148f * scale * shadowScale, 7.5f * scale),
        )

        withTransform({
            translate(top = if (isConnected) floatOffset * scale * 0.7f else 0f)
        }) {
            if (layout == BatteryLayout.SINGLE_HEADSET) {
                drawOverEarHeadset(cx, cy, scale, isLight)
            } else {
                drawDualPodsAndCase(cx, cy, scale, isLight, isCaseCharging)
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDualPodsAndCase(
    cx: Float,
    cy: Float,
    scale: Float,
    isLight: Boolean,
    isCaseCharging: Boolean,
) {
    val mainStroke = if (isLight) Color(0xFF242933) else Color(0xFFE6EAF2)
    val subtleStroke = mainStroke.copy(alpha = if (isLight) 0.30f else 0.35f)
    val softFill = if (isLight) Color(0xCCFFFFFF) else Color(0x1CFFFFFF)
    val recessFill = if (isLight) Color(0x0E0F172A) else Color(0x26000000)
    val strokeStyle = Stroke(width = 2.0f * scale, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val thinStroke = Stroke(width = 1.35f * scale, cap = StrokeCap.Round, join = StrokeJoin.Round)

    // Minimalist precision charging case
    val caseW = 78f * scale
    val caseH = 62f * scale
    val caseLeft = cx - 46f * scale - caseW / 2f
    val caseTop = cy + 6f * scale - caseH / 2f
    val caseCorner = CornerRadius(18f * scale, 18f * scale)

    drawRoundRect(
        color = softFill,
        topLeft = Offset(caseLeft, caseTop),
        size = Size(caseW, caseH),
        cornerRadius = caseCorner,
    )
    drawRoundRect(
        color = recessFill,
        topLeft = Offset(caseLeft + 10f * scale, caseTop + 5f * scale),
        size = Size(caseW - 20f * scale, 9f * scale),
        cornerRadius = CornerRadius(5f * scale, 5f * scale),
    )
    drawRoundRect(
        color = mainStroke,
        topLeft = Offset(caseLeft, caseTop),
        size = Size(caseW, caseH),
        cornerRadius = caseCorner,
        style = strokeStyle,
    )

    // Lid seam with delicate thumb notch
    val seamY = caseTop + 21f * scale
    val seamPath = Path().apply {
        moveTo(caseLeft + 2f * scale, seamY)
        lineTo(caseLeft + caseW * 0.34f, seamY)
        cubicTo(
            caseLeft + caseW * 0.38f, seamY + 3.2f * scale,
            caseLeft + caseW * 0.62f, seamY + 3.2f * scale,
            caseLeft + caseW * 0.66f, seamY,
        )
        lineTo(caseLeft + caseW - 2f * scale, seamY)
    }
    drawPath(seamPath, color = subtleStroke, style = thinStroke)

    // Case LED dot + soft halo
    val ledColor = if (isCaseCharging) Color(0xFFFF9F0A) else Color(0xFF32D74B)
    val ledCenter = Offset(caseLeft + caseW / 2f, caseTop + 37f * scale)
    drawCircle(
        color = ledColor.copy(alpha = 0.24f),
        radius = 6.0f * scale,
        center = ledCenter,
    )
    drawCircle(
        color = ledColor,
        radius = 2.5f * scale,
        center = ledCenter,
    )

    // Pair of minimalist line-art AirPods
    drawSingleBud(cx + 28f * scale, cy + 1f * scale, scale, isLeft = true, mainStroke, subtleStroke, softFill)
    drawSingleBud(cx + 68f * scale, cy + 1f * scale, scale, isLeft = false, mainStroke, subtleStroke, softFill)
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSingleBud(
    bx: Float,
    by: Float,
    scale: Float,
    isLeft: Boolean,
    mainStroke: Color,
    subtleStroke: Color,
    softFill: Color,
) {
    val dir = if (isLeft) -1f else 1f
    val s = scale
    val strokeStyle = Stroke(width = 2.0f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val thinStroke = Stroke(width = 1.3f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)

    withTransform({
        translate(left = bx, top = by)
        rotate(degrees = if (isLeft) -5f else 5f, pivot = Offset.Zero)
        scale(scaleX = dir, scaleY = 1f, pivot = Offset.Zero)
    }) {
        val silhouette = Path().apply {
            moveTo(-2f * s, -27f * s)
            cubicTo(11f * s, -27f * s, 17f * s, -20f * s, 17f * s, -12f * s)
            cubicTo(17f * s, -4f * s, 10f * s, 1f * s, 4.2f * s, 1f * s)
            lineTo(4.2f * s, 27f * s)
            cubicTo(4.2f * s, 30.8f * s, -4.2f * s, 30.8f * s, -4.2f * s, 27f * s)
            lineTo(-4.2f * s, -4f * s)
            cubicTo(-9.5f * s, -6f * s, -11f * s, -11f * s, -11f * s, -16f * s)
            cubicTo(-11f * s, -22.5f * s, -7.5f * s, -27f * s, -2f * s, -27f * s)
            close()
        }
        drawPath(silhouette, color = softFill)
        drawPath(silhouette, color = mainStroke, style = strokeStyle)

        // Minimalist acoustic vent pill
        drawRoundRect(
            color = mainStroke,
            topLeft = Offset(-5.8f * s, -18.5f * s),
            size = Size(4.0f * s, 7.0f * s),
            cornerRadius = CornerRadius(2f * s, 2f * s),
        )
        // Speaker grille contour
        drawOval(
            color = subtleStroke,
            topLeft = Offset(9.5f * s, -18f * s),
            size = Size(5.7f * s, 10.5f * s),
            style = thinStroke,
        )
        // Stem metallic ring line
        drawLine(
            color = subtleStroke,
            start = Offset(-3.6f * s, 24.5f * s),
            end = Offset(3.6f * s, 24.5f * s),
            strokeWidth = 1.3f * s,
            cap = StrokeCap.Round,
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawOverEarHeadset(
    cx: Float,
    cy: Float,
    scale: Float,
    isLight: Boolean,
) {
    val mainStroke = if (isLight) Color(0xFF242933) else Color(0xFFE6EAF2)
    val subtleStroke = mainStroke.copy(alpha = if (isLight) 0.30f else 0.35f)
    val softFill = if (isLight) Color(0xCCFFFFFF) else Color(0x1CFFFFFF)

    drawArc(
        color = mainStroke,
        startAngle = 192f,
        sweepAngle = 156f,
        useCenter = false,
        topLeft = Offset(cx - 45f * scale, cy - 46f * scale),
        size = Size(90f * scale, 80f * scale),
        style = Stroke(width = 2.4f * scale, cap = StrokeCap.Round),
    )
    drawArc(
        color = subtleStroke,
        startAngle = 196f,
        sweepAngle = 148f,
        useCenter = false,
        topLeft = Offset(cx - 39f * scale, cy - 40f * scale),
        size = Size(78f * scale, 68f * scale),
        style = Stroke(width = 1.3f * scale, cap = StrokeCap.Round),
    )
    for (sign in listOf(-1f, 1f)) {
        val cupCx = cx + sign * 42f * scale
        drawRoundRect(
            color = softFill,
            topLeft = Offset(cupCx - 14f * scale, cy - 7f * scale),
            size = Size(28f * scale, 42f * scale),
            cornerRadius = CornerRadius(13f * scale, 13f * scale),
        )
        drawRoundRect(
            color = mainStroke,
            topLeft = Offset(cupCx - 14f * scale, cy - 7f * scale),
            size = Size(28f * scale, 42f * scale),
            cornerRadius = CornerRadius(13f * scale, 13f * scale),
            style = Stroke(width = 2.0f * scale),
        )
        val seamX = cupCx - sign * 5.5f * scale
        drawLine(
            color = subtleStroke,
            start = Offset(seamX, cy - 2f * scale),
            end = Offset(seamX, cy + 30f * scale),
            strokeWidth = 1.25f * scale,
            cap = StrokeCap.Round,
        )
    }
}

/**
 * Circular HyperOS / Apple-inspired animated battery ring with spring progress sweep.
 */
@Composable
fun AnimatedBatteryRing(
    percent: Int,
    isCharging: Boolean,
    size: Dp = 66.dp,
    strokeWidth: Dp = 6.dp,
    modifier: Modifier = Modifier,
    centerContent: @Composable () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val animatedProgress by animateFloatAsState(
        targetValue = (percent.coerceIn(0, 100) / 100f),
        animationSpec = MiuixMotion.smooth(),
        label = "battery_ring_progress",
    )
    val ringColor by animateColorAsState(
        targetValue = when {
            isCharging -> colors.batteryHealthy
            percent <= 20 -> colors.batteryCritical
            percent <= 35 -> colors.batteryWarning
            else -> colors.batteryHealthy
        },
        animationSpec = MiuixMotion.gentle(),
        label = "battery_ring_color",
    )
    val trackColor = colors.outline.copy(alpha = if (colors.isLightSurface) 0.22f else 0.30f)

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val strokePx = strokeWidth.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
            val topLeft = Offset(inset, inset)

            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            if (animatedProgress > 0.005f) {
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * animatedProgress,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
        }
        centerContent()
    }
}

/**
 * Compact pill badge with optional animated pulsing status dot.
 */
@Composable
fun MiuixStatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    dotColor: Color? = null,
    pulsing: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val pulseAlpha = if (pulsing) {
        val infinite = rememberInfiniteTransition(label = "pill_pulse")
        val a by infinite.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(900),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "dot_alpha",
        )
        a
    } else {
        1f
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(containerColor)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (dotColor != null) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor.copy(alpha = pulseAlpha)),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
        )
    }
}
