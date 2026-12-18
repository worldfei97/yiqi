#!/usr/bin/env python3
"""Small dependency-free YAML subset parser and validator for .github configuration.

It intentionally validates only the YAML subset used by this repository's workflows,
issue templates and dependabot config, while still catching common syntax errors
(tabs, inconsistent indentation, duplicate keys, unclosed quotes) and structural bugs.
If actionlint is installed (or ACTIONLINT points to it), workflows are also linted.
"""
from __future__ import annotations

import argparse
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

WORKFLOW_TRIGGERS = {"push", "pull_request", "workflow_dispatch", "workflow_call", "schedule", "release"}
ISSUE_TYPES = {"markdown", "textarea", "input", "dropdown", "checkboxes"}
ALLOWED_WRITE_JOBS_TRIGGERS = {"workflow_dispatch"}


class YamlError(Exception):
    def __init__(self, line: int, message: str):
        super().__init__(f"line {line}: {message}")
        self.line = line


def strip_comment(text: str) -> str:
    out = []
    quote = None
    i = 0
    while i < len(text):
        ch = text[i]
        if quote:
            out.append(ch)
            if ch == quote:
                if quote == "'" and i + 1 < len(text) and text[i + 1] == "'":
                    out.append("'")
                    i += 2
                    continue
                quote = None
        else:
            if ch in ("'", '"'):
                quote = ch
                out.append(ch)
            elif ch == "#" and (i == 0 or text[i - 1].isspace()):
                break
            else:
                out.append(ch)
        i += 1
    if quote:
        raise YamlError(-1, "unclosed quote")
    return "".join(out).rstrip()


def split_top_level(text: str, sep: str = ",") -> list[str]:
    parts, buf, depth, quote = [], [], 0, None
    for ch in text:
        if quote:
            buf.append(ch)
            if ch == quote:
                quote = None
            continue
        if ch in ("'", '"'):
            quote = ch
            buf.append(ch)
        elif ch in "[{":
            depth += 1
            buf.append(ch)
        elif ch in "]}":
            depth -= 1
            buf.append(ch)
        elif ch == sep and depth == 0:
            parts.append("".join(buf).strip())
            buf = []
        else:
            buf.append(ch)
    tail = "".join(buf).strip()
    if tail or text.strip():
        parts.append(tail)
    return parts


def parse_scalar(raw: str, line: int):
    text = strip_comment(raw).strip()
    if text == "":
        return None
    if text.startswith("[") and text.endswith("]"):
        inner = text[1:-1].strip()
        return [parse_scalar(p, line) for p in split_top_level(inner)] if inner else []
    if text.startswith("{") and text.endswith("}"):
        inner = text[1:-1].strip()
        result = {}
        if inner:
            for part in split_top_level(inner):
                if ":" not in part:
                    raise YamlError(line, f"invalid flow mapping entry: {part!r}")
                k, v = part.split(":", 1)
                result[str(parse_scalar(k, line))] = parse_scalar(v, line)
        return result
    if text.startswith('"'):
        if not text.endswith('"') or len(text) < 2:
            raise YamlError(line, "unclosed double-quoted string")
        return bytes(text[1:-1], "utf-8").decode("unicode_escape")
    if text.startswith("'"):
        if not text.endswith("'") or len(text) < 2:
            raise YamlError(line, "unclosed single-quoted string")
        return text[1:-1].replace("''", "'")
    if text in ("null", "~"):
        return None
    if text in ("true", "True"):
        return True
    if text in ("false", "False"):
        return False
    if re.fullmatch(r"-?\d+", text):
        return int(text)
    return text


def split_key_value(text: str, line: int):
    quote = None
    depth = 0
    for i, ch in enumerate(text):
        if quote:
            if ch == quote:
                quote = None
            continue
        if ch in ("'", '"'):
            quote = ch
        elif ch in "[{":
            depth += 1
        elif ch in "]}":
            depth -= 1
        elif ch == ":" and depth == 0:
            if i + 1 == len(text) or text[i + 1].isspace():
                key = text[:i].strip()
                if not key:
                    raise YamlError(line, "empty mapping key")
                if key.startswith(("'", '"')):
                    key = parse_scalar(key, line)
                return str(key), text[i + 1 :].strip()
    return None


