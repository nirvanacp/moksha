//! Renderer history is independent of browser history. The latter is advanced
//! only by observed document events, never a renderer-supplied generation.
use moksha_contracts::generated::{FailureCode as Fault, Navigate, Route};

const MAX_ENTRIES: usize = 64;
const MAX_BYTES: usize = 256 * 1024;

#[derive(Default)]
pub struct History {
    stack: Vec<(Route, usize)>,
    bytes: usize,
}

impl History {
    pub fn current(&self) -> Result<&Route, Fault> {
        self.stack
            .last()
            .map(|(r, _)| r)
            .ok_or(Fault::ContextReplaced)
    }

    pub fn back(&mut self) -> bool {
        if self.stack.len() <= 1 {
            return false;
        }
        let (_, size) = self.stack.pop().unwrap();
        self.bytes -= size;
        true
    }

    fn put(&mut self, route: Route, keep: usize) -> Result<(), Fault> {
        let size = serde_json::to_vec(&route)
            .map_err(|_| Fault::InvalidInput)?
            .len();
        let removed: usize = self.stack[keep..].iter().map(|(_, n)| n).sum();
        if size > MAX_BYTES {
            return Err(Fault::Overload);
        }
        let mut next = self.bytes - removed + size;
        self.stack.truncate(keep);
        while self.stack.len() >= MAX_ENTRIES || next > MAX_BYTES {
            // Preserve the tab root whenever the root and incoming route fit together.
            let index = usize::from(self.stack.len() > 1);
            next -= self.stack.remove(index).1;
        }
        self.stack.push((route, size));
        self.bytes = next;
        Ok(())
    }

    pub fn open(&mut self, route: Route) -> Result<(), Fault> {
        self.put(route, 0)
    }

    pub fn navigate(&mut self, input: Navigate, allowed: &[String]) -> Result<&Route, Fault> {
        match input.mode.as_str() {
            "back" if input.destination.is_none() && input.context.is_none() => {
                self.back();
            }
            "open" | "select" | "replace" | "push" if input.context.is_none() => {
                let route = input.destination.ok_or(Fault::InvalidInput)?;
                if !allowed.contains(&route.name) {
                    return Err(Fault::MissingTarget);
                }
                let keep = match input.mode.as_str() {
                    "push" => self.stack.len(),
                    "replace" => self.stack.len().saturating_sub(1),
                    _ => 0,
                };
                self.put(route, keep)?;
            }
            "observed" | "redirect" | "restore" | "rendererLost" => {
                return Err(Fault::PermissionDenied);
            }
            "reveal" | "done" => return Err(Fault::Unavailable),
            _ => return Err(Fault::InvalidInput),
        }
        self.current()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    fn destination(name: &str) -> Route {
        Route {
            name: name.into(),
            parameters: Default::default(),
        }
    }
    #[test]
    fn foreground_coordinator_trace() {
        let trace: Vec<(String, Option<String>, String)> =
            serde_json::from_str(include_str!("../../../contracts/test/traces/history.json"))
                .unwrap();
        let names = ["home", "edit", "preview", "details"].map(String::from);
        let mut h = History::default();
        h.open(destination("home")).unwrap();
        for (mode, target, expected) in trace {
            let request = Navigate {
                mode,
                destination: target.as_deref().map(destination),
                context: None,
            };
            assert_eq!(h.navigate(request, &names).unwrap().name, expected);
        }
    }

    #[test]
    fn failed_navigation_preserves_history() {
        let mut h = History::default();
        let allowed = vec!["home".into(), "detail".into()];
        h.open(destination("home")).unwrap();
        let push = Navigate {
            mode: "push".into(),
            context: None,
            destination: Some(destination("detail")),
        };
        for _ in 1..MAX_ENTRIES {
            h.navigate(push.clone(), &allowed).unwrap();
        }
        for _ in 0..MAX_ENTRIES {
            h.navigate(push.clone(), &allowed).unwrap();
            assert_eq!(h.stack.len(), MAX_ENTRIES);
        }
        let mut oversized = destination("home");
        oversized
            .parameters
            .insert("x".into(), json!("x".repeat(MAX_BYTES)));
        assert_eq!(h.open(oversized), Err(Fault::Overload));
        assert_eq!(h.current().unwrap().name, "detail");
        for _ in 1..MAX_ENTRIES {
            assert!(h.back());
        }
        assert!(!h.back());
        assert_eq!(h.current().unwrap().name, "home");
        for mode in ["observed", "redirect", "restore", "rendererLost"] {
            assert_eq!(
                h.navigate(
                    Navigate {
                        mode: mode.into(),
                        ..push.clone()
                    },
                    &allowed
                )
                .unwrap_err(),
                Fault::PermissionDenied
            );
        }
    }
}
