---
name: moksha-architecture
description: Explain a Moksha user journey or compare architecture choices before planning.
---

# Architecture decisions

Start with one person and a concrete action. For a question, answer at the requested depth and stay read-only. Trace a real example through [the data path](../../../README.md#how-it-works) and [source map](../../references/workspace.md). Verify the current implementation before quoting a path. Explain an unfamiliar term at first use. Offer the component detail after the short explanation.

## Compare designs

1. Describe the current failure or cost and how to observe it. Separate measured results from predictions.
2. Show what someone installs, who draws the screen, where their browser and data live, and what happens after an upgrade, account change or lost connection. Include the applet author, distributor and platform maintainer.
3. Compare keeping the current design, the simplest viable change and any materially different option using the same criteria. Consider accessibility, latency, memory, storage, isolation, migration and maintenance. Ask which component could disappear and which complexity belongs in shared tooling.
4. Recommend one option. Give its largest cost, what evidence would change the decision and a small check that could disprove it. Revisit those criteria when challenged.
5. Distinguish a product decision from an implementation choice. Carry accepted decisions and unresolved risks into a plan only when requested. Do not infer implementation permission from discussion.