class Parser:
    def __init__(self, text: str):
        self.raw_lines = text.splitlines()
        self.lines: list[tuple[int, int, str]] = []  # (lineNo, indent, content)
        for idx, raw in enumerate(self.raw_lines, start=1):
            if "\t" in raw[: len(raw) - len(raw.lstrip())]:
                raise YamlError(idx, "tab character used for indentation")
            stripped = raw.strip()
            if not stripped or stripped.startswith("#") or stripped == "---":
                continue
            indent = len(raw) - len(raw.lstrip(" "))
            self.lines.append((idx, indent, raw[indent:]))
        self.pos = 0

    def peek(self):
        return self.lines[self.pos] if self.pos < len(self.lines) else None

    def parse(self):
        if not self.lines:
            raise YamlError(1, "empty YAML document")
        first_indent = self.lines[0][1]
        if first_indent != 0:
            raise YamlError(self.lines[0][0], "document must start at indentation 0")
        value = self.parse_block(0)
        if self.pos < len(self.lines):
            ln, ind, content = self.lines[self.pos]
            raise YamlError(ln, f"unexpected content at indentation {ind}: {content!r}")
        return value

    def parse_block(self, indent: int):
        nxt = self.peek()
        if nxt is None:
            return None
        _, ind, content = nxt
        if ind < indent:
            return None
        if ind > indent:
            raise YamlError(nxt[0], f"unexpected indentation {ind}, expected {indent}")
        if content == "-" or content.startswith("- "):
            return self.parse_sequence(indent)
        return self.parse_mapping(indent)

    def parse_mapping(self, indent: int):
        result = {}
        while True:
            nxt = self.peek()
            if nxt is None:
                break
            ln, ind, content = nxt
            if ind < indent:
                break
            if ind > indent:
                raise YamlError(ln, f"unexpected indentation {ind}, expected {indent}")
            if content == "-" or content.startswith("- "):
                break
            kv = split_key_value(content, ln)
            if kv is None:
                raise YamlError(ln, f"expected 'key: value': {content!r}")
            key, rest = kv
            if key in result:
                raise YamlError(ln, f"duplicate key {key!r}")
            self.pos += 1
            if rest == "" or rest.startswith("#"):
                child = self.peek()
                if child is not None and child[1] > indent:
                    result[key] = self.parse_block(child[1])
                else:
                    result[key] = None
            elif rest in ("|", ">", "|-", ">-", "|+", ">+"):
                block_lines = []
                while self.pos < len(self.lines) and self.lines[self.pos][1] > indent:
                    block_lines.append(self.lines[self.pos][2])
                    self.pos += 1
                result[key] = "\n".join(block_lines)
            else:
                result[key] = parse_scalar(rest, ln)
        return result

    def parse_sequence(self, indent: int):
        result = []
        while True:
            nxt = self.peek()
            if nxt is None:
                break
            ln, ind, content = nxt
            if ind < indent:
                break
            if ind > indent:
                raise YamlError(ln, f"unexpected indentation {ind}, expected {indent}")
            if not (content == "-" or content.startswith("- ")):
                break
            rest = content[1:].lstrip(" ")
            self.pos += 1
            if rest == "" or rest.startswith("#"):
                child = self.peek()
                if child is not None and child[1] > indent:
                    result.append(self.parse_block(child[1]))
                else:
                    result.append(None)
                continue
            kv = split_key_value(rest, ln)
            if kv is not None and not rest.startswith(("[", "{", '"', "'")):
                # Inline mapping item: first key at the item line, following keys at indent+2.
                item_indent = indent + 2
                mapping = {}
                key, val = kv
                mapping[key] = self._value_after_key(val, ln, indent)
                while self.pos < len(self.lines):
                    nln, nind, ncontent = self.lines[self.pos]
                    if nind < item_indent:
                        break
                    if nind > item_indent:
                        raise YamlError(nln, f"unexpected indentation {nind}, expected {item_indent}")
                    if ncontent == "-" or ncontent.startswith("- "):
                        break
                    nkv = split_key_value(ncontent, nln)
                    if nkv is None:
                        raise YamlError(nln, f"expected 'key: value': {ncontent!r}")
                    nkey, nval = nkv
                    if nkey in mapping:
                        raise YamlError(nln, f"duplicate key {nkey!r}")
                    self.pos += 1
                    mapping[nkey] = self._value_after_key(nval, nln, item_indent)
                result.append(mapping)
            elif rest in ("|", ">", "|-", ">-"):
                block_lines = []
                while self.pos < len(self.lines) and self.lines[self.pos][1] > indent:
                    block_lines.append(self.lines[self.pos][2])
                    self.pos += 1
                result.append("\n".join(block_lines))
            else:
                result.append(parse_scalar(rest, ln))
        return result

    def _value_after_key(self, val: str, ln: int, parent_indent: int):
        if val == "" or val.startswith("#"):
            child = self.peek()
            if child is not None and child[1] > parent_indent:
                return self.parse_block(child[1])
            return None
        if val in ("|", ">", "|-", ">-"):
            block_lines = []
            while self.pos < len(self.lines) and self.lines[self.pos][1] > parent_indent:
                block_lines.append(self.lines[self.pos][2])
                self.pos += 1
            return "\n".join(block_lines)
        return parse_scalar(val, ln)


