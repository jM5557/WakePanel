package app.wakepanel

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Material (MUI dark) tokens shared by every screen. */
object Ui {
    val TEXT = Color.parseColor("#EEF2F6")
    val TEXT2 = withAlpha(TEXT, 0.64f)
    val TEXT3 = withAlpha(TEXT, 0.38f)
    val SURFACE = withAlpha(Color.WHITE, 0.06f)
    val CARD = withAlpha(Color.WHITE, 0.035f)
    val DIVIDER = withAlpha(Color.WHITE, 0.08f)
    val OUTLINE = withAlpha(Color.WHITE, 0.16f)
    val PAPER = Color.parseColor("#141922")
    val ERROR = Color.parseColor("#FF8A80")
    val WARN = Color.parseColor("#FFC857")
    val ON_ACCENT = Color.parseColor("#0B0E13")

    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val light: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    fun withAlpha(color: Int, alpha: Float): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24)

    fun rounded(color: Int, radius: Float, strokePx: Int = 0, strokeColor: Int = 0) =
        GradientDrawable().apply {
            cornerRadius = radius
            setColor(color)
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }

    fun oval(color: Int, strokePx: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        if (strokePx > 0) setStroke(strokePx, strokeColor)
    }

    /** Ripple on top of [content], clipped to a rounded rect (or oval). */
    fun ripple(content: Drawable, rippleColor: Int, radius: Float, isOval: Boolean = false): RippleDrawable {
        val mask = if (isOval) oval(Color.WHITE) else rounded(Color.WHITE, radius)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

/** Small all-caps section label ("overline" in Material). */
fun Context.overline(text: String) = TextView(this).apply {
    this.text = text.uppercase()
    textSize = 11f
    letterSpacing = 0.12f
    typeface = Ui.medium
    setTextColor(Ui.TEXT2)
    setPadding(dp(4), 0, dp(4), dp(8))
}

/** Rounded translucent card with an overline title; add rows to it. */
fun Context.card(title: String?): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = Ui.rounded(Ui.CARD, dpf(22f), dp(1), Ui.DIVIDER)
    setPadding(dp(10), dp(if (title == null) 10 else 12), dp(10), dp(10))
    if (title != null) addView(overline(title))
}

/** Circular icon button (header actions, back arrow). */
fun Context.iconButton(icon: Int, accent: Int, description: String, onClick: () -> Unit) = ImageView(this).apply {
    setImageResource(icon)
    setColorFilter(Ui.TEXT)
    contentDescription = description
    scaleType = ImageView.ScaleType.CENTER_INSIDE
    setPadding(dp(11), dp(11), dp(11), dp(11))
    background = Ui.ripple(Ui.oval(Ui.SURFACE, dp(1), Ui.DIVIDER), Ui.withAlpha(accent, 0.3f), 0f, isOval = true)
    isClickable = true
    setOnClickListener { onClick() }
}

/** Material segmented button: one option selected, tinted with the accent. */
fun Context.segmented(
    options: List<Pair<String, Int>>,
    selected: Int,
    accent: Int,
    stretch: Boolean,
    onSelect: (Int) -> Unit,
): LinearLayout {
    val pill = dpf(999f)
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        background = Ui.rounded(Ui.SURFACE, pill, dp(1), Ui.DIVIDER)
        setPadding(dp(4), dp(4), dp(4), dp(4))
    }
    options.forEachIndexed { i, (label, icon) ->
        val sel = i == selected
        val fg = if (sel) accent else Ui.TEXT2
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            contentDescription = label
            setPadding(dp(14), dp(8), dp(16), dp(8))
            background = Ui.ripple(
                Ui.rounded(if (sel) Ui.withAlpha(accent, 0.18f) else Color.TRANSPARENT, pill),
                Ui.withAlpha(accent, 0.25f), pill,
            )
            setOnClickListener { if (!sel) onSelect(i) }
        }
        if (icon != 0) {
            item.addView(ImageView(this).apply {
                setImageResource(icon)
                setColorFilter(fg)
            }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })
        }
        item.addView(TextView(this).apply {
            text = label
            textSize = 14f
            typeface = Ui.medium
            setTextColor(fg)
            maxLines = 1
        })
        row.addView(
            item,
            if (stretch) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            else LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
    }
    return row
}

enum class KeyStyle { NORMAL, TONAL, DANGER, FILLED }

