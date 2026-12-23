package computer.nirvana.moksha.client

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout

/** How the next page relates to the one on screen. */
enum class PageMove {
    /** Opened from the current page. It slides in over it. */
    FORWARD,
    /** Going back. The current page slides away and uncovers the earlier one. */
    BACK,
    /** A place of equal rank, such as another tab. The pages cross-fade. */
    SWAP,
}

/**
 * Animates page changes for an applet that draws every page in the same views.
 *
 * Put a frame for each website inside this layout and pass that frame to `mount`. `mount` needs an empty container,
 * so it cannot take this layout itself. Call [turn] just before the state behind the page changes.
 * It keeps a picture of the page that is leaving and moves that picture against the live page. The old page
 * therefore needs no copy of its state, and a website underneath is never reloaded or moved in the hierarchy.
 */
@SuppressLint("ViewConstructor")
class Pages(context: Context, private val shade: Int = Color.TRANSPARENT) : FrameLayout(context) {
    private val stage = FrameLayout(context)
    private val still = Still(context)
    private var running: ValueAnimator? = null

    init {
        super.addView(stage, -1, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        super.addView(still, -1, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun addView(child: View, index: Int, params: android.view.ViewGroup.LayoutParams?) {
        stage.addView(child, index, params ?: LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** Removes the applet's screens. The layout itself stays usable. */
    override fun removeAllViews() {
        finish()
        stage.removeAllViews()
    }

    /**
     * Starts a page change. [showing] is the view that draws the page now on screen, and must be opaque.
     * Does nothing while the view is not laid out or the device has animations turned off.
     */
    fun turn(move: PageMove, showing: View) {
        finish()
        if (width == 0 || height == 0 || !isShown || showing.width == 0 || !ValueAnimator.areAnimatorsEnabled()) return
        if (!still.take(showing, this)) return
        val direction = if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1
        place(move, 0f, direction)
        still.visibility = View.VISIBLE
        running = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (move == PageMove.SWAP) 180 else 320
            interpolator = PathInterpolator(.2f, 0f, 0f, 1f)
            addUpdateListener { place(move, it.animatedValue as Float, direction) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (running === animation) rest()
                }
            })
        }
        // The first frame lays out the new page. Start after it, so the motion does not skip its beginning.
        val pending = running
        postOnAnimation { postOnAnimation { if (running === pending) pending?.start() } }
    }

    private fun place(move: PageMove, progress: Float, direction: Int) {
        val width = width.toFloat()
        when (move) {
            PageMove.FORWARD -> {
                stage.translationX = direction * width * (1 - progress)
                still.show(-direction * width / 4 * progress, 1f, stage.translationX, direction, shade, progress)
            }
            PageMove.BACK -> {
                stage.translationX = -direction * width / 4 * (1 - progress)
                still.show(direction * width * progress, 1f, null, direction, 0, 0f)
            }
            PageMove.SWAP -> still.show(0f, 1 - progress, null, direction, 0, 0f)
        }
    }

    private fun finish() {
        val previous = running
        running = null
        previous?.cancel()
        rest()
    }

    private fun rest() {
        running = null
        stage.translationX = 0f
        still.visibility = View.GONE
    }

    /** A second tap must not land on a page that is still arriving. */
    override fun onInterceptTouchEvent(event: MotionEvent) = running != null

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent) = running != null

    override fun onDetachedFromWindow() {
        finish()
        still.release()
        super.onDetachedFromWindow()
    }

    private class Still(context: Context) : View(context) {
        private var picture: Bitmap? = null
        private val paint = Paint()
        private var left = 0f
        private var strength = 1f
        private var edge: Float? = null
        private var direction = 1
        private var shade = 0

        init {
            visibility = GONE
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun take(source: View, frame: View): Boolean = try {
            val target = picture?.takeIf { it.width == frame.width && it.height == frame.height }
                ?: Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888).also {
                    picture = it
                }
            source.draw(Canvas(target))
            // Upload now, while nothing moves, instead of during the first animated frame.
            target.prepareToDraw()
            true
        } catch (_: OutOfMemoryError) {
            false
        } catch (_: IllegalArgumentException) {
            // Hardware bitmaps and some effects cannot be drawn outside the screen. The page then changes at once.
            false
        } catch (_: IllegalStateException) {
            false
        }

        fun show(x: Float, alpha: Float, cut: Float?, direction: Int, color: Int, progress: Float) {
            left = x
            strength = alpha
            edge = cut
            this.direction = direction
            shade = if (color == 0) 0 else Color.argb((Color.alpha(color) * progress).toInt(),
                Color.red(color), Color.green(color), Color.blue(color))
            invalidate()
        }

        fun release() { picture = null }

        override fun onDraw(canvas: Canvas) {
            val image = picture ?: return
            // The arriving page is drawn below this view, so cut the picture where that page begins.
            edge?.let { x ->
                if (direction > 0) canvas.clipRect(0f, 0f, x, height.toFloat())
                else canvas.clipRect(width + x, 0f, width.toFloat(), height.toFloat())
            }
            paint.alpha = (strength * 255).toInt().coerceIn(0, 255)
            canvas.drawBitmap(image, left, 0f, paint)
            if (shade != 0) canvas.drawColor(shade)
        }
    }
}
