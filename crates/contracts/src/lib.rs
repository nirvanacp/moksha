//! Types shared by the Android shell, the Rust host and applet documents.
//!
//! JSON names are camelCase so they match the `hacklet` package (`hacklet/contracts` and `hacklet/sdk`).
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};

// ---------------------------------------------------------------------------------------------
// Versions

/// The version of every serialized boundary, the same values as `COMPAT` in `hacklet/contracts`.
/// Only the developer changes them; `tools/check-packages.mjs` compares the two tables.
pub mod compat {
    pub const MANIFEST_SCHEMA: u32 = 6;
    pub const BUNDLE_FORMAT: u32 = 3;
    pub const PROTOCOL: u32 = 3;
    pub const ADAPTER_API: u32 = 1;
    pub const SESSION_STATE: u32 = 1;
    pub const IMPORT_ENVELOPE: u32 = 1;
    pub const CREDENTIAL_ENVELOPE: u32 = 1;
    pub const COOKIE_ENVELOPE: u32 = 1;
    pub const PACKAGES_INDEX: u32 = 1;
}

/// The host's version table, sent to every document in `bound`.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HostCompat {
    pub manifest_schema: u32,
    pub bundle_format: u32,
    pub protocol: u32,
    pub adapter_api: u32,
    pub session_state: u32,
    pub import_envelope: u32,
    pub credential_envelope: u32,
    pub cookie_envelope: u32,
    pub packages_index: u32,
}

impl Default for HostCompat {
    fn default() -> Self {
        Self {
            manifest_schema: compat::MANIFEST_SCHEMA,
            bundle_format: compat::BUNDLE_FORMAT,
            protocol: compat::PROTOCOL,
            adapter_api: compat::ADAPTER_API,
            session_state: compat::SESSION_STATE,
            import_envelope: compat::IMPORT_ENVELOPE,
            credential_envelope: compat::CREDENTIAL_ENVELOPE,
            cookie_envelope: compat::COOKIE_ENVELOPE,
            packages_index: compat::PACKAGES_INDEX,
        }
    }
}

/// The largest import file the shell reads and the host accepts.
pub const IMPORT_MAX_BYTES: usize = 64 * 1024 * 1024;
/// The origin that serves an applet's own screens through `WebViewAssetLoader`. Each applet has
/// its own, so its storage, cookies and files are out of reach of every other applet's screens.
/// `.invalid` never resolves (RFC 6761), so only the shell can answer for it, and one label under
/// the top-level name leaves no parent domain that two applets could share a cookie on.
pub fn foreground_origin(applet_id: &str) -> String {
    format!("https://hacklet-{applet_id}.invalid")
}

// ---------------------------------------------------------------------------------------------
// Views

/// Which WebView of an applet a message or command concerns.
#[derive(Clone, Debug, PartialEq, Eq, Hash, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ViewRef {
    pub applet_id: String,
    pub role: Role,
}

/// Serialized as `"foreground"` or `"context:<id>"`, the same text documentIds use.
#[derive(Clone, Debug, PartialEq, Eq, Hash, Deserialize, Serialize)]
#[serde(try_from = "String", into = "String")]
pub enum Role {
    Foreground,
    Context(String),
}

impl From<Role> for String {
    fn from(role: Role) -> String {
        match role {
            Role::Foreground => "foreground".into(),
            Role::Context(id) => format!("context:{id}"),
        }
    }
}

