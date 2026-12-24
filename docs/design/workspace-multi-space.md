# Personal and Shared workspaces

**Status** First-release design. The audit column was committed independently.
See the [implementation plan](workspace-personal-implementation.md) for Personal work.

## First release

Give each account one Personal workspace. Both existing clients show it in the current selector
alongside authorized Shared workspaces. Users can save tasks, select an eligible Worker, run tasks,
and view their Runs through the existing screens. Vue keeps its current routes and workspace
selection behavior. React adds workspace-scoped hash URLs as an independently reviewed part of
the first release.

Shared member management uses the existing User APIs and `t_user.roles.workspaces`.
The role editor is intended for Shared grants. Private task sharing and cross-workspace copy
are Phase 2 and can ship after Personal and the React workspace URLs.

## Data and account lifecycle

Keep the existing `t_workspace` table and ID sequence. The
[Personal migration block](../upgrades/from-common-20261030-01.md#1-apply-compatible-schema-changes) adds two columns.

| Column | Contract |
| --- | --- |
| `type` | `PERSONAL` or `SHARED`. The `SHARED` default classifies the existing Workspace rows and lets older binaries continue inserting Shared rows during schema rollout. |
| `owner_id` | The account ID for Personal and NULL for Shared. The unique nullable index permits one Personal per account and multiple Shared workspaces. Validate the type and owner combination in the application. |

Account creation and first OIDC/CAS provisioning create Personal and write the owner's
`DEVELOPER` role to the existing role map in one transaction. An administrator-created account
owns its own Personal. Existing accounts currently keep their assigned workspaces on login.
Choose how to initialize their Personal workspace before rollout. Initialization must preserve
existing Shared grants and give the owner a stored `DEVELOPER` role.

## HTTP and client compatibility

Use the existing token checks, `X-Workspace-Id`, request context, and
[tenant handler](../../flink-platform-web/src/main/java/com/flink/platform/web/config/WorkspaceTenantLineHandler.java).
Personal provisioning writes the owner's `DEVELOPER` role. Business requests continue through
the existing role checks. The [permission follow-up](../../TODO.md#p1--scope-super_admin-to-system-management)
tracks stricter enforcement of Personal ownership and actual target authorization, along with
the change to global `SUPER_ADMIN` permissions.

Keep the existing API paths, numeric Workspace IDs, and response envelope. `/workspace/list`
places the caller's Personal first, followed by accessible Shared workspaces ordered by ID.
It includes the type needed to filter Personal from legacy role editors. Vue sends its saved
Workspace ID as an optional login hint. `/login` honors an accessible hint and otherwise uses
the first Workspace in the same list. Workspace administration supports Shared updates and deletes.
`SUPER_ADMIN` can also update Personal Workspace settings. `/user/info` and user management
endpoints return the stored role map. The client increment will filter Personal entries and
options in the role editor.

## React workspace URLs

Use the existing Hash Router with `#/w/:workspaceId/...` for workspace pages, including Dashboard,
Studio, Runs and run details, and Admin. The validated URL is the per-tab Workspace source.
Use its ID for the request header and workspace query keys. Refresh restores the same Workspace.
Handle a forbidden explicit Workspace as a route error. Resolve older unscoped links and login
return paths through the existing eligible workspace selection rules. Keep the layouts and
primary interactions of the existing pages.

## Worker selection and execution

Worker routing follows the existing task and Workspace configuration. A Personal workspace
created without a Worker list has an empty Workspace picker and no recovery candidates.
`SUPER_ADMIN` sets the initial Worker list through the existing Workspace update API.
Future assignment options are tracked in [TODO.md](../../TODO.md#personal-workspace-worker-assignment).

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

The [audit migration](../upgrades/from-common-20261030-01.md#2-backfill-and-reconcile-existing-data)
is a separate review and deployment. Audit queries
use its typed workspace column. The separate audit migration backfills usable historical
Workspace IDs from snapshots. Rows that remain null stay outside workspace-scoped audit results.

Phase 2 can add an owner-authorized read-only task snapshot and a separate task definition copy
operation. The latter requires source access and destination write permission and leaves
destination credentials, Worker selection, and other resource references for the user to bind.
