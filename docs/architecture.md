# Architecture

> The system is decentralized, all nodes are worker nodes.

![architecture](img/architecture.png)

## Code entry points

| Change area                             | Start in source                                                                                                                                                  | Follow through                                                                                                                     |
|-----------------------------------------|------------------------------------------------------------------------------------------------------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------------------------------|
| Workflow definitions and manual runs    | [JobFlowController](../flink-platform-web/src/main/java/com/flink/platform/web/controller/JobFlowController.java)                                                | `JobFlowService`, `FlowScheduleService`, `QuartzService`                                                                           |
| Workflow graph model                    | [JobFlowDag](../flink-platform-dao/src/main/java/com/flink/platform/dao/entity/JobFlowDag.java)                                                                  | [DAG](../flink-platform-common/src/main/java/com/flink/platform/common/graph/DAG.java), `JobVertex`, `JobEdge`, `JobFlowDagHelper` |
| Scheduled run creation                  | [JobFlowRunner](../flink-platform-web/src/main/java/com/flink/platform/web/quartz/JobFlowRunner.java)                                                            | `FlowRunTriggerService`, `FlowRunCreationService`, `LegacyJobListService`                                                          |
| Waiting and DAG execution               | [FlowRunCoordinator](../flink-platform-web/src/main/java/com/flink/platform/web/runner/FlowRunCoordinator.java)                                                  | `FlowExecuteThread`, `JobExecuteThread`, `JobGrpcClient`                                                                           |
| Job submission                          | [JobGrpcServer](../flink-platform-web/src/main/java/com/flink/platform/web/grpc/JobGrpcServer.java)                                                              | `ProcessJobService`, `CommandBuilder` and `CommandExecutor` implementations                                                        |
| Worker ownership and recovery           | [WorkerHeartbeat](../flink-platform-web/src/main/java/com/flink/platform/web/lifecycle/WorkerHeartbeat.java)                                                     | `JobFlowRunService`, `FlowRunCoordinator`                                                                                           |
| API authentication and workspace access | [LoginInterceptor](../flink-platform-web/src/main/java/com/flink/platform/web/config/interceptor/LoginInterceptor.java)                                          | `PermissionInterceptor`, `RequestContext`, `WorkspaceTenantLineHandler`                                                            |
| Persistence contract                    | [entities](../flink-platform-dao/src/main/java/com/flink/platform/dao/entity/) and [mappers](../flink-platform-dao/src/main/java/com/flink/platform/dao/mapper/) | DAO services, [schema](sql/schema.sql), [migrations](sql/migration.sql)                                                            |

These are navigation pointers, not an exhaustive call graph. Trace the relevant caller and current
source before changing a contract.

## Scheduling and execution

`JobFlowController` starts and stops workflow schedules and accepts one-off runs.
`FlowScheduleService` manages Quartz registration. `FlowRunBizService` owns admission conflict
rules and wait-deadline calculation. `FlowRunTriggerService` builds the `JobFlowRun` snapshot
from the definition and execution configuration, and `FlowRunCreationService` locks the
definition, evaluates conflicts and expired waits, and inserts the run. Quartz stores its jobs in
MySQL. `JobFlowRunner` handles Quartz triggers, and `FlowCommandExecutor` handles sub-flow commands.
Both call `FlowRunTriggerService`, which sends alerts when admission is blocked.
`FlowRunStateService` sends timeout alerts after the transaction marking the expired run as failed
commits. There is no in-memory handoff queue.

Each worker's `FlowRunCoordinator.drainAndExecute` polls for its non-terminal runs, ordered by
priority and bounded by available executor slots. It advances waiting runs and dispatches
eligible ones to `FlowExecuteThread`. That thread drives the DAG and starts `JobExecuteThread`
for each runnable job. `JobExecuteThread` calls the selected worker through `JobGrpcClient` and
`JobGrpcServer`. `ProcessJobService` selects the `CommandBuilder` and `CommandExecutor` for the
job type. State is stored in `t_job_flow_run` and `t_job_run`.

### API and workspace boundary

The web module serves REST controllers and a gRPC server. For normal authenticated API requests,
`LoginInterceptor` authenticates the user and reads `X-Workspace-Id` into `RequestContext`;
`PermissionInterceptor` evaluates `@RequirePermission`. MyBatis-Plus uses
`WorkspaceTenantLineHandler` to add `workspace_id` filtering to entities marked with `@TenantId`
while a workspace is present in the request context. Background scheduling and execution do not
inherit an HTTP request context; follow their explicit workspace identifiers when changing data
access. An API or schema change must account for both request-driven and background paths.

## Data storage

MySQL stores job definitions, users, schedules, execution state, and other metadata. Uploaded
resources use the configured local, HDFS, or S3 storage backend.

## Fault tolerance

The scheduler uses MySQL rather than a separate coordination service such as ZooKeeper. Persisted
non-terminal runs are recovered by polling: after a worker restarts,
`FlowRunCoordinator.drainAndExecute` queries the rows whose `host` points to that worker, so no
dedicated in-memory reload step is needed.

When a node dies, its unfinished workflows are migrated automatically:
`com.flink.platform.web.lifecycle.WorkerHeartbeat.reassignOrphans` (guarded by ShedLock) detects
workers whose heartbeat has gone stale and rewrites the `host` of their non-terminal `t_job_flow_run`
rows to a healthy worker in the same workspace; that worker's `drainAndExecute` then picks the runs
up. If the old node is still alive, the worker checks its in-flight runs' owners in batches;
its orchestration loop then abandons a reassigned flow. This is not full execution fencing: an
already-submitted external application or local process may overlap with the new owner during a
partition. Submit idempotency, executor self-fencing,
and stronger lease semantics remain tracked under **Failover Hardening** in [TODO.md](../TODO.md).
