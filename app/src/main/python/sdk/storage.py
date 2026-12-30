from __future__ import annotations

from . import _state
from .types import StorageEntry


class StorageClient:
    def list(self, path: str = "") -> list[StorageEntry]:
        raw = _state.invoke("storageList", path, action="storage.list") or []
        return [StorageEntry.from_dict(item) for item in raw if isinstance(item, dict)]

    def resolve(self, path: str) -> str:
        """Return a validated canonical absolute path for streaming large files directly from disk."""
        return str(_state.invoke("storageResolve", path, action="storage.resolve"))

    def read_mem(self, path: str) -> str:
        scope = _state.get_scope()
        return str(_state.invoke("storageReadMem", scope.module_id, path, action="storage.read_mem"))

    def write_media(self, path: str, mem_id: str) -> bool:
        return bool(_state.invoke("storageWriteMedia", path, mem_id, action="storage.write_media"))


storage = StorageClient()