def load_yaml(path: Path):
    return Parser(path.read_text(encoding="utf-8")).parse()


def errors_for_workflow(path: Path, data) -> list[str]:
    errs = []
    if not isinstance(data, dict):
        return [f"{path.name}: workflow root must be a mapping"]
    for key in ("name", "on", "jobs"):
        if key not in data:
            errs.append(f"{path.name}: missing top-level '{key}'")
    if not isinstance(data.get("name"), str) or not data.get("name"):
        errs.append(f"{path.name}: 'name' must be a non-empty string")
    triggers = data.get("on")
    trigger_names = set()
    if isinstance(triggers, str):
        trigger_names = {triggers}
    elif isinstance(triggers, list):
        trigger_names = {str(t) for t in triggers}
    elif isinstance(triggers, dict):
        trigger_names = {str(k) for k in triggers}
    else:
        errs.append(f"{path.name}: 'on' must be a string, list or mapping")
    for t in sorted(trigger_names):
        if t not in WORKFLOW_TRIGGERS:
            errs.append(f"{path.name}: unsupported trigger '{t}'")
    if "pull_request_target" in trigger_names:
        errs.append(f"{path.name}: pull_request_target is forbidden")
    if not (trigger_names & {"push", "pull_request", "workflow_dispatch", "workflow_call", "schedule"}):
        errs.append(f"{path.name}: no usable trigger declared")

    perms = data.get("permissions")
    if perms is None:
        errs.append(f"{path.name}: missing top-level 'permissions' (least privilege required)")
        top_contents = None
    elif isinstance(perms, str):
        top_contents = perms
        if perms not in ("read-all", "none"):
            errs.append(f"{path.name}: top-level permissions string must be read-all or none, got {perms!r}")
    elif isinstance(perms, dict):
        top_contents = perms.get("contents")
        for k, v in perms.items():
            if v not in ("read", "none"):
                errs.append(f"{path.name}: top-level permission '{k}: {v}' must not grant write; move write permissions to a protected job")
    else:
        errs.append(f"{path.name}: 'permissions' must be a mapping or string")
        top_contents = None
    if top_contents == "write":
        errs.append(f"{path.name}: top-level contents: write is forbidden")

    jobs = data.get("jobs")
    if not isinstance(jobs, dict) or not jobs:
        errs.append(f"{path.name}: 'jobs' must be a non-empty mapping")
        return errs
    for job_id, job in jobs.items():
        if not isinstance(job, dict):
            errs.append(f"{path.name}: job '{job_id}' must be a mapping")
            continue
        if "runs-on" not in job:
            errs.append(f"{path.name}: job '{job_id}' missing runs-on")
        jperms = job.get("permissions")
        if isinstance(jperms, dict):
            for k, v in jperms.items():
                if v == "write":
                    if not trigger_names.issubset(ALLOWED_WRITE_JOBS_TRIGGERS):
                        errs.append(f"{path.name}: job '{job_id}' has write permission but workflow also triggers on {sorted(trigger_names - ALLOWED_WRITE_JOBS_TRIGGERS)}")
                    if top_contents not in ("read", "none"):
                        errs.append(f"{path.name}: job '{job_id}' write permission requires top-level read-only permissions")
        steps = job.get("steps")
        if steps is None:
            if "uses" not in job:
                errs.append(f"{path.name}: job '{job_id}' has neither steps nor uses")
            continue
        if not isinstance(steps, list) or not steps:
            errs.append(f"{path.name}: job '{job_id}' steps must be a non-empty list")
            continue
        for idx, step in enumerate(steps):
            if not isinstance(step, dict):
                errs.append(f"{path.name}: job '{job_id}' step {idx} must be a mapping")
                continue
            has_uses = "uses" in step
            has_run = "run" in step
            if has_uses == has_run:
                errs.append(f"{path.name}: job '{job_id}' step {idx} must have exactly one of uses/run")
            if has_uses:
                uses = str(step.get("uses") or "")
                if "@" not in uses:
                    errs.append(f"{path.name}: job '{job_id}' step {idx} uses is not pinned: {uses!r}")
                if uses.startswith("actions/checkout") and (step.get("with") or {}).get("persist-credentials") not in (False, "false"):
                    # Only a warning-level convention; keep allowed but require explicit false when with is present?
                    pass
            if has_run:
                run_text = str(step.get("run") or "")
                if re.search(r"\$\{\{\s*(inputs|github\.event\.inputs)\.", run_text):
                    errs.append(f"{path.name}: job '{job_id}' step {idx} interpolates inputs directly into run script; pass via env instead")
    return errs


