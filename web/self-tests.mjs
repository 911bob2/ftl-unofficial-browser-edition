import {createAudio,resumeAudio} from './audio.mjs';
import {createFramePacer} from './frame-pacer.mjs';
import {createBenchmark} from './benchmark.mjs';
import {zipSync,unzipSync,strToU8,strFromU8} from './vendor/fflate-0.8.3.mjs';
import {diagnosticArchive,diagnosticCheckpointFiles} from './diagnostic-export.mjs';
import {readStore,writeStore,placesFor,migrateStore} from './layout-setting.mjs';
// node:assert/strict's subset the shared checks use (self-tests-saves.mjs, self-tests-mods.mjs): deepEqual compares
// structure, not key order.
const same=(a,b)=>{if(Object.is(a,b))return true;if(typeof a!=='object'||typeof b!=='object'||!a||!b||Object.getPrototypeOf(a)!==Object.getPrototypeOf(b))return false;
 if(a instanceof Map||a instanceof Set)return same([...a],[...b]);if(ArrayBuffer.isView(a))return a.length===b.length&&a.every((v,i)=>v===b[i]);
 const ka=Object.keys(a),kb=Object.keys(b);return ka.length===kb.length&&ka.every(k=>Object.prototype.hasOwnProperty.call(b,k)&&same(a[k],b[k]));};
const show=v=>{try{return typeof v==='string'?JSON.stringify(v.length>300?v.slice(0,300)+'…':v):JSON.stringify(v)?.slice(0,300)??String(v);}catch{return String(v);}};
export const assert={
 equal(a,b,message='Values differ'){if(a!==b)throw Error(message+': '+show(a)+' != '+show(b));},
 notEqual(a,b,message='Values are equal'){if(a===b)throw Error(message+': '+show(a));},
 deepEqual(a,b,message='Structured values differ'){if(!same(a,b))throw Error(message+': '+show(a)+' != '+show(b));},
 ok(value,message='Assertion failed'){if(!value)throw Error(message);},
 match(text,pattern,message){if(!pattern.test(text))throw Error((message??'No match')+': '+show(text)+' !~ '+pattern);},
 throws(action,pattern){try{action();}catch(e){if(!pattern||pattern.test(e.message))return;throw e;}throw Error('Expected an exception');},
 async rejects(action,pattern){try{await action();}catch(e){if(pattern.test(e.message))return;throw e;}throw Error('Expected rejection');}
};

