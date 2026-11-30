package app.wakepanel

import android.content.Context
import android.net.wifi.WifiManager
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** Wake-on-LAN magic packet sender. Call off the main thread. */
object Wol {

    fun parseMac(mac: String): ByteArray {
        val hex = mac.filter { it.isLetterOrDigit() }
        require(hex.length == 12 && hex.all { it in "0123456789abcdefABCDEF" }) {
            "Invalid MAC address: \"$mac\""
        }
        return ByteArray(6) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun send(context: Context, mac: String, targetIp: String, broadcast: String) {
        val m = parseMac(mac)
        val packet = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) packet[i] = 0xFF.toByte()
        for (r in 0 until 16) System.arraycopy(m, 0, packet, 6 + r * 6, 6)

        val targets = LinkedHashSet<String>()
        if (broadcast.isNotBlank()) targets += broadcast.trim()
        wifiBroadcast(context)?.let { targets += it }
        targets += "255.255.255.255"
        if (targetIp.isNotBlank()) targets += targetIp.trim()

        var sent = 0
        var lastError: Exception? = null
        DatagramSocket().use { sock ->
            sock.broadcast = true
            repeat(3) {
                for (t in targets) for (port in intArrayOf(9, 7)) {
                    try {
                        sock.send(DatagramPacket(packet, packet.size, InetAddress.getByName(t), port))
                        sent++
                    } catch (e: Exception) {
                        lastError = e
                    }
                }
            }
        }
        if (sent == 0) throw IOException("Could not send wake packet: ${lastError?.message}")
    }

    @Suppress("DEPRECATION")
    private fun wifiBroadcast(context: Context): String? {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return null
        val d = wm.dhcpInfo ?: return null
        if (d.ipAddress == 0 || d.netmask == 0) return null
        val b = (d.ipAddress and d.netmask) or d.netmask.inv()
        return "${b and 0xFF}.${(b shr 8) and 0xFF}.${(b shr 16) and 0xFF}.${(b ushr 24) and 0xFF}"
    }
}
