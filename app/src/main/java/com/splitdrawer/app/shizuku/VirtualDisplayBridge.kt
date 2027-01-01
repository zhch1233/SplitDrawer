package com.splitdrawer.app.shizuku

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Surface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/**
 * Resilient VirtualDisplay manager designed to run inside Shizuku UserService (shell UID 2000 or root UID 0)
 * across Android 12 - 16 (API 31 - 36).
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
class VirtualDisplayBridge(private val baseContext: Context) {

    private data class ManagedDisplay(
        val displayId: Int,
        val virtualDisplay: VirtualDisplay?,
        val idmCallback: Any?,
        var currentSurface: Surface?,
        var width: Int,
        var height: Int,
        var densityDpi: Int
    )

    private val displays = ConcurrentHashMap<Int, ManagedDisplay>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val directExecutor = Executor { it.run() }

    @Volatile
    var lastError: String = ""
        private set

    private val shellPackageName: String
        get() = if (Process.myUid() == 0) "android" else "com.android.shell"

    private fun resolveShellContext(): Context {
        val pkg = shellPackageName
        return runCatching {
            baseContext.createPackageContext(
                pkg,
                Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY
            )
        }.getOrElse {
            object : ContextWrapper(baseContext) {
                override fun getPackageName(): String = pkg
                override fun getOpPackageName(): String = pkg
            }
        }
    }

    fun createVirtualDisplay(
        name: String,
        width: Int,
        height: Int,
        densityDpi: Int,
        surface: Surface?,
        preferTrusted: Boolean
    ): Int {
        val safeW = width.coerceIn(240, 2400)
        val safeH = height.coerceIn(240, 3200)
        val safeDpi = densityDpi.coerceIn(120, 640)

        val flagLadder = buildFlagLadder(preferTrusted)
        val errors = StringBuilder()

        // Path A: DisplayManager.createVirtualDisplay(VirtualDisplayConfig, ...) via shell Context
        val shellCtx = resolveShellContext()
        val displayManager = shellCtx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

        if (displayManager != null) {
            for ((index, flags) in flagLadder.withIndex()) {
                val res = tryCreateViaDisplayManager(
                    displayManager, name, safeW, safeH, safeDpi, surface, flags
                )
                if (res != null) {
                    val id = res.display.displayId
                    displays[id] = ManagedDisplay(id, res, null, surface, safeW, safeH, safeDpi)
                    lastError = "OK via DisplayManager (level=$index, flags=0x${flags.toString(16)})"
                    return id
                } else {
                    errors.append("DM[L$index/0x${flags.toString(16)}]: $lastError; ")
                }
            }
        }

        // Path B: Direct IDisplayManager.createVirtualDisplay reflection fallback
        for ((index, flags) in flagLadder.withIndex()) {
            val res = tryCreateViaIDisplayManager(name, safeW, safeH, safeDpi, surface, flags)
            if (res != null) {
                displays[res.displayId] = res
                lastError = "OK via IDisplayManager (level=$index, flags=0x${flags.toString(16)})"
                return res.displayId
            } else {
                errors.append("IDM[L$index/0x${flags.toString(16)}]: $lastError; ")
            }
        }

        lastError = errors.toString().ifBlank { "All VirtualDisplay strategies failed" }
        return -1
    }

    private fun buildFlagLadder(preferTrusted: Boolean): List<Int> {
        val base = VIRTUAL_DISPLAY_FLAG_PUBLIC or
            VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
            VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH or
            VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL

        val trustedFull = base or
            VIRTUAL_DISPLAY_FLAG_ROTATES_WITH_CONTENT or
            VIRTUAL_DISPLAY_FLAG_TRUSTED or
            VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP or
            VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED or
            if (Build.VERSION.SDK_INT >= 34) VIRTUAL_DISPLAY_FLAG_OWN_FOCUS else 0

        val trustedCompat = base or
            VIRTUAL_DISPLAY_FLAG_ROTATES_WITH_CONTENT or
            VIRTUAL_DISPLAY_FLAG_TRUSTED

        val publicTouch = base
        val minimal = VIRTUAL_DISPLAY_FLAG_PUBLIC or
            VIRTUAL_DISPLAY_FLAG_PRESENTATION or
            VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY

        return if (preferTrusted) {
            listOf(trustedFull, trustedCompat, publicTouch, minimal)
        } else {
            listOf(publicTouch, minimal)
        }
    }

    private fun buildVirtualDisplayConfig(
        name: String,
        width: Int,
        height: Int,
        densityDpi: Int,
        surface: Surface?,
        flags: Int
    ): Any {
        val builderClass = Class.forName("android.hardware.display.VirtualDisplayConfig\$Builder")
        val ctor = builderClass.getDeclaredConstructor(
            String::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        val builder = ctor.newInstance(name, width, height, densityDpi)
        builderClass.getMethod("setFlags", Int::class.javaPrimitiveType).invoke(builder, flags)
        if (surface != null) {
            builderClass.getMethod("setSurface", Surface::class.java).invoke(builder, surface)
        }
        return builderClass.getMethod("build").invoke(builder)!!
    }

    private fun tryCreateViaDisplayManager(
        dm: DisplayManager,
        name: String,
        width: Int,
        height: Int,
        densityDpi: Int,
        surface: Surface?,
        flags: Int
    ): VirtualDisplay? {
        return try {
            val configClass = Class.forName("android.hardware.display.VirtualDisplayConfig")
            val config = buildVirtualDisplayConfig(name, width, height, densityDpi, surface, flags)
            val method = dm.javaClass.methods.firstOrNull {
                it.name == "createVirtualDisplay" &&
                    it.parameterTypes.isNotEmpty() &&
                    it.parameterTypes[0] == configClass
            }
            if (method != null) {
                val args = Array<Any?>(method.parameterTypes.size) { i ->
                    when (i) {
                        0 -> config
                        else -> null
                    }
                }
                method.invoke(dm, *args) as? VirtualDisplay
            } else {
                dm.createVirtualDisplay(name, width, height, densityDpi, surface, flags)
            }
        } catch (t: Throwable) {
            val cause = t.cause ?: t
            lastError = "${cause.javaClass.simpleName}: ${cause.message}"
            null
        }
    }

    private fun tryCreateViaIDisplayManager(
        name: String,
        width: Int,
        height: Int,
        densityDpi: Int,
        surface: Surface?,
        flags: Int
    ): ManagedDisplay? {
        return try {
            val dmgClass = Class.forName("android.hardware.display.DisplayManagerGlobal")
            val dmg = dmgClass.getDeclaredMethod("getInstance").invoke(null)!!
            val dmField = dmgClass.getDeclaredField("mDm").apply { isAccessible = true }
            val idm = dmField.get(dmg)!!

            val config = buildVirtualDisplayConfig(name, width, height, densityDpi, surface, flags)
            val callback = createVirtualDisplayCallback()

            val createMethod = idm.javaClass.methods.firstOrNull {
                it.name == "createVirtualDisplay" && it.parameterTypes.size >= 4
            } ?: throw NoSuchMethodException("IDisplayManager.createVirtualDisplay not found")

            val args = Array<Any?>(createMethod.parameterTypes.size) { idx ->
                val pType = createMethod.parameterTypes[idx]
                when {
                    idx == 0 -> config
                    idx == 1 -> callback
                    pType == String::class.java -> shellPackageName
                    else -> null
                }
            }
            val displayId = (createMethod.invoke(idm, *args) as? Int) ?: -1
            if (displayId >= 0) {
                ManagedDisplay(displayId, null, callback, surface, width, height, densityDpi)
            } else {
                lastError = "IDisplayManager returned displayId=$displayId"
                null
            }
        } catch (t: Throwable) {
            val cause = t.cause ?: t
            lastError = "${cause.javaClass.simpleName}: ${cause.message}"
            null
        }
    }

    private fun createVirtualDisplayCallback(): Any {
        val cbClass = Class.forName("android.hardware.display.DisplayManagerGlobal\$VirtualDisplayCallback")
        for (ctor in cbClass.declaredConstructors) {
            ctor.isAccessible = true
            val params = ctor.parameterTypes
            if (params.size == 2) {
                val secondArg = when {
                    Executor::class.java.isAssignableFrom(params[1]) -> directExecutor
                    Handler::class.java.isAssignableFrom(params[1]) -> mainHandler
                    else -> null
                }
                return ctor.newInstance(null, secondArg)
            }
        }
        throw IllegalStateException("Unable to instantiate VirtualDisplayCallback")
    }

    private fun getIDisplayManager(): Any? = runCatching {
        val dmgClass = Class.forName("android.hardware.display.DisplayManagerGlobal")
        val dmg = dmgClass.getDeclaredMethod("getInstance").invoke(null)!!
        val dmField = dmgClass.getDeclaredField("mDm").apply { isAccessible = true }
        dmField.get(dmg)
    }.getOrNull()

    fun setSurface(displayId: Int, surface: Surface?): Boolean {
        val entry = displays[displayId] ?: return false
        return try {
            val prevSurface = entry.currentSurface
            val ok = if (entry.virtualDisplay != null) {
                entry.virtualDisplay.surface = surface
                true
            } else if (entry.idmCallback != null) {
                val idm = getIDisplayManager() ?: return false
                val method = idm.javaClass.methods.firstOrNull {
                    it.name == "setVirtualDisplaySurface" && it.parameterTypes.size == 2
                } ?: return false
                method.invoke(idm, entry.idmCallback, surface)
                true
            } else {
                false
            }
            if (ok) {
                entry.currentSurface = surface
                if (prevSurface != null && prevSurface !== surface) {
                    // Defer releasing old Surface wrapper slightly so SurfaceFlinger finishes async swap cleanly
                    mainHandler.postDelayed({
                        runCatching { prevSurface.release() }
                    }, 350L)
                }
            }
            ok
        } catch (t: Throwable) {
            lastError = "setSurface failed: ${(t.cause ?: t).message}"
            false
        }
    }

    fun resize(displayId: Int, width: Int, height: Int, densityDpi: Int): Boolean {
        val entry = displays[displayId] ?: return false
        val safeW = width.coerceIn(240, 2400)
        val safeH = height.coerceIn(240, 3200)
        val safeDpi = densityDpi.coerceIn(120, 640)
        return try {
            if (entry.virtualDisplay != null) {
                entry.virtualDisplay.resize(safeW, safeH, safeDpi)
            } else if (entry.idmCallback != null) {
                val idm = getIDisplayManager() ?: return false
                val method = idm.javaClass.methods.firstOrNull {
                    it.name == "resizeVirtualDisplay" && it.parameterTypes.size == 4
                } ?: return false
                method.invoke(idm, entry.idmCallback, safeW, safeH, safeDpi)
            } else {
                return false
            }
            entry.width = safeW
            entry.height = safeH
            entry.densityDpi = safeDpi
            true
        } catch (t: Throwable) {
            lastError = "resize failed: ${(t.cause ?: t).message}"
            false
        }
    }

    fun release(displayId: Int): Boolean {
        val entry = displays.remove(displayId) ?: return false
        return try {
            val ok = if (entry.virtualDisplay != null) {
                entry.virtualDisplay.release()
                true
            } else if (entry.idmCallback != null) {
                val idm = getIDisplayManager() ?: return false
                val method = idm.javaClass.methods.firstOrNull {
                    it.name == "releaseVirtualDisplay" && it.parameterTypes.size == 1
                } ?: return false
                method.invoke(idm, entry.idmCallback)
                true
            } else {
                false
            }
            entry.currentSurface?.let { runCatching { it.release() } }
            entry.currentSurface = null
            ok
        } catch (t: Throwable) {
            lastError = "release failed: ${(t.cause ?: t).message}"
            false
        }
    }

    fun releaseAll() {
        val ids = displays.keys.toList()
        for (id in ids) {
            release(id)
        }
    }

    companion object {
        private const val VIRTUAL_DISPLAY_FLAG_PUBLIC = 1 shl 0
        private const val VIRTUAL_DISPLAY_FLAG_PRESENTATION = 1 shl 1
        private const val VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY = 1 shl 3
        private const val VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH = 1 shl 6
        private const val VIRTUAL_DISPLAY_FLAG_ROTATES_WITH_CONTENT = 1 shl 7
        private const val VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
        private const val VIRTUAL_DISPLAY_FLAG_TRUSTED = 1 shl 10
        private const val VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP = 1 shl 11
        private const val VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED = 1 shl 12
        private const val VIRTUAL_DISPLAY_FLAG_OWN_FOCUS = 1 shl 14
    }
}
