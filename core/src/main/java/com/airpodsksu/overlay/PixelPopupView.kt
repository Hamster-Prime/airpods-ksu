package com.airpodsksu.overlay

import android.animation.LayoutTransition
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.airpodsksu.bluetooth.AirPodsUiState
import com.airpodsksu.bluetooth.BatteryDisplay
import com.airpodsksu.protocol.aap.BatteryLayout
import com.airpodsksu.protocol.aap.ConnectionState
import com.airpodsksu.protocol.ble.BleLidState
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pixel / Material You 风格的连接弹窗，参照 Android 原生「快速配对」半屏卡片：
 * 动态取色背景、拖动条、设备名、产品图、与系统设置一致的环形电量、
 * 以及底部按钮。与 iOS 一致，弹窗只展示电量，不提供噪声控制。
 *
 * 所有图形均为抗锯齿矢量绘制；控件状态只由 [render] 驱动，可重复调用。
 */
@SuppressLint("ViewConstructor")
class PixelPopupView(
    context: Context,
    private val onDismissRequested: () -> Unit,
    private val onOpenSettings: ((address: String) -> Unit)?,
) : FrameLayout(context) {

    private val m3 = MaterialColors(context)

    private val scrim = View(context)
    private val sheet = LinearLayout(context)
    private val title = TextView(context)
    private val subtitle = TextView(context)
    private val hero = HeroView(context)
    private val batteryRow = LinearLayout(context)
    private val leftItem = BatteryItem(context, "左耳", AirPodsArt.Component.LEFT)
    private val caseItem = BatteryItem(context, "充电盒", AirPodsArt.Component.CASE)
    private val rightItem = BatteryItem(context, "右耳", AirPodsArt.Component.RIGHT)
    private val settingsButton: TextView
    private val doneButton: TextView

    private var deviceAddress: String? = null
    private var dragStartY = 0f
    private var velocityTracker: VelocityTracker? = null
    private var dismissing = false
    private var translationSpring: SpringAnimation? = null

    init {
        clipChildren = false

        scrim.setBackgroundColor(MaterialColors.withAlpha(0xFF000000.toInt(), if (m3.isDark) 0.5f else 0.32f))
        scrim.alpha = 0f
        scrim.setOnClickListener { onDismissRequested() }
        addView(scrim, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        sheet.orientation = LinearLayout.VERTICAL
        sheet.gravity = Gravity.CENTER_HORIZONTAL
        sheet.isClickable = true
        sheet.setPadding(dp(24), dp(10), dp(24), dp(20))
        sheet.background = GradientDrawable().apply {
            setColor(m3.surfaceContainer)
            cornerRadius = dpf(28)
        }
        sheet.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dpf(28))
            }
        }
        sheet.clipToOutline = true
        sheet.elevation = dpf(3)

        // 拖动条（M3 bottom sheet drag handle：32×4dp）
        sheet.addView(
            View(context).apply {
                background = GradientDrawable().apply {
                    setColor(MaterialColors.withAlpha(m3.onSurfaceVariant, 0.4f))
                    cornerRadius = dpf(2)
                }
            },
            LinearLayout.LayoutParams(dp(32), dp(4)).apply { bottomMargin = dp(18) },
        )

        title.apply {
            typeface = MaterialColors.titleTypeface
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTextColor(m3.onSurface)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        sheet.addView(title, wrap())

        subtitle.apply {
            typeface = MaterialColors.bodyTypeface
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(m3.onSurfaceVariant)
            gravity = Gravity.CENTER
            maxLines = 1
        }
        sheet.addView(subtitle, wrap().apply { topMargin = dp(4) })

        sheet.addView(hero, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)).apply {
            topMargin = dp(12)
        })

        batteryRow.orientation = LinearLayout.HORIZONTAL
        batteryRow.gravity = Gravity.CENTER
        for (item in listOf(leftItem, caseItem, rightItem)) {
            batteryRow.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        sheet.addView(batteryRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })

        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        settingsButton = pillButton("设置", filled = false).apply {
            setOnClickListener {
                val address = deviceAddress ?: return@setOnClickListener
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onOpenSettings?.invoke(address)
                onDismissRequested()
            }
        }
        doneButton = pillButton("完成", filled = true).apply {
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onDismissRequested()
            }
        }
        buttons.addView(settingsButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(8) })
        buttons.addView(doneButton, LinearLayout.LayoutParams(0, dp(48), 1f))
        sheet.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(24)
        })

        sheet.layoutTransition = LayoutTransition().apply { enableTransitionType(LayoutTransition.CHANGING) }
        addView(sheet, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            // 若窗口没有分发 insets，用导航栏高度兜底。
            bottomMargin = navigationBarHeight() + dp(12)
            leftMargin = dp(12)
            rightMargin = dp(12)
        })
        setupDrag()
    }

    // ------------------------------------------------------------------ 布局

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val nav = insets.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout())
        (sheet.layoutParams as LayoutParams).apply {
            bottomMargin = nav.bottom + dp(12)
            leftMargin = nav.left + dp(12)
            rightMargin = nav.right + dp(12)
        }
        sheet.requestLayout()
        return insets
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // 平板/横屏时限制卡片最大宽度，与系统半屏卡片一致。
        val lp = sheet.layoutParams as LayoutParams
        val available = MeasureSpec.getSize(widthMeasureSpec) - lp.leftMargin - lp.rightMargin
        lp.width = if (available > dp(480)) dp(480) else ViewGroup.LayoutParams.MATCH_PARENT
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    // ------------------------------------------------------------------ 状态

    fun render(state: AirPodsUiState) {
        deviceAddress = state.deviceAddress
        title.text = state.deviceName ?: "AirPods"
        subtitle.text = when {
            state.aapState == ConnectionState.READY -> "已连接"
            state.deviceAddress != null -> "正在连接…"
            state.lidState == BleLidState.OPEN -> "充电盒已打开"
            else -> "就在附近"
        }
        settingsButton.isEnabled = state.deviceAddress != null && onOpenSettings != null
        settingsButton.alpha = if (settingsButton.isEnabled) 1f else 0.38f

        val single = state.batteryLayout == BatteryLayout.SINGLE_HEADSET
        hero.single = single
        hero.caseCharging = state.caseBattery?.isCharging == true
        if (single) {
            leftItem.visibility = View.GONE
            rightItem.visibility = View.GONE
            caseItem.label = "电量"
            caseItem.update(state.singleBattery)
        } else {
            leftItem.visibility = View.VISIBLE
            rightItem.visibility = View.VISIBLE
            caseItem.label = "充电盒"
            leftItem.update(state.leftBattery)
            caseItem.update(state.caseBattery)
            rightItem.update(state.rightBattery)
        }
    }

    // ------------------------------------------------------------------ 动画

    fun playEntranceAnimation() {
        dismissing = false
        sheet.visibility = View.INVISIBLE
        post {
            val distance = (sheet.height + dp(48)).toFloat()
            sheet.translationY = distance
            sheet.visibility = View.VISIBLE
            scrim.animate().alpha(1f).setDuration(300).setInterpolator(EMPHASIZED_DECELERATE).start()
            springTo(0f, stiffness = 520f, damping = 0.86f)
            hero.startFloating()
        }
    }

    fun playExitAnimation(onEnd: () -> Unit) {
        if (dismissing) return
        dismissing = true
        translationSpring?.cancel()
        hero.stopFloating()
        val target = (sheet.height.takeIf { it > 0 } ?: dp(400)) + dp(48)
        scrim.animate().alpha(0f).setDuration(200).setInterpolator(EMPHASIZED_ACCELERATE).start()
        var finished = false
        sheet.animate()
            .translationY(target.toFloat())
            .setDuration(220)
            .setInterpolator(EMPHASIZED_ACCELERATE)
            .withEndAction { if (!finished) { finished = true; onEnd() } }
            .start()
        // 窗口被提前移除时 withEndAction 可能不回调，兜底。
        postDelayed({ if (!finished) { finished = true; onEnd() } }, 400)
    }

    private fun springTo(target: Float, stiffness: Float, damping: Float) {
        translationSpring?.cancel()
        translationSpring = SpringAnimation(sheet, DynamicAnimation.TRANSLATION_Y, target).apply {
            spring = SpringForce(target).apply {
                this.stiffness = stiffness
                dampingRatio = damping
            }
            start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDrag() {
        sheet.setOnTouchListener { _, ev ->
            if (dismissing) return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    translationSpring?.cancel()
                    dragStartY = ev.rawY - sheet.translationY
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(ev)
                    val raw = ev.rawY - dragStartY
                    val dy = if (raw < 0f) raw * 0.12f else raw
                    sheet.translationY = dy
                    scrim.alpha = 1f - (dy / dpf(320)).coerceIn(0f, 0.8f)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    velocityTracker?.addMovement(ev)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vy = velocityTracker?.yVelocity ?: 0f
                    velocityTracker?.recycle()
                    velocityTracker = null
                    if (sheet.translationY > dp(80) || vy > 1200f) {
                        onDismissRequested()
                    } else {
                        scrim.animate().alpha(1f).setDuration(150).start()
                        springTo(0f, stiffness = 600f, damping = 0.9f)
                    }
                    true
                }
                else -> false
            }
        }
    }

    override fun onDetachedFromWindow() {
        translationSpring?.cancel()
        hero.stopFloating()
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
    }

    // ------------------------------------------------------------------ 组件

    private fun pillButton(text: String, filled: Boolean) = TextView(context).apply {
        this.text = text
        typeface = MaterialColors.mediumTypeface
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        gravity = Gravity.CENTER
        setTextColor(if (filled) m3.onPrimary else m3.onSecondaryContainer)
        background = GradientDrawable().apply {
            setColor(if (filled) m3.primary else m3.secondaryContainer)
            cornerRadius = dpf(24)
        }
        isClickable = true
        isFocusable = true
        foreground = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(
                MaterialColors.withAlpha(if (filled) m3.onPrimary else m3.onSecondaryContainer, 0.12f),
            ),
            null,
            GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = dpf(24) },
        )
    }

    /** 产品图：充电盒居中、两只耳机在两侧，缓慢上下浮动。 */
    private inner class HeroView(context: Context) : View(context) {
        var single = false
            set(v) { if (field != v) { field = v; invalidate() } }
        var caseCharging = false
            set(v) { if (field != v) { field = v; invalidate() } }
        private var phase = 0f
        private var animator: ValueAnimator? = null
        private val palette = if (m3.isDark) {
            AirPodsArt.Palette(outline = 0x66000000, shadow = 0x66000000)
        } else {
            AirPodsArt.Palette()
        }

        fun startFloating() {
            if (animator != null) return
            animator = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
                duration = 4200
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { phase = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        fun stopFloating() {
            animator?.cancel()
            animator = null
        }

        override fun onDraw(canvas: Canvas) {
            AirPodsArt.drawHero(
                canvas, width.toFloat(), height.toFloat(),
                palette = palette,
                caseCharging = caseCharging,
                showCase = !single,
                float = sin(phase),
            )
        }
    }

    /** 与系统设置「高级头部」一致的环形电量：环内是部件线稿，下方是标签与百分比。 */
    private inner class BatteryItem(
        context: Context,
        label: String,
        private val component: AirPodsArt.Component,
    ) : LinearLayout(context) {
        private val ring = RingView(context)
        private val text = TextView(context)
        var label: String = label
            set(v) { field = v; refreshText() }
        private var battery: BatteryDisplay? = null

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(ring, LayoutParams(dp(56), dp(56)))
            text.apply {
                typeface = MaterialColors.bodyTypeface
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(m3.onSurfaceVariant)
                gravity = Gravity.CENTER
                maxLines = 1
            }
            addView(text, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            })
            refreshText()
        }

        fun update(b: BatteryDisplay?) {
            battery = b
            ring.set(b)
            refreshText()
        }

        private fun refreshText() {
            val b = battery
            text.text = if (b == null) "$label  --" else "$label  ${b.percent}%"
        }

        private inner class RingView(context: Context) : View(context) {
            private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
            }
            private val arc = Paint(track)
            private val badge = Paint(Paint.ANTI_ALIAS_FLAG)
            private val rect = RectF()
            private var progress = 0f
            private var target: BatteryDisplay? = null
            private var anim: ValueAnimator? = null

            fun set(b: BatteryDisplay?) {
                val goal = (b?.percent ?: 0).coerceIn(0, 100) / 100f
                val changed = target?.percent != b?.percent || target?.isCharging != b?.isCharging
                target = b
                if (!changed) return
                anim?.cancel()
                anim = ValueAnimator.ofFloat(progress, goal).apply {
                    duration = 600
                    interpolator = EMPHASIZED_DECELERATE
                    addUpdateListener { progress = it.animatedValue as Float; invalidate() }
                    start()
                }
            }

            override fun onDraw(canvas: Canvas) {
                val sw = dpf(4)
                val inset = sw / 2f + dpf(1)
                rect.set(inset, inset, width - inset, height - inset)
                track.strokeWidth = sw
                track.color = m3.outlineVariant
                canvas.drawArc(rect, 0f, 360f, false, track)
                val b = target
                if (b != null && progress > 0f) {
                    arc.strokeWidth = sw
                    arc.color = if (b.percent <= 20 && !b.isCharging) m3.error else m3.primary
                    canvas.drawArc(rect, -90f, 360f * progress, false, arc)
                }
                val iconPad = width * 0.24f
                AirPodsArt.drawComponent(
                    canvas,
                    RectF(iconPad, iconPad, width - iconPad, height - iconPad),
                    component,
                    AirPodsArt.Style.LINE,
                    lineColor = if (b == null) m3.outlineVariant else m3.onSurface,
                    unitStroke = 6.5f,
                )
                if (b?.isCharging == true) {
                    // 右下角充电徽标
                    val r = width * 0.17f
                    val cx = width - r
                    val cy = height - r
                    badge.color = m3.surfaceContainer
                    canvas.drawCircle(cx, cy, r + dpf(2), badge)
                    badge.color = m3.primary
                    canvas.drawCircle(cx, cy, r, badge)
                    val save = canvas.save()
                    val s = (r * 1.5f) / 24f
                    canvas.translate(cx - 12f * s, cy - 12f * s)
                    canvas.scale(s, s)
                    badge.color = m3.onPrimary
                    canvas.drawPath(BoltPath.path, badge)
                    canvas.restoreToCount(save)
                }
            }

            override fun onDetachedFromWindow() {
                anim?.cancel()
                super.onDetachedFromWindow()
            }
        }
    }

    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun navigationBarHeight(): Int {
        val id = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    private fun wrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
    private fun dpf(v: Int): Float = v * resources.displayMetrics.density

    private companion object {
        val EMPHASIZED_DECELERATE = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
        val EMPHASIZED_ACCELERATE = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
    }
}
