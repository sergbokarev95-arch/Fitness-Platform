"use strict";
const views = new Set(["welcome","login","trainer","client","invite","restore"]);
const root = document.documentElement;
const themeButton = document.getElementById("theme");
const contentScroll = document.getElementById("content-scroll");
function applyTheme(value) {
  const theme = value === "light" ? "light" : "dark";
  root.dataset.theme = theme;
  document.querySelector('meta[name="theme-color"]').content = getComputedStyle(root).getPropertyValue("--bg").trim();
  document.getElementById("sun").hidden = theme === "light";
  document.getElementById("moon").hidden = theme === "dark";
  themeButton.setAttribute("aria-label", theme === "dark" ? "Включить светлую тему" : "Включить тёмную тему");
}
let preference = null;
try { preference = localStorage.getItem("trenday-design-theme"); } catch {}
applyTheme(preference || "dark");
themeButton.addEventListener("click", () => {
  const next = root.dataset.theme === "dark" ? "light" : "dark";
  applyTheme(next);
  try { localStorage.setItem("trenday-design-theme", next); } catch {}
});
function showView(name, focus = false) {
  const view = views.has(name) ? name : "welcome";
  for (const id of views) document.getElementById(id).hidden = id !== view;
  document.querySelectorAll(".feedback").forEach(node => { node.textContent = ""; });
  contentScroll.scrollTop = 0;
  if (focus) {
    const heading = document.querySelector("#" + view + " h1");
    heading.tabIndex = -1;
    heading.focus({preventScroll:true});
  }
}
function currentView() { return location.hash.slice(1) || "welcome"; }
function navigate(name) {
  if (!views.has(name)) return;
  if (currentView() === name) showView(name, true);
  else location.hash = name;
}
document.addEventListener("click", event => {
  const button = event.target.closest("button");
  if (!button) return;
  if (button.dataset.role) navigate(button.dataset.role);
  else if (button.dataset.view) navigate(button.dataset.view);
  else if (button.dataset.demo) {
    const feedback = button.closest(".form-card").querySelector(".feedback");
    feedback.textContent = button.dataset.demo;
  }
});
window.addEventListener("hashchange", () => showView(currentView(), true));
showView(currentView());
