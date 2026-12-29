"""Bundled app adapter for WhatsApp (com.whatsapp).

Seeded into `filesDir/python/adapters/com.whatsapp.py` on first use and editable via SAF.
Delete or tap Reset in Modules UI to restore this default.

Security notes enforced by Kotlin HostBridge & sdk.loader:
- extract_context() and before_send() run read-only.
- before_insert() may only scroll (SCROLL_BACKWARD / SCROLL_FORWARD) and perform host-gated swipes.
- click_send() performs WhatsApp's Mic -> Send wait loop and triggers HostBridge.ctxCommitSend(),
  which re-verifies Pause, Allowlist, opt-in SEND, STRONG chat match, !isPassword, and unchanged input.
- reply_to() / Message.reply() always routes through HostBridge.ctxSend (opt-in SEND required).
"""

from __future__ import annotations

import json
import re
import time
from collections.abc import Iterator
from dataclasses import dataclass
from typing import Any

import sdk
from sdk import _state
from sdk.errors import ActionFailed, SdkError, ServicePaused

PKG = "com.whatsapp"
ID_HEADER_CONTAINER = "com.whatsapp:id/conversation_contact"
ID_HEADER_NAME = "com.whatsapp:id/conversation_contact_name"
ID_HEADER_STATUS = "com.whatsapp:id/conversation_contact_status"
ID_CONTACT_PHOTO = "com.whatsapp:id/conversation_contact_photo"
ID_CONTACT_PHOTO_VIEW = "com.whatsapp:id/contact_photo_view"
ID_COORDINATOR = "com.whatsapp:id/coordinator"
ID_LIST = "android:id/list"
ID_ROW_PREFIX = "com.whatsapp:id/conversation_row_"
ID_NAME_IN_GROUP = "com.whatsapp:id/name_in_group_tv"
ID_MESSAGE_TEXT = "com.whatsapp:id/message_text"
ID_STICKER_IMAGE = "com.whatsapp:id/sticker_image"
ID_DATE = "com.whatsapp:id/date"
ID_STATUS = "com.whatsapp:id/status"
ID_QUOTED_BUBBLE = "com.whatsapp:id/bubble_quoted_message_frame"
ID_QUOTED_CANCEL = "com.whatsapp:id/quoted_preview_cancel"
ID_QUOTED_TITLE = "com.whatsapp:id/quoted_title"
ID_QUOTED_TEXT = "com.whatsapp:id/quoted_text"
ID_INPUT_ENTRY = "com.whatsapp:id/entry"
ID_SEND = "com.whatsapp:id/send"

TAIL_COUNT = 3
MAX_TITLE_CHARS = 120
MAX_SNIPPET_CHARS = 240
MAX_SCROLL_STEPS = 8
MAX_SCROLL_BUDGET_MS = 3000
SCROLL_SETTLE_MS = 300
VERIFY_DELAY_MS = 350
SWIPE_DURATION_MS = 220
MAX_GESTURE_COORD = 16384
SEND_INITIAL_DELAY_MS = 120
SEND_POLL_MS = 80
SEND_UNCHANGED_SETTLE_MS = 300
SEND_WAIT_MS = 800

_SPACE_RE = re.compile(r"\s+")


@dataclass
class _Row:
    ref: int | None
    bounds: sdk.Bounds
    sender: str | None
    body: str | None
    time: str | None
    has_status: bool
    kind: str | None
    quoted_sender: str | None
    quoted_body: str | None
    sig: str


@dataclass
class _ChatState:
    chat: sdk.Chat
    tail_items: list[str]
    input_view_id: str
    reply_meta: dict[str, str | None] | None
    list_node: sdk.Node | None
    rows: list[_Row]


def _norm(raw: str | None) -> str | None:
    if not isinstance(raw, str):
        return None
    cleaned = raw.replace("\u202f", " ").replace("\u00a0", " ")
    cleaned = _SPACE_RE.sub(" ", cleaned).strip()
    return cleaned or None


def _take(raw: str | None, max_chars: int) -> str | None:
    text = _norm(raw)
    if text is None:
        return None
    return text[:max_chars]


def _is_descendant(node: sdk.Node, ancestor_ref: int | None, by_ref: dict[int, sdk.Node]) -> bool:
    if ancestor_ref is None:
        return False
    cur = node.parent
    steps = 0
    while cur is not None and steps < 64:
        if cur == ancestor_ref:
            return True
        parent = by_ref.get(cur)
        cur = parent.parent if parent is not None else None
        steps += 1
    return False


