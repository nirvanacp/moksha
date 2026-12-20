//! Link host-owned page watches to the current foreground document.
//! Only the driver knows the renderer lifetime. A page sees a watch name.
use crate::{
    endpoints::Endpoint,
    host::{Host, mono_ms},
    watches::WatchOptions,
};
use moksha_contracts::{EmitKind, Role, ViewRef, generated::FailureCode as Fault, wire};
use serde_json::{Value, json};

pub const PREFIX: &str = "mk:feed:";

pub struct Binding {
    pub applet: String,
    document: String,
    session: String,
    context: String,
    ticket: Value,
    revision: u64,
    complete: bool,
    retry: Option<u64>,
    resyncing: bool,
}

impl Host {
    pub fn web_request(
        &mut self,
        applet: &str,
        document: &str,
        raw: &str,
        started: u64,
    ) -> Result<String, Fault> {
        let now = mono_ms();
        let key = Endpoint::Document(document.into());
        let result = self.renderers.request(&key, raw, started);
        if !self.renderers.connected(&key) {
            self.drop_feeds(document);
        }
        let output = result?;
        let reply: Value = serde_json::from_str(&output).map_err(|_| Fault::InvalidInput)?;
        if reply["kind"] != "reply" {
            return Ok(output);
        }
        let input = wire::decode_frame(raw.as_bytes())?;
        let body = &input["body"];
        match reply["operation"].as_str() {
            Some("navigate") if crate::debug_log::on(applet) => {
                let index = self.active_manifest(applet).and_then(|(_, manifest)| {
                    let screen = reply["body"]["name"].as_str()?;
                    manifest.screens.as_ref()?.iter().position(|s| s == screen)
                });
                crate::debug_log::navigation(applet, None, index);
            }
            Some("diagnostic") => {
                crate::debug_log::measurement(applet, body);
            }
            Some("observe") => {
                let ticket = reply["body"].clone();
                let context = body["query"]["context"]
                    .as_str()
                    .ok_or(Fault::InvalidInput)?;
                let mut request = ticket.clone();
                request["kind"] = json!("reader");
                let spec = self.renderers.report(&key, context, &request.to_string())?;
                let spec = serde_json::from_str(&spec).map_err(|_| Fault::InvalidInput)?;
                let name = format!("{PREFIX}{}", crate::endpoints::token()?);
                let options = WatchOptions {
                    ordered: true,
                    persist: false,
                    windowed: false,
                };
                if self
                    .watch_subscribe(
                        applet,
                        context.into(),
                        name.clone(),
                        spec,
                        None,
                        options,
                        now,
                    )
                    .is_err()
                {
                    self.renderers.drop_stream(&key, &ticket);
                    return Err(Fault::Overload);
                }
                self.web_feeds.insert(
                    name,
                    Binding {
                        applet: applet.into(),
                        document: document.into(),
                        session: input["session"].as_str().ok_or(Fault::InvalidInput)?.into(),
                        context: context.into(),
                        ticket,
                        revision: 0,
                        complete: false,
                        retry: None,
                        resyncing: false,
                    },
                );
                self.start_context(applet, context, now);
            }
            Some("close") => self.drop_feeds(document),
            Some("unsubscribe" | "acknowledge" | "setVisibleRange" | "refresh") => {
                let name = self
                    .web_feeds
                    .iter()
                    .find(|(_, b)| {
                        b.document == document
                            && b.ticket["subscriptionId"] == body["subscriptionId"]
                            && b.ticket["lifetime"] == body["lifetime"]
                    })
                    .map(|(name, _)| name.clone())
                    .ok_or(Fault::ContextReplaced)?;
                if reply["operation"] == "unsubscribe" {
                    self.drop_feed(&name);
                } else if reply["operation"] == "refresh" {
                    let context = self.web_feeds[&name].context.clone();
                    self.store_resync(applet, &context, &name, now);
                } else {
                    if self
                        .session(applet)
                        .is_some_and(|s| s.suspended_at_ms.is_some())
                    {
                        self.web_feeds.get_mut(&name).unwrap().retry = Some(0);
                    } else {
                        self.web_drain(&name);
                    }
                }
            }
            _ => {}
        }
        Ok(output)
    }

