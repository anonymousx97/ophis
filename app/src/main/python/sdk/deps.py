"""Pure-Python wheel installer (`*-none-any.whl`) for `filesDir/python/packages/`.

Supports `pkg`, `pkg==version`, and `pkg>=version`, recursively resolves pure-Python
`Requires-Dist` dependencies (skipping extras/platform markers), downloads wheels into RAM
(never `cacheDir`), rejects native C/Rust wheels with Gradle `pip{}` / Termux guidance,
and prevents zip-slip extraction.
"""

from __future__ import annotations

import io
import json
import os
import re
import sys
import urllib.error
import urllib.request
import zipfile
from typing import Any

from . import _state
from .errors import DependencyError

MAX_WHEEL_BYTES = 10 * 1024 * 1024
MAX_PACKAGES = 40
_REQ_RE = re.compile(
    r"^\s*([A-Za-z0-9][A-Za-z0-9._-]*)(?:\[[^\]]*\])?"
    r"(?:\s*(==|>=)\s*([A-Za-z0-9][A-Za-z0-9._+-]*))?\s*$"
)
_NATIVE_GUIDANCE = (
    "Only pure-Python (*-none-any.whl) wheels can be installed on device. "
    "For native C/Rust packages, add them to Gradle chaquopy.pip{} or run via Termux."
)


def _normalize_pkg(name: str) -> str:
    return re.sub(r"[-_.]+", "-", name).lower()


def _parse_version_tuple(raw: str) -> tuple[int, ...]:
    parts = re.findall(r"\d+", raw or "")
    return tuple(int(p) for p in parts[:5]) if parts else (0,)


def _parse_req(raw: str) -> tuple[str, str | None, str | None]:
    # Strip environment markers handled separately for Requires-Dist.
    head = str(raw or "").split(";", 1)[0].strip()
    m = _REQ_RE.match(head)
    if not m:
        raise ValueError(f"Unsupported requirement syntax: {raw!r} (use 'pkg', 'pkg==ver', or 'pkg>=ver')")
    return _normalize_pkg(m.group(1)), m.group(2), m.group(3)


def _should_skip_marker(raw_req: str) -> bool:
    if ";" not in raw_req:
        return False
    marker = raw_req.split(";", 1)[1].lower()
    if "extra ==" in marker or "extra==" in marker:
        return True
    if "sys_platform" in marker and ("win32" in marker or "darwin" in marker or "cygwin" in marker):
        return True
    if "os_name" in marker and "nt" in marker:
        return True
    if "platform_system" in marker and ("windows" in marker or "darwin" in marker):
        return True
    m_py = re.search(r'python_version\s*<\s*["\'](\d+)\.(\d+)["\']', marker)
    if m_py:
        if sys.version_info[:2] >= (int(m_py.group(1)), int(m_py.group(2))):
            return True
    return False


def _pick_pure_python_wheel(urls: list[dict[str, Any]]) -> dict[str, Any] | None:
    for item in urls:
        filename = str(item.get("filename") or "")
        if item.get("packagetype") == "bdist_wheel" and filename.endswith("-py3-none-any.whl"):
            return item
    for item in urls:
        filename = str(item.get("filename") or "")
        if item.get("packagetype") == "bdist_wheel" and filename.endswith("-none-any.whl"):
            return item
    return None


def _extract_wheel_safe(wheel_bytes: bytes, dest_dir: str) -> list[str]:
    base = os.path.realpath(dest_dir)
    os.makedirs(base, exist_ok=True)
    extracted: list[str] = []
    with zipfile.ZipFile(io.BytesIO(wheel_bytes), "r") as zf:
        for info in zf.infolist():
            name = info.filename
            if not name or name.endswith("/"):
                continue
            target = os.path.realpath(os.path.join(base, name))
            if not (target == base or target.startswith(base + os.sep)):
                raise ValueError(f"Blocked unsafe archive path: {name!r}")
            os.makedirs(os.path.dirname(target), exist_ok=True)
            with zf.open(info, "r") as src, open(target, "wb") as dst:
                dst.write(src.read())
            extracted.append(name)
    return extracted


