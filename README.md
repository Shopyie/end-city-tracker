# End City Tracker (End City & Elytra Finder)

Client-side **Fabric & NeoForge** mod for **Minecraft 1.21.1, 26.2, 26.3, and 26.4 / 26.4.1** that helps you find **End Cities and End Ships (Elytra)** — even on **multiplayer servers with hidden seeds**.

![HUD Compass and Seedless Corridor Radar](docs/gallery_1_radar_hud.jpg)

## Key Features

- **Works Without the Seed (Seedless Corridor Routing + `17×17` HUD Radar)**
  - Persistently tracks swept `128×128` End corridors per world so you never fly in circles on servers where the seed is hidden.
  - Guides you along unexplored `256`-block lanes (skipping the central main island) with a live `17×17` Corridor Radar below the compass and a cyan `→` waypoint in Xaero's Map and/or JourneyMap.
- **Real Elytra Loot Detection & Manual Confirmation**
  - End Ships are **not** marked looted just by flying nearby. The mod watches loaded `ItemFrame` entities holding `Items.ELYTRA` and marks a ship looted only when the Elytra/frame is actually removed nearby (`<= 40` blocks).
  - For already-empty ships, a one-time clickable **`[✓ Mark Looted]`** prompt appears in chat. Press **`K`** or run `/et done` anytime to confirm manually.
  - Looted waypoints automatically dim to vanilla **Gray `S` / `E`** (`End Ship (Looted)` / `End City (Looted)`).
- **Ships-Only (Elytra) Filter**
  - Toggle `/et ships` to ignore cities without ships and navigate strictly to **End Ships**.
- **Opt-In Singleplayer Seed & Known Server Seeds**
  - Singleplayer seeds are never auto-pulled on join. Enable exact vanilla structure prediction anytime with `/et seed` (or enter a known server seed with `/et seed <seed>`), and turn it off with `/et seed off`.
- **Xaero's Minimap / World Map & JourneyMap Integration (Optional)**
  - Works with **Xaero's Minimap & World Map**, **JourneyMap**, or **both simultaneously** — zero required map dependencies.
  - Automatically syncs confirmed **End Ships** (`#FFAA00`), **End Cities** (`#AA55FF`), **Looted** markers (`#888888`), **Estimated** seed candidates (`#FFFF55` / `#55FFFF`), and **Seedless Route** nodes (`#00FFFF`) in `minecraft:the_end` without ever modifying or deleting your personal waypoints.
- **Bilingual (`en_us` / `ru_ru`) & English Keybind Labels**
  - HUD and chat keybind hints (`H`, `K`, `Space`, `LShift`, `Mouse 4`, etc.) stay clean and readable even on Russian layouts/locales.

![Xaero's World Map Integration](docs/gallery_2_worldmap.png)

## Commands & Controls

Run **`/et`** (or **`/endtracker`**) to open the clickable control menu:

![Interactive /et Control Menu (EN & RU)](docs/gallery_3_chat_menu.jpg)

| Command | Action |
| :--- | :--- |
| `/et` | Open the interactive clickable menu |
| `/et start` / `/et stop` | Start or stop navigation (auto-uses seedless routing if no seed is set) |
| `/et done` (or **`K`**) | Manually mark the current city/ship as looted and move to the next |
| `/et skip` | Skip the current target without permanently marking it visited |
| `/et route [on\|off\|radar\|clear]` | Control seedless corridor routing and the `17×17` HUD radar |
| `/et ships [on\|off]` | Toggle **Ships-only (Elytra)** filter |
| `/et seed [value\|off]` | Load singleplayer seed, set a known server seed, or disable seed mode |
| `/et hud [on\|off]` (or **`H`**) | Toggle the HUD compass panel |
| `/et list` / `/et clear` | List or clear saved discoveries |

## Supported Versions & Branches

| Minecraft | Fabric Branch | NeoForge Branch |
| :--- | :--- | :--- |
| **26.4 / 26.4.1** | `mc-26.4` | `neoforge-26.4` |
| **26.3** | `main` | `neoforge-26.3` |
| **26.2** | `mc-26.2` | `neoforge-26.2` |
| **1.21.1** | `mc-1.21.1` | `neoforge-1.21.1` |

- **Fabric requirements:** Fabric Loader, Fabric API (required), Xaero's Minimap / World Map and/or JourneyMap (optional).
- **NeoForge requirements:** NeoForge (client-side only), Xaero's Minimap / World Map and/or JourneyMap (optional).
- **Java:** Java 21 (for MC 1.21.1) / Java 25 (for MC 26.x).

## Download

- **CurseForge:** https://www.curseforge.com/minecraft/mc-mods/end-city-tracker
- **Modrinth:** https://modrinth.com/mod/end-city-tracker
