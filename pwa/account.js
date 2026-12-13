"use strict";
const el = id => document.getElementById(id);
const views = ["loading","welcome","registration","login","dashboard","join","group","settings","work","calendar","exception","requests"];
let account = null, groups = [], currentGroup = null, kind = "trainer", busy = false;
let invite = new URLSearchParams(location.hash.slice(1)).get("join") || "";
if (invite) history.replaceState(null,"",location.pathname);
let newToken = "", workSettings = null;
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
  busy=true;message();if(el("requests-feedback"))el("requests-feedback").textContent="";if(button)button.disabled=true;
  try {await action();}
  catch(error) {
    if(error.status===401 && account){account=null;show("login");}
    const errorText=error.name==="AbortError"?"Сервер не ответил. Проверь интернет.":error.message||"Не удалось выполнить действие.";
    if(el("member-dialog").open)el("member-dialog-note").textContent=errorText;
    else if(!el("requests").hidden){el("requests-feedback").textContent=errorText;el("requests-feedback").dataset.error="true";}
    else message(errorText,true);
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
  currentGroup=result.group;workSettings=result.workSettings||null;el("group-title").textContent=currentGroup.name;
  el("group-role").textContent=currentGroup.role==="trainer"?"ТРЕНЕР":"КЛИЕНТ";
  el("trainer-tools").hidden=currentGroup.role!=="trainer";el("client-hint").hidden=currentGroup.role!=="client";
  if(!preserve){newToken="";el("new-invite").hidden=true;el("invite-output").value="";}
  el("members").replaceChildren();el("active-invites").replaceChildren();
  for(const m of result.members||[]){
    const row=label("div","","member-row");const info=label("div","","role-text");
    info.append(label("strong",m.name),label("small",m.role==="trainer"?"Тренер":m.status==="blocked"?"Заблокирован":m.status==="removed"?"Исключён":"Клиент"));
    row.append(info);
    if(m.role==="client"){const button=label("button","⋯","icon-button");button.type="button";button.setAttribute("aria-label","Управление: "+m.name);button.addEventListener("click",()=>{if(!busy)memberDialog(m)});row.append(button);}
    el("members").append(row);
  }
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
  if(target==="group"&&!el("requests").hidden&&requestDirty){reqNote("Сначала сохрани заявку или отмени изменения.",true);return;}
  if(target==="trainer"||target==="client")registration(target);
  else if(target==="dashboard"&&account)run(refreshMe,button);
  else if(target==="group"&&currentGroup)run(()=>openGroup(currentGroup.id),button);
  else if(target==="settings"&&currentGroup?.role==="trainer")openSettings();
  else if(target==="work"&&currentGroup?.role==="trainer")openWork();
  else if(target==="calendar"&&currentGroup)run(()=>loadCalendar(),button);
  else if(target==="calendar-back"&&calendarData)renderCalendar();
  else if(target==="requests"&&currentGroup)run(()=>loadRequests(),button);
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

function memberDialog(m) {
  const dialog=el("member-dialog"), actions=el("member-actions");
  el("member-dialog-name").textContent=m.name;actions.replaceChildren();
  el("member-dialog-note").textContent="Действия относятся только к этой группе.";
  const options=m.status==="blocked"?[["unblock","Разблокировать","Вернуть клиенту доступ к группе?"]]:m.status==="removed"?[["block","Заблокировать","Запретить повторное вступление по приглашению?"]]:[["block","Заблокировать","Клиент потеряет доступ к группе до разблокировки."],["remove","Исключить из группы","Клиент потеряет доступ, но сможет вступить по новому приглашению."]];
  for(const [action,title,description] of options){
    const button=label("button",title,action==="unblock"?"primary":"danger-button");button.type="button";
    button.addEventListener("click",()=>{
      el("member-dialog-note").textContent=description;actions.replaceChildren();
      actions.append(actionButton("Подтвердить",async()=>{await api("/groups/"+currentGroup.id+"/members/"+m.id+"/status",{action});dialog.close();await openGroup(currentGroup.id);message("Статус изменён.");},action==="unblock"?"primary":"danger-button"));
    });actions.append(button);
  }dialog.showModal();
}
el("member-cancel").addEventListener("click",()=>{if(!busy)el("member-dialog").close();});
function openSettings(){
  el("rename-name").value=currentGroup.name;
  el("work-summary").textContent=workSettings?workSettings.days.filter(d=>d.enabled).length+" рабочих дней · "+workSettings.duration+" мин · шаг "+workSettings.step+" мин":"График пока не настроен.";
  show("settings");
}
bindForm("rename-form",async(data)=>{await api("/groups/"+currentGroup.id+"/rename",data);await refreshMe();await openGroup(currentGroup.id);openSettings();message("Название сохранено.");});
const weekdays=["Понедельник","Вторник","Среда","Четверг","Пятница","Суббота","Воскресенье"];
function timeField(value,caption,cls){
  const wrap=label("label","","time-field");wrap.append(label("span",caption));
  const input=document.createElement("input");input.type="time";input.value=value;input.className=cls;input.required=true;wrap.append(input);return wrap;
}
function addBreak(container,interval={start:"12:00",end:"13:00"}){
  if(container.children.length>=6)return;
  const row=label("div","","break-row");row.append(timeField(interval.start,"Перерыв с","break-start"),timeField(interval.end,"до","break-end"));
  const remove=label("button","×","icon-button");remove.type="button";remove.setAttribute("aria-label","Удалить перерыв");remove.addEventListener("click",()=>row.remove());row.append(remove);container.append(row);
}
function openWork(){
  const s=workSettings;
  el("work-timezone").value=s?.timezone||Intl.DateTimeFormat().resolvedOptions().timeZone||"UTC";
  el("work-duration").value=s?.duration||60;el("work-step").value=s?.step||30;
  el("work-days").replaceChildren();
  weekdays.forEach((name,i)=>{
    const day=s?.days[i]||{enabled:false,start:"08:00",end:"18:00",breaks:[]};
    const row=label("div","","work-day"), head=label("label","","day-toggle");
    const enabled=document.createElement("input");enabled.type="checkbox";enabled.className="day-enabled";enabled.checked=day.enabled;
    head.append(enabled,label("strong",name));row.append(head);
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
  workSettings=result.settings;openSettings();message("Рабочий график сохранён.");
});

let calendarData=null, selectedDate="";
const shortDays=["Пн","Вт","Ср","Чт","Пт","Сб","Вс"];
function shiftDay(iso,days){const d=new Date(iso+"T12:00:00Z");d.setUTCDate(d.getUTCDate()+days);return d.toISOString().slice(0,10);}
function displayDate(iso,options){return new Intl.DateTimeFormat("ru-RU",{...options,timeZone:"UTC"}).format(new Date(iso+"T12:00:00Z"));}
async function loadCalendar(week="",selected=""){
  const data=await api("/groups/"+currentGroup.id+"/calendar"+(week?"?week="+encodeURIComponent(week):""));
  calendarData=data;selectedDate=data.days.some(d=>d.date===selected)?selected:data.days.some(d=>d.date===data.today)?data.today:data.days[0].date;
  renderCalendar();
}
function renderCalendar(){
  const data=calendarData,day=data.days.find(d=>d.date===selectedDate);
  el("week-label").textContent=displayDate(data.week,{day:"numeric",month:"short"})+" — "+displayDate(data.days[6].date,{day:"numeric",month:"short",year:"numeric"});
  el("calendar-zone").textContent=data.timezone;
  el("week-days").replaceChildren();
  data.days.forEach((d,i)=>{
    const b=label("button","","week-day");b.type="button";b.classList.toggle("selected",d.date===selectedDate);b.setAttribute("aria-pressed",String(d.date===selectedDate));
    b.append(label("small",shortDays[i]),label("strong",String(Number(d.date.slice(-2)))));
    if(d.date===data.today)b.classList.add("is-today");
    b.addEventListener("click",()=>{if(!busy){selectedDate=d.date;renderCalendar();}});el("week-days").append(b);
  });
  el("day-label").textContent=displayDate(day.date,{weekday:"long",day:"numeric",month:"long"});
  const list=el("day-calendar");list.replaceChildren();
  el("exception-open").hidden=data.role!=="trainer"||!data.configured;
  if(data.role==="client"){
    list.append(label("p","Нет утверждённых тренировок.","calendar-empty"));
    el("calendar-note").textContent="Здесь появятся только твои опубликованные тренировки.";
  }else if(!data.configured){
    list.append(label("p","Сначала настрой рабочий график.","calendar-empty"));
    el("calendar-note").textContent="";
  }else{
    el("calendar-note").textContent="Доступные начала занятий · "+data.duration+" мин · шаг "+data.step+" мин. Это рабочие окна, не записанные тренировки.";
    if(!day.working)list.append(label("p",day.exception?.closed?"Выходной на эту дату":"Выходной","calendar-empty"));
    else{
      list.append(label("div",day.start+" — "+day.end+" · "+day.slots.length+" вариантов начала","calendar-day-summary"));
      for(const b of day.breaks||[])list.append(label("div",b.start+" — "+b.end+" · Перерыв","calendar-break"));
      if(!day.slots.length)list.append(label("p","Нет доступных начал.","calendar-empty"));
      for(const slot of day.slots){
        const row=label("div","","calendar-slot");row.append(label("strong",slot.start),label("span","До "+slot.end),label("small","Доступно"));list.append(row);
      }
    }
  }
  show("calendar");
}
el("week-prev").addEventListener("click",()=>run(()=>loadCalendar(shiftDay(calendarData.week,-7)),el("week-prev")));
el("week-next").addEventListener("click",()=>run(()=>loadCalendar(shiftDay(calendarData.week,7)),el("week-next")));
el("calendar-today").addEventListener("click",()=>run(()=>loadCalendar(),el("calendar-today")));
function toggleException(){
  const closed=el("exception-closed").checked;
  el("exception-fields").hidden=closed;el("exception-fields").querySelectorAll("input").forEach(i=>i.disabled=closed);
}
el("exception-open").addEventListener("click",()=>{
  if(busy)return;
  const day=calendarData.days.find(d=>d.date===selectedDate);
  el("exception-date").textContent=displayDate(selectedDate,{weekday:"long",day:"numeric",month:"long",year:"numeric"});
  el("exception-closed").checked=Boolean(day.exception?.closed);
  el("exception-breaks").replaceChildren();for(const b of day.exception?.breaks||[])addBreak(el("exception-breaks"),b);
  toggleException();show("exception");
});
el("exception-closed").addEventListener("change",toggleException);
el("exception-add").addEventListener("click",()=>addBreak(el("exception-breaks")));
bindForm("exception-form",async()=>{
  const closed=el("exception-closed").checked;
  const breaks=closed?[]:[...el("exception-breaks").querySelectorAll(".break-row")].map(b=>({start:b.querySelector(".break-start").value,end:b.querySelector(".break-end").value}));
  await api("/groups/"+currentGroup.id+"/calendar/exception",{date:selectedDate,closed,breaks});
  await loadCalendar(calendarData.week,selectedDate);message("Изменения сохранены.");
});
el("exception-reset").addEventListener("click",()=>run(async()=>{
  await api("/groups/"+currentGroup.id+"/calendar/exception",{date:selectedDate,reset:true});
  await loadCalendar(calendarData.week,selectedDate);message("Обычный график восстановлен.");
},el("exception-reset")));

let requestData=null, requestDay="", requestChoices={}, requestSkip=false, requestDirty=false;
const requestPath=()=>"/groups/"+currentGroup.id+"/requests";
const trainingLabel=t=>t==="personal"?"Персональная":"Обычная";
function reqNote(text,error=false){el("requests-feedback").textContent=text;el("requests-feedback").dataset.error=String(error);}
function reqDirty(value){
  requestDirty=value;
  for(const id of ["requests-prev","requests-next","requests-refresh"])el(id).disabled=value;
}
async function loadRequests(week=""){
  const data=await api(requestPath()+(week?"?week="+encodeURIComponent(week):""));
  requestData=data;requestChoices=JSON.parse(JSON.stringify(data.response?.selections||{}));requestSkip=Boolean(data.response?.noTraining);
  requestDay=(data.days||[]).find(d=>d.slots.length)?.date||data.week;
  reqDirty(false);renderRequests();show("requests");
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
function renderRequests(){
  const data=requestData, body=el("requests-body");body.replaceChildren();
  el("requests-week").textContent=displayDate(data.week,{day:"numeric",month:"short"})+" — "+displayDate(shiftDay(data.week,6),{day:"numeric",month:"short",year:"numeric"});
  el("requests-zone").textContent=data.timezone;
  el("requests-state").textContent=data.state==="open"?"Сбор открыт":data.state==="closed"?"Сбор завершён":"Сбор не открыт";
  el("requests-state").dataset.state=data.state;
  if(data.role==="trainer"){
    const answered=data.clients.filter(c=>c.response).length;
    const pending=data.clients.length-answered;
    body.append(label("p","Ответили "+answered+" из "+data.clients.length,"hint"));
    if(data.state==="not_open"){
      if(data.canOpen)body.append(actionButton("Открыть сбор заявок",async()=>{await api(requestPath()+"/open",{week:data.week});await loadRequests(data.week);reqNote("Сбор открыт.");},"primary"));
      else body.append(label("p",data.configured?"Выбери текущую или будущую неделю.":"Сначала настрой рабочий график.","calendar-empty"));
      body.append(label("p","Перед открытием назначь формат занятий клиентам при необходимости.","hint"));
    }else if(data.state==="open"){
      const close=label("button","Закрыть сбор заявок","secondary");close.type="button";
      close.addEventListener("click",()=>{
        if(busy)return;
        const panel=label("div","","form-card");
        panel.append(label("p",pending?"Не ответили: "+pending+". После закрытия изменить заявки будет нельзя.":"Все ответили. После закрытия изменить заявки будет нельзя."));
        panel.append(actionButton("Подтвердить закрытие",async()=>{await api(requestPath()+"/close",{week:data.week});await loadRequests(data.week);reqNote("Сбор закрыт.");},"danger-button"));
        const cancel=label("button","Отмена","text-button");cancel.type="button";cancel.addEventListener("click",()=>panel.replaceWith(close));panel.append(cancel);close.replaceWith(panel);
      });body.append(close);
    }
    for(const c of data.clients){
      const card=label("div","","form-card");card.append(label("strong",c.name),requestSummary(c.response));
      if(data.state==="not_open"){
        card.append(label("small","Формат: "+trainingLabel(c.trainingType)));
        card.append(actionButton(c.trainingType==="personal"?"Назначить обычный формат":"Назначить персональный формат",async()=>{
          await api("/groups/"+currentGroup.id+"/members/"+c.id+"/training-type",{trainingType:c.trainingType==="personal"?"regular":"personal"});
          await loadRequests(data.week);reqNote("Формат сохранён.");
        },"text-button"));
      }
      body.append(card);
    }
    if(!data.clients.length)body.append(label("p","В группе пока нет клиентов.","calendar-empty"));
    return;
  }
  if(data.state!=="open"){
    body.append(label("p",data.state==="closed"?"Приём заявок завершён.":"Тренер ещё не открыл сбор на эту неделю.","calendar-empty"));
    if(data.response)body.append(requestSummary(data.response));return;
  }
  body.append(label("p",trainingLabel(data.trainingType)+" тренировка · "+data.duration+" мин","hint"));
  body.append(label("p","Отметь все удобные варианты. Несколько вариантов в один день — одна тренировка, а не несколько.","hint"));
  const skip=label("label","","day-toggle");const input=document.createElement("input");input.type="checkbox";input.checked=requestSkip;
  input.addEventListener("change",()=>{requestSkip=input.checked;reqDirty(true);renderRequests();});
  skip.append(input,label("strong","Не тренируюсь на этой неделе"));body.append(skip);
  if(!requestSkip){
    const week=label("div","","week-days");
    data.days.forEach((d,i)=>{
      const b=label("button","","week-day");b.type="button";b.classList.toggle("selected",d.date===requestDay);b.setAttribute("aria-pressed",String(d.date===requestDay));
      b.append(label("small",shortDays[i]),label("strong",String(Number(d.date.slice(-2)))));
      if(requestChoices[d.date]?.length)b.append(label("small","✓"));
      b.addEventListener("click",()=>{if(!busy){requestDay=d.date;renderRequests();}});week.append(b);
    });body.append(week);
    const day=data.days.find(d=>d.date===requestDay)||data.days[0];body.append(label("strong",displayDate(day.date,{weekday:"long",day:"numeric",month:"long"})));
    const times=label("div","","request-slots"), chosen=requestChoices[day.date]||[];
    const available=new Set(day.slots.map(s=>s.start));
    const all=[...new Set([...available,...chosen])].sort();
    for(const t of all){
      const checked=chosen.includes(t), outdated=!available.has(t);
      const b=label("button",t+(outdated?" · убрать":""),"request-slot");b.type="button";b.classList.toggle("selected",checked);b.classList.toggle("outdated",outdated);b.setAttribute("aria-pressed",String(checked));
      b.addEventListener("click",()=>{if(busy)return;const set=new Set(requestChoices[day.date]||[]);if(set.has(t))set.delete(t);else if(!outdated)set.add(t);requestChoices[day.date]=[...set].sort();reqDirty(true);renderRequests();});times.append(b);
    }
    if(!all.length)body.append(label("p","Нет доступных вариантов.","calendar-empty"));else body.append(times);
    const count=Object.values(requestChoices).filter(v=>v.length).length;
    body.append(label("p","Выбрано дней: "+count,"hint"));
  }
  if(data.response)body.append(label("p",requestDirty?"Есть несохранённые изменения.":"Заявка отправлена. Можно изменить до закрытия сбора.","hint"));
  body.append(actionButton(data.response?"Сохранить изменения":"Отправить заявку",async()=>{
    await api(requestPath()+"/submit",{week:data.week,revision:data.response?.revision||0,noTraining:requestSkip,selections:requestSkip?{}:requestChoices});
    await loadRequests(data.week);reqNote("Заявка сохранена.");
  },"primary"));
  if(requestDirty)body.append(actionButton("Отменить несохранённые изменения",()=>loadRequests(data.week),"text-button"));
}
el("requests-prev").addEventListener("click",()=>{if(!requestDirty)run(()=>loadRequests(shiftDay(requestData.week,-7)),el("requests-prev"));});
el("requests-next").addEventListener("click",()=>{if(!requestDirty)run(()=>loadRequests(shiftDay(requestData.week,7)),el("requests-next"));});
el("requests-refresh").addEventListener("click",()=>{if(!requestDirty)run(()=>loadRequests(requestData.week),el("requests-refresh"));});