def _fetch_json(url: str, timeout_s: float) -> dict[str, Any]:
    req = urllib.request.Request(url, headers={"User-Agent": "Ophis/1.0"})
    with urllib.request.urlopen(req, timeout=timeout_s) as resp:
        return json.loads(resp.read().decode("utf-8"))


def _fetch_bytes(url: str, max_bytes: int, timeout_s: float) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "Ophis/1.0"})
    with urllib.request.urlopen(req, timeout=timeout_s) as resp:
        data = resp.read(max_bytes + 1)
    if len(data) > max_bytes:
        raise ValueError(f"Wheel exceeds {max_bytes // (1024 * 1024)} MB limit")
    return data


def _resolve_packages_dir(packages_dir: str | None) -> str:
    if packages_dir:
        return packages_dir
    root = _state.get_root_dir()
    if root:
        return os.path.join(str(root), "packages")
    raise DependencyError(action="deps.resolve", reason="packages_dir not configured")


def _extract_sub_reqs(meta: dict[str, Any]) -> list[str]:
    info = meta.get("info")
    raw_list = info.get("requires_dist") if isinstance(info, dict) else None
    if not isinstance(raw_list, list):
        return []
    out: list[str] = []
    for item in raw_list:
        if not isinstance(item, str) or _should_skip_marker(item):
            continue
        head = item.split(";", 1)[0].strip()
        # Keep simple package / == / >= specs; for compound constraints like ">=1,<2", take first token name.
        m = re.match(
            r"^([A-Za-z0-9][A-Za-z0-9._-]*)(?:\[[^\]]*\])?(?:\s*(==|>=)\s*([A-Za-z0-9][A-Za-z0-9._+-]*))?", head
        )
        if not m:
            continue
        pkg = m.group(1)
        if m.group(2) and m.group(3):
            out.append(f"{pkg}{m.group(2)}{m.group(3)}")
        else:
            out.append(pkg)
    return out


def install_reqs(
    reqs: list[str],
    packages_dir: str | None = None,
    timeout_s: float = 20.0,
) -> dict[str, Any]:
    """Install pure-Python wheels and transitive `Requires-Dist` deps into `packages_dir`."""
    dest = _resolve_packages_dir(packages_dir)
    installed: list[str] = []
    errors: list[str] = []
    visited: set[str] = set()
    queue: list[str] = list(reqs)

    while queue:
        raw = queue.pop(0)
        if len(visited) >= MAX_PACKAGES:
            errors.append(f"stopped after {MAX_PACKAGES} packages limit")
            break
        try:
            name, op, version = _parse_req(raw)
            if name in visited:
                continue
            visited.add(name)

            api_url = (
                f"https://pypi.org/pypi/{name}/{version}/json"
                if op == "==" and version
                else f"https://pypi.org/pypi/{name}/json"
            )
            meta = _fetch_json(api_url, timeout_s)
            if op == ">=" and version:
                found_ver = str((meta.get("info") or {}).get("version") or "")
                if _parse_version_tuple(found_ver) < _parse_version_tuple(version):
                    errors.append(f"{raw}: latest {found_ver} is older than required {version}")
                    continue

            wheel = _pick_pure_python_wheel(meta.get("urls") or [])
            if wheel is None:
                errors.append(f"{raw}: no pure-Python wheel found. {_NATIVE_GUIDANCE}")
                continue
            wheel_url = str(wheel.get("url") or "")
            if not wheel_url.startswith("https://"):
                errors.append(f"{raw}: refusing non-HTTPS wheel URL")
                continue
            wheel_bytes = _fetch_bytes(wheel_url, MAX_WHEEL_BYTES, timeout_s)
            _extract_wheel_safe(wheel_bytes, dest)
            installed.append(str(wheel.get("filename") or raw))

            for sub in _extract_sub_reqs(meta):
                try:
                    sub_name, _, _ = _parse_req(sub)
                except ValueError:
                    continue
                if sub_name not in visited:
                    queue.append(sub)
        except (urllib.error.URLError, TimeoutError, ValueError, zipfile.BadZipFile, OSError, DependencyError) as exc:
            errors.append(f"{raw}: {exc}")

    if installed and dest not in sys.path:
        sys.path.insert(0, dest)

    return {
        "ok": len(errors) == 0,
        "installed": installed,
        "errors": errors,
    }