impl TryFrom<String> for Role {
    type Error = String;
    fn try_from(value: String) -> Result<Self, String> {
        if value == "foreground" {
            return Ok(Role::Foreground);
        }
        match value.strip_prefix("context:") {
            Some(id) if !id.is_empty() => Ok(Role::Context(id.into())),
            _ => Err(format!("unknown view role {value}")),
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Shell events and commands

/// What a debug log's first line says about the app, its WebView and the phone. A shell that
/// does not send a field leaves it empty or zero.
#[derive(Clone, Debug, Default, Deserialize, Serialize)]
#[serde(default, rename_all = "camelCase")]
pub struct DeviceInfo {
    pub app_version: String,
    pub app_code: u64,
    pub webview_package: String,
    pub webview_version: String,
    pub model: String,
    pub android_release: String,
    pub sdk: u32,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(tag = "type", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum ShellEvent {
    MediaResult { save_id: u64, received: Option<u64>, total: Option<u64>, reason: Option<String> },
    OutboundResult { request_id: u64, data: Option<String>, status: Option<u16>, reason: Option<String> },
    /// Sent once per process, before any window's events. `files_dir` is the app's private
    /// files directory; `debuggable` is true on a debug build, the only build that accepts
    /// development imports.
    Attach {
        files_dir: String,
        /// The app's cache directory, where shared debug logs are written.
        #[serde(default)]
        cache_dir: String,
        #[serde(default)]
        debuggable: bool,
        /// Every covered context stays awake, as before contexts rested. For comparing and debugging.
        #[serde(default)]
        activity_off: bool,
        /// Covered websites load images too, as before light pages. For comparing and debugging.
        #[serde(default)]
        light_off: bool,
        /// The host keeps no cached watch values. For comparing and debugging.
        #[serde(default)]
        store_off: bool,
        #[serde(default)]
        website_first: bool,
        #[serde(default)]
        light_registry: bool,
        /// The app, WebView and phone, for the first line of a debug log.
        #[serde(default)]
        device: DeviceInfo,
    },
    /// The manager window (the Moksha list) was created. It has none of an earlier flow's screens.
    ManagerAttached,
    /// A window resumed. `applet_id` names an applet window; None is the manager.
    Resumed {
        #[serde(default)]
        applet_id: Option<String>,
    },
    Suspended {
        #[serde(default)]
        applet_id: Option<String>,
    },
    /// Android Back in a window. The WebViews never handle Back themselves.
    Back {
        #[serde(default)]
        applet_id: Option<String>,
    },
    /// The website bar's Done button over a revealed context.
    WebsiteDone {
        #[serde(default)]
        applet_id: Option<String>,
    },
    /// The manager's list opened an applet: the host starts or brings forward its window.
    OpenApplet { applet_id: String },
    /// An applet window was created. `restored` is true when Android recreated it from its
    /// Recents card; a new window forgets where the applet was and starts it fresh.
    AppletWindowCreated {
        applet_id: String,
        restored: bool,
        #[serde(default)]
        preconnect: bool,
        #[serde(default)]
        activate_early: bool,
    },
    /// An applet window was destroyed. `finished` is true when the user closed it, such as by
    /// swiping its Recents card away; the host then forgets where the applet was.
    AppletWindowClosed { applet_id: String, finished: bool },
    /// A website link shared to Moksha or typed in "Open a link". `applet_id` is set when the
    /// user picked an applet from `ChooseApplet`. `external` is true for a link another app
    /// shared. The link opens in the applet's own window.
    OpenUrl {
        url: String,
        applet_id: Option<String>,
        #[serde(default)]
        external: bool,
    },
    /// Shows the manager's list.
    Home,
    /// A Moksha menu choice in an applet window.
    Menu {
        #[serde(default)]
        applet_id: Option<String>,
        action: MenuAction,
    },
    /// `onPageStarted`: a new document committed in a view, with its post-redirect URL.
    DocumentStarted { view: ViewRef, url: String },
    /// A string a document posted on `__hackletBridge`, forwarded unparsed.
    DocumentMessage { view: ViewRef, payload: String },
    /// `doUpdateVisitedHistory`, with the back-forward list's current item, index and size.
    /// `can_go_back` is `index > 0` and `can_go_forward` is `index < size - 1`.
    ContextNavigated {
        view: ViewRef,
        url: String,
        index: i32,
        size: i32,
        can_go_back: bool,
        can_go_forward: bool,
        same_document: bool,
        reload: bool,
    },
    /// One loss per view. Only the selected view has consent to reload while revealed.
    RendererGone {
        view: ViewRef,
        #[serde(default)]
        reload_requested: bool,
        #[serde(default)]
        shared_reload: bool,
    },
    /// The page missed its checks. Some engines or shared renderers need a user decision.
    RendererUnresponsive { view: ViewRef, #[serde(default)] reload_only: bool },
    /// None when a dialog, navigation or page replacement interrupted the check.
    RendererProbed { view: ViewRef, token: u64, responsive: Option<bool>, reload_only: bool },
    /// A `HistoryGo` that moved nothing: `history.go` did not start a navigation and the
    /// WebView's own list had no entry at that offset.
    HistoryUnmoved { view: ViewRef },
    /// The revealed context's user tapped a link that opens a new window, such as a
    /// `target=_blank` link. A script's window opens as a popup in the shell, and a hidden page or
    /// a window without a tap opens nothing, so neither reaches the host. `url` is the link. The host answers with `LoadUrl`, another applet or
    /// `ShowWindow`.
    WindowRequested { view: ViewRef, url: String },
    /// An import file. `release` is the text of a bundled applet's release record, when the APK has one.
    ImportFound {
        kind: ImportKind,
        path: String,
        payload: String,
        #[serde(default)]
        release: Option<String>,
    },
    ServiceResponse { request_id: u64, status: u16, body: Value },
    ServiceFailed { request_id: u64, code: ErrorCode, message: String },
    /// A storage worker result, relayed by the shell to the UI thread.
    StorageCompleted { payload: String },
    /// A watch value the store thread kept, for the subscription `serial` that asked for it,
    /// relayed by the shell to the UI thread. `url` is the page it was read from, without its
    /// fragment, and `at` the epoch milliseconds of its last change.
    StoreCached { applet_id: String, context: String, stream: String, serial: u64, url: String, at: u64, snapshot: Value },
    /// A watch update passed the worker. Recheck its binding before delivery.
    ProjectionReady {
        applet_id: String, context: String, stream: String, serial: u64,
        generation: u64, turn: u64, epoch: u64, seq: u64, kind: EmitKind, payload: String,
    },
    /// The store thread missed a message of the stream and dropped the value it kept, relayed by
    /// the shell to the UI thread. The host asks the page for a fresh snapshot.
    StoreResync { applet_id: String, context: String, stream: String },
    /// The log thread copied the applet's debug log for `ExportLog`, relayed by the shell to the
    /// UI thread: `path` is the file in the cache's `shared-logs/`, or None when the applet has
    /// no log or the copy failed. The host answers `LogExported`.
    LogExportDone {
        applet_id: String,
        #[serde(default)]
        path: Option<String>,
    },
    /// The log thread deleted the applet's debug log files, relayed by the shell to the UI
    /// thread. The host answers `LogDeleted`.
    LogDeleted { applet_id: String },
    /// The user removed websites' cookies and storage: signed out of sites in settings, or moved
    /// the applet `applet_id` to another sign-in. The host forgets the watch values it kept, of
    /// that applet or, without one, of every applet.
    WebsiteDataRemoved {
        #[serde(default)]
        applet_id: Option<String>,
    },
    Tick,
    /// Android asked the process to free memory (`ComponentCallbacks2` level). At 40
    /// (`TRIM_MEMORY_BACKGROUND`) or above, the host retires every applet whose window is not resumed.
    TrimMemory { level: u32 },
    /// The answer to `Fetch` and `GitBranch`. `status` is 0 when no response arrived and `error`
    /// says why; a `GitBranch` whose branch does not exist answers 404. `body` is the UTF-8 body for
    /// an in-memory fetch, `path` the written file for `to_file`. `rate_remaining` and `rate_reset`
    /// (epoch seconds) are the rate limit headers: GitHub's `X-RateLimit-Remaining` and
    /// `X-RateLimit-Reset`, or GitLab's `RateLimit-Remaining` and `RateLimit-Reset`. `sso` is the
    /// URL from GitHub's `X-GitHub-SSO` header (`required; url=<url>`), sent with a 403 when an
    /// organization's SAML single sign-on has not authorized the token.
    FetchCompleted {
        request_id: String,
        status: u16,
        error: Option<String>,
        etag: Option<String>,
        final_url: Option<String>,
        rate_remaining: Option<u32>,
        rate_reset: Option<u64>,
        body: Option<String>,
        path: Option<String>,
        #[serde(default)]
        sso: Option<String>,
    },
    /// Add applet: a repository as `owner/name`, `gitlab:group/project`, or a GitHub or GitLab
    /// URL. `credentials` says which providers the shell holds a token for.
    AddFromRepository {
        input: String,
        #[serde(default)]
        credentials: Credentials,
    },
    /// Add from file: a copied bundle file, with a copied release record when the user picked one.
    ReviewFile { path: String, release: Option<String> },
    /// A choice on the repository screen. `version` None is the newest compatible stable version.
    ChooseCandidate { applet_id: String, version: Option<String> },
    /// The user's answer to `ShowImportReview`. `replace` is required to accept a replacement.
    ReviewDecision { review_id: String, accept: bool, replace: Option<ReplaceMode> },
    /// Checks GitHub- and GitLab-sourced applets for updates: one applet, or all. `manual` is false
    /// for the launcher's automatic check, which the host runs at most every six hours. An applet
    /// from a private repository is checked only when `credentials` holds its provider.
    CheckUpdates {
        applet_id: Option<String>,
        manual: bool,
        #[serde(default)]
        credentials: Credentials,
    },
    /// Ends the running add, review or update flow, from a dismissed screen.
    CancelFlow,
    RemoveApplet { applet_id: String },
    /// Erases the applet's stored data; the applet and its service connections stay.
    ClearData { applet_id: String },
    /// Keeps the installed release the publisher withdrew; later checks stop flagging that tag.
    KeepVersion { applet_id: String },
    /// The end of an `Input`: `ok` is false, with `message`, when the shell dispatched nothing,
    /// because the view is gone, is not a hidden context, or cannot take an event.
    InputDone {
        view: ViewRef,
        token: u64,
        ok: bool,
        #[serde(default)]
        message: Option<String>,
    },
    /// A hidden context's page called `alert`, `confirm`, `prompt` or raised `beforeunload`, and
    /// the shell shows the dialog itself over the applet UI. The page waits, so its calls' deadlines
    /// pause until `JsDialogClosed` carries `token`. A revealed page shows WebView's own dialog and
    /// never sends this.
    JsDialog { view: ViewRef, token: u64 },
    /// Dialog `token` ended in the shell: the user answered it, or its page navigated or was
    /// destroyed and the shell cancelled it.
    JsDialogClosed { view: ViewRef, token: u64 },
    /// The end of a `UserAction`: `result` when `ok`, otherwise `code` and `message`. The shell
    /// did nothing when it answers `USER_ACTION_REQUIRED`.
    UserActionDone {
        token: u64,
        ok: bool,
        #[serde(default)]
        code: Option<ErrorCode>,
        #[serde(default)]
        message: Option<String>,
        #[serde(default)]
        result: Option<Value>,
    },
    /// The end of a `SendFiles`: when `ok`, every file reached the page's reply proxy, followed
    /// by the end message.
    FilesSent {
        token: u64,
        ok: bool,
        #[serde(default)]
        code: Option<ErrorCode>,
        #[serde(default)]
        message: Option<String>,
    },
    /// The one-time grant of `view` ended: `used` when the page used it, otherwise it expired or
    /// was cleared by a navigation, a reveal, a cover, a popup or the view's end.
    GrantEnded { view: ViewRef, grant: GrantKind, used: bool },
    /// The applet's debug log switch, sent when the user turns it on or off and, for each applet
    /// whose log is on, after `Attach`.
    DebugLog { applet_id: String, on: bool },
    /// One shell event for the applet's debug log. The host writes it only while the log is on.
    Log { applet_id: String, entry: LogEntry },
    /// Copies the applet's debug log to one file to share. The host answers `LogExported` once
    /// its log thread made the copy.
    ExportLog { applet_id: String },
    /// Deletes the applet's debug log files. The host answers `LogDeleted` once they are gone.
    DeleteLog { applet_id: String },
}

/// One debug log event from the shell or a document. `t` is milliseconds since the epoch, `ev`
/// names the event and `d` holds its fields: names, counts, durations and error codes, never page
/// text, stored data, typed text, cookies or query strings.
#[derive(Clone, Debug, Deserialize, Serialize)]
pub struct LogEntry {
    pub t: u64,
    pub ev: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub d: Option<Value>,
}

/// Something only the user may start, carried out by the shell after a fresh tap on the applet
/// UI. The shell answers `UserActionDone`.
#[derive(Clone, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum UserAction {
    SaveMedia { url: String, media_kind: String, name: String },
    DeliverFile { path: String, mime: String, share: bool, remaining_ms: u64 },
    BrowserOpen { url: String },
    SetSecret { applet: String, label: String, account: String, outbound: String, origin: String, name: Option<String> },
    /// Opens Android's file picker. `accept` holds MIME types or `.ext` suffixes.
    PickFiles { accept: Vec<String>, multiple: bool },
    /// Saves `url` (https or `data:`) to Downloads, with the cookies of the command's `view`.
    Save {
        url: String,
        #[serde(default)]
        filename: Option<String>,
    },
    /// Opens Android's share sheet.
    Share {
        #[serde(default)]
        title: Option<String>,
        #[serde(default)]
        text: Option<String>,
        #[serde(default)]
        url: Option<String>,
    },
    /// Opens `url` in another app, never in a browser.
    OpenExternal { url: String },
    /// Lets the command's `view` use one website feature once.
    Grant { grant: GrantKind },
    /// Turns the applet's notifications on, asking Android first when needed.
    EnableNotifications,
}

/// How long a hidden page's one-time grant lasts unused.
pub const GRANT_MS: u64 = 5_000;

/// A website feature a hidden page may use once, after the user's tap.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum GrantKind {
    Fullscreen,
    Download,
    Window,
    Handoff,
    Location,
}

/// One picked file the shell posts to a page; `id` is the handle `files.pick` returned.
#[derive(Clone, Debug, PartialEq, Eq, Deserialize, Serialize)]
pub struct FileRef {
    pub id: String,
    pub name: String,
    pub mime: String,
    pub size: u64,
}

/// How long the shell has for a user action, which can wait on the user in a picker or a prompt.
pub const USER_ACTION_DEADLINE_MS: u64 = 600_000;
/// The most `accept` entries of `files.pick`.
pub const ACCEPT_MAX: usize = 16;
/// The most files one `files.pick` returns, and one `page.files` sends.
pub const FILES_MAX: usize = 16;
/// The largest picked file, in bytes.
pub const FILE_BYTES_MAX: u64 = 64 * 1024 * 1024;
/// The most bytes one `page.files` sends.
pub const FILES_BYTES_MAX: u64 = 128 * 1024 * 1024;
/// The largest document message the host takes by default, in bytes (`Limits::message_max_bytes`).
pub const MESSAGE_MAX_BYTES: usize = 262_144;
/// The longest `data:` URL `downloads.save` takes: one message, less 16 KiB for the rest of it.
pub const SAVE_DATA_URL_MAX: usize = MESSAGE_MAX_BYTES - 16 * 1024;
/// The longest file name `downloads.save` takes.
pub const FILENAME_MAX: usize = 128;
/// The longest `share.open` title and text.
pub const SHARE_TITLE_MAX: usize = 200;
pub const SHARE_TEXT_MAX: usize = 4_000;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum MenuAction {
    /// "Open Moksha": brings the manager forward and leaves the applet as it is.
    Home,
    Reload,
    ViewWebsite,
    Info,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum ImportKind {
    /// A development import from `hacklet applet dev install`.
    Bundle,
    /// An applet bundled into the APK, staged by the shell.
    Bundled,
}

/// `push` adds a history entry; `replace` replaces the current one.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum NavigateMode {
    #[default]
    Push,
    Replace,
}

/// What the applet knows of the page's own link to a `context.navigate` URL. `absent` lets the
/// shell's route skip the link step; `present`, or no hint, keeps it.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum LinkHint {
    Absent,
    Present,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum StatusKind {
    /// The applet was built for another Moksha; it is listed and cannot be launched.
    Incompatible,
    /// The shared renderer stopped; the applet was retired.
    RendererLost,
    /// An import file was installed or recorded.
    ImportReceived,
}

/// How much of a covered context's website runs. Ordered: a context takes the highest level
/// asked for. `Resting` is hidden and paused, `Running` is hidden with its scripts and media
/// going, `Awake` runs and draws as a visible page does.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum ActivityLevel {
    Resting,
    Running,
    Awake,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(tag = "type", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum ShellCommand {
    SetBars { applet_id: String, status: String, navigation: String, dark_icons: bool },
    HapticsTick { applet_id: String, kind: String },
    CancelMedia { save_id: u64 },
    SendOutbound { applet_id: String, request_id: u64, request: Box<OutboundRequest>, provider: Box<OutboundProvider>, sites: Vec<String> },
    CancelOutbound { request_id: u64 },
    SecretInfo { applet_id: String, token: u64, account: String, outbound: String, name: String, origin: Option<String>, delete: bool },
    /// `updates_checked_at` is when the last update check of every applet ran, in ms since the
    /// epoch; 0 when none has.
    ShowLauncher {
        applets: Vec<LauncherEntry>,
        #[serde(default)]
        updates_checked_at: u64,
    },
    /// The launcher entries for applet windows, such as when one is created. Each window
    /// keeps them for its menu and pages and stays on its applet.
    UpdateApplets {
        applets: Vec<LauncherEntry>,
        #[serde(default)]
        updates_checked_at: u64,
    },
    /// Open a connection in the website profile without requesting a document.
    Preconnect { applet_id: String, origin: String },
    /// Shows the applet container with the splash until `RevealForeground`.
    ShowApplet { applet_id: String, name: String, accent: Option<String>, icon: Option<String> },
    CreateView { view: ViewRef, url: String, origins: Vec<String>, start_script: Option<String> },
    DestroyView { view: ViewRef },
    /// Destroys the context's engine view and keeps what `RestoreView` needs: its saved state when
    /// the engine can save one, else nothing. The shell answers nothing.
    DiscardView { view: ViewRef },
    /// Creates the view again: from the saved state when there is one (history kept), else by
    /// loading `url` (history starts over). Otherwise as `CreateView`.
    RestoreView { view: ViewRef, url: String, origins: Vec<String>, start_script: Option<String> },
    /// `push` is `loadUrl`; `replace` is `location.replace(url)`, with `loadUrl` when the page cannot run script.
    /// `same_document` asks the page to route to `url` itself; see `WebsitePage.route`.
    LoadUrl {
        view: ViewRef,
        url: String,
        mode: NavigateMode,
        #[serde(default)]
        same_document: bool,
        /// The applet's hint for the link step of the page's route; absent when it gave none.
        #[serde(default, skip_serializing_if = "Option::is_none")]
        link_hint: Option<LinkHint>,
    },
    /// Hides the splash of `applet_id`'s window.
    RevealForeground { applet_id: Option<String> },
    /// Moves the context's WebView above the foreground and shows the website bar.
    RevealContext { view: ViewRef, title: String },
    /// Moves the revealed context of `applet_id`'s window back under the foreground.
    CoverContext { applet_id: Option<String> },
    /// How much of a covered context's website runs from now on. A revealed context ignores it.
    SetActivity { view: ViewRef, level: ActivityLevel },
    /// A covered context skips image downloads (`on`) or loads them again (`!on`), before it is
    /// revealed. GeckoView ignores it.
    SetLight { view: ViewRef, on: bool },
    /// Page-side `history.go(delta)`, with the native fallback the shell applies.
    HistoryGo { view: ViewRef, delta: i32 },
    Reload { view: ViewRef },
    ProbeRenderer { view: ViewRef, token: u64 },
    TerminateRenderer { view: ViewRef },
    ShowRendererReload { view: ViewRef, recoverable: bool },
    PostMessage { view: ViewRef, payload: String },
    /// The shell's `ServiceClient` looks up the stored credential for (`applet_id`, `service_id`).
    ServiceRequest {
        request_id: u64,
        applet_id: String,
        service_id: String,
        path: String,
        method: String,
        body: Option<Value>,
    },
    /// `applet_id` names the window that shows it; None is the manager, or the most recently
    /// resumed window when the manager is not attached.
    ShowError {
        #[serde(default)]
        applet_id: Option<String>,
        message: String,
    },
    ShowInfo {
        #[serde(default)]
        applet_id: Option<String>,
        title: String,
        message: String,
    },
    /// What to do with an opened link: open it in one of `applets` (the applets that use its
    /// website, possibly none) or create a new applet. The shell answers a pick with `OpenUrl`
    /// carrying its id and `external` unchanged.
    ChooseApplet {
        url: String,
        applets: Vec<LauncherEntry>,
        #[serde(default)]
        external: bool,
    },
    /// Shows `url` in a website sheet over the applet, signed in like `view`, with the website
    /// bar's Done to close it. It answers a `WindowRequested` for a site no applet uses.
    ShowWindow { view: ViewRef, url: String },
    /// The status sheet: an incompatible applet, a lost renderer or a received import.
    ShowStatus {
        #[serde(default)]
        applet_id: Option<String>,
        kind: StatusKind,
        applet: Option<Box<LauncherEntry>>,
        details: String,
    },
    /// Asks the shell to send `Tick` after `delay_ms`, for deadlines shorter than the periodic tick.
    Wake { delay_ms: u64 },
    /// Moves the task of `applet_id`'s window (None: the manager's) behind the previous task.
    MoveTaskToBack { applet_id: Option<String> },
    /// Starts or brings forward the applet's window, its own task in Recents. `url` is a link it
    /// opens; the host keeps the link and loads it when the window resumes.
    StartAppletWindow { applet_id: String, url: Option<String> },
    /// Closes the applet's window and removes its Recents card.
    CloseAppletWindow { applet_id: String },
    /// Brings the manager window (the Moksha list) forward.
    OpenManager,
    /// The shell drops what it can rebuild: decoded applet icons, each engine's in-memory page caches.
    TrimCaches,
    /// An HTTPS GET for the host. The shell follows redirects only to `hosts`, which must also be
    /// in its own `FETCH_HOSTS`. With `to_file`, the body is written to that path (through
    /// `<to_file>.part`) and refused beyond `max_bytes`.
    ///
    /// `accept`, when set, is the request's `Accept` header, in place of the shell's default:
    /// `application/octet-stream` for a private GitHub release asset read through the API.
    /// `credential` names the provider whose token the shell attaches when it holds one, on that
    /// provider's own hosts only (`Provider::credential_hosts`), and never after a redirect to
    /// another host. None sends no token.
    Fetch {
        request_id: String,
        url: String,
        max_bytes: u64,
        etag: Option<String>,
        to_file: Option<String>,
        hosts: Vec<String>,
        #[serde(default)]
        accept: Option<String>,
        #[serde(default)]
        credential: Option<Provider>,
    },
    /// Resolve an exact branch ref of `repository` (GitHub `owner/name` or GitLab
    /// `group/…/project`) on `provider`, through `https://<provider host>/<repository>.git`.
    /// FetchCompleted returns the full commit ID in its body, or status 404 when the branch does
    /// not exist. With `credential`, the shell signs in with the provider's token when it holds one.
    GitBranch {
        request_id: String,
        repository: String,
        branch: String,
        #[serde(default)]
        provider: Provider,
        #[serde(default)]
        credential: bool,
    },
    /// A modal progress message for a running applet flow; None hides it. Cancel sends `CancelFlow`.
    ShowProgress { message: Option<String> },
    /// The applets a repository offers. `repository` is its full name on `provider`; `private`
    /// is set for a private (GitHub) or non-public (GitLab) repository.
    ShowRepositoryApplets {
        repository: String,
        note: Option<String>,
        applets: Vec<RepositoryApplet>,
        #[serde(default)]
        provider: Provider,
        #[serde(default)]
        private: bool,
    },
    /// The review before installing. The buttons follow `outcome`. `publisher` is the GitHub owner
    /// or the GitLab top-level group; `notes` and `published_at` come from the release the build
    /// was downloaded from. `previous` is the installed applet with the same id, for comparing.
    /// `provider` and `private` describe a repository source; a file install has neither.
    ShowImportReview {
        review_id: String,
        applet_id: String,
        name: String,
        version: Option<String>,
        source_label: String,
        origins: Vec<String>,
        capabilities: ReleaseCapabilities,
        outcome: ReviewOutcome,
        warnings: Vec<String>,
        #[serde(default)]
        publisher: Option<String>,
        #[serde(default)]
        bundle_sha256: String,
        #[serde(default)]
        bundle_bytes: u64,
        #[serde(default)]
        notes: Option<String>,
        #[serde(default)]
        published_at: Option<String>,
        #[serde(default)]
        previous: Option<Box<LauncherEntry>>,
        #[serde(default)]
        provider: Option<Provider>,
        #[serde(default)]
        private: bool,
    },
    /// A reviewed install finished. `updated` is set when an earlier version was installed.
    ShowInstalled {
        applet_id: String,
        name: String,
        version: Option<String>,
        origins: Vec<String>,
        updated: bool,
    },
    /// The shell deletes the applet's stored service credentials.
    ForgetApplet { applet_id: String },
    /// The answer to `ExportLog`: the file in the cache's `shared-logs/` that holds the applet's
    /// debug log, or None when it has none or the copy failed.
    LogExported { applet_id: String, path: Option<String> },
    /// The applet's debug log files are deleted: after `DeleteLog`, and after its data was
    /// cleared or it was removed. The shell shows that it has no log to share.
    LogDeleted { applet_id: String },
    /// The foreground asked to notify the user. The shell posts it only when the user turned
    /// the applet's notifications on; `url` opens in the applet's window when tapped.
    PostNotification { applet_id: String, id: String, title: String, body: Option<String>, url: Option<String> },
    /// Real Android input for a hidden context's WebView, dispatched in order. The shell answers
    /// with `InputDone` carrying `token`.
    Input { view: ViewRef, token: u64, events: Vec<InputEvent> },
    /// Carries out `action` for the applet, after checking the user tapped its UI. `view` is the
    /// context the action concerns, when it concerns one.
    UserAction {
        applet_id: String,
        token: u64,
        #[serde(default)]
        view: Option<ViewRef>,
        action: UserAction,
    },
    /// Posts picked files to `view`'s page through its reply proxy, never through the host. The
    /// shell answers `FilesSent` carrying `token`.
    SendFiles { view: ViewRef, token: u64, files: Vec<FileRef> },
    /// The applet let go of these picked files; the shell forgets them.
    ReleaseFiles { applet_id: String, ids: Vec<String> },
}

/// One input event of `Input` or `page.input`. `x` and `y` are CSS pixels of the visual viewport
/// at scale 1, which the shell multiplies by the display density.
#[derive(Clone, Debug, PartialEq, Deserialize, Serialize)]
#[serde(tag = "type", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum InputEvent {
    /// A touch tap: down and up at one point.
    Tap { x: f64, y: f64 },
    /// A mouse pointer entering or moving to the point.
    Hover { x: f64, y: f64 },
    /// The mouse pointer leaving the view.
    HoverExit,
    /// One key by its DOM `key` name, with `Shift`, `Control`, `Alt` or `Meta` held.
    Key {
        key: String,
        #[serde(default)]
        modifiers: Vec<String>,
    },
    /// Text typed into the focused element, as key presses.
    Text { text: String },
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum AppletStatus {
    Current,
    Incompatible,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LauncherEntry {
    pub applet_id: String,
    pub name: String,
    pub accent: Option<String>,
    /// The absolute path of the installed revision's icon file, when the manifest names one.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub icon: Option<String>,
    pub status: AppletStatus,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub direction: Option<Direction>,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub mismatches: Vec<Mismatch>,
    /// The installed version, when the source names one.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub version: Option<String>,
    /// Where the applet came from, for display: a repository, a file, bundled or development.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub source: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub source_kind: Option<SourceKind>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub update: Option<AppletUpdate>,
    /// The installed manifest's origins; empty for an incompatible applet whose files are unknown.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub origins: Vec<String>,
    /// The remote services, which have Service connections cards and credentials.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub services: Vec<String>,
    /// The services a bundled servelet answers on the phone; they need no connection.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub local_services: Vec<String>,
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    pub storage: bool,
    /// The installed manifest's `capabilities.notifications`, which the shell schedules from.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub notifications: Option<Box<NotificationDeclaration>>,
    /// The GitHub owner of a GitHub source, the top-level group of a GitLab source.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub publisher: Option<String>,
    /// A GitHub source's `owner/name`, or a GitLab source's `group/…/project`, and the applet's
    /// path in it, `.` for the root.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub repository: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub path: Option<String>,
    /// When the current revision was installed, in ms since the epoch.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub installed_at: Option<u64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub bundle_sha256: Option<String>,
    /// Set for an applet from a private (GitHub) or non-public (GitLab) repository.
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    pub private: bool,
    /// The branch a branch-channel source follows; absent for releases, files and bundled applets.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub branch: Option<String>,
    /// Why the last update check could not check this applet, for the applet page and Updates:
    /// "Sign in to GitHub to check for updates", "GitLab no longer gives access. Sign in again.",
    /// "The repository was removed, renamed or made private." or "The branch <name> no longer
    /// exists". The installed version keeps working. Cleared by the next successful check.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub update_problem: Option<String>,
}

/// The kind of source an applet was installed from, for the shell's choices.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum SourceKind {
    Github,
    Gitlab,
    File,
    Bundled,
    Dev,
}

/// An update found for a GitHub-sourced applet. `withdrawn` is set when the installed release no
/// longer exists; `version` is then the release offered in its place, if any. `new_origins`,
/// `new_services` and `gains_storage` are what the offered version asks for beyond the installed
/// one. `incompatible` is the newest newer version, when it does not run on this Moksha.
#[derive(Clone, Debug, Default, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AppletUpdate {
    pub version: Option<String>,
    pub prerelease: bool,
    pub withdrawn: bool,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub new_origins: Vec<String>,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub new_services: Vec<String>,
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    pub gains_storage: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub incompatible: Option<String>,
}

// ---------------------------------------------------------------------------------------------
// Adding, reviewing and updating applets

/// Hosts the shell may fetch from. The shell keeps an equal list in `Fetcher.FETCH_HOSTS`.
pub const FETCH_HOSTS: [&str; 6] = [
    "api.github.com",
    "github.com",
    "raw.githubusercontent.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "gitlab.com",
];

/// A Git hosting service Moksha adds applets from.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Provider {
    #[default]
    Github,
    Gitlab,
}

impl Provider {
    /// The name people know it by, for messages.
    pub fn name(self) -> &'static str {
        match self {
            Provider::Github => "GitHub",
            Provider::Gitlab => "GitLab",
        }
    }

    /// The hosts that may receive this provider's token. Signed download URLs on other hosts,
    /// such as `objects.githubusercontent.com`, reject it, and no other host may see it.
    pub fn credential_hosts(self) -> &'static [&'static str] {
        match self {
            Provider::Github => &["api.github.com", "github.com", "raw.githubusercontent.com"],
            Provider::Gitlab => &["gitlab.com"],
        }
    }
}

/// The providers the shell holds a token for, sent with `AddFromRepository` and `CheckUpdates`.
/// A private repository is read only with its provider's flag set.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Deserialize, Serialize)]
pub struct Credentials {
    #[serde(default)]
    pub github: bool,
    #[serde(default)]
    pub gitlab: bool,
}

impl Credentials {
    pub fn has(self, provider: Provider) -> bool {
        match provider {
            Provider::Github => self.github,
            Provider::Gitlab => self.gitlab,
        }
    }
}
/// The largest API response or release record the host fetches.
pub const FETCH_API_MAX_BYTES: u64 = 2 * 1024 * 1024;

/// Release: GitHub Releases with a release record. Branch: the committed `published/` build on a
/// branch, pinned to its commit.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Channel {
    Release,
    Branch,
}

