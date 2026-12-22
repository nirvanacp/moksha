---
name: moksha-plans
description: Write or revise a platform plan that another agent can implement without the planning conversation.
---

# Plans

A plan is saved in the development records as [moksha-developer-records](../moksha-developer-records/SKILL.md) describes. Writing a plan does not authorize code changes; implementing one follows **Version control** in the Moksha `AGENTS.md`.

## Writing a plan

Write the plan so a lightweight coding agent can implement it without the planning conversation.

1. **Read first.** Read the relevant code, the instruction files, the architecture notes and earlier records on the subject. Verify every path and API the plan names.
2. **State the frame.** Give the project, the problem, the outcome, the scope, the exclusions, the constraints and observable acceptance criteria.
3. **Keep the user's decisions.** Preserve their decisions and corrections. Separate confirmed requirements from assumptions and from open questions. Resolve every blocking question before calling the plan ready.
4. **Order the work.** Write dependency-aware steps by component. Each step names its files, interfaces and exact behavior, with data shapes, control flow, error handling and edge cases.
5. **Make each step checkable.** Give each step its verification commands, their working directory, the expected results and its commit boundary. The [moksha-verify-platform](../moksha-verify-platform/SKILL.md) skill has the build order and the checks.
6. **Tests.** Do not prescribe new tests unless the user asked for coverage.
7. **Changes later.** When a decision changes during authorized plan work, update the plan and record the reason in the change record.

## Readiness

For each dependency identify who can act, when it is needed and what can proceed meanwhile. Flag external waits such as domain verification, developer-only signing and version choices. Check the clean consumer and upgrade path before scheduling release work. State whether the requested outcome is a plan, local implementation, PRs or release preparation. Include observable completion criteria for that outcome.

When implementation is authorized follow [execution](../moksha-implement/SKILL.md).
