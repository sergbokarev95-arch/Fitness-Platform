// Browser geometry regression for the real trainer index, markup and styles.
// No webdriver dependency; headless Chrome in GitHub's ubuntu-24.04 runner.
"use strict";
const fs=require("node:fs"),os=require("node:os"),path=require("node:path"),{spawnSync}=require("node:child_process"),assert=require("node:assert/strict");
const chrome=process.env.CHROME_BIN||["google-chrome","chromium","chromium-browser"].find(bin=>spawnSync(bin,["--version"],{encoding:"utf8"}).status===0);
if(!chrome){if(process.env.CI)throw Error("Chrome required for workout layout test");console.log("Workout layout: Chrome unavailable locally");process.exit(0);}
const pwa=path.resolve("pwa"),read=name=>fs.readFileSync(path.join(pwa,name),"utf8");
const source=read("account.js");
const render=source.slice(source.indexOf("function renderWorkoutIndex("),source.indexOf("async function loadWorkoutDay("));
const functions=source.slice(source.indexOf("function label("),source.indexOf("\n",source.indexOf("function navigationRow(")));
const css=read("tokens.css")+read("design.css").replace('@import url("./tokens.css");',"")+read("account.css");
const template=read("account.html").replace(/<script\b[^>]*>[\s\S]*?<\/script>/gi,"").replace(/<link\b[^>]*>/gi,"")
  .replace("</head>",'<base href="'+require("node:url").pathToFileURL(pwa+"/").href+'"><style>'+css+'</style></head>');
