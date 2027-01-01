package com.splitdrawer.app.shizuku

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Looper
import android.os.Process
import androidx.annotation.Keep
import com.splitdrawer.app.engine.OffscreenSurfaceSink
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Direct `adb shell app_process` CLI entrypoint running under shell UID 2000 (identical to Shizuku).
 * Allows automated end-to-end verification of VirtualDisplay, launching, frame draining,
 * surface hot-swap, targeted input injection, and AppOps on any USB-connected device.
 */
@Keep
@SuppressLint("PrivateApi")
object ProbeCliMain {

    @JvmStatic
    fun main(args: Array<String>) {
        if (Looper.getMainLooper() == null) {
            @Suppress("DEPRECATION")
            Looper.prepareMainLooper()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { HiddenApiBypass.addHiddenApiExemptions("") }
        }

        val testPkg = args.firstOrNull()?.takeIf { it.isNotBlank() } ?: "com.android.settings"
        println("=== SplitDrawer Live Shell Probe (uid=${Process.myUid()}, sdk=${Build.VERSION.SDK_INT}) ===")

        val sysContext = resolveSystemContext()
        if (sysContext == null) {
            println("[FAIL] Could not acquire system Context via ActivityThread")
            kotlin.system.exitProcess(2)
        }

        val service = SplitDrawerUserService(sysContext)
        println("DIAG: ${service.getDiagnosticInfo()}")

        val sink1 = OffscreenSurfaceSink(720, 1280, "cli1")
        val id1 = service.createVirtualDisplay("SD_CLI_1", 720, 1280, 320, sink1.surface, true)
        println("P1 createVirtualDisplay: id=$id1, detail=${service.getLastError()}")
        if (id1 < 0) {
            sink1.release()
            kotlin.system.exitProcess(1)
        }

        val launchOk = service.launchPackageOnDisplay(testPkg, null, id1)
        Thread.sleep(1500)
        val frames1 = sink1.drainedFrameCount()
        println("P2 launchPackageOnDisplay($testPkg): ok=$launchOk, frames=$frames1, detail=${service.getLastError()}")

        val tapOk = service.injectTap(id1, 360f, 640f)
        val swipeOk = service.injectSwipe(id1, 360f, 900f, 360f, 400f, 150)
        Thread.sleep(600)
        val framesAfterInput = sink1.drainedFrameCount()
        println("P3 targetedInput(id=$id1): tap=$tapOk, swipe=$swipeOk, frames=$framesAfterInput, detail=${service.getLastError()}")

        val sinkSwap = OffscreenSurfaceSink(720, 1280, "cli1_swap")
        val swapOk = service.setVirtualDisplaySurface(id1, sinkSwap.surface)
        val bucketOk = service.setStandbyBucketActive(testPkg)
        service.injectTap(id1, 300f, 500f)
        Thread.sleep(600)
        println("P4 offscreenSwap+StandbyBucket: swap=$swapOk, bucket=$bucketOk, swapFrames=${sinkSwap.drainedFrameCount()}")

        val resizableOk = service.enableForceResizableSettings()
        val resizableVal = service.runProbeCommand("settings get global force_resizable_activities")
        println("P5 forceResizableSettings: ok=$resizableOk, force_resizable_activities=$resizableVal")

        val sink2 = OffscreenSurfaceSink(540, 960, "cli2")
        val id2 = service.createVirtualDisplay("SD_CLI_2", 540, 960, 240, sink2.surface, true)
        val opMode = service.getOverlayOpMode("com.splitdrawer.app")
        println("P6 dualVirtualDisplay+AppOps: id2=$id2, selfOverlayOp=$opMode, detail=${service.getLastError()}")

        if (id2 >= 0) service.releaseVirtualDisplay(id2)
        service.releaseVirtualDisplay(id1)
        sink2.release()
        sinkSwap.release()
        sink1.release()
        println("=== Probe Complete ===")
        kotlin.system.exitProcess(0)
    }

    private fun resolveSystemContext(): Context? = runCatching {
        val atClass = Class.forName("android.app.ActivityThread")
        val at = atClass.getMethod("systemMain").invoke(null)
        atClass.getMethod("getSystemContext").invoke(at) as? Context
    }.getOrNull()
}
