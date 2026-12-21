# Ownership and freshness

**DATA-01** Keep drafts and user preferences separate from observed website facts. Use the SDK store with expected revisions for local writes. On conflict reread and reconcile. Never replace newer state with an older snapshot. Scope state to the applet, document lifetime and verified owner. Key rows by stable identity and compare revisions before applying updates.

**DATA-02** Public rows may appear immediately with age and refresh status. Use memory for uncertain classification. Private cached rows require encrypted storage, live account proof and an age below 72 hours. A cookie match alone proves nothing. If the selected API cannot enforce these conditions, keep rows in memory and hide them whenever proof is absent. On background, owner change, logout or proof loss, clear visible private state, pending work, images and derived counts. Never restore private rows from navigation parameters or UI saved state.

**DATA-03** Invalidate pending proof as well as accepted proof on navigation. First hide the rows and start a new account generation. After the intended navigation settles, bind the live identity read to that generation and the current document. Reject the result if either changes while awaiting it. A later navigation may happen before any proof is stored. Check the generation, document and owner again before applying each delayed row update.

Test a slow old response after changing accounts. Start a proof read, replace the document before it resolves, then return a matching owner from the old document. Assert that no private row can render until a new proof succeeds. While offline show an explanatory state and retry for private data. Check the age boundary including exactly 72 hours and clock rollback.

**DATA-04** For an embedded keyed feed, put the exact published key in the query arguments under feedKey. Omit this reserved argument for unkeyed feeds. A list publishes its own row keys and fields. A value feed produces one row with key value and a field named value containing the original object, primitive or null. Observe range [0, 1) and project value. Wait for the first publication before interpreting an empty result.
