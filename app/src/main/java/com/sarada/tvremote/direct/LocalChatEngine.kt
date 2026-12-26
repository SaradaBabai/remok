package com.sarada.tvremote.direct

import android.text.Html
import com.sarada.tvremote.data.InstalledTvApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class LocalChatResult(
    val reply: String,
    val steps: List<String> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val sleepTimerMinutes: Int? = null, // >0 sets timer, -1 cancels timer
)

/** Pro Remok AI engine: Tenglish-native local command planner + optional Gemini Live context brain. */
object LocalChatEngine {
    private val APP_ALIASES = listOf(
        Triple(listOf("youtube music", "yt music"), "https://music.youtube.com", "YouTube Music"),
        Triple(listOf("youtube", "yt"), "https://www.youtube.com", "YouTube"),
        Triple(listOf("netflix"), "https://www.netflix.com", "Netflix"),
        Triple(listOf("prime video", "amazon prime", "prime"), "https://app.primevideo.com", "Prime Video"),
        Triple(listOf("jiohotstar", "jio hotstar", "hotstar", "disney+"), "https://www.hotstar.com", "JioHotstar"),
        Triple(listOf("jiocinema", "jio cinema"), "com.jio.media.stb.ondemand", "JioCinema"),
        Triple(listOf("jiotv", "jio tv"), "com.jio.web.androidtv", "JioTV"),
        Triple(listOf("etv win", "etvwin", "etv"), "com.etvwin.androidtv", "ETV Win"),
        Triple(listOf("sonyliv", "sony liv"), "com.sonyliv", "SonyLIV"),
        Triple(listOf("zee5", "zee 5"), "com.graymatrix.did", "ZEE5"),
        Triple(listOf("spotify"), "https://open.spotify.com", "Spotify"),
        Triple(listOf("play store", "google play", "playstore"), "com.android.vending", "Google Play Store"),
        Triple(listOf("apple tv", "appletv"), "com.apple.atve.sony.appletv", "Apple TV"),
        Triple(listOf("cloudstream", "cloudstream3"), "com.lagradost.cloudstream3", "CloudStream3"),
        Triple(listOf("vlc", "vlc player"), "org.videolan.vlc", "VLC"),
        Triple(listOf("downloader"), "com.esaba.downloader", "Downloader"),
        Triple(listOf("aha", "ahaflix"), "com.ahaflix.androidtv", "Aha"),
        Triple(listOf("settings", "tv settings"), "KEYCODE_SETTINGS", "Settings"),
    )

    private val KEY_TABLE = listOf(
        Triple(listOf("play pause", "play/pause", "pause", "resume"), "KEYCODE_MEDIA_PLAY_PAUSE", "Toggled Play/Pause"),
        Triple(listOf("stop media", "stop playback"), "KEYCODE_MEDIA_STOP", "Stopped playback"),
        Triple(listOf("fast forward", "forward", "seek forward"), "KEYCODE_MEDIA_FAST_FORWARD", "Fast-forwarded"),
        Triple(listOf("rewind", "seek back"), "KEYCODE_MEDIA_REWIND", "Rewound"),
        Triple(listOf("next video", "next episode", "next", "skip"), "KEYCODE_MEDIA_NEXT", "Skipped to next"),
        Triple(listOf("previous video", "previous", "prev"), "KEYCODE_MEDIA_PREVIOUS", "Went to previous"),
        Triple(listOf("unmute", "mute"), "KEYCODE_MUTE", "Toggled Mute"),
        Triple(listOf("home screen", "go home", "home"), "KEYCODE_HOME", "Went Home"),
        Triple(listOf("go back", "back", "return"), "KEYCODE_BACK", "Pressed Back"),
        Triple(listOf("ok", "select", "click", "press enter", "enter"), "KEYCODE_DPAD_CENTER", "Pressed OK"),
        Triple(listOf("menu", "options"), "KEYCODE_MENU", "Opened Menu"),
        Triple(listOf("info", "details"), "KEYCODE_INFO", "Pressed Info"),
        Triple(listOf("guide", "tv guide"), "KEYCODE_GUIDE", "Opened TV Guide"),
        Triple(listOf("captions", "subtitles", "cc"), "KEYCODE_CAPTIONS", "Toggled Subtitles"),
        Triple(listOf("all apps", "app drawer"), "KEYCODE_ALL_APPS", "Opened Apps Drawer"),
        Triple(listOf("assistant", "voice assistant", "mic"), "KEYCODE_ASSIST", "Triggered Assistant"),
        Triple(listOf("channel up", "ch up"), "KEYCODE_CHANNEL_UP", "Channel Up"),
        Triple(listOf("channel down", "ch down"), "KEYCODE_CHANNEL_DOWN", "Channel Down"),
    )

