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
