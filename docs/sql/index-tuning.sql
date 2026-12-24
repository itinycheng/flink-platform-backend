-- ============================================================================
-- Platform index tuning for an existing database
-- ============================================================================
-- Follow the numbered steps and run the selected statements one step at a time.
-- schema.sql already contains the target indexes for a new database.
-- DDL commits per statement. On a retry, inspect the current indexes again and
-- execute only the statements still needed.
-- Replace the platform qualifier with the target database name where needed.
-- The ALGORITHM and LOCK clauses below are for MySQL. Rehearse the selected
-- statements with syntax supported by the target engine before applying them.
--
-- Keep a Worker dispatch index beginning with (host, status) on t_job_flow_run.
-- Keep existing ID and name indexes for lookups.
-- t_audit_log keeps the single-column entity_type and operator_id indexes.
-- Their InnoDB primary-key suffix lets the filter-only pages read in ID order.
-- The separate operate_time index supports time-only filters.

-- 1. Record the existing indexes before starting. Use this list for rollback.
--    Capture the current plans for the queries listed in step 3 for comparison.
SHOW INDEX FROM platform.t_job_flow_run;
SHOW INDEX FROM platform.t_job_run;
SHOW INDEX FROM platform.t_job;

-- 2. Create the new indexes. Skip indexes already present with the same
--    definition. If an existing name has a different definition, resolve it
--    before continuing.
CREATE INDEX idx_job_flow_run_workspace_end_time USING BTREE
    ON platform.t_job_flow_run (workspace_id, end_time) ALGORITHM=INPLACE LOCK=NONE;
CREATE INDEX idx_job_flow_run_workspace_status USING BTREE
    ON platform.t_job_flow_run (workspace_id, status) ALGORITHM=INPLACE LOCK=NONE;
CREATE INDEX idx_job_run_workspace_stop_time USING BTREE
    ON platform.t_job_run (workspace_id, stop_time) ALGORITHM=INPLACE LOCK=NONE;
CREATE INDEX idx_job_run_workspace_status USING BTREE
    ON platform.t_job_run (workspace_id, status) ALGORITHM=INPLACE LOCK=NONE;
CREATE INDEX idx_job_workspace_flow USING BTREE
    ON platform.t_job (workspace_id, flow_id) ALGORITHM=INPLACE LOCK=NONE;

-- Evaluate these additions when a lookup index is missing or when testing a
-- replacement for (host, status, priority). Keep the existing Worker index
-- until the replacement is verified.
-- CREATE INDEX t_job_flow_run_name_idx ON platform.t_job_flow_run (name);
-- CREATE INDEX t_job_run_name_idx ON platform.t_job_run (name);
-- CREATE INDEX t_job_flow_run_host_status_idx ON platform.t_job_flow_run (host, status);

-- 3. Before removing indexes, compare plans for these application queries on
--    representative data. Include the workspace predicate from the HTTP request.
--    - /jobFlowRun/page and /jobRun/page with status only and sort=-id.
--      Check both the page SELECT and its COUNT, including a rare status.
--    - Both run pages with a time range, including their IS NULL branch.
--    - The two Dashboard status counts with a time range. The job-run count
--      also joins t_job_flow_run and may use the flow_run_id index.
--    - /jobFlowRun/page with folderId, /jobRun/page with flowRunId, and
--      /jobInfo/list with flowId.
--    - Name lookups when evaluating the run-name indexes.
--    - Worker dispatch with host and status filters, including executable runs
--      ordered by priority and ID, waiting runs, and kill recovery.

