package app.wakepanel

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("wakepanel", Context.MODE_PRIVATE)

    private fun get(key: String, def: String = "") = sp.getString(key, def) ?: def
    private fun put(key: String, value: String) = sp.edit().putString(key, value.trim()).apply()

    var tvIp: String
        get() = get("tvIp")
        set(v) = put("tvIp", v)
    var tvMac: String
        get() = get("tvMac")
        set(v) = put("tvMac", v)
    var tvClientKey: String
        get() = get("tvClientKey")
        set(v) = put("tvClientKey", v)

    var pcIp: String
        get() = get("pcIp")
        set(v) = put("pcIp", v)
    var pcMac: String
        get() = get("pcMac")
        set(v) = put("pcMac", v)
    var sshUser: String
        get() = get("sshUser", "deck")
        set(v) = put("sshUser", v)
    var sshPort: String
        get() = get("sshPort", "22")
        set(v) = put("sshPort", v)
    var sshPassword: String
        get() = sp.getString("sshPassword", "") ?: ""
        set(v) = sp.edit().putString("sshPassword", v).apply()
    var sleepCommand: String
        get() = get("sleepCommand", DEFAULT_SLEEP)
        set(v) = put("sleepCommand", v.ifBlank { DEFAULT_SLEEP })
    var sshPrivKey: String
        get() = sp.getString("sshPrivKey", "") ?: ""
        set(v) = sp.edit().putString("sshPrivKey", v).apply()
    var sshPubKey: String
        get() = get("sshPubKey")
        set(v) = put("sshPubKey", v)

    var broadcast: String
        get() = get("broadcast")
        set(v) = put("broadcast", v)
    var themeId: String
        get() = get("themeId", "slate")
        set(v) = put("themeId", v)
    var accentId: String
        get() = get("accentId", "teal")
        set(v) = put("accentId", v)
    /** Touchpad tab: "tv" or "pc". */
    var inputTarget: String
        get() = get("inputTarget", "tv")
        set(v) = put("inputTarget", v)
    /** 0 = Remote, 1 = Touchpad. */
    var lastTab: Int
        get() = sp.getInt("lastTab", 0)
        set(v) = sp.edit().putInt("lastTab", v).apply()
    var touchpadSpeed: Float
        get() = sp.getFloat("touchpadSpeed", 1.5f)
        set(v) = sp.edit().putFloat("touchpadSpeed", v).apply()
    var naturalScroll: Boolean
        get() = sp.getBoolean("naturalScroll", true)
        set(v) = sp.edit().putBoolean("naturalScroll", v).apply()
    var keepScreenOn: Boolean
        get() = sp.getBoolean("keepScreenOn", true)
        set(v) = sp.edit().putBoolean("keepScreenOn", v).apply()

    fun hdmiLabel(n: Int): String = get("hdmi$n").ifBlank { "HDMI $n" }
    fun hdmiLabelRaw(n: Int): String = get("hdmi$n")
    fun setHdmiLabel(n: Int, v: String) = put("hdmi$n", v)

    val sshPortInt: Int get() = sshPort.toIntOrNull() ?: 22
    val isConfigured: Boolean get() = tvIp.isNotBlank() || pcIp.isNotBlank()

    companion object {
        const val DEFAULT_SLEEP = "sudo -n systemctl suspend"
    }
}
