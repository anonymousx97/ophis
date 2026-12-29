# AGENTS.md

## Repo Purpose
Minimal, offline-first, sandboxed **Python 3.13 Accessibility bot** (fork of SwiftSlate) powered by Chaquopy `17.2.0` (`arm64-v8a`), with Magisk-style hot-loadable flat `.py` plugins, app-agnostic session fingerprinting, editable Python app adapters, RAM-first media handling, REPL console, and optional loopback Dev Mode.

## Code Structure
- `app/src/main/java/com/anonymousx97/ophis/`
  - `py/` — `PythonHost.kt` (shared CPython 3.13 lifecycle, `filesDir/python/` bootstrap, APK `sdk/` fallback, REPL, no global Kotlin lock) and `HostBridge.kt` (Kotlin guardrail gateway enforcing Global Pause, Allowlist, `isPassword`, and `ownerId` ref buckets).
  - `module/` — `ModuleConfig.kt` (models, templates, conflict detection), `ModuleHeaderParser.kt`, `ModuleStore.kt` (`filesDir/python/{sdk,builtins,plugins,adapters,tasks,packages}/`, SAF auto-import), `ModuleOverridesStore.kt`, `ModuleRuntime.kt`, `ModulesDocumentsProvider.kt` (SAF).
  - `device/` — `DeviceController.kt` (built-in Android volume/ringer/DND/brightness/timeout/auto-rotate/torch/battery/network controls).
  - `task/` — `TaskSchedule.kt`, `TaskStore.kt` (backup-excluded `tasks.xml`), `TaskAlarmHelper.kt`, `TaskExecutor.kt`, `TaskReconciler.kt`, `TaskScheduler.kt` (`AlarmManager` + lock-free `@Volatile` event/app-transition dispatch), `TaskAlarmReceiver.kt` (boot/update/time/fire receiver with `goAsync()` timeout guard).
  - `service/` — `AssistantService.kt` (lifecycle/event shell), `ScreenBridge.kt` (per-`ownerId` node ref buckets), `ServiceBridgeHolder.kt`, `PauseTileService.kt`, `DumpTileService.kt`, `MediaNotificationListener.kt` (on-demand media-session reader), `MediaImeService.kt` (headless `commitContent` IME + transparent docked prompt host with `onComputeInsets()` touch pass-through), `CardRenderer.kt` (generic JPEG/WebP card skeleton), `CardLayerRenderer.kt` (JSON layer Canvas engine), `ContextOverlay.kt`, `PromptStyle.kt` (shared monochrome SwiftSlate palette, spec parser, `R → I → S` button ordering, input-box anchor math, snapshot focus fallback), `PromptCardBuilder.kt` (shared **Unified Box** + stacked `48dp` button card builder), `PromptOverlay.kt` (fallback frosted overlay reusing `PromptStyle`/`PromptCardBuilder`), `FloatingPillOverlay.kt`, `OverlayToast.kt`, `FocusedEditableFinder.kt`, plus `ime/` (`ImeCommon.kt`, `Sticker.kt`, `Dialog.kt`) and `assistant/` (`GestureDispatcher.kt`, `TaskEventBridge.kt`, `ImeMediaCommiter.kt`, `ScreenshotCapture.kt`, `NodeInputHelper.kt`, `TextEditor.kt`, `PythonSessionBridge.kt`, and `session/` runners: `SessionContextOps.kt`, `SessionInsertOps.kt`, `SessionSendOps.kt`, `SessionComposerOps.kt`, `ModuleCommandRunner.kt`).
  - `session/` — `AppAdapterHost.kt` (read-only / scroll+gesture-only adapter calls via `PythonHost`), `ChatFingerprint.kt`, `SessionManager.kt`, `SessionNotificationHelper.kt`, `SessionActionReceiver.kt`.
  - `manager/` — `CommandManager.kt` (`peekCommands()` / `peekTriggerPrefix()` / `peekClosingTrigger()` lock-free caches), `SecurityGuard.kt` (`@Volatile` cached Global/Commands/Tasks Pause, Allowlist, and built-in policy), `RamPolicy.kt`, `LogBuffer.kt`, `DumpBuffer.kt`, `KeyCipher.kt`, `StatsManager.kt`.
  - `mem/` — `MemStore.kt`, `InMemoryFileProvider.kt`, `BotEventBus.kt`, `ShareReceiverActivity.kt`.
  - `storage/ConfinedStorage.kt` — confined external storage helper + `resolve()` for direct streaming (blocks traversal, `Android/data`, `Android/obb`, app-private dirs).
  - `dev/DevModeServer.kt` — optional `127.0.0.1:47832` JSON loopback bridge (default OFF, 256-bit bearer token).
  - `ui/` — `DashboardScreen.kt`, `ModulesScreen.kt` (`Plugins` / `Built-ins` / optional `Adapters` tabs + Commands Pause + Allowed Apps + tab-scoped reload; dialogs under `ui/modules/`), `TasksScreen.kt` (standalone task cards, triggers, app picker, Tasks Pause; components under `ui/tasks/`), `ConsoleScreen.kt`, `SettingsScreen.kt` (tablet/landscape-constrained; Python deps under `ui/settings/`), `components/`, `processtext/`, `theme/`.
