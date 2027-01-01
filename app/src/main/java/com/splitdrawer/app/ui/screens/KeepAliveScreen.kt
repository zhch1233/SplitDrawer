package com.splitdrawer.app.ui.screens

import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.splitdrawer.app.engine.VirtualTaskManager
import com.splitdrawer.app.model.KeepAliveActionType
import com.splitdrawer.app.overlay.DrawerOverlayService
import kotlin.math.roundToInt

@Composable
fun KeepAliveScreen() {
    val context = LocalContext.current
    val tasks by VirtualTaskManager.tasks.collectAsState()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(4.dp))
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("OLED 纯黑省电挂机罩", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "针对需要长时间挂机（视频/直播/刷任务）但不想被锁屏打断的场景：开启后全屏纯黑且降至最低亮度，防误触同时保持所有虚拟屏持续活跃，快速双击屏幕即可解锁。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(onClick = {
                        if (Settings.canDrawOverlays(context)) {
                            DrawerOverlayService.start(context)
                            VirtualTaskManager.setOledVeilActive(true)
                        } else {
                            VirtualTaskManager.postBanner("请先在概览页授予悬浮窗权限")
                        }
                    }) {
                        Text("立即开启 OLED 黑屏挂机罩")
                    }
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("防假死双保险原理", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "1. 离屏 Surface 保活：收进抽屉时自动切换至高速离屏画布，App 保持前台渲染不休眠。\n" +
                            "2. 定向 displayId 静默心跳：按设定间隔向该虚拟屏安全点位注入轻触/微滑，完全不抢占主屏焦点。\n" +
                            "3. 建议在荣耀「设置 → 应用 → 应用启动管理」中将分屏抽屉与常挂 App 设为手动管理（允许后台活动）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Text("当前任务保活策略 (${tasks.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }

        if (tasks.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Text(
                        "当前没有运行中的虚拟屏任务。先在「概览」或侧边抽屉启动一个应用，即可在这里配置它的静默防假死心跳。",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        items(tasks, key = { it.taskId }) { task ->
            val cfg = task.keepAlive
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(task.appLabel, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                "已发送心跳: ${task.heartbeatCount} 次 · 点位 (${(cfg.normX * 100).toInt()}%, ${(cfg.normY * 100).toInt()}%)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = cfg.enabled,
                            onCheckedChange = { enabled ->
                                VirtualTaskManager.updateKeepAlive(context, task.taskId, cfg.copy(enabled = enabled))
                            }
                        )
                    }

                    Text("心跳间隔：${cfg.intervalSeconds} 秒", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = cfg.intervalSeconds.toFloat(),
                        onValueChange = { v ->
                            VirtualTaskManager.updateKeepAlive(
                                context,
                                task.taskId,
                                cfg.copy(intervalSeconds = v.roundToInt().coerceIn(5, 300))
                            )
                        },
                        valueRange = 5f..180f
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = cfg.actionType == KeepAliveActionType.TAP,
                            onClick = {
                                VirtualTaskManager.updateKeepAlive(
                                    context,
                                    task.taskId,
                                    cfg.copy(actionType = KeepAliveActionType.TAP)
                                )
                            },
                            label = { Text("静默轻触") }
                        )
                        FilterChip(
                            selected = cfg.actionType == KeepAliveActionType.MICRO_SWIPE,
                            onClick = {
                                VirtualTaskManager.updateKeepAlive(
                                    context,
                                    task.taskId,
                                    cfg.copy(actionType = KeepAliveActionType.MICRO_SWIPE)
                                )
                            },
                            label = { Text("微幅轻滑") }
                        )
                    }
                    Text(
                        "提示：在悬浮窗顶栏点击「选点」后点击画面安全空白处，即可可视化修改此应用的保活点击位置。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}
