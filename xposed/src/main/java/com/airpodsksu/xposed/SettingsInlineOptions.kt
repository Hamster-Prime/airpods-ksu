package com.airpodsksu.xposed

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import java.lang.reflect.Proxy
import kotlin.math.roundToInt

/** Inside a Settings-owned LayoutPreference. Inflate the same themed switch and slider used
 * by this Settings build, never a second copy of Material or resources belonging to the APK. */
internal class SettingsInlineOptions(context: Context, private val address: String) : LinearLayout(context) {
    private var state = DeviceControlsState()
    private var binding = false
    private var dragging = false
    private val switches = mutableMapOf<DeviceToggle, CompoundButton>()
    private val strengthRow = LinearLayout(context).apply { orientation = VERTICAL }
    private val value = TextView(context)
    private val title = TextView(context)
    private var showLevel: (Int) -> Unit = {}

    init {
        orientation = VERTICAL
        isSaveEnabled = false
        // Widgets inflated from the same host layout share the same id. Never let
        // Fragment view-state restoration toggle switches (or restore another pair's value).
        isSaveFromParentEnabled = false
        val listInsets = context.obtainStyledAttributes(intArrayOf(
            android.R.attr.listPreferredItemPaddingStart, android.R.attr.listPreferredItemPaddingEnd,
        ))
        val startInset: Int
        val endInset: Int
        try {
            startInset = listInsets.getDimensionPixelSize(0, dp(24))
            endInset = listInsets.getDimensionPixelSize(1, dp(24))
        } finally {
            listInsets.recycle()
        }
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(40)
            setPaddingRelative(startInset, 0, endInset, 0)
        }
        title.text = "自适应降噪强度"
        title.setTextAppearance(android.R.style.TextAppearance_Material_Subhead)
        value.setTextAppearance(android.R.style.TextAppearance_Material_Body2)
        header.addView(title, LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(value, WRAP_CONTENT, WRAP_CONTENT)
        strengthRow.addView(header, MATCH_PARENT, WRAP_CONTENT)
        val slider = runCatching { pixelSlider() }.getOrElse { platformSlider() }
        strengthRow.addView(slider, MATCH_PARENT, WRAP_CONTENT)
        addView(strengthRow, MATCH_PARENT, WRAP_CONTENT)

        DeviceToggle.entries.forEach { toggle ->
            @Suppress("UseSwitchCompatOrMaterialCode")
            val widget = runCatching {
                inflateSettingsLayout("preference_widget_switch_compat") as CompoundButton
            }.getOrElse { Switch(context) }
            widget.apply {
                // The widget layout is normally a non-interactive trailing decoration on
                // a Preference. Here the full width label + switch is one accessible row.
                isSaveEnabled = false
                text = toggle.labelZh
                setTextAppearance(android.R.style.TextAppearance_Material_Subhead)
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setBackgroundResource(selectableBackground())
                setPaddingRelative(startInset, dp(4), endInset, dp(4))
                filterTouchesWhenObscured = true
                isClickable = true
                isFocusable = true
                setOnCheckedChangeListener { _, checked ->
                    if (!binding && isAttachedToWindow && state.command(toggle, checked) != null) {
                        context.toggleFromDetails(address, toggle, checked)
                    }
                }
            }
            addView(widget, MATCH_PARENT, WRAP_CONTENT)
            switches[toggle] = widget
        }
        render(state)
    }

    fun render(next: DeviceControlsState) {
        state = next
        val ready = next.ready && next.connected
        binding = true
        try {
            val level = next.adaptiveStrength?.takeIf { ready }
            strengthRow.visibility = if (level != null) VISIBLE else GONE
            if (level == null) dragging = false
            else if (!dragging) {
                updateValue(level)
                showLevel(level)
            }
            switches.forEach { (toggle, widget) ->
                val enabled = next.toggles[toggle]?.takeIf { ready }
                widget.visibility = if (enabled == null) GONE else VISIBLE
                if (enabled != null) widget.isChecked = enabled
            }
            visibility = if (ready && (level != null || next.toggles.isNotEmpty())) VISIBLE else GONE
        } finally {
            binding = false
        }
    }

    override fun onDetachedFromWindow() {
        dragging = false
        super.onDetachedFromWindow()
    }

    private fun inflateSettingsLayout(name: String): View {
        val id = resources.getIdentifier(name, "layout", context.packageName)
        require(id != 0)
        return LayoutInflater.from(context).inflate(id, this, false)
    }

    private fun updateValue(level: Int) { value.text = "$level%" }

    private fun changed(level: Int) {
        if (binding) return
        updateValue(level)
        // Keyboard/accessibility changes don't dispatch start/stop touch callbacks.
        if (!dragging) commit(level)
    }

    private fun commit(level: Int) {
        if (isAttachedToWindow && state.strengthCommand(level) != null) context.strengthFromDetails(address, level)
    }

    private fun pixelSlider(): View {
        val container = inflateSettingsLayout("settingslib_expressive_layout_slider")
        val id = resources.getIdentifier("slider", "id", context.packageName)
        val slider = requireNotNull(container.findViewById<View>(id))
        slider.contentDescription = title.text
        slider.filterTouchesWhenObscured = true
        slider.isSaveEnabled = false
        val type = slider.javaClass
        fun method(name: String) = type.getMethod(name, Float::class.javaPrimitiveType)
        val setValue = method("setValue")
        val getValue = type.getMethod("getValue")
        method("setValueFrom").invoke(slider, 0f)
        method("setValueTo").invoke(slider, 100f)
        // Whole percentages for accessibility, keyboard and touch. Avoid 101 tick marks.
        method("setStepSize").invoke(slider, 1f)
        type.getMethod("setTickVisible", Boolean::class.javaPrimitiveType).invoke(slider, false)
        fun listener(name: String, register: String, action: (String, Array<out Any?>) -> Unit) {
            val listener = type.classLoader!!.loadClass("com.google.android.material.slider.$name")
            val proxy = Proxy.newProxyInstance(listener.classLoader, arrayOf(listener)) { owner, m, args ->
                when (m.name) {
                    "hashCode" -> System.identityHashCode(owner)
                    "equals" -> owner === args?.firstOrNull()
                    "toString" -> "AirPods inline slider listener"
                    else -> { action(m.name, args ?: emptyArray()); null }
                }
            }
            type.getMethod(register, listener).invoke(slider, proxy)
        }
        listener("BaseOnChangeListener", "addOnChangeListener") { name, args ->
            if (name == "onValueChange" && args[2] == true) changed((args[1] as Float).roundToInt())
        }
        listener("BaseOnSliderTouchListener", "addOnSliderTouchListener") { name, _ ->
            if (name == "onStartTrackingTouch") dragging = true
            if (name == "onStopTrackingTouch") {
                dragging = false
                commit((getValue.invoke(slider) as Float).roundToInt())
            }
        }
        showLevel = { level -> setValue.invoke(slider, level.toFloat()) }
        return container
    }

    private fun platformSlider() = SeekBar(context).apply {
        contentDescription = title.text
        minHeight = dp(48)
        max = 100
        filterTouchesWhenObscured = true
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) changed(progress)
            }
            override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(bar: SeekBar) { dragging = false; commit(bar.progress) }
        })
        showLevel = { progress = it }
    }

    private fun selectableBackground() = TypedValue().let { attr ->
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, attr, true)
        attr.resourceId
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
