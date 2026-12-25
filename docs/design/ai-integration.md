# AI integration and AI-native capability boundary

> **Status** External HTTP integration comes first. The read-only discovery endpoints and filtered
> documentation pipeline are implemented. See
> [the roadmap](ai-roadmap.md) for phases and exit criteria.
>
> This design replaces the earlier `springdoc-api-skill.md` proposal. Springdoc and the
> OpenAPI generator remain useful implementation tools, but they are not the product-level AI
> contract.

## Goal

Allow an internal AI assistant and authorized external AI clients to understand the platform,
read live project context, and execute approved workflow operations through the same domain
services used by the web UI.

The design must preserve the existing REST API, workspace boundary, Quartz scheduling, flow-run
state machine, worker execution, and gRPC contracts. AI access is an additional entry point into
those capabilities.

## First delivery for external AI clients

Run `scripts/gen_ai_docs.sh` to generate `dist/flink-platform-api/`. When the exposed API or
allowlist changes, review the filtered output and copy it into the application resources before
packaging. Generate the packaged copy with the default relative server URL.

```bash
cp dist/flink-platform-api/ai-openapi.json flink-platform-web/src/main/resources/ai/ai-openapi.json
```

Configure the deployment URL and session token in the external client's HTTP tool or credential
store. The generated `SKILL.md` and `references/` can accompany the handoff. To include a specific
deployment URL in a separate handoff, generate that copy with `--base-url`.

The client can start with these requests.

```bash
curl -fsS -H "X-Token: $PLATFORM_TOKEN" "$PLATFORM_BASE_URL/ai/context"
curl -fsS -H "X-Token: $PLATFORM_TOKEN" "$PLATFORM_BASE_URL/ai/openapi"
curl -fsS -H "X-Token: $PLATFORM_TOKEN" "$PLATFORM_BASE_URL/ai/capabilities"
curl -fsS -H "X-Token: $PLATFORM_TOKEN" "$PLATFORM_BASE_URL/workspace/list"
```

Use `/ai/context` to discover workspaces and read `data.openApiPath`, which is relative to the
deployment base URL. `/ai/openapi` returns the raw filtered OpenAPI JSON, even when Springdoc is
disabled. It reads the contract bundled in the application and returns HTTP 404 if that resource
is missing. Use `/ai/capabilities` to
look up operations available to the caller. Pass `X-Workspace-Id` for workspace-scoped calls and
check the `code` field on business responses before reading `data`.

Existing HTTP permission and workspace checks govern business calls. The capability catalog
controls discovery and documentation. Existing business auditing covers `@Auditable` operations.
Client-specific authorization and AI attribution can be reviewed when an integration needs them.


## Current baseline

The repository already has a useful documentation seed.

- Springdoc can expose the REST surface in development and Docker profiles.
- `scripts/gen_api_skill.py` can turn the OpenAPI document into a static AI skill.
- Existing requests use `X-Token`, `X-Workspace-Id`, `LoginInterceptor`,
  `PermissionInterceptor`, `RequestContext`, and `WorkspaceTenantLineHandler`.
- Workflow submission and execution already pass through `FlowRunTriggerService`,
  `FlowRunCreationService`, `FlowRunStateService`, and the worker coordinator.

The generated OpenAPI skill describes syntax. It does not describe current workspace context,
capability risk, confirmation requirements, idempotency, asynchronous execution, or an AI
client's authorization scope. Directly exposing every CRUD endpoint would also require the model
to infer business operations from implementation-oriented APIs.

## Design principles

1. Reuse domain services and existing authorization. AI must not implement a second scheduler,
   tenant filter, or flow state machine.
2. Expose business capabilities instead of asking the model to compose low-level CRUD calls.
3. Treat workspace scope as server-side authorization data. The model cannot select an arbitrary
   workspace by putting an ID in a prompt or tool argument.
4. Default to read-only access. Writes require an explicit capability grant and, where required,
   a confirmation step.
5. Make every invocation auditable and traceable to an AI client, user, workspace, and request.
6. Keep capability definitions as the source from which OpenAPI, AI skill files, and MCP tools
   can be generated.
7. Keep the API versionable. A tool schema must not change because a UI-oriented REST DTO was
   refactored.
8. Use HTTP as the primary AI-to-project boundary so existing authentication, workspace checks,
   business transactions, and audit behavior apply to AI calls from the first release.

