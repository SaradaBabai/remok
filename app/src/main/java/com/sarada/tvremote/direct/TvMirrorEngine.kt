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
) {
    AUTO("Auto", 1280, 720, 2_200_000),
    HIGH("720p", 1280, 720, 2_400_000),
    MEDIUM("480p", 854, 480, 1_000_000),
    LOW("360p", 640, 360, 450_000),
}

data class MirrorStreamStats(
    val activeTier: MirrorQuality = MirrorQuality.MEDIUM,
    val fps: Int = 0,
    val kbps: Int = 0,
    val modeLabel: String = "Connecting...",
    val audioState: String = "Starting audio...",
    val audioSupported: Boolean = true,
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
    @Volatile private var userQuality: MirrorQuality = MirrorQuality.AUTO
    @Volatile private var activeTier: MirrorQuality = MirrorQuality.MEDIUM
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
        }
    }

    fun setQualityPreference(q: MirrorQuality) {
        if (userQuality == q) return
        userQuality = q
        activeTier = if (q == MirrorQuality.AUTO) pickInitialAutoTier() else q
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

    fun setAudioMuted(muted: Boolean) {
        isAudioMuted = muted
        try {
            audioTrack?.setVolume(if (muted) 0f else 1f)
        } catch (_: Exception) {}
        _stats.value = _stats.value.copy(
            audioState = if (muted) "Muted" else if (_stats.value.audioSupported) "Live Audio" else _stats.value.audioState
        )
    }

    fun start(host: String, port: Int = 5555, quality: MirrorQuality = MirrorQuality.AUTO) {
        stop()
        currentHost = host.trim()
        currentPort = port
        userQuality = quality
        isPaused = false
        activeTier = if (quality == MirrorQuality.AUTO) pickInitialAutoTier() else quality
        _fallbackBitmap.value = null
        _stats.value = MirrorStreamStats(
            activeTier = activeTier,
            modeLabel = "Connecting H.264...",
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
        val targetKey = "$currentHost:$currentPort"
        if (pushedAgentTarget == targetKey) return
        val dexBytes = context.assets.open("remok-agent.dex").use { it.readBytes() }
        mux.pushFileViaSync("/data/local/tmp/remok-agent.dex", dexBytes)
        pushedAgentTarget = targetKey
    }

    private fun pickInitialAutoTier(): MirrorQuality {
        val isTailscale = currentHost.startsWith("100.")
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val unmeteredWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return when {
            !isTailscale && unmeteredWifi -> MirrorQuality.HIGH
            else -> MirrorQuality.MEDIUM
        }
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
            val tier = if (userQuality == MirrorQuality.AUTO) activeTier else userQuality
            _stats.value = _stats.value.copy(
                activeTier = tier,
                modeLabel = "H.264 ${tier.label}",
                buffering = true,
                error = null,
            )

            val cmd = if (useAgent) {
                "exec:CLASSPATH=/data/local/tmp/remok-agent.dex app_process / TvMediaAgent video ${tier.width} ${tier.height} ${tier.bitrateBps} 24"
            } else {
                "exec:screenrecord --output-format=h264 --size ${tier.width}x${tier.height} --bit-rate ${tier.bitrateBps} --time-limit 180 -"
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

                for (chunk in stream.incoming) {
                    if (isPaused || restartVideoSignal || mux.closed) break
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
                        if (hb.size < 12) continue
                        if (hb[0] == 'R'.code.toByte() && hb[1] == 'M'.code.toByte()
                            && hb[2] == 'K'.code.toByte() && hb[3] == 'V'.code.toByte()
                        ) {
                            configuredW = ByteBuffer.wrap(hb, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.coerceIn(320, 1920)
                            configuredH = ByteBuffer.wrap(hb, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int.coerceIn(180, 1080)
                            agentHeaderParsed = true
                            payload = if (hb.size > 12) hb.copyOfRange(12, hb.size) else ByteArray(0)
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

                    if (payload.isEmpty()) continue
                    val nals = parser.feed(payload)
                    for (nal in nals) {
                        if (nal.size < 5) continue
                        receivedNalCount++
                        val nalType = nal[4].toInt() and 0x1F
                        when (nalType) {
                            7 -> { // SPS
                                sps = nal
                                if (pps != null) {
                                    ensureCodecConfigured(sps!!, pps!!, configuredW, configuredH)
                                }
                            }
                            8 -> { // PPS
                                pps = nal
                                if (sps != null) {
                                    ensureCodecConfigured(sps!!, pps!!, configuredW, configuredH)
                                }
                            }
                            else -> {
                                val dec = codec
                                if (dec != null) {
                                    val ptsUs = (System.nanoTime() - startNano) / 1000L
                                    val decoded = feedAndRenderNal(dec, nal, ptsUs)
                                    if (decoded > 0) {
                                        framesInWindow += decoded
                                        lastFrameMs = System.currentTimeMillis()
                                        if (_stats.value.buffering) {
                                            _stats.value = _stats.value.copy(buffering = false, error = null)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val now = System.currentTimeMillis()
                    if (now - windowStartMs >= 2200L) {
                        val elapsedSec = ((now - windowStartMs) / 1000.0).coerceAtLeast(0.5)
                        val curKbps = ((bytesInWindow * 8.0) / 1000.0 / elapsedSec).toInt()
                        val curFps = (framesInWindow / elapsedSec).toInt()
                        _stats.value = _stats.value.copy(
                            activeTier = tier,
                            fps = curFps,
                            kbps = curKbps,
                            modeLabel = "H.264 ${tier.label}",
                        )

                        // Adaptive Bitrate Engine in AUTO mode
                        if (userQuality == MirrorQuality.AUTO && receivedNalCount > 5) {
                            val stallMs = now - lastFrameMs
                            val lowRate = curKbps < (tier.bitrateBps / 1000.0) * 0.35 && curFps < 8
                            if (stallMs > 1400L || lowRate) {
                                stableHealthyWindows = 0
                                val nextDown = when (tier) {
                                    MirrorQuality.HIGH -> MirrorQuality.MEDIUM
                                    MirrorQuality.MEDIUM -> MirrorQuality.LOW
                                    else -> null
                                }
                                if (nextDown != null) {
                                    activeTier = nextDown
                                    restartVideoSignal = true
                                    break
                                }
                            } else if (curFps >= 14) {
                                stableHealthyWindows++
                                if (stableHealthyWindows >= 6) {
                                    stableHealthyWindows = 0
                                    val nextUp = when (tier) {
                                        MirrorQuality.LOW -> MirrorQuality.MEDIUM
                                        MirrorQuality.MEDIUM -> if (!currentHost.startsWith("100.")) MirrorQuality.HIGH else null
                                        else -> null
                                    }
                                    if (nextUp != null) {
                                        activeTier = nextUp
                                        restartVideoSignal = true
                                        break
                                    }
                                }
                            }
                        }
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
            val tier = if (userQuality == MirrorQuality.AUTO) activeTier else userQuality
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
                    MirrorQuality.MEDIUM -> 2
                    else -> 4
                }
                val bmp = withContext(Dispatchers.Default) {
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeByteArray(png, 0, png.size, opts)?.asImageBitmap()
                }
                if (bmp != null) {
                    _fallbackBitmap.value = bmp
                    val kbps = ((png.size * 8.0) / elapsed).toInt()
                    val fps = (1000.0 / elapsed).toInt().coerceAtLeast(1)
                    if (userQuality == MirrorQuality.AUTO) {
                        activeTier = when {
                            elapsed > 1400L -> MirrorQuality.LOW
                            elapsed > 700L -> MirrorQuality.MEDIUM
                            else -> MirrorQuality.HIGH
                        }
                    }
                    _stats.value = _stats.value.copy(
                        activeTier = activeTier,
                        fps = fps,
                        kbps = kbps,
                        modeLabel = "Snapshot ${activeTier.label}",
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
            delay(if (tier == MirrorQuality.LOW) 220 else 60)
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
            if (Build.VERSION.SDK_INT >= 30) {
                fmt.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            val dec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            dec.configure(fmt, surf, null, 0)
            dec.start()
            codec = dec
        } catch (e: Exception) {
            releaseCodec()
            _stats.value = _stats.value.copy(error = "Video decoder err: ${e.message}")
        }
    }

    private fun feedAndRenderNal(dec: MediaCodec, nal: ByteArray, ptsUs: Long): Int {
        var rendered = 0
        try {
            val inIdx = dec.dequeueInputBuffer(8000L)
            if (inIdx >= 0) {
                val buf = dec.getInputBuffer(inIdx)
                if (buf != null) {
                    buf.clear()
                    buf.put(nal)
                    val flags = if ((nal[4].toInt() and 0x1F) == 5) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    dec.queueInputBuffer(inIdx, 0, nal.size, ptsUs, flags)
                }
            }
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
