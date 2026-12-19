# Launcher tests and benchmarks

## Mod sets: vanilla, F2, F3

Modes and checks name the game data they run on: **vanilla** (also `van`) is the game without mods,
**F2** is Hyperspace 1.23.2 alone, and **F3** is Hyperspace 1.23.2 with Multiverse 5.5.1 (their merged data).

## The launcher and the Tests page

`LAUNCHER_SKIP_FPS_CHECK=1` skips the launcher's measured FPS/throughput bounds: the runner prints `SKIP` for
them and still checks benchmark completion, the selected limit, callback accounting, cancellation and save
preservation. Without the flag the FPS bounds apply.

The Tests page stores verified boot resources and requested audio in a private,
origin-local browser cache, reused across suites, runs and page reloads. Each engine run
first retrieves a fresh authorized manifest; cached resources do not enable an
offline launch or bypass login. The manifest's `bootHash` identifies the actual
bundle (including engine resources), separately from DAT/save compatibility.
Obsolete resources are pruned and audio downloads stay lazy. Browser storage
failures fall back to network loading. Loading remains outside benchmark timing.
A normal game launch does not use this cache. Disposable automated browser jobs keep fresh
profiles and do not share this cache between jobs. Clearing the site's data in the browser
removes the resource cache.

`node tests/resource-cache.mjs` verifies invalidation, retries, integrity, storage
failures and independent audio buffers. The packaged menu group additionally
runs `resource-cache-ui.mjs` in Chromium and Firefox: HTTP caching is disabled
to prove Cache Storage reuse across real suites, benchmark runs and reloads, with
unchanged cloud progress and a real logout check. `MENU_BROWSERS=Firefox` (or
`Chromium`) also selects a targeted cache UI check on a disposable fixture.
Packaged Firefox cache checks use a fixed temporary quota so the fixture's small
tmpfs can exercise bundle reuse. The physical filesystem limit still applies;
storage-failure fallback has separate coverage. This preference affects only the
disposable automated browser, not visitors' browser settings.

The **Tests** page is in the website navigation for signed-in users. It is part of the normal Docker application,
including Production. A disabled account or one awaiting password rotation cannot run it.

For External users, engine checks and benchmarks need a matching `ftl.dat` in
**Local game files**. Until then, the preview shows an upload
prompt and engine Run controls are disabled. Browser modules and **Check browser
rate** remain available without game files. A cached matching file restores engine
controls; removing, replacing or losing it updates the requirement. Failed startup
shows the error in the preview instead of leaving a Loading message behind.

`tests/diagnostics-assets-ui.mjs` covers these states in Chromium and Firefox
and is included in the packaged Menus group. Cached readiness/eviction uses small
metadata fixtures; with `FTL_DAT_PATH` set to a matching file the test also
imports, reloads and removes that file. Tests never upload game files to the server.
Only administrators see or request server integration jobs. Normal and External
user accounts receive browser tests and benchmarks; **All tests** means all
checks available to that account. External users choose a matching local DAT
and use the browser asset provider described in [website and accounts](WEBSITE.md).
They do not request the private server manifest, boot bundle or audio.

The packaged Security group runs deterministic .NET session/export/proxy/XML/path,
profile-merge and save-migration regressions and HTTP cookie/save/lock tests against
fresh disposable fixtures (`saves-v2.mjs` covers the save API; its fixture lowers the
account storage limit with `FTL_SAVE_BYTES_LIMIT`, honoured only in Development).
See [security hardening](SECURITY_HARDENING.md) for the tested behavior and limits.
Server-job starts allow five requests per account per five minutes; a single
active job limit also applies.

- **Quick checks** selects ten focused engine probes, the seed-35 combat/map
  regression, original audio playback and the shared browser module tests.
- **All tests** selects every engine matrix and, for administrators, the packaged
  server/browser integration checks. Accelerated campaign fixtures use invulnerability and
  shortcuts, so their victories are not played ones.
- **Benchmark** measures three flagship phases in the current browser on the
  current PC, 5, 10 or 30 seconds per phase, with a drawing limit or Unlimited.
  Each phase warms up for two seconds. The choice affects only the temporary
  benchmark profile. The timing holds only while the page is visible.

The page's engine runs set `window.ftlTestRuns` (read by `LanguageJs`) so they start at the main menu: a player's
browser has no `navigator.webdriver` and would otherwise open the first-start language list, which stops **Menu & jump
warnings** and fails the main-menu check of **Tutorial isolation**. Playwright sets `navigator.webdriver`, so
`tests/diagnostics-ui.mjs` hides it to run as a player's browser does. A case's error is the exception's message or,
without one, its text; both probes name the state they found.

Between two categories the page shows its loading screen over the preview for one second before the next engine starts
(not between the cases of a category, such as encounters). The results pane and the case details are resized by their
bottom right corner; the case list keeps at least 8rem (about four rows) when the details are open.

- **Browser modules** also run the save sync rules (`web/self-tests-saves.mjs`, shared with `tests/saves-client.mjs`:
  the page's own `savecore.js` over an in-memory device store and account), the mod merge against ftlman's answers and
  the ftlman Lua patch scripts (`web/self-tests-mods.mjs`, shared with `tests/mods-merge.mjs`; the fixtures are served
  as `/web/test-vectors/mods/`). Nothing touches the browser's saves, account, mod library or storage.
- **Hyperspace core / gameplay** and **Multiverse core, weapons & drones, systems, crew, hazards, Lua, gameplay** run when
  this browser's mod library holds the catalogue preset's files (Hyperspace 1.23.2; Hyperspace plus both Multiverse
  files), found by SHA-256; nothing is downloaded or added. Without them they are disabled with a note and left out of
  All tests. The merge is the Play page's (`prepareModdedLaunch`, its cache included). Core is `hsCoreProbe` (the loader rules of
  [mods](MODS.md#what-the-loaders-accept) on names of its own, the hyperspace.xml errors of [HYPERSPACE.md](HYPERSPACE.md) (also `HsConfigErrorsTest`, Android), the Hyperspace on/off gate (`HS.active`) and saves; with Multiverse also its `hyperspace.xml` values), weapons/systems/crew/hazards the parts of `tests/hs-weapons.mjs`,
  `hs-systems.mjs`, `hs-crewui.mjs` and `hs-wp1.mjs` that need nothing but the mod files, Lua `hsLuaProbe`, and gameplay
  the vanilla probes again on the mod's data, each on a fresh engine. In an
  automated run, a mod session preloaded into the page (`window.ftlModSession`) stands for the library.
  Each engine the page starts gets its own Lua runtime (`hs-lua.mjs` keeps one per page, bound to the engine it was
  made with), so a later engine's scripts never reach a stopped one and earlier engines are freed. Multiverse core checks the profile and the mod set, not
  the run round trip, which holds the page for minutes on Multiverse (`tests/hs-core.mjs` with `HS_EXPECT=mv` has it).

The checkboxes make a custom selection. Run starts the selection; Stop cancels
between synchronous engine cases and immediately interrupts an active benchmark
or server job. The desktop workspace has separate configuration, engine preview
and result panes. Cases, Benchmark and Activity tabs own their scrolling; completed
cases do not move the preview. Needs attention shows running/failed/stopped cases;
All cases and Passed reveal successful checks. Selecting a case shows its full
output. Activity has phase markers and optional follow scrolling. Display output is
bounded; the available full case/server reports remain exportable.
Export report downloads JSON containing build/browser information,
case outputs, starting engine snapshots/RNG identifiers, benchmark samples and
the available server report. A stopped or failed run is labelled explicitly.
Benchmark tables show the selected drawing limit, game FPS and independently
sampled browser callbacks/s. **Check browser rate** runs a lightweight 3-second
callback measurement without the engine; Stop and hiding the tab cancel it.
Repeated timing samples are included in exports. See [performance](PERFORMANCE.md)
for interpreting refresh limits and Firefox and mixed-refresh monitors.

Local engine probes execute synchronously on the browser's main thread. The
runner yields between cases, but a long case blocks page rendering and input,
including Stop, until it returns; that does not mean all CPU cores are occupied.
Benchmarks yield through animation frames, and packaged integration suites run
in separate processes while this page polls their progress asynchronously.

`tests/diagnostics-ui.mjs` is included in the normal packaged menus group. It runs
137 actual encounters in Chromium and Firefox, checks unchanged preview/page bounds
during execution, result filters/details, keyboard tabs, bounded activity, error
visibility, JSON exports, Stop/visibility cancellation and 320px layouts. Its
deliberate server failure uses intercepted fixture responses; ordinary server
security/cancellation/reload tests remain in `tests/launcher.mjs`. Firefox's
Unlimited flagship phases compare actual drawings with supplied callbacks.
These checks do not assert input responsiveness within a long synchronous probe.

Tests create temporary engine runs and profiles with a repeatable scenario seed.
They do not write account saves. Opening Tests from an
active flight first pauses and synchronizes that flight. A blocked save prevents
navigation until recovery. Original game saves are not involved.

The Run statistics check covers native score/history restoration and five crew
records: completed repairs, combat kills, piloted evasions, survived jumps and
first-earned skill milestones. It exercises actual repair/combat actions,
ownership, ties/renames, cloning/retraining, full counter XML restoration,
unknown older history and profile idempotence. Run/lifetime cases include initial
and recruited crew, actual clone-queue completion after restoration, teleporting,
enemy/intruder exclusions, unique visits, abandoned/new/completed runs, four
record maxima, sector persistence and five overall/four layout high scores.
Ordinary breach/fire completion does not gain a system repair credit. All nine
original crew portrait variants render without changing progression or RNG.
Mixed-mode checks show AE-only scores and unlocked layouts after choosing vanilla
without changing that preference or gameplay content. Browser menu checks use
populated panels, independent score/statistics tabs and a nested ship list;
visible Back/Close preserves fullscreen and navigation leaves progression intact.
`MENU_BROWSERS=Chromium` or `Firefox` runs a targeted menu
check; the default runs both. Failure output captures engine/page status
and a local screenshot.

The Achievements check includes destruction predicates, per-weapon volley counts,
pending-shot/mid-burst/active-beam save restoration, self-targeted bombs and
encounter resets. It also covers failed dodge streaks, single-cloak damage,
strictly timed beam room coverage, single-beam crew kills, Crystal shard impacts
and invasion victories. Crew cases cover the native boarding goal/sabotage
boundary, pawn identity and power toggles, arrival hull/crew/death snapshots,
clones, drone deaths, pending death animations, burning combat/fire kills and
home/family/unknown-history exclusions. Positive/negative and saved-history cases
include the zero-time projectile restoration case. `tests/baseline.mjs` can run focused isolated checks with
`BASELINE_ORIGIN=http://localhost:8084`, `BASELINE_MODES=achievements` and
`BASELINE_BROWSER=chromium` or `firefox`. Chromium is the
default.

**Tutorial data** loads all 33 original PC steps from the original's DAT, their
localized instructions, 14 manual continuation rules and 19 action gates, and
the PC/shared highlight arrows. It excludes iPad-only steps/arrows and verifies
that loading the script changes neither ordinary run/profile/mode nor simulation
RNG. The check is available individually and in All tests. It verifies
data coverage, not playing the tutorial or isolating a live tutorial simulation.

**Tutorial isolation** uses temporary tutorial simulations in both ordinary AE
modes. Existing Continue saves survive save/delete/quit attempts, temporary
earnings, settings changes, combat restoration and restart. Profile identity,
normal Games played, RNG and AE mode are restored; repeated exit, missing
blueprint initialization and shutdown exercise cleanup. Held input is released
on exit. The test is separate from Tutorial data, included in All tests and the
packaged engine runner. Instruction flow is tested separately.

**Tutorial gates** traverses the controller's 33 states using native reference
conditions: fifteen automatic gates, four conditions that latch Continue, and
fourteen initially manual steps. Wrong actions and premature Continue are
rejected; equipment/upgrade acceptance and single completion are checked. It
does not exercise a gameplay adapter or instruction UI.

**Tutorial actions** checks the live gameplay adapter.
It covers native map/ship opening permissions across all 33 steps, premature
hotkeys, actual toolbar clicks, disabled-button hit consumption and opening at
the permitted lessons. The instruction fixture opens windows before advancing
to their explanations, preserving native restrictions on already-open windows.
It uses normal crew orders/repair, airlock opening/fire extinction, map and ship
windows, explicit pause, actual weapon firing, combat restoration and pending
upgrade/Undo actions. It checks wrong actions, cargo versus equipped weapons,
modal/console focus and Accept/Escape restrictions, while protecting ordinary
profile/run/RNG. Fixture setup supplies encounters/items; original setup and
instruction rendering are not covered. It is included in All tests and the
normal packaged engine runner.

**Tutorial instructions** renders all 33 panels and original arrows with explicit
controller observations. It checks Continue/Exit, modal priority, captured pointer
press/drag/release across combat reload, tutorial tab locking, tooltip/cursor
priority and unchanged simulation/RNG. Exit/completion cannot publish a save in
the tutorial frame; pending ordinary changes still save on the next normal frame.
The normal build includes the check individually and in All tests. The native triangular 0.75-second arrow/power pulse is covered, including
slot selection, missing-slot safety and render/RNG behavior. Instructions
use the native 11Bold/12px baseline/20px line-spacing mapping. The game's own text
for every panel is checked against wrapping width 308 and the separate Exit row.
Continue has the native 170×32 hitbox, separate glow and HL2 font mapping. Browser
menu tests run overlay/Exit and the normal-mechanics traversal in fullscreen,
checking fullscreen retention and unchanged ordinary progress in all browsers.

**Tutorial setup** tests the four non-event entry effects in the normal
build, individually and in All tests. Engine power drops on entering its lesson;
engine-room damage includes the native hull/system/crew contribution; localized
male/female humans start in room 1 without career recruitment; fire attempts use
random tiles with replacement. The check uses actual crew repair and airlock
venting. Repeated updates, replacement saves, restart, unsupported IDs and stale/
ordinary simulations cover idempotence and isolation. Exact save comparisons
settle the same zero-time ship update that loading performs. Encounter/event setup has its own check below.

**Tutorial encounters** checks the native starting/filler events, an actual map
jump/arrival, once-only missile delivery deferred behind other windows, ammunition
replenishment, both pirate reward routes and restoration without duplicate grants.
Its encounter setup is made by the check, not played.

**Tutorial traversal** follows all 33 lessons with normal time-stepped mechanics:
real repairs and airlock venting, FTL charging/map jump, an enemy laser volley,
ordinary player weapons/rewards, equipment drag and paid upgrades. No direct grants,
forced deaths, fabricated controller facts, invulnerability or charge overrides are
used. Final press/release returns to the menu without clicking through; ordinary
profile/run/RNG/mode are restored. **Tutorial encounters** and **Tutorial traversal** run on their own, in All tests
and in the packaged engine runner.

The Desktop input check also verifies that damage rendering at 30/60/120/240 FPS
does not consume simulation RNG or alter serialized gameplay state. Screen shake
has a separate cosmetic random source, so gameplay RNG does not depend on drawing
frequency.

## Saves on both platforms

The save questions and the list line are one text on the website and in the Android launcher: `web/save-words.mjs` and
`SaveWords.kt`, compared by `SaveWordsTest` (Android unit tests, also the stock ship names and the list line of
`web/saves-ui.mjs`). The website's flows run in `saves-client.mjs` (unit), `saves-browser.mjs` and `mods-browser.mjs`
(menus; the latter also checks that a recovery snapshot downloads as a schema 3 backup with its profile), the server's in
`saves-v2.mjs` (security). The launcher's flows are checked on the emulator against a disposable local server container
(`docker run -p 127.0.0.1:8097:8080 -e ASPNETCORE_ENVIRONMENT=Development -e PUBLIC_ORIGIN=http://localhost:8097 ...`,
`adb reverse tcp:8097 tcp:8097`, server address `http://localhost:8097` in the debug build) with a second API client as
the other device (log in, list, delete, lock, fill the account): Create an account, a save deleted elsewhere with unsynced
progress (Upload again), Delete while another device holds the lock (Delete anyway), Delete offline (nothing deleted), and a
new save the full account refuses ("Not synced: ...").

## Saves from the original game

`tests/native-import.mjs` (in the image: `NATIVE_DIR=/native NATIVE_EXPECT=/native/expect.json node
/app/tests/native-import.mjs`, the files mounted read-only at `/native`; on vanilla, F2 or F3 by the mod session loaded): Saves > Import from FTL (the guide, refusals of
garbage and truncated files, the found files, the setup they ask for, the new save, the missing mods of a modded one), without
mods the save played through Continue and saved in the engine's format, then for every original save given
(`nativeImportProbe`) the converted run and the run saved from it and loaded again against what the original saved: ship,
name, hull, fuel, missiles, drone parts, scrap, sector, beacons, crew (name, race, health), systems, weapons, drones,
augments, cargo, and the profile's layouts, achievements, scores and games; for a save left mid-fight also each
weapon's charge of both ships (`charges`, `enemyCharges`, the fraction of its charge time, within 0.01), and for a save
made at the start beacon after 22 s of charge the artillery's (`artilleryCharges`, 0.445).

The test needs saves of the original game (vanilla, Hyperspace or Multiverse, each left by Save and Quit) in
`NATIVE_DIR`, with `expect.json` (`NATIVE_EXPECT`) listing what the original saved. `NATIVE_SAVES=<dir> ./gradlew
:savecore:test` identifies and checks every original file below `<dir>`.

## Saves and Continue (engine)

The gameplay-parity mode (vanilla, F2, F3) saves and loads live games, one state at a time. `GameplayParityShell6Checks`
compares a digest of the live objects before and after (idle, an open event box, combat with shots in flight, fires,
breaches, boarders, drones, hacking, mind control, cloak, the ASB between two shots, a jump in progress: every save
completes it). `GameplaySavePsS2Checks`: an enemy saved mid-escape and mid-`<instantEscape>` goes on
leaving, an event box opening autosaves (and the box a load brings back does not), a crew member mid-teleport arrives,
a shot charged and aimed while paused leaves, an artillery burst saved between two shots finishes, two saves in a row
are one save and draw nothing, a save made while the ship breaks up ends in the game over, a save naming a missing
augment, weapon and crew race loads without them and lists them, a sun's and a pulsar's timers come back as saved,
and (Hyperspace) a projectile's custom damage comes back by its weapon's name. The clone queue is in the progress mode (`BrowserRunStatisticsDiagnostics`), a volley and a
beam at a destroyed ship in `GameplaySave8Checks`, Hyperspace runs (F2 and F3) reloaded at every beacon.
`GameplaySaveDroneBodyChecks` (a run never names a drone body it does not hold): the enemy's boarding drone
(Multiverse: Battle Mk II, `BATTLETOG2_BOARDER`) aboard and fought when its ship is destroyed or jumps away is saved
on that frame (the event box's autosave) and loaded: the body is not in the run and its fighter has no target, as in
the game going on; a body whose ship is still here keeps its fight over a reload; a run of revision 2 naming a fight
target it does not hold loads with the target dropped (migration 3). `SaveMigrationsTest` (Android) has the loader's
rule and migration 3 on their own.
`GameplaySaveRefsChecks` (every object a save refers to, `Temporal.saveSystem`'s included, is one the run holds): a fight ends three ways
(destroyed; escaped; crew killed, then destroyed) and the run is saved on every frame until 40 frames after the ship
went, then the save after it went and the last one load and step. The player aims at it: a temporal dilation on one of
its rooms (where a player ship lists the system, Multiverse; it runs on after a destroyed ship went, ends at an
escape's JumpLeave, and loads off and locked), and (Lanius B) a landed hacking probe pulsing, mind control on its
crew, a teleport ordered to its rooms every frame, a boarding pod launched as the end starts, a bomb fired at its rooms
every frame. And a crew member still leaving for the enemy when the location changes at once (a jump settled by save and
close): it is lost between ships in play and after a reload of the run saved meanwhile.

As in the original: Continue of a mid-fight save goes on with the fight, an event box opened after Continue autosaves
(`continue.sav` holds the event), and Continue without one writes no save (the load deletes the file).

## Crash run (engine mode `crash-sweep`)

`crash-sweep` (vanilla, F2 and F3; `BrowserCrashSweepDiagnostics`, one
case per record, a fresh engine after a failed one; `?crashsweep=<from>,<count>` runs a slice) plays seeded fights
through the transitions that end what another object points at, and fails on any exception in a frame, a drawing, a
save or a load, on a load of this build's own save that needed a repair (`loadDroppedRefs`, migration lines), and with
Hyperspace on any engine error a Lua call met (`HsLua.engineErrorKeys`). A case: a player ship (the hangar's layouts in
a fixed shuffle; with Hyperspace also every player ship that lists the temporal system) gets every system its layout
has room for (the console's SYS), GOD power, three weapons, three drones, two augments and two more crew; an enemy (any
ship spec, seeded) gets the systems it has room for, boarding, combat and defence drones and full power. The fight: the
player's weapons at its rooms, drones out, its crew teleported over, hacking, mind control, temporal and cloak at the
enemy, an event's boarders, the enemy's own active systems at the player, and a random-action phase (power, aims,
drones on and off, crew moves, kills on both sides, dismissals, fires, breaches, system damage and ion, a weapon to the
hold, an event's `<remove>`, new equipment, the pointer over and clicking the screen, the touch layout's taps on every
third case, shifted each round so every ending meets both input routes). 45 cases in vanilla, 27 with Hyperspace (five
and three rounds of the nine endings). Then one ending per case in turn: the enemy destroyed (DELETE), its crew killed, its surrender, its
escape, its instant escape, the player jumping away mid-fight, a sector change mid-fight, the player's ship destroyed,
or the fight going on to the end. After it the run goes on, leaves the beacon and comes back to it. Every change of the
coarse state (beacon, enemy and its hostility, jumps, boxes, crew and drone bodies per ship and side, mind control,
external drones, systems and hacks, hacking, cloak, temporal, clone queue; and every 240 frames) saves through
`MainGame.writeRunSave` (as the autosave does) and loads the run, and the case goes on with the loaded game. The frame
is `BrowserEngine.step` and `render`, so Hyperspace's Lua loops run too. Its finds are held by `gameplay-parity`'s
`GameplayCrashSweepChecks`.

`gameplay-parity`'s `GameplayCrashSweepChecks` (vanilla, F2, F3): `teleportAtCloaked*` commands a teleport at
a cloaked enemy, which then escapes or is destroyed: the command is dropped (CombatControl::GetTeleportationCommand
0x57f370 waits only for the current target's cloak; CombatControl::Clear 0x57d2c0 drops the target) and the run saves
and loads (a command left waiting on the gone ship's cloak would make every save throw "Unregistered object (Ship)").
`podAtEscapedShip` and `podAtCrewKilledShip` launch the player's boarding pod (still in the player's space) as the enemy
escapes or its crew dies: in the frame the fight ends the pod is in no projectile list, and the run saves and loads
(a pod still listed would make the save write the drone with neither pod nor body, which the load cannot read;
BoarderPodDrone::SaveState 0x420a70, ShipManager::SetTarget 0x4a2b30).

`gameplay-parity`'s `GameplayR27UnitsChecks` (vanilla, F2, F3; every check runs and the failures
are listed together): crew that cannot man take no station and walk nowhere (HS PrioritizeTask prices manning 1001
without CanMan); a boarder problem goes to the enemy's crew member that cannot fight while its guard keeps its station
(CrewAI::AttemptToAssign asks no CanFight); a rock throws within 16 updates of half its shoot strip's time (its strip
stops on its end for one update, Animation::Update, so frame 3 comes every pass); a crew member killed by Lua
`Kill(true)` is not ready to clone and stays out of the clone queue (CrewMember::Kill clears clone_ready; F2/F3 only);
an enemy's boarding pod of a blueprint with `<speed>50</speed>` flies at 800 px/s, the blueprint's speed times 16 as
every space drone, not the vanilla pods' 18; and (F3) the enemy's Multiverse Manager Drone
(MANNING_ENEMY, race bonusPower 1), powered in the drone room, gives the drone system one bonus bar (HS ShipManager::OnLoop
counts crew drones' BONUS_POWER: deployed, the drone system's effective power is 1); a boarder
killed breaking a door aboard the enemy waits in the player's clone bay with no door in the save, and a save that names a
door past the clone bay ship's doors for it loads (an enemy intruder queued in the Free Mantis clone bay); and (F3) the Manager Drone, its one bar covered by its
own body's bonus, switches off and stays off (DroneSystem::DePowerDrone succeeds, UpdateBonusPower powers again only a
drone still covered, and the body's bonus ends with its drone; also the DIRECTOR drone).

`gameplay-parity`'s `GameplayR28LangChecks` (vanilla, F2, F3): event texts follow a language chosen after the game content was read, as the first-start language list of a new install, the options and the console's LANG do (`LanguageSwitch`). Switched to zh-Hans, every event, nested event, choice and text-list text with an id in the data, the events of a sector created before the switch, the beacons of a new run and of two later sectors, and after a save and Continue the restored sector and a new one must read the language's text (the translator's, English where the language has none); vanilla's ESCORT_BEACON choice box shows its text and choices in Chinese; switched back, English again. The original looks an event's and its choices' text ids up when it makes the box (WorldManager::CreateChoiceBox 0x616680, TextString::GetText 0x77a7d0), not once with the content; the failure lists the count and the first ids per stage.

## Every crew race and drone (engine mode `unit-sweep`)

`unit-sweep` (vanilla, F2 and F3, the last in two halves; `BrowserUnitSweepDiagnostics`,
one case per record, a fresh engine after a failed one; `?unitsweep=<from>,<count>` runs a slice, and the runner's
`BASELINE_UNITSWEEP_BATCH` / `BASELINE_UNITSWEEP_RANGE` ("first,end" case indices) run a range in slices on fresh
pages; a `TEST unit sweep i/n` console line per case) puts every crew race (every
crew blueprint and, with Hyperspace, every `<race>` of hyperspace.xml) and every drone blueprint of the loaded data
through what it can meet, with a save (`MainGame.writeRunSave`) and a load of the run after every step; the case goes
on with the loaded game. The player's ship keeps one of its own crew (healed every frame, so a case never loses the
ship) and the player's hull stays whole. Crew cases (seven races each, so the crew stays at the limit of 8: over it the
game holds the dismissal window open and nothing moves): each race on the player's ship, on the enemy's ship and as an
intruder; every frame of every strip it can play (walk, type, shoot, fire in four directions, repair, punch, teleport,
death, portrait) cut from its sheet; its store tile and info box and its crew box drawn; then walk, man a system,
repair, fire, breach, suffocation, a fight with the intruders, a teleport to the enemy and back and the teleporter's
send, mind control both ways, a transform to the next race and back (Hyperspace), death with the clone bay (one
replaces the start ship's medbay, repaired and powered before the step, as an unpowered bay lets its queue die after
3 s; each clone's wait is cut to its last tenth; a crew member already dead before the step is noted, not failed), death without, dismissal. Crew a power or
a death effect spawns over the crew limit are dismissed, as a player would in the window the original opens too. Drone cases (three blueprints, four with Hyperspace): equipped in the player's slots and the
enemy's, store tile and info box; deploy, an ion hit on the drone system, power back, destroyed, depowered once rebuilt (10 s), a jump away
with the drones out, a new enemy at the next beacon. Fails on any exception in a frame, a drawing, a save or a load,
a load of this build's own save that needed a repair, a Lua engine error, NaN or infinite health or position, negative
health, a window other than an event box holding the game paused, a crew member whose race is no crew blueprint or Hyperspace race, an empty crew name, a walk goal on
the other ship than the crew member stands on, a Hyperspace crew limit that does not count each crew member's
CREW_SLOTS (noSlot crew none), a strip frame outside its sheet, a drone with an unknown weapon blueprint, or a crew member dying, teleporting or being cloned for over 16 s.
Each PASS line lists per item what it did (the actions per step, cloned, teleported, suffocates, a strip it lacks, a
missing sheet image).

The same items are compared with a recorded run of the original: per race the crew stats on the player's ship, the
enemy's and as an intruder, the strips' frame counts and the crew blueprint; per drone its states through the same
steps. A stat compares the number for a number stat, the
bool for a bool stat.

## Every power, boost and augment (engine mode `ability-sweep`)

`ability-sweep` (vanilla, F2 and F3;
`BrowserAbilitySweepDiagnostics`, one record per case, a fresh engine after a failed one; `?abilitysweep=<from>,<count>`
runs a slice) uses every crew power, passive stat boost, stat boost definition and augment of the loaded content in a
fight, and fails on any exception in a frame, a drawing, a save or a load, an engine error a Lua call met, a NaN or
infinite health, stat, cooldown, duration or charge, negative health, a cooldown, duration or charge outside its range,
a living crew member whose race has no crew blueprint, a shown power button with an empty text, a sprite path with no
file or a power animation with no `<anim>` (`InGameState.MISSING_IMAGES`, `CrewPowers.anim`), and a save of this build
that needs repairs or does not bring back every subject's race, side, health and power state. Cases: `races` (with
Hyperspace, twelve races with a power or passive boosts each, on PLAYER_SHIP_MVKESTREL when the content has it): four
copies of the race (player crew at home, an enemy boarder beside it, enemy crew at
home, a player boarder beside it, and a human of each side in each room), cooldowns full, the player's two press their
ready powers through the crew box button and the enemy's are left to the AI; 1.5 s, a save and load, one ending in turn
(none, the enemy escaping, the enemy destroyed, the player jumping away, a sector change), 1.5 s, every temporary
effect ended, then all of them killed and gone within 10 s. `augment powers`: each augment whose stat boosts give a
power, with a crew member of the race it names. `augments`: each augment blueprint on both ships, its
GetAugmentationValue and those of its Hyperspace functions finite, a save and load every tenth (still installed, same
value), then as a hidden augment. `boosts`: each stat boost definition as a timed boost on a crew member of each side,
every stat computed. A save's crew and powers are compared one frame after the load (the stat loop applies the loaded boosts first; health within 5 + 10 %, a cooldown within two frames). A window other than an event box (one an ending opened) is closed and listed in the case's notes. On Multiverse (F3) the whole mode has 30 cases and needs about 3 GB of memory.

## Every ship blueprint and layout (engine mode `ship-sweep`)

`ship-sweep` (vanilla, F2 and F3, the last in shards; `BrowserShipSweepDiagnostics`,
one case per record, a fresh engine after a failed one; `?shipsweep=<from>,<count>` runs a slice, which
`BASELINE_SHIPSWEEP_BATCH` / `BASELINE_SHIPSWEEP_RANGE` set like the encounters' variables) exercises every ship blueprint
of the loaded game, then every hangar layout. As an enemy (all blueprints, sorted by name) the blueprint is an event ship
(`<ship auto_blueprint>`) at a world level and seed of its own against the mode's player ship (the MV Kestrel with
Multiverse, else the Kestrel, in GOD mode); its start is checked, both ships fire and launch drones at each other for three
seconds, the run saves (MainGame.writeRunSave, as the autosave) and loads, and then one ending in turn (destroyed, its crew
killed, its escape) runs to its end with a save and load after it. As the player's ship (every hangar layout and its B/C
layouts) a new run starts, saves and loads, fights a small enemy, jumps to the next beacon and saves and loads again. A
case fails on any exception in a frame, drawing, save or load, on a load of this build's own save that needed repairs,
with Hyperspace on a new engine error inside a Lua call, and on an invalid value of the ship: a hull outside 0..max or a
max of 0, no rooms or an empty one, a system in no room of the ship, below one bar or powered past its level, crew with a
NaN or negative health or in a room of no ship, an unknown weapon or drone. A missing hull image or an unnamed crew member
is a note on the PASS line, not a failure (the original draws nothing there either). The player's own crew below half
health are healed each frame, so a boarding enemy cannot end the run (LOOSE_CREW) before the ending's save; a run is
reused for the next case (up to 40) only without an earlier enemy's boarders aboard (they stay when their ship escapes)
and with all its own crew. With
Multiverse loaded, case 0 is also compared with a recorded run of the original on MV 5.5.1:
system levels and power at creation, crew rooms and sexes, list picks, super shields. `?shipsweeptrace=1` (`BASELINE_SHIPSWEEP_TRACE`) prints
each case's phases and every 50th frame, each loss, ship change, mind control or big hit of an own crew member, why a
run was not reused, and a Lua count hook prints the traceback of a tick that runs 1e6 instructions.