def errors_for_issue_template(path: Path, data) -> list[str]:
    errs = []
    if not isinstance(data, dict):
        return [f"{path.name}: issue template root must be a mapping"]
    for key in ("name", "description", "body"):
        if key not in data:
            errs.append(f"{path.name}: missing '{key}'")
    if not isinstance(data.get("name"), str) or not data.get("name"):
        errs.append(f"{path.name}: name must be a non-empty string")
    if not isinstance(data.get("description"), str) or not data.get("description"):
        errs.append(f"{path.name}: description must be a non-empty string")
    body = data.get("body")
    if not isinstance(body, list) or not body:
        errs.append(f"{path.name}: body must be a non-empty list")
        return errs
    seen_ids = set()
    for idx, item in enumerate(body):
        if not isinstance(item, dict):
            errs.append(f"{path.name}: body[{idx}] must be a mapping")
            continue
        t = item.get("type")
        if t not in ISSUE_TYPES:
            errs.append(f"{path.name}: body[{idx}] invalid type {t!r}")
            continue
        attrs = item.get("attributes")
        if not isinstance(attrs, dict):
            errs.append(f"{path.name}: body[{idx}] missing attributes")
            continue
        if t != "markdown":
            if not isinstance(attrs.get("label"), str) or not attrs.get("label"):
                errs.append(f"{path.name}: body[{idx}] missing attributes.label")
        if t == "dropdown":
            opts = attrs.get("options")
            if not isinstance(opts, list) or not opts:
                errs.append(f"{path.name}: body[{idx}] dropdown requires non-empty options")
        if t == "checkboxes":
            opts = attrs.get("options")
            if not isinstance(opts, list) or not opts:
                errs.append(f"{path.name}: body[{idx}] checkboxes requires non-empty options")
            else:
                for oi, opt in enumerate(opts):
                    if not isinstance(opt, dict) or not opt.get("label"):
                        errs.append(f"{path.name}: body[{idx}] checkbox option {oi} missing label")
        if "id" in item:
            iid = item.get("id")
            if not isinstance(iid, str) or not re.fullmatch(r"[a-z0-9_-]+", iid):
                errs.append(f"{path.name}: body[{idx}] invalid id {iid!r}")
            elif iid in seen_ids:
                errs.append(f"{path.name}: duplicate id {iid!r}")
            else:
                seen_ids.add(iid)
    return errs


