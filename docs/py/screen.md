# Screen & Input (`sdk.screen`)

Source: [`app/src/main/python/sdk/screen.py`](../../app/src/main/python/sdk/screen.py)
---

Captures Accessibility node hierarchies (password fields redacted to `"[REDACTED]"` with no `ref` in Kotlin), dumps snapshots to RAM, and locates nodes by predicate or dict query.

## `snapshot`

Captures the active window as a flat list (`nodes`) or nested tree (`root`).

```python
async def snapshot(
    raw: bool = False,                     # True -> include hidden/unlabeled nodes
    tree: bool = False,                    # True -> populate .root with nested .children; False -> flat .nodes
    max_nodes: int = 600,                  # clamped to 1..1500 in Kotlin
    max_depth: int = 40,                   # clamped to host max depth
    expected_package: str | None = None,   # None -> scope.expected_package; rejects mismatched foreground app
    include_ref: bool = True,              # True -> include .ref and flat .parent for node actions
) -> Snapshot:
    snap = await sdk.snapshot(max_nodes=800, include_ref=True)
    tree_snap = await sdk.snapshot(raw=True, tree=True, expected_package="com.whatsapp")
```

## `parse_snapshot`

Converts a raw snapshot dict (from JSON or `meta["dump"]`) into a `Snapshot` dataclass, or `None` if invalid.

```python
def parse_snapshot(
    data: dict[str, Any] | None,  # {"package", "truncated", "count", "nodes" | "root"}
) -> Snapshot | None:
    snap = sdk.screen.parse_snapshot(raw_dict)
```

## `dump`

Captures the active screen into Kotlin's 500-line RAM `DumpBuffer` (visible in **Console → Dumps**) and returns the node count.

```python
async def dump() -> int:  # captured node count
    count = await sdk.dump()
```

## `find`

Finds the first matching `Node` in `snap` (or takes a fresh `snapshot()` if omitted).

```python
# Dict query (exact Node attributes + *_contains + "class")
async def find(
    query: dict[str, Any] | Callable[[Node], bool],  # keys: any Node field, "class", "longClickable", "text_contains", "desc_contains", "id_contains"
    snap: Snapshot | None = None,                    # None -> captures a fresh snapshot()
) -> Node | None:
    btn = await sdk.find({"desc_contains": "More options", "clickable": True}, snap=snap)

# Predicate callable query
async def find(
    query: dict[str, Any] | Callable[[Node], bool],
    snap: Snapshot | None = None,
) -> Node | None:
    entry = await sdk.find(lambda n: n.editable and n.visible and not n.password)
```

## `wait_for`

Polls `find(query)` using pause-aware `sleep_ms()` until a node matches or raises `WaitTimeout`.

```python
async def wait_for(
    query: dict[str, Any] | Callable[[Node], bool],  # same format as find()
    timeout_ms: int = 1000,                          # max wait duration in ms
    interval_ms: int = 100,                          # poll interval in ms (min 25 ms)
) -> Node:                                           # raises WaitTimeout or ServicePaused
    btn = await sdk.wait_for({"id": "com.example:id/send", "enabled": True}, timeout_ms=2500, interval_ms=100)
```

## `Snapshot`

Container dataclass returned by `sdk.snapshot()` and `ctx.snapshot()`.

```python
@dataclass
class Snapshot:
    package: str | None = None       # foreground window package
    truncated: bool = False          # True if max_nodes or max_depth cut off nodes
    count: int = 0                   # total encoded node count
    nodes: list[Node] | None = None  # populated when tree=False
    root: Node | None = None         # populated when tree=True
```

## `Node`

Accessibility node dataclass with convenience `click()` and `scroll()` helpers bound to its `ref`.

```python
@dataclass
class Node:
    depth: int = 0
    ref: int | None = None           # ephemeral handle for node_action() (None for redacted/no-ref nodes)
    parent: int | None = None        # parent ref (flat mode with include_ref=True)
    id: str | None = None            # Android view resource id (e.g. "com.whatsapp:id/entry")
    cls: str | None = None           # Android class name (JSON key "class")
    pkg: str | None = None           # node package (only encoded when different from snapshot package)
    text: str | None = None
    desc: str | None = None          # contentDescription
    hint: str | None = None          # hintText
    bounds: Bounds = Bounds()
    actions: list[int] = []          # supported sdk.ACTIONS integer IDs
    clickable: bool = False
    long_clickable: bool = False     # also accepts JSON key "longClickable"
    editable: bool = False
    scrollable: bool = False
    focusable: bool = False
    focused: bool = False
    checkable: bool = False
    checked: bool = False
    selected: bool = False
    password: bool = False
    enabled: bool = True
    visible: bool = True
    children: list[Node] = []        # populated when tree=True

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> Node:
        node = Node.from_dict(raw_node_dict)

    def has_action(
        self,
        action_id: int,              # sdk.ACTIONS.* constant
    ) -> bool:
        can_scroll = node.has_action(sdk.ACTIONS.SCROLL_BACKWARD)

    async def click(self) -> bool:   # False if self.ref is None
        await node.click()

    async def scroll(
        self,
        direction: str = "forward",  # "backward" | "up" | "prev" -> SCROLL_BACKWARD; else SCROLL_FORWARD
    ) -> bool:
        await node.scroll("backward")
```
---

