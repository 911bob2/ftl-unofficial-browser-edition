# Notices & licenses

Engine sources derive from Project Wormhole / Pocket Wormhole; their notices follow.
No original FTL content is distributed.

The website uses Chakra Petch (SIL Open Font License), Tailwind CSS and daisyUI (MIT), and browser compression/export
uses fflate (MIT). Their license texts are included beside this notice. Roboto's
Apache-2.0 license is also retained. The packaged notices can be read at `/Licenses`.

Pocket Wormhole is a native Android port of [Project Wormhole](https://gitlab.com/znixian/xftl),
a clean-room reimplementation of the FTL
engine. The website shell uses three public images from Subset Games' own website (the FTL
logo, a star background and a honeycomb texture); their source URLs are recorded in
`web/ftl/README.md`. No game files are included: neither the source nor the Docker
image contains `ftl.dat` or anything extracted from it. A server operator prepares
their instance from their own legally obtained copy, and its Admin and Normal accounts get
those prepared assets. Guests, local-only players and External accounts bring their own
`ftl.dat` from their own copy of FTL: Faster Than Light: the website caches it in the
browser, the Android app imports it through the system file picker. It is never uploaded.

FTL: Faster Than Light is © Subset Games. This is an unofficial fan project, not
affiliated with, endorsed by, or connected to Subset Games in any way. If you
represent Subset Games and would like it taken down, email ftl@911bob.dev and it
will be.

Discord and GitHub logos are trademarks of their owners, used unmodified to link to
the project's community server and source code.

## This project

FTL: Unofficial Browser Edition, source at
https://github.com/911bob2/ftl-unofficial-browser-edition.
Copyright © 2026 911bob2 and the Pocket Wormhole and Project Wormhole contributors.

Licensed under the [GNU Affero General Public License v3.0](AGPL-3.0.txt) or (at your
option) any later version. The upstream Project Wormhole / Pocket Wormhole code is
GPL-2.0-or-later ([text](LICENSE)) and is used here under version 3 terms. Anyone
who runs a modified version for users over a network must offer those users its
source (AGPL section 13).

## Third-party components

| Component | Copyright | License |
|---|---|---|
| [Project Wormhole (xftl)](https://gitlab.com/znixian/xftl) | Campbell Suter (ZNix) and contributors | GPL-2.0 (or later, per upstream) |
| [Slipstream Mod Manager](https://github.com/Vhati/Slipstream-Mod-Manager) (partial, `net.vhati.*`) | Vhati and contributors | GPL-2.0 |
| [JOrbis / JOgg](http://www.jcraft.com/jorbis/) (`com.jcraft.*`, `third_party/jorbis/jorbis-core.jar`) | ymnk, JCraft,Inc. | LGPL-2.1 (modifications included with the source) |
| PNGDecoder (`org.newdawn.slick.opengl.PNGDecoder`) | 2008-2010 Matthias Mann | BSD-3-clause |
| [JDOM 2](https://github.com/hunterhacker/jdom) | JDOM authors | JDOM license (Apache-style) |
| [SLF4J](https://www.slf4j.org/) | QOS.ch | MIT |
| [Jackson](https://github.com/FasterXML/jackson) | FasterXML | Apache-2.0 |
| [JetBrains Annotations](https://github.com/JetBrains/java-annotations) | JetBrains | Apache-2.0 |
| Roboto font (baked for the ship editor) | Google | Apache-2.0 |
| [Lua 5.3.6](https://www.lua.org/) (`third_party/lua-5.3.6`, in `web/vendor/hs-lua.wasm` and `web/vendor/ftlman-lua.wasm`) | Lua.org, PUC-Rio | MIT ([text](Lua-LICENSE.txt)) |
| [ftlman](https://github.com/afishhh/ftlman) 0.7.4: mod merge rules (`web/mods/merge.mjs`, `append.mjs`) and the Lua patch-script API (`hs-lua/ftlman.c`, `web/mods/lua.mjs`, in `web/vendor/ftlman-lua.wasm`) ported from its source | afishhh and ftlman contributors | GPL-2.0 (its `LICENSE`) |
| [FTL Hyperspace](https://github.com/FTL-Hyperspace/FTL-Hyperspace) commit 1b05a07 (behaviour of release 1.23.2): Lua API tables and `%luacode` generated into `hs-lua/gen/` and `LuaApi.kt` from the C++ wrappers SWIG generates from its `.i` files, and engine code ported from its sources (`xyz.znix.xftl.hs`) | FTL Hyperspace contributors | GPL-3.0-or-later |
| [FTL Hyperspace](https://github.com/FTL-Hyperspace/FTL-Hyperspace) release v1.23.2 (commit db570d7), `Hyperspace.ftl` unmodified: offered for download by servers whose operator placed it (Mods panel); not in this repository or the image ([notice and credits](Hyperspace-NOTICE.md)) | FTL Hyperspace contributors | GPL-3.0-or-later ([text](GPL-3.0.txt)) |
| [FTL Profile Editor](https://github.com/Vhati/ftl-profile-editor) | Vhati and contributors | GPL-2.0; read as a description of the save format only, no code used (`NativeSave`, `vanillasave.Native*` are our own) |
| Android, JDK | Google / OpenJDK contributors | Android SDK & OpenJDK licenses |

`third_party/jorbis/jorbis-core.jar` is JOrbis 0.0.17 repackaged (JOgg + JOrbis without the
engine's patched `VorbisFile`, which is compiled from source in-tree).

The Android port layer (`com.pocketwormhole.android.*`, `org.lwjgl.*` shims)
is original code written for this port, licensed under the project's
AGPL-3.0-or-later.
