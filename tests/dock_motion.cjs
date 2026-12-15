"use strict";
const assert=require("node:assert/strict");
const fs=require("node:fs");
const vm=require("node:vm");
const {M,destination,peak,spring,envelope,flight,webkitFlight}=require("../pwa/dock.js");
assert.equal(destination(-3,4),0);
assert.equal(destination(8,4),3);
assert.equal(destination(8,5),4);
assert.equal(destination(2.1,5),2);
assert.equal(destination(1.51,4),2);
assert.equal(peak(1,false),1.27);
assert.equal(peak(2,false),1.30);
assert.equal(peak(3,true),1.10);
const points=flight(1,1,false);
assert.equal(envelope(points,120),1.27);
assert.equal(envelope(points,275),1);
assert.equal(envelope(points,351),.85);
assert.equal(envelope(points,471),1);
assert.equal(envelope(flight(1,2,true),176),1);
for(const hz of [30,60,120]){
  let s={position:0,velocity:0};
  for(let i=0;i<hz;i++)s=spring(s.position,s.velocity,3,1/hz);
  assert.ok(Math.abs(s.position-3)<.001);
  assert.ok(Math.abs(s.velocity)<.01);
}
assert.equal(M.stiffness,350);
assert.equal(envelope(webkitFlight(1,2),80),1.16);
assert.equal(envelope(webkitFlight(1,2),230),1);
class Node {
  constructor(){this.handlers={};this.style={setProperty(k,v){this[k]=v}};this.dataset={};this.hidden=false;this.disabled=false;this.active=false;}
  addEventListener(k,f){(this.handlers[k]||=[]).push(f);}
  emit(k,event){for(const f of this.handlers[k]||[])f(event);}
  getAttribute(k){return k==="aria-current"&&this.active?"page":null;}
  closest(){return this;}
}
const dock=new Node(),track=new Node(),lens=new Node(),tabs=[0,1,2,3].map(()=>new Node());
let clicked=[],clock=0,frames=new Map(),seq=0,capture=null;
dock.querySelectorAll=()=>tabs;dock.getBoundingClientRect=()=>({width:360});
dock.setPointerCapture=id=>{capture=id;};dock.hasPointerCapture=id=>capture===id;
dock.releasePointerCapture=()=>{capture=null;};
let context;
tabs.forEach((b,i)=>b.click=()=>{clicked.push(i);tabs.forEach((n,j)=>n.active=j===i);context.TrenDayDock.sync();});
tabs.forEach((b,i)=>b.dataset.dock=["calendar","requests","group","profile"][i]);
tabs[0].active=true;
const reduced={matches:false,addEventListener(){}};
context=vm.createContext({document:{getElementById:id=>({"app-dock":dock,"dock-lens-track":track,"dock-lens":lens}[id])},
  window:{matchMedia:()=>reduced,CSS:{supports:()=>false}},navigator:{userAgent:"Safari"},
  performance:{now:()=>clock},requestAnimationFrame:f=>{frames.set(++seq,f);return seq;},cancelAnimationFrame:i=>frames.delete(i)});
