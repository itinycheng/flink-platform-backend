# AI API readiness inventory

> **Status** Phase 0 working inventory, 2026-12-23.
>
> This document records what can be prepared before any model, Agent, MCP, or `/ai` runtime
> implementation. It is intentionally based on the current HTTP API and source code.

## Readiness rule

An endpoint is ready for future AI use only when its permission, workspace scope, side effects,
response projection, error behavior, and data classification are explicit. An OpenAPI entry by
itself does not make an endpoint safe for AI.

## Current observations

### Secret fields

The following entity fields were serialized by default before this readiness slice.

| Entity | Field | Current use | Decision |
| --- | --- | --- | --- |
| `User` | `password` | Login and user provisioning | Request-only. Marked Jackson `WRITE_ONLY` in this slice |
| `DatasourceParam` | `password` | JDBC connection creation | Request-only. Marked Jackson `WRITE_ONLY` in this slice |

The write-only annotation keeps deserialization for existing login, user, and datasource request
paths while removing the values from ordinary JSON responses and JSON-based audit serialization.
The generated OpenAPI document must be regenerated and checked after this change.

The current preparation slice now also provides a shared capability catalog and authenticated
`/ai/context` and `/ai/capabilities` endpoints. These endpoints expose discovery metadata only.
They do not execute workflows or call a model.

### Sensitive operational and execution fields

These fields are not automatically safe just because they are not passwords.

| Source | Fields or content | Why it needs a separate projection |
| --- | --- | --- |
| `JobInfo` | `config`, `params`, `subject`, `routeUrl` | May describe shell, SQL, plugin, external URL, or worker routing behavior |
| `JobFlow` | `flow`, `dependsOn`, `config`, `params`, `alerts` | Contains executable DAG structure and operational configuration |
| `JobFlowRun` | `flow`, `dependsOn`, `config`, `params`, `host` | Contains a persisted execution snapshot and infrastructure details |
| `JobRunInfo` | `config`, `params`, `subject`, `routeUrl`, `backInfo` | May contain commands, SQL, output, error text, or application identifiers |
| `Datasource` | `params.url`, `params.username`, `params.properties` | Can expose internal topology or connection settings even after password removal |
| `Worker` | `ip`, ports, `environments` | Exposes infrastructure topology and environment configuration |
| `AuditLog` | `snapshot` | Stores full entity snapshots, including executable configuration for audited jobs and flows |
| `CatalogInfo` | `createSql` | Contains SQL text and may expose schema or data-source details |

The current ordinary API and UI may still need these fields. The future AI surface must use
allowlisted projections and must not expose these entities wholesale.

## Endpoint inventory

The table describes the first review classification. It is not an authorization change.

| Endpoint group | Existing permission | Workspace | Future AI status | Main reason |
| --- | --- | --- | --- | --- |
| `/workspace/list` | Authenticated session | Optional | Enabled for reads | Returns selectable workspace records, including configured Worker IDs. Use `/ai/context` for summaries |
| `/jobFlow/page` | `TASK_VIEW` | Required | Candidate read after projection review | Workflow summary can be useful, but joined details may include executable fields |
| `/jobFlow/get/{id}` | `TASK_VIEW` | Required | Candidate read after projection review | Full `JobFlow` includes DAG and configuration |
| `/jobInfo/page` | `TASK_VIEW` | Required | Candidate read after projection review | `JobDetails` inherits `JobInfo` and can include job configuration |
| `/jobInfo/get/{id}` | `TASK_VIEW` | Required | Candidate read after projection review | Returns full `JobInfo` |
| `/jobFlowRun/page` | `TASK_VIEW` | Required | Candidate read after projection review | Persisted run snapshot and host information |
| `/jobFlowRun/get/{id}` | `TASK_VIEW` | Required | Candidate read after projection review | Returns full `JobFlowRun` |
| `/jobRun/page` | `TASK_VIEW` | Required | Candidate read after projection review | Can include callback output and execution configuration |
| `/jobRun/get/{id}` | `TASK_VIEW` | Required | Candidate read after projection review | Returns full `JobRunInfo` |
| `/worker/page`, `/worker/list` | `WORKSPACE_VIEW` | Required by normal path | Candidate read with topology policy | IP, ports, environment descriptors, and health data |
| `/datasource/page`, `/datasource/list`, `/datasource/get` | `TASK_VIEW` | Required | Blocked until safe projection | Password is now write-only, but connection details remain sensitive |
| `/user/page`, `/user/get`, `/user/workspace/{id}` | workspace or system permission | Mixed | Blocked by default | Roles, account data, and membership information |
| `/audit-logs/**` | `WORKSPACE_VIEW` | Required | Blocked by default | Full snapshots can contain executable configuration and sensitive history |
| `/resource/**` | task permission | Required | Blocked until content policy exists | Files and resource contents can carry secrets or executable code |
| `/config/**` | workspace or system management | Required | Blocked by default | Platform and workspace configuration can alter execution behavior |
| `/jobFlow/create`, `/jobFlow/update`, `/jobInfo/create`, `/jobInfo/update` | task edit | Required | Write review required | Can create or change executable jobs and workflows |
| `/jobFlowRun/kill`, `/jobFlowRun/force-killed`, `/jobRun/kill` | task execution | Required | High-risk write | Changes active execution state |
| delete, purge, worker administration, datasource changes | edit, purge, or system management | Required or global | Disabled by default | Destructive or infrastructure-changing behavior |

