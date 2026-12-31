from __future__ import annotations

import json
from typing import Any

from . import _state


class DeviceClient:
    """Built-in Android device controls gated by Global Pause + OS Settings grants."""

    async def _call(self, action: str, arg: Any = None) -> Any:
        raw_arg = None if arg is None else (arg if isinstance(arg, str) else json.dumps(arg))
        scope = _state.get_scope()
        return await _state.invoke(
            "deviceControl",
            scope.module_id,
            action,
            raw_arg,
            action=f"device.{action}",
            check_paused=True,
        )

    async def get_volume(self, stream: str = "music") -> dict[str, Any]:
        return dict(await self._call("get_volume", str(stream)) or {})

    async def set_volume(self, stream: str, level: int) -> bool:
        return bool(await self._call("set_volume", {"stream": str(stream), "level": int(level)}))

    async def get_ringer_mode(self) -> str:
        return str(await self._call("get_ringer_mode") or "normal")

    async def set_ringer_mode(self, mode: str) -> bool:
        return bool(await self._call("set_ringer_mode", str(mode)))

    async def get_dnd(self) -> str:
        return str(await self._call("get_dnd") or "off")

    async def set_dnd(self, mode: str) -> bool:
        return bool(await self._call("set_dnd", str(mode)))

    async def get_brightness(self) -> int:
        return int(await self._call("get_brightness") or 0)

    async def set_brightness(self, level: int) -> bool:
        return bool(await self._call("set_brightness", int(level)))

    async def get_auto_brightness(self) -> bool:
        return bool(await self._call("get_auto_brightness"))

    async def set_auto_brightness(self, enabled: bool) -> bool:
        return bool(await self._call("set_auto_brightness", bool(enabled)))

    async def get_screen_timeout(self) -> int:
        return int(await self._call("get_screen_timeout") or 0)

    async def set_screen_timeout(self, seconds: int) -> bool:
        return bool(await self._call("set_screen_timeout", int(seconds)))

    async def get_auto_rotate(self) -> bool:
        return bool(await self._call("get_auto_rotate"))

    async def set_auto_rotate(self, enabled: bool) -> bool:
        return bool(await self._call("set_auto_rotate", bool(enabled)))

    async def set_flashlight(self, enabled: bool) -> bool:
        return bool(await self._call("set_flashlight", bool(enabled)))

    async def get_battery(self) -> dict[str, Any]:
        return dict(await self._call("get_battery") or {})

    async def get_network(self) -> dict[str, Any]:
        return dict(await self._call("get_network") or {})


device = DeviceClient()
