"""Bundled-only asyncio abstract Unix socket RPC client for the :python worker process.

Lives outside filesDir/python/sdk/ so custom SDK edits can never break IPC or bundled
SDK fallback. Connects directly to p1's LocalServerSocket (\\x00<socket_name>), verifies
peer UID via SO_PEERCRED, and multiplexes full-duplex JSON-line frames on a single
asyncio event loop with zero per-waiter OS threads.
"""

from __future__ import annotations

import asyncio
import json
import os
import socket
import struct
import threading
import traceback
from typing import Any

MAX_FRAME_BYTES = 16 * 1024 * 1024
DEFAULT_TIMEOUT_S = 120.0
_SO_PEERCRED = getattr(socket, "SO_PEERCRED", 17)


def _err_json(code: str, reason: str = "") -> str:
    return json.dumps({"ok": False, "code": code, "reason": reason or code}, ensure_ascii=False)


class RpcBridge:
    """Async HostBridge proxy passed to sdk.init(), replacing RemoteHostBridge.kt."""

    def __init__(self, client: _RpcClient) -> None:
        self._client = client
        self._paused_cache: bool | None = None

    def set_paused_cache(self, paused: bool) -> None:
        self._paused_cache = bool(paused)

    @property
    def paused_cache(self) -> bool | None:
        return self._paused_cache

    def call_nowait(self, method: str, *args: Any) -> None:
        self._client.call_nowait("host", [method, list(args)])

    async def call_bool(self, method: str, *args: Any, default: bool = False) -> bool:
        res = await self._client.call("host", [method, list(args)])
        if res.get("ok") and res.get("d") is not None:
            return bool(res["d"])
        return default

    async def call(self, method: str, *args: Any, timeout_s: float = DEFAULT_TIMEOUT_S) -> str:
        res = await self._client.call("host", [method, list(args)], timeout_s=timeout_s)
        if not res.get("ok"):
            code = str(res.get("e") or "worker_died")
            mapped = "paused" if code == "paused" else "worker_died"
            return _err_json(mapped, code)
        data = res.get("d")
        if data is None:
            return _err_json("action_failed", "empty_response")
        return data if isinstance(data, str) else json.dumps(data, ensure_ascii=False)

    async def is_paused(self) -> bool:
        if self._paused_cache is not None:
            return self._paused_cache
        return await self.call_bool("isPaused", default=True)

    async def is_context_changed(self, session_id: str) -> bool:
        return await self.call_bool("isContextChanged", session_id, default=True)

    async def is_package_allowed(self, module_id: str | None, package_name: str | None) -> bool:
        return await self.call_bool("isPackageAllowed", module_id, package_name, default=False)

    # Convenience no-wait wrappers matching existing fire-and-forget bridge calls.
    def clearRefs(self, owner_id: str) -> None:
        self.call_nowait("clearRefs", owner_id)

    def toast(self, message: str) -> None:
        self.call_nowait("toast", message)

    def logRecord(self, tag: str, level: str, message: str, verbose: bool, trace: str | None = None) -> None:
        self.call_nowait("logRecord", tag, level, message, bool(verbose), trace)

    def ctxWorking(self, session_id: str, label: str) -> None:
        self.call_nowait("ctxWorking", session_id, label)

    def ctxStopWorking(self, session_id: str) -> None:
        self.call_nowait("ctxStopWorking", session_id)


