package org.misqzy.controlmap.source.factions;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Cell;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.geometry.PlotGeometry;
import org.misqzy.controlmap.core.model.AreaMarkerData;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.ReferencePoint;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.util.ColorUtil;
import org.misqzy.controlmap.core.util.PopupTemplateRenderer;
import org.misqzy.controlmap.source.factions.FactionSnapshot.Kind;
import org.misqzy.controlmap.source.factions.FactionsSettings.ColorSource;

public final class FactionsFrameRenderer {
    public static final String SOURCE_ID = "factions";
    public static final String LAYER_ID = "factions.claims";
    private static final int CHUNK_SIZE = 16;

    private final FactionsSettings settings;
    private final PopupTemplateRenderer templates = new PopupTemplateRenderer();
    private final LayerDescriptor descriptor;
    private List<FactionSnapshot> previous = List.of();
    private Map<WorldRef, Map<String, RenderedLayer>> previousResult = Map.of();

    public FactionsFrameRenderer(FactionsSettings settings) {
        this.settings = settings;
        this.descriptor = new LayerDescriptor(
                LAYER_ID, SOURCE_ID, "factions", settings.layerName(),
                settings.hiddenByDefault(), settings.sorting(), settings.renderOrder(),
                settings.layerNameTranslations()
        );
    }

    public List<LayerDescriptor> declaredLayers() {
        return List.of(descriptor);
    }

    public Map<String, IconSpec> declaredIcons() {
        return Map.of();
    }

    public Map<WorldRef, Map<String, RenderedLayer>> render(List<FactionSnapshot> factions) {
        List<FactionSnapshot> ordered = factions.stream()
                .sorted(Comparator.comparing(FactionSnapshot::id))
                .toList();
        if (ordered.equals(previous)) {
            return previousResult;
        }
        Map<WorldRef, Map<String, AreaMarkerData>> areasByWorld = new HashMap<>();
        for (FactionSnapshot faction : ordered) {
            if (faction.kind() == Kind.SAFEZONE && !settings.showSafeZone()) {
                continue;
            }
            if (faction.kind() == Kind.WARZONE && !settings.showWarZone()) {
                continue;
            }
            if (settings.isFactionIgnored(faction.tag())) {
                continue;
            }
            if (faction.kind() == Kind.NORMAL && settings.minChunks() > 0 && faction.totalChunks() < settings.minChunks()) {
                continue;
            }
            Map<String, String> values = Map.of(
                    "id", faction.id(),
                    "tag", faction.tag(),
                    "description", faction.description() != null ? faction.description() : "",
                    "leader", faction.leader() != null ? faction.leader() : "",
                    "members", faction.kind() == Kind.NORMAL ? Integer.toString(faction.memberCount()) : "",
                    "chunks", Integer.toString(faction.totalChunks()),
                    "power", Integer.toString(faction.power()),
                    "power-max", Integer.toString(faction.powerMax())
            );
            String label = templates.expand(settings.markerLabel(), values, false);
            String detail = templates.expand(settings.popup(), values, true);
            String multiLocale = templates.multiLocaleDetail(
                    settings.popup(), settings.popupTranslations(),
                    settings.markerLabel(), settings.markerLabelTranslations(),
                    label, values, ""
            );
            Integer rgb = resolveRgb(faction);
            ColorRgba line = new ColorRgba(rgb != null ? rgb : settings.lineColor().rgb(), settings.lineColor().opacity());
            ColorRgba fill = new ColorRgba(rgb != null ? rgb : settings.fillColor().rgb(), settings.fillColor().opacity());

            for (var entry : faction.chunksByWorld().entrySet()) {
                WorldRef world = entry.getKey();
                Set<Cell> cells = entry.getValue();
                if (cells.isEmpty() || settings.isWorldIgnored(world.name())) {
                    continue;
                }
                List<Footprint> footprints = PlotGeometry.merge(cells, CHUNK_SIZE);
                if (footprints.isEmpty()) {
                    continue;
                }
                ReferencePoint home = faction.homeByWorld().get(world);
                List<ReferencePoint> refs = home != null ? List.of(home) : List.of();
                var area = new AreaMarkerData(
                        faction.id(), label, detail, multiLocale, footprints,
                        line, settings.lineWidth(), fill, settings.heightMode(),
                        settings.yLevel(), settings.heightOffset(), settings.depthTest(),
                        true, refs
                );
                areasByWorld.computeIfAbsent(world, ignored -> new LinkedHashMap<>()).put(area.id(), area);
            }
        }
        Map<WorldRef, Map<String, RenderedLayer>> result = new HashMap<>();
        areasByWorld.forEach((world, areas) ->
                result.put(world, Map.of(LAYER_ID, new RenderedLayer(descriptor, areas, Map.of()))));
        previous = ordered;
        previousResult = Map.copyOf(result);
        return previousResult;
    }

    private @Nullable Integer resolveRgb(FactionSnapshot faction) {
        if (faction.kind() == Kind.SAFEZONE) {
            return settings.safeZoneRgb();
        }
        if (faction.kind() == Kind.WARZONE) {
            return settings.warZoneRgb();
        }
        return settings.colorSource() == ColorSource.FIXED ? null : ColorUtil.ownerColor(faction.tag());
    }
}
