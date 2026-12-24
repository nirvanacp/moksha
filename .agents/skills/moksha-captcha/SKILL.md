---
name: moksha-captcha
description: Orchestrate CAPTCHA and human-verification challenges during applet development by handing verification off to a subagent, preserving session and context, continuing other work, and resuming after verification.
---

# CAPTCHA verification orchestration

This Moksha-only skill keeps applet development moving when a CAPTCHA, an "I'm not a robot" checkbox, or a human-verification challenge appears. The primary agent detects the challenge, hands verification to a subagent, preserves the session, continues unrelated work, and resumes when verification succeeds.

## Scope

- Internal local development only.
- Moksha platform only; MStack is not changed.
- The skill arranges the hand-off and session preservation. The actual verification is performed by the subagent or a human through the device panel.
- It does not solve CAPTCHA images, OCR CAPTCHAs, or automatically click verification checkboxes on sites you do not control.

## When to invoke

Invoke this skill when an agent encounters a CAPTCHA or verification challenge during applet development that would otherwise block it.

## Lifecycle

1. **Detect.** Recognize a CAPTCHA, "I'm not a robot" check, or human-verification prompt during applet development.
2. **Preserve.** Keep the current browser session, page state, and development context intact so work can resume.
3. **Hand off.** Spawn a subagent through the OpenCode provider and ask it to perform the verification, or route a human through the device panel.
4. **Continue.** Work on unrelated development tasks in parallel while verification is pending.
5. **Resume.** Once verification succeeds, return to the blocked task with the preserved session.
6. **Report.** Report any remaining blocker and stop instead of repeatedly triggering the challenge.

## Subagent hand-off

When handing verification to a subagent, give it:

- The checkout path, branch and commit of the repository it touches.
- The URL or page where the challenge appears.
- What verification is needed (CAPTCHA, checkbox, etc.).
- The success condition (verification passed, challenge cleared).
- A report-back requirement: the subagent reports success or blocker, and does not keep retrying after failure.

## Records

Save any CAPTCHA-handling incident as a report in the development records (moksha-records), scoped to local development. Never store credentials, session tokens, or private website content.

## Boundaries

- Do not use this on production sites or to bypass consent flows.
- Do not automate solving CAPTCHAs at scale.
- If verification cannot be completed, report the blocker and stop.
