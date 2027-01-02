"use strict";
const el = id => document.getElementById(id);
// An old HTML document must not start a newer account script.
if(!el("tariff-mode-control")||!el("choice-picker")||!el("card-back")||!el("group-settings-done")||!el("group-picker")||!el("chat")||!el("chat-form")||!el("app-glass-blur")||!el("diary-requests-open")||!el("workouts-body")||!el("group-action-menu")||!el("group-add-open")){
  globalThis.TrenStartup?.fail();
  throw Error("TrenDay shell version mismatch");
}
// Safari may apply :focus-visible to the first control in a touch-opened dialog.
document.addEventListener("pointerdown",()=>{document.body.dataset.pointer="true";},true);
document.addEventListener("keydown",()=>{delete document.body.dataset.pointer;},true);
// Keep the opening control's position for both directions of popup motion.
let overlayAnchor=null;
document.addEventListener("pointerdown",e=>{
  const target=e.target?.closest?.("button,a,summary,[role=button]"),r=target?.getBoundingClientRect?.();
  overlayAnchor=r?{x:r.left+r.width/2,y:r.top+r.height/2,time:Date.now()}:null;
},true);
function openOverlay(dialog,source=null){
  if(dialog===el("payment-picker")||dialog===el("choice-picker")){
    dialog.dataset.compact=String(Boolean(source));
    if(!source){dialog.style.left="";dialog.style.top="";dialog.style.maxHeight="";dialog.style.maxWidth="";}
  }
  const compact=Boolean(source);
  const sourceRect=source?.getBoundingClientRect?.();
  const anchor=overlayAnchor&&Date.now()-overlayAnchor.time<1800?overlayAnchor:null;
  dialog.showModal();
  if(!dialog.style?.setProperty)return;
  if(compact&&sourceRect){
    const viewport=window.visualViewport;
    const leftEdge=viewport?.offsetLeft||0,topEdge=viewport?.offsetTop||0;
    const rightEdge=leftEdge+(viewport?.width||innerWidth),bottomEdge=topEdge+(viewport?.height||innerHeight);
    // A keyboard or zoom can shrink the visible viewport below the layout viewport.
    // Constrain the actual box before measuring its position; long menus scroll.
    dialog.style.maxWidth=Math.max(0,rightEdge-leftEdge-32)+"px";
    dialog.style.maxHeight=Math.max(0,bottomEdge-topEdge-32)+"px";
    const width=dialog.offsetWidth,height=dialog.offsetHeight;
    const left=Math.max(leftEdge+16,Math.min(sourceRect.left,rightEdge-width-16));
    const above=sourceRect.bottom+height+4>bottomEdge-16&&sourceRect.top-topEdge>bottomEdge-sourceRect.bottom;
    const top=Math.max(topEdge+16,Math.min(above?sourceRect.top-height-4:sourceRect.bottom+4,bottomEdge-height-16));
    dialog.style.left=left+"px";dialog.style.top=top+"px";
    dialog.style.setProperty("--popup-origin-x",Math.max(0,Math.min(width,sourceRect.left+sourceRect.width/2-left))+"px");
    dialog.style.setProperty("--popup-origin-y",Math.max(0,Math.min(height,sourceRect.top+sourceRect.height/2-top))+"px");
    return;
  }
  const r=dialog.getBoundingClientRect?.();
  if(!r)return;
  const x=anchor?anchor.x-(r.left+r.width/2)+dialog.offsetWidth/2:dialog.offsetWidth/2;
  const y=anchor?anchor.y-(r.top+r.height/2)+dialog.offsetHeight/2:dialog.offsetHeight/2;
  dialog.style.setProperty("--popup-origin-x",x+"px");
  dialog.style.setProperty("--popup-origin-y",y+"px");
}
// All compact menus dismiss on the outside without committing a choice.
for(const id of ["group-action-menu","chat-menu","payment-picker","choice-picker"]){
  const dialog=el(id);
  dialog.addEventListener("click",event=>{
    if(dialog.dataset.compact!=="true"||event.target!==dialog)return;
    const r=dialog.getBoundingClientRect?.();
    if(r&&(event.clientX<r.left||event.clientX>r.right||event.clientY<r.top||event.clientY>r.bottom))dialog.close();
  });
}
const views = ["loading","registration","login","dashboard","join","group","settings","work","calendar","workouts","exception","requests","chat","profile","app-settings"];
let account = null, groups = [], currentGroup = null, kind = "trainer", busy = false;
let invite = new URLSearchParams(location.hash.slice(1)).get("join") || "";
if (invite) history.replaceState(null,"",location.pathname);
let newToken = "", workSettings = null, groupTariff = null, groupProfile = null, removeGroupLogo = false;
let settingsReturn="login";
const ROOT_TABS=new Set(["dashboard","calendar","workouts","group","profile"]);
let lastDockTab="calendar";
const NAV_VERSION = 1;
let activeView="loading", navReady=false, restoring=false, navDepth=0, activeRoute=null;
let startupBusy=false, offlineSnapshot=null, offlineChecking=false;
let publicationHistory=null,weekArchive=null;
let diaryParent=false, diaryBadge=null, diaryBadgeGeneration=0, seenRequestOwner=null;
const seenRequests=new Map();
const offlineStore=globalThis.TrenOffline;
const isNetworkError=e=>e?.status>=500||e?.networkFailure===true;
const protectedViews=new Set(["dashboard","join","group","settings","work","calendar","workouts","exception","requests","chat","profile","app-settings"]);
function routeFor(name){
  const route={tdNav:NAV_VERSION,view:name,uid:account?.id||null,groupId:account&&currentGroup?currentGroup.id:null,depth:navDepth};
  if(name==="calendar"||name==="exception"){route.week=calendarData?.week||"";route.day=selectedDate||"";}
  if(name==="workouts"){route.month=workoutIndex?.month||"";route.day=workoutIndex?.selected||"";}
  if(name==="requests"){route.week=requestData?.week||"";route.diaryParent=diaryParent;}
  if((name==="settings"||name==="work")&&activeRoute?.uid===route.uid&&activeRoute.groupId===route.groupId){
    route.groupDepth=activeRoute.view==="group"?activeRoute.depth:activeRoute.groupDepth;
  }
  if(name==="registration")route.kind=kind;
  return route;
}
function persistRoute(name,replace=false){
  if(!navReady||restoring)return;
  const route=routeFor(name);
  if(!activeRoute||activeRoute.uid!==route.uid){navDepth=0;replace=true;}
  else if(activeRoute.view===route.view&&activeRoute.groupId===route.groupId)replace=true;
  if(!replace)navDepth++;
  route.depth=navDepth;
  if(replace)history.replaceState(route,"");
  else history.pushState(route,"");
  activeRoute=route;
}
function updateProfileControls(signed,account,groups,currentGroup,offline,busy){
  const client=Boolean(signed&&currentGroup?.role==="client"),trainer=Boolean(signed&&currentGroup?.role==="trainer");
  el("edit-name").disabled=Boolean(offline||busy);
  el("recovery-create-open").disabled=Boolean(offline||busy);
  el("profile-switch").hidden=!client||groups.length<2;
  el("profile-switch").disabled=Boolean(busy);
  el("client-group").hidden=!client;
  el("client-group").textContent=client?currentGroup.name:"";
  el("exercise-open").hidden=!trainer&&!(signed&&!currentGroup&&groups.some(g=>g.role==="trainer"));
  el("exercise-open").disabled=Boolean(offline||busy);
  el("exercise-group").hidden=!trainer||groups.length<2;
  el("exercise-group").textContent=trainer?currentGroup.name:"";
  el("group-join-open").hidden=!client||Boolean(account?.canCreateGroup)||groups.some(g=>g.role==="trainer");
  el("group-join-open").disabled=Boolean(offline||busy);
  el("announcements-open").hidden=!signed;
  el("announcements-open").disabled=Boolean(offline||busy);
  el("support-open").hidden=!signed||!account?.canCreateGroup;
  el("support-open").disabled=Boolean(offline||busy);
  el("logout").disabled=Boolean(busy);
}
function updateShell(){
  document.body.classList.toggle("booting",!navReady);
  el("startup-screen").hidden=navReady;
  const signed=navReady&&Boolean(account)&&protectedViews.has(activeView);
  document.body.classList.toggle("signed-in",signed);
  document.body.classList.toggle("profile-grid-screen",signed&&activeView==="profile");
  updateProfileControls(signed,account,groups,currentGroup,offlineSnapshot,busy);
  const appSettings=activeView==="app-settings";
  document.body.classList.toggle("app-settings-open",appSettings);
  const chatScreen=signed&&activeView==="chat";
  document.body.classList.toggle("chat-screen",chatScreen);
  document.body.classList.toggle("workout-grid-screen",signed&&activeView==="workouts"&&currentGroup?.role==="trainer");
  el("app-dock").hidden=!signed||appSettings||chatScreen;
  el("chat-open").hidden=!signed||appSettings||chatScreen||!currentGroup;
  el("chat-group").hidden=!chatScreen;
  el("chat-open").disabled=busy;
  el("chat-open").setAttribute("aria-pressed",String(activeView==="chat"));
  const client=signed&&currentGroup?.role==="client";
  const label=client?"Анкета":"Группа";
  el("group-label").textContent=label;
  el("group-tab").setAttribute("aria-label",label);
  el("group-tab").classList.toggle("card-tab",client);
  const showRequests=Boolean(signed&&activeView==="calendar"&&currentGroup?.role==="trainer");
  el("week-label").disabled=busy||!calendarData||Boolean(offlineSnapshot);
  if(activeView!=="calendar"||!calendarData||offlineSnapshot){closeMonth();if(el("exception-dialog").open)el("exception-dialog").close();}
  updateReviewButton(showRequests);
  el("diary-requests-open").hidden=!showRequests;
  el("diary-requests-open").disabled=busy;
  document.body.classList.toggle("diary-requests-visible",showRequests);
  renderDiaryRequestsBadge();
  el("theme").hidden=!navReady||appSettings||chatScreen;el("app-settings-done").hidden=!navReady||!appSettings;
  el("notifications-open").hidden=!signed||appSettings||chatScreen;
  el("notifications-open").disabled=Boolean(offlineSnapshot);
  if(!signed||offlineSnapshot)closeAnnouncements();
  const trainer=signed&&currentGroup?.role==="trainer";
  el("join-open").hidden=!signed||Boolean(offlineSnapshot)||account?.canCreateGroup||groups.some(g=>g.role==="trainer");
  el("group-switch").hidden=groups.length<2;
  el("group-create-open").hidden=!trainer||!account?.canCreateGroup;
  const groupActionsVisible=Boolean(trainer&&activeView==="group");
  for(const id of ["group-add-open","group-settings-open"]){el(id).hidden=!groupActionsVisible;el(id).disabled=busy||Boolean(offlineSnapshot);}
  for(const id of ["group-create-open","invite-open"])el(id).disabled=busy||Boolean(offlineSnapshot);
  if(!groupActionsVisible||offlineSnapshot)closeGroupActionMenu();
  if(!signed||offlineSnapshot)supportBadge(0);
  if(!signed||offlineSnapshot){endMemberMove();closeWeekArchive();closePublicationHistory();closeNotifications();closeRequestHistory();setNotificationCount(0);setChatUnread({});}
  renderChatUnread();
  el("test-banner").hidden=!navReady||signed||appSettings;
  el("public-footer").hidden=!navReady||signed;
  document.body.classList.toggle("offline-mode",signed&&Boolean(offlineSnapshot));
  el("connection-banner").hidden=!signed||!offlineSnapshot;
  if(offlineSnapshot){
    const entry=offlineSnapshot.entries[currentGroup?.id];
    const at=entry?.[activeView]?.at||offlineSnapshot.verifiedAt;
    el("connection-saved").textContent="Сохранено: "+new Date(at).toLocaleString("ru-RU",{day:"2-digit",month:"2-digit",year:"numeric",hour:"2-digit",minute:"2-digit"});
  }
  el("connection-retry").disabled=offlineChecking;
  el("connection-retry").textContent=offlineChecking?"Проверяем…":"Обновить";
  for(const id of ["week-prev","week-next","exception-open","app-sync","make-invite","copy-link","copy-invite"])el(id).disabled=Boolean(offlineSnapshot);
  el("exception-open").disabled=Boolean(offlineSnapshot);
  el("calendar-history-open").hidden=!calendarData;el("calendar-history-open").disabled=Boolean(offlineSnapshot);
  el("calendar-archive-open").hidden=!calendarData||currentGroup?.role==="trainer";el("calendar-archive-open").disabled=Boolean(offlineSnapshot);
  el("requests-archive-open").hidden=!requestData||requestData.role==="trainer";el("requests-archive-open").disabled=Boolean(offlineSnapshot)||requestDirty;
  for(const id of ["requests-prev","requests-next","requests-refresh","requests-archive-open"])el(id).disabled=Boolean(offlineSnapshot)||requestDirty;
  const tab=activeView==="chat"?lastDockTab:["settings","work","group"].includes(activeView)?"group":["exception","requests"].includes(activeView)?"calendar":activeView==="dashboard"?"group":activeView==="join"?"profile":activeView;
  if(activeView!=="chat"&&["calendar","workouts","group","profile"].includes(tab))lastDockTab=tab;
  for(const b of document.querySelectorAll("[data-dock]")){
    b.disabled=!currentGroup&&["calendar","workouts","chat"].includes(b.dataset.dock);
    if(b.dataset.dock===tab)b.setAttribute("aria-current","page");else b.removeAttribute("aria-current");
  }
  // No redundant back on root tabs; keep explicit back for real nested web forms.
  el("header-back").hidden=!signed||appSettings||ROOT_TABS.has(activeView);
  renderPushSettings();
  globalThis.TrenDayDock?.sync();
}
// Floating routes use the browser compositor's paired snapshots, not a second live screen.
// The source is measured before navigation and measured again when returning.
let chatMotionOrigin=null,requestMotionOrigin=null,chatMotionUpdate=null,chatMotionFlight=null;
function chatOriginRect(route="chat"){
  const button=el(route==="requests"?"diary-requests-open":"chat-open");
  if(button.hidden||!button.getBoundingClientRect)return null;
  const r=button.getBoundingClientRect();
  return r.width>0&&r.height>0?{left:r.left,top:r.top,right:r.right,bottom:r.bottom,width:r.width}:null;
}
function chatMotionInsets(rect){
  const root=document.documentElement;
  const w=root.clientWidth||innerWidth,h=root.clientHeight||innerHeight;
  const px=v=>Math.max(0,v)+"px";
  root.style.setProperty("--chat-origin-clip",px(rect.top)+" "+px(w-rect.right)+" "+px(h-rect.bottom)+" "+px(rect.left)+" round "+px(rect.width/2));
}
function show(name){
  const targetOrigin=name==="chat"?chatMotionOrigin:name==="requests"?requestMotionOrigin:null;
  const activeOrigin=activeView==="chat"?chatMotionOrigin:activeView==="requests"?requestMotionOrigin:null;
  const entering=Boolean(targetOrigin&&activeView!==name&&targetOrigin.view===activeView);
  const leaving=Boolean(!entering&&activeOrigin&&name!==activeView&&account&&currentGroup?.id===activeOrigin.groupId&&account.id===activeOrigin.uid&&protectedViews.has(name)&&(activeView==="chat"||name==="calendar"));
  if(!entering&&!leaving){
    if(name!=="chat")chatMotionOrigin=null;
    if(name!=="requests"&&name!=="chat")requestMotionOrigin=null;
    if(!account||!protectedViews.has(name)){chatMotionOrigin=null;requestMotionOrigin=null;chatMotionFlight?.skipTransition?.();}
    return showNow(name);
  }
  const route=entering?name:activeView,origin=entering?targetOrigin:activeOrigin;
  if(leaving){if(route==="chat")chatMotionOrigin=null;else requestMotionOrigin=null;}
  if(name!=="chat"&&name!=="requests")requestMotionOrigin=null;
  if(typeof document.startViewTransition!=="function"||window.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches||
      !account||account.id!==origin.uid||currentGroup?.id!==origin.groupId){
    if(!account||account.id!==origin.uid||currentGroup?.id!==origin.groupId){chatMotionOrigin=null;requestMotionOrigin=null;}
    const result=showNow(name);
    if(leaving&&name===origin.view)el("content-scroll").scrollTop=origin.scrollTop;
    return result;
  }
  const root=document.documentElement;
  chatMotionFlight?.skipTransition?.();
  root.classList.add(entering?"chat-motion-enter":"chat-motion-exit");
  root.classList.remove(entering?"chat-motion-exit":"chat-motion-enter");
  chatMotionInsets(origin.rect);
  const transition=document.startViewTransition(()=>{
    showNow(name);
    if(leaving){
      if(name===origin.view)el("content-scroll").scrollTop=origin.scrollTop;
      const measured=chatOriginRect(route);if(measured)chatMotionInsets(measured);
    }
  });
  chatMotionFlight=transition;
  const update=transition.updateCallbackDone;
  chatMotionUpdate=update;
  update.catch(()=>{}).finally(()=>{if(chatMotionUpdate===update)chatMotionUpdate=null;});
  transition.finished.catch(()=>{}).finally(()=>{
    if(chatMotionFlight!==transition)return;
    root.classList.remove("chat-motion-enter","chat-motion-exit");
    root.style.removeProperty("--chat-origin-clip");
    chatMotionFlight=null;chatMotionUpdate=null;
  });
  return update;
}
function showNow(name) {
  if(name!==activeView){if(el("group-picker").open)el("group-picker").close();if(el("week-confirm").open)el("week-confirm").close();endMemberMove();closeNotifications();closeAnnouncements();closeRecovery();closeRequestHistory();closePublicationHistory();closeWeekArchive();}
  if(name!=="group"||offlineSnapshot||currentGroup?.role!=="trainer")closeGroupActions();
  if(name!=="chat"&&activeView==="chat")clearChat();
  if(!account){readResponse(null);el("client-request").replaceChildren();}
  if(activeView==="app-settings"&&name!=="app-settings")resetPushSettings();
  if(!account||!currentGroup||offlineSnapshot){groupProfile=null;renderGroupProfile();clearGroupProfileEditor();}
  if(activeView==="registration"&&name!=="registration"&&name!=="app-settings"){
    el("reg-password").value="";el("test-code").value="";el("reg-invite").value="";
  }
  if(activeView==="login"&&name==="registration")el("login-password").value="";
  if(name!=="calendar"||!calendarData)clearClientPlan();
  if(name!=="workouts"){workoutIndex=null;el("workouts-body").replaceChildren();}
  activeView=name;
  const overview=el("client-overview");
  overview.hidden=name!=="group"||currentGroup?.role!=="client";
  overview.replaceChildren();
  if(!overview.hidden)void loadClientOverview();
  for (const id of views) el(id).hidden = id !== name;
  el("content-scroll").scrollTop = 0;
  persistRoute(name);
  updateShell();
  if(name==="app-settings"&&account&&!offlineSnapshot)loadPushSettings();
}
function message(text="", error=false) {
  const target=el("invite-dialog").open?"invite-note":el("group-create-dialog").open?"group-create-note":"message";
  const status=el(target);
  if(target==="message"&&text&&status.parentElement){
    if(error)el("loading").before(status);
    else el(activeView)?.append(status);
  }
  el(target).textContent=text;el(target).dataset.error=String(error);
}
let themeMode="dark";
const themeMedia=window.matchMedia?.("(prefers-color-scheme: dark)");
function theme(value) {
  themeMode=["light","dark","system"].includes(value)?value:"dark";
  const dark=themeMode==="system"?(themeMedia?.matches??true):themeMode==="dark";
  document.documentElement.dataset.theme=dark?"dark":"light";
  document.documentElement.dataset.themeMode=themeMode;
  for(const mode of ["light","dark","system"])el("app-theme-"+mode).setAttribute("aria-pressed",String(mode===themeMode));
  el("app-theme-caption").textContent=themeMode==="system"?"Как в системе · "+(dark?"ночной":"дневной"):""+(dark?"Ночной режим":"Дневной режим");
  document.querySelector('meta[name="theme-color"]').content=getComputedStyle(document.documentElement).getPropertyValue("--bg").trim();
}
try { theme(localStorage.getItem("trenday-design-theme")); } catch { theme("dark"); }
for(const mode of ["light","dark","system"])el("app-theme-"+mode).addEventListener("click",()=>{theme(mode);try{localStorage.setItem("trenday-design-theme",mode)}catch{}});
const followSystemTheme=()=>{if(themeMode==="system")theme("system");};
if(themeMedia?.addEventListener)themeMedia.addEventListener("change",followSystemTheme);
else themeMedia?.addListener?.(followSystemTheme);
// Local appearance preference: no API, no account data, no network requirement.
// The kit's optical depth is fixed at 40dp on native; browsers only approximate blur.
const blurInput=el("app-glass-blur");
const GLASS_BLUR_KEY="trenday-glass-blur";
const MAX_GLASS_BLUR=16;
function normalizeGlassBlur(value) {
  const num=Number(value);
  return Number.isFinite(num)?Math.max(0,Math.min(MAX_GLASS_BLUR,Math.round(num))):0;
}
function applyGlassBlur(value,save=false){
  const blur=normalizeGlassBlur(value);
  document.documentElement.style.setProperty("--td-glass-blur",blur+"px");
  blurInput.style.setProperty("--td-blur-progress",(blur/MAX_GLASS_BLUR*100)+"%");
  blurInput.value=String(blur);
  blurInput.setAttribute("aria-valuetext",blur+" dp");
  el("app-glass-blur-value").textContent=blur+" dp";
  if(save)try{localStorage.setItem(GLASS_BLUR_KEY,String(blur));}catch{}
}
try{applyGlassBlur(localStorage.getItem(GLASS_BLUR_KEY));}catch{applyGlassBlur(0);}
blurInput.addEventListener("input",()=>applyGlassBlur(blurInput.value,true));
let pushPrefs=null,pushDevice=null,pushLoading=false,pushGeneration=0;
function resetPushSettings(){
  pushGeneration++;pushPrefs=null;pushDevice=null;pushLoading=false;
  el("push-settings-note").textContent="";
}
function webPushSupported(){return Boolean(navigator.serviceWorker&&window.PushManager&&window.Notification);}
function renderPushSettings(){
  const show=activeView==="app-settings"&&Boolean(account);
  el("push-settings-panel").hidden=!show;
  if(!show)return;
  const usable=!busy&&!pushLoading&&!offlineSnapshot&&Boolean(pushPrefs);
  for(const id of ["push-chat","push-schedule"])el(id).disabled=!usable;
  el("push-save").disabled=!usable||(el("push-chat").checked===pushPrefs?.chat&&el("push-schedule").checked===pushPrefs?.schedule);
  const state=el("push-device-note"),toggle=el("push-device-toggle");
  const supported=webPushSupported();
  const enabled=Boolean(pushDevice?.registered&&pushDevice?.local&&window.Notification?.permission==="granted");
  state.textContent=offlineSnapshot?"Нет соединения.":!supported?"Для уведомлений на iPhone/iPad открой TrenDay с экрана «Домой».":window.Notification.permission==="denied"?"Разреши уведомления TrenDay в настройках устройства.":enabled?"Уведомления включены на этом устройстве.":pushDevice?.registered?"Подписка требует повторного включения.":pushLoading?"Проверяем…":"Уведомления выключены.";
  toggle.textContent=enabled?"Отключить уведомления":"Включить уведомления";
  toggle.disabled=!usable||!supported||window.Notification?.permission==="denied"||!pushDevice;
}
async function pushRegistration(){
  const existing=await navigator.serviceWorker.getRegistration("./");
  if(existing?.active)return existing;
  await navigator.serviceWorker.register("./sw.js",{scope:"./"});
  let timer;
  try{return await Promise.race([navigator.serviceWorker.ready,new Promise((_,reject)=>{timer=setTimeout(()=>reject(Error("Обновляется приложение. Повтори попытку.")),10000);})]);}
  finally{clearTimeout(timer);}
}
async function loadPushSettings(){
  if(!account||offlineSnapshot||activeView!=="app-settings"||pushLoading)return;
  const uid=account.id,gen=++pushGeneration;
  pushLoading=true;renderPushSettings();
  try{
    const prefs=await api("/notifications/preferences");
    if(gen!==pushGeneration||account?.id!==uid||activeView!=="app-settings")return;
    pushPrefs=prefs;el("push-chat").checked=prefs.chat;el("push-schedule").checked=prefs.schedule;
    if(webPushSupported()){
      const data=await api("/notifications/web-push");
      const reg=await navigator.serviceWorker.getRegistration("./");
      const sub=reg?.active?await reg.pushManager.getSubscription():null;
      if(gen!==pushGeneration||account?.id!==uid||activeView!=="app-settings")return;
      pushDevice={...data,local:Boolean(sub)};
    }
  }catch(error){if(gen===pushGeneration)el("push-settings-note").textContent=error.message||"Не удалось загрузить настройки.";}
  finally{if(gen===pushGeneration){pushLoading=false;renderPushSettings();}}
}
for(const id of ["push-chat","push-schedule"])el(id).addEventListener("change",renderPushSettings);
el("push-save").addEventListener("click",()=>{
  if(busy||offlineSnapshot||!pushPrefs||!account||el("push-save").disabled)return;
  run(async()=>{
    const result=await api("/notifications/preferences",{chat:el("push-chat").checked,schedule:el("push-schedule").checked});
    pushPrefs=result;el("push-chat").checked=result.chat;el("push-schedule").checked=result.schedule;el("push-settings-note").textContent="Настройки сохранены.";renderPushSettings();
  });
});
function vapidBytes(value){
  const padded=value+"=".repeat((4-value.length%4)%4);
  return Uint8Array.from(atob(padded.replace(/-/g,"+").replace(/_/g,"/")),c=>c.charCodeAt(0));
}
el("push-device-toggle").addEventListener("click",()=>{
  if(busy||offlineSnapshot||!pushDevice||!webPushSupported()||!account)return;
  const enabled=pushDevice.registered&&pushDevice.local&&window.Notification.permission==="granted";
  // Request permission within the original click, before any network await.
  const permission=enabled?Promise.resolve("granted"):window.Notification.requestPermission();
  run(async()=>{
    if(await permission!=="granted"){el("push-settings-note").textContent="Разрешение не предоставлено.";return;}
    const reg=await pushRegistration();
    let sub=await reg.pushManager.getSubscription();
    if(enabled){
      await api("/notifications/web-push",{enabled:false});
      pushDevice={...pushDevice,registered:false,local:false};
      if(sub)await sub.unsubscribe().catch(()=>false);
    }else{
      const key=vapidBytes(pushDevice.publicKey);
      if(sub?.options?.applicationServerKey){
        const current=new Uint8Array(sub.options.applicationServerKey);
        if(current.length!==key.length||current.some((v,i)=>v!==key[i])){await sub.unsubscribe();sub=null;}
      }
      if(!sub)sub=await reg.pushManager.subscribe({userVisibleOnly:true,applicationServerKey:key});
      await api("/notifications/web-push",{enabled:true,subscription:sub.toJSON()});
      pushDevice={...pushDevice,registered:true,local:true};
    }
    el("push-settings-note").textContent=enabled?"Уведомления отключены.":"Уведомления включены.";
  });
});
function refreshSettingsZone(){
  const zone=currentGroup&&(workSettings?.timezone||(calendarData&&calendarData.timezone));
  el("app-zone-row").hidden=!zone;el("app-zone").textContent=zone||"";
  el("app-sync-panel").hidden=!account;
}
el("theme").addEventListener("click",async()=>{
  if(!navReady||busy||!await mayLeaveRequests())return;
  settingsReturn=activeView;refreshSettingsZone();show("app-settings");
});
el("app-settings-done").addEventListener("click",()=>{
  if(busy)return;
  if(navDepth>0&&account)history.back();
  else show(account?"profile":(settingsReturn==="app-settings"?"login":settingsReturn));
});
el("app-sync").addEventListener("click",()=>run(async()=>{
  const result=await api("/me");account=result.account;groups=result.groups;
  el("account-name").textContent=account.name;el("account-email").textContent=account.email||"";
  if(currentGroup&&!groups.some(g=>g.id===currentGroup.id)){currentGroup=null;calendarData=null;workSettings=null;}
  if(currentGroup){
    await openGroup(currentGroup.id,true,false);
    calendarData=await api("/groups/"+encodeURIComponent(currentGroup.id)+"/calendar?attendance=true"+(calendarData?.week?"&week="+encodeURIComponent(calendarData.week):""));
  }
  refreshSettingsZone();message("Данные обновлены.");
},el("app-sync")));
async function api(path, body, cacheRead=true) {
  if(offlineSnapshot&&body!==undefined)throw Error("Офлайн доступно только чтение.");
  if(offlineSnapshot&&!offlineChecking)throw Error("Нет соединения. Нажми «Обновить».");
  if(navigator.onLine===false){const error=Error("Нет подключения.");error.networkFailure=true;throw error;}
  if(path==="/login"||path==="/register")await offlineStore?.clear();
  const epoch=offlineStore?.epoch(), uid=account?.id;
  const controller = new AbortController();
  const timer = setTimeout(()=>controller.abort(),15000);
  try {
    const options = {cache:"no-store",credentials:"same-origin",signal:controller.signal};
    if (body !== undefined) Object.assign(options,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(body)});
    let response;
    try{response=await fetch("/api/accounts"+path,options);}catch(error){error.networkFailure=true;throw error;}
    const data=await response.json().catch(()=>({}));
    if (!response.ok) {
      if(response.status===401||response.status===403)await offlineStore?.clear();
      else if(response.status===404&&path.startsWith("/groups/")&&!path.includes("/chat/photo?"))await offlineStore?.forgetGroup(path.split("/")[2],epoch);
      const error=new Error(typeof data.detail==="string"?data.detail:"Ошибка сервера.");error.status=response.status;throw error;
    }
    if(path==="/me")await offlineStore?.me(data,epoch);
    else if(path==="/logout"){await offlineStore?.clear();offlineStore?.signedOut();}
    else if(body===undefined&&cacheRead){const parts=path.split("?")[0].split("/");if(parts.length===4&&parts[1]==="groups"&&["calendar","requests"].includes(parts[3]))await offlineStore?.put(parts[2],parts[3],data,epoch,uid);}
    return data;
  } finally {clearTimeout(timer);}
}
async function run(action, button) {
  if(busy)return;
  busy=true;message();if(el("requests-feedback"))el("requests-feedback").textContent="";if(button)button.disabled=true;
  try {await action();if(chatMotionUpdate)await chatMotionUpdate;}
  catch(error) {
    if(error.status===401 && account){closePayments();account=null;groups=[];currentGroup=null;show("login");}
    else if(account&&isNetworkError(error)&&await enterOffline()){message("Последняя операция не подтверждена сервером.",true);return;}
    const errorText=error.name==="AbortError"?"Сервер не ответил. Проверь интернет.":error.message||"Не удалось выполнить действие.";
    if(el("name-dialog").open)el("name-note").textContent=errorText;
    else if(el("notifications-dialog").open)el("notifications-note").textContent=errorText;
    else if(activeView==="chat")el("chat-note").textContent=errorText;
    else if(el("exception-dialog").open)el("day-error").textContent=errorText;
    else if(el("month-dialog").open)el("month-detail").textContent=errorText;
    else if(el("announcements-dialog").open)el("announcements-note").textContent=errorText;
    else if(el("support-dialog").open)el("support-note").textContent=errorText;
    else if(el("exercise-dialog").open)el("exercise-note").textContent=errorText;
    else if(el("payments-dialog").open)el("payments-note").textContent=errorText;
    else if(el("member-dialog").open)el("member-dialog-note").textContent=errorText;
    else if(activeView==="calendar"&&requestDirty)reqNote(errorText,true);
    else if(!el("requests").hidden){el("requests-feedback").textContent=errorText;el("requests-feedback").dataset.error="true";}
    else message(errorText,true);
  } finally {busy=false;if(attendanceEditor?.remaining&&!paymentPage)renderAttendance();if(button)button.disabled=Boolean(offlineSnapshot)&&button.dataset.onlineOnly==="true";updateShell();}
}
function registration(role) {
  kind=role;el("reg-title").textContent=role==="trainer"?"Аккаунт тренера":"Аккаунт клиента";
  el("invite-field").hidden=role!=="client";el("reg-invite").required=role==="client";
  el("reg-invite").value=invite;show("registration");
}
function formData(form){return Object.fromEntries(new FormData(form));}
function bindForm(id, fn) {
  const form=el(id);
  form.addEventListener("submit",event=>{event.preventDefault();const button=form.querySelector('button[type="submit"]');run(()=>fn(formData(form),form),button);});
}
function label(tag,text,cls){const node=document.createElement(tag);node.textContent=text;if(cls)node.className=cls;return node;}
// The same search clear action for catalogue and workout picker. Keep input,
// keyboard and result callbacks intact, and animate only the trailing control.
function bindKitSearch(search,clear,onInput){
  function paint(){
    const visible=search.value.length>0;
    clear.dataset.visible=String(visible);clear.disabled=!visible;
    clear.tabIndex=visible?0:-1;clear.setAttribute("aria-hidden",String(!visible));
  }
  search.oninput=()=>{paint();onInput();};
  clear.onclick=()=>{if(clear.disabled)return;search.value="";search.oninput();search.focus?.();};
  paint();
}

function actionButton(text,fn,cls="secondary",local=false){const b=label("button",text,cls);b.type="button";b.dataset.onlineOnly=String(!local);b.disabled=Boolean(offlineSnapshot)&&!local;b.addEventListener("click",()=>{if(!offlineSnapshot||local)run(fn,b);});return b;}
function navigationRow(text,fn,local=false){return actionButton(text,fn,"navigation-row",local);}

el("edit-name").addEventListener("click",()=>{
  if(!account||offlineSnapshot||busy)return;
  el("my-name").value=account.name;el("name-note").textContent="";openOverlay(el("name-dialog"));
});
el("cancel-name").addEventListener("click",()=>{if(!busy)el("name-dialog").close();});
el("name-dialog").addEventListener("cancel",e=>{if(busy)e.preventDefault();});
bindForm("name-form",async data=>{
  const id=account?.id;
  if(!id||offlineSnapshot)return;
  const result=await api("/me/name",{name:data.name.trim()});
  if(account?.id!==id)return;
  account=result.account;el("account-name").textContent=account.name;
  el("name-dialog").close();message("ФИО сохранено.");
});
function dashboard() {
  el("account-name").textContent=account.name;el("account-email").textContent=account.email||"";
  el("create-form").hidden=Boolean(offlineSnapshot)||!account.canCreateGroup;el("group-list").replaceChildren();
  if(!groups.length)el("group-list").append(label("p","Пока нет групп."));
  for(const g of groups){
    const button=actionButton("",()=>selectGroup(g.id),"role-card",true);
    const text=label("span","","role-text");text.append(label("strong",g.name),label("small",g.role==="trainer"?"Тренер":"Клиент"));
    const badge=label("span","","group-chat-badge");badge.dataset.chatGroup=g.id;badge.hidden=true;
    button.append(text,badge,label("span","›","arrow"));el("group-list").append(button);
  }
  show("dashboard");
}
async function refreshMe() {
  if(offlineSnapshot&&!offlineChecking){dashboard();return;}
  const result=await api("/me");account=result.account;groups=result.groups;
  if(currentGroup&&!groups.some(g=>g.id===currentGroup.id))currentGroup=null;
  dashboard();
  if(invite){el("join-token").value=invite;show("join");}
}
function groupLogoSrc(value){
  return typeof value==="string"&&value.length<=174764&&/^[A-Za-z0-9+/]+={0,2}$/.test(value)?"data:image/png;base64,"+value:"";
}
function setGroupLogo(id,value){
  const img=el(id),src=groupLogoSrc(value);
  img.hidden=!src;
  if(src)img.src=src;else img.removeAttribute("src");
}
function renderGroupProfile(){
  const p=groupProfile;
  el("group-profile-details").hidden=currentGroup?.role==="trainer"||!p||!(p.gym||p.address||groupLogoSrc(p.logo));
  el("group-gym").textContent=p?.gym||"";el("group-gym").hidden=!p?.gym;
  el("group-address").textContent=p?.address||"";el("group-address").hidden=!p?.address;
  setGroupLogo("group-logo",p?.logo);
}
function clearGroupProfileEditor(){
  removeGroupLogo=false;el("group-profile-gym").value="";el("group-profile-address").value="";
  el("group-profile-file").value="";el("group-profile-note").textContent="";
  el("group-profile-remove").hidden=true;setGroupLogo("group-profile-preview",null);
}
function renderGroupProfileEditor(){
  clearGroupProfileEditor();
  el("group-profile-gym").value=groupProfile?.gym||"";el("group-profile-address").value=groupProfile?.address||"";
  setGroupLogo("group-profile-preview",groupProfile?.logo);
  el("group-profile-remove").hidden=!groupLogoSrc(groupProfile?.logo);
}
async function prepareGroupLogo(file){
  if(!file||file.size<1||file.size>15*1024*1024||!["image/png","image/jpeg"].includes(file.type))throw Error("Выбери PNG или JPEG до 15 МБ.");
  const url=URL.createObjectURL(file);
  try{
    const img=new Image();await new Promise((resolve,reject)=>{img.onload=resolve;img.onerror=()=>reject(Error("Не удалось прочитать логотип."));img.src=url;});
    if(!img.naturalWidth||!img.naturalHeight||img.naturalWidth*img.naturalHeight>50000000)throw Error("Слишком большое разрешение.");
    const scale=Math.min(1,256/Math.max(img.naturalWidth,img.naturalHeight));
    const canvas=document.createElement("canvas");canvas.width=Math.max(1,Math.round(img.naturalWidth*scale));canvas.height=Math.max(1,Math.round(img.naturalHeight*scale));
    const ctx=canvas.getContext("2d");if(!ctx)throw Error("Не удалось обработать логотип.");
    ctx.drawImage(img,0,0,canvas.width,canvas.height);
    const png=canvas.toDataURL("image/png").split(",")[1];if(png&&png.length<=699052)return png;
    throw Error("Не удалось уменьшить логотип.");
  }finally{URL.revokeObjectURL(url);}
}
async function openGroup(id, preserve=false, render=true) {
  const local=offlineSnapshot&&!offlineChecking;
  const result=local?{group:groups.find(g=>g.id===id)}:await api("/groups/"+encodeURIComponent(id));
  if(!result.group)throw Error("Группа недоступна.");
  if(currentGroup?.id!==result.group.id||currentGroup?.role!==result.group.role){closeGroupActions();closePayments();clearChat();calendarData=null;selectedDate="";requestData=null;requestChoices={};requestSkip=false;reqDirty(false);}
  currentGroup=result.group;workSettings=result.workSettings||null;groupTariff=result.tariff||null;groupProfile=local?null:result.profile||null;renderGroupProfile();el("group-title").textContent=currentGroup.role==="client"?"Анкета":currentGroup.name;
  el("group-role").hidden=currentGroup.role==="trainer";
  el("group-role").textContent=currentGroup.name;
  el("trainer-tools").hidden=currentGroup.role!=="trainer";el("exercise-open").disabled=Boolean(local);
  if(!preserve){newToken="";el("new-invite").hidden=true;el("invite-output").value="";}
  el("members").replaceChildren();el("active-invites").replaceChildren();
  const clients=(result.members||[]).filter(m=>m.role==="client"&&m.id!==account?.id);
  if(currentGroup.role==="trainer"&&!clients.length)el("members").append(label("p",local?"Сведения об участниках обновятся после подключения.":"Пока нет клиентов."));
  for(const m of clients){
    const row=label("button","","member-row");row.type="button";const info=label("span","","role-text");
    info.append(label("strong",m.name),label("small",m.role==="trainer"?"Тренер":m.status==="blocked"?"Заблокирован":m.status==="removed"?"Исключён":"Клиент"));
    row.append(info);
    row.append(label("span","","td-icon td-icon-chevron-right"));
    row.addEventListener("click",()=>{if(!busy&&!offlineSnapshot&&currentGroup?.id===id){if(m.status==="active")run(()=>openPayments(m),row);else memberDialog(m);}});
    el("members").append(row);
  }
  for(const inv of result.invitations||[]){
    const row=label("div","","invite-row");
    row.append(label("span","До "+new Date(inv.expiresAt).toLocaleDateString("ru-RU")),actionButton("Отозвать",async()=>{await api("/groups/"+id+"/invitations/"+inv.id+"/revoke",{});await openGroup(id,false,false);message("Приглашение отозвано.");},"text-button"));
    el("active-invites").append(row);
  }
  if(render)show("group");
}
let workoutIndex=null;
const workoutSections=["format","program","training","attendance","progress"];
function clearClientPlan(){
  const body=el("client-plan");body.hidden=true;body.replaceChildren();
}
function clientPlan(day){
  if(currentGroup?.role!=="client"||activeView!=="calendar"||offlineSnapshot)return clearClientPlan();
  const body=el("client-plan");body.hidden=false;
  body.replaceChildren(navigationRow("Тренировка",()=>loadWorkouts(day.slice(0,7),day)));
}
function workoutCurrent(p){return workoutIndex===p&&activeView==="workouts"&&account?.id===p.uid&&currentGroup?.id===p.gid&&!offlineSnapshot;}
let pendingConfirmation=null;
function finishConfirmation(accepted){
  const resolve=pendingConfirmation;pendingConfirmation=null;
  if(el("app-confirm-dialog").open)el("app-confirm-dialog").close();
  resolve?.(accepted);
}
function confirmNotice(title){
  if(pendingConfirmation)return Promise.resolve(false);
  el("app-confirm-title").textContent=title;
  return new Promise(resolve=>{pendingConfirmation=resolve;openOverlay(el("app-confirm-dialog"));});
}
el("app-confirm-yes").addEventListener("click",()=>finishConfirmation(true));
el("app-confirm-no").addEventListener("click",()=>finishConfirmation(false));
el("app-confirm-dialog").addEventListener("cancel",e=>{e.preventDefault();finishConfirmation(false);});
el("app-confirm-dialog").addEventListener("close",()=>{if(!el("app-confirm-dialog").open&&pendingConfirmation)finishConfirmation(false);});
async function workoutCanLeave(){return !workoutIndex?.dirty||await confirmNotice("Выйти без сохранения результатов?");}
function workoutMonthShift(month,delta){
  const [y,m]=month.split("-").map(Number),date=new Date(Date.UTC(y,m-1+delta,1));
  return date.toISOString().slice(0,7);
}
async function loadWorkouts(month="",day=""){
  if(!account||!currentGroup)return;
  if(activeView==="workouts"&&!await workoutCanLeave())return;
  const p={gid:currentGroup.id,uid:account.id,trainer:currentGroup.role==="trainer",month,selected:day,dirty:false};
  workoutIndex=p;await show("workouts");
  const body=el("workouts-body");
  if(offlineSnapshot){body.replaceChildren(label("p","Тренировки доступны после подключения к интернету.","hint"));return;}
  body.replaceChildren(label("p","Загрузка тренировок…","hint"));
  try{
    p.data=await api("/groups/"+p.gid+"/workouts"+(month?"?month="+encodeURIComponent(month):""));
    if(!workoutCurrent(p))return;
    p.month=p.data.month;
    p.selected=day.startsWith(p.month+"-")?day:p.data.today.startsWith(p.month+"-")?p.data.today:p.month+"-01";
    persistRoute("workouts",true);renderWorkoutIndex(p);
  }catch(error){
    if(!workoutCurrent(p))return;
    if(error.status===401){account=null;currentGroup=null;groups=[];show("login");return;}
    body.replaceChildren(actionButton("Повторить загрузку",()=>loadWorkouts(month,day)));
  }
}
function trainingLinks(body,open){
  const group=label("div","","navigation-group");
  for(const key of workoutSections){const row=navigationRow(cardSections[key],()=>open(key));row.dataset.section=key;group.append(row);}
  body.append(group);
}
function renderTrainingHome(p,body){
  body.append(label("strong",p.data.card.name||p.member?.name||account.name),label("p",numericDate(p.trainingDay),"hint"));
  trainingLinks(body,key=>cardNavigate(p,key));
}
async function openWorkoutCard(index,member,key="home"){
  if(!workoutCurrent(index))return;
  const path="/groups/"+index.gid+"/payments",data=await api(path+(index.trainer?"?clientId="+encodeURIComponent(member.id):""));
  if(!workoutCurrent(index))return;
  const p={gid:index.gid,uid:index.uid,trainer:index.trainer,member,path,data,entry:key,screen:"home",trainingOnly:true,trainingDay:index.selected};
  paymentPage=p;
  try{
    if(key==="home")renderPayments();else await cardNavigate(p,key);
    if(paymentPage===p)openOverlay(el("payments-dialog"));
  }finally{if(paymentPage===p&&!el("payments-dialog").open)closePayments();}
}
function renderWorkoutIndex(p){
  if(!workoutCurrent(p))return;
  const body=el("workouts-body"),d=p.data;body.replaceChildren();
  if(p.trainer){
    const date=new Date(p.selected+"T00:00:00Z");
    const hero=label("div","","workout-date-hero"),meta=label("div","","workout-date-meta");
    const weekday=new Intl.DateTimeFormat("ru-RU",{weekday:"long",timeZone:"UTC"}).format(date);
    const monthYear=new Intl.DateTimeFormat("ru-RU",{day:"numeric",month:"long",year:"numeric",timeZone:"UTC"}).format(date).replace(/^\d+\s+/,"");
    meta.append(label("span",weekday),label("small",monthYear));
    hero.append(label("strong",String(date.getUTCDate())),meta);body.append(hero);
    if(d.clients?.length){
      const picker=label("details","","workout-client-picker"),summary=label("summary","Выбрать клиента"),list=label("div","","navigation-group");
      for(const row of d.clients)list.append(navigationRow(row.name,()=>openWorkoutCard(p,{id:row.clientId,name:row.name})));
      picker.append(summary,list);body.append(picker);
    }
  }
  const calendar=label("div","","form-card workout-month"+(p.trainer?" workout-month-trainer":"")),head=label("div","","workout-month-head"),[y,m]=p.month.split("-").map(Number);
  const title=new Intl.DateTimeFormat("ru-RU",{month:"long",year:"numeric",timeZone:"UTC"}).format(new Date(Date.UTC(y,m-1,1)));
  function arrow(delta,caption){
    const b=actionButton("",()=>loadWorkouts(workoutMonthShift(p.month,delta)),"icon-button");
    b.setAttribute("aria-label",caption);b.append(label("span","","td-icon td-icon-chevron-"+(delta<0?"left":"right")));return b;
  }
  head.append(arrow(-1,"Предыдущий месяц"),label("strong",title),arrow(1,"Следующий месяц"));calendar.append(head);
  const grid=label("div","","workout-month-grid");
  for(const weekday of ["Пн","Вт","Ср","Чт","Пт","Сб","Вс"])grid.append(label("small",weekday));
  const offset=(new Date(Date.UTC(y,m-1,1)).getUTCDay()+6)%7,total=new Date(Date.UTC(y,m,0)).getUTCDate();
  for(let i=0;i<offset;i++)grid.append(label("span",""));
  for(let n=1;n<=total;n++){
    const day=p.month+"-"+String(n).padStart(2,"0"),rows=d.days[day]||[],done=rows.some(r=>r.completed),pending=rows.some(r=>!r.completed);
    const b=actionButton("",async()=>{if(day===p.selected||!await workoutCanLeave())return;p.selected=day;p.dirty=false;persistRoute("workouts",true);renderWorkoutIndex(p);},"workout-day",true);
    b.setAttribute("aria-label",numericDate(day)+(done?" · состоялась":"")+(pending?" · не завершена":""));
    b.setAttribute("aria-pressed",String(day===p.selected));b.dataset.today=String(day===d.today);
    const dots=label("span","","workout-day-dots");
    if(done)dots.append(label("i","","workout-done"));if(pending)dots.append(label("i","","workout-pending"));
    b.append(label("span",String(n),"workout-date-number"),dots);grid.append(b);
  }
  const legend=label("div","","workout-legend");legend.append(label("span","● Состоялась","workout-done-text"),label("span","● Не завершена","workout-pending-text"));
  calendar.append(grid,legend);body.append(calendar);if(!p.trainer)body.append(label("h3",numericDate(p.selected)));
  if(p.trainer){
    const rows=d.days[p.selected]||[],group=label("div","","navigation-group");
    for(const row of rows){
      const name=row.name,times=(row.times||[]).map(t=>t.start+"–"+t.end),status=row.completed?"Состоялась":row.absent?"Пропуск":"Не завершена";
      const b=navigationRow("",()=>openWorkoutCard(p,{id:row.clientId,name}));
      const text=label("span","","workout-member"),details=label("span","","workout-member-details"),values=label("span","","workout-member-times");
      details.append(label("small",status,row.completed?"workout-done-text":"workout-pending-text"));
      for(const value of times)values.append(label("small",value));
      if(times.length)details.append(values);
      text.append(label("strong",name),details);b.append(text);group.append(b);
    }
    if(!rows.length)body.append(label("p","На этот день тренировок нет.","hint"));else body.append(group);
  }else{
    trainingLinks(body,key=>openWorkoutCard(p,null,key));
    const actual=label("div","","field");body.append(actual);
    void loadWorkoutDay(p,actual);
  }
}
async function loadWorkoutDay(p,body){
  const day=p.selected,current=()=>workoutCurrent(p)&&p.selected===day&&body.isConnected;
  body.replaceChildren(label("p","Загрузка программы…","hint"));
  try{
    const d=await api("/groups/"+p.gid+"/programs?day="+encodeURIComponent(day));
    if(!current())return;body.replaceChildren();
    if(!d.plan.length){body.append(label("p","На эту дату программа не составлена.","hint"));return;}
    renderWorkout(body,d,async(action,rows)=>{
      const next=await api("/groups/"+p.gid+"/programs",{action,rows,clientId:p.uid,date:day,revision:d.revision});
      if(current()){p.dirty=false;if(action==="finish")await loadWorkouts(p.month,day);else await loadWorkoutDay(p,body);}
      return next;
    },()=>{p.dirty=true;});
  }catch(error){if(current())body.replaceChildren(actionButton("Повторить загрузку",()=>loadWorkoutDay(p,body)));}
}
document.addEventListener("click",async event=>{
  if(event.target.closest?.(".theme-picker button"))hapticTick();
  const button=event.target.closest("[data-go]");if(!button||busy)return;
  message();const target=button.dataset.go;
  if(offlineSnapshot&&!["dashboard","group","calendar","calendar-back","requests"].includes(target))return;
  if(!await mayLeaveRequests())return;
  if(target==="trainer"||target==="client")registration(target);
  else if(target==="dashboard"&&account)run(refreshMe,button);
  else if(target==="group"&&currentGroup)run(()=>openGroup(currentGroup.id),button);
  else if(target==="settings"&&currentGroup?.role==="trainer")openSettings();
  else if(target==="work"&&currentGroup?.role==="trainer")openWork();
  else if(target==="calendar"&&currentGroup)run(()=>loadCalendar(),button);
  else if(target==="calendar-back"&&calendarData)renderCalendar();
  else if(target==="requests"&&currentGroup)run(()=>loadRequests(),button);
  else if(target==="join"&&account){el("join-token").value=invite;show("join");}
  else if(target==="login")show("login");
});
bindForm("register-form",async(data,form)=>{data.kind=kind;try{await api("/register",data);invite="";await enterApp();message("Аккаунт создан.");}finally{form.elements.password.value="";form.elements.testCode.value="";}});
bindForm("login-form",async(data,form)=>{try{await api("/login",data);await enterApp();}finally{form.elements.password.value="";}});
function closeRecovery(){
  for(const key of ["create","reset"]){const d=el("recovery-"+key+"-dialog");if(d.open)d.close();el("recovery-"+key+"-note").textContent="";}
  for(const id of ["recovery-current","recovery-output","recovery-email","recovery-code","recovery-new","recovery-repeat"])el(id).value="";
  el("recovery-output").hidden=true;
}
for(const key of ["create","reset"]){
  el("recovery-"+key+"-close").addEventListener("click",closeRecovery);
  el("recovery-"+key+"-dialog").addEventListener("cancel",e=>{e.preventDefault();closeRecovery();});
}
el("recovery-create-open").addEventListener("click",()=>{if(!account||busy||offlineSnapshot)return;closeRecovery();openOverlay(el("recovery-create-dialog"));});
el("recovery-reset-open").addEventListener("click",()=>{if(busy)return;closeRecovery();el("recovery-email").value=el("login-email").value;openOverlay(el("recovery-reset-dialog"));});
el("recovery-create-form").addEventListener("submit",e=>{
  e.preventDefault();if(busy||!account||offlineSnapshot)return;
  const uid=account.id,dialog=el("recovery-create-dialog"),password=el("recovery-current").value;el("recovery-current").value="";
  el("recovery-output").value="";el("recovery-output").hidden=true;
  run(async()=>{try{
    const r=await api("/recovery/create",{password});
    if(account?.id!==uid||!dialog.open||document.visibilityState==="hidden")return;
    if(typeof r.code!=="string"||!/^[-_A-Za-z0-9]{43}$/.test(r.code))throw Error("Не удалось получить код.");
    el("recovery-output").value=r.code;el("recovery-output").hidden=false;el("recovery-create-note").textContent="Сохрани код сейчас. Он больше не будет показан.";
  }catch(error){if(dialog.open)el("recovery-create-note").textContent=error.message;}},el("recovery-create-submit"));
});
el("recovery-reset-form").addEventListener("submit",e=>{
  e.preventDefault();if(busy)return;
  const dialog=el("recovery-reset-dialog"),email=el("recovery-email").value.trim(),code=el("recovery-code").value.trim(),password=el("recovery-new").value;
  if(password!==el("recovery-repeat").value){el("recovery-reset-note").textContent="Пароли не совпадают.";return;}
  for(const id of ["recovery-code","recovery-new","recovery-repeat"])el(id).value="";
  run(async()=>{try{
    await api("/recovery/reset",{email,code,password});await offlineStore?.clear();offlineStore?.signedOut();closeRecovery();el("login-email").value=email;el("login-password").value="";message("Пароль изменён. Войди с новым паролем.");
  }catch(error){if(dialog.open)el("recovery-reset-note").textContent=error.message;}},el("recovery-reset-submit"));
});
document.addEventListener("visibilitychange",()=>{if(document.visibilityState==="hidden")closeRecovery();});
function clearInviteOutput(){
  newToken="";el("new-invite").hidden=true;el("invite-output").value="";el("invite-note").textContent="";
}
function closeGroupActionMenu(){
  if(el("group-action-menu").open)el("group-action-menu").close();
  el("group-add-open").setAttribute("aria-expanded","false");
}
function closeGroupActions(){
  closeGroupActionMenu();
  for(const id of ["invite-dialog","group-create-dialog"])if(el(id).open)el(id).close();
  clearInviteOutput();el("group-create-name").value="";el("group-create-note").textContent="";
}
function canUseGroupActions(){return !busy&&!offlineSnapshot&&activeView==="group"&&currentGroup?.role==="trainer";}
el("group-add-open").addEventListener("click",()=>{
  if(!canUseGroupActions()||el("group-action-menu").open)return;
  hapticTick();openOverlay(el("group-action-menu"),el("group-add-open"));el("group-add-open").setAttribute("aria-expanded","true");
});
el("group-action-close").addEventListener("click",closeGroupActionMenu);
el("group-action-menu").addEventListener("close",()=>el("group-add-open").setAttribute("aria-expanded","false"));
el("group-settings-open").addEventListener("click",()=>{
  if(!canUseGroupActions())return;
  hapticTick();openSettings();
});
el("invite-open").addEventListener("click",()=>{
  if(!canUseGroupActions())return;
  closeGroupActionMenu();
  el("invite-heading").textContent=currentGroup.name;
  openOverlay(el("invite-dialog"));
});
el("invite-dialog").addEventListener("close",clearInviteOutput);
el("invite-close").addEventListener("click",closeGroupActions);
el("group-create-open").addEventListener("click",()=>{
  if(!canUseGroupActions()||!account?.canCreateGroup)return;
  closeGroupActionMenu();el("group-create-note").textContent="";openOverlay(el("group-create-dialog"));
});
el("group-create-close").addEventListener("click",closeGroupActions);
async function createGroup(data,form){
  if(!account?.canCreateGroup||offlineSnapshot)return;
  const result=await api("/groups",data);
  form.reset();closeGroupActions();await refreshMe();await openGroup(result.group.id);message("Группа создана.");
}
bindForm("create-form",createGroup);
bindForm("group-create-form",createGroup);
bindForm("join-form",async(data,form)=>{const result=await api("/join",data);invite="";form.reset();await refreshMe();await openGroup(result.groupId);message("Ты присоединился к группе.");});
el("logout").addEventListener("click",()=>run(async()=>{
  if(!await confirmAction("Выйти из аккаунта?",offlineSnapshot?"Локальная копия будет удалена. Серверный выход без сети подтвердить нельзя.":"","Выйти"))return;
  if(offlineSnapshot){
    if(webPushSupported())try{
      const cleanup=(async()=>{const reg=await navigator.serviceWorker.getRegistration("./");const sub=await reg?.pushManager.getSubscription();if(sub)await sub.unsubscribe();})();
      let timer;try{await Promise.race([cleanup,new Promise(resolve=>{timer=setTimeout(resolve,1500);})]);}finally{clearTimeout(timer);}
    }catch{}
    if(!await offlineStore.signOut()){message("Не удалось удалить локальные данные.",true);return;}
    offlineSnapshot=null;
  }else{await offlineStore?.clear();await api("/logout",{});}
  closePayments();calendarData=null;requestData=null;requestChoices={};requestSkip=false;reqDirty(false);account=null;groups=[];currentGroup=null;invite="";newToken="";el("invite-output").value="";show("login");message("Ты вышел из аккаунта.");},el("logout")));
el("make-invite").addEventListener("click",()=>run(async()=>{
  const id=currentGroup.id;const result=await api("/groups/"+id+"/invitations",{});newToken=result.token;el("invite-output").value=newToken;el("new-invite").hidden=false;await openGroup(id,true,false);message("Приглашение создано. Передай код клиенту.");
},el("make-invite")));
async function copy(value){try{await navigator.clipboard.writeText(value);message("Скопировано.");}catch{el("invite-output").focus();el("invite-output").select();message("Скопируй код из поля вручную.");}}
el("copy-invite").addEventListener("click",()=>{if(newToken)copy(newToken);});
el("copy-link").addEventListener("click",()=>{if(newToken)copy(location.origin+location.pathname+"#join="+encodeURIComponent(newToken));});


function memberDialog(m) {
  const dialog=el("member-dialog"), actions=el("member-actions");
  el("member-dialog-name").textContent=m.name;actions.replaceChildren();
  el("member-dialog-note").textContent="Действия относятся только к этой группе.";
  const options=m.status==="blocked"?[["unblock","Разблокировать","Вернуть клиенту доступ к группе?"]]:m.status==="removed"?[["block","Заблокировать","Запретить повторное вступление по приглашению?"]]:[["block","Заблокировать","Клиент потеряет доступ к группе до разблокировки. Медицинская анкета и согласие будут сброшены."],["remove","Исключить из группы","Клиент потеряет доступ, но сможет вступить по новому приглашению. Медицинская анкета и согласие будут сброшены."]];
  for(const [action,title,description] of options){
    const button=label("button",title,action==="unblock"?"primary":"danger-button");button.type="button";
    button.addEventListener("click",()=>{
      el("member-dialog-note").textContent=description;actions.replaceChildren();
      actions.append(actionButton("Подтвердить",async()=>{await api("/groups/"+currentGroup.id+"/members/"+m.id+"/status",{action});dialog.close();closePayments();await openGroup(currentGroup.id);message("Статус изменён.");},action==="unblock"?"primary":"danger-button"));
    });actions.append(button);
  }openOverlay(dialog);
}
el("member-cancel").addEventListener("click",()=>{if(!busy)el("member-dialog").close();});
const exerciseCategories={legs:"Ноги",glutes:"Ягодицы",back:"Спина",chest:"Грудь",shoulders:"Плечи",arms:"Руки",core:"Кор",cardio:"Кардио",mobility:"Мобильность",other:"Другое"};
const exerciseUnits={kg:"Килограммы",machine:"Единицы тренажёра",bodyweight:"Вес тела",seconds:"Секунды",minutes:"Минуты"};
let exercisePage=null;
function closeExercises(){
  exercisePage=null;el("exercise-body").replaceChildren();el("exercise-note").textContent="";
  if(el("exercise-dialog").open)el("exercise-dialog").close();
}
async function openExercises(){
  if(offlineSnapshot||currentGroup?.role!=="trainer")return;
  const gid=currentGroup.id,uid=account?.id,path="/groups/"+gid+"/exercises";
  const data=await api(path);
  if(currentGroup?.id!==gid||account?.id!==uid||offlineSnapshot)return;
  exercisePage={gid,uid,path,data,query:"",category:"",archive:false,editing:null};
  renderExercises();openOverlay(el("exercise-dialog"));
}
function profileHeading(key,title,nested){
  const dialog=el(key+"-dialog");
  dialog.dataset.nested=String(nested);
  dialog.scrollTop=0;
  el(key+"-title").textContent=title;
  el(key+"-close").setAttribute("aria-label",nested?"Назад":"Закрыть");
}
function profileChoice(title,options,value,change,emptyLabel="Не указано",dialogName="payment-picker"){
  const entries=Array.isArray(options)?options:Object.entries(options);
  const button=label("button",entries.find(([key])=>key===String(value??""))?.[1]??emptyLabel,"secondary profile-choice");button.type="button";button.value=String(value??"");
  button.setAttribute("aria-haspopup","dialog");
  button.setAttribute("aria-label",title+": "+button.textContent);
  button.onclick=()=>{
    if(busy)return;
    const dialog=el(dialogName);
    if(dialog.open)return;
    dialog.setAttribute("aria-label",title);dialog.replaceChildren(label("strong",title));
    const choose=(key,text)=>{if(busy||offlineSnapshot){dialog.close();return;}button.value=key;button.textContent=text;button.setAttribute("aria-label",title+": "+text);dialog.close();change?.(key);};
    if(entries.length>5){
      const row=label("div","","date-drums choice-drums"),wheel=label("div","","date-drum");
      wheel.tabIndex=0;wheel.setAttribute("role","spinbutton");wheel.setAttribute("aria-label",title);
      wheel.setAttribute("aria-valuemin","0");wheel.setAttribute("aria-valuemax",String(entries.length-1));
      wheel.append(...entries.map(([,text])=>label("span",text)));row.append(wheel);dialog.append(row);
      const read=()=>Math.min(entries.length-1,Math.max(0,Math.round(wheel.scrollTop/44)));
      function focusValue(){
        const i=read();wheel.setAttribute("aria-valuenow",String(i));wheel.setAttribute("aria-valuetext",entries[i][1]);
        wheel.querySelector(".chosen")?.classList.remove("chosen");wheel.children[i].classList.add("chosen");
      }
      wheel.addEventListener("scroll",focusValue);
      wheel.addEventListener("click",e=>{if(e.target!==wheel){const i=Array.from(wheel.children).indexOf(e.target);if(i>=0){wheel.scrollTop=i*44;focusValue();}}});
      wheel.addEventListener("keydown",e=>{if(["ArrowDown","ArrowUp"].includes(e.key)){e.preventDefault();wheel.scrollTop+=(e.key==="ArrowDown"?44:-44);focusValue();}});
      const done=label("button","Готово","primary");done.type="button";done.onclick=()=>choose(...entries[read()]);dialog.append(done);
      const cancel=label("button","Отмена","secondary");cancel.type="button";cancel.onclick=()=>dialog.close();dialog.append(cancel);
      openOverlay(dialog);wheel.scrollTop=Math.max(0,entries.findIndex(([key])=>key===button.value))*44;focusValue();return;
    }
    for(const [key,text] of entries){
      const option=label("button",text,"secondary choice-option");option.type="button";option.value=key;
      option.setAttribute("aria-pressed",String(key===button.value));option.onclick=()=>choose(key,text);dialog.append(option);
    }
    const cancel=label("button","Отмена","secondary");cancel.onclick=()=>dialog.close();
    dialog.append(cancel);openOverlay(dialog,button);dialog.scrollTop=0;
  };
  return button;
}
async function exerciseBack(){
  if(busy)return;
  const p=exercisePage;
  if(p?.workout){
    if(await confirmAction("Выйти без сохранения?","Изменения комплекса будут потеряны.","Выйти")&&exercisePage===p){p.workout=null;renderTemplates(p);}
    return;
  }
  if(p?.templates){p.templates=null;renderExercises();return;}
  if(exercisePage?.editing){exercisePage.editing=null;renderExercises();}
  else closeExercises();
}
el("exercise-add").onclick=()=>{
  const p=exercisePage;if(!p||busy||p.archive||p.editing)return;
  p.editing={id:crypto.randomUUID(),revision:0,name:"",category:p.category||"other",unit:"kg",archived:false};
  renderExercises();
};
function kitArchiveTabs(archived,onChange){
  const tabs=label("div","","kit-segments");
  tabs.dataset.count="2";tabs.setAttribute("role","group");tabs.setAttribute("aria-label","Активные и архивные");
  let active=archived?1:0;
  const buttons=["Активные","Архив"].map((caption,i)=>{
    const b=label("button",caption,"secondary");b.type="button";
    b.onclick=()=>{if(busy||active===i)return;active=i;paint();onChange(i===1);};return b;
  });
  function paint(){tabs.dataset.selected=String(active);buttons.forEach((b,i)=>b.setAttribute("aria-pressed",String(i===active)));}
  tabs.append(...buttons);paint();return tabs;
}
function renderExercises(){
  const p=exercisePage;if(!p)return;
  const body=el("exercise-body");body.replaceChildren();el("exercise-note").textContent="";
  const e=p.editing;
  profileHeading("exercise",e?(e.name?"Изменить упражнение":"Новое упражнение"):"Справочник упражнений",!!e);
  el("exercise-add").hidden=!!e||p.archive;
  el("exercise-search-bar").hidden=!!e;
  if(e){
    const name=document.createElement("input");name.value=e.name;name.maxLength=80;name.placeholder="Название упражнения";
    const category=profileChoice("Категория",exerciseCategories,e.category);
    const unit=profileChoice("Единицы измерения",exerciseUnits,e.unit);
    const save=actionButton("Сохранить",()=>saveExercise(p,{id:e.id,revision:e.revision,name:name.value.trim(),category:category.value,unit:unit.value,archived:e.archived}),"primary");
    save.disabled=!name.value.trim();name.oninput=()=>{save.disabled=!name.value.trim();};
    body.append(label("label","Название"),name,label("label","Категория"),category,label("label","Единицы измерения"),unit,save);
    if(e.name)body.append(actionButton(e.archived?"Восстановить":"В архив",async()=>{
      if(await confirmAction(e.archived?"Восстановить упражнение?":"Убрать в архив?",e.name+" · История упражнения сохраняется."))
        await saveExercise(p,{id:e.id,revision:e.revision,name:e.name,category:e.category,unit:e.unit,archived:!e.archived});
    },"secondary"));
    return;
  }
  const search=el("exercise-search");search.value=p.query;
  const tabs=kitArchiveTabs(p.archive,archive=>{p.archive=archive;el("exercise-add").hidden=archive;listItems();});
  const category=profileChoice("Категория",{"":"Все категории",...exerciseCategories},p.category,key=>{p.category=key;listItems();});
  const list=label("div","","exercise-list"),count=label("div","","hint");
  function listItems(){
    list.replaceChildren();
    const found=p.data.exercises.filter(x=>x.archived===p.archive&&(!p.category||x.category===p.category)&&x.name.toLocaleLowerCase("ru").includes(p.query.trim().toLocaleLowerCase("ru")));
    count.textContent=found.length?"Упражнений: "+found.length:p.archive&&!p.query&&!p.category?"Архив пуст":"Ничего не найдено";
    for(const x of found){
      const row=label("button","","exercise-row");row.type="button";
      row.append(label("strong",x.name),label("small",exerciseCategories[x.category]+" · "+exerciseUnits[x.unit]+(x.custom?" · Своё":""),"hint"));
      row.append(label("span","","td-icon td-icon-chevron-right"));row.onclick=()=>{p.editing={...x};renderExercises();};
      list.append(row);
    }
  }
  bindKitSearch(search,el("exercise-search-clear"),()=>{p.query=search.value;listItems();});
  body.append(navigationRow("Комплексы тренировок",async()=>{
    const data=await api(templatePath(p.gid));if(exercisePage!==p)return;
    p.templates=data.templates;p.oldTemplates=false;renderTemplates(p);
  }),tabs,category,count,list);listItems();
}
async function saveExercise(p,fields){
  if(exercisePage!==p||account?.id!==p.uid||currentGroup?.id!==p.gid||offlineSnapshot)return;
  const next=await api(p.path,fields);
  if(exercisePage!==p)return;p.data=next;p.editing=null;p.archive=fields.archived;
  if(p.category!==fields.category)p.category="";
  if(!fields.name.toLowerCase().includes(p.query.trim().toLowerCase()))p.query="";
  renderExercises();el("exercise-note").textContent="Справочник сохранён.";
}
function chooseGroup(forExercises){
  if(busy||!account||(forExercises&&offlineSnapshot))return;
  const dialog=el("group-picker"),options=el("group-options");
  options.replaceChildren();
  for(const g of groups){
    if(forExercises&&g.role!=="trainer")continue;
    const button=actionButton(g.name,async()=>{
      dialog.close();
      await openGroup(g.id,false,!forExercises);
      if(forExercises){show("profile");await openExercises();}
    },g.id===currentGroup?.id?"primary":"secondary",!forExercises);
    const badge=label("span","","group-chat-badge");badge.dataset.chatGroup=g.id;
    button.append(badge);options.append(button);
  }
  renderChatUnread();openOverlay(dialog);
}
el("group-picker-close").addEventListener("click",()=>el("group-picker").close());
for(const id of ["group-switch","profile-switch"])el(id).addEventListener("click",()=>chooseGroup(false));
el("exercise-open").addEventListener("click",()=>currentGroup?run(openExercises,el("exercise-open")):chooseGroup(true));
el("exercise-close").addEventListener("click",()=>{exerciseBack();});
el("exercise-dialog").addEventListener("cancel",e=>{e.preventDefault();exerciseBack();});
function closeAnnouncements(){
  el("announcements-body").replaceChildren();el("announcements-note").textContent="";
  if(el("announcements-dialog").open)el("announcements-dialog").close();
}
async function openAnnouncements(){
  if(!account||offlineSnapshot)return;
  const uid=account.id;
  const result=await api("/announcements");
  if(account?.id!==uid||offlineSnapshot)return;
  const body=el("announcements-body");body.replaceChildren();
  for(const a of result.announcements){const card=label("div","","form-card");card.append(label("strong",a.title),label("p",a.body),label("p",new Date(a.createdAt).toLocaleString("ru-RU"),"hint"));body.append(card);}
  if(!result.announcements.length){
    const installed=el("support-open").dataset.version;
    const empty=label("div","","profile-empty");
    const status=label("strong","Установленная версия"),version=label("p","TrenDay "+installed,"hint");
    empty.append(status,version,label("p","Новых объявлений нет","hint"));body.append(empty);
    fetch("/api/version",{cache:"no-store",credentials:"same-origin"}).then(r=>r.ok?r.json():null).then(v=>{
      if(v?.app!=="TrenDay"||account?.id!==uid||!empty.isConnected)return;
      if(v.version===installed)status.textContent="Установлена актуальная версия";
      else empty.append(label("p","Версия сервера: "+v.version,"hint"));
    }).catch(()=>{});
  }
  el("announcements-note").textContent="";
  if(!el("announcements-dialog").open)openOverlay(el("announcements-dialog"));
}
el("announcements-open").addEventListener("click",()=>run(openAnnouncements,el("announcements-open")));
el("announcements-close").addEventListener("click",()=>{if(!busy)closeAnnouncements();});
el("announcements-dialog").addEventListener("cancel",e=>{e.preventDefault();if(!busy)closeAnnouncements();});
const supportCategories={login:"Вход",schedule:"Расписание",notifications:"Уведомления",application:"Приложение",other:"Другое"};
const supportStatuses={new:"Новое",in_progress:"В работе",resolved:"Решено",closed:"Закрыто"};
const supportWarning="Не отправляй имена, контакты, медицинские данные клиентов, пароли или токены.";
let supportPage=null;
function supportBadge(n){el("support-open").textContent="Техническая поддержка"+(n>0?" · "+n:"");}
const supportIssues={unknown:"Не определено",network:"Связь",server:"Сервер",authentication:"Авторизация",notifications:"Уведомления",display:"Отображение"};
function closeSupport(){
  supportPage=null;el("support-body").replaceChildren();el("support-note").textContent="";
  if(el("support-dialog").open)el("support-dialog").close();
}
async function openSupport(){
  if(!account?.canCreateGroup||offlineSnapshot)return;
  const uid=account.id,data=await api("/support");if(account?.id!==uid||offlineSnapshot)return;
  supportBadge(data.unread);supportPage={uid,data,detail:null,creating:false,pending:null};renderSupport();openOverlay(el("support-dialog"));
}
async function supportList(p){
  const next=await api("/support");if(supportPage!==p)return;
  supportBadge(next.unread);p.data=next;p.detail=null;p.creating=false;p.pending=null;renderSupport();
}
async function supportDetail(p,id){
  const next=await api("/support/"+encodeURIComponent(id));if(supportPage!==p)return;
  p.detail=next;p.creating=false;p.pending=null;renderSupport();
  const seen=await api("/support/"+encodeURIComponent(id)+"/seen",{revision:next.ticket.revision});if(supportPage===p)supportBadge(seen.unread);
}
async function supportBack(){
  const p=supportPage;if(busy)return;
  if(!p?.creating&&!p?.detail){closeSupport();return;}
  if(p.pending&&!await confirmNotice("Результат отправки не подтверждён. Вернуться к списку?"))return;
  if(supportPage!==p||busy)return;
  p.creating=false;p.detail=null;p.pending=null;renderSupport();run(()=>supportList(p));
}
function renderSupport(){
  const p=supportPage;if(!p)return;
  profileHeading("support",p.creating?"Новое обращение":p.detail?"Обращение":"Техническая поддержка",!!(p.creating||p.detail));
  const body=el("support-body");body.replaceChildren();
  if(p.creating||p.detail){
    if(p.detail){
      const t=p.detail.ticket;body.append(label("h3",supportCategories[t.category]+" · "+supportStatuses[t.status]));
      if(p.detail.diagnostics){const d=p.detail.diagnostics;body.append(label("p","Диагностика: "+d.platform+" · "+d.version+" · "+supportIssues[d.issue],"hint"));}
      if(p.detail.hasOlder)body.append(label("p","Последние 200 событий.","hint"));
      for(const event of p.detail.events){
        const row=label("div","","form-card");row.append(label("strong",event.actor==="trainer"?"Ты":"Поддержка"),label("p",event.kind==="status"?supportStatuses[event.status]:event.body),label("p",new Date(event.createdAt).toLocaleString("ru-RU"),"hint"));body.append(row);
      }
      if(t.status==="closed")return;
    }
    const cat=profileChoice("Категория",supportCategories,"application");
    const diag=document.createElement("input"),issue=profileChoice("Тип проблемы",supportIssues,"unknown");diag.type="checkbox";
    if(p.creating){
      body.append(label("label","Категория"),cat);
      issue.hidden=true;diag.onchange=()=>{issue.hidden=!diag.checked;};
      const dw=label("label","","support-toggle");dw.append(document.createTextNode("Приложить диагностику"),diag);
      body.append(dw,label("p","Будут отправлены только: Web/PWA, версия "+el("support-open").dataset.version+" и выбранный тип проблемы.","hint"),issue);
    }
    const msg=document.createElement("textarea");msg.maxLength=1000;msg.rows=3;msg.placeholder="Опиши техническую проблему";body.append(msg,label("p",supportWarning,"hint"));
    const wrap=label("label","","support-toggle"),check=document.createElement("input");check.type="checkbox";wrap.append(document.createTextNode("Подтверждаю отсутствие чужих личных данных"),check);body.append(wrap);
    const sendButton=actionButton("Отправить",async()=>{
      if(!check.checked||!msg.value.trim())throw Error("Напиши сообщение и подтверди отсутствие чужих данных.");
      const text=msg.value.trim();let path=p.creating?"/support":"/support/"+p.detail.ticket.id;
      const request=p.creating?{id:crypto.randomUUID(),category:cat.value,body:text,privacyConfirmed:true,...(diag.checked?{diagnostics:{platform:"web",version:el("support-open").dataset.version,issue:issue.value}}:{})}:{operationId:crypto.randomUUID(),revision:p.detail.ticket.revision,action:"message",body:text,status:null,privacyConfirmed:true};
      const signature=JSON.stringify({...request,id:undefined,operationId:undefined});
      if(!p.pending||p.pending.signature!==signature)p.pending={signature,request};
      const next=await api(path,p.pending.request);if(supportPage!==p)return;
      p.detail=next;p.creating=false;p.pending=null;renderSupport();
    },"primary");
    sendButton.disabled=true;const validate=()=>{sendButton.disabled=!check.checked||!msg.value.trim();};
    check.onchange=validate;msg.oninput=validate;body.append(sendButton);return;
  }
  for(const t of p.data.tickets)body.append(navigationRow(supportCategories[t.category]+" · "+supportStatuses[t.status]+" · "+numericDate(t.createdAt.slice(0,10))+(t.unread?" · Новых: "+t.unread:""),()=>supportDetail(p,t.id)));
  if(!p.data.tickets.length)body.append(label("p","Обращений пока нет","profile-empty hint"));
  if(p.data.hasOlder)body.append(label("p","Последние 100 обращений.","hint"));
  body.append(actionButton("Новое обращение",async()=>{p.creating=true;renderSupport();},"secondary support-new",true));
}
el("support-open").addEventListener("click",()=>run(openSupport,el("support-open")));
el("support-close").addEventListener("click",()=>{supportBack();});
el("support-dialog").addEventListener("cancel",e=>{e.preventDefault();supportBack();});
let paymentPage=null,healthPage=null;
function closePayments(){
  if(paymentPage?.inline&&activeView==="group"&&currentGroup?.id===paymentPage.gid&&account?.id===paymentPage.uid){
    const body=el("client-overview");
    body.replaceChildren();
    renderCardHome({...paymentPage,screen:"home",entry:"home",editing:false,dirty:false,pending:null},body);
  }
  el("payments-dialog").dataset.returning="false";
  if(paymentPage?.trainingOnly&&paymentPage.trainer&&activeView==="workouts"&&workoutIndex&&!workoutIndex.dirty){const p=workoutIndex;setTimeout(()=>{if(workoutCurrent(p))void loadWorkouts(p.month,p.selected);},0);}
  if(paymentPage?.refreshDiary&&activeView==="calendar")window.setTimeout(()=>void autoSync(),0);
  if(el("choice-picker").open)el("choice-picker").close();
  if(el("payment-picker").open)el("payment-picker").close();
  if(paymentPage&&el("member-dialog").open)el("member-dialog").close();
  closeWeekArchive();closePublicationHistory();closeAnnouncements();closeSupport();
  healthPage=null;
  progressPage=null;
  programPage=null;
  closeExercises();
  paymentPage=null;el("payments-body").replaceChildren();el("payments-note").textContent="";
  if(el("payments-dialog").open)el("payments-dialog").close();
}
async function openPayments(member=null,entry="home",fromAttendance=null){
  if(offlineSnapshot||!currentGroup)return;
  const gid=currentGroup.id,uid=account?.id,trainer=currentGroup.role==="trainer";
  if(trainer&&!member)return;
  const path="/groups/"+gid+"/payments";
  const data=await api(path+(trainer?"?clientId="+encodeURIComponent(member.id):""));
  if(currentGroup?.id!==gid||account?.id!==uid||offlineSnapshot)return;
  if(fromAttendance&&attendanceEditor!==fromAttendance)return;
  paymentPage={gid,uid,trainer,member,path,data,pending:null,entry,screen:entry,editing:false,fromAttendance};
  el("payments-note").textContent="";
  renderPayments();openOverlay(el("payments-dialog"));
}
function paymentMoney(minor){return (minor/100).toLocaleString("ru-RU",{minimumFractionDigits:minor%100?2:0,maximumFractionDigits:2})+" ₽";}
const cardGoals=[["","Не указана"],["strength","Сила"],["fitness","Общая физическая форма"],["endurance","Выносливость"],["mobility","Подвижность"],["other","Другая"]];
const cardExperience=[["","Не указан"],["beginner","Начальный"],["some","Есть опыт"],["regular","Регулярные тренировки"]];
const cardDays=["Пн","Вт","Ср","Чт","Пт","Сб","Вс"];
const cardSections={
  profile:"Анкета клиента",goals:"Цели и предпочтения",health:"Медицинская анкета",
  format:"Формат тренировок",program:"Программа тренировок",training:"История тренировок",
  attendance:"Посещаемость",progress:"Прогресс и замеры",balance:"Оплаты и баланс",
  receipts:"История оплат",charges:"История списаний",personal:"Персональные тренировки",pay:"Внести оплату"
};
function cardHeader(p){
  const home=p.screen==="home";
  el("payments-title").textContent=home?(p.trainingOnly?"Тренировки":p.trainer?"Карточка клиента":"Моя карточка"):cardSections[p.screen];
  el("card-more").hidden=!home||!p.trainer||p.trainingOnly;
  el("payments-close").hidden=!home;
  const sheet=el("payments-dialog");
  const changed=sheet.dataset.page!==p.screen;
  sheet.dataset.page=p.screen;
  sheet.dataset.nested=String(!home);
  el("card-back").setAttribute("aria-label",home?"Закрыть карточку":"Назад");
  if(changed&&!home&&!window.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches)
    el("payments-body").animate?.([{transform:"translateX(100%)"},{transform:"translateX(0)"}],{duration:225,easing:"ease-out"});
  el("payments-note").textContent="";
  el("payments-dialog").scrollTop=0;
}
async function cardNavigate(p,screen){
  if(paymentPage!==p||offlineSnapshot||p.pending)return;
  p.homeScroll=el("payments-dialog").scrollTop;
  const external={health:openHealth,program:openPrograms,progress:openProgress}[screen];
  if(external){
    await external(p);
    if(paymentPage!==p)return;
    if(!healthPage&&!progressPage&&!programPage)return;
    p.screen=screen;cardHeader(p);return;
  }
  p.screen=screen;renderPayments();
}
async function cardBack(){
  const p=paymentPage;
  if(!p||busy)return;
  if(p.screen==="home"){closePayments();return;}
  if((p.editing||p.dirty||progressPage?.editing||(programPage&&programPage.mode!=="view"))&&!await confirmNotice("Выйти без сохранения изменений?"))return;
  if(paymentPage!==p||busy)return;
  if(p.pending){
    if(await confirmNotice("Результат операции неизвестен. Закрыть карточку и проверить историю перед повтором?")&&paymentPage===p)closePayments();
    return;
  }
  if(p.entry!=="home"){closePayments();return;}
  const sheet=el("payments-dialog"),body=el("payments-body"),page=p.screen;
  const finish=()=>{
    if(paymentPage!==p||p.screen!==page)return;
    healthPage=null;progressPage=null;programPage=null;p.editing=false;p.dirty=false;p.screen="home";
    renderPayments();sheet.scrollTop=p.homeScroll||0;
  };
  if(!body.animate||window.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches){finish();return;}
  if(sheet.dataset.returning==="true")return;
  sheet.dataset.returning="true";
  const motion=body.animate([{transform:body.style.transform||"translateX(0)"},{transform:"translateX(100%)"}],{duration:185,easing:"ease-out"});
  let settled=false;
  function complete(){
    if(settled)return;
    settled=true;
    if(paymentPage!==p)return;
    sheet.dataset.returning="false";
    finish();
  }
  motion.onfinish=motion.oncancel=complete;
  window.setTimeout(complete,300);
}
async function loadClientOverview(){
  const body=el("client-overview"),gid=currentGroup.id,uid=account.id,path="/groups/"+gid+"/payments";
  const loading=label("p",offlineSnapshot?"Для просмотра анкеты подключись к интернету.":"Загрузка анкеты…","hint");
  body.replaceChildren(loading);
  if(offlineSnapshot)return;
  const current=()=>activeView==="group"&&currentGroup?.id===gid&&currentGroup.role==="client"&&account?.id===uid&&!offlineSnapshot;
  try{
    const data=await api(path);
    if(!current()||body.children[0]!==loading)return;
    const p={gid,uid,path,data,trainer:false,screen:"home",entry:"home",inline:true};
    body.replaceChildren();
    renderCardHome(p,body);
  }catch(error){
    if(!current()||body.children[0]!==loading)return;
    if(error.status===401){account=null;currentGroup=null;groups=[];show("login");return;}
    body.replaceChildren(actionButton("Повторить загрузку",loadClientOverview));
  }
}
async function openCardSection(home,key){
  if(!home.inline)return cardNavigate(home,key);
  if(currentGroup?.id!==home.gid||account?.id!==home.uid||activeView!=="group"||offlineSnapshot)return;
  const p={...home,entry:key};
  paymentPage=p;
  try{
    await cardNavigate(p,key);
    if(paymentPage===p&&p.screen===key)openOverlay(el("payments-dialog"));
  }finally{
    if(paymentPage===p&&!el("payments-dialog").open)closePayments();
  }
}
function renderCardHome(p,body){
  const d=p.data,c=d.card,personal=c.trainingType==="personal";
  const name=c.name||p.member?.name||account.name;
  const initials=name.trim().split(/\s+/).slice(0,2).map(s=>Array.from(s)[0]).join("").toUpperCase();
  const head=label("div","","card-head");
  const mode=personal?"Персональный формат":"Обычный формат"+(d.tariff?(d.tariff.mode==="monthly"?" · Абонемент":" · Разовая оплата"):"");
  head.append(label("span",initials,"card-initials"),label("strong",name),label("span",mode,"hint"));
  const stats=label("div","","card-stats");
  for(const [key,title] of [["presentCount","Посещено"],["absentCount","Пропущено"],["remainingUnits","Осталось"]]){
    const cell=label("div","");cell.append(label("strong",String(d[key]??"—")),label("small",title));stats.append(cell);
  }
  body.append(head,stats);
  if(p.trainer)body.append(actionButton(personal?"Оплата персональных тренировок":"Внести оплату",
    ()=>cardNavigate(p,personal?"personal":"pay"),"primary"));
  const values={format:personal?"Персональный":"Обычный",training:c.history.length+(c.trainingBefore?"+":""),balance:(d.paidMinor/100).toLocaleString("ru-RU")+" ₽"};
  function section(title,keys){
    const box=label("div","","card-links");
    for(const key of keys){
      const b=actionButton("",()=>openCardSection(p,key),"card-link");
      b.dataset.section=key;
      b.append(label("span","","card-glyph card-"+key),label("span",cardSections[key]));
      if(values[key]!=null)b.append(label("small",String(values[key])));
      b.append(label("span","","td-icon td-icon-chevron-right"));box.append(b);
    }
    body.append(label("h3",title,"card-heading"),box);
  }
  section("Личные данные",["profile","goals","health"]);

  const finance=["balance","receipts","charges"];
  if(d.personal&&(personal||d.personal.events.length||d.personal.sessions.length||d.personal.paidMinor))finance.push("personal");
  section("Финансы",finance);
}
el("card-more").addEventListener("click",()=>{
  const p=paymentPage;
  if(!busy&&p?.trainer&&p.screen==="home"&&p.gid===currentGroup?.id&&p.uid===account?.id)memberDialog(p.member);
});
el("card-back").addEventListener("click",cardBack);
{
  const sheet=el("payments-dialog");
  let start=null;
  function reset(){
    start=null;
    for(const node of [sheet,el("payments-body")]){
      node.style.transition="";
      node.style.transform="";
    }
  }
  sheet.addEventListener("touchstart",e=>{
    reset();
    const nested=sheet.dataset.nested==="true";
    if(busy||e.touches.length!==1||e.target.closest("input,textarea,select,button,.kit-segments,.theme-picker,[role=slider]")||
       (!nested&&sheet.scrollTop>0&&!e.target.closest(".card-top")))return;
    const t=e.touches[0];
    if(nested&&t.clientX>24)return;
    start={x:t.clientX,y:t.clientY,dy:0,time:e.timeStamp,nested};
  },{passive:true});
  sheet.addEventListener("touchmove",e=>{
    if(!start)return;
    if(e.touches.length!==1||!e.cancelable){reset();return;}
    const t=e.touches[0],x=t.clientX-start.x,y=t.clientY-start.y;
    const dy=start.nested?x:y,dx=Math.abs(start.nested?y:x);
    if(!start.dy){
      if(Math.max(dx,Math.abs(dy))<5)return;
      if(dy<=dx){reset();return;}
    }
    e.preventDefault();
    start.dy=Math.max(0,dy);
    const node=start.nested?el("payments-body"):sheet;
    node.style.transition="none";
    node.style.transform=(start.nested?"translateX(":"translateY(")+start.dy+"px)";
  },{passive:false});
  sheet.addEventListener("touchend",e=>{
    if(!start)return;
    const close=start.dy>=88||(start.dy>22&&start.dy>.8*(e.timeStamp-start.time));
    if(close)cardBack();
    reset();
  });
  sheet.addEventListener("touchcancel",reset);
  sheet.addEventListener("close",reset);
}
el("payments-body").addEventListener("input",()=>{
  if(paymentPage&&["health","pay","personal"].includes(paymentPage.screen))paymentPage.dirty=true;
});
function renderClientCard(p,body){
  const c=p.data.card;if(!c)return;
  const profile=c.profile;
  const screen=p.screen;
  const valueLabel=(options,value)=>options.find(x=>x[0]===value)?.[1]||"Не указано";
  const initial=!p.trainer&&profile.clientSubmitted===false;
  if((screen==="profile"||screen==="goals")&&p.editing&&(p.trainer||initial)){
    function select(title,options,value){
      const button=profileChoice(title,Object.fromEntries(options),value,()=>button.dispatchEvent(new Event("input",{bubbles:true})));
      return button;
    }
    const goal=select("Цель тренировок",cardGoals,profile.goal),experience=select("Опыт тренировок",cardExperience,profile.experience);
    const chosen=new Set(profile.preferredDays);
    const field=(title,value,type,max,min)=>{const wrap=label("label",title),input=document.createElement("input");input.type=type;input.value=value??"";input.placeholder=title;if(type==="number"){input.min=String(min);input.max=String(max);input.step="1";input.inputMode="numeric";}else if(type==="text")input.maxLength=max;wrap.append(input);if(initial||section===screen)body.append(wrap);return input;};
    let section="profile";
    if(initial||screen==="profile")body.append(label("strong",c.name));
    const age=field("Возраст, лет (необязательно)",profile.age,"number",120,1);
    const height=field("Рост, см (необязательно)",profile.heightCm,"number",250,30);
    const initialWeight=field("Первоначальный вес, кг (необязательно)",profile.initialWeightKg,"number",500,1);initialWeight.step="any";
    section="goals";
    const monthlyGoal=field("Цель на ближайший месяц (необязательно)",profile.monthlyGoal,"text",240);
    const preferredStart=field("Предпочтительное время с (необязательно)",profile.preferredStart,"time");
    const preferredEnd=field("Предпочтительное время до (необязательно)",profile.preferredEnd,"time");
    if(initial||screen==="goals")body.append(label("p","Время по часовому поясу группы, справочно. Не заменяет недельную заявку. Медицинские сведения здесь не указывай.","hint"));
    const preferredTimes=()=>{
      const start=preferredStart.value,end=preferredEnd.value,valid=/^(?:[01][0-9]|2[0-3]):[0-5][0-9]$/;
      if(!(start===""&&end===""||valid.test(start)&&valid.test(end)&&start<end))throw Error("Укажи оба времени, начало раньше конца, или оставь оба пустыми.");
      return {preferredStart:start,preferredEnd:end};
    };
    const optionalInt=(input,min,max)=>{const raw=input.value.trim();if(!raw)return null;const n=Number(raw);if(!/^\d+$/.test(raw)||!Number.isInteger(n)||n<min||n>max)throw Error("Допустимое значение: "+min+"–"+max+".");return n;};
    if(initial||screen==="profile")body.append(label("p","История веса записывается в разделе замеров; медицинские данные здесь не вводятся.","hint"));
    if(initial||screen==="goals")body.append(label("label","Цель тренировок"),goal,label("label","Опыт тренировок"),experience,label("label","Предпочтительные дни"));
    if(initial||screen==="goals")for(let i=0;i<7;i++){
      const n=i+1,wrap=label("label","","hint"),check=document.createElement("input");check.type="checkbox";check.checked=chosen.has(n);
      check.addEventListener("change",()=>{if(check.checked)chosen.add(n);else chosen.delete(n);});wrap.append(check,document.createTextNode(" "+cardDays[i]));body.append(wrap);
    }
    body.append(actionButton(initial?"Заполнить анкету один раз":"Сохранить анкету",async()=>{
      if(p.pending)throw Error("Сначала проверь результат предыдущей оплаты.");
      if(initial&&!await confirmNotice("Сохранить первоначальную анкету? Дальше её ведёт тренер."))return;
      const weight=initialWeight.value.trim()===""?null:Number(initialWeight.value);
      if(weight!==null&&(!Number.isFinite(weight)||weight<1||weight>500))throw Error("Проверь вес в килограммах.");
      const next=await api(p.path,{action:initial?"card_initial":"card_profile",...(initial?{}:{clientId:p.member.id}),revision:profile.revision,goal:goal.value,experience:experience.value,preferredDays:[...chosen].sort((a,b)=>a-b),fullName:"",age:optionalInt(age,1,120),heightCm:optionalInt(height,30,250),initialWeightKg:weight,monthlyGoal:monthlyGoal.value.trim(),...preferredTimes()});
      if(paymentPage!==p)return;p.data=next;p.editing=false;renderPayments();el("payments-note").textContent="Карточка сохранена.";
    },"primary"));
  }else if(screen==="format"){
    body.append(label("p","Формат: "+trainingLabel(c.trainingType)));
    if(p.trainer)body.append(actionButton(c.trainingType==="personal"?"Назначить обычный формат":"Назначить персональный формат",async()=>{
      if(p.pending)throw Error("Сначала проверь результат предыдущей оплаты.");
      const dialog=el("payment-picker");
      const yes=label("button",action,"primary"),no=label("button","Отмена","secondary");
      let confirmed=false;
      yes.onclick=()=>{confirmed=true;dialog.close();};
      no.onclick=()=>dialog.close();
      dialog.setAttribute("aria-label","Изменить формат");
      dialog.replaceChildren(label("strong","Изменить формат?"),label("p","Изменятся будущие заявки. Опубликованные занятия не изменятся."),yes,no);
      await new Promise(resolve=>{dialog.addEventListener("close",resolve,{once:true});openOverlay(dialog);});
      if(!confirmed||paymentPage!==p)return;
      await api("/groups/"+p.gid+"/members/"+p.member.id+"/training-type",{trainingType:c.trainingType==="personal"?"regular":"personal"});
      const next=await api(p.path+"?clientId="+encodeURIComponent(p.member.id));
      if(paymentPage!==p)return;p.data=next;renderPayments();el("payments-note").textContent="Формат изменён.";
    }));
  }else if(screen==="profile"||screen==="goals"){
    function block(title,rows){
      const box=label("dl","","profile-block");
      for(const [key,value] of rows){
        const row=label("div","",value?.length>24?"long-value":"");
        row.append(label("dt",key),label("dd",value||"—"));box.append(row);
      }
      body.append(label("h3",title,"card-heading"),box);
    }
    if(screen==="profile"){
      block("Личные данные",[["ФИО",c.name],["Возраст",profile.age&&profile.age+" лет"]]);
      block("Параметры",[["Рост",profile.heightCm&&profile.heightCm+" см"],["Начальный вес",profile.initialWeightKg&&profile.initialWeightKg+" кг"]]);
    }else{
      block("Тренировки",[["Цель",profile.goal&&valueLabel(cardGoals,profile.goal)],["Опыт",profile.experience&&valueLabel(cardExperience,profile.experience)],["Цель на месяц",profile.monthlyGoal]]);
      block("Удобное расписание",[["Дни недели",profile.preferredDays.map(n=>cardDays[n-1]).join(", ")],["Время группы",profile.preferredStart&&profile.preferredEnd&&profile.preferredStart+"–"+profile.preferredEnd]]);
    }
    if(p.trainer||initial)body.append(actionButton(initial?"Заполнить анкету":"Изменить",async()=>{
      p.editing=true;renderPayments();
    },"primary"));
  }
  if(screen!=="training")return;
  if(!c.history.length){body.append(label("p","Пока нет завершённых или отменённых тренировок.","hint"));return;}
  const history=label("div","","training-log");
  body.append(history);
  let month="";
  function trainingRow(s){
    const row=label("div","","training-row"),info=label("div","");
    const status=s.cancelled?"Отменена":s.attendanceStatus==="present"?"Посещение":s.attendanceStatus==="absent"?"Пропуск":"Без отметки";
    const note=!s.cancelled&&s.trainingType==="personal"?" · Отдельная оплата":sessionChargeText(s);
    info.append(label("strong",numericDate(s.date)+" · "+s.start+"–"+s.end),label("small",trainingLabel(s.trainingType)+note));
    row.append(info,label("span",status));
    row.dataset.status=s.cancelled?"cancelled":s.attendanceStatus;
    if(month===s.date.slice(0,7))return row;
    month=s.date.slice(0,7);
    const section=document.createDocumentFragment();
    section.append(label("h3",displayDate(s.date,{month:"long",year:"numeric"}),"card-heading"),row);
    return section;
  }
  for(const s of c.history)history.append(trainingRow(s));
  olderOperations(history,p,"training",c,c.history,trainingRow);
}
const healthFields=[["contraindications","Противопоказания"],["operations","Операции"],["births","Роды (КС/ЕР)"],["chronic","Хронические заболевания"],["supplements","БАДы (что, сколько, кем назначены)"],["medications","Лекарства (что, сколько, кем назначены)"]];
const healthConsent="Добровольно разрешаю хранение указанных сведений и доступ моему тренеру в этой группе для учёта ограничений тренировок. Могу отозвать согласие в любое время.";
async function openHealth(p){
  if(paymentPage!==p||p.pending||offlineSnapshot)return;
  const path="/groups/"+p.gid+"/health-form",query=p.trainer?"?clientId="+encodeURIComponent(p.member.id):"";
  const opening={p,path,data:null};healthPage=opening;
  try {
    const data=await api(path+query);
    if(healthPage!==opening||paymentPage!==p||document.visibilityState==="hidden"||offlineSnapshot)return;
    opening.data=data;renderHealth();
  } catch(e){if(healthPage===opening)healthPage=null;throw e;}
}
async function saveHealth(h,args){
  try{return await api(h.path,args);}catch(e){if(healthPage===h)closePayments();throw e;}
}
function renderHealth(){
  const h=healthPage;if(!h?.data||paymentPage!==h.p)return;
  const p=h.p,d=h.data,body=el("payments-body");body.replaceChildren();
  el("payments-title").textContent="Медицинская анкета";
  body.append(label("p","Все поля необязательны. Не вводи реальные личные или медицинские сведения.","hint"));
  if(p.trainer&&!d.consent){body.append(label("p","Клиент ещё не предоставил согласие или отозвал его."));return;}
  if(!p.trainer&&d.consent){
    for(const [key,title] of healthFields)body.append(label("strong",title),label("p",d.fields?.[key]||"Не указано"));
    body.append(label("p","Анкета заполнена. Изменения вносит тренер.","hint"),
      actionButton("Отозвать согласие",async()=>{
        if(!await confirmAction("Отозвать согласие?","Текущие медицинские сведения будут удалены из анкеты.","Отозвать согласие")||healthPage!==h)return;
        const next=await saveHealth(h,{action:"revoke",revision:d.revision});if(healthPage!==h)return;h.data=next;renderHealth();
      },"danger"));
    return;
  }
  const inputs={};
  for(const [key,title] of healthFields){const wrap=label("label",title+" (необязательно)"),field=document.createElement("input");field.type="text";field.placeholder=title;field.maxLength=200;field.autocapitalize="sentences";field.autocomplete="off";field.value=d.fields?.[key]||"";wrap.append(field);body.append(wrap);inputs[key]=field;}
  const check=document.createElement("input");check.type="checkbox";
  if(!p.trainer){const wrap=label("label","");wrap.append(check,document.createTextNode(" "+healthConsent));body.append(wrap);}
  const save=actionButton(p.trainer?"Сохранить изменения":"Сохранить анкету и согласие",async()=>{
    if(!p.trainer&&!check.checked)throw Error("Необходимо отдельное согласие.");
    if(!p.trainer&&(!await confirmAction("Сохранить анкету?","После первого заполнения изменения вносит тренер.","Сохранить анкету")||healthPage!==h))return;
    const fields=Object.fromEntries(healthFields.map(([key])=>[key,inputs[key].value.trim()]));
    const args=p.trainer?{action:"update",clientId:p.member.id}:{action:"submit",consentVersion:d.consentVersion,acceptConsent:true};
    const next=await saveHealth(h,{...args,revision:d.revision,fields});if(healthPage!==h)return;h.data=next;renderHealth();el("payments-note").textContent="Анкета сохранена.";
  },"primary");
  body.append(save);
}
function workoutClock(n){
  return [Math.floor(n/60),n%60].map(x=>String(x).padStart(2,"0")).join(":");
}
// A draft contains only explicitly recorded sets. Plan values are suggestions, never logged automatically.
function workoutDraft(d){
  return d.plan.map((row,i)=>{
    const a=d.actual?.[i];
    return {note:a?.note||"",details:a?.setDetails?.map(x=>({...x}))||
      Array.from({length:a?.sets||0},()=>({amount:a.amount,load:a.load}))};
  });
}
function workoutPayload(d,draft){
  return draft.map(({note,details},i)=>{
    const weighted=["kg","machine"].includes(d.plan[i].unit);
    if(details.some(x=>!Number.isInteger(x.amount)||x.amount<1||x.amount>3600||
      weighted&&(!Number.isFinite(x.load)||x.load<0||x.load>10000)))throw Error("Проверь вес и повторения каждого подхода.");
    return {sets:details.length,amount:Math.max(0,...details.map(x=>x.amount)),
      load:weighted&&details.length?Math.max(...details.map(x=>x.load)):null,note,setDetails:details};
  });
}
function renderWorkout(body,d,save,dirty=()=>{}){
  const summary=label("div","","form-card"),draft=workoutDraft(d),active=!!d.startedAt&&!d.finishedAt;
  summary.append(label("strong",d.title||"Тренировка"));
  const total=d.plan.reduce((n,r)=>n+r.sets,0);
  summary.append(label("span","Упражнений: "+d.plan.length+" · Подходов по плану: "+total));
  if(d.startedAt){
    const time=label("strong",""),tick=()=>{time.textContent=(active?"Тренировка идёт · ":"Длительность · ")+workoutClock(Math.max(0,Math.floor(((d.finishedAt?Date.parse(d.finishedAt):Date.now())-Date.parse(d.startedAt))/1000)));};
    tick();summary.append(time);
    if(active){const handle=setInterval(()=>{if(!time.isConnected)clearInterval(handle);else tick();},1000);}
  }
  const editable=d.date<=d.today;
  if(editable&&!d.startedAt)summary.append(actionButton("Начать тренировку",()=>save("start",[]),"primary"));
  body.append(summary);
  d.plan.forEach((row,i)=>{
    const card=label("div","","form-card workout-exercise-card"),title=label("button","","workout-toggle"),info=label("span","","navigation-info");
    title.type="button";
    info.append(label("strong",(i+1)+". "+row.name),label("small","План: "+programLine(row,row.unit),"hint"));
    title.append(info,label("span","","td-icon td-icon-chevron-right"));
    const {clip,content}=kitDisclosure(title,active&&i===0);
    card.append(title,clip);
    if(row.note)content.append(label("span",row.note));
    const seconds=row.unit==="seconds"?row.amount:row.unit==="minutes"?60*row.amount:0;
    if(seconds)content.append(workoutTimer("Упражнение",seconds));
    if(row.rest)content.append(workoutTimer("Отдых",row.rest));
    const list=label("div","","workout-sets"),entry=draft[i];
    function paint(){
      list.replaceChildren();
      entry.details.forEach((set,n)=>{
        const line=label("div","","workout-set"),num=label("strong","Подход "+(n+1));
        line.append(num);
        function field(key,title,placeholder){
          const wrap=label("label",title),x=document.createElement("input");x.type="number";x.min=key==="load"?0:1;
          x.step=key==="load"?"any":1;x.inputMode=key==="load"?"decimal":"numeric";x.placeholder=String(placeholder??title);
          x.value=set[key]??"";x.disabled=!editable;x.oninput=()=>{set[key]=x.value===""?null:Number(x.value);dirty();};wrap.append(x);line.append(wrap);
        }
        field("amount",programAmount(row.unit),row.amount);
        if(["kg","machine"].includes(row.unit))field("load",row.unit==="kg"?"Вес, кг":"Нагрузка",row.load);
        if(editable)line.append(actionButton("Убрать подход",()=>{entry.details.splice(n,1);dirty();paint();}));
        list.append(line);
      });
      if(editable&&entry.details.length<100)list.append(actionButton("Добавить подход",()=>{entry.details.push({amount:null,load:null});dirty();paint();}));
    }
    paint();content.append(list);
    const note=document.createElement("input");note.maxLength=300;note.placeholder="Комментарий к выполнению";
    note.value=entry.note;note.disabled=!editable;note.oninput=()=>{entry.note=note.value;dirty();};content.append(note);
    body.append(card);
  });
  if(editable){
    body.append(actionButton("Сохранить результаты",()=>save("actual",workoutPayload(d,draft)),"secondary"));
    if(active)body.append(actionButton("Закончить тренировку",()=>save("finish",workoutPayload(d,draft)),"primary"));
  }
}
function workoutTimer(title,seconds){
  const box=label("div","","workout-timer"),time=label("strong",""),toggle=label("button","Старт","secondary"),reset=label("button","Сбросить","secondary");
  let left=seconds*1000,end=0,handle;
  function paint(){
    time.textContent=left?workoutClock(Math.ceil(left/1000)):"Время вышло";
    toggle.textContent=end?"Пауза":left&&left<seconds*1000?"Продолжить":"Старт";
    reset.hidden=!end&&left===seconds*1000;
  }
  function tick(){
    if(!box.isConnected){clearInterval(handle);return;}
    left=Math.max(0,end-Date.now());
    if(!left){clearInterval(handle);end=0;}
    paint();
  }
  toggle.onclick=()=>{
    if(end){tick();clearInterval(handle);end=0;}
    else{if(!left)left=seconds*1000;end=Date.now()+left;handle=setInterval(tick,250);}
    paint();
  };
  reset.onclick=()=>{clearInterval(handle);left=seconds*1000;end=0;paint();};
  box.append(label("span",title,"workout-timer-label"),time,toggle,reset);paint();return box;
}
function workoutPicker(e,render){
  const dialog=el("payment-picker"),search=document.createElement("input"),list=label("div","","workout-options");
  const add=label("button","","primary"),cancel=label("button","Отмена","secondary"),selected=new Set();
  search.type="search";search.placeholder="Поиск упражнения";search.className="kit-search-input";search.setAttribute("aria-label","Поиск упражнения");
  const category=profileChoice("Категория",{"":"Все категории",...exerciseCategories},"",results,"Все категории","choice-picker");
  function results(){
    list.replaceChildren();
    for(const x of e.data.exercises){
      if(x.archived||category.value&&category.value!==x.category||!x.name.toLowerCase().includes(search.value.trim().toLowerCase()))continue;
      const option=label("button",x.name,"secondary choice-option");option.type="button";
      option.setAttribute("aria-pressed",String(selected.has(x)));
      option.disabled=!selected.has(x)&&e.rows.length+selected.size>=30;
      option.onclick=()=>{if(selected.has(x))selected.delete(x);else selected.add(x);results();};
      list.append(option);
    }
    if(!list.children.length)list.append(label("p","Ничего не найдено"));
    add.textContent="Добавить · "+selected.size;add.disabled=!selected.size;
  }
  const clear=label("button","","kit-search-clear");clear.type="button";clear.setAttribute("aria-label","Очистить поиск");clear.append(label("span","×"));
  bindKitSearch(search,clear,results);
  cancel.onclick=()=>dialog.close();
  add.onclick=()=>{
    for(const x of selected)e.rows.push({exerciseId:x.id,exerciseRevision:x.revision,name:x.name,unit:x.unit,sets:1,amount:1,load:["kg","machine"].includes(x.unit)?0:null,note:""});
    dialog.close();render();
  };
  const searchRegion=label("div","","workout-search-region"),searchBar=label("div","","exercise-search-bar workout-search-bar");
  const searchControl=label("div","","kit-search-control");searchControl.append(search,clear);searchBar.append(searchControl);searchRegion.append(list,searchBar);
  dialog.setAttribute("aria-label","Упражнения");dialog.replaceChildren(category,searchRegion,add,cancel);
  results();openOverlay(dialog);
}
function workoutFields(e,body,render){
  const title=document.createElement("input");title.value=e.title;title.placeholder="Название тренировки";title.maxLength=80;
  title.oninput=()=>{e.title=title.value;};body.append(title);
  e.rows.forEach((row,i)=>{
    const card=label("div","","form-card"),fields=label("div","","workout-numbers"),actions=label("div","","workout-actions");
    card.append(label("strong",(i+1)+". "+row.name),fields);
    function number(key,name){
      const wrap=label("label",name),x=document.createElement("input");x.type="number";x.placeholder=name;x.inputMode=key==="load"?"decimal":"numeric";
      x.min=key==="rest"||key==="load"?0:1;x.step=key==="load"?"any":1;x.value=row[key]??"";
      x.oninput=()=>{row[key]=x.value===""?null:Number(x.value);};wrap.append(x);fields.append(wrap);
    }
    number("sets","Подходы");number("amount",programAmount(row.unit));
    if(["kg","machine"].includes(row.unit))number("load",row.unit==="kg"?"Рекомендуемый вес, кг":"Рекомендуемая нагрузка");
    number("rest","Отдых, сек");
    const note=document.createElement("input");note.maxLength=300;note.value=row.note;note.placeholder="Комментарий тренера";note.oninput=()=>{row.note=note.value;};
    function move(to){e.rows.splice(i,1);if(to>=0)e.rows.splice(to,0,row);render();}
    if(i>0)actions.append(actionButton("Выше",()=>move(i-1),"secondary",true));
    if(i<e.rows.length-1)actions.append(actionButton("Ниже",()=>move(i+1),"secondary",true));
    actions.append(actionButton("Убрать",()=>move(-1),"secondary",true));
    card.append(note,actions);body.append(card);
  });
  if(e.rows.length<30)body.append(actionButton("Добавить упражнения",()=>workoutPicker(e,render)));
}
function templateCards(body,items,exercises,select,assign){
  if(!items.length)body.append(label("p",assign?"Создай комплекс в справочнике упражнений.":"Пока нет комплексов.","hint"));
  for(const t of items){
    const stale=t.plan.some(r=>!exercises.some(x=>x.id===r.exerciseId&&x.revision===r.exerciseRevision&&!x.archived));
    const summary="Упражнений: "+t.plan.length+" · Подходов: "+t.plan.reduce((n,x)=>n+x.sets,0);
    if(!assign){
      const row=navigationRow("",()=>select(t));const info=label("span","","navigation-info");
      info.append(label("strong",t.title),label("small",summary),label("small",t.plan.map(x=>x.name).join(" · ")));
      row.append(info);body.append(row);
      if(stale)body.append(label("p","В справочнике замени изменённые или архивные упражнения.","hint"));
    }else{
      const card=label("div","","form-card");
      card.append(label("strong",t.title),label("span",summary),label("small",t.plan.map(x=>x.name).join(" · "),"hint"));
      if(stale)card.append(label("p","В справочнике замени изменённые или архивные упражнения.","hint"));
      else card.append(actionButton("Выбрать",()=>select(t)));
      body.append(card);
    }
  }
}
function templatePath(gid){return "/groups/"+gid+"/training-templates";}
function renderTemplates(p){
  const body=el("exercise-body"),e=p.workout;body.replaceChildren();el("exercise-note").textContent="";
  el("exercise-add").hidden=true;el("exercise-search-bar").hidden=true;profileHeading("exercise",e?"Тренировочный день":"Комплексы",true);
  function open(t){
    p.workout={...t,data:p.data,rows:t.plan.map(x=>({...x}))};renderTemplates(p);
  }
  if(!e){
    const list=label("div","","field");
    const tabs=kitArchiveTabs(p.oldTemplates,archive=>{p.oldTemplates=archive;paint();});
    function paint(){
      list.replaceChildren();
      if(!p.oldTemplates)list.append(actionButton("Создать комплекс",()=>open({id:crypto.randomUUID(),title:"",revision:0,archived:false,plan:[]}),"primary"));
      templateCards(list,p.templates.filter(t=>t.archived===!!p.oldTemplates),p.data.exercises,open,false);
    }
    body.append(tabs,list);paint();return;
  }
  workoutFields(e,body,()=>renderTemplates(p));
  async function save(archived){
    if(!e.rows.length||!e.title.trim())throw Error("Укажи название и добавь упражнения.");
    const result=await api(templatePath(p.gid),{id:e.id,title:e.title.trim(),revision:e.revision,rows:e.rows.map(planFields),archived});
    if(exercisePage!==p)return;
    p.templates=result.templates;p.workout=null;renderTemplates(p);
  }
  body.append(actionButton("Сохранить комплекс",()=>save(e.archived),"primary"));
  if(e.revision)body.append(actionButton(e.archived?"Восстановить":"Перенести в архив",()=>save(!e.archived)));
}
let programPage=null;
async function openPrograms(p){
  if(paymentPage!==p||p.pending||offlineSnapshot)return;
  const path="/groups/"+p.gid+"/programs";
  const q=new URLSearchParams();if(p.trainer)q.set("clientId",p.member.id);if(p.trainingDay)q.set("day",p.trainingDay);
  const data=await api(path+(q.toString()?"?"+q:""));
  if(paymentPage!==p)return;
  programPage={p,path,data,mode:"view",rows:[]};renderPrograms();
}
function programQuery(e,day){return e.path+"?"+(e.p.trainer?"clientId="+encodeURIComponent(e.p.member.id)+"&":"")+"day="+encodeURIComponent(day);}
function programFields(row){return {sets:row.sets,amount:row.amount,load:row.load,note:row.note};}
function planFields(row){return {exerciseId:row.exerciseId,exerciseRevision:row.exerciseRevision,rest:row.rest??0,...programFields(row)};}
function programAmount(unit){return unit==="seconds"?"Секунд":unit==="minutes"?"Минут":"Повторений";}
function programLine(row,unit){
  if(row.sets===0)return "Не выполнено";
  const timed=unit==="seconds"||unit==="minutes";
  const count=timed&&row.sets===1?"":row.sets+" × ";
  const suffix=unit==="minutes"?" мин":unit==="seconds"?" сек":" повт.";
  return count+row.amount+suffix+(row.load==null?"":" · "+row.load+(unit==="kg"?" кг":" ед."));
}
function renderPrograms(){
  const e=programPage;if(!e||paymentPage!==e.p)return;
  const p=e.p,d=e.data,body=el("payments-body");body.replaceChildren();
  el("payments-title").textContent="Программа тренировок";
  const day=paymentDateField("Дата тренировки",d.today,true,d.date);day.disabled=e.mode!=="view";body.append(day);
  day.addEventListener("input",()=>{if(day.value&&day.value!==d.date)run(async()=>{try{const next=await api(programQuery(e,day.value));if(programPage!==e)return;e.data=next;}finally{if(programPage===e)renderPrograms();}});});
  if(e.mode==="execution"){
    renderWorkout(body,d,async(action,rows)=>{
      const next=await api(e.path,{action,clientId:d.clientId,date:d.date,revision:d.revision,rows});
      if(programPage===e){e.data=next;renderPrograms();}
    });
    body.append(actionButton("Назад",()=>{e.mode="view";renderPrograms();}));
    return;
  }
  if(e.mode==="view"){
    if(d.dates.length){
      const history=profileChoice("История тренировок",Object.fromEntries(d.dates.map(date=>[date,numericDate(date)])),d.date,date=>{
        if(date!==d.date)run(async()=>{const next=await api(programQuery(e,date));if(programPage!==e)return;e.data=next;renderPrograms();});
      },"Выбрать дату");
      const field=label("div","","field");field.append(label("span","История тренировок"),history);body.append(field);
    }
    if(d.hasOlder)body.append(label("p","Последние 100 дат. Другие даты можно выбрать в календаре.","hint"));
    if(d.title)body.append(label("h3",d.title));
    if(!d.plan.length)body.append(label("p","На эту дату программа не составлена.","hint"));
    else for(let i=0;i<d.plan.length;i++){
      const row=d.plan[i],card=label("div","","form-card");card.append(label("strong",row.name),label("p","План: "+programLine(row,row.unit)));
      if(row.rest)card.append(label("p","Отдых · "+workoutClock(row.rest),"hint"));
      if(row.note)card.append(label("p",row.note,"hint"));
      if(d.actual){const a=d.actual[i];card.append(label("p","Факт: "+(a.setDetails?a.setDetails.map(x=>programLine({...x,sets:1},row.unit)).join(" / ")||"Не выполнено":programLine(a,row.unit))));if(a.note)card.append(label("p",a.note,"hint"));}
      body.append(card);
    }
    if(p.trainer){
      if(!d.actual&&!d.startedAt)body.append(navigationRow("Выбрать комплекс",async()=>{
        const result=await api(templatePath(p.gid));if(programPage!==e)return;
        body.replaceChildren(label("strong","Комплексы · "+numericDate(d.date)),label("p","Настрой копию перед сохранением. Исходный комплекс не изменится.","hint"),actionButton("Назад",renderPrograms));
        templateCards(body,result.templates.filter(t=>!t.archived),d.exercises,t=>{
          e.title=t.title;e.rows=t.plan.map(x=>({...x}));e.mode="plan";renderPrograms();
        },true);
      }));
      if(!d.actual&&!d.startedAt)body.append(navigationRow(d.plan.length?"Изменить план":"Создать план",async()=>{e.title=d.title||"";e.mode="plan";e.rows=d.plan.map(x=>({...x}));renderPrograms();},true));
      if(!d.plan.length&&d.dates.some(date=>date<d.date))body.append(actionButton("Копировать предыдущую тренировку",async()=>{
        const prev=d.dates.find(date=>date<d.date),source=await api(programQuery(e,prev));if(programPage!==e)return;
        const active=new Map(d.exercises.filter(x=>!x.archived).map(x=>[x.id,x]));
        e.title=source.title||"";e.rows=source.plan.filter(x=>active.get(x.exerciseId)?.revision===x.exerciseRevision).map(x=>({...x}));e.mode="plan";renderPrograms();
        if(e.rows.length!==source.plan.length)el("payments-note").textContent="Изменённые или архивные упражнения пропущены. Добавь их заново.";
      }));
      if(d.plan.length&&d.date<=d.today)body.append(navigationRow("Внести результаты",async()=>{
        e.mode="execution";renderPrograms();
      },true));
    }
    return;
  }
  body.append(label("h3",e.mode==="plan"?"План тренировки":"Фактическое выполнение"));
  if(e.mode==="actual")body.append(label("p","Ноль подходов означает, что упражнение не выполнено. План останется неизменным.","hint"));
  if(e.mode==="plan"){
    body.append(label("small","Изменения относятся только к этой дате и клиенту.","hint"));
    workoutFields(e,body,renderPrograms);
  }else for(let i=0;i<e.rows.length;i++){
    const row=e.rows[i],card=label("div","","form-card");card.append(label("strong",row.name));
    const input=(key,title,step,min,max)=>{const x=document.createElement("input");x.type="number";x.placeholder=title;x.step=step;x.min=min;x.max=max;x.value=row[key]??"";x.addEventListener("input",()=>{row[key]=x.value===""?null:Number(x.value);});card.append(label("label",title),x);};
    input("sets","Подходов","1",e.mode==="actual"?0:1,100);input("amount",programAmount(row.unit),"1",e.mode==="actual"?0:1,3600);
    if(["kg","machine"].includes(row.unit))input("load",exerciseUnits[row.unit],"any",0,10000);
    const note=document.createElement("input");note.maxLength=300;note.value=row.note;note.placeholder="Комментарий";note.addEventListener("input",()=>{row.note=note.value;});card.append(note);
    body.append(card);
  }
  body.append(actionButton("Сохранить",async()=>{
    if(!e.rows.length)throw Error("Добавь хотя бы одно упражнение.");
    const rows=e.rows.map(x=>{const r=e.mode==="plan"?planFields(x):programFields(x);if(e.mode==="actual"&&r.sets===0){r.amount=0;r.load=null;}return r;});
    const result=await api(e.path,{action:e.mode,clientId:p.member.id,date:d.date,revision:d.revision,rows,...(e.mode==="plan"?{title:e.title.trim()}:{})});
    if(programPage!==e)return;e.data=result;e.mode="view";e.rows=[];renderPrograms();el("payments-note").textContent="Сохранено.";
  },"primary"),actionButton("Отмена",async()=>{e.mode="view";e.rows=[];renderPrograms();},"secondary",true));
}
const measurementLabels={weight:"Вес, кг",chest:"Грудь, см",waist:"Талия, см",abdomen:"Живот, см",hips:"Бёдра, см",thigh:"Бедро, см",arm:"Рука, см"};
let progressPage=null;
async function openProgress(p){
  if(paymentPage!==p||p.pending||offlineSnapshot)return;
  const path="/groups/"+p.gid+"/progress";
  const data=await api(path+(p.trainer?"?clientId="+encodeURIComponent(p.member.id):""));
  if(paymentPage!==p)return;
  progressPage={p,path,data,metric:"weight",workload:0,editing:false};renderProgress();
}
function progressChart(points,unit){
  const box=label("div","","form-card");
  if(!points.length){box.append(label("p","Нет данных для графика.","hint"));return box;}
  const lo=Math.min(...points.map(p=>p.value)),hi=Math.max(...points.map(p=>p.value)),span=hi-lo||1;
  const start=Date.parse(points[0].date),duration=Date.parse(points.at(-1).date)-start||1;
  const ns="http://www.w3.org/2000/svg",svg=document.createElementNS(ns,"svg");svg.setAttribute("viewBox","0 0 320 130");svg.style.width="100%";svg.setAttribute("role","img");svg.setAttribute("aria-label","Динамика показателя");
  const xy=points.map(p=>[12+296*(Date.parse(p.date)-start)/duration,110-90*(p.value-lo)/span]);
  const line=document.createElementNS(ns,"polyline");line.setAttribute("points",xy.map(p=>p.join(",")).join(" "));line.setAttribute("fill","none");line.setAttribute("stroke","currentColor");line.setAttribute("stroke-width","2");svg.append(line);
  xy.forEach(([x,y])=>{const dot=document.createElementNS(ns,"circle");dot.setAttribute("cx",x);dot.setAttribute("cy",y);dot.setAttribute("r","3");dot.setAttribute("fill","currentColor");svg.append(dot);});
  box.append(label("p","Последнее: "+points.at(-1).value+" "+unit),label("p","Мин. "+lo+" · Макс. "+hi,"hint"),svg,label("p",numericDate(points[0].date)+" — "+numericDate(points.at(-1).date),"hint"));
  const history=document.createElement("details");history.append(label("summary","Значения по датам"));
  for(const p of [...points].reverse())history.append(label("p",numericDate(p.date)+" · "+p.value+" "+unit));
  box.append(history);return box;
}
function renderProgress(){
  const e=progressPage;if(!e||paymentPage!==e.p)return;
  const p=e.p,d=e.data,body=el("payments-body");body.replaceChildren();el("payments-title").textContent="Прогресс";
  const day=paymentDateField("Дата замеров",d.today,false,d.date);day.disabled=e.editing;body.append(day);
  day.addEventListener("input",()=>{if(day.value&&day.value!==d.date)run(async()=>{try{const next=await api(e.path+"?"+(p.trainer?"clientId="+encodeURIComponent(p.member.id)+"&":"")+"day="+encodeURIComponent(day.value));if(progressPage!==e)return;e.data=next;}finally{if(progressPage===e)renderProgress();}});});
  if(e.editing){
    const inputs={};
    for(const [key,title] of Object.entries(measurementLabels)){
      const input=document.createElement("input");input.type="number";input.placeholder=title;input.step="0.1";input.min="0.1";input.value=d.values[key]??"";inputs[key]=input;
      const field=label("label",title,"field");field.append(input);body.append(field);
    }
    body.append(label("p","Неизмеренные показатели оставь пустыми. При сохранении данные за эту дату заменяются.","hint"));
    body.append(actionButton("Сохранить замеры",async()=>{
      const values={};for(const [key,input] of Object.entries(inputs))if(input.value!=="")values[key]=Number(input.value);
      const result=await api(e.path,{clientId:p.member.id,date:d.date,revision:d.revision,values});
      if(progressPage!==e)return;e.data=result;e.editing=false;renderProgress();el("payments-note").textContent="Замеры сохранены.";
    },"primary"),actionButton("Отмена",async()=>{e.editing=false;renderProgress();},"secondary",true));return;
  }
  for(const [key,title] of Object.entries(measurementLabels))if(d.values[key]!=null)body.append(label("p",title+": "+d.values[key]));
  if(!Object.keys(d.values).length)body.append(label("p","На эту дату замеров нет.","hint"));
  if(p.trainer)body.append(actionButton(Object.keys(d.values).length?"Изменить замеры":"Внести замеры",async()=>{e.editing=true;renderProgress();},"primary",true));
  body.append(label("h3","Динамика замеров"));
  const select=profileChoice("Показатель",measurementLabels,e.metric,key=>{e.metric=key;renderProgress();});
  body.append(select,progressChart(d.measurements.filter(x=>x.values[e.metric]!=null).map(x=>({date:x.date,value:x.values[e.metric]})).reverse(),e.metric==="weight"?"кг":"см"));
  if(d.hasOlderMeasurements)body.append(label("p","График по последним 100 датам замеров.","hint"));
  body.append(label("h3","Рабочие веса"));
  if(d.workloads.length){
    e.workload=Math.min(e.workload,d.workloads.length-1);
    const work=profileChoice("Упражнение",Object.fromEntries(d.workloads.map((s,i)=>[String(i),s.name+" · "+exerciseUnits[s.unit]+" · ред. "+s.exerciseRevision])),String(e.workload),key=>{e.workload=Number(key);renderProgress();});
    const s=d.workloads[e.workload];
    body.append(work,progressChart(s.points,s.unit==="kg"?"кг":"ед. тренажёра"),label("p","Максимальная фактическая нагрузка за дату. Версии упражнения и единицы не смешиваются.","hint"));
  }else body.append(label("p","Нет записанных фактических нагрузок.","hint"));
  if(d.hasOlderWorkouts)body.append(label("p","Последние 100 дат с записью выполнения.","hint"));
}
function sessionChargeText(s){
  if(s.cancelled||s.trainingType!=="regular")return "";
  if(s.charged)return " · Списано 1 занятие";
  if(s.returned)return " · Списание отменено";
  return s.attendanceStatus==="unmarked"?"":" · Без списания";
}
function lessons(n){
  const one=n%10===1,few=n%10>=2&&n%10<=4;
  return n+" "+(n%100>=11&&n%100<=14?"занятий":one?"занятие":few?"занятия":"занятий");
}
function figures(...fields){
  const box=label("div","","ledger-figures");
  for(const [name,value] of fields){
    const col=label("div",""), raw=String(value), match=raw.match(/^(.+?)(\s+(?:₽|мин|ч|кг|занятие|занятия|занятий))$/u);
    const number=match?match[1]:raw;
    const metric=label("strong",number,fields.length===1&&number.length<=5&&/\d/.test(number)?"metric-display":"");
    if(match)metric.append(label("span",match[2],"metric-unit"));
    col.append(metric,label("small",name));box.append(col);
  }
  return box;
}
function ledgerValues(body,title,rows){
  const list=label("dl","","profile-block");
  for(const [key,value] of rows){
    const row=label("div","");row.append(label("dt",key),label("dd",String(value??"—")));list.append(row);
  }
  body.append(label("h3",title,"card-heading"),list);
}
function clientBalance(body,d){
  body.append(figures(["Остаток тренировок",d.unmatchedUnits?"—":d.remainingUnits??"—"]));
  if(d.unmatchedUnits)body.append(label("p","Проверьте списания вне оплаченных периодов. Остаток требует сверки.","draft-warning"));
  else if(d.remainingUnits==null)body.append(label("p","Остаток пока недоступен.","hint"));
  const rows=[["Оплачено за всё время",paymentMoney(d.paidMinor)],["Начислено",d.purchasedUnits],["Списано",d.usedUnits]];
  if(d.expiredUnits)rows.push(["Сгорело",d.expiredUnits]);
  if(d.futureUnits)rows.push(["Ещё не действует",d.futureUnits]);
  ledgerValues(body,"Обычные тренировки",rows);
  if(!d.unmatchedUnits&&d.remainingUnits>0&&Number.isInteger(d.prepaidUnits)){
    const active=d.remainingUnits-d.prepaidUnits,available=[];
    if(d.prepaidUnits)available.push(["Без срока действия",d.prepaidUnits]);
    if(active>0)available.push(["По абонементу",active]);
    ledgerValues(body,"Доступно сейчас",available);
    if(active>0)body.append(label("p","Остаток абонемента сгорает после последнего дня действия.","hint"));
  }
  if(d.personal?.paidMinor)ledgerValues(body,"Персональные тренировки",[["Оплачено отдельно",paymentMoney(d.personal.paidMinor)]]);
}
function kitDisclosure(head,initial=false,contentClass=""){
  const clip=label("div","","request-answer-clip"),content=label("div","","request-answer-content "+contentClass);
  let expanded=initial;
  function paint(){head.setAttribute("aria-expanded",String(expanded));content.inert=!expanded;}
  head.addEventListener("click",()=>{expanded=!expanded;paint();});
  clip.append(content);paint();return {clip,content};
}
function ledgerRow(title,subtitle,value){
  const row=label("div","","ledger-item"),head=label("button","","ledger-toggle"),info=label("span","");
  head.type="button";
  info.append(label("strong",title),label("small",subtitle));
  head.append(info,label("strong",value),label("span","","td-icon td-icon-chevron-right"));
  const {clip,content}=kitDisclosure(head,false,"ledger-content");
  row.append(head,clip);return {row,content};
}
function localStamp(iso){
  if(!iso)return "";
  return new Date(iso).toLocaleString("ru-RU",{day:"2-digit",month:"2-digit",year:"numeric",hour:"2-digit",minute:"2-digit"})+" (время устройства)";
}
function chargeRow(e){
  const session=e.date?numericDate(e.date)+" · "+e.start+"–"+e.end:"Неделя с "+numericDate(e.week);
  const mark=e.markAtEvent==="present"?"Посещение":e.markAtEvent==="absent"?"Пропуск":"Без отметки";
  const debit=e.delta===1,verb=debit?"Списано":"Возвращено";
  const {row,content}=ledgerRow(session,mark+" · "+verb,debit?"−1":"+1");
  const operation=e.operationLocal?numericDate(e.operationLocal.slice(0,10))+" "+e.operationLocal.slice(11)+" · "+e.timezone:localStamp(e.createdAt);
  content.append(label("p",verb+" 1 занятие · "+operation,"hint"));return row;
}
function ledgerHistory(body,p,payments){
  const d=p.data,items=(payments?d.events:d.chargeEvents)||[];
  if(payments)body.append(figures(["Оплачено за всё время",paymentMoney(d.paidMinor)]));
  else if(d.usedUnits!=null)body.append(figures(["Списано за всё время",lessons(d.usedUnits)]));
  if(!items.length){body.append(label("p",payments?"Пока нет оплат.":"Пока нет списаний.","hint"));return;}
  const list=label("div","","ledger-list");
  body.append(label("h3",payments?"Оплаты и отмены":"Списания и возвраты","card-heading"),list);
  const seen=new Set();
  function receiptRow(e){
    // Revisions arrive newest first, including across page boundaries.
    if(seen.has(e.receiptId))return document.createDocumentFragment();
    seen.add(e.receiptId);
    const cancelled=e.kind==="reverse",date=numericDate(e.paidOn),money=paymentMoney(e.amountMinor);
    const type=cancelled?"Оплата отменена":e.periodStart?"Абонемент":"Разовая оплата";
    const {row,content}=ledgerRow(date,type+" · "+lessons(e.units),money);
    if(e.periodStart)content.append(label("p","Срок действия "+numericDate(e.periodStart)+" — "+numericDate(e.periodEnd),"hint"));
    if(cancelled)content.append(label("p","Запись отменена "+localStamp(e.createdAt)+". В итог не входит.","hint"));
    else if(p.trainer)content.append(actionButton("Отменить запись об оплате",async()=>{
      if(await confirmAction("Отменить запись об оплате?",money+" от "+date+". Баланс изменится. Деньги автоматически не вернутся.")&&paymentPage===p)
        await submitPayment({action:"reverse",receiptId:e.receiptId});
    },"danger-button"));
    else if(!e.periodStart)content.append(label("p","Оплаченные занятия не сгорают","hint"));
    return row;
  }
  const render=payments?receiptRow:chargeRow;
  for(const e of items)list.append(render(e));
  olderOperations(list,p,payments?"payments":"charges",d,items,render);
}
function confirmAction(title,description,action="Подтвердить"){
  const dialog=el("payment-picker"),yes=label("button",action,"primary"),no=label("button","Отмена","secondary");
  let confirmed=false;
  yes.onclick=()=>{confirmed=true;dialog.close();};no.onclick=()=>dialog.close();
  dialog.setAttribute("aria-label",title);dialog.replaceChildren(label("strong",title),label("p",description),yes,no);
  return new Promise(resolve=>{dialog.addEventListener("close",()=>resolve(confirmed),{once:true});openOverlay(dialog);});
}
function renderAttendanceStats(body,data){
  const months=data.attendanceMonths||[],summary=label("div","","attendance-summary");
  const names=["За всё время",...months.map(row=>displayDate(row.month+"-01",{month:"long",year:"numeric"}))];
  const period=profileChoice("Период посещаемости",Object.fromEntries(names.map((name,i)=>[String(i),name])),"0",key=>show(Number(key)));
  period.setAttribute("aria-label","Период посещаемости");
  function show(i){
    const row=months[i-1]||data;
    summary.replaceChildren(figures(["Посещено",row.presentCount],["Пропущено",row.absentCount]));
    if(!row.presentCount&&!row.absentCount){summary.append(label("p","За этот период нет отметок.","hint"));return;}
    if(row.chargedPresent||row.chargedAbsent||row.unchargedPresent||row.unchargedAbsent){
      const table=label("table","","attendance-table");
      for(const [name,visited,missed] of [["","Посещено","Пропущено"],["Списано",row.chargedPresent,row.chargedAbsent],["Без списания",row.unchargedPresent,row.unchargedAbsent]]){
        const tr=label("tr",""),tag=name?"td":"th";
        tr.append(label("th",name),label(tag,String(visited)),label(tag,String(missed)));table.append(tr);
      }
      summary.append(label("h3","Обычные тренировки","card-heading"),table);
    }
    if(row.personalPresent||row.personalAbsent)ledgerValues(summary,"Персональные тренировки",[["Посещено",row.personalPresent],["Пропущено",row.personalAbsent]]);
  }
  if(months.length){const field=label("div","","field");field.append(label("span","Период посещаемости"),period);body.append(field);}
  show(0);body.append(summary);
}
function olderOperations(body,p,kind,source,items,render,afterLoad){
  const key=kind+"Before";
  if(!source[key])return;
  const data=p.data;
  const sessions=kind==="training"||kind==="completed";
  const more=actionButton(sessions?"Показать более ранние тренировки":"Показать более ранние операции",async()=>{
    const before=source[key];
    if(!before||paymentPage!==p||p.data!==data||offlineSnapshot)return;
    const query=new URLSearchParams({history:kind,before});
    if(p.trainer)query.set("clientId",p.member.id);
    const page=await api(p.path+"?"+query);
    if(paymentPage!==p||p.data!==data||account?.id!==p.uid||currentGroup?.id!==p.gid||offlineSnapshot||source[key]!==before)return;
    if(!Array.isArray(page.items)||page.next===before)throw Error("Обнови историю операций.");
    const nodes=page.items.map(render);
    more.before(...nodes);
    items.push(...page.items);
    source[key]=page.next;afterLoad?.();
    if(!page.next)more.remove();
    el("payments-note").textContent="";
  });
  body.append(more);
}
function paymentDateField(title,today,allowFuture=false,initial=allowFuture?"":today){
  const button=label("button","","secondary payment-date");
  button.type="button";
  function set(value){
    button.value=value;
    button.replaceChildren(label("span",title),label("strong",value?numericDate(value):"Выбрать"));
  }
  set(initial);
  button.addEventListener("click",()=>{
    if(busy||offlineSnapshot)return;
    const dialog=el("payment-picker"),row=label("div","","date-drums");
    const [maxYear,maxMonth,maxDay]=today.split("-").map(Number);
    const [y,m,d]=(button.value||today).split("-").map(Number);
    const months=Array.from({length:12},(_,i)=>displayDate("2000-"+String(i+1).padStart(2,"0")+"-01",{month:"long"}));
    function drum(name,first){
      const list=label("div","","date-drum");
      list.tabIndex=0;list.setAttribute("role","spinbutton");list.setAttribute("aria-label",name);
      list.setAttribute("aria-valuemin",first);row.append(list);
      let last=first;
      const read=()=>Math.min(last,Math.max(first,first+Math.round(list.scrollTop/44)));
      function focusValue(){
        const n=read();
        list.setAttribute("aria-valuenow",n);
        list.setAttribute("aria-valuetext",list.children[n-first].textContent);
        list.querySelector(".chosen")?.classList.remove("chosen");
        list.children[n-first].classList.add("chosen");
      }
      function range(end,n){
        if(!list.children.length||end!==last){
          last=end;list.setAttribute("aria-valuemax",end);
          list.replaceChildren(...Array.from({length:end-first+1},(_,i)=>label("span",name==="Месяц"?months[i]:String(i+first))));
        }
        list.scrollTop=(Math.min(end,n)-first)*44;focusValue();
      }
      list.addEventListener("click",e=>{if(e.target!==list)list.scrollTop+=e.target.getBoundingClientRect().top-list.getBoundingClientRect().top-44;});
      list.addEventListener("keydown",e=>{
        if(["ArrowDown","ArrowUp"].includes(e.key)){e.preventDefault();list.scrollTop+=e.key==="ArrowDown"?44:-44;}
      });
      list.addEventListener("scroll",()=>{focusValue();if(list!==day.list)sync();});
      return {list,read,range};
    }
    const day=drum("День",1),month=drum("Месяц",1),year=drum("Год",1900);
    function sync(){
      const capped=!allowFuture&&year.read()===maxYear;
      const lastMonth=capped?maxMonth:12;
      if(+month.list.getAttribute("aria-valuemax")!==lastMonth)month.range(lastMonth,month.read());
      const lastDay=capped&&month.read()===maxMonth?maxDay:new Date(Date.UTC(year.read(),month.read(),0)).getUTCDate();
      if(+day.list.getAttribute("aria-valuemax")!==lastDay)day.range(lastDay,day.read());
    }
    const done=label("button","Готово","primary"),cancel=label("button","Отмена","secondary");
    done.type=cancel.type="button";
    done.addEventListener("click",()=>{
      sync();set([year.read(),month.read(),day.read()].map(n=>String(n).padStart(2,"0")).join("-"));
      button.dispatchEvent(new Event("input",{bubbles:true}));dialog.close();
    });
    cancel.addEventListener("click",()=>dialog.close());
    dialog.setAttribute("aria-label",title);dialog.replaceChildren(label("strong",title),row,done,cancel);openOverlay(dialog);
    year.range(maxYear+(allowFuture?100:0),y);month.range(12,m);day.range(31,d);sync();
  });
  return button;
}
function renderPayments(){
  const p=paymentPage;if(!p)return;
  const d=p.data,body=el("payments-body");body.replaceChildren();
  cardHeader(p);
  const screen=p.screen;
  if(screen==="home"){if(p.trainingOnly)renderTrainingHome(p,body);else renderCardHome(p,body);return;}
  if(["profile","goals","format","training"].includes(screen)){renderClientCard(p,body);return;}
  if(screen==="attendance"){renderAttendanceStats(body,d);return;}
  if(screen==="balance"){clientBalance(body,d);return;}
  if(screen==="charges"||screen==="receipts"){ledgerHistory(body,p,screen==="receipts");return;}
  const t=d.tariff;
  if(screen==="pay"){
  const recipient=d.card?.name||p.member?.name||"";
  if(p.trainer)body.append(label("strong",recipient));
  if(p.trainer&&t){
    const amount=label("input","");amount.inputMode="decimal";amount.placeholder="Сумма, ₽";amount.value=tariffPrice(t.priceMinor);
    const date=paymentDateField("Дата оплаты",d.today);
    const start=paymentDateField("Начало периода",d.today,true);
    const end=paymentDateField("Конец периода",d.today,true);
    const calculated=label("p","","hint");
    const calc=()=>{
      try{const a=parseTariffPrice(amount.value);const n=t.mode==="monthly"?(a===t.priceMinor?t.sessionCount:0):a/t.priceMinor;
        calculated.textContent=Number.isInteger(n)&&n>=1&&n<=10000?"Будет начислено "+lessons(n):"Сумма не соответствует тарифу.";
      }catch{calculated.textContent="Укажи точную сумму.";}
    };
    amount.addEventListener("input",calc);calc();
    const fields=label("div","","form-card payment-fields"),amountField=label("label","Сумма, ₽","field");
    amountField.append(amount);fields.append(amountField,date);
    if(t.mode==="monthly")fields.append(start,end);
    body.append(label("p",t.mode==="monthly"?"Один абонемент: "+paymentMoney(t.priceMinor):"За занятие: "+paymentMoney(t.priceMinor),"hint"),fields);
    body.append(calculated,actionButton("Подтвердить оплату",async()=>{
      const a=parseTariffPrice(amount.value), n=t.mode==="monthly"?(a===t.priceMinor?t.sessionCount:0):a/t.priceMinor;
      if(!Number.isInteger(n)||n<1||n>10000||!date.value||(t.mode==="monthly"&&(!start.value||!end.value||end.value<start.value)))throw Error("Проверь сумму и даты.");
      if(!await confirmAction("Записать оплату?",recipient+" · "+paymentMoney(a)+" · "+lessons(n)+" · "+numericDate(date.value))||paymentPage!==p)return;
      await submitPayment({action:"receipt",amountMinor:a,units:n,tariffRevision:t.revision,paidOn:date.value,periodStart:t.mode==="monthly"?start.value:null,periodEnd:t.mode==="monthly"?end.value:null});
    },"primary"));
  }else if(p.trainer)body.append(label("p","Сначала настрой тариф группы.","hint"));
  return;
  }
  if(screen==="personal"&&d.personal){
    const personal=d.personal,price=t?.personalPriceMinor;
    body.append(figures(["Оплачено отдельно",paymentMoney(personal.paidMinor)]),label("p","Не расходуют абонемент. Оплата привязана к завершённому занятию.","hint"));
    const paidOn=paymentDateField("Дата персональной оплаты",d.today);
    if(p.trainer&&price)body.append(paidOn);
    if(p.trainer&&!price)body.append(label("p","Настрой персональный тариф группы.","hint"));
    if(!personal.sessions.length)body.append(label("p","Нет завершённых персональных тренировок.","hint"));
    const done=label("div","","ledger-list");
    body.append(label("h3","Завершённые тренировки","card-heading"),done);
    function completedRow(s){
      const title=numericDate(s.date)+" · "+s.start;
      const {row,content}=ledgerRow(title,s.paid?"Оплачено":"Без оплаты",s.paid?paymentMoney(s.amountMinor):"—");
      content.append(label("p","Время группы · "+s.timezone,"hint"));
      if(p.trainer&&s.paid)content.append(actionButton("Отменить запись об оплате",async()=>{
        if(await confirmAction("Отменить запись об оплате?",title+" · "+paymentMoney(s.amountMinor)+". Деньги автоматически не вернутся.")&&paymentPage===p)await submitPayment({action:"personal_reverse",sessionId:s.sessionId});
      },"danger-button"));
      if(p.trainer&&!s.paid&&price)content.append(actionButton("Отметить оплату "+paymentMoney(price),async()=>{
        if(!paidOn.value)throw Error("Укажи дату оплаты.");
        if(await confirmAction("Записать оплату?",title+" · "+paymentMoney(price))&&paymentPage===p)await submitPayment({action:"personal_receipt",sessionId:s.sessionId,week:s.week,publicationRevision:s.publicationRevision,tariffRevision:t.revision,amountMinor:price,paidOn:paidOn.value});
      },"primary"));
      return row;
    }
    for(const s of personal.sessions)done.append(completedRow(s));
    olderOperations(done,p,"completed",personal,personal.sessions,completedRow);
    const history=label("div","","ledger-list");
    body.append(label("h3","История персональных оплат","card-heading"),history);
    if(!personal.events.length)body.append(label("p","Пока нет оплат.","hint"));
    function personalRow(e){
      const paid=e.kind==="receipt";
      const {row,content}=ledgerRow(numericDate(e.date)+" · "+e.start,paid?"Оплачено":"Запись отменена",paymentMoney(e.amountMinor));
      content.append(label("p",paid?"Дата оплаты "+numericDate(e.paidOn):"Отменено "+localStamp(e.createdAt),"hint"));
      return row;
    }
    for(const e of personal.events)history.append(personalRow(e));
    olderOperations(history,p,"personal",personal,personal.events,personalRow);
  }
}
async function submitPayment(fields){
  const p=paymentPage;if(!p||!p.trainer||offlineSnapshot||account?.id!==p.uid||currentGroup?.id!==p.gid)return;
  const base={...fields,clientId:p.member.id,revision:fields.action.startsWith("personal_")?p.data.personal.revision:p.data.revision};
  const signature=JSON.stringify(base);
  if(p.pending&&p.pending.signature!==signature)throw Error("Результат предыдущей операции неизвестен. Закрой и открой историю для проверки.");
  if(!p.pending)p.pending={signature,body:{...base,operationId:crypto.randomUUID()}};
  try{
    const next=await api(p.path,p.pending.body);
    if(paymentPage!==p)return;
    if(fields.action==="receipt"&&p.fromAttendance&&attendanceEditor===p.fromAttendance){
      p.pending=null;
      attendanceEditor.paid=p.member.id;
      closePayments();
      renderAttendance();
      return;
    }
    if(activeView==="calendar")p.refreshDiary=true;
    p.data=next;p.pending=null;p.dirty=false;if(p.screen==="pay")p.screen="balance";renderPayments();el("payments-note").textContent="Запись сохранена.";
  }catch(e){if(e.status)p.pending=null;throw e;}
}
el("payments-close").addEventListener("click",()=>{if(!busy)closePayments();});
el("payments-dialog").addEventListener("cancel",e=>{e.preventDefault();cardBack();});
function groupSettingsChanged(){
  return el("rename-name").value.trim()!==currentGroup.name||
    el("group-profile-gym").value.trim()!==(groupProfile?.gym||"")||
    el("group-profile-address").value.trim()!==(groupProfile?.address||"")||
    Boolean(el("group-profile-file").files?.length)||removeGroupLogo||
    el("tariff-mode").value!==(groupTariff?.mode||"per_session")||
    el("tariff-price").value!==tariffPrice(groupTariff?.priceMinor)||
    el("tariff-personal").value!==tariffPrice(groupTariff?.personalPriceMinor)||
    (el("tariff-mode").value==="monthly"&&el("tariff-count").value!==String(groupTariff?.sessionCount??""));
}
function groupSettingsSaved(){
  el("group-settings-status").textContent=groupSettingsChanged()?"Есть несохранённые изменения":"Данные сохранены";
}
function clearGroupStatus(){el("group-settings-status").textContent="";}
el("settings").addEventListener("input",clearGroupStatus);
el("settings").addEventListener("change",clearGroupStatus);
el("settings").addEventListener("submit",clearGroupStatus,true);
el("group-settings-done").addEventListener("click",async()=>{
  if(busy||!currentGroup||activeView!=="settings")return;
  if(groupSettingsChanged()&&!await confirmNotice("Выйти без сохранения изменений?"))return;
  const depth=activeRoute?.groupDepth;
  if(Number.isInteger(depth)&&depth>=0&&depth<navDepth){
    if(navDepth-depth===1)history.back();else history.go(depth-navDepth);
  }
  else run(()=>openGroup(currentGroup.id));
});
function openSettings(){
  clearGroupStatus();
  if(offlineSnapshot)return;
  el("rename-name").value=currentGroup.name;
  renderGroupProfileEditor();
  el("work-summary").textContent=workSettings?workSettings.days.filter(d=>d.enabled).length+" рабочих дней · "+workSettings.duration+" мин · шаг "+workSettings.step+" мин":"График пока не настроен.";
  renderTariff();
  show("settings");
}
function tariffPrice(minor){return minor==null?"":String(minor/100);}
function parseTariffPrice(value,optional=false){
  const s=String(value??"").trim().replace(",",".");
  if(optional&&!s)return null;
  if(!/^\d{1,8}(?:\.\d{1,2})?$/.test(s))throw Error("Укажи стоимость в рублях, не более двух знаков после запятой.");
  const parts=s.split("."), minor=Number(parts[0])*100+Number((parts[1]||"").padEnd(2,"0"));
  if(!Number.isSafeInteger(minor)||minor<1||minor>1000000000)throw Error("Проверь стоимость.");
  return minor;
}
function toggleTariffCount(){
  const monthly=el("tariff-mode").value==="monthly";
  el("tariff-count-field").hidden=!monthly;el("tariff-count").disabled=!monthly;el("tariff-count").required=monthly;
}
function renderTariff(){
  el("tariff-state").textContent=groupTariff?"Текущая версия: "+groupTariff.revision:"Тарифы ещё не настроены.";
  el("tariff-mode").value=groupTariff?.mode||"per_session";
  const mode=profileChoice("Обычные тренировки",{per_session:"За тренировку",monthly:"Месячный абонемент"},el("tariff-mode").value,key=>{
    el("tariff-mode").value=key;toggleTariffCount();clearGroupStatus();
  });
  mode.id="tariff-mode-choice";el("tariff-mode-control").replaceChildren(mode);
  el("tariff-price").value=tariffPrice(groupTariff?.priceMinor);
  el("tariff-count").value=groupTariff?.mode==="monthly"?String(groupTariff.sessionCount):"";
  el("tariff-personal").value=tariffPrice(groupTariff?.personalPriceMinor);
  toggleTariffCount();
}
bindForm("tariff-form",async(data)=>{
  if(offlineSnapshot||currentGroup?.role!=="trainer")return;
  const count=data.mode==="monthly"?Number(data.count):1;
  if(!Number.isInteger(count)||count<1||count>100)throw Error("Укажи количество занятий от 1 до 100.");
  const result=await api("/groups/"+currentGroup.id+"/tariff",{
    revision:groupTariff?.revision||0,mode:data.mode,currency:"RUB",
    priceMinor:parseTariffPrice(data.price),sessionCount:count,personalPriceMinor:parseTariffPrice(data.personal,true)});
  groupTariff=result.tariff;renderTariff();groupSettingsSaved();
});
bindForm("rename-form",async(data)=>{await api("/groups/"+currentGroup.id+"/rename",data);await openGroup(currentGroup.id,false,false);openSettings();groupSettingsSaved();});
el("group-profile-choose").addEventListener("click",()=>{if(!offlineSnapshot&&!busy)el("group-profile-file").click();});
el("group-profile-file").addEventListener("change",()=>{
  if(offlineSnapshot||busy)return;
  removeGroupLogo=false;const file=el("group-profile-file").files?.[0];
  el("group-profile-note").textContent=file?"Новый логотип будет сохранён после подтверждения.":"";
  el("group-profile-remove").hidden=!file&&!groupLogoSrc(groupProfile?.logo);
  setGroupLogo("group-profile-preview",groupProfile?.logo);
});
el("group-profile-remove").addEventListener("click",()=>{
  if(offlineSnapshot||busy)return;
  clearGroupStatus();removeGroupLogo=true;el("group-profile-file").value="";setGroupLogo("group-profile-preview",null);
  el("group-profile-remove").hidden=true;el("group-profile-note").textContent="Логотип будет удалён после сохранения.";
});
bindForm("group-profile-form",async()=>{
  if(offlineSnapshot||currentGroup?.role!=="trainer")return;
  const gid=currentGroup.id,uid=account?.id,body={revision:groupProfile?.revision||0,gym:el("group-profile-gym").value,address:el("group-profile-address").value};
  const file=el("group-profile-file").files?.[0];
  if(file)body.logo=await prepareGroupLogo(file);else if(removeGroupLogo)body.logo=null;
  if(currentGroup?.id!==gid||account?.id!==uid||offlineSnapshot)return;
  const result=await api("/groups/"+gid+"/group-profile",body);
  if(currentGroup?.id!==gid||account?.id!==uid)return;
  groupProfile=result.profile;renderGroupProfile();renderGroupProfileEditor();groupSettingsSaved();
});

const weekdays=["Понедельник","Вторник","Среда","Четверг","Пятница","Суббота","Воскресенье"];
function timeField(value,caption,cls){
  const wrap=label("label","","time-field");wrap.append(label("span",caption));
  const input=document.createElement("input");input.type="time";input.value=value;input.className=cls;input.required=true;wrap.append(input);return wrap;
}
function addBreak(container,interval={start:"12:00",end:"13:00"}){
  if(container.children.length>=(container===el("exception-breaks")?12:6))return;
  const row=label("div","","break-row");row.append(timeField(interval.start,"Перерыв с","break-start"),timeField(interval.end,"до","break-end"));
  const extra=container===el("exception-breaks");const remove=label("button",extra?"Убрать перерыв":"×",extra?"secondary":"icon-button");remove.type="button";remove.setAttribute("aria-label","Убрать перерыв");remove.addEventListener("click",()=>row.remove());row.append(remove);container.append(row);
}
function openWork(){
  if(offlineSnapshot)return;
  const s=workSettings;
  el("work-timezone").value=s?.timezone||Intl.DateTimeFormat().resolvedOptions().timeZone||"UTC";
  el("work-duration").value=s?.duration||60;el("work-step").value=s?.step||30;
  el("work-days").replaceChildren();
  weekdays.forEach((name,i)=>{
    const day=s?.days[i]||{enabled:false,start:"08:00",end:"18:00",breaks:[]};
    const row=label("div","","work-day"), head=label("label","","day-toggle switch-row");
    const enabled=document.createElement("input");enabled.type="checkbox";enabled.setAttribute("role","switch");enabled.className="day-enabled";enabled.checked=day.enabled;
    head.append(label("strong",name),enabled);row.append(head);
    const fields=label("div","","day-fields"), times=label("div","","time-pair");
    times.append(timeField(day.start||"08:00","С","day-start"),timeField(day.end||"18:00","До","day-end"));fields.append(times);
    const breaks=label("div","","break-list");for(const b of day.breaks||[])addBreak(breaks,b);fields.append(breaks);
    const add=label("button","+ Перерыв","text-button");add.type="button";add.addEventListener("click",()=>addBreak(breaks));fields.append(add);
    function toggle(){fields.hidden=!enabled.checked;fields.querySelectorAll("input").forEach(x=>x.disabled=!enabled.checked);}
    enabled.addEventListener("change",toggle);toggle();row.append(fields);el("work-days").append(row);
  });show("work");
}
bindForm("work-form",async()=>{
  const days=[...el("work-days").children].map(row=>{
    if(!row.querySelector(".day-enabled").checked)return {enabled:false};
    return {enabled:true,start:row.querySelector(".day-start").value,end:row.querySelector(".day-end").value,breaks:[...row.querySelectorAll(".break-row")].map(b=>({start:b.querySelector(".break-start").value,end:b.querySelector(".break-end").value}))};
  });
  const result=await api("/groups/"+currentGroup.id+"/work-settings",{timezone:el("work-timezone").value.trim(),duration:Number(el("work-duration").value),step:Number(el("work-step").value),days});
  workSettings=result.settings;openSettings();groupSettingsSaved();
});

let calendarData=null, selectedDate="", draftEditor=null, attendanceEditor=null;
let monthState=null;
function mondayOf(date){return shiftDay(date,-((new Date(date+"T12:00Z").getUTCDay()+6)%7));}
function closeMonth(){
  monthState=null;el("month-legend").hidden=true;
  if(el("month-dialog").open)el("month-dialog").close();
  el("month-detail").replaceChildren();el("month-grid").replaceChildren();
}
function journalStatus(event,person){
  if(["scheduled","ongoing","cancelled"].includes(event.state))return "";
  const mark=attendanceText(person.status);
  if(person.charged)return mark+" · списано";
  if("charged" in person&&["present","absent"].includes(person.status))return mark+" · без списания";
  if(person.paid)return mark+" · оплачено "+paymentMoney(person.paidMinor)+" ("+displayDate(person.paidOn,{day:"numeric",month:"short"})+")";
  if("paid" in person)return mark+" · нет оплаты";
  return mark;
}
function renderJournalDay(detail,rows){
  const sessions=rows.filter(e=>!("amountMinor" in e)),payments=rows.filter(e=>"amountMinor" in e);
  const people=sessions.filter(e=>e.state==="finished").flatMap(e=>e.people);
  if(people.length){
    const present=people.filter(p=>p.status==="present").length,absent=people.filter(p=>p.status==="absent").length;
    detail.append(label("small","Посетили "+present+" · Пропустили "+absent+" · Списано "+people.filter(p=>p.charged).length,"hint"));
  }
  for(const e of sessions){
    const item=label("div","","journal-entry");
    const kind=({personal:"Персональная",window:"Моя тренировка",regular:"Обычная"})[e.trainingType]||"Тренировка";
    const state=({scheduled:" · В плане",ongoing:" · Идёт",cancelled:" · Отменено"})[e.state]||"";
    item.append(label("strong",e.start+" – "+e.end),label("small",kind+state,e.state==="cancelled"?"journal-absent":"hint"));
    if(e.previous)item.append(label("small","Перенос с "+displayDate(e.previous.date,{day:"numeric",month:"short"})+", "+e.previous.start,"hint"));
    for(const person of e.people){
      item.append(label("span",person.name));
      const text=journalStatus(e,person);
      if(text)item.append(label("small",text,person.status==="present"?"journal-present":person.status==="absent"?"journal-absent":"hint"));
    }
    detail.append(item);
  }
  if(payments.length){
    detail.append(label("strong","Оплаты за день · "+paymentMoney(payments.reduce((sum,e)=>sum+e.amountMinor,0)),"journal-present"));
    for(const p of payments){
      const item=label("div","","journal-entry");
      item.append(label("span",p.name+" · "+paymentMoney(p.amountMinor)),
        label("small",p.category==="personal"?"Персональные":p.units?"Обычные · занятий "+p.units:"Обычные","hint"));
      detail.append(item);
    }
  }
}
function monthShift(date,n){
  const d=new Date(date.slice(0,7)+"-01T12:00Z");
  d.setUTCMonth(d.getUTCMonth()+n);
  return d.toISOString().slice(0,10);
}
function monthPanel(p,first,mini=false){
  const panel=label(mini?"button":"section","",mini?"mini-month":"month-panel");
  panel.dataset.first=first;
  panel.append(label("strong",displayDate(first,{month:"long"})));
  const grid=label("div","","month-cells");
  panel.append(grid);
  if(mini)panel.addEventListener("click",()=>run(()=>openMonth(first)));
  else grid.append(...shortDays.map(d=>label("small",d)));
  for(let d=mondayOf(first);d<first;d=shiftDay(d,1))grid.append(label("span",""));
  for(let d=first;d<monthShift(first,1);d=shiftDay(d,1)){
    const cell=label(mini?"span":"button","","month-cell");
    cell.append(label("b",String(+d.slice(-2))));
    if(d===calendarData.today)cell.classList.add("current");
    if(!mini){
      cell.setAttribute("aria-pressed",String(d===selectedDate));
      cell.setAttribute("aria-label",displayDate(d,{weekday:"long",day:"numeric",month:"long"}));
      cell.addEventListener("click",()=>{if(!busy){closeMonth();run(()=>loadCalendar(mondayOf(d),d));}});
      const dots=label("span","","event-dots");
      const types=new Set((p.days[d]||[]).map(e=>e.amountMinor?"done":e.state==="cancelled"?"cancelled":e.trainingType||"regular"));
      for(const type of types)dots.append(label("i","","event-"+type));
      cell.append(dots);
    }
    grid.append(cell);
  }
  return panel;
}
function renderYear(p){
  const grid=el("month-grid");
  p.year=true;
  el("month-title").textContent=displayDate(p.date,{month:"long"});
  grid.replaceChildren();
  const year=+p.date.slice(0,4);
  for(let y=year;y<=Math.min(year+1,2099);y++){
    const block=label("section","","year-panel");
    block.append(label("h2",String(y)));
    for(let i=0;i<12;i++)block.append(monthPanel(p,monthShift(y+"-01-01",i),true));
    grid.append(block);
  }
  grid.scrollTop=0;
  el("month-prev").disabled=year===2000;el("month-next").disabled=year===2099;
  el("journal-wrap").hidden=true;
  el("month-journal").hidden=true;
}
function renderMonth(p){
  const grid=el("month-grid"),first=monthShift(p.date,0),detail=el("month-detail");
  p.year=false;
  el("month-title").textContent=first.slice(0,4);
  el("month-prev").disabled=first==="2000-01-01";el("month-next").disabled=first==="2099-12-01";
  grid.replaceChildren(monthPanel(p,first));grid.scrollTop=0;
  el("journal-wrap").hidden=false;
  el("month-journal").hidden=false;
  el("month-journal").setAttribute("aria-expanded",String(el("journal-wrap").open));
  el("journal-heading").textContent="Журнал · "+displayDate(p.date,{day:"numeric",month:"long"});
  p.first=p.last=first;
  void extendMonth(p,1);
  detail.replaceChildren(label("strong",displayDate(p.date,{weekday:"long",day:"numeric",month:"long"})));
  const rows=p.days[p.date]||[];
  if(!rows.length)detail.append(label("p","Нет записей","hint"));
  if(p.trainer){renderJournalDay(detail,rows);return;}
  for(const entry of rows){
    if(entry.amountMinor)detail.append(label("div","Оплата · "+entry.name+" · "+paymentMoney(entry.amountMinor)));
    else{
      detail.append(label("strong",entry.start+" — "+entry.end));
      for(const person of entry.people)detail.append(label("div",person.name+("status" in person?" · "+attendanceText(person.status):"")));
    }
  }
}
async function extendMonth(p,step){
  if(monthState!==p||p.loading||p.year||!p.first)return;
  const first=monthShift(step>0?p.last:p.first,step);
  if(first<"2000-01-01"||first>"2099-12-01")return;
  p.loading=true;
  const grid=el("month-grid");
  try{
    const result=await api("/groups/"+encodeURIComponent(p.gid)+"/calendar/month?month="+first.slice(0,7)+"&journal=true");
    if(monthState!==p||account?.id!==p.uid||currentGroup?.id!==p.gid||offlineSnapshot||p.year)return;
    Object.assign(p.days,result.days);
    const panel=monthPanel(p,first);
    if(step>0){
      grid.append(panel);p.last=first;
      if(p.first===monthShift(p.date,0))window.requestAnimationFrame?.(()=>{if(monthState===p&&!p.year&&p.first===monthShift(p.date,0))void extendMonth(p,-1);});
    }
    else{
      const height=grid.scrollHeight;
      grid.prepend(panel);grid.scrollTop+=grid.scrollHeight-height;p.first=first;
    }
  }catch{if(monthState===p)el("month-detail").textContent="Не удалось загрузить месяц. Повтори попытку.";}
  finally{p.loading=false;}
}
el("month-grid").addEventListener("scroll",()=>{
  const p=monthState,grid=el("month-grid");
  if(!p||p.year||!p.first)return;
  const active=Array.from(grid.children).find(c=>c.offsetTop+c.offsetHeight>grid.scrollTop+40);
  if(active){p.visible=active.dataset.first;el("month-title").textContent=p.visible.slice(0,4);}
  if(grid.scrollTop<30)void extendMonth(p,-1);
  else if(grid.scrollTop+grid.clientHeight>=grid.scrollHeight-160)void extendMonth(p,1);
});
el("month-title").addEventListener("click",()=>{
  const p=monthState;if(!p||busy||!p.days)return;
  if(p.year)run(()=>openMonth(p.date));
  else{if(p.visible&&p.visible.slice(0,7)!==p.date.slice(0,7))p.date=p.visible;renderYear(p);}
});
async function openMonth(date){
  if(!currentGroup||!account||offlineSnapshot||activeView!=="calendar")return;
  const p={date,gid:currentGroup.id,uid:account.id,trainer:currentGroup.role==="trainer"};monthState=p;el("journal-wrap").open=false;el("month-journal").setAttribute("aria-expanded","false");
  el("month-legend").hidden=!p.trainer;
  el("calendar-history-open").textContent=p.trainer?"Изменения за неделю":"История расписания";
  el("calendar-archive-open").hidden=p.trainer;
  el("month-grid").replaceChildren();el("month-detail").textContent="Загрузка…";
  if(!el("month-dialog").open)openOverlay(el("month-dialog"));
  const result=await api("/groups/"+encodeURIComponent(p.gid)+"/calendar/month?month="+date.slice(0,7)+"&journal=true");
  if(monthState!==p||account?.id!==p.uid||currentGroup?.id!==p.gid||offlineSnapshot)return;
  p.days=result.days;renderMonth(p);
}
el("week-label").addEventListener("click",()=>run(()=>openMonth(selectedDate)));
el("month-close").addEventListener("click",closeMonth);
el("month-journal").addEventListener("click",()=>{
  if(!monthState||monthState.year||busy)return;
  const journal=el("journal-wrap");journal.open=!journal.open;
  el("month-journal").setAttribute("aria-expanded",String(journal.open));
});
el("journal-wrap").addEventListener("toggle",()=>el("month-journal").setAttribute("aria-expanded",String(el("journal-wrap").open)));
el("month-dialog").addEventListener("cancel",closeMonth);
for(const [id,delta] of [["month-prev",-1],["month-next",1]])el(id).addEventListener("click",()=>{
  if(!monthState||busy)return;
  if(monthState.year){monthState.date=monthShift(monthState.date,12*delta);renderYear(monthState);return;}
  const next=monthShift(monthState.visible||monthState.date,delta);
  if(next>="2000-01-01"&&next<="2099-12-01")run(()=>openMonth(next));
});
el("month-choose").addEventListener("click",()=>{
  if(!monthState||busy)return;
  const date=monthState.date;closeMonth();run(()=>loadCalendar(mondayOf(date),date));
});

const shortDays=["Пн","Вт","Ср","Чт","Пт","Сб","Вс"];
function shiftDay(iso,days){const d=new Date(iso+"T12:00:00Z");d.setUTCDate(d.getUTCDate()+days);return d.toISOString().slice(0,10);}
function numericDate(iso){return String(iso??"").replace(/^(\d{4})-(\d{2})-(\d{2})$/,"$3.$2.$1");}
function displayDate(iso,options){
  if(options.day&&options.month){
    const prefix=options.weekday?displayDate(iso,{weekday:options.weekday})+", ":"";
    return prefix+numericDate(iso);
  }
  return new Intl.DateTimeFormat("ru-RU",{...options,timeZone:"UTC"}).format(new Date(iso+"T12:00:00Z"));}
function readResponse(data){
  requestData=data;
  requestChoices=JSON.parse(JSON.stringify(data?.response?.selections||{}));
  requestSkip=Boolean(data?.response?.noTraining);
  reqDirty(false);
}
async function diaryRequests(cal,local){
  if(cal.role!=="client"||currentGroup.role!=="client"||requestDirty)return;
  const gid=currentGroup.id,uid=account.id;
  const data=local?offlineSnapshot.entries[gid]?.requests?.data:await api(requestPath()+"?week="+cal.week);
  if(currentGroup?.id!==gid||account?.id!==uid||requestDirty)return;
  readResponse(data?.week===cal.week&&data.role==="client"?data:null);
}
async function loadCalendar(week="",selected=""){
  if(requestDirty&&activeView==="calendar"&&!offlineSnapshot&&!offlineChecking&&!await mayLeaveRequests())return;
  closeWeekArchive();closePublicationHistory();
  const local=offlineSnapshot&&!offlineChecking;
  const data=local?offlineSnapshot.entries[currentGroup?.id]?.calendar?.data:await api("/groups/"+currentGroup.id+"/calendar?attendance=true"+(week?"&week="+encodeURIComponent(week):""));
  if(!data){el("client-request").hidden=true;calendarData=null;selectedDate="";el("week-label").textContent="";el("week-days").replaceChildren();el("day-label").textContent="";el("exception-open").hidden=true;el("day-calendar").replaceChildren(label("p","Нет сохранённого календаря.","calendar-empty"));el("calendar-note").textContent="";el("calendar-history-open").hidden=true;show("calendar");return;}
  if(local&&week&&week!==data.week){message("Эта неделя не сохранена.",true);return;}
  await diaryRequests(data,local);
  el("client-feedback").textContent="";
  calendarData=data;selectedDate=data.days.some(d=>d.date===selected)?selected:data.days.some(d=>d.date===data.today)?data.today:data.days[0].date;
  await renderCalendar();
  void refreshDiaryRequestsBadge();
}

function closeWeekArchive(){
  weekArchive=null;el("week-archive-body").replaceChildren();
  if(el("week-archive-dialog").open)el("week-archive-dialog").close();
}
function archiveCurrent(p){
  return weekArchive===p&&account?.id===p.uid&&currentGroup?.id===p.gid&&activeView===p.kind&&
    !offlineSnapshot&&(p.kind!=="requests"||!requestDirty);
}
async function archivePage(p,before=""){
  let result;
  try{result=await api("/groups/"+encodeURIComponent(p.gid)+"/weeks?kind="+p.kind+(before?"&before="+encodeURIComponent(before):""));}
  catch(e){if(weekArchive===p)closeWeekArchive();throw e;}
  if(!archiveCurrent(p))return;
  const body=el("week-archive-body");body.replaceChildren();
  if(!result.items.length)body.append(label("p","Нет недель с сохранёнными данными."));
  for(const item of result.items){
    const week=item.week,selected=week===p.selected;
    const title=displayDate(week,{day:"numeric",month:"short"})+" — "+displayDate(shiftDay(week,6),{day:"numeric",month:"short",year:"numeric"});
    const button=actionButton(title+(selected?" · Выбрано":""),async()=>{
      if(!archiveCurrent(p))return;
      closeWeekArchive();
      if(p.kind==="calendar")await loadCalendar(week);else await loadRequests(week);
    },"secondary");
    body.append(button);
  }
  if(result.next)body.append(actionButton("Более ранние недели",()=>archivePage(p,result.next),"text-button"));
  if(before)body.append(actionButton("К последним неделям",()=>archivePage(p),"text-button"));
}
async function openWeekArchive(kind){
  if(kind==="calendar")closeMonth();
  if(!account||!currentGroup||offlineSnapshot||activeView!==kind||(kind==="requests"&&requestDirty))return;
  const data=kind==="calendar"?calendarData:requestData;
  if(!data)return;
  closeWeekArchive();
  const p={gid:currentGroup.id,uid:account.id,kind,selected:data.week};
  weekArchive=p;openOverlay(el("week-archive-dialog"));await archivePage(p);
}
el("calendar-archive-open").addEventListener("click",()=>run(()=>openWeekArchive("calendar"),el("calendar-archive-open")));
el("requests-archive-open").addEventListener("click",()=>run(()=>openWeekArchive("requests"),el("requests-archive-open")));
el("week-archive-close").addEventListener("click",()=>{if(!busy)closeWeekArchive();});
el("week-archive-dialog").addEventListener("cancel",e=>{e.preventDefault();if(!busy)closeWeekArchive();});

function closePublicationHistory(){
  publicationHistory=null;el("publication-history-body").replaceChildren();
  if(el("publication-history-dialog").open)el("publication-history-dialog").close();
}
function historyEventText(e){
  return ({published:"Расписание утверждено",withdrawn:"Неделя возвращена в черновик",move:"Тренировка перенесена",cancel:"Тренировка отменена",book:"Клиент записан",addRegular:"Назначена обычная тренировка",addPersonal:"Назначена персональная тренировка",swap:"Тренировки поменяли местами",replaceMember:"Состав тренировки изменён"})[e.operation]||"Изменение расписания";
}
function historyEventTime(e){
  return new Date(e.at).toLocaleString("ru-RU",{timeZone:e.timezone,day:"2-digit",month:"2-digit",year:"numeric",hour:"2-digit",minute:"2-digit"})+" · "+e.timezone;
}
function publicationHistoryCurrent(p){
  return publicationHistory===p&&account?.id===p.uid&&currentGroup?.id===p.gid&&activeView==="calendar"&&!offlineSnapshot;
}
async function publicationHistoryFetch(p,query){
  try{
    const result=await api("/groups/"+encodeURIComponent(p.gid)+"/schedule/history?week="+encodeURIComponent(p.week)+query);
    return publicationHistoryCurrent(p)?result:null;
  }catch(e){if(publicationHistory===p)closePublicationHistory();throw e;}
}
async function publicationHistoryPage(p,before=null){
  const result=await publicationHistoryFetch(p,before?"&before="+before:"");if(!result)return;
  p.before=before;
  const body=el("publication-history-body");body.replaceChildren(label("p",displayDate(p.week,{day:"numeric",month:"short"})+" — "+displayDate(shiftDay(p.week,6),{day:"numeric",month:"short",year:"numeric"}),"hint"));
  if(!result.items.length)body.append(label("p","Нет событий истории за эту неделю."));
  for(const item of result.items){
    const row=label("div","","history-entry");
    row.append(label("strong",historyEventText(item)),label("small",historyEventTime(item)));
    row.append(navigationRow("Посмотреть расписание",()=>publicationHistoryDetail(p,item.revision)));body.append(row);
  }
  if(result.next)body.append(actionButton("Более ранние события",()=>publicationHistoryPage(p,result.next),"secondary"));
  if(before)body.append(actionButton("К последним событиям",()=>publicationHistoryPage(p),"secondary"));
}
async function publicationHistoryDetail(p,revision){
  const result=await publicationHistoryFetch(p,"&revision="+revision);if(!result)return;
  const body=el("publication-history-body");body.replaceChildren(actionButton("К истории",()=>publicationHistoryPage(p,p.before),"secondary"),
    label("strong",historyEventText(result.event)),label("small",historyEventTime(result.event)),
    label("p",result.event.operation==="withdrawn"?"Расписание до возврата в черновик.":"Расписание на момент изменения.","hint"));
  const rows=[...result.sessions,...result.cancelledSessions].sort((a,b)=>(a.date+a.start).localeCompare(b.date+b.start));
  if(!rows.length)body.append(label("p","Нет назначенных тренировок."));
  for(const s of rows){
    const card=label("div","","history-entry");
    card.append(label("strong",displayDate(s.date,{weekday:"short",day:"numeric",month:"short"})+" · "+s.start+"–"+s.end),label("span",draftKind(s.trainingType)+(s.cancelled?" · Отменено":"")));
    const names=p.trainer?s.members:s.partners;
    if(names?.length)card.append(label("small",(p.trainer?"":"Вместе с: ")+names.join(", ")));
    if(s.previous)card.append(label("small","Перенесено: "+numericDate(s.previous.date)+" · "+s.previous.start));
    if(s.id===result.affectedSessionId)card.append(label("small","Изменённая тренировка"));
    body.append(card);
  }
}
async function openPublicationHistory(week=calendarData?.week){
  closeMonth();
  if(offlineSnapshot||!account||!currentGroup||!calendarData||activeView!=="calendar")return;
  closePublicationHistory();
  const p={gid:currentGroup.id,uid:account.id,week,trainer:calendarData.role==="trainer",before:null};
  el("publication-history-title").textContent=p.trainer?"Изменения за неделю":"История расписания";
  publicationHistory=p;openOverlay(el("publication-history-dialog"));await publicationHistoryPage(p);
}
el("calendar-history-open").addEventListener("click",()=>run(()=>openPublicationHistory(monthState?mondayOf(monthState.date):calendarData.week),el("calendar-history-open")));
el("publication-history-close").addEventListener("click",()=>{if(!busy)closePublicationHistory();});
el("publication-history-dialog").addEventListener("cancel",e=>{e.preventDefault();if(!busy)closePublicationHistory();});

function draftKind(kind){return kind==="window"?"Личная тренировка тренера":kind==="personal"?"Персональная":"Обычная";}
function bookingCard(cal,visit){
  const current=visit.current,previous=visit.previous;
  const action=current?"Перенести":previous?"Вернуть":"Записать";
  const subtitle=current?"Уже есть запись на "+current:previous?"Отменено · "+previous:"Без записи";
  const choices=visit.choices;
  const card=label("button","","waiting-card");
  if(previous&&!current)card.dataset.cancelled="true";
  card.type="button";card.disabled=Boolean(offlineSnapshot)||!choices.length;
  card.append(label("strong",visit.name),label("span",subtitle));
  if(!card.disabled)card.append(label("b",action));
  else if(!choices.length&&visit.date>=cal.today)card.append(label("small",visit.reason||"Нет свободного времени","hint"));
  card.addEventListener("click",()=>{
    if(busy||offlineSnapshot||draftEditor||attendanceEditor||calendarData!==cal||!choices.length)return;
    draftEditor={cal,date:visit.date,published:true};
    const body=el("draft-dialog-body"),list=label("div","","booking-times");
    el("draft-dialog-title").textContent=visit.name;
    el("draft-dialog-note").textContent="";
    body.replaceChildren(label("p",displayDate(visit.date,{day:"numeric",month:"long"})+" · "+subtitle));
    if(previous&&!choices.some(c=>c.start===previous))body.append(label("p","Время "+previous+" недоступно. Выбери другое.","hint"));
    let selected=choices[0].start;
    const save=label("button",action+" на "+selected,"primary");save.type="button";
    for(const choice of choices){
      const time=choice.start,hint=choice.join?" · в группу":time===previous?" · прежнее время":visit.times.includes(time)?" · из заявки":"";
      const b=label("button",time+hint,selected===time?"primary":"secondary");
      b.type="button";b.setAttribute("aria-pressed",String(time===selected));
      b.addEventListener("click",()=>{
        if(busy)return;
        selected=time;save.textContent=action+" на "+time;
        for(const t of list.children){t.className=t===b?"primary":"secondary";t.setAttribute("aria-pressed",String(t===b));}
      });
      list.append(b);
    }
    save.addEventListener("click",()=>{
      const op=current?{operation:"move",sessionId:visit.currentId,manualTime:true}:{operation:"book",cancelledId:visit.cancelledId};
      submitDraftEditor({...op,memberId:visit.id,date:visit.date,start:selected});
    });
    body.append(list,save);openOverlay(el("draft-dialog"));
  });
  return card;
}
function waitingCard(cal,day,visit,published){
  const past=day.date<cal.today;
  const choices=cal.waitingRevision===cal.draft.revision?
    day.waiting?.find(row=>row.id===visit.id)?.choices||[]:[];
  const reason=past?"День прошёл. Записать задним числом нельзя.":
    !choices.length?"Обнови дневник, чтобы проверить время.":
    choices.every(o=>o.reason)?"Нет доступного времени из заявки.":"";
  const card=label("button","","waiting-card");
  card.type="button";card.disabled=Boolean(offlineSnapshot);
  card.append(label("strong",visit.name),label("span",visit.times.join(", ")),label("b",offlineSnapshot?"Офлайн":reason?"Подробнее":"Назначить"));
  card.addEventListener("click",()=>{
    if(busy||offlineSnapshot||draftEditor||attendanceEditor||calendarData!==cal)return;
    draftEditor={cal,date:day.date,published};
    const body=el("draft-dialog-body");
    el("draft-dialog-title").textContent=visit.name;
    el("draft-dialog-note").textContent="";
    body.replaceChildren(label("p",displayDate(day.date,{weekday:"long",day:"numeric",month:"long"}),"hint"),label("p",reason||"Выбери время из заявки"));
    function button(text,action){
      const b=label("button",text,"secondary");b.type="button";body.append(b);
      b.addEventListener("click",()=>{if(!busy&&!b.disabled)action();});
      return b;
    }
    if(!past&&!published){
      let selected=null;
      const buttons=[];
      for(const o of choices){
        if(o.reason){body.append(label("p",o.start+" · "+o.reason,"hint"));continue;}
        const session=cal.draft.sessions[o.index];
        const description=session?session.members.map(m=>m.name).join(", "):o.trainingType==="personal"?"Персональная":"Свободно";
        const b=button(o.start+" · "+description,()=>{
          selected=o;
          buttons.forEach(t=>{t.setAttribute("aria-pressed",String(t===b));t.className=t===b?"primary":"secondary";});
          save.disabled=false;save.textContent="Записать на "+o.start;
        });
        buttons.push(b);
      }
      const save=button("Записать",()=>{
        if(!selected)return;
        const {index,start,trainingType}=selected;
        const session=cal.draft.sessions[index];
        const members=session?session.members.map(m=>m.id):[];
        submitDraftEditor({operation:session?"replace":"add",index,date:day.date,start,trainingType,members:[...members,visit.id]});
      });
      save.className="primary";save.disabled=true;save.hidden=Boolean(reason);
    }
    openOverlay(el("draft-dialog"));
  });
  return card;
}
function memberTimes(cal,index,id){
  const sessions=cal.publishedSessions||cal.draft.sessions,source=sessions[index];
  if(!source?.members.some(m=>m.id===id)||source.trainingType==="window")return [];
  const slots=cal.days.find(d=>d.date===source.date)?.slots||[];
  const targets=new Map([...slots,...sessions.filter(s=>s.date===source.date)].map(t=>[t.start,t]));
  return [...targets.values()].filter(t=>t.start!==source.start&&
    sessions.every(s=>s.date!==source.date||s.end<=t.start||s.start>=t.end||
      (s===source&&s.members.length===1)||(s.start===t.start&&s.end===t.end&&source.trainingType==="regular"&&s.trainingType==="regular"&&s.members.length<cal.draft.capacity))
  ).map(t=>t.start);
}
let movingMember=null;
function endMemberMove(){
  movingMember=null;
  el("member-times").hidden=true;el("member-times").replaceChildren();
  el("member-ghost").hidden=true;el("member-ghost").textContent="";
  document.querySelectorAll("[data-drop-time]").forEach(b=>b.classList.toggle("drop-hover",false));
}
const minuteOf=t=>Number(t?.slice(0,2)||0)*60+Number(t?.slice(-2)||0);
const spanOf=s=>minuteOf(s.end)-minuteOf(s.start);
function workTicks(start,end,spacing){
  if(end<=start)return [];
  const ticks=[start];
  for(let t=(Math.floor(start/60)+1)*60;t<end;t+=60)
    if(t-start>=spacing&&end-t>=spacing)ticks.push(t);
  return [...ticks,end];
}
function paymentMark(cal,s,id){
  if(cal.role!=="trainer"||cal.publication?.state!=="published")return null;
  const marks=cal.attendance?.[s.id];
  if(s.trainingType==="personal"){
    const paid=marks?.personalPaid?.[id];
    if(paid===true)return ["paid","Оплачено"];
    return paid===false||(!marks&&cal.diaryCredits)?["unpaid","Не оплачено"]:null;
  }
  if(s.trainingType!=="regular")return null;
  if(marks?.charges?.[id])return ["paid","Занятие списано"];
  const credit=cal.diaryCredits?.[s.id]?.[id];
  if(typeof credit!=="boolean")return null;
  return credit?["credit","Есть предоплата на эту дату. Занятие ещё не списано."]:["unpaid","Не оплачено"];
}
function paymentDot(mark){
  const dot=label("i","","payment-dot payment-"+mark[0]);
  dot.setAttribute("role","img");dot.setAttribute("aria-label",mark[1]);return dot;
}
function diaryOutcomes(cal,s){
  if(cal.role!=="trainer"||cal.publication?.state!=="published")return [];
  const marks=cal.attendance?.[s.id];
  if(!marks)return [];
  const rows=s.members.map(({id,name})=>{
    const status=marks.statuses?.[id];
    const visit=status==="present"?"Пришёл":status==="absent"?"Пропуск":"";
    const paid=marks.personalPaid?.[id];
    const billing=s.trainingType==="personal"?
      (typeof paid==="boolean"?(paid?"Оплачено":"Не оплачено"):""):
      (visit?(marks.charges?.[id]?"Списано":"Без списания"):"");
    return {name,text:[visit,billing].filter(Boolean).join(" · ")};
  });
  return rows.some(r=>r.text)?rows:[];
}
function makeScale(list,cal,day,lessons=[]){
  const grid=label("div","","day-scale");
  const start=minuteOf(day.start),end=minuteOf(day.end),span=end-start;
  if(span>0)list.append(grid);
  const step=cal.step||30,shortest=lessons.length?Math.min(...lessons.map(spanOf)):cal.duration||60;
  const markedScale=lessons.reduce((scale,s)=>{
    const count=diaryOutcomes(cal,s).length;
    return count?Math.max(scale,(31+count*19)/Math.max(spanOf(s),1)):scale;
  },0);
  const scale=Math.max(markedScale,(parseFloat(getComputedStyle(document.documentElement).getPropertyValue("--td-diary-hour"))||60)/60,
    28/step,46/Math.max(15,shortest),((window.innerHeight||0)-260)/Math.max(span,1));
  const axis=label("div","","day-axis"),outside=[];
  axis.style.height=span*scale+24+"px";
  for(const t of workTicks(start,end,Math.ceil(19/scale))){
    const tick=label("span",String(Math.floor(t/60)).padStart(2,"0")+":"+String(t%60).padStart(2,"0"));
    tick.style.top=12+(t-start)*scale+"px";axis.append(tick);
  }
  const work=label("i","","work-hours");work.style.top="12px";
  work.style.height=span*scale+"px";axis.append(work);
  const now=label("div","","now-marker");
  function tick(){
    const t=new Intl.DateTimeFormat("ru-RU",{timeZone:cal.timezone,hour:"2-digit",minute:"2-digit",hourCycle:"h23"}).format(new Date());
    const minute=minuteOf(t);
    now.hidden=minute<start||minute>end;
    now.textContent=t;now.style.top=12+(minute-start)*scale+"px";
  }
  const today=day.date===cal.today;
  if(today){axis.append(now);tick();}
  grid.addEventListener("touchmove",e=>{if(movingMember&&e.cancelable)e.preventDefault();},{passive:false});
  let swipe;
  grid.addEventListener("touchstart",e=>{swipe=e.touches.length===1?e.touches[0]:null;},{passive:true});
  grid.addEventListener("touchend",e=>{
    if(!swipe||busy||draftEditor||movingMember||calendarData!==cal)return;
    const dx=e.changedTouches[0].clientX-swipe.clientX,dy=e.changedTouches[0].clientY-swipe.clientY;
    if(Math.abs(dx)<60||Math.abs(dx)<Math.abs(dy)*1.6)return;
    const date=shiftDay(day.date,dx<0?1:-1),i=cal.days.findIndex(d=>d.date===date);
    if(i>=0)selectDay(i);else if(!offlineSnapshot)run(()=>loadCalendar(mondayOf(date),date));
  });
  return {
    add(row,s,kind,short=false){
      row.classList.add("scale-entry","event-"+kind);
      if(span<=0||minuteOf(s.start)<start||minuteOf(s.end)>end){
        if(!short&&kind!=="break")outside.push(row);
        return;
      }
      row.style.top=12+(minuteOf(s.start)-start)*scale+"px";
      row.style.height=Math.max(16,(short?Math.min(step,spanOf(s)):spanOf(s))*scale-2)+"px";
      grid.append(row);
    },
    finish(){
      grid.append(axis);
      if(outside.length)list.append(label("small","Занятия вне текущего графика","hint"),...outside);
      if(today&&list.dataset.lastDay!==day.date)window.requestAnimationFrame?.(()=>{
        if(!grid.isConnected||now.hidden||activeView!=="calendar")return;
        const y=now.getBoundingClientRect().top;
        const limit=el("app-dock").getBoundingClientRect().top-50;
        if(y>limit)el("content-scroll").scrollTop+=y-limit+90;
      });
      list.dataset.lastDay=day.date;
      if(today&&typeof window.setTimeout==="function"){
        const update=()=>{if(grid.isConnected){tick();window.setTimeout(update,60000);}};
        window.setTimeout(update,60000-new Date().getSeconds()*1000);
      }
    }
  };
}
function dropLesson(cal,index,start){
  const published=cal.publication?.state==="published",sessions=published?cal.publishedSessions:cal.draft.sessions;
  const src=sessions[index],date=src.date;
  const targetIndex=sessions.findIndex(s=>s.date===date&&s.start===start),dst=sessions[targetIndex];
  if(src===dst||!start)return;
  const body=el("draft-dialog-body");
  body.replaceChildren(label("p",src.members.map(m=>m.name).join(" - ")||"Моя тренировка"),label("p",src.start+" → "+start));
  if(dst)body.append(label("p",dst.members.map(m=>m.name).join(" - ")));
  draftEditor={cal,index,date,published};
  el("draft-dialog-title").textContent=dst?"Две тренировки":"Перенос тренировки";
  el("draft-dialog-note").textContent="";
  let choices=0;
  function action(title,payload){
    choices++;
    const b=label("button",title,choices===1?"primary":"secondary");
    b.addEventListener("click",()=>submitDraftEditor({...payload,manualTime:true}));body.append(b);
  }
  const join=dst&&src.trainingType==="regular"&&dst.trainingType==="regular"&&spanOf(dst)===spanOf(src)&&
    src.members.length+dst.members.length<=cal.draft.capacity&&
    !src.members.some(m=>dst.members.some(t=>t.id===m.id));
  if(!dst||join)action(join?"Объединить в "+start:"Подтвердить перенос",
    published?{operation:"move",sessionId:src.id,date,start}:
    dst?{operation:"merge",index,targetIndex}:{operation:"replace",index,date,start,trainingType:src.trainingType,members:src.members.map(m=>m.id)});
  if(dst&&src.trainingType!=="window"&&dst.trainingType!=="window"&&spanOf(dst)===spanOf(src))
    action("Поменять местами",published?{operation:"swap",sessionId:src.id,targetId:dst.id}:{operation:"swap",index,targetIndex});
  if(!choices)body.append(label("p","Выбери другое время. Эти занятия нельзя объединить или поменять местами."));
  openOverlay(el("draft-dialog"));
}
function diaryTop(){
  const brand=document.querySelector(".frosted-header").getBoundingClientRect().bottom;
  return Math.max(brand,document.querySelector(".diary-head").getBoundingClientRect().bottom);
}
if(typeof ResizeObserver!=="undefined"){
  const header=document.querySelector(".frosted-header");
  new ResizeObserver(()=>{
    el("calendar").style.setProperty("--brand-height",header.offsetHeight+"px");
  }).observe(header);
}
function bindScheduleCard(row,cal,index,date){
  let timer,down,suppress=false;
  const stop=()=>{clearTimeout(timer);down=null;};
  const valid=()=>row.isConnected!==false&&calendarData===cal&&selectedDate===date&&!busy&&!offlineSnapshot&&!draftEditor;
  function highlight(drag){
    const target=drag.targets.find(node=>{
      const rect=node.getBoundingClientRect();
      return drag.y>=rect.top&&drag.y>=diaryTop()&&drag.y<rect.bottom+2;
    });
    if(target===drag.target)return;
    drag.target?.classList.toggle("drop-hover",false);
    drag.target=target;
    drag.start=target?.dataset.dropTime;
    target?.classList.toggle("drop-hover",true);
    el("member-ghost").textContent=drag.start?"Перенос · "+drag.start:"Выбери время";
  }
  function follow(drag,frame){
    if(movingMember!==drag)return;
    if(!valid()){endMemberMove();return;}
    const scroller=el("content-scroll");
    const top=diaryTop()+56;
    const bottom=el("app-dock").getBoundingClientRect().top-56;
    const dy=drag.y<top?drag.y-top:drag.y>bottom?drag.y-bottom:0;
    const elapsed=Math.min(50,frame-(drag.last||frame));
    drag.last=frame;
    if(dy){
      scroller.scrollTop+=Math.max(-56,Math.min(56,dy))*elapsed*.009;
      highlight(drag);
    }
    window.requestAnimationFrame(t=>follow(drag,t));
  }
  row.addEventListener("pointerdown",e=>{
    stop();suppress=false;
    if(row.disabled||!valid()||e.button!==0||e.isPrimary===false)return;
    down={x:e.clientX,y:e.clientY,id:e.pointerId};
    timer=setTimeout(()=>{
      if(!down||!valid())return;
      suppress=true;hapticTick();
      row.setPointerCapture?.(down.id);
      const drag={pill:row,y:down.y,targets:[...document.querySelectorAll("#day-calendar [data-drop-time]")].filter(n=>n!==row)};
      movingMember=drag;
      const ghost=el("member-ghost");
      ghost.textContent="Выбери время";ghost.hidden=false;
      ghost.style.left="12px";ghost.style.top=Math.max(0,down.y-58)+"px";
      window.requestAnimationFrame?.(t=>follow(drag,t));
    },420);
  });
  row.addEventListener("pointermove",e=>{
    if(!down||e.pointerId!==down.id)return;
    if(movingMember?.pill!==row){if(Math.hypot(e.clientX-down.x,e.clientY-down.y)>10)stop();return;}
    movingMember.y=e.clientY;
    movingMember.moved=true;
    highlight(movingMember);
    el("member-ghost").style.top=Math.max(0,e.clientY-58)+"px";
  });
  row.addEventListener("pointerup",e=>{
    if(!down||down.id!==e.pointerId)return;
    stop();if(movingMember?.pill!==row)return;
    const {start,moved}=movingMember;endMemberMove();
    if(!valid())return;
    if(start)dropLesson(cal,index,start);
    else if(!moved)openDraftEditor(cal,index,date,true);
  });
  for(const name of ["pointercancel","lostpointercapture"])row.addEventListener(name,()=>{
    stop();if(movingMember?.pill===row)endMemberMove();
  });
  row.addEventListener("contextmenu",e=>e.preventDefault());
  row.addEventListener("click",e=>{
    if(suppress){e.stopImmediatePropagation();suppress=false;return;}
    if(!row.disabled)openSlot(cal,index);
  });
}
function requestCount(day){
  const ids=new Set();
  for(const slot of day.slots||[])for(const person of slot.requests||[])if(person.id)ids.add(person.id);
  for(const person of day.unavailableRequests||[])if(person.id)ids.add(person.id);
  return ids.size;
}
function diaryTotal(data,day){
  if(data.role!=="trainer")return {label:"Мои тренировки",count:day.sessions?.length||0};
  if(!data.draft)return {label:"Заявок",count:requestCount(day)};
  const published=data.publication?.state==="published";
  const sessions=published?(data.publishedSessions||data.draft.sessions):data.draft.sessions;
  const ids=new Set();
  for(const session of sessions||[])if(session.date===day.date)
    for(const member of session.members||[])if(member.id)ids.add(member.id);
  return {label:published?"Записано":"В плане",count:ids.size};
}
function diaryDot(data,day,count=diaryTotal(data,day).count){
  const fallback=count?"day-dot":"";
  if(data.role!=="trainer")return fallback;
  if(data.publication?.state!=="published"){
    if(data.review?.saved?.includes(day.date))return "day-dot saved";
    return data.review?.required?.includes(day.date)?"day-dot":fallback;
  }
  // Future sessions have no attendance projection yet. Check each booking separately.
  for(const session of data.publishedSessions??data.draft?.sessions??[]){
    if(session.date!==day.date||!["regular","personal"].includes(session.trainingType))continue;
    const marks=data.attendance?.[session.id];
    for(const {id} of session.members||[]){
      if(!id||(marks?.editableMembers&&!marks.editableMembers.includes(id)))continue;
      if(!["present","absent"].includes(marks?.statuses?.[id]))return "day-dot outstanding";
    }
  }
  return "";
}
function breakRow(interval,editable){
  const row=label("button",interval.start+" — "+interval.end+" · Перерыв"+(editable?"  ›":""),"calendar-break");
  row.type="button";row.disabled=!editable||Boolean(offlineSnapshot);
  row.addEventListener("click",()=>{if(!busy&&!row.disabled)openException();});
  return row;
}
function renderDraftDay(list,cal,day){
  const draft=cal.draft,published=cal.publication?.state==="published";
  list.append(label("strong",published?"Расписание утверждено":"Черновик недели","draft-heading"),label("small","Распределено "+draft.assigned+" из "+draft.requested));
  const rows=(published?(cal.publishedSessions||draft.sessions):draft.sessions).map((session,index)=>({session,index})).filter(x=>x.session.date===day.date);
  if(day.working&&day.date>=cal.today){
    const free=(day.slots||[]).filter(slot=>!rows.some(({session:s})=>slot.start<s.end&&s.start<slot.end));
    rows.push(...free.map(session=>({session,index:-1})));
    rows.sort((a,b)=>a.session.start.localeCompare(b.session.start));
  }
  for(const session of day.breaks||[])rows.push({session,index:-2});
  rows.sort((a,b)=>a.session.start.localeCompare(b.session.start));
  if(!day.working&&!rows.length&&el("off-row").hidden)list.append(label("p","Выходной","calendar-empty"));
  const grid=day.working||rows.length?makeScale(list,cal,day,rows.filter(r=>r.index>=0).map(r=>r.session)):null;
  for(const {session:s,index} of rows){
    if(index===-2){grid.add(breakRow(s,cal.requestState!=="open"),s,"break");continue;}
    if(index<0){
      const free=label("button","","free-start");
      free.dataset.dropTime=s.start;free.disabled=Boolean(offlineSnapshot);
      free.setAttribute("aria-label","Свободно · "+s.start);
      let timer,long=false;
      free.addEventListener("pointerdown",()=>{long=false;timer=setTimeout(()=>{
        if(free.isConnected&&selectedDate===day.date){long=true;hapticTick();openSlot(cal,-1,s,null,true);}
      },450);});
      for(const name of ["pointerup","pointercancel","pointerleave"])free.addEventListener(name,()=>clearTimeout(timer));
      free.addEventListener("click",()=>{if(!long)openSlot(cal,-1,s);long=false;});
      grid.add(free,s,"free",true);continue;
    }
    const marks=published?cal.attendance?.[s.id]:null;
    const done=s.members.some(m=>marks?.statuses?.[m.id]==="present")&&s.members.every(m=>["present","absent"].includes(marks?.statuses?.[m.id]));
    const row=label("div","","scale-lesson");
    const movable=!offlineSnapshot&&(!published||s.id&&s.a>Date.now()/60000);
    if(movable)row.dataset.dropTime=s.start;
    row.disabled=Boolean(offlineSnapshot);
    row.setAttribute("role","button");row.tabIndex=row.disabled?-1:0;
    row.addEventListener("keydown",e=>{if(e.target===row&&(e.key==="Enter"||e.key===" ")){e.preventDefault();row.click();}});
    const outcomes=diaryOutcomes(cal,s);
    const info=outcomes.length?label("div","","scale-outcomes"):label("div",s.members.map(m=>m.name).join(" - "),"scale-people");
    const dots=s.members.map(m=>paymentMark(cal,s,m.id));
    if(!outcomes.length&&dots.some(Boolean)){
      info.className="scale-names";info.textContent="";
      s.members.forEach((m,i)=>{
        if(i)info.append(document.createTextNode(" - "));
        const part=label("span","","scale-name");
        if(dots[i])part.append(paymentDot(dots[i]));
        part.append(label("strong",m.name));info.append(part);
      });
    }
    for(const [i,{name,text}] of outcomes.entries()){
      const line=label("div","","scale-outcome");
      if(dots[i])line.append(paymentDot(dots[i]));
      line.append(label("strong",name),label("span",text||"Не отмечено",text.startsWith("Пропуск")?"absence-status":""));
      info.append(line);
    }
    row.append(info,label("small",s.start+" – "+s.end+(s.trainingType==="personal"?" · Персональная":s.trainingType==="window"?" · Моя тренировка":""),s.members.length?"lesson-time":""));
    if(movable)bindScheduleCard(row,cal,index,day.date);
    else row.addEventListener("click",()=>openSlot(cal,index));
    grid.add(row,s,done?"done":s.trainingType);
  }
  grid?.finish();
  if(published&&cal.bookingRevision===cal.publication.revision){
    for(const v of day.bookings||[])list.append(bookingCard(cal,v));
  }
  const missing=published?[]:draft.unassigned.filter(v=>v.date===day.date);
  if(missing.length){
    list.append(label("strong",published||day.date<cal.today?"Без записи":"Ожидают назначения"));
    for(const v of missing)list.append(waitingCard(cal,day,v,published));
  }
  if(draft.missingWindows.includes(day.date))list.append(label("p","Личное окно не распределено.","draft-warning"));
  if(published)return;
  const approve=label("button","Утвердить неделю","primary");approve.type="button";approve.disabled=Boolean(offlineSnapshot);approve.dataset.onlineOnly="true";
  approve.addEventListener("click",()=>{if(!busy)confirmWeek(cal,false);});
  if(!cal.review||cal.review.ready&&cal.review.revision===draft.revision)list.append(approve);
  else list.append(label("p","Сохрани дни с красными точками.","hint"));

}
let pendingWeek=null;
function confirmWeek(cal,withdraw){
  const dialog=el("week-confirm");
  if(dialog.open||offlineSnapshot||cal!==calendarData||!currentGroup)return;
  pendingWeek={cal,withdraw,gid:currentGroup.id};
  const draft=cal.draft,missing=draft.unassigned.length,windows=draft.missingWindows.length;
  const empty=!draft.sessions.some(s=>s.members.length);
  el("week-confirm-title").textContent=withdraw?"Скрыть неделю у клиентов?":"Утвердить неделю?";
  el("week-confirm-dates").textContent=el("week-label").textContent;
  el("week-confirm-message").textContent=withdraw?
    "Клиенты перестанут видеть тренировки этой недели до повторного утверждения. Все назначения сохранятся в дневнике.":
    empty?"На этой неделе ни одному клиенту не назначена тренировка.":"Клиенты увидят свои тренировки на эту неделю. Занятия не спишутся.";
  const warning=el("week-confirm-warning");
  warning.textContent=withdraw?"":[missing?"Посещения без времени: "+missing+" из "+draft.requested+".":"",
    windows?"Не назначено личных тренировок тренера: "+windows+".":""].filter(Boolean).join(" ");
  warning.hidden=!warning.textContent;
  el("week-confirm-save").textContent=withdraw?"Вернуть в черновик":empty?"Утвердить без тренировок":"Утвердить неделю";
  openOverlay(dialog);
}
el("week-confirm").addEventListener("close",()=>{pendingWeek=null;});
el("week-confirm-cancel").addEventListener("click",()=>{pendingWeek=null;el("week-confirm").close();});
el("week-confirm-save").addEventListener("click",()=>{
  if(busy||!pendingWeek||!el("week-confirm").open)return;
  const {cal,withdraw,gid}=pendingWeek;
  pendingWeek=null;el("week-confirm").close();
  if(offlineSnapshot||gid!==currentGroup?.id||cal!==calendarData){message("Расписание изменилось. Проверь неделю ещё раз.",true);return;}
  run(()=>changePublication(cal,withdraw));
});
async function changePublication(cal,withdraw){
  if(offlineSnapshot)throw Error("Нет соединения.");
  const id=currentGroup.id,epoch=offlineStore?.epoch(),uid=account?.id;
  const body={week:cal.week,publicationRevision:cal.publication?.revision||0};
  if(!withdraw){body.reviewDays=true;body.revision=cal.draft.revision;body.acceptIncomplete=Boolean(cal.draft.unassigned.length||cal.draft.missingWindows.length);}
  const result=await api("/groups/"+id+"/schedule/"+(withdraw?"withdraw":"publish"),body);
  if(currentGroup?.id!==id||account?.id!==uid)return;
  calendarData={...calendarData,publication:result.publication,publishedSessions:result.publishedSessions,cancelledSessions:result.cancelledSessions||[]};
  await offlineStore?.put(id,"calendar",calendarData,epoch,uid);
  renderCalendar(false);
  try{await loadCalendar(cal.week,selectedDate);}catch(error){
    if(error.status===401||error.status===403||error.status===404)throw error;
    message("Изменение сохранено. Не удалось обновить календарь.",true);
    if(isNetworkError(error))await enterOffline();
  }
}
function closeDraftEditor(){
  if(draftEditor&&el("payment-picker").open)el("payment-picker").close();
  if(attendanceEditor?.remaining&&activeView==="calendar")window.setTimeout?.(()=>void autoSync(),0);
  draftEditor=null;attendanceEditor=null;
  if(el("draft-dialog").open)el("draft-dialog").close();
}
async function saveDraftEdit(cal,fields){
  if(offlineSnapshot)throw Error("Нет соединения.");
  const id=currentGroup.id;
  const result=await api("/groups/"+id+"/schedule/edit",{week:cal.week,revision:cal.draft.revision,...fields});
  if(currentGroup?.id!==id)return;
  // Acknowledge the saved revision before refreshing; never treat failed refresh as a failed mutation.
  calendarData={...calendarData,draft:result.draft};closeDraftEditor();
  if(fields.date&&calendarData.days.some(d=>d.date===fields.date))selectedDate=fields.date;
  renderCalendar(false);
  try{await loadCalendar(cal.week,fields.date||selectedDate);}catch(error){
    if(error.status===401||error.status===403||error.status===404)throw error;
    message("Черновик сохранён. Не удалось обновить календарь.",true);
    if(isNetworkError(error))await enterOffline();
  }
}
function attendanceText(value){return value==="present"?"Посетил":value==="absent"?"Не пришёл":"Не отмечено";}
function openAttendance(cal,session,focus=null){
  if(offlineSnapshot||busy||draftEditor||attendanceEditor||calendarData!==cal)return;
  const marks=cal.attendance?.[session.id];
  if(!marks?.editableMembers?.length)return;
  attendanceEditor={cal,session,marks,focus,groupId:currentGroup.id,uid:account.id,statuses:Object.fromEntries(marks.editableMembers.filter(id=>!focus||focus===id).map(id=>[id,marks.statuses[id]||"unmarked"])),charges:Object.fromEntries(marks.editableMembers.filter(id=>!focus||focus===id).map(id=>[id,Boolean(marks.charges?.[id])]))};
  el("draft-dialog-title").textContent="Посещаемость";
  el("draft-dialog-note").textContent="";
  renderAttendance();openOverlay(el("draft-dialog"));
}
function renderAttendance(){
  const e=attendanceEditor;if(!e)return;
  const body=el("draft-dialog-body");body.replaceChildren();
  body.append(label("p",e.session.start+" — "+e.session.end+" · "+displayDate(e.session.date,{day:"numeric",month:"long"}),"hint"));
  if(e.remaining){
    const person=e.session.members.find(m=>e.remaining.includes(m.id));
    const paid=e.paid===person.id;
    el("draft-dialog-title").textContent=person.name;
    body.append(label("strong",paid?"Оплата записана. Занятие ещё не списано.":"На дату тренировки нет оплаченных занятий."),
      label("p",attendanceText(e.statuses[person.id])));
    if(e.saved)body.append(label("small","Другие отметки сохранены.","hint"));
    if(e.remaining.length>1)body.append(label("small","Клиентов без доступных занятий: "+e.remaining.length,"hint"));
    const action=(text,handler,kind)=>{
      const b=label("button",text,kind);b.type="button";b.disabled=busy;
      b.addEventListener("click",()=>{if(!busy)handler();});body.append(b);
    };
    if(paid)action("Списать занятие",()=>submitAttendance(person.id,true),"primary");
    else action("Зарегистрировать оплату",()=>run(()=>openPayments(person,"pay",e)),"primary");
    action("Отметить без списания",()=>submitAttendance(person.id,false),"secondary");
    el("draft-dialog").scrollTop=0;
    return;
  }
  for(const person of e.session.members){
    if(e.focus&&e.focus!==person.id)continue;
    body.append(label("strong",person.name));
    if(!e.marks.editableMembers.includes(person.id)){
      body.append(label("small",attendanceText(e.marks.statuses[person.id])+" · участник больше не в группе","hint"));continue;
    }
    const id=person.id,regular=e.session.trainingType==="regular";
    const choices=regular?[["Пришёл · списать занятие","present",true],["Не пришёл · списать занятие","absent",true],
      ["Не пришёл · без списания","absent",false],["Пришёл · без списания","present",false]]:
      [["Пришёл","present",false],["Не пришёл","absent",false]];
    if(e.marks.statuses[id]||e.statuses[id]!=="unmarked")choices.push(["Убрать отметку","unmarked",false]);
    for(const [text,value,debit] of choices){
      const active=e.statuses[id]===value&&e.charges[id]===debit;
      const b=label("button",(active?"✓ ":"")+text,active?"primary":"secondary");
      b.type="button";b.disabled=busy;b.setAttribute("aria-pressed",String(active));
      b.addEventListener("click",()=>{if(!busy){e.statuses[id]=value;e.charges[id]=debit;renderAttendance();}});
      body.append(b);
    }
    if(e.marks.charges?.[id]&&!e.charges[id])body.append(label("small","После сохранения занятие вернётся на баланс.","hint"));
  }
  body.append(label("small",e.session.trainingType==="regular"?"Можно списать занятие сейчас или вернуться к нему позже. Оплата регистрируется отдельно в дневнике.":"Персональная оплата ведётся отдельно. Абонемент не расходуется.","hint"));
  const save=label("button","Сохранить","primary");save.type="button";save.disabled=busy;
  save.addEventListener("click",()=>submitAttendance());body.append(save);
}
async function submitAttendance(id=null,debit=false){
  const e=attendanceEditor;
  if(!e||busy||offlineSnapshot||e.groupId!==currentGroup?.id||e.uid!==account?.id)return;
  busy=true;renderAttendance();el("draft-dialog-note").textContent="";
  try{
    const statuses=id?{[id]:e.statuses[id]}:e.statuses;
    const charges=id?{[id]:debit}:e.charges;
    const result=await api("/groups/"+e.groupId+"/attendance",{week:e.cal.week,sessionId:e.session.id,
      publicationRevision:e.cal.publication.revision,revision:e.marks.revision,statuses,charges,saveFundedSeparately:true});
    if(attendanceEditor!==e)return;
    if(currentGroup?.id===e.groupId&&account?.id===e.uid&&calendarData?.week===e.cal.week){
      calendarData={...calendarData,attendance:{...calendarData.attendance,[e.session.id]:result.attendance}};
      const remaining=[...(e.remaining||[]).filter(key=>key!==id),...(result.unfunded||[])];
      if(remaining.length){
        e.saved=e.saved||result.attendance.revision>e.marks.revision;
        e.marks=result.attendance;e.remaining=remaining;e.paid=null;
        renderCalendar(false);
      }else{
        e.remaining=null;closeDraftEditor();renderCalendar(false);message("Посещаемость сохранена.");
        window.setTimeout?.(()=>void autoSync(),0);
      }
    }else closeDraftEditor();
  }catch(error){
    if([401,403,404].includes(error.status)){closeDraftEditor();account=null;groups=[];currentGroup=null;calendarData=null;show("login");}
    else if(isNetworkError(error)){closeDraftEditor();await enterOffline();message("Сохранение не подтверждено. Обнови календарь.",true);}
    else if(error.status===409){closeDraftEditor();message(error.message||"Отметки изменились. Открой тренировку снова.",true);window.setTimeout?.(()=>void autoSync(),0);}
    else el("draft-dialog-note").textContent=error.message||"Не удалось сохранить.";
  }finally{busy=false;if(attendanceEditor)renderAttendance();updateShell();}
}
function trainingFields(body,cal,date,start,change){
  const time=document.createElement("input");
  time.type="time";time.step="60";time.value=start;
  const day=profileChoice("Дата",Object.fromEntries(cal.days.map(d=>[d.date,numericDate(d.date)])),date,accept);
  function accept(){
    if(!busy&&!offlineSnapshot&&cal.days.some(d=>d.date===day.value)&&time.value)change(day.value,time.value);
    else {day.value=date;day.textContent=numericDate(date);time.value=start;}
  }
  for(const [text,input] of [["Дата",day],["Начало",time]]){
    const row=label("label",text,"training-field");row.append(input);body.append(row);
  }
  time.addEventListener("change",accept);
}
function openSlot(cal,index,free=null,person=null,quick=false){
  let length=cal.duration;
  if(offlineSnapshot||busy||calendarData!==cal||draftEditor||attendanceEditor)return;
  const published=cal.publication?.state==="published",sessions=published?cal.publishedSessions:cal.draft.sessions;
  const s=free||sessions[index],date=selectedDate;
  draftEditor={cal,index,date,published};
  const body=el("draft-dialog-body");
  function button(text,fn,cls="secondary"){
    const b=label("button",text,cls);b.type="button";b.addEventListener("click",()=>{if(!busy&&!b.disabled)fn();});body.append(b);return b;
  }
  function submit(operation,id,d=date,time=s.start){
    const fields={date:d,start:time,manualTime:operation==="move"};
    if(free&&length!==cal.duration)fields.lessonMinutes=length;
    if(published)Object.assign(fields,{operation,memberId:id,...(free?{}:{sessionId:s.id})});
    else Object.assign(fields,{operation:operation==="move"?"moveMember":operation==="cancel"?"removeMember":operation,index,members:[id],trainingType:operation==="addRegular"?"regular":"personal"});
    submitDraftEditor(fields);
  }
  function menu(member){
    body.replaceChildren(label("p",displayDate(date,{weekday:"short",day:"numeric",month:"long"})+" · "+s.start+" – "+s.end));
    el("draft-dialog-title").textContent=member?.name||(free?"Свободное время":"Тренировка");
    el("draft-dialog-note").textContent="";
    if(free){
      if(!published){
        const assigned=new Set(sessions.filter(t=>t.date===date&&!t.manualPersonal).flatMap(t=>t.members.filter(m=>!m.extraRegular).map(m=>m.id)));
        const clients=(s.requests||[]).filter(p=>p.trainingType==="regular"&&!assigned.has(p.id));
        const add=(trainingType,members)=>submitDraftEditor({operation:"add",date,start:s.start,trainingType,members});
        if(clients.length)button("Выбрать из заявок",()=>{
          const selected=new Set(),limit=cal.draft.capacity;
          body.replaceChildren(label("p",s.start+" – "+s.end+" · до "+limit));
          const choices=clients.map(p=>button(p.name,()=>{
            if(selected.has(p.id))selected.delete(p.id);else if(selected.size<limit)selected.add(p.id);
            paint();
          }));
          const save=button("Сохранить",()=>add("regular",[...selected]),"primary");
          function paint(){
            choices.forEach((b,i)=>{
              const active=selected.has(clients[i].id);
              b.disabled=!active&&selected.size>=limit;b.className="secondary choice-option";
              b.setAttribute("aria-pressed",String(active));
            });
            save.disabled=!selected.size;
          }
          paint();button("Назад",()=>menu(null));
        });
        if(cal.days.find(d=>d.date===date)?.windowSlots?.some(t=>t.start===s.start))
          button("Личное окно тренера",()=>add("window",[]));
      }
      button("Назначить обычную тренировку",()=>assignExtra(true),"primary");
      button("Назначить персональную тренировку",()=>assignExtra(false));
      if(quick){quick=false;assignExtra(true);return;}
      function assignExtra(regular){
        const durations=profileChoice("Длительность тренировки",Object.fromEntries([...new Set([30,45,60,90,120,cal.duration])].sort((a,b)=>a-b).map(n=>[String(n),n+" мин"])),String(length),key=>{length=Number(key);});
        body.replaceChildren(label("strong",s.start+" · "+(regular?"Обычная":"Персональная")),label("small","Длительность"),durations);
        const clients=cal.personalClients||[];
        if(!clients.length)body.append(label("p","В группе нет доступных клиентов."));
        else{
          const entries=[["","Выбрать клиента"],...clients.map(person=>{
            const other=sessions.filter(t=>t.date===date&&t.members.some(m=>m.id===person.id)).map(t=>t.start);
            return [person.id,person.name+(other.length?" · уже в "+other.join(", "):"")];
          })];
          const select=profileChoice("Выбрать клиента",entries,"",key=>{save.disabled=!key;});
          body.append(select,label("p",regular?"Обычная тренировка без заявки. Списать занятие можно после тренировки.":"Оплата отдельно.","hint"));
          const save=button("Сохранить",()=>submit(regular?"addRegular":"addPersonal",select.value),"primary");
          save.disabled=true;
        }
        button("Назад",()=>menu(null));
      }
    }else if(member){
      const mark=paymentMark(cal,s,member.id);
      if(mark){
        const status=label("div","","payment-caption");
        status.append(paymentDot(mark),label("span",mark[1]));body.append(status);
      }
      if(!published||s.a>Date.now()/60000){
        button("Перенести тренировку",()=>{
          body.replaceChildren();
          let day=date,start=s.start;
          trainingFields(body,cal,date,start,(d,t)=>{day=d;start=t;save.disabled=d===date&&t===s.start;});
          const save=button("Сохранить перенос",()=>submit("move",member.id,day,start),"primary");
          save.disabled=true;
          button("Назад",()=>menu(member));
        });
        button("Отменить тренировку",async()=>{if(await confirmNotice("Отменить занятие только для "+member.name+" без списания?"))submit("cancel",member.id);},"danger-button");
      }
      const action=s.trainingType==="regular"?"Посещение и списание":"Посещение";
      if(cal.attendance?.[s.id]?.editableMembers?.includes(member.id))button(action,()=>{closeDraftEditor();openAttendance(cal,s,member.id);},"primary");
      else body.append(label("p",!published?action+" — после утверждения недели и окончания занятия.":
        cal.attendance?.[s.id]?"Участник больше не в группе.":s.b<=Date.now()/60000?"Обнови дневник для отметки посещения.":
        action+" — "+displayDate(date,{day:"numeric",month:"long"})+" после "+s.end,"hint"));
      const personal=s.trainingType==="personal";
      if(!personal||cal.attendance?.[s.id]?.editableMembers?.includes(member.id)){
        button("Зарегистрировать оплату",()=>{
          closeDraftEditor();
          run(()=>openPayments(member,personal?"personal":"pay"));
        });
      }
      button("Анкета",()=>{
        closeDraftEditor();
        run(()=>openPayments(member));
      },"navigation-row");
      button("Остаток тренировок",async()=>{
        const editor=draftEditor,notice=label("p","Загружаю баланс…");
        body.replaceChildren(notice);
        button("Назад",()=>menu(member));
        try{
          const units=await api("/groups/"+currentGroup.id+"/payments?balanceOnly=true&clientId="+encodeURIComponent(member.id));
          if(editor!==draftEditor||calendarData!==cal||offlineSnapshot)return;
          if(units.needsReview){notice.textContent="Проверь списания в карточке клиента.";return;}
          notice.textContent="Посещено из оплаченных · за всё время";
          const stats=label("div","","diary-credit");
          stats.append(label("strong",units.chargedPresent+"/"+units.purchasedUnits));
          if(units.purchasedUnits>0&&units.chargedPresent===units.purchasedUnits)stats.append(label("span","Все занятия выполнены"));
          if(units.chargedAbsent)stats.append(label("span","Пропусков со списанием: "+units.chargedAbsent));
          stats.append(label("b","Остаток тренировок: "+units.remainingUnits),label("small","Персональные тренировки оплачиваются отдельно.","hint"));
          notice.after(stats);
        }catch{notice.textContent="Не удалось загрузить баланс.";}
      },"navigation-row");
      button("Назад",()=>menu(null));
    }else{
      for(const m of s.members)button(m.name,()=>menu(m),"navigation-row");
      if(cal.attendance?.[s.id]?.editableMembers?.length)button("Посещаемость",()=>{closeDraftEditor();openAttendance(cal,s);});
      if(!published||s.a>Date.now()/60000)button("Изменить всё занятие",()=>{closeDraftEditor();openDraftEditor(cal,index,date);});
    }
    if(free&&!member)button("Добавить перерыв",()=>{closeDraftEditor();openException();addBreak(el("exception-breaks"),s);});
  }
  menu(person);openOverlay(el("draft-dialog"));
}
function openDraftEditor(cal,index,date,moveOnly=false){
  if(offlineSnapshot||busy||draftEditor||attendanceEditor)return;
  const published=cal.publication?.state==="published";
  const original=index>=0?(published?cal.publishedSessions:cal.draft.sessions)?.[index]:null;
  if(published&&(!original?.id||!(original.a>Date.now()/60000)))return;
  if(moveOnly&&!original)return;
  draftEditor={cal,index,published,original,moveOnly,date:original?.date||date,kind:original?.trainingType||"regular",start:moveOnly?"":original?.start||"",members:new Set(original?.members.map(m=>m.id)||[]),remove:false};
  el("draft-dialog-title").textContent=moveOnly?"Перенос тренировки":published?"Изменить тренировку":index<0?"Добавить тренировку":"Изменить тренировку";
  el("draft-dialog-note").textContent="";
  renderDraftEditor();openOverlay(el("draft-dialog"));
}
// Candidate filtering is only a UI aid; the existing revisioned server endpoints
// make the final decision (UTC, DST, cross-group conflicts and personal windows).
function scheduleMoveSlots(cal,index,date){
  const source=cal.publication?.state==="published"?cal.publishedSessions:cal.draft?.sessions;
  const original=source?.[index],day=cal.days.find(d=>d.date===date);
  if(!original||!day||(cal.today&&date<cal.today))return [];
  const kind=original.trainingType,ids=new Set(original.members.map(m=>m.id));
  const others=source.filter((s,i)=>i!==index&&s.date===date);
  if(others.some(s=>kind==="window"&&s.trainingType==="window"||s.members.some(m=>ids.has(m.id))))return [];
  return (kind==="window"?day.windowSlots||[]:day.slots||[]).filter(s=>
    !(date===original.date&&s.start===original.start)&&
    (kind==="window"||[...ids].every(id=>s.requests?.some(p=>p.id===id&&p.trainingType===kind)))&&
    !others.some(o=>s.start<o.end&&o.start<s.end));
}
function renderScheduleMove(){
  const e=draftEditor;
  if(!e?.moveOnly)return;
  const body=el("draft-dialog-body");body.replaceChildren();
  body.append(label("p","Выбери день, перетащи карточку на время или нажми на слот. Затем подтверди перенос.","hint"));
  const days=label("div","","move-days");
  e.cal.days.forEach(d=>{
    const button=label("button",displayDate(d.date,{weekday:"short",day:"numeric",month:"short"}),"secondary move-day");
    button.type="button";button.disabled=busy;button.setAttribute("aria-pressed",String(d.date===e.date));
    button.classList.toggle("move-chosen",d.date===e.date);
    button.addEventListener("click",()=>{if(!busy&&!offlineSnapshot){e.date=d.date;e.start="";renderScheduleMove();}});days.append(button);
  });
  body.append(days);
  const original=e.original;
  const handle=label("div",original.start+" — "+original.end+" · "+draftKind(e.kind)+(original.members.length?" · "+original.members.map(m=>m.name).join(", "):""),"move-handle");
  handle.setAttribute("aria-label","Карточка для перетаскивания");body.append(handle);
  const slots=scheduleMoveSlots(e.cal,e.index,e.date);
  const targets=label("div","","move-targets");body.append(targets);
  const buttons=new Map();
  if(!slots.length)targets.append(label("p","Нет подходящего времени на этот день.","hint"));
  for(const s of slots){
    const button=label("button",s.start+" — "+s.end,"secondary move-target");
    button.type="button";button.disabled=busy;button.dataset.moveTime=s.start;
    button.classList.toggle("move-chosen",e.start===s.start);
    button.setAttribute("aria-pressed",String(e.start===s.start));
    button.addEventListener("click",()=>{if(!busy&&!offlineSnapshot){e.start=s.start;renderScheduleMove();}});
    buttons.set(s.start,button);targets.append(button);
  }
  let pointer=null,hover="";
  const hit=event=>{
    const target=document.elementFromPoint?.(event.clientX,event.clientY)?.closest?.("[data-move-time]");
    const time=target?.dataset?.moveTime;
    return time&&buttons.get(time)===target?time:"";
  };
  const paint=time=>{hover=time;for(const [id,b] of buttons)b.classList.toggle("move-hover",id===time);};
  handle.addEventListener("pointerdown",event=>{
    if(busy||offlineSnapshot||event.button!==0||event.isPrimary===false||!slots.length)return;
    pointer=event.pointerId;handle.setPointerCapture?.(pointer);handle.classList.toggle("move-dragging",true);
    event.preventDefault?.();paint(hit(event));
  });
  handle.addEventListener("pointermove",event=>{if(event.pointerId===pointer){event.preventDefault?.();paint(hit(event));}});
  const finish=(event,commit)=>{
    if(pointer===null||event.pointerId!==pointer)return;
    const time=commit?hit(event):"";const id=pointer;pointer=null;
    if(handle.hasPointerCapture?.(id))handle.releasePointerCapture(id);
    handle.classList.toggle("move-dragging",false);paint("");
    if(time&&!busy&&!offlineSnapshot&&draftEditor===e){e.start=time;renderScheduleMove();}
  };
  handle.addEventListener("pointerup",event=>finish(event,true));
  handle.addEventListener("pointercancel",event=>finish(event,false));
  handle.addEventListener("lostpointercapture",event=>finish(event,false));
  const selected=label("p",e.start?"Выбрано: "+displayDate(e.date,{weekday:"short",day:"numeric",month:"short"})+" · "+e.start:"Время не выбрано.","hint");body.append(selected);
  const save=label("button","Подтвердить перенос","primary");save.type="button";
  trainingFields(body,e.cal,e.date,e.start||original.start,(d,t)=>{e.date=d;e.start=t;renderScheduleMove();});
  save.disabled=busy||!e.start||(e.date===original.date&&e.start===original.start);
  save.addEventListener("click",()=>{
    if(save.disabled||busy||offlineSnapshot||draftEditor!==e)return;
    const fields=e.published?{operation:"move",sessionId:original.id,date:e.date,start:e.start}:
      {operation:"replace",index:e.index,date:e.date,start:e.start,trainingType:e.kind,members:[...e.members]};
    submitDraftEditor({...fields,manualTime:true});
  });body.append(save);
}
// Only suggest same-day regular sessions and free slots; the server checks all conflicts again.
function draftRegroupOptions(cal,index,memberId=""){
  const sessions=cal.draft.sessions,source=sessions[index];
  if(!source||source.trainingType!=="regular")return {targets:[],slots:[]};
  const day=cal.days.find(d=>d.date===source.date);
  const slots=day?.slots||[];
  const eligible=(slot,id)=>slot?.requests?.some(p=>p.id===id&&p.trainingType==="regular");
  const targets=sessions.map((s,i)=>({s,i})).filter(({s,i})=>i!==index&&s.date===source.date&&s.trainingType==="regular"&&
    s.members.length+source.members.length<=cal.draft.capacity&&[...s.members,...source.members].every(m=>eligible(slots.find(t=>t.start===s.start),m.id)));
  return {targets,slots:slots.filter(t=>source.members.length>1&&source.members.some(m=>m.id===memberId)&&eligible(t,memberId)&&
    !sessions.some(s=>s.date===source.date&&t.start<s.end&&s.start<t.end))};
}
function draftSwapTargets(cal,index){
  const sessions=cal.draft.sessions,source=sessions[index];
  const clientTraining=s=>s&&["regular","personal"].includes(s.trainingType);
  if(!clientTraining(source))return [];
  const slots=cal.days.find(d=>d.date===source.date)?.slots||[];
  const fits=(session,start)=>session.members.every(m=>slots.find(t=>t.start===start)?.requests?.some(p=>p.id===m.id&&p.trainingType===session.trainingType));
  return sessions.map((s,i)=>({s,i})).filter(({s,i})=>i!==index&&clientTraining(s)&&s.date===source.date&&fits(source,s.start)&&fits(s,source.start));
}
function renderDraftRegroup(e,body,options){
  const source=e.original;
  const {targets,slots}=draftRegroupOptions(e.cal,e.index,e.splitMember);
  body.append(label("p",source.start+" · "+source.members.map(m=>m.name).join(", "),"hint"));
  const back=label("button","Назад","text-button");back.type="button";
  back.addEventListener("click",()=>{if(!busy){e.regroup=null;renderDraftEditor();}});body.append(back);
  if(e.regroup==="swap"){
    const swaps=draftSwapTargets(e.cal,e.index);
    if(!swaps.length){body.append(label("p","Нет тренировок, которые можно поменять местами.","hint"));return;}
    options("Поменять местами с",[["","Выбрать тренировку"],...swaps.map(({s,i})=>[String(i),s.start+" · "+s.members.map(m=>m.name).join(", ")])],e.swapTarget??"",v=>{e.swapTarget=v;});
    const target=swaps.find(t=>String(t.i)===e.swapTarget);
    if(target)body.append(label("p",source.start+" → "+target.s.start+" · "+source.members.map(m=>m.name).join(", ")+"; "+target.s.start+" → "+source.start+" · "+target.s.members.map(m=>m.name).join(", "),"hint"));
    const save=label("button","Поменять местами","primary");save.type="button";save.disabled=!target;
    save.addEventListener("click",()=>submitDraftEditor({operation:"swap",index:e.index,targetIndex:Number(e.swapTarget)}));body.append(save);
  }else if(e.regroup==="merge"){
    if(!targets.length){body.append(label("p","Нет подходящих тренировок для объединения.","hint"));return;}
    options("Объединить с",[["","Выбрать тренировку"],...targets.map(({s,i})=>[String(i),s.start+" · "+s.members.map(m=>m.name).join(", ")])],e.mergeTarget??"",v=>{e.mergeTarget=v;});
    const save=label("button","Объединить","primary");save.type="button";save.disabled=!targets.some(t=>String(t.i)===e.mergeTarget);
    save.addEventListener("click",()=>submitDraftEditor({operation:"merge",index:e.index,targetIndex:Number(e.mergeTarget)}));body.append(save);
  }else{
    options("Отделить участника",[["","Выбрать участника"],...source.members.map(m=>[m.id,m.name])],e.splitMember??"",v=>{e.splitMember=v;e.splitStart="";});
    options("Новое время",[["","Выбрать время"],...slots.map(s=>[s.start,s.start+" — "+s.end])],e.splitStart??"",v=>{e.splitStart=v;});
    if(e.splitMember&&!slots.length)body.append(label("p","Нет свободного времени, выбранного участником.","hint"));
    const save=label("button","Разделить","primary");save.type="button";save.disabled=!slots.some(s=>s.start===e.splitStart);
    save.addEventListener("click",()=>submitDraftEditor({operation:"split",index:e.index,start:e.splitStart,members:[e.splitMember]}));body.append(save);
  }
}
function publishedReplacementCandidates(cal,original){
  const taken=new Set(cal.publishedSessions.filter(s=>s.id!==original.id&&s.date===original.date).flatMap(s=>s.members.map(m=>m.id)));
  const existing=new Set(original.members.map(m=>m.id));
  const requests=cal.days.find(d=>d.date===original.date)?.slots?.find(s=>s.start===original.start)?.requests||[];
  return (cal.replacementClients||[]).filter(m=>m.trainingType===original.trainingType&&!existing.has(m.id)&&!taken.has(m.id))
    .map(m=>({...m,requested:requests.some(p=>p.id===m.id&&p.trainingType===original.trainingType)}));
}
function renderPublishedReplacement(e,body,options){
  const original=e.original,candidates=publishedReplacementCandidates(e.cal,original);
  body.append(label("p",numericDate(original.date)+" · "+original.start+" — "+original.end,"hint"));
  const back=label("button","Назад","text-button");back.type="button";
  back.addEventListener("click",()=>{if(!busy){e.replaceMember=false;renderDraftEditor();}});body.append(back);
  options("Кого заменить",[["","Выбрать участника"],...original.members.map(m=>[m.id,m.name])],e.removedMember||"",v=>{e.removedMember=v;});
  options("Новый участник",[["","Выбрать клиента"],...candidates.map(m=>[m.id,m.name+(m.requested?"":" · вне заявки")])],e.newMember||"",v=>{e.newMember=v;e.confirmOutside=false;});
  if(!candidates.length)body.append(label("p","Нет подходящих активных клиентов.","hint"));
  const candidate=candidates.find(m=>m.id===e.newMember);
  if(candidate&&!candidate.requested){
    const wrap=label("label","","day-toggle"),input=document.createElement("input");input.type="checkbox";input.checked=!!e.confirmOutside;
    input.addEventListener("change",()=>{if(!busy&&!offlineSnapshot){e.confirmOutside=input.checked;renderDraftEditor();}});
    wrap.append(input,label("span","Подтверждаю назначение вне заявки клиента"));body.append(wrap);
  }
  body.append(label("p","Участники получат уведомления. Время и формат останутся прежними.","hint"));
  const save=label("button","Подтвердить замену","primary");save.type="button";
  save.disabled=!original.members.some(m=>m.id===e.removedMember)||!candidate||(!candidate.requested&&!e.confirmOutside);
  save.addEventListener("click",()=>{if(!save.disabled)submitDraftEditor({operation:"replaceMember",sessionId:original.id,removedMemberId:e.removedMember,newMemberId:e.newMember,confirmOutsideRequest:!!e.confirmOutside});});body.append(save);
}
function renderDraftEditor(){
  const e=draftEditor;if(!e)return;
  if(e.moveOnly){renderScheduleMove();return;}
  const body=el("draft-dialog-body");body.replaceChildren();
  const day=e.cal.days.find(d=>d.date===e.date);
  function options(title,items,value,change){
    const wrap=label("label","","field"),select=profileChoice(title,items,String(value??""),key=>{
      if(!busy&&!offlineSnapshot&&draftEditor===e){change(key);renderDraftEditor();}
    });
    wrap.append(label("strong",title),select);body.append(wrap);
  }
  if(e.regroup){renderDraftRegroup(e,body,options);return;}
  if(e.published&&e.replaceMember){renderPublishedReplacement(e,body,options);return;}
  const manual=e.original&&e.kind!=="window";
  if(manual)trainingFields(body,e.cal,e.date,e.start,(d,t)=>{e.date=d;e.start=t;renderDraftEditor();});
  else   options("День",e.cal.days.map(d=>[d.date,displayDate(d.date,{weekday:"short",day:"numeric",month:"short"})]),e.date,d=>{e.date=d;e.start="";if(!e.published)e.members.clear();});
  if(e.published){
    body.append(label("p",draftKind(e.kind)+(e.original.members.length?" · "+e.original.members.map(m=>m.name).join(", "):""),"hint"));
    const slots=(e.kind==="window"?day.windowSlots||[]:day.slots||[]).filter(s=>e.kind==="window"||[...e.members].every(id=>s.requests?.some(p=>p.id===id&&p.trainingType===e.kind)));
    if(!manual)options("Время",[["","Выбрать время"],...slots.map(s=>[s.start,s.start+" — "+s.end])],e.start,t=>{e.start=t;});
    const save=label("button","Подтвердить перенос","primary");save.type="button";
    save.disabled=e.remove||(!manual&&!slots.some(s=>s.start===e.start))||(e.date===e.original.date&&e.start===e.original.start);
    save.addEventListener("click",()=>submitDraftEditor({operation:"move",manualTime:Boolean(manual),sessionId:e.original.id,date:e.date,start:e.start}));body.append(save);
    if(!e.remove&&e.original.trainingType!=="window"){
      const replace=label("button","Заменить участника","text-button");replace.type="button";
      replace.addEventListener("click",()=>{if(!busy&&!offlineSnapshot){e.replaceMember=true;e.removedMember="";e.newMember="";e.confirmOutside=false;renderDraftEditor();}});body.append(replace);
    }
    const cancel=label("button",e.remove?"Подтвердить отмену":"Отменить тренировку","danger-button");cancel.type="button";
    cancel.addEventListener("click",()=>{if(busy||offlineSnapshot)return;if(e.remove)submitDraftEditor({operation:"cancel",sessionId:e.original.id});else{e.remove=true;renderDraftEditor();}});body.append(cancel);
    if(e.remove){body.append(label("p","Тренировка будет отменена. Списаний не будет.","hint"));const back=label("button","Назад","text-button");back.type="button";back.addEventListener("click",()=>{e.remove=false;renderDraftEditor();});body.append(back);}
    return;
  }
  const kinds=[["regular","Обычная"],["personal","Персональная"]];
  if(day.windowSlots?.length||e.kind==="window")kinds.push(["window","Личное окно тренера"]);
  options("Формат",kinds,e.kind,k=>{e.kind=k;e.start="";e.members.clear();});
  const slots=(e.kind==="window"?day.windowSlots||[]:day.slots||[]).filter(s=>e.kind==="window"||s.requests?.some(p=>p.trainingType===e.kind));
  if(!manual)options("Время",[["","Выбрать время"],...slots.map(s=>[s.start,s.start+" — "+s.end])],e.start,t=>{
    e.start=t;const eligible=new Set((slots.find(s=>s.start===t)?.requests||[]).filter(p=>p.trainingType===e.kind).map(p=>p.id));e.members=new Set([...e.members].filter(id=>eligible.has(id)));
  });
  const slot=slots.find(s=>s.start===e.start),limit=e.kind==="personal"?1:e.cal.draft.capacity;
  const candidates=(slot?.requests||[]).filter(p=>p.trainingType===e.kind);
  if(manual&&e.original.trainingType===e.kind)for(const m of e.original.members)if(!candidates.some(p=>p.id===m.id))candidates.push(m);
  if(e.kind!=="window"){
    body.append(label("strong","Участники · до "+limit));
    for(const person of candidates){
      const wrap=label("label","","day-toggle"),input=document.createElement("input");input.type="checkbox";input.checked=e.members.has(person.id);input.disabled=!input.checked&&limit!==1&&e.members.size>=limit;
      input.addEventListener("change",()=>{if(busy||offlineSnapshot)return;if(!input.checked)e.members.delete(person.id);else if(limit===1)e.members=new Set([person.id]);else if(e.members.size<limit)e.members.add(person.id);renderDraftEditor();});
      wrap.append(input,label("span",person.name));body.append(wrap);
    }
  }
  const save=label("button","Сохранить","primary");save.type="button";
  save.disabled=(!manual&&!slot)||!e.start||e.remove||e.kind!=="window"&&(!e.members.size||e.members.size>limit||[...e.members].some(id=>!candidates.some(p=>p.id===id)));
  save.addEventListener("click",()=>submitDraftEditor({operation:e.index<0?"add":"replace",manualTime:Boolean(manual),index:e.index,date:e.date,start:e.start,trainingType:e.kind,members:[...e.members]}));body.append(save);
  if(e.index>=0&&["regular","personal"].includes(e.original?.trainingType)&&!e.remove){
    const button=label("button","Поменять тренировки местами","text-button");button.type="button";
    button.addEventListener("click",()=>{if(!busy&&!offlineSnapshot){e.regroup="swap";e.swapTarget="";renderDraftEditor();}});body.append(button);
  }
  if(e.index>=0&&e.original?.trainingType==="regular"&&!e.remove){
    for(const [mode,title] of [["merge","Объединить тренировки"],["split","Разделить тренировку"]]){
      if(mode==="split"&&e.original.members.length<2)continue;
      const button=label("button",title,"text-button");button.type="button";
      button.addEventListener("click",()=>{if(!busy&&!offlineSnapshot){e.regroup=mode;e.mergeTarget="";e.splitMember="";e.splitStart="";renderDraftEditor();}});body.append(button);
    }
  }
  if(e.index>=0){
    const del=label("button",e.remove?"Подтвердить удаление":"Удалить тренировку","danger-button");del.type="button";
    del.addEventListener("click",()=>{if(busy||offlineSnapshot)return;if(e.remove)submitDraftEditor({operation:"delete",index:e.index});else{e.remove=true;renderDraftEditor();}});body.append(del);
    if(e.remove){body.append(label("small","Заявка клиента останется."));const cancel=label("button","Отмена удаления","text-button");cancel.type="button";cancel.addEventListener("click",()=>{e.remove=false;renderDraftEditor();});body.append(cancel);}
  }
}
async function submitDraftEditor(fields){
  if(!draftEditor||busy||offlineSnapshot)return;
  const e=draftEditor;busy=true;el("draft-dialog-note").textContent="";
  try{
    if(e.published){
      const id=currentGroup.id,uid=account?.id,epoch=offlineStore?.epoch();
      const result=await api("/groups/"+id+"/schedule/amend",{week:e.cal.week,publicationRevision:e.cal.publication.revision,...fields});
      if(currentGroup?.id!==id||account?.id!==uid||calendarData?.week!==e.cal.week){closeDraftEditor();return;}
      calendarData={...calendarData,draft:result.draft,publication:result.publication,publishedSessions:result.publishedSessions,cancelledSessions:result.cancelledSessions};
      closeDraftEditor();if(fields.date)selectedDate=fields.date;renderCalendar(false);
      await offlineStore?.put(id,"calendar",calendarData,epoch,uid);
      try{await loadCalendar(e.cal.week,selectedDate);}catch(error){if([401,403,404].includes(error.status))throw error;if(isNetworkError(error))await enterOffline();}
    }else await saveDraftEdit(e.cal,fields);
  }
  catch(error){
    if(error.status===401||error.status===403||error.status===404){closeDraftEditor();account=null;groups=[];currentGroup=null;calendarData=null;requestData=null;show("login");}
    else if(isNetworkError(error)){closeDraftEditor();await enterOffline();}
    else el("draft-dialog-note").textContent=error.message||"Изменение не подтверждено сервером.";
  }finally{busy=false;updateShell();}
}
el("draft-dialog-cancel").addEventListener("click",()=>{if(!busy)closeDraftEditor();});
el("draft-dialog").addEventListener("cancel",e=>{e.preventDefault();if(!busy)closeDraftEditor();});

const dayStrip=el("week-days");
let lensDrag=null;
function setLens(i){dayStrip.style.setProperty("--day-extra",(4*i)+"px");dayStrip.style.setProperty("--td-seg-shift",(i*100)+"%");}
function hapticTick(){
  try{navigator.vibrate?.(9);}catch{}
}
document.addEventListener("change",e=>{
  if(e.target.matches?.('input[type="checkbox"],input[type="time"],input[type="range"]'))hapticTick();
});
function selectDay(i){
  if(!busy&&calendarData?.days[i]&&calendarData.days[i].date!==selectedDate)hapticTick();
  if(!busy&&calendarData?.days[i]){selectedDate=calendarData.days[i].date;renderCalendar();}
}
function lensIndex(e){
  const r=dayStrip.getBoundingClientRect();
  return Math.max(0,Math.min(6,(e.clientX-r.left)*7/r.width-.5));
}
dayStrip.addEventListener("pointerdown",e=>{
  if(busy||e.isPrimary===false||e.button!==0||!calendarData)return;
  lensDrag={id:e.pointerId,x:e.clientX,y:e.clientY,active:false};
});
dayStrip.addEventListener("pointermove",e=>{
  if(lensDrag?.id!==e.pointerId)return;
  if(!lensDrag.active){
    if(Math.abs(e.clientX-lensDrag.x)<6)return;
    if(Math.abs(e.clientY-lensDrag.y)>Math.abs(e.clientX-lensDrag.x)){lensDrag=null;return;}
    dayStrip.setPointerCapture(e.pointerId);lensDrag.active=true;dayStrip.classList.add("held");
  }
  setLens(lensIndex(e));
});
function releaseDay(e,cancel){
  if(lensDrag?.id!==e.pointerId)return;
  const active=lensDrag.active;lensDrag=null;dayStrip.classList.toggle("held",false);
  if(!active)return;
  if(!cancel&&!busy)selectDay(Math.round(lensIndex(e)));
  else setLens(calendarData?.days.findIndex(d=>d.date===selectedDate)??0);
}
dayStrip.addEventListener("pointerup",e=>releaseDay(e,false));
dayStrip.addEventListener("pointercancel",e=>releaseDay(e,true));
dayStrip.addEventListener("lostpointercapture",e=>{if(e.target===dayStrip)releaseDay(e,true);});

function updateReviewButton(visible){
  const cal=calendarData,r=cal?.review;
  el("review-day").hidden=!(visible&&!offlineSnapshot&&cal?.role==="trainer"&&cal.publication?.state!=="published"&&r&&r.revision===cal.draft?.revision&&r.required.includes(selectedDate)&&!r.saved.includes(selectedDate));
  el("review-day").disabled=busy;
}
el("review-day").addEventListener("click",()=>run(async()=>{
  const cal=calendarData;
  const review=await api("/groups/"+currentGroup.id+"/schedule/review",{week:cal.week,date:selectedDate,revision:cal.draft.revision});
  if(calendarData!==cal)return;
  cal.review=review;renderCalendar(false);
  if(review.ready)confirmWeek(cal,false);
},el("review-day")));
el("day-off").addEventListener("change",()=>{
  const control=el("day-off"),closed=control.checked,cal=calendarData,date=selectedDate;
  const day=cal.days.find(d=>d.date===date);
  if(!day||busy||offlineSnapshot||control.disabled){control.checked=!day?.working;return;}
  const occupied=closed&&cal.draft?.sessions.find(t=>t.date===date);
  if(occupied){control.checked=false;message("Сначала перенеси или убери тренировку в "+occupied.start+".",true);return;}
  control.disabled=true;

  el("day-calendar").replaceChildren();
  run(async()=>{
    try{
      await api("/groups/"+currentGroup.id+"/calendar/exception",{date,...(closed?{closed:true}:{reopen:true})});
      if(calendarData===cal){await loadCalendar(cal.week,date);}
    }finally{if(calendarData===cal)renderCalendar(false);}
  });
});
function showDiaryZone(day,zone,device=Intl.DateTimeFormat().resolvedOptions().timeZone){
  try{
    const date=new Date(day+"T12:00:00Z");
    const time=timeZone=>new Intl.DateTimeFormat("en-GB",{timeZone,hour:"2-digit",minute:"2-digit",day:"2-digit"}).format(date);
    return time(zone)!==time(device);
  }catch{return true;}
}
function renderCalendar(navigate=true){
  endMemberMove();
  const data=calendarData,day=data.days.find(d=>d.date===selectedDate);
  const inline=el("client-request");
  inline.replaceChildren();inline.hidden=true;
  const mine=data.role==="client"&&requestData?.role==="client"&&requestData.week===data.week?requestData:null;
  if(!mine)el("client-feedback").textContent="";
  el("calendar-history-open").hidden=false;el("calendar-history-open").disabled=Boolean(offlineSnapshot);
  el("week-label").textContent=displayDate(selectedDate,{month:"long",year:"numeric"}).replace(/\s+г\.$/,"");
  el("week-days").replaceChildren();
  data.days.forEach((d,i)=>{
    const b=label("button","","week-day");b.type="button";b.classList.toggle("selected",d.date===selectedDate);b.setAttribute("aria-pressed",String(d.date===selectedDate));
    b.append(label("small",shortDays[i]),label("strong",String(Number(d.date.slice(-2)))));
    const {label:caption,count}=diaryTotal(data,d);
    const total=mine?.state==="open"&&!count?"Заявка на неделю":caption+": "+count;
    const chosen=mine?.state==="open"&&!requestSkip&&requestChoices[d.date]?.length;
    const dot=chosen?(JSON.stringify(requestChoices[d.date])===JSON.stringify(mine.response?.selections[d.date])?"day-dot saved":"day-dot outstanding"):diaryDot(data,d,count);
    if(dot)b.append(label("span","",dot));
    if(d.date===selectedDate)el("day-label").textContent=data.role==="client"&&!count&&mine?.state!=="open"?"":total;
    b.setAttribute("aria-label",displayDate(d.date,{weekday:"long",day:"numeric",month:"long"})+", "+total+(chosen?", выбрано время":dot==="day-dot outstanding"?", есть неотмеченные участники":""));
    if(i>=5)b.classList.add("weekend");
    if(d.date===data.today)b.classList.add("is-today");
    b.addEventListener("click",()=>selectDay(i));el("week-days").append(b);
  });
  setLens(data.days.indexOf(day));
  const list=el("day-calendar");list.replaceChildren();
  updateReviewButton(activeView==="calendar");
  const editable=data.role==="trainer"&&data.configured&&data.requestState!=="open";
  el("off-row").hidden=!editable;
  el("day-off").checked=!day.working;
  el("day-off").disabled=Boolean(offlineSnapshot)||!editable;
  el("exception-open").hidden=true;
  el("exception-open").disabled=Boolean(offlineSnapshot);
  const draft=data.role==="trainer"?data.draft:null;
  if(draft){renderDraftDay(list,data,day);el("calendar-note").textContent=data.publication?.state==="published"?"Утверждённое расписание недели.":"Клиенты увидят расписание после утверждения.";
  }else if(data.role==="client"){
    const sessions=[...(day.sessions||[]),...(day.cancelledSessions||[])];
    if(mine?.state==="open"){
      inline.hidden=false;requestDay=selectedDate;
      renderClientRequest(mine,inline,true);
    }
    if(sessions.length){
      if(showDiaryZone(selectedDate,data.timezone))list.append(label("strong","Часовой пояс · "+data.timezone,"diary-zone"));
      const group=label("div","","diary-group");if(sessions.length)list.append(group);
      for(const s of sessions){
        const row=label("div","","calendar-slot");const time=label("div","","slot-time");time.append(label("strong",s.start),label("small",s.end));
        const info=label("div","","draft-slot-info");info.append(label("strong",s.trainingType==="personal"?"Персональная тренировка":"Тренировка"));
        if(s.partners?.length)info.append(label("span","Вместе с: "+s.partners.join(", ")));
        if(s.cancelled)info.append(label("strong","Отменено","draft-warning"));
        else if(s.previous)info.append(label("small","Перенесено: "+numericDate(s.previous.date)+" · "+s.previous.start));
        if(s.attendanceStatus||Number.isInteger(s.paidMinor)){
          if(s.attendanceStatus)info.append(label("small",attendanceText(s.attendanceStatus),"hint"));
          const personal=s.trainingType==="personal";
          if(Number.isInteger(s.paidMinor))info.append(label("strong",(personal?"Оплачено":"Оплачено (расчётно)")+" · "+paymentMoney(s.paidMinor).replaceAll(" ","\u00a0")));
          else if(s.attendanceStatus==="present")info.append(label("small",personal?"Оплата не отмечена":"Без списания","hint"));
        }
        row.append(time,info);
        group.append(row);
      }
    }
    el("calendar-note").textContent="";
  }else if(!data.configured){
    list.append(label("p","Сначала настрой рабочий график.","calendar-empty"));
    el("calendar-note").textContent="";
  }else{
    el("calendar-note").textContent=data.requestState==="closed"?"Сбор закрыт. Показаны варианты из заявок.":"Заявки — альтернативы, не утверждённые тренировки. "+data.duration+" мин · шаг "+data.step+" мин.";
    if(!day.working){if(!editable)list.append(label("p","Выходной","calendar-empty"));}
    else{
      const grid=makeScale(list,data,day);
      for(const b of day.breaks||[])grid.add(breakRow(b,editable),b,"break");
      for(const slot of day.slots){
        if(!slot.start||!slot.end)continue;
        const names=(slot.requests||[]).map(p=>p.name);
        const row=label("button",names.length?slot.start+" · Заявок: "+names.length+" · "+names.join(", "):"","request-entry");
        row.setAttribute("aria-label",row.textContent||"Перерыв в "+slot.start);
        row.disabled=!editable||Boolean(offlineSnapshot);
        row.addEventListener("click",()=>{if(!busy&&!row.disabled){openException();addBreak(el("exception-breaks"),slot);}});
        grid.add(row,slot,names.length?"regular":"free",true);
      }
      grid.finish();
    }
  }
  if(data.role==="trainer"&&!draft&&day.unavailableRequests?.length){
    const warning=label("div","","form-card");warning.append(label("strong","Заявки вне текущего графика"),label("small","Время по заявке: "+(data.requestTimezone||data.timezone)));
    for(const r of day.unavailableRequests)warning.append(label("div",r.start+" · "+r.name,"request-times"));
    list.append(warning);
  }
  const finish=()=>{if(data.role==="client"&&day.sessions?.some(s=>!s.cancelled))void clientPlan(selectedDate);else clearClientPlan();};
  const shown=navigate?show("calendar"):null;
  if(shown?.then)return shown.then(finish);
  finish();
}
el("week-prev").addEventListener("click",()=>run(()=>loadCalendar(shiftDay(calendarData.week,-7)),el("week-prev")));
el("week-next").addEventListener("click",()=>run(()=>loadCalendar(shiftDay(calendarData.week,7)),el("week-next")));
function toggleException(){
  const closed=el("exception-closed").checked;
  el("exception-fields").hidden=closed;el("exception-fields").querySelectorAll("input").forEach(i=>i.disabled=closed);
}
function openException(){
  if(offlineSnapshot)return;
  const day=calendarData.days.find(d=>d.date===selectedDate);
  el("exception-date").textContent=displayDate(selectedDate,{weekday:"long",day:"numeric",month:"long",year:"numeric"});
  el("exception-closed").checked=Boolean(day.exception?.closed);
  el("exception-breaks").replaceChildren();for(const b of day.breaks||[])addBreak(el("exception-breaks"),b);
  el("schedule-options").replaceChildren();el("day-error").textContent="";
  el("schedule-edit").hidden=!calendarData.draft&&calendarData.requestState!=="closed";
  el("exception-form").hidden=false;
  toggleException();el("exception").hidden=false;openOverlay(el("exception-dialog"));
}
el("exception-cancel").addEventListener("click",()=>{if(!busy)el("exception-dialog").close();});
el("schedule-edit").addEventListener("click",()=>{
  if(busy||offlineSnapshot)return;
  const cal=calendarData,published=cal.publication?.state==="published",dialog=el("exception-dialog");
  if(!cal.draft){dialog.close();el("diary-requests-open").click();return;}
  const options=el("schedule-options");options.replaceChildren();
  const choice=(title,index)=>{
    const b=label("button",title,"secondary");b.type="button";
    b.addEventListener("click",()=>{if(!busy){dialog.close();renderCalendar(false);openDraftEditor(cal,index,selectedDate);}});
    options.append(b);
  };
  (published?cal.publishedSessions:cal.draft.sessions).forEach((s,i)=>{
    if(s.date===selectedDate&&(!published||s.a>Date.now()/60000))choice(s.start+" · "+(s.members.map(m=>m.name).join(", ")||"Личное окно"),i);
  });

  if(!options.children.length)options.append(label("p","Нет будущих тренировок на этот день"));
});
el("exception-open").addEventListener("click",()=>{if(!busy)openException();});
el("exception-closed").addEventListener("change",toggleException);
el("exception-add").addEventListener("click",()=>addBreak(el("exception-breaks")));
bindForm("exception-form",async()=>{
  const closed=el("exception-closed").checked;
  const breaks=closed?[]:[...el("exception-breaks").querySelectorAll(".break-row")].map(b=>({start:b.querySelector(".break-start").value,end:b.querySelector(".break-end").value}));
  await api("/groups/"+currentGroup.id+"/calendar/exception",{date:selectedDate,closed,breaks,replaceBreaks:true});
  el("exception-dialog").close();
  await loadCalendar(calendarData.week,selectedDate);message("Изменения сохранены.");
});


let requestData=null, requestDay="", requestChoices={}, requestSkip=false, requestDirty=false;
const requestPath=()=>"/groups/"+currentGroup.id+"/requests";
// A badge is scoped to the currently displayed week, group and session.
// Background reads must not replace the offline copy of a deliberately opened week.
function requestBadgeKey(group,week){return group+"/"+week;}
function responseRevisions(data){
  if(data?.role!=="trainer"||data.state!=="open"||data.publication?.state==="published")return new Map();
  return new Map((data.clients||[]).filter(c=>!c.excluded&&c.id&&Number.isInteger(c.response?.revision)&&c.response.revision>0).map(c=>[c.id,c.response.revision]));
}
function collectingRequests(){
  return calendarData?.requestState==="open"&&calendarData?.publication?.state!=="published";
}
function renderDiaryRequestsBadge(){
  const uid=account?.id||null;
  if(seenRequestOwner!==uid){seenRequestOwner=uid;seenRequests.clear();diaryBadge=null;diaryBadgeGeneration++;}
  const key=requestBadgeKey(currentGroup?.id,calendarData?.week);
  const count=collectingRequests()&&activeView==="calendar"&&!offlineSnapshot&&currentGroup?.role==="trainer"&&diaryBadge?.key===key?
    [...diaryBadge.revisions].filter(([id,revision])=>revision>(seenRequests.get(key)?.get(id)||0)).length:0;
  const badge=el("diary-requests-badge");
  badge.hidden=!count;badge.textContent=count?badgeValue(count):"";
  el("diary-requests-open").setAttribute("aria-label",count?"Заявки: "+count+" новых ответов":"Заявки");
}
async function refreshDiaryRequestsBadge(){
  const uid=account?.id,id=currentGroup?.id,week=calendarData?.week,seq=++diaryBadgeGeneration;
  if(!collectingRequests()||!uid||!id||!week||currentGroup.role!=="trainer"||offlineSnapshot||activeView!=="calendar"||document.visibilityState==="hidden"){diaryBadge=null;renderDiaryRequestsBadge();return;}
  if(diaryBadge?.key!==requestBadgeKey(id,week)){diaryBadge=null;renderDiaryRequestsBadge();}
  try{
    const data=await api("/groups/"+encodeURIComponent(id)+"/requests?week="+encodeURIComponent(week),undefined,false);
    if(seq!==diaryBadgeGeneration||account?.id!==uid||currentGroup?.id!==id||currentGroup?.role!=="trainer"||calendarData?.week!==week||activeView!=="calendar"||offlineSnapshot)return;
    diaryBadge=data.week===week&&data.role==="trainer"?{key:requestBadgeKey(id,week),revisions:responseRevisions(data)}:null;
    renderDiaryRequestsBadge();
  }catch(error){
    if(seq!==diaryBadgeGeneration||account?.id!==uid||currentGroup?.id!==id)return;
    diaryBadge=null;renderDiaryRequestsBadge();
    // The existing session sync owns navigation and error recovery.
  }
}
const trainingLabel=t=>t==="personal"?"Персональная":"Обычная";
function reqNote(text,error=false){
  const note=el(activeView==="calendar"?"client-feedback":"requests-feedback");
  note.textContent=text;note.dataset.error=String(error);
}
function reqDirty(value){
  requestDirty=value;
  for(const id of ["requests-prev","requests-next","requests-refresh","requests-archive-open"])el(id).disabled=value||Boolean(offlineSnapshot);
}
async function loadRequests(week=""){
  if(currentGroup?.role==="client")return loadCalendar(week);
  closeWeekArchive();
  const local=offlineSnapshot&&!offlineChecking;
  const data=local?offlineSnapshot.entries[currentGroup?.id]?.requests?.data:await api(requestPath()+(week?"?week="+encodeURIComponent(week):""));
  if(!data){requestData=null;reqDirty(false);el("requests-week").textContent="";el("requests-zone").textContent="";el("requests-state").textContent="";el("requests-body").replaceChildren(label("p","Нет сохранённых заявок.","calendar-empty"));show("requests");return;}
  if(local&&week&&data.week!==week){reqNote("Эта неделя не сохранена.",true);return;}
  requestData=data;requestChoices=JSON.parse(JSON.stringify(data.response?.selections||{}));requestSkip=Boolean(data.response?.noTraining);
  requestDay=(data.days||[]).find(d=>d.slots.length)?.date||data.week;
  reqDirty(false);renderRequests();await show("requests");
  if(!local&&data.role==="trainer"&&currentGroup?.role==="trainer"){const key=requestBadgeKey(currentGroup.id,data.week);seenRequests.set(key,new Map([...(seenRequests.get(key)||[]),...responseRevisions(data)]));}
}
function requestSummary(r){
  const block=label("div","","request-summary");
  if(!r){block.append(label("small","Не ответил"));return block;}
  if(r.noTraining){block.append(label("small","Не тренируется на этой неделе"));return block;}
  block.append(label("small",trainingLabel(r.trainingType)+" · "+Object.keys(r.selections).length+" дн."));
  for(const [date,times] of Object.entries(r.selections).sort((a,b)=>a[0].localeCompare(b[0])))
    block.append(label("div",displayDate(date,{weekday:"short",day:"numeric",month:"short"})+": "+times.join(", "),"request-times"));
  return block;
}
// Local optimizer choices. A pressed tab changes only the pending value; it
// never submits the schedule. During a mutation/offline, ignore further changes.
function optimizerSegments(title,values,selected){
  const wrapper=label("div","","field"),group=label("div","","kit-segments");
  group.setAttribute("role","group");group.setAttribute("aria-label",title);
  group.dataset.count=String(values.length);
  let index=values.findIndex(([value])=>String(value)===String(selected));
  if(index<0)index=0;
  const buttons=values.map(([,name],i)=>{
    const b=label("button",name,"secondary");b.type="button";b.disabled=busy||Boolean(offlineSnapshot);
    b.addEventListener("click",()=>{if(busy||offlineSnapshot||b.disabled)return;index=i;paint();});
    return b;
  });
  function paint(){group.dataset.selected=String(index);buttons.forEach((b,i)=>b.setAttribute("aria-pressed",String(index===i)));}
  group.append(...buttons);paint();wrapper.append(label("span",title),group);
  return {element:wrapper,get value(){return String(values[index][0]);}};
}
// History is read-only, scoped to the current view, never persisted to the offline store.
let requestHistoryOpen=null;
function closeRequestHistory(){
  if(requestHistoryOpen){requestHistoryOpen.clear();requestHistoryOpen=null;}
}
function requestHistoryPanel(data,clientId,response){
  const panel=label("div","","request-summary"),content=label("div","","request-summary");
  if(!response)return panel;
  const uid=account?.id,gid=currentGroup?.id;
  let before=null,opened=false;
  const valid=()=>opened&&account?.id===uid&&currentGroup?.id===gid&&requestData===data&&(activeView==="requests"||activeView==="calendar")&&!offlineSnapshot;
  const clear=()=>{opened=false;before=null;content.replaceChildren();button.textContent="История заявки";};
  async function load(){
    const result=await api("/groups/"+encodeURIComponent(gid)+"/requests/history?week="+encodeURIComponent(data.week)
      +(clientId?"&clientId="+encodeURIComponent(clientId):"")+(before?"&before="+before:""));
    if(!valid())return;
    content.replaceChildren();
    if(!result.items.length)content.append(label("small","История пуста."));
    for(const item of result.items){
      const timestamp=new Date(item.submittedAt).toLocaleString("ru-RU",{timeZone:result.timezone||data.timezone,day:"2-digit",month:"2-digit",year:"numeric",hour:"2-digit",minute:"2-digit"});
      const card=label("div","","form-card");
      card.append(label("strong","Версия "+item.revision),label("small",timestamp+" · "+(result.timezone||data.timezone)),requestSummary(item));content.append(card);
    }
    if(result.next)content.append(actionButton("Более ранние версии",()=>changePage(result.next),"text-button"));
    if(before)content.append(actionButton("К последним версиям",()=>changePage(null),"text-button"));
  }
  async function changePage(cursor){
    before=cursor;
    try{await load();}catch(e){closeRequestHistory();throw e;}
  }
  const button=actionButton("История заявки",async()=>{
    if(opened){closeRequestHistory();return;}
    closeRequestHistory();opened=true;requestHistoryOpen={clear};button.textContent="Скрыть историю";
    try{await load();}catch(e){closeRequestHistory();throw e;}
  },"text-button");
  panel.append(button,content);return panel;
}
function renderRequests(){
  closeRequestHistory();
  const data=requestData, body=el("requests-body");body.replaceChildren();
  el("requests-week").textContent=displayDate(data.week,{day:"numeric",month:"short"})+" — "+displayDate(shiftDay(data.week,6),{day:"numeric",month:"short",year:"numeric"});
  el("requests-zone").textContent=data.role==="trainer"?"":data.timezone;
  el("requests-refresh").hidden=data.role==="trainer";
  el("requests-state").textContent=data.state==="open"?"Сбор открыт":data.state==="closed"?"Сбор завершён":"Сбор не открыт";
  el("requests-state").dataset.state=data.state;
  if(data.role==="trainer"){
    const monday=mondayOf(new Date().toLocaleDateString("sv-SE",{timeZone:data.timezone}));
    const weeks=label("div","","request-weeks kit-segments");
    weeks.setAttribute("role","group");weeks.setAttribute("aria-label","Неделя");
    weeks.dataset.count="2";weeks.dataset.selected=String([monday,shiftDay(monday,7)].indexOf(data.week));
    ["Эта неделя","Следующая"].forEach((caption,i)=>{
      const week=shiftDay(monday,i*7),selected=week===data.week,button=actionButton(caption,()=>{if(!selected)return loadRequests(week);});
      button.setAttribute("aria-pressed",String(selected));button.disabled=Boolean(offlineSnapshot);weeks.append(button);
    });
    body.append(weeks);
    if(data.state==="not_open"){
      if(data.canOpen)body.append(actionButton("Открыть сбор заявок",async()=>{await api(requestPath()+"/open",{week:data.week});await loadRequests(data.week);},"primary"));
      else body.append(label("p",data.configured?"Выбери текущую или будущую неделю.":"Сначала настрой рабочий график.","calendar-empty"));
      return;
    }
    const total=data.clients.filter(c=>!c.excluded).length,answered=data.clients.filter(c=>c.response).length;
    const diary=async()=>{await loadCalendar(data.week);};
    let container=body;
    if(data.draft){
      el("requests-state").textContent=data.publication?.state==="published"?"Неделя утверждена":"Расписание составлено";
      body.append(navigationRow("Перейти в дневник",diary));
      const section=label("div","","request-details"),content=label("div","","request-answer-clip");
      container=label("div","","request-answer-content");
      const button=label("button","Показать ответы · "+answered+" из "+total,"request-answer-toggle");button.type="button";button.setAttribute("aria-expanded","false");
      let expanded=false;
      button.addEventListener("click",()=>{expanded=!expanded;button.setAttribute("aria-expanded",String(expanded));button.textContent=expanded?"Свернуть ответы":"Показать ответы · "+answered+" из "+total;content.inert=!expanded;});
      content.inert=true;content.append(container);section.append(button,content);body.append(section);
    }else{
      const progress=label("div","","form-card"),percent=total?Math.round(answered*100/total):0;
      const track=label("div","","request-track"),fill=label("div","");
      fill.style.width=percent+"%";track.append(fill);
      progress.append(label("strong","Ответили "+answered+" из "+total+" · "+percent+"%"),track);
      const ready=data.state==="closed"||answered===total;
      if(!ready)progress.append(label("small","Дождись ответа или исключи клиента из этой недели."));
      const generate=actionButton("Составить расписание",async()=>{
        const result=await api("/groups/"+currentGroup.id+"/schedule/generate",{week:data.week,revision:0,finishCollection:true,capacity:3,personalDays:[],windowDuration:60});
        data.state="closed";data.draft=result.draft;renderRequests();await diary();
      },"primary");
      generate.disabled=!ready||Boolean(offlineSnapshot);progress.append(generate);body.append(progress);
    }
    for(const c of data.clients){
      const card=label("div","","form-card");
      card.append(label("strong",c.name,c.excluded?"":c.response?"reply-yes":"reply-no"),c.excluded?label("small","Исключён из этой недели"):requestSummary(c.response));
      if(data.state==="open"&&!c.response){
        if((c.canRemind||c.reminderId)&&!c.excluded)card.append(actionButton(c.reminderId?"Уведомить повторно":"Уведомить",async()=>{
          const result=await api(requestPath()+"/remind",{week:data.week,clientId:c.id,previousReminderId:c.reminderId||undefined});
          await loadRequests(data.week);reqNote(result.queued?"Напоминание создано.":"Напоминание уже не требуется.");
        },"primary"));
        card.append(actionButton(c.excluded?"Вернуть в неделю":"Исключить из недели",async()=>{
          await api(requestPath()+"/exclude",{week:data.week,clientId:c.id,excluded:!c.excluded});await loadRequests(data.week);
        }));
      }
      container.append(card);
    }
    return;
  }
  renderClientRequest(data,body,false);
}
async function refreshClientRequest(data){
  if(offlineSnapshot||activeView!=="calendar"||calendarData?.week!==data.week)return;
  await diaryRequests(calendarData,false);
  renderCalendar(false);
}
function renderClientRequest(data,body,inline){
  function redraw(){
    const initial=requestData.response;
    const changed=requestSkip!==Boolean(initial?.noTraining)||(!requestSkip&&data.days.some(({date})=>
      (requestChoices[date]||[]).join()!==(initial?.selections[date]||[]).join()));
    reqDirty(changed);
    reqNote("");
    if(inline)renderCalendar(false);else renderRequests();
  }
  if(inline&&data.state!=="open")body.append(label("h2","Заявка на неделю"));
  if(data.state!=="open"){
    body.append(label("p",data.state==="closed"?"Приём заявок завершён.":"Тренер ещё не открыл сбор на эту неделю.","calendar-empty"));
    if(data.response)body.append(requestSummary(data.response),requestHistoryPanel(data,null,data.response));
    return;
  }
  body.append(label("p",trainingLabel(data.trainingType)+" тренировка · "+data.duration+" мин · "+data.timezone,"hint"));
  body.append(label("p","Выбери удобное время. Несколько вариантов в день — одна тренировка.","hint"));
  const skip=label("label","","day-toggle switch-row");const input=document.createElement("input");input.type="checkbox";input.setAttribute("role","switch");input.checked=requestSkip;input.disabled=Boolean(offlineSnapshot);
  input.addEventListener("change",()=>{if(offlineSnapshot||busy){input.checked=requestSkip;return;}requestSkip=input.checked;redraw();});
  skip.append(label("strong","Не тренируюсь на этой неделе"),input);body.append(skip);
  if(!requestSkip){
    if(!inline){
    const week=label("div","","week-days");
    data.days.forEach((d,i)=>{
      const b=label("button","","week-day");b.type="button";b.classList.toggle("selected",d.date===requestDay);b.setAttribute("aria-pressed",String(d.date===requestDay));
      b.append(label("small",shortDays[i]),label("strong",String(Number(d.date.slice(-2)))));
      if(requestChoices[d.date]?.length)b.append(label("small","✓"));
      b.addEventListener("click",()=>{if(!busy){requestDay=d.date;redraw();}});week.append(b);
    });body.append(week);
    }
    const day=data.days.find(d=>d.date===requestDay);
    if(!day){body.append(label("p","Нет доступных вариантов."));return;}
    body.append(label("strong",displayDate(day.date,{weekday:"long",day:"numeric",month:"long"})));
    const times=label("div","","request-slots"), chosen=requestChoices[day.date]||[];
    const available=new Set(day.slots.map(s=>s.start));
    const all=[...new Set([...available,...chosen])].sort();
    for(const t of all){
      const checked=chosen.includes(t), outdated=!available.has(t);
      const b=label("button",t+(outdated?" · убрать":""),"request-slot");b.type="button";b.disabled=Boolean(offlineSnapshot);b.classList.toggle("selected",checked);b.classList.toggle("outdated",outdated);b.setAttribute("aria-pressed",String(checked));
      b.addEventListener("click",()=>{if(busy||offlineSnapshot)return;const set=new Set(requestChoices[day.date]||[]);if(set.has(t))set.delete(t);else if(!outdated)set.add(t);requestChoices[day.date]=[...set].sort();redraw();});times.append(b);
    }
    if(!all.length)body.append(label("p","Нет доступных вариантов.","calendar-empty"));else body.append(times);
    const count=Object.values(requestChoices).filter(v=>v.length).length;
    body.append(label("p","Выбрано дней: "+count,"hint"));
  }
  if(!inline&&data.response&&!requestDirty)body.append(requestHistoryPanel(data,null,data.response));
  if(data.response&&!requestDirty)body.append(label("p","Заявка отправлена. Можно изменить до закрытия сбора.","hint"));
  if(inline&&!requestDirty)return;
  const submit=actionButton(data.response?"Сохранить изменения":"Отправить заявку",async()=>{
    const result=await api(requestPath()+"/submit",{week:data.week,revision:data.response?.revision||0,noTraining:requestSkip,selections:requestSkip?{}:requestChoices});
    if(inline){
      readResponse({...data,response:result.response});redraw();
      await refreshClientRequest(data);
    }else await loadRequests(data.week);
    reqNote("Заявка сохранена.");
  },"primary");
  submit.disabled=Boolean(offlineSnapshot)||!requestDirty||(!requestSkip&&!Object.values(requestChoices).some(v=>v.length));
  body.append(submit);
  if(requestDirty)body.append(actionButton("Отменить изменения",()=>{
    readResponse(data);redraw();
    if(inline)return refreshClientRequest(data);
    if(!offlineSnapshot)return loadRequests(data.week);
  },"text-button",true));
}
el("requests-prev").addEventListener("click",()=>{if(!requestDirty)run(()=>loadRequests(shiftDay(requestData.week,-7)),el("requests-prev"));});
el("requests-next").addEventListener("click",()=>{if(!requestDirty)run(()=>loadRequests(shiftDay(requestData.week,7)),el("requests-next"));});
el("requests-refresh").addEventListener("click",()=>{if(!requestDirty)run(()=>loadRequests(requestData.week),el("requests-refresh"));});

// In-app notification history is live, account-scoped and never cached offline.
let notificationsPage=null,notificationBefore=0,notificationCount=0,chatUnread={};
function badgeValue(n){return n>99?"99+":String(n);}
function renderChatUnread(){
  const total=Object.values(chatUnread).reduce((a,b)=>a+b,0);
  const badge=el("chat-dock-badge");
  badge.hidden=!total;badge.textContent=total?badgeValue(total):"";
  el("chat-open").setAttribute("aria-label",total?"Чат: "+total+" непрочитанных сообщений":"Чат");
  for(const node of document.querySelectorAll("[data-chat-group]")){
    const count=chatUnread[node.dataset.chatGroup]||0;
    node.hidden=!count;node.textContent=count?badgeValue(count):"";
  }
}
function setChatUnread(values){
  chatUnread=Object.fromEntries(Object.entries(values||{}).filter(([id,count])=>
    groups.some(g=>g.id===id)&&Number.isSafeInteger(count)&&count>0));
  renderChatUnread();
}
function updateChatUnread(id,count){setChatUnread({...chatUnread,[id]:count});}
function setNotificationCount(count){
  notificationCount=Number.isSafeInteger(count)&&count>0?count:0;
  const badge=el("notifications-badge");
  badge.hidden=!notificationCount;badge.textContent=notificationCount>99?"99+":String(notificationCount);
  el("notifications-open").setAttribute("aria-label",notificationCount?"Уведомления: "+notificationCount+" непрочитанных":"Уведомления");
}
function closeNotifications(){
  const dialog=el("notifications-dialog");
  if(dialog.open)dialog.close();
  notificationsPage=null;notificationBefore=0;el("notifications-list").replaceChildren();el("notifications-note").textContent="";
}
function noticeText(n){
  const week=numericDate(n.week);
  const local=(date,start)=>date?numericDate(date)+" "+(start||""):"";
  const d=n.data||{};
  const zone=d.timezone==="Asia/Chita"?"по Чите":d.timezone;
  const time=local(d.date,d.start)+(zone?" · "+zone:"");
  switch(n.kind){
    case "chat_message":return ["Новое сообщение","Открой чат группы."];
    case "requests_reminder":return ["Напоминание о заявке","Неделя с "+week+". Выбери удобное время или отметь, что не тренируешься."];
    case "requests_open":return ["Открыт сбор заявок","Неделя с "+week+". Можно выбрать удобное время."];
    case "requests_closed":return ["Сбор заявок завершён","Неделя с "+week];
    case "schedule_published":return ["Расписание утверждено","Неделя с "+week+". Проверь свои тренировки в календаре."];
    case "schedule_withdrawn":return ["Неделя возвращена в черновик","Неделя с "+week+". Расписание будет уточнено."];
    case "session_moved":return ["Тренировка перенесена","Было "+local(d.previousDate,d.previousStart)+"\nТеперь "+time];
    case "session_reminder":return ["Скоро тренировка",time];
    case "session_cancelled":return ["Тренировка отменена",time];
    case "session_removed":return ["Ты снят с тренировки",time];
    case "session_added":return ["Тебе назначена тренировка",time];
    case "session_members_changed":return ["Состав тренировки изменён",time];
    default:return ["Обновление","Проверь календарь."];
  }
}
function renderNotifications(){
  const list=el("notifications-list"),page=notificationsPage;
  list.replaceChildren();
  el("notifications-latest").hidden=!notificationBefore;
  el("notifications-older").hidden=!page?.hasOlder;
  el("notifications-clear").hidden=!page?.notifications.length||Boolean(notificationBefore);
  el("notifications-read").hidden=!page?.notifications.length||!page?.unread||Boolean(notificationBefore);
  el("notifications-note").textContent=notificationBefore?"Ранее":page?.unread?"Непрочитанных: "+page.unread:page?.notifications.length?"Все прочитаны":"";
  if(!page){list.append(label("p","Загрузка…","hint"));return;}
  if(!page.notifications.length)list.append(label("p","Пока нет уведомлений.","hint"));
  for(const n of page.notifications){
    const row=label("article","","notification-row"+(n.read?"":" notification-new"));
    const [title,body]=noticeText(n);
    row.append(label("strong",title),label("p",body),label("small",n.groupName),label("time",new Date(n.createdAt).toLocaleString("ru-RU",{day:"2-digit",month:"2-digit",year:"numeric",hour:"2-digit",minute:"2-digit"})));
    if(!n.read)row.setAttribute("aria-label","Непрочитанное уведомление");
    list.append(row);
  }
}
async function loadNotifications(before=0){
  if(offlineSnapshot||!account)return;
  const uid=account.id;
  const data=await api("/notifications?excludeChat=true"+(before?"&before="+before:""));
  if(account?.id!==uid||offlineSnapshot||!el("notifications-dialog").open)return;
  if(before!==notificationBefore)el("notifications-list").scrollTop=0;
  notificationsPage=data;notificationBefore=before;setNotificationCount(data.unread);setChatUnread(data.chatUnread);renderNotifications();
}
async function notificationPoll(){
  if(!navReady||busy||offlineSnapshot||document.visibilityState==="hidden"||!account)return;
  const uid=account.id;busy=true;
  try{
    if(el("notifications-dialog").open)await loadNotifications(notificationBefore);
    else{
      const data=await api("/notifications?summary=true&excludeChat=true");
      if(account?.id===uid&&!offlineSnapshot&&document.visibilityState!=="hidden"){
        setNotificationCount(data.unread);setChatUnread(data.chatUnread);
      }
      // A failure in the separate support API must not erase the group/chat counters.
      if(account?.id===uid&&account.canCreateGroup&&activeView==="profile"){
        try{
          const support=await api("/support-unread");
          if(account?.id===uid&&!offlineSnapshot)supportBadge(support.unread);
        }catch(error){
          if(error.status===401)throw error;
          supportBadge(0);
        }
      }
    }
  }catch(error){
    closeNotifications();setNotificationCount(0);setChatUnread({});
    if(error.status===401){closePayments();account=null;groups=[];currentGroup=null;show("login");}
    else if(isNetworkError(error))await enterOffline();
  }finally{busy=false;updateShell();}
}
el("notifications-open").addEventListener("click",()=>{
  if(busy||offlineSnapshot||!account)return;
  notificationsPage=null;notificationBefore=0;renderNotifications();
  openOverlay(el("notifications-dialog"));run(()=>loadNotifications());
});
el("notifications-close").addEventListener("click",closeNotifications);
el("notifications-dialog").addEventListener("close",()=>{notificationsPage=null;notificationBefore=0;el("notifications-list").replaceChildren();});
el("notifications-latest").addEventListener("click",()=>{if(!busy)run(()=>loadNotifications());});
el("notifications-older").addEventListener("click",()=>{if(!busy&&notificationsPage?.hasOlder)run(()=>loadNotifications(notificationsPage.notifications.at(-1).id));});
el("notifications-clear").addEventListener("click",()=>{
  if(busy||offlineSnapshot||!notificationsPage?.notifications.length||notificationBefore)return;
  const id=notificationsPage.notifications[0].id;
  run(async()=>{
    if(!await confirmAction("Очистить уведомления?","История исчезнет на всех устройствах этого аккаунта. Сообщения чата останутся.","Очистить")||!el("notifications-dialog").open)return;
    await api("/notifications/clear",{id});
    await loadNotifications();
  });
});
el("notifications-read").addEventListener("click",()=>{
  if(busy||offlineSnapshot||!notificationsPage?.notifications.length||notificationBefore)return;
  const id=notificationsPage.notifications[0].id;
  run(async()=>{await api("/notifications/read",{id,excludeChat:true});await loadNotifications();});
});
setInterval(notificationPoll,15000);
// Text chat is kept only in the active view's memory, not in the offline store.
let chatPage=null,chatBefore=0,chatNonce=null,chatNonceText="",chatReplyId=null,chatPhotoPending=null,chatPhotoId=null,chatWaitController=null,chatWaitRetryAt=0;
const chatImages=new Map();
function detachChatPhoto(){
  chatPhotoPending=null;el("chat-photo-file").value="";el("chat-attachment").hidden=true;
  el("chat-preview").removeAttribute("src");
}
let chatBase=null;
function sizeChat(){
  if(activeView!=="chat")return;
  const list=el("chat-messages"),bottom=list.scrollHeight-list.scrollTop-list.clientHeight<48;
  const viewport=window.visualViewport;
  // Safari scrolls the visual viewport as well as shrinking it for the keyboard.
  const height=viewport?.scale===1?viewport.height:innerHeight;
  const top=viewport?.scale===1?viewport.offsetTop:0;
  const focused=document.activeElement===el("chat-text");
  if(!chatBase||chatBase.width!==innerWidth||(!focused&&height>=innerHeight-1))
    chatBase={height:innerHeight,width:innerWidth};
  const keyboard=(focused&&navigator.maxTouchPoints>0)||Math.max(chatBase.height,innerHeight)-height>100;
  document.body.classList.toggle("chat-typing",keyboard);
  document.body.classList.toggle("chat-short",keyboard&&height<360);
  document.body.style.setProperty("--chat-height",height+"px");
  document.body.style.setProperty("--chat-top",top+"px");
  el("chat").style.setProperty("--composer-height",el("chat-form").offsetHeight+"px");
  const topPanel=el("chat").querySelector(".chat-top");
  if(topPanel)el("chat").style.setProperty("--chat-heading-height",(topPanel.offsetHeight||0)+"px");
  const brandPanel=el("content-scroll").querySelector(".frosted-header");
  el("chat").style.setProperty("--chat-brand-height",(brandPanel?.offsetHeight||0)+"px");
  if(bottom)list.scrollTop=list.scrollHeight;
}
if(typeof ResizeObserver!=="undefined")new ResizeObserver(sizeChat).observe(el("chat-form"));
window.visualViewport?.addEventListener("resize",sizeChat);
window.visualViewport?.addEventListener("scroll",sizeChat);
el("chat-text").addEventListener("focus",sizeChat);
el("chat-text").addEventListener("blur",()=>setTimeout(sizeChat,100));
function clearChat(){
  document.body.classList.toggle("chat-typing",false);
  document.body.classList.toggle("chat-short",false);
  if(el("chat-menu").open)el("chat-menu").close();
  detachChatPhoto();chatImages.clear();chatBase=null;
  el("chat-menu").replaceChildren();el("chat-text").style.height="";
  chatWaitController?.abort();chatWaitController=null;chatWaitRetryAt=0;
  chatPage=null;chatBefore=0;chatNonce=null;chatNonceText="";chatReplyId=null;renderChatReply();renderChatPin(null);
  el("chat-messages").replaceChildren();el("chat-text").value="";el("chat-note").textContent="";chatPhotoPending=null;el("chat-photo-file").value="";closeChatPhoto();
}
function chatQuote(q){
  const quote=label("div","","chat-quote");
  if(q.available===false)quote.append(label("span","Сообщение недоступно"));
  else quote.append(label("strong",q.author),label("span",q.text?.slice(0,160)||"Фото"));
  return quote;
}
function renderChatReply(){
  const box=el("chat-reply");box.replaceChildren();box.hidden=true;
  const target=chatPage?.messages.find(m=>m.id===chatReplyId&&!m.removed);
  if(!target||offlineSnapshot){chatReplyId=null;return;}
  box.hidden=false;box.append(chatQuote(target));
  const cancel=label("button","×","chat-close");cancel.type="button";cancel.setAttribute("aria-label","Отменить ответ");
  cancel.addEventListener("click",()=>{if(!busy){chatReplyId=null;renderChatReply();}});box.append(cancel);
}
function replyChat(m){
  if(busy||offlineSnapshot||!chatPage?.messages.some(item=>item.id===m.id&&!item.removed))return;
  const list=el("chat-messages"),bottom=list.scrollHeight-list.scrollTop-list.clientHeight<48;
  chatReplyId=m.id;renderChatReply();el("chat-text").focus?.();
  if(bottom)list.scrollTop=list.scrollHeight;
}
function chatActions(row,m){
  const menu=el("chat-menu"),gid=currentGroup.id;
  let timer=null,down=null;
  function reset(){
    clearTimeout(timer);down=null;row.style.transform="";row.classList.toggle("reply-ready",false);
  }
  function open(){
    reset();
    if(busy||offlineSnapshot||menu.open||gid!==currentGroup?.id||activeView!=="chat")return;
    const data=chatPage;
    if(!data?.messages.some(item=>item.id===m.id&&!item.removed))return;
    menu.replaceChildren();
    function action(parent,title,fn,cls=""){
      const b=label("button",title,cls);b.type="button";
      b.addEventListener("click",()=>{
        if(busy||offlineSnapshot||gid!==currentGroup?.id)return;
        menu.close();fn(b);
      });parent.append(b);return b;
    }
    const mine=m.reactions?.find(r=>r.mine)?.kind,strip=label("div","","emoji-strip");
    for(const [kind,emoji,name] of chatReactions){
      const b=action(strip,emoji,btn=>run(()=>chatMutation("reaction",{id:m.id,reaction:mine===kind?null:kind}),btn));
      b.setAttribute("aria-label",name);b.setAttribute("aria-pressed",String(mine===kind));
    }
    menu.append(strip);
    action(menu,"Ответить",()=>replyChat(m));
    if(data.canModerate){
      const pinned=data.pinned?.id===m.id;
      action(menu,pinned?"Открепить":"Закрепить",async btn=>{
        if(await confirmNotice(pinned?"Открепить сообщение?":data.pinned?"Заменить закреплённое сообщение?":"Закрепить сообщение для всей группы?"))
          run(()=>chatMutation("pin",{id:pinned?null:m.id,expectedId:data.pinned?.id??null}),btn);
      },"pin");
      action(menu,"Удалить",async btn=>{
        if(await confirmNotice("Удалить сообщение из группового чата?"))run(()=>chatMutation("remove",{id:m.id}),btn);
      },"remove");
    }
    openOverlay(menu,row);hapticTick();
  }
  row.tabIndex=0;
  row.addEventListener("contextmenu",e=>{e.preventDefault();open();});
  row.addEventListener("keydown",e=>{if(e.target===row&&(e.key==="Enter"||e.key===" ")){e.preventDefault();open();}});
  row.addEventListener("pointerdown",e=>{
    if(e.button!==0||e.target.closest("button"))return;
    reset();down={x:e.clientX,y:e.clientY,id:e.pointerId};
    timer=setTimeout(open,470);
  });
  row.addEventListener("pointermove",e=>{
    if(!down||down.id!==e.pointerId)return;
    const dx=e.clientX-down.x,dy=Math.abs(e.clientY-down.y);
    if(Math.abs(dx)+dy>8)clearTimeout(timer);
    if(dy>10&&dy>Math.abs(dx)){reset();return;}
    if(dx>8)row.setPointerCapture?.(e.pointerId);
    row.style.transform="translateX("+Math.max(0,Math.min(68,dx))+"px)";
    if(dx>=52&&!down.ticked){down.ticked=true;hapticTick();}
    row.classList.toggle("reply-ready",dx>=52);
  });
  row.addEventListener("pointercancel",reset);
  row.addEventListener("pointerup",e=>{
    if(!down||down.id!==e.pointerId)return;
    const dx=e.clientX-down.x,ok=dx>=52&&dx>Math.abs(e.clientY-down.y);
    reset();if(ok)replyChat(m);
  });
}
const chatReactions=[["like","👍","Нравится"],["heart","❤️","Сердце"],["fire","🔥","Огонь"],["laugh","😂","Смех"],["clap","👏","Аплодисменты"]];
function reactionControls(m){
  const box=label("div","","chat-reactions"),mine=m.reactions?.find(r=>r.mine)?.kind||"";
  const counts=new Map((m.reactions||[]).map(r=>[r.kind,r.count]));
  for(const [kind,emoji,name] of chatReactions){
    if(!counts.has(kind))continue;
    const chip=label("button",emoji+" "+counts.get(kind),"chat-reaction-chip");chip.type="button";chip.setAttribute("aria-pressed",String(mine===kind));chip.setAttribute("aria-label",name+": "+counts.get(kind));
    chip.addEventListener("click",()=>{if(!busy&&!offlineSnapshot)run(()=>chatMutation("reaction",{id:m.id,reaction:mine===kind?null:kind}),chip);});box.append(chip);
  }
  return box;
}
function closeChatPhoto(){
  chatPhotoId=null;
  const box=el("chat-photo-view");
  if(box.open)box.close();
  box.replaceChildren();box.hidden=true;
}
el("chat-photo-view").addEventListener("cancel",e=>{e.preventDefault();closeChatPhoto();});
async function viewChatPhoto(mid){
  const gid=currentGroup?.id,uid=account?.id;
  if(!gid||offlineSnapshot||activeView!=="chat")return;
  closeChatPhoto();
  const result=await api("/groups/"+encodeURIComponent(gid)+"/chat/photo?id="+mid);
  if(currentGroup?.id!==gid||account?.id!==uid||offlineSnapshot||activeView!=="chat")return;
  if(typeof result.jpeg!=="string"||result.jpeg.length>699052||!/^[A-Za-z0-9+/]+={0,2}$/.test(result.jpeg))throw Error("Некорректная фотография.");
  const box=el("chat-photo-view"),img=document.createElement("img");img.alt="Фотография из группового чата";img.src="data:image/jpeg;base64,"+result.jpeg;
  const file=new File([Uint8Array.from(atob(result.jpeg),c=>c.charCodeAt(0))],"TrenDay-"+mid+".jpg",{type:"image/jpeg"});
  const controls=label("div","","photo-controls");
  function control(title,icon,fn){
    const button=label("button","","photo-control photo-"+icon);
    button.type="button";button.title=title;button.setAttribute("aria-label",title);
    button.addEventListener("click",fn);
    return button;
  }
  const close=control("Закрыть фото","close",closeChatPhoto);
  const save=control("Сохранить фото","save",()=>{
    const link=document.createElement("a");
    link.href=img.src;link.download=file.name;
    box.append(link);link.click();link.remove();
  });
  controls.append(save);
  const data={files:[file]};
  const status=label("span","","photo-status");status.setAttribute("role","status");
  if(navigator.share&&navigator.canShare?.(data)){
    controls.append(control("Поделиться","share",async()=>{
      status.textContent="";
      try{await navigator.share(data);}
      catch(error){if(error.name!=="AbortError")status.textContent="Не удалось поделиться. Сохраните фото на устройство.";}
    }));
  }
  box.append(img,close,controls,status);box.hidden=false;chatPhotoId=mid;openOverlay(box);
}
function photoButton(mid){
  const gid=currentGroup.id,uid=account.id;
  const img=document.createElement("img");img.alt="Фото";img.className="chat-image";img.draggable=false;
  img.tabIndex=0;img.setAttribute("role","button");
  const open=()=>{if(!busy&&!el("chat-menu").open&&currentGroup?.id===gid&&account?.id===uid)run(()=>viewChatPhoto(mid));};
  img.addEventListener("click",open);
  img.addEventListener("keydown",event=>{if(event.key==="Enter")open();});
  async function load(){
    if(!img.isConnected||currentGroup?.id!==gid||account?.id!==uid||offlineSnapshot)return;
    const key=uid+"/"+gid+"/"+mid;
    let pending=chatImages.get(key);
    if(!pending){
      pending=api("/groups/"+encodeURIComponent(gid)+"/chat/photo?id="+mid);
      chatImages.set(key,pending);
      if(chatImages.size>20)chatImages.delete(chatImages.keys().next().value);
    }
    try{
      const data=await pending;
      if(!img.isConnected||currentGroup?.id!==gid||account?.id!==uid||offlineSnapshot)return;
      if(typeof data.jpeg!=="string"||data.jpeg.length>699052||!/^[A-Za-z0-9+/]+={0,2}$/.test(data.jpeg))throw Error();
      img.src="data:image/jpeg;base64,"+data.jpeg;
    }catch{chatImages.delete(key);img.alt="Фото недоступно";}
  }
  if(typeof IntersectionObserver!=="undefined"){
    const observer=new IntersectionObserver(entries=>{
      if(entries.some(entry=>entry.isIntersecting)){observer.disconnect();load();}
    },{rootMargin:"200px"});
    observer.observe(img);
  }else setTimeout(load,0);
  return img;
}
async function prepareChatPhoto(file){
  if(!file||file.size<1||file.size>15*1024*1024)throw Error("Выбери изображение до 15 МБ.");
  const url=URL.createObjectURL(file);
  try{
    const img=new Image();await new Promise((resolve,reject)=>{img.onload=resolve;img.onerror=()=>reject(Error("Формат фотографии не поддерживается."));img.src=url;});
    if(!img.naturalWidth||!img.naturalHeight||img.naturalWidth*img.naturalHeight>50000000)throw Error("Слишком большое разрешение.");
    const scale=Math.min(1,1280/Math.max(img.naturalWidth,img.naturalHeight)),canvas=document.createElement("canvas");
    canvas.width=Math.max(1,Math.round(img.naturalWidth*scale));canvas.height=Math.max(1,Math.round(img.naturalHeight*scale));
    const ctx=canvas.getContext("2d");if(!ctx)throw Error("Не удалось обработать фото.");
    ctx.fillStyle="#ffffff";ctx.fillRect(0,0,canvas.width,canvas.height);ctx.drawImage(img,0,0,canvas.width,canvas.height);
    for(const quality of [.82,.7,.55,.4]){
      const jpeg=canvas.toDataURL("image/jpeg",quality).split(",")[1];if(jpeg&&jpeg.length<=699048)return jpeg;
    }
    throw Error("Не удалось уменьшить фотографию.");
  }finally{URL.revokeObjectURL(url);}
}
el("chat-photo-file").addEventListener("click",e=>{if(busy)e.preventDefault();});
el("chat-text").addEventListener("input",()=>{
  const list=el("chat-messages"),bottom=list.scrollHeight-list.scrollTop-list.clientHeight<48;
  const field=el("chat-text");field.style.height="auto";field.style.height=Math.min(field.scrollHeight,116)+"px";
  if(bottom)list.scrollTop=list.scrollHeight;
});
el("chat-detach").addEventListener("click",()=>{if(!busy)detachChatPhoto();});
el("chat-photo-file").addEventListener("change",async()=>{
  const file=el("chat-photo-file").files?.[0];
  if(!file||offlineSnapshot||activeView!=="chat"||!currentGroup)return;
  detachChatPhoto();
  const draft={gid:currentGroup.id,uid:account.id,id:crypto.randomUUID()};
  chatPhotoPending=draft;el("chat-note").textContent="Подготовка фото…";
  try{
    const jpeg=await prepareChatPhoto(file);
    if(chatPhotoPending!==draft||currentGroup?.id!==draft.gid||account?.id!==draft.uid||offlineSnapshot)return;
    draft.jpeg=jpeg;
    el("chat-preview").src="data:image/jpeg;base64,"+jpeg;
    el("chat-attachment").hidden=false;el("chat-note").textContent="";
  }catch(e){if(chatPhotoPending===draft){detachChatPhoto();el("chat-note").textContent=e.message;}}
});
function renderChatPin(data){
  const box=el("chat-pinned");box.replaceChildren();box.hidden=true;
  const pin=data?.pinned;
  if(!pin)return;
  box.hidden=false;box.append(label("strong","Закреплённое сообщение"),label("p",pin.author,"hint"),label("p",pin.text,"chat-content"));
  if(pin.hasPhoto)box.append(photoButton(pin.id));
  if(data.canModerate){
    const unpin=label("button","Открепить","text-button");unpin.type="button";
    unpin.addEventListener("click",async()=>{if(!busy&&!offlineSnapshot&&await confirmNotice("Открепить сообщение?"))run(()=>chatMutation("pin",{id:null,expectedId:pin.id}),unpin);});box.append(unpin);
  }
}
function chatReceipt(state){
  const title=({sending:"Отправляется",delivered:"Доставлено всем",read:"Все прочитали"})[state]||"Отправлено";
  const mark=label("span","","chat-receipt "+(state||"sent"));
  mark.title=title;mark.setAttribute("role","img");mark.setAttribute("aria-label",title);
  return mark;
}
function renderChat(){
  renderChatReply();
  const local=Boolean(offlineSnapshot),data=local?null:chatPage;
  renderChatPin(data);
  if(chatPhotoId!==null&&(!data||(!data.messages.some(m=>m.id===chatPhotoId&&m.hasPhoto&&!m.removed)&&!(data.pinned?.id===chatPhotoId&&data.pinned.hasPhoto))))closeChatPhoto();
  el("chat-photo-file").disabled=local||!data;
  el("chat-group").textContent=currentGroup?.name||"";
  el("chat-text").disabled=local||!data;
  el("chat-send").disabled=local||!data;
  el("chat-form").hidden=local||!data;
  el("chat-older").hidden=!data?.hasOlder;
  el("chat-latest").hidden=!chatBefore||local;

  const list=el("chat-messages");
  const atBottom=list.scrollHeight-list.scrollTop-list.clientHeight<48;
  list.replaceChildren();
  if(local){list.append(label("p","Чат доступен после восстановления соединения.","hint"));return;}
  if(!data){list.append(label("p","Не удалось загрузить чат.","hint"));return;}
  if(!data.messages.length)list.append(label("p","Пока нет сообщений.","hint"));
  for(const m of data.messages){
    const row=label("article","","chat-message"+(m.mine?" chat-own":""));
    row.append(label("strong",m.author));
    if(m.replyTo&&!m.removed)row.append(chatQuote(m.replyTo));
    if(m.removed)chatImages.delete(account.id+"/"+currentGroup.id+"/"+m.id);
    if(m.hasPhoto&&!m.removed)row.append(photoButton(m.id));
    if(m.removed||!m.hasPhoto||m.text!=="Фотография")row.append(label("p",m.removed?"Сообщение удалено":m.text,m.removed?"hint":"chat-content"));
    const meta=label("div","","chat-meta");
    if(!m.removed&&m.reactions?.length)meta.append(reactionControls(m));
    meta.append(label("small",new Date(m.createdAt).toLocaleString("ru-RU",{day:"2-digit",month:"2-digit",year:"numeric",hour:"2-digit",minute:"2-digit"})));
    if(m.mine&&!m.removed)meta.append(chatReceipt(data.receipts?.[m.id]));
    row.append(meta);if(!m.removed)chatActions(row,m);list.append(row);
  }
  if(!chatBefore&&atBottom)list.scrollTop=list.scrollHeight;
  el("chat-note").textContent=data.unread?"Непрочитанных: "+data.unread:"";
}
let chatReading=null;
async function markChatRead(data){
  const list=el("chat-messages"),id=currentGroup?.id,uid=account?.id;
  if(!id||chatReading===data||activeView!=="chat"||chatPage!==data||chatBefore||!data?.unread||offlineSnapshot||
      document.visibilityState==="hidden"||list.scrollHeight-list.scrollTop-list.clientHeight>48)return;
  const seen=data.messages[data.messages.length-1]?.id;
  if(!seen)return;
  chatReading=data;
  try{
    const read=await api("/groups/"+encodeURIComponent(id)+"/chat/read",{id:seen});
    if(currentGroup?.id===id&&account?.id===uid&&activeView==="chat"&&chatPage===data){
      chatPage={...data,...read};updateChatUnread(id,read.unread);el("chat-note").textContent=read.unread?"Непрочитанных: "+read.unread:"";
    }
  }finally{if(chatReading===data)chatReading=null;}
}
el("chat-messages").addEventListener("scroll",()=>{markChatRead(chatPage).catch(()=>{});});
async function loadChat(before=0,navigate=true){
  if(offlineSnapshot&&!offlineChecking){clearChat();renderChat();if(navigate)await show("chat");return;}
  const id=currentGroup?.id,uid=account?.id;
  if(!id||!uid)return;
  try{
    const data=await api("/groups/"+encodeURIComponent(id)+"/chat"+(before?"?before="+before:""));
    if(currentGroup?.id!==id||account?.id!==uid)return;
    const list=el("chat-messages");
    const follow=navigate||chatBefore!==before||list.scrollHeight-list.scrollTop-list.clientHeight<48;
    chatBefore=before;chatPage=data;updateChatUnread(id,data.unread);renderChat();
    if(navigate)await show("chat");
    sizeChat();
    if(follow&&!before)list.scrollTop=list.scrollHeight;
    if(activeView==="chat"&&data.messages.length&&data.unread){
      if(!before&&follow&&document.visibilityState!=="hidden")await markChatRead(data);
      else{
        const ids=data.messages.filter(m=>!m.mine&&!m.removed).map(m=>m.id);
        if(ids.length)await api("/groups/"+encodeURIComponent(id)+"/chat/read",{id:ids[ids.length-1],ids,deliveredOnly:true});
      }
    }
  }catch(error){
    if([401,403,404].includes(error.status)){
      updateChatUnread(id,0);clearChat();renderChat();
      if(error.status===404){currentGroup=null;await refreshMe();}
      else{account=null;groups=[];currentGroup=null;show("login");}
    }else if(isNetworkError(error)){clearChat();renderChat();}
    throw error;
  }
}
async function chatMutation(action,body){
  const id=currentGroup?.id,uid=account?.id;
  if(!id||offlineSnapshot||activeView!=="chat")return;
  try{
    await api("/groups/"+encodeURIComponent(id)+"/chat/"+action,body);
    if(currentGroup?.id!==id||account?.id!==uid||activeView!=="chat")return;
    if(action==="send"||action==="photo"){detachChatPhoto();el("chat-text").style.height="";chatBefore=0;el("chat-text").value="";chatNonce=null;chatNonceText="";chatReplyId=null;renderChatReply();}
    await loadChat(chatBefore,false);
    if(action==="send"||action==="photo")el("chat-messages").scrollTop=el("chat-messages").scrollHeight;
  }catch(error){
    if([401,403,404].includes(error.status)){clearChat();renderChat();if(error.status===404){currentGroup=null;await refreshMe();}else{account=null;groups=[];currentGroup=null;show("login");}}
    throw error;
  }
}
el("chat-form").addEventListener("submit",event=>{
  event.preventDefault();
  if(busy||offlineSnapshot||!chatPage)return;
  const field=el("chat-text"),text=field.value.trim(),attachment=chatPhotoPending;
  if(attachment&&(!attachment.jpeg||attachment.gid!==currentGroup?.id||attachment.uid!==account?.id))return;
  if((!text&&!attachment)||[...text].length>1000)return;
  const target=chatReplyId,signature=JSON.stringify([text,target,attachment?.id]);
  if(chatNonceText!==signature||!chatNonce){chatNonce=crypto.randomUUID();chatNonceText=signature;}
  const body={text,clientId:chatNonce,...(target===null?{}:{replyToId:target})};
  if(attachment)body.jpeg=attachment.jpeg;
  const list=el("chat-messages"),pending=label("article","","chat-message chat-own");
  pending.append(label("p",text||"Фотография","chat-content"),chatReceipt("sending"));
  list.append(pending);list.scrollTop=list.scrollHeight;field.readOnly=true;
  run(()=>chatMutation(attachment?"photo":"send",body),el("chat-send")).finally(()=>{field.readOnly=false;pending.remove?.();});
});
el("chat-older").addEventListener("click",()=>{if(!busy&&!offlineSnapshot&&chatPage?.hasOlder&&chatPage.messages.length)run(()=>loadChat(chatPage.messages[0].id,false));});
el("chat-latest").addEventListener("click",()=>{if(!busy&&!offlineSnapshot)run(()=>loadChat(0,false));});

async function chatPoll(){
  if(!navReady||busy||offlineSnapshot||document.visibilityState==="hidden"||activeView!=="chat"||!currentGroup)return;
  busy=true;
  try{await loadChat(chatBefore,false);}
  catch(error){if(isNetworkError(error))await enterOffline();else message(error.message||"Не удалось обновить чат.",true);}
  finally{busy=false;updateShell();}
}
async function chatWaitTick(){
  if(!navReady||busy||offlineSnapshot||document.visibilityState==="hidden"||activeView!=="chat"||!currentGroup||!account||chatWaitController||Date.now()<chatWaitRetryAt)return;
  if(!chatPage||!Number.isSafeInteger(chatPage.revision)){chatWaitRetryAt=Date.now()+5000;await chatPoll();return;}
  const id=currentGroup.id,uid=account.id,revision=chatPage.revision,controller=new AbortController();
  chatWaitController=controller;
  const timer=setTimeout(()=>controller.abort(),12000);
  try{
    const response=await fetch("/api/accounts/groups/"+encodeURIComponent(id)+"/chat/wait?revision="+revision,{cache:"no-store",credentials:"same-origin",signal:controller.signal});
    if(currentGroup?.id!==id||account?.id!==uid||activeView!=="chat"||document.visibilityState==="hidden"||chatWaitController!==controller)return;
    if(!response.ok){chatWaitRetryAt=Date.now()+5000;await chatPoll();return;}
    const result=await response.json();
    if(chatWaitController!==controller||currentGroup?.id!==id||account?.id!==uid||activeView!=="chat"||document.visibilityState==="hidden")return;
    if(!Number.isSafeInteger(result.revision)||typeof result.changed!=="boolean")throw Error("Invalid chat revision");
    // Refresh on timeout too, to cover membership cascades and read markers.
    if(!busy&&chatPage?.revision===revision)await chatPoll();
  }catch(error){
    if(chatWaitController===controller&&currentGroup?.id===id&&account?.id===uid&&activeView==="chat"&&document.visibilityState!=="hidden"){
      chatWaitRetryAt=Date.now()+5000;await chatPoll();
    }
  }finally{clearTimeout(timer);if(chatWaitController===controller)chatWaitController=null;}
}
setInterval(chatWaitTick,800);
// No background polling and never overwrite a form or an unsaved request.
async function autoSync(){
  if(activeView==="calendar"&&requestDirty&&!offlineSnapshot)return;
  if(offlineSnapshot){await retryOffline();return;}
  if(!navReady||busy||document.visibilityState==="hidden"||!account||!currentGroup||
     !(["calendar","group"].includes(activeView)||activeView==="workouts"&&workoutIndex?.trainer&&!workoutIndex.dirty||activeView==="requests"&&requestData?.role==="trainer"&&requestData.state==="open"&&!requestDirty)||el("group-picker").open||el("group-action-menu").open||el("invite-dialog").open||el("group-create-dialog").open||el("member-dialog").open||el("payments-dialog").open||el("exercise-dialog").open||movingMember||lensDrag||draftEditor||attendanceEditor||publicationHistory||weekArchive||el("exception-dialog").open||el("month-dialog").open)return;
  const id=currentGroup.id,view=activeView;
  busy=true;
  try{
    if(view==="calendar"){
      const data=await api("/groups/"+encodeURIComponent(id)+"/calendar?attendance=true"+(calendarData?.week?"&week="+encodeURIComponent(calendarData.week):""));
      if(currentGroup?.id!==id||activeView!==view)return;
      await diaryRequests(data,false);
      if(currentGroup?.id!==id||activeView!==view)return;
      calendarData=data;
      if(!data.days.some(d=>d.date===selectedDate))selectedDate=data.days.some(d=>d.date===data.today)?data.today:data.days[0].date;
      renderCalendar(false);
      void refreshDiaryRequestsBadge();
    }else if(view==="workouts"){
      const p=workoutIndex;const latest=await api("/groups/"+id+"/workouts?month="+encodeURIComponent(p.month));
      if(workoutCurrent(p)&&JSON.stringify(p.data)!==JSON.stringify(latest)){p.data=latest;renderWorkoutIndex(p);}
    }else if(view==="requests"){
      const previous=requestData;
      const latest=await api(requestPath()+"?week="+previous.week);
      if(activeView===view&&currentGroup?.id===id&&requestData===previous&&!requestDirty&&JSON.stringify(previous)!==JSON.stringify(latest)){
        requestData=latest;renderRequests();
      }
    }else await openGroup(id,true,false);
    if(el("message").textContent==="Не удалось обновить данные. Повторим автоматически.")message();
  }catch(error){
    if(error.status===401){account=null;groups=[];currentGroup=null;calendarData=null;show("login");message("Сессия истекла.",true);}
    else if(error.status===404){
      currentGroup=null;calendarData=null;workSettings=null;
      try{await refreshMe();}catch(e){if(e.status===401){account=null;groups=[];show("login");}else{groups=[];dashboard();}}
      message("Группа недоступна.",true);
    }
    else if(!(isNetworkError(error)&&await enterOffline()))message("Не удалось обновить данные. Повторим автоматически.",true);
  }finally{busy=false;}
}
setInterval(autoSync,30000);
document.addEventListener("visibilitychange",()=>{
  if(document.visibilityState==="hidden"){endMemberMove();closeMonth();if(healthPage)closePayments();closeWeekArchive();closePublicationHistory();closeRequestHistory();chatWaitController?.abort();chatWaitController=null;closeNotifications();setNotificationCount(0);setChatUnread({});return;}
  (async()=>{if(activeView==="chat"&&!offlineSnapshot)await chatPoll();else await autoSync();await notificationPoll();})();
});
async function mayLeaveRequests(){
  if(activeView==="workouts"&&!await workoutCanLeave())return false;
  if(activeView==="workouts"&&workoutIndex)workoutIndex.dirty=false;
  if((activeView==="requests"||activeView==="calendar")&&requestDirty){reqNote("Сначала сохрани заявку или отмени изменения.",true);if(activeView==="calendar")el("client-feedback").scrollIntoView?.({block:"nearest"});return false;}
  return true;
}
async function selectGroup(id){
  await openGroup(id,false,false);
  await loadCalendar();
}
async function enterApp(){
  if(offlineStore?.pending()){try{await api("/logout",{});}catch(error){if(error.status!==401)throw error;}offlineStore.signedOut();}
  const result=await api("/me");account=result.account;groups=result.groups;
  if(currentGroup&&!groups.some(g=>g.id===currentGroup.id))currentGroup=null;
  el("account-name").textContent=account.name;el("account-email").textContent=account.email||"";
  if(invite){dashboard();el("join-token").value=invite;show("join");return;}
  if(groups.length===1)await selectGroup(groups[0].id);
  else dashboard();
}
async function restoreRoute(route){
  const requested=route?.tdNav===NAV_VERSION&&views.includes(route.view)?route.view:null;
  restoring=true;
  try{
    if(!account){
      if(requested==="registration")registration(route.kind==="client"?"client":"trainer");
      else show("login");
      return;
    }
    if(!requested||route.uid!==account.id||!protectedViews.has(requested)){await enterApp();return;}
    if(route.groupId){
      if(!groups.some(g=>g.id===route.groupId)){await refreshMe();return;}
      await openGroup(route.groupId,false,false);
    }else currentGroup=null;
    if(offlineSnapshot&&!offlineChecking&&["join","settings","work"].includes(requested)){if(currentGroup)show("group");else dashboard();return;}
    if(requested==="dashboard"){await refreshMe();return;}
    if(requested==="profile"){show("profile");return;}
    if(requested==="app-settings"){refreshSettingsZone();show("app-settings");return;}
    if(requested==="join"){show("join");return;}
    if(!currentGroup){dashboard();return;}
    if(requested==="calendar"||requested==="exception"){
      await loadCalendar(offlineSnapshot?"":route.week||"",route.day||"");
      if(requested==="exception"&&!offlineSnapshot&&currentGroup.role==="trainer"&&calendarData?.configured)openException();
    }else if(requested==="requests"){diaryParent=Boolean(route.diaryParent);await loadRequests(offlineSnapshot?"":route.week||"");}
    else if(requested==="workouts")await loadWorkouts(route.month||"",route.day||"");
    else if(requested==="chat")await loadChat();
    else if(requested==="settings"&&currentGroup.role==="trainer")openSettings();
    else if(requested==="work"&&currentGroup.role==="trainer")openWork();
    else show("group");
  }finally{
    try{if(chatMotionUpdate)await chatMotionUpdate;}finally{restoring=false;}
  }
}
el("diary-requests-open").addEventListener("click",async()=>{
  if(busy||!account||!currentGroup||activeView!=="calendar"||!await mayLeaveRequests())return;
  hapticTick();
  const rect=chatOriginRect("requests");
  requestMotionOrigin=rect?{rect,groupId:currentGroup.id,uid:account.id,view:activeView,scrollTop:el("content-scroll").scrollTop}:null;
  diaryParent=true;
  await run(()=>loadRequests(offlineSnapshot?"":calendarData?.week||""),el("diary-requests-open"));
  if(activeView!=="requests")requestMotionOrigin=null;
});
let dockDiaryReturn=false;
async function returnToDiary(button){
  if(busy||!await mayLeaveRequests()||!currentGroup)return;
  if(diaryParent&&navDepth>0){history.back();return;}
  run(()=>loadCalendar(offlineSnapshot?"":calendarData?.week||requestData?.week||"",selectedDate||""),button);
}
el("chat-open").addEventListener("click",async()=>{
  if(busy||!account||!currentGroup||!await mayLeaveRequests())return;
  hapticTick();
  if(activeView==="chat")return;
  const rect=chatOriginRect();
  chatMotionOrigin=rect?{rect,groupId:currentGroup.id,uid:account.id,view:activeView,scrollTop:el("content-scroll").scrollTop}:null;
  await run(async()=>{
    clearChat();renderChat();
    if(!offlineSnapshot)el("chat-messages").replaceChildren(label("p","Загрузка…","hint"));
    await show("chat");
    await loadChat(0,false);
    sizeChat();
  },el("chat-open"));
  if(activeView!=="chat")chatMotionOrigin=null;
});
document.querySelectorAll("[data-dock]").forEach(b=>b.addEventListener("click",async()=>{
  if(busy||!account||!await mayLeaveRequests())return;
  const tab=b.dataset.dock;
  if(b.disabled)return;
  hapticTick();
  if(tab==="calendar"){
    if(activeView==="requests"&&diaryParent&&navDepth>0){
      dockDiaryReturn=true;history.back();return;
    }
  }
  if(tab===activeView){
    el("content-scroll").scrollTop=0;
    if(tab==="calendar"&&currentGroup)await run(()=>loadCalendar(),b);
    if(tab==="workouts"&&currentGroup&&workoutIndex)await run(()=>loadWorkouts(workoutIndex.month,workoutIndex.selected),b);
    if(tab==="chat")el("chat-messages").scrollTop=el("chat-messages").scrollHeight;
    return;
  }
  const action=tab==="group"?()=>currentGroup?openGroup(currentGroup.id):refreshMe():
    tab==="calendar"&&currentGroup?()=>loadCalendar():tab==="workouts"&&currentGroup?()=>loadWorkouts():tab==="chat"&&currentGroup?()=>loadChat():null;
  if(tab==="profile"){show("profile");return;}
  if(!action)return;
  globalThis.TrenDayDock?.beginNavigation?.(tab);
  try{await run(action,b);}finally{globalThis.TrenDayDock?.finishNavigation?.();}
}));
async function appBack(){
  if(el("app-confirm-dialog").open){finishConfirmation(false);return;}
  if(el("name-dialog").open){if(!busy)el("name-dialog").close();return;}
  if(el("choice-picker").open){el("choice-picker").close();return;}
  if(el("payment-picker").open){el("payment-picker").close();return;}
  if(el("group-picker").open){el("group-picker").close();return;}
  if(el("group-action-menu").open){closeGroupActionMenu();return;}
  if(el("invite-dialog").open||el("group-create-dialog").open){closeGroupActions();return;}
  if(el("chat-photo-view").open){closeChatPhoto();return;}
  if(el("chat-menu").open){el("chat-menu").close();return;}
  if(busy||!await mayLeaveRequests())return;
  if(el("month-dialog").open){closeMonth();return;}
  if(el("week-archive-dialog").open){closeWeekArchive();return;}
  if(el("publication-history-dialog").open){closePublicationHistory();return;}
  if(el("notifications-dialog").open){closeNotifications();return;}
  if(attendanceEditor&&el("payments-dialog").open){cardBack();return;}
  if(draftEditor||attendanceEditor){closeDraftEditor();return;}
  if(el("announcements-dialog").open){closeAnnouncements();return;}
  if(el("support-dialog").open){supportBack();return;}
  if(el("exercise-dialog").open){exerciseBack();return;}
  if(el("payments-dialog").open){cardBack();return;}
  if(el("member-dialog").open){el("member-dialog").close();return;}
  if(activeView==="requests"){returnToDiary();return;}
  if(activeView==="chat"&&navDepth<=0){run(async()=>{await loadCalendar(offlineSnapshot?"":calendarData?.week||"",selectedDate||"");if(chatMotionUpdate)await chatMotionUpdate;});return;}
  if(navDepth>0){history.back();return;}
  if(activeView==="app-settings"){show(account?"profile":settingsReturn);return;}
  if(activeView==="settings")run(()=>openGroup(currentGroup.id));
  else if(activeView==="work")openSettings();
  else if(activeView==="exception")renderCalendar();
  else if(activeView==="join")dashboard();
}
el("header-back").addEventListener("click",appBack);
// Edge swipe is limited to right-entering pages; the sheet owns its own gestures.
let pageSwipe=null;
document.addEventListener("touchstart",e=>{
  const page=e.target?.closest?.("dialog.profile-page[open],#month-dialog[open]");
  const t=e.touches?.[0];
  pageSwipe=page&&t&&e.touches.length===1&&t.clientX<=24&&!e.target.closest("input,textarea,select,button,.kit-segments,.exercise-search-bar,[role=slider]")?{x:t.clientX,y:t.clientY,page}:null;
},{passive:true});
document.addEventListener("touchend",e=>{
  const start=pageSwipe;pageSwipe=null;const t=e.changedTouches?.[0];
  if(start&&t&&start.page.open&&t.clientX-start.x>80&&t.clientX-start.x>1.5*Math.abs(t.clientY-start.y))void appBack();
},{passive:true});
window.addEventListener("popstate",async event=>{
  if(!navReady)return;
  if(el("app-confirm-dialog").open){if(activeRoute)history.pushState(activeRoute,"");finishConfirmation(false);return;}
  for(const id of ["choice-picker","payment-picker"])if(el(id).open){if(activeRoute)history.pushState(activeRoute,"");el(id).close();return;}
  if(el("group-action-menu").open){if(activeRoute)history.pushState(activeRoute,"");closeGroupActionMenu();return;}
  if(paymentPage&&el("payments-dialog").open){
    if(activeRoute)history.pushState(activeRoute,"");
    if(el("member-dialog").open)el("member-dialog").close();
    else cardBack();
    return;
  }
  if(busy||!await mayLeaveRequests()){
    if(activeRoute)history.pushState(activeRoute,"");
    return;
  }
  closePayments();
  if(el("member-dialog").open)el("member-dialog").close();
  closeDraftEditor();
  busy=true;message();
  try{
    navDepth=event.state?.tdNav===NAV_VERSION&&event.state.uid===(account?.id||null)?Math.max(0,Number(event.state.depth)||0):0;
    const root=dockDiaryReturn;
    dockDiaryReturn=false;
    await restoreRoute(root?{...event.state,view:"calendar",week:"",day:""}:event.state);
    if(chatMotionUpdate)await chatMotionUpdate;
  }catch(error){
    restoring=true;
    if(error.status===401){account=null;groups=[];currentGroup=null;show("login");}
    else if(account){currentGroup=null;dashboard();}
    else show("login");
    message(error.message||"Не удалось открыть экран.",true);
  }finally{
    restoring=false;activeRoute=routeFor(activeView);history.replaceState(activeRoute,"");busy=false;updateShell();
  }
});
// iOS installed web apps can lack the browser's own edge navigation.
// Recognize only a deliberate inward swipe from the left edge, never normal scrolling.
{
  let edge=null;
  document.addEventListener("touchstart",e=>{
    if(e.touches.length!==1||busy||paymentPage||navigator.standalone!==true||navDepth<=0||pageSwipe||el("member-dialog").open||e.target.closest("input,textarea,select,#app-dock,.kit-segments,.theme-picker,[role=slider],button")){edge=null;return;}
    const t=e.touches[0];edge=t.clientX<=24?{x:t.clientX,y:t.clientY,claimed:false}:null;
  },{passive:true});
  document.addEventListener("touchmove",e=>{
    if(!edge||e.touches.length!==1)return;
    const t=e.touches[0],dx=t.clientX-edge.x,dy=Math.abs(t.clientY-edge.y);
    if(!edge.claimed&&dy>22&&dy>dx){edge=null;return;}
    if(dx>22&&dx>dy*1.5)edge.claimed=true;
    if(edge.claimed&&e.cancelable)e.preventDefault();
  },{passive:false});
  document.addEventListener("touchend",e=>{
    if(!edge)return;const t=e.changedTouches[0],dx=t.clientX-edge.x,dy=Math.abs(t.clientY-edge.y);
    const back=edge.claimed&&dx>=80&&dx>dy*1.5;edge=null;if(back)appBack();
  },{passive:true});
  document.addEventListener("touchcancel",()=>{edge=null;},{passive:true});
}
async function enterOffline(){
  const snapshot=await offlineStore?.load();
  if(!snapshot||account&&snapshot.uid!==account.id||invite)return false;
  const previousView=activeView, previousGroup=currentGroup, previousDay=selectedDate;
  const previousScroll=el("content-scroll").scrollTop;
  const same=previousGroup&&snapshot.groups.some(g=>g.id===previousGroup.id&&g.role===previousGroup.role);
  const desired=previousView==="loading"&&startupSaved?.uid===snapshot.uid?startupSaved.view:previousView;
  const preferred=previousView==="loading"&&startupSaved?.uid===snapshot.uid?startupSaved.groupId:null;
  offlineSnapshot=snapshot;
  account={id:snapshot.uid,name:snapshot.name,email:"",canCreateGroup:false};
  groups=snapshot.groups;
  el("account-name").textContent=account.name;el("account-email").textContent="";
  navReady=true;
  closePayments();
  if(el("member-dialog").open)el("member-dialog").close();
  closeDraftEditor();
  const group=(same?groups.find(g=>g.id===previousGroup.id):null)||groups.find(g=>g.id===preferred)||groups.find(g=>g.id===snapshot.lastGroup)||groups[0];
  if(!group){currentGroup=null;calendarData=null;requestData=null;dashboard();return true;}
  await openGroup(group.id,false,false);
  if(desired==="requests"&&same&&requestDirty&&requestData&&snapshot.entries[group.id]?.requests){
    renderRequests();show("requests");
  }else if(desired==="requests")await loadRequests();
  else if(desired==="chat")await loadChat();
  else if(desired==="profile")show("profile");
  else if(desired==="app-settings"){refreshSettingsZone();show("app-settings");}
  else if(desired==="dashboard")dashboard();
  else if(["group","settings","work","join"].includes(desired))show("group");
  else await loadCalendar("",same?previousDay:startupSaved?.day||"");
  if(activeView===previousView)el("content-scroll").scrollTop=previousScroll;
  updateShell();return true;
}
async function retryOffline(){
  if(offlineChecking||busy||document.visibilityState==="hidden"||!offlineSnapshot)return;
  offlineChecking=true;busy=true;updateShell();
  const previousView=activeView, group=currentGroup, day=selectedDate, scroll=el("content-scroll").scrollTop;
  const week=calendarData?.week||offlineSnapshot.entries[group?.id]?.calendar?.data.week||"";
  const requestWeek=requestData?.week||offlineSnapshot.entries[group?.id]?.requests?.data.week||"";
  const uid=account?.id;
  try{
    const local=await offlineStore?.load();
    if(!local||local.uid!==uid){
      offlineSnapshot=null;account=null;groups=[];currentGroup=null;calendarData=null;requestData=null;requestChoices={};requestSkip=false;reqDirty(false);
      navReady=false;show("loading");return;
    }
    const result=await api("/me");
    const sameAccount=result.account.id===uid;
    account=result.account;groups=result.groups;
    const valid=sameAccount&&group&&groups.some(g=>g.id===group.id&&g.role===group.role);
    if(!valid){currentGroup=null;calendarData=null;requestData=null;requestChoices={};requestSkip=false;reqDirty(false);}
    offlineSnapshot=null;
    el("account-name").textContent=account.name;el("account-email").textContent=account.email||"";
    if(valid){
      await openGroup(group.id,false,false);
      if(previousView==="requests"){
        if(requestDirty){renderRequests();show("requests");}
        else await loadRequests(requestWeek);
      }else if(previousView==="calendar")await loadCalendar(week,day);
      else if(previousView==="chat")await loadChat();
      else if(previousView==="profile")show("profile");
      else if(previousView==="app-settings"){refreshSettingsZone();show("app-settings");}
      else if(previousView==="dashboard")dashboard();
      else show("group");
    }else if(groups.length===1)await selectGroup(groups[0].id);
    else dashboard();
    if(activeView===previousView)el("content-scroll").scrollTop=scroll;
    message();
  }catch(error){
    if(error.status===401||error.status===403||error.status===404){
      offlineSnapshot=null;account=null;groups=[];currentGroup=null;calendarData=null;requestData=null;requestChoices={};requestSkip=false;reqDirty(false);show("login");message("Проверь доступ к аккаунту.",true);
    }else if(isNetworkError(error)){
      offlineChecking=false;
      if(!await enterOffline()){offlineSnapshot=null;account=null;navReady=false;show("loading");}
    }else{offlineSnapshot=null;account=null;groups=[];currentGroup=null;navReady=false;show("loading");}
  }finally{
    offlineChecking=false;busy=false;updateShell();
    if(!navReady&&!startupBusy)startSession();
  }
}
el("connection-retry").addEventListener("click",()=>retryOffline());
window.addEventListener("online",()=>{if(offlineSnapshot)retryOffline();else if(!navReady)startSession();else if(activeView==="chat")chatPoll();else autoSync();});
window.addEventListener("offline",async()=>{if(navReady&&account&&!busy){busy=true;try{await enterOffline();}finally{busy=false;updateShell();}}});
window.addEventListener("storage",event=>{
  if(event.key==="trenday-design-theme")theme(event.newValue);
  if(event.key===offlineStore?.marker&&offlineSnapshot){
    offlineSnapshot=null;account=null;groups=[];currentGroup=null;calendarData=null;requestData=null;requestChoices={};requestSkip=false;reqDirty(false);navReady=false;show("loading");startSession();
  }
});
if(navigator.serviceWorker)navigator.serviceWorker.register("./sw.js",{scope:"./"}).catch(()=>{});
const startupSaved=history.state;
async function startSession(){
  if(startupBusy||navReady)return;
  startupBusy=true;busy=true;
  globalThis.TrenStartup?.begin();
  el("startup-loading").hidden=false;el("startup-error").hidden=true;
  updateShell();
  try{
    offlineSnapshot=null;
    await enterApp();
    if(!invite&&startupSaved?.tdNav===NAV_VERSION&&startupSaved.uid===account?.id&&protectedViews.has(startupSaved.view)){
      navDepth=Math.max(0,Number(startupSaved.depth)||0);
      await restoreRoute(startupSaved);
    }
    navReady=true;
  }catch(error){
    if(error.status===401){
      account=null;groups=[];currentGroup=null;calendarData=null;workSettings=null;
      if(invite)registration("client");else show("login");
      navDepth=0;navReady=true;
    }else if(isNetworkError(error)&&await enterOffline()){
      navReady=true;
    }else{
      // Do not mistake a network failure for an expired cookie. Retrying
      // starts a fresh verified session and preserves the initial history.
      account=null;groups=[];currentGroup=null;calendarData=null;workSettings=null;
      show("loading");
      el("startup-loading").hidden=true;el("startup-error").hidden=false;
    }
  }finally{
    startupBusy=false;busy=false;
    if(navReady){activeRoute=routeFor(activeView);history.replaceState(activeRoute,"");}
    updateShell();
    globalThis.TrenStartup?.settle();
    if(navReady&&account&&!offlineSnapshot)notificationPoll();
  }
}
el("startup-retry").addEventListener("click",startSession);
startSession();
