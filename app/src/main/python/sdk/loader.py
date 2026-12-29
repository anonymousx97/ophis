from __future__ import annotations

import ast
import importlib.util
import json
import re
import sys
import threading
import traceback
from pathlib import Path
from types import ModuleType
from typing import Any

from . import _state, dispatcher, notifications
from .context import Context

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
    "ALLOW_MULTIPLE",
)

ALLOWED_ADAPTER_HOOKS = frozenset(
    {
        "extract_context",
        "before_insert",
        "before_send",
        "click_send",
        "confirm_send",
    }
)

_ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
_PKG_RE = re.compile(r"^[A-Za-z0-9_]+(\.[A-Za-z0-9_]+)+$")
_CMD_RE = re.compile(r"^[A-Za-z0-9_-]{1,48}$")
_ENV_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_.-]{0,63}$")
_MAX_FILE_BYTES = 2 * 1024 * 1024
_MAX_TRACE_CHARS = 2000

_lock = threading.RLock()
_errors: dict[str, str] = {}
_toasted_adapter_errors: set[tuple[str, str]] = set()
_adapter_cache: dict[str, tuple[int, int, ModuleType, type[Context] | None]] = {}
_task_cache: dict[str, tuple[int, int, ModuleType]] = {}
_task_paths: dict[str, Path] = {}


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
        "allow_multiple": bool(raw.get("ALLOW_MULTIPLE", False)),
        "file": path.name,
        "path": str(path),
    }


def read_meta_json(file_path: str) -> str:
    try:
        return json.dumps({"ok": True, "data": read_meta(file_path)}, ensure_ascii=False)
    except Exception as exc:
        return json.dumps({"ok": False, "error": str(exc)}, ensure_ascii=False)


def _exec_file(path: Path, module_name: str) -> ModuleType:
    spec = importlib.util.spec_from_file_location(module_name, str(path))
    if spec is None or spec.loader is None:
        raise ImportError(f"Could not create loader spec for {path}")
    module = importlib.util.module_from_spec(spec)
    # Required in Python 3.13 so @dataclass with `from __future__ import annotations`
    # can resolve `sys.modules[cls.__module__].__dict__` during module execution.
    sys.modules[module_name] = module
    try:
        spec.loader.exec_module(module)
    except BaseException:
        sys.modules.pop(module_name, None)
        raise
    return module


def _iter_py_files(directory: Path) -> list[Path]:
    if not directory.is_dir():
        return []
    return sorted(
        p
        for p in directory.iterdir()
        if p.is_file() and p.suffix.lower() == ".py" and not p.name.startswith(("_", "."))
    )


def _record_error(key: str, trace: str) -> None:
    _errors[key] = trace[-_MAX_TRACE_CHARS:]


def _toast_adapter_error_once(package_name: str, func_name: str, exc: Exception) -> None:
    key = (package_name, type(exc).__name__)
    if key in _toasted_adapter_errors:
        return
    _toasted_adapter_errors.add(key)
    try:
        _state.get_bridge().toast(f"Adapter error ({func_name}): {type(exc).__name__}")
    except Exception:
        pass


def _discover_context_class(module: ModuleType) -> type[Context] | None:
    explicit = getattr(module, "CONTEXT_CLASS", None)
    if isinstance(explicit, type) and issubclass(explicit, Context) and explicit is not Context:
        return explicit
    for obj in vars(module).values():
        if (
            isinstance(obj, type)
            and obj is not Context
            and issubclass(obj, Context)
            and obj.__module__ == module.__name__
        ):
            return obj
    return None