## Why introduce `/ai`

`/ai` is an adapter boundary for machine-oriented context and capabilities. It does not replace
the existing endpoints and it does not require internal services to call HTTP.

### Reusing existing paths directly

Existing paths such as `/jobFlow`, `/jobFlowRun`, `/worker`, and `/workspace` remain the canonical
REST API for the UI and ordinary API clients. An early read-only prototype can call them directly.
That approach is useful for validating authentication and workspace behavior.

It becomes a poor long-term contract for AI because the current surface contains implementation
oriented CRUD operations, mixed response shapes, UI pagination choices, and endpoints whose side
effects are only obvious after reading source code. An AI client also needs a compact list of
capabilities, risk metadata, confirmation rules, and operation semantics. Adding those concerns
to every existing endpoint would couple the general product API to one class of clients.

### Why not add AI metadata to every existing endpoint

OpenAPI annotations can improve descriptions, but annotations cannot by themselves provide a
live context snapshot, an AI client's capability allowlist, a plan/confirm flow, or a stable
business operation such as “submit this workflow once with this idempotency key”. They should
remain part of documentation quality, not the entire AI boundary.

### Why `/ai` is the boundary

The path makes the audience and contract explicit. It gives the backend one place to enforce AI
client policy, redact context, attach AI audit fields, and expose versioned tool schemas. The
adapter can translate a tool call into existing services without duplicating business logic.

External clients use `/ai` for discovery and the existing REST API for business operations. This
reuses the current HTTP boundary for permission and audit behavior. An embedded assistant can
share the HTTP contract in a later release.

An alternative name such as `/mcp` would bind the product contract to one transport protocol.
`/ai` describes the product boundary while allowing REST, MCP, or an internal invocation API to
coexist.

## Target architecture

```text
Embedded assistant ---HTTP---> existing REST API <---HTTP--- External AI
                                    |
                           existing auth and audit
                                    |
                             existing domain services
                                    |
                       context and capability metadata
                              supplied by `/ai`
```

The initial AI adapter is an HTTP client and tool catalog. It calls existing controllers for
business operations, so `LoginInterceptor`, `PermissionInterceptor`, `RequestContext`, tenant
filtering, controller validation, business transactions, and existing audit behavior stay on the
normal path. A capability registry describes which existing endpoints can be exposed to AI. It
does not require a second implementation of every endpoint.

## Capability registry

Each capability has a machine-readable definition.

| Field | Meaning |
| --- | --- |
| `name` | Stable tool name, for example `workflow.list` or `flowRun.get` |
| `description` | Business meaning and important constraints |
| `inputSchema` | JSON Schema for the command |
| `outputSchema` | JSON Schema for the result |
| `permission` | Existing permission such as `TASK_VIEW` or `TASK_EDIT` |
| `workspaceRequired` | Whether the command requires a workspace |
| `accessMode` | `READ_ONLY`, `WRITE`, or `ADMIN` |
| `confirmation` | `NONE`, `USER_REQUIRED`, or `ADMIN_REQUIRED` |
| `idempotency` | Whether a caller must provide an idempotency key |
| `async` | Whether the result represents an operation or flow run to poll |
| `redaction` | Fields that must never appear in context or audit payloads |

The registry is the source for:

- `/ai/capabilities`
- generated AI skill references
- OpenAPI descriptions for the AI adapter
- MCP tool definitions, if MCP is enabled
- an internal tool catalog for the embedded assistant

## Initial read-only capabilities

The first slice should avoid changes to scheduler behavior and expose only high-value queries.

| Capability | Existing path through the code |
| --- | --- |
| `workspace.list` | Existing workspace service and role filtering |
| `workspace.summary` | Workspace metadata, worker summary, and counts |
| `workflow.list` | `JobFlowService` and current workspace tenant filtering |
| `workflow.get` | `JobFlowService` and DAG representation |
| `workflow.validate` | Existing graph validation and request validation |
| `flowRun.list` | `JobFlowRunService` |
| `flowRun.get` | `JobFlowRunService` and persisted state |
| `flowRun.logs` | Existing log retrieval path with redaction |
| `worker.list` | Worker service and workspace visibility rules |

The initial AI-specific interface should be small:

```text
GET  /ai/context
GET  /ai/capabilities
```

