package com.splitdrawer.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.splitdrawer.app.BuildConfig
import com.splitdrawer.app.update.GitHubUpdateChecker
import com.splitdrawer.app.update.ReleaseInfo
import com.splitdrawer.app.update.VersionComparator
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun UpdateAvailableDialog(
    release: ReleaseInfo,
    onDismiss: () -> Unit,
    onIgnoreVersion: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var downloading by remember { mutableStateOf(false) }
    var downloadedBytes by remember { mutableLongStateOf(0L) }
    var totalBytes by remember { mutableLongStateOf(release.apkSizeBytes) }
    var downloadError by remember { mutableStateOf<String?>(null) }
    var downloadedFile by remember { mutableStateOf<File?>(null) }
    var needsInstallPerm by remember { mutableStateOf(false) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }

    fun triggerInstall(file: File) {
        if (GitHubUpdateChecker.canInstallApks(context)) {
            needsInstallPerm = false
            GitHubUpdateChecker.launchApkInstaller(context, file)
        } else {
            needsInstallPerm = true
            GitHubUpdateChecker.openUnknownSourcesSettings(context)
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (!downloading) onDismiss()
        },
        title = {
            Text(
                text = "发现新版本 ${release.tagName}",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "当前版本：v${BuildConfig.VERSION_NAME}  →  最新：${release.tagName}" +
                        if (release.publishedAt.isNotBlank()) "（${release.publishedAt}）" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )

                if (release.apkSizeBytes > 0L) {
                    Text(
                        text = "安装包：${release.apkName.orEmpty()}（${VersionComparator.formatBytes(release.apkSizeBytes)}）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = release.notes,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                if (downloading) {
                    val progress = if (totalBytes > 0L) {
                        (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        -1f
                    }
                    if (progress >= 0f) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "正在下载：${(progress * 100).toInt()}% (${VersionComparator.formatBytes(downloadedBytes)} / ${VersionComparator.formatBytes(totalBytes)})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = "正在下载：${VersionComparator.formatBytes(downloadedBytes)}...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                if (needsInstallPerm) {
                    Text(
                        text = "请在系统设置中允许「分屏抽屉」安装未知应用，返回后点击下方「立即安装」即可完成更新。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }

                if (!downloadError.isNullOrBlank()) {
                    Text(
                        text = downloadError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = !downloading,
                        onClick = { GitHubUpdateChecker.openInBrowser(context, release.htmlUrl) }
                    ) {
                        Text("浏览器打开")
                    }
                    TextButton(
                        enabled = !downloading,
                        onClick = { onIgnoreVersion(release.tagName) }
                    ) {
                        Text("忽略此版本")
                    }
                }
            }
        },
        confirmButton = {
            when {
                downloading -> {
                    OutlinedButton(onClick = {
                        downloadJob?.cancel()
                        downloadJob = null
                        downloading = false
                        downloadError = "已取消下载"
                    }) {
                        Text("取消下载")
                    }
                }
                downloadedFile != null -> {
                    Button(onClick = { downloadedFile?.let { triggerInstall(it) } }) {
                        Text("立即安装")
                    }
                }
                release.apkDownloadUrl != null -> {
                    Button(onClick = {
                        downloadError = null
                        downloading = true
                        downloadedBytes = 0L
                        downloadJob = scope.launch {
                            val res = GitHubUpdateChecker.downloadApk(context, release) { done, total ->
                                downloadedBytes = done
                                if (total > 0L) totalBytes = total
                            }
                            downloading = false
                            res.onSuccess { file ->
                                downloadedFile = file
                                triggerInstall(file)
                            }.onFailure { err ->
                                downloadError = err.message ?: "下载失败，可尝试用浏览器打开"
                            }
                        }
                    }) {
                        Text("立即下载更新")
                    }
                }
                else -> {
                    Button(onClick = { GitHubUpdateChecker.openInBrowser(context, release.htmlUrl) }) {
                        Text("前往 GitHub 下载")
                    }
                }
            }
        },
        dismissButton = {
            if (!downloading) {
                TextButton(onClick = onDismiss) {
                    Text("暂不更新")
                }
            }
        }
    )
}
