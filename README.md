# End City Tracker (Minecraft 26.2)

Client-side Fabric mod for Minecraft **26.2** and **26.3** that detects, tracks, and guides you to **End Cities** and **End Ships (Elytra)** with real Elytra loot detection, seedless corridor routing, a live HUD compass + corridor radar, clickable `/et` chat menu, and automatic **Xaero's Minimap & World Map** integration.

- **Minecraft 26.3:** [`main`](../../tree/main) branch
- **Minecraft 26.2:** `mc-26.2` branch (current)
- **Changelog:** [CHANGELOG.md](CHANGELOG.md)
- **Downloads:** [Modrinth](https://modrinth.com/mod/end-city-tracker) · CurseForge (Project ID `1872971`)

![Live End Ship HUD & Waypoints](docs/hud.png)

## Features

- **Real Elytra Loot Detection & Manual Confirmation** — End Ships stay tracked until you actually take the Elytra from its `ItemFrame` (or confirm manually with **`K`** / `/et done`). Looted cities/ships switch cleanly to dimmed gray markers without losing your history.
- **Seedless Corridor Routing & HUD Radar** — Works seamlessly even when the world seed is unknown: persistently maps swept `128×128` End corridors per world, guides you along unexplored corridors without circling, locks onto any unlooted city/ship found nearby, and draws a live `17×17` **Corridor Radar** under the HUD.
- **Opt-In Seed-Based Exact Prediction** — Run `/et seed` in singleplayer (or `/et seed <value>` on servers) whenever you want exact structure & ship prediction, or disable it anytime with `/et seed off` to fly purely in seedless mode.
- **Ships-Only (Elytra) Filter** — Filter navigation exclusively to cities that contain an End Ship (`/et ships`).
- **Live HUD Compass** — Displays distance, coordinates, directional arrow, ship/Elytra status, and rebindable hotkeys (`H` toggle HUD, `K` mark looted — displayed in canonical English across all locales).
- **Xaero's Minimap & World Map Integration** *(optional)* — Automatically creates color-coded waypoints:
  - Gold `S` — Unlooted End Ships (Elytra)
  - Gray `S` — Looted End Ships
  - Purple `E` / Gray `E` — Regular End Cities (unlooted / looted)
  - Yellow `★` / Cyan `→` — Active predicted ship or seedless corridor route node
- **Subtle Discovery Sound** — Soft chime played strictly when a new End City / End Ship is discovered.
- **Bilingual Localization** — Full English (`en_us`) and Russian (`ru_ru`) UI and chat support.

![Xaero's World Map Integration](docs/worldmap.png)

## Commands

Run `/et` to open the interactive clickable chat menu — no need to memorize commands:

![Clickable /et Menu](docs/chat_menu.png)

| Command | Description |
| --- | --- |
| `/et` | Open the clickable status & control menu |
| `/et start` | Start navigation (seed prediction if set, or automatic seedless corridor routing) |
| `/et stop` | Stop navigation and clear temporary prediction/route waypoints |
| `/et done` | Confirm current/nearest ship or city as looted (or press `K`) |
| `/et skip` | Skip the current target or corridor and pick the next one |
| `/et route [on\|off\|radar\|clear]` | Toggle seedless corridor routing, toggle HUD radar (`AUTO`/`ON`/`OFF`), or clear swept corridor history |
| `/et ships` | Toggle **Ships-only (Elytra)** mode |
| `/et seed [value\|on\|off]` | Load singleplayer seed, set server seed, or disable seed search (`/et seed off`) |
| `/et list` | List discovered End Cities in the current world |
| `/et hud` | Show or hide the HUD overlay (or press `H`) |
| `/et clear` | Clear saved cities and swept corridors for the current world |

## Requirements

- **Minecraft:** `26.2` (`mc-26.2` branch) or `26.3` (`main` branch)
- **Mod Loader:** Fabric Loader (`>=0.16.0`)
- **Required:** [Fabric API](https://modrinth.com/mod/fabric-api)
- **Optional:** [Xaero's Minimap](https://modrinth.com/mod/xaeros-minimap) / [Xaero's World Map](https://modrinth.com/mod/xaeros-world-map)
- **Java:** 25+

## Building from Source

```bash
./gradlew build
```

The compiled mod JAR will be placed in `build/libs/`.

## License

Licensed under the [MIT License](LICENSE).
