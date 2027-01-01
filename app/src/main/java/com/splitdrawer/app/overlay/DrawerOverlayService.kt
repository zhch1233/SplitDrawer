package com.splitdrawer.app.overlay

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.splitdrawer.app.MainActivity
import com.splitdrawer.app.R
import com.splitdrawer.app.SplitDrawerApp
import com.splitdrawer.app.data.PreferencesStore
import com.splitdrawer.app.engine.OverlayGovernanceManager
import com.splitdrawer.app.engine.VirtualTaskManager
import com.splitdrawer.app.model.TaskDisplayMode
import com.splitdrawer.app.model.VirtualTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground Service managing the persistent edge handle, slide-out Split Drawer,
 * active floating/expanded virtual display windows, and OLED black keep-alive veil.
 */
class DrawerOverlayService : LifecycleService() {

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: PreferencesStore
    private lateinit var edgeHandle: EdgeHandleView
    private lateinit var sideDrawer: SideDrawerPanelView
    private lateinit var oledVeil: OledBlackVeilView

    private val floatingWindows = mutableMapOf<String, FloatingTaskWindowView>()

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = PreferencesStore(this)
        OverlayGovernanceManager.syncState(this)

        startForegroundNotification()
        VirtualTaskManager.setServiceRunning(true)

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
            stopSelf()
            return
        }

        val handleConfig = prefs.getHandleConfig()
        edgeHandle = EdgeHandleView(
            context = this,
            windowManager = windowManager,
            initialConfig = handleConfig,
            onOpenDrawer = { VirtualTaskManager.setDrawerOpen(true) },
            onConfigChanged = { prefs.saveHandleConfig(it) }
        )

        sideDrawer = SideDrawerPanelView(
            context = this,
            windowManager = windowManager,
            onDismiss = { VirtualTaskManager.setDrawerOpen(false) },
            onSelectMode = { taskId, mode -> VirtualTaskManager.setTaskMode(taskId, mode) },
            onToggleKeepAlive = { taskId ->
                val task = VirtualTaskManager.tasks.value.firstOrNull { it.taskId == taskId } ?: return@SideDrawerPanelView
                VirtualTaskManager.updateKeepAlive(
                    this,
                    taskId,
                    task.keepAlive.copy(enabled = !task.keepAlive.enabled)
                )
            },
            onToggleLock = { taskId -> VirtualTaskManager.toggleTaskLock(taskId) },
            onCloseTask = { taskId -> VirtualTaskManager.closeTask(taskId) },
            onMinimizeAll = { VirtualTaskManager.minimizeAllToDrawer() },
            onToggleQuietMode = {
                lifecycleScope.launch {
                    val next = !OverlayGovernanceManager.quietModeActive.value
                    val (_, msg) = OverlayGovernanceManager.setQuietMode(this@DrawerOverlayService, next)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@DrawerOverlayService, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onToggleOledVeil = {
                VirtualTaskManager.setDrawerOpen(false)
                VirtualTaskManager.setOledVeilActive(true)
            },
            onRequestAppList = { VirtualTaskManager.queryLaunchableApps(this) },
            onLaunchApp = { app, mode ->
                lifecycleScope.launch {
                    val res = VirtualTaskManager.launchTask(this@DrawerOverlayService, app, initialMode = mode)
                    res.onFailure { err ->
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@DrawerOverlayService, err.message ?: "启动失败", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            },
            onPreviewSurfaceReady = { taskId, surface -> VirtualTaskManager.attachVisibleSurface(taskId, surface) },
            onPreviewSurfaceLost = { taskId, surface -> VirtualTaskManager.detachVisibleSurface(taskId, surface) }
        )

        oledVeil = OledBlackVeilView(
            context = this,
            windowManager = windowManager,
            onUnlock = { VirtualTaskManager.setOledVeilActive(false) }
        )

        edgeHandle.attach()
        observeStates()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_OPEN_DRAWER -> VirtualTaskManager.setDrawerOpen(true)
            ACTION_MINIMIZE_ALL -> VirtualTaskManager.minimizeAllToDrawer()
            ACTION_REFRESH_HANDLE -> {
                if (::edgeHandle.isInitialized) {
                    edgeHandle.updateConfig(prefs.getHandleConfig())
                }
            }
            ACTION_STOP -> {
                VirtualTaskManager.closeAllTasks()
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun observeStates() {
        lifecycleScope.launch {
            VirtualTaskManager.tasks.collect { tasks ->
                edgeHandle.updateTaskCount(tasks.size)
                syncFloatingWindows(tasks)
                sideDrawer.updateTasks(tasks)
            }
        }

        lifecycleScope.launch {
            combine(
                VirtualTaskManager.drawerOpen,
                OverlayGovernanceManager.quietModeActive
            ) { open, quiet -> open to quiet }.collect { (open, quiet) ->
                if (open) {
                    sideDrawer.show(
                        tasks = VirtualTaskManager.tasks.value,
                        quietModeActive = quiet,
                        rightSide = prefs.getHandleConfig().rightSide
                    )
                } else {
                    sideDrawer.hide()
                }
                sideDrawer.updateQuietMode(quiet)
            }
        }

        lifecycleScope.launch {
            VirtualTaskManager.oledVeilActive.collect { active ->
                if (active) {
                    oledVeil.show(VirtualTaskManager.tasks.value.size)
                } else {
                    oledVeil.hide()
                }
            }
        }
    }

    private fun syncFloatingWindows(tasks: List<VirtualTask>) {
        val visibleIds = tasks
            .filter { it.mode == TaskDisplayMode.EXPANDED || it.mode == TaskDisplayMode.MINI_FLOAT }
            .map { it.taskId }
            .toSet()

        // Detach windows that were hidden or closed
        val toRemove = floatingWindows.keys.filterNot { it in visibleIds }
        for (id in toRemove) {
            floatingWindows.remove(id)?.detach()
        }

        // Attach or update visible windows
        for (task in tasks) {
            if (task.taskId !in visibleIds) continue
            val existing = floatingWindows[task.taskId]
            if (existing != null) {
                existing.updateTask(task)
            } else {
                val win = FloatingTaskWindowView(
                    context = this,
                    windowManager = windowManager,
                    initialTask = task,
                    onSurfaceReady = { id, surf -> VirtualTaskManager.attachVisibleSurface(id, surf) },
                    onSurfaceLost = { id, surf -> VirtualTaskManager.detachVisibleSurface(id, surf) },
                    onMotion = { id, action, x, y, downTime, eventTime ->
                        VirtualTaskManager.sendMotion(id, action, x, y, downTime, eventTime)
                    },
                    onBackKey = { id -> VirtualTaskManager.sendBackKey(id) },
                    onRelaunch = { id -> VirtualTaskManager.relaunchTask(id) },
                    onSwitchMode = { id, mode -> VirtualTaskManager.setTaskMode(id, mode) },
                    onClose = { id -> VirtualTaskManager.closeTask(id) },
                    onSendText = { id, text, enter -> VirtualTaskManager.sendText(this, id, text, enter) },
                    onSendKey = { id, keyCode, meta -> VirtualTaskManager.sendKey(id, keyCode, meta) },
                    onClearInput = { id -> VirtualTaskManager.sendClearInput(id) },
                    onPickKeepAlivePoint = { id, nx, ny ->
                        val t = VirtualTaskManager.tasks.value.firstOrNull { it.taskId == id } ?: return@FloatingTaskWindowView
                        VirtualTaskManager.updateKeepAlive(
                            this,
                            id,
                            t.keepAlive.copy(enabled = true, normX = nx, normY = ny)
                        )
                    }
                )
                floatingWindows[task.taskId] = win
                win.attach()
            }
        }
    }

    private fun startForegroundNotification() {
        val openMainIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openDrawerIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DrawerOverlayService::class.java).setAction(ACTION_OPEN_DRAWER),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val minimizeIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, DrawerOverlayService::class.java).setAction(ACTION_MINIMIZE_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, SplitDrawerApp.CHANNEL_OVERLAY_SERVICE)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("分屏抽屉运行中")
            .setContentText("侧边滑动呼出抽屉，管理多任务虚拟屏与后台保活")
            .setOngoing(true)
            .setContentIntent(openMainIntent)
            .addAction(0, "打开抽屉", openDrawerIntent)
            .addAction(0, "全部收起", minimizeIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        VirtualTaskManager.setServiceRunning(false)
        VirtualTaskManager.setDrawerOpen(false)
        VirtualTaskManager.setOledVeilActive(false)
        floatingWindows.values.forEach { it.detach() }
        floatingWindows.clear()
        if (::sideDrawer.isInitialized) sideDrawer.hide()
        if (::oledVeil.isInitialized) oledVeil.hide()
        if (::edgeHandle.isInitialized) edgeHandle.detach()
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 1001
        const val ACTION_OPEN_DRAWER = "com.splitdrawer.action.OPEN_DRAWER"
        const val ACTION_MINIMIZE_ALL = "com.splitdrawer.action.MINIMIZE_ALL"
        const val ACTION_REFRESH_HANDLE = "com.splitdrawer.action.REFRESH_HANDLE"
        const val ACTION_STOP = "com.splitdrawer.action.STOP"

        fun start(context: Context) {
            val intent = Intent(context, DrawerOverlayService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            VirtualTaskManager.closeAllTasks()
            context.stopService(Intent(context, DrawerOverlayService::class.java))
        }
    }
}
