//! Non-replayable receipts. Only the transaction that inserts a row can grant
//! execution. Losing the reply or restarting leaves an uncertain result.
use crate::storage::{StorageError, invalid, quota};
use hacklet_contracts::{ActionRecord, ActionTransition};
use rusqlite::{Connection, OptionalExtension, Transaction, params};
use serde_json::{Value, json};

type Result<T> = std::result::Result<T, StorageError>;

pub fn open(db: &Connection) -> Result<()> {
    db.execute_batch(
        "CREATE TABLE IF NOT EXISTS action_receipts (
        id INTEGER PRIMARY KEY AUTOINCREMENT, profile TEXT NOT NULL DEFAULT 'local',
        app TEXT NOT NULL, scope TEXT NOT NULL, field TEXT NOT NULL, lease TEXT NOT NULL,
        submission TEXT NOT NULL, seq INTEGER NOT NULL, desired INTEGER NOT NULL,
        state TEXT NOT NULL, consumed INTEGER NOT NULL DEFAULT 0,
        UNIQUE(profile, app, submission));
        CREATE INDEX IF NOT EXISTS action_field ON action_receipts(app,scope,field,id);",
    )?;
    // This worker opens the database once. No earlier foreground owns an executable attempt.
    db.execute(
        "UPDATE action_receipts SET state='unknown' WHERE state='dispatching'",
        [],
    )?;
    Ok(())
}

pub fn validate(r: &ActionRecord) -> Result<()> {
    if r.sequence == 0
        || r.sequence > 9_007_199_254_740_991
        || [&r.scope, &r.key, &r.submission].iter().any(|v| {
            v.is_empty()
                || v.len() > 160
                || !v
                    .bytes()
                    .all(|b| b.is_ascii_alphanumeric() || b"-_:.".contains(&b))
        })
    {
        return Err(invalid("Invalid action identity"));
    }
    Ok(())
}

pub fn transition(tx: &Transaction<'_>, app: &str, lease: &str, r: &ActionRecord) -> Result<Value> {
    use ActionTransition::*;
    let mut execute = false;
    tx.execute("UPDATE action_receipts SET state='unknown' WHERE app=?1 AND lease!=?2 AND state='dispatching'",params![app,lease])?;
    if matches!(r.transition, Lookup) {
        let mut query = tx.prepare(
            "SELECT id,submission,state,desired,seq FROM action_receipts
            WHERE app=?1 AND scope=?2 AND field=?3 AND consumed=0 ORDER BY id",
        )?;
        let receipts = query.query_map(params![app,r.scope,r.key], |row| {
            let id: i64 = row.get(0)?;
            let submission: String = row.get(1)?;
            let state: String = row.get(2)?;
            let desired: bool = row.get(3)?;
            Ok(json!({"id":id.to_string(),"submission":submission,"state":state,"desired":desired,"sequence":row.get::<_,i64>(4)?}))
        })?.collect::<rusqlite::Result<Vec<_>>>()?;
        return Ok(json!({"receipts":receipts}));
    }
    let existing = tx
        .query_row(
            "SELECT id,scope,field,lease,seq,desired,state FROM action_receipts
        WHERE app=?1 AND submission=?2",
            params![app, r.submission],
            |row| {
                Ok((
                    row.get::<_, i64>(0)?,
                    row.get::<_, String>(1)?,
                    row.get::<_, String>(2)?,
                    row.get::<_, String>(3)?,
                    row.get::<_, i64>(4)?,
                    row.get::<_, bool>(5)?,
                    row.get::<_, String>(6)?,
                ))
            },
        )
        .optional()?;
    let (id, state) = if let Some((id, scope, key, owner, seq, desired, state)) = existing {
        if scope != r.scope || key != r.key || desired != r.desired || seq != r.sequence as i64 {
            return Err(invalid("Submission identity conflict"));
        }
        let next = match r.transition {
            Begin => state.as_str(),
            Consume if state != "dispatching" => {
                tx.execute("UPDATE action_receipts SET consumed=1 WHERE id=?1", [id])?;
                state.as_str()
            }
            Confirm | Reject | Unknown if owner == lease && state == "dispatching" => {
                let next = match r.transition {
                    Confirm => "confirmed",
                    Reject => "rejected",
                    _ => "unknown",
                };
                tx.execute(
                    "UPDATE action_receipts SET state=?1 WHERE id=?2",
                    params![next, id],
                )?;
                next
            }
            _ => return Err(invalid("Action is not owned or already settled")),
        };
        (id, next.to_owned())
    } else {
        if !matches!(r.transition, Begin) {
            return Err(invalid("Unknown submission"));
        }

        tx.execute(
            "DELETE FROM action_receipts WHERE app=?1 AND consumed=1 AND lease!=?2",
            params![app, lease],
        )?;
        let (total,active,unread): (i64,i64,i64) = tx.query_row(
            "SELECT count(*),count(*) FILTER(WHERE state='dispatching'),count(*) FILTER(WHERE consumed=0)
            FROM action_receipts WHERE app=?1", [app], |row| Ok((row.get(0)?,row.get(1)?,row.get(2)?)))?;
        // Keep the same-lease replay fence intact until retirement. Only
        // unresolved work competes for the live-action budget.
        if total >= 16384 || active >= 64 || unread >= 256 {
            return Err(quota("Action journal full"));
        }
        let (last, blocked): (i64, bool) = tx.query_row(
            "SELECT coalesce(max(CASE WHEN lease=?4 THEN seq END),0),
             count(*) FILTER(WHERE consumed=0 AND state IN ('dispatching','unknown'))>0
             FROM action_receipts WHERE app=?1 AND scope=?2 AND field=?3",
            params![app, r.scope, r.key, lease],
            |row| Ok((row.get(0)?, row.get(1)?)),
        )?;
        if blocked {
            return Err(invalid("Check the previous action before trying again"));
        }
        execute = r.sequence as i64 > last;
        let state = if execute { "dispatching" } else { "superseded" };
        tx.execute(
            "INSERT INTO action_receipts(app,scope,field,lease,submission,seq,desired,state)
            VALUES (?1,?2,?3,?4,?5,?6,?7,?8)",
            params![
                app,
                r.scope,
                r.key,
                lease,
                r.submission,
                r.sequence as i64,
                r.desired,
                state
            ],
        )?;
        (tx.last_insert_rowid(), state.into())
    };
    Ok(json!({"id":id.to_string(),"state":state,"execute":execute}))
}