export async function audioClockChecks(){
  // A controllable Web Audio clock catches position discontinuities that are
  // difficult to hear reliably during browser testing.
  const context={currentTime:0,state:'running',resume:async()=>{},decodeAudioData:async()=>({duration:60,length:48000*60}),
    createGain:()=>({gain:{value:1,setValueAtTime(value){this.value=value;}},connect(){},disconnect(){}}),
    createBufferSource:()=>({playbackRate:{value:1},connect(){},disconnect(){},start(){},stop(){}})};
  const audio=createAudio({audio:[{name:'test.ogg'}]},async()=>new ArrayBuffer(1),context);
  const source=audio.call('source'),buffer=audio.buffer('test.ogg');
  await audio.buffers.get(buffer).promise;
  audio.call('sourcei',source,0x1009,buffer);audio.call('play',source);
  await new Promise(resolve=>setTimeout(resolve,0));
  context.currentTime=10;
  assert.equal(audio.call('getSource',source,0x1024),10);
  audio.call('sourcef',source,0x1003,2);
  assert.equal(audio.call('getSource',source,0x1024),10,'Changing pitch must preserve the current position');
  context.currentTime=12;
  assert.equal(audio.call('getSource',source,0x1024),14);
  audio.call('pause',source);context.currentTime=20;
  assert.equal(audio.call('getSource',source,0x1024),14,'Paused time must not advance playback');
  audio.call('play',source);await new Promise(resolve=>setTimeout(resolve,0));context.currentTime=21;
  assert.equal(audio.call('getSource',source,0x1024),16);
  audio.call('sourcef',source,0x1024,30);await new Promise(resolve=>setTimeout(resolve,0));
  assert.equal(audio.call('getSource',source,0x1024),30);
  audio.call('stop',source);await new Promise(resolve=>setTimeout(resolve,0));
  assert.equal(audio.call('getSource',source,0x1010),0x1014);
  assert.equal(audio.sources.get(source).node,null);
  audio.call('deleteSource',source);assert.equal(audio.sources.has(source),false);
  // A file the game files lack (a mod's sound or track) neither throws nor ends: the source stays AL_INITIAL, so the
  // engine's playlist does not take a missing track for one that finished (SoundControl leaves it silent).
  const quiet=console.error;console.error=()=>{};
  try {
    const missing=audio.call('source'),missingBuffer=audio.buffer('audio/waves/none.ogg');
    audio.call('sourcei',missing,0x1009,missingBuffer);audio.call('play',missing);
    await new Promise(resolve=>setTimeout(resolve,0));await new Promise(resolve=>setTimeout(resolve,0));
    assert.equal(audio.call('getSource',missing,0x1010),0x1011,'A missing sound must not play or end');
    audio.music(missing,'audio/music/none.ogg');
    await new Promise(resolve=>setTimeout(resolve,0));await new Promise(resolve=>setTimeout(resolve,0));
    assert.equal(audio.call('getSource',missing,0x1010),0x1011,'A missing track must not play or end');
    audio.call('deleteSource',missing);
    // A sound that is there but failed to load once (a request that failed, report 106) is asked for again when it is
    // next played, once its wait is over: it must not stay silent until the page is reloaded. A missing file is never
    // asked for.
    const tick=async()=>{for(let i=0;i<4;i++)await new Promise(resolve=>setTimeout(resolve,0));};
    let requests=0;
    const flaky=createAudio({audio:[{name:'flaky.ogg'}]},async()=>{if(requests++===0)throw Error('The request failed');return new ArrayBuffer(1);},context);
    const flakySource=flaky.call('source'),flakyBuffer=flaky.buffer('flaky.ogg');
    flaky.call('sourcei',flakySource,0x1009,flakyBuffer);flaky.call('play',flakySource);await tick();
    assert.equal(flaky.call('getSource',flakySource,0x1010),0x1011,'A sound that failed to load must not play or end');
    flaky.call('play',flakySource);await tick();
    assert.equal(requests,1,'A failed sound must not be asked for again before its wait is over');
    flaky.buffers.get(flakyBuffer).retryAt=0;
    flaky.call('play',flakySource);await tick();
    assert.equal(requests,2,'A failed sound must be asked for again when it is next played');
    assert.equal(flaky.call('getSource',flakySource,0x1010),0x1012,'A sound whose second load worked must play');
    assert.equal(flaky.buffer('flaky.ogg'),flakyBuffer,'The sound keeps its id');
    flaky.call('play',flakySource);await tick();assert.equal(requests,2,'A loaded sound is not asked for again');
    flaky.buffer('none.ogg');flaky.call('sourcei',flakySource,0x1009,flaky.buffer('none.ogg'));flaky.call('play',flakySource);await tick();
    flaky.call('play',flakySource);await tick();assert.equal(requests,2,'A missing file is never asked for');
    // An effect that waits for an audio context that does not resume gives its voice back after two seconds; a loop and
    // the music wait on. Its late start is cancelled.
    let clock=0,started=0;
    const stuck=createAudio({audio:[{name:'hit.ogg'},{name:'audio/music/a.ogg'}]},async()=>new ArrayBuffer(1),{...context,state:'suspended',resume:()=>new Promise(()=>{}),
      createBufferSource(){started++;return {playbackRate:{value:1},connect(){},disconnect(){},start(){},stop(){}};}},()=>clock);
    const hit=stuck.buffer('hit.ogg'),effect=stuck.call('source'),loop=stuck.call('source'),music=stuck.call('source');
    stuck.call('sourcei',effect,0x1009,hit);stuck.call('play',effect);
    stuck.call('sourcei',loop,0x1009,hit);stuck.call('sourcei',loop,0x1007,1);stuck.call('play',loop);
    stuck.music(music,'audio/music/a.ogg');await tick();
    clock=2000;assert.equal(stuck.call('getSource',effect,0x1010),0x1012,'An effect waits up to two seconds');
    clock=2001;assert.equal(stuck.call('getSource',effect,0x1010),0x1014,'An effect that waited over two seconds gives its voice back');
    clock=60000;assert.equal(stuck.call('getSource',loop,0x1010),0x1012,'A loop waits');
    assert.equal(stuck.call('getSource',music,0x1010),0x1012,'Music waits');assert.equal(started,0);
    stuck.call('play',effect);clock=61000;assert.equal(stuck.call('getSource',effect,0x1010),0x1012,'The next play of it waits anew');
  } finally {console.error=quiet;}
  // Firefox rejects a pending resume when a test/game closes its AudioContext.
  // Deleting the waiting source must consume that rejection and never start it.
  let rejectResume;
  const waiting=createAudio({audio:[{name:'test.ogg'}]},async()=>new ArrayBuffer(1),{
    ...context,state:'suspended',resume:()=>new Promise((resolve,reject)=>{rejectResume=reject;}),
    createBufferSource(){throw Error('Cancelled audio started playing');}
  });
  const waitingSource=waiting.call('source'),waitingBuffer=waiting.buffer('test.ogg');
  await waiting.buffers.get(waitingBuffer).promise;
  waiting.call('sourcei',waitingSource,0x1009,waitingBuffer);waiting.call('play',waitingSource);
  await new Promise(resolve=>setTimeout(resolve,0));assert.ok(rejectResume);
  waiting.call('deleteSource',waitingSource);rejectResume(Error('Closed before resume completed'));
  await new Promise(resolve=>setTimeout(resolve,0));assert.equal(waiting.sources.size,0);
  // Launch/pointer/keyboard resumes have no source epoch. Their pending promise
  // must also be consumed on close; a live failure is reported and can retry.
  const gestureContext={state:'suspended',resume:()=>new Promise((resolve,reject)=>{rejectResume=reject;})};
  const failures=[],gesture=resumeAudio(gestureContext,error=>failures.push(error.message));
  gestureContext.state='closed';rejectResume(Error('Closed before resume completed'));
  assert.equal(await gesture,false);assert.deepEqual(failures,[]);
  gestureContext.state='suspended';gestureContext.resume=async()=>{throw Error('Device unavailable');};
  assert.equal(await resumeAudio(gestureContext,error=>failures.push(error.message)),false);
  assert.deepEqual(failures,['Device unavailable']);
  gestureContext.resume=async()=>{gestureContext.state='running';};
  assert.equal(await resumeAudio(gestureContext,error=>failures.push(error.message)),true);
  return 'PASS audio clock, pitch changes, pause/resume, seek, stop, missing files, a failed load tried again, a waiting effect given up, pending source/gesture resume cancellation, retry and cleanup';
}

