package computer.nirvana.moksha

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.MotionEvent.PointerCoords
import android.view.MotionEvent.PointerProperties
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.util.WeakHashMap

/**
 * Real Android input for a hidden context's WebView, for the page agent's trusted input. The
 * events reach the page as trusted DOM events with user activation, while the WebView stays
 * unfocused under the foreground, so the soft keyboard stays closed and the user's own touches
 * keep going to the foreground. Gesture rules depend on the page being revealed, and the shell
 * never sends this input to a revealed page. Its activation can outlast a reveal, so for a few
 * seconds after it the page's gestures do not count as the user's (`SitePolicy.usersGesture`).
 *
 * Points arrive in CSS pixels of the visual viewport at scale 1 (the page agent applies the page
 * zoom), so a view pixel is that times the display density.
 *
 * Input never reaches the clipboard: `Control` or `Meta` with a character key (copy, cut, paste,
 * select all, undo) and `Shift+Delete` (cut) are refused, so a hidden page can neither read the
 * user's clipboard into a field nor overwrite it.
 */
object Input {
    private val KEYS: KeyCharacterMap = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)

    /**
     * Characters of text in one batch. Each one becomes key events dispatched on the UI thread, so
     * a long text would freeze the app. The host refuses longer text first, with the same limit.
    */
    const val TEXT_MAX: Int = 2000

    /** How long a tap's finger stays down, in ms of event time. */
    private const val TAP_MS: Long = 50

    /** The last hover point of each view, in view pixels, while the mouse is over it. */
    private val hovering: MutableMap<View?, FloatArray?> = WeakHashMap<View?, FloatArray?>()

    /**
     * Converts every event first and dispatches only when all of them can be, in order, on the UI
     * thread. Throws `Refused` without dispatching anything when one cannot.
    */
    @Throws(Refused::class)
    @JvmStatic
    fun dispatch(web: View, events: JSONArray) = dispatch(web, events) { true }

    /** Losing authorization during delivery stops the rest of the batch. Earlier events may have arrived. */
    fun dispatch(web: View, events: JSONArray, current: () -> Boolean) {
        val density = web.getResources().getDisplayMetrics().density
        val steps: MutableList<Runnable> = ArrayList<Runnable>()
        var text = 0
        for (i in 0..<events.length()) {
            val event = events.optJSONObject(i)
            if (event == null) throw Refused("An input event is not an object")
            if ("text" == event.optString("type")) {
                val typed = event.optString("text")
                text += typed.codePointCount(0, typed.length)
            }
            if (text > TEXT_MAX) throw Refused("Trusted input types at most " + TEXT_MAX + " characters")
            steps.add(step(web, event, density, current))
        }
        for (step in steps) {
            check(current()) { "Input expired" }
            step.run()
        }
    }

    @Throws(Refused::class)
    private fun step(web: View, event: JSONObject, density: Float, current: () -> Boolean): Runnable {
        val type = event.optString("type")
        when (type) {
            "tap" -> {
                val at = point(web, event, density)
                return Runnable { tap(web, at[0], at[1], current) }
            }

            "hover" -> {
                val at = point(web, event, density)
                return Runnable { hover(web, at[0], at[1]) }
            }

            "hoverExit" -> return Runnable { hoverExit(web) }
            "key" -> {
                val keys = key(event.optString("key"), modifiers(event.optJSONArray("modifiers")))
                return Runnable { keys(web, keys, current) }
            }

            "text" -> {
                val text = event.optString("text")
                if (text.isEmpty()) return Runnable {}
                val events = KEYS.getEvents(text.toCharArray())
                    ?: throw Refused("This text has characters that cannot be typed as keys")
                return Runnable { keys(web, events.asList(), current) }
            }

            else -> throw Refused("Unknown input event " + type)
        }
    }

    @Throws(Refused::class)
    private fun point(web: View, event: JSONObject, density: Float): FloatArray {
        val x = event.optDouble("x", Double.NaN)
        val y = event.optDouble("y", Double.NaN)
        val viewX = (x * density).toFloat()
        val viewY = (y * density).toFloat()
        if (java.lang.Double.isNaN(x) || java.lang.Double.isNaN(y) || viewX < 0 || viewY < 0 || viewX >= web.getWidth() || viewY >= web.getHeight()) {
            throw Refused("The point is outside the page")
        }
        return floatArrayOf(viewX, viewY)
    }

    private fun tap(web: View, x: Float, y: Float, current: () -> Boolean) {
        val now = SystemClock.uptimeMillis()
        touch(web, now, now, MotionEvent.ACTION_DOWN, x, y)
        if (!current()) {
            touch(web, now, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, x, y)
            error("Tap expired before release")
        }
        touch(web, now, now + TAP_MS, MotionEvent.ACTION_UP, x, y)
    }

    private fun touch(web: View, down: Long, time: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, time, action, x, y, 0)
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN)
        try {
            web.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    private fun hover(web: View, x: Float, y: Float) {
        if (!hovering.containsKey(web)) mouse(web, MotionEvent.ACTION_HOVER_ENTER, x, y)
        mouse(web, MotionEvent.ACTION_HOVER_MOVE, x, y)
        hovering.put(web, floatArrayOf(x, y))
    }

    /**
     * WebView ignores `ACTION_HOVER_EXIT` on its own, so the mouse first moves just outside the
     * view, which makes the page see it leave, and then exits there.
    */
    private fun hoverExit(web: View) {
        if (hovering.remove(web) == null) return
        mouse(web, MotionEvent.ACTION_HOVER_MOVE, -1f, -1f)
        mouse(web, MotionEvent.ACTION_HOVER_EXIT, -1f, -1f)
    }

    /** A mouse event without buttons. WebView handles it even though the call returns false. */
    private fun mouse(web: View, action: Int, x: Float, y: Float) {
        val properties = arrayOf(PointerProperties())
        properties[0].id = 0
        properties[0].toolType = MotionEvent.TOOL_TYPE_MOUSE
        val coords = arrayOf(PointerCoords())
        coords[0].x = x
        coords[0].y = y
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(
            now,
            now,
            action,
            1,
            properties,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_MOUSE,
            0
        )
        try {
            web.dispatchGenericMotionEvent(event)
        } finally {
            event.recycle()
        }
    }

    private fun keys(web: View, keys: List<KeyEvent>, current: () -> Boolean) {
        for (key in keys) {
            check(current()) { "Key input expired" }
            web.dispatchKeyEvent(key)
        }
    }

    /** Down and up for one key by its DOM `key` name, with the modifiers held. */
    @Throws(Refused::class)
    private fun key(name: String, meta: Int): List<KeyEvent> {
        val code = named(name)
        if (code == KeyEvent.KEYCODE_FORWARD_DEL && (meta and KeyEvent.META_SHIFT_ON) != 0) {
            throw Refused("Shift+Delete cuts to the clipboard, which trusted input may not use")
        }
        if (code == KeyEvent.KEYCODE_UNKNOWN) {
            if (name.codePointCount(0, name.length) != 1) throw Refused("Unknown key " + name)
            if ((meta and (KeyEvent.META_CTRL_ON or KeyEvent.META_META_ON)) != 0) {
                throw Refused("Control or Meta with a character key is a shortcut, such as the clipboard's, which trusted input may not use")
            }
            val events = KEYS.getEvents(name.toCharArray())
            if (events == null) throw Refused("The key " + name + " cannot be typed")
            val list = mutableListOf<KeyEvent>()
            for (e in events) {
                list.add(
                    if (meta == 0) e else KeyEvent(
                        e.getDownTime(),
                        e.getEventTime(),
                        e.getAction(),
                        e.getKeyCode(),
                        e.getRepeatCount(),
                        e.getMetaState() or meta,
                        e.getDeviceId(),
                        e.getScanCode(),
                        e.getFlags(),
                        e.getSource()
                    )
                )
            }
            return list
        }
        val now = SystemClock.uptimeMillis()
        return listOf(
            KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta),
            KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta)
        )
    }

    private fun named(name: String): Int {
        when (name) {
            "Enter" -> return KeyEvent.KEYCODE_ENTER
            "Tab" -> return KeyEvent.KEYCODE_TAB
            "Escape" -> return KeyEvent.KEYCODE_ESCAPE
            "Backspace" -> return KeyEvent.KEYCODE_DEL
            "Delete" -> return KeyEvent.KEYCODE_FORWARD_DEL
            " " -> return KeyEvent.KEYCODE_SPACE
            "ArrowUp" -> return KeyEvent.KEYCODE_DPAD_UP
            "ArrowDown" -> return KeyEvent.KEYCODE_DPAD_DOWN
            "ArrowLeft" -> return KeyEvent.KEYCODE_DPAD_LEFT
            "ArrowRight" -> return KeyEvent.KEYCODE_DPAD_RIGHT
            "Home" -> return KeyEvent.KEYCODE_MOVE_HOME
            "End" -> return KeyEvent.KEYCODE_MOVE_END
            "PageUp" -> return KeyEvent.KEYCODE_PAGE_UP
            "PageDown" -> return KeyEvent.KEYCODE_PAGE_DOWN
            else -> return KeyEvent.KEYCODE_UNKNOWN
        }
    }

    @Throws(Refused::class)
    private fun modifiers(names: JSONArray?): Int {
        var meta = 0
        var i = 0
        while (names != null && i < names.length()) {
            val name = names.optString(i)
            when (name) {
                "Shift" -> meta = meta or (KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON)
                "Control" -> meta = meta or (KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)
                "Alt" -> meta = meta or (KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON)
                "Meta" -> meta = meta or (KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON)
                else -> throw Refused("Unknown modifier " + name)
            }
            i++
        }
        return meta
    }

    /** Thrown for an event the shell cannot dispatch; nothing of the batch has been dispatched. */
    class Refused(message: String?) : Exception(message)
}
