from __future__ import annotations

from sdk import dom
from sdk.screen import Node


def test_dom_tree_and_text_helpers():
    root = Node(ref=1, parent=None, id="list")
    row = Node(ref=2, parent=1, id="row")
    bubble = Node(ref=3, parent=2, id="bubble")
    msg = Node(ref=4, parent=3, id="msg", text="  hello\u202fworld  ")
    fallback_node = Node(ref=5, parent=2, id="img", text=None, desc="Sticker\u00a0smile")

    nodes = [root, row, bubble, msg, fallback_node]
    by_ref = dom.index_by_ref(nodes)

    assert list(dom.walk_ancestors(msg, by_ref)) == [3, 2, 1]
    assert dom.is_descendant(msg, 2, by_ref) is True
    assert dom.is_descendant(row, 3, by_ref) is False
    assert dom.is_inside_any(msg, {3, 99}, by_ref) is True
    assert dom.find_owning_row(msg, by_ref, {2: 0}) == 0
    assert dom.find_by_id(nodes, "bubble") is bubble
    assert dom.first_text(nodes, "msg") == "hello world"
    assert dom.first_text(nodes, "img", fallback="desc") == "Sticker smile"
    assert [n.ref for n in dom.collect_descendants(nodes, 2, by_ref)] == [3, 4, 5]
    assert dom.normalize_text("   \u00a0 ") is None
