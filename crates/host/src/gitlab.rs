//! GitLab: request URLs on gitlab.com's REST API (v4) and the few response fields the host reads,
//! mirroring `github.rs`. Projects are addressed by their numeric id once known, which survives
//! renames and transfers. Responses are read with `serde_json::Value` lookups.
use crate::{
    github::{Release, encode, release_applets},
    remote::Repository,
};
use hacklet_contracts::Provider;
use serde_json::{Value, json};

const API: &str = "https://gitlab.com/api/v4";

/// GitLab's largest page, for releases and repository trees alike.
pub const PER_PAGE: usize = 100;
/// Moksha reads at most the newest 1000 releases of a project.
pub const MAX_RELEASE_PAGES: u32 = 10;
/// Moksha reads at most 2000 entries of a repository tree.
pub const MAX_TREE_PAGES: u32 = 20;

/// The project by its full path, `group/…/project`, url-encoded as one segment.
pub fn project_url(full_name: &str) -> String {
    format!("{API}/projects/{}", encode(full_name))
}

/// The project by its id, which follows renames and transfers.
pub fn project_by_id_url(id: u64) -> String {
    format!("{API}/projects/{id}")
}

/// One page of releases, newest first; `page` starts at 1.
pub fn releases_url(id: u64, page: u32) -> String {
    format!("{API}/projects/{id}/releases?per_page={PER_PAGE}&page={page}")
}

/// The release of one tag.
pub fn release_by_tag_url(id: u64, tag: &str) -> String {
    format!("{API}/projects/{id}/releases/{}", encode(tag))
}

/// One page of the recursive tree at a commit.
pub fn tree_url(id: u64, commit: &str, page: u32) -> String {
    format!("{API}/projects/{id}/repository/tree?recursive=true&ref={commit}&per_page={PER_PAGE}&page={page}")
}

/// A file at a commit, never at a branch name.
pub fn raw_url(id: u64, commit: &str, path: &str) -> String {
    format!("{API}/projects/{id}/repository/files/{}/raw?ref={commit}", encode(path))
}

/// Whether a later page may hold more: this page is full.
pub fn page_full(page: &Value) -> bool {
    page.as_array().is_some_and(|a| a.len() >= PER_PAGE)
}

/// A project the API describes. `visibility` is `public`, `internal` or `private`; only a public
/// project is readable without a token, and a reply without it comes from an anonymous request.
pub fn parse_project(body: &Value) -> Result<Repository, String> {
    let text = |key: &str| body.get(key).and_then(Value::as_str).map(String::from);
    let full_name = text("path_with_namespace").ok_or("GitLab sent no project path")?;
    Ok(Repository {
        provider: Provider::Gitlab,
        id: body.get("id").and_then(Value::as_u64).ok_or("GitLab sent no project id")?,
        default_branch: text("default_branch").ok_or_else(|| format!("{full_name} has no default branch; it may be empty"))?,
        full_name,
        archived: body.get("archived").and_then(Value::as_bool).unwrap_or(false),
        private: text("visibility").is_some_and(|v| v != "public"),
    })
}

/// The releases whose tag is `v<version>` or `<id>/v<version>` and that link
/// `applet-<id>.release.json`, by the link's `name`. Upcoming releases are skipped.
///
/// A link's `direct_asset_url` (`/-/releases/<tag>/downloads/…`) redirects to its `url`. A link
/// into gitlab.com's API, such as the generic package registry, is taken as it is, since an API
/// URL accepts a token and a web URL of a private project may not.
pub fn parse_releases(body: &Value) -> Vec<Release> {
    let mut found = Vec::new();
    for release in body.as_array().into_iter().flatten() {
        if release.get("upcoming_release").and_then(Value::as_bool) == Some(true) {
            continue;
        }
        let Some(tag) = release.get("tag_name").and_then(Value::as_str) else { continue };
        let text = |key: &str| release.get(key).and_then(Value::as_str).filter(|t| !t.is_empty()).map(String::from);
        let links = release.pointer("/assets/links").and_then(Value::as_array);
        let assets: Vec<(String, String)> = links
            .into_iter()
            .flatten()
            .filter_map(|link| {
                let name = link.get("name")?.as_str()?;
                let url = link.get("url").and_then(Value::as_str);
                let direct = link.get("direct_asset_url").and_then(Value::as_str);
                let chosen = match url {
                    Some(url) if url.starts_with(&format!("{API}/")) => url,
                    _ => direct.or(url)?,
                };
                Some((name.into(), chosen.into()))
            })
            .collect();
        found.extend(release_applets(tag, &assets, text("released_at"), text("description")));
    }
    found
}

