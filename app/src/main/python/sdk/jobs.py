from __future__ import annotations

import json
from dataclasses import dataclass
from typing import Any

from . import _state


@dataclass(frozen=True)
class JobInfo:
    id: str
    task_id: str
    kind: str
    value: str
    enabled: bool = True
    paused: bool = False
    next_run_at: int | None = None
    last_run_at: int | None = None
    run_count: int = 0
    last_error: str | None = None
    source: str = "plugin"

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> JobInfo:
        return cls(
            id=str(data.get("id") or ""),
            task_id=str(data.get("task_id") or ""),
            kind=str(data.get("kind") or ""),
            value=str(data.get("value") or ""),
            enabled=bool(data.get("enabled", True)),
            paused=bool(data.get("paused", False)),
            next_run_at=int(data["next_run_at"]) if isinstance(data.get("next_run_at"), (int, float)) else None,
            last_run_at=int(data["last_run_at"]) if isinstance(data.get("last_run_at"), (int, float)) else None,
            run_count=int(data.get("run_count") or 0),
            last_error=str(data["last_error"]) if data.get("last_error") else None,
            source=str(data.get("source") or "plugin"),
        )


def _dump_json_args(args: tuple[Any, ...] | list[Any], kwargs: dict[str, Any] | None) -> tuple[str, str]:
    if not isinstance(args, (list, tuple)):
        raise TypeError("args must be a list or tuple")
    kw = kwargs if kwargs is not None else {}
    if not isinstance(kw, dict):
        raise TypeError("kwargs must be a dict")
    # Fail fast if non-JSON-serializable objects (closures, live ctx, etc.) are passed.
    args_json = json.dumps(list(args), ensure_ascii=False)
    kwargs_json = json.dumps(kw, ensure_ascii=False)
    return args_json, kwargs_json


class JobsClient:
    """Client for Kotlin's reboot-safe AlarmManager task scheduler (`filesDir/python/tasks/`)."""

    async def schedule(
        self,
        task_id: str,
        *,
        args: tuple[Any, ...] | list[Any] = (),
        kwargs: dict[str, Any] | None = None,
        every_s: int | None = None,
        after_s: int | None = None,
        at: float | None = None,
        cron: str | None = None,
        event: str | None = None,
        on_launch: str | None = None,
        on_leave: str | None = None,
        allow_multiple: bool = False,
        id: str | None = None,
    ) -> str:
        clean_task = str(task_id or "").strip()
        if not clean_task:
            raise ValueError("task_id must be a non-empty string")
        raw_modes = {
            "every": str(int(every_s)) if every_s is not None else None,
            "after": str(int(after_s)) if after_s is not None else None,
            "at": str(float(at)) if at is not None else None,
            "cron": str(cron).strip() if cron is not None else None,
            "event": str(event).strip() if event is not None else None,
            "on_launch": str(on_launch).strip() if on_launch is not None else None,
            "on_leave": str(on_leave).strip() if on_leave is not None else None,
        }
        chosen = [(k, v) for k, v in raw_modes.items() if v is not None]
        if len(chosen) != 1 or not chosen[0][1]:
            raise ValueError("Provide exactly one of every_s, after_s, at, cron, event, on_launch, or on_leave")
        kind, value = chosen[0]
        if kind == "every" and int(value) <= 0:
            raise ValueError("every_s must be positive")
        if kind == "after" and int(value) <= 0:
            raise ValueError("after_s must be positive")

        args_json, kwargs_json = _dump_json_args(args, kwargs)
        spec: dict[str, Any] = {
            "task_id": clean_task,
            "kind": kind,
            "value": value,
            "args_json": args_json,
            "kwargs_json": kwargs_json,
            "allow_multiple": bool(allow_multiple),
        }
        if id:
            spec["id"] = str(id).strip()
        scope = _state.get_scope()
        return str(
            await _state.invoke(
                "jobSchedule",
                scope.module_id,
                json.dumps(spec, ensure_ascii=False),
                action="jobs.schedule",
                check_paused=True,
            )
        )

    async def run(self, task_id: str, *args: Any, **kwargs: Any) -> bool:
        clean_task = str(task_id or "").strip()
        if not clean_task:
            raise ValueError("task_id must be a non-empty string")
        args_json, kwargs_json = _dump_json_args(args, kwargs)
        scope = _state.get_scope()
        return bool(
            await _state.invoke(
                "jobRunNow",
                scope.module_id,
                clean_task,
                args_json,
                kwargs_json,
                action="jobs.run",
                check_paused=True,
            )
        )

    async def list(self) -> list[JobInfo]:
        raw = await _state.invoke("jobList", action="jobs.list") or []
        return [JobInfo.from_dict(item) for item in raw if isinstance(item, dict)]

    async def cancel(self, job_id: str) -> bool:
        return bool(await _state.invoke("jobCancel", str(job_id), action="jobs.cancel"))

    async def pause(self, job_id: str) -> bool:
        return bool(await _state.invoke("jobSetPaused", str(job_id), True, action="jobs.pause"))

    async def resume(self, job_id: str) -> bool:
        return bool(await _state.invoke("jobSetPaused", str(job_id), False, action="jobs.resume"))


jobs = JobsClient()
