package com.sarada.tvremote.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class OtaReleaseInfo(
    val versionTag: String,
    val changelog: String,
    val apkDownloadUrl: String?,
    val htmlUrl: String,
    val updateAvailable: Boolean,
)

/**
 * Checks GitHub Releases (`releases/latest`) for newer APK builds, downloads updates into cache,
 * and launches Android's system package installer via FileProvider.
 */
object OtaUpdater {
    /**
     * Set your public GitHub repository before publishing (e.g. "sarada/remok").
     * Users can also set or override this in Settings -> App Updates.
     */
    const val DEFAULT_GITHUB_REPO = "SaradaBabai/remok"

    fun currentVersionName(context: Context): String {
        return try {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.versionName ?: "2.0"
        } catch (_: Exception) {
            "2.0"
        }
    }

    fun savedRepo(context: Context): String {
        val prefs = context.getSharedPreferences("tv_remote_prefs", Context.MODE_PRIVATE)
        return prefs.getString("ota_github_repo", DEFAULT_GITHUB_REPO)?.trim().orEmpty()
    }

    fun saveRepo(context: Context, repo: String) {
        context.getSharedPreferences("tv_remote_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("ota_github_repo", repo.trim().trim('/'))
            .apply()
    }

    fun isNewerVersion(remoteTag: String, localVersion: String): Boolean {
        val rParts = remoteTag.trim().removePrefix("v").removePrefix("V")
            .split(Regex("[^0-9]+")).mapNotNull { it.toIntOrNull() }
        val lParts = localVersion.trim().removePrefix("v").removePrefix("V")
            .split(Regex("[^0-9]+")).mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val rv = rParts.getOrElse(i) { 0 }
            val lv = lParts.getOrElse(i) { 0 }
            if (rv > lv) return true
            if (rv < lv) return false
        }
        return false
    }

    suspend fun checkLatestRelease(context: Context, repoOverride: String? = null): OtaReleaseInfo =
        withContext(Dispatchers.IO) {
            val repo = (repoOverride ?: savedRepo(context)).trim().trim('/')
            if (repo.isEmpty() || '/' !in repo) {
                throw IllegalStateException("Set GitHub repo (e.g. username/remok) in Settings → App Updates.")
            }
            val url = URL("https://api.github.com/repos/$repo/releases/latest")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                useCaches = false
                connectTimeout = 5000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("Cache-Control", "no-cache, no-store, must-revalidate")
                setRequestProperty("Pragma", "no-cache")
                setRequestProperty("User-Agent", "Remok-Android")
            }
            try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                val body = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                if (code == 404) {
                    throw IllegalStateException("No published GitHub Release found yet for $repo.")
                }
                if (code !in 200..299) {
                    throw IllegalStateException("GitHub check failed (HTTP $code)")
                }
                val json = JSONObject(body)
                val tag = json.optString("tag_name", "").ifBlank { json.optString("name", "") }
                val notes = json.optString("body", "Bug fixes and improvements.").trim()
                val htmlUrl = json.optString("html_url", "https://github.com/$repo/releases")
                val assets = json.optJSONArray("assets")
                var apkUrl: String? = null
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val name = a.optString("name", "").lowercase()
                        if (name.endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url").ifBlank { null }
                            break
                        }
                    }
                }
                val localVer = currentVersionName(context)
                OtaReleaseInfo(
                    versionTag = tag.ifBlank { localVer },
                    changelog = notes.ifBlank { "New version available." },
                    apkDownloadUrl = apkUrl,
                    htmlUrl = htmlUrl,
                    updateAvailable = tag.isNotBlank() && isNewerVersion(tag, localVer),
                )
            } finally {
                conn.disconnect()
            }
        }

    suspend fun downloadAndInstallApk(
        context: Context,
        downloadUrl: String,
        onProgress: (Float) -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(intent)
            return@withContext false
        }

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(updatesDir, "remok-update.apk")

        var currentUrl = downloadUrl
        var redirects = 0
        var conn: HttpURLConnection
        while (true) {
            conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                useCaches = false
                connectTimeout = 8000
                readTimeout = 25000
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("User-Agent", "Remok-Android")
            }
            val code = conn.responseCode
            if (code in 300..399 && redirects < 5) {
                val next = conn.getHeaderField("Location")
                conn.disconnect()
                if (next.isNullOrBlank()) break
                currentUrl = next
                redirects++
            } else {
                break
            }
        }

        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Download failed (HTTP ${conn.responseCode})")
            }
            val total = conn.contentLengthLong.coerceAtLeast(1L)
            var downloaded = 0L
            var lastReportedPct = -1
            conn.inputStream.use { inp ->
                FileOutputStream(apkFile).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        downloaded += n
                        val frac = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        val pct = (frac * 100f).toInt()
                        if (pct >= lastReportedPct + 2 || frac >= 1f) {
                            lastReportedPct = pct
                            onProgress(frac)
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }

        val apkUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(installIntent)
        true
    }
}
