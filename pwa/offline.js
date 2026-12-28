/* Explicit read-only account snapshot. The service worker never caches private APIs. */
(function(root){
  "use strict";
  const MAX_AGE=86400000, MAX_BYTES=2*1024*1024, MARK="trenday-offline-epoch-v1", PENDING="trenday-local-signout-v1";
  const fresh=(at,now=Date.now())=>Number.isFinite(at)&&at>0&&now>=at&&now-at<MAX_AGE;
  function prune(value,now=Date.now()){
    if(!value||!fresh(value.verifiedAt,now)||!value.uid||!Array.isArray(value.groups)||!value.entries)return null;
    const groups=new Map(value.groups.map(g=>[g.id,g.role]));
    for(const [id,entry] of Object.entries(value.entries)){
      if(!groups.has(id)){delete value.entries[id];continue;}
      for(const kind of ["calendar","requests"]){
        if(!fresh(entry[kind]?.at,now)||entry[kind].data.role!==groups.get(id))delete entry[kind];
      }
      if(!Object.keys(entry).length)delete value.entries[id];
    }
    return value;
  }
  function verify(old,data,now=Date.now()){
    const groups=data.groups.map(({id,name,role})=>({id,name,role}));
    const same=old?.uid===data.account.id?prune(old,now):null;
    const entries=same?.entries||{};
    const previous=new Map((same?.groups||[]).map(g=>[g.id,g.role]));
    const allowed=new Map(groups.map(g=>[g.id,g.role]));
    for(const id of Object.keys(entries))if(!allowed.has(id)||allowed.get(id)!==previous.get(id))delete entries[id];
    return {uid:data.account.id,name:data.account.name,verifiedAt:now,groups,entries,lastGroup:same?.lastGroup||""};
  }
  function put(value,id,kind,data,now=Date.now()){
    value=prune(value,now);
    if(!value||!["calendar","requests"].includes(kind)||!value.groups.some(g=>g.id===id&&g.role===data.role))return value;
    // Attendance is live-only; never persist participant marks in an offline snapshot.
    if(kind==="calendar"){
      data=JSON.parse(JSON.stringify(data));delete data.attendance;delete data.diaryCredits;delete data.replacementClients;
      for(const day of data.days||[])for(const session of day.sessions||[]){delete session.attendanceStatus;delete session.paidMinor;}
    }
    (value.entries[id]??={})[kind]={at:now,data};
    value.lastGroup=id;
    const ids=Object.keys(value.entries);
    if(ids.length>8){
      const oldest=ids.filter(k=>k!==id).sort((a,b)=>Math.max(value.entries[a].calendar?.at||0,value.entries[a].requests?.at||0)-Math.max(value.entries[b].calendar?.at||0,value.entries[b].requests?.at||0))[0];
      delete value.entries[oldest];
    }
    return value;
  }
  if(typeof module!=="undefined"&&module.exports)module.exports={fresh,prune,verify,put};
  if(typeof document==="undefined")return;
  let queue=Promise.resolve(), opening;
  function epoch(){
    try{
      if(!root.indexedDB||!root.crypto?.subtle||!root.crypto.randomUUID)return null;
      let e=localStorage.getItem(MARK);
      if(!e){e=root.crypto.randomUUID();localStorage.setItem(MARK,e);}
      return e;
    }catch{return null;}
  }
  function db(){
    if(!opening)opening=new Promise((resolve,reject)=>{
      const req=indexedDB.open("trenday-offline-v1",1);
      req.onupgradeneeded=()=>req.result.createObjectStore("snapshot");
      req.onsuccess=()=>{req.result.onversionchange=()=>{req.result.close();opening=null;};resolve(req.result);};
      req.onerror=()=>reject(req.error);req.onblocked=()=>reject(Error("storage blocked"));
    }).catch(e=>{opening=null;throw e;});
    return opening;
  }
  async function record(){
    const d=await db();
    return new Promise((resolve,reject)=>{const req=d.transaction("snapshot","readonly").objectStore("snapshot").get("current");req.onsuccess=()=>resolve(req.result);req.onerror=()=>reject(req.error);});
  }
  async function write(value,expected){
    if(!expected||epoch()!==expected)return;
    const d=await db();
    if(epoch()!==expected)return;
    return new Promise((resolve,reject)=>{
      const tx=d.transaction("snapshot","readwrite"),s=tx.objectStore("snapshot");
      if(value)s.put(value,"current");else s.delete("current");
      tx.oncomplete=resolve;tx.onerror=()=>reject(tx.error);tx.onabort=()=>reject(tx.error);
    });
  }
  async function read(expected){
    if(!expected||epoch()!==expected)return null;
    const r=await record();
    if(!r||r.epoch!==expected||epoch()!==expected)return null;
    const bytes=await crypto.subtle.decrypt({name:"AES-GCM",iv:r.iv,additionalData:new TextEncoder().encode(expected)},r.key,r.cipher);
    if(epoch()!==expected)return null;
    const value=prune(JSON.parse(new TextDecoder().decode(bytes)));
    if(!value)await write(null,expected);
    return value;
  }
  async function save(value,expected){
    if(!value||!expected||epoch()!==expected)return;
    const bytes=new TextEncoder().encode(JSON.stringify(value));
    if(bytes.length>MAX_BYTES){await write(null,expected);return;}
    const key=await crypto.subtle.generateKey({name:"AES-GCM",length:256},false,["encrypt","decrypt"]);
    const iv=crypto.getRandomValues(new Uint8Array(12));
    const cipher=await crypto.subtle.encrypt({name:"AES-GCM",iv,additionalData:new TextEncoder().encode(expected)},key,bytes);
    await write({epoch:expected,key,iv,cipher},expected);
  }
  function serial(fn){
    const task=queue.then(fn).catch(()=>null);
    queue=task;
    // Storage failure must never block online navigation indefinitely.
    let timer;return Promise.race([task,new Promise(resolve=>{timer=setTimeout(()=>resolve(null),1200);})]).finally(()=>clearTimeout(timer));
  }
  function clear(){
    let next;
    try{next=crypto.randomUUID();localStorage.setItem(MARK,next);}catch{return Promise.resolve(null);}
    return serial(()=>write(null,next));
  }
  function pending(){try{return localStorage.getItem(PENDING)==="1";}catch{return false;}}
  function signOut(){try{localStorage.setItem(PENDING,"1");}catch{return Promise.resolve(false);}return clear().then(()=>true);}
  function signedOut(){try{localStorage.removeItem(PENDING);}catch{}}
  root.TrenOffline={
    epoch,clear,pending,signOut,signedOut,marker:MARK,
    load:()=>serial(()=>pending()?null:read(epoch())),
    me:(data,e)=>serial(async()=>{
      if(!e||epoch()!==e||pending())return;
      const old=await read(e);
      // A different account invalidates requests from every old tab.
      if(old&&old.uid!==data.account.id){
        if(epoch()!==e)return;
        e=crypto.randomUUID();localStorage.setItem(MARK,e);
      }
      await save(verify(old,data),e);
    }),
    put:(id,kind,data,e,uid)=>serial(async()=>{
      if(pending())return;
      const old=await read(e);
      if(!old||old.uid!==uid)return;
      await save(put(old,id,kind,data),e);
    }),
    forgetGroup:(id,e)=>serial(async()=>{const v=await read(e);if(v){delete v.entries[id];await save(v,e);}})
  };
})(globalThis);
