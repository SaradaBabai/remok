package com.sarada.tvremote.direct

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

data class MagicPointerState(
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val overlayActive: Boolean = false,
    val tvWidth: Int = 1920,
    val tvHeight: Int = 1080,
    val cursorX: Float = 0.5f,
    val cursorY: Float = 0.5f,
    val airMouseEnabled: Boolean = true,
    val clutchPaused: Boolean = false,
    val hasGyroscope: Boolean = false,
    val sensitivity: Float = 1.0f,
    val statusText: String = "Connecting Magic Cursor...",
    val error: String? = null,
)

/**
 * High-precision LG Magic Remote style Air-Mouse + Trackpad + Scroll Wheel engine:
 * - Fuses TYPE_GYROSCOPE with TYPE_GRAVITY (or low-pass accelerometer) so left/right wrist
 *   aiming stays strictly horizontal regardless of how steeply you tilt the phone.
 * - Uses a deadzone + nonlinear acceleration curve (fine precision for small targets, fast sweep).
 * - Streams normalized 60Hz commands to `TvMediaAgent mouse` over a single persistent ADB stream.
 */
class MagicPointerEngine(
    private val context: Context,
    private val directAdb: DirectAdbClient,
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val gyroSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val accelSensor = if (gravitySensor == null) sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) else null

    private val _state = MutableStateFlow(
        MagicPointerState(hasGyroscope = gyroSensor != null)
    )
    val state: StateFlow<MagicPointerState> = _state.asStateFlow()

    private var scope: CoroutineScope? = null
    private var session: DirectAdbClient.AdbMultiplexSession? = null
    private var mouseStream: DirectAdbClient.AdbStream? = null
    private var sendJob: Job? = null
    private var watchJob: Job? = null

    private val commandQueue = Channel<String>(capacity = 64)

    // Gravity unit vector (defaults to phone held upright at ~45 deg)
    private var gx = 0f
    private var gy = 0.707f
    private var gz = 0.707f
    private var lastGyroNs = 0L

    @Volatile private var normX = 0.5f
    @Volatile private var normY = 0.5f
    private var lastSentX = -1f
    private var lastSentY = -1f

    fun start(host: String, port: Int = 5555) {
        stop()
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) {
            _state.value = _state.value.copy(
                connected = false,
                connecting = false,
                statusText = "Connect to TV first",
                error = "No TV host available.",
            )
            return
        }

        normX = 0.5f
        normY = 0.5f
        lastSentX = -1f
        lastSentY = -1f
        _state.value = _state.value.copy(
            connected = false,
            connecting = true,
            cursorX = 0.5f,
            cursorY = 0.5f,
            hasGyroscope = gyroSensor != null,
            statusText = "Connecting TV Pointer...",
            error = null,
        )

        registerSensors()

        val engineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope = engineScope
        engineScope.launch {
            try {
                val mux = directAdb.openDedicatedMultiplexSession(cleanHost, port)
                session = mux

                val dexBytes = context.assets.open("remok-agent.dex").use { it.readBytes() }
                mux.pushFileViaSync("/data/local/tmp/remok-agent.dex", dexBytes)

                val stream = try {
                    mux.openStream("exec:CLASSPATH=/data/local/tmp/remok-agent.dex app_process / TvMediaAgent mouse")
                } catch (_: Exception) {
                    mux.openStream("shell:stty raw -echo 2>/dev/null; CLASSPATH=/data/local/tmp/remok-agent.dex app_process / TvMediaAgent mouse")
                }
                mouseStream = stream

                // Wait for "OK:<w>:<h>:<overlay>\n" handshake from TvMediaAgent
                val hdrBuf = ByteArrayOutputStream()
                var readyLine: String? = null
                var errorLine: String? = null
                val deadline = System.currentTimeMillis() + 6000L
                while (System.currentTimeMillis() < deadline && isActive) {
                    val chunk = kotlinx.coroutines.withTimeoutOrNull(1400L) { stream.incoming.receiveCatching().getOrNull() }
                        ?: break
                    hdrBuf.write(chunk)
                    val s = hdrBuf.toString("UTF-8")
                    val lines = s.lines()
                    val okMatch = lines.firstOrNull { it.trim().startsWith("OK:") }
                    if (okMatch != null) {
                        readyLine = okMatch.trim()
                        break
                    }
                    val errMatch = lines.firstOrNull { it.trim().startsWith("ERR:") }
                    if (errMatch != null) {
                        errorLine = errMatch.trim()
                        break
                    }
                }

                if (readyLine == null || !readyLine.startsWith("OK:")) {
                    val msg = errorLine?.removePrefix("ERR:") ?: "TV pointer agent did not respond"
                    throw IllegalStateException(msg)
                }

                val parts = readyLine.split(':')
                val tvW = parts.getOrNull(1)?.toIntOrNull() ?: 1920
                val tvH = parts.getOrNull(2)?.toIntOrNull() ?: 1080
                val overlayReady = parts.getOrNull(3) == "1"

                _state.value = _state.value.copy(
                    connected = true,
                    connecting = false,
                    overlayActive = overlayReady,
                    tvWidth = tvW,
                    tvHeight = tvH,
                    statusText = if (overlayReady) {
                        if (gyroSensor != null) "TV Cursor Active ($tvW×$tvH)" else "Trackpad Cursor Active ($tvW×$tvH)"
                    } else {
                        if (gyroSensor != null) "TV Pointer Ready (No Overlay)" else "Trackpad Ready (No Overlay)"
                    },
                    error = null,
                )

                // Center pointer immediately
                sendLine("M 0.5000 0.5000")

                // Watch ADB stream lifecycle so disconnects surface immediately instead of stalling silently
                watchJob = launch {
                    for (chunk in stream.incoming) {
                        val txt = chunk.toString(Charsets.UTF_8).trim()
                        if (txt.startsWith("ERR:")) {
                            _state.value = _state.value.copy(
                                connected = false,
                                connecting = false,
                                overlayActive = false,
                                statusText = "Pointer disconnected",
                                error = txt.removePrefix("ERR:"),
                            )
                            break
                        }
                    }
                    if (_state.value.connected) {
                        _state.value = _state.value.copy(
                            connected = false,
                            connecting = false,
                            overlayActive = false,
                            statusText = "Pointer disconnected",
                            error = "TV pointer connection closed — tap Retry.",
                        )
                    }
                }

                // 60Hz rate-limited move sender + instant click/scroll channel
                sendJob = launch {
                    while (isActive && !mux.closed) {
                        while (true) {
                            val extra = commandQueue.tryReceive().getOrNull() ?: break
                            sendLine(extra)
                        }
                        val cx = normX
                        val cy = normY
                        if (abs(cx - lastSentX) >= 0.0011f || abs(cy - lastSentY) >= 0.0011f) {
                            lastSentX = cx
                            lastSentY = cy
                            sendLine(String.format(Locale.US, "M %.4f %.4f", cx, cy))
                        }
                        delay(16L)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val rawMsg = e.message?.trim().orEmpty()
                val friendly = when {
                    rawMsg.isEmpty() -> "TV offline or ADB unauthorized — connect TV & enable Network Debugging"
                    rawMsg.contains("ADB", ignoreCase = true) || rawMsg.contains("unauthor", ignoreCase = true) -> rawMsg
                    else -> "$rawMsg — verify TV is awake & ADB Network Debugging is ON"
                }
                _state.value = _state.value.copy(
                    connected = false,
                    connecting = false,
                    overlayActive = false,
                    statusText = "Pointer unavailable",
                    error = friendly,
                )
            }
        }
    }

    fun stop() {
        unregisterSensors()
        try { watchJob?.cancel() } catch (_: Exception) {}
        watchJob = null
        try { sendJob?.cancel() } catch (_: Exception) {}
        sendJob = null
        val s = mouseStream
        mouseStream = null
        if (s != null) {
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { s.write("Q\n".toByteArray(Charsets.UTF_8)) }
                runCatching { s.close() }
            }
        }
        try { session?.close() } catch (_: Exception) {}
        session = null
        try { scope?.cancel() } catch (_: Exception) {}
        scope = null
        _state.value = _state.value.copy(connected = false, connecting = false)
    }

    fun setAirMouseEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(airMouseEnabled = enabled)
        lastGyroNs = 0L
    }

    fun setClutchPaused(paused: Boolean) {
        _state.value = _state.value.copy(clutchPaused = paused)
        lastGyroNs = 0L
    }

    fun setSensitivity(value: Float) {
        _state.value = _state.value.copy(sensitivity = value.coerceIn(0.4f, 2.2f))
    }

    fun recenter() {
        normX = 0.5f
        normY = 0.5f
        lastSentX = -1f
        lastSentY = -1f
        _state.value = _state.value.copy(cursorX = 0.5f, cursorY = 0.5f)
        commandQueue.trySend("M 0.5000 0.5000")
    }

    fun moveRelative(dxNorm: Float, dyNorm: Float) {
        val nextX = (normX + dxNorm).coerceIn(0f, 1f)
        val nextY = (normY + dyNorm).coerceIn(0f, 1f)
        normX = nextX
        normY = nextY
        _state.value = _state.value.copy(cursorX = nextX, cursorY = nextY)
    }

    fun clickAtCursor() {
        val cx = normX
        val cy = normY
        commandQueue.trySend(String.format(Locale.US, "C %.4f %.4f", cx, cy))
    }

    fun dragStart() {
        commandQueue.trySend(String.format(Locale.US, "D %.4f %.4f", normX, normY))
    }

    fun dragMove(dxNorm: Float, dyNorm: Float) {
        val nextX = (normX + dxNorm).coerceIn(0f, 1f)
        val nextY = (normY + dyNorm).coerceIn(0f, 1f)
        normX = nextX
        normY = nextY
        _state.value = _state.value.copy(cursorX = nextX, cursorY = nextY)
        commandQueue.trySend(String.format(Locale.US, "G %.4f %.4f", nextX, nextY))
    }

    fun dragEnd() {
        commandQueue.trySend(String.format(Locale.US, "U %.4f %.4f", normX, normY))
    }

    fun scrollWheel(dySteps: Float) {
        commandQueue.trySend(String.format(Locale.US, "S %.4f %.4f %.2f", normX, normY, dySteps))
    }

    private suspend fun sendLine(cmd: String) {
        val stream = mouseStream ?: return
        runCatching {
            stream.write((cmd + "\n").toByteArray(Charsets.UTF_8))
        }
    }

    private fun registerSensors() {
        val sm = sensorManager ?: return
        lastGyroNs = 0L
        gyroSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        gravitySensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        accelSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    private fun unregisterSensors() {
        sensorManager?.unregisterListener(this)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_GRAVITY -> {
                val len = sqrt(event.values[0] * event.values[0] + event.values[1] * event.values[1] + event.values[2] * event.values[2])
                if (len > 1f) {
                    gx = event.values[0] / len
                    gy = event.values[1] / len
                    gz = event.values[2] / len
                }
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]
                val lx = gx * 0.85f + ax * 0.15f
                val ly = gy * 0.85f + ay * 0.15f
                val lz = gz * 0.85f + az * 0.15f
                val len = sqrt(lx * lx + ly * ly + lz * lz)
                if (len > 1f) {
                    gx = lx / len
                    gy = ly / len
                    gz = lz / len
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                val st = _state.value
                if (!st.airMouseEnabled || st.clutchPaused) {
                    lastGyroNs = event.timestamp
                    return
                }
                val prevNs = lastGyroNs
                lastGyroNs = event.timestamp
                if (prevNs == 0L) return
                val dt = ((event.timestamp - prevNs) * 1e-9f).coerceIn(0f, 0.05f)
                if (dt <= 0f) return

                val wx = event.values[0]
                val wy = event.values[1]
                val wz = event.values[2]

                // World-vertical yaw rate projected onto normalized gravity vector
                val yawRate = wx * gx + wy * gy + wz * gz
                val pitchRate = wx

                val sens = st.sensitivity * 0.62f
                val dx = -shapeAngularRate(yawRate) * dt * sens
                val dy = -shapeAngularRate(pitchRate) * dt * sens * 1.45f

                if (dx != 0f || dy != 0f) {
                    val nx = (normX + dx).coerceIn(0f, 1f)
                    val ny = (normY + dy).coerceIn(0f, 1f)
                    normX = nx
                    normY = ny
                    _state.value = _state.value.copy(cursorX = nx, cursorY = ny)
                }
            }
        }
    }

    private fun shapeAngularRate(rate: Float): Float {
        val mag = abs(rate)
        val deadzone = 0.028f
        if (mag <= deadzone) return 0f
        val effective = mag - deadzone
        return sign(rate) * effective.pow(1.18f)
    }
}
