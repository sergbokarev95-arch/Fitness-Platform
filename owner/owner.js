"use strict";
const el=id=>document.getElementById(id);
let busy=false,next=null,expiryTimer=null,supportPollBusy=false,ownerEpoch=0;
async function api(path,body){
  const res=await fetch("/api/owner/"+path,{method:body===undefined?"GET":"POST",credentials:"same-origin",cache:"no-store",headers:body===undefined?{}:{"Content-Type":"application/json"},body:body===undefined?undefined:JSON.stringify(body)});
  const data=await res.json();if(!res.ok){const e=new Error(typeof data.detail==="string"?data.detail:"Ошибка сервера.");e.status=res.status;throw e;}return data;
}
function text(tag,value,cls){const node=document.createElement(tag);node.textContent=value;if(cls)node.className=cls;return node;}
function loggedOut(){ownerEpoch++;clearTimeout(expiryTimer);expiryTimer=null;next=null;el("metrics").replaceChildren();el("accounts").replaceChildren();el("support").replaceChildren();el("announcements").replaceChildren();el("support-heading").textContent="Техническая поддержка";el("panel").hidden=true;el("login").hidden=false;el("more").hidden=true;el("password").value="";el("code").value="";}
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
const supportCategories={login:"Вход",schedule:"Расписание",notifications:"Уведомления",application:"Приложение",other:"Другое"};
const supportStatuses={new:"Новое",in_progress:"В работе",resolved:"Решено",closed:"Закрыто"};
async function supportList(){
  const result=await api("support"),box=el("support");box.replaceChildren();el("support-heading").textContent="Техническая поддержка"+(result.unread?" · "+result.unread:"");
  for(const t of result.tickets){const button=text("button",supportCategories[t.category]+" · "+supportStatuses[t.status]+" · "+t.createdAt.slice(0,10)+(t.unread?" · Новых: "+t.unread:""));button.type="button";button.addEventListener("click",()=>run(()=>supportDetail(t.id)));const row=text("div","","account");row.append(button,text("p","Аккаунт: "+t.accountId,"muted"));box.append(row);}
  if(!result.tickets.length)box.append(text("p","Нет обращений."));
  if(result.hasOlder)box.append(text("p","Последние 100 обращений."));
}
async function supportDetail(id,result=null){
  result=result||await api("support/"+encodeURIComponent(id));const t=result.ticket,box=el("support");box.replaceChildren();
  const back=text("button","К обращениям");back.type="button";back.addEventListener("click",()=>run(supportList));box.append(back,text("h3",supportCategories[t.category]+" · "+supportStatuses[t.status]),text("p","Аккаунт: "+t.accountId,"muted"));
  if(result.diagnostics){const d=result.diagnostics;box.append(text("p","Диагностика: "+d.platform+" · "+d.version+" · "+d.issue));}
  if(result.hasOlder)box.append(text("p","Последние 200 событий."));
  for(const event of result.events){const row=text("div","","account");row.append(text("strong",event.actor==="trainer"?"Тренер":"Поддержка"),text("p",event.kind==="status"?supportStatuses[event.status]:event.body),text("p",new Date(event.createdAt).toLocaleString("ru-RU"),"muted"));box.append(row);}
  const status=document.createElement("select");status.setAttribute("aria-label","Статус обращения");for(const [k,v] of Object.entries(supportStatuses)){const o=text("option",v);o.value=k;status.append(o);}status.value=t.status;
  const save=text("button","Изменить статус");save.type="button";save.addEventListener("click",()=>run(async()=>{const r=await api("support/"+id,{operationId:crypto.randomUUID(),revision:t.revision,action:"status",body:"",status:status.value,privacyConfirmed:false});await supportDetail(id,r);}));
  box.append(status,save);
  const seen=await api("support/"+id+"/seen",{revision:t.revision});el("support-heading").textContent="Техническая поддержка"+(seen.unread?" · "+seen.unread:"");
  if(t.status==="closed")return;
  const message=document.createElement("textarea");message.maxLength=1000;message.rows=4;message.placeholder="Ответ тренеру";
  const confirm=document.createElement("input");confirm.type="checkbox";const wrap=text("label","");wrap.append(confirm,document.createTextNode(" Не содержит чужих личных данных, паролей и токенов"));
  const send=text("button","Ответить");send.type="button";let pending=null;
  send.addEventListener("click",()=>run(async()=>{const body=message.value.trim();if(!body||!confirm.checked)throw Error("Напиши ответ и подтверди отсутствие чужих данных.");if(!pending||pending.body!==body)pending={operationId:crypto.randomUUID(),revision:t.revision,action:"message",body,status:null,privacyConfirmed:true};const r=await api("support/"+id,pending);await supportDetail(id,r);}));
  box.append(message,wrap,send);
}
async function pollSupport(){
  if(busy||supportPollBusy||document.hidden||el("panel").hidden)return;
  supportPollBusy=true;const epoch=ownerEpoch;
  try{
    const result=await api("support-unread");
    if(epoch!==ownerEpoch||busy||el("panel").hidden)return;
    el("support-heading").textContent="Техническая поддержка"+(result.unread?" · Новых событий: "+result.unread:"");
  }catch(e){if(epoch===ownerEpoch&&!busy&&!el("panel").hidden){loggedOut();el("status").textContent="Не удалось проверить сессию. Войди снова.";}}
  finally{supportPollBusy=false;}
}
async function announcementList(){
  const result=await api("announcements"),box=el("announcements");box.replaceChildren();
  const title=document.createElement("input");title.maxLength=100;title.placeholder="Заголовок";title.setAttribute("aria-label","Заголовок объявления");
  const body=document.createElement("textarea");body.maxLength=1000;body.rows=3;body.placeholder="Текст объявления (один абзац)";body.setAttribute("aria-label","Текст объявления");
  const privacy=document.createElement("input");privacy.type="checkbox";const wrap=text("label","");wrap.append(privacy,document.createTextNode(" Нет личных данных, паролей и токенов"));
  const publish=text("button","Опубликовать для всех");publish.type="button";let pending=null;
  publish.addEventListener("click",()=>run(async()=>{
    const t=title.value.trim(),b=body.value.trim();
    if(!t||!b||!privacy.checked||/[\x00-\x1f\x7f]/.test(t+b)){el("status").textContent="Заполни оба поля одним абзацем и подтверди отсутствие личных данных.";return;}
    if(!window.confirm("Опубликовать объявление для всех пользователей TrenDay?"))return;
    if(!pending||pending.title!==t||pending.body!==b)pending={id:crypto.randomUUID(),title:t,body:b,privacyConfirmed:true};
    await api("announcements",pending);await announcementList();el("status").textContent="Объявление опубликовано.";
  }));
  box.append(title,body,wrap,publish);
  for(const a of result.announcements){
    const row=text("div","","account");row.append(text("strong",a.title),text("p",a.body),text("p",new Date(a.createdAt).toLocaleString("ru-RU")+(a.withdrawnAt?" · Снято":" · Опубликовано"),"muted"));
    if(!a.withdrawnAt){const b=text("button","Снять с публикации");b.type="button";b.addEventListener("click",()=>run(async()=>{if(!window.confirm("Снять объявление?"))return;await api("announcements/"+encodeURIComponent(a.id)+"/withdraw",{});await announcementList();}));row.append(b);}
    box.append(row);
  }
  if(result.hasOlder)box.append(text("p","Показаны все активные и последние архивные объявления (до 100)."));
}
async function overview(){
  ownerEpoch++;
  const data=await api("overview");
  const names={accounts:"Аккаунты",trainer_accounts:"Регистрации тренеров",client_accounts:"Регистрации клиентов",groups:"Группы",blocked_accounts:"Заблокированы",web_sessions:"Web-сессии",native_sessions:"Android-сессии",web_devices:"Web Push регистрации",android_devices:"Android Push регистрации",web_pending:"Web Push очередь",android_pending:"Android Push очередь"};
  el("metrics").replaceChildren();
  for(const [label,value] of [["Версия",data.version],["API","Доступен"],["База данных","Подключена"],...Object.entries(names).map(([k,v])=>[v,data.counts[k]])]){
    const tile=text("div","","tile");tile.append(text("span",label),text("strong",String(value)));el("metrics").append(tile);
  }
  await list();await supportList();await announcementList();el("login").hidden=true;el("panel").hidden=false;
  clearTimeout(expiryTimer);expiryTimer=setTimeout(()=>{loggedOut();el("status").textContent="Сессия истекла.";},Math.max(0,data.sessionExpiresIn-2)*1000);
}
el("form").addEventListener("submit",e=>{e.preventDefault();run(async()=>{const password=el("password").value,code=el("code").value;el("password").value="";el("code").value="";await api("login",{password,code});await overview();});});
el("refresh").addEventListener("click",()=>run(overview));
el("more").addEventListener("click",()=>run(()=>list(next)));
el("logout").addEventListener("click",()=>run(async()=>{await api("logout",{});loggedOut();}));
window.addEventListener("pagehide",loggedOut);
window.addEventListener("pageshow",()=>run(overview));

el("support-heading").setAttribute("aria-live","polite");
window.setInterval(pollSupport,15000);
document.addEventListener("visibilitychange",()=>{if(!document.hidden)pollSupport();});