`tests/hs-shipsweep.mjs` writes every blueprint built by
`ShipGenerator.buildShip` with a seed (`shipSweepDump("dump <sector> <seed0> <from> <count>")`) and every hangar layout's
start (`shipSweepDump("start <ship> [steps]")`, `SWEEP_START_FRAMES`: engine steps after the start, so a start can be
read a second into the run), one ship per line.

`SWEEP_RNG=<sector>:<seed>:<name>,...` (`shipSweepDump("rngtrace <sector> <seed> <name>")`) writes `rng-<name>.json`:
that build with every random32 draw of the stream and its JS stack (in terms of the image's `engine.js.map`).

## Engine modes on a modded fixture

Memory: the `reload-handles 30` probe (`hsRuntimeProbe`) loads the same run 30 times on Multiverse data and fails when the
handles Lua holds grow with the loads (they would keep every game behind a Continue alive). The heap after `gc()` inside
that probe is not a leak figure: the probe is one long job of the page, so what waits for the end
of a job (a `WeakRef` read, the queued saves) stays until it returns. A leak figure needs the page to yield between steps.

Replaced runs: the `vanilla` and `ae` modes (every fixture) fail a layout when, after its new game and two loads, the drone
runtime's static per-ship maps still hold a ship of a run that was replaced (`DroneRuntime.otherRunEntries`; such an
entry keeps the replaced run alive, so a paused diagnostics page would grow by a run per probe). The Android unit test `ReplacedRunsTest` checks the same with weak
references and `System.gc()`. The page cannot force a collection itself.

The diagnostics modes also run with Hyperspace (F2) and Hyperspace + Multiverse (F3) data. There they check the rules, not
vanilla's data: `gameplay-parity` holds back its steps that compare with recorded runs of native vanilla (seeds, draw counts,
pools, maps, stores) and reports them as not run, and the rule checks that hold vanilla's numbers or classes follow the
mod's. Native Hyperspace's numbers are held by the `hs-*` suites and the seeded full runs (`hsFullRunProbe`). Multiverse has about 1,600
ship specifications and 342 player ships (`PLAYER_SHIP_*` blueprints and hangar layouts), so
`BASELINE_MODE_TIMEOUT_MS` raises the 180 s limit per mode for `encounters`,
`ae`, `vanilla` and `campaign`. `BASELINE_ENCOUNTER_BATCH=<n>` runs `encounters` in slices on a fresh page and
`BASELINE_ENCOUNTER_RANGE=<first>,<end>` limits it to part of the sorted list; a slice with failures does not stop the next.
`BASELINE_CAMPAIGN=ae` or `vanilla` runs one half of `campaign` (its six AE or six vanilla traversals) on a fresh page,
so the page starts one engine: a second Multiverse engine start in the same page adds another engine's memory, and one
half needs about half the whole mode's; the two halves together have the whole mode's twelve checks.
`BASELINE_JS_FLAGS=<flags>` passes V8 flags to Chromium's pages (`--js-flags`). Multiverse's `gameplay-parity` runs as one long
task, so V8 collects only when its heap is very large: it sizes the heap for the machine, not the container, and the
garbage on top of the page's and GPU process's own memory can exhaust the page's memory and kill it ("Target
crashed"); `--max-old-space-size=2048` keeps it within bounds.
`FTL_NOPIXELS=1` (`tests/lib/nopixels.mjs`) runs the modes without pixels: every WebGL draw and clear is a no-op and
each texture gets 1x1 storage without its image (the engine keeps its own sizes and runs every update and render call),
so Chromium's software GL holds no texture memory and spends no CPU rasterising.
`readPixels` and the game canvas's `toDataURL`/`toBlob` throw then, so a check that reads pixels fails instead of
comparing blanks; `baseline.mjs` leaves it off when a selected mode reads the canvas (`gameplay-parity`:
GameplayParityAssets7/Jump6/PsB4Checks through BrowserPixels) and prints `NOPIXELS on` or `NOPIXELS off: <mode> reads
the canvas`. `FTL_NOPIXELS_FORCE=1` applies it anyway (to show that such a mode then fails).

`gameplay-parity` also runs `GameplayWeapons17Checks` in every mode (vanilla, F2, F3). It covers a weapon armed by touch
that loses its power (ion, damage, or another weapon taking the bar) being disarmed as in WeaponControl::OnLoop, so the next
tap powers it; weapons taking power again after an ion runs out, after a repair and in an ion storm; shots queued while
charging (burst laser, missile, chain laser, beam, by desktop and by touch) firing once charged, also across a reload; ship
unlock popups for ships without a blueprint (none shown), vanilla variants (Lanius A/B, Stealth C, Crystal B) and an
F3 unlock whose icon file is missing (text only); and every vanilla `<ship hostile="false">` event, plus a surrender and a
crew kill, staying neutral and present across a reload. `hs-systems` checks that Lua `IncreasePower(1)` and
`ForceIncreasePower(1)` on shields add a whole step (2 bars from an even total, 1 from an odd one, all or none: four calls
from 0 of 8 give 8, the fifth fails), on the weapons power the first unpowered weapon and on the drones the first drone
(each system's ForceIncreasePower), that a Lua `currentPower.second` write counts
at once for the free reactor bars, that CheckForRepower on engines a bonus bar fills
and a Zoltan filling damaged engines make the reactor bars the player's power, so a repair does not climb, and that a damaged system set whole by a Lua
`healthState.first` write has its power back at the next loop (the per-frame CheckForRepower of `CustomCrew.cpp`'s
ShipManager::OnLoop hook), that the same loop climbs any system to a Lua `lastUserPower` write with
nothing else happening, and that shields a script's ForceDecreasePower took to 0 stay on 0 with one reactor bar free
(the pair is refused and becomes the player's power) and after more bars free up.
`hs-systems` also checks that a Zoltan walking into damaged engines leaves its bar to the reactor
when it walks out; that Lua `CheckMaxPower` only takes power off; that Lua `SetBonusPower(1, 1)` makes the
whole power the player's, so the reactor climbs to it once the bonus is gone; that PowerManager `GetMaxPower` and
`GetAvailablePower` read the cap, loss and pair as they stand and a cap Lua writes limits the next increase at once;
and that a new AI ship's shields keep a
GENERATOR_CREATE_SHIP_POST script's added levels unpowered up to 10 levels and power them over 10 (Hyperspace's
WorldManager::CreateShip hook), with `PowerManager.GetPowerManager(1)` the new ship's in that callback.
`hs-systems` also checks that a Lua `AddDamage` or `PartialDamage` leaves the bars over the new maximum on until the next
loop (AddDamage 0x63ab30 has no CheckMaxPower), that a script's
`bLevelBoostable` on manned engines makes SetBonusPower (0x63b180) count the manning bar, so the reactor climbs to the
level, and Lua `GetEffectivePower` (0x63b750) count it too, and that an AI ship with
WEAPON_PREIGNITE loaded by a hostile="false" event keeps the weapons Hyperspace's CreateShip hook powered and charged,
with a GENERATOR_CREATE_SHIP_POST script seeing them in `WeaponSystem.weapons` and only the 0-power ION_INSTANT already
on, from the ShipManager::OnLoop that ends OnInit (0x4b1bf0) (`<enemyPreigniterFix>`). A ship from a
fixed blueprint (CompleteShip::OnInit 0x4081e0 runs the same OnInit) gets that loop too: a SHIP_LOOP script sees it
before `Hyperspace.ships.enemy` is set, with MT_BOSS_SLUG_CHAOS's 0-power ION_INSTANT and BEAM_FIRE_INSTANT on and its
other weapons off (`hs-systems-fixedloop`).

`GameplayWeaponBarChecks` (also in `gameplay-parity`) checks the weapon charge bars against the original's box frame:
fully charged weapons of three charge times, unmanned and manned, have bars of `33 * cooldown / the longest cooldown *
cooldown modifier` pixels on desktop and in the touch slot (22 instead of 33 in the closed touch column, as the iPad's
icon view draws it), the touch frame is as tall as that bar (so a full bar fills it), and the bar takes the box's colour unless the weapon is aimed. It also checks that a save and load keep each
weapon's charge, charged state and power, and that weapons charge with no ship at the beacon. The bars of Burst I
(27 px) and Defense Laser (20 px) when manned (Multiverse) are compared with recorded runs of the original.

`gameplay-parity`'s `GameplayParityCombatRulesChecks` and `GameplayParityShipRulesChecks` hold power and ship-interior rules of the original: an ion hit takes shield bars one at a time (an odd bar stays on) and the bars climb
back to the player's choice once the lock ends; damage keeps that choice until the repair, and a repaired climb with one
reactor bar free gets no bar (Shields::ForceIncreasePower 0x630940 takes a pair) and keeps 2; the evasion table by engine
power, with a pilot and on autopilot; the clone bay's jump heal by its level less damage, not ion; an arrival after a
safe beacon ends the ion locks of shields, engines, weapons and piloting; a fire burns out below 11% oxygen in vanilla
(a whole percent) and at 10% under Hyperspace; engines of 4 a Zoltan fills after two bars of damage climb one reactor bar
when repaired and then stop (CheckForRepower1 0x63ac40 makes the reactor bars the player's power, SetBonusPower 0x63b180
raises it to 3), and keep 3 when the Zoltan leaves (vanilla only; Hyperspace's every-frame CheckForRepower is in
`hs-systems`); a Zoltan standing on top of engines' 2 reactor bars leaves its bar to the reactor when it walks out, and
one on top of the shields' 2 does not (SetBonusPower, ShipSystem::OnLoop's CheckForRepower1 and Shields::OnLoop
0x6342b0; vanilla and F3). `hs-systems` checks that a hacking pulse keeps the temporal system from
starting and that a target ship at hull 0 keeps its dilation. Power, health, locks and evasion in the same cases are
compared with recorded runs of the original.

`gameplay-parity`'s `GameplayParityCrewC5Checks` holds crew rules: boarders left on an enemy whose
crew is dead come home to the piloting room with the CREW_STUCK box when no crew of the player's is at home and the
player's teleporter has no health (WorldManager::OnLoop), on the first loop after the crew-kill box closes; not while
the enemy is hostile, and not while the teleporter has a bar.

`gameplay-parity`'s `GameplayParityPsB1Checks` (vanilla, F2 and F3) fires one volley of Flak I, Flak II
and Adv. Flak (and, under Hyperspace, up to twelve of the mod's flak guns) from the player and Flak I from the enemy, and
wants every piece in the target's space, aimed within the blueprint radius of the room and reaching its point (also under
Hyperspace). It also loads NEBULA_REBEL and wants both ships' sensors capped at 0
(StatusEffect::GetNebulaEffect), their bars crossed, the icon grey and no crew-slot icon, as the original's box shows in a
nebula. A Flak I volley's pieces and targets and a nebula beacon's system boxes and sensors cap are compared with
recorded runs of the original (1.6.14, Hyperspace and Multiverse).

