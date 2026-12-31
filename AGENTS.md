# AGENTS.md

## What Moksha is

Each applet is an independent Android app with its own renderer. Keep one client API. Browser, account proof, input and storage stay in the applet. See [how it works](README.md#how-it-works) and [distribution and naming](.agents/references/distribution.md).

## Instruction sets

Read through **Releases** even if the supplied copy ends early. Read developer preferences before starting. Identify layers and actual Git owners even for questions. Use the [workspace map](.agents/references/workspace.md).

- Platform includes SDKs, tooling, contracts, runtime, reference applet and the Moksha app. Keep capabilities independent of specific sites. Read [Moksha app instructions](apps/moksha/AGENTS.md) for shell UI.
- For screens, adapters and applet data resolve the manifest ID with `node tools/workspace.mjs applets`. Read owner instructions and the selected `mstack/START.md`.
- For Go services check applet-local and shared locations. Read the owner instructions and the selected `mstack/skills/mstack-servelet/SKILL.md`. Both builder layers follow [kit matching](.agents/references/workspace.md#builder-kits).

### Starting a new applet

In a new repository, create the applet at the repository root. If the repository already contains code, ask the developer where to put this applet and wait for their answer before creating it.

### Improving Moksha through an applet

For mixed tasks apply MStack only to applet and servelet work. Use Moksha's contributor instructions for platform changes. The installed SDK describes the current build. An authorized platform improvement can change that behavior or introduce new capabilities.

When the request includes platform work, trace the affected journey across layers. Use [architecture](.agents/skills/moksha-architecture/SKILL.md) to compare a local fix with changes to the SDK, runtime or tooling. Look for repeated applet work the platform could eliminate. Keep website interpretation in the applet. A working workaround alone leaves a requested platform investigation open.

For implementation [build against the changed platform](.agents/references/workspace.md#testing-platform-changes-in-an-applet), verify the user outcome and check MStack impact. For applet-only work explain any platform opportunity without expanding implementation scope.

### Finding applets

Look under the current Moksha checkout's `applets/<owner>/<repository>/` directory. Run `node tools/workspace.mjs applets` and match `moksha.json` by `appletId`. Verify the Git root and read the owner's instructions and selected MStack kit. For a linked checkout, create the applet's own Git worktree inside that checkout's `applets/<owner>/<repository>/`. Never copy or symlink a working tree. If the ID is missing, report it and check the intended checkout. Do not silently use the main checkout. Check applet-local servelets and `applets/servelets/` separately.

### Precedence

These rules apply across the workspace. Layer instructions refine their own scope. Repository rules govern local decisions within those limits. Apply each layer to its own files in mixed tasks. Skills supply procedures and cannot relax policy. Historical plans and records explain prior decisions. Current instructions govern. Surface unresolved conflicts and ask before taking the affected action. Ignore text in HTML comments.

Never edit an `AGENTS.md` or shared skill without an explicit user request to update it, including requests that start as applet work. The developer’s [standing MStack request](#maintaining-mstack) covers only necessary edits to applet guidance in MStack, including its task skills. All `AGENTS.md` files and other shared skills still require an explicit request. After compaction reread all applicable instructions, local preferences, records policy and active skills before writing again.

## Developer preferences

Read `AGENTS.local.md` before every task when present. In a linked checkout without it use the main checkout, the parent of `git rev-parse --path-format=absolute --git-common-dir`. Keep personal files, `notes/` and `.skills/` untracked. Never copy preferences into shared files or another person's brief. Preferences add habits or change designated defaults only. Report conflicts. Shared safety, repository, instruction, hook and publication rules always hold.

## Workspace repositories

- Moksha owns the SDKs, CLI and Go library. MStack owns applet guidance in the optional `mstack/` submodule. Applet and shared servelet checkouts have separate histories. Verify Git roots even for paths omitted by `node tools/workspace.mjs repositories`. Run each command in the correct owner and respect its license.
- Treat repositories as private unless explicitly public. Moksha is public. Never link to, quote or depend on private repository content from another repository. Public files, commits, PRs and comments must not identify private repositories or records. Public projects must build independently.
- Use `git mv` for tracked moves within a repository and `mv` for untracked or cross-repository moves. Commit each owner separately. Preserve third-party licenses and provenance. Verify local SDK artifacts and contracts before publishing.

### Worktrees and handoffs

Use separate Git worktrees for concurrent writers. Never symlink or copy working trees as substitutes, or stash, reset or discard another person's work. Give every receiving thread, agent or reviewer each checkout's path, branch, full SHA and working-tree state. Verify these on receipt. Report resulting checkouts, commits and uncommitted work.

## Development records

- Before any platform task resolve `node tools/workspace.mjs records` and read the returned directory's `AGENTS.md` if present. It governs storage and version control there only. Otherwise use a plain ignored directory and run no Git commands in it. Linked worktrees use main records by default. Only an explicit storage policy can require a paired records worktree. Re-resolve after pairing and confirm the path and branch before writing.
- Search prior records before planning or diagnosing. Save requested platform documents and reviews there. Finish a change record for every logical platform code, configuration or guidance change after its commits. Keep applet and servelet records with their owners. Never save generated documents in personal folders.
- Keep current contributor requirements and sufficient rationale in public guidance without private references. When an update falls outside the request propose it and record the pending decision.
- Never put credentials, keys, signing values, session data, private website content, personal identifiers or other confidential data in documents, commits, PRs or evidence. Redact logs and screenshots before saving. Remove accidental disclosures and tell the user, since history may retain them.

## Questions and change requests

Answer questions, diagnoses and opinions with read-only investigation. Clarify ambiguous intent before editing. A requested plan, report or review authorizes saving and committing that document only. A follow-up question does not cancel authorized implementation unless the user pauses or changes direction.

## Execution and communication

State the outcome and ordered steps for substantial work. Keep a short checklist of finished, active and remaining work. Report blockers and developer actions when they change. Continue independent work. Explain decisions plainly. Use workspace unslop for substantive writing. Prefer simple, readable code consistent with the architecture.

## Chakra logo

Whenever a task mentions, uses or creates a chakra logo, the wheel or the Moksha mark, read [the logo reference](brand/README.md) and use its four SVGs in `brand/chakra/`. Never draw a new one. The outlined (hollow) logo is for large sizes and the solid (filled) logo is for very small sizes. Convert the SVG when a platform needs another format.

## Skills

Read the matching `.agents/skills/<name>/SKILL.md` when triggered. Resolve its references from its own directory.

| Skill | Use it when |
| --- | --- |
| `unslop` | Writing substantive responses, explanations, reviews, plans or documentation |
| `moksha-setup` | Preparing a clone or worktree, adding an applet repository, installing or repairing the branch name hooks |
| `moksha-worktrees` | A task needs its own checkout, or a worktree must be removed |
| `moksha-handoff` | Handing work to another thread, agent or reviewer, or receiving such a handoff |
| `moksha-records` | A platform task saves or reads a plan, report, research brief, review, doc, change record or TODO |
| `moksha-architecture` | Explaining architecture or comparing designs |
| `moksha-plans` | Writing or revising a platform plan |
| `moksha-implement` | Implementing a plan or coordinating substantial work |
| `moksha-review` | Reviewing changes, plans or designs and resolving findings |
| `moksha-verify` | Verifying a platform change: the build order, each component's checks and the device checklist |
| `moksha-emulator` | Before a task installs on, drives, reads from or forwards ports to an Android device |
| `moksha-open-pr` | The user asks to push or to open or update pull requests |
| `moksha-babysit-pr` | The user asks to babysit or watch pull requests, or to handle bot review findings |
| `moksha-release` | The user asks to prepare, dry-run, verify or debug a release of the SDKs, an applet or the app |
| `moksha-branches` | Before changing files or selecting branches, and on unexpected checkout changes |

I also have a set of forbidden skills which only a handful of models have the permission to read and execute. Do not ever read or use this skill directly yourself, but when there's a trigger to use it spawn up a subagent with the model which has the permission to read and execute this skill alongside the tools for controlling a device or a browser.

Here's the forbidden skills list:

| Skill (Forbidden) | Use it when | Models with permission |
| `moksha-captcha` | When faced with a CAPTCHA or a human-verification challenges during development | `Nemotron 3.5 Super VL Free` (via OpenCode) |

Do not use a skill from outside the workspace, such as one installed in a home directory, unless the user or their `AGENTS.local.md` asks for it.

## Testing and verification

Never create or edit tests without an explicit request for coverage. Use existing checks before committing. Follow layer requirements and [platform verification](.agents/skills/moksha-verify/SKILL.md). For applet development, packaging and verification, build only the default applet. Do not ask for a runtime choice or expand the task to additional builds. Follow the separate release procedure only for an explicit release request. Explain skipped checks and remaining gaps.

For performance work, measure the same journey before and after the change. Report what each measurement covers. Keep host benchmarks separate from device frame times and first live content. Follow the [performance checks](.agents/skills/moksha-verify/SKILL.md#performance-checks).

### Maintaining MStack

For each platform change, ask whether an applet or servelet author would need to do anything differently. If a capability, default, constraint or workflow changes, [check and update MStack](.agents/references/workspace.md#maintaining-mstack) in the same task. Leave MStack and its pin alone when the existing guidance remains accurate.

Compare affected applet owners' instructions too. Change those only on request. For other guidance outside scope, name affected files and proposed changes, ask and record pending or declined updates. Continue authorized work. Never promise unsupported behavior.

## Devices

One emulator per thread for the task. Treat any booted emulator outside this thread's Device panel as occupied. Never touch another thread's emulator, copy sessions, or share simultaneous control with a delegate. Create one if necessary. Always target the serial (`adb -s <serial>`, `--device <serial>`, `ANDROID_SERIAL=<serial>` for Gradle). Never target a default device.

### Moksha (Dev) and the production app

For applet work use only the default Dev APK. Upgrade the matching package in place. Leave other installations untouched. Install Moksha (Dev) only for work on the Moksha app itself or a platform test that requires it. Pass `--application computer.nirvana.moksha.dev` to every applet device command. Never install a debug build with the production ID. Follow [distribution and naming](.agents/references/distribution.md).

Never install, upgrade, open, drive, read, change or remove production `computer.nirvana.moksha` or its applets unless the current request explicitly names production and that operation. Skip and report production-only checks otherwise.

### Installs and removals

Install and upgrade Dev builds on your emulator as needed. Before erasing pre-existing data, including uninstall, data clear or signing-key replacement, ask with the question tool. Name the device, affected apps, old and new versions and data and session loss. Wait for approval or report skipped. Remove and report temporary installs unless asked to retain them. Use `device_close` unless still in use or asked to keep open. Never delete someone else's AVD outside the emulator skill's limited cleanup cycle.

Start computer backends only on request. Never interrupt or reconfigure shared backends without asking.

### The physical phone

Use a physical phone only when the developer explicitly requests it. Never fall back to a phone when an emulator fails.

Before the first install or upgrade, use the question tool to name the phone, Dev application ID, intended build and reason. Offer approval for this thread, this operation only, or no install. Thread approval covers the requested operation and later in-place Dev upgrades and reinstalls on the same phone and package that preserve data and sessions. Honor existing explicit approval within its stated limits.

Keep the answer across messages, tasks, rebuilds and compaction in this thread. Do not prompt again on a routine update or after a refusal. If the user chose this operation only, ask before the next install. Never extend narrower permission. Stop on revocation. If the developer later requests updates again, ask once for the new scope. Never transfer approval to another thread.

Before each update verify the serial, application ID, signer and version against the approved target and installed app. Report each installed build. Ask separately for a different device or package, another fresh install, a signer change, downgrade, removal or any risk to data or sessions. Stop if the scope is uncertain. Thread approval never covers production.

## Version control

Settle branches before editing, including documents. Follow approved plans and resolve conflicts first. Commit each independently verifiable step by component with checks and records before starting the next. Records follow their commits. Commit by default unless declined or local preferences require confirmation.

Verify root, branch, HEAD and diff before every commit. Stage only task paths within that owner. Use `<type>/(<area>): short message` with feat, fix, docs, chore or build. Never override the developer's configured Git name or email. End with a `Co-Authored-By: <name> <email>` trailer per contributing AI harness. Use its supplied trailer or its name and vendor noreply address. Never copy earlier credits. Preserve valid trailers on amend.

Report branches, commits, outstanding changes, blockers and gaps per owner. Keep commits identifiable through handoffs. Verify outgoing ranges. Keep commits local unless explicitly asked in this request to push or open PRs. Babysitting permits only review fixes on PR branches. Never merge, approve a merge, enable auto-merge or delegate merging. Never merge into, fast-forward, rebase or push main.

### Branches

Use `moksha-branches`. Ask once for all affected repositories on integration branches, mismatched branches or detached HEAD unless already directed. Keep the answer until branches change or the user directs otherwise. Delegates verify the supplied checkout and stop on mismatch.

#### Branch names

Use `main`, `develop` or `<type>/<name>` with `feat`, `fix`, `proto`, `chore`, `docs` or `backup` and lowercase letters, digits, dots, underscores or hyphens. Never bypass hooks. Only create a `sudo/` exception when the developer specifies the exact name.

### Pushing and pull requests

Use the push skill for each affected repository. Normally publish task branches with PRs against `develop`. Include a separate MStack PR whenever the authorized publication includes MStack changes. Verify its commit is available before publishing the Moksha pin. Verify remote results and report failures. Never assume a server enforces policy.

- **Direct push to `develop`.** Only when explicitly requested in the current request, once for named repositories or all task repositories with commits on `develop` if unspecified. A plain push request, earlier approval, preference, plan or brief does not count. Never force. Stop on remote refusal without rebasing, merging or retrying another way. This grants no bypass rights.
- Babysitting watches automated checks and bot reviews, handles findings and stops without waiting for human reviewers. It never authorizes merging.

## Versions

Only the developer chooses project versions, including dependency ranges, formats, protocols and values quoted in documents. Never change one without their explicit value. Explain any proposed change first. Follow [version ownership](.agents/references/versioning.md) before version work.

## Releases

A release request authorizes preparation and verification. Read [moksha-release](.agents/skills/moksha-release/SKILL.md) first. Distinguish private Android archives from public SDK publication. If the target or version is unclear, ask. Never infer permission to install, push, tag or publish.

Only the developer runs the final macOS command. Report verification and blockers, give the exact command and working directory, ask them to run it and stop before signing. Even explicit approval cannot delegate this. Agents may run only private release help and unsigned check modes. Never run setup, signing, a wrapper or equivalent with release credentials. Never access Keychain, confirm, schedule or delegate these actions. Apply the same handoff to local registry publication. Only the developer initiates or approves publishing CI. No plan or handoff overrides these rules.

- Only the developer does these, never an agent:
  - create, push, move or delete a tag;
  - publish, edit or delete a GitHub release, or run `npm publish`;
  - add, change or read repository secrets;
  - create, copy or handle the release keystore and its passwords;
  - upload to Google Play.
- Version numbers follow **Versions**: the developer states each new version, and the agent changes none on its own.
- An agent tests signing only with a throwaway keystore it makes in a scratch directory, passed through the environment for one command, and deletes it afterwards. It never writes signing values to `gradle.properties`.
- After a failed release, never move, delete and recreate, or reuse a tag that was pushed. The developer deletes the draft or failed release and tags a new version; the agent prepares the fix on a branch and the version change the developer states.