    fn drop_feed(&mut self, name: &str) {
        if let Some(b) = self.web_feeds.remove(name) {
            let _ = self.watch_unsubscribe(&b.applet, b.context, name.into(), mono_ms());
        }
    }
    pub fn drop_feeds(&mut self, document: &str) {
        let names: Vec<_> = self
            .web_feeds
            .iter()
            .filter(|(_, b)| b.document == document)
            .map(|(n, _)| n.clone())
            .collect();
        for name in names {
            self.drop_feed(&name);
        }
    }
    pub fn web_tick(&mut self, now: u64) {
        let names: Vec<_> = self
            .web_feeds
            .iter()
            .filter(|(_, b)| {
                b.retry.is_some_and(|t| t <= now)
                    && self
                        .session(&b.applet)
                        .is_some_and(|s| s.suspended_at_ms.is_none())
            })
            .map(|(n, _)| n.clone())
            .collect();
        for name in names {
            self.web_feeds.get_mut(&name).unwrap().retry = None;
            self.web_drain(&name);
        }
    }

    pub fn web_lost(&mut self, view: &ViewRef, generation: u64) {
        let Role::Context(context) = &view.role else {
            return;
        };
        for b in self
            .web_feeds
            .values_mut()
            .filter(|b| b.applet == view.applet_id && b.context == *context)
        {
            b.retry = None;
            b.revision = 0;
            let event = json!({"kind":"lost","generation":generation});
            let _ = self.renderers.report(
                &Endpoint::Document(b.document.clone()),
                context,
                &event.to_string(),
            );
        }
    }

    fn web_drain(&mut self, name: &str) {
        let Some(b) = self.web_feeds.get(name) else {
            return;
        };
        if b.revision == 0 {
            return;
        }
        let mut event = b.ticket.clone();
        event["kind"] = json!("drain");
        let result = self.renderers.report(
            &Endpoint::Document(b.document.clone()),
            &b.context,
            &event.to_string(),
        );
        self.web_deliver(name, result);
    }

    pub fn web_deliver(&mut self, name: &str, result: Result<String, Fault>) {
        let Some(b) = self.web_feeds.get_mut(name) else {
            return;
        };
        let applet = b.applet.clone();
        match result {
            Ok(raw) if raw != "null" => {
                b.retry = Some(mono_ms() + crate::streams::ACK_MS);
                if self
                    .session(&applet)
                    .is_some_and(|s| s.suspended_at_ms.is_none())
                {
                    self.foreground_event(&applet, "runtime.event", Value::String(raw));
                }
            }
            Err(code) => {
                b.retry = None;
                let status = json!({"contract":moksha_contracts::generated::CONTRACT,
                    "kind":"event","operation":"status","id":format!("status/{}",mono_ms()),
                    "session":b.session,"stream":b.ticket["subscriptionId"],"lifetime":b.ticket["lifetime"],
                    "body":{"code":code,"recovery":"retry"}});
                self.foreground_event(&applet, "runtime.event", Value::String(status.to_string()));
            }
            _ => {}
        }
    }

    fn resync_once(&mut self, name: &str) {
        let Some(b) = self.web_feeds.get_mut(name) else {
            return;
        };
        if b.resyncing {
            return;
        }
        b.resyncing = true;
        let (app, context) = (b.applet.clone(), b.context.clone());
        self.store_resync(&app, &context, name, mono_ms());
    }

