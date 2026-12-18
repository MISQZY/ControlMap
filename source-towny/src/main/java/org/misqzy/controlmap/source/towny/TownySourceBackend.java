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
import org.misqzy.controlmap.source.towny.model.TownyLayer;
import org.misqzy.controlmap.source.towny.render.TownyFrameRenderer;

final class TownySourceBackend {
    private final TownyChanges changes = new TownyChanges();
    private @Nullable TownySettings settings;
    private @Nullable TownyTerritorySource territorySource;
    private @Nullable TownyFrameRenderer renderer;
    private @Nullable Runnable stopPlaceholders;
    private Set<String> ignoredWorlds = Set.of();
    private boolean active;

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
        TownySettings activeSettings = warIntegrations.isEnabled()
                ? loaded
                : loaded.withoutLayerKind(TownyLayer.Kind.AT_WAR);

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
                        || style.popupTranslations().values().stream().anyMatch(v -> v.contains("{bank}")));
        this.renderer = new TownyFrameRenderer(activeSettings);
        changes.register(plugin, trackBankTransactions);
        changes.requestFull();
        active = true;
    }

    void disable() {
        active = false;
        changes.unregister();
        if (stopPlaceholders != null) {
            stopPlaceholders.run();
            stopPlaceholders = null;
        }
        territorySource = null;
        renderer = null;
        settings = null;
    }

    boolean isActive() {
        return active;
    }

    boolean hasRenderableLayers() {
        return renderer != null && !renderer.declaredLayers().isEmpty();
    }

    boolean hasBackgroundFeatures() {
        return territorySource != null && territorySource.hasPlaceholders();
    }

    List<LayerDescriptor> declaredLayers() {
        return renderer == null ? List.of() : renderer.declaredLayers();
    }

    Map<String, IconSpec> declaredIcons() {
        return renderer == null ? Map.of() : renderer.declaredIcons();
    }

    boolean toolbarButtonRequested() {
        return settings != null && settings.townsToolbarButton();
    }

    void requestFullRescan() {
        changes.requestFull();
    }

    boolean requiresFullRescan() {
        return territorySource != null && territorySource.hasActiveFlagWar();
    }

    void beforeCapturePoll() {
        if (territorySource != null) {
            territorySource.activeWarTownIds().forEach(changes::markTown);
        }
    }

    @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        if (territorySource == null) {
            return null;
        }
        if (!includeMapData && !territorySource.hasPlaceholders()) {
            return null;
        }
        boolean full = fullDue || requiresFullRescan();
        var batch = changes.drain(full);
        if (batch.empty()) {
            return null;
        }
        var session = territorySource.begin(includeMapData, batch);
        if (session == null) {
            changes.requestFull();
        }
        return session;
    }

    SourceRenderResult processCapture(CapturedData captured) {
        if (territorySource == null || renderer == null) {
            return new SourceRenderResult(Map.of(), 0, 0);
        }
        var townyCaptured = (TownyCaptureSession.Captured) captured;
        var prepared = territorySource.prepare(townyCaptured);
        if (prepared.snapshot() == null) {
            return new SourceRenderResult(Map.of(), prepared.townCount(), prepared.claimedPlots());
        }
        var worlds = renderer.render(prepared.snapshot());
        return new SourceRenderResult(worlds, prepared.townCount(), prepared.claimedPlots());
    }

    List<String> debugCompletions() {
        if (!active) {
            return List.of();
        }
        return TownyAPI.getInstance().getTowns().stream().map(Town::getName).sorted().toList();
    }

    Optional<DebugInfo> inspectDebug(String query) {
        if (!active || settings == null) {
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
        boolean ignored = settings.ignoredTowns().contains(town.getName().toLowerCase(Locale.ROOT))
                || (!world.equals("-") && ignoredWorlds.contains(world.toLowerCase(Locale.ROOT)));
        int plotCount = town.getNumTownBlocks();
        int residentCount = town.getNumResidents();
        boolean belowMinBlocks = settings.minTownBlocks() > 0 && plotCount < settings.minTownBlocks();
        boolean belowMinResidents = settings.minResidents() > 0 && residentCount < settings.minResidents();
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
            details.put("filtered-min-blocks", plotCount + " < " + settings.minTownBlocks());
        }
        if (belowMinResidents) {
            details.put("filtered-min-residents", residentCount + " < " + settings.minResidents());
        }
        details.put("ruined", Boolean.toString(town.isRuined()));
        details.put("neutral", Boolean.toString(town.isNeutral()));
        return Optional.of(new DebugInfo(town.getName(), TownySourceModule.ID, details));
    }
}
