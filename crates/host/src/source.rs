//! Where an installed applet came from, and the rules that decide whether a new build of it is
//! an install, an update, a downgrade, a replacement or refused.
use crate::semver;
use hacklet_contracts::{Channel, Provider, ReleaseHome, ReviewOutcome, SourceKind};
use serde::{Deserialize, Serialize};
use std::cmp::Ordering;

/// `IndexEntry.source`. An entry without one was installed before sources existed (legacy) and is
/// adopted by the first source that installs over it.
#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum Source {
    Github {
        repository_id: u64,
        full_name: String,
        /// `.` for a single-applet repository.
        path: String,
        channel: Channel,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        branch: Option<String>,
        version: String,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        tag: Option<String>,
        commit: String,
        bundle_sha256: String,
        prerelease: bool,
        /// Read with the shell's GitHub token; absent in entries made before private repositories.
        #[serde(default, skip_serializing_if = "std::ops::Not::not")]
        private: bool,
    },
    /// A GitLab project, by its numeric id, which survives renames and transfers.
    Gitlab {
        project_id: u64,
        path_with_namespace: String,
        /// `.` for a single-applet repository.
        path: String,
        channel: Channel,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        branch: Option<String>,
        version: String,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        tag: Option<String>,
        commit: String,
        bundle_sha256: String,
        prerelease: bool,
        /// A private or internal project, read with the shell's GitLab token.
        #[serde(default, skip_serializing_if = "std::ops::Not::not")]
        private: bool,
    },
    File {
        #[serde(default, skip_serializing_if = "Option::is_none")]
        version: Option<String>,
        bundle_sha256: String,
    },
    /// Bundled into the APK. `version` and `home` come from the release record beside the bundle;
    /// a bundle without one has neither.
    Bundled {
        #[serde(default, skip_serializing_if = "Option::is_none")]
        version: Option<String>,
        bundle_sha256: String,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        home: Option<ReleaseHome>,
    },
    Dev {
        bundle_sha256: String,
    },
}

/// A GitHub or GitLab source, in one shape for the flows that treat both alike. `id` is the
/// repository or project id and `full_name` its `owner/name` or `path_with_namespace`.
#[derive(Clone, Debug, PartialEq)]
pub struct Remote {
    pub provider: Provider,
    pub id: u64,
    pub full_name: String,
    pub path: String,
    pub channel: Channel,
    pub branch: Option<String>,
    pub version: String,
    pub tag: Option<String>,
    pub commit: String,
    pub bundle_sha256: String,
    pub prerelease: bool,
    pub private: bool,
}

impl Remote {
    /// "GitHub owner/name", with the applet's folder and branch when it has them.
    pub fn label(&self) -> String {
        let provider = self.provider.name();
        let place = if self.path == "." { self.full_name.clone() } else { format!("{}/{}", self.full_name, self.path) };
        match (self.channel, &self.branch) {
            (Channel::Branch, Some(branch)) => format!("{provider} {place}, branch {branch}"),
            _ => format!("{provider} {place}"),
        }
    }
}

impl From<Remote> for Source {
    fn from(r: Remote) -> Source {
        let Remote { provider, id, full_name, path, channel, branch, version, tag, commit, bundle_sha256, prerelease, private } = r;
        match provider {
            Provider::Github => Source::Github {
                repository_id: id,
                full_name,
                path,
                channel,
                branch,
                version,
                tag,
                commit,
                bundle_sha256,
                prerelease,
                private,
            },
            Provider::Gitlab => Source::Gitlab {
                project_id: id,
                path_with_namespace: full_name,
                path,
                channel,
                branch,
                version,
                tag,
                commit,
                bundle_sha256,
                prerelease,
                private,
            },
        }
    }
}

