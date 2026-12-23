# TODO

## AI integration and AI-native capability boundary

Track this as a long-term work item. The current first phase prepares the existing HTTP API and
data-safety boundaries before any model or Agent runtime is added.

See [the AI roadmap](docs/design/ai-roadmap.md) and [the architecture design](docs/design/ai-integration.md).

- [ ] Phase 0 — API and data readiness
- [ ] Phase 1 — AI context metadata
- [ ] Phase 2 — Read-only AI tool usage
- [ ] Phase 3 — Safe planning and controlled writes
- [ ] Phase 4 — Execution control and administration
- [ ] Phase 5 — External protocol adapters
- [ ] Phase 6 — Embedded AI experience

## P1 · Scope `SUPER_ADMIN` to System Management

Start immediately after the [multi-workspace rollout](docs/design/workspace-multi-space.md).
`SUPER_ADMIN` currently grants task permissions through the global-role check. Treat it as
a system manager that grants only `SYSTEM_MANAGE`.

- [ ] Make platform management APIs and UI routes usable with `SYSTEM_MANAGE` and no selected
      workspace. Use permission checks for system management and remove the arbitrary workspace
      fallback at login.
- [ ] Remove global-role shortcuts for `WORKSPACE_*` and `TASK_*` in the backend and frontend.
      Authorize the actual target workspace. Running or stopping tasks and enabling or disabling
      schedules in a Shared workspace requires an explicit role with `TASK_EXEC` there. Review
      role-grant paths so system administrators cannot grant themselves task access.
- [ ] Enforce Personal ownership for every account, including `SUPER_ADMIN`. An administrator
      uses their own Personal workspace through its owner role. Another user's Personal workspace
      stays out of their selector and role editor, and direct requests to view its resources or
      runs, assign roles, or execute tasks are denied. Preserve explicit system management access
      for Worker configuration. Check both the workspace
      header and target IDs in paths or payloads.
- [ ] Keep the stored `SUPER_ADMIN` value for the rollout. Review existing administrators who
      operate Shared tasks and grant `OPERATOR` only in the workspaces they support. Verify system
      management without workspace membership, Shared execution with and without an explicit
      grant, and Personal access for the owner and for another system administrator.

---

## Personal Workspace Worker Assignment

For the initial rollout, `SUPER_ADMIN` can configure `config.workers` through the existing
Workspace update API. The task picker and recovery continue to use the workspace's Worker list.

- [ ] Evaluate how new Personal workspaces should receive Workers without manual setup.
- [ ] Preserve existing Workspace Worker assignments when the new policy rolls out.

---

## Ad-hoc Job Logical Time

Flow-run schedule-time and concurrency semantics are documented in
[docs/design/schedule-time-concurrency.md](docs/design/schedule-time-concurrency.md). The remaining
gap outside that model is flow-less execution:

- [ ] Give ad-hoc job runs a persisted logical-time field, then define duplicate and concurrency
      rules at `job_id` scope.

---

## Execution Log Archival (`t_job_run` / `t_job_flow_run`)

Keep the hot tables small by moving aged rows into monthly-partitioned archive tables, so
operational queries stay fast as execution history grows over years. MySQL-only, no new
storage dependency.

See design: [docs/design/execution-log-archival.md](docs/design/execution-log-archival.md)

- [ ] DDL: `t_job_run_archive` / `t_job_flow_run_archive` with monthly RANGE partitions
- [ ] Archive job: batched move from hot to archive, transactional, idempotent on restart
- [ ] Partition maintenance job: provision next month's partition, evict partitions past
      `archive-retention-months`
- [ ] Config binding under `flink-platform.archive.*` (hot/archive retention, cron, batch size,
      per-table overrides, `mode: archive | delete`)
- [ ] Redirect dashboard/analytics queries (`countJobRunGroupByStatus`,
      `countJobFlowRunGroupByStatus`, date-range endpoints) to the archive table
- [ ] Backfill procedure documented for existing deployments
- [ ] When archiving run rows, denormalize the parent job/flow name + type into the archive
      row (run rows only carry `job_id`/`flow_id`, which dangle after a purge). No separate
      `t_job` / `t_job_flow` archive table — definitions are low-volume, and their deletion
      trail is already covered by the audit log.
- [ ] (Later) `JobRunArchiver` SPI for pluggable external targets (ClickHouse, S3, ...)

---

## Cross-Medium File Dispatch (HDFS ↔ S3)

`EnvironmentFileService` currently assumes **storage and the active dispatch environment
are on the same medium**. `EnvironmentFileAdapter.buildTempPath` derives tmp paths from
`storageService.getRootPath()` and fail-fasts when scheme mismatches. This works for
single-medium deployments but blocks legitimate hybrid setups:

- **MinIO + HDFS in the same machine room** — both deployed locally; want platform to
  dispatch to whichever medium the job needs (YARN session → HDFS, Flink-on-K8s → S3).
- **Hybrid cloud (machine room HDFS + AWS node)** — a single scheduler cluster spanning
  on-prem and cloud; AWS nodes ideally prefer S3 over HDFS-over-VPN.
- **Heterogeneous job mix** — storage on HDFS for reliability, but specific jobs read /
  write S3-compatible buckets via `s3a://`.

### What's Needed

- [ ] **Path-scheme-based routing** in `EnvironmentFileService.copyIfChanged` /
      `writeToFilePath`: pick adapter by URI scheme of the target path, falling back to
      `@Order` only when scheme is absent.
- [ ] **`buildTempPath(EnvironmentType, segments...)`** overload that lets caller specify
      medium explicitly; `DispatcherService` chooses by deploy mode (YARN_SESSION → HDFS,
      future K8S_S3 → S3, ...).
- [ ] **Per-call `onPrimaryCluster` check** instead of cached state: takes the call's
      target path scheme into account so cross-medium copies aren't incorrectly skipped.
- [ ] **Independent S3 tmp config** (e.g., `environment.s3.tmp-uri`) for the case where
      storage is on HDFS but dispatch needs to land on S3 — current "derive from storage
      rootPath" approach has no source of S3 bucket info in that scenario.
- [ ] (Optional) **Per-node adapter priority override** (env var or property) so AWS nodes
      can prefer S3 while machine-room nodes prefer HDFS within the same scheduler cluster.

### Out of Scope (for now)

- Acted on if/when a real user needs hybrid-medium dispatch. Single-medium deployments
  work fine with the current strict abstraction.

---

## Primary Cluster Marker — Stale `.main_cluster_id` After Switching

`StorageConfig.primaryClusterIdFilePath` writes a random-UUID marker file under the storage
root when the file is missing. `EnvironmentFileAdapter.checkOnPrimaryCluster` (e.g.
`S3FileAdapter`) only checks **whether the file exists**, never reads its content. This
means the marker validates *existence*, not *ownership*.

### Problem

- Switching primary cluster (DR failover, migration to a new bucket/HDFS, swapping storage
  endpoints) leaves the old marker file in place. Any new node mounting the same storage
  finds the file and decides it is "on the primary cluster" — even when it isn't.
- A demoted/old primary brought back online sees its old marker and resumes acting as
  primary → split-brain risk: two clusters writing job artifacts as if they own the
  storage.
- `if (!exists) createFile(UUID.randomUUID())` only writes on first boot; the UUID inside
  is never compared, so it serves no functional purpose today.

### Possible Solutions (to choose later)

1. **Explicit primary cluster ID via config** — declare `storage.primary-cluster-id` in
   yaml/Apollo/env. Marker file is overwritten on every startup with this ID; check
   compares file content against the configured ID. Switching primary = update one config
   value, no manual file deletion.
