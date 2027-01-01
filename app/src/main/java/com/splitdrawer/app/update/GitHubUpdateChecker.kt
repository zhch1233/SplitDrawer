package com.splitdrawer.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.splitdrawer.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

sealed class UpdateCheckResult {
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult()
    data class UpToDate(val currentVersion: String, val latestTag: String) : UpdateCheckResult()
    data class NoReleaseYet(val repoReleasesUrl: String) : UpdateCheckResult()
    data class Error(val message: String, val repoReleasesUrl: String) : UpdateCheckResult()
}

object GitHubUpdateChecker {

    const val REPO_OWNER = "zhch1233"
    const val REPO_NAME = "SplitDrawer"
    const val REPO_RELEASES_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/releases"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun checkLatestRelease(
        currentVersion: String = BuildConfig.VERSION_NAME
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 12_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "SplitDrawer-Android/$currentVersion")
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return@withContext UpdateCheckResult.NoReleaseYet(REPO_RELEASES_URL)
            }
            if (code !in 200..299) {
                return@withContext UpdateCheckResult.Error(
                    "GitHub API 返回 HTTP $code",
                    REPO_RELEASES_URL
                )
            }

            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val dto = json.decodeFromString<GitHubReleaseDto>(body)
            if (dto.tagName.isBlank() || dto.draft) {
                return@withContext UpdateCheckResult.NoReleaseYet(REPO_RELEASES_URL)
            }

            val apkAsset = VersionComparator.selectApkAsset(dto.assets)
            val info = ReleaseInfo(
                tagName = dto.tagName,
                title = dto.name.ifBlank { dto.tagName },
                notes = dto.body.ifBlank { "本次更新包含稳定性与体验优化。" },
                htmlUrl = dto.htmlUrl.ifBlank { REPO_RELEASES_URL },
                publishedAt = dto.publishedAt.take(10),
                apkName = apkAsset?.name,
                apkDownloadUrl = apkAsset?.browserDownloadUrl,
                apkSizeBytes = apkAsset?.size ?: 0L
            )

            if (VersionComparator.isNewer(dto.tagName, currentVersion)) {
                UpdateCheckResult.UpdateAvailable(info)
            } else {
                UpdateCheckResult.UpToDate(currentVersion, dto.tagName)
            }
        } catch (t: Throwable) {
            UpdateCheckResult.Error(
                "检查更新失败：${t.message ?: t.javaClass.simpleName}",
                REPO_RELEASES_URL
            )
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Streams the APK from GitHub Releases into cacheDir/updates/ with progress reporting.
     */
    suspend fun downloadApk(
        context: Context,
        release: ReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val urlStr = release.apkDownloadUrl
            ?: return@withContext Result.failure(IllegalStateException("该版本未附带可下载的 APK 文件"))
        if (!VersionComparator.isTrustedDownloadUrl(urlStr)) {
            return@withContext Result.failure(SecurityException("不受信任的下载地址"))
        }

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        updatesDir.listFiles()?.forEach { runCatching { it.delete() } }

        val safeTag = release.tagName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val partFile = File(updatesDir, "SplitDrawer-$safeTag.apk.part")
        val finalFile = File(updatesDir, "SplitDrawer-$safeTag.apk")

        var conn: HttpURLConnection? = null
        try {
            var currentUrl = urlStr
            var redirects = 0
            while (redirects < 5) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 25_000
                    setRequestProperty("User-Agent", "SplitDrawer-Android/${BuildConfig.VERSION_NAME}")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                        ?: return@withContext Result.failure(IllegalStateException("下载重定向地址缺失"))
                    conn.disconnect()
                    if (!VersionComparator.isTrustedDownloadUrl(loc)) {
                        return@withContext Result.failure(SecurityException("重定向到不受信任的域名"))
                    }
                    currentUrl = loc
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    return@withContext Result.failure(IllegalStateException("下载失败 (HTTP $code)"))
                }
                break
            }

            val activeConn = conn ?: return@withContext Result.failure(IllegalStateException("无法建立下载连接"))
            val total = activeConn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            var downloaded = 0L

            BufferedInputStream(activeConn.inputStream).use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        coroutineContext.ensureActive()
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                    output.flush()
                }
            }

            if (downloaded <= 0L) {
                partFile.delete()
                return@withContext Result.failure(IllegalStateException("下载文件为空"))
            }
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            Result.success(finalFile)
        } catch (t: Throwable) {
            runCatching { partFile.delete() }
            if (t is CancellationException) throw t
            Result.failure(t)
        } finally {
            conn?.disconnect()
        }
    }

    fun canInstallApks(context: Context): Boolean {
        return context.packageManager.canRequestPackageInstalls()
    }

    fun openUnknownSourcesSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun launchApkInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }

    fun openInBrowser(context: Context, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
