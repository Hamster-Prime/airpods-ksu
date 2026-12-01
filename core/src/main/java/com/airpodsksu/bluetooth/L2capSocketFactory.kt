package com.airpodsksu.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import com.airpodsksu.protocol.aap.AapCodec
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.InvocationTargetException

enum class L2capFailureReason(val messageZh: String) {
    OK("连接成功"),
    PERMISSION_DENIED("系统未授予此蓝牙操作的权限，请在设置检查授权与安装方式"),
    REFLECTION_UNAVAILABLE("系统限制了 L2CAP Socket 隐藏接口"),
    CHANNEL_UNAVAILABLE("未建立 AirPods 控制通道。请确认已连接音频并检查权限；本工具不会修改系统蓝牙栈"),
    TIMEOUT("L2CAP 握手或连接超时，请确认耳机已开盖/戴入且已连接音频"),
    IO_ERROR("L2CAP 连接 I/O 错误"),
}

data class L2capSocketResult(
    val socket: BluetoothSocket?,
    val strategyName: String,
    val failureReason: L2capFailureReason = L2capFailureReason.OK,
    val errorDetail: String? = null,
)

/**
 * AAP uses BR/EDR, not LE CoC. Android 17's public BluetoothSocketSettings
 * builder accepts only RFCOMM or LE (and LE PSM 128..255). Use the named
 * BluetoothDevice BR/EDR method used by CAPod if available on this ROM.
 * Do not guess BluetoothSocket constructors or reinterpret another transport.
 */
@SuppressLint("MissingPermission")
object L2capSocketFactory {
    private const val METHOD = "createInsecureL2capSocket"

    fun createSocket(device: BluetoothDevice): L2capSocketResult {
        fun lookup() = BluetoothDevice::class.java.getDeclaredMethod(METHOD, Int::class.javaPrimitiveType)
        return try {
            val method = try {
                lookup()
            } catch (e: NoSuchMethodException) {
                // Existing app-local CAPod compatibility path, only for this
                // API. Never initialize it in Application/Activity startup.
                if (!HiddenApiBypass.addHiddenApiExemptions("Landroid/bluetooth/BluetoothDevice;")) throw e
                lookup()
            }
            L2capSocketResult(method.invoke(device, AapCodec.AAP_PSM) as BluetoothSocket, METHOD)
        } catch (e: Exception) {
            val cause = (e as? InvocationTargetException)?.targetException ?: e
            L2capSocketResult(null, METHOD, classifyThrowable(cause), cause.javaClass.simpleName)
        } catch (e: LinkageError) {
            L2capSocketResult(null, METHOD, L2capFailureReason.REFLECTION_UNAVAILABLE, e.javaClass.simpleName)
        }
    }

    fun classifyThrowable(err: Throwable): L2capFailureReason {
        if (err is SecurityException) return L2capFailureReason.PERMISSION_DENIED
        if (err is ReflectiveOperationException || err is LinkageError)
            return L2capFailureReason.REFLECTION_UNAVAILABLE
        val msg = err.message.orEmpty()
        if (err is kotlinx.coroutines.TimeoutCancellationException || msg.contains("timeout", true) || msg.contains("timed out", true))
            return L2capFailureReason.TIMEOUT
        // Generic Bluetooth IO/peer close does not identify any particular AOSP bug.
        return L2capFailureReason.IO_ERROR
    }
}