- `app/src/main/python/`
  - `sdk/` — Python SDK (`app.py`, `context.py`, `deps.py`, `device.py`, `dialog.py`, `dispatcher.py`, `errors.py`, `jobs.py`, `loader.py`, `media.py`, `notifications.py`, `screen.py`, `storage.py`, `types.py`, `_state.py`, `__init__.py`).
  - `builtins/` — bundled Python built-in commands (`exec_py.py`, `undo.py`, `copy.py`, `cut.py`, `paste.py`, `replace.py`, `ping.py`, `dump.py`, `now.py`).
  - `adapters/` — bundled editable app adapters (e.g., `com.whatsapp.py`).
- `app/src/test/java/com/anonymousx97/ophis/` — JUnit/Robolectric unit tests.
- `tests/python/` — `pytest` suite testing `sdk/`, `builtins/`, and `adapters/` against a fake `HostBridge`.
- Backup-excluded prefs/data: `dev_mode.xml`, `module_overrides.xml`, `module_runtime.xml`, `tasks.xml`, and `python/`.
- See `docs/plugins.md` for full Python plugin/SDK/adapter API docs.

## Build & Test Environment (Remote CI Only)
- This repo runs lint, unit tests, `pytest tests/python/`, and APK builds on **GitHub Actions** (`lint`, `test`, `preview-apk` on feature branches).
- Do **not** delete the Gradle wrapper jar (CI needs it to run `./gradlew`).
- When verifying edits without a local Android SDK/JDK/Gradle setup, carefully check imports, Kotlin types, syntax, API 23+ guards, and XML by reading the live files directly, then summarize changes so CI can verify.

## Grounding & Anti-Hallucination Rules
- Always inspect the current repo tree and relevant files before editing. Never assume a file name, API, class, or WhatsApp view ID exists.
- Work on **one focused task** at a time. Do not jump ahead, bundle extra features, or refactor unrelated code.
- If a requirement is ambiguous or conflicts with the live codebase, stop and ask before guessing.
- Never claim a build/test succeeded unless you actually ran it and saw it pass (on this machine, state clearly that CI will verify).

## Code Style & Anti-Bloat Rules
- Keep code tiny and direct, matching the existing codebase's concise Kotlin style.
- **Target ~100–200 lines per file:** Keep files small, focused, and readable — do not exceed ~200 lines unless truly necessary. Split cohesive UI dialogs/cards, helpers, or executors into subpackages matching `ui/modules/`, `ui/settings/`, `ui/tasks/`, and `service/assistant/`.
- **No unnecessary dependencies:** Use Android built-ins (`org.json`, `HttpURLConnection`, Coroutines, AndroidX, Compose). Do not add OkHttp, Retrofit, Gson, Moshi, Ktor, Hilt, Dagger, Koin, or extra helper frameworks.
- **No speculative abstractions:** No unused interfaces, single-use wrappers, or boilerplate. Add tiny `internal` interfaces only when needed to unit-test Android-dependent logic.
- **Reuse, never duplicate (Kotlin & Python):** Before writing a helper, parser, thread factory, clipboard/stream/URI/JSON call, or error/cleanup block, search the codebase first. Never copy the same logic into two separate files — extract one shared helper and call it from both places (e.g., `readStreamBoundedBytes`, `queryDisplayName`, `parseGestureJson`, `parseActionArgsJson`, `backgroundThreadFactory`, `setClipboardText`, `sha256Hex`, `dp()`, and Python `use_scope` / error JSON helpers).
- Reuse existing UI components, theme tokens, typography/spacing helpers, overlay toast, node finder, and text-replacement logic instead of rewriting or duplicating them.
- Preserve `minSdk = 24` compatibility with explicit `Build.VERSION.SDK_INT` guards.
- Centralize preference keys alongside existing key constants, and guard preference reads on Accessibility paths with `try/catch`.
- Never log user text, transcripts, API keys, screenshots, or bearer tokens.

