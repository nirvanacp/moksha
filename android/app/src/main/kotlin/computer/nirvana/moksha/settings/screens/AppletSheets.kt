package computer.nirvana.moksha.settings.screens

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import computer.nirvana.moksha.R
import computer.nirvana.moksha.settings.Brand
import computer.nirvana.moksha.settings.Kit
import computer.nirvana.moksha.settings.Kit.Card
import computer.nirvana.moksha.settings.Nav
import computer.nirvana.moksha.settings.Route
import computer.nirvana.moksha.settings.Route.Companion.of
import computer.nirvana.moksha.settings.Screen
import computer.nirvana.moksha.settings.Sheets
import computer.nirvana.moksha.settings.Status
import computer.nirvana.moksha.settings.Status.Tone
import computer.nirvana.moksha.settings.Visuals
import computer.nirvana.moksha.settings.data.Copy
import computer.nirvana.moksha.settings.data.Models

/**
 * The applet sheets of plan 7.1: QuickActions (the long-press sheet, a port of Home.options) and
 * HomeDrawer (home screen and app drawer). Every action here is wired.
 */
object AppletSheets {
    /** HOME-3: the applet's header, Open / Update / Home screen / Share link, then the rows. */
    @JvmStatic fun quickActions(ctx: Screen, applet: Models.Applet?): BottomSheetDialog? {
        if (applet == null || applet.erasing) return null
        val content = Kit.vertical(ctx.context)
        val sheet = arrayOfNulls<BottomSheetDialog>(1)
        val dismiss = Runnable { sheet[0]?.dismiss() }

        content.addView(header(ctx, applet))

        val offered = AppletsScreens.offered(applet)
        val runs = !applet.incompatible
        val share = shareUrl(applet)
        val actions = Kit.quickActions(
            ctx.context,
            Kit.Action(R.drawable.ns_play, "Open", Runnable {
                dismiss.run()
                ctx.actions.openApplet(applet.id)
            }, runs),
            if (offered != null)
                Kit.Action(R.drawable.ns_arrow_up, "Update to " + offered, Runnable {
                    dismiss.run()
                    ctx.actions.checkUpdates(applet.id, true)
                })
            else
                Kit.Action(R.drawable.ns_refresh, "Check for update", Runnable {
                    dismiss.run()
                    ctx.actions.checkUpdates(applet.id, true)
                }),
            Kit.Action(R.drawable.ns_home_screen, "Home screen", Runnable {
                dismiss.run()
                ctx.actions.addToHomeScreen(applet.id)
            }, runs),
            Kit.Action(R.drawable.ns_share, "Share link", if (share == null) null else Runnable {
                dismiss.run()
                shareLink(ctx, applet, share)
            }, share != null)
        )
        val grey = Kit.vertical(ctx.context)
        grey.setBackgroundColor(Brand.PAGE)
        grey.setPadding(
            Brand.dp(ctx.context, 16f),
            Brand.dp(ctx.context, 12f),
            Brand.dp(ctx.context, 16f),
            Brand.dp(ctx.context, 16f)
        )
        grey.addView(actions, LinearLayout.LayoutParams(-1, -2))

        val card = Card(ctx.context)
        card.add(
            Kit.nav(
                ctx.context,
                R.drawable.ns_grid,
                Brand.TILE_APPLETS,
                "Home screen & app drawer",
                null,
                Runnable {
                    dismiss.run()
                    homeDrawer(ctx, applet)
                })
        )
        if (ctx.nav.top().name != Route.Name.AppletDetail) {
            card.add(
                Kit.nav(
                    ctx.context, R.drawable.ns_info, Brand.TILE_ABOUT, "Applet info", null,
                    Runnable {
                        dismiss.run()
                        ctx.push(of(Route.Name.AppletDetail).applet(applet.id))
                    })
            )
        }
        card.add(
            Kit.nav(
                ctx.context, R.drawable.ns_list, Brand.TILE_LOGS, "View logs", null,
                Runnable {
                    dismiss.run()
                    ctx.open(Nav.Tab.DATA, of(Route.Name.Logs).applet(applet.id))
                })
        )
        card.add(
            Kit.nav(
                ctx.context, R.drawable.ns_bug, Brand.TILE_ASSISTANT, "Report a problem", null,
                Runnable {
                    dismiss.run()
                    ctx.open(Nav.Tab.ASSISTANT, of(Route.Name.AssistantDraft).applet(applet.id))
                })
        )
        grey.addView(card, Kit.margins(ctx.context, 0, 12, 0))

        val danger = Card(ctx.context)
        danger.add(
            Kit.action(
                ctx.context, "Uninstall", true, null,
                Runnable {
                    dismiss.run()
                    ctx.push(of(Route.Name.Uninstall).applet(applet.id))
                })
        )
        grey.addView(danger, Kit.margins(ctx.context, 0, 12, 0))

        content.addView(grey, LinearLayout.LayoutParams(-1, -2))
        sheet[0] = Sheets.show(ctx.context, null, content)
        return sheet[0]
    }