const fixtureName="Оченьдлиннаясинтетическаяфамилия Александра Александровна".padEnd(60,"я"); // 60 chars, synthetic
const ranges=["00:00–01:00","12:34–13:59","22:59–23:59"];
const verify=`const el=id=>document.getElementById(id);let offlineSnapshot=false;
function run(fn){fn()}function workoutCurrent(){return true}function workoutCanLeave(){return true}
function persistRoute(){}function numericDate(s){return s}function openWorkoutCard(p,m){window.opened=m.id}
function workoutMonthShift(m,d){return m}function loadWorkouts(){}
`+functions+render+`
function checkLayout({w,h,theme,month,lastDay}){
 const fail=[],check=(c,m)=>{if(!c)fail.push(m)},rect=e=>e.getBoundingClientRect(),q=s=>document.querySelector(s),all=s=>[...document.querySelectorAll(s)];
 document.documentElement.dataset.theme=theme;document.body.className="signed-in workout-grid-screen";
 for(const id of ["startup-screen","loading"])el(id).hidden=true;
 for(const id of ["workouts","notifications-open","app-dock","chat-open"])el(id).hidden=false;
 const selected=month+"-"+lastDay,values=${JSON.stringify(ranges)},name=${JSON.stringify(fixtureName)};
 const p={trainer:true,month,selected,data:{today:selected,clients:[{name,clientId:"u2"}],days:{[selected]:[
 {name,clientId:"u2",times:values.map(v=>({start:v.slice(0,5),end:v.slice(6)})),completed:false},
 {name:"Тестовый клиент",clientId:"u3",times:[{start:"09:00",end:"10:00"}],completed:true}]}}};
 renderWorkoutIndex(p);
 const near=(a,b)=>Math.abs(a-b)<1.1;
 check(innerWidth===w&&innerHeight===h,"viewport");
 for(const s of ["#workouts h1",".workout-date-hero",".workout-client-picker",".workout-month","#workouts-body>.navigation-group","#chat-open","#app-dock",".top .brand"]){
   const b=rect(q(s));check(near(b.left,24),s+" left "+b.left);
   if(!["#chat-open",".top .brand"].includes(s))check(near(b.right,w-24),s+" right "+b.right);
 }
 check(rect(q(".workout-client-picker summary")).bottom<rect(q("#chat-open")).top,"main action covered");
 check(near(rect(q("#theme")).right,w-24),"header right margin");
 const scroll=el("content-scroll");if(scroll.scrollHeight>scroll.clientHeight){scroll.scrollTop=8;check(scroll.scrollTop>0,"vertical scrolling disabled");scroll.scrollTop=0;}
 for(const e of all(".top .icon-button,.workout-month-head .icon-button,.workout-day,.workout-client-picker summary,#workouts-body button.navigation-row,#app-dock button,#chat-open")){
   if(rect(e).height>0)check(rect(e).height>=47.9,"button below 48: "+e.className+" "+rect(e).height);
 }
 for(const s of [".workout-date-hero",".workout-date-meta>span",".workout-date-meta>small",".workout-month-head strong",".workout-legend",".workout-member strong",".workout-member-times small",".workout-member-details",".workout-month-grid"]){
   for(const e of all(s))check(e.scrollWidth<=e.clientWidth+1,s+" overflow "+e.scrollWidth+"/"+e.clientWidth);
 }
 check(q(".workout-date-hero>strong").textContent===String(Number(lastDay)),"selected date changed");
 const heroStyle=getComputedStyle(q(".workout-date-hero>strong"));
 check(heroStyle.fontSize==="72px"&&heroStyle.fontWeight==="500","hero typography");
 check(heroStyle.fontVariantNumeric==="proportional-nums","hero numeric style");
 check(all(".workout-day").every(e=>["14px","17px"].includes(getComputedStyle(e).fontSize)),"calendar typography");

 check(all(".workout-member-times")[0].textContent===values.join(""),"time values changed");
 const timeRight=all(".workout-member-times").map(e=>rect(e).right);
 check(timeRight.every(v=>near(v,timeRight[0])),"time column not aligned");
 check(all(".workout-member-times small").every(e=>getComputedStyle(e).textAlign==="right"),"time alignment");
 check(all(".workout-day").length===Number(lastDay),"days lost");
 check(getComputedStyle(q(".workout-month-grid")).rowGap==="0px","calendar rows have extra gaps");
 check(rect(q(".workout-month-grid")).height<=24+6*48,"calendar stretched vertically");
 check(q(".workout-member strong").textContent===name,"name lost");
 q(".workout-client-picker summary").click();
 const pick=q(".workout-client-picker button");
 check(q(".workout-client-picker").open&&pick.scrollWidth<=pick.clientWidth+1&&rect(pick).height>=48,"picker overflow");
 pick.click();check(window.opened==="u2","picker action");
 for(const id of ["app-confirm-dialog","draft-dialog","group-action-menu","exception-dialog","month-dialog","payments-dialog","chat-menu"]){
   // These dialogs belong to their own active views, not the workout view.
   // Render their actual parent view before opening, and measure after entry motion.
   const parentIds=id==="group-action-menu"?["group","trainer-tools"]:id==="chat-menu"?["chat"]:[];
   for(const parent of parentIds)el(parent).hidden=false;
   const dialog=el(id);
   if(id==="month-dialog")el("month-title").textContent="2027";
   if(id==="chat-menu")dialog.replaceChildren(label("button","Ответить"),label("button","Закрепить"),label("button","Удалить"));
   dialog.showModal();
   getComputedStyle(dialog).transform;
   for(const animation of dialog.getAnimations())animation.finish();
   const b=rect(dialog),style=getComputedStyle(dialog);
   if(id==="month-dialog"||id==="payments-dialog"){
     check(b.left<1&&b.right>w-1,id+" full width");
     check(b.bottom>h-1,id+" bottom edge");
     check(style.backdropFilter==="none",id+" solid material");
     check(style.borderTopLeftRadius===(id==="month-dialog"?"0px":"28px"),id+" radius");
     if(id==="month-dialog"){
       const buttons=[...dialog.querySelectorAll(".month-toolbar button")].filter(e=>!e.hidden);
       const toolbar=dialog.querySelector(".month-toolbar"),foot=rect(toolbar);
       check(foot.bottom>h-24&&foot.bottom<=h,"calendar controls not at bottom");
       check(buttons.every(e=>near(rect(e).height,32)&&rect(e).left>=16&&rect(e).right<=w-16),"calendar compact toolbar size or overflow");
       check(buttons.every(e=>getComputedStyle(e).backdropFilter.includes("blur(24px)")),"calendar glass missing");
       check(buttons.every(e=>getComputedStyle(e).color===style.color),"calendar toolbar accent leak");
       check(dialog.querySelector("#month-grid").scrollHeight>=dialog.querySelector("#month-grid").clientHeight,"calendar scroll geometry");
     }
   }else{
     check(b.left>=15.9&&b.right<=w-15.9,id+" popup horizontal inset "+b.left+"/"+b.right);
     check(b.top>=15.9&&b.bottom<=h-15.9,id+" popup vertical inset "+b.top+"/"+b.bottom);
     check(style.borderRadius===(["chat-menu","group-action-menu"].includes(id)?"26px":"28px"),id+" popup radius "+style.borderRadius);
     const veil=getComputedStyle(dialog,"::backdrop");
     check(style.backdropFilter==="none",id+" matte popup");
     if(["chat-menu","group-action-menu"].includes(id)){
       check(veil.backdropFilter==="none"&&veil.backgroundColor==="rgba(0, 0, 0, 0)",id+" compact undimmed backdrop "+veil.backdropFilter+" "+veil.backgroundColor);
     }else{
       check(veil.backdropFilter.includes("blur(24px)"),id+" backdrop blur "+veil.backdropFilter);
       check(veil.backdropFilter.includes("saturate(1.2)"),id+" backdrop saturation "+veil.backdropFilter);
       check(veil.backgroundColor==="rgba(0, 0, 0, 0.3)",id+" veil density "+veil.backgroundColor);
     }
     check(style.backgroundColor.startsWith("rgb("),id+" opaque material "+style.backgroundColor);
   }
   check(dialog.scrollWidth<=dialog.clientWidth+1,id+" popup overflow");
   if(id==="app-confirm-dialog"){
     const primary=getComputedStyle(el("app-confirm-yes"));
     check(primary.backgroundColor==="rgb(217, 30, 37)"&&primary.backdropFilter==="none","popup primary solid");
   }
   dialog.close();
   getComputedStyle(dialog).transform;
   for(const animation of dialog.getAnimations())animation.finish();
   for(const parent of parentIds)el(parent).hidden=true;
 }

 return fail;
}
`;
const dir=fs.mkdtempSync(path.join(os.tmpdir(),"trenday-layout-"));
try{
 const cases=[];
 for(const [w,h] of [[360,740],[390,844],[430,932]])for(const theme of ["light","dark"])for(const [month,lastDay] of [["2026-09","30"],["2026-08","31"]])cases.push({w,h,theme,month,lastDay});
 const frames=cases.map((c,i)=>{
    const html=template.replace("</body>","<script>"+verify+"\nwindow.addEventListener('load',()=>{let failures;try{failures=checkLayout("+JSON.stringify(c)+")}catch(e){failures=[String(e)]}parent.postMessage({i:"+i+",failures},'*')});</"+"script></body>");
    fs.writeFileSync(path.join(dir,i+".html"),html);
    return '<iframe width="'+c.w+'" height="'+c.h+'" src="'+i+'.html" style="border:0"></iframe>';
 });
 fs.writeFileSync(path.join(dir,"index.html"),"<html><body><pre id='result'>PENDING</pre><script>const rows=[];window.addEventListener('message',e=>{rows[e.data.i]=e.data.failures;if(rows.filter(Boolean).length==="+cases.length+")document.getElementById('result').textContent=JSON.stringify(rows)});</script>"+frames.join("")+"</body></html>");
 const r=spawnSync(chrome,["--headless","--no-sandbox","--disable-dev-shm-usage","--allow-file-access-from-files","--disable-gpu","--virtual-time-budget=12000","--dump-dom",require("node:url").pathToFileURL(path.join(dir,"index.html")).href],{encoding:"utf8",timeout:60000,maxBuffer:5*1024*1024});
 assert.equal(r.status,0,r.stderr);
 const result=r.stdout.match(/<pre id="result">([^<]+)<\/pre>/)?.[1];
 assert.ok(result&&result!=="PENDING","browser test did not finish");
 const rows=JSON.parse(result);
 assert.deepEqual(rows.flatMap((fail,i)=>fail.map(f=>JSON.stringify(cases[i])+": "+f)),[],"Workout layout errors");
 console.log("Workout layout: 360×740, 390×844, 430×932; 2 themes, longest month and six-week grid: OK");
}finally{fs.rmSync(dir,{recursive:true,force:true});}
