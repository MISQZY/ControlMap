package org.misqzy.controlmap.source.towny;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.object.Town;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.module.CaptureSession;
import org.misqzy.controlmap.core.module.CapturedData;
import org.misqzy.controlmap.core.module.DebugInfo;
import org.misqzy.controlmap.core.module.SourceContext;
import org.misqzy.controlmap.core.module.SourceRenderResult;
import org.misqzy.controlmap.source.towny.capture.TownSnapshotFactory;
import org.misqzy.controlmap.source.towny.capture.TownyCaptureSession;
import org.misqzy.controlmap.source.towny.capture.TownyChanges;
import org.misqzy.controlmap.source.towny.capture.TownyTerritorySource;
import org.misqzy.controlmap.source.towny.config.TownySettings;
import org.misqzy.controlmap.source.towny.integration.TownPlaceholderData;
import org.misqzy.controlmap.source.towny.integration.TownyPlaceholderExpansion;
import org.misqzy.controlmap.source.towny.integration.WarIntegrations;
import org.misqzy.controlmap.source.towny.render.TownyFrameRenderer;

final class TownySourceBackend {
    private final TownyChanges changes = new TownyChanges();
    private volatile @Nullable TownySettings settings;
    private volatile @Nullable TownyTerritorySource territorySource;
    private volatile @Nullable TownyFrameRenderer renderer;
    private volatile @Nullable Runnable stopPlaceholders;
    private volatile Set<String> ignoredWorlds = Set.of();
    private volatile boolean active;

    void enable(SourceContext context) throws Exception {
        var env = context.environment();
        var plugin = (JavaPlugin) env.pluginHandle();
        this.ignoredWorlds = context.ignoredWorlds();

        TownySettings loaded = TownySettings.load(
                context.moduleDirectory(),
                context.localization(),
                context.environment().backupManager(),
                context.environment().logger());
        TownPlaceholderData placeholders = null;
        if (loaded.placeholderApiEnabled() && env.isPluginEnabled("PlaceholderAPI")) {
            var data = new TownPlaceholderData();
            stopPlaceholders = TownyPlaceholderExpansion.start(plugin, data);
            if (stopPlaceholders != null) {
                placeholders = data;
            }
        }

        var warIntegrations = WarIntegrations.create(plugin.getServer().getPluginManager(),
                loaded.siegeWarEnabled(), loaded.townyWarEnabled(), env.logger());
        TownySettings activeSettings = loaded;

        this.settings = activeSettings;
        this.territorySource = new TownyTerritorySource(
                placeholders,
                activeSettings::formatTownName,
                activeSettings::formatNationName,
                context.ignoredWorlds(),
                activeSettings.ignoredTowns(),
                warIntegrations,
                activeSettings.residentListLimit() > 0,
                activeSettings.minTownBlocks(),
                activeSettings.minResidents()
        );
        boolean trackBankTransactions = activeSettings.layers().values().stream()
                .anyMatch(style -> style.popup().contains("{bank}") || style.label().contains("{bank}")
                        || style.popupTranslations().values().stream().anyMatch(v -> v.contains("{bank}"))
                        || style.labelTranslations().values().stream().anyMatch(v -> v.contains("{bank}")));
        this.renderer = new TownyFrameRenderer(activeSettings);
        changes.register(plugin, trackBankTransactions);
        changes.requestFull();
        active = true;
    }

    void disable() {
        active = false;
        changes.unregister();
        Runnable stop = stopPlaceholders;
        stopPlaceholders = null;
        if (stop != null) {
            try {
                stop.run();
            } catch (RuntimeException | LinkageError ignored) {
                // PlaceholderAPI may already have been disabled during server shutdown.
            }
        }
        territorySource = null;
        renderer = null;
        settings = null;
    }

    boolean isActive() {
        return active;
    }

    boolean hasRenderableLayers() {
        TownyFrameRenderer currentRenderer = renderer;
        return currentRenderer != null && !currentRenderer.declaredLayers().isEmpty();
    }

    boolean hasBackgroundFeatures() {
        TownyTerritorySource source = territorySource;
        return source != null && source.hasPlaceholders();
    }

    List<LayerDescriptor> declaredLayers() {
        TownyFrameRenderer currentRenderer = renderer;
        return currentRenderer == null ? List.of() : currentRenderer.declaredLayers();
    }

