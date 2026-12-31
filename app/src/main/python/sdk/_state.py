from __future__ import annotations

import json
import threading
import time
import traceback
from collections.abc import Iterator
from contextlib import contextmanager
from contextvars import ContextVar
from dataclasses import dataclass
from typing import Any

from .errors import ServicePaused, raise_for_error


@dataclass(frozen=True)
class CallScope:
    owner_id: str = "default"
    module_id: str | None = None
    session_id: str | None = None
    cmd: str = ""
    chat: Any = None
    expected_package: str | None = None
    adapter_mode: bool = False
    read_only: bool = False


_bridge: Any = None
_root_dir: str = ""
_current_scope: ContextVar[CallScope] = ContextVar("rei_scope", default=CallScope())
_pause_event = threading.Event()
_pause_synced = False


def configure(bridge: Any, root_dir: str) -> None:
    global _bridge, _root_dir, _pause_synced
    _bridge = bridge
    _root_dir = root_dir
    _pause_event.clear()
    _pause_synced = False


def set_paused(paused: bool) -> None:
    global _pause_synced
    _pause_synced = True
    if paused:
        _pause_event.set()
    else:
        _pause_event.clear()


def is_paused() -> bool:
    if _pause_event.is_set():
        return True
    if _pause_synced:
        return False
    return bool(get_bridge().isPaused())


def wait_for_pause(timeout_s: float, slice_s: float = 0.1) -> bool:
    """Block for `timeout_s` or return True immediately when paused (0 Hz polling when synced)."""
    if timeout_s <= 0:
        return is_paused()
    if _pause_synced:
        return _pause_event.wait(timeout_s)
    remaining = timeout_s
    while remaining > 0:
        if is_paused():
            return True
        chunk = min(remaining, slice_s)
        time.sleep(chunk)
        remaining -= chunk
    return is_paused()


def get_bridge() -> Any:
    if _bridge is None:
        raise ServicePaused(action="bridge", reason="bridge_not_initialized")
    return _bridge


def get_root_dir() -> str:
    return _root_dir


def get_scope() -> CallScope:
    return _current_scope.get()


@contextmanager
def use_scope(scope: CallScope, *, clear_refs: bool = False) -> Iterator[CallScope]:
    token = _current_scope.set(scope)
    try:
        yield scope
    finally:
        _current_scope.reset(token)
        if clear_refs:
            try:
                get_bridge().clearRefs(scope.owner_id)
            except Exception:
                pass


def format_error_json(
    exc: BaseException,
    *,
    include_err_type: bool = False,
    trace: str | None = None,
    max_trace_chars: int = 16000,
) -> str:
    """Standard JSON error payload for dispatcher, loader, and notification callbacks."""
    full_trace = trace if trace is not None else traceback.format_exc()
    payload: dict[str, Any] = {
        "ok": False,
        "code": getattr(exc, "code", "runtime_error"),
        "error": f"{type(exc).__name__}: {exc}",
        "trace": full_trace[-max_trace_chars:],
    }
    if include_err_type:
        payload["err_type"] = type(exc).__name__
    return json.dumps(payload, ensure_ascii=False)


def call_raw(method_name: str, *args: Any, action: str = "") -> dict[str, Any]:
    bridge = get_bridge()
    raw = getattr(bridge, method_name)(*args)
    if raw is None:
        return {"ok": False, "code": "action_failed", "reason": "empty_response"}
    if isinstance(raw, dict):
        return raw
    return json.loads(raw)


def invoke(
    method_name: str,
    *args: Any,
    action: str = "",
    check_paused: bool = False,
) -> Any:
    """Single bridge invocation path: checks pause when requested and always raises SdkError."""
    bridge = get_bridge()
    scope = get_scope()
    act = action or method_name
    if check_paused and is_paused():
        raise ServicePaused(action=act, cmd=scope.cmd, chat=scope.chat)
    payload = call_raw(method_name, *args, action=act)
    if payload.get("ok"):
        return payload.get("data")
    raise_for_error(
        code=str(payload.get("code") or "action_failed"),
        action=act,
        cmd=scope.cmd,
        chat=scope.chat,
        reason=str(payload.get("reason") or payload.get("code") or "failed"),
    )
    return None