export async function framePacingChecks(){
  // Use synthetic refresh rates: CI's display cannot establish high-refresh pacing.
  for (const refresh of [60, 75, 120, 144, 165, 240, 360, 500]) {
    for (const cap of [0, 30, 60, 90, 120, 144, 165, 240, 360, 500]) {
      const pacer = createFramePacer();
      let frames = 0;
      for (let tick = 0; tick < refresh * 10; tick++)
        if (pacer.shouldRender(tick * 1000 / refresh, cap)) frames++;
      assert.ok(Math.abs(frames - (cap === 0 ? refresh : Math.min(cap, refresh)) * 10) <= 1,
        `${refresh} Hz / ${cap || 'Unlimited'}: ${frames} drawings`);
    }
  }
  const pacer = createFramePacer();
  assert.equal(pacer.shouldRender(0, 30), true);
  assert.equal(pacer.shouldRender(10, 30), false);
  assert.equal(pacer.shouldRender(10, 0), true, 'Unlimited applies immediately');
  assert.equal(pacer.shouldRender(11, 0), true);
  assert.equal(pacer.shouldRender(12, 60), true, 'Changed cap applies immediately');
  assert.equal(pacer.shouldRender(13, 60), false);
  assert.equal(pacer.shouldRender(10000, 60), true, 'A stall does not build a drawing backlog');
  assert.equal(pacer.shouldRender(10001, 60), false);
  pacer.reset();
  assert.equal(pacer.shouldRender(10001, 60), true, 'Visibility restoration resets pacing');
  // Sampling must distinguish a drawing cap from the clock supplied by Firefox.
  for(const refresh of [60,500])for(const cap of [30,0]){
    const sample=createBenchmark(),pacing=createFramePacer(),result=sample.start(1000,1000),base=performance.now();let lastDraw=base;
    for(let tick=1;tick<=refresh*3;tick++){
      const now=base+tick*1000/refresh;sample.callback(now,1000/refresh);
      if(pacing.shouldRender(now,cap)){sample.record(now,now-lastDraw,.2,.5);lastDraw=now;}
    }
    const measured=await result;
    assert.ok(Math.abs(measured.browserFps-refresh)<.01,'Browser rate must include skipped drawings');
    assert.ok(Math.abs(measured.fps-(cap||refresh))<1,'Drawing rate uses actual drawing intervals');
    assert.ok(Math.abs(measured.browserCallbacks-refresh)<=2,'Warmup callbacks are excluded');
    if(cap===0)assert.equal(measured.frames,measured.browserCallbacks,'Unlimited draws once per callback');
    else assert.ok(measured.browserCallbacks>measured.frames,'Finite cap keeps independent callback counts');
  }
  const cancelled=createBenchmark(),waiting=cancelled.start();cancelled.cancel('Stopped');
  await assert.rejects(()=>waiting,/Stopped/);
  return 'PASS frame pacing: caps and Unlimited at eight refresh rates through 500 Hz, changes, stalls, reset and independent benchmark callback/drawing rates with warmup/cancellation';
}

