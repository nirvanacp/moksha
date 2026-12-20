//! A trusted transport selects the endpoint. Frame content never selects its owner.
use crate::host::mono_ms;
use moksha_contracts::{
    generated::{Applet, CONTRACT, FailureCode as Fault, MAX_BYTES, Open, Operation, Route},
    wire,
};
use serde_json::{Value, json};
use std::collections::{HashMap, HashSet};

const CONNECTIONS: usize = 16;
const REQUESTS: usize = 4096;
const ID_BYTES: usize = 128 * 1024;

#[derive(Hash, PartialEq, Eq, Clone, Debug)]
pub enum Endpoint {
    Document(String),
    Embedded(String),
}

pub struct Policy {
    pub applet: String,
    pub feeds: std::collections::BTreeMap<String, Value>,
    pub contexts: Vec<String>,
    pub starts: HashMap<String, String>,
    pub routes: Vec<String>,
    pub origins: Vec<String>,
    pub rules: Vec<moksha_contracts::routes::Rule>,
    pub capabilities: Vec<String>,
}

impl TryFrom<Applet> for Policy {
    type Error = Fault;
    fn try_from(config: Applet) -> Result<Self, Fault> {
        let mut contexts = Vec::new();
        let mut starts = HashMap::new();
        if !matches!(
            config.target.as_str(),
            "kotlin" | "java" | "react-native" | "flutter"
        ) || config.routes.is_empty()
            || config.routes.len() > 256
            || config.contexts.len() > 64
            || config.origins.iter().any(|s| {
                !s.starts_with("https://") || crate::applets::origin_of(s).as_ref() != Some(s)
            })
        {
            return Err(Fault::InvalidInput);
        }
        for c in config.contexts {
            let url = url::Url::parse(&c.start_url).map_err(|_| Fault::InvalidInput)?;
            if url.scheme() != "https" || !url.username().is_empty() || url.password().is_some() {
                return Err(Fault::PermissionDenied);
            }
            let origin = url.origin().ascii_serialization();
            if !config.origins.contains(&origin) || contexts.contains(&c.id) {
                return Err(Fault::PermissionDenied);
            }
            starts.insert(c.id.clone(), c.start_url);
            contexts.push(c.id);
        }
        let rules = config.website_routes.unwrap_or_default();
        let mut ids = HashSet::new();
        if rules.len() > 256
            || rules.iter().any(|r| {
                !moksha_contracts::wire::valid_website_route(r)
                    || !ids.insert(&r.id)
                    || !config.routes.contains(&r.screen)
                    || r.context.as_ref().is_some_and(|c| !contexts.contains(c))
            })
        {
            return Err(Fault::InvalidInput);
        }
        Ok(Self {
            origins: config.origins,
            rules,
            starts,
            applet: config.applet_id,
            feeds: config.feeds,
            contexts,
            routes: config.routes,
            capabilities: config.capabilities,
        })
    }
}

struct Client {
    policy: Policy,
    session: String,
    granted: Vec<String>,
    history: crate::history::History,
    restored: Option<String>,
    presentation: crate::presentation::Presentation,
    streams: crate::streams::Streams,
    last_serial: Option<u64>,
    seen: HashSet<String>,
    bytes: usize,
}

#[derive(Default)]
pub struct Registry {
    clients: HashMap<Endpoint, Client>,
}

pub(crate) fn token() -> Result<String, Fault> {
    let mut bytes = [0u8; 16];
    getrandom::fill(&mut bytes).map_err(|_| Fault::Unavailable)?;
    Ok(format!("{:032x}", u128::from_be_bytes(bytes)))
}

