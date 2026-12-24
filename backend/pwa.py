"""Isolated installability probe; no accounts, user data or push subscriptions."""
import json
import math
import struct
import zlib
from functools import lru_cache
from pathlib import Path

from fastapi import APIRouter, HTTPException
from fastapi.responses import Response
from backend.version import VERSION

router = APIRouter(prefix="/api/pwa", include_in_schema=False)
STATIC = Path(__file__).resolve().parent.parent / "pwa"
ASSETS = {
    "index.html": "text/html",
    "design.html": "text/html",
    "account.html": "text/html",
    "account.css": "text/css",
    "account.js": "text/javascript",
    "offline.js": "text/javascript",
    "startup-theme.js": "text/javascript",
    "dock.js": "text/javascript",
    "design.css": "text/css",
    "tokens.css": "text/css",
    "icon-settings.svg": "image/svg+xml",
    "icon-paperclip.svg": "image/svg+xml",
    "icon-refresh.svg": "image/svg+xml",
    "icon-send.svg": "image/svg+xml",
    "icon-card-attendance.svg": "image/svg+xml",
    "icon-card-balance.svg": "image/svg+xml",
    "icon-card-charges.svg": "image/svg+xml",
    "icon-card-format.svg": "image/svg+xml",
    "icon-card-goals.svg": "image/svg+xml",
    "icon-card-health.svg": "image/svg+xml",
    "icon-card-more.svg": "image/svg+xml",
    "icon-card-personal.svg": "image/svg+xml",
    "icon-card-profile.svg": "image/svg+xml",
    "icon-card-program.svg": "image/svg+xml",
    "icon-card-progress.svg": "image/svg+xml",
    "icon-card-receipts.svg": "image/svg+xml",
    "icon-card-training.svg": "image/svg+xml",
    "icon-chevron-left.svg": "image/svg+xml",
    "icon-lesson-clock.svg": "image/svg+xml",
    "icon-card-close.svg": "image/svg+xml",
    "icon-chevron-right.svg": "image/svg+xml",
    "design.js": "text/javascript",
    "app.css": "text/css",
    "app.js": "text/javascript",
    "sw.js": "text/javascript",
    "manifest.webmanifest": "application/manifest+json",
}
HEADERS = {
    "Cache-Control": "no-cache",
    "X-Content-Type-Options": "nosniff",
    "Content-Security-Policy": "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data: blob:; connect-src 'self'; worker-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'",
}


def asset(name):
    if name not in ASSETS:
        raise HTTPException(404)
    content = (STATIC / name).read_bytes()
    if ASSETS[name] == "text/html" or name == "sw.js":
        content = content.replace(b"__TRENDAY_VERSION__", VERSION.encode("ascii"))
    return Response(content, media_type=ASSETS[name], headers=HEADERS)


@router.get("/")
def index():
    return asset("index.html")


@lru_cache(maxsize=3)
def icon_png(size):
    # Opaque, safe-zone centered temporary mark. Standard library only.
    palette = json.loads((STATIC.parent / "shared/design-tokens.json").read_text(encoding="utf-8"))["night"]
    bg = bytes.fromhex(palette["mark-bg"][1:])
    accent = bytes.fromhex(palette["accent"][1:])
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


@lru_cache(maxsize=2)
def dock_map_png(width, height, rim):
    """Opaque RG displacement field: capsule normal, concentrated near rim."""
    radius = height / 2
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        for x in range(width):
            dx = x + .5 - min(max(x + .5, radius), width - radius)
            dy = y + .5 - radius
            distance = math.hypot(dx, dy)
            depth = radius - distance
            # Smoothly return to neutral away from the glass edge.
            strength = max(0., min(1., 1 - depth / rim)) ** 2 if depth >= 0 else 0.
            nx = dx / distance if distance else 0.
            ny = dy / distance if distance else 0.
            raw.extend((round(128 - 110 * nx * strength),
                        round(128 - 110 * ny * strength), 128))
    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag+data))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width,height,8,2,0,0,0))
            + chunk(b"IDAT", zlib.compress(raw,9)) + chunk(b"IEND", b""))


@router.get("/{name}")
def public_asset(name: str, v: str | None = None):
    # A cached page must never receive JavaScript from a different release.
    if v is not None and v != VERSION:
        raise HTTPException(409, "Shell version changed", headers={"Cache-Control": "no-store"})
    maps = {"dock-bar-map.png": (360,56,12), "dock-lens-map.png": (90,52,10)}
    if name in maps:
        return Response(dock_map_png(*maps[name]), media_type="image/png", headers=HEADERS)
    icons = {"icon-192.png": 192, "icon-512.png": 512, "apple-touch-icon.png": 180,
             "icon-red-192.png": 192, "icon-red-512.png": 512, "apple-touch-icon-red.png": 180}
    if name in icons:
        return Response(icon_png(icons[name]), media_type="image/png", headers=HEADERS)
    return asset(name)
