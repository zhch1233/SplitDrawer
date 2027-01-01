package com.splitdrawer.app.shizuku

import android.os.Binder
import android.os.IBinder
import android.os.IInterface
import android.os.Parcel
import android.view.Surface

/**
 * Manual Binder IPC interface (equivalent to AIDL) for Shizuku UserService.
 * Implemented directly in Kotlin to guarantee zero native aidl.exe dependency issues
 * on Windows workspaces containing non-ASCII paths.
 */
interface ISplitDrawerService : IInterface {

    fun destroy()
    fun registerClientToken(token: IBinder?)
    fun getUid(): Int
    fun getPid(): Int
    fun getDiagnosticInfo(): String

    fun createVirtualDisplay(
        name: String?,
        width: Int,
        height: Int,
        densityDpi: Int,
        surface: Surface?,
        preferTrusted: Boolean
    ): Int

    fun setVirtualDisplaySurface(displayId: Int, surface: Surface?): Boolean
    fun resizeVirtualDisplay(displayId: Int, width: Int, height: Int, densityDpi: Int): Boolean
    fun releaseVirtualDisplay(displayId: Int): Boolean
    fun getLastError(): String

    fun enableForceResizableSettings(): Boolean
    fun launchPackageOnDisplay(packageName: String?, componentName: String?, displayId: Int): Boolean
    fun setStandbyBucketActive(packageName: String?): Boolean

    fun injectMotionEvent(
        displayId: Int,
        action: Int,
        x: Float,
        y: Float,
        downTime: Long,
        eventTime: Long
    ): Boolean

    fun injectTap(displayId: Int, x: Float, y: Float): Boolean
    fun injectSwipe(displayId: Int, x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Int): Boolean
    fun injectKeyEvent(displayId: Int, keyCode: Int): Boolean
    fun injectKeyEventWithMeta(displayId: Int, keyCode: Int, metaState: Int): Boolean
    fun injectText(displayId: Int, text: String?): Boolean

    fun getOverlayOpMode(packageName: String?): String
    fun setOverlayOpMode(packageName: String?, allow: Boolean): Boolean
    fun runProbeCommand(command: String?): String
    fun hasActiveTaskOnDisplay(displayId: Int): Boolean

    abstract class Stub : Binder(), ISplitDrawerService {

        init {
            attachInterface(this, DESCRIPTOR)
        }

