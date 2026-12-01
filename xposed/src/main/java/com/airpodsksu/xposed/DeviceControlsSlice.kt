@file:Suppress("DEPRECATION") // Target Pixel Bluetooth device details still consumes framework Slices.

package com.airpodsksu.xposed

import android.Manifest
import android.app.PendingIntent
import android.app.slice.Slice
import android.app.slice.SliceProvider
import android.app.slice.SliceSpec
import android.bluetooth.BluetoothAdapter
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log

/** Pixel turns each immediate child slice into a native Settings preference. */
class DeviceControlsSlice : SliceProvider(Manifest.permission.BLUETOOTH_PRIVILEGED) {
    private val main = Handler(Looper.getMainLooper())
    // Provider callbacks can run on different Binder threads. Do not persist addresses or readings.
    private val requested = object : LinkedHashMap<String, List<ModeRow>?>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<ModeRow>?>) = size > 8
    }
    private var listening = false // main-thread only

    override fun onCreate() = true

    override fun onBindSlice(sliceUri: Uri, supportedSpecs: Set<SliceSpec>): Slice? {
        val address = addressOf(sliceUri) ?: return null
        val ctx = context ?: return null
        val spec = listSpecs.firstOrNull { candidate -> supportedSpecs.any { it.canRender(candidate) } }
        if (spec == null) {
            Log.w("AirPodsXposed", "设置页请求控件 Slice，但不支持列表格式: $supportedSpecs")
            return null
        }
        val rows = synchronized(requested) {
            if (!requested.containsKey(address)) requested[address] = null
            requested[address].orEmpty()
        }
        Log.i("AirPodsXposed", "设置页绑定控件 Slice，当前模式行 ${rows.size} 个")
        // Do not block a slice bind (or use the caller's Binder identity) for a SystemUI round trip.
        main.post {
            if (!listening) {
                ctx.observeControls { target, state ->
                    val newRows = state.modeRows()
                    val changed = synchronized(requested) {
                        if (!requested.containsKey(target) || requested[target].orEmpty() == newRows) false
                        else { requested[target] = newRows; true }
                    }
                    if (changed) ctx.contentResolver.notifyChange(uri(target), null, 0)
                }
                listening = true
            }
            ctx.queryControls(address)
        }

        val root = Slice.Builder(sliceUri, spec)
        for (row in rows) {
            val pick = Intent(ModeActionActivity.ACTION, uri(address), ctx, ModeActionActivity::class.java)
                .putExtra(ModeActionActivity.EXTRA_MODE, row.mode.name)
            // Extras are not part of PendingIntent identity: distinguish every mode by request code.
            val icon = when (row.status) {
                ModeRowStatus.CURRENT -> android.R.drawable.radiobutton_on_background
                ModeRowStatus.AVAILABLE -> android.R.drawable.radiobutton_off_background
            }
            addRow(root, ctx, row.mode.labelZh, row.status.subtitle, pick, row.mode.ordinal + 1, icon)
        }
        // Slice-only hosts support mode actions, not our inline switch/slider layout.
        // Never substitute a shortcut which takes the user away from Bluetooth details.
        return root.build()
    }

    override fun onSliceUnpinned(sliceUri: Uri) {
        addressOf(sliceUri)?.let { synchronized(requested) { requested.remove(it) } }
    }

    private fun addRow(
        root: Slice.Builder, ctx: Context, title: String, subtitle: String, intent: Intent, id: Int, icon: Int,
    ) {
        val row = Slice.Builder(root).addHints(listOf(Slice.HINT_LIST_ITEM))
        val pending = PendingIntent.getActivity(ctx, id, intent, PendingIntent.FLAG_IMMUTABLE)
        val actionContent = Slice.Builder(row)
            .addHints(listOf(Slice.HINT_SHORTCUT, Slice.HINT_TITLE))
            .addIcon(Icon.createWithResource("android", icon), null, emptyList())
            .addText(title, null, listOf(Slice.HINT_TITLE))
            .build()
        // This Settings controller needs text directly on the row, and an icon inside its action.
        row.addText(title, null, listOf(Slice.HINT_TITLE))
            .addText(subtitle, null, emptyList())
            .addAction(pending, actionContent, null)
        root.addSubSlice(row.build(), null)
    }

    companion object {
        private const val AUTHORITY = "com.airpodsksu.xposed.controls"
        const val URI_PREFIX = "content://$AUTHORITY/"
        private val listSpecs = listOf(SliceSpec("androidx.slice.LIST", 1), SliceSpec("androidx.app.slice.LIST", 1))

        fun uri(address: String): Uri = Uri.Builder()
            .scheme(ContentResolver.SCHEME_CONTENT)
            .authority(AUTHORITY)
            .appendPath("device")
            .appendPath(address)
            .build()

        fun addressOf(value: Uri?): String? {
            if (value == null || value.scheme != ContentResolver.SCHEME_CONTENT ||
                value.authority != AUTHORITY || value.query != null || value.fragment != null) return null
            val parts = value.pathSegments
            if (parts.size != 2 || parts.first() != "device") return null
            return parts[1].takeIf(BluetoothAdapter::checkBluetoothAddress)
        }
    }
}
