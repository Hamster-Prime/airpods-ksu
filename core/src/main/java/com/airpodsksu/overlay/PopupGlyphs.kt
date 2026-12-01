package com.airpodsksu.overlay

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import com.airpodsksu.protocol.aap.NoiseControlMode

/**
 * 噪声控制模式图标（24 单位网格、圆头描边，接近 Material Symbols Rounded 的视觉重量）。
 * 全部用抗锯齿矢量路径绘制，任意尺寸都不会出现毛边。
 */
class NoiseModeGlyph(private val mode: NoiseControlMode) : Drawable() {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dashed = Paint(stroke).apply { pathEffect = DashPathEffect(floatArrayOf(2.2f, 2.6f), 0f) }

    var color: Int = 0xFF000000.toInt()
        set(value) {
            field = value
            invalidateSelf()
        }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 24f
        val save = canvas.save()
        canvas.translate(b.exactCenterX() - 12f * s, b.exactCenterY() - 12f * s)
        canvas.scale(s, s)
        for (p in arrayOf(stroke, fill, dashed)) p.color = color
        stroke.strokeWidth = 2f
        dashed.strokeWidth = 2f
        when (mode) {
            NoiseControlMode.ANC -> {
                canvas.drawCircle(12f, 12f, 8.5f, stroke)
                canvas.drawCircle(12f, 12f, 4.2f, fill)
            }
            NoiseControlMode.TRANSPARENCY -> {
                canvas.drawCircle(12f, 12f, 8.5f, dashed)
                canvas.drawCircle(12f, 12f, 4.2f, stroke)
            }
            NoiseControlMode.ADAPTIVE -> {
                canvas.drawPath(SPARKLE_BIG, fill)
                canvas.drawPath(SPARKLE_SMALL, fill)
            }
            NoiseControlMode.OFF -> {
                canvas.drawCircle(12f, 12f, 8.5f, stroke)
                canvas.drawLine(6.2f, 17.8f, 17.8f, 6.2f, stroke)
            }
        }
        canvas.restoreToCount(save)
    }

    override fun getIntrinsicWidth() = -1
    override fun getIntrinsicHeight() = -1
    override fun setAlpha(alpha: Int) {
        stroke.alpha = alpha; fill.alpha = alpha; dashed.alpha = alpha
    }
    override fun setColorFilter(colorFilter: ColorFilter?) {
        stroke.colorFilter = colorFilter; fill.colorFilter = colorFilter; dashed.colorFilter = colorFilter
    }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        val SPARKLE_BIG = sparkle(10.5f, 13f, 7.5f)
        val SPARKLE_SMALL = sparkle(18f, 5.8f, 3.3f)

        /** 四角星：四段二次曲线，中心向内收，顶点圆润。 */
        fun sparkle(cx: Float, cy: Float, r: Float): Path = Path().apply {
            val k = r * 0.16f
            moveTo(cx, cy - r)
            quadTo(cx + k, cy - k, cx + r, cy)
            quadTo(cx + k, cy + k, cx, cy + r)
            quadTo(cx - k, cy + k, cx - r, cy)
            quadTo(cx - k, cy - k, cx, cy - r)
            close()
        }
    }
}

/** 充电闪电（24 单位网格）。 */
internal object BoltPath {
    val path: Path = Path().apply {
        moveTo(13.2f, 2.5f)
        lineTo(5.8f, 13.4f)
        lineTo(11.2f, 13.4f)
        lineTo(10.6f, 21.5f)
        lineTo(18.2f, 10.4f)
        lineTo(12.8f, 10.4f)
        close()
    }
    val bounds = RectF(0f, 0f, 24f, 24f)
}
