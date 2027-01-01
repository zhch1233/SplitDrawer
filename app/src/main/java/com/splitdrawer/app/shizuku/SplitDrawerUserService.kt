package com.splitdrawer.app.shizuku

import android.content.Context
import android.os.Build
import android.os.Process
import android.view.KeyEvent
import android.view.Surface
import androidx.annotation.Keep
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.system.exitProcess

/**
 * Privileged UserService executed by Shizuku under shell (UID 2000) or root (UID 0).
 */
@Keep
class SplitDrawerUserService : ISplitDrawerService.Stub {

    private val virtualDisplayBridge: VirtualDisplayBridge
    private val inputBridge: InputInjectionBridge

    @Volatile
    private var lastErrorMessage: String = ""

    @Keep
    constructor() : this(resolveFallbackContext())

    @Keep
    constructor(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { HiddenApiBypass.addHiddenApiExemptions("") }
        }
        virtualDisplayBridge = VirtualDisplayBridge(context)
        inputBridge = InputInjectionBridge()
    }

    override fun destroy() {
        virtualDisplayBridge.releaseAll()
        exitProcess(0)
    }

    override fun getUid(): Int = Process.myUid()

    override fun getPid(): Int = Process.myPid()

    override fun getDiagnosticInfo(): String {
        return buildString {
            append("uid=").append(Process.myUid())
            append(", sdk=").append(Build.VERSION.SDK_INT)
            append(", release=").append(Build.VERSION.RELEASE)
            append(", manufacturer=").append(Build.MANUFACTURER)
            append(", inputReady=").append(inputBridge.isReady())
        }
    }

    override fun createVirtualDisplay(
        name: String?,
        width: Int,
        height: Int,
        densityDpi: Int,
        surface: Surface?,
        preferTrusted: Boolean
    ): Int {
        val safeName = (name ?: "SplitDrawerVD").take(48)
        val id = virtualDisplayBridge.createVirtualDisplay(
            safeName, width, height, densityDpi, surface, preferTrusted
        )
        lastErrorMessage = virtualDisplayBridge.lastError
        return id
    }

    override fun setVirtualDisplaySurface(displayId: Int, surface: Surface?): Boolean {
        val ok = virtualDisplayBridge.setSurface(displayId, surface)
        if (!ok) lastErrorMessage = virtualDisplayBridge.lastError
        return ok
    }

    override fun resizeVirtualDisplay(displayId: Int, width: Int, height: Int, densityDpi: Int): Boolean {
        val ok = virtualDisplayBridge.resize(displayId, width, height, densityDpi)
        if (!ok) lastErrorMessage = virtualDisplayBridge.lastError
        return ok
    }

    override fun releaseVirtualDisplay(displayId: Int): Boolean {
        val ok = virtualDisplayBridge.release(displayId)
        if (!ok) lastErrorMessage = virtualDisplayBridge.lastError
        return ok
    }

    override fun getLastError(): String = lastErrorMessage

    override fun enableForceResizableSettings(): Boolean {
        val cmds = listOf(
            arrayOf("settings", "put", "global", "force_resizable_activities", "1"),
            arrayOf("settings", "put", "global", "enable_freeform_support", "1"),
            arrayOf("settings", "put", "global", "enable_non_resizable_multi_window", "1")
        )
        var allOk = true
        for (cmd in cmds) {
            val res = execArgs(cmd)
            if (res.first != 0) {
                allOk = false
                lastErrorMessage = res.second
            }
        }
        return allOk
    }

    override fun launchPackageOnDisplay(
        packageName: String?,
        componentName: String?,
        displayId: Int
    ): Boolean {
        if (packageName.isNullOrBlank() || displayId < 0) return false
        if (!isValidPackageOrComponent(packageName)) {
            lastErrorMessage = "Invalid package name"
            return false
        }
        val args = if (!componentName.isNullOrBlank() && isValidPackageOrComponent(componentName)) {
            arrayOf(
                "am", "start",
                "--display", displayId.toString(),
                "--windowingMode", "1",
                "-f", "0x10200000",
                "-n", componentName
            )
        } else {
            arrayOf(
                "am", "start",
                "--display", displayId.toString(),
                "--windowingMode", "1",
                "-f", "0x10200000",
                "-a", "android.intent.action.MAIN",
                "-c", "android.intent.category.LAUNCHER",
                packageName
            )
        }
        val res = execArgs(args)
        if (res.first == 0 && !res.second.contains("Error:", ignoreCase = true)) {
            return true
        }
        // Fallback without --windowingMode (some OEMs reject explicit windowingMode on virtual displays)
        val fallbackArgs = if (!componentName.isNullOrBlank() && isValidPackageOrComponent(componentName)) {
            arrayOf("am", "start", "--display", displayId.toString(), "-n", componentName)
        } else {
            arrayOf(
                "am", "start",
                "--display", displayId.toString(),
                "-a", "android.intent.action.MAIN",
                "-c", "android.intent.category.LAUNCHER",
                packageName
            )
        }
        val fallbackRes = execArgs(fallbackArgs)
        lastErrorMessage = fallbackRes.second.ifBlank { res.second }
        return fallbackRes.first == 0 && !fallbackRes.second.contains("Error:", ignoreCase = true)
    }

    override fun setStandbyBucketActive(packageName: String?): Boolean {
        if (packageName.isNullOrBlank() || !isValidPackageOrComponent(packageName)) return false
        val res = execArgs(arrayOf("am", "set-standby-bucket", packageName, "active"))
        if (res.first != 0) lastErrorMessage = res.second
        return res.first == 0
    }

    override fun injectMotionEvent(
        displayId: Int,
        action: Int,
        x: Float,
        y: Float,
        downTime: Long,
        eventTime: Long
    ): Boolean {
        val ok = inputBridge.injectMotionEvent(displayId, action, x, y, downTime, eventTime)
        if (!ok) lastErrorMessage = inputBridge.lastError
        return ok
    }

    override fun injectTap(displayId: Int, x: Float, y: Float): Boolean {
        val ok = inputBridge.injectTap(displayId, x, y)
        if (ok) return true
        // Fallback via shell input command targeted at displayId
        val res = execArgs(
            arrayOf("input", "-d", displayId.toString(), "tap", x.toInt().toString(), y.toInt().toString())
        )
        lastErrorMessage = res.second.ifBlank { inputBridge.lastError }
        return res.first == 0
    }

    override fun injectSwipe(
        displayId: Int,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Int
    ): Boolean {
        val ok = inputBridge.injectSwipe(displayId, x1, y1, x2, y2, durationMs)
        if (ok) return true
        val res = execArgs(
            arrayOf(
                "input", "-d", displayId.toString(), "swipe",
                x1.toInt().toString(), y1.toInt().toString(),
                x2.toInt().toString(), y2.toInt().toString(),
                durationMs.coerceIn(50, 1500).toString()
            )
        )
        lastErrorMessage = res.second.ifBlank { inputBridge.lastError }
        return res.first == 0
    }

    override fun injectKeyEvent(displayId: Int, keyCode: Int): Boolean {
        return injectKeyEventWithMeta(displayId, keyCode, 0)
    }

    override fun injectKeyEventWithMeta(displayId: Int, keyCode: Int, metaState: Int): Boolean {
        val ok = inputBridge.injectKeyEvent(displayId, keyCode, metaState)
        if (ok) return true
        if (metaState == 0) {
            val res = execArgs(arrayOf("input", "-d", displayId.toString(), "keyevent", keyCode.toString()))
            lastErrorMessage = res.second.ifBlank { inputBridge.lastError }
            return res.first == 0
        }
        lastErrorMessage = inputBridge.lastError
        return false
    }

    override fun injectText(displayId: Int, text: String?): Boolean {
        if (text.isNullOrEmpty()) return false
        if (com.splitdrawer.app.engine.KeepAliveMath.isSimpleInputText(text)) {
            val res = execArgs(arrayOf("input", "-d", displayId.toString(), "text", text))
            if (res.first == 0) return true
            lastErrorMessage = res.second
        }
        return injectKeyEvent(displayId, KeyEvent.KEYCODE_PASTE)
    }

    override fun getOverlayOpMode(packageName: String?): String {
        if (packageName.isNullOrBlank() || !isValidPackageOrComponent(packageName)) return "invalid"
        val res = execArgs(arrayOf("appops", "get", packageName, "SYSTEM_ALERT_WINDOW"))
        val out = res.second.trim()
        return when {
            out.contains("allow", ignoreCase = true) -> "allow"
            out.contains("ignore", ignoreCase = true) -> "ignore"
            out.contains("deny", ignoreCase = true) -> "deny"
            out.contains("default", ignoreCase = true) -> "default"
            else -> out.ifBlank { "unknown" }
        }
    }

    override fun setOverlayOpMode(packageName: String?, allow: Boolean): Boolean {
        if (packageName.isNullOrBlank() || !isValidPackageOrComponent(packageName)) return false
        val mode = if (allow) "allow" else "ignore"
        val res = execArgs(arrayOf("appops", "set", packageName, "SYSTEM_ALERT_WINDOW", mode))
        if (res.first != 0) lastErrorMessage = res.second
        return res.first == 0
    }

    override fun runProbeCommand(command: String?): String {
        // Strict allow-list for read-only probe inspection commands
        val cmd = command?.trim().orEmpty()
        val allowed = listOf(
            "dumpsys display",
            "settings get global force_resizable_activities",
            "settings get global enable_freeform_support",
            "settings get global enable_non_resizable_multi_window"
        )
        if (cmd !in allowed) {
            return "DENIED: command not in probe allow-list"
        }
        val res = execArgs(cmd.split(" ").toTypedArray())
        return res.second.take(4000)
    }

    override fun hasActiveTaskOnDisplay(displayId: Int): Boolean {
        if (displayId < 0) return false
        val winRes = execArgs(arrayOf("dumpsys", "window", "displays"))
        if (winRes.first == 0 && winRes.second.isNotBlank()) {
            return com.splitdrawer.app.engine.KeepAliveMath.parseWindowDisplayHasFocusedApp(winRes.second, displayId)
        }
        val actRes = execArgs(arrayOf("dumpsys", "activity", "containers"))
        if (actRes.first != 0 || actRes.second.isBlank()) return true
        return com.splitdrawer.app.engine.KeepAliveMath.parseDisplayHasActivity(actRes.second, displayId)
    }

    private fun isValidPackageOrComponent(value: String): Boolean {
        return value.matches(Regex("^[a-zA-Z0-9_.$:/-]+$")) && !value.contains("..")
    }

    private fun execArgs(args: Array<String>): Pair<Int, String> {
        return try {
            val process = ProcessBuilder(*args)
                .redirectErrorStream(true)
                .start()
            val output = BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                reader.readText()
            }
            val code = process.waitFor()
            code to output.trim()
        } catch (t: Throwable) {
            -1 to "${t.javaClass.simpleName}: ${t.message}"
        }
    }

    companion object {
        @android.annotation.SuppressLint("PrivateApi")
        private fun resolveFallbackContext(): Context {
            val atClass = Class.forName("android.app.ActivityThread")
            val current = runCatching { atClass.getMethod("currentActivityThread").invoke(null) }.getOrNull()
                ?: atClass.getMethod("systemMain").invoke(null)
            return atClass.getMethod("getSystemContext").invoke(current) as Context
        }
    }
}