impl Source {
    /// The repository source, for GitHub and GitLab; None for the other kinds.
    pub fn remote(&self) -> Option<Remote> {
        let (provider, id, full_name, path, channel, branch, version, tag, commit, bundle_sha256, prerelease, private) = match self {
            Source::Github { repository_id, full_name, path, channel, branch, version, tag, commit, bundle_sha256, prerelease, private } => {
                (Provider::Github, repository_id, full_name, path, channel, branch, version, tag, commit, bundle_sha256, prerelease, private)
            }
            Source::Gitlab {
                project_id,
                path_with_namespace,
                path,
                channel,
                branch,
                version,
                tag,
                commit,
                bundle_sha256,
                prerelease,
                private,
            } => (Provider::Gitlab, project_id, path_with_namespace, path, channel, branch, version, tag, commit, bundle_sha256, prerelease, private),
            _ => return None,
        };
        Some(Remote {
            provider,
            id: *id,
            full_name: full_name.clone(),
            path: path.clone(),
            channel: *channel,
            branch: branch.clone(),
            version: version.clone(),
            tag: tag.clone(),
            commit: commit.clone(),
            bundle_sha256: bundle_sha256.clone(),
            prerelease: *prerelease,
            private: *private,
        })
    }

    pub fn version(&self) -> Option<&str> {
        match self {
            Source::Github { version, .. } | Source::Gitlab { version, .. } => Some(version),
            Source::File { version, .. } | Source::Bundled { version, .. } => version.as_deref(),
            Source::Dev { .. } => None,
        }
    }

    pub fn bundle_sha256(&self) -> &str {
        match self {
            Source::Github { bundle_sha256, .. }
            | Source::Gitlab { bundle_sha256, .. }
            | Source::File { bundle_sha256, .. }
            | Source::Bundled { bundle_sha256, .. }
            | Source::Dev { bundle_sha256 } => bundle_sha256,
        }
    }

    pub fn kind(&self) -> SourceKind {
        match self {
            Source::Github { .. } => SourceKind::Github,
            Source::Gitlab { .. } => SourceKind::Gitlab,
            Source::File { .. } => SourceKind::File,
            Source::Bundled { .. } => SourceKind::Bundled,
            Source::Dev { .. } => SourceKind::Dev,
        }
    }

    /// For the launcher and the review screen.
    pub fn label(&self) -> String {
        match self {
            Source::Github { .. } | Source::Gitlab { .. } => self.remote().map(|r| r.label()).unwrap_or_default(),
            Source::File { .. } => "File".into(),
            Source::Bundled { .. } => "Bundled with Moksha".into(),
            Source::Dev { .. } => "Development build".into(),
        }
    }
}

/// Same provider, repository id and path; a bundled build matches a GitHub source through its
/// `home`. Bundled, file and development builds each match their own kind.
pub fn same_source(installed: &Source, candidate: &Source) -> bool {
    match (installed, candidate) {
        (Source::Github { repository_id: a, path: p, .. }, Source::Github { repository_id: b, path: q, .. })
        | (Source::Gitlab { project_id: a, path: p, .. }, Source::Gitlab { project_id: b, path: q, .. }) => a == b && p == q,
        (Source::Bundled { home: Some(home), .. }, Source::Github { full_name, path, .. })
        | (Source::Github { full_name, path, .. }, Source::Bundled { home: Some(home), .. }) => {
            home.full_name.eq_ignore_ascii_case(full_name) && &home.path == path
        }
        // Files carry no publisher, so one file install is followed by the next.
        (Source::Bundled { .. }, Source::Bundled { .. })
        | (Source::File { .. }, Source::File { .. })
        | (Source::Dev { .. }, Source::Dev { .. }) => true,
        _ => false,
    }
}

pub struct Review {
    pub outcome: ReviewOutcome,
    pub warnings: Vec<String>,
}