/// What a replacement does with the replaced applet's stored data.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum ReplaceMode {
    Keep,
    Erase,
}

#[derive(Clone, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum ReviewOutcome {
    Install,
    Update { from: Option<String> },
    Reinstall,
    Downgrade { from: String },
    /// Another source's applet with the same id is installed; `from_source` describes it.
    Replace { from_source: String },
    Blocked { reason: String },
}

/// An applet on the repository screen.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RepositoryApplet {
    pub applet_id: String,
    pub name: String,
    pub path: String,
    pub channel: Channel,
    /// The version Add installs: the newest compatible stable one, or None when there is none.
    pub version: Option<String>,
    /// Every version, newest first. The shell shows prereleases only with "Show prereleases".
    pub versions: Vec<CandidateVersion>,
    /// The installed version, when this applet is installed from this repository.
    pub installed: Option<String>,
    pub note: Option<String>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CandidateVersion {
    pub version: String,
    pub prerelease: bool,
    pub compatible: bool,
    pub note: Option<String>,
    /// The GitHub release's date (ISO 8601) and the first paragraph of its notes.
    #[serde(default)]
    pub published_at: Option<String>,
    #[serde(default)]
    pub notes: Option<String>,
}

// ---------------------------------------------------------------------------------------------
// Compatibility

