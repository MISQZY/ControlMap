<div align="center">
  <h3>
    <a href="README.md">EN</a> |
    <a href="README-RU.md">RU</a>
  </h3>
</div>

<div align="center">
  <a href="https://github.com/MISQZY/ControlMap/releases">
    <img src=".github/assets/controlmap-icon.png" alt="ControlMap" width="180">
  </a>
</div>

<div align="center">
  <a href="https://github.com/MISQZY/ControlMap/releases"><img src="https://img.shields.io/badge/Bukkit-1.20.5%2B-ED8B00?style=for-the-badge" alt="Bukkit"></a>
  <a href="https://github.com/MISQZY/ControlMap/releases"><img src="https://img.shields.io/badge/Paper-1.20.5%2B-2196F3?style=for-the-badge" alt="Paper"></a>
  <a href="https://github.com/MISQZY/ControlMap/releases"><img src="https://img.shields.io/badge/Purpur-1.20.5%2B-9C27B0?style=for-the-badge" alt="Purpur"></a>
  <a href="https://github.com/MISQZY/ControlMap/releases"><img src="https://img.shields.io/badge/Folia-Supported-4CAF50?style=for-the-badge" alt="Folia"></a>
  <a href="https://github.com/MISQZY/ControlMap/releases"><img src="https://img.shields.io/badge/Java-21%2B-007396?style=for-the-badge" alt="Java 21+"></a>

  <h1>ControlMap – Every Territory &amp; Marker Under Your Control!</h1>

  <a href="https://github.com/BlueMap-Minecraft/BlueMap"><img src="https://img.shields.io/badge/BlueMap-Supported-008CE0?style=for-the-badge" alt="BlueMap"></a>
  <a href="https://github.com/jpenilla/squaremap"><img src="https://img.shields.io/badge/squaremap-Supported-2ECC71?style=for-the-badge" alt="squaremap"></a>
  <a href="https://modrinth.com/plugin/pl3xmap"><img src="https://img.shields.io/badge/Pl3xMap_v3-Supported-9B59B6?style=for-the-badge" alt="Pl3xMap v3"></a>
  <a href="https://github.com/webbukkit/dynmap"><img src="https://img.shields.io/badge/Dynmap-Supported-E67E22?style=for-the-badge" alt="Dynmap"></a>
  <a href="https://github.com/MISQZY/ControlMap/releases"><img src="https://img.shields.io/badge/Releases-Download-0058CC?style=for-the-badge" alt="Releases"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-1E88E5?style=for-the-badge" alt="MIT License"></a>
</div>

## What Is ControlMap? [![Ask DeepWiki](https://deepwiki.com/badge.svg)](https://deepwiki.com/MISQZY/ControlMap)

ControlMap is a modular **Minecraft server plugin** for **Bukkit, Paper, Purpur, and Folia** that unifies territories, claims, warps, player shops, islands, vanilla banners, and custom POI markers into one independent engine and publishes them to **all connected web maps at the same time**.

Clean defaults for quick setup, deep customization of layers, icons, popup templates, and localizations for everyone else.

### Why ControlMap instead of typical map addons?

| Feature | ControlMap | Typical map addon |
|---|:---:|:---:|
| Single engine publishing to BlueMap, squaremap, Pl3xMap v3, and Dynmap simultaneously | ✅ | ❌ (separate addon per map) |
| Time-budgeted chunked snapshot collection – no TPS spikes | ✅ | ❌ |
| Async geometry processing (JTS polygon hole splitting) & rendering | ✅ | ⚠️ (often on main thread) |
| Full **Folia** support (`RegionScheduler` / `GlobalRegionScheduler`) | ✅ | ❌ |
| Native **Minecraft Dialog UI** (1.21.6+) for `/poi` with chat fallback | ✅ | ❌ |
| Live in-browser language switching, search with camera fly-to, and layer filters in BlueMap | ✅ | ❌ |
| Automatic backups, YAML recovery, and optional **SQLite / MySQL / MariaDB** storage | ✅ | ❌ |
| Atomic `/cm reload` rollback – your server never loses active map layers on config error | ✅ | ❌ |
| Modular SPI architecture + public `ControlMapAPI` for third-party sources & map platforms | ✅ | ⚠️ (rarely) |
| Open source (MIT) & completely free | ✅ | ⚠️ (often freemium) |

