---
name: moksha-plans
description: Write a platform implementation plan that another agent can carry out without the planning conversation, and implement an existing plan step by step. Use when the user asks for a plan or a revision of one for platform work, or asks to implement, continue or finish a plan.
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
7. **Changes later.** When a decision changes, update the plan and record the reason in the change record.

## Implementing a plan

1. Read the whole plan, the documents it references and the applicable instructions before editing. Check the plan against the current code and the user's latest decisions.
2. Follow its component order. Each step is one or more commits of its own.
3. If the plan conflicts with the requirements or the code, establish the intended behavior first, asking the user when it is theirs to decide. Record the deviation in the plan and in the change record. Never substitute a different design silently.
4. Verify each step against its acceptance criteria before committing it.
5. Keep the change record current as you go.
6. In the final response, report the deviations and the verification gaps with the commits.
