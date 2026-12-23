//! GitHub: repository input, request URLs, the few response fields the host reads, and the ETag
//! cache. Responses are read with `serde_json::Value` lookups, so unknown fields never break them.
use crate::{applets::write_atomic, imports, remote::Repository, semver::Version};
use moksha_contracts::{Provider, legacy::KIT_FOLDERS};
use serde_json::{Value, json};
use std::{fs, path::PathBuf};

const API: &str = "https://api.github.com";

pub fn repository_url(full_name: &str) -> String {
    format!("{API}/repos/{full_name}")
}

/// Follows renames and transfers: the id is the repository's stable identity.
pub fn repository_by_id_url(id: u64) -> String {
    format!("{API}/repositories/{id}")
}

/// GitHub's largest page.
pub const RELEASES_PER_PAGE: usize = 100;
/// Moksha reads at most the newest 1000 releases of a repository.
pub const MAX_RELEASE_PAGES: u32 = 10;

/// One page of releases, newest first; `page` starts at 1.
pub fn releases_url(full_name: &str, page: u32) -> String {
    format!("{API}/repos/{full_name}/releases?per_page={RELEASES_PER_PAGE}&page={page}")
}

/// Whether a later page may hold more releases: this page is full. A page past
/// `MAX_RELEASE_PAGES` is never read, and the caller treats the list as incomplete.
pub fn page_full(page: &Value) -> bool {
    page.as_array().is_some_and(|a| a.len() >= RELEASES_PER_PAGE)
}

/// The release of one tag, wherever it sits in the release list.
pub fn release_by_tag_url(full_name: &str, tag: &str) -> String {
    format!("{API}/repos/{full_name}/releases/tags/{}", tag.split('/').map(encode).collect::<Vec<_>>().join("/"))
}

pub fn tree_url(full_name: &str, commit: &str) -> String {
    format!("{API}/repos/{full_name}/git/trees/{commit}?recursive=1")
}

/// A file at a commit, never at a branch name.
pub fn raw_url(full_name: &str, commit: &str, path: &str) -> String {
    format!("https://raw.githubusercontent.com/{full_name}/{commit}/{}", path.split('/').map(encode).collect::<Vec<_>>().join("/"))
}

/// A release asset read through the API, which a private repository needs: the browser download
/// URL does not accept a token. The shell asks for it with `Accept: application/octet-stream`.
pub fn asset_url(full_name: &str, asset_id: u64) -> String {
    format!("{API}/repos/{full_name}/releases/assets/{asset_id}")
}

/// Whether `url` is a release asset read through the API.
pub fn is_asset_url(url: &str) -> bool {
    url.strip_prefix(API).and_then(|rest| rest.strip_prefix("/repos/")).and_then(|rest| rest.split_once("/releases/assets/")).is_some_and(
        |(full_name, id)| full_name.split('/').count() == 2 && !id.is_empty() && id.bytes().all(|b| b.is_ascii_digit()),
    )
}

pub(crate) fn encode(part: &str) -> String {
    url::form_urlencoded::byte_serialize(part.as_bytes()).collect::<String>().replace('+', "%20")
}

/// A repository the API describes. A private repository is recorded as such; whether it may be
/// read is `remote::check_access`'s rule.
pub fn parse_repository(body: &Value) -> Result<Repository, String> {
    let text = |key: &str| body.get(key).and_then(Value::as_str).map(String::from);
    let visibility = text("visibility");
    let private = body.get("private").and_then(Value::as_bool).unwrap_or(true) || visibility.is_some_and(|v| v != "public");
    Ok(Repository {
        provider: Provider::Github,
        id: body.get("id").and_then(Value::as_u64).ok_or("GitHub sent no repository id")?,
        full_name: text("full_name").ok_or("GitHub sent no repository name")?,
        default_branch: text("default_branch").ok_or("GitHub sent no default branch")?,
        archived: body.get("archived").and_then(Value::as_bool).unwrap_or(false),
        private,
    })
}

