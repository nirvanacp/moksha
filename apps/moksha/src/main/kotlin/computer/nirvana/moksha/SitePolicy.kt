package computer.nirvana.moksha

import android.os.SystemClock

/** A hidden page needs an explicit, unexpired grant for a single operation. */
internal object SitePolicy {
    const val INPUT_ACTIVATION_MS = 5000L
    const val USER_ACTION_MS = 3000L
    const val GRANT_MS = 5000L
    const val FULLSCREEN = "fullscreen"
    const val DOWNLOAD = "download"
    const val WINDOW = "window"
    const val HANDOFF = "handoff"
    const val LOCATION = "location"

    /** Browser activation can outlast the injected input that caused it. */
    @JvmStatic fun usersGesture(page: Views.Page, gesture: Boolean) = gesture &&
        (page.trustedInputAt == 0L || SystemClock.uptimeMillis() - page.trustedInputAt >= INPUT_ACTIVATION_MS)

    @JvmStatic fun usersGesture(page: Views.Page, gesture: Boolean, kind: String) =
        gesture && (granted(page, kind) || usersGesture(page, true))

    @JvmStatic fun touchedRecently(page: Views.Page) = page.touchedAt != 0L &&
        SystemClock.uptimeMillis() - page.touchedAt < INPUT_ACTIVATION_MS && usersGesture(page, true)

    @JvmStatic fun mayShowUi(page: Views.Page) = (page.isContext() || page.opener != null) && page.isRevealed()

    @JvmStatic fun granted(page: Views.Page, kind: String) = page.isContext() && page.grant == kind &&
        SystemClock.uptimeMillis() < page.grantUntil

    @JvmStatic fun mayUse(page: Views.Page, kind: String) = mayShowUi(page) || granted(page, kind)

    @JvmStatic fun mayHandOff(page: Views.Page, gesture: Boolean) = mayUse(page, HANDOFF) && gesture
}
