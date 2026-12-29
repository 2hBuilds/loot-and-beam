# 2h Loot and Beam

> The full description: every tab, setting and rule. The short version is the plugin's page on the Plugin Hub (the
> repository's README).

**Wiki drop tables in the sidebar, and loot beams with orbiting pets for the items you choose.**

A RuneLite plugin in two halves that meet in the middle. One half is a drop-table panel: type a monster (or an
item) and read its OSRS Wiki drop table without leaving the client, with rarity, quantity and gp value on every
row. The other half is the beams: pick any item from that table — or straight out of your inventory — give it a
beam and rings of orbiting creatures, and from then on that item lights up wherever it is lying on the ground.
Every item gets its own look, and an alert if you want one.

---

## What it does

### Drops — the wiki drop table, in the sidebar

- Search any **monster** and get its drop table, grouped the way the wiki groups it, with **rarity**,
  **quantity** and a **VALUE** per row taken from RuneLite's own Grand Exchange guide price and drawn in the
  game's coin-stack colours.
- Search an **item** instead and get the wiki's item-sources view — everything that drops it.
- **Shift + right-click a monster** in the game and pick "Lookup Drops" to open its table. To see it on every right-click, or
  never, change "Lookup Drops" in the sidebar's settings menu.
- Suggestions appear while you type, and a near miss gets a "did you mean".
- Sort the table by price, or flatten the whole thing into one list ordered by value.
- Grid or list view, pinned sections, excluded monsters, and a colour for each rarity band.

### Beams — the items you care about, lit up on the ground

- Assign a **beam** (the centre piece) and **orbits** (creatures circling the pile, up to six rings of them) to any
  item.
- Several items on one tile **all show**, each with its own effect.
- Assign from a drop row, from the inventory (**shift + right-click → "Set beam"**), or from the **Items** tab.
- An assigned item beams **whenever it is on the ground** — not just at the moment it drops. Teleport away and
  back, hop worlds, log out and in: the beam is still there.
- One click takes it all off again ("Remove beam", or Remove on the Items tab), with a **10 second Undo**.
- Marked items are also coloured in the ground right-click menu and in the hover text, so you can find them
  without the beam.

### Big drops — hard to miss

- A drop worth more than your **Big drop value** (1M to start) shows in full, and everything else on its tile shrinks
  to one small effect until you pick the big one up.
- Mark any item as **priority** (the star on the Items tab, or shift + right-click → "Mark priority") and it is
  treated the same way whatever its price. Good for a clue scroll or an untradeable.
- Turn on the **bell** for an item and a sound plays when it drops for you, with a line in chat. Pick the sound
  in the sidebar's settings menu, drag the volume and press Play to hear it; a screen flash and a tray notice are there if you want them.
- A **gold bell** shows on screen from that drop until you pick it up or it disappears. Hold Alt to drag it where you
  want it. "Bell on screen" in the sidebar's settings menu can keep it there all the time, grey when nothing
  is down, or turn it off.

### Made to run on any computer

- **Effects on screen** is one limit for everything the plugin draws (75 to start). When there is more loot than
  that, your priority items come first, then the most valuable, and every other drop keeps one small effect.

### Build and Saved — make your own

- The **Build** tab previews a beam on a workbench tile in front of your player while you change it: effect,
  colour, scale, lift, transparency, up to ten effects in the centre and up to six orbits, each with its own size,
  number of places, speed and direction.
- Every effect is a **curated catalogue entry** — pets, projectiles, graphics objects that were checked one by
  one. There is no id box anywhere in this plugin, by design (see *Plugin Hub rules* below).
- **Saved** keeps your builds as named presets with a captured picture of each.
- One item can use up to **60 objects**, split between the centre and the orbits any way you like. The tab shows how
  many you have used.

---

## Settings

Everything is under **2h Loot and Beam** in the RuneLite settings panel:

