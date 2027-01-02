// Real browser geometry/contrast checks and optional screenshot pack, using
// production markup/CSS/renderers with synthetic, entirely local fixtures.
"use strict";
const fs=require("node:fs"),os=require("node:os"),path=require("node:path"),{spawnSync}=require("node:child_process"),assert=require("node:assert/strict"),{pathToFileURL}=require("node:url");
const chrome=process.env.CHROME_BIN||["google-chrome","chromium","chromium-browser"].find(b=>spawnSync(b,["--version"],{encoding:"utf8"}).status===0);
if(!chrome){if(process.env.CI)throw Error("Chrome required for form layout audit");console.log("Form layout: Chrome not available locally");process.exit(0);}
const pwa=path.resolve("pwa"),read=n=>fs.readFileSync(path.join(pwa,n),"utf8"),src=read("account.js");
const slice=(a,b)=>{const start=src.indexOf(a),end=src.indexOf(b,start+1);assert(start>=0&&end>start,a);return src.slice(start,end)};
const lines=keys=>keys.map(k=>src.split("\n").find(l=>l.startsWith("const "+k+"="))).join("\n");
const helpers=[
 slice("function openOverlay(","const views ="),
 slice("function updateProfileControls(","function updateShell("),
 slice("function label(","el(\"edit-name\")"),slice("function paymentMoney(","const cardGoals"),
 slice("const cardSections=","async function cardNavigate("),slice("function lessons(","function figures("),
 slice("function tariffPrice(",'bindForm("tariff-form"'),
 slice("const weekdays=",'bindForm("work-form"'),slice("function numericDate(","function readResponse("),
 slice("function figures(","function paymentDateField("),slice("function paymentDateField(","async function submitPayment("),
 slice("function profileHeading(","async function exerciseBack("),slice("function kitArchiveTabs(","async function saveExercise("),
 slice("function renderSupport(","el(\"support-open\").addEventListener"),slice("function workoutClock(","function workoutPicker("),slice("function workoutPicker(","function workoutFields("),slice("function programAmount(","function renderPrograms("),
 slice("function renderHealth(","function workoutClock("),slice("function renderProgress(","function sessionChargeText("),
 lines(["exerciseCategories","exerciseUnits","supportCategories","supportStatuses","supportWarning","supportIssues","healthFields","healthConsent","measurementLabels"])
].join("\n");
const css=read("tokens.css")+read("design.css").replace('@import url("./tokens.css");',"")+read("account.css");
const template=read("account.html").replace(/<script\b[^>]*>[\s\S]*?<\/script>/gi,"").replace(/<link\b[^>]*>/gi,"")
 .replace("</head>",'<base href="'+pathToFileURL(pwa+"/").href+'"><style>'+css+'</style></head>');
