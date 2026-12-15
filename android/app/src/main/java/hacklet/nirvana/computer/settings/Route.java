package hacklet.nirvana.computer.settings;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * One screen and its arguments: a {@link Name} (the PRD section 7 screen names) plus the
 * optional {@code appletId}, {@code servelet}, {@code repo}, {@code number}, {@code logLine} and
 * {@code filter}. Routes are values: two routes with the same name and arguments are equal, so
 * pushing the route already on top does nothing. {@code payload} carries flow data from the host
 * (for example a review's JSON) and is compared by identity.
 *
 * <pre>
 * nav.push(Route.of(Route.Name.AppletDetail).applet("hn-bookmarks"));
 * nav.open(Nav.Tab.DATA, Route.of(Route.Name.ServeletDetail).servelet("bookmarks"));
 * </pre>
 */
public final class Route {
    /** Every screen. QuickActions is a bottom sheet, so it has no route. */
    public enum Name {
        // Applets tab
        Main("Applets"), AllApplets("Applets"), Search("Search"), AppletDetail("Applet"), AppletRuntime("Runtime"),
        AppletSites("Websites & sign-in"), AppletStorage("Storage"), AppletVersion("Version & channel"),
        Uninstall("Uninstall"), AddApplet("Add applet"), InstallReview("Review"), InstallDone("Installed"),
        Updates("Updates"), UpdateReview("Update"),
        // Data tab
        Data("Data"), StorageOverview("Storage"), Servelets("Servelets"), ServeletDetail("Servelet"),
        Logs("Logs & diagnostics"), LogDetail("Log entry"), ExportLogs("Export logs"), Diagnostics("Diagnostics"),
        // Factory tab
        Factory("Factory"), FactorySignedOut("Factory"), Repo("Repository"), PullRequests("Pull requests"),
        PullRequest("Pull request"), Issues("Issues"), Issue("Issue"),
        // Assistant tab
        Assistant("Assistant"), AssistantDraft("New issue"), AssistantFeature("Feature request"),
        // Settings tab
        You("Settings"), Account("Git accounts"), SignIn("Sign in"), DeviceCode("Sign in"), Runtime("Runtime"),
        Permissions("Sites & permissions"), HomeDrawer("Home screen & drawer"), DeveloperOptions("Developer options"),
        Appearance("Appearance"), About("About"), Welcome("Welcome");

        /** The default title, used for the back link of the screen above until the screen sets its own. */
        public final String title;

        Name(String title) { this.title = title; }
    }

    /** Routes that hide the tab bar: full-screen flows and pages with their own action bar. */
    public static final Set<Name> MODAL = EnumSet.of(Name.Welcome, Name.SignIn, Name.DeviceCode, Name.InstallReview, Name.UpdateReview,
        Name.InstallDone, Name.Uninstall, Name.ExportLogs, Name.AssistantDraft, Name.PullRequest);

    public final Name name;
    public final String appletId, servelet, repo, logLine, filter;
    /** A pull request or issue number, 0 for none. */
    public final int number;
    /** Host flow data for flow screens, compared by identity; null for most routes. */
    public final Object payload;

    private Route(Name name, String appletId, String servelet, String repo, int number, String logLine, String filter, Object payload) {
        this.name = name; this.appletId = appletId; this.servelet = servelet; this.repo = repo;
        this.number = number; this.logLine = logLine; this.filter = filter; this.payload = payload;
    }

    public static Route of(Name name) { return new Route(name, null, null, null, 0, null, null, null); }

    public Route applet(String id) { return new Route(name, id, servelet, repo, number, logLine, filter, payload); }
    public Route servelet(String id) { return new Route(name, appletId, id, repo, number, logLine, filter, payload); }
    public Route repo(String fullName) { return new Route(name, appletId, servelet, fullName, number, logLine, filter, payload); }
    public Route number(int value) { return new Route(name, appletId, servelet, repo, value, logLine, filter, payload); }
    /** A log line, as its raw JSON text. */
    public Route logLine(String json) { return new Route(name, appletId, servelet, repo, number, json, filter, payload); }
    /** A screen-specific mode or filter, such as "clear" for Uninstall or a log category. */
    public Route filter(String value) { return new Route(name, appletId, servelet, repo, number, logLine, value, payload); }
    public Route payload(Object value) { return new Route(name, appletId, servelet, repo, number, logLine, filter, value); }

    /** Whether the tab bar hides while this route is on top. */
    public boolean modal() { return MODAL.contains(name); }

    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof Route)) return false;
        Route route = (Route) other;
        return name == route.name && number == route.number && Objects.equals(appletId, route.appletId)
            && Objects.equals(servelet, route.servelet) && Objects.equals(repo, route.repo)
            && Objects.equals(logLine, route.logLine) && Objects.equals(filter, route.filter) && payload == route.payload;
    }

    @Override public int hashCode() {
        return Objects.hash(name, appletId, servelet, repo, number, logLine, filter, System.identityHashCode(payload));
    }

    @Override public String toString() {
        StringBuilder out = new StringBuilder(name.name());
        if (appletId != null) out.append(" applet=").append(appletId);
        if (servelet != null) out.append(" servelet=").append(servelet);
        if (repo != null) out.append(" repo=").append(repo);
        if (number != 0) out.append(" #").append(number);
        if (filter != null) out.append(" filter=").append(filter);
        return out.toString();
    }
}