### Requirements

**Java 21** or higher is required on any platform.

| Platform | Supported versions |
|---|---|
| **Bukkit / Paper / Purpur** | 1.20.5 – Latest |
| **Folia** | 1.20.5 – Latest |

### Configuration files (`plugins/ControlMap/`)

| File | Purpose |
|---|---|
| `config.yaml` | Refresh intervals, tick budget, locale, database, backups, update-checker, module toggles |
| `integrations.yaml` | Chat message formatting integration via **FlectonePulse** |
| `localization/messages_*.yaml` | Command texts, layer/group titles, and HTML popup templates (`en`, `ru`) |
| `modules/towny/config.yaml` & `layers.yaml` | Towny filters, wars, layer styles, and `TownLevel` spawn icons |
| `modules/poi/config.yaml`, `poi-types.yaml`, `pois.yaml` / `pois.db` | POI types, permissions, limits, Vault costs, Dialog UI, YAML/SQLite storage |
| `modules/worldguard/config.yaml` | Region filters, hidden flags, custom `controlmap-*` flags, and WorldGuard layers |
| `modules/warps/config.yaml` | Server warp filters (`ignored-warps`) and marker styling |
| `modules/shops/config.yaml` | Stock filters (`show-out-of-stock`, `hide-unlimited`) and shop marker styling |
| `modules/banners/config.yaml` & `banners.yaml` / `banners.db` | Vanilla map banners, `[map]` signs, limits, and YAML/SQLite storage |
| `modules/skyblock/config.yaml` | Island boundaries, center icon, and member list display limit |
| `modules/griefprevention/config.yaml` | Player claims, admin claims, subclaims, and minimum area filter |
| `modules/lands/config.yaml` | Lands territories, merged chunk polygons, land/nation colors, and balance |
| `modules/husktowns/config.yaml` | HuskTowns towns, bio, level, treasury, and merged chunk polygons |
| `modules/factions/config.yaml` | FactionsUUID / SaberFactions territories, power, leader, and claim borders |
| `modules/plotsquared/config.yaml` | PlotSquared plots (including merged mega-plots), owners, and trusted players |

## 🗺️ One Snapshot — Four Web Maps

`ControlMapEngine` collects world data once into a universal `RenderFrame` and pushes it to every active map platform in parallel:

<div align="center">
  <img src=".github/assets/controlmap-icon-animated.gif" alt="ControlMap orbiting web maps" width="180">
</div>

| Platform | Capabilities |
|---|---|
| 🌐 **BlueMap** | 2D polygons with holes, 3D extrusion, POI markers, web layer panel, live search with camera fly-to, and on-the-fly browser language switching |
| 🟩 **squaremap** | `SimpleLayerProvider` layers, polygons with holes, async icons via `IconRegistry`, escaped tooltips/popups |
| 🟪 **Pl3xMap v3** | `SimpleLayer` layers, polygons with holes, custom `IconImage` icons, and automatic re-registration after `/pl3xmap reload` |
| 🟧 **Dynmap** | `MarkerSet`, `AreaMarker` with async JTS hole splitting, 3D `Y` range, and custom marker icons |

> **Map localization**: **BlueMap** switches layer, group, popup, and POI languages live right in the browser. **squaremap**, **Pl3xMap**, and **Dynmap** use `locale` from `config.yaml`.

## 📍 Built-in POI & Native Dialog UI (1.21.6+)

The `:source-poi` module works out of the box with zero external dependencies:

- Configurable marker types, multiple icons, per-action permissions, limits, cooldowns, and descriptions (`/poi desc`).
- Optional **Vault** pricing for creating and moving POIs (`cost-create`, `cost-move`) with automatic refund on failure.
- Protection checks (**WorldGuard**, **Towny**, **GriefPrevention** — `respect-protections: true`) and public Bukkit events: `PoiPreCreateEvent`, `PoiCreateEvent`, `PoiPreMoveEvent`, `PoiMoveEvent`, `PoiDeleteEvent`.
- Storage in **YAML** (default), **SQLite**, **MySQL**, or **MariaDB** (shared `database:` section in `config.yaml` with auto-import from `pois.yaml`), plus portable JSON export/import via `/cm export` and `/cm import`.
- Interactive **Minecraft Dialog API** menu (Paper/Folia 1.21.6+) with MiniMessage styling, multiline inputs, `dialogs.mode: command` for proxies, and automatic chat fallback for older clients.