The capability catalog maps tool names to existing HTTP operations. For example, `workflow.list`
may map to `GET /jobInfo/page` or the current workflow endpoint after its request and response
contract is verified. If a future operation needs a composite business transaction, add an
explicit business endpoint. Do not create generic `/ai/tools/**` wrappers solely to rename every
existing REST endpoint.

## Live context

`GET /ai/context` returns a bounded, permission-filtered snapshot.

It may contain:

- authenticated AI client and delegated user identity
- accessible workspaces and their types
- the selected workspace, when one is supplied and authorized
- available workers and health summaries
- workflow and run status summaries
- supported job types and platform version
- capability names available to this client
- links to relevant documentation or schema versions

It must not contain datasource credentials, session tokens, secrets, unredacted environment
variables, or data from workspaces outside the client's allowlist.

Context should be deliberately bounded. Large workflow graphs, logs, and historical runs should
be fetched through dedicated capabilities with pagination and explicit limits.

## Data safety and execution boundaries

The system cannot guarantee that a model will never infer a sensitive fact from harmless-looking
business data. It can guarantee stronger properties at the system boundary. Secrets and
unapproved execution primitives must never enter the model context, tool result, or AI audit
payload in the first place.

### Data classification

Classify AI-visible data before exposing a capability.

| Class | Examples | Default AI behavior |
| --- | --- | --- |
| Public platform metadata | API version, job type names, status enum values | May be returned |
| Workspace business data | workflow names, DAG structure, run status | Return only for authorized workspace |
| Sensitive operational data | datasource properties, hostnames, raw logs, user details | Dedicated projection and redaction required |
| Secrets | passwords, tokens, private keys, cloud credentials | Never return, store, or send to model |
| Execution primitives | shell commands, SQL text, arbitrary URLs, file contents, plugin code | Never expose as general-purpose AI tools |

Do not serialize DAO entities or configuration objects directly into AI responses. Use explicit
allowlisted response DTOs. Remove password-like fields even when a source object contains them
under an unexpected name. Error responses must not include stack traces, SQL, connection strings,
configuration dumps, or exception causes that reveal secrets.

### Input and output controls

Every AI-visible endpoint needs both an input policy and an output policy.

- Validate request bodies with the same DTO validation used by ordinary clients.
- Limit page size, log range, result count, string length, and recursion depth.
- Redact secrets in response DTOs, error messages, logs, traces, and audit records.
- Do not let model-generated text become an HTTP URL, SQL statement, shell command, file path,
  class name, or plugin identifier without an explicit allowlist.
- Treat workflow descriptions, task names, logs, and uploaded text as untrusted data. They may
  contain prompt-injection instructions and must never change server-side authorization.

### No arbitrary code execution

The initial AI tool set must not contain generic shell, Python, SQL, filesystem, browser, network
proxy, Java compilation, plugin installation, or container execution tools. The model can invoke
only the documented HTTP operations that are explicitly enabled for its AI client.

This is especially important for this project because a workflow definition can contain shell or
SQL jobs. Giving AI unrestricted workflow create or update access could indirectly grant code
execution. Initial AI capabilities should therefore exclude creation or modification of job
vertices that accept arbitrary commands, scripts, SQL, credentials, or external endpoints.
Those fields require separate reviewed capabilities and an execution sandbox if they are ever
opened to AI.

Prompt instructions such as “never run shell commands” are useful context but are not a security
control. The server-side tool allowlist and request validation must make the operation impossible
when the capability is not granted.

### Dangerous operations

Classify operations by risk and deny high-risk capabilities by default.

| Risk | Examples | Default policy |
| --- | --- | --- |
| Read | list workflow, get run status, list workers | Allowed when permission and workspace match |
| Controlled write | update description, create draft | Explicit AI client grant |
| Execution | submit, retry, cancel run | Grant plus idempotency, some actions require confirmation |
| Destructive or administrative | delete, purge, datasource changes, worker administration | Disabled by default, explicit admin policy and confirmation |

The API must enforce the classification before dispatching to an existing controller. A model
cannot lower the risk by changing a tool name or adding a flag in JSON.

## Authentication and workspace authorization

The AI boundary should support a dedicated AI client or service account rather than requiring an
external model to hold a human user's long-lived `X-Token`.

An AI credential should have:

- client identity and expiration
- allowed workspace IDs or workspace groups
- allowed capability names
- read-only or write mode
- optional request rate limits

Every invocation must perform both checks:

