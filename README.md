<div align="center">

<img src="playstore-icon.png" alt="Rei icon" width="96" />

# Rei

### Offline-first, sandboxed Python 3.13 Accessibility bot for Android with Magisk-style hot-loadable plugins

Fork of [SwiftSlate](https://github.com/Musheer360/SwiftSlate) fully rebuilt by Gemini around an embedded **Python 3.13** runtime (**Chaquopy 17.2.0**, `arm64-v8a`).

</div>

---

## Key Features

- **Offline-first & private** — No AI SDKs, API keys, or telemetry. `INTERNET` is declared only for the optional **Dev Mode** loopback server (`127.0.0.1`, default `OFF`, bearer token).
- **Embedded Python 3.13 engine** — Chaquopy `17.2.0` (`arm64-v8a`) running in an isolated `:python` worker process over a full-duplex `asyncio` abstract Unix socket (`rei_rpc.py` ↔ Kotlin coroutines), with an async-first editable `sdk/` that falls back to the APK-bundled copy if custom edits fail to boot.
- **Hot-loadable `.py` plugins** — Single-file plugins with simple metadata globals (`ID`, `NAME`, `APPS`, `TRIGGERS`, `COMMANDS`, `REQS`). Edit in-app or via any SAF file manager under `python/`.
- **Session-based Python SDK** — Register commands and events with `sdk.app.session(pkg)`, `@session.cmd(...)`, and `@session.on(...)`, plus typed screen helpers, notifications, dialogs, and background jobs.
- **Standalone Tasks** — Scheduled and event-driven `.py` scripts (`cron`, `every`, `after`, `at`, system/app events) backed by `AlarmManager` so they survive Doze, process death, and reboots.
- **Editable app adapters** — Chat fingerprinting, reply handling, and Send-button lookup live in editable adapters under `adapters/<pkg>.py` (bundled: `com.whatsapp.py`).
- **RAM-first media & confined storage** — Temporary media, dumps, and logs stay in RAM (never `cacheDir`), with `ACTION_SEND` media intake, API 30+ screenshots, and path-confined external storage access.
- **Console & Dev Mode** — Live RAM log buffer (500 normal + 2000 verbose/trace lines, always captured for retroactive **Verbose** toggling), `sdk.log` bridge, highlighted loader badges and grouped trigger map, filter chips, Soft/Hard `:python` restart, screen dump viewer, and an optional loopback JSON bridge for Termux/scripts.
- **Global Pause & Quick Settings tile** — One-tap kill switch from the Dashboard or Quick Settings tile (pauses immediately even when locked; resumes behind unlock).

---

## App Tabs

| Tab | Purpose |
|---|---|
| **Dashboard** | Service status, Global Pause/Resume switch, allowlist count, and usage stats. |
| **Modules** | `Plugins`, `Built-ins`, and optional `Adapters` tabs with Commands Pause, Allowed Apps shortcut, reload, import/reset menu, and `+` FAB. |
| **Tasks** | Scheduled and event-driven Python tasks with Tasks Pause, reload, **Run**, **+ Add Trigger**, and `+` New Task FAB. |
| **Console** | RAM log buffer with retroactive **Verbose** toggle, filters, highlighted badges & trigger map, Soft/Hard `:python` restart, `Dumps` tab, `Copy`, and `Clear`. |
| **Settings** | Trigger prefix and closing trigger, App Allowlist, memory limits, unified Permissions (including Storage Access, Media Keyboard, and Display over other apps), Dev Mode (`127.0.0.1`), and log/dump controls. |

---

## Built-in Commands (default prefix `.`, closing trigger `$`)

| Command | Behavior |
|---|---|
| `.undo` | Toggle between the current and previous text in the same field. |
| `.copy` | Copy preceding text to the clipboard. |
| `.cut` | Cut preceding text to the clipboard. |
| `.paste` | Paste from the clipboard (via `ACTION_PASTE`, with internal fallback). |
| `.replace` | Replace preceding text with clipboard content. |
| `.ping` | Smoke-test trigger routing through Python (`pong! 👋`). |
| `.py` | Evaluate Python snippets via `.py [-s] <code>$`. |
| `.dump` | Save the current screen node tree JSON into the RAM dump buffer. |
| `.now` | Insert now-playing info via `.now$`, share a card via `.now -img$`, or commit a `512×512` WebP sticker via `.now -stk$` / `.now -stk2$`. |

Built-ins always run before plugin triggers.

---

## Security Invariants (Enforced in Kotlin)

- **Global Pause** immediately halts event handling, active jobs, module calls, gestures, screenshots, and writes.
- **Global App Allowlist** starts empty (explicit opt-in). Module `APPS` lists can only narrow it further.
- **`isPassword` blocking & redaction** prunes password subtrees, strips password text (`"[REDACTED]"` with no `ref`), and blocks gestures/writes on password fields.
- **No silent auto-send** — `ctx.send()` / `msg.reply()` prompts per action (`Reject` / `Insert only` / `Allow`) and re-verifies the chat fingerprint, pause state, allowlist, `!isPassword`, and unchanged input before clicking Send.
- **RAM-only temporary state & encrypted backups** — Screen dumps, logs, traces, temporary media, and pending payloads live in RAM only (never `cacheDir`). Local prefs (`dev_mode.xml`, `module_overrides.xml`, `module_runtime.xml`, `module_env.xml`, `tasks.xml`), `noBackupFilesDir/backup_tmp/`, and `python/` are excluded from Android backups. Manual Settings exports use password-protected streaming `AES-256-GCM` `.json.aes` archives (with `module_env.xml` re-encrypted under the backup password, zero plaintext on disk, and Global Pause forced ON after restore).
- **No sensitive logging** — `LogBuffer` records only metadata/lifecycle tags and explicit `print()` calls.

---

## Plugin Documentation

See [**docs/plugins.md**](docs/plugins.md) for the full guide covering:
- Flat `.py` plugin format, metadata globals, and hot reloading
- `sdk.app.session(pkg)`, `@s.cmd(...)`, `@s.on(...)`, and `ctx` helpers
- Screen, node, gesture, screenshot, clipboard, media, storage, deps, and error APIs
- Security invariants, examples, and the editable [`com.whatsapp.py`](docs/adapters/whatsapp.md) adapter

---

## Releases & Building

- **CI & releases:** GitHub Actions runs `lint`, `test`, and `pytest` automatically. Updating `version.txt` on `main` or pushing a `v*` tag signs and publishes a release APK with a `.sha256` checksum and SLSA attestation. Pull requests upload a debug-signed side-by-side `Rei Preview` APK.
- **Requirements:** `minSdk = 24` (Android 7.0+), `arm64-v8a`. Accessibility screenshots and `MANAGE_EXTERNAL_STORAGE` require API 30+ (window capture API 34+); shade dismissal and dynamic Material 3 colors require API 31+. Target-app overlays (`TYPE_APPLICATION_OVERLAY`, below Quick Settings/shade) require API 26+ and **Settings → Display over other apps**; non-interactive visuals (`ctx.display`, toasts, context scrim) fall back to system `Toast` when not granted.
- **Known OS behavior:** Android 13+ requires **App info → ⋮ → Allow restricted settings** for sideloaded accessibility services. Some banking apps restrict access while any accessibility service is enabled. Exempt Rei from battery optimization on aggressive OEM ROMs.

### Tech Stack

- Kotlin, Jetpack Compose (Material 3), Coroutines, AndroidX
- Python 3.13 via Chaquopy `17.2.0` (`arm64-v8a`)
- Android platform APIs (`org.json`, `AccessibilityService`, `DocumentsProvider`, `ContentProvider`, `SharedPreferences`) with no heavy third-party networking or DI libraries.

---

## License & Credits

Licensed under the **MIT License** — see [LICENSE](LICENSE).

Based on [**SwiftSlate**](https://github.com/Musheer360/SwiftSlate) by [**Musheer Alam**](https://github.com/Musheer360).

