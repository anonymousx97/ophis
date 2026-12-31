from __future__ import annotations

import json
from typing import Any

from . import _state
from .types import MemEntry


async def _render_spec(spec: dict[str, Any], action: str) -> dict[str, Any]:
    scope = _state.get_scope()
    data = await _state.invoke(
        "memRenderCard",
        scope.module_id,
        json.dumps(spec, ensure_ascii=False),
        action=action,
    )
    return data if isinstance(data, dict) else {}


class MemClient:
    async def info(self, mem_id: str) -> MemEntry:
        data = await _state.invoke("memInfo", mem_id, action="mem.info")
        return MemEntry.from_dict(data if isinstance(data, dict) else {"id": mem_id})

    async def list(self) -> list[MemEntry]:
        raw = await _state.invoke("memList", action="mem.list") or []
        return [MemEntry.from_dict(item) for item in raw if isinstance(item, dict)]

    async def delete(self, mem_id: str) -> bool:
        return bool(await _state.invoke("memDelete", mem_id, action="mem.delete"))

    async def share_uri(self, mem_id: str, target_package: str | None = None) -> str:
        scope = _state.get_scope()
        return str(
            await _state.invoke(
                "memShareUri",
                scope.module_id,
                mem_id,
                target_package,
                action="mem.share_uri",
            )
        )

    async def share(
        self,
        mem_id: str,
        target_package: str | None = None,
        caption: str | None = None,
    ) -> bool:
        """Launch ACTION_SEND with a RAM-only MemStore entry and optional caption."""
        scope = _state.get_scope()
        return bool(
            await _state.invoke(
                "memShareIntent",
                scope.module_id,
                mem_id,
                target_package,
                caption,
                action="mem.share",
            )
        )

    async def render_card(
        self,
        title: str,
        subtitle: str = "",
        *,
        meta: str | None = None,
        badge: str | None = None,
        progress: float | None = None,
        total: float | None = None,
        time_left: str | None = None,
        time_right: str | None = None,
        art_mem_id: str | None = None,
        icon_mem_id: str | None = None,
        fallback_glyph: str | None = None,
        quality: int = 85,
        display_name: str | None = None,
        format: str = "jpeg",
        fit_square: int = 0,
        mime_type: str | None = None,
        max_bytes: int = 0,
    ) -> dict[str, Any]:
        """Render a generic RAM card (JPEG or WebP, optional square fit) from a JSON spec."""
        fmt = str(format or "jpeg").lower()
        opt = {
            "fit_square": int(fit_square) if fit_square else None,
            "mime_type": str(mime_type) if mime_type else None,
            "max_bytes": int(max_bytes) if max_bytes > 0 else None,
            "meta": str(meta) if meta is not None else None,
            "badge": str(badge) if badge is not None else None,
            "progress": float(progress) if progress is not None else None,
            "total": float(total) if total is not None else None,
            "time_left": str(time_left) if time_left is not None else None,
            "time_right": str(time_right) if time_right is not None else None,
            "art_mem_id": str(art_mem_id) if art_mem_id else None,
            "icon_mem_id": str(icon_mem_id) if icon_mem_id else None,
            "fallback_glyph": str(fallback_glyph) if fallback_glyph else None,
        }
        spec: dict[str, Any] = {
            "title": str(title),
            "subtitle": str(subtitle),
            "quality": int(quality),
            "format": fmt,
            "display_name": str(display_name) if display_name else ("card.webp" if fmt == "webp" else "card.jpg"),
            **{k: v for k, v in opt.items() if v is not None},
        }
        return await _render_spec(spec, "mem.render_card")

    async def render_layers(
        self,
        layers: list[dict[str, Any]],
        *,
        width: int = 512,
        height: int = 512,
        radius: float = 0,
        bg: str | None = None,
        stroke: str | None = None,
        stroke_w: float = 2.0,
        dominant_from: str | None = None,
        format: str = "webp",
        quality: int = 80,
        display_name: str | None = None,
        mime_type: str | None = None,
        max_bytes: int = 0,
    ) -> dict[str, Any]:
        """Render a custom multi-layer card from pure Python bounds/style dicts (no APK rebuild)."""
        fmt = str(format or "webp").lower()
        opt = {
            "bg": str(bg) if bg else None,
            "stroke": str(stroke) if stroke else None,
            "stroke_w": float(stroke_w) if stroke else None,
            "dominant_from": str(dominant_from) if dominant_from else None,
            "mime_type": str(mime_type) if mime_type else None,
            "max_bytes": int(max_bytes) if max_bytes > 0 else None,
        }
        spec: dict[str, Any] = {
            "layers": layers,
            "width": int(width),
            "height": int(height),
            "radius": float(radius),
            "format": fmt,
            "quality": int(quality),
            "display_name": str(display_name) if display_name else ("card.webp" if fmt == "webp" else "card.jpg"),
            **{k: v for k, v in opt.items() if v is not None},
        }
        return await _render_spec(spec, "mem.render_layers")


class ClipboardClient:
    async def set(self, text: str) -> bool:
        scope = _state.get_scope()
        return bool(
            await _state.invoke(
                "clipboardSet",
                scope.module_id,
                scope.session_id,
                str(text),
                action="clipboard.set",
            )
        )

    async def last(self) -> str | None:
        return await _state.invoke("clipboardLast", action="clipboard.last")


mem = MemClient()
clipboard = ClipboardClient()


def toast(message: Any) -> None:
    text = str(message)
    if text:
        _state.invoke_nowait("toast", text)


async def jobs_summary() -> str:
    return str(await _state.invoke("jobsSummary", action="sessions.summary") or "No active jobs")


async def now_playing(include_art: bool = False) -> dict[str, Any] | None:
    """Read raw active media metadata (and optional MemStore art/icon handles)."""
    scope = _state.get_scope()
    data = await _state.invoke(
        "nowPlaying",
        scope.module_id,
        bool(include_art),
        action="now_playing",
    )
    return data if isinstance(data, dict) else None


async def commit_media(
    mem_id: str,
    mime_type: str = "image/webp.wasticker",
    target_package: str | None = None,
    description: str = "media",
) -> dict[str, Any]:
    """Swap to the headless Media IME, commit a MemStore URI via commitContent(), and revert."""
    scope = _state.get_scope()
    data = await _state.invoke(
        "imeCommitMedia",
        scope.module_id,
        str(mem_id),
        str(mime_type),
        target_package,
        str(description),
        action="commit_media",
    )
    return data if isinstance(data, dict) else {}