const fixture=`
const el=id=>document.getElementById(id);
let offlineSnapshot=false,busy=false,paymentPage,exercisePage,supportPage,healthPage,progressPage,groupTariff,workSettings;
function show(id){el("profile").hidden=true;el(id).hidden=false;}function clearGroupStatus(){}
function run(fn){fn()}
let overlayAnchor=null;
`+helpers+`
function audit(scene,theme,capture=false){
 const fail=[],check=(v,msg)=>{if(!v)fail.push(msg)},style=e=>getComputedStyle(e),rect=e=>e.getBoundingClientRect();
 document.documentElement.dataset.theme=theme;document.body.className="signed-in";
 if(capture)document.body.dataset.pointer="true";
 for(const e of document.querySelectorAll(".view"))e.hidden=true;
 for(const id of ["startup-screen","loading","test-banner","public-footer"])el(id).hidden=true;
 for(const id of ["profile","notifications-open","app-dock","chat-open"])el(id).hidden=false;
 const name="Синтетический клиент Александра Александровна";
 el("account-name").textContent=name;
 el("support-open").dataset.version="0.0.148";
 const d={card:{name},today:"2027-01-01",tariff:{mode:scene==="monthly"?"monthly":"per_session",priceMinor:987654321,sessionCount:100,revision:1}};
 if(scene.startsWith("profile-")){
   document.body.classList.add("profile-grid-screen");
   const trainer=scene==="profile-trainer",multi=scene==="profile-multiple",off=scene==="profile-offline",role=trainer?"trainer":"client";
   const group={role,name:"Синтетический фитнес-клуб с длинным названием и номером группы"};
   const groups=multi?[group,{role:"client",name:"Вторая группа"}]:[group];
   el("account-email").textContent="synthetic."+("longaddress".repeat(5))+"@example.test";
   updateProfileControls(true,{canCreateGroup:trainer},groups,group,off,false);
   const tab=el("app-dock").querySelector('[data-dock="profile"]');tab.setAttribute("aria-current","page");
   el("dock-lens-track").style.transform="translateX(300%)";
   if(capture){for(const a of document.getAnimations())a.finish();return fail;}
   const p=el("profile"),card=el("profile-account"),services=el("profile-services"),logout=el("logout");
   const near=(a,b)=>Math.abs(a-b)<1.1;
   const buttons=[...p.querySelectorAll("button")].filter(e=>!e.closest("dialog")&&!e.hidden);
   for(const e of [p.querySelector("h1"),card,services,logout]){
     check(near(rect(e).left,24)&&near(rect(e).right,innerWidth-24),"profile grid "+e.id+" "+rect(e).left+".."+rect(e).right);
   }
   for(const e of buttons){
     check(rect(e).height>=47.9,"profile hit target "+e.id);
     check(e.scrollWidth<=e.clientWidth+1,"profile button overflow "+e.id);
   }
   for(const e of [card,services,...card.querySelectorAll("h2,p,small")])if(rect(e).width)
     check(e.scrollWidth<=e.clientWidth+1,"profile text overflow "+e.id);
   check(el("exercise-open").hidden===!trainer,"exercise role visibility");
   check(el("support-open").hidden===!trainer,"support role visibility");
   check(el("profile-switch").hidden===!multi,"switch visibility");
   check(el("group-join-open").hidden===trainer,"invitation role visibility");
   check(el("edit-name").disabled===off&&el("recovery-create-open").disabled===off&&el("announcements-open").disabled===off,"offline controls");
   check(!logout.disabled,"offline signout must remain available");
   check(card.querySelectorAll("button.navigation-row").length===2,"account rows not grouped");
   check(services.querySelectorAll("button.navigation-row").length===5,"service rows not grouped");
   check(near(rect(services).top-rect(card).bottom,16),"profile section spacing");
   check(near(rect(logout).top-rect(services).bottom,16),"profile action spacing");
   const scroll=el("content-scroll");scroll.scrollTop=scroll.scrollHeight;
   check(rect(logout).bottom<=rect(el("chat-open")).top+1,"logout cannot scroll clear of floating chat and dock");
   scroll.scrollTop=0;
   return fail;
 }
 let root;
 if(["payment","monthly","date"].includes(scene)){
   paymentPage={screen:"pay",trainer:true,data:d};renderPayments();root=el("payments-dialog");root.showModal();
   if(scene==="date"){root.querySelector(".payment-date").click();root=el("payment-picker");}
 }else if(scene==="workout-execution"){
   paymentPage={screen:"training",trainer:false,data:d};cardHeader(paymentPage);root=el("payments-dialog");root.showModal();
   renderWorkout(el("payments-body"),{date:d.today,today:d.today,plan:[{name:"Синтетическое упражнение",unit:"seconds",sets:1,amount:30,rest:60}],actual:[{sets:1,amount:20,note:"Комментарий"}]},()=>{});
 }else if(scene==="ledger"||scene==="attendance-period"||scene==="compact-choice"){
   paymentPage={screen:scene==="ledger"?"receipts":"attendance",trainer:true,data:d};cardHeader(paymentPage);root=el("payments-dialog");root.showModal();
   const body=el("payments-body");
   if(scene==="ledger"){
     const list=label("div","","ledger-list");body.append(list);
     const {row,content}=ledgerRow("01.01.2027","Абонемент · 10 занятий","9 876 543 ₽");
     content.append(label("p","Срок действия 01.01.2027 — 31.01.2027","hint"),label("button","Отменить запись об оплате","danger-button"));
     list.append(row);
   }else{
     const total={presentCount:2,absentCount:1};
     renderAttendanceStats(body,{...total,attendanceMonths:Array.from({length:scene==="compact-choice"?2:6},(_,i)=>({...total,month:"2026-0"+(i+1),presentCount:i+1}))});
     style(root).transform;for(const a of root.getAnimations({subtree:true}))a.finish();
     body.querySelector(".profile-choice").click();root=el("payment-picker");
   }
 }else if(scene==="health"||scene==="progress"){
   paymentPage={screen:scene,trainer:true,data:d};cardHeader(paymentPage);root=el("payments-dialog");
   if(scene==="health"){healthPage={p:paymentPage,data:{consent:true,fields:{},revision:1}};renderHealth();}
   else{progressPage={p:paymentPage,editing:true,data:{today:d.today,date:d.today,values:{weight:99.9},revision:1}};renderProgress();}
   root.showModal();
 }else if(scene==="exercise"){
   exercisePage={editing:{name:"Синтетическое упражнение с длинным названием",category:"mobility",unit:"machine",revision:1}};renderExercises();root=el("exercise-dialog");root.showModal();
 }else if(scene==="search"||scene==="category"){
   exercisePage={query:"",category:"",archive:false,data:{exercises:[{name:"Гребной тренажёр",category:"cardio",unit:"minutes",archived:false}]}};
   renderExercises();root=el("exercise-dialog");root.showModal();
   if(scene==="category"){root.querySelector(".profile-choice").click();root=el("payment-picker");}
 }else if(scene==="workout-search"){
   const data={rows:[],data:{exercises:[{id:"sample1",revision:1,name:"Гребной тренажёр",category:"cardio",unit:"minutes"},{id:"sample2",revision:1,name:"Жим лёжа",category:"chest",unit:"kg"}]}};
   workoutPicker(data,()=>{});root=el("payment-picker");
 }else if(scene==="tariff"){
   el("profile").hidden=true;el("settings").hidden=false;
   groupTariff={mode:"per_session",priceMinor:100000,personalPriceMinor:250000,revision:1};renderTariff();root=el("tariff-form");
 }else if(scene==="work"){
   workSettings={timezone:"Asia/Chita",duration:60,step:30,days:Array.from({length:7},(_,i)=>({enabled:i===0,start:"08:00",end:"18:00",breaks:i===0?[{start:"12:00",end:"13:00"}]:[]}))};
   openWork();root=el("work-form");
 }else if(scene==="recovery"){root=el("recovery-create-dialog");root.showModal();}
 else if(scene==="support"){
   supportPage={creating:true};renderSupport();root=el("support-dialog");root.showModal();
 }else if(scene==="name"){el("my-name").value=name;root=el("name-dialog");root.showModal();}
 else if(scene==="group"){el("profile").hidden=true;el("group").hidden=false;el("trainer-tools").hidden=false;root=el("group-create-dialog");root.showModal();el("group-create-name").value="Синтетическая группа";}
 else if(scene==="confirm"){root=el("app-confirm-dialog");el("app-confirm-title").textContent="Подтвердить оплату?";root.showModal();}
 for(const d of document.querySelectorAll("dialog[open]")){style(d).transform;for(const a of d.getAnimations({subtree:true}))a.finish();}
 if(capture){for(const a of document.getAnimations())a.finish();return fail;} // initial screen, not state after interaction assertions
 const visible=e=>rect(e).width>0&&rect(e).height>0&&style(e).visibility!=="hidden";
 function rgb(s){return s.match(/[\\d.]+/g)?.slice(0,3).map(Number)}
 function lum(c){return c.map(v=>v/255).map(v=>v<=.04045?v/12.92:((v+.055)/1.055)**2.4).reduce((a,v,i)=>a+v*[.2126,.7152,.0722][i],0)}
 function contrast(a,b){const x=lum(a),y=lum(b);return (Math.max(x,y)+.05)/(Math.min(x,y)+.05)}
 if(root.matches("dialog.profile-page,#payments-dialog")&&root.open)check(style(el("app-dock")).visibility==="hidden","floating dock visible behind page");
 if(scene==="search"){
   for(const e of root.querySelectorAll("#exercise-body>.navigation-row,#exercise-body>.profile-choice,#exercise-body>.kit-segments"))check(rect(e).height<=64,"exercise controls stretched "+e.className);
   check(rect(root.querySelector(".exercise-row")).height<=88,"exercise row stretched");
   check(rect(root.querySelector(".kit-segments")).height>=43.9,"archive segmented control below 44px");
 }
 if(scene==="exercise"){
   check(rect(root.querySelector("#exercise-body>input")).height<=64,"exercise input stretched");
   for(const e of root.querySelectorAll("#exercise-body>button"))check(rect(e).height<=64,"exercise edit action stretched");
 }
 if(scene==="support"||scene==="workout-search"){
   const button=root.querySelector("button.primary");
   check(button.disabled&&style(button).opacity==="1"&&style(button).backgroundColor!=="rgb(217, 30, 37)","disabled action not neutral: "+style(button).backgroundColor+" / "+style(button).opacity+" / "+button.disabled);
 }
 const box=rect(root);check(box.width>0&&box.height>0&&box.left>=-1&&box.right<=innerWidth+1,scene+" dialog width "+box.left+".."+box.right+" / "+innerWidth+" transform="+style(root).transform);
 check(root.scrollWidth<=root.clientWidth+1,scene+" horizontal overflow "+root.scrollWidth+"/"+root.clientWidth);
 for(const e of root.querySelectorAll("input:not([type=checkbox],[type=radio],[type=hidden],[type=file]),textarea,select")){
   if(!visible(e))continue;
   const a=rgb(style(e).color),b=rgb(e.id==="exercise-search"?(theme==="light"?"rgb(255,255,255)":"rgb(28,28,30)"):style(e).backgroundColor);
   check(rect(e).height>=47.9,"field height "+e.id);
   check(a&&b&&contrast(a,b)>=4.5,"field contrast "+e.id);
   if(e.matches("input:not([type=date],[type=time]),textarea")&&!e.readOnly){
     check(Boolean(e.placeholder),"missing inline hint "+e.id);
     const hint=rgb(getComputedStyle(e,"::placeholder").color);
     check(hint&&b&&contrast(hint,b)>=4.5,"hint contrast "+e.id);
   }
   check(rect(e).left>=box.left-1&&rect(e).right<=box.right+1,"field clipped "+e.id);
 }
 for(const e of root.querySelectorAll("button.primary,button.secondary,button.danger-button")){
   if(!visible(e))continue;
   check(rect(e).height>=(e.closest(".kit-segments")?37.9:47.9),"short action "+e.textContent+" height="+rect(e).height+" min-height="+style(e).minHeight);
   check(e.scrollWidth<=e.clientWidth+1,"action overflow "+e.textContent);
   check(rect(e).left>=box.left-1&&rect(e).right<=box.right+1,"action clipped "+e.textContent);
 }
 if(scene==="date"||scene==="category"){
   check([...root.querySelectorAll(".date-drum span")].every(e=>style(e).fontSize==="22px"),"wheel font is not 22px");
 }
 if(scene==="search"||scene==="workout-search"){
   const input=scene==="search"?el("exercise-search"):root.querySelector(".kit-search-input");check(style(input).backdropFilter.includes("blur(4px)"),"search lost optical blur");
   check(style(input).backgroundColor=== (theme==="light"?"rgba(255, 255, 255, 0.7)":"rgba(23, 23, 23, 0.7)"),"search tint is not kit material: "+style(input).backgroundColor);
   const clear=root.querySelector(".kit-search-clear");
   check(clear.disabled&&clear.tabIndex===-1,"empty search clear must be inactive");
   input.value="гребной";input.dispatchEvent(new Event("input"));
   check(!clear.disabled&&clear.dataset.visible==="true","search clear not disclosed");
   style(clear).width;for(const a of root.getAnimations({subtree:true}))a.finish();
   check(rect(clear).width>=47.9&&rect(clear).right<=box.right+1,"clear button clipped");
   if(scene==="workout-search"){
     check(root.querySelectorAll(".workout-options button").length===1,"workout search filtering");
     root.querySelector(".workout-options button").click();
     check(!root.querySelector(".primary").disabled,"workout selection action");
     const selected=root.querySelector(".workout-options button[aria-pressed=true]");
     check(selected.classList.contains("choice-option"),"workout selection is not the common neutral choice");
     check(style(selected).backgroundColor!==style(root.querySelector(".primary")).backgroundColor,"workout selection uses primary red");
     const category=root.querySelector(".profile-choice");
     category.click();
     const picker=el("choice-picker"),wheel=picker.querySelector(".date-drum");
     check(root.open&&picker.open&&wheel.children.length===11,"nested category wheel missing");
     check([...wheel.children].every(e=>style(e).fontSize==="22px"),"nested wheel typography");
     wheel.children[4].click();picker.querySelector(".secondary").click();
     check(root.open&&!picker.open&&category.value===""&&input.value==="гребной","nested cancel lost search or filter");
     category.click();picker.querySelector(".date-drum").children[4].click();picker.querySelector(".primary").click();
     check(root.open&&!picker.open&&category.value==="chest"&&input.value==="гребной","nested category lost parent or search");
     check(root.querySelectorAll(".workout-options button").length===0&&!root.querySelector(".primary").disabled,"filtered selection lost");
     category.click();picker.querySelector(".date-drum").children[0].click();picker.querySelector(".primary").click();
     check(root.open&&root.querySelector(".workout-options button[aria-pressed=true]"),"returning to all categories lost selection");
   }
   clear.click();
   check(!input.value&&clear.disabled&&clear.tabIndex===-1,"clear must reset filter and hide action");
   if(scene==="workout-search"){
     check(root.querySelectorAll(".workout-options button").length===2,"clear did not restore workout results");
     check(!root.querySelector(".primary").disabled,"clear lost exercise selection");
   }else check(exercisePage.query==="","catalogue filter did not reset");
 }
 if(scene==="category"){
   const wheel=root.querySelector(".date-drum");check(wheel.children.length>5,"category wheel missing options");
   wheel.children[2].click();check(wheel.getAttribute("aria-valuenow")==="2","category wheel selection");
   root.querySelector(".primary").click();check(exercisePage.category===Object.keys(exerciseCategories)[1],"category not committed");
 }
 if(scene==="date"||scene==="confirm"||scene==="recovery"||scene==="workout-search"){
   const veil=getComputedStyle(root,"::backdrop");check(veil.backdropFilter.includes("blur(24px)"),"popup veil blur");
   check(style(root).backdropFilter==="none","popup material not matte");
   check(veil.backgroundColor==="rgba(0, 0, 0, 0.3)","popup veil density");
 }
 if(scene==="workout-execution"){
   const head=root.querySelector(".workout-toggle"),clip=root.querySelector(".request-answer-clip"),content=clip.firstElementChild;
   check(content.inert&&rect(clip).height<1,"initial exercise disclosure");
   head.click();style(clip).gridTemplateRows;for(const a of root.getAnimations({subtree:true}))a.finish();
   const note=content.querySelector('input[maxlength="300"]'),timer=content.querySelector(".workout-timer strong");
   check(!content.inert&&rect(clip).height>48&&note.value==="Комментарий","expanded workout controls");
   check(timer.textContent==="00:30"&&style(timer).fontVariantNumeric==="tabular-nums","timer presentation");
   note.value="Изменён";note.dispatchEvent(new Event("input"));
   head.click();style(clip).gridTemplateRows;for(const a of root.getAnimations({subtree:true}))a.finish();
   check(content.inert&&rect(clip).height<1,"collapsed workout controls");
   head.click();style(clip).gridTemplateRows;for(const a of root.getAnimations({subtree:true}))a.finish();
   check(content.querySelector('input[maxlength="300"]')===note&&note.value==="Изменён","disclosure lost draft");
 }
 if(scene==="ledger"){
   const head=root.querySelector(".ledger-toggle"),clip=root.querySelector(".request-answer-clip"),content=clip.firstElementChild;
   check(head.getAttribute("aria-expanded")==="false"&&content.inert&&rect(clip).height<1,"ledger initially collapsed");
   head.click();style(clip).gridTemplateRows;for(const a of root.getAnimations({subtree:true}))a.finish();
   check(head.getAttribute("aria-expanded")==="true"&&!content.inert&&rect(clip).height>48,"ledger expanded with actions");
   check(head.scrollWidth<=head.clientWidth+1&&rect(content.querySelector("button")).right<=box.right+1,"ledger overflow");
   head.click();style(clip).gridTemplateRows;for(const a of root.getAnimations({subtree:true}))a.finish();
   check(content.inert&&rect(clip).height<1,"ledger collapse");
 }
 if(scene==="compact-choice"){
   const source=el("payments-body").querySelector(".profile-choice"),origin=rect(source),veil=getComputedStyle(root,"::backdrop");
   check(root.dataset.compact==="true"&&veil.backdropFilter==="none"&&veil.backgroundColor==="rgba(0, 0, 0, 0)","compact choice veil");
   check(box.left>=15.9&&box.right<=innerWidth-15.9&&box.top>=15.9&&box.bottom<=innerHeight-15.9,"compact choice viewport");
   check(box.top>=origin.bottom-1||box.bottom<=origin.top+1,"compact choice not adjacent to trigger");
   check(root.style.getPropertyValue("--popup-origin-y")!=="","compact choice missing origin");
   root.dispatchEvent(new MouseEvent("click",{bubbles:true,clientX:1,clientY:1}));check(!root.open&&source.value==="0","outside dismissed without committing");
   source.click();check(root.open,"compact choice did not reopen");
   root.querySelectorAll(".choice-option")[1].click();check(source.value==="1"&&!root.open,"compact choice not committed");
 }
 if(scene==="attendance-period"){
   const wheel=root.querySelector(".date-drum");
   check(wheel.children.length===7,"attendance reel missing periods");
   wheel.children[6].click();root.querySelector(".primary").click();
   check(el("payments-body").querySelector(".profile-choice").value==="6","attendance choice not committed");
   check(el("payments-body").querySelector(".attendance-summary strong").textContent==="6","attendance totals unchanged after selection");
 }
 if(scene==="payment"||scene==="monthly"){
   const input=root.querySelector(".payment-fields input"),primary=root.querySelector(".primary");
   check(input.value==="9876543.21","amount changed");
   check(root.querySelector(".payment-date strong").textContent==="01.01.2027","date changed");
   check(rect(input).bottom+7<=rect(root.querySelector(".payment-date")).top,"amount/date overlap");
   check(rect(primary).bottom<=innerHeight+1,"main action below viewport");
 }
 if(scene==="tariff"){
   const choice=el("tariff-mode-choice");choice.click();const picker=el("payment-picker");
   check(picker.open&&picker.dataset.compact==="true","tariff choice not compact");
   picker.querySelector('button[value="monthly"]').click();
   check(new FormData(root).get("mode")==="monthly"&&!el("tariff-count-field").hidden&&el("tariff-count").required,"tariff choice failed to update submission");
   choice.click();picker.querySelector('button[value="per_session"]').click();
   check(new FormData(root).get("mode")==="per_session"&&el("tariff-count-field").hidden&&el("tariff-count").disabled,"tariff choice did not restore count state");
 }
 if(scene==="work"){
   const row=el("work-days").children[0],toggle=row.querySelector(".day-enabled"),start=row.querySelector(".day-start"),fields=row.querySelector(".day-fields");
   check(el("work-days").children.length===7&&start.value==="08:00","working day values lost");
   toggle.click();check(fields.hidden&&start.disabled,"disabled work day fields remained active");
   toggle.click();check(!fields.hidden&&!start.disabled&&start.value==="08:00","work day toggle lost local value");
   row.querySelector("button.text-button").click();check(row.querySelectorAll(".break-row").length===2,"add break failed");
   row.querySelector(".break-row:last-child button").click();check(row.querySelectorAll(".break-row").length===1,"remove break failed");
 }
 if(scene==="support"){
   const area=root.querySelector("textarea"),button=root.querySelector(".primary"),checks=root.querySelectorAll("input[type=checkbox]");
   check(button.disabled,"empty support submission enabled");area.value="Синтетическое сообщение";area.dispatchEvent(new Event("input"));
   checks[1].checked=true;checks[1].dispatchEvent(new Event("change"));check(!button.disabled,"valid support submission disabled");
   area.value="";area.dispatchEvent(new Event("input"));checks[1].checked=false;checks[1].dispatchEvent(new Event("change"));
 }
 return fail;
}
`;
const cases=[];for(const [w,h] of [[360,740],[390,844],[430,932]])for(const theme of ["light","dark"])for(const scene of ["payment","monthly","date","ledger","attendance-period","compact-choice","workout-execution","health","progress","exercise","support","name","group","tariff","work","confirm","search","recovery","category","workout-search","profile-client","profile-multiple","profile-trainer","profile-offline"])cases.push({w,h,theme,scene});
const dir=fs.mkdtempSync(path.join(os.tmpdir(),"trenday-form-audit-"));
const flags=["--headless","--no-sandbox","--disable-dev-shm-usage","--allow-file-access-from-files","--disable-gpu","--force-device-scale-factor=1","--virtual-time-budget=10000"];
try{
 const frame=(c,i)=>{const script=fixture+"\nwindow.addEventListener('load',()=>{let failures;try{failures=audit("+JSON.stringify(c.scene)+","+JSON.stringify(c.theme)+")}catch(e){failures=[String(e)]}parent.postMessage({i:"+i+",failures},'*')});";fs.writeFileSync(path.join(dir,i+".html"),template.replace("</body>","<script>"+script+"</"+"script></body>"));return '<iframe width="'+c.w+'" height="'+c.h+'" src="'+i+'.html" style="border:0"></iframe>'};
 const frames=cases.map(frame);
 // Chunk to keep browser resources bounded even on CI's shared runner.
 const allFailures=[];
 for(let start=0;start<cases.length;start+=8){
   const count=Math.min(8,cases.length-start);
   fs.writeFileSync(path.join(dir,"index.html"),"<html><body><pre id='result'>PENDING</pre><script>const rows=[];window.addEventListener('message',e=>{rows[e.data.i-"+start+"]=e.data.failures;if(rows.filter(Boolean).length==="+count+")document.getElementById('result').textContent=JSON.stringify(rows)});</script>"+frames.slice(start,start+count).join("")+"</body></html>");
   const r=spawnSync(chrome,[...flags,"--dump-dom",pathToFileURL(path.join(dir,"index.html")).href],{encoding:"utf8",timeout:60000,maxBuffer:8*1024*1024});
   assert.equal(r.status,0,r.stderr);const result=r.stdout.match(/<pre id="result">([^<]+)<\/pre>/)?.[1];assert.ok(result&&result!=="PENDING","browser test unfinished");
   allFailures.push(...JSON.parse(result).flatMap((f,i)=>f.map(m=>JSON.stringify(cases[start+i])+": "+m)));
 }
 assert.deepEqual(allFailures,[]);
 console.log("Form layout: "+cases.length+" real browser cases, 3 viewports, 2 themes: OK");
 if(process.env.TRENDAY_UI_SCREENSHOTS){
   const out=path.resolve(process.env.TRENDAY_UI_SCREENSHOTS);fs.mkdirSync(out,{recursive:true});
   // The production icon is served dynamically; render the exact same asset
   // locally, not a missing file placeholder, and inject the current version.
   const logo=spawnSync("python",["-c","import base64;from backend.pwa import icon_png;print(base64.b64encode(icon_png(192)).decode())"],{encoding:"utf8"});
   assert.equal(logo.status,0,logo.stderr);
   const captureTemplate=template.replaceAll("./icon-red-192.png","data:image/png;base64,"+logo.stdout.trim()).replaceAll("__TRENDAY_VERSION__",fs.readFileSync("shared/version.txt","utf8").trim());
   for(const c of cases)if(c.w===390){
     const img=path.join(out,c.scene+"-"+c.theme+".png");
     const script=fixture+"\nwindow.addEventListener('load',()=>audit("+JSON.stringify(c.scene)+","+JSON.stringify(c.theme)+",true));";
     fs.writeFileSync(path.join(dir,"capture-scene.html"),captureTemplate.replace("</body>","<script>"+script+"</"+"script></body>"));
     fs.writeFileSync(path.join(dir,"capture.html"),'<!doctype html><html><body style="margin:0;overflow:hidden"><iframe width="390" height="844" src="capture-scene.html" style="border:0;display:block"></iframe></body></html>');
     const r=spawnSync(chrome,[...flags,"--hide-scrollbars","--window-size=390,844","--screenshot="+img,pathToFileURL(path.join(dir,"capture.html")).href],{encoding:"utf8",timeout:60000});
     assert.equal(r.status,0,r.stderr);const png=fs.readFileSync(img);assert.ok(png.length>5000&&png.readUInt32BE(16)===390&&png.readUInt32BE(20)===844,img+" screenshot not rendered at target size");
   }
   console.log(cases.filter(c=>c.w===390).length+" screenshots saved (PWA synthetic fixtures)");
 }
}finally{fs.rmSync(dir,{recursive:true,force:true});}
