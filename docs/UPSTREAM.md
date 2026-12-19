# Engine provenance

The directly maintained engine derives from Pocket Wormhole commit `001b19d99bbbfe71d9d38b557eed12d8625a0dba` (2026-09-25), based on Project Wormhole / XFTL.

Java/Kotlin sources under `engine/src/main/java`, resources under `engine/resources` and dependencies under `third_party` are authoritative; builds compile these sources directly with TeaVM 0.15.0. Browser adapters supply WebGL2, Web Audio, input and native XML persistence. ASP.NET handles identity, server game assets and cloud saves.

The project is AGPL-3.0-or-later; the upstream GPL-2.0-or-later text and embedded third-party notices are retained in `third_party/notices`. Game assets and credentials are not in the repository or images. The browser zlib bridge uses fflate 0.8.3 under MIT; its notice is in `web/vendor/fflate-LICENSE`. Tailwind/daisyUI are pinned in package-lock.json and compiled locally.

Behaviour follows desktop FTL 1.6.14; Hyperspace source governs Hyperspace features.
