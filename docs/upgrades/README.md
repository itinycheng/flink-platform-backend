# Release upgrade runbooks

Find the runbook for your current and target releases. Each runbook lists the application,
configuration, deployment, and database changes for that release in execution order. For database
changes, apply compatible schema changes first, backfill existing data, and then tighten constraints.
For drafts, use the starting release in the filename and record the target once a release candidate is selected.

| Starting release | Target release | Scope | Status | Runbook |
| --- | --- | --- | --- | --- |
| `common-20261030-01` (`45636d8a`) | To be determined | Database, application, configuration, deployment | Draft | [Upgrade from common-20261030-01](from-common-20261030-01.md) |

The schema file defines the target structure for fresh installs. The migration log records historical
migrations by date. See [schema.sql](../sql/schema.sql) and [migration.sql](../sql/migration.sql).