def preview_reqs(
    reqs: list[str],
    timeout_s: float = 20.0,
) -> dict[str, Any]:
    """Resolve pure-Python wheels and transitive deps without downloading them."""
    requested: list[dict[str, Any]] = []
    deps: list[dict[str, Any]] = []
    errors: list[str] = []
    total_bytes = 0
    visited: set[str] = set()
    root_names: set[str] = set()
    queue: list[tuple[str, bool]] = []
    for raw in reqs:
        try:
            rname, _, _ = _parse_req(raw)
            root_names.add(rname)
        except ValueError:
            pass
        queue.append((raw, True))

    while queue:
        raw, is_root = queue.pop(0)
        if len(visited) >= MAX_PACKAGES:
            errors.append(f"stopped after {MAX_PACKAGES} packages limit")
            break
        try:
            name, op, version = _parse_req(raw)
            if name in visited:
                continue
            visited.add(name)

            api_url = (
                f"https://pypi.org/pypi/{name}/{version}/json"
                if op == "==" and version
                else f"https://pypi.org/pypi/{name}/json"
            )
            meta = _fetch_json(api_url, timeout_s)
            found_ver = str((meta.get("info") or {}).get("version") or "")
            if op == ">=" and version and _parse_version_tuple(found_ver) < _parse_version_tuple(version):
                errors.append(f"{raw}: latest {found_ver} is older than required {version}")
                continue

            wheel = _pick_pure_python_wheel(meta.get("urls") or [])
            if wheel is None:
                errors.append(f"{raw}: no pure-Python wheel found. {_NATIVE_GUIDANCE}")
                continue
            size = int(wheel.get("size") or 0)
            total_bytes += size
            item = {
                "name": str((meta.get("info") or {}).get("name") or name),
                "version": found_ver,
                "filename": str(wheel.get("filename") or raw),
                "size_bytes": size,
            }
            if is_root or name in root_names:
                requested.append(item)
            else:
                deps.append(item)

            for sub in _extract_sub_reqs(meta):
                try:
                    sub_name, _, _ = _parse_req(sub)
                except ValueError:
                    continue
                if sub_name not in visited:
                    queue.append((sub, False))
        except (urllib.error.URLError, TimeoutError, ValueError, OSError, DependencyError) as exc:
            errors.append(f"{raw}: {exc}")

    return {
        "ok": len(errors) == 0 and len(requested) > 0,
        "requested": requested,
        "deps": deps,
        "total_bytes": total_bytes,
        "errors": errors,
    }


def preview_reqs_json(reqs_json: str) -> str:
    try:
        reqs = json.loads(reqs_json) if reqs_json else []
        if not isinstance(reqs, list):
            raise ValueError("reqs_json must be a JSON array")
        result = preview_reqs([str(r) for r in reqs])
    except Exception as exc:
        result = {"ok": False, "requested": [], "deps": [], "total_bytes": 0, "errors": [str(exc)]}
    return json.dumps(result)


def install_reqs_json(reqs_json: str, packages_dir: str | None = None) -> str:
    try:
        reqs = json.loads(reqs_json) if reqs_json else []
        if not isinstance(reqs, list):
            raise ValueError("reqs_json must be a JSON array")
        result = install_reqs([str(r) for r in reqs], packages_dir=packages_dir)
    except Exception as exc:
        result = {"ok": False, "installed": [], "errors": [str(exc)]}
    return json.dumps(result)