/// A published release that may hold an applet: a version tag with a release record asset.
pub struct Release {
    pub tag: String,
    pub applet_id: String,
    pub version: String,
    pub prerelease: bool,
    pub record_url: String,
    pub bundle_url: Option<String>,
    /// GitHub's `published_at` (ISO 8601) and the release notes, as the publisher wrote them.
    pub published_at: Option<String>,
    pub body: Option<String>,
}

/// The longest release notes summary the shell shows.
const NOTES_MAX_CHARS: usize = 300;

/// The first paragraph of release notes, at most `NOTES_MAX_CHARS` characters; None when empty.
pub fn notes_summary(body: &str) -> Option<String> {
    let body = body.replace("\r\n", "\n");
    let paragraph = body.trim().split("\n\n").next()?.trim();
    if paragraph.is_empty() {
        return None;
    }
    if paragraph.chars().count() <= NOTES_MAX_CHARS {
        return Some(paragraph.into());
    }
    let cut: String = paragraph.chars().take(NOTES_MAX_CHARS - 1).collect();
    Some(format!("{}…", cut.trim_end()))
}

/// The version a release tag names: `v<version>`, or `<id>/v<version>` with the applet id. The
/// same rule for GitHub and GitLab.
pub fn tag_version(tag: &str) -> Option<(Option<&str>, &str, Version)> {
    let (tag_id, version) = match tag.rsplit_once("/v") {
        Some((id, version)) => (Some(id), version),
        None => (None, tag.strip_prefix('v')?),
    };
    Some((tag_id, version, Version::parse(version)?))
}

/// The applets one release carries: each `applet-<id>.release.json` asset, with the bundle asset
/// beside it. `assets` are (name, download URL) pairs. A single-applet tag takes its id from the
/// asset; an `<id>/v<version>` tag offers only that applet.
pub fn release_applets(tag: &str, assets: &[(String, String)], published_at: Option<String>, body: Option<String>) -> Vec<Release> {
    let Some((tag_id, version, parsed)) = tag_version(tag) else { return Vec::new() };
    let records = assets.iter().filter_map(|(name, url)| {
        let id = name.strip_prefix("applet-")?.strip_suffix(".release.json")?;
        (imports::is_id(id) && tag_id.is_none_or(|t| t == id)).then_some((id, url))
    });
    records
        .map(|(id, record_url)| {
            let bundle_name = format!("applet-{id}.bundle.json");
            Release {
                tag: tag.into(),
                applet_id: id.into(),
                version: version.into(),
                prerelease: parsed.is_prerelease(),
                record_url: record_url.clone(),
                bundle_url: assets.iter().find(|(name, _)| *name == bundle_name).map(|(_, url)| url.clone()),
                published_at: published_at.clone(),
                body: body.clone(),
            }
        })
        .collect()
}

/// The releases whose tag is `v<version>` or `<id>/v<version>` and that carry
/// `applet-<id>.release.json`. Drafts are skipped. The assets of a private repository are read
/// through the API by asset id, the others by their browser download URL.
pub fn parse_releases(body: &Value, full_name: &str, private: bool) -> Vec<Release> {
    let mut found = Vec::new();
    for release in body.as_array().into_iter().flatten() {
        if release.get("draft").and_then(Value::as_bool) != Some(false) {
            continue;
        }
        let Some(tag) = release.get("tag_name").and_then(Value::as_str) else { continue };
        let text = |key: &str| release.get(key).and_then(Value::as_str).map(String::from);
        let assets: Vec<(String, String)> = release
            .get("assets")
            .and_then(Value::as_array)
            .into_iter()
            .flatten()
            .filter_map(|a| {
                let name = a.get("name")?.as_str()?;
                let url = match private {
                    true => asset_url(full_name, a.get("id")?.as_u64()?),
                    false => a.get("browser_download_url")?.as_str()?.into(),
                };
                Some((name.into(), url))
            })
            .collect();
        found.extend(release_applets(tag, &assets, text("published_at"), text("body")));
    }
    found
}

