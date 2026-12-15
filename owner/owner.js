"use strict";
const el=id=>document.getElementById(id);
let busy=false,next=null,expiryTimer=null;
async function api(path,body){
  const res=await fetch("/api/owner/"+path,{method:body===undefined?"GET":"POST",credentials:"same-origin",cache:"no-store",headers:body===undefined?{}:{"Content-Type":"application/json"},body:body===undefined?undefined:JSON.stringify(body)});
  const data=await res.json();if(!res.ok){const e=new Error(typeof data.detail==="string"?data.detail:"Ошибка сервера.");e.status=res.status;throw e;}return data;
}
function text(tag,value,cls){const node=document.createElement(tag);node.textContent=value;if(cls)node.className=cls;return node;}
function loggedOut(){clearTimeout(expiryTimer);expiryTimer=null;next=null;el("metrics").replaceChildren();el("accounts").replaceChildren();el("panel").hidden=true;el("login").hidden=false;el("more").hidden=true;el("password").value="";el("code").value="";}
async function run(fn){
  if(busy)return;busy=true;el("status").textContent="";
  document.querySelectorAll("button").forEach(b=>b.disabled=true);
  try{await fn();}catch(e){if(e.status===401||e.status===503||e.status===undefined)loggedOut();el("status").textContent=e.message||"Нет связи с сервером.";}
  finally{busy=false;document.querySelectorAll("button").forEach(b=>b.disabled=false);}
}
async function list(after=null){
  const data=await api("accounts"+(after?"?after="+encodeURIComponent(after):""));
  el("accounts").replaceChildren();
  for(const a of data.accounts){
    const row=text("div","","account");row.append(text("strong",(a.type==="trainer"?"Тренер":"Клиент")+" · "+(a.blocked?"Заблокирован":"Доступ разрешён")),text("p",a.id),text("p","Создан: "+new Date(a.createdAt).toLocaleString("ru-RU"),"muted"));
    const reasons={security:"Безопасность",abuse:"Нарушение правил",administrative:"Административная причина",other:"Другое"};
    const select=document.createElement("select");select.setAttribute("aria-label","Причина изменения доступа");
    for(const [key,value] of Object.entries(reasons)){const option=text("option",value);option.value=key;select.append(option);}
    const change=text("button",a.blocked?"Разблокировать":"Заблокировать");change.type="button";
    change.addEventListener("click",()=>run(async()=>{
      if(!window.confirm((a.blocked?"Разблокировать":"Заблокировать")+" аккаунт "+a.id+"? "+(a.blocked?"Потребуется новый вход.":"Сессии и регистрации Push будут отозваны. Данные не удаляются.")))return;
      const body={accountId:a.id,operationId:crypto.randomUUID(),revision:a.accessRevision,blocked:!a.blocked,reason:select.value};
      await api("accounts/access",body);await overview();el("status").textContent="Статус доступа изменён.";
    }));
    const history=text("button","История");history.type="button";const log=text("div","");
    history.addEventListener("click",()=>run(async()=>{const result=await api("accounts/"+encodeURIComponent(a.id)+"/access-history");log.replaceChildren();
      for(const event of result.events)log.append(text("p",new Date(event.createdAt).toLocaleString("ru-RU")+" · "+(event.blocked?"Блокировка":"Разблокировка")+" · "+reasons[event.reason]));
      if(!result.events.length)log.append(text("p","Нет изменений доступа."));
      if(result.hasOlder)log.append(text("p","Последние 100 операций."));
    }));
    row.append(select,change,history,log);el("accounts").append(row);
  }
  if(!data.accounts.length)el("accounts").append(text("p","Нет аккаунтов."));
  next=data.next;el("more").hidden=!next;
}
async function overview(){
  const data=await api("overview");
  const names={accounts:"Аккаунты",trainer_accounts:"Регистрации тренеров",client_accounts:"Регистрации клиентов",groups:"Группы",blocked_accounts:"Заблокированы",web_sessions:"Web-сессии",native_sessions:"Android-сессии",web_devices:"Web Push регистрации",android_devices:"Android Push регистрации",web_pending:"Web Push очередь",android_pending:"Android Push очередь"};
  el("metrics").replaceChildren();
  for(const [label,value] of [["Версия",data.version],["API","Доступен"],["База данных","Подключена"],...Object.entries(names).map(([k,v])=>[v,data.counts[k]])]){
    const tile=text("div","","tile");tile.append(text("span",label),text("strong",String(value)));el("metrics").append(tile);
  }
  await list();el("login").hidden=true;el("panel").hidden=false;
  clearTimeout(expiryTimer);expiryTimer=setTimeout(()=>{loggedOut();el("status").textContent="Сессия истекла.";},Math.max(0,data.sessionExpiresIn-2)*1000);
}
el("form").addEventListener("submit",e=>{e.preventDefault();run(async()=>{const password=el("password").value,code=el("code").value;el("password").value="";el("code").value="";await api("login",{password,code});await overview();});});
el("refresh").addEventListener("click",()=>run(overview));
el("more").addEventListener("click",()=>run(()=>list(next)));
el("logout").addEventListener("click",()=>run(async()=>{await api("logout",{});loggedOut();}));
window.addEventListener("pagehide",loggedOut);
window.addEventListener("pageshow",()=>run(overview));
