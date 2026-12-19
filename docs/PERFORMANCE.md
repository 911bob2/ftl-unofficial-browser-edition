# Browser performance

The Java/Kotlin engine is compiled ahead of time to JavaScript by TeaVM. A JVM
does not run on the player's device. Rendering uses WebGL2 and audio uses Web
Audio. Combat runs on the client; server CPU and network latency do not determine
the frame rate once the game assets have loaded.

TeaVM runs the Java/Kotlin engine code in the browser.
This build targets JavaScript, not WebAssembly. TeaVM performs ahead-of-time
optimization, but the browser still executes the generated JavaScript. See
[TeaVM's overview](https://teavm.org/docs/intro/overview.html).

Options → Video's Frame Limit row cycles 30, 60, 90, 120, 240, 360 and Unlimited.
The selection is a setting of this device (browser or app), not part of a save, and does not sync;
with none stored it is 60. A click or Right/Enter/Space steps forwards, Left steps back, and a
saved cap between two steps moves to the nearest step. Unlimited removes the application's drawing
limit. Input/simulation still update on browser animation callbacks regardless
of that drawing limit. Drawing-based UI animations and tooltip delays receive
the accumulated elapsed time between drawings; a real-door regression checks
the same opening progress at 30/60/120/240 drawings per second. The browser normally schedules callbacks at the display
refresh rate, so Unlimited does not guarantee more than 60 FPS on a 60 Hz surface.
See [animation-frame scheduling](https://developer.mozilla.org/en-US/docs/Web/API/Window/requestAnimationFrame).

The benchmark reports intervals between actual drawings and includes update
work accumulated between them. Headless checks cover 30 FPS drawing
with independent update callbacks and persisted finite/unlimited preferences in
Chromium and Firefox. Synthetic timestamps cover eight refresh rates through
500 Hz. The measurements below are a single sample.

## Repeatable combat benchmark

The authenticated website **Tests** page (`/Diagnostics`) has a **Benchmark**
preset in the normal application build, including Production. It creates isolated Advanced Edition / Hard runs with
an invulnerable Kestrel, enters each of the three real flagship phases, warms up
for two seconds, then measures 5, 10 or 30 seconds of normal animation-frame simulation
and rendering per phase, with a temporary FPS limit or Unlimited. It does not write cloud saves. It measures with the
tab in the foreground; hiding or stopping the game cancels the measurement.

The page is **Tests** in the website navigation of the same server. An anonymous
account, a disabled account, or one awaiting initial password rotation receives HTTP 403 from this page. Integration checks use
separate disposable databases and packaged container browsers. Their timings
describe the container; the Benchmark preset measures the current browser and
PC. See [launcher tests](TESTS.md) for selection, cancellation and report export.

The report includes FPS, median and 95th-percentile frame intervals, update and
render work, intervals longer than 33.34 ms, and approximate JavaScript heap
usage where Chromium exposes it. Render work measures CPU time issuing WebGL
commands, not GPU completion. FPS and frame intervals include actual frame
pacing. The heap figure excludes other browser/GPU memory and is not a total
RAM requirement. These short samples do not cover every combat effect, loading,
long-session memory growth, or thermal throttling.

## Testing slower CPUs

Desktop Chrome's CPU throttling (DevTools, **Performance > Environment settings > CPU**) runs the same benchmark as
on a slower CPU, with network throttling off. Below, the 4x and 6x figures are arithmetic from the unthrottled run;
only the 20x slowdown is measured.

Current Chrome also offers calibrated low-tier and mid-tier mobile CPU presets
(**Settings > Throttling > CPU throttling presets > Calibrate**). Calibration
reloads the page, so the benchmark runs after it. See the official
[CPU throttling documentation](https://developer.chrome.com/docs/devtools/settings/throttling/)
and [fixed slowdown controls](https://developer.chrome.com/docs/devtools/device-mode/#throttle-the-cpu-only).

Throttling approximates slower CPU execution relative to the host. It does not
replicate an older integrated GPU, constrained RAM, different CPU architecture,
or laptop thermal behavior. Changing the viewport or choosing a device name by
itself is not a CPU benchmark.

A browser driven without a CPU-throttling control gives **unthrottled** results;
time budgets multiplied from them are estimates.

## Measured baseline

Unthrottled Chromium 154 at a canvas backing resolution of
1280 × 720 runs the three flagship phases as follows.

| Flagship phase | Average FPS | Frame interval p95 | Update + render work p95 | Intervals >33.34 ms | Approx. JS heap |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1 | 60.8 | 16.8 ms | 3.9 ms | 0 / 609 | 187 MiB |
| 2 | 59.8 | 16.8 ms | 4.1 ms | 1 / 599 | 177 MiB |
| 3 | 60.8 | 16.8 ms | 4.5 ms | 0 / 609 | 215 MiB |

Simulation update p95 is about 0.6 ms in every phase; most of the work is render
submission.

The 60 FPS frame budget is 16.7 ms; the 30 FPS budget is 33.3 ms. The worst work
p95 (4.5 ms) times four is 18 ms, times six 27 ms: by that arithmetic, not a throttled
measurement, a modest laptop with hardware WebGL2 reaches 30 FPS and possibly 60. Not
verified: weak hardware and long sessions.

## Firefox and mixed-refresh monitors

The Tests workspace distinguishes **Game FPS**, the requested drawing limit,
and **Browser callbacks/s** during each flagship phase. A separate **Check browser
rate** button measures three seconds of animation callbacks without running the
engine. Its result can change when the window moves, display settings change or
the browser restarts; exported samples include time, screen size, pixel ratio and window
position. This measures delivered callbacks, not physical presentation or a panel's
advertised refresh rate. Workload can lower the callback rate too. Stop or a hidden
tab invalidates this browser-only sample. Unlimited draws once per callback; the
30 FPS cap reduces draws; browser callback counts do not change.

In Firefox 157.0 (source revision
`8eb25af4acf031ab1e06abf1a912275083c820ed`), Windows
`D3DVsyncSource::UpdateVBlankOutput`, the hardware clock selects
`MonitorFromWindow(nullptr, MONITOR_DEFAULTTOPRIMARY)`: the **primary display**,
not the display containing the browser window. Its interval is initialized from
DWM composition timing, with a 60 Hz fallback, so a Firefox window moved to another
monitor keeps the primary display's timing. See the
[Firefox 157.0 Windows source](https://hg.mozilla.org/releases/mozilla-release/raw-file/8eb25af4acf031ab1e06abf1a912275083c820ed/gfx/thebes/gfxWindowsPlatform.cpp)
and [Mozilla's Windows source browser](https://searchfox.org/firefox-main/source/gfx/thebes/gfxWindowsPlatform.cpp).

Firefox has no universal 60 FPS maximum. `layout.frame_rate` defaults to `-1`
(automatic platform timing); positive values force software vsync. Missing
platform timing falls back to 60, and resist-fingerprinting can also force 60;
turning privacy protections off is not a performance fix. See
[preference defaults](https://searchfox.org/firefox-main/source/modules/libpref/init/StaticPrefList.yaml)
and [frame-rate selection](https://searchfox.org/firefox-main/source/gfx/thebes/gfxPlatform.cpp).
On such a machine Firefox's callback rate follows the rate set for the primary monitor in **Windows Settings → System →
Display → Advanced display**
([Microsoft's refresh-rate instructions](https://support.microsoft.com/en-au/windows/hardware/display-graphics/change-the-refresh-rate-on-your-monitor-in-windows)).

Not verified: real high-refresh displays, also with a Firefox window moved between monitors
or restarted. The packaged Firefox tests check the instrumentation and that drawings
follow callbacks; the synthetic 500 Hz fixture is not a 500 FPS measurement.

## 20x CPU slowdown

At a 20x CPU slowdown (Chrome) the renderer does not sustain 30 FPS: flagship phases
1/2/3 run at about 4.6/5.0/5.4 FPS, with render work p95 of about 271/232/251 ms and
update p95 of 2.2/37.4/17.4 ms (measured under throttling, not multiplied from the
baseline).

The engine is not specially optimized for speed, and it targets JavaScript only.

## Rendering and gameplay RNG

Screen shake uses a separate cosmetic random source, not the persistent
simulation RNG, so rendered offsets draw nothing from gameplay. Ordinary damage/render checks at 30/60/120/240 FPS and all tutorial
instruction panels preserve gameplay RNG and serialized state in Chromium
and Firefox. This is about correctness, not speed.
