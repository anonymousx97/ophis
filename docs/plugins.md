# Rei Plugin & Python SDK Guide

Rei runs an embedded **Python 3.13** engine (Chaquopy `17.2.0`, `arm64-v8a`) inside an Android Accessibility Service. Plugins are plain `.py` files that can be edited in-app or through any SAF file manager.

---

## Table of Contents

- [Quick Start](#quick-start)
- [Plugin Metadata Globals](#plugin-metadata-globals)
- [Registering Commands & Events](#registering-commands--events)
- [Context (`ctx`) Reference](#context-ctx-reference)
- [Screen, Nodes & Input (`sdk`)](#screen-nodes--input-sdk)
- [In-RAM Media, Clipboard & UI (`sdk.mem`, `sdk.clipboard`, `sdk.toast`)](#in-ram-media-clipboard--ui)
- [Confined External Storage (`sdk.storage`)](#confined-external-storage-sdkstorage)
- [Pure-Python Dependencies (`REQS` / `sdk.deps`)](#pure-python-dependencies-reqs--sdkdeps)
- [Errors (`sdk.errors`)](#errors-sdkerrors)
- [Practical Examples](#practical-examples)
  - [Download media with `yt-dlp` to internal storage](#download-media-with-yt-dlp-to-internal-storage)
  - [Long-running task with live progress notification](#long-running-task-with-live-progress-notification)
  - [Search chat history & auto-reply](#search-chat-history--auto-reply)
  - [UI automation with `wait_for` and `Node.click()`](#ui-automation-with-wait_for-and-nodeclick)
- [Security Invariants](#security-invariants)
- [Low-Level Kotlin ↔ Python Bridge (Contributors)](#low-level-kotlin--python-bridge-contributors)

---

## Quick Start

1. Drop a `.py` file into `filesDir/python/plugins/` (or drop it in `python/` via a SAF file manager to auto-import it, or create one in the **Plugins** tab).
2. Reload in **Plugins** or **Console → Reload All**.
3. Make sure **Global Pause** is OFF and the target app is added to **Settings → App Allowlist**.

Minimal plugin:

```python
ID = "hello"
NAME = "Hello"
VERSION = "1.0.0"
AUTHOR = "You"
DESCRIPTION = "Replaces .hello with a greeting."
ENABLED = True
APPS = ["com.whatsapp"]
COMMANDS = ["hello"]

import sdk

s = sdk.app.session("com.whatsapp")


@s.cmd("hello", match="end")
async def hello(ctx):
    name = ctx.input.strip() or "world"
    await ctx.insert(f"Hello, {name}!")
```

**On-device layout (`filesDir/python/`):**

| Folder | Purpose |
| --- | --- |
| `plugins/` | Your hot-loadable `.py` plugins (files starting with `_` or `.` are ignored). |
| `builtins/` | Bundled built-in commands (`ping`, `py`, `undo`, `copy`, `cut`, `paste`, `replace`, `dump`, `now`). |
| `adapters/` | Editable per-app adapters named `<package>.py` (bundled: [`com.whatsapp.py`](adapters/whatsapp.md)). |
| `tasks/` | Standalone scheduled/manual Python tasks with `main(*args, **kwargs)` (no triggers required). |
| `packages/` | Pure-Python wheels installed from plugin `REQS`. |
| `sdk/` | Editable copy of the Python SDK (falls back to the APK-bundled `sdk/` if custom edits fail to boot). |

---

## Plugin Metadata Globals

The loader inspects top-level uppercase variables using `ast.literal_eval` **without executing your code**. Keep values as plain Python literals (`str`, `bool`, `list`, `tuple`).

| Global | Type | Default | Rules / Limits |
| --- | --- | --- | --- |
| `ID` | `str` | filename stem | `^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$`, no `..` |
| `NAME` | `str` | `ID` | Max 80 chars |
| `VERSION` | `str` | `"1.0.0"` | Max 32 chars |
| `AUTHOR` | `str` | `""` | Max 80 chars |
| `DESCRIPTION` | `str` | `""` | Max 300 chars |
| `ENABLED` | `bool` | `True` | `False` skips loading the module |
| `APPS` | `list[str]` | `[]` | Valid Android package names (`com.example.app`), max 100. Can only narrow the global Allowlist. |
| `TRIGGERS` | `list[str]` | `[]` | Non-alphanumeric prefix strings (1–32 chars, no spaces), max 8 |
| `COMMANDS` | `list[str]` | `[]` | Command names matching `^[A-Za-z0-9_-]{1,48}$`, max 50 |
| `REQS` | `list[str]` | `[]` | Pure-Python PyPI requirements (`pkg`, `pkg==ver`, `pkg>=ver`), max 50 |
| `ENV` | `list[str]` | `[]` | Optional expected env key names (`^[A-Za-z_][A-Za-z0-9_.-]{0,63}$`, max 64). Shown in the **Env** dialog for both plugins and tasks. |
| `SCHEDULE` | `str \| dict` | `None` | Optional task schedule in `tasks/`: 5-field cron string (e.g. `"0 9 * * *"`) or `{"every": 3600}` / `{"after": 60}` / `{"at": <epoch_s>}` / `{"cron": "..."}` |
| `EVENTS` | `list[str]` | `[]` | Optional task event triggers (`boot`, `app_updated`, `screen_on`, `screen_off`, `screen_unlock`, `charging_connected`, `charging_disconnected`, `battery_low`, `network_available`, `network_lost`, `share_received`, `global_resume`) |
| `ON_LAUNCH` | `list[str]` | `[]` | Job-level package names triggering `main(event="on_launch", package=...)` (independent of Global Chat Allowlist) |
| `ON_LEAVE` | `list[str]` | `[]` | Job-level package names triggering `main(event="on_leave", package=...)` (independent of Global Chat Allowlist) |
| `ALLOW_MULTIPLE` | `bool` | `False` | When `False`, skips overlapping runs of the same `job_id` |

Files larger than **2 MB** or containing null bytes are rejected.

---

## Registering Commands & Events

### `sdk.app.session(package)`

Create a package-scoped session registrar (`"*"` matches any allowed app):

```python
import sdk

s = sdk.app.session("com.whatsapp")
# or across all allowlisted apps:
global_s = sdk.app.session("*")
```

### `@s.cmd(name, *, prefix=None, suffix=None, match="start", auto_clear=True)`

Registers a command handler. **Prefer `async def`** with `await` for all host-calling SDK methods (run directly on the `:python` `asyncio` event loop with zero per-waiter threads). Plain sync `def` handlers are still supported and are automatically wrapped in `asyncio.to_thread(...)` by `sdk.dispatcher`. For blocking libraries inside `async def` handlers (`yt-dlp`, `requests`, heavy disk/CPU work), use `await sdk.to_thread(fn, *args, **kwargs)`.

| Parameter | Default | Description |
| --- | --- | --- |
| `name` | *(required)* | Command name (`^[A-Za-z0-9_-]{1,48}$`). |
| `prefix` | `None` | Custom prefix string or list/tuple of prefixes. `None` uses the user's global prefix (default `.`). |
| `suffix` | `None` | Optional closing delimiter (e.g. `"$"` in `.py <code>$`; default `"$"` follows the optional Closing trigger in Settings). |
| `match` | `"start"` | Where the trigger matches in the input: `"start"`, `"exact"`, `"end"`, or `"any"`. |
| `auto_clear` | `True` | Whether the host clears the matched trigger span when appropriate. |

You can also call `s.cmd("ping", handler_fn)` directly instead of using it as a decorator.

```python
@s.cmd("echo", prefix=["!", "."], match="start")
async def echo(ctx):
    await ctx.insert(ctx.text)

@s.cmd("py", suffix="$", match="start")
async def eval_py(ctx):
    ...
```

### `@s.on(event_name)`

Subscribes to host events for the session's package (or `"*"`). The handler receives a dict:

```python
@s.on("some_event")
def on_event(event):
    pkg = event.package
    ev_type = event.type
    payload = event.payload  # parsed JSON dict (or raw string if not JSON)
```

---

## Context (`ctx`) Reference

Every command handler receives a `Context` instance bound to the triggering session.

### Raw Fields & Core Objects

| Field | Type | Description |
| --- | --- | --- |
| `ctx.id` | `str` | Unique session ID. |
| `ctx.package` | `str` | Android package name where the command triggered. |
| `ctx.cmd` | `Command` (`str`) | Bare command name (without prefix/suffix). Carries `.prefix` (`str`), `.suffix` (`str \| None`), and `.with_trigger(suffix: bool = False) -> str` (e.g. `".py"` / `".py$"`). |
| `ctx.message` | `Message` | Trigger message object (`text` = raw with cmd, `input` = args without cmd, `filtered` = args without flags, `text_list` = `text.split()`). |
| `ctx.chat` | `Chat` | Typed chat object (`key`/`id`, `package`, `kind`, `subtitle`, `subtitle_is_list`, `structured`, `has_pfp`, `photo_bounds: Bounds \| None`, `.is_same()`, `.screenshot_photo()`). |
| `ctx.is_reply` | `bool` | `True` if a reply preview was attached when triggered. |
| `ctx.reply_to_message` | `Message \| None` | Quoted reply `Message` object, or `None`. |
| `ctx.before` | `str` | Text before the matched trigger. |
| `ctx.after` | `str` | Text after the matched trigger. |
| `ctx.dump` | `Snapshot \| None` | Snapshot captured at trigger time, if available. |
| `ctx.acted` | `bool` | `True` if the handler performed a mutating action (`insert`, `send`, `notify`, etc.). |

### Live Properties & Checks

| Member | Type | Description |
| --- | --- | --- |
| `ctx.paused` | `bool` | Lock-free cached pause state synced on every host `set_paused` frame. Poll this inside loops. |
| `await ctx.is_context_changed()` | `bool` | Live async check returning `True` if the user left or switched away from the originating chat/screen. |

### Convenience Helpers (Delegating to `ctx.message` & `ctx.chat`)

| Member | Returns | Description |
| --- | --- | --- |
| `ctx.text` | `str` | Raw text **with** command (`ctx.message.text`). |
| `ctx.input` | `str` | Command arguments **without** command (`ctx.message.input`). |
| `ctx.filtered` | `str` | `ctx.input` with leading-line flag tokens removed (`ctx.message.filtered`). |
| `ctx.text_list` | `list[str]` | `ctx.text.split()` (raw text split in full via Python `.split()`). |
| `ctx.flags` | `list[str]` | Flag tokens on line 0 of `ctx.input` (ignores negative numbers like `-5` and stops at `--`). |
| `ctx.get_flag_value(flag)` | `str \| None` | Token immediately after `flag` in `ctx.input.split()`. |
| `ctx.reply_text` | `str` | `ctx.reply_to_message.text`, or `""` if none. |
| `ctx.reply_text_list` | `list[str]` | `ctx.reply_to_message.text_list`. |
| `ctx.chat_id` | `str \| None` | `ctx.chat.key`. |
| `ctx.task_id` | `str` | `f"{ctx.chat_id or ctx.package}-{ctx.id}"`. |
| `str(ctx)` | `str` | Pretty-printed JSON representation of `ctx`. |

### Output & Composer Actions (`ctx.invoke()`)

> **Async contract & errors:** All host-calling `ctx.*` and `sdk.*` methods are `async def` (use `await`). They route through `ctx.invoke()` / `_state.invoke()` and **always raise** the corresponding `SdkError` subclass on failure (hard permission errors, `context_mismatch`, `input_changed`, `reply_attach_failed`, etc.). `sdk.toast()` and `sdk.log.*` are non-blocking fire-and-forget (`call_nowait`). `sdk.sleep_ms()` / `sdk.sleep()` suspend on an `asyncio.Event` (0% CPU, instant `ServicePaused` wakeup). `ctx.display()` is an `async with` context manager whose `await display.show()`, `await display.progress()`, and `await display.hide()` methods update the floating pill live until hidden, the command ends, or `:python` disconnects. `ctx.scroll()` and `ctx.find_messages()` return `AsyncIterator` (`async for`).

| Method | Returns | Description |
| --- | --- | --- |
| `ctx.invoke(method_name, *args, action="", mutates=False, check_paused=True, check_context=False)` | `Any` | Centralized bridge call helper; enforces pause/context checks, marks `ctx.acted`, and raises `SdkError`. |
| `ctx.insert(text, clear_input=False, mark_done=False)` | `Any` | Inserts text into the active composer field (does not send). |
| `ctx.send(text, clear_input=False, mark_done=False, reply=None, confirm=True)` | `Any` | When `confirm=True` (default), prompts the user per-action via the adapter's `confirm_send()` read-only scrollable dialog (`Reject` / `Insert` / `Send`, routed via `MediaImeService`) before writing and clicking Send. Pass `confirm=False` to auto-send directly. Always enforces Global Pause, Allowlist, `!isPassword`, `STRONG` chat match, and unchanged input in Kotlin. `reply` accepts a `Message` or dict. |
| `ctx.notify(body, *, sub_text=None, big_text=None, progress=None, ongoing=False, auto_cancel=True, silent=True, buttons=None, on_tap=None, on_dismiss=None, notif_id=None)` | `NotificationHandle` | Wrapper around `sdk.show_notification()` that auto-fills `title` from the bare `ctx.cmd`, app name, and window/chat title, and displays `body`. |
| `ctx.notify_context_changed(text, clear_input=False, mark_done=False, edit_id=None)` | `NotifyHandle` | Saves RAM-only `text` to a deferred Insert/Copy notification marked as chat changed (or updates an existing one if `edit_id` is passed). Call `handle.edit("new text", clear_input=False, mark_done=False)` to update it in place. |
| `ctx.clear_input()` | `bool` | Clears the current input field. |
| `ctx.set_text(text, undo_text=None)` | `bool` | Replaces the input field text and optionally records `undo_text`. |
| `ctx.paste(keep_prefix="", undo_text=None)` | `bool` | Pastes from the clipboard while keeping `keep_prefix`. |
| `ctx.undo(current_text="")` | `bool` | Toggles back to previous text in the same field. |
| `ctx.fg(preceding_text="")` | `Any` | Pulls FIFO `STRONG`-matching deferred background results for this chat. |

### Status & Chat Identity

| Method | Returns | Description |
| --- | --- | --- |
| `ctx.display(text=None)` | `DisplayHandle` | Async context manager (`async with ctx.display() as d:`) inheriting `LeasedHandle` (`2s` ping / `4s` timeout). Defaults initial text to `"<cmd>: working..."` when omitted. Supports `await d.show(text)`, `await d.progress(text, current, total)`, and `await d.hide()`. Text is capped at 120 chars; 2 active commands stack vertically in order, and 3+ show the 1st plus `(+N-1)`. Rendered with `TYPE_APPLICATION_OVERLAY` (below QS/shade) anchored to the active target pane (hides while the target window is hidden/covered; stays attached to unfocused visible floating windows), falling back to a single system `Toast` per command when **Display over other apps** is not granted. |
| `ctx.is_same_chat()` | `ContextMatch` | Returns `ContextMatch.STRONG`, `AMBIGUOUS`, or `MISMATCH`. |

### Screen Snapshots & Adapter-Overridden Hooks

App adapters under `adapters/<package>.py` subclass `sdk.Context` (e.g. `WhatsAppContext`) to implement app-specific hooks directly without extra Kotlin round-trips. On base `Context` (no adapter), these raise `AdapterError`.

| Method | Returns | Description |
| --- | --- | --- |
| `ctx.snapshot(raw=False, tree=False, max_nodes=600, max_depth=40, include_ref=True)` | `Snapshot` | Takes a snapshot scoped to `ctx.package`. |
| `ctx.read_messages(snap=None)` | `list[Message]` | Parses visible messages directly into `Message` objects. |
| `ctx.scroll(steps=3, direction="backward")` | `Iterator[Snapshot]` | Yields snapshots while scrolling the chat list (`steps=-1` scrolls until end/stop). |
| `ctx.find_messages(query=None, *, limit=None, search_limit=50, scroll=True, regex=False, budget_ms=None)` | `Iterator[Message]` | Yields deduplicated `Message` objects (tagged with `msg.index`). |
| `ctx.find_message(query=None, **kwargs)` | `Message \| None` | Convenience wrapper that returns the first match or `None`. |
| `ctx.reply_to(message, text, clear_input=False, mark_done=False, confirm=True)` | `Any` | Adapter reply hook (on WhatsApp, swipes/selects `message` and sends via `ctx.send(..., confirm=confirm)`). Also available as `msg.reply(text, confirm=True)`. |

---

## Screen, Nodes & Input (`sdk`)

All of these are re-exported directly from `sdk` (e.g. `sdk.snapshot()`, `sdk.tap(x, y)`).

### Snapshots & Node Lookup

| Function | Signature | Notes |
| --- | --- | --- |
| `sdk.snapshot` | `snapshot(raw=False, tree=False, max_nodes=600, max_depth=40, expected_package=None, include_ref=True) -> Snapshot` | `max_nodes` is clamped to `1..1500` in Kotlin. |
| `sdk.find` | `find(query, snap=None) -> Node \| None` | `query` can be a predicate `callable(node) -> bool` or a dict matching `Node` fields plus `text_contains`, `desc_contains`, `id_contains`, `class`, `longClickable`. |
| `sdk.wait_for` | `wait_for(query, timeout_ms=1000, interval_ms=100) -> Node` | Polls `find(query)` until found or raises `WaitTimeout`. |
| `sdk.dump` | `dump() -> int` | Saves current screen node tree into the 500-line RAM dump buffer; returns node count. |

### `Snapshot` & `Node` Dataclasses

- **`Snapshot`**: `package`, `truncated`, `count`, `nodes` (`list[Node] | None`), `root` (`Node | None`).
- **`Node`**: `depth`, `ref`, `parent`, `id`, `cls`, `pkg`, `text`, `desc`, `hint`, `bounds` (`{"left", "top", "right", "bottom"}`), `actions` (`list[int]`), `clickable`, `long_clickable`, `editable`, `scrollable`, `focusable`, `focused`, `checkable`, `checked`, `selected`, `password`, `enabled`, `visible`, `children`.
  - `node.has_action(action_id) -> bool`
  - `node.click() -> bool`
  - `node.scroll(direction="forward") -> bool` (`"backward"`, `"up"`, `"prev"` scroll backward)

### Actions, Gestures, Screenshots & Sleep

| Function | Signature | Notes |
| --- | --- | --- |
| `sdk.node_action` | `node_action(ref, action_id, args=None) -> bool` | In `sdk.screen`. Restricted to scroll actions only when `adapter_mode=True`. |
| `sdk.global_action` | `global_action(action_id) -> bool` | In `sdk.screen`. Takes a `sdk.GLOBAL.*` constant. |
| `sdk.gesture` | `gesture(strokes, duration_ms=100) -> bool` | `strokes` is `list[list[list[float \| int]]]`. Off main thread only. |
| `sdk.tap` | `tap(x, y, duration_ms=50) -> bool` | Single-point tap gesture. |
| `sdk.long_press` | `long_press(x, y, duration_ms=600) -> bool` | Long press gesture. |
| `sdk.swipe` | `swipe(x1, y1, x2, y2, duration_ms=300) -> bool` | Linear swipe from `(x1, y1)` to `(x2, y2)`. |
| `sdk.screenshot` | `screenshot(bounds=None, quality=80) -> str` | API 30+. Stores image in RAM `MemStore` and returns `mem_id`. |
| `sdk.sleep_ms` | `sleep_ms(ms)` | Pause-aware sleep in 25 ms slices; raises `ServicePaused` immediately if paused. |
| `sdk.sleep` | `sleep(seconds)` | Pause-aware wrapper around `sleep_ms`. |

### Constants

- **`sdk.ACTIONS`**: `FOCUS`, `CLEAR_FOCUS`, `SELECT`, `CLEAR_SELECTION`, `CLICK`, `LONG_CLICK`, `ACCESSIBILITY_FOCUS`, `CLEAR_ACCESSIBILITY_FOCUS`, `SCROLL_FORWARD`, `SCROLL_BACKWARD`, `COPY`, `PASTE`, `CUT`, `SET_SELECTION`, `EXPAND`, `COLLAPSE`, `DISMISS`, `SET_TEXT`.
- **`sdk.GLOBAL`**: `BACK`, `HOME`, `RECENTS`, `NOTIFICATIONS`, `QUICK_SETTINGS`, `POWER_DIALOG`, `TOGGLE_SPLIT_SCREEN`, `LOCK_SCREEN`, `TAKE_SCREENSHOT`, `DISMISS_NOTIFICATION_SHADE`.

---

## In-RAM Media, Clipboard & UI

Temporary media stays strictly in RAM (`MemStore`, never `cacheDir`) with TTL expiration.

### `sdk.mem`

| Method | Returns | Description |
| --- | --- | --- |
| `sdk.mem.info(mem_id)` | `MemEntry` | Metadata for an active RAM entry. |
| `sdk.mem.list()` | `list[MemEntry]` | Lists all live `MemStore` entries. |
| `sdk.mem.delete(mem_id)` | `bool` | Deletes an entry from RAM. |
| `sdk.mem.share_uri(mem_id, target_package=None)` | `str` | Returns a `content://` URI and grants read permission to an allowlisted `target_package`. |
| `sdk.mem.share(mem_id, target_package=None, caption=None)` | `bool` | Launches `ACTION_SEND` with a RAM-only `MemStore` URI and optional caption. |
| `sdk.mem.render_card(...)` | `dict` | Renders a preset wide or square (`fit_square=512`) JPEG/WebP card into RAM (`max_bytes` auto-steps quality down). |
| `sdk.mem.render_layers(layers, ...)` | `dict` | Renders a custom multi-layer card (`image`, `gradient`, `rect`, `text`, `pill`, `progress`) into RAM with zero APK rebuilds. Supports `dominant` / `dominant_dark[:AA]` colors from `dominant_from`. |

### `sdk.now_playing` & `sdk.commit_media`

| Method | Returns | Permission / Notes |
| --- | --- | --- |
| `sdk.now_playing(include_art=False)` | `dict \| None` | **Settings → Notification Access.** Queries active `MediaSession` metadata on-demand (with `MediaStyle`/`CATEGORY_TRANSPORT` fallback). Never reads chat/OTP notifications. When `include_art=True`, returns `art_mem_id` / `icon_mem_id`. |
| `sdk.commit_media(mem_id, mime_type="image/webp.wasticker", target_package=None, description="media")` | `dict` | **Settings → Media Keyboard (Stickers)** (API 30+). Swaps to headless `MediaImeService`, commits via `InputConnectionCompat.commitContent()`, and always reverts strictly to the user's previously active IME (with watchdog + persisted recovery). |

Example — custom `512×512` cover-art vignette sticker in pure Python (no rebuild needed to tweak bounds/styles):

```python
info = sdk.now_playing(include_art=True)
art_id = info.get("art_mem_id")
card = sdk.mem.render_layers(
    [
        {"type": "image", "mem_id": art_id, "x": 0, "y": 0, "w": 512, "h": 512, "scale": "cover"},
        {"type": "gradient", "direction": "radial", "colors": ["dominant_dark:18", "dominant_dark:C8"]},
        {"type": "gradient", "direction": "bottom", "colors": ["dominant_dark:00", "dominant_dark:EB"], "stops": [0.25, 1.0]},
        {"type": "text", "text": info["title"], "x": 32, "y": 480, "max_w": 448, "size": 36, "bold": True, "anchor": "bottom", "max_lines": 2},
    ],
    width=512, height=512, radius=56, bg="dominant_dark",
    dominant_from=art_id, format="webp", quality=75, max_bytes=95_000,
    mime_type="image/webp.wasticker",
)
sdk.commit_media(card["mem_id"], mime_type="image/webp.wasticker", target_package=ctx.package)
```

> **Sticker note:** WhatsApp accepts `image/webp.wasticker` only via `InputConnectionCompat.commitContent()` (not `ACTION_SEND`), expects `512×512` WebP under **100 KB**, and typically sends immediately without a preview prompt. Pass `max_bytes=95_000` so Kotlin automatically steps WebP quality down to fit.

### `sdk.show_notification` (Customizable Notifications)

Post customizable notifications with optional headers (`sub_text`), expandable `big_text`, progress bars, up to 3 action buttons, tap/dismiss callbacks, and in-place editing/cancellation. Callbacks live strictly **in RAM** and run on a background thread (blocked when Global Pause is ON except `on_dismiss` cleanup).

```python
handle = sdk.show_notification(
    "Download",
    "25% complete",
    sub_text="plugin",
    big_text="Downloading video...",
    progress=(25, 100, False),
    buttons=[
        ("Pause", lambda: ...),
        sdk.NotificationButton("Cancel", lambda: ..., id="cancel"),
    ],
    on_tap=lambda: ...,
    on_dismiss=lambda: ...,
)
handle.edit(title="Download", body="Done!", progress=None)
handle.cancel()
```

### `sdk.overlay` / `ctx.overlay` (Custom HTML-like Overlays)

Draw custom native overlays rendered with `TYPE_APPLICATION_OVERLAY` (below Quick Settings/shade, strictly inside the active target app pane, always `FLAG_NOT_FOCUSABLE` — never steals keyboard focus). Requires **Settings → Display over other apps**; never falls back to `TYPE_ACCESSIBILITY_OVERLAY`.

- **Presets:** `"pill"`, `"banner"`, `"card"`, `"picker_row"` (horizontal scroll), `"picker_grid"` (vertical scroll grid).
- **Node primitives (`root`):** `row`, `column`, `box`, `scroll` (`axis="vertical"|"horizontal"`), `grid` (`columns=2..6`), `text`, `image` (`mem_id` from `MemStore` only), `button`, `progress`, `spacer`, `divider`. Every node supports custom hex colors (`#RRGGBB` / `#AARRGGBB`) or theme tokens (`primary`, `on_primary`, `surface`, `surface_variant`, `card`, `on_surface`, `outline`, `transparent`), per-corner `radius`, `border_color`/`border_width`, `padding`, `margin`, `width`/`height`/`weight`, `alpha`, and `select_mode="none"|"single"|"multi"` on containers.
- **Direct Kotlin tap actions (`OverlayAction`, zero Python round-trip):** `dismiss()`, `commit_media(mem_id, mime_type="image/gif", description=None, dismiss=True)`, `copy_text(text, dismiss=False)`, `insert_text(text, dismiss=True)`, `toast(text)`.
- **Python callbacks (dict map, no `importlib`):** Pass any callable (lambda, closure, class method, local function, or `async def`) as `on_tap`; `sdk.overlay` keeps it in an in-memory map keyed by overlay/action ID and dispatches `{overlay_id, event, node_id, selected_ids}` over the `asyncio` RPC channel.
- **Lifetime:** `duration_ms=0` (default) stays open until dismissed / Pause / app closed; `persist=False` (default) uses `LeasedHandle` (`2s` ping / `4s` timeout) and auto-kills when the command exits (pair with `async with await ctx.overlay.draw(...) as ov: await ov.wait()`), while `persist=True` skips the per-command lease and keeps pure native-action overlays alive until Pause, target app close/cover, screen off, or `:python` disconnect.

```python
async with await ctx.overlay.draw(
    id="gif_picker",
    preset="picker_row",
    title="GIFs",
    anchor={"v": "bottom", "h": "center", "width": 0.95},
    select_mode="single",
    items=[
        {
            "type": "image",
            "id": "g1",
            "mem_id": mem_id,
            "width": 96,
            "height": 96,
            "on_tap": sdk.OverlayAction.commit_media(mem_id, mime_type="image/gif", dismiss=True),
        }
    ],
    buttons=[{"type": "button", "id": "close", "text": "Close", "on_tap": sdk.OverlayAction.dismiss()}],
) as ov:
    ev = await ov.wait()
```

### `sdk.show_dialog` (IME / Overlay Prompt)

Show a monochrome SwiftSlate confirmation prompt (up to 3 buttons) and block the calling background thread until tapped, dismissed, paused, or timed out. Both `MediaImeService` (docked single-pane / two-pane / floating transparent IME host) and the fallback frosted `PromptOverlay` (prefers `TYPE_APPLICATION_OVERLAY` beneath QS/shade when **Display over other apps** is granted on API 26+; `TYPE_ACCESSIBILITY_OVERLAY` last resort only when both IME and overlay permission are unavailable) share `PromptStyle.kt` + `PromptCardBuilder.kt`: borderless scrollable tonal text box (`radius=12dp`, `stroke=0`, read-only), optional reply quote strip above the box, dynamic optional `header`/`footer` pill rows, width-proportional scaling (`1.0x -> 1.25x`), and a horizontal pill row (`Reject | Insert | Send`, stacking vertically below `240dp`).

Returns the selected button `id` or `None` (or JSON `{"choice":"<id>","text":"<body>"}` when `editable=True`, keeping `body` unmodified).

Optional layout & routing kwargs:
- `header` / `footer` (`dict | None`): `{"icon": "app" | None, "text": "...", "label": "..."}` — all 3 fields are optional. When neither key is passed, Kotlin defaults to `footer` (`icon="app"`, trigger prefix stripped from `title`, `label=subtitle`). Pass explicit `None` to hide a slot.
- `via` (`"auto" | "ime" | "overlay"`): `"ime"` routes through `MediaImeService` (even for floating windows, falling back to `PromptOverlay` only if API < 30 or IME disabled); `"overlay"` forces `PromptOverlay`; `"auto"` (default) uses IME for docked windows and overlay for floating windows.

```python
choice = sdk.show_dialog(
    "Confirm Action",
    "Proceed with this change?",
    subtitle="Optional subtitle",
    details="Optional details",
    header={"text": "Action", "label": "App"},  # optional; icon omitted
    footer=None,                                 # explicitly hide footer
    via="ime",
    buttons=[
        sdk.DialogButton("Cancel", id="cancel"),
        sdk.DialogButton("Proceed", id="proceed", primary=True),
    ],
    timeout_ms=30_000,
)
```

### `sdk.jobs` & Standalone Tasks (`filesDir/python/tasks/`)

Drop a flat `.py` file with `ID`, optional `SCHEDULE`, and `def main(*args, **kwargs):` (sync or `async def`) into `filesDir/python/tasks/`. Kotlin owns sleeping/looping/reboots via `AlarmManager` (`setAndAllowWhileIdle` by default; `setExactAndAllowWhileIdle` when already permitted) and persists metadata in backup-excluded `tasks.xml`. Global Pause skips firing ticks without burst catch-up.

```python
# filesDir/python/tasks/daily_digest.py
ID = "daily_digest"
NAME = "Daily Digest"
ENABLED = True
SCHEDULE = "0 9 * * *"  # optional; omit for manual/plugin-only tasks

import sdk

def main(*args, **kwargs):
    sdk.show_notification("Daily Digest", f"args={args}")
```

Control tasks programmatically from any plugin (strictly JSON-serializable `args`/`kwargs`):

```python
job_id = sdk.jobs.schedule("daily_digest", args=["inbox"], kwargs={"limit": 10}, cron="0 9 * * *")
sdk.jobs.run("daily_digest", "inbox", limit=10)
jobs = sdk.jobs.list()  # list[sdk.JobInfo]
sdk.jobs.pause(job_id)
sdk.jobs.resume(job_id)
sdk.jobs.cancel(job_id)
```

Event & app-transition triggers can also be scheduled programmatically (independent of the Global Chat Allowlist):

```python
sdk.jobs.schedule("game_profile", on_launch="com.example.game")
sdk.jobs.schedule("game_profile", on_leave="com.example.game")
sdk.jobs.schedule("morning_sync", event="screen_unlock", allow_multiple=False)
```

> **Listener & debounce behavior:** System broadcast/network listeners are only registered while at least one enabled job (declared or via `sdk.jobs`) needs them (or strictly `ACTION_SCREEN_OFF` when `clearOnLock` is on). `on_launch`/`on_leave` wait **5 s** after focus settles off-thread, skip floating/split/DeX windows, and do not re-fire when waking on the same app. `screen_unlock` and `network_*` settle for **2.5 s** (canceled on `screen_off`) to avoid Doze wakeup bursts.

#### Two-file Reminder Example (`.rem need to get eggs -t 8:30am -r`)

Keep reminders reboot-safe by splitting the **command** (`plugins/rem.py`) from the **callback task** (`tasks/remind.py`):

1. **`filesDir/python/tasks/remind.py`** (runs when Kotlin's `AlarmManager` fires):

```python
ID = "remind"
NAME = "Reminder Callback"
ENABLED = True

import sdk


def main(text: str):
    sdk.show_notification("Reminder", text, silent=False)
```

2. **`filesDir/python/plugins/rem.py`** (parses the command in Python and schedules via Kotlin):

```python
ID = "rem"
NAME = "Reminders"
COMMANDS = ["rem"]

import datetime
import re
import sdk

s = sdk.app.session("*")
_TIME_RE = re.compile(r"^(\d{1,2})(?::(\d{2}))?(am|pm)?$", re.IGNORECASE)


def _parse_time(raw: str) -> tuple[int, int]:
    m = _TIME_RE.match(raw.strip())
    if not m:
        raise ValueError(f"Invalid time: {raw}")
    hour, minute, ampm = int(m.group(1)), int(m.group(2) or 0), (m.group(3) or "").lower()
    if ampm == "pm" and hour < 12:
        hour += 12
    elif ampm == "am" and hour == 12:
        hour = 0
    if not (0 <= hour <= 23 and 0 <= minute <= 59):
        raise ValueError(f"Out of range: {raw}")
    return hour, minute


@s.cmd("rem", match="start")
def rem(ctx):
    repeat = "-r" in ctx.flags
    raw_time = ctx.get_flag_value("-t")
    if not raw_time:
        ctx.notify("Usage: .rem <text> -t 8:30am [-r]")
        return

    # Remove the -t <time> value token along with flags from ctx.filtered
    text = re.sub(rf"\b{re.escape(raw_time)}\b", "", ctx.filtered, count=1).strip()
    if not text:
        ctx.notify("Provide reminder text")
        return

    try:
        hour, minute = _parse_time(raw_time)
    except ValueError as exc:
        ctx.notify(str(exc))
        return

    if repeat:
        jid = sdk.jobs.schedule("remind", args=[text], cron=f"{minute} {hour} * * *")
    else:
        now = datetime.datetime.now()
        target = now.replace(hour=hour, minute=minute, second=0, microsecond=0)
        if target <= now:
            target += datetime.timedelta(days=1)
        jid = sdk.jobs.schedule("remind", args=[text], at=target.timestamp())

    ctx.notify(f"Reminder set ({jid})")
```

> **Tip:** Both `tasks/` and `plugins/` (along with `sdk/`, `builtins/`, `adapters/`, `packages/`) are exposed directly in SAF under the app's documents root.

### `sdk.device` (Device Controls)

Built-in Android device controls (always blocked when Global Pause is ON). Missing OS grants raise `PermissionDenied` (`write_settings_required` or `dnd_access_required`). Grant once in **Settings → Modify System Settings / Do Not Disturb Access**.

| Method | Permission |
| --- | --- |
| `sdk.device.get_volume(stream)` / `set_volume(stream, level)` | None |
| `sdk.device.get_ringer_mode()` / `set_ringer_mode("normal"\|"vibrate"\|"silent")` | DND Access for `"silent"` |
| `sdk.device.get_dnd()` / `set_dnd("off"\|"priority"\|"alarms"\|"none")` | DND Access |
| `sdk.device.get_brightness()` / `set_brightness(0..255)` | Modify System Settings |
| `sdk.device.get_auto_brightness()` / `set_auto_brightness(bool)` | Modify System Settings |
| `sdk.device.get_screen_timeout()` / `set_screen_timeout(seconds)` | Modify System Settings |
| `sdk.device.get_auto_rotate()` / `set_auto_rotate(bool)` | Modify System Settings |
| `sdk.device.set_flashlight(bool)` | None (API 23+) |
| `sdk.device.get_battery()` | None |
| `sdk.device.get_network()` | None (`ACCESS_NETWORK_STATE`) |

### `sdk.env` (Read-Only Encrypted Env)

Per-plugin and per-task encrypted environment variables stored in backup-excluded `module_env.xml` (AES-256-GCM via Android Keystore). Edit values in the **Modules → Env** or **Tasks → Env** dialog; Python access is strictly **read-only** and scoped to the calling module/task ID (blocked when Global Pause is ON).

```python
ENV = ["API_KEY", "BASE_URL"]  # optional header hint for the Env dialog

api_key = sdk.env.get("API_KEY")
base_url = sdk.env.get("BASE_URL", "https://example.com")
all_keys = sdk.env.keys()
```

### `sdk.log` & `sdk.get_logger` (In-RAM Python Logging)

Preconfigured Python `logging.Logger` bridged asynchronously (`call_nowait`, never blocking or writing to disk) into Kotlin's in-RAM `LogBuffer`. `DEBUG` records and exception tracebacks are always stored as `verbose=True` so toggling **Verbose** in **Console** reveals them retroactively without reproducing the error.

```python
import sdk

sdk.log.info("started %s", "sync")
sdk.log.debug("payload=%d", 42)          # includes caller module.func:line, verbose=True
sdk.log.warning("retrying")
try:
    ...
except Exception:
    sdk.log.exception("failed")          # ERROR line + full traceback (verbose=True)

log = sdk.get_logger("my-tag")           # child logger inheriting the same handler
log.warning("custom tag")
```

### `sdk.clipboard`, `sdk.toast` & `sdk.jobs_summary`

| Call | Returns | Description |
| --- | --- | --- |
| `sdk.clipboard.set(text)` | `bool` | Writes text to the clipboard. |
| `sdk.clipboard.last()` | `str \| None` | Last copied text tracked by the host. |
| `sdk.toast(message)` | `None` | Shows a fire-and-forget toast overlay. |
| `sdk.jobs_summary()` | `str` | Human-readable summary of running/pending background jobs. |

---

## Confined External Storage (`sdk.storage`)

Requires granting **Settings → Storage Access** (`MANAGE_EXTERNAL_STORAGE` on Android 11+/API 30+, `READ_EXTERNAL_STORAGE` on older versions).

| Method | Returns | Description |
| --- | --- | --- |
| `sdk.storage.list(path="")` | `list[StorageEntry]` | Lists entries in a confined directory (relative to shared external storage root). Up to 200 entries by default. |
| `sdk.storage.resolve(path)` | `str` | Returns the validated canonical absolute path for direct disk I/O (recommended for streaming files `> 16 MB`). **The path must already exist** — resolve the folder (e.g. `"Download"`), then join your filename in Python. |
| `sdk.storage.read_mem(path)` | `str` | Reads a bounded file straight into RAM `MemStore` and returns `mem_id`. Fails if it exceeds RAM limits. |
| `sdk.storage.write_media(path, mem_id)` | `bool` | Writes a `MemStore` entry to a writable shared media folder, creating parent directories if needed and triggering `MediaScannerConnection.scanFile()`. |

**Path rules enforced in Kotlin (`ConfinedStorage.kt`):**
- Rejects `..`, backslashes (`\`), null bytes, and control characters.
- Always blocks `Android/data`, `Android/obb`, and app-private dirs (`filesDir`, `cacheDir`, `codeCacheDir`, `noBackupFilesDir`, `externalCacheDir`, `getExternalFilesDir`).
- `write_media()` only allows paths under: `Android/media/`, `DCIM/`, `Pictures/`, `Movies/`, `Music/`, `Download/`, `Documents/`.

---

## Pure-Python Dependencies (`REQS` / `sdk.deps`)

Declare PyPI requirements in your plugin's top-level `REQS` list:

```python
REQS = ["yt-dlp", "requests>=2.31"]
```

How `sdk.deps` works:
- Supports `pkg`, `pkg==version`, and `pkg>=version` (transitive `Requires-Dist` deps are resolved automatically; extras and non-Android platform markers are skipped).
- Installs **only pure-Python wheels** (`*-py3-none-any.whl` / `*-none-any.whl`) over HTTPS into `filesDir/python/packages/` via RAM (never `cacheDir`), with zip-slip protection.
- Enforces **10 MB per wheel** and **40 packages** max.
- Native C/Rust wheels are rejected (add those to Gradle `chaquopy.pip{}` or run them via Termux).

---

## Errors (`sdk.errors`)

All host/SDK failures derive from `SdkError` and expose safe metadata only (`err.code`, `err.action`, `err.cmd`, `err.chat`, `err.reason`):

```text
SdkError
├── PermissionDenied       (code: "permission_denied")
│   ├── ServicePaused          ("paused", "service_disconnected")
│   ├── AppNotAllowed          ("app_not_allowed")
│   ├── SendNotEnabled         ("send_not_enabled")
├── SendRejected           ("send_rejected")
│   ├── PasswordFieldBlocked   ("password_field")
│   ├── StoragePermissionError ("storage_permission")
│   └── PathDenied             ("path_denied")
├── ContextMismatch        ("context_mismatch")
├── SessionExpired         ("session_expired")
├── InputChanged           ("input_changed")
├── ReplyAttachFailed      ("reply_attach_failed")
├── WindowUnavailable      ("window_unavailable")
├── ActionFailed           ("action_failed", "main_thread", "invalid_args")
├── WaitTimeout            ("wait_timeout")
├── ScreenshotError        ("screenshot_error")
├── MemNotFound            ("mem_not_found")
├── QuotaExceeded          ("quota_exceeded")
├── AdapterError           ("adapter_error")
└── DependencyError        ("dependency_error")
```

---

## Practical Examples

### Download media with `yt-dlp` to internal storage

Because video/audio files can be larger than RAM quotas, resolve an **existing** confined folder with `sdk.storage.resolve()` and let `yt_dlp` stream directly to disk:

```python
ID = "ytdl"
NAME = "yt-dlp Downloader"
VERSION = "1.0.0"
AUTHOR = "You"
DESCRIPTION = "Download media URLs directly to Download/ via yt-dlp."
ENABLED = True
APPS = ["com.whatsapp"]
COMMANDS = ["yt"]
REQS = ["yt-dlp"]

import os
import sdk

s = sdk.app.session("com.whatsapp")


@s.cmd("yt", match="start")
def download(ctx):
    url = ctx.text.strip()
    if not url:
        ctx.notify("Usage: .yt <url>")
        return

    import yt_dlp

    # "Download" must already exist; do NOT pass the final filename to resolve().
    out_dir = sdk.storage.resolve("Download")
    outtmpl = os.path.join(out_dir, "%(title)s.%(ext)s")

    opts = {
        "outtmpl": outtmpl,
        "format": "best[ext=mp4]/best",
        "noplaylist": True,
        "quiet": True,
    }

    async with ctx.display("Downloading…"):
        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(url, download=True)
            saved = ydl.prepare_filename(info)

    ctx.notify(f"Saved: {os.path.basename(saved)}")
```

> **Tip:** To save small files already in RAM (`mem_id`) instead, use `sdk.storage.write_media("Download/clip.mp4", mem_id)` — it creates missing subfolders automatically.

### Long-running task with live progress notification

```python
import sdk

s = sdk.app.session("*")


@s.cmd("countdown", match="start")
def countdown(ctx):
    n = int(ctx.text_list[0]) if ctx.text_list else 5
    note = ctx.notify(f"Starting ({n}s)…")
    async with ctx.display("Counting down") as d:
        for remaining in range(n, 0, -1):
            if ctx.paused or await ctx.is_context_changed():
                await note.edit("Cancelled.", mark_done=True)
                return
            await d.progress(f"{remaining}s left…", n - remaining, n)
            await note.edit(f"{remaining}s left…")
            await sdk.sleep(1)
    note.edit("Done!", mark_done=True)
```

### Search chat history & auto-reply

Prompts the user per-action (`Reject` / `Insert only` / `Allow`) via the adapter's `confirm_send()` dialog before sending.

```python
import sdk

s = sdk.app.session("com.whatsapp")


@s.cmd("findmsg", match="start")
def find_msg(ctx):
    query = ctx.input.strip()
    if not query:
        ctx.insert("Usage: .findmsg <text>")
        return

    match = ctx.find_message(query, search_limit=60, scroll=True, budget_ms=3000)
    if match is None:
        ctx.notify(f"Not found: {query}")
        return

    try:
        match.reply(f"Found: {match.text[:80]}")
    except SdkError as exc:
        ctx.notify(f"Could not send: {exc.reason}")
```

### UI automation with `wait_for` and `Node.click()`

```python
import sdk
from sdk.errors import WaitTimeout

s = sdk.app.session("com.example.app")


@s.cmd("openmenu", match="exact")
def open_menu(ctx):
    try:
        btn = sdk.wait_for({"desc_contains": "More options", "clickable": True}, timeout_ms=2000)
        btn.click()
    except WaitTimeout:
        sdk.toast("Menu button not found")
```

---

## Security Invariants

All safety checks are enforced **in Kotlin (`HostBridge.kt`)**, never inside Python scripts:

- **Global Pause** immediately halts commands, active sleeps, gestures, screenshots, and writes.
- **App Allowlist** defaults to empty; plugin `APPS` can only narrow it further.
- **`isPassword` blocking & redaction** strips password subtrees/text (`"[REDACTED]"`, no `ref`) and blocks gestures/writes on password fields.
- **Per-action Send confirmation** — `ctx.send()` / `msg.reply()` prompts the user via the adapter's `confirm_send()` (`Reject` / `Insert` / `Send`) on Rei's shared monochrome read-only prompt (`MediaImeService` docked/two-pane/floating host or `PromptOverlay` fallback), then re-verifies `STRONG` chat match, Pause OFF, Allowlist, `!isPassword`, and unchanged input in Kotlin before clicking Send.
- **RAM-only temporary state** for media, dumps, logs, and pending payloads (never `cacheDir`).

---

## Low-Level Kotlin ↔ Python Bridge (Contributors)

Reference for the contract between [`HostBridge.kt`](../app/src/main/java/com/anonymousx97/rei/py/HostBridge.kt), [`HostBridgeDispatcher.kt`](../app/src/main/java/com/anonymousx97/rei/py/HostBridgeDispatcher.kt), [`PythonWorkerClient.kt`](../app/src/main/java/com/anonymousx97/rei/py/PythonWorkerClient.kt), [`PyRpcChannel.kt`](../app/src/main/java/com/anonymousx97/rei/py/PyRpcChannel.kt), [`PythonHost.kt`](../app/src/main/java/com/anonymousx97/rei/py/PythonHost.kt), and bundled [`rei_rpc.py`](../app/src/main/python/rei_rpc.py) (running in `:python` via `PythonWorkerService` over an abstract Unix socket `\x00<socket_name>` with `SO_PEERCRED` UID verification, `16 MiB` line limit, and full-duplex coroutine / `asyncio` multiplexing so nested re-entrant calls cannot deadlock or hit a thread cap). All prompts (`MediaImeService` + `PromptOverlay`) and `imeCommitMedia` calls serialize FIFO under Kotlin's `ImeMediaCommiter.promptImeMutex` (acyclic with `uiWriteMutex`), and `PromptOverlay` keys pre-resolved anchors per `moduleId`.

> **Build / ProGuard invariant:** Both `HostBridge` and `PythonHost` must stay `-keep` in [`app/proguard-rules.pro`](../app/proguard-rules.pro) because Chaquopy resolves their public methods dynamically from Python. `rei_rpc.py` lives directly under `app/src/main/python/` (outside `filesDir/python/sdk/`) so custom SDK edits cannot break IPC or bundled fallback. `BundlePythonSourcesTask` packs `sdk/*.py`, `builtins/*.py`, and `adapters/*.py` into `rei_bundled_py.zip` so leading-`_` files (`__init__.py`, `_state.py`) are always bundled for `ModuleStore` seeding/reset. `_ReiCustomSdkFinder` prefers `filesDir/python/sdk/` ahead of Chaquopy's `AssetFinder` and falls back cleanly on error.

All `HostBridge` methods returning `String` emit JSON:
- Success: `{"ok": true, "data": <value|null>}`
- Failure: `{"ok": false, "code": "<error_code>", "reason": "<message>"}`

| Group | Methods |
| --- | --- |
| Status | `isPaused()`, `isContextChanged(sessionId)`, `isPackageAllowed(moduleId?, packageName?)` |
| Screen & Input | `snapshot(...)`, `nodeAction(...)`, `clearRefs(ownerId)`, `globalAction(...)`, `gesture(...)`, `screenshot(...)`, `dumpScreen(...)` |
| Media & UI | `memInfo(memId)`, `memList()`, `memDelete(memId)`, `memShareUri(...)`, `memShareIntent(...)`, `memRenderCard(...)`, `nowPlaying(...)`, `imeCommitMedia(...)`, `clipboardSet(...)`, `clipboardLast()`, `jobsSummary()`, `toast(message)`, `logRecord(tag, level, message, verbose, trace?)` |
| Storage | `storageList(path)`, `storageResolve(path)`, `storageReadMem(moduleId?, path)`, `storageWriteMedia(path, memId)` |
| Bound Context | `ctxIsSameChat`, `ctxInsert`, `ctxSend`, `ctxCommitSend`, `ctxNotify`, `ctxClearInput`, `ctxSetText`, `ctxPaste`, `ctxUndo`, `ctxFg`, `ctxDisplay`, `ctxDisplayHide`, `showNotification`, `cancelNotification`, `showDialog` |
| Jobs / Tasks | `jobSchedule`, `jobRunNow`, `jobList`, `jobCancel`, `jobSetPaused` |
| Device Controls | `deviceControl` |
| Env (read-only) | `envGet(moduleId?, key)`, `envKeys(moduleId?)` |

**`PythonWorkerClient` / `PythonHost` entry points:** `bootstrapSdk`, `reloadSdk`, `hardRestart`, `reloadAll`, `reloadScope`, `readMeta`, `dispatchCommand`, `dispatchEvent`, `dispatchNotificationCallback`, `runTask`, `callAdapter`, `previewReqs`, `installReqs`, `setPaused`.

**App Adapters:** See [WhatsApp Adapter](adapters/whatsapp.md).
