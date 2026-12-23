package computer.nirvana.moksha.settings

import java.util.EnumSet
import java.util.Objects

/** Flow payloads identify one live review or operation. Their contents never define a route. */
@ConsistentCopyVisibility
data class Route private constructor(
    @JvmField val name: Name,
    @JvmField val appletId: String? = null,
    @JvmField val servelet: String? = null,
    @JvmField val repo: String? = null,
    @JvmField val number: Int = 0,
    @JvmField val logLine: String? = null,
    @JvmField val filter: String? = null,
    @JvmField val payload: Any? = null
) {
    enum class Name(@JvmField val title: String) {
        // Applets tab
        Main("Applets"), AllApplets("Applets"), Search("Search"), AppletDetail("Applet"), AppletRuntime("Runtime"),
        AppletSites("Websites & sign-in"), AppletStorage("Storage"), AppletVersion("Version & channel"),
        Uninstall("Uninstall"), AddApplet("Add applet"), InstallReview("Review"), InstallDone("Installed"),
        Updates("Updates"), UpdateReview("Update"),
        // Data tab
        Data("Data"), StorageOverview("Storage"), Servelets("Servelets"), ServeletDetail("Servelet"),
        Logs("Logs & diagnostics"), LogDetail("Log entry"), ExportLogs("Export logs"), Diagnostics("Diagnostics"),
        // Projects tab
        Projects("Projects"), ProjectsSignedOut("Projects"), Repo("Repository"), PullRequests("Pull requests"),
        PullRequest("Pull request"), Issues("Issues"), Issue("Issue"),
        // Assistant tab
        Assistant("Assistant"), AssistantDraft("New issue"), AssistantFeature("Feature request"),
        // Settings tab
        You("Settings"), Account("Git accounts"), SignIn("Sign in"), DeviceCode("Sign in"), Runtime("Runtime"),
        Permissions("Sites & permissions"), HomeDrawer("Home screen & drawer"), DeveloperOptions("Developer options"),
        Appearance("Appearance"), About("About"), Welcome("Welcome")
    }

    companion object {
        @JvmField val MODAL: Set<Name> = EnumSet.of(Name.Welcome, Name.SignIn, Name.DeviceCode, Name.InstallReview, Name.UpdateReview,
            Name.InstallDone, Name.Uninstall, Name.ExportLogs, Name.AssistantDraft, Name.PullRequest)
        @JvmStatic fun of(name: Name) = Route(name)
    }

    fun applet(id: String?) = copy(appletId = id)
    fun servelet(id: String?) = copy(servelet = id)
    fun repo(fullName: String?) = copy(repo = fullName)
    fun number(value: Int) = copy(number = value)
    fun logLine(json: String?) = copy(logLine = json)
    fun filter(value: String?) = copy(filter = value)
    fun payload(value: Any?) = copy(payload = value)
    fun modal() = name in MODAL

    override fun equals(other: Any?) = other is Route && name == other.name &&
        number == other.number && appletId == other.appletId && servelet == other.servelet &&
        repo == other.repo && logLine == other.logLine && filter == other.filter && payload === other.payload

    override fun hashCode() = Objects.hash(name, appletId, servelet, repo, number, logLine, filter,
        System.identityHashCode(payload))

    override fun toString() = buildString {
        append(name.name)
        appletId?.let { append(" applet=$it") }
        servelet?.let { append(" servelet=$it") }
        repo?.let { append(" repo=$it") }
        if (number != 0) append(" #$number")
        filter?.let { append(" filter=$it") }
    }
}
