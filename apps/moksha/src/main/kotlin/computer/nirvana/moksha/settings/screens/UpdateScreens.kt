package computer.nirvana.moksha.settings.screens

import android.view.View
import android.widget.LinearLayout
import computer.nirvana.moksha.R
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.settings.Controls
import computer.nirvana.moksha.settings.Kit
import computer.nirvana.moksha.settings.Route
import computer.nirvana.moksha.settings.Route.Companion.of
import computer.nirvana.moksha.settings.Screen
import computer.nirvana.moksha.settings.Status
import computer.nirvana.moksha.settings.Status.Tone
import computer.nirvana.moksha.settings.Visuals
import computer.nirvana.moksha.settings.data.Copy
import computer.nirvana.moksha.settings.data.Models
import computer.nirvana.moksha.ui.Ui

/**
 * Updates (the offered updates, grouped as `ui/Manage` groups them) and UpdateReview (the
 * review of an update, ported from `ui/Review`), plan 7.2. "Update all" reviews the plain
 * updates one after the other: the host runs one flow at a time and ends it after an install, so
 * InstallDone offers the next one.
 */
object UpdateScreens {
    fun updates(ctx: Screen, route: Route): View? {
        val context = ctx.context
        ctx.title("Updates")
        val page =
            Kit.Page(context, Kit.bar(context, ctx.backLabel(), ctx::back, "Updates"))
        val review: MutableList<Models.Applet> = ArrayList<Models.Applet>()
        val plain: MutableList<Models.Applet> = ArrayList<Models.Applet>()
        val newer: MutableList<Models.Applet> = ArrayList<Models.Applet>()
        val withdrawn: MutableList<Models.Applet> = ArrayList<Models.Applet>()
        val unchecked: MutableList<Models.Applet> = ArrayList<Models.Applet>()
        for (applet in ctx.data.applets()) {
            if (applet.updateProblem != null) unchecked.add(applet)
            val update = applet.update
            if (update == null) continue
            if (update.withdrawn) withdrawn.add(applet)
            else if (update.version != null) (if (update.needsReview()) review else plain).add(
                applet
            )
            else if (update.incompatible != null) newer.add(applet)
        }

        if (review.isEmpty() && plain.isEmpty() && newer.isEmpty() && withdrawn.isEmpty()) {
            page.inset(
                Kit.empty(
                    context, R.drawable.ns_check_circle, "No updates available",
                    "Moksha checks GitHub and GitLab for updates. To update a local file or development build, add the new version yourself.",
                    null, null
                ), 24
            )
        }
        if (!review.isEmpty()) {
            page.add(Kit.section(context, "Needs your review"))
            val card = page.card()
            for (applet in review) {
                val update = applet.update ?: continue
                val asks: MutableList<String?> = ArrayList<String?>()
                for (origin in update.newOrigins) asks.add("new site " + Ui.host(origin))
                for (service in update.newServices) asks.add("new service " + service)
                if (update.gainsStorage) asks.add("keeps data on this phone")
                card.add(
                    item(
                        ctx, applet, arrow(applet) + " · asks for " + Ui.and(asks),
                        Controls.smallPrimary(
                            context,
                            "Review",
                            Runnable { ctx.actions.checkUpdates(applet.id, true) })
                    )
                )
            }
        }
        if (!plain.isEmpty()) {
            val all: View? = if (plain.size > 1) Controls.text(
                context,
                "Update all",
                Runnable { updateAll(ctx, plain) }) else null
            page.add(
                if (all == null) Kit.section(context, "No new permissions") else Kit.section(
                    context,
                    "No new permissions",
                    all
                )
            )
            val card = page.card()
            for (applet in plain) {
                card.add(
                    item(
                        ctx, applet, arrow(applet) + " · same sites and services",
                        Controls.small(
                            context,
                            "Update",
                            Runnable { ctx.actions.checkUpdates(applet.id, true) })
                    )
                )
            }
        }
        if (!newer.isEmpty()) {
            page.add(Kit.section(context, "Needs a newer version of Moksha"))
            val card = page.card()
            for (applet in newer) {
                card.add(
                    item(
                        ctx,
                        applet,
                        applet.update?.incompatible + " requires a newer version of Moksha. You can keep using your current applet.",
                        null
                    )
                )
            }
        }
        if (!withdrawn.isEmpty()) {
            page.add(Kit.section(context, "Release withdrawn"))
            val card = page.card()
            for (applet in withdrawn) {
                val offered = applet.update?.version
                val installed = applet.version
                val buttons = Kit.horizontal(context)
                if (offered != null) buttons.addView(
                    Controls.smallPrimary(
                        context,
                        "Install " + offered,
                        Runnable { ctx.actions.checkUpdates(applet.id, true) })
                )
                val layout = LinearLayout.LayoutParams(-2, -2)
                layout.setMarginStart(if (offered != null) Brand.dp(context, 8f) else 0)
                layout.topMargin = Brand.dp(context, 8f)
                buttons.addView(
                    Controls.small(
                        context, "Keep " + (if (installed != null) installed else "this version"),
                        Runnable { ctx.actions.keepVersion(applet.id) }), layout
                )
                card.add(
                    Kit.Row(context)
                        .applet(applet.name, applet.accent, applet.icon, Brand.TILE_LIST)
                        .title(applet.name)
                        .subtitle(
                            ("The publisher withdrew " + (if (installed != null) installed else "this release") + ". "
                                    + (if (offered != null) offered + " is available instead." else "No other version is available."))
                        ).subtitleLines(4)
                        .below(buttons).build()
                )
            }
        }

        if (!unchecked.isEmpty()) {
            page.add(Kit.section(context, "Couldn't check"))
            val card = page.card()
            for (applet in unchecked) {
                card.add(
                    Kit.Row(context)
                        .applet(applet.name, applet.accent, applet.icon, Brand.TILE_LIST)
                        .title(applet.name)
                        .subtitle(applet.updateProblem).subtitleLines(4).chevron()
                        .click(Runnable { ctx.push(of(Route.Name.AppletDetail).applet(applet.id)) })
                        .build()
                )
            }
            page.add(
                Kit.footer(
                    context,
                    "These applets keep working. Moksha checks them again next time."
                )
            )
        }

        page.add(Kit.section(context, "Checking"))
        page.card()
            .add(
                Kit.Row(context).icon(R.drawable.ns_refresh, Brand.ACCENT)
                    .title("Check for updates").titleColor(Brand.ACCENT)
                    .subtitle(Copy.lastChecked(ctx.data.updatesCheckedAt()))
                    .click(Runnable { ctx.actions.checkUpdates(null, true) }).build()
            )
        return page.root
    }