def reload_scope(scope: str, global_prefix: str = ".") -> str:
    """Reload only one tab scope: `plugins`, `builtins`, `adapters`, `tasks`, or `all`."""
    norm = str(scope or "all").strip().lower()
    if norm == "all":
        return reload_all(global_prefix)
    root = Path(_state.get_root_dir())

    with _lock:
        if norm == "adapters":
            _adapter_cache.clear()
            _toasted_adapter_errors.clear()
            _errors.pop("adapter", None)
            adapters_out = [p.stem for p in _iter_py_files(root / "adapters") if _PKG_RE.match(p.stem)]
            return json.dumps(
                {"ok": True, "scope": norm, "adapters": adapters_out, "errors": dict(_errors)}, ensure_ascii=False
            )

        if norm == "tasks":
            _task_cache.clear()
            _task_paths.clear()
            for k in [k for k in _errors if k.startswith("task:")]:
                _errors.pop(k, None)
            tasks_out: list[dict[str, Any]] = []
            for path in _iter_py_files(root / "tasks"):
                err_key = f"task:{path.stem}"
                try:
                    meta = read_meta(path)
                except Exception:
                    _record_error(err_key, traceback.format_exc())
                    continue
                _task_paths[meta["id"]] = path
                tasks_out.append(meta)
            return json.dumps(
                {"ok": True, "scope": norm, "tasks": tasks_out, "errors": dict(_errors)}, ensure_ascii=False
            )

        if norm in ("plugins", "builtins"):
            is_builtin = norm == "builtins"
            folder = root / ("builtins" if is_builtin else "plugins")
            kind = "builtin" if is_builtin else "plugin"
            # Remove only commands/events registered by this bucket.
            stale_ids = {
                entry.module_id for entry in list(dispatcher._commands.values()) if entry.is_builtin == is_builtin
            }
            for mid in stale_ids:
                dispatcher.clear_module(mid)
            for k in [k for k in _errors if k.startswith(f"{kind}:")]:
                _errors.pop(k, None)
            out_list: list[dict[str, Any]] = []
            for path in _iter_py_files(folder):
                err_key = f"{kind}:{path.stem}"
                try:
                    meta = read_meta(path)
                except Exception:
                    _record_error(err_key, traceback.format_exc())
                    continue
                meta["is_builtin"] = is_builtin
                meta["loaded"] = False
                if not meta["enabled"]:
                    out_list.append(meta)
                    continue
                try:
                    with dispatcher.registration_scope(meta["id"], is_builtin):
                        _exec_file(path, f"_lt_{kind}_{meta['id'].replace('-', '_').replace('.', '_')}")
                    meta["loaded"] = True
                except Exception:
                    dispatcher.clear_module(meta["id"])
                    _record_error(err_key, traceback.format_exc())
                out_list.append(meta)
            index = dispatcher.build_index(global_prefix)
            key_name = "builtins" if is_builtin else "plugins"
            return json.dumps(
                {
                    "ok": True,
                    "scope": norm,
                    key_name: out_list,
                    "triggers": index["triggers"],
                    "events": index["events"],
                    "errors": dict(_errors),
                },
                ensure_ascii=False,
            )

    return reload_all(global_prefix)


def reload_all(global_prefix: str = ".") -> str:
    root = Path(_state.get_root_dir())
    builtins_out: list[dict[str, Any]] = []
    plugins_out: list[dict[str, Any]] = []
    adapters_out: list[str] = []
    tasks_out: list[dict[str, Any]] = []

    with _lock:
        _errors.clear()
        _toasted_adapter_errors.clear()
        _adapter_cache.clear()
        _task_cache.clear()
        _task_paths.clear()
        notifications.clear_callbacks()
        dispatcher.clear_all()

        for kind, folder, is_builtin, bucket in (
            ("builtin", root / "builtins", True, builtins_out),
            ("plugin", root / "plugins", False, plugins_out),
        ):
            for path in _iter_py_files(folder):
                err_key = f"{kind}:{path.stem}"
                try:
                    meta = read_meta(path)
                except Exception:
                    _record_error(err_key, traceback.format_exc())
                    continue
                meta["is_builtin"] = is_builtin
                meta["loaded"] = False
                if not meta["enabled"]:
                    bucket.append(meta)
                    continue
                try:
                    with dispatcher.registration_scope(meta["id"], is_builtin):
                        _exec_file(path, f"_lt_{kind}_{meta['id'].replace('-', '_').replace('.', '_')}")
                    meta["loaded"] = True
                except Exception:
                    dispatcher.clear_module(meta["id"])
                    _record_error(meta["id"], traceback.format_exc())
                bucket.append(meta)

        for path in _iter_py_files(root / "adapters"):
            if _PKG_RE.match(path.stem):
                adapters_out.append(path.stem)

        for path in _iter_py_files(root / "tasks"):
            err_key = f"task:{path.stem}"
            try:
                meta = read_meta(path)
            except Exception:
                _record_error(err_key, traceback.format_exc())
                continue
            _task_paths[meta["id"]] = path
            tasks_out.append(meta)

        index = dispatcher.build_index(global_prefix)
        return json.dumps(
            {
                "ok": True,
                "builtins": builtins_out,
                "plugins": plugins_out,
                "adapters": adapters_out,
                "tasks": tasks_out,
                "triggers": index["triggers"],
                "events": index["events"],
                "errors": dict(_errors),
            },
            ensure_ascii=False,
        )


def get_error_trace(module_id: str) -> str | None:
    with _lock:
        return _errors.get(module_id)


def _load_adapter_entry(package_name: str) -> tuple[ModuleType, type[Context] | None] | None:
    if not _PKG_RE.match(package_name):
        return None
    adapter_file = Path(_state.get_root_dir()) / "adapters" / f"{package_name}.py"
    if not adapter_file.is_file():
        return None
    stat = adapter_file.stat()
    key = (stat.st_mtime_ns, stat.st_size)
    with _lock:
        cached = _adapter_cache.get(package_name)
        if cached is not None and cached[0] == key[0] and cached[1] == key[1]:
            return cached[2], cached[3]
        module = _exec_file(adapter_file, f"_lt_adapter_{package_name.replace('.', '_')}")
        ctx_cls = _discover_context_class(module)
        _adapter_cache[package_name] = (key[0], key[1], module, ctx_cls)
        return module, ctx_cls


