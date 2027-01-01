package com.splitdrawer.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.splitdrawer.app.BuildConfig
import com.splitdrawer.app.data.PreferencesStore
import com.splitdrawer.app.engine.VirtualTaskManager
import com.splitdrawer.app.model.InstalledAppInfo
import com.splitdrawer.app.model.TaskDisplayMode
import com.splitdrawer.app.overlay.DrawerOverlayService
import com.splitdrawer.app.shizuku.ShizukuController
import com.splitdrawer.app.shizuku.ShizukuState
import com.splitdrawer.app.update.GitHubUpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DashboardScreen(
    checkingUpdate: Boolean = false,
    onCheckUpdate: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { PreferencesStore(context) }

    val shizukuState by ShizukuController.state.collectAsState()
    val diagInfo by ShizukuController.diagnosticInfo.collectAsState()
    val serviceRunning by VirtualTaskManager.serviceRunning.collectAsState()
    val tasks by VirtualTaskManager.tasks.collectAsState()
    val banner by VirtualTaskManager.statusBanner.collectAsState()

    var hasOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    val pm = remember { context.getSystemService(PowerManager::class.java) }
    var batteryIgnored by remember {
        mutableStateOf(pm?.isIgnoringBatteryOptimizations(context.packageName) == true)
    }

    var handleConfig by remember { mutableStateOf(prefs.getHandleConfig()) }
    var searchQuery by remember { mutableStateOf("") }
    var installedApps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasOverlay = Settings.canDrawOverlays(context)
        batteryIgnored = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        ShizukuController.refreshState()
    }

    LaunchedEffect(Unit) {
        installedApps = withContext(Dispatchers.IO) {
            VirtualTaskManager.queryLaunchableApps(context)
        }
    }

    val filteredApps = remember(installedApps, searchQuery) {
        if (searchQuery.isBlank()) installedApps.take(25)
        else installedApps.filter {
            it.label.contains(searchQuery, ignoreCase = true) ||
                it.packageName.contains(searchQuery, ignoreCase = true)
        }.take(40)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        if (!banner.isNullOrBlank()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(banner.orEmpty(), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = { VirtualTaskManager.clearBanner() }) {
                            Text("知道了")
                        }
                    }
                }
            }
        }

        // Shizuku & Permissions Card
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("系统权限与引擎状态", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = when (shizukuState) {
                            ShizukuState.CONNECTED -> "Shizuku: 已连接 ($diagInfo)"
                            ShizukuState.BINDING -> "Shizuku: 正在绑定特权服务..."
                            ShizukuState.PERMISSION_REQUIRED -> "Shizuku: 已运行，等待授权"
                            ShizukuState.NOT_INSTALLED_OR_STOPPED -> "Shizuku: 未启动或未安装 ($diagInfo)"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (shizukuState == ShizukuState.CONNECTED) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { ShizukuController.requestPermission() }) {
                            Text(if (shizukuState == ShizukuState.CONNECTED) "刷新连接" else "授权 / 连接 Shizuku")
                        }
                        if (!hasOverlay) {
                            FilledTonalButton(onClick = {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                                context.startActivity(intent)
                                hasOverlay = Settings.canDrawOverlays(context)
                            }) {
                                Text("授悬浮窗")
                            }
                        }
                        if (!batteryIgnored) {
                            OutlinedButton(onClick = {
                                runCatching {
                                    val intent = Intent(
                                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                    context.startActivity(intent)
                                }
                                batteryIgnored = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
                            }) {
                                Text("电池白名单")
                            }
                        }
                    }
                }
            }
        }

        // Drawer Service Switch & Handle Config
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("侧边分屏抽屉服务", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "开启后在屏幕边缘显示隐形把手，侧滑管理所有虚拟屏任务",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = serviceRunning,
                            onCheckedChange = { enable ->
                                hasOverlay = Settings.canDrawOverlays(context)
                                if (enable) {
                                    if (!hasOverlay) {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${context.packageName}")
                                            )
                                        )
                                    } else {
                                        DrawerOverlayService.start(context)
                                    }
                                } else {
                                    DrawerOverlayService.stop(context)
                                }
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("把手停靠侧：${if (handleConfig.rightSide) "右侧" else "左侧"}")
                        OutlinedButton(onClick = {
                            handleConfig = handleConfig.copy(rightSide = !handleConfig.rightSide)
                            prefs.saveHandleConfig(handleConfig)
                            if (serviceRunning) {
                                context.startService(
                                    Intent(context, DrawerOverlayService::class.java)
                                        .setAction(DrawerOverlayService.ACTION_REFRESH_HANDLE)
                                )
                            }
                        }) {
                            Text("切换左右")
                        }
                    }

                    Text("把手透明度：${(handleConfig.alpha * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = handleConfig.alpha,
                        onValueChange = {
                            handleConfig = handleConfig.copy(alpha = it)
                            prefs.saveHandleConfig(handleConfig)
                        },
                        onValueChangeFinished = {
                            if (serviceRunning) {
                                context.startService(
                                    Intent(context, DrawerOverlayService::class.java)
                                        .setAction(DrawerOverlayService.ACTION_REFRESH_HANDLE)
                                )
                            }
                        },
                        valueRange = 0.2f..0.95f
                    )
                }
            }
        }

        // GitHub Release Update Card
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "版本与更新 (v${BuildConfig.VERSION_NAME})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "从 GitHub Releases 检查最新版，由你决定是否更新",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton(
                        enabled = !checkingUpdate,
                        onClick = onCheckUpdate
                    ) {
                        Text(if (checkingUpdate) "检查中..." else "检查更新")
                    }
                    Spacer(Modifier.width(6.dp))
                    OutlinedButton(onClick = {
                        GitHubUpdateChecker.openInBrowser(context, GitHubUpdateChecker.REPO_RELEASES_URL)
                    }) {
                        Text("仓库")
                    }
                }
            }
        }

        // Running Virtual Tasks
        if (tasks.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("运行中的虚拟屏 (${tasks.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = { VirtualTaskManager.minimizeAllToDrawer() }) {
                        Text("全部收入抽屉")
                    }
                }
            }
            items(tasks, key = { it.taskId }) { task ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "${task.appLabel}  (虚拟屏 #${task.displayId})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "状态: ${task.mode} · 心跳次数: ${task.heartbeatCount}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = {
                                if (!serviceRunning && Settings.canDrawOverlays(context)) {
                                    DrawerOverlayService.start(context)
                                }
                                VirtualTaskManager.setTaskMode(task.taskId, TaskDisplayMode.EXPANDED)
                            }) { Text("展开") }
                            FilledTonalButton(onClick = {
                                if (!serviceRunning && Settings.canDrawOverlays(context)) {
                                    DrawerOverlayService.start(context)
                                }
                                VirtualTaskManager.setTaskMode(task.taskId, TaskDisplayMode.MINI_FLOAT)
                            }) { Text("小窗") }
                            OutlinedButton(onClick = {
                                VirtualTaskManager.setTaskMode(task.taskId, TaskDisplayMode.DRAWER_HIDDEN)
                            }) { Text("后台挂") }
                            OutlinedButton(onClick = { VirtualTaskManager.closeTask(task.taskId) }) { Text("关闭") }
                        }
                    }
                }
            }
        }

        // Quick Launch App Picker
        item {
            Text("快速启动应用到独立虚拟屏", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("搜索应用名称或包名") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
        }

        items(filteredApps, key = { it.packageName }) { app ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            app.packageName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FilledTonalButton(onClick = {
                        if (!serviceRunning && Settings.canDrawOverlays(context)) {
                            DrawerOverlayService.start(context)
                        }
                        scope.launch {
                            val res = VirtualTaskManager.launchTask(context, app, TaskDisplayMode.EXPANDED)
                            res.onFailure { VirtualTaskManager.postBanner(it.message ?: "启动失败") }
                        }
                    }) {
                        Text("展开")
                    }
                    Spacer(Modifier.width(6.dp))
                    OutlinedButton(onClick = {
                        if (!serviceRunning && Settings.canDrawOverlays(context)) {
                            DrawerOverlayService.start(context)
                        }
                        scope.launch {
                            val res = VirtualTaskManager.launchTask(context, app, TaskDisplayMode.DRAWER_HIDDEN)
                            res.onFailure { VirtualTaskManager.postBanner(it.message ?: "启动失败") }
                        }
                    }) {
                        Text("后台挂")
                    }
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}
