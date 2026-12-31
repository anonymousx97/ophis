ID = "now"
NAME = "Now Playing"
VERSION = "1.0.0"
AUTHOR = "Rei"
DESCRIPTION = "Insert track info (.now$), insert card image (.now -img$), or send sticker (.now -stk$)."
ENABLED = True
COMMANDS = ["now"]

import sdk
from sdk.errors import PermissionDenied, SdkError

s = sdk.app.session("*")


def _fmt_time(ms: int) -> str:
    total = max(0, int(ms or 0) // 1000)
    h, rem = divmod(total, 3600)
    m, sec = divmod(rem, 60)
    return f"{h}:{m:02d}:{sec:02d}" if h else f"{m}:{sec:02d}"


def _format_caption(info: dict) -> str:
    title = (info.get("title") or "").strip()
    artist = (info.get("artist") or "").strip()
    pos = int(info.get("position_ms") or 0)
    dur = int(info.get("duration_ms") or 0)
    head = f"Now listening to {title}" if title else "Now playing"
    if artist:
        head = f"{head} — {artist}"
    if dur > 0:
        return f"🎵 {head} ({_fmt_time(pos)} / {_fmt_time(dur)})"
    return f"🎵 {head}"


async def _render_card(
    info: dict,
    art_id: str | None,
    icon_id: str | None,
    *,
    mime_type: str,
    display_name: str,
) -> dict:
    """Full-bleed cover art + dark dominant-color vignette + bottom-left white text."""
    pad = 32
    content_w = 512 - pad * 2
    title = (info.get("title") or "").strip() or "Now Playing"
    subtitle = (info.get("artist") or info.get("album") or "").strip()
    meta = (info.get("app_name") or info.get("package") or "").strip()
    state = (info.get("state") or "").strip()
    badge = state.capitalize() if state and state != "unknown" else None
    pos = int(info.get("position_ms") or 0)
    dur = int(info.get("duration_ms") or 0)

    layers: list[dict] = []
    if art_id:
        layers.append({"type": "image", "mem_id": art_id, "x": 0, "y": 0, "w": 512, "h": 512, "scale": "cover"})
    # Dominant-color dark radial vignette + bottom gradient so white text always reads clearly.
    layers.append(
        {
            "type": "gradient",
            "direction": "radial",
            "colors": ["dominant_dark:18", "dominant_dark:C8"],
            "stops": [0.25, 1.0],
            "radius_px": 370,
        }
    )
    layers.append(
        {
            "type": "gradient",
            "direction": "bottom",
            "colors": ["dominant_dark:00", "dominant_dark:A8", "dominant_dark:EB"],
            "stops": [0.22, 0.62, 1.0],
        }
    )

    # Top row: icon + app name on left, status pill flush right (same padding).
    meta_x = pad
    if icon_id:
        layers.append(
            {"type": "image", "mem_id": icon_id, "x": pad, "y": pad, "w": 28, "h": 28, "radius": 6, "scale": "contain"}
        )
        meta_x = pad + 38
    if meta:
        layers.append(
            {
                "type": "text",
                "text": meta,
                "x": meta_x,
                "y": pad + 2,
                "max_w": 512 - pad - meta_x - (110 if badge else 0),
                "size": 21,
                "color": "#E6FFFFFF",
                "bold": True,
            }
        )
    if badge:
        layers.append(
            {
                "type": "pill",
                "text": badge,
                "right": 512 - pad,
                "y": pad - 3,
                "size": 17,
                "h_pad": 13,
                "v_pad": 6,
                "bg": "dominant_dark:99",
                "color": "#FFFFFF",
            }
        )

    # Bottom-left stacked layout (anchored from bottom up with matching pad).
    y_cursor = 512 - pad
    if dur > 0:
        layers.append(
            {
                "type": "text",
                "text": _fmt_time(pos),
                "x": pad,
                "y": y_cursor,
                "max_w": 120,
                "size": 19,
                "color": "#CCFFFFFF",
                "anchor": "bottom",
            }
        )
        layers.append(
            {
                "type": "text",
                "text": _fmt_time(dur),
                "x": 512 - pad - 120,
                "y": y_cursor,
                "max_w": 120,
                "size": 19,
                "color": "#CCFFFFFF",
                "align": "right",
                "anchor": "bottom",
            }
        )
        y_cursor -= 30
        layers.append(
            {
                "type": "progress",
                "x": pad,
                "y": y_cursor - 8,
                "w": content_w,
                "h": 8,
                "value": pos,
                "total": dur,
                "bg": "#48FFFFFF",
                "fg": "#FFFFFF",
            }
        )
        y_cursor -= 26
    if subtitle:
        layers.append(
            {
                "type": "text",
                "text": subtitle,
                "x": pad,
                "y": y_cursor,
                "max_w": content_w,
                "size": 25,
                "color": "#DCFFFFFF",
                "anchor": "bottom",
                "max_lines": 1,
            }
        )
        y_cursor -= 36
    layers.append(
        {
            "type": "text",
            "text": title,
            "x": pad,
            "y": y_cursor,
            "max_w": content_w,
            "size": 38,
            "color": "#FFFFFF",
            "bold": True,
            "anchor": "bottom",
            "max_lines": 2,
        }
    )

    return await sdk.mem.render_layers(
        layers,
        width=512,
        height=512,
        radius=56,
        bg="dominant_dark",
        dominant_from=art_id,
        format="webp",
        quality=75,
        display_name=display_name,
        mime_type=mime_type,
        max_bytes=95_000,
    )


@s.cmd("now", suffix="$", match="start")
async def now_playing(ctx):
    want_stk = "-stk" in ctx.flags
    want_img = "-img" in ctx.flags

    try:
        info = await sdk.now_playing(include_art=(want_img or want_stk))

        if not info:
            sdk.toast("Nothing playing right now")
            return

    except PermissionDenied:
        sdk.toast("Grant Notification Access in Settings")
        return
    except SdkError:
        sdk.toast("Could not read media info")
        return

    caption = _format_caption(info)

    if not want_img and not want_stk:
        await ctx.insert(caption)
        return

    art_id = info.get("art_mem_id")
    icon_id = info.get("icon_mem_id")
    card = None
    mime_type = "image/webp.wasticker" if want_stk else "image/webp"

    try:
        card = await _render_card(
            info,
            art_id,
            icon_id,
            mime_type=mime_type,
            display_name="now_playing.webp",
        )
        card_id = card.get("mem_id")

        if not card_id:
            await ctx.insert(caption)
            sdk.toast("Card render failed")
            return

        await sdk.commit_media(
            card_id,
            mime_type=mime_type,
            target_package=ctx.package,
            description="Now Playing",
        )

    except PermissionDenied:
        sdk.toast("Enable Media Keyboard in Settings")
    except SdkError as err:
        kb = f" ({int(card.get('size', 0)) // 1024}KB)" if card else ""
        label = "Sticker" if want_stk else "Image"
        sdk.toast(f"{label} failed: {err.reason}{kb}")
    finally:
        for mid in (art_id, icon_id):
            if mid:
                try:
                    await sdk.mem.delete(mid)
                except SdkError:
                    pass
