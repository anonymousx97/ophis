from __future__ import annotations

import json
import time
from collections.abc import Callable
from dataclasses import dataclass, field
from enum import IntEnum
from typing import Any

from . import _state
from .errors import ActionFailed, PermissionDenied, ServicePaused, WaitTimeout
from .types import Bounds

SLEEP_SLICE_MS = 25


class ACTIONS(IntEnum):
    FOCUS = 1
    CLEAR_FOCUS = 2
    SELECT = 4
    CLEAR_SELECTION = 8
    CLICK = 16
    LONG_CLICK = 32
    ACCESSIBILITY_FOCUS = 64
    CLEAR_ACCESSIBILITY_FOCUS = 128
    SCROLL_FORWARD = 4096
    SCROLL_BACKWARD = 8192
    COPY = 16384
    PASTE = 32768
    CUT = 65536
    SET_SELECTION = 131072
    EXPAND = 262144
    COLLAPSE = 524288
    DISMISS = 1048576
    SET_TEXT = 2097152


class GLOBAL(IntEnum):
    BACK = 1
    HOME = 2
    RECENTS = 3
    NOTIFICATIONS = 4
    QUICK_SETTINGS = 5
    POWER_DIALOG = 6
    TOGGLE_SPLIT_SCREEN = 7
    LOCK_SCREEN = 8
    TAKE_SCREENSHOT = 9
    DISMISS_NOTIFICATION_SHADE = 15


@dataclass
class Node:
    depth: int = 0
    ref: int | None = None
    parent: int | None = None
    id: str | None = None
    cls: str | None = None
    pkg: str | None = None
    text: str | None = None
    desc: str | None = None
    hint: str | None = None
    bounds: Bounds = field(default_factory=Bounds)
    actions: list[int] = field(default_factory=list)
    clickable: bool = False
    long_clickable: bool = False
    editable: bool = False
    scrollable: bool = False
    focusable: bool = False
    focused: bool = False
    checkable: bool = False
    checked: bool = False
    selected: bool = False
    password: bool = False
    enabled: bool = True
    visible: bool = True
    children: list[Node] = field(default_factory=list)

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> Node:
        raw_children = data.get("children") or []
        return cls(
            depth=int(data.get("depth", 0)),
            ref=data.get("ref"),
            parent=data.get("parent"),
            id=data.get("id"),
            cls=data.get("class"),
            pkg=data.get("pkg"),
            text=data.get("text"),
            desc=data.get("desc"),
            hint=data.get("hint"),
            bounds=Bounds.from_dict(data.get("bounds")) or Bounds(),
            actions=list(data.get("actions") or []),
            clickable=bool(data.get("clickable", False)),
            long_clickable=bool(data.get("longClickable", data.get("long_clickable", False))),
            editable=bool(data.get("editable", False)),
            scrollable=bool(data.get("scrollable", False)),
            focusable=bool(data.get("focusable", False)),
            focused=bool(data.get("focused", False)),
            checkable=bool(data.get("checkable", False)),
            checked=bool(data.get("checked", False)),
            selected=bool(data.get("selected", False)),
            password=bool(data.get("password", False)),
            enabled=bool(data.get("enabled", True)),
            visible=bool(data.get("visible", True)),
            children=[cls.from_dict(child) for child in raw_children],
        )

    def has_action(self, action_id: int) -> bool:
        return action_id in self.actions

    def click(self) -> bool:
        if self.ref is None:
            return False
        return node_action(self.ref, ACTIONS.CLICK)

    def scroll(self, direction: str = "forward") -> bool:
        if self.ref is None:
            return False
        action = ACTIONS.SCROLL_BACKWARD if direction in ("backward", "up", "prev") else ACTIONS.SCROLL_FORWARD
        return node_action(self.ref, action)

    def __str__(self) -> str:
        data = {k: v for k, v in self.__dict__.items() if v not in (None, False, [], {})}
        return json.dumps(data, indent=2, ensure_ascii=False, default=str)


@dataclass
class Snapshot:
    package: str | None = None
    truncated: bool = False
    count: int = 0
    nodes: list[Node] | None = None
    root: Node | None = None

    def __str__(self) -> str:
        info = {
            "package": self.package,
            "count": self.count,
            "truncated": self.truncated,
            "nodes": len(self.nodes) if self.nodes is not None else None,
            "has_root": self.root is not None,
        }
        return json.dumps(info, indent=2, ensure_ascii=False, default=str)


def parse_snapshot(data: dict[str, Any] | None) -> Snapshot | None:
    if not isinstance(data, dict):
        return None
    raw_nodes = data.get("nodes")
    raw_root = data.get("root")
    return Snapshot(
        package=data.get("package"),
        truncated=bool(data.get("truncated", False)),
        count=int(data.get("count", 0)),
        nodes=[Node.from_dict(n) for n in raw_nodes] if isinstance(raw_nodes, list) else None,
        root=Node.from_dict(raw_root) if isinstance(raw_root, dict) else None,
    )


def _require_writable(action: str, allow_adapter: bool = False) -> _state.CallScope:
    scope = _state.get_scope()
    if scope.read_only:
        raise PermissionDenied(action=action, cmd=scope.cmd, chat=scope.chat, reason="read_only_context")
    if scope.adapter_mode and not allow_adapter:
        raise PermissionDenied(action=action, cmd=scope.cmd, chat=scope.chat, reason="adapter_restricted")
    return scope


