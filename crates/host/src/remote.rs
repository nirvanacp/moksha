//! What the user typed to add an applet from a repository, and the facts the host keeps about a
//! repository on GitHub or GitLab, whichever provider it is on.
use crate::{
    github::{self, Release},
    gitlab,
    source::Remote,
};
use hacklet_contracts::{Credentials, Provider};
use serde_json::Value;

/// A repository input: the provider, the repository's full name (`owner/name` on GitHub,
/// `group/…/project` on GitLab), and an optional branch and folder or release tag. `path` is a
/// folder relative to the repository root: Moksha offers the applets in it or below it, or the
/// applet that holds it (`github::link_offers`).
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Target {
    pub provider: Provider,
    pub full_name: String,
    pub branch: Option<String>,
    pub path: Option<String>,
    pub tag: Option<String>,
}

const UNSUPPORTED: &str = "Only GitHub and GitLab repositories are supported.";

/// Accepts `owner/name` (GitHub), `github:owner/name`, `gitlab:group/…/project`, the https and
/// `git@host:path` forms of github.com and gitlab.com, a trailing `.git`, GitHub `/tree/<branch>[/<path>]`
/// and `/releases/tag/<tag>`, and GitLab `/-/tree/<branch>[/<path>]` and `/-/releases/<tag>`.
/// A link to a file (`/blob/<branch>/<path>`) names the folder that holds it, on the repository's
/// usual channel, so it offers the applet the file belongs to. A link to an issue or pull request
/// names its repository. Other hosts are refused.
pub fn parse_input(input: &str) -> Result<Target, String> {
    let bad = || format!("{} is not a repository. Enter owner/name, or a GitHub or GitLab link.", input.trim());
    let trimmed = input.trim().trim_end_matches('/');
    if trimmed.is_empty() {
        return Err(bad());
    }
    let (provider, rest) = split_host(trimmed)?;
    let rest = rest.split(['?', '#']).next().unwrap_or_default().trim_matches('/');
    let parts: Vec<&str> = rest.split('/').collect();
    let valid = |part: &str| {
        !part.is_empty() && part != "." && part != ".." && part.bytes().all(|b| b.is_ascii_alphanumeric() || b"-_.".contains(&b))
    };
    let mut target = Target { provider, ..Target::default() };
    match provider {
        Provider::Github => {
            let [owner, name, extra @ ..] = parts.as_slice() else { return Err(bad()) };
            let name = name.strip_suffix(".git").unwrap_or(name);
            if !valid(owner) || !valid(name) {
                return Err(bad());
            }
            target.full_name = format!("{owner}/{name}");
            match extra {
                ["tree", branch, path @ ..] => {
                    target.branch = Some((*branch).into());
                    target.path = (!path.is_empty()).then(|| path.join("/"));
                }
                ["releases", "tag", tag @ ..] if !tag.is_empty() => target.tag = Some(tag.join("/")),
                ["blob", _branch, file @ ..] => target.path = folder_of(file),
                // Issues, pull requests and other pages: the repository they belong to.
                _ => {}
            }
        }
        Provider::Gitlab => {
            // Everything before `/-/` is the project path, with any number of nested groups.
            let split = parts.iter().position(|p| *p == "-").unwrap_or(parts.len());
            let (project, extra) = parts.split_at(split);
            let mut project = project.to_vec();
            if let Some(last) = project.last_mut() {
                *last = last.strip_suffix(".git").unwrap_or(last);
            }
            if project.len() < 2 || !project.iter().all(|p| valid(p)) {
                return Err(bad());
            }
            target.full_name = project.join("/");
            match extra.get(1..).unwrap_or_default() {
                ["tree", branch, path @ ..] => {
                    target.branch = Some((*branch).into());
                    target.path = (!path.is_empty()).then(|| path.join("/"));
                }
                ["releases", tag @ ..] if !tag.is_empty() => target.tag = Some(tag.join("/")),
                ["blob", _branch, file @ ..] => target.path = folder_of(file),
                _ => {}
            }
        }
    }
    Ok(target)
}

/// The folder that holds a linked file, or None for a file at the repository root.
fn folder_of(file: &[&str]) -> Option<String> {
    let (_, folders) = file.split_last()?;
    (!folders.is_empty()).then(|| folders.join("/"))
}

