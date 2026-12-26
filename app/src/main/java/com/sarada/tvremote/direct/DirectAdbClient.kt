package com.sarada.tvremote.direct

import android.content.Context
import android.util.Base64
import com.sarada.tvremote.data.AppHistoryEntry
import com.sarada.tvremote.data.BackgroundApp
import com.sarada.tvremote.data.InstalledTvApp
import com.sarada.tvremote.data.TvDetails
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

data class DirectAdbState(
    val connected: Boolean = false,
    val target: String? = null,
    val error: String? = null,
)

/**
 * Pure Kotlin ADB-over-TCP client allowing Android -> Sony TV ADB without a PC.
 * Supports RSA-2048 authentication, shell queries for Media Titles, RAM, Installed Apps, and Force-Stop.
 */
class DirectAdbClient(context: Context) {
    private val prefs = context.getSharedPreferences("nox_direct_adb", Context.MODE_PRIVATE)
    private val ioMutex = Mutex()

    private val _state = MutableStateFlow(DirectAdbState())
    val state: StateFlow<DirectAdbState> = _state

    private var socket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    private var localIdSeq = 10

    companion object {
        private const val A_CNXN = 0x4e584e43
        private const val A_AUTH = 0x48545541
        private const val A_OPEN = 0x4e45504f
        private const val A_OKAY = 0x59414b4f
        private const val A_CLSE = 0x45534c43
        private const val A_WRTE = 0x45545257

        private const val ADB_VERSION = 0x01000000
        private const val MAX_PAYLOAD = 256 * 1024

        private const val AUTH_TOKEN = 1
        private const val AUTH_SIGNATURE = 2
        private const val AUTH_RSAPUBLICKEY = 3

        private val SHA1_PREFIX = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        )

        private val PROTECTED_PACKAGES = setOf(
            "com.google.android.tvlauncher",
            "com.google.android.apps.tv.launcherx",
            "com.google.android.tvrecommendations",
            "com.android.tv.settings",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.android.vending",
            "com.google.android.katniss",
            "com.google.android.inputmethod.latin",
            "com.android.systemui",
            "com.tailscale.ipn",
            "com.wireguard.android",
            "com.zerotier.one",
        )

        private val APP_NAMES = mapOf(
            "com.google.android.youtube.tv" to "YouTube",
            "com.google.android.youtube.tvmusic" to "YouTube Music",
            "com.netflix.ninja" to "Netflix",
            "com.amazon.amazonvideo.livingroom" to "Prime Video",
            "in.startv.hotstar" to "JioHotstar",
            "in.startv.hotstar.dplus" to "JioHotstar",
            "com.jio.media.stb.ondemand" to "JioCinema",
            "com.jio.web.androidtv" to "JioTV",
            "com.etvwin.androidtv" to "ETV Win",
            "com.sonyliv" to "SonyLIV",
            "com.graymatrix.did" to "ZEE5",
            "com.spotify.tv.android" to "Spotify",
            "com.google.android.tvlauncher" to "Google TV Home",
            "com.google.android.apps.tv.launcherx" to "Google TV Home",
            "com.android.tv.settings" to "TV Settings",
            "com.android.vending" to "Google Play Store",
            "com.mxtech.videoplayer.ad" to "MX Player",
            "com.mxtech.videoplayer.television" to "MX Player TV",
            "org.videolan.vlc" to "VLC",
            "org.xbmc.kodi" to "Kodi",
            "com.plexapp.android" to "Plex",
            "com.apple.atve.androidtv.appletv" to "Apple TV",
            "com.apple.atve.sony.appletv" to "Apple TV",
            "com.crunchyroll.crunchyroid" to "Crunchyroll",
            "com.lagradost.cloudstream3" to "CloudStream3",
            "com.esaba.downloader" to "Downloader",
            "com.tailscale.ipn" to "Tailscale",
            "com.internet.tvbrowser" to "TV Browser",
            "com.sony.dtv.smartmediaapp" to "Sony Media Player",
        )

