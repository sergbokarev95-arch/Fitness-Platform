"use strict";
const vm=require("node:vm"),fs=require("node:fs"),assert=require("node:assert/strict");
const events={},notices=[];
let allowed=true;
const context={
  URL, self:{location:{origin:"https://example.test"},addEventListener:(type,fn)=>{events[type]=fn;},registration:{showNotification:(title,opts)=>notices.push([title,opts.body])}},
  setTimeout,clearTimeout,AbortController,
  fetch:async(path,options)=>{
    assert.equal(path,"/api/accounts/notifications/chat-preview");
    assert.equal(options.method,"POST");
    assert.equal(options.credentials,"same-origin");
    assert.equal(options.cache,"no-store");
    assert.deepEqual(JSON.parse(options.body),{job:12});
    return {ok:allowed,json:async()=>({title:"Автор",body:"Тестовое сообщение"})};
  }
};
vm.runInNewContext(fs.readFileSync("pwa/sw.js","utf8"),context);
async function push(){
  let done;
  events.push({data:{json:()=>({title:"TrenDay",body:"Новое сообщение",tag:"td-12",chatJob:12})},waitUntil:p=>{done=p;}});
  await done;
}
(async()=>{
  for(const method of ["GET","POST"]){
    events.fetch({
      request:{method,url:"https://example.test/api/accounts/notifications/chat-preview"},
      respondWith(){assert.fail("Private API must bypass the offline cache");}
    });
  }
  await push();allowed=false;await push();
  assert.deepEqual(notices,[["Автор","Тестовое сообщение"],["TrenDay","Новое сообщение"]]);
  console.log("Session-bound chat preview and generic fallback: OK");
})().catch(err=>{console.error(err);process.exitCode=1;});