def _find_owning_row(
    node: sdk.Node,
    by_ref: dict[int, sdk.Node],
    row_ref_to_idx: dict[int, int],
) -> int | None:
    cur = node.parent
    steps = 0
    while cur is not None and steps < 64:
        idx = row_ref_to_idx.get(cur)
        if idx is not None:
            return idx
        parent = by_ref.get(cur)
        cur = parent.parent if parent is not None else None
        steps += 1
    return None


def _parse_rows(
    nodes: list[sdk.Node],
    row_nodes: list[sdk.Node],
    by_ref: dict[int, sdk.Node],
) -> list[_Row]:
    if not row_nodes:
        return []
    row_ref_to_idx = {r.ref: i for i, r in enumerate(row_nodes) if r.ref is not None}
    children_by_row: list[list[sdk.Node]] = [[] for _ in row_nodes]

    for node in nodes:
        if node.id and node.id.startswith(ID_ROW_PREFIX):
            continue
        owner = _find_owning_row(node, by_ref, row_ref_to_idx)
        if owner is not None:
            children_by_row[owner].append(node)

    parsed: list[_Row] = []
    for row, descendants in zip(row_nodes, children_by_row):
        bubble_refs = [d.ref for d in descendants if d.id == ID_QUOTED_BUBBLE and d.ref is not None]
        sender: str | None = None
        body: str | None = None
        sticker_desc: str | None = None
        date_txt: str | None = None
        has_status = False
        quoted_sender: str | None = None
        quoted_body: str | None = None

        for d in descendants:
            in_bubble = any(_is_descendant(d, b_ref, by_ref) for b_ref in bubble_refs)
            if d.id == ID_NAME_IN_GROUP and not in_bubble and sender is None:
                sender = _norm(d.text)
            elif d.id == ID_MESSAGE_TEXT and not in_bubble and body is None:
                body = _norm(d.text)
            elif d.id == ID_STICKER_IMAGE and not in_bubble and sticker_desc is None:
                sticker_desc = _norm(d.desc)
            elif d.id == ID_DATE and not in_bubble and date_txt is None:
                date_txt = _norm(d.text)
            elif d.id == ID_STATUS and not in_bubble:
                has_status = True
            elif d.id == ID_QUOTED_TITLE and in_bubble and quoted_sender is None:
                quoted_sender = _norm(d.text or d.desc)
            elif d.id == ID_QUOTED_TEXT and in_bubble and quoted_body is None:
                quoted_body = _norm(d.text or d.desc)

        row_kind = row.id[len(ID_ROW_PREFIX) :] if (row.id and row.id.startswith(ID_ROW_PREFIX)) else ""
        primary_body = body or sticker_desc
        sig = "\x1f".join(
            [
                row_kind,
                sender or "",
                primary_body or "",
                quoted_sender or "",
                quoted_body or "",
                date_txt or "",
            ]
        )
        parsed.append(
            _Row(
                ref=row.ref,
                bounds=row.bounds,
                sender=sender,
                body=primary_body,
                time=date_txt,
                has_status=has_status,
                kind=row_kind or None,
                quoted_sender=quoted_sender,
                quoted_body=quoted_body,
                sig=sig,
            )
        )
    return parsed


def _resolve_senders(rows: list[_Row], is_group: bool, header_title: str | None) -> list[str | None]:
    """Resolve incoming senders forward (oldest -> newest) for consecutive group bubbles."""
    resolved: list[str | None] = []
    last_incoming: str | None = None
    for row in rows:
        if row.has_status:
            last_incoming = None
            resolved.append("me")
        elif not is_group:
            resolved.append(row.sender or header_title)
        elif row.sender is not None:
            last_incoming = row.sender
            resolved.append(row.sender)
        elif row.time is None:
            last_incoming = None
            resolved.append(None)
        else:
            resolved.append(last_incoming)
    return resolved


