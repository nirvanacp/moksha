package hacklet.nirvana.computer.settings.screens;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import hacklet.nirvana.computer.R;
import hacklet.nirvana.computer.settings.Brand;
import hacklet.nirvana.computer.settings.Controls;
import hacklet.nirvana.computer.settings.Kit;
import hacklet.nirvana.computer.settings.Route;
import hacklet.nirvana.computer.settings.Screen;
import hacklet.nirvana.computer.settings.Status;
import hacklet.nirvana.computer.settings.Visuals;
import hacklet.nirvana.computer.settings.data.Copy;
import hacklet.nirvana.computer.settings.data.Models.Applet;
import hacklet.nirvana.computer.settings.data.Models.Update;
import hacklet.nirvana.computer.ui.Ui;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/**
 * Updates (the offered updates, grouped as {@code ui/Manage} groups them) and UpdateReview (the
 * review of an update, ported from {@code ui/Review}), plan 7.2. "Update all" reviews the plain
 * updates one after the other: the host runs one flow at a time and ends it after an install, so
 * InstallDone offers the next one.
 */
public final class UpdateScreens {
    private UpdateScreens() {}

    public static View updates(Screen ctx, Route route) {
        Context context = ctx.context;
        ctx.title("Updates");
        Kit.Page page = new Kit.Page(context, Kit.bar(context, ctx.backLabel(), ctx::back, "Updates"));
        List<Applet> review = new ArrayList<>(), plain = new ArrayList<>(), newer = new ArrayList<>(), withdrawn = new ArrayList<>();
        List<Applet> unchecked = new ArrayList<>();
        for (Applet applet : ctx.data.applets()) {
            if (applet.updateProblem != null) unchecked.add(applet);
            Update update = applet.update;
            if (update == null) continue;
            if (update.withdrawn) withdrawn.add(applet);
            else if (update.version != null) (update.needsReview() ? review : plain).add(applet);
            else if (update.incompatible != null) newer.add(applet);
        }

        if (review.isEmpty() && plain.isEmpty() && newer.isEmpty() && withdrawn.isEmpty()) {
            page.inset(Kit.empty(context, R.drawable.ns_check_circle, "No updates available",
                "Moksha checks GitHub and GitLab for updates. To update a local file or development build, add the new version yourself.",
                null, null), 24);
        }
        if (!review.isEmpty()) {
            page.add(Kit.section(context, "Needs your review"));
            Kit.Card card = page.card();
            for (Applet applet : review) {
                Update update = applet.update;
                List<String> asks = new ArrayList<>();
                for (String origin : update.newOrigins) asks.add("new site " + Ui.host(origin));
                for (String service : update.newServices) asks.add("new service " + service);
                if (update.gainsStorage) asks.add("keeps data on this phone");
                card.add(item(ctx, applet, arrow(applet) + " · asks for " + Ui.and(asks),
                    Controls.smallPrimary(context, "Review", () -> ctx.actions.checkUpdates(applet.id, true))));
            }
        }
        if (!plain.isEmpty()) {
            View all = plain.size() > 1 ? Controls.text(context, "Update all", () -> updateAll(ctx, plain)) : null;
            page.add(all == null ? Kit.section(context, "No new permissions") : Kit.section(context, "No new permissions", all));
            Kit.Card card = page.card();
            for (Applet applet : plain) {
                card.add(item(ctx, applet, arrow(applet) + " · same sites and services",
                    Controls.small(context, "Update", () -> ctx.actions.checkUpdates(applet.id, true))));
            }
        }
        if (!newer.isEmpty()) {
            page.add(Kit.section(context, "Needs a newer version of Moksha"));
            Kit.Card card = page.card();
            for (Applet applet : newer) {
                card.add(item(ctx, applet, applet.update.incompatible + " requires a newer version of Moksha. You can keep using your current applet.", null));
            }
        }
        if (!withdrawn.isEmpty()) {
            page.add(Kit.section(context, "Release withdrawn"));
            Kit.Card card = page.card();
            for (Applet applet : withdrawn) {
                String offered = applet.update.version, installed = applet.version;
                LinearLayout buttons = Kit.horizontal(context);
                if (offered != null) buttons.addView(Controls.smallPrimary(context, "Install " + offered, () -> ctx.actions.checkUpdates(applet.id, true)));
                LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
                layout.setMarginStart(offered != null ? Brand.dp(context, 8) : 0);
                layout.topMargin = Brand.dp(context, 8);
                buttons.addView(Controls.small(context, "Keep " + (installed != null ? installed : "this version"),
                    () -> ctx.actions.keepVersion(applet.id)), layout);
                card.add(new Kit.Row(context).applet(applet.name, applet.accent, applet.icon, Brand.TILE_LIST).title(applet.name)
                    .subtitle("The publisher withdrew " + (installed != null ? installed : "this release") + ". "
                        + (offered != null ? offered + " is available instead." : "No other version is available.")).subtitleLines(4)
                    .below(buttons).build());
            }
        }

        if (!unchecked.isEmpty()) {
            page.add(Kit.section(context, "Couldn't check"));
            Kit.Card card = page.card();
            for (Applet applet : unchecked) {
                card.add(new Kit.Row(context).applet(applet.name, applet.accent, applet.icon, Brand.TILE_LIST).title(applet.name)
                    .subtitle(applet.updateProblem).subtitleLines(4).chevron()
                    .click(() -> ctx.push(Route.of(Route.Name.AppletDetail).applet(applet.id))).build());
            }
            page.add(Kit.footer(context, "These applets keep working. Moksha checks them again next time."));
        }

        page.add(Kit.section(context, "Checking"));
        page.card().add(new Kit.Row(context).icon(R.drawable.ns_refresh, Brand.ACCENT).title("Check for updates").titleColor(Brand.ACCENT)
            .subtitle(Copy.lastChecked(ctx.data.updatesCheckedAt())).click(() -> ctx.actions.checkUpdates(null, true)).build());
        return page.root;
    }

