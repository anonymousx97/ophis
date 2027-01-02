# DOM Helpers (`sdk.dom`)

Source: [`app/src/main/python/sdk/dom.py`](../../app/src/main/python/sdk/dom.py)

Shared, dependency-free accessibility-tree helpers for app adapters under `adapters/<package>.py`.

## Functions

- `normalize_text(raw: str | None) -> str | None` — normalizes narrow/non-breaking spaces, collapses whitespace, and returns `None` when blank.
- `index_by_ref(nodes: list[Any]) -> dict[int, Any]` — builds a `ref -> node` dictionary.
- `walk_ancestors(node: Any, by_ref: dict[int, Any], max_steps: int = 64) -> Iterator[int]` — yields ancestor `ref` IDs upward from `node.parent`.
- `is_descendant(node: Any, ancestor_ref: int | None, by_ref: dict[int, Any]) -> bool` — checks whether `ancestor_ref` is an ancestor of `node`.
- `is_inside_any(node: Any, ancestor_refs: set[int], by_ref: dict[int, Any]) -> bool` — checks whether any ref in `ancestor_refs` is an ancestor of `node`.
- `find_owning_row(node: Any, by_ref: dict[int, Any], row_ref_to_idx: dict[int, int]) -> int | None` — returns the index of the nearest ancestor row containing `node`.
- `find_by_id(nodes: list[Any], view_id: str) -> Any | None` — returns the first node matching `view_id`.
- `first_text(nodes: list[Any], view_id: str, attr: str = "text", fallback: str | None = None) -> str | None` — returns normalized text from the first matching node with optional fallback attribute.
- `collect_descendants(nodes: list[Any], ancestor_ref: int, by_ref: dict[int, Any]) -> list[Any]` — returns all descendants of `ancestor_ref`.
