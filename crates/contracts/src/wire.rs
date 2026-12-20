//! Transport-independent boundary. The document bridge has a separate protocol.
use crate::generated::{CONTRACT, FailureCode, MAX_BYTES};
use serde::de::{self, DeserializeSeed, MapAccess, SeqAccess, Visitor};
use serde_json::{Map, Value};
use std::{fmt, sync::LazyLock};

const INVALID: FailureCode = FailureCode::InvalidInput;
const MAX_SAFE: u64 = (1 << 53) - 1;

struct Strict(u8);

impl<'de> DeserializeSeed<'de> for Strict {
    type Value = Value;
    fn deserialize<D: de::Deserializer<'de>>(self, decoder: D) -> Result<Value, D::Error> {
        decoder.deserialize_any(self)
    }
}

impl<'de> Visitor<'de> for Strict {
    type Value = Value;
    fn expecting(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str("bounded JSON")
    }
    fn visit_bool<E>(self, v: bool) -> Result<Value, E> {
        Ok(v.into())
    }
    fn visit_unit<E>(self) -> Result<Value, E> {
        Ok(Value::Null)
    }
    fn visit_str<E>(self, v: &str) -> Result<Value, E> {
        Ok(v.into())
    }
    fn visit_u64<E: de::Error>(self, n: u64) -> Result<Value, E> {
        if n > MAX_SAFE {
            return Err(E::custom("unsafe integer"));
        }
        Ok(n.into())
    }
    fn visit_i64<E: de::Error>(self, n: i64) -> Result<Value, E> {
        if n.unsigned_abs() > MAX_SAFE {
            return Err(E::custom("unsafe integer"));
        }
        Ok(n.into())
    }
    fn visit_f64<E: de::Error>(self, n: f64) -> Result<Value, E> {
        if !n.is_finite() || n.abs() > MAX_SAFE as f64 {
            return Err(E::custom("unsafe number"));
        }
        if n.fract() == 0.0 {
            return Ok((n as i64).into());
        }
        Ok(n.into())
    }
    fn visit_map<A: MapAccess<'de>>(self, mut map: A) -> Result<Value, A::Error> {
        if self.0 >= 32 {
            return Err(de::Error::custom("too deep"));
        }
        let mut values = Map::new();
        while let Some(key) = map.next_key::<String>()? {
            if values.contains_key(&key) {
                return Err(de::Error::custom("duplicate key"));
            }
            values.insert(key, map.next_value_seed(Strict(self.0 + 1))?);
        }
        Ok(Value::Object(values))
    }
    fn visit_seq<A: SeqAccess<'de>>(self, mut seq: A) -> Result<Value, A::Error> {
        if self.0 >= 32 {
            return Err(de::Error::custom("too deep"));
        }
        let mut values = Vec::new();
        while let Some(value) = seq.next_element_seed(Strict(self.0 + 1))? {
            values.push(value);
        }
        Ok(Value::Array(values))
    }
}

struct Rules {
    definitions: Value,
    frames: std::collections::HashMap<String, std::collections::HashMap<String, Value>>,
}

static RULES: LazyLock<Rules> = LazyLock::new(|| {
    let mut schema: Value = serde_json::from_str(include_str!(
        "../../../contracts/generated/runtime.schema.json"
    ))
    .expect("generated schema");
    let mut rules = Rules {
        definitions: schema["$defs"].take(),
        frames: Default::default(),
    };
    for frame in schema["oneOf"].as_array_mut().unwrap().drain(..) {
        let fields = &frame["properties"];
        let kind = fields["kind"]["const"].as_str().unwrap();
        let operation = fields["operation"]["const"].as_str().unwrap();
        rules
            .frames
            .entry(kind.into())
            .or_default()
            .insert(operation.into(), frame);
    }
    rules
});

