#!/usr/bin/env python3
import argparse
import json
import pathlib
import urllib.request
from collections import defaultdict

HTTP_METHODS = ("get", "post", "put", "delete", "patch")


def load_spec(source: str) -> dict:
    if source.startswith(("http://", "https://")):
        with urllib.request.urlopen(source) as resp:
            return json.load(resp)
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
        return " | ".join(type_label(s) for s in schema["oneOf"])
    if "anyOf" in schema:
        return " | ".join(type_label(s) for s in schema["anyOf"])
    if schema.get("type") == "array":
        return f"{type_label(schema.get('items'))}[]"
    t = schema.get("type", "any")
    if t == "object" and "additionalProperties" in schema:
        return f"map<{type_label(schema['additionalProperties'])}>"
    return t


def schema_fields(name: str, schemas: dict, seen: set[str]) -> list[str]:
    if name in seen:
        return []
    seen.add(name)
    schema = schemas.get(name, {})
    if "allOf" in schema:
        props = {}
        required = set()
        for part in schema["allOf"]:
            part_name = ref_name(part)
            if part_name:
                part_schema = schemas.get(part_name, {})
            else:
                part_schema = part
            props.update(part_schema.get("properties", {}))
            required.update(part_schema.get("required", []))
        schema = {"properties": props, "required": list(required)}
    props = schema.get("properties") or {}
    if not props:
        return [f"- `{name}`: {type_label(schema)}"]
    lines = []
    for field, prop in props.items():
        if not isinstance(prop, dict):
            continue
        meta = []
        if field in schema.get("required", []):
            meta.append("required")
        if "enum" in prop:
            values = ", ".join(str(v) for v in prop["enum"])
            meta.append(f"enum: {values}")
        if "example" in prop:
            meta.append(f"example: {prop['example']!r}")
        desc = prop.get("description")
        line = f"- `{field}`: {type_label(prop)}"
        if meta:
            line += f" ({'; '.join(meta)})"
        if desc:
            line += f" — {desc}"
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


def render_endpoint(path: str, method: str, op: dict) -> tuple[list[str], set[str]]:
    refs: set[str] = set()
    lines = [f"### {method.upper()} {path}", ""]
    summary = op.get("summary")
    description = op.get("description")
    if summary:
        lines.append(f"{summary}")
    if description:
        lines.append(description)
    if summary or description:
        lines.append("")

    params = op.get("parameters") or []
    if params:
        lines.append("**参数**")
        for p in params:
            name = p.get("name", "?")
            where = p.get("in", "?")
            required = ", required" if p.get("required") else ""
            desc = p.get("description")
            line = f"- `{name}` ({where}{required}): {type_label(p.get('schema'))}"
            if desc:
                line += f" — {desc}"
            lines.append(line)
        lines.append("")

    request_schema = (
        op.get("requestBody", {})
        .get("content", {})
        .get("application/json", {})
        .get("schema")
    )
    if request_schema:
        collect_refs(request_schema, refs)
        lines.append(f"**请求体**: {type_label(request_schema)}")
        lines.append("")

    ok_response = (op.get("responses") or {}).get("200", {})
    content = ok_response.get("content") or {}
    if content:
        resp_schema = next(iter(content.values())).get("schema")
        collect_refs(resp_schema, refs)
        lines.append(f"**响应**: {type_label(resp_schema)}")
        lines.append("")
    return lines, refs


def main() -> None:
    parser = argparse.ArgumentParser(description="Generate an AI skill from a springdoc OpenAPI spec")
    parser.add_argument("--input", default="http://localhost:9104/v3/api-docs")
    parser.add_argument("--spec-out", default="tmp/openapi.json")
    parser.add_argument("--skill-dir", default=".claude/skills/flink-platform-api")
    args = parser.parse_args()

    spec = load_spec(args.input)
    schemas = spec.get("components", {}).get("schemas", {})

    spec_path = pathlib.Path(args.spec_out)
    spec_path.parent.mkdir(parents=True, exist_ok=True)
    spec_path.write_text(json.dumps(spec, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    groups: dict[str, list[tuple[str, str, dict]]] = defaultdict(list)
    for path, methods in spec.get("paths", {}).items():
        group = path.strip("/").split("/")[0] or "root"
        for method, op in methods.items():
            if method in HTTP_METHODS:
                groups[group].append((path, method, op))

    skill_dir = pathlib.Path(args.skill_dir)
    refs_dir = skill_dir / "references"
    refs_dir.mkdir(parents=True, exist_ok=True)

    index_lines = []
    for group in sorted(groups):
        endpoints = sorted(groups[group], key=lambda item: (item[0], item[1]))
        body = [f"# {group}", ""]
        group_schemas: set[str] = set()
        for path, method, op in endpoints:
            lines, refs = render_endpoint(path, method, op)
            body.extend(lines)
            group_schemas.update(refs)

        body.append("## Schemas")
        body.append("")
        seen: set[str] = set()
        for name in sorted(group_schemas):
            fields = schema_fields(name, schemas, seen)
            body.append(f"### {name}")
            body.extend(fields or ["- (empty)"])
            body.append("")
        (refs_dir / f"{group}.md").write_text("\n".join(body).rstrip() + "\n", encoding="utf-8")
        index_lines.append(f"- `references/{group}.md` — {len(endpoints)} 个接口")

    skill_md = f"""---
name: flink-platform-api
description: 调用 flink-platform 后端 REST API 时使用。包含统一响应结构、鉴权请求头、通用调用约定，以及按业务域拆分的接口清单 references。
---

# flink-platform API

- 本地 base URL: `http://localhost:9104`
- 鉴权请求头: `X-Token`（登录接口返回的会话 token）
- 业务接口需带 `X-Workspace-Id` 请求头（标注 `@WorkspaceOptional` 的接口除外）
- 统一响应结构 `ResultInfo<T>`: `code` (int), `desc` (string), `data` (T)
  - `code == 0` 表示成功，非 0 表示业务错误，错误信息在 `desc`
- 时间/参数模板等业务约定可参考项目文档与代码

## 接口清单

{chr(10).join(index_lines)}
"""
    (skill_dir / "SKILL.md").write_text(skill_md, encoding="utf-8")

    print(f"Wrote {spec_path} ({len(spec.get('paths', {}))} paths)")
    print(f"Wrote {skill_dir / 'SKILL.md'} + {len(groups)} reference files")


if __name__ == "__main__":
    main()
