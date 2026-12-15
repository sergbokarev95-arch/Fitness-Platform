"use strict";
// Apply the stored theme before stylesheet rendering. The normal account
// script still owns the live theme toggle and theme-color metadata.
try {
  const mode=localStorage.getItem("trenday-design-theme");
  const dark=mode==="system"?(window.matchMedia?.("(prefers-color-scheme: dark)")?.matches??true):mode!=="light";
  document.documentElement.dataset.theme=dark?"dark":"light";
} catch {}
// Preserve the installed PWA identity/start URL. The technical probe remains
// reachable explicitly with ?diagnostics=1; do not show it during normal launch.
if (document.documentElement.dataset.entry==="probe" &&
    (navigator.standalone===true || window.matchMedia("(display-mode: standalone)").matches) &&
    !new URLSearchParams(location.search).has("diagnostics")) {
  document.documentElement.classList.add("launch-redirect");
  location.replace("./account.html");
}


// Independent of account.js: an asset load error or initialization exception
// must not strand the account page on its splash. No account data is touched.
(function(root){
  if(document.documentElement.dataset.entry==="probe")return;
  let timer=0, failed=false;
  const get=id=>document.getElementById(id);
  const booting=()=>get("startup-screen")&&!get("startup-screen").hidden;
  function fail(){
    if(!booting())return;
    failed=true;
    clearTimeout(timer);
    const loading=get("startup-loading"),error=get("startup-error");
    if(loading)loading.hidden=true;
    if(error)error.hidden=false;
    const title=get("startup-error-title"),text=get("startup-error-text");
    if(title)title.textContent="Не удалось загрузить приложение";
    if(text)text.textContent="Нажми «Повторить», чтобы заново загрузить файлы TrenDay.";
  }
  function begin(){
    failed=false;clearTimeout(timer);
    const title=get("startup-error-title"),text=get("startup-error-text");
    if(title)title.textContent="Не удалось подключиться";
    if(text)text.textContent="Проверь интернет и повтори попытку.";
    timer=setTimeout(fail,45000);
  }
  function settle(){clearTimeout(timer);failed=false;}
  function recover(event){
    if(!failed||event.target?.id!=="startup-retry")return;
    event.preventDefault();event.stopImmediatePropagation();
    // Bypass old navigation cache without clearing cookies, local storage or
    // the encrypted offline schedule. URL hash (including invitations) stays.
    const url=new URL(location.href);url.searchParams.set("refresh",String(Date.now()));
    location.replace(url.href);
  }
  root.TrenStartup={begin,settle,fail};
  document.addEventListener("click",recover,true);
  window.addEventListener("error",event=>{
    const source=event.filename||event.target?.src||"";
    if(typeof source==="string"&&/\/account\.js(?:\?|$)/.test(source))fail();
  },true);
  document.addEventListener("DOMContentLoaded",()=>{if(failed)fail();});
  begin();
})(globalThis);
