//! Bounded, atomic collection updates. The ordering vector owns membership,
//! while immutable records can be shared by successive projections.
use moksha_contracts::generated::{Bounds, FailureCode as Fault, MAX_BYTES};
use serde::Deserialize;
use serde_json::{Map, Value};
use std::{
    collections::{BTreeMap, HashSet},
    sync::Arc,
};

const MAX_ROWS: usize = 16384;
const MAX_TABLE: usize = 8 * 1024 * 1024;
const MAX_VIEWPORT: usize = 256;
const FRAME_RESERVE: usize = 4096;

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Change {
    pub generation: u64,
    pub turn: u64,
    pub revision: u64,
    pub base_revision: Option<u64>,
    pub order: Option<Vec<String>>,
    #[serde(default)]
    pub upserts: BTreeMap<String, Value>,
    #[serde(default)]
    pub removals: Vec<String>,
    #[serde(default)]
    pub partial: bool,
    #[serde(default)]
    pub complete: bool,
}

struct Row {
    value: Value,
    bytes: usize,
}

#[derive(Default)]
pub struct Table {
    revision: u64,
    order: Vec<String>,
    records: BTreeMap<String, Arc<Row>>,
    complete: bool,
    bytes: usize,
    gap: bool,
}

pub struct Batch {
    pub ids: Vec<String>,
    pub values: Map<String, Value>,
    pub start: usize,
    pub end: usize,
    pub total: usize,
    pub more: bool,
    pub complete: bool,
}

fn length<T: serde::Serialize + ?Sized>(v: &T) -> Result<usize, Fault> {
    serde_json::to_vec(v)
        .map(|b| b.len())
        .map_err(|_| Fault::InvalidInput)
}

fn valid(key: &str) -> bool {
    !key.is_empty() && key.chars().count() <= 256
}

fn updated(
    key: &str,
    old: Option<&Arc<Row>>,
    value: Value,
    partial: bool,
) -> Result<Arc<Row>, Fault> {
    let value = if partial {
        let mut fields = old
            .and_then(|r| r.value.as_object())
            .cloned()
            .ok_or(Fault::OutOfSync)?;
        let Value::Object(patch) = value else {
            return Err(Fault::InvalidInput);
        };
        fields.extend(patch);
        Value::Object(fields)
    } else {
        value
    };
    let size = length(&value)? + 2 * length(key)? + 4;
    if size > MAX_BYTES - FRAME_RESERVE {
        return Err(Fault::Overload);
    }
    Ok(Arc::new(Row { value, bytes: size }))
}

impl Table {
    pub fn revision(&self) -> u64 {
        self.revision
    }
    pub fn bytes(&self) -> usize {
        self.bytes
    }
    pub fn apply(&mut self, change: Change, budget: usize) -> Result<(), Fault> {
        if change.revision <= self.revision {
            return Err(Fault::Conflict);
        }
        let snapshot = change.base_revision.is_none();
        if !snapshot
            && (self.gap || self.revision == 0 || change.base_revision != Some(self.revision))
        {
            self.gap = true;
            return Err(Fault::OutOfSync);
        }
        if snapshot && (change.order.is_none() || !change.removals.is_empty() || change.partial) {
            return Err(Fault::InvalidInput);
        }
        // Validate all changes before publishing any of them. A field edit
        // should touch only the edited records, even for a large scrollback.
        if !snapshot && change.order.is_none() && change.removals.is_empty() {
            let mut pending = Vec::with_capacity(change.upserts.len());
            let mut bytes = self.bytes;
            for (key, value) in change.upserts {
                let old = self.records.get(&key).ok_or(Fault::OutOfSync)?;
                let row = updated(&key, Some(old), value, change.partial)?;
                bytes = bytes - old.bytes + row.bytes;
                pending.push((key, row));
            }
            if bytes > MAX_TABLE.min(budget) {
                return Err(Fault::Overload);
            }
            for (key, row) in pending {
                self.records.insert(key, row);
            }
            self.bytes = bytes;
            self.revision = change.revision;
            self.complete = change.complete;
            return Ok(());
        }
        let removed: HashSet<_> = change.removals.iter().collect();
        if removed.len() != change.removals.len()
            || removed
                .iter()
                .any(|k| !valid(k) || change.upserts.contains_key(*k))
        {
            return Err(Fault::InvalidInput);
        }
        let order = change.order.unwrap_or_else(|| {
            self.order
                .iter()
                .filter(|k| !removed.contains(k))
                .cloned()
                .collect()
        });
        if order.len() > MAX_ROWS {
            return Err(Fault::Overload);
        }
        let mut bytes = length(&order)?;
        let mut records = BTreeMap::new();
        let mut updates = change.upserts;
        for key in &order {
            if !valid(key) || removed.contains(key) || records.contains_key(key) {
                return Err(Fault::InvalidInput);
            }
            let old = if snapshot {
                None
            } else {
                self.records.get(key)
            };
            let row = match updates.remove(key) {
                None => old.cloned().ok_or(Fault::OutOfSync)?,
                Some(value) => updated(key, old, value, change.partial)?,
            };
            bytes += row.bytes;
            if bytes > MAX_TABLE.min(budget) {
                return Err(Fault::Overload);
            }
            records.insert(key.clone(), row);
        }
        if !updates.is_empty() {
            return Err(Fault::InvalidInput);
        }
        *self = Self {
            revision: change.revision,
            order,
            records,
            complete: change.complete,
            bytes,
            gap: false,
        };
        Ok(())
    }

