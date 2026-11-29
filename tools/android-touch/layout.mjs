// Settings > Screen > Layout on a running emulator (docs/HUD_LAYOUT.md, docs/TESTS.md#screen-layout): the screen shaped
// with `wm size` as a 16:9 phone, the Galaxy S23 Ultra (3088 x 1440), a 20:9 phone, a 2.5:1 phone and a 4:3 tablet, each
// in Original, Wide and Custom (the setting written to the app's "screen" preferences, the app started from its launcher).
//   node tools/android-touch/layout.mjs --serial emulator-5572 --out <dir> [--only <size>] [--modes original,wide,custom]
// Needs the debug build with ftl.dat imported. For each: a new run (debug console `newrun`), a fixed enemy (`layoutenemy`),
// paused; the canvas has the screen's shape in Wide and Custom (Original: 16:9 or 4:3 with borders); every group is on the
// canvas; Wide and Custom add no overlap the tablet's Original does not have and cover no more of the player's rooms; the
// ships are apart; real taps (adb input) on the drawn places open a system box, the jump button's map and select a crew
// member. Then the arranger: Custom with "Arrange in the next game" set, a drag of the crew list (adb swipe) 6 px past the
// middle line that snaps onto a line (the middle or a nearer group edge), Done, and the places kept in the preferences for
// the save's mod setup (after the one arrangement kept before setups were kept apart moved to it).
// Frames <out>/layout-<size>-<mode>.png.
import { Device, PKG, sleep } from './device.mjs';

const arg = (name, dflt) => {
    const i = process.argv.indexOf(`--${name}`);
    return i >= 0 ? process.argv[i + 1] : dflt;
};
const adbPath = process.env.ANDROID_HOME
    ? `${process.env.ANDROID_HOME}/platform-tools/adb`
    : `${process.env.LOCALAPPDATA}/Android/Sdk/platform-tools/adb.exe`;
const d = new Device({ serial: arg('serial', 'emulator-5554'), grpcPort: Number(arg('grpc', '8554')), adbPath, outDir: arg('out', '.build/android-layout') });
// portrait sizes for `wm size` (the panel's natural orientation); the game runs in landscape
// the tablet first: its Original is the base the others are compared to
const SIZES = [['4x3', 1536, 2048], ['16x9', 1080, 1920], ['s23u-19x9', 1440, 3088], ['20x9', 1080, 2400], ['2.5x1', 1080, 2700]]
    .filter(([n]) => !arg('only') || arg('only').split(',').includes(n));
const MODES = (arg('modes', 'original,wide,custom')).split(',');
// Custom: the status bar in the top middle, the rest where Wide has them (a crew list in the left middle covers part of
// a ship on a 4:3 tablet, which the arranger marks; the arrangement here fits every shape; the arranger below moves the crew)
const CUSTOM = 'status:0.5,0,0,0';

let failed = 0;
function check(ok, what, detail = '') {
    if (!ok) failed++;
    console.log(`  ${ok ? 'PASS' : 'FAIL'} ${what}${ok || !detail ? '' : ` :: ${detail}`}`);
    return ok;
}
const j = JSON.stringify;
const overlap = (a, b) => {
    const w = Math.min(a[0] + a[2], b[0] + b[2]) - Math.max(a[0], b[0]);
    const h = Math.min(a[1] + a[3], b[1] + b[3]) - Math.max(a[1], b[1]);
    return w > 0 && h > 0 ? w * h : 0;
};

async function until(what, f, ms = 20000) {
    const end = Date.now() + ms;
    for (;;) {
        const s = await d.state().catch(() => null);
        if (s && f(s)) return s;
        if (Date.now() > end) throw new Error(`timed out waiting for ${what}`);
        await sleep(400);
    }
}

// Custom's places are kept per mod setup (SetupPlaces: `places@<setup key>`; the emulator's save is vanilla); `legacy`
// writes the one arrangement kept before the setups were kept apart (`places`) instead
function prefs(layout, places, arrange, legacy = false) {
    const xml = `<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <string name="layout">${layout}</string>\n` +
        `    <string name="${legacy ? 'places' : 'places@vanilla'}">${places}</string>\n    <boolean name="arrange" value="${arrange}" />\n    <boolean name="sharp" value="true" />\n</map>\n`;
    d.shell(`run-as ${PKG} mkdir -p shared_prefs`);
    d.shell(`echo ${Buffer.from(xml).toString('base64')} | base64 -d | run-as ${PKG} sh -c 'cat > shared_prefs/screen.xml'`);
}

