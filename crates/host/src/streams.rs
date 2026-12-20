//! Renderer credit and row delivery. Browser commands are reachable only via
//! the trusted driver, never through renderer operations.
use crate::rowstore::{Change, Table};
use moksha_contracts::generated::{
    Bounds, CONTRACT, FailureCode as Fault, MAX_BYTES, Observe, Operation,
};
use serde::Deserialize;
use serde_json::{Value, json};
use std::collections::{BTreeMap, HashMap};

const MAX_STREAMS: usize = 32;
const MAX_RESIDENT: usize = 8 * 1024 * 1024;
pub(crate) const ACK_MS: u64 = 2000;
const MAX_RETRIES: u8 = 3;

#[derive(Default)]
pub struct Streams {
    live: HashMap<String, Stream>,
    serial: u64,
    owners: HashMap<String, u64>,
}
struct Pending {
    sequence: u64,
    revision: u64,
    deadline: u64,
}

struct Stream {
    observation: Observe,
    lifetime: String,
    table: Table,
    scope: Option<(u64, u64)>,
    sequence: u64,
    offset: usize,
    dirty: bool,
    retries: u8,
    pending: Option<Pending>,
    deferred: Option<Pending>,
    updated: u64,
    owner: u64,
}

#[derive(Deserialize)]
#[serde(
    tag = "kind",
    rename_all = "camelCase",
    rename_all_fields = "camelCase",
    deny_unknown_fields
)]
pub enum Driver {
    Publish {
        subscription_id: String,
        lifetime: String,
        change: Change,
        #[serde(default)]
        defer: bool,
    },
    Drain {
        subscription_id: String,
        lifetime: String,
    },
}

fn range_ok(b: &Bounds) -> bool {
    b.end >= b.start && b.end - b.start <= 256
}

impl Stream {
    fn invalidate(&mut self) {
        self.table = Default::default();
        self.scope = None;
        self.pending = None;
        self.deferred = None;
        self.offset = 0;
        self.dirty = false;
        self.retries = 0;
    }
}

impl Streams {
    /// The trusted account reader owns this transition. Old tickets are
    /// retired, even when the new owner has the same account name.
    pub fn owner(&mut self, context: &str, epoch: u64) {
        if epoch == 0 {
            self.owners.remove(context);
        } else {
            self.owners.insert(context.to_owned(), epoch);
        }
        self.live.retain(|_, s| {
            s.observation.query.context != context || s.owner == 0 || s.owner == epoch
        });
    }

    pub fn reader(&self, context: &str, data: &Value) -> Result<String, Fault> {
        let id = data["subscriptionId"].as_str().ok_or(Fault::InvalidInput)?;
        let stream = self.live.get(id).ok_or(Fault::ContextReplaced)?;
        let q = &stream.observation.query;
        if q.context != context || data["lifetime"] != stream.lifetime {
            return Err(Fault::ContextReplaced);
        }
        let mut spec = json!({"reader":q.feed, "args":q.arguments});
        if stream.owner != 0 {
            spec["ownerEpoch"] = json!(stream.owner.to_string());
        }
        Ok(spec.to_string())
    }

    pub fn observe(
        &mut self,
        body: &Value,
        declarations: &BTreeMap<String, Value>,
    ) -> Result<Value, Fault> {
        let observation: Observe =
            serde_json::from_value(body.clone()).map_err(|_| Fault::InvalidInput)?;
        let q = &observation.query;
        let declaration = declarations.get(&q.feed).ok_or(Fault::MissingTarget)?;
        let policy = declaration
            .get("cache")
            .and_then(Value::as_str)
            .unwrap_or("memory");
        if declaration["context"] != q.context || q.cache != policy {
            return Err(Fault::PermissionDenied);
        }
        let owner = match policy {
            "memory" | "public" if q.owner_scope == policy => 0,
            "private" if q.owner_scope == "account" => {
                *self.owners.get(&q.context).ok_or(Fault::OwnerChanged)?
            }
            _ => return Err(Fault::PermissionDenied),
        };
        if !range_ok(&observation.range) || q.projection.len() > 128 {
            return Err(Fault::InvalidInput);
        }
        if self.live.len() >= MAX_STREAMS {
            return Err(Fault::Overload);
        }
        self.serial += 1;
        let id = self.serial.to_string();
        let lifetime = crate::endpoints::token()?;
        let response = json!({"subscriptionId":id,"lifetime":lifetime});
        self.live.insert(
            id,
            Stream {
                observation,
                lifetime,
                table: Default::default(),
                scope: None,
                sequence: 0,
                offset: 0,
                dirty: false,
                retries: 0,
                pending: None,
                deferred: None,
                updated: 0,
                owner,
            },
        );
        Ok(response)
    }

