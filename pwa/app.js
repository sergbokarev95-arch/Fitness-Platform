"use strict";
const el = (id) => document.getElementById(id);
let installEvent = null;
const standalone = () => window.matchMedia("(display-mode: standalone)").matches || navigator.standalone === true;
function status(id, value, state) {
  const item = el(id);
  item.textContent = value;
  item.dataset.state = state;
}
function updateInstall() {
  const installed = standalone();
  status("mode", installed ? "Установлено" : "Браузер", installed ? "ok" : "pending");
  el("install").disabled = installed;
  el("install").firstChild.textContent = installed ? "Приложение установлено " : "Установить приложение ";
  if (installed) {
    el("install-text").textContent = "Запущено с главного экрана. Первый этап проверки пройден.";
    el("install-help").hidden = true;
  }
}
window.addEventListener("beforeinstallprompt", (event) => {
  event.preventDefault();
  installEvent = event;
  updateInstall();
});
window.addEventListener("appinstalled", () => { installEvent = null; updateInstall(); });
window.matchMedia("(display-mode: standalone)").addEventListener("change", updateInstall);
el("install").addEventListener("click", async () => {
  if (standalone()) return;
  if (installEvent) {
    const prompt = installEvent;
    installEvent = null;
    try { await prompt.prompt(); await prompt.userChoice; }
    catch { el("install-help").hidden = false; el("install-help").textContent = "Открой меню браузера и выбери установку приложения."; }
    updateInstall();
    return;
  }
  const apple = /iPad|iPhone|iPod/.test(navigator.userAgent) || (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);
  el("install-help").hidden = false;
  el("install-help").textContent = apple
    ? "Открой страницу в Safari → Поделиться → На экран «Домой». Затем запусти TrenDay с главного экрана."
    : "Открой страницу в Chrome или другом поддерживаемом браузере → меню ⋮ → Установить приложение / Добавить на главный экран.";
});
async function checkServer() {
  if (el("refresh").disabled) return;
  el("refresh").disabled = true;
  status("server", "Проверяем", "pending");
  el("message").textContent = "";
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 8000);
  try {
    const health = await fetch("/api/health", {cache:"no-store", signal:controller.signal});
    if (!health.ok) throw new Error("health");
    const data = await health.json();
    if (data.status !== "online" || data.database !== "connected") throw new Error("health");
    status("server", "На связи", "ok");
    try {
      const version = await fetch("/api/version", {cache:"no-store", signal:controller.signal});
      if (version.ok) {
        const info = await version.json();
        if (typeof info.version === "string") el("build").textContent = "v" + info.version;
      }
    } catch { /* Optional build label must not invalidate health. */ }
  } catch {
    status("server", navigator.onLine ? "Нет ответа" : "Нет сети", "error");
    el("message").textContent = "Доступна только тестовая оболочка. Данные сервера сейчас недоступны.";
  } finally { clearTimeout(timeout); el("refresh").disabled = false; }
}
async function checkWorker() {
  if (!("serviceWorker" in navigator)) {
    status("worker", "Не поддерживается", "error"); return;
  }
  try {
    await navigator.serviceWorker.register("./sw.js", {scope:"./"});
    let timer;
    try {
      await Promise.race([
        navigator.serviceWorker.ready,
        new Promise((_, reject) => { timer = setTimeout(() => reject(new Error("worker timeout")), 12000); })
      ]);
      status("worker", "Готова", "ok");
    } finally { clearTimeout(timer); }
  } catch { status("worker", "Ошибка", "error"); }
}
el("refresh").addEventListener("click", () => { updateInstall(); checkServer(); checkWorker(); });
window.addEventListener("online", checkServer);
window.addEventListener("offline", checkServer);
updateInstall();
checkServer();
checkWorker();

