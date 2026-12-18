package org.misqzy.controlmap.source.towny.capture;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

import com.palmergames.bukkit.towny.Towny;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.source.towny.capture.TownyCaptureSession.CaptureOptions;
import org.misqzy.controlmap.source.towny.capture.TownyCaptureSession.Captured;
import org.misqzy.controlmap.source.towny.capture.TownyCaptureSession.TownData;
import org.misqzy.controlmap.source.towny.integration.TownPlaceholderData;
import org.misqzy.controlmap.source.towny.integration.WarIntegrations;
import org.misqzy.controlmap.source.towny.model.TownySnapshot;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Nation;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Town;

public final class TownyTerritorySource {
    private final @Nullable TownPlaceholderData placeholders;
    private final UnaryOperator<String> townNameFormatter;
    private final UnaryOperator<String> nationNameFormatter;
    private final CaptureOptions captureOptions;
    private final Map<UUID, PreparedTown> preparedTowns = new HashMap<>();
    private final Map<UUID, Set<UUID>> nationTownIds = new HashMap<>();
    private final Map<UUID, Nation> preparedNations = new HashMap<>();
    private final Set<UUID> underAttackTowns = new HashSet<>();
    private volatile Map<UUID, Set<UUID>> nationTownIdsSnapshot = Map.of();
    private volatile Set<UUID> underAttackSnapshot = Set.of();
    private volatile boolean territoriesStale;
    private @Nullable Map<UUID, WarIntegrations.SiegeInfo> polledSieges;
    private long totalClaimedPlots;

    public TownyTerritorySource(@Nullable TownPlaceholderData placeholders, UnaryOperator<String> townNameFormatter,
                                Set<String> ignoredWorlds, Set<String> ignoredTowns, WarIntegrations warIntegrations,
                                boolean includeResidentNames, int minTownBlocks, int minResidents) {
        this(placeholders, townNameFormatter, townNameFormatter, ignoredWorlds, ignoredTowns, warIntegrations,
                includeResidentNames, minTownBlocks, minResidents);
    }

    public TownyTerritorySource(@Nullable TownPlaceholderData placeholders,
                                UnaryOperator<String> townNameFormatter,
                                UnaryOperator<String> nationNameFormatter,
                                Set<String> ignoredWorlds, Set<String> ignoredTowns, WarIntegrations warIntegrations,
                                boolean includeResidentNames, int minTownBlocks, int minResidents) {
        this.placeholders = placeholders;
        this.townNameFormatter = townNameFormatter;
        this.nationNameFormatter = nationNameFormatter;
        this.captureOptions = new CaptureOptions(Set.copyOf(ignoredWorlds), Set.copyOf(ignoredTowns),
                warIntegrations, includeResidentNames, placeholders != null, minTownBlocks, minResidents);
    }

    public boolean hasPlaceholders() {
        return placeholders != null;
    }

    public boolean consumeTerritoriesStale() {
        if (!territoriesStale) {
            return false;
        }
        territoriesStale = false;
        return true;
    }

    public Set<UUID> activeWarTownIds() {
        Map<UUID, WarIntegrations.SiegeInfo> activeSieges = captureOptions.warIntegrations().activeSiegesByTown();
        this.polledSieges = activeSieges;
        var sieges = activeSieges.keySet();
        var eventWar = captureOptions.warIntegrations().activeEventWarTownIds();
        Set<UUID> underAttack = underAttackSnapshot;
        if (underAttack.isEmpty() && sieges.isEmpty() && eventWar.isEmpty()) {
            return Set.of();
        }
        var ids = new HashSet<>(underAttack);
        ids.addAll(sieges);
        ids.addAll(eventWar);
        return ids;
    }

    public boolean hasActiveFlagWar() {
        return captureOptions.warIntegrations().hasActiveFlags();
    }

    public @Nullable TownyCaptureSession begin(boolean includeTerritories, TownyChanges.Batch changes) {
        Map<UUID, WarIntegrations.SiegeInfo> cachedSieges = polledSieges;
        polledSieges = null;
        return Towny.getPlugin().isError() ? null : new TownyCaptureSession(
                includeTerritories, changes, nationTownIdsSnapshot, captureOptions, cachedSieges);
    }

    private record PreparedTown(@Nullable Town territory, @Nullable UUID nationId,
                                List<UUID> residentIds, TownPlaceholderData.Values values) {}

    public record Prepared(@Nullable TownySnapshot snapshot, int townCount, long claimedPlots) {}