/// `Outdated`: built for an older Moksha. `Newer`: needs a newer Moksha. `Mixed`: both.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Direction {
    Outdated,
    Newer,
    Mixed,
}

/// One version that differs from the host's. `applet` is `"missing"` when the bundle has none.
#[derive(Clone, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Mismatch {
    pub field: String,
    pub applet: String,
    pub host: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Compatibility {
    Current,
    Incompatible { direction: Direction, mismatches: Vec<Mismatch> },
}

// ---------------------------------------------------------------------------------------------
// Manifest (schema 6) and bundle (format 3)

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Manifest {
    pub schema_version: u32,
    pub id: String,
    pub name: String,
    pub origins: Vec<String>,
    pub foreground: Foreground,
    pub contexts: Vec<Context>,
    pub capabilities: Capabilities,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub shell: Option<Shell>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Foreground {
    pub kind: ForegroundKind,
    /// The UI's HTML file inside the bundle.
    pub entry: String,
}

/// How the host creates the applet's UI. A web UI is an HTML document in the foreground WebView.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum ForegroundKind {
    Web,
}

/// One WebView with its own history. The first context is active at launch.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Context {
    pub id: String,
    pub start_url: String,
    /// `lazy`: the view is created the first time the applet uses the context.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub start: Option<ContextStart>,
}

