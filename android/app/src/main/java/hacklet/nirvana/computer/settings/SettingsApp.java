package hacklet.nirvana.computer.settings;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import hacklet.nirvana.computer.R;
import hacklet.nirvana.computer.settings.data.GitLive;
import hacklet.nirvana.computer.settings.data.HostData;
import hacklet.nirvana.computer.settings.data.Models.Applet;
import hacklet.nirvana.computer.settings.data.Previews;
import hacklet.nirvana.computer.settings.screens.AddScreens;
import hacklet.nirvana.computer.ui.Ui;
import org.json.JSONObject;

/**
 * Moksha, the manager window's content. {@code Shell} creates one, adds {@link #root}
 * to its frame, calls {@link #render()} when the host shows the launcher, {@link #refresh()}
 * when the host sends new launcher entries, {@link #back()} on Android Back, and
 * {@link #configurationChanged()} when the font scale may have changed.
 *
 * <p>It owns the {@link Nav} (tabs and stacks), the {@link TabBar}, the {@link HostData} and the
 * {@link Screen} handed to every screen builder in {@link Screens}. The manager window stays
 * light whatever the system theme: screens build with a context whose night mode is forced off.
 */
public final class SettingsApp {
    private final Activity activity;
    private final Ui ui;
    private final Previews previews;
    private final HostData data;
    public final FrameLayout root;
    private final FrameLayout content;
    private final LinearLayout column;
    private TabBar tabBar;
    private final Nav nav;
    /** The add, review and install flow's state, kept across rebuilds and font changes. */
    private final AddScreens.Flow flow = new AddScreens.Flow();
    private Screen screen;
    private float fontScale;
    private boolean shown;
    /** A deep link that arrived before the first render: {page, appletId}. */
    private String[] pendingLink;

    public SettingsApp(Activity activity, Ui ui) {
        this.activity = activity;
        this.ui = ui;
        previews = new Previews(activity);
        data = new HostData(activity, ui, previews);
        Context themed = themed();
        root = new FrameLayout(themed);
        root.setBackgroundColor(Brand.PAGE);
        column = new LinearLayout(themed);
        column.setOrientation(LinearLayout.VERTICAL);
        content = new FrameLayout(themed);
        content.setBackgroundColor(Brand.PAGE);
        column.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        tabBar = new TabBar(themed, this::select);
        column.addView(tabBar, new LinearLayout.LayoutParams(-1, -2));
        root.addView(column, new FrameLayout.LayoutParams(-1, -1));
        nav = new Nav(content, route -> Screens.build(screen, route), this::changed);
        screen = new Screen(themed, activity, data, nav, ui, previews, flow);
        GitLive.get().listen(this::liveChanged);
    }

    /**
     * Live Factory data arrived or a Git account changed: rebuild the visible screen, except a
     * sign-in page, which would lose what the user is typing; it rebuilds when shown again.
     */
    private void liveChanged() {
        if (!shown) return;
        Route.Name top = nav.top().name;
        // Also the add page while its field or filter has focus, so typing isn't lost to a rebuild.
        if (top == Route.Name.SignIn || top == Route.Name.DeviceCode
                || top == Route.Name.AddApplet && activity.getCurrentFocus() instanceof android.widget.EditText) {
            changed();
            return;
        }
        nav.refresh();
    }

    /** The activity's Material theme in the current Moksha theme, at the current font scale. */
    private Context themed() {
        fontScale = activity.getResources().getConfiguration().fontScale;
        return Brand.themed(activity);
    }

    public Nav nav() { return nav; }

    public HostData data() { return data; }

    /** The host showed the launcher: show the Applets tab the first time, then keep where the user was. */
    public void render() {
        root.setVisibility(View.VISIBLE);
        if (!shown) {
            shown = true;
            data.invalidate();
            nav.show();
            if (!previews.welcomed()) nav.push(Route.of(Route.Name.Welcome));
            if (pendingLink != null) {
                String[] link = pendingLink;
                pendingLink = null;
                openLink(link[0], link[1]);
            }
            return;
        }
        refresh();
    }

