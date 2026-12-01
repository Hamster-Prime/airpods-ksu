package com.airpodsksu.xposed

import android.Manifest
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import com.airpodsksu.overlay.AirPodsArt
import com.airpodsksu.overlay.MaterialColors
import java.io.File
import java.io.FileNotFoundException

/**
 * 运行在模块 APK 自己的进程里（不是 SystemUI），只读地提供耳机部件 PNG。
 *
 * 系统设置的「高级头部」用 MediaStore.Images.Media.getBitmap(contentResolver, uri)
 * 读取元数据 METADATA_UNTETHERED_{LEFT,RIGHT,CASE}_ICON / METADATA_MAIN_ICON 中的 URI，
 * SystemUI 侧把这些 URI 指向这里。URI 中带有 theme 参数，主题切换时 URI 变化，
 * 设置页的图标缓存会自动失效。
 *
 * content://com.airpodsksu.xposed.art/{left|right|case|main}?theme={light|dark}&v=N
 */
class ArtProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        // Whenever this process starts (Settings binding the controls, SystemUI's prepare call,
        // a broadcast), grant Settings every URI we may publish. This does not depend on
        // SystemUI's prepare call succeeding: the header retries a failed icon on each refresh.
        val ctx = context ?: return true
        Handler(Looper.getMainLooper()).post { grantAll(ctx, "进程启动") }
        return true
    }

    private fun grantAll(ctx: Context, why: String) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        runCatching {
            for (dark in listOf(false, true)) {
                for (part in PARTS) ctx.grantUriPermission(SETTINGS, Uri.parse(uri(part, dark)), flags)
                ctx.grantUriPermission(SYSTEM_UI, Uri.parse(uri("main", dark)), flags)
            }
        }.onSuccess { Log.i(TAG, "已授予设置页读取部件图标（$why）") }
            .onFailure { Log.e(TAG, "授予设置页读取部件图标失败（$why）", it) }
    }

    /**
     * Pixel Settings tries to *take* a persistable read grant before decoding. An exported,
     * readable provider alone is not enough: if the take throws, it leaves the whole cell
     * at alpha=.5 and never even requests the image. Grant as the owner before announcing
     * these exact URIs in device metadata. Caller cannot choose the URI or the recipient.
     */
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != PREPARE || arg !in setOf("light", "dark")) return null
        val ctx = requireNotNull(context)
        ctx.enforceCallingOrSelfPermission(Manifest.permission.BLUETOOTH_PRIVILEGED, PREPARE)
        val identity = Binder.clearCallingIdentity()
        try {
            val dark = arg == "dark"
            // Render every part first: a granted URI whose file cannot be opened would leave
            // Settings in the same dimmed, empty state as a missing grant.
            for (part in PARTS) cachedArtwork(ctx, part, dark)
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            for (part in PARTS) ctx.grantUriPermission(SETTINGS, Uri.parse(uri(part, dark)), flags)
            // The system Bluetooth panel can use the main icon from the same metadata.
            ctx.grantUriPermission(SYSTEM_UI, Uri.parse(uri("main", dark)), flags)
            Log.i(TAG, "已为设置页准备部件图标与读取授权（${arg}）")
            return Bundle().apply { putBoolean(READY, true) }
        } catch (t: Throwable) {
            Log.e(TAG, "准备设置页部件图标失败", t)
            return Bundle().apply { putBoolean(READY, false) }
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    override fun getType(uri: Uri): String? = part(uri)?.let { "image/png" }

    private fun part(uri: Uri): String? = uri.pathSegments.singleOrNull()?.takeIf { it in PARTS }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read-only")
        val part = part(uri) ?: throw FileNotFoundException("Unknown artwork")
        val dark = uri.getQueryParameter("theme") == "dark"
        val ctx = context ?: throw FileNotFoundException("no context")
        val file = try {
            cachedArtwork(ctx, part, dark)
        } catch (e: FileNotFoundException) {
            Log.e(TAG, "无法提供部件图标 $part", e)
            throw e
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    // Calls arrive on binder threads; only one writer may create a given cached file.
    @Synchronized
    private fun cachedArtwork(ctx: Context, part: String, dark: Boolean): File {
        val file = File(ctx.cacheDir, "art_v${ART_VERSION}_${part}_${if (dark) "dark" else "light"}.png")
        if (!file.exists()) {
            val bmp = render(part, lineColor(dark)) ?: throw FileNotFoundException("Unknown artwork $part")
            val tmp = File(ctx.cacheDir, file.name + ".tmp")
            try {
                val ok = tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                if (!ok || !tmp.renameTo(file)) throw FileNotFoundException("Could not cache artwork")
            } finally {
                bmp.recycle()
                tmp.delete()
            }
        }
        return file
    }

    private fun lineColor(dark: Boolean): Int {
        // 与设置页文字主色一致（Material You on-surface），随系统深浅色切换。
        val colors = runCatching { MaterialColors(requireNotNull(context)) }.getOrNull()
        return when {
            colors != null && colors.isDark == dark -> colors.onSurface
            dark -> 0xFFE3E3E3.toInt()
            else -> 0xFF1F1F1F.toInt()
        }
    }

    private fun render(part: String, color: Int): Bitmap? = when (part) {
        "left" -> AirPodsArt.renderComponent(AirPodsArt.Component.LEFT, SIZE, AirPodsArt.Style.LINE, color)
        "right" -> AirPodsArt.renderComponent(AirPodsArt.Component.RIGHT, SIZE, AirPodsArt.Style.LINE, color)
        "case" -> AirPodsArt.renderComponent(AirPodsArt.Component.CASE, SIZE, AirPodsArt.Style.LINE, color, paddingFraction = 0.14f)
        "main" -> AirPodsArt.renderPairIcon(SIZE, color)
        else -> null
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "com.airpodsksu.xposed.art"
        const val URI_PREFIX = "content://$AUTHORITY/"
        /** 图形改动时递增，使旧缓存与设置页缓存失效。 */
        const val ART_VERSION = 3
        private const val SIZE = 256
        private val PARTS = setOf("main", "left", "right", "case")
        private const val SETTINGS = "com.android.settings"
        private const val SYSTEM_UI = "com.android.systemui"
        private const val PREPARE = "prepare_settings_artwork"
        private const val READY = "ready"
        private const val TAG = "AirPodsXposed"

        internal fun prepare(resolver: ContentResolver, dark: Boolean): Boolean =
            resolver.call(AUTHORITY, PREPARE, if (dark) "dark" else "light", null)?.getBoolean(READY) == true

        fun uri(part: String, dark: Boolean): String =
            "content://$AUTHORITY/$part?theme=${if (dark) "dark" else "light"}&v=$ART_VERSION"
    }
}
