package org.misqzy.controlmap.source.towny.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import lombok.Builder;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Cell;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.geometry.PlotGeometry;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.source.towny.model.TownyLayer.Group;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Plot;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Spawn;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Town;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.TownDetails;

public final class TownyProjection {
    private final Set<TownyLayer> layers;
    private final Map<TownyLayer, Set<String>> plotTypes;
    private final NationProjection nationProjection = new NationProjection();
    private Map<UUID, ProjectedTown> previous = Map.of();
    private Map<WorldRef, List<Area>> previousWorlds = Map.of();

    public TownyProjection(Set<TownyLayer> layers, Map<TownyLayer, Set<String>> plotTypes) {
        this.layers = Set.copyOf(layers);
        this.plotTypes = Map.copyOf(plotTypes);
    }

    public Map<WorldRef, List<Area>> project(TownySnapshot snapshot) {
        Map<UUID, ProjectedTown> projected = new HashMap<>();
        Set<UUID> changedNations = new HashSet<>();
        Set<WorldRef> touchedWorlds = new HashSet<>();
        boolean changed = snapshot.towns().size() != previous.size();
        for (var entry : snapshot.towns().entrySet()) {
            Town town = entry.getValue();
            ProjectedTown cached = previous.get(entry.getKey());
            if (cached == null || cached.cellSize() != snapshot.cellSize() || !cached.town().equals(town)) {
                if (cached != null) {
                    nationProjection.untrackTown(changedNations, cached.town());
                    cached.areas().forEach(area -> touchedWorlds.add(area.world()));
                }
                nationProjection.trackTown(changedNations, town);
                cached = projectTown(town, snapshot.cellSize(), cached);
                cached.areas().forEach(area -> touchedWorlds.add(area.world()));
                changed = true;
            }
            projected.put(entry.getKey(), cached);
        }
        if (!changed) {
            return previousWorlds;
        }

        Map<WorldRef, List<Area>> worlds = new HashMap<>();
        for (ProjectedTown cached : projected.values()) {
            for (Area area : cached.areas()) {
                worlds.computeIfAbsent(area.world(), ignored -> new ArrayList<>()).add(area);
            }
        }
        previous.forEach((id, town) -> {
            if (!projected.containsKey(id)) {
                nationProjection.untrackTown(changedNations, town.town());
                town.areas().forEach(area -> touchedWorlds.add(area.world()));
            }
        });
        previous = Map.copyOf(projected);
        if (layers.contains(TownyLayer.NATIONS)) {
            nationProjection.project(snapshot, worlds, changedNations, touchedWorlds);
        }
        worlds.replaceAll((world, areas) -> {
            if (!touchedWorlds.contains(world)) {
                List<Area> reused = previousWorlds.get(world);
                if (reused != null) {
                    return reused;
                }
            }
            return List.copyOf(areas);
        });
        previousWorlds = Map.copyOf(worlds);
        return previousWorlds;
    }

    private ProjectedTown projectTown(Town town, int cellSize, @Nullable ProjectedTown previousTown) {
        Map<Set<Cell>, List<Footprint>> previousGeometries =
                previousTown != null && previousTown.cellSize() == cellSize ? previousTown.geometries() : Map.of();
        Map<AreaKey, Set<Cell>> groups = new HashMap<>();
        boolean atWar = (town.nation() != null && !town.nation().enemies().isEmpty()) || town.underAttack();
        boolean neutral = town.neutral() || (town.nation() != null && town.nation().neutral());
        for (Plot plot : town.plots()) {
            for (TownyLayer layer : layers) {
                if (layer.kind() == TownyLayer.Kind.AT_WAR && !atWar) {
                    continue;
                }
                if (layer.kind() == TownyLayer.Kind.RUINED && !town.ruined()) {
                    continue;
                }
                if (layer.kind() == TownyLayer.Kind.NEUTRAL && !neutral) {
                    continue;
                }
                Group group = layer.group(plot, plotTypes.getOrDefault(layer, Set.of()));
                if (group != null) {
                    var key = new AreaKey(plot.world(), layer, group);
                    groups.computeIfAbsent(key, ignored -> new HashSet<>()).add(plot.cell());
                }
            }
        }

        Map<Set<Cell>, List<Footprint>> geometries = new HashMap<>();
        var spawnsByWorld = town.spawns().stream().collect(Collectors.groupingBy(Spawn::world));
        List<Area> areas = new ArrayList<>();
        List<String> enemies = town.nation() == null ? List.of() : town.nation().enemies();
        groups.forEach((key, cells) -> {
            Group group = key.group();
            var footprints = geometries.computeIfAbsent(cells, sameCells -> {
                List<Footprint> cached = previousGeometries.get(sameCells);
                return cached != null ? cached : PlotGeometry.merge(sameCells, cellSize);
            });
            String id = group.id().isEmpty() ? town.id().toString() : town.id() + "." + group.id();
            String nation = town.nation() == null ? "" : town.nation().name();
            String king = town.nation() == null ? "" : town.nation().king();
            areas.add(new Area(key.world(), key.layer(), id, town.name(), nation, town.mayor(), king,
                    cells.size(), town.residentCount(), town.residents(), group.owner(), group.type(), group.price(),
                    neutral, town.ruined(), town.warStatus(), town.townLevel(), town.townType(), enemies, footprints,
                    spawnsByWorld.getOrDefault(key.world(), List.of()), town.mapColor(), town.nationMapColor(),
                    null, town.details()));
        });
        return new ProjectedTown(cellSize, town, List.copyOf(areas), Map.copyOf(geometries));
    }

    @Builder(toBuilder = true)
    public record Area(WorldRef world, TownyLayer layer, String id, String town, String nation, @Nullable String mayor,
                       @Nullable String king, int plotCount, int residentCount, List<String> residents,
                       @Nullable String owner, String type, double price, boolean neutral, boolean ruined,
                       @Nullable String warStatus, int townLevel, @Nullable String townType, List<String> enemies,
                       List<Footprint> footprints, List<Spawn> spawns, @Nullable Integer townColor,
                       @Nullable Integer nationColor, @Nullable Spawn nationSpawn, @Nullable TownDetails details) {
        public Area {
            mayor = mayor == null ? "" : mayor;
            king = king == null ? "" : king;
            owner = owner == null ? "" : owner;
            warStatus = warStatus == null ? "" : warStatus;
            townType = townType == null ? "" : townType;
            residents = residents == null ? List.of() : List.copyOf(residents);
            residentCount = Math.max(residentCount, residents.size());
            enemies = enemies == null ? List.of() : List.copyOf(enemies);
            footprints = footprints == null ? List.of() : List.copyOf(footprints);
            spawns = spawns == null ? List.of() : List.copyOf(spawns);
            details = details == null ? TownDetails.EMPTY : details;
        }
    }

    private record AreaKey(WorldRef world, TownyLayer layer, Group group) {}

    private record ProjectedTown(int cellSize, Town town, List<Area> areas, Map<Set<Cell>, List<Footprint>> geometries) {}
}
