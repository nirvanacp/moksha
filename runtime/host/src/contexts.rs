//! State of the live applets' contexts: navigation, reveal, page calls and the Back slot.
use crate::{dialogs::OpenDialog, files::FileHandles};
use moksha_contracts::ActivityLevel;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::collections::{BTreeMap, HashMap};

pub struct BackSlot {
    pub document_id: String,
    pub deadline_ms: u64,
}

/// One context WebView, as the shell last reported it.
pub struct ContextView {
    /// The last committed URL (`ContextNavigated`), or the start URL before the first commit.
    pub url: String,
    pub index: i32,
    pub size: i32,
    pub can_go_back: bool,
    pub can_go_forward: bool,
    /// Set by `DocumentStarted` and cleared when that document says hello: a document committed
    /// and has not bound yet.
    pub navigating_since: Option<u64>,
    /// The level last sent to the shell for this context. `None` before its view exists.
    pub level: Option<ActivityLevel>,
    /// The context stays awake until this time: the tail after a load, a call or a cover.
    pub awake_until_ms: u64,
    /// A restart request belongs to this context and the foreground operation that asked for it.
    pub restart_probe: Option<u64>,
    pub restart_after_ms: u64,
    pub rest_after_ms: Option<u64>,
    /// A load the host asked for may still commit until this time; 0 when none is under way.
    pub loading_until_ms: u64,
    /// The tail the context gets once what keeps it busy now ends; 0 while nothing does.
    pub busy_tail_ms: u64,
    /// The foreground's hold, and when an awake hold drops to running.
    pub hold: Option<(ActivityLevel, u64)>,
    /// When the current awake hold was first taken (`mono_ms`); a renewal keeps it.
    pub awake_held_since_ms: u64,
    /// A page a hold alone woke from rest reads its open watches again at this time (`mono_ms`),
    /// unless a load or a navigation starts first; 0 when none is due.
    pub resync_at_ms: u64,
    /// The `view` of the page's last watch message, for the messages the host sends in its name.
    pub last_view: Option<Value>,
    /// The host discarded the view to free memory; `level` is None. Cleared by `start_context`,
    /// which restores the view.
    pub discarded: bool,
    /// The manifest starts the context lazily: only a use of it starts it, never its turn.
    pub lazy: bool,
    /// When the user last saw the page (`mono_ms`): when the foreground last named it the page it
    /// shows, or stopped doing so, or the page was last revealed or covered. None while never shown.
    pub shown_ms: Option<u64>,
    /// The current document sent its first data to an open watch: its load is over, and an open
    /// watch keeps it running instead of resting. Cleared when another document starts.
    pub has_data: bool,
    /// When something last needed the started page (`mono_ms`): a call, a load, a dialog, a hold,
    /// the reveal or the foreground showing it. A lazy context unused this long is released.
    pub used_ms: u64,
}

impl ContextView {
    pub const RESTART_INTERVAL_MS: u64 = 30_000;

    /// Whether the shell has this context's view. The others start once the first one's page commits.
    pub fn started(&self) -> bool {
        self.level.is_some()
    }

    /// The context waits for its turn to start: it has no view, and was not discarded.
    pub fn waiting(&self) -> bool {
        !self.started() && !self.discarded
    }

    /// The context starts when its turn comes: it waits and is not lazy.
    pub fn due(&self) -> bool {
        self.waiting() && !self.lazy
    }
}

impl ContextView {
    /// A context at `url` whose view does not exist yet.
    pub fn at(url: String) -> Self {
        Self {
            url,
            index: 0,
            size: 0,
            can_go_back: false,
            can_go_forward: false,
            navigating_since: None,
            level: None,
            awake_until_ms: 0,
            restart_probe: None,
            restart_after_ms: 0,
            rest_after_ms: None,
            loading_until_ms: 0,
            busy_tail_ms: 0,
            hold: None,
            awake_held_since_ms: 0,
            resync_at_ms: 0,
            last_view: None,
            discarded: false,
            lazy: false,
            shown_ms: None,
            has_data: false,
            used_ms: 0,
        }
    }
}