/// One page of a repository tree, in the shape `github::parse_tree` reads: GitLab's entries carry
/// the same `type` (`blob` or `tree`) and `path` fields.
pub fn tree(entries: Vec<Value>) -> Value {
    json!({ "tree": entries })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn urls_encode_paths_and_tags() {
        assert_eq!(project_url("group/sub/project"), "https://gitlab.com/api/v4/projects/group%2Fsub%2Fproject");
        assert_eq!(release_by_tag_url(7, "one/v1.0.0"), "https://gitlab.com/api/v4/projects/7/releases/one%2Fv1.0.0");
        assert_eq!(
            raw_url(7, "abc", "applets/one/published/applet-one.release.json"),
            "https://gitlab.com/api/v4/projects/7/repository/files/applets%2Fone%2Fpublished%2Fapplet-one.release.json/raw?ref=abc"
        );
    }

    #[test]
    fn project_visibility_decides_private() {
        let project = |visibility: Option<&str>| {
            let mut body = json!({ "id": 7, "path_with_namespace": "group/project", "default_branch": "main" });
            if let Some(v) = visibility {
                body["visibility"] = json!(v);
            }
            parse_project(&body).expect("project").private
        };
        assert!(!project(Some("public")));
        assert!(!project(None));
        assert!(project(Some("internal")));
        assert!(project(Some("private")));
        assert!(parse_project(&json!({ "id": 7, "path_with_namespace": "g/p", "default_branch": null })).is_err());
    }

    #[test]
    fn releases_take_applets_from_links() {
        let link = |name: &str, url: &str, direct: Option<&str>| json!({ "name": name, "url": url, "direct_asset_url": direct });
        let body = json!([
            {
                "tag_name": "v1.2.0",
                "released_at": "2026-12-01T00:00:00Z",
                "description": "First paragraph.\n\nMore.",
                "assets": { "links": [
                    link("applet-one.release.json", "https://gitlab.com/-/project/7/uploads/x/applet-one.release.json",
                        Some("https://gitlab.com/g/p/-/releases/v1.2.0/downloads/applet-one.release.json")),
                    link("applet-one.bundle.json", "https://gitlab.com/api/v4/projects/7/packages/generic/one/1.2.0/applet-one.bundle.json",
                        Some("https://gitlab.com/g/p/-/releases/v1.2.0/downloads/applet-one.bundle.json")),
                ] }
            },
            { "tag_name": "v2.0.0", "upcoming_release": true, "assets": { "links": [link("applet-one.release.json", "https://gitlab.com/a", None)] } },
            { "tag_name": "two/v0.3.0-beta.1", "assets": { "links": [
                link("applet-one.release.json", "https://gitlab.com/one", None),
                link("applet-two.release.json", "https://gitlab.com/two", None),
            ] } },
            { "tag_name": "release-3", "assets": { "links": [link("applet-one.release.json", "https://gitlab.com/three", None)] } }
        ]);
        let releases = parse_releases(&body);
        assert_eq!(releases.len(), 2);
        let first = &releases[0];
        assert_eq!((first.applet_id.as_str(), first.version.as_str(), first.prerelease), ("one", "1.2.0", false));
        assert_eq!(first.record_url, "https://gitlab.com/g/p/-/releases/v1.2.0/downloads/applet-one.release.json");
        assert_eq!(first.bundle_url.as_deref(), Some("https://gitlab.com/api/v4/projects/7/packages/generic/one/1.2.0/applet-one.bundle.json"));
        assert_eq!(first.published_at.as_deref(), Some("2026-12-01T00:00:00Z"));
        let second = &releases[1];
        assert_eq!((second.applet_id.as_str(), second.version.as_str(), second.prerelease), ("two", "0.3.0-beta.1", true));
        assert_eq!(second.bundle_url, None);
    }

    #[test]
    fn tree_pages_read_like_githubs() {
        let entries = vec![
            json!({ "type": "blob", "path": "applet.json" }),
            json!({ "type": "tree", "path": "published" }),
            json!({ "type": "blob", "path": "published/applet-one.release.json" }),
        ];
        assert_eq!(crate::github::parse_tree(&tree(entries)), vec![(".".to_string(), "published/applet-one.release.json".to_string())]);
    }
}