`gameplay-parity`'s `GameplayParityPsW5Checks` (vanilla, F2 and F3): the pulsar's first goal from a known
global-stream draw and its later goals in whole milliseconds; no flare fires and no pulse ions on a ship whose
`browserJumping` is set (both do at rest); the scene draw log (`AbstractEnvironment.browserDrawLog`) of an asteroid field
(backdrop, planet, layers), a sun (backdrop, sun), a pulsar (dull stars, pulsar), a sun with stacked asteroids, and a
nebula with stacked asteroids and sun (clouds and asteroid layer only); and a cleared beacon's statuses (an event's limits
gone, a nebula location keeping the sensors cap of 0). In 1.6.14 a nebula beacon left and revisited caps the sensors
again; an event loaded through the console keeps its limits on a return, as the console's copy of the event is never
cleared.

`gameplay-parity`'s `GameplayParityPsFu1Checks` (vanilla, F2 and F3) holds the rule of a crew
member at a capped system: engines capped at their level stay manned and boosted, one bar lower the engineer stands idle
at the console with no evasion bonus, no crew slot on the box and no "unmanned" line; sensors capped at their level stand
idle with the ion bar, capped one above stay manned; a crew member sent to another tile of capped engines, or of the
start's unpowered weapons, walks back to the console and stands idle (and mans the engines once the cap ends); in NEBULA_REBEL the crew member at the sensors stays idle at the console. In 1.6.14 the crew member types at the
sensors but not in a nebula or under an event's caps, capped sensors and doors show the ion bar, and engines capped
below their level lose 5 % evasion and the crew slot.

`gameplay-parity`'s `GameplayParityPsC3Checks` holds the hit rules of ShipManager::DamageArea and DamageSystem (vanilla
and mods): a certain breach (breachChance 10) under a Rock Plating proc breaches, and in vanilla also
ends the proc (hull damage, its number), under Hyperspace keeps it (RESIST); a 9-in-10 breach under a proc is stopped with
RESIST, the system number shows under a proc, a System Casing proc keeps the system's bars and shows RESIST in place of the
hull number (for system damage only and on a destroyed system as each mode does), and a chain boost on personnel damage
adds whole crew units. The rock-armour statistics step counts 600 certain breaches: all hit the hull in vanilla, about 83%
under Hyperspace. `hs-weapons` units' LASER_BURST_1 area hit (its DAMAGE_AREA and DAMAGE_AREA_HIT events and the
hull one lower) takes Rock Plating off the generated target first: DamageArea rolls it on every hit, so with
it the hull line would depend on the run's draws. `hs-weapons` units' "stat boost load order" checks that the
weapons' `<statBoosts>` load in the original's blueprint order before hyperspace.xml (no unresolved `load=`, an authored
boss-file weapon loading a dlc-file save). DamageArea hits on the player's ship (hull and system hits, breaches) with
and without Rock Plating and System Casing are compared with a recorded run of the original.

