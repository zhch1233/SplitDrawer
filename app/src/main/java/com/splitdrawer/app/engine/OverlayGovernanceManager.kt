package com.splitdrawer.app.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import com.splitdrawer.app.data.PreferencesStore
import com.splitdrawer.app.model.OverlayAppInfo
import com.splitdrawer.app.shizuku.ShizukuController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Governs noisy third-party SYSTEM_ALERT_WINDOW overlays via Shizuku AppOps ("Quiet Mode").
 */
object OverlayGovernanceManager {

    private val _quietModeActive = MutableStateFlow(false)
    val quietModeActive: StateFlow<Boolean> = _quietModeActive.asStateFlow()

    fun syncState(context: Context) {
        _quietModeActive.value = PreferencesStore(context).isQuietModeActive()
    }

    suspend fun scanOverlayApps(context: Context): List<OverlayAppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val store = PreferencesStore(context)
        val selected = store.getQuietModeTargets()
        val svc = ShizukuController.getService()

        val packages = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        packages
            .asSequence()
            .filter { pkg ->
                pkg.packageName != context.packageName &&
                    pkg.requestedPermissions?.contains(Manifest.permission.SYSTEM_ALERT_WINDOW) == true
            }
            .map { pkg ->
                val appInfo = pkg.applicationInfo
                val label = appInfo?.loadLabel(pm)?.toString().orEmpty().ifBlank { pkg.packageName }
                val mode = if (svc != null) {
                    runCatching { svc.getOverlayOpMode(pkg.packageName) }.getOrDefault("unknown")
                } else {
                    "need_shizuku"
                }
                OverlayAppInfo(
                    packageName = pkg.packageName,
                    label = label,
                    currentMode = mode,
                    selectedForQuietMode = pkg.packageName in selected
                )
            }
            .sortedWith(
                compareByDescending<OverlayAppInfo> { it.selectedForQuietMode }
                    .thenByDescending { it.currentMode == "allow" }
                    .thenBy { it.label.lowercase() }
            )
            .toList()
    }

    fun toggleTargetSelection(context: Context, packageName: String) {
        val store = PreferencesStore(context)
        val current = store.getQuietModeTargets().toMutableSet()
        if (!current.add(packageName)) {
            current.remove(packageName)
        }
        store.saveQuietModeTargets(current)
    }

    suspend fun setQuietMode(context: Context, enable: Boolean): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            val svc = ShizukuController.getService()
                ?: return@withContext false to "Shizuku 未连接，无法控制第三方悬浮窗权限"

            val store = PreferencesStore(context)
            if (enable) {
                val targets = store.getQuietModeTargets()
                if (targets.isEmpty()) {
                    return@withContext false to "请先勾选需要屏蔽悬浮窗的应用"
                }
                val currentModes = targets.associateWith { pkg ->
                    runCatching { svc.getOverlayOpMode(pkg) }.getOrDefault("unknown")
                }
                val toSuppress = KeepAliveMath.computePackagesToSuppress(targets, currentModes)
                val actuallySuppressed = mutableSetOf<String>()
                for (pkg in toSuppress) {
                    val ok = runCatching { svc.setOverlayOpMode(pkg, false) }.getOrDefault(false)
                    if (ok) actuallySuppressed.add(pkg)
                }
                store.saveSuppressedPackages(actuallySuppressed)
                store.setQuietModeActive(true)
                _quietModeActive.value = true
                true to "清净模式已开启：临时屏蔽 ${actuallySuppressed.size} 个第三方悬浮窗"
            } else {
                val suppressed = store.getSuppressedPackages()
                val installed = context.packageManager
                    .getInstalledPackages(0)
                    .mapTo(mutableSetOf()) { it.packageName }
                val toRestore = KeepAliveMath.computePackagesToRestore(suppressed, installed)
                var restored = 0
                for (pkg in toRestore) {
                    val ok = runCatching { svc.setOverlayOpMode(pkg, true) }.getOrDefault(false)
                    if (ok) restored++
                }
                store.saveSuppressedPackages(emptySet())
                store.setQuietModeActive(false)
                _quietModeActive.value = false
                true to "清净模式已关闭：已恢复 $restored 个应用的悬浮窗权限"
            }
        }
}
