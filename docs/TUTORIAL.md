# Desktop tutorial implementation

Target: unmodified desktop FTL 1.6.14. The game's instruction text and
artwork are loaded from the player's DAT, never copied into this repository.

## Session and definition

`BrowserTutorialDefinition` reads the 33-step PC order, translations, initial
Continue flags and PC/shared arrows. Fourteen steps initially allow Continue;
nineteen require an action. This does not mean nineteen automatic transitions.

`MainGame.startTutorialSession()` creates an internal vanilla tutorial simulation
with a copied profile and disabled progression popups. Browser save/delete paths
ignore temporary writes, including autosaves and the engine save bridge. Exit
restores the original profile object, RNG and AE mode; existing Continue data
remains available. Restart, failed initialization and shutdown use the same
cleanup. As native Reset does, the browser constructor excludes tutorial starts
from Games played. Logging identifies tutorial sessions and ignored saves.
Temporary settings edits stay in the copied profile and are discarded on exit.

The main-menu Tutorial button starts the session. CApp::OnLoop
(`0x00402350`) starts the tutorial manager before creating its world and suppresses
ordinary run saving on tutorial exit; Stop `0x00410af0` releases the tutorial's
window and input restrictions. Event and entry histories survive simulation
replacement within the isolated session. A full browser refresh returns to the
ordinary saved run; tutorial state is not written over it. Tutorial saves skip
serialization while preserving ordinary checkpoints.