    /**
     * Shows a page for an applet from its window: "info" opens its page on the Applets tab,
     * "report" a new issue draft for it on the Assistant tab, "updates" the Updates page, and
     * "version" its page with the versions of its repository to choose from. Back goes up to the
     * tab's home. A link before the first render waits for it; an unknown applet only shows the tab.
     */
    public void openLink(String page, String appletId) {
        if (!shown) {
            pendingLink = new String[] {page, appletId};
            return;
        }
        if (nav.modal() && nav.top().name == Route.Name.Welcome) return;
        Applet applet = data.applet(appletId);
        boolean known = applet != null;
        if ("report".equals(page)) {
            nav.restore(Nav.Tab.ASSISTANT, Route.of(Route.Name.AssistantDraft).applet(known ? appletId : null));
        } else if ("updates".equals(page)) {
            nav.restore(Nav.Tab.APPLETS, Route.of(Route.Name.Updates));
        } else if ("version".equals(page) && known && applet.entry != null) {
            nav.restore(Nav.Tab.APPLETS, Route.of(Route.Name.AppletDetail).applet(appletId));
            changeVersion(applet.entry);
        } else if (known) {
            nav.restore(Nav.Tab.APPLETS, Route.of(Route.Name.AppletDetail).applet(appletId));
        } else {
            nav.restore(Nav.Tab.APPLETS);
        }
    }

    /** New host data: re-read it and rebuild the visible screen; the others rebuild when shown. */
    public void refresh() {
        data.invalidate();
        if (!shown) return;
        nav.refresh();
    }

    public void hide() { root.setVisibility(View.GONE); }

    public boolean visible() { return root.getVisibility() == View.VISIBLE; }

    /** Android Back while the manager shows Settings; false lets the activity handle it. */
    public boolean back() { return visible() && shown && (AddScreens.back(screen) || nav.back()); }

    /** The configuration changed: a new font scale rebuilds every screen with it. Night mode is ignored. */
    public void configurationChanged() {
        if (activity.getResources().getConfiguration().fontScale == fontScale) return;
        rebuild();
    }

    /** Builds the tab bar and every screen again: after a font scale or Moksha theme change. */
    public void rebuild() {
        root.setBackgroundColor(Brand.PAGE);
        content.setBackgroundColor(Brand.PAGE);
        Brand.applySystemBars(activity);
        Context themed = themed();
        screen = new Screen(themed, activity, data, nav, ui, previews, flow);
        column.removeView(tabBar);
        tabBar = new TabBar(themed, this::select);
        column.addView(tabBar, new LinearLayout.LayoutParams(-1, -2));
        if (shown) nav.refresh();
        else changed();
    }

    // -----------------------------------------------------------------------------------------
    // The host's add, install and update flow, handed over by Shell while Settings shows

    /** A flow message; true when the flow shows it itself (null, "Reading…", "Downloading…"). */
    public boolean progress(String message) { return AddScreens.progress(screen, message); }

    public void repositoryApplets(JSONObject command) { AddScreens.repositoryApplets(screen, command); }

    public void review(JSONObject command) { AddScreens.review(screen, command); }

    public void installed(JSONObject command) { AddScreens.installed(screen, command); }

    /** A host error; true when the Add applet page shows it in its error box. */
    public boolean error(String message) { return AddScreens.error(screen, message); }

    /** A shared GitHub repository link: the Add applet page, finding that repository. */
    public void addFromRepository(String repository) { AddScreens.open(screen, repository, null); }

    /** "Use another version" of an installed GitHub applet (a launcher entry). */
    public void changeVersion(JSONObject entry) {
        AddScreens.changeVersion(screen, Ui.repositoryInput(entry.optString("sourceKind"), Ui.str(entry, "repository")),
            entry.optString("appletId"));
    }

    /** The Updates screen is on top, so an update check answers with a toast. */
    public boolean showsUpdates() {
        return visible() && nav.tab() == Nav.Tab.APPLETS && nav.top().name == Route.Name.Updates;
    }

    /** The themed context screens build with, for sheets Shell shows over Settings. */
    public Context context() { return screen.context; }

    private void select(Nav.Tab tab) { nav.select(tab); }

    private void changed() {
        tabBar.select(nav.tab());
        tabBar.setVisibility(nav.modal() ? View.GONE : View.VISIBLE);
        int updates = 0;
        for (Applet applet : data.applets()) if (applet.update != null) updates++;
        tabBar.badge(Nav.Tab.APPLETS, updates, updates == 1 ? "update" : "updates");
        int factory = data.factoryBadge();
        tabBar.badge(Nav.Tab.FACTORY, factory, "need you");
    }
}