/// When a context's view is created. The first context is never lazy.
#[derive(Clone, Copy, Debug, Deserialize, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub enum ContextStart {
    /// With the others, once the first context's page commits.
    Eager,
    /// The first time the applet uses the context: a page call, a navigation or `context.active`.
    Lazy,
}

impl Context {
    pub fn lazy(&self) -> bool {
        self.start == Some(ContextStart::Lazy)
    }
}

#[derive(Clone, Debug, Default, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Capabilities {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub media_save: Option<MediaOrigins>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub storage: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub services: Option<Vec<ServiceDeclaration>>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub notifications: Option<NotificationDeclaration>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub secrets: Option<SecretNames>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub outbound: Option<Vec<OutboundProvider>>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
pub struct MediaOrigins {
    pub origins: Vec<String>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
pub struct SecretNames {
    pub names: Vec<String>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct OutboundProvider {
    pub id: String,
    pub label: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub origin: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub user_origin: Option<bool>,
    pub methods: Vec<String>,
    pub paths: Vec<String>,
    pub headers: std::collections::BTreeMap<String, String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub stream: Option<bool>,
}

/// `capabilities.notifications`: `{}` lets the foreground notify; `service` and `path` add a
/// background poll of the applet's service every `intervalMinutes` (15 to 1440, default 60).
#[derive(Clone, Debug, Default, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct NotificationDeclaration {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub service: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub path: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub interval_minutes: Option<u32>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ServiceDeclaration {
    pub id: String,
    pub config: String,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Shell {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub accent: Option<String>,
    /// A square PNG under `assets/` that the launcher, shortcuts and Recents show.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub icon: Option<String>,
}

/// The versions a bundle was built against, written by the builder.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct BundleCompat {
    pub manifest_schema: u32,
    pub bundle_format: u32,
    pub protocol: u32,
    pub adapter_api: u32,
    pub sdk: String,
    pub tools: String,
    pub built_at: String,
}

/// `bundle.json` in the revision directory.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Bundle {
    pub format: u32,
    pub compat: BundleCompat,
    pub manifest: Manifest,
    pub files: Vec<BundleFile>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct BundleFile {
    pub path: String,
    pub sha256: String,
}

/// `applet-<id>.bundle.json`, the transport form of a bundle. Parsed before any version is
/// read, so it types the bundle only as far as envelope validation and classification need.
/// Files from before the envelope version have no `envelope` field.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportEnvelope {
    #[serde(default)]
    pub envelope: Option<u32>,
    pub bundle: BundleHeader,
    pub entries: Vec<BundleEntry>,
}

/// A bundle of any format: the version fields and the file list.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct BundleHeader {
    pub format: u32,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub compat: Option<Map<String, Value>>,
    pub manifest: ManifestHeader,
    pub files: Vec<BundleFile>,
}

