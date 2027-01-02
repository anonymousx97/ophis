"""Safe AST-based metadata parser for plugins, built-ins, adapters, and tasks."""

from __future__ import annotations

import ast
import json
import re
from pathlib import Path
from typing import Any

CONFIG_KEYS = (
    "ID",
    "NAME",
    "VERSION",
    "AUTHOR",
    "DESCRIPTION",
    "ENABLED",
    "APPS",
    "TRIGGERS",
    "COMMANDS",
    "REQS",
    "ENV",
    "SCHEDULE",
    "EVENTS",
    "ON_LAUNCH",
    "ON_LEAVE",
    "SHARE_MIME",
    "ALLOW_MULTIPLE",
    "REQUIRE_CHARGING",
    "REQUIRE_WIFI",
    "MIN_BATTERY",
    "QUIET_HOURS",
)

_ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
_PKG_RE = re.compile(r"^[A-Za-z0-9_]+(\.[A-Za-z0-9_]+)+$")
_CMD_RE = re.compile(r"^[A-Za-z0-9_-]{1,48}$")
_ENV_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_.-]{0,63}$")
_MAX_FILE_BYTES = 2 * 1024 * 1024


def _is_valid_id(value: str) -> bool:
    return bool(_ID_RE.match(value)) and ".." not in value


def _is_valid_prefix(value: str) -> bool:
    return 1 <= len(value) <= 32 and not any(ch.isalnum() or ch.isspace() for ch in value)


def _clean_str_list(raw: Any, predicate: Any = None, limit: int = 50) -> list[str]:
    if not isinstance(raw, (list, tuple)):
        return []
    out: list[str] = []
    for item in raw:
        if not isinstance(item, str):
            continue
        text = item.strip()
        if not text:
            continue
        if predicate is not None and not predicate(text):
            continue
        if text not in out:
            out.append(text)
        if len(out) >= limit:
            break
    return out


def read_meta(file_path: str | Path) -> dict[str, Any]:
    """Read top-level uppercase config globals via ast.literal_eval without executing code."""
    path = Path(file_path)
    if not path.is_file() or path.suffix.lower() != ".py":
        raise ValueError(f"Not a .py file: {path.name}")
    if path.stat().st_size > _MAX_FILE_BYTES:
        raise ValueError(f"File exceeds 2 MB limit: {path.name}")
    source_bytes = path.read_bytes()
    if b"\x00" in source_bytes:
        raise ValueError(f"Binary file rejected: {path.name}")
    source = source_bytes.decode("utf-8-sig")
    tree = ast.parse(source, filename=str(path))

    raw: dict[str, Any] = {}
    for node in tree.body:
        if isinstance(node, ast.Assign) and len(node.targets) == 1 and isinstance(node.targets[0], ast.Name):
            key = node.targets[0].id
        elif isinstance(node, ast.AnnAssign) and isinstance(node.target, ast.Name) and node.value is not None:
            key = node.target.id
        else:
            continue
        if key not in CONFIG_KEYS:
            continue
        try:
            raw[key] = ast.literal_eval(node.value)
        except Exception as exc:
            raise ValueError(f"Config global {key} must be a literal ({exc})") from exc

    mod_id = str(raw.get("ID") or path.stem).strip()
    if not _is_valid_id(mod_id):
        raise ValueError(f"Invalid ID: {mod_id!r}")

    return {
        "id": mod_id,
        "name": str(raw.get("NAME") or mod_id).strip()[:80],
        "version": str(raw.get("VERSION") or "1.0.0").strip()[:32],
        "author": str(raw.get("AUTHOR") or "").strip()[:80],
        "description": str(raw.get("DESCRIPTION") or "").strip()[:300],
        "enabled": bool(raw.get("ENABLED", True)),
        "apps": _clean_str_list(raw.get("APPS"), lambda p: len(p) <= 255 and bool(_PKG_RE.match(p)), limit=100),
        "triggers": _clean_str_list(raw.get("TRIGGERS"), _is_valid_prefix, limit=8),
        "commands": _clean_str_list(raw.get("COMMANDS"), lambda c: bool(_CMD_RE.match(c)), limit=50),
        "reqs": _clean_str_list(raw.get("REQS"), limit=50),
        "env": _clean_str_list(raw.get("ENV"), lambda k: bool(_ENV_RE.match(k)), limit=64),
        "schedule": raw.get("SCHEDULE") if isinstance(raw.get("SCHEDULE"), (str, dict)) else None,
        "events": _clean_str_list(raw.get("EVENTS"), limit=32),
        "on_launch": _clean_str_list(
            raw.get("ON_LAUNCH"), lambda p: len(p) <= 255 and bool(_PKG_RE.match(p)), limit=50
        ),
        "on_leave": _clean_str_list(raw.get("ON_LEAVE"), lambda p: len(p) <= 255 and bool(_PKG_RE.match(p)), limit=50),
        "share_mime": _clean_str_list(raw.get("SHARE_MIME"), lambda m: "/" in m and len(m) <= 80, limit=16),
        "allow_multiple": bool(raw.get("ALLOW_MULTIPLE", False)),
        "require_charging": bool(raw.get("REQUIRE_CHARGING", False)),
        "require_wifi": bool(raw.get("REQUIRE_WIFI", False)),
        "min_battery": _parse_min_battery(raw.get("MIN_BATTERY")),
        "quiet_hours": _parse_quiet_hours(raw.get("QUIET_HOURS")),
        "file": path.name,
        "path": str(path),
    }


_QUIET_HOURS_RE = re.compile(r"^([01]\d|2[0-3]):[0-5]\d-([01]\d|2[0-3]):[0-5]\d$")


def _parse_min_battery(raw: Any) -> int | None:
    if isinstance(raw, bool) or not isinstance(raw, (int, float)):
        return None
    val = int(raw)
    return val if 1 <= val <= 100 else None


def _parse_quiet_hours(raw: Any) -> str | None:
    if not isinstance(raw, str):
        return None
    text = raw.strip()
    return text if _QUIET_HOURS_RE.match(text) else None


def read_meta_json(file_path: str) -> str:
    try:
        return json.dumps({"ok": True, "data": read_meta(file_path)}, ensure_ascii=False)
    except (OSError, UnicodeDecodeError, SyntaxError, ValueError) as exc:
        return json.dumps({"ok": False, "error": str(exc)}, ensure_ascii=False)