`gameplay-parity`'s `GameplayParityPsC4Checks` holds drone rules (vanilla and mods): the defence drone
target types (`<target>` LASERS, DRONES, and under Hyperspace ASTEROIDS, SOLID, ALL) and the Targetable classes each
accepts (DefenseDrone::ValidTargetObject and Hyperspace's hook); the ion intruder's pulse as an area hit (3 ion locks the
system 15 s, the stun reaches only crew not of the drone's ship); the player's boarding drone when the fight ends with
the other ship still there, in flight and landed (undeployed with no rebuild time, its part back under Hyperspace's
BOARDER_RECOVERY, which Multiverse ships carry); the crew drone light colours (as in frames of the original:
a repair and an anti-personnel drone on the Kestrel, paused and running, on and off).

`gameplay-parity`'s `GameplayParityPsU3Checks` (vanilla and mods): 1.6.14's stale hull number (a Rock
Plating proc on a hit without hull damage shows ShipManager::iLastDamage again; Hyperspace shows nothing; the player's
value lasts one frame) and the upgrade levels box's tiles (InfoBox::OnRender: two whole details_base_B in the ship window,
one in the hangar), and SwitchPlanet's planet size (the texture's, not the image list's w and h). These match frame strips of
the original (a combat save running, five races idle, walking and boarding, four weapon families on autofire, drones,
bomb, cloak, enemy shots on full shields, a jump) and, on Multiverse, an event's `<img>` with one-image lists.

`hs-statcrew` (F3) ends with `BrowserPsC6Checks` (Multiverse): an ability's `<event>` goes to the
Hyperspace event queue when the power activates (unique_tully's TULLY_CALL_AIRSTRIKE, unseeded, no label); a power's
room damage on its own ship without shipFriendlyFire takes (damage + persDamage) x 15 from each crew member of the
room (100 to 55 for damage 1, persDamage 2); a jump adds chargesPerJump as a float (an uncharged power goes from
2147483646 to -1073741826). Crew, power and ship state for power effect kinds, boost types, conditions and
stacking, powers aboard the enemy and the AI's use of them, mind control resistance, a jump and a save, and the crew
box frames are compared with recorded Multiverse runs of the original, for races with one power or boost kind each.

`gameplay-parity`'s `GameplayParityPsU4Checks` (vanilla and mods): PlaySoundMix's absolute volume
(explosion1 at 0.25), a loop sliding out over 500 ms of real time, a sound, loop and track the files lack (silent; the
playlist stalls on the missing track), an empty playlist fading to silence, the battle flag set with no track playing,
door sounds as the animation starts (and none for a door turned back halfway), and under Hyperspace a crew power's
effect, power and finish sounds in the original's order; and two rules of this port's audio host (nothing of the
original's): a change of the sound volume reaches every playing sound, also those after an ended one, and a loop that found no free
voice starts again once one is free. `web/self-tests.mjs`' audio clock (and `tests/audio.mjs`) keeps a
missing sound or music file's source AL_INITIAL, and asks again for a sound whose load failed once when it is next
played (not for a missing one); an effect that has waited two seconds for an audio context that does not resume gives
its voice back (a loop and the music wait on). `tests/audio.mjs`' music memory check plays six sectors' cross-fades
and combat toggles with 5-minute tracks: at most 192 MiB held (as Android counts it), each version decoded once per
sector, music dropped before an effect, a playing, fading or paused track kept, a dropped track decoded again and
playing, every decoded channel handed to script (so Chromium can collect a dropped one), and a burst of track changes
decoding only its last track. Android's mixer: `AudioMixerTest` ([ANDROID.md](ANDROID.md#testing)). `BrowserEngine.soundTrace` logs what our engine plays, for a
comparison with a recorded session of the original.

`gameplay-parity`'s `GameplayParityPsFu4Checks` (vanilla and mods): a selected crew member's green
sprite tint (an unselected one none), the console's LOAD dropping the crew selection and a jump keeping it, augments
listed by name, a Lua AddAugmentation with the augment slots full returning false and moving no augment out (with Lua), the crew-slot icon lifting a box's tooltip column by 16 or 24, a popup queued before the option goes
off still shown, the armament tooltips naming weapon<n> / drone<n> by the box's own number (the fifth weapon box
"None"), and the system boxes and jump button getting no mouse (a click on the engines does nothing) while a target is
being picked. These follow frames and sounds of the original (1.6.14: crew selection, a weapon armed over the HUD,
damaged and capped bar glows, selling a charging missile weapon, upgrade undo, a drone slot to the hold, hover beeps;
Hyperspace: five weapon boxes and two drone boxes, their numbers and tooltips).

`interaction`'s probe starts with `GameplayParityPsU2Checks` (vanilla and mods): every hotkey of the
original's Settings::ResetHotkeys with its default key, a key taken from another hotkey leaving it unbound, the
power_<n> / un_power_<n> keys on the bar's n-th powered
system (Shift takes power away), no key while the ship jumps (Space, Escape, U), Space over the event box setting the
pause that outlasts the box (not over the ship window), the crew name's cursor (Left, Home, Delete, End, Backspace,
typing at the cursor), the "no stations" crew message, the console's FUEL floor at 0, RICH's amounts, LANG's code and SHIP <layout>,
the armament box hotkeys of Hyperspace's AdditionalWeaponSlots.cpp (past four weapons, without weapons, past six drones),
and under Hyperspace the wheel over the upgrades tab turning the crew list page. A prepared fixture's boot.pack holds
the engine resources (engine/...) it was prepared with, and they replace the image's: when its xftl_hotkeys.xml
has no power keys, the list and power-key checks print "skipped: the fixture's boot.pack has an older
xftl_hotkeys.xml" and pass. FTL 1.6.14 does the same for the power_1/un_power_1/power_2/power_7
hotkeys, Space over the event box and the ship window, and LANG de / zh-hans / en. `tests/window-places.mjs`
opens TRADER_CIV for the event box in vanilla and plain Hyperspace: ASTEROID_EXPLORE is unique there and a run whose
sector already took it shows no box, as the original.

`GameplayHudU1Checks` (also in `gameplay-parity`) pins the desktop HUD's mouse rules of the original: a right press that drops an armed weapon leaves the system box
under it alone (CommandGui::RButtonDown); crew added while paused take a box hover at once; a drone slot has the
original's tooltip (description, state, hotkey, rearrange); the system tooltip keeps the original's trailing spaces
(they widen the box); GOD while paused shows the new free reactor bars at once; a subsystem box under a drone box keeps
its tooltip over the drone's (CommandGui::MouseMove); the hull warning is one 6 s message whose timer a second fall
does not restart (ShipStatus::OnLoop); the shields box takes the hover in its icon square and shows its tooltip over its
bars' column too (SystemBox::MouseMove).

`gameplay-parity`'s `GameplayParityPsW4Checks` holds enemy rules: the player's aim at an escaping
enemy stays through its countdown and its jump-away and the charged weapon fires at the leaving ship (WeaponControl::OnLoop),
which plays jumpLeave once; no hacking while either ship jumps or at a dying target; the enemy's medbay is powered
for crew below a quarter of their health or on a healing task, not for hurt crew only standing in its room; and in
vanilla the flagship's stage 3 barrage leaves the ship's centre on several headings with a sound per shot. The enemy's power after ion and damage, the rooms its shots aim at over
about 150 game seconds, and the escape are compared with a recorded run of the original.

`gameplay-parity`'s `GameplayParityPsC2Checks` holds these rules: player crew aboard an enemy that is
destroyed die (the clone bay brings them back), aboard one that escapes or when the location is cleared (a jump away
from it, the console's `LOAD`) they are lost for good, each with the lost_crew flag (WorldManager::OnLoop and
ClearLocation), while an enemy boarder aboard the player's ship stays after a `LOAD`; a mind-controlled crew member that
dies is dropped at once and the system locks without the end sound (MindSystem::OnLoop); Hyperspace's hackingIonFix
works while the hacking drone is out (bHacking); and a send while the enemy jumps away does nothing and is not kept
(CompleteShip::InitiateTeleport). Mind-controlled crew on either ship, a hacking pulse on each player system and
boarders when the enemy is destroyed, escapes or is replaced are compared with recorded runs of the original.

`gameplay-parity`'s `GameplayParityPsFu2Checks` holds crew rules: no crew-slot icon
above a system while boarders stand in its room (ShipSystem::BlockedBoosted's bOccupied); an enemy-side boarder that an
enemy ship brings home becomes that ship's crew (CrewMember::iShipId); under Hyperspace a dying crew member stays
functional (CrewMember::Functional is !bDead) through its death hold; a Slug lights the rooms that share a wall with its
own, door or not. Every crew member's room and goal is compared with recorded runs of the original for the
enemy's boarding with no, sabotage and invasion boarding AI, a crew member on a ship that does
not board, the response to its own mind-controlled crew member, an event boarder recalled by an enemy ship, a Zoltan's
bonus power through its death hold, eight crew in a full piloting room and Slug vision with the sensors broken.

`gameplay-parity`'s `GameplayParityPsFu3Checks` holds combat rules: the HUD weapon
tooltip's crew damage (WeaponBlueprint::GetDescription: only a positive value, in health points, x15); a combat or
boarding drone equipped while a ship is at the beacon does not launch until the next ship (vanilla; under Hyperspace the
combat drone launches and the boarding drone waits); Hyperspace's enemy aim with more shots than rooms (a fresh pick per
point past the room count); a custom augment's laser crystal shard aims at a room centre. The weapon
outcomes per family against targets unshielded and with shields and evasion, the enemy's volleys, drones equipped in a
fight, the enemy's boarding drone through the fight's end and its pod in flight, crystal shards and erosion, and
(1.6.14) the weapon tooltip are compared with recorded runs of the original.

`gameplay-parity`'s `GameplayParityPsFu5Checks` holds world rules: a location left with
its hostile ship keeps its hazard (LocationEvent::ClearEvent's branch on the event's saved ship: asteroids stay, a storm
stays a storm without the nebula's sensors cap; also once the ship was destroyed on a return, on every later clear and
after a reload), without one only a nebula is left; the event's flags go either way; a new event at the beacon has no
saved ship; the asteroid field's front layer is drawn over the player's ship while the jump zoom runs, and only then;
under Hyperspace a ship naming a missing weapon gets a Basic Laser (vanilla: none); under Hyperspace an event's crew
loss with none of the own crew aboard takes nobody; the enemy's boarding drone aboard the player's
ship explodes where it stands when the fight ends with its ship still there. A ship naming a
missing weapon, drone and augment, an event's weaponOverride naming a missing weapon, an event's crew
loss with no own crew aboard and with one left, a location left with its ship in asteroids, in a storm and after the ship
was destroyed, an accepted surrender, the enemy's boarding drone at the fight's end and the game over after the last crew
died in an event are compared with recorded runs of the original.

`gameplay-parity`'s `GameplayParityPsFu6Checks` holds crew and combat rules: the enemy
AI's volley keeps its aim as `ProjectileFactory.lastTargets` (one point per shot, cleared when the weapon loses power);
CREW_STUCK brings home a boarder in its death hold (CountCrew counts crew until bDead) and it dies at home; a
mind-controlled crew member makes no combat task on its own ship until it fights. A fight
(every shot, shield hit, hit, the enemy's power, the escape and the jump), the response to the enemy's mind-controlled
pilot, a human_medic through its death hold, CREW_STUCK with a boarder dying and what an added clone bay gives with
dualMedical on and off are compared with recorded runs of the original.

`gameplay-parity`'s `GameplayParityPsFu7Checks` holds this rule: the enemy's boarding
request counts its crew until bDead (ShipManager::CountCrew 0x49c180 from ShipAI::OnLoop 0x625c50), so a crew member in
its death hold still counts and one a script killed (Lua Kill) no longer does. The fires a
laser lights, per hit and per burning cell, and every crew member of both ships and the enemy teleporter through a mind
control and a fight are compared with recorded runs of the original.

`gameplay-parity`'s `GameplayParityPsB2Checks` holds this rule: a beam takes max(1, damage) off a super shield when its
swipe passes 0.33 and, for a length over 20, 0.8 (BeamWeapon::OnUpdate 0x438880, CollisionCheck's DamageShield with a
new selfId, 0x438c30), in both directions and from a beam drone (Mini Beam and Fire Beam 2 points per beam, a drone's
beam as its blueprint gives). The pirate the player's beam drone flies at gets no drone parts, so its AI sends no hacking
probe (CombatAI::OnLoop 0x62c510 needs one): a pulse on the drone system would stun the drone and blow it up on a random
roll (Drone::OnLoop 0x462220) and leave the case to the random stream.
Every zap on a super shield at 5 (the player's beams of 1, 2, 3 and 0 damage, a pinpoint and a beam drone at an
enemy's; the enemy's beams and beam drone at the player's) and (1.6.14) frames of the super shield bar are compared
with recorded runs of the original. The check also holds when a Zoltan shield fills (ENERGY_SHIELD gained in a fight fills it once; emptied,
removed and added again or reloaded it stays empty; a save made without the augment holds an empty shield, and an
imported save keeps its charge, as in the original) and an enemy built from a player blueprint (PLAYER_SHIP_STEALTH,
PLAYER_SHIP_CIRCLE's beam drone) staying on the enemy side.

`gameplay-parity`'s `GameplayParityPsB3Checks` holds the blueprint defaults of a tag left
out, as ProcessWeaponBlueprint (1.6.14 0x607df0) and the other parsers keep the constructors' values (a weapon's power
and cooldown 0, WeaponBlueprint::shots 0 and 2 for every beam, length -1; a drone's level 1 and `<level>` 2 as
targetType 4 in file order; an augment's, a system's and a crew's cost 0 and the rest 0 or false), and a weapon of
power 0 on the player's ship: powered with no bar, charged with the weapon system at 0 bars and, under Hyperspace, its
volley held until the system has a bar (WeaponSystem::GetPreparedProjectile 0x636a10). Compared with recorded runs of the original:
enemies built on Easy, Normal and Hard (the reactor, every system's power, maximum and limit, the armament), the
blueprint fields, Zoltan crew in powered rooms, the flagship's stages and wrecks, and an ordinary enemy's wreck. Known
difference: right after an enemy is built the original still has the template's power for a subsystem; a frame later
it has the same power as the port. `GameplayParityPsB3Checks` also holds
`zoltanRegistry` (the first such Zoltan an EnergyAlien, the next a plain crew member without a bonus bar), `wreck`
(AUTO_ASSAULT's weapons and drones off with their bars kept) and `flagshipWreck` (the artillery at 0, the rest kept).

`gameplay-parity`'s `GameplayParityPsB4Checks` (vanilla, F2, F3): a bomb launcher's
`<delayChargeAnim>` keeps its launcher closed until 98% of the charge (SetChargedLevel; a laser moves through its whole
charge); a dying Zoltan draws its own explosion alone, centred on its cell (pixels against the frame at 17 - 32), with no
colour strip; the lock ring starts 5 degrees past the top, and the touch HUD's system box draws it (two touch renders
that differ only in the lock timer); the touch cooldown bar shows whole segments of the iPad mask; the backup battery's
unused bars sit at the bottom of the reactor column in their (230, 110, 30) outline (on the rendered HUD); the beacon map
draws its nebula clouds before the lines and beacons; a fleet beacon holding the flagship has no ASB, after a reload too.
Android: `TouchLockCooldownTest` (the cooldown rows and ring segments). These follow frames of the original (a bomb
charging and firing, ion locks, the cloak and battery bars and the reactor, a Zoltan and a human dying on both ships, the
last stand's flagship on a fleet beacon).

The same checks: a dying vanilla Zoltan in Multiverse runs its whole death (Multiverse's instant heal out of
combat calls DirectModifyHealth(9999), which does nothing at 0 health); the battery's reactor bars flash white for 2 s
after it starts (`batteryFlash`); the flagship arriving during the last stand's out-of-fuel wait ends the ASB
(`flagshipArrivesOnWait`), and a fleet beacon the flagship left has its ASB again (`flagshipNoAsb`, after reloads); a
sector without recorded clouds draws its puffs before the lines; the map markers take StarMap::Open's two angles and
turn 18 degrees a second (`mapMarkers`).

The touch layout's purchase box (`gameplay-parity`'s `GameplayParityTouchPurchaseChecks`, every
mode): on 16:9, 20:9 and 4:3 touch canvases the BUY box of a weapon, a drone's tip, an augment, a crew member, a system,
fuel and both repairs, the sell tab's SELL box and the upgrades' UPGRADE box stand where the rule puts them (under the
description, centred, the boxes under it moved down), with the description in its place and width; an item the ship
cannot take, a repair at full hull and an upgrade at its last level show no box; the selection comes back from the sell
tab; BUY that sells an item out (a weapon, fuel, FIX ALL) leaves the info box without the box until the next touch; the
sell tab's boxes are 323 wide. A store window opened again shows the same page and item with BUY (weapon, augment, fuel,
FIX 1, a drone on the second page); the first opening after arriving shows the first page and the info box without BUY
until the next touch; an item bought, changed in the store or a repair at full hull comes back without BUY or not at
all; a page tab and another store keep nothing. The desktop layout draws none and keeps nothing. An item the ship
cannot take (a weapon and a drone with the hold full, an augment owned, an augment with every slot
taken, a crew member with the crew full, a system the ship has; a Hyperspace custom store's weapon), tapped on 16:9 and
4:3: picked with its info box and no BUY, its off frame, its name and price in the picked colour under the finger and
after the lift, the plain colour once another item is picked, nothing bought; a custom store at its purchase limit
shows the info box only while the finger is on the box; the desktop layout keeps the plain colour.

Info boxes and the control under them (`gameplay-parity`'s `GameplayParityInfoBoxChecks`, every
mode): on a phone's touch canvas (1707 x 768), a tablet's (1024 x 768) and the desktop's (1280 x 720; a phone held
upright on the website shows the same canvas, the Android app is landscape only) the store's buy tab lays out the info
column of every weapon, drone, augment, system and crew race of the loaded data and of a 60 line text; the sell tab and
the equipment screen, with and without the touch layout's over-capacity box, lay out the 24 longest and the 60 line
text. Each time every box is on the screen, the boxes and the BUY / SELL box do not cover each other, the control is on
the screen, text that does not scroll ends on the screen (on touch: inside its box), and text that scrolls can be moved
to its last line. The same holds for the hangar's boxes (the ship list's box at its two heights and the hangar's own
box, with every player ship's description and the 60 line text), an event's reward box (the 24 longest items and the 60
line text) and a confirmation with the 60 line text (window and buttons on the screen). Text that scrolls is cut where
its frame's art ends, measured on the art as the game draws it: the info boxes' frame (window_outline.png,
drawn alone on black) against every scrolled box's clip, top and bottom; the confirmation's own frame (confirm_window.png,
a column left of the text: the border above, the line above the buttons below); the welcome box's frame above its text
and its choice below it. The clip may lie at most 2 rows inside that edge. The same run then switches the
rule off (`InfoStack.enabled`) and the 60 line text must break each of these layouts on every size. `tests/overcap.mjs` hovers an item with the real mouse: its boxes are on the screen; under
Multiverse the toggle recon drone's boxes end at the screen's edge and the wheel moves both texts to their end
(`overcap-<mode>-1e-info-recon.png`, `-1f-info-recon-wheel.png`).

Content rules (`gameplay-parity`'s `GameplayParityFixContentChecks`, every mode): a sector's rarity list
(`sectorRarities`: the pool of every sector of the loaded data is made, a rarity of 6 is listed and never drawn;
`hackedSector`: Multiverse's SECTOR_HACKER_UNIQUE, whose list gives mantis_free 6, is generated and arrived at); the
over-capacity slot (`overCapacitySwap`: the waiting weapon, drone or augment and an owned one change places whichever
is carried onto the other, with the mouse and with a finger through the touch router: a tap, then a press that carries);
the beacon map (`pickedBeaconLines`: the hovered or picked beacon's connections are drawn in yellow, the ship's in
green, and under Hyperspace with every connection shown each connection of the sector is on the map; `mapMarkerPlace`:
the ship's and the flagship's marker art sits beside its beacon, level with it, in the mouse and the touch layout);
`partRowSheets`: every strip on a sheet whose declared height is not whole frames (Multiverse's
Vampweed Foreman) gives each frame where the original's rows from the declared bottom edge put it, and the Foreman's
walk down is built; `emptyEventBox`: an event box with neither an event nor a synthetic box
closes when drawn (mouse and touch layout) instead of stopping the game. Android unit tests `SectorRarityTest`: the rarity list as EventsParser reads it and the weights of
the pick; `AnimationSheetTest`: the frame rectangles of such a sheet and of one of whole rows. The store's
sold boxes are in `hs-ships` (the `store` probe buys the first box of every category, draws the page and draws it again
from the store's save; buying a crew member or augment does not end the run). On the emulator `tools/android-touch/overcap.mjs`
carries the waiting augment and weapon onto an owned one and back with one finger.

`gameplay-parity`'s `GameplayParityFixCrewChecks` holds these crew rules (vanilla, F2, F3):
`mindControlledDiesCloned` and `mindSystemCrewDiesCloned` (a crew member that dies mind controlled is its own
side's again when cloned, after reloads too; the second goes through a real enemy mind system); `mindControlledDoors`
(a mind-controlled crew member walks through the blast doors of its own ship, a lockdown holds it, the path
search still counts those doors as sealed) and `forcedOpenDoor` (a blast door broken down and shut again lets the
boarder through while it is forced open); `targetsSpread` (a new target is drawn for every shot, both sides, while
two fighters on one slot stay on each other); `boardersAfterTheFight` and `crewKillStopsSabotage` (boarders stop
sabotaging and fighting when the ship is not hostile any more, boarders aboard the player's ship go on). `GameplayParityAi2Checks`'
`sabotageLatch` holds the same rule for boarders aboard the player's ship. Each case is compared with recorded
Multiverse runs of the original.

Vanilla, F2, F3: `GameplayParityPsFu6Checks`' `mindControlEndsOnLeaving` and
`mindControlEndsOnDestruction` (the enemy's mind control holds a crew member of the player's; it is the player's again
at the next beacon after a jump, and on the frame the enemy's hull reaches 0: MindSystem::ShipDestroyed from
WorldManager::ClearLocation and ShipManager::OnLoop, with ShipAI::OnLoop's DeactiveWeapons on a destroyed ship), and `GameplayParityFlow3Checks`' `noFuelBesideNeutralShip` (no
fuel beside a hostile ship locks the desktop and the touch JUMP button; beside the same ship no longer hostile both stay
active, the map opens with WAIT and the distress toggle, the toggle, the empty tank and the open button outlive a save,
the wait clears the ship that was not hostile, as a jump's new location does, and with the beacon on draws from
NO_FUEL_DISTRESS (vanilla data), fuel ends the lock). The same cases are compared with recorded Multiverse runs of the
original.

`gameplay-parity`'s `GameplayParitySaveMigrationChecks` holds the save revision and the migration step of loading a run
([SAVES.md](SAVES.md), "Save revision and migrations"; vanilla, F2, F3): `revisionRoundTrip` (a written run carries the
current revision and keeps it over a load; a newer one loads unmigrated), `stuckCrewFreed` (a run written as release
2.1.1 wrote it, without a revision, with a crew member mind controlled and no system holding it: free after the load,
the run written again is current and is not migrated again), `stuckBodyFreed` (the same mark on a body in the clone
bay), `idleSystemDoesNotHold` (the same beside the enemy's mind system between two uses, under seeds 1-8 and the
incoming stream: freed and not listed at the load, and over five loops controlled again only by a new control period
of the system, which vanilla's AI starts at once on a random crew member), `heldCrewStays` (a crew member the enemy's mind system holds stays with it), `currentRevisionKeeps` (the stuck
state in a current run stays), `importedOriginal` (vanilla data: a run from the original game in its wrapper does not
pass the migration step). Android: `SaveMigrationsTest` (`android :app:testDebugUnitTest`), the same shared code on a
ship's crew without game data: the revision attribute, the migrations a revision needs, the wrapper, migration 1, and
migration 2 on a run of release 2.2.3 (revision 1).

`gameplay-parity`'s `GameplayParityTemporalChecks` (vanilla, F2: no ship lists the system; F3) takes every ship
blueprint whose systemList has Hyperspace's temporal system. Each player ship (Multiverse's C.E.L. A-C, Rhyme A-C and
the Sylvan C, which starts without it and gets it installed from its slot) on the mouse layout (a click on the box's
speed up button at +(9, 9) and slow down button at +(9, 35), then on a room) and on the touch layout (fingers through
`TouchRouter`: the box, its open panel's two buttons, a room): each button arms its kind, the room starts the dilation
(speeding up or slowing down, the room's dilation set, the time left between 1 and 0 a second on), the buttons arm
nothing while it runs, a jump ends it and frees the system. Each enemy blueprint with the system is built with it and
fights 30 s; at least one uses it. The touch cases need the temporal panel's two buttons.

`gameplay-parity`'s `GameplayParityHullNumberChecks` (vanilla, F2, F3) finds the target
box's hull number as the pixels that change when it is hidden (`HsHullNumbers.diagnosticHide`). Vanilla: none on either
layout (1.6.14 draws none). Hyperspace, mouse layout: placed by `enemyText` (centred at x, in its rows) and red for a
hostile ship, also in the first language that has its own `enemyText` (F2: es at 1008); in the boss frame (the
Flagship Constructions, when drawn in it) the digits' bounds equal the original's (`bossText` in the title
field) within a pixel. Touch layout, in Original, Wide and Custom (the box at the right below the top buttons) at both
focus states on a 4:3, a 3088 x 1440 phone and a 2000 x 900 canvas, at the phone in Wide in every language, and
the Flagship Constructions (BOSS_SPECIAL, Multiverse's boss box) in each layout: just after the box's HULL label;
centred on the label's tab, whose drawn rows the check measures in the frame (12) and holds against the rows the number
is centred on; within the tab's rows, or for digits taller than the tab (num_font's 14) over its top and bottom by one
row each; two clear rows or more above the hull bar and on none of its pixels; inside the box. Wide and Custom frames
are drawn as wide as the canvas, so a box at the right edge is read whole. The tab must be drawn (no other HUD element
over it, such as Multiverse's speed control in the Original layout's boss frame on a phone). One exception, named in the result: where the number's font is the size-by-ID fallback
in the language (Multiverse's type 3 in Japanese and Chinese, 3 px) only a speck may change after the label, as the
original prints it. `hsRuntimeProbe("hull-shots")` returns the frames of those
cases (for inspection; not a check).

`gameplay-parity`'s `GameplayParityTargetShipChecks` (vanilla, F2, F3) spawns BOSS_SPECIAL, BOSS_DEMO, MANTIS_FIGHTER and, with Multiverse, the Hyperspace
bosses FLAGSHIP_CONSTRUCTION and MU_KYLE (yOffset 160) on the touch layout (a 2000 x 900 phone's canvas, the 4:3 tablet's;
both focus states) and the mouse layout (1280 x 720, 2000 x 900, 1024 x 768 windows) in Original, Wide and Custom:
BOSS_SPECIAL and BOSS_DEMO get the boss frame (CombatControl::AddEnemyShip by name), the ship stands at
the native place from the box (mouse: the original's targetPosition; touch: the touch layout's boss and normal places, a Hyperspace
boss lower by its yOffset less 120), Wide and Custom move it with the box, the touch rooms stay in the box and the
mouse layout's player ship is at 150 beside a boss frame. `hsRuntimeProbe("ship-box <blueprint,...> [nopng] [event=NAME]")` returns the frames and rectangles
of those cases (for inspection; not a check).

`gameplay-parity`'s `GameplayParityTargetBoxClearChecks` (vanilla, F2, F3): no other HUD element is drawn over the target box's labels and bars, the strip from
the box's top edge to the shield row's bottom (title, class and relationship, HULL label, hull number and bar, SHIELDS
label and bubbles; `HostileShipUI.diagnosticLabelStrip`). A covered pixel is one that changes when what the HUD draws after
the box is left out (`InGameState.diagnosticHideHudOverTarget`; the player's ship with the touch focus stays, it is the
scene), the same in two renders of each state. Cases: touch on a 2000 x 900 phone's, a 3088 x 1440 phone's and a 4:3 canvas,
mouse in 1280 x 720, 2000 x 900, 21:9 and 1024 x 768 windows; Original, Wide and Custom (the hud-layout arrangement);
MANTIS_FIGHTER (normal box), BOSS_SPECIAL and, with Multiverse, FLAGSHIP_CONSTRUCTION (boss frames); both touch focus
states; Multiverse's speed control in its three looks (`speedui_setting` 1, 2, 0) at Original's boss frame; with
Hyperspace a made-up mod's event buttons at `<location>` 0 to 4 and a `<customLocation>` in the status corner. A failure
names the pieces over the strip (touch: TouchExtras keys and zones; mouse: the scripts' render stages). The rooms are
reported, not checked (the touch pause banner lies over the box's lower part). It catches the touch speed control over a
boss frame, a `<location>` 0 button over a touch box, and in the mouse layout the top row (Multiverse's storage button,
the options button's glow, mod buttons) drawn over the box, which CommandGui::RenderStatic draws after it. `hsRuntimeProbe("box-clear [nopng]")` returns the cases' frames and rectangles
(for inspection; not a check).

`gameplay-parity`'s `GameplayParityR32StormChecks` (the HUD in an ion storm; vanilla, F2, F3): the
reactor bars the reactor cannot give now are drawn as SystemControl::RenderPowerBar draws every bar from
PowerManager::GetMaxPower() + the battery's up, GetPowerBars' "damaged" bar in (40, 210, 230): the 1 px outline and one
line from the bottom-left corner to the top-right, column c of the 28 x 7 bar at row round((1 - c / 27) * 6)
(`ReactorBars`). Read from the rendered frame for the mouse layout (1280 x 720) and the touch layout (4:3 and 2000 x 900
canvases): in a nebula with an ion storm with power spare and with all of it in use, with a 25-bar reactor, after the
storm (none), and under Hyperspace with a reactor loss status and after it is cleared; every other bar must not look
lost, and a bar in use is GetPowerBars' plain outline in white. Under Hyperspace the mouse layout's "+N" over a column
of more than 29 bars counts the spare power once (60 bars in a storm, none used: "+3"), as the original's columns of 31
to 70 bars show (40 bars in a storm, 2 in use: white "+" over 27 bars with 20..26 crossed; 60/2 "+1", 70/2 "+6", 70/3
"+5"; no storm 35/2 "+6", 31/2 "+2"). Also in Settings > Screen's Wide (touch 2000 x 900) and Custom with the
systems bar moved (touch 2000 x 900, mouse 21:9): the bars read at the moved reactor column.

`gameplay-parity`'s `GameplayParityR32ArtyChecks` (the artillery bar;
vanilla, F2, F3): the Federation cruisers A and C and, with Multiverse, PLAYER_SHIP_FLAGSHIP_3 (two artillery systems),
each artillery at power 0..4, charge 0, 1/4, 1/2, 3/4 and full and with a hacking pulse, the HUD rendered on the mouse
and the touch layout. Mouse: the box picture is `button_artillery_<max(1, power)>` and the bar (int)(charge x (1.5 - 0.25
power) x the weapon's cooldown) high (Hyperspace: floor(charge x 10 x (6 - power))), white, (207, 70, 253) while hacked.
Touch: the cooldown bar is `bar_<5 - power>` (unpowered: `bar_4` while charge is left, none when empty), its mask from
the row `touchCooldownMaskTop` gives, white or the hack colour; the full bar shrinks from power 1 to 4. Hover text: the
artillery box's description is the weapon's `<tooltip>` (the flak artillery's own words), and Hyperspace's aim button
shows that tooltip and its `aim_artillery<n>` hotkey line. The draw paths record what they drew
(`Artillery.browserBarDrawn`, `TouchHud.diagnosticCooldownBars`). `hsRuntimeProbe("arty-shots [ships]")` returns frames
(for inspection; not a check). Android: `TouchLockCooldownTest.artilleryBarShrinksWithPower`.

`gameplay-parity`'s `GameplayParityR32HazChecks` (the hazard HUD on the touch layout and the flash; vanilla, F2,
F3), on a 4:3 and a 2000 x 900 phone canvas: an ion storm's nebula and storm icons and DANGER! are centred on the touch
spot (the middle of what the row adds to the frame within 3 px, whatever the icon art, as Multiverse's; a lone nebula
icon too); a finger held on each storm icon gives its tooltip, hanging still at (the icon's box middle before centring -
80, 90), none right of the icons; SOLAR FLARE / ION PULSE IMMINENT (flare or pulse 3 s against 20 s away) centred at x
243 with its top at y 124, and the desktop's at (825, 30); the stage-2 flagship's POWER SURGE DETECTED under WARNING! at
(255, 130); the flash at its peak centred on the screen (the flare's alpha from the red channel, weighted by its square:
x 640 on 1280 x 720, 512 on the 4:3 canvas).
`hsRuntimeProbe("r32-haz")` returns frames (storm, flare countdown, flash per layout), `hsRuntimeProbe("r32-haz-run")`
runs the check alone.
Its `GameplayParityR32LayoutChecks` cases ([HUD_LAYOUT.md](HUD_LAYOUT.md)): a 2000 x 900 phone in
Wide (a camera cutout 82 units in) and Custom arrangements (status bar centred lower, at the bottom, at the right edge;
options button left of the top row, on 2000 x 900 and 4:3), what each piece adds to the whole frame (two render pairs, so
a storm's lightning does not count): the storm row centred in the free stretch beside the top row in the bar's strip and
off the bar, a finger on each drawn icon giving its tooltip on the screen, SOLAR FLARE IMMINENT and the flagship's surge
under the bar (243, 124 and 255, 130 from its corner; over it with no room under it), the website's countdown at (825,
30) of the moved bar and its storm row where Original has it moved with the bar, the flash centred on the Wide frames,
and the artillery's charge bar inside the moved systems group's place (touch: where Original has it beside its box, a
finger on the box opens it). `hsRuntimeProbe("r32-wide")` returns frames of the arrangements.

`gameplay-parity`'s `GameplayParityR32ChargeChecks` (the artillery charge over time; vanilla, F2, F3), on the
Federation cruiser run at 30 frames a second: alone at the start beacon the artillery charges 1 charge-second per second
at every power (5 after 5 s at power 1..4; full = 40 s x (1.5 - 0.25 x power)), fills at four bars on time and holds full
with no shot for 26 s; unpowered it drains 6 s a second, a hacking pulse 1 s a second; next to a ship that is not hostile
it holds full and never fires; at a hostile ship a full charge fires within 2 frames and the next volley comes one full
charge later; while the target's cloak is up the charge stands still and a full one waits, and it fires within 2 frames
of the cloak going down; a save and load keeps the charge, a jump empties it; the mouse bar (`browserBarDrawn`) only
grows and the touch mask (`diagnosticCooldownBars`, level 5 - power) only rises during a real charge at power 1 and 4;
in HS/MV with `ARTILLERY_ORDER` the targetable artillery charges the same and waits full for the aim, as in the original.
`hsRuntimeProbe("r32-charge")` returns the
charge and volley time series (`R32C` rows), `hsRuntimeProbe("r32-charge-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityR33SurgeChecks` (the stage 3 power surge; vanilla, F2, F3): the last sector's flagship at stage 3 fires three barrages (ShipManager::
PrepareSuperBarrage, Hyperspace's `<surgeBarrage>` in MV), with the mouse layout and with the touch layout of a 2000 x 900
phone in Wide, and one barrage is saved and loaded while its shots are still leaving the flagship. Every shot must enter
the player's space aimed at a point of the ship (a room centre; a flak piece around one), heading for that point, and
reach it (a hit, or past it after a miss) instead of flying out of the space (a shot that kept the far point of its
outgoing heading as its target would fly on in a random direction). Stage
2's drone surge does not come while the flagship jumps away (its timer waits). `hsRuntimeProbe("r33-surge [stage]
[layout|all] [frames]")` returns every surge of a fight in six layouts (warning, shots, entry, aim, end, sounds, drones,
super shield) with frames 12 and 30 after a surge; `hsRuntimeProbe("r33-surge-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityR33SysChecks` (system marks and Zoltan power; vanilla, F2, F3).
Marks: the drawn pixels of each mark over a system's bars against ShipSystem::RenderPowerBoxes' stack from the top bar's
top (the lock box k = 4 px on the touch boxes, 3 on the desktop's; padlock (20, -24) then up 21; laptop (16, -27) then
up 22; fire (15, -27)), within 2 px: the enemy probe attached (no pulse), the fire over it, ionised, ionised with the
probe, a hack pulse; for oxygen (1 bar), medbay (2), engines (3), weapons (8), shields (4, in pairs), a subsystem
(touch: the battery; mouse: the sensors) and, touch, the open weapons box (raised, shifted); in the mouse layout
(1280 x 720, 21:9 Custom with the systems moved) and the touch layout (4:3, 2000 x 900 Original, Wide, Custom). Zoltans: two Zoltans put in a system's room, the system damaged
and repaired by them; after the repair the Zoltan bars standing in the room count again and shields raise
half of what they get: shields 2 with no reactor, shields 4 with two reactor bars, hit to nothing at once and a bar at a
time, one bar lost (the demand must not fall to 0 under the Zoltan bar left, which would leave the shields with 2 bars
and no layer after the repair), saved and loaded while broken, ionised while broken, a Zoltan walking out and back, a Zoltan
dying; engines (also 3 with one reactor bar, one bar lost), oxygen, medbay, cloaking. A room that keeps no Zoltan
(Multiverse's Kestrel keeps at most one of the two in its shields room, as the original does) has nothing to count.
`hsRuntimeProbe("r33-sys-shots")` returns the marks' frames, `hsRuntimeProbe("r33-sys-run")`
runs the check alone.

`gameplay-parity`'s `GameplayParityR33ArtyChecks` (artillery fire points and flak aim; vanilla, F2, F3, mouse and touch): the Federation cruisers A and B fire their beam
artillery at a hostile ship and the beam starts at the artillery mount's fire point (recomputed from the mount and the
weapon picture), not at the rooms' centre; every flagship stage (the Multiverse flagship in F3) fires each artillery and
every first shot, beam or projectile, starts at its own mount; the Federation cruiser C fires six flak volleys at a pirate
and every real piece starts at the mount, enters the target's space and has its point within the blueprint radius of a
room's centre, none lost in empty space; the same after a save and load with pieces in the target's space and on the
frame a volley fires. `hsRuntimeProbe("r33-arty-run")` runs the check alone, `hsRuntimeProbe("r33-arty-shots")`
returns frames of a beam and a flak volley on the touch and mouse layouts.

`gameplay-parity`'s `GameplayParityR33WreckChecks` (a wreck's blasts, such as Multiverse's
MU_LANIUS_SHUTTLE's; vanilla, F2, F3): `Ship.wreckBlasts` places a wreck's two or three big blasts for every rooms'
box of whole tiles up to 20 x 12 with 60 number streams each, beside the original's loop as it is written (Ship::OnLoop:
draw again while under 64 px from the last blast). Where that loop ends, the blasts and the numbers drawn are the same;
where the box has no point 64 px from the last blast, checked over every point of the range, the original never returns
and ours keeps the first draw, so the page cannot stall on a wreck.

`gameplay-parity`'s `GameplayParityR34HsChecks` (Hyperspace on screen; vanilla, F2, F3): every name two English
text files define with different texts has the text of the later file in ftl.dat's hash order (ResourceControl::LoadText
1.6.9 `0x5a45a0`; under Multiverse the cloaking tooltip is text_misc.xml's); under Hyperspace Lanius A's hangar system
boxes follow ShipBuilder::CreateSystemBoxes' list (CustomSystems.cpp 910: the clone bay and hacking before piloting,
sensors and doors); the hangar's boxes and headings, drawn alone on a black frame, come from the call after the ship
under Hyperspace (CustomShipSelect.cpp 2929-2993) and from the one before it otherwise; under Hyperspace the first
custom entry with an event quest gets that quest from an event and a victory, and its quest and victory icons show the
"New!" yellow (CAchievement::OnRender hook, ShipUnlocks.cpp 1480-1677; set by UnlockShip 408-416 and
SetVictoryAchievement 1215-1228) until a new run's ResetFlags, the English "New!" starting 2 px left of the icon (the
hook prints it inside GL_Translate(pos), so roundf takes the odd width's half pixel left: 242 for the
quest icon at 244); the stats screen's first custom achievement page shows the "New!" on a custom achievement with the
flag and none without (CustomScoreKeeper.cpp 589, 606; CustomAchievements.cpp 704), and the pause menu of a run on that
entry shows it on the quest and victory icons, 2 px left of the quest icon too (MenuScreen::OnRender passes 1; HS's
MenuScreen::Open list, CustomShipSelect.cpp 3566-3634). Every case runs and the failures are reported together
(Hyperspace alone has no entry with an event quest, so F2 skips the New! cases). `hsRuntimeProbe("r34-hs-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityR34SndChecks` (the combat stream's draws and sounds; vanilla, F2, F3):
`shard draws` counts BrowserRandom's draws around Crystal Vengeance's shard (ShipManager::CheckCrystalAugment 1.6.14
`0x4a5df0`): a roll without a shard draws once; a shard draws the roll, the room, the heading, Projectile::Initialize's
sound picks (`0x45a430`, one per non-empty list) and a launch sound pick, and plays that launch sound; it flies as a
native Missile, its flight into the target's super shield draws once (the entry angle), and the step the shield stops
it draws nothing and plays the hitShieldSound Initialize picked (Projectile::CollisionCheck `0x459550`). `hit sounds` flies an Artemis at the pirate, dodged and then hitting the
hull, once with three-name hull and miss lists and once with one-name lists from the same seed and fixture: each flight
draws as often either way and plays only the shot's own pick (Projectile::CollisionCheck `0x459550` plays the
hitSolidSound / missSound Initialize picked). `hsRuntimeProbe("r34-snd-run")` runs the check alone.
Further cases: `fake pieces`: an Adv. Flak fake piece's hull hit draws DamageArea's fire and breach rolls
(1.6.14 `0x4a6100`, Hyperspace's rewrite: no fake test), exactly two in vanilla; with Hyperspace (DamageSystem and its
hook's two resist rolls for every room) at least four and one fewer than a real piece's, whose hull resist roll needs
damage; it plays its hitSolidSound, and stopped by a shield its hitShieldSound. `area rolls`: DamageArea rolls `random32() % 10` against
the 0-10 chance, a fire is StartInRoom(room, 2) (`0x76cc20`, column then row per fire), a breach cell `random32() %
cells`, and DamageSystem's draws (ion armour, Hyperspace's resist rolls) come after them. `list picks`: sound
lists of one to four names draw once and pick `names[random32() % n]`, spawnFire draws column and row, spawnBreach
once. `hazards`: a solar flare (SunDamage `0x4a4e80`) and a pulsar
pulse (PulsarDamage `0x4a36b0`, Shields::PulsarDamage `0x6329c0`) against a model of the original's draws on the same
stream: lit cells, hull, ionised systems, super shield and the stream's end state.
`artillery volley`: ArtillerySystem::OnLoop (`0x634f20`) redraws a repeated target point, so a volley whose second
point repeats the first draws one more. `collision sounds`: a missile meeting a missile and an enemy
laser meeting the player's combat drone play the checking shot's own hitSolidSound (Projectile::CollisionCheck
`0x459550`). `dead ship drones`: a drone destroyed on a destroyed ship stays deployed, dead, rebuild
timer 10 (ShipManager::OnLoop1 `0x4ada30` skips DroneSystem::OnLoop). `crew sounds`: a
man's death sound draws once, `death` + `random32() % 2 + 1` (CrewAnimation::GetDeathSound, 1.6.9 `0x475bb0`), a woman's
and a shot's once; Hyperspace's GetDeathSound/GetShootingSound hooks draw super()'s pick before a one-name list's (2
draws), and a mantis-based race's death sound draws nothing (MantisAnimation::GetDeathSound `0x46daf0`). `health save`: two crew healths worked out at run time, set 30 frames before the save, come back from it
within 1e-9 (the browser build's Float holds a double; health is written with every digit). In F3 the case first shows Multiverse's
`prof_instant_clone_heal` meta variable (on from the start; its SHIP_LOOP heals every crew member to full outside a
fight, so a fixture would have nothing to lose) healing the wounded crew in one loop, then sets it to 0 for
the saved run and puts it back after, so the save is checked in F3 too.
`fight target`: a stunned crew member and two boarders in one room; every frame draws exactly
three times, once per crew member in ShipManager::UpdateCrewMembers' second pass (1.6.14 `0x4aa670`, `targets[random32()
% count]` after every crew member's loop), the first pick is kept while later draws land on the other boarder, and a
boarder moved onto the crew member's own slot is taken at once (SetCurrentTarget `0x47d350`, ReadyToFight per class). `death sounds`: a player crew member's
death plays its death sound with the original's draw, an enemy crew member's draws nothing and plays nothing, and a
repair and an anti-personnel drone play sysExplosion without a draw (CrewAnimation::OnUpdate `0x482420` for a
drone).
Fights from the crew loop (vanilla, F2, F3). A crew member's own update never starts a fight:
ShipManager::UpdateCrewMembers (1.6.14 `0x4aa670`) gives the target in a pass after every crew member's loop, which is
`Ship.updateCrew`. Fixtures that make crew fight run that crew loop, as the game does: `GameplayParityCombat3Checks`
(`rockStrike`, `laserOnArrival`), `GameplayParityCrew7Checks` (its duels; the first punch, which starts the loop after
the target came, lands 0.6-0.75 s in), `GameplayParityFixCrewChecks` (`targetsSpread`, and the fight part of
`boardersAfterTheFight`), the `drones` probe's battle drone (in a room nobody else stands in) and the `achievements`
burning fight. The `achievements` crew kills and the `progress` crew kill record run the attacker's share of that loop
(its own loop, then its target pass): the victim stands still, so the attacker's blow kills it, never a fire. Cases also
guard Rocks throwing every 2 s, an enemy crew laser's tint, the loop taking the room's first hostile every time, crew
fighting aboard a ship that is not hostile, a crew laser's damage banked when it is fired, an unpowered drone body running
its crew loop, a combat kill in a burning room earning nothing, a kill the crew record does not count, and a punch landing
at the end of its cycle.
`GameplayParityPsFu6Checks`' `mindControlledFightCountsFromTarget`: the enemy's crew member taken over beside another at
its station makes no combat task in that room until the crew loop has given it a target, and one in the very next AI
pass: CrewAI::CheckForProblems (`0x628900`) reads bFighting as the last loop's CheckFighting
(`0x47bb90`) set it, not the fight's action a loop later. The resisting Zoltan beside the crew member taken over
stays in room 2, as in the original.

`gameplay-parity`'s `GameplayParityR34DmgChecks` (the order of a hit's effects; vanilla, F2, F3): `crew before
rock` (ShipManager::DamageArea 1.6.14 `0x4a6100` and Hyperspace's rewrite run DamageCrew's stun roll for each crew
member before Rock Plating's roll), `ion armour draws` (DamageSystem `0x4a4ab0`
and Shields::CollisionReal `0x6336f0` draw the Reverse Ion Field roll only with the augment), `system numbers` (DamageSystem's ion and system numbers at the room's centre
whatever the hit's location), `two systems in a room` (Hyperspace: shields twice in
vSystemList after a second AddSystem(0) take a hit twice), `breached cell` (Ship::BreachRandomHull
`0x493be0` leaves a breached cell as it is), `crystal before lockdown` (CheckCrystalAugment
`0x4a5df0` before LockdownRoom, from the hit's location), `event damage` (the player's event damage
`0x612d90` is DamageHull `0x49ba00` and DamageSystem: Rock Plating and System Casing do not apply, no DamageArea rolls), `hs event damage` (Hyperspace's EventDamageEnemy: DamageSystem, StartFire's two cells,
effect 8's AddDamage and number, the random system from vSystemList) and
`ion through shields` (ShipManager::CollisionMoving 1.6.14 `0x4a5250` applies ion that reaches the shields through
DamageSystem and DamageCrew, not DamageArea).
`hsRuntimeProbe("r34-dmg-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityR34BrdChecks` (enemy boarding on the combat stream; vanilla, F2, F3): `send room`
spawns a pirate with a powered teleporter against the Engi cruiser A (16 rooms): with nobody on its pads its opening
send draws nothing (ShipAI's teleport command 1.6.14 `0x6257d0` needs TeleportSystem::CanSend `0x6483d0`); with a crew
member on the pads the room is `rooms[random32() % 16]`, one draw (CompleteShip::InitiateTeleport `0x409ae0`), a locked
teleporter picks none, and the opening send draws once and sends. `boarding drone`: an enemy's BOARDER, landed on the Kestrel and set in an empty room without a
system, is moved by the Kestrel's crew AI (CrewAI::OnLoop `0x629d80` lists Functional drone bodies, ChoosePriorityRoom
`0x628490`): unpowered no draw, powered one draw to `best[random32() % size]` of the adjacent system rooms. `party size`: two boarders in an empty room of a player ship beside a working two-cell
system room and a working system room of another size both go to `best[random32() % size]` of the two-cell rooms, one
draw (PrioritizeIntruderRoom `0x626570`: +5 unless GetNumSlots equals the size of the intruder list). `room path`: the Kestrel's layout with an airlock room's
inner doors left out; a boarder in an airless room beside working system rooms, the cut-off room the only one with air,
goes to `best[random32() % size]` of the rooms it reaches, one draw (ChoosePriorityRoom takes only rooms
CrewMember::CheckRoomPath `0x47ab70` finds a path to); with Hyperspace, Lua
`CrewMember:CheckRoomPath` of that boarder is false for the cut-off room, true for a reachable room with a free boarder
slot and false once those slots are filled (Ship::FullRoom `0x48f350`), false for -1 and the room count. `block room`: an enemy's BOARDER_ION set in a working system room that no room beats stays there, no
draw, while IonDrone::lastRoom is -1, and with lastRoom that room goes to `best[random32() % size]`, one draw
(PrioritizeIntruderRoom: +100 and no -10 for CrewMember::BlockRoom, IonDrone::BlockRoom `0x439890`); with Hyperspace, Lua `CrewMember:BlockRoom` of the ion intruder is -1, then that room's id
(Hyperspace's CrewDrone::_HS_BlockRoom), and a crew member's -1. `room damage`: the
enemy's BOARDER_ION set in a working system room with its pulse armed; the crew loop takes the pulse right after its update,
with Hyperspace in its pass after the loop (IonDrone::GetRoomDamage `0x4398a0`: lastRoom its room, 3 ion units on the
system); with Hyperspace, Lua `CrewMember:GetRoomDamage` of it and of a
crew member, before and after the pulse, is a new default Damage (as CrewMember::GetRoomDamage `0x7555a0` makes it:
no owner or self id, friendly fire on, the rest zero) that keeps a script's writes and leaves the pulse alone (Hyperspace's
ShipManager::UpdateCrewmembers hook answers the default inside the crew loop and takes every pulse or death blast in its
pass after it), and ShipManager:DamageArea takes it, given 1 ion, for one more unit. `ion goal`: the ion
intruder in a room without a system, every system beside it hit by 8 ion, goes to `best[random32() % size]` of the
working system rooms further off (the ion goal the IonDrone constructor `0x43f2f0` sets: rooms without a system are not picked,
and a system with ShipSystem::Ioned(4) counts as not working). `no sabotage` (Hyperspace; the human
race cannot sabotage while it runs): the boarder goes to `best[random32() % size]` of the rooms with the ship's crew
(Hyperspace's PrioritizeIntruderRoom hook, ShipManager::CountCrewShipId). `drone ai`
(Hyperspace; the ion intruder's race given droneAI returnToDroneRoom while it runs): the drone AI leaves the enemy's
BOARDER_ION aboard the Engi cruiser A alone (CrewAI::UpdateDrones hook: drones that are not intruders). `hsRuntimeProbe("r34-brd-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityR34HackChecks` (the enemy AI's own draws on the combat stream, CombatAI::OnLoop
1.6.14 `0x62c510` and the end of ShipAI::OnLoop `0x625c50`; vanilla, F2, F3): every pick there is `random32() % n`, one
draw also for n = 1. `hack target`: a pirate with a hacking system and drone parts against the Kestrel draws `random32()
% 16` until ShipManager::HasSystem `0x49e8c0` is true and queues GetSystem `0x49e7c0` of that id, from a seed whose
first id the Kestrel lacks and one whose first id it has, on the combat stream only. `mind control pick`: crew[`random32() % count`] (UpdateMindControl `0x62ad50`), one draw for two crew members
(the low bit's room queued) and for one. `cloak coin`: a
powered cloak starts with firingWhileCloaked = `~random32() & 1`, and a destroyed, unlocked cloak draws the coin once a
frame (ShipManager::CanCloak `0x49bbd0`, SetCloaked `0x62ee60`). `volley
draws`: a Basic Laser volley draws the system pick's (`0x62b200`) values, the room, ProjectileFactory::Fire `0x40d9a0`'s
entry angle and SelectChargeGoal `0x40cc10`'s goal, also for one charge level; with Hyperspace (CombatAI::UpdateWeapons
rewrite) the early-fire roll first and no room after a chosen system. `construction goal`: a multi-level weapon
added to the pirate takes its goal from the generation stream's draw in the ProjectileFactory constructor `0x40bff0`,
and the AI holds it one charge below that goal without drawing. `temporal pick`
(Hyperspace): AISelectTarget with one target draws once and queues that room to slow down.
`order` (Hyperspace): the temporal pick takes the frame's first draw and the mind control pick the second. `hsRuntimeProbe("r34-hack-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityR34CrewAreaChecks` (a crew member's room damage through ShipManager::DamageArea;
vanilla, F2, F3): `zoltan blast` (vanilla): a Zoltan boarder dies in a room without a system beside a crew member of the
ship; its loop draws 3 times and the crew member loses 15 (EnergyAlien::OnLoop `0x483d10` arms the blast,
ShipManager::UpdateCrewMembers `0x4aa670` hands EnergyAlien::GetRoomDamage `0x478c20` to DamageArea right after that loop:
the crew member's stun roll in DamageCrew `0x49cf80`, then the fire and breach rolls). With Hyperspace, callbacks of CREW_LOOP, DAMAGE_AREA and DAMAGE_AREA_HIT record what they get around one crew
loop of the player's ship, the DAMAGE_AREA one setting iDamage 1 (its UpdateCrewmembers hook runs the original loop with
blockDamageArea set, then hands each crew member's room damage to DamageArea at its position, forced; CustomDamage.cpp
fires both events): `ion pulse`: the enemy's BOARDER_ION in a working system room with its pulse armed gives one
DAMAGE_AREA after every crew member's CREW_LOOP, at its position, with the pulse's ion and stun, from the enemy ship,
with no self id and no crew friendly fire, forced and with ship friendly fire (as in the original), one DAMAGE_AREA_HIT with iDamage 1 and the hull one lower; a
`ShipManager:DamageArea` from a CREW_LOOP callback answers false and fires nothing. `death explosion`: a boarder of a race with a death explosion (F2 `energy`, F3
`zoltan`) dies beside a crew member of the ship: one DAMAGE_AREA with the explosion's Damage (from the enemy ship, with the
boarder's self id), forced and without ship friendly fire (as the explosion has it), DAMAGE_AREA_HIT with iDamage 1, the crew member -30 and
the hull -1. `energy blast` (F3, where energy is no race): a Zoltan boarder's
blast gives DAMAGE_AREA with 1 crew damage, from the enemy ship, with no self id and no crew friendly fire, forced and with ship friendly fire,
the crew member -30 and the hull -1. `lua room damage` (Hyperspace): two race boarders with death
explosions die in one loop; Lua `GetRoomDamage` of the second from its CREW_LOOP callback is the default Damage, from the
DAMAGE_AREA callback of the first's explosion it is the second's explosion (from the enemy ship, with its self id), and the pass hands
nothing more to DamageArea for it (the binding is the virtual call; with blockDamageArea clear CustomCrew.cpp's CrewMember
hook takes the armed explosion). `cloaked miss` (Hyperspace, the cloaked
Stealth cruiser): a race boarder's explosion given iDamage 3 while the ship jumps and one given iDamage 4 that DAMAGE_AREA
answers MISS raise the player's damageCloaked (the ACH_STEALTH_AVOID counter and Lua's) by 7 and hit nothing (DamageArea's
miss `0x4a6100`, CustomDamage.cpp MISS, the rewrite's dodge). `jumping` (vanilla): on a jumping ship a
Zoltan boarder's blast draws nothing and takes no health, and the enemy's BOARDER_ION's armed pulse is taken (lastRoom) but
adds no ion (GetDodged `0x4a00d0` answers "dodged" for a jumping ship before any roll). `lockdown centre`: a lockdown DamageArea at a room's corner starts every shard at the room's centre (1.6.14
`0x4a6100` calls Ship::LockdownRoom `0x494f50` with Ship::GetRoomCenter `0x48c4d0`, Hyperspace's rewrite the same). `explosion lockdown` (Hyperspace): a
race boarder whose explosion locks down with a 3 s custom lockdown dies; its room's shards start at the centre with 3 s to
live (the pass sets currentLockdown to the race's). `drone aura` (Hyperspace): the enemy's
BOARDER_ION, its race given healCrewAmount 2, heals the enemy's boarder in its room by 2 a second (the pass gives every race
crew member of the ship's list, drone bodies too, its room auras). `zero power` (Hyperspace): a
boarder's activated power of zero damage gives DAMAGE_AREA and DAMAGE_AREA_HIT with the zero Damage (from the enemy ship, with the user's
self id, without ship friendly fire) and 4 draws (fire, breach, DamageSystem's two resist rolls). `hsRuntimeProbe("r34-crewarea-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityR34FireChecks` (a weapon's draws when it is aimed and fired; vanilla, F2, F3):
ProjectileFactory::Fire 1.6.14 `0x40d9a0` draws currentEntryAngle = `random32() % 360` once for every weapon given
targets. `player aim`: the Kestrel's Defense Laser aim draws once, its volley and autofire's next one draw nothing for
it (with Hyperspace only the projectiles' sound names) and fly at that angle. `beam
aim`: a Mini Beam's aim draws once. `ai fire`: an enemy's Mini Beam and bomb volleys draw the angle between the aim
points and SelectChargeGoal (CombatAI::UpdateWeapons `0x62c000`).
`artillery`: a laser, flak and bomb fired as artillery and the Federation cruiser's beam artillery take the draw after
their points (ArtillerySystem::OnLoop `0x634f20`). `artillery aim` (Hyperspace): an aim given to the targetable
artillery draws once. `replicator` (vanilla): a missile volley draws nothing without EXPLOSIVE_REPLICATOR and once with
it, the missile kept when `random32() & 1` is 0 (SpendMissiles `0x40d4d0`). `hard system list`: Hard's random system
indexes vSystemList (GetSystemList `0x49e1d0`: the blueprint's systemList order, a later system at the end), not the
rooms' order. `system list after a load`: two systems added during the run end vSystemList in the order they were
installed, and after a save and reload in id order (the load `0x4b22f0` adds them by id). `ai leaving` and
`artillery leaving` (vanilla; nothing with Hyperspace): ProjectileFactory::Update `0x40dc80` takes one target a frame,
so on the shots - 1 frames after a Dual Shot Laser volley the AI aims again (the system pick, the room, SelectChargeGoal;
Fire returns without a draw) and the flagship's laser artillery picks its points again. `hsRuntimeProbe("r34-fire-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityR34Fire2Checks` (what a volley leaving one target a frame means, and a shot's
miss and number on the hull; vanilla, F2, F3): `reaim` (vanilla): a click while a Burst Laser II volley leaves draws
nothing and the volley's aim stays with autofire (and with the modifier reversing it), none is left without; after the
last target the click draws and holds (ProjectileFactory::Fire `0x40d9a0` returns while 0 < targets <
NumTargetsRequired). `last missile`: an Artemis with one missile launches it and then goes off
(WeaponSystem::OnLoop `0x637190`, QueuedShots `0x40d110`). `missile spend`: a Pegasus (or the
data's first two-shot, one-missile launcher) spends its missile on its second frame (vanilla, Update's iSpendMissile) or
at its start (Hyperspace). `artillery missiles`: a Federation cruiser artillery
given an Artemis holds its shot (iAmmo 0, ReadyToFire `0x40d000`), fires once iAmmo is written and never takes the
ship's missiles. `artillery by id`: the flagship's system of id 11 and Hard's
artillery candidate are its last artillery (systemKey, AddSystem `0x4a8370`), the candidate test reads the first. `event damage`: an event's damage to a random system takes
vSystemList's order (`0x612d90`, GetSystemList `0x49e1d0`). `cloaked dodge`: on the
cloaked Stealth cruiser Projectile::CollisionCheck's handling of a dodge response adds nothing to damageCloaked (the
dodge at the shield is counted by CollisionMoving itself, `GameplayParityR34Fire3Checks`) and a shot missing the jumping
ship at the hull adds its iDamage to the achievement's counter and Lua's damageCloaked alike (DamageArea `0x4a6100`). `hit
number`: a forced hit away from a room's centre shows its hull number at the hit point (DamageArea's location). `lua damageCloaked` (Hyperspace): a script's write of the cloaked player's damageCloaked is
ACH_STEALTH_AVOID's counter (ShipManager::OnLoop `0x4abd40`). `hsRuntimeProbe("r34-fire2-run")`
runs the check alone.

`gameplay-parity`'s `GameplayParityR34Fire3Checks` (the last weapon-fire rules; vanilla, F2, F3): `used missile`:
with EXPLOSIVE_REPLICATOR an Artemis volley whose missile is kept records no missile used, a spent one does
(WeaponSystem::OnLoop `0x637190` sets "used_missile" only when SpendMissiles `0x40d4d0` returns more than 0). `drone missile` (Hyperspace): a weapon off the
hardpoints with iSpendMissile set spends no missile (SpendMissiles runs only for the weapon system's weapons). `cloaked shield dodge`: on the cloaked Stealth cruiser with a shield layer a dodge at the shield adds
the shot's iDamage to ACH_STEALTH_AVOID's counter and Lua's damageCloaked, a shield hit adds nothing
(ShipManager::CollisionMoving `0x4a5250`). `arm while leaving`: arming a
Burst Laser II while its volley leaves keeps the volley's aim, arming it afterwards clears it (WeaponControl::SelectArmament
`0x569290`, ClearAiming `0x40cf00`; with Hyperspace always cleared). `artillery req`: the
flagship's "artillery" equipment and HasItem are its last artillery's level, Hyperspace's HasEquipment the highest
(ShipManager::OnLoop `0x4abd40` writes equipList from vSystemList in turn, `0x469c10`). The
achievements probe's missile case waits for the spend. `hsRuntimeProbe("r34-fire3-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityR34Fire4Checks` (a weapon box's click and hotkey; vanilla, F2, F3; WeaponControl::
SelectArmament `0x569290`, DeselectArmament `0x569180`): `hacked box`: in a hacking pulse a powered box is ignored, an
unpowered one plays powerUpFail (NO MISSILES first for a missile weapon without missiles) and Shift plays powerUpFail
(SystemLocked `0x49e860`). `locked deselect`: Shift on an ionised system plays powerUpFail and keeps the
power. `missile test`: a weapon using 2 missiles with 1 left in a full system gets the system message, not
NO MISSILES (SelectArmament's missile test). `box messages`: the same
refusal again keeps the message's end (WarningMessage::Start `0x5d7a50`), NO MISSILES and the system message stop each
other (SelectArmament). `ctrl at the box`: Ctrl held at the hotkey or the box's
click and let go before the aim leaves a plain aim, Ctrl held at the aim gives autofire (CApp::OnKeyDown `0x402010`). `shot limit` (Hyperspace): an unpowered box stops the shot-limit message (CustomWeapons.cpp hook). `empty box`: an empty box's hotkey keeps the beam being drawn (ArmamentControl::KeyDown `0x56ee50`;
vanilla). `artillery disarm`: an unpowered box disarms an aimed artillery (armedWeapon cleared). `weapon hack level`: the powered box tests the weapon's iHackLevel, a script's SetHacked(2) blocks the arming and a
SetHackingLevel(2) without a hacking drone does not (WeaponSystem::OnLoop `0x637190`, at `0x637277`).
`hsRuntimeProbe("r34-fire4-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityR34Fire5Checks` (the weapon UI rules left after `GameplayParityR34Fire4Checks`; vanilla, F2, F3): `pulse fire`:
a charged, aimed weapon fires in a hacking pulse (ProjectileFactory::Update `0x40dc80` fires before its drain, no hack
test). `script hack level`: a SetHackingLevel(2) without bUnderAttack leaves the weapons charging and the
drones flying, with bUnderAttack they drain and are stunned (SetHacked(bUnderAttack ? iHackEffect : 0), WeaponSystem::OnLoop
`0x637190` at `0x637277`, DroneSystem::OnLoop `0x639a50`). `no power time`: NOT ENOUGH POWER keeps its end
when a weapon box or a system box is refused again (SystemControl::OnLoop `0x4c9d70`, WarningMessage::Start `0x5d7a50`). `drone messages`: NO DRONE PARTS, the no-target message and the system message keep their end and stop
each other as DroneControl::SelectArmament `0x54e080` does. `autofire key`: ignored with two
weapon slots, toggled with one, three or four; with Hyperspace toggled once with two and twice (no change, both sounds)
with one (WeaponControl::KeyDown `0x56d460`, CustomWeapons.cpp). `small button` (Hyperspace): the
small autofire button of a two-slot ship at location + (97 * slots - 10, 61), 28 x 28 strictly inside, _off and _select2
art with tooltip_autofire, a click and the key toggle it, Off after loading a save with autofire on.
`key cancels`: a key the boxes took disarms mind control and the teleporter, with Hyperspace mind control and hacking but
not the teleporter; the autofire key keeps the teleporter (CombatControl::KeyDown `0x5818f0`, CustomSystems.cpp). `pre cancel` (Hyperspace Lua): a key whose
SELECT_ARMAMENT_PRE cancels still drops the beam being drawn, an empty box's key runs no hook.
`swap keeps arm`: swapping the armed weapon keeps its aim listener, runs no SELECT_ARMAMENT_PRE and the aim goes to its new
slot (WeaponControl::SwapArmaments `0x5683f0`). `release select` (desktop): a press off the bar
released on a weapon box arms it, a release 3 px off the pressed box arms nothing, one 4 px on in the next box arms that
one (ArmamentControl::MouseUp `0x56fab0`). `hsRuntimeProbe("r34-fire5-run")` runs the check
alone, `hsRuntimeProbe("r34-fire5-shots")` returns weapon bar frames of 2, 1 and 4 slots (mouse layout: the small
button away from the mouse, under it, after a click; phone layout) for a pixel check against the button images.

`gameplay-parity`'s `GameplayParityR34Fire6Checks` holds the hacked-weapon pictures (vanilla, F2, F3). `hack sparks`: a
powered weapon in a hacking pulse shows stun_spark_big over its launcher a loop after the hack, at (0, 0) unmirrored,
10 frames in 1 s, then at each end at (0, -(rand % (h - w))) with a random mirror, from the picture stream only; an
unpowered weapon gets them a loop after it is powered and keeps them a loop after it is switched off, level 1, the pulse's
end and a destroyed ship stop them (WeaponAnimation::SetHacked `0x460d60`, Update `0x4609e0`, WeaponSystem::OnLoop
`0x637190` at `0x63727d`, ShipManager::OnLoop `0x4abd40`). `spark draws`: Kestrel and Auto-Scout mounts (rotated or not,
mirrored or not, sliding), laser, beam, missile, bomb and ion launchers: drawn after the launcher in its frame without the
mount's mirror, the mask min(spark, launcher), the frame's bottom rows, first and moved cycles (WeaponAnimation::OnRender
`0x461690`, Animation::OnRender `0x5bc470`). `artillery sparks`: start a loop after the hack (ArtillerySystem::OnLoop
`0x634f20`, at `0x634f9b` before `0x634fd5`), drawn on the mount. `artillery box colour`: SetHackingLevel(2) alone leaves the bar white,
with bUnderAttack purple, in the mouse box, the Hyperspace bar and the touch mask (ArtilleryBox::OnRender `0x4d9ec0`, its read at `0x4da441`,
ArtilleryBarFix). `artillery drain`: charges under a bare SetHackingLevel(2), drains with bUnderAttack. `drone box hack`: a drone in the hangar of a hacked drone system and a drone whose
iHackLevel a script set have a hacked box (DroneBox::GetHacked `0x56d710`).
`hack colour powered`: unpowered weapon and drone boxes keep their colour in a pulse (WeaponBox::StatusColor `0x506a80`,
DroneBox::StatusColor `0x56d760`). `lua sparks` (Hyperspace Lua): WeaponAnimation.iHackLevel and
hackSparks read the launcher's, writes to the place and mirror reach it, SetHacked(0) stops it. `hsRuntimeProbe("r34-fire6-run")` runs the check alone, `hsRuntimeProbe("r34-fire6-shots")` returns 200 x 120
crops of an Auto-Scout's two Heavy Laser I launchers through the first 75 loops of a pulse with the sparks' state, for a
pixel check against the original's frames.

`gameplay-parity`'s `GameplayParityR34Fire7Checks` holds the hacked box and stun sparks (vanilla, F2, F3). `box sparks`:
a hacked weapon or drone box (powered or not, never an empty one) runs stun_spark_big in a paused game too, the first
cycle at (0, 0) the frame's whole width and bottom 39 rows, then at each end (rand % 25, 0), MaskY(rand % 31, 39),
MaskX(0, 69) and a random mirror from the picture stream; kept across HUD rebuilds, stopped by the pulse's end and
started again at the last place (ArmamentBox constructor `0x50cfd0`, OnLoop `0x50bab0`, ArmamentControl::OnLoop
`0x56ff00`). `box spark draws`: from the box location
(the weapon slot's 8 px left, the drone slot), rows counted from the bottom, after the missile and drone icons
(ArmamentBox::OnRender `0x50b2b0`). `dead ship sparks`: a destroyed
ship's weapon sparks stop in the ship's own loop (ShipManager::OnLoop `0x4abd40` SetHacked(0)). `drone stun`: a drone is stunned by its own iHackLevel (Drone::GetStunned `0x76a4c0`). `hacking drone stun`: by the hacking system's hack, not the drone system's (HackingSystem::OnLoop
`0x62dc80`). `drone sparks`: a stunned drone's sparks are the frame's left 32 columns and bottom 32 rows at (-16, -16), a
mirror per cycle, stopped while unpowered (SpaceDrone::UpdatePoweredDown `0x427be0`, RenderDrone `0x422c40`). `hsRuntimeProbe("r34-fire7-run")` runs the check alone, `hsRuntimeProbe("r34-fire7-shots")`
returns crops of the Kestrel's weapon boxes through 220 loops of a pulse and 90 paused, for a pixel check against the
original's frames.

`gameplay-parity`'s `GameplayParityR34Fire8Checks` holds a hacked room's sparks (vanilla, F2, F3). `room sparks`: the
console's sparks loop from the room's creation; a pulse runs stun_spark_big on game time (held while paused), the first
cycle at the constructor's MaskX(0, 35) or rotation 0, unmirrored, then at each end MaskX(rand % 35, 35) in a room one
cell wide or tall, else rand % 4 * 90, and a random mirror; stopped at the pulse's end, a new one at the last place (Room
constructor `0x472790`, Room::OnLoop `0x476bc0`). `hack levels`: the console's sparks for iHackEffect 1 with bUnderAttack, the floor's for 2, neither without
bUnderAttack (ShipManager::OnLoop `0x4abd40`, Room::OnRenderComputer `0x475e10`). `spark draws`: after the fires, doors and the room's
icon, before the crew, in sight or not, a one cell tall room turned -90 about (0, 35), the rotation about the room's
middle, the mask's columns, mirrored (Ship::OnRenderSparks `0x48da00` -> `0x475a50`). `sparks stage` (Hyperspace): layer 2 room animations after the icons, before the sparks (CustomShips.cpp
Ship::OnRenderSparks). `console place`: the console's sparks on both ships and an enemy's computer1.png turned about the
cell's middle, (17.5, 17.5) (Room::OnRenderComputer `0x475e10`).
`hack vision`: an enemy room whose system has bUnderAttack with iHackEffect 1 or more is in sight for the loop, a
script's hack too (ShipManager::OnLoop `0x4abd40`, CheckVision `0x4a05f0`).
`hsRuntimeProbe("r34-fire8-run")` runs the check alone, `hsRuntimeProbe("r34-fire8-shots ...")` returns crops of the
Kestrel's hacked weapons, piloting, oxygen, sensors and doors rooms for a pixel check against the original's frames.

`gameplay-parity`'s `GameplayParityR34Fire9Checks` holds the doors beside a hacked room and the hacked system's icon
(vanilla, F2, F3). `hacked doors`: a system with bUnderAttack and iHackEffect 1 or more (a powered drone's or a script's)
hacks its room's doors and airlocks, the doors system at 2 every door, none without bUnderAttack or with the drone's
hacking system unpowered, on either ship; a hacked door is shut with the purple row's level, sealed for its ship's own
crew, deaf to clicks, and Hyperspace's HACK_DOORS sets or clears it after that (ShipManager::OnLoop `0x4abd40` ->
`0x48c570`, Door::OnLoop `0x471380`, Door::IsSealed `0x4705c0`, CrewControl::OnTouch `0x503a60`). `icon outline`: the outline
purple and steady while iHackEffect is 1 or more, bUnderAttack or not, nothing for a drone whose hacking system has no
power; the icon blue at 2 (ShipSystem::OnRender `0x63a310`, HackingSystem::OnLoop `0x62dc80`). `icon flash`: the tracker holds its 0.75 s end for
a frame, then starts from 0 again: 45 frames a loop at 60 frames a second, 22 blue, the outline for bUnderAttack alone in
the other 23, kept through no hack, a new hack and a pause (AnimationTracker::Update `0x5ba8e0`). `hsRuntimeProbe("r34-fire9-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityR34Fire10Checks` holds the system icon's yellow outline while the system is selected
(vanilla, F2, F3), against the original's selected state in a recorded run. `box hover`: the shields
box's icon square selects the shields, outline (255, 255, 50) over the room's icon; the piloting box (Clickable is
bNeedsPower), the weapons room (Ship::HighlightRoom selects the Room) and empty space select nothing
(ShipSystem::OnRender `0x63a310`, SystemBox::MouseMove `0x4e2d20`). `hotkey`: a power hotkey selects for 8 frames at 60 frames a second from the key's frame, running or
paused, the change made or not (SystemBox::KeyDown `0x4dc9e0`, SystemControl `0x4dd1e0`: keyPressed 0.15 s).
`locked`: while GetLocked (`0x63bc00`: an ion or cooldown lock, a permanent lock, iHackEffect 2) the selection stands
through mouse moves and the hotkey's time waits for the unlock. `precedence`: purple over yellow at iHackEffect 1,
the two by the flash for bUnderAttack alone. `windows`: the event box (a focus window) and an armed weapon
(CombatControl::MouseMove `0x580d30`) deselect the player's box. `enemy boxes`: the enemy's shields and piloting
boxes select their systems, a weapon armed or not. `touch`: a finger on an enemy box of the touch HUD selects its
system as the mouse does, the player's shields stay unselected. `hsRuntimeProbe("r34-fire10-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityR34Fire11Checks` holds Hyperspace's SystemBox events for the enemy's boxes and the
system hotkeys' order against SYSTEM_BOX_KEY_DOWN (vanilla: `enemy hover` alone; F2, F3), as the original raises them.
`enemy hover`: the enemy's shields box selects from the frame's input. `enemy events`: CommandGui::MouseMove hands
CombatControl's boxes the mouse before SystemControl's (CombatControl::MouseMove `0x580d30`): each enemy box's
SYSTEM_BOX_MOUSE_MOVE once a frame in vSystemList order, location (165 + 30 i, 515) (UpdateSysBoxes `0x57ff60`),
(31, 31) for the hovered shields box, (-1, -1) less (747, 0) less the location under the event box. `enemy pre-empt`: a pre-empted move keeps the selection. `enemy render`: RenderEvents.SYSTEM_BOX
with ignoreStatus true for each enemy box (RenderTarget `0x578950`), a pre callback's pre-empt skips the icon.
`keys pre-empted`: every player box's KEY_DOWN pre-empted, the shields' and medbay's keys change neither power nor
selection, the teleporter's and cloaking's add a bar and select without an event (TeleportBox::KeyDown `0x4dceb0`,
CloakingBox::KeyDown `0x4dcbd0`), the cloak and the battery start (BatteryBox::KeyDown `0x4bc260`). `power_1`: its SYSTEM_BOX_MOUSE_CLICK before every
KEY_DOWN, which cannot stop it; a MOUSE_CLICK pre-empt stops the bar, not the selection (SystemControl::OnKeyDown 1.6.9
`0x4b9020`, ForceMouseClick `0x4ce5c0`). `order`: the medbay key's events box by box in bar
order, the click right after the medbay's KEY_DOWN, none for the teleporter's, cloaking's and doors' boxes.
`hsRuntimeProbe("r34-fire11-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityR34Fire12Checks` holds Hyperspace's SystemBox events once a frame, for every key, for the
clicks and the hangar, and the running battery's lock (vanilla: `battery` alone; F2, F3), as the original raises them.
`battery`: the battery key locks the battery while it runs (start `0x62e410` LockSystem(-1)): box locked, lock count -1,
the white padlock drawn, Lua GetLocked true and iLockCount -1, the battery key no KEY_DOWN; the stop with nothing hostile
around leaves it unlocked (SetSafe `0x49b5b0`). `once a frame`: one GUI_MOUSE_MOVE and each box's
SYSTEM_BOX_MOUSE_MOVE once a frame, the enemy's first, still, moved and clicked (CommandGui::OnLoop's one MouseMove). `keys`: F9, bound to nothing, raises KEY_DOWN 290; Shift alone 304
with shift false, F9 with Shift held true (CApp::OnLoop `0x402350` shift_held); the upgrades key none; Escape closing the
upgrades or the menu 27, opening the menu none (CommandGui::KeyDown `0x534820`). `clicks`: SYSTEM_BOX_MOUSE_CLICK for every box but the teleporter's, cloaking's and doors', a click on the
teleporter's box too, and not the running battery's (MouseClick `0x4da8e0`, `0x4dab10`, `0x4d8c00`, `0x4bc1b0`). `hangar`: the shown ship's boxes get CONSTRUCT_SYSTEM_BOX at (360 + 38 i, 425), bPlayerUI false, in
CreateSystemBoxes' order, one RenderEvents.SYSTEM_BOX each a frame with ignoreStatus true, no move over them, again for
another ship shown; a hangar only listing ships none. `hsRuntimeProbe("r34-fire12-run")` runs the check alone,
`hsRuntimeProbe("r34-fire12-shots")` draws the battery, flagship and hangar crops compared with frames of the original.

`gameplay-parity`'s `GameplayParityR34Fire13Checks` holds the hangar's arrow keys with one ship, Hyperspace's hangar reactor
box and hangar ShipManager, and the battery after an ion hit (vanilla: `battery` and `hangar keys`; F2, F3), as in the
original. `battery`: a level 1 battery hit by an ion is off the next frame with batteryStop, its
lock lifted in a safe place (BatterySystem::OnLoop `0x62e750` stops a battery that no longer functions); a level 2 one runs
on at half power (2, then 4), its key does nothing while it runs, and the start the enemy's AI calls every frame (`0x62e410`,
ShipAI `0x625c50`) starts the 30 s again and locks it (-1) without batteryStart; a broken battery is not started. `hangar keys`: with only the Kestrel unlocked, Right and Left
build it again in Hyperspace, new names and new boxes (CustomShipSelect.cpp ShipBuilder::OnKeyDown, CycleShipNext/Previous),
nothing in the original (OnKeyDown `0x4f1bd0`); Multiverse's one custom ship stays as it is (there the original destroys the
shown ShipManager and runs no frame after the key); Up and Down nothing.
`reactor box`: none in a fresh hangar under showReactor false, one after a flight frame applied altMode (MoreInfoButton.cpp).
`hangar ship`: each box's pSystem is the system of the hangar's ShipManager, shipObj 0 with the native power and health, `ships.player` that ship with
its 3 crew, `ships.enemy` nil, and under Multiverse Kestrel A's eight boxes before its own Kestrel's, `ships.player` Kestrel A
(hideFirstShipPage) (CreateSystemBoxes, Global::GetShipManager).
`hsRuntimeProbe("r34-fire13-run")` runs the check alone, `hsRuntimeProbe("r34-fire13-mods")` lists the Lua errors the loaded
scripts raise over each hangar ship and a few fights.

`gameplay-parity`'s `GameplayParityR34Fire14Checks` holds Hyperspace's hangar ShipManager as the original's lives (F2, F3; vanilla
has no Lua and passes), compared with recorded runs of the original's hangar (Hyperspace with the
Kestrel, Multiverse with Rhyme A); the check opens the hangar as a new process does (no ship shown before). Each event
comes as the original raises it. `open` and `Right`: each build raises CONSTRUCT_SHIP_MANAGER, CONSTRUCT_ROOM, CONSTRUCT_SHIP_SYSTEM in
CreateSystems' order, CONSTRUCT_PROJECTILE_FACTORY (Rhyme A: each artillery's right after its system's), CONSTRUCT_CREWMEMBER with
its ids (101..103, then 104..106; Rhyme A 107..109), one loop (CREW_LOOP, SHIP_LOOP), then the boxes' CONSTRUCT_SYSTEM_BOX. `frame`: MAIN_MENU around SHIP_MANAGER, SHIP_HULL with SHIP_ENGINES, SHIP_FLOOR, SHIP_BREACHES,
SHIP_SPARKS, three CREW_MEMBER_HEALTH, then the boxes' SYSTEM_BOX, and the loop. Three frames whose
SHIP_LOOP draws random32 leave the run's streams as they were. `run`: the run's start raises no constructor event and its ship is
the hangar ship's userdata, with ship.table, every system's and crew member's table holding what the last build's and the
hangar loop's handlers wrote. `draw` (F3): Rhyme A's main
thruster glows red, a room's chaos floor and the chaos floor under Multiverse's preview shade have native's colours. `hsRuntimeProbe("r34-fire14-run")` runs the check alone, `hsRuntimeProbe("r34-fire14-mods")` lists the
Lua errors the loaded scripts raise over each hangar ship, a run started from the hangar and a few fights,
`hsRuntimeProbe("r34-fire14-shots")` draws Multiverse's hangar and Rhyme A's for comparison with frames of the original, with the arguments and turns of
Rhyme A's SHIP_ENGINES callbacks as the original raises them.

`gameplay-parity`'s `GameplayParityR34Fire15Checks` holds SET_BONUS_POWER, the hangar's CHOICE_BOX and the hangar's teleporter
pads and floor grid as the original's (F2, F3; vanilla, without Lua, the grid only). `hangar`: the open's builds and every frame raise SET_BONUS_POWER once per
system of vSystemList in its order, before the crew's CREW_LOOP and SHIP_LOOP (Kestrel A 6, 8, 7, 5, 2, 0, 1, 3;
Multiverse's Kestrel 8, 1, 5, 2, 6, 7, 0, 3 and Rhyme A's 13 systems), and a frame ends MAIN_MENU with one CHOICE_BOX
after the system boxes. `flight`: each loop of the player's
ship and a spawned enemy raises it once per system, a power change none, a Lua `SetBonusPower(1, 0)` one with its amount, and a
PREEMPT keeps the bonus. Rhyme A in Multiverse's hangar: the teleporter's pads are off (the reactor is spent
before it) and a floor grid line over the chaos floor is 3/4 of its neighbours in red. Vanilla: Lanius A's grid line over a room its crew left airless is 3/4 of
the low oxygen stripe, 189,107,100 (native 1.6.14 hangar frame).
`hsRuntimeProbe("r34-fire15-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityR34Fire16Checks` holds the hangar's preview and the profile (vanilla, F2, F3): the hangar
opened and switched twice with Right leaves the profile as it was (the list tutorial pinned), the hangar having built its
ShipManagers with their crew where Hyperspace's Lua runs (a build must not count its crew as a run's recruits: the
original's ScoreKeeper::AddCrew is called by CreateNewGame, ModifyResources and CrewStoreBox::Purchase only). `progress`'s run statistics check names the first change of a hangar preview that changes the
profile. `hsRuntimeProbe("r34-fire16-run")` runs the check alone.

`gameplay-parity`'s `GameplayParityCrewlessChecks` holds ships without a starting crew (vanilla, F2, F3):
`everyPlayerShipStarts` (player ships of the loaded data, all layouts: the run starts, two seconds on it is not over,
a ship without living crew of its own is automated, and those ships are exactly the ones the data gives no crew; with
up to 60 ships every one is started, with more, as Multiverse's 342, the ones the data gives no crew or an
`autoShipForce`, 14 of them, because `tests/hs-ships.mjs` (on F3) asks the same of each of the 342 it
starts anyway, and 342 more runs would not fit the page's memory),
`crewlessBlueprintIsAutomated` (a blueprint without crew as the player's ship, in vanilla data too),
`automatedShipHasNoDeadCrew` (an automated ship outlives its last crew member; the same ship not automated ends),
`deadCrewEndsTheRun`, `cloneBayAndCrewAway` (bodies in a working clone bay and a crew member aboard the enemy count,
a destroyed clone bay and that crew member's death end the run), `automatedShipFlies` (the manned dodge, the FTL
charge, the engines' manning level, self-repair, save and load) and `automatedShipShowsItsManning` (the crew slot of
sensors and doors, no unmanned line in the tooltips, sensors and doors one level up with their manned line, the FTL
button's pilot light, bManned for a script), `dismissNeedsTwoCrew mouse` / `touch` (the first crew
box's Dismiss, and on the touch layout without Hyperspace the DISMISSAL box, open the confirmation with two crew, not
for the last one; under Hyperspace also for the last one on an automated ship and in the over-limit box) and
`autoShipRandomCrew` (Hyperspace: an automated ship without crew of its own gets the woman named by
`autoship_dismissed_crew_name` when a script asks for a random crew member, or a transformRace event while its crew is
aboard the enemy, under Multiverse also its TEMP_OBYN_JUMP_CONVERT on the Auto-Cruiser; a crew loss or a transformRace
with no crew at all adds nobody). The same automated starts, crew screens and random crew picks are compared with
recorded runs of the original.

`gameplay-parity`'s `GameplayParityPsW1Checks` holds the fleet rules (UpdateDangerZone, RenderLabels):
a jump takes the beacons inside the zone in list order, with the fleet events that overtaking them one by one in that
order gives, and holds the centre at 60 (a wait does not); a warning mark stays when the next move's reach shrinks and
goes when the fleet takes the beacon; the next sector starts with the pursuit modifier the old one left.
`GameplayParityGen3Checks` also compares every map of all eight sectors with recorded 1.6.14 runs of the original
(each map's events and, as a second fingerprint, its places and links; the AE-off ones run only when gameplay-parity
runs with Advanced Edition off). The map after reveal_map, distressBeacon, modifyPursuit and secretSector, the warning
marks and a jump's fleet move, the hold at 60 and the split all-node view are compared with recorded Multiverse runs of
the original.

`gameplay-parity`'s `GameplayParityPsW3Checks` holds store and requirement rules (vanilla data):
a choice's req counts each weapon, drone and augment once and never the cargo hold, between its lvl and max_lvl
(QUEST_CREWDEAD_START_2 with BOMB_FIRE in the hold, then in a slot; CreateChoiceBox with ShipObject::HasEquipment), and
the vanilla store asks before a clone bay replaces the medbay (or the reverse) and before an eighth main system
(SystemStoreBox::Activate), where Escape closes the whole store; a weapon dragged from its slot to the hold leaves no
gap (WeaponSystem::RemoveWeapon, every mode). These cases, the store's and the ship window's InfoBoxes and equipment
drags match frames of 1.6.14 and, with a fixed custom store and BOSS_REPAIR_STATION's map label, of
Hyperspace and Multiverse.

`gameplay-parity`'s `overflowAugmentStore` step runs under mods too: a fourth augment on a full ship goes to the over-capacity
box, and the store's buy and sell tabs draw with the mouse and touch layouts. `tests/hs-store-overflow.mjs` (F3) plays this
case: three augments, Multiverse's `SYLVAN_DESTRUCTION_2_SHIELD` (Merchant's Shield), a store, its sell tab. The
original shows the same over-capacity box there with the sell box below it.
Its `overflowStorePurchase` step (also under mods) fills every weapon, cargo and augment box, then checks that the store's
weapon, drone and augment boxes are inactive, in the vanilla store and a Hyperspace custom store, with the mouse click and
the touch layout's BUY: nothing is bought, nothing goes to the over-capacity box, the purchase does not throw; the mouse
layout's hover shows `max_weapons`, `max_drones`, `max_augments`. Multiverse's
multipleOverCapacity changes only the event rewards (`Equipment::IsCompletelyFull`), not the store boxes' own room test,
as in the original. With a cargo box free the weapon is bought into it, and a drone control bought with the hold
full gets its drone in its own drone box.
Its `GameplayParityNoWeaponsChecks.run` step (also under mods) takes the Kestrel's weapon and drone systems away: a
weapon from the console path or an event's reward and a drone go to the hold, never to a hardpoint (Equipment::AddWeapon
needs the weapon system), the next weapon with the hold full to the over-capacity box, the equipment screen has no weapon
or drone boxes, and a save holding a hardpoint weapon without the system loads with it in the hold, as in the original.
`tests/hs-mv-tutorial.mjs` (F3) compares Multiverse's tutorial with the original's, see [TUTORIAL.md](TUTORIAL.md#multiverse-tutorial).
`tests/diagnostics-full.mjs` runs the Tests page's All tests as a player would (no `navigator.webdriver`), optionally with
Hyperspace and Multiverse added through the Mods panel (`DIAG_MOD_FILES`, `DIAG_ONLY=<ids>` for a part); it is not in a
suite and, with Multiverse, takes several GB, so it runs alone.

## Debug console

[CONSOLE.md](CONSOLE.md). `ConsoleTest` (`android :app:testDebugUnitTest`): every command of both consoles is in the
one list once, the clashes keep Hyperspace's command under the name (ours under `dev-`), names match in any case, the
Hyperspace-only ones answer so in vanilla, the line edits as HS's TextInput (cursor keys, 480 characters, invertCaps),
the gating rule, the `>_` button's place arithmetic; `get` and `unlock` (the port's own commands, the only ones that
glow), every command's group and examples, the reference generated into CONSOLE.md (`CONSOLE_DOCS_WRITE=1`
rewrites it), help's search, the names (English, underscores, ids for shared names, the current language,
short names, words), where `*` is allowed and what it matches, and `get`/`unlock` without a name or with a wrong kind;
no `get ship`, keys `<name>_<ID>` for shared names (each key one item, the shared name the one a store gives),
the full-equipment refusals (`ConsoleCheats.refusal`: one item and one augment waiting at a time, crew over the limit,
none under multipleOverCapacity), Escape and the unshifted `` ` ``/hotkey close the console, Shift+`` ` `` types `~`;
the scroll (`ConsoleScroller`: a wheel notch glides to exactly its pixels, never
back or past, a trackpad's small steps add up at once, the ends stop dead; a drag follows the finger and its fling
slows evenly to a stop; a press stops a moving list where it was drawn; held still, no fling; no time, no move), the
clip (`ClipRect`: game units to framebuffer pixels at two pixels a unit and one, rows from the bottom, nested clips
intersect) and the keys in a list (Down selects, Up from the top drops it, Enter takes it, a new search drops it).
`tests/console.mjs` in the image, vanilla and on a modded
fixture: the setting off
(vanilla closed; Hyperspace `\` only, ``` ` ``` its speed key, `<console enabled="false"/>` closed), the Logs page's
setting (Console button, both keys), typing with Left/Home/End, Up, `help`, then the Hyperspace and original commands
run with their effects read back (`consoleProbe`) and the Hyperspace-only ones; `get` and `unlock`: each picker's
items against the names read straight from the run's blueprint files (`consoleItems`), the items by name through the other
commands (each answers "Granted: ..." and where), a shared name (`Fire_Beam`, `Artemis`), the art check of every picker
(vanilla: only ARTILLERY_FED, ARTILLERY_FED_C and CRYSTAL_1 lack art; shared names end in the id; Multiverse's hidden
augments listed), the full equipment in a new run (a weapon and an augment past capacity wait in the over-capacity
box with the equipment screen open, a second is refused in vanilla and kept under Multiverse's multipleOverCapacity,
a crew member past the limit then a refused one), a wildcard unlock, every picker on screen (a click gets one, the wheel scrolls, typing searches), the
suggestions' scroll, help's reference, and all of it after Save and close and Continue with the unlocked layout in the
hangar's list; at 1280x720 the weapon picker takes most of the screen with three rows and more, its tiles
centred; scrolled so a row is cut 60 pixels into its art, that row is drawn from the view's top edge exactly as it
looked unscrolled (read from the canvas), the window's background shows where the gap between rows is, the header
above the view is unchanged (the clip); the wheel scrolls by the event's pixels and stops at the ends; a mouse drag of
120 pixels scrolls 120 and gets nothing; the scroll bar's thumb drags and its track pages; Page Up/Down; Down and
Enter get the selected crew member with the picker staying, Escape drops the selection first; a 2560x1440 window;
every picker and help scrolled half a row; frame strips of a wheel and a drag (`console-*-strip-*.png`, with the
engine's per-frame scroll, `consoleProbe().trace`, logged as steps, frame times and pixels per millisecond, checked
for one direction and no step over half the way); an empty picker says why, inside the panel (`get weapon`
then ` zzqx`: "Nothing matches 'zzqx'."; under plain Hyperspace, with `CONSOLE_PART=empty`, which
runs only up to this part: `unlock achievement` has none of Hyperspace's own, "This run has none."; the picker's grid
probe gives the message and its place as `emptyAt`); screenshots in `/out`. The Android
switch and button are checked on the emulator (one finger through `adb input`); the
emulator checks cover phone and tablet shapes, flings, a tap on a moving list and frame strips from `screenrecord`; the debug build's `console-panel` and `console-trace` broadcasts log the panel
and the scroll of the last frames.

## Over-capacity boxes

`tests/overcap.mjs` (vanilla, F2 and F3): a new run, the debug console's get past three augments, past full cargo (both boxes in use) and past the
crew limit, with screenshots of each. `BrowserEngine.overcapProbe(touch, action)` lays the open ship window out for the
mouse or the touch layout and gives its boxes (`ShipWindow.diagnosticOverCapacity`). Mouse layout: the item and augment
boxes at the original's place (Equipment::SetPosition, (-275, 100), both at once as the original draws them; one under
Multiverse's multipleOverCapacity), the crew DropBox at CrewManifest's (-275, 100), Hyperspace's extra crew box at x 146
right below it (CustomCrewManifest::OnInit). Touch layout: one box at a time, the
pager's two arrows and its other page, every box on the 1024 x 768 HUD block and clear of the window and Accept. Both: a
box and a dismiss button for every crew member, none under the over-capacity box, the touch layout's dismiss
confirmation on the screen, and the extra one dismissed with its button and Yes. Touch without Hyperspace: a crew box
dragged onto another keeps the order (no reorder on the crew screen; Hyperspace's swaps). Touch without Hyperspace: the iPad's
DISMISSAL DropBox (`dismissBox`, at the iPad's (600, 500) of the crew window) on the screen and clear of the boxes (none
under Hyperspace); on the emulator a
crew box carried onto it lights it (`dismissHot`) and, lifted there, opens the dismiss confirmation; the item waiting in
the over-capacity slot and an owned one change places, carried either way (`items` lists every item box). On the emulator:
`tools/android-touch/overcap.mjs` ([ANDROID.md](ANDROID.md#testing)).

## Window places

`tests/window-places.mjs` (vanilla, F2 and F3): a new run on the Kestrel opens the ship window (upgrades and equipment tabs), a store (`STORE`), the
star map, the pause menu and the options, an event (`EVENT ASTEROID_EXPLORE`), the sector map (`EXIT`) and the game over
(the crew killed), takes a screenshot of each and reads its rectangle (`debugSnapshot().windowRect`). `consoleProbe().screens`
gives CommandGui::OnLanguageChange's system levels box widths and the ship and store windows' x
([HS_UI.md](HS_UI.md)): compared with the rule and with the original's 335 (vanilla, plain Hyperspace) and 325
(Multiverse),
the equipment tab's item box (`consoleProbe().screens.equipmentInfo`: x + 600, top 134, 323 wide, the first weapon
hovered), and every other window at the original's place (their frames' edges equal to the original's).

## Screen layout

Settings for [HUD_LAYOUT.md](HUD_LAYOUT.md), on every fixture (vanilla, F2 and F3, and the
engine mode `hud-layout`):

- Engine mode `hud-layout` (`BrowserHudLayoutDiagnostics`): touch canvases 1024, 1365, 1647 (a 19.3:9 phone), 1707 and 1920
  ×768 and desktop views 1920×1080, 3088×1440, 2376×1080, 2560×1080 and 1600×1200, each in Original, Wide and Custom with
  a fixed enemy (the first ship of four or more rooms by name). Checks: the frame's shape; Original's shifts zero; every
  group on the frame; no overlap Original does not have; the player's rooms covered no more than in Original; the ships
  apart by at least Original's gap; the enemy's rooms inside its box; taps (touch) and hovers (mouse) on every control at
  its drawn place, refused at its old one; the arranger (a drag snaps onto the middle line, Done keeps it, the text form
  reads back, Cancel drops a move); the arranger's words have their glyphs in every language's fonts or fall back.
  Mods ([HUD_LAYOUT.md](HUD_LAYOUT.md#mods), `BrowserHudLayoutElementDiagnostics`, mouse cases): Hyperspace's target hull
  number in the drawn target box's top strip, its version label and a `topright` triggered-event box at the frame's top
  right corner, a `default` one in the status bar's place (found by their pixels); a test script's marker in each Lua HUD
  render event drawn with its group (or where it was, in none), the mouse it reads there and a click's x, y its own
  point, the old place refused; a TutorialArrow with the group its tip points into; a full-frame rectangle covers the
  frame; Multiverse's speed buttons with the status bar, pressed by a click on their drawn place, not on the old one.
  Touch: the version label and every TouchExtras piece in its group's place.
- `tests/hud-layout.mjs`: the website in Chromium at 16:9, 19.3:9, 2.2:1,
  21:9 and 4:3 windows in each mode: canvas = frame, the same layout checks through `hudLayoutProbe()`, real mouse hovers,
  the arranger by mouse (snap, Done, `localStorage`, Escape cancels), a reload keeps Custom, Reset, Original again.
  Also the hull number and version label by the page's pixels, script pieces and HS elements inside their groups,
  Multiverse's speed buttons by a real click (F3), the arranger listing the setup's own pieces, the places kept for this
  setup only (another setup's left as it was). Screenshots
  `hudlayout-<fixture>-<mode>-<size>.png`. `web/self-tests.mjs` (`HUD layout per setup`): setups apart, the old single arrangement moved.
- Android: `HudLayoutTest` and `SetupPlacesTest` (unit) and `node tools/android-touch/layout.mjs` on the emulator
  (`wm size` 4:3, 16:9, 19.3:9, 20:9, 2.5:1; `adb input tap` on a system, a crew box and the jump button; the old single
  arrangement moved to the vanilla setup; the arranger by `input swipe`, kept as `places@vanilla`).

## Android update check

`UpdateCheckTest` (`android :app:testDebugUnitTest`): version parsing and comparison, the once-a-day rule (failures
count), Not now per version, the ETag and a 304, the setting off making no request, which releases are offered, and
GitHub's real answer shape. On the emulator, a debug build against a stub instead of GitHub
([ANDROID.md](ANDROID.md#updates)):

```
python3 tools/android-update/stub.py --tag v2.0.2          # 127.0.0.1:8765, the emulator's 10.0.2.2; prints every request
adb shell am broadcast -n dev.ftl911bob.unofficial/ftl.android.app.debug.ConsoleReceiver --es cmd "'updateurl http://10.0.2.2:8765/latest'"
adb shell am broadcast -n dev.ftl911bob.unofficial/ftl.android.app.debug.ConsoleReceiver --es cmd "'updatereset'"
curl http://127.0.0.1:8765/set/v2.0.1                     # or /set/noapk/<tag>, /set/status/403
```

Reopening the launcher (`am force-stop`, then `monkey -p dev.ftl911bob.unofficial -c android.intent.category.LAUNCHER 1`)
runs the automatic check when it is due; `updatereset` makes it due. Covered: the banner for a newer tag, Download opening
the stub's page in the browser, Not now still hidden after a restart, nothing when up to date or offline
(`cmd connectivity airplane-mode enable`), Settings > Check for updates in both states, the stub's log showing only
`Accept`, `X-GitHub-Api-Version`, `User-Agent` and from the second request `If-None-Match` (a 304), and `adb logcat -s
FTL-Update`. Phone and tablet shapes come from `wm size` and `wm density`.

## Hyperspace More Info

- Web: `tests/hs-crewui.mjs`'s `tooltip` part runs `BrowserHsMoreInfoDiagnostics` under Hyperspace (on F3): the mode waits for CommandGui::OnLoop; the button's hover tooltip, a click and the right Alt hotkey
  toggle it; on, the crew tooltip of an own crew member and of a Lua-added boarder lists the race's powers and the
  weapon slot tooltip is the stat list; off, both follow hyperspace.xml; a save and load keeps the mode.
- Android: `MoreInfoTest` (unit) and `tools/android-touch/moreinfo.mjs` on the emulator ([ANDROID.md](ANDROID.md#testing)).
- Native: every place on and off, and the hangar's reactor box before and after a run, are compared with recorded runs
  of the original on Multiverse and on Hyperspace alone.

## Android multi-touch on the emulator

`adb shell input` has one finger, and a Google Play image refuses `adb root` and `sendevent`. The emulator's own gRPC
`sendTouch` needs neither: it writes multi-touch protocol B to the guest's virtio touchscreen, so real fingers go through
the kernel, EventHub, InputReader and InputDispatcher into the app. `tools/android-touch/` calls it (Node only, no packages).

```
emulator -avd <avd> -read-only -gpu host -no-window -port 5570 -grpc 8570
cd android && ./gradlew :app:assembleDebug && adb -s emulator-5570 install -r app/build/outputs/apk/debug/app-debug.apk
node tools/android-touch/run.mjs --serial emulator-5570 --grpc 8570 --out <dir> [--only name,name] [--list]
```

It needs `ftl.dat` already imported on the device, opens the game itself, and starts each scenario with a new run and a
spawned enemy. The debug-only `TouchProbe` answers with the game's state, and `<dir>` gets frames with the fingers shown
(`show_touches`); the check does not judge the pictures. Exit code 1 on any failure. The scenarios cover beams, odd
cases, cancels, rotation, border fingers, doors and hold tooltips. The scenarios assume the screen's default fit.
`getevent -lt /dev/input/event2` on the device shows the raw events. The touch HUD's desktop elements (TouchExtras) have
their own one-finger script, `tools/android-touch/extras.mjs` ([ANDROID.md](ANDROID.md#testing)): places, taps, the
Multiverse storage crate's rule, the shelf's alignment and frame-to-frame stability. `tools/android-touch/tutorial.mjs`
checks a Lua tutorial's arrows and outlines on the touch HUD (Multiverse's lessons, [ANDROID.md](ANDROID.md#testing));
`TouchPointersTest.arrowKeepsClearOfTextBoxesOnlyNotOfTheRestOfTheStage` (on 4:3 an icon drawn in the lesson's render
stage, such as Multiverse's add-on icon, must not send the toggle lesson's arrow onto the crew list), and
`tools/android-touch/reorder.mjs` the touch crew reorder (a held box slid to another place; a tap, a hold lifted in place
and a quick slide still select or paint), `tools/android-touch/zoom.mjs` Settings > Pinch to zoom with two real fingers (it writes the setting itself; `--off` for
the setting off): a pinch's fingers never reach the game, a held finger on the zoomed picture is the canvas point under it,
zoomed taps and a slide on a crew box, the minimap's map, bar (kept) and 1x, two-finger taps; frames at 1x and zoomed;
and `tools/android-touch/hud.mjs` the status bar's warnings, a
finger slid from empty space onto a crew box, and adb's keys with the system keyboard staying down. `TouchRouterTest` (`:app:testDebugUnitTest`) is the
quick check of finger routing, at the engine's call only.

## Mod scripts' libraries

`node tests/hs-lua/libs.mjs` runs a probe script in the runtime and compares each row with the values the original
gives (`tests/hs-lua/libs-native.txt`); a row that differs on
purpose is listed in the test with the sandbox's value and its reason. Then the sandbox: no path out of the folder,
no shell or environment, the 50 MiB cap, the instruction cap with a script's hooks (cleared, replaced, a loop inside a
hook, coroutines), the debug library's limits, os.exit and the folder kept per account. `node tests/hs-lua/lua-scan.mjs`
(unit suite) and Android's `LuaScanTest` run the launcher's scan on `tests/hs-lua/lua-scan-cases.json`.
`tests/mods-scripts.mjs` (menus suite; screenshots in `MODSCRIPTS_OUT`) plays a test mod in Chromium and Firefox:
the question, Don't run, Run, the script's file in IndexedDB, os.exit's message, the Mods panel's folder, Ask again,
Clear, and that the browser has no sandbox switch. Android on the emulator: [ANDROID.md](ANDROID.md#testing).

## Packaged integration runner

The app image includes Node and Playwright's Chromium and Firefox.
It runs the checked-in scripts against disposable loopback server instances,
fresh account databases and separate encryption keys under `/tmp`. Only prepared
game assets are shared, read-only. Firefox uses a private virtual display in the
container; it does not open a window on the host's desktop. Container browser
checks do not measure performance.

| Group | Scripts |
| --- | --- |
| Browser modules | `audio.mjs`, `frame-pacer.mjs`, `diagnostic-export.mjs`, `resource-cache.mjs`, `dat.mjs`, `mods-merge.mjs` (mod merge against ftlman ground truth, see [mods](MODS.md); also the Hyperspace check's rule and picker hint), `mods-mega.mjs`, `saves-client.mjs` (the page's syncer over the real `savecore.js` and an in-memory account: offline then sync, conflicts, locks and overrides, tabs, deletions, limits, profiles; see [saves](SAVES.md)), `hs-lua/lua-scan.mjs` (the launcher's scan of mod scripts) |
| Security | `server-security/Ftl.SecurityTests.csproj`, `security.mjs`, `accounts.mjs`, `account-recovery.mjs`, `onboarding.mjs` (consent and mode cookies, registration, persistent sessions, account deletion, single bootstrap admin), `mods-security.mjs`, `saves-v2.mjs` (the saves API of save model 3: revisions, locks and overrides, snapshots, tombstones, profiles, limits, account isolation) |
| Browser menus and launcher | `session-ui.mjs`, `saves-softlock.mjs` (a save locked to its mod files by hash; `SOFTLOCK_HS_FILES=<files>` runs it on real ones, `SOFTLOCK_FILL_QUOTA=1` measures a real quota refusal in Chromium and stops there), `menus.mjs`, `tutorial-ui.mjs`, `launcher.mjs`, `diagnostics-ui.mjs`, `diagnostics-assets-ui.mjs`, `resource-cache-ui.mjs`, `local-mode.mjs` (first visit, local-only saves, move to account, account panel, Sign out's question: Cancel and Sign out, the unsynced line, the other pages' header), `mods-ui.mjs` (mod library, modded launch and saves, unchanged vanilla launch), `mods-browser.mjs` (catalogue downloads, local files, saves with mods, the "Hyperspace mod without Hyperspace" warning: both choices, the download permission with sign-in, unreachable and failed cases, an existing save through its Mods dialog, New save), `mods-play.mjs` (a Slipstream data mod without Hyperspace, played), `mods-move.mjs` (a run moved between Hyperspace, Multiverse and no mods), `mods-scripts.mjs` (mod scripts' sandbox, see [above](#mod-scripts-libraries)), `saves-browser.mjs` (save model 3 in the page: offline play then sync, missing content, two tabs, another device's override, both conflict choices, Verified/Custom mods and "missing mod", migration of the old browser stores) |
| Diagnostic recording and recovery | `diagnostics.mjs` |
| Unavailable diagnostic storage | `debug-storage.mjs` |
| HTTPS production behavior | `production.mjs` |
| Complete engine matrices | `baseline.mjs` |

Each script receives a fresh fixture where needed, so login rate limits, accounts,
leases and saves do not leak between suites. A new fixture has only `admin`; the
runner creates `user01`..`user10` with `create-accounts`, and UI tests start as a
returning visitor (`tests/lib/onboarding.mjs` sets the consent and cloud cookies). The launcher UI check inside the
runner cannot recursively start another runner. Script names are fixed; the API
does not accept arbitrary commands or paths.

One server job runs at a time per application instance. Its owner alone can read
or stop it. Running jobs continue if their page closes; reopening Tests resumes
the owner's latest running job. Server jobs have a twenty-minute ceiling. The
latest sixteen job reports and bounded logs live in application memory, surviving
page reloads but not container restarts; export results to retain them. Browser
case results are local to the page. Temporary fixture files are removed after
completion or cancellation. Browser profiles and caches use the same job-scoped
temporary directory, including when a running browser is killed. Container
shutdown also terminates a running job.

The Compose `/tmp` limit is 512 MiB for temporary browsers and fixtures.
`FTL_TEST_RUNNER_ENABLED=false` disables integration jobs; in-browser checks and
benchmarks remain available. The packaged browsers increase image size.

## Comparisons with the original game

Many checks are compared with recorded runs of the original game (FTL 1.6.14, Hyperspace 1.23.2 and Multiverse).
`hs-mv-tutorial.mjs` and `hs-store-overflow.mjs` run on F3 data, `native-import.mjs`
on vanilla, F2 and F3 with a set of original saves.

Repeatable probes: the Hyperspace probe (`BrowserHsWp5CrewDiagnostics`, `hsRuntimeProbe("wp5-crew <probe ...>")`) runs
every phase synchronously in frames of 1/60 s, so the machine's speed reaches it only through what the page left before
it. `<probe rng="n">` starts both simulation streams, Hyperspace's run-seed source and the script timers' goals from n;
every probe starts a fresh Lua state with the session's scripts (after `rng`), the Lua clock as after a steady run
(`LuaFps.steady`: no SpeedFactor, frame count or RunningTime of the page's real frames or of an earlier probe) and
without the crew definitions a lookup inserted (CustomCrewManager::GetDefinition). So the same `rng` gives the same rows
alone, beside other jobs, starved and after a wait in the main menu, as the first or a later probe of a page.
`<probe fps="f">` runs the phases at f frames per second, the same game time.

Events and choices: the vanilla gameplay-parity mode's `choice rules` step (`GameplayParityVanillaNativeChecks`) holds
1.6.14's answers: the repair station's choices at 0/3/8/12 hull damage, a stealing Continue open with no scrap,
TRADER_UPGRADES_LIST's max_group survivor and order, and LOADEVENT leaving no unique event used. On Multiverse every
choice box (types, texts, the end of the box text) and the ship after one event per operation (resources, crew, systems,
weapons, cargo, augments, boarders, the `<system>` reward and its warnings) match the original.

Hangar, ship start and progression: the `unlocks` mode ends with `GameplayUnlockPsS1Checks` (vanilla, F2, F3). It runs
an event's `<unlockShip>` through the event box as 1.6.14 does: a new ship adds its unlock line, "Ship Unlocked!" and
the quest achievement; the same event again adds nothing; a ship unlocked another way (the console's SHIP) gets no line
and no ship popup, only its quest; a harder difficulty earns the quest again with its popup, an easier one nothing; with
the achievement popup option off vanilla still shows the ship popup (Hyperspace does not). Scrap Hoarder at 599/600
scrap and on the Kestrel follows the original. In vanilla it then starts all 28 layouts and compares each with the
original's start: reactor, hull, resources, systems' levels and
reactor power, each crew member's race, room and slot, weapons, drones, augments. On F2/F3 it wins a run with an event's
`<win>`: the ship's victory and the event's victory type, no ACH_WIN_* and no flagship type (HS CustomEvents.cpp), and a
new game resets the type. The Hangar & AE diagnostic checks that the ship list's type tabs do not hover under its
tutorial (ShipSelect::MouseMove) and which Stealth C rooms its Slug lights without sensors (native hangar frame).
`tests/ui-presentation.mjs` checks that the Start box covers Crystal A's hull, as in the original's hangar
(ShipBuilder::OnRender draws it after the ship), the Kestrel A medbay image at 0.75 alpha and Rename lit while a name is
typed. `tests/hs-hangar.mjs` on F3 writes the seed box's frames (`seed-*.png`, the canvas at 1280x720).

Lua runtime: on Multiverse every InternalEvent and RenderEvent callback (which fired, with what argument types, in which
order), what returns do, the registration and SWIG errors scripts meet, the Lua libraries and globals, the weapon and
drone boxes, a fight's `lastTargets` and `DamageTarget`, a Lua clone bay and the enemy after its escape behave as in
the original; a shot past the player's shields meets DamageArea's dodge roll, so whether it hits may differ.
`tests/console.mjs` checks `LUA` on F2 without mod scripts.

Multiverse end to end: each Multiverse script, in a state that triggers it, changes the same things at fixed game times
as in the original (load-time tables, map links, augments, armor, weapons in a fight, artillery targeting, the temporal
AI and box, out-of-fight healing, atmosphere breaches, tooltips, hotkeys, `gui.choiceBox`, surrenders, environments,
hull animations). The full-run policy (`BrowserHsFullRunDiagnostics`) skips Multiverse's
toggle menu and Sylvan hailing himself, two choices that lead back to the same box.

## Test helpers

- **Hangs** (`tests/lib/hang.mjs`): with `FTL_HANG_S` each positive Playwright wait and each test deadline gets at
  least that long; one that still runs out fails as `HANG after N s at <file:line>`, a hang, not a failed check.
  `FTL_SKIP_PERFORMANCE=1` and `LAUNCHER_SKIP_FPS_CHECK=1` leave out the speed-dependent checks.
- **Real input at any speed** (`tests/lib/input.mjs`): the page queues every key and pointer event and the engine
  handles the queue only in its next animation frame, so a look at the game right after a press can still see the game
  from before it. A test that drives the game by real input flushes after each input (`flush(page)`: two animation
  frames) before it looks or decides what to press next, checks the effect it needs (the console's line before Enter,
  the log line a command writes), and takes a scenario's pauses as stepped game time (`steppedClock(context)`, then
  `gameWait(page, s)`: frame intervals of at most 50 ms, as web/game.mjs steps), so a slow page waits longer and plays
  the same game. Fixed pauses in wall-clock time are only for pacing that changes nothing (screenshots).
  Launcher pages lay out for a moment after `sessionReady` (the Play page's save line moves the panels below it by a
  line), so a click aimed then can land beside its target: a panel is opened with `openDetails(page, selector)`, which
  clicks its summary while it is still closed.
- **Performance gates** (`tests/lib/perf.mjs`): tests print each gate as
  `PERF {"name","value","lo","hi","unit","margin","ok"}` (`"open":true` when the bounds are exclusive, written
  `(lo..hi)`; `null` is no bound); the margin is the distance to the nearer bound, negative when missed. A script
  measures all its gates (`gate()`) and fails once at the end (`gatesChecked()`: `N performance gate(s) missed: ...`),
  so one miss hides no other row. `FTL_PERF_ONLY=1` runs a script's sign-in and the setup the gates need, then only the
  gates: menus (Options' Frame Limit: capped benchmark fps in [25, 34], simulation ticks more than 3 x the capped frames,
  unlimited |frames - browser frames| in [0, 2]), launcher (Chromium, per phase 1-3 at the 30 FPS limit: fps in
  [25, 35], frames >= 101, browser fps >= fps - 0.5, browser callbacks >= frames) and diagnostics-ui (browser timing and
  Firefox's unlimited benchmark: frames - browser callbacks = 0, |fps - browser fps| < 0.1). hs-lua's bridge prints
  `PASS|FAIL bridge (...): mean N ms` (limit 0.5 ms, exclusive, for the drawing variants).

## Developer verification

Node unit entry points call the same functions used by the web page. CLI
scripts have their own isolated default ports. `DEBUG_FIXTURE_DIR` selects the
temporary port-8084 fixture's credential directory. The packaged runner supplies
it and `RUNNER_FIREFOX_WINDOWED=1`; ordinary desktop execution stays headless.

`LAUNCHER_TEST_JOBS=1 node tests/launcher.mjs` verifies the complete launcher and
packaged runner against a disposable port-8084 app with the runner enabled. It
tests whitelist rejection, account isolation, single-job enforcement, Stop,
reload/resume and unchanged caller saves. Fixture passwords are for disposable
fixtures only.

## Real-time tutorial browser test

The packaged menu group also runs `tests/tutorial-ui.mjs`. It starts Tutorial
from the actual main menu, dismisses the opening dialogue chain, uses visible
Exit and reloads, then verifies that ordinary Continue restores a previously
saved ship, AE mode, difficulty and hull. Chromium and Firefox complete all
33 lessons using
actual pointer/keyboard input and the normal animation-frame clock. Crew repair,
venting, FTL charge/jump, enemy volleys, weapons, rewards, cargo dragging and a
paid upgrade run without engine probes, console grants,
invulnerability or accelerated time steps. Each browser also runs the entry, Exit, fullscreen, reload and Continue cases.
At STAR_MAP_1 it also checks that Escape and CANCEL leave the map open
(the original's rule, [TUTORIAL.md](TUTORIAL.md#comparison-with-the-original-tutorial)), and at FIRE_PC_1 that the
selected crew is dropped before the airlock click. At COMBAT_4_6 it aims each powered weapon again after every shot:
the two-slot tutorial hull has no autofire (the original ignores the key when a ship has two weapon slots).
`BrowserTutorialAdapterDiagnostics` (engine diagnostics) checks the same map,
door and ship-window Escape rules with fixtures, and that dying in the tutorial shows gameover_tutorial without touching
the ordinary run or profile.

`TUTORIAL_UI_BROWSERS=Chromium,Firefox` selects browsers.
`TUTORIAL_UI_FULL_BROWSERS=Chromium,Firefox` selects full traversals; an empty value runs
only entry/exit/continuation cases. Results and failure screenshots/state are
written to a local, ignored output folder, and packaged fixtures never touch live data.

## Main menu and hangar

The packaged Menus group includes `tests/hangar-ui.mjs`: real family/list/layout
selection, locked Start, preview RNG/profile isolation, ship/crew naming and
colour, original hover samples, tooltips, Rooms, AE and Options retention in
Chromium and Firefox. Visible Back cancels a name edit while retaining
fullscreen; physical Escape is checked outside browser fullscreen. The Hangar & AE engine
diagnostic also renders all 28 layouts with AE off and on and
checks layout-preserving arrows, custom/legacy name saves and restart.

`tests/ui-presentation.mjs` also runs in Menus: actual white/yellow Start pixels,
heading/title glyph rows, grid frame, crew Customize pointer edges, weapon-slot
dimensions/spacing, autofire off/on/hover pixels and click edges, bound-key desktop tooltip, three/four-slot HUD
captures and absence of autofire on the two-slot tutorial. Temporary test unlocks/
runs stay in the fixture; its original progress and gameplay RNG are restored.

`MENU_HANGAR_ONLY=1` selects focused checks in the isolated menu harness. Firefox
needs the packaged display and `RUNNER_FIREFOX_WINDOWED=1` for WebGL2 in this
container. These checks cover function, not exact native presentation or sound
(see [HANGAR.md](HANGAR.md)).

## One click acts once

Every screen acts on the press, and a press that closes or replaces a window or screen keeps its release; a finger taps
a button only when it lifts on the button it went down on.
`tests/click-through.mjs` (vanilla and F3) uses the browser's own mouse: the title
menu's Close clicked where a menu button lies under it (vanilla: Tutorial under Close's top right corner) and Close held
and let go on each menu button; Statistics and its Back, and the hangar's List, each pressed and let go elsewhere (they
act on the press); in a run, the pause menu's Continue let go over an enemy room with a weapon armed (no shot aimed), a
right click on the pause menu (the weapon stays armed), the debug console closed while its press is held over the Ship
button; Game Over's Main Menu and Hangar held and let go on the next screen's buttons. The places come from the debug
snapshot (`buttons` in the main menu, `close` in the title options, `clickTargets` in a run). `ClickThroughTest` and
`TouchTapTest` (`:app:testDebugUnitTest`) check `HostInput`, the hosts' input, and the touch router's taps (lift on the
same button or another, slid off, from a slider, from beside the buttons, a second finger, a cancel, Android's mouse, a
tap that closes a screen). On the
emulator, `node tools/android-touch/click-through.mjs --serial <serial> --out <dir> [--shape phone|tablet]` (one finger
through `adb input`, from the main menu): Close tapped over a menu button, Close slid off every button (nothing
acts), Statistics tapped, slid off (nothing) and slid onto Options (the options), a finger from beside the menu's buttons
lifted on Options (the options), Game Over's Main Menu slid off and tapped, Hangar tapped,
the hangar's List slid off and tapped. `tools/android-touch/moreinfo.mjs` taps More Info over the open ship screen and
under the pause menu ([ANDROID.md](ANDROID.md#testing)).

## Menu and stranded-crew confirmations

The `warnings` engine selection covers native restart/hangar/title confirmation,
right/outside-click rejection, consumed hotkeys, No/Escape state/save preservation,
positive-score abandonment without victory, duplicate answers/ended-save restore,
Main Menu/Save+Quit preservation and saved/fresh New Game. Boarding fixtures use
a non-pilot, preserve ownership through mind control, exclude enemy-owned/dead
crew and reject an unready drive. Both jump routes warn before opening the map.

`tests/zoom-ui.mjs` (Pinch to zoom, [WEBSITE.md](WEBSITE.md#pinch-to-zoom)) is included by `tests/menus.mjs` on the main
menu: off by default with the canvas untouched and Ctrl+wheel the game's; on, Ctrl+wheel zooms on the pointer, a zoomed
click opens Options at its new place and not at its 1x one, the minimap's map, bar (kept), size, switch and 1×, and in
Chromium real touch input (DevTools): a pinch begun on Options presses nothing, a zoomed tap opens it, two-finger taps, a
held finger after the hold; then a reload keeps the setting and switching it off restores the canvas.

`tests/warnings-ui.mjs` is included by `tests/menus.mjs` in the packaged Menus
group. Chromium and Firefox use real pointer/keyboard/toolbar input with the
normal frame clock and an explicit boarding setup. All four warning paths, exact
No/Back run/profile/checkpoint preservation, accepted transitions and fullscreen
retention are checked. `MENU_WARNINGS_ONLY=1 node tests/menus.mjs` runs just these
focused interface cases against a separate test server; without it the full menu suite runs.

## Gameplay options

The **Gameplay options** engine selection checks native defaults and legacy/
malformed profile fallback, all three event-number-key modes, independent weapon
bindings, disabled/early/invalid input, mouse/key delay boundaries, event-chain
and modal-save clocks, and focus pause restoration. Render pacing does not
throttle the event clock. Focus pause does not change explicit pause or open a
menu, and its transient flag is excluded from the saved simulation.

`tests/options-ui.mjs` runs in the packaged Menus group: actual pointer/keyboard
controls, fullscreen Back, real canvas blur/focus, all three event modes, WebGL
pixels for hovered beacon connections, and cloud-save/reload persistence. Its
controlled run/dialogue/map setup is separate from subsequent real input.
`MENU_OPTIONS_ONLY=1 node tests/menus.mjs` selects focused option interface checks
on a separate test server (`MENU_ORIGIN=http://localhost:8083` with its matching
DEBUG_FIXTURE_DIR also supports a separate disposable fixture). The Unlimited check
compares drawn frames with available browser animation frames; it
does not assume a minimum display refresh or idle-PC throughput. That one-second
pacing comparison opts out of benchmark warmup; the Benchmark preset retains its
normal two-second warmup. The Colorblind option opens a work-in-progress notice; its
modal input, Back/acknowledgment, fullscreen and unchanged settings/RNG are
tested from title, hangar and run Options. Video and language options are not part of this check.

`FTL_SKIP_PERFORMANCE=1` makes the browser suites skip timed FPS/throughput,
browser-timing measurements and flagship benchmark runs (including cache/session benchmark runs), logging each
skip explicitly. Frame-limit controls, persistence, functional engine checks and browser coverage still run.
Test jobs and browsers run one after another. Without the variable, or with `0`, the performance checks run;
a run with it set does not check performance. `FTL_PERF_ONLY=1` is its counterpart for
menus.mjs, launcher.mjs, diagnostics-ui.mjs and resource-cache-ui.mjs: only the performance part and the setup it
needs run (the two together are refused); one run with each covers every check of the script.