/// A page operation the foreground asked a context document to run (`page.call`). The foreground's
/// request stays open until the context answers with `page.result` or the host fails the call.
pub struct CallHandle {
    pub trace: Option<crate::debug_log::Trace>,
    pub receipt: Option<String>,
    pub foreground_document: String,
    pub request_id: u64,
    pub context_id: String,
    pub context_document: String,
    /// The context reported `dispatched`: input left the page agent.
    pub dispatched: bool,
    /// The context reported `navigating`: the input started a navigation.
    pub navigating: bool,
    pub completed_steps: Option<u64>,
    pub deadline_ms: u64,
    /// The operation is in `PACED_OPS`, so its trusted input may tap, press keys and type.
    pub paced: bool,
    /// The `page.input` requests this call has made.
    pub inputs: u32,
    /// The operation's name and when the call began (`mono_ms`), for the debug log.
    pub op: String,
    pub started_ms: u64,
    /// Set on a call the host made for a watch subscription: its result goes to no document.
    pub watch: Option<WatchCall>,
}

/// The subscription a host-made watch call belongs to.
#[derive(Clone)]
pub struct WatchCall {
    pub id: String,
    pub serial: u64,
}

/// The foreground's subscription to one watch of a context.
pub struct Subscription {
    pub window: Option<crate::projection::Window>,
    pub cursor: crate::projection::Cursor,
    /// The foreground acknowledges the committed generation and sequence. Any
    /// further events collapse to one request for a fresh snapshot.
    pub delivery: crate::projection::Delivery,
    /// Generation, view, sequence and operation awaiting foreground credit.
    pub credit: Option<(u64, u64, u64, u64)>,
    pub ordered: bool,
    pub epoch: u64,
    pub spec: Value,
    pub when: Option<Value>,
    /// Tells this subscription from an earlier one with the same id.
    pub serial: u64,
    /// The context document the host sent `watch.open` to, until that open fails.
    pub open_in: Option<String>,
    /// The store's fingerprint of `spec`, so a value read with another specification is not served.
    pub fingerprint: u64,
    /// Data from the page reached the foreground, so a kept value would be older. A snapshot that
    /// read nothing does not count.
    pub live: bool,
    /// The store also writes the watch's values to the phone.
    pub persist: bool,
}

impl CallHandle {
    /// The `details` of an error that ends this call early.
    pub fn details(&self) -> Value {
        let mut details = json!({ "dispatched": self.dispatched, "navigating": self.navigating });
        if let Some(steps) = self.completed_steps {
            details["completedSteps"] = json!(steps);
        }
        details
    }
}

pub struct Session {
    pub renderer_losses: Vec<u64>,
    pub applet_id: String,
    pub revision: u64,
    /// The foreground view is visible; set by `ui.ready`.
    pub foreground_shown: bool,
    /// The context whose WebView is revealed above the foreground.
    pub revealed: Option<String>,
    pub back: Option<BackSlot>,
    /// The context a Back stepped back in, until it moves or the shell reports it did not.
    pub back_history: Option<String>,
    pub contexts: BTreeMap<String, ContextView>,
    /// Open page calls by call id.
    // A committed grant follows the foreground document until its first effect.
    pub pending_grants: HashMap<u64, String>,
    pub grants: HashMap<String, String>,
    pub calls: HashMap<String, CallHandle>,
    /// Each hidden context's open JavaScript dialog, by context id. Its page calls' deadlines wait.
    pub dialogs: BTreeMap<String, OpenDialog>,
    /// The files the applet picked, and the shell round trips about them.
    pub files: FileHandles,
    next_call: u64,
    /// The applet was recreated after being retired in the background.
    pub restored: bool,
    /// The foreground's last `session.save` (`{version, state}`), handed back in `bound` when restored.
    pub saved: Option<Value>,
    /// The context an opened link loaded in; the foreground shows it once it binds.
    pub open_context: Option<String>,
    /// When the applet's window suspended, in wall-clock milliseconds (`now_ms`), so time the
    /// phone sleeps counts; None while it is resumed.
    pub suspended_at_ms: Option<u64>,
    /// Whether this suspension's `applet.kept` debug log line is written.
    pub kept_logged: bool,
    /// `TRIM_MEMORY_COMPLETE` arrived during this suspension while the applet was the last used:
    /// it retires once suspended for `TRIM_COMPLETE_RETIRE_MS`, hold or not.
    pub trim_retire: bool,
    /// Each context's input budget, by context id, created on its first input call.
    pub input_budgets: HashMap<String, InputBudget>,
    /// The turn of the contexts that wait to start, one at a time; None once none waits.
    pub eager: Option<EagerTurn>,
    /// The revision's page script, read once when the applet starts; every context view gets it.
    /// An install retires the session, so it never outlives its revision.
    pub page_script: String,
    /// The current foreground's watch subscriptions, by context id and watch id.
    pub subscriptions: BTreeMap<(String, String), Subscription>,
    pub next_subscription: u64,
    /// Watch messages held for the foreground while the applet is suspended, by context id and
    /// watch id; delivered before anything else reaches it.
    pub held: BTreeMap<(String, String), HeldEmits>,
    /// The context the foreground shows now (`context.active`); it is never discarded.
    pub active: Option<String>,
    /// The context the foreground showed before `active`: the tab the user left last. It is not
    /// discarded while the applet is in front.
    pub left: Option<String>,
    /// The current foreground's hello declared `client.discard`: it follows `context.discarded`.
    pub discard: bool,
}

