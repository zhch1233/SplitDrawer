package com.splitdrawer.app

import com.splitdrawer.app.engine.KeepAliveMath
import com.splitdrawer.app.model.DrawerPreset
import com.splitdrawer.app.model.KeepAliveActionType
import com.splitdrawer.app.model.KeepAliveConfig
import com.splitdrawer.app.model.PresetAppEntry
import com.splitdrawer.app.model.TaskDisplayMode
import com.splitdrawer.app.update.GitHubAssetDto
import com.splitdrawer.app.update.VersionComparator
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CoreLogicUnitTest {

    @Test
    fun mapViewToDisplay_scalesAndClampsCorrectly() {
        val center = KeepAliveMath.mapViewToDisplay(150f, 300f, 300, 600, 720, 1280)
        assertEquals(360f, center.x, 0.01f)
        assertEquals(640f, center.y, 0.01f)

        val negative = KeepAliveMath.mapViewToDisplay(-50f, -10f, 300, 600, 720, 1280)
        assertEquals(0f, negative.x, 0.01f)
        assertEquals(0f, negative.y, 0.01f)

        val overflow = KeepAliveMath.mapViewToDisplay(999f, 999f, 300, 600, 720, 1280)
        assertEquals(719f, overflow.x, 0.01f)
        assertEquals(1279f, overflow.y, 0.01f)
    }

    @Test
    fun mapViewToDisplay_handlesZeroDimensionsSafely() {
        val zero = KeepAliveMath.mapViewToDisplay(100f, 100f, 0, 0, 720, 1280)
        assertEquals(0f, zero.x, 0.01f)
        assertEquals(0f, zero.y, 0.01f)
    }

    @Test
    fun computeKeepAlivePoint_staysInsideSafeBoundsWithJitter() {
        val rng = Random(42)
        repeat(100) {
            val pt = KeepAliveMath.computeKeepAlivePoint(
                normX = 0.0f,
                normY = 1.0f,
                displayWidth = 720,
                displayHeight = 1280,
                jitterPx = 30,
                random = rng
            )
            assertTrue("x out of bounds: ${pt.x}", pt.x in 2f..718f)
            assertTrue("y out of bounds: ${pt.y}", pt.y in 2f..1278f)
        }
    }

    @Test
    fun quietModeDiff_onlySuppressesAllowedAndRestoresPreviouslySuppressed() {
        val selected = setOf("com.a", "com.b", "com.c")
        val modes = mapOf("com.a" to "allow", "com.b" to "default", "com.c" to "ignore")
        val toSuppress = KeepAliveMath.computePackagesToSuppress(selected, modes)
        assertEquals(setOf("com.a"), toSuppress)

        val installed = setOf("com.a", "com.d")
        val toRestore = KeepAliveMath.computePackagesToRestore(setOf("com.a", "com.uninstalled"), installed)
        assertEquals(setOf("com.a"), toRestore)
    }

    @Test
    fun presetAndKeepAliveSerialization_roundTripsCleanly() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val preset = DrawerPreset(
            id = "p1",
            name = "Live + Task",
            entries = listOf(
                PresetAppEntry("com.example.video", "Video", "com.example.video/.Main", TaskDisplayMode.MINI_FLOAT),
                PresetAppEntry("com.example.task", "Task", "com.example.task/.Main", TaskDisplayMode.DRAWER_HIDDEN)
            )
        )
        val encoded = json.encodeToString(preset)
        val decoded = json.decodeFromString<DrawerPreset>(encoded)
        assertEquals(preset, decoded)

        val ka = KeepAliveConfig(
            enabled = true,
            intervalSeconds = 30,
            normX = 0.25f,
            normY = 0.75f,
            jitterPx = 12,
            actionType = KeepAliveActionType.MICRO_SWIPE
        )
        assertEquals(ka, json.decodeFromString<KeepAliveConfig>(json.encodeToString(ka)))
    }

    @Test
    fun isSimpleInputText_distinguishesSafeAsciiFromUnicodeAndSpaces() {
        assertTrue(KeepAliveMath.isSimpleInputText("Hello123_test-01"))
        assertTrue(!KeepAliveMath.isSimpleInputText(""))
        assertTrue(!KeepAliveMath.isSimpleInputText("hello world"))
        assertTrue(!KeepAliveMath.isSimpleInputText("中文测试"))
        assertTrue(!KeepAliveMath.isSimpleInputText("a&b;c"))
    }

    @Test
    fun parseDisplayHasActivity_detectsEmptyVsActiveVirtualDisplay() {
        val sample = """
            ├─ Display 0 name="BuiltIn" type=undefined
              Task=100
                ActivityRecord{111 u0 com.home/.Main t100}
            ├─ Display 10 name="SD_empty" type=undefined
              DefaultTaskDisplayArea
            ├─ Display 11 name="SD_active" type=undefined
              Task=1154
                ActivityRecord{61970201 u0 com.example.app/.MainActivity t1154}
        """.trimIndent()
        assertTrue(KeepAliveMath.parseDisplayHasActivity(sample, 0))
        assertTrue(!KeepAliveMath.parseDisplayHasActivity(sample, 10))
        assertTrue(KeepAliveMath.parseDisplayHasActivity(sample, 11))
    }

    @Test
    fun parseWindowDisplayHasFocusedApp_detectsMoveTaskToBackEmptyDisplays() {
        val sample = """
            Display: mDisplayId=10 (organized)
              mCurrentFocus=null
              mFocusedApp=null
            Display: mDisplayId=11 (organized)
              mCurrentFocus=Window{123 u0 com.example.app/.Main}
              mFocusedApp=ActivityRecord{456 u0 com.example.app/.Main t1154}
            Display: mDisplayId=0 (organized)
              mCurrentFocus=Window{789 u0 com.launcher/.Home}
              mFocusedApp=ActivityRecord{999 u0 com.launcher/.Home t2}
        """.trimIndent()
        assertTrue(!KeepAliveMath.parseWindowDisplayHasFocusedApp(sample, 10))
        assertTrue(KeepAliveMath.parseWindowDisplayHasFocusedApp(sample, 11))
        assertTrue(KeepAliveMath.parseWindowDisplayHasFocusedApp(sample, 0))
    }

    @Test
    fun versionComparator_handlesSemverPrereleaseAndTrustedUrls() {
        assertTrue(VersionComparator.isNewer("v0.3.1", "0.3.0"))
        assertTrue(VersionComparator.isNewer("v0.10.0", "v0.3.9"))
        assertTrue(VersionComparator.isNewer("1.0.0", "1.0.0-beta.1"))
        assertTrue(!VersionComparator.isNewer("v0.3.0", "0.3.0"))
        assertTrue(!VersionComparator.isNewer("v0.2.9", "0.3.0"))
        assertTrue(!VersionComparator.isNewer("v1.0.0-rc.1", "1.0.0"))

        assertTrue(VersionComparator.isTrustedDownloadUrl("https://github.com/zhch1233/SplitDrawer/releases/download/v0.3.0/app.apk"))
        assertTrue(VersionComparator.isTrustedDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/test.apk"))
        assertTrue(!VersionComparator.isTrustedDownloadUrl("http://github.com/insecure.apk"))
        assertTrue(!VersionComparator.isTrustedDownloadUrl("https://evil.example.com/fake.apk"))

        val selected = VersionComparator.selectApkAsset(
            listOf(
                GitHubAssetDto("notes.txt", 100, "https://github.com/zhch1233/SplitDrawer/releases/download/v0.3.0/notes.txt"),
                GitHubAssetDto("SplitDrawer-v0.3.0-debug.apk", 5000, "https://github.com/zhch1233/SplitDrawer/releases/download/v0.3.0/SplitDrawer-v0.3.0-debug.apk"),
                GitHubAssetDto("SplitDrawer-v0.3.0-release.apk", 4000, "https://github.com/zhch1233/SplitDrawer/releases/download/v0.3.0/SplitDrawer-v0.3.0-release.apk")
            )
        )
        assertEquals("SplitDrawer-v0.3.0-release.apk", selected?.name)
    }
}
