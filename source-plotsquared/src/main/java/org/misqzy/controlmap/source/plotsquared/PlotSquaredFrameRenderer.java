package org.misqzy.controlmap.source.plotsquared;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.AreaMarkerData;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.util.ColorUtil;
import org.misqzy.controlmap.core.util.PopupTemplateRenderer;
import org.misqzy.controlmap.source.plotsquared.PlotSquaredSettings.ColorSource;

public final class PlotSquaredFrameRenderer {
    public static final String SOURCE_ID = "plotsquared";
    public static final String LAYER_ID = "plotsquared.plots";

    private final PlotSquaredSettings settings;
    private final PopupTemplateRenderer templates = new PopupTemplateRenderer();
    private final LayerDescriptor descriptor;
    private List<PlotSquaredSnapshot> previous = List.of();
    private Map<WorldRef, Map<String, RenderedLayer>> previousResult = Map.of();

    public PlotSquaredFrameRenderer(PlotSquaredSettings settings) {
        this.settings = settings;
        this.descriptor = new LayerDescriptor(
                LAYER_ID, SOURCE_ID, "plotsquared", settings.layerName(),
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

    public Map<WorldRef, Map<String, RenderedLayer>> render(List<PlotSquaredSnapshot> plots) {
        List<PlotSquaredSnapshot> ordered = plots.stream()
                .sorted(Comparator.comparing(PlotSquaredSnapshot::id))
                .toList();
        if (ordered.equals(previous)) {
            return previousResult;
        }
        Map<WorldRef, Map<String, AreaMarkerData>> areasByWorld = new HashMap<>();
        for (PlotSquaredSnapshot plot : ordered) {
            if (plot.footprints().isEmpty() || settings.isWorldIgnored(plot.world().name())) {
                continue;
            }
            List<String> trusted = plot.trusted();
            int limit = settings.memberListLimit();
            String trustedText = (limit > 0 && trusted.size() > limit)
                    ? String.join(", ", trusted.subList(0, limit)) + " (+" + (trusted.size() - limit) + ")"
                    : String.join(", ", trusted);
            Map<String, String> values = Map.of(
                    "id", plot.id(),
                    "plot-id", plot.plotId(),
                    "name", plot.displayName(),
                    "alias", plot.alias() != null ? plot.alias() : "",
                    "owner", plot.owner(),
                    "trusted", trustedText,
                    "world", plot.world().name()
            );
            String label = templates.expand(settings.markerLabel(), values, false);
            String detail = templates.expand(settings.popup(), values, true);
            String multiLocale = templates.multiLocaleDetail(
                    settings.popup(), settings.popupTranslations(),
                    settings.markerLabel(), settings.markerLabelTranslations(),
                    label, values, ""
            );
            Integer rgb = resolveRgb(plot);
            ColorRgba line = new ColorRgba(rgb != null ? rgb : settings.lineColor().rgb(), settings.lineColor().opacity());
            ColorRgba fill = new ColorRgba(rgb != null ? rgb : settings.fillColor().rgb(), settings.fillColor().opacity());
            var area = new AreaMarkerData(
                    plot.id(), label, detail, multiLocale, plot.footprints(),
                    line, settings.lineWidth(), fill, settings.heightMode(),
                    settings.yLevel(), settings.heightOffset(), settings.depthTest(),
                    true, List.of()
            );
            areasByWorld.computeIfAbsent(plot.world(), ignored -> new LinkedHashMap<>()).put(area.id(), area);
        }
        Map<WorldRef, Map<String, RenderedLayer>> result = new HashMap<>();
        areasByWorld.forEach((world, areas) ->
                result.put(world, Map.of(LAYER_ID, new RenderedLayer(descriptor, areas, Map.of()))));
        previous = ordered;
        previousResult = Map.copyOf(result);
        return previousResult;
    }

    private @Nullable Integer resolveRgb(PlotSquaredSnapshot plot) {
        return switch (settings.colorSource()) {
            case FIXED -> null;
            case PLOT -> ColorUtil.ownerColor(plot.id());
            case OWNER -> ColorUtil.ownerColor(plot.owner());
        };
    }
}