Accessibility node actions, global navigation actions, touch gestures, API 30+ screenshots, and pause-aware async sleeps.

## `ACTIONS` & `GLOBAL`

`IntEnum` constants matching Android `AccessibilityNodeInfo` and `AccessibilityService` action IDs.

```python
class ACTIONS(IntEnum):
    FOCUS = 1
    CLEAR_FOCUS = 2
    SELECT = 4
    CLEAR_SELECTION = 8
    CLICK = 16
    LONG_CLICK = 32
    ACCESSIBILITY_FOCUS = 64
    CLEAR_ACCESSIBILITY_FOCUS = 128
    SCROLL_FORWARD = 4096            # allowed in adapter_mode
    SCROLL_BACKWARD = 8192           # allowed in adapter_mode
    COPY = 16384
    PASTE = 32768
    CUT = 65536
    SET_SELECTION = 131072
    EXPAND = 262144
    COLLAPSE = 524288
    DISMISS = 1048576
    SET_TEXT = 2097152

class GLOBAL(IntEnum):
    BACK = 1
    HOME = 2
    RECENTS = 3
    NOTIFICATIONS = 4
    QUICK_SETTINGS = 5
    POWER_DIALOG = 6
    TOGGLE_SPLIT_SCREEN = 7
    LOCK_SCREEN = 8
    TAKE_SCREENSHOT = 9
    DISMISS_NOTIFICATION_SHADE = 15
```

## `node_action` & `global_action`

Performs an action on a live node `ref` (in `adapter_mode`, only `SCROLL_FORWARD`/`SCROLL_BACKWARD` are permitted by Kotlin) or a system-wide global action. Blocked in read-only adapter hooks.

```python
async def node_action(
    ref: int,                           # Node.ref (> 0) from current owner's snapshot
    action_id: int,                     # sdk.ACTIONS.* int
    args: dict[str, Any] | None = None, # optional Android action Bundle args
) -> bool:
    await sdk.node_action(node.ref, sdk.ACTIONS.CLICK)
    await sdk.node_action(node.ref, sdk.ACTIONS.SET_TEXT, {"ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE": "hi"})

async def global_action(
    action_id: int,                     # sdk.GLOBAL.* int
) -> bool:
    await sdk.global_action(sdk.GLOBAL.BACK)
```

## `gesture`, `tap`, `long_press` & `swipe`

Dispatches synthetic touch gestures off the main thread. Aborted immediately if Global Pause turns ON. Blocked in read-only adapter hooks.

```python
async def gesture(
    strokes: list[list[list[float | int]]],  # list of strokes; each stroke is [[x, y], ...]
    duration_ms: int = 100,                  # stroke duration in ms
) -> bool:
    await sdk.gesture([[[100, 500], [500, 500]]], duration_ms=220)

async def tap(
    x: float,
    y: float,
    duration_ms: int = 50,
) -> bool:
    await sdk.tap(540, 1200, duration_ms=50)

async def long_press(
    x: float,
    y: float,
    duration_ms: int = 600,
) -> bool:
    await sdk.long_press(540, 1200, duration_ms=600)

async def swipe(
    x1: float,
    y1: float,
    x2: float,
    y2: float,
    duration_ms: int = 300,
) -> bool:
    await sdk.swipe(200, 1200, 800, 1200, duration_ms=250)
```

## `screenshot`

Captures the screen (API 30+; optional crop bounds) straight into RAM `MemStore` and returns its `mem_id`. Blocked in read-only adapter hooks.

```python
async def screenshot(
    bounds: Bounds | dict[str, int] | None = None,  # None = full screen; or {"left", "top", "right", "bottom"}
    quality: int = 80,                              # clamped to 30..95 in Kotlin
) -> str:                                           # MemStore mem_id
    full_id = await sdk.screenshot(quality=80)
    crop_id = await sdk.screenshot(bounds=ctx.chat.photo_bounds, quality=85)
```

## `sleep_ms` & `sleep`

Pause-aware async sleeps backed by an `asyncio.Event` (0% CPU). Immediately raise `ServicePaused` if Global Pause activates during the sleep.

```python
async def sleep_ms(
    ms: float,       # values <= 0 return immediately
) -> None:
    await sdk.sleep_ms(250)

async def sleep(
    seconds: float,  # values <= 0 return immediately
) -> None:
    await sdk.sleep(1.5)
```
