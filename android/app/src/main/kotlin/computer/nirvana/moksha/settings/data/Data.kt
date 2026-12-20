package computer.nirvana.moksha.settings.data

import java.io.File
import java.util.function.Consumer
import java.util.function.LongConsumer

/**
 * The one data source screens read. [HostData] implements it from what Moksha has, and
 * asks [DemoData] for the rest, marking those values `preview`. Every method returns
 * on the main thread; methods that take a callback do their work off it and call back on the main
 * thread. Lists are fresh copies the caller may keep.
 */
interface Data {
    fun previews(): Previews

    // Applets
    /** Installed applets, in the host's order. */
    fun applets(): MutableList<Models.Applet>

    /** One installed applet, or null. */
    fun applet(id: String?): Models.Applet?

    /** Applets with an offered update, withdrawn release or newer incompatible release. */
    fun updates(): MutableList<Models.Applet>

    /** When every applet was last checked for updates, 0 when never. */
    fun updatesCheckedAt(): Long

    /** Healthy: no incompatible applets and no host error shown since launch. */
    fun healthy(): Boolean

    /** Moksha reported a problem since launch (sets the runtime chip to "Needs attention"). */
    fun hostProblem(message: String?)

    /**
     * The user started removing the applet or clearing its data. It shows "Erasing data…" until
     * the host answers: a removed applet leaves the entries, a cleared one gets a message.
    */
    fun markErasing(appletId: String?)

    /** The host answered an erase, with its result or a refusal. */
    fun erasingDone()

    /** What the applet is doing now. Preview until SYS-2. */
    fun runtime(appletId: String?): Models.AppletRuntime

    /** Applets with a live window now (wired where the shell tracks them, else empty). */
    fun liveApplets(): MutableList<String>

    // Storage
    /** Total bytes Moksha stores, computed off the main thread (wired). */
    fun storageTotal(result: LongConsumer)

    /** The phone-wide breakdown. Preview until SYS-4. */
    fun storage(): Models.StorageBreakdown

    /** One applet's breakdown. Preview until SYS-4. */
    fun storage(appletId: String?): Models.StorageBreakdown

    // Servelets
    /** One per distinct `localServices` id across installed applets. */
    fun servelets(): MutableList<Models.Servelet>
    fun servelet(id: String?): Models.Servelet?

    // Logs and diagnostics
    /** The detailed log's state for one applet (wired). */
    fun logState(appletId: String?): Models.LogState

    /**
     * The detailed-log lines of one applet (`null` for every applet), newest first, read
     * off the main thread. At most `limit` lines.
    */
    fun logs(appletId: String?, limit: Int, result: Consumer<MutableList<Models.LogLine>>)

    /** The folder the applet's log files are in, for a live view's FileObserver. */
    fun logFolder(appletId: String?): File

    /** Recent problems (the always-on ring). Preview until SYS-6. */
    fun recentProblems(): MutableList<Models.LogLine>

    /** Runs the Diagnostics checks; `result` is called once with every check, some preview. */
    fun diagnostics(result: Consumer<MutableList<Models.DiagnosticCheck>>)
    fun runtimeInfo(): Models.RuntimeInfo

    // Sites
    /** Every website installed applets use, with the applets per site and their grants (wired). */
    fun sites(): MutableList<Models.Site>

    // Factory
    /**
     * A real Git account is saved on this phone (one that needs sign-in again included). Factory
     * then reads live data from it and shows no sample data, previews on or off.
    */
    fun live(): Boolean

    /** Some live read the screen is waiting for, with nothing older to show, is still running. */
    fun liveLoading(): Boolean

    /** Why live data is missing or old (offline, rate limited, token rejected, error), or null. */
    fun liveProblem(): Models.LiveProblem?

    /** Reads every live value again (the refresh button, "Try again"). */
    fun liveRetry()

    /**
     * Repositories: those of installed applets and added ones (wired), plus the account's own when
     * [.live], else preview repositories when signed in to the preview account.
    */
    fun repos(): MutableList<Models.Repo>
    fun repo(fullName: String?): Models.Repo?

    /**
     * The signed-in accounts' own repositories, private ones included, GitHub first: what Add
     * applet lists under "Your repositories". Null while the first read is running; empty when
     * signed out.
    */
    fun ownRepos(): MutableList<Models.Repo>?

    /** Adds an `owner/name` to Factory's list (pref `settings:repos`). */
    fun addRepo(fullName: String?)
    fun removeRepo(fullName: String?)

    /** Pull requests of one repository, or every repository for null (the user's and review requests when live). Preview unless live; empty while a live read is running. */
    fun pulls(repo: String?): MutableList<Models.Pull>
    fun pull(repo: String?, number: Int): Models.Pull?

    /** Issues of one repository, or every repository for null (the user's when live). Preview unless live; empty while a live read is running. */
    fun issues(repo: String?): MutableList<Models.Issue>
    fun issue(repo: String?, number: Int): Models.Issue?

    /** The newest releases of a live repository; the repository's own preview list otherwise. */
    fun releases(repo: String?): MutableList<Models.Release>

    /** Factory's Needs you items. Preview unless live. */
    fun needsYou(): MutableList<Models.FactoryItem>

    /** Factory's Recent activity. Preview unless live. */
    fun activity(): MutableList<Models.FactoryItem>

    /** The Factory badge count, 0 when signed out. */
    fun factoryBadge(): Int

    // You and Assistant
    /** Real Git accounts when [.live], else the preview account when signed in to it. */
    fun accounts(): MutableList<Models.Account>

    /** [.live], or signed in to the preview account. */
    fun signedIn(): Boolean

    /** The device code shown on DeviceCode. Preview. */
    fun deviceCode(): String

    /** Saved Assistant drafts, newest first (wired, pref `settings:drafts`). */
    fun drafts(): MutableList<Models.Draft>
    fun draft(id: String?): Models.Draft?

    /** Saves a draft, giving it an id when it has none. */
    fun saveDraft(draft: Models.Draft)
    fun deleteDraft(id: String?)
}
