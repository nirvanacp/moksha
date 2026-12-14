//! Admission for ordered watch updates. Cursors belong to a subscription, never to a URL.
use hacklet_contracts::EmitKind;

#[derive(Default)]
pub struct Cursor {
    position: Option<(u64, u64, u64)>,
    needs_snapshot: bool,
}

pub enum Admission { Accept, Ignore, Resync }

impl Cursor {
    pub fn admit(&mut self, generation: u64, turn: u64, seq: u64, kind: EmitKind) -> Admission {
        if let Some((doc, view, last)) = self.position {
            if (generation, turn) < (doc, view) || (generation == doc && turn == view && seq <= last) {
                return Admission::Ignore;
            }
            if kind == EmitKind::Patch && ((doc, view) != (generation, turn) || last.checked_add(1) != Some(seq)) {
                return self.invalidate();
            }
        } else if kind == EmitKind::Patch {
            return self.invalidate();
        }
        if kind == EmitKind::Patch && self.needs_snapshot {
            return Admission::Ignore;
        }
        self.position = Some((generation, turn, seq));
        if kind == EmitKind::Snapshot {
            self.needs_snapshot = false;
        }
        Admission::Accept
    }

    pub fn invalidate(&mut self) -> Admission {
        if std::mem::replace(&mut self.needs_snapshot, true) { Admission::Ignore } else { Admission::Resync }
    }
}

/// One in flight and at most one small successor per subscription. Two
/// dependent changes need a fresh snapshot. A snapshot supersedes either.
#[derive(Default)]
pub struct Delivery {
    pending: Option<(u64, u64, u64)>,
    next: Option<(u64, EmitKind, String)>,
    changed: bool,
    deadline: Option<u64>,
    retries: usize,
}

pub enum Ack { Idle, Forward(EmitKind, String), Refresh }

pub enum Recovery { Refresh, Stale }

impl Delivery {
    const ACK_MS: u64 = 2000;
    const MAX_REFRESHES: usize = 3;

    pub fn send(&mut self, generation: u64, turn: u64, seq: u64, kind: EmitKind, payload: String, now: u64) -> Option<String> {
        if let Some((doc, view, _)) = self.pending {
            if (doc, view) == (generation, turn) {
                let independent = kind == EmitKind::Snapshot || !self.changed;
                self.next = (independent && payload.len() <= 32 * 1024).then_some((seq, kind, payload));
                self.changed = true;
                return None;
            }
            *self = Self::default();
        }
        self.pending = Some((generation, turn, seq));
        self.deadline = Some(now + Self::ACK_MS);
        Some(payload)
    }

    pub fn pending(&self, generation: u64, turn: u64, seq: u64) -> bool {
        self.pending == Some((generation, turn, seq))
    }

    pub fn acknowledge(&mut self, generation: u64, turn: u64, seq: u64, now: u64) -> Ack {
        if self.pending != Some((generation, turn, seq)) { return Ack::Idle; }
        let old = std::mem::take(self);
        if let Some((next, kind, payload)) = old.next {
            self.pending = Some((generation, turn, next));
            self.deadline = Some(now + Self::ACK_MS);
            return Ack::Forward(kind, payload);
        }
        if old.changed { return Ack::Refresh; }
        Ack::Idle
    }

    pub fn expire(&mut self, now: u64) -> Option<Recovery> {
        if now < self.deadline? { return None; }
        self.pending = None;
        self.next = None;
        self.changed = false;
        self.retries += 1;
        // Only an actual dispatch starts an acknowledgement clock.
        self.deadline = None;
        if self.retries <= Self::MAX_REFRESHES {
            Some(Recovery::Refresh)
        } else {
            *self = Self::default();
            Some(Recovery::Stale)
        }
    }
}

// A subscription owns a single, volatile entity table. Queued worker jobs hold
// their own Arc so revocation cannot populate a replacement subscription.
use hacklet_contracts::ShellEvent;
use serde_json::{Value, Map};
use std::sync::{Arc, Mutex};