const focused = () => /mCurrentFocus=.*GameActivity/.test(d.shell('dumpsys window | grep mCurrentFocus'));
async function openGame() {
    d.shell(`am force-stop ${PKG}`);
    await sleep(800);
    d.shell(`monkey -p ${PKG} -c android.intent.category.LAUNCHER 1`);
    await sleep(5000);
    for (let i = 0; i < 14 && !focused(); i++) {
        d.shell('uiautomator dump /sdcard/u.xml');
        const xml = d.shell('cat /sdcard/u.xml');
        const at = (text) => {
            const m = new RegExp(String.raw`text="${text}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"`).exec(xml);
            return m ? [(Number(m[1]) + Number(m[3])) >> 1, (Number(m[2]) + Number(m[4])) >> 1] : null;
        };
        const target = at('Play') ?? at('Start') ?? at('Create') ?? at('New save');
        if (target) d.adb('shell', 'input', 'tap', String(target[0]), String(target[1]));
        await sleep(3500);
    }
    if (!focused()) throw new Error('could not open the game from the launcher');
    await sleep(6000);
}

async function newRun() {
    d.console('newrun');
    await sleep(3000);
    let s = await until('a run in flight', (x) => x.flight, 60000);
    for (let i = 0; i < 10 && s.window; i++) {
        d.shell('input keyevent KEYCODE_1');
        await sleep(900);
        s = await d.state();
    }
    if (s.window) throw new Error(`a window stays open: ${s.window}`);
    d.console('layoutenemy');
    await sleep(1500);
    s = await d.state();
    if (!s.paused) { d.shell('input keyevent KEYCODE_SPACE'); await sleep(700); }
    return d.state();
}

/** The landscape screen (logical pixels) and the view's place: the picture fills it evenly, centred. */
function screen() {
    const out = d.shell('wm size');
    const m = /Override size: (\d+)x(\d+)/.exec(out) ?? /Physical size: (\d+)x(\d+)/.exec(out);
    const a = Number(m[1]), b = Number(m[2]);
    return { w: Math.max(a, b), h: Math.min(a, b) };
}
function toScreen(scr, s, cx, cy) {
    const k = Math.min(scr.w / s.canvasW, scr.h / s.canvasH);
    return [Math.round((scr.w - s.canvasW * k) / 2 + cx * k), Math.round((scr.h - s.canvasH * k) / 2 + cy * k)];
}
async function tap(scr, s, cx, cy) {
    const [x, y] = toScreen(scr, s, cx, cy);
    d.adb('shell', 'input', 'tap', String(x), String(y));
    await sleep(900);
    return d.state();
}