def errors_for_dependabot(path: Path, data) -> list[str]:
    errs = []
    if not isinstance(data, dict):
        return [f"{path.name}: root must be a mapping"]
    if data.get("version") != 2:
        errs.append(f"{path.name}: version must be 2")
    updates = data.get("updates")
    if not isinstance(updates, list) or not updates:
        return errs + [f"{path.name}: updates must be a non-empty list"]

    def scan_no_automerge(node, where):
        if isinstance(node, dict):
            for k, v in node.items():
                if "auto-merge" in str(k).lower() or "automerge" in str(k).lower() or "auto_merge" in str(k).lower():
                    errs.append(f"{path.name}: {where} must not configure auto-merge ({k})")
                scan_no_automerge(v, where)
        elif isinstance(node, list):
            for item in node:
                scan_no_automerge(item, where)

    scan_no_automerge(data, "root")
    ecosystems = {}
    for idx, upd in enumerate(updates):
        if not isinstance(upd, dict):
            errs.append(f"{path.name}: updates[{idx}] must be a mapping")
            continue
        eco = upd.get("package-ecosystem")
        if eco not in ("github-actions", "gradle"):
            errs.append(f"{path.name}: updates[{idx}] unexpected package-ecosystem {eco!r}")
        directory = upd.get("directory")
        if not isinstance(directory, str) or not directory:
            errs.append(f"{path.name}: updates[{idx}] missing directory")
            directory = ""
        sched = upd.get("schedule")
        if not isinstance(sched, dict) or sched.get("interval") != "weekly":
            errs.append(f"{path.name}: updates[{idx}] schedule.interval must be weekly")
        limit = upd.get("open-pull-requests-limit")
        if not isinstance(limit, int) or limit <= 0 or limit > 10:
            errs.append(f"{path.name}: updates[{idx}] open-pull-requests-limit must be 1..10")
        ecosystems.setdefault(eco, set()).add(directory)
    for required in ("github-actions", "gradle"):
        if required not in ecosystems:
            errs.append(f"{path.name}: missing update entry for {required}")
        elif "/" not in ecosystems[required]:
            errs.append(f"{path.name}: {required} entry must cover directory '/'")
    return errs


def find_actionlint() -> str | None:
    env = os.environ.get("ACTIONLINT")
    if env and Path(env).exists():
        return env
    return shutil.which("actionlint")


def validate(root: Path, run_actionlint: bool = True) -> tuple[int, list[str], list[str]]:
    errors: list[str] = []
    notes: list[str] = []
    checked = 0
    wf_dir = root / ".github" / "workflows"
    workflow_files = sorted(list(wf_dir.glob("*.yml")) + list(wf_dir.glob("*.yaml"))) if wf_dir.is_dir() else []
    if not workflow_files:
        errors.append("no workflow files found under .github/workflows")
    for wf in workflow_files:
        checked += 1
        try:
            data = load_yaml(wf)
            errors.extend(errors_for_workflow(wf, data))
            notes.append(f"[OK] parsed workflow {wf.name}")
        except YamlError as e:
            errors.append(f"{wf.name}: YAML syntax error: {e}")
    issue_dir = root / ".github" / "ISSUE_TEMPLATE"
    issue_files = sorted(list(issue_dir.glob("*.yml")) + list(issue_dir.glob("*.yaml"))) if issue_dir.is_dir() else []
    if len(issue_files) < 2:
        errors.append(".github/ISSUE_TEMPLATE must contain bug_report.yml and feature_request.yml")
    for f in issue_files:
        if f.name.lower() in ("config.yml", "config.yaml"):
            continue
        checked += 1
        try:
            data = load_yaml(f)
            errors.extend(errors_for_issue_template(f, data))
            notes.append(f"[OK] parsed issue template {f.name}")
        except YamlError as e:
            errors.append(f"{f.name}: YAML syntax error: {e}")
    dep = root / ".github" / "dependabot.yml"
    if not dep.exists():
        errors.append("missing .github/dependabot.yml")
    else:
        checked += 1
        try:
            data = load_yaml(dep)
            errors.extend(errors_for_dependabot(dep, data))
            notes.append("[OK] parsed dependabot.yml")
        except YamlError as e:
            errors.append(f"dependabot.yml: YAML syntax error: {e}")
    if run_actionlint:
        lint = find_actionlint()
        if lint and workflow_files:
            proc = subprocess.run([lint, *[str(p) for p in workflow_files]], capture_output=True, text=True)
            if proc.returncode != 0:
                errors.append(f"actionlint failed:\n{proc.stdout}\n{proc.stderr}".strip())
            else:
                notes.append("[OK] actionlint passed")
        else:
            notes.append("[SKIP] actionlint not installed; structural checks only")
    return checked, errors, notes


