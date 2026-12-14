"use strict";
// Apply the stored theme before stylesheet rendering. The normal account
// script still owns the live theme toggle and theme-color metadata.
try {
  document.documentElement.dataset.theme = localStorage.getItem("trenday-design-theme")==="light"?"light":"dark";
} catch {}
// Preserve the installed PWA identity/start URL. The technical probe remains
// reachable explicitly with ?diagnostics=1; do not show it during normal launch.
if (document.documentElement.dataset.entry==="probe" &&
    (navigator.standalone===true || window.matchMedia("(display-mode: standalone)").matches) &&
    !new URLSearchParams(location.search).has("diagnostics")) {
  document.documentElement.classList.add("launch-redirect");
  location.replace("./account.html");
}
