package com.sarada.tvremote.direct

import android.text.Html
import com.sarada.tvremote.data.InstalledTvApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class LocalChatResult(
    val reply: String,
    val steps: List<String> = emptyList(),
    val suggestions: List<String> = emptyList(),
)

/** Unrestricted custom NOX AI engine running directly on the phone (Direct TV & Demo modes). */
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
        Triple(listOf("crunchyroll", "crunchy"), "com.crunchyroll.crunchyroid", "Crunchyroll"),
        Triple(listOf("cloudstream", "cloudstream3"), "com.lagradost.cloudstream3", "CloudStream3"),
        Triple(listOf("vlc", "vlc player"), "org.videolan.vlc", "VLC"),
        Triple(listOf("downloader"), "com.esaba.downloader", "Downloader"),
        Triple(listOf("ahaflix", "aha"), "com.ahaflix.androidtv", "Ahaflix"),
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
        Triple(listOf("red button", "red key"), "KEYCODE_PROG_RED", "Pressed Red"),
        Triple(listOf("green button", "green key"), "KEYCODE_PROG_GREEN", "Pressed Green"),
        Triple(listOf("yellow button", "yellow key"), "KEYCODE_PROG_YELLOW", "Pressed Yellow"),
        Triple(listOf("blue button", "blue key"), "KEYCODE_PROG_BLUE", "Pressed Blue"),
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
            Regex("""\bvellu\b""") to "",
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
            val m = Regex("""^(.+?)\s+\band\b\s+((?:volume|vol|mute|unmute|pause|resume|home|back|up|down|left|right|hdmi).+)$""").find(t)
            if (m != null) {
                out.add(m.groupValues[1].trim())
                out.add(m.groupValues[2].trim())
            } else {
                out.add(t)
            }
        }
        return out
    }

    suspend fun handle(
        message: String,
        directTv: DirectTvClient,
        installedApps: List<InstalledTvApp> = emptyList(),
        demoMode: Boolean = false,
        directAdb: DirectAdbClient? = null,
    ): LocalChatResult {
        val raw = message.trim()
        if (raw.isBlank()) {
            return LocalChatResult(
                reply = "Ask Remok AI to open any TV app, search a movie/song, control keys, or check status.",
                suggestions = listOf("Open YouTube and play Naatu Naatu", "Open VLC", "Volume up 4"),
            )
        }
        val norm = normalizeTenglish(raw)

        val effectiveApps = if (installedApps.isEmpty() && !demoMode && directAdb?.state?.value?.connected == true) {
            try { directAdb.listInstalledApps() } catch (_: Exception) { emptyList() }
        } else installedApps

        if (Regex("""^(?:hi|hello|hey|help|what can you do)$""").matches(norm)) {
            return LocalChatResult(
                reply = if (demoMode) "Remok AI (Demo Mode) ready! Try chaining commands or launching any app."
                else "Remok AI (Direct TV Mode) ready! Works without PC — control apps, check media titles, clear TV RAM, and chain actions.",
                suggestions = listOf("What's playing?", "Clear background apps", "Open Crunchyroll and search Solo Leveling"),
            )
        }

        if (Regex("""\b(pc|computer|laptop|desktop|shutdown|shut down)\b""").containsMatchIn(norm)) {
            return LocalChatResult(
                reply = if (demoMode) "Demo: PC power controls require PC bridge connection."
                else "PC is offline/unreachable from this phone right now, so PC power requires home Wi-Fi or your Anywhere tunnel URL.",
            )
        }

        val steps = mutableListOf<String>()
        val replies = mutableListOf<String>()
        val suggestions = mutableListOf<String>()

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

        for (clause in splitClauses(norm)) {
            if (Regex("""\b(clear|clean|kill|remove|free|close)\b.*\b(ram|memory|background|bg)\b""").containsMatchIn(clause)) {
                if (demoMode) {
                    steps.add("Cleared RAM (Demo)")
                    replies.add("Demo: Cleared background apps on TV.")
                } else if (directAdb?.state?.value?.connected == true) {
                    val stopped = directAdb.clearBackgroundApps(directTv.state.value.currentApp)
                    val details = directAdb.getTvDetails(directTv.state.value.currentApp)
                    val ramInfo = if (details.ramFreeMb != null && details.ramTotalMb != null) {
                        " Free RAM: ${details.ramFreeMb}/${details.ramTotalMb} MB."
                    } else ""
                    steps.add("Stopped $stopped app(s)")
                    replies.add("Stopped $stopped background app(s) directly from your phone!$ramInfo")
                } else {
                    replies.add("Tap 'Connect TV ADB' in Settings first to clear TV RAM without PC.")
                }
                continue
            }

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

            if (Regex("""\b(what('?s| is) playing|now playing|current app|tv status)\b""").containsMatchIn(clause)) {
                val st = directTv.state.value
                val pwr = when (st.isOn) {
                    true -> "ON"
                    false -> "Standby"
                    null -> if (demoMode) "ON (Demo)" else "Unknown"
                }
                if (!demoMode && directAdb?.state?.value?.connected == true) {
                    val det = directAdb.getTvDetails(st.currentApp)
                    val parts = mutableListOf("TV: Direct (${st.host ?: ""}) • Power: $pwr")
                    parts.add("App: ${det.foregroundName ?: st.currentApp ?: "—"}")
                    if (!det.nowPlayingTitle.isNullOrBlank()) {
                        parts.add("Playing: ${det.nowPlayingTitle} (${det.nowPlayingApp ?: ""})")
                    }
                    if (det.ramUsedMb != null && det.ramTotalMb != null) {
                        parts.add("RAM: ${det.ramUsedMb}/${det.ramTotalMb} MB (${det.ramPercent}%)")
                    }
                    steps.add("Inspected TV + ADB")
                    replies.add(parts.joinToString(" • "))
                } else {
                    steps.add("Inspected TV status")
                    replies.add("TV (${if (demoMode) "Demo" else st.state}) • Power: $pwr • App: ${st.currentApp ?: "YouTube"}")
                }
                continue
            }

            if (Regex("""\b(list|show|all)\b.*\b(installed|tv apps|my apps)\b""").containsMatchIn(clause)) {
                if (effectiveApps.isEmpty()) {
                    replies.add("Connect Direct TV ADB in Settings (no PC needed!) to list all installed TV apps.")
                } else {
                    val sample = effectiveApps.take(15).joinToString(", ") { it.name }
                    replies.add("Found ${effectiveApps.size} TV apps: $sample")
                    suggestions.addAll(effectiveApps.take(4).map { "Open ${it.name}" })
                }
                steps.add("Listed TV apps")
                continue
            }

            // Compound "<app> (and) search/play <query>" OR "<app> in <query> search/play"
            val cmp1 = Regex("""^(?:open|launch|start|use|in|on)?\s*(.+?)\s+(?:in\s+)?(?:and\s+)?(?:play|search(?:\s+for)?|watch|find)\s+(.+)$""").find(clause)
            val cmp2 = Regex("""^(?:in|on|open)?\s*([a-z0-9_. ]+?)\s+(?:open\s+)?(?:in|and)\s+(.+?)\s+(?:play|search|watch|find)$""").find(clause)
            val appPart = cmp1?.groupValues?.get(1)?.trim() ?: cmp2?.groupValues?.get(1)?.trim()
            val queryPart = (cmp1?.groupValues?.get(2) ?: cmp2?.groupValues?.get(2))?.trim(' ', '.', '!', '?', ',')
            val matchedCmp = if (!appPart.isNullOrBlank() && !queryPart.isNullOrBlank()) matchApp(appPart, installedApps) else null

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
                    delay(2000)
                    directTv.sendKey("KEYCODE_SEARCH")
                    delay(500)
                    directTv.sendText(queryPart)
                    directTv.sendKey("KEYCODE_ENTER")
                }
                steps.add("Searched \"$queryPart\"")
                replies.add("$openMsg and searched \"$queryPart\".")
                suggestions.addAll(listOf("OK", "Pause", "Back"))
                continue
            }

            // Play on YouTube fallback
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
                            delay(2000)
                            directTv.sendKey("KEYCODE_SEARCH")
                            delay(500)
                            directTv.sendText(q)
                            directTv.sendKey("KEYCODE_ENTER")
                        }
                        steps.addAll(listOf(openMsg, "Searched \"$q\""))
                        replies.add("$openMsg and searched \"$q\".")
                    }
                    suggestions.addAll(listOf("Pause", "Volume up 3"))
                    continue
                }
            }

            // Open any app
            if (Regex("""\b(open|launch|start|switch to|run)\b""").containsMatchIn(clause)) {
                val m = matchApp(clause, installedApps)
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

            if (Regex("""\b(turn off tv|power off tv|tv off|switch off tv|sleep tv|turn on tv|power on tv|tv on|wake tv)\b""").containsMatchIn(clause)) {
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

            // Bare app name fallback
            val bareMatch = matchApp(clause, installedApps)
            if (bareMatch != null) {
                val msg = launchTarget(bareMatch.first, bareMatch.second)
                steps.add(msg)
                replies.add("$msg on your TV.")
                suggestions.addAll(listOf("OK", "Back"))
                continue
            }
        }

        if (replies.isNotEmpty()) {
            return LocalChatResult(
                reply = replies.joinToString(" "),
                steps = steps,
                suggestions = suggestions.distinct().take(4),
            )
        }

        return LocalChatResult(
            reply = "I can run \"$raw\" on YouTube or type it directly onto your TV — pick an option below or combine any app + action!",
            suggestions = listOf("Play $raw on YouTube", "Type $raw", "Volume up 3"),
        )
    }
}