| | |
| --- | --- |
| **Drop panel** | default view (grid/list), rarity and quantity display, gp value on/off and which price, the three value colours, the three rarity colours, sort order, items per row, pinned sections, right-click menu for monsters, excluded monsters, item links |
| **Loot beams** | show loot beams, **own drops only**, **effects on screen**, **big drop value**, alert sound and volume, drop alert, animated effect pictures |
| **Marking** | mark items from the inventory, colour marked items in menus |

Your beams, orbits, presets and item assignments live in `~/.runelite/plugin-data/loot-and-beam/`
(`custom-beams.json`, `custom-orbits.json`, `assignments.json`, `effect-defaults.json`), and the `wiki` folder beside them keeps copies of up to 300
drop tables you have looked up. It is safe to delete. Nothing else on your machine is written or read.

## What leaves your client

Only what the drop panel needs to draw a table: **the name you searched** goes to
`oldschool.runescape.wiki` over HTTPS, using RuneLite's own injected HTTP client and a User-Agent that
identifies this plugin. When a page shows no drop table, the same name goes to the wiki's
own data service on the same host. Item images come from there too. Nothing about your account, your location, your
inventory or your drops is ever sent anywhere, and the plugin talks to no other host.

## Installing

From the RuneLite **Plugin Hub** (the plug icon in the sidebar): search *2h Loot and Beam* and press Install.

## Building it yourself

JDK 17, then:

```
./gradlew test          # the plugin's own test suite
./gradlew jar           # build/libs/loot-and-beam-<version>.jar
```

Both build against the RuneLite version pinned in `build.gradle`. To build against another one:

```
./gradlew test -PruneLiteVersion=1.13.10
```

`src/test/java/com/lootandbeam/LootAndBeamPluginLauncher.java` has a `main()` that boots a developer-mode
RuneLite with this plugin injected, for running it from an IDE. It lives in the **test** source set, so it is
never part of the packaged jar. It needs assertions on (`-ea`): `ExternalPluginManager.loadBuiltin` refuses to
run without them.

## Plugin Hub rules this plugin is built around

- **No id input.** Every effect the user can pick is a catalogue constant. A saved layer names an effect by
  *name*, and exactly one class turns that name into a cache recipe; a name that is not in the catalogue
  produces no object at all. There is no model, NPC, animation or sound id field anywhere in the UI.
- **The injected clients only.** The plugin never constructs its own `Gson` or `OkHttpClient` — RuneLite's are
  injected. A test in this repo fails the build if that ever changes.
- **Nothing on the game thread that should not be.** Every read of game state happens on the client thread.
- **It fires after the fact.** A beam is drawn over an item that is already lying on the ground and visible,
  and it can be limited to your own drops. It predicts nothing and simulates nothing.

## Credits

The drop-table panel (`com.lootandbeam.lookup`) is a **fork of [Loot Lookup][loot-lookup] by Tom Donohue**,
used and redistributed under its BSD 2-Clause licence. The original notice, which this repository keeps in
`src/main/java/com/lootandbeam/lookup/LICENSE-loot-lookup.txt` and in the header of every forked file:

```
BSD 2-Clause License

Copyright (c) 2022, Tom Donohue
All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

1. Redistributions of source code must retain the above copyright notice, this
   list of conditions and the following disclaimer.

2. Redistributions in binary form must reproduce the above copyright notice,
   this list of conditions and the following disclaimer in the documentation
   and/or other materials provided with the distribution.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```

Drop data is read from the [OSRS Wiki][wiki] (CC BY-NC-SA 3.0), which is not affiliated with this plugin or with RuneLite.

## Licence

BSD 2-Clause — see [`LICENSE`](LICENSE). Copyright (c) 2026, 2hBuilds.

## Bugs and requests

Join the [2hBuilds Discord](https://discord.gg/nsam4CfWzf) or open an issue:
https://github.com/2hBuilds/loot-and-beam/issues

[loot-lookup]: https://github.com/donth77/loot-lookup-plugin
[wiki]: https://oldschool.runescape.wiki
