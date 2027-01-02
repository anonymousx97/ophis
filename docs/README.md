# Rei API Documentation

Per-file reference for Rei's Python 3.13 SDK (`docs/py/`), bundled WhatsApp adapter, and Kotlin `HostBridge` / `:python` RPC boundary (`docs/kt/`). Every doc under `docs/py/` maps **1-to-1** to its source file in `app/src/main/python/`.

---

## Table of Contents

- [Python API (`docs/py/`) — 1-to-1 by Source File](#python-api-docspy--1-to-1-by-source-file)
- [Kotlin Bridge & RPC (`docs/kt/`)](#kotlin-bridge--rpc-docskt)
- [Python ↔ Kotlin Bridge Map](#python--kotlin-bridge-map)
- [Plugin & Task Metadata Globals](#plugin--task-metadata-globals)
- [Security Invariants](#security-invariants)

---

## Python API (`docs/py/`) — 1-to-1 by Source File

| Doc | Source File | Key Exports |
| --- | --- | --- |
| [`py/app.md`](py/app.md) | `sdk/app.py` | `init`, `to_thread`, `App`, `Session` (`cmd`, `on`, `on_share`) |
| [`py/context.md`](py/context.md) | `sdk/context.py` | `Context`, `NotifyHandle`, `DisplayHandle`, `toast` |
| [`py/types.md`](py/types.md) | `sdk/types.py` | `Command`, `ContextMatch`, `Bounds`, `Chat`, `Message`, `Event`, `ShareItem`, `MemEntry`, `StorageEntry` |
| [`py/errors.md`](py/errors.md) | `sdk/errors.py` | `SdkError` & subclasses, `make_error`, `raise_for_error` |
| [`py/overlay.md`](py/overlay.md) | `sdk/overlay.py` | `sdk.overlay.draw` (`input`/`above_input`/`below_input` anchors), `OverlayAction`, `OverlayHandle`, `can_draw`, `dismiss`, `dispatch_callback` |
| [`py/dialog.md`](py/dialog.md) | `sdk/dialog.py` | `DialogButton`, `show_dialog`, `default_confirm_send`, `parse_confirm_choice`, `format_reply_details` |
| [`py/notifications.md`](py/notifications.md) | `sdk/notifications.py` | `NotificationButton`, `show_notification`, `NotificationHandle`, `clear_callbacks`, `dispatch_callback` |
| [`py/screen.md`](py/screen.md) | `sdk/screen.py` | `snapshot`, `parse_snapshot`, `dump`, `find`, `wait_for`, `Snapshot`, `Node`, `ACTIONS`, `GLOBAL`, `node_action`, `global_action`, `gesture`, `tap`, `long_press`, `swipe`, `screenshot`, `sleep_ms`, `sleep` |
| [`py/media.md`](py/media.md) | `sdk/media.py` | `MemClient` (`info`, `list`, `delete`, `share_uri`, `share`, `render_card`, `render_layers`), `now_playing`, `commit_media`, `ClipboardClient` |
| [`py/device.md`](py/device.md) | `sdk/device.py` | `DeviceClient` (volume, ringer, DND, brightness, timeout, auto-rotate, flashlight, battery, network) |
| [`py/storage.md`](py/storage.md) | `sdk/storage.py` | `StorageClient` (`list`, `resolve`, `read_mem`, `write_media`) |
| [`py/jobs.md`](py/jobs.md) | `sdk/jobs.py` | `JobInfo`, `JobsClient`, `jobs_summary` |
| [`py/env.md`](py/env.md) | `sdk/env.py` | `_EnvNamespace` (`get`, `keys`) |
| [`py/log.md`](py/log.md) | `sdk/log.py` | `log`, `install`, `get_logger` |
| [`py/deps.md`](py/deps.md) | `sdk/deps.py` | `install_reqs`, `preview_reqs`, `install_reqs_json`, `preview_reqs_json` |
| [`py/dispatcher.md`](py/dispatcher.md) | `sdk/dispatcher.py` | `CommandEntry`, `EventEntry`, `ShareEntry`, `registration_scope`, `register_command`, `register_event`, `register_share`, `build_index`, `dispatch_command`, `dispatch_event`, `dispatch_share` |
| [`py/dom.md`](py/dom.md) | `sdk/dom.py` | `normalize_text`, `index_by_ref`, `walk_ancestors`, `is_descendant`, `is_inside_any`, `find_owning_row`, `find_by_id`, `first_text`, `collect_descendants` |
| [`py/testing.md`](py/testing.md) | `sdk/testing.py` | `register`, `list_tests`, `list_tests_json`, `run_test_json`, `coerce_args` (manual-only Developer Tester) |
| [`py/loader.md`](py/loader.md) | `sdk/loader.py` (+ `sdk/_meta.py`) | `read_meta`, `read_meta_json`, `reload_all`, `reload_scope`, `get_error_trace`, `get_adapter_error`, `get_context_class`, `call_adapter`, `run_task` |
| [`py/state.md`](py/state.md) | `sdk/_state.py` | `CallScope`, `LeasedHandle`, `pause_event`, `configure`, `set_loop`, `set_paused`, `is_paused`, `wait_for_pause`, `use_scope`, `invoke`, `invoke_nowait`, `format_error_json` |
| [`py/callbacks.md`](py/callbacks.md) | `sdk/_callbacks.py` | `CallbackRegistry` (`get`, `copy`, `replace`, `restore`, `clear`, `clear_by_field`) |
| [`py/rei_rpc.md`](py/rei_rpc.md) | `rei_rpc.py` | `RpcBridge`, `serve`, `stop` |
| [`py/adapters/com.whatsapp.md`](py/adapters/com.whatsapp.md) | `adapters/com.whatsapp.py` | `extract_context`, `confirm_send`, `before_send`, `click_send`, `before_insert`, `WhatsAppContext` |

---

## Kotlin Bridge & RPC (`docs/kt/`)

Covers all **54** `HostBridge` RPC methods (with `*Suspend` fast-paths noted), `PythonHost` callbacks read directly by `rei_rpc.py`, and the `:python` JSON-line wire protocol.

| File | Methods |
| --- | --- |
| [`kt/status.md`](kt/status.md) | [`isPaused`](kt/status.md#L13) · [`isContextChanged`](kt/status.md#L24) · [`isPackageAllowed`](kt/status.md#L37) |
| [`kt/screen.md`](kt/screen.md) | [`snapshot`](kt/screen.md#L13) · [`nodeAction`](kt/screen.md#L33) · [`clearRefs`](kt/screen.md#L51) · [`globalAction`](kt/screen.md#L64) · [`gesture`](kt/screen.md#L78) · [`screenshot`](kt/screen.md#L93) · [`dumpScreen`](kt/screen.md#L108) |
| [`kt/mem.md`](kt/mem.md) | [`memInfo`](kt/mem.md#L13) · [`memList`](kt/mem.md#L20) · [`memDelete`](kt/mem.md#L25) · [`memShareUri`](kt/mem.md#L38) · [`memShareIntent`](kt/mem.md#L47) |
| [`kt/render.md`](kt/render.md) | [`memRenderCard`](kt/render.md#L7-L48) (preset & multi-layer Canvas spec) |
| [`kt/media_ime.md`](kt/media_ime.md) | [`nowPlaying`](kt/media_ime.md#L13) · [`imeCommitMedia`](kt/media_ime.md#L28) / [`imeCommitMediaSuspend`](kt/media_ime.md#L39) · [`clipboardSet`](kt/media_ime.md#L56) / [`clipboardSetSuspend`](kt/media_ime.md#L64) · [`clipboardLast`](kt/media_ime.md#L73) |
| [`kt/storage.md`](kt/storage.md) | [`storageList`](kt/storage.md#L13) · [`storageResolve`](kt/storage.md#L27) · [`storageReadMem`](kt/storage.md#L41) · [`storageWriteMedia`](kt/storage.md#L56) |
| [`kt/ctx_actions.md`](kt/ctx_actions.md) | [`ctxIsSameChat`](kt/ctx_actions.md#L13) · [`ctxInsert`](kt/ctx_actions.md#L27) / [`ctxInsertSuspend`](kt/ctx_actions.md#L37) · [`ctxSend`](kt/ctx_actions.md#L54) / [`ctxSendSuspend`](kt/ctx_actions.md#L66) · [`ctxCommitSend`](kt/ctx_actions.md#L85) / [`ctxCommitSendSuspend`](kt/ctx_actions.md#L95) · [`ctxNotify`](kt/ctx_actions.md#L112) / [`ctxNotifySuspend`](kt/ctx_actions.md#L123) · [`ctxClearInput`](kt/ctx_actions.md#L141) · [`ctxSetText`](kt/ctx_actions.md#L146) · [`ctxPaste`](kt/ctx_actions.md#L156) · [`ctxUndo`](kt/ctx_actions.md#L166) · [`ctxFg`](kt/ctx_actions.md#L175) |
| [`kt/overlay.md`](kt/overlay.md) | [`overlayDraw`](kt/overlay.md#L13) · [`overlayDismiss`](kt/overlay.md#L39) · [`overlayCanDraw`](kt/overlay.md#L46) · [`leasePing`](kt/overlay.md#L51) |
| [`kt/dialog.md`](kt/dialog.md) | [`showDialog`](kt/dialog.md#L13) / [`showDialogSuspend`](kt/dialog.md#L30) |
| [`kt/notifications.md`](kt/notifications.md) | [`showNotification`](kt/notifications.md#L13) · [`cancelNotification`](kt/notifications.md#L37) |
| [`kt/display_and_ui.md`](kt/display_and_ui.md) | [`ctxDisplay`](kt/display_and_ui.md#L13) · [`ctxDisplayHide`](kt/display_and_ui.md#L23) · [`toast`](kt/display_and_ui.md#L36) · [`logRecord`](kt/display_and_ui.md#L49) · [`jobsSummary`](kt/display_and_ui.md#L66) |
| [`kt/jobs.md`](kt/jobs.md) | [`jobSchedule`](kt/jobs.md#L13) · [`jobRunNow`](kt/jobs.md#L40) · [`jobList`](kt/jobs.md#L56) · [`jobCancel`](kt/jobs.md#L61) · [`jobSetPaused`](kt/jobs.md#L68) |
| [`kt/device.md`](kt/device.md) | [`deviceControl`](kt/device.md#L7-L62) (all 17 actions & arg schemas) |
| [`kt/env.md`](kt/env.md) | [`envGet`](kt/env.md#L13) · [`envKeys`](kt/env.md#L27) |
| [`kt/worker_host.md`](kt/worker_host.md) | [`PythonHost`](kt/worker_host.md#L7-L50) ([`setLogSinkForRpc`](kt/worker_host.md#L16), [`bootstrapSdkForRpc`](kt/worker_host.md#L23), [`reloadSdkForRpc`](kt/worker_host.md#L31), [`isUsingFallbackSdk`](kt/worker_host.md#L39), [`evalReplJson`](kt/worker_host.md#L44)) · [Wire Frame Format](kt/worker_host.md#L52-L88) |

---

## Python ↔ Kotlin Bridge Map

| Area | Python Doc | Kotlin Doc |
| --- | --- | --- |
| Status checks | [`py/context.md`](py/context.md) · [`py/state.md`](py/state.md) | [`kt/status.md`](kt/status.md) |
| Screen, nodes & input | [`py/screen.md`](py/screen.md) | [`kt/screen.md`](kt/screen.md) |
| Media, cards & clipboard | [`py/media.md`](py/media.md) | [`kt/mem.md`](kt/mem.md) · [`kt/render.md`](kt/render.md) · [`kt/media_ime.md`](kt/media_ime.md) |
| Confined external storage | [`py/storage.md`](py/storage.md) | [`kt/storage.md`](kt/storage.md) |
| Bound session composer & send | [`py/context.md`](py/context.md) · [`py/adapters/com.whatsapp.md`](py/adapters/com.whatsapp.md) | [`kt/ctx_actions.md`](kt/ctx_actions.md) |
| Custom overlays & leases | [`py/overlay.md`](py/overlay.md) · [`py/callbacks.md`](py/callbacks.md) | [`kt/overlay.md`](kt/overlay.md) |
| Confirmation dialogs | [`py/dialog.md`](py/dialog.md) | [`kt/dialog.md`](kt/dialog.md) |
| Custom notifications | [`py/notifications.md`](py/notifications.md) · [`py/callbacks.md`](py/callbacks.md) | [`kt/notifications.md`](kt/notifications.md) |
| Display pill, toast, log & summary | [`py/context.md`](py/context.md) · [`py/log.md`](py/log.md) | [`kt/display_and_ui.md`](kt/display_and_ui.md) |
| Jobs & AlarmManager tasks | [`py/jobs.md`](py/jobs.md) | [`kt/jobs.md`](kt/jobs.md) |
| Device controls | [`py/device.md`](py/device.md) | [`kt/device.md`](kt/device.md) |
| Encrypted env vars | [`py/env.md`](py/env.md) | [`kt/env.md`](kt/env.md) |
| Worker RPC & bootstrap | [`py/rei_rpc.md`](py/rei_rpc.md) · [`py/loader.md`](py/loader.md) · [`py/dispatcher.md`](py/dispatcher.md) | [`kt/worker_host.md`](kt/worker_host.md) |

---

## Plugin & Task Metadata Globals

Parsed safely via `ast.literal_eval` in [`sdk/_meta.py`](../app/src/main/python/sdk/_meta.py) (re-exported by [`sdk/loader.py`](../app/src/main/python/sdk/loader.py)) without executing module code (files > **2 MB** or containing null bytes are rejected).

| Global | Type | Default | Rules / Limits |
| --- | --- | --- | --- |
| `ID` | `str` | filename stem | `^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$`, no `..` |
| `NAME` | `str` | `ID` | Max 80 chars |
| `VERSION` | `str` | `"1.0.0"` | Max 32 chars |
| `AUTHOR` | `str` | `""` | Max 80 chars |
| `DESCRIPTION` | `str` | `""` | Max 300 chars |
| `ENABLED` | `bool` | `True` | `False` skips loading the module |
| `APPS` | `list[str]` | `[]` | Valid Android package names, max 100 (can only narrow the global Allowlist) |
| `TRIGGERS` | `list[str]` | `[]` | Non-alphanumeric prefixes (1–32 chars, no spaces), max 8 |
| `COMMANDS` | `list[str]` | `[]` | `^[A-Za-z0-9_-]{1,48}$`, max 50 |
| `REQS` | `list[str]` | `[]` | Pure-Python PyPI specs (`pkg`, `pkg==ver`, `pkg>=ver`), max 50 |
| `ENV` | `list[str]` | `[]` | `^[A-Za-z_][A-Za-z0-9_.-]{0,63}$`, max 64 (shown in the Env dialog) |
| `SCHEDULE` | `str \| dict` | `None` | 5-field cron string or `{"every"|"after"|"at"|"cron": ...}` (tasks/) |
| `EVENTS` | `list[str]` | `[]` | Task event names (max 32; see [`py/jobs.md`](py/jobs.md)) |
| `ON_LAUNCH` | `list[str]` | `[]` | Package names triggering `main(event="on_launch", package=...)`, max 50 |
| `ON_LEAVE` | `list[str]` | `[]` | Package names triggering `main(event="on_leave", package=...)`, max 50 |
| `SHARE_MIME` | `list[str]` | `[]` | MIME patterns (e.g. `["image/*", "*/*"]`, max 16) matching `ACTION_SEND` via `@s.on_share` |
| `ALLOW_MULTIPLE` | `bool` | `False` | `False` skips overlapping runs of the same `job_id` |
| `REQUIRE_CHARGING` | `bool` | `False` | Task guard: skip run when not charging |
| `REQUIRE_WIFI` | `bool` | `False` | Task guard: skip run when network is metered / disconnected |
| `MIN_BATTERY` | `int \| None` | `None` | Task guard: skip run when battery % is below `1..100` |
| `QUIET_HOURS` | `str \| None` | `None` | Task guard: `"HH:MM-HH:MM"` window (supports midnight wrap) |

---

## Security Invariants

- All safety checks run in **Kotlin (`HostBridge.kt`)**, never inside Python scripts: Global Pause, App Allowlist, `isPassword` redaction/blocking, and opt-in/verified `ctxSend`.
- `HostBridge` and `PythonHost` must stay `-keep` in [`app/proguard-rules.pro`](../app/proguard-rules.pro).
- Temporary media, dumps, logs, and pending payloads remain strictly in RAM (never `cacheDir`).
- `rei_rpc.py` stays outside `filesDir/python/sdk/` so custom SDK edits cannot break IPC or fallback.
