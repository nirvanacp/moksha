//! How much of each covered context's website runs. A context rests (hidden and paused) unless
//! something needs its page: a load, a page call, a dialog, a grant, the user looking at it, or
//! a hold the applet asked for. Once its document sent its first data to an open watch, the load
//! is over: the page drops at once, to running while a watch is open in it and to resting when
//! none is. The shell applies the level; this module chooses it.
//!
//! A lazy context starts on its first use, and a started lazy context that nothing used for
//! `LAZY_RELEASE_MS` is released: its view goes as a discarded one does, and its next use
//! restores it.
use crate::{
    contexts::{ContextView, EagerReason, EagerTurn, Session, TurnValue},
    debug_log,
    host::Host,
};
use moksha_contracts::*;
use serde_json::json;

/// A context stays awake this long after its document bound, for the page's own first work.
pub const LOAD_TAIL_MS: u64 = 3_000;
/// Opt-in covered readers may pause once a live read and all interaction tails settle.
pub const IDLE_GRACE_MS: u64 = 12_000;
/// A context stays awake this long after a call settled, a dialog closed or it was covered, so
/// the website finishes what the applet started and a burst of calls does not flap the level.
pub const CALL_TAIL_MS: u64 = 2_500;
/// An `awake` hold drops to `running` after this long.
pub const HOLD_AWAKE_MAX_MS: u64 = 30_000;
/// A page a hold alone woke from rest reads its open watches again this long after the wake,
/// unless a load or a navigation starts first: a press holds the page awake as the finger comes
/// down, and the open on the lift navigates away from the screen the read would be for.
pub const HOLD_WAKE_RESYNC_MS: u64 = 600;
/// The next waiting context starts this long after the first context's first commit when that
/// context has no open watch, unless the release of its awake hold starts it sooner, so it does
/// not load alongside the first page.
pub const EAGER_AFTER_COMMIT_MS: u64 = 12_000;
/// The next waiting context starts this long after the first context's first commit at the
/// latest, even while that context's open watches have sent no live value yet.
pub const EAGER_CAP_MS: u64 = 30_000;
/// No waiting context starts this long after a memory trim; the ones due start after it. Long
/// enough for the pressure of the trim to pass, and shorter than a first page takes to show its
/// rows, so a trim at launch does not leave the other contexts unstarted.
pub const EAGER_TRIM_PAUSE_MS: u64 = 10_000;
/// A started lazy context that nothing used for this long is released.
pub const LAZY_RELEASE_MS: u64 = 60_000;

/// The tail a context gets once what keeps it busy now ends, or None when nothing does.
fn busy_tail(session: &Session, id: &str, context: &ContextView, now: u64) -> Option<u64> {
    if context.navigating_since.is_some() || now < context.loading_until_ms {
        return Some(LOAD_TAIL_MS);
    }
    // Once the page has data, the host's own watch calls need it running, not awake.
    let called = session.calls.values().any(|c| c.context_id == id && !(context.has_data && c.watch.is_some()));
    let busy = called || session.dialogs.contains_key(id) || session.revealed.as_deref() == Some(id);
    busy.then_some(CALL_TAIL_MS)
}

/// When the next waiting context starts, and why: its turn's time, or `EAGER_AFTER_COMMIT_MS`
/// after the first context committed when that context has no open watch.
fn next_start(session: &Session) -> Option<(u64, EagerReason)> {
    let turn = session.eager.as_ref()?;
    let watched = || session.subscriptions.keys().any(|(c, _)| *c == turn.context);
    match turn.committed_ms {
        Some(committed) if turn.lead && committed + EAGER_AFTER_COMMIT_MS < turn.at_ms && !watched() => {
            Some((committed + EAGER_AFTER_COMMIT_MS, EagerReason::Fallback))
        }
        _ => Some((turn.at_ms, turn.reason)),
    }
}

/// The highest level anything asks of the context. A suspended applet's contexts all rest. A page
/// with data runs while a watch is open in it (`watched`), so its watches stay current.
fn wanted_level(context: &ContextView, suspended: bool, busy: bool, watched: bool, now: u64) -> ActivityLevel {
    if suspended {
        return ActivityLevel::Resting;
    }
    if busy || now < context.awake_until_ms {
        return ActivityLevel::Awake;
    }
    match context.hold {
        Some((ActivityLevel::Awake, until)) if now < until => ActivityLevel::Awake,
        Some(_) => ActivityLevel::Running,
        None if watched && context.has_data => ActivityLevel::Running,
        None => ActivityLevel::Resting,
    }
}

/// Whether the context's page may be discarded: started, not the one the applet shows or the
/// revealed one, not held, and with no open call, dialog, navigation or load.
fn discardable(session: &Session, id: &str, context: &ContextView, now: u64) -> bool {
    context.started()
        && session.active.as_deref() != Some(id)
        && session.revealed.as_deref() != Some(id)
        && context.hold.is_none()
        && !session.calls.values().any(|c| c.context_id == id)
        && !session.dialogs.contains_key(id)
        && context.navigating_since.is_none()
        && now >= context.loading_until_ms
}