impl Registry {
    pub fn attach(&mut self, policy: Policy) -> Result<String, Fault> {
        let handle = token()?;
        self.bind(Endpoint::Embedded(handle.clone()), policy)?;
        Ok(handle)
    }
    pub fn bind(&mut self, key: Endpoint, policy: Policy) -> Result<(), Fault> {
        if policy.routes.is_empty()
            || policy.routes.len() > 256
            || policy
                .routes
                .iter()
                .any(|r| r.is_empty() || r.chars().count() > 256)
        {
            return Err(Fault::InvalidInput);
        }
        if self.clients.contains_key(&key) {
            return Ok(());
        }
        if self.clients.len() >= CONNECTIONS {
            return Err(Fault::Overload);
        }
        self.clients.insert(
            key,
            Client {
                policy,
                session: String::new(),
                granted: vec![],
                history: Default::default(),
                restored: None,
                presentation: Default::default(),
                streams: Default::default(),
                last_serial: None,
                seen: HashSet::new(),
                bytes: 0,
            },
        );
        Ok(())
    }
    pub fn connected(&self, key: &Endpoint) -> bool {
        self.clients.contains_key(key)
    }
    pub fn retire(&mut self, key: &Endpoint) {
        self.clients.remove(key);
    }
    pub fn retire_applet(&mut self, applet: &str) {
        self.clients.retain(|_, c| c.policy.applet != applet);
    }

    pub fn drop_stream(&mut self, key: &Endpoint, ticket: &Value) {
        if let Some(client) = self.clients.get_mut(key) {
            let _ = client.streams.control(Operation::Unsubscribe, ticket);
        }
    }
    pub fn report(&mut self, key: &Endpoint, context: &str, raw: &str) -> Result<String, Fault> {
        let client = self.clients.get_mut(key).ok_or(Fault::ContextReplaced)?;
        if raw.len() > MAX_BYTES {
            return Err(Fault::InvalidInput);
        }
        let data = wire::decode(raw.as_bytes())?;
        // Lifecycle events come only from the embedded owner, never a page or renderer frame.
        if context.is_empty() && matches!(key, Endpoint::Embedded(_)) {
            return match data["kind"].as_str() {
                Some("currentRoute") if !client.session.is_empty() => {
                    serde_json::to_string(client.history.current()?)
                        .map_err(|_| Fault::InvalidInput)
                }
                Some("checkpoint") if !client.session.is_empty() => {
                    let route = client.history.current()?;
                    Ok(if route.parameters.is_empty() {
                        json!({"screen":route.name}).to_string()
                    } else {
                        "{}".into()
                    })
                }
                Some("restore") if client.session.is_empty() && client.restored.is_none() => {
                    let screen = data["screen"].as_str().ok_or(Fault::InvalidInput)?;
                    if !client.policy.routes.iter().any(|name| name == screen) {
                        return Err(Fault::MissingTarget);
                    }
                    client.restored = Some(screen.to_owned());
                    Ok("{}".into())
                }
                _ => Err(Fault::PermissionDenied),
            };
        }
        if !client.policy.contexts.iter().any(|c| c == context) {
            return Err(Fault::PermissionDenied);
        }
        let before = client.presentation.scope(context, &client.policy.origins);
        if data["kind"] == "owner" && matches!(key, Endpoint::Embedded(_)) {
            let epoch = data["epoch"].as_u64().ok_or(Fault::InvalidInput)?;
            if epoch != 0
                && before
                    != Some((
                        data["generation"].as_u64().ok_or(Fault::InvalidInput)?,
                        data["turn"].as_u64().ok_or(Fault::InvalidInput)?,
                    ))
            {
                return Err(Fault::ContextReplaced);
            }
            client.streams.owner(context, epoch);
            return Ok("{}".into());
        }
        if data["kind"] == "binding" {
            // Expose only limits supported by the read adapter. In particular the
            // full shell's input, file and permission grants do not apply here.
            let limits = moksha_contracts::Limits::default();
            let bound = json!({
                "type":"bound", "documentId":token()?,
                "manifest":{"origins":client.policy.origins},
                "compat":moksha_contracts::HostCompat::default(),
                "limits":{
                    "rpcDeadlineMs":limits.rpc_deadline_ms,
                    "pageMaxBytes":MAX_BYTES / 2, "patchMaxBytes":MAX_BYTES / 2,
                    "watchesMax":limits.watches_max, "patchRecordsMax":limits.patch_records_max,
                    "publishQuietMs":limits.publish_quiet_ms,
                    "publishMaxDelayMs":limits.publish_max_delay_ms
                }
            });
            return Ok(bound.to_string());
        }
        if data["kind"] == "reader" {
            return client.streams.reader(context, &data);
        }
        if matches!(data["kind"].as_str(), Some("publish" | "drain")) {
            let driver = serde_json::from_value(data).map_err(|_| Fault::InvalidInput)?;
            return client.streams.drive(
                driver,
                context,
                before.ok_or(Fault::ContextReplaced)?,
                &client.session,
                mono_ms(),
            );
        }
        let event = serde_json::from_value(data).map_err(|_| Fault::InvalidInput)?;
        let decision = client.presentation.report(context, event, &client.policy)?;
        if before != client.presentation.scope(context, &client.policy.origins) {
            client.streams.invalidate(context);
        }
        serde_json::to_string(&decision).map_err(|_| Fault::InvalidInput)
    }

