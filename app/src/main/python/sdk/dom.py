"""Shared DOM / accessibility-tree helpers for app adapters."""

from __future__ import annotations

import re
from collections.abc import Iterator
from typing import Any

_SPACE_RE = re.compile(r"\s+")


def normalize_text(raw: str | None) -> str | None:
    """Normalize NBSP/narrow spaces and collapse whitespace; return None when blank."""
    if not isinstance(raw, str):
        return None
    cleaned = raw.replace("\u202f", " ").replace("\u00a0", " ")
    cleaned = _SPACE_RE.sub(" ", cleaned).strip()
    return cleaned or None


def index_by_ref(nodes: list[Any]) -> dict[int, Any]:
    """Build a `ref -> node` lookup dictionary for nodes with a non-None `ref`."""
    return {node.ref: node for node in nodes if getattr(node, "ref", None) is not None}


def walk_ancestors(node: Any, by_ref: dict[int, Any], max_steps: int = 64) -> Iterator[int]:
    """Yield ancestor node `ref` IDs walking upward from `node.parent`."""
    cur = getattr(node, "parent", None)
    for _ in range(max_steps):
        if cur is None:
            return
        yield cur
        parent = by_ref.get(cur)
        cur = getattr(parent, "parent", None) if parent is not None else None


def is_descendant(node: Any, ancestor_ref: int | None, by_ref: dict[int, Any]) -> bool:
    """Return True if `ancestor_ref` appears among `node`'s ancestors."""
    if ancestor_ref is None:
        return False
    for ref in walk_ancestors(node, by_ref):
        if ref == ancestor_ref:
            return True
    return False


def is_inside_any(node: Any, ancestor_refs: set[int], by_ref: dict[int, Any]) -> bool:
    """Return True if any ref in `ancestor_refs` appears among `node`'s ancestors."""
    if not ancestor_refs:
        return False
    for ref in walk_ancestors(node, by_ref):
        if ref in ancestor_refs:
            return True
    return False


def find_owning_row(
    node: Any,
    by_ref: dict[int, Any],
    row_ref_to_idx: dict[int, int],
) -> int | None:
    """Return the index of the nearest ancestor row containing `node`, or None."""
    for ref in walk_ancestors(node, by_ref):
        if ref in row_ref_to_idx:
            return row_ref_to_idx[ref]
    return None


def find_by_id(nodes: list[Any], view_id: str) -> Any | None:
    """Return the first node whose `.id` equals `view_id`, or None."""
    for node in nodes:
        if getattr(node, "id", None) == view_id:
            return node
    return None


def first_text(
    nodes: list[Any],
    view_id: str,
    attr: str = "text",
    fallback: str | None = None,
) -> str | None:
    """Return normalized text from the first node matching `view_id`, with optional fallback attr."""
    node = find_by_id(nodes, view_id)
    if node is None:
        return None
    value = getattr(node, attr, None)
    if value is None and fallback is not None:
        value = getattr(node, fallback, None)
    return normalize_text(value)


def collect_descendants(nodes: list[Any], ancestor_ref: int, by_ref: dict[int, Any]) -> list[Any]:
    """Return all nodes in `nodes` that descend from `ancestor_ref`."""
    return [node for node in nodes if is_descendant(node, ancestor_ref, by_ref)]
