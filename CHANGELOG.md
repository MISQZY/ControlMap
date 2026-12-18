# Changelog

All notable changes to this project will be documented in this file.

## [1.0.0] - 2026-12-15

### Added
- Modular 13-subproject architecture (`:core`, `:source-towny`, `:source-poi`, `:source-worldguard`, `:source-warps`, `:source-shops`, `:source-banners`, `:source-skyblock`, `:map-bluemap`, `:map-squaremap`, `:map-pl3xmap`, `:map-dynmap`, `:plugin`) with `ServiceLoader` discovery and public `ControlMapAPI`.
- Multi-map support: **BlueMap**, **squaremap**, **Pl3xMap v3**, and **Dynmap** running simultaneously from a single unified `RenderFrame`.
- Built-in **POI** source module (`/poi` native Minecraft 1.21.6+ Dialog UI on Paper/Folia/Spigot with MiniMessage styling, item headers, multiline descriptions, player-locale detection, proxy-safe `command` mode, and automatic text-command fallback; custom types, per-action permissions, limits, cooldowns, `/poi desc`, paginated/filtered `/poi list`, optional Vault `cost-create`/`cost-move`, multi-locale labels, multiple icons, atomic `pois.yaml` persistence).
- **WorldGuard** source module (cuboid & polygonal regions, wildcard include/exclude filters, inherited parent flag matching, custom flags `controlmap-hidden`/`controlmap-color`/`controlmap-label`, hidden technical flags, localized flags/values/types, optional unlisted `center-icon` markers, 3D extrusion, live refresh on `/rg` mutations and world load/unload).
- **Warps** (`:source-warps`: EssentialsX, HuskHomes, CMI), **Player Shops** (`:source-shops`: QuickShop-Hikari, ChestShop), **Map Banners & Signs** (`:source-banners`: standalone named banners, map right-click, and `[map]` signs), and **SkyBlock** (`:source-skyblock`: SuperiorSkyblock2, BentoBox) source modules.
- **BlueMap** toolbar module-visibility dropdown (per-module switches + hide/show all), aligned search button with live marker filtering and smooth camera fly-to.
- **Towny** per-size (`TownLevel`) spawn icons (`town-levels`), `%controlmap_town_level%` and `%controlmap_town_type%` PlaceholderAPI placeholders.
- New `/cm modules`, `/cm debug <target>` across all active sources, `controlmap.admin` umbrella permission, and Maven publication config for `:core`.

### Changed
- **Breaking**: renamed plugin from `TownyControlMap` to `ControlMap` (`plugins/ControlMap/`), commands `/tcm` → `/cm`, permissions `townycontrolmap.*` → `controlmap.*`, and PlaceholderAPI prefix `%townycontrolmap_*%` → `%controlmap_*%`.
- Hardened Paper/Folia scheduler cancellation, reload rollback, BlueMap web-control idempotency/re-localization, HTML tooltip escaping on Leaflet maps, icon anchors on squaremap/Pl3xMap, and polygon hole splitting on Dynmap.

## [0.2.0] - Previous Release
- Initial standalone `BlueMap-TownyControlMap` release with incremental Towny capture, BlueMap 2D/3D layers, SiegeWar/FlagWar/EventWar bridges, PlaceholderAPI, FlectonePulse integration, and BlueMap web controls.
