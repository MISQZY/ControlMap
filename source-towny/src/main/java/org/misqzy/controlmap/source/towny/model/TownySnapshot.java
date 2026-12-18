package org.misqzy.controlmap.source.towny.model;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import lombok.Builder;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Cell;
import org.misqzy.controlmap.core.model.WorldRef;

public record TownySnapshot(int cellSize, Map<UUID, Town> towns) {
    public TownySnapshot {
        if (cellSize <= 0) {
            throw new IllegalArgumentException("Towny cell size must be positive");
        }
        towns = Map.copyOf(towns);
    }

    @Builder(toBuilder = true)
    public record Town(UUID id, String name, @Nullable String mayor, int residentCount, List<String> residents,
                       Set<Plot> plots, List<Spawn> spawns, @Nullable Integer mapColor, @Nullable Nation nation,
                       @Nullable Integer nationMapColor, boolean neutral, boolean ruined, boolean underAttack,
                       @Nullable String warStatus, int townLevel, @Nullable String townType,
                       @Nullable TownDetails details) {
        public Town {
            mayor = mayor == null ? "" : mayor;
            warStatus = warStatus == null ? "" : warStatus;
            townType = townType == null ? "" : townType;
            residents = residents == null ? List.of() : List.copyOf(residents);
            residentCount = Math.max(residentCount, residents.size());
            plots = plots == null ? Set.of() : Set.copyOf(plots);
            spawns = spawns == null ? List.of() : List.copyOf(spawns);
            details = details == null ? TownDetails.EMPTY : details;
        }
    }

    public record Nation(UUID id, String name, @Nullable String king, @Nullable Integer mapColor, @Nullable Spawn spawn,
                         boolean neutral, List<String> enemies) {
        public Nation {
            king = king == null ? "" : king;
            enemies = enemies == null ? List.of() : List.copyOf(enemies);
        }

        public Nation(UUID id, String name, String king, @Nullable Integer mapColor, @Nullable Spawn spawn) {
            this(id, name, king, mapColor, spawn, false, List.of());
        }

        public Nation(UUID id, String name, @Nullable Integer mapColor, @Nullable Spawn spawn) {
            this(id, name, "", mapColor, spawn, false, List.of());
        }
    }

    public enum SpawnType {
        TOWN("town-spawn"),
        OUTPOST("outpost-spawn"),
        NATION("nation-spawn"),
        CAPITAL("capital-spawn"),
        RUINED("ruined-spawn"),
        WAR("war-spawn"),
        SIEGE_FLAG("siege-flag");

        private final String key;

        SpawnType(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    public record Spawn(WorldRef world, double x, double y, double z, SpawnType type) {
        public Spawn(WorldRef world, double x, double y, double z) {
            this(world, x, y, z, SpawnType.TOWN);
        }
    }

    public record Plot(WorldRef world, Cell cell, String type, @Nullable Owner owner, double price) {
        public Plot(WorldRef world, Cell cell, String type, @Nullable Owner owner) {
            this(world, cell, type, owner, -1.0);
        }

        public boolean forSale() {
            return price >= 0.0;
        }
    }

    public record TownDetails(String bank, String tax, String founded, String board,
                              List<String> assistants, List<String> trusted,
                              boolean capital, boolean pvp, boolean mobs,
                              boolean explosion, boolean fire, boolean isPublic, boolean upkeep) {
        public static final TownDetails EMPTY = new TownDetails("", "", "", "", List.of(), List.of(),
                false, false, false, false, false, false, false);

        public TownDetails {
            bank = bank == null ? "" : bank;
            tax = tax == null ? "" : tax;
            founded = founded == null ? "" : founded;
            board = board == null ? "" : board;
            assistants = List.copyOf(assistants);
            trusted = List.copyOf(trusted);
        }
    }

    public record Owner(UUID id, String name) {}
}