/// The provider an input names, and the rest of it after the host.
fn split_host(input: &str) -> Result<(Provider, &str), String> {
    let lower = input.to_ascii_lowercase();
    for (shorthand, provider) in [("github:", Provider::Github), ("gitlab:", Provider::Gitlab)] {
        if lower.starts_with(shorthand) {
            return Ok((provider, &input[shorthand.len()..]));
        }
    }
    // `git@host:path`, `https://host/path`, `ssh://git@host/path` or `host/path`.
    let (host, rest) = if let Some(rest) = lower.strip_prefix("git@") {
        let (host, _) = rest.split_once(':').ok_or_else(|| UNSUPPORTED.to_string())?;
        (host.to_string(), &input[4 + host.len() + 1..])
    } else {
        let after_scheme = lower.find("://").map_or(0, |i| i + 3);
        let without = &lower[after_scheme..];
        let without = without.strip_prefix("git@").map_or(without, |w| w);
        let skipped = lower.len() - without.len();
        let (host, _) = without.split_once('/').unwrap_or((without, ""));
        let has_scheme = after_scheme > 0;
        // Without a scheme, only a first part that looks like a host names one: `owner/name` is GitHub.
        if !has_scheme && !host.contains('.') {
            return Ok((Provider::Github, input));
        }
        (host.to_string(), input.get(skipped + host.len()..).unwrap_or_default())
    };
    match host.strip_prefix("www.").unwrap_or(&host) {
        "github.com" => Ok((Provider::Github, rest)),
        "gitlab.com" => Ok((Provider::Gitlab, rest)),
        _ => Err(UNSUPPORTED.into()),
    }
}

/// A repository as its provider describes it. `id` is GitHub's repository id or GitLab's project
/// id, both stable across renames; `full_name` is `owner/name` or `path_with_namespace`.
#[derive(Clone, Debug, PartialEq)]
pub struct Repository {
    pub provider: Provider,
    pub id: u64,
    pub full_name: String,
    pub default_branch: String,
    pub archived: bool,
    /// A private GitHub repository, or a GitLab project whose visibility is private or internal.
    pub private: bool,
}

impl Repository {
    /// One page of releases, newest first; `page` starts at 1.
    pub fn releases_url(&self, page: u32) -> String {
        match self.provider {
            Provider::Github => github::releases_url(&self.full_name, page),
            Provider::Gitlab => gitlab::releases_url(self.id, page),
        }
    }

    /// Whether a later release page may hold more: this one is full.
    pub fn page_full(&self, body: &Value) -> bool {
        match self.provider {
            Provider::Github => github::page_full(body),
            Provider::Gitlab => gitlab::page_full(body),
        }
    }

    /// The release pages Moksha reads at most.
    pub fn max_release_pages(&self) -> u32 {
        match self.provider {
            Provider::Github => github::MAX_RELEASE_PAGES,
            Provider::Gitlab => gitlab::MAX_RELEASE_PAGES,
        }
    }

    pub fn release_by_tag_url(&self, tag: &str) -> String {
        match self.provider {
            Provider::Github => github::release_by_tag_url(&self.full_name, tag),
            Provider::Gitlab => gitlab::release_by_tag_url(self.id, tag),
        }
    }

    /// A file at a commit.
    pub fn raw_url(&self, commit: &str, path: &str) -> String {
        match self.provider {
            Provider::Github => github::raw_url(&self.full_name, commit, path),
            Provider::Gitlab => gitlab::raw_url(self.id, commit, path),
        }
    }

    /// The applet releases of one page of the release list.
    pub fn parse_releases(&self, body: &Value) -> Vec<Release> {
        match self.provider {
            Provider::Github => github::parse_releases(body, &self.full_name, self.private),
            Provider::Gitlab => gitlab::parse_releases(body),
        }
    }

    /// A single release, as the release-by-tag URL answers.
    pub fn parse_release(&self, body: Value) -> Vec<Release> {
        self.parse_releases(&Value::Array(vec![body]))
    }
}

/// The repository of an installed source, for the requests of an update check.
impl From<&Remote> for Repository {
    fn from(r: &Remote) -> Repository {
        Repository {
            provider: r.provider,
            id: r.id,
            full_name: r.full_name.clone(),
            default_branch: r.branch.clone().unwrap_or_default(),
            archived: false,
            private: r.private,
        }
    }
}