/** A keypad key: Material icon and/or label on a rounded surface with ripple. */
class KeyView(
    context: Context,
    label: String?,
    icon: Int,
    style: KeyStyle,
    accent: Int,
    compact: Boolean = false,
) : LinearLayout(context) {
    private var iconView: ImageView? = null
    private var labelView: TextView? = null
    private val iconPx: Int
    private val gapPx = context.dp(8)

    init {
        // Icon and label sit side by side (Material button style), so short rows never clip them.
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        contentDescription = label
        setPadding(context.dp(10), 0, context.dp(10), 0)
        val (fill, fg) = when (style) {
            KeyStyle.NORMAL -> Pair(Ui.SURFACE, Ui.TEXT)
            KeyStyle.TONAL -> Pair(Ui.withAlpha(accent, 0.16f), accent)
            KeyStyle.DANGER -> Pair(Ui.withAlpha(Ui.ERROR, 0.14f), Ui.ERROR)
            KeyStyle.FILLED -> Pair(accent, Ui.ON_ACCENT)
        }
        val r = context.dpf(if (compact) 14f else 18f)
        val stroke = if (style == KeyStyle.NORMAL) context.dp(1) else 0
        val rippleColor = if (style == KeyStyle.FILLED) Ui.withAlpha(Color.BLACK, 0.22f) else Ui.withAlpha(accent, 0.28f)
        background = Ui.ripple(Ui.rounded(fill, r, stroke, Ui.DIVIDER), rippleColor, r)

        iconPx = context.dp(if (compact) 22 else if (label == null) 32 else 24)
        if (icon != 0) {
            iconView = ImageView(context).apply {
                setImageResource(icon)
                setColorFilter(fg)
            }
            addView(iconView, LayoutParams(iconPx, iconPx))
        }
        if (label != null) {
            labelView = TextView(context).apply {
                text = label
                setTextColor(fg)
                textSize = if (compact) 14f else if (icon == 0) 18f else 16f
                typeface = Ui.medium
                gravity = Gravity.CENTER
                maxLines = 1
                includeFontPadding = false
                ellipsize = TextUtils.TruncateAt.END
                if (icon != 0) setPadding(gapPx, 0, 0, 0)
            }
            addView(labelView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
    }

    /** Too narrow for icon + label (e.g. four HDMI keys on a phone)? Show the label alone. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val iv = iconView ?: return
        val lv = labelView ?: return
        val need = paddingLeft + paddingRight + iconPx + gapPx + lv.paint.measureText(lv.text.toString())
        val show = w >= need
        if ((iv.visibility == View.VISIBLE) != show) {
            post {
                iv.visibility = if (show) View.VISIBLE else View.GONE
                lv.setPadding(if (show) gapPx else 0, 0, 0, 0)
            }
        }
    }
}

/** Status pill: colored dot + text. */
class StatusChip(context: Context) : LinearLayout(context) {
    private val dot = View(context)
    private val label = TextView(context)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.rounded(Ui.SURFACE, context.dpf(999f), context.dp(1), Ui.DIVIDER)
        setPadding(context.dp(12), context.dp(7), context.dp(14), context.dp(7))
        addView(dot, LayoutParams(context.dp(8), context.dp(8)).apply { marginEnd = context.dp(8) })
        label.textSize = 13f
        label.typeface = Ui.medium
        label.setTextColor(Ui.TEXT)
        label.maxLines = 1
        addView(label)
    }

    fun set(text: String, color: Int) {
        label.text = text
        dot.background = Ui.oval(color)
    }
}

/** Background swatches + accent circles. Calls [onChange] after saving a choice. */
object ThemePicker {
    fun build(ctx: Context, prefs: Prefs, onChange: () -> Unit): View {
        val accent = Themes.accent(prefs).color
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        col.addView(ctx.overline("Background"))
        val bgRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val currentBg = Themes.backdrop(prefs).id
        for (b in Themes.backdrops) {
            val selected = b.id == currentBg
            val item = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(ctx.dp(4), 0, ctx.dp(4), 0)
                isClickable = true
                setOnClickListener { prefs.themeId = b.id; onChange() }
            }
            val ring = FrameLayout(ctx).apply {
                background = Ui.rounded(
                    Color.TRANSPARENT, ctx.dpf(16f), ctx.dp(2),
                    if (selected) accent else Color.TRANSPARENT,
                )
                setPadding(ctx.dp(3), ctx.dp(3), ctx.dp(3), ctx.dp(3))
            }
            val swatch = FrameLayout(ctx).apply {
                background = BackdropDrawable(b, ctx.dpf(12f))
                foreground = Ui.ripple(Ui.rounded(Color.TRANSPARENT, ctx.dpf(12f), ctx.dp(1), Ui.OUTLINE), Ui.withAlpha(accent, 0.3f), ctx.dpf(12f))
            }
            if (selected) {
                swatch.addView(ImageView(ctx).apply {
                    setImageResource(R.drawable.ic_check)
                    setColorFilter(Color.WHITE)
                }, FrameLayout.LayoutParams(ctx.dp(22), ctx.dp(22), Gravity.CENTER))
            }
            ring.addView(swatch, FrameLayout.LayoutParams(ctx.dp(68), ctx.dp(46)))
            item.addView(ring)
            item.addView(TextView(ctx).apply {
                text = b.label
                textSize = 12f
                typeface = if (selected) Ui.medium else Ui.regular
                setTextColor(if (selected) Ui.TEXT else Ui.TEXT2)
                setPadding(0, ctx.dp(4), 0, ctx.dp(4))
            })
            bgRow.addView(item)
        }
        col.addView(HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(bgRow)
        })

        col.addView(ctx.overline("Accent").apply { setPadding(ctx.dp(4), ctx.dp(16), ctx.dp(4), ctx.dp(8)) })
        val accRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val currentAcc = Themes.accent(prefs).id
        for (a in Themes.accents) {
            val selected = a.id == currentAcc
            val dot = FrameLayout(ctx).apply {
                background = Ui.ripple(
                    Ui.oval(a.color, ctx.dp(if (selected) 3 else 0), Ui.withAlpha(Color.WHITE, 0.85f)),
                    Ui.withAlpha(Color.BLACK, 0.25f), 0f, isOval = true,
                )
                contentDescription = a.label
                isClickable = true
                setOnClickListener { prefs.accentId = a.id; onChange() }
            }
            if (selected) {
                dot.addView(ImageView(ctx).apply {
                    setImageResource(R.drawable.ic_check)
                    setColorFilter(Ui.ON_ACCENT)
                }, FrameLayout.LayoutParams(ctx.dp(20), ctx.dp(20), Gravity.CENTER))
            }
            accRow.addView(dot, LinearLayout.LayoutParams(ctx.dp(40), ctx.dp(40)).apply {
                setMargins(ctx.dp(5), 0, ctx.dp(5), 0)
            })
        }
        col.addView(HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(accRow)
        })
        return col
    }
}
