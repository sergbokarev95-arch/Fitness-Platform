"use strict";
const vm=require("node:vm"),fs=require("node:fs"),assert=require("node:assert/strict");
const source=fs.readFileSync("pwa/startup-theme.js","utf8");
const docHandlers={},winHandlers={},timers=new Map();
let seq=0,redirect="";
const ids=Object.fromEntries(["startup-screen","startup-loading","startup-error","startup-error-title","startup-error-text"].map(id=>[id,{hidden:id==="startup-error"}]));
const ctx=vm.createContext({
  document:{documentElement:{dataset:{entry:"account"}},getElementById:id=>ids[id],addEventListener:(name,fn)=>docHandlers[name]=fn},
  window:{addEventListener:(name,fn)=>winHandlers[name]=fn,matchMedia:()=>({matches:false})},navigator:{},localStorage:{getItem:()=>"system"},
  location:{href:"https://trenday.ru/api/pwa/account.html#join=synthetic",replace:url=>redirect=url},
  URL,Date,setTimeout:(fn,delay)=>{assert.equal(delay,45000);timers.set(++seq,fn);return seq;},clearTimeout:id=>timers.delete(id)
});
vm.runInContext(source,ctx);
assert.equal(ctx.document.documentElement.dataset.theme,"light");
assert.equal(timers.size,1);
winHandlers.error({filename:"https://trenday.ru/api/pwa/account.js?v=0.0.23"});
assert.equal(ids["startup-loading"].hidden,true);
assert.equal(ids["startup-error"].hidden,false);
let prevented=false;
docHandlers.click({target:{id:"startup-retry"},preventDefault(){prevented=true;},stopImmediatePropagation(){}});
assert.equal(prevented,true);
assert.equal(new URL(redirect).hash,"#join=synthetic");
assert.ok(new URL(redirect).searchParams.has("refresh"));
ctx.TrenStartup.begin();ids["startup-loading"].hidden=false;ids["startup-error"].hidden=true;
assert.equal(timers.size,1);
for(const fn of [...timers.values()])fn();
assert.equal(ids["startup-error"].hidden,false);
ctx.TrenStartup.begin();ctx.TrenStartup.settle();
assert.equal(timers.size,0);
console.log("Startup asset failure, watchdog and safe reload: OK");