impl Host {
    /// Sends the shell each context's level when it changed, and wakes the host when the next
    /// level can drop. Runs after every shell event. A page that wakes from rest is asked for a
    /// fresh snapshot of each watch open in it, since a resting page may have missed its changes,
    /// unless it wakes for a load or a navigation: the watches open in it belong to the screen it
    /// leaves, and the page's own change after the move, or the new document's open, brings fresh
    /// values. A page that only a hold woke, such as a press's, reads them `HOLD_WAKE_RESYNC_MS`
    /// later, unless a load or a navigation starts first. A raise goes before the event's other
    /// commands, so the page is awake when a call, a load or an input reaches it; a drop goes after.
    pub fn refresh_activity(&mut self, now: u64) {
        if self.activity_off {
            return; // Every view stays as the shell created it: awake.
        }
        self.release_unused(now);
        let release = self.limits.discard;
        let (mut raised, mut lowered) = (Vec::new(), Vec::new());
        let mut woken = Vec::new();
        let mut next_drop: Option<u64> = None;
        for session in self.contexts.sessions.values_mut() {
            let suspended = session.suspended_at_ms.is_some();
            let ids: Vec<String> = session.contexts.keys().cloned().collect();
            for id in ids {
                let busy = session.contexts.get(&id).and_then(|c| busy_tail(session, &id, c, now));
                // A watch call keeps a page with data from being released, though not busy: it counts
                // as use, so a lazy context is released `LAZY_RELEASE_MS` after its last call ended.
                let in_call = session.calls.values().any(|call| call.context_id == id);
                let watched = session.subscriptions.keys().any(|(c, _)| *c == id);
                let shown = session.active.as_deref() == Some(id.as_str());
                let releasable = release && session.discard;
                let Some(context) = session.contexts.get_mut(&id) else { continue };
                let Some(current) = context.level else { continue };
                if busy.is_some() || in_call || shown || context.hold.is_some() || now < context.awake_until_ms {
                    context.used_ms = now;
                }
                if releasable && context.lazy {
                    let at = context.used_ms + LAZY_RELEASE_MS;
                    next_drop = [next_drop, Some(at.max(now + 1))].into_iter().flatten().min();
                }
                match busy {
                    Some(tail) => context.busy_tail_ms = tail,
                    None => {
                        let tail = std::mem::take(&mut context.busy_tail_ms);
                        if tail > 0 {
                            context.awake_until_ms = context.awake_until_ms.max(now + tail);
                        }
                    }
                }
                if let Some(after) = &mut context.rest_after_ms
                    && (busy.is_some() || context.hold.is_some() || now < context.awake_until_ms)
                {
                    *after = now + IDLE_GRACE_MS;
                }
                let idle = context.rest_after_ms.is_some_and(|at| now >= at) && !in_call;
                let wanted = wanted_level(context, suspended, busy.is_some(), watched && !idle, now);
                let moving = context.navigating_since.is_some() || now < context.loading_until_ms;
                if wanted != current {
                    context.level = Some(wanted);
                    if debug_log::on(&session.applet_id) {
                        debug_log::host(&session.applet_id, "context.level", json!({ "id": id, "level": wanted }));
                    }
                    let view = ViewRef { applet_id: session.applet_id.clone(), role: Role::Context(id.clone()) };
                    let command = ShellCommand::SetActivity { view, level: wanted };
                    if wanted > current { raised.push(command) } else { lowered.push(command) }
                    if current == ActivityLevel::Resting && !moving {
                        match busy.is_none() && now >= context.awake_until_ms {
                            true => context.resync_at_ms = now + HOLD_WAKE_RESYNC_MS,
                            false => woken.push((session.applet_id.clone(), id.clone())),
                        }
                    }
                }
                if context.resync_at_ms > 0 && (moving || wanted == ActivityLevel::Resting) {
                    context.resync_at_ms = 0;
                } else if context.resync_at_ms > 0 && now >= context.resync_at_ms {
                    context.resync_at_ms = 0;
                    woken.push((session.applet_id.clone(), id.clone()));
                }
                if !suspended {
                    let hold_end = context.hold.filter(|(level, _)| *level == ActivityLevel::Awake).map(|(_, until)| until);
                    let resync = Some(context.resync_at_ms).filter(|at| *at > 0);
                    let ends = [Some(context.awake_until_ms), Some(context.loading_until_ms), hold_end, resync, context.rest_after_ms];
                    let soonest = ends.into_iter().flatten().filter(|at| *at > now).min();
                    next_drop = [next_drop, soonest].into_iter().flatten().min();
                }
            }
        }
        self.out.splice(0..0, raised);
        self.out.extend(lowered);
        for (applet_id, context) in woken {
            self.resync_open_watches(&applet_id, &context, now);
        }
        // One wake at a time: a wake already due before `at` runs this again and schedules the next.
        if let Some(at) = next_drop
            && !(now < self.activity_wake_ms && self.activity_wake_ms <= at)
        {
            self.activity_wake_ms = at;
            self.out.push(ShellCommand::Wake { delay_ms: at - now });
        }
    }

    /// Creates the context's view at its stored URL, unless it exists. Returns whether it did.
    /// A foreground call that names a context starts it, so the page the user is on never waits.
    /// A discarded context's view is restored instead, from the state the shell saved.
    pub fn start_context(&mut self, applet_id: &str, context_id: &str, now: u64) -> bool {
        self.start_context_as(applet_id, context_id, None, now)
    }

    /// `start_context`; `turn` says why when the context starts in its turn.
    fn start_context_as(&mut self, applet_id: &str, context_id: &str, turn: Option<EagerReason>, now: u64) -> bool {
        if self.session(applet_id).and_then(|s| s.contexts.get(context_id)).is_none_or(|c| c.started()) {
            return false;
        }
        let Some((_, manifest)) = self.applets.current(applet_id) else { return false };
        let origins = manifest.origins.clone();
        let ready_ms = self.limits.document_ready_ms;
        let Some(session) = self.session_mut(applet_id) else { return false };
        let Some(context) = session.contexts.get_mut(context_id) else { return false };
        let restore = std::mem::take(&mut context.discarded);
        if debug_log::on(applet_id) {
            match restore {
                true => debug_log::host(applet_id, "context.restore", json!({ "id": context_id })),
                false => {
                    let mut data = json!({ "id": context_id, "lazy": context.lazy, "parallel": turn.is_some() });
                    if let Some(reason) = turn {
                        data["reason"] = json!(reason.as_str());
                    }
                    debug_log::host(applet_id, "context.start", data)
                }
            }
        }
        // A new view starts awake in the shell, and stays so while its first page loads.
        context.level = Some(ActivityLevel::Awake);
        context.loading_until_ms = now + ready_ms;
        context.has_data = false;
        context.used_ms = now;
        let url = context.url.clone();
        let script = session.page_script.clone();
        // The waiting contexts start one at a time, each once the page before has had its turn
        // (see `context_committed`, `watch_live` and `hold`), or after as long as a page may take
        // to bind when it never commits. A start out of turn never puts the turn off. A lazy one
        // waits for its first use instead.
        let due = session.contexts.values().any(|c| c.due());
        let fallback = now + ready_ms;
        let new_turn = |lead| EagerTurn { context: context_id.into(), lead, at_ms: fallback, reason: EagerReason::Fallback, committed_ms: None, listed: false };
        match (due, session.eager.as_mut()) {
            (false, _) => session.eager = None,
            (true, None) => session.eager = Some(new_turn(turn.is_none())),
            (true, Some(_)) if turn.is_some() => session.eager = Some(new_turn(false)),
            (true, Some(current)) if current.committed_ms.is_none() && fallback < current.at_ms => current.at_ms = fallback,
            (true, Some(_)) => {}
        }
        let covered = session.revealed.as_deref() != Some(context_id);
        let view = ViewRef { applet_id: applet_id.into(), role: Role::Context(context_id.into()) };
        let start_script = Some(script);
        self.out.push(match restore {
            true => ShellCommand::RestoreView { view, url, origins, start_script },
            false => ShellCommand::CreateView { view, url, origins, start_script },
        });
        if covered {
            self.set_light(applet_id, context_id, true);
        }
        true
    }

    /// A covered context is light: it skips image downloads nobody sees. Reveal lifts it before
    /// the shell shows the page, and covering sets it again. Only for a started context, and
    /// never with the `light` switch off. GeckoView has no such setting; its shell ignores it.
    pub fn set_light(&mut self, applet_id: &str, context_id: &str, on: bool) {
        if self.light_off || self.session(applet_id).and_then(|s| s.contexts.get(context_id)).is_none_or(|c| !c.started()) {
            return;
        }
        if debug_log::on(applet_id) {
            debug_log::host(applet_id, "context.light", json!({ "id": context_id, "on": on }));
        }
        let view = ViewRef { applet_id: applet_id.into(), role: Role::Context(context_id.into()) };
        self.out.push(ShellCommand::SetLight { view, on });
    }

    /// A started context's document committed. The first commit of the context with the turn
    /// ends a later context's turn now. The first context's turn ends at `EAGER_CAP_MS` from now
    /// at the latest, or `EAGER_AFTER_COMMIT_MS` from now while it has no open watch (`next_start`).
    pub fn context_committed(&mut self, applet_id: &str, context_id: &str, now: u64) {
        let Some(session) = self.session_mut(applet_id) else { return };
        let Some(turn) = session.eager.as_mut().filter(|t| t.context == context_id && t.committed_ms.is_none()) else { return };
        turn.committed_ms = Some(now);
        // A turn a release or a live value already ended stays ended.
        if turn.reason == EagerReason::Fallback {
            (turn.at_ms, turn.reason) = match turn.lead {
                true => (now + EAGER_CAP_MS, EagerReason::Cap),
                false => (now, EagerReason::Commit),
            };
        }
    }