def snapshot(
    raw: bool = False,
    tree: bool = False,
    max_nodes: int = 600,
    max_depth: int = 40,
    expected_package: str | None = None,
    include_ref: bool = True,
) -> Snapshot:
    scope = _state.get_scope()
    pkg = expected_package if expected_package is not None else scope.expected_package
    data = _state.call_json(
        "snapshot",
        scope.owner_id,
        scope.module_id,
        pkg,
        bool(raw),
        bool(tree),
        int(max_nodes),
        int(max_depth),
        bool(include_ref),
        action="snapshot",
    )
    snap = parse_snapshot(data)
    if snap is None:
        raise ActionFailed(action="snapshot", cmd=scope.cmd, chat=scope.chat, reason="invalid_snapshot")
    return snap


def node_action(ref: int, action_id: int, args: dict[str, Any] | None = None) -> bool:
    scope = _require_writable("node_action", allow_adapter=True)
    args_json = json.dumps(args, ensure_ascii=False) if args else None
    result = _state.call_json(
        "nodeAction",
        scope.owner_id,
        scope.module_id,
        int(ref),
        int(action_id),
        args_json,
        bool(scope.adapter_mode),
        action="node_action",
    )
    return bool(result)


def global_action(action_id: int) -> bool:
    scope = _require_writable("global_action")
    return bool(_state.call_json("globalAction", scope.module_id, int(action_id), action="global_action"))


def gesture(strokes: list[list[list[float | int]]], duration_ms: int = 100) -> bool:
    scope = _require_writable("gesture", allow_adapter=True)
    strokes_json = json.dumps(strokes)
    return bool(_state.call_json("gesture", scope.module_id, strokes_json, int(duration_ms), action="gesture"))


def tap(x: float, y: float, duration_ms: int = 50) -> bool:
    return gesture([[[x, y]]], duration_ms=duration_ms)


def long_press(x: float, y: float, duration_ms: int = 600) -> bool:
    return gesture([[[x, y]]], duration_ms=duration_ms)


def swipe(
    x1: float,
    y1: float,
    x2: float,
    y2: float,
    duration_ms: int = 300,
) -> bool:
    return gesture([[[x1, y1], [x2, y2]]], duration_ms=duration_ms)


def screenshot(bounds: Bounds | dict[str, int] | None = None, quality: int = 80) -> str:
    scope = _require_writable("screenshot")
    bounds_dict = bounds.to_dict() if isinstance(bounds, Bounds) else bounds
    bounds_json = json.dumps(bounds_dict) if bounds_dict else None
    data = _state.call_json("screenshot", scope.module_id, bounds_json, int(quality), action="screenshot")
    if isinstance(data, dict) and data.get("mem_id"):
        return str(data["mem_id"])
    raise ActionFailed(action="screenshot", cmd=scope.cmd, chat=scope.chat, reason="missing_mem_id")


def dump() -> int:
    scope = _state.get_scope()
    return int(_state.call_json("dumpScreen", scope.module_id, scope.owner_id, action="dump"))


def sleep_ms(ms: float) -> None:
    remaining = max(0, int(ms))
    bridge = _state.get_bridge()
    scope = _state.get_scope()
    while remaining > 0:
        if bridge.isPaused():
            raise ServicePaused(action="sleep", cmd=scope.cmd, chat=scope.chat)
        chunk = min(remaining, SLEEP_SLICE_MS)
        time.sleep(chunk / 1000.0)
        remaining -= chunk
    if bridge.isPaused():
        raise ServicePaused(action="sleep", cmd=scope.cmd, chat=scope.chat)


def sleep(seconds: float) -> None:
    if seconds <= 0:
        return
    sleep_ms(seconds * 1000.0)


def _node_matches(node: Node, query: dict[str, Any] | Callable[[Node], bool]) -> bool:
    if callable(query):
        return bool(query(node))
    if not isinstance(query, dict):
        return False
    for key, expected in query.items():
        if key == "text_contains":
            if not isinstance(node.text, str) or not isinstance(expected, str) or expected not in node.text:
                return False
        elif key == "desc_contains":
            if not isinstance(node.desc, str) or not isinstance(expected, str) or expected not in node.desc:
                return False
        elif key == "id_contains":
            if not isinstance(node.id, str) or not isinstance(expected, str) or expected not in node.id:
                return False
        elif key == "class":
            if node.cls != expected:
                return False
        else:
            actual = getattr(node, key, None)
            if isinstance(expected, bool):
                if bool(actual) is not expected:
                    return False
            elif actual != expected:
                return False
    return True


def _find_in_tree(node: Node, query: dict[str, Any] | Callable[[Node], bool]) -> Node | None:
    if _node_matches(node, query):
        return node
    for child in node.children:
        hit = _find_in_tree(child, query)
        if hit is not None:
            return hit
    return None


def find(query: dict[str, Any] | Callable[[Node], bool], snap: Snapshot | None = None) -> Node | None:
    current = snap if snap is not None else snapshot()
    if current.nodes is not None:
        for node in current.nodes:
            if _node_matches(node, query):
                return node
        return None
    if current.root is not None:
        return _find_in_tree(current.root, query)
    return None


def wait_for(
    query: dict[str, Any] | Callable[[Node], bool],
    timeout_ms: int = 1000,
    interval_ms: int = 100,
) -> Node:
    step_ms = max(25, int(interval_ms))
    max_ms = max(0, int(timeout_ms))
    start = time.monotonic()
    while True:
        hit = find(query)
        if hit is not None:
            return hit
        elapsed_ms = (time.monotonic() - start) * 1000.0
        if elapsed_ms >= max_ms:
            scope = _state.get_scope()
            raise WaitTimeout(action="wait_for", cmd=scope.cmd, chat=scope.chat, reason="timeout")
        sleep_ms(min(step_ms, max_ms - elapsed_ms))
