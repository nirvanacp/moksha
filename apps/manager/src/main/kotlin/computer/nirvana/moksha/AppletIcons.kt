package computer.nirvana.moksha

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapFactory.Options
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.LruCache
import androidx.core.graphics.drawable.IconCompat
import kotlin.math.max

/**
 * An applet's icon art for the launcher, shortcuts and Recents: its `shell.icon` PNG on the
 * accent color, or the first letter of its name when it has no icon or the file cannot be read.
 */
object AppletIcons {
    /** 108 dp at xxxhdpi, the full adaptive icon including the area masks may cut. */
    private const val ADAPTIVE_PX = 432

    /** The part of an adaptive icon every mask keeps: 72 of 108 dp. */
    private val SAFE_ZONE = 72f / 108f
    private const val TASK_PX = 192

    /** Material neutral, for applets without an accent. */
    private const val NEUTRAL = -0xa09c98

    /** Decoded icons kept at most, in bytes: a dozen or so at full size. */
    private val DECODED_MAX_BYTES = 8 * 1024 * 1024

    /** Icon paths include the revision, so a path always names the same picture. */
    private val DECODED: LruCache<String, Bitmap> =
        object : LruCache<String, Bitmap>(DECODED_MAX_BYTES) {
            override fun sizeOf(path: String, bitmap: Bitmap): Int {
                return bitmap.getAllocationByteCount()
            }
        }

    /** Drops the decoded icons when Android asks the process to give memory back. */
    fun trimMemory() {
        DECODED.evictAll()
    }

    /**
     * The decoded icon file, or null when there is none or it does not decode. An imported
     * bundle's PNG can claim any size, so it decodes at most twice the adaptive icon's size.
    */
    fun decode(iconPath: String?): Bitmap? {
        if (iconPath == null || iconPath.isEmpty()) return null
        val cached = DECODED.get(iconPath)
        if (cached != null) return cached
        val bounds = Options()
        bounds.inJustDecodeBounds = true
        BitmapFactory.decodeFile(iconPath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = Options()
        options.inSampleSize = 1
        while (max(
                bounds.outWidth,
                bounds.outHeight
            ) / options.inSampleSize > 2 * ADAPTIVE_PX
        ) options.inSampleSize *= 2
        val bitmap = BitmapFactory.decodeFile(iconPath, options)
        if (bitmap != null) DECODED.put(iconPath, bitmap)
        return bitmap
    }

    fun accentColor(accent: String?): Int {
        if (accent == null || accent.isEmpty()) return NEUTRAL
        try {
            return Color.parseColor(accent)
        } catch (e: IllegalArgumentException) {
            return NEUTRAL
        }
    }

    /** The full adaptive icon: the accent fill with the icon, or the letter, inside the safe zone. */
    fun adaptive(name: String?, accent: String?, iconPath: String?): Bitmap {
        val result = Bitmap.createBitmap(ADAPTIVE_PX, ADAPTIVE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawColor(accentColor(accent))
        val icon = decode(iconPath)
        if (icon != null) {
            val inset = ADAPTIVE_PX * (1 - SAFE_ZONE) / 2
            val target = RectF(inset, inset, ADAPTIVE_PX - inset, ADAPTIVE_PX - inset)
            canvas.drawBitmap(
                icon,
                null,
                target,
                Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            )
        } else {
            drawLetter(canvas, name, ADAPTIVE_PX)
        }
        return result
    }

    fun shortcutIcon(name: String?, accent: String?, iconPath: String?): IconCompat {
        return IconCompat.createWithAdaptiveBitmap(adaptive(name, accent, iconPath))
    }

    /** The square part of the adaptive art a launcher shows, for tiles inside Moksha. */
    fun visible(name: String?, accent: String?, iconPath: String?): Bitmap {
        val art = adaptive(name, accent, iconPath)
        val inset = Math.round(ADAPTIVE_PX * (1 - SAFE_ZONE) / 2)
        return Bitmap.createScaledBitmap(
            Bitmap.createBitmap(
                art,
                inset,
                inset,
                ADAPTIVE_PX - 2 * inset,
                ADAPTIVE_PX - 2 * inset
            ), TASK_PX, TASK_PX, true
        )
    }

    /** The visible part of the adaptive art, masked to a circle, for the Recents card. */
    fun taskIcon(name: String?, accent: String?, iconPath: String?): Bitmap {
        val visible = visible(name, accent, iconPath)
        val result = Bitmap.createBitmap(TASK_PX, TASK_PX, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.setShader(BitmapShader(visible, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
        Canvas(result).drawCircle(TASK_PX / 2f, TASK_PX / 2f, TASK_PX / 2f, paint)
        return result
    }

    private fun drawLetter(canvas: Canvas, name: String?, size: Int) {
        val letter = if (name == null || name.trim { it <= ' ' }.isEmpty())
            "?"
        else
            String(Character.toChars(name.trim { it <= ' ' }.codePointAt(0))).uppercase()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.setColor(Color.WHITE)
        paint.setTypeface(Typeface.DEFAULT_BOLD)
        paint.setTextAlign(Paint.Align.CENTER)
        paint.setTextSize(size * 0.45f)
        val bounds = Rect()
        paint.getTextBounds(letter, 0, letter.length, bounds)
        canvas.drawText(letter, size / 2f, size / 2f - bounds.exactCenterY(), paint)
    }
}
