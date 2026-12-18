//! Classifies a bundle against the host's version table. Runs on import and on every load.
use moksha_contracts::{Bundle, BundleHeader, Compatibility, Direction, Mismatch, compat};
use serde_json::{Map, Value};

/// A version that differs: the field, the applet's value (None when absent) and the host's.
type Difference = (&'static str, Option<u64>, u32);

/// Compares the bundle's format, manifest schema, protocol and adapter API with the host's.
/// A bundle without a `compat` block is outdated.
pub fn evaluate(header: &BundleHeader) -> Compatibility {
    classify(differences(header))
}

/// `evaluate`, plus the import file's envelope version.
pub fn evaluate_import(envelope: Option<u32>, header: &BundleHeader) -> Compatibility {
    let mut found = differences(header);
    if envelope != Some(compat::IMPORT_ENVELOPE) {
        found.insert(0, ("envelope", envelope.map(u64::from), compat::IMPORT_ENVELOPE));
    }
    classify(found)
}

fn differences(header: &BundleHeader) -> Vec<Difference> {
    let format = Some(u64::from(header.format));
    let schema = Some(u64::from(header.manifest.schema_version));
    let number = |key: &str| header.compat.as_ref()?.get(key)?.as_u64();
    compare_all(format, schema, number("protocol"), number("adapterApi"))
}

/// Compare the same four fields when the installed bundle already parsed in the current shape.
pub fn current(bundle: &Bundle) -> bool {
    compare_all(
        Some(bundle.format.into()),
        Some(bundle.manifest.schema_version.into()),
        Some(bundle.compat.protocol.into()),
        Some(bundle.compat.adapter_api.into()),
    ).is_empty()
}

/// A release record's copy of the bundle's `compat` block, read before downloading the bundle.
pub fn evaluate_release(block: &Map<String, Value>) -> Compatibility {
    let number = |key: &str| block.get(key).and_then(Value::as_u64);
    classify(compare_all(number("bundleFormat"), number("manifestSchema"), number("protocol"), number("adapterApi")))
}

fn compare_all(format: Option<u64>, schema: Option<u64>, protocol: Option<u64>, adapter: Option<u64>) -> Vec<Difference> {
    let mut found = Vec::new();
    let mut compare = |field, applet: Option<u64>, host: u32| {
        if applet != Some(u64::from(host)) {
            found.push((field, applet, host));
        }
    };
    compare("format", format, compat::BUNDLE_FORMAT);
    compare("schemaVersion", schema, compat::MANIFEST_SCHEMA);
    compare("protocol", protocol, compat::PROTOCOL);
    compare("adapterApi", adapter, compat::ADAPTER_API);
    found
}

/// Newer when any value is above the host's, outdated when any is below or absent, mixed for both.
fn classify(found: Vec<Difference>) -> Compatibility {
    if found.is_empty() {
        return Compatibility::Current;
    }
    let newer = found.iter().any(|(_, applet, host)| applet.is_some_and(|a| a > u64::from(*host)));
    let older = found.iter().any(|(_, applet, host)| applet.is_none_or(|a| a < u64::from(*host)));
    let direction = match (newer, older) {
        (true, true) => Direction::Mixed,
        (true, false) => Direction::Newer,
        _ => Direction::Outdated,
    };
    let mismatches = found
        .into_iter()
        .map(|(field, applet, host)| Mismatch {
            field: field.into(),
            applet: applet.map_or_else(|| "missing".into(), |a| a.to_string()),
            host: host.to_string(),
        })
        .collect();
    Compatibility::Incompatible { direction, mismatches }
}
