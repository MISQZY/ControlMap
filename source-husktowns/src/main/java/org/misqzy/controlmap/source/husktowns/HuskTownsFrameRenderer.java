package org.misqzy.controlmap.source.husktowns;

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
import org.misqzy.controlmap.source.husktowns.HuskTownsSettings.ColorSource;

public final class HuskTownsFrameRenderer {
    public static final String SOURCE_ID = "husktowns";
    public static final String LAYER_ID = "husktowns.towns";
    private static final int CHUNK_SIZE = 16;

    private final HuskTownsSettings settings;
    private final PopupTemplateRenderer templates = new PopupTemplateRenderer();
    private final LayerDescriptor descriptor;
    private List<HuskTownSnapshot> previous = List.of();
    private Map<WorldRef, Map<String, RenderedLayer>> previousResult = Map.of();

    public HuskTownsFrameRenderer(HuskTownsSettings settings) {
        this.settings = settings;
        this.descriptor = new LayerDescriptor(
                LAYER_ID, SOURCE_ID, "husktowns", settings.layerName(),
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

    public Map<WorldRef, Map<String, RenderedLayer>> render(List<HuskTownSnapshot> towns) {
        List<HuskTownSnapshot> ordered = towns.stream()
                .sorted(Comparator.comparing(HuskTownSnapshot::id))
                .toList();
        if (ordered.equals(previous)) {
            return previousResult;
        }
        Map<WorldRef, Map<String, AreaMarkerData>> areasByWorld = new HashMap<>();
        for (HuskTownSnapshot town : ordered) {
            if (settings.isTownIgnored(town.name())) {
                continue;
            }
            if (settings.minChunks() > 0 && town.totalChunks() < settings.minChunks()) {
                continue;
            }
            Map<String, String> values = Map.of(
                    "id", town.id(),
                    "name", town.name(),
                    "mayor", town.mayor(),
                    "bio", town.bio() != null ? town.bio() : "",
                    "level", Integer.toString(town.level()),
                    "members", Integer.toString(town.memberCount()),
                    "chunks", Integer.toString(town.totalChunks()),
                    "money", town.money() > 0.0 ? PopupTemplateRenderer.formatPrice(town.money()) : ""
            );
            String label = templates.expand(settings.markerLabel(), values, false);
            String detail = templates.expand(settings.popup(), values, true);
            String multiLocale = templates.multiLocaleDetail(
                    settings.popup(), settings.popupTranslations(),
                    settings.markerLabel(), settings.markerLabelTranslations(),
                    label, values, ""
            );
            Integer rgb = resolveRgb(town);
            ColorRgba line = new ColorRgba(rgb != null ? rgb : settings.lineColor().rgb(), settings.lineColor().opacity());
            ColorRgba fill = new ColorRgba(rgb != null ? rgb : settings.fillColor().rgb(), settings.fillColor().opacity());

            for (var entry : town.chunksByWorld().entrySet()) {
                WorldRef world = entry.getKey();
                Set<Cell> cells = entry.getValue();
                if (cells.isEmpty() || settings.isWorldIgnored(world.name())) {
                    continue;
                }
                List<Footprint> footprints = PlotGeometry.merge(cells, CHUNK_SIZE);
                if (footprints.isEmpty()) {
                    continue;
                }
                ReferencePoint spawn = town.spawnByWorld().get(world);
                List<ReferencePoint> refs = spawn != null ? List.of(spawn) : List.of();
                var area = new AreaMarkerData(
                        town.id(), label, detail, multiLocale, footprints,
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

    private @Nullable Integer resolveRgb(HuskTownSnapshot town) {
        return switch (settings.colorSource()) {
            case FIXED -> null;
            case TOWN -> ColorUtil.ownerColor(town.name());
            case TOWN_COLOR -> town.customColorRgb() != null ? town.customColorRgb() : ColorUtil.ownerColor(town.name());
        };
    }
}