        override fun asBinder(): IBinder = this

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(DESCRIPTOR)
                return true
            }
            return when (code) {
                TRANSACTION_DESTROY -> {
                    data.enforceInterface(DESCRIPTOR)
                    destroy()
                    reply?.writeNoException()
                    true
                }
                TRANSACTION_REGISTER_TOKEN -> {
                    data.enforceInterface(DESCRIPTOR)
                    val token = data.readStrongBinder()
                    registerClientToken(token)
                    reply?.writeNoException()
                    true
                }
                TRANSACTION_GET_UID -> {
                    data.enforceInterface(DESCRIPTOR)
                    val res = getUid()
                    reply?.writeNoException()
                    reply?.writeInt(res)
                    true
                }
                TRANSACTION_GET_PID -> {
                    data.enforceInterface(DESCRIPTOR)
                    val res = getPid()
                    reply?.writeNoException()
                    reply?.writeInt(res)
                    true
                }
                TRANSACTION_GET_DIAG -> {
                    data.enforceInterface(DESCRIPTOR)
                    val res = getDiagnosticInfo()
                    reply?.writeNoException()
                    reply?.writeString(res)
                    true
                }
                TRANSACTION_CREATE_VD -> {
                    data.enforceInterface(DESCRIPTOR)
                    val name = data.readString()
                    val width = data.readInt()
                    val height = data.readInt()
                    val dpi = data.readInt()
                    val surface = if (data.readInt() != 0) Surface.CREATOR.createFromParcel(data) else null
                    val preferTrusted = data.readInt() != 0
                    val res = createVirtualDisplay(name, width, height, dpi, surface, preferTrusted)
                    reply?.writeNoException()
                    reply?.writeInt(res)
                    true
                }
                TRANSACTION_SET_SURFACE -> {
                    data.enforceInterface(DESCRIPTOR)
                    val displayId = data.readInt()
                    val surface = if (data.readInt() != 0) Surface.CREATOR.createFromParcel(data) else null
                    val res = setVirtualDisplaySurface(displayId, surface)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    true
                }
                TRANSACTION_RESIZE_VD -> {
                    data.enforceInterface(DESCRIPTOR)
                    val displayId = data.readInt()
                    val width = data.readInt()
                    val height = data.readInt()
                    val dpi = data.readInt()
                    val res = resizeVirtualDisplay(displayId, width, height, dpi)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    true
                }
                TRANSACTION_RELEASE_VD -> {
                    data.enforceInterface(DESCRIPTOR)
                    val displayId = data.readInt()
                    val res = releaseVirtualDisplay(displayId)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    true
                }
                TRANSACTION_GET_LAST_ERROR -> {
                    data.enforceInterface(DESCRIPTOR)
                    val res = getLastError()
                    reply?.writeNoException()
                    reply?.writeString(res)
                    true
                }
                TRANSACTION_FORCE_RESIZABLE -> {
                    data.enforceInterface(DESCRIPTOR)
                    val res = enableForceResizableSettings()
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    true
                }
                TRANSACTION_LAUNCH_PKG -> {
                    data.enforceInterface(DESCRIPTOR)
                    val pkg = data.readString()
                    val comp = data.readString()
                    val displayId = data.readInt()
                    val res = launchPackageOnDisplay(pkg, comp, displayId)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    true
                }
                TRANSACTION_STANDBY_ACTIVE -> {
                    data.enforceInterface(DESCRIPTOR)
                    val pkg = data.readString()
                    val res = setStandbyBucketActive(pkg)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    true
                }
                TRANSACTION_INJECT_MOTION -> {
                    data.enforceInterface(DESCRIPTOR)
                    val displayId = data.readInt()
                    val action = data.readInt()
                    val x = data.readFloat()
                    val y = data.readFloat()
                    val downTime = data.readLong()
                    val eventTime = data.readLong()
                    val res = injectMotionEvent(displayId, action, x, y, downTime, eventTime)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    true
                }
                TRANSACTION_INJECT_TAP -> {
                    data.enforceInterface(DESCRIPTOR)
                    val displayId = data.readInt()
                    val x = data.readFloat()
                    val y = data.readFloat()
                    val res = injectTap(displayId, x, y)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    true
                }
                TRANSACTION_INJECT_SWIPE -> {
                    data.enforceInterface(DESCRIPTOR)
                    val displayId = data.readInt()
                    val x1 = data.readFloat()
                    val y1 = data.readFloat()
                    val x2 = data.readFloat()
                    val y2 = data.readFloat()
                    val durationMs = data.readInt()
                    val res = injectSwipe(displayId, x1, y1, x2, y2, durationMs)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    true
                }
                TRANSACTION_INJECT_KEY -> {
                    data.enforceInterface(DESCRIPTOR)
                    val displayId = data.readInt()
                    val keyCode = data.readInt()
                    val res = injectKeyEvent(displayId, keyCode)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    true
                }
                TRANSACTION_INJECT_TEXT -> {
                    data.enforceInterface(DESCRIPTOR)
                    val displayId = data.readInt()
                    val text = data.readString()
                    val res = injectText(displayId, text)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    true
                }
                TRANSACTION_GET_OVERLAY_OP -> {
                    data.enforceInterface(DESCRIPTOR)
                    val pkg = data.readString()
                    val res = getOverlayOpMode(pkg)
                    reply?.writeNoException()
                    reply?.writeString(res)
                    true
                }
                TRANSACTION_SET_OVERLAY_OP -> {
                    data.enforceInterface(DESCRIPTOR)
                    val pkg = data.readString()
                    val allow = data.readInt() != 0
                    val res = setOverlayOpMode(pkg, allow)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    true
                }
                TRANSACTION_RUN_PROBE -> {
                    data.enforceInterface(DESCRIPTOR)
                    val cmd = data.readString()
                    val res = runProbeCommand(cmd)
                    reply?.writeNoException()
                    reply?.writeString(res)
                    true
                }
                TRANSACTION_HAS_ACTIVE_TASK -> {
                    data.enforceInterface(DESCRIPTOR)
                    val displayId = data.readInt()
                    val res = hasActiveTaskOnDisplay(displayId)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    true
                }
                TRANSACTION_INJECT_KEY_META -> {
                    data.enforceInterface(DESCRIPTOR)
                    val displayId = data.readInt()
                    val keyCode = data.readInt()
                    val metaState = data.readInt()
                    val res = injectKeyEventWithMeta(displayId, keyCode, metaState)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    true
                }
                else -> super.onTransact(code, data, reply, flags)
            }
        }

        private class Proxy(private val remote: IBinder) : ISplitDrawerService {
            override fun asBinder(): IBinder = remote

            private inline fun <T> transact(code: Int, write: (Parcel) -> Unit, read: (Parcel) -> T): T {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                return try {
                    data.writeInterfaceToken(DESCRIPTOR)
                    write(data)
                    remote.transact(code, data, reply, 0)
                    reply.readException()
                    read(reply)
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }

            override fun destroy() = transact(TRANSACTION_DESTROY, {}) {}
            override fun registerClientToken(token: IBinder?) =
                transact(TRANSACTION_REGISTER_TOKEN, { it.writeStrongBinder(token) }) {}
            override fun getUid(): Int = transact(TRANSACTION_GET_UID, {}) { it.readInt() }
            override fun getPid(): Int = transact(TRANSACTION_GET_PID, {}) { it.readInt() }
            override fun getDiagnosticInfo(): String =
                transact(TRANSACTION_GET_DIAG, {}) { it.readString().orEmpty() }

            override fun createVirtualDisplay(
                name: String?,
                width: Int,
                height: Int,
                densityDpi: Int,
                surface: Surface?,
                preferTrusted: Boolean
            ): Int = transact(
                TRANSACTION_CREATE_VD,
                { p ->
                    p.writeString(name)
                    p.writeInt(width)
                    p.writeInt(height)
                    p.writeInt(densityDpi)
                    if (surface != null) {
                        p.writeInt(1)
                        surface.writeToParcel(p, 0)
                    } else {
                        p.writeInt(0)
                    }
                    p.writeInt(if (preferTrusted) 1 else 0)
                },
                { it.readInt() }
            )

            override fun setVirtualDisplaySurface(displayId: Int, surface: Surface?): Boolean = transact(
                TRANSACTION_SET_SURFACE,
                { p ->
                    p.writeInt(displayId)
                    if (surface != null) {
                        p.writeInt(1)
                        surface.writeToParcel(p, 0)
                    } else {
                        p.writeInt(0)
                    }
                },
                { it.readInt() != 0 }
            )

            override fun resizeVirtualDisplay(displayId: Int, width: Int, height: Int, densityDpi: Int): Boolean =
                transact(
                    TRANSACTION_RESIZE_VD,
                    { p ->
                        p.writeInt(displayId)
                        p.writeInt(width)
                        p.writeInt(height)
                        p.writeInt(densityDpi)
                    },
                    { it.readInt() != 0 }
                )

            override fun releaseVirtualDisplay(displayId: Int): Boolean =
                transact(TRANSACTION_RELEASE_VD, { it.writeInt(displayId) }, { it.readInt() != 0 })

            override fun getLastError(): String =
                transact(TRANSACTION_GET_LAST_ERROR, {}) { it.readString().orEmpty() }

            override fun enableForceResizableSettings(): Boolean =
                transact(TRANSACTION_FORCE_RESIZABLE, {}) { it.readInt() != 0 }

            override fun launchPackageOnDisplay(
                packageName: String?,
                componentName: String?,
                displayId: Int
            ): Boolean = transact(
                TRANSACTION_LAUNCH_PKG,
                { p ->
                    p.writeString(packageName)
                    p.writeString(componentName)
                    p.writeInt(displayId)
                },
                { it.readInt() != 0 }
            )

            override fun setStandbyBucketActive(packageName: String?): Boolean =
                transact(TRANSACTION_STANDBY_ACTIVE, { it.writeString(packageName) }, { it.readInt() != 0 })

            override fun injectMotionEvent(
                displayId: Int,
                action: Int,
                x: Float,
                y: Float,
                downTime: Long,
                eventTime: Long
            ): Boolean = transact(
                TRANSACTION_INJECT_MOTION,
                { p ->
                    p.writeInt(displayId)
                    p.writeInt(action)
                    p.writeFloat(x)
                    p.writeFloat(y)
                    p.writeLong(downTime)
                    p.writeLong(eventTime)
                },
                { it.readInt() != 0 }
            )

            override fun injectTap(displayId: Int, x: Float, y: Float): Boolean = transact(
                TRANSACTION_INJECT_TAP,
                { p ->
                    p.writeInt(displayId)
                    p.writeFloat(x)
                    p.writeFloat(y)
                },
                { it.readInt() != 0 }
            )

            override fun injectSwipe(
                displayId: Int,
                x1: Float,
                y1: Float,
                x2: Float,
                y2: Float,
                durationMs: Int
            ): Boolean = transact(
                TRANSACTION_INJECT_SWIPE,
                { p ->
                    p.writeInt(displayId)
                    p.writeFloat(x1)
                    p.writeFloat(y1)
                    p.writeFloat(x2)
                    p.writeFloat(y2)
                    p.writeInt(durationMs)
                },
                { it.readInt() != 0 }
            )

            override fun injectKeyEvent(displayId: Int, keyCode: Int): Boolean = transact(
                TRANSACTION_INJECT_KEY,
                { p ->
                    p.writeInt(displayId)
                    p.writeInt(keyCode)
                },
                { it.readInt() != 0 }
            )

            override fun injectKeyEventWithMeta(displayId: Int, keyCode: Int, metaState: Int): Boolean = transact(
                TRANSACTION_INJECT_KEY_META,
                { p ->
                    p.writeInt(displayId)
                    p.writeInt(keyCode)
                    p.writeInt(metaState)
                },
                { it.readInt() != 0 }
            )

            override fun injectText(displayId: Int, text: String?): Boolean = transact(
                TRANSACTION_INJECT_TEXT,
                { p ->
                    p.writeInt(displayId)
                    p.writeString(text)
                },
                { it.readInt() != 0 }
            )

            override fun getOverlayOpMode(packageName: String?): String =
                transact(TRANSACTION_GET_OVERLAY_OP, { it.writeString(packageName) }, { it.readString().orEmpty() })

            override fun setOverlayOpMode(packageName: String?, allow: Boolean): Boolean = transact(
                TRANSACTION_SET_OVERLAY_OP,
                { p ->
                    p.writeString(packageName)
                    p.writeInt(if (allow) 1 else 0)
                },
                { it.readInt() != 0 }
            )

            override fun runProbeCommand(command: String?): String =
                transact(TRANSACTION_RUN_PROBE, { it.writeString(command) }, { it.readString().orEmpty() })

            override fun hasActiveTaskOnDisplay(displayId: Int): Boolean =
                transact(TRANSACTION_HAS_ACTIVE_TASK, { it.writeInt(displayId) }, { it.readInt() != 0 })
        }

        companion object {
            const val DESCRIPTOR = "com.splitdrawer.app.shizuku.ISplitDrawerService"

            private const val TRANSACTION_DESTROY = FIRST_CALL_TRANSACTION + 0
            private const val TRANSACTION_GET_UID = FIRST_CALL_TRANSACTION + 1
            private const val TRANSACTION_GET_PID = FIRST_CALL_TRANSACTION + 2
            private const val TRANSACTION_GET_DIAG = FIRST_CALL_TRANSACTION + 3
            private const val TRANSACTION_CREATE_VD = FIRST_CALL_TRANSACTION + 4
            private const val TRANSACTION_SET_SURFACE = FIRST_CALL_TRANSACTION + 5
            private const val TRANSACTION_RESIZE_VD = FIRST_CALL_TRANSACTION + 6
            private const val TRANSACTION_RELEASE_VD = FIRST_CALL_TRANSACTION + 7
            private const val TRANSACTION_GET_LAST_ERROR = FIRST_CALL_TRANSACTION + 8
            private const val TRANSACTION_FORCE_RESIZABLE = FIRST_CALL_TRANSACTION + 9
            private const val TRANSACTION_LAUNCH_PKG = FIRST_CALL_TRANSACTION + 10
            private const val TRANSACTION_STANDBY_ACTIVE = FIRST_CALL_TRANSACTION + 11
            private const val TRANSACTION_INJECT_MOTION = FIRST_CALL_TRANSACTION + 12
            private const val TRANSACTION_INJECT_TAP = FIRST_CALL_TRANSACTION + 13
            private const val TRANSACTION_INJECT_SWIPE = FIRST_CALL_TRANSACTION + 14
            private const val TRANSACTION_INJECT_KEY = FIRST_CALL_TRANSACTION + 15
            private const val TRANSACTION_INJECT_TEXT = FIRST_CALL_TRANSACTION + 16
            private const val TRANSACTION_GET_OVERLAY_OP = FIRST_CALL_TRANSACTION + 17
            private const val TRANSACTION_SET_OVERLAY_OP = FIRST_CALL_TRANSACTION + 18
            private const val TRANSACTION_RUN_PROBE = FIRST_CALL_TRANSACTION + 19
            private const val TRANSACTION_HAS_ACTIVE_TASK = FIRST_CALL_TRANSACTION + 20
            private const val TRANSACTION_INJECT_KEY_META = FIRST_CALL_TRANSACTION + 21
            private const val TRANSACTION_REGISTER_TOKEN = FIRST_CALL_TRANSACTION + 22

            fun asInterface(binder: IBinder?): ISplitDrawerService? {
                if (binder == null) return null
                val local = binder.queryLocalInterface(DESCRIPTOR)
                return if (local is ISplitDrawerService) local else Proxy(binder)
            }
        }
    }
}