    pub fn request(&mut self, key: &Endpoint, raw: &str, started: u64) -> Result<String, Fault> {
        self.exchange(key, raw, started.min(mono_ms()), mono_ms)
    }
    fn exchange(
        &mut self,
        key: &Endpoint,
        raw: &str,
        start: u64,
        clock: impl Fn() -> u64,
    ) -> Result<String, Fault> {
        let client = self.clients.get_mut(key).ok_or(Fault::ContextReplaced)?;
        let mut frame = wire::decode_frame(raw.as_bytes())?;
        if frame["kind"] != "request" {
            return Err(Fault::InvalidInput);
        }
        let op: Operation =
            serde_json::from_value(frame["operation"].clone()).map_err(|_| Fault::InvalidInput)?;
        if op != Operation::Open
            && (client.session.is_empty() || frame["session"] != client.session)
        {
            return Err(Fault::ContextReplaced);
        }
        let deadline =
            start.saturating_add(frame["timeoutMs"].as_u64().ok_or(Fault::InvalidInput)?);
        let id = frame["id"].as_str().ok_or(Fault::InvalidInput)?;
        let now = clock();
        let result = client.reserve(op, id).and_then(|()| {
            if now >= deadline {
                Err(Fault::Deadline)
            } else {
                client.run(op, &frame["body"], now, matches!(key, Endpoint::Embedded(_)))
            }
        });
        // Internal hand-off only. Never return a successful operation reply before
        // the Android worker has completed its transaction or service call.
        if result.is_ok() && matches!(op, Operation::StorageGet | Operation::StoragePut | Operation::Service) {
            return Ok(json!({"dispatch":op}).to_string());
        }
        let closing = op == Operation::Close && result.is_ok();
        frame.as_object_mut().unwrap().remove("timeoutMs");
        match result {
            Ok(body) => {
                frame["kind"] = json!("reply");
                frame["body"] = body;
            }
            Err(code) => {
                frame["kind"] = json!("error");
                frame["body"] = json!({"code":code,"recovery":"none"});
            }
        }
        let response = frame.to_string();
        if closing || response.len() > MAX_BYTES {
            self.retire(key);
        }
        if response.len() > MAX_BYTES {
            return Err(Fault::Overload);
        }
        Ok(response)
    }
}

impl Client {
    // SDK requests use ascending decimal IDs, so long sessions need only one counter.
    // Arbitrary transport IDs get an exact, bounded set with no unsafe eviction.
    fn reserve(&mut self, op: Operation, id: &str) -> Result<(), Fault> {
        if let Ok(serial) = id.parse::<u64>()
            && serial.to_string() == id
        {
            if self.last_serial.is_some_and(|previous| previous >= serial) {
                return Err(Fault::Conflict);
            }
            self.last_serial = Some(serial);
            return Ok(());
        }
        if self.seen.contains(id) {
            return Err(Fault::Conflict);
        }
        if op != Operation::Close
            && (self.seen.len() >= REQUESTS || self.bytes + id.len() > ID_BYTES)
        {
            return Err(Fault::Overload);
        }
        self.seen.insert(id.into());
        self.bytes += id.len();
        Ok(())
    }

