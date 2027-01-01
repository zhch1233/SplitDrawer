package com.splitdrawer.app.data

import android.content.Context
import android.content.SharedPreferences
import com.splitdrawer.app.model.DrawerPreset
import com.splitdrawer.app.model.HandleConfig
import com.splitdrawer.app.model.KeepAliveConfig
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class PreferencesStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun getHandleConfig(): HandleConfig {
        val raw = prefs.getString(KEY_HANDLE_CONFIG, null) ?: return HandleConfig()
        return runCatching { json.decodeFromString<HandleConfig>(raw) }.getOrDefault(HandleConfig())
    }

    fun saveHandleConfig(config: HandleConfig) {
        prefs.edit().putString(KEY_HANDLE_CONFIG, json.encodeToString(config)).apply()
    }

    fun getPresets(): List<DrawerPreset> {
        val raw = prefs.getString(KEY_PRESETS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<DrawerPreset>>(raw) }.getOrDefault(emptyList())
    }

    fun savePresets(presets: List<DrawerPreset>) {
        prefs.edit().putString(KEY_PRESETS, json.encodeToString(presets)).apply()
    }

    fun getKeepAliveConfigs(): Map<String, KeepAliveConfig> {
        val raw = prefs.getString(KEY_KEEP_ALIVE_MAP, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, KeepAliveConfig>>(raw) }.getOrDefault(emptyMap())
    }

    fun saveKeepAliveConfig(packageName: String, config: KeepAliveConfig) {
        val map = getKeepAliveConfigs().toMutableMap()
        map[packageName] = config
        prefs.edit().putString(KEY_KEEP_ALIVE_MAP, json.encodeToString(map)).apply()
    }

    fun getKeepAliveConfig(packageName: String): KeepAliveConfig {
        return getKeepAliveConfigs()[packageName] ?: KeepAliveConfig()
    }

    fun getQuietModeTargets(): Set<String> {
        return prefs.getStringSet(KEY_QUIET_TARGETS, emptySet())?.toSet() ?: emptySet()
    }

    fun saveQuietModeTargets(packages: Set<String>) {
        prefs.edit().putStringSet(KEY_QUIET_TARGETS, packages.toSet()).apply()
    }

    fun isQuietModeActive(): Boolean = prefs.getBoolean(KEY_QUIET_ACTIVE, false)

    fun setQuietModeActive(active: Boolean) {
        prefs.edit().putBoolean(KEY_QUIET_ACTIVE, active).apply()
    }

    /**
     * Tracks ONLY packages whose SYSTEM_ALERT_WINDOW op was actually downgraded by Quiet Mode,
     * so exiting Quiet Mode never accidentally grants overlay permission to apps that never had it.
     */
    fun getSuppressedPackages(): Set<String> {
        return prefs.getStringSet(KEY_SUPPRESSED_PACKAGES, emptySet())?.toSet() ?: emptySet()
    }

    fun saveSuppressedPackages(packages: Set<String>) {
        prefs.edit().putStringSet(KEY_SUPPRESSED_PACKAGES, packages.toSet()).apply()
    }

    fun getIgnoredUpdateTag(): String? = prefs.getString(KEY_IGNORED_UPDATE_TAG, null)

    fun saveIgnoredUpdateTag(tag: String?) {
        prefs.edit().putString(KEY_IGNORED_UPDATE_TAG, tag).apply()
    }

    companion object {
        private const val PREFS_NAME = "split_drawer_prefs"
        private const val KEY_HANDLE_CONFIG = "handle_config"
        private const val KEY_PRESETS = "presets"
        private const val KEY_KEEP_ALIVE_MAP = "keep_alive_map"
        private const val KEY_QUIET_TARGETS = "quiet_targets"
        private const val KEY_QUIET_ACTIVE = "quiet_active"
        private const val KEY_SUPPRESSED_PACKAGES = "suppressed_packages"
        private const val KEY_IGNORED_UPDATE_TAG = "ignored_update_tag"
    }
}
