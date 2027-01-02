from __future__ import annotations

import json
from collections.abc import Callable
from dataclasses import dataclass
from typing import Any

from . import _state
from ._callbacks import CallbackRegistry
from .errors import ActionFailed

MAX_BUTTONS = 3
_UNSET: Any = object()

_registry = CallbackRegistry()


@dataclass(frozen=True)
class NotificationButton:
    label: str
    callback: Callable[[], Any]
    id: str | None = None


class NotificationHandle:
    def __init__(self, notif_id: int) -> None:
        self.id = int(notif_id)

    async def edit(
        self,
        *,
        title: str | None = _UNSET,
        body: str | None = _UNSET,
        sub_text: str | None = _UNSET,
        big_text: str | None = _UNSET,
        progress: tuple[int, int, bool] | None = _UNSET,
        ongoing: bool = _UNSET,
        auto_cancel: bool = _UNSET,
        silent: bool = _UNSET,
        buttons: list[NotificationButton | tuple[str, Callable[[], Any]]] | None = _UNSET,
        on_tap: Callable[[], Any] | None = _UNSET,
        on_dismiss: Callable[[], Any] | None = _UNSET,
    ) -> NotificationHandle:
        prev = _registry.copy(str(self.id))
        prev_spec = prev.get("spec", {})
        return await show_notification(
            title=prev_spec.get("title", "") if title is _UNSET else (title or ""),
            body=prev_spec.get("body", "") if body is _UNSET else (body or ""),
            sub_text=prev_spec.get("sub_text") if sub_text is _UNSET else sub_text,
            big_text=prev_spec.get("big_text") if big_text is _UNSET else big_text,
            progress=prev_spec.get("progress") if progress is _UNSET else progress,
            ongoing=prev_spec.get("ongoing", False) if ongoing is _UNSET else ongoing,
            auto_cancel=prev_spec.get("auto_cancel", True) if auto_cancel is _UNSET else auto_cancel,
            silent=prev_spec.get("silent", True) if silent is _UNSET else silent,
            buttons=prev.get("raw_buttons") if buttons is _UNSET else buttons,
            on_tap=prev.get("on_tap") if on_tap is _UNSET else on_tap,
            on_dismiss=prev.get("on_dismiss") if on_dismiss is _UNSET else on_dismiss,
            notif_id=self.id,
        )

    async def cancel(self) -> bool:
        clear_callbacks(self.id)
        return bool(await _state.invoke("cancelNotification", self.id, action="cancel_notification"))

    def __str__(self) -> str:
        return str(self.id)


def _explicit_notif_id(existing: NotificationHandle | int | None) -> int | None:
    if isinstance(existing, NotificationHandle):
        return existing.id
    if isinstance(existing, int) and not isinstance(existing, bool) and existing > 0:
        return existing
    return None


def clear_callbacks(notif_id: int | None = None) -> None:
    _registry.clear(None if notif_id is None else str(notif_id))


def clear_module_callbacks(module_id: str) -> None:
    _registry.clear_by_field("module_id", module_id)


def _parse_buttons(
    buttons: list[NotificationButton | tuple[str, Callable[[], Any]]] | None,
) -> tuple[list[dict[str, str]], dict[str, Callable[[], Any]]]:
    btn_specs: list[dict[str, str]] = []
    btn_map: dict[str, Callable[[], Any]] = {}
    if not buttons:
        return btn_specs, btn_map
    for idx, raw_btn in enumerate(buttons[:MAX_BUTTONS]):
        if isinstance(raw_btn, NotificationButton):
            label = str(raw_btn.label)
            cb = raw_btn.callback
            action_id = raw_btn.id or f"btn_{idx}"
        elif isinstance(raw_btn, tuple) and len(raw_btn) == 2:
            label = str(raw_btn[0])
            cb = raw_btn[1]
            action_id = f"btn_{idx}"
        else:
            raise ActionFailed(action="show_notification", reason="invalid_button")
        if not callable(cb):
            raise ActionFailed(action="show_notification", reason="button_callback_not_callable")
        btn_specs.append({"id": action_id, "label": label})
        btn_map[action_id] = cb
    return btn_specs, btn_map


