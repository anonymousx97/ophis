from __future__ import annotations

import asyncio
import json

import sdk
from sdk import dispatcher


def test_on_share_registration_index_and_dispatch():
    dispatcher.clear_all()
    with dispatcher.registration_scope("sticker_mod", False):
        session = sdk.app.session("*")

        @session.on_share("image/*")
        async def handle_image(item):
            return f"sticker:{item.display_name}:{item.mime_type}"

    index = dispatcher.build_index(".")
    assert index["shares"] == {"sticker_mod": ["image/*"]}

    payload = json.dumps(
        {"mem_id": "m1", "mime_type": "image/png", "display_name": "pic.png", "size_bytes": 123}
    )
    res = json.loads(asyncio.run(dispatcher.dispatch_share("sticker_mod", payload)))
    assert res == {"ok": True, "returned": "sticker:pic.png:image/png"}

    mismatch = json.dumps(
        {"mem_id": "m2", "mime_type": "application/pdf", "display_name": "doc.pdf", "size_bytes": 456}
    )
    res_miss = json.loads(asyncio.run(dispatcher.dispatch_share("sticker_mod", mismatch)))
    assert res_miss["ok"] is False
    assert res_miss["code"] == "missing_handler"
