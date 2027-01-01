package com.splitdrawer.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.splitdrawer.app.engine.DeviceProbeRunner
import com.splitdrawer.app.model.ProbeStatus
import kotlinx.coroutines.launch

@Composable
fun ProbeScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var targetPackage by remember { mutableStateOf("com.android.settings") }
    var running by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf(DeviceProbeRunner.initialProbes()) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(4.dp))
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("底层兼容性探针 (P1 - P6)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "一键验证本机系统 (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}) 在 Shizuku 模式下对虚拟屏创建、渲染、定向触控、离屏保活、强制分屏与 AppOps 的真实兼容情况。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = targetPackage,
                        onValueChange = { targetPackage = it },
                        label = { Text("探针测试应用包名") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !running,
                            onClick = {
                                scope.launch {
                                    running = true
                                    DeviceProbeRunner.runAll(
                                        context = context,
                                        testPackage = targetPackage.trim().ifBlank { "com.android.settings" }
                                    ) { updated ->
                                        results = updated
                                    }
                                    running = false
                                }
                            }
                        ) {
                            Text(if (running) "探针检测中..." else "运行全部探针 (P1-P6)")
                        }
                        OutlinedButton(onClick = {
                            val report = buildString {
                                appendLine("SplitDrawer Probe Report (API ${Build.VERSION.SDK_INT})")
                                results.forEach {
                                    appendLine("[${it.status}] ${it.id}: ${it.summary} | ${it.detail}")
                                }
                            }
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("ProbeReport", report))
                            Toast.makeText(context, "已复制脱敏诊断报告", Toast.LENGTH_SHORT).show()
                        }) {
                            Text("复制报告")
                        }
                    }
                }
            }
        }

        items(results, key = { it.id }) { item ->
            val statusColor = when (item.status) {
                ProbeStatus.PASS -> Color(0xFF34D399)
                ProbeStatus.WARN -> Color(0xFFFBBF24)
                ProbeStatus.FAIL -> Color(0xFFF87171)
                ProbeStatus.RUNNING -> Color(0xFF38BDF8)
                ProbeStatus.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "${item.status} · ${item.summary}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = statusColor
                    )
                    if (item.detail.isNotBlank()) {
                        Text(
                            item.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}
