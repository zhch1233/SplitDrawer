package com.splitdrawer.app.engine

import kotlin.random.Random

/**
 * Pure math and state-diff utilities for touch coordinate projection, keep-alive jitter,
 * and safe Quiet Mode overlay restoration.
 */
object KeepAliveMath {

    data class PointF2(val x: Float, val y: Float)

    /**
     * Projects a touch point on an overlay TextureView to the underlying VirtualDisplay coordinates.
     */
    fun mapViewToDisplay(
        viewX: Float,
        viewY: Float,
        viewWidth: Int,
        viewHeight: Int,
        displayWidth: Int,
        displayHeight: Int
    ): PointF2 {
        if (viewWidth <= 0 || viewHeight <= 0 || displayWidth <= 0 || displayHeight <= 0) {
            return PointF2(0f, 0f)
        }
        val normX = (viewX / viewWidth.toFloat()).coerceIn(0f, 1f)
        val normY = (viewY / viewHeight.toFloat()).coerceIn(0f, 1f)
        val mappedX = (normX * displayWidth).coerceIn(0f, (displayWidth - 1).toFloat())
        val mappedY = (normY * displayHeight).coerceIn(0f, (displayHeight - 1).toFloat())
        return PointF2(mappedX, mappedY)
    }

    /**
     * Computes a jittered keep-alive tap coordinate safely clamped inside the VirtualDisplay bounds.
     */
    fun computeKeepAlivePoint(
        normX: Float,
        normY: Float,
        displayWidth: Int,
        displayHeight: Int,
        jitterPx: Int,
        random: Random = Random.Default
    ): PointF2 {
        val baseX = normX.coerceIn(0.02f, 0.98f) * displayWidth
        val baseY = normY.coerceIn(0.02f, 0.98f) * displayHeight
        val safeJitter = jitterPx.coerceIn(0, 64)
        val dx = if (safeJitter > 0) random.nextInt(-safeJitter, safeJitter + 1).toFloat() else 0f
        val dy = if (safeJitter > 0) random.nextInt(-safeJitter, safeJitter + 1).toFloat() else 0f
        val finalX = (baseX + dx).coerceIn(2f, (displayWidth - 2).coerceAtLeast(2).toFloat())
        val finalY = (baseY + dy).coerceIn(2f, (displayHeight - 2).coerceAtLeast(2).toFloat())
        return PointF2(finalX, finalY)
    }

    /**
     * Computes which packages should be downgraded when enabling Quiet Mode:
     * only selected packages whose current AppOps mode is actively "allow".
     */
    fun computePackagesToSuppress(
        selectedPackages: Set<String>,
        currentModes: Map<String, String>
    ): Set<String> {
        return selectedPackages.filterTo(mutableSetOf()) { pkg ->
            currentModes[pkg].equals("allow", ignoreCase = true)
        }
    }

    /**
     * Computes which packages should be restored when disabling Quiet Mode:
     * ONLY packages previously suppressed by SplitDrawer, preventing unintended permission grants.
     */
    fun computePackagesToRestore(
        previouslySuppressed: Set<String>,
        installedPackages: Set<String>
    ): Set<String> {
        return previouslySuppressed.intersect(installedPackages)
    }

    /**
     * Returns true only when text can safely be sent via `input -d <id> text` without escaping issues.
     * Spaces, punctuation, and non-ASCII/CJK text return false so callers use Clipboard + KEYCODE_PASTE.
     */
    fun isSimpleInputText(text: String): Boolean {
        return text.isNotEmpty() && text.all { ch ->
            ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch in "._@/:+-"
        }
    }

    /**
     * Parses `dumpsys window displays` output to determine whether `displayId` currently has
     * a live focused app (`mFocusedApp != null`) or current focus window (`mCurrentFocus != null`).
     * This accurately detects both `finish()` AND Android 12-16 `moveTaskToBack()` on root Back!
     */
    fun parseWindowDisplayHasFocusedApp(dumpsysWindowDisplays: String, displayId: Int): Boolean {
        if (dumpsysWindowDisplays.isBlank() || displayId < 0) return true
        val targetRegex = Regex("""\bDisplay:\s*mDisplayId=(\d+)\b""")
        var inTargetDisplay = false
        var sawTargetDisplay = false
        for (rawLine in dumpsysWindowDisplays.lineSequence()) {
            val line = rawLine.trim()
            val m = targetRegex.find(line)
            if (m != null) {
                val id = m.groupValues[1].toIntOrNull()
                inTargetDisplay = (id == displayId)
                if (inTargetDisplay) sawTargetDisplay = true
                continue
            }
            if (inTargetDisplay) {
                if (line.startsWith("mFocusedApp=")) {
                    val v = line.substringAfter("mFocusedApp=").trim()
                    if (v.isNotEmpty() && !v.equals("null", ignoreCase = true)) return true
                }
                if (line.startsWith("mCurrentFocus=")) {
                    val v = line.substringAfter("mCurrentFocus=").trim()
                    if (v.isNotEmpty() && !v.equals("null", ignoreCase = true)) return true
                }
            }
        }
        return if (sawTargetDisplay) false else true
    }

    /**
     * Parses `dumpsys activity containers` output (supporting both `Display 11 name=...` on Android 14-16
     * and `Display #11` on older AOSP) to determine whether `displayId` currently hosts an ActivityRecord.
     */
    fun parseDisplayHasActivity(dumpsysContainersOutput: String, displayId: Int): Boolean {
        if (dumpsysContainersOutput.isBlank() || displayId < 0) return true
        val displayHeaderRegex = Regex("""\bDisplay #?(\d+)\b""")
        var inTargetDisplay = false
        for (rawLine in dumpsysContainersOutput.lineSequence()) {
            val line = rawLine.trim()
            val headerMatch = displayHeaderRegex.find(line)
            if (headerMatch != null && (line.contains("name=") || line.contains("Display #") || line.startsWith("├─ Display") || line.startsWith("└─ Display"))) {
                inTargetDisplay = headerMatch.groupValues[1].toIntOrNull() == displayId
                continue
            }
            if (inTargetDisplay && line.contains("ActivityRecord{")) {
                return true
            }
        }
        return false
    }
}