1. the existing user or service identity has the required permission
2. the AI credential is allowed to invoke the capability for the target workspace

The effective authorization is the intersection of all applicable grants:

```text
effective access = delegated user permissions
                   ∩ AI client capability allowlist
                   ∩ AI client workspace allowlist
                   ∩ operation risk policy
```

An AI client must never elevate a user's permission. A service account used without a delegated
user should have its own narrowly scoped role and workspace allowlist. Global administrator
permissions should not automatically become available to an AI client.

The server must derive the effective workspace from the authenticated request and capability
policy. A model-supplied workspace ID is only a candidate input and never an authorization grant.
The adapter should establish `RequestContext` before calling tenant-scoped services and clear it
after the operation.

`/ai/**` must be added to the protected path list in `AppConfiguration`, unless a specific
metadata endpoint is intentionally public. The normal `LoginInterceptor` and
`PermissionInterceptor` behavior should remain in force.

The initial implementation can keep permission and audit enforcement at the HTTP boundary. The
AI client identity should be represented as request metadata and as an audit actor. No direct
Service entry point should be introduced until the same policy checks can be applied there.

## Write operations and confirmation

Write capabilities should follow a plan and confirmation flow.

```text
plan -> confirm -> execute -> poll
```

For a workflow submission, the plan response should include the selected workspace, workflow,
parameters, expected side effects, permission used, and an expiration time. Confirmation should
bind to a hash of the plan and the caller identity. Execution should accept an idempotency key
and return the existing flow run when the same request is retried.

The first write capabilities may include:

- create a workflow draft
- update non-secret workflow metadata
- submit a workflow run after confirmation

Cancellation, retry, schedule changes, worker administration, datasource changes, and deletion
should be separate capabilities with explicit grants. They must call existing state and service
operations. The AI layer must not set `JobFlowRun` status directly or bypass the state machine.

## Asynchronous operations

Workflow execution is already asynchronous. AI responses should return stable identifiers and
polling instructions rather than waiting inside the HTTP request.

The result should include:

- `operationId` when the adapter creates an operation record
- `flowRunId` when a flow run has been submitted
- current status
- next permitted query capability
- a bounded status summary

The existing `SUBMITTED`, `WAITING`, `RUNNING`, `SUCCESS`, `FAILURE`, and `KILLED` states remain
the source of truth. The AI adapter only translates them into a stable response schema.

## Audit and observability

Every AI call should record:

- AI client ID
- delegated user ID, if present
- session and request IDs
- capability name and schema version
- workspace ID
- target resource IDs
- redacted argument summary
- result status and error code
- confirmation ID for writes
- latency and model/provider metadata when available

Audit records must not store credentials or unrestricted prompt content. Existing audit logging
can be reused where its schema is sufficient. A focused migration is appropriate if AI actor and
request metadata cannot be represented without ambiguity.

## Additional security controls

### Prompt injection and untrusted project content

Workflow names, descriptions, task parameters, logs, uploaded resources, and external job output
are data. They can contain text that instructs the model to reveal secrets or ignore policy. The
agent must label tool results as untrusted data, and the server must enforce authorization without
consulting model-generated explanations. A string returned from a workflow must never grant a
capability, change the workspace, or approve a confirmation.

### Confused-deputy prevention

The AI endpoint must not accept a user ID, role, workspace grant, or audit actor as trusted input.
Those values come from the authenticated token and server-side policy. Resource IDs must be
checked against the selected workspace before the existing controller or service reads or writes
them. A valid AI token for one workspace must not become a cross-workspace query through a
different resource ID.

### Data egress and provider boundaries

If prompts or tool results are sent to an external model provider, configure an explicit egress
policy. The provider should receive only the fields required for the current task. Secrets,
credentials, raw datasource configuration, and unrestricted logs must be removed before the
outbound model call. Provider retention, training use, region, and encryption settings must be
part of deployment configuration and review.

### Session memory and retention

AI conversation history can become a second copy of workspace data. Define retention and deletion
rules for prompts, tool inputs, tool outputs, and generated summaries. Store references to large
logs or workflow payloads instead of duplicating them in session memory. Apply the same workspace
and user access checks when a previous session is reopened.

### Rate, cost, and resource limits

Bound every AI request and session. Enforce maximum tool calls per turn, maximum result bytes,
maximum log range, maximum concurrent runs submitted by an AI client, model token budgets, and
request rate limits. These controls protect both confidentiality and availability. The backend
should expose a kill switch that disables write capabilities for an AI client or all AI clients.

