# Media, Cards & Clipboard (`sdk.media`)

Source: [`app/src/main/python/sdk/media.py`](../../app/src/main/python/sdk/media.py)
---

Manages temporary binary entries stored strictly in RAM (`MemStore`, never `cacheDir`) with TTL expiration and quota enforcement. For `sdk.mem.render_card()` and `sdk.mem.render_layers()`, see [`media/render.md`](render.md).

## `MemClient` (`sdk.mem`)

Singleton client for inspecting, deleting, and sharing RAM media entries.

```python
class MemClient:
    # Fetch metadata for one live MemStore entry (raises MemNotFound if missing/expired)
    async def info(
        self,
        mem_id: str,
    ) -> MemEntry:
        meta = await sdk.mem.info(mem_id)

    # List all live MemStore entries
    async def list(self) -> list[MemEntry]:
        entries = await sdk.mem.list()

    # Delete an entry from RAM immediately
    async def delete(
        self,
        mem_id: str,
    ) -> bool:
        await sdk.mem.delete(mem_id)

    # Mint a content:// URI and grant read permission to an allowlisted target package
    async def share_uri(
        self,
        mem_id: str,
        target_package: str | None = None,  # None skips URI grant; else must pass allowlist
    ) -> str:
        uri = await sdk.mem.share_uri(mem_id, target_package="com.whatsapp")

    # Launch Android ACTION_SEND with the RAM entry and optional caption
    async def share(
        self,
        mem_id: str,
        target_package: str | None = None,  # None opens system chooser; else direct target app
        caption: str | None = None,         # optional EXTRA_TEXT
    ) -> bool:
        await sdk.mem.share(mem_id, target_package=ctx.package, caption="Now playing")
```
---

Zero-dependency Kotlin `Canvas` renderers storing output JPEG/PNG/WebP images directly in RAM `MemStore`. Returns `{"mem_id": str, "width": int, "height": int, "size": int}`.

## `mem.render_card`

Renders a preset wide (`1080×380`) or square (`fit_square×fit_square`) card with blurred art backdrop, badge, metadata, title, subtitle, and optional progress bar.

```python
async def render_card(
    self,
    title: str,                        # required, non-empty, max 160 chars
    subtitle: str = "",                # max 160 chars
    *,
    meta: str | None = None,           # top-left meta label (max 120 chars)
    badge: str | None = None,          # top-right pill (max 32 chars)
    progress: float | None = None,     # current progress (>= 0 with total > 0)
    total: float | None = None,        # progress denominator
    time_left: str | None = None,      # left time label (max 16 chars)
    time_right: str | None = None,     # right time label (max 16 chars)
    art_mem_id: str | None = None,     # MemStore handle for cover art & backdrop
    icon_mem_id: str | None = None,    # MemStore handle for small app icon
    fallback_glyph: str | None = None, # max 2 chars shown when art_mem_id absent
    quality: int = 85,                 # clamped to 30..95 (ignored for PNG)
    display_name: str | None = None,   # max 64 chars; default "card.{jpg|png|webp}"
    format: str = "jpeg",              # "jpeg" | "png" | "webp"
    fit_square: int = 0,               # 0 -> 1080x380 wide; 64..1024 -> square (e.g. 512)
    mime_type: str | None = None,      # max 128 chars; e.g. "image/webp.wasticker"
    max_bytes: int = 0,                # > 0 auto-steps lossy quality down by 10 until <= max_bytes (min q=30)
) -> dict[str, Any]:                   # {"mem_id", "width", "height", "size"}
    card = await sdk.mem.render_card(
        "Track Title",
        "Artist Name",
        meta="Spotify",
        badge="Playing",
        progress=65,
        total=180,
        time_left="1:05",
        time_right="3:00",
        art_mem_id=art_id,
        format="webp",
        fit_square=512,
        mime_type="image/webp.wasticker",
        max_bytes=95_000,
    )
```

## `mem.render_layers`

Renders up to 32 custom `Canvas` layers (`image`, `gradient`, `rect`, `text`, `pill`, `progress`) defined purely in Python. Supports `#RRGGBB` / `#AARRGGBB` plus `"dominant"`, `"dominant_dark"`, `"dominant:AA"`, and `"dominant_dark:AA"` sampled from `dominant_from`.