vm.runInContext(fs.readFileSync("pwa/dock.js","utf8"),context);
context.TrenDayDock.sync();
assert.equal(dock.style["--dock-count"],"4");
assert.equal(dock.dataset.optics,"webkit");
assert.equal(track.style.transform,"translateX(0%)");
function advance(ms){const end=clock+ms;while(clock<end){clock+=Math.min(16,end-clock);const pending=[...frames];frames.clear();for(const [,f]of pending)f(clock);}}
function event(x,target=tabs[0]){return {pointerId:1,clientX:x,clientY:20,button:0,isPrimary:true,target,cancelable:true,preventDefault(){},stopImmediatePropagation(){}};}
dock.emit("pointerdown",event(45));
dock.emit("pointermove",event(225));
// iOS implicit capture transfer from the original button bubbles here.
dock.emit("lostpointercapture",event(225,tabs[0]));
assert.equal(track.style.transform,"translateX(200%)");
assert.deepEqual(clicked,[]);
dock.emit("pointerup",event(225));
advance(700);
assert.deepEqual(clicked,[2]);
assert.equal(track.style.transform,"translateX(200%)");
assert.equal(lens.style.transform,"scale(1)");
dock.emit("pointerdown",event(225,tabs[2]));
dock.emit("pointermove",event(315,tabs[2]));
dock.emit("pointercancel",event(315,tabs[2]));
advance(700);
assert.deepEqual(clicked,[2]);
assert.equal(track.style.transform,"translateX(200%)");
tabs[3].disabled=true;
dock.emit("pointerdown",event(225,tabs[2]));
dock.emit("pointermove",event(315,tabs[2]));
dock.emit("pointerup",event(315,tabs[2]));
advance(700);
assert.deepEqual(clicked,[2]);
assert.equal(track.style.transform,"translateX(200%)");
// Refused navigation must return to the committed tab.
tabs[1].click=()=>clicked.push("refused");
dock.emit("pointerdown",event(225,tabs[2]));
dock.emit("pointermove",event(135,tabs[2]));
dock.emit("pointerup",event(135,tabs[2]));
advance(700);
assert.equal(clicked.at(-1),"refused");
assert.equal(track.style.transform,"translateX(200%)");
// Accepted asynchronous navigation moves the lens immediately, without changing aria-current.
tabs[1].click=()=>{clicked.push("pending");context.TrenDayDock.beginNavigation("requests");};
dock.emit("pointerdown",event(225,tabs[2]));
dock.emit("pointermove",event(135,tabs[2]));
dock.emit("pointerup",event(135,tabs[2]));
advance(700);
assert.equal(track.style.transform,"translateX(100%)");
assert.equal(tabs[2].active,true);
context.TrenDayDock.finishNavigation();advance(700);
assert.equal(track.style.transform,"translateX(200%)");
context.TrenDayDock.beginNavigation("requests");advance(700);
tabs.forEach((b,i)=>b.active=i===1);context.TrenDayDock.sync();context.TrenDayDock.finishNavigation();advance(700);
assert.equal(track.style.transform,"translateX(100%)");
assert.equal(lens.style["--lens-matte"],undefined);
reduced.matches=true;
tabs.forEach((b,i)=>b.active=i===1);
context.TrenDayDock.sync();
assert.equal(track.style.transform,"translateX(100%)");
assert.equal(lens.style.transform,"scale(1)");
// Android must never load displacement maps, even if the engine accepts url().
const androidDock=new Node(), androidTrack=new Node(), androidLens=new Node();
androidDock.querySelectorAll=()=>tabs;
let imageCalls=0;
const androidRoot={dataset:{}};
const androidContext=vm.createContext({
  document:{documentElement:androidRoot,getElementById:id=>({"app-dock":androidDock,"dock-lens-track":androidTrack,"dock-lens":androidLens}[id])},
  window:{matchMedia:()=>reduced,CSS:{supports:()=>true}},
  navigator:{userAgent:"Mozilla/5.0 (Linux; Android 17) Chrome/158.0.0.0 Mobile Safari/537.36"},
  performance:{now:()=>clock},requestAnimationFrame:()=>1,cancelAnimationFrame(){},
  Image:class{constructor(){imageCalls++;}}
});
vm.runInContext(fs.readFileSync("pwa/dock.js","utf8"),androidContext);
androidContext.TrenDayDock.sync();
assert.equal(androidDock.dataset.optics,"android-lite");
assert.equal(androidRoot.dataset.dockPlatform,"android");
assert.equal(imageCalls,0);
assert.equal(androidLens.style["--lens-matte"],undefined);
assert.equal(androidTrack.style.transform,"translateX(100%)");
console.log("NavTasks dock geometry, motion, drag commit/cancel, reduced motion and Android lite: OK");
