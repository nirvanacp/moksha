package computer.nirvana.moksha.settings.data

import java.util.Arrays
import java.util.Calendar

/**
 * The sample content of the mockups, for every value Moksha doesn't report yet. Every value it
 * returns is marked preview. Each call returns fresh objects, so callers may change them.
 *
 *
 * Installed applets get their preview extras from the sample applet with the same id (or the
 * same name); an applet with no sample twin gets neutral extras ([.fillExtras]).
 */
object DemoData {
    const val KB: Long = 1024
    val MB: Long = (1024 * 1024).toLong()

    fun mb(megabytes: Double): Long {
        return Math.round(megabytes * MB)
    }

    // -----------------------------------------------------------------------------------------
    // Account
    const val NAME: String = "Sam Okafor"
    const val HANDLE: String = "samokafor"
    const val DEVICE_CODE: String = "WDJB-MJHT"

    fun accounts(): MutableList<Models.Account> {
        val github = Models.Account()
        github.provider = "GitHub"
        github.handle = "@samokafor"
        github.name = NAME
        github.initials = "SO"
        github.host = "github.com"
        github.scopes = "repo, read:org"
        github.primary = true
        val gitlab = Models.Account()
        gitlab.provider = "GitLab"
        gitlab.handle = "@sokafor"
        gitlab.name = NAME
        gitlab.initials = "SO"
        gitlab.host = "gitlab.com"
        gitlab.scopes = "api"
        return ArrayList<Models.Account>(listOf(github, gitlab))
    }

    // -----------------------------------------------------------------------------------------
    // Applets
    /** The six sample applets, whole-preview, as the Applets mockups show them. */
    fun applets(): MutableList<Models.Applet> {
        val list: MutableList<Models.Applet> = ArrayList<Models.Applet>()
        val hn = applet(
            "hn-bookmarks",
            "Hacker News",
            "#FF6600",
            "0.4.0",
            "nirvana-applets/hacker-news",
            "github",
            "Read Hacker News, vote and keep saved stories in folders.",
            12.6,
            "news.ycombinator.com",
            "hn.algolia.com"
        )
        hn.lastUsed = "4 min ago"
        hn.verified = true
        hn.openIssues = 3
        hn.openPulls = 2
        hn.localServices.add("bookmarks")
        hn.storage = true
        hn.update = update("hn-bookmarks")
        list.add(hn)
        val x = applet(
            "x-bookmarks", "X", "#111111", "0.3.2", "nirvana-applets/xlet", "github",
            "Your X bookmarks and timeline, without the noise.", 48.2, "x.com"
        )
        x.lastUsed = "1 h ago"
        x.verified = true
        x.openIssues = 2
        x.openPulls = 1
        x.localServices.add("bookmarks")
        x.storage = true
        x.update = update("x-bookmarks")
        list.add(x)
        val instagram = applet(
            "instagram", "Instagram", "#E1306C", "0.2.0", "nirvana-applets/instagram", "github",
            "Saved posts and stories from the people you follow.", 71.5, "instagram.com"
        )
        instagram.lastUsed = "Yesterday"
        instagram.update = update("instagram")
        list.add(instagram)
        val spotify = applet(
            "spotify", "Spotify", "#1DB954", "dev", "samokafor/spotify-applet", "dev",
            "What's playing, your queue and saved albums.", 33.0, "open.spotify.com"
        )
        spotify.channel = "Branch feature/now-playing @ 3f9c2e1"
        spotify.channelPreview = true
        spotify.lastUsed = "2 days ago"
        list.add(spotify)
        val discord = applet(
            "discord", "Discord", "#5865F2", "0.1.1", "nirvana-applets/discord", "github",
            "Mentions and direct messages across your servers.", 14.9, "discord.com"
        )
        discord.needsSignIn = true
        discord.lastUsed = "5 days ago"
        list.add(discord)
        val reddit = applet(
            "reddit-notes",
            "Reddit Notes",
            "#FF4500",
            "0.1.0-beta.2",
            "samokafor/my-applets",
            "github",
            "Attach private notes to Reddit threads and comments.",
            3.8,
            "reddit.com"
        )
        reddit.channel = "Pre-release"
        reddit.channelPreview = true
        reddit.path = "applets/reddit-notes"
        reddit.localServices.add("notes")
        reddit.storage = true
        reddit.lastUsed = "3 days ago"
        reddit.openIssues = 1
        reddit.openPulls = 1
        list.add(reddit)
        return list
    }

