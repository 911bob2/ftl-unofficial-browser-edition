# Hyperspace presentation

Package `xyz.znix.xftl.hs.render`. Everything is gated on `HS.active` (Lua stages on `HS.luaActive`); outside
Hyperspace every getter returns the vanilla value and no stage runs. Ported from FTL-Hyperspace (GPL-3.0-or-later)
commit 1b05a07; see each file's provenance line.

## Lua render stages (`script.on_render_event`)

`HsRenderEvents` implements HS's contract (lua/RenderEvents.cpp): push the arguments, run the pre callbacks, draw the
original unless a pre callback returned PREEMPT (negative), run the post callbacks from the same index, pop the
arguments. A matrix a pre callback pushes stays on for the original drawing and the post callbacks; after the post
callbacks only the pushes made since that stage's pre are popped, so nested stages (SHIP_STATUS inside GUI_CONTAINER,
MV's screen shake) keep the outer push.

| Stage | Wraps (port) | FTL function | Args |
| --- | --- | --- | --- |
| GUI_CONTAINER | `InGameState.renderStatic` | CommandGui::RenderStatic | - |
| LAYER_BACKGROUND / FOREGROUND / ASTEROIDS | environment `renderBackground`, one pass each (`hsPhase`) | SpaceManager::OnRenderBackground / OnRenderForeground / OnRenderAsteroids(3) | - |
| LAYER_PLAYER | `InGameState.renderPlayerShip` | CommandGui::RenderPlayerShip | - |
| SHIP_MANAGER | `Ship.renderManager` | ShipManager::OnRender | ShipManager, showInterior, doorControlMode |
| SHIP | `Ship.render` around the whole ship drawing | CompleteShip::OnRenderShip | Ship |
| SHIP_FLOOR | rooms loop in `Ship.drawInterior` | Ship::OnRenderFloor | Ship, experimental (false) |
| SHIP_HULL | hull, thrusters, cloak in `Ship.render` | Ship::OnRenderBase hull part | Ship, alpha |
| SHIP_BREACHES / SHIP_SPARKS | hull breach and spark loops in `Ship.render` | Ship::OnRenderBreaches / OnRenderSparks | Ship |
| SHIP_JUMP | `Ship.render` while the jump zoom runs | Ship::OnRenderJump | Ship, progress |
| SHIP_ENGINES | `HsThrusters.render` | Ship::RenderEngineAnimation | Ship, showEngines, alpha |
| SHIP_STATUS | `PlayerShipUI` top bar + More Info button | ShipStatus::OnRender | - |
| FTL_BUTTON | the jump button | FTLButton::OnRender | - |
| CHOICE_BOX | `DialogueWindow` render; the hangar's own box (`HsEventsLua.HangarIntroBox`) each hangar frame | ChoiceBox::OnRender (ShipBuilder's introScreen) | ChoiceBox |
| LAYER_FRONT | `HsRenderEvents.layerFront` after the player ship, with the jump scene | SpaceManager::OnRenderAsteroids(1), jump zoom above zero | - |
| SPACE_STATUS | `drawSpaceStatus` | SpaceStatus::OnRender | - |
| MOUSE_CONTROL | `InGameState.renderMouseControl` | MouseControl::OnRender | - |
| MAIN_MENU | the Lua runtime (`LuaEvents.mainMenu`) | MainMenu::OnRender | - |

Not wired here: CREW_MEMBER_HEALTH, TABBED_WINDOW (see [HS_UI.md](HS_UI.md)). The ids HS 1.23.2 does not define (LANGUAGE_CHOOSER, SHIP_BASE,
SHIP_SYSTEM, SHIP_BLACKOUT, SHIP_WALLS, SHIP_EXPLOSION, LAYER_PLAYERFRONT, SYSTEM_CONTROL, COMBAT_CONTROL, CREW_CONTROL)
are nil in `Defines.RenderEvents` on both sides. LAYER_FRONT / SHIP_JUMP fire only while the jump
zoom is above zero (the original never fires them in a still frame). In the original, on jump-out and arrival,
SHIP_JUMP gets two arguments (`Ship *`, progress, 0 on the first call) and LAYER_FRONT none, and the first SHIP_JUMP
comes one tick before the first LAYER_FRONT. The port passes the same arguments. Known difference: the original raises
one extra SHIP_JUMP on the first frame.

