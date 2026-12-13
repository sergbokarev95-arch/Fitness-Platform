"""Isolated installability probe; no accounts, user data or push subscriptions."""
import struct
import zlib
from functools import lru_cache
from pathlib import Path

from fastapi import APIRouter, HTTPException
from fastapi.responses import Response

router = APIRouter(prefix="/api/pwa", include_in_schema=False)
STATIC = Path(__file__).resolve().parent.parent / "pwa"
ASSETS = {
    "index.html": "text/html",
    "design.html": "text/html",
    "account.html": "text/html",
    "account.css": "text/css",
    "account.js": "text/javascript",
    "design.css": "text/css",
    "design.js": "text/javascript",
    "app.css": "text/css",
    "app.js": "text/javascript",
    "sw.js": "text/javascript",
    "manifest.webmanifest": "application/manifest+json",
}
HEADERS = {
    "Cache-Control": "no-cache",
    "X-Content-Type-Options": "nosniff",
    "Content-Security-Policy": "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; worker-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'",
}


def asset(name):
    if name not in ASSETS:
        raise HTTPException(404)
    return Response((STATIC / name).read_bytes(), media_type=ASSETS[name], headers=HEADERS)


@router.get("/")
def index():
    return asset("index.html")


@lru_cache(maxsize=3)
def icon_png(size):
    # Opaque, safe-zone centered temporary mark. Standard library only.
    bg = bytes((20, 25, 28))
    accent = bytes((201, 248, 92))
    raw = bytearray()
    for y in range(size):
        raw.append(0)
        for x in range(size):
            nx, ny = x / size, y / size
            mark = ((.24 <= nx < .76 and .29 <= ny < .40)
                    or (.445 <= nx < .555 and .40 <= ny < .73)
                    or (.60 <= nx < .76 and .52 <= ny < .63))
            raw.extend(accent if mark else bg)

    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))

    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9))
            + chunk(b"IEND", b""))


@router.get("/{name}")
def public_asset(name: str):
    icons = {"icon-192.png": 192, "icon-512.png": 512, "apple-touch-icon.png": 180}
    if name in icons:
        return Response(icon_png(icons[name]), media_type="image/png", headers=HEADERS)
    return asset(name)