2. **Derive cluster ID from the storage's canonical location** — hash of
   `${type}://${endpoint}/${bucket}`. Same physical storage → same ID; changing storage
   automatically yields a new ID and obsoletes the old marker.
3. **Keep UUID + add content comparison + provide a CLI/admin endpoint** to manage
   (validate / delete / recreate) the marker. Documented runbook step for primary
   switches. Smallest change but still relies on operator discipline.
4. **Drop the file entirely; use existing distributed coordination** (MySQL ShedLock or a
   new ZK/etcd dependency) for primary election. Marker file becomes informational only.

### Notes

- Recommended starting point: solution 1 + content comparison from solution 3.
- Today's behavior is "first cluster to boot wins forever" — works only for green-field
  deployments that never change storage. Any real ops scenario (failover, migration,
  multi-region) breaks silently.

---

## Full Multi-Tenant Rollout — SQL-level Tenant Filter + TenantContext

> The SQL-layer tenant filter is already live (`@TenantId` + `WorkspaceTenantLineHandler`, 10 tables
> scoped, auto-applied to `getById` / `updateById` / `removeById` / custom queries). What remains is
> propagating `workspace_id` into background threads and deciding fail-open vs fail-close. Only the
> unfinished work is tracked below.

### Guardrail (don't redo)

