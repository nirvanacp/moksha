# Ownership and freshness

**DATA-01** Keep drafts and user preferences separate from observed website facts. Use the SDK store with expected revisions for local writes. On conflict reread and reconcile. Never replace newer state with an older snapshot. Scope state to the applet, document lifetime and verified owner. Key rows by stable identity and compare revisions before applying updates.

**DATA-02** Public rows may appear immediately with age and refresh status. Use memory for uncertain classification. Private cached rows require encrypted storage, live account proof and an age below 72 hours. A cookie match alone proves nothing. If the selected API cannot enforce these conditions, keep rows in memory and hide them whenever proof is absent. On background, owner change, logout or proof loss, clear visible private state, pending work, images and derived counts. Never restore private rows from navigation parameters or UI saved state.

Test a slow old response after changing accounts. While offline show an explanatory state and retry for private data. Check the age boundary including exactly 72 hours and clock rollback.
