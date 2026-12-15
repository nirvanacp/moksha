package hacklet.nirvana.computer.settings.data;

import hacklet.nirvana.computer.settings.data.Models.Account;
import hacklet.nirvana.computer.settings.data.Models.Applet;
import hacklet.nirvana.computer.settings.data.Models.AppletRuntime;
import hacklet.nirvana.computer.settings.data.Models.DiagnosticCheck;
import hacklet.nirvana.computer.settings.data.Models.Draft;
import hacklet.nirvana.computer.settings.data.Models.FactoryItem;
import hacklet.nirvana.computer.settings.data.Models.Issue;
import hacklet.nirvana.computer.settings.data.Models.LiveProblem;
import hacklet.nirvana.computer.settings.data.Models.LogLine;
import hacklet.nirvana.computer.settings.data.Models.LogState;
import hacklet.nirvana.computer.settings.data.Models.Pull;
import hacklet.nirvana.computer.settings.data.Models.Release;
import hacklet.nirvana.computer.settings.data.Models.Repo;
import hacklet.nirvana.computer.settings.data.Models.RuntimeInfo;
import hacklet.nirvana.computer.settings.data.Models.Servelet;
import hacklet.nirvana.computer.settings.data.Models.Site;
import hacklet.nirvana.computer.settings.data.Models.StorageBreakdown;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * The one data source screens read. {@link HostData} implements it from what Moksha has, and
 * asks {@link DemoData} for the rest, marking those values {@code preview}. Every method returns
 * on the main thread; methods that take a callback do their work off it and call back on the main
 * thread. Lists are fresh copies the caller may keep.
 */
public interface Data {
    Previews previews();

    // Applets
    /** Installed applets, in the host's order. */
    List<Applet> applets();
    /** One installed applet, or null. */
    Applet applet(String id);
    /** Applets with an offered update, withdrawn release or newer incompatible release. */
    List<Applet> updates();
    /** When every applet was last checked for updates, 0 when never. */
    long updatesCheckedAt();
    /** Healthy: no incompatible applets and no host error shown since launch. */
    boolean healthy();
    /** Moksha reported a problem since launch (sets the runtime chip to "Needs attention"). */
    void hostProblem(String message);
    /**
     * The user started removing the applet or clearing its data. It shows "Erasing data…" until
     * the host answers: a removed applet leaves the entries, a cleared one gets a message.
     */
    void markErasing(String appletId);
    /** The host answered an erase, with its result or a refusal. */
    void erasingDone();
    /** What the applet is doing now. Preview until SYS-2. */
    AppletRuntime runtime(String appletId);
    /** Applets with a live window now (wired where the shell tracks them, else empty). */
    List<String> liveApplets();

    // Storage
    /** Total bytes Moksha stores, computed off the main thread (wired). */
    void storageTotal(LongConsumer result);
    /** The phone-wide breakdown. Preview until SYS-4. */
    StorageBreakdown storage();
    /** One applet's breakdown. Preview until SYS-4. */
    StorageBreakdown storage(String appletId);

    // Servelets
    /** One per distinct {@code localServices} id across installed applets. */
    List<Servelet> servelets();
    Servelet servelet(String id);

    // Logs and diagnostics
    /** The detailed log's state for one applet (wired). */
    LogState logState(String appletId);
    /**
     * The detailed-log lines of one applet ({@code null} for every applet), newest first, read
     * off the main thread. At most {@code limit} lines.
     */
    void logs(String appletId, int limit, Consumer<List<LogLine>> result);
    /** The folder the applet's log files are in, for a live view's FileObserver. */
    java.io.File logFolder(String appletId);
    /** Recent problems (the always-on ring). Preview until SYS-6. */
    List<LogLine> recentProblems();
    /** Runs the Diagnostics checks; {@code result} is called once with every check, some preview. */
    void diagnostics(Consumer<List<DiagnosticCheck>> result);
    RuntimeInfo runtimeInfo();

    // Sites
    /** Every website installed applets use, with the applets per site and their grants (wired). */
    List<Site> sites();

    // Factory
    /**
     * A real Git account is saved on this phone (one that needs sign-in again included). Factory
     * then reads live data from it and shows no sample data, previews on or off.
     */
    boolean live();
    /** Some live read the screen is waiting for, with nothing older to show, is still running. */
    boolean liveLoading();
    /** Why live data is missing or old (offline, rate limited, token rejected, error), or null. */
    LiveProblem liveProblem();
    /** Reads every live value again (the refresh button, "Try again"). */
    void liveRetry();
    /**
     * Repositories: those of installed applets and added ones (wired), plus the account's own when
     * {@link #live}, else preview repositories when signed in to the preview account.
     */
    List<Repo> repos();
    Repo repo(String fullName);
    /**
     * The signed-in accounts' own repositories, private ones included, GitHub first: what Add
     * applet lists under "Your repositories". Null while the first read is running; empty when
     * signed out.
     */
    List<Repo> ownRepos();
    /** Adds an {@code owner/name} to Factory's list (pref {@code settings:repos}). */
    void addRepo(String fullName);
    void removeRepo(String fullName);
    /** Pull requests of one repository, or every repository for null (the user's and review requests when live). Preview unless live; empty while a live read is running. */
    List<Pull> pulls(String repo);
    Pull pull(String repo, int number);
    /** Issues of one repository, or every repository for null (the user's when live). Preview unless live; empty while a live read is running. */
    List<Issue> issues(String repo);
    Issue issue(String repo, int number);
    /** The newest releases of a live repository; the repository's own preview list otherwise. */
    List<Release> releases(String repo);
    /** Factory's Needs you items. Preview unless live. */
    List<FactoryItem> needsYou();
    /** Factory's Recent activity. Preview unless live. */
    List<FactoryItem> activity();
    /** The Factory badge count, 0 when signed out. */
    int factoryBadge();

    // You and Assistant
    /** Real Git accounts when {@link #live}, else the preview account when signed in to it. */
    List<Account> accounts();
    /** {@link #live}, or signed in to the preview account. */
    boolean signedIn();
    /** The device code shown on DeviceCode. Preview. */
    String deviceCode();
    /** Saved Assistant drafts, newest first (wired, pref {@code settings:drafts}). */
    List<Draft> drafts();
    Draft draft(String id);
    /** Saves a draft, giving it an id when it has none. */
    void saveDraft(Draft draft);
    void deleteDraft(String id);
}