        fun friendlyName(pkg: String?): String {
            if (pkg.isNullOrBlank()) return "Unknown"
            APP_NAMES[pkg]?.let { return it }
            val parts = pkg.split('.').filter { it.isNotBlank() }
            if (parts.size >= 2 && parts.last().lowercase() in setOf("androidtv", "android", "tv", "app", "ondemand", "television")) {
                return parts[parts.size - 2].replace('_', ' ').replaceFirstChar { it.uppercase() }
            }
            return (parts.lastOrNull() ?: pkg).replace('_', ' ').replaceFirstChar { it.uppercase() }
        }
    }

    private fun getOrCreateKeyPair(): Pair<PrivateKey, RSAPublicKey> {
        val privB64 = prefs.getString("adb_priv_b64", null)
        val pubB64 = prefs.getString("adb_pub_b64", null)
        if (!privB64.isNullOrBlank() && !pubB64.isNullOrBlank()) {
            try {
                val kf = KeyFactory.getInstance("RSA")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.decode(privB64, Base64.DEFAULT)))
                val pub = kf.generatePublic(X509EncodedKeySpec(Base64.decode(pubB64, Base64.DEFAULT))) as RSAPublicKey
                return priv to pub
            } catch (_: Exception) {}
        }
        val gen = KeyPairGenerator.getInstance("RSA")
        gen.initialize(2048)
        val kp = gen.generateKeyPair()
        prefs.edit()
            .putString("adb_priv_b64", Base64.encodeToString(kp.private.encoded, Base64.NO_WRAP))
            .putString("adb_pub_b64", Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP))
            .apply()
        return kp.private to (kp.public as RSAPublicKey)
    }

    /** Format RSA-2048 public key into Android's exact 524-byte ADB struct + Base64 text. */
    private fun formatAdbPublicKey(pub: RSAPublicKey): ByteArray {
        val modWords = 64
        val n = pub.modulus
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = n.mod(r32).modInverse(r32).negate().mod(r32).toLong().toInt()
        val r = BigInteger.ONE.shiftLeft(2048)
        val rr = r.multiply(r).mod(n)

        val buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(modWords)
        buf.putInt(n0inv)
        var tmpN = n
        for (i in 0 until modWords) {
            buf.putInt(tmpN.and(BigInteger.valueOf(0xFFFFFFFFL)).toLong().toInt())
            tmpN = tmpN.shiftRight(32)
        }
        var tmpRR = rr
        for (i in 0 until modWords) {
            buf.putInt(tmpRR.and(BigInteger.valueOf(0xFFFFFFFFL)).toLong().toInt())
            tmpRR = tmpRR.shiftRight(32)
        }
        buf.putInt(pub.publicExponent.toInt())

        val b64 = Base64.encodeToString(buf.array(), Base64.NO_WRAP)
        return "$b64 nox@phone\u0000".toByteArray(Charsets.UTF_8)
    }

    private fun signToken(priv: PrivateKey, token: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, priv)
        val digestInfo = SHA1_PREFIX + token
        return cipher.doFinal(digestInfo)
    }

    private data class AdbPacket(val cmd: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private fun writePacket(out: OutputStream, cmd: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) {
        var sum = 0
        for (b in data) sum += (b.toInt() and 0xFF)
        val hdr = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        hdr.putInt(cmd)
        hdr.putInt(arg0)
        hdr.putInt(arg1)
        hdr.putInt(data.size)
        hdr.putInt(sum)
        hdr.putInt(cmd xor -1)
        out.write(hdr.array())
        if (data.isNotEmpty()) out.write(data)
        out.flush()
    }

    private fun readFully(inp: InputStream, len: Int): ByteArray {
        val out = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = inp.read(out, off, len - off)
            if (n < 0) throw EOFException("ADB connection closed")
            off += n
        }
        return out
    }

    private fun readPacket(inp: InputStream): AdbPacket {
        val hdrBytes = readFully(inp, 24)
        val bb = ByteBuffer.wrap(hdrBytes).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.getInt()
        val arg0 = bb.getInt()
        val arg1 = bb.getInt()
        val dlen = bb.getInt()
        bb.getInt() // crc
        bb.getInt() // magic
        val data = if (dlen > 0) readFully(inp, dlen) else ByteArray(0)
        return AdbPacket(cmd, arg0, arg1, data)
    }

    private fun closeSocketQuiet() {
        try { input?.close() } catch (_: Exception) {}
        try { output?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        input = null
        output = null
        socket = null
    }

    suspend fun connect(host: String, port: Int = 5555): DirectAdbState = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            val cleanHost = host.trim()
            if (cleanHost.isEmpty()) {
                val st = DirectAdbState(false, null, "No TV host IP provided.")
                _state.value = st
                return@withContext st
            }
            if (_state.value.connected && _state.value.target == "$cleanHost:$port" && socket?.isClosed == false) {
                return@withContext _state.value
            }
            closeSocketQuiet()
            try {
                val timeoutMs = if (TailscaleHelper.isTailscaleCgnatIp(cleanHost)) 9000 else 5000
                var sock: Socket? = null
                var lastErr: Exception? = null
                for (attempt in 0..1) {
                    val candidate = Socket()
                    try {
                        candidate.connect(InetSocketAddress(cleanHost, port), timeoutMs)
                        sock = candidate
                        break
                    } catch (e: Exception) {
                        try { candidate.close() } catch (_: Exception) {}
                        lastErr = e
                        if (attempt == 0 && TailscaleHelper.isTailscaleCgnatIp(cleanHost)) {
                            kotlinx.coroutines.delay(400)
                        }
                    }
                }
                val connectedSock = sock ?: throw (lastErr ?: Exception("ADB TCP connect failed"))
                connectedSock.soTimeout = 28000
                val inp = connectedSock.getInputStream()
                val out = connectedSock.getOutputStream()

                val (priv, pub) = getOrCreateKeyPair()
                writePacket(out, A_CNXN, ADB_VERSION, MAX_PAYLOAD, "host::\u0000".toByteArray(Charsets.UTF_8))

                var sentPubKey = false
                while (true) {
                    val pkt = readPacket(inp)
                    when (pkt.cmd) {
                        A_CNXN -> {
                            connectedSock.soTimeout = 10000
                            socket = connectedSock
                            input = inp
                            output = out
                            val st = DirectAdbState(true, "$cleanHost:$port", null)
                            _state.value = st
                            return@withContext st
                        }
                        A_AUTH -> {
                            if (pkt.arg0 == AUTH_TOKEN) {
                                if (!sentPubKey) {
                                    sentPubKey = true
                                    writePacket(out, A_AUTH, AUTH_SIGNATURE, 0, signToken(priv, pkt.data))
                                } else {
                                    // TV has not authorized this phone key yet -> send RSA public key & wait for TV prompt tap
                                    writePacket(out, A_AUTH, AUTH_RSAPUBLICKEY, 0, formatAdbPublicKey(pub))
                                }
                            } else {
                                throw Exception("Unexpected ADB AUTH type ${pkt.arg0}")
                            }
                        }
                        else -> throw Exception("Unexpected ADB reply: ${pkt.cmd}")
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                DirectAdbState(false, "$cleanHost:$port", "ADB handshake interrupted")
            } catch (e: Exception) {
                closeSocketQuiet()
                val msg = e.message ?: "Could not connect Direct ADB to $cleanHost:$port"
                val hint = if ("timed out" in msg.lowercase() || "reset" in msg.lowercase()) {
                    "Enable ADB debugging on TV and accept the 'Allow debugging' dialog on TV screen ($msg)"
                } else msg
                val st = DirectAdbState(false, "$cleanHost:$port", hint)
                _state.value = st
                st
            }
        }
    }

    suspend fun disconnect() = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            closeSocketQuiet()
            _state.value = DirectAdbState(false, null, null)
        }
    }

    private suspend fun shellRaw(cmd: String): ByteArray = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            val inp = input ?: throw Exception("Direct TV ADB not connected")
            val out = output ?: throw Exception("Direct TV ADB not connected")
            val lid = localIdSeq++
            writePacket(out, A_OPEN, lid, 0, "shell:$cmd\u0000".toByteArray(Charsets.UTF_8))

            val bytes = ByteArrayOutputStream()
            var remoteId = 0
            while (true) {
                val pkt = readPacket(inp)
                if (pkt.arg1 != lid) continue
                when (pkt.cmd) {
                    A_OKAY -> if (remoteId == 0) remoteId = pkt.arg0
                    A_WRTE -> {
                        if (pkt.data.isNotEmpty()) bytes.write(pkt.data)
                        writePacket(out, A_OKAY, lid, pkt.arg0)
                    }
                    A_CLSE -> {
                        writePacket(out, A_CLSE, lid, pkt.arg0)
                        break
                    }
                }
            }
            bytes.toByteArray()
        }
    }

    private suspend fun shell(cmd: String): String =
        shellRaw(cmd).toString(Charsets.UTF_8)

    private suspend fun safeShellRaw(cmd: String): ByteArray {
        return try {
            shellRaw(cmd)
        } catch (e: Exception) {
            val target = _state.value.target
            if (!target.isNullOrBlank() && ':' in target) {
                val (h, p) = target.split(':', limit = 2)
                closeSocketQuiet()
                _state.value = _state.value.copy(connected = false)
                val re = connect(h, p.toIntOrNull() ?: 5555)
                if (re.connected) return shellRaw(cmd)
            }
            throw e
        }
    }

    private suspend fun safeShell(cmd: String): String =
        safeShellRaw(cmd).toString(Charsets.UTF_8)

    suspend fun isScreenAwake(): Boolean? {
        return try {
            val out = safeShell("dumpsys power | grep -iE 'mWakefulness=|Display Power'; dumpsys display | grep -i 'Display State='")
            when {
                "mWakefulness=Awake" in out || "Display State=ON" in out -> true
                "mWakefulness=Asleep" in out || "mWakefulness=Dozing" in out || "Display State=OFF" in out -> false
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun getTvDetails(foregroundPkg: String?): TvDetails {
        val memOut = safeShell("cat /proc/meminfo | head -n 5")
        val mediaOut = safeShell("dumpsys media_session")
        val userOut = safeShell("pm list packages -3")
        val procsOut = safeShell("dumpsys meminfo -c")
        val screenAwake = isScreenAwake()

        // 1. Parse /proc/meminfo
        var totalKb = 0
        var availKb = 0
        var freeKb = 0
        for (line in memOut.lines()) {
            val m = Regex("""^(\w+):\s+(\d+)""").find(line.trim()) ?: continue
            val v = m.groupValues[2].toIntOrNull() ?: 0
            when (m.groupValues[1]) {
                "MemTotal" -> totalKb = v
                "MemAvailable" -> availKb = v
                "MemFree" -> freeKb = v
            }
        }
        val effectiveAvail = if (availKb > 0) availKb else freeKb
        val totalMb = totalKb / 1024
        val freeMb = effectiveAvail / 1024
        val usedMb = (totalMb - freeMb).coerceAtLeast(0)
        val ramPct = if (totalMb > 0) ((usedMb * 100.0) / totalMb).toInt() else 0

        // 2. Parse Media Session (Exact Song / Video Title + Playback State)
        var npState: String? = null
        var npTitle: String? = null
        var npApp: String? = null
        val blocks = mediaOut.split(Regex("""(?=^\s{2,6}\S+/\S+ \(userId=)""", RegexOption.MULTILINE))
        for (blk in blocks) {
            if ("active=true" !in blk && "state=PlaybackState {state=3" !in blk && "state=PLAYING" !in blk) continue
            val pkg = Regex("""package=([a-zA-Z0-9_.]+)""").find(blk)?.groupValues?.get(1) ?: ""
            val stateCode = Regex("""state=(?:PlaybackState\s*\{)?state=(\d+)""").find(blk)?.groupValues?.get(1)
            val stateStr = when (stateCode) {
                "3" -> "PLAYING"
                "2" -> "PAUSED"
                "6" -> "BUFFERING"
                else -> if ("active=true" in blk) "ACTIVE" else null
            }
            val descM = Regex("""description=(.+?)(?:\n|$)""").find(blk)?.groupValues?.get(1)?.trim()
            val title = if (!descM.isNullOrBlank() && descM != "null" && descM != "null, null, null") descM.trim(',', ' ') else null
            npState = stateStr
            npTitle = title
            npApp = friendlyName(pkg)
            if (stateCode == "3") break
        }

        // 3. Parse Third-Party Background Apps & RAM
        val userPkgs = userOut.lines().mapNotNull {
            val s = it.trim()
            if (s.startsWith("package:")) s.removePrefix("package:") else null
        }.toSet()
        val bgMap = linkedMapOf<String, Double>()
        for (line in procsOut.lines()) {
            val s = line.trim()
            if (!s.startsWith("proc,")) continue
            val parts = s.split(',')
            if (parts.size < 5) continue
            val procName = parts[2].split(':')[0]
            val pssKb = parts[4].toIntOrNull() ?: continue
            if (procName in userPkgs && procName != foregroundPkg && procName !in PROTECTED_PACKAGES) {
                val mb = Math.round((pssKb / 1024.0) * 10.0) / 10.0
                if (mb > (bgMap[procName] ?: 0.0)) bgMap[procName] = mb
            }
        }
        val bgApps = bgMap.entries.sortedByDescending { it.value }.map {
            BackgroundApp(it.key, friendlyName(it.key), it.value)
        }

        return TvDetails(
            foregroundName = friendlyName(foregroundPkg),
            nowPlayingState = npState,
            nowPlayingTitle = npTitle,
            nowPlayingApp = npApp,
            ramUsedMb = if (totalMb > 0) usedMb else null,
            ramTotalMb = if (totalMb > 0) totalMb else null,
            ramFreeMb = if (totalMb > 0) freeMb else null,
            ramPercent = if (totalMb > 0) ramPct else null,
            adbConnected = true,
            adbError = null,
            backgroundApps = bgApps,
            appHistory = emptyList<AppHistoryEntry>(),
            isScreenOn = screenAwake,
        )
    }

    suspend fun listInstalledApps(): List<InstalledTvApp> {
        val userOut = safeShell("pm list packages -3")
        val leanbackOut = safeShell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER")
        val launcherOut = safeShell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER")

        val userPkgs = userOut.lines().mapNotNull {
            val s = it.trim()
            if (s.startsWith("package:")) s.removePrefix("package:") else null
        }.toSet()

        fun parseQuery(txt: String): Set<String> = txt.lines().mapNotNull { line ->
            val s = line.trim()
            if ('/' in s && !s.startsWith("priority") && ' ' !in s) {
                val pkg = s.substringBefore('/').trim()
                if ('.' in pkg) pkg else null
            } else null
        }.toSet()

        val lbPkgs = parseQuery(leanbackOut)
        val lnPkgs = parseQuery(launcherOut)
        val pool = userPkgs + lbPkgs + lnPkgs

        return pool.map { pkg ->
            InstalledTvApp(
                packageName = pkg,
                name = friendlyName(pkg),
                isUser = pkg in userPkgs,
                isTvLauncher = pkg in lbPkgs,
            )
        }.sortedWith(
            compareBy<InstalledTvApp> { if (it.isTvLauncher) 0 else if (it.isUser) 1 else 2 }
                .thenBy { it.name.lowercase() }
        )
    }

    suspend fun forceStop(pkg: String) {
        safeShell("am force-stop ${pkg.trim()}")
    }

    suspend fun clearBackgroundApps(foregroundPkg: String?): Int {
        val details = getTvDetails(foregroundPkg)
        var count = 0
        for (app in details.backgroundApps) {
            try {
                forceStop(app.packageName)
                count++
            } catch (_: Exception) {}
        }
        return count
    }

    suspend fun launchPackage(pkg: String): Boolean {
        val clean = pkg.trim()
        for (cat in listOf("android.intent.category.LEANBACK_LAUNCHER", "android.intent.category.LAUNCHER")) {
            val res = safeShell("monkey -p $clean -c $cat 1")
            if ("No activities found to run" !in res && "monkey" !in res.lowercase().take(20)) {
                return true
            }
        }
        val res = safeShell("monkey -p $clean -c android.intent.category.LEANBACK_LAUNCHER 1")
        return "No activities found to run" !in res
    }

    suspend fun castMediaUrl(mediaUrl: String, mimeType: String = "video/*") {
        val group = when {
            mimeType.startsWith("image/") -> "image/*"
            mimeType.startsWith("audio/") -> "audio/*"
            else -> "video/*"
        }
        safeShell("am start -a android.intent.action.VIEW -d \"$mediaUrl\" -t \"$group\"")
    }

    suspend fun detectRemoteTailscaleIp(): String? {
        return try {
            val out = safeShell("ip -4 addr show tun0 2>/dev/null")
            Regex("""inet\s+(100\.\d+\.\d+\.\d+)""").find(out)?.groupValues?.get(1)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun detectTvMacAddress(): String? {
        return try {
            val out = safeShell("cat /sys/class/net/wlan0/address /sys/class/net/eth0/address 2>/dev/null")
            Regex("""([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5})""")
                .find(out)
                ?.groupValues
                ?.get(1)
                ?.uppercase()
        } catch (_: Exception) {
            null
        }
    }

    suspend fun captureScreenPng(): ByteArray {
        val raw = safeShellRaw("screencap -p")
        val magic = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val limit = minOf(raw.size - 4, 64)
        for (i in 0..limit) {
            if (raw[i] == magic[0] && raw[i + 1] == magic[1] && raw[i + 2] == magic[2] && raw[i + 3] == magic[3]) {
                return if (i == 0) raw else raw.copyOfRange(i, raw.size)
            }
        }
        return ByteArray(0)
    }

    /**
     * Opens a dedicated multiplexed ADB TCP session using the already-saved RSA-2048 keypair,
     * allowing concurrent H.264 video, live PCM audio, and ADB sync without blocking remote keys.
     */
    suspend fun openDedicatedMultiplexSession(host: String, port: Int = 5555): AdbMultiplexSession =
        withContext(Dispatchers.IO) {
            val cleanHost = host.trim()
            if (cleanHost.isEmpty()) throw Exception("No TV IP provided")
            val timeoutMs = if (TailscaleHelper.isTailscaleCgnatIp(cleanHost)) 9000 else 5000
            var sock: Socket? = null
            var lastConnErr: Exception? = null
            for (attempt in 0..1) {
                val candidate = Socket()
                candidate.tcpNoDelay = true
                try {
                    candidate.trafficClass = 0x10
                    candidate.receiveBufferSize = 256 * 1024
                } catch (_: Exception) {}
                try {
                    candidate.connect(InetSocketAddress(cleanHost, port), timeoutMs)
                    sock = candidate
                    break
                } catch (e: Exception) {
                    try { candidate.close() } catch (_: Exception) {}
                    lastConnErr = e
                    if (attempt == 0 && TailscaleHelper.isTailscaleCgnatIp(cleanHost)) {
                        kotlinx.coroutines.delay(400)
                    }
                }
            }
            val connectedSock = sock ?: throw (lastConnErr ?: Exception("ADB connect failed"))
            connectedSock.soTimeout = 15000
            val inp = connectedSock.getInputStream()
            val out = connectedSock.getOutputStream()
            val (priv, pub) = getOrCreateKeyPair()
            writePacket(out, A_CNXN, ADB_VERSION, MAX_PAYLOAD, "host::\u0000".toByteArray(Charsets.UTF_8))

            var sentPub = false
            while (true) {
                val pkt = readPacket(inp)
                when (pkt.cmd) {
                    A_CNXN -> {
                        connectedSock.soTimeout = 0 // Reader loop handles long-lived streams
                        return@withContext AdbMultiplexSession(connectedSock, inp, out)
                    }
                    A_AUTH -> {
                        if (pkt.arg0 == AUTH_TOKEN) {
                            if (!sentPub) {
                                sentPub = true
                                writePacket(out, A_AUTH, AUTH_SIGNATURE, 0, signToken(priv, pkt.data))
                            } else {
                                writePacket(out, A_AUTH, AUTH_RSAPUBLICKEY, 0, formatAdbPublicKey(pub))
                            }
                        } else {
                            throw Exception("ADB auth error ${pkt.arg0}")
                        }
                    }
                    else -> throw Exception("Unexpected ADB handshake reply ${pkt.cmd}")
                }
            }
            @Suppress("UNREACHABLE_CODE")
            throw Exception("ADB handshake interrupted")
        }

    inner class AdbStream(
        val localId: Int,
        @Volatile var remoteId: Int,
        val ready: Channel<Boolean>,
        val incoming: Channel<ByteArray>,
        private val sendWrite: suspend (Int, Int, ByteArray) -> Unit,
        private val sendClose: suspend (Int, Int) -> Unit,
    ) {
        suspend fun write(bytes: ByteArray) {
            sendWrite(localId, remoteId, bytes)
        }

        suspend fun close() {
            sendClose(localId, remoteId)
        }
    }

    inner class AdbMultiplexSession(
        private val sock: Socket,
        private val inp: InputStream,
        private val out: OutputStream,
    ) {
        private val writeMutex = Mutex()
        private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        private val streams = java.util.concurrent.ConcurrentHashMap<Int, AdbStream>()
        private var nextLocalId = 200
        @Volatile var closed = false
            private set

        private val readerJob: Job = scope.launch {
            try {
                while (!closed) {
                    val pkt = readPacket(inp)
                    val s = streams[pkt.arg1] ?: continue
                    when (pkt.cmd) {
                        A_OKAY -> {
                            if (s.remoteId == 0) {
                                s.remoteId = pkt.arg0
                                s.ready.trySend(true)
                            }
                        }
                        A_WRTE -> {
                            if (s.remoteId == 0) s.remoteId = pkt.arg0
                            if (pkt.data.isNotEmpty()) {
                                s.incoming.trySend(pkt.data)
                            }
                            writeMutex.withLock {
                                if (!closed) writePacket(out, A_OKAY, s.localId, s.remoteId)
                            }
                        }
                        A_CLSE -> {
                            streams.remove(s.localId)
                            s.ready.trySend(false)
                            s.incoming.close()
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                close()
            }
        }

        suspend fun openStream(service: String): AdbStream {
            if (closed) throw Exception("ADB stream session closed")
            val lid = synchronized(this) { nextLocalId++ }
            val ready = Channel<Boolean>(1)
            val incoming = Channel<ByteArray>(capacity = 256)
            val stream = AdbStream(
                localId = lid,
                remoteId = 0,
                ready = ready,
                incoming = incoming,
                sendWrite = { l, r, data ->
                    writeMutex.withLock {
                        if (!closed && r != 0) writePacket(out, A_WRTE, l, r, data)
                    }
                },
                sendClose = { l, r ->
                    streams.remove(l)
                    incoming.close()
                    writeMutex.withLock {
                        if (!closed && r != 0) {
                            try { writePacket(out, A_CLSE, l, r) } catch (_: Exception) {}
                        }
                    }
                },
            )
            streams[lid] = stream
            writeMutex.withLock {
                writePacket(out, A_OPEN, lid, 0, "$service\u0000".toByteArray(Charsets.UTF_8))
            }
            val ok = withTimeoutOrNull(5000L) { ready.receive() } ?: false
            if (!ok || stream.remoteId == 0) {
                streams.remove(lid)
                incoming.close()
                throw Exception("TV rejected stream: $service")
            }
            return stream
        }

        suspend fun pushFileViaSync(remotePath: String, data: ByteArray) {
            val s = openStream("sync:")
            try {
                val spec = "$remotePath,0644".toByteArray(Charsets.UTF_8)
                val sendHdr = ByteBuffer.allocate(8 + spec.size).order(ByteOrder.LITTLE_ENDIAN)
                sendHdr.put("SEND".toByteArray(Charsets.US_ASCII))
                sendHdr.putInt(spec.size)
                sendHdr.put(spec)
                s.write(sendHdr.array())

                var off = 0
                while (off < data.size) {
                    val chunkLen = minOf(32768, data.size - off)
                    val pkt = ByteBuffer.allocate(8 + chunkLen).order(ByteOrder.LITTLE_ENDIAN)
                    pkt.put("DATA".toByteArray(Charsets.US_ASCII))
                    pkt.putInt(chunkLen)
                    pkt.put(data, off, chunkLen)
                    s.write(pkt.array())
                    off += chunkLen
                }

                val done = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                done.put("DONE".toByteArray(Charsets.US_ASCII))
                done.putInt((System.currentTimeMillis() / 1000L).toInt())
                s.write(done.array())

                withTimeoutOrNull(3000L) { s.incoming.receive() }
                val quit = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                quit.put("QUIT".toByteArray(Charsets.US_ASCII))
                quit.putInt(0)
                s.write(quit.array())
            } finally {
                s.close()
            }
        }

        fun close() {
            if (closed) return
            closed = true
            streams.values.forEach { it.incoming.close() }
            streams.clear()
            try { inp.close() } catch (_: Exception) {}
            try { out.close() } catch (_: Exception) {}
            try { sock.close() } catch (_: Exception) {}
            scope.cancel()
        }
    }
}
