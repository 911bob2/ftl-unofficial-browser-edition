# Screen layout (Original, Wide, Custom)

Our own setting; neither FTL on Windows nor on iPad moves its HUD. **Original** is the default and is the game 1:1: every
group's shift is zero and the frame is the game's own (website 1280×720, Android the [Screen](ANDROID.md#screen)
picture). Code: `engine/.../game/HudLayout.kt` (modes, groups, frame, shifts, places, snapping) and `HudArranger.kt` (the
arranger and its texts).

## Modes

| Mode | Frame | Groups |
| --- | --- | --- |
| Original | Website 1280×720 with `object-fit: contain` (bars on other window shapes). Android: Settings > Screen > Original ([ANDROID.md](ANDROID.md#screen)). | Where the game draws them. |
| Wide | The whole window or screen. Website: the view's shape at 720 high (wider than 16:9) or 1280 wide (taller), kept between 4:3 and 32:9. Android: a W×768 canvas, W from the screen's shape between 4:3 and 2.5:1. | Left groups to the left safe edge, right groups to the right one, keeping their margins; the ships apart (below). |
| Custom | As Wide. | Where the player put them; a group without a place stands where Wide puts it. |

Groups (`HudLayout.Group`): **status** (hull, shields, evade, oxygen, resources, jump, ship and store; on the website the
options and pause buttons too), **crew** (crew list and station buttons), **systems** (reactor and systems bar with the
weapon and drone boxes), **enemy** (target box with the enemy ship), **options** and **pause** (Android: the options
button; the pause button with the subsystems and the dock above it), **subsystems** (website: the subsystem panel).

Each group is drawn translated by its shift and the pointer is mapped back by the same shift, so what takes a click or a
finger is what is drawn. Everything placed relative to a group follows it: tooltips, the tutorial's pointers, the engines
warning, weapon and drone boxes, Hyperspace More Info (with the subsystems), the intruders warning (with the ship).
A box's cooldown bar is part of the systems group's place.

SpaceStatus (the hazard icons and DANGER!, the hazard countdown such as SOLAR FLARE IMMINENT, the flagship's power surge
message) goes with the status bar. Wide and Custom have no original here; the pieces keep the game's relation to the bar:

- Website: all of it moves with the bar, as the game draws it inside the bar's place (the countdown at 825, 30 of it).
- Touch: the game puts the icons at the top, in the middle of the gap between the top row and the options button, and the
  two messages under the bar (the countdown centred 243 right of its left edge, its top 124 down; the surge message at
  255, 130). Wide and Custom: the icons in the bar's strip, in the middle of the free stretch right of the top row (up
  to the options button, another group standing in the strip, or the screen's safe edge), on the bar's left when the
  right stretch is narrower than the icons and the left one wider, kept on the screen; a finger finds them where they
  are drawn and the tooltip hangs under them. The messages stand under the bar, or as far over it when the screen has
  no room under it.
- A solar flare's or pulsar's flash is centred on the frame. The game centres it on its own screens (1280×720, the
  1024×768 touch block); on a wider touch canvas and the website's Wide and Custom frames the middle is ours.

## Mods

Hyperspace and its mods draw their own HUD pieces. Each goes with the group it lies in or is drawn by; the arranger shows
the pieces a setup has as thin outlines inside their group (`HudLayout.members`: "mod", "more-info", "event",
"timer", "button"), only while present. The outlines carry no words: a piece moves with its group, and its group's name
is on the box.

| Piece | Source | Goes with |
| --- | --- | --- |
| More Info button | HS `MoreInfoButton.cpp` (1207, 656) | subsystems |
| Event buttons beside the jump button | HS `EventButtons.cpp` (`ShipStatus::OnLoop`) | status |
| Hull numbers | HS `HullNumbers.cpp` | the player's in status, the target's in the target box (box-local) |
| Triggered-event boxes `default`, `scrap` | HS `TriggeredEvents.cpp` (132, 82; under the scrap) | status |
| Triggered-event boxes `topright` | HS (1277, 3, right-aligned) | the frame's top right corner |
| Triggered-event boxes `combat` | HS (beside the target box) | enemy |
| Version label `HS-x.y.z` | HS `Debugging.cpp` (right-aligned at 1280, 0) | the frame's top right corner |
| Lua drawing in `FTL_BUTTON`, `SPACE_STATUS`, `SHIP_STATUS`, `MOUSE_CONTROL` | scripts (Multiverse's speed buttons, add-on icons, hazard icons, tutorial boxes) | the group its pixels lie in |

Lua (`HudLuaMap`): a script draws on the 1280×720 frame. Inside those four render events every draw is placed by where
it lands on that frame: a cluster of draws (24-unit gaps) inside one group's place moves with that group; a full-frame
rectangle (a fade) is stretched to the frame; a tutorial arrow goes with the group its tip points into. Anything else
(drawing on the ships, at the cursor, between groups) stays where the script put it: world positions such as
`playerShipPosition` are frame positions already, and Multiverse's cursor pieces chase `Mouse.position`. The pointer a
script reads (`Hyperspace.Mouse.position`, `ON_MOUSE_*` arguments) is mapped back: over a moved cluster or group it is
the script's own spot; over the place a cluster left it reads off screen, so a button is pressed only where it is drawn.

## Per setup

Custom's places are kept per mod setup (`Setup.key`: vanilla, Hyperspace, Multiverse, any other mod list) on the device,
since each setup has its own pieces: every save of a setup shares one arrangement, a setup without one starts from Wide.
Website `localStorage` `ftl-hud-layout` `{mode, setups: {key: places}}`; Android `screen.xml` `places@<key>`.
An arrangement stored without a setup is copied at the first game start to every setup without its own among those
this device or browser has saves for and the one starting (`movedTo` / `placesMovedTo` record which), then removed;
setups added later start from Wide.

### The ships

Wide and Custom move the player ship to the middle of the room between the crew list (when it is in the left half) and
the target box (when it is in the right half), or the safe edges when those are elsewhere; with no enemy the target box's
side is the frame's right edge. On a frame taller than 720 (website, narrower than 16:9) the ship and the target box move
down to the middle of the height; the systems bar stays at the bottom and the status bar at the top. The checks keep the
gap between the ships at least the Original's.

## Custom: the arranger

- Website: game bar > **Layout** > Custom > **Arrange** opens it at once (in flight). Android: Settings >
  Screen > Custom > **Arrange in the next game** marks the next game; the arranger opens when that game reaches the ship.
- The game pauses under it. Its bar is the title and three buttons, with no line of instructions: each group shows as a
  named box, and a box is dragged with a finger or the mouse. An edge or middle within 12
  units of the screen's safe edges, its middle lines or another group's edge or middle snaps there; the guide lines show.
  Overlapping groups are marked red. **Reset** puts every group where Wide does, **Cancel** (or Escape) keeps the old
  places, **Done** keeps the new ones.
- A place is kept relative to the nearest corner or edge middle (`Place(ax, ay, ox, oy)`, text
  `status:0.5,0,0,0;crew:0,0.5,0,0`), so one arrangement fits every screen shape.
- Stored on the device or browser per mod setup ([Per setup](#per-setup)), never in a save or a mod hash: saves move
  between devices of different shapes, and a place in a save would follow a run onto a screen it was not made for.
- The arranger shows the setup's own pieces ([Mods](#mods)) inside their groups; the open setup's name is in the
  Android Screen dialog.
- Texts in the game's ten languages (`HudLayoutText`: the title, Reset, Cancel, Done and the groups' names); a
  language whose fonts lack a glyph of them shows English.

## Touch windows

On touch only the HUD groups move. The windows (the beacon and sector maps, the store, the ship screen, the hangar and
its ship list, the statistics, the options, game over) stay on the centred 1024×768 block in all three modes, laid out
as the touch game lays them out there; each touch fix applies to Original, Wide and Custom alike. A finger held on the
status bar asks the boxes of the status group, so they move with it.

## Checks

Engine mode `hud-layout` (`ftl/browser/BrowserHudLayoutDiagnostics.kt`), page test `tests/hud-layout.mjs`, Android unit
test `HudLayoutTest` and emulator test `tools/android-touch/layout.mjs`; see [TESTS.md](TESTS.md#screen-layout).