/// One watch's messages held for a suspended applet's foreground. A snapshot replaces what came
/// before it; a patch is dropped and the watch resyncs when the messages go out.
#[derive(Debug, Default)]
pub struct HeldEmits {
    /// `page.emit` events in order: at most one snapshot, then statuses.
    pub payloads: Vec<String>,
    /// A message was dropped, so the page sends a fresh snapshot once these are delivered.
    pub resync: bool,
}

/// Page operations that act on the website, so they spend the context's input budget. Reads,
/// watches, waits, scrolling, focus and hover do not.
pub const PACED_OPS: [&str; 11] = ["click", "longPress", "fill", "type", "press", "select", "check", "submit", "attachFiles", "run", "invoke"];
/// `page.input` requests one page call may make. Each trusted step sends one, so this is also the
/// most trusted steps one `run` or command can hold.
pub const CALL_INPUTS_MAX: u32 = 64;

/// A token bucket: `burst` input calls at once, then one more every `refill_ms`.
#[derive(Debug)]
pub struct InputBudget {
    tokens: u32,
    /// When the next token started to come back; moves to `now` while the bucket is full.
    since_ms: u64,
}

impl InputBudget {
    pub fn full(burst: u32, now: u64) -> Self {
        Self { tokens: burst, since_ms: now }
    }

    /// Takes one token, or answers how many milliseconds until one is back.
    pub fn take(&mut self, now: u64, burst: u32, refill_ms: u64) -> Result<(), u64> {
        if refill_ms == 0 {
            return Ok(());
        }
        let gained = now.saturating_sub(self.since_ms) / refill_ms;
        self.tokens = (u64::from(self.tokens) + gained).min(u64::from(burst)) as u32;
        self.since_ms = if self.tokens == burst { now } else { self.since_ms + gained * refill_ms };
        if self.tokens == 0 {
            return Err(refill_ms - now.saturating_sub(self.since_ms));
        }
        self.tokens -= 1;
        Ok(())
    }
}

/// Why the next waiting context starts.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum EagerReason {
    /// The first context's open watch sent rows, or a single value while it sent no list
    /// (`watch_turn`).
    Live,
    /// The first context's awake hold was released.
    Hold,
    /// The first context has no open watch and committed `EAGER_AFTER_COMMIT_MS` ago, or the
    /// context with the turn never committed within `documentReadyMs`.
    Fallback,
    /// `EAGER_CAP_MS` passed since the first context committed.
    Cap,
    /// The context started before it committed.
    Commit,
}

impl EagerReason {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Live => "live",
            Self::Hold => "hold",
            Self::Fallback => "fallback",
            Self::Cap => "cap",
            Self::Commit => "commit",
        }
    }
}

