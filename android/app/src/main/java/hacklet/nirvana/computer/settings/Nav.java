package hacklet.nirvana.computer.settings;

import android.animation.ValueAnimator;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import hacklet.nirvana.computer.R;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.Map;

/**
 * The tabs and their back stacks (plan section 6.2). Each {@link Tab} keeps its own stack of
 * entries; the content frame shows the top entry of the active tab. Views are built lazily by
 * the {@link Builder} (which {@link SettingsApp} points at {@link Screens}) and kept while their
 * entry is on a stack, so going back restores a screen as it was, scroll included.
 *
 * <ul>
 *   <li>{@link #push} adds to the active tab; pushing the route already on top does nothing.</li>
 *   <li>{@link #open} switches tab and pushes: cross-tab links such as a servelet row.</li>
 *   <li>{@link #select} switches tab; selecting the active tab again pops it to its home.</li>
 *   <li>{@link #back} pops within the tab, then goes to the Applets home, then returns false so
 *       the activity handles Back.</li>
 *   <li>{@link #refresh} rebuilds the visible entry and marks the others stale.</li>
 *   <li>{@link #restore} builds a whole stack, for deep links.</li>
 * </ul>
 */
public final class Nav {
    /** The five tabs, with their home route, label and icon. */
    public enum Tab {
        APPLETS(Route.Name.Main, "Applets", R.drawable.ns_grid),
        DATA(Route.Name.Data, "Data", R.drawable.ns_database),
        FACTORY(Route.Name.Factory, "Factory", R.drawable.ns_branch),
        ASSISTANT(Route.Name.Assistant, "Assistant", R.drawable.ns_sparkle),
        YOU(Route.Name.You, "Settings", R.drawable.ns_settings);

        public final Route.Name home;
        public final String label;
        public final int icon;

        Tab(Route.Name home, String label, int icon) { this.home = home; this.label = label; this.icon = icon; }
    }

    /** Builds a route's view. The view's tag may be a {@code Kit.Page}, whose scroll Nav saves. */
    public interface Builder {
        View build(Route route);
    }

    /** Called after anything that changes the visible entry, the active tab or the tab bar's visibility. */
    public interface Listener {
        void changed();
    }

    private static final class Entry {
        final Route route;
        View view;
        int scrollY;
        boolean stale;
        String title;

        Entry(Route route) { this.route = route; this.title = route.name.title; }
    }

    private static final long SLIDE_MS = 200;

    private final FrameLayout content;
    private final Builder builder;
    private final Listener listener;
    private final Map<Tab, Deque<Entry>> stacks = new EnumMap<>(Tab.class);
    private Tab tab = Tab.APPLETS;
    private View shown;

    public Nav(FrameLayout content, Builder builder, Listener listener) {
        this.content = content;
        this.builder = builder;
        this.listener = listener;
        for (Tab each : Tab.values()) {
            Deque<Entry> stack = new ArrayDeque<>();
            stack.push(new Entry(Route.of(each.home)));
            stacks.put(each, stack);
        }
    }

    // -----------------------------------------------------------------------------------------
    // Reading

    public Tab tab() { return tab; }

    /** The route on top of the active tab. */
    public Route top() { return stacks.get(tab).peek().route; }

    /** The route on top of a tab. */
    public Route top(Tab of) { return stacks.get(of).peek().route; }

    /** How many entries the active tab holds; 1 at its home. */
    public int depth() { return stacks.get(tab).size(); }

    /** The visible entry is modal, so the tab bar hides. */
    public boolean modal() { return top().modal(); }

    /** The title of the entry under the top one, for a "&lt; Parent" link; null at a tab's home. */
    public String backLabel() {
        Iterator<Entry> entries = stacks.get(tab).iterator();
        entries.next();
        return entries.hasNext() ? entries.next().title : null;
    }

    /** Sets the title of the top entry, which the next screen's back link shows. */
    public void title(String title) {
        if (title != null) stacks.get(tab).peek().title = title;
    }

    // -----------------------------------------------------------------------------------------
    // Moving

    /** Shows the active tab's top entry, building it if needed. Call once after construction. */
    public void show() { display(0); }

    /** Adds a route to the active tab. */
    public void push(Route route) {
        Deque<Entry> stack = stacks.get(tab);
        if (stack.peek().route.equals(route)) return;
        save();
        stack.push(new Entry(route));
        display(1);
    }

    /** Switches to a tab and pushes the route onto it. A route equal to that tab's home pops it to home. */
    public void open(Tab target, Route route) {
        save();
        tab = target;
        Deque<Entry> stack = stacks.get(target);
        if (route.equals(Route.of(target.home))) {
            while (stack.size() > 1) stack.pop();
            display(0);
            return;
        }
        if (!stack.peek().route.equals(route)) stack.push(new Entry(route));
        display(0);
    }

    /** Selects a tab; selecting the active tab pops it to its home. */
    public void select(Tab target) {
        if (target == tab) {
            Deque<Entry> stack = stacks.get(tab);
            if (stack.size() == 1) {
                Entry home = stack.peek();
                if (home.view != null && home.view.getTag() instanceof Kit.Page) ((Kit.Page) home.view.getTag()).scroll.smoothScrollTo(0, 0);
                return;
            }
            while (stack.size() > 1) stack.pop();
            display(0);
            return;
        }
        save();
        tab = target;
        display(0);
    }

    /** Pops the top entry of the active tab. Returns false at the tab's home. */
    public boolean pop() {
        Deque<Entry> stack = stacks.get(tab);
        if (stack.size() <= 1) return false;
        stack.pop();
        display(-1);
        return true;
    }

