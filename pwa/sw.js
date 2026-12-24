"use strict";
const CACHE = "trenday-probe-v0.0.64";
const VERSION = "__TRENDAY_VERSION__";
const SHELL = ["/api/pwa/", "/api/pwa/app.css", "/api/pwa/tokens.css", "/api/pwa/app.js", "/api/pwa/manifest.webmanifest", "/api/pwa/icon-192.png", "/api/pwa/icon-512.png", "/api/pwa/apple-touch-icon.png", "/api/pwa/icon-red-192.png", "/api/pwa/icon-red-512.png", "/api/pwa/apple-touch-icon-red.png", "/api/pwa/account.html", "/api/pwa/account.css", "/api/pwa/design.css", "/api/pwa/account.js", "/api/pwa/offline.js", "/api/pwa/startup-theme.js", "/api/pwa/dock.js", "/api/pwa/icon-settings.svg", "/api/pwa/icon-paperclip.svg", "/api/pwa/icon-send.svg", "/api/pwa/icon-refresh.svg", "/api/pwa/icon-card-attendance.svg", "/api/pwa/icon-card-balance.svg", "/api/pwa/icon-card-charges.svg", "/api/pwa/icon-card-format.svg", "/api/pwa/icon-card-goals.svg", "/api/pwa/icon-card-health.svg", "/api/pwa/icon-card-more.svg", "/api/pwa/icon-card-personal.svg", "/api/pwa/icon-card-profile.svg", "/api/pwa/icon-card-program.svg", "/api/pwa/icon-card-progress.svg", "/api/pwa/icon-card-receipts.svg", "/api/pwa/icon-card-training.svg", "/api/pwa/icon-chevron-left.svg", "/api/pwa/icon-lesson-clock.svg", "/api/pwa/icon-card-close.svg", "/api/pwa/icon-chevron-right.svg", "/api/pwa/dock-bar-map.png", "/api/pwa/dock-lens-map.png"];
const ACCOUNT="/api/pwa/account.html";
const VERSIONED=[ACCOUNT,"/api/pwa/account.js","/api/pwa/offline.js","/api/pwa/dock.js","/api/pwa/startup-theme.js","/api/pwa/design.css","/api/pwa/account.css"];
const versioned=path=>path+"?v="+encodeURIComponent(VERSION);
self.addEventListener("install", (event) => {
  event.waitUntil((async()=>{
    const cache=await caches.open(CACHE);
    // All versioned assets and the matching HTML must succeed together.
    await cache.addAll([...SHELL.filter(path=>path!==ACCOUNT),...VERSIONED.map(versioned)].map(path=>new Request(path,{cache:"reload"})));
    const account=await cache.match(versioned(ACCOUNT));
    if(!account)throw Error("Missing account shell");
    await cache.put(ACCOUNT,account);
    await self.skipWaiting();
  })());
});
self.addEventListener("activate", (event) => {
  event.waitUntil(caches.keys().then((keys) => Promise.all(keys.filter((key) => key.startsWith("trenday-probe-") && key !== CACHE).map((key) => caches.delete(key)))).then(() => self.clients.claim()));
});
self.addEventListener("fetch", (event) => {
  const url = new URL(event.request.url);
  // Only exact public shell assets. Never cache authenticated API responses or user data.
  if (event.request.method !== "GET" || url.origin !== self.location.origin || !SHELL.includes(url.pathname)) return;
  if(url.search){
    // Exact versioned public assets only. Old versions are never served
    // using the current source under an old URL; other queries bypass the SW.
    if(!VERSIONED.includes(url.pathname)||!/^\?v=\d+\.\d+\.\d+$/.test(url.search))return;
    event.respondWith((async()=>{
      const cached=await caches.match(event.request,{cacheName:CACHE});
      if(cached)return cached;
      try{
        const controller=new AbortController();
        const timer=setTimeout(()=>controller.abort(),4000);
        return await fetch(event.request,{cache:"no-store",signal:controller.signal}).finally(()=>clearTimeout(timer));
      }catch{return Response.error();}
    })());
    return;
  }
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
  event.waitUntil((async()=>{
    if(Number.isSafeInteger(payload?.chatJob)&&payload.chatJob>0){
      const abort=new AbortController(),timer=setTimeout(()=>abort.abort(),2500);
      try{
        const response=await fetch("/api/accounts/notifications/chat-preview",{
          method:"POST",headers:{"Content-Type":"application/json"},credentials:"same-origin",
          cache:"no-store",signal:abort.signal,body:JSON.stringify({job:payload.chatJob})
        });
        if(response.ok){
          const preview=await response.json();
          if(typeof preview.title==="string"&&typeof preview.body==="string"){
            payload.title=preview.title;payload.body=preview.body;
          }
        }
      }catch{}finally{clearTimeout(timer);}
    }
    await self.registration.showNotification(
      typeof payload?.title==="string"?payload.title:"TrenDay",
      {body:typeof payload?.body==="string"?payload.body:"Тестовое уведомление.",icon:"/api/pwa/icon-red-192.png",
       tag:typeof payload?.tag==="string"&&/^td-(?:support-)?\d+$/.test(payload.tag)?payload.tag:"trenday-probe"}
    );
  })());
});
self.addEventListener("notificationclick", event => {
  event.notification.close();
  event.waitUntil((async () => {
    const url = new URL("/api/pwa/", self.location.origin).href;
    const windows = await self.clients.matchAll({type:"window", includeUncontrolled:true});
    const existing = windows.find(client => {
      const current=new URL(client.url);
      return current.origin===self.location.origin&&(current.pathname==="/api/pwa/"||current.pathname===ACCOUNT);
    });
    if (existing) { await existing.focus(); return; }
    await self.clients.openWindow(url);
  })());
});

