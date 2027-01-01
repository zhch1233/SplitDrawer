package com.splitdrawer.app.model

import kotlinx.serialization.Serializable

enum class TaskDisplayMode {
    /** Full/large modal floating window for active interaction */
    EXPANDED,
    /** Compact draggable mini floating window */
    MINI_FLOAT,
    /** Hidden inside the side drawer, rendering to offscreen surface to stay RESUMED */
    DRAWER_HIDDEN
}

enum class KeepAliveActionType {
    TAP,
    MICRO_SWIPE
}

@Serializable
data class KeepAliveConfig(
    val enabled: Boolean = false,
    val intervalSeconds: Int = 25,
    /** Normalized [0f, 1f] X coordinate on virtual display */
    val normX: Float = 0.5f,
    /** Normalized [0f, 1f] Y coordinate on virtual display */
    val normY: Float = 0.88f,
    /** Random pixel jitter radius to avoid static tap detection */
    val jitterPx: Int = 8,
    val actionType: KeepAliveActionType = KeepAliveActionType.TAP,
    val keepStandbyActive: Boolean = true
)

data class VirtualTask(
    val taskId: String,
    val packageName: String,
    val appLabel: String,
    val componentName: String,
    val displayId: Int,
    val width: Int,
    val height: Int,
    val densityDpi: Int,
    val mode: TaskDisplayMode = TaskDisplayMode.EXPANDED,
    val keepAlive: KeepAliveConfig = KeepAliveConfig(),
    val lastHeartbeatMs: Long = 0L,
    val heartbeatCount: Int = 0,
    val locked: Boolean = false,
    val displayEmpty: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Serializable
data class PresetAppEntry(
    val packageName: String,
    val appLabel: String,
    val componentName: String,
    val initialMode: TaskDisplayMode = TaskDisplayMode.DRAWER_HIDDEN,
    val width: Int = 720,
    val height: Int = 1280,
    val densityDpi: Int = 320
)

@Serializable
data class DrawerPreset(
    val id: String,
    val name: String,
    val entries: List<PresetAppEntry>
)

@Serializable
data class HandleConfig(
    val rightSide: Boolean = true,
    val verticalBias: Float = 0.42f,
    val heightDp: Int = 110,
    val alpha: Float = 0.45f
)

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val componentName: String
)

data class OverlayAppInfo(
    val packageName: String,
    val label: String,
    val currentMode: String,
    val selectedForQuietMode: Boolean
)

enum class ProbeStatus {
    IDLE,
    RUNNING,
    PASS,
    WARN,
    FAIL
}

data class ProbeItemResult(
    val id: String,
    val title: String,
    val status: ProbeStatus = ProbeStatus.IDLE,
    val summary: String = "未运行",
    val detail: String = ""
)