def _find_unique_row(
    rows: list[_Row],
    reply_sender: str | None,
    reply_snippet: str | None,
    reply_time: str | None,
    is_group: bool,
    header_title: str | None,
) -> tuple[str, _Row | None]:
    snippet = _norm(reply_snippet)
    if not snippet:
        return "not_found", None
    sender = _norm(reply_sender)
    target_time = _norm(reply_time)
    norm_header = _norm(header_title) if (not is_group and header_title) else None

    resolved_senders = _resolve_senders(rows, is_group, header_title)
    matched_incoming: list[_Row] = []
    matched_other: list[_Row] = []

    for row, row_sender in zip(rows, resolved_senders):
        if row.body != snippet:
            continue
        if target_time is not None and row.time != target_time:
            continue
        if is_group:
            if row.has_status:
                matched_other.append(row)
            elif sender is not None and row_sender == sender:
                matched_incoming.append(row)
        elif norm_header is not None and sender is not None:
            if (sender == norm_header and not row.has_status) or row.has_status:
                matched_other.append(row)
        else:
            matched_other.append(row)

    candidates = matched_incoming if (is_group and matched_incoming) else matched_other
    if not candidates:
        return "not_found", None
    if len(candidates) == 1:
        return "unique", candidates[0]
    return "ambiguous", None


def _matches_preview(exp_sender: str | None, exp_snippet: str | None, actual: dict[str, Any] | None) -> bool:
    if not actual:
        return False
    es, as_ = _norm(exp_snippet), _norm(actual.get("snippet"))
    eo, ao = _norm(exp_sender), _norm(actual.get("sender"))
    if es is None and eo is None:
        return False
    if es != as_:
        return False
    if eo is not None and eo != ao:
        return False
    return True


def _parse_state(snap: sdk.Snapshot | None) -> _ChatState | None:
    if snap is None or snap.package != PKG or not snap.nodes:
        return None

    nodes = snap.nodes
    by_ref = {n.ref: n for n in nodes if n.ref is not None}
    header_ref: int | None = None
    list_node: sdk.Node | None = None
    coord_ref: int | None = None
    pfp_node: sdk.Node | None = None
    pfp_fallback: sdk.Node | None = None

    for n in nodes:
        if n.id == ID_HEADER_CONTAINER and header_ref is None:
            header_ref = n.ref
        elif n.id == ID_LIST and list_node is None:
            list_node = n
        elif n.id == ID_COORDINATOR and coord_ref is None:
            coord_ref = n.ref
        elif n.id == ID_CONTACT_PHOTO and pfp_node is None:
            pfp_node = n
        elif n.id == ID_CONTACT_PHOTO_VIEW and pfp_fallback is None:
            pfp_fallback = n

    header_title: str | None = None
    subtitle: str | None = None
    for n in nodes:
        if header_ref is not None and not _is_descendant(n, header_ref, by_ref):
            continue
        if n.id == ID_HEADER_NAME and header_title is None:
            header_title = _take(n.text, MAX_TITLE_CHARS)
        elif n.id == ID_HEADER_STATUS and subtitle is None:
            subtitle = _take(n.text, MAX_TITLE_CHARS)

    list_ref = list_node.ref if list_node is not None else None
    row_nodes: list[sdk.Node] = []
    if list_node is not None:
        for n in nodes:
            if not (n.id and n.id.startswith(ID_ROW_PREFIX)):
                continue
            if list_ref is not None and n.parent is not None:
                if n.parent == list_ref:
                    row_nodes.append(n)
            elif list_ref is not None:
                if _is_descendant(n, list_ref, by_ref):
                    row_nodes.append(n)
            elif n.depth == list_node.depth + 1:
                row_nodes.append(n)

    rows = _parse_rows(nodes, row_nodes, by_ref)
    sub_is_list = subtitle is not None and "," in subtitle
    is_group = any(r.sender is not None for r in rows) or sub_is_list
    kind = "group" if is_group else ("dm" if (header_title is not None and list_node is not None) else None)

    bubble_refs = [n.ref for n in nodes if n.id == ID_QUOTED_BUBBLE and n.ref is not None]

    def outside_list_and_bubbles(node: sdk.Node) -> bool:
        if list_ref is not None and _is_descendant(node, list_ref, by_ref):
            return False
        return not any(_is_descendant(node, b_ref, by_ref) for b_ref in bubble_refs)

    cancel_node = next((n for n in nodes if n.id == ID_QUOTED_CANCEL and outside_list_and_bubbles(n)), None)
    reply_meta: dict[str, str | None] | None = None
    if cancel_node is not None:
        preview_parent = cancel_node.parent if cancel_node.parent is not None else coord_ref
        r_sender: str | None = None
        r_snippet: str | None = None
        for n in nodes:
            if not outside_list_and_bubbles(n):
                continue
            if preview_parent is not None and n.parent is not None and n.parent != preview_parent:
                continue
            if n.id == ID_QUOTED_TITLE and r_sender is None:
                r_sender = _take(n.text or n.desc, MAX_TITLE_CHARS)
            elif n.id == ID_QUOTED_TEXT and r_snippet is None:
                r_snippet = _take(n.text or n.desc, MAX_SNIPPET_CHARS)
        if r_sender is not None or r_snippet is not None:
            status, hit = _find_unique_row(rows, r_sender, r_snippet, None, kind == "group", header_title)
            reply_meta = {
                "sender": r_sender,
                "snippet": r_snippet,
                "time": hit.time if (status == "unique" and hit is not None and hit.time) else None,
            }

    photo = pfp_node or pfp_fallback
    photo_bounds = photo.bounds if (photo is not None and photo.bounds.is_valid()) else None
    chat = sdk.Chat(
        package=PKG,
        key=header_title,
        kind=kind,
        subtitle=subtitle,
        subtitle_is_list=sub_is_list,
        structured=(header_title is not None or list_node is not None),
        has_pfp=photo_bounds is not None,
        photo_bounds=photo_bounds,
    )
    tail_items = [r.sig for r in rows[-TAIL_COUNT:]]

    return _ChatState(
        chat=chat,
        tail_items=tail_items,
        input_view_id=ID_INPUT_ENTRY,
        reply_meta=reply_meta,
        list_node=list_node,
        rows=rows,
    )