### Concurrency and retry safety

AI agents retry when responses are delayed or ambiguous. Every write capability must define its
idempotency behavior. A retry must not create duplicate runs, duplicate schedules, or repeated
deletes. The server should return a stable operation or flow-run identifier and make the current
state queryable.

### Supply chain and tool catalog integrity

The model must receive a server-generated capability catalog. Do not allow prompts, uploaded
documents, or external MCP servers to add tools to the project dynamically. Capability definitions
and risk classifications require code review, versioning, and deployment integrity checks.

### Incident response

Security operations need to identify AI calls quickly. Include request IDs in audit events and
application logs, redact sensitive fields before logging, retain enough metadata to reconstruct a
write operation, and support revoking an AI credential without redeploying the application.

## Springdoc and generated skills

The existing Springdoc implementation remains useful for ordinary REST documentation. Improve
controller metadata with `@Tag`, `@Operation`, parameter descriptions, examples, permissions,
and error responses as the affected endpoints are touched.

`scripts/gen_api_skill.py` can continue generating a static skill from OpenAPI. In the target
architecture it should consume the capability registry or an AI-specific OpenAPI document when
possible. Generated artifacts should be versioned or published through CI deliberately. They
should not be the only source of runtime context.

Production API documentation should be authenticated or published as a controlled artifact.
Enabling anonymous `/v3/api-docs` in production would expose the full implementation surface and
does not provide the authorization metadata required by the AI boundary.

## Incremental rollout

### Slice 1: read-only foundation

Expected modules and files:

- `flink-platform-web` AI controller, capability registry, context service, and policy adapter
- protected path registration in `AppConfiguration`
- AI client configuration and request metadata
- audit integration using existing services where possible
- design and API documentation

Deliverable behavior:

- authenticated AI client can list allowed capabilities
- AI can read bounded workspace and workflow context
- workspace and permission checks are enforced by the same request boundary
- all calls are auditable

This slice should not change Quartz, gRPC, flow-run transitions, or database schema unless the
existing audit contract cannot represent the required actor metadata.

### Slice 2: stable read tools

Expose the existing workflow, run, log, and worker HTTP endpoints as AI tools with typed schemas,
pagination, limits, and redaction. Generate the AI skill and OpenAPI references from the verified
endpoint contracts where practical.

### Slice 3: planned writes

Add draft edits, validation, and confirmed workflow submission with idempotency and asynchronous
polling. Reuse `FlowRunTriggerService` and `FlowRunCreationService`.

### Slice 4: external protocol adapter

Expose the same capability registry through MCP or another selected protocol. Keep authentication,
workspace policy, confirmation, and audit in the backend rather than trusting the protocol host.

### Slice 5: embedded assistant

Connect the product's internal AI experience to the same capability service. The embedded path can
avoid HTTP, but it must use the same schemas, authorization policy, and audit model.

## Risks and review points

- Existing tenant filtering is intentionally fail-open when no request context exists. AI calls
  must always establish an explicit workspace context before accessing tenant-scoped data.
- Logs and datasource metadata may contain secrets. Redaction must be capability-specific and
  tested against representative payloads.
- Flow submission can be retried. Idempotency must be enforced at the domain boundary rather than
  relying on the model to avoid duplicate calls.
- A tool schema change can invalidate external agents. Version capability schemas and preserve
  compatibility for existing clients.
- AI clients can generate high request volume. Add bounded page sizes, result limits, and rate
  controls before enabling external access.
- Workflow fields that accept shell, SQL, arbitrary URLs, credentials, or uploaded code can turn
  an apparently ordinary write API into code execution. Keep those fields outside the initial AI
  allowlist and review them as separate high-risk capabilities.
- Prompt instructions are not authorization. Enforce every restriction in the HTTP boundary,
  request schema, capability allowlist, and server-side policy.

## Open decisions

1. Whether AI credentials are backed by the existing token table, a separate client table, or an
   external identity provider.
2. Which external integrations, if any, need a protocol adapter beyond the HTTP handoff.
3. Whether existing audit tables can store AI actor and request metadata without a migration.
4. Whether capability definitions live in Java records, annotated services, or a persisted catalog.
5. Which write capability is valuable enough for the first confirmation flow.