    pub fn batch(
        &self,
        range: &Bounds,
        offset: usize,
        projection: &[String],
    ) -> Result<Batch, Fault> {
        if self.gap || self.revision == 0 {
            return Err(Fault::OutOfSync);
        }
        let width = range
            .end
            .checked_sub(range.start)
            .ok_or(Fault::InvalidInput)? as usize;
        if width > MAX_VIEWPORT {
            return Err(Fault::Overload);
        }
        let total = self.order.len();
        let left = (range.start as usize).saturating_sub(width).min(total);
        let right = (range.end as usize + width).min(total);
        let start = left
            .checked_add(offset)
            .filter(|s| *s <= right)
            .ok_or(Fault::OutOfSync)?;
        let mut values = Map::new();
        let mut ids = Vec::new();
        let mut remaining = MAX_BYTES - FRAME_RESERVE;
        for key in &self.order[start..right] {
            let row = &self.records[key];
            if row.bytes > remaining {
                break;
            }
            remaining -= row.bytes;
            let value = if projection.is_empty() {
                row.value.clone()
            } else {
                let fields = row.value.as_object().ok_or(Fault::InvalidInput)?;
                Value::Object(
                    projection
                        .iter()
                        .filter_map(|k| fields.get(k).map(|v| (k.clone(), v.clone())))
                        .collect(),
                )
            };
            ids.push(key.clone());
            values.insert(key.clone(), value);
        }
        let end = start + ids.len();
        Ok(Batch {
            ids,
            values,
            start,
            end,
            total,
            more: end < right,
            complete: self.complete,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    fn change(v: Value) -> Change {
        let mut v = v;
        v["generation"] = json!(1);
        v["turn"] = json!(1);
        serde_json::from_value(v).unwrap()
    }
    #[test]
    fn only_explicit_partial_updates_merge_and_bad_input_is_atomic() {
        let mut table = Table::default();
        let range = Bounds { start: 0, end: 2 };
        table
            .apply(
                change(json!({"revision":1,"order":["a","b"],"upserts":{"a":{"x":1,"y":2},"b":3}})),
                MAX_TABLE,
            )
            .unwrap();
        let invalid =
            change(json!({"revision":2,"baseRevision":1,"order":["a","a"],"upserts":{"a":4}}));
        assert_eq!(table.apply(invalid, MAX_TABLE), Err(Fault::InvalidInput));
        assert_eq!(table.revision(), 1);
        table.apply(change(json!({"revision":2,"baseRevision":1,"partial":true,"upserts":{"a":{"x":null}}})),MAX_TABLE).unwrap();
        let rows = table.batch(&range, 0, &[]).unwrap();
        assert_eq!(rows.values["a"], json!({"x":null,"y":2}));
        table
            .apply(
                change(
                    json!({"revision":3,"baseRevision":2,"upserts":{"a":{"x":1}},"removals":["b"]}),
                ),
                MAX_TABLE,
            )
            .unwrap();
        let rows = table.batch(&range, 0, &[]).unwrap();
        assert_eq!(rows.values["a"], json!({"x":1}));
        assert_eq!(rows.total, 1);
        assert_eq!(
            table.apply(change(json!({"revision":4,"baseRevision":1})), MAX_TABLE),
            Err(Fault::OutOfSync)
        );
        assert!(matches!(table.batch(&range, 0, &[]), Err(Fault::OutOfSync)));
        assert_eq!(
            table.apply(change(json!({"revision":5,"baseRevision":3})), MAX_TABLE),
            Err(Fault::OutOfSync)
        );
        table
            .apply(
                change(json!({"revision":6,"order":[],"upserts":{}})),
                MAX_TABLE,
            )
            .unwrap();
        assert_eq!(table.batch(&range, 0, &[]).unwrap().total, 0);
    }
    #[test]
    fn viewport_is_bounded_and_records_are_never_split() {
        let mut table = Table::default();
        let order: Vec<_> = (0..5000).map(|n| n.to_string()).collect();
        let updates: BTreeMap<_, _> = order
            .iter()
            .map(|key| (key.clone(), json!({"name":key,"body":"x".repeat(850)})))
            .collect();
        table
            .apply(
                Change {
                    generation: 1,
                    turn: 1,
                    revision: 1,
                    base_revision: None,
                    order: Some(order),
                    upserts: updates,
                    removals: vec![],
                    partial: false,
                    complete: true,
                },
                MAX_TABLE,
            )
            .unwrap();
        let range = Bounds {
            start: 2000,
            end: 2040,
        };
        let a = table.batch(&range, 0, &[]).unwrap();
        assert!(a.more);
        assert_eq!(a.start, 1960);
        assert!(length(&a.values).unwrap() < MAX_BYTES);
        let b = table.batch(&range, a.ids.len(), &["name".into()]).unwrap();
        assert_eq!(b.start, a.end);
        assert_eq!(b.end, 2080);
        assert!(!b.more);
        assert!(b.values.values().all(|v| v.get("body").is_none()));
        assert!(matches!(
            table.batch(&Bounds { start: 3, end: 1 }, 0, &[]),
            Err(Fault::InvalidInput)
        ));
        assert_eq!(
            table
                .batch(
                    &Bounds {
                        start: 8000,
                        end: 8002
                    },
                    0,
                    &[]
                )
                .unwrap()
                .ids
                .len(),
            0
        );
    }
}
