#!/usr/bin/env python3
from __future__ import annotations

import argparse
import copy
import json
import os
import pathlib
import re
import urllib.error
import urllib.request
from collections import defaultdict, deque
from urllib.parse import quote, urlsplit

HTTP_METHODS = ("get", "post", "put", "delete", "patch")
SENSITIVE_FIELD_PATTERNS = (
    re.compile(r"password", re.IGNORECASE),
    re.compile(r"secret", re.IGNORECASE),
    re.compile(r"private.?key", re.IGNORECASE),
    re.compile(r"access.?key", re.IGNORECASE),
    re.compile(r"(^|_)token($|_)", re.IGNORECASE),
    re.compile(r"command", re.IGNORECASE),
    re.compile(r"(^|_)sql($|_)", re.IGNORECASE),
    re.compile(r"createsql", re.IGNORECASE),
    re.compile(r"(^|_)subject($|_)", re.IGNORECASE),
    re.compile(r"route.?url", re.IGNORECASE),
    re.compile(r"(^|_)flow($|_)", re.IGNORECASE),
    re.compile(r"environment", re.IGNORECASE),
    re.compile(r"backinfo", re.IGNORECASE),
    re.compile(r"raw.?log", re.IGNORECASE),
)


def load_json(source: str) -> dict:
    if source.startswith(("http://", "https://")):
        with urllib.request.urlopen(source, timeout=10) as response:
            return json.load(response)
    return json.loads(pathlib.Path(source).read_text(encoding="utf-8"))


def ref_name(schema: dict | None) -> str | None:
    if isinstance(schema, dict) and "$ref" in schema:
        return schema["$ref"].rsplit("/", 1)[-1]
    return None


def type_label(schema: dict | None) -> str:
    if not isinstance(schema, dict):
        return "any"
    name = ref_name(schema)
    if name:
        return f"`{name}`"
    if "oneOf" in schema:
        return " | ".join(type_label(item) for item in schema["oneOf"])
    if "anyOf" in schema:
        return " | ".join(type_label(item) for item in schema["anyOf"])
    if schema.get("type") == "array":
        return f"{type_label(schema.get('items'))}[]"
    schema_type = schema.get("type", "any")
    if schema_type == "object" and "additionalProperties" in schema:
        return f"map<{type_label(schema['additionalProperties'])}>"
    return schema_type


def component_ref(ref: str) -> tuple[str, str] | None:
    prefix = "#/components/"
    if not ref.startswith(prefix):
        return None
    parts = ref[len(prefix) :].split("/", 1)
    if len(parts) != 2:
        return None
    return parts[0], parts[1].replace("~1", "/").replace("~0", "~")


def collect_component_refs(node, refs: set[tuple[str, str]]) -> None:
    if isinstance(node, dict):
        ref = node.get("$ref")
        if isinstance(ref, str):
            parsed = component_ref(ref)
            if parsed:
                refs.add(parsed)
        for value in node.values():
            collect_component_refs(value, refs)
    elif isinstance(node, list):
        for item in node:
            collect_component_refs(item, refs)


def collect_security_scheme_names(node, names: set[str]) -> None:
    if isinstance(node, dict):
        security = node.get("security")
        if isinstance(security, list):
            for requirement in security:
                if isinstance(requirement, dict):
                    names.update(requirement.keys())
        for value in node.values():
            collect_security_scheme_names(value, names)
    elif isinstance(node, list):
        for item in node:
            collect_security_scheme_names(item, names)


def prune_components(spec: dict, paths: dict) -> dict:
    source_components = spec.get("components") or {}
    refs: set[tuple[str, str]] = set()
    collect_component_refs(paths, refs)

    security_names: set[str] = set()
    collect_security_scheme_names(paths, security_names)
    refs.update(("securitySchemes", name) for name in security_names)

    kept: dict[str, dict] = defaultdict(dict)
    pending = deque(refs)
    while pending:
        section, name = pending.popleft()
        if name in kept[section]:
            continue
        section_values = source_components.get(section) or {}
        value = section_values.get(name)
        if value is None:
            raise ValueError(f"OpenAPI reference is missing: components/{section}/{name}")
        kept[section][name] = value
        nested_refs: set[tuple[str, str]] = set()
        collect_component_refs(value, nested_refs)
        pending.extend(nested_refs)

    return {section: values for section, values in kept.items() if values}


def field_is_sensitive(field: str) -> bool:
    return any(pattern.search(field) for pattern in SENSITIVE_FIELD_PATTERNS)


