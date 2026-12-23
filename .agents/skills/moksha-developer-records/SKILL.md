---
name: moksha-developer-records
description: Save and read the development records of platform work in the .developer/ directory of the Moksha workspace - plans, research, reports, reviews, docs, change records and the TODO list - with their layout, file names and formats. Use when a platform task asks for a plan, report, research brief, review or doc, when it changes platform code, configuration or guidance (which needs a change record), when it adds or finishes a TODO, or when it needs earlier decisions and history.
---

# Development records

`.developer/` is the development records directory of platform work. Each developer has their own, and Moksha ignores it. The rules are in **Development records** of the Moksha `AGENTS.md`; this skill is the procedure. Applet and servelet work keeps its records with the owning repository and its selected MStack guidance.

## Find or create the directory

1. `npm run workspace -- records` (or `node tools/workspace.mjs records`) prints its path. In a worktree that has no `.developer/` of its own, that is the main checkout's directory. Do not create an independent directory in a linked worktree. If the resolved storage policy requires a paired Git worktree, follow it, resolve again and verify the path and branch before writing. Remove that worktree before the parent checkout.
2. If the directory does not exist, create it with the folders you need. No setup step is required.
3. If it holds an `AGENTS.md`, read it before writing. It says how the directory is kept: whether it is a git repository, and how its files are committed, branched and pushed. Without that file, save the files and run no git command in the directory.

## Layout

| Path | Contents |
| --- | --- |
| `plans/` | Implementation plans and proposed work |
| `research/` | Research briefs and technical comparisons |
| `reports/` | Findings, assessments and verification reports, including device runs |
| `reviews/` | Reviews of code, plans, designs and architecture |
| `docs/` | Documentation and technical explanations |
| `changelog/` | One change record per logical platform change |
| `architecture/` | Notes on how the platform works today, edited in place and kept up to date with the code |
| `notes/` | The developer's own notes. Write here only when asked |
| `TODOS.md` | Open and finished platform work |

`plans`, `research`, `reports`, `reviews`, `docs` and `changelog` are the document categories. Create a folder the first time it is needed.

## File names

A document in a category is saved at `<category>/YYYY-MM-DD/HHMMSS-<origin>-<name>.md`.

- The date and the 24-hour time are the developer's local time when the document is created.
- `<origin>` is `cc` for Claude Code or any Claude model, `cx` for Codex or any GPT model, and `xx` for another model or tool.
- `<name>` is kebab-case and names the project and the kind of document, such as `101500-cc-moksha-session-restore-plan.md`. A review ends in `-review`: `HHMMSS-<origin>-<project>-<subject>-review.md`.
- Documents are grouped by date only, never by branch or phase. Never overwrite a document; choose a distinct name. Editing an existing document keeps its path.

## Which category

- A plan or proposed work goes to `plans`. Write it with the [moksha-plans](../moksha-plans/SKILL.md) skill.
- Findings, an assessment or a verification run go to `reports`; a research brief or a comparison of approaches to `research`; documentation or a technical explanation to `docs`.
- Every review goes to `reviews`: a code review of a diff, branch or pull request, including the output of a review command and a review written by another agent, and a plan, design or architecture review. A review that proposes changes to a plan is still a review; update the plan separately and link the review from it.
- A document about work that spans layers, such as a plan that changes the platform and an applet, is one document here. Describe the applet's part in words, and keep the applet's own records in the applet when that part is carried out.
- An ordinary answer needs no saved document.

## Change records

Every change to platform code, configuration or guidance gets one record per logical change in `changelog/`, named `HHMMSS-<origin>-<project>-<change>.md`. A plan, report, research brief, review or doc on its own needs none.

- Capture decisions during work, then write and commit the record after the implementation commits and verification. Coordinate edits to shared architecture notes and TODOs with other writers.
- Use a short title and four compact bullets: **Goal**; **Changes**; **Decisions**, with who decided and why, including rejected approaches that explain the result; and **Verification**, with what was checked, the outcome and the remaining limits.
- Aim for 100 to 200 words. Link to the plan, the code or a report for detail.
- Write the record after the commits it describes, so it can name them by repository and SHA.
- A record is history. Current requirements live in plans, `architecture/` and `docs/`.

## TODOs

`TODOS.md` has two levels: an H1 problem domain and checkbox items under it. Reuse an existing domain. An item is `- [ ] **YYYY-MM-DD Short title**: Instruction and completion condition.` Keep the original date when updating an item, and mark finished work `[x]`.

## Read before writing

- Before planning or diagnosing, search the directory for the subject, for example `grep -ril "<subject>" plans changelog reports research reviews`, and read `architecture/` when it exists. Build on what you find and link it.
- A file under an `archive/` folder, or with `.archive.` in its name, is history. Skip it when looking for current requirements, read it only for a historical question, and never save a new document there.
- When a plan changes or is replaced, say so at its top and link the newer document.

## Confidential information

Follow **No secrets** in the Moksha `AGENTS.md`. Before saving, read the document once for passwords, tokens, keys, cookies, session data and personal or account data, including in pasted logs, command output and screenshots. Replace each with a description such as "the session cookie" or "a test account".

## In the response

After saving, link each document and summarize it briefly. End the response with a fenced code block that holds only the saved filenames, one per line. If the directory's `AGENTS.md` asked for commits, report them too.

## Keeping the directory in git

A developer who wants history for their own records can run `git init` in `.developer/` and add a `.developer/AGENTS.md` that says how to keep it. A minimal one:

```markdown
# Development records

This directory is a git repository. After saving or changing a file here, commit it in the same task:
`git -C .developer add <the files you wrote>`, then commit with the message format of the Moksha
`AGENTS.md`. Stage only the files you wrote, stay on the checked-out branch, and never push.
```

A team that shares one records repository clones it into `.developer/`, and its `AGENTS.md` comes with the clone.

## Keep current guidance separate from history

Put stable technical facts in architecture notes, dated decisions in change records and unfinished operational prerequisites in TODOS.md with an owner and completion condition. Link superseded material to its replacement. Do not copy a one-time reminder into shared instructions. Before applying a historical command check the current owner, manifest and workflow.