async def show_notification(
    title: str,
    body: str = "",
    *,
    sub_text: str | None = None,
    big_text: str | None = None,
    progress: tuple[int, int, bool] | None = None,
    ongoing: bool = False,
    auto_cancel: bool = True,
    silent: bool = True,
    buttons: list[NotificationButton | tuple[str, Callable[[], Any]]] | None = None,
    on_tap: Callable[[], Any] | None = None,
    on_dismiss: Callable[[], Any] | None = None,
    notif_id: NotificationHandle | int | None = None,
) -> NotificationHandle:
    """Show or update a customizable notification with RAM-only Python callbacks."""
    explicit_id = _explicit_notif_id(notif_id)
    scope = _state.get_scope()
    btn_specs, btn_map = _parse_buttons(buttons)

    spec: dict[str, Any] = {
        "title": str(title),
        "body": str(body),
        "sub_text": str(sub_text) if sub_text is not None else None,
        "big_text": str(big_text) if big_text is not None else None,
        "ongoing": bool(ongoing),
        "auto_cancel": bool(auto_cancel),
        "silent": bool(silent),
        "has_tap": callable(on_tap),
        "has_dismiss": callable(on_dismiss),
    }
    if explicit_id is not None:
        spec["id"] = explicit_id
    if btn_specs:
        spec["buttons"] = btn_specs
    if progress is not None:
        current, maximum, indeterminate = progress
        spec["progress"] = {
            "current": int(current),
            "max": int(maximum),
            "indeterminate": bool(indeterminate),
        }

    cb_entry: dict[str, Any] = {
        "module_id": scope.module_id,
        "expected_package": scope.expected_package,
        "buttons": btn_map,
        "raw_buttons": list(buttons) if buttons else None,
        "on_tap": on_tap if callable(on_tap) else None,
        "on_dismiss": on_dismiss if callable(on_dismiss) else None,
        "spec": {
            "title": str(title),
            "body": str(body),
            "sub_text": sub_text,
            "big_text": big_text,
            "progress": progress,
            "ongoing": bool(ongoing),
            "auto_cancel": bool(auto_cancel),
            "silent": bool(silent),
        },
    }
    prev_entry = _registry.replace(str(explicit_id), cb_entry) if explicit_id is not None else None

    try:
        posted = await _state.invoke(
            "showNotification",
            scope.module_id,
            json.dumps(spec, ensure_ascii=False),
            action="show_notification",
        )
    except Exception:
        if explicit_id is not None:
            _registry.restore(str(explicit_id), prev_entry)
        raise

    if isinstance(posted, bool) or not isinstance(posted, int) or posted <= 0:
        if explicit_id is not None:
            _registry.restore(str(explicit_id), prev_entry)
        raise ActionFailed(action="show_notification", reason="notification_failed")
    _registry.replace(str(posted), cb_entry)
    return NotificationHandle(posted)


async def dispatch_callback(notif_id: int, event_kind: str, action_id: str = "") -> str:
    """Invoked by Kotlin SessionActionReceiver on the asyncio RPC loop."""
    from . import dispatcher

    entry = _registry.get(str(notif_id))
    if entry is None:
        return json.dumps({"ok": False, "code": "missing_callback"})

    if event_kind == "dismiss":
        cb = entry.get("on_dismiss")
        clear_callbacks(notif_id)
    elif event_kind == "tap":
        cb = entry.get("on_tap")
    elif event_kind == "button":
        cb = entry.get("buttons", {}).get(action_id)
    else:
        return json.dumps({"ok": False, "code": "invalid_event"})

    if not callable(cb):
        return json.dumps({"ok": True, "called": False})

    scope = _state.CallScope(
        owner_id=f"notif:{notif_id}",
        module_id=entry.get("module_id"),
        cmd=f"notif:{event_kind}",
        expected_package=entry.get("expected_package"),
    )
    try:
        with _state.use_scope(scope, clear_refs=True):
            await dispatcher._invoke_callable(cb)
        return json.dumps({"ok": True, "called": True})
    except Exception as exc:  # noqa: BLE001 — return callback errors as JSON payload
        return _state.format_error_json(exc)


# --- Manual self-tests (Settings → Developer → Tester) ---
from . import testing as _testing  # noqa: E402


@_testing.register(
    "notif.sample",
    group="Notifications",
    title="Show test notification",
    args={
        "title": {"type": "str", "default": "Rei Test"},
        "body": {"type": "str", "default": "Notification self-test"},
        "ongoing": {"type": "bool", "default": False},
        "with_button": {"type": "bool", "default": True},
    },
)
async def _test_notification_sample(title: str, body: str, ongoing: bool, with_button: bool) -> dict[str, Any]:
    buttons = [NotificationButton("Ping", lambda: None)] if with_button else None
    handle = await show_notification(
        title=title,
        body=body,
        ongoing=ongoing,
        auto_cancel=not ongoing,
        buttons=buttons,
    )
    return {"notif_id": handle.id, "ongoing": ongoing, "with_button": with_button}
