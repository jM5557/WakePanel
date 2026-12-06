package app.wakepanel

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

class SettingsActivity : Activity() {

    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())
    private val bg = Executors.newSingleThreadExecutor()
    private var accent = 0
    private var built = false

    private lateinit var tvIp: EditText
    private lateinit var tvMac: EditText
    private val hdmi = arrayOfNulls<EditText>(5)
    private lateinit var pcIp: EditText
    private lateinit var pcMac: EditText
    private lateinit var sshUser: EditText
    private lateinit var sshPort: EditText
    private lateinit var sshPassword: EditText
    private lateinit var sleepCmd: EditText
    private lateinit var broadcast: EditText
    private lateinit var keepOn: Switch
    private lateinit var speedBar: SeekBar
    private lateinit var natural: Switch
    private lateinit var sshResult: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        build()
    }

    /** (Re)build the whole screen; called again after a theme change. */
    private fun build() {
        val backdrop = Themes.backdrop(prefs)
        accent = Themes.accent(prefs).color
        window.statusBarColor = backdrop.base
        window.navigationBarColor = backdrop.base

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(32))
        }

        // Top app bar
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        bar.addView(iconButton(R.drawable.ic_back, accent, "Back") { save(); finish() },
            LinearLayout.LayoutParams(dp(44), dp(44)))
        bar.addView(TextView(this).apply {
            text = "Settings"
            textSize = 22f
            typeface = Ui.medium
            setTextColor(Ui.TEXT)
            setPadding(dp(14), 0, 0, 0)
        })
        col.addView(bar)

        // Appearance
        val look = section(col, "Appearance")
        look.addView(ThemePicker.build(this, prefs) { save(); build() })

        // TV
        val tvc = section(col, "Television")
        note(tvc, "On the TV: Settings → General → Devices → TV Management (or Network) → turn on \"Turn on via Wi-Fi\". Give the TV a fixed IP in your router.")
        tvIp = field(tvc, "IP address", prefs.tvIp, "192.168.1.50", IP_TYPE)
        tvMac = field(tvc, "MAC address (filled in after the first connection)", prefs.tvMac, "aa:bb:cc:dd:ee:ff")
        val labels = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (n in 1..4) {
            val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            hdmi[n] = field(cell, "HDMI $n label", prefs.hdmiLabelRaw(n), "HDMI $n")
            labels.addView(cell, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (n > 1) marginStart = dp(8) })
        }
        tvc.addView(labels)
        pill(tvc, "Re-pair TV") {
            prefs.tvClientKey = ""
            toast("Pairing cleared. Go back and accept the prompt on the TV.")
        }

        // PC
        val pcc = section(col, "Computer (SteamOS)")
        pcIp = field(pcc, "IP address", prefs.pcIp, "192.168.1.60", IP_TYPE)
        pcMac = field(pcc, "MAC address (wired port)", prefs.pcMac, "aa:bb:cc:dd:ee:ff")
        val sshRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val userCell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val portCell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sshUser = field(userCell, "SSH user", prefs.sshUser, "deck")
        sshPort = field(portCell, "Port", prefs.sshPort, "22", InputType.TYPE_CLASS_NUMBER)
        sshRow.addView(userCell, LinearLayout.LayoutParams(0, WRAP, 2f))
        sshRow.addView(portCell, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(8) })
        pcc.addView(sshRow)
        sshPassword = field(
            pcc, "SSH password (only needed once; clear it after installing the key)",
            prefs.sshPassword, "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        sleepCmd = field(pcc, "Sleep command", prefs.sleepCommand, Prefs.DEFAULT_SLEEP)
        pill(pcc, "1 · Install this tablet's SSH key", filled = true) { installKey() }
        pill(pcc, "2 · Test SSH and sleep permission") { testSsh() }
        pill(pcc, "Copy public key") { copyKey() }
        sshResult = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextColor(Ui.TEXT2)
            setTextIsSelectable(true)
            background = Ui.rounded(Ui.SURFACE, dpf(12f))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            visibility = View.GONE
        }
        pcc.addView(sshResult, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })

        // Touchpad
        val pad = section(col, "Touchpad")
        val speedLabel = TextView(this).apply {
            textSize = 12f
            typeface = Ui.medium
            setTextColor(Ui.TEXT2)
            setPadding(dp(4), dp(4), dp(4), dp(6))
        }
        pad.addView(speedLabel)
        speedBar = SeekBar(this).apply {
            max = 25 // 0.5x … 3.0x in 0.1 steps
            progress = ((prefs.touchpadSpeed - 0.5f) * 10).toInt().coerceIn(0, 25)
            if (Build.VERSION.SDK_INT >= 23) {
                progressTintList = ColorStateList.valueOf(accent)
                thumbTintList = ColorStateList.valueOf(accent)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    speedLabel.text = "Pointer speed: ${"%.1f".format(0.5f + p / 10f)}×"
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        speedLabel.text = "Pointer speed: ${"%.1f".format(0.5f + speedBar.progress / 10f)}×"
        pad.addView(speedBar, LinearLayout.LayoutParams(MATCH, WRAP))
        natural = Switch(this).apply {
            text = "Natural scrolling (content follows your fingers)"
            textSize = 15f
            setTextColor(Ui.TEXT)
            isChecked = prefs.naturalScroll
            if (Build.VERSION.SDK_INT >= 23) {
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                thumbTintList = ColorStateList(states, intArrayOf(accent, Ui.TEXT2))
                trackTintList = ColorStateList(states, intArrayOf(Ui.withAlpha(accent, 0.5f), Ui.OUTLINE))
            }
            setPadding(dp(4), dp(14), 0, dp(6))
        }
        pad.addView(natural, LinearLayout.LayoutParams(MATCH, WRAP))

        // Other
        val other = section(col, "Other")
        broadcast = field(other, "Wake-on-LAN broadcast address (optional)", prefs.broadcast, "auto, e.g. 192.168.1.255")
        keepOn = Switch(this).apply {
            text = "Keep screen on while the keypad is open"
            textSize = 15f
            setTextColor(Ui.TEXT)
            isChecked = prefs.keepScreenOn
            if (Build.VERSION.SDK_INT >= 23) {
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                thumbTintList = ColorStateList(states, intArrayOf(accent, Ui.TEXT2))
                trackTintList = ColorStateList(states, intArrayOf(Ui.withAlpha(accent, 0.5f), Ui.OUTLINE))
            }
            setPadding(dp(4), dp(14), 0, dp(6))
        }
        other.addView(keepOn, LinearLayout.LayoutParams(MATCH, WRAP))

        pill(col, "Done", filled = true) { save(); finish() }

        setContentView(ScrollView(this).apply {
            background = BackdropDrawable(backdrop)
            isFillViewport = true
            addView(col)
        })
        built = true
    }

    override fun onPause() {
        super.onPause()
        save()
    }

    override fun onDestroy() {
        super.onDestroy()
        bg.shutdown()
    }

    private fun save() {
        if (!built) return
        val newTvIp = tvIp.text.toString().trim()
        if (newTvIp != prefs.tvIp) prefs.tvClientKey = "" // different TV: pair again
        prefs.tvIp = newTvIp
        prefs.tvMac = tvMac.text.toString()
        for (n in 1..4) prefs.setHdmiLabel(n, hdmi[n]?.text?.toString().orEmpty())
        prefs.pcIp = pcIp.text.toString()
        prefs.pcMac = pcMac.text.toString()
        prefs.sshUser = sshUser.text.toString()
        prefs.sshPort = sshPort.text.toString()
        prefs.sshPassword = sshPassword.text.toString()
        prefs.sleepCommand = sleepCmd.text.toString()
        prefs.broadcast = broadcast.text.toString()
        prefs.keepScreenOn = keepOn.isChecked
        prefs.touchpadSpeed = 0.5f + speedBar.progress / 10f
        prefs.naturalScroll = natural.isChecked
    }

    private fun installKey() {
        save()
        if (prefs.pcIp.isBlank()) { show("Enter the PC IP address first."); return }
        if (prefs.sshPassword.isEmpty()) { show("Enter the SSH password first (set one on SteamOS with `passwd`)."); return }
        show("Generating key and connecting…")
        bg.execute {
            try {
                val pub = Ssh.ensureKey(prefs)
                val r = Ssh.exec(prefs, Ssh.installKeyCommand(pub))
                show(
                    if (r.output.contains("KEY_INSTALLED")) "Key installed. You can clear the password field now. Next: run the test."
                    else "Install failed (exit ${r.exit}): ${r.output}"
                )
            } catch (e: Exception) {
                show("SSH failed: ${e.message}\n\nIs sshd enabled on the PC? (sudo systemctl enable --now sshd)")
            }
        }
    }

    private fun testSsh() {
        save()
        if (prefs.pcIp.isBlank()) { show("Enter the PC IP address first."); return }
        show("Connecting…")
        bg.execute {
            try {
                val r = Ssh.exec(prefs, Ssh.CHECK_SLEEP_COMMAND)
                show(
                    when {
                        r.output.contains("SLEEP_OK") -> "SSH works and the PC allows sleep. All set."
                        r.output.contains("SLEEP_NOPERM") -> "SSH works, but sudo needs a password for suspend.\nOn the PC run:\n" +
                            "echo '${prefs.sshUser} ALL=(ALL) NOPASSWD: /usr/bin/systemctl suspend' | sudo tee /etc/sudoers.d/zz-wakepanel"
                        else -> "Unexpected reply (exit ${r.exit}): ${r.output}"
                    }
                )
            } catch (e: Exception) {
                show("SSH failed: ${e.message}")
            }
        }
    }

    private fun copyKey() {
        bg.execute {
            try {
                val pub = Ssh.ensureKey(prefs)
                main.post {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("ssh key", pub))
                    show("Copied. Add this line to ~/.ssh/authorized_keys on the PC:\n\n$pub")
                }
            } catch (e: Exception) {
                show("Key generation failed: ${e.message}")
            }
        }
    }

    // ---- Material-style building blocks -----------------------------------------------

    private fun section(parent: LinearLayout, title: String): LinearLayout {
        val c = card(title).apply { setPadding(dp(16), dp(16), dp(16), dp(16)) }
        parent.addView(c, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })
        return c
    }

    private fun note(parent: LinearLayout, s: String) {
        parent.addView(TextView(this).apply {
            text = s
            textSize = 13f
            setTextColor(Ui.TEXT2)
            setLineSpacing(0f, 1.15f)
            setPadding(dp(4), 0, dp(4), dp(4))
        })
    }

    private fun field(
        parent: LinearLayout, label: String, value: String, hint: String,
        type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
    ): EditText {
        parent.addView(TextView(this).apply {
            text = label
            textSize = 12f
            typeface = Ui.medium
            setTextColor(Ui.TEXT2)
            setPadding(dp(4), dp(12), dp(4), dp(6))
        })
        val r = dpf(12f)
        val e = EditText(this).apply {
            setText(value)
            this.hint = hint
            inputType = type
            setSingleLine(true)
            textSize = 16f
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.TEXT3)
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), Ui.rounded(Ui.SURFACE, r, dp(2), accent))
                addState(intArrayOf(), Ui.rounded(Ui.SURFACE, r, dp(1), Ui.OUTLINE))
            }
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        parent.addView(e, LinearLayout.LayoutParams(MATCH, WRAP))
        return e
    }

    /** Rounded "pill" button: tonal by default, filled for the primary action. */
    private fun pill(parent: LinearLayout, s: String, filled: Boolean = false, onClick: () -> Unit) {
        val r = dpf(999f)
        parent.addView(TextView(this).apply {
            text = s
            textSize = 15f
            typeface = Ui.medium
            gravity = Gravity.CENTER
            setTextColor(if (filled) Ui.ON_ACCENT else accent)
            background = Ui.ripple(
                Ui.rounded(if (filled) accent else Ui.withAlpha(accent, 0.14f), r),
                Ui.withAlpha(if (filled) android.graphics.Color.BLACK else accent, 0.25f), r,
            )
            setPadding(dp(20), dp(13), dp(20), dp(13))
            isClickable = true
            setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })
    }

    private fun show(s: String) = main.post {
        sshResult.visibility = View.VISIBLE
        sshResult.text = s
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        private const val IP_TYPE = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
    }
}
