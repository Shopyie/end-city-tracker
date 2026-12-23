# Changelog

## [1.5.0] - 2026-12-23

### Added
- **Optional JourneyMap Integration** (zero compile-time dependency, pure reflection) across **Minecraft 1.21.1, 26.2, 26.3, and 26.4** (**Fabric & NeoForge**).
  - Automatically syncs confirmed **End Ships** (#FFAA00), **End Cities** (#AA55FF), **Looted** markers (#888888), **Estimated** seed candidates (#FFFF55 / #55FFFF), and **Seedless Route** nodes (#00FFFF) to JourneyMap (minecraft:the_end).
  - Strictly scoped to modId = "endtracker" waypoints so player-created JourneyMap markers are never modified or deleted.
  - Added unified MapIntegration facade supporting Xaero's Minimap/World Map, JourneyMap, or both simultaneously with localized chat tags (+Xaero, +JourneyMap, +Xaero & JourneyMap).
## [1.4.0] - 2026-12-16

### Added
- **Real Elytra Loot Detection & Manual Confirmation**
  - End Ships are no longer marked visited simply by flying nearby. Instead, EndTracker monitors loaded `ItemFrame` entities holding `Items.ELYTRA` and marks an End Ship as looted only when the Elytra/frame is actually removed nearby (`<= 40` blocks with loaded chunk).
  - If you arrive at an already-looted ship (no Elytra frame found), a one-time clickable **`[✓ Mark Looted]`** prompt appears in chat instead of blindly auto-marking while flying past.
  - Added **`/et done`** command, `[✓ Mark Looted]` button in `/et`, and rebindable **`K`** hotkey to manually confirm any ship or city as looted and immediately advance navigation.
  - Looted Xaero waypoints now convert to dimmed vanilla **Gray `S` / `E`** (`End Ship (Looted)` / `End City (Looted)`) markers.
- **Seedless Corridor Routing & Built-in HUD Corridor Radar**
  - Works out-of-the-box on multiplayer servers with hidden seeds by persistently recording swept `128×128` End corridors per world.
  - Added deterministic corridor routing (`SeedlessRoutePlanner`) along unexplored `256`-block lanes (excluding the central main island `< 1050` blocks), preventing circular backtracking and automatically locking onto any unlooted city/ship discovered along the way.
  - Running **`/et start`** without a world seed automatically starts Seedless Corridor Routing; also controllable via **`/et route [on|off|radar|clear]`**.
  - Added a live **`17×17` HUD Corridor Radar** right below the compass panel (green swept cells, gold unlooted ships, gray looted ships, purple cities, cyan next corridor) plus a temporary cyan **`→`** waypoint on Xaero's Map.
- **Opt-In Singleplayer Seed**
  - Singleplayer world seeds are no longer pulled automatically on world join.
  - Run **`/et seed`** (or click **`[+ Load Seed]`** in `/et`) in singleplayer to enable exact seed-based structure prediction, and disable it anytime with **`/et seed off`** (or `/et seed clear`).
- **Canonical English Keybind Labels**
  - HUD and chat keybind hints (`H`, `K`, `Space`, `LShift`, `Mouse 4`, etc.) now render consistently using English key names even when playing with Russian localization or layout.

## [1.3.0] - 2026-12-13

### Added
- Initial public release for Minecraft **26.3** and **26.2**.
- Real-time chunk-section End City & End Ship detection, seed-based prediction, Ships-only (Elytra) filter, HUD directional compass, subtle discovery sound, clean `/et` clickable chat menu, Xaero's Minimap & World Map integration, and full `en_us` / `ru_ru` localizations.
