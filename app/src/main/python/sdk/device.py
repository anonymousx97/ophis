from __future__ import annotations

import json
from typing import Any

from . import _state


class DeviceClient:
    """Built-in Android device controls gated by Global Pause + OS Settings grants."""

    def _call(self, action: str, arg: Any = None) -> Any:
        raw_arg = None if arg is None else (arg if isinstance(arg, str) else json.dumps(arg))
        scope = _state.get_scope()
        return _state.invoke(
            "deviceControl",
            scope.module_id,
            action,
            raw_arg,
            action=f"device.{action}",
            check_paused=True,
        )

    def get_volume(self, stream: str = "music") -> dict[str, Any]:
        return dict(self._call("get_volume", str(stream)) or {})

    def set_volume(self, stream: str, level: int) -> bool:
        return bool(self._call("set_volume", {"stream": str(stream), "level": int(level)}))

    def get_ringer_mode(self) -> str:
        return str(self._call("get_ringer_mode") or "normal")

    def set_ringer_mode(self, mode: str) -> bool:
        return bool(self._call("set_ringer_mode", str(mode)))

    def get_dnd(self) -> str:
        return str(self._call("get_dnd") or "off")

    def set_dnd(self, mode: str) -> bool:
        return bool(self._call("set_dnd", str(mode)))

    def get_brightness(self) -> int:
        return int(self._call("get_brightness") or 0)

    def set_brightness(self, level: int) -> bool:
        return bool(self._call("set_brightness", int(level)))

    def get_auto_brightness(self) -> bool:
        return bool(self._call("get_auto_brightness"))

    def set_auto_brightness(self, enabled: bool) -> bool:
        return bool(self._call("set_auto_brightness", bool(enabled)))

    def get_screen_timeout(self) -> int:
        return int(self._call("get_screen_timeout") or 0)

    def set_screen_timeout(self, seconds: int) -> bool:
        return bool(self._call("set_screen_timeout", int(seconds)))

    def get_auto_rotate(self) -> bool:
        return bool(self._call("get_auto_rotate"))

    def set_auto_rotate(self, enabled: bool) -> bool:
        return bool(self._call("set_auto_rotate", bool(enabled)))

    def set_flashlight(self, enabled: bool) -> bool:
        return bool(self._call("set_flashlight", bool(enabled)))

    def get_battery(self) -> dict[str, Any]:
        return dict(self._call("get_battery") or {})

    def get_network(self) -> dict[str, Any]:
        return dict(self._call("get_network") or {})


device = DeviceClient()
