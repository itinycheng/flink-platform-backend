-- 2023-01-15
ALTER TABLE platform.t_user ADD COLUMN workers varchar(255) AFTER email;
ALTER TABLE platform.t_job_flow ADD COLUMN timeout varchar(255) AFTER alerts;
ALTER TABLE platform.t_job_flow_run ADD COLUMN timeout varchar(255) AFTER alerts;
ALTER TABLE platform.t_job_flow_run ADD COLUMN config varchar(255) AFTER priority;

CREATE INDEX t_job_run_flow_run_id_idx USING BTREE ON platform.t_job_run (flow_run_id);

-- 2024-07-09
ALTER TABLE platform.t_job_flow ADD COLUMN `type` varchar(64) NOT NULL AFTER description;
ALTER TABLE platform.t_job_flow_run ADD COLUMN `type` varchar(64) NOT NULL AFTER flow_id;
UPDATE platform.t_job_flow SET `type` = 'JOB_FLOW' WHERE `type` is null;
UPDATE platform.t_job_flow_run SET `type` = 'JOB_FLOW' WHERE `type` is null;

CREATE INDEX t_job_flow_run_flow_id_idx USING BTREE ON platform.t_job_flow_run (flow_id);
CREATE INDEX t_job_run_job_id_idx USING BTREE ON platform.t_job_run (job_id);

CREATE INDEX t_job_flow_run_name_idx USING BTREE ON platform.t_job_flow_run (name);
CREATE INDEX t_job_run_name_idx USING BTREE ON platform.t_job_run (name);

-- 2024-12-04
CREATE INDEX t_job_run_stop_time_idx USING BTREE ON platform.t_job_run (stop_time);
CREATE INDEX t_job_flow_run_end_time_idx USING BTREE ON platform.t_job_flow_run (end_time);

--2025-11-18
ALTER TABLE platform.t_job CHANGE COLUMN variables params TEXT COMMENT 'params';
ALTER TABLE platform.t_job_run CHANGE COLUMN variables params TEXT COMMENT 'params';
ALTER TABLE platform.t_job_flow ADD COLUMN params TEXT AFTER `timeout`;
ALTER TABLE platform.t_job_flow_run ADD COLUMN params TEXT AFTER `timeout`;

