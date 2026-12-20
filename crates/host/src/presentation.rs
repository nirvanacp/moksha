//! Website presentation is based on trusted browser observations. Renderer
//! requests can pin a site, but cannot vouch for the page or its account.
use moksha_contracts::{
    generated::FailureCode as Fault,
    routes::{Match, Rule, classify},
};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;

#[derive(Clone, Copy, Default, Debug, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub enum Status {
    #[default]
    Loading,
    Ready,
    Error,
    Auth,
    Unsupported,
}

#[derive(Clone, Copy, Default, Debug, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
enum Pin {
    #[default]
    None,
    User,
    Auth,
}

#[derive(Default)]
struct Page {
    generation: u64,
    turn: u64,
    url: String,
    lost: bool,
    status: Status,
    stale: bool,
    expired: bool,
    deadline: u64,
    pin: Pin,
}

impl Page {
    fn website(&self, rule: Option<&Rule>) -> bool {
        if self.pin != Pin::None {
            return true;
        }
        let Some(rule) = rule else { return true };
        if rule.website == Some(true) {
            return true;
        }
        let fallback = rule.on_error.as_deref() == Some("website");
        match self.status {
            Status::Ready => false,
            Status::Loading => self.expired && fallback,
            Status::Error => fallback && (!self.stale || self.expired),
            Status::Auth | Status::Unsupported => true,
        }
    }
}

#[derive(Deserialize)]
#[serde(
    tag = "kind",
    rename_all = "camelCase",
    rename_all_fields = "camelCase",
    deny_unknown_fields
)]
pub enum BrowserEvent {
    Pin,
    Done,
    Observed {
        generation: u64,
        turn: u64,
        url: String,
    },
    Page {
        generation: u64,
        turn: u64,
        status: Status,
        stale: bool,
        signed_in: bool,
    },
    Deadline {
        token: u64,
    },
    Lost {
        generation: u64,
    },
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Decision {
    pub context: String,
    pub generation: u64,
    pub turn: u64,
    pub website: bool,
    pub deadline: Option<u64>,
    pub route: Option<String>,
}

#[derive(Default)]
pub struct Presentation {
    pages: HashMap<String, Page>,
    serial: u64,
}

impl Presentation {
    pub fn scope(&self, context: &str, origins: &[String]) -> Option<(u64, u64)> {
        let p = self.pages.get(context)?;
        if p.lost
            || matches!(p.status, Status::Auth | Status::Unsupported)
            || matches!(classify(origins, &[], &p.url), Match::External { .. })
        {
            return None;
        }
        Some((p.generation, p.turn))
    }

    pub fn report(
        &mut self,
        context: &str,
        event: BrowserEvent,
        origins: &[String],
        rules: &[Rule],
    ) -> Result<Decision, Fault> {
        let mut schedule = false;
        let p = match event {
            BrowserEvent::Observed {
                generation,
                turn,
                url,
            } => {
                if url.len() > 8192 || generation == 0 {
                    return Err(Fault::InvalidInput);
                }
                let page = self.pages.entry(context.into()).or_default();
                if (page.lost && generation <= page.generation)
                    || (generation, turn) < (page.generation, page.turn)
                {
                    return Err(Fault::ContextReplaced);
                }
                if (generation, turn) == (page.generation, page.turn) {
                    if page.url != url {
                        return Err(Fault::OutOfSync);
                    }
                } else {
                    *page = Page {
                        generation,
                        turn,
                        url,
                        pin: page.pin,
                        ..Default::default()
                    };
                    schedule = true;
                }
                page
            }
            BrowserEvent::Page {
                generation,
                turn,
                status,
                stale,
                signed_in,
            } => {
                let page = self.pages.get_mut(context).ok_or(Fault::ContextReplaced)?;
                if page.lost || (generation, turn) != (page.generation, page.turn) {
                    return Err(Fault::ContextReplaced);
                }
                if status == Status::Auth && page.pin == Pin::None {
                    page.pin = Pin::Auth
                }
                if status == Status::Ready && signed_in && page.pin == Pin::Auth {
                    page.pin = Pin::None
                }
                if page.status == Status::Ready && matches!(status, Status::Loading | Status::Error)
                {
                    page.expired = false;
                    schedule = true;
                }
                page.status = status;
                page.stale = stale;
                page
            }
            BrowserEvent::Pin | BrowserEvent::Done => {
                let page = self.pages.get_mut(context).ok_or(Fault::ContextReplaced)?;
                if page.lost {
                    return Err(Fault::ContextReplaced);
                }
                page.pin = if matches!(event, BrowserEvent::Pin) {
                    Pin::User
                } else {
                    Pin::None
                };
                page
            }
            BrowserEvent::Deadline { token } => {
                let page = self.pages.get_mut(context).ok_or(Fault::ContextReplaced)?;
                if page.lost
                    || token != page.deadline
                    || page.expired
                    || page.status == Status::Ready
                {
                    return Err(Fault::OutOfSync);
                }
                page.expired = true;
                page
            }
            BrowserEvent::Lost { generation } => {
                let page = self.pages.get_mut(context).ok_or(Fault::ContextReplaced)?;
                if generation != page.generation {
                    return Err(Fault::ContextReplaced);
                }
                page.lost = true;
                page.status = Status::Unsupported;
                page.deadline = 0;
                page
            }
        };
        if schedule {
            self.serial += 1;
            p.deadline = self.serial
        }
        let rule = match classify(origins, rules, &p.url) {
            Match::Route { route_id, .. } => rules.iter().find(|r| r.id == route_id),
            _ => None,
        };
        Ok(Decision {
            context: context.into(),
            generation: p.generation,
            turn: p.turn,
            website: p.website(rule),
            deadline: schedule.then_some(p.deadline),
            route: rule.map(|r| r.screen.clone()),
        })
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn web_presentation_matrix() {
        type Row = (Status, bool, bool, Pin, String, bool, String);
        let rows: Vec<Row> =
            serde_json::from_str(include_str!("../../../contracts/test/presentation.json"))
                .unwrap();
        for (status, stale, expired, pin, on_error, website, expected) in rows {
            let page = Page {
                status,
                stale,
                expired,
                pin,
                ..Page::default()
            };
            let rule:Rule=serde_json::from_value(json!({"id":"a","pattern":"/","screen":"home","website":website,"onError":on_error})).unwrap();
            assert_eq!(
                page.website(Some(&rule)),
                expected == "website",
                "{status:?} {pin:?}"
            );
        }
    }
}