/// A manifest of any schema: the fields every schema has, and the rest unparsed.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ManifestHeader {
    pub schema_version: u32,
    pub id: String,
    pub name: String,
    #[serde(flatten)]
    pub rest: Map<String, Value>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct BundleEntry {
    pub path: String,
    pub encoding: Encoding,
    pub content: String,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Encoding {
    Utf8,
    Base64,
}

// ---------------------------------------------------------------------------------------------
// Release records

/// The format of the release record, `published/applet-<id>.release.json`. Versioned on its own,
/// outside `compat`.
pub const RELEASE_FORMAT: u32 = 1;

/// Written by `hacklet applet publish` beside the bundle, and uploaded by CI with a `source`
/// block. The same fields as `ReleaseRecord` in `hacklet/contracts`.
///
/// Unknown fields are ignored, here and in the nested blocks, so a newer `hacklet applet` can add
/// fields without hiding its releases from older phones; `releaseFormat` marks a breaking change.
/// The CLI's `validateReleaseRecord` stays strict.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReleaseRecord {
    pub release_format: u32,
    pub applet_id: String,
    pub name: String,
    pub version: String,
    pub bundle: ReleaseBundle,
    /// An exact copy of the bundle's `compat` block, kept unparsed so any format can be evaluated.
    pub compat: Map<String, Value>,
    pub origins: Vec<String>,
    pub capabilities: ReleaseCapabilities,
    pub toolchain: ReleaseToolchain,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub home: Option<ReleaseHome>,
    pub built_at: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub source: Option<ReleaseSource>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReleaseBundle {
    pub file: String,
    pub sha256: String,
    pub size: u64,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReleaseCapabilities {
    pub storage: bool,
    pub services: Vec<String>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReleaseToolchain {
    /// Only in records made before the tools were published to npm, under the key the app had
    /// before it was renamed. Published records cannot change, so it is read and never written.
    #[serde(rename = "genesisCommit", default, skip_serializing)]
    pub legacy_commit: Option<String>,
    pub node: String,
    pub tools: String,
    pub sdk: String,
}

/// Where the applet is published, from the git remote. `path` is `.` for a single-applet repository.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReleaseHome {
    pub full_name: String,
    pub path: String,
}

/// Added by CI to the uploaded copy. The host compares it with what it asked GitHub or GitLab
/// for. `provider` is absent in records made for GitHub before GitLab was supported; an absent
/// provider matches either, and a GitLab release must also match the project's full path.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReleaseSource {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub provider: Option<Provider>,
    pub repository: ReleaseRepository,
    pub path: String,
    pub commit: String,
    pub tag: String,
    pub workflow_run: String,
}

/// GitHub's repository id and `owner/name`, or GitLab's project id and `path_with_namespace`.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReleaseRepository {
    pub id: u64,
    pub full_name: String,
}

// ---------------------------------------------------------------------------------------------
// Limits and errors

/// Sent to every document in `bound`. The same fields as `Limits` in `hacklet/contracts`.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Limits {
    pub rpc_deadline_ms: u64,
    pub message_max_bytes: usize,
    pub page_max_bytes: usize,
    pub patch_max_bytes: usize,
    pub patch_records_max: usize,
    pub stored_document_max_bytes: usize,
    pub pending_requests_max: usize,
    pub document_ready_ms: u64,
    pub navigation_join_ms: u64,
    pub publish_quiet_ms: u64,
    pub publish_max_delay_ms: u64,
    pub action_timeout_ms: u64,
    pub back_answer_ms: u64,
    pub history_entries_max: usize,
    /// Open watches per context document. The page agent enforces it, not the host.
    pub watches_max: usize,
    /// The shell can send real input to a hidden context (`page.input`).
    #[serde(default)]
    pub trusted_input: bool,
    /// The foreground can pick files, save, share, open links in apps and turn on notifications
    /// after a tap, and attach picked files to a page (`attachFiles`).
    #[serde(default)]
    pub user_actions: bool,
    /// The foreground can let a hidden page use one website feature once (`context.grant`).
    #[serde(default)]
    pub grants: bool,
    /// The host rests covered contexts and takes `context.hold`. Absent in an older Moksha.
    #[serde(default)]
    pub activity: bool,
    /// Input page calls one context takes at once before the host answers `RATE_LIMITED`.
    #[serde(default = "default_input_burst")]
    pub input_burst: u32,
    /// Milliseconds for one input call of the burst to come back.
    #[serde(default = "default_input_refill_ms")]
    pub input_refill_ms: u32,
    /// The user turned this applet's debug log on: documents send their events with `debug.log`.
    #[serde(default)]
    pub debug_log: bool,
    /// The shell routes a `context.navigate` with `sameDocument` inside the page. Absent in an older Moksha.
    #[serde(default)]
    pub in_page_navigation: bool,
    /// The host may discard idle covered context pages and takes `context.active`. It discards only
    /// for a foreground whose hello declared `client.discard`. Absent in an older Moksha.
    #[serde(default)]
    pub discard: bool,
    #[serde(default)]
    pub secrets: bool,
    #[serde(default)]
    pub outbound: bool,
    #[serde(default)]
    pub media_save: bool,
    #[serde(default)]
    pub file_transfer: bool,
    #[serde(default)]
    pub clipboard: bool,
    #[serde(default)]
    pub context_restart: bool,
    #[serde(default)]
    pub haptics: bool,
    #[serde(default)]
    pub bars: bool,
    #[serde(default)]
    pub browser: bool,
}

fn default_input_burst() -> u32 {
    20
}

fn default_input_refill_ms() -> u32 {
    1_000
}

// Enable each capability only after its device check passes.
const SECRETS_VERIFIED: bool = true;
const OUTBOUND_VERIFIED: bool = false;
const MEDIA_SAVE_VERIFIED: bool = true;
const FILE_TRANSFER_VERIFIED: bool = true;
const CLIPBOARD_VERIFIED: bool = false;
const HAPTICS_VERIFIED: bool = false;
// Android 17 with WebView: a responsive page reloaded, a blocked covered page
// recovered and a second retry within 30 seconds was refused.
const CONTEXT_RESTART_VERIFIED: bool = true;
// Android 17 with gesture navigation: both bar colors and icon contrast
// matched the requested pairs in all four shell themes.
const BARS_VERIFIED: bool = true;
// Android 11 developer build, 2026-12-15: a tap opened a Chrome Custom
// Tab without a resolved default, and Back returned to the source screen.
const BROWSER_VERIFIED: bool = true;

impl Default for Limits {
    fn default() -> Self {
        Self {
            rpc_deadline_ms: 15_000,
            message_max_bytes: MESSAGE_MAX_BYTES,
            page_max_bytes: 196_608,
            patch_max_bytes: 65_536,
            patch_records_max: 200,
            stored_document_max_bytes: 32_768,
            pending_requests_max: 32,
            document_ready_ms: 15_000,
            navigation_join_ms: 1_000,
            publish_quiet_ms: 150,
            publish_max_delay_ms: 1_000,
            action_timeout_ms: 15_000,
            back_answer_ms: 300,
            history_entries_max: 16,
            watches_max: 32,
            trusted_input: true,
            user_actions: true,
            grants: true,
            activity: true,
            input_burst: default_input_burst(),
            input_refill_ms: default_input_refill_ms(),
            debug_log: false,
            in_page_navigation: true,
            discard: true,
            secrets: SECRETS_VERIFIED,
            outbound: OUTBOUND_VERIFIED,
            media_save: MEDIA_SAVE_VERIFIED,
            file_transfer: FILE_TRANSFER_VERIFIED,
            clipboard: CLIPBOARD_VERIFIED,
            context_restart: CONTEXT_RESTART_VERIFIED,
            haptics: HAPTICS_VERIFIED,
            bars: BARS_VERIFIED,
            browser: BROWSER_VERIFIED,
        }
    }
}

