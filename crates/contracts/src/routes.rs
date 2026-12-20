//! URL classification shared by page observation and renderer navigation.
use percent_encoding::percent_decode_str;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

#[derive(Clone, Debug, Deserialize)]
pub struct Rule {
    pub id: String,
    pub pattern: String,
    pub screen: String,
    #[serde(default)]
    pub query: Vec<String>,
    pub context: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(
    tag = "kind",
    rename_all = "camelCase",
    rename_all_fields = "camelCase"
)]
pub enum Match<'a> {
    External {
        url: &'a str,
    },
    Website {
        url: &'a str,
    },
    Route {
        route_id: &'a str,
        screen: &'a str,
        #[serde(skip_serializing_if = "Option::is_none")]
        context: Option<&'a str>,
        params: BTreeMap<String, String>,
    },
}

fn decode(segment: &str) -> Option<String> {
    // The URL parser tolerates a stray percent sign. decodeURIComponent rejects it.
    let mut bytes = segment.bytes();
    while let Some(byte) = bytes.next() {
        if byte == b'%' && !(0..2).all(|_| bytes.next().is_some_and(|b| b.is_ascii_hexdigit())) {
            return None;
        }
    }
    percent_decode_str(segment)
        .decode_utf8()
        .ok()
        .map(|s| s.into_owned())
}

fn captures(pattern: &str, actual: &[String]) -> Option<BTreeMap<String, String>> {
    if pattern.len() > 256 {
        return None;
    }
    let path = pattern.strip_prefix('/')?;
    let mut parts = if path.is_empty() {
        vec![]
    } else {
        path.split('/').collect::<Vec<_>>()
    };
    let rest = parts.last() == Some(&"*");
    if rest {
        parts.pop();
    }
    if parts.len() > actual.len() || (!rest && parts.len() != actual.len()) {
        return None;
    }
    let mut params = BTreeMap::new();
    for (part, value) in parts.iter().zip(actual) {
        if value.is_empty() {
            return None;
        }
        if let Some(key) = part.strip_prefix(':') {
            if !key.starts_with(|c: char| c.is_ascii_alphabetic())
                || !key.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_')
            {
                return None;
            }
            params.insert(key.to_owned(), value.clone());
        } else if *part != value
            || matches!(*part, "." | "..")
            || !part
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b"_.~@-".contains(&b))
        {
            return None;
        }
    }
    if rest {
        params.insert("rest".into(), actual[parts.len()..].join("/"));
    }
    Some(params)
}

pub fn classify<'a>(origins: &[String], rules: &'a [Rule], url: &'a str) -> Match<'a> {
    let Ok(parsed) = url::Url::parse(url) else {
        return Match::External { url };
    };
    if parsed.scheme() != "https"
        || !parsed.username().is_empty()
        || parsed.password().is_some()
        || !origins.contains(&parsed.origin().ascii_serialization())
    {
        return Match::External { url };
    }
    let Some(mut actual) = parsed
        .path()
        .split('/')
        .skip(1)
        .map(decode)
        .collect::<Option<Vec<_>>>()
    else {
        return Match::Website { url };
    };
    if actual.last().is_some_and(String::is_empty) {
        actual.pop();
    }
    let mut query = BTreeMap::new();
    for (key, value) in parsed.query_pairs() {
        query.entry(key).or_insert(value);
    }
    for rule in rules {
        let Some(mut params) = captures(&rule.pattern, &actual) else {
            continue;
        };
        if !rule.query.iter().all(|k| query.contains_key(k.as_str())) {
            continue;
        }
        for key in &rule.query {
            params.insert(key.clone(), query[key.as_str()].to_string());
        }
        return Match::Route {
            route_id: &rule.id,
            screen: &rule.screen,
            context: rule.context.as_deref(),
            params,
        };
    }
    Match::Website { url }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn shared_url_matrix() {
        #[derive(Deserialize)]
        struct Fixture {
            origins: Vec<String>,
            routes: Vec<Rule>,
            cases: Vec<(String, serde_json::Value)>,
        }
        let f: Fixture =
            serde_json::from_str(include_str!("../../../contracts/test/routes.json")).unwrap();
        for (url, expected) in f.cases {
            let actual = classify(&f.origins, &f.routes, &url);
            assert_eq!(serde_json::to_value(actual).unwrap(), expected, "{url}");
        }
    }
}