    pub fn control(&mut self, op: Operation, body: &Value) -> Result<Value, Fault> {
        let id = body["subscriptionId"].as_str().ok_or(Fault::InvalidInput)?;
        let stream = self.live.get_mut(id).ok_or(Fault::ContextReplaced)?;
        if body["lifetime"] != stream.lifetime {
            return Err(Fault::ContextReplaced);
        }
        match op {
            // The transport returns the watermark. SDK completion waits for a
            // committed live snapshot strictly newer than this revision.
            Operation::Refresh => {
                if stream.scope.is_none() {
                    return Err(Fault::ContextReplaced);
                }
                return Ok(json!({"revision":stream.table.revision().to_string()}));
            }
            Operation::Unsubscribe => {
                self.live.remove(id);
            }
            Operation::Acknowledge => {
                let matches = |p: &Pending| {
                    body["sequence"]
                        .as_str()
                        .and_then(|v| v.parse::<u64>().ok())
                        == Some(p.sequence)
                        && body["revision"]
                            .as_str()
                            .and_then(|v| v.parse::<u64>().ok())
                            == Some(p.revision)
                };
                if stream.deferred.as_ref().is_some_and(matches) {
                    // An acknowledgement from before suspension must never release newer credit.
                    stream.deferred = None;
                    return Ok(json!({}));
                }
                if !stream.pending.as_ref().is_some_and(matches) {
                    return Err(Fault::OutOfSync);
                }
                stream.pending = None;
                stream.retries = 0;
            }
            Operation::SetVisibleRange => {
                let range: Bounds = serde_json::from_value(body["range"].clone())
                    .map_err(|_| Fault::InvalidInput)?;
                if !range_ok(&range) {
                    return Err(Fault::InvalidInput);
                }
                let old = &stream.observation.range;
                if (range.start, range.end) != (old.start, old.end) {
                    stream.observation.range = range;
                    stream.offset = 0;
                    stream.dirty = true;
                }
            }
            _ => return Err(Fault::Unavailable),
        }
        Ok(json!({}))
    }

    pub fn invalidate(&mut self, context: &str) {
        self.owner(context, 0);
        for s in self
            .live
            .values_mut()
            .filter(|s| s.observation.query.context == context)
        {
            s.invalidate();
        }
    }