pub fn parse_commit(sha: &str) -> Result<String, String> {
    (sha.len() == 40 && sha.bytes().all(|b| b.is_ascii_hexdigit())).then(|| sha.into()).ok_or_else(|| "Git sent an invalid commit".into())
}

/// Folders the applet search never enters, as in `moksha applet applets`: dependencies, build
/// output, guidance, servelets and kept history. `KIT_FOLDERS` are skipped too.
const SKIPPED_FOLDERS: [&str; 8] = ["node_modules", "dist", "build", "published", "mstack", "legacy", "servelets", "target"];
/// How many folders below the repository root an applet directory may be.
pub const MAX_APPLET_DEPTH: usize = 6;

/// The applet directories of a tree, as `moksha applet applets` finds them: `.` when the root holds
/// `applet.json`, otherwise each folder with `applet.json` up to `MAX_APPLET_DEPTH` levels down that
/// is not inside another applet directory, a hidden folder or a skipped one. Sorted.
pub fn applet_directories(paths: &[&str]) -> Vec<String> {
    if paths.contains(&"applet.json") {
        return vec![".".into()];
    }
    let mut found: Vec<&str> = paths
        .iter()
        .filter_map(|p| p.strip_suffix("/applet.json"))
        .filter(|directory| {
            let parts: Vec<&str> = directory.split('/').collect();
            parts.len() <= MAX_APPLET_DEPTH && parts.iter().all(|part| !part.starts_with('.') && !SKIPPED_FOLDERS.contains(part) && !KIT_FOLDERS.contains(part))
        })
        .collect();
    found.sort_unstable();
    // Sorted, a folder comes before everything inside it, so an applet inside another is dropped.
    let mut kept: Vec<String> = Vec::new();
    for directory in found {
        if !kept.last().is_some_and(|outer| directory.starts_with(&format!("{outer}/"))) {
            kept.push(directory.into());
        }
    }
    kept
}

/// Whether a link to the folder or file `link` (relative to the repository root) offers the applet at
/// `applet` (`.` for the root): the applet is the linked folder or below it, or holds the link.
/// No link offers every applet.
pub fn link_offers(link: Option<&str>, applet: &str) -> bool {
    let Some(link) = link.map(|l| l.trim_matches('/')).filter(|l| !l.is_empty() && *l != ".") else { return true };
    let link = link.strip_prefix("./").unwrap_or(link);
    applet == "." || applet == link || applet.starts_with(&format!("{link}/")) || link.starts_with(&format!("{applet}/"))
}

/// The committed release records of a branch: `published/applet-<id>.release.json` in each applet
/// directory `applet_directories` finds. Returns (applet path, record path) pairs, by applet path.
pub fn parse_tree(body: &Value) -> Vec<(String, String)> {
    let paths: Vec<&str> = body
        .get("tree")
        .and_then(Value::as_array)
        .into_iter()
        .flatten()
        .filter(|e| e.get("type").and_then(Value::as_str) == Some("blob"))
        .filter_map(|e| e.get("path")?.as_str())
        .collect();
    let record = |directory: &str| {
        let prefix = match directory {
            "." => "published/applet-".to_string(),
            directory => format!("{directory}/published/applet-"),
        };
        paths.iter().find_map(|path| {
            let id = path.strip_prefix(&prefix)?.strip_suffix(".release.json")?;
            imports::is_id(id).then(|| path.to_string())
        })
    };
    applet_directories(&paths).into_iter().filter_map(|directory| record(&directory).map(|found| (directory, found))).collect()
}

/// Whether GitHub cut the tree short: a recursive tree over its size limit lists only some entries.
pub fn tree_truncated(body: &Value) -> bool {
    body.get("truncated").and_then(Value::as_bool) == Some(true)
}

/// API responses by URL, with their ETags, in `files/moksha/github-cache/`.
pub struct Cache {
    pub directory: PathBuf,
}

pub struct Cached {
    pub etag: Option<String>,
    pub body: String,
}