    Map<String, IconSpec> declaredIcons() {
        TownyFrameRenderer currentRenderer = renderer;
        return currentRenderer == null ? Map.of() : currentRenderer.declaredIcons();
    }

    boolean toolbarButtonRequested() {
        TownySettings current = settings;
        return current != null && current.townsToolbarButton();
    }

    void requestFullRescan() {
        changes.requestFull();
    }

    boolean requiresFullRescan() {
        TownyTerritorySource source = territorySource;
        return source != null && source.hasActiveFlagWar();
    }

    void beforeCapturePoll() {
        TownyTerritorySource source = territorySource;
        if (source != null) {
            source.activeWarTownIds().forEach(changes::markTown);
        }
    }

    @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        TownyTerritorySource source = territorySource;
        if (source == null) {
            return null;
        }
        if (!includeMapData && !source.hasPlaceholders()) {
            return null;
        }
        boolean full = fullDue || requiresFullRescan() || (includeMapData && source.consumeTerritoriesStale());
        var batch = changes.drain(full);
        if (batch.empty()) {
            return null;
        }
        var session = source.begin(includeMapData, batch);
        if (session == null) {
            changes.requestFull();
        }
        return session;
    }

    SourceRenderResult processCapture(CapturedData captured) {
        TownyTerritorySource source = territorySource;
        TownyFrameRenderer currentRenderer = renderer;
        if (source == null || currentRenderer == null) {
            return new SourceRenderResult(Map.of(), 0, 0);
        }
        var townyCaptured = (TownyCaptureSession.Captured) captured;
        var prepared = source.prepare(townyCaptured);
        if (prepared.snapshot() == null) {
            return new SourceRenderResult(Map.of(), prepared.townCount(), prepared.claimedPlots());
        }
        var worlds = currentRenderer.render(prepared.snapshot());
        return new SourceRenderResult(worlds, prepared.townCount(), prepared.claimedPlots());
    }

    List<String> debugCompletions() {
        if (!active) {
            return List.of();
        }
        return TownyAPI.getInstance().getTowns().stream().map(Town::getName).sorted().toList();
    }

    Optional<DebugInfo> inspectDebug(String query) {
        TownySettings currentSettings = settings;
        Set<String> currentIgnoredWorlds = ignoredWorlds;
        if (!active || currentSettings == null) {
            return Optional.empty();
        }
        var api = TownyAPI.getInstance();
        var town = api.getTown(query);
        if (town == null && query.contains(" ")) {
            town = api.getTown(query.replace(' ', '_'));
        }
        if (town == null) {
            return Optional.empty();
        }
        String world = town.getWorld() != null ? town.getWorld().getName() : "-";
        var nation = town.getNationOrNull();
        boolean ignored = currentSettings.ignoredTowns().contains(town.getName().toLowerCase(Locale.ROOT))
                || (!world.equals("-") && currentIgnoredWorlds.contains(world.toLowerCase(Locale.ROOT)));
        int plotCount = town.getNumTownBlocks();
        int residentCount = town.getNumResidents();
        boolean belowMinBlocks = currentSettings.minTownBlocks() > 0 && plotCount < currentSettings.minTownBlocks();
        boolean belowMinResidents = currentSettings.minResidents() > 0 && residentCount < currentSettings.minResidents();
        int level = TownSnapshotFactory.townLevelNumber(town);
        String townType = TownSnapshotFactory.townType(town);
        var details = new LinkedHashMap<String, String>();
        details.put("world", world);
        details.put("nation", nation != null ? nation.getName() : "-");
        details.put("type", townType.isEmpty() ? "-" : townType + " (L" + level + ")");
        details.put("plots", Integer.toString(plotCount));
        details.put("residents", Integer.toString(residentCount));
        details.put("ignored", Boolean.toString(ignored));
        if (belowMinBlocks) {
            details.put("filtered-min-blocks", plotCount + " < " + currentSettings.minTownBlocks());
        }
        if (belowMinResidents) {
            details.put("filtered-min-residents", residentCount + " < " + currentSettings.minResidents());
        }
        details.put("ruined", Boolean.toString(town.isRuined()));
        details.put("neutral", Boolean.toString(town.isNeutral()));
        return Optional.of(new DebugInfo(town.getName(), TownySourceModule.ID, details));
    }
}
