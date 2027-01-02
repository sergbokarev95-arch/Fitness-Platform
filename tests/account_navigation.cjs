// Exercise account.js with an isolated DOM/history/API harness; real device
// gestures and rendering still require mobile acceptance.
"use strict";
const vm=require("node:vm");
const fs=require("node:fs");
const assert=require("node:assert/strict");
const source=fs.readFileSync("pwa/account.js","utf8");
const snapshots=require("../pwa/offline.js");
let saved=null,epoch="e1",pending=false;
const offlineStore={epoch:()=>epoch,marker:"test-epoch",clear:async()=>{saved=null;epoch+="x";},pending:()=>pending,signedOut:()=>{pending=false;},signOut:async()=>{pending=true;await offlineStore.clear();return true;},load:async()=>saved?structuredClone(saved):null,me:async(data,e)=>{if(e===epoch)saved=snapshots.verify(saved,data);},put:async(id,kind,data,e,uid)=>{if(e===epoch&&saved?.uid===uid)saved=snapshots.put(saved,id,kind,structuredClone(data));},forgetGroup:async(id)=>{if(saved)delete saved.entries[id];}};
const html=fs.readFileSync("pwa/account.html","utf8");
// Prerelease: production entry points must not expose developer controls.
assert.doesNotMatch(html,/закрытый тест|только вымышленные данные|код тестирования|технический тест|id="(?:push-device-test|app-check|app-connection)"/i);
assert.match(html,/Код доступа/);
assert.match(html,/name="testCode"/);
assert.match(html,/\.test/);
assert.doesNotMatch(source,/notifications\/web-push\/test|checkConnection\(/);
for(const name of ["MainActivity","NativeFcm","NativeSystemNotifications","NativeSessionUi","NativeHealthFormDialog"]){
  const native=fs.readFileSync("android/app/src/main/java/ru/trenday/app/"+name+".kt","utf8");
  assert.doesNotMatch(native,/ShellButton\("(?:Тестовое уведомление|Серверное тестовое уведомление|Проверить сервер push|Проверить соединение)"|Закрытый тест|Только вымышленные данные|Код тестирования/i);
}
class Element {
  constructor(){this.hidden=false;this.dataset={};this.children=[];this.handlers={};this.attrs={};this.classList={toggle(){},add(){},remove(){}};this.value="";this.disabled=false;this.style={setProperty:(name,value)=>{this.style[name]=value;}};}
  addEventListener(name,fn){(this.handlers[name]||=[]).push(fn);}
  click(){for(const fn of this.handlers.click||[])fn({target:this});}
  setAttribute(k,v){this.attrs[k]=v;}
  removeAttribute(k){delete this.attrs[k];}
  append(...nodes){this.children.push(...nodes);}
  replaceChildren(...nodes){this.children=nodes;}
  querySelectorAll(){return [];}
  querySelector(){return new Element();}
  showModal(){this.open=true;}
  close(){this.open=false;}
  closest(){return this;}
}
const elements=Object.fromEntries([...html.matchAll(/id="([^"]+)"/g)].map(m=>[m[1],new Element()]));
const dock=["calendar","workouts","group","profile"].map(tab=>{const b=new Element();b.dataset.dock=tab;return b;});
const body=new Element(), docHandlers={}, winHandlers={};
const doc={body,documentElement:new Element(),getElementById:id=>{assert.ok(elements[id],"missing id "+id);return elements[id];},
  createElement:()=>new Element(),createDocumentFragment:()=>new Element(),createTextNode:text=>({textContent:text}),querySelector:()=>new Element(),querySelectorAll:s=>s==="[data-dock]"?dock:[],
  addEventListener:(name,fn)=>{docHandlers[name]=fn;}};
const group={id:"g1",name:"Test group",role:"trainer"};
const account={id:"u1",name:"Synthetic Trainer",email:"trainer@example.test",canCreateGroup:true};
const days=Array.from({length:7},(_,i)=>({date:"2026-12-"+(14+i),working:true,start:"08:00",end:"18:00",breaks:[],slots:[{start:"08:00",end:"09:00",requests:[{name:"Synthetic Client",trainingType:"regular"}]}]}));
const calendar={week:"2026-12-14",today:"2026-12-14",timezone:"UTC",role:"trainer",configured:true,duration:60,step:30,days};
const members=[{id:"u1",role:"trainer",name:"Synthetic Trainer",status:"active"},{id:"u2",role:"client",name:"Synthetic Client",status:"active"}];
let callCount=0;
let simulatedProfile={revision:1,gym:"Synthetic gym",address:"Synthetic address",logo:"AA=="};let profilePayload=null,cardPayload=null;
let offline=true, rejectSession=false, supportUnavailable=false;
const req={week:calendar.week,timezone:"UTC",role:"trainer",state:"open",clients:[],configured:true};
let stack=[null], index=0;
const history={get state(){return stack[index];},replaceState(s){stack[index]=structuredClone(s);},
  pushState(s){stack=stack.slice(0,index+1);stack.push(structuredClone(s));index++;},
  back(){if(index>0){index--;winHandlers.popstate({state:stack[index]});}}};
let themeChanged,storedTheme=null,storedBlur="7";
const media={matches:false,addEventListener:(name,fn)=>{if(name==="change")themeChanged=fn;}};
const context=vm.createContext({
  innerWidth:390,innerHeight:844,TrenOffline:offlineStore,document:doc,window:{addEventListener:(n,fn)=>{winHandlers[n]=fn;},confirm:()=>true,matchMedia:()=>media},navigator:{standalone:false},
  location:{hash:"",pathname:"/api/pwa/account.html"},history,localStorage:{getItem:k=>k==="trenday-glass-blur"?storedBlur:storedTheme,setItem(k,v){if(k==="trenday-design-theme")storedTheme=v;else if(k==="trenday-glass-blur")storedBlur=v;}},
  crypto:require("node:crypto").webcrypto,FormData:class{*[Symbol.iterator](){}},URLSearchParams,AbortController,AbortSignal,setTimeout,clearTimeout,setInterval:()=>0,Intl,Date,console,
  getComputedStyle:()=>({getPropertyValue:()=>"#f2f2f7"}),
  fetch:async (path,options)=>{
    callCount++;
    const route=path.split("?")[0];
    if(offline)throw Error("offline");
    if(route.endsWith("/workouts")){
      const month=new URLSearchParams(path.split("?")[1]).get("month")||"2026-12";
      return {ok:true,json:async()=>({month,today:"2026-12-14",days:month==="2026-12"?{"2026-12-14":[{clientId:"u2",name:"Synthetic Client",times:[{start:"08:00",end:"09:00"}],completed:true}],"2026-12-15":[{clientId:"u2",name:"Synthetic Client",times:[],completed:false}]}:{},clients:group.role==="trainer"?[{clientId:"u2",name:"Synthetic Client"}]:[]})};
    }
    if(route.endsWith("/programs"))return {ok:true,json:async()=>({plan:[],date:calendar.today,today:calendar.today})};
    if(route.endsWith("/calendar/exception")){
      const body=JSON.parse(options.body),day=calendar.days.find(d=>d.date===body.date);
      day.working=!body.closed;day.exception=body.closed?{closed:true,breaks:[]}:null;
      return {ok:true,json:async()=>({ok:true})};
    }
    if(route.endsWith("/calendar/month")){
      assert.ok(path.includes("journal=true"));
      return {ok:true,json:async()=>({days:{[calendar.today]:[
        {start:"08:00",end:"09:00",trainingType:"regular",state:"finished",people:[
          {name:"A",status:"present",charged:false},{name:"B",status:"absent",charged:true}]},
        {start:"10:00",end:"11:00",trainingType:"personal",state:"finished",people:[
          {name:"C",status:"present",paid:true,paidMinor:250000,paidOn:"2026-12-13"}]},
        {name:"Client",category:"regular",units:2,amountMinor:200000}
      ]}})};
    }
    if(route.endsWith("/group-profile")){
      profilePayload=JSON.parse(options.body);simulatedProfile={...simulatedProfile,...profilePayload,revision:profilePayload.revision+1};
      return {ok:true,json:async()=>({profile:simulatedProfile})};
    }
    if(route.endsWith("/payments")&&options?.method==="POST"){
      cardPayload=JSON.parse(options.body);return {ok:true,json:async()=>({})};
    }
    if(path==="/api/accounts/groups/g1/payments?history=training&before=cursor&clientId=u2")
      return {ok:true,json:async()=>({items:[{date:"2026-01-01"}],next:null})};
    if(path==="/api/accounts/groups/g1/payments?history=payments&before=2&clientId=u2")
      return {ok:true,json:async()=>({items:[{revision:1}],next:null})};
    if(rejectSession&&route.endsWith("/me"))return {ok:false,status:401,json:async()=>({detail:"Unauthorized"})};
    if(route.endsWith("/support-unread")&&supportUnavailable)return {ok:false,status:503,json:async()=>({detail:"Support unavailable"})};
    if(route.endsWith("/weeks")){
      assert.ok(path.includes("kind=calendar")||path.includes("kind=requests"));
      const past=path.includes("&before=2026-12-07");
      return {ok:true,json:async()=>({items:[{week:past?"2026-11-30":"2026-12-07"}],next:past?null:"2026-12-07"})};
    }
    if(route.endsWith("/calendar")&&path.includes("week=2026-11-30")){
      const archiveDays=days.map((d,i)=>({...d,date:new Date(Date.UTC(2026,10,30+i)).toISOString().slice(0,10)}));
      return {ok:true,json:async()=>({...calendar,week:"2026-11-30",days:archiveDays,draft:null,publication:null})};
    }
    if(route.endsWith("/requests")&&path.includes("week=2026-11-30"))
      return {ok:true,json:async()=>({...req,week:"2026-11-30",state:"closed",clients:[],draft:null})};
    if(route.endsWith("/schedule/history")){
      const event={revision:2,operation:"move",at:"2026-12-15T00:00:00Z",timezone:"UTC"};
      if(path.includes("&revision=2"))return {ok:true,json:async()=>({event,sessions:[{id:"session-1",date:calendar.week,start:"09:00",end:"10:00",trainingType:"regular",members:["Synthetic Client"],previous:{date:calendar.week,start:"08:00",end:"09:00"}}],cancelledSessions:[],affectedSessionId:"session-1"})};
      return {ok:true,json:async()=>({items:[path.includes("&before=2")?{...event,revision:1,operation:"published"}:event],next:path.includes("&before=2")?null:2})};
    }
    if(route.endsWith("/requests/submit")){
      const body=JSON.parse(options.body);
      assert.equal(body.revision,req.response?.revision||0);
      req.response={...body,revision:body.revision+1,trainingType:"regular"};
      return {ok:true,json:async()=>({response:structuredClone(req.response)})};
    }
    if(route.endsWith("/requests/history")){
      assert.equal(path.includes("clientId="),false);
      const older=path.includes("&before=2");
      return {ok:true,json:async()=>({timezone:"UTC",items:[{revision:older?1:2,trainingType:"regular",noTraining:older,selections:older?{}:{[req.week]:["08:00"]},submittedAt:"2026-12-15T00:00:00Z"}],next:older?null:2})};
    }
    if(route.endsWith("/requests/remind")){req.remindableCount=0;req.clients[0].canRemind=false;return {ok:true,json:async()=>({queued:1})};}
    const data=route==="/api/health"?{app:"TrenDay",database:"connected"}:route==="/api/version"?{app:"TrenDay",version:fs.readFileSync("shared/version.txt","utf8").trim()}:route.endsWith("/me")?{account,groups:[group]}:route.endsWith("/calendar")?calendar:route.endsWith("/requests")?req:route.endsWith("/support-unread")?{unread:2}:route.endsWith("/announcements")?{announcements:[{id:"a1",title:"Maintenance",body:"<test>",createdAt:"2026-12-15T00:00:00Z"}]}:route.endsWith("/notifications/preferences")?{chat:true,schedule:true}:route.endsWith("/notifications")?{notifications:[{id:7,groupId:"g1",groupName:"Test group",kind:"requests_open",week:calendar.week,data:{},createdAt:"2026-12-15T00:00:00Z",read:false}],unread:1,chatUnread:{g1:3},hasOlder:false}:route.endsWith("/notifications/read")?{unread:0}:route.endsWith("/chat")?{messages:[{id:1,author:"Synthetic Client",role:"client",mine:false,text:"<test>",createdAt:"2026-12-15T00:00:00Z",removed:false}],hasOlder:false,unread:0,lastRead:1,canModerate:true}:route.endsWith("/groups/g1")?{group,members,invitations:[],profile:simulatedProfile}:null;
    assert.ok(data,"unexpected path "+path);return {ok:true,json:async()=>structuredClone(data)};
  }
});
function state(){return vm.runInContext("({activeView,navReady,navDepth,busy})",context);}
async function settled(){
  for(let i=0;i<50;i++){await new Promise(r=>setImmediate(r));const s=state();if(s.navReady&&!s.busy)return;}
  throw Error("navigation did not settle");
}
function check(view,tab){
  assert.equal(state().activeView,view);
  assert.equal(history.state.view,view);
  assert.equal(elements["app-dock"].hidden,view==="chat");
  if(view==="chat"){
    assert.equal(elements["chat-open"].hidden,true);
    assert.equal(elements["notifications-open"].hidden,true);
    assert.equal(elements["header-back"].hidden,false);
    assert.equal(elements["chat-group"].hidden,false);
  }
  assert.equal(elements["test-banner"].hidden,true);
  assert.equal(dock.find(b=>b.dataset.dock===tab).attrs["aria-current"],"page");
}
(async()=>{
  vm.runInContext(source,context);
  // The recommendation is never counted as completed; legacy and detailed actuals round-trip.
  const workout=vm.runInContext(`(()=>{
    const d={plan:[{unit:"kg",sets:3,amount:12,load:20}],actual:null};
    const draft=workoutDraft(d),empty=workoutPayload(d,draft);
    draft[0].details.push({amount:12,load:18},{amount:8,load:22});
    const result=workoutPayload(d,draft);
    return {empty,result,restored:workoutDraft({...d,actual:result})};
  })()`,context);
  assert.equal(workout.empty[0].sets,0);
  assert.equal(workout.result[0].sets,2);
  assert.equal(workout.result[0].load,22);
  assert.equal(workout.restored[0].details[0].load,18);
  assert.throws(()=>vm.runInContext('workoutPayload({plan:[{unit:"kg"}]},[{note:"",details:[{amount:null,load:20}]}])',context));

  const workoutScreen=new Element();
  context.renderWorkout(workoutScreen,{date:"2027-01-01",today:"2027-01-01",plan:[{name:"Synthetic drill",unit:"seconds",sets:1,amount:30,rest:60}],actual:[{sets:1,amount:20,note:"Saved comment"}]},()=>{});
  const exerciseCard=workoutScreen.children[1],workoutHead=exerciseCard.children[0],workoutContent=exerciseCard.children[1].children[0];
  assert.equal(workoutHead.attrs["aria-expanded"],"false");
  assert.equal(workoutContent.inert,true);
  workoutHead.click();
  const note=workoutContent.children.at(-1),timer=workoutContent.children[0];
  assert.equal(note.value,"Saved comment");
  assert.equal(timer.children[1].textContent,"00:30");
  note.value="Edited comment";note.oninput();
  workoutHead.click();workoutHead.click();
  assert.equal(workoutContent.inert,false);
  assert.equal(workoutContent.children.at(-1),note);
  assert.equal(note.value,"Edited comment");
  assert.equal(workoutContent.children[0],timer);

  const event={delta:-1,week:"2026-12-28",date:"2026-12-30",start:"10:00",end:"11:00",
    createdAt:"2026-12-31T16:05:00+00:00",operationLocal:"2027-01-01 01:05",timezone:"Asia/Chita",markAtEvent:"absent"};
  const charge=context.chargeRow(event).children;
  const words=node=>[node.textContent,...(node.children||[]).map(words)].join(" ");
  assert.match(words(charge[0]),/30.12.2026.*10:00–11:00.*Пропуск.*Возвращено.*[+]1/);
  assert.match(words(charge[1]),/01.01.2027.*01:05.*Asia\/Chita/);
  assert.equal(charge[0].attrs["aria-expanded"],"false");
  assert.equal(charge[1].children[0].inert,true);
  charge[0].click();
  assert.equal(charge[0].attrs["aria-expanded"],"true");
  assert.equal(charge[1].children[0].inert,false);
  charge[0].click();
  assert.equal(charge[1].children[0].inert,true);
  const old=context.chargeRow({delta:1,week:event.week,createdAt:event.createdAt}).children;
  assert.match(words(old[0]),/Неделя с 28.*Списано.*−1/);
  assert.match(words(old[1]),/202[67].*время устройства/);
  assert.equal(context.lessons(1),"1 занятие");
  assert.equal(context.lessons(22),"22 занятия");
  assert.equal(context.lessons(11),"11 занятий");
  const receipt={kind:"receipt",receiptId:"one",units:10,paidOn:"2026-12-19",amountMinor:1000000};
  const ledger=new Element();
  context.ledgerHistory(ledger,{trainer:true,data:{paidMinor:0,events:[{...receipt,kind:"reverse",createdAt:event.createdAt},receipt]}},true);
  assert.equal(words(ledger).split("10 занятий").length,2);
  assert.match(words(ledger),/Оплата отменена/);
  assert.doesNotMatch(words(ledger),/Отменить запись/);
  const balance=new Element();
  context.clientBalance(balance,{paidMinor:1100000,remainingUnits:9,purchasedUnits:11,usedUnits:2,prepaidUnits:9,expiredUnits:0,futureUnits:0});
  assert.match(words(balance),/9.*Остаток тренировок.*Начислено.*11.*Списано.*2.*Без срока действия.*9/);
  assert.doesNotMatch(words(balance),/Сгорело|Ещё не действует/);
  assert.match(context.sessionChargeText({trainingType:"regular",returned:true}),/отменено/);
  assert.match(context.sessionChargeText({trainingType:"regular",attendanceStatus:"absent"}),/Без списания/);
  assert.equal(context.sessionChargeText({trainingType:"personal",attendanceStatus:"absent"}),"");
  vm.runInContext("var busyBeforePeriodTest=busy;busy=false",context);
  const stats=new Element();
  const totals={presentCount:2,absentCount:1,chargedPresent:2,unchargedPresent:0,
    chargedAbsent:1,unchargedAbsent:0,personalPresent:0,personalAbsent:0};
  context.renderAttendanceStats(stats,{...totals,attendanceMonths:[
    {...totals,month:"2027-01",presentCount:0,chargedPresent:0},
    {...totals,month:"2026-12",absentCount:0,chargedAbsent:0}]});
  const [periodField,summary]=stats.children;
  const period=periodField.children[1];
  assert.equal(period.className,"secondary profile-choice");
  assert.match(words(summary),/2 Посещено.*1 Пропущено/);
  function selectPeriod(index){
    period.onclick();
    const picker=elements["payment-picker"];
    assert.equal(picker.children.length,5);
    assert.equal(picker.dataset.compact,"true");
    assert.equal(picker.children[Number(period.value)+1].attrs["aria-pressed"],"true");
    assert.equal(picker.children[index+1].className,"secondary choice-option");
    picker.children[index+1].onclick();
  }
  selectPeriod(1);
  assert.match(words(summary),/0 Посещено.*1 Пропущено.*Списано 0 1/);
  selectPeriod(2);
  assert.match(words(summary),/2 Посещено.*0 Пропущено.*Списано 2 0/);
  selectPeriod(0);
  assert.match(words(summary),/2 Посещено.*1 Пропущено/);
  // The same compact menu stays inside the visible keyboard viewport and
  // outside dismissal does not commit a value.
  const shortPicker=elements["payment-picker"];
  context.window.visualViewport={width:320,height:260,offsetLeft:20,offsetTop:200};
  shortPicker.offsetWidth=288;shortPicker.offsetHeight=228;
  period.getBoundingClientRect=()=>({left:35,top:370,bottom:418,width:220,height:48});
  period.onclick();
  assert.equal(shortPicker.style.maxWidth,"288px");
  assert.equal(shortPicker.style.maxHeight,"228px");
  assert.equal(shortPicker.style.left,"36px");
  assert.equal(shortPicker.style.top,"216px");
  shortPicker.getBoundingClientRect=()=>({left:36,right:324,top:216,bottom:444});
  shortPicker.handlers.click[0]({target:shortPicker,clientX:40,clientY:225});
  assert.equal(shortPicker.open,true);
  shortPicker.handlers.click[0]({target:shortPicker,clientX:24,clientY:210});
  assert.equal(shortPicker.open,false);
  assert.equal(period.value,"0");
  delete context.window.visualViewport;

  const longStats=new Element();
  context.renderAttendanceStats(longStats,{...totals,attendanceMonths:Array.from({length:6},(_,i)=>({...totals,month:"2026-0"+(i+1),presentCount:i+1}))});
  const longPeriod=longStats.children[0].children[1];
  longPeriod.onclick();
  const longPicker=elements["payment-picker"],wheel=longPicker.children[1].children[0];
  assert.equal(wheel.attrs["role"],"spinbutton");
  assert.equal(longPicker.dataset.compact,"false");
  assert.equal(longPicker.style.maxHeight,"");assert.equal(longPicker.style.maxWidth,"");
  assert.equal(wheel.children.length,7);
  wheel.scrollTop=6*44;
  longPicker.children[2].onclick();
  assert.equal(longPeriod.value,"6");
  assert.match(words(longStats.children[1]),/6 Посещено/);
  const plan={rows:[],data:{exercises:[{id:"sample1",revision:1,name:"Гребной тренажёр",category:"cardio",unit:"minutes"},{id:"sample2",revision:1,name:"Жим лёжа",category:"chest",unit:"kg"}]}};
  context.workoutPicker(plan,()=>{});
  const parentPicker=elements["payment-picker"],filter=parentPicker.children[0],searchRegion=parentPicker.children[1],list=searchRegion.children[0];
  list.children[0].onclick();
  filter.onclick();
  const nestedPicker=elements["choice-picker"];
  assert.ok(parentPicker.open&&nestedPicker.open);
  nestedPicker.children[1].children[0].scrollTop=4*44;
  nestedPicker.children[2].onclick();
  assert.equal(filter.value,"chest");
  assert.ok(parentPicker.open&&!nestedPicker.open);
  assert.equal(list.children.length,1);
  assert.equal(list.children[0].textContent,"Жим лёжа");
  assert.equal(parentPicker.children[2].disabled,false);
  parentPicker.children[2].onclick();
  assert.equal(plan.rows[0].exerciseId,"sample1");
    vm.runInContext("busy=busyBeforePeriodTest",context);
  elements["app-theme-system"].click();
  assert.equal(storedTheme,"system");
  assert.equal(doc.documentElement.dataset.theme,"light");
  media.matches=true;themeChanged();
  assert.equal(doc.documentElement.dataset.theme,"dark");
  elements["app-theme-light"].click();
  media.matches=false;themeChanged();media.matches=true;themeChanged();
  assert.equal(doc.documentElement.dataset.theme,"light");
  elements["app-theme-dark"].click();assert.equal(doc.documentElement.dataset.theme,"dark");
  assert.equal(doc.documentElement.dataset.themeMode,"dark");
  assert.equal(elements["app-glass-blur"].value,"7");
  assert.equal(doc.documentElement.style["--td-glass-blur"],"7px");
  const blur=elements["app-glass-blur"];
  blur.value="16";for(const handler of blur.handlers.input)handler({target:blur});
  assert.equal(storedBlur,"16");assert.equal(doc.documentElement.style["--td-glass-blur"],"16px");
  assert.equal(elements["app-glass-blur-value"].textContent,"16 dp");
  blur.value="-10";for(const handler of blur.handlers.input)handler({target:blur});
  assert.equal(storedBlur,"0");assert.equal(doc.documentElement.style["--td-glass-blur"],"0px");
  blur.value="invalid";for(const handler of blur.handlers.input)handler({target:blur});
  assert.equal(storedBlur,"0");
  assert.equal(vm.runInContext("normalizeGlassBlur(50)",context),16);
  assert.equal(vm.runInContext('noticeText({kind:"chat_message",week:"2026-12-14",data:{}})[0]',context),"Новое сообщение");
  for(let i=0;i<50&&state().busy;i++)await new Promise(r=>setImmediate(r));
  assert.equal(state().navReady,false);
  assert.equal(elements["startup-screen"].hidden,false);
  assert.equal(elements["startup-error"].hidden,false);
  assert.equal(elements["app-dock"].hidden,true);
  offline=false;
  elements["startup-retry"].click();await settled();
  assert.equal(elements["startup-screen"].hidden,true);
  check("calendar","calendar");
  dock[1].click();await settled();check("workouts","workouts");
  assert.equal(history.state.day,"2026-12-14");
  const workoutBody=elements["workouts-body"];
  assert.equal(workoutBody.children[0].className,"workout-date-hero");
  assert.equal(workoutBody.children[0].children[0].textContent,"14");
  assert.match(workoutBody.children[0].children[1].children[1].textContent,/декабря 2026/);
  assert.equal(workoutBody.children[1].children[0].textContent,"Выбрать клиента");
  assert.equal(workoutBody.children[1].children[1].children.length,1);
  const workoutGrid=workoutBody.children[2].children[1];
  assert.ok(workoutGrid.children.some(e=>e.attrs["aria-label"]==="14.12.2026 · состоялась"));
  const pendingDay=workoutGrid.children.find(e=>e.attrs["aria-label"]==="15.12.2026 · не завершена");
  assert.ok(pendingDay);pendingDay.click();await settled();assert.equal(history.state.day,"2026-12-15");
  assert.equal(workoutBody.children[0].children[0].textContent,"15");
  workoutBody.children[2].children[1].children.find(e=>e.attrs["aria-label"]==="31.12.2026").click();await settled();
  assert.equal(workoutBody.children[0].children[0].textContent,"31");
  assert.equal(workoutBody.children.at(-1).textContent,"На этот день тренировок нет.");
  workoutBody.children[2].children[0].children[2].click();await settled();
  assert.equal(workoutBody.children[0].children[0].textContent,"1");
  assert.match(workoutBody.children[0].children[1].children[1].textContent,/января 2027/);
  dock[0].click();await settled();check("calendar","calendar");
  {
    const page=vm.runInContext('paymentPage={gid:"g1",uid:"u1",trainer:true,member:{id:"u2"},path:"/groups/g1/payments",data:{paymentsBefore:"2",events:[{revision:2}]}}',context);
    const list=new Element();
    context.olderOperations(list,page,"payments",page.data,page.data.events,e=>e.revision);
    const more=list.children[0];
    let removed=false,inserted=[];
    more.before=(...rows)=>inserted.push(...rows);
    more.remove=()=>{removed=true;};
    more.click();more.click();await settled();
    assert.deepEqual(inserted,[1]);
    assert.equal(page.data.events.length,2);
    assert.ok(removed);
    const older=new Element(),card={trainingBefore:"cursor",history:[]};
    let size=0;
    context.olderOperations(older,page,"training",card,card.history,e=>e.date,()=>{size=card.history.length;});
    const button=older.children[0];
    assert.match(button.textContent,/тренировки/);
    button.before=value=>assert.equal(value,"2026-01-01");
    button.remove=()=>{removed=true;};
    removed=false;
    button.click();await settled();
    assert.equal(size,1);assert.ok(removed);
    vm.runInContext("paymentPage=null",context);
  }
  {
    assert.equal(context.numericDate("2027-01-02"),"02.01.2027");
    assert.equal(context.displayDate("2026-12-25",{day:"numeric",month:"long"}),"25.12.2026");
    const profile={revision:3,fullName:"",age:null,heightCm:null,goal:"strength",experience:"some",preferredDays:[1],monthlyGoal:"Synthetic technique goal",preferredStart:"09:00",preferredEnd:"11:30"};
    const card={name:"Synthetic Client",trainingType:"regular",profile,history:[]};
    const p={gid:"g1",uid:"u1",trainer:true,member:{id:"u2"},path:"/groups/g1/payments",data:{card,paidMinor:1000000,remainingUnits:10,presentCount:0,absentCount:0},screen:"goals",editing:true};
    const overview=new Element();context.renderCardHome(p,overview);
    const rows=overview.children.flatMap(e=>e.children).map(e=>e.dataset?.section).filter(Boolean);
    assert.deepEqual(rows,["profile","goals","health","balance","receipts","charges"]);
    const trainingHome=new Element();context.renderTrainingHome({...p,trainingDay:calendar.today},trainingHome);
    assert.deepEqual(trainingHome.children.flatMap(e=>e.children).map(e=>e.dataset?.section).filter(Boolean),["format","program","training","attendance","progress"]);
    assert.equal(overview.children[2].textContent,"Внести оплату");
    const personalOverview=new Element();
    context.renderCardHome({...p,data:{...p.data,card:{...card,trainingType:"personal"}}},personalOverview);
    assert.equal(personalOverview.children[2].textContent,"Оплата персональных тренировок");
    const clientOverview=new Element();context.renderCardHome({...p,trainer:false},clientOverview);
    assert.ok(!clientOverview.children.some(e=>e.textContent==="Внести оплату"));
    const details=new Element();context.renderClientCard({...p,editing:false,screen:"profile"},details);
    assert.ok(details.children.some(e=>e.textContent==="Изменить"));
    assert.ok(!details.children.some(e=>e.textContent.includes("Цель")));
    const nameRow=details.children.find(e=>e.className==="profile-block").children[0];
    assert.equal(nameRow.children[0].textContent,"ФИО");
    assert.equal(nameRow.children[1].textContent,card.name);
    const privateHistory=new Element();context.renderCardHome({...p,data:{...p.data,personal:{sessions:[],events:[{}]}}},privateHistory);
    assert.ok(privateHistory.children.flatMap(e=>e.children).some(e=>e.dataset?.section==="personal"));
    const view=new Element();
    context.renderClientCard(p,view);
    assert.ok(!view.children.some(e=>e.textContent?.startsWith("ФИО")));
    const field=title=>view.children.find(e=>e.textContent===title).children[0];
    const monthly=field("Цель на ближайший месяц (необязательно)");
    const start=field("Предпочтительное время с (необязательно)"),end=field("Предпочтительное время до (необязательно)");
    assert.equal(monthly.value,profile.monthlyGoal);assert.equal(start.value,"09:00");assert.equal(end.value,"11:30");
    const save=view.children.find(e=>e.textContent==="Сохранить анкету");
    end.value="08:00";save.click();await settled();assert.equal(cardPayload,null);
    end.value="12:30";monthly.value="Synthetic revised goal";save.click();await settled();
    assert.equal(cardPayload.monthlyGoal,"Synthetic revised goal");assert.equal(cardPayload.preferredStart,"09:00");assert.equal(cardPayload.preferredEnd,"12:30");
    const read=new Element();context.renderClientCard({...p,trainer:false},read);
    const fieldsRead=read.children.filter(e=>e.className==="profile-block").flatMap(e=>e.children).map(row=>row.children[1].textContent);
    assert.ok(fieldsRead.includes("Synthetic technique goal"));
    assert.ok(fieldsRead.includes("09:00–11:30"));
    assert.ok(!read.children.some(e=>e.textContent==="Сохранить анкету"));
    card.profile.clientSubmitted=false;card.profile.initialWeightKg=null;
    const first=new Element();context.renderClientCard({...p,trainer:false,member:null},first);
    assert.ok(first.children.some(e=>e.textContent==="Заполнить анкету один раз"));
    assert.ok(!first.children.some(e=>e.textContent?.includes("Назначить персональный формат")));
    first.children.find(e=>e.textContent==="Первоначальный вес, кг (необязательно)").children[0].value="75.5";
    first.children.find(e=>e.textContent==="Заполнить анкету один раз").click();await Promise.resolve();
    assert.equal(elements["app-confirm-dialog"].open,true);
    elements["app-confirm-no"].click();await settled();
    assert.equal(cardPayload.action,"card_profile");
    first.children.find(e=>e.textContent==="Заполнить анкету один раз").click();await Promise.resolve();
    assert.equal(elements["app-confirm-dialog"].open,true);elements["app-confirm-yes"].click();await settled();
    assert.equal(cardPayload.action,"card_initial");assert.equal(cardPayload.initialWeightKg,75.5);assert.ok(!("clientId" in cardPayload));

  }
  {
    vm.runInContext('paymentPage={gid:"g1",uid:"u1",trainer:true,member:{id:"u2"},data:{},pending:null};healthPage={p:paymentPage,path:"/groups/g1/health-form",data:{revision:0,consent:false,consentVersion:1}};renderHealth()',context);
    assert.ok(elements["payments-body"].children.some(e=>e.textContent==="Клиент ещё не предоставил согласие или отозвал его."));
    vm.runInContext('paymentPage.trainer=false;renderHealth()',context);
    const form=elements["payments-body"].children;
    assert.ok(form.some(e=>e.textContent==="БАДы (что, сколько, кем назначены) (необязательно)"));
    assert.ok(form.some(e=>e.textContent==="Сохранить анкету и согласие"));
    vm.runInContext('healthPage.data={revision:1,consent:true,fields:{chronic:"Synthetic private value"}};renderHealth()',context);
    assert.ok(elements["payments-body"].children.some(e=>e.textContent==="Synthetic private value"));
    assert.ok(elements["payments-body"].children.some(e=>e.textContent==="Отозвать согласие"));
    assert.ok(!elements["payments-body"].children.some(e=>e.textContent==="Сохранить изменения"));
    context.closePayments();assert.equal(elements["payments-body"].children.length,0);
  }
  {
    const saved={...req};
    group.role=calendar.role="client";
    Object.assign(req,{role:"client",days,duration:60,trainingType:"regular",response:null});
    await context.openGroup(group.id,false,false);
    await context.loadCalendar();
    assert.equal(elements["diary-requests-open"].hidden,true);
    assert.equal(elements["group-label"].textContent,"Анкета");
    const panel=elements["client-request"];
    const pick=()=>panel.children.find(c=>c.className==="request-slots").children[0].click();
    pick();elements["week-days"].children[1].click();pick();
    assert.equal(await context.mayLeaveRequests(),false);
    panel.children.find(c=>c.textContent==="Отправить заявку").click();await settled();
    assert.equal(req.response.revision,1);
    assert.deepEqual(Object.keys(req.response.selections),[days[0].date,days[1].date]);
    assert.ok(await context.mayLeaveRequests());
    pick();panel.children.find(c=>c.textContent==="Сохранить изменения").click();await settled();
    assert.equal(req.response.revision,2);
    req.state="closed";await context.loadCalendar();
    assert.ok(!panel.children.some(c=>c.className==="request-slots"));
    await context.openGroup(group.id);
    assert.equal(elements["group-add-open"].hidden,true);assert.equal(elements["group-settings-open"].hidden,true);
    elements["group-add-open"].click();assert.ok(!elements["group-action-menu"].open);
    group.role=calendar.role="trainer";
    for(const k of Object.keys(req))delete req[k];
    Object.assign(req,saved);
    await context.openGroup(group.id,false,false);
    await context.loadCalendar();
    assert.equal(elements["group-label"].textContent,"Группа");
  }
  assert.equal(elements["header-back"].hidden,true);
  assert.equal(elements["diary-requests-open"].hidden,false);
  elements["week-label"].click();await settled();
  assert.equal(elements["month-dialog"].open,true);
  const entries=elements["month-detail"].children;
  assert.equal(entries[1].textContent,"Посетили 2 · Пропустили 1 · Списано 1");
  assert.equal(entries[2].children[3].textContent,"Посетил · без списания");
  assert.equal(entries[2].children[5].textContent,"Не пришёл · списано");
  assert.match(entries[3].children[3].textContent,/оплачено 2.500 ₽/);
  assert.match(entries[4].textContent,/Оплаты за день · 2.000 ₽/);
  assert.equal(elements["calendar-archive-open"].hidden,true);
  assert.equal(elements["month-legend"].hidden,false);
  assert.equal(saved?.entries.g1["calendar/month"],undefined);
  assert.equal(vm.runInContext('mondayOf("2027-01-03")',context),"2026-12-28");
  elements["month-journal"].click();
  assert.equal(elements["journal-wrap"].open,true);
  assert.equal(elements["month-journal"].attrs["aria-expanded"],"true");
  elements["month-journal"].click();
  assert.equal(elements["journal-wrap"].open,false);
  elements["month-title"].click();
  assert.equal(elements["month-journal"].hidden,true);
  assert.equal(elements["month-grid"].children[0].children.length,13);
  assert.equal(elements["month-grid"].children[0].children[2].children[1].children.length,34);
  elements["month-close"].click();
  assert.equal(elements["month-detail"].children.length,0);
  assert.equal(elements["week-days"].children[0].children[1].textContent,"14");
  vm.runInContext('calendarData.requestState="open";calendarData.days[0].slots.push({requests:[{id:"a"},{id:"b"}]},{requests:[{id:"a"}]});calendarData.days[0].unavailableRequests=[{id:"b"},{id:"c"}];renderCalendar(false)',context);
  assert.equal(elements["day-label"].textContent,"Заявок: 3");
  assert.equal(elements["week-days"].children[0].children[2].textContent,"");
  assert.match(elements["week-days"].children[0].attrs["aria-label"],/Заявок: 3/);
  assert.equal(vm.runInContext('diaryTotal({role:"trainer",draft:{sessions:[{date:"d",members:[{id:"a"},{id:"b"}]}]},publication:{state:"published"},publishedSessions:[{date:"d",members:[{id:"a"}]},{date:"e",members:[{id:"b"}]}]},{date:"d"}).count',context),1);
  {
    const day={date:"d"},data={role:"trainer",draft:{sessions:[]},review:{required:["d"],saved:[]}};
    const dot=()=>context.diaryDot(data,day);
    assert.equal(dot(),"day-dot");
    data.review.saved.push("d");
    assert.equal(dot(),"day-dot saved");
    data.publication={state:"published"};
    const session={id:"s",date:"d",trainingType:"regular",members:[{id:"a"},{id:"b"}]};
    data.publishedSessions=[session,{...session,date:"e",id:"other"},{...session,trainingType:"window",id:"window",members:[]}];
    assert.equal(dot(),"day-dot outstanding");
    data.attendance={s:{statuses:{a:"present",b:"unmarked"},editableMembers:["a","b"]}};
    assert.equal(dot(),"day-dot outstanding");
    data.attendance.s.statuses.b="absent";
    assert.equal(dot(),"");
    assert.equal(context.diaryTotal(data,day).count,2);
    delete data.attendance.s.statuses.b;
    assert.equal(dot(),"day-dot outstanding");
    data.attendance.s.editableMembers=["a"];
    assert.equal(dot(),"");
    data.publishedSessions.push({...session,id:"p",trainingType:"personal",members:[{id:"a"}]});
    assert.equal(dot(),"day-dot outstanding");
    data.attendance.p={statuses:{a:"absent"}};
    assert.equal(dot(),"");
    delete data.attendance.p;
    data.cancelledSessions=data.publishedSessions;
    data.publishedSessions=[];
    assert.equal(dot(),"");
    assert.equal(context.diaryDot({role:"client"},{date:"d",sessions:[session]}),"day-dot");
  }
  vm.runInContext('calendarData.days[0].slots.splice(-2);delete calendarData.days[0].unavailableRequests',context);
  vm.runInContext('calendarData.requestState="closed";calendarData.days[0].slots.push({requests:[]});renderCalendar(false)',context);
  assert.equal(elements["day-calendar"].children.length,1);
  assert.equal(elements["week-days"].children[0].children.length,2);
  vm.runInContext('delete calendarData.requestState;calendarData.days[0].slots.pop();renderCalendar(false)',context);
  req.remindableCount=1;
  req.clients=[{id:"u2",canRemind:true,name:"Synthetic Client",trainingType:"regular",response:null}];
  elements["diary-requests-open"].click();await settled();check("requests","calendar");
  assert.equal(elements["header-back"].hidden,false);
  assert.equal(elements["diary-requests-open"].hidden,true);
  // The week control uses a neutral shared lens, including archived weeks with no active tab.
  vm.runInContext('var previousRequestWeek=requestData.week;var liveMonday=mondayOf(new Date().toLocaleDateString("sv-SE",{timeZone:requestData.timezone}));requestData.week=liveMonday;renderRequests()',context);
  const weekControl=()=>elements["requests-body"].children.find(e=>e.className==="request-weeks kit-segments");
  assert.equal(weekControl().dataset.selected,"0");
  assert.deepEqual(weekControl().children.map(b=>b.attrs["aria-pressed"]),["true","false"]);
  vm.runInContext('requestData.week=shiftDay(liveMonday,7);renderRequests()',context);
  assert.equal(weekControl().dataset.selected,"1");
  assert.deepEqual(weekControl().children.map(b=>b.attrs["aria-pressed"]),["false","true"]);
  vm.runInContext('requestData.week=shiftDay(liveMonday,-7);renderRequests()',context);
  assert.equal(weekControl().dataset.selected,"-1");
  assert.deepEqual(weekControl().children.map(b=>b.attrs["aria-pressed"]),["false","false"]);
  vm.runInContext('requestData.week=previousRequestWeek;renderRequests()',context);
  const remindButton=elements["requests-body"].children.flatMap(e=>e.children).find(e=>e.textContent==="Уведомить");
  assert.ok(remindButton);
  remindButton.click();await settled();
  assert.match(elements["requests-feedback"].textContent,/Напоминание создано/);
  assert.equal(elements["requests-body"].children.flatMap(e=>e.children).some(e=>e.textContent==="Уведомить"),false);
  req.clients[0].response={revision:2,trainingType:"regular",noTraining:false,selections:{[req.week]:["08:00"]}};
  elements["requests-refresh"].click();await settled();
  const responseCard=elements["requests-body"].children.find(e=>e.children[0]?.textContent==="Synthetic Client");
  assert.equal(responseCard.children.length,2);
  assert.equal(elements["requests-archive-open"].hidden,true);
  assert.equal(elements["requests-refresh"].hidden,true);
  assert.ok(elements["requests-body"].children.flatMap(e=>e.children).some(e=>e.textContent==="Составить расписание"&&!e.disabled));
  // History is still available in the client view.
  req.role="client";req.days=days;req.response=req.clients[0].response;
  await vm.runInContext("loadRequests()",context);await settled();
  const historyPanel=vm.runInContext("requestHistoryPanel(requestData,null,requestData.response)",context),historyButton=historyPanel.children[0],historyContent=historyPanel.children[1];
  assert.equal(historyButton.textContent,"История заявки");
  historyButton.click();await settled();
  assert.equal(historyContent.children[0].children[0].textContent,"Версия 2");
  historyContent.children.find(e=>e.textContent==="Более ранние версии").click();await settled();
  assert.equal(historyContent.children[0].children[0].textContent,"Версия 1");
  assert.match(historyContent.children[0].children[2].children[0].textContent,/Не тренируется/);
  historyContent.children.find(e=>e.textContent==="К последним версиям").click();await settled();
  assert.equal(historyContent.children[0].children[0].textContent,"Версия 2");
  vm.runInContext("reqDirty(true)",context);
  assert.equal(elements["requests-archive-open"].disabled,true);
  const oldCalls=callCount;elements["requests-archive-open"].click();await settled();assert.equal(callCount,oldCalls);
  vm.runInContext("reqDirty(false)",context);
  elements["requests-archive-open"].click();await settled();
  assert.equal(elements["week-archive-dialog"].open,true);
  const archiveBody=elements["week-archive-body"];
  archiveBody.children.find(e=>e.textContent==="Более ранние недели").click();await settled();
  archiveBody.children[0].click();await settled();
  assert.equal(vm.runInContext("requestData.week",context),"2026-11-30");
  assert.equal(elements["week-archive-dialog"].open,false);
  assert.equal(archiveBody.children.length,0);
  await vm.runInContext("loadRequests()",context);await settled();
  req.role="trainer";delete req.response;delete req.days;req.clients=[];
  dock[2].click();await settled();check("group","group");
  assert.equal(elements["header-back"].hidden,true);
  assert.equal(historyContent.children.length,0); // no history retained after leaving the view
  const groupMarkup=html.slice(html.indexOf('id="group"'),html.indexOf('id="settings"'));
  assert.ok(groupMarkup.includes('id="members"'));
  assert.match(groupMarkup,/id="members" class="navigation-group"/);
  assert.match(groupMarkup,/id="group-action-menu"[\s\S]*id="invite-open"/);
  assert.doesNotMatch(groupMarkup,/id="group-settings-open"/);
  const profileMarkup=html.split('id="profile"')[1].split("</section>")[0];
  assert.match(profileMarkup,/class="navigation-group"[\s\S]*id="announcements-open"[\s\S]*id="support-open"/);
  assert.match(groupMarkup,/id="members"[\s\S]*id="group-action-menu"[\s\S]*id="invite-open"[\s\S]*id="group-create-open"/);
  assert.match(html,/id="chat-open"[\s\S]*id="group-settings-open"[\s\S]*id="group-add-open"[\s\S]*id="app-dock"/);
  assert.doesNotMatch(groupMarkup,/exercise-open/);
  assert.doesNotMatch(groupMarkup,/my-payments|group-join-open/);
  assert.match(html.split('id="profile"')[1].split('</section>')[0],/id="group-join-open" data-go="join" hidden/);
  assert.equal(elements["group-join-open"].hidden,true);
  assert.doesNotMatch(html.split('id="profile"')[1].split('</section>')[0],/Мои группы|data-go="dashboard"/);
  assert.doesNotMatch(html,/id="my-payments"/);
  assert.match(html.split('id="profile"')[1].split('</section>')[0],/id="exercise-open"/);
  assert.equal(elements["group-title"].textContent,group.name);
  assert.equal(elements["group-switch"].hidden,true);
  assert.equal(elements["group-profile-details"].hidden,true);
  assert.equal(elements["group-role"].hidden,true);
  assert.equal(elements["join-open"].hidden,true);
  assert.equal(elements["group-create-open"].hidden,false);
  assert.equal(elements["group-add-open"].hidden,false);assert.equal(elements["group-settings-open"].hidden,false);
  elements["group-add-open"].click();assert.equal(elements["group-action-menu"].open,true);
  assert.equal(elements["group-add-open"].attrs["aria-expanded"],"true");
  elements["invite-open"].click();assert.equal(elements["invite-dialog"].open,true);assert.equal(elements["group-action-menu"].open,false);
  elements["invite-close"].click();assert.equal(elements["invite-dialog"].open,false);
  elements["group-add-open"].click();elements["group-create-open"].click();
  assert.equal(elements["group-create-dialog"].open,true);assert.equal(elements["group-action-menu"].open,false);
  elements["group-create-close"].click();assert.equal(elements["group-create-dialog"].open,false);
  elements["group-add-open"].click();context.appBack();assert.equal(elements["group-action-menu"].open,false);
  assert.equal(elements["group-add-open"].attrs["aria-expanded"],"false");
  vm.runInContext('account.canCreateGroup=false;updateShell()',context);assert.equal(elements["group-create-open"].hidden,true);
  vm.runInContext('account.canCreateGroup=true;updateShell()',context);
  assert.equal(elements["members"].children.length,1);
  assert.equal(elements["members"].children[0].children[0].children[0].textContent,"Synthetic Client");
  assert.equal(elements["group-gym"].textContent,"Synthetic gym");
  assert.equal(elements["group-address"].textContent,"Synthetic address");
  assert.equal(elements["group-logo"].hidden,false);

  elements["group-settings-open"].click();
  await settled();check("settings","group");
  assert.equal(elements["group-settings-open"].hidden,true);assert.equal(elements["group-add-open"].hidden,true);
  assert.equal(elements["group-profile-gym"].value,"Synthetic gym");
  assert.equal(elements["group-profile-address"].value,"Synthetic address");
  assert.equal(elements["group-profile-preview"].hidden,false);
  const beforeProfile=callCount;
  let filePickerOpened=0;elements["group-profile-file"].addEventListener("click",()=>filePickerOpened++);
  elements["group-profile-choose"].click();assert.equal(filePickerOpened,1);assert.equal(callCount,beforeProfile,"picking a logo must not save before confirmation");
  elements["group-profile-gym"].value="New gym";
  elements["group-profile-remove"].click();
  assert.equal(elements["group-profile-preview"].hidden,true);
  assert.equal(callCount,beforeProfile,"removing preview does not save before confirmation");
  elements["group-profile-form"].handlers.submit[0]({preventDefault(){}});
  await settled();
  assert.deepEqual(profilePayload,{revision:1,gym:"New gym",address:"Synthetic address",logo:null});
  assert.equal(elements["group-gym"].textContent,"New gym");
  assert.equal(elements["group-logo"].hidden,true);

  assert.equal(elements["group-settings-status"].textContent,"Данные сохранены");
  assert.match(html,/id="tariff-form"[\s\S]*id="group-settings-done"[\s\S]*id="group-settings-status"/);
  const tariffControl=elements["tariff-mode-control"].children[0],tariffBefore=elements["tariff-mode"].value,beforeTariffChoice=callCount;
  tariffControl.onclick();
  elements["payment-picker"].children.find(e=>e.value==="monthly").onclick();
  assert.equal(elements["tariff-mode"].value,"monthly");
  assert.equal(elements["tariff-count-field"].hidden,false);
  assert.equal(elements["tariff-count"].required,true);
  tariffControl.onclick();
  elements["payment-picker"].children.find(e=>e.value===tariffBefore).onclick();
  assert.equal(elements["tariff-mode"].value,tariffBefore);
  assert.equal(callCount,beforeTariffChoice,"tariff selection must not save before confirmation");
  elements["settings"].handlers.input[0]();
  assert.equal(elements["group-settings-status"].textContent,"");
  elements["group-settings-done"].click();await settled();check("group","group");
  history.back();await settled();check("requests","calendar");
  vm.runInContext("requestDirty=true",context);
  const before=callCount;await vm.runInContext("autoSync()",context);assert.equal(callCount,before);
  history.back();await settled();check("requests","calendar");
  assert.match(elements["requests-feedback"].textContent,/сохрани/);
  vm.runInContext("requestDirty=false",context);
  history.back();await settled();check("calendar","calendar");
  assert.equal(elements["diary-requests-open"].hidden,false);
  req.clients=[{id:"u2",canRemind:true,name:"Synthetic Client",trainingType:"regular",response:{revision:2,trainingType:"regular",noTraining:true,selections:{}}}];
  await vm.runInContext("refreshDiaryRequestsBadge()",context);
  assert.equal(elements["diary-requests-badge"].hidden,true); // previously reviewed
  vm.runInContext('calendarData.requestState="open"',context);
  req.clients[0].response.revision=3;
  req.state="closed";
  await vm.runInContext("refreshDiaryRequestsBadge()",context);
  assert.equal(elements["diary-requests-badge"].hidden,true);
  req.state="open";req.publication={state:"published"};
  await vm.runInContext("refreshDiaryRequestsBadge()",context);
  assert.equal(elements["diary-requests-badge"].hidden,true);
  delete req.publication;
  await vm.runInContext("refreshDiaryRequestsBadge()",context);
  assert.equal(elements["diary-requests-badge"].textContent,"1");
  elements["week-days"].children[2].click();await settled();
  elements["diary-requests-open"].click();await settled();check("requests","calendar");
  assert.equal(vm.runInContext("requestData.week",context),calendar.week);
  elements["header-back"].click();await settled();check("calendar","calendar");
  await vm.runInContext("refreshDiaryRequestsBadge()",context);
  assert.equal(elements["diary-requests-badge"].hidden,true);
  assert.equal(vm.runInContext("selectedDate",context),"2026-12-16");
  dock[0].click();await settled();check("calendar","calendar");
  assert.equal(vm.runInContext("selectedDate",context),calendar.today);
  assert.equal(elements["calendar-today"],undefined);
  req.role="trainer";delete req.response;delete req.days;req.clients=[];
  elements["content-scroll"].scrollTop=123;
  await vm.runInContext("autoSync()",context);check("calendar","calendar");
  assert.equal(elements["content-scroll"].scrollTop,123);
  doc.visibilityState="hidden";const hiddenCount=callCount;await vm.runInContext("autoSync()",context);assert.equal(callCount,hiddenCount);doc.visibilityState="visible";
  dock[3].click();await settled();check("profile","profile");
  assert.equal(elements["exercise-open"].hidden,false);
  // Profile must keep role authorization and offline availability separate from appearance.
  vm.runInContext('updateProfileControls(true,{canCreateGroup:false},[{role:"client",name:"Synthetic"},{role:"client",name:"Other"}],{role:"client",name:"Synthetic"},false,false)',context);
  assert.equal(elements["support-open"].hidden,true);
  assert.equal(elements["exercise-open"].hidden,true);
  assert.equal(elements["profile-switch"].hidden,false);
  assert.equal(elements["group-join-open"].hidden,false);
  vm.runInContext('updateProfileControls(true,{canCreateGroup:false},[{role:"client",name:"Synthetic"}],{role:"client",name:"Synthetic"},true,false)',context);
  assert.equal(elements["recovery-create-open"].disabled,true);
  assert.equal(elements["edit-name"].disabled,true);
  assert.equal(elements["group-join-open"].disabled,true);
  assert.equal(elements["logout"].disabled,false);
  vm.runInContext('updateShell()',context);
  assert.equal(elements["exercise-open"].hidden,false);
  vm.runInContext('exercisePage={data:{exercises:[{id:"base:squat",name:"Test",custom:false,category:"legs",unit:"kg",revision:0,archived:false}]},query:"",category:"",archive:false};renderExercises()',context);
  const exerciseBody=elements["exercise-body"];
  assert.equal(exerciseBody.children.at(-1).children.length,1);
  const tabs=exerciseBody.children[1];
  assert.equal(tabs.className,"kit-segments");
  tabs.children[1].onclick();
  assert.equal(tabs.dataset.selected,"1");
  assert.equal(exerciseBody.children.at(-1).children.length,0);
  assert.equal(elements["exercise-add"].hidden,true);
  tabs.children[0].onclick();
  assert.equal(tabs.dataset.selected,"0");
  assert.equal(exerciseBody.children.at(-1).children.length,1);
  assert.equal(elements["exercise-add"].hidden,false);
  const search=elements["exercise-search"],clear=elements["exercise-search-clear"];
  assert.equal(clear.disabled,true);
  search.value="nonexistent";search.oninput();
  assert.equal(exerciseBody.children.at(-1).children.length,0);
  assert.equal(clear.disabled,false);
  clear.onclick();
  assert.equal(search.value,"");
  assert.equal(clear.disabled,true);
  assert.equal(exerciseBody.children.at(-1).children.length,1);
  exerciseBody.children.at(-1).children[0].onclick();
  assert.equal(elements["exercise-title"].textContent,"Изменить упражнение");
  assert.ok(exerciseBody.children.some(x=>x.textContent==="В архив"));
  assert.equal(elements["exercise-search-bar"].hidden,true);
  elements["exercise-close"].click();
  assert.equal(elements["exercise-title"].textContent,"Справочник упражнений");
  elements["exercise-add"].onclick();
  assert.equal(elements["exercise-title"].textContent,"Новое упражнение");
  assert.ok(elements["exercise-add"].hidden);
  elements["exercise-close"].click();
  elements["exercise-close"].click();
  elements["announcements-open"].click();await settled();
  assert.equal(elements["announcements-dialog"].open,true);
  assert.equal(elements["announcements-body"].children[0].children[1].textContent,"<test>");
  elements["announcements-close"].click();
  assert.equal(elements["announcements-dialog"].open,false);
  assert.equal(elements["announcements-body"].children.length,0);
  vm.runInContext('supportPage={data:{tickets:[]},detail:null,creating:false};renderSupport()',context);
  assert.equal(elements["support-body"].children[0].textContent,"Обращений пока нет");
  assert.equal(elements["support-body"].children.at(-1).textContent,"Новое обращение");
  vm.runInContext('supportPage.creating=true;renderSupport()',context);
  assert.equal(elements["support-title"].textContent,"Новое обращение");
  assert.equal(elements["support-body"].children.at(-1).disabled,true);
  vm.runInContext('closeSupport()',context);
  assert.equal(elements["account-name"].textContent,account.name);
  assert.equal(elements["header-back"].hidden,true);
  elements["theme"].click();await settled();
  assert.equal(state().activeView,"app-settings");assert.equal(elements["app-dock"].hidden,true);
  await new Promise(r=>setImmediate(r));
  assert.equal(elements["push-settings-panel"].hidden,false);
  assert.equal(elements["push-chat"].checked,true);
  assert.equal(elements["push-schedule"].checked,true);
  assert.equal(elements["push-save"].disabled,true);
  elements["push-chat"].checked=false;
  elements["push-chat"].handlers.change[0]();
  assert.equal(elements["push-save"].disabled,false);
  elements["push-chat"].checked=true;
  elements["push-chat"].handlers.change[0]();
  assert.equal(elements["push-save"].disabled,true);
  assert.equal(elements["push-device-toggle"].disabled,true);
  elements["app-settings-done"].click();await settled();check("profile","profile");
  await vm.runInContext("notificationPoll()",context);await settled();
  assert.equal(elements["chat-dock-badge"].hidden,false);
  assert.equal(elements["chat-dock-badge"].textContent,"3");
  assert.equal(elements["support-open"].textContent,"Техническая поддержка · 2");
  supportUnavailable=true;
  await vm.runInContext("notificationPoll()",context);await settled();
  assert.equal(elements["chat-dock-badge"].hidden,false);
  assert.equal(elements["chat-dock-badge"].textContent,"3");
  assert.equal(elements["support-open"].textContent,"Техническая поддержка");
  supportUnavailable=false;
  await vm.runInContext("notificationPoll()",context);await settled();
  assert.equal(elements["support-open"].textContent,"Техническая поддержка · 2");
  elements["chat-open"].click();await settled();check("chat","profile");
  assert.equal(elements["chat-dock-badge"].hidden,true);
  assert.equal(elements["chat-messages"].children[0].children[1].textContent,"<test>");
  // Safari scrolls while the on-screen keyboard reduces the visual viewport.
  const classes=new Set();
  body.classList.toggle=(name,on)=>on?classes.add(name):classes.delete(name);
  context.navigator.maxTouchPoints=5;
  doc.activeElement=elements["chat-text"];
  context.window.visualViewport={height:844,offsetTop:0,scale:1};
  context.sizeChat();
  assert.ok(classes.has("chat-typing"));
  context.window.visualViewport={height:410,offsetTop:240,scale:1};
  context.sizeChat();
  assert.equal(body.style["--chat-height"],"410px");
  assert.equal(body.style["--chat-top"],"240px");
  doc.activeElement=null;
  context.sizeChat();
  assert.ok(classes.has("chat-typing"));
  context.window.visualViewport={height:844,offsetTop:0,scale:1};
  context.sizeChat();
  assert.ok(!classes.has("chat-typing"));
  const bubble=elements["chat-messages"].children[0],chatMenu=elements["chat-menu"];
  assert.equal(bubble.children[2].children.length,1);
  const ticks=[];
  context.navigator.vibrate=ms=>ticks.push(ms);
  function dragChat(x,y){
    const sample={pointerId:1,button:0,target:{closest:()=>null},clientX:0,clientY:0};
    bubble.handlers.pointerdown[0](sample);
    const end={...sample,clientX:x,clientY:y};
    bubble.handlers.pointermove[0](end);bubble.handlers.pointermove[0](end);bubble.handlers.pointerup[0](end);
  }
  dragChat(14,86);assert.equal(elements["chat-reply"].hidden,true);
  assert.equal(ticks.length,0);
  dragChat(65,4);assert.equal(elements["chat-reply"].hidden,false);
  assert.equal(elements["chat-reply"].children[0].children[1].textContent,"<test>");
  elements["chat-reply"].children[1].click();
  assert.equal(elements["chat-reply"].hidden,true);
  chatMenu.offsetWidth=280;chatMenu.offsetHeight=220;
  bubble.getBoundingClientRect=()=>({left:40,top:700,bottom:750,width:200,height:50});
  bubble.handlers.pointerdown[0]({pointerId:1,button:0,target:{closest:()=>null},clientX:10,clientY:20});
  await new Promise(resolve=>setTimeout(resolve,510));
  assert.equal(chatMenu.open,true);
  assert.equal(chatMenu.style.top,"476px");
  assert.equal(chatMenu.style["--popup-origin-y"],"220px");
  assert.deepEqual(ticks,[9,9]);
  assert.equal(chatMenu.children[0].children.length,5);
  assert.deepEqual(chatMenu.children.slice(1).map(b=>b.textContent),["Ответить","Закрепить","Удалить"]);
  chatMenu.children[1].click();
  assert.equal(elements["chat-reply"].hidden,false);
  elements["chat-reply"].children[1].click();
  vm.runInContext("chatPage.canModerate=false",context);
  bubble.handlers.contextmenu[0]({preventDefault(){}});
  assert.equal(chatMenu.children.length,2);
  chatMenu.close();
  assert.equal(elements["chat-pinned"].hidden,true);
  assert.equal(elements["chat-photo-view"].hidden,true);
  assert.equal(elements["chat-photo-file"].disabled,false);
  assert.match(html,/id="chat-text" autocapitalize="sentences"/);
  assert.ok(!elements["chat-photo-confirm"]);
  vm.runInContext(`
    globalThis.originalChatMutation=chatMutation;
    chatMutation=async(action,body)=>{globalThis.combined={action,body};};
    chatPhotoPending={gid:currentGroup.id,uid:account.id,id:"fixture",jpeg:"fixture"};
    chatReplyId=1;
  `,context);
  elements["chat-text"].value="С тренировки";
  elements["chat-form"].handlers.submit[0]({preventDefault(){}});
  await settled();
  assert.equal(context.combined.action,"photo");
  assert.equal(context.combined.body.text,"С тренировки");
  assert.equal(context.combined.body.jpeg,"fixture");
  assert.equal(context.combined.body.replyToId,1);
  elements["chat-detach"].click();
  assert.equal(vm.runInContext("chatPhotoPending",context),null);
  vm.runInContext("chatMutation=originalChatMutation;chatReplyId=null",context);
  vm.runInContext('renderChatPin({pinned:{id:1,author:"Synthetic",text:"<pin>"},canModerate:false})',context);
  assert.equal(elements["chat-pinned"].hidden,false);
  assert.equal(elements["chat-pinned"].children[2].textContent,"<pin>");
  assert.equal(elements["chat-pinned"].children.length,3);
  vm.runInContext('renderChatPin(null)',context);
  assert.equal(elements["chat-pinned"].hidden,true);
  assert.equal(elements["header-back"].hidden,false);
  assert.equal(saved?.entries.g1.chat,undefined);
  elements["header-back"].click();await settled();check("profile","profile");
  elements["notifications-open"].click();await settled();
  assert.equal(elements["notifications-dialog"].open,true);
  assert.equal(elements["notifications-list"].children[0].children[0].textContent,"Открыт сбор заявок");
  assert.equal(elements["notifications-badge"].textContent,"1");
  assert.ok(elements["notifications-latest"].hidden);
  assert.equal(elements["notifications-read"].hidden,false);
  assert.equal(elements["notifications-clear"].hidden,false);
  await context.loadNotifications(7);
  assert.equal(elements["notifications-latest"].hidden,false);
  assert.ok(elements["notifications-read"].hidden);
  assert.ok(elements["notifications-clear"].hidden);
  elements["notifications-latest"].click();await settled();
  assert.ok(elements["notifications-latest"].hidden);
  elements["notifications-close"].click();
  assert.equal(elements["notifications-dialog"].open,false);
  assert.equal(elements["notifications-list"].children.length,0);
  // Draft mode uses the regular calendar, separately from availability alternatives.
  const sampleDraft={revision:1,assigned:1,requested:1,capacity:3,status:"optimal",sessions:[{date:calendar.week,start:"08:00",end:"09:00",trainingType:"regular",members:[{id:"u2",name:"Synthetic Client"}]}],unassigned:[],missingWindows:[]};
  calendar.draft=sampleDraft;calendar.days[0].slots[0].requests[0].id="u2";
  dock[0].click();await settled();check("calendar","calendar");
  assert.equal(elements["chat-messages"].children.length,0);
  assert.equal(elements["calendar-mode"],undefined,"diary follows the week state without tabs");
  vm.runInContext('calendarData.draft.sessions[0].members.push({id:"u3",name:"Partner"});renderCalendar(false)',context);
  const dots=vm.runInContext(`(()=>{
    const s={id:"s",trainingType:"regular"};
    const cal={role:"trainer",publication:{state:"published"},diaryCredits:{s:{a:true,b:false}},
      attendance:{s:{charges:{c:true}}}};
    return ["a","b","c","unknown"].map(id=>paymentMark(cal,s,id)?.[0]||null).concat([
      paymentMark({...cal,role:"client"},s,"a"),paymentMark({...cal,publication:null},s,"b"),
      paymentMark({...cal,diaryCredits:null},s,"b"),
      paymentMark(cal,{id:"p",trainingType:"personal"},"a")[0]]);
  })()`,context);
  assert.deepEqual(Array.from(dots),["credit","unpaid","paid",null,null,null,null,"unpaid"]);
  const outcomes=vm.runInContext(`diaryOutcomes({role:"trainer",publication:{state:"published"},
    attendance:{s:{statuses:{a:"present",b:"absent"},charges:{a:true}}}},
    {id:"s",trainingType:"regular",members:[{id:"a"},{id:"b"},{id:"c"}]})`,context);
  assert.deepEqual(Array.from(outcomes,r=>r.text),["Пришёл · Списано","Пропуск · Без списания",""]);
  for(const paid of [true,false]){
    assert.equal(vm.runInContext(`diaryOutcomes({role:"trainer",publication:{state:"published"},
      attendance:{s:{personalPaid:{a:${paid}}}}},{id:"s",trainingType:"personal",members:[{id:"a"}]})[0].text`,context),
      paid?"Оплачено":"Не оплачено");
  }
  const sharedCard=elements["day-calendar"].children[2].children[0];
  assert.equal(sharedCard.children[0].textContent,"Synthetic Client - Partner");
  assert.equal(sharedCard.children[1].className,"lesson-time");
  sharedCard.handlers.click[0]({target:sharedCard.children[0]});
  assert.equal(elements["draft-dialog-title"].textContent,"Тренировка");
  elements["draft-dialog-body"].children.find(b=>b.textContent==="Partner").click();
  assert.equal(elements["draft-dialog-title"].textContent,"Partner");
  elements["draft-dialog-cancel"].click();
  vm.runInContext("calendarData.draft.sessions[0].members.pop();renderCalendar(false)",context);
  const off=elements["day-off"],beforeOff=callCount;
  off.checked=true;off.handlers.change[0]();
  assert.equal(off.checked,false);assert.equal(callCount,beforeOff,"occupied day stays open");
  calendar.days[1].slots[0].requests=[{id:"u4",name:"Test Four",trainingType:"regular"}];
  vm.runInContext('selectedDate=calendarData.days[1].date;renderCalendar(false)',context);
  off.checked=true;off.handlers.change[0]();
  assert.equal(off.checked,true);assert.equal(off.disabled,true);
  await settled();assert.equal(elements["free-row"],undefined);
  assert.equal(off.checked,true);assert.equal(off.disabled,false);
  assert.ok(!elements["day-calendar"].children.some(c=>c.textContent==="Выходной"));
  off.checked=false;off.handlers.change[0]();await settled();
  assert.equal(elements["free-time"],undefined);
  assert.ok(!elements["day-calendar"].children.some(c=>["Добавить тренировку","Очистить черновик недели","Пересчитать расписание"].includes(c.textContent)));
  elements["day-calendar"].children[2].children[0].click();
  const chooser=elements["draft-dialog-body"];
  chooser.children.find(b=>b.textContent==="Выбрать из заявок").click();
  const accept=chooser.children.find(b=>b.textContent==="Сохранить");
  assert.equal(accept.disabled,true);
  chooser.children.find(b=>b.textContent==="Test Four").click();
  assert.equal(chooser.children.find(b=>b.textContent==="Test Four").className,"secondary choice-option");
  assert.equal(accept.disabled,false);
  vm.runInContext("const realSubmit=submitDraftEditor;submitDraftEditor=f=>{globalThis.addPayload=f}",context);
  accept.click();
  assert.deepEqual({...context.addPayload,members:[...context.addPayload.members]},{operation:"add",date:calendar.days[1].date,start:"08:00",trainingType:"regular",members:["u4"]});
  vm.runInContext("submitDraftEditor=realSubmit;closeDraftEditor();selectedDate=calendarData.week",context);
  vm.runInContext(`
    const savedCal=calendarData, originalSubmitWaiting=submitDraftEditor;
    calendarData=JSON.parse(JSON.stringify(savedCal));
    calendarData.waitingRevision=calendarData.draft.revision;
    calendarData.draft.unassigned=[{id:"u4",name:"Test Four",date:selectedDate,times:["08:00","09:00"]}];
    calendarData.days[0].waiting=[{id:"u4",choices:[{start:"08:00",trainingType:"regular",index:0},{start:"09:00",reason:"Нет мест"}]}];
    submitDraftEditor=f=>{globalThis.waitingPayload=f};renderCalendar(false);
  `,context);
  elements["day-calendar"].children.find(b=>b.className==="waiting-card").click();
  const waitingBody=elements["draft-dialog-body"];
  assert.ok(waitingBody.children.some(b=>b.textContent==="09:00 · Нет мест"&&b.handlers.click===undefined));
  const assign=waitingBody.children.find(b=>b.textContent==="Записать");
  assert.equal(assign.disabled,true);
  waitingBody.children.find(b=>b.textContent==="08:00 · Synthetic Client").click();
  assert.equal(assign.disabled,false);assign.click();
  assert.equal(context.waitingPayload.operation,"replace");
  assert.deepEqual([...context.waitingPayload.members],["u2","u4"]);
  vm.runInContext("submitDraftEditor=originalSubmitWaiting;closeDraftEditor();calendarData=savedCal;renderCalendar(false)",context);
  const beforeApproval=callCount;
  elements["day-calendar"].children.find(b=>b.textContent==="Утвердить неделю").click();
  assert.equal(elements["week-confirm"].open,true);
  assert.equal(elements["week-confirm-warning"].hidden,true);
  elements["week-confirm-cancel"].click();
  assert.equal(elements["week-confirm"].open,false);
  assert.equal(callCount,beforeApproval,"cancel must not publish the week");
  assert.equal(elements["day-calendar"].children[0].textContent,"Черновик недели");
  elements["day-calendar"].children[2].children[0].click();assert.equal(elements["draft-dialog"].open,true);
  assert.equal(vm.runInContext("draftEditor.index",context),0);
  const slotMenu=elements["draft-dialog-body"];
  slotMenu.children.find(b=>b.textContent==="Synthetic Client").click();
  assert.ok(slotMenu.children.some(b=>b.textContent==="Перенести тренировку"));
  assert.ok(slotMenu.children.some(b=>b.textContent==="Отменить тренировку"));
  assert.equal(slotMenu.children.find(b=>b.textContent==="Анкета").className,"navigation-row");
  assert.ok(slotMenu.children.some(b=>b.textContent==="Зарегистрировать оплату"));
  assert.equal(slotMenu.children.find(b=>b.textContent==="Остаток тренировок").className,"navigation-row");
  assert.ok(!slotMenu.children.some(b=>b.textContent==="Попробовать отметку"));
  elements["draft-dialog-cancel"].click();assert.equal(elements["draft-dialog"].open,false);
  vm.runInContext(`
    globalThis.beforeMarks=calendarData;
    calendarData={...calendarData,attendance:{finished:{editableMembers:["a","b"],statuses:{a:"present",b:"absent"},charges:{a:true,b:true}}}};
    openAttendance(calendarData,{date:"2026-12-17",id:"finished",trainingType:"regular",start:"08:00",end:"09:00",members:[{id:"a",name:"A"},{id:"b",name:"B"}]},"a");
  `,context);
  for(const [text,status,charge] of [["Не пришёл · списать занятие","absent",true],["Не пришёл · без списания","absent",false],["Пришёл · списать занятие","present",true],["Убрать отметку","unmarked",false]]){
    slotMenu.children.find(b=>b.textContent===text).click();
    assert.equal(vm.runInContext("JSON.stringify([attendanceEditor.statuses,attendanceEditor.charges])",context),JSON.stringify([{a:status},{a:charge}]));
  }
  vm.runInContext("closeDraftEditor();calendarData=beforeMarks",context);
  // A mixed submission keeps the successfully charged member out of every retry.
  const realFetch=context.fetch;
  for(const pay of [false,true]){
    const writes=[];
    context.fetch=async(path,options)=>{
      if(path.endsWith("/payments"))return {ok:true,json:async()=>({revision:2})};
      if(!path.endsWith("/attendance"))return realFetch(path,options);
      writes.push(JSON.parse(options.body));
      return {ok:true,json:async()=>({attendance:{revision:writes.length,editableMembers:["a","b"],
        statuses:writes.length===1?{a:"present"}:{a:"present",b:"absent"},charges:pay&&writes.length===2?{a:true,b:true}:{a:true}},
        unfunded:writes.length===1?["b"]:[]})};
    };
    vm.runInContext(`
      calendarData={...beforeMarks,publication:{state:"published",revision:1},attendance:{finished:{revision:0,editableMembers:["a","b"],statuses:{},charges:{}}}};
      openAttendance(calendarData,{date:"2026-12-17",id:"finished",trainingType:"regular",start:"08:00",end:"09:00",members:[{id:"a",name:"A"},{id:"b",name:"B"}]});
      attendanceEditor.statuses={a:"present",b:"absent"};attendanceEditor.charges={a:true,b:true};
    `,context);
    await vm.runInContext("submitAttendance()",context);
    assert.equal(writes[0].saveFundedSeparately,true);
    assert.equal(elements["draft-dialog-title"].textContent,"B");
    assert.ok(slotMenu.children.some(b=>b.textContent==="Зарегистрировать оплату"));
    if(pay){
      await vm.runInContext(`
        paymentPage={gid:currentGroup.id,uid:account.id,member:{id:"b"},trainer:true,path:"/payments",data:{revision:1},fromAttendance:attendanceEditor};
        run(()=>submitPayment({action:"receipt"}))
      `,context);
      assert.equal(writes.length,1);
    }
    assert.equal(slotMenu.children.find(b=>b.textContent===(pay?"Списать занятие":"Отметить без списания")).disabled,false);
    slotMenu.children.find(b=>b.textContent===(pay?"Списать занятие":"Отметить без списания")).click();
    await settled();
    assert.equal(writes.length,2);
    assert.equal(writes[1].revision,1);
    assert.deepEqual(writes[1].statuses,{b:"absent"});
    assert.deepEqual(writes[1].charges,{b:pay});
    assert.equal(elements["draft-dialog"].open,false);
    vm.runInContext("calendarData=beforeMarks",context);
  }
  context.fetch=realFetch;
  const moves=vm.runInContext(`(()=>{
    const people=["a","b","c"].map(id=>({id,trainingType:"regular"}));
    const slots=["08:00","09:00","10:00"].map((start,i)=>({start,end:["09:00","10:00","11:00"][i],requests:i?[people[0]]:people}));
    const cal={days:[{date:"2026-12-17",slots}],draft:{capacity:2,sessions:[0,1].map(i=>({...slots[i],date:"2026-12-17",trainingType:"regular",members:i?[people[2]]:people.slice(0,2)}))}};
    const times=id=>memberTimes(cal,0,id).join(",");
    const result=[times("a"),times("b"),times("c")];
    cal.draft.capacity=1;result.push(times("a"));
    cal.draft.capacity=3;cal.draft.sessions[1].trainingType="personal";result.push(times("a"));
    return result;
  })()`,context);
  assert.deepEqual([...moves],["09:00,10:00","09:00,10:00","","10:00","10:00"]);
  // Regroup options use the original session, same day, shared availability and free slots.
  const regroup=vm.runInContext(`(()=>{
    const source={date:calendarData.week,start:"08:00",end:"09:00",trainingType:"regular",members:[{id:"a"},{id:"b"}]};
    const target={...source,start:"09:00",end:"10:00",members:[{id:"c"}]};
    const requests=["a","b","c"].map(id=>({id,trainingType:"regular"}));
    const cal={draft:{capacity:3,sessions:[source,target]},days:[{date:source.date,slots:[{start:"08:00",end:"09:00",requests},{start:"09:00",end:"10:00",requests},{start:"10:00",end:"11:00",requests}]}]};
    const result=draftRegroupOptions(cal,0,"a");
    const full=draftRegroupOptions({...cal,draft:{...cal.draft,capacity:2}},0,"a");
    return [result.targets.map(t=>t.i).join(","),result.slots.map(t=>t.start).join(","),full.targets.length,draftRegroupOptions(cal,0,"unknown").slots.length].join("|");
  })()`,context);
  assert.equal(regroup,"1|10:00|0|0");
  const swaps=vm.runInContext(`(()=>{
    const source={date:calendarData.week,start:"08:00",end:"09:00",trainingType:"regular",members:[{id:"a"},{id:"b"}]};
    const target={...source,start:"09:00",end:"10:00",trainingType:"personal",members:[{id:"c"}]};
    const requests=[{id:"a",trainingType:"regular"},{id:"b",trainingType:"regular"},{id:"c",trainingType:"personal"}];
    const slots=[{start:"08:00",end:"09:00",requests},{start:"09:00",end:"10:00",requests}];
    const cal={draft:{capacity:2,sessions:[source,target,{...target,start:"10:00",trainingType:"window",members:[]},{...target,date:"2099-01-01"}]},days:[{date:source.date,slots}]};
    const valid=draftSwapTargets(cal,0).map(t=>t.i).join(",");
    const reverse=draftSwapTargets(cal,1).map(t=>t.i).join(",");
    slots[0]={...slots[0],requests:requests.filter(p=>p.id!=="c")};
    const invalid=draftSwapTargets(cal,0).length;
    return [valid,reverse,invalid,draftSwapTargets(cal,2).length].join("|");
  })()`,context);
  assert.equal(swaps,"1|0|0|0");
  const originalSwapRequests=calendar.days[0].slots[0].requests;
  const swapDay={...calendar.days[0],slots:[{start:"08:00",end:"09:00",requests:[...originalSwapRequests,{id:"u3",name:"Partner",trainingType:"regular"}]},{start:"09:00",end:"10:00",requests:[...originalSwapRequests,{id:"u3",name:"Partner",trainingType:"regular"}]}]};
  context.swapCal={...calendar,days:[swapDay,...calendar.days.slice(1)],draft:{...sampleDraft,sessions:[...sampleDraft.sessions,{...sampleDraft.sessions[0],start:"09:00",end:"10:00",members:[{id:"u3",name:"Partner"}]}]}};
  vm.runInContext("openDraftEditor(swapCal,0,swapCal.week)",context);
  const swapPanel=elements["draft-dialog-body"];
  const beforeSwap=callCount;
  swapPanel.children.find(e=>e.textContent==="Поменять тренировки местами").click();
  assert.equal(vm.runInContext("draftEditor.regroup",context),"swap");
  assert.equal(swapPanel.children.find(e=>e.textContent==="Поменять местами").disabled,true);
  const swapSelect=swapPanel.children.find(e=>e.children[0]?.textContent==="Поменять местами с").children[1];
  swapSelect.onclick();
  const swapPicker=elements["payment-picker"];
  assert.ok(elements["draft-dialog"].open&&swapPicker.open);
  swapPicker.children.find(e=>e.value==="1").onclick();
  assert.ok(elements["draft-dialog"].open&&!swapPicker.open);
  assert.equal(swapPanel.children.find(e=>e.textContent==="Поменять местами").disabled,false);
  assert.equal(callCount,beforeSwap,"selecting a swap does not send mutation");
  vm.runInContext("const originalSwapSubmit=submitDraftEditor; submitDraftEditor=fields=>{globalThis.swapPayload=fields}",context);
  swapPanel.children.find(e=>e.textContent==="Поменять местами").click();
  assert.equal(JSON.stringify(context.swapPayload),JSON.stringify({operation:"swap",index:0,targetIndex:1}));
  vm.runInContext("submitDraftEditor=originalSwapSubmit",context);
  elements["draft-dialog-cancel"].click();
  assert.equal(elements["draft-dialog"].open,false);


  // A move candidate keeps the original participants and excludes the source slot.
  calendar.days[0].slots.push({start:"09:00",end:"10:00",requests:[{id:"u2",name:"Synthetic Client",trainingType:"regular"}]});
  calendar.days[0].slots.push({start:"10:00",end:"11:00",requests:[]});
  await vm.runInContext("loadCalendar()",context);await settled();
  assert.equal(vm.runInContext('scheduleMoveSlots(calendarData,0,calendarData.week).map(s=>s.start).join(",")',context),"09:00");
  const sourceCard=elements["day-calendar"].children[2].children[0];
  sourceCard.handlers.pointerdown[0]({button:0,pointerId:7,clientX:10,clientY:10});
  await new Promise(resolve=>setTimeout(resolve,480));
  sourceCard.handlers.pointerup[0]({pointerId:7});
  assert.equal(elements["draft-dialog"].open,true);
  assert.equal(vm.runInContext("draftEditor.moveOnly",context),true);
  const panel=elements["draft-dialog-body"],handle=panel.children[2],slot=panel.children[3].children[0];
  const beforeMove=callCount;
  doc.elementFromPoint=()=>slot;
  handle.handlers.pointerdown[0]({button:0,pointerId:8,clientX:0,clientY:0});
  handle.handlers.pointermove[0]({pointerId:8,clientX:30,clientY:40});
  handle.handlers.pointerup[0]({pointerId:8,clientX:30,clientY:40});
  assert.equal(vm.runInContext("draftEditor.start",context),"09:00");
  assert.equal(callCount,beforeMove,"drag does not send mutation");
  elements["draft-dialog-cancel"].click();assert.equal(elements["draft-dialog"].open,false);
  const callsBeforeSegments=callCount;
  const segment=vm.runInContext('optimizerSegments("Synthetic capacity",[[1,"1"],[2,"2"],[3,"3"]],3)',context);
  const segmentGroup=segment.element.children[1];
  assert.equal(segment.value,"3");assert.equal(segmentGroup.dataset.selected,"2");
  segmentGroup.children[0].click();
  assert.equal(segment.value,"1");assert.equal(segmentGroup.dataset.selected,"0");
  assert.equal(segmentGroup.children[0].attrs["aria-pressed"],"true");
  vm.runInContext("busy=true",context);segmentGroup.children[1].click();vm.runInContext("busy=false",context);
  assert.equal(segment.value,"1");assert.equal(callCount,callsBeforeSegments,"local segments do not submit mutations");
  calendar.publication={state:"published",revision:1,draftRevision:1,timezone:"UTC",canWithdraw:true};
  calendar.publishedSessions=sampleDraft.sessions.map(s=>({...s,id:"session-1",a:Math.ceil(Date.now()/60000)+120}));
  await vm.runInContext("loadCalendar()",context);await settled();
  const beforeWithdraw=callCount;
  assert.ok(!elements["day-calendar"].children.some(b=>b.textContent==="Вернуть неделю в черновик"||b.textContent==="Скрыть неделю у клиентов"));
  vm.runInContext("confirmWeek(calendarData,true)",context);
  assert.equal(elements["week-confirm"].open,true);
  assert.equal(elements["week-confirm-save"].textContent,"Вернуть в черновик");
  assert.match(elements["week-confirm-message"].textContent,/Клиенты перестанут видеть/);
  elements["week-confirm-cancel"].click();
  assert.equal(callCount,beforeWithdraw);
  assert.equal(elements["day-calendar"].children[0].textContent,"Расписание утверждено");
  const scale=elements["day-calendar"].children[2];
  assert.equal(scale.className,"day-scale");
  assert.equal(scale.children[0].style.top,"12px");
  const workLabels=scale.children.at(-1).children.filter(node=>node.className!=="now-marker"&&node.textContent.endsWith(":00"));
  assert.equal(workLabels[0].textContent,"08:00");
  assert.equal(workLabels.at(-1).textContent,"18:00");
  assert.equal(vm.runInContext('workTicks(510,615,19).join(",")',context),"510,540,615");
  assert.equal(vm.runInContext('workTicks(0,0,19).length',context),0);
  assert.equal(scale.children[0].style.height,"58px");
  vm.runInContext('calendarData.days[0].slots.push({start:"08:30",end:"09:30"});renderCalendar(false)',context);
  assert.equal(elements["day-calendar"].children[2].children.filter(x=>x.dataset.dropTime).length,3,"skip exact and partially overlapping alternatives");
  assert.equal(elements["day-calendar"].children[2].children[0].disabled,false);
  elements["day-calendar"].children[2].children[0].click();assert.equal(elements["draft-dialog"].open,true);
  assert.equal(vm.runInContext("draftEditor.published",context),true);
  elements["draft-dialog-body"].children.find(b=>b.textContent==="Изменить всё занятие").click();
  const replacementPanel=elements["draft-dialog-body"];
  vm.runInContext('draftEditor.cal.replacementClients=[{id:"u3",name:"New client",trainingType:"regular"},{id:"u4",name:"Wrong format",trainingType:"personal"}]',context);
  const replaceButton=replacementPanel.children.find(e=>e.textContent==="Заменить участника");
  assert.ok(replaceButton);replaceButton.click();
  const pick=(title,value)=>{const select=replacementPanel.children.find(e=>e.children[0]?.textContent===title).children[1];select.onclick();elements["payment-picker"].children.find(e=>e.value===value).onclick();};
  pick("Кого заменить","u2");pick("Новый участник","u3");
  assert.equal(replacementPanel.children.find(e=>e.textContent==="Подтвердить замену").disabled,true);
  const confirmation=replacementPanel.children.find(e=>e.children[1]?.textContent==="Подтверждаю назначение вне заявки клиента").children[0];
  const beforeReplacement=callCount;confirmation.checked=true;confirmation.handlers.change[0]();
  assert.equal(replacementPanel.children.find(e=>e.textContent==="Подтвердить замену").disabled,false);
  assert.equal(callCount,beforeReplacement);
  vm.runInContext("const originalReplaceSubmit=submitDraftEditor; submitDraftEditor=fields=>{globalThis.replacementPayload=fields}",context);
  replacementPanel.children.find(e=>e.textContent==="Подтвердить замену").click();
  assert.equal(JSON.stringify(context.replacementPayload),JSON.stringify({operation:"replaceMember",sessionId:"session-1",removedMemberId:"u2",newMemberId:"u3",confirmOutsideRequest:true}));
  vm.runInContext("submitDraftEditor=originalReplaceSubmit",context);

  elements["draft-dialog-cancel"].click();assert.equal(elements["draft-dialog"].open,false);
  assert.equal(elements["exception-open"].disabled,false);
  elements["exception-open"].click();
  assert.equal(elements["exception-dialog"].open,true);
  assert.equal(elements["exception-form"].hidden,false);
  assert.equal(elements["off-row"].hidden,false);
  assert.equal(elements["schedule-edit"].hidden,false);
  elements["exception-cancel"].click();
  elements["calendar-history-open"].click();await settled();
  assert.equal(elements["publication-history-dialog"].open,true);
  const historyBody=elements["publication-history-body"];
  assert.equal(historyBody.children[1].children[0].textContent,"Тренировка перенесена");
  assert.ok(!historyBody.children[1].children.some(c=>c.textContent.startsWith("Версия")));historyBody.children[1].children.find(c=>c.textContent==="Посмотреть расписание").click();await settled();
  assert.match(historyBody.children[4].children[0].textContent,/09:00–10:00/);
  assert.match(historyBody.children[4].children[3].textContent,/08:00/);
  historyBody.children[0].click();await settled();
  historyBody.children.find(e=>e.textContent==="Более ранние события").click();await settled();
  assert.equal(historyBody.children[1].children[0].textContent,"Расписание утверждено");
  elements["publication-history-close"].click();
  assert.equal(elements["publication-history-dialog"].open,false);
  assert.equal(historyBody.children.length,0);
  assert.equal(saved?.entries.g1["schedule/history"],undefined);
  elements["calendar-archive-open"].click();await settled();
  assert.equal(elements["week-archive-dialog"].open,true);
  archiveBody.children.find(e=>e.textContent==="Более ранние недели").click();await settled();
  archiveBody.children[0].click();await settled();
  assert.equal(vm.runInContext("calendarData.week",context),"2026-11-30");
  assert.equal(vm.runInContext("selectedDate",context),"2026-11-30");
  assert.equal(archiveBody.children.length,0);
  assert.equal(saved?.entries.g1.weeks,undefined);
  await vm.runInContext("loadCalendar()",context);await settled();

  // Client sees own session + partner display name, not the trainer draft.
  vm.runInContext('calendarData={...calendarData,role:"client",draft:null,publication:null,days:calendarData.days.map((d,i)=>({date:d.date,sessions:i===0?[{start:"08:00",end:"09:00",trainingType:"regular",partners:["Partner"]}]:[]}))};selectedDate=calendarData.week;renderCalendar(false)',context);
  assert.match(elements["day-label"].textContent,/Мои тренировки/);
  assert.equal(context.showDiaryZone("2026-12-29","Asia/Chita","Asia/Tokyo"),false);
  assert.equal(context.showDiaryZone("2026-12-29","Asia/Chita","UTC"),true);
  assert.equal(elements["day-calendar"].children.at(-1).children[0].children[1].children[1].textContent,"Вместе с: Partner");
  const clientSlot=elements["day-calendar"].children.at(-1).children[0];
  assert.equal(clientSlot.children.length,2);
  assert.equal(clientSlot.children[0].children.length,2);
  vm.runInContext('requestData={role:"client",week:calendarData.week,state:"closed",response:{selections:{}}};selectedDate=calendarData.days[1].date;renderCalendar(false)',context);
  assert.equal(elements["day-label"].textContent,"");
  assert.equal(elements["client-request"].hidden,true);
  assert.equal(elements["day-calendar"].children.length,0);
  vm.runInContext("requestData=null",context);
  delete calendar.draft;delete calendar.publication;delete calendar.publishedSessions;
  await vm.runInContext("loadCalendar()",context);await settled();
  // Offline cold launch opens the saved snapshot; read-only navigation cannot send a mutation.
  assert.ok(saved?.entries.g1.calendar);
  offline=true;
  vm.runInContext('navReady=false;account=null;currentGroup=null;activeView="loading";calendarData=null;requestData=null;startSession()',context);await settled();
  check("calendar","calendar");assert.equal(elements["connection-banner"].hidden,false);
  assert.equal(elements["week-prev"].disabled,true);
  assert.equal(elements["calendar-archive-open"].disabled,true);
  assert.equal(elements["notifications-open"].disabled,true);
  assert.equal(elements["chat-dock-badge"].hidden,true);
  assert.equal(elements["week-days"].children.length,7);
  assert.ok(elements["day-calendar"].children.length>0);
  elements["week-days"].children[2].click();await settled();
  assert.equal(vm.runInContext("selectedDate",context),"2026-12-16");
  elements["diary-requests-open"].click();await settled();check("requests","calendar");
  assert.equal(elements["connection-banner"].hidden,false);
  dock[0].click();await settled();check("calendar","calendar");
  assert.equal(vm.runInContext("selectedDate",context),calendar.today);
  const offlineCalls=callCount;
  elements["chat-open"].click();await settled();check("chat","calendar");
  assert.equal(elements["chat-form"].hidden,true);
  assert.match(elements["chat-messages"].children[0].textContent,/после восстановления/);
  assert.equal(callCount,offlineCalls);
  elements["header-back"].click();await settled();check("calendar","calendar");
  await assert.rejects(vm.runInContext("api('/groups/g1/requests/submit',{})",context),/только чтение/);
  assert.equal(callCount,offlineCalls);
  elements["week-days"].children[2].click();await settled();
  offline=false;await vm.runInContext("retryOffline()",context);await settled();
  assert.equal(state().activeView,"calendar");
  assert.equal(vm.runInContext("selectedDate",context),"2026-12-16");
  assert.equal(elements["connection-banner"].hidden,true);
  assert.equal(elements["week-prev"].disabled,false);
  // A verified 401 opens the actual login screen, never a connection error.
  rejectSession=true;
  vm.runInContext("navReady=false;account=null;startSession()",context);
  await settled();
  assert.equal(state().activeView,"login");
  assert.equal(elements["login"].hidden,false);
  elements["login-password"].value="synthetic";
  context.registration("client");
  assert.equal(elements["login-password"].value,"");
  assert.equal(elements["reg-invite"].required,true);
  elements["reg-password"].value="synthetic";
  elements["test-code"].value="synthetic";
  context.show("login");
  assert.equal(elements["reg-password"].value,"");
  assert.equal(elements["test-code"].value,"");
  context.registration("trainer");
  assert.equal(elements["invite-field"].hidden,true);
  assert.equal(elements["reg-invite"].required,false);
  context.show("login");
  assert.equal(elements["startup-screen"].hidden,true);
  assert.equal(saved,null);
  console.log("App navigation, startup and offline recovery: OK");
  if(process.env.CI)require("node:child_process").execFileSync(process.execPath,["tests/workout_layout.cjs"],{stdio:"inherit"});
})().catch(err=>{console.error(err);process.exitCode=1;});

