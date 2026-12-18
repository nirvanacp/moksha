package computer.nirvana.moksha;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/** One website's main-thread checks. A late reply never answers a newer probe. */
final class RendererProbe {
    private static final long HANG_PROBE_MS = 5_000;
    private static final int HANG_MISSES = 3;
    static final long LOAD_GRACE_MS = 15_000;
    private static final long RESTART_MS = 3_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Views.Page page;
    private final Views.Listener listener;
    private final Runnable tick = this::check;
    private final Runnable timeout = () -> finish(false);
    private long afterLoad;
    private boolean resting, destroyed, reported;
    private int sequence, pending, misses, generation;
    private Long request;

    RendererProbe(Views.Page page, Views.Listener listener) {
        this.page = page;
        this.listener = listener;
        loading();
    }

    /** Return the shared deadline so an engine can stop waiting even without a load callback. */
    long loading() {
        // A load request does not prove the renderer ran. Keep the first deadline and
        // any missed checks until an answer or a real document change.
        if (afterLoad != 0 && request == null) {
            generation++;
        } else {
            documentChanged();
        }
        return afterLoad;
    }

    void documentChanged() {
        // Never count replies or misses from an old document against its replacement.
        if (afterLoad == 0) afterLoad = SystemClock.uptimeMillis() + LOAD_GRACE_MS;
        reset();
    }

    void resting(boolean value) {
        if (resting == value) return;
        resting = value;
        reset();
    }

    void covered() {
        // A user who chose to wait can leave the stalled website. Check it again under cover.
        if (reported) reset();
    }

    /** Wait on a visible website gives the same outstanding check another full interval.
     * A late answer, navigation or cover cancels the reminder without queuing more scripts. */
    void waitLonger() {
        if (!reported || !page.isRevealed()) return;
        int stalled = pending;
        main.postDelayed(() -> {
            if (reported && pending == stalled && !paused() && !page.terminationPending() && page.isRevealed()) {
                listener.rendererUnresponsive(page);
            }
        }, HANG_MISSES * HANG_PROBE_MS);
    }

    void destroy() {
        destroyed = true;
        reset();
    }

    private boolean paused() {
        return resting || destroyed || (page.site instanceof WebViewSites && !listener.windowInFront())
            || page.rendererBlocked();
    }

    void reset() { reset(false); }

    void windowChanged() {
        // A fresh check still needs 15 seconds of silence. On return to a revealed
        // page that covers any remaining load grace, even for a recent navigation.
        reset(listener.windowInFront() && page.isRevealed());
    }

    private void reset(boolean checkNow) {
        if (page.reloadPrompt != null) page.reloadPrompt.dismiss();
        main.removeCallbacks(tick);
        generation++;
        if (request != null) finish(null);
        pending = misses = 0;
        reported = false;
        if (paused() || !Perf.hangProbe()) return;
        if (checkNow) main.post(tick);
        else main.postAtTime(tick, Math.max(afterLoad, SystemClock.uptimeMillis()));
    }

    private void check() {
        if (paused() || request != null) return;
        if (page.terminationPending()) {
            main.postDelayed(tick, HANG_PROBE_MS);
            return;
        }
        if (!reported && pending != 0 && ++misses >= HANG_MISSES) {
            reported = true;
            listener.rendererUnresponsive(page);
            if (destroyed) return;
        }
        // Bound queued scripts while a renderer is blocked. Any reply in this run proves life.
        if (!reported) ping();
        main.postDelayed(tick, HANG_PROBE_MS);
    }

    private boolean ping() {
        int id = ++sequence;
        if (pending == 0) pending = id;
        if (page.tab.ping(id)) return true;
        pending = misses = 0;
        return false;
    }

    /** Android can report a stall before the next scheduled check. */
    void unresponsive() {
        if (paused() || reported || request != null || SystemClock.uptimeMillis() < afterLoad) return;
        // Start checking immediately, but give a long script the usual grace before recovery.
        if (pending == 0) {
            main.removeCallbacks(tick);
            check();
        }
    }

    void responsive() {
        if (destroyed) return;
        if (page.reloadPrompt != null) page.reloadPrompt.dismiss();
        afterLoad = 0;
        if (request == null) pending = 0;
        misses = 0;
        reported = false;
    }

    void answer(int id) {
        if (pending == 0 || id < pending || id > sequence) return;
        if (request != null) finish(true);
        else responsive();
    }

    /** An explicit retry always needs its own fresh proof, even with automatic checks off. */
    void restart(long token) {
        if (page.reloadPrompt != null) page.reloadPrompt.dismiss();
        main.removeCallbacks(tick);
        pending = 0;
        reported = false;
        request = token;
        if (paused() || !ping()) {
            finish(null);
            if (!paused() && Perf.hangProbe()) main.postDelayed(tick, HANG_PROBE_MS);
            return;
        }
        main.postDelayed(timeout, RESTART_MS);
    }

    private void finish(Boolean responsive) {
        main.removeCallbacks(timeout);
        long token = request;
        request = null;
        if (Boolean.TRUE.equals(responsive)) afterLoad = 0;
        pending = misses = 0;
        // Cancellation can run inside a batch of host commands. Finish that batch first.
        int load = generation;
        main.post(() -> listener.rendererProbed(page, token, load == generation ? responsive : null));
        if (responsive != null && Perf.hangProbe()) main.postDelayed(tick, HANG_PROBE_MS);
    }
}
