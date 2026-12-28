from __future__ import annotations

import json
from pathlib import Path
import shutil

from sdk import dispatcher, loader

BUILTINS_DIR = Path(__file__).resolve().parents[2] / "app" / "src" / "main" / "python" / "builtins"


def test_all_builtins_load_and_execute_smoke(fake_bridge, tmp_path: Path):
    for py_file in sorted(BUILTINS_DIR.glob("*.py")):
        shutil.copy2(py_file, tmp_path / "builtins" / py_file.name)

    res = json.loads(loader.reload_all("."))
    assert res["ok"] is True
    assert res["errors"] == {}
    assert len(res["builtins"]) == 9

    by_cmd = {t["cmd"]: t["cmd_id"] for t in res["triggers"]}
    for expected in ("ping", "undo", "copy", "cut", "paste", "replace", "dump", "py", "now"):
        assert expected in by_cmd
    assert "fg" not in by_cmd
    assert "jobs" not in by_cmd

    ping_out = json.loads(
        dispatcher.dispatch_command(by_cmd["ping"], json.dumps({"id": "b1", "cmd": "ping", "text": "", "package": "com.whatsapp"}))
    )
    assert ping_out["ok"] is True
    assert any(c[0] == "ctxInsert" and "pong" in c[1][1] for c in fake_bridge.calls)

    exec_out = json.loads(
        dispatcher.dispatch_command(
            by_cmd["py"],
            json.dumps({"id": "b2", "cmd": "py", "text": "2 + 3", "package": "com.whatsapp", "chat": {"key": "c1"}}),
        )
    )
    assert exec_out["ok"] is True
    assert any(c[0] == "ctxInsert" and "5" in c[1][1] for c in fake_bridge.calls)
