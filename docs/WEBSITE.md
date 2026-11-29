# Website, accounts and local game files

The website uses one fixed dark FTL design: the official website's space banner,
logo and honeycomb texture, combined with angular game-style panels and controls.
There is no appearance picker, color-mode choice or separate Retro interface.
Legacy theme preferences have no effect. Artwork and the Chakra Petch display font
are self-hosted; the original game's private fonts/assets are not bundled.

The full banner appears on sign-in and Play; utility screens use the compact
header and gameplay keeps only its toolbar and canvas. Existing URLs, account
permissions, game controls and save behavior are preserved.

## Isolated FTL preview

In the website worktree, run `npm ci`, `npm run build:web`, then
`docker build -t ftl-browser-native:ftl-website-ui .` and
`./tools/StartFtlPreview.ps1`. The preview is http://localhost:8086, container
`ftl-website-preview`, with separate data under `.build/ftl-website/preview-data/`.
Initial sign-in details are in its ignored `bootstrap-credentials.txt`; the
normal first-sign-in password change is required. Existing accounts/saves and
the 8080/VM deployments are not used by the preview. Run the same script after
rebuilding to retain preview data; it checks container ownership before replacing it.

Asset provenance is recorded in `web/ftl/README.md`; license notices are available
at `/Licenses`. Browser screenshot/test evidence stays under ignored `.build/`.

## Account permissions

| Role | Play, cloud saves, local tests | Server game assets | Server tests | Users administration |
| --- | --- | --- | --- | --- |
| Admin (`Admin`, API `admin`) | Yes | Yes | Yes | Yes |
| Normal (`User`, API `user`) | Yes | Yes | No | No |
| External user (`ExternalUser`, API `external-user`) | Yes | No | No | No |

Accounts must have exactly one recognized application role. Ambiguous assignments
fail closed. Existing assignments are preserved; the extra Identity role is
seeded idempotently. Administrators choose a role when creating an account (the
form defaults to External user); visitors can also register themselves as External
users (see below).

Users includes search, filters, sorting, a details drawer, security actions and
per-account errors. Temporary credentials appear only in a dismissible panel.
Role changes, disablement, password resets and revocation invalidate the account's
sessions (save locks stay; they never expire). Losing administrator access cancels owned server jobs.
Self-disablement, self-demotion and self-deletion are forbidden. Transactional
checks preserve the final enabled administrator and reject stale account versions.

Deletion requires the exact username and first disables access. Cleanup intent
is persisted in Settings, so failed or interrupted cleanup retries after restart.
The account remains **Deletion pending** until saves, snapshots, diagnostics,
sessions, job state and Identity records are removed. Minimal security
audit records remain. Remote browser caches and operational backups are not erased.

## First visit, registration and local-only mode

**First visit.** A new browser sees one screen: an unofficial-fan-project notice
(not made, endorsed or supported by Subset Games; FTL belongs to Subset Games) with
one **Agree** button. After that comes **Sign in**, with **Create an account** and **Play without an account**
(local-only mode) under it: there is no separate screen to choose between cloud and local, and a returning player on a
new browser is one step from signing in. The
server renders the right first screen from two cookies, so nothing flashes:

| Cookie (Production / Development) | Meaning |
| --- | --- |
| `__Host-ftl-consent` / `ftl-consent-local-<port>` | The notice was accepted |
| `__Host-ftl-mode` / `ftl-mode-local-<port>` | `cloud` or `local` |

Both are written by the server (a script-written cookie is capped at seven days in
Safari), last 400 days, are HttpOnly, SameSite=Lax and Secure over HTTPS, and are not
secrets. Later visits go to sign-in (cloud, or no mode yet) or the local launcher (local). Signing in
or registering sets the mode to cloud; **Play without an account** sets it to local.
`/?view=about` is reachable before consent.

