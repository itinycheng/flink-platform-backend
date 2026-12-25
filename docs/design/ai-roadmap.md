# AI integration roadmap

> **Status** Active long-term work item, planning baseline 2026-12-22.
>
> This roadmap is the entry point for future AI discussions, design changes, implementation
> slices, and operational reviews. It is intentionally independent from any model vendor or
> protocol.

## Purpose

Prepare the platform so an internal AI assistant and authorized external AI clients can understand
project context and operate the platform through the existing HTTP API, permission system,
workspace boundary, transactions, and audit trail.

The immediate deliverable is an [external AI HTTP handoff](ai-integration.md#first-delivery-for-external-ai-clients).
An existing AI client uses the deployment URL and an authenticated session to read live context,
download the filtered contract from `/ai/openapi`, and call a documented read-only operation.
Embedded AI and model integration are later work.

## Document map

- [AI integration architecture](ai-integration.md) defines the target boundary, HTTP-first
  approach, capability model, authorization, data safety, and rollout design.
- [AI API readiness inventory](ai-api-readiness.md) records the current endpoint classification,
  sensitive fields, and pre-AI implementation slices.
- [API readiness checklist](#phase-0--api-and-data-readiness) in this document tracks the first
  implementation slice before AI runtime code exists.
- `tmp/openapi.json` is the local OpenAPI snapshot generated from a running development instance.
- `dist/flink-platform-api/` is the generated external handoff with the Skill, its references, and
  the filtered AI OpenAPI contract.
- `flink-platform-web/src/main/resources/ai/ai-openapi.json` is the reviewed contract bundled with
  the application and served by `/ai/openapi`.
- `flink-platform-web/src/main/resources/ai/capabilities.json` is the shared capability catalog
  used by the generator and the `/ai/capabilities` endpoint.
- `scripts/gen_api_skill.py` generates the filtered AI contract and static skill from OpenAPI. It
  is a documentation tool, not an authorization mechanism.
- `TODO.md` links this roadmap from the repository-wide backlog.

## Decisions already made

1. HTTP is the primary AI-to-project boundary for the first release.
2. Existing REST controllers remain the execution surface for business operations.
3. Existing login, permission, workspace, transaction, and audit behavior remains in the request
   path.
4. `/ai` is reserved for AI-specific context, capability metadata, and later protocol adapters.
   It does not duplicate every business endpoint.
5. The first AI capability set is read-only.
6. Secrets and arbitrary execution primitives never enter AI context or tool results.
7. Prompt instructions are not security controls. Server-side authorization and input/output
   policies enforce every restriction.
8. Direct in-process service invocation is a future optimization, not a prerequisite.

## Work phases

Each phase should produce a reviewable result that can stand on its own. A later phase should not
silently weaken the security or compatibility decisions of an earlier phase.

## Current progress

- [x] Springdoc dependency and dev/docker profile baseline compile.
- [x] Initial AI architecture and long-term roadmap documented.
- [x] Initial endpoint and sensitive-field inventory documented.
- [x] `User.password` and `DatasourceParam.password` marked request-only for JSON output.
- [x] Add a capability catalog, filtered AI OpenAPI generation, and a shell entry point.
- [x] Add authenticated `/ai/context` and `/ai/capabilities` discovery endpoints.
- [ ] Regenerate and review OpenAPI after the write-only change in a running dev instance.
- [ ] Add explicit safe projections for the first workflow and run read models.
- [ ] Add endpoint-level OpenAPI descriptions and risk metadata.

### Phase 0 — API and data readiness

**Goal** Make the existing HTTP API understandable and safe enough to become a future AI tool
surface. No model, Agent, MCP, or AI execution code is required.

**Deliverables**

- Verify and stabilize the Springdoc configuration and generated OpenAPI document.
- Add meaningful `@Tag`, `@Operation`, parameter, schema, enum, and error descriptions to the
  core workflow, run, worker, workspace, and log controllers.
- Inventory each candidate endpoint by permission, workspace requirement, read/write behavior,
  asynchronous behavior, risk, and sensitive fields.
- Review response DTOs for datasource credentials, tokens, environment values, raw exceptions,
  shell commands, SQL, arbitrary URLs, and unredacted logs.
- Define an allowlist of future AI-readable endpoints and an explicit denylist of high-risk
  endpoints and fields.
- Make OpenAPI generation reproducible locally and in CI. Decide whether the generated artifact
  is versioned or published separately.
- Keep production API documentation authenticated or disabled.

**Exit criteria**

- A reviewer can identify the permission, workspace scope, side effects, and response data for
  each candidate endpoint without reading the whole implementation.
- No candidate read endpoint returns a secret by default.
- The generated OpenAPI document is valid, reproducible, and tied to a code revision.
- A future AI client can be limited to a documented read-only endpoint allowlist.

**Expected implementation boundary**

- `flink-platform-web` controllers, DTOs, authentication metadata, and Springdoc configuration.
- `scripts/gen_api_skill.py` and generated documentation handling.
- Design documentation and endpoint inventory.

No AI runtime classes or new database tables belong in this phase.

### Phase 1 — AI context metadata

**Goal** Add a small, authenticated metadata surface without exposing business execution through
new AI wrappers.

**Candidate endpoints**

```text
GET /ai/context
GET /ai/capabilities
```

**Context may contain**

- authenticated actor and AI client identity
- accessible workspaces
- selected workspace summary
- platform version and supported job types
- bounded worker and run summaries
- the read-only capabilities available to this client

**Required controls**

- Existing authentication and permission interceptors remain active.
- Workspace access is derived from server-side authorization.
- Context uses explicit projection DTOs.
- Secrets, credentials, raw configuration, and unrestricted logs are excluded.
- The capability list is generated by the server and cannot be extended by prompt content.

**Exit criteria**

- An authorized caller can discover the project and its allowed read capabilities.
- A caller cannot use context to enumerate another workspace or obtain credentials.
- Context size, pagination, and retention behavior are documented.

### Phase 2 — Read-only AI tool usage

**Goal** Let an AI Agent call existing HTTP endpoints to answer project questions.

**Initial capability set**

- workspace listing
- workflow listing and detail
- workflow DAG inspection
- flow-run listing and detail
- bounded log retrieval
- worker listing and health summary

The Agent receives tool descriptions and JSON schemas from the verified API contract. It calls
existing endpoints with the current token, workspace header, request ID, and audit metadata. The
backend does not add a parallel implementation for every tool.

**Exit criteria**

- AI can answer common read-only questions using live data.
- Cross-workspace access is rejected by the same permission boundary as a normal client.
- Logs, errors, and responses are redacted and size-limited.
- AI calls are visible in audit records and application logs without storing secrets or full
  unrestricted prompts.

### Phase 3 — Safe planning and controlled writes

**Goal** Add a small number of useful writes with explicit policy.

**Candidate operations**

- validate a workflow
- create a non-executable workflow draft
- update non-secret metadata
- submit a workflow run after confirmation

**Required controls**

- effective permission is the intersection of user permission, AI client allowlist, workspace
  allowlist, and operation risk policy
- write operations have idempotency keys
- destructive or execution operations use plan, confirmation, execute, and poll
- responses return stable operation or run identifiers
- shell, SQL, credential, arbitrary URL, and uploaded code fields stay out of the initial write
  allowlist

**Exit criteria**

- Retried requests do not duplicate runs or destructive actions.
- A user can review the exact target, workspace, parameters, and side effects before confirmation.
- A revoked AI client can no longer perform writes.

### Phase 4 — Execution control and administration

**Goal** Consider higher-risk operations only after the previous phases have operational evidence.

**Candidates**

- retry or cancel runs
- schedule changes
- worker administration
- datasource management
- deletion and purge

Every candidate requires a separate risk review. Worker administration, datasource changes,
deletion, purge, and arbitrary execution configuration remain disabled by default.

### Phase 5 — External protocol adapters

**Goal** Expose the same verified capabilities to external AI runtimes through a selected protocol.

The initial external handoff uses authenticated REST. Revisit protocol adapters such as MCP when
an integration needs one. Any adapter must use the existing capability catalog, authorization
policy, confirmation state, redaction rules, and audit model.

### Phase 6 — Embedded AI experience

**Goal** Add a product-facing assistant after the HTTP and capability contracts are stable.

The embedded experience may use the same HTTP path as an external Agent. An in-process invocation
can be considered later when a measured use case needs it. It must preserve the same policy and
audit behavior.

## Cross-cutting security work

These controls apply to every phase.

- **Secret isolation** Use allowlisted DTOs and redact responses, errors, logs, traces, prompts,
  tool results, and audit records.
- **Workspace isolation** Check both the request workspace and every target resource.
- **Capability isolation** Allow only server-registered operations and fields.
- **Execution isolation** Do not expose generic shell, Python, SQL, filesystem, network proxy,
  compilation, plugin, or container tools.
- **Prompt-injection resistance** Treat workflow text, logs, uploaded files, and external output
  as untrusted data. They cannot change authorization or approval state.
- **Provider egress policy** Send only the minimum required data to an external model provider.
- **Session retention** Define retention and deletion for prompts, tool calls, results, and
  summaries. Recheck permissions when old sessions are reopened.
- **Abuse controls** Bound tool calls, result sizes, log ranges, concurrent runs, model tokens,
  and request rates. Provide a write-capability kill switch.
- **Replay safety** Define idempotency and stable operation identifiers for every write.
- **Auditability** Record actor, client, workspace, capability, target, request ID, result, and
  confirmation while excluding credentials and unrestricted prompt content.
- **Catalog integrity** Version capability definitions and require code review for permission or
  risk changes.

## Review cadence

When this work is resumed, start by checking this roadmap and the linked architecture document.
For every implementation slice, record:

- the phase and exit criterion being advanced
- the exact endpoints, DTOs, and permissions affected
- data that becomes visible to AI
- new write or execution capability
- audit and rollback behavior
- compile and focused verification results
- unresolved risks and the next slice

Do not begin model-provider integration while Phase 0 has unresolved secret exposure or ambiguous
workspace authorization.

## Deferred decisions

- AI credential storage and rotation model
- whether the first external adapter is REST-only or includes MCP
- provider selection and data-retention policy
- When integrating the first AI client that calls business APIs, review how audit logs distinguish
  human and AI requests, identify the initiating user and calling client from trusted request
  identity, and whether this requires a schema migration.
- Before exposing Job or Run data to AI, review secrets embedded in job definitions and their
  copies in run snapshots, logs, and audit records. Define which fields the client may read.
- whether capability metadata is maintained in Java, annotations, generated files, or a persisted
  catalog
- whether any high-risk operation can be safely exposed to AI

## Success criteria for the long-term work item

The work is successful when an authorized AI client can understand the current project through
machine-readable context, call approved operations over HTTP, receive only data it is allowed to
see, perform no unapproved execution, and leave an auditable trail that operators can revoke or
investigate. The design remains successful when the model provider or protocol changes without
changing the platform's permission and data-safety boundaries.