class _RpcClient:
    def __init__(
        self,
        loop: asyncio.AbstractEventLoop,
        reader: asyncio.StreamReader,
        writer: asyncio.StreamWriter,
        host: Any,
    ) -> None:
        self._loop = loop
        self._reader = reader
        self._writer = writer
        self._host = host
        self._next_id = 1
        self._pending: dict[int, asyncio.Future[dict[str, Any]]] = {}
        self._tasks: set[asyncio.Task[Any]] = set()
        self._write_queue: asyncio.Queue[bytes | None] = asyncio.Queue()
        self._closed = False
        self.bridge = RpcBridge(self)

    def _enqueue_frame(self, payload: dict[str, Any]) -> None:
        if self._closed:
            return
        raw = (json.dumps(payload, ensure_ascii=False, separators=(",", ":")) + "\n").encode("utf-8")
        self._write_queue.put_nowait(raw)

    def call_nowait(self, method: str, args: list[Any]) -> None:
        if self._closed:
            return
        frame = {"t": "req", "id": 0, "m": method, "a": args}
        try:
            running = asyncio.get_running_loop()
        except RuntimeError:
            running = None
        if running is self._loop:
            self._enqueue_frame(frame)
        else:
            try:
                self._loop.call_soon_threadsafe(self._enqueue_frame, frame)
            except RuntimeError:
                pass

    def emit_log(self, tag: str, msg: str, verbose: bool = False) -> None:
        self.call_nowait("log", [str(tag), str(msg), bool(verbose)])

    async def call(self, method: str, args: list[Any], timeout_s: float = DEFAULT_TIMEOUT_S) -> dict[str, Any]:
        if self._closed:
            return {"t": "res", "ok": False, "e": "worker_died"}
        req_id = self._next_id
        self._next_id += 1
        fut: asyncio.Future[dict[str, Any]] = self._loop.create_future()
        self._pending[req_id] = fut
        self._enqueue_frame({"t": "req", "id": req_id, "m": method, "a": args})
        try:
            return await asyncio.wait_for(fut, timeout=timeout_s)
        except asyncio.TimeoutError:
            self._pending.pop(req_id, None)
            return {"t": "res", "ok": False, "e": "rpc_timeout"}
        except asyncio.CancelledError:
            self._pending.pop(req_id, None)
            raise

    def fail_all_pending(self, code: str) -> None:
        err = {"t": "res", "ok": False, "e": code}
        for req_id, fut in list(self._pending.items()):
            self._pending.pop(req_id, None)
            if not fut.done():
                fut.set_result(err)

    async def _writer_loop(self) -> None:
        try:
            while True:
                data = await self._write_queue.get()
                if data is None:
                    break
                self._writer.write(data)
                await self._writer.drain()
        except Exception:
            pass
        finally:
            self.close()

    async def _reader_loop(self) -> None:
        try:
            while not self._closed:
                line = await self._reader.readline()
                if not line:
                    break
                text = line.decode("utf-8", errors="replace").strip()
                if not text:
                    continue
                try:
                    msg = json.loads(text)
                except Exception:
                    continue
                msg_type = msg.get("t")
                if msg_type == "res":
                    req_id = int(msg.get("id", -1))
                    fut = self._pending.pop(req_id, None)
                    if fut is not None and not fut.done():
                        fut.set_result(msg)
                elif msg_type == "req":
                    req_id = int(msg.get("id", 0))
                    method = str(msg.get("m") or "")
                    args = msg.get("a")
                    if not isinstance(args, list):
                        args = []
                    task = self._loop.create_task(self._handle_incoming(req_id, method, args))
                    self._tasks.add(task)
                    task.add_done_callback(self._tasks.discard)
        except Exception:
            pass
        finally:
            self.close()

    async def _handle_incoming(self, req_id: int, method: str, args: list[Any]) -> None:
        if self._closed:
            return
        try:
            result = await self._dispatch(method, args)
            resp: dict[str, Any] = {"t": "res", "id": req_id, "ok": True, "d": result}
        except asyncio.CancelledError:
            if req_id > 0 and not self._closed:
                self._enqueue_frame({"t": "res", "id": req_id, "ok": False, "e": "paused"})
            raise
        except Exception as exc:
            self.emit_log("Python", f"rpc {method} error: {type(exc).__name__}: {exc}", False)
            for line in traceback.format_exc().rstrip().splitlines():
                self.emit_log("Python", line, True)
            resp = {"t": "res", "id": req_id, "ok": False, "e": str(exc) or type(exc).__name__}
        if req_id > 0 and not self._closed:
            self._enqueue_frame(resp)

    def _java_str_list(self, items: Any) -> list[str]:
        if not isinstance(items, list):
            return []
        return [str(x) for x in items if x]

    async def _dispatch(self, method: str, a: list[Any]) -> Any:
        def arg_str(idx: int, default: str = "") -> str:
            return default if idx >= len(a) or a[idx] is None else str(a[idx])

        def arg_int(idx: int, default: int = 0) -> int:
            return default if idx >= len(a) or a[idx] is None else int(a[idx])

        def arg_bool(idx: int, default: bool = False) -> bool:
            return default if idx >= len(a) or a[idx] is None else bool(a[idx])

        if method == "set_paused":
            paused = arg_bool(0, False)
            self.bridge.set_paused_cache(paused)
            try:
                import sdk._state as _state

                _state.set_paused(paused)
            except Exception:
                pass
            if paused:
                self.fail_all_pending("paused")
            return True

        if method == "bootstrap_sdk":
            diverged = self._java_str_list(a[0] if len(a) > 0 else [])
            initial_paused = arg_bool(1, False)
            self.bridge.set_paused_cache(initial_paused)
            ok = await asyncio.to_thread(self._host.bootstrapSdkForRpc, self.bridge, diverged)
            if ok:
                try:
                    import sdk._state as _state

                    _state.set_loop(self._loop)
                    _state.set_paused(initial_paused)
                except Exception:
                    pass
            return {"ok": bool(ok), "fallback": bool(self._host.isUsingFallbackSdk())}

        if method == "reload_sdk":
            diverged = self._java_str_list(a[0] if len(a) > 0 else [])
            initial_paused = arg_bool(1, False)
            self.bridge.set_paused_cache(initial_paused)
            ok = await asyncio.to_thread(self._host.reloadSdkForRpc, self.bridge, diverged)
            if ok:
                try:
                    import sdk._state as _state

                    _state.set_loop(self._loop)
                    _state.set_paused(initial_paused)
                except Exception:
                    pass
            return {"ok": bool(ok), "fallback": bool(self._host.isUsingFallbackSdk())}

        if method == "dispatch_command":
            import sdk.dispatcher as dispatcher

            return await dispatcher.dispatch_command(arg_str(0), arg_str(1))

        if method == "dispatch_event":
            import sdk.dispatcher as dispatcher

            return await dispatcher.dispatch_event(arg_str(0), arg_str(1), arg_str(2))

        if method == "dispatch_notification_callback":
            import sdk.notifications as notifications

            return await notifications.dispatch_callback(arg_int(0), arg_str(1), arg_str(2))

        if method == "run_task":
            import sdk.loader as loader

            return await loader.run_task(arg_str(0), arg_str(1), arg_str(2, "[]"), arg_str(3, "{}"))

        if method == "call_adapter":
            import sdk.loader as loader

            extra = a[2] if len(a) > 2 and isinstance(a[2], list) else []
            return await loader.call_adapter(arg_str(0), arg_str(1), *extra)

        if method == "call_sdk":
            import importlib

            mod = importlib.import_module(arg_str(0))
            fn = getattr(mod, arg_str(1))
            extra = a[2] if len(a) > 2 and isinstance(a[2], list) else []
            res = fn(*extra)
            if asyncio.iscoroutine(res):
                res = await res
            return None if res is None else (res if isinstance(res, str) else str(res))

        if method == "reload_all":
            import sdk.loader as loader

            return await loader.reload_all(arg_str(0, "."))

        if method == "reload_scope":
            import sdk.loader as loader

            return await loader.reload_scope(arg_str(0, "all"), arg_str(1, "."))

        if method == "read_meta":
            import sdk.loader as loader

            return await asyncio.to_thread(loader.read_meta_json, arg_str(0))

        if method == "eval_repl":
            return await asyncio.to_thread(self._host.evalReplJson, arg_str(0))

        if method == "preview_reqs":
            import sdk.deps as deps

            reqs_json = json.dumps(self._java_str_list(a[0] if len(a) > 0 else []))
            return await asyncio.to_thread(deps.preview_reqs_json, reqs_json)

        if method == "install_reqs":
            import sdk.deps as deps

            reqs_json = json.dumps(self._java_str_list(a[0] if len(a) > 0 else []))
            return await asyncio.to_thread(deps.install_reqs_json, reqs_json, str(self._host.packagesDir.getPath()))

        if method == "collect_garbage":
            import gc

            await asyncio.to_thread(gc.collect)
            return True

        return None

    def close(self) -> None:
        if self._closed:
            return
        self._closed = True
        self.fail_all_pending("worker_died")
        try:
            self._write_queue.put_nowait(None)
        except Exception:
            pass
        for task in list(self._tasks):
            task.cancel()
        try:
            self._writer.close()
        except Exception:
            pass


