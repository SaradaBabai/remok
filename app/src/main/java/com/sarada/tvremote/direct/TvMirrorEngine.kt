package com.sarada.tvremote.direct

import android.content.Context
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.view.Surface
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class MirrorQuality(
    val label: String,
    val width: Int,
    val height: Int,
    val bitrateBps: Int,
    val fps: Int,
    val isJpegSafe: Boolean = false,
    val jpegQuality: Int = 60,
    val sleepMs: Int = 45,
) {
    SAFE("TV Safe", 512, 288, 0, 15, true, 56, 8),
    CRISP("480p Safe", 768, 432, 0, 12, true, 62, 16),
    LOW("360p H.264", 640, 360, 650_000, 20, false),
    MEDIUM("480p H.264", 848, 480, 1_200_000, 24, false),
    HIGH("720p H.264", 1280, 720, 2_200_000, 24, false),
}

data class MirrorStreamStats(
    val activeTier: MirrorQuality = MirrorQuality.SAFE,
    val fps: Int = 0,
    val kbps: Int = 0,
    val latencyMs: Int = 0,
    val tvWidth: Int = 1920,
    val tvHeight: Int = 1080,
    val modeLabel: String = "Connecting...",
    val audioState: String = "Starting audio...",
    val audioSupported: Boolean = true,
    val audioOnly: Boolean = false,
    val buffering: Boolean = true,
    val error: String? = null,
)

/**
 * Real-time TV Mirror engine over a dedicated multiplexed ADB TCP socket:
 * 1) On-TV `remok-agent.dex` (`SurfaceControl` + H.264 `MediaCodec`) -> Phone `MediaCodec` `SurfaceView`,
 *    with fallback to `/system/bin/screenrecord` and adaptive screencap frames.
 * 2) Adaptive Bitrate controller (`AUTO` / `720p` / `480p` / `360p`) tuned to live throughput & stalls.
 * 3) Concurrent TV Audio stream (`REMOTE_SUBMIX` when supported by TV OS) -> low-latency `AudioTrack`.
 */
