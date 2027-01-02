"""Manual-only self-registering test harness for SDK modules, plugins, and adapters.

Modules decorate small test functions with ``@sdk.testing.register(...)`` (typically at the
bottom of the module). Registered tests NEVER run on import, boot, or reload — they execute
only when manually triggered from Settings → Developer → Tester UI.
"""

from __future__ import annotations

import inspect
import json
import threading
from collections.abc import Callable
from dataclasses import dataclass, field
from typing import Any

from . import _state

_VALID_ARG_TYPES = {"bool", "int", "str", "choice"}
_lock = threading.RLock()
_tests: dict[str, RegisteredTest] = {}


@dataclass(frozen=True)
class RegisteredTest:
    id: str
    group: str
    title: str
    args: dict[str, dict[str, Any]] = field(default_factory=dict)
    fn: Callable[..., Any] = field(repr=False, compare=False, default=lambda: None)

    def to_meta(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "source": "python",
            "group": self.group,
            "title": self.title,
            "args": self.args,
        }


def _normalize_args_schema(raw: dict[str, dict[str, Any]] | None) -> dict[str, dict[str, Any]]:
    if not raw:
        return {}
    out: dict[str, dict[str, Any]] = {}
    for name, spec in raw.items():
        if not isinstance(name, str) or not name.strip() or not isinstance(spec, dict):
            continue
        arg_type = str(spec.get("type", "str")).strip().lower()
        if arg_type not in _VALID_ARG_TYPES:
            arg_type = "str"
        entry: dict[str, Any] = {
            "type": arg_type,
            "label": str(spec.get("label") or name),
            "default": spec.get("default"),
        }
        if arg_type == "choice":
            choices = [str(c) for c in spec.get("choices", ()) if c is not None]
            entry["choices"] = choices
            if entry["default"] is None and choices:
                entry["default"] = choices[0]
        out[name.strip()] = entry
    return out


def register(
    test_id: str,
    *,
    group: str = "General",
    title: str | None = None,
    args: dict[str, dict[str, Any]] | None = None,
) -> Callable[[Callable[..., Any]], Callable[..., Any]]:
    """Register a manual-only test callable without executing it."""
    clean_id = str(test_id).strip()
    if not clean_id:
        raise ValueError("test_id must be non-empty")
    schema = _normalize_args_schema(args)

    def decorator(fn: Callable[..., Any]) -> Callable[..., Any]:
        entry = RegisteredTest(
            id=clean_id,
            group=str(group or "General").strip() or "General",
            title=str(title or clean_id).strip() or clean_id,
            args=schema,
            fn=fn,
        )
        with _lock:
            _tests[clean_id] = entry
        return fn

    return decorator


def clear_tests() -> None:
    """Clear registered tests (used by unit tests)."""
    with _lock:
        _tests.clear()


def list_tests() -> list[dict[str, Any]]:
    with _lock:
        return [entry.to_meta() for entry in _tests.values()]


def list_tests_json() -> str:
    return json.dumps({"ok": True, "tests": list_tests()}, ensure_ascii=False)


def coerce_args(schema: dict[str, dict[str, Any]], raw_args: dict[str, Any] | None) -> dict[str, Any]:
    provided = raw_args if isinstance(raw_args, dict) else {}
    resolved: dict[str, Any] = {}
    for name, spec in schema.items():
        arg_type = spec["type"]
        val = provided.get(name, spec.get("default"))
        if arg_type == "bool":
            if isinstance(val, bool):
                resolved[name] = val
            elif isinstance(val, str):
                resolved[name] = val.strip().lower() in {"1", "true", "yes", "on"}
            else:
                resolved[name] = bool(val)
        elif arg_type == "int":
            try:
                resolved[name] = int(val) if val is not None and val != "" else 0
            except (TypeError, ValueError) as exc:
                raise ValueError(f"arg '{name}' must be an int") from exc
        elif arg_type == "choice":
            choices = spec.get("choices") or []
            text = str(val) if val is not None else ""
            if choices and text not in choices:
                raise ValueError(f"arg '{name}' must be one of {choices}")
            resolved[name] = text
        else:
            resolved[name] = "" if val is None else str(val)
    return resolved


async def run_test_json(test_id: str, args_json: str = "{}") -> str:
    clean_id = str(test_id).strip()
    with _lock:
        entry = _tests.get(clean_id)
    if entry is None:
        return json.dumps({"ok": False, "error": f"Unknown test: {clean_id}"}, ensure_ascii=False)

    try:
        parsed_raw = json.loads(args_json) if args_json else {}
        kwargs = coerce_args(entry.args, parsed_raw)
    except (json.JSONDecodeError, ValueError) as exc:
        return json.dumps({"ok": False, "error": str(exc)}, ensure_ascii=False)

    scope = _state.CallScope(
        owner_id=f"test:{clean_id}",
        module_id="sdk.testing",
        cmd=f"test:{clean_id}",
    )
    try:
        with _state.use_scope(scope, clear_refs=True):
            result = entry.fn(**kwargs)
            if inspect.isawaitable(result):
                result = await result
        return json.dumps({"ok": True, "id": clean_id, "result": result}, ensure_ascii=False, default=str)
    except Exception as exc:  # noqa: BLE001 — return test errors as JSON payload
        return json.dumps(
            {"ok": False, "id": clean_id, "error": f"{type(exc).__name__}: {exc}"},
            ensure_ascii=False,
        )