## Threading & Lifecycle Rules (Prevent Touch Freezes / ANRs)
- **Keep the main thread strictly non-blocking:** `AccessibilityService` callbacks (`onAccessibilityEvent`, `onServiceConnected`, `onInterrupt`), `BroadcastReceiver.onReceive()`, and Compose UI handlers must never run `SharedPreferences` scans (`prefs.all`), JSON parsing, disk I/O, cron math, `Settings.Secure` queries, `rootInActiveWindow` IPC, clipboard restore IPC, or Python calls directly.
- **Readiness gate on startup/reconnect:** Early-return on all `AccessibilityService` events and task listeners until `serviceEventsReady` / `app.isRuntimeReady` is `true` (after default sync + SDK bootstrap + `reloadAll()` + `warmIndex()` + `commandManager.warmCache()`). Never auto-spawn `TYPE_ACCESSIBILITY_OVERLAY` (e.g. `OverlayToast`) during `onServiceConnected()`.
- **Lock-free hot paths:** Read `@Volatile` immutable snapshots for trigger matching, event listeners, app-transition lookups, `SecurityGuard` pause/allowlist/built-in checks, `CommandManager.peekCommands()`, and `TaskScheduler` dispatch. Never hold a lock (such as `ModuleRuntime.stateLock` or `ScreenBridge.lock`) across disk I/O or main-thread teardown, and never fall back to disk reads on the main thread when a cache is cold.
- **Conditional listener registration:** Register `taskEventsReceiver` and `ConnectivityManager.NetworkCallback` in `TaskEventBridge` only when active jobs (including `sdk.jobs.*`) need them (or strictly `ACTION_SCREEN_OFF` when only `clearOnLock` is enabled); unregister completely when unused.
- **Debounced transitions & Doze-safe wake:** Debounce `on_launch`/`on_leave` (5 s) off-thread (`backendExecutor`), skip transitions in floating/split/DeX mode and when waking on the same `lastStablePkg`, and delay/coalesce `screen_unlock` (2.5 s, canceled on `ACTION_SCREEN_OFF`, checking `PowerManager.isInteractive`) and `network_*` flaps (2.5 s).
- **Bounded background execution:** Never use `Executors.newCachedThreadPool` or raw unbounded threads for event/alarm/receiver/DevMode bursts. Use bounded pools (`TaskExecutor`, `OphisApp.receiverExecutor`, `DevModeServer`) and always release overlap guards if submission throws `RejectedExecutionException`.
- **`BroadcastReceiver` / `goAsync()` safety:** Reuse `OphisApp.submitReceiverWork()` / `createGuardedFinish()` so every `goAsync()` callback runs off-thread with an idempotent timeout under Android's ~10s ANR limit (`AtomicBoolean`).
- **Receiver & lifecycle hygiene:** Avoid duplicate broadcast registrations (keep one `RECEIVER_EXPORTED` receiver on API 33+ for protected system broadcasts like `ACTION_SCREEN_OFF` / `ACTION_USER_PRESENT`), guard `ConnectivityManager.NetworkCallback` bodies in `try/catch`, set `isDestroyed = true` at the **top** of `onDestroy()`, reset `serviceEventsReady`/`isRuntimeReady` and clean up listeners/overlays in `onUnbind()`.
- **Async ref & clipboard cleanup:** Pass `app.backendExecutor` to `serviceBridge.detach()` and `textEditor.flushPendingClipRestore()` (and clear `screenBridge` asynchronously on allowlist/pause changes). Run pure `AccessibilityNodeInfo` / `ClipboardManager` IPC on `Dispatchers.IO`, keeping only `WindowManager` overlay ops on `Main`.
- **Time-bounded loops:** Bound schedule/search loops by elapsed time (e.g. `TaskSchedule.nextCronMs()` deadline) as well as iteration count so unsatisfiable inputs return promptly.

