package org.misqzy.controlmap.source.lands;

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
import org.misqzy.controlmap.source.lands.LandsSettings.ColorSource;

public final class LandsFrameRenderer {
    public static final String SOURCE_ID = "lands";
    public static final String LAYER_ID = "lands.territories";
    private static final int CHUNK_SIZE = 16;

    private final LandsSettings settings;
    private final PopupTemplateRenderer templates = new PopupTemplateRenderer();
    private final LayerDescriptor descriptor;
    private List<LandSnapshot> previous = List.of();
    private Map<WorldRef, Map<String, RenderedLayer>> previousResult = Map.of();

    public LandsFrameRenderer(LandsSettings settings) {
        this.settings = settings;
        this.descriptor = new LayerDescriptor(
                LAYER_ID, SOURCE_ID, "lands", settings.layerName(),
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

    public Map<WorldRef, Map<String, RenderedLayer>> render(List<LandSnapshot> lands) {
        List<LandSnapshot> ordered = lands.stream()
                .sorted(Comparator.comparing(LandSnapshot::id))
                .toList();
        if (ordered.equals(previous)) {
            return previousResult;
        }
        Map<WorldRef, Map<String, AreaMarkerData>> areasByWorld = new HashMap<>();
        for (LandSnapshot land : ordered) {
            if (settings.isLandIgnored(land.name())) {
                continue;
            }
            if (settings.minChunks() > 0 && land.totalChunks() < settings.minChunks()) {
                continue;
            }
            Map<String, String> values = Map.of(
                    "id", land.id(),
                    "name", land.name(),
                    "owner", land.owner(),
                    "nation", land.nation() != null ? land.nation() : "",
                    "members", Integer.toString(land.memberCount()),
                    "chunks", Integer.toString(land.totalChunks()),
                    "balance", land.balance() > 0.0 ? PopupTemplateRenderer.formatPrice(land.balance()) : ""
            );
            String label = templates.expand(settings.markerLabel(), values, false);
            String detail = templates.expand(settings.popup(), values, true);
            String multiLocale = templates.multiLocaleDetail(
                    settings.popup(), settings.popupTranslations(),
                    settings.markerLabel(), settings.markerLabelTranslations(),
                    label, values, ""
            );
            Integer rgb = resolveRgb(land);
            ColorRgba line = new ColorRgba(rgb != null ? rgb : settings.lineColor().rgb(), settings.lineColor().opacity());
            ColorRgba fill = new ColorRgba(rgb != null ? rgb : settings.fillColor().rgb(), settings.fillColor().opacity());

            for (var entry : land.chunksByWorld().entrySet()) {
                WorldRef world = entry.getKey();
                Set<Cell> cells = entry.getValue();
                if (cells.isEmpty() || settings.isWorldIgnored(world.name())) {
                    continue;
                }
                List<Footprint> footprints = PlotGeometry.merge(cells, CHUNK_SIZE);
                if (footprints.isEmpty()) {
                    continue;
                }
                ReferencePoint spawn = land.spawnByWorld().get(world);
                List<ReferencePoint> refs = spawn != null ? List.of(spawn) : List.of();
                var area = new AreaMarkerData(
                        land.id(), label, detail, multiLocale, footprints,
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

    private @Nullable Integer resolveRgb(LandSnapshot land) {
        return switch (settings.colorSource()) {
            case FIXED -> null;
            case LAND -> ColorUtil.ownerColor(land.name());
            case NATION -> ColorUtil.ownerColor(land.nation() != null ? land.nation() : land.name());
        };
    }
}