_active_lock = threading.Lock()
_active_loop: asyncio.AbstractEventLoop | None = None
_active_stop: asyncio.Event | None = None


def stop() -> None:
    """Signal the active asyncio RPC loop (if any) to shut down cleanly."""
    with _active_lock:
        loop = _active_loop
        stop_ev = _active_stop
    if loop is not None and stop_ev is not None:
        try:
            loop.call_soon_threadsafe(stop_ev.set)
        except RuntimeError:
            pass


async def _serve_async(socket_name: str, host: Any, expected_uid: int) -> None:
    global _active_loop, _active_stop
    loop = asyncio.get_running_loop()
    stop_ev = asyncio.Event()
    with _active_lock:
        _active_loop = loop
        _active_stop = stop_ev

    sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    sock.setblocking(False)
    try:
        addr = b"\x00" + socket_name.encode("utf-8")
        await loop.sock_connect(sock, addr)
        try:
            raw_cred = sock.getsockopt(socket.SOL_SOCKET, _SO_PEERCRED, struct.calcsize("3i"))
            _pid, peer_uid, _gid = struct.unpack("3i", raw_cred)
            if expected_uid >= 0 and peer_uid != expected_uid:
                sock.close()
                return
        except OSError:
            sock.close()
            return

        reader, writer = await asyncio.open_unix_connection(sock=sock, limit=MAX_FRAME_BYTES)
        client = _RpcClient(loop, reader, writer, host)
        host.setLogSinkForRpc(client.emit_log)
        client.call_nowait("hello", [os.getpid()])

        reader_task = asyncio.create_task(client._reader_loop())
        writer_task = asyncio.create_task(client._writer_loop())
        stop_task = asyncio.create_task(stop_ev.wait())

        done, pending = await asyncio.wait(
            {reader_task, writer_task, stop_task},
            return_when=asyncio.FIRST_COMPLETED,
        )
        client.close()
        for task in pending:
            task.cancel()
        await asyncio.gather(*pending, return_exceptions=True)
    finally:
        with _active_lock:
            if _active_loop is loop:
                _active_loop = None
                _active_stop = None
        try:
            sock.close()
        except Exception:
            pass


def serve(socket_name: str, host: Any, expected_uid: int = -1) -> None:
    """Blocking entry point intended for a single daemon thread in PythonWorkerService."""
    asyncio.run(_serve_async(socket_name, host, int(expected_uid)))
