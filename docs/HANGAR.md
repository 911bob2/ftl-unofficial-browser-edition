# Main-menu and hangar presentation

Target: the official desktop FTL 1.6.14 assets and executable. Each row gives the
behavior as the original has it and the checks that cover it.

| Area | Behavior | Checks |
| --- | --- | --- |
| Main menu | Seven fixed slots, disabled Continue, original images, right edge 1200, inset hitboxes, logo at 820/60 with three-second pulse, original promotional banner/four-frame mech, hover sample and title track. | Geometry, states, pulse and banner as in the original. Navigation, images and mech frame changes are checked in Chromium and Firefox. The original Steam version footer is not a browser build identifier. |
| Preview | Native layout offset plus 365/30 instead of hull centering; room rendering, crew at starting stations and half-second engine jets on the six native Kestrel/Federation hulls. Draw order of ShipBuilder::OnRender: equipment, selection, achievement and advanced panels with their headings under the ship; Start box, buttons, name and controls over it (Crystal and Lanius hulls reach under them). Room images at 0.75 alpha, walls over them and the powered boostable consoles lit (level 1), as the game's own ship render draws them. Without sensors a Slug lights the rooms sharing a wall with its own (as in the original's Stealth C). The clone bay tub, teleporter pads (lit with power) and, without a doors system, broken-colour doors as in game. | Kestrel, Engi and Zoltan as in the original; the ship graphic initialization gives jet eligibility and offsets. All 46 vanilla/AE previews are checked for rendering, identity and RNG in Chromium and Firefox. All 28 layout hangars match frames of the original 1.6.14; the Start box over Crystal A's hull, the room image alpha and Rename lit while typing are pixel checks in `tests/ui-presentation.mjs`. |
| Selection | Original ten-family grid, global A/B/C tabs with original segmented frame and filled states, locked silhouettes/white borders, unavailable Type C cards, progression arrows and localized original family/layout unlock descriptions. Family decorations/arrows persist across tabs; locked families have the native 20-pixel card offset. While the list tutorial is open its tabs and page buttons take no hover (ShipSelect::MouseMove). AE-only silhouettes stay visible with default content; unavailable layouts cannot be selected. Layout B/C copy uses the original blueprint unlock keys. | Grid geometry and display as in the original (grid constructor, AE on and off, Type C). Arrow and decoration images and random/layout eligibility are checked in Chromium and Firefox. |
| Naming | Rename appends at the end, with no select-all operation; arrows/Home/End/Backspace/Delete, sixteen-character cap, yellow blinking cursor and blank-name fallback. Enter and Escape both confirm editing. While a name is typed the buttons keep their hover (ShipBuilder::MouseMove skips them), so Rename stays lit from its click. Escape from non-editing Customize returns to the main menu. Crew changes use the original Customize panel and Accept; the crew modal blocks the controls and Start under it. | Text input and Rename/Ctrl+A/Escape as in the original. Tests cover physical Escape outside fullscreen and visible Back inside fullscreen, where Firefox reserves physical Escape. |
| Crew / equipment | Four crew placeholders, native portraits/cards, separate Customize buttons, installed-system strip in native order with power bars, weapon/drone summaries, three augment slots. Crew and equipment information panels use the native fixed right placement and 300-pixel wrapping. Hangar equipment omits combat Tips and ordinary hull-derived crew-damage lines; vanilla omits AE stun chance. | Kestrel and Engi tooltips and cards as in the original. Portraits, modals and equipment images are checked in Chromium and Firefox. As in the original's Easy panel: frame/text offset 3 px/4 px and a 2 px paragraph gap. |
| Progress | Original achievement borders/locks, trophy, layout dots only after a victory, quest marker and localized earned difficulty/victory copy; no extra difficulty stars. Grid indicators expose the same information. White tooltips use native 12-bold title/11-bold body, 350-pixel titled wrapping, pointer offset and edge placement. | Achievement and tooltip rendering, grid and hangar layout and earned progress as in the original. Populated profiles are checked, with screenshots, in Chromium and Firefox. |
| Hover information | Immediate hangar/grid tooltips and information, including the fixed right-side difficulty panels; cleared on leaving the target. The native achievement/grid hover paths bypass the global cursor delay, so the hangar has none. | The Easy panel as in the original. Frame-based hover and difficulty are checked in Chromium and Firefox. |
| Audio / transitions | Original hover sample once per button entry; the active SoundManager/title source is kept across AE changes. | Sample identity and transport continuity are checked in Chromium and Firefox; Firefox plays into a PulseAudio null sink for a real playback clock. |
| Browser navigation | Back/Options/Controls retain selection and fullscreen; daisyUI remains outside the canvas. These are browser additions. | Navigation, fullscreen, saved-run AE and the hangar are checked in the packaged runs in Chromium and Firefox. |
| Button presentation | Native 45-degree chamfers; inactive gray #A4ABA0, idle white #EBF5E5, hover/selected yellow #FFE65E, text #193133. Native top coordinates are converted to engine baselines, which puts headings 2 px lower. Crew Customize art at card -4/+58, inner fill +4/+70 (92x12), HL1 text; hit +0/+66 (100x20): native crew 00544180 has a hit rectangle broader than the inner paint rectangle. Grid tabs use the native segmented frame and 22 px height. Empty equipment uses off art. Start/Difficulty keep the native frame/geometry. | TextButton 00591800/00591f00 and the palette initializer 0086a040 give the state mapping. The heading and empty-card rendering are compared with frames of the original; rendered state and crew/grid images are checked in Chromium and Firefox. |

Not verified: pixel equality for every hull, the weapon launcher animation, native key repeat, Unicode and clipboard
edge cases, the system information panel's height pixel for pixel, and loudness and crossfade timing.

Ship `displayName` is an optional additive save attribute. Blueprint identity and
progression keys remain unchanged. Older saves use the blueprint title. Restart
retains the ship name; a new crew is generated by the existing run creation path.
Preview naming/random selection use a cosmetic RNG, never gameplay RNG.

AE remains a new-run hangar preference. Continue/restore use the saved run's mode.

`BrowserHangarDiagnostics` checks all 46 previews, profile/RNG isolation, locked
selection/Start, arrows, names/colours, AE retention, save/restore/legacy/restart.
`tests/hangar-ui.mjs` is part of the packaged Menus group and covers real
Chromium/Firefox input, fullscreen, hover samples, title-source continuity and
populated earned decorations. The packaged groups include every engine mode and the
menu checks across Chromium/Firefox; see [UI parity](UI_PARITY.md).

Native functions: main initialization 004cdeb0/custom button 004ca260 and
render 004cbb70; hangar geometry 004f1dd0; text input 004ff810; crew 00544180;
systems 004ed4d0/004df610; achievements 004ed2f0/0042b7d0;
grid 00529940; tooltip 004e5ed0; hover 004ebea0/00527b00/0042ed30;
hangar Escape 004f1bd0;
ship graphic/thruster initialization 00496720.