def validate_no_sensitive_fields(node, location: str) -> None:
    if isinstance(node, dict):
        properties = node.get("properties")
        if isinstance(properties, dict):
            for field, value in properties.items():
                if field_is_sensitive(field):
                    raise ValueError(f"Sensitive field is exposed in AI OpenAPI: {location}.{field}")
                validate_no_sensitive_fields(value, f"{location}.{field}")
        for key, value in node.items():
            if key != "properties":
                validate_no_sensitive_fields(value, f"{location}.{key}")
    elif isinstance(node, list):
        for index, value in enumerate(node):
            validate_no_sensitive_fields(value, f"{location}[{index}]")


def enabled_capabilities(catalog: dict) -> list[dict]:
    capabilities = catalog.get("capabilities")
    if not isinstance(capabilities, list):
        raise ValueError("Capability catalog must contain a capabilities list")
    enabled = [item for item in capabilities if item.get("enabled") is True]
    for item in enabled:
        for field in ("name", "method", "path", "description"):
            if not item.get(field):
                raise ValueError(f"Enabled capability is missing {field}: {item}")
    return enabled


def filter_spec(spec: dict, catalog: dict) -> tuple[dict, list[dict]]:
    selected_paths: dict[str, dict] = {}
    capabilities = enabled_capabilities(catalog)
    for capability in capabilities:
        path = capability["path"]
        method = capability["method"].lower()
        path_item = spec.get("paths", {}).get(path)
        if path_item is None or method not in path_item:
            raise ValueError(
                f"Enabled capability is missing from OpenAPI: "
                f"{capability['name']} {method.upper()} {path}"
            )
        operation = copy.deepcopy(path_item[method])
        operation["x-ai-capability"] = capability["name"]
        operation["x-ai-access-mode"] = capability.get("accessMode", "READ_ONLY")
        operation["x-ai-risk"] = capability.get("risk", "UNKNOWN")
        if capability.get("permission"):
            operation["x-ai-permission"] = capability["permission"]
        operation["security"] = [{"X-Token": []}]
        if capability.get("workspaceRequired") and not any(
            parameter.get("name") == "X-Workspace-Id" and parameter.get("in") == "header"
            for parameter in operation.get("parameters", [])
        ):
            operation.setdefault("parameters", []).append(
                {
                    "name": "X-Workspace-Id",
                    "in": "header",
                    "required": True,
                    "description": "Authorized workspace scope for this request.",
                    "schema": {"type": "string"},
                }
            )
        selected_paths.setdefault(path, {})[method] = operation

    source_spec = copy.deepcopy(spec)
    source_spec.setdefault("components", {}).setdefault("securitySchemes", {})["X-Token"] = {
        "type": "apiKey",
        "in": "header",
        "name": "X-Token",
        "description": "Authenticated platform session token.",
    }
    ai_spec = {
        "openapi": spec.get("openapi", "3.1.0"),
        "info": copy.deepcopy(spec.get("info", {})),
        "servers": copy.deepcopy(spec.get("servers", [])),
        "paths": selected_paths,
        "components": prune_components(source_spec, selected_paths),
    }
    if "externalDocs" in spec:
        ai_spec["externalDocs"] = copy.deepcopy(spec["externalDocs"])
    if "tags" in spec:
        ai_spec["tags"] = copy.deepcopy(spec["tags"])

    validate_no_sensitive_fields(ai_spec["paths"], "paths")
    validate_no_sensitive_fields(ai_spec["components"], "components")
    return ai_spec, capabilities


def schema_fields(name: str, schemas: dict, seen: set[str]) -> list[str]:
    if name in seen:
        return []
    seen.add(name)
    schema = schemas.get(name, {})
    if "allOf" in schema:
        properties = {}
        required = set()
        for part in schema["allOf"]:
            part_name = ref_name(part)
            part_schema = schemas.get(part_name, {}) if part_name else part
            properties.update(part_schema.get("properties", {}))
            required.update(part_schema.get("required", []))
        schema = {"properties": properties, "required": list(required)}
    properties = schema.get("properties") or {}
    if not properties:
        return [f"- `{name}`: {type_label(schema)}"]

    lines = []
    for field, prop in properties.items():
        if not isinstance(prop, dict):
            continue
        metadata = []
        if field in schema.get("required", []):
            metadata.append("required")
        if "enum" in prop:
            metadata.append("enum: " + ", ".join(str(value) for value in prop["enum"]))
        if "example" in prop:
            metadata.append(f"example: {prop['example']!r}")
        description = prop.get("description")
        line = f"- `{field}`: {type_label(prop)}"
        if metadata:
            line += f" ({'; '.join(metadata)})"
        if description:
            line += f" — {description}"
        lines.append(line)
    return lines


