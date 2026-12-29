# WhatsApp Adapter (`com.whatsapp.py`)

Adapters teach Ophis how to read chat context, locate the composer/send button, scroll messages, and reply inside a specific app. This adapter is bundled and editable on device:

- **Repo source:** [`app/src/main/python/adapters/com.whatsapp.py`](../../app/src/main/python/adapters/com.whatsapp.py)
- **On-device path:** `filesDir/python/adapters/com.whatsapp.py`
- **Kotlin caller:** [`AppAdapterHost.kt`](../../app/src/main/java/com/anonymousx97/ophis/session/AppAdapterHost.kt)

`com.whatsapp.py` subclasses `sdk.Context` via `WhatsAppContext` (`CONTEXT_CLASS = WhatsAppContext`). When a command triggers in WhatsApp, `sdk.dispatcher` instantiates `WhatsAppContext` so plugins automatically get `ctx.read_messages()`, `ctx.scroll()`, `ctx.find_messages()`, `ctx.find_message()`, and `msg.reply()` without extra Kotlin adapter bounces.

---

## Security Gates

- `extract_context()`, `before_send()`, and `confirm_send()` run in **read-only mode** (`read_only=True`).
- `before_insert()` runs with `adapter_mode=True, read_only=False`: `HostBridge` restricts `nodeAction` strictly to `ACTION_SCROLL_FORWARD` (`4096`) and `ACTION_SCROLL_BACKWARD` (`8192`) and allows swipe gestures.
- `click_send()` owns WhatsApp's Mic → Send transition wait loop and polling, and can only click via `HostBridge.ctxCommitSend(...)` — which re-verifies Global Pause, Allowlist, `STRONG` chat match, `!isPassword`, and unchanged input in Kotlin.
- `reply_to()` / `msg.reply()` always routes through `HostBridge.ctxSend` (triggering `confirm_send()` per-action dialog before sending).
- Adapter files are loaded by `sdk.loader._exec_file()`, which registers `sys.modules[module_name]` before execution (required for `@dataclass` with `from __future__ import annotations` in Python 3.13).

---

## `WhatsAppContext(sdk.Context)` Methods

### Pre-Session Static Hooks (Called by Kotlin)

#### `extract_context() -> dict[str, Any] | None`

Reads the current WhatsApp chat header, message tail signatures, photo bounds (`region_bounds`), input view ID, and attached reply preview. Returns `None` if no WhatsApp chat window is available.

```json
{
  "structured": true,
  "key": "<header title or null>",
  "kind": "dm | group | null",
  "subtitle": "<status or member list or null>",
  "subtitle_is_list": false,
  "tail_items": ["<row sig>", "..."],
  "region_bounds": {"left": 0, "top": 0, "right": 0, "bottom": 0},
  "input_view_id": "com.whatsapp:id/entry",
  "reply_json": "{\"sender\": \"...\", \"snippet\": \"...\", \"time\": \"...\"} | null",
  "reply_key": "<same string as reply_json or null>"
}
```

Kotlin (`ChatFingerprintParser`) immediately SHA-256-hashes `tail_items` and discards the raw message text.

#### `confirm_send(trigger, text, chat_label, reply=None) -> str`

Uses Kotlin's `sdk.show_dialog(..., editable=True)` unified monochrome SwiftSlate prompt (docked `MediaImeService` anchored to `com.whatsapp:id/entry`, with `PromptOverlay` fallback) showing `trigger` / `chat_label` in the unified box header, optional `Replying to` quote strip, message preview, and top-down `Reject` (`"reject"`) → `Insert` (`"insert"`) → `Send` (`"allow"`) buttons. Returns normalized JSON `{"choice": "<id>", "text": "<edited>"}` via `sdk.dialog.parse_confirm_choice()`. (Inline editing is currently supported in the fallback overlay; the docked IME panel renders `body` read-only.)

#### `before_send() -> dict[str, Any] | None`

