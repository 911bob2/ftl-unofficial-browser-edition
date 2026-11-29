import {hangMs} from './lib/hang.mjs';
// Settings > Layout on the website (docs/HUD_LAYOUT.md, round 28), in vanilla or in a Hyperspace session (the loader's
// preload sets window.ftlModSession from FTL_HS_MOD_SESSION): a new run on the Kestrel with an enemy, the game bar's
// Layout switched to Original, Wide and Custom as a player does it, and the window shaped as a 16:9 screen, the Galaxy
// S23 Ultra's 19.3:9, a 2.2:1 phone, a 21:9 monitor and a 4:3 tablet. For each: Original keeps the 1280 x 720 picture
// with borders and moves nothing; Wide and Custom fill the window with no borders, keep every group on the frame and
// apart, keep the player's rooms clear of the groups and the ships apart; the real mouse on a drawn control (the jump,
// ship and options buttons, every system box, a weapon slot, a subsystem, a crew box) hovers that control, and on an
// enemy room hovers that room. Custom is arranged with the mouse in the arranger (drag, snap, Done), kept by the
// browser and still there after a reload; Cancel drops a drag; Reset clears it.
// Test-only. Output: /out/hudlayout-<fixture>-<mode>-<size>.png (the game's frame) and -page.png (the window),
// HUDLAYOUT_OUT.
//   [FTL_HS_MOD_SESSION=/assets/mod-session.json NODE_OPTIONS=--import=<preload>] node /app/tests/hud-layout.mjs
import assert from 'node:assert/strict';
import {spawn} from 'node:child_process';
import {mkdir,readFile,writeFile} from 'node:fs/promises';
import {join} from 'node:path';
import {chromium} from 'playwright';
import {withOnboarding} from './lib/onboarding.mjs';
import {expectedConsoleError,launchGame} from './lib/launch.mjs';