    fn run(&mut self, op: Operation, body: &Value, now: u64, embedded: bool) -> Result<Value, Fault> {
        if op == Operation::Open {
            if !self.session.is_empty() {
                return Err(Fault::Conflict);
            }
            let open: Open =
                serde_json::from_value(body.clone()).map_err(|_| Fault::InvalidInput)?;
            if !open.contracts.contains(&CONTRACT) {
                return Err(Fault::Incompatible);
            }
            if open.applet_id != self.policy.applet {
                return Err(Fault::PermissionDenied);
            }
            let route = open.route.unwrap_or_else(|| Route {
                name: self
                    .restored
                    .clone()
                    .unwrap_or_else(|| self.policy.routes[0].clone()),
                parameters: Default::default(),
            });
            if !self.policy.routes.contains(&route.name) {
                return Err(Fault::MissingTarget);
            }
            let session = token()?;
            self.history.open(route.clone())?;
            self.restored = None;
            self.session = session;
            self.granted = self
                .policy
                .capabilities
                .iter()
                .filter(|c| open.features.contains(c))
                .cloned()
                .collect();
            return Ok(
                json!({"session":self.session,"capabilities":self.granted,"contexts":self.policy.contexts,
                "route":route,"limits":{"frameBytes":MAX_BYTES,"opaqueRequests":REQUESTS,"opaqueIdBytes":ID_BYTES},"clockMs":now.to_string()}),
            );
        }
        if op
            .capability()
            .is_some_and(|cap| !self.granted.iter().any(|c| c == cap))
        {
            return Err(Fault::PermissionDenied);
        }
        if let Some(ctx) = body
            .get("context")
            .or_else(|| body.pointer("/query/context"))
            && !self.policy.contexts.iter().any(|s| ctx == s)
        {
            return Err(Fault::PermissionDenied);
        }
        match op {
            Operation::StorageGet | Operation::StoragePut | Operation::Service if embedded => Ok(Value::Null),
            Operation::Diagnostic => {
                if !matches!(body["category"].as_str(), Some("render" | "ready" | "input" | "retry" | "cache" | "resync"))
                    || !matches!(body["elapsedMs"].as_u64(), Some(0..=1_800_000))
                {
                    return Err(Fault::InvalidInput);
                }
                Ok(json!({}))
            }
            Operation::Observe => self.streams.observe(body, &self.policy.feeds),
            Operation::Acknowledge
            | Operation::SetVisibleRange
            | Operation::Refresh
            | Operation::Unsubscribe => self.streams.control(op, body),
            Operation::Navigate => {
                let request =
                    serde_json::from_value(body.clone()).map_err(|_| Fault::InvalidInput)?;
                let current = self.history.navigate(request, &self.policy.routes)?;
                serde_json::to_value(current).map_err(|_| Fault::InvalidInput)
            }
            Operation::Back => Ok(json!({"handled":self.history.back()})),
            Operation::Close => Ok(json!({})),
            _ => Err(Fault::Unavailable),
        }
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    fn policy(name: &str) -> Policy {
        Policy {
            applet: name.into(),
            feeds: Default::default(),
            origins: vec![],
            rules: vec![],
            contexts: vec![name.into()],
            starts: Default::default(),
            routes: vec!["home".into()],
            capabilities: vec!["storage".into()],
        }
    }
    fn open(name: &str) -> Value {
        json!({"kind":"request","operation":"open","contract":CONTRACT,"id":"1","timeoutMs":100,
            "body":{"appletId":name,"contracts":[CONTRACT],"features":["storage","share"],"lifetime":"ui"}})
    }
    #[test]
    fn panic_retires_only_the_interrupted_renderer() {
        let attach = || crate::with_renderer("", |r| r.attach(policy("test")).unwrap());
        let one = attach();
        let two = attach();
        assert_ne!(one, two);
        let reply = crate::with_renderer(&one, |_| panic!("interrupted update"));
        assert_eq!(reply, r#"{"transportError":"contextReplaced"}"#);
        let remaining = crate::with_renderer(&two, |r| {
            let a = r.connected(&Endpoint::Embedded(one.clone()));
            let b = r.connected(&Endpoint::Embedded(two.clone()));
            format!("{a}/{b}")
        });
        assert_eq!(remaining, "false/true");
        crate::embedded(&two, "", 0);
    }

    fn send(reg: &mut Registry, key: &Endpoint, frame: &Value) -> Value {
        let reply = reg.request(key, &frame.to_string(), mono_ms()).unwrap();
        wire::decode_frame(reply.as_bytes()).unwrap()
    }
    #[test]
    fn identical_browser_effects_for_both_transports() {
        let mut registry = Registry::default();
        let keys = [
            Endpoint::Document("web".into()),
            Endpoint::Embedded("native".into()),
        ];
        for key in &keys {
            let mut config = policy("main");
            config.origins.push("https://example.org".into());
            config
                .starts
                .insert("main".into(), "https://example.org/".into());
            config.rules.push(
                serde_json::from_value(json!({
                    "id":"root","pattern":"/","screen":"home","onError":"website"
                }))
                .unwrap(),
            );
            registry.bind(key.clone(), config).unwrap();
            send(&mut registry, key, &open("main"));
        }
        let trace: Vec<(Value, Value)> =
            serde_json::from_str(include_str!("../../../contracts/test/traces/browser.json"))
                .unwrap();
        for (event, expected) in trace {
            let results = keys.each_ref().map(|key| {
                let reply = registry.report(key, "main", &event.to_string()).unwrap();
                serde_json::from_str::<Value>(&reply).unwrap()
            });
            assert_eq!(results[0], results[1]);
            assert_eq!(results[0]["effect"], expected);
        }
    }

    #[test]
    fn serial_requests_do_not_exhaust_the_opaque_id_budget() {
        let mut r = Registry::default();
        let key = Endpoint::Embedded(r.attach(policy("a")).unwrap());
        let client = r.clients.get_mut(&key).unwrap();
        for id in 0..REQUESTS * 2 {
            client.reserve(Operation::Refresh, &id.to_string()).unwrap();
        }
        assert!(client.seen.is_empty());
        assert_eq!(
            client.reserve(Operation::Refresh, "0"),
            Err(Fault::Conflict)
        );
        client.reserve(Operation::Refresh, "custom").unwrap();
        assert_eq!(
            client.reserve(Operation::Refresh, "custom"),
            Err(Fault::Conflict)
        );
    }

    #[test]
    fn sessions_are_bound_to_transport() {
        let mut r = Registry::default();
        let web = Endpoint::Document("doc".into());
        r.bind(web.clone(), policy("a")).unwrap();
        let native = Endpoint::Embedded(r.attach(policy("b")).unwrap());
        let a = send(&mut r, &web, &open("a"));
        let b = send(&mut r, &native, &open("b"));
        assert_ne!(a["body"]["session"], b["body"]["session"]);
        assert_eq!(a["body"]["capabilities"], json!(["storage"]));
        let mut request = json!({"kind":"request","operation":"showWebsite","contract":CONTRACT,
           "id":"2","session":a["body"]["session"],"timeoutMs":500,"body":{"context":"b","purpose":"login"}});
        assert_eq!(
            r.request(&native, &request.to_string(), mono_ms()),
            Err(Fault::ContextReplaced)
        );
        assert_eq!(
            send(&mut r, &web, &request)["body"]["code"],
            "permissionDenied"
        );
        assert_eq!(send(&mut r, &web, &request)["body"]["code"], "conflict");
        request["id"] = json!("3");
        request["operation"] = json!("close");
        request["body"] = json!({});
        assert_eq!(send(&mut r, &web, &request)["kind"], "reply");
        assert_eq!(
            r.request(&web, &request.to_string(), mono_ms()),
            Err(Fault::ContextReplaced)
        );
        r.retire_applet("b");
        assert!(r.clients.is_empty());
    }

    #[test]
    fn deadline_and_invalid_identity_do_not_open() {
        let mut r = Registry::default();
        let key = Endpoint::Embedded(r.attach(policy("a")).unwrap());
        let expired = r.exchange(&key, &open("a").to_string(), 7, || 107).unwrap();
        assert_eq!(
            wire::decode_frame(expired.as_bytes()).unwrap()["body"]["code"],
            "deadline"
        );
        assert_eq!(send(&mut r, &key, &open("a"))["body"]["code"], "conflict");
        let mut other = open("other");
        other["id"] = json!("invalid-app");
        assert_eq!(
            send(&mut r, &key, &other)["body"]["code"],
            "permissionDenied"
        );
        assert!(r.clients[&key].session.is_empty());
        let mut ok = open("a");
        ok["id"] = json!("2");
        let ready = send(&mut r, &key, &ok);
        assert_eq!(ready["kind"], "reply");
        let valid = json!({"kind":"request","operation":"haptic","contract":CONTRACT,
            "id":"3","session":ready["body"]["session"],"timeoutMs":50,"body":{"pattern":"tick"}});
        assert_eq!(
            send(&mut r, &key, &valid)["body"]["code"],
            "permissionDenied"
        );
    }
}