## Prompt Dialog UI, Strings, Boxes & Palette (Strict SwiftSlate Monochrome)
- **Single source of truth:** All confirmation prompts (both docked `service/ime/Dialog.kt` and fallback `PromptOverlay.kt`) must reuse `PromptStyle.kt` and `PromptCardBuilder.kt` — never duplicate colors, drawables, anchor math, or button styling.
- **Strictly monochrome (`Theme.kt`, zero red/green/amber accents on prompts):**
  - **Light:** card `#FCFCFC` (overlay `0xF0FCFCFC`), `surface` (unified box & `Reject` bg) `#F2F2F4`, `surfaceVariant` (quote strip & `Insert` bg) `#E8E8EA`, `outline` (card/box/divider/button border) `#D5D5DA`, `onSurface` `#1A1A1E`, `onSurfaceVariant` `#6E6E73`, `secondary` (`Reject` text) `#4A4A4F`, `primary` (`Send` bg/border) `#1A1A1E`, `onPrimary` (`Send` text) `#FCFCFC`, ripple `0x1A000000`.
  - **Dark:** card `#000000` (overlay `0xEB0D0D0D`), `surface` `#0D0D0D`, `surfaceVariant` `#1A1A1A`, `outline` `#2A2A2E`, `onSurface` `#E0E2E6`, `onSurfaceVariant` `#8A8A90`, `secondary` `#B0B3B8`, `primary` `#E0E2E6`, `onPrimary` `#000000`, ripple `0x24FFFFFF`.
  - Always call `PromptStyle.disableForceDarkIfSupported()` (`isForceDarkAllowed = false` on API 29+) so OEM force-dark never corrupts light-mode contrast.
- **Unified Box layout (no floating chip/pill headers):** Single `10dp`-radius `surface` box with a `1dp` `outline` border drawn on `foreground` (`clipToOutline = true`) containing: header row (`title` left in `onSurface` bold `11.5sp`, `subtitle` right in `onSurfaceVariant` `11.5sp`) → `1dp` divider → optional `surfaceVariant` quote strip (`2dp` `onSurfaceVariant` bar + `12sp` 2-line ellipsized `details`) → `1dp` divider → `15sp` scrollable body (`max 180dp` / `35%` screen height; inline `EditText` supported in `PromptOverlay`). Outer card uses `16dp` radius, `1dp` `outline` border, `16dp × 14dp` padding, and `12dp` gap before actions.
- **Button order & specs (`R → I → S`, top-down):** Full-width `48dp` rounded-rect (`10dp` radius) buttons stacked vertically with `8dp` gap: `Reject` (top, `surface` + `outline`, `secondary` medium text) → `Insert`/secondary (middle, `surfaceVariant` + `outline`, `onSurface` bold text) → `Send`/primary (bottom, closest to thumb, `primary` solid fill, `onPrimary` bold text). Keep strings verbatim from `specJson` (never hardcode app-specific copy like WhatsApp `"Replying to"` stripping in Kotlin).
- **Exact input-box anchoring & tablet hygiene:** Fit width and left edge directly to `anchor.left .. anchor.right` in physical screen coordinates (`Gravity.LEFT` with `@SuppressLint("RtlHardcoded")`, `minWidth = 220dp`, `sideMargin = 6dp`; never center-align anchored cards or cap them below the input width). Unanchored fallback centers at `maxWidth = 420dp`. Auto-fall back to `screenBridge.snapshot(SnapshotOptions(raw = false))` → `PromptStyle.findInputAnchorInSnapshot()` off-thread when direct focus lookup misses. Keep `5dp` clearance above `navigationBars` bottom inset (`navBottom + 5dp`) for ROMs with IME-picker/dismiss-arrow bars, use a transparent IME window background, and report exact card bounds in `MediaImeService.onComputeInsets()` (`TOUCHABLE_INSETS_REGION`).

## Security Invariants (Never Violate)
- Enforce Global Pause, App Allowlist, `isPassword` blocking/redaction, and opt-in `SEND` **in Kotlin (`HostBridge.kt`)**, never inside scripts.
- Run Python, tree snapshots, screenshots, and I/O off the main thread.
- Keep temporary media, dumps, logs, and small pending results in RAM (never `cacheDir`).
- Never auto-resume deferred actions. Kotlin-side `STRONG` chat fingerprint + Global Pause + App Allowlist + `!isPassword` + unchanged-input verification.