    private fun applet(
        id: String?,
        name: String?,
        accent: String?,
        version: String?,
        repository: String,
        kind: String?,
        description: String?,
        megabytes: Double,
        vararg hosts: String?
    ): Models.Applet {
        val applet = Models.Applet()
        applet.preview = true
        applet.id = id.orEmpty()
        applet.name = name.orEmpty()
        applet.accent = accent
        applet.version = version
        applet.repository = repository
        applet.sourceKind = kind
        applet.source = repository
        applet.publisher =
            repository.split("/".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()[0]
        applet.description = description
        applet.sizeBytes = mb(megabytes)
        for (host in hosts) applet.origins.add("https://" + host)
        applet.channel = Copy.channel(kind)
        applet.installedAt = System.currentTimeMillis() - 12L * 24 * 60 * 60 * 1000
        applet.bundleSha256 = "9c1e2b7d04aa61f3e5b8c0d29f7e13a64b5d8c2e0f9a1b3c7d6e5f4a3b2c1d4a7f"
        return applet
    }

    /** The sample twin of an installed applet, by id, then by name; null when none. */
    fun twin(applet: Models.Applet): Models.Applet? {
        for (sample in applets()) if (sample.id == applet.id) return sample
        for (sample in applets()) if (sample.name.equals(
                applet.name,
                ignoreCase = true
            )
        ) return sample
        return null
    }

    /** Fills an installed applet's preview extras (description, size, last used, issues and so on). */
    fun fillExtras(applet: Models.Applet) {
        val sample = twin(applet)
        applet.extrasPreview = true
        if (sample != null) {
            applet.description = sample.description
            applet.sizeBytes = sample.sizeBytes
            applet.lastUsed = sample.lastUsed
            applet.needsSignIn = sample.needsSignIn
            applet.verified = sample.verified
            applet.openIssues = sample.openIssues
            applet.openPulls = sample.openPulls
        } else {
            applet.description =
                "An applet for " + (if (applet.origins.isEmpty()) "your websites" else Copy.host(
                    applet.origins.get(0)
                )) + "."
            applet.sizeBytes = mb(8.4)
            applet.lastUsed = "Today"
        }
        val offered = applet.update
        if (offered != null && offered.notes == null) {
            val notes = if (sample == null) null else update(sample.id)
            offered.notes =
                if (notes != null && notes.notes != null) notes.notes else "- Fixes and small improvements"
            if (notes != null) offered.impact = notes.impact
        }
    }

    /** The sample update of a sample applet, or null. */
    fun update(appletId: String): Models.Update? {
        val update = Models.Update()
        when (appletId) {
            "hn-bookmarks" -> {
                update.version = "0.5.0"
                update.notes = ("- Saved folders sync with the bookmarks servelet\n"
                        + "- Three themes: Paper, Dusk and High contrast\n"
                        + "- Faster taps on long comment threads")
                update.impact =
                    "Moves bookmarks to schema step 6. X shares this database and keeps working."
                return update
            }

            "x-bookmarks" -> {
                update.version = "0.3.3"
                update.notes = "- Keeps bookmarks working with schema step 6."
                return update
            }

            "instagram" -> {
                update.version = "0.2.1"
                update.withdrawn = true
                update.notes =
                    "- Withdrawn by the publisher: stories failed to load on some phones."
                return update
            }

            else -> return null
        }
    }

    /** Add applet's Featured rows: {name, description, repository, accent}. */
    fun featured(): MutableList<Array<String?>> {
        val rows: MutableList<Array<String?>> = ArrayList<Array<String?>>()
        for (applet in applets()) rows.add(
            arrayOf<String?>(
                applet.name,
                applet.description,
                applet.repository,
                applet.accent
            )
        )
        return rows
    }

    // -----------------------------------------------------------------------------------------
    // Runtime
    /** What an applet is doing now. Hacker News is the full sample; others are idle. */
    fun runtime(appletId: String?, name: String?): Models.AppletRuntime {
        val runtime = Models.AppletRuntime()
        runtime.engine = if ("x-bookmarks" == appletId) "GeckoView" else "WebView"
        if ("hn-bookmarks" != appletId) {
            runtime.running = false
            runtime.state = "Not running"
            runtime.detail = "Starts when you open " + (if (name == null) "the applet" else name)
            return runtime
        }
        runtime.running = true
        runtime.state = "Running"
        runtime.detail = "Opened 4 min ago"
        runtime.memoryBytes = mb(61.0)
        val primary = Models.ContextSlot()
        primary.name = "primary"
        primary.url = "news.ycombinator.com/item?id=4213…"
        primary.document = "Document #37 ready"
        primary.ready = true
        runtime.contexts.add(primary)
        runtime.contextsDeclared = 1
        runtime.watches = 3
        runtime.lastSnapshot = "1.2 s ago"
        runtime.inputsToday = 41
        val failed = Models.FailedInput()
        failed.input = "click on upvote"
        failed.target = "item 42130871"
        failed.time = "09:12"
        failed.code = "NOT_FOUND"
        runtime.failedInputs.add(failed)
        runtime.pendingRequests = 2
        runtime.largestDocument = 9 * KB
        return runtime
    }

    // -----------------------------------------------------------------------------------------
    // Storage
    /** The phone-wide breakdown: per applet, shared parts and by kind. */
    fun storage(applets: MutableList<Models.Applet>): Models.StorageBreakdown {
        val storage = Models.StorageBreakdown()
        var total: Long = 0
        for (applet in applets) {
            val bucket = Models.Bucket(
                applet.name,
                applet.version,
                if (applet.sizeBytes < 0) mb(8.4) else applet.sizeBytes
            )
            bucket.appletId = applet.id
            storage.buckets.add(bucket)
            total += bucket.bytes
        }
        storage.buckets.sortByDescending { it.bytes }
        storage.shared.add(Models.Bucket("Servelet databases", "bookmarks, notes", mb(2.8)))
        storage.shared.add(Models.Bucket("Moksha runtime", "Engines and shared code", mb(22.0)))
        total += mb(2.8) + mb(22.0)
        storage.kinds.add(Models.Bucket("Website data", "Cookies and site storage", mb(121.0)))
        storage.kinds.add(
            Models.Bucket(
                "Saved feeds cache",
                "Rebuilt when you open an applet",
                mb(38.0)
            )
        )
        storage.kinds.add(Models.Bucket("App files", "Applet code and images", mb(20.9)))
        storage.kinds.add(
            Models.Bucket(
                "Stored documents",
                "Your saved items and settings",
                mb(4.1)
            )
        )
        storage.totalBytes = if (applets.isEmpty()) mb(184.0) else total
        storage.cacheBytes = mb(52.0)
        storage.caption = "21 GB free on this phone"
        return storage
    }

    /** One applet's breakdown. Hacker News is the full sample; others are scaled from their size. */
    fun storage(appletId: String?, sizeBytes: Long): Models.StorageBreakdown {
        val storage = Models.StorageBreakdown()
        if ("hn-bookmarks" == appletId || sizeBytes < 0) {
            storage.buckets.add(
                Models.Bucket(
                    "Saved feeds cache",
                    "Rebuilt when you open the applet",
                    mb(6.7)
                )
            )
            storage.buckets.add(Models.Bucket("App files", "Code, icons and fonts", mb(3.1)))
            storage.buckets.add(Models.Bucket("Website data", "Cookies and site storage", mb(2.4)))
            storage.buckets.add(
                Models.Bucket(
                    "Stored documents",
                    "Your saved items and settings",
                    mb(0.4)
                )
            )
            storage.documents.add(arrayOf<String?>("saved", "214 records"))
            storage.documents.add(arrayOf<String?>("scroll", "12 records"))
            storage.documents.add(arrayOf<String?>("prefs", "3 records"))
            storage.servelet = Models.Bucket("Servelet share", "bookmarks · namespace hn", mb(1.2))
            storage.totalBytes = mb(12.6)
            storage.cacheBytes = mb(6.7)
            return storage
        }
        storage.buckets.add(
            Models.Bucket(
                "Website data",
                "Cookies and site storage",
                sizeBytes * 55 / 100
            )
        )
        storage.buckets.add(
            Models.Bucket(
                "Saved feeds cache",
                "Rebuilt when you open the applet",
                sizeBytes * 25 / 100
            )
        )
        storage.buckets.add(
            Models.Bucket(
                "App files",
                "Code, icons and fonts",
                sizeBytes * 17 / 100
            )
        )
        storage.buckets.add(
            Models.Bucket(
                "Stored documents",
                "Your saved items and settings",
                sizeBytes * 3 / 100
            )
        )
        storage.documents.add(arrayOf<String?>("prefs", "3 records"))
        storage.totalBytes = sizeBytes
        storage.cacheBytes = sizeBytes * 25 / 100
        return storage
    }

    // -----------------------------------------------------------------------------------------
    // Servelets
    /** Fills a wired servelet's preview fields. `bookmarks` and `notes` are the full samples. */
    fun fillServelet(servelet: Models.Servelet) {
        servelet.extrasPreview = true
        if ("bookmarks" == servelet.id) {
            servelet.name = "Bookmarks"
            servelet.stack = "Go · SQLite · WebAssembly"
            servelet.running = true
            servelet.state = "Running"
            servelet.startedAgo = "Started 3 min ago"
            servelet.health = "OK · 12 ms"
            servelet.schema = 6
            servelet.sizeBytes = mb(2.4)
            servelet.buildSha = "9c1e…4a7f"
            servelet.sourceRepo = "nirvana-applets/bookmark-servelet"
            servelet.sourceCommit = "7d2a91c"
            servelet.requestsToday = 1284
            servelet.errorsToday = 2
            servelet.p95Ms = 38
            servelet.memoryBytes = mb(21.0)
        } else if ("notes" == servelet.id) {
            servelet.name = "Notes"
            servelet.stack = "Go · SQLite · WebAssembly"
            servelet.running = false
            servelet.state = "Stopped"
            servelet.startedAgo = "Starts when an applet needs it"
            servelet.health = "Not running"
            servelet.schema = 2
            servelet.sizeBytes = 380 * KB
            servelet.buildSha = "41b0…e93c"
            servelet.sourceRepo = "samokafor/my-applets"
            servelet.sourceCommit = "a81f4d0"
        } else {
            if (servelet.name == null) servelet.name = capitalize(servelet.id)
            servelet.stack = "Go · SQLite · WebAssembly"
            servelet.running = false
            servelet.state = "Stopped"
            servelet.startedAgo = "Starts when an applet needs it"
            servelet.health = "Not running"
            servelet.schema = 1
            servelet.sizeBytes = 120 * KB
        }
        for (member in servelet.members) {
            if ("hn-bookmarks" == member.appletId) {
                member.namespace = "hn"
                member.items = 214
                member.sizeBytes = mb(1.2)
            } else if ("x-bookmarks" == member.appletId) {
                member.namespace = "x:samokafor"
                member.items = 96
                member.sizeBytes = mb(1.1)
            } else {
                member.namespace = member.appletId
                member.items = 12
                member.sizeBytes = 64 * KB
            }
            servelet.libraries.add(Models.Library(member.namespace, member.appletId, member.name))
        }
    }

    /** The sample servelets, built from the sample applets. */
    fun servelets(): MutableList<Models.Servelet> {
        val list: MutableList<Models.Servelet> = ArrayList<Models.Servelet>()
        for (id in arrayOf<String?>("bookmarks", "notes")) {
            val servelet = Models.Servelet()
            servelet.id = id
            servelet.preview = true
            for (applet in applets()) {
                if (!applet.localServices.contains(id)) continue
                val member = Models.ServeletMember()
                member.appletId = applet.id
                member.name = applet.name
                member.accent = applet.accent
                servelet.members.add(member)
            }
            fillServelet(servelet)
            list.add(servelet)
        }
        return list
    }

    // -----------------------------------------------------------------------------------------
    // Logs and diagnostics
    /** Sample detailed-log lines of Hacker News, newest first. */
    fun logs(appletId: String?, appletName: String?): MutableList<Models.LogLine> {
        val lines: MutableList<Models.LogLine> = ArrayList<Models.LogLine>()
        val base = today(14, 2, 11)
        lines.add(
            line(
                base,
                appletId,
                appletName,
                "client",
                "INPUT",
                Models.Level.ERROR,
                Models.Category.APPLET_UI,
                "vote → NOT_FOUND #up_42135",
                "NOT_FOUND"
            )
        )
        lines.add(
            line(
                base - 800,
                appletId,
                appletName,
                "page:primary",
                "SNAPSHOT",
                Models.Level.INFO,
                Models.Category.PAGE,
                "item ready · 38 records · 22 KB",
                null
            )
        )
        lines.add(
            line(
                base - 1900,
                appletId,
                appletName,
                "client",
                "NAV",
                Models.Level.INFO,
                Models.Category.APPLET_UI,
                "route item ← /item?id=42135",
                null
            )
        )
        lines.add(
            line(
                base - 2600,
                appletId,
                appletName,
                "service.bookmarks",
                "SERVELET",
                Models.Level.INFO,
                Models.Category.SERVELET,
                "GET /v1/namespaces/hn/items 200 · 14 ms",
                null
            )
        )
        lines.add(
            line(
                base - 4100,
                appletId,
                appletName,
                "host",
                "HOST",
                Models.Level.INFO,
                Models.Category.RUNTIME,
                "document primary/36 retired",
                null
            )
        )
        lines.add(
            line(
                base - 254000,
                appletId,
                appletName,
                "service.bookmarks",
                "SERVELET",
                Models.Level.ERROR,
                Models.Category.SERVELET,
                "PUT /v1/namespaces/hn/folders/7 → SERVICE_FAILURE",
                "SERVICE_FAILURE"
            )
        )
        lines.add(
            line(
                base - 260000,
                appletId,
                appletName,
                "page:primary",
                "CONSOLE",
                Models.Level.WARNING,
                Models.Category.PAGE,
                "warn · Unrecognized feature: 'interest-cohort'",
                null
            )
        )
        lines.add(
            line(
                base - 300000,
                appletId,
                appletName,
                "page:primary",
                "SNAPSHOT",
                Models.Level.INFO,
                Models.Category.PAGE,
                "front ready · 30 records · 18 KB",
                null
            )
        )
        lines.add(
            line(
                base - 302000,
                appletId,
                appletName,
                "service.bookmarks",
                "SERVELET",
                Models.Level.INFO,
                Models.Category.SERVELET,
                "bookmarks started · migrate step 6 · 41 ms",
                null
            )
        )
        for (line in lines) {
            line.preview = true
            line.documentId = appletId + "/context:primary/37"
        }
        return lines
    }

    /** Recent problems across applets (the always-on ring). */
    fun recentProblems(): MutableList<Models.LogLine> {
        val lines: MutableList<Models.LogLine> = ArrayList<Models.LogLine>()
        val upvote = line(
            today(14, 2, 0),
            "hn-bookmarks",
            "Hacker News",
            "client",
            "INPUT",
            Models.Level.ERROR,
            Models.Category.APPLET_UI,
            "vote → NOT_FOUND #up_42135",
            "NOT_FOUND"
        )
        upvote.title = "Upvote failed"
        lines.add(upvote)
        val sync = line(
            today(13, 57, 0),
            "hn-bookmarks",
            "bookmarks",
            "service.bookmarks",
            "SERVELET",
            Models.Level.ERROR,
            Models.Category.SERVELET,
            "PUT /v1/namespaces/hn/folders/7 → SERVICE_FAILURE",
            "SERVICE_FAILURE"
        )
        sync.title = "Folder sync failed"
        lines.add(sync)
        val signedOut = line(
            today(9, 14, 0),
            "discord",
            "Discord",
            "shell",
            "HOST",
            Models.Level.WARNING,
            Models.Category.ANDROID,
            "discord.com cookies expired",
            null
        )
        signedOut.title = "Signed out of discord.com"
        lines.add(signedOut)
        for (line in lines) line.preview = true
        return lines
    }

    private fun line(
        time: Long,
        appletId: String?,
        appletName: String?,
        src: String?,
        type: String,
        level: Models.Level,
        category: Models.Category,
        message: String,
        code: String?
    ): Models.LogLine {
        val line = Models.LogLine()
        line.time = time
        line.appletId = appletId
        line.appletName = appletName
        line.src = src
        line.type = type
        line.event = type.lowercase()
        line.level = level
        line.category = category
        line.message = message
        line.code = code
        line.json =
            ("{\"t\":" + time + ",\"src\":\"" + src + "\",\"ev\":\"" + line.event + "\",\"d\":{\"msg\":\"" + message.replace(
                "\"",
                "\\\""
            ) + "\""
                    + (if (code == null) "" else ",\"code\":\"" + code + "\"") + "}}")
        return line
    }

    private fun today(hour: Int, minute: Int, second: Int): Long {
        val calendar = Calendar.getInstance()
        calendar.set(Calendar.HOUR_OF_DAY, hour)
        calendar.set(Calendar.MINUTE, minute)
        calendar.set(Calendar.SECOND, second)
        calendar.set(Calendar.MILLISECOND, 0)
        return calendar.getTimeInMillis()
    }

    /** The Diagnostics checks Moksha can't run yet. */
    fun diagnostics(): MutableList<Models.DiagnosticCheck> {
        val checks: MutableList<Models.DiagnosticCheck> = ArrayList<Models.DiagnosticCheck>()
        checks.add(
            Models.DiagnosticCheck(
                "servelets",
                "Servelet health",
                "bookmarks answered in 12 ms · notes stopped",
                "OK",
                Models.CheckState.OK,
                true
            )
        )
        checks.add(
            Models.DiagnosticCheck(
                "pending",
                "Pending requests",
                "Nothing waiting",
                "0",
                Models.CheckState.OK,
                true
            )
        )
        checks.add(
            Models.DiagnosticCheck(
                "crash",
                "Last crash",
                "No crashes recorded",
                "None",
                Models.CheckState.OK,
                true
            )
        )
        return checks
    }

    /** Fills the preview fields of the runtime info. */
    fun fillRuntimeInfo(info: Models.RuntimeInfo) {
        info.extrasPreview = true
        info.manifestSchema = "6"
        info.bundleFormat = "2"
        info.documentProtocol = "1"
        info.sdkVersion = "0.0.0"
        info.serveletAbi = "1"
        info.limits.add(arrayOf<String?>("Contexts per applet", "No limit, 3 advised"))
        info.limits.add(arrayOf<String?>("Document size", "32 KB"))
        info.limits.add(arrayOf<String?>("Servelet request", "256 KiB / 5 s"))
        info.limits.add(arrayOf<String?>("Servelet memory", "256 MiB"))
        info.serveletInstances = 1
        info.queuedRequests = 0
    }

    // -----------------------------------------------------------------------------------------
    // Factory
    fun repos(): MutableList<Models.Repo> {
        val list: MutableList<Models.Repo> = ArrayList<Models.Repo>()
        val hn = repo(
            "nirvana-applets/hacker-news",
            "Applet",
            "Hacker News reader with saved folders",
            2,
            3,
            38
        )
        hn.defaultBranch = "develop"
        hn.releaseBranch = "main"
        hn.visibility = "Public"
        hn.appletNames.add("Hacker News")
        hn.branches.add(Models.Branch("develop", "7d2a91c · 2 h ago", true, true))
        hn.branches.add(Models.Branch("feature/folders", "c41e0b2 · 2 h ago", false, true))
        hn.branches.add(Models.Branch("main", "b19f3aa · 9 days ago", false, true))
        val next = Models.Release("v0.5.0", "Ready to publish · verified", true)
        hn.releases.add(next)
        hn.releases.add(Models.Release("v0.4.0", "Published 9 days ago · verified", true))
        val check =
            Models.CheckRun("hacklet-check", "develop · 7d2a91c", Models.CheckStatus.PASSING)
        check.duration = "1m 48s"
        hn.checks.add(check)
        hn.checks.add(Models.CheckRun("hacklet-release", "v0.4.0 · ok", Models.CheckStatus.PASSING))
        hn.serveletRefs.add(
            arrayOf<String?>(
                "bookmarks",
                "From nirvana-applets/bookmark-servelet @ 7d2a91c"
            )
        )
        list.add(hn)

        val xlet = repo("nirvana-applets/xlet", "Applet", "X bookmarks and timeline", 1, 2, 21)
        xlet.appletNames.add("X")
        xlet.branches.add(Models.Branch("develop", "e02c7f1 · 1 day ago", true, true))
        xlet.releases.add(Models.Release("v0.3.3", "Ready to publish · verified", true))
        list.add(xlet)

        val mine = repo("samokafor/my-applets", "Multi-applet", "notes and reddit-notes", 1, 1, 2)
        mine.visibility = "Private"
        mine.appletNames.addAll(listOf("notes", "reddit-notes"))
        mine.servelets = 1
        mine.branches.add(Models.Branch("develop", "a81f4d0 · 3 days ago", true, true))
        val beta = Models.Release("v0.1.0-beta.2", "Pre-release · verified", true)
        beta.prerelease = true
        mine.releases.add(beta)
        list.add(mine)

        val servelet = repo(
            "nirvana-applets/bookmark-servelet",
            "Servelet",
            "Shared bookmarks database",
            0,
            1,
            12
        )
        servelet.servelets = 1
        servelet.branches.add(Models.Branch("develop", "7d2a91c · 2 h ago", true, true))
        list.add(servelet)
        return list
    }

    private fun repo(
        fullName: String?,
        kind: String?,
        summary: String?,
        pulls: Int,
        issues: Int,
        stars: Int
    ): Models.Repo {
        val repo = Models.Repo()
        repo.preview = true
        repo.fullName = fullName.orEmpty()
        repo.kind = kind
        repo.summary = summary
        repo.openPulls = pulls
        repo.openIssues = issues
        repo.stars = stars
        repo.defaultBranch = "develop"
        repo.releaseBranch = "main"
        repo.visibility = "Public"
        return repo
    }

    /** Fills a wired repository's preview fields from its sample twin, or neutral values. */
    fun fillRepo(repo: Models.Repo) {
        repo.extrasPreview = true
        for (sample in repos()) {
            if (!sample.fullName.equals(repo.fullName, ignoreCase = true)) continue
            repo.kind = sample.kind
            repo.summary = sample.summary
            repo.defaultBranch = sample.defaultBranch
            repo.releaseBranch = sample.releaseBranch
            repo.visibility = sample.visibility
            repo.openPulls = sample.openPulls
            repo.openIssues = sample.openIssues
            repo.stars = sample.stars
            repo.servelets = sample.servelets
            repo.appletNames = sample.appletNames
            repo.branches = sample.branches
            repo.releases = sample.releases
            repo.checks = sample.checks
            repo.serveletRefs = sample.serveletRefs
            return
        }
        repo.kind = "Applet"
        repo.defaultBranch = "develop"
        repo.releaseBranch = "main"
        repo.visibility = "Public"
        repo.branches.add(Models.Branch("develop", "Latest commit", true, true))
    }

    fun pulls(): MutableList<Models.Pull> {
        val list: MutableList<Models.Pull> = ArrayList<Models.Pull>()
        val folders = pull(
            "nirvana-applets/hacker-news",
            42,
            "Saved: folders sync with servelet",
            "feature/folders",
            "develop",
            Models.CheckStatus.PASSING
        )
        folders.ago = "2 h ago"
        folders.comments = 1
        folders.meta = "feature/folders → develop · 2 h ago · 1 comment"
        folders.files = 12
        folders.additions = 418
        folders.deletions = 96
        folders.fromReport = false
        folders.body =
            "Saved folders now live in the **bookmarks** servelet, so they sync with X.\n\n- Adds schema step 6 with a `folders` table\n- Moves existing folders on first open"
        val check = Models.CheckRun(
            "hacklet-check",
            "Bundle, manifest and size",
            Models.CheckStatus.PASSING
        )
        check.duration = "1m 52s"
        folders.checkRuns.add(check)
        folders.checkRuns.add(
            Models.CheckRun(
                "publish --verify",
                "Reproducible build matches",
                Models.CheckStatus.PASSING
            )
        )
        folders.checkRuns.add(
            Models.CheckRun(
                "servelet check",
                "24/24 tests",
                Models.CheckStatus.PASSING
            )
        )
        folders.changes.add(arrayOf<String?>("applet.json", "No new origins"))
        folders.changes.add(arrayOf<String?>("Servelet schema", "Step 6 added · folders table"))
        folders.changes.add(arrayOf<String?>("Files", "12 changed · +418 −96"))
        folders.commentList.add(
            Models.Comment(
                "claude-agent", true, "2 h ago",
                "Opened from your request in Assistant. The migration keeps existing saved stories in an \"Unsorted\" folder."
            )
        )
        folders.commentList.add(
            Models.Comment(
                "samokafor",
                false,
                "1 h ago",
                "Looks right. I'll try the build on my phone."
            )
        )
        list.add(folders)

        val ask = pull(
            "nirvana-applets/hacker-news",
            43,
            "Feed: fix comment count on Ask HN",
            "fix/ask-hn-comments",
            "develop",
            Models.CheckStatus.FAILING
        )
        ask.ago = "5 h ago"
        ask.meta = "fix/ask-hn-comments → develop · 5 h ago"
        ask.files = 2
        ask.additions = 14
        ask.deletions = 3
        ask.fromReport = true
        ask.hasBuild = false
        ask.body = "Fixes #57's sibling: Ask HN items count comments from the wrong element."
        val failing = Models.CheckRun(
            "hacklet-check",
            "Snapshot test failed: ask-item",
            Models.CheckStatus.FAILING
        )
        failing.duration = "1m 31s"
        ask.checkRuns.add(failing)
        ask.changes.add(arrayOf<String?>("applet.json", "No changes"))
        ask.changes.add(arrayOf<String?>("Files", "2 changed · +14 −3"))
        list.add(ask)

        val release = pull(
            "nirvana-applets/hacker-news",
            44,
            "Release hacker-news v0.5.0",
            "develop",
            "main",
            Models.CheckStatus.PASSING
        )
        release.release = true
        release.ago = "1 h ago"
        release.meta = "develop → main · release · 1 h ago"
        release.files = 31
        release.additions = 1204
        release.deletions = 377
        release.body =
            "- Saved folders sync with the bookmarks servelet\n- Three themes: Paper, Dusk and High contrast\n- Faster taps on long comment threads"
        release.checkRuns.add(
            Models.CheckRun(
                "hacklet-release",
                "Signed bundle ready",
                Models.CheckStatus.PASSING
            )
        )
        release.changes.add(arrayOf<String?>("applet.json", "Version 0.4.0 → 0.5.0"))
        list.add(release)

        val export = pull(
            "samokafor/my-applets",
            7,
            "notes: export a notebook to Markdown",
            "feature/export",
            "develop",
            Models.CheckStatus.RUNNING
        )
        export.ago = "20 min ago"
        export.meta = "feature/export → develop · 20 min ago"
        export.files = 4
        export.additions = 92
        export.deletions = 8
        export.checkRuns.add(
            Models.CheckRun(
                "hacklet-check",
                "Running",
                Models.CheckStatus.RUNNING
            )
        )
        list.add(export)

        val media = pull(
            "nirvana-applets/xlet",
            18,
            "Media paging",
            "feature/media-paging",
            "develop",
            Models.CheckStatus.PASSING
        )
        media.author = "dvasquez"
        media.ago = "1 day ago"
        media.meta = "dvasquez wants your review · 1 day ago"
        media.files = 6
        media.additions = 210
        media.deletions = 44
        list.add(media)
        return list
    }

    private fun pull(
        repo: String?,
        number: Int,
        title: String?,
        branch: String?,
        base: String?,
        checks: Models.CheckStatus
    ): Models.Pull {
        val pull = Models.Pull()
        pull.repo = repo
        pull.number = number
        pull.title = title
        pull.branch = branch
        pull.base = base
        pull.checks = checks
        pull.author = "samokafor"
        return pull
    }

    fun issues(): MutableList<Models.Issue> {
        val list: MutableList<Models.Issue> = ArrayList<Models.Issue>()
        val upvote = issue(
            "nirvana-applets/hacker-news",
            57,
            "Upvote fails with NOT_FOUND on item pages",
            "bug",
            "needs-repro"
        )
        upvote.fromAssistant = true
        upvote.ago = "40 min ago"
        upvote.meta = "Opened from Assistant · 40 min ago"
        upvote.linkedPull = 43
        upvote.body =
            ("**Summary**\nTapping upvote on an item page does nothing and the log shows NOT_FOUND.\n\n"
                    + "**Steps**\n1. Open any story\n2. Tap the upvote arrow\n\n"
                    + "**Expected**\nThe story is upvoted.\n\n**Actual**\nNothing happens. Hacker News · NOT_FOUND at 14:02.")
        upvote.environment.add(arrayOf<String?>("Applet", "hn-bookmarks 0.4.0"))
        upvote.environment.add(arrayOf<String?>("Moksha", "0.4.0"))
        upvote.environment.add(arrayOf<String?>("WebView", "156"))
        upvote.environment.add(arrayOf<String?>("Device", "Android phone"))
        upvote.environment.add(arrayOf<String?>("Android", "15"))
        upvote.attachments.add(arrayOf<String?>("logs-hn-1402.zip", "340 KB"))
        upvote.attachments.add(arrayOf<String?>("screenshot.png", "212 KB"))
        upvote.comments = 1
        upvote.commentList.add(
            Models.Comment(
                "claude-agent",
                true,
                "30 min ago",
                "The vote link's id changed on item pages. #43 points the selector at the new one."
            )
        )
        list.add(upvote)

        val dark = issue("nirvana-applets/hacker-news", 55, "Add dark mode to Saved", "enhancement")
        dark.ago = "3 days ago"
        dark.meta = "Opened 3 days ago"
        dark.body = "Saved ignores the Dusk theme."
        list.add(dark)

        val scroll = issue(
            "nirvana-applets/hacker-news",
            51,
            "Search results lose scroll position",
            "bug",
            "needs-repro"
        )
        scroll.ago = "1 week ago"
        scroll.meta = "Opened 1 week ago"
        scroll.body = "Going back from a story scrolls search results to the top."
        list.add(scroll)

        val poster =
            issue("nirvana-applets/xlet", 31, "Bookmarked videos show a blank poster", "bug")
        poster.ago = "2 days ago"
        poster.meta = "Opened 2 days ago"
        poster.body = "Video bookmarks have no poster image."
        list.add(poster)

        val comment = issue(
            "samokafor/my-applets",
            12,
            "reddit-notes: attach a note to a comment",
            "enhancement"
        )
        comment.ago = "4 days ago"
        comment.meta = "Opened 4 days ago"
        comment.body = "Notes attach only to threads today."
        list.add(comment)

        val servelet = issue(
            "nirvana-applets/bookmark-servelet",
            9,
            "Compact the database after large deletes",
            "enhancement"
        )
        servelet.ago = "2 weeks ago"
        servelet.meta = "Opened 2 weeks ago"
        list.add(servelet)
        return list
    }

    private fun issue(
        repo: String?,
        number: Int,
        title: String?,
        vararg labels: String?
    ): Models.Issue {
        val issue = Models.Issue()
        issue.repo = repo
        issue.number = number
        issue.title = title
        issue.author = "samokafor"
        issue.labels.addAll(labels.filterNotNull())
        return issue
    }

    fun needsYou(): MutableList<Models.FactoryItem> {
        val items: MutableList<Models.FactoryItem> = ArrayList<Models.FactoryItem>()
        items.add(
            Models.FactoryItem(
                "failing",
                "Checks failing on #43",
                "Feed: fix comment count on Ask HN",
                "nirvana-applets/hacker-news",
                43
            )
        )
        items.add(
            Models.FactoryItem(
                "review",
                "Review xlet #18",
                "Media paging · from dvasquez",
                "nirvana-applets/xlet",
                18
            )
        )
        items.add(
            Models.FactoryItem(
                "release",
                "Release v0.5.0 is ready",
                "hacker-news · checks passed",
                "nirvana-applets/hacker-news",
                44
            )
        )
        return items
    }

    fun activity(): MutableList<Models.FactoryItem> {
        val items: MutableList<Models.FactoryItem> = ArrayList<Models.FactoryItem>()
        items.add(
            Models.FactoryItem(
                "passed",
                "hacklet-check passed on develop",
                "hacker-news · 7d2a91c · 2 h ago",
                "nirvana-applets/hacker-news",
                0
            )
        )
        items.add(
            Models.FactoryItem(
                "merged",
                "Merged #41 \"Saved: swipe to remove\"",
                "hacker-news · 5 h ago",
                "nirvana-applets/hacker-news",
                41
            )
        )
        items.add(
            Models.FactoryItem(
                "issue",
                "New issue #57 from Assistant",
                "Upvote fails with NOT_FOUND on item pages",
                "nirvana-applets/hacker-news",
                57
            )
        )
        return items
    }

    /** Factory home stats: {number, label}. */
    fun factoryStats(): Array<Array<String?>> {
        return arrayOf<Array<String?>>(
            arrayOf<String?>("4", "Pull requests"),
            arrayOf<String?>("9", "Issues"),
            arrayOf<String?>("2", "Failing"),
            arrayOf<String?>("1", "Release")
        )
    }

    // -----------------------------------------------------------------------------------------
    // Assistant
    fun drafts(): MutableList<Models.Draft> {
        val list: MutableList<Models.Draft> = ArrayList<Models.Draft>()
        val upvote = Models.Draft()
        upvote.id = "demo-upvote"
        upvote.kind = "bug"
        upvote.title = "Upvote fails on item pages"
        upvote.repo = "nirvana-applets/hacker-news"
        upvote.appletId = "hn-bookmarks"
        upvote.happened = "Tapping upvote on a story does nothing."
        upvote.steps = "Open a story, tap the arrow."
        upvote.expected = "The story is upvoted."
        upvote.updatedAt = System.currentTimeMillis() - 40L * 60 * 1000
        upvote.preview = true
        list.add(upvote)
        val weekly = Models.Draft()
        weekly.id = "demo-weekly"
        weekly.kind = "feature"
        weekly.title = "Saved stories grouped by week"
        weekly.repo = "nirvana-applets/hacker-news"
        weekly.appletId = "hn-bookmarks"
        weekly.happened = "Group saved stories under week headings."
        weekly.updatedAt = System.currentTimeMillis() - 26L * 60 * 60 * 1000
        weekly.preview = true
        list.add(weekly)
        return list
    }

    /** (P) The canned AI-drafting exchange: the user's words and the assistant's draft. */
    fun aiDraft(appletName: String?, feature: Boolean): Array<String?> {
        if (feature) {
            return arrayOf<String?>(
                "I want saved stories grouped by week",
                ("Here's a draft for " + appletName + ": \"Group Saved stories by week\". As a reader, I want my saved stories grouped under week "
                        + "headings, so I can find what I saved around a given time. Acceptance: headings like \"This week\", newest first; "
                        + "the home feed is unchanged.")
            )
        }
        return arrayOf<String?>(
            "Upvoting on a story page does nothing",
            ("I found an input failure in the logs: vote → NOT_FOUND at 14:02. I've drafted \"Upvote fails with NOT_FOUND on item pages\" for "
                    + appletName + ", with the steps and the log lines attached.")
        )
    }

    fun capitalize(text: String?): String? {
        if (text == null || text.isEmpty()) return text
        return text.get(0).uppercaseChar().toString() + text.substring(1)
    }
}
