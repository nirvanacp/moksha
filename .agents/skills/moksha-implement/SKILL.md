---
name: moksha-implement
description: Coordinate an authorized implementation across milestones, repositories and verification steps.
---

# Execute a change

Identify the requested finish line. Local implementation ends with verified commits and records. PRs, device operations and release preparation have separate permissions. For an approved plan read it and its references before editing. Compare its assumptions with the checkout and latest user decisions. Use [branches](../moksha-branches/SKILL.md) once for all affected owners.

## Work by milestone

- Track the dependency order, current checkout, acceptance check and commit for each component. Start external prerequisites early. Explain what only the developer can do and by when. Continue unblocked work.
- Show one checklist at the start and refresh it when a milestone, dependency or blocker changes. For a slow check report the last result, what is running and the next checkpoint. Give a time estimate only when evidence supports it.
- If code conflicts with an approved design, establish the intended behavior first. Ask when a decision belongs to the developer. Record deviations and their reasons in the authorized plan and change record. Preserve scope during side questions.
- Before finalizing a platform change, check [MStack impact](../../references/workspace.md#maintaining-mstack). Include any required guide and pin commits in the milestone. Report a blocked update explicitly.
- Apply [verification](../moksha-verify-platform/SKILL.md) before each component commit. Resolve findings and recheck affected consumers. Finish each logical change record after its commits. Refresh the expected HEAD before proceeding.

Example progress update

- [x] Built the Kotlin consumer.
- [ ] Running Lite consent and reconnect checks. Two of four passed.
- [ ] Verify the archive after both variants pass.
- The developer will need to sign locally. Nothing is blocked yet.

## Finish or resume

On interruption use [handoff](../moksha-handoff/SKILL.md). Recheck the actual checkout and preserve valid decisions. At completion distinguish verified, skipped and blocked work. Report commits per owner, deviations, remaining risks and developer actions in order. Never describe a build as installed or a merged change as published without evidence.
