package computer.nirvana.moksha;

import android.view.View;
import java.util.List;
import org.json.JSONArray;

/**
 * One website document view, a context or a popup, in whichever engine runs it. The shell drives
 * every engine through this interface and hears back through `Views.Listener`.
 */
interface WebsitePage {
    /** The view the shell places in the hidden contexts, the revealed container or the popup sheet. */
    View view();

    /** Writes the console messages counted since the last line to the applet's debug log, if any. */
    default void logConsoleCounts() {}

    /** The committed URL, or null before the first commit. */
    String url();

    void load(String url);

    /** The page's history in a form `restore` takes, kept when the page is discarded; null when there is none. */
    Object saveState();

    /** Opens a new page at `state` from `saveState`, keeping its history, or loads `url` when the state does not apply. */
    void restore(Object state, String url);

    /** How long a load or history move waits at most for a page `restore` opened from saved state. */
    long RESTORE_WAIT_MS = 5000;

    /**
     * Runs `action` once the page `restore` opened from saved state has committed, so a load or
     * history move sent right after the restore does not run in the empty first document or
     * against a history not known yet. Runs at once when no restore waits, after RESTORE_WAIT_MS
     * at most, and never once the page is destroyed.
     */
    void afterRestore(Runnable action);

    /** Swaps the current history entry for `url`, falling back to a load when the page can't. */
    void replace(String url);

    /**
     * Offers `url` to the page as a click on its own link, so a single-page website routes inside
     * the document. Loads the URL itself when the page has no such link, does not take the click,
     * or takes it and starts no navigation within a second.
     */
    void followLink(String url);

    /** How long the page has to answer a step of `route`, from the callback of the script that started it. */
    long ROUTE_ANSWER_MS = 400;

    /**
     * Asks the page to show `url` without a new document. `replace` swaps the current entry.
     * Falls back to a load that replaces the entry it made, so history has one entry either way.
     *
     * The steps: the page's own link to the URL (push only, and skipped when `linkHint` is
     * `absent`: the applet knows the page shows no such link), which answers when it moves within
     * ROUTE_ANSWER_MS; then `history.pushState` (or `replaceState`) and a `popstate` event, which
     * answers when a node is added or removed under `<html>` within ROUTE_ANSWER_MS; then the load.
     * A later `route`, `load`, `replace`, `followLink`, `go`, `goBack` or `reload` cancels the steps
     * still waiting, so Back or Reload during the steps is never undone by their fallback load. A
     * document the site starts on its own during the steps counts as its answer.
     */
    void route(String url, boolean replace, String linkHint);

    /** Whether `route` starts with the link step: a push the applet did not mark `absent`. */
    static boolean tryLink(boolean replace, String linkHint) {
        return !replace && !"absent".equals(linkHint);
    }

    /**
     * Writes one step of `route` to the applet's debug log: `link`, `history` or `load`, with the
     * applet's link hint (null without one). No URL.
     */
    static void logRoute(Views.Page page, String step, String hint, boolean answered, long startedMs) {
        if (!DebugLog.any || !page.isContext()) return;
        DebugLog.log(page.ref.optString("appletId"), "context.route", "id", page.role.substring("context:".length()),
            "step", step, "hint", hint, "answered", answered, "ms", android.os.SystemClock.uptimeMillis() - startedMs);
    }

    /** Writes the link step of `route`: whether the page has the link and whether its script took the click. */
    static void logLink(Views.Page page, String hint, boolean found, boolean taken, boolean answered, long startedMs) {
        if (!DebugLog.any || !page.isContext()) return;
        DebugLog.log(page.ref.optString("appletId"), "context.route", "id", page.role.substring("context:".length()),
            "step", "link", "hint", hint, "found", found, "taken", taken, "answered", answered,
            "ms", android.os.SystemClock.uptimeMillis() - startedMs);
    }

    /**
     * Moves `delta` entries through the page's history. `unmoved` runs when nothing moved within
     * a second and the engine cannot move either.
     */
    void go(int delta, Runnable unmoved);

    void reload();

    /** Send a script check to a context, or return false when no channel is available. */
    boolean ping(int id);

    /** The page's session history, oldest first. */
    History history();

    /** Whether the engine's own Back can move, for a popup the host does not track. */
    boolean canGoBack();

    void goBack();

    /** Sends a message to the page agent over the bridge; dropped when no agent is listening. */
    void post(String message);

    /**
     * The current document's bridge connection, or null when no agent can listen. A new document
     * gets a new one, so a transfer meant for the old document can tell it is gone.
     */
    Object channel();

    /** Whether `postBytes` reaches the agent; otherwise bytes go as base64 text messages. */
    boolean postsBytes();

    /** Sends an ArrayBuffer to the page agent; only when `postsBytes()`. */
    void postBytes(byte[] bytes);

    /** The user agent the page's requests carry, for a download the shell fetches itself. */
    String userAgent();

    /** Real input for a hidden page, as the page agent asked. */
    void input(JSONArray events) throws Input.Refused;

    /** The shell shows the page to the user (true) or hides it again (false). */
    void setRevealed(boolean revealed);

    /**
     * How much a covered page runs: `awake` draws and runs at full speed, `running` runs scripts,
     * network and media without drawing, `resting` also pauses the page as a background tab is.
     */
    void setActivity(String level);

    /** A covered page skips image downloads (true) or loads them again (false). */
    void setLight(boolean on);

    /** The system font size or appearance changed while the page lives. */
    void configurationChanged();

    void destroy();

    record History(int index, int size, List<String> urls) {}
}
