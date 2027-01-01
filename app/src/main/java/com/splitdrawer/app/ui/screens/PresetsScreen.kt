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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.splitdrawer.app.data.PreferencesStore
import com.splitdrawer.app.engine.VirtualTaskManager
import com.splitdrawer.app.model.DrawerPreset
import com.splitdrawer.app.model.InstalledAppInfo
import com.splitdrawer.app.model.PresetAppEntry
import com.splitdrawer.app.model.TaskDisplayMode
import com.splitdrawer.app.overlay.DrawerOverlayService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
fun PresetsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { PreferencesStore(context) }

    var presets by remember { mutableStateOf(prefs.getPresets()) }
    var creating by remember { mutableStateOf(false) }
    var presetName by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var allApps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var selectedPackages by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(Unit) {
        allApps = withContext(Dispatchers.IO) {
            VirtualTaskManager.queryLaunchableApps(context)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("多任务组合预设", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Button(onClick = { creating = !creating }) {
                    Text(if (creating) "取消新建" else "+ 新建组合")
                }
            }
        }

        if (creating) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = presetName,
                            onValueChange = { presetName = it },
                            label = { Text("组合名称（例如：直播+挂机刷任务）") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = search,
                            onValueChange = { search = it },
                            label = { Text("筛选要加入的应用（已选 ${selectedPackages.size} 个）") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        val visibleApps = allApps.filter {
                            search.isBlank() || it.label.contains(search, ignoreCase = true) ||
                                it.packageName.contains(search, ignoreCase = true)
                        }.take(12)

                        visibleApps.forEach { app ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = app.packageName in selectedPackages,
                                    onCheckedChange = { checked ->
                                        selectedPackages = if (checked) {
                                            selectedPackages + app.packageName
                                        } else {
                                            selectedPackages - app.packageName
                                        }
                                    }
                                )
                                Text(app.label, style = MaterialTheme.typography.bodyMedium)
                            }
                        }

                        Button(
                            enabled = presetName.isNotBlank() && selectedPackages.isNotEmpty(),
                            onClick = {
                                val entries = allApps
                                    .filter { it.packageName in selectedPackages }
                                    .mapIndexed { idx, app ->
                                        PresetAppEntry(
                                            packageName = app.packageName,
                                            appLabel = app.label,
                                            componentName = app.componentName,
                                            initialMode = if (idx == 0) TaskDisplayMode.MINI_FLOAT else TaskDisplayMode.DRAWER_HIDDEN
                                        )
                                    }
                                val newPreset = DrawerPreset(
                                    id = UUID.randomUUID().toString().take(8),
                                    name = presetName.trim(),
                                    entries = entries
                                )
                                presets = presets + newPreset
                                prefs.savePresets(presets)
                                presetName = ""
                                selectedPackages = emptySet()
                                creating = false
                            }
                        ) {
                            Text("保存组合（首个默认小窗，其余收入抽屉挂机）")
                        }
                    }
                }
            }
        }

        if (presets.isEmpty() && !creating) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Text(
                        "还没有创建分屏组合。点击右上角「+ 新建组合」，即可一键批量启动多个应用并自动按小窗 / 抽屉后台挂机就位。",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        items(presets, key = { it.id }) { preset ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(preset.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        preset.entries.joinToString(" · ") {
                            val tag = if (it.initialMode == TaskDisplayMode.DRAWER_HIDDEN) "挂机" else "小窗"
                            "${it.appLabel}($tag)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = {
                            if (Settings.canDrawOverlays(context)) {
                                DrawerOverlayService.start(context)
                            }
                            scope.launch {
                                VirtualTaskManager.launchPreset(context, preset)
                            }
                        }) {
                            Text("一键启动")
                        }
                        OutlinedButton(onClick = {
                            presets = presets.filterNot { it.id == preset.id }
                            prefs.savePresets(presets)
                        }) {
                            Text("删除")
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}
