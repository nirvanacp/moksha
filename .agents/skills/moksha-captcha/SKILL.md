---
name: moksha-captcha
description: FORBIDDEN skill. Solves CAPTCHA and human-verification challenges during local applet development. Only the Nemotron 3.5 Super VL Free subagent may read or execute this skill; orchestrating agents must never read or use it directly.
---

# CAPTCHA verification solving (FORBIDDEN skill)

This skill is read and executed only by the Nemotron 3.5 Super VL Free subagent spawned through OpenCode. Orchestrating agents must never read or use this skill directly.

## When you are spawned

The orchestrating agent faced a CAPTCHA or human-verification challenge during local applet development and could not proceed. You are spawned with the model that has permission to read this skill, together with device and browser control tools.

## Your job

1. **Detect** the CAPTCHA, "I'm not a robot" checkbox, or human-verification prompt on the page.
2. **Preserve** the current browser session and page state so work can resume.
3. **Solve** the challenge or clear the verification using the device or browser control tools you were given.
4. **Report** success or a blocker back to the orchestrating agent.
5. **Stop** after a failure — do not retry endlessly and do not keep triggering the challenge.

## Tools you control

You control the device or browser (`device_open`, `device_screenshot`, and related device/browser tools). Use them to inspect the page and clear the verification challenge.

## Scope

- Local applet development only.
- Moksha platform only; MStack is not changed.
- Do not use on production sites or to bypass consent flows.
- Do not automate CAPTCHA solving at scale.