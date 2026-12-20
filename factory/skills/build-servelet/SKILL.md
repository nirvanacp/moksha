---
name: build-servelet
description: Add or change local Go service behavior. Excludes page scripts and native UI.
---

# Add or change local Go service behavior

Inputs include request schema, ownership and storage limits.

1. Inspect the service manifest and existing migrations. Specify a bounded request and failure envelope.
2. Implement the handler and migration. Run health, valid CRUD, conflict, invalid body, rollback and restart cases against disposable storage.
3. Run `moksha servelet check .`. Resolve failures before reporting success. A passing command covers only its own checks.

Consult [service](../../servelets/service.md), [verification](../../common/verification.md) as needed.

Return operation contract, schema change and restart evidence.