    pub fn drive(
        &mut self,
        driver: Driver,
        context: &str,
        scope: (u64, u64),
        session: &str,
        now: u64,
    ) -> Result<String, Fault> {
        let (id, lifetime, update, defer) = match driver {
            Driver::Publish {
                subscription_id,
                lifetime,
                change,
                defer,
            } => (subscription_id, lifetime, Some(change), defer),
            Driver::Drain {
                subscription_id,
                lifetime,
            } => (subscription_id, lifetime, None, false),
        };
        let used: usize = self.live.values().map(|s| s.table.bytes()).sum();
        let s = self.live.get_mut(&id).ok_or(Fault::ContextReplaced)?;
        if s.lifetime != lifetime || s.observation.query.context != context {
            return Err(Fault::ContextReplaced);
        }
        let published = update.is_some();
        if let Some(change) = update {
            if scope != (change.generation, change.turn) {
                return Err(Fault::ContextReplaced);
            }
            if let Err(error) = s.table.apply(change, MAX_RESIDENT - used + s.table.bytes()) {
                s.invalidate();
                return Err(error);
            }
            s.updated = now;
            s.scope = Some(scope);
            s.dirty = true;
            s.offset = 0;
        }
        if s.scope != Some(scope) {
            return Err(Fault::ContextReplaced);
        }
        if defer {
            // No frame was handed to a renderer. Resume with the latest full window.
            if s.pending.is_some() {
                s.deferred = s.pending.take();
            }
            s.retries = 0;
            return Ok("null".into());
        }
        if let Some(pending) = &s.pending {
            if pending.deadline > now {
                return Ok("null".into());
            }
            s.offset = 0;
            s.dirty = true;
            if s.retries >= MAX_RETRIES {
                s.pending = None;
                s.retries = 0;
                if !published {
                    return Err(Fault::Deadline);
                }
            } else {
                s.retries += 1;
            }
        }
        if !s.dirty {
            return Ok("null".into());
        }
        let batch = s.table.batch(
            &s.observation.range,
            s.offset,
            &s.observation.query.projection,
        )?;
        let revision = s.table.revision();
        let seq = s.sequence + 1;
        let mut body = json!({"subscriptionId":id,"context":context,"lifetime":lifetime,
            "generation":scope.0.to_string(),"turn":scope.1.to_string(),"ownerEpoch":s.owner.to_string(),
            "kind":"snapshot","sequence":seq.to_string(),"revision":revision.to_string(),
            "ageMs":now.saturating_sub(s.updated).to_string(),"complete":batch.complete,"truncated":batch.more,
            "start":batch.start,"total":batch.total,"offset":s.offset,
            "orderedIds":batch.ids,"upserts":batch.values,"removals":[]});
        let next = s.offset + batch.end - batch.start;
        if batch.more {
            body["continuation"] = json!(next.to_string());
        }
        let frame=json!({"contract":CONTRACT,"kind":"event","session":session,"id":format!("{id}/{seq}"),"operation":"feed","stream":id,"lifetime":lifetime,"body":body}).to_string();
        if frame.len() > MAX_BYTES {
            return Err(Fault::Overload);
        }
        s.sequence = seq;
        s.dirty = batch.more;
        s.offset = next;
        s.pending = Some(Pending {
            revision,
            sequence: seq,
            deadline: now.saturating_add(ACK_MS),
        });
        Ok(frame)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use moksha_contracts::wire::decode_frame;
    #[test]
    fn coalesces_revisions_and_recovers_lost_credit() {
        let mut streams = Streams::default();
        let declarations = BTreeMap::from([("items".into(), json!({"context":"main"}))]);
        let sub=streams.observe(&json!({"query":{"context":"main","feed":"items","arguments":{},"ownerScope":"memory","projection":[],"cache":"memory"},"range":{"start":0,"end":1}}),&declarations).unwrap();
        let input = |revision: u64| {
            let mut driver = sub.clone();
            driver["kind"] = json!("drain");
            if revision != 0 {
                driver["kind"] = json!("publish");
                driver["change"] = json!({"generation":1,"turn":2,"revision":revision,"order":["a"],"upserts":{"a":revision}});
            }
            serde_json::from_value(driver).unwrap()
        };
        let drive = |s: &mut Streams, revision, now| {
            s.drive(input(revision), "main", (1, 2), "session", now)
        };
        let initial = drive(&mut streams, 1, 0).unwrap();
        decode_frame(initial.as_bytes()).unwrap();
        assert_eq!(drive(&mut streams, 2, 1).unwrap(), "null");
        assert_eq!(drive(&mut streams, 3, 2).unwrap(), "null");
        let mut ack = sub.clone();
        ack["sequence"] = json!("1");
        ack["revision"] = json!("2");
        assert_eq!(
            streams.control(Operation::Acknowledge, &ack),
            Err(Fault::OutOfSync)
        );
        ack["revision"] = json!("1");
        streams.control(Operation::Acknowledge, &ack).unwrap();
        let latest = drive(&mut streams, 0, 3).unwrap();
        assert_eq!(
            decode_frame(latest.as_bytes()).unwrap()["body"]["upserts"]["a"],
            3
        );
        for n in 1..=MAX_RETRIES {
            let retry = drive(&mut streams, 0, 3 + n as u64 * ACK_MS).unwrap();
            assert_eq!(
                decode_frame(retry.as_bytes()).unwrap()["body"]["sequence"],
                (n + 2).to_string()
            );
        }
        assert_eq!(drive(&mut streams, 0, 20000), Err(Fault::Deadline));
        let recovered = drive(&mut streams, 4, 20001).unwrap();
        assert_eq!(
            decode_frame(recovered.as_bytes()).unwrap()["body"]["revision"],
            "4"
        );
        streams.invalidate("main");
        assert_eq!(drive(&mut streams, 0, 20001), Err(Fault::ContextReplaced));
        streams.control(Operation::Unsubscribe, &sub).unwrap();
        assert!(streams.live.is_empty());
    }
}