def _capture_state() -> _ChatState | None:
    try:
        snap = sdk.snapshot(raw=False, tree=False)
    except SdkError:
        return None
    return _parse_state(snap)


def _same_chat(origin_key: str | None, state: _ChatState | None) -> bool:
    return bool(state and state.chat.structured and origin_key and state.chat.key == origin_key)


def _compute_swipe(
    row_bounds: sdk.Bounds | None,
    list_bounds: sdk.Bounds | None,
) -> list[list[list[float]]] | None:
    if row_bounds is None or not row_bounds.is_valid():
        return None
    top, bottom = row_bounds.top, row_bounds.bottom
    if list_bounds is not None and list_bounds.is_valid():
        top = max(top, list_bounds.top)
        bottom = min(bottom, list_bounds.bottom)
    width = row_bounds.width
    if width < 120 or (bottom - top) < 24:
        return None
    y = (top + bottom) / 2.0
    start_x = row_bounds.left + width * 0.22
    drag = max(120.0, min(560.0, width * 0.35))
    end_x = min(start_x + drag, row_bounds.right - width * 0.08)
    if end_x - start_x < 80:
        return None
    if start_x < 0 or end_x > MAX_GESTURE_COORD or y < 0 or y > MAX_GESTURE_COORD:
        return None
    return [[[start_x, y], [end_x, y]]]


def _content_sig(snap: sdk.Snapshot) -> str:
    nodes = snap.nodes or []
    list_idx = next((i for i, n in enumerate(nodes) if n.id == ID_LIST), -1)
    relevant = nodes[list_idx + 1 :] if list_idx >= 0 else nodes
    return "|".join(f"{n.text or ''}:{n.bounds.top}:{n.bounds.bottom}" for n in relevant[:24])


def _top_key(rows: list[_Row]) -> str | None:
    if not rows or not rows[0].bounds.is_valid():
        return None
    first = rows[0]
    return f"{first.sig}|{first.bounds.top}|{first.bounds.bottom}"


def _rows_to_messages(
    state: _ChatState,
    *,
    chat: sdk.Chat | None = None,
    ctx: sdk.Context | None = None,
) -> list[sdk.Message]:
    target_chat = chat or state.chat
    resolved_senders = _resolve_senders(state.rows, state.chat.kind == "group", state.chat.key)
    out: list[sdk.Message] = []
    for row, sender in zip(reversed(state.rows), reversed(resolved_senders)):
        body = row.body or ""
        quoted: sdk.Message | None = None
        if row.quoted_body or row.quoted_sender:
            q_text = row.quoted_body or ""
            quoted = sdk.Message(
                text=q_text,
                input=q_text,
                sender=row.quoted_sender,
                chat=target_chat,
                _ctx=ctx,
            )
        out.append(
            sdk.Message(
                text=body,
                input=body,
                sender=sender,
                time=row.time,
                is_me=row.has_status,
                kind=row.kind,
                chat=target_chat,
                reply_to_message=quoted,
                bounds=row.bounds if row.bounds.is_valid() else None,
                sig=row.sig,
                _ctx=ctx,
            )
        )
    return out