## Phase 0 work packages

### Package A — API contract

- Add `@Tag` and `@Operation` descriptions to workflow, run, worker, workspace, and log
  controllers.
- Describe `X-Token` and `X-Workspace-Id` requirements in the API contract.
- Describe response envelopes, error codes, pagination defaults, and asynchronous states.
- Mark request-only fields as write-only in OpenAPI.
- Keep production Springdoc disabled or protected.

### Package B — response safety

- Keep the `WRITE_ONLY` password change in this slice.
- Add explicit response DTOs for any endpoint intended for future AI use.
- Do not return DAO entities from new AI-facing code.
- Define log redaction and maximum range before exposing logs.
- Review `AuditAspect`, because it stores full snapshots with `JsonUtil.toJsonString`.
- Review error handling for stack traces, SQL, connection strings, and configuration dumps.

### Package C — endpoint metadata

For each candidate endpoint, record:

- permission and workspace requirement
- read, write, execute, or administrative classification
- input limits and pagination limits
- response fields and redaction rules
- whether a resource ID needs an additional workspace ownership check
- whether retries can duplicate an operation
- whether the operation is synchronous or returns a persisted state to poll

### Package D — generated artifacts

- Run `scripts/gen_ai_docs.sh --input http://localhost:9104/v3/api-docs` against a running dev or
  Docker instance. It writes the full snapshot to `tmp/openapi.json` and the external package
  to `dist/flink-platform-api/`. Pass a local OpenAPI JSON file to `--input` for offline use.
- The filtered spec and skill include only enabled method and path pairs from `capabilities.json`.
- `/ai/capabilities` lists operations available to the caller. Use the corresponding Skill
  reference or `dist/flink-platform-api/ai-openapi.json` for the complete request and response
  schemas.
- Generate the filtered contract from the backend revision being deployed. Serve it through
  authenticated `/ai/openapi`, discovered as `data.openApiPath` in `/ai/context`. Refresh
  `flink-platform-web/src/main/resources/ai/ai-openapi.json` from the reviewed output when the
  allowlist or an exposed API changes. Keep the packaged contract independent of the deployment URL.
- A field named `config` can pass the schema check. Nested fields such as `config.password` still
  trigger the sensitive-field check. Review actual response content before enabling an operation.
- Review schema changes for password, token, secret, command, SQL, and raw content fields.
- Decide whether reviewed OpenAPI snapshots are versioned or published from CI.
- Do not treat `.claude` skill output as an authorization or security boundary.

## Recommended implementation order

1. Keep and separately review the existing Springdoc dependency and profile configuration.
2. Keep the password serialization fix from this slice and verify the generated schema.
3. Add the endpoint inventory and annotate the highest-value read controllers.
4. Introduce explicit safe response projections for workflow and run summaries.
5. Add a repeatable OpenAPI generation and review check.
6. Expand the enabled capability allowlist only after the corresponding response projection is
   safe.

## Commit boundary

The current changes should not be committed as one mixed commit. The recommended boundaries are:

### Commit A — API documentation foundation

Include the Springdoc dependency, profile configuration, generator script, generated OpenAPI
artifact if the repository decides to version it, and the AI design and roadmap documents.

The current `tmp/openapi.json` was generated before the write-only password guard and must not be
committed until it is regenerated and reviewed.

Exclude unrelated IDE changes and unrelated application configuration changes.

### Commit B — Secret serialization guard

Include only the `WRITE_ONLY` annotations and their focused verification. This is a general API
security fix that benefits the existing HTTP API independently of future AI work.

### Commit C — Safe response projections

Add explicit DTOs and controller changes only after their compatibility with the current UI and
API consumers is reviewed. Do not combine this with the documentation foundation.

The discovery endpoints and capability catalog should be committed separately from future AI
execution code. The main worktree may still contain unrelated changes outside this slice.

## Verification for this slice

- `./mvnw -q -pl flink-platform-web -am compile -Dskip.frontend=true` passes after the
  write-only annotations.
- `git diff --check` passes.
- Regenerate OpenAPI and confirm `User.password` and `DatasourceParam.password` are not response
  fields while request deserialization still works.
- Review the generated schemas for the sensitive operational fields listed above.
