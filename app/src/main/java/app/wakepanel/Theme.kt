package app.wakepanel

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** One CSS-like gradient layer, sizes/positions as fractions of the view. */
sealed class BgLayer {
    /** CSS linear-gradient: 0° = to top, 90° = to right, 180° = to bottom. */
    class Linear(val angle: Float, val colors: IntArray, val stops: FloatArray? = null) : BgLayer()

    /** CSS radial-gradient(rx ry at cx cy, ...). */
    class Radial(
        val rx: Float, val ry: Float, val cx: Float, val cy: Float,
        val colors: IntArray, val stops: FloatArray? = null,
    ) : BgLayer()
}

class Backdrop(val id: String, val label: String, val base: Int, val layers: List<BgLayer> = emptyList())

class Accent(val id: String, val label: String, val color: Int)

object Themes {
    private fun c(hex: String) = Color.parseColor(hex)
    private fun clear(hex: String) = c(hex) and 0x00FFFFFF

    // Backgrounds and accents follow the "digital clock" app's MUI dark palette.
    val backdrops = listOf(
        Backdrop("slate", "Slate", c("#0B0E13")),
        Backdrop(
            "midnight", "Midnight", c("#1A1A2E"),
            listOf(BgLayer.Linear(135f, intArrayOf(c("#1A1A2E"), c("#2F2F4F")))),
        ),
        Backdrop("black", "Pure black", Color.BLACK),
        Backdrop(
            "aurora", "Aurora", c("#070B14"),
            listOf(
                BgLayer.Radial(1.2f, 0.9f, 0.1f, 0f, intArrayOf(c("#0F5F57"), clear("#0F5F57")), floatArrayOf(0f, 0.55f)),
                BgLayer.Radial(0.9f, 0.8f, 1f, 1f, intArrayOf(c("#3B1D6E"), clear("#3B1D6E")), floatArrayOf(0f, 0.6f)),
            ),
        ),
        Backdrop(
            "dusk", "Dusk", c("#2B1A3D"),
            listOf(BgLayer.Linear(160f, intArrayOf(c("#2B1A3D"), c("#6B2F4F"), c("#C0674A")), floatArrayOf(0f, 0.55f, 1f))),
        ),
        Backdrop(
            "ocean", "Ocean", c("#021B2E"),
            listOf(BgLayer.Linear(180f, intArrayOf(c("#021B2E"), c("#0A3D62"), c("#0F6A8B")), floatArrayOf(0f, 0.6f, 1f))),
        ),
        Backdrop(
            "graphite", "Graphite", c("#111418"),
            listOf(BgLayer.Radial(1f, 1f, 0.5f, 0f, intArrayOf(c("#2A2F36"), c("#111418")), floatArrayOf(0f, 0.7f))),
        ),
    )

    val accents = listOf(
        Accent("teal", "Teal", c("#5CE1C0")),
        Accent("mint", "Mint", c("#00FFAA")),
        Accent("sky", "Sky", c("#7DD3FC")),
        Accent("amber", "Amber", c("#FFC857")),
        Accent("rose", "Rose", c("#FF8FAB")),
        Accent("lavender", "Lavender", c("#C4B5FD")),
        Accent("white", "White", Color.WHITE),
    )

    fun backdrop(prefs: Prefs) = backdrops.firstOrNull { it.id == prefs.themeId } ?: backdrops[0]
    fun accent(prefs: Prefs) = accents.firstOrNull { it.id == prefs.accentId } ?: accents[0]
}

/** Draws a [Backdrop] (base color + gradient layers, CSS stacking order). */
class BackdropDrawable(private val backdrop: Backdrop, private val radius: Float = 0f) : Drawable() {
    private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = backdrop.base }
    private val paints = backdrop.layers.map { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val rect = RectF()

    override fun onBoundsChange(bounds: Rect) {
        rect.set(bounds)
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        backdrop.layers.forEachIndexed { i, layer ->
            paints[i].shader = when (layer) {
                is BgLayer.Linear -> {
                    val a = Math.toRadians(layer.angle.toDouble())
                    val dx = sin(a).toFloat()
                    val dy = -cos(a).toFloat()
                    val len = abs(w * dx) + abs(h * dy)
                    val cx = bounds.left + w / 2
                    val cy = bounds.top + h / 2
                    LinearGradient(
                        cx - dx * len / 2, cy - dy * len / 2, cx + dx * len / 2, cy + dy * len / 2,
                        layer.colors, layer.stops, Shader.TileMode.CLAMP,
                    )
                }
                is BgLayer.Radial -> {
                    val cx = bounds.left + layer.cx * w
                    val cy = bounds.top + layer.cy * h
                    val rx = max(1f, layer.rx * w)
                    val ry = max(1f, layer.ry * h)
                    RadialGradient(cx, cy, rx, layer.colors, layer.stops, Shader.TileMode.CLAMP).apply {
                        setLocalMatrix(Matrix().apply { setScale(1f, ry / rx, cx, cy) })
                    }
                }
            }
        }
    }

    override fun draw(canvas: Canvas) {
        fill(canvas, base)
        for (i in paints.indices.reversed()) fill(canvas, paints[i])
    }

    private fun fill(canvas: Canvas, p: Paint) {
        if (radius > 0f) canvas.drawRoundRect(rect, radius, radius, p) else canvas.drawRect(rect, p)
    }

    override fun setAlpha(alpha: Int) {
        base.alpha = alpha
        paints.forEach { it.alpha = alpha }
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        base.colorFilter = colorFilter
        paints.forEach { it.colorFilter = colorFilter }
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
