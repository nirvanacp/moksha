//! Durable authorization for an external effect. The only path returning a
//! grant is a committed insert. A lost response cannot reissue it.
use moksha_contracts::{generated::FailureCode as Fault, wire};
use rusqlite::{Connection, OptionalExtension, TransactionBehavior, params};
use serde::Deserialize;
use serde_json::{Value, json};
use std::path::Path;

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct Identity {
    app: String,
    owner: String,
    resource: String,
    submission: String,
    attempt: String,
    lease: String,
    before_revision: String,
}
#[derive(Deserialize)]
#[serde(tag = "kind", rename_all = "camelCase", deny_unknown_fields)]
enum Transition {
    Grant,
    Lookup,
    CancelBeforeInput,
    Interrupted,
    Consume,
    Evidence {
        source: Source,
        revision: String,
        accepted: bool,
    },
}
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
enum Source {
    SiteOutcome,
    IndependentRead,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Request {
    identity: Identity,
    transition: Transition,
}

fn storage(_: rusqlite::Error) -> Fault {
    Fault::ServiceFailure
}
fn bounded(s: &str) -> bool {
    !s.is_empty()
        && s.len() <= 160
        && s.bytes()
            .all(|b| b.is_ascii_alphanumeric() || b"-_.".contains(&b))
}
fn revision(s: &str) -> Result<u64, Fault> {
    let n = s.parse::<u64>().map_err(|_| Fault::InvalidInput)?;
    if n.to_string() != s {
        return Err(Fault::InvalidInput);
    }
    Ok(n)
}

fn run(db: &mut Connection, request: Request, process: &str) -> Result<Value, Fault> {
    let Request {
        identity: i,
        transition,
    } = request;
    if ![
        &i.app,
        &i.owner,
        &i.resource,
        &i.submission,
        &i.attempt,
        &i.lease,
    ]
    .iter()
    .all(|s| bounded(s))
    {
        return Err(Fault::InvalidInput);
    }
    let before = revision(&i.before_revision)?;
    let tx = db
        .transaction_with_behavior(TransactionBehavior::Immediate)
        .map_err(storage)?;
    tx.execute_batch("CREATE TABLE IF NOT EXISTS grants(
        app TEXT NOT NULL,owner TEXT NOT NULL,resource TEXT NOT NULL,submission TEXT NOT NULL,
        attempt TEXT NOT NULL,process TEXT NOT NULL,lease TEXT NOT NULL,before_revision TEXT NOT NULL,
        state TEXT NOT NULL,consumed INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY(app,owner,submission),UNIQUE(app,owner,attempt));
        CREATE TABLE IF NOT EXISTS spent(
            app TEXT NOT NULL,owner TEXT NOT NULL,submission TEXT NOT NULL,attempt TEXT NOT NULL,
            resource TEXT NOT NULL,base TEXT NOT NULL,state TEXT NOT NULL,
            PRIMARY KEY(app,owner,submission),UNIQUE(app,owner,attempt)) WITHOUT ROWID;
        CREATE INDEX IF NOT EXISTS outstanding ON grants(app,owner);
        CREATE INDEX IF NOT EXISTS unsettled ON grants(app,state);
        CREATE INDEX IF NOT EXISTS blocking ON grants(app,owner,resource,state,consumed);").map_err(storage)?;
    tx.execute(
        "UPDATE grants SET state='uncertain' WHERE app=? AND state='dispatched' AND process<>?",
        params![i.app, process],
    )
    .map_err(storage)?;
    let existing = tx
        .query_row(
            "SELECT resource,attempt,lease,before_revision,state,consumed FROM grants
        WHERE app=? AND owner=? AND submission=?",
            params![i.app, i.owner, i.submission],
            |row| {
                Ok((
                    row.get::<_, String>(0)?,
                    row.get::<_, String>(1)?,
                    row.get::<_, String>(2)?,
                    row.get::<_, String>(3)?,
                    row.get::<_, String>(4)?,
                    row.get::<_, bool>(5)?,
                ))
            },
        )
        .optional()
        .map_err(storage)?;
    let mut execute = false;
    let status = if let Some((resource, attempt, lease, base, mut state, consumed)) = existing {
        if resource != i.resource || attempt != i.attempt || base != i.before_revision {
            return Err(Fault::Conflict);
        }
        if consumed {
            return Err(Fault::Conflict);
        }
        let owned = lease == i.lease;
        match transition {
            Transition::Grant | Transition::Lookup => {}
            Transition::CancelBeforeInput if owned && state == "dispatched" => {
                state = "cancelled".into()
            }
            Transition::Interrupted if owned && state == "dispatched" => state = "uncertain".into(),
            Transition::Evidence {
                source,
                revision: observed,
                accepted,
            } if (owned && state == "dispatched")
                || (state == "uncertain" && matches!(source, Source::IndependentRead)) =>
            {
                if revision(&observed)? <= before {
                    return Err(Fault::OutOfSync);
                }
                state = if accepted { "confirmed" } else { "rejected" }.into();
            }
            Transition::Consume if state != "dispatched" => {
                // Remember both opaque IDs permanently. Evicting a marker would let
                // a delayed duplicate reissue a previously authorized effect.
                tx.execute(
                    "INSERT INTO spent(app,owner,submission,attempt,resource,base,state) VALUES(?,?,?,?,?,?,?)",
                    params![i.app, i.owner, i.submission, i.attempt, i.resource, i.before_revision, state],
                )
                .map_err(storage)?;
                tx.execute(
                    "DELETE FROM grants WHERE app=? AND owner=? AND submission=? AND attempt=?",
                    params![i.app, i.owner, i.submission, i.attempt],
                )
                .map_err(storage)?;
                tx.commit().map_err(storage)?;
                return Ok(
                    json!({"execute":false,"receipt":{"submissionId":i.submission,"attemptId":i.attempt,"status":state}}),
                );
            }
            _ => return Err(Fault::Conflict),
        }
        tx.execute(
            "UPDATE grants SET state=? WHERE app=? AND owner=? AND submission=?",
            params![state, i.app, i.owner, i.submission],
        )
        .map_err(storage)?;
        state
    } else {
        let spent: bool = tx
            .query_row(
                "SELECT EXISTS(SELECT 1 FROM spent WHERE app=? AND owner=? AND submission=?)
            OR EXISTS(SELECT 1 FROM spent WHERE app=? AND owner=? AND attempt=?)",
                params![i.app, i.owner, i.submission, i.app, i.owner, i.attempt],
                |row| row.get(0),
            )
            .map_err(storage)?;
        if spent {
            // A lost consume reply is safe to replay only for the exact reviewed action.
            if matches!(transition, Transition::Consume) {
                let status:String = tx.query_row("SELECT state FROM spent
                    WHERE app=? AND owner=? AND submission=? AND attempt=? AND resource=? AND base=?",
                    params![i.app,i.owner,i.submission,i.attempt,i.resource,i.before_revision],
                    |row| row.get(0)).optional().map_err(storage)?.ok_or(Fault::Conflict)?;
                tx.commit().map_err(storage)?;
                return Ok(
                    json!({"execute":false,"receipt":{"submissionId":i.submission,"attemptId":i.attempt,"status":status}}),
                );
            }
            return Err(Fault::Conflict);
        }
        if matches!(transition, Transition::Lookup) {
            tx.commit().map_err(storage)?;
            return Ok(json!({"execute":false,"receipt":null}));
        }
        if !matches!(transition, Transition::Grant) {
            return Err(Fault::MissingTarget);
        }
        let blocked: bool = tx
            .query_row(
                "SELECT EXISTS(SELECT 1 FROM grants WHERE app=? AND owner=? AND
            (attempt=? OR (resource=? AND consumed=0 AND state IN ('dispatched','uncertain'))))",
                params![i.app, i.owner, i.attempt, i.resource],
                |r| r.get(0),
            )
            .map_err(storage)?;
        if blocked {
            return Err(Fault::Conflict);
        }
        // Bound the review backlog separately. Never silently consume an unseen
        // result. Consuming reviewed receipts frees slots even at the limit.
        let full: bool = tx
            .query_row(
                "SELECT EXISTS(SELECT 1 FROM grants WHERE app=? AND owner=? LIMIT 1 OFFSET 4095)",
                params![i.app, i.owner],
                |row| row.get(0),
            )
            .map_err(storage)?;
        let (active, unresolved): (i64, i64) = tx
            .query_row(
                "SELECT count(*) FILTER(WHERE state='dispatched'),count(*)
             FROM grants WHERE app=? AND state IN ('dispatched','uncertain') AND consumed=0",
                [&i.app],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .map_err(storage)?;
        if full || active >= 64 || unresolved >= 256 {
            return Err(Fault::Overload);
        }
        tx.execute("INSERT INTO grants(app,owner,resource,submission,attempt,process,lease,before_revision,state)
            VALUES(?,?,?,?,?,?,?,?,'dispatched')",params![i.app,i.owner,i.resource,i.submission,i.attempt,process,i.lease,i.before_revision]).map_err(storage)?;
        execute = true;
        "dispatched".into()
    };
    tx.commit().map_err(storage)?;
    Ok(
        json!({"execute":execute,"receipt":{"submissionId":i.submission,"attemptId":i.attempt,"status":status}}),
    )
}

/// Called from the Android disk executor. Initialize a file once per process
/// before granting work. Interrupted grants survive, never executable again.
pub fn request(path: &Path, input: &str) -> String {
    let result = (|| {
        let value = wire::decode(input.as_bytes())?;
        let command: Request = serde_json::from_value(value).map_err(|_| Fault::InvalidInput)?;
        let mut db = Connection::open(path).map_err(storage)?;
        db.busy_timeout(std::time::Duration::from_secs(2))
            .map_err(storage)?;
        static PROCESS: std::sync::OnceLock<Result<String, Fault>> = std::sync::OnceLock::new();
        let process = PROCESS
            .get_or_init(crate::endpoints::token)
            .as_ref()
            .map_err(|f| *f)?;
        run(&mut db, command, process)
    })();
    result
        .unwrap_or_else(|code| json!({"transportError":code}))
        .to_string()
}
#[cfg(test)]
mod tests {
    use super::*;
    fn req(kind: Value) -> Request {
        serde_json::from_value(json!({"identity":{"app":"demo","owner":"user","resource":"submit","submission":"s","attempt":"a","lease":"l","beforeRevision":"3"},"transition":kind})).unwrap()
    }
    #[test]
    fn settled_actions_leave_capacity_and_consumed_ids_never_regrant() {
        let mut db = Connection::open_in_memory().unwrap();
        let command = |n: u32, op: Value| {
            let mut request = req(op);
            request.identity.submission = format!("s{n}");
            request.identity.attempt = format!("a{n}");
            request
        };
        for n in 0..300 {
            let grant = command(n, json!({"kind":"grant"}));
            assert_eq!(run(&mut db, grant, "p").unwrap()["execute"], true);
            run(&mut db,command(n,json!({"kind":"evidence","source":"siteOutcome","revision":"4","accepted":true})),"p").unwrap();
        }
        db.execute_batch("WITH RECURSIVE seq(n) AS (VALUES(300) UNION ALL SELECT n+1 FROM seq WHERE n<4095)
            INSERT INTO grants SELECT app,owner,resource,'extra-s'||n,'extra-a'||n,process,lease,before_revision,state,consumed
            FROM (SELECT * FROM grants LIMIT 1),seq;").unwrap();
        assert_eq!(
            run(&mut db, command(4096, json!({"kind":"grant"})), "p"),
            Err(Fault::Overload)
        );
        run(&mut db, command(0, json!({"kind":"consume"})), "p").unwrap();
        assert_eq!(
            run(&mut db, command(4096, json!({"kind":"grant"})), "p").unwrap()["execute"],
            true
        );
        db.execute(
            "DELETE FROM grants WHERE submission LIKE 'extra-s%' OR state='dispatched'",
            [],
        )
        .unwrap();
        for n in 0..300 {
            run(&mut db, command(n, json!({"kind":"consume"})), "p").unwrap();
        }
        assert_eq!(
            db.query_row("SELECT count(*) FROM grants", [], |row| row
                .get::<_, i64>(0))
                .unwrap(),
            0
        );
        for (a, b) in [(1, 301), (301, 1), (1, 1)] {
            let mut grant = command(a, json!({"kind":"grant"}));
            grant.identity.attempt = format!("a{b}");
            assert_eq!(run(&mut db, grant, "restarted"), Err(Fault::Conflict));
        }
    }
    #[test]
    fn lost_reply_and_restart_never_regrant() {
        let mut db = Connection::open_in_memory().unwrap();
        let grant = || req(json!({"kind":"grant"}));
        assert_eq!(run(&mut db, grant(), "one").unwrap()["execute"], true);
        assert_eq!(run(&mut db, grant(), "one").unwrap()["execute"], false);
        let reply = run(&mut db, grant(), "two").unwrap();
        assert_eq!(reply["execute"], false);
        assert_eq!(reply["receipt"]["status"], "uncertain");
        let mut next = grant();
        next.identity.submission = "next".into();
        next.identity.attempt = "next".into();
        assert_eq!(run(&mut db, next, "two"), Err(Fault::Conflict));
        let evidence = |source: &str, revision: &str| {
            req(json!({"kind":"evidence","source":source,"revision":revision,"accepted":true}))
        };
        assert_eq!(
            run(&mut db, evidence("siteOutcome", "4"), "two"),
            Err(Fault::Conflict)
        );
        assert_eq!(
            run(&mut db, evidence("independentRead", "3"), "two"),
            Err(Fault::OutOfSync)
        );
        assert_eq!(
            run(&mut db, evidence("independentRead", "4"), "two").unwrap()["receipt"]["status"],
            "confirmed"
        );
        assert_eq!(
            run(&mut db, evidence("independentRead", "5"), "two"),
            Err(Fault::Conflict)
        );
        let consumed = run(&mut db, req(json!({"kind":"consume"})), "two").unwrap();
        assert_eq!(
            run(&mut db, req(json!({"kind":"consume"})), "three").unwrap(),
            consumed
        );
        let mut wrong = req(json!({"kind":"consume"}));
        wrong.identity.resource = "other".into();
        assert_eq!(run(&mut db, wrong, "three"), Err(Fault::Conflict));
        assert_eq!(run(&mut db, grant(), "two"), Err(Fault::Conflict));
    }

    #[test]
    fn wrong_identity_and_lease_cannot_settle() {
        let mut db = Connection::open_in_memory().unwrap();
        run(&mut db, req(json!({"kind":"grant"})), "one").unwrap();
        let cancel = || req(json!({"kind":"cancelBeforeInput"}));
        let mut wrong = cancel();
        wrong.identity.attempt = "other".into();
        assert_eq!(run(&mut db, wrong, "one"), Err(Fault::Conflict));
        let mut wrong = cancel();
        wrong.identity.lease = "other".into();
        assert_eq!(run(&mut db, wrong, "one"), Err(Fault::Conflict));
        let mut wrong = req(json!({"kind":"lookup"}));
        wrong.identity.owner = "other".into();
        assert!(run(&mut db, wrong, "one").unwrap()["receipt"].is_null());
        assert_eq!(
            run(&mut db, cancel(), "one").unwrap()["receipt"]["status"],
            "cancelled"
        );
    }
}