    /** The tile, name and "Version 0.4.0 · from github.com/…" line at the top of the applet sheets. */
    private fun header(ctx: Screen, applet: Models.Applet): View {
        val header = Kit.horizontal(ctx.context)
        header.setGravity(Gravity.CENTER_VERTICAL)
        header.setPadding(
            Brand.dp(ctx.context, 20f),
            0,
            Brand.dp(ctx.context, 20f),
            Brand.dp(ctx.context, 12f)
        )
        header.addView(
            Visuals.appletTile(
                ctx.context,
                applet.name,
                applet.accent,
                applet.icon,
                48,
                false,
                applet.incompatible
            ),
            LinearLayout.LayoutParams(Brand.dp(ctx.context, 48f), Brand.dp(ctx.context, 48f))
        )
        val text = Kit.vertical(ctx.context)
        text.addView(Brand.heading(ctx.context, applet.name, Brand.Style.SHEET_TITLE))
        val line = if (applet.entry != null) Copy.versionLine(applet.entry) else applet.version
        text.addView(Brand.text(ctx.context, line, Brand.Style.SUBTITLE, Brand.MUTED))
        if (applet.incompatible) {
            val pill = LinearLayout.LayoutParams(-2, -2)
            pill.topMargin = Brand.dp(ctx.context, 4f)
            text.addView(Status.pill(ctx.context, "Can't run", Tone.RED), pill)
        }
        val layout = LinearLayout.LayoutParams(0, -2, 1f)
        layout.setMarginStart(Brand.dp(ctx.context, 14f))
        header.addView(text, layout)
        return header
    }

    /** The applet's repository page, which anyone can add it from; null when it has none. */
    @JvmStatic fun shareUrl(applet: Models.Applet): String? {
        if (applet.repository == null) return null
        return (if (applet.fromGitlab()) "https://gitlab.com/" else "https://github.com/") + applet.repository
    }

    /** Android's share sheet with the applet's repository link. */
    @JvmStatic fun shareLink(ctx: Screen, applet: Models.Applet, url: String?) {
        val send = Intent(Intent.ACTION_SEND)
        send.setType("text/plain")
        send.putExtra(Intent.EXTRA_SUBJECT, applet.name)
        send.putExtra(Intent.EXTRA_TEXT, url)
        ctx.activity.startActivity(Intent.createChooser(send, "Share " + applet.name))
    }

    /** HomeDrawer (PRD 3i): pin a shortcut, and whether the applet has an app drawer entry. */
    @JvmStatic fun homeDrawer(ctx: Screen, applet: Models.Applet?): BottomSheetDialog? {
        if (applet == null) return null
        val content = Kit.vertical(ctx.context)
        val sheet = arrayOfNulls<BottomSheetDialog>(1)
        content.addView(header(ctx, applet))
        val grey = Kit.vertical(ctx.context)
        grey.setBackgroundColor(Brand.PAGE)
        grey.setPadding(
            Brand.dp(ctx.context, 16f),
            Brand.dp(ctx.context, 4f),
            Brand.dp(ctx.context, 16f),
            Brand.dp(ctx.context, 16f)
        )

        val card = Card(ctx.context)
        val home = Kit.Row(ctx.context).tile(R.drawable.ns_home_screen, Brand.TILE_APPLETS)
            .title("Add to home screen")
            .subtitle("Open " + applet.name + " directly")
        if (applet.incompatible) home.enabled(false, "Can't run on this version of Moksha")
        else home.click(Runnable {
            sheet[0]?.dismiss()
            ctx.actions.addToHomeScreen(applet.id)
        })
        card.add(home.build())
        val drawer = ctx.actions.inAppDrawer(applet.id)
        val drawerRow = Kit.Row(ctx.context).tile(R.drawable.ns_grid, Brand.TILE_RUNTIME)
            .title("In the app drawer")
        if (drawer) drawerRow.subtitle(applet.name + " comes with Moksha and has its own icon in the app drawer.")
            .subtitleLines(3)
            .pill("On", Tone.GREEN)
        else drawerRow.subtitle("Only applets that come with Moksha appear in the app drawer.")
            .subtitleLines(3)
            .enabled(false, "Only for bundled applets")
        card.add(drawerRow.build())
        grey.addView(card, LinearLayout.LayoutParams(-1, -2))
        grey.addView(
            Kit.footer(
                ctx.context, "Open Moksha to see all your applets. "
                        + "Touch and hold the Moksha icon for shortcuts to your four most recent applets."
            )
        )
        content.addView(grey, LinearLayout.LayoutParams(-1, -2))
        sheet[0] = Sheets.show(ctx.context, null, content)
        return sheet[0]
    }
}
