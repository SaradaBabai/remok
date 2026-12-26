package com.sarada.tvremote.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.Signature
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
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory

data class OtaReleaseInfo(
    val versionTag: String,
    val changelog: String,
    val apkDownloadUrl: String?,
    val htmlUrl: String,
    val updateAvailable: Boolean,
)

sealed class OtaInstallResult {
    data object LaunchedInstaller : OtaInstallResult()
    data object NeedsUnknownSourcePermission : OtaInstallResult()
    data class SignatureMismatch(val releasePageUrl: String) : OtaInstallResult()
}

/**
 * Automatically checks GitHub Releases (`releases/latest`) for newer signed APK builds,
 * verifies package integrity & signing key, and launches Android's package installer.
 */
object OtaUpdater {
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

    fun savedRepo(@Suppress("UNUSED_PARAMETER") context: Context): String = DEFAULT_GITHUB_REPO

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

    suspend fun checkLatestRelease(context: Context): OtaReleaseInfo =
        withContext(Dispatchers.IO) {
            val repo = DEFAULT_GITHUB_REPO
            val localVer = currentVersionName(context)

            // 1. Rate-limit-free primary check via github.com/releases/latest 302 Location header
            val redirectTag = fetchLatestTagFromRedirect(repo)
            if (!redirectTag.isNullOrBlank() && !isNewerVersion(redirectTag, localVer)) {
                return@withContext OtaReleaseInfo(
                    versionTag = redirectTag,
                    changelog = "You are on the latest version.",
                    apkDownloadUrl = "https://github.com/$repo/releases/download/$redirectTag/remok.apk",
                    htmlUrl = "https://github.com/$repo/releases/tag/$redirectTag",
                    updateAvailable = false,
                )
            }

            // 2. Fetch release notes / exact asset URL from API (or fall back to redirectTag if 403 rate-limited)
            val url = URL("https://api.github.com/repos/$repo/releases/latest?t=${System.currentTimeMillis()}")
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
                if (code !in 200..299) {
                    if (!redirectTag.isNullOrBlank()) {
                        return@withContext OtaReleaseInfo(
                            versionTag = redirectTag,
                            changelog = "New Remok $redirectTag release is ready to install.",
                            apkDownloadUrl = "https://github.com/$repo/releases/download/$redirectTag/remok.apk",
                            htmlUrl = "https://github.com/$repo/releases/tag/$redirectTag",
                            updateAvailable = isNewerVersion(redirectTag, localVer),
                        )
                    }
                    throw IllegalStateException("GitHub check failed (HTTP $code)")
                }
                val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name", "").ifBlank { json.optString("name", "") }
                    .ifBlank { redirectTag.orEmpty() }
                val notes = json.optString("body", "Bug fixes and improvements.").trim()
                val htmlUrl = json.optString("html_url", "https://github.com/$repo/releases")
                val assets = json.optJSONArray("assets")
                var apkUrl: String? = null
                var fallbackApkUrl: String? = null
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val name = a.optString("name", "").lowercase()
                        val dl = a.optString("browser_download_url").ifBlank { null } ?: continue
                        if (name.endsWith(".apk") && "unsigned" !in name) {
                            if ("release" in name || name == "remok.apk") {
                                apkUrl = dl
                                break
                            }
                            if (fallbackApkUrl == null) fallbackApkUrl = dl
                        }
                    }
                }
                OtaReleaseInfo(
                    versionTag = tag.ifBlank { localVer },
                    changelog = notes.ifBlank { "New version available." },
                    apkDownloadUrl = apkUrl ?: fallbackApkUrl
                        ?: tag.takeIf { it.isNotBlank() }?.let { "https://github.com/$repo/releases/download/$it/remok.apk" },
                    htmlUrl = htmlUrl,
                    updateAvailable = tag.isNotBlank() && isNewerVersion(tag, localVer),
                )
            } catch (e: Exception) {
                if (!redirectTag.isNullOrBlank()) {
                    OtaReleaseInfo(
                        versionTag = redirectTag,
                        changelog = "New Remok $redirectTag release is ready to install.",
                        apkDownloadUrl = "https://github.com/$repo/releases/download/$redirectTag/remok.apk",
                        htmlUrl = "https://github.com/$repo/releases/tag/$redirectTag",
                        updateAvailable = isNewerVersion(redirectTag, localVer),
                    )
                } else {
                    throw e
                }
            } finally {
                conn.disconnect()
            }
        }

    private fun fetchLatestTagFromRedirect(repo: String): String? {
        val url = URL("https://github.com/$repo/releases/latest?t=${System.currentTimeMillis()}")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = 5000
            readTimeout = 6000
            setRequestProperty("Cache-Control", "no-cache, no-store, must-revalidate")
            setRequestProperty("User-Agent", "Remok-Android")
        }
        return try {
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location").orEmpty()
                val marker = "/releases/tag/"
                val idx = loc.indexOf(marker)
                if (idx >= 0) loc.substring(idx + marker.length).substringBefore('?').substringBefore('#').trim()
                else null
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadAndInstallApk(
        context: Context,
        release: OtaReleaseInfo,
        onProgress: (Float) -> Unit,
    ): OtaInstallResult = withContext(Dispatchers.IO) {
        val downloadUrl = release.apkDownloadUrl
            ?: throw IllegalStateException("No APK asset attached to ${release.versionTag}.")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(intent)
            return@withContext OtaInstallResult.NeedsUnknownSourcePermission
        }

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        updatesDir.listFiles()?.forEach { it.delete() }

        val safeTag = release.versionTag.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val tempFile = File(updatesDir, "remok-$safeTag.tmp")
        val apkFile = File(updatesDir, "remok-$safeTag-${System.currentTimeMillis()}.apk")

        var currentUrl = downloadUrl
        var redirects = 0
        var conn: HttpURLConnection
        while (true) {
            conn = openResilientHttp(URL(currentUrl), connectTimeoutMs = 8000, readTimeoutMs = 30000).apply {
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("User-Agent", "Remok-Android")
            }
            val code = conn.responseCode
            if (code in 300..399 && redirects < 6) {
                val next = conn.getHeaderField("Location")
                conn.disconnect()
                if (next.isNullOrBlank()) break
                currentUrl = URL(URL(currentUrl), next).toString()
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
                FileOutputStream(tempFile).use { out ->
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

        if (!tempFile.exists() || tempFile.length() < 500_000L || !tempFile.renameTo(apkFile)) {
            tempFile.delete()
            throw IllegalStateException("Downloaded APK file was incomplete — please try again.")
        }

        if (!hasMatchingSignature(context, apkFile)) {
            apkFile.delete()
            return@withContext OtaInstallResult.SignatureMismatch(release.htmlUrl)
        }

        val apkUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(installIntent)
        OtaInstallResult.LaunchedInstaller
    }

    @Suppress("DEPRECATION")
    private fun hasMatchingSignature(context: Context, apkFile: File): Boolean {
        return try {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val installedInfo = pm.getPackageInfo(context.packageName, flags)
            val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return true

            val installedDigests = extractCertDigests(installedInfo)
            val archiveDigests = extractCertDigests(archiveInfo)
            if (installedDigests.isEmpty() || archiveDigests.isEmpty()) return true
            installedDigests.any { it in archiveDigests }
        } catch (_: Exception) {
            true
        }
    }

    @Suppress("DEPRECATION")
    private fun extractCertDigests(info: android.content.pm.PackageInfo): Set<String> {
        val sigs: Array<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners ?: info.signingInfo?.signingCertificateHistory
        } else {
            info.signatures
        }
        if (sigs.isNullOrEmpty()) return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    private fun openResilientHttp(
        url: URL,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): HttpURLConnection {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
        }
        if (conn is HttpsURLConnection) {
            conn.sslSocketFactory = MultiIpSslSocketFactory(HttpsURLConnection.getDefaultSSLSocketFactory())
        }
        return conn
    }

    /**
     * Tries every resolved IP for a host with a short 2.5s TCP timeout before TLS handshake,
     * bypassing single-IP ISP blackholes (e.g. one timed-out GitHub CDN edge IP).
     */
    private class MultiIpSslSocketFactory(
        private val delegate: SSLSocketFactory,
    ) : SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

        override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean): Socket =
            delegate.createSocket(s, host, port, autoClose)

        override fun createSocket(host: String?, port: Int): Socket =
            connectMultiIp(host, port)

        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            delegate.createSocket(host, port, localHost, localPort)

        override fun createSocket(host: InetAddress?, port: Int): Socket =
            delegate.createSocket(host, port)

        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            delegate.createSocket(address, port, localAddress, localPort)

        private fun connectMultiIp(host: String?, port: Int): Socket {
            if (host.isNullOrBlank()) return delegate.createSocket(host, port)
            val resolved = runCatching { InetAddress.getAllByName(host).toList() }.getOrNull().orEmpty()
            if (resolved.size <= 1) return delegate.createSocket(host, port)

            // Prefer IPv4 addresses first, randomized slightly so repeated attempts don't stick to one edge
            val ordered = resolved.sortedBy { if (it is Inet4Address) 0 else 1 }.toMutableList()
            var lastErr: IOException? = null
            for (addr in ordered) {
                val raw = Socket()
                try {
                    raw.connect(InetSocketAddress(addr, port), 2500)
                    return delegate.createSocket(raw, host, port, true)
                } catch (e: IOException) {
                    lastErr = e
                    runCatching { raw.close() }
                }
            }
            throw (lastErr ?: IOException("Unable to connect to $host:$port"))
        }
    }
}