def get_context_class(package_name: str) -> type[Context]:
    """Return the adapter's Context subclass for `package_name`, or base Context on miss/error."""
    if not package_name or not _PKG_RE.match(package_name):
        return Context
    try:
        loaded = _load_adapter_entry(package_name)
    except Exception as exc:
        _record_error(f"adapter:{package_name}", traceback.format_exc())
        _toast_adapter_error_once(package_name, "load_context", exc)
        return Context
    if loaded is None or loaded[1] is None:
        return Context
    return loaded[1]


def call_adapter(package_name: str, func_name: str, *args: Any) -> str | None:
    if func_name not in ALLOWED_ADAPTER_HOOKS:
        return None
    try:
        loaded = _load_adapter_entry(package_name)
    except Exception as exc:
        _record_error(f"adapter:{package_name}", traceback.format_exc())
        _toast_adapter_error_once(package_name, func_name, exc)
        return None
    if loaded is None:
        return None
    adapter_mod, ctx_cls = loaded
    fn = getattr(ctx_cls, func_name, None) if ctx_cls is not None else None
    if not callable(fn):
        fn = getattr(adapter_mod, func_name, None)
    if not callable(fn):
        return None

    parent_scope = _state.get_scope()
    scope = _state.CallScope(
        owner_id=f"adapter:{package_name}:{func_name}",
        module_id=parent_scope.module_id,
        session_id=parent_scope.session_id,
        cmd=func_name,
        expected_package=package_name,
        adapter_mode=True,
        read_only=(func_name in ("extract_context", "before_send", "confirm_send")),
    )
    try:
        with _state.use_scope(scope, clear_refs=True):
            result = fn(*args)
        if result is None:
            return None
        if isinstance(result, str):
            return result
        return json.dumps(result, ensure_ascii=False)
    except Exception as exc:
        _record_error(f"adapter:{package_name}", traceback.format_exc())
        _toast_adapter_error_once(package_name, func_name, exc)
        return None


def _resolve_task_path(task_id: str) -> Path | None:
    if not _is_valid_id(task_id):
        return None
    with _lock:
        mapped = _task_paths.get(task_id)
        if mapped is not None and mapped.is_file():
            return mapped
    tasks_dir = Path(_state.get_root_dir()) / "tasks"
    direct = tasks_dir / f"{task_id}.py"
    if direct.is_file():
        return direct
    for path in _iter_py_files(tasks_dir):
        try:
            meta = read_meta(path)
            if meta["id"] == task_id:
                with _lock:
                    _task_paths[task_id] = path
                return path
        except Exception:
            continue
    return None


def _load_task(task_id: str) -> ModuleType | None:
    path = _resolve_task_path(task_id)
    if path is None:
        return None
    stat = path.stat()
    key = (stat.st_mtime_ns, stat.st_size)
    with _lock:
        cached = _task_cache.get(task_id)
        if cached is not None and cached[0] == key[0] and cached[1] == key[1]:
            return cached[2]
        module = _exec_file(path, f"_lt_task_{task_id.replace('-', '_').replace('.', '_')}")
        _task_cache[task_id] = (key[0], key[1], module)
        return module


def run_task(job_id: str, task_id: str, args_json: str = "[]", kwargs_json: str = "{}") -> str:
    """Invoke `tasks/<task>.main(*args, **kwargs)` inside an isolated job CallScope."""
    try:
        module = _load_task(task_id)
    except Exception as exc:
        trace = traceback.format_exc()
        _record_error(f"task:{task_id}", trace)
        return json.dumps(
            {"ok": False, "code": "load_error", "error": f"{type(exc).__name__}: {exc}"}, ensure_ascii=False
        )
    if module is None:
        return json.dumps({"ok": False, "code": "missing_task", "error": f"Task not found: {task_id}"})
    fn = getattr(module, "main", None)
    if not callable(fn):
        return json.dumps({"ok": False, "code": "missing_main", "error": f"Task {task_id} has no main()"})

    try:
        args = json.loads(args_json) if args_json else []
        kwargs = json.loads(kwargs_json) if kwargs_json else {}
        if not isinstance(args, list) or not isinstance(kwargs, dict):
            raise ValueError("Task args must be list and kwargs must be dict")
    except Exception as exc:
        return json.dumps({"ok": False, "code": "invalid_args", "error": str(exc)})

    scope = _state.CallScope(
        owner_id=f"job:{job_id}",
        module_id=task_id,
        cmd=f"task:{task_id}",
    )
    try:
        with _state.use_scope(scope, clear_refs=True):
            dispatcher._invoke_handler(lambda _: fn(*args, **kwargs), None)
        return json.dumps({"ok": True})
    except Exception as exc:
        trace = traceback.format_exc()
        _record_error(f"task:{task_id}", trace)
        return _state.format_error_json(exc, trace=trace, max_trace_chars=_MAX_TRACE_CHARS)
