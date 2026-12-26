package com.sarada.tvremote.direct

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import java.net.Inet4Address
import java.net.NetworkInterface

data class NetworkSnapshot(
    val tailscaleIp: String? = null,
    val lanIp: String? = null,
    val tailscaleInstalled: Boolean = false,
)

/**
 * Inspects local phone network interfaces to detect Tailscale VPN (100.64.0.0/10)
 * and home Wi-Fi LAN IPv4 addresses, plus explicit user-triggered ON/OFF and app launchers.
 */
object TailscaleHelper {
    private const val TAILSCALE_PKG = "com.tailscale.ipn"
    private const val TAILSCALE_RECEIVER = "com.tailscale.ipn.IPNReceiver"
    private const val ACTION_CONNECT_VPN = "com.tailscale.ipn.CONNECT_VPN"
    private const val ACTION_DISCONNECT_VPN = "com.tailscale.ipn.DISCONNECT_VPN"

    fun isTailscaleCgnatIp(host: String?): Boolean {
        val parts = host?.trim()?.split('.') ?: return false
        if (parts.size != 4) return false
        val a = parts[0].toIntOrNull() ?: return false
        val b = parts[1].toIntOrNull() ?: return false
        return a == 100 && b in 64..127
    }

    fun isTailscaleInstalled(context: Context): Boolean {
        val pm = context.packageManager
        val hasPkg = try {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(TAILSCALE_PKG, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(TAILSCALE_PKG, 0)
            }
            true
        } catch (_: Exception) {
            false
        }
        return hasPkg || (pm.getLaunchIntentForPackage(TAILSCALE_PKG) != null)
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

        return NetworkSnapshot(
            tailscaleIp = tsIp,
            lanIp = lanIp,
            tailscaleInstalled = (tsIp != null) || isTailscaleInstalled(context),
        )
    }

    /**
     * Sends a single deliberate broadcast to Tailscale's IPNReceiver on explicit user tap.
     * Never call from lifecycle callbacks (ON_RESUME/ON_STOP) to avoid IPNService state corruption.
     */
    fun sendVpnToggleBroadcast(context: Context, connect: Boolean): Boolean {
        return try {
            val action = if (connect) ACTION_CONNECT_VPN else ACTION_DISCONNECT_VPN
            val intent = Intent(action).apply {
                component = ComponentName(TAILSCALE_PKG, TAILSCALE_RECEIVER)
                setPackage(TAILSCALE_PKG)
            }
            val receivers = if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.queryBroadcastReceivers(
                    intent,
                    PackageManager.ResolveInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.queryBroadcastReceivers(intent, 0)
            }
            if (receivers.isEmpty()) return false
            context.sendBroadcast(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun openTailscaleApp(context: Context): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(TAILSCALE_PKG) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return true
    }

    fun openVpnSettings(context: Context): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_VPN_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