## 🚩 Vanilla Banners & `[map]` Signs

The `:source-banners` module requires no extra plugins:

- Anvil-renamed banners and right-clicking a banner with a filled map automatically create or remove map markers.
- Signs with `[map]` or `[controlmap]` on the first line appear on the map automatically.
- Automatic cleanup on break, explosion, fire, piston push, leaf decay, and supporting block loss (100% Folia-safe).

## 🔍 Smart Layer Controls & Live Search in BlueMap

- Dropdown module switcher right inside the BlueMap UI: toggle entire source modules in one click with persistent `localStorage` state.
- Live search across towns, regions, claims, POIs, warps, shops, and islands with module filters, coordinates display, `/tp` copy button, and smooth camera fly-to (automatically enabling hidden layers).
- Grouped layers with localized headings in the sidebar.

## 🎮 Commands & Permissions

### Plugin management (`/cm`, `/controlmap`)

| Command | Permission | Description |
|---|---|---|
| `/cm reload` | `controlmap.reload` | Reload configs and modules with automatic rollback on error |
| `/cm rescan` | `controlmap.rescan` | Trigger a full reconciliation across all active sources |
| `/cm status` | `controlmap.status` | Show last snapshot metrics and ControlMap update status |
| `/cm modules` | `controlmap.modules` | List active territory sources and web-map platforms |
| `/cm debug <name>` | `controlmap.debug` | Inspect any entity from any active source module |
| `/cm backup [create\|list]` | `controlmap.backup` | Create a config/data backup or list existing backups |
| `/cm export [poi]` | `controlmap.backup` | Export source markers to JSON (`plugins/ControlMap/exports/`) |
| `/cm import <file> [--replace]` | `controlmap.backup` | Import POIs from JSON (merge or overwrite with `--replace`) |

Umbrella permission: `controlmap.admin` (includes all management subcommands, default `op`).

### Custom POIs (`/poi`, `/poicontrolmap`)

Available subcommands: `/poi` `/poi menu [id]` `/poi text` `/poi create <type> [icon:<id>] [name]` `/poi move <id> [x y z [world]]` `/poi movehere <id>` `/poi rename <id> [name]` `/poi desc <id> [text|clear]` `/poi locale <id> <locale> [name|clear]` `/poi icon <id> <icon>` `/poi delete <id>` `/poi list [type] [owner:<nick>] [page]` `/poi info <id>` `/poi types` `/poi tp <id>`

Key permissions: `controlmap.poi.admin`, `controlmap.poi.type.<type>` (`controlmap.poi.type.*`), `controlmap.poi.manage.others`, `controlmap.poi.bypass.limit`, `controlmap.poi.bypass.cooldown`, `controlmap.poi.bypass.cost`, `controlmap.poi.bypass.protection`, `controlmap.poi.tp`.

Map Banners permissions: `controlmap.banners.place` (`true`), `controlmap.banners.sign` (`true`), `controlmap.banners.bypass.limit` (`op`).

## 🧩 PlaceholderAPI Placeholders (Towny)

Available when `placeholderapi.enabled: true` in `modules/towny/config.yaml`:

`%controlmap_town%` · `%controlmap_nation%` · `%controlmap_mayor%` · `%controlmap_king%` · `%controlmap_resident_count%` · `%controlmap_claimed_plots%` · `%controlmap_enemies_count%` · `%controlmap_at_war%` · `%controlmap_town_level%` · `%controlmap_town_type%`

## 🤝 Plugin Integrations