    public Prepared prepare(Captured captured) {
        if (!captured.includeTerritories) {
            territoriesStale = true;
        }
        Map<UUID, TownPlaceholderData.Values> fullResidents =
                placeholders != null && captured.full ? new HashMap<>() : null;
        Map<UUID, PreparedTown> preservedRemoved = new HashMap<>();
        if (captured.full) {
            if (captured.includeTerritories) {
                preparedTowns.clear();
                preparedNations.clear();
            } else {
                preservedRemoved.putAll(preparedTowns);
                preparedTowns.clear();
            }
            nationTownIds.clear();
            underAttackTowns.clear();
            totalClaimedPlots = 0;
        } else {
            for (UUID changedId : captured.changedTowns) {
                underAttackTowns.remove(changedId);
                PreparedTown removed = preparedTowns.remove(changedId);
                if (removed != null) {
                    preservedRemoved.put(changedId, removed);
                    if (removed.nationId() != null) {
                        Set<UUID> members = nationTownIds.get(removed.nationId());
                        if (members != null) {
                            members.remove(changedId);
                            if (members.isEmpty()) {
                                nationTownIds.remove(removed.nationId());
                            }
                        }
                    }
                    totalClaimedPlots -= removed.values().claimedPlots();
                }
            }
        }
        for (TownData town : captured.towns) {
            PreparedTown previousTown = preservedRemoved.get(town.id());
            Town territory = null;
            if (!captured.includeTerritories) {
                territory = previousTown != null ? previousTown.territory() : null;
            } else {
                boolean eligible = !town.plots().isEmpty()
                        && (captureOptions.minTownBlocks() <= 0 || town.plots().size() >= captureOptions.minTownBlocks());
                if (eligible) {
                    var names = town.residentNames().stream().sorted().toList();
                    Nation nation = town.nation();
                    if (nation != null) {
                        nation = preparedNations.compute(nation.id(), (id, existing) -> {
                            List<String> sortedEnemies = town.nation().enemies().stream()
                                    .sorted()
                                    .toList();
                            return new Nation(id, town.nation().name(), town.nation().king(),
                                    town.nation().mapColor(), town.nation().spawn(), town.nation().neutral(), sortedEnemies);
                        });
                        nationTownIds.computeIfAbsent(nation.id(), ignored -> new HashSet<>()).add(town.id());
                    }
                    territory = new Town(town.id(), town.name(), town.mayor(), town.residentCount(),
                            names, Set.copyOf(town.plots()), town.spawns(), town.color(), nation, town.nationColor(),
                            town.neutral(), town.ruined(), town.underAttack(), town.warStatus(),
                            town.townLevel(), town.townType(), town.details());
                }
            }
            if (town.underAttack()) {
                underAttackTowns.add(town.id());
            }
            Nation effectiveNation = territory != null ? territory.nation() : town.nation();
            UUID nationId = effectiveNation != null ? effectiveNation.id() : null;
            if (nationId != null) {
                nationTownIds.computeIfAbsent(nationId, ignored -> new HashSet<>()).add(town.id());
            }
            String king = effectiveNation != null ? effectiveNation.king() : "";
            int enemiesCount = effectiveNation != null ? effectiveNation.enemies().size() : 0;
            String formattedNationName = town.nationName().isEmpty() ? "" : nationNameFormatter.apply(town.nationName());
            var values = new TownPlaceholderData.Values(townNameFormatter.apply(town.name()), formattedNationName,
                    town.mayor(), king, town.residentCount(), town.claimedPlots(), enemiesCount,
                    town.townLevel(), town.townType(), town.underAttack());
            preparedTowns.put(town.id(), new PreparedTown(territory, nationId, town.residentIds(), values));
            totalClaimedPlots += town.claimedPlots();
            if (placeholders != null) {
                if (fullResidents != null) {
                    town.residentIds().forEach(id -> fullResidents.put(id, values));
                } else {
                    town.residentIds().forEach(id -> placeholders.put(id, values));
                }
            }
        }
        if (placeholders != null && fullResidents == null) {
            for (var entry : preservedRemoved.entrySet()) {
                PreparedTown removed = entry.getValue();
                PreparedTown current = preparedTowns.get(entry.getKey());
                Set<UUID> currentResidents = current == null ? Set.of() : Set.copyOf(current.residentIds());
                for (UUID oldResident : removed.residentIds()) {
                    if (!currentResidents.contains(oldResident)) {
                        placeholders.remove(oldResident, removed.values());
                    }
                }
            }
        }

        TownySnapshot snapshot = null;
        if (captured.includeTerritories) {
            var towns = new HashMap<UUID, Town>();
            var activeNations = new HashSet<UUID>();
            for (var entry : preparedTowns.entrySet()) {
                PreparedTown town = entry.getValue();
                if (town.territory() != null) {
                    if (town.territory().nation() != null) {
                        activeNations.add(town.territory().nation().id());
                    }
                    Town territory = normalizeNation(town.territory());
                    if (territory != town.territory()) {
                        entry.setValue(new PreparedTown(territory, town.nationId(), town.residentIds(), town.values()));
                    }
                    towns.put(territory.id(), territory);
                }
            }
            preparedNations.keySet().retainAll(activeNations);
            snapshot = new TownySnapshot(captured.cellSize, towns);
        }
        if (fullResidents != null) {
            placeholders.replaceAll(fullResidents);
        }
        Map<UUID, Set<UUID>> nationCopy = new HashMap<>(nationTownIds.size());
        nationTownIds.forEach((nationId, members) -> nationCopy.put(nationId, Set.copyOf(members)));
        nationTownIdsSnapshot = Map.copyOf(nationCopy);
        underAttackSnapshot = Set.copyOf(underAttackTowns);
        return new Prepared(snapshot, preparedTowns.size(), totalClaimedPlots);
    }

    private Town normalizeNation(Town town) {
        Nation previous = town.nation();
        if (previous == null) {
            return town;
        }
        Nation current = preparedNations.get(previous.id());
        if (current == null || current.equals(previous)) {
            return town;
        }
        Integer effectiveColor = Objects.equals(town.nationMapColor(), previous.mapColor())
                ? current.mapColor() : town.nationMapColor();
        return town.toBuilder().nation(current).nationMapColor(effectiveColor).build();
    }
}
