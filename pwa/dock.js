/* Web port of the accepted NavTasks Beta21 dock motion. No business state here. */
(function(root){
  "use strict";
  const M=Object.freeze({stiffness:350,damping:.86,rise:120,fall:155,squash:76,recover:120,rapidRise:50,rapidRecover:126,rapidWindow:225,release:100,maxScale:1.30,repeat:1.06});
  const clamp=(n,lo,hi)=>Math.max(lo,Math.min(hi,n));
  const destination=(p,count)=>clamp(Math.round(p),0,count-1);
  function peak(distance,rapid){return distance<=.01?1:rapid?1.10:Math.min(M.maxScale,1.24+.03*Math.min(2,distance));}
  function spring(position,velocity,target,dt){
    const steps=Math.max(1,Math.ceil(Math.min(dt,.064)/.008)),h=Math.min(dt,.064)/steps;
    for(let i=0;i<steps;i++){
      velocity+=(-M.stiffness*(position-target)-2*M.damping*Math.sqrt(M.stiffness)*velocity)*h;
      position+=velocity*h;
    }
    return {position,velocity};
  }
  function envelope(points,elapsed){
    if(elapsed>=points.at(-1)[0])return points.at(-1)[1];
    for(let i=1;i<points.length;i++){
      if(elapsed<=points[i][0]){
        const [t0,s0]=points[i-1],[t1,s1]=points[i];
        const f=clamp((elapsed-t0)/(t1-t0),0,1),e=f*f*(3-2*f);
        return s0+(s1-s0)*e;
      }
    }
    return points[0][1];
  }
  function flight(scale,distance,rapid){
    return rapid?[[0,scale],[50,peak(distance,true)],[176,1]]:
      [[0,scale],[120,peak(distance,false)],[275,1],[351,.85],[471,1]];
  }
  function webkitFlight(scale,distance){return [[0,scale],[80,Math.min(1.16,peak(distance,false))],[230,1]];}
  if(typeof module!=="undefined"&&module.exports)module.exports={M,clamp,destination,peak,spring,envelope,flight,webkitFlight};
  if(typeof document==="undefined")return;
  const dock=document.getElementById("app-dock"),track=document.getElementById("dock-lens-track"),lens=document.getElementById("dock-lens");
  if(!dock||!track||!lens)return;
  // Mobile Chromium: one static backdrop only. Never enable the expensive
  // SVG displacement path on Android, even if CSS.supports reports true.
  const android=/Android/i.test(navigator.userAgent);
  if(android){dock.dataset.optics="android-lite";if(document.documentElement)document.documentElement.dataset.dockPlatform="android";}
  const tabs=[...dock.querySelectorAll("[data-dock]")];
  dock.style.setProperty("--dock-count",String(tabs.length));
  const webkit=!android&&/AppleWebKit|Safari/i.test(navigator.userAgent)&&!/Chrome|Chromium|Edg\//i.test(navigator.userAgent);
  if(webkit)dock.dataset.optics="webkit";
  const reduced=window.matchMedia("(prefers-reduced-motion: reduce)");
  let pending=-1,committed=-1,target=0,position=0,velocity=0,scale=1,frame=0,last=0,motionStart=0,lastFlight=-Infinity,points=[[0,1],[1,1]],drag=null,suppressUntil=0,releaseTarget=-1,releaseTime=-Infinity;
  function paint(){
    const x="translateX("+position*100+"%)",s="scale("+scale+")";
    if(track.style.transform!==x)track.style.transform=x;
    if(lens.style.transform!==s)lens.style.transform=s;
    // WebKit animates transform only, not a per-frame filter/background repaint.
    if(!android&&!webkit)lens.style.setProperty("--lens-matte",String(1-.7*clamp((scale-1)/.30,0,1)));
  }
  function stop(){if(frame)cancelAnimationFrame(frame);frame=0;last=0;}
  function snap(i){stop();position=target=i;velocity=0;scale=1;paint();}
  function start(pointsNext,now=performance.now()){
    points=pointsNext;motionStart=now;
    if(!frame){last=now;frame=requestAnimationFrame(tick);}
  }
  function tick(now){
    frame=0;const dt=Math.max(0,(now-last)/1000);last=now;
    if(!drag?.moving){
      const step=spring(position,velocity,target,dt);
      position=step.position;velocity=step.velocity;
      if(Math.abs(position-target)<.001&&Math.abs(velocity)<.01){position=target;velocity=0;}
    }
    scale=envelope(points,now-motionStart);paint();
    if(Math.abs(position-target)>.001||Math.abs(velocity)>.01||now-motionStart<points.at(-1)[0])frame=requestAnimationFrame(tick);
  }
  function sync(){
    if(dock.hidden){stop();const old=drag;drag=null;if(old&&dock.hasPointerCapture(old.id))dock.releasePointerCapture(old.id);committed=-1;pending=-1;releaseTarget=-1;return;}
    const i=tabs.findIndex(b=>b.getAttribute("aria-current")==="page");
    if(i<0){track.hidden=true;return;}track.hidden=false;
    if(committed<0||reduced.matches){pending=-1;committed=i;snap(i);return;}
    if(pending>=0){
      if(i===pending){committed=i;pending=-1;releaseTarget=-1;return;}
      if(i===committed)return;
      pending=-1;
    }
    if(drag?.moving)return;
    if(i===committed&&Math.abs(target-i)<.001)return;
    const now=performance.now(),distance=Math.abs(position-i),rapid=now-lastFlight<M.rapidWindow;
    const released=i===releaseTarget&&now-releaseTime<16000;
    releaseTarget=-1;committed=i;target=i;lastFlight=now;
    start(released||distance<=.01?[[0,scale],[M.release,1]]:webkit?webkitFlight(scale,distance):flight(scale,distance,rapid),now);
  }
  function release(ev,cancel){
    if(!drag||drag.id!==ev.pointerId)return;
    const moving=drag.moving;drag=null;
    if(dock.hasPointerCapture(ev.pointerId))dock.releasePointerCapture(ev.pointerId);
    if(!moving)return;
    suppressUntil=performance.now()+250;
    const i=destination(position,tabs.length);
    target=committed;
    if(!cancel&&!tabs[i].disabled&&i!==committed){releaseTarget=i;releaseTime=performance.now();tabs[i].click();}
    // A real navigation may fail or be refused by the unsaved-request guard.
    // The lens tracks the committed view, never an unconfirmed selection.
    target=pending>=0?pending:committed;
    if(reduced.matches)snap(committed);else start([[0,scale],[M.release,1]]);
  }
  dock.addEventListener("pointerdown",e=>{
    // A fresh pointer press is not a synthetic click from the previous drag.
    suppressUntil=0;
    if(dock.hidden||pending>=0||committed<0||!e.isPrimary||e.button!==0||drag||reduced.matches)return;
    const b=e.target.closest("[data-dock]");
    if(!b||b.disabled||tabs.indexOf(b)!==committed)return;
    drag={id:e.pointerId,x:e.clientX,y:e.clientY,start:position,cellWidth:dock.getBoundingClientRect().width/tabs.length,moving:false};
    // Capture only when dragging starts: a normal tap must still reach its button.
  });
  dock.addEventListener("pointermove",e=>{
    if(!drag||drag.id!==e.pointerId)return;
    const dx=e.clientX-drag.x,dy=e.clientY-drag.y;
    if(!drag.moving){
      if(Math.abs(dy)>12&&Math.abs(dy)>Math.abs(dx)){drag=null;return;}
      if(Math.abs(dx)<9||Math.abs(dx)<Math.abs(dy)*1.3)return;
      drag.moving=true;try{dock.setPointerCapture(e.pointerId);}catch{}stop();velocity=0;
      start([[0,scale],[webkit?90:140,webkit?1.16:M.maxScale]]);
    }
    const width=drag.cellWidth;
    position=target=clamp(drag.start+dx/Math.max(1,width),0,tabs.length-1);paint();
    if(e.cancelable)e.preventDefault();
  });
  dock.addEventListener("pointerup",e=>release(e,false));
  dock.addEventListener("pointercancel",e=>release(e,true));
  dock.addEventListener("pointerleave",e=>{if(drag?.id===e.pointerId&&!drag.moving)drag=null;});
  // On touch, implicit button capture is transferred to the dock. Its
  // bubbled lostpointercapture must not cancel the new dock capture.
  dock.addEventListener("lostpointercapture",e=>{if(e.target===dock)release(e,true);});
  dock.addEventListener("click",e=>{
    if(e.isTrusted&&e.detail!==0&&performance.now()<suppressUntil){suppressUntil=0;e.stopImmediatePropagation();e.preventDefault();return;}
    const b=e.target.closest("[data-dock]");
    if(!b||b.disabled||reduced.matches||tabs.indexOf(b)!==committed||drag?.moving||frame)return;
    start([[0,1],[85,M.repeat],[240,1]]);
  },true);
  reduced.addEventListener?.("change",()=>{drag=null;pending=-1;if(committed>=0)snap(committed);});
  // Give immediate visual feedback for an accepted navigation while the
  // server loads. aria-current remains committed until the real view opens.
  function beginNavigation(tab){
    if(!webkit||dock.hidden||committed<0||reduced.matches)return;
    const i=tabs.findIndex(b=>b.dataset.dock===tab);
    if(i<0||i===committed||tabs[i].disabled)return;
    pending=i;target=i;
    start(webkitFlight(scale,Math.abs(position-i)));
  }
  function finishNavigation(){
    if(pending<0)return;
    pending=-1;releaseTarget=-1;
    if(committed>=0){target=committed;start([[0,scale],[M.release,1]]);}
  }
  root.TrenDayDock={sync,beginNavigation,finishNavigation};
  // SVG backdrop displacement is an enhancement only. UA gate avoids
  // engines that parse url() but do not render SVG backdrop filters.
  const chromium=/(?:Chrome|Chromium|Edg|OPR)\//.test(navigator.userAgent)&&!/CriOS|FxiOS|EdgiOS/.test(navigator.userAgent);
  if(!android&&chromium&&window.CSS?.supports("backdrop-filter","url(#td-bar-refraction)")){
    Promise.all(["./dock-bar-map.png","./dock-lens-map.png"].map(src=>new Promise((resolve,reject)=>{
      const image=new Image();image.onload=resolve;image.onerror=reject;image.src=src;
    }))).then(()=>{dock.dataset.optics="svg";}).catch(()=>{});
  }
})(globalThis);