    /** Reviews the first plain update now; InstallDone offers each of the others in turn. */
    private static void updateAll(Screen ctx, List<Applet> plain) {
        ctx.flow.updates.clear();
        for (int i = 1; i < plain.size(); i++) ctx.flow.updates.add(new String[] {plain.get(i).id, plain.get(i).name});
        ctx.actions.checkUpdates(plain.get(0).id, true);
    }

    private static String arrow(Applet applet) {
        String from = applet.version, to = applet.update.version;
        return (from != null ? from + " → " : "") + (to != null ? to : "");
    }

    private static View item(Screen ctx, Applet applet, String detail, View trailing) {
        Kit.Row row = new Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, Brand.TILE_LIST).title(applet.name)
            .subtitle(detail).subtitleLines(4);
        if (trailing != null) row.accessory(trailing);
        return row.build();
    }

    // -----------------------------------------------------------------------------------------
    // UpdateReview

    public static View updateReview(Screen ctx, Route route) {
        JSONObject review = ctx.flow.review;
        if (review == null) return null;
        Context context = ctx.context;
        JSONObject outcome = review.optJSONObject("outcome");
        JSONObject previous = review.optJSONObject("previous");
        String name = AddScreens.name(review), version = AddScreens.version(review);
        String from = outcome != null && Ui.str(outcome, "from") != null ? outcome.optString("from") : previous == null ? null : Ui.str(previous, "version");
        List<String> oldOrigins = previous == null ? new ArrayList<>() : Ui.strings(previous.optJSONArray("origins"));
        List<String> oldServices = previous == null ? new ArrayList<>() : Ui.strings(previous.optJSONArray("services"));
        boolean oldStorage = previous != null && previous.optBoolean("storage"), storage = AddScreens.storage(review);
        List<String> newOrigins = new ArrayList<>(), keptOrigins = new ArrayList<>(), newServices = new ArrayList<>(), keptServices = new ArrayList<>();
        for (String origin : AddScreens.origins(review)) (oldOrigins.contains(origin) ? keptOrigins : newOrigins).add(origin);
        for (String service : AddScreens.services(review)) (oldServices.contains(service) ? keptServices : newServices).add(service);
        boolean gainsStorage = storage && !oldStorage;

        ctx.title("Update");
        Kit.Page page = new Kit.Page(context, Kit.flowBar(context, "Not now", () -> AddScreens.answer(ctx, false), null, null));
        page.add(AddScreens.identity(ctx, review));
        page.column.addView(Brand.text(context, "Update " + name + (from != null ? " from " + from : "") + " to "
            + (version != null ? version : "this build") + ".", Brand.Style.BODY, Brand.MUTED), Kit.margins(context, 20, 4, 0));

        int changes = newOrigins.size() + newServices.size() + (gainsStorage ? 1 : 0);
        if (changes > 0) {
            page.add(Kit.section(context, changes == 1 ? "1 change to review" : changes + " changes to review"));
            Kit.Card card = page.card();
            for (String origin : newOrigins) {
                card.add(new Kit.Row(context).icon(R.drawable.ns_globe, Brand.ACCENT).title("Can read and change your data on " + Ui.host(origin))
                    .subtitle("Can act on your behalf while you're signed in").subtitleLines(2).pill("New", Status.Tone.AMBER).build());
            }
            for (String service : newServices) {
                card.add(new Kit.Row(context).icon(R.drawable.ns_server, Brand.ACCENT).title("New outside service: " + service)
                    .subtitle("Sends data to a server the developer runs").subtitleLines(2).pill("New", Status.Tone.AMBER).build());
            }
            if (gainsStorage) {
                card.add(new Kit.Row(context).icon(R.drawable.ns_database, Brand.ACCENT).title("Keeps data on this phone")
                    .subtitle("Erased when you remove the applet").pill("New", Status.Tone.AMBER).build());
            }
        } else {
            page.inset(Status.note(context, Status.Note.INFO, R.drawable.ns_check_circle, "No new permissions.",
                "This update uses the same websites and services."), 12);
        }
        if (!keptOrigins.isEmpty() || !keptServices.isEmpty() || (storage && oldStorage)) {
            page.add(Kit.section(context, "Unchanged"));
            Kit.Card card = page.card();
            for (String origin : keptOrigins) card.add(new Kit.Row(context).icon(R.drawable.ns_globe, Brand.MUTED).title(Ui.host(origin)).build());
            for (String service : keptServices) card.add(new Kit.Row(context).icon(R.drawable.ns_server, Brand.MUTED).title(service).subtitle("Outside service").build());
            if (storage && oldStorage) card.add(new Kit.Row(context).icon(R.drawable.ns_database, Brand.MUTED).title("Data on this phone").build());
        }

        // Preview: what the release says is new and what it changes for its servelets (ADD-7).
        Applet applet = ctx.data.applet(review.optString("appletId"));
        Update update = applet == null ? null : applet.update;
        if (ctx.previews.on() && update != null && update.notes != null) {
            page.add(Kit.sectionPreview(context, "What's new"));
            page.card().padded(Visuals.richText(context, update.notes));
            if (update.impact != null) {
                page.add(Kit.sectionPreview(context, "Changes to servelets"));
                page.card().padded(Brand.text(context, update.impact, Brand.Style.BODY, Brand.INK));
            }
            page.add(Kit.previewFooter(context));
        }

        AddScreens.publisher(ctx, page, review);
        AddScreens.warnings(ctx, page, review);
        AddScreens.notes(ctx, page, review);
        AddScreens.identityAndSource(ctx, page, review);
        page.add(Kit.footer(context, "You keep your saved data."));
        page.bottom(Controls.actionBar(context, Controls.secondary(context, "Not now", () -> AddScreens.answer(ctx, false)),
            Controls.primary(context, version != null ? "Update to " + version : "Update", () -> AddScreens.answer(ctx, true))));
        return page.root;
    }
}
