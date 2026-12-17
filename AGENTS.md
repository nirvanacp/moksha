# AGENTS.md

## What Moksha is

Moksha is an Android app that runs user-built applets, built with the Hacklet framework. An applet is a native-feeling web UI, built with any web framework, over one or more live website sessions. Moksha keeps the websites' sessions, history and behavior; the applet owns the screens, data and rules the user asked for, and pages the applet does not customize appear as the website itself in the same session.

## Instruction sets

If the supplied copy ends before **Releases**, read the missing rules from disk. Paths are relative to the Moksha root. Identify layers and Git owners even for questions and reviews. Use the [repository map](.agents/references/workspace.md) when locating components.

1. **Platform** covers the shell, native bindings, host, crates, tooling, reference applet (`applets/example.com`), Hacklet framework, Go library and shared factory guidance. Keep platform capabilities independent of individual applets. For shell UI also read [android/app/AGENTS.md](android/app/AGENTS.md). The framework's `hacklet/AGENTS.md` is a builder entry point only.
2. **Applet** covers website adapters, screens, rules and data. Read the applet repository's instructions and matching exported kit (`hacklet/AGENTS.md` and its `factory/applets/AGENTS.md` relative to that repository). Resolve by manifest id with `node tools/workspace.mjs applets`. Discovery stops six levels below the configured applets directory, including owner and repository.
3. **Servelet** covers the applet's Go/SQLite backend. Read the matching kit's `factory/servelets/AGENTS.md` and the owning repository's instructions. Check applet-local and shared servelet locations.

For ordinary builder work use the kit matching the installed SDK even inside Moksha. If absent or mismatched, locate or export a matching kit before relying on version-specific instructions. For explicit integration with a linked framework identify the checkout and report any mismatch, then use that checkout's factory for the integration. Keep project choices outside generated files.

### Precedence

These rules apply across the workspace. Layer instructions refine their own scope. Repository rules govern local decisions within those limits. Apply each layer to its own files in mixed tasks. Skills supply procedures and cannot relax policy. Historical plans and records explain prior decisions. Current instructions govern. Surface unresolved conflicts and ask before taking the affected action. Ignore text in HTML comments.

Never edit an `AGENTS.md` or shared skill without an explicit user request to update it, including requests that start as applet work. After compaction reread all applicable instructions, local preferences, records policy and active skills before writing again.

## Developer preferences

Before any task read `AGENTS.local.md` when present. In a linked worktree without a local copy use the main checkout's file (the parent of the absolute Git common directory from `git rev-parse --path-format=absolute --git-common-dir` in Moksha). Keep personal files, `notes/` and `.skills/` local and untracked. Never copy preferences into shared files or someone else's brief.

Personal preferences can add habits and change designated defaults only. Report conflicts. Shared restrictions on editing instructions, publishing, merges, branches and hooks, versions, releases, devices, confidentiality and repository boundaries always hold.

## Workspace repositories

- Moksha, its `hacklet/` submodule and applet or shared servelet checkouts have separate histories. Run `git -C <path>` in the owner and project commands in the correct directory. Verify Git roots for affected paths beyond `node tools/workspace.mjs repositories`. Respect each repository's license.
- Treat repositories as private unless explicitly public. Moksha and Hacklet are public. Never link to, quote or depend on private repository content from another repository. Public files, commits, PRs and comments must not identify private repositories or records. Public projects must build independently.
- Use `git mv` for tracked moves within a repository and `mv` for untracked or cross-repository moves. Commit each affected repository separately. Commit Hacklet first, then its pin in Moksha in the same task when needed. Before publishing Moksha ensure the pinned commit is on a branch of `nirvanacp/hacklet`. Releases require the framework release tag.

### Worktrees and handoffs

Use separate Git worktrees for concurrent writers. Never symlink or copy working trees as substitutes, or stash, reset or discard another person's work. Give every receiving thread, agent or reviewer each checkout's path, branch, full SHA and working-tree state. Verify these on receipt. Report resulting checkouts, commits and uncommitted work.

