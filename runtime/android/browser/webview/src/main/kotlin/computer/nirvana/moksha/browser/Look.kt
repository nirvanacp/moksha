package computer.nirvana.moksha.browser

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.animation.PathInterpolator
import androidx.annotation.ColorInt

/** Fast start and long settle, shared by the sheet and the controls that travel with it. */
internal val settle = PathInterpolator(0.2f, 0f, 0f, 1f)

internal fun Context.dp(value: Float) = value * resources.displayMetrics.density
internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

/** Colours that stay legible on the background the applet chose. */
internal class Look(@ColorInt val paper: Int, @ColorInt accent: Int?) {
    val dark = Color.luminance(paper) < 0.4f
    val ink = if (dark) 0xfff3f3f3.toInt() else 0xff1b1b1b.toInt()
    val muted = if (dark) 0xffa9a9a9.toInt() else 0xff666666.toInt()
    val raised = if (dark) blend(paper, Color.WHITE, 0.12f) else Color.WHITE
    val line = if (dark) blend(paper, Color.WHITE, 0.22f) else blend(paper, Color.BLACK, 0.12f)
    val accent = accent ?: ink

    private fun blend(from: Int, to: Int, amount: Float): Int {
        fun mix(a: Int, b: Int) = (a + (b - a) * amount).toInt()
        return Color.rgb(mix(Color.red(from), Color.red(to)), mix(Color.green(from), Color.green(to)),
            mix(Color.blue(from), Color.blue(to)))
    }

    fun surface(context: Context, radius: Float) = GradientDrawable().apply {
        cornerRadius = radius
        setColor(raised)
        setStroke(context.dp(0.75f).toInt().coerceAtLeast(1), line)
    }

    fun ripple(radius: Float) = RippleDrawable(ColorStateList.valueOf(ink and 0xffffff or 0x22000000), null,
        GradientDrawable().apply { cornerRadius = radius; setColor(Color.WHITE) })
}

/** Line icons on a 24 unit grid. */
internal class Glyph(private val shape: Shape, private val size: Int, @ColorInt color: Int) : Drawable() {
    enum class Shape { CLOSE, RELOAD, MORE, SHARE, COPY, BROWSER, READER }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        strokeWidth = 2f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = if (shape == Shape.MORE) Paint.Style.FILL else Paint.Style.STROKE
    }
    private val path = Path().apply {
        when (shape) {
            Shape.CLOSE -> { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }
            Shape.RELOAD -> {
                addArc(5f, 5f, 19f, 19f, -30f, -300f)
                moveTo(18.6f, 4.2f); lineTo(18.6f, 8.6f); lineTo(14.2f, 8.6f)
            }
            Shape.MORE -> for (y in listOf(6f, 12f, 18f)) addCircle(12f, y, 1.6f, Path.Direction.CW)
            Shape.SHARE -> {
                moveTo(12f, 15f); lineTo(12f, 3.5f); moveTo(8f, 7.5f); lineTo(12f, 3.5f); lineTo(16f, 7.5f)
                moveTo(5f, 12f); lineTo(5f, 20f); lineTo(19f, 20f); lineTo(19f, 12f)
            }
            Shape.COPY -> {
                addRoundRect(8.5f, 8.5f, 20f, 20f, 2.5f, 2.5f, Path.Direction.CW)
                moveTo(5.5f, 15.5f); lineTo(4f, 15.5f); lineTo(4f, 4f); lineTo(15.5f, 4f); lineTo(15.5f, 5.5f)
            }
            Shape.READER -> {
                addRoundRect(4f, 3f, 20f, 21f, 2f, 2f, Path.Direction.CW)
                for (y in listOf(8f, 12f, 16f)) { moveTo(8f, y); lineTo(if (y == 16f) 13f else 16f, y) }
            }
            Shape.BROWSER -> {
                addCircle(12f, 12f, 8.5f, Path.Direction.CW)
                addOval(8.2f, 3.5f, 15.8f, 20.5f, Path.Direction.CW)
                moveTo(3.5f, 12f); lineTo(20.5f, 12f)
            }
        }
    }

    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun draw(canvas: Canvas) {
        val count = canvas.save()
        canvas.translate(bounds.exactCenterX() - size / 2f, bounds.exactCenterY() - size / 2f)
        canvas.scale(size / 24f, size / 24f)
        canvas.drawPath(path, paint)
        canvas.restoreToCount(count)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
