// The game bar's Layout (docs/HUD_LAYOUT.md): Original (the game's 16:9 picture, as it always was), Wide (the whole
// window, the controls at its edges and corners, the ships apart) or Custom (the whole window, the controls where the
// player put them with Arrange). A setting of this browser (localStorage), like Pinch to zoom; a change reaches the
// running game at once. The engine keeps the layout (HudLayout); Arrange opens its arranger on the ship screen.
// Custom's arrangement is kept per mod setup (the saves' setup key: 'vanilla' or the mod list's hash), as Hyperspace and
// each mod add their own controls: every save of a setup shares it, a setup without one stands where Wide puts them.
// Stored as {mode, setups:{<setup key>: places}}. The one arrangement kept before ({mode, places}, its setup not
// recorded) goes to every setup this browser has saves for when the next game starts (movedTo); later setups start
// from Wide.
const KEY='ftl-hud-layout';
const MODES=['original','wide','custom'];
const clip=v=>String(v).slice(0,2000);

/** The stored setting: {mode, setups, legacy (the old single arrangement, or null), movedTo}. */
export function readStore(storage=globalThis.localStorage){
  try{const s=JSON.parse(storage.getItem(KEY)??'{}')??{};
    const setups={};if(s.setups&&typeof s.setups==='object')for(const [k,v] of Object.entries(s.setups))if(typeof v==='string'&&k.length<=128)setups[k]=clip(v);
    return {mode:MODES.includes(s.mode)?s.mode:'original',setups,legacy:typeof s.places==='string'?clip(s.places):null,movedTo:Array.isArray(s.movedTo)?s.movedTo.filter(k=>typeof k==='string'):null};}
  catch{return {mode:'original',setups:{},legacy:null,movedTo:null};}
}
export function writeStore(store,storage=globalThis.localStorage){
  const out={mode:store.mode,setups:store.setups};if(store.legacy!=null)out.places=store.legacy;if(store.movedTo)out.movedTo=store.movedTo;
  try{storage.setItem(KEY,JSON.stringify(out));}catch{}
}
/** [setup]'s arrangement ('' = where Wide puts the controls). */
export const placesFor=(store,setup)=>setup!=null&&Object.prototype.hasOwnProperty.call(store.setups,setup)?store.setups[setup]:'';
/** The old single arrangement to each of [known] without its own; none left after. */
export function migrateStore(store,known){
  if(store.legacy==null)return store;
  const to=store.legacy?[...new Set(known)].filter(k=>typeof k==='string'&&!Object.prototype.hasOwnProperty.call(store.setups,k)):[];
  const setups={...store.setups};for(const k of to)setups[k]=store.legacy;
  return {...store,setups,legacy:null,movedTo:to};
}

let setup=null;
/** The running game's setup, its arrangement as Custom's places. */
export function readLayout(){const s=readStore();return {mode:s.mode,places:placesFor(s,setup)};}

export function initLayoutSetting({$,getEngine}){
  const panel=$('layout-options'),summary=$('layout-summary'),arrange=$('layout-arrange'),reset=$('layout-reset'),note=$('layout-note');
  const container=$('game-container'),bar=container.querySelector('.gamebar');
  const radios=[...panel.querySelectorAll('input[name="hud-layout"]')];
  const names={original:'Original',wide:'Wide',custom:'Custom'};
  function inFlight(){try{return !!getEngine()?.inFlight?.();}catch{return false;}}
  function render(){
    const s=readLayout();
    for(const r of radios)r.checked=r.value===s.mode;
    summary.textContent='Layout: '+names[s.mode];
    container.classList.toggle('layout-free',s.mode!=='original');
    const custom=s.mode==='custom';
    arrange.hidden=!custom;reset.hidden=!custom||!s.places;
    arrange.disabled=!getEngine();
    note.textContent=custom?'Each mod setup has its own arrangement.':'';
  }
  function apply(){
    const s=readLayout(),engine=getEngine();
    container.classList.toggle('layout-free',s.mode!=='original');
    fitHeight();
    engine?.hudLayout?.(s.mode,s.places);
  }
  // a change of the mode, or of the running setup's places
  function change(edit){const s=readStore();if('mode' in edit)s.mode=edit.mode;if('places' in edit&&setup!=null)s.setups={...s.setups,[setup]:clip(edit.places)};writeStore(s);render();apply();}
  for(const r of radios)r.addEventListener('change',()=>{if(r.checked)change({mode:r.value});});
  arrange.addEventListener('click',()=>{
    const engine=getEngine();if(!engine)return;
    if(readLayout().mode!=='custom')change({mode:'custom'});
    engine.hudArrange?.();panel.open=false;$('game').focus({preventScroll:true});
    if(!inFlight())note.textContent='The arranger opens on the ship screen.';
  });
  reset.addEventListener('click',()=>change({places:''}));
  // The engine's arranger finished with Done: keep its places.
  window.ftlHudLayoutSaved=text=>{const s=readStore();s.mode='custom';if(setup!=null)s.setups={...s.setups,[setup]:clip(text)};writeStore(s);render();};
  window.ftlHudLayoutSetup=()=>setup;
  // Wide and Custom: the canvas fills what the window shows below the game bar, down to the page's bottom padding, so the
  // game needs no scrolling (fullscreen: the whole screen, as before).
  function fitHeight(){
    const barH=container.classList.contains('header-hidden')?0:bar.offsetHeight;
    container.style.setProperty('--gamebar-h',barH+'px');
    const main=container.closest('.site-main'),pad=main?parseFloat(getComputedStyle(main).paddingBottom)||0:0;
    const top=container.getBoundingClientRect().top+window.scrollY;
    container.style.setProperty('--game-h',Math.max(240,Math.floor(window.innerHeight-top-barH-pad))+'px');
  }
  new ResizeObserver(fitHeight).observe(bar);
  window.addEventListener('resize',fitHeight);
  new MutationObserver(fitHeight).observe(container,{attributes:true,attributeFilter:['class']});
  panel.addEventListener('toggle',render);
  render();fitHeight();
  /** A game of [key]'s setup starts ([known]: the setups of this browser's saves, for the old arrangement). */
  function useSetup(key,known=[]){setup=key;const s=readStore();if(s.legacy!=null)writeStore(migrateStore(s,[...known,key]));render();}
  return {render,apply,useSetup};
}