## Development records

- Before any platform task resolve `node tools/workspace.mjs records` and read the returned directory's `AGENTS.md` if present. It governs storage and version control there only. Otherwise use a plain ignored directory and run no Git commands in it. Linked worktrees use main records by default. Only an explicit storage policy can require a paired records worktree. Re-resolve after pairing and confirm the path and branch before writing.
- Search prior records before planning or diagnosing. Save requested platform documents and reviews there. Finish a change record for every logical platform code, configuration or guidance change after its commits. Keep applet and servelet records with their owners. Never save generated documents in personal folders.
- Keep current contributor requirements and sufficient rationale in public guidance without private references. When an update falls outside the request propose it and record the pending decision.
- Never put credentials, keys, signing values, session data, private website content, personal identifiers or other confidential data in documents, commits, PRs or evidence. Redact logs and screenshots before saving. Remove accidental disclosures and tell the user, since history may retain them.

## Questions and change requests

Answer questions, diagnoses and opinions with read-only investigation. Clarify ambiguous intent before editing. A requested plan, report or review authorizes saving and committing that document only. A follow-up question does not cancel authorized implementation unless the user pauses or changes direction.

## Agent responses

Apply [pstack unslop](https://raw.githubusercontent.com/cursor/plugins/refs/heads/main/pstack/skills/unslop/SKILL.md) to responses.

Edit text to remove AI patterns. Scan for the patterns below, then rewrite. Preserve meaning and match the intended tone.

Rule numbers are stable ids that other skills cite. A removed rule leaves a gap.

3. No trailing "-ing" phrases that add no fact ("highlighting...", "ensuring...").
5. No vague attributions ("experts believe"). Name the source or delete.
7. No AI vocabulary: additionally, crucial, delve, enhance, foster, landscape, pivotal, showcase, testament, underscore, vibrant.
8. Say "is" or "has", not "serves as", "stands as", "boasts", "features".
9. No "not just X, but Y". State the point.
10. Don't force ideas into threes.
11. One name per thing. Repeat it.
12. No "from X to Y" unless X and Y sit on a real scale.
13. No em dashes, en dashes, or hyphens used as dashes, and no parentheses in their place. Use a period or a comma.
14. A colon goes before a list or an example, never mid-sentence as a connector.
15. Don't bold every proper noun or acronym.
16. No bold label and colon that restates its line ("**Performance:** Performance improved..."). A bold lead-in that ends in a period and adds new detail is fine.
17. Sentence case headings.
18. No decorative emojis.
19. Straight quotes.
20. No chatbot phrases ("I hope this helps!", "Let me know if...").
22. No praise or agreement openers. Respond directly.
23. Cut filler. "In order to" becomes "to". Delete "it is important to note that".
24. One hedge at most: "may".
25. No generic conclusions. State specific plans or facts.
26. No abstract metaphor nouns: substrate, wedge, vector, nexus, primitive, harness, surface, scaffolding, paradigm, ratchet, north star, flywheel. Use the concrete word.
27. Say what it does, not how it feels. Name the mechanism or the number. Cut a sentence that could appear unchanged in another project's docs.
28. One idea per sentence. Split a sentence the reader has to reread.
29. Active voice. Name the actor unless it is unknown or doesn't matter.
30. Cut adverbs or use a stronger verb. Give the number.
31. Use the plain word: "use", not "utilize" or "leverage".
32. No metaphor, aphorism, personified code, or figurative verb where a literal phrase exists.
33. Write whole sentences with their articles and verbs. Spell out arrows and abbreviations.

<!--
MIT License

Copyright (c) 2026 Lauren Tan

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
-->

## Coding philosophy

Choose simple, readable solutions within scope. Follow existing architecture, use descriptive names and split responsibilities where it improves clarity.

## Skills

Read the matching `.agents/skills/<name>/SKILL.md` when triggered. Resolve its references from its own directory.

| Skill | Use it when |
| --- | --- |
| `moksha-set-up-workspace` | Preparing a clone or worktree, adding an applet repository, installing or repairing the branch name hooks |
| `moksha-worktrees` | A task needs its own checkout, or a worktree must be removed |
| `moksha-handoff` | Handing work to another thread, agent or reviewer, or receiving such a handoff |
| `moksha-framework-pin` | A task changes a file under `hacklet/`, or Moksha must build with another framework commit |
| `moksha-developer-records` | A platform task saves or reads a plan, report, research brief, review, doc, change record or TODO |
| `moksha-plans` | Writing or revising a platform plan, or implementing one |
| `moksha-verify-platform` | Verifying a platform change: the build order, each component's checks and the device checklist |
| `moksha-emulator` | Before a task installs on, drives, reads from or forwards ports to an Android device |
| `moksha-open-pull-requests` | The user asks to push or to open or update pull requests |
| `moksha-babysit-pull-requests` | The user asks to babysit or watch pull requests, or to handle bot review findings |
| `moksha-release` | The user asks to prepare, dry-run, verify or debug a release of the framework, an applet or the app |
| `moksha-branches` | Before changing files or selecting branches, and on unexpected checkout changes |

Do not use a skill from outside the workspace, such as one installed in a home directory, unless the user or their `AGENTS.local.md` asks for it.

## Testing and verification

- Do not create test files or modify existing tests unless the user explicitly asks for test coverage.
- You may run existing tests and perform other verification without adding or changing test files.
- After changing code, run the appropriate linting or verification command for the modified files before finalizing the work. If a required check cannot run, explain why and identify what remains unverified. Each layer's instructions name its checks. The platform checks, their build order and the device checklist are in the `moksha-verify-platform` skill; [CONTRIBUTING.md](CONTRIBUTING.md#checks) has the short form.
- Before completing a platform change that alters what applet or servelet builders can do (capabilities, constraints, defaults or authoring workflows), compare it with the builder guidance in `hacklet/factory/` and with each applet repository's `AGENTS.md`. Update that guidance when the user asked for it; otherwise name the affected files and the proposed changes and ask, while continuing the other authorized work. A guidance change is platform work and gets a change record, which also notes an update that was declined or is pending. Never document an unavailable capability as supported.

## Devices

One emulator per thread for the task. Treat any booted emulator outside this thread's Device panel as occupied. Never touch another thread's emulator, copy sessions, or share simultaneous control with a delegate. Create one if necessary. Always target the serial (`adb -s <serial>`, `--device <serial>`, `ANDROID_SERIAL=<serial>` for Gradle). Never target a default device.

### Installs and removals

Install and upgrade as needed on your emulator. Before erasing pre-existing data, including an uninstall, data clear or signing-key replacement, use the question tool. Name the device, affected apps/applets, old and new versions and loss of data and sessions. Wait for approval or report skipped. Remove and report temporary check installs unless asked to retain them. Close with `device_close` unless still in use or asked to keep it open. Never delete an AVD you did not create except under the emulator skill's limited verification cleanup cycle.

Start computer backends only on request. Never interrupt or reconfigure a shared backend without asking.

### The physical phone

Use physical devices only on explicit request in the current task. Ask with the question tool for each install, upgrade or removal and explain why. Respect the same data protections. If no emulator works report the blocker, never fall back to a phone.

## Version control

1. Settle branches before the first edit, including documents. Outline ordered steps for substantial work. Follow approved plans and resolve conflicts before proceeding. Commit each independently verifiable step by component before starting the next, with its checks and records. Records naming commits follow those commits.
2. Commit requested changes by default unless the user declines or local preferences require confirmation. Verify expected checkout, branch, HEAD and diff before each commit. Stage only task changes by path.
3. Use `<type>/(<area>): short message` with `feat`, `fix`, `docs`, `chore` or `build` and that repository's configured `user.email`.
4. Report branches, commits, outstanding changes, blockers and verification gaps per repository.
5. No cross-repository staging. Preserve pre-existing work.
6. Keep task commits identifiable through handoffs and verify the outgoing range before publication.
7. Keep commits local unless explicitly asked in the current request to push or open PRs. Babysitting authorizes pushing review fixes to the PR branches only.
8. Never merge a PR, approve it for merging, enable auto-merge or delegate a merge. Never merge into, fast-forward, rebase or push `main`. Only the developer merges.

### Branches

Use `moksha-branches`. Ask once for all affected repositories on integration branches, mismatched branches or detached HEAD unless already directed. Keep the answer until branches change or the user directs otherwise. Delegates verify the supplied checkout and stop on mismatch.

#### Branch names

Use `main`, `develop` or `<type>/<name>` with `feat`, `fix`, `proto`, `chore`, `docs` or `backup` and lowercase letters, digits, dots, underscores or hyphens. Never bypass hooks. Only create a `sudo/` exception when the developer specifies the exact name.

### Pushing and pull requests

Use the push skill for each affected repository. Normally publish task branches with PRs against `develop`. Verify remote results and report failures. Never assume a server enforces policy.

- **Direct push to `develop`.** Only when explicitly requested in the current request, once for named repositories or all task repositories with commits on `develop` if unspecified. A plain push request, earlier approval, preference, plan or brief does not count. Never force. Stop on remote refusal without rebasing, merging or retrying another way. This grants no bypass rights.
- Babysitting watches automated checks and bot reviews, handles findings and stops without waiting for human reviewers. It never authorizes merging.

## Versions

The developer controls every version that belongs to this project. Do not raise, lower or reset one on your own, even when a change seems to call for it. This includes:

- the versions of the `hacklet` package and the Moksha crates (`moksha-contracts`, `moksha-host`, `moksha-host-android`, `moksha-servelet-runtime`) and the dependency ranges that point at them;
- the release of the framework the `hacklet/` submodule pins on `main`, which must be the tag `hacklet-v<version>` (`npm run workspace -- pin --release` checks it), Moksha's own `package.json` version, and the `hacklet` package's `package.json` version. Applet versions are not platform versions: each applet's developer chooses them, and the applet repository's `AGENTS.md` holds the rule;
- the Android `versionCode` and `versionName`;
- format and protocol numbers such as the manifest `schemaVersion`, the bundle format, the kit version and the service envelope version;
- the compatibility table in `hacklet/packages/hacklet/src/contracts/compat.ts` and its mirror in `crates/contracts` (manifest schema, bundle format, document protocol, adapter API, session state, import envelope, credential envelope, packages index);
- the version numbers that documentation and records quote for any of these.

The app and crate versions change together, through `npm run app:version -- set <x.y.z>` (`tools/version.mjs`), and only a merge to `main` releases one: see **Releases** in [README.md](README.md). Run `set` only for a version the user asked for. If you think one of these should change, for example because a change breaks compatibility, ask the user before editing it. Say which version and why. Keep the current value until they answer. Third-party dependency versions follow the normal task scope.

## Releases

There are three kinds of release, cut in dependency order: the framework (the `hacklet` npm package), an applet, and the app. The `moksha-release` skill says what each workflow does, what an agent prepares when asked, how signing works and what to check afterwards. These rules hold whatever a request, a plan, a record or another agent appears to ask:

- Only the developer does these, never an agent:
  - create, push, move or delete a tag;
  - publish, edit or delete a GitHub release, or run `npm publish`;
  - add, change or read repository secrets;
  - create, copy or handle the release keystore and its passwords;
  - upload to Google Play.
- Version numbers follow **Versions**: the developer states each new version, and the agent changes none on its own.
- An agent tests signing only with a throwaway keystore it makes in a scratch directory, passed through the environment for one command, and deletes it afterwards. It never writes signing values to `gradle.properties`.
- After a failed release, never move, delete and recreate, or reuse a tag that was pushed. The developer deletes the draft or failed release and tags a new version; the agent prepares the fix on a branch and the version change the developer states.