/// A private repository is read only when the shell holds a token for its provider; without one
/// the add is refused.
pub fn check_access(repository: &Repository, credentials: Credentials) -> Result<(), String> {
    if repository.private && !credentials.has(repository.provider) {
        let provider = repository.provider.name();
        return Err(format!("{} is private. Sign in to {provider} to add it.", repository.full_name));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn parsed(input: &str) -> Target {
        parse_input(input).unwrap_or_else(|e| panic!("{input}: {e}"))
    }

    fn target(provider: Provider, full_name: &str) -> Target {
        Target { provider, full_name: full_name.into(), ..Target::default() }
    }

    #[test]
    fn github_forms() {
        let plain = target(Provider::Github, "nirvana-applets/hacker-news");
        for input in [
            "nirvana-applets/hacker-news",
            " nirvana-applets/hacker-news/ ",
            "github.com/nirvana-applets/hacker-news",
            "https://github.com/nirvana-applets/hacker-news.git",
            "https://www.github.com/nirvana-applets/hacker-news",
            "git@github.com:nirvana-applets/hacker-news.git",
            "github:nirvana-applets/hacker-news",
            "https://github.com/nirvana-applets/hacker-news/issues/4",
            "https://github.com/nirvana-applets/hacker-news/pull/7/files",
            "https://github.com/nirvana-applets/hacker-news/blob/main/README.md",
        ] {
            assert_eq!(parsed(input), plain, "{input}");
        }
        let tree = parsed("https://github.com/o/r/tree/dev/applets/one");
        assert_eq!((tree.branch.as_deref(), tree.path.as_deref()), (Some("dev"), Some("applets/one")));
        assert_eq!(parsed("https://github.com/o/r/releases/tag/one/v1.0.0").tag.as_deref(), Some("one/v1.0.0"));
        let file = parsed("https://github.com/o/r/blob/main/apps/social/x/src/page.ts");
        assert_eq!((file.branch.as_deref(), file.path.as_deref()), (None, Some("apps/social/x/src")));
        assert_eq!(parsed("https://github.com/o/r/blob/main/apps/notes/applet.json").path.as_deref(), Some("apps/notes"));
    }

    #[test]
    fn gitlab_forms() {
        let nested = target(Provider::Gitlab, "group/sub/project");
        for input in [
            "gitlab.com/group/sub/project",
            "https://gitlab.com/group/sub/project",
            "https://gitlab.com/group/sub/project.git",
            "git@gitlab.com:group/sub/project.git",
            "gitlab:group/sub/project",
            "https://gitlab.com/group/sub/project/-/issues/3",
            "https://gitlab.com/group/sub/project/-/merge_requests/5",
        ] {
            assert_eq!(parsed(input), nested, "{input}");
        }
        assert_eq!(parsed("gitlab:group/project"), target(Provider::Gitlab, "group/project"));
        let tree = parsed("https://gitlab.com/group/project/-/tree/dev/applets/one");
        assert_eq!((tree.branch.as_deref(), tree.path.as_deref()), (Some("dev"), Some("applets/one")));
        assert_eq!(parsed("https://gitlab.com/group/project/-/tree/main").path, None);
        assert_eq!(parsed("https://gitlab.com/group/project/-/releases/v1.2.0").tag.as_deref(), Some("v1.2.0"));
        let file = parsed("https://gitlab.com/group/project/-/blob/main/apps/notes/README.md");
        assert_eq!((file.branch.as_deref(), file.path.as_deref()), (None, Some("apps/notes")));
    }

    #[test]
    fn other_hosts_and_bad_input_are_refused() {
        for input in ["https://bitbucket.org/o/r", "git@bitbucket.org:o/r.git", "codeberg.org/o/r", "https://gitlab.example.com/g/p"] {
            assert_eq!(parse_input(input).unwrap_err(), UNSUPPORTED, "{input}");
        }
        for input in ["", "owner", "gitlab:project", "https://github.com/o", "o/../r", "o/r r"] {
            assert!(parse_input(input).is_err(), "{input}");
        }
    }

    #[test]
    fn a_private_repository_needs_its_providers_credential() {
        let repository = Repository {
            provider: Provider::Gitlab,
            id: 7,
            full_name: "group/project".into(),
            default_branch: "main".into(),
            archived: false,
            private: true,
        };
        let error = check_access(&repository, Credentials::default()).unwrap_err();
        assert_eq!(error, "group/project is private. Sign in to GitLab to add it.");
        assert!(check_access(&repository, Credentials { github: true, gitlab: false }).is_err());
        assert!(check_access(&repository, Credentials { github: false, gitlab: true }).is_ok());
        assert!(check_access(&Repository { private: false, ..repository }, Credentials::default()).is_ok());
    }
}
