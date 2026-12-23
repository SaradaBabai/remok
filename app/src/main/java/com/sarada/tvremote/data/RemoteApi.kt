package com.sarada.tvremote.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class DiscoveredTv(
    val name: String,
    val host: String,
    val port: Int,
)

data class PcInfo(
    val hostname: String,
    val uptimeSeconds: Long,
    val ramUsedGb: Double,
    val ramTotalGb: Double,
    val ramPercent: Int,
    val scheduledAction: String?,
    val scheduledDelaySec: Int,
)

data class RemoteStatus(
    val state: String,
    val tvName: String?,
    val host: String?,
    val isOn: Boolean?,
    val currentApp: String?,
    val currentAppName: String?,
    val volumeLevel: Int?,
    val volumeMax: Int?,
    val muted: Boolean?,
    val lastError: String?,
    val discovered: List<DiscoveredTv>,
    val adbConnected: Boolean,
    val adbTarget: String?,
    val adbError: String?,
    val tunnelStatus: String,
    val tunnelUrl: String?,
    val pinConfigured: Boolean,
    val pc: PcInfo?,
)

data class BackgroundApp(
    val packageName: String,
    val name: String,
    val ramMb: Double,
)

data class AppHistoryEntry(
    val appId: String,
    val label: String,
    val lastSeen: Long,
    val count: Int,
)

data class TvDetails(
    val foregroundName: String?,
    val nowPlayingState: String?,
    val nowPlayingTitle: String?,
    val nowPlayingApp: String?,
    val ramUsedMb: Int?,
    val ramTotalMb: Int?,
    val ramFreeMb: Int?,
    val ramPercent: Int?,
    val adbConnected: Boolean,
    val adbError: String?,
    val backgroundApps: List<BackgroundApp>,
    val appHistory: List<AppHistoryEntry>,
    val isScreenOn: Boolean? = null,
)

data class ChatResponse(
    val reply: String,
    val pendingPcAction: String?,
    val pendingPcLabel: String?,
    val steps: List<String> = emptyList(),
    val suggestions: List<String> = emptyList(),
)

data class InstalledTvApp(
    val packageName: String,
    val name: String,
    val isUser: Boolean,
    val isTvLauncher: Boolean,
)

data class InstalledTvAppsResult(
    val adbConnected: Boolean,
    val apps: List<InstalledTvApp>,
    val error: String?,
)

data class CastUploadResult(
    val url: String,
    val adbConnected: Boolean,
    val launchedVia: String,
)

class UnauthorizedException(message: String) : Exception(message)

