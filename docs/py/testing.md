# Developer Tester Registry (`sdk.testing`)

Source: [`app/src/main/python/sdk/testing.py`](../../app/src/main/python/sdk/testing.py), [`app/src/main/java/com/anonymousx97/rei/dev/TestRegistry.kt`](../../app/src/main/java/com/anonymousx97/rei/dev/TestRegistry.kt), [`app/src/main/java/com/anonymousx97/rei/ui/settings/DevTesterDialog.kt`](../../app/src/main/java/com/anonymousx97/rei/ui/settings/DevTesterDialog.kt)

Manual-only self-registering test harness for SDK modules, plugins, and adapters. Decorated functions **never** run on import, boot, or reload — they execute only when triggered from **Settings → Developer → Developer tools → Open Developer Tester** (collapsed by default).

## `@sdk.testing.register()`

Registers a sync or async callable with an optional argument schema (`bool`, `int`, `str`, `choice`) rendered dynamically as switches, text fields, or filter chips in the Tester UI.

```python
@sdk.testing.register(
    "overlay.preset",
    group="Overlay",
    title="Draw overlay preset",
    args={
        "preset": {"type": "choice", "choices": ["pill", "banner", "card", "chips", "quick_replies"], "default": "card"},
        "v": {"type": "choice", "choices": ["top", "center", "bottom", "input", "above_input", "below_input"], "default": "above_input"},
        "title": {"type": "str", "default": "Overlay Test"},
        "duration_ms": {"type": "int", "default": 2500},
    },
)
async def _test_overlay_preset(preset: str, v: str, title: str, duration_ms: int) -> dict[str, Any]:
    handle = await sdk.overlay.draw(preset=preset, title=title, anchor={"v": v, "h": "center"}, duration_ms=duration_ms)
    return {"overlay_id": handle.id}
```

## Registry Functions

- `list_tests() -> list[dict[str, Any]]`: returns metadata dicts (`id`, `source`, `group`, `title`, `args`).
- `list_tests_json() -> str`: JSON wrapper exposed to Kotlin via `rei_rpc.py` (`list_tests`).
- `coerce_args(schema, raw_args) -> dict[str, Any]`: validates & coerces `bool`, `int`, `str`, and `choice` values.
- `async run_test_json(test_id: str, args_json: str = "{}") -> str`: runs the registered callable inside a `CallScope(owner_id=f"test:{test_id}", module_id="sdk.testing")` and returns `{"ok": true, "id": ..., "result": ...}` or `{"ok": false, "error": ...}`.
- `clear_tests() -> None`: clears registered entries (used by unit tests).

## Built-In Registered Self-Tests

- **Python (`sdk/`)**: `overlay.can_draw`, `overlay.preset` (`sdk/overlay.py`), `notif.sample` (`sdk/notifications.py`), `dialog.sample` (`sdk/dialog.py`), `context.types_check` (`sdk/context.py`).
- **Kotlin (`TestRegistry.kt`)**: `kt.overlay_toast` (dummy input rect presets + simulate overlay OFF toggle), `kt.action_drawer`, `kt.mem_breakdown`, `kt.rate_limiter`.
