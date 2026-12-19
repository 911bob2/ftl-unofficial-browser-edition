# Android app

A native app, not a WebView: the same engine sources as the
website, the same accounts and cloud saves, and fully playable offline. Saves follow [SAVES.md](SAVES.md).

## Build

`android/` is its own Gradle build (Gradle 9.7, AGP 9.3.3, Kotlin 2.4.21, JDK 17, compile/target SDK 36, min SDK 26,
NDK 28.2). Build: `cd android && ./gradlew :app:assembleDebug` (`--offline` works once the Gradle cache is filled).

| Module | What |
| --- | --- |
| `:savecore` | `../savecore` (shared save and sync rules, also compiled to `savecore.js` for the website) |
| `:mods` | `android/mods`: the website's mod merge in Kotlin (appends, ftlman Lua patch scripts, the script scan, the MEGA reader, ZIP and metadata) |
| `:engine` | `../engine/src/main/java` copied **without** the TeaVM host files, plus their Android twins in `android/engine/src/main/java` and the Hyperspace Lua runtime (`../hs-lua` + Lua 5.3.6) built with ndk-build |
| `:app` | activity, GL surface, input, lifecycle, storage, sync, and the launcher UI in Compose |

The engine core is compiled unchanged. Only these browser host classes have twins (same package, same public API):
`BrowserFiles` (game files and save callbacks), `BrowserXml` (pull parser into JDOM, DTDs refused), `BrowserAudio`
(software mixer), `BrowserEngine` (driver without the browser test probes), `BrowserDebug`, `BrowserClock`,
`BrowserHeap`, `BrowserPixels`, `BrowserInflater`, `BrowserCheckpoints`, `BrowserMods`, `BrowserHsScan` (the same regex
scan as the page), `BrowserJsStack`, and `xyz.znix.xftl.hs.lua.LuaJs` (JNI instead of wasm). `android.opengl.GLES30`
and `android.util.Log` are the platform's own. Browser test probes (`*Diagnostics.kt`, `Gameplay*Checks.kt`,
`LuaProbe.kt`) are left out. The build fails when a twin does not match the browser host API.

## Release build

`cd android && ./gradlew :app:assembleRelease` (APK) or `:app:bundleRelease` (AAB). R8 and resource shrinking
are on; `android/app/proguard-rules.pro` and `android/engine/src/main/jni/jni-keep.pro` hold the rules. ABIs: arm64-v8a
and x86_64, native libraries with 16 KB page alignment. Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `RECEIVE_BOOT_COMPLETED` (for Random only, see App icon), `VIBRATE` (Haptics). Plain HTTP and
the adb console command receiver exist only in debug builds (`app/src/debug`).

Signing needs the release signing key, in `android/signing.properties` (ignored by Git; `storeFile`, `storePassword`, `keyAlias`,
`keyPassword`). Without that file the release build comes out unsigned. Each published build has a higher `versionCode`.

## Runtime

