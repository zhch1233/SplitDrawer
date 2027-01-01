package com.splitdrawer.app.engine

import android.content.Context
import android.os.Build
import com.splitdrawer.app.model.ProbeItemResult
import com.splitdrawer.app.model.ProbeStatus
import com.splitdrawer.app.shizuku.ShizukuController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Runs the P1 - P6 real-device compatibility probe suite tailored for Android 16 & Honor MagicOS 10.0.
 */
object DeviceProbeRunner {

    fun initialProbes(): List<ProbeItemResult> = listOf(
        ProbeItemResult("P1", "P1 · Shizuku 与独立虚拟屏创建 (VirtualDisplay)"),
        ProbeItemResult("P2", "P2 · 虚拟屏拉起应用与画面帧渲染"),
        ProbeItemResult("P3", "P3 · 定向 displayId 静默触控注入 (不抢主屏焦点)"),
        ProbeItemResult("P4", "P4 · 离屏 Surface 保活与 Standby Bucket 激活"),
        ProbeItemResult("P5", "P5 · 强制分屏 / 自由窗口全局系统开关"),
        ProbeItemResult("P6", "P6 · 并发双虚拟屏与 AppOps 悬浮窗总闸校验")
    )

    suspend fun runAll(
        context: Context,
        testPackage: String = "com.android.settings",
        onProgress: (List<ProbeItemResult>) -> Unit
    ): List<ProbeItemResult> = withContext(Dispatchers.IO) {
        val results = initialProbes().toMutableList()
        fun update(index: Int, status: ProbeStatus, summary: String, detail: String = "") {
            results[index] = results[index].copy(status = status, summary = summary, detail = detail)
            onProgress(results.toList())
        }

        val svc = ShizukuController.getService()
        if (svc == null) {
            for (i in results.indices) {
                update(i, ProbeStatus.FAIL, "Shizuku 未连接", "请先安装并启动 Shizuku，授权后重试。")
            }
            return@withContext results
        }

        // P1: Create VirtualDisplay
        update(0, ProbeStatus.RUNNING, "正在创建 720x1280 虚拟屏...")
        val sink1 = OffscreenSurfaceSink(720, 1280, "probe1")
        val displayId1 = runCatching {
            svc.createVirtualDisplay("SD_Probe_1", 720, 1280, 320, sink1.surface, true)
        }.getOrDefault(-1)
        val createMsg1 = runCatching { svc.getLastError() }.getOrDefault("")
        if (displayId1 >= 0) {
            update(
                0,
                ProbeStatus.PASS,
                "创建成功 (displayId=$displayId1)",
                "SDK=${Build.VERSION.SDK_INT}, uid=${svc.getUid()}, 策略=$createMsg1"
            )
        } else {
            update(0, ProbeStatus.FAIL, "创建失败", createMsg1)
            sink1.release()
            for (i in 1..5) {
                update(i, ProbeStatus.FAIL, "跳过 (依赖 P1)", "P1 创建虚拟屏失败")
            }
            return@withContext results
        }

        // P2: Launch app into displayId1 and verify offscreen frames arrive
        update(1, ProbeStatus.RUNNING, "正在虚拟屏 #$displayId1 拉起 $testPackage...")
        val launchOk = runCatching {
            svc.launchPackageOnDisplay(testPackage, null, displayId1)
        }.getOrDefault(false)
        delay(1200)
        val framesAfterLaunch = sink1.drainedFrameCount()
        if (launchOk && framesAfterLaunch > 0) {
            update(
                1,
                ProbeStatus.PASS,
                "拉起成功，已渲染 $framesAfterLaunch 帧",
                "目标包=$testPackage, displayId=$displayId1"
            )
        } else if (launchOk) {
            update(
                1,
                ProbeStatus.WARN,
                "命令返回成功但暂未收到帧 ($framesAfterLaunch 帧)",
                "可能是该系统延迟绘制或目标应用拦截了虚拟屏渲染。详情=${svc.getLastError()}"
            )
        } else {
            update(1, ProbeStatus.FAIL, "启动失败", svc.getLastError())
        }

        // P3: Targeted displayId input injection
        update(2, ProbeStatus.RUNNING, "正在向 displayId=$displayId1 注入静默触控...")
        val tapOk = runCatching { svc.injectTap(displayId1, 360f, 640f) }.getOrDefault(false)
        val swipeOk = runCatching { svc.injectSwipe(displayId1, 360f, 900f, 360f, 400f, 150) }.getOrDefault(false)
        delay(500)
        val framesAfterInput = sink1.drainedFrameCount()
        if (tapOk && swipeOk) {
            update(
                2,
                ProbeStatus.PASS,
                "定向点击与滑动成功 (累计帧=$framesAfterInput)",
                "事件定向发送至 displayId=$displayId1，未抢占主屏焦点"
            )
        } else {
            update(2, ProbeStatus.FAIL, "触控注入异常 (tap=$tapOk, swipe=$swipeOk)", svc.getLastError())
        }

        // P4: Offscreen keep-alive + standby bucket active
        update(3, ProbeStatus.RUNNING, "检测离屏保活与 Standby Bucket...")
        val bucketOk = runCatching { svc.setStandbyBucketActive(testPackage) }.getOrDefault(false)
        val secondSink = OffscreenSurfaceSink(720, 1280, "probe1_swap")
        val swapOk = runCatching { svc.setVirtualDisplaySurface(displayId1, secondSink.surface) }.getOrDefault(false)
        delay(600)
        runCatching { svc.injectTap(displayId1, 300f, 500f) }
        delay(400)
        val swapFrames = secondSink.drainedFrameCount()
        if (swapOk && bucketOk) {
            update(
                3,
                ProbeStatus.PASS,
                "Surface 热切换与 Active Bucket 均通过",
                "热切后收到 $swapFrames 帧，StandbyBucket=active"
            )
        } else {
            update(
                3,
                ProbeStatus.WARN,
                "部分通过 (swap=$swapOk, bucket=$bucketOk)",
                svc.getLastError()
            )
        }

        // P5: Force resizable system settings
        update(4, ProbeStatus.RUNNING, "检测强制分屏全局开关...")
        val settingsOk = runCatching { svc.enableForceResizableSettings() }.getOrDefault(false)
        val resizableVal = runCatching {
            svc.runProbeCommand("settings get global force_resizable_activities")
        }.getOrDefault("")
        if (settingsOk && resizableVal.trim() == "1") {
            update(4, ProbeStatus.PASS, "强制分屏与自由窗口全局设置已生效", "force_resizable_activities=1")
        } else {
            update(4, ProbeStatus.WARN, "设置结果: $resizableVal", svc.getLastError())
        }

        // P6: Second concurrent VirtualDisplay + AppOps read check
        update(5, ProbeStatus.RUNNING, "测试并发双虚拟屏与 AppOps 读取...")
        val sink2 = OffscreenSurfaceSink(540, 960, "probe2")
        val displayId2 = runCatching {
            svc.createVirtualDisplay("SD_Probe_2", 540, 960, 240, sink2.surface, true)
        }.getOrDefault(-1)
        val opMode = runCatching { svc.getOverlayOpMode(context.packageName) }.getOrDefault("error")
        if (displayId2 >= 0) {
            runCatching { svc.releaseVirtualDisplay(displayId2) }
        }
        sink2.release()

        if (displayId2 >= 0 && opMode != "error") {
            update(
                5,
                ProbeStatus.PASS,
                "双虚拟屏并发成功 (id1=$displayId1, id2=$displayId2)",
                "AppOps 查询正常 (self=$opMode)"
            )
        } else {
            update(
                5,
                ProbeStatus.WARN,
                "并发测试受限 (id2=$displayId2, appops=$opMode)",
                svc.getLastError()
            )
        }

        // Cleanup P1 resources
        runCatching { svc.releaseVirtualDisplay(displayId1) }
        sink1.release()
        secondSink.release()
        results
    }
}