const port=8094,origin='http://localhost:'+port,out=process.env.HUDLAYOUT_OUT||'/out';
const data=join(process.cwd(),'.build/fixture-hudlayout');await mkdir(data,{recursive:true});await mkdir(out,{recursive:true});
const env={...process.env,ASPNETCORE_URLS:'http://127.0.0.1:'+port,ASPNETCORE_ENVIRONMENT:'Development',FTL_DATA_DIR:data,FTL_ASSETS_DIR:'/assets',PUBLIC_ORIGIN:origin,TRUSTED_PROXIES:'127.0.0.1',FTL_TEST_RUNNER_ENABLED:'false',FTL_REGISTER_LIMIT:'200',FTL_LOGIN_LIMIT:'500',FTL_PUBLIC_LIMIT:'5000'};
const code=await new Promise(resolve=>{const p=spawn('dotnet',['/app/Ftl.Server.dll','create-accounts','user01:user'],{cwd:'/app',stdio:'ignore',env});p.on('error',()=>resolve(1));p.on('exit',resolve);});
assert.equal(code,0,'fixture accounts');
const server=spawn('dotnet',['/app/Ftl.Server.dll'],{cwd:'/app',stdio:'ignore',env});
const deadline=Date.now()+hangMs(180000);
while(!await fetch(origin+'/health/ready').then(r=>r.ok).catch(()=>false)){if(server.exitCode!==null||Date.now()>deadline)throw Error('fixture server did not start');await new Promise(r=>setTimeout(r,250));}
const initial=new Map((await readFile(data+'/bootstrap-credentials.txt','utf8')).trim().split(/\r?\n/).map(l=>l.split('\t')));
const session=process.env.FTL_HS_MOD_SESSION?JSON.parse(await readFile(process.env.FTL_HS_MOD_SESSION,'utf8')):null;
const hs=!!session?.hyperspace;
// The shapes of the game's part of the window (canvas CSS pixels): the frame is 720 high on wider shapes, 1280 wide on
// taller ones (HudLayout.desktopFrame).
const sizes=[['16x9',1600,900],['s23u-19x9',1544,720],['2.2x1',1584,720],['21x9',1680,720],['4x3',1200,900]];
const browser=withOnboarding(await chromium.launch({headless:true,args:['--disable-dev-shm-usage']}),origin),context=await browser.newContext({viewport:{width:1700,height:1000}}),page=await context.newPage();
const errors=[];page.setDefaultTimeout(120000);
page.on('pageerror',e=>errors.push('PAGE '+e.message));page.on('crash',()=>{errors.push('PAGE CRASHED');console.log('PAGE CRASHED');});
page.on('console',e=>{if(e.type()==='error'&&!expectedConsoleError(e)&&!/Content Security Policy directive 'style-src/.test(e.text()))errors.push('CONSOLE '+e.text());});
let failed=false,fixture=hs?'hs':'vanilla';
const pass=t=>console.log('PASS '+t);
const report={fixture:null,cases:[]};
const overlap=(a,b)=>{const w=Math.min(a[0]+a[2],b[0]+b[2])-Math.max(a[0],b[0]),h=Math.min(a[1]+a[3],b[1]+b[3])-Math.max(a[1],b[1]);return w>0&&h>0?w*h:0;};
try{
 const ready=page.waitForResponse(r=>r.url().endsWith('/api/auth/me')).catch(e=>e);await page.goto(origin);await ready;await page.waitForFunction(()=>document.body.dataset.sessionReady==='true');
 await page.evaluate(async({username,initial})=>{let csrf=(await (await fetch('/api/auth/csrf')).json()).token;const post=(p,b)=>fetch('/api/auth/'+p,{method:'POST',headers:{'Content-Type':'application/json','X-CSRF-TOKEN':csrf},body:JSON.stringify(b)});const password='hudlayout-fixture-'+username;let r=await post('login',{username,password});if(r.status===401)r=await post('login',{username,password:initial});if(!r.ok)throw Error('login '+r.status);csrf=(await (await fetch('/api/auth/csrf')).json()).token;if((await (await fetch('/api/auth/me')).json()).mustChangePassword){r=await post('password',{currentPassword:initial,newPassword:password});if(!r.ok)throw Error('rotation');csrf=(await (await fetch('/api/auth/csrf')).json()).token;await post('login',{username,password});}},{username:'user01',initial:initial.get('user01')});
 await page.goto(origin);
 await launchGame(page);
 await page.waitForFunction(()=>JSON.parse(window.ftlEngine.debugSnapshot()).state==='MainMenuState',{},{timeout:180000});
 const snapshot=async()=>JSON.parse(await page.evaluate(()=>window.ftlEngine.debugSnapshot()));
 const probe=async()=>JSON.parse(await page.evaluate(()=>window.hudLayoutProbe()));
 // Hyperspace sessions: Lua in the running game (what it prints), and where the hull number and version label are drawn
 const lua=code=>page.evaluate(c=>window.hudLayoutLua(c),code);
 const pixels=async()=>JSON.parse(await page.evaluate(()=>window.hudLayoutPixels()));
 const inside=(r,g,s=0)=>r[0]>=g[0]-s&&r[1]>=g[1]-s&&r[0]+r[2]<=g[0]+g[2]+s&&r[1]+r[3]<=g[1]+g[3]+s;
const middle=(r,g)=>{const x=r[0]+r[2]/2,y=r[1]+r[3]/2;return x>=g[0]&&y>=g[1]&&x<g[0]+g[2]&&y<g[1]+g[3];};
 const flush=()=>page.evaluate(()=>new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(()=>requestAnimationFrame(r)))));
 const key=async k=>{await page.locator('#game').press(k);await flush();await flush();};
 const closeWindows=async()=>{for(let i=0;i<40;i++){const s=await snapshot(),w=s.window;if(w==='game')return;
   if(w!=='DialogueWindow')await key('Escape');else if(s.dialogue?.ready){const p=JSON.parse(await page.evaluate(()=>window.consoleProbe())),c=p.choices.findIndex(t=>/proceed|enough|continue|leave|ignore/i.test(t));await key(String(c>=0?c+1:1+i%Math.max(1,p.choices.length)));}
   await page.waitForTimeout(400);}throw Error('a window stays open: '+(await snapshot()).window);};
 // frame coordinates -> page coordinates: the canvas box shows the frame scaled to fit (object-fit: contain)
 const toPage=async(x,y)=>{const box=await page.locator('#game').boundingBox(),[fw,fh]=await page.evaluate(()=>[window.ftlEngine.frameWidth(),window.ftlEngine.frameHeight()]),s=Math.min(box.width/fw,box.height/fh);return [box.x+(box.width-fw*s)/2+(x+.5)*s,box.y+(box.height-fh*s)/2+(y+.5)*s];};
 const mouseTo=async(x,y)=>{const [px,py]=await toPage(x,y);await page.mouse.move(px,py);await flush();await flush();};
 const openLayout=async()=>{if(!await page.locator('#layout-options').evaluate(e=>e.open))await page.locator('#layout-summary').click();};
 const choose=async mode=>{await openLayout();await page.locator(`input[name="hud-layout"][value="${mode}"]`).check();await flush();await flush();};
 const closeLayout=async()=>{if(await page.locator('#layout-options').evaluate(e=>e.open))await page.locator('#layout-summary').click();await page.locator('#game').focus();await flush();};
 // the window shaped so the canvas box is w x h (the page's bar and margins measured, then the viewport set around them)
 const shape=async(w,h)=>{for(let i=0;i<3;i++){const vp=page.viewportSize(),box=await page.locator('#game').evaluate(e=>[e.clientWidth,e.clientHeight]);if(box[0]===w&&box[1]===h)break;await page.setViewportSize({width:Math.max(400,vp.width+w-box[0]),height:Math.max(300,vp.height+h-box[1])});await page.waitForTimeout(250);await flush();}
   await flush();await flush();return page.locator('#game').evaluate(e=>[e.clientWidth,e.clientHeight]);};
 const frameShot=async name=>{await flush();const d=await page.evaluate(()=>document.getElementById('game').toDataURL('image/png'));await writeFile(join(out,name+'.png'),Buffer.from(d.split(',')[1],'base64'));};
 const pageShot=async name=>{await page.screenshot({path:join(out,name+'-page.png')});};

 await page.evaluate(()=>window.ftlEngine.newRun('PLAYER_SHIP_HARD',1));
 await page.waitForFunction(()=>JSON.parse(window.ftlEngine.debugSnapshot()).state==='InGameState',{},{timeout:120000});
 await page.waitForTimeout(1500);await closeWindows();await page.locator('#game').focus();
 const enemySpec=await page.evaluate(()=>window.hudLayoutSpawnEnemy());
 fixture=JSON.parse(await page.evaluate(()=>window.consoleProbe())).multipleOver?'F3':hs?'F2':'vanilla';report.fixture=fixture;
 console.log(fixture+': enemy '+enemySpec);
 // paused, so the frames hold still (the space bar, as a player pauses)
 await key('Space');await flush();
 assert.equal((await snapshot()).paused,true,'the space bar pauses');

 // Original at 16:9: the base the other modes are compared to
 await choose('original');await closeLayout();
 await shape(1600,900);
 const base=await probe();
 assert.deepEqual(base.frame,[1280,720],'Original: the 1280 x 720 frame');
 const baseOverlaps={};{const ids=Object.keys(base.groups);for(let i=0;i<ids.length;i++)for(let j=i+1;j<ids.length;j++){const a=overlap(base.groups[ids[i]],base.groups[ids[j]]);if(a)baseOverlaps[ids[i]+'/'+ids[j]]=a;}}
 const baseCover=Object.fromEntries(Object.entries(base.groups).map(([g,r])=>[g,overlap(r,base.player)]));
 const baseGap=base.enemyShip?base.enemyShip[0]-(base.player[0]+base.player[2]):0;

 // the real mouse on each drawn control hovers it; the enemy room under the mouse is hovered
 const hits=async(p,what)=>{
  let n=0;
  const names=p.controls.map(c=>c.name);
  const pick=names.filter(n=>/^status:(jump|ship|options)$/.test(n)||/^systems:(?!slot)/.test(n)||/^systems:slot0/.test(n)||/^subsystems:/.test(n)||/^crew:0$/.test(n));
  for(const name of pick){
   const c=(await probe()).controls.find(c=>c.name===name);if(!c)throw Error(what+': '+name+' went away');
   await mouseTo(c.rect[0]+(c.rect[2]>>1),c.rect[1]+(c.rect[3]>>1));
   const now=(await probe()).controls.find(c=>c.name===name);
   assert.ok(now?.hovered,what+': the mouse on the drawn '+name+' '+JSON.stringify(c.rect)+' hovers it');n++;
  }
  // an enemy room: the real mouse on its drawn middle maps to it through the game's mouse path (a room is hovered only
  // while a weapon aims; the mapping is the same, InGameState.updateClickEvent)
  if(p.enemyRoom){const at=p.enemyRoom.at;await mouseTo(at[0],at[1]);const h=(await probe()).enemyRoomAtMouse;assert.equal(h,p.enemyRoom.id,what+': the mouse on the enemy\'s drawn room '+p.enemyRoom.id+' '+JSON.stringify(at)+' maps to room '+h);n++;}
  else if(p.enemyShip)throw Error(what+': no enemy room in the probe');
  await mouseTo(2,2);
  return n;
 };
 const judge=async(mode,[name,w,h])=>{
  const what=fixture+' '+mode+' '+name;let box=await shape(w,h);
  // Original keeps its 16:9 canvas in the page whatever the window's shape: the window grows until it shows all of it
  if(mode==='original'){const bb=await page.locator('#game').boundingBox(),vp=page.viewportSize();
   if(bb.y+bb.height>vp.height){await page.setViewportSize({width:vp.width,height:Math.ceil(bb.y+bb.height)+16});await flush();await flush();box=await page.locator('#game').evaluate(e=>[e.clientWidth,e.clientHeight]);}}
  const p=await probe();
  const shapeNow=box[0]/box[1];
  if(mode==='original'){
   assert.deepEqual(p.frame,[1280,720],what+': Original keeps the 1280 x 720 frame');
   for(const [g,s] of Object.entries(p.shift))assert.deepEqual(s,[0,0],what+': Original moves '+g);
   assert.deepEqual(p.player,base.player,what+': the player\'s ship where it always is');
  }else{
   const fs=p.frame[0]/p.frame[1];
   assert.ok(Math.abs(fs-shapeNow)/shapeNow<0.01,what+': the frame '+p.frame+' has the window\'s shape '+box+' (no borders)');
   assert.deepEqual(await page.evaluate(()=>{const c=document.getElementById('game');return [c.width,c.height];}),p.frame,what+': the canvas is the frame');
   // on the frame, or as far past an edge as the game itself draws the group (the target box's frame ends 2 px past 1280)
   for(const [g,r] of Object.entries(p.groups)){const o=base.groups[g]??[0,0,0,0],ox=Math.max(0,o[0]+o[2]-1280),oy=Math.max(0,o[1]+o[3]-720);
    assert.ok(r[0]>=0&&r[1]>=0&&r[0]+r[2]<=p.frame[0]+ox&&r[1]+r[3]<=p.frame[1]+oy,what+': '+g+' '+r+' on the frame');}
   const ids=Object.keys(p.groups);
   for(let i=0;i<ids.length;i++)for(let j=i+1;j<ids.length;j++){const k=ids[i]+'/'+ids[j],a=overlap(p.groups[ids[i]],p.groups[ids[j]]);assert.ok(a<=(baseOverlaps[k]??0),what+': '+k+' overlap '+a+' (Original '+(baseOverlaps[k]??0)+')');}
   for(const [g,r] of Object.entries(p.groups))if(g!=='enemy')assert.ok(overlap(r,p.player)<=(baseCover[g]??0),what+': '+g+' covers '+overlap(r,p.player)+' of the player\'s rooms (Original '+(baseCover[g]??0)+')');
   if(p.enemyShip){assert.equal(overlap(p.enemyShip,p.player),0,what+': the ships\' rooms apart');const allowed=baseGap+(mode==='custom'?Math.min(0,p.shift.enemy[0]):0);assert.ok(p.enemyShip[0]-(p.player[0]+p.player[2])>=allowed,what+': the ships at least as far apart as in Original (less only by the target box moving itself in Custom)');}
  }
  // what Hyperspace and the mods add (docs/HUD_LAYOUT.md "Mods"): the hull number in the drawn target box's top strip, the
  // version label at the frame's top right, every script piece and added element in its group's drawn place
  if(hs){const px=await pixels(),right=p.frame[0]-p.safe[2];
   if(p.enemyShip){const e=p.groups.enemy;assert.ok(px.hull&&px.hull[0]>=e[0]&&px.hull[2]<e[0]+e[2]&&px.hull[1]>=e[1]&&px.hull[3]<e[1]+60,what+': the hull number '+px.hull+' in the target box\'s top strip '+e);}
   assert.ok(px.label&&px.label[2]<right&&px.label[2]>=right-14&&px.label[1]<=4,what+': the version label '+px.label+' at the frame\'s top right ('+right+')');
   assert.equal(p.label,right,what+': the version label\'s right edge');}
  // a script's drawing goes with the group its middle lies in (its quads carry the images' clear margins)
  for(const pc of p.pieces??[])if(pc.group)assert.ok(middle(pc.rect,p.groups[pc.group]),what+': a script\'s piece '+pc.rect+' (stage '+pc.stage+') in its group '+pc.group+' '+p.groups[pc.group]);
  for(const m of p.members??[])assert.ok(m.grows===false?middle(m.rect,p.groups[m.group]):inside(m.rect,p.groups[m.group]),what+': the '+m.key+' element '+m.rect+' in its group '+m.group+' '+p.groups[m.group]);
  // Multiverse's speed buttons (core.lua, beside the FTL button): the real mouse on the drawn slow and normal buttons
  // presses them (its ON_TICK hit test of Hyperspace.Mouse.position), wherever the status bar stands
  if(fixture==='F3'){
   await lua('HLT_SW = Hyperspace.metaVariables.speedui_setting; Hyperspace.metaVariables.speedui_setting = 1; Hyperspace.FPS.speedLevel = 0');await flush();await flush();
   const q=await probe(),o=q.offsets.status,speed=(q.pieces??[]).find(c=>c.stage===17);
   if(mode!=='original')assert.ok(speed&&speed.group==='status',what+': Multiverse\'s speed buttons drawn with the status bar '+JSON.stringify(speed));
   const click=async(x,y)=>{await mouseTo(x,y);await page.mouse.down();await flush();await page.mouse.up();await flush();await flush();};
   await click(548+o[0],12+o[1]);
   assert.equal(Number((await lua('print(Hyperspace.FPS.speedLevel)')).trim()),-2,what+': the real mouse on Multiverse\'s drawn slow button ('+(548+o[0])+','+(12+o[1])+') presses it');
   await click(573+o[0],12+o[1]);
   assert.equal(Number((await lua('print(Hyperspace.FPS.speedLevel)')).trim()),0,what+': the real mouse on Multiverse\'s drawn normal button presses it');
   await mouseTo(2,2);await frameShot('hudlayout-'+fixture+'-'+mode+'-'+name+'-speed');
   await lua('Hyperspace.FPS.speedLevel = 0; Hyperspace.FPS.speedEnabled = false; Hyperspace.metaVariables.speedui_setting = HLT_SW or 0');
  }
  const n=await hits(p,what);
  const file='hudlayout-'+fixture+'-'+mode+'-'+name;await frameShot(file);await pageShot(file);
  report.cases.push({mode,size:name,box,frame:p.frame,groups:p.groups,player:p.player,enemyShip:p.enemyShip??null,hits:n});
  pass(what+': frame '+p.frame.join('x')+', '+n+' controls hovered where drawn');
 };

 for(const mode of ['original','wide']){await choose(mode);await closeLayout();
  assert.equal((await page.locator('#layout-summary').textContent()).trim(),'Layout: '+(mode==='original'?'Original':'Wide'),'the game bar names the layout');
  for(const size of sizes)await judge(mode,size);}

 // Custom: the arranger with the mouse, on the 21:9 window
 await shape(1680,720);
 await choose('custom');
 assert.equal(await page.locator('#layout-arrange').isVisible(),true,'Custom shows Arrange');
 await page.locator('#layout-arrange').click();await flush();await flush();await flush();
 let p=await probe();
 assert.equal(p.editor,true,'Arrange opens the arranger on the ship screen');
 await frameShot('hudlayout-'+fixture+'-arranger-21x9');
 // the arranger shows what this setup adds (Hyperspace's More Info, a script's drawing) inside its group
 if(hs)assert.ok((p.members??[]).some(m=>m.key==='more-info'&&m.group==='subsystems'),'the arranger has Hyperspace\'s More Info with the subsystems: '+JSON.stringify(p.members));
 const drag=async(group,dx,dy)=>{const r=(await probe()).groups[group],x=r[0]+(r[2]>>1),y=r[1]+(r[3]>>1);
  await mouseTo(x,y);await page.mouse.down();await flush();
  for(let i=1;i<=4;i++){const [px,py]=await toPage(x+dx*i/4,y+dy*i/4);await page.mouse.move(px,py);await flush();}
  await page.mouse.up();await flush();await flush();return (await probe()).groups[group];};
 const clickFrame=async(r)=>{await mouseTo(r[0]+(r[2]>>1),r[1]+(r[3]>>1));await page.mouse.down();await flush();await page.mouse.up();await flush();await flush();};
 // the status bar to the top middle: a drag near the middle snaps onto it
 const st0=p.groups.status,mid=p.frame[0]>>1;
 const st=await drag('status',mid-(st0[0]+(st0[2]>>1))+5,0);
 assert.equal(st[0]+(st[2]>>1),mid,'a drag 5 px past the middle snaps the status bar onto it ('+st+')');
 // the crew list down to the left middle
 const cr0=(await probe()).groups.crew;
 const cr=await drag('crew',0,((p.frame[1]-cr0[3])>>1)-cr0[1]+4);
 assert.equal(cr[1]+(cr[3]>>1),p.frame[1]>>1,'the crew list snaps to the middle line ('+cr+')');
 await frameShot('hudlayout-'+fixture+'-arranger-21x9-moved');
 // the status bar back, 6 px short of the left edge: it snaps onto the edge (a top-middle status bar meets the target
 // box on a 16:9 window, which the arranger marks; the arrangement kept here fits every shape)
 const stBack=await drag('status',-(st[0]-6),0);
 // it snaps to the nearest line within 12: the edge, or (a tie when the bar is as wide as half the frame) its right
 // edge onto the middle line, or another group's edge or middle
 {const pb=await probe(),lines=[0,pb.frame[0],pb.frame[0]>>1];for(const [g,r] of Object.entries(pb.groups))if(g!=='status')lines.push(r[0],r[0]+(r[2]>>1),r[0]+r[2]);
  const own=[stBack[0],stBack[0]+(stBack[2]>>1),stBack[0]+stBack[2]];
  assert.ok(own.some(v=>lines.includes(v))&&Math.abs(stBack[0]-6)<=12,'a drag 6 px short of the left edge snaps the status bar onto a line ('+stBack+', lines '+lines+')');}
 // Done keeps it
 await clickFrame((await probe()).arranger[2]);
 p=await probe();
 assert.equal(p.editor,false,'Done closes the arranger');
 assert.deepEqual(p.groups.crew.slice(0,2),cr.slice(0,2),'Done keeps the crew list\'s place');
 // kept per mod setup: this save's setup key (vanilla, or the mod list's hash), no other setup touched
 const kept=await page.evaluate(()=>JSON.parse(localStorage.getItem('ftl-hud-layout'))),setupKey=await page.evaluate(()=>window.ftlHudLayoutSetup());
 // (the Hyperspace fixtures run a save of this browser under the test's preloaded mod session: the save's own setup
 // key, 'vanilla'; a real modded save's is its mod list's hash, web/self-tests.mjs)
 assert.ok(typeof setupKey==='string'&&setupKey.length>0,'the running game has a setup key: '+setupKey);if(!hs)assert.equal(setupKey,'vanilla','a vanilla save is the vanilla setup');
 assert.equal(kept.mode,'custom','the browser keeps Custom');assert.match(kept.setups?.[setupKey]??'',/crew:0,0\.5,/,'the browser keeps the places of this setup, anchored: '+JSON.stringify(kept));
 assert.deepEqual(Object.keys(kept.setups).filter(k=>k!==setupKey&&kept.setups[k]),[],'no other setup gets them');assert.equal(kept.places,undefined,'nothing kept in the old single form');
 // Cancel drops a drag
 await openLayout();await page.locator('#layout-arrange').click();await flush();await flush();await flush();
 const before=(await probe()).groups.status;await drag('status',0,200);await key('Escape');
 assert.deepEqual((await probe()).groups.status,before,'Escape cancels the arranger\'s drag');
 assert.equal((await probe()).editor,false,'Escape closes the arranger');
 for(const size of sizes)await judge('custom',size);
 // the arrangement survives a reload of the page and a new launch; another setup's arrangement (put in the browser's
 // storage as a game of that setup would) neither replaces it nor is touched
 const other='0'.repeat(63)+'1',otherPlaces='crew:1,1,0,0;status:0.5,1,0,0';
 await page.evaluate(([k,v])=>{const s=JSON.parse(localStorage.getItem('ftl-hud-layout'));s.setups[k]=v;localStorage.setItem('ftl-hud-layout',JSON.stringify(s));},[other,otherPlaces]);
 await page.evaluate(()=>window.ftlEngine.save?.());await page.reload();await launchGame(page);
 await page.waitForFunction(()=>['MainMenuState','InGameState'].includes(JSON.parse(window.ftlEngine.debugSnapshot()).state),{},{timeout:180000});
 if((await snapshot()).state==='MainMenuState'){await page.evaluate(()=>window.ftlEngine.newRun('PLAYER_SHIP_HARD',1));await page.waitForFunction(()=>JSON.parse(window.ftlEngine.debugSnapshot()).state==='InGameState',{},{timeout:120000});await page.waitForTimeout(1500);await closeWindows();}
 await shape(1680,720);
 p=await probe();
 assert.equal(p.mode,'custom','after a reload the layout is still Custom');
 assert.equal(p.groups.crew[1]+(p.groups.crew[3]>>1),p.frame[1]>>1,'after a reload the crew list is still in the left middle');
 assert.ok(p.groups.crew[0]<p.frame[0]>>1,'another setup\'s arrangement (the crew list at the bottom right) is not used: '+p.groups.crew);
 assert.equal(JSON.parse(await page.evaluate(()=>localStorage.getItem('ftl-hud-layout'))).setups[other],otherPlaces,'another setup\'s arrangement is kept as it was');
 pass(fixture+': Custom arranged with the mouse (snap, Done, Cancel), kept by the browser and after a reload');
 // Reset (back to Wide's places) clears it
 await openLayout();await page.locator('#layout-reset').click();await flush();await flush();
 p=await probe();assert.deepEqual(p.shift.status,[0,0],'Reset puts the status bar back');
 {const k=JSON.parse(await page.evaluate(()=>localStorage.getItem('ftl-hud-layout')));assert.equal(k.setups[setupKey],'','Reset clears this setup\'s arrangement');assert.equal(k.setups[other],otherPlaces,'and leaves the other setup\'s');}
 await choose('original');await closeLayout();
 assert.deepEqual((await probe()).frame,[1280,720],'Original again: the 1280 x 720 frame');
 await writeFile(join(out,'hudlayout-'+fixture+'.json'),JSON.stringify(report,null,1));
 assert.deepEqual(errors,[],'browser errors');
 console.log('PASS hud layout '+fixture);
}catch(e){failed=true;console.log('FAILED',e.stack||e);console.log('errors',JSON.stringify(errors.slice(0,30),null,1));try{console.log('probe',(await page.evaluate(()=>window.hudLayoutProbe())).slice(0,3000));await page.screenshot({path:join(out,'hudlayout-'+fixture+'-failure.png')});}catch{}}
await browser.close();server.kill('SIGTERM');process.exit(failed?1:0);