def self_test(root: Path) -> int:
    tmp = Path(tempfile.mkdtemp(prefix="yiqi-yamlcheck-"))
    try:
        wf_dir = tmp / ".github" / "workflows"
        issue_dir = tmp / ".github" / "ISSUE_TEMPLATE"
        wf_dir.mkdir(parents=True)
        issue_dir.mkdir(parents=True)
        good_wf = """name: CI
on:
  push:
    branches: [master]
  pull_request:
permissions:
  contents: read
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - name: Checkout
        uses: actions/checkout@v4
      - name: Say hi
        run: echo ok
"""
        (wf_dir / "ci.yml").write_text(good_wf, encoding="utf-8")
        good_bug = """name: Bug
description: Report a bug
body:
  - type: dropdown
    id: platform
    attributes:
      label: Platform
      options:
        - Windows
        - Android
    validations:
      required: true
  - type: markdown
    attributes:
      value: "no private data"
"""
        (issue_dir / "bug_report.yml").write_text(good_bug, encoding="utf-8")
        (issue_dir / "feature_request.yml").write_text(good_bug.replace("name: Bug", "name: Feature"), encoding="utf-8")
        good_dep = """version: 2
updates:
  - package-ecosystem: "github-actions"
    directory: "/"
    schedule:
      interval: "weekly"
    open-pull-requests-limit: 3
  - package-ecosystem: "gradle"
    directory: "/"
    schedule:
      interval: "weekly"
    open-pull-requests-limit: 5
"""
        (tmp / ".github" / "dependabot.yml").write_text(good_dep, encoding="utf-8")
        _, errs, _ = validate(tmp, run_actionlint=False)
        if errs:
            print("SELF-TEST valid fixture failed:", errs)
            return 1
        print("[PASS] yaml-check self-test: valid fixture accepted")

        negatives = [
            ("bad-indent", "ci.yml", good_wf.replace("  build:\n    runs-on: ubuntu-latest", "  build:\n   runs-on: ubuntu-latest"), "unexpected indentation"),
            ("pull-request-target", "ci.yml", good_wf.replace("  pull_request:", "  pull_request_target:"), "pull_request_target"),
            ("missing-permissions", "ci.yml", good_wf.replace("permissions:\n  contents: read\n", ""), "permissions"),
            ("input-injection", "ci.yml", good_wf.replace("run: echo ok", "run: echo ${{ inputs.tag }}"), "interpolates inputs"),
            ("top-write", "ci.yml", good_wf.replace("contents: read", "contents: write"), "must not grant write"),
            ("duplicate-key", "ci.yml", good_wf.replace("name: CI\n", "name: CI\nname: CI2\n"), "duplicate key"),
        ]
        for name, fname, content, expect in negatives:
            (wf_dir / fname).write_text(content, encoding="utf-8")
            _, errs, _ = validate(tmp, run_actionlint=False)
            joined = "\n".join(errs)
            if expect not in joined:
                print(f"SELF-TEST negative case {name} did not fail with {expect!r}: {joined}")
                return 1
            print(f"[PASS] yaml-check self-test: {name} rejected")
            (wf_dir / fname).write_text(good_wf, encoding="utf-8")

        # issue template negative
        (issue_dir / "bug_report.yml").write_text("name: Bug\ndescription: x\nbody:\n  - type: unknown\n    attributes: {}\n", encoding="utf-8")
        _, errs, _ = validate(tmp, run_actionlint=False)
        if "invalid type" not in "\n".join(errs):
            print("SELF-TEST issue template negative failed:", errs)
            return 1
        print("[PASS] yaml-check self-test: bad issue template rejected")
        (issue_dir / "bug_report.yml").write_text(good_bug, encoding="utf-8")

        # dependabot negative: auto-merge key and missing ecosystem
        (tmp / ".github" / "dependabot.yml").write_text("version: 2\nupdates:\n  - package-ecosystem: github-actions\n    directory: /\n    schedule:\n      interval: weekly\n    open-pull-requests-limit: 2\n    auto-merge: true\n", encoding="utf-8")
        _, errs, _ = validate(tmp, run_actionlint=False)
        joined = "\n".join(errs)
        if "auto-merge" not in joined or "gradle" not in joined:
            print("SELF-TEST dependabot negative failed:", errs)
            return 1
        print("[PASS] yaml-check self-test: bad dependabot config rejected")
        print("yaml-check SelfTest passed.")
        return 0
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=str(Path(__file__).resolve().parent.parent))
    ap.add_argument("--self-test", action="store_true")
    ap.add_argument("--no-actionlint", action="store_true")
    args = ap.parse_args()
    root = Path(args.root).resolve()
    if args.self_test:
        return self_test(root)
    checked, errors, notes = validate(root, run_actionlint=not args.no_actionlint)
    for n in notes:
        print(n)
    print(f"yaml-check: {checked} YAML file(s) checked")
    if errors:
        for e in errors:
            print(f"[FAIL] {e}", file=sys.stderr)
        print(f"yaml-check FAILED: {len(errors)} problem(s)")
        return 1
    print("yaml-check PASSED")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