class RemoteApi(context: Context) {
    private val prefs = context.getSharedPreferences("tv_remote_prefs", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = prefs.getString("server_url", "") ?: ""
        set(value) {
            prefs.edit().putString("server_url", value.trim().trimEnd('/')).apply()
        }

    var anywhereUrl: String?
        get() = prefs.getString("anywhere_url", null)?.ifBlank { null }
        set(value) {
            val clean = value?.trim()?.trimEnd('/')
            prefs.edit().putString("anywhere_url", clean).apply()
        }

    var tailscaleTvIp: String?
        get() = prefs.getString("tailscale_tv_ip", null)?.ifBlank { null }
        set(value) {
            val clean = value?.trim()?.ifBlank { null }
            prefs.edit().putString("tailscale_tv_ip", clean).apply()
        }

    var geminiApiKey: String
        get() = prefs.getString("gemini_api_key", "") ?: ""
        set(value) {
            prefs.edit().putString("gemini_api_key", value.trim()).apply()
        }

    var sessionToken: String?
        get() = prefs.getString("session_token", null)
        set(value) {
            prefs.edit().putString("session_token", value).apply()
        }

    private suspend fun requestJson(path: String, method: String = "GET", body: JSONObject? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val url = URL("$serverUrl$path")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 6000
                readTimeout = 15000
                setRequestProperty("Accept", "application/json")
                sessionToken?.let { setRequestProperty("X-Session-Token", it) }
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            try {
                if (body != null) {
                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                val json = if (text.isNotBlank()) JSONObject(text) else JSONObject()
                if (code == 401) {
                    throw UnauthorizedException(json.optString("detail", "Access PIN required."))
                }
                if (code !in 200..299) {
                    throw Exception(json.optString("detail", "HTTP $code"))
                }
                json
            } finally {
                conn.disconnect()
            }
        }

    suspend fun login(pin: String): Boolean {
        val json = requestJson("/api/auth/login", "POST", JSONObject().put("pin", pin))
        val tok = json.optString("token", "")
        if (tok.isNotBlank()) sessionToken = tok
        return json.optBoolean("authorized", false)
    }

    suspend fun setPin(pin: String, requireOnLan: Boolean = false) {
        requestJson("/api/auth/set-pin", "POST", JSONObject().put("pin", pin).put("require_pin_lan", requireOnLan))
    }

    suspend fun getStatus(): RemoteStatus = parseStatus(requestJson("/api/status"))

    suspend fun discover(): RemoteStatus {
        val res = requestJson("/api/discover")
        return parseStatus(res.getJSONObject("status"))
    }

    suspend fun connectTv(host: String, name: String? = null): RemoteStatus {
        val body = JSONObject().put("host", host)
        if (!name.isNullOrBlank()) body.put("name", name)
        return parseStatus(requestJson("/api/connect", "POST", body))
    }

    suspend fun pairTv(pin: String): RemoteStatus =
        parseStatus(requestJson("/api/pair", "POST", JSONObject().put("pin", pin)))

    suspend fun disconnectTv(): RemoteStatus =
        parseStatus(requestJson("/api/disconnect", "POST", JSONObject()))

    suspend fun sendKey(keycode: String, direction: String = "SHORT") {
        requestJson("/api/key", "POST", JSONObject().put("keycode", keycode).put("direction", direction))
    }

    suspend fun sendText(text: String) {
        requestJson("/api/text", "POST", JSONObject().put("text", text))
    }

    suspend fun launchApp(target: String) {
        requestJson("/api/launch", "POST", JSONObject().put("target", target))
    }

    suspend fun sendChat(message: String, demoMode: Boolean = false): ChatResponse {
        val json = requestJson(
            "/api/chat",
            "POST",
            JSONObject().put("message", message).put("demo_mode", demoMode),
        )
        val pending = json.optJSONObject("pending_pc_action")
        val stepsArr = json.optJSONArray("steps")
        val sugArr = json.optJSONArray("suggestions")
        val steps = if (stepsArr != null) (0 until stepsArr.length()).mapNotNull { stepsArr.optString(it).ifBlank { null } } else emptyList()
        val suggestions = if (sugArr != null) (0 until sugArr.length()).mapNotNull { sugArr.optString(it).ifBlank { null } } else emptyList()
        return ChatResponse(
            reply = json.optString("reply", ""),
            pendingPcAction = pending?.optString("action"),
            pendingPcLabel = pending?.optString("label"),
            steps = steps,
            suggestions = suggestions,
        )
    }

    suspend fun getTvDetails(): TvDetails {
        val j = requestJson("/api/tv/details")
        val np = j.optJSONObject("now_playing")
        val mem = j.optJSONObject("mem")
        val adb = j.optJSONObject("adb")
        val bgArr = j.optJSONArray("background_apps") ?: JSONArray()
        val histArr = j.optJSONArray("app_history") ?: JSONArray()

        val bgApps = (0 until bgArr.length()).map { i ->
            val o = bgArr.getJSONObject(i)
            BackgroundApp(
                packageName = o.optString("package"),
                name = o.optString("name"),
                ramMb = o.optDouble("ram_mb", 0.0),
            )
        }

        val hist = (0 until histArr.length()).map { i ->
            val o = histArr.getJSONObject(i)
            AppHistoryEntry(
                appId = o.optString("app_id"),
                label = o.optString("label"),
                lastSeen = o.optLong("last_seen", 0L),
                count = o.optInt("count", 1),
            )
        }

        return TvDetails(
            foregroundName = j.optString("current_app_name").ifBlank { null },
            nowPlayingState = np?.optString("state")?.ifBlank { null },
            nowPlayingTitle = np?.optString("title")?.ifBlank { null },
            nowPlayingApp = np?.optString("app_name")?.ifBlank { null },
            ramUsedMb = if (mem != null) mem.optInt("used_mb") else null,
            ramTotalMb = if (mem != null) mem.optInt("total_mb") else null,
            ramFreeMb = if (mem != null) mem.optInt("free_mb") else null,
            ramPercent = if (mem != null) mem.optInt("percent") else null,
            adbConnected = adb?.optBoolean("connected", false) ?: false,
            adbError = adb?.optString("error")?.ifBlank { null },
            backgroundApps = bgApps,
            appHistory = hist,
        )
    }

    suspend fun connectTvAdb() {
        requestJson("/api/tv/adb/connect", "POST", JSONObject())
    }

    suspend fun disconnectTvAdb() {
        requestJson("/api/tv/adb/disconnect", "POST", JSONObject())
    }

    suspend fun stopBackgroundApp(pkg: String) {
        requestJson("/api/tv/ram/kill", "POST", JSONObject().put("package", pkg))
    }

    suspend fun clearBackgroundApps(): Int {
        val j = requestJson("/api/tv/ram/clear", "POST", JSONObject())
        return j.optInt("stopped_count", 0)
    }

    suspend fun getInstalledApps(includeSystem: Boolean = false): InstalledTvAppsResult {
        val path = if (includeSystem) "/api/tv/apps?include_system=true" else "/api/tv/apps"
        val j = requestJson(path)
        val arr = j.optJSONArray("apps") ?: JSONArray()
        val list = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val pkg = o.optString("package")
            InstalledTvApp(
                packageName = pkg,
                name = o.optString("name", pkg).ifBlank { pkg },
                isUser = o.optBoolean("is_user", false),
                isTvLauncher = o.optBoolean("is_tv_launcher", false),
            )
        }
        return InstalledTvAppsResult(
            adbConnected = j.optBoolean("adb_connected", false),
            apps = list,
            error = j.optString("error").ifBlank { null },
        )
    }

    suspend fun castFile(bytes: ByteArray, fileName: String, mimeType: String): CastUploadResult =
        withContext(Dispatchers.IO) {
            val boundary = "----TvRemoteBoundary${System.currentTimeMillis()}"
            val url = URL("$serverUrl/api/cast/upload")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 30000
                doOutput = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                sessionToken?.let { setRequestProperty("X-Session-Token", it) }
            }
            try {
                conn.outputStream.use { out ->
                    val safeName = fileName.replace("\"", "_")
                    val header = buildString {
                        append("--").append(boundary).append("\r\n")
                        append("Content-Disposition: form-data; name=\"file\"; filename=\"").append(safeName).append("\"\r\n")
                        append("Content-Type: ").append(mimeType.ifBlank { "application/octet-stream" }).append("\r\n\r\n")
                    }
                    out.write(header.toByteArray(Charsets.UTF_8))
                    out.write(bytes)
                    out.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                val json = if (text.isNotBlank()) JSONObject(text) else JSONObject()
                if (code == 401) throw UnauthorizedException(json.optString("detail", "Access PIN required."))
                if (code !in 200..299) throw Exception(json.optString("detail", "HTTP $code"))
                CastUploadResult(
                    url = json.optString("url"),
                    adbConnected = json.optBoolean("adb_connected", false),
                    launchedVia = json.optString("launched_via", "none"),
                )
            } finally {
                conn.disconnect()
            }
        }

    suspend fun pcPower(action: String, delaySeconds: Int = 30): String {
        val j = requestJson("/api/pc/power", "POST", JSONObject().put("action", action).put("delay_seconds", delaySeconds))
        return j.optString("message", "Done")
    }

    suspend fun startTunnel(): String? {
        val j = requestJson("/api/tunnel/start", "POST", JSONObject())
        return j.optString("public_url").ifBlank { null }
    }

    suspend fun stopTunnel() {
        requestJson("/api/tunnel/stop", "POST", JSONObject())
    }

    private fun parseStatus(j: JSONObject): RemoteStatus {
        val discArr = j.optJSONArray("discovered") ?: JSONArray()
        val discovered = (0 until discArr.length()).map { i ->
            val d = discArr.getJSONObject(i)
            DiscoveredTv(
                name = d.optString("name", d.optString("host")),
                host = d.optString("host"),
                port = d.optInt("port", 6466),
            )
        }
        val adb = j.optJSONObject("adb")
        val tun = j.optJSONObject("tunnel")
        val pcObj = j.optJSONObject("pc")
        val sched = pcObj?.optJSONObject("scheduled_action")

        return RemoteStatus(
            state = j.optString("state", "disconnected"),
            tvName = j.optString("tv_name").ifBlank { null },
            host = j.optString("host").ifBlank { null },
            isOn = if (j.has("is_on") && !j.isNull("is_on")) j.optBoolean("is_on") else null,
            currentApp = j.optString("current_app").ifBlank { null },
            currentAppName = j.optString("current_app_name").ifBlank { null },
            volumeLevel = if (j.has("volume_level") && !j.isNull("volume_level")) j.optInt("volume_level") else null,
            volumeMax = if (j.has("volume_max") && !j.isNull("volume_max")) j.optInt("volume_max") else null,
            muted = if (j.has("muted") && !j.isNull("muted")) j.optBoolean("muted") else null,
            lastError = j.optString("last_error").ifBlank { null },
            discovered = discovered,
            adbConnected = adb?.optBoolean("connected", false) ?: false,
            adbTarget = adb?.optString("target")?.ifBlank { null },
            adbError = adb?.optString("error")?.ifBlank { null },
            tunnelStatus = tun?.optString("status", "stopped") ?: "stopped",
            tunnelUrl = tun?.optString("public_url")?.ifBlank { null },
            pinConfigured = j.optBoolean("pin_configured", false),
            pc = pcObj?.let {
                PcInfo(
                    hostname = it.optString("hostname", "PC"),
                    uptimeSeconds = it.optLong("uptime_seconds", 0L),
                    ramUsedGb = it.optDouble("ram_used_gb", 0.0),
                    ramTotalGb = it.optDouble("ram_total_gb", 0.0),
                    ramPercent = it.optInt("ram_percent", 0),
                    scheduledAction = sched?.optString("action")?.ifBlank { null },
                    scheduledDelaySec = sched?.optInt("delay_seconds", 30) ?: 30,
                )
            },
        )
    }
}
