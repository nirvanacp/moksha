---
name: moksha-review
description: Review a design, implementation or plan and verify the disposition of earlier findings.
---

# Review a change

Confirm the question, base and head, owners, scope and applicable instructions. A review authorizes the review document only. Follow [records](../moksha-developer-records/SKILL.md) for platform reviews. Preserve earlier reviews and link follow-ups.

1. Trace a user journey and the affected contracts before reading the author's conclusions. Compare the actual diff with acceptance criteria. Check fresh installs, upgrades, lost callbacks, stale documents, account changes and duplicate writes where applicable.
2. For plans check prerequisites, failure recovery, migration, ownership and whether the proposed verification can detect the failure. For SDK or Factory changes use a clean consumer when appropriate. A successful build alone cannot establish usability.
3. When independent delegation is authorized, use [handoff](../moksha-handoff/SKILL.md). Supply the reviewed revision, brief, previous findings and objections. Respect requested models and report unavailable reviewers. Never share simultaneous device control.
4. Lead with blocking findings. For each give location, trigger, observable consequence, evidence and the smallest credible correction. Separate suggestions and uncertainty. If no findings remain, name the coverage gaps.
5. For authorized fixes reproduce or inspect each finding independently. Mark it fixed, deferred or rejected with a reason. Recheck the affected journey on the new revision. Seek another authorized review for unresolved risks or materially changed behavior. A review never grants merge permission.
