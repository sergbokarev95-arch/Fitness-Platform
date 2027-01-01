"use strict";
const vm=require("node:vm"),fs=require("node:fs"),assert=require("node:assert/strict");
const source=fs.readFileSync("pwa/account.js","utf8");
const start=source.indexOf("let chatMotionOrigin="),end=source.indexOf("function showNow(name)",start);
assert(start>=0&&end>start);
const classes=new Set(),props={},button={hidden:false,getBoundingClientRect:()=>({left:24,top:650,right:76,bottom:702,width:52,height:52})},scroll={scrollTop:137};
let flight,reduce=false,transitions=0;
const ctx=vm.createContext({activeView:"calendar",account:{id:"u"},currentGroup:{id:"g"},protectedViews:new Set(["calendar","chat","profile"]),innerWidth:390,innerHeight:844,
 el:id=>id==="chat-open"?button:scroll,window:{matchMedia:()=>({matches:reduce})},
 document:{documentElement:{clientWidth:390,clientHeight:844,classList:{add:n=>classes.add(n),remove:(...names)=>names.forEach(n=>classes.delete(n))},style:{setProperty:(k,v)=>props[k]=v,removeProperty:k=>delete props[k]}},
 startViewTransition:cb=>{transitions++;let complete;const updateCallbackDone=Promise.resolve().then(cb);const finished=new Promise(r=>complete=r);flight={updateCallbackDone,finished,complete,skipTransition:()=>complete()};return flight}},
 showNow:name=>{ctx.activeView=name;button.hidden=name==="chat";scroll.scrollTop=0;}});
vm.runInContext(source.slice(start,end),ctx);
const evalCode=code=>vm.runInContext(code,ctx);
async function test(){
 evalCode('chatMotionOrigin={rect:chatOriginRect(),uid:"u",groupId:"g",view:"calendar",scrollTop:137}');
 await evalCode('show("chat")');assert.equal(ctx.activeView,"chat");assert(classes.has("chat-motion-enter"));
 assert.equal(props["--chat-origin-clip"],"650px 314px 142px 24px round 26px");
 flight.complete();await new Promise(r=>setImmediate(r));assert.equal(classes.size,0);
 button.getBoundingClientRect=()=>({left:18,top:640,right:70,bottom:692,width:52,height:52});
 await evalCode('show("calendar")');assert.equal(ctx.activeView,"calendar");assert.equal(scroll.scrollTop,137);assert(classes.has("chat-motion-exit"));
 assert.equal(props["--chat-origin-clip"],"640px 320px 152px 18px round 26px");
 flight.complete();await new Promise(r=>setImmediate(r));assert.equal(classes.size,0);
 reduce=true;evalCode('chatMotionOrigin={rect:chatOriginRect(),uid:"u",groupId:"g",view:"calendar",scrollTop:2}');
 await evalCode('show("chat")');assert.equal(ctx.activeView,"chat");assert.equal(transitions,2);
 await evalCode('show("calendar")');assert.equal(scroll.scrollTop,2);
 reduce=false;evalCode('chatMotionOrigin={rect:chatOriginRect(),uid:"u",groupId:"g",view:"calendar",scrollTop:2}');
 ctx.account={id:"different"};await evalCode('show("chat")');assert.equal(transitions,2);
 console.log("Chat origin: exact measured source, reverse, scroll restore, reduced motion and account isolation OK");
}
test().catch(e=>{console.error(e);process.exitCode=1;});

// Android motion uses an independent platform window drawable and a single
// normal route; no animated Compose content, clipping or backdrop capture.
const nativeDir="android/app/src/main/java/ru/trenday/app/";
const shell=fs.readFileSync(nativeDir+"MainActivity.kt","utf8");
const native=fs.readFileSync(nativeDir+"TrenChatWindowTransition.kt","utf8");
assert.equal((shell.match(/\bNativeChatPanel\s*\(/g)||[]).length,1);
assert.match(shell,/if\(selected==2&&!settingsOpen&&group!=null\)\s*\{/);
assert.match(shell,/TrenFloatingChatButton\(bg,surface,ink\)\{navigate\(2\)\}/);
assert.match(shell,/chatTransition.close\(bg.toArgb\(\),surface.toArgb\(\),ink.toArgb\(\)\)\{goBackImmediate\(\)\}/);
assert.match(native,/host.overlay.add\(shape\)/);
assert.match(native,/animate\(260,\{shape.progress=it\}\)\{\s*swap\(\)/);
assert.match(native,/animate\(100,\{shape.coverage=it\}\)\{\s*swap\(\)/);
assert.doesNotMatch(native,/\b(?:NativeChatPanel|rememberLayerBackdrop|layerBackdrop|graphicsLayer|drawWithContent|clipPath|Animatable|LaunchedEffect)\s*\(/);
assert.equal(fs.existsSync(nativeDir+"TrenChatOriginScreen.kt"),false);
console.log("Native chat: single route, independent window drawable, route swap under opaque cover OK");
