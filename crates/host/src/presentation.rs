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
    index: u32,
    can_back: bool,
    sign_in: Option<(u32, bool, String)>,
    guard: Option<String>,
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
    Back,
    Guard {
        generation: u64,
        turn: u64,
        message: Option<String>,
    },
    Position {
        generation: u64,
        turn: u64,
        index: u32,
        can_back: bool,
    },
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
        sign_in_url: Option<String>,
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
    #[serde(skip_serializing_if = "Option::is_none")]
    pub effect: Option<Effect>,
}

#[derive(Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum Effect {
    ConfirmLeave { message: String },
    Leave,
    Select { context: String },
    Navigate { url: String },
    Back { steps: u32 },
}

fn entry(url: &str) -> &str {
    url.split('#').next().unwrap_or(url)
}

fn exit_page(
    page: &mut Page,
    context: &str,
    policy: &crate::endpoints::Policy,
    back: bool,
) -> Option<Effect> {
    if back && let Some(message) = &page.guard {
        return Some(Effect::ConfirmLeave {
            message: message.clone(),
        });
    }
    if page.pin == Pin::Auth
        && let Some((index, start, _)) = &page.sign_in
    {
        let result = if !start && *index > 0 {
            Effect::Back {
                steps: page.index.saturating_sub(*index).saturating_add(1),
            }
        } else if policy.contexts.first().is_some_and(|id| id != context) {
            Effect::Select {
                context: policy.contexts[0].clone(),
            }
        } else {
            return back.then_some(Effect::Leave);
        };
        page.sign_in = None;
        page.pin = Pin::None;
        return Some(result);
    }
    if !back || page.pin == Pin::User {
        let pin = page.pin;
        page.pin = Pin::None;
        let rule = match classify(&policy.origins, &policy.rules, &page.url) {
            Match::Route { route_id, .. } => policy.rules.iter().find(|r| r.id == route_id),
            _ => None,
        };
        if !page.website(rule) {
            return None;
        }
        if back {
            page.pin = pin;
        }
    }
    if page.can_back {
        return Some(Effect::Back { steps: 1 });
    }
    if back {
        Some(Effect::Leave)
    } else {
        policy
            .starts
            .get(context)
            .map(|url| Effect::Navigate { url: url.clone() })
    }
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
        policy: &crate::endpoints::Policy,
    ) -> Result<Decision, Fault> {
        let (origins, rules) = (&policy.origins, &policy.rules);
        let mut schedule = false;
        let mut effect = None;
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
                        sign_in: page.sign_in.take(),
                        index: page.index,
                        can_back: page.can_back,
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
                sign_in_url,
            } => {
                let page = self.pages.get_mut(context).ok_or(Fault::ContextReplaced)?;
                if page.lost || (generation, turn) != (page.generation, page.turn) {
                    return Err(Fault::ContextReplaced);
                }
                if status == Status::Auth {
                    if let Some(url) = sign_in_url {
                        if url.len() > 8192
                            || matches!(classify(origins, rules, &url), Match::External { .. })
                        {
                            return Err(Fault::PermissionDenied);
                        }
                        if entry(&url) != entry(&page.url)
                            && page
                                .sign_in
                                .as_ref()
                                .is_none_or(|(_, _, target)| target != &url)
                        {
                            let start = policy
                                .starts
                                .get(context)
                                .is_some_and(|start| entry(start) == entry(&page.url));
                            effect = Some(Effect::Navigate { url: url.clone() });
                            page.sign_in = Some((page.index, start, url));
                        }
                    }
                    if page.pin == Pin::None {
                        page.pin = Pin::Auth;
                    }
                }
                if status == Status::Ready && signed_in && page.pin == Pin::Auth {
                    page.pin = Pin::None;
                    page.sign_in = None;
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
            BrowserEvent::Position {
                generation,
                turn,
                index,
                can_back,
            } => {
                let page = self.pages.get_mut(context).ok_or(Fault::ContextReplaced)?;
                if page.lost || (generation, turn) != (page.generation, page.turn) {
                    return Err(Fault::ContextReplaced);
                }
                if page.index != index {
                    page.guard = None;
                }
                page.index = index;
                page.can_back = can_back;
                page
            }
            BrowserEvent::Guard {
                generation,
                turn,
                message,
            } => {
                let page = self.pages.get_mut(context).ok_or(Fault::ContextReplaced)?;
                if page.lost || (generation, turn) != (page.generation, page.turn) {
                    return Err(Fault::ContextReplaced);
                }
                if message
                    .as_ref()
                    .is_some_and(|s| s.is_empty() || s.len() > 1024)
                {
                    return Err(Fault::InvalidInput);
                }
                page.guard = message;
                page
            }
            BrowserEvent::Pin | BrowserEvent::Done | BrowserEvent::Back => {
                let page = self.pages.get_mut(context).ok_or(Fault::ContextReplaced)?;
                if page.lost {
                    return Err(Fault::ContextReplaced);
                }
                if matches!(event, BrowserEvent::Pin) {
                    page.pin = Pin::User;
                } else {
                    effect = exit_page(page, context, policy, matches!(event, BrowserEvent::Back));
                }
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
            effect,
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