-- 4. After checking the new indexes, run the applicable DROP statements below.
--    Skip any index absent from SHOW INDEX. In particular, older databases
--    may lack either create_time index. Then repeat the plan checks from step 3.
-- ALTER TABLE platform.t_job_flow_run
--     DROP INDEX t_job_flow_run_end_time_idx, ALGORITHM=INPLACE, LOCK=NONE;
-- ALTER TABLE platform.t_job_flow_run
--     DROP INDEX t_job_flow_run_status_idx, ALGORITHM=INPLACE, LOCK=NONE;
-- ALTER TABLE platform.t_job_flow_run
--     DROP INDEX t_job_flow_run_flow_schedule_idx, ALGORITHM=INPLACE, LOCK=NONE;
-- ALTER TABLE platform.t_job_flow_run
--     DROP INDEX t_job_flow_run_create_time_idx, ALGORITHM=INPLACE, LOCK=NONE;
-- Drop only after verifying the replacement against all Worker plans in step 3.
-- ALTER TABLE platform.t_job_flow_run DROP INDEX t_job_flow_run_host_status_priority_idx;
-- ALTER TABLE platform.t_job_run
--     DROP INDEX t_job_run_stop_time_idx, ALGORITHM=INPLACE, LOCK=NONE;
-- ALTER TABLE platform.t_job_run
--     DROP INDEX t_job_run_status_idx, ALGORITHM=INPLACE, LOCK=NONE;
-- ALTER TABLE platform.t_job_run
--     DROP INDEX t_job_run_create_time_idx, ALGORITHM=INPLACE, LOCK=NONE;

-- Rollback. Compare the current indexes with the list from step 1. Recreate
-- only the indexes removed in step 4, then drop only the indexes added in step 2.
-- CREATE INDEX t_job_flow_run_end_time_idx USING BTREE
--     ON platform.t_job_flow_run (end_time) ALGORITHM=INPLACE LOCK=NONE;
-- CREATE INDEX t_job_flow_run_status_idx USING BTREE
--     ON platform.t_job_flow_run (status) ALGORITHM=INPLACE LOCK=NONE;
-- CREATE INDEX t_job_flow_run_create_time_idx USING BTREE
--     ON platform.t_job_flow_run (create_time) ALGORITHM=INPLACE LOCK=NONE;
-- CREATE INDEX t_job_flow_run_flow_schedule_idx USING BTREE
--     ON platform.t_job_flow_run (flow_id, schedule_time) ALGORITHM=INPLACE LOCK=NONE;
-- CREATE INDEX t_job_flow_run_host_status_priority_idx
--     ON platform.t_job_flow_run (host, status, priority);
-- CREATE INDEX t_job_run_stop_time_idx USING BTREE
--     ON platform.t_job_run (stop_time) ALGORITHM=INPLACE LOCK=NONE;
-- CREATE INDEX t_job_run_status_idx USING BTREE
--     ON platform.t_job_run (status) ALGORITHM=INPLACE LOCK=NONE;
-- CREATE INDEX t_job_run_create_time_idx USING BTREE
--     ON platform.t_job_run (create_time) ALGORITHM=INPLACE LOCK=NONE;
--
-- ALTER TABLE platform.t_job_flow_run
--     DROP INDEX idx_job_flow_run_workspace_end_time, ALGORITHM=INPLACE, LOCK=NONE;
-- ALTER TABLE platform.t_job_flow_run
--     DROP INDEX idx_job_flow_run_workspace_status, ALGORITHM=INPLACE, LOCK=NONE;
-- ALTER TABLE platform.t_job_run
--     DROP INDEX idx_job_run_workspace_stop_time, ALGORITHM=INPLACE, LOCK=NONE;
-- ALTER TABLE platform.t_job_run
--     DROP INDEX idx_job_run_workspace_status, ALGORITHM=INPLACE, LOCK=NONE;
-- ALTER TABLE platform.t_job
--     DROP INDEX idx_job_workspace_flow, ALGORITHM=INPLACE, LOCK=NONE;
-- ALTER TABLE platform.t_job_flow_run DROP INDEX t_job_flow_run_name_idx;
-- ALTER TABLE platform.t_job_run DROP INDEX t_job_run_name_idx;
-- ALTER TABLE platform.t_job_flow_run DROP INDEX t_job_flow_run_host_status_idx;