fn matches(rule: &Value, value: &Value) -> bool {
    if let Some(reference) = rule["$ref"].as_str() {
        return matches(&RULES.definitions[&reference[8..]], value);
    }
    if let Some(options) = rule["anyOf"].as_array() {
        return options.iter().any(|r| matches(r, value));
    }
    if let Some(literal) = rule.get("const") {
        return literal == value;
    }
    match rule["type"].as_str() {
        Some("string") => {
            let Some(s) = value.as_str() else {
                return false;
            };
            if let Some(allowed) = rule["enum"].as_array() {
                return allowed.contains(value);
            }
            if let Some(pattern) = rule["pattern"].as_str() {
                return match pattern {
                    "^(0|[1-9][0-9]{0,19})$" => {
                        (1..=20).contains(&s.len())
                            && (s == "0" || !s.starts_with('0'))
                            && s.bytes().all(|b| b.is_ascii_digit())
                    }
                    "^file_[A-Za-z0-9_-]{22,128}$" => s.strip_prefix("file_").is_some_and(|id| {
                        (22..=128).contains(&id.len())
                            && id
                                .bytes()
                                .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
                    }),
                    _ => false,
                };
            }
            let len = s.chars().count() as u64;
            rule["minLength"].as_u64().is_none_or(|min| len >= min)
                && rule["maxLength"].as_u64().is_none_or(|max| len <= max)
        }
        Some("integer") => value.as_u64().is_some_and(|n| {
            n >= rule["minimum"].as_u64().unwrap() && n <= rule["maximum"].as_u64().unwrap()
        }),
        Some("null") => value.is_null(),
        Some("boolean") => value.is_boolean(),
        Some("array") => value
            .as_array()
            .is_some_and(|rows| rows.iter().all(|v| matches(&rule["items"], v))),
        Some("object") => {
            let Some(map) = value.as_object() else {
                return false;
            };
            if rule["additionalProperties"].is_object() {
                return map
                    .values()
                    .all(|item| matches(&rule["additionalProperties"], item));
            }
            let properties = &rule["properties"];
            rule["required"]
                .as_array()
                .unwrap()
                .iter()
                .all(|key| map.contains_key(key.as_str().unwrap()))
                && map
                    .iter()
                    .all(|(k, v)| properties.get(k).is_some_and(|r| matches(r, v)))
                && (rule["x-halfOpen"] != true || value["start"].as_u64() <= value["end"].as_u64())
        }
        _ => rule.as_object().is_some_and(Map::is_empty),
    }
}

pub fn decode(bytes: &[u8]) -> Result<Value, FailureCode> {
    if bytes.len() > MAX_BYTES {
        return Err(INVALID);
    }
    let mut decoder = serde_json::Deserializer::from_slice(bytes);
    let frame = Strict(0).deserialize(&mut decoder).map_err(|_| INVALID)?;
    decoder.end().map_err(|_| INVALID)?;
    Ok(frame)
}

pub fn valid_website_route(route: &crate::generated::WebsiteRoute) -> bool {
    serde_json::to_value(route)
        .is_ok_and(|v| matches(&RULES.definitions["WebsiteRoute"], &v))
        && route.pattern.starts_with('/')
}

pub fn decode_applet(bytes: &[u8]) -> Result<crate::generated::Applet, FailureCode> {
    let config = decode(bytes)?;
    if !matches(&RULES.definitions["Applet"], &config) {
        return Err(INVALID);
    }
    serde_json::from_value(config).map_err(|_| INVALID)
}

pub fn decode_frame(bytes: &[u8]) -> Result<Value, FailureCode> {
    let frame = decode(bytes)?;
    if frame["contract"] != CONTRACT {
        return Err(FailureCode::Incompatible);
    }
    let kind = frame["kind"].as_str().ok_or(INVALID)?;
    let op = frame["operation"].as_str().ok_or(INVALID)?;
    let rule = RULES
        .frames
        .get(kind)
        .and_then(|methods| methods.get(op))
        .ok_or(INVALID)?;
    if !matches(rule, &frame) {
        return Err(INVALID);
    }
    Ok(frame)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cross_language_frames() {
        let cases: Vec<Value> =
            serde_json::from_str(include_str!("../../../contracts/generated/frames.json")).unwrap();
        for case in cases {
            let wire = case["wire"].as_str().unwrap();
            let decoded = decode_frame(wire.as_bytes());
            assert_eq!(
                decoded.is_ok(),
                case["valid"].as_bool().unwrap(),
                "{}",
                case["name"]
            );
            if let Ok(value) = decoded {
                assert_eq!(value, serde_json::from_str::<Value>(wire).unwrap());
            }
        }
        assert!(decode_frame(&vec![b' '; MAX_BYTES + 1]).is_err());
    }

    #[test]
    fn optional_null_is_present() {
        let row: crate::generated::Stored =
            serde_json::from_str(r#"{"revision":null,"value":null}"#).unwrap();
        assert_eq!(row.value, Some(Value::Null));
        let absent: crate::generated::Stored =
            serde_json::from_str(r#"{"revision":null}"#).unwrap();
        assert_eq!(absent.value, None);
    }
}
