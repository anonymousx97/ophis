# Callback Registry (`sdk._callbacks`)

Source: [`app/src/main/python/sdk/_callbacks.py`](../../app/src/main/python/sdk/_callbacks.py)

Small thread-safe in-RAM callback registry shared by `sdk.notifications` and `sdk.overlay`.

## `CallbackRegistry`

- `get(key: str) -> dict[str, Any] | None` — return the stored entry for `key`.
- `copy(key: str) -> dict[str, Any]` — return a shallow copy of the entry (or `{}` if missing).
- `replace(key: str, entry: dict[str, Any]) -> dict[str, Any] | None` — atomically replace `key` and return the previous entry.
- `restore(key: str, prev: dict[str, Any] | None) -> None` — restore `prev` after a failed remote update, or remove `key` if there was none.
- `clear(key: str | None = None) -> None` — remove one entry, or clear all entries when `key is None`.
- `clear_by_field(field: str, value: Any) -> None` — remove all entries where `entry.get(field) == value`.