/// The context whose page has its turn before the next waiting context starts, and when that
/// one starts at the latest.
pub struct EagerTurn {
    pub context: String,
    /// The first context the applet started: its first live value or the release of its awake
    /// hold ends the turn. A context started in its turn ends it when it commits.
    pub lead: bool,
    /// When the next one starts at the latest (`mono_ms`), and why.
    pub at_ms: u64,
    pub reason: EagerReason,
    /// When the context's page first committed.
    pub committed_ms: Option<u64>,
    /// The first context sent a snapshot with an `order` field: a single value no longer ends
    /// the turn, only rows do (`watch_turn`).
    pub listed: bool,
}

/// What one watch message of the first context says about its eager turn (`watch_turn`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TurnValue {
    /// A patch that upserts a record, or a snapshot whose `order` lists one.
    Rows,
    /// A snapshot whose `order` is empty.
    NoRows,
    /// A snapshot of a single value that is neither null nor false.
    Value,
    /// Anything else: a null or false value, a patch without records, a status.
    Nothing,
}

impl Session {
    pub fn new(applet_id: String, revision: u64, restored: bool) -> Self {
        Self {
            applet_id,
            revision,
            foreground_shown: false,
            revealed: None,
            back: None,
            back_history: None,
            contexts: BTreeMap::new(),
            pending_grants: HashMap::new(),
            grants: HashMap::new(),
            calls: HashMap::new(),
            dialogs: BTreeMap::new(),
            files: FileHandles::default(),
            next_call: 0,
            restored,
            saved: None,
            open_context: None,
            suspended_at_ms: None,
            kept_logged: false,
            trim_retire: false,
            input_budgets: HashMap::new(),
            eager: None,
            page_script: String::new(),
            subscriptions: BTreeMap::new(),
            renderer_losses: Vec::new(),
            next_subscription: 0,
            held: BTreeMap::new(),
            active: None,
            left: None,
            discard: false,
        }
    }

    /// The foreground shows `id` now (`context.active`). The page it showed before becomes the
    /// one the user left last; both count as shown now.
    pub fn set_active(&mut self, id: Option<String>, now: u64) {
        let previous = std::mem::replace(&mut self.active, id);
        if previous.is_some() && previous != self.active {
            self.left = previous.clone();
        }
        for shown in [previous, self.active.clone()].into_iter().flatten() {
            self.mark_shown(&shown, now);
        }
    }

    /// The user saw the context's page at `now`.
    pub fn mark_shown(&mut self, id: &str, now: u64) {
        if let Some(context) = self.contexts.get_mut(id) {
            context.shown_ms = Some(now);
        }
    }

    pub fn begin_call(&mut self, handle: CallHandle) -> String {
        self.next_call += 1;
        let call_id = format!("c{}", self.next_call);
        self.calls.insert(call_id.clone(), handle);
        call_id
    }

    /// Removes and returns the calls matching `predicate`.
    pub fn take_calls(&mut self, predicate: impl Fn(&CallHandle) -> bool) -> Vec<(String, CallHandle)> {
        let ids: Vec<String> = self.calls.iter().filter(|(_, c)| predicate(c)).map(|(id, _)| id.clone()).collect();
        ids.into_iter().filter_map(|id| self.calls.remove(&id).map(|c| (id, c))).collect()
    }
}

/// Where an applet was when the host retired it without the user closing its window: its
/// window recreates it there when it resumes. Saved as `applets/<id>/resume.json`, so a Recents
/// card restores the applet after the process ended.
#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Resume {
    /// Each context's last committed URL. Recreation loads them, never replaying a POST.
    pub urls: BTreeMap<String, String>,
    pub saved: Option<Value>,
}

/// Process-level state.
#[derive(Default)]
pub struct Contexts {
    /// The live applets, by applet id: at most `LIVE_APPLETS_MAX`.
    pub sessions: BTreeMap<String, Session>,
    /// Resume targets of retired applets, by applet id.
    pub resumes: HashMap<String, Resume>,
    /// The `(context, url)` a starting applet window opens with, by applet id; None opens the
    /// applet where it was.
    pub pending_open: HashMap<String, Option<(String, String)>>,
    /// The applet window that is resumed, if any.
    pub resumed_window: Option<String>,
}