def collect_refs(node, refs: set[str]) -> None:
    if isinstance(node, dict):
        name = ref_name(node)
        if name:
            refs.add(name)
        for value in node.values():
            collect_refs(value, refs)
    elif isinstance(node, list):
        for item in node:
            collect_refs(item, refs)


def render_endpoint(path: str, method: str, operation: dict, capability: dict) -> tuple[list[str], set[str]]:
    refs: set[str] = set()
    lines = [f"### {method.upper()} {path}", ""]
    lines.append(f"**Capability** `{capability['name']}`")
    lines.append(capability["description"])
    lines.append("")
    lines.append(
        f"**Permission** `{capability.get('permission') or 'authenticated'}`  "
        f"**Workspace** `{'required' if capability.get('workspaceRequired') else 'optional'}`  "
        f"**Risk** `{capability.get('risk', 'UNKNOWN')}`"
    )
    lines.append("")

    summary = operation.get("summary")
    description = operation.get("description")
    if summary:
        lines.append(summary)
    if description:
        lines.append(description)
    if summary or description:
        lines.append("")

    parameters = operation.get("parameters") or []
    if parameters:
        lines.append("**Parameters**")
        for parameter in parameters:
            name = parameter.get("name", "?")
            where = parameter.get("in", "?")
            required = ", required" if parameter.get("required") else ""
            parameter_description = parameter.get("description")
            line = f"- `{name}` ({where}{required}): {type_label(parameter.get('schema'))}"
            if parameter_description:
                line += f" — {parameter_description}"
            lines.append(line)
        lines.append("")

    request_schema = (
        operation.get("requestBody", {}).get("content", {}).get("application/json", {}).get("schema")
    )
    if request_schema:
        collect_refs(request_schema, refs)
        lines.append(f"**Request body**: {type_label(request_schema)}")
        lines.append("")

    ok_response = (operation.get("responses") or {}).get("200", {})
    content = ok_response.get("content") or {}
    if content:
        response_schema = next(iter(content.values())).get("schema")
        collect_refs(response_schema, refs)
        lines.append(f"**Response**: {type_label(response_schema)}")
        lines.append("")
    return lines, refs


def capability_map(capabilities: list[dict]) -> dict[tuple[str, str], dict]:
    return {(item["path"], item["method"].lower()): item for item in capabilities}


