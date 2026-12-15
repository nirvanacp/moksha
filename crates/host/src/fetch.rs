//! Requests the shell fetches for the host. The host builds every URL; this module refuses any
//! that is not HTTPS on one of `FETCH_HOSTS`, the same list the shell enforces on redirects.
use crate::github;
use hacklet_contracts::{Credentials, FETCH_HOSTS, Provider, ShellCommand};

pub fn allowed(url: &str) -> bool {
    url::Url::parse(url).is_ok_and(|u| u.scheme() == "https" && u.host_str().is_some_and(|h| FETCH_HOSTS.contains(&h)))
}

/// The provider whose REST API `url` calls: its responses carry ETags and count against its rate limit.
pub fn api(url: &str) -> Option<Provider> {
    if url.starts_with("https://api.github.com/") {
        Some(Provider::Github)
    } else if url.starts_with("https://gitlab.com/api/v4/") {
        Some(Provider::Gitlab)
    } else {
        None
    }
}

/// The provider whose hosts serve `url`: its API, its git and web host, and GitHub's raw files.
pub fn provider(url: &str) -> Option<Provider> {
    let parsed = url::Url::parse(url).ok()?;
    let host = parsed.host_str()?;
    [Provider::Github, Provider::Gitlab].into_iter().find(|p| p.credential_hosts().contains(&host))
}

/// The provider whose token the shell may attach to `url`, when the shell holds one.
pub fn credential(url: &str, credentials: Credentials) -> Option<Provider> {
    let host = url::Url::parse(url).ok()?.host_str()?.to_string();
    [Provider::Github, Provider::Gitlab].into_iter().find(|p| credentials.has(*p) && p.credential_hosts().contains(&host.as_str()))
}

pub fn command(
    request_id: &str,
    url: &str,
    max_bytes: u64,
    etag: Option<String>,
    to_file: Option<String>,
    credentials: Credentials,
) -> Result<ShellCommand, String> {
    if !allowed(url) {
        return Err(format!("Moksha does not fetch {url}"));
    }
    Ok(ShellCommand::Fetch {
        request_id: request_id.into(),
        url: url.into(),
        max_bytes,
        etag,
        to_file,
        hosts: FETCH_HOSTS.iter().map(|h| (*h).into()).collect(),
        accept: github::is_asset_url(url).then(|| "application/octet-stream".into()),
        credential: credential(url, credentials),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn fetch(url: &str, credentials: Credentials) -> (Option<String>, Option<Provider>) {
        match command("r", url, 1, None, None, credentials).expect("allowed") {
            ShellCommand::Fetch { accept, credential, .. } => (accept, credential),
            _ => unreachable!(),
        }
    }

    #[test]
    fn tokens_go_only_to_their_providers_hosts() {
        let both = Credentials { github: true, gitlab: true };
        assert_eq!(fetch("https://api.github.com/repos/o/r", both).1, Some(Provider::Github));
        assert_eq!(fetch("https://raw.githubusercontent.com/o/r/c/f", both).1, Some(Provider::Github));
        assert_eq!(fetch("https://gitlab.com/api/v4/projects/7", both).1, Some(Provider::Gitlab));
        assert_eq!(fetch("https://objects.githubusercontent.com/x", both).1, None);
        assert_eq!(fetch("https://api.github.com/repos/o/r", Credentials { github: false, gitlab: true }).1, None);
    }

    #[test]
    fn api_release_assets_ask_for_octet_stream() {
        let (accept, _) = fetch(&github::asset_url("o/r", 12), Credentials::default());
        assert_eq!(accept.as_deref(), Some("application/octet-stream"));
        assert_eq!(fetch("https://api.github.com/repos/o/r/releases", Credentials::default()).0, None);
        assert!(command("r", "https://example.com/x", 1, None, None, Credentials::default()).is_err());
    }
}
