"""Read version and size of the published SolanVPN APK (read-only, cached)."""

from __future__ import annotations

import struct
import zipfile
from pathlib import Path

APK_PATH = Path("/var/www/solanvpn-dl/SolanVPN-universal.apk")
APK_URL = "https://solan.mehransrv.ir/download/SolanVPN-universal.apk"
ARM64_NAME = "SolanVPN-arm64.apk"

_cache: dict = {"key": None, "info": None}


def _manifest_attrs(d: bytes) -> dict:
    off = 8
    _t, hs, size = struct.unpack_from("<HHI", d, off)
    sc, _stc, flags, sstart, _ststart = struct.unpack_from("<IIIII", d, off + 8)
    utf8 = bool(flags & (1 << 8))
    offsets = struct.unpack_from("<%dI" % sc, d, off + hs)
    strings: list[str] = []
    for o in offsets:
        p = off + sstart + o
        if utf8:
            n = d[p]; p += 1
            if n & 0x80:
                n = ((n & 0x7F) << 8) | d[p]; p += 1
            m = d[p]; p += 1
            if m & 0x80:
                m = ((m & 0x7F) << 8) | d[p]; p += 1
            strings.append(d[p:p + m].decode("utf-8", "replace"))
        else:
            n = struct.unpack_from("<H", d, p)[0]; p += 2
            if n & 0x8000:
                n = ((n & 0x7FFF) << 16) | struct.unpack_from("<H", d, p)[0]; p += 2
            strings.append(d[p:p + 2 * n].decode("utf-16le", "replace"))
    out: dict = {}
    p = off + size
    while p + 8 <= len(d):
        t, _hs, csize = struct.unpack_from("<HHI", d, p)
        if csize <= 0:
            break
        if t == 0x0102:
            name = struct.unpack_from("<I", d, p + 20)[0]
            if strings[name] == "manifest":
                attr_start, attr_size, attr_count = struct.unpack_from("<HHH", d, p + 24)
                for i in range(attr_count):
                    a = p + 16 + attr_start + i * (attr_size or 20)
                    _ns, an, raw = struct.unpack_from("<III", d, a)
                    dtype = d[a + 15]
                    data = struct.unpack_from("<I", d, a + 16)[0]
                    key = strings[an]
                    if raw != 0xFFFFFFFF:
                        out[key] = strings[raw]
                    elif dtype == 0x03:
                        out[key] = strings[data]
                    else:
                        out[key] = data
                break
        p += csize
    return out


_FA_DIGITS = str.maketrans("0123456789.", "۰۱۲۳۴۵۶۷۸۹٫")


def _fa(text: str) -> str:
    return str(text).translate(_FA_DIGITS)


def apk_info() -> dict:
    info = {"url": APK_URL, "version_name": "", "version_code": "", "size_bytes": 0, "size_mb": "", "version_name_fa": "", "size_mb_fa": "", "available": False}
    path = APK_PATH
    if not path.is_file():
        path = APK_PATH.with_name(ARM64_NAME)
    try:
        st = path.stat()
    except OSError:
        return info
    info["url"] = APK_URL.rsplit("/", 1)[0] + "/" + path.name
    key = (str(path), st.st_mtime_ns, st.st_size)
    if _cache["key"] == key and _cache["info"]:
        return _cache["info"]
    info["size_bytes"] = st.st_size
    info["size_mb"] = f"{st.st_size / 1_000_000:.1f}"
    info["available"] = True
    try:
        with zipfile.ZipFile(path) as z:
            attrs = _manifest_attrs(z.read("AndroidManifest.xml"))
        info["version_name"] = str(attrs.get("versionName", "") or "")
        info["version_code"] = str(attrs.get("versionCode", "") or "")
    except Exception:
        pass
    info["version_name_fa"] = _fa(info["version_name"])
    info["size_mb_fa"] = _fa(info["size_mb"])
    _cache["key"] = key
    _cache["info"] = info
    return info
