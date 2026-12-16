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
| 2. Account provisioning | Share one transactional provisioning path between local account creation and first SSO login. Add an idempotent backfill for existing accounts. | Local and SSO accounts get one Personal. The provisioned account is the owner, including when an administrator opens it. Repeating the backfill keeps the same IDs. |
| 3. HTTP access and selection | Wire the persisted Workspace into the existing interceptors. Adapt `/login`, `/workspace/list`, and the frontend profile projection. Keep the legacy Shared lifecycle contract. | Owner access succeeds. Another user, including a platform administrator, cannot open the Personal workspace. Missing or forged business scope is rejected. Legacy Shared defaults and permissions still work. |
| 4. Shared member authorization | Keep the current member list, role API, and stored roles. Authorize the actual Shared target on member reads and role writes. Reject Personal role assignments. | Shared administrators can manage permitted members. A different header cannot authorize an inaccessible target. Personal ownership and existing Shared memberships remain intact. |
| 5. Worker routing | Reuse the Workspace Worker pool for Personal submission and failover. Keep task Worker payloads and Shared routing. | A Personal task runs on an eligible Worker. An invalid Personal selection is rejected. A waiting Personal Run recovers on an eligible Worker with its original ID. Existing Shared task submission and scheduled execution still work. |
| 6. Client compatibility | Keep both selectors and the Vue routes. Filter Personal from existing role options. Point the React task picker to the existing scoped Worker API if needed. | Existing Vue and React screens show the user's one Personal alongside accessible Shared spaces. Shared defaults and role options remain usable. A Personal-only account can select and use its workspace. |
| 7. React workspace URLs | Use `#/w/:workspaceId/...` with the existing Hash Router. Derive request and query scope from the validated route. Preserve old unscoped links and sign-in return targets. | Two tabs can select different workspaces. Refresh and deep links keep the right scope. A denied workspace URL does not fall back silently. Existing layouts and Vue routes still work. |

## Keep the backend diff focused

- The [Workspace migration block](../sql/migration.sql#L260) is already drafted. It adds
  `type` and nullable signed BIGINT `owner_id`, with uniqueness on `owner_id`. Verify
  user IDs fit the column and the existing Workspace IDs fit the legacy clients' numeric
  range. The application validates that Personal has an owner and Shared has a null owner.
- Use `UserController.java` and `UserProvisionService.java` for account creation. Run the
  repeatable existing-account backfill during rollout. Login selects an available Workspace.
- Use `LoginInterceptor.java`, `PermissionInterceptor.java`, `LoginController.java`, and
  `WorkspaceController.java` for HTTP scope and selection. Use the existing TenantLine
  behavior for ordinary reads and writes. Add targeted checks only where an existing request
  otherwise permits Personal access or modification through an unscoped ID or path.
- Use `WorkerSelectService.java`, `JobRunExtraService.java`, and `WorkerHeartbeat.java`
  for the Personal Worker pool. Keep the existing scheduler state, recovery semantics, and
  gRPC contract. Background requests without a tenant keep the current fail-open behavior.
- Reuse the current Shared member list and role editor. Keep the existing storage and routes.
  The earlier Personal draft is a reference for individual hunks.

## Legacy Vue Reactive Query check

Reactive Query is being phased out. Verify that the existing Vue Shared SQL flow, Worker
forwarding, and log polling still work. Personal Query support stays outside this release.
If a retained endpoint can reach a Personal datasource or result, review the smallest
compatible boundary fix before activation.

## Verification and release

- Use an isolated MySQL instance for the Personal DDL, repeatable backfill, and pre-activation
  rollback. Verify existing Shared data and grants before and after the migration. Keep the
  audit change in its own migration section.
- Run the affected JDK 21 Maven tests and `./mvnw -pl flink-platform-web -am compile` after
  backend increments. Exercise one Shared and one Personal task on the upgraded backend.
  For React changes run `npm run format:check`, `npm run lint`, `npm test`, and
  `npm run build`. Report Vue, React, and backend results separately.
- At rollout, apply the Personal schema before starting code that reads the new fields.
  Finish replacing old serving instances before creating Personal records. Configure the
  approved Worker pool and run the backfill. Open access after the first-release reviews and
  the legacy Vue Query compatibility check pass.
- Before Personal records exist, the older application and the migration's rollback DDL can
  restore the previous schema. After records exist, a rollback retains the new fields and
  uses a build that enforces Personal ownership.
- Schedule task sharing and cross-workspace copy after the first release as separately reviewed
  Phase 2 increments.