| Plugin | What it provides |
|---|---|
| 🏰 **[Towny](https://github.com/TownyAdvanced/Towny)** (+ **SiegeWar**, **FlagWar**, **EventWar**) | Towns, nations, plots, war statuses, and `TownLevel` spawn icons |
| 🛡️ **[WorldGuard](https://enginehub.org/worldguard)** | Cuboid & polygonal regions, custom `controlmap-*` flags, flag-driven layers |
| 🧱 **[GriefPrevention](https://github.com/TechFortress/GriefPrevention)** | Player & admin claims with event-driven updates and minimum area filter |
| 🗺️ **[Lands](https://www.spigotmc.org/resources/lands.53313/)** | Merged chunk polygons, nation links, members, balance, and colors |
| 🏘️ **[HuskTowns](https://github.com/WiIIiam278/HuskTowns)** | Towns, chunk polygons, mayor, level, bio, and treasury |
| ⚔️ **[FactionsUUID](https://www.spigotmc.org/resources/factionsuuid.1035/)** / **SaberFactions** | Faction territories, leader, members, power, and colors |
| 📐 **[PlotSquared](https://intellectualsites.github.io/plotsquared-documentation/)** | Plots and merged mega-plots, owners, trusted players, and aliases |
| 🧭 **[EssentialsX](https://essentialsx.net/)** / **HuskHomes** / **CMI** | Public server warps with auto-refresh and hidden/cross-server filtering |
| 🛒 **[QuickShop-Hikari](https://github.com/QuickShop-Community/QuickShop-Hikari)** / **QuickShop** / **ChestShop** | Player shops: item, price, buy/sell type, stock, and owner |
| 🏝️ **[SuperiorSkyblock2](https://bg-software.com/superiorskyblock/)** / **BentoBox** | Island boundary polygons, center icon, members, level, and worth |
| 💰 **[Vault](https://github.com/MilkBowl/VaultAPI)** | Optional economy fees for creating and moving POI markers |
| 💬 **[FlectonePulse](https://github.com/Flectone/FlectonePulse)** | Chat formatting with `<fcolor:*>` tags and per-player localization |
| 🧩 **[PlaceholderAPI](https://github.com/PlaceholderAPI/PlaceholderAPI)** | `%controlmap_*%` placeholders for chat, TAB, and scoreboards |

## ⚙️ Extending via `ControlMapAPI`

Third-party plugins can register custom territory sources (`TerritorySourceModule`) or map render platforms (`MapPlatformModule`):

```java
ControlMapAPI.registry().ifPresent(registry ->
        registry.registerSource("my-source", MyTerritorySourceModule::new));
```

Publish `:core` locally for addon development:

```bash
./gradlew :core:publishToMavenLocal
```

## 🔄 Upgrading from TownyControlMap 0.2.0

Version `1.0.0+` introduces the modular **ControlMap** architecture:
1. Remove the old `BlueMap-TownyControlMap-*.jar` from `plugins/` and install `ControlMap-<version>.jar`.
2. On first startup, `LegacyConfigMigrator` **automatically migrates** core settings, Towny filters, `layers.yml`, `points.yml`, and `pois.yml` from `plugins/BlueMap-TownyControlMap/` into `plugins/ControlMap/` (leaving the old directory untouched).
3. Commands & permissions: `/tcm` → `/cm` (`/controlmap`), `townycontrolmap.*` → `controlmap.*`.
4. Placeholders: `%townycontrolmap_*%` → `%controlmap_*%`.

## 🛠️ Building from Source

Requires **JDK 21** (target bytecode: Java 21):

```bash
# Run all tests across all modules
./gradlew test

# Build the fat JAR (plugin/build/libs/ControlMap-<version>.jar)
./gradlew shadowJar
```

## 🙏 Credits

ControlMap is built on these open-source projects:

- 📐 **[LocationTech JTS](https://github.com/locationtech/jts)** – polygon hole-splitting geometry engine (relocated inside the JAR, see `META-INF/LICENSE-jts.txt`)
- 🗺️ **[BlueMap](https://github.com/BlueMap-Minecraft/BlueMap)**, **[squaremap](https://github.com/jpenilla/squaremap)**, **[Pl3xMap](https://modrinth.com/plugin/pl3xmap)**, **[Dynmap](https://github.com/webbukkit/dynmap)** – web-map APIs
- 💬 **[FlectonePulse](https://github.com/Flectone/FlectonePulse)** – formatting integration, icon aesthetic, and documentation inspiration
- 🎨 **[Adventure](https://github.com/KyoriPowered/adventure)** – modern MiniMessage & text component formatting
- ☕ **[PaperMC](https://papermc.io/)** – modern Bukkit / Paper / Folia server API

And thank you to the community! Every GitHub star, issue, and PR helps make ControlMap better ⭐

Licensed under the [MIT License](LICENSE).
