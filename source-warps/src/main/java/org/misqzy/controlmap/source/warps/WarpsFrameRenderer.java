package org.misqzy.controlmap.source.warps;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.PointMarkerData;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.util.PopupTemplateRenderer;

public final class WarpsFrameRenderer {
    public static final String SOURCE_ID = "warps";
    public static final String LAYER_ID = "warps.public";
    public static final String ICON_KEY = "warps-public";

    private final WarpsSettings settings;
    private final PopupTemplateRenderer templates = new PopupTemplateRenderer();
    private final LayerDescriptor descriptor;
    private final IconSpec iconSpec;
    private List<WarpSnapshot> previous = List.of();
    private Map<WorldRef, Map<String, RenderedLayer>> previousResult = Map.of();

    public WarpsFrameRenderer(WarpsSettings settings) {
        this.settings = settings;
        this.descriptor = new LayerDescriptor(
                LAYER_ID, SOURCE_ID, "warps", settings.layerName(),
                settings.hiddenByDefault(), settings.sorting(), settings.renderOrder(),
                settings.layerNameTranslations()
        );
        this.iconSpec = new IconSpec(
                ICON_KEY, settings.iconPath(), settings.anchorX(), settings.anchorY(),
                settings.iconWidth(), settings.iconHeight()
        );
    }

    public List<LayerDescriptor> declaredLayers() {
        return List.of(descriptor);
    }

    public Map<String, IconSpec> declaredIcons() {
        return Map.of(ICON_KEY, iconSpec);
    }

    public Map<WorldRef, Map<String, RenderedLayer>> render(List<WarpSnapshot> warps) {
        List<WarpSnapshot> ordered = warps.stream()
                .sorted(Comparator.comparing(w -> w.name().toLowerCase(Locale.ROOT)))
                .toList();
        if (ordered.equals(previous)) {
            return previousResult;
        }
        Map<WorldRef, Map<String, PointMarkerData>> byWorld = new HashMap<>();
        for (WarpSnapshot warp : ordered) {
            if (settings.isWorldIgnored(warp.world().name()) || settings.isWarpIgnored(warp.name())) {
                continue;
            }
            Map<String, String> values = Map.of(
                    "name", warp.name(),
                    "provider", warp.provider(),
                    "world", warp.world().name(),
                    "x", formatCoord(warp.x()),
                    "y", formatCoord(warp.y()),
                    "z", formatCoord(warp.z()),
                    "description", warp.description() != null ? warp.description() : ""
            );
            String label = templates.expand(settings.markerLabel(), values, false);
            String detail = templates.expand(settings.popup(), values, true);
            String multiLocale = templates.multiLocaleDetail(
                    settings.popup(), settings.popupTranslations(),
                    settings.markerLabel(), settings.markerLabelTranslations(),
                    label, values, ""
            );
            String pointId = buildPointId(warp.name());
            var point = new PointMarkerData(
                    pointId, warp.x(), warp.y(), warp.z(), iconSpec,
                    label, detail, multiLocale, settings.minDistance(), settings.maxDistance()
            );
            byWorld.computeIfAbsent(warp.world(), ignored -> new LinkedHashMap<>()).put(pointId, point);
        }
        Map<WorldRef, Map<String, RenderedLayer>> result = new HashMap<>();
        byWorld.forEach((world, points) ->
                result.put(world, Map.of(LAYER_ID, new RenderedLayer(descriptor, Map.of(), points))));
        previous = ordered;
        previousResult = Map.copyOf(result);
        return previousResult;
    }

    static String buildPointId(String warpName) {
        String lower = warpName.toLowerCase(Locale.ROOT);
        String slug = lower.replaceAll("[^a-z0-9_]", "_");
        String hash = Integer.toHexString(lower.hashCode());
        return slug + "_" + hash + "." + ICON_KEY + ".0";
    }

    private static String formatCoord(double value) {
        return Long.toString(Math.round(value));
    }
}
