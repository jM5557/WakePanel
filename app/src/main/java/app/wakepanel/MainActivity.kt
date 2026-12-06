package app.wakepanel

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import kotlin.math.min

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var tv: LgTv
    private lateinit var pc: PcInput
    private var touchpad: TouchpadPanel? = null
    private var inputStatus = ""
    private var lastPointerMove = 0L
    private val okMapper by lazy { PointerMapper(prefs, resources.displayMetrics.density) }
    private var tvChip: StatusChip? = null
    private var pcChip: StatusChip? = null
    private var lastTv = "TV: …"
    private var lastPc = "PC: …"
    private var accent = 0
    private val main = Handler(Looper.getMainLooper())
    private val bg = Executors.newCachedThreadPool()

    private class Key(
        val label: String?,
        val icon: Int = 0,
        val style: KeyStyle = KeyStyle.NORMAL,
        val repeat: Boolean = false,
        val custom: (() -> View)? = null,
        val action: () -> Unit,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        tv = LgTv(prefs) { s -> setTvStatus(s) }
        pc = PcInput(prefs) { s -> inputStatus = s; touchpad?.setStatus(s) }
        if (savedInstanceState == null && !prefs.isConfigured) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        buildUi()
        applyWindowFlags()
        main.post(poller)
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacks(poller)
        tv.disconnect()
        pc.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        bg.shutdown()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyWindowFlags()
    }

    /** Every 15 s: reconnect to the TV if needed and check whether the PC is awake. */
    private val poller = object : Runnable {
        override fun run() {
            if (prefs.tvIp.isNotBlank() && !tv.isConnected) tv.connect()
            if (prefs.tvIp.isBlank()) setTvStatus("TV: not set up")
            checkPc()
            main.postDelayed(this, 15_000)
        }
    }

    private fun checkPc() {
        val ip = prefs.pcIp
        if (ip.isBlank()) { setPcStatus("PC: not set up"); return }
        val port = prefs.sshPortInt
        bg.execute {
            val up = try {
                Socket().use { it.connect(InetSocketAddress(ip, port), 800) }
                true
            } catch (e: Exception) {
                false
            }
            main.post { setPcStatus(if (up) "PC: awake" else "PC: asleep") }
        }
    }

    // ---- status chips -----------------------------------------------------------

    private fun setTvStatus(s: String) {
        lastTv = s
        val text = s.removePrefix("TV: ").replaceFirstChar { it.uppercase() }
        val color = when {
            s.endsWith("connected") && !s.contains("disconnected") -> accent
            s.contains("connecting") || s.contains("waking") || s.contains("accept") || s.contains("…") -> Ui.WARN
            s.contains("not set up") -> Ui.TEXT3
            else -> Ui.ERROR
        }
        tvChip?.set("TV · $text", color)
    }

    private fun setPcStatus(s: String) {
        lastPc = s
        val text = s.removePrefix("PC: ").replaceFirstChar { it.uppercase() }
        val color = when {
            s.contains("awake") -> accent
            s.contains("…") || s.contains("waking") -> Ui.WARN
            else -> Ui.TEXT3
        }
        pcChip?.set("PC · $text", color)
    }

    // ---- actions ------------------------------------------------------------------

    private fun tvOn() {
        val mac = prefs.tvMac
        if (mac.isBlank()) {
            toast("TV MAC unknown. Connect once while the TV is on (it's saved automatically), or enter it in settings.")
            return
        }
        bg.execute {
            try {
                Wol.send(this, mac, prefs.tvIp, prefs.broadcast)
                main.post { setTvStatus("TV: waking…"); tv.pollConnect() }
            } catch (e: Exception) {
                toast(e.message ?: "Wake failed")
            }
        }
    }

    private fun wakePc() {
        val mac = prefs.pcMac
        if (mac.isBlank()) { toast("Set the PC MAC address in settings"); return }
        bg.execute {
            try {
                Wol.send(this, mac, prefs.pcIp, prefs.broadcast)
                main.post { setPcStatus("PC: waking…") }
                main.postDelayed({ checkPc() }, 8000)
                main.postDelayed({ checkPc() }, 20000)
            } catch (e: Exception) {
                toast(e.message ?: "Wake failed")
            }
        }
    }

    private fun sleepPc() {
        if (prefs.pcIp.isBlank()) { toast("Set the PC IP address in settings"); return }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setMessage("Put the PC to sleep?")
            .setPositiveButton("Sleep") { _, _ ->
                bg.execute {
                    try {
                        val r = Ssh.exec(prefs, prefs.sleepCommand)
                        if (r.exit == 0 || r.exit == -1) {
                            toast("PC going to sleep")
                            main.postDelayed({ checkPc() }, 5000)
                        } else {
                            toast("Sleep failed (exit ${r.exit}): ${r.output.take(200)}")
                        }
                    } catch (e: Exception) {
                        toast("SSH failed: ${e.message}")
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- UI ---------------------------------------------------------------------------

    private fun buildUi() {
        val backdrop = Themes.backdrop(prefs)
        accent = Themes.accent(prefs).color
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        val tvCard = keyCard("Television", listOf(listOf(
            Key("On", R.drawable.ic_power, KeyStyle.TONAL) { tvOn() },
            Key("Off", R.drawable.ic_power, KeyStyle.DANGER) { tv.powerOff() },
            Key("Home", R.drawable.ic_home) { tv.button("HOME") },
        )))
        val volumeCard = keyCard("Volume", listOf(listOf(
            Key(null, R.drawable.ic_volume_down, repeat = true) { tv.button("VOLUMEDOWN") },
            Key(null, R.drawable.ic_volume_off) { tv.button("MUTE") },
            Key(null, R.drawable.ic_volume_up, repeat = true) { tv.button("VOLUMEUP") },
        )))
        val inputsCard = keyCard("Inputs", listOf((1..4).map { n ->
            Key(prefs.hdmiLabel(n), R.drawable.ic_hdmi) { tv.hdmi(n) }
        }))
        val navCard = keyCard("Navigate", listOf(
            listOf(
                Key(null, R.drawable.ic_back) { tv.button("BACK") },
                Key(null, R.drawable.ic_up, repeat = true) { tv.button("UP") },
                Key(null, R.drawable.ic_tune) { tv.button("MENU") },
            ),
            listOf(
                Key(null, R.drawable.ic_left, repeat = true) { tv.button("LEFT") },
                Key("OK", custom = { okPad() }) { tv.button("ENTER") },
                Key(null, R.drawable.ic_right, repeat = true) { tv.button("RIGHT") },
            ),
            listOf(
                Key(null, R.drawable.ic_play) { tv.button("PLAY") },
                Key(null, R.drawable.ic_down, repeat = true) { tv.button("DOWN") },
                Key(null, R.drawable.ic_pause) { tv.button("PAUSE") },
            ),
        ))
        val pcCard = keyCard("Computer", listOf(listOf(
            Key("Wake", R.drawable.ic_bolt, KeyStyle.TONAL) { wakePc() },
            Key("Sleep", R.drawable.ic_bedtime) { sleepPc() },
        )))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = BackdropDrawable(backdrop)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }

        tvChip = StatusChip(this)
        pcChip = StatusChip(this)
        root.addView(header(land), LinearLayout.LayoutParams(MATCH, WRAP))
        if (!land) {
            val chips = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, dp(6))
            }
            chips.addView(tvChip, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
            chips.addView(pcChip, LinearLayout.LayoutParams(WRAP, WRAP))
            root.addView(chips)
            root.addView(tabs(stretch = true), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(4) })
        }
        setTvStatus(lastTv)
        setPcStatus(lastPc)

        val body = LinearLayout(this).apply {
            orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        if (prefs.lastTab == 1) {
            val panel = TouchpadPanel(this, prefs, tv, pc, accent, inputStatus) {
                inputStatus = ""
                buildUi()
            }
            touchpad = panel
            body.addView(panel.build(land), LinearLayout.LayoutParams(MATCH, MATCH))
        } else if (land) {
            touchpad = null
            val left = column(listOf(tvCard to 1, volumeCard to 1, inputsCard to 1, pcCard to 1))
            val right = column(listOf(navCard to 3))
            body.addView(left, LinearLayout.LayoutParams(0, MATCH, 1f).apply { marginEnd = dp(10) })
            body.addView(right, LinearLayout.LayoutParams(0, MATCH, 1f))
        } else {
            touchpad = null
            listOf(tvCard to 1, volumeCard to 1, inputsCard to 1, navCard to 3, pcCard to 1).forEach { (c, rows) ->
                body.addView(c, cardParams(rows))
            }
        }
        root.addView(body, LinearLayout.LayoutParams(MATCH, 0, 1f))
        setContentView(root)
    }

    private fun header(land: Boolean): View {
        val h = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, 0, 0)
        }
        val clock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        clock.addView(TextClock(this).apply {
            format12Hour = "h:mm"
            format24Hour = "HH:mm"
            textSize = if (land) 38f else 46f
            typeface = Ui.light
            letterSpacing = -0.02f
            includeFontPadding = false
            setTextColor(accent)
        })
        clock.addView(TextClock(this).apply {
            format12Hour = "EEEE, MMMM d"
            format24Hour = "EEEE, MMMM d"
            textSize = 14f
            typeface = Ui.regular
            setTextColor(Ui.TEXT2)
        })
        h.addView(clock, LinearLayout.LayoutParams(0, WRAP, 1f))

        if (land) {
            h.addView(tvChip, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
            h.addView(pcChip, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(12) })
            h.addView(tabs(stretch = false), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(12) })
        }
        val size = dp(46)
        h.addView(iconButton(R.drawable.ic_palette, accent, "Theme") { showThemeDialog() },
            LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(8) })
        h.addView(iconButton(R.drawable.ic_settings, accent, "Settings") {
            startActivity(Intent(this, SettingsActivity::class.java))
        }, LinearLayout.LayoutParams(size, size))
        return h
    }

    /** Remote / Touchpad switch. */
    private fun tabs(stretch: Boolean) = segmented(
        listOf("Remote" to R.drawable.ic_remote, "Touchpad" to R.drawable.ic_mouse),
        prefs.lastTab, accent, stretch,
    ) { i ->
        prefs.lastTab = i
        if (i == 0) pc.stop()
        buildUi()
    }

    private fun keyCard(title: String, rows: List<List<Key>>): LinearLayout {
        val c = card(title)
        rows.forEachIndexed { i, row ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEachIndexed { j, k ->
                r.addView(makeKey(k), LinearLayout.LayoutParams(0, MATCH, 1f).apply {
                    if (j > 0) marginStart = dp(8)
                })
            }
            c.addView(r, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { if (i > 0) topMargin = dp(8) })
        }
        return c
    }

    private fun column(cards: List<Pair<LinearLayout, Int>>) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        cards.forEach { (c, rows) -> addView(c, cardParams(rows)) }
    }

    /** Card height ∝ number of key rows (+ a bit for the title). */
    private fun cardParams(rows: Int) = LinearLayout.LayoutParams(MATCH, 0, rows + 0.45f).apply {
        bottomMargin = dp(10)
    }

    private fun makeKey(k: Key): View {
        k.custom?.let { return it() }
        val v = KeyView(this, k.label, k.icon, k.style, accent)
        if (k.repeat) {
            v.setOnTouchListener(RepeatListener(k.action))
        } else {
            v.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                k.action()
            }
        }
        return v
    }

    /**
     * The d-pad's OK key is also a mini-touchpad for the TV: drag moves the TV pointer, two fingers
     * scroll, tap is OK (or a click right after pointing), two-finger tap is Back.
     */
    private fun okPad(): View = TouchpadView(this, "OK", object : TouchpadView.Listener {
        override fun onMove(dx: Float, dy: Float) = okMapper.move(dx, dy) { x, y ->
            tv.pointerMove(x, y)
            lastPointerMove = SystemClock.uptimeMillis()
        }

        override fun onScroll(dy: Float) = okMapper.scrollSteps(dy) { tv.pointerScroll(it) }

        override fun onTap() {
            if (SystemClock.uptimeMillis() - lastPointerMove < POINTER_CLICK_WINDOW_MS) tv.pointerClick()
            else tv.button("ENTER")
        }

        override fun onTwoFingerTap() = tv.button("BACK")
    }, fillColor = accent, caption = "drag to point")

    private fun showThemeDialog() {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        fun content(): View = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(Ui.PAPER, dpf(28f), dp(1), Ui.DIVIDER)
            setPadding(dp(20), dp(20), dp(20), dp(16))
            addView(TextView(this@MainActivity).apply {
                text = "Theme"
                textSize = 20f
                typeface = Ui.medium
                setTextColor(Ui.TEXT)
                setPadding(dp(4), 0, 0, dp(16))
            })
            addView(ThemePicker.build(this@MainActivity, prefs) {
                buildUi()
                applyWindowFlags()
                d.setContentView(content())
            })
        }
        d.setContentView(content())
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.show()
        val width = min(resources.displayMetrics.widthPixels - dp(32), dp(560))
        d.window?.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
    }

    /** Fires once on press, then repeats while held (volume, arrows). */
    private inner class RepeatListener(private val action: () -> Unit) : View.OnTouchListener {
        private val tick = object : Runnable {
            override fun run() {
                action()
                main.postDelayed(this, 130)
            }
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.drawableHotspotChanged(e.x, e.y)
                    v.isPressed = true
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    action()
                    main.postDelayed(tick, 450)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    main.removeCallbacks(tick)
                    if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                }
            }
            return true
        }
    }

    @Suppress("DEPRECATION")
    private fun applyWindowFlags() {
        if (prefs.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
    }

    private fun toast(msg: String) = main.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }

    companion object {
        private const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        /** A tap this soon after moving the pointer clicks where the pointer is. */
        private const val POINTER_CLICK_WINDOW_MS = 4000L
    }
}
