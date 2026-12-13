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
