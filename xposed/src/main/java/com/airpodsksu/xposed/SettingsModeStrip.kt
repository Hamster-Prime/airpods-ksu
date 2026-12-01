package com.airpodsksu.xposed

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Gravity
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import com.airpodsksu.overlay.MaterialColors
import com.airpodsksu.overlay.NoiseModeGlyph
import com.airpodsksu.protocol.aap.NoiseControlMode
import kotlin.math.roundToInt

/** Inflate the *host's* SettingsLib row, including its Material theme overlay, dynamic
 * checked-state colors, accessibility semantics and font-scale-aware label layout. */
internal interface SettingsModeStrip {
    val view: View
    fun render(state: DeviceControlsState)

    companion object {
        operator fun invoke(context: Context, onSelect: (NoiseControlMode) -> Unit): SettingsModeStrip =
            runCatching { PixelModeStrip(context, onSelect) }.getOrElse {
                XLog.i("设置未提供兼容的 Pixel 分段控件，改用页内横排按钮")
                BasicModeStrip(context, onSelect)
            }
    }
}

private class PixelModeStrip(private val context: Context, private val onSelect: (NoiseControlMode) -> Unit) : SettingsModeStrip {
    private fun hostId(type: String, name: String): Int =
        context.resources.getIdentifier(name, type, context.packageName).also { require(it != 0) { name } }

    override val view: View = LayoutInflater.from(context).inflate(
        hostId("layout", "settingslib_expressive_preference_segmentedbutton"), null, false,
    )
    private val group = view.findViewById<ViewGroup>(hostId("id", "button_group"))
    private val check = group.javaClass.getMethod("check", Int::class.javaPrimitiveType)
    private val clear = group.javaClass.getMethod("clearChecked")
    private val slots = NoiseControlMode.entries.mapIndexed { i, mode ->
        val button = requireNotNull(group.getChildAt(i))
        val label = view.findViewById<TextView>(hostId("id", "button_${i + 1}_text"))
        val typeface = label.typeface
        val labelSelected = Typeface.create(typeface, Typeface.BOLD)
        val size = (24 * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        NoiseModeGlyph(mode).apply {
            setBounds(0, 0, size, size)
            draw(Canvas(bitmap))
        }
        // BitmapDrawable honors the stateful tint supplied by MaterialButton.
        button.javaClass.getMethod("setIcon", Drawable::class.java)
            .invoke(button, BitmapDrawable(context.resources, bitmap))
        button.contentDescription = mode.labelZh
        button.tooltipText = mode.labelZh
        button.filterTouchesWhenObscured = true
        button.setOnClickListener { onSelect(mode) }
        label.text = mode.labelZh
        label.filterTouchesWhenObscured = true
        label.setOnClickListener { button.performClick() }
        // TalkBack/keyboard already target the labelled, checkable MaterialButton.
        label.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        label.isFocusable = false
        Slot(mode, button, label, typeface, labelSelected)
    }

    override fun render(state: DeviceControlsState) {
        val modes = if (state.connected && state.ready) state.modes else emptyList()
        view.visibility = if (modes.isEmpty()) View.GONE else View.VISIBLE
        // The resource initially hides the group as well as its four slots.
        group.visibility = View.VISIBLE
        var selected: View? = null
        for (slot in slots) {
            val shown = slot.mode in modes
            val active = shown && slot.mode == state.selectedMode
            slot.button.visibility = if (shown) View.VISIBLE else View.GONE
            slot.label.visibility = slot.button.visibility
            slot.label.typeface = if (active) slot.bold else slot.normal
            if (active) selected = slot.button
        }
        // Click listeners are not checked-change listeners: state echoes/rebinds never write.
        if (selected == null) clear.invoke(group) else check.invoke(group, selected.id)
    }

    private data class Slot(val mode: NoiseControlMode, val button: View, val label: TextView,
        val normal: Typeface?, val bold: Typeface)
}

/** OEM Settings may expose LayoutPreference without the expressive Pixel layout.
 * Keep controls on the gear page instead of falling back to an Activity. */
private class BasicModeStrip(context: Context, onSelect: (NoiseControlMode) -> Unit) : SettingsModeStrip {
    private val palette = MaterialColors(context)
    private fun dp(value: Int) = (value * view.resources.displayMetrics.density).roundToInt()
    override val view = RadioGroup(context).apply { orientation = RadioGroup.HORIZONTAL }
    private val checked = intArrayOf(android.R.attr.state_checked)
    private fun pill(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(20).toFloat() }
    private val buttons = NoiseControlMode.entries.associateWith { mode ->
        RadioButton(context).apply {
            id = View.generateViewId()
            text = mode.labelZh
            gravity = Gravity.CENTER
            minHeight = dp(48)
            minWidth = 0
            buttonDrawable = null
            filterTouchesWhenObscured = true
            setPadding(dp(2), 0, dp(2), 0)
            setTextColor(ColorStateList(arrayOf(checked, intArrayOf()),
                intArrayOf(palette.onSecondaryContainer, palette.onSurface)))
            background = RippleDrawable(ColorStateList.valueOf(MaterialColors.withAlpha(palette.onSurface, .14f)),
                StateListDrawable().apply {
                    addState(checked, pill(palette.secondaryContainer))
                    addState(intArrayOf(), pill(palette.surfaceContainer))
                }, null)
            setOnClickListener { onSelect(mode) }
            view.addView(this, RadioGroup.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(1); marginEnd = dp(1)
            })
        }
    }
    init { view.setPadding(dp(16), dp(4), dp(16), dp(8)) }

    override fun render(state: DeviceControlsState) {
        val modes = if (state.connected && state.ready) state.modes else emptyList()
        view.visibility = if (modes.isEmpty()) View.GONE else View.VISIBLE
        buttons.forEach { (mode, button) ->
            button.visibility = if (mode in modes) View.VISIBLE else View.GONE
        }
        buttons[state.selectedMode]?.takeIf { it.visibility == View.VISIBLE }?.let { view.check(it.id) }
            ?: view.clearCheck()
    }
}
