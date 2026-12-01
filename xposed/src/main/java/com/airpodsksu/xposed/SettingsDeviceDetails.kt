package com.airpodsksu.xposed

import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import kotlin.math.roundToInt

/** Scope: Settings' actual Bluetooth gear page, owner user only. No dependency on
 * metadata 16, which is optional and can already belong to another companion app.
 * Load the host's own AndroidX classes: module copies are not assignment compatible. */
internal object SettingsDeviceDetails {
    private const val FRAGMENT = "com.android.settings.bluetooth.BluetoothDeviceDetailsFragment"
    private const val MODULE = "com.airpodsksu.xposed"

    fun install(module: XposedInterface, loader: ClassLoader) {
        val fragment = loader.loadClass(FRAGMENT)
        val api = Prefs(loader)
        val args = fragment.getMethod("getArguments")
        val screen = fragment.getMethod("getPreferenceScreen")
        val target = fragment.getMethod("onViewCreated", View::class.java, Bundle::class.java)
        module.hook(target).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val result = chain.proceed()
            val host = chain.thisObject
            if (fragment.isInstance(host)) runCatching {
                val address = (args.invoke(host) as? Bundle)?.getString("device_address")
                    ?.takeIf(BluetoothAdapter::checkBluetoothAddress) ?: return@runCatching
                val view = chain.getArg(0) as View
                val root = screen.invoke(host) ?: return@runCatching
                val page = Page(view, root, api, address)
                view.addOnAttachStateChangeListener(page)
                if (view.isAttachedToWindow) page.onViewAttachedToWindow(view)
            }.onFailure { XLog.e("无法初始化蓝牙详情控件", it) }
            result
        }
        XLog.i("已挂钩蓝牙设备详细信息页")
    }

    /** Resolve the optional host ABI once. If absent, leave the existing Slice intact. */
    private class Prefs(loader: ClassLoader) {
        val pref = loader.loadClass("androidx.preference.Preference")
        val group = loader.loadClass("androidx.preference.PreferenceGroup")
        val category = loader.loadClass("androidx.preference.PreferenceCategory").getConstructor(Context::class.java)
        val layout = loader.loadClass("com.android.settingslib.widget.LayoutPreference")
            .getConstructor(Context::class.java, View::class.java)
        val key = pref.getMethod("setKey", String::class.java)
        val title = pref.getMethod("setTitle", CharSequence::class.java)
        val selectable = pref.getMethod("setSelectable", Boolean::class.javaPrimitiveType)
        val getIntent = pref.getMethod("getIntent")
        val order = pref.getMethod("setOrder", Int::class.javaPrimitiveType)
        val getOrder = pref.getMethod("getOrder")
        val getContext = pref.getMethod("getContext")
        val parent = pref.getMethod("getParent")
        val visible = pref.getMethod("isVisible")
        val show = pref.getMethod("setVisible", Boolean::class.javaPrimitiveType)
        val find = group.getMethod("findPreference", CharSequence::class.java)
        val add = group.getMethod("addPreference", pref)
        val remove = group.getMethod("removePreference", pref)
        val count = group.getMethod("getPreferenceCount")
        val child = group.getMethod("getPreference", Int::class.javaPrimitiveType)
    }

    private class Page(
        val view: View, val screen: Any, val api: Prefs, val address: String,
    ) : View.OnAttachStateChangeListener, ViewTreeObserver.OnGlobalLayoutListener {
        private val context = view.context
        private val themed = api.getContext.invoke(screen) as Context
        private var receiver: BroadcastReceiver? = null
        private var group: Any? = null
        private var hiddenSlice: Any? = null
        private var state = DeviceControlsState()
        private var modes: SettingsModeStrip? = null
        private var options: SettingsInlineOptions? = null
        private var heading: TextView? = null

        override fun onViewAttachedToWindow(v: View) = guarded {
            if (receiver != null) return@guarded
            receiver = context.observeControls { target, next ->
                if (target == address && receiver != null) guarded {
                    state = next
                    render()
                }
            }
            view.viewTreeObserver.addOnGlobalLayoutListener(this)
            context.queryFromDetails(address)
        }

        override fun onViewDetachedFromWindow(v: View) = stop()
        override fun onGlobalLayout() {
            // Pixel asynchronously rebuilds the tree, moving unrecognised groups to an
            // invisible category. Re-parent our group only if that actually happened.
            if (state.connected) guarded { mount() }
        }

        private fun render() {
            if (!state.connected) { clearGroup(); return }
            mount()
            modes?.render(state)
            options?.render(state)
            heading?.apply {
                val label = when {
                    !state.ready -> "正在连接耳机控制通道…"
                    state.modes.isNotEmpty() -> "噪声控制"
                    state.toggles.isEmpty() && state.adaptiveStrength == null -> "耳机尚未报告可用设置"
                    else -> null
                }
                visibility = if (label == null) View.GONE else View.VISIBLE
                if (label != null && text != label) text = label
            }
        }

        private fun inlineControls(): View = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            // The segment IDs come from Settings and may appear in other preferences.
            // Never let holder restoration apply another device's checked value.
            isSaveFromParentEnabled = false
            val inset = (24 * resources.displayMetrics.density).roundToInt()
            heading = TextView(themed).apply {
                setTextAppearance(android.R.style.TextAppearance_Material_Subhead)
                isAccessibilityHeading = true
                setPaddingRelative(inset, inset / 2, inset, 0)
            }.also { addView(it) }
            modes = SettingsModeStrip(themed) { mode ->
                if (receiver != null && state.command(mode) != null) {
                    guarded { context.selectFromDetails(address, mode) }
                }
            }.also { addView(it.view) }
            options = SettingsInlineOptions(themed, address).also { addView(it) }
        }

        private fun mount(): Any {
            val category = group ?: api.category.newInstance(themed).also { cat ->
                group = cat
                api.key.invoke(cat, "airpodsksu_controls")
                api.title.invoke(cat, "AirPods 控件")
                val anchor = api.find.invoke(screen, "action_buttons")
                if (anchor != null) {
                    val order = api.getOrder.invoke(anchor) as Int
                    if (order < Int.MAX_VALUE) api.order.invoke(cat, order + 1)
                }
                // A PreferenceGroup needs its screen's PreferenceManager before addPreference.
                api.add.invoke(screen, cat)
                val panel = api.layout.newInstance(themed, inlineControls())
                api.key.invoke(panel, "airpodsksu_inline")
                api.selectable.invoke(panel, false)
                api.add.invoke(cat, panel)
            }
            val parent = api.parent.invoke(category)
            if (parent !== screen) {
                if (parent != null) api.remove.invoke(parent, category)
                api.add.invoke(screen, category)
            }
            // Suppress only a duplicate Slice for *this* device, never OEM/Fast Pair rows.
            val slice = api.find.invoke(screen, "bt_device_slice_category")
            if (api.group.isInstance(slice) && api.visible.invoke(slice) == true) {
                val count = api.count.invoke(slice) as Int
                if (count > 0 && (0 until count).all { index ->
                    val child = api.child.invoke(slice, index)
                    val intent = api.getIntent.invoke(child) as? Intent
                    intent?.component?.packageName == MODULE && DeviceControlsSlice.addressOf(intent.data) == address
                }) {
                    api.show.invoke(slice, false)
                    hiddenSlice = slice
                }
            }
            return category
        }

        private fun clearGroup() {
            group?.let { g -> api.parent.invoke(g)?.let { api.remove.invoke(it, g) } }
            group = null
            modes = null
            options = null
            heading = null
            hiddenSlice?.let { api.show.invoke(it, true) }
            hiddenSlice = null
        }

        private fun stop() {
            view.viewTreeObserver.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(this)
            receiver?.let { runCatching { context.unregisterReceiver(it) } }
            receiver = null
            state = DeviceControlsState()
            runCatching { clearGroup() }
        }

        private inline fun guarded(block: () -> Unit) {
            try { block() } catch (t: Throwable) {
                stop()
                XLog.e("无法在此版本设置中显示原生 AirPods 控件，保留系统入口", t)
            }
        }
    }
}
