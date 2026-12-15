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
