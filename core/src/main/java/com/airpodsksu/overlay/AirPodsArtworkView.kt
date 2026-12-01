package com.airpodsksu.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import com.airpodsksu.protocol.aap.BatteryLayout
import kotlin.math.PI
import kotlin.math.sin

/**
 * Refined, minimalist Apple-blueprint line-art AirPods illustration rendered with precision Bezier
 * contours, delicate dual-tone fills, and subtle breathing levitation.
 */
class AirPodsArtworkView(context: Context) : View(context) {

    var layoutMode: BatteryLayout = BatteryLayout.DUAL_WITH_CASE
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var isCaseCharging: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var darkTheme: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()

    private var phase = 0f
    private var floatAnimator: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startFloatAnimation()
    }

    override fun onDetachedFromWindow() {
        stopFloatAnimation()
        super.onDetachedFromWindow()
    }

    private fun startFloatAnimation() {
        if (floatAnimator?.isRunning == true) return
        floatAnimator = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
            duration = 3400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                phase = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stopFloatAnimation() {
        floatAnimator?.cancel()
        floatAnimator = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val s = minOf(w / 240f, h / 136f)
        val cx = w * 0.5f
        val cy = h * 0.52f
        val wave = sin(phase.toDouble()).toFloat()
        val floatDy = wave * 2.2f * s

        // Subtle ambient halo
        val glowColor = if (darkTheme) Color.argb(34, 88, 166, 255) else Color.argb(24, 13, 132, 255)
        haloPaint.shader = RadialGradient(
            cx, cy, 78f * s,
            intArrayOf(glowColor, Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, 78f * s, haloPaint)
        haloPaint.shader = null

        // Delicate floating shadow ellipse
        val shadowScale = 1f - wave * 0.04f
        accentPaint.color = if (darkTheme) Color.argb(72, 0, 0, 0) else Color.argb(18, 15, 23, 42)
        rect.set(
            cx - 74f * s * shadowScale,
            cy + 42f * s,
            cx + 74f * s * shadowScale,
            cy + 49f * s,
        )
        canvas.drawOval(rect, accentPaint)

        canvas.save()
        canvas.translate(0f, floatDy)
        if (layoutMode == BatteryLayout.SINGLE_HEADSET) {
            drawMinimalOverEar(canvas, cx, cy, s)
        } else {
            drawMinimalDualPodsAndCase(canvas, cx, cy, s, wave)
        }
        canvas.restore()
    }

    private fun drawMinimalDualPodsAndCase(canvas: Canvas, cx: Float, cy: Float, s: Float, wave: Float) {
        val mainStroke = if (darkTheme) Color.parseColor("#E6EAF2") else Color.parseColor("#242933")
        val subtleStroke = if (darkTheme) Color.argb(90, 230, 234, 242) else Color.argb(78, 36, 41, 51)
        val softFill = if (darkTheme) Color.argb(26, 255, 255, 255) else Color.argb(190, 255, 255, 255)
        val recessFill = if (darkTheme) Color.argb(38, 0, 0, 0) else Color.argb(14, 15, 23, 42)

        // --- Charging Case (left-center) ---
        val caseW = 78f * s
        val caseH = 62f * s
        val caseLeft = cx - 46f * s - caseW / 2f
        val caseTop = cy + 6f * s - caseH / 2f
        val caseRadius = 18f * s

        // Soft translucent body
        fillPaint.color = softFill
        rect.set(caseLeft, caseTop, caseLeft + caseW, caseTop + caseH)
        canvas.drawRoundRect(rect, caseRadius, caseRadius, fillPaint)

        // Upper lid open lip recess
        fillPaint.color = recessFill
        rect.set(caseLeft + 10f * s, caseTop + 5f * s, caseLeft + caseW - 10f * s, caseTop + 14f * s)
        canvas.drawRoundRect(rect, 5f * s, 5f * s, fillPaint)

        // Outer precision contour
        strokePaint.color = mainStroke
        strokePaint.strokeWidth = 2.0f * s
        rect.set(caseLeft, caseTop, caseLeft + caseW, caseTop + caseH)
        canvas.drawRoundRect(rect, caseRadius, caseRadius, strokePaint)

        // Lid hinge seam with recessed thumb notch
        val seamY = caseTop + 21f * s
        strokePaint.color = subtleStroke
        strokePaint.strokeWidth = 1.35f * s
        path.reset()
        path.moveTo(caseLeft + 2f * s, seamY)
        path.lineTo(caseLeft + caseW * 0.34f, seamY)
        path.cubicTo(
            caseLeft + caseW * 0.38f, seamY + 3.2f * s,
            caseLeft + caseW * 0.62f, seamY + 3.2f * s,
            caseLeft + caseW * 0.66f, seamY,
        )
        path.lineTo(caseLeft + caseW - 2f * s, seamY)
        canvas.drawPath(path, strokePaint)

        // Status LED dot with subtle halo
        val ledColor = if (isCaseCharging) Color.parseColor("#FF9F0A") else Color.parseColor("#32D74B")
        val ledCx = caseLeft + caseW * 0.5f
        val ledCy = caseTop + 37f * s
        val glowAlpha = (48 + wave * 20f).toInt().coerceIn(24, 80)
        accentPaint.color = Color.argb(glowAlpha, Color.red(ledColor), Color.green(ledColor), Color.blue(ledColor))
        canvas.drawCircle(ledCx, ledCy, 6.0f * s, accentPaint)
        accentPaint.color = ledColor
        canvas.drawCircle(ledCx, ledCy, 2.5f * s, accentPaint)

        // --- AirPods Pair (right-center, angled gently inward) ---
        val budDy = -wave * 0.9f * s
        drawMinimalBud(canvas, cx + 28f * s, cy + 1f * s + budDy, s, isLeft = true, mainStroke, subtleStroke, softFill)
        drawMinimalBud(canvas, cx + 68f * s, cy + 1f * s - budDy * 0.6f, s, isLeft = false, mainStroke, subtleStroke, softFill)
    }

    private fun drawMinimalBud(
        canvas: Canvas,
        bx: Float,
        by: Float,
        s: Float,
        isLeft: Boolean,
        mainStroke: Int,
        subtleStroke: Int,
        softFill: Int,
    ) {
        val dir = if (isLeft) -1f else 1f
        canvas.save()
        canvas.translate(bx, by)
        canvas.rotate(if (isLeft) -5f else 5f)
        // Mirror horizontally for right bud so both earpieces are perfectly symmetric
        canvas.scale(dir, 1f)

        // Continuous ergonomic AirPod silhouette (head + neck + stem)
        path.reset()
        // Start at top-outer curve of head
        path.moveTo(-2f * s, -27f * s)
        // Outer rounded acoustic head curving toward ear tip (+x direction)
        path.cubicTo(11f * s, -27f * s, 17f * s, -20f * s, 17f * s, -12f * s)
        path.cubicTo(17f * s, -4f * s, 10f * s, 1f * s, 4.2f * s, 1f * s)
        // Smooth inward curve down into the stem
        path.lineTo(4.2f * s, 27f * s)
        // Rounded stem base
        path.cubicTo(4.2f * s, 30.8f * s, -4.2f * s, 30.8f * s, -4.2f * s, 27f * s)
        // Back of stem rising into head
        path.lineTo(-4.2f * s, -4f * s)
        path.cubicTo(-9.5f * s, -6f * s, -11f * s, -11f * s, -11f * s, -16f * s)
        path.cubicTo(-11f * s, -22.5f * s, -7.5f * s, -27f * s, -2f * s, -27f * s)
        path.close()

        fillPaint.color = softFill
        canvas.drawPath(path, fillPaint)

        strokePaint.color = mainStroke
        strokePaint.strokeWidth = 2.0f * s
        canvas.drawPath(path, strokePaint)

        // Inner acoustic vent (minimalist dark pill)
        accentPaint.color = mainStroke
        rect.set(-5.8f * s, -18.5f * s, -1.8f * s, -11.5f * s)
        canvas.drawRoundRect(rect, 2f * s, 2f * s, accentPaint)

        // Delicate speaker grille contour on the ear-facing edge
        strokePaint.color = subtleStroke
        strokePaint.strokeWidth = 1.3f * s
        rect.set(9.5f * s, -18f * s, 15.2f * s, -7.5f * s)
        canvas.drawOval(rect, strokePaint)

        // Subtle touch-sensor / stem metallic ring near bottom
        canvas.drawLine(-3.6f * s, 24.5f * s, 3.6f * s, 24.5f * s, strokePaint)

        canvas.restore()
    }

    private fun drawMinimalOverEar(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val mainStroke = if (darkTheme) Color.parseColor("#E6EAF2") else Color.parseColor("#242933")
        val subtleStroke = if (darkTheme) Color.argb(95, 230, 234, 242) else Color.argb(82, 36, 41, 51)
        val softFill = if (darkTheme) Color.argb(26, 255, 255, 255) else Color.argb(190, 255, 255, 255)

        // Double-arch canopy headband
        strokePaint.color = mainStroke
        strokePaint.strokeWidth = 2.4f * s
        rect.set(cx - 45f * s, cy - 46f * s, cx + 45f * s, cy + 34f * s)
        canvas.drawArc(rect, 192f, 156f, false, strokePaint)

        strokePaint.color = subtleStroke
        strokePaint.strokeWidth = 1.3f * s
        rect.set(cx - 39f * s, cy - 40f * s, cx + 39f * s, cy + 28f * s)
        canvas.drawArc(rect, 196f, 148f, false, strokePaint)

        // Minimalist telescopic stems & anodized cups
        for (sign in listOf(-1f, 1f)) {
            val cupCx = cx + sign * 42f * s
            rect.set(cupCx - 14f * s, cy - 7f * s, cupCx + 14f * s, cy + 35f * s)
            fillPaint.color = softFill
            canvas.drawRoundRect(rect, 13f * s, 13f * s, fillPaint)

            strokePaint.color = mainStroke
            strokePaint.strokeWidth = 2.0f * s
            canvas.drawRoundRect(rect, 13f * s, 13f * s, strokePaint)

            // Inner cushion seam
            strokePaint.color = subtleStroke
            strokePaint.strokeWidth = 1.25f * s
            val seamX = cupCx - sign * 5.5f * s
            canvas.drawLine(seamX, cy - 2f * s, seamX, cy + 30f * s, strokePaint)
        }
    }
}