/// The same names as `ERROR_CODES` in `hacklet/contracts`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ErrorCode {
    Retired,
    Conflict,
    NotFound,
    DocumentTooLarge,
    StorageFailure,
    OriginNotDeclared,
    MessageTooLarge,
    PageTooLarge,
    PatchTooLarge,
    Deadline,
    InvalidSteps,
    ServiceUnreachable,
    ServiceFailure,
    AuthenticationFailed,
    CertificateFailed,
    ConfigurationRequired,
    NotReady,
    UnknownMethod,
    InvalidArgument,
    QuotaExceeded,
    ProtocolMismatch,
    AppletIncompatible,
    EnvelopeInvalid,
    ContextReplaced,
    TargetNotFound,
    PreconditionFailed,
    AsyncRead,
    AuthRequired,
    Rejected,
    NotActionable,
    AmbiguousTarget,
    ProtectedField,
    InputUnavailable,
    UnknownOperation,
    UserActionRequired,
    FileUnavailable,
    RateLimited,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
pub struct ErrorBody {
    pub code: ErrorCode,
    pub message: String,
    /// What a failed page call got to before it failed: `dispatched`, `navigating`, `completedSteps`, `reason`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub details: Option<Value>,
}

impl ErrorBody {
    pub fn new(code: ErrorCode, message: impl Into<String>) -> Self {
        Self { code, message: message.into(), details: None }
    }

    pub fn with_details(mut self, details: Value) -> Self {
        self.details = Some(details);
        self
    }
}

// ---------------------------------------------------------------------------------------------
// Document protocol (`compat::PROTOCOL`)

/// What a document's client understands, from its hello.
#[derive(Clone, Debug, Default, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HelloClient {
    /// It follows `context.discarded`, so the host may discard its idle contexts' pages.
    #[serde(default)]
    pub discard: bool,
}

/// Document to host.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(tag = "type", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum DocumentMessage {
    /// Documents from before the protocol version send no `protocol`; they read as 0.
    Hello {
        #[serde(default)]
        protocol: u32,
        url: String,
        /// What the client understands; absent in an older SDK.
        #[serde(default)]
        client: HelloClient,
    },
    Request {
        #[serde(default)]
        document_id: Option<String>,
        request_id: u64,
        method: String,
        #[serde(default)]
        params: Value,
    },
}

/// `state` of a page call the context reports with `page.progress`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum CallState {
    Dispatched,
    Navigating,
}

/// What a `page.emit` carries: a whole value, a change to the last one, or the stream's status.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum EmitKind {
    Snapshot,
    Patch,
    Status,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct OutboundRequest {
    pub id: String,
    pub account: String,
    pub method: String,
    pub path: String,
    pub body: Option<String>,
    pub content_type: Option<String>,
    pub accept: Option<String>,
}