def write_skill(
    ai_spec: dict, capabilities: list[dict], skill_dir: pathlib.Path, ai_spec_path: pathlib.Path
) -> None:
    schemas = ai_spec.get("components", {}).get("schemas", {})
    groups: dict[str, list[tuple[str, str, dict]]] = defaultdict(list)
    capability_by_operation = capability_map(capabilities)
    for path, methods in ai_spec.get("paths", {}).items():
        group = path.strip("/").split("/")[0] or "root"
        for method, operation in methods.items():
            if method in HTTP_METHODS:
                groups[group].append((path, method, operation))

    refs_dir = skill_dir / "references"
    refs_dir.mkdir(parents=True, exist_ok=True)
    for existing in refs_dir.glob("*.md"):
        existing.unlink()
    index_lines = []
    for group in sorted(groups):
        endpoints = sorted(groups[group], key=lambda item: (item[0], item[1]))
        body = [f"# {group}", ""]
        group_schemas: set[str] = set()
        for path, method, operation in endpoints:
            capability = capability_by_operation[(path, method)]
            lines, refs = render_endpoint(path, method, operation, capability)
            body.extend(lines)
            group_schemas.update(refs)

        pending = deque(group_schemas)
        while pending:
            nested: set[str] = set()
            collect_refs(schemas.get(pending.popleft(), {}), nested)
            new_schemas = (nested & schemas.keys()) - group_schemas
            group_schemas.update(new_schemas)
            pending.extend(new_schemas)

        body.extend(["## Schemas", ""])
        seen: set[str] = set()
        for name in sorted(group_schemas):
            fields = schema_fields(name, schemas, seen)
            body.append(f"### {name}")
            body.extend(fields or ["- (empty)"])
            body.append("")
        (refs_dir / f"{group}.md").write_text("\n".join(body).rstrip() + "\n", encoding="utf-8")
        index_lines.append(f"- [{group}](references/{quote(group)}.md) — {len(endpoints)} operations")

    spec_link = quote(pathlib.Path(os.path.relpath(ai_spec_path, skill_dir)).as_posix())
    base_url = ai_spec["servers"][0]["url"]
    deployment = f"`{base_url}`" if base_url != "/" else "the deployment URL supplied by the operator"
    context_example = ""
    if ("/ai/context", "get") in capability_by_operation:
        context_example = """
Start with this request to discover the caller's workspaces.

```bash
curl -fsS -H "X-Token: $PLATFORM_TOKEN" "$PLATFORM_BASE_URL/ai/context"
```

Read `data.openApiPath` when present to download the filtered contract over HTTP with the same
authentication. The contract is returned as raw OpenAPI JSON.
"""
    skill = f"""---
name: flink-platform-api
description: 调用 flink-platform 后端 AI allowlist 中的 REST API 时使用。包含鉴权、workspace、能力风险、接口参数和响应 schema。
---

# flink-platform API

- Base URL: {deployment}
- Authentication: `X-Token`
- Workspace header: `X-Workspace-Id` when the capability requires a workspace
- Response envelope: `ResultInfo<T>` with `code`, `desc`, and `data`
- `code == 0` means success. Other values are business errors.
- This skill contains only the server-approved AI capability allowlist.
- Never use a capability to retrieve passwords, tokens, secrets, arbitrary commands, SQL, or raw logs.

## How to call

Set `PLATFORM_BASE_URL` to the deployment base URL without a trailing slash. Supply `X-Token`
from the caller's authenticated session through the HTTP client's credential store or a local
`PLATFORM_TOKEN` environment variable. Read the matching reference for the HTTP method, path,
parameters, and response fields.
For workspace-scoped operations, supply the selected workspace ID as `X-Workspace-Id`.
Check the response `code` before reading `data`.

Use `/ai/context` to discover workspaces and `/ai/capabilities` to discover available operations
when those endpoints are listed below. Use the reference or AI OpenAPI for argument schemas.
{context_example}

## AI OpenAPI

The machine-readable contract is [ai-openapi.json]({spec_link}). If it uses `/` as the server URL,
configure the actual deployment base URL when importing the contract.

## Capability list

{chr(10).join(index_lines)}
"""
    (skill_dir / "SKILL.md").write_text(skill, encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser(description="Generate the filtered AI OpenAPI and skill from Springdoc")
    parser.add_argument("--input", default="http://localhost:9104/v3/api-docs")
    parser.add_argument("--spec-out", default="tmp/openapi.json")
    parser.add_argument("--ai-spec-out", type=pathlib.Path, help="Override the filtered contract output path")
    parser.add_argument("--catalog", default="flink-platform-web/src/main/resources/ai/capabilities.json")
    parser.add_argument("--skill-dir", type=pathlib.Path, default=pathlib.Path("dist/flink-platform-api"))
    parser.add_argument("--base-url", help="Deployment base URL to include in the external contract")
    args = parser.parse_args()

    base_url = "/"
    if args.base_url:
        parsed = urlsplit(args.base_url)
        if (
            parsed.scheme not in ("http", "https")
            or not parsed.hostname
            or parsed.username is not None
            or parsed.query
            or parsed.fragment
        ):
            parser.error("--base-url must be an HTTP(S) deployment URL without credentials, a query, or a fragment")
        base_url = args.base_url.rstrip("/")

    try:
        spec = load_json(args.input)
    except (TimeoutError, urllib.error.URLError) as exc:
        parser.error(
            f"cannot load OpenAPI from {args.input}: {exc}. "
            "Start the backend on port 9104 or pass a fresh OpenAPI JSON file with --input."
        )
    catalog = load_json(args.catalog)
    ai_spec, capabilities = filter_spec(spec, catalog)
    ai_spec["servers"] = [{"url": base_url}]

    spec_path = pathlib.Path(args.spec_out)
    spec_path.parent.mkdir(parents=True, exist_ok=True)
    spec_path.write_text(json.dumps(spec, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    ai_spec_path = args.ai_spec_out or args.skill_dir / "ai-openapi.json"
    ai_spec_path.parent.mkdir(parents=True, exist_ok=True)
    ai_spec_path.write_text(json.dumps(ai_spec, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    write_skill(ai_spec, capabilities, args.skill_dir, ai_spec_path)
    print(f"Wrote {spec_path} ({len(spec.get('paths', {}))} paths)")
    print(f"Wrote {ai_spec_path} ({len(ai_spec.get('paths', {}))} paths)")
    print(f"Wrote {args.skill_dir / 'SKILL.md'} ({len(capabilities)} capabilities)")


if __name__ == "__main__":
    main()