export async function diagnosticExportChecks(){
  const source={
    'metadata.json':strToU8('{"session":"fixture"}'),
    'summary.txt':strToU8('Server history'),
    'records.jsonl':strToU8('record\n'.repeat(20000)),
  };
  const server=new Blob([zipSync(source)]),extra={'browser/pending.jsonl':'{"sequence":4}\n','browser/summary.txt':'Pending history – ž'};
  const merged=unzipSync(new Uint8Array(await (await diagnosticArchive(server,extra)).arrayBuffer()));
  for(const [name,data] of Object.entries(source))assert.deepEqual(merged[name],data);
  for(const [name,text] of Object.entries(extra))assert.equal(strFromU8(merged[name]),text);
  assert.deepEqual(Object.keys(merged).sort(),[...Object.keys(source),...Object.keys(extra)].sort());
  const offline=unzipSync(new Uint8Array(await (await diagnosticArchive(null,extra)).arrayBuffer()));
  assert.equal(strFromU8(offline['browser/pending.jsonl']),extra['browser/pending.jsonl']);
  await assert.rejects(()=>diagnosticArchive(new Blob(['invalid ZIP']),extra),/Missing diagnostic ZIP/);
  const id='3baccc96-dbbe-4ef1-b889-8da343fd875d',record=(part,data,parts=2)=>({eventName:'checkpoint.part',payload:{id,name:'run',part,parts,data}});
  const checkpoints=diagnosticCheckpointFiles([record(1,'</save>'),record(0,'<save>'),record(0,'<save>')]);
  assert.equal(checkpoints['browser/checkpoints/'+id.replaceAll('-','')+'/run.xml'],'<save></save>');
  assert.deepEqual(diagnosticCheckpointFiles([record(0,'<incomplete>')]),{});
  assert.deepEqual(diagnosticCheckpointFiles([record(-1,'bad'),record(0,'bad',513),{eventName:'checkpoint.part',payload:{id:'../invalid',name:'profile',part:0,parts:1,data:'bad'}}]),{});
  return 'PASS ZIP supplement preserves compressed server entries, offline archive, Unicode, invalid archives and complete/incomplete checkpoint assembly';
}