```python
async def render_layers(
    self,
    layers: list[dict[str, Any]],     # max 32 layer dicts (schemas below)
    *,
    width: int = 512,                 # clamped to 64..1536 px
    height: int = 512,                # clamped to 64..1536 px
    radius: float = 0,                # outer corner clip radius (0..min(w,h)/2)
    bg: str | None = None,            # background color token/hex
    stroke: str | None = None,        # optional outer border color
    stroke_w: float = 2.0,            # border width >= 1 px
    dominant_from: str | None = None, # MemStore image ID used for dominant / dominant_dark
    format: str = "webp",             # "webp" | "jpeg" | "png"
    quality: int = 80,                # clamped to 30..95
    display_name: str | None = None,  # max 64 chars
    mime_type: str | None = None,     # e.g. "image/webp.wasticker"
    max_bytes: int = 0,               # > 0 steps lossy quality down to fit (min q=30)
) -> dict[str, Any]:                  # {"mem_id", "width", "height", "size"}
    card = await sdk.mem.render_layers(
        [
            {"type": "image", "mem_id": art_id, "x": 0, "y": 0, "w": 512, "h": 512, "scale": "cover", "radius": 0, "alpha": 1.0, "blur": False},
            {"type": "gradient", "direction": "radial", "colors": ["dominant_dark:18", "dominant_dark:C8"], "stops": [0.25, 1.0], "radius_px": 370},
            {"type": "gradient", "direction": "bottom", "colors": ["dominant_dark:00", "dominant_dark:EB"], "stops": [0.25, 1.0]},
            {"type": "rect", "x": 24, "y": 24, "w": 464, "h": 464, "radius": 24, "color": "", "stroke": "#33FFFFFF", "stroke_w": 1.5},
            {"type": "pill", "text": "Playing", "right": 480, "y": 29, "size": 17, "h_pad": 13, "v_pad": 6, "bg": "dominant_dark:99", "color": "#FFFFFF", "bold": True},
            {"type": "progress", "x": 32, "y": 442, "w": 448, "h": 8, "value": 65, "total": 180, "bg": "#48FFFFFF", "fg": "#FFFFFF"},
            {"type": "text", "text": "Track Title", "x": 32, "y": 424, "max_w": 448, "size": 36, "bold": True, "align": "left", "anchor": "bottom", "max_lines": 2, "line_mult": 1.08, "color": "#FFFFFF"},
        ],
        width=512,
        height=512,
        radius=56,
        bg="dominant_dark",
        dominant_from=art_id,
        format="webp",
        quality=75,
        display_name="now_playing.webp",
        mime_type="image/webp.wasticker",
        max_bytes=95_000,
    )
# Layer options:
#   gradient.direction: "bottom" (default) | "top" | "left" | "right" | "radial"
#   image.scale:        "cover" (default) | "contain"
#   text.align:         "left" (default) | "center" | "right"
#   text.anchor:        "top" (default) | "bottom" (y is bottom baseline edge)
#   text:               max 300 chars, size 8..160, max_lines 1..6
#   pill:               max 32 chars, x or right, size 8..64
```
---

On-demand `MediaSession` reading, headless `InputConnectionCompat.commitContent()` sticker/media insertion, and host clipboard helpers.

## `now_playing`

Queries active `MediaSession` metadata on demand (with `MediaStyle`/`CATEGORY_TRANSPORT` fallback). Requires **Settings → Notification Access** (raises `PermissionDenied` with `notification_access_required` otherwise). Returns `None` when nothing is playing.

```python
async def now_playing(
    include_art: bool = False,  # True -> stores album art (JPEG) and app icon (PNG) in MemStore
) -> dict[str, Any] | None:     # {title, artist, album, package, app_name, state, position_ms, duration_ms, [art_mem_id, icon_mem_id]}
    info = await sdk.now_playing(include_art=True)
    # state: "playing" | "paused" | "buffering" | "stopped" | "unknown"
```

## `commit_media`

Temporarily swaps to headless `MediaImeService` (API 30+, **Settings → Media Keyboard**), commits a `MemStore` URI via `InputConnectionCompat.commitContent()`, and reverts strictly to the previous active IME. Serialized FIFO with dialogs via `promptImeMutex`.

```python
async def commit_media(
    mem_id: str,                                # live MemStore handle
    mime_type: str = "image/webp.wasticker",    # max 128 chars; e.g. "image/webp.wasticker" | "image/gif" | "image/jpeg"
    target_package: str | None = None,          # None skips package check; else must match editor & allowlist
    description: str = "media",                 # ClipDescription label (max 80 chars)
) -> dict[str, Any]:                            # {"committed": True, "accepted_mimes": list[str]}
    res = await sdk.commit_media(
        card["mem_id"],
        mime_type="image/webp.wasticker",
        target_package=ctx.package,
        description="Now Playing",
    )
# Note: WhatsApp expects 512x512 WebP under 100 KB for "image/webp.wasticker" (pass max_bytes=95_000 when rendering).
```

## `ClipboardClient` (`sdk.clipboard`)

Singleton client for writing to the system clipboard and reading the host's last tracked copy.

```python
class ClipboardClient:
    # Write text to the Android clipboard (gated by Global Pause)
    async def set(
        self,
        text: str,
    ) -> bool:
        await sdk.clipboard.set("hello world")

    # Return the last text copied/tracked by the host (None when paused or empty)
    async def last(self) -> str | None:
        previous = await sdk.clipboard.last()
```