/// A request's method and parameters, decoded from `method` and `params` of `DocumentMessage::Request`.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(tag = "method", content = "params", rename_all_fields = "camelCase")]
pub enum Call {
    #[serde(rename = "shell.setBars")]
    SetBars { status: String, navigation: String, dark_icons: bool },
    #[serde(rename = "haptics.tick")]
    HapticsTick { kind: String },
    #[serde(rename = "media.save")]
    MediaSave { url: String, kind: String, name: String },
    #[serde(rename = "media.cancel")]
    MediaCancel { save_id: u64 },
    #[serde(rename = "files.begin")]
    FilesBegin { name: String, mime: String, size: usize },
    #[serde(rename = "files.chunk")]
    FilesChunk { transfer_id: u64, seq: usize, data: String },
    #[serde(rename = "files.cancel")]
    FilesCancel { transfer_id: u64 },
    #[serde(rename = "files.save")]
    FilesSave { transfer_id: u64 },
    #[serde(rename = "files.share")]
    FilesShare { transfer_id: u64 },
    #[serde(rename = "browser.open")]
    BrowserOpen { url: String },
    #[serde(rename = "outbound.confirmOrigin")]
    ConfirmOrigin { id: String, account: String, origin: String },
    #[serde(rename = "outbound.request")]
    OutboundRequest(OutboundRequest),
    #[serde(rename = "outbound.cancel")]
    OutboundCancel { request_id: u64 },
    #[serde(rename = "secrets.set")]
    SecretsSet { name: String, account: String, outbound: String, origin: Option<String> },
    #[serde(rename = "secrets.has")]
    SecretsHas { name: String, account: String, outbound: String },
    #[serde(rename = "secrets.delete")]
    SecretsDelete { name: String, account: String, outbound: String },
    #[serde(rename = "ui.ready")]
    UiReady {},
    #[serde(rename = "storage.get")]
    StorageGet { collection: String, key: String },
    #[serde(rename = "storage.list")]
    StorageList {
        collection: String,
        #[serde(default)]
        after_key: Option<String>,
        #[serde(default)]
        limit: Option<usize>,
    },
    #[serde(rename = "storage.commit")]
    StorageCommit(StorageBatch),
    #[serde(rename = "action.record")]
    ActionRecord(ActionRecord),
    #[serde(rename = "services.request")]
    ServicesRequest {
        service_id: String,
        path: String,
        method: String,
        #[serde(default)]
        body: Option<Value>,
    },
    #[serde(rename = "notifications.post")]
    NotificationsPost {
        id: String,
        title: String,
        #[serde(default)]
        body: Option<String>,
        #[serde(default)]
        url: Option<String>,
    },
    #[serde(rename = "context.navigate")]
    ContextNavigate {
        id: String,
        url: String,
        #[serde(default)]
        mode: NavigateMode,
        /// The applet asks the page to route inside its document. The shell falls back to a load.
        #[serde(default)]
        same_document: bool,
        /// Whether the page shows its own link to `url`. Optional; an older Moksha ignores it.
        #[serde(default)]
        link_hint: Option<LinkHint>,
    },
    /// Goes back `steps` entries (1 when absent).
    #[serde(rename = "context.back")]
    ContextBack {
        id: String,
        #[serde(default)]
        steps: Option<u32>,
    },
    #[serde(rename = "context.forward")]
    ContextForward { id: String },
    #[serde(rename = "context.reload")]
    ContextReload { id: String },
    #[serde(rename = "context.restart")]
    ContextRestart { context: String },
    #[serde(rename = "context.reveal")]
    ContextReveal { id: String },
    #[serde(rename = "context.cover")]
    ContextCover {},
    /// The foreground's coordinator state, handed back in `bound.session` after background retirement.
    #[serde(rename = "session.save")]
    SessionSave { version: u32, state: Value },
    #[serde(rename = "back.handled")]
    BackHandled { handled: bool },
    /// Leaves the applet after a Back the foreground handled by asking first, once the user confirms.
    #[serde(rename = "back.leave")]
    BackLeave {},
    /// Asks the bound document of `context` to run one page operation. The host never reads `op` or `args`.
    #[serde(rename = "page.call")]
    PageCall {
        context: String,
        generation: u64,
        op: String,
        #[serde(default)]
        args: Value,
        #[serde(default)]
        timeout_ms: Option<u64>,
    },
    /// Subscribes the asking foreground to watch `id` in `context`. The host opens the watch
    /// (`watch.open`) in every document of the context that binds while the subscription lasts,
    /// and reports an open that failed as a `status` emit with `status: "error"`. Answers `{}` at
    /// once; the same `id` with another `spec` or `when` answers `CONFLICT`. A subscription ends
    /// with `watch.unsubscribe`, a new foreground document or the applet's retirement.
    #[serde(rename = "watch.subscribe")]
    WatchSubscribe {
        #[serde(default)]
        windowed: bool,
        #[serde(default)]
        ordered: bool,
        context: String,
        id: String,
        spec: Value,
        #[serde(default)]
        when: Option<Value>,
        /// The host also keeps the watch's last value on the phone, for the next start of the applet.
        #[serde(default)]
        persist: bool,
    },
    /// Reads the interval [start, end) at an exact applied watch position.
    #[serde(rename = "watch.range")]
    WatchRange { context: String, id: String, incarnation: u64, generation: u64, turn: u64, seq: u64, start: usize, end: usize, #[serde(default)] offset: usize },
    #[serde(rename = "watch.ack")]
    WatchAck { context: String, id: String, incarnation: u64, generation: u64, turn: u64, seq: u64 },
    #[serde(rename = "watch.unsubscribe")]
    WatchUnsubscribe { context: String, id: String },
    /// Forgets the watch values the host kept for the applet, in memory and on the phone: those of
    /// `context`, or of every context when it is absent. Answers `{}`.
    #[serde(rename = "store.forget")]
    StoreForget {
        #[serde(default)]
        context: Option<String>,
    },
    /// Cancels one call of the asking document in `context`, or all of them when `call_id` is absent.
    #[serde(rename = "page.cancel")]
    PageCancel {
        context: String,
        #[serde(default)]
        call_id: Option<String>,
    },
    /// The context's answer to a `call`; ends the call.
    #[serde(rename = "page.result")]
    PageResult {
        call_id: String,
        ok: bool,
        #[serde(default)]
        value: Option<Value>,
        #[serde(default)]
        error: Option<ErrorBody>,
    },
    /// How far a running call got.
    #[serde(rename = "page.progress")]
    PageProgress {
        call_id: String,
        state: CallState,
        #[serde(default)]
        completed_steps: Option<u64>,
    },
    /// One message of a watch stream, forwarded to the foreground. The host checks only its size.
    #[serde(rename = "page.emit")]
    PageEmit { #[serde(default)] incarnation: Option<u64>, stream: String, kind: EmitKind, seq: u64, view: Value, url: String, data: Value },
    /// Real input for an open call of the asking context document: the host has the shell dispatch
    /// `events` to that document's view and answers once the shell has.
    #[serde(rename = "page.input")]
    PageInput { call_id: String, events: Vec<InputEvent> },
    /// Opens Android's file picker after a tap; answers `{files: [{id, name, type, size}]}`.
    #[serde(rename = "files.pick")]
    FilesPick {
        #[serde(default)]
        accept: Vec<String>,
        #[serde(default)]
        multiple: bool,
    },
    /// Lets go of picked files.
    #[serde(rename = "files.release")]
    FilesRelease { ids: Vec<String> },
    /// Saves `url` to Downloads with the cookies of `context`, after a tap.
    #[serde(rename = "downloads.save")]
    DownloadsSave {
        context: String,
        url: String,
        #[serde(default)]
        filename: Option<String>,
    },
    /// Opens Android's share sheet after a tap.
    #[serde(rename = "share.open")]
    ShareOpen {
        #[serde(default)]
        title: Option<String>,
        #[serde(default)]
        text: Option<String>,
        #[serde(default)]
        url: Option<String>,
    },
    /// Opens `url` in another app after a tap.
    #[serde(rename = "links.openExternal")]
    LinksOpenExternal { url: String },
    /// Turns the applet's notifications on after a tap.
    #[serde(rename = "notifications.enable")]
    NotificationsEnable {},
    /// Lets hidden context `id` use one website feature once, after a tap. Answers
    /// `{granted: true, expiresInMs}`; a revealed context needs no grant and gets `0`.
    #[serde(rename = "context.grant")]
    ContextGrant { id: String, grant: GrantKind },
    /// Allow a covered reader to rest when its load and interaction tails end.
    #[serde(rename = "context.idle")]
    ContextIdle { id: String, enabled: bool },
    /// Keeps the context running or awake until released.
    #[serde(rename = "context.hold")]
    ContextHold { id: String, level: Option<ActivityLevel> },
    /// The context the applet shows now, or None. The host never discards it, and restores it when
    /// it was discarded.
    #[serde(rename = "context.active")]
    ContextActive { id: Option<String> },
    /// Has the shell post picked files to the asking context document, for an open call. Answers
    /// `{count}` once the bytes were posted.
    #[serde(rename = "page.files")]
    PageFiles { call_id: String, ids: Vec<String> },
    /// The website's own `navigator.share` on a revealed context: opens Android's share sheet
    /// when `active` (the page's `navigator.userActivation.isActive`). Answers `{shown: true}`.
    #[serde(rename = "page.share")]
    PageShare {
        #[serde(default)]
        title: Option<String>,
        #[serde(default)]
        text: Option<String>,
        #[serde(default)]
        url: Option<String>,
        #[serde(default)]
        active: bool,
    },
    /// Events for the applet's debug log, from the foreground or a context document. Answers `{}`
    /// at once, also when the log is off.
    #[serde(rename = "debug.log")]
    DebugLog { entries: Vec<LogEntry> },
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum DocumentRole {
    Foreground,
    Context,
}

#[derive(Clone, Debug, Default, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", default)]
pub struct HostFeatures {
    pub ordered_watches: bool,
    pub watch_ranges: bool,
    pub idle_rest: bool,
    pub action_journal: bool,
}

/// Host to document. Every message names the document it is for; a document ignores others.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(tag = "type", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum HostMessage {
    Bound {
        #[serde(default)]
        features: HostFeatures,
        protocol: u32,
        compat: HostCompat,
        document_id: String,
        applet_id: String,
        revision: u64,
        context_id: Option<String>,
        role: DocumentRole,
        generation: u64,
        manifest: Box<Manifest>,
        limits: Limits,
        session: Option<Value>,
    },
    Response {
        document_id: String,
        request_id: u64,
        #[serde(skip_serializing_if = "Option::is_none")]
        result: Option<Value>,
        #[serde(skip_serializing_if = "Option::is_none")]
        error: Option<ErrorBody>,
    },
    Event { document_id: String, name: String, data: Value },
    /// The answer to a `hello` the host does not bind, such as one with another protocol. The document stops.
    Refused { error: ErrorBody },
}

// ---------------------------------------------------------------------------------------------
// Storage

#[derive(Clone, Debug, PartialEq, Eq, Hash, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct StorageKey {
    pub collection: String,
    pub key: String,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct StorageCheck {
    pub collection: String,
    pub key: String,
    /// `null` requires the document to be absent.
    pub expected_revision: Option<u64>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct StoragePut {
    pub collection: String,
    pub key: String,
    pub value: Value,
}

#[derive(Clone, Debug, Default, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct StorageBatch {
    #[serde(default)]
    pub checks: Vec<StorageCheck>,
    #[serde(default)]
    pub puts: Vec<StoragePut>,
    #[serde(default)]
    pub deletes: Vec<StorageKey>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct StorageList {
    pub collection: String,
    pub after_key: Option<String>,
    pub limit: usize,
}

/// A user decision. Never accepts page credentials, message bodies or executable steps.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ActionRecord {
    pub scope: String,
    pub key: String,
    pub submission: String,
    pub sequence: u64,
    pub desired: bool,
    pub transition: ActionTransition,
}

#[derive(Clone, Copy, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum ActionTransition { Begin, Confirm, Reject, Unknown, Consume, Lookup }

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(tag = "op", content = "args", rename_all = "camelCase")]
pub enum StorageOperation {
    Action { lease: String, record: ActionRecord },
    Get(StorageKey),
    List(StorageList),
    Commit(StorageBatch),
    /// Deletes the applet's documents and namespace. Sent by the host only, never by a document.
    DeleteApplet,
}

/// Host to storage worker.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct StorageJob {
    pub job_id: u64,
    pub applet_id: String,
    pub operation: StorageOperation,
}

/// Storage worker to host, through `ShellEvent::StorageCompleted`.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct StorageCompletion {
    pub job_id: u64,
    pub applet_id: String,
    pub result: Option<Value>,
    pub error: Option<ErrorBody>,
    pub changed: Vec<StorageKey>,
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn repository_events_without_credentials_still_parse() {
        let event: ShellEvent = serde_json::from_value(json!({ "type": "addFromRepository", "input": "a/b" })).expect("event");
        assert!(matches!(event, ShellEvent::AddFromRepository { credentials: Credentials { github: false, gitlab: false }, .. }));
        let event: ShellEvent =
            serde_json::from_value(json!({ "type": "checkUpdates", "appletId": null, "manual": true, "credentials": { "gitlab": true } }))
                .expect("event");
        let ShellEvent::CheckUpdates { credentials, .. } = event else { panic!("not a check") };
        assert!(credentials.has(Provider::Gitlab) && !credentials.has(Provider::Github));
    }

    #[test]
    fn fetch_names_its_credential_and_accept_header() {
        let command = ShellCommand::Fetch {
            request_id: "r".into(),
            url: "https://api.github.com/repos/a/b/releases/assets/1".into(),
            max_bytes: 1,
            etag: None,
            to_file: None,
            hosts: Vec::new(),
            accept: Some("application/octet-stream".into()),
            credential: Some(Provider::Github),
        };
        let value = serde_json::to_value(&command).expect("command");
        assert_eq!(value["accept"], "application/octet-stream");
        assert_eq!(value["credential"], "github");
    }
}