-- 2025-12-23
CREATE INDEX t_job_flow_run_status_idx USING BTREE ON platform.t_job_flow_run (status);
CREATE INDEX t_job_run_status_idx USING BTREE ON platform.t_job_run (status);
CREATE TABLE `shedlock` (
  `name` varchar(64) NOT NULL,
  `lock_until` timestamp(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `locked_at` timestamp(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `locked_by` varchar(255) NOT NULL,
  PRIMARY KEY (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='shedlock';

-- 2026-01-30
UPDATE t_job 
SET `subject` = REPLACE(`subject`, '${resource', '${resource:local')
WHERE `subject` LIKE '%${resource%';

UPDATE t_job 
SET `subject` = REPLACE(`subject`, '${setValue', '${setParam')
WHERE `subject` LIKE '%${setValue%';

UPDATE t_job 
SET `config` = REPLACE(`config`, 'inheritParamMode', 'paramTransferMode')
WHERE `config` LIKE '%inheritParamMode%';

UPDATE t_job_run SET status = 'FAILURE' WHERE status in ('NOT_EXIST', 'ABNORMAL');
UPDATE t_job_flow_run SET status = 'FAILURE' WHERE status in ('NOT_EXIST', 'ABNORMAL');

-- 2026-03-24
CREATE TABLE `t_config` (
  `id` bigint(11) NOT NULL AUTO_INCREMENT,
  `name` varchar(64) NOT NULL,
  `description` varchar(255) DEFAULT NULL,
  `type` varchar(32) NOT NULL,
  `version` varchar(32) NOT NULL,
  `config` varchar(4096) DEFAULT NULL,
  `status` varchar(32)  NOT NULL,
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='config';

-- 2026-04-08
CREATE TABLE `t_audit_log` (
  `id` bigint(11) NOT NULL AUTO_INCREMENT COMMENT 'id',
  `entity_id` bigint(11) NOT NULL COMMENT 'entity primary key',
  `entity_type` varchar(64) NOT NULL COMMENT 'entity type: JOB, USER, RESOURCE, etc.',
  `operation` varchar(16) NOT NULL COMMENT 'INSERT | UPDATE | DELETE',
  `snapshot` text NOT NULL COMMENT 'full JSON snapshot of entity state',
  `operator_id` bigint(11) DEFAULT NULL COMMENT 'user id who made the change',
  `operate_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'change time',
  PRIMARY KEY (`id`),
  KEY `t_audit_log_entity_id_idx` (`entity_id`) USING BTREE,
  KEY `t_audit_log_entity_type_idx` (`entity_type`) USING BTREE,
  KEY `t_audit_log_operator_id_idx` (`operator_id`) USING BTREE,
  KEY `t_audit_log_operate_time_idx` (`operate_time`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='audit log';

-- 2026-04-12
ALTER TABLE platform.t_user ADD COLUMN roles varchar(1024) DEFAULT '{}' NOT NULL COMMENT 'roles json' after workers;
ALTER TABLE platform.t_user ADD COLUMN external_id varchar(255) DEFAULT NULL COMMENT 'external id, NULL for local users' after email;
ALTER TABLE platform.t_user ADD UNIQUE KEY `t_user_username_uk` (`username`);
ALTER TABLE platform.t_user ADD UNIQUE KEY `t_user_external_id_uk` (`external_id`);

UPDATE platform.t_user SET roles = '{"global":"SUPER_ADMIN","workspaces":{}}' WHERE type = 'ADMIN';
UPDATE t_user SET roles = '{"global":null,"workspaces":{}}' WHERE type != 'ADMIN' OR type IS NULL;
UPDATE t_user SET status = 'NORMAL';

CREATE TABLE platform.`t_workspace` (
  `id` bigint(11) NOT NULL AUTO_INCREMENT,
  `name` varchar(64) NOT NULL COMMENT 'workspace name',
  `description` varchar(255) DEFAULT NULL COMMENT 'description',
  `config` varchar(1024) NOT NULL COMMENT 'workspace config',
  `status` varchar(32) NOT NULL COMMENT 'workspace status',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'update time',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'create time',
  PRIMARY KEY (`id`),
  UNIQUE KEY `t_workspace_name_unique` (`name`)
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8mb4 COMMENT='workspace';

INSERT INTO platform.t_workspace (name,description,config,status,update_time,create_time) VALUES
    ('user_profile',NULL,'{"workers":[1,2]}','ENABLE','2026-04-30 10:10:18','2026-04-16 19:15:36'),
    ('warehouse',NULL,'{"workers":[1]}','ENABLE','2026-04-29 19:46:54','2026-04-17 10:17:45');

ALTER TABLE platform.t_job_flow ADD COLUMN workspace_id bigint(11) NOT NULL COMMENT 'workspace id' AFTER user_id;
ALTER TABLE platform.t_job_flow_run ADD COLUMN workspace_id bigint(11) NOT NULL COMMENT 'workspace id' AFTER user_id;
ALTER TABLE platform.t_job ADD COLUMN workspace_id bigint(11) NOT NULL COMMENT 'workspace id' AFTER user_id;
ALTER TABLE platform.t_job_run ADD COLUMN workspace_id bigint(11) NOT NULL COMMENT 'workspace id' AFTER user_id;
ALTER TABLE platform.t_alert ADD COLUMN workspace_id bigint(11) NOT NULL COMMENT 'workspace id' AFTER user_id;
ALTER TABLE platform.t_catalog_info ADD COLUMN workspace_id bigint(11) NOT NULL COMMENT 'workspace id' AFTER user_id;
ALTER TABLE platform.t_job_param ADD COLUMN workspace_id bigint(11) NOT NULL COMMENT 'workspace id' AFTER user_id;
ALTER TABLE platform.t_resource ADD COLUMN workspace_id bigint(11) NOT NULL COMMENT 'workspace id' AFTER user_id;
ALTER TABLE platform.t_datasource ADD COLUMN workspace_id bigint(11) NOT NULL COMMENT 'workspace id' AFTER user_id;
ALTER TABLE platform.t_tag ADD COLUMN workspace_id bigint(11) NOT NULL COMMENT 'workspace id' AFTER user_id;

UPDATE platform.t_job_flow SET workspace_id = user_id;
UPDATE platform.t_job_flow_run SET workspace_id = user_id;
UPDATE platform.t_job SET workspace_id = user_id;
UPDATE platform.t_job_run SET workspace_id = user_id;
UPDATE platform.t_alert SET workspace_id = user_id;
UPDATE platform.t_catalog_info SET workspace_id = user_id;
UPDATE platform.t_job_param SET workspace_id = user_id;
UPDATE platform.t_resource SET workspace_id = user_id;
UPDATE platform.t_datasource SET workspace_id = user_id;
UPDATE platform.t_tag SET workspace_id = user_id;

-- warning: breaking changes, need to be done at last.
ALTER TABLE platform.t_user DROP COLUMN `type`;
ALTER TABLE platform.t_user MODIFY COLUMN status varchar(32) COMMENT 'user status';


-- 2026-05-24
ALTER TABLE platform.t_worker ADD COLUMN environments TEXT DEFAULT NULL COMMENT 'detected envs, heartbeat-populated' AFTER heartbeat;

-- 2026-06-03
UPDATE platform.t_resource SET type = 'FILE' WHERE type IN ('JAR', 'SHELL');
ALTER TABLE t_job_param MODIFY COLUMN `param_value` varchar(2048) DEFAULT NULL COMMENT 'param value';
ALTER TABLE platform.t_job CHANGE COLUMN variables params TEXT COMMENT 'params';
ALTER TABLE platform.t_job_run CHANGE COLUMN variables params TEXT COMMENT 'params';

-- 2026-06-23
ALTER TABLE platform.t_job_flow_run
    ADD COLUMN `schedule_time` datetime NOT NULL COMMENT 'logical schedule time; quartz scheduled fire time unless manually overridden or inherited' AFTER `status`;
UPDATE platform.t_job_flow_run SET schedule_time = start_time WHERE start_time IS NOT NULL;

-- 2026-08-10
CREATE INDEX t_job_flow_run_host_status_idx ON platform.t_job_flow_run (host, status);
ALTER TABLE platform.t_catalog_info DROP COLUMN default_database, DROP COLUMN config_path, DROP COLUMN configs;

-- 2026-08-25
-- ExecutionStatus.KILLABLE renamed to KILLING.
UPDATE platform.t_job_run SET status = 'KILLING' WHERE status = 'KILLABLE';
UPDATE platform.t_job_flow_run SET status = 'KILLING' WHERE status = 'KILLABLE';

-- 2026-08-30
ALTER TABLE platform.t_job_flow     ADD COLUMN depends_on varchar(2048) DEFAULT NULL COMMENT 'flow dependencies' AFTER flow;
ALTER TABLE platform.t_job_flow_run ADD COLUMN depends_on varchar(2048) DEFAULT NULL COMMENT 'flow dependencies' AFTER flow;

-- 2026-10-07
UPDATE platform.t_job_flow SET config = '{}' WHERE config IS NULL;
UPDATE platform.t_job_flow_run SET config = '{}' WHERE config IS NULL;
ALTER TABLE platform.t_job_flow MODIFY COLUMN config varchar(255) NOT NULL COMMENT 'execution config';
ALTER TABLE platform.t_job_flow_run MODIFY COLUMN config varchar(255) NOT NULL DEFAULT '{}' COMMENT 'execution config';
-- alter release ,drop default value
ALTER TABLE platform.t_job_flow_run ALTER COLUMN config DROP DEFAULT;

-- 2026-10-09
CREATE INDEX t_job_flow_run_flow_schedule_idx USING BTREE
    ON platform.t_job_flow_run (flow_id, schedule_time);

-- 2026-10-14
UPDATE platform.t_job_flow_run
SET create_time = CURRENT_TIMESTAMP
WHERE create_time IS NULL;

ALTER TABLE platform.t_job_flow_run
    MODIFY COLUMN create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP;

-- 2026-11-25
CREATE TABLE platform.`t_job_folder` (
  `id` bigint(11) unsigned NOT NULL AUTO_INCREMENT COMMENT 'folder id',
  `workspace_id` bigint(11) NOT NULL COMMENT 'workspace id',
  `parent_id` bigint(11) unsigned NOT NULL COMMENT 'parent folder id; 0 for root',
  `name` varchar(64) NOT NULL COMMENT 'folder name',
  `description` varchar(255) DEFAULT NULL COMMENT 'folder description',
  `status` varchar(32) NOT NULL COMMENT 'ENABLE or DELETED',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'create time',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'update time',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_job_folder_workspace_parent_name` (`workspace_id`, `parent_id`, `name`)
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8mb4 COMMENT='job flow folder';

-- 2026-11-26: additive columns; enforce definition placement after tag migration and client cutover.
ALTER TABLE platform.t_job_flow
    ADD COLUMN folder_id bigint(11) DEFAULT NULL COMMENT 'current folder id' AFTER workspace_id,
    ADD INDEX idx_job_flow_workspace_folder (workspace_id, folder_id);
ALTER TABLE platform.t_job_flow_run
    ADD COLUMN folder_id bigint(11) DEFAULT NULL COMMENT 'folder at run creation' AFTER workspace_id;
ALTER TABLE platform.t_job_flow_run
    ADD INDEX idx_job_flow_run_workspace_folder (workspace_id, folder_id);

-- Phase 2 only: run after old writers are drained and historical runs have a validated folder_id.
-- Untagged definitions created before folders existed sit at the root folder (0).
-- The application serializes empty tag lists as JSON arrays.
-- Resolve any remaining unmapped definitions before enforcing NOT NULL below.
UPDATE platform.t_job_flow SET folder_id = 0
WHERE folder_id IS NULL
  AND CASE
          WHEN tags IS NULL OR TRIM(tags) = '' THEN TRUE
          WHEN JSON_VALID(tags) THEN JSON_TYPE(tags) = 'ARRAY' AND JSON_LENGTH(tags) = 0
          ELSE FALSE
      END;
ALTER TABLE platform.t_job_flow
    MODIFY COLUMN folder_id bigint(11) NOT NULL COMMENT 'current folder id';
ALTER TABLE platform.t_job_flow_run
    MODIFY COLUMN folder_id bigint(11) NOT NULL;

-- 2026-11-29: independent workflow run flow ID migration.
-- MySQL 8.0 copies the table for this type change and blocks writes until it completes.
-- Schedule a maintenance window, or use your online schema change process instead.
ALTER TABLE platform.t_job_flow_run
    MODIFY COLUMN flow_id bigint(11) NOT NULL,
    ALGORITHM=COPY,
    LOCK=SHARED;

-- 2026-12-16: Audit log workspace column. Apply independently of Personal workspace provisioning.
-- Existing audit rows keep their snapshots; rows whose snapshot has no usable workspace ID stay NULL.
ALTER TABLE platform.t_audit_log
    ADD COLUMN workspace_id bigint(11) DEFAULT NULL COMMENT 'workspace of the audited request' AFTER id,
    ADD INDEX idx_audit_log_workspace_id (workspace_id, id);

-- Backfill existing audit rows from their entity snapshot; malformed snapshots are skipped.
-- Rerun this UPDATE after every serving instance runs the new code: pre-upgrade instances keep
-- writing rows with NULL workspace_id until cutover finishes. Do not rerun the ALTER above.
UPDATE platform.t_audit_log
SET workspace_id = CAST(
    CASE WHEN JSON_VALID(snapshot)
         THEN JSON_UNQUOTE(JSON_EXTRACT(snapshot, '$.workspaceId'))
    END AS UNSIGNED)
WHERE workspace_id IS NULL
  AND CASE WHEN JSON_VALID(snapshot)
           THEN JSON_UNQUOTE(JSON_EXTRACT(snapshot, '$.workspaceId')) REGEXP '^[1-9][0-9]*$'
           ELSE FALSE
      END;

-- The old application can run with these additive fields. Drop only before recording new workspace IDs.
-- ALTER TABLE platform.t_audit_log
--     DROP INDEX idx_audit_log_workspace_id,
--     DROP COLUMN workspace_id;

-- 2026-12-16: Personal workspace schema (MySQL 8.0.16 or later).
-- Apply this section at rollout before deploying code that reads the new columns.
-- Existing workspaces receive SHARED and a NULL owner. Provision Personal workspaces separately.
ALTER TABLE platform.t_workspace
    ADD COLUMN `type` varchar(16) NOT NULL DEFAULT 'SHARED' COMMENT 'PERSONAL or SHARED' AFTER description,
    ADD COLUMN owner_id bigint DEFAULT NULL COMMENT 'Personal workspace owner user ID' AFTER `type`,
    ADD UNIQUE KEY uk_workspace_owner_id (owner_id);

-- Roll back these columns only before any Personal workspace has been created.
-- SELECT COUNT(*) FROM platform.t_workspace WHERE `type` = 'PERSONAL';
-- If the count is zero, after reverting the application:
-- ALTER TABLE platform.t_workspace
--     DROP INDEX uk_workspace_owner_id,
--     DROP COLUMN owner_id,
--     DROP COLUMN `type`;
