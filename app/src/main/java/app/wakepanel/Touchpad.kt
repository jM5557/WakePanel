package app.wakepanel

import android.app.Activity
import android.content.Context
import android.graphics.drawable.StateListDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Touch surface: one finger moves, tap clicks, two fingers scroll, two-finger tap = secondary.
 */
class TouchpadView(
    context: Context,
    hint: String,
    private val listener: Listener,
    /** Non-null: draw as a filled key with [hint] as its label (the d-pad's OK mini-touchpad). */
    fillColor: Int? = null,
    caption: String? = null,
) : FrameLayout(context) {

    interface Listener {
        fun onMove(dx: Float, dy: Float)
        fun onScroll(dy: Float)
        fun onTap()
        fun onTwoFingerTap()
    }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var lastX = 0f
    private var lastY = 0f
    private var downTime = 0L
    private var travelled = 0f
    private var moved = false
    private var maxPointers = 0

    init {
        if (fillColor != null) {
            background = Ui.rounded(fillColor, context.dpf(18f))
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            col.addView(TextView(context).apply {
                text = hint
                textSize = 18f
                typeface = Ui.medium
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextColor(Ui.ON_ACCENT)
            })
            if (caption != null) {
                col.addView(TextView(context).apply {
                    text = caption
                    textSize = 10f
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setTextColor(Ui.withAlpha(Ui.ON_ACCENT, 0.6f))
                    setPadding(0, context.dp(3), 0, 0)
                })
            }
            addView(col, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        } else {
            background = Ui.rounded(Ui.SURFACE, context.dpf(24f), context.dp(1), Ui.DIVIDER)
            addHint(context, hint)
        }
    }

    private fun addHint(context: Context, hint: String) {
        addView(TextView(context).apply {
            text = hint
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Ui.TEXT3)
            setLineSpacing(0f, 1.3f)
            setPadding(context.dp(24), 0, context.dp(24), 0)
        }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                alpha = 0.82f
                lastX = e.x
                lastY = e.y
                downTime = e.eventTime
                travelled = 0f
                moved = false
                maxPointers = 1
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                maxPointers = maxOf(maxPointers, e.pointerCount)
                centroid(e, -1)
            }
            MotionEvent.ACTION_POINTER_UP -> centroid(e, e.actionIndex)
            MotionEvent.ACTION_MOVE -> {
                val px = lastX
                val py = lastY
                centroid(e, -1)
                val dx = lastX - px
                val dy = lastY - py
                travelled += abs(dx) + abs(dy)
                if (travelled > slop) moved = true
                if (moved) {
                    if (e.pointerCount >= 2) listener.onScroll(dy) else listener.onMove(dx, dy)
                }
            }
            MotionEvent.ACTION_CANCEL -> alpha = 1f
            MotionEvent.ACTION_UP -> {
                alpha = 1f
                if (!moved && e.eventTime - downTime < 300) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (maxPointers >= 2) listener.onTwoFingerTap() else listener.onTap()
                }
            }
        }
        return true
    }

    /** Average position of the fingers, leaving out [skip] (the one being lifted). */
    private fun centroid(e: MotionEvent, skip: Int) {
        var sx = 0f
        var sy = 0f
        var n = 0
        for (i in 0 until e.pointerCount) {
            if (i == skip) continue
            sx += e.getX(i)
            sy += e.getY(i)
            n++
        }
        if (n > 0) {
            lastX = sx / n
            lastY = sy / n
        }
    }
}

/** Finger movement → pointer units: speed setting, gentle acceleration, natural scrolling. */
class PointerMapper(private val prefs: Prefs, private val density: Float) {
    private var remX = 0f
    private var remY = 0f
    private var scrollAcc = 0f

    fun move(dx: Float, dy: Float, out: (Int, Int) -> Unit) {
        val ddx = dx / density
        val ddy = dy / density
        val gain = prefs.touchpadSpeed * (1f + min(hypot(ddx, ddy) / 12f, 1.5f))
        remX += ddx * gain
        remY += ddy * gain
        val ix = remX.toInt()
        val iy = remY.toInt()
        if (ix == 0 && iy == 0) return
        remX -= ix
        remY -= iy
        out(ix, iy)
    }

    /** PC: whole wheel notches. Natural scrolling = content follows the fingers. */
    fun scrollNotches(dy: Float, out: (Int) -> Unit) {
        scrollAcc += (if (prefs.naturalScroll) 1f else -1f) * dy / density
        val notches = (scrollAcc / 18f).toInt()
        if (notches != 0) {
            scrollAcc -= notches * 18f
            out(notches)
        }
    }

