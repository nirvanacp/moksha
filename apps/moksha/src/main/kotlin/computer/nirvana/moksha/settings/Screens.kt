package computer.nirvana.moksha.settings

import android.view.View
import computer.nirvana.moksha.R
import computer.nirvana.moksha.settings.data.Copy
import computer.nirvana.moksha.settings.screens.AddScreens
import computer.nirvana.moksha.settings.screens.AppletPage
import computer.nirvana.moksha.settings.screens.AppletsScreens
import computer.nirvana.moksha.settings.screens.AssistantScreens
import computer.nirvana.moksha.settings.screens.DataScreens
import computer.nirvana.moksha.settings.screens.ProjectScreens
import computer.nirvana.moksha.settings.screens.LogScreens
import computer.nirvana.moksha.settings.screens.SearchScreen
import computer.nirvana.moksha.settings.screens.UpdateScreens
import computer.nirvana.moksha.settings.screens.WelcomeScreens
import computer.nirvana.moksha.settings.screens.YouScreens

/** Adding a route requires a corresponding builder. A missing item can still return null. */
internal object Screens {
    fun build(ctx: Screen, route: Route): View {
        val view: View? = when (route.name) {
            Route.Name.Main -> AppletsScreens.main(ctx, route)
            Route.Name.AllApplets -> AppletsScreens.all(ctx, route)
            Route.Name.Search -> SearchScreen.search(ctx, route)
            Route.Name.AppletDetail -> AppletPage.detail(ctx, route)
            Route.Name.AppletRuntime -> AppletPage.runtime(ctx, route)
            Route.Name.AppletSites -> AppletPage.sites(ctx, route)
            Route.Name.AppletStorage -> AppletPage.storage(ctx, route)
            Route.Name.AppletVersion -> AppletPage.version(ctx, route)
            Route.Name.Uninstall -> AppletPage.uninstall(ctx, route)
            Route.Name.AddApplet -> AddScreens.addApplet(ctx, route)
            Route.Name.InstallReview -> AddScreens.installReview(ctx, route)
            Route.Name.InstallDone -> AddScreens.installDone(ctx, route)
            Route.Name.Updates -> UpdateScreens.updates(ctx, route)
            Route.Name.UpdateReview -> UpdateScreens.updateReview(ctx, route)
            Route.Name.Data -> DataScreens.home(ctx, route)
            Route.Name.StorageOverview -> DataScreens.storageOverview(ctx, route)
            Route.Name.Servelets -> DataScreens.servelets(ctx, route)
            Route.Name.ServeletDetail -> DataScreens.serveletDetail(ctx, route)
            Route.Name.Logs -> LogScreens.logs(ctx, route)
            Route.Name.LogDetail -> LogScreens.logDetail(ctx, route)
            Route.Name.ExportLogs -> LogScreens.exportLogs(ctx, route)
            Route.Name.Diagnostics -> LogScreens.diagnostics(ctx, route)
            Route.Name.Projects -> ProjectScreens.home(ctx, route)
            Route.Name.ProjectsSignedOut -> ProjectScreens.signedOut(ctx, route)
            Route.Name.Repo -> ProjectScreens.repo(ctx, route)
            Route.Name.PullRequests -> ProjectScreens.pullRequests(ctx, route)
            Route.Name.PullRequest -> ProjectScreens.pullRequest(ctx, route)
            Route.Name.Issues -> ProjectScreens.issues(ctx, route)
            Route.Name.Issue -> ProjectScreens.issue(ctx, route)
            Route.Name.Assistant -> AssistantScreens.home(ctx, route)
            Route.Name.AssistantDraft -> AssistantScreens.draft(ctx, route)
            Route.Name.AssistantFeature -> AssistantScreens.feature(ctx, route)
            Route.Name.You -> YouScreens.home(ctx, route)
            Route.Name.Account -> YouScreens.account(ctx, route)
            Route.Name.SignIn -> YouScreens.signIn(ctx, route)
            Route.Name.DeviceCode -> YouScreens.deviceCode(ctx, route)
            Route.Name.Runtime -> YouScreens.runtime(ctx, route)
            Route.Name.Permissions -> YouScreens.permissions(ctx, route)
            Route.Name.HomeDrawer -> YouScreens.homeDrawer(ctx, route)
            Route.Name.DeveloperOptions -> YouScreens.developerOptions(ctx, route)
            Route.Name.Appearance -> YouScreens.appearance(ctx, route)
            Route.Name.About -> YouScreens.about(ctx, route)
            Route.Name.Welcome -> WelcomeScreens.welcome(ctx, route)
        }
        return view ?: placeholder(ctx, route)
    }

    private fun placeholder(ctx: Screen, route: Route): View {
        val page = Kit.Page(ctx.context, null)
        val title = route.name.title
        page.add(if (ctx.nav.depth() > 1) Kit.backTitle(ctx.context, ctx.backLabel(), ctx::back, title, null)
            else Kit.largeTitle(ctx.context, title))
        page.inset(Kit.empty(ctx.context, R.drawable.ns_clock, Copy.COMING_LATER,
            "This screen is coming in a later step.", null, null), 24)
        return page.root
    }
}
