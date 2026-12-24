# Personal workspace implementation plan

**Status** First-release implementation plan. The audit change is separate. Review each
increment before reusing changes from the earlier Personal draft.

[Product scope](workspace-multi-space.md)

## Implementation sequence

Submit one increment at a time with its file list, tests, and remaining assumptions. Wait for the
owner to approve it before starting the next increment. The intermediate reviews are code
checkpoints. Public activation follows the release checks.

| Increment | Changes | Review evidence |
| --- | --- | --- |
| 0. Audit column | Separate review for `t_audit_log.workspace_id`, the audit writer, and existing tenant filtering. | Audit-only rollout. The audit migration assigns usable historical Workspace IDs and leaves unassignable rows with a null scope. |
| 1. Workspace model | Verify the existing Personal DDL block. Synchronize the fresh-install Workspace DDL and map its two fields in `Workspace.java`. | Old Shared IDs and grants are undisturbed. Repeated NULL owners are accepted, a second Personal for an owner is rejected, and an unused upgrade can be rolled back. |
| 2. Account provisioning | Create Personal and its stored `DEVELOPER` role in the account transaction. Decide how to initialize existing accounts before rollout. | Local and SSO account creation gives the new account one Personal. Verify that any existing-account initialization preserves Shared grants. |
| 3. HTTP access and selection | Adapt `/login` and `/workspace/list` and reuse the existing HTTP role checks. Return stored roles from `/user/info`. | A valid saved selection is honored. Personal is the default when available, with an eligible Shared fallback. Shared management remains usable. |
| 4. Shared member management | Reuse the current member list, role API, and stored roles. Filter the role editor in the client increment. Track stricter backend target authorization in [TODO.md](../../TODO.md). | Exercise existing Shared role management and verify that the updated editor lists only Shared assignments and options. |
| 5. Worker routing | Have `SUPER_ADMIN` set Personal Worker assignments through Workspace update. Retain existing Shared routing and task payloads. | Verify Personal task submission and recovery on an eligible Worker, and check existing Shared execution. |
| 6. Client compatibility | Keep both selectors and the Vue routes. Filter Personal from existing role options. Point the React task picker to the existing scoped Worker API if needed. | Existing Vue and React screens show the user's one Personal alongside accessible Shared spaces. Saved Shared selections and role options remain usable. A Personal-only account can select and use its workspace. |
| 7. React workspace URLs | Use `#/w/:workspaceId/...` with the existing Hash Router. Derive request and query scope from the validated route. Preserve old unscoped links and sign-in return targets. | Two tabs can select different workspaces. Refresh and deep links keep the right scope. A denied workspace URL does not fall back silently. Existing layouts and Vue routes still work. |

## Keep the backend diff focused

- The [Workspace migration block](../upgrades/from-common-20261030-01.md#1-apply-compatible-schema-changes) adds
  `type` and nullable signed BIGINT `owner_id`, with uniqueness on `owner_id`. Verify
  user IDs fit the column and the existing Workspace IDs fit the legacy clients' numeric
  range. The application validates that Personal has an owner and Shared has a null owner.
- Use `UserController.java` and `UserProvisionService.java` for account creation.
- Keep the existing HTTP interceptors and TenantLine behavior. Use `WorkspaceService.java`
  for the selection list shared by `LoginController.java` and `WorkspaceController.java`.
  The permission follow-up covers stricter ownership and target checks.
- Use `WorkerSelectService.java`, `JobRunExtraService.java`, and `WorkerHeartbeat.java`
  for the existing routing and recovery paths. Keep the scheduler state and gRPC contract. Background requests without a tenant keep the current fail-open behavior.
- Reuse the current Shared member list and role editor. Keep the existing storage and routes.
  The earlier Personal draft is a reference for individual hunks.

## Legacy Vue Reactive Query check

Reactive Query is being phased out. Verify that the existing Vue Shared SQL flow, Worker
forwarding, and log polling still work. Personal Query support stays outside this release.
If a retained endpoint can reach a Personal datasource or result, review the smallest
compatible boundary fix before activation.

## Verification and release

- Use an isolated MySQL instance for the Personal DDL, account provisioning, and pre-activation
  rollback. Verify existing Shared data and grants before and after the migration. Keep the
  audit change in its own migration section.
- Run the affected JDK 21 Maven tests and `./mvnw -pl flink-platform-web -am compile` after
  backend increments. Exercise one Shared and one Personal task on the upgraded backend.
  For React changes run `npm run format:check`, `npm run lint`, `npm test`, and
  `npm run build:prod`. Report Vue, React, and backend results separately.
- At rollout, apply the Personal schema before starting code that reads the new fields.
  Finish replacing old serving instances before creating Personal records. Configure the
  Worker assignments and settle existing-account initialization. Verify task submission and
  two-Worker recovery, then complete the first-release client and legacy Vue Query checks.
- Before Personal records exist, the older application and the migration's rollback DDL can
  restore the previous schema. After records exist, a rollback retains the new fields and
  uses a build that enforces Personal ownership.
- Schedule task sharing and cross-workspace copy after the first release as separately reviewed
  Phase 2 increments.