#[derive(Clone, Default)]
pub struct Window(Arc<Mutex<Rows>>);

#[derive(Default)]
struct Rows {
    at: Option<(u64, u64, u64)>,
    order: Vec<String>,
    entities: Map<String, Value>,
    sizes: std::collections::HashMap<String, usize>,
    bytes: usize,
    visible: std::collections::HashSet<String>,
}

impl Window {
    pub fn read(&self, at: (u64, u64, u64), start: usize, end: usize, offset: usize) -> Option<Value> {
        // Never wait behind a page normalization job on the shell thread.
        let mut rows = self.0.try_lock().ok()?;
        if rows.at != Some(at) || start >= end || end - start > 80 || offset >= end - start || end > rows.order.len() { return None; }
        let mut records = Map::new();
        let mut bytes = 0;
        for key in &rows.order[start + offset..end] {
            bytes += rows.sizes.get(key)?;
            if bytes > 256 * 1024 { break; }
            records.insert(key.clone(), rows.entities.get(key)?.clone());
        }
        // Each chunk belongs to the same desired interval. A patch between
        // chunks advances the revision and invalidates the entire read.
        rows.visible = rows.order[start..end].iter().cloned().collect();
        Some(Value::Object(records))
    }

    pub fn project(&self, event: &mut ShellEvent) {
        let ShellEvent::ProjectionReady { generation, turn, seq, kind, payload, .. } = event else { return };
        let Ok(mut envelope) = serde_json::from_str::<Value>(payload) else { return };
        let Some(body) = envelope.pointer_mut("/data/data").and_then(Value::as_object_mut) else { return };
        let mut rows = self.0.lock().unwrap_or_else(|e| e.into_inner());
        let at = (*generation, *turn, *seq);
        if *kind == EmitKind::Snapshot {
            *rows = Rows::default();
            if !body.get("order").is_some_and(Value::is_array) { return; }
        } else if rows.at != Some((*generation, *turn, seq.saturating_sub(1))) {
            return;
        }
        rows.at = Some(at);
        if let Some(order) = body.get("order").and_then(Value::as_array) {
            rows.order = order.iter().filter_map(|v| v.as_str().map(String::from)).collect();
        }
        if let Some(remove) = body.get("remove").and_then(Value::as_array) {
            for key in remove.iter().filter_map(Value::as_str) {
                rows.entities.remove(key);
                rows.visible.remove(key);
                let old = rows.sizes.remove(key).unwrap_or(0);
                rows.bytes -= old;
            }
        }
        let field = if *kind == EmitKind::Snapshot { "records" } else { "upsert" };
        if let Some(changes) = body.get_mut(field).and_then(Value::as_object_mut) {
            let mut outgoing = Map::new();
            if *kind == EmitKind::Snapshot {
                rows.visible = rows.order.iter().take(24).cloned().collect();
            }
            for (key, value) in std::mem::take(changes) {
                let size = key.len() + serde_json::to_vec(&value).map_or(usize::MAX, |v| v.len());
                let old = rows.sizes.insert(key.clone(), size).unwrap_or(0);
                rows.bytes = (rows.bytes - old).saturating_add(size);
                if rows.visible.contains(&key) { outgoing.insert(key.clone(), value.clone()); }
                rows.entities.insert(key, value);
            }
            *changes = outgoing;
        }
        if rows.bytes > 2 * 1024 * 1024 || rows.order.len() > 4096 || rows.entities.len() > 4096 {
            *rows = Rows::default();
            *kind = EmitKind::Status;
            envelope["data"]["kind"] = Value::from("status");
            envelope["data"]["data"] = serde_json::json!({"status":"error","error":{"code":"PAGE_TOO_LARGE","message":"List exceeded the range budget"}});
        } else {
            envelope["data"]["windowed"] = Value::Bool(true);
        }
        *payload = envelope.to_string();
    }
}