class WhatsAppContext(sdk.Context):
    """WhatsApp-specific Context subclass with direct single-hop reads & scrolling."""

    @staticmethod
    def extract_context() -> dict[str, Any] | None:
        state = _capture_state()
        if state is None:
            return None
        reply_json = json.dumps(state.reply_meta, ensure_ascii=False) if state.reply_meta is not None else None
        photo_bounds = state.chat.photo_bounds
        return {
            "structured": state.chat.structured,
            "key": state.chat.key,
            "kind": state.chat.kind,
            "subtitle": state.chat.subtitle,
            "subtitle_is_list": state.chat.subtitle_is_list,
            "tail_items": state.tail_items,
            "region_bounds": photo_bounds.to_dict() if photo_bounds is not None else None,
            "input_view_id": state.input_view_id,
            "reply_json": reply_json,
            "reply_key": reply_json,
        }

    @staticmethod
    def _find_send_node() -> sdk.Node | None:
        try:
            snap = sdk.snapshot(raw=False, tree=False, max_nodes=1500)
        except SdkError:
            return None
        if snap.package != PKG or not snap.nodes:
            return None
        for n in snap.nodes:
            if n.id == ID_SEND and n.visible and n.clickable and n.enabled and not n.password:
                return n
        return None

    @staticmethod
    def confirm_send(
        trigger: str,
        text: str,
        chat_label: str,
        reply: dict[str, Any] | str | None = None,
    ) -> str:
        """Show WhatsApp-formatted send confirmation via Kotlin's generic PromptOverlay."""
        details = None
        if isinstance(reply, str) and reply:
            try:
                reply_obj = json.loads(reply)
            except Exception:
                reply_obj = None
        else:
            reply_obj = reply if isinstance(reply, dict) else None
        if isinstance(reply_obj, dict):
            snippet = _norm(reply_obj.get("snippet") or reply_obj.get("text"))
            sender = _norm(reply_obj.get("sender") or reply_obj.get("from_user"))
            if snippet:
                details = f"Replying to {sender}: {snippet[:120]}" if sender else f"Replying to: {snippet[:120]}"

        raw = sdk.show_dialog(
            title=f"{trigger} wants to send",
            subtitle=f"Chat: {chat_label}" if chat_label else "WhatsApp",
            body=text,
            details=details,
            editable=True,
            timeout_ms=60_000,
            buttons=[
                sdk.DialogButton("Reject", id="reject"),
                sdk.DialogButton("Insert", id="insert"),
                sdk.DialogButton("Send", id="allow", primary=True),
            ],
        )
        from sdk.dialog import parse_confirm_choice

        return parse_confirm_choice(raw, text)

    @staticmethod
    def before_send() -> dict[str, Any] | None:
        """Capture pre-write action button state (e.g. Mic vs Send) before Kotlin writes text."""
        node = WhatsAppContext._find_send_node()
        if node is None:
            return None
        return {"view_id": node.id, "desc": node.desc, "bounds": node.bounds.to_dict()}

    @staticmethod
    def click_send(
        session_id: str,
        module_id: str,
        expected_text: str,
        pre_state: dict[str, Any] | str | None = None,
    ) -> str:
        """Wait for WhatsApp's Mic -> Send transition and commit click through HostBridge.ctxCommitSend."""
        if isinstance(pre_state, str):
            try:
                pre_hint = json.loads(pre_state) if pre_state else None
            except Exception:
                pre_hint = None
        else:
            pre_hint = pre_state if isinstance(pre_state, dict) else None

        start_ms = time.monotonic() * 1000.0
        unchanged_deadline = start_ms + SEND_UNCHANGED_SETTLE_MS
        wait_deadline = start_ms + SEND_WAIT_MS
        first_attempt = True
        last_reason = "no_send_button"
        scope = _state.get_scope()

        while True:
            try:
                sdk.sleep_ms(SEND_INITIAL_DELAY_MS if first_attempt else SEND_POLL_MS)
            except ServicePaused:
                return "paused"
            first_attempt = False

            node = WhatsAppContext._find_send_node()
            if node is None or node.ref is None:
                last_reason = "no_send_button"
            else:
                now_ms = time.monotonic() * 1000.0
                unchanged_from_empty = (
                    bool(expected_text)
                    and pre_hint is not None
                    and pre_hint.get("desc") is not None
                    and node.id == pre_hint.get("view_id")
                    and node.desc == pre_hint.get("desc")
                    and now_ms < unchanged_deadline
                )
                if unchanged_from_empty:
                    last_reason = "send_button_unchanged"
                else:
                    try:
                        _state.invoke(
                            "ctxCommitSend",
                            scope.owner_id,
                            module_id,
                            session_id,
                            int(node.ref),
                            expected_text,
                            action="click_send",
                        )
                        return "sent"
                    except SdkError as exc:
                        if exc.code in (
                            "paused",
                            "app_not_allowed",
                            "send_not_enabled",
                            "context_mismatch",
                            "input_changed",
                            "service_disconnected",
                        ):
                            return exc.reason or exc.code
                        last_reason = exc.reason or exc.code

            if (time.monotonic() * 1000.0) >= wait_deadline:
                return last_reason

    @staticmethod
    def before_insert(
        origin_key: str,
        origin_kind: str,
        origin_subtitle: str,
        origin_sub_is_list: bool | str,
        reply: dict[str, Any] | str | None,
        budget_ms: int | str = 2500,
    ) -> str:
        if isinstance(reply, str):
            try:
                reply_obj = json.loads(reply) if reply else None
            except Exception:
                return "attached"
        else:
            reply_obj = reply
        if not isinstance(reply_obj, dict):
            return "attached"

        r_sender = _norm(reply_obj.get("sender"))
        r_snippet = _norm(reply_obj.get("snippet"))
        r_time = _norm(reply_obj.get("time"))
        ok_key = _norm(origin_key)
        ok_kind = _norm(origin_kind)
        try:
            budget = int(budget_ms)
        except (TypeError, ValueError):
            budget = 2500
        budget = max(0, min(MAX_SCROLL_BUDGET_MS, budget))

        state = _capture_state()
        if not _same_chat(ok_key, state):
            return "context_lost"
        if state.reply_meta is not None:
            return "already_attached" if _matches_preview(r_sender, r_snippet, state.reply_meta) else "warn:conflict"
        if not r_snippet:
            return "warn:no_snippet"

        elapsed_ms = 0
        scrolls = 0
        prev_top = _top_key(state.rows)

        while True:
            if not _same_chat(ok_key, state):
                return "context_lost"
            if state.reply_meta is not None:
                return (
                    "already_attached" if _matches_preview(r_sender, r_snippet, state.reply_meta) else "warn:conflict"
                )

            status, matched_row = _find_unique_row(state.rows, r_sender, r_snippet, r_time, ok_kind == "group", ok_key)
            if status == "ambiguous":
                return "warn:ambiguous"
            if status == "unique" and matched_row is not None:
                swipe = _compute_swipe(
                    matched_row.bounds,
                    state.list_node.bounds if state.list_node is not None else None,
                )
                if swipe is not None:
                    try:
                        swiped = sdk.gesture(swipe, duration_ms=SWIPE_DURATION_MS)
                    except SdkError:
                        return "warn:attach_failed"
                    if not swiped:
                        return "warn:attach_failed"
                    sdk.sleep_ms(VERIFY_DELAY_MS)
                    verify = _capture_state()
                    if not _same_chat(ok_key, verify):
                        return "context_lost"
                    if verify and _matches_preview(r_sender, r_snippet, verify.reply_meta):
                        return "attached"
                    return "warn:attach_failed"

            if scrolls >= MAX_SCROLL_STEPS or elapsed_ms >= budget:
                return "warn:not_found"
            list_node = state.list_node
            if (
                list_node is None
                or not list_node.scrollable
                or list_node.ref is None
                or not list_node.has_action(sdk.ACTIONS.SCROLL_BACKWARD)
            ):
                return "warn:not_found"
            try:
                scrolled = list_node.scroll("backward")
            except SdkError:
                return "warn:not_found"
            if not scrolled:
                return "warn:not_found"

            scrolls += 1
            sdk.sleep_ms(SCROLL_SETTLE_MS)
            elapsed_ms += SCROLL_SETTLE_MS
            state = _capture_state()
            if not _same_chat(ok_key, state):
                return "context_lost"

            new_top = _top_key(state.rows)
            if new_top is None or new_top == prev_top:
                if elapsed_ms < budget:
                    sdk.sleep_ms(SCROLL_SETTLE_MS)
                    elapsed_ms += SCROLL_SETTLE_MS
                    state = _capture_state()
                    if not _same_chat(ok_key, state):
                        return "context_lost"
                    new_top = _top_key(state.rows)
            if new_top is None or new_top == prev_top:
                return "warn:not_found"
            prev_top = new_top

    def read_messages(self, snap: sdk.Snapshot | None = None) -> list[sdk.Message]:
        current = snap if snap is not None else self.snapshot(raw=False, tree=False, include_ref=True)
        state = _parse_state(current)
        if state is None:
            return []
        return _rows_to_messages(state, chat=self.chat, ctx=self)

    def scroll(self, steps: int = 3, direction: str = "backward") -> Iterator[sdk.Snapshot]:
        infinite = steps == -1
        max_steps = None if infinite else max(1, int(steps))
        norm_dir = "forward" if direction in ("forward", "down", "next") else "backward"
        prev_snap: sdk.Snapshot | None = None
        step = 0

        while max_steps is None or step < max_steps:
            if self.paused or self.context_changed:
                return
            step += 1
            if prev_snap is None:
                prev_snap = self.snapshot(raw=False, tree=False, include_ref=True)
                yield prev_snap
                continue

            list_node = next(
                (n for n in (prev_snap.nodes or []) if n.id == ID_LIST and n.scrollable and n.ref is not None),
                None,
            )
            if list_node is None or not list_node.scroll(norm_dir):
                return
            sdk.sleep_ms(SCROLL_SETTLE_MS)
            if self.paused or self.context_changed:
                return
            next_snap = self.snapshot(raw=False, tree=False, include_ref=True)
            if _content_sig(next_snap) == _content_sig(prev_snap):
                return
            prev_snap = next_snap
            yield next_snap

    def find_messages(
        self,
        query: str | None = None,
        *,
        limit: int | None = None,
        search_limit: int = 50,
        scroll: bool = True,
        regex: bool = False,
        budget_ms: int | None = None,
    ) -> Iterator[sdk.Message]:
        pattern = re.compile(query) if (regex and query) else None
        max_matches = limit if (isinstance(limit, int) and limit > 0) else None
        max_scanned = None if search_limit == -1 else max(0, int(search_limit))
        deadline = (time.monotonic() + budget_ms / 1000.0) if (budget_ms and budget_ms > 0) else None

        def matches(msg: sdk.Message) -> bool:
            if not query:
                return True
            return bool(pattern.search(msg.text)) if pattern is not None else (query in msg.text)

        seen: set[str] = set()
        scanned = 0
        matched = 0
        pages: Iterator[sdk.Snapshot] = (
            self.scroll(steps=-1, direction="backward")
            if scroll
            else iter((self.snapshot(raw=False, tree=False, include_ref=True),))
        )

        for snap in pages:
            if max_matches is not None and matched >= max_matches:
                return
            if max_scanned is not None and scanned >= max_scanned:
                return
            if self.paused or self.context_changed:
                return
            if deadline is not None and time.monotonic() >= deadline:
                return

            for msg in self.read_messages(snap):
                if max_scanned is not None and scanned >= max_scanned:
                    return
                sig = msg.sig or f"{msg.sender or ''}\x1f{msg.text}\x1f{msg.time or ''}"
                if sig in seen:
                    continue
                seen.add(sig)
                scanned += 1
                if not matches(msg):
                    continue
                matched += 1
                msg.index = matched
                yield msg
                if max_matches is not None and matched >= max_matches:
                    return

    def reply_to(
        self,
        message: sdk.Message,
        text: str,
        clear_input: bool = False,
        mark_done: bool = False,
        confirm: bool = True,
    ) -> Any:
        if not message.text:
            raise ActionFailed(action="reply", cmd=self.cmd, chat=self.chat, reason="invalid_reply")
        # Delegates through HostBridge.ctxSend so Pause, Allowlist, STRONG chat match,
        # optional confirmation dialog, and before_insert() swipe-to-reply are enforced in Kotlin.
        return self.send(text, clear_input=clear_input, mark_done=mark_done, reply=message, confirm=confirm)


CONTEXT_CLASS = WhatsAppContext
