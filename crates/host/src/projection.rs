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
    const DELAYS: [u64; 4] = [500, 1000, 2000, 2000];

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
        self.deadline = Some(now + Self::DELAYS[self.retries]);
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
            self.deadline = Some(now + Self::DELAYS[0]);
            return Ack::Forward(kind, payload);
        }
        if old.changed {
            self.deadline = Some(now + Self::DELAYS[0]);
            return Ack::Refresh;
        }
        Ack::Idle
    }

    pub fn expire(&mut self, now: u64) -> Option<Recovery> {
        if now < self.deadline? { return None; }
        self.pending = None;
        self.next = None;
        self.changed = false;
        self.retries += 1;
        if let Some(delay) = Self::DELAYS.get(self.retries) {
            self.deadline = Some(now + delay);
            Some(Recovery::Refresh)
        } else {
            *self = Self::default();
            Some(Recovery::Stale)
        }
    }
}