    private suspend fun searchYouTubeVideo(query: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val conn = (URL("https://www.youtube.com/results?search_query=$encoded").openConnection() as HttpURLConnection).apply {
            connectTimeout = 7000
            readTimeout = 8000
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
            )
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        }
        try {
            val htmlText = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            val pairMatch = Regex(
                """"videoRenderer":\{"videoId":"([A-Za-z0-9_-]{11})".*?"title":\{"runs":\[\{"text":"([^"\\]{1,120})"""",
                RegexOption.DOT_MATCHES_ALL
            ).find(htmlText)
            if (pairMatch != null) {
                val vid = pairMatch.groupValues[1]
                val title = Html.fromHtml(pairMatch.groupValues[2], Html.FROM_HTML_MODE_LEGACY).toString()
                return@withContext vid to title
            }
            val idMatch = Regex(""""videoId":"([A-Za-z0-9_-]{11})"""").find(htmlText)
            if (idMatch != null) {
                return@withContext idMatch.groupValues[1] to query
            }
            null
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun normalizeTenglish(raw: String): String {
        var s = raw.lowercase().trim()
        val pairs = listOf(
            Regex("""\bopen\s+chey(?:i|andi)?\b""") to "open",
            Regex("""\bplay\s+chey(?:i|andi)?\b""") to "play",
            Regex("""\bsearch\s+chey(?:i|andi)?\b""") to "search",
            Regex("""\boff\s+chey(?:i|andi)?\b""") to "turn off",
            Regex("""\bon\s+chey(?:i|andi)?\b""") to "turn on",
            Regex("""\bpettu\b""") to "play",
            Regex("""\bteruvu\b""") to "open",
            Regex("""\baapei\b""") to "turn off",
            Regex("""\baapu\b""") to "pause",
            Regex("""\bpenchu\b""") to "up",
            Regex("""\bthagginchu\b""") to "down",
            Regex("""\bsound\b""") to "volume",
            Regex("""\bslow\s+ga\s+undi\b""") to "boost ram",
            Regex("""\blag\s+avutundi\b""") to "boost ram",
            Regex("""\bclean\s+chey\b""") to "clear ram",
            Regex("""\bunda\b""") to "status",
            Regex("""\blo\b""") to " in ",
            Regex("""\bchesi\b""") to "and",
            Regex("""\bmariyu\b""") to "and",
        )
        for ((pat, repl) in pairs) s = pat.replace(s, repl)
        return s.replace(Regex("""\s+"""), " ").trim()
    }

    private fun extractCount(lower: String, defaultVal: Int = 1, cap: Int = 20): Int {
        val m = Regex("""\b(\d+)\b""").find(lower) ?: return defaultVal
        return m.groupValues[1].toIntOrNull()?.coerceIn(1, cap) ?: defaultVal
    }

    private fun matchApp(clause: String, installedApps: List<InstalledTvApp>): Pair<String, String>? {
        val clean = clause.lowercase().trim()
        for ((aliases, target, label) in APP_ALIASES) {
            for (alias in aliases.sortedByDescending { it.length }) {
                if (Regex("""\b${Regex.escape(alias)}\b""").containsMatchIn(clean)) {
                    return target to label
                }
            }
        }
        for (app in installedApps) {
            val n = app.name.lowercase()
            val p = app.packageName.lowercase()
            if (n.isNotBlank() && Regex("""\b${Regex.escape(n)}\b""").containsMatchIn(clean)) {
                return app.packageName to app.name
            }
            if (p.isNotBlank() && p in clean) {
                return app.packageName to app.name
            }
        }
        val words = Regex("""[a-z0-9]+""").findAll(clean).map { it.value }.filter {
            it.length >= 3 && it !in setOf("open", "launch", "start", "search", "play", "watch", "and", "the", "app")
        }.toList()
        for (w in words) {
            installedApps.firstOrNull { w in it.name.lowercase() || w in it.packageName.lowercase() }?.let {
                return it.packageName to it.name
            }
        }
        return null
    }

    private fun splitClauses(norm: String): List<String> {
        val rawParts = norm.split(Regex("""\s*(?:;|&&|\bthen\b|\band\s+then\b|,\s*(?:and\s+)?)\s*"""))
        val out = mutableListOf<String>()
        for (p in rawParts) {
            val t = p.trim(' ', '.', ',')
            if (t.isEmpty()) continue
            val m = Regex("""^(.+?)\s+\band\b\s+((?:volume|vol|mute|unmute|pause|resume|home|back|up|down|left|right|hdmi|sleep|boost|clear).+)$""").find(t)
            if (m != null) {
                out.add(m.groupValues[1].trim())
                out.add(m.groupValues[2].trim())
            } else {
                out.add(t)
            }
        }
        return out
    }

    private suspend fun askGeminiPlanner(
        userPrompt: String,
        apiKey: String,
        tvStatusSummary: String,
        appNames: List<String>,
    ): JSONObject? = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext null
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
        val sys = """
You are Remok AI, a smart Android TV copilot inside the Remok Android app.
Live TV Context: $tvStatusSummary
Installed Apps: ${appNames.take(25).joinToString(", ")}

Respond ONLY with valid JSON:
{
  "reply": "Short helpful reply (Tenglish or English matching user)",
  "actions": [
    {"type": "launch", "target": "app name or package"},
    {"type": "youtube_play", "query": "video search query"},
    {"type": "in_app_search", "app": "app name", "query": "search text"},
    {"type": "key", "code": "KEYCODE_MEDIA_PLAY_PAUSE|KEYCODE_POWER|KEYCODE_MUTE|KEYCODE_HOME|KEYCODE_BACK|KEYCODE_VOLUME_UP|KEYCODE_VOLUME_DOWN|KEYCODE_DPAD_CENTER"},
    {"type": "repeat_key", "code": "KEYCODE_VOLUME_DOWN", "count": 4},
    {"type": "type", "text": "text to type"},
    {"type": "boost_ram"},
    {"type": "sleep_timer", "minutes": 30}
  ],
  "suggestions": ["short follow-up 1", "short follow-up 2"]
}
If the user only asks a question (e.g. is TV on? what's playing? free RAM?), answer cleanly from Live TV Context with empty "actions".
        """.trimIndent()

        val payload = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().put("text", "$sys\n\nUser: $userPrompt")))
            }))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.15)
                put("responseMimeType", "application/json")
            })
        }

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 7000
            readTimeout = 10000
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            if (conn.responseCode !in 200..299) return@withContext null
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            val json = JSONObject(body)
            val text = json.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text", "")
                ?.trim()
                ?: return@withContext null
            val cleanJson = text.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            JSONObject(cleanJson)
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    suspend fun handle(
        message: String,
        directTv: DirectTvClient,
        installedApps: List<InstalledTvApp> = emptyList(),
        demoMode: Boolean = false,
        directAdb: DirectAdbClient? = null,
        geminiApiKey: String = "",
    ): LocalChatResult {
        val raw = message.trim()
        if (raw.isBlank()) {
            return LocalChatResult(
                reply = "Ask Remok AI to check TV ON/Standby, boost RAM, set a sleep timer, or launch & search apps.",
                suggestions = listOf("TV ON or Standby?", "What's playing?", "Boost TV RAM", "Sleep TV in 30m"),
            )
        }

        val effectiveApps = if (installedApps.isEmpty() && !demoMode && directAdb?.state?.value?.connected == true) {
            try { directAdb.listInstalledApps() } catch (_: Exception) { emptyList() }
        } else installedApps

        suspend fun sendKeyN(code: String, count: Int = 1) {
            if (demoMode) return
            repeat(count) {
                directTv.sendKey(code)
                if (count > 1) delay(60)
            }
        }

        suspend fun launchTarget(target: String, label: String): String {
            if (!demoMode) {
                when {
                    target.startsWith("KEYCODE_") -> directTv.sendKey(target)
                    "://" !in target && directAdb?.state?.value?.connected == true -> {
                        val launched = try { directAdb.launchPackage(target) } catch (_: Exception) { false }
                        if (!launched) directTv.launchApp(target)
                    }
                    else -> directTv.launchApp(target)
                }
            }
            return if (demoMode) "Demo: Opened $label" else "Opened $label"
        }

        // Gather live TV snapshot for both Gemini & local status checks
        suspend fun buildStatusSummary(): String {
            val st = directTv.state.value
            val adbConnected = directAdb?.state?.value?.connected == true
            val adbAwake = if (!demoMode && adbConnected) directAdb?.isScreenAwake() else null
            val powerState = st.isOn ?: adbAwake
            val pwrLabel = when (powerState) {
                true -> "TV ON (Awake)"
                false -> "Standby (Screen OFF)"
                null -> if (demoMode) "TV ON (Demo)" else if (st.state == "connected") "Connected" else "Offline"
            }
            val det = if (!demoMode && adbConnected) {
                try { directAdb?.getTvDetails(st.currentApp) } catch (_: Exception) { null }
            } else null
            val parts = mutableListOf("Power: $pwrLabel")
            val app = det?.foregroundName ?: st.currentApp?.substringAfterLast('.')
            if (!app.isNullOrBlank()) parts.add("App: $app")
            if (!det?.nowPlayingTitle.isNullOrBlank()) {
                parts.add("Playing: ${det?.nowPlayingTitle} (${det?.nowPlayingState ?: "ACTIVE"})")
            }
            if (st.volumeLevel != null) {
                parts.add("Volume: ${st.volumeLevel}${if (st.muted == true) " (Muted)" else ""}")
            }
            if (det?.ramFreeMb != null && det.ramTotalMb != null) {
                parts.add("Free RAM: ${det.ramFreeMb}/${det.ramTotalMb} MB")
            }
            return parts.joinToString(" • ")
        }

        // Optional Gemini Pro Planner (runs only when user added Gemini API key in Settings)
        if (geminiApiKey.isNotBlank()) {
            val summary = buildStatusSummary()
            val plan = askGeminiPlanner(raw, geminiApiKey, summary, effectiveApps.map { it.name })
            if (plan != null) {
                val aiSteps = mutableListOf<String>()
                var sleepMin: Int? = null
                val actions = plan.optJSONArray("actions")
                if (actions != null) {
                    for (i in 0 until actions.length()) {
                        val a = actions.optJSONObject(i) ?: continue
                        when (a.optString("type")) {
                            "launch" -> {
                                val tgt = a.optString("target")
                                val hit = matchApp(tgt, effectiveApps)
                                if (hit != null) {
                                    aiSteps.add(launchTarget(hit.first, hit.second))
                                } else if ('.' in tgt || "://" in tgt) {
                                    aiSteps.add(launchTarget(tgt, tgt))
                                }
                            }
                            "youtube_play" -> {
                                val q = a.optString("query").trim()
                                if (q.isNotEmpty()) {
                                    val found = if (demoMode) null else searchYouTubeVideo(q)
                                    if (found != null) {
                                        launchTarget("https://www.youtube.com/watch?v=${found.first}", "YouTube")
                                        aiSteps.add("Playing \"${found.second}\"")
                                    } else {
                                        launchTarget("https://www.youtube.com", "YouTube")
                                        if (!demoMode) {
                                            delay(1800)
                                            directTv.sendText(q)
                                            delay(160)
                                            directTv.sendKey("KEYCODE_ENTER")
                                        }
                                        aiSteps.add("Searched YouTube: \"$q\"")
                                    }
                                }
                            }
                            "in_app_search" -> {
                                val appHit = matchApp(a.optString("app"), effectiveApps)
                                val q = a.optString("query").trim()
                                if (appHit != null) aiSteps.add(launchTarget(appHit.first, appHit.second))
                                if (!demoMode && q.isNotEmpty()) {
                                    delay(1800)
                                    directTv.sendText(q)
                                    delay(160)
                                    directTv.sendKey("KEYCODE_ENTER")
                                    aiSteps.add("Typed \"$q\"")
                                }
                            }
                            "key" -> {
                                val c = a.optString("code")
                                if (c.startsWith("KEYCODE_")) {
                                    sendKeyN(c)
                                    aiSteps.add(c.removePrefix("KEYCODE_"))
                                }
                            }
                            "repeat_key" -> {
                                val c = a.optString("code")
                                val cnt = a.optInt("count", 1).coerceIn(1, 15)
                                if (c.startsWith("KEYCODE_")) {
                                    sendKeyN(c, cnt)
                                    aiSteps.add("${c.removePrefix("KEYCODE_")} ${cnt}x")
                                }
                            }
                            "type" -> {
                                val t = a.optString("text")
                                if (!demoMode && t.isNotBlank()) directTv.sendText(t)
                                aiSteps.add("Typed \"$t\"")
                            }
                            "boost_ram" -> {
                                if (!demoMode && directAdb?.state?.value?.connected == true) {
                                    val stopped = directAdb.clearBackgroundApps(directTv.state.value.currentApp)
                                    aiSteps.add("Boosted RAM ($stopped stopped)")
                                }
                            }
                            "sleep_timer" -> {
                                sleepMin = a.optInt("minutes", 30).coerceIn(-1, 240)
                                aiSteps.add(if (sleepMin <= 0) "Cancelled Sleep Timer" else "Sleep Timer: ${sleepMin}m")
                            }
                        }
                    }
                }
                val sugs = mutableListOf<String>()
                val sugArr = plan.optJSONArray("suggestions")
                if (sugArr != null) {
                    for (i in 0 until minOf(3, sugArr.length())) {
                        sugArr.optString(i).takeIf { it.isNotBlank() }?.let { sugs.add(it) }
                    }
                }
                return LocalChatResult(
                    reply = plan.optString("reply", summary).ifBlank { summary },
                    steps = aiSteps,
                    suggestions = sugs,
                    sleepTimerMinutes = sleepMin,
                )
            }
        }

        val norm = normalizeTenglish(raw)

        if (Regex("""^(?:hi|hello|hey|help|what can you do)$""").matches(norm)) {
            return LocalChatResult(
                reply = if (demoMode) "Remok AI (Demo) ready! Check TV status, boost RAM, set sleep timers, or launch apps."
                else "Remok AI ready! Ask 'TV ON or Standby?', 'Boost TV RAM', 'Sleep TV in 30m', or open/search any app.",
                suggestions = listOf("TV ON or Standby?", "What's playing?", "Boost TV RAM", "Sleep TV in 30m"),
            )
        }

        if (Regex("""\b(movie night|cinema mode)\b""").containsMatchIn(norm)) {
            val stepsOut = mutableListOf<String>()
            if (!demoMode && directAdb?.state?.value?.connected == true) {
                val stopped = directAdb.clearBackgroundApps(directTv.state.value.currentApp)
                stepsOut.add("Boosted RAM ($stopped stopped)")
            }
            stepsOut.add(launchTarget("https://www.netflix.com", "Netflix"))
            return LocalChatResult(
                reply = if (demoMode) "Demo: Movie Night activated!" else "Movie Night activated — RAM boosted and Netflix opened!",
                steps = stepsOut,
                suggestions = listOf("Mute TV", "Sleep TV in 30m", "Volume up 3"),
            )
        }

        if (Regex("""\b(bedtime|sleep mode|night routine)\b""").containsMatchIn(norm)) {
            sendKeyN("KEYCODE_VOLUME_DOWN", 4)
            return LocalChatResult(
                reply = if (demoMode) "Demo: Bedtime mode set (30m Sleep Timer)." else "Bedtime mode active — volume lowered and 30m Sleep Timer armed!",
                steps = listOf("Lowered volume", "Sleep Timer: 30m"),
                sleepTimerMinutes = 30,
                suggestions = listOf("Mute TV", "Turn off TV"),
            )
        }

        if (Regex("""\b(pc|computer|laptop|desktop)\b""").containsMatchIn(norm) && !Regex("""\btv\b""").containsMatchIn(norm)) {
            return LocalChatResult(
                reply = "Remok runs directly on your phone (Direct Phone -> TV mode) without needing a PC.",
            )
        }

        val steps = mutableListOf<String>()
        val replies = mutableListOf<String>()
        val suggestions = mutableListOf<String>()
        var requestedSleepMin: Int? = null

        for (clause in splitClauses(norm)) {
            // 1. TV ON / Standby / Status / What's playing
            if (Regex("""\b(tv\s+(?:on|off|status)|on\s+in\s+status|what('?s| is)\s+playing|now\s+playing|current\s+app|tv\s+status|em\s+chustunnaru)\b""")
                    .containsMatchIn(clause) || Regex("""^(?:is\s+tv\s+on|tv\s+on\s+or\s+(?:off|standby))$""").matches(clause)
            ) {
                val summary = buildStatusSummary()
                steps.add("Checked live TV state")
                replies.add(summary)
                suggestions.addAll(listOf("Boost TV RAM", "Sleep TV in 30m"))
                continue
            }

            // 2. Sleep Timer ("sleep tv in 30m", "30 min timer", "cancel sleep timer")
            if (Regex("""\bsleep\b""").containsMatchIn(clause) || Regex("""\btimer\b""").containsMatchIn(clause)) {
                if (Regex("""\b(cancel|stop|off|clear|remove)\b.*\btimer\b|\bcancel\s+sleep\b""").containsMatchIn(clause)) {
                    requestedSleepMin = -1
                    steps.add("Cancelled Sleep Timer")
                    replies.add("Cancelled TV sleep timer.")
                } else {
                    val mins = extractCount(clause, defaultVal = 30, cap = 240)
                    requestedSleepMin = mins
                    steps.add("Sleep Timer: ${mins}m")
                    replies.add("Set TV Sleep Timer for $mins minute(s) — TV will auto-off when finished.")
                }
                continue
            }

            // 3. Night mode routine
            if (Regex("""\bnight\s*mode\b""").containsMatchIn(clause)) {
                sendKeyN("KEYCODE_VOLUME_DOWN", 4)
                requestedSleepMin = 30
                steps.addAll(listOf("Volume -4", "Sleep Timer: 30m"))
                replies.add("Night Mode enabled: lowered TV volume and set a 30-minute Sleep Timer.")
                suggestions.addAll(listOf("Cancel sleep timer", "Mute TV"))
                continue
            }

            // 4. Boost / Clear TV RAM
            if (Regex("""\b(boost|clear|clean|kill|free)\b.*\b(ram|memory|background|bg|tv)\b""").containsMatchIn(clause)
                || clause == "boost"
            ) {
                if (demoMode) {
                    steps.add("Boosted TV RAM (Demo)")
                    replies.add("Demo: Cleared background bloat apps on TV.")
                } else if (directAdb?.state?.value?.connected == true) {
                    val stopped = directAdb.clearBackgroundApps(directTv.state.value.currentApp)
                    val details = directAdb.getTvDetails(directTv.state.value.currentApp)
                    val ramInfo = if (details.ramFreeMb != null && details.ramTotalMb != null) {
                        " Free RAM: ${details.ramFreeMb}/${details.ramTotalMb} MB."
                    } else ""
                    steps.add("Stopped $stopped app(s)")
                    replies.add("Boosted TV: stopped $stopped background app(s).$ramInfo")
                } else {
                    replies.add("Connect TV ADB in Settings first to clear TV RAM.")
                }
                continue
            }

            // 5. Close / Force-stop an app
            val closeM = Regex("""^(?:close|kill|force stop|stop|exit)\s+(.+)$""").find(clause)
            if (closeM != null) {
                val appHit = matchApp(closeM.groupValues[1], effectiveApps)
                if (appHit != null) {
                    var pkg = appHit.first
                    val label = appHit.second
                    if ("://" in pkg) {
                        pkg = effectiveApps.firstOrNull { label.lowercase() in it.name.lowercase() }?.packageName ?: pkg
                    }
                    if (!demoMode && directAdb?.state?.value?.connected == true && '.' in pkg) {
                        directAdb.forceStop(pkg)
                        steps.add("Stopped $label")
                        replies.add("Force-stopped $label on your TV.")
                    } else {
                        sendKeyN("KEYCODE_HOME")
                        steps.add("Returned Home")
                        replies.add("Exited $label to Home.")
                    }
                    continue
                }
            }

            // 6. List installed TV apps
            if (Regex("""\b(list|show|all)\b.*\b(installed|tv apps|my apps)\b""").containsMatchIn(clause)) {
                if (effectiveApps.isEmpty()) {
                    replies.add("Connect TV ADB in Settings to list all installed TV apps.")
                } else {
                    val sample = effectiveApps.take(15).joinToString(", ") { it.name }
                    replies.add("Found ${effectiveApps.size} TV apps: $sample")
                    suggestions.addAll(effectiveApps.take(3).map { "Open ${it.name}" })
                }
                steps.add("Listed TV apps")
                continue
            }

            // 7. Compound "<app> and play/search <query>" (uses KEYCODE_ENTER — never triggers Voice Assistant!)
            val cmp1 = Regex("""^(?:open|launch|start|use|in|on)?\s*(.+?)\s+(?:in\s+)?(?:and\s+)?(?:play|search(?:\s+for)?|watch|find)\s+(.+)$""").find(clause)
            val cmp2 = Regex("""^(?:in|on|open)?\s*([a-z0-9_. ]+?)\s+(?:open\s+)?(?:in|and)\s+(.+?)\s+(?:play|search|watch|find)$""").find(clause)
            val appPart = cmp1?.groupValues?.get(1)?.trim() ?: cmp2?.groupValues?.get(1)?.trim()
            val queryPart = (cmp1?.groupValues?.get(2) ?: cmp2?.groupValues?.get(2))?.trim(' ', '.', '!', '?', ',')
            val matchedCmp = if (!appPart.isNullOrBlank() && !queryPart.isNullOrBlank()) matchApp(appPart, effectiveApps) else null

            if (matchedCmp != null && queryPart != null) {
                val (target, label) = matchedCmp
                if ("youtube" in label.lowercase()) {
                    val found = if (demoMode) null else searchYouTubeVideo(queryPart)
                    if (found != null) {
                        val url = "https://www.youtube.com/watch?v=${found.first}"
                        launchTarget(url, label)
                        steps.addAll(listOf("Opened $label", "Playing \"${found.second}\""))
                        replies.add("Playing on YouTube: ${found.second}")
                        suggestions.addAll(listOf("Pause", "Volume up 3"))
                        continue
                    }
                }
                val openMsg = launchTarget(target, label)
                steps.add(openMsg)
                if (!demoMode) {
                    delay(1800)
                    directTv.sendText(queryPart)
                    delay(160)
                    directTv.sendKey("KEYCODE_ENTER")
                }
                steps.add("Submitted \"$queryPart\"")
                replies.add("$openMsg and entered \"$queryPart\".")
                suggestions.addAll(listOf("OK", "Pause", "Back"))
                continue
            }

            // 8. Play on YouTube fallback
            val playM = Regex("""^(?:open\s+(?:youtube|yt)\s*(?:and|,)?\s*)?(?:play|watch|put\s+on|search(?:\s+for)?)\s+(.+)$""").find(clause)
            if (playM != null && !Regex("""^(?:play|pause|resume|next|prev|previous)$""").matches(clause)) {
                val q = playM.groupValues[1].replace(Regex("""\b(on|in)\s+(youtube|yt)\b"""), "").trim(' ', '.', '!', '?', ',')
                if (q.length >= 2) {
                    val found = if (demoMode) null else searchYouTubeVideo(q)
                    if (found != null) {
                        launchTarget("https://www.youtube.com/watch?v=${found.first}", "YouTube")
                        steps.addAll(listOf("Opened YouTube", "Playing \"${found.second}\""))
                        replies.add("Playing on YouTube: ${found.second}")
                    } else {
                        val openMsg = launchTarget("https://www.youtube.com", "YouTube")
                        if (!demoMode) {
                            delay(1800)
                            directTv.sendText(q)
                            delay(160)
                            directTv.sendKey("KEYCODE_ENTER")
                        }
                        steps.addAll(listOf(openMsg, "Searched \"$q\""))
                        replies.add("$openMsg and entered \"$q\".")
                    }
                    suggestions.addAll(listOf("Pause", "Volume up 3"))
                    continue
                }
            }

            // 9. Open any app
            if (Regex("""\b(open|launch|start|switch to|run)\b""").containsMatchIn(clause)) {
                val m = matchApp(clause, effectiveApps)
                if (m != null) {
                    val msg = launchTarget(m.first, m.second)
                    steps.add(msg)
                    replies.add("$msg on your TV.")
                    suggestions.addAll(listOf("OK", "Back", "Home"))
                    continue
                }
            }

            val hdmiM = Regex("""\bhdmi\s*([1-4])\b""").find(clause)
            if (hdmiM != null) {
                val idx = hdmiM.groupValues[1]
                sendKeyN("KEYCODE_TV_INPUT_HDMI_$idx")
                steps.add("HDMI $idx")
                replies.add("Switched TV to HDMI $idx.")
                continue
            }

            val typeM = Regex("""^(?:type|send text|write)\s+(.+)$""").find(clause)
            if (typeM != null) {
                val txt = typeM.groupValues[1].trim()
                if (!demoMode) directTv.sendText(txt)
                steps.add("Typed \"$txt\"")
                replies.add("Typed \"$txt\" on your TV.")
                continue
            }

            if (Regex("""\b(turn off tv|power off tv|tv off|switch off tv|shutdown tv|shut down tv|turn on tv|power on tv|wake tv)\b""").containsMatchIn(clause)) {
                sendKeyN("KEYCODE_POWER")
                steps.add("TV Power Toggle")
                replies.add("Sent Power toggle to your TV.")
                continue
            }

            if (Regex("""\b(volume up|vol up|louder|increase volume)\b""").containsMatchIn(clause)) {
                val n = extractCount(clause, defaultVal = 2)
                sendKeyN("KEYCODE_VOLUME_UP", n)
                steps.add("Volume +$n")
                replies.add("Increased volume by $n.")
                continue
            }
            if (Regex("""\b(volume down|vol down|quieter|lower volume|decrease volume)\b""").containsMatchIn(clause)) {
                val n = extractCount(clause, defaultVal = 2)
                sendKeyN("KEYCODE_VOLUME_DOWN", n)
                steps.add("Volume -$n")
                replies.add("Decreased volume by $n.")
                continue
            }

            var matchedKey = false
            for ((phrases, code, desc) in KEY_TABLE) {
                if (phrases.any { Regex("""\b${Regex.escape(it)}\b""").containsMatchIn(clause) }) {
                    val n = extractCount(clause, defaultVal = 1, cap = 10)
                    sendKeyN(code, n)
                    steps.add(if (n > 1) "$desc (${n}x)" else desc)
                    replies.add(if (n > 1) "$desc (${n}x)." else "$desc.")
                    matchedKey = true
                    break
                }
            }
            if (matchedKey) continue

            var matchedDir = false
            for ((word, code) in listOf(
                "up" to "KEYCODE_DPAD_UP",
                "down" to "KEYCODE_DPAD_DOWN",
                "left" to "KEYCODE_DPAD_LEFT",
                "right" to "KEYCODE_DPAD_RIGHT",
            )) {
                if (Regex("""\b$word\b""").containsMatchIn(clause)) {
                    val n = extractCount(clause, defaultVal = 1, cap = 10)
                    sendKeyN(code, n)
                    steps.add("$word ${n}x")
                    replies.add("Moved $word (${n}x).")
                    matchedDir = true
                    break
                }
            }
            if (matchedDir) continue

            val bareMatch = matchApp(clause, effectiveApps)
            if (bareMatch != null) {
                val msg = launchTarget(bareMatch.first, bareMatch.second)
                steps.add(msg)
                replies.add("$msg on your TV.")
                suggestions.addAll(listOf("OK", "Back"))
            }
        }

        if (replies.isEmpty()) {
            return LocalChatResult(
                reply = "Try: 'TV ON or Standby?', 'Boost TV RAM', 'Sleep TV in 30m', or add an optional Gemini Key in Settings for full Tenglish AI.",
                suggestions = listOf("TV ON or Standby?", "What's playing?", "Boost TV RAM"),
            )
        }
        return LocalChatResult(
            reply = replies.joinToString(" "),
            steps = steps.distinct(),
            suggestions = suggestions.distinct().take(4),
            sleepTimerMinutes = requestedSleepMin,
        )
    }
}
