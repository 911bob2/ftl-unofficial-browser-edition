# Desktop FTL UI parity

Scope: every in-game UI surface in official desktop FTL 1.6.14, with vanilla and
Advanced Edition where applicable. The account/launcher website around the game
is separate and uses daisyUI.

## How surfaces are compared

Layout numbers follow the original game's code and match frames of the original.
Native print coordinates are top
coordinates while this engine's text API takes baselines, so they are converted,
not copied. Comparisons use like-for-like state, scale, hover and animation frame,
and separate background/ship/crew differences from the control under test: art
bounds, glyph bounds, hit bounds, all states, wrapping, pointer edges, animations,
sound identity and navigation.

| Surface | Covered |
| --- | --- |
| Rendering and input transforms | 1280x720 coordinates, fonts, image sampling, letterbox/fullscreen and pointer conversion have scale tests. |
| Main menu | All slots, disabled Continue, promotion, logo, tooltips and transitions; shared buttons have Chromium and Firefox checks. |
| Hangar and ship grid | Panels/cards, preview, naming, equipment, layouts, difficulty, AE and indicators: see [HANGAR.md](HANGAR.md); glyphs, frames and crew are checked. |
| Player HUD | Hull/shields/resources, oxygen/evasion, crew/status/skills/stations, jump/ship/store, reactor and system/subsystem controls (artillery, teleporter, cloaking, battery, hacking, mind control, clone bay) are matched to the original. |
| Weapons and drones | Native slot geometry; autofire art, states and anchor (below). |
| Combat overlays | Mechanics tests (target cursors/slot numbers, beams, reticles, enemy hull/systems/crew, sensors, hazard warnings, pause). |
| Tooltips and information | Hangar tooltips. |
| Ship windows | Navigation and mechanics of upgrade, crew/customization/dismissal and equipment tabs. |
| Store | Purchase mechanics. |
| Maps | Beacon and sector map mechanics. |
| Events | Event and tutorial checks. |
| Pause/options/controls | Input and fullscreen tests. |
| Statistics/achievements | Populated browser checks. |
| Audio/animation feedback | Sample and source continuity checks. |
| Tutorial/credits/endgame | All 33 tutorial lessons are checked in Chromium and Firefox ([TUTORIAL.md](TUTORIAL.md)). |

## Behaviour backed by the original

| Item | Original behavior | Implementation and checks |
| --- | --- | --- |
| Shared buttons | Inactive 164/171/160; idle 235/245/229; hover/selected 255/230/94; text 25/49/51. Palette initializer 0086a040, renderer 00591f00. | Mapping and glyph centering match; white/yellow rendering is checked in Chromium and Firefox. |
| Hangar headings/cards | Native print takes top coordinates, so headings sit 2 px lower than a baseline reading gives. Crew constructor 00544180: art -4/+58, fill +4/+70 (92x12), HL1 text, hit +0/+66 (100x20). Empty equipment uses off art. | Heading rows, glyphs and crew bounds checked in Chromium and Firefox. |
| Weapon geometry | Generic box 95x39 with weapon charge inset 8 -> 87x39 visible slot, stride 97. Constructors 00571dc0/00506e30/0050cfd0. | The box keeps its size with no extra frame stretch; weapon text wraps at 55. |
| Autofire | Dedicated segmented background; width = text + 8, height 24, inset 4; relative right edge 408/311 and y 63. Off gray/on yellow, hover 50% toward white; hidden at 2 slots. Constructor 00568c70, render 0056cfd0, state 0056ba10 and the palette initializer. | Pixels, input, tooltips and state are checked in Chromium and Firefox. Desktop uses the generic tooltip_autofire with both current bindings; the on/off strings are iPad-only. |
| Ship-grid tabs | Shared segmented type_button_frame.png; inner height 22/inset 3 and English width 83/stride 87, native title top 118. Constructor 00529940. | Frame and fills match; title glyphs and frame are checked in Chromium and Firefox. |

`tests/ui-presentation.mjs` runs inside packaged Menus, checking rendered pixels and
pointer edges in a fixture and restoring progress/RNG.

## Maintained source entry points

- Rendering/fonts/pointer transforms: SILFontLoader.kt, rendering/Graphics.kt,
  game/Button.kt and browser adapters.
- Title/hangar/grid: game/MainMenuState.kt, hangar/HangarPresentation.kt,
  StartGameButton.kt, ShipList.kt and SelectShipState.
- Run HUD/combat/hover: game/PlayerShipUI.kt, InGameState.java,
  rendering/ITooltipProvider.kt, InfoPanel.kt and SystemButtonTooltip.kt.
- Ship management: ShipWindow.kt, ShipEquipmentPanel.kt and crew-specific panels.
- Store/travel/events: StoreWindow.kt, JumpWindow.kt, SectorMapWindow.kt,
  DialogueWindow.kt and ConfirmationWindow.kt.
- Pause/settings: PauseWindow.kt, OptionsWindow.kt, HotkeysWindow.kt,
  NoticeWindow.kt and SettingsMenuState.kt.
- Records/end states: ftl/browser/BrowserStatisticsState.kt, tutorial adapters,
  game/CreditsState.kt and GameOverWindow.kt.

Game classes above reside under engine/src/main/java/xyz/znix/xftl unless the
browser package is specified.

## Checks

The packaged groups include the Menus checks across Chromium and
Firefox, all 33 tutorial lessons and the launcher/diagnostics UI checks in each
browser; the engine group runs every engine mode against its fixture origin.
