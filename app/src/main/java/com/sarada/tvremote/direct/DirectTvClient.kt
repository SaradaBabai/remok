package com.sarada.tvremote.direct

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.sarada.tvremote.data.DiscoveredTv
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

data class DirectTvState(
    val state: String = "disconnected", // disconnected | connecting | pairing | connected
    val tvName: String? = null,
    val host: String? = null,
    val isOn: Boolean? = null,
    val currentApp: String? = null,
    val volumeLevel: Int? = null,
    val volumeMax: Int? = null,
    val muted: Boolean? = null,
    val lastError: String? = null,
    val discovered: List<DiscoveredTv> = emptyList(),
)

class NeedsDirectPairingException(message: String) : Exception(message)

/** Direct Phone -> Android TV Remote v2 client (works even when the PC is completely OFF). */
class DirectTvClient(private val context: Context) {
    private val prefs = context.getSharedPreferences("tv_remote_prefs", Context.MODE_PRIVATE)
    private val certStore = DirectCertStore(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(
        DirectTvState(
            tvName = prefs.getString("direct_tv_name", null),
            host = prefs.getString("direct_tv_host", null),
        )
    )
    val state: StateFlow<DirectTvState> = _state.asStateFlow()

    private var remoteSocket: SSLSocket? = null
    private var remoteOut: OutputStream? = null
    private var readerJob: Job? = null

    private var pairingSocket: SSLSocket? = null
    private var pairingOut: OutputStream? = null
    private var pairingIn: InputStream? = null
    private var pairingServerCert: X509Certificate? = null
    private var pairingHost: String? = null

    private var imeCounter: Long = 0L
    private var imeFieldCounter: Long = 0L
    private var hasImeCounter = false
    private var hasImeFieldCounter = false

    private val nsdManager: NsdManager? = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    var savedHost: String?
        get() = prefs.getString("direct_tv_host", null)
        set(value) { prefs.edit().putString("direct_tv_host", value).apply() }

    var savedName: String?
        get() = prefs.getString("direct_tv_name", null)
        set(value) { prefs.edit().putString("direct_tv_name", value).apply() }

    fun startDiscovery() {
        val mgr = nsdManager ?: return
        stopDiscovery()
        val foundMap = linkedMapOf<String, DiscoveredTv>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                mgr.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(si: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(si: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        val addr = si.host
                        val ip = if (addr is Inet4Address) addr.hostAddress else addr?.hostAddress
                        if (!ip.isNullOrBlank() && "." in ip) {
                            synchronized(foundMap) {
                                foundMap[ip] = DiscoveredTv(
                                    name = si.serviceName ?: ip,
                                    host = ip,
                                    port = if (si.port > 0) si.port else 6466,
                                )
                                _state.value = _state.value.copy(discovered = foundMap.values.toList())
                            }
                        }
                    }
                })
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = listener
        try {
            mgr.discoverServices("_androidtvremote2._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {}
    }

    fun stopDiscovery() {
        val mgr = nsdManager ?: return
        discoveryListener?.let {
            try { mgr.stopServiceDiscovery(it) } catch (_: Exception) {}
        }
        discoveryListener = null
    }

    suspend fun connectOrPair(host: String, name: String? = null) = withContext(Dispatchers.IO) {
        val cleanHost = host.trim()
        val displayName = name ?: savedName ?: cleanHost
        _state.value = _state.value.copy(
            state = "connecting",
            host = cleanHost,
            tvName = displayName,
            lastError = null,
        )
        try {
            connectDirect(cleanHost, displayName)
        } catch (_: NeedsDirectPairingException) {
            startPairing(cleanHost, displayName)
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                state = "disconnected",
                lastError = "Direct TV connect failed: ${e.message}",
            )
            throw e
        }
    }

    suspend fun connectIfSaved() {
        val host = savedHost ?: return
        if (_state.value.state == "connected" || _state.value.state == "pairing") return
        try {
            connectDirect(host, savedName ?: host)
        } catch (_: NeedsDirectPairingException) {
            // Wait for user to tap Connect/Pair
            _state.value = _state.value.copy(state = "disconnected")
        } catch (_: Exception) {
            _state.value = _state.value.copy(state = "disconnected")
        }
    }

    private suspend fun connectDirect(host: String, name: String) = withContext(Dispatchers.IO) {
        disconnectRemoteOnly()
        val identity = certStore.getOrCreateIdentity()
        val ssl = certStore.createSslContext(identity)
        val timeoutMs = if (TailscaleHelper.isTailscaleCgnatIp(host)) 9000 else 5000

        var socket: SSLSocket? = null
        var lastConnErr: Exception? = null
        for (attempt in 0..1) {
            val s = (ssl.socketFactory.createSocket() as SSLSocket)
            try {
                s.connect(InetSocketAddress(host, 6466), timeoutMs)
                s.soTimeout = 10000
                s.startHandshake()
                socket = s
                break
            } catch (e: SSLException) {
                try { s.close() } catch (_: Exception) {}
                throw NeedsDirectPairingException("Pairing needed: ${e.message}")
            } catch (e: Exception) {
                try { s.close() } catch (_: Exception) {}
                lastConnErr = e
                if (attempt == 0 && TailscaleHelper.isTailscaleCgnatIp(host)) {
                    delay(500)
                }
            }
        }
        val connectedSocket = socket ?: throw (lastConnErr ?: Exception("Unable to connect to $host"))
        val input = connectedSocket.inputStream
        val output = connectedSocket.outputStream
        var started = false
        val desiredFeatures = 1L or 2L or 4L or 32L or 64L or 512L // PING | KEY | IME | POWER | VOLUME | APP_LINK

        try {
            while (!started) {
                val frame = ProtoWire.readLengthDelimitedFrame(input)
                    ?: throw NeedsDirectPairingException("TV closed connection before handshake (needs pairing).")
                if (frame.isEmpty()) continue
                val fields = ProtoWire.parseFields(frame)
                for (f in fields) {
                    when (f.field) {
                        1 -> { // remote_configure
                            val cfgFields = ProtoWire.parseFields(f.bytes)
                            val supported = cfgFields.firstOrNull { it.field == 1 }?.varint ?: desiredFeatures
                            val active = desiredFeatures and supported
                            ProtoWire.writeLengthDelimitedFrame(output, ProtoWire.remoteConfigure(active))
                        }
                        2 -> { // remote_set_active
                            ProtoWire.writeLengthDelimitedFrame(output, ProtoWire.remoteSetActive(desiredFeatures))
                        }
                        8 -> { // remote_ping_request
                            val pingVal = ProtoWire.parseFields(f.bytes).firstOrNull { it.field == 1 }?.varint ?: 0L
                            ProtoWire.writeLengthDelimitedFrame(output, ProtoWire.remotePingResponse(pingVal))
                        }
                        40 -> { // remote_start
                            val onVal = ProtoWire.parseFields(f.bytes).firstOrNull { it.field == 1 }?.varint ?: 0L
                            _state.value = _state.value.copy(isOn = onVal != 0L)
                            started = true
                        }
                        else -> handleRemoteField(f)
                    }
                }
            }
        } catch (e: NeedsDirectPairingException) {
            try { connectedSocket.close() } catch (_: Exception) {}
            throw e
        } catch (e: SSLException) {
            try { connectedSocket.close() } catch (_: Exception) {}
            throw NeedsDirectPairingException("Pairing required: ${e.message}")
        } catch (e: Exception) {
            try { connectedSocket.close() } catch (_: Exception) {}
            throw NeedsDirectPairingException("Direct handshake interrupted (${e.message})")
        }

        connectedSocket.soTimeout = 0
        remoteSocket = connectedSocket
        remoteOut = output
        savedHost = host
        savedName = name
        _state.value = _state.value.copy(
            state = "connected",
            host = host,
            tvName = name,
            lastError = null,
        )

        readerJob = scope.launch {
            try {
                while (true) {
                    val frame = ProtoWire.readLengthDelimitedFrame(input) ?: break
                    if (frame.isEmpty()) continue
                    val fields = ProtoWire.parseFields(frame)
                    for (f in fields) {
                        if (f.field == 8) {
                            val pingVal = ProtoWire.parseFields(f.bytes).firstOrNull { it.field == 1 }?.varint ?: 0L
                            synchronized(this@DirectTvClient) {
                                remoteOut?.let { ProtoWire.writeLengthDelimitedFrame(it, ProtoWire.remotePingResponse(pingVal)) }
                            }
                        } else {
                            handleRemoteField(f)
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                if (_state.value.state == "connected") {
                    _state.value = _state.value.copy(state = "disconnected")
                }
            }
        }
    }

    private fun handleRemoteField(f: ProtoWire.WireField) {
        when (f.field) {
            20 -> { // remote_ime_key_inject
                val sub = ProtoWire.parseFields(f.bytes)
                sub.firstOrNull { it.field == 1 }?.let { appInfo ->
                    val af = ProtoWire.parseFields(appInfo.bytes)
                    val cnt = af.firstOrNull { it.field == 1 }?.varint ?: 0L
                    val pkgBytes = af.firstOrNull { it.field == 12 }?.bytes
                    val pkg = pkgBytes?.toString(Charsets.UTF_8)
                    if (!pkg.isNullOrBlank()) {
                        _state.value = _state.value.copy(currentApp = pkg)
                    }
                    imeCounter = cnt
                    hasImeCounter = cnt != 0L
                }
                sub.firstOrNull { it.field == 2 }?.let { tfs ->
                    val tf = ProtoWire.parseFields(tfs.bytes)
                    val fc = tf.firstOrNull { it.field == 1 }?.varint ?: 0L
                    imeFieldCounter = fc
                    hasImeFieldCounter = fc != 0L
                }
            }
            22 -> { // remote_ime_show_request
                val sub = ProtoWire.parseFields(f.bytes)
                sub.firstOrNull { it.field == 2 }?.let { tfs ->
                    val tf = ProtoWire.parseFields(tfs.bytes)
                    imeFieldCounter = tf.firstOrNull { it.field == 1 }?.varint ?: imeFieldCounter
                    hasImeFieldCounter = true
                }
            }
            21 -> { // remote_ime_batch_edit
                val sub = ProtoWire.parseFields(f.bytes)
                if (!hasImeCounter) {
                    imeCounter = sub.firstOrNull { it.field == 1 }?.varint ?: imeCounter
                }
                if (!hasImeFieldCounter) {
                    imeFieldCounter = sub.firstOrNull { it.field == 2 }?.varint ?: imeFieldCounter
                }
            }
            40 -> { // remote_start
                val onVal = ProtoWire.parseFields(f.bytes).firstOrNull { it.field == 1 }?.varint ?: 0L
                _state.value = _state.value.copy(isOn = onVal != 0L)
            }
            50 -> { // remote_set_volume_level
                val sub = ProtoWire.parseFields(f.bytes)
                val vMax = sub.firstOrNull { it.field == 6 }?.varint?.toInt()
                val vLvl = sub.firstOrNull { it.field == 7 }?.varint?.toInt()
                val vMute = sub.firstOrNull { it.field == 8 }?.varint?.let { it != 0L }
                _state.value = _state.value.copy(volumeLevel = vLvl, volumeMax = vMax, muted = vMute)
            }
        }
    }

    suspend fun startPairing(host: String, name: String? = null) = withContext(Dispatchers.IO) {
        disconnect()
        val identity = certStore.getOrCreateIdentity()
        val ssl = certStore.createSslContext(identity)
        val socket = (ssl.socketFactory.createSocket() as SSLSocket)
        socket.connect(InetSocketAddress(host, 6467), 6000)
        socket.soTimeout = 10000
        socket.startHandshake()

        val serverCert = socket.session.peerCertificates.firstOrNull() as? X509Certificate
            ?: throw IllegalStateException("No TV TLS certificate received.")
        val input = socket.inputStream
        val output = socket.outputStream

        ProtoWire.writeLengthDelimitedFrame(output, ProtoWire.outerPairingRequest("TV Remote (Phone)"))

        var configAcked = false
        while (!configAcked) {
            val frame = ProtoWire.readLengthDelimitedFrame(input)
                ?: throw IllegalStateException("TV closed pairing connection.")
            val fields = ProtoWire.parseFields(frame)
            val statusVal = fields.firstOrNull { it.field == 2 }?.varint ?: 200L
            if (statusVal != 200L) {
                throw IllegalStateException("TV pairing status error: $statusVal")
            }
            when {
                fields.any { it.field == 11 } -> // pairing_request_ack
                    ProtoWire.writeLengthDelimitedFrame(output, ProtoWire.outerOptionsHexInput())
                fields.any { it.field == 20 } -> // options
                    ProtoWire.writeLengthDelimitedFrame(output, ProtoWire.outerConfigHexInput())
                fields.any { it.field == 31 } -> // configuration_ack
                    configAcked = true
            }
        }

        pairingSocket = socket
        pairingIn = input
        pairingOut = output
        pairingServerCert = serverCert
        pairingHost = host
        _state.value = _state.value.copy(
            state = "pairing",
            host = host,
            tvName = name ?: host,
            lastError = null,
        )
    }

    suspend fun finishPairing(pin: String) = withContext(Dispatchers.IO) {
        val socket = pairingSocket ?: throw IllegalStateException("No active pairing session.")
        val input = pairingIn ?: throw IllegalStateException("Pairing stream closed.")
        val output = pairingOut ?: throw IllegalStateException("Pairing stream closed.")
        val serverCert = pairingServerCert ?: throw IllegalStateException("Missing TV certificate.")
        val host = pairingHost ?: throw IllegalStateException("Missing TV host.")

        val clean = pin.trim().uppercase()
        if (clean.length != 6 || !clean.all { it in '0'..'9' || it in 'A'..'F' }) {
            throw IllegalArgumentException("Pairing code must be 6 hex characters (e.g. A1B2C3).")
        }

        val identity = certStore.getOrCreateIdentity()
        val (cMod, cExp) = DirectCertStore.modulusAndExponent(identity.certificate)
        val (sMod, sExp) = DirectCertStore.modulusAndExponent(serverCert)
        val suffixBytes = clean.substring(2).chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        val digest = MessageDigest.getInstance("SHA-256").apply {
            update(cMod)
            update(cExp)
            update(sMod)
            update(sExp)
            update(suffixBytes)
        }.digest()

        val expectedFirstByte = clean.substring(0, 2).toInt(16).toByte()
        if (digest[0] != expectedFirstByte) {
            throw IllegalArgumentException("Incorrect pairing code — check your TV screen.")
        }

        ProtoWire.writeLengthDelimitedFrame(output, ProtoWire.outerSecret(digest))
        val ackFrame = ProtoWire.readLengthDelimitedFrame(input)
            ?: throw IllegalStateException("TV cancelled pairing.")
        val ackFields = ProtoWire.parseFields(ackFrame)
        val statusVal = ackFields.firstOrNull { it.field == 2 }?.varint ?: 200L
        if (statusVal != 200L || ackFields.none { it.field == 41 }) {
            throw IllegalStateException("TV rejected pairing secret (status $statusVal).")
        }

        try { socket.close() } catch (_: Exception) {}
        pairingSocket = null
        pairingIn = null
        pairingOut = null
        pairingServerCert = null

        // Small pause so the TV releases the pairing session before connecting to 6466
        delay(250)
        connectDirect(host, _state.value.tvName ?: host)
    }

    suspend fun sendKey(keycode: String, direction: Int = 3) = withContext(Dispatchers.IO) {
        val code = ProtoWire.KEY_CODES[keycode.uppercase()]
            ?: throw IllegalArgumentException("Unsupported keycode: $keycode")
        sendPayload(ProtoWire.remoteKeyInject(code, direction))
    }

    suspend fun sendText(text: String) = withContext(Dispatchers.IO) {
        sendPayload(ProtoWire.remoteImeText(text, imeCounter, imeFieldCounter))
    }

    suspend fun launchApp(target: String) = withContext(Dispatchers.IO) {
        sendPayload(ProtoWire.remoteAppLink(target.trim()))
    }

    private suspend fun sendPayload(payload: ByteArray) {
        if (_state.value.state != "connected" || remoteOut == null) {
            val host = savedHost ?: throw IllegalStateException("Connect to your TV first.")
            connectOrPair(host, savedName)
        }
        val out = remoteOut ?: throw IllegalStateException("TV is not connected.")
        try {
            synchronized(this) {
                ProtoWire.writeLengthDelimitedFrame(out, payload)
            }
        } catch (e: Exception) {
            // Reconnect once if idle socket closed
            val host = savedHost ?: throw e
            connectDirect(host, savedName ?: host)
            val freshOut = remoteOut ?: throw e
            synchronized(this) {
                ProtoWire.writeLengthDelimitedFrame(freshOut, payload)
            }
        }
    }

    private fun disconnectRemoteOnly() {
        readerJob?.cancel()
        readerJob = null
        try { remoteSocket?.close() } catch (_: Exception) {}
        remoteSocket = null
        remoteOut = null
    }

    fun disconnect() {
        disconnectRemoteOnly()
        try { pairingSocket?.close() } catch (_: Exception) {}
        pairingSocket = null
        pairingIn = null
        pairingOut = null
        _state.value = _state.value.copy(state = "disconnected", isOn = null, currentApp = null)
    }
}
