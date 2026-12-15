use hacklet_contracts::*;
use std::collections::HashSet;

fn key(s: &str) -> bool {
    (1..=32).contains(&s.len()) && s.as_bytes()[0].is_ascii_lowercase()
        && s.bytes().all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-')
}

pub fn account(s: &str) -> bool {
    (1..=64).contains(&s.len()) && s.bytes().all(|b| b.is_ascii_alphanumeric() || b"-_".contains(&b))
}

pub fn destination(s: &str, sites: &[String]) -> bool {
    let Ok(url) = url::Url::parse(s) else { return false };
    let Some(host) = url.host_str() else { return false };
    url.scheme() == "https" && url.origin().ascii_serialization() == s && url.port() != Some(0)
        && !host.ends_with('.') && sites.iter().all(|site| {
            url::Url::parse(site).is_ok_and(|u| u.host_str().is_some_and(|name| {
                let name = name.trim_end_matches('.');
                host != name && !host.ends_with(&format!(".{name}"))
            }))
        })
}

fn path(s: &str) -> bool {
    s.starts_with('/') && !s.contains("//") && !s.split('/').any(|part| matches!(part, "." | ".."))
        && s.bytes().all(|b| b.is_ascii_alphanumeric() || b"_./:~-".contains(&b))
}

pub fn validate(m: &Manifest) -> Result<(), &'static str> {
    if let Some(media) = &m.capabilities.media_save {
        let mut seen = HashSet::new();
        if !(1..=8).contains(&media.origins.len()) || media.origins.iter().any(|s| !destination(s, &[]) || !seen.insert(s)) {
            return Err("Invalid media origins");
        }
    }
    let mut names = HashSet::new();
    if let Some(declaration) = &m.capabilities.secrets
        && (declaration.names.len() > 16 || declaration.names.iter().any(|n| !key(n) || !names.insert(n.as_str())))
    {
        return Err("Invalid secret names");
    }
    let mut ids = HashSet::new();
    for p in m.capabilities.outbound.iter().flatten() {
        if !key(&p.id) || !ids.insert(&p.id) || p.label.trim().is_empty() || p.label.len() > 80
            || !p.label.bytes().all(|b| (32..=126).contains(&b))
            || !match (&p.origin, p.user_origin) {
                (Some(s), None) => destination(s, &m.origins),
                (None, Some(true)) => true,
                _ => false,
            }
            || p.methods.is_empty() || p.methods.iter().any(|v| !matches!(v.as_str(), "GET" | "POST"))
            || p.paths.is_empty() || p.paths.iter().any(|v| !path(v))
        {
            return Err("Invalid provider declaration");
        }
        let mut seen = HashSet::new();
        for (name, value) in &p.headers {
            let lower = name.to_ascii_lowercase();
            if !(1..=64).contains(&lower.len()) || !lower.as_bytes()[0].is_ascii_lowercase()
                || !lower.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-')
                || lower.starts_with("proxy-") || lower.starts_with("content-")
                || matches!(lower.as_str(), "cookie" | "cookie2" | "host" | "connection" | "keep-alive" | "te" | "trailer" | "transfer-encoding" | "upgrade" | "expect" | "accept" | "accept-encoding")
                || !seen.insert(lower) || !value.bytes().all(|b| (32..=126).contains(&b))
            {
                return Err("Invalid provider header");
            }
            if value.contains(['{', '}']) {
                let Some((left, rest)) = value.split_once("{secret:") else { return Err("Invalid template") };
                let Some((key, right)) = rest.split_once('}') else { return Err("Invalid template") };
                if !names.contains(key) || left.contains(['{', '}']) || right.contains(['{', '}']) {
                    return Err("Invalid template");
                }
            }
        }
    }
    Ok(())
}

use crate::host::Host;
use serde_json::{Value, json};

pub struct Flight {
    pub applet: String,
    account: String,
    bytes: usize,
    seq: u64,
}