// Settings > Layout's Custom arrangement per mod setup (web/layout-setting.mjs, docs/HUD_LAYOUT.md "Per setup"): each
// setup keeps its own, a new setup starts from Wide, Reset clears only its setup, and the one arrangement kept
// before goes to every setup of this browser's saves once.
export async function hudLayoutStoreChecks(){
  const memory=()=>{const m=new Map();return {getItem:k=>m.has(k)?m.get(k):null,setItem:(k,v)=>m.set(k,String(v)),raw:m};};
  const mv='c0ffee'+'0'.repeat(58),out=[];
  let st=memory();
  let s=readStore(st);assert.deepEqual([s.mode,s.setups,s.legacy],['original',{},null],'nothing stored: Original, no arrangement');
  s.mode='custom';s.setups={vanilla:'crew:0,0.5,0,0',[mv]:'status:0.5,0,0,0'};writeStore(s,st);
  s=readStore(st);assert.equal(placesFor(s,'vanilla'),'crew:0,0.5,0,0','vanilla keeps its arrangement');assert.equal(placesFor(s,mv),'status:0.5,0,0,0','Multiverse keeps its own');
  assert.equal(placesFor(s,'hs-only'),'','a new setup starts from Wide');
  s.setups={...s.setups,[mv]:''};writeStore(s,st);s=readStore(st);
  assert.equal(placesFor(s,mv),'','Reset clears that setup');assert.equal(placesFor(s,'vanilla'),'crew:0,0.5,0,0','and leaves the others');
  out.push('per setup: kept apart, a new one from Wide');
  // the old single arrangement
  st=memory();st.setItem('ftl-hud-layout',JSON.stringify({mode:'custom',places:'crew:0,1,0,-4'}));
  s=readStore(st);assert.equal(s.legacy,'crew:0,1,0,-4','the old arrangement is read');assert.equal(s.mode,'custom','the old mode is kept');
  s.setups={[mv]:'status:0.5,0,0,0'};
  const m=migrateStore(s,['vanilla',mv,'vanilla',null,'hs']);writeStore(m,st);s=readStore(st);
  assert.deepEqual(s.movedTo,['vanilla','hs'],'it went to the setups without their own');
  assert.equal(placesFor(s,'vanilla'),'crew:0,1,0,-4','vanilla has it');assert.equal(placesFor(s,mv),'status:0.5,0,0,0','Multiverse keeps its own');
  assert.equal(s.legacy,null,'the old key is gone');assert.equal(JSON.parse(st.getItem('ftl-hud-layout')).places,undefined,'nothing of the old form stays');
  assert.equal(migrateStore(s,['later']),s,'once: a later setup starts from Wide');assert.equal(placesFor(s,'later'),'','a later setup has none');
  out.push('the old arrangement moved to vanilla and hs');
  // broken storage
  st=memory();st.setItem('ftl-hud-layout','{nope');s=readStore(st);assert.deepEqual([s.mode,s.setups],['original',{}],'unreadable: the defaults');
  // the page's unit runner takes a string as a pass only when it starts with PASS (web/diagnostics.mjs record)
  return 'PASS HUD layout '+out.join('; ');
}
