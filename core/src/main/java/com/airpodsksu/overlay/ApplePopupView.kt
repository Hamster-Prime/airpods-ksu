package com.airpodsksu.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.airpodsksu.bluetooth.AirPodsUiState
import com.airpodsksu.bluetooth.BatteryDisplay
import com.airpodsksu.protocol.aap.BatteryLayout
import com.airpodsksu.protocol.aap.ConnectionState
import com.airpodsksu.protocol.aap.NoiseControlMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * HyperOS / Miuix-styled spring-animated bottom sheet connection popup built with native Views +
 * DynamicAnimation springs so it runs smoothly at 120Hz from a background Service overlay window.
 */
@SuppressLint("ViewConstructor")
class ApplePopupView(
    context: Context,
    private val onDismissRequested: () -> Unit,
    private val onInteraction: () -> Unit,
    private val onModeSelected: (NoiseControlMode) -> Unit,
) : FrameLayout(context) {

    private val isDark: Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private val scrimView: View
    private val cardContainer: LinearLayout
    private val titleText: TextView
    private val statusPill: TextView
    private val artworkView: AirPodsArtworkView
    private val batteryRow: LinearLayout
    private val noiseControlSection: LinearLayout
    private val noiseTrackContainer: FrameLayout
    private val noiseSlidingPill: View
    private val noiseButtonsRow: LinearLayout

    private var dragStartY = 0f
    private var velocityTracker: VelocityTracker? = null
    private var isDismissing = false

    private var enterTranslationSpring: SpringAnimation? = null
    private var enterScaleXSpring: SpringAnimation? = null
    private var enterScaleYSpring: SpringAnimation? = null
    private var indicatorSpring: SpringAnimation? = null

    private var lastModes: List<NoiseControlMode> = emptyList()
    private var lastBatterySignature: String = ""
    private val batteryWidgets = LinkedHashMap<String, BatteryRingItemView>()

    init {
        clipChildren = false
        clipToPadding = false

        scrimView = View(context).apply {
            setBackgroundColor(Color.argb(if (isDark) 140 else 86, 0, 0, 0))
            alpha = 0f
            isClickable = true
            setOnClickListener { onDismissRequested() }
        }
        addView(scrimView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val cardBg = if (isDark) Color.parseColor("#1D1E22") else Color.parseColor("#FCFCFE")
        val cardStroke = if (isDark) Color.argb(38, 255, 255, 255) else Color.argb(18, 0, 0, 0)
        val primaryText = if (isDark) Color.parseColor("#F5F6FA") else Color.parseColor("#1A1C20")
        val secondaryText = if (isDark) Color.parseColor("#9DA1AC") else Color.parseColor("#6E7380")
        val closeBg = if (isDark) Color.parseColor("#2B2D33") else Color.parseColor("#EFEFF4")
        val pillBg = if (isDark) Color.parseColor("#292C33") else Color.parseColor("#F1F3F8")

        cardContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(12), dp(20), dp(20))
            isClickable = true
            clipChildren = false
            clipToPadding = false
            background = GradientDrawable().apply {
                setColor(cardBg)
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), cardStroke)
            }
            elevation = dp(18).toFloat()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = Color.argb(60, 0, 0, 0)
                outlineSpotShadowColor = Color.argb(80, 0, 0, 0)
            }
        }

        // Top bar: drag handle + circular close button
        val topBar = FrameLayout(context)
        val dragPill = View(context).apply {
            background = GradientDrawable().apply {
                setColor(if (isDark) Color.parseColor("#4A4D56") else Color.parseColor("#D4D7DF"))
                cornerRadius = dp(3).toFloat()
            }
        }
        topBar.addView(
            dragPill,
            LayoutParams(dp(40), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
                topMargin = dp(4)
            },
        )

        val closeBtn = TextView(context).apply {
            text = "✕"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(secondaryText)
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(closeBg)
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onInteraction()
                onDismissRequested()
            }
        }
        topBar.addView(
            closeBtn,
            LayoutParams(dp(30), dp(30)).apply {
                gravity = Gravity.END or Gravity.TOP
            },
        )
        cardContainer.addView(
            topBar,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        // Title
        titleText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            setTextColor(primaryText)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            letterSpacing = -0.01f
        }
        cardContainer.addView(
            titleText,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            },
        )

        // Compact HyperOS status badge pill
        statusPill = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(secondaryText)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(4), dp(11), dp(4))
            background = GradientDrawable().apply {
                setColor(pillBg)
                cornerRadius = dp(999).toFloat()
            }
        }
        cardContainer.addView(
            statusPill,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            },
        )

        // Animated floating artwork
        artworkView = AirPodsArtworkView(context).apply {
            darkTheme = isDark
        }
        cardContainer.addView(
            artworkView,
            LinearLayout.LayoutParams(dp(236), dp(132)).apply {
                topMargin = dp(8)
            },
        )

        // Animated ring battery row
        batteryRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        cardContainer.addView(
            batteryRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            },
        )

        // Noise control sliding segmented control
        noiseControlSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }
        noiseTrackContainer = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(if (isDark) Color.parseColor("#2A2C32") else Color.parseColor("#F0F2F7"))
                cornerRadius = dp(16).toFloat()
            }
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        noiseSlidingPill = View(context).apply {
            background = GradientDrawable().apply {
                setColor(if (isDark) Color.parseColor("#3E424D") else Color.WHITE)
                cornerRadius = dp(12).toFloat()
            }
            elevation = if (isDark) 0f else dp(2).toFloat()
            visibility = View.INVISIBLE
        }
        noiseTrackContainer.addView(
            noiseSlidingPill,
            LayoutParams(0, dp(42), Gravity.START or Gravity.CENTER_VERTICAL),
        )
        noiseButtonsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        noiseTrackContainer.addView(
            noiseButtonsRow,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)),
        )
        noiseControlSection.addView(
            noiseTrackContainer,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)),
        )
        cardContainer.addView(
            noiseControlSection,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(16)
            },
        )

        val cardParams = LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ).apply {
            val side = dp(12)
            val bottomInset = getNavigationBarHeight() + dp(14)
            setMargins(side, dp(12), side, bottomInset)
        }
        addView(cardContainer, cardParams)

        setupDragGesture()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragGesture() {
        cardContainer.setOnTouchListener { _, ev ->
            if (isDismissing) return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelActiveSprings()
                    dragStartY = ev.rawY
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                    onInteraction()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(ev)
                    val rawDy = ev.rawY - dragStartY
                    // Subtle rubber-band resistance when pulling upward
                    val dy = if (rawDy < 0f) rawDy * 0.16f else rawDy
                    cardContainer.translationY = dy
                    val fadeProgress = (dy / dp(220).toFloat()).coerceIn(0f, 1f)
                    scrimView.alpha = 1f - fadeProgress * 0.75f
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    velocityTracker?.addMovement(ev)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vy = velocityTracker?.yVelocity ?: 0f
                    velocityTracker?.recycle()
                    velocityTracker = null

                    if (cardContainer.translationY > dp(72) || vy > 1100f) {
                        onDismissRequested()
                    } else {
                        springBackToRest()
                    }
                    true
                }
                else -> false
            }
        }
    }

    fun playEntranceAnimation() {
        isDismissing = false
        cancelActiveSprings()
        scrimView.alpha = 0f
        cardContainer.alpha = 0f
        cardContainer.translationY = dp(260).toFloat()
        cardContainer.scaleX = 0.92f
        cardContainer.scaleY = 0.92f

        post {
            scrimView.animate()
                .alpha(1f)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator())
                .start()

            cardContainer.animate()
                .alpha(1f)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .start()

            enterTranslationSpring = SpringAnimation(cardContainer, DynamicAnimation.TRANSLATION_Y, 0f).apply {
                spring = SpringForce(0f).apply {
                    dampingRatio = 0.78f
                    stiffness = 380f
                }
                start()
            }
            enterScaleXSpring = SpringAnimation(cardContainer, DynamicAnimation.SCALE_X, 1f).apply {
                spring = SpringForce(1f).apply {
                    dampingRatio = 0.80f
                    stiffness = 420f
                }
                start()
            }
            enterScaleYSpring = SpringAnimation(cardContainer, DynamicAnimation.SCALE_Y, 1f).apply {
                spring = SpringForce(1f).apply {
                    dampingRatio = 0.80f
                    stiffness = 420f
                }
                start()
            }
        }
    }

    fun playExitAnimation(onEnd: () -> Unit) {
        if (isDismissing) return
        isDismissing = true
        cancelActiveSprings()
        artworkView.stopFloatAnimation()

        val exitInterpolator = PathInterpolator(0.32f, 0f, 0.67f, 0f)
        val targetY = (cardContainer.height.takeIf { it > 0 } ?: dp(320)) + dp(48)

        scrimView.animate()
            .alpha(0f)
            .setDuration(200L)
            .setInterpolator(exitInterpolator)
            .start()

        cardContainer.animate()
            .translationY(targetY.toFloat())
            .scaleX(0.95f)
            .scaleY(0.95f)
            .alpha(0f)
            .setDuration(220L)
            .setInterpolator(exitInterpolator)
            .setListener(
                object : AnimatorListenerAdapter() {
                    private var finished = false
                    override fun onAnimationEnd(animation: Animator) {
                        if (!finished) {
                            finished = true
                            onEnd()
                        }
                    }

                    override fun onAnimationCancel(animation: Animator) {
                        if (!finished) {
                            finished = true
                            onEnd()
                        }
                    }
                },
            )
            .start()
    }

    private fun springBackToRest() {
        scrimView.animate().alpha(1f).setDuration(180L).start()
        enterTranslationSpring = SpringAnimation(cardContainer, DynamicAnimation.TRANSLATION_Y, 0f).apply {
            spring = SpringForce(0f).apply {
                dampingRatio = 0.82f
                stiffness = 460f
            }
            start()
        }
    }

    private fun cancelActiveSprings() {
        enterTranslationSpring?.cancel()
        enterScaleXSpring?.cancel()
        enterScaleYSpring?.cancel()
    }

    fun render(state: AirPodsUiState) {
        titleText.text = state.deviceName ?: "AirPods"

        val earText = state.earDetection?.let { ear ->
            if (ear.isEitherInEar) "已佩戴" else "未佩戴"
        }
        val statusText = when {
            state.aapState == ConnectionState.READY -> listOfNotNull("AAP 已连接", earText).joinToString(" · ")
            state.hasAnyBattery -> "附近广播同步电量"
            else -> "正在建立耳机控制连接…"
        }
        statusPill.text = statusText
        val pillBg = statusPill.background as? GradientDrawable
        if (state.aapState == ConnectionState.READY) {
            pillBg?.setColor(if (isDark) Color.parseColor("#163222") else Color.parseColor("#E8F7EE"))
            statusPill.setTextColor(if (isDark) Color.parseColor("#6EE7A0") else Color.parseColor("#157A3F"))
        } else {
            pillBg?.setColor(if (isDark) Color.parseColor("#292C33") else Color.parseColor("#F1F3F8"))
            statusPill.setTextColor(if (isDark) Color.parseColor("#9DA1AC") else Color.parseColor("#6E7380"))
        }

        artworkView.layoutMode = state.batteryLayout
        artworkView.isCaseCharging = state.caseBattery?.isCharging == true

        renderBatteries(state)
        renderNoiseControl(state)
    }

    private fun renderBatteries(state: AirPodsUiState) {
        val slots = buildList {
            if (state.batteryLayout == BatteryLayout.SINGLE_HEADSET) {
                state.singleBattery?.let { add("电量" to it) }
            } else {
                state.leftBattery?.let { add("左耳" to it) }
                state.rightBattery?.let { add("右耳" to it) }
                state.caseBattery?.let { add("充电盒" to it) }
            }
        }

        val signature = slots.joinToString("|") { it.first }
        if (signature != lastBatterySignature) {
            lastBatterySignature = signature
            batteryRow.removeAllViews()
            batteryWidgets.clear()
            if (slots.isEmpty()) {
                val waitView = TextView(context).apply {
                    text = "正在同步电量…"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(if (isDark) Color.parseColor("#9DA1AC") else Color.parseColor("#6E7380"))
                    setPadding(0, dp(10), 0, dp(10))
                }
                batteryRow.addView(waitView)
            } else {
                slots.forEach { (label, display) ->
                    val itemView = BatteryRingItemView(context, isDark, label)
                    itemView.update(display, animate = false)
                    batteryWidgets[label] = itemView
                    batteryRow.addView(itemView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                }
            }
        } else {
            slots.forEach { (label, display) ->
                batteryWidgets[label]?.update(display, animate = true)
            }
        }
    }

    private fun renderNoiseControl(state: AirPodsUiState) {
        val modes = state.capabilities.availableNoiseControlModes
        if (modes.isEmpty()) {
            noiseControlSection.visibility = View.GONE
            lastModes = emptyList()
            return
        }
        noiseControlSection.visibility = View.VISIBLE

        val activeMode = state.pendingNoiseControl ?: state.confirmedNoiseControl
        val activeIdx = modes.indexOf(activeMode)

        val needsRebuild = modes != lastModes
        if (needsRebuild) {
            lastModes = modes
            noiseButtonsRow.removeAllViews()
            modes.forEach { mode ->
                val chip = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(dp(4), 0, dp(4), 0)
                    tag = mode
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onInteraction()
                        onModeSelected(mode)
                    }
                }
                val spinner = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
                    isIndeterminate = true
                    visibility = View.GONE
                }
                chip.addView(
                    spinner,
                    LinearLayout.LayoutParams(dp(13), dp(13)).apply {
                        rightMargin = dp(4)
                    },
                )
                val label = TextView(context).apply {
                    text = mode.labelZh
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    gravity = Gravity.CENTER
                    maxLines = 1
                }
                chip.addView(label)
                noiseButtonsRow.addView(
                    chip,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f),
                )
            }
        }

        val inactiveColor = if (isDark) Color.parseColor("#9DA1AC") else Color.parseColor("#6E7380")
        for (i in 0 until noiseButtonsRow.childCount) {
            val chip = noiseButtonsRow.getChildAt(i) as? LinearLayout ?: continue
            val mode = chip.tag as? NoiseControlMode ?: continue
            val isPending = state.pendingNoiseControl == mode
            val isSelected = (state.confirmedNoiseControl == mode && state.pendingNoiseControl == null) || isPending

            val spinner = chip.getChildAt(0) as? ProgressBar
            val label = chip.getChildAt(1) as? TextView
            spinner?.visibility = if (isPending) View.VISIBLE else View.GONE

            val activeColor = when (mode) {
                NoiseControlMode.ANC -> if (isDark) Color.parseColor("#4DA3FF") else Color.parseColor("#0D84FF")
                NoiseControlMode.TRANSPARENCY -> if (isDark) Color.parseColor("#2DD4BF") else Color.parseColor("#009B8A")
                NoiseControlMode.ADAPTIVE -> if (isDark) Color.parseColor("#9B8CFF") else Color.parseColor("#6B5CE7")
                NoiseControlMode.OFF -> if (isDark) Color.WHITE else Color.parseColor("#1A1C20")
            }
            label?.setTextColor(if (isSelected) activeColor else inactiveColor)
            label?.typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

        updateSlidingIndicator(modes.size, activeIdx, animate = !needsRebuild)
    }

    private fun updateSlidingIndicator(count: Int, activeIndex: Int, animate: Boolean) {
        if (count <= 0 || activeIndex < 0) {
            noiseSlidingPill.visibility = View.INVISIBLE
            return
        }
        noiseTrackContainer.post {
            val innerWidth = noiseTrackContainer.width - noiseTrackContainer.paddingLeft - noiseTrackContainer.paddingRight
            if (innerWidth <= 0) return@post
            val segmentWidth = innerWidth.toFloat() / count
            val lp = noiseSlidingPill.layoutParams
            val targetW = segmentWidth.roundToInt()
            val targetH = (noiseTrackContainer.height - noiseTrackContainer.paddingTop - noiseTrackContainer.paddingBottom)
                .takeIf { it > 0 } ?: dp(42)
            if (lp.width != targetW || lp.height != targetH) {
                lp.width = targetW
                lp.height = targetH
                noiseSlidingPill.layoutParams = lp
            }
            val targetX = segmentWidth * activeIndex
            val wasInvisible = noiseSlidingPill.visibility != View.VISIBLE
            noiseSlidingPill.visibility = View.VISIBLE
            if (!animate || wasInvisible) {
                indicatorSpring?.cancel()
                noiseSlidingPill.translationX = targetX
            } else {
                indicatorSpring?.cancel()
                indicatorSpring = SpringAnimation(noiseSlidingPill, DynamicAnimation.TRANSLATION_X, targetX).apply {
                    spring = SpringForce(targetX).apply {
                        dampingRatio = 0.84f
                        stiffness = 520f
                    }
                    start()
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        cancelActiveSprings()
        indicatorSpring?.cancel()
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
    }

    private fun getNavigationBarHeight(): Int {
        val resId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (resId > 0) resources.getDimensionPixelSize(resId).coerceAtMost(dp(48)) else 0
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics,
        ).roundToInt()

    /**
     * Native circular animated battery ring tile for the popup bottom sheet.
     */
    private class BatteryRingItemView(
        context: Context,
        private val isDark: Boolean,
        label: String,
    ) : LinearLayout(context) {

        private val ringView: RingView
        private val pctText: TextView
        private val labelText: TextView
        private var lastPercent = -1

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(2), dp(4), dp(2))

            val ringBox = FrameLayout(context)
            ringView = RingView(context, isDark)
            ringBox.addView(ringView, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))

            pctText = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(if (isDark) Color.parseColor("#F5F6FA") else Color.parseColor("#1A1C20"))
                gravity = Gravity.CENTER
            }
            ringBox.addView(
                pctText,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
            )
            addView(ringBox, LayoutParams(dp(56), dp(56)))

            labelText = TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(if (isDark) Color.parseColor("#9DA1AC") else Color.parseColor("#6E7380"))
                gravity = Gravity.CENTER
            }
            addView(
                labelText,
                LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(5)
                },
            )
        }

        fun update(battery: BatteryDisplay, animate: Boolean) {
            val prefix = if (battery.isExact) "" else "~"
            val bolt = if (battery.isCharging) "⚡" else ""
            pctText.text = "$prefix${battery.percent}%$bolt"
            val color = when {
                battery.isCharging -> if (isDark) Color.parseColor("#32D74B") else Color.parseColor("#28B463")
                battery.percent <= 20 -> if (isDark) Color.parseColor("#FF453A") else Color.parseColor("#E53935")
                battery.percent <= 35 -> if (isDark) Color.parseColor("#FFB340") else Color.parseColor("#E59500")
                else -> if (isDark) Color.parseColor("#32D74B") else Color.parseColor("#28B463")
            }
            ringView.setProgress(battery.percent / 100f, color, animate && lastPercent != -1 && abs(lastPercent - battery.percent) > 0)
            lastPercent = battery.percent
        }

        private fun dp(value: Int): Int =
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value.toFloat(),
                context.resources.displayMetrics,
            ).roundToInt()

        private class RingView(context: Context, private val isDark: Boolean) : View(context) {
            private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                color = if (isDark) Color.parseColor("#343740") else Color.parseColor("#E7EAF0")
            }
            private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                color = Color.parseColor("#32D74B")
            }
            private val arcRect = RectF()
            private var progress = 0f
            private var animator: ValueAnimator? = null

            fun setProgress(target: Float, color: Int, animate: Boolean) {
                val clamped = target.coerceIn(0f, 1f)
                progressPaint.color = color
                animator?.cancel()
                if (!animate) {
                    progress = clamped
                    invalidate()
                } else {
                    animator = ValueAnimator.ofFloat(progress, clamped).apply {
                        duration = 320L
                        interpolator = DecelerateInterpolator(1.6f)
                        addUpdateListener {
                            progress = it.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                }
            }

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val stroke = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 5f, resources.displayMetrics)
                trackPaint.strokeWidth = stroke
                progressPaint.strokeWidth = stroke
                val inset = stroke / 2f + 1f
                arcRect.set(inset, inset, width - inset, height - inset)
                canvas.drawArc(arcRect, -90f, 360f, false, trackPaint)
                if (progress > 0.005f) {
                    canvas.drawArc(arcRect, -90f, 360f * progress, false, progressPaint)
                }
            }

            override fun onDetachedFromWindow() {
                animator?.cancel()
                animator = null
                super.onDetachedFromWindow()
            }
        }
    }
}