    /// An open watch of the context sent a message (see `watch_emitted`): when it is the first
    /// context, rows start the next waiting context, and so does a single value that is neither
    /// null nor false while the page has sent no list. An empty list, a null or false value or a
    /// patch without records leaves the turn to `EAGER_CAP_MS`: X's home page reads `false` and
    /// empty lists seconds before its rows.
    pub fn watch_turn(&mut self, applet_id: &str, context_id: &str, value: TurnValue, now: u64) {
        let Some(session) = self.session_mut(applet_id) else { return };
        let Some(turn) = session.eager.as_mut().filter(|t| t.lead && t.context == context_id && t.at_ms > now) else { return };
        let ends = match value {
            TurnValue::Rows => true,
            TurnValue::NoRows => {
                turn.listed = true;
                false
            }
            TurnValue::Value => !turn.listed,
            TurnValue::Nothing => false,
        };
        if ends {
            (turn.at_ms, turn.reason) = (now, EagerReason::Live);
        }
    }

    /// Starts the next waiting context that is not lazy, in manifest order, of each applet in
    /// front whose turn has come; none for `EAGER_TRIM_PAUSE_MS` after a memory trim.
    pub fn start_due_contexts(&mut self, now: u64) {
        let due = |s: &Session| next_start(s).filter(|(at, _)| s.suspended_at_ms.is_none() && *at <= now).map(|(_, reason)| (s.applet_id.clone(), reason));
        let applets: Vec<(String, EagerReason)> = self.contexts.sessions.values().filter_map(due).collect();
        if now < self.eager_paused_until_ms {
            // Once per applet and pause: the check runs on every event.
            for (applet_id, reason) in applets {
                if debug_log::on(&applet_id) && self.eager_skips_logged.insert(applet_id.clone()) {
                    let paused_ms = self.eager_paused_until_ms - now;
                    let trim_ago_ms = EAGER_TRIM_PAUSE_MS.saturating_sub(paused_ms);
                    let data = json!({ "reason": reason.as_str(), "pausedMs": paused_ms, "level": self.eager_pause_level, "trimAgoMs": trim_ago_ms });
                    debug_log::host(&applet_id, "context.startSkipped", data);
                }
            }
            return;
        }
        for (applet_id, reason) in applets {
            let next = self.active_manifest(&applet_id).and_then(|(_, manifest)| {
                let session = self.session(&applet_id)?;
                manifest.contexts.iter().map(|c| &c.id).find(|id| session.contexts.get(*id).is_some_and(|c| c.due())).cloned()
            });
            let started = next.is_some_and(|id| self.start_context_as(&applet_id, &id, Some(reason), now));
            if !started && let Some(session) = self.session_mut(&applet_id) {
                session.eager = None;
            }
        }
    }

    /// Discards every idle covered context page of every live applet whose foreground follows
    /// `context.discarded` and has named the page it shows with `context.active`, to free memory,
    /// in `discard_order`. A foreground that never names one may show any page, so none of its
    /// pages goes. Returns how many it discarded.
    pub fn discard_idle(&mut self, now: u64) -> usize {
        let idle = self.discard_order(now);
        for (applet_id, id, _) in &idle {
            self.discard_context(applet_id, id);
        }
        idle.len()
    }

    /// The first step of `discard_idle`: the idle pages the user never saw, or when there is
    /// none, the one seen longest ago. Returns how many it discarded.
    pub fn discard_first(&mut self, now: u64) -> usize {
        let idle = self.discard_order(now);
        let never_shown = idle.iter().take_while(|(_, _, shown)| shown.is_none()).count();
        let first: Vec<_> = idle.into_iter().take(never_shown.max(1)).collect();
        for (applet_id, id, _) in &first {
            self.discard_context(applet_id, id);
        }
        first.len()
    }

    /// The pages `discard_idle` may discard, as (applet, context, when shown), in the order they
    /// go: those the user never saw, then those seen longest ago. The page of the tab the user
    /// left last stays while its applet is in front, so going back to it is quick.
    fn discard_order(&self, now: u64) -> Vec<(String, String, Option<u64>)> {
        if !self.limits.discard {
            return Vec::new();
        }
        let mut idle = Vec::new();
        for session in self.contexts.sessions.values().filter(|s| s.discard && s.active.is_some()) {
            let left = session.left.as_deref().filter(|_| session.suspended_at_ms.is_none());
            let ids = session.contexts.iter().filter(|(id, context)| left != Some(id.as_str()) && discardable(session, id, context, now));
            idle.extend(ids.map(|(id, context)| (session.applet_id.clone(), id.clone(), context.shown_ms)));
        }
        // None sorts first; the sort is stable, so ties keep the applet and context id order.
        idle.sort_by_key(|(_, _, shown)| *shown);
        idle
    }

    /// Destroys the context's view and keeps the context: its URL, history, subscriptions and the
    /// store's kept values. The next call that starts the context restores the view.
    pub(crate) fn discard_context(&mut self, applet_id: &str, id: &str) {
        let view = ViewRef { applet_id: applet_id.into(), role: Role::Context(id.into()) };
        self.retire_document(&view);
        let Some(context) = self.context_mut(applet_id, id) else { return };
        context.level = None;
        context.discarded = true;
        context.awake_until_ms = 0;
        context.busy_tail_ms = 0;
        if debug_log::on(applet_id) {
            debug_log::host(applet_id, "context.discard", json!({ "id": id, "shown": context.shown_ms.is_some() }));
        }
        // A late cancellation from this view must not clear its replacement's restart limit.
        if let Some(token) = context.restart_probe.take() {
            context.restart_after_ms = 0;
            self.finish_op(token, Some(applet_id), Ok(json!({ "ok": false, "reason": "unavailable" })));
        }
        self.out.push(ShellCommand::DiscardView { view });
        self.foreground_event(applet_id, "context.discarded", json!({ "id": id }));
    }

    /// The context's current document sent its first data to an open watch (`watch_emitted`): what
    /// the page loaded for is there, so the awake time of its load ends now. It drops to running
    /// while a watch is open in it, or rests, unless a call, a dialog, a hold or the reveal needs
    /// more. A call, such as loading more or acting on the website, raises it again for the call.
    pub fn first_data(&mut self, applet_id: &str, context_id: &str, now: u64) {
        let Some(context) = self.context_mut(applet_id, context_id) else { return };
        // A message of the document being left says nothing about the one that started.
        if context.has_data || context.navigating_since.is_some() {
            return;
        }
        context.has_data = true;
        if context.rest_after_ms.is_some() { context.rest_after_ms = Some(now + IDLE_GRACE_MS); }
        context.loading_until_ms = 0;
        context.busy_tail_ms = 0;
        // Only the tails end; a longer awake time, such as a grant's, stays.
        if context.awake_until_ms <= now + LOAD_TAIL_MS.max(CALL_TAIL_MS) {
            context.awake_until_ms = context.awake_until_ms.min(now);
        }
        if debug_log::on(applet_id) {
            debug_log::host(applet_id, "context.data", json!({ "id": context_id }));
        }
    }

