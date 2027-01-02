"""HTTP-level ASGI tests of the technical PWA without extra test dependencies."""
import asyncio
import json
import struct
import zlib
import unittest

from backend.app import app
from backend.version import VERSION


def get(path):
    route, _, query = path.partition("?")
    async def request():
        messages = []
        sent = False

        async def receive():
            nonlocal sent
            if not sent:
                sent = True
                return {"type": "http.request", "body": b"", "more_body": False}
            return {"type": "http.disconnect"}

        async def send(message):
            messages.append(message)

        await app({
            "type": "http", "asgi": {"version": "3.0", "spec_version": "2.4"},
            "http_version": "1.1", "method": "GET", "scheme": "https",
            "path": route, "raw_path": route.encode(), "root_path": "",
            "query_string": query.encode(), "headers": [(b"host", b"trenday.ru")],
            "client": ("127.0.0.1", 12345), "server": ("trenday.ru", 443),
        }, receive, send)
        start = next(m for m in messages if m["type"] == "http.response.start")
        body = b"".join(m.get("body", b"") for m in messages if m["type"] == "http.response.body")
        return start["status"], dict(start["headers"]), body

    return asyncio.run(request())


class PwaTests(unittest.TestCase):
    def test_shell(self):
        code, headers, body = get("/api/pwa/")
        self.assertEqual(code, 200)
        self.assertIn(b"text/html", headers[b"content-type"])
        self.assertIn(b"manifest.webmanifest", body)
        self.assertIn(b'rel=\"apple-touch-icon\" sizes=\"180x180\" href=\"./apple-touch-icon-red.png\"', body)
        self.assertIn(b"./app.js", body)
        self.assertIn(b"TrenDay", body)
        self.assertEqual(headers[b"cache-control"], b"no-cache")
        self.assertIn(b"script-src 'self'", headers[b"content-security-policy"])

    def test_manifest_and_icons(self):
        code, headers, body = get("/api/pwa/manifest.webmanifest")
        self.assertEqual(code, 200)
        self.assertIn(b"application/manifest+json", headers[b"content-type"])
        manifest = json.loads(body)
        self.assertEqual(manifest["display"], "standalone")
        self.assertEqual(manifest["start_url"], "/api/pwa/")
        self.assertEqual(manifest["scope"], "/api/pwa/")
        for icon in manifest["icons"]:
            expected = int(icon["sizes"].split("x")[0])
            self.assert_icon("/api/pwa/" + icon["src"].removeprefix("./"), expected)
        self.assert_icon("/api/pwa/apple-touch-icon.png", 180)
        self.assert_icon("/api/pwa/apple-touch-icon-red.png", 180)

    def assert_icon(self, path, expected):
        code, headers, body = get(path)
        self.assertEqual(code, 200)
        self.assertEqual(headers[b"content-type"], b"image/png")
        self.assertEqual(body[:8], b"\x89PNG\r\n\x1a\n")
        self.assertEqual(struct.unpack(">II", body[16:24]), (expected, expected))
        # The public PNG is generated with the same red/black as Android.
        pos, payload = 8, bytearray()
        while pos < len(body):
            size = struct.unpack(">I", body[pos:pos+4])[0]
            if body[pos+4:pos+8] == b"IDAT":
                payload.extend(body[pos+8:pos+8+size])
            pos += size + 12
        pixels = zlib.decompress(payload)
        self.assertEqual(pixels[1:4], bytes.fromhex("101012"))
        mark = int(expected*.34)*(expected*3+1) + 1 + int(expected*.5)*3
        self.assertEqual(pixels[mark:mark+3], bytes.fromhex("D91E25"))

    def test_scripts_and_worker(self):
        for file in ("app.js", "sw.js", "app.css"):
            code, headers, body = get("/api/pwa/" + file)
            self.assertEqual(code, 200)
            self.assertEqual(headers[b"cache-control"], b"no-cache")
            self.assertTrue(body)
        _, _, body = get("/api/pwa/sw.js")
        self.assertIn(b"trenday-probe-v0.0.101", body)
        self.assertIn(('const VERSION = "'+VERSION+'"').encode(),body)
        self.assertNotIn(b"/api/health", body)
        self.assertNotIn(b"/api/version", body)
        self.assertIn(b"showNotification", body)
        self.assertIn(b"notificationclick", body)

    def test_design_preview(self):
        code, headers, body = get("/api/pwa/design.html")
        self.assertEqual(code, 200)
        self.assertIn(b"text/html", headers[b"content-type"])
        for view in (b"welcome", b"login", b"trainer", b"client", b"invite", b"restore"):
            self.assertIn(b'id="' + view + b'"', body)
        self.assertNotIn(b"<form", body)
        self.assertIn(b"readonly", body)
        self.assertIn(b"./design.js", body)
        self.assertIn(b"./design.css", body)
        for file in ("design.js", "design.css"):
            status, _, content = get("/api/pwa/" + file)
            self.assertEqual(status, 200)
            self.assertTrue(content)
        _, _, original = get("/api/pwa/")
        self.assertIn(b"./design.html", original)

    def test_design_header_outside_scroll_area(self):
        code, _, body = get("/api/pwa/design.html")
        self.assertEqual(code, 200)
        header_start = body.index(b'<header class="top">')
        header_end = body.index(b"</header>", header_start)
        scroll_start = body.index(b'id="content-scroll"')
        self.assertLess(header_end, scroll_start)
        for view in (b"welcome", b"login", b"trainer", b"client", b"invite", b"restore"):
            self.assertGreater(body.index(b'id="' + view + b'"'), scroll_start)
        _, _, css = get("/api/pwa/design.css")
        self.assertIn(b"height:100dvh", css)
        self.assertIn(b".content-scroll{flex:1 1 auto;min-height:0;overflow-y:auto", css)
        _, _, js = get("/api/pwa/design.js")
        self.assertIn(b"contentScroll.scrollTop = 0", js)
        self.assertNotIn(b"window.scrollTo", js)

    def test_account_interface(self):
        code, headers, body = get("/api/pwa/account.html")
        self.assertEqual(code, 200)
        self.assertIn(b"text/html", headers[b"content-type"])
        self.assertIn(b'id="register-form"', body)
        self.assertIn(b'id="login-form"', body)
        self.assertIn(b'id="create-form"', body)
        self.assertIn(b'id="join-form"', body)
        self.assertIn(b'id="calendar"', body)
        self.assertIn(b'id="requests"', body)
        self.assertIn(b'id="app-dock"', body)
        self.assertIn(("TrenDay "+VERSION).encode(), body)
        self.assertNotIn(b"__TRENDAY_VERSION__", body)
        self.assertIn(b'rel="apple-touch-icon" sizes="180x180" href="./apple-touch-icon-red.png"', body)
        self.assertIn(b'id="profile"', body)
        self.assertIn(b'class="booting"', body)
        self.assertIn(b'id="startup-screen"', body)
        self.assertIn(b'id="startup-retry"', body)
        self.assertIn(b'./startup-theme.js', body)
        self.assertIn(b'id="app-settings"', body)
        self.assertIn(b'id="push-settings-panel"',body)
        self.assertIn(b'id="push-chat"',body)
        self.assertIn(b'id="push-schedule"',body)
        for mode in ("light","dark","system"):
            self.assertIn(('id="app-theme-'+mode+'"').encode(),body)
        self.assertNotIn(b'id="calendar-refresh"', body)
        self.assertNotIn(b'id="calendar-zone"', body)
        self.assertNotIn(b'id="theme-profile"', body)
        self.assertIn(b'id="app-glass-blur"', body)
        self.assertIn(b'type="range" min="0" max="16" step="1" value="0"', body)
        self.assertNotIn(b'id="app-glass-depth"', body)
        _, _, tokens = get("/api/pwa/tokens.css")
        self.assertIn(b"--bg:#ececee;", tokens)
        self.assertIn(b"--surface:#fcfcfc;", tokens)
        self.assertIn(b"--accent:#d91e25;", tokens)
        self.assertIn(b"--on-accent:#ffffff;", tokens)
        self.assertIn(b"--bg:#121315;", tokens)
        self.assertIn(b"--surface:#202021;",tokens)
        self.assertIn(b"--line:#313132;",tokens)
        self.assertIn(b"--line:#d8d8da;",tokens)
        self.assertNotIn(b"#c9f85c", tokens)
        self.assertIn(b"--td-switch-width:51px;", tokens)
        self.assertIn(b"--td-glass-lens-depth:40px;", tokens)
        self.assertIn(b"--td-glass-blur-max:16px;", tokens)
        self.assertIn(b"--td-glass-switch-width:64px;", tokens)
        self.assertIn(b"--td-glass-switch-thumb-width:40px;", tokens)
        self.assertIn(b"--td-glass-popup-radius:28px;", tokens)
        self.assertIn(b"td-icon-settings", body)
        for name in ("settings", "chevron-left", "chevron-right"):
            status, headers, icon = get("/api/pwa/icon-" + name + ".svg")
            self.assertEqual(status, 200)
            self.assertIn(b"image/svg+xml", headers[b"content-type"])
            self.assertIn(b'stroke-linejoin="round"', icon)
        self.assertIn(b'data-dock="calendar"', body)
        self.assertNotIn(b'data-dock="requests"', body)
        self.assertIn(b'id="diary-requests-open"', body)
        self.assertIn(b'id="diary-requests-badge"', body)
        self.assertEqual(body.count(b'data-dock="'), 4)
        self.assertIn("Дневник".encode(), body)
        self.assertNotIn(b'data-dock="chat"', body)
        self.assertIn(b'id="chat-open"', body)
        self.assertNotIn(b'id="chat-refresh"', body)
        self.assertIn(b'id="chat-messages"', body)
        self.assertIn(b'id="notifications-open"', body)
        self.assertIn(b'id="chat-dock-badge"', body)
        self.assertIn(b'id="notifications-dialog"', body)
        self.assertLess(body.index(b'data-dock="calendar"'),body.index(b'data-dock="group"'))
        self.assertIn(b'data-dock="group"', body)
        self.assertLess(body.index(b'data-dock="calendar"'),body.index(b'data-dock="workouts"'))
        self.assertLess(body.index(b'data-dock="workouts"'),body.index(b'data-dock="group"'))
        self.assertIn(b'data-dock="profile"', body)
        self.assertGreater(body.index(b'id="app-dock"'), body.index(b'id="public-footer"'))
        _, _, js = get("/api/pwa/account.js")
        self.assertIn(b"history.pushState", js)
        self.assertIn(b"popstate", js)
        self.assertIn(b"slot.requests", js)
        self.assertIn(b'id="exception-form"', body)
        self.assertIn(b'id="content-scroll"', body)
        for file in ("account.js", "account.css", "dock.js", "tokens.css", "startup-theme.js"):
            status, _, content = get("/api/pwa/" + file)
            self.assertEqual(status, 200)
            self.assertTrue(content)
        _, _, original = get("/api/pwa/")
        self.assertIn(b"./account.html", original)
        _, _, worker = get("/api/pwa/sw.js")
        # Only push may fetch the session-bound preview. Keep the offline shell public.
        shell, marker, push = worker.partition(b'self.addEventListener("push",')
        self.assertTrue(marker)
        self.assertNotIn(b"/api/accounts", shell)
        self.assertEqual(push.count(b"/api/accounts"), 1)
        self.assertIn(b'fetch("/api/accounts/notifications/chat-preview",', push)
        self.assertNotIn(b"caches.", push)
        self.assertIn(b"/api/pwa/account.html", worker)
        self.assertIn(b"/api/pwa/offline.js", worker)
        self.assertIn(b'id="connection-banner"', body)
        self.assertIn(b'id="draft-dialog"',body)
        self.assertNotIn(b'id="calendar-requests-mode"',body)
        self.assertIn(b'id="exception-closed" type="checkbox" role="switch"',body)
        self.assertNotIn(b'id="calendar-draft-mode"',body)
        self.assertNotIn(b'id="offline-content"', body)
        self.assertIn(b"SHELL.includes(url.pathname)",worker)
        self.assertEqual(get("/api/pwa/offline.js")[0],200)

    def test_versioned_account_shell(self):
        _,_,html=get("/api/pwa/account.html")
        for name in ("account.js","offline.js","dock.js","startup-theme.js","design.css","account.css"):
            self.assertIn(("./"+name+"?v="+VERSION).encode(),html)
            self.assertEqual(get("/api/pwa/"+name+"?v="+VERSION)[0],200)
            self.assertEqual(get("/api/pwa/"+name+"?v=0.0.0")[0],409)
        self.assertEqual(get("/api/pwa/account.html?refresh=22")[0],200)
        _,_,guard=get("/api/pwa/startup-theme.js")
        self.assertIn(b"45000",guard)
        self.assertIn(b"location.replace(url.href)",guard)

    def test_dock_optics_assets(self):
        _, _, html = get("/api/pwa/account.html")
        self.assertIn(b'id="dock-lens-track"', html)
        self.assertIn(b'id="td-bar-refraction"', html)
        self.assertIn(b"feDisplacementMap", html)
        for name, dims in (("dock-bar-map.png",(360,56)),("dock-lens-map.png",(90,52))):
            status, headers, body = get("/api/pwa/"+name)
            self.assertEqual(status, 200)
            self.assertEqual(headers[b"content-type"], b"image/png")
            self.assertEqual(body[:8], b"\x89PNG\r\n\x1a\n")
            self.assertEqual(struct.unpack(">II",body[16:24]), dims)
        from backend.pwa import dock_map_png
        body = dock_map_png(90,52,10)
        import zlib
        length = struct.unpack(">I", body[33:37])[0]
        pixels = zlib.decompress(body[41:41+length])
        self.assertEqual(pixels[1+45*3+26*271:4+45*3+26*271], b"\x80\x80\x80")
        self.assertNotEqual(pixels[1+45*3:4+45*3], b"\x80\x80\x80")

    def test_safari_dock_geometry(self):
        _, _, css = get("/api/pwa/account.css")
        for rule in (b"--dock-height:64px", b"left:var(--dock-inset);right:var(--dock-inset)",
                     b"repeat(var(--dock-count),minmax(0,1fr))", b"width:calc(100% / var(--dock-count))",
                     b"top:4px;width:calc(100% / var(--dock-count));height:calc(var(--dock-height) - 8px)",
                     b".dock-lens{left:4px;right:4px;", b".dock-item svg{width:28px;height:28px;",
                     b"blur(calc(var(--td-glass-blur, 0px) * 2))", b".theme-picker::before", b"--td-action-rim", b"--td-popup-fill", b"backdrop-filter:blur(var(--td-glass-popup-blur))",
                     b"touch-action:none", b".dock[data-optics=webkit]", b"backdrop-filter:none;-webkit-backdrop-filter:none"):
            self.assertIn(rule, css)
        _, _, manifest = get("/api/pwa/manifest.webmanifest")
        self.assertEqual(json.loads(manifest)["id"], "/api/pwa/")
        _, _, design = get("/api/pwa/design.html")
        self.assertIn(b'rel="apple-touch-icon" sizes="180x180" href="./apple-touch-icon-red.png"', design)

    def test_android_dock_lightweight_path(self):
        _, _, css = get("/api/pwa/account.css")
        self.assertIn(b"bottom:max(3px,env(safe-area-inset-bottom,0px))", css)
        self.assertIn(b'.dock[data-optics=android-lite] .dock-lens', css)
        _, _, js = get("/api/pwa/dock.js")
        self.assertIn(b"if(!android&&chromium", js)
        self.assertIn(b'if(!android&&!webkit)lens.style.setProperty', js)

    def test_no_arbitrary_file_access(self):
        self.assertEqual(get("/api/pwa/requirements.txt")[0], 404)

    def test_version(self):
        for path in ("/api/version","/api/native/v1/version"):
            code, _, body = get(path)
            self.assertEqual(code, 200)
            self.assertEqual(json.loads(body), {"app": "TrenDay", "version": VERSION})


if __name__ == "__main__":
    unittest.main()