- **Do not re-add a workspace membership check in `LoginInterceptor`** — it was tried and reverted as
  redundant. `PermissionInterceptor` already blocks a forged `X-Workspace-Id` on `@RequirePermission`
  endpoints; the tenant filter only needs to cover resource-level IDOR (a legit member fetching another
  workspace's row by id).

### The core problem to solve for full rollout

`workspace_id` only exists on HTTP threads (`RequestContext` set by `LoginInterceptor`).
Background / internal threads have none, so scoped-table queries there run **across all workspaces**
(fail-open). Today this is *functionally* safe: the background chain
(`FlowRunCoordinator → FlowExecuteThread → JobExecuteThread`) addresses every scoped table by a precise
key (PK, or `(jobId, flowRunId)`), never a "list all rows in my workspace" query, so the missing filter
changes no result. It becomes a problem the moment (a) a background query starts relying on the filter
to narrow results, or (b) we flip to fail-close (below). Fix = let any entry point populate
`RequestContext`, using two explicit scopes: `runAs(workspaceId, ...)` (already present — the primitive
the entry points below will call) and `runWithoutTenant(...)` (still to be added).

### Work inventory (background context propagation)

**Thread propagation — THE key lever, 1 file:**
- [ ] `ThreadUtil` — decorate task submission to capture the submitting thread's `RequestContext`
      and restore it in the worker thread. All pools go through `ThreadUtil.new*`
      (`FlowExecuteThread`, `JobExecuteThread` virtual, gRPC executor, `CommandMonitor`,
      `ReactiveService`, `WorkerHeartbeat`). Note: a plain `ThreadLocal` does **not** cross a pool
      boundary on its own, and `InheritableThreadLocal` doesn't help with pooled/reused threads — so
      this capture/restore decoration is what actually propagates context down the
      `Quartz → FlowExecuteThread → JobExecuteThread` chain.

**Entry points — set context (`runAs`), workspace comes from the domain object:**
- [ ] `FlowExecuteThread.run` — `runAs(jobFlowRun.getWorkspaceId())`. This is the anchor: it cannot be
      inherited from the `@Scheduled` dispatcher thread (which has no context), so it must be set here.
      Once set, `ThreadUtil` propagation carries it down to `JobExecuteThread` automatically —
      `JobExecuteThread` (holds only `flowRunId`, no workspaceId) then needs no change.
- [ ] `JobFlowRunner.execute` (Quartz) — `runAs(jobFlow.getWorkspaceId())`.
- [ ] `JobGrpcServer` (`processJob` / `killJob` / `savepointJob` / `getJobStatus`) — the remote
      handler also has no context; load JobRun by `jobRunId`, then `runAs(workspaceId)`.

**Entry points — explicit global scans (`runWithoutTenant`, to be added):**
- [ ] `FlowRunCoordinator.drainAndExecute` (@Scheduled) — `listExecutableRunsOnHost(...)` is a genuine
  cross-workspace scan (a worker adopts every workspace's runs on this host). MUST be
      `runWithoutTenant`, not `runAs`.
- [ ] Cron `JobsInJobListStatusChecker` / `UnscheduledJobFlowChecker`, `CommandMonitor` — only if they
      touch scoped tables.

**Optional cleanup (net code reduction):**
- [ ] Remove now-redundant `setWorkspaceId(requireWorkspaceId())` and
      `.eq(workspaceId, requireWorkspaceId())` from ~10 controllers (interceptor does it).

**Policy decision — fail-open vs fail-close:**
- [ ] Decide whether "no context on a scoped-table query" stays **fail-open** (current) or becomes
      **fail-close** (throw). Hard prerequisite for fail-close: every background entry point above must
      first declare `runAs` / `runWithoutTenant`, otherwise the whole
      `FlowRunCoordinator → FlowExecuteThread → JobExecuteThread` chain throws on its first scoped query.
      Also audit raw SQL / JOINs (see Known limits) — the interceptor can't rewrite those, so they
      would silently bypass a fail-close guard.

### Known limits (SQL-layer approach)

- Raw / hand-written SQL and complex JOINs may not be rewritten reliably — audit needed.
- Guarantees MP-mapped column, not the physical DB column (schema/migration owns that).
- Unique constraints that must be per-workspace need `workspace_id` in the composite index.

---

## Failover Hardening — Split-Brain Safety for Reassigned Flow Runs

Centerless scheduler; ownership = `t_job_flow_run.host`; failover = `WorkerHeartbeat.reassignOrphans`
rewriting `host` once a worker's heartbeat is older than `HEARTBEAT_TIMEOUT` (5 min). Core risk: a node
deemed unhealthy keeps executing while a peer takes the run over → **double run**. The design below
mirrors what Airflow (job-heartbeat + zombie reaper + `LocalTaskJob` self-kill + `try_number` identity +
"adopt orphaned tasks") and DolphinScheduler (registry heartbeat + `host`-column ownership +
fault-tolerance re-dispatch) do, but stays MySQL-only / no ZooKeeper / no new scheduled loops.

### Guiding split by job type (decides how much each layer matters)

- **A-class — externalized execution (Flink/Spark on YARN/K8s):** once the app_id is persisted, any node
  just polls; re-run needs only submit-idempotency + reattach-by-app_id. "Problem is small."
- **B-class — local execution (shell / python / mysql-jdbc):** runs inside the executor node's process
  (`Runtime.exec`, tracked in `CommandExecutor.RUNNING_MAP`). A takeover re-runs from scratch; the only way
  to prevent a concurrent double-run is the old owner **killing its own local process** on lease loss.

### Deferred work (ROI order)

- [x] **P2 · Conditional host reassignment (fence).** `WorkerHeartbeat.reassignFlowRunsOf` groups
      candidate runs by target host and updates bounded batches through
      `updateHostsIfOwnedBy(ids, expectedHost, targetHost, expectedStatuses)`. Only rows still owned
      by the observed dead host and in a non-terminal state are moved; the returned count includes
      only rows the conditional update changed.
- [ ] **P2 · Submit idempotency guard (no schema, no timer).** In `ProcessJobService.processJob` /
      `CommandExecutor.exec`: if `jobRunId` already in `RUNNING_MAP`, or the job_run already has an app_id /
      is already RUNNING → do NOT resubmit, attach/return instead. `RUNNING_MAP.put` currently overwrites
      without a contains-check, so concurrent same-`jobRunId` submits are not deduped today.
- [ ] **P2 · Persist app_id ASAP.** Today `ProcessJobService.processJob` writes status+app_id only in
      step 5, *after* `exec()` returns. Write the app_id the moment it is known (inside `execCommand`), to
      shrink the "submitted to cluster but app_id not yet in DB" window.
- [ ] **P3 · Executor-side self-kill on lease expiry (B-class).** Reuse the *existing* `CommandMonitor`
      2s loop (`scheduleWithFixedDelay(...,5,2,SECONDS)`): when this node's heartbeat lease is expired,
      iterate `RUNNING_MAP` and `killCommand` each (recursive PID kill via `ShellTask.cancel` /
      `CommandUtil.forceKill` already exists — local op, works under DB partition). Lease = last successful
      `WorkerHeartbeat.reportHeartbeat` write; hold it in a tiny static (the reverted `WorkerLease`,
      ~40 lines, one `AtomicLong`). **No new scheduled task** — renew hooks into the existing 30s heartbeat,
      kill-check into the existing CommandMonitor loop.
- [ ] **Redispatch semantics: `CREATED` instead of `KILLED` on failover.** Failover ≠ failure. On transfer,
      reset the job_run to `CREATED` **and reselect `host`** (via `workerSelectService.randomWorker(routeUrl)`)
      so a live node re-executes it (same row, no retry consumed, no bogus failure). Keep `KILLED` only for
      *user-initiated* stop (`killFlowRun` when flow is KILLABLE/terminal) — add a separate
      `redispatchJob(jobRunId)` path, don't change `killJob`. Order matters: **kill local process first,
      then set CREATED** (else double run). A-class caveat: if an app_id already exists, keep monitoring
      (reattach) — only reset to CREATED when no app_id was obtained. Crash case (not partition): the dead
      node can't self-reset; the reassign/takeover path must reset its leftover job_runs on its behalf.
- [ ] **Phase 1 · Idempotent task identity (optional backstop).** Add `attempt` column to `t_job_run` +
      `UNIQUE(flow_run_id, job_id, attempt)`; `createJobRun` inserts next attempt and reads-existing on
      duplicate-key. Collapses the "two job_run rows created" race to one row. Deprioritized: the sharper
      double-submit ("same row submitted twice") is handled by P2's guard, not this constraint. Retries
      today create a new row per attempt (`JobExecuteThread` counts existing runs), so the unique key MUST
      include `attempt`; backfill existing rows by id order. = Airflow `try_number`.
- [ ] **Phase 4/5 · Architectural convergence (only if we want to delete the old path).** Add
      `lease_expire_at` to `t_job_flow_run`; make `drainAndExecute` claim via atomic CAS
      `UPDATE ... SET host=me, lease=now+TTL WHERE (host=me OR lease_expire_at<now) AND <non-terminal>`
      (+ `SKIP LOCKED` on the select). Stealing becomes a side effect of normal drain → **delete
      `reassignOrphans` + its `@SchedulerLock`**. Collapses 4 overlapping coordination primitives
      (heartbeat / host / ShedLock / Quartz) into one lease.
- [ ] **Liveness latency knob (no code, config).** MySQL-heartbeat death detection is coarse (5 min) vs
      ZK sub-second. If failover is too slow, shorten heartbeat interval + `HEARTBEAT_TIMEOUT` (e.g.
      15s / 45s) for near-second failover, at the cost of more frequent heartbeat writes. Keep the
      self-fence timeout `< HEARTBEAT_TIMEOUT` with a safety gap.

### Key design decisions (locked in during design discussion)

- **The lease's only irreplaceable role is B-class executor self-kill.** For A-class, submit-idempotency +
  reattach make it redundant. If the platform ever ran only Flink/YARN jobs, the lease could be dropped.
- **Orchestrator host (`t_job_flow_run.host`) ≠ executor host (`t_job_run.host`).** The local subprocess
  lives on the *executor*; self-kill therefore belongs on the executor side (`CommandMonitor`), gated by
  *that* node's heartbeat lease — not the orchestrator's. `reassignOrphans` only rewrites the orchestrator
  host today.
- **Prefer CAS / atomic conditional UPDATE over `SELECT ... FOR UPDATE`.** FOR UPDATE only fits the short
  claim critical section, can't own a run for its (minutes–hours) lifetime, and gives an uncontrollable
  fencing window on connection drop. It does not solve the lease/liveness layer where failover actually
  lives, and is heavier (explicit tx, MySQL 8, connection discipline) for equivalent claim power.
- **True exactly-once needs resource-layer fencing** (deterministic Flink jobName / dedup key so the
  cluster rejects duplicates). DB-only can guarantee "orchestration not duplicated / job_run not
  re-created", not the one submit a partitioned node makes without touching the DB.

---

## Job Launch Claim — Uncertain Submit

Follow-up after the flow-run state-machine work. `ProcessJobService.processJob` claims the run with
`CREATED -> SUBMITTED` before `exec(command)`, so a duplicate process request cannot submit it
twice and the row is active during submission. Any failure after the claim is settled by the
flow-side caller as `SUBMITTED -> ERROR`; an exception during `exec` or callback persistence
requests cancellation best-effort first. Before launch, the worker skips a run that is no longer
`SUBMITTED`. Concurrent kill is handled by `KillJobService`; if it runs before the resource exists,
the request may miss it. `KILLED` records the cancellation request, not confirmed external exit.
The remaining risk is the uncertain case: if the gRPC call fails after the claim (no stub deadline,
worker crash, step 5's DB write failure, or a lost reply), the flow side cannot tell it from a
confirmed local failure and writes `ERROR` too:

- `JobRunStateService.completeWithError` accepts `CREATED` and `SUBMITTED`, so a claimed run is not
  adopted for polling after a failed call. A resource that started despite the reported failure
  needs manual cleanup; the deterministic application tag makes it findable.
- A late step-5 write no longer overwrites a terminal row, but the remote job may still be running
  without a tracked active row.

The `processRemoteJob` catch has been removed (unified into the `callOnce` catch), which accepts one
`retryInterval` of delay before polling resumes after a lost reply. That trade-off is settled; the
ordering below is not.

- [x] Claim the run with `CREATED -> SUBMITTED` before `exec`, so the flow side can tell "claimed"
      from "not claimed".
- [x] Guard the step-5 callback with an unfinished-status predicate; a late worker write cannot
      resurrect a terminal row.
- [ ] Settle an uncertain claim by querying the worker (the former `JobRunLaunchService.settlePending`
      / `recoverStaleLaunch` idea) instead of failing it locally.
- [ ] **P2 · Preserve active job runs across transient reads.** This predates the state machine:
      if `JobExecuteThread.callOnce` cannot read an existing `SUBMITTED`/`RUNNING` run, its local
      status becomes `ERROR` and a configured retry may create a second run. After migration,
      retry the read without consuming job retries or losing the active run id.

Code anchors: `ProcessJobService.processJob` — the `CREATED -> SUBMITTED` claim, the `buildCommand`
call, the `exec(command)` submit, and the conditional status update that persists the result;
`JobExecuteThread.processRemoteJob`;
`JobRunStateService.completeWithError`.

Related: the "Persist app_id ASAP" item under Failover Hardening.

---

## Flink Submission Timeout — Orphan YARN App and Duplicate Run

**Status:** seen once; root cause unconfirmed. The current submission-grace and timeout changes
reduce the suspected duplicate windows; reproduce and verify later.

In the observed incident, a Flink submission hit `worker.flink-submission-timeout` (5m), the
YARN app kept running, and a retry submitted a second app. Cancellation was not confirmed.

Suspected chains (all visible in current code, none confirmed):

- App id parsed but the tag lookup misses → an early `FAILURE` used to trigger retry. The status
  fetcher now waits until the submission timeout plus one minute has elapsed.
- No appId/jobId parsed after a client timeout → the run used to become `KILLED` immediately. It
  now stays `SUBMITTED` for tag lookup after a best-effort cancellation request.
- Cancellation can still miss an application that registers after the request; a later status
  lookup observes it, but does not retry the cancellation automatically.

`flink run` uses `-d`, so a 5m wait means the client itself hung. The Flink cancellation path
requests a YARN kill by tag, but a missing report makes that request a no-op. Retries create a new
run with a new `tag_<jobRunId>`; they do not cancel an orphan from the previous attempt.

Verify when reproducing:

- [ ] App id on stdout or stderr? `extractAppIdAndJobId` reads only `STD`.
- [ ] Worker log: two `Exec command:` lines and/or `No application found for tag`.
- [ ] `t_job_run` attempt 1: `exited=false`, `exitValue=1`, empty `appId`; `KILLED` vs
      `SUBMITTED -> FAILURE` tells the chains apart.
- [ ] YARN: two apps, same name, different tags; the first starts after attempt 1 ended.

Remaining risk: an application may register after the bounded grace or after the one-shot kill
request. Measure that window before adding recovery or repeated cancellation machinery.

---

## Prevent Purge of Active Runs

`/jobInfo/purge/{jobId}` checks whether the job is still in a flow DAG, but
`JobInfoService.removeAllById` deletes all of its run rows without checking their status.
`/jobFlow/purge/{flowId}` requires the definition to be `DELETE`, but
`JobFlowService.deleteAllById` likewise deletes all child run rows; definition status does not
prove that earlier runs have finished. A purge racing with submission can make
`JobRunStateService.updateFromReport` return `NOT_FOUND` after an external resource starts.

- [ ] Reject both purge operations while any affected job or flow run has an unfinished status.
      Coordinate the check with deletion and run creation so a new run cannot appear between them;
      retain completed history deletion behavior.

---

## Per-Type Kill Idempotency in `CommandExecutor.killCommand`

The job-run conditional-state increment has landed. Keep the call site in
`ProcessJobService.processJob` uniform. The two `SUB_FLOW` increments are specified in
[sub-flow job-run cancellation](docs/design/subflow-job-run-cancellation.md).

Context: once `exec(command)` returns, the external resource may already exist. If the callback
status cannot be persisted, the `finally` block calls `executor.killCommand(command)` best-effort
and the exception propagates, so `JobExecuteThread` writes `SUBMITTED -> ERROR` and stops polling.
The call site should stay type-agnostic: each executor decides what a kill means.

A shared "skip the kill for async jobs" rule is not writable from the service. Whether a kill is
needed depends on facts only the type knows: whether the resource outlives `exec` (flink/subflow,
yes; shell/sql/condition/dependent, no), whether the caller can re-observe it
(`YarnStatusFetcher`/`SubFlowStatusFetcher` vs `DefaultStatusFetcher`, which only echoes the row),
and whether the retry loop would launch a duplicate (`JobExecuteThread` creates a new run once the
row is terminal `ERROR`). The failure cause is ambiguous too: the same exception can leave the row
at `SUBMITTED` (write failed) or at a different status (rejection read failed).

Contract to enforce, in the interface javadoc (a minimal `KillResult` is optional):

- [ ] Nothing to kill / target already terminal → return normally; do not rely on the caller
      swallowing exceptions for idempotency.
- [ ] Repeated calls must not harm another job. Flink's deterministic tag and subflow's CAS-based
      `requestKill` already satisfy this; shell does not (below).
- [ ] "Target not found" must be logged or measured, not a silent no-op.

Gaps:

- [x] **P0 · subflow creation/association race.** Create the child flow run and persist its ID
      on the parent job run in the same short admission transaction. Use a narrow transactional
      `onCreated` hook with a conditional parent-row UPDATE; it rolls back child creation if
      cancellation won. Child terminal waiting remains a separate increment in the linked
      design.
- [ ] **Deferred · Preserve the subflow link after a local error.** `completeWithError` still
      replaces the parent job run's whole `backInfo` with an error callback. If child cancellation
      also failed, this erases the committed child ID and leaves no automatic retry path. Revisit
      immutable child association or an atomic merge separately from the creation/cancel race.
- [x] **P0 · Propagate subflow creation exceptions.** `FlowCommandExecutor.execCommand` now
      propagates trigger exceptions. The admission hook rolls back child creation when the parent
      has left `SUBMITTED`; `ProcessJobService` attempts child cleanup after an exception, and
      `completeWithError` cannot replace `KILLING`. Failed cleanup and link preservation remain
      tracked above.
- [ ] **Deferred · Define subflow failure versus cancellation precedence.** A non-runnable child
      or blocked admission still returns `FAILURE`. `updateFromReport` permits a terminal report
      to replace `KILLING`, so a cancel request that writes first can still end as `FAILURE`.
      Decide whether this completion-wins outcome is intended or these callbacks should be
      fenced to `SUBMITTED` before changing the state rule.
- [ ] **P1 · shell.** `CommandUtil.forceKill` kills by pid with no identity check; killing a
      recycled pid can hit an unrelated process. Validate process identity (start time or command
      marker) before killing. `task == null` plus missing `backInfo` is also a silent no-op.
- [ ] **P2 · flink.** `FlinkYarnTask.cancel` logs and returns for session-cluster mode, so that
      deploy mode has no kill path. `getStatusReportWithRetry` picks `applications.getFirst()` when
      a tag maps to several apps. (The `@Retryable` on `killApplication` and the terminal-state
      skip are the good parts; keep them.)
- [ ] **P3 · sql/hive.** Make "no active statement → return" explicit rather than depending on
      `statement.cancel()` being harmless after completion.
- [ ] **Job-run stop time has mixed origins.** Flink status polling stores YARN application
      `finishTime` (or a local fallback), while `KillJobService.killJob` stores local time after
      cancellation. Which path wins the status race determines the meaning of `t_job_run.stop_time`;
      the current YARN kill call can return before the application is terminal.

Code anchors: `ProcessJobService.processJob`, `CommandExecutor.killCommand` and its five
implementations, `ShellTask.cancel`, `SqlTask.cancel`, `FlinkYarnTask.cancel`,
`FlowCommandExecutor.killCommand`, `CommandUtil.forceKill`, `YarnAppService.killApplication`.

Related: [Job Launch Claim — Uncertain Submit](#job-launch-claim--uncertain-submit) above and the
"Persist app_id ASAP" item under Failover Hardening.

---

## KILLING Job-Run Settlement

`KILLING` is durable cancellation intent for every job type: it fences late launch callbacks and
lets a repeated request retry the executor's kill operation. `KILLED` records that the scheduler
finished logical cancellation; it does not confirm the external resource stopped. A flow run in
`KILLING` waits for its child job runs to leave nonterminal states, so a job run needs a bounded
path out of `KILLING`.

A job run can stay `KILLING` forever. Only flow runs in `KILLING` drive kill retries
(`FlowRunCoordinator`, 2s), so these cases have no driver:

- a job run killed on its own while its flow run is still `RUNNING` (the direct job-run kill
  endpoint is deprecated in favor of killing the owning flow run);
- a dead job host — every gRPC kill fails and `WorkerHeartbeat` reassigns flow runs only;
- `killJob` failing repeatedly before `confirmKilled` (e.g. no supported executor).

- [ ] **Dead job host fast path (no schema, deferred).** In
      `FlowRunKillService.cleanupAfterKilling`, before `attemptToKillJob`, resolve the child's
      host with `Worker.isActive()`. An unreachable host can never confirm, so settle the job run
      `KILLED` with an "executor unreachable; external cleanup unconfirmed" marker and alert; the
      next cleanup round then confirms the flow. `KILLED` still does not prove the external
      resource stopped; use the deterministic application tag for manual cleanup. Decision for
      now: keep the existing infinite 2s retry.
- [ ] Periodic scan of `KILLING` job runs that retries `killJob`, independent of flow-run status.
- [ ] Bounded settlement with a persisted `killing_since` (no update-time column today): on
      deadline, inactive host, or no supported executor, settle `KILLED` as external cleanup
      unconfirmed and alert. Requires a persisted cancellation timestamp and cleanup record, with
      schema migration before backend deployment.
- [ ] Display `KILLING` for job runs in the embedded UI and align the status contract with the
      separate `runnelo-ui` project.

---

## Job Status Polling — Fixed 5s Interval

`JobExecuteThread.updateAndWaitForComplete` polls the worker via `getJobStatus` every
`FIVE_SECOND_MILLIS` (5s), independent of job duration; `FlowExecuteThread` waits on the same
constant for its DAG loop. Consequences:

- Short jobs: completion is observed up to 5s late per vertex, so a DAG of quick jobs pays that
  latency at every step.
- Long jobs: a multi-hour run issues thousands of status RPCs and INFO log lines it does not need
  (the conditional update is skipped when the status is unchanged, so the cost is RPC + logging,
  not a DB write per poll); multiplied by concurrent jobs this is steady background load.
- No per-job or per-job-type tuning, and no backoff once a job has been running for a while.

Not a correctness issue: the worker's status remains the source of truth, and kill goes to the
worker directly (`KillJobService`), so the interval only affects convergence latency and load.

- [ ] Choose the mechanism: adaptive backoff (e.g. 1s → 30s cap, reset on status change),
      per-job/per-type configuration, or worker push with polling as the fallback.
- [ ] Keep a short interval right after submit and after each observed state change so fast jobs
      stay responsive.
- [ ] Keep the wait loop responsive to flow kill and shutdown while sleeping.
- [ ] Abort the wait loop on ownership change with a memory check, not a DB read:
      `FlowRunCoordinator.isOwnedByAnotherWorker(flowRunId)` is a map lookup refreshed by the
      existing 5s batched query (`refreshInFlightHost`); reuse it here and to short-circuit
      `checkFlowAction`.
- [ ] Decide whether `FlowExecuteThread`'s 5s DAG wait loop shares the same knob or stays separate.

Code anchors: `JobExecuteThread.updateAndWaitForComplete` — the
`ThreadUtil.sleep(FIVE_SECOND_MILLIS)` after each `getJobStatus`; `FlowExecuteThread.execute` — the
`ThreadUtil.safeSleep(FIVE_SECOND_MILLIS)` DAG wait loop.

---

## Cross-Timezone Scheduling — Per-Job Timezone (Layered Default)

### Problem

Timezone is **implicit and globally singular** today. `Constant.GLOBAL_TIME_ZONE =
TimeZone.getDefault()` is the only source; everything (`DateUtil`, variable interpolation,
Quartz) funnels through it. There is **no timezone field** on any job/flow, and Quartz
triggers are built **without** `.inTimeZone(...)`, so they capture the JVM default at
creation time and freeze it into the Quartz JDBC store.

Consequences for a system deployed across China and the US:

- **Same cron fires at different absolute instants** depending on each node's JVM default
  timezone; containers default to UTC, not the host region.
- **A single deployment cannot serve multiple timezones.** With region-isolated deployments
  (separate DBs per region) this is fine, but a single-deployment setup running
  globally-distributed jobs cannot express "this job runs on Beijing time, that one on New
  York time".
- **`${time:...}` interpolation** (`TimeVariableResolver`, `cur*` uses `LocalDate.now()` /
  `LocalDateTime.now()` with no zone) resolves the wrong "today" across the date boundary —
  a data-correctness bug (wrong partition), not just a display issue.
- **DST**: only a *named* zone (`America/New_York`) keeps wall-clock time stable across DST;
  a fixed offset (`GMT-5` / `+08:00`) drifts one hour twice a year.

### Solution — Layered Timezone

**Global default timezone (deployment-level) + optional per-job override (job-level).**
When a job declares no timezone, fall back to the global default. This is the minimal
implementation that unlocks cross-region scheduling while staying fully backward compatible:

- Single-deployment-multi-timezone → set a timezone per job. ✅
- Region-isolated deployments (China/US split, separate DBs) → leave every job blank,
  all use the deployment default → **behaves identically to today**. ✅
- Existing rows (`time_zone` NULL) → equal the deployment default = current behavior. ✅
  (No breaking change to old data.)

### Timezone Resolution (single decision point)

Add one helper, e.g. `TimeZoneUtil.resolveZone(JobFlow/JobFlowRun)`:

```
job.timeZone (if set)  →  global default timezone  →  (global default = configurable /
                                                        -Duser.timezone, else JVM default)
```

Everything that touches timezone calls this — never `TimeZone.getDefault()` directly.
Guard: only accept **named** zones (`ZoneId.of(...)`), reject fixed offsets in validation so
DST always works.

### Files to Change

- [ ] `docs/sql/schema.sql` — `t_job_flow` + `t_job_flow_run`: add
      `time_zone varchar(64) DEFAULT NULL COMMENT 'schedule timezone; null = deployment default'`
- [ ] `flink-platform-dao/.../entity/JobFlow.java` + `JobFlowRun.java` — add `String timeZone`
- [ ] `flink-platform-common/.../util/TimeZoneUtil.java` (new) — `resolveZone(...)` layered
      fallback + named-zone validation; keep `Constant.GLOBAL_TIME_ZONE` as the last-resort
      default (optionally make the global default a config property instead of pure
      `TimeZone.getDefault()`)
- [ ] `flink-platform-web/.../quartz/QuartzSpec.java` — add `TimeZone getTimeZone()`
- [ ] `flink-platform-web/.../quartz/JobFlowQuartzSpec.java` — snapshot
      `resolveZone(jobFlow)`
- [ ] `flink-platform-web/.../quartz/QuartzService.java` — configure the trigger with
      `cronSchedule(cron).inTimeZone(quartzInfo.getTimeZone())`
- [ ] `flink-platform-web/.../quartz/QuartzUtil.java` — make cron calculation and validation
      accept the resolved zone and call `cronExpression.setTimeZone(...)`; update the preview and
      dependency callers so their windows match actual firing
- [ ] `flink-platform-web/.../variable/TimeVariableResolver.java` — `cur*` providers use
      `LocalDate.now(zone)` / `LocalDateTime.now(zone)`; `biz*` anchor (`scheduleTime`)
      converted with the same zone. Zone comes from the job being resolved.
- [ ] `JobFlowRunner` — ensure `scheduleTime` (anchor of `biz*` vars) is stored
      consistently with the job's zone
- [ ] Frontend — one optional "timezone" dropdown on the flow edit page (blank = default).
      No per-user timezone UI.

### Deployment (independent of the code change, do either way)

- [ ] Pin `-Duser.timezone` (or `ENV TZ`) per deployment in `Dockerfile` / startup — China
      `Asia/Shanghai`, US `America/New_York`. **All nodes in one cluster must match** (shared
      Quartz store), and must be **named** zones (DST). This becomes the "global default".

### Out of Scope (avoid over-engineering; add later only if needed)

- Per-user / per-tenant **display** timezone and a global frontend timezone switcher — YAGNI
  for now. Only the schedule-level (per-job) timezone is in scope.
- Migrating all storage to UTC — the layered approach is self-consistent without it, since
  everything already routes through the resolved zone.

### Notes

- End goal is genuine cross-timezone support (per-job), not just "one timezone per
  deployment" — the layered design delivers that while keeping region-isolated deployments
  zero-impact.
- Backward compatibility is the hard constraint: `time_zone` NULL must reproduce today's
  behavior exactly.

### Pitfalls to avoid

- [ ] **Trigger timezone and variable-interpolation timezone are two independent code
      paths — both must be passed the zone explicitly.** Fixing `QuartzService` (the trigger)
      is **not** enough: if `TimeVariableResolver` still uses the JVM default, `${time:...}`
      variables resolve in a different timezone than the schedule fires in — same DB, two
      timezones. Both `cur*` and `biz*` must use the same resolved zone.
- [ ] **DST-safe date arithmetic.** `TimeVariableResolver` currently does
      `destTime.plus(parsedDuration)` on a **`LocalDateTime`** (zone-less), which adds a fixed
      duration and drifts by an hour across a DST switch. When zone matters, do the +/-
      arithmetic on a `ZonedDateTime` in the job's zone, not on `LocalDateTime`/epoch-duration.
- [ ] **Multi-node: pass absolute instants between peers, never local-time strings.** We are
      centerless + gRPC (`JobGrpcServer`/`JobGrpcClient`); if a node sends a formatted local
      time string and the peer parses it in its own timezone, the two disagree. Audit that
      cross-node job payloads carry epoch/`Instant`, not formatted local strings.
- [ ] **Named zones only** (`Asia/Shanghai`, `America/New_York`) — reject fixed offsets and
      ambiguous abbreviations (`CST` means both Beijing and US Central). Enforce in the
      `time_zone` field validation.

---

## User-Operation Audit — Remaining Work

- [ ] **Audit cascade deletes** — extract a shared `AuditLogWriter`, then have
      `JobFlowService.deleteAllById` capture the deleted flow and child jobs and write N + 1
      audit rows after the business transaction commits. Audit failure must not fail the
      business operation.
- [ ] **Require an operator for audited entry points** — every `@Auditable` controller method
      must resolve `RequestContext.getUserId()`; system paths remain unannotated.
- [ ] **Store before and after snapshots** so changes can be understood without correlating
      adjacent audit rows.
- [ ] **Tenant-scope audit logs** — add `workspace_id` to `t_audit_log` and `@TenantId` to
      `AuditLog`; the table is global today and can expose snapshots across workspaces.
- [ ] (Optional) Surface schedule/run/kill entries in the existing audit-log UI.

---

## Global `/api` Path Prefix (BREAKING — deferred)

All 23 controllers currently sit on bare root paths (`/jobInfo`, `/worker`, `/stats`, ...),
sharing one path namespace with the bundled SPA (frontend build output is copied into
`flink-platform-web/src/main/resources/static`, served by the same app on port 9104).

**Why it's worth doing** (all true today, independent of any REST-ification):

- **Reverse proxy can't split traffic.** Routing static→CDN / API→backend needs
  `location /api/`; today nginx must enumerate every controller path and be edited whenever
  a controller is added.
- **SPA client-side routes collide** with API paths (a frontend route named `/jobFlowRun` is
  a natural choice and would clash).
- **Filters can't be path-scoped** — auth / CORS / rate-limiting have no prefix to hang off.

### Implementation

`AppConfiguration` already implements `WebMvcConfigurer`; all 23 controllers are
`@RestController` (verified — zero bare `@Controller`), so one method covers everything and
leaves static resources untouched:

```java
@Override
public void configurePathMatch(PathMatchConfigurer configurer) {
    configurer.addPathPrefix("/api", HandlerTypePredicate.forAnnotation(RestController.class));
}
```

- [ ] Add `configurePathMatch` to `AppConfiguration`
- [ ] **Prefix `protectedPaths` in the same commit** (see trap below)
- [ ] Frontend: axios `baseURL` (one place)

**Do NOT use `server.servlet.context-path: /api`** — it moves the whole app including the
SPA (`/api/index.html`), which defeats the purpose of separating API from static assets.

### ⚠️ Trap: adding the prefix silently disables ALL authentication

`AppConfiguration.addInterceptors` uses a **hardcoded path whitelist**:

```java
String[] protectedPaths = { "/jobInfo/**", "/jobRun/**", "/jobFlow/**", "/jobFlowRun/**", ... };
registry.addInterceptor(loginInterceptor).addPathPatterns(protectedPaths);
registry.addInterceptor(permissionInterceptor).addPathPatterns(protectedPaths);
```

After prefixing, requests arrive as `/api/jobInfo/**` and **none of these patterns match** →
both interceptors stop running. There is **no spring-security dependency and no servlet
`Filter`** in the project (verified), so these two interceptors are the *only* auth layer:
the entire API becomes anonymously accessible, with no error and no failing test unless one
specifically asserts unauthenticated access is rejected.

`protectedPaths` must be prefixed in the same commit. Better: extract an `API_PREFIX`
constant and build the array from it so the two can't drift again.

### External contracts that break (need manual coordination, not code)

- [ ] **Grafana webhook** — `GrafanaWebHookController` is `/webhook`; the URL configured on
      the Grafana side must become `/api/webhook` or alert callbacks fail silently.
- [ ] **Login / SSO** — `LoginController` has a bare `@RequestMapping` (no base path), so its
      endpoints live at the root and become `/api/login` etc. Any redirect URI registered
      with an external IdP must be updated.

### Related deferred items (separate from this one, don't lose them)

- [ ] **GET used for mutations** — `GET /jobFlowRun/kill/{id}`, `/jobInfo/delete/{id}`,
      `/jobInfo/purge/{id}`, `/worker/delete/{workerId}` etc. violate GET's safe/idempotent
      contract. Real consequences: trivial CSRF (`<img src=".../kill/123">` needs no JS or
      form), link prefetch by browsers/chat clients, proxy/CDN caching, crawlers. Should
      become POST/DELETE. **Higher priority than the prefix — this is a security bug, not
      style.**
- [ ] **No OpenAPI spec** — no `springdoc`/`swagger` dependency exists. For an open-source
      release, generated API docs + clients matter more than URL aesthetics.
- [ ] **`/reactive/**` is still unprotected — blocked on node-to-node auth.** `POST
      /reactive/execJob` executes ad-hoc SQL / Flink SQL and is reachable without login; its
      `@RequirePermission(TASK_EXEC)` / `TASK_VIEW` are inert. Cannot simply be added to
      `protectedPaths`: `ReactiveController` forwards to a peer via `RestTemplate`
      (`routeUrl + "/reactive/execJob"` / `execLog`) with **no auth header**, so protecting the
      path 401s every cross-node forward. Prerequisite: propagate a credential on the forward,
      or move these two endpoints to gRPC (the class's own TODO). Do both in one commit.
- [ ] **API versioning (`/api/v1`)** — decided as *optional*. A `/v1` segment provides no
      compatibility by itself (discipline does: add fields, never remove/rename/re-semantic),
      and most projects never ship a v2. Its only real argument is cost asymmetry: three
      characters now vs a breaking change later. Decide when adding the prefix; not required.

---

## Alerting Strategy — Remaining Work

Flow-level `depends_on` parks runs in `WAITING`. Waiting is bounded by
`FlowRunBizService#resolveWaitDeadline`, and a minimal delayed warning is implemented; the
remaining work is about richer diagnostics, user-defined policy and delivery governance.

See design: [docs/design/alerting-strategy.md](docs/design/alerting-strategy.md)

- [x] **P1 · Restore `KILLED` alerts after the state-machine migration.**
      `FlowRunStateService` now publishes filtered alerts after every winning terminal
      transition commits, including `KILLED`. Delivery remains best effort without a transactional outbox.
- [ ] **Structured dependency diagnostics** — distinguish no upstream run, still running,
      expired result, and settled-but-unmatched status. The last case currently collapses back to
      `PENDING` under the default `onUnmatched=WAIT`, so a settled failure is later reported as a
      timeout. `DependencyService#evaluate` returns only one group verdict; preserve the reason and
      evaluated items so warnings and terminal alerts can state the exact cause.
- [ ] **Throttle the direct channel** — `sendAlertsDirectly` de-duplicates nothing, so
      recovery and unscheduled-flow checks can repeatedly alert for the same condition.
      De-dup by `(flowId, alert kind)` inside `dispatch`, never throttling terminal-status
      notifications. The filtered `JOB_LIST` duplicate-run guard can also repeat on each cron tick.
      Requires modelling an "alert kind", which is the bulk of the work.
- [ ] **Stop forging `FAILURE` in the `sendErrAlerts*` helpers** — the run is synthetic and nothing
      failed; the trigger was *skipped*. Recipients routing by status see a false failure;
      `sendErrAlertsDirectly` also bypasses `AlertConfig.statuses`. Schedule separately: it changes
      existing alert payloads.

### Long-term: user-defined, event-driven alert policies

The fixed WAITING warning is a compatibility-sized fix, not the final alert model. Do not
keep adding timing branches to `FlowRunCoordinator` or boolean variants to `AlertSendingService`.
The target is for a flow owner to configure alert rules by event, independently from the runtime
rule that decides when a run changes status.

- [ ] **Define stable alert event types** — initially `WAITING_TOO_LONG`, `WAITING_TIMEOUT`,
      `EXECUTION_TIMEOUT`, `RUN_STATUS_CHANGED`, and `TRIGGER_SKIPPED`. Event producers report
      facts; they do not decide recipients, repetition, or escalation.
- [ ] **Keep alert payloads structured until channel rendering** — event producers provide typed
      fields plus `List` / `Map` data (for example dependency details), rather than pre-formatting
      one display string. Each channel adapter owns formatting, escaping, field limits and line
      breaks for its target representation: HTML/email, SMS/plain text, Feishu cards, and future
      channels. Do not inject raw rendered text into an already-serialized JSON template.
- [ ] **Add per-flow alert rules** — each rule selects an event and alert channel(s), with optional
      event-specific conditions such as `after`, terminal statuses, severity, and repeat/escalation
      policy. Preserve existing `AlertConfig.statuses` as the backwards-compatible implicit
      `RUN_STATUS_CHANGED` rule.
- [ ] **Separate lifecycle deadlines from notification timing** — for example, dependency wait
      timeout determines when `WAITING -> FAILURE`, while a `WAITING_TOO_LONG.after` rule only
      determines when the user is notified. Changing an alert rule must not change scheduling.
- [ ] **Resolve policy by scope** — platform defaults, then workspace defaults, then flow
      overrides. Administrators provide safe defaults and limits; flow owners choose the useful
      signals and destinations within those limits.
- [ ] **Centralise noise and delivery governance** — idempotency by event/rule/run, throttling,
      silence and maintenance windows, escalation, delivery retry, and an auditable delivery
      history. Terminal run notifications must not be lost to throttling. Persistent idempotency
      should eventually replace the minimal WAITING warning's in-memory set.

The next migration step is to introduce an internal `AlertEventType` when per-flow rules begin,
then add central policy evaluation and persistent delivery state. Existing status-based alert
configuration should continue to work throughout the migration.

---

## Logical Flow Runs, Retry, and Dependency Matching

`schedule_time` is a stable schedule anchor, but it is not a universal dependency key: retries
belong to the original logical work, incremental flows depend on data periods, and full/snapshot
flows normally ask whether the most recent attempt qualifies. Keep overlap control separate from
both.

See design:
[docs/design/logical-flow-runs-and-dependencies.md](docs/design/logical-flow-runs-and-dependencies.md)

### Admission and state-machine follow-ups

- [ ] **P1 · Close the generic flow-run update bypass.** `/jobFlowRun/update` still passes a
      partial `JobFlowRun` to `updateById`, so callers can write lifecycle status and timestamps
      without a state transition. Allow only editable metadata; route legacy `{status: KILLED}`
      through a permission-checked operation rather than a controller self-call.
- [ ] **P2 · Fair KILLING cleanup scan.** `listKillingRunsOnHost` orders by id and takes a fixed
      limit. If the first batch repeatedly fails and leaves `inFlightCleanups`, every scan selects
      it again and later runs never get cleanup. Add a cursor or retry backoff before limiting.
- [ ] **P3 · Delay parent kill completion for `SUB_FLOW`.** `FlowCommandExecutor.killCommand`
      requests child cancellation, but `KillJobService` can mark its parent-side job run `KILLED`
      while the child flow remains `KILLING`. Keep the parent job run `KILLING` until the child is
      terminal, with a retry driver for direct job kills. See
      [sub-flow job-run cancellation](docs/design/subflow-job-run-cancellation.md).

- [ ] **Add a DB-backed two-worker admission test.** Unit tests verify that every admission takes
      the flow-row lock, but a real MySQL concurrency test is still needed to prove the lock and
      transaction boundary together. Do not rely on `JobFlowRunner`'s JVM-local `synchronized` map.
- [ ] **Define the MySQL/PostgreSQL transaction policy before PostgreSQL support.** MySQL defaults
      to `REPEATABLE READ`, while PostgreSQL defaults to `READ COMMITTED`; keep isolation explicit
      where correctness depends on it, then decide whether Hikari should enforce a project-wide
      `READ_COMMITTED` baseline. Audit snapshot-sensitive operations such as `cloneJobFlow`, add a
      MySQL/PostgreSQL concurrency-test matrix, and separately address Quartz side effects that
      cannot be rolled back with the surrounding database transaction.

`JOB_LIST` keeps only its existing running-Job compatibility guard. Retry, logical attempts,
period matching and backfill below target `JOB_FLOW` only.

### Phase 2 — make retry a first-class logical scope

The following work targets `JOB_FLOW`; `JOB_LIST` receives compatibility fixes only.

- [ ] **Persist attempt lineage.** Keep one row per attempt and group retries with
      `retry_root_id` / `retry_of_id` / `attempt_no` (or an equivalent representation); do not
      overwrite execution history.
- [ ] **Add Retry failed as a domain operation.** It inherits the original `schedule_time`, flow
      and dependency snapshots, inputs and business-time anchor. Only one attempt in a logical
      run may be active.
- [ ] **Keep Run now distinct.** It creates a new logical run with a new anchor and must not be
      presented as repairing a historical period. Sub-flows continue inheriting the parent's
      anchor.
- [ ] **Keep concurrency flow-scoped.** Different schedule times do not imply that two attempts
      may safely overlap. Preserve today's effective SKIP policy; model `QUEUE` / `PARALLEL`
      separately only when needed.
- [ ] **Group attempts in history/API responses.** Show planned schedule time separately from
      attempt number and actual start/end times.

### Phase 3 — clarify the dependency product

- [ ] **Ship the existing mode as “most recent upstream run matches”.** Preserve the conservative
      latest-attempt rule and the three expiry policies; do not label it as “some successful run
      within N hours”. This is the default for full loads and snapshots.
- [ ] **Surface the matched/outstanding attempt.** Persist or return enough evaluation detail for
      the UI and alert to name the upstream run, status, freshness and wait duration.
- [ ] **Validate incompatible scheduling windows.** A downstream scheduled denser than its
      upstream currently fails and alerts every cycle. Reject or clearly warn on configurations
      whose dependency window cannot normally fit inside the downstream wait deadline.
- [ ] **Allow an optional per-flow dependency wait timeout.** When unset, cron runs use their
      actual next occurrence and scheduleless runs use the platform default; avoid exposing a
      separate deadline-policy concept to users.

### Phase 4 — period-aware dependency and backfill (deferred)

- [ ] **Model the data period, not timestamp equality.** Add a partition key or
      `[data_interval_start, data_interval_end)` only when the product exposes incremental
      dependencies. `schedule_time` remains the derivation anchor and is not itself the match.
- [ ] **Add opt-in “same data period” matching.** Same partitions map directly; different
      granularities map by intersecting periods (for example, one daily downstream to 24 hourly
      upstream periods); previous-period/custom mappings stay advanced.
- [ ] **Add Backfill as a date/range operation.** It creates one logical run per business period;
      retries stay in that period. Users select business dates, not raw logical timestamps.
- [ ] **Freeze dependency targets per logical run.** Newer unrelated upstream periods must not
      change what an older downstream is waiting for; record the attempt that ultimately
      satisfied each dependency.

---

## Flow Dependencies (`depends_on`) — Remaining Work

Backend is in place (`DependencyService`, `FlowRunCoordinator#advanceWaitingRuns`, `WAITING`
status, `t_job_flow(_run).depends_on`). What is left, roughly in the order it blocks use.

See current evaluator design:
[docs/design/flow-dependency-model.md](docs/design/flow-dependency-model.md). Retry and future
period-aware semantics are tracked in
[docs/design/logical-flow-runs-and-dependencies.md](docs/design/logical-flow-runs-and-dependencies.md).

### Validation gaps (`JobFlowRequest#verifyDependsOn`)

- [ ] **Detect dependency cycles across flows** — only self-dependency is rejected today
      (`flowId.equals(getId())`). A → B → A saves fine, then both flows sit in `WAITING` every
      cycle until their deadlines and fail, with nothing in the alert pointing at the cycle.
      Needs a walk over other flows' `depends_on` at save time.
- [ ] **Bound the serialised size** — the column is `varchar(2048)` and nothing checks the
      JSON length. Past the limit MySQL either rejects the write (strict mode) or truncates it
      into unparsable JSON that blows up on the next read.
- [ ] **Refuse to delete a flow other flows depend on** — `JobFlowService#deleteAllById` drops
      the flow (and its runs) unconditionally. Downstreams then wait out every deadline with no
      hint that the upstream is gone: no row comes back, so it looks the same as "never ran".

### Cleanups

- [ ] **Rename `ExecutionCondition` → `TriggerRule`** — its own class javadoc carries the TODO.
      Either do it or drop the note; it is a DAG-wide rename plus the `@JsonAlias` compatibility
      surface.

### Frontend (low priority — new UI only)

The old UI will not get this feature; it only has to keep working, which it does: it never
posts `dependsOn`, so `hasDependencies()` is false and runs go straight to `SUBMITTED`, and no
run of its can reach `WAITING`.

- [ ] **New UI: flow-level dependency editor** — `flowId` / `statuses` / `expiry` / `duration`
      per item, plus `precondition` and `onUnmatched` per group. `ExecutionCondition` accepts
      the legacy `AND` / `OR` via `@JsonAlias`, so the existing dependent-job editor is a
      starting point.
- [ ] **New UI: `WAITING` is a new `ExecutionStatus` (code 11)** — needs a label, a colour and
      a filter entry wherever run statuses are rendered.

---

## Sub-flow Reference Validation

`FlowCommandExecutor` fails the parent job when a `SUB_FLOW` target is missing or not
`ONLINE`/`SCHEDULING`. Return the error when the user edits or starts the flow instead.

- [ ] Validate `SUB_FLOW` targets on flow save/update: existence, runnable status, workspace,
      self-reference, and reference cycles.
- [ ] Validate the whole DAG on `schedule/start` and `schedule/runOnce`, so a child taken offline
      while the parent was `OFFLINE` is caught before scheduling.
- [ ] Reject `purge` of a flow referenced by a parent DAG.
- [ ] Decide whether a `JOB_LIST` flow is a valid sub-flow target.

---

## Parameter Publishing — Retire `setParam`

`${setParam:key=value}` is declared inside a job's subject/config and published into
`t_job_flow_run.params` at launch. This conflates a flow-scoped declaration with a task output,
and produces a shared mutable namespace with no owner, no dependency edge, and no conflict rule.

Symptoms:

- Producer scope (job run) and consumer scope (flow run) differ: parallel branches overwriting the
  same key have no declared priority; the last committed write wins.
- A reader that does not depend on the declaring job may run first; `ParamVariableResolver`
  yields `null` and `ProcessJobService.replaceVariables` substitutes the literal string `null`.
- The write is a `SELECT ... FOR UPDATE` plus read-modify-write of the whole params JSON on every
  launch. The flow-run row becomes a fan-out hot spot, and a params-write failure blocks the launch.
- It shares one namespace with flow-definition params (`FlowRunTriggerService.buildRun`) and is
  extracted by regex over SQL/shell text, so declarations in comments or string literals are
  indistinguishable from real ones.

Both legitimate uses already have a home, so the runtime write is the only extra behavior:

- Flow-wide constant → `JobFlow.params`, copied to the flow run at creation.
- Per-job value → `JobInfo.params`, the highest-precedence layer in `ParamVariableResolver`.

Target:

- Freeze `setParam`; do not extend it (no list semantics, no success gating, no new syntax).
- Flow params are declared on `JobFlow`, frozen at run creation, read-only to tasks. Validate at
  flow save/online that every `${param:k}` resolves from global/flow/job layers.
- If task outputs are ever required, add an explicit outputs mechanism instead of reusing
  `${param:}`: declare on the job, publish only on success, scope by job run, reference the
  producer explicitly so the DAG can enforce ordering (Airflow XCom / DolphinScheduler OUT params).

Steps:

- [ ] Stopgap: conflict validation so duplicate declarations are reported instead of resolved by
      write order. The write is currently last-write-wins and commits in its own transaction.
- [ ] Static scan of job definitions; migrate `${setParam:k=v}` to `JobFlow.params` and report
      same-key conflicts. Duplicate git history/data is out of scope by owner decision.
- [ ] Remove `updateParamsInJobFlowRun` and the launch-path params write; `ProcessJobService`
      returns to claim → read status → exec.
- [ ] Collapse the read merge to scalar precedence `global < flow < job`; delete the list merge in
      `ParamVariableResolver` (`ObjectUtil.merge` / `mergeToList`).
- [ ] Optional: explicit task outputs, only after a real use case appears.

Code anchors: `JobConstant.SET_PARAM_PATTERN`, `SetParamVariableResolver`,
`ProcessJobService.updateParamsInJobFlowRun`, `JobFlowRunService.lockAndOverwriteParams`,
`ParamVariableResolver.resolve`, `FlowRunTriggerService.buildRun`.