    /** Reviews the first plain update now; InstallDone offers each of the others in turn. */
    private fun updateAll(ctx: Screen, plain: MutableList<Models.Applet>) {
        ctx.flow.updates.clear()
        for (i in 1..<plain.size) ctx.flow.updates.add(
            arrayOf<String?>(
                plain.get(i).id,
                plain.get(i).name
            )
        )
        ctx.actions.checkUpdates(plain.get(0).id, true)
    }

    private fun arrow(applet: Models.Applet): String {
        val from = applet.version
        val to = applet.update?.version
        return (if (from != null) from + " → " else "") + (if (to != null) to else "")
    }

    private fun item(ctx: Screen, applet: Models.Applet, detail: String?, trailing: View?): View? {
        val row =
            Kit.Row(ctx.context).applet(applet.name, applet.accent, applet.icon, Brand.TILE_LIST)
                .title(applet.name)
                .subtitle(detail).subtitleLines(4)
        if (trailing != null) row.accessory(trailing)
        return row.build()
    }

    // -----------------------------------------------------------------------------------------
    // UpdateReview
    fun updateReview(ctx: Screen, route: Route): View? {
        val review = ctx.flow.review
        if (review == null) return null
        val context = ctx.context
        val outcome = review.optJSONObject("outcome")
        val previous = review.optJSONObject("previous")
        val name = AddScreens.name(review)
        val version = AddScreens.version(review)
        val from = if (outcome != null && Ui.str(
                outcome,
                "from"
            ) != null
        ) outcome.optString("from") else if (previous == null) null else Ui.str(previous, "version")
        val oldOrigins =
            if (previous == null) ArrayList<String?>() else Ui.strings(previous.optJSONArray("origins"))
        val oldServices =
            if (previous == null) ArrayList<String?>() else Ui.strings(previous.optJSONArray("services"))
        val oldStorage = previous != null && previous.optBoolean("storage")
        val storage = AddScreens.storage(review)
        val newOrigins: MutableList<String?> = ArrayList<String?>()
        val keptOrigins: MutableList<String?> = ArrayList<String?>()
        val newServices: MutableList<String?> = ArrayList<String?>()
        val keptServices: MutableList<String?> = ArrayList<String?>()
        for (origin in AddScreens.origins(review)) (if (oldOrigins.contains(origin)) keptOrigins else newOrigins).add(
            origin
        )
        for (service in AddScreens.services(review)) (if (oldServices.contains(service)) keptServices else newServices).add(
            service
        )
        val gainsStorage = storage && !oldStorage

        ctx.title("Update")
        val page = Kit.Page(
            context,
            Kit.flowBar(context, "Not now", Runnable { AddScreens.answer(ctx, false) }, null, null)
        )
        page.add(AddScreens.identity(ctx, review))
        page.column.addView(
            Brand.text(
                context,
                ("Update " + name + (if (from != null) " from " + from else "") + " to "
                        + (if (version != null) version else "this build") + "."),
                Brand.Style.BODY,
                Brand.MUTED
            ), Kit.margins(context, 20, 4, 0)
        )

        val changes = newOrigins.size + newServices.size + (if (gainsStorage) 1 else 0)
        if (changes > 0) {
            page.add(
                Kit.section(
                    context,
                    if (changes == 1) "1 change to review" else changes.toString() + " changes to review"
                )
            )
            val card = page.card()
            for (origin in newOrigins) {
                card.add(
                    Kit.Row(context).icon(R.drawable.ns_globe, Brand.ACCENT)
                        .title("Can read and change your data on " + Ui.host(origin))
                        .subtitle("Can act on your behalf while you're signed in").subtitleLines(2)
                        .pill("New", Tone.AMBER).build()
                )
            }
            for (service in newServices) {
                card.add(
                    Kit.Row(context).icon(R.drawable.ns_server, Brand.ACCENT)
                        .title("New outside service: " + service)
                        .subtitle("Sends data to a server the developer runs").subtitleLines(2)
                        .pill("New", Tone.AMBER).build()
                )
            }
            if (gainsStorage) {
                card.add(
                    Kit.Row(context).icon(R.drawable.ns_database, Brand.ACCENT)
                        .title("Keeps data on this phone")
                        .subtitle("Erased when you remove the applet").pill("New", Tone.AMBER)
                        .build()
                )
            }
        } else {
            page.inset(
                Status.note(
                    context, Status.Note.INFO, R.drawable.ns_check_circle, "No new permissions.",
                    "This update uses the same websites and services."
                ), 12
            )
        }
        if (!keptOrigins.isEmpty() || !keptServices.isEmpty() || (storage && oldStorage)) {
            page.add(Kit.section(context, "Unchanged"))
            val card = page.card()
            for (origin in keptOrigins) card.add(
                Kit.Row(context).icon(R.drawable.ns_globe, Brand.MUTED).title(Ui.host(origin))
                    .build()
            )
            for (service in keptServices) card.add(
                Kit.Row(context).icon(R.drawable.ns_server, Brand.MUTED).title(service)
                    .subtitle("Outside service").build()
            )
            if (storage && oldStorage) card.add(
                Kit.Row(context).icon(R.drawable.ns_database, Brand.MUTED)
                    .title("Data on this phone").build()
            )
        }

        // Preview: what the release says is new and what it changes for its servelets (ADD-7).
        val applet = ctx.data.applet(review.optString("appletId"))
        val update = if (applet == null) null else applet.update
        if (ctx.previews.on() && update != null && update.notes != null) {
            page.add(Kit.sectionPreview(context, "What's new"))
            page.card().padded(Visuals.richText(context, update.notes.orEmpty()))
            if (update.impact != null) {
                page.add(Kit.sectionPreview(context, "Changes to servelets"))
                page.card().padded(Brand.text(context, update.impact, Brand.Style.BODY, Brand.INK))
            }
            page.add(Kit.previewFooter(context))
        }

        AddScreens.publisher(ctx, page, review)
        AddScreens.warnings(ctx, page, review)
        AddScreens.notes(ctx, page, review)
        AddScreens.identityAndSource(ctx, page, review)
        page.add(Kit.footer(context, "You keep your saved data."))
        page.bottom(
            Controls.actionBar(
                context,
                Controls.secondary(context, "Not now", Runnable { AddScreens.answer(ctx, false) }),
                Controls.primary(
                    context,
                    if (version != null) "Update to " + version else "Update",
                    Runnable { AddScreens.answer(ctx, true) })
            )
        )
        return page.root
    }
}