impl Host {
    pub fn start_outbound(&mut self, manifest: &Manifest, request: OutboundRequest) -> Result<Value, ErrorBody> {
        let invalid = || ErrorBody::new(ErrorCode::InvalidArgument, "refused-destination");
        let provider = manifest.capabilities.outbound.iter().flatten().find(|p| p.id == request.id).ok_or_else(invalid)?;
        let route = request.path.split('?').next().unwrap_or_default();
        if !account(&request.account) || !provider.methods.contains(&request.method)
            || !path(route) || !provider.paths.iter().any(|prefix| {
                route.strip_prefix(prefix).is_some_and(|rest| prefix.ends_with('/') || rest.is_empty() || rest.starts_with('/'))
            })
            || request.path.bytes().any(|b| !b.is_ascii_graphic() || matches!(b, b'#' | b'\\'))
            || (request.method == "GET" && request.body.is_some())
            || request.content_type.as_deref().is_some_and(|s| !matches!(s, "application/json" | "text/plain"))
            || request.accept.as_deref().is_some_and(|s| !matches!(s, "application/json" | "text/plain" | "text/event-stream"))
        {
            return Err(invalid());
        }
        if request.body.as_ref().is_some_and(|b| b.len() > 256 * 1024) {
            return Err(ErrorBody::new(ErrorCode::MessageTooLarge, "too-large"));
        }
        self.cancel_outbound(&manifest.id, Some(&request.account));
        if self.outbound.values().filter(|f| f.applet == manifest.id).count() >= 5 {
            return Err(ErrorBody::new(ErrorCode::QuotaExceeded, "Too many requests"));
        }
        let request_id = crate::documents::next_op_id();
        self.outbound.insert(request_id, Flight { applet: manifest.id.clone(), account: request.account.clone(), bytes: 0, seq: 0 });
        self.out.push(ShellCommand::SendOutbound {
            applet_id: manifest.id.clone(), request_id, request: Box::new(request),
            provider: Box::new(provider.clone()), sites: manifest.origins.clone(),
        });
        Ok(json!({ "requestId": request_id }))
    }

    pub fn cancel_request(&mut self, id: u64) {
        self.out.push(ShellCommand::CancelOutbound { request_id: id });
        self.outbound_result(id, None, None, Some("cancelled".into()));
    }

    pub fn cancel_outbound(&mut self, applet: &str, keep: Option<&str>) {
        let ids: Vec<_> = self.outbound.iter().filter(|(_, f)| f.applet == applet && Some(f.account.as_str()) != keep).map(|(&id, _)| id).collect();
        for id in ids { self.cancel_request(id); }
    }

    pub fn outbound_result(&mut self, id: u64, data: Option<String>, status: Option<u16>, reason: Option<String>) {
        let Some(mut flight) = self.outbound.remove(&id) else { return };
        let mut result = json!({ "requestId": id });
        if let Some(chunk) = data {
            flight.bytes += chunk.len();
            if chunk.len() >= 256 * 1024 || flight.bytes > 4 * 1024 * 1024 {
                self.out.push(ShellCommand::CancelOutbound { request_id: id });
                result["reason"] = json!("too-large");
            } else {
                result["seq"] = json!(flight.seq);
                result["data"] = json!(chunk);
                self.foreground_event(&flight.applet, "outbound.chunk", result);
                flight.seq += 1;
                self.outbound.insert(id, flight);
                return;
            }
        } else if let Some(code @ 200..=299) = status && reason.is_none() {
            result["status"] = json!(code);
            self.foreground_event(&flight.applet, "outbound.done", result);
            return;
        } else {
            if let Some(code) = status { result["status"] = json!(code); }
            result["reason"] = json!(reason.as_deref().filter(|s| matches!(*s,
                "unavailable" | "not-confirmed" | "refused-destination" | "too-large" | "timeout" | "cancelled" | "http"
            )).unwrap_or("network"));
        }
        self.foreground_event(&flight.applet, "outbound.error", result);
    }
}

/// JSON objects become maps during envelope parsing. Inspect headers before duplicate keys collapse.
pub fn check_raw_headers(payload: &str) -> serde_json::Result<()> {
    use serde::{Deserialize, Deserializer, de::{MapAccess, Visitor}};
    #[derive(Deserialize)]
    struct Envelope { bundle: BundleFields }
    #[derive(Deserialize)]
    struct BundleFields { manifest: ManifestFields }
    #[derive(Deserialize)]
    struct ManifestFields { capabilities: Fields }
    #[derive(Deserialize)]
    struct Fields { outbound: Vec<Entry> }
    #[derive(Deserialize)]
    struct Entry { #[serde(rename = "headers", deserialize_with = "unique")] _headers: () }
    struct Headers;
    impl<'de> Visitor<'de> for Headers {
        type Value = ();
        fn expecting(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result { f.write_str("unique headers") }
        fn visit_map<A: MapAccess<'de>>(self, mut map: A) -> Result<(), A::Error> {
            let mut seen = HashSet::new();
            while let Some((key, _)) = map.next_entry::<String, String>()? {
                if !seen.insert(key.to_ascii_lowercase()) { return Err(serde::de::Error::custom("duplicate header")); }
            }
            Ok(())
        }
    }
    fn unique<'de, D: Deserializer<'de>>(d: D) -> Result<(), D::Error> { d.deserialize_map(Headers) }
    let _ = serde_json::from_str::<Envelope>(payload)?.bundle.manifest.capabilities.outbound;
    Ok(())
}