**Instances and accounts.** A new instance creates only `admin`; its temporary
password is in `bootstrap-credentials.txt` in the data directory. Existing databases
keep their accounts. `dotnet Ftl.Server.dll create-accounts name:role ...` (roles
`admin`, `user`, `external-user`) adds accounts offline for disposable fixtures and
appends their temporary passwords to the same file.

**Registration.** `POST /api/auth/register` creates an External user and signs the
account in. It uses the administrator username rules and the Identity password policy
(15 to 128 characters), requires the antiforgery token and a same-origin request,
refuses a request that still carries a session cookie, writes a `user-registered`
audit entry and answers every taken name with the same message. Limits: five
registrations per address per ten minutes (`FTL_REGISTER_LIMIT`) and sixty per hour
for the instance (`FTL_REGISTRATION_HOURLY_LIMIT`). Sign-in allows twenty attempts per address per five minutes; the public endpoints (consent, mode, engine metadata) allow 240 per address per minute; the test runner raises both (`FTL_LOGIN_LIMIT`, `FTL_PUBLIC_LIMIT`) for its disposable fixtures only. Public registration is open by
default; an administrator closes it in **Users**, or `FTL_PUBLIC_REGISTRATION=false`
pins it closed (the panel then shows it as fixed). While closed the screens say so. The Android launcher's **Create an
account** uses the same endpoint, rules and limits ([ANDROID.md](ANDROID.md#launcher)).

**Sessions.** Sign-in is persistent: the cookie slides forward 30 days while the
account is used and ends 180 days after sign-in at the latest. Rows are purged
server-side, so there is no session list. Data Protection keys live in the data
directory, so restarts keep sessions. A password change, role change, disablement or
revocation still ends them, and Sign out clears the cookie. Sign out (the header, on every page) always asks first
(`web/sign-out.mjs`, the Android launcher's words): Cancel or Sign out, and a stronger line when a save of the account in
this browser has progress or a name the account does not have yet. An open game is saved and sent first.

**Account deletion.** **Account** offers a permanent, irreversible deletion that
needs the current password, can download a backup of every save first and uses the same
deletion pipeline as an administrator (the account is signed out at once and shows
as deletion pending until its data is removed). The final enabled administrator
cannot delete their own account.

**Local-only mode.** No account, and nothing is written to the server. Anonymous
visitors read exactly what an External user reads, through `/api/public/game/config`
and `/api/public/game/resources` (engine metadata and the engine resource bundle);
saves, private assets and every other API still need sign-in. The visitor's own
`ftl.dat` is cached in this browser as before. Saves use the same device store and
screens as an account ([saves](SAVES.md), "Browser client") without the network: no
recovery snapshots, and the tab rule for locks. Cookies are not used for saves. The
browser is asked for persistent storage when the game is launched and the Saves panel
shows whether it was granted. **Saves** offers a backup of each save and import;
**Logs** records device-local diagnostics. Local navigation is Play, Saves, Logs and
About.

**Enable cloud saves** (header, local mode) leads to register or sign in; the local
saves then move into the account as saves of their own (nothing is replaced) and
upload, each with its own unlocks. A plain sign-in leaves
them in the browser and the Saves page offers to move them. The cached `ftl.dat` is
copied to the new account.

**Saving from code.** `window.ftlSaveDurably()` captures the engine, resolves once the
save is in this browser's device store and tries the upload (`{saved, backend:
'device', id, synced}`); it throws when this browser could not store the save.
`window.ftlSyncNow()` runs one sync pass (`{online, error, lastSync}`).

## External users: choose your ftl.dat

External users choose their own unmodified DAT matching this deployment. File
hashing, index validation and preparation happen in a worker. The file and index
are cached in account-scoped IndexedDB. Replacement commits only after validation;
failed and cancelled replacements preserve the previous valid copy.

Play and Tests share the same asset provider. The browser assembles boot resources
from the local DAT and an independently versioned bundle of reviewed engine-owned
resources. Audio is read lazily from Blob slices. Decoded sounds are held as the Android app holds them
(`web/audio.mjs`, Android's `MixerCore`): up to 192 MiB counted as 16-bit samples at the file's rate (the browser keeps
float samples at the output's rate, about 2.2 times that: 300 to 420 MiB at 48 kHz); over that, sounds no source plays,
waits for or is paused on are dropped, music first, least recently heard first, and decoded again when they next play
(a large Multiverse track then starts 0.4 to 0.6 s later, as on its first play). A track is decoded only if a music
source still wants it once the engine's step is over, at most two at a time. `tools/engine-resources.json`
is the explicit redistributable allowlist; no commercial DAT content enters the
Docker image or that bundle.

Local files survive logout and ordinary browser restarts for the same account.
Browsers can evict storage, and private browsing or quota restrictions can prevent
it. The UI reports storage errors and offers **Use for this session** explicitly.
That fallback lasts for the current page; it is not guaranteed across navigation.
Replace/Remove controls are available on Play and Account. Removing local files
does not alter cloud progress. Authorization is still required: this is not
offline play.

There is no asset upload endpoint. DAT bytes and extracted resources never enter
request bodies or diagnostics. External accounts never fall back to server assets,
including assets previously cached by a different account. Save compatibility and
import checks use metadata rather than the restricted manifest.

## Interfaces and security

- `/api/auth/me` includes canonical `role` and explicit `capabilities`, retaining
  the existing `admin` field.
- `/api/game/config` returns account-bound compatibility metadata, asset source
  and independent engine-resource identity; it contains no commercial bytes.
- `/api/game/resources` serves only the reviewed engine bundle to playable accounts.
- Every private `/api/assets` operation requires Admin or Normal.
- Every `/api/tests` operation requires Admin, including availability and polling.
- `/api/mods/files/{id}` serves operator-placed Hyperspace files to every playable role and never Multiverse; see
  `docs/MODS.md`.
- `/api/saves` (save model 3, [SAVES.md](SAVES.md)): up to 30 saves per account, each holding its unlocks and run, with
  revisions, per-save locks (`X-FTL-Instance` per tab, `X-FTL-Device` per browser) and snapshots. Saves lists every
  save with its mods badge (none without mods), a status badge only when it differs from the list's own line ("Synced
  14:05", "In this browser only"), lock line, Play and a ⋯ menu (Rename, Download backup, Recovery snapshots, Mods,
  Delete); the Play page names the save Launch FTL uses ("Save: Save 2 · No mods") with a Change link. Play,
  Saves and Mods re-read their data whenever they become visible (tab switch, focus, `visibilitychange`), after every
  action and when another tab of the browser changes saves or mods (`BroadcastChannel` `ftl-saves`, the `storage`
  event of `ftl-mods-enabled:*`); no reload is needed. Questions use the page's own dialogs, never
  `prompt`/`confirm`/`alert`.
- Account administration mutations require the current `version`; role changes
  use `PATCH /api/admin/users/{id}/role`. Deletion uses `DELETE` with
  `confirmUsername` and `version`. The details endpoint reports the live data removed.
- Website requests carry `X-FTL-Account` to reject operations from a stale account
  tab. Cookies, expiry, password-change requirements and CSRF protection still apply.

Authentication is server-validated before the initial Razor shell is displayed.
Client session checks distinguish signed-out, required password change and
retryable connection failure. Optional account tools cannot turn a valid session
into a sign-in screen. Game and diagnostics modules load when needed. Saves are in
this browser before anything is sent, so navigation and connection failures lose
nothing; revisions and per-save locks protect the account's copy.

## Screen layout

The game bar's **Layout** (`web/layout-setting.mjs`; rules in [HUD_LAYOUT.md](HUD_LAYOUT.md)): **Original** (the
default) keeps the 1280×720 picture with bars on other window shapes; **Wide** and **Custom** draw the flight screen in
the window's own shape (between 4:3 and 32:9), lift the page's width cap and fit the canvas to the window under the bar.
Custom's **Arrange** opens the arranger in the running game; **Reset** forgets the places. A setting
of this browser (`localStorage` `ftl-hud-layout`), applied at once; Custom's places are kept per mod setup of the game
started ([HUD_LAYOUT.md](HUD_LAYOUT.md#per-setup); `useSetup` from `web/app.mjs` at launch). Menus and the hangar keep the
16:9 picture.

## Pinch to zoom

The game bar's **Zoom** menu (`web/zoom-setting.mjs`, `web/zoom.mjs`; its button reads "Zoom: Off" or "Zoom: On") holds
**Pinch to zoom**: off by default, a setting of this browser
(`localStorage` `ftl-zoom`, like the debug console's), applied to the running game at once and kept for the next. With it
on, the same menu has the minimap's options: Minimap, its size (Small, Medium, Large) and Move it back top right.

The bar itself is Zoom, Layout, **Debug** (a menu with Debug logging and Mark issue, which most games never need),
Save, Fullscreen and Save and close (and Console while the debug console is on): two rows at a phone's width.
The rules and numbers are the Android app's ([ANDROID.md](ANDROID.md#pinch-to-zoom)):

- Touch: the first finger is held back until it moves 2.5 % of the canvas's height, is held 0.15 s or lifts, then the
  game gets it with what it did, in order; a second finger meanwhile makes a pinch (1x to 4x, the point between the
  fingers stays under them, both fingers move the picture), and the game gets neither. Two fingers tapped together go
  back to 1x, or at 1x zoom 2x there. A pinch ending below 1.1x is 1x. The browser's own pinch and pan are off the canvas
  (`touch-action: none`) while the setting is on.
- A computer: Ctrl and the mouse wheel zoom on the pointer, which is also what a trackpad's pinch sends; the minimap
  moves the view. Without the setting Ctrl and the wheel stay the game's wheel.
- The canvas is scaled with a CSS transform inside the game container, so its bounding box, which every pointer is mapped
  through, is the zoomed one: a click or tap reaches the game point under it. The game draws as always.
- The minimap (while zoomed) is the game's picture copied each frame onto a small canvas, the part in view framed, beside
  a bar to drag it by (its place is kept; below the map in the top half, above it in the bottom half) and a 1× button; a click or finger on the picture moves the view there. Its
  pointers never reach the game.
- Off, there is no zoom object at all: the canvas has no transform, no `touch-action`, and every pointer goes as before.

Checked by `tests/zoom-ui.mjs` in `tests/menus.mjs` (Chromium with real touch input, Firefox with the mouse and Ctrl+wheel).

## Verification and recovery

Mutating acceptance scripts require disposable fixtures. Focused coverage lives
in `tests/accounts.mjs`, `tests/account-recovery.mjs`, `tests/session-ui.mjs`,
`tests/dat.mjs` and `tests/website-ui.mjs`. The packaged seven groups and authenticated
launcher acceptance also exercise existing engine/save/diagnostic behavior.
Keep real DATs, browser profiles, screenshots, credentials and traces in ignored
`.build/`; do not commit them.

Recovery must preserve these role restrictions. An older image using the broad
Play policy is unsafe after External user accounts exist. The website recovery
image retains the current authorization and deletion services with the previous
website. External importing can be temporarily unavailable during recovery;
server assets remain denied. Use the same environment's persistent database,
encryption keys, saves, settings and matching private assets.

Stop the service before operator recovery. `dotnet Ftl.Server.dll recover-admin`
selects an existing canonical administrator that is not pending deletion; an
optional username chooses one explicitly. It never creates or promotes an account.
The one-time credential is written privately to `/data/admin-recovery.txt`.

Implementation references: [ASP.NET role authorization](https://learn.microsoft.com/en-us/aspnet/core/security/authorization/roles?view=aspnetcore-10.0),
[Web Workers](https://developer.mozilla.org/en-US/docs/Web/API/Web_Workers_API/Using_web_workers),
[browser storage limits](https://developer.mozilla.org/en-US/docs/Web/API/Storage_API/Storage_quotas_and_eviction_criteria).