let base = null;
const report = [];
try {
    for (const [name, pw, ph] of SIZES) {
        d.shell(`wm size ${pw}x${ph}`);
        await sleep(1500);
        const scr = screen();
        console.log(`screen ${name}: ${scr.w}x${scr.h}`);
        for (const mode of MODES) {
            prefs(mode, mode === 'custom' ? CUSTOM : '', false);
            await openGame();
            let s = await newRun();
            const L = s.layout;
            const what = `${name} ${mode}`;
            const shape = scr.w / scr.h;
            if (mode === 'original') {
                check(s.canvasW === 1365 || s.canvasW === 1024, `${what}: Original keeps the 16:9 or 4:3 canvas`, s.canvasW);
                for (const [g, sh] of Object.entries(L.shift)) check(sh[0] === 0 && sh[1] === 0, `${what}: Original moves no ${g}`, j(sh));
            } else {
                const want = Math.round(768 * Math.min(2.5, Math.max(4 / 3, shape)));
                check(Math.abs(s.canvasW - want) <= 1, `${what}: the canvas has the screen's shape (${want}x768)`, `${s.canvasW}x${s.canvasH}`);
                for (const [g, r] of Object.entries(L.groups)) check(r[0] >= 0 && r[1] >= 0 && r[0] + r[2] <= L.frame[0] && r[1] + r[3] <= L.frame[1], `${what}: ${g} on the canvas`, j(r));
                if (base) {
                    const ids = Object.keys(L.groups);
                    for (let i = 0; i < ids.length; i++) for (let k = i + 1; k < ids.length; k++) {
                        const key = ids[i] + '/' + ids[k], a = overlap(L.groups[ids[i]], L.groups[ids[k]]), was = base.overlaps[key] ?? 0;
                        check(a <= was, `${what}: ${key} overlap ${a} (tablet Original ${was})`);
                    }
                    for (const [g, r] of Object.entries(L.groups)) if (g !== 'enemy' && L.player)
                        check(overlap(r, L.player) <= (base.cover[g] ?? 0), `${what}: ${g} covers no more of the player's rooms`, `${overlap(r, L.player)} > ${base.cover[g] ?? 0}`);
                }
                if (L.enemyShip && L.player) check(overlap(L.enemyShip, L.player) === 0, `${what}: the ships apart`, j([L.player, L.enemyShip]));
            }
            if (name === '4x3' && mode === 'original') {
                const ids = Object.keys(L.groups);
                base = { overlaps: {}, cover: {} };
                for (let i = 0; i < ids.length; i++) for (let k = i + 1; k < ids.length; k++) { const a = overlap(L.groups[ids[i]], L.groups[ids[k]]); if (a) base.overlaps[ids[i] + '/' + ids[k]] = a; }
                for (const [g, r] of Object.entries(L.groups)) base.cover[g] = L.player ? overlap(r, L.player) : 0;
            }
            d.frame(`layout-${name}-${mode}`);
            // real taps on the drawn places
            const sys = L.systems[0];
            if (check(!!sys, `${what}: a system box`)) {
                s = await tap(scr, s, sys.at[0], sys.at[1]);
                check(s.layout.open === sys.id, `${what}: a tap on ${sys.id}'s drawn box opens it`, `open ${s.layout.open}`);
                s = await tap(scr, s, sys.at[0], sys.at[1]);
                if (s.layout.open) s = await tap(scr, s, sys.at[0], sys.at[1]);
            }
            const crew = L.crew[0];
            if (check(!!crew, `${what}: a crew box`)) {
                s = await tap(scr, s, crew.at[0], crew.at[1]);
                check(s.crewSel > 0, `${what}: a tap on the drawn first crew box selects`, `selected ${s.crewSel}`);
            }
            const jump = L.buttons['status:jump'];
            s = await tap(scr, s, jump[0] + (jump[2] >> 1), jump[1] + (jump[3] >> 1));
            check(!!s.window, `${what}: a tap on the drawn jump button opens the map`, `window ${s.window}`);
            report.push({ size: name, mode, screen: scr, canvas: [s.canvasW, s.canvasH], groups: L.groups, player: L.player, enemyShip: L.enemyShip });
        }
    }
    // the arranger on the S23 Ultra's shape
    d.shell('wm size 1440x3088');
    await sleep(1500);
    const scr = screen();
    // the one arrangement kept before the setups were kept apart: the game's start gives it to the setups of the device's
    // saves (vanilla here) and drops the old key
    prefs('custom', CUSTOM, true, true);
    await openGame();
    {
        const moved = d.shell(`run-as ${PKG} cat shared_prefs/screen.xml`);
        check(/name="places@vanilla">status:0\.5,0,0,0</.test(moved) && !/name="places">/.test(moved) && /name="placesMovedTo">[^<]*vanilla/.test(moved),
            'the old arrangement went to the vanilla setup, the old key dropped', moved.replace(/\s+/g, ' ').slice(0, 400));
    }
    let s = await newRun();
    s = await until('the arranger', (x) => x.layout?.editor, 20000).catch(() => s);
    if (check(s.layout.editor, 'Arrange in the next game: the arranger opens on the ship screen')) {
        d.frame('layout-arranger-s23u');
        const c = s.layout.groups.crew, gx = c[0] + (c[2] >> 1), gy = c[1] + (c[3] >> 1), ty = (768 >> 1) + 6;
        const [x0, y0] = toScreen(scr, s, gx, gy), [x1, y1] = toScreen(scr, s, gx + 150, ty);
        d.adb('shell', 'input', 'swipe', String(x0), String(y0), String(x1), String(y1), '900');
        await sleep(1200);
        s = await d.state();
        const m = s.layout.groups.crew;
        // it snaps to the nearest line within 12: the middle line, or another group's edge or middle (the systems bar's top)
        const lines = [384];
        for (const [g, r] of Object.entries(s.layout.groups)) if (g !== 'crew') lines.push(r[1], r[1] + (r[3] >> 1), r[1] + r[3]);
        const own = [m[1], m[1] + (m[3] >> 1), m[1] + m[3]];
        check(own.some((v) => lines.includes(v)) && Math.abs(own[1] - ty) <= 12, 'a drag 6 below the middle line snaps the crew list onto a line', `${j(m)} lines ${j(lines)}`);
        d.frame('layout-arranger-s23u-moved');
        const done = s.layout.arranger[2];
        s = await tap(scr, s, done[0] + (done[2] >> 1), done[1] + (done[3] >> 1));
        check(!s.layout.editor, 'Done closes the arranger');
        await sleep(800);
        const kept = d.shell(`run-as ${PKG} cat shared_prefs/screen.xml`);
        check(/name="places@vanilla">[^<]*crew:0,0\.5,/.test(kept) && !/name="places">/.test(kept), 'the places are kept in the preferences for the vanilla setup, anchored', kept.replace(/\s+/g, ' ').slice(0, 300));
        check(!/name="arrange" value="true"/.test(kept), 'the arrange request is used up', kept.replace(/\s+/g, ' ').slice(0, 300));
        d.frame('layout-arranger-s23u-done');
    }
} finally {
    d.shell('wm size reset');
    d.shell(`am force-stop ${PKG}`);
    prefs('original', '', false);
    d.close();
    const { writeFileSync } = await import('node:fs');
    writeFileSync(`${d.outDir}/layout.json`, JSON.stringify(report, null, 1));
}
console.log(failed ? `FAILED ${failed} checks` : 'PASS screen layout on the emulator');
process.exit(failed ? 1 : 0);
