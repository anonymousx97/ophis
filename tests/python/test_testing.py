"""Unit tests for the manual-only sdk.testing registry."""

from __future__ import annotations

import asyncio
import json

from sdk import testing


def test_register_does_not_execute_and_lists_metadata():
    testing.clear_tests()
    ran = []

    @testing.register(
        "demo.sync",
        group="Demo",
        title="Demo sync test",
        args={
            "flag": {"type": "bool", "default": True},
            "count": {"type": "int", "default": 2},
            "mode": {"type": "choice", "choices": ["fast", "slow"], "default": "fast"},
        },
    )
    def _demo(flag: bool, count: int, mode: str):
        ran.append((flag, count, mode))
        return {"flag": flag, "count": count, "mode": mode}

    assert ran == []
    listed = json.loads(testing.list_tests_json())
    assert listed["ok"] is True
    assert len(listed["tests"]) == 1
    meta = listed["tests"][0]
    assert meta["id"] == "demo.sync"
    assert meta["group"] == "Demo"
    assert meta["source"] == "python"
    assert meta["args"]["mode"]["choices"] == ["fast", "slow"]


def test_run_test_coerces_args_and_validates_choices():
    testing.clear_tests()

    @testing.register(
        "demo.async",
        group="Demo",
        args={
            "n": {"type": "int", "default": 1},
            "ok": {"type": "bool", "default": False},
            "kind": {"type": "choice", "choices": ["a", "b"], "default": "a"},
        },
    )
    async def _demo(n: int, ok: bool, kind: str):
        return f"{n}:{ok}:{kind}"

    res = json.loads(asyncio.run(testing.run_test_json("demo.async", json.dumps({"n": "7", "ok": "true", "kind": "b"}))))
    assert res == {"ok": True, "id": "demo.async", "result": "7:True:b"}

    bad = json.loads(asyncio.run(testing.run_test_json("demo.async", json.dumps({"kind": "invalid"}))))
    assert bad["ok"] is False
    assert "must be one of" in bad["error"]

    missing = json.loads(asyncio.run(testing.run_test_json("demo.missing", "{}")))
    assert missing["ok"] is False
