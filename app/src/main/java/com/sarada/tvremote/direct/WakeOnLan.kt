package com.sarada.tvremote.direct

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Sends standard Wake-on-LAN (UDP magic packet) to wake an Android TV from standby on LAN.
 */
object WakeOnLan {
    private const val PREFS = "tv_remote_prefs"
    private const val KEY_MAC = "tv_wol_mac"

    fun normalizeMac(raw: String): String {
        val hex = raw.trim().uppercase().replace(Regex("[^0-9A-F]"), "")
        if (hex.length != 12) return ""
        return hex.chunked(2).joinToString(":")
    }

    fun savedMac(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MAC, "").orEmpty()

    fun saveMac(context: Context, rawMac: String): String {
        val norm = if (rawMac.isBlank()) "" else normalizeMac(rawMac)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MAC, norm).apply()
        return norm
    }

    suspend fun sendMagicPacket(mac: String, tvHost: String? = null) = withContext(Dispatchers.IO) {
        val clean = normalizeMac(mac)
        require(clean.isNotEmpty()) { "Invalid MAC address. Format: AA:BB:CC:DD:EE:FF" }
        val macBytes = clean.split(':').map { it.toInt(16).toByte() }.toByteArray()
        val packetBytes = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) packetBytes[i] = 0xFF.toByte()
        for (i in 0 until 16) System.arraycopy(macBytes, 0, packetBytes, 6 + i * 6, 6)

        val targets = linkedSetOf("255.255.255.255")
        val hostParts = tvHost?.trim()?.split('.')
        if (hostParts?.size == 4 && !TailscaleHelper.isTailscaleCgnatIp(tvHost)) {
            targets.add("${hostParts[0]}.${hostParts[1]}.${hostParts[2]}.255")
        }

        DatagramSocket().use { socket ->
            socket.broadcast = true
            for (bcast in targets) {
                val addr = InetAddress.getByName(bcast)
                for (port in listOf(9, 7)) {
                    socket.send(DatagramPacket(packetBytes, packetBytes.size, addr, port))
                }
            }
        }
    }
}
