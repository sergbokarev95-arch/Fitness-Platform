"use strict";
const CACHE = "trenday-probe-v0.0.13";
const SHELL = ["/api/pwa/", "/api/pwa/app.css", "/api/pwa/tokens.css", "/api/pwa/app.js", "/api/pwa/manifest.webmanifest", "/api/pwa/icon-192.png", "/api/pwa/icon-512.png", "/api/pwa/apple-touch-icon.png", "/api/pwa/icon-red-192.png", "/api/pwa/icon-red-512.png", "/api/pwa/apple-touch-icon-red.png", "/api/pwa/account.html", "/api/pwa/account.css", "/api/pwa/design.css", "/api/pwa/account.js", "/api/pwa/offline.js", "/api/pwa/startup-theme.js", "/api/pwa/dock.js", "/api/pwa/icon-settings.svg", "/api/pwa/icon-chevron-left.svg", "/api/pwa/icon-chevron-right.svg", "/api/pwa/dock-bar-map.png", "/api/pwa/dock-lens-map.png"];
self.addEventListener("install", (event) => {
  event.waitUntil(caches.open(CACHE).then((cache) => cache.addAll(SHELL)).then(() => self.skipWaiting()));
});
self.addEventListener("activate", (event) => {
  event.waitUntil(caches.keys().then((keys) => Promise.all(keys.filter((key) => key.startsWith("trenday-probe-") && key !== CACHE).map((key) => caches.delete(key)))).then(() => self.clients.claim()));
});
self.addEventListener("fetch", (event) => {
  const url = new URL(event.request.url);
  // Only exact public shell assets. Never cache authenticated API responses or user data.
  if (event.request.method !== "GET" || url.origin !== self.location.origin || !SHELL.includes(url.pathname) || url.search) return;
  event.respondWith((async () => {
    try {
      const controller=new AbortController();
      const timer=setTimeout(()=>controller.abort(),4000);
      const response = await fetch(event.request,{signal:controller.signal}).finally(()=>clearTimeout(timer));
      if (response.ok) return response;
      throw new Error("Network response unavailable");
    } catch {
      const cached = await caches.match(url.pathname, {cacheName: CACHE});
      return cached || Response.error();
    }
  })());
});

self.addEventListener("message", event => {
  if (event.data?.type === "trenday-version" && event.ports[0]) event.ports[0].postMessage({version:"0.0.10"});
});
self.addEventListener("push", event => {
  let payload = {};
  try { payload = event.data ? event.data.json() : {}; } catch {}
  event.waitUntil(self.registration.showNotification(
    typeof payload?.title === "string" ? payload.title : "TrenDay",
    {body:typeof payload?.body === "string" ? payload.body : "Тестовое уведомление.", icon:"/api/pwa/icon-red-192.png", tag:"trenday-probe"}
  ));
});
self.addEventListener("notificationclick", event => {
  event.notification.close();
  event.waitUntil((async () => {
    const url = new URL("/api/pwa/", self.location.origin).href;
    const windows = await self.clients.matchAll({type:"window", includeUncontrolled:true});
    const existing = windows.find(client => client.url === url);
    if (existing) { await existing.focus(); return; }
    await self.clients.openWindow(url);
  })());
});