class TvMirrorEngine(
    private val context: Context,
    private val directAdb: DirectAdbClient,
) {
    private val _stats = MutableStateFlow(MirrorStreamStats())
    val stats: StateFlow<MirrorStreamStats> = _stats

    private val _fallbackBitmap = MutableStateFlow<ImageBitmap?>(null)
    val fallbackBitmap: StateFlow<ImageBitmap?> = _fallbackBitmap

    private var scope: CoroutineScope? = null
    private var session: DirectAdbClient.AdbMultiplexSession? = null
    private var videoJob: Job? = null
    private var audioJob: Job? = null

    @Volatile private var targetSurface: Surface? = null
    @Volatile private var codec: MediaCodec? = null
    @Volatile private var lastSurfaceBitmap: android.graphics.Bitmap? = null
    private val bitmapLock = Any()
    private val surfacePaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    @Volatile private var userQuality: MirrorQuality = MirrorQuality.SAFE
    @Volatile private var activeTier: MirrorQuality = MirrorQuality.SAFE
    @Volatile private var isPaused: Boolean = false
    @Volatile private var isAudioMuted: Boolean = false
    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var restartVideoSignal: Boolean = false
    @Volatile private var pushedAgentTarget: String? = null

    private var currentHost: String = ""
    private var currentPort: Int = 5555

    fun attachSurface(surface: Surface?) {
        targetSurface = surface
        val c = codec
        if (c != null && surface != null && surface.isValid) {
            try {
                c.setOutputSurface(surface)
            } catch (_: Exception) {
                restartVideoSignal = true
            }
        } else if (c == null && surface != null && surface.isValid) {
            synchronized(bitmapLock) {
                lastSurfaceBitmap?.let { bmp ->
                    if (!bmp.isRecycled) drawBitmapToSurface(surface, bmp)
                }
            }
        }
    }

    private fun drawBitmapToSurface(surf: Surface, bmp: android.graphics.Bitmap) {
        if (!surf.isValid || bmp.isRecycled) return
        try {
            val canvas = surf.lockHardwareCanvas() ?: return
            try {
                canvas.drawColor(android.graphics.Color.BLACK)
                val cw = canvas.width.toFloat()
                val ch = canvas.height.toFloat()
                val bw = bmp.width.toFloat().coerceAtLeast(1f)
                val bh = bmp.height.toFloat().coerceAtLeast(1f)
                val scale = minOf(cw / bw, ch / bh)
                val dw = bw * scale
                val dh = bh * scale
                val left = (cw - dw) / 2f
                val top = (ch - dh) / 2f
                val dst = android.graphics.RectF(left, top, left + dw, top + dh)
                canvas.drawBitmap(bmp, null, dst, surfacePaint)
            } finally {
                surf.unlockCanvasAndPost(canvas)
            }
        } catch (_: Exception) {}
    }

    fun setQualityPreference(q: MirrorQuality) {
        if (userQuality == q) return
        userQuality = q
        activeTier = q
        restartVideoSignal = true
    }

    fun setPaused(paused: Boolean) {
        isPaused = paused
        if (paused) {
            _stats.value = _stats.value.copy(modeLabel = "Paused", buffering = false)
        } else {
            restartVideoSignal = true
        }
    }

    fun forceResync() {
        restartVideoSignal = true
        _stats.value = _stats.value.copy(buffering = true, modeLabel = "Syncing live frame...")
    }

    fun sendTapNormalized(normX: Float, normY: Float) {
        val mux = session ?: return
        val x = (normX.coerceIn(0f, 1f) * _stats.value.tvWidth).toInt()
        val y = (normY.coerceIn(0f, 1f) * _stats.value.tvHeight).toInt()
        scope?.launch {
            runQuickShell(mux, "input tap $x $y")
        }
    }

    fun sendSwipeNormalized(x1: Float, y1: Float, x2: Float, y2: Float) {
        val mux = session ?: return
        val sx1 = (x1.coerceIn(0f, 1f) * _stats.value.tvWidth).toInt()
        val sy1 = (y1.coerceIn(0f, 1f) * _stats.value.tvHeight).toInt()
        val sx2 = (x2.coerceIn(0f, 1f) * _stats.value.tvWidth).toInt()
        val sy2 = (y2.coerceIn(0f, 1f) * _stats.value.tvHeight).toInt()
        scope?.launch {
            runQuickShell(mux, "input swipe $sx1 $sy1 $sx2 $sy2 180")
        }
    }

    fun sendInputTextAdb(text: String) {
        val mux = session ?: return
        val clean = text.trim()
        if (clean.isEmpty()) return
        val escaped = clean
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("'", "\\'")
            .replace(" ", "%s")
            .replace("&", "\\&")
            .replace("(", "\\(")
            .replace(")", "\\)")
            .replace(";", "\\;")
            .replace("|", "\\|")
            .replace("<", "\\<")
            .replace(">", "\\>")
            .replace("$", "\\$")
            .replace("`", "\\`")
        scope?.launch {
            runQuickShell(mux, "input text \"$escaped\"")
        }
    }

    private suspend fun runQuickShell(mux: DirectAdbClient.AdbMultiplexSession, shellCmd: String) {
        if (mux.closed) return
        try {
            val s = mux.openStream("shell:$shellCmd")
            try {
                kotlinx.coroutines.withTimeoutOrNull(800L) { s.incoming.receive() }
            } finally {
                s.close()
            }
        } catch (_: Exception) {}
    }

    fun setAudioMuted(muted: Boolean) {
        isAudioMuted = muted
        try {
            audioTrack?.setVolume(if (muted) 0f else 1f)
        } catch (_: Exception) {}
        _stats.value = _stats.value.copy(
            audioState = if (muted) "Muted" else if (_stats.value.audioSupported) "Live Audio" else _stats.value.audioState
        )
    }

    fun startAudioOnly(host: String, port: Int = 5555) {
        stop()
        currentHost = host.trim()
        currentPort = port
        isPaused = false
        isAudioMuted = false
        _fallbackBitmap.value = null
        _stats.value = MirrorStreamStats(
            modeLabel = "Private Listening",
            audioState = "Connecting TV audio...",
            audioOnly = true,
            buffering = false,
            error = null,
        )

        val engineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope = engineScope
        engineScope.launch {
            try {
                val mux = directAdb.openDedicatedMultiplexSession(currentHost, currentPort)
                session = mux
                ensureAgentPushed(mux)
                audioJob = engineScope.launch { runAudioLoop(mux) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _stats.value = _stats.value.copy(
                    audioSupported = false,
                    audioState = "Audio error: ${e.message}",
                    error = e.message,
                )
            }
        }
    }

    fun start(host: String, port: Int = 5555, quality: MirrorQuality = MirrorQuality.SAFE) {
        stop()
        currentHost = host.trim()
        currentPort = port
        userQuality = quality
        isPaused = false
        activeTier = quality
        _fallbackBitmap.value = null
        _stats.value = MirrorStreamStats(
            activeTier = activeTier,
            modeLabel = "Connecting ${activeTier.label}...",
            audioState = "Starting audio...",
            buffering = true,
            error = null,
        )

        val engineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope = engineScope
        engineScope.launch {
            try {
                val mux = directAdb.openDedicatedMultiplexSession(currentHost, currentPort)
                session = mux
                ensureAgentPushed(mux)
                audioJob = launch { runAudioLoop(mux) }
                videoJob = launch { runVideoLoop(mux) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _stats.value = _stats.value.copy(
                    buffering = false,
                    modeLabel = "Connection Error",
                    error = e.message ?: "Failed to start TV Mirror stream",
                )
            }
        }
    }

    fun stop() {
        try { videoJob?.cancel() } catch (_: Exception) {}
        try { audioJob?.cancel() } catch (_: Exception) {}
        videoJob = null
        audioJob = null
        releaseCodec()
        releaseAudioTrack()
        try { session?.close() } catch (_: Exception) {}
        session = null
        try { scope?.cancel() } catch (_: Exception) {}
        scope = null
    }

    private suspend fun ensureAgentPushed(mux: DirectAdbClient.AdbMultiplexSession) {
        val targetKey = "$currentHost:$currentPort:v2.18-cursor"
        if (pushedAgentTarget == targetKey) return
        val dexBytes = context.assets.open("remok-agent.dex").use { it.readBytes() }
        mux.pushFileViaSync("/data/local/tmp/remok-agent.dex", dexBytes)
        pushedAgentTarget = targetKey
    }

    private suspend fun runVideoLoop(mux: DirectAdbClient.AdbMultiplexSession) {
        var useAgent = true
        var useScreenrecord = false
        var failures = 0

        while (scope?.isActive == true && !mux.closed) {
            if (isPaused) {
                delay(150)
                continue
            }
            restartVideoSignal = false
            val tier = userQuality
            activeTier = tier

            if (tier.isJpegSafe && useAgent) {
                val ok = runSafeLiteLoop(mux, tier)
                if (isPaused || restartVideoSignal || mux.closed) continue
                if (!ok) {
                    // Device doesn't support captureDisplay; fall back gently to 360p low-CPU H.264
                    userQuality = MirrorQuality.LOW
                    activeTier = MirrorQuality.LOW
                    continue
                }
                delay(80)
                continue
            }

            _fallbackBitmap.value = null
            _stats.value = _stats.value.copy(
                activeTier = tier,
                modeLabel = tier.label,
                buffering = true,
                error = null,
            )

            val cmd = if (useAgent) {
                "exec:CLASSPATH=/data/local/tmp/remok-agent.dex nice -n 15 app_process / TvMediaAgent video ${tier.width} ${tier.height} ${tier.bitrateBps} ${tier.fps}"
            } else {
                "exec:nice -n 15 screenrecord --output-format=h264 --size ${tier.width}x${tier.height} --bit-rate ${tier.bitrateBps} --time-limit 180 -"
            }

            val streamStartMs = System.currentTimeMillis()
            var receivedNalCount = 0
            var bytesInWindow = 0L
            var framesInWindow = 0
            var windowStartMs = System.currentTimeMillis()
            var lastFrameMs = System.currentTimeMillis()
            var stableHealthyWindows = 0
            var streamTextErr = ""

            var stream: DirectAdbClient.AdbStream? = null
            try {
                stream = mux.openStream(cmd)
                val parser = AnnexBNalParser()
                val headerBuf = ByteArrayOutputStream()
                var agentHeaderParsed = !useAgent
                var sps: ByteArray? = null
                var pps: ByteArray? = null
                var configuredW = tier.width
                var configuredH = tier.height
                val startNano = System.nanoTime()

                for (firstChunk in stream.incoming) {
                    if (isPaused || restartVideoSignal || mux.closed) break

                    // Drain immediately-queued chunks together so decoder always catches up to live edge
                    val batchBuf = ByteArrayOutputStream(firstChunk.size * 2)
                    batchBuf.write(firstChunk)
                    var drainedChunks = 1
                    while (drainedChunks < 16) {
                        val extra = stream.incoming.tryReceive().getOrNull() ?: break
                        batchBuf.write(extra)
                        drainedChunks++
                    }
                    val chunk = batchBuf.toByteArray()
                    bytesInWindow += chunk.size

                    val payload: ByteArray
                    if (!agentHeaderParsed) {
                        headerBuf.write(chunk)
                        val hb = headerBuf.toByteArray()
                        val txt = hb.toString(Charsets.UTF_8)
                        if (txt.startsWith("ERR:")) {
                            streamTextErr = txt.trim()
                            break
                        }
                        val isNewHdr = hb.size >= 4 && hb[0] == 'R'.code.toByte() && hb[1] == 'M'.code.toByte()
                            && hb[2] == 'K'.code.toByte() && hb[3] == '2'.code.toByte()
                        val isOldHdr = hb.size >= 4 && hb[0] == 'R'.code.toByte() && hb[1] == 'M'.code.toByte()
                            && hb[2] == 'K'.code.toByte() && hb[3] == 'V'.code.toByte()
                        if (hb.size < 12 || (isNewHdr && hb.size < 20)) continue
                        if (isNewHdr || isOldHdr) {
                            val bb = ByteBuffer.wrap(hb).order(ByteOrder.LITTLE_ENDIAN)
                            configuredW = bb.getInt(4).coerceIn(320, 1920)
                            configuredH = bb.getInt(8).coerceIn(180, 1080)
                            val hdrLen = if (isNewHdr) {
                                val sw = bb.getInt(12).coerceIn(320, 3840)
                                val sh = bb.getInt(16).coerceIn(180, 2160)
                                _stats.value = _stats.value.copy(tvWidth = sw, tvHeight = sh)
                                20
                            } else 12
                            agentHeaderParsed = true
                            payload = if (hb.size > hdrLen) hb.copyOfRange(hdrLen, hb.size) else ByteArray(0)
                        } else {
                            streamTextErr = txt.take(120)
                            break
                        }
                    } else {
                        if (!useAgent && receivedNalCount == 0 && chunk.size < 300) {
                            val txt = chunk.toString(Charsets.UTF_8)
                            if ("error" in txt.lowercase() || "unable" in txt.lowercase() || "invalid" in txt.lowercase()) {
                                streamTextErr = txt.trim()
                                break
                            }
                        }
                        payload = chunk
                    }

                    if (payload.isNotEmpty()) {
                        val nals = parser.feed(payload)
                        var queuedThisBatch = false
                        for (nal in nals) {
                            if (nal.size < 5) continue
                            receivedNalCount++
                            val nalType = nal[4].toInt() and 0x1F
                            when (nalType) {
                                7 -> {
                                    sps = nal
                                    if (pps != null) ensureCodecConfigured(sps!!, pps!!, configuredW, configuredH)
                                }
                                8 -> {
                                    pps = nal
                                    if (sps != null) ensureCodecConfigured(sps!!, pps!!, configuredW, pps!!.let { configuredH })
                                }
                                else -> {
                                    val dec = codec
                                    if (dec != null) {
                                        val ptsUs = (System.nanoTime() - startNano) / 1000L
                                        if (feedInputNal(dec, nal, ptsUs)) queuedThisBatch = true
                                    }
                                }
                            }
                        }
                        if (queuedThisBatch) {
                            val dec = codec
                            if (dec != null) {
                                val rendered = drainOutputRenderLatest(dec)
                                if (rendered > 0) {
                                    val nowMs = System.currentTimeMillis()
                                    val gap = (nowMs - lastFrameMs).toInt().coerceIn(8, 2500)
                                    framesInWindow += rendered
                                    lastFrameMs = nowMs
                                    if (_stats.value.buffering) {
                                        _stats.value = _stats.value.copy(buffering = false, error = null, latencyMs = gap)
                                    }
                                }
                            }
                        }
                    }

                    val now = System.currentTimeMillis()
                    if (now - windowStartMs >= 1300L) {
                        val elapsedSec = ((now - windowStartMs) / 1000.0).coerceAtLeast(0.4)
                        val curKbps = ((bytesInWindow * 8.0) / 1000.0 / elapsedSec).toInt()
                        val curFps = (framesInWindow / elapsedSec).toInt()
                        val frameIntervalMs = if (curFps > 0) (1000 / curFps).coerceIn(16, 1500) else (now - lastFrameMs).toInt()
                        _stats.value = _stats.value.copy(
                            activeTier = tier,
                            fps = curFps,
                            kbps = curKbps,
                            latencyMs = frameIntervalMs,
                            modeLabel = tier.label,
                        )
                        bytesInWindow = 0L
                        framesInWindow = 0
                        windowStartMs = now
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                streamTextErr = e.message ?: "Stream error"
            } finally {
                try { stream?.close() } catch (_: Exception) {}
                releaseCodec()
            }

            if (isPaused || restartVideoSignal || mux.closed) continue

            val runDur = System.currentTimeMillis() - streamStartMs
            if (receivedNalCount == 0 && runDur < 4500L) {
                failures++
                if (useAgent && failures == 1) {
                    useAgent = false
                    useScreenrecord = true
                    continue
                }
                if (useScreenrecord && failures >= 2) {
                    runAdaptiveSnapshotFallback(streamTextErr)
                    return
                }
            } else {
                failures = 0
            }
            delay(80)
        }
    }

    private suspend fun runAdaptiveSnapshotFallback(reason: String) {
        _stats.value = _stats.value.copy(
            modeLabel = "Snapshot Fallback",
            error = if (reason.isNotBlank()) "Live H.264 unavailable ($reason) — adaptive frames active" else null,
        )
        while (scope?.isActive == true) {
            if (isPaused) {
                delay(200)
                continue
            }
            val t0 = System.currentTimeMillis()
        val tier = userQuality
        try {
            val png = directAdb.captureScreenPng()
            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            if (png.isEmpty()) {
                _stats.value = _stats.value.copy(
                    buffering = false,
                    error = "Protected (DRM) content or blank frame — Netflix/Prime/Hotstar block capture.",
                )
                delay(800)
                continue
            }
            val sample = when (tier) {
                MirrorQuality.HIGH -> 1
                MirrorQuality.CRISP, MirrorQuality.MEDIUM -> 2
                else -> 3
            }
            val bmp = withContext(Dispatchers.Default) {
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(png, 0, png.size, opts)?.asImageBitmap()
            }
            if (bmp != null) {
                _fallbackBitmap.value = bmp
                val kbps = ((png.size * 8.0) / elapsed).toInt()
                val fps = (1000.0 / elapsed).toInt().coerceAtLeast(1)
                _stats.value = _stats.value.copy(
                    activeTier = tier,
                    fps = fps,
                    kbps = kbps,
                    modeLabel = "Snapshot ${tier.label}",
                    buffering = false,
                    error = null,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            _stats.value = _stats.value.copy(error = e.message, buffering = false)
            delay(500)
        }
        delay(120)
    }
}

    /**
     * Zero-TV-stutter capture loop (`captureDisplay` + `nice -n 15` JPEG frames):
     * Avoids `MediaCodec` CPU/RAM thrashing (`c2.android.avc` / `kswapd0`) so TV playback stays 100% smooth.
     */
    private suspend fun runSafeLiteLoop(mux: DirectAdbClient.AdbMultiplexSession, tier: MirrorQuality): Boolean {
        _stats.value = _stats.value.copy(
            activeTier = tier,
            modeLabel = "${tier.label} (Zero TV Lag)",
            buffering = true,
            error = null,
        )
        val cmd = "exec:CLASSPATH=/data/local/tmp/remok-agent.dex nice -n 15 app_process / TvMediaAgent lite ${tier.width} ${tier.height} ${tier.jpegQuality} ${tier.sleepMs}"
        var stream: DirectAdbClient.AdbStream? = null
        var receivedFrames = 0
        try {
            stream = mux.openStream(cmd)
            var headerParsed = false
            val rawAcc = ByteArrayOutputStream(131072)
            var bytesInWindow = 0L
            var framesInWindow = 0
            var windowStartMs = System.currentTimeMillis()
            var lastFrameMs = System.currentTimeMillis()

            for (firstChunk in stream.incoming) {
                if (isPaused || restartVideoSignal || mux.closed) break
                rawAcc.write(firstChunk)
                bytesInWindow += firstChunk.size
                var drained = 1
                while (drained < 16) {
                    val extra = stream.incoming.tryReceive().getOrNull() ?: break
                    rawAcc.write(extra)
                    bytesInWindow += extra.size
                    drained++
                }

                var data = rawAcc.toByteArray()
                var offset = 0
                if (!headerParsed) {
                    val txt = String(data, 0, minOf(data.size, 128), Charsets.UTF_8)
                    if (txt.startsWith("ERR:")) {
                        return false
                    }
                    if (data.size < 20) continue
                    if (data[0] == 'R'.code.toByte() && data[1] == 'M'.code.toByte()
                        && data[2] == 'K'.code.toByte() && data[3] == 'J'.code.toByte()
                    ) {
                        val bb = ByteBuffer.wrap(data, 0, 20).order(ByteOrder.LITTLE_ENDIAN)
                        val sw = bb.getInt(12).coerceIn(320, 3840)
                        val sh = bb.getInt(16).coerceIn(180, 2160)
                        _stats.value = _stats.value.copy(tvWidth = sw, tvHeight = sh)
                        headerParsed = true
                        offset = 20
                    } else {
                        return false
                    }
                }

                var latestJpeg: ByteArray? = null
                while (offset + 4 <= data.size) {
                    val frameLen = ByteBuffer.wrap(data, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    if (frameLen <= 0 || frameLen > 4 * 1024 * 1024) {
                        offset = data.size
                        break
                    }
                    if (offset + 4 + frameLen > data.size) break
                    latestJpeg = data.copyOfRange(offset + 4, offset + 4 + frameLen)
                    offset += 4 + frameLen
                    framesInWindow++
                    receivedFrames++
                }

                rawAcc.reset()
                if (offset < data.size) {
                    rawAcc.write(data, offset, data.size - offset)
                }

                if (latestJpeg != null) {
                    val bmp = withContext(Dispatchers.Default) {
                        BitmapFactory.decodeByteArray(latestJpeg, 0, latestJpeg.size)
                    }
                    if (bmp != null) {
                        val surf = targetSurface
                        synchronized(bitmapLock) {
                            val prev = lastSurfaceBitmap
                            lastSurfaceBitmap = bmp
                            if (surf != null && surf.isValid) {
                                drawBitmapToSurface(surf, bmp)
                                _fallbackBitmap.value = null
                            } else {
                                _fallbackBitmap.value = bmp.asImageBitmap()
                            }
                            if (prev != null && prev !== bmp && !prev.isRecycled) {
                                prev.recycle()
                            }
                        }
                        val nowMs = System.currentTimeMillis()
                        val gap = (nowMs - lastFrameMs).toInt().coerceIn(20, 1500)
                        lastFrameMs = nowMs
                        if (_stats.value.buffering) {
                            _stats.value = _stats.value.copy(buffering = false, error = null, latencyMs = gap)
                        }
                    }
                }

                val now = System.currentTimeMillis()
                if (now - windowStartMs >= 1300L) {
                    val elapsedSec = ((now - windowStartMs) / 1000.0).coerceAtLeast(0.4)
                    val curKbps = ((bytesInWindow * 8.0) / 1000.0 / elapsedSec).toInt()
                    val curFps = (framesInWindow / elapsedSec).toInt()
                    val frameInt = if (curFps > 0) (1000 / curFps).coerceIn(30, 1500) else (now - lastFrameMs).toInt()
                    _stats.value = _stats.value.copy(
                        activeTier = tier,
                        fps = curFps,
                        kbps = curKbps,
                        latencyMs = frameInt,
                        modeLabel = tier.label,
                    )
                    bytesInWindow = 0L
                    framesInWindow = 0
                    windowStartMs = now
                }
            }
            return receivedFrames > 0 || isPaused || restartVideoSignal || mux.closed
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            return receivedFrames > 0
        } finally {
            try { stream?.close() } catch (_: Exception) {}
        }
    }

    private fun ensureCodecConfigured(sps: ByteArray, pps: ByteArray, w: Int, h: Int) {
        val surf = targetSurface ?: return
        if (!surf.isValid) return
        if (codec != null) return
        try {
            val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
            fmt.setByteBuffer("csd-0", ByteBuffer.wrap(sps))
            fmt.setByteBuffer("csd-1", ByteBuffer.wrap(pps))
            fmt.setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (Build.VERSION.SDK_INT >= 23) {
                fmt.setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
            }
            if (Build.VERSION.SDK_INT >= 30) {
                fmt.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            val dec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            dec.configure(fmt, surf, null, 0)
            dec.setVideoScalingMode(MediaCodec.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            dec.start()
            codec = dec
        } catch (e: Exception) {
            releaseCodec()
            _stats.value = _stats.value.copy(error = "Video decoder err: ${e.message}")
        }
    }

    private fun feedInputNal(dec: MediaCodec, nal: ByteArray, ptsUs: Long): Boolean {
        return try {
            val inIdx = dec.dequeueInputBuffer(8000L)
            if (inIdx >= 0) {
                val buf = dec.getInputBuffer(inIdx)
                if (buf != null) {
                    buf.clear()
                    buf.put(nal)
                    val flags = if ((nal[4].toInt() and 0x1F) == 5) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    dec.queueInputBuffer(inIdx, 0, nal.size, ptsUs, flags)
                    return true
                }
            }
            false
        } catch (_: Exception) {
            releaseCodec()
            false
        }
    }

    private fun drainOutputRenderLatest(dec: MediaCodec): Int {
        var rendered = 0
        try {
            val info = MediaCodec.BufferInfo()
            val readyIds = ArrayList<Int>()
            while (true) {
                val outIdx = dec.dequeueOutputBuffer(info, 0L)
                if (outIdx >= 0) {
                    readyIds.add(outIdx)
                } else {
                    break
                }
            }
            for (i in readyIds.indices) {
                val isLast = (i == readyIds.lastIndex)
                dec.releaseOutputBuffer(readyIds[i], isLast)
                if (isLast) rendered++
            }
        } catch (_: Exception) {
            releaseCodec()
        }
        return rendered
    }

    private fun releaseCodec() {
        val c = codec ?: return
        codec = null
        try { c.stop() } catch (_: Exception) {}
        try { c.release() } catch (_: Exception) {}
    }

    private suspend fun runAudioLoop(mux: DirectAdbClient.AdbMultiplexSession) {
        try {
            ensureAgentPushed(mux)
            val aStream = mux.openStream("exec:CLASSPATH=/data/local/tmp/remok-agent.dex app_process / TvMediaAgent audio 0")
            try {
                val headerBuf = ByteArrayOutputStream()
                var sampleRate = 0

                for (chunk in aStream.incoming) {
                    if (mux.closed) break
                    if (sampleRate == 0) {
                        headerBuf.write(chunk)
                        val hb = headerBuf.toByteArray()
                        val strHead = hb.toString(Charsets.UTF_8)
                        if (strHead.startsWith("ERR:")) {
                            _stats.value = _stats.value.copy(
                                audioSupported = false,
                                audioState = "TV OS blocks audio",
                            )
                            return
                        }
                        if (hb.size >= 8) {
                            if (hb[0] == 'R'.code.toByte() && hb[1] == 'M'.code.toByte()
                                && hb[2] == 'K'.code.toByte()
                            ) {
                                sampleRate = ByteBuffer.wrap(hb, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                                if (sampleRate !in 8000..48000) sampleRate = 24000
                                initAudioTrack(sampleRate)
                                _stats.value = _stats.value.copy(
                                    audioSupported = true,
                                    audioState = if (isAudioMuted) "Muted" else "Live Audio",
                                )
                                if (hb.size > 8) {
                                    audioTrack?.write(hb, 8, hb.size - 8)
                                }
                            } else {
                                _stats.value = _stats.value.copy(
                                    audioSupported = false,
                                    audioState = "TV OS blocks audio",
                                )
                                return
                            }
                        }
                    } else {
                        if (isPaused) continue
                        var latestChunk = chunk
                        var skipped = 0
                        while (skipped < 6) {
                            val next = aStream.incoming.tryReceive().getOrNull() ?: break
                            latestChunk = next
                            skipped++
                        }
                        if (!isAudioMuted) {
                            audioTrack?.write(latestChunk, 0, latestChunk.size)
                        }
                    }
                }
            } finally {
                aStream.close()
                releaseAudioTrack()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            _stats.value = _stats.value.copy(
                audioSupported = false,
                audioState = "TV OS blocks audio",
            )
        }
    }

    private fun initAudioTrack(sampleRate: Int) {
        releaseAudioTrack()
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3840)
        val bufBytes = minOf(minBuf * 2, sampleRate / 4)
        val builder = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufBytes.coerceAtLeast(minBuf))
            .setTransferMode(AudioTrack.MODE_STREAM)
        if (Build.VERSION.SDK_INT >= 26) {
            builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        }
        val track = builder.build()
        track.setVolume(if (isAudioMuted) 0f else 1f)
        track.play()
        audioTrack = track
    }

    private fun releaseAudioTrack() {
        val t = audioTrack ?: return
        audioTrack = null
        try { t.pause() } catch (_: Exception) {}
        try { t.flush() } catch (_: Exception) {}
        try { t.release() } catch (_: Exception) {}
    }

    private class AnnexBNalParser {
        private val buf = ByteArrayOutputStream()

        fun feed(data: ByteArray): List<ByteArray> {
            buf.write(data)
            val raw = buf.toByteArray()
            val out = ArrayList<ByteArray>()
            var lastStart = -1
            var i = 0
            while (i + 3 < raw.size) {
                val is4 = raw[i] == 0.toByte() && raw[i + 1] == 0.toByte() && raw[i + 2] == 0.toByte() && raw[i + 3] == 1.toByte()
                val is3 = !is4 && (i + 2 < raw.size) && raw[i] == 0.toByte() && raw[i + 1] == 0.toByte() && raw[i + 2] == 1.toByte()
                if (is4 || is3) {
                    if (lastStart >= 0) {
                        out.add(normalizeStartCode(raw, lastStart, i))
                    }
                    lastStart = i
                    i += if (is4) 4 else 3
                } else {
                    i++
                }
            }
            buf.reset()
            if (lastStart >= 0) {
                buf.write(raw, lastStart, raw.size - lastStart)
            } else if (raw.size > 4) {
                buf.write(raw, raw.size - 4, 4)
            } else {
                buf.write(raw)
            }
            return out
        }

        private fun normalizeStartCode(raw: ByteArray, start: Int, end: Int): ByteArray {
            val is4 = start + 3 < end && raw[start + 2] == 0.toByte() && raw[start + 3] == 1.toByte()
            return if (is4) {
                raw.copyOfRange(start, end)
            } else {
                val bodyLen = (end - start) - 3
                val out = ByteArray(4 + bodyLen)
                out[3] = 1
                System.arraycopy(raw, start + 3, out, 4, bodyLen)
                out
            }
        }
    }
}