impl Cache {
    fn file(&self, url: &str) -> PathBuf {
        self.directory.join(format!("{}.json", imports::sha256_hex(url.as_bytes())))
    }

    pub fn get(&self, url: &str) -> Option<Cached> {
        let stored: Value = serde_json::from_slice(&fs::read(self.file(url)).ok()?).ok()?;
        Some(Cached {
            etag: stored.get("etag").and_then(Value::as_str).map(String::from),
            body: stored.get("body")?.as_str()?.into(),
        })
    }

    pub fn put(&self, url: &str, etag: Option<&str>, body: &str, now_ms: u64) {
        let stored = json!({ "url": url, "etag": etag, "body": body, "fetchedAt": now_ms });
        let _ = write_atomic(&self.file(url), stored.to_string().as_bytes());
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    /// A tree with `applet.json` and a committed release record in each of `applets`.
    fn tree(applets: &[&str]) -> Value {
        let entries: Vec<Value> = applets
            .iter()
            .flat_map(|directory| {
                let (prefix, id) = match *directory {
                    "." => (String::new(), "root"),
                    directory => (format!("{directory}/"), directory.rsplit('/').next().unwrap_or(directory)),
                };
                [format!("{prefix}applet.json"), format!("{prefix}published/applet-{id}.release.json"), format!("{prefix}src/main.ts")]
            })
            .map(|path| json!({ "path": path, "type": "blob" }))
            .collect();
        json!({ "tree": entries, "truncated": false })
    }

    /// Share discovery fixtures with the CLI.
    #[test]
    fn finds_applets_like_the_cli() {
        let file = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../tests/fixtures/layouts.json");
        let text = std::fs::read_to_string(&file).unwrap_or_else(|e| panic!("{}: {e}. Run npm run setup.", file.display()));
        let cases: Value = serde_json::from_str(&text).expect("layouts.json");
        for case in cases["cases"].as_array().expect("cases") {
            let Some(expected) = case.get("found").and_then(Value::as_array) else { continue };
            let applets: Vec<&str> = case["applets"].as_array().expect("applets").iter().filter_map(Value::as_str).collect();
            let found: Vec<String> = parse_tree(&tree(&applets)).into_iter().map(|(directory, _)| directory).collect();
            let expected: Vec<&str> = expected.iter().filter_map(Value::as_str).collect();
            assert_eq!(found, expected, "{}", case["name"]);
        }
    }

    #[test]
    fn records_come_from_each_applet_directory() {
        let found = parse_tree(&tree(&["apps/notes", "apps/social/x"]));
        assert_eq!(
            found,
            vec![
                ("apps/notes".to_string(), "apps/notes/published/applet-notes.release.json".to_string()),
                ("apps/social/x".to_string(), "apps/social/x/published/applet-x.release.json".to_string()),
            ]
        );
        // An applet directory without a committed record is not offered from the branch.
        let mut bare = tree(&["apps/notes"]);
        bare["tree"].as_array_mut().unwrap().push(json!({ "path": "apps/tasks/applet.json", "type": "blob" }));
        assert_eq!(parse_tree(&bare).len(), 1);
        assert!(!tree_truncated(&bare));
        assert!(tree_truncated(&json!({ "tree": [], "truncated": true })));
    }

    #[test]
    fn a_link_offers_the_applets_below_it_or_the_one_that_holds_it() {
        for link in [None, Some(""), Some("."), Some("/")] {
            assert!(link_offers(link, "apps/notes"));
        }
        assert!(link_offers(Some("apps"), "apps/notes"));
        assert!(link_offers(Some("apps/"), "apps/social/x"));
        assert!(link_offers(Some("apps/notes"), "apps/notes"));
        assert!(link_offers(Some("apps/notes/src/page"), "apps/notes"));
        assert!(link_offers(Some("apps/notes"), "."));
        assert!(!link_offers(Some("apps/notes"), "apps/notes-two"));
        assert!(!link_offers(Some("apps/social"), "apps/notes"));
        assert!(!link_offers(Some("apps/no"), "apps/notes"));
    }
}