let pushRegistration = null, pushKey = null, pushBusy = false, pushInit = false;
function pushMessage(message){ el("push-message").textContent = message; }
function fromBase64(value) {
  const padded = value + "=".repeat((4 - value.length % 4) % 4);
  return Uint8Array.from(atob(padded.replace(/-/g,"+").replace(/_/g,"/")), c => c.charCodeAt(0));
}
async function requestJson(path, options = {}) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 12000);
  try {
    const response = await fetch(path, {...options, cache:"no-store", signal:controller.signal});
    const result = await response.json();
    if (!response.ok) throw new Error(typeof result.detail === "string" ? result.detail : "Ошибка сервера");
    return result;
  } finally { clearTimeout(timer); }
}
async function workerVersion(worker) {
  if (!worker) return null;
  return new Promise(resolve => {
    const channel = new MessageChannel();
    const timer = setTimeout(() => { channel.port1.close(); resolve(null); }, 2000);
    channel.port1.onmessage = event => {
      clearTimeout(timer); channel.port1.close(); resolve(event.data?.version);
    };
    worker.postMessage({type:"trenday-version"}, [channel.port2]);
  });
}
async function updatePushControls() {
  const subscription = pushRegistration ? await pushRegistration.pushManager.getSubscription() : null;
  const permission = ("Notification" in window) ? Notification.permission : "default";
  el("push-enable").disabled = pushBusy || !pushKey || !pushRegistration || permission === "denied" || Boolean(subscription && permission === "granted");
  el("push-send").disabled = pushBusy || !pushKey || !subscription || permission !== "granted";
  el("push-disable").disabled = pushBusy || !subscription;
  if (pushRegistration && pushKey) {
    status("push-state", permission === "denied" ? "Запрещено" : subscription && permission === "granted" ? "Разрешено" : "Не включено", permission === "denied" ? "error" : subscription && permission === "granted" ? "ok" : "pending");
  }
  return subscription;
}
async function preparePush() {
  if (pushInit || pushBusy) return;
  pushInit = true;
  try {
    if (!("serviceWorker" in navigator) || !("PushManager" in window) || !("Notification" in window)) {
      status("push-state", "Недоступно", "error");
      pushMessage("Установи TrenDay на главный экран. Для Apple требуется iPadOS/iOS 16.4 или новее.");
      return;
    }
    const registration = await navigator.serviceWorker.getRegistration("./");
    if (!registration?.active || await workerVersion(registration.active) !== "0.0.4") {
      status("push-state", "Обновление", "pending");
      pushMessage("Обновляется Service Worker. Закрой и снова открой приложение, если этот статус сохраняется.");
      return;
    }
    pushRegistration = registration;
    const key = await requestJson("/api/push-test/key");
    pushKey = fromBase64(key.publicKey);
    await updatePushControls();
    if (Notification.permission === "denied") pushMessage("Разреши уведомления в системных настройках TrenDay или браузера.");
    else if (!el("push-message").textContent || el("push-message").textContent.startsWith("Обновляется")) pushMessage("");
  } catch {
    pushKey = null;
    status("push-state", "Нет связи", "error");
    pushMessage("Не удалось подготовить уведомления. Проверь интернет и нажми «Обновить».");
    await updatePushControls().catch(() => {});
  } finally { pushInit = false; }
}
el("push-enable").addEventListener("click", async () => {
  if (pushBusy || !pushKey || !pushRegistration) return;
  pushBusy = true; el("push-enable").disabled = true;
  try {
    // Permission requested directly from the user's click (important on Apple).
    const permission = await Notification.requestPermission();
    if (permission !== "granted") { pushMessage("Уведомления не разрешены."); return; }
    let sub = await pushRegistration.pushManager.getSubscription();
    if (sub && sub.options.applicationServerKey) {
      const current = new Uint8Array(sub.options.applicationServerKey);
      if (current.length !== pushKey.length || current.some((value, i) => value !== pushKey[i])) {
        await sub.unsubscribe(); sub = null;
      }
    }
    if (!sub) await pushRegistration.pushManager.subscribe({userVisibleOnly:true, applicationServerKey:pushKey});
    pushMessage("Разрешено. Введи тестовый код и отправь уведомление.");
  } catch (error) {
    pushMessage("Не удалось включить: " + (error.name || "Ошибка") + ". Проверь системные настройки.");
  } finally { pushBusy = false; await updatePushControls().catch(() => {}); }
});
let activeJob = null, pollTimer = null;
async function pollPush() {
  if (!activeJob) return;
  const job = activeJob;
  try {
    const result = await requestJson("/api/push-test/status/" + encodeURIComponent(job.id));
    if (activeJob !== job) return;
    if (result.state === "accepted") {
      pushMessage("Служба Push приняла уведомление. Проверь шторку уведомлений.");
      activeJob = null;
    } else if (result.state === "error") {
      pushMessage("Служба Push не приняла уведомление" + (result.provider_status ? " (HTTP " + result.provider_status + ")" : "") + ".");
      activeJob = null;
    }
  } catch {
    if (Date.now() - job.start > 90000) { activeJob = null; pushMessage("Статус отправки недоступен. Проверь уведомления."); }
  }
  if (activeJob === job && Date.now() - job.start > 90000) { activeJob = null; pushMessage("Время проверки истекло. Проверь уведомления."); }
  clearTimeout(pollTimer);
  if (activeJob) pollTimer = setTimeout(pollPush, 3000);
}
el("push-send").addEventListener("click", async () => {
  if (pushBusy || !pushRegistration || !pushKey) return;
  const code = el("push-code").value.trim();
  if (!/^[a-f0-9]{16}$/i.test(code)) { pushMessage("Введи 16 символов тестового кода."); return; }
  pushBusy = true; el("push-send").disabled = true; el("push-disable").disabled = true;
  try {
    const subscription = await pushRegistration.pushManager.getSubscription();
    if (!subscription) throw new Error("Сначала разреши уведомления.");
    const result = await requestJson("/api/push-test/send", {
      method:"POST", headers:{"Content-Type":"application/json"},
      body:JSON.stringify({code, subscription:subscription.toJSON()})
    });
    activeJob = {id:result.id, start:Date.now()};
    pushMessage("Сервер принял задание. Закрой TrenDay — отправка через " + result.delay + " секунд.");
    clearTimeout(pollTimer); pollTimer = setTimeout(pollPush, result.delay * 1000 + 1000);
  } catch (error) { pushMessage(error.message || "Ошибка отправки."); }
  finally { pushBusy = false; await updatePushControls().catch(() => {}); }
});
el("push-disable").addEventListener("click", async () => {
  if (pushBusy || !pushRegistration) return;
  pushBusy = true;
  try {
    const subscription = await pushRegistration.pushManager.getSubscription();
    if (subscription && !(await subscription.unsubscribe())) throw new Error();
    pushMessage("Устройство отписано. Системное разрешение можно изменить в настройках.");
  } catch { pushMessage("Не удалось отписать устройство."); }
  finally { pushBusy = false; await updatePushControls().catch(() => {}); }
});
if ("serviceWorker" in navigator) {
  navigator.serviceWorker.addEventListener("controllerchange", () => { preparePush(); });
  navigator.serviceWorker.ready.then(() => preparePush());
}
el("refresh").addEventListener("click", preparePush);
window.addEventListener("online", preparePush);
window.addEventListener("pageshow", () => { preparePush(); if (activeJob) pollPush(); });
document.addEventListener("visibilitychange", () => { if (!document.hidden) { preparePush(); if (activeJob) pollPush(); } });
preparePush();

// Keep the legacy technical launch URL and installed app identity, but skip
// diagnostics when an installed app already has a verified signed-in session.
document.querySelectorAll('a[href="./account.html"]').forEach(link=>{
  link.addEventListener("click",event=>{if(event.button===0&&!event.ctrlKey&&!event.metaKey&&!event.shiftKey&&!event.altKey){event.preventDefault();location.replace(link.href);}});
});
(async()=>{
  if(!standalone()||new URLSearchParams(location.search).has("diagnostics"))return;
  const controller=new AbortController();const timer=setTimeout(()=>controller.abort(),5000);
  try{
    const response=await fetch("/api/accounts/me",{cache:"no-store",credentials:"same-origin",signal:controller.signal});
    if(response.ok)location.replace("./account.html");
  }catch{}finally{clearTimeout(timer);}
})();
