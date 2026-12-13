# End City Tracker (Minecraft 26.2)

Client-side Fabric mod for Minecraft **26.2** and **26.3** that detects, tracks, and guides you to **End Cities** and **End Ships (Elytra)** with a clean HUD compass, clickable `/et` chat menu, and automatic **Xaero's Minimap & World Map** integration.

- **Minecraft 26.3:** [`main`](../../tree/main) branch
- **Minecraft 26.2:** `mc-26.2` branch (current)
- **Downloads:** [Modrinth](https://modrinth.com/mod/end-city-tracker) · CurseForge (Project ID `1872971`)

![Live End Ship HUD & Waypoints](docs/hud.png)

## Features

- **Real-time End City & End Ship Detection** — Scans loaded chunks for End Cities and reliably distinguishes **End Ships (Elytra)** from regular cities.
- **Seed-Based Exact Prediction** — Automatically uses the world seed in singleplayer (or a manual `/et seed <value>` on servers) to predict unvisited cities and ships ahead of you without chunk lag.
- **Ships-Only (Elytra) Filter** — Filter navigation exclusively to cities that contain an End Ship (`/et ships`).
- **Live HUD Compass** — Displays distance, coordinates, directional arrow, ship/city badge, and standby status. Toggle anytime with **`H`** (rebindable) or `/et hud`.
- **Xaero's Minimap & World Map Integration** *(optional)* — Automatically creates color-coded waypoints:
  - Orange `S` — Discovered End Ships (Elytra)
  - Purple `E` — Discovered End Cities without ships
  - Gold `★` — Active predicted navigation target
- **Subtle Discovery Sound** — Soft chime when a new End City / End Ship is discovered.
- **Bilingual Localization** — Full English (`en_us`) and Russian (`ru_ru`) UI and chat support.

![Xaero's World Map Integration](docs/worldmap.png)

## Commands

Run `/et` to open the interactive clickable chat menu — no need to memorize commands:

![Clickable /et Menu](docs/chat_menu.png)

| Command | Description |
| --- | --- |
| `/et` | Open the clickable status & control menu |
| `/et start` | Start automatic navigation to the nearest unvisited End City / Ship |
| `/et stop` | Stop navigation and clear temporary prediction waypoints |
| `/et skip` | Skip the current target and pick the next closest one |
| `/et ships` | Toggle **Ships-only (Elytra)** mode |
| `/et seed [value]` | Show or manually set the world seed (useful on multiplayer servers) |
| `/et list` | List discovered End Cities in the current world |
| `/et hud` | Show or hide the HUD overlay (or press `H`) |
| `/et clear` | Clear saved city history for the current world |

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