Order: as CommandGui::RenderStatic (1.6.9 0x520a70, 1.6.14 0x535070), the enemy's target window first
(CombatControl::OnRenderCombat), then the player HUD, with the ship status after the FTL button, the systems, the
weapons and space status. So SHIP_STATUS drawing lies over the target window (Multiverse's tutorial boxes;
`hs-mv-tutorial` checks the box frame's white there).

### Frames

Frames each stage draws in, as in the original:

- Screen stages (GUI_CONTAINER, SHIP_STATUS, FTL_BUTTON, SPACE_STATUS, MOUSE_CONTROL, LAYER_PLAYER): origin (0, 0).
- Ship stages share one frame per ship: the ship's render origin, where room pixels are `35 * (room.x + X_OFFSET)`
  and `35 * (room.y + Y_OFFSET)` on both sides. Player: (200, 170) with an enemy, (350, 170) without, (150, 170) with
  the boss, plus the layout's HORIZONTAL / VERTICAL (CommandGui::AddEnemyShip 0x5326b0, ClearLocation 0x532940).
  Vanilla layouts carry it too (Kestrel B VERTICAL -16, Federation B 27 / -17, ...) and the engine applies it for
  both (1.6.14 draws Federation B 27 px right and 17 px up). Enemy: (935, 130) for the explorer ship, equal on both
  sides.
- So points handed to Lua (room centres, damage areas) are ship-frame pixels, not screen pixels.

## Features

| Feature | Files | Matches |
| --- | --- | --- |
| `<titleScreen>` splash, logo position, hyperspace menu images; ITB banner removed | HsTitleScreen, MainMenuState | original frames |
| `HS-1.23.2 ` label (altMode) | HsOverlay | original frames |
| `<hullNumbers>`, `<hullBars>`, `<playerHpColorFix>` | HsHullNumbers, PlayerShipUI, HostileShipUI | original frames |
| More Info button, altMode options (applied at CommandGui::OnLoop), the info key (Right Alt) | HsMoreInfo, HsHotkeys | original frames (Hyperspace and Multiverse) |
| `<thrusters>` in layout xml, in flight and on the hangar's ship | HsThrusters, HsHangarShip | original frames (phase differs); hangar: original frames |
| `<colors><textButtons>`, `<systemDetails>` | HsColors and the TextButton call sites | original frames (jump, autofire, pause) |
| `<eventButton>`, `<clearEventButton>` | HsEventButtons, PlayerShipUI.updateButtons | original frames (positions, jukebox and toggle clicks) |
| event tooltips | HsEventTooltip, DialogueWindow | port only |
| scrolling event box (bar, arrows, wheel) | HsScrollingChoiceBox, DialogueWindow | original frames |
| `roomAnim` (anim, tileAnim, wallAnim; layers 0-4), in flight and on the hangar's ship | HsRoomAnims, Room, Ship, HsShipState, EditableShip | original frames; hangar: original frames |
| enemy ship icons (`<shipIcons>`, augment icons), their tooltip left of the cursor | HsShipIcons, HostileShipUI, NativeTooltip | original frames |
| `<bossShip>` enemies in the flagship box (CustomEvents.cpp boss_visual) | Ship.hsBossShip, HostileShipUI | original frames (ship pixel-exact) |
| `<backgroundObject>` (layers, anims, hover/inactive, tooltips, click/anim actions, req, save) | HsBackgroundObjects | original frames |
| `<backgroundObject>` `timerAction` (fires the event once), `transform` / `noTransform`, `random` animation start (`random32() % frames`), the front layer (HS swaps the `front` / `playerfront` names; `triggerActiveOnly` is parsed and unused); the pending list is saved | HsBackgroundObjects | original frames (timer event fires, front layer draws; the random start differs per run) |
| `<customChoiceColors>` (`color=` on a choice text: normal, hover, disabled, blue_option; state persists across frames) | HsColors, DialogueWindow | original frames (normal, hover); blue / disabled from the source (the original corrupts such texts, a dangling `c_str()`) |
| `<eventButton>` text buttons (`text`, `border`, `color`, `selectedColor`, `inactiveColor`, `textColor`, `hideInactive`, tooltips); the base image drawn in three parts when wider than the image | HsEventButtons | original frames (base, chamfer, text, tooltip) |
| `warningLightPositionFix`, `cloakRenderFix`, `hideHullDuringExplosion` | Room, Ship, PlayerShipUI | warning lights: original frames with and without the fix show the flames at the same strip positions; the other two source-only |
| `artilleryGibMountFix` (global option or `<customShip>` flag): on a wrecked ship an artillery whose layout mount gib is n rides gib n (drawn in the gib's matrix under its image) instead of being drawn in place | Ship.renderDestruction, ShipGib.draw, Artillery.renderOnGib | original (flagship stage 1, option on / off): the artillery mount rows are (gib, x, y) 4/163/6, 4/347/6, 4/428/-7 and 2/82/-7; gib drift is random per run (the artillery stands upright in place with the option on, the leftmost gib's turret tilts away with it off). The boss's jump-out variant (Ship::OnRenderJump: the last gib's artillery, fading with the hull) rides the stage 1/2 jump-out wreck (HS_UI.md) |
| Reactor bar beyond 25: at most 27 bars with `+N` / `+` above 29 (RenderReactorBar.cpp) | PlayerShipUI.drawReactorPower | original frame (text position) |
| `<systemPositions subSystemOffset staticOffset>` for pilot, sensors, doors, battery (the static subsystem box; `position` and the dynamic layout are not implemented) | HsSystems, PlayerShipUI | original frames (box 65 px left, doors 18 px right of the default; default frame equal) |
| `alternateOxygenRendering` (gradient, Room floor colour from lastO2) | HsAlternateOxygen, Room | original frames (gradient and default gradient, with altMode off: More Info on, the default, forces it off in HS too) |
| Lua render classes: CSurface drawing (lines, circles, triangles, partial blits, pixel images, colour state), Point / Pointf (operators, Distance, RelativeDistance, Slope, Normalize, RotatePoint, constructors), GL_Color.FromHSV, GL_TexVertex / GL_ColorTexVertex / GL_Line, GL_Texture, Animation / AnimationTracker (Start, StartReverse, SetProgress, SetLoop, Stop, Progress, GetAlphaLevel, RandomStart) | LuaAdaptersWP7Render, LuaAnim, LuaGraphics | original rows, except fields the original leaves uninitialised, wall-clock frame time and the random start |
| redesigned weapon/drone/augment/crew tooltips, tooltip placement and scrolling (1.23.2) | HsTooltips, InfoPanel, NativeTooltip | original frames |
| custom hotkeys (info, speed, console, drone 4-6, temporal, aim artillery), controls pages | HsHotkeys, HotkeyManager, HotkeysWindow | original frames (4 pages) |
| `<customCredits>` roll (altCreditSystem), credits music | HsCredits, CreditsRoll, GameOverWindow | original frames (spacing equal) |
| SpaceManager shade: no focus window (event ChoiceBox, store, upgrades, map, menu) shades the backdrop / background objects, full-focus ones only tint the scene 0.15 (vanilla too) | AbstractEnvironment.pauseShade, InGameState.isShadePaused | original frames (event, store, pause menu); vanilla 1.6.14 frames |
| System wires only with more than seven system boxes (HS RenderPowerBar; vanilla 1.6.14 draws them from two boxes on, 0x4c7530 compares the vector's byte size with 7); SUBSYSTEMS label in COLOR_BUTTON_TEXT; no glow for an empty hazard warning text | PlayerShipUI | original frames (Sylvan, Rhyme) |
| Mind control button off without intruders or a target with crew (MindSystem canUse; vanilla uses the full 1.6.14 rule in MindControl.canUse) | MindControl | original frames (Rhyme) |
| Enemy system row in the boss frame at boxPosition + (80, 535), 45 px left past twelve systems; flagship at (269 - shipBox.w / 2, 127) from the combat origin (vanilla too) | HostileShipUI | original frames (flagship stages 1-3) |
| Enemy ship augment icons in augListWithHidden order (libstdc++ unordered_map) | HsShipIcons | original frames |
| Augment no-effect warning (InfoBox::warning) under the title in (255, 120, 120) | InfoPanel, HsTooltips.augmentWarning | port only |
| `SpaceManager:SwitchPlanet` (Lua): NONE clears the planet; another list picks (again while equal to the current one), then x, y, turn from the script stream; returns the ImageDesc | AbstractEnvironment.hsSwitchPlanet, LuaAdaptersWP1 | original frames |
| GET_HAZARD_FLASH: a callback returning four numbers sets the flash alpha and colour on every environment (CommandGui::RenderStatic asks twice while it flashes) | AbstractEnvironment.renderOverlay, LuaAdaptersWP1.flashOpacity | original frames |
| GET_BEACON_HAZARD: a string is the map's hazard line, any non-nil result the hazard ring | JumpWindow, LuaAdaptersWP1 | original frames |
| removeHazards keeps planet and fleet, sets the backdrop to bg_dullstars (SetPulsarLevel), draws six values and swaps in a PLANET_POPULATED planet at (600, 247) without ASB or fleet | HsEventEffects, AbstractEnvironment.hsRemoveHazardsFrom | original frames, and a run without it |
| Hangar: the boxes and headings after the ship (ShipBuilder::OnRender rewrite, CustomShipSelect.cpp 2929-2993; the original draws them before it); the system boxes in CreateSystemBoxes' list (CustomSystems.cpp 910: the subsystems after the clone bay, mind control and hacking, custom systems last) | HangarPresentation, SelectShipState | original frames (Lanius A); GameplayParityR34HsChecks |
| `<hangarAnims>` drawn right after the hangar art (ShipBuilder::OnRender rewrite 2913-2926) | HangarPresentation | original frames (Multiverse) |
| Hangar "New!" (font 12, 255,255,50) on a custom entry's quest, victory and victory-type icons once won (CAchievement::OnRender hook, ShipUnlocks.cpp 1480-1677; set by UnlockShip with isEvent 408-416 and SetVictoryAchievement 1215-1228 / 1278-1327, cleared by ResetFlags at a new run); the same mark on the stats screen's custom achievements (CustomScoreKeeper.cpp 589, 606; CustomAchievements.cpp 704) and the pause menu's ship, victory and quest icons (MenuScreen::OnRender); printed inside the icon's GL_Translate, so an odd width goes a pixel left of the screen-centred place | HsNewMark, HsShipUnlocks, HsHangarUi, BrowserStatisticsState, PauseWindow (HS branch) | original frames; GameplayParityR34HsChecks |

`<changeBackground>` belongs to the event code (`AbstractEnvironment.hsChangeBackground`).

Also in the engine: the HS command console ([CONSOLE.md](CONSOLE.md)), backgroundObject `<timerAction>`, `transform`, random animations and the FRONT layer (HsBackgroundObjects, the rows above), ShieldDroneManager definitions (HsShieldDrones) and customTextStyle (HsTextStyle). Not shown: the `Hyperspace SWIG Lua loaded` line (HS prints it before the resources load; the original never shows it).
