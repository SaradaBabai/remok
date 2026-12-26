package com.sarada.tvremote.direct

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.net.Inet4Address
import java.net.NetworkInterface

data class NetworkSnapshot(
    val tailscaleIp: String? = null,
    val lanIp: String? = null,
    val tailscaleInstalled: Boolean = false,
)

/**
 * Inspects local phone network interfaces to auto-detect Tailscale VPN (100.64.0.0/10)
 * and home Wi-Fi LAN IPv4 addresses, plus helpers to open the official Tailscale app.
 */
object TailscaleHelper {
    private const val TAILSCALE_PKG = "com.tailscale.ipn"

    fun isTailscaleCgnatIp(host: String?): Boolean {
        val parts = host?.trim()?.split('.') ?: return false
        if (parts.size != 4) return false
        val a = parts[0].toIntOrNull() ?: return false
        val b = parts[1].toIntOrNull() ?: return false
        return a == 100 && b in 64..127
    }

    fun inspect(context: Context): NetworkSnapshot {
        var tsIp: String? = null
        var lanIp: String? = null
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                    val ip = addr.hostAddress ?: continue
                    if (isTailscaleCgnatIp(ip)) {
                        tsIp = ip
                    } else if (
                        !iface.name.startsWith("rmnet") &&
                        !iface.name.startsWith("ccmni") &&
                        (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172."))
                    ) {
                        if (lanIp == null) lanIp = ip
                    }
                }
            }
        } catch (_: Exception) {}

        val installed = try {
            context.packageManager.getPackageInfo(TAILSCALE_PKG, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: Exception) {
            false
        }

        return NetworkSnapshot(
            tailscaleIp = tsIp,
            lanIp = lanIp,
            tailscaleInstalled = installed,
        )
    }

    fun openTailscaleApp(context: Context): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(TAILSCALE_PKG) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return true
    }

    /**
     * Triggers Tailscale VPN ON via its official broadcast receiver without leaving Remok.
     */
    fun connectVpn(context: Context): Boolean = sendTailscaleAction(context, "com.tailscale.ipn.CONNECT_VPN")

    /**
     * Triggers Tailscale VPN OFF via its official broadcast receiver.
     */
    fun disconnectVpn(context: Context): Boolean = sendTailscaleAction(context, "com.tailscale.ipn.DISCONNECT_VPN")

    private fun sendTailscaleAction(context: Context, action: String): Boolean {
        return try {
            val intent = Intent(action).apply {
                setPackage(TAILSCALE_PKG)
                component = ComponentName(TAILSCALE_PKG, "com.tailscale.ipn.IPNReceiver")
            }
            context.sendBroadcast(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