Captures the pre-write `com.whatsapp:id/send` button state (`view_id`, `desc`, `bounds`) as an opaque payload passed back to `click_send()` after Kotlin writes text.

#### `click_send(session_id, module_id, expected_text, pre_state=None) -> str`

Polls `com.whatsapp:id/send` (pause-aware `sdk.sleep_ms()`), waits for WhatsApp's Mic → Send `desc` flip when `pre_state` matched, and triggers `HostBridge.ctxCommitSend(owner_id, module_id, session_id, ref, expected_text)`. Returns `"sent"` on success or a short failure reason string.

#### `before_insert(origin_key, origin_kind, origin_subtitle, origin_sub_is_list, reply, budget_ms=2500) -> str`

Called by the host before inserting/sending a reply-scoped message. Accepts native typed arguments (`bool` for `origin_sub_is_list`, `int` for `budget_ms`, `dict | str | None` for `reply`). Scrolls back to find the target message and performs a swipe-to-reply gesture.

**Return values:**

| Value | Meaning |
| --- | --- |
| `"attached"` | Swipe-to-reply succeeded (or no `reply` required) |
| `"already_attached"` | Matching reply preview was already attached |
| `"context_lost"` | Active chat no longer matches `origin_key` |
| `"warn:conflict"` | A different reply preview is already attached |
| `"warn:ambiguous"` | Multiple visible rows match the target snippet |
| `"warn:no_snippet"` | `reply` had no usable snippet |
| `"warn:not_found"` | Target row not found within budget/scroll steps |
| `"warn:attach_failed"` | Gesture failed or preview did not match after swipe |

### In-Session Instance Methods (Called by Plugins on `ctx`)

- `ctx.read_messages(snap=None) -> list[sdk.Message]` — parses visible rows ordered **newest → oldest** directly into `sdk.Message` objects (with `chat`, `bounds`, `sig`, and `reply_to_message` when quoted).
- `ctx.scroll(steps=3, direction="backward") -> Iterator[sdk.Snapshot]` — scrolls `android:id/list` directly via `self.snapshot(include_ref=True)` and `node.scroll()`, using pause-aware `sdk.sleep_ms()`.
- `ctx.find_messages(query=None, *, limit=None, search_limit=50, scroll=True, regex=False, budget_ms=None) -> Iterator[sdk.Message]` — yields deduplicated `sdk.Message` objects (each tagged with `msg.index`), using one snapshot per scroll step.
- `ctx.find_message(query=None, **kwargs) -> sdk.Message | None` — convenience wrapper returning the first match or `None`.
- `ctx.reply_to(message, text, clear_input=False, mark_done=False, confirm=True)` / `msg.reply(text, ..., confirm=True)` — delegates to `self.send(..., reply=message, confirm=confirm)`, triggering `before_insert()` swipe-to-reply + preview verification before sending.

---

## Key WhatsApp View IDs

| Area | View IDs |
| --- | --- |
| Header | `com.whatsapp:id/conversation_contact`, `com.whatsapp:id/conversation_contact_name`, `com.whatsapp:id/conversation_contact_status` |
| Photo | `com.whatsapp:id/conversation_contact_photo`, `com.whatsapp:id/contact_photo_view` |
| List & rows | `android:id/list`, `com.whatsapp:id/conversation_row_*` |
| Message text & meta | `com.whatsapp:id/message_text`, `com.whatsapp:id/sticker_image`, `com.whatsapp:id/name_in_group_tv`, `com.whatsapp:id/date`, `com.whatsapp:id/status` |
| Quoted reply | `com.whatsapp:id/bubble_quoted_message_frame`, `com.whatsapp:id/quoted_title`, `com.whatsapp:id/quoted_text`, `com.whatsapp:id/quoted_preview_cancel` |
| Composer & Send | `com.whatsapp:id/entry`, `com.whatsapp:id/send` |