    /// Releases every started lazy context that nothing used for `LAZY_RELEASE_MS`, of each live
    /// applet whose foreground follows `context.discarded`: its view goes as a discarded one does,
    /// keeping its URL, history, subscriptions and the store's values, and its next use restores it.
    fn release_unused(&mut self, now: u64) {
        if !self.limits.discard {
            return;
        }
        let mut unused = Vec::new();
        for session in self.contexts.sessions.values().filter(|s| s.discard) {
            let ids = session.contexts.iter().filter(|(id, c)| c.lazy && now >= c.used_ms + LAZY_RELEASE_MS && discardable(session, id, c, now));
            unused.extend(ids.map(|(id, _)| (session.applet_id.clone(), id.clone())));
        }
        for (applet_id, id) in unused {
            if debug_log::on(&applet_id) {
                debug_log::host(&applet_id, "context.release", json!({ "id": id }));
            }
            self.discard_context(&applet_id, &id);
        }
    }

    /// Whether the context's view was discarded and not restored yet.
    pub fn discarded(&self, applet_id: &str, id: &str) -> bool {
        self.session(applet_id).and_then(|s| s.contexts.get(id)).is_some_and(|c| c.discarded)
    }

    /// Keeps the context awake until `until_ms` at least.
    pub fn extend_awake(&mut self, applet_id: &str, context_id: &str, until_ms: u64) {
        if let Some(context) = self.context_mut(applet_id, context_id) {
            context.awake_until_ms = context.awake_until_ms.max(until_ms);
        }
    }

    /// The host asked the context's view to load, reload or move in history. The context is
    /// awake until the new document binds, or until it would be reported as not loading.
    pub fn begin_load(&mut self, view: &ViewRef, now: u64) {
        let Role::Context(id) = &view.role else { return };
        let ready_ms = self.limits.document_ready_ms;
        if let Some(context) = self.context_mut(&view.applet_id, id) {
            context.loading_until_ms = now + ready_ms;
        }
    }

    /// The load the host asked for is over: its document bound, or nothing was left to load.
    pub fn end_load(&mut self, view: &ViewRef) {
        let Role::Context(id) = &view.role else { return };
        if let Some(context) = self.context_mut(&view.applet_id, id) {
            context.loading_until_ms = 0;
        }
    }

    /// The foreground's `context.hold`. `Resting` or no level releases the hold. The first context
    /// whose awake hold drops lets the next waiting context start, when that hold was taken before
    /// its page committed: the applet has what it needed from it. A hold taken later, such as one
    /// a press takes to wake the page, says nothing about the first screen.
    pub fn hold(&mut self, applet_id: &str, context_id: &str, level: Option<ActivityLevel>, now: u64) {
        let Some(context) = self.context_mut(applet_id, context_id) else { return };
        let was_awake = matches!(context.hold, Some((ActivityLevel::Awake, _)));
        if level == Some(ActivityLevel::Awake) && !was_awake {
            context.awake_held_since_ms = now;
        }
        let since = context.awake_held_since_ms;
        context.hold = match level {
            Some(ActivityLevel::Awake) => Some((ActivityLevel::Awake, now + HOLD_AWAKE_MAX_MS)),
            Some(ActivityLevel::Running) => Some((ActivityLevel::Running, 0)),
            Some(ActivityLevel::Resting) | None => None,
        };
        let released = was_awake && level != Some(ActivityLevel::Awake);
        let Some(session) = self.session_mut(applet_id) else { return };
        if !released {
            return;
        }
        let before_commit = |t: &EagerTurn| t.committed_ms.is_none_or(|committed| since <= committed);
        if let Some(turn) = session.eager.as_mut().filter(|t| t.lead && t.context == context_id && t.at_ms > now && before_commit(t)) {
            (turn.at_ms, turn.reason) = (now, EagerReason::Hold);
        }
    }

