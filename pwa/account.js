"use strict";
const el = id => document.getElementById(id);
const views = ["loading","welcome","registration","login","dashboard","join","group"];
let account = null, groups = [], currentGroup = null, kind = "trainer", busy = false;
let invite = new URLSearchParams(location.hash.slice(1)).get("join") || "";
if (invite) history.replaceState(null,"",location.pathname);
let newToken = "";
function show(name) {
  for (const id of views) el(id).hidden = id !== name;
  el("content-scroll").scrollTop = 0;
}
function message(text="", error=false) { el("message").textContent=text; el("message").dataset.error=String(error); }
function theme(value) {
  const light = value === "light";
  document.documentElement.dataset.theme = light ? "light" : "dark";
  el("theme").textContent=light?"☾":"☀";
  document.querySelector('meta[name="theme-color"]').content=light?"#f4f6f1":"#14191c";
}
try { theme(localStorage.getItem("trenday-design-theme")); } catch { theme("dark"); }
el("theme").addEventListener("click",()=>{const next=document.documentElement.dataset.theme==="light"?"dark":"light";theme(next);try{localStorage.setItem("trenday-design-theme",next)}catch{}});
async function api(path, body) {
  const controller = new AbortController();
  const timer = setTimeout(()=>controller.abort(),15000);
  try {
    const options = {cache:"no-store",credentials:"same-origin",signal:controller.signal};
    if (body !== undefined) Object.assign(options,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(body)});
    const response = await fetch("/api/accounts"+path,options);
    const data = await response.json();
    if (!response.ok) {const error=new Error(typeof data.detail==="string"?data.detail:"Ошибка сервера.");error.status=response.status;throw error;}
    return data;
  } finally {clearTimeout(timer);}
}
async function run(action, button) {
  if(busy)return;
  busy=true;message();if(button)button.disabled=true;
  try {await action();}
  catch(error) {
    if(error.status===401 && account){account=null;show("login");}
    message(error.name==="AbortError"?"Сервер не ответил. Проверь интернет.":error.message||"Не удалось выполнить действие.",true);
  } finally {busy=false;if(button)button.disabled=false;}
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
function actionButton(text,fn,cls="secondary"){const b=label("button",text,cls);b.type="button";b.addEventListener("click",()=>run(fn,b));return b;}
function dashboard() {
  el("account-name").textContent=account.name;el("account-email").textContent=account.email;
  el("create-form").hidden=!account.canCreateGroup;el("group-list").replaceChildren();
  if(!groups.length)el("group-list").append(label("p","Пока нет групп."));
  for(const g of groups){
    const button=actionButton("",()=>openGroup(g.id),"role-card");
    const text=label("span","","role-text");text.append(label("strong",g.name),label("small",g.role==="trainer"?"Тренер":"Клиент"));
    button.append(text,label("span","›","arrow"));el("group-list").append(button);
  }
  show("dashboard");
}
async function refreshMe() {
  const result=await api("/me");account=result.account;groups=result.groups;dashboard();
  if(invite){el("join-token").value=invite;show("join");}
}
async function openGroup(id, preserve=false) {
  const result=await api("/groups/"+encodeURIComponent(id));
  currentGroup=result.group;el("group-title").textContent=currentGroup.name;
  el("group-role").textContent=currentGroup.role==="trainer"?"ТРЕНЕР":"КЛИЕНТ";
  el("trainer-tools").hidden=currentGroup.role!=="trainer";el("client-hint").hidden=currentGroup.role!=="client";
  if(!preserve){newToken="";el("new-invite").hidden=true;el("invite-output").value="";}
  el("members").replaceChildren();el("active-invites").replaceChildren();
  for(const m of result.members||[]){const row=label("div","","member-row");row.append(label("span",m.name),label("small",m.role==="trainer"?"Тренер":"Клиент"));el("members").append(row);}
  for(const inv of result.invitations||[]){
    const row=label("div","","invite-row");
    row.append(label("span","До "+new Date(inv.expiresAt).toLocaleDateString("ru-RU")),actionButton("Отозвать",async()=>{await api("/groups/"+id+"/invitations/"+inv.id+"/revoke",{});await openGroup(id);message("Приглашение отозвано.");},"text-button"));
    el("active-invites").append(row);
  }
  show("group");
}
document.addEventListener("click",event=>{
  const button=event.target.closest("[data-go]");if(!button||busy)return;
  message();const target=button.dataset.go;
  if(target==="trainer"||target==="client")registration(target);
  else if(target==="dashboard"&&account)dashboard();
  else if(target==="join"&&account){el("join-token").value=invite;show("join");}
  else if(target==="welcome"||target==="login")show(target);
});
bindForm("register-form",async(data,form)=>{data.kind=kind;try{await api("/register",data);invite="";await refreshMe();message("Аккаунт создан.");}finally{form.elements.password.value="";form.elements.testCode.value="";}});
bindForm("login-form",async(data,form)=>{try{await api("/login",data);await refreshMe();}finally{form.elements.password.value="";}});
bindForm("create-form",async(data,form)=>{const result=await api("/groups",data);form.reset();await refreshMe();await openGroup(result.group.id);message("Группа создана.");});
bindForm("join-form",async(data,form)=>{const result=await api("/join",data);invite="";form.reset();await refreshMe();await openGroup(result.groupId);message("Ты присоединился к группе.");});
el("logout").addEventListener("click",()=>run(async()=>{await api("/logout",{});account=null;groups=[];currentGroup=null;invite="";newToken="";el("invite-output").value="";show("welcome");message("Ты вышел из аккаунта.");},el("logout")));
el("make-invite").addEventListener("click",()=>run(async()=>{
  const id=currentGroup.id;const result=await api("/groups/"+id+"/invitations",{});newToken=result.token;el("invite-output").value=newToken;el("new-invite").hidden=false;await openGroup(id,true);message("Приглашение создано. Передай код клиенту.");
},el("make-invite")));
async function copy(value){try{await navigator.clipboard.writeText(value);message("Скопировано.");}catch{el("invite-output").focus();el("invite-output").select();message("Скопируй код из поля вручную.");}}
el("copy-invite").addEventListener("click",()=>{if(newToken)copy(newToken);});
el("copy-link").addEventListener("click",()=>{if(newToken)copy(location.origin+location.pathname+"#join="+encodeURIComponent(newToken));});
(async()=>{try{await refreshMe();}catch(error){if(error.status===401){if(invite)registration("client");else show("welcome");}else{show("welcome");message("Не удалось проверить сессию. Проверь интернет.",true);}}})();
