package com.airpodsksu.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * 原创的 AirPods（无耳塞柄式）与充电盒矢量图形。所有形状定义在 100×100 单位坐标内，
 * 绘制时整体缩放，并始终开启抗锯齿，用于：
 *  - 弹窗主图（[drawHero]，带明暗的实体风格）；
 *  - 系统设置三栏电量图标（[renderComponent] + [Style.LINE]，线稿风格）；
 *  - 通知栏单色图标（[Style.SILHOUETTE]）。
 */
object AirPodsArt {

    enum class Component { LEFT, RIGHT, CASE }

    enum class Style { SOLID, LINE, SILHOUETTE }

    /** 实体风格的配色；默认是白色耳机，在深色背景上也保持白色。 */
    data class Palette(
        val bodyTop: Int = Color.rgb(0xFF, 0xFF, 0xFF),
        val bodyBottom: Int = Color.rgb(0xE6, 0xE8, 0xEC),
        val outline: Int = Color.argb(0x40, 0x5F, 0x63, 0x68),
        val detail: Int = Color.rgb(0x3C, 0x40, 0x43),
        val seam: Int = Color.argb(0x55, 0x80, 0x86, 0x8B),
        val ledIdle: Int = Color.rgb(0xD5, 0xD8, 0xDC),
        val ledCharging: Int = Color.rgb(0x1E, 0x8E, 0x3E),
        val shadow: Int = Color.argb(0x38, 0x00, 0x00, 0x00),
    )

    // ---------------------------------------------------------------- 形状

    private val budLeft: Path by lazy { buildBud() }
    private val budRight: Path by lazy { Path(budLeft).apply { transform(mirror()) } }
    private val grilleLeft: Path by lazy { buildGrille() }
    private val grilleRight: Path by lazy { Path(grilleLeft).apply { transform(mirror()) } }
    private val micLeft: Path by lazy { buildMic() }
    private val micRight: Path by lazy { Path(micLeft).apply { transform(mirror()) } }
    private val caseBody: Path by lazy { superellipse(50f, 50f, 40f, 36f, 4.2f) }

    private const val CASE_SEAM_Y = 37f
    private const val CASE_LED_Y = 60f

    private fun mirror() = Matrix().apply { setScale(-1f, 1f, 50f, 50f) }

    /** 左耳：头部朝右（内侧），柄向下略向外倾斜。 */
    private fun buildBud(): Path {
        val head = Path().apply {
            addOval(RectF(-23f, -19.5f, 23f, 19.5f), Path.Direction.CW)
            transform(Matrix().apply { postRotate(-14f); postTranslate(47f, 29f) })
        }
        val stem = Path().apply {
            addRoundRect(RectF(-6.4f, 0f, 6.4f, 54f), 6.4f, 6.4f, Path.Direction.CW)
            transform(Matrix().apply { postRotate(-7f); postTranslate(40.5f, 38f) })
        }
        // 头部与柄之间的过渡圆角，避免出现尖角（"毛刺"）。
        val neck = Path().apply {
            addOval(RectF(-9.5f, -8f, 9.5f, 8f), Path.Direction.CW)
            transform(Matrix().apply { postRotate(-10f); postTranslate(41.5f, 43.5f) })
        }
        return Path().apply {
            op(head, stem, Path.Op.UNION)
            op(neck, Path.Op.UNION)
        }
    }

    private fun buildGrille(): Path = Path().apply {
        addOval(RectF(-7.2f, -4.2f, 7.2f, 4.2f), Path.Direction.CW)
        transform(Matrix().apply { postRotate(-32f); postTranslate(60.5f, 25.5f) })
    }

    private fun buildMic(): Path = Path().apply {
        addRoundRect(RectF(-4.6f, -1.8f, 4.6f, 1.8f), 1.8f, 1.8f, Path.Direction.CW)
        transform(Matrix().apply { postRotate(-7f); postTranslate(46.6f, 89f) })
    }

