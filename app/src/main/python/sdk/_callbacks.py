"""Small thread-safe callback registry shared by sdk.notifications and sdk.overlay."""

from __future__ import annotations

import threading
from typing import Any


class CallbackRegistry:
    """Stores RAM-only callback entries keyed by string ID with atomic replace/restore."""

    def __init__(self) -> None:
        self._lock = threading.RLock()
        self._entries: dict[str, dict[str, Any]] = {}

    def get(self, key: str) -> dict[str, Any] | None:
        with self._lock:
            return self._entries.get(key)

    def copy(self, key: str) -> dict[str, Any]:
        with self._lock:
            return dict(self._entries.get(key) or {})

    def replace(self, key: str, entry: dict[str, Any]) -> dict[str, Any] | None:
        """Store `entry` under `key` and return the previous entry (if any)."""
        with self._lock:
            prev = self._entries.get(key)
            self._entries[key] = entry
            return prev

    def restore(self, key: str, prev: dict[str, Any] | None) -> None:
        """Restore `prev` under `key` after a failed update, or remove `key` if there was none."""
        with self._lock:
            if prev is not None:
                self._entries[key] = prev
            else:
                self._entries.pop(key, None)

    def clear(self, key: str | None = None) -> None:
        with self._lock:
            if key is None:
                self._entries.clear()
            else:
                self._entries.pop(key, None)

    def clear_by_field(self, field: str, value: Any) -> None:
        with self._lock:
            stale = [k for k, entry in self._entries.items() if entry.get(field) == value]
            for k in stale:
                self._entries.pop(k, None)