`BrowserTutorialController` implements the native gate rules, Continue latching,
completion and window-acceptance restrictions (see [Native gates](#native-gates)).

## Gameplay adapter

`BrowserTutorialAdapter` reads actual engine power, selected crew, room
occupancy/repair/fire, airlocks, explicit player pause, active targets, equipped
weapons and map/ship windows. It belongs to the isolated MainGame session, so
combat restoration replaces its observed simulation without resetting the
controller. Equipment opens on the Equipment tab. Accept and semantic Escape
share the beam-installation and pending-weapon-upgrade restrictions; Options,
focus pause and the console suspend tutorial advancement. Structured logging
exposes the current instruction, Continue enablement and each transition.

COMBAT_0 advances on the explicit pause flag `009134ac` (set by SetPause `0052ce20`, read
through `+0x16c`). ArmamentControl::OnRender `0x0056fb70` flashes the weapon box of a one-based slot.

Native `AllowJumping` at `0x004113b0` permits jumps during the tutorial only in
`DAMAGE_SYSTEM_7`. `AllowUpgrades` at `0x00411440` permits ship-window opening
only at INVENTORY_1 or COMBAT_5; it returns true outside the tutorial. CommandGui::OnLoop
`0x00536770` uses AllowJumping/AllowUpgrades to enable the HUD buttons. The
browser applies both opening permissions in the shared button/hotkey paths and
the disabled HUD artwork; already-open map/equipment/upgrade windows remain
usable. The Jump button's hit test uses its interior, not its visual offset.

In tutorial mode TabbedWindow::OnLoop (`0x00518af0`) disables its tab buttons,
independently of the acceptance block. The browser applies that restriction.
`IsStateAfter` (`0x00410f00`) and `IsStateBefore` (`0x00411520`) place the combat
panel override strictly between STAR_MAP_1 and INVENTORY_1; COMBAT_5 uses the
default position.

Releasing the final Continue does not click through into the main menu: input
cancellation releases without synthesizing clicks, and unmatched physical
releases cannot produce clicks. Menus and the console receive their input
reference at state initialization, including immediately after a combat restore.

## Instruction overlay

The tutorial session renders the original translated instructions, tiled
panels, Continue artwork and screen/window-relative arrows. A visible Exit action
and the final Continue return to the main menu, restoring ordinary state and held
input. Panel height reserves an extra row for Exit.

Pointer presses in the instruction panel are captured through release and combat
reload; they cannot select crew or commit an underlying room target. Options and
console suppress the overlay. Gameplay tooltips/cursors are suppressed over its
controls. Native tutorial tab locking is included. Completing/exiting a tutorial
inside MainGame.update cannot publish an ordinary profile save in that frame;
pending ordinary changes remain dirty and save on the next normal update.

Instruction font ID 12 maps to 11Bold; native SIL metrics give baseline 12 and
line spacing 20. Continue uses font 63 (HL2 3x), a native 170x32 hitbox and a
separate 218x54 glow at offset -23,-7. All 33 panel texts fit wrap width 308 and
the separate Exit row.

## Highlighting

BrowserTutorialVisuals keeps UI-only session clocks for the native triangular
0.75-second arrow/power alpha. Arrows use the original white texture tint; the
matching weapon box paints red required-power bars under ordinary status colors.
Slot selection follows native 1 at COMBAT_1 and 3 at COMBAT_5; a missing third slot
does not add capacity/equipment. Existing empty boxes still advance the native
flash clock. Ordinary/stale simulations have no tutorial flash. These clocks
never consume gameplay RNG or serialize into runs/profiles. Screen shake uses a
cosmetic random source, so rendering never consumes gameplay RNG.

## Non-event entry effects

Advance `0x00415720` applies effects on entering the next state. The four
non-event effects enter through the live adapter on arriving at a lesson, before
its action gate is observed. Session-owned applied-step history survives
replacement combat states. Unsupported IDs, stale states, a different session
and ordinary runs are rejected before mutation/RNG use.

- POWER_SYSTEM_1 decreases allocated engine power twice (ForceDecreaseSystemPower,
  `0x0049e690`). The lesson removes allocated power; it does not install or upgrade
  engines.
- DAMAGE_SYSTEM_1 hits the empty engine room with hull damage 2, no additional
  system/personnel, fire, breach, ion or stun damage, and friendly fire enabled.
  DamageArea `0x004a6100` and ShipManager::DamageCrew `0x0049cf80` give the base hull
  contribution: two system damage and 30 crew HP in that room.
- DAMAGE_SYSTEM_2 adds the two localized humans, male then female, in room 1. They
  are placed there directly (no intermediate spawn room) and do not count as
  career recruits.
- FIRE_PC_1 makes two random fire attempts in room 9. Native ShipManager::StartFire
  `0x004a1ef0` calls Spreader_Fire::StartInRoom `0x0076cc20(room, 2)`; sampling has replacement,
  so the two attempts can land on the same tile.

## Encounters

StarMap::GenerateEvents (`0x005f6540`, tutorial branch) assigns TUTORIAL_ENEMY
to empty locations, and StarMap::NewGame `0x005f9e00` chooses
TUTORIAL_START while tutorial mode is active. The browser selects TUTORIAL_START
and TUTORIAL_ENEMY for unassigned regular beacons and keeps preassigned exits.

GetEvent at `0x00410a00` consumes pending flag `+0x1c4` and creates
TUTORIAL_MISSILE once. Advance sets that flag at COMBAT_4, then SetPause `0x0052ce20(0,0)`
clears world pause flags; it does not inject the event itself. WorldManager::OnLoop
`0x0061b930` polls GetEvent while the tutorial is running and uses the returned
event. The browser queues the event at COMBAT_4, clears player pause, delivers it
once when no modal window is open, and keeps pending/consumed history across
combat replacement. Empty missile stock adds ten on each tutorial update,
following OnLoop `0x004161d0`. The DAT's TUTORIAL_MISSILE grants
MISSILES_2_PLAYER, and both pirate defeat routes grant BEAM_2 plus
fuel/missiles/scrap, through the ordinary event paths.

The tutorial pirate is built from a direct `blueprint` specification, which keeps
its authored equipment and system levels (its one-power laser included);
`auto_blueprint` remains procedural. The official impossible pirate uses the
same fixed-blueprint path.

## Native gates

CheckState `0x004149e0` returns false immediately when Continue is already
enabled. Some branches enable Continue and still return false; others return
true for automatic advancement. Once enabled, Continue remains available for the current step.

| Step | Required observation | Result |
| --- | --- | --- |
| POWER_SYSTEM_2 | Engine allocated power is positive. | Enable Continue. |
| DAMAGE_SYSTEM_2 | Crew selection contains at least one member. | Advance. |
| DAMAGE_SYSTEM_3 | Crew occupancy in the engine room is positive. | Advance. |
| DAMAGE_SYSTEM_4 | Engine system health reaches its full current level. | Enable Continue. |
| FIRE_PC_1 | An exterior airlock for room 9 is open or has its alternate open flag. | Advance. |
| FIRE_END | Room 9 has no remaining fires. | Enable Continue. |
| DAMAGE_SYSTEM_6 | Crew occupancy in the pilot room is positive. | Enable Continue. |
| DAMAGE_SYSTEM_7 | Star map is open. | Advance. |
| STAR_MAP_1 | Star map is closed. | Advance. |
| COMBAT_0 | The tutorial records a player pause action. | Advance. |
| COMBAT_1 | A non-missile weapon is powered. | Advance. |
| COMBAT_2 | A non-missile weapon has fired. | Advance. |
| COMBAT_4 | A missile weapon has fired. | Advance. |
| COMBAT_4_6 | The player ship has no current enemy target. | Advance. |
| INVENTORY_1 | Ship information is open; select its Equipment tab. | Advance. |
| INVENTORY_2 | Ship information is closed. | Advance. |
| COMBAT_5 | Upgrade window is open. | Advance. |
| UPGRADES_1_2 | Upgrade window is closed. | Advance. |
| UPGRADES_2 | A beam weapon is powered. | Advance. |

The enemy-null condition reads the player ship's current target (ShipManager `+0x488`); the browser reads the active
combat target, so a defeated hull can stay visible for recovery while `getEnemyOf(player)` is null.
`GetRoomAirlocks` (`0x0048f6f0`), `SystemRoom` (`0x0049e8e0`), `GetSystem` (`0x0049e7c0`) and the weapon-list
accessor (`0x004a1500`) supply the gate inputs. The weapon fields are powered `0xf6`, fired `0x610`, and blueprint
type at `blueprint+0xb8` (missile 1, beam 2).

Loop `0x004161d0` also restricts window acceptance. Equipment cannot be accepted
until a beam is installed, and the upgrade step requires a pending weapon-system
upgrade before its window can be accepted. Those restrictions apply to mouse,
keyboard and semantic cancellation, not only to the instruction button.

## What the checks cover

The tutorial checks are described in [testing](TESTS.md). They play all 33 lessons
in Chromium and Firefox with real input and the normal frame clock (enemy
fire, repairs and venting, rewards, cargo drag and paid upgrades) and check that
the ordinary run, profile, RNG and AE mode come back unchanged.

## Comparison with the original tutorial

The desktop tutorial follows the original 1.6.14 from the main menu to the main menu: every lesson panel, its text,
Continue and place; the arrows pulse white to red in about 0.75 s. Rules of the
original that the port follows (desktop and touch, vanilla and Hyperspace):

- The tutorial's beacon map closes only by a jump: Escape and CANCEL leave it open.
- Escape over the ship window opens the pause menu; the window still takes the key (closing where the lesson lets it).
- A left click on a door selects nothing while a crew member is selected or something is armed: the click only drops the
  selection (FIRE_PC_1 after DAMAGE_SYSTEM_2's selection needs two clicks on the airlock, as in the original).
- Dying in the tutorial shows gameover_tutorial; `BrowserTutorialAdapterDiagnostics` checks it.

The iPad lesson panel keeps the desktop's 212 minimum height (the iPad game's lesson box has the same
rule); touch places: [ANDROID.md](ANDROID.md#touch-controls).

## Multiverse tutorial

Multiverse 5.5.1 turns the lesson list off (`<disableDefaultTutorial>`) and teaches from `data/mv_scripts/tutorial.lua`:
its first lesson starts in `script.on_init`, which Hyperspace fires from `WorldManager::CreateNewGame` for the tutorial
as for a run (`lua/LuaLibScript.cpp`), and its text boxes pulse with `os.clock()`. With the default tutorial off,
`TutorialManager::AllowJumping` / `AllowUpgrades` return `CustomTutorialState`'s flags, which the script sets through
`Hyperspace.Tutorial.bAllowJumping` / `bAllowUpgrades` (`lua/modules/hyperspace.i`): the JUMP button stays locked, out of
fuel and red until the fight lesson.

`tests/hs-mv-tutorial.mjs` plays the tutorial from the main menu with a fixed script of clicks and keys and compares the
lesson and first text box logged at each step, and on every change of lesson, with a recorded run of the original
(start, crew power, toggle 1 and 2, info button, crew order, tile control, storage initial and main, fight
start), then from the first jump to the end (fight check and icon, empty beacon, notoriety, map, immune beacon, sector
choice, atlas and augment, reroute, guard, end). Screenshots of each step go to `MVT_OUT`.

Two Hyperspace rules the later lessons need. `CustomEventsParser::LoadEvent` calls `WorldManager::UpdateLocation`, which
sets CommandGui's one choice box: an event a script loads while a choice box is showing its event (from an
`on_game_event` callback) goes into that box (`PlayerShipUI.hsHost`), so LOAD_ATLAS_MARKER's CLOBBER_ATLAS_MENU is
replaced by the atlas menu as in the original, instead of opening a second box. `TutorialManager.bQuitTutorial` ends the
tutorial: while it runs with the flag set, CommandGui's menu command is the main menu's and CApp::OnLoop leaves for it,
stopping the tutorial (Windows 1.6.14); the last lesson's Continue sets it (`HsTutorial.quitTutorial`).

On touch (Android) the lessons and their pointers follow the touch HUD: [ANDROID.md](ANDROID.md#touch-controls).

Not verified: the level and crew overrides of direct blueprints, every setter of the door's alternate open flag,
native word wrapping and text-edge crowding, hover and sound timing, and the pulse's rounding at frame edges.
