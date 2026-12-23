package com.sarada.tvremote.direct

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket

/**
 * Lightweight single-file HTTP media server running on the phone so photos, videos,
 * and audio can be cast directly to Android TV over ADB without needing a PC.
 */
class LocalMediaCastServer(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    @Volatile private var currentUri: Uri? = null
    @Volatile private var currentMime: String = "video/*"
    @Volatile private var currentSize: Long = -1L

    fun startForUri(uri: Uri, mimeType: String, bindHostIp: String): String {
        stop()
        currentUri = uri
        currentMime = mimeType.ifBlank { "application/octet-stream" }
        currentSize = try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        } catch (_: Exception) {
            -1L
        }

        val ss = ServerSocket(0)
        serverSocket = ss
        val port = ss.localPort
        scope.launch {
            while (!ss.isClosed) {
                try {
                    val client = ss.accept()
                    launch { handleClient(client) }
                } catch (_: Exception) {
                    break
                }
            }
        }
        return "http://$bindHostIp:$port/media"
    }

    private fun handleClient(sock: Socket) {
        sock.use { s ->
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
            val reqLine = reader.readLine() ?: return
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
            }
            val uri = currentUri
            val out = s.getOutputStream()
            if (uri == null) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                return
            }
            val hdr = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: ").append(currentMime).append("\r\n")
                if (currentSize > 0) append("Content-Length: ").append(currentSize).append("\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(hdr.toByteArray(Charsets.ISO_8859_1))
            if (!reqLine.startsWith("HEAD ")) {
                context.contentResolver.openInputStream(uri)?.use { inp ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
            out.flush()
        }
    }

    fun stop() {
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
    }
}
