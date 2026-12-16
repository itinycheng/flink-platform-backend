# Personal and Shared workspaces

**Status** First-release design. The audit column was committed independently.
See the [implementation plan](workspace-personal-implementation.md) for Personal work.

## First release

Give each account one Personal workspace. Both existing clients show it in the current selector
alongside authorized Shared workspaces. Users can save tasks, select an eligible Worker, run tasks,
and view their Runs through the existing screens. Vue keeps its current routes and workspace
selection behavior. React adds workspace-scoped hash URLs as an independently reviewed part of
the first release.

Shared already lists members and edits their roles through the existing User APIs and
`t_user.roles.workspaces`. Keep that model and its admin flow. This release adds target
authorization to Shared member operations and protects Personal from role assignment. Personal
is accessible only to its owner. Private task sharing and cross-workspace copy are Phase 2.
They can ship after Personal and the React workspace URLs.

## Data and account lifecycle

Keep the existing `t_workspace` table and ID sequence. The
[Personal migration block](../sql/migration.sql#L260) adds two columns.

| Column | Contract |
| --- | --- |
| `type` | `PERSONAL` or `SHARED`. The `SHARED` default classifies the existing Workspace rows and lets older binaries continue inserting Shared rows during schema rollout. |
| `owner_id` | The account ID for Personal and NULL for Shared. The unique nullable index permits one Personal per account and multiple Shared workspaces. Validate the type and owner combination in the application. |

Account creation and first OIDC/CAS provisioning create Personal in the same transaction. An
administrator-created account owns its own Personal. Initialize existing accounts with a
repeatable backfill before enabling the release. Preserve current Workspace IDs, resources, and
Shared grants.

## HTTP and client compatibility

Use the existing token checks, `X-Workspace-Id`, request context, and
[tenant handler](../../flink-platform-web/src/main/java/com/flink/platform/web/config/WorkspaceTenantLineHandler.java).
Validate the selected Workspace and its access before binding the request scope. Personal grants
its owner the existing `DEVELOPER` permission set for workspace operations. Platform authority and
Shared roles retain their current meanings. Personal ownership stays outside role assignment.

Keep the existing API paths, numeric Workspace IDs, and response envelope. `/workspace/list`
adds the caller's Personal and the type needed to filter it from legacy role editors. `/login`
honors a valid requested Workspace. Otherwise it selects the existing eligible Shared default,
then the caller's Personal. The old Workspace administration views continue to manage Shared.
Grant or deny access to the actual target ID on the server.

Keep the Shared member list and role editor. The backend checks permission on the target Shared
Workspace on member reads and role writes. The role editor filters out Personal, and the backend
rejects Personal role assignments sent directly to the existing API. Keep Shared roles, payloads,
and storage intact.

## React workspace URLs

Use the existing Hash Router with `#/w/:workspaceId/...` for workspace pages, including Dashboard,
Studio, Runs and run details, and Admin. The validated URL is the per-tab Workspace source.
Use its ID for the request header and workspace query keys. Refresh restores the same Workspace.
Handle a forbidden explicit Workspace as a route error. Resolve older unscoped links and login
return paths through the existing eligible workspace selection rules. Keep the layouts and
primary interactions of the existing pages.

## Worker selection and execution

Use the existing Worker registry and Workspace Worker selection. Configure one default pool of
eligible Workers for Personal and retain existing Shared assignments. Use the persisted Workspace
when choosing a submission or recovery Worker. The smoke check covers a Personal task completing
and a waiting Personal Run being picked up by another eligible Worker.

Keep Quartz, the Flow and Job execution lifecycle, gRPC, and existing
[cross-Shared workflow waits](flow-dependency-model.md#deliberate-dependencies-cross-workspaces)
on their current paths. Background operations retain the existing TenantLine fail-open behavior
when request context is absent. RPC message shapes, status polling, and scheduler state
transitions keep their existing contracts.

## Legacy Reactive Query

Reactive Query is being phased out. Keep the existing Vue Query flow working in Shared
workspaces, including request and result formats, Worker forwarding, and log polling. Personal
Query support is outside this release.

Verify that the retained endpoints cannot access Personal datasources or results. If the check
finds a gap, review a focused boundary fix while preserving the existing Vue flow.

## Separate work

The [audit migration](../sql/migration.sql#L235) is a separate review and deployment. Audit queries
use its typed workspace column. The separate audit migration backfills usable historical
Workspace IDs from snapshots. Rows that remain null stay outside workspace-scoped audit results.

Phase 2 can add an owner-authorized read-only task snapshot and a separate task definition copy
operation. The latter requires source access and destination write permission and leaves
destination credentials, Worker selection, and other resource references for the user to bind.
