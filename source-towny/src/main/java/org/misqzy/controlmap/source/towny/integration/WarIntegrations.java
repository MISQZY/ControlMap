package org.misqzy.controlmap.source.towny.integration;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.object.Town;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.bukkit.plugin.PluginManager;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.WorldRef;

@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class WarIntegrations {
    private static final WarIntegrations DISABLED = new WarIntegrations(null, null, false, null);
    private final @Nullable SiegeWarBridge siegeReader;
    private final @Nullable FlagWarBridge flagWarReader;
    private final boolean townyWarActive;
    private final @Nullable Logger logger;

    public static WarIntegrations disabled() {
        return DISABLED;
    }

    public static WarIntegrations create(PluginManager plugins, boolean siegeWarEnabled, boolean townyWarEnabled,
                                         Logger logger) {
        SiegeWarBridge siege = siegeWarEnabled && plugins.isPluginEnabled("SiegeWar") ? SiegeWarBridge.open(logger) : null;
        FlagWarBridge flagWar = townyWarEnabled && plugins.isPluginEnabled("FlagWar") ? FlagWarBridge.open(logger) : null;
        boolean eventWar = townyWarEnabled && plugins.isPluginEnabled("EventWar");
        if (siege == null && flagWar == null && !eventWar) {
            return DISABLED;
        }
        return new WarIntegrations(siege, flagWar, eventWar, logger);
    }

    public boolean isEnabled() {
        return siegeReader != null || flagWarReader != null || townyWarActive;
    }

    public Set<UUID> activeEventWarTownIds() {
        if (!townyWarActive) {
            return Set.of();
        }
        try {
            Set<UUID> ids = new HashSet<>();
            for (Town town : TownyAPI.getInstance().getTowns()) {
                if (town.hasActiveWar()) {
                    ids.add(town.getUUID());
                }
            }
            return ids;
        } catch (RuntimeException | LinkageError exception) {
            return Set.of();
        }
    }

    public boolean hasActiveFlags() {
        if (flagWarReader == null) {
            return false;
        }
        try {
            return flagWarReader.hasAnyFlags();
        } catch (ReflectiveOperationException | RuntimeException exception) {
            logWarning("Could not read FlagWar active cells", exception);
            return false;
        }
    }

    public Map<UUID, SiegeInfo> activeSiegesByTown() {
        if (siegeReader == null) {
            return Map.of();
        }
        try {
            return siegeReader.readActiveSieges();
        } catch (ReflectiveOperationException | RuntimeException exception) {
            logWarning("Could not read active SiegeWar sieges", exception);
            return Map.of();
        }
    }

    public TownWarState readTownWar(Town town, Map<UUID, SiegeInfo> activeSieges) {
        SiegeInfo siege = activeSieges.get(town.getUUID());
        int flagCount = 0;
        if (flagWarReader != null) {
            try {
                flagCount = flagWarReader.activeFlags(town);
            } catch (ReflectiveOperationException | RuntimeException exception) {
                logWarning("Could not read FlagWar state for town " + town.getName(), exception);
            }
        }
        boolean activeWar = siege == null && flagCount == 0 && townyWarActive && town.hasActiveWar();
        if (siege == null && flagCount == 0 && !activeWar) {
            return TownWarState.NONE;
        }
        String summary = formatSummary(siege, flagCount);
        return new TownWarState(true, summary, siege != null ? siege.flag() : null);
    }

    private void logWarning(String message, Throwable exception) {
        if (logger != null) {
            logger.log(Level.WARNING, message, exception);
        }
    }

    static String formatSummary(@Nullable SiegeInfo siege, int flagCount) {
        if (siege == null) {
            return flagCount > 0 ? "FlagWar (" + flagCount + ")" : "War";
        }
        var details = new StringBuilder();
        details.append("Siege: ").append(siege.attacker()).append(" vs ").append(siege.defender())
                .append(" (").append(siege.attackerPoints()).append(':').append(siege.defenderPoints()).append(')');
        if (!siege.status().isEmpty()) {
            details.append(" · ").append(siege.status());
        }
        if (siege.sessionsTotal() > 0) {
            details.append(" · ").append(siege.sessionsCompleted()).append('/').append(siege.sessionsTotal());
        }
        if (!siege.timeRemaining().isEmpty()) {
            details.append(" · ").append(siege.timeRemaining());
        }
        if (flagCount > 0) {
            details.append(" · FlagWar (").append(flagCount).append(')');
        }
        return details.toString();
    }

    public record SiegeFlag(WorldRef world, double x, double y, double z) {}

    public record SiegeInfo(String attacker, String defender, int attackerPoints, int defenderPoints,
                            String status, int sessionsCompleted, int sessionsTotal, String timeRemaining,
                            @Nullable SiegeFlag flag) {}

    public record TownWarState(boolean underAttack, String warStatus, @Nullable SiegeFlag flag) {
        public static final TownWarState NONE = new TownWarState(false, "", null);
    }
}