    /** TV: pixel steps (positive = page down). */
    fun scrollSteps(dy: Float, out: (Int) -> Unit) {
        scrollAcc += (if (prefs.naturalScroll) 1f else -1f) * dy / density
        val step = (-scrollAcc).toInt()
        if (step != 0) {
            scrollAcc += step
            out(step)
        }
    }
}

/** The Touchpad tab: target switch (TV / PC), live typing, special keys, touch surface, buttons. */
class TouchpadPanel(
    private val act: Activity,
    private val prefs: Prefs,
    private val tv: LgTv,
    private val pc: PcInput,
    private val accent: Int,
    initialStatus: String,
    private val onTargetChanged: () -> Unit,
) {
    private var status: TextView? = null
    private var lastStatus = initialStatus
    private val mapper = PointerMapper(prefs, act.resources.displayMetrics.density)
    private val isPc get() = prefs.inputTarget == "pc"

    fun setStatus(s: String) {
        lastStatus = s
        status?.text = s
    }

    fun build(land: Boolean): View {
        val target = act.segmented(
            listOf("TV" to R.drawable.ic_tv, "PC" to R.drawable.ic_computer),
            if (isPc) 1 else 0, accent, stretch = false,
        ) { i ->
            prefs.inputTarget = if (i == 1) "pc" else "tv"
            if (i == 0) pc.stop()
            onTargetChanged()
        }
        status = TextView(act).apply {
            textSize = 13f
            setTextColor(Ui.TEXT2)
            maxLines = 2
            text = lastStatus.ifBlank {
                if (isPc) "Connects to the PC when you start" else "To type, open a text field on the TV"
            }
        }
        val hint = if (isPc) "Drag to move · Tap to click\nTwo fingers to scroll · Two-finger tap to right-click"
        else "Drag to move the TV pointer · Tap to click\nTwo fingers to scroll · Two-finger tap for Back"
        val pad = TouchpadView(act, hint, padListener)
        val gap = act.dp(10)

        if (!land) {
            val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            val top = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(target)
            top.addView(status, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = act.dp(12) })
            col.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))
            col.addView(textRow(), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = gap })
            col.addView(specialKeys(rows = 1), LinearLayout.LayoutParams(MATCH, act.dp(48)).apply { topMargin = gap })
            col.addView(pad, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = gap })
            col.addView(mouseButtons(), LinearLayout.LayoutParams(MATCH, act.dp(64)).apply { topMargin = gap; bottomMargin = gap })
            return col
        }

        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val left = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        left.addView(pad, LinearLayout.LayoutParams(MATCH, 0, 1f))
        left.addView(mouseButtons(), LinearLayout.LayoutParams(MATCH, act.dp(60)).apply { topMargin = gap; bottomMargin = gap })
        val right = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        right.addView(target, LinearLayout.LayoutParams(WRAP, WRAP))
        right.addView(status, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = act.dp(8) })
        right.addView(textRow(), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = gap })
        right.addView(specialKeys(rows = 2), LinearLayout.LayoutParams(MATCH, act.dp(108)).apply { topMargin = gap })
        row.addView(left, LinearLayout.LayoutParams(0, MATCH, 3f).apply { marginEnd = act.dp(14) })
        row.addView(right, LinearLayout.LayoutParams(0, MATCH, 2f))
        return row
    }

    // ---- pointer -----------------------------------------------------------------------

    private val padListener = object : TouchpadView.Listener {
        override fun onMove(dx: Float, dy: Float) =
            mapper.move(dx, dy) { x, y -> if (isPc) pc.move(x, y) else tv.pointerMove(x, y) }

        override fun onScroll(dy: Float) =
            if (isPc) mapper.scrollNotches(dy) { pc.scroll(it) } else mapper.scrollSteps(dy) { tv.pointerScroll(it) }

        override fun onTap() = if (isPc) pc.click("L") else tv.pointerClick()
        override fun onTwoFingerTap() = if (isPc) pc.click("R") else tv.button("BACK")
    }

    private fun mouseButtons(): View {
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val left = KeyView(act, if (isPc) "Left" else "Click", 0, KeyStyle.TONAL, accent)
        val right = KeyView(act, if (isPc) "Right" else "Back", 0, KeyStyle.NORMAL, accent)
        if (isPc) {
            // Held down = button held, so you can drag (select text, move windows).
            left.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.drawableHotspotChanged(e.x, e.y)
                        v.isPressed = true
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        pc.button("L", true)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.isPressed = false
                        pc.button("L", false)
                        if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                    }
                }
                true
            }
            right.setOnClickListener { haptic(it); pc.click("R") }
        } else {
            left.setOnClickListener { haptic(it); tv.pointerClick() }
            right.setOnClickListener { haptic(it); tv.button("BACK") }
        }
        row.addView(left, LinearLayout.LayoutParams(0, MATCH, 1f))
        row.addView(right, LinearLayout.LayoutParams(0, MATCH, 1f).apply { marginStart = act.dp(10) })
        return row
    }

    // ---- keyboard -----------------------------------------------------------------------

    private fun typeText(s: String) = if (isPc) pc.type(s) else tv.insertText(s)
    private fun deleteChars(n: Int) = if (isPc) repeat(n) { pc.key("BACKSPACE") } else tv.deleteChars(n)
    private fun enter() = if (isPc) pc.key("ENTER") else tv.sendEnter()

    private fun textRow(): View {
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val r = act.dpf(999f)
        var suppress = false
        val field = EditText(act).apply {
            hint = if (isPc) "Type on the PC…" else "Type on the TV…"
            setSingleLine(true)
            // No suggestions/autocorrect, so every keystroke arrives as it is typed.
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEND or
                EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                EditorInfo.IME_FLAG_NO_FULLSCREEN
            textSize = 16f
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.TEXT3)
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), Ui.rounded(Ui.SURFACE, r, act.dp(2), accent))
                addState(intArrayOf(), Ui.rounded(Ui.SURFACE, r, act.dp(1), Ui.OUTLINE))
            }
            setPadding(act.dp(18), act.dp(12), act.dp(18), act.dp(12))
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
            override fun afterTextChanged(s: Editable) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
                if (suppress) return
                if (before > 0) deleteChars(before)
                if (count > 0) typeText(s.subSequence(start, start + count).toString())
            }
        })
        val clear = {
            suppress = true
            field.setText("")
            suppress = false
        }
        field.setOnEditorActionListener { _, _, _ ->
            enter()
            clear()
            true
        }
        row.addView(field, LinearLayout.LayoutParams(0, WRAP, 1f))
        val size = act.dp(46)
        row.addView(act.iconButton(R.drawable.ic_keyboard, accent, "Show keyboard") {
            field.requestFocus()
            val imm = act.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
        }, LinearLayout.LayoutParams(size, size).apply { marginStart = act.dp(8) })
        row.addView(act.iconButton(R.drawable.ic_close, accent, "Clear text box") { clear() },
            LinearLayout.LayoutParams(size, size).apply { marginStart = act.dp(8) })
        return row
    }

    private class Special(val label: String?, val icon: Int, val action: () -> Unit)

    private fun specialKeys(rows: Int): View {
        val keys = if (isPc) listOf(
            Special("Esc", 0) { pc.key("ESC") },
            Special(null, R.drawable.ic_tab) { pc.key("TAB") },
            Special(null, R.drawable.ic_backspace) { pc.key("BACKSPACE") },
            Special(null, R.drawable.ic_enter) { pc.key("ENTER") },
            Special(null, R.drawable.ic_left) { pc.key("LEFT") },
            Special(null, R.drawable.ic_up) { pc.key("UP") },
            Special(null, R.drawable.ic_down) { pc.key("DOWN") },
            Special(null, R.drawable.ic_right) { pc.key("RIGHT") },
        ) else listOf(
            Special(null, R.drawable.ic_back) { tv.button("BACK") },
            Special(null, R.drawable.ic_home) { tv.button("HOME") },
            Special(null, R.drawable.ic_backspace) { tv.deleteChars(1) },
            Special(null, R.drawable.ic_enter) { tv.sendEnter() },
            Special(null, R.drawable.ic_left) { tv.button("LEFT") },
            Special(null, R.drawable.ic_up) { tv.button("UP") },
            Special(null, R.drawable.ic_down) { tv.button("DOWN") },
            Special(null, R.drawable.ic_right) { tv.button("RIGHT") },
        )
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        keys.chunked((keys.size + rows - 1) / rows).forEachIndexed { ri, chunk ->
            val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEachIndexed { i, k ->
                val v = KeyView(act, k.label, k.icon, KeyStyle.NORMAL, accent, compact = true)
                v.contentDescription = k.label ?: act.resources.getResourceEntryName(k.icon).removePrefix("ic_")
                v.setOnClickListener { haptic(it); k.action() }
                r.addView(v, LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (i > 0) marginStart = act.dp(6) })
            }
            col.addView(r, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { if (ri > 0) topMargin = act.dp(6) })
        }
        return col
    }

    private fun haptic(v: View) = v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)

    companion object {
        private const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
    }
}