    /** 超椭圆（|x/a|^n + |y/b|^n = 1），比圆角矩形更接近真实充电盒的连续曲率。 */
    private fun superellipse(cx: Float, cy: Float, a: Float, b: Float, n: Float): Path {
        val path = Path()
        val steps = 160
        for (i in 0..steps) {
            val t = (2.0 * Math.PI * i / steps)
            val c = cos(t); val s = sin(t)
            val x = cx + a * sign(c).toFloat() * abs(c).pow(2.0 / n).toFloat()
            val y = cy + b * sign(s).toFloat() * abs(s).pow(2.0 / n).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }

    // ---------------------------------------------------------------- 绘制

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    /**
     * 在 [dst] 中居中绘制单个部件（保持 1:1 比例）。
     * [lineColor] 用于 LINE/SILHOUETTE；[unitStroke] 是 100 单位坐标下的线宽。
     */
    @Synchronized
    fun drawComponent(
        canvas: Canvas,
        dst: RectF,
        component: Component,
        style: Style,
        lineColor: Int = Color.BLACK,
        palette: Palette = Palette(),
        charging: Boolean = false,
        unitStroke: Float = 5.2f,
    ) {
        val size = minOf(dst.width(), dst.height())
        val save = canvas.save()
        canvas.translate(dst.centerX() - size / 2f, dst.centerY() - size / 2f)
        canvas.scale(size / 100f, size / 100f)
        when (component) {
            Component.LEFT, Component.RIGHT -> {
                val left = component == Component.LEFT
                drawBudUnits(canvas, left, style, lineColor, palette, unitStroke)
            }
            Component.CASE -> drawCaseUnits(canvas, style, lineColor, palette, charging, unitStroke)
        }
        canvas.restoreToCount(save)
    }

    private fun drawBudUnits(canvas: Canvas, left: Boolean, style: Style, line: Int, p: Palette, unitStroke: Float) {
        val body = if (left) budLeft else budRight
        val grille = if (left) grilleLeft else grilleRight
        val mic = if (left) micLeft else micRight
        when (style) {
            Style.SOLID -> {
                fill.shader = LinearGradient(0f, 8f, 0f, 94f, p.bodyTop, p.bodyBottom, Shader.TileMode.CLAMP)
                canvas.drawPath(body, fill)
                fill.shader = null
                // 头部高光
                val hx = if (left) 40f else 60f
                fill.shader = RadialGradient(hx, 20f, 16f, Color.argb(0x90, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                canvas.drawPath(body, fill)
                fill.shader = null
                stroke.color = p.outline
                stroke.strokeWidth = 1.1f
                canvas.drawPath(body, stroke)
                fill.color = p.detail
                canvas.drawPath(grille, fill)
                fill.color = Color.argb(0x99, Color.red(p.detail), Color.green(p.detail), Color.blue(p.detail))
                canvas.drawPath(mic, fill)
            }
            Style.LINE -> {
                stroke.color = line
                stroke.strokeWidth = unitStroke
                canvas.drawPath(body, stroke)
                fill.color = line
                canvas.drawPath(grille, fill)
            }
            Style.SILHOUETTE -> {
                fill.color = line
                canvas.drawPath(body, fill)
            }
        }
    }

    private fun drawCaseUnits(canvas: Canvas, style: Style, line: Int, p: Palette, charging: Boolean, unitStroke: Float) {
        when (style) {
            Style.SOLID -> {
                fill.shader = LinearGradient(0f, 14f, 0f, 86f, p.bodyTop, p.bodyBottom, Shader.TileMode.CLAMP)
                canvas.drawPath(caseBody, fill)
                fill.shader = null
                stroke.color = p.outline
                stroke.strokeWidth = 1.1f
                canvas.drawPath(caseBody, stroke)
                val save = canvas.save()
                canvas.clipPath(caseBody)
                stroke.color = p.seam
                stroke.strokeWidth = 1.0f
                canvas.drawLine(8f, CASE_SEAM_Y, 92f, CASE_SEAM_Y, stroke)
                canvas.restoreToCount(save)
                fill.color = if (charging) p.ledCharging else p.ledIdle
                canvas.drawCircle(50f, CASE_LED_Y, 2.3f, fill)
            }
            Style.LINE -> {
                stroke.color = line
                stroke.strokeWidth = unitStroke
                canvas.drawPath(caseBody, stroke)
                // 盖缝：两端留出线宽，避免与外轮廓相交处发糊。
                stroke.strokeWidth = unitStroke * 0.8f
                canvas.drawLine(16f, CASE_SEAM_Y, 84f, CASE_SEAM_Y, stroke)
                fill.color = line
                canvas.drawCircle(50f, CASE_LED_Y + 2f, unitStroke * 0.7f, fill)
            }
            Style.SILHOUETTE -> {
                fill.color = line
                canvas.drawPath(caseBody, fill)
            }
        }
    }

    /**
     * 弹窗主图：充电盒居中，左右耳在两侧上方，带柔和投影。
     * [float] 为 -1..1 的悬浮相位，耳机随之轻微上下浮动。
     */
    @Synchronized
    fun drawHero(
        canvas: Canvas,
        width: Float,
        height: Float,
        palette: Palette = Palette(),
        caseCharging: Boolean = false,
        showLeft: Boolean = true,
        showRight: Boolean = true,
        showCase: Boolean = true,
        float: Float = 0f,
    ) {
        // 设计稿 300×170 单位，等比缩放后居中。
        val s = minOf(width / 300f, height / 170f)
        val save = canvas.save()
        canvas.translate((width - 300f * s) / 2f, (height - 170f * s) / 2f)
        canvas.scale(s, s)

        val bob = float * 3f
        if (showCase) {
            drawGroundShadow(canvas, 150f, 158f, 58f, palette)
            drawComponent(canvas, RectF(92f, 46f, 208f, 162f), Component.CASE, Style.SOLID, palette = palette, charging = caseCharging)
        }
        if (showLeft) {
            drawGroundShadow(canvas, 62f, 158f, 24f, palette, alphaScale = 0.6f)
            withRotation(canvas, -10f, 62f, 70f) {
                drawComponent(canvas, RectF(14f, 14f - bob, 114f, 114f - bob), Component.LEFT, Style.SOLID, palette = palette)
            }
        }
        if (showRight) {
            drawGroundShadow(canvas, 238f, 158f, 24f, palette, alphaScale = 0.6f)
            withRotation(canvas, 10f, 238f, 70f) {
                drawComponent(canvas, RectF(186f, 14f + bob, 286f, 114f + bob), Component.RIGHT, Style.SOLID, palette = palette)
            }
        }
        canvas.restoreToCount(save)
    }

    private inline fun withRotation(canvas: Canvas, deg: Float, px: Float, py: Float, block: () -> Unit) {
        val save = canvas.save()
        canvas.rotate(deg, px, py)
        block()
        canvas.restoreToCount(save)
    }

    private fun drawGroundShadow(canvas: Canvas, cx: Float, cy: Float, rx: Float, p: Palette, alphaScale: Float = 1f) {
        val color = Color.argb((Color.alpha(p.shadow) * alphaScale).toInt(), Color.red(p.shadow), Color.green(p.shadow), Color.blue(p.shadow))
        val save = canvas.save()
        canvas.scale(1f, 0.16f, cx, cy)
        fill.shader = RadialGradient(cx, cy, rx, color, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, rx, fill)
        fill.shader = null
        canvas.restoreToCount(save)
    }

    /** 渲染单个部件为透明背景的位图（设置页图标 / 通知图标）。 */
    fun renderComponent(
        component: Component,
        sizePx: Int,
        style: Style,
        lineColor: Int,
        paddingFraction: Float = 0.08f,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val pad = sizePx * paddingFraction
        drawComponent(c, RectF(pad, pad, sizePx - pad, sizePx - pad), component, style, lineColor = lineColor)
        return bmp
    }

    /** 设备主图标（设备列表 / 蓝牙面板）：一对耳机的线稿。 */
    fun renderPairIcon(sizePx: Int, lineColor: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val w = sizePx.toFloat()
        drawComponent(c, RectF(-w * 0.04f, w * 0.06f, w * 0.60f, w * 0.94f), Component.LEFT, Style.LINE, lineColor, unitStroke = 6f)
        drawComponent(c, RectF(w * 0.40f, w * 0.06f, w * 1.04f, w * 0.94f), Component.RIGHT, Style.LINE, lineColor, unitStroke = 6f)
        return bmp
    }

    /** 通知栏小图标：两只耳机的单色剪影（系统只使用 alpha 通道）。 */
    fun renderStatusIcon(sizePx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val half = sizePx / 2f
        val inset = sizePx * 0.02f
        drawComponent(c, RectF(-sizePx * 0.06f, inset, half + sizePx * 0.10f, sizePx - inset), Component.LEFT, Style.SILHOUETTE, Color.WHITE)
        drawComponent(c, RectF(half - sizePx * 0.10f, inset, sizePx + sizePx * 0.06f, sizePx - inset), Component.RIGHT, Style.SILHOUETTE, Color.WHITE)
        return bmp
    }
}
