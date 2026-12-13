"use strict";
const CACHE = "trenday-probe-v0.0.3";
const SHELL = ["/api/pwa/", "/api/pwa/app.css", "/api/pwa/app.js", "/api/pwa/manifest.webmanifest", "/api/pwa/icon-192.png", "/api/pwa/icon-512.png", "/api/pwa/apple-touch-icon.png"];
self.addEventListener("install", (event) => {
  event.waitUntil(caches.open(CACHE).then((cache) => cache.addAll(SHELL)).then(() => self.skipWaiting()));
});
self.addEventListener("activate", (event) => {
  event.waitUntil(caches.keys().then((keys) => Promise.all(keys.filter((key) => key.startsWith("trenday-probe-") && key !== CACHE).map((key) => caches.delete(key)))).then(() => self.clients.claim()));
});
self.addEventListener("fetch", (event) => {
  const url = new URL(event.request.url);
  // Only public technical shell files. Never cache API responses or user data.
  if (event.request.method !== "GET" || url.origin !== self.location.origin || !SHELL.includes(url.pathname) || url.search) return;
  event.respondWith((async () => {
    try {
      const response = await fetch(event.request);
      if (response.ok) return response;
      throw new Error("Network response unavailable");
    } catch {
      const cached = await caches.match(url.pathname, {cacheName: CACHE});
      return cached || Response.error();
    }
  })());
});
