package com.splitdrawer.app.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.view.KeyEvent
import android.view.Surface
import com.splitdrawer.app.data.PreferencesStore
import com.splitdrawer.app.model.DrawerPreset
import com.splitdrawer.app.model.InstalledAppInfo
import com.splitdrawer.app.model.KeepAliveActionType
import com.splitdrawer.app.model.KeepAliveConfig
import com.splitdrawer.app.model.TaskDisplayMode
import com.splitdrawer.app.model.VirtualTask
import com.splitdrawer.app.shizuku.ShizukuController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Central orchestrator for active VirtualDisplay tasks, Surface hot-swapping,
 * preset combo launching, and per-task silent keep-alive heartbeats.
 */
object VirtualTaskManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Dedicated FIFO single-threaded dispatcher so touch DOWN/MOVE/UP events never reorder. */
    private val inputScope = CoroutineScope(
        SupervisorJob() + Executors.newSingleThreadExecutor { r ->
            Thread(r, "SplitDrawer-InputFIFO").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    )

    private val _tasks = MutableStateFlow<List<VirtualTask>>(emptyList())
    val tasks: StateFlow<List<VirtualTask>> = _tasks.asStateFlow()

    private val _drawerOpen = MutableStateFlow(false)
    val drawerOpen: StateFlow<Boolean> = _drawerOpen.asStateFlow()

    private val _oledVeilActive = MutableStateFlow(false)
    val oledVeilActive: StateFlow<Boolean> = _oledVeilActive.asStateFlow()

    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val offscreenSinks = ConcurrentHashMap<String, OffscreenSurfaceSink>()
    private val activeDisplaySurfaces = ConcurrentHashMap<String, Surface>()
    private val heartbeatJobs = ConcurrentHashMap<String, Job>()

    @Volatile
    private var resizableInitialized = false

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
    }

    fun setDrawerOpen(open: Boolean) {
        _drawerOpen.value = open
    }

    fun toggleDrawer() {
        _drawerOpen.value = !_drawerOpen.value
    }

    fun setOledVeilActive(active: Boolean) {
        _oledVeilActive.value = active
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun postBanner(message: String) {
        _statusBanner.value = message
    }

    fun queryLaunchableApps(context: Context): List<InstalledAppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        return activities
            .asSequence()
            .filter { it.activityInfo.packageName != context.packageName }
            .map { info ->
                val pkg = info.activityInfo.packageName
                val act = info.activityInfo.name
                InstalledAppInfo(
                    packageName = pkg,
                    label = info.loadLabel(pm)?.toString().orEmpty().ifBlank { pkg },
                    componentName = "$pkg/$act"
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    suspend fun launchTask(
        context: Context,
        app: InstalledAppInfo,
        initialMode: TaskDisplayMode = TaskDisplayMode.EXPANDED,
        width: Int = 720,
        height: Int = 1280,
        densityDpi: Int = 320
    ): Result<VirtualTask> = withContext(Dispatchers.IO) {
        val svc = ShizukuController.getService()
            ?: return@withContext Result.failure(IllegalStateException("Shizuku 未连接，请先授权并启动 Shizuku"))

        // If this app is already running in a virtual display, simply bring it to the requested mode
        val existing = _tasks.value.firstOrNull { it.packageName == app.packageName }
        if (existing != null) {
            setTaskMode(existing.taskId, initialMode)
            return@withContext Result.success(existing.copy(mode = initialMode))
        }

        if (!resizableInitialized) {
            runCatching { svc.enableForceResizableSettings() }
            resizableInitialized = true
        }

        val taskId = UUID.randomUUID().toString().take(8)
        val sink = OffscreenSurfaceSink(width, height, tag = taskId)
        val displayId = runCatching {
            svc.createVirtualDisplay(
                "SD_${app.packageName.takeLast(16)}_$taskId",
                width,
                height,
                densityDpi,
                sink.surface,
                true
            )
        }.getOrElse {
            sink.release()
            return@withContext Result.failure(it)
        }

        if (displayId < 0) {
            val err = runCatching { svc.getLastError() }.getOrDefault("创建虚拟屏失败")
            sink.release()
            return@withContext Result.failure(IllegalStateException("创建虚拟屏失败: $err"))
        }

        offscreenSinks[taskId] = sink

        val launched = runCatching {
            svc.launchPackageOnDisplay(app.packageName, app.componentName, displayId)
        }.getOrDefault(false)

        if (!launched) {
            val err = runCatching { svc.getLastError() }.getOrDefault("启动应用失败")
            runCatching { svc.releaseVirtualDisplay(displayId) }
            offscreenSinks.remove(taskId)?.release()
            return@withContext Result.failure(IllegalStateException("启动 ${app.label} 失败: $err"))
        }

        val store = PreferencesStore(context)
        val keepAlive = store.getKeepAliveConfig(app.packageName)
        if (keepAlive.keepStandbyActive) {
            runCatching { svc.setStandbyBucketActive(app.packageName) }
        }

        val task = VirtualTask(
            taskId = taskId,
            packageName = app.packageName,
            appLabel = app.label,
            componentName = app.componentName,
            displayId = displayId,
            width = width,
            height = height,
            densityDpi = densityDpi,
            mode = initialMode,
            keepAlive = keepAlive
        )

        _tasks.update { list ->
            // Only one task should stay EXPANDED at a time; demote previous expanded task to DRAWER_HIDDEN
            val updated = if (initialMode == TaskDisplayMode.EXPANDED) {
                list.map {
                    if (it.mode == TaskDisplayMode.EXPANDED) it.copy(mode = TaskDisplayMode.DRAWER_HIDDEN)
                    else it
                }
            } else {
                list
            }
            updated + task
        }

        if (keepAlive.enabled) {
            startHeartbeatLoop(task)
        }

        postBanner("已启动 ${app.label} (虚拟屏 #$displayId)")
        Result.success(task)
    }

    suspend fun launchPreset(context: Context, preset: DrawerPreset): Int {
        var successCount = 0
        for (entry in preset.entries) {
            val res = launchTask(
                context = context,
                app = InstalledAppInfo(entry.packageName, entry.appLabel, entry.componentName),
                initialMode = entry.initialMode,
                width = entry.width,
                height = entry.height,
                densityDpi = entry.densityDpi
            )
            if (res.isSuccess) {
                successCount++
                delay(280)
            }
        }
        postBanner("组合「${preset.name}」已启动 $successCount/${preset.entries.size} 个应用")
        return successCount
    }

    fun attachVisibleSurface(taskId: String, surface: Surface) {
        val task = _tasks.value.firstOrNull { it.taskId == taskId } ?: return
        activeDisplaySurfaces[taskId] = surface
        scope.launch {
            val svc = ShizukuController.getService() ?: return@launch
            runCatching { svc.setVirtualDisplaySurface(task.displayId, surface) }
            // Ensure app actually has a focused Activity on this display; if it was empty/stalled, relaunch onto the live surface
            delay(220)
            val hasFocus = runCatching { svc.hasActiveTaskOnDisplay(task.displayId) }.getOrDefault(true)
            if (!hasFocus && !_tasks.value.firstOrNull { it.taskId == taskId }?.displayEmpty.let { it == true }) {
                runCatching { svc.launchPackageOnDisplay(task.packageName, task.componentName, task.displayId) }
            }
        }
    }

    /**
     * Detaches a visible UI surface (e.g. when a floating window or drawer card is hidden)
     * and seamlessly hands the VirtualDisplay back to its offscreen ImageReader sink
     * so the hosted app continues running at foreground priority without blocking.
     */
    fun detachVisibleSurface(taskId: String, expectedSurface: Surface? = null) {
        val current = activeDisplaySurfaces[taskId]
        if (expectedSurface != null && current !== expectedSurface) {
            // Another view (e.g. transitioning from Drawer card -> Expanded window) already took ownership
            return
        }
        activeDisplaySurfaces.remove(taskId)
        val task = _tasks.value.firstOrNull { it.taskId == taskId } ?: return
        val sink = offscreenSinks[taskId] ?: return
        scope.launch {
            ShizukuController.getService()?.let { svc ->
                runCatching { svc.setVirtualDisplaySurface(task.displayId, sink.surface) }
            }
        }
    }

    fun setTaskMode(taskId: String, newMode: TaskDisplayMode) {
        val current = _tasks.value.firstOrNull { it.taskId == taskId }
        _tasks.update { list ->
            list.map { task ->
                when {
                    task.taskId == taskId -> task.copy(mode = newMode)
                    newMode == TaskDisplayMode.EXPANDED && task.mode == TaskDisplayMode.EXPANDED ->
                        task.copy(mode = TaskDisplayMode.DRAWER_HIDDEN)
                    else -> task
                }
            }
        }
        if (newMode == TaskDisplayMode.EXPANDED) {
            _drawerOpen.value = false
        }
        if (current?.displayEmpty == true && newMode != TaskDisplayMode.DRAWER_HIDDEN) {
            relaunchTask(taskId)
        }
    }

    fun relaunchTask(taskId: String) {
        val task = _tasks.value.firstOrNull { it.taskId == taskId } ?: return
        scope.launch {
            val svc = ShizukuController.getService() ?: return@launch
            val ok = runCatching {
                svc.launchPackageOnDisplay(task.packageName, task.componentName, task.displayId)
            }.getOrDefault(false)
            if (ok) {
                _tasks.update { list ->
                    list.map { if (it.taskId == taskId) it.copy(displayEmpty = false) else it }
                }
            }
        }
    }

    fun minimizeAllToDrawer() {
        _tasks.update { list -> list.map { it.copy(mode = TaskDisplayMode.DRAWER_HIDDEN) } }
        _drawerOpen.value = false
        postBanner("已全部收入抽屉后台保活")
    }

    fun toggleTaskLock(taskId: String) {
        _tasks.update { list ->
            list.map { if (it.taskId == taskId) it.copy(locked = !it.locked) else it }
        }
    }

    fun updateKeepAlive(context: Context, taskId: String, config: KeepAliveConfig) {
        val target = _tasks.value.firstOrNull { it.taskId == taskId } ?: return
        PreferencesStore(context).saveKeepAliveConfig(target.packageName, config)
        val updatedTask = target.copy(keepAlive = config)
        _tasks.update { list -> list.map { if (it.taskId == taskId) updatedTask else it } }

        if (config.enabled) {
            startHeartbeatLoop(updatedTask)
            if (config.keepStandbyActive) {
                scope.launch {
                    runCatching { ShizukuController.getService()?.setStandbyBucketActive(target.packageName) }
                }
            }
        } else {
            stopHeartbeatLoop(taskId)
        }
    }

    fun closeTask(taskId: String, force: Boolean = false) {
        val task = _tasks.value.firstOrNull { it.taskId == taskId } ?: return
        if (task.locked && !force) {
            postBanner("${task.appLabel} 已锁定，请先解锁再关闭")
            return
        }
        stopHeartbeatLoop(taskId)
        activeDisplaySurfaces.remove(taskId)
        _tasks.update { list -> list.filterNot { it.taskId == taskId } }
        scope.launch {
            runCatching { ShizukuController.getService()?.releaseVirtualDisplay(task.displayId) }
            offscreenSinks.remove(taskId)?.release()
        }
    }

    fun closeAllTasks() {
        val current = _tasks.value
        current.forEach { task ->
            stopHeartbeatLoop(task.taskId)
            activeDisplaySurfaces.remove(task.taskId)
        }
        _tasks.value = emptyList()
        scope.launch {
            val svc = ShizukuController.getService()
            current.forEach { task ->
                runCatching { svc?.releaseVirtualDisplay(task.displayId) }
                offscreenSinks.remove(task.taskId)?.release()
            }
        }
    }

    fun sendBackKey(taskId: String) {
        val task = _tasks.value.firstOrNull { it.taskId == taskId } ?: return
        inputScope.launch {
            val svc = ShizukuController.getService() ?: return@launch
            runCatching { svc.injectKeyEvent(task.displayId, KeyEvent.KEYCODE_BACK) }
            // Check twice (350ms & 750ms) because some apps animate out before mFocusedApp becomes null
            delay(350)
            var stillActive = runCatching { svc.hasActiveTaskOnDisplay(task.displayId) }.getOrDefault(true)
            if (stillActive) {
                delay(400)
                stillActive = runCatching { svc.hasActiveTaskOnDisplay(task.displayId) }.getOrDefault(true)
            }
            if (!stillActive) {
                _tasks.update { list ->
                    list.map { if (it.taskId == taskId) it.copy(displayEmpty = true) else it }
                }
            }
        }
    }

    fun sendKey(taskId: String, keyCode: Int, metaState: Int = 0) {
        val task = _tasks.value.firstOrNull { it.taskId == taskId } ?: return
        inputScope.launch {
            runCatching {
                ShizukuController.getService()?.injectKeyEventWithMeta(task.displayId, keyCode, metaState)
            }
        }
    }

    fun sendClearInput(taskId: String) {
        val task = _tasks.value.firstOrNull { it.taskId == taskId } ?: return
        inputScope.launch {
            val svc = ShizukuController.getService() ?: return@launch
            runCatching {
                svc.injectKeyEventWithMeta(task.displayId, KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON)
            }
            delay(45)
            runCatching { svc.injectKeyEventWithMeta(task.displayId, KeyEvent.KEYCODE_DEL, 0) }
        }
    }

    fun sendMotion(taskId: String, action: Int, displayX: Float, displayY: Float, downTime: Long, eventTime: Long) {
        val task = _tasks.value.firstOrNull { it.taskId == taskId } ?: return
        inputScope.launch {
            runCatching {
                ShizukuController.getService()?.injectMotionEvent(
                    task.displayId, action, displayX, displayY, downTime, eventTime
                )
            }
        }
    }

    fun sendText(context: Context, taskId: String, text: String, pressEnterAfter: Boolean = false) {
        val task = _tasks.value.firstOrNull { it.taskId == taskId } ?: return
        if (text.isEmpty()) {
            if (pressEnterAfter) sendKey(taskId, KeyEvent.KEYCODE_ENTER)
            return
        }
        val simple = KeepAliveMath.isSimpleInputText(text)
        if (!simple) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("SplitDrawerInput", text))
        }
        inputScope.launch {
            val svc = ShizukuController.getService() ?: return@launch
            if (!simple) delay(60)
            runCatching { svc.injectText(task.displayId, text) }
            if (pressEnterAfter) {
                delay(120)
                runCatching { svc.injectKeyEventWithMeta(task.displayId, KeyEvent.KEYCODE_ENTER, 0) }
            }
        }
    }

    private fun startHeartbeatLoop(task: VirtualTask) {
        stopHeartbeatLoop(task.taskId)
        heartbeatJobs[task.taskId] = scope.launch {
            while (isActive) {
                val latest = _tasks.value.firstOrNull { it.taskId == task.taskId } ?: break
                val cfg = latest.keepAlive
                if (!cfg.enabled) break
                val intervalMs = cfg.intervalSeconds.coerceIn(5, 600) * 1000L
                delay(intervalMs)

                val current = _tasks.value.firstOrNull { it.taskId == task.taskId } ?: break
                if (!current.keepAlive.enabled) break

                val svc = ShizukuController.getService() ?: continue
                val pt = KeepAliveMath.computeKeepAlivePoint(
                    normX = current.keepAlive.normX,
                    normY = current.keepAlive.normY,
                    displayWidth = current.width,
                    displayHeight = current.height,
                    jitterPx = current.keepAlive.jitterPx
                )
                val ok = runCatching {
                    when (current.keepAlive.actionType) {
                        KeepAliveActionType.TAP -> svc.injectTap(current.displayId, pt.x, pt.y)
                        KeepAliveActionType.MICRO_SWIPE -> svc.injectSwipe(
                            current.displayId,
                            pt.x,
                            pt.y,
                            pt.x,
                            (pt.y - 18f).coerceAtLeast(4f),
                            120
                        )
                    }
                }.getOrDefault(false)

                if (ok) {
                    val now = System.currentTimeMillis()
                    _tasks.update { list ->
                        list.map {
                            if (it.taskId == task.taskId) {
                                it.copy(lastHeartbeatMs = now, heartbeatCount = it.heartbeatCount + 1)
                            } else {
                                it
                            }
                        }
                    }
                }
            }
        }
    }

    private fun stopHeartbeatLoop(taskId: String) {
        heartbeatJobs.remove(taskId)?.cancel()
    }
}