    /** Pops entries off the active tab until {@code name} is on top; false when it isn't in the stack. */
    public boolean popTo(Route.Name name) {
        Deque<Entry> stack = stacks.get(tab);
        boolean found = false;
        for (Entry entry : stack) if (entry.route.name == name) { found = true; break; }
        if (!found) return false;
        if (stack.peek().route.name == name) return true;
        while (stack.peek().route.name != name) stack.pop();
        display(-1);
        return true;
    }

    /** Replaces the top entry of the active tab, as a flow moves from one step to the next. */
    public void replace(Route route) {
        Deque<Entry> stack = stacks.get(tab);
        if (stack.size() <= 1) { push(route); return; }
        stack.pop();
        stack.push(new Entry(route));
        display(0);
    }

    /** Whether a tab's stack holds a route that matches. */
    public boolean has(Tab target, java.util.function.Predicate<Route> match) {
        for (Entry entry : stacks.get(target)) if (match.test(entry.route)) return true;
        return false;
    }

    /**
     * Removes every entry of a tab that matches, wherever it is in the stack; the tab's home
     * stays. A flow uses it to close its steps. The active tab shows its new top.
     */
    public void drop(Tab target, java.util.function.Predicate<Route> match) {
        Deque<Entry> stack = stacks.get(target);
        Entry top = stack.peek(), home = stack.peekLast();
        stack.removeIf(entry -> entry != home && match.test(entry.route));
        if (target == tab && stack.peek() != top) display(-1);
    }

    /** Android Back: pop within the tab, then go to the Applets home; false when already there. */
    public boolean back() {
        if (pop()) return true;
        if (tab != Tab.APPLETS) {
            tab = Tab.APPLETS;
            display(0);
            return true;
        }
        return false;
    }

    /** Builds a whole stack on a tab and shows it, so Back goes up, not out. The tab's home is implied. */
    public void restore(Tab target, Route... routes) {
        Deque<Entry> stack = stacks.get(target);
        while (stack.size() > 1) stack.pop();
        for (Route route : routes) {
            if (route.equals(Route.of(target.home))) continue;
            if (!stack.peek().route.equals(route)) stack.push(new Entry(route));
        }
        tab = target;
        display(0);
    }

    /** Rebuilds the visible entry, keeping its scroll, and marks every other built entry stale. */
    public void refresh() {
        for (Deque<Entry> stack : stacks.values()) for (Entry entry : stack) entry.stale = true;
        save();
        Entry top = stacks.get(tab).peek();
        top.view = null;
        display(0);
    }

    // -----------------------------------------------------------------------------------------
    // Showing

    private void save() {
        Entry top = stacks.get(tab).peek();
        if (top.view != null && top.view.getTag() instanceof Kit.Page) top.scrollY = ((Kit.Page) top.view.getTag()).scroll.getScrollY();
    }

    /** Shows the active tab's top entry; {@code direction} 1 slides in from the end, -1 slides the old view out, 0 cuts. */
    private void display(int direction) {
        Entry top = stacks.get(tab).peek();
        if (top.view == null || top.stale) {
            View old = top.view;
            top.stale = false;
            top.view = builder.build(top.route);
            if (old != null && old.getParent() == content) content.removeView(old);
            if (top.view.getTag() instanceof Kit.Page && top.scrollY > 0) {
                int y = top.scrollY;
                ScrollRestore.after(((Kit.Page) top.view.getTag()).scroll, y);
            }
        } else if (top.view.getTag() instanceof Kit.Page) {
            Kit.Page page = (Kit.Page) top.view.getTag();
            if (page.scroll.getScrollY() != top.scrollY) ScrollRestore.after(page.scroll, top.scrollY);
        }
        View previous = shown;
        View next = top.view;
        shown = next;
        if (previous == next) {
            if (next.getParent() != content) attach(next);
            listener.changed();
            return;
        }
        if (next.getParent() != null && next.getParent() != content) ((ViewGroup) next.getParent()).removeView(next);
        if (next.getParent() != content) attach(next);
        next.setVisibility(View.VISIBLE);
        boolean animate = direction != 0 && previous != null && ValueAnimator.areAnimatorsEnabled() && content.getWidth() > 0;
        float width = content.getWidth() * (content.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -1 : 1);
        if (animate && direction > 0) {
            next.bringToFront();
            next.setTranslationX(width);
            next.animate().translationX(0).setDuration(SLIDE_MS).withEndAction(() -> detach(previous)).start();
        } else if (animate) {
            previous.bringToFront();
            next.setTranslationX(0);
            previous.animate().translationX(width).setDuration(SLIDE_MS).withEndAction(() -> {
                previous.setTranslationX(0);
                detach(previous);
            }).start();
        } else {
            next.setTranslationX(0);
            if (previous != null) detach(previous);
        }
        next.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        listener.changed();
    }

    private void attach(View view) {
        content.addView(view, new FrameLayout.LayoutParams(-1, -1));
    }

    /**
     * Takes a view out of the frame unless it is shown again by now. Views on a stack are kept in
     * their entry; views popped off are dropped here.
     */
    private void detach(View view) {
        if (view == null || view == shown) return;
        view.animate().cancel();
        view.setTranslationX(0);
        if (view.getParent() == content) content.removeView(view);
    }

    /** Sets a scroll position once the scroll view has laid out its content. */
    private static final class ScrollRestore {
        static void after(android.widget.ScrollView scroll, int y) {
            scroll.post(() -> scroll.scrollTo(0, y));
        }
    }
}
