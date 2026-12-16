package computer.nirvana.moksha.settings;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import computer.nirvana.moksha.settings.data.Data;
import computer.nirvana.moksha.settings.data.Previews;
import computer.nirvana.moksha.settings.screens.AddScreens;
import computer.nirvana.moksha.ui.Ui;

/**
 * What every screen builder gets: the themed {@link #context} to build views with, the
 * {@link #data} to read, the {@link #nav} to move with, and the shell's {@link #actions} to act
 * with. One instance lives as long as the manager window; screens must not keep it in statics.
 *
 * <p>A screen is a static method {@code View build(Screen ctx, Route route)} in a file under
 * {@code settings/screens/}, registered in {@link Screens}. It returns a {@code Kit.Page}'s root
 * (so Nav keeps its scroll) and reads its arguments from the route:
 *
 * <pre>
 * static View detail(Screen ctx, Route route) {
 *     Applet applet = ctx.data.applet(route.appletId);
 *     Kit.Page page = new Kit.Page(ctx.context, null);
 *     page.add(Kit.backTitle(ctx.context, ctx.backLabel(), ctx::back, applet.name, null));
 *     ctx.title(applet.name);
 *     page.card().add(Kit.nav(ctx.context, R.drawable.ns_drive, Brand.TILE_STORAGE, "Storage", null,
 *         () -> ctx.push(Route.of(Route.Name.AppletStorage).applet(applet.id))));
 *     return page.root;
 * }
 * </pre>
 *
 * <p>Screens call the host only through {@link #actions} ({@link Ui.Actions}, which {@code Shell}
 * implements); they never send host events. After an action that changes what screens show,
 * call {@link #refresh()}; the host's own updates refresh through {@code SettingsApp.refresh()}.
 */
public final class Screen {
    /** The light-themed context to build views with (Material widgets stay light). */
    public final Context context;
    public final Activity activity;
    public final Data data;
    public final Nav nav;
    public final Ui.Actions actions;
    public final Previews previews;
    /** Settings' own preferences ({@link Previews#PREFS}). */
    public final SharedPreferences prefs;
    /** The add, install and update flow's state, which outlives the screens that show it. */
    public final AddScreens.Flow flow;
    private final Ui ui;

    Screen(Context context, Activity activity, Data data, Nav nav, Ui ui, Previews previews, AddScreens.Flow flow) {
        this.context = context;
        this.activity = activity;
        this.data = data;
        this.nav = nav;
        this.ui = ui;
        this.actions = ui.actions;
        this.previews = previews;
        this.prefs = previews.prefs();
        this.flow = flow;
    }

    public void push(Route route) { nav.push(route); }

    public void push(Route.Name name) { nav.push(Route.of(name)); }

    public void open(Nav.Tab tab, Route route) { nav.open(tab, route); }

    public void back() { nav.pop(); }

    /** Rebuilds the visible screen and marks the others stale. */
    public void refresh() { nav.refresh(); }

    /** Names the screen being built, for the next screen's back link. */
    public void title(String title) { nav.title(title); }

    /** The title of the screen below, for this screen's "&lt; Parent" link; null at a tab's home. */
    public String backLabel() {
        String label = nav.backLabel();
        return label == null ? "Back" : label;
    }

    /** The shell's UI state, for flows that need the host's launcher entries as they came. */
    public Ui ui() { return ui; }
}
