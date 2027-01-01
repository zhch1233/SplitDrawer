package com.splitdrawer.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesomeMotion
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.splitdrawer.app.data.PreferencesStore
import com.splitdrawer.app.engine.VirtualTaskManager
import com.splitdrawer.app.shizuku.ShizukuController
import com.splitdrawer.app.ui.components.UpdateAvailableDialog
import com.splitdrawer.app.ui.screens.DashboardScreen
import com.splitdrawer.app.ui.screens.KeepAliveScreen
import com.splitdrawer.app.ui.screens.OverlayManagerScreen
import com.splitdrawer.app.ui.screens.PresetsScreen
import com.splitdrawer.app.ui.screens.ProbeScreen
import com.splitdrawer.app.ui.theme.SplitDrawerTheme
import com.splitdrawer.app.update.GitHubUpdateChecker
import com.splitdrawer.app.update.ReleaseInfo
import com.splitdrawer.app.update.UpdateCheckResult
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* handled gracefully */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ShizukuController.init()
        requestNotificationPermissionIfNeeded()

        setContent {
            SplitDrawerTheme {
                SplitDrawerMainShell()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ShizukuController.refreshState()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

private data class NavTab(val label: String, val icon: ImageVector)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SplitDrawerMainShell() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { PreferencesStore(context) }

    val tabs = listOf(
        NavTab("概览", Icons.Default.Dashboard),
        NavTab("组合", Icons.Default.AutoAwesomeMotion),
        NavTab("保活", Icons.Default.Bolt),
        NavTab("清净", Icons.Default.DoNotDisturbOn),
        NavTab("探针", Icons.Default.BugReport)
    )
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var pendingRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }

    fun checkUpdates(manual: Boolean) {
        if (checkingUpdate) return
        scope.launch {
            checkingUpdate = true
            when (val res = GitHubUpdateChecker.checkLatestRelease()) {
                is UpdateCheckResult.UpdateAvailable -> {
                    val ignored = prefs.getIgnoredUpdateTag()
                    if (manual || ignored != res.release.tagName) {
                        pendingRelease = res.release
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    if (manual) {
                        VirtualTaskManager.postBanner("当前已是最新版本 v${res.currentVersion}（GitHub 最新：${res.latestTag}）")
                    }
                }
                is UpdateCheckResult.NoReleaseYet -> {
                    if (manual) {
                        VirtualTaskManager.postBanner("GitHub 仓库暂无 Release 发布，当前版本 v${BuildConfig.VERSION_NAME}")
                    }
                }
                is UpdateCheckResult.Error -> {
                    if (manual) {
                        VirtualTaskManager.postBanner(res.message)
                    }
                }
            }
            checkingUpdate = false
        }
    }

    // Non-intrusive silent check once on startup
    LaunchedEffect(Unit) {
        checkUpdates(manual = false)
    }

    pendingRelease?.let { release ->
        UpdateAvailableDialog(
            release = release,
            onDismiss = { pendingRelease = null },
            onIgnoreVersion = { tag ->
                prefs.saveIgnoredUpdateTag(tag)
                pendingRelease = null
                VirtualTaskManager.postBanner("已忽略版本 $tag（手动点击「检查更新」仍可查看）")
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("分屏抽屉 · SplitDrawer") },
                actions = {
                    IconButton(
                        enabled = !checkingUpdate,
                        onClick = { checkUpdates(manual = true) }
                    ) {
                        Icon(Icons.Default.SystemUpdate, contentDescription = "检查更新")
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { idx, tab ->
                    NavigationBarItem(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> DashboardScreen(
                    checkingUpdate = checkingUpdate,
                    onCheckUpdate = { checkUpdates(manual = true) }
                )
                1 -> PresetsScreen()
                2 -> KeepAliveScreen()
                3 -> OverlayManagerScreen()
                4 -> ProbeScreen()
            }
        }
    }
}