/// Classifies a candidate build against the installed applet. `installed` is None when the applet
/// is not installed and `Some(None)` for a legacy entry. `older_allowed` is set by "Install
/// another version"; otherwise a lower version is refused.
pub fn review(installed: Option<Option<&Source>>, candidate: &Source, older_allowed: bool) -> Review {
    let outcome = |outcome| Review { outcome, warnings: Vec::new() };
    let Some(installed) = installed else { return outcome(ReviewOutcome::Install) };
    let Some(installed) = installed else { return outcome(ReviewOutcome::Install) };
    if !same_source(installed, candidate) {
        let from_source = installed.label();
        return Review {
            warnings: vec![
                format!("Replace and keep data: the new publisher's code can read everything the applet from {from_source} stored."),
                "Replace and erase data: the applet's stored data and service connections are deleted.".into(),
            ],
            outcome: ReviewOutcome::Replace { from_source },
        };
    }
    let from = installed.version().map(String::from);
    let same_build = installed.bundle_sha256() == candidate.bundle_sha256();
    let order = match (installed.version(), candidate.version()) {
        (Some(a), Some(b)) => semver::compare(b, a),
        _ => None,
    };
    match order {
        Some(Ordering::Greater) => outcome(ReviewOutcome::Update { from }),
        Some(Ordering::Less) if older_allowed => Review {
            outcome: ReviewOutcome::Downgrade { from: from.unwrap_or_default() },
            warnings: vec!["An older version may not understand data the newer one stored.".into()],
        },
        Some(Ordering::Less) => outcome(ReviewOutcome::Blocked {
            reason: format!("A newer version ({}) is installed.", from.unwrap_or_default()),
        }),
        _ if same_build => outcome(ReviewOutcome::Reinstall),
        Some(Ordering::Equal) if candidate.remote().is_some_and(|r| r.channel == Channel::Release) => {
            outcome(ReviewOutcome::Blocked { reason: "This release changed after you installed it.".into() })
        }
        _ => Review {
            outcome: ReviewOutcome::Update { from },
            warnings: vec!["This build changed without a version change.".into()],
        },
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn an_old_github_entry_still_reads_and_is_public() {
        let old = json!({
            "kind": "github", "repositoryId": 42, "fullName": "o/r", "path": ".", "channel": "release",
            "version": "1.0.0", "tag": "v1.0.0", "commit": "a".repeat(40), "bundleSha256": "b", "prerelease": false
        });
        let source: Source = serde_json::from_value(old.clone()).expect("old entry");
        let remote = source.remote().expect("remote");
        assert_eq!((remote.provider, remote.id, remote.private), (Provider::Github, 42, false));
        // A public source writes the same JSON it read.
        assert_eq!(serde_json::to_value(&source).expect("json"), old);
    }

    #[test]
    fn a_gitlab_source_round_trips() {
        let remote = Remote {
            provider: Provider::Gitlab,
            id: 7,
            full_name: "group/sub/project".into(),
            path: ".".into(),
            channel: Channel::Branch,
            branch: Some("main".into()),
            version: "1.0.0".into(),
            tag: None,
            commit: "c".repeat(40),
            bundle_sha256: "b".into(),
            prerelease: false,
            private: true,
        };
        let source = Source::from(remote.clone());
        let value = serde_json::to_value(&source).expect("json");
        assert_eq!(value["kind"], "gitlab");
        assert_eq!(value["projectId"], 7);
        assert_eq!(value["pathWithNamespace"], "group/sub/project");
        assert_eq!(value["private"], true);
        let back: Source = serde_json::from_value(value).expect("source");
        assert_eq!(back.remote(), Some(remote));
        assert_eq!(back.kind(), SourceKind::Gitlab);
        assert_eq!(back.label(), "GitLab group/sub/project, branch main");
    }

    #[test]
    fn github_and_gitlab_sources_never_match() {
        let github = json!({
            "kind": "github", "repositoryId": 7, "fullName": "g/p", "path": ".", "channel": "release",
            "version": "1.0.0", "commit": "c", "bundleSha256": "b", "prerelease": false
        });
        let mut gitlab = github.clone();
        gitlab["kind"] = json!("gitlab");
        gitlab["projectId"] = json!(7);
        gitlab["pathWithNamespace"] = json!("g/p");
        let github: Source = serde_json::from_value(github).expect("github");
        let gitlab: Source = serde_json::from_value(gitlab).expect("gitlab");
        assert!(!same_source(&github, &gitlab));
        assert!(same_source(&gitlab, &gitlab.clone()));
        assert!(matches!(review(Some(Some(&github)), &gitlab, false).outcome, ReviewOutcome::Replace { .. }));
    }
}