    /// A new foreground document knows none of the old one's holds.
    pub fn release_holds(&mut self, applet_id: &str) {
        let Some(session) = self.session_mut(applet_id) else { return };
        for context in session.contexts.values_mut() {
            context.hold = None;
            context.rest_after_ms = None;
        }
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::contexts::ContextView;

    pub const APPLET: &str = "test-applet";

    /// A host with a live applet whose contexts `a`, `b` and `c` have no views yet. The manifest
    /// says `schemaVersion: 1` and is never validated: `install_in_memory` skips the checks an
    /// installed bundle passes.
    pub fn live_host() -> Host {
        let manifest: Manifest = serde_json::from_value(json!({
            "schemaVersion": 1,
            "id": APPLET,
            "name": "Test",
            "origins": ["https://example.com"],
            "foreground": { "kind": "web", "entry": "index.html" },
            "contexts": [
                { "id": "a", "startUrl": "https://example.com/a" },
                { "id": "b", "startUrl": "https://example.com/b" },
                { "id": "c", "startUrl": "https://example.com/c" }
            ],
            "capabilities": {}
        }))
        .expect("test manifest");
        let mut host = Host::default();
        let mut session = Session::new(APPLET.into(), 1, false);
        for context in &manifest.contexts {
            session.contexts.insert(context.id.clone(), ContextView { lazy: context.lazy(), ..ContextView::at(context.start_url.clone()) });
        }
        host.applets.install_in_memory(manifest);
        host.contexts.sessions.insert(APPLET.into(), session);
        host
    }

    pub fn view(id: &str) -> ViewRef {
        ViewRef { applet_id: APPLET.into(), role: Role::Context(id.into()) }
    }

    /// The contexts whose views the commands create, in order.
    pub fn created(commands: &[ShellCommand]) -> Vec<String> {
        let id = |c: &ShellCommand| match c {
            ShellCommand::CreateView { view: ViewRef { role: Role::Context(id), .. }, .. } => Some(id.clone()),
            _ => None,
        };
        commands.iter().filter_map(id).collect()
    }

    #[test]
    fn the_next_starts_twelve_seconds_after_a_first_page_with_no_watch_commits() {
        let mut host = live_host();
        let now = crate::host::mono_ms();
        assert!(host.start_context(APPLET, "a", now));
        assert_eq!(created(&std::mem::take(&mut host.out)), ["a"]);
        let commands = host.dispatch(ShellEvent::DocumentStarted { view: view("a"), url: "https://example.com/a".into() }).expect("dispatch");
        assert!(created(&commands).is_empty(), "not alongside the first page");
        let mut host = live_host();
        host.start_context(APPLET, "a", 1_000);
        host.out.clear();
        host.context_committed(APPLET, "a", 2_000);
        host.context_committed(APPLET, "a", 3_000);
        host.start_due_contexts(2_000 + EAGER_AFTER_COMMIT_MS - 1);
        assert!(created(&host.out).is_empty());
        host.start_due_contexts(2_000 + EAGER_AFTER_COMMIT_MS);
        assert_eq!(created(&host.out), ["b"]);
    }

    #[test]
    fn the_rest_start_one_at_a_time_each_after_the_one_before_commits() {
        let mut host = live_host();
        host.start_context(APPLET, "a", 1_000);
        host.context_committed(APPLET, "a", 2_000);
        host.hold(APPLET, "a", Some(ActivityLevel::Awake), 2_000);
        host.hold(APPLET, "a", None, 3_000);
        host.out.clear();
        host.start_due_contexts(3_000);
        assert_eq!(created(&std::mem::take(&mut host.out)), ["b"]);
        host.start_due_contexts(3_000 + host.limits.document_ready_ms - 1);
        assert!(created(&host.out).is_empty(), "c waits for b's commit");
        host.context_committed(APPLET, "b", 4_000);
        host.start_due_contexts(4_000);
        assert_eq!(created(&host.out), ["c"]);
        assert!(host.session(APPLET).is_some_and(|s| s.eager.is_none()), "none waits");
        let mut host = live_host();
        host.start_context(APPLET, "a", 1_000);
        host.context_committed(APPLET, "a", 2_000);
        host.start_due_contexts(2_000 + EAGER_AFTER_COMMIT_MS);
        host.out.clear();
        let fallback = 2_000 + EAGER_AFTER_COMMIT_MS + host.limits.document_ready_ms;
        host.start_due_contexts(fallback - 1);
        assert!(created(&host.out).is_empty());
        host.start_due_contexts(fallback);
        assert_eq!(created(&host.out), ["c"], "or once b had as long as a page may take to bind");
    }

    /// A live host whose context `a` started at 1 000 with the watch `home` open in it.
    fn watched_host() -> Host {
        let mut host = live_host();
        host.start_context(APPLET, "a", 1_000);
        host.documents.bind(&view("a"), "https://example.com/a", true, false);
        host.watch_subscribe(APPLET, "a".into(), "home".into(), json!({ "list": "rows" }), None, false, 1_000).expect("subscribe");
        host.out.clear();
        host
    }

    /// Context `a` sends one message of its watch `home`, as the page agent does.
    fn emit(host: &mut Host, kind: &str, data: serde_json::Value) {
        let document_id = host.documents.current(&view("a")).expect("bound").id.clone();
        let params = json!({ "stream": "home", "kind": kind, "seq": 1, "view": {}, "url": "https://example.com/a", "data": data });
        let request = json!({ "type": "request", "documentId": document_id, "requestId": 1, "method": "page.emit", "params": params });
        host.document_message(view("a"), &request.to_string(), crate::host::mono_ms());
    }

    /// A watched host whose first page committed now: its turn ends at the cap at the latest.
    fn committed_host() -> (Host, u64) {
        let mut host = watched_host();
        let now = crate::host::mono_ms();
        host.context_committed(APPLET, "a", now);
        (host, now)
    }

    #[test]
    fn the_next_starts_after_the_first_page_s_first_live_value() {
        let (mut host, now) = committed_host();
        host.start_due_contexts(now + EAGER_AFTER_COMMIT_MS);
        assert!(created(&host.out).is_empty(), "a page with an open watch has no 12 s fallback");
        emit(&mut host, "snapshot", json!({ "status": "ready", "order": [], "records": {} }));
        host.start_due_contexts(now + EAGER_AFTER_COMMIT_MS);
        assert!(created(&host.out).is_empty(), "a snapshot that read nothing is not live");
        host.store_cached(APPLET, "a", "home", 1, "https://example.com/a", 0, json!({}));
        host.start_due_contexts(now + EAGER_AFTER_COMMIT_MS);
        assert!(created(&host.out).is_empty(), "nor is a cached value");
        emit(&mut host, "snapshot", json!({ "status": "ready", "order": ["1"], "records": { "1": { "text": "row" } } }));
        host.start_due_contexts(crate::host::mono_ms());
        assert_eq!(created(&host.out), ["b"]);
    }

    #[test]
    fn a_false_value_or_an_empty_list_does_not_end_the_first_turn() {
        let (mut host, now) = committed_host();
        emit(&mut host, "snapshot", json!({ "status": "ready", "value": false }));
        emit(&mut host, "snapshot", json!({ "status": "ready", "value": null }));
        emit(&mut host, "snapshot", json!({ "status": "ready", "order": [], "records": {} }));
        emit(&mut host, "patch", json!({ "upsert": {}, "remove": ["1"] }));
        emit(&mut host, "status", json!({ "status": "loading" }));
        host.start_due_contexts(now + EAGER_CAP_MS - 1);
        assert!(created(&host.out).is_empty(), "X's home reads false and empty lists before its rows");
        host.start_due_contexts(now + EAGER_CAP_MS);
        assert_eq!(created(&host.out), ["b"], "the cap still starts it");
    }

    #[test]
    fn rows_end_the_first_turn() {
        let (mut host, _) = committed_host();
        emit(&mut host, "snapshot", json!({ "status": "ready", "order": ["1"], "records": { "1": {} } }));
        host.start_due_contexts(crate::host::mono_ms());
        assert_eq!(created(&host.out), ["b"], "a list with one record");
        let (mut host, _) = committed_host();
        emit(&mut host, "patch", json!({ "upsert": { "1": {} } }));
        host.start_due_contexts(crate::host::mono_ms());
        assert_eq!(created(&host.out), ["b"], "a patch that upserts one record");
    }

    #[test]
    fn a_single_value_ends_the_first_turn_only_while_no_list_came() {
        let (mut host, _) = committed_host();
        emit(&mut host, "snapshot", json!({ "status": "ready", "value": true }));
        host.start_due_contexts(crate::host::mono_ms());
        assert_eq!(created(&host.out), ["b"], "no list came");
        let (mut host, now) = committed_host();
        emit(&mut host, "snapshot", json!({ "status": "ready", "order": [], "records": {} }));
        emit(&mut host, "snapshot", json!({ "status": "ready", "value": true }));
        host.start_due_contexts(now + EAGER_CAP_MS - 1);
        assert!(created(&host.out).is_empty(), "the page sent a list: only its rows end the turn");
        emit(&mut host, "patch", json!({ "upsert": [{ "id": "1" }] }));
        host.start_due_contexts(crate::host::mono_ms());
        assert_eq!(created(&host.out), ["b"]);
    }

    #[test]
    fn the_next_starts_at_the_cap_when_no_live_value_comes() {
        let mut host = watched_host();
        host.context_committed(APPLET, "a", 2_000);
        host.start_due_contexts(2_000 + EAGER_CAP_MS - 1);
        assert!(created(&host.out).is_empty());
        host.start_due_contexts(2_000 + EAGER_CAP_MS);
        assert_eq!(created(&host.out), ["b"]);
    }

    #[test]
    fn no_page_starts_right_after_a_memory_trim() {
        let mut host = live_host();
        let now = crate::host::mono_ms();
        host.start_context(APPLET, "a", now);
        host.context_committed(APPLET, "a", now);
        host.trim_memory(5);
        host.out.clear();
        host.start_due_contexts(now + EAGER_AFTER_COMMIT_MS);
        assert_eq!(created(&std::mem::take(&mut host.out)), ["b"], "a trim below 10 pauses nothing");
        // b's commit makes c due at once, inside the pause of the trim below.
        host.context_committed(APPLET, "b", now);
        for background in [40, 60, 80] {
            host.trim_memory(background);
            assert_eq!(host.eager_paused_until_ms, 0, "a background trim at {background} pauses nothing");
        }
        let trimmed = crate::host::mono_ms();
        host.trim_memory(10);
        host.out.clear();
        host.start_due_contexts(trimmed + EAGER_TRIM_PAUSE_MS - 1);
        assert!(created(&host.out).is_empty());
        host.start_due_contexts(crate::host::mono_ms() + EAGER_TRIM_PAUSE_MS);
        assert_eq!(created(&host.out), ["c"], "the page due starts once the pause has passed");
    }

    #[test]
    fn the_others_start_when_the_first_page_s_awake_hold_is_released() {
        let mut host = live_host();
        host.hold(APPLET, "a", Some(ActivityLevel::Awake), 1_000);
        host.start_context(APPLET, "a", 1_000);
        host.out.clear();
        host.context_committed(APPLET, "a", 2_000);
        host.hold(APPLET, "a", Some(ActivityLevel::Awake), 3_000);
        host.start_due_contexts(3_000);
        assert!(created(&host.out).is_empty(), "a renewed hold is not a release");
        host.hold(APPLET, "a", None, 4_000);
        host.start_due_contexts(4_000);
        assert_eq!(created(&host.out), ["b"]);
    }

    #[test]
    fn a_hold_taken_after_the_first_page_committed_does_not_end_its_turn() {
        let mut host = watched_host();
        host.context_committed(APPLET, "a", 2_000);
        host.hold(APPLET, "a", Some(ActivityLevel::Awake), 3_000);
        host.hold(APPLET, "a", None, 4_000);
        host.start_due_contexts(4_000);
        assert!(created(&host.out).is_empty(), "a press wake after the commit is not the first screen's end");
        host.start_due_contexts(2_000 + EAGER_CAP_MS);
        assert_eq!(created(&host.out), ["b"]);
    }

    #[test]
    fn only_the_first_page_brings_the_others_turn_forward() {
        let mut host = live_host();
        host.start_context(APPLET, "a", 1_000);
        host.hold(APPLET, "b", Some(ActivityLevel::Awake), 1_000);
        host.start_context(APPLET, "b", 1_000);
        host.out.clear();
        host.context_committed(APPLET, "b", 2_000);
        host.hold(APPLET, "b", None, 2_000);
        host.start_due_contexts(2_000 + EAGER_AFTER_COMMIT_MS);
        assert!(created(&host.out).is_empty(), "the page the applet asked for is not the first");
        host.context_committed(APPLET, "a", 3_000);
        host.start_due_contexts(3_000 + EAGER_AFTER_COMMIT_MS);
        assert_eq!(created(&host.out), ["c"]);
    }

    #[test]
    fn a_later_commit_starts_nothing_more() {
        let mut host = live_host();
        let now = crate::host::mono_ms();
        host.start_context(APPLET, "a", now);
        host.dispatch(ShellEvent::DocumentStarted { view: view("a"), url: "https://example.com/a".into() }).expect("dispatch");
        let commands = host.dispatch(ShellEvent::DocumentStarted { view: view("b"), url: "https://example.com/b".into() }).expect("dispatch");
        assert!(created(&commands).is_empty());
    }

    #[test]
    fn the_others_start_after_the_fallback_when_the_first_never_commits() {
        let mut host = live_host();
        host.start_context(APPLET, "a", 1_000);
        host.out.clear();
        let fallback = 1_000 + host.limits.document_ready_ms;
        host.start_due_contexts(fallback - 1);
        assert!(created(&host.out).is_empty());
        host.start_due_contexts(fallback);
        assert_eq!(created(&host.out), ["b"]);
    }

    #[test]
    fn a_suspended_applet_waits_to_start_its_pages() {
        let mut host = live_host();
        host.start_context(APPLET, "a", 1_000);
        host.out.clear();
        host.context_committed(APPLET, "a", 2_000);
        host.session_mut(APPLET).expect("session").suspended_at_ms = Some(2_000);
        host.start_due_contexts(2_000 + EAGER_AFTER_COMMIT_MS);
        assert!(created(&host.out).is_empty());
        host.session_mut(APPLET).expect("session").suspended_at_ms = None;
        host.start_due_contexts(3_000 + EAGER_AFTER_COMMIT_MS);
        assert_eq!(created(&host.out), ["b"]);
    }

    /// After a trim at `level`: whether the shell dropped its caches, and the applets still live.
    /// `one` is resumed, or suspended first when `resumed` is false; `two` and `three` were suspended
    /// later, `three` last.
    fn after_trim(level: u32, resumed: bool) -> (bool, Vec<String>) {
        let mut host = Host::default();
        for (id, suspended_at) in [("one", (!resumed).then_some(500)), ("two", Some(1_000)), ("three", Some(2_000))] {
            let mut session = Session::new(id.into(), 1, false);
            session.suspended_at_ms = suspended_at;
            host.contexts.sessions.insert(id.into(), session);
        }
        if resumed {
            host.contexts.resumed_window = Some("one".into());
        }
        let commands = host.dispatch(ShellEvent::TrimMemory { level }).expect("dispatch");
        let trimmed = commands.iter().any(|c| matches!(c, ShellCommand::TrimCaches));
        let mut live: Vec<String> = host.contexts.sessions.keys().cloned().collect();
        live.sort();
        (trimmed, live)
    }

    #[test]
    fn memory_is_freed_in_steps_by_level() {
        let all = || vec!["one".to_string(), "three".into(), "two".into()];
        for level in [5, 20] {
            assert_eq!(after_trim(level, true), (false, all()), "level {level} does nothing");
        }
        for level in [10, 15, 40] {
            assert_eq!(after_trim(level, true), (true, all()), "level {level} only trims caches");
        }
        assert_eq!(after_trim(60, true), (true, vec!["one".into()]), "the resumed applet is the last used");
        assert_eq!(after_trim(60, false), (true, vec!["three".into()]), "the applet suspended last stays");
        assert_eq!(after_trim(80, true), (true, vec!["one".into()]), "a resumed applet never retires");
        assert_eq!(after_trim(80, false), (true, vec![]), "the last used retires too, once suspended for a minute");
    }

    #[test]
    fn a_complete_trim_retires_the_last_used_applet_after_a_minute_suspended() {
        let mut host = started_host(true);
        host.session_mut(APPLET).expect("session").active = Some("a".into());
        host.hold(APPLET, "a", Some(ActivityLevel::Running), 0);
        host.session_mut(APPLET).expect("session").suspended_at_ms = Some(crate::host::now_ms() - 1_000);
        let commands = host.dispatch(ShellEvent::TrimMemory { level: 80 }).expect("dispatch");
        assert!(host.is_live(APPLET), "a leave a second ago keeps the applet");
        assert_eq!(discarded_views(&commands), ["b", "c"], "its covered pages go as before");
        let wake = commands.iter().find_map(|c| match c {
            ShellCommand::Wake { delay_ms } => Some(*delay_ms),
            _ => None,
        });
        assert!(wake.is_some_and(|ms| ms > 58_000 && ms <= 59_000), "a wake when the minute is up, not {wake:?}");
        host.dispatch(ShellEvent::Tick).expect("dispatch");
        assert!(host.is_live(APPLET), "not before the minute");
        host.session_mut(APPLET).expect("session").suspended_at_ms = Some(crate::host::now_ms() - 60_000);
        host.dispatch(ShellEvent::Tick).expect("dispatch");
        assert!(!host.is_live(APPLET), "the wake retires it, though it holds a page");
    }

    #[test]
    fn a_return_before_the_minute_keeps_the_applet() {
        let mut host = live_host();
        host.session_mut(APPLET).expect("session").suspended_at_ms = Some(crate::host::now_ms());
        host.dispatch(ShellEvent::TrimMemory { level: 80 }).expect("dispatch");
        host.dispatch(ShellEvent::Resumed { applet_id: Some(APPLET.into()) }).expect("dispatch");
        host.dispatch(ShellEvent::Suspended { applet_id: Some(APPLET.into()) }).expect("dispatch");
        host.session_mut(APPLET).expect("session").suspended_at_ms = Some(crate::host::now_ms() - 60_000);
        host.dispatch(ShellEvent::Tick).expect("dispatch");
        assert!(host.is_live(APPLET), "a new suspension waits for its own limit");
    }

    /// A host whose contexts `a`, `b` and `c` started and finished loading, with a foreground that
    /// follows `context.discarded` when `discard` is true.
    pub fn started_host(discard: bool) -> Host {
        let mut host = live_host();
        for id in ["a", "b", "c"] {
            host.start_context(APPLET, id, 0);
            host.context_mut(APPLET, id).expect("context").loading_until_ms = 0;
        }
        host.session_mut(APPLET).expect("session").discard = discard;
        host.out.clear();
        host
    }

    /// The contexts whose views the commands discard, in order.
    pub fn discarded_views(commands: &[ShellCommand]) -> Vec<String> {
        let id = |c: &ShellCommand| match c {
            ShellCommand::DiscardView { view: ViewRef { role: Role::Context(id), .. } } => Some(id.clone()),
            _ => None,
        };
        commands.iter().filter_map(id).collect()
    }

    #[test]
    fn only_idle_covered_pages_are_discarded() {
        let mut host = started_host(true);
        host.session_mut(APPLET).expect("session").active = Some("a".into());
        host.hold(APPLET, "b", Some(ActivityLevel::Running), 1_000);
        assert_eq!(host.discard_idle(1_000), 1);
        assert_eq!(discarded_views(&host.out), ["c"]);
        assert!(host.discarded(APPLET, "c"));
        let c = host.context_mut(APPLET, "c").expect("context");
        assert!(!c.started() && !c.waiting(), "a discarded page is neither started nor waiting to start");
        host.out.clear();
        host.hold(APPLET, "b", None, 1_000);
        host.context_mut(APPLET, "b").expect("context").loading_until_ms = 2_000;
        assert_eq!(host.discard_idle(1_000), 0, "a loading page stays");
        host.session_mut(APPLET).expect("session").revealed = Some("b".into());
        assert_eq!(host.discard_idle(3_000), 0, "the revealed page stays");
    }

    #[test]
    fn pages_are_discarded_only_for_a_foreground_that_follows_it() {
        let mut host = started_host(false);
        host.session_mut(APPLET).expect("session").active = Some("a".into());
        assert_eq!(host.discard_idle(1_000), 0);
        let mut host = started_host(true);
        assert_eq!(host.discard_idle(1_000), 0, "a foreground that never named the page it shows keeps every page");
        host.session_mut(APPLET).expect("session").active = Some("a".into());
        host.limits.discard = false;
        assert_eq!(host.discard_idle(1_000), 0);
        assert!(discarded_views(&host.out).is_empty());
    }

    #[test]
    fn a_critical_trim_discards_idle_pages() {
        let mut host = started_host(true);
        host.session_mut(APPLET).expect("session").active = Some("a".into());
        let commands = host.dispatch(ShellEvent::TrimMemory { level: 15 }).expect("dispatch");
        assert_eq!(discarded_views(&commands), ["b", "c"]);
        let mut host = started_host(true);
        host.session_mut(APPLET).expect("session").active = Some("a".into());
        let commands = host.dispatch(ShellEvent::TrimMemory { level: 10 }).expect("dispatch");
        assert!(discarded_views(&commands).is_empty(), "a low trim keeps the pages");
    }

    /// A live host whose context `c` starts lazily.
    pub fn lazy_host() -> Host {
        let mut host = live_host();
        host.context_mut(APPLET, "c").expect("context").lazy = true;
        host
    }

    #[test]
    fn a_page_alone_sets_no_turn() {
        let manifest: Manifest = serde_json::from_value(json!({
            "schemaVersion": 1, "id": "one", "name": "One", "origins": ["https://example.com"],
            "foreground": { "kind": "web", "entry": "index.html" },
            "contexts": [{ "id": "a", "startUrl": "https://example.com/a" }], "capabilities": {}
        }))
        .expect("test manifest");
        let mut host = Host::default();
        let mut session = Session::new("one".into(), 1, false);
        session.contexts.insert("a".into(), ContextView::at("https://example.com/a".into()));
        host.applets.install_in_memory(manifest);
        host.contexts.sessions.insert("one".into(), session);
        host.start_context("one", "a", 1_000);
        host.context_committed("one", "a", 2_000);
        host.start_due_contexts(2_000 + EAGER_CAP_MS);
        assert!(host.session("one").is_some_and(|s| s.eager.is_none()));
        assert_eq!(created(&host.out), ["a"]);
    }

    #[test]
    fn a_lazy_page_does_not_start_with_the_others() {
        let mut host = lazy_host();
        host.start_context(APPLET, "a", 1_000);
        host.out.clear();
        host.context_committed(APPLET, "a", 1_500);
        host.start_due_contexts(1_500 + EAGER_AFTER_COMMIT_MS);
        assert_eq!(created(&host.out), ["b"]);
        let mut host = lazy_host();
        host.start_context(APPLET, "a", 1_000);
        host.out.clear();
        host.start_due_contexts(1_000 + host.limits.document_ready_ms);
        assert_eq!(created(&host.out), ["b"], "nor after the fallback");
        assert!(host.context_mut(APPLET, "c").expect("context").waiting());
    }

    #[test]
    fn only_a_lazy_page_left_sets_no_fallback() {
        let mut host = lazy_host();
        host.start_context(APPLET, "b", 1_000);
        host.start_context(APPLET, "a", 1_000);
        assert!(host.session(APPLET).is_some_and(|s| s.eager.is_none()));
    }

    /// The import check of a bundle whose contexts start as `starts` says, in order `a`, `b`.
    fn import_check(starts: [Option<&str>; 2]) -> Result<(), String> {
        let context = |id: &str, start: Option<&str>| {
            let mut context = json!({ "id": id, "startUrl": format!("https://example.com/{id}") });
            if let Some(start) = start {
                context["start"] = json!(start);
            }
            context
        };
        let compat = json!({ "manifestSchema": 6, "bundleFormat": 1, "protocol": 1, "adapterApi": 1, "sdk": "0", "tools": "0", "builtAt": "0" });
        let manifest = json!({
            "schemaVersion": 6, "id": APPLET, "name": "Test", "origins": ["https://example.com"],
            "foreground": { "kind": "web", "entry": "index.html" },
            "contexts": [context("a", starts[0]), context("b", starts[1])], "capabilities": {}
        });
        let envelope = json!({ "bundle": { "format": 1, "compat": compat, "manifest": manifest, "files": [] }, "entries": [] });
        let envelope: ImportEnvelope = serde_json::from_value(envelope).map_err(|e| e.to_string())?;
        crate::imports::parse_bundle(&envelope).map(|_| ()).map_err(|e| e.message)
    }

    #[test]
    fn the_first_page_may_not_start_lazily() {
        assert_eq!(import_check([None, Some("lazy")]), Ok(()));
        assert_eq!(import_check([Some("eager"), Some("eager")]), Ok(()));
        assert!(import_check([Some("lazy"), None]).is_err_and(|e| e.contains("cannot start lazily")));
        assert!(import_check([None, Some("later")]).is_err(), "only eager and lazy are starts");
    }

    #[test]
    fn a_page_that_wakes_from_rest_reads_its_open_watches_again() {
        let mut host = live_host();
        host.start_context(APPLET, "a", 0);
        host.documents.bind(&view("a"), "https://example.com/a", true, false);
        host.watch_subscribe(APPLET, "a".into(), "home".into(), json!({ "list": "rows" }), None, false, 0).expect("subscribe");
        host.session_mut(APPLET).expect("session").calls.clear();
        let resyncs = |out: &[ShellCommand]| out.iter().filter(|c| serde_json::to_string(c).is_ok_and(|s| s.contains("watch.resync"))).count();
        let context = host.context_mut(APPLET, "a").expect("context");
        (context.level, context.loading_until_ms, context.awake_until_ms) = (Some(ActivityLevel::Running), 0, 10_000);
        host.out.clear();
        host.refresh_activity(5_000);
        assert_eq!(resyncs(&host.out), 0, "a page that was not resting missed nothing");
        let context = host.context_mut(APPLET, "a").expect("context");
        context.level = Some(ActivityLevel::Resting);
        host.out.clear();
        host.refresh_activity(5_000);
        assert_eq!(resyncs(&host.out), 1);
    }

    #[test]
    fn a_page_that_wakes_for_a_navigation_does_not_read_the_left_screen_again() {
        let mut host = live_host();
        host.start_context(APPLET, "a", 0);
        host.documents.bind(&view("a"), "https://example.com/a", true, false);
        host.watch_subscribe(APPLET, "a".into(), "home".into(), json!({ "list": "rows" }), None, false, 0).expect("subscribe");
        host.session_mut(APPLET).expect("session").calls.clear();
        let resyncs = |out: &[ShellCommand]| out.iter().filter(|c| serde_json::to_string(c).is_ok_and(|s| s.contains("watch.resync"))).count();
        let context = host.context_mut(APPLET, "a").expect("context");
        (context.level, context.loading_until_ms, context.awake_until_ms) = (Some(ActivityLevel::Resting), 0, 0);
        host.begin_load(&view("a"), 5_000);
        host.out.clear();
        host.refresh_activity(5_000);
        assert_eq!(host.context_mut(APPLET, "a").expect("context").level, Some(ActivityLevel::Awake));
        assert_eq!(resyncs(&host.out), 0, "a load wakes the page");
        let context = host.context_mut(APPLET, "a").expect("context");
        (context.level, context.loading_until_ms, context.navigating_since) = (Some(ActivityLevel::Resting), 0, Some(5_000));
        host.out.clear();
        host.refresh_activity(5_000);
        assert_eq!(resyncs(&host.out), 0, "the site's own navigation wakes the page");
    }

    #[test]
    fn a_page_a_press_wakes_reads_again_only_when_no_navigation_follows() {
        let mut host = live_host();
        host.start_context(APPLET, "a", 0);
        host.documents.bind(&view("a"), "https://example.com/a", true, false);
        host.watch_subscribe(APPLET, "a".into(), "home".into(), json!({ "list": "rows" }), None, false, 0).expect("subscribe");
        host.session_mut(APPLET).expect("session").calls.clear();
        let resyncs = |out: &[ShellCommand]| out.iter().filter(|c| serde_json::to_string(c).is_ok_and(|s| s.contains("watch.resync"))).count();
        let rest = |host: &mut Host| {
            let context = host.context_mut(APPLET, "a").expect("context");
            (context.level, context.loading_until_ms, context.awake_until_ms, context.busy_tail_ms) = (Some(ActivityLevel::Resting), 0, 0, 0);
        };
        rest(&mut host);
        host.hold(APPLET, "a", Some(ActivityLevel::Awake), 5_000);
        host.out.clear();
        host.refresh_activity(5_000);
        assert_eq!(host.context_mut(APPLET, "a").expect("context").level, Some(ActivityLevel::Awake));
        assert_eq!(resyncs(&host.out), 0, "the read waits for a navigation that may follow");
        host.begin_load(&view("a"), 5_200);
        host.refresh_activity(5_200);
        host.refresh_activity(5_000 + HOLD_WAKE_RESYNC_MS);
        assert_eq!(resyncs(&host.out), 0, "the press opened something: the left screen is not read");
        host.hold(APPLET, "a", None, 5_300);
        rest(&mut host);
        host.hold(APPLET, "a", Some(ActivityLevel::Awake), 9_000);
        host.out.clear();
        host.refresh_activity(9_000);
        host.refresh_activity(9_000 + HOLD_WAKE_RESYNC_MS - 1);
        assert_eq!(resyncs(&host.out), 0);
        host.refresh_activity(9_000 + HOLD_WAKE_RESYNC_MS);
        assert_eq!(resyncs(&host.out), 1, "a press that opened nothing reads the screen again");
    }

    #[test]
    fn a_watch_with_a_call_in_flight_is_not_read_again_on_wake() {
        let mut host = live_host();
        host.start_context(APPLET, "a", 0);
        host.documents.bind(&view("a"), "https://example.com/a", true, false);
        host.watch_subscribe(APPLET, "a".into(), "home".into(), json!({ "list": "rows" }), None, false, 0).expect("subscribe");
        assert_eq!(host.session(APPLET).expect("session").calls.len(), 1, "the open is in flight");
        let resyncs = |out: &[ShellCommand]| out.iter().filter(|c| serde_json::to_string(c).is_ok_and(|s| s.contains("watch.resync"))).count();
        let context = host.context_mut(APPLET, "a").expect("context");
        (context.level, context.loading_until_ms, context.awake_until_ms) = (Some(ActivityLevel::Resting), 0, 10_000);
        host.out.clear();
        host.refresh_activity(5_000);
        assert_eq!(resyncs(&host.out), 0);
    }

    #[test]
    fn a_critical_trim_discards_pages_never_shown_before_the_tab_left_last() {
        let mut host = started_host(true);
        let session = host.session_mut(APPLET).expect("session");
        session.set_active(Some("b".into()), 100);
        session.set_active(Some("a".into()), 200);
        assert_eq!(session.left.as_deref(), Some("b"));
        let commands = host.dispatch(ShellEvent::TrimMemory { level: 15 }).expect("dispatch");
        assert_eq!(discarded_views(&commands), ["c"], "the page never shown goes first");
        let commands = host.dispatch(ShellEvent::TrimMemory { level: 15 }).expect("dispatch");
        assert!(discarded_views(&commands).is_empty(), "the tab left last stays while the applet is in front");
        let commands = host.dispatch(ShellEvent::TrimMemory { level: 60 }).expect("dispatch");
        assert!(discarded_views(&commands).is_empty(), "at every level");
        host.session_mut(APPLET).expect("session").suspended_at_ms = Some(crate::host::now_ms());
        let commands = host.dispatch(ShellEvent::TrimMemory { level: 15 }).expect("dispatch");
        assert_eq!(discarded_views(&commands), ["b"], "a suspended applet's tab left last may go");
    }

    #[test]
    fn shown_pages_are_discarded_oldest_first() {
        let mut host = started_host(true);
        let session = host.session_mut(APPLET).expect("session");
        session.set_active(Some("c".into()), 100);
        session.set_active(Some("b".into()), 200);
        session.set_active(Some("a".into()), 300);
        assert_eq!(host.discard_first(1_000), 1, "one shown page when none was never shown");
        assert_eq!(discarded_views(&host.out), ["c"], "the one seen longest ago");
        let mut host = started_host(true);
        let session = host.session_mut(APPLET).expect("session");
        session.set_active(Some("c".into()), 100);
        session.set_active(Some("a".into()), 200);
        session.set_active(Some("b".into()), 300);
        session.suspended_at_ms = Some(1_000);
        assert_eq!(host.discard_idle(1_000), 2);
        assert_eq!(discarded_views(&host.out), ["c", "a"], "the one seen longest ago first");
    }
}