    #[allow(clippy::too_many_arguments)]
    pub fn web_emit(
        &mut self,
        applet: &str,
        context: &str,
        name: &str,
        kind: EmitKind,
        seq: u64,
        view: &Value,
        raw: &str,
    ) {
        let suspended = self
            .session(applet)
            .is_some_and(|s| s.suspended_at_ms.is_some());
        let Some(b) = self.web_feeds.get_mut(name) else {
            return;
        };
        if b.applet != applet || b.context != context {
            return;
        }
        let key = Endpoint::Document(b.document.clone());
        let observed = json!({"kind":"observed","generation":view["generation"],"turn":view["n"],"url":view["url"]});
        if self
            .renderers
            .report(&key, context, &observed.to_string())
            .is_err()
        {
            return;
        }
        let Ok(data) = wire::decode(raw.as_bytes()) else {
            b.revision = 0;
            self.resync_once(name);
            self.web_deliver(name, Err(Fault::InvalidInput));
            return;
        };
        if data["status"] == "error" {
            b.revision = 0;
            self.resync_once(name);
            self.web_deliver(name, Err(Fault::Unavailable));
            return;
        }
        if kind == EmitKind::Status {
            return;
        }
        if kind == EmitKind::Patch && b.revision == 0 {
            return;
        }
        let mut change = json!({"generation":view["generation"],"turn":view["n"],"revision":seq});
        if kind == EmitKind::Snapshot {
            b.complete = false;
            change["upserts"] = data["records"].clone();
        } else {
            change["baseRevision"] = json!(b.revision);
            if let Some(values) = data.get("upsert") {
                change["upserts"] = values.clone();
            }
            if let Some(ids) = data.get("remove") {
                change["removals"] = ids.clone();
            }
        }
        if let Some(order) = data.get("order") {
            change["order"] = order.clone();
        }
        b.complete = data["complete"].as_bool().unwrap_or(b.complete);
        change["complete"] = json!(b.complete);
        let mut event = b.ticket.clone();
        event["kind"] = json!("publish");
        event["change"] = change;
        if suspended {
            event["defer"] = json!(true);
        }
        let result = self.renderers.report(&key, context, &event.to_string());
        if result.is_ok() {
            b.revision = seq;
            b.resyncing = false;
            if suspended {
                b.retry = Some(0);
            }
        } else {
            // The page cursor already advanced. Never synthesize a base from a skipped change.
            b.revision = 0;
            self.resync_once(name);
        }
        self.web_deliver(name, result);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::activity::tests::{APPLET, live_host, view};
    use crate::endpoints::Policy;
    use moksha_contracts::ShellCommand;

    #[test]
    fn page_messages_follow_renderer_credit_and_retirement() {
        let mut h = live_host();
        let ui = ViewRef {
            applet_id: APPLET.into(),
            role: Role::Foreground,
        };
        let doc = h
            .documents
            .bind(&ui, "https://example.com/", false, false)
            .id
            .clone();
        let key = Endpoint::Document(doc.clone());
        let policy = Policy {
            applet: APPLET.into(),
            origins: vec!["https://example.com".into()],
            contexts: vec!["a".into()],
            starts: Default::default(),
            routes: vec!["home".into()],
            rules: vec![],
            capabilities: vec![],
            feeds: [("rows".into(), json!({"context":"a"}))].into(),
        };
        h.renderers.bind(key.clone(), policy).unwrap();
        h.start_context(APPLET, "a", 0);
        let url = "https://example.com/a";
        let page = h.documents.bind(&view("a"), url, true, false);
        let (page_id, generation) = (page.id.clone(), page.generation);
        let open = json!({"contract":1,"id":"1","kind":"request","operation":"open","timeoutMs":1000,
            "body":{"appletId":APPLET,"contracts":[1],"lifetime":"view","features":[]}});
        let ready = h
            .web_request(APPLET, &doc, &open.to_string(), mono_ms())
            .unwrap();
        let session = wire::decode_frame(ready.as_bytes()).unwrap()["body"]["session"].clone();
        let send = |h: &mut Host, id: &str, op: &str, body: Value| {
            let frame = json!({"contract":1,"kind":"request","id":id,"session":session,"operation":op,"timeoutMs":1000,"body":body});
            let raw = h
                .web_request(APPLET, &doc, &frame.to_string(), mono_ms())
                .unwrap();
            wire::decode_frame(raw.as_bytes()).unwrap()["body"].clone()
        };
        let ticket = send(
            &mut h,
            "2",
            "observe",
            json!({"query":{"context":"a","feed":"rows","ownerScope":"memory","arguments":{},
            "cache":"memory","projection":["label"]},"range":{"start":0,"end":1}}),
        );
        let name = h.web_feeds.keys().next().unwrap().clone();
        let incarnation =
            h.session(APPLET).unwrap().subscriptions[&("a".into(), name.clone())].serial;
        let emit = |h: &mut Host, seq: u64, kind: &str, data: Value| {
            let msg = json!({"type":"request","requestId":seq,"method":"page.emit","documentId":page_id,
                "params":{"stream":name,"incarnation":incarnation,"kind":kind,"seq":seq,"view":{"generation":generation,"n":0,"url":url},"url":url,"data":data}});
            h.document_message(view("a"), &msg.to_string(), 0);
        };
        let events = |h: &mut Host| {
            h.out.drain(..).filter_map(|cmd|{
            let ShellCommand::PostMessage{payload,..}=cmd else{return None};
            let event:Value=serde_json::from_str(&payload).unwrap();
            if event["name"]!="runtime.event"{return None;}
            Some(wire::decode_frame(event["data"].as_str().unwrap().as_bytes()).unwrap()["body"].clone())
        }).collect::<Vec<_>>()
        };
        emit(
            &mut h,
            1,
            "snapshot",
            json!({"status":"ready","order":["x"],"records":{"x":{"label":"one","secret":"omitted"}}}),
        );
        let first = events(&mut h);
        assert_eq!(first.len(), 1);
        assert_eq!(first[0]["upserts"], json!({"x":{"label":"one"}}));
        emit(&mut h, 2, "patch", json!({"upsert":{"x":{"label":"two"}}}));
        assert!(events(&mut h).is_empty());
        let mut ack = ticket.clone();
        ack["revision"] = json!("1");
        ack["sequence"] = json!("1");
        send(&mut h, "3", "acknowledge", ack);
        assert_eq!(events(&mut h)[0]["upserts"]["x"]["label"], "two");
        emit(
            &mut h,
            3,
            "patch",
            json!({"upsert":{"unknown":{"label":"invalid"}}}),
        );
        assert_eq!(events(&mut h)[0]["code"], "outOfSync");
        emit(
            &mut h,
            4,
            "patch",
            json!({"upsert":{"x":{"label":"stale"}}}),
        );
        assert!(events(&mut h).is_empty());
        h.session_mut(APPLET).unwrap().suspended_at_ms = Some(1);
        emit(
            &mut h,
            5,
            "snapshot",
            json!({"order":["x"],"records":{"x":{"label":"new"}}}),
        );
        for seq in 6..=10 {
            emit(&mut h, seq, "patch", json!({"upsert":{"x":{"label":seq}}}));
            h.web_tick(seq * 2100);
            assert!(events(&mut h).is_empty());
        }
        h.session_mut(APPLET).unwrap().suspended_at_ms = None;
        h.web_tick(30000);
        assert_eq!(events(&mut h)[0]["upserts"]["x"]["label"], 10);
        let mut ack = ticket;
        h.session_mut(APPLET).unwrap().suspended_at_ms = Some(1);
        emit(
            &mut h,
            11,
            "snapshot",
            json!({"order":["x"],"records":{"x":{"label":11}}}),
        );
        ack["revision"] = json!("10");
        ack["sequence"] = json!("3");
        let result = send(&mut h, "4", "acknowledge", ack);
        assert_eq!(result, json!({}));
        assert!(events(&mut h).is_empty());
        h.session_mut(APPLET).unwrap().suspended_at_ms = None;
        h.web_tick(31000);
        assert_eq!(events(&mut h)[0]["upserts"]["x"]["label"], 11);
        emit(&mut h, 12, "snapshot", json!({"order":["x"],"records":{}}));
        assert!(h.web_feeds[&name].resyncing);
        emit(
            &mut h,
            13,
            "snapshot",
            json!({"order":["x"],"records":{"x":{"label":13}}}),
        );
        assert!(!h.web_feeds[&name].resyncing);
        let recovery = events(&mut h);
        assert_eq!(recovery.len(), 2);
        assert!(recovery[0]["code"].is_string());
        assert_eq!(recovery[1]["upserts"]["x"]["label"], 13);
        h.retire_document(&ui);
        assert!(h.web_feeds.is_empty());
        assert!(h.session(APPLET).unwrap().subscriptions.is_empty());
        emit(&mut h, 3, "patch", json!({"upsert":{"x":{"label":"late"}}}));
        assert!(events(&mut h).is_empty());
    }
}