- **Graphics**: `GLSurfaceView`, OpenGL ES 3.0, RGB8 + depth + stencil 8; the engine draws its 1280×720 frame into an
  offscreen framebuffer scaled to the game view (or the touch layout's W×768, see Touch and Screen).
- **Draw batching** (engine, both builds): `rendering/DrawQueue.kt` holds a frame's draws, uploads their vertices as one
  buffer, joins neighbours with the same state, and drains before any GL state change, texture change or pixel read
  (`GL11` does that for every call that goes through it; code calling GLES directly drains itself). The `gfxcheck` command of
  the debug build's adb receiver (`ConsoleReceiver`, [Testing](#testing)) compares a batched and an unbatched frame pixel by pixel; `gfx` prints flushes, GL draws and uploads.
- **Loop**: the GL thread runs the browser loop: queued input, `step(dt ≤ 0.05)` per frame, render at the settings'
  frame limit.
- **Audio**: `MixerCore` mirrors `web/audio.mjs` (sources, buffers, gain, pitch, loop, offsets) and holds every rule;
  `AudioMixer` gives it the decoder, the threads and one low-latency `AudioTrack`. Ogg sounds are decoded by the engine's
  Java decoder, plain PCM WAV files by `PcmDecoder.decodeWav` (the platform codec's set-up delay is too long for short
  clicks; the adb receiver's `pcmcheck <path>.wav` compares both decoders) and anything
  else by MediaCodec, music on a thread of its own, into direct buffers, which ART keeps in the Java heap. The mixer lives as long as the process: when a game ends it forgets its sounds and queued decodes, and
  keeps the sources, which the engine's `SoundStore` creates once per process.
  **No sound may become unplayable for the rest of a game**: the engine asks for a sound's buffer id once and keeps it
  (`RealSoundManager.loadRawSound`), so an id stays good for the game's life.
  - Cache: decoded sounds beyond those playing are kept up to a quarter of the heap (192 MiB at the very most; decoded
    music sizes: [Memory](#memory)). Over that, sounds nobody plays are freed, music first, then effects, least
    recently heard first. A freed sound keeps its id and is decoded again when it is next played.
  - A decode that fails (out of memory, a codec error) is tried again when the sound is next played, not before 1 s,
    doubling up to a minute; out of memory first empties the cache and tries once more. Only a file the game does not
    have stays silent. The platform decoder gives up after 10 s without progress.
  - Music and loops wait for their decode however long it takes; an effect that has waited about two seconds is given
    up, so a decode that hangs holds none of the engine's 61 effect voices.
  - The mixing thread allocates nothing per block and goes on whatever is thrown; a source that cannot be mixed ends
    alone. An `AudioTrack` that reports an error, or takes nothing for a second, is opened again.
  Adb receiver (debug builds): `audio` prints the counters (held, freed, decodedAgain, failed, givenUpWaiting, outputReopened),
  `audiostate <path>` one sound's state, `audiocache <MB>` another cache size, `playsound <name>` plays an effect;
  `adb shell setprop log.tag.FTL-Audio DEBUG` logs each decoded sound.
- **Audio focus**: the game holds the focus while resumed. Without it (a call, another app's sound) the game is silent and
  its sounds play on unheard, so effects end as they would; in the background the sounds stand still with the game.
  After a permanent loss (another app started playing and kept the focus) Android does not give the focus back: the
  game asks for it again when the app next comes to the front.
- **Lifecycle**: `onPause` saves (as the browser does on blur/hidden) and silences audio; `onResume` restores. The
  process may die in the background; the save already reached the device store.
- **Hyperspace Lua**: the same C sources as the wasm build (`hs-lua/hslua.c`, `gen/hs_api.c`, `linit.c`, Lua 5.3.6
  with `hsconf.h`) built as `libhslua.so`; `android/engine/src/main/jni/hslua_jni.c` answers the runtime's imports
  through the engine's bridge (`LuaBridge`, `Handles`, `LuaRng`). Lua runs natively here, outside the wasm sandbox,
  so the sandbox rules matter more: `io`, `os`, `debug` and `package` work only on the private file system, with no shell
  ([HS_LUA.md](HS_LUA.md#files-programs-and-the-sandbox)); `load`, `loadfile` and `dofile` are removed, as in Hyperspace; text chunks only;
  the per-callback instruction cap stays, and counts `__gc` handlers too (hooks are off there in stock Lua; `hs-lua/hslua-lvm.c`).
- **Lua patch scripts** (`X.append.lua`, [MODS.md](MODS.md#lua-patch-scripts-ftlman-xappendlua)): `hs-lua/ftlman.c` and
  `ftlman-lvm.c` with the sources and defines of the wasm build, as `libftlmanlua.so`; `android/engine/src/main/jni/ftlman_jni.c`
  is its host, `FtlmanLua` (`:app`) the JNI class, `ftl.mods.PatchRuntime` (`Lua.kt`, `:mods`) the twin of
  `web/mods/lua.mjs`. Output equals the website's: the wasm build's hash seed (`ftlman_lstate_jni.c`, a constant of that
  binary, `tools/mods/ftlman-wasm-seed.mjs` prints it after a rebuild), `math.random`, and wasm's `char` and arithmetic.
  Same limits as the website: 1,000 million instructions per script, 512 MiB for the Lua heap and trees, text chunks
  only. What the wasm sandbox gave is added natively: every plain allocation of the runtime is capped too (twice the
  limit), an error in a `__gc` after a script ends that handler (both builds), a userdata resurrected by `__gc` fails cleanly,
  Java exceptions stop at the host, an unprotected Lua error stops the runtime instead of aborting, and each merge runs
  on its own thread with a 256 MiB stack (64, then 16 where that cannot start), so a nesting bomb fails the merge with
  an overflow or out-of-memory error. One runtime per merge, closed at its end; the state is process-global, so merges
  take turns. Not bounded, as on the website: CPU inside one C call (a pathological Lua pattern) holds the merge until
  the app is closed. A native crash would end the app's process; the merge runs in-process. Differences a script could
  notice on 64-bit ABIs: `string.pack` with native sizes (`l`, `L`, `T`, and `string.dump`), memory and instruction
  accounting (pointers are larger, so limits come slightly earlier), `pairs` order over table, function or userdata
  keys and `tostring` of them (addresses), and the sign of a NaN in text (bionic prints `nan`).

## Memory

Multiverse, x86_64 emulator, after a forced collection. The manifest asks for `largeHeap`; the emulator then gives 576 MB
(192 MB without it).

| What | MB |
| --- | --- |
| Java heap in a run, no music decoded | 168 |
| The same with a late-run save and its two tracks | 210 to 225 |
| Audio cache, in the Java heap | at most a quarter of the heap, 192 at most, plus the sounds in use |
| Native heap (Lua included) | about 30 |
| Live textures, 55-beacon run (the browser's figure, same loader) | 416 |

A Multiverse run needs a Java heap of 192 MB (128 is too small). A vanilla track decodes to 24 to 54 MB, an explore and
battle pair to 48 to 88 MB, all 34 tracks together to 1148 MB. All of Multiverse's music decoded fits a 384 MB heap; on a
256 MB heap some music decodes fail and the game runs on without them. The adb receiver's `mem` (debug builds) prints these;
`ballast <MB>` takes that much of the heap, to try a smaller limit. Not verified: phones.

Vanilla and Hyperspace alone fit easily; texture memory grows over a run. Multiverse, with its textures, takes close to
what a 2 GB device leaves an app, so:

- A save whose mod archives add up to 100 MB or more, on a device reporting under 2500 MB of RAM or with a Java heap limit
  under 192 MB, warns once before it starts (`MemoryNotice`). By size, not by mod name.
- Running out shows "Out of memory" over the game when it happens on the game thread, or over the saves list at the next
  start when another thread hit it or Android killed the game on screen (the exit reason, from Android 11; below that,
  any death on screen on a small phone). GL_OUT_OF_MEMORY, read every 64 frames, counts as running out.

The adb receiver's `hold <MB>` (debug builds) takes that much RAM outside the Java heap.

## Launcher

Native Compose UI styled like the website (dark FTL design: space banner, logo, honeycomb panels, Chakra Petch,
daisyUI colours and spacing from `web/styles.css`). The screens say what the player has to do or decide and no more:
a control's row carries at most one short line, a fact is said in one place, and a list marks only what differs from
its heading. Steps after the notice, each one screen:

1. **Account**: sign in (same accounts; the server's cookie session, stored encrypted on the device), **Create an account**
   (the website's registration, `POST /api/auth/register`: an External user with the server's rules, limits and words;
   closed registration says so), or **Play offline** (no account). This is the only question about saving: there is no
   separate cloud-or-offline screen before it. Each account's saves are kept apart on the device (`accounts/<scope>/`, scope =
   hashed server and user id; play without an account uses `local-device`, as the browser does); the settings
   (language, volumes, hotkeys) are the device's (`settings.xml`). Signing in moves the
   saves made while playing offline into the account, where they upload (the website's "Enable cloud saves"). The top
   bar shows the account's name, or **Sign in** while playing offline. **Sign out** (Settings > Account, the only place
   it is) always asks first, with the website's words (`SignOut.kt`, `web/sign-out.mjs`): Cancel or
   Sign out, and a stronger line when a save of the account has progress or a name the account does not have yet. Then
   it gives back the locks this game holds and signs out.
2. **Game data**: Admin and Normal accounts download the server's prepared assets once; External users and offline players import
   their own `ftl.dat` (Storage Access Framework). It is checked against the expected SHA-256 and never uploaded.
3. **Saves**: the one list of [SAVES.md](SAVES.md), with **Mods**, **Import** and **New save** above it. Where the saves
   are is said once, under the heading ("On this device only", "Synced 12:30", "Offline: syncs when connected", or what
   failed); a row is badged only for what differs: its mods (none for an unmodded save), and signed in **Cloud** (not
   downloaded here), **Not synced**, **Changed in two places**, **Taken over**, **Deleted elsewhere**
   (`SaveWords.syncBadge`). "Last played on X" names another device only. **New save** asks a name and, when the
   library has mod files, the mods. **Import** asks which kind: a save file exported from this app or the website
   ([Save files](#save-files)), or the files of FTL on a computer, copied to the device, through the system's file picker
   ([SAVES.md](SAVES.md#saves-from-the-original-game)). Each save's ⋯ menu has Rename, Export, **Mods** (the save's own
   mods, [MODS.md](MODS.md)), Delete, and **Recovery snapshots** when the save is in the
   account: the last 10 versions (`GET /api/saves/{id}/snapshots`), each but the current one with Restore and every one with
   Download (`GET …/snapshots/{rev}` written as a save file `ftl-snapshot-<rev>.json`, which imports as a new save), as on the website.
   Restore takes the lock (never from another device: it names the device instead), posts
   `/snapshots/{rev}/restore` with `If-Match`, replaces this device's copy with the result (unsynced progress too, after a
   warning) and gives the lock back. Offline or signed out the dialog says the snapshots are in the account.
   The questions (in use elsewhere, changed in two places, taken over with its time, deleted on another device, delete,
   restore) and the row's line have the website's words (`SaveWords.kt` = `web/save-words.mjs`, `SaveWordsTest`). Play on a
   save deleted on another device asks Upload again / Delete here too, or removes a clean copy with a note. **Delete** of a
   save the account has asks the account too: offline nothing is deleted, and while another game holds the lock it asks
   (Delete anyway). A save the account refused (`saves_full`, `storage_full`, a bad run) says "Not synced: <reason>".
4. **Mods** (from the saves list): the device's mod files, each with its name, version, file name and size, badged
   Verified or Custom, with Remove; **Add file** for any local `.ftl`/`.zip`; and one **Download** box with the
   catalogue's files this device lacks (the server's, or MEGA's, pinned). **Mod scripts** (the files they wrote with
   Clear, the mods allowed to use files with Ask again) shows only when there is something in it. A set that uses
   Hyperspace without Hyperspace.ftl gets a hint in the picker and a warning on Play, Start and New save's Create
   ([MODS.md](MODS.md#hyperspace-mod-without-hyperspace)). A row names a Verified file by the catalogue's name and
   version, a Custom one by its `mod-appendix/metadata.xml` title and version, as the website's list does.
   Back returns to the saves; a file being added carries on, its progress shown on the saves list and again on coming back.
   MEGA uses the app's own reader (`android/mods/.../Mega.kt`, the Kotlin twin of `web/mods/mega.mjs`): 16 MiB ranges
   decrypted on the device, resumable after the last whole range, accepted only when the catalogue's SHA-256 matches. It solves
   MEGA's proof of work (HTTP 402) as the website does ([MODS.md](MODS.md)), on up to 4 threads.

The launcher opens in the device's orientation (a phone held upright or with rotation locked: vertical) and turns with
it; dialogs scroll inside what the bars and keyboard leave, with their buttons always on screen.

## Settings

The cog in the header, on every launcher screen after the notice, so the log can be reached even if sign-in or the game files
fail. All of it belongs to the device, not to a save or an account. Settings lies over the screen it was opened from, which stays
as it was (typed text, a mod download, the place in the list). One page in the launcher's frames, two columns where it is wide
enough. Every row is its name and at most one line: the current value, or what the switch does.

- **Game**: Screen, Language and Haptics (each a row with its value that opens its dialog), the Magnifier and Pinch to
  zoom switches, and with zoom on its Minimap row. They are read when a game starts; the page does not repeat that per row.
- **App**: App icon, Check for updates (its line is this version, then the answer) and the Check automatically switch.
- **Account**, signed in only: the user's name, the server, **Sign out**.
- **Advanced**, one row that opens (closed unless one of its settings is on): **Debug log** (its status, Export log and
  Clear show once it is on or holds something), **Debug console**, and **Disable Lua sandboxing (dangerous)**: off by
  default, a second confirmation naming the dangers to turn it on, nothing to turn it off
  ([HS_LUA.md](HS_LUA.md#files-programs-and-the-sandbox)).

Saves are not here: export is in each save's ⋯ menu, import beside New save. The title and Back stay on screen while
the page scrolls; Back, the system's back or the cog return. The
launcher's strings are plain English in the code: it has no translation system. Dialogs over the game (a stopped game,
a mod script's question, missing content) are the platform's, in the launcher's colours (`Theme.Ftl.Dialog`).

**Language** writes the same `language` value the game's own list writes into `settings.xml` (`GameLanguage`); the game reads it
at its next start and skips the first-start question. Options in the game still changes it, and its choice shows here. A language a
mod adds is chosen in the game and is kept here as it stands. The launcher itself stays in English.

### Haptics

Settings > **Haptics** (`game/Haptics.kt`, its own preferences file, never synced; `settings/HapticsDialog.kt`). Neither FTL
on iPad nor on Windows has haptics, so there is no native setting to follow.

- **Strength**: Off, Light, Medium (the default) or Strong, the overall strength. Off turns everything off.
- **What vibrates**, a preset: **Touch controls only** (the default: no game moments),
  **Key moments** (the touch ticks and the moments that matter most, gently; saved as `light`, and named apart from
  the strength Light), **Combat** (everything in a fight, no touch ticks, no
  travel), **Everything**. A preset is a set of strengths with every moment's own kind of vibration; any other set of
  strengths, or another kind for any moment, reads **Custom**.
- **Advanced**: the overall strength, Reset to a preset (strengths and kinds), then every group with a strength (it sets
  all of the group's moments; none lit when they differ) and, in the open group, every moment with two choices: its
  **strength** (Off, Light, Medium, Strong) and its **kind** of vibration, the kind's name on a button that opens the list
  of kinds. In the list a tap chooses a kind and plays it at the moment's strength, each kind has its own Try, and the
  moment's own kind is marked "(its own)"; a kind that needs a finer motor says what it plays as on this device. A moment
  that does not play its own kind has the button lit and **Reset** beside it. The open group's first line is **Kind for
  all**: the same list, which sets every moment of the group as if each row were set, and "Each its own" to put them back
  (a closed group says how many of its moments have a kind you picked). Choosing a strength or a kind plays the moment so;
  the row's Try plays the chosen kind at the chosen strength (a moment that is off plays as at Medium). On a phone held
  upright a moment is three lines (name; kind, Reset, Try; strength), on a wider screen one, and the list of kinds has two
  or three columns there.

**Moments** (`Haptics.Moment`, 58): Touch controls (System power: a tick for each power step a system box actually gains or
loses, nothing when the game refuses the step; Magnifier: a tick when the magnifier comes up); Your ship (hull hit, shot
stopped by the shields, shield layer lost and back, system damaged, destroyed, repaired, ionised, breach, fire, the hull and
oxygen warnings, your ship destroyed); Your weapons (laser, ion, missile, beam, bomb and flak fired, weapon charged, your
shot missed or shot down); Defence and drones (dodge, incoming shot shot down, drone launched and destroyed, cloak on and
off); Crew and boarding (crew badly hurt, dead, cloned, intruders aboard, teleporter, mind control and hacking, yours and
the enemy's); The enemy ship (hull hit, shield hit, shield layer lost, system destroyed, breaking apart, explodes,
surrenders, charges its FTL, jumps away, crew member dies, cloaks); Travel and hazards (FTL charged, jump, arrival, solar
flare, ion pulse, lightning, event damage, planetary defence fire).

**Engine side**: `engine/.../game/GameHaptics.kt` is the one hook file; one-line calls sit where the game already decides
each moment, mostly beside its sound. It only reports (`BrowserEngine.haptic(number, amount)`, the same call the touch ticks
use): no random number, value or timing changes, and with `GameHaptics.on` false every call returns at once. The app sets
`on` when a game starts with any game moment switched on; the browser build never does. A new moment is a number in
`GameHaptics`, a call, and an entry in `Haptics.Moment` (`HapticsTest` fails when the entry is missing). Save loading does not
pass the hooks.

**Kinds of vibration** (`Haptics.Pattern`, 16; each has the name it is saved under, which never changes): Tick, Double
click, Triple click, Soft tap, Rising double (two clicks, the second firmer), Knock, Double knock, Hard knock (rings off),
Heartbeat (two beats, twice), Flutter, Short buzz (0.12 s), Long vibration (0.4 s), Low rumble, Quick rise, Fade-out, Slow
rise and fall (0.64 s, the longest). Nine of them are the moments' own kinds: every moment's
own kind (`Moment.pattern`) is one of those, and a moment plays it until the player picks another. Four need
amplitudes to be themselves and play as the nearest kind on a motor that is only on or off (`Pattern.finer`): Soft tap
as Tick, Rising double as Double click, Quick rise and Fade-out as Short buzz; the other twelve have an on/off rhythm of
their own there. A count goes only to a kind it means something to: power steps are ticks (a moment that is a tick of its
own plays that many, any other kind picked for it plays once), hull points make every other kind a little firmer (and the
knock longer), and a tick picked for a hull hit is one tick. What reaches the vibrator is the overall strength's share (0.35, 0.65, 1) times the moment's own
(0.5, 0.75, 1): clicks are click primitives at that scale (Android 11 and later, where the vibrator has them), everything
else an amplitude waveform (a tick: a 10 to 20 ms pulse; the touch ticks at the three overall strengths play
scale 0.35, 0.65, 1, or 10, 15, 20 ms at amplitude 90, 170, 255). A vibrator without amplitudes plays each
kind's on/off rhythm, and the setting offers Off and On; without a vibrator it says "This device cannot vibrate".

**Together**: one moment at a time and never late (`Haptics.Gate`). While one plays, and for 60 ms after it, only a heavier
one (the moment that matters more, then the stronger setting; what happens to your own ship counts two steps heavier, to
your crew one) takes over; anything else is dropped, not queued. So a volley is its
knocks, not one buzz. Only a warning (two clicks of its own) or an ending (the long rise and fall of its own) waits, once
and for at most half a second, for the hit that caused it to end: it would otherwise nearly always be dropped. What ranks
a moment is the moment (`Moment.weight`, from what it is: a click 1, a warning 2, a knock 3, a hard knock or a rise 4, an
ending 5), never the kind picked for it, and which moments wait is fixed the same way. A longer kind picked for a moment
is cut at once by a heavier moment (a hull hit does not wait behind a long vibration picked for "Laser fired"), holds
lighter and equal ones off while it plays, and a warning behind it waits for it to end when that is within the half
second; when the picked kind lasts longer, the warning takes its turn when the moment's own kind would have ended, and
cuts the rest. A touch tick always plays and is not cut off. Game moments reach the vibrator from a thread of their
own and are dropped if that took over 150 ms; none plays while the app is in the background. Several power steps at once
(a flick) play that many ticks, 45 ms apart, at most 16. Touch ticks are touch feedback (`USAGE_TOUCH`), game moments media
vibration (`USAGE_MEDIA`; before Android 13 the game usage), so Android's Touch feedback and Media vibration settings apply
on top.

**Stored** (preferences `haptics`): `strength`, `model` = 2, `level-<moment>` each, and `kind-<moment>` = the kind's name
only for a moment that does not play its own (the name is removed when the moment is put back). A file without `model` has
only `strength` and `action-power` / `action-magnifier`: it reads as Touch controls only, less what was switched off. A
2.2.0 file has no kinds and reads as it did, every moment its own kind; a kind that does not read (a later version's) is
the moment's own. An older build given this build's file reads its strengths as they are and never asks for the kinds: it
plays each moment's own kind, and since it only writes the names it knows, the kinds are still there after it saved.

### Magnifier

Settings > **Magnifier** (`game/Magnifier.kt`, its own preferences file, off by default, from the next game started). Neither
FTL on iPad nor on Windows has one; it follows the third-party ftl-android runner's magnifier (GPL-3.0, behaviour only, none of
its code). While the first finger is held on the game for 0.22 s, or once it has moved 3 % of the picture's height, a square
32 % of the picture's height shows the picture under it at twice the size, 10 % above the finger (beside it, away from the
nearer edge, when there is no room above), kept on the picture, with an amber mark on the touch point; lifting the finger
hides it. `GameRenderer` copies it from the frame it shows (a framebuffer blit), over everything.

It only looks: the engine gets every finger event exactly as without it (`Input` hands the same events to both), so the power
drags, the beam, crew selection, doors and the held finger's hover all stay as they are, and a slide then lift does what it
does unzoomed. That is a press where the touch HUD already takes a finger sliding onto something: the HUD buttons, a system box
(it opens), doors in door control (a drag over them toggles them), a room. A window's or menu's button acts only when the
finger went down on it, so the magnifier does not help to slide onto one. A crew box
does not take a finger that slides onto it (box selection starts instead), so the magnifier does not help there. It
comes up during drags too, as the runner's does. Settings > Haptics' **Magnifier** switch: one tick when it comes up. With
the setting off there is no magnifier at all (`Magnifier.forGame`). The website has no touch layout turned on, so it has none.

### Pinch to zoom

Settings > **Pinch to zoom** (`game/Zoom.kt`, its own preferences file `zoom`, off by default, from the next game started),
and with it on, **Minimap** (a dialog: Show while zoomed, its size Small / Medium / Large, Move back to the top right). Neither FTL
on iPad nor on Windows has one, and it changes no rule of the game: it sits between the fingers and the game, and between
the game's frame and the screen. The website has the same rules and numbers (`web/zoom.mjs`, [WEBSITE.md](WEBSITE.md#pinch-to-zoom)).

- **Fingers.** The first finger is held back until it moves 2.5 % of the view's height, is held 0.15 s, or lifts; then
  the game gets it with everything it did so far, in order and with its own times (each followed by a zero step), and
  every later finger too until all are up, so the beam's second finger, power drags, crew box selection, doors, the
  scrolling boxes and the hold tooltips work as without zoom. A second finger while the first is held back makes a
  pinch, and the game gets neither finger: the zoom follows the fingers' distance, from 1x to 4x, and the point between
  them stays under them, so moving both fingers moves the picture (kept on the screen). A pinch ending below 1.1x is
  1x. Two fingers tapped together (lifted within 0.3 s, neither moved) go back to 1x, or at 1x zoom 2x on that point.
  A finger's point on the zoomed picture goes back to the 1x point before `GameRenderer.gameX` / `gameY` turn it into
  the canvas's units, so every control gets the point under the finger. The mouse is mapped the same way.
- **Picture.** The game draws its frame as always; `GameRenderer` copies the part in view onto the view, larger
  (`Zoom.blit`: whole frame pixels, so the picture does not shimmer as it moves). At 1x it is the original copy, unchanged.
  The magnifier works on the zoomed picture (it shows what the screen shows, twice). When the game asks for the on-screen
  keyboard the zoom goes back to 1x (the keyboard's place is worked out at 1x).
- **Minimap**, while zoomed: the whole frame, small (the view's shape; Small, Medium, Large = 22, 30, 38 % of the view's
  height), with the part in view in an amber frame, beside a bar with grip lines and a **1x** button (below the picture in the screen's top half, above it in the bottom half,
  so dragging it never starts at the screen's edge, where the system takes a swipe; it changes side when a drag ends). A finger on the
  picture puts the view's centre there (and follows the finger); one on the bar drags the minimap (its place, as
  fractions of the room it can take, is kept for the next game); the 1x button goes back to 1x. Its fingers never reach
  the game. First place: the top right corner.
- With the setting off there is no `Zoom` at all (`Zoom.forGame`): fingers, the copy and the release of fingers when the
  app goes away take the same paths as without zoom.

### App icon

Settings > App icon: Random and a grid of nine; a tap applies, with no confirmation beyond the warning below. Nine icons from `tools/android-icons/import.py` (adaptive only, as the minimum is Android 8; 36 WebP layers, about 550 KB in
the APK, one APK for every phone). Number 02 is the default, and is re-fitted from the whole art, since the set's own
foreground cuts its letters. No monochrome layer: Android 13 to 16 show no themed version, Android 16 QPR 2 and later make one.

- Android has no call to set an app's icon. Each icon is an `activity-alias` (`AppIcon02`, ...) of the launcher entry, each
  with its own icon and the same label, and exactly one is enabled (`AppIcons`, `setComponentEnabledSettings` from Android 13,
  two calls below it, new one first). What Android has enabled is the truth; each start repairs an interrupted switch. Aliases
  are never renamed or removed: Android keeps the choice by name, through updates and even through clearing the app's data.
- Every alias opens `LaunchActivity`, which starts `MainActivity` in its own task and ends. Android closes a task whose root
  entry gets disabled, with whatever is in it. So nothing of the app's is rooted in an alias, and a switch closes nothing, a running
  game included.
- **Random** changes the icon when the player leaves the launcher (Home, Recents, Back; never for the game or a file picker opening
  over it) with no game open, and after a reboot (`RandomIconReceiver`, disabled unless Random is on; the boot count tells a real
  reboot from the broadcast Android 15 sends when a stopped app is next opened).
- What a launcher does is up to the launcher, and an app cannot ask it. Pixel Launcher keeps
  icons placed on the home screen through a change, also with the launcher stopped during it, and shows the new image within two
  seconds. Other launchers may drop a placed icon. On any home app not in `IconRules.homeTested` the first
  change asks first, once.
- The section is hidden, and the default stays, where there is no ordinary home screen (TV, watch, car) or Android refused a
  switch once. This is not by Android version: every version the app runs on has the calls.
- The start screen shows no icon from Android 12 on: it could only be the application's own, not the chosen one.

### Save files

The website's backup format (`{schema: 3, kind: "ftl-save", name, setup, meta, run, profile, savedUtc}`, `SaveFile` in savecore), so
a file moves between the website and the app both ways. Schema 2 and 1 read too. Export is in each save's ⋯ menu; import is
the saves list's **Import** (Save file), both through the system's file picker, no permission.

- Export writes the save as the device has it (the account's copy if the device lacks it, as on the website), without
  `meta.playedOn`, which holds the device id.
- A file is untrusted. At most 41 MiB read, strict UTF-8, JSON nesting at most 16, run and profile checked by `XmlShape` to the
  server's limits (`SaveValidation`: 16 Mi and 4 Mi characters, nesting 64, no DTD, elements and attributes of a profile), the
  mod list to the server's rules. Refused with a plain message; nothing is stored. The setup key, Verified marks and metadata are
  worked out here, never taken from the file, and settings in an old profile are dropped. A run must also have what any loadable run has (`RunShape`: a valid difficulty, the player
  ship, map, sector and visited sectors). Beyond that its content is the engine's to judge: a run that fails to load
  (`RunLoadException`) gets "This run cannot be loaded", with Back to saves or Delete this save, which asks the usual question in the launcher. A file of a whole account
  (`ftl-saves`) is refused, as on the website.
- Importing always makes a new save with a new id and a name not on the list, so nothing is overwritten and it asks nothing,
  except when the save's mods are missing here: then it names them and offers Import anyway. Such a save shows the usual
  "Missing mod" and soft lock until they are added.
- Signed in, sync uploads it as any new save (`base` 0, dirty), so the account's limit of 30 applies. It is refused beforehand when
  the device knows the limit is reached.

### Debug log

Settings > Advanced. Off by default, works in release builds. `DebugLog`, in app-private `files/log/`:

- **Log**, while on: this process's own lines from the system log (`logcat --pid`, which needs no permission), from whatever wrote
  them: launcher, sync, engine, Lua and mod script prints, the platform's libraries. Two files of 1 MiB each.
- **Crash reports**, always, on or off, two files of 128 KiB each: uncaught exceptions, errors that stop the game, and at the next
  start what Android recorded about the last death from Android 11 (native crash, not responding with its trace, killed for
  memory). Release builds have shrunk names; the build's `mapping.txt` reads them.
- Everything passes `Redact` on the way in: header lines of cookies and tokens, keys naming a secret, the site's cookies by name,
  query and fragment of web addresses (a MEGA key is a fragment), user:password@, email addresses, long opaque values. The app logs
  no credentials itself, and neither the username nor the device id; this is the second line for an exception text or a mod's print.
- It leaves only by Export log, with a header of versions, model and memory, no account or device id. Clear deletes it.

### Debug console

Settings > Advanced, **Debug console**: off by default, a device setting (shared preferences `debug-console`), in release builds
too, read when a game starts. On, a floating `>_` button (`ConsoleButton`, 48 dp) lies over a run, not over the menus or
the hangar: a tap opens the debug console with the keyboard (another tap closes it; Back first hides the keyboard, as
Android does, then closes it), a drag moves it. Its place is
kept as fractions of the screen's free room, so it comes back after a restart or a rotation and never leaves the screen;
the default is the right edge a little below the middle, clear of Jump, Options and Pause. It is an Android view of its
own, so only its square takes touches. The commands and the gating rule: [CONSOLE.md](CONSOLE.md).

### Updates

The app asks GitHub itself whether a newer release is out, never the project's server (`update/UpdateCheck.kt`, `update/Updates.kt`):
`GET https://api.github.com/repos/911bob2/ftl-unofficial-browser-edition/releases/latest`, the public repo's latest
release, which is never a draft or a pre-release.

- **What it sends**: `Accept`, `X-GitHub-Api-Version` and `User-Agent: FTL-Unofficial-Android/<versionName>`, plus
  `If-None-Match` with the last answer's ETag. No cookie, account, email or device id. GitHub sees the device's IP address,
  as with any request.
- **How often**: the launcher asks when it comes to the front (`MainActivity.onResume`), in the background, after the notice
  is agreed, never with a game open, and at most once a day, counted from the last attempt (failed ones too, so nothing is
  retried before the next day; a clock set back allows the next one). An unchanged release answers 304, which does not count
  against GitHub's 60 an hour for unauthenticated requests. Offline, rate-limited (403, 429), another status, or an answer
  that does not read: nothing shows, one `FTL-Update` debug log line, and the last answer stays.
- **What counts as newer**: the tag against `versionName`, numeric parts only, `v` optional, a missing part 0 (`2.0` equals
  `2.0.0`). A version name with a suffix after `-` or `+` (`2.0.1-beta`) is a build before that release, so `v2.0.1`
  is offered to it. A tag with a suffix, or anything that does not parse, never prompts. Offered only with an APK asset (name
  `*.apk` or the APK content type) and a page on `https://github.com/`.
- **The launcher**: a row above the screen's content, after the notice: "Version X is available", **Not now** and **Download**.
  Download opens the release's page (`html_url`) in the browser; the app never installs anything (no install-packages
  permission). Not now hides that version until a newer release appears, through restarts. Up to date: nothing.
- **Settings > App**: **Check for updates** shows this version, asks at once (whatever the switch and the day), then
  "Version X is the latest", "Version Y is available" with Download (Not now does not hide this), or why it failed.
  **Check automatically**: on by default, a device setting (preferences `updates`); off, only Check for updates makes a
  request. The banner still shows a release already seen.
- Debug builds take a stand-in for GitHub (`tools/android-update/stub.py`): the adb receiver's `updateurl <url>|clear`,
  `updatereset` (forgets the last check, ETag, release and Not now), `updatestate` (logs them). A test server's pages may be
  plain `http`; the release build has no way to change the address.

## Screen

Settings > **Screen**, the device's setting (`game/ScreenFit.kt`, its own preferences file; it never reaches a save or a mod
hash). A running game keeps its shape; the next start reads the setting.

The dialog is one list of five under a picture of the choice; the Settings row names the one chosen. Stored, a choice
is a layout (`original`, `wide`, `custom`) and, for the original layout, a picture mode (`default`, `stretch`, `custom`
with a shape).

| Choice | Layout, picture | What it is | Canvas (height 768) |
| --- | --- | --- | --- |
| Original (the default) | original, default | The game's own shape with black borders: 16:9 (its art and desktop layout) or 4:3 (its iPad layout), whichever gives the larger picture on this screen. 20:9, 16:9 and 16:10 get 16:9; 3:2 and 4:3 get 4:3. | 1365 or 1024 |
| Wide | wide | The whole screen (W from the screen's shape between 4:3 and 2.5:1), the controls sent to its edges and corners clear of the camera cutout (`HudLayout.safeLeft/Right`, from the display cutout), the ships moved apart ([HUD_LAYOUT.md](HUD_LAYOUT.md)). | W × 768 |
| Custom | custom | Wide's screen with the controls where the player put them. | W × 768 |
| Stretched | original, stretch | The Original picture pulled to the whole screen, unevenly. | 1365 or 1024 |
| Other shape | original, custom | A canvas of the chosen shape, in even scale, with borders if it differs from the screen; mod screens can look wrong. Phones (16:9 and wider) are offered 16:9, 18:9, 19.5:9, 20:9, 21:9, tablets 4:3, 3:2, 16:10, in both cases only those not wider than the screen, plus the screen's own shape if none matches. | 768 × shape, at least 1024 |

Custom adds the **Arrange in the next game** switch (the arranger opens on the ship screen) and, once a game was
played, the setup whose arrangement is shown with **Reset** (back to Wide's places). Custom's places are kept per mod
setup ([HUD_LAYOUT.md](HUD_LAYOUT.md#per-setup)); the dialog
shows and resets those of the setup played last. Layout, places and the arrange mark are in
`screen.xml` (`layout`, `places@<setup key>`, `arrange`; `lastSetup`, `lastSetupName`; `placesMovedTo` records where the
one arrangement kept before went, `SetupPlaces`).

The game view is sized to the picture, so the borders are outside it and take no fingers; a drag that leaves the view
continues. Screens without a touch layout (1280×720) fit evenly inside the view, or stretch under Stretch. In Original the HUD
stays a 1024 wide block in the middle; the scene covers the canvas (`InGameState`, `TouchArt.cover`).

Resolution, on screens at least 900 pixels tall, the **Sharp picture** switch: on (the default) draws the frame at twice the canvas's pixels and
scales it down, off (Standard) draws it at the canvas's pixels and scales it up. Same layout and touch; Sharp keeps the
art's and text's hard edges and costs four times the pixels. Nothing above double exists because the art is 1:1 at 768.

## Touch controls

The iPad version on phones and tablets (the iPad version has no separate phone layout): a 1024×768 HUD centred in a W×768 canvas
(W from Screen above), so a phone gets the iPad layout scaled, with more space at the sides when the canvas is wide. All of it sits behind `TouchMode.enabled`
in the engine (`game/TouchHud.kt`, `game/TouchRouter.kt`, the windows' touch branches); the website does not turn it
on.

- Crew: tap to select, tap a room to move, box select with the buttons by the list. Under Hyperspace a finger held
  still on a crew box for 0.5 s picks the crew member up and a slide moves them up or down the list: HS's right-drag
  reorder (CrewMemberFactory::MoveCrewMemberToSpot on the box under the finger), kept and saved as the desktop keeps it
  (`PlayerShipUI.hsCrewOrder`, [HS_UI.md](HS_UI.md)). The touch only becomes a reorder once the crew member reaches another box; held and
  lifted on the same box it selects, and the box's tooltip shows while held (`TouchHud.reorderTouch`).
  A finger that comes down on nothing (no ship, crew box or system box) and slides onto a ship or the crew list comes
  down there anew, as the iPad's does: lifted on a crew box it selects that crew member (`TouchHud.crewControlRedown`).
- Status bar: the hull bar's colour is the desktop's (above 19 points green, above 9 yellow; under Hyperspace by the
  hull fraction, above 0.65 and 0.32: `hullBarColour`). The desktop's warnings sit where the iPad puts them, each with
  its pointer line: hull under the scrap counter, shields under the shields box, low oxygen under the evade box, drawn
  over the boxes they point past; the intruders warning shows over the player's ship while a boarder is aboard, at a
  place per ship class (`PlayerShipUI.touchUpdateHullWarnings` and its neighbours).
- Systems: tap a box to open it, tap again or on empty space to close; drag up or down for power, flick for all or
  nothing; drag sideways or tap the tab for the info drawer. Doors: open the box, then tap or drag over doors.
  An open box dims the rest of the bar; an open drawer taller than the box grows the box. Hazards show at the top of the
  screen, between the ship button and the options button: the icons (a storm's nebula and storm icons either side)
  and DANGER! centred in that gap; a finger held on an icon shows its tooltip under the icons. SOLAR FLARE / ION PULSE
  IMMINENT and ASB TARGET LOCKED show under the status bar (centred at x 243, top 124) in the 5 s before the flash, the
  flagship's POWER SURGE DETECTED beside it (255, 130); the flash itself is centred on the screen.
- Weapons and drones: open the box for the column; tap a slot to arm, tap a room to aim (with auto-pause banners when
  the option is on), the power tab or a drag on the slot to power and reorder.
  A beam: press, drag, lift to fire. With exactly one more finger down anywhere, the black border included, moving the
  first finger slides the whole line, kept inside the enemy ship. Other fingers do nothing, as on the iPad: the first owns the
  gesture. A finger that begins on the border is not a game finger, so a hand holding the phone blocks nothing.
  If the system takes the fingers (Home), the line goes and the weapon stays armed.
  Each slot and AUTO FIRE has its own info drawer.
- Crew tooltips: a finger held still (8 px) for 0.5 s on a crew member on either ship shows the desktop's crew hover
  tooltip (health, and under Hyperspace the advanced lines with, while More Info is on, the race's powers) until it lifts;
  the lift still does what a tap does (`TouchHold`, `TouchHud.crewHoldText`). The iPad has no such hover; this follows
  the touch layout's other hold-to-read tooltips (crew boxes, the status bar, the iPad's long press on enemy icons).
- Hyperspace's More Info (Multiverse's magnifier): the button in the dock above Pause, tapped to toggle; the cooldown
  numbers over the open weapon slots; see [HS_UI.md](HS_UI.md#more-info-button-moreinfobuttoncpp-multiverses-magnifier).
  With a window open (the map, the ship screen, a store, an event) it is drawn over the window and still takes a tap,
  as the desktop's takes clicks there; the window gets nothing of that finger. Under the pause menu and Game Over it takes
  none, as the desktop's hover is blocked there.
- Crew powers: a lone selected crystal shows a lockdown button on its room; Hyperspace's power buttons are on the panel
  beside the touched crew box.
- Hyperspace's temporal manipulator (Multiverse's C.E.L. and Rhyme cruisers): the iPad game has no such system, so its
  open system panel takes the desktop box's two buttons, speed up on top and slow down below, drawn from the box's own
  art at twice its size; each arms the system for a tapped room while it is ready, as the box does. Its box shows the
  running dilation's time left as a cooldown bar at the effective power (Hyperspace's box is a CooldownSystemBox).
- The artillery's charge bar beside its power bars is as tall as the charge is slow: four levels at one bar of power,
  one level at four (the desktop's artillery box shrinks the same way), and fills in whole segments from the bottom,
  white, purple while a hacking pulse runs. Unpowered it stays four levels tall while the charge drains, then goes.
- The marks over a system box's bars stack upward from the top bar, as the iPad's player boxes do: while ionised or
  hacked a lock box 4 px around the bars (blue, white for a lock that only an event lifts, purple in a hacking pulse)
  with the padlock over it (none in a pulse); the enemy's hacking laptop while its probe is attached and powered, pulse
  or not; the boarders' fist while they sabotage; the fire. A closed clone bay lifts them over its queue. The crew slot
  shows only without any of these. The hacking box's button is the launch button until the probe is out, then the plain
  pulse button; without drone parts the launch button carries the drones warning.
- Buttons are tapped, as on the iPad: a button acts when the finger lifts on it, the one it went down on or another
  (each button takes any finger's lift inside it); on the bare main menu also a finger that came down beside the
  buttons. A finger slid off every button taps nothing; other fingers do nothing. This holds on every
  screen without touch controls of its own: the main menu, its confirmation and welcome box, the options (Close, the
  choices, the language list), the hangar and its ship list, the statistics, and in flight the open window's buttons,
  the event box's choices and scroll buttons, the pause menu and Game Over (`TouchRouter`, each screen's `liftTarget`).
  The finger shows the button lit while it is on it. Where a finger drags or slides instead (the volume bars, items in
  the equipment and sell tabs, crew boxes picked up in the crew tab, the map's beacons, the event box's scroll bar) it
  is the mouse from its press. A finger that came down elsewhere in the options and slides onto a volume bar takes the
  bar there (`TouchRouter.Grabs`): the knob comes under it unless it is on the knob, and the choice it came from gets no
  tap. A tap's click goes to the screen as a whole click at the lift, so a tap that closes or
  replaces a window or screen never taps what is under it. Two-step store buying, map and
  hangar as on the iPad. A mouse's left button acts on its press on these screens, as on the desktop.
- Info boxes (`InfoStack`, `InfoPanel`): an item's description, its tip, the crew skills or a system's levels and the
  BUY / UPGRADE / SELL box (`TouchGetBox`) are one column that ends at the screen's edge (on the equipment screen: at
  the over-capacity box). The purchase box stands right under the description box (the button 2 below it, an augment's
  1; the price's box 79 to its left), centred on the item box (store, sell tab) or on the info boxes' width (upgrades);
  the tip and a system's levels move 45 lower, a crew member's skills 35 (none on the sell tab, which shows no tip). The
  store's item, crew and repair boxes are 323 wide (the sell tab's cargo boxes too), a crew member's 40 higher
  (Hyperspace's custom store keeps it in place); FIX 1 / FIX ALL show the repair's title and text. The box shows only
  while it can act (the ship can take the item, a level is left); an item the ship cannot take (no free box, the augment
  owned or every augment slot taken, the crew full, the system owned) is picked all the same: its box keeps its off
  frame, its name and price take the picked colour and its info box shows, without BUY and without any other text,
  sound or tooltip. A Hyperspace custom store at its purchase limit shows a box's info only while the finger is on it.
  A selection stays over the sell tab and back; BUY that sells an item out leaves its info box until the next touch. The store keeps its buy tab while closed
  (`StoreData.touchMemory`, not saved): opened again it shows the same page and the item picked with BUY (or the info
  box shown without it); the first opening after the ship came to the beacon shows the first page and the item's info
  box without BUY until the next touch. An item bought, changed in the store or no longer able to act gets no BUY; a
  page tab drops the item; another store (beacon, new store, loaded game) keeps nothing. Boxes of fixed size and the control keep their size; the text boxes keep the
  original's heights while everything fits, else they share what is left (a box needing less than an even share keeps
  its height) and a box lower than its text scrolls: a finger's drag on the box, the wheel on the desktop layout (it
  goes to the text first, as to Hyperspace's scrolling tooltip, and at the text's end does what it does without the box), with a
  bar and arrows at the box's right edge while more text waits. A window uses it by calling `infoPanel.frame()` once
  per frame, setting `screenBottom`, and passing presses, moves and the wheel to
  `scrollPress` / `scrollDrag` / `scrollRelease` / `scrollWheel`; the desktop layout uses the same rule, so a text that
  fits looks as in the original and one that would leave the screen scrolls instead. Boxes that are only there while a
  finger holds what they describe (the hangar's info boxes and its ship list's box, an event choice's reward box, a
  tooltip taller than the screen) cannot be dragged themselves: there the holding finger's way up or down moves the
  text (`InfoStack.HoldScroll`), the screen keeps what the finger held, and a finger that moved the text is no tap when
  it lifts. A confirmation whose text would make it taller than the screen keeps its buttons on the screen and scrolls
  the text (`ConfirmationWindow`).
- Over capacity (`ShipWindow`, `ShipEquipmentPanel`): the crew screen's over-capacity box sits under the window's left
  half, where the iPad game puts it (30, 484); Hyperspace's box for the crew member past the limit (on the
  desktop at x 146 under that box) goes right of it, as below it would be off the screen, and its dismiss confirmation
  opens above it. The equipment screen's item and augment boxes stay in the info column under the info box, where the
  iPad has them (its (600, 320) under its info box; the touch layout's follow its own info box). The original and the iPad draw those two
  boxes at one place, the augment box over the item box; on touch one shows at a time, with a pager of two arrows over
  the box (the iPad's `img/ipad/customizeUI/button_arrow`, the art Hyperspace's pager uses at desktop size), turning to
  the box that took an item last. Multiverse's multipleOverCapacity keeps Hyperspace's own pager. The desktop keeps the
  original's places and overlap. The item waiting in the slot is carried like any other (the box around it is a notice,
  not a button, so a finger on it presses at once), and it changes places with an owned item whichever of the two is
  carried onto the other, as in the original's Equipment.
- Beacon map (`JumpWindow`): the beacon a finger picked is the hovered one, as on the iPad: its connections are drawn
  in yellow (not the one to the ship's beacon) while "beacon paths" is on, the ship's own in green, and Hyperspace's
  every-connection view draws the rest in white. The ship's and the flagship's markers use the iPad's smaller art,
  placed where the desktop's 64 x 64 art has its ship: beside the beacon and level with it, so it flies along its circle.
  The map sits at (136, 87) of the HUD block and opens with the ship's beacon picked (with fuel). The picked beacon's
  text (the desktop's tooltip text) goes in a box at the map's bottom right (`TouchMapBox`: the `side_text` art), with
  JUMP (or the last stand's WAIT) in the box's tab; no tooltip follows the finger. The target box's corners pulse in
  and out once a second. A finger picks over the map's buttons too, and a finger lifted on a button taps it.
- Sector map (`SectorMapWindow`): a finger picks the sector nearest it within 30 px on each of its moves (the name boxes
  take no pick); a sector that is not next clears the selection. The picked sector's name goes in the same kind of box
  under the map, with JUMP in its tab while a next sector is picked. The sectors' target boxes pulse like the beacon
  map's: yellow on every next sector until one is picked, then green on the picked sector only (a far pick keeps the
  yellow ones).
- Art and text come from the player's `ftl.dat` (`img/ipad/...`, `*_ipad` ids). A mod that blanks the wrench icon
  (Multiverse) gets a labelled Options tab instead.
- A Hyperspace system over eight levels (Multiverse's shields go to 16) keeps the height of eight in its box: the bars
  shrink, so the column does not reach the ship. The iPad's drag (a level per 16 px) holds up to eight levels; past eight a
  drag step is the drawn bars' spacing (for shields with their pair gaps), so the finger stays on the bar it set
  (`TouchPowerDrag`, `TouchPowerDragTest`).
- **Desktop HUD elements** the iPad never had (`game/TouchExtras.kt`), with no code per element: every button of the desktop
  HUD's list that the touch HUD does not draw itself (Hyperspace's event buttons, from any mod; the crew list's page
  arrows), the Lua drawing of the FTL_BUTTON and SHIP_STATUS render stages (Multiverse's speed control and addon icons),
  Hyperspace's More Info button and triggered-event boxes. (SPACE_STATUS drawing follows the touch hazards spot.) Each is drawn by its own desktop code under a transform that
  puts it in its touch place; what it drew is measured (`rendering/DrawProbe`) and fitted there the next frame. The measure
  goes back through the piece's own transform, so a new one moves the piece only when it differs by more than float noise
  (`TouchExtras.settle`); edges that alternate around a whole pixel do not shake the piece. A tap is the
  desktop click at the matching desktop point: a button's own mouseDown, or for Lua drawing the mouse resting there for a
  drawn frame, then ON_MOUSE_L_BUTTON_DOWN and UP. A held finger shows the hover image and tooltip.
  Places: event buttons by their `<location>` in the top row, in Hyperspace's order (1 before the ship button, 2 after it,
  3 after the store, 4 on), all smaller when they would reach Options; the hazards go in the gap left. A second row's
  (`<location>` 0, y 80 on the desktop) go on the shelf: the touch layout has the target box's top under the top row.
  Anything else by where the desktop draws it: top bar to the top row, status corner (Multiverse's jukebox, toggle and
  recall buttons, the addon icons) to a shelf under the touch status, the FTL_BUTTON drawing at the shelf's right end,
  12 px short of the boss frame's left edge (x 461 of the block, so Multiverse's speed control stays off the boss
  frame's HULL label), the crew corner under the station buttons (page arrows beside them), the rest (More Info, a
  mod's customLocation button) to a dock above Pause. A piece drawn in several far places, or larger than a button, keeps
  the desktop layout fitted to the canvas.
  The shelf keeps the desktop's sizes relative to each other: one scale for all its pieces (the tallest image fills the
  shelf's 46 px), each one's solid art (pixels at least half opaque, `Texture.solid`, worked out for images up to 256x256 as
  they load) centred on the shelf's middle line, 12 px between neighbours' art (room for two 5 px glows); the FTL_BUTTON
  drawing's art ends at the shelf's right end on the same line. So Multiverse's jukebox (art 32x30, a tab cut flat at the
  top that hangs under the desktop's hull box) and toggle (32x33 inside a glow) sit level and the same size although their
  images' transparent margins differ. The order is the desktop HUD's list (event buttons as Hyperspace keeps them, then the
  Lua drawing). The small grey ship with "TRC" is Multiverse's addon icon for The Renegade Collection, an add-on that is not
  installed (`ADDON_TRC_DISABLED` in `data/events_addon_icon.xml`, drawn by `addon-icon.lua`); a tap shows its info event.
- **Tutorials** on touch. Vanilla plays the iPad lessons (`BrowserTutorialDefinition`, IPAD order and lines): like the iPad
  game it opens the engines box for IPAD_TOOLTIPS and the weapons box for COMBAT_1 and keeps them open (a finger elsewhere
  does not close them), opens the weapons box for INVENTORY_1 and COMBAT_5, closes the boxes at DAMAGE_SYSTEM_1 and after
  INVENTORY_2, and shows the hand only while a lesson waits for its action. The lesson panel is at least 212 high, as the
  desktop's and the iPad game's. CANCEL on the tutorial's map does nothing, as on the iPad (its CANCEL takes no pointer
  there). The back gesture is Escape there too: it leaves the tutorial's map open and, over the ship window, opens the
  pause menu (the desktop rules, [TUTORIAL.md](TUTORIAL.md#comparison-with-the-original-tutorial)). Any text id `<name>` reads `<name>_TOUCH`
  where the files have one (a mod's or the port's touch wording, for any touch layout), else `<name>_IPAD` (the original's own
  iPad lines), unless the language translates `<name>` but not the touch line (`Translator.touchKey`). A script's pointers (`game/TouchPointers.kt`): a `Hyperspace.TutorialArrow` or
  `GL_DrawRectOutline` drawn by Lua HUD drawing over a desktop HUD element the touch HUD knows (crew boxes, top buttons,
  the player ship, the target box, the pieces above) is drawn at that element's touch place, an arrow's tip at most 10 px
  from it, from the side where it covers least of the script's own text boxes (its drawing around a `WindowFrame`; other
  drawing in the same render stage, such as Multiverse's add-on icon, does not move it); over anything else it keeps the fitted
  desktop layout. Lua drawing with a `WindowFrame` (a script's text boxes) keeps the fitted desktop layout and takes
  fingers only on what it drew. `Hyperspace.Mouse.position` and the Lua mouse events give the desktop point of what is
  under the finger (a window's point where the desktop places it), so a script's hover and click areas work.
  Mods whose lines name mouse or keys get the port's own wording as a merge layer over exactly the archive it was written for
  (`mods/TouchPatches.kt`, `assets/touch-patches/`): Multiverse 5.5.1's tutorial, seven lines.
- Names are typed on the system keyboard, which sends single characters; the game slides up to keep the field in view
  (`TouchMode.keyboardFocusY`). The game's view is a text editor only while a name or the debug console takes text, so a
  key from a keyboard Android does not count as physical (adb's, some Bluetooth key pads) never brings the system
  keyboard up over the game (`GameView.editing`). A mouse's left button acts as a finger for the touch HUD; on the screens and windows it
  acts on its press, as on the desktop (`TouchRouter.MOUSE_ID`).

## Testing

- Mod scripts' libraries: `LuaScanTest` (`:mods:test`) and, on the emulator with Hyperspace.ftl and a test mod
  whose script uses `io.open` and `os.execute`: the question before the game starts (sandboxed and unsandboxed
  wording), Don't run back on the launcher, the file in `files/lua-files/<account>/` (`run-as`), a planted symbolic link
  there neither read nor overwritten, the setting's confirmation, real files and `os.execute()` true only for a mod
  allowed with it on, `LUA <a function of the mod's that calls os.exit>` (debug ConsoleReceiver, in flight) and its
  message, Clear and Ask again.
- `./gradlew :savecore:test` (shared vectors), `:mods:test` (merge and MEGA against the website's
  fixtures; with `FTL_MODS_REAL=<folder>` also `RealModsTest`: the merge of real mod sets against the website's, from
  manifests `node tools/mods/merge-manifest.mjs` writes; sets with Lua patch scripts need the device runner below), `:engine:testDebugUnitTest`, `:app:testDebugUnitTest`.
- Emulator: AVD on the android-36 x86_64 image; `adb` installs `app-debug.apk`.
- Multi-touch: real fingers through the input stack on the emulator, [TESTS.md](TESTS.md#android-multi-touch-on-the-emulator).
- One tap acts once, on its own button: `ClickThroughTest`, `TouchTapTest`, and on the emulator from the main menu
  `node tools/android-touch/click-through.mjs --serial <serial> --out <dir> [--shape phone|tablet]`
  ([TESTS.md](TESTS.md#one-click-acts-once)).
- Over capacity on touch: `node tools/android-touch/overcap.mjs --serial <serial> --out <dir> --name <shape> [--multiple]`
  in flight on a new run (`--multiple` for Multiverse): the debug console's get fills augments, cargo and crew, the
  receiver's `overcap` gives the open ship window's boxes (`overcappage` turns the equipment pager); checks one box at a
  time, a tap on the pager's arrow, every crew member's box and dismiss button clear of the over-capacity box, without
  Hyperspace a crew box dragged onto another keeping the order (the crew screen has no reorder; Hyperspace's swaps), a
  crew box carried onto the DISMISSAL box (the iPad's crew screen, without Hyperspace: it lights, and lifted there asks
  to dismiss), and a
  dismiss by taps with the confirmation on the screen; phone and tablet shapes through `wm size` ([TESTS.md](TESTS.md#over-capacity-boxes)).
- Desktop HUD elements on touch: `TouchExtrasTest` (places, the event button restore and the storage crate an older save
  lost, the settled measure, the shelf's alignment, the probe's solid art) and, on the emulator,
  `node tools/android-touch/extras.mjs --serial <serial> --out <dir>` (one finger through `adb input`, no gRPC): in flight on
  a Hyperspace save it adds a made-up mod's two event buttons (debug console `modbutton <name> <location>` or
  `modbutton <name> <x> <y>`), checks their places and that a tap runs each one's click; on Multiverse also the storage crate
  (drawn after the ship button, active exactly out of danger), the shelf's alignment (one scale, the art's middles on one
  line, equal gaps), the speed control and More Info; and on any save that no piece moves over 4 seconds of frames
  (`moves` in `touchstate`: changes of place between drawn frames). `--only-layout` leaves out the taps (combat, after a
  jump). `touchstate` answers longer than logcat's line come in numbered parts, which `device.mjs` joins. `hscmd <command>` runs a Hyperspace console command (`hscmd LUA ...`, `hscmd STORE`).
- Lua patch runtime (a JVM test cannot load the `.so`, so a debug-only `main` runs on the device): lua-cases and L1
  against ftlman's results, parity against the website's runtime and merge (recorded when the vectors are exported),
  security, bombs. After `:mods:modVectors` and installing the debug APK:
  ```
  adb push android/mods/build/mod-vectors.json /data/local/tmp/
  APK=$(adb shell pm path dev.ftl911bob.unofficial | tr -d '\r' | sed s/package://)
  adb shell "CLASSPATH=$APK app_process / ftl.android.app.debug.LuaVectors /data/local/tmp/mod-vectors.json '$APK!/lib/x86_64/libftlmanlua.so' [cases|l1|parity|security|native|bombs|smallstack]"
  ```
  It prints PASS/FAIL per case and a total.
- Haptics: `HapticsTest` (when the power tick fires; every engine moment in the catalogue once; an old settings file and the
  default add no vibration; the settings round trip with kinds; the presets and Custom; the catalogue of kinds: each plays
  on every vibrator, feels different from the others with amplitudes, and has its rhythm or its fallback on an on/off
  motor; with every moment's own kind the vibrator gets each moment's fixed waveform and moments mix by the gate's rules
  (reference copies of both are in the test); a moment's picked kind at its strength; the count rule; the group shortcuts; a
  settings file without kinds, and this build's file as a reader without kinds reads and rewrites it; Off sends nothing; a volley is its knocks, the heavier
  moment wins, the picked kind does not rank a moment, a long kind holds nothing heavier back and does not swallow the
  warning behind it) and, on the emulator, logcat's
  `FTL-Haptic` lines (debug builds log `play kind=<number> <moment> ... feel=<kind> <plan>`, `sample ...` for Settings,
  `skip ...: off`, `wait ...`, `drop ...: a heavier one is playing`; `adb shell dumpsys vibrator_manager` lists what the vibrator played). Adb receiver: `haptic <number>
  [amount]` reports a moment to the running game as the engine does, `hapticset strength <S>` / `preset
  touch|light|combat|full` / `level <moment> <S>` / `kind <moment> <kind>|own` set Settings > Haptics (from the next game started), `power` logs each
  system's power and the free reactor power, `ion <system> <units>` ionises the named one (through adb this replaces the in-game
  console's `ion <amount>`, which ionises a random system), `hapticdevice
  PRIMITIVES|AMPLITUDE|ON_OFF|NONE|auto` pretends a weaker vibrator for the setting's texts.
- Sound that recovers: `AudioMixerTest` (a freed sound keeps its id and plays again; music is freed before
  effects and playing sounds never; a failed decode is tried again, with waits; out of memory empties the cache and tries
  once more; a missing file; music waits and retries by itself; a decode that never ends holds no voice; a dead output is
  opened again; paused holds and muted plays on; a source that cannot be mixed ends alone; a game's end), `WavTest` (the
  WAV reader). On the emulator:
  `audiocache 8`, a few jumps, then `audio` (freed and decodedAgain above 0) and `audiostate <path>`.
- Sign out: `SignOutTest` (the unsynced line's rule, the words equal `web/sign-out.mjs`'s); the dialog on the emulator through
  `uiautomator` taps on Sign out, Cancel and Sign out.
- Save questions: `SaveWordsTest` (every word equal to `web/save-words.mjs`'s, the list line and stock ship names equal to
  `web/saves-ui.mjs`'s); on the emulator against a local server container (`adb reverse`), the flows of deleting, deleted
  elsewhere, a refused upload and registration ([TESTS.md](TESTS.md#saves-on-both-platforms)).
- More Info: `MoreInfoTest` (the mode reaches the options at the next flight frame only; the hold) and, on the emulator,
  `node tools/android-touch/moreinfo.mjs --serial <serial> --out <dir> [--shape phone|tablet]` in flight on a Hyperspace
  save without an enemy: the button's place and toggle, a held finger on an own crew member and on a boarder it adds
  (powers on and off), the weapon slots' drawer texts and the cooldown numbers (`touchstate`: `moreInfo`,
  `moreInfoApplied`, `crewHold`, `crew`, `weaponTips`, `cooldownNumbers`). The tablet shape needs
  `adb shell wm size 1536x2048` and a restart of the run first.
- Magnifier: `MagnifierTest` (when it shows: never for a quick tap, after the hold or a move, once per hold for its haptic;
  only the first finger; where it sits and what it shows; off by default and absent when off). On the emulator: debug
  builds log `FTL-Magnifier shown at ...` with the haptic's `FTL-Haptic` line; `adb shell input motionevent DOWN|MOVE|UP x y`
  holds a finger for screenshots.
- Pinch to zoom: `ZoomTest` (off by default and absent when off; a tap, a hold and a drag reach the game with their own
  places and times, later fingers too; a second finger while the first is held back is a pinch the game never sees; the
  zoom's limits, snap and two-finger taps; the point under a finger and what is copied; the renderer's mapping equal to
  the unzoomed one when off or at 1x; the minimap's place, sizes, map, bar, 1x and switch; cancels). On the emulator with
  gRPC fingers: `node tools/android-touch/zoom.mjs --serial <serial> --grpc <port> --out <dir> [--off]` ([TESTS.md](TESTS.md#android-multi-touch-on-the-emulator)).
- Tutorial pointers: `TouchPointersTest` (an arrow's element, its place and side, moved off the desktop's side only by a
  text box; an outline over one element or several;
  the `_TOUCH` / `_IPAD` rule; the touch layers' archives) and, on the emulator in Multiverse's tutorial,
  `node tools/android-touch/tutorial.mjs --serial <serial> --out <dir> [--fight] [--only lesson,lesson]`: starts each lesson with pointers through
  the debug console and checks every arrow's tip is within 10 px of its element's touch place and every outline on it
  (`pointers` in `touchstate`: kind, desktop and canvas places, the element). `touchstate` also has `tutorial` (the vanilla
  lesson, whether Continue shows), `crewOrder` and `crewHeld`. Crew reorder:
  `node tools/android-touch/reorder.mjs --serial <serial> --out <dir>` on a Hyperspace run with three crew.
- Status bar and keys: `TouchStatusTest` (the hull colour's steps, vanilla and Hyperspace) and, on the emulator,
  `node tools/android-touch/hud.mjs --serial <serial> --out <dir>` from any screen of a vanilla or Hyperspace save (it
  starts a new run): keys through `adb input` reach the game (Space pauses and resumes, 1 answers the start event) with
  the system keyboard staying down; a finger down on empty space slid onto the first crew box selects; the hull,
  shields and intruders warnings run at their places with their lines (`warnings` in `touchstate`).
- Power drag past eight levels: `TouchPowerDragTest` (the iPad's step up to eight; past eight the finger on the drawn bar,
  up and down, on every count to 20 with and without pairs).
- Updates: `UpdateCheckTest` (versions: equal, newer, older, `v`, `2.0` against `2.0.0`, junk; once a day, failures
  included; Not now per version; the ETag and a 304; the setting off makes no request; only an APK with a GitHub page). On
  the emulator, against `tools/android-update/stub.py`: [TESTS.md](TESTS.md#android-update-check).
- Settings on the emulator: icons, Random, files and the log are driven by the adb receiver too: `appicon NN`, `iconrandom on|off`, `iconhome <package>|clear` (pretend another home app), `iconrefused on|off`, `crash-main`, `crash-thread`, `crash-native`, `logspam N`. `am crash` works in release builds. `monkey -p <package> -c android.intent.category.LAUNCHER 1` opens the app whatever the launcher entry's name.
- Debug console from adb (debug builds): `adb shell am broadcast -n dev.ftl911bob.unofficial/ftl.android.app.debug.ConsoleReceiver --es cmd "'STORE'"`; the same commands as the in-game console ([CONSOLE.md](CONSOLE.md)), plus the receiver's own commands named
  on this page, which take precedence. Its extras for the weapon bars: `weaponpower <slot>`, `weaponcharge <slot> <fraction>`, `touchweapons` (opens the
  touch weapon column); `reload` saves and loads the run as Continue does.
- The in-game console (release builds too): Settings > Advanced, **Debug console** (off by default, from the next game started)
  puts a floating `>_` button over a run; a tap opens the console with the keyboard, a drag moves the button (kept for the next
  start, clamped to the screen). `ConsoleTest` checks the place arithmetic; the emulator check is in [TESTS.md](TESTS.md#debug-console).
- Hyperspace Lua bridge under ASan on the emulator: [tools/hs-lua-fuzz](../tools/hs-lua-fuzz/README.md).
