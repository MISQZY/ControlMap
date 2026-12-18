package org.misqzy.controlmap.source.poi.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.PointMarkerData;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.util.PopupTemplateRenderer;
import org.misqzy.controlmap.source.poi.config.PoiSettings;
import org.misqzy.controlmap.source.poi.model.PoiIcon;
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.model.PoiType;

/**
 * Renders {@link PoiMarker} collections into map-agnostic {@link RenderedLayer}s usable by
 * BlueMap, squaremap, Pl3xMap, and Dynmap.
 */
public final class PoiFrameRenderer {
    public static final String SOURCE_ID = "poi";

    private final PoiSettings settings;
    private final PopupTemplateRenderer templates = new PopupTemplateRenderer();
    private final Map<String, LayerDescriptor> descriptorsByType;
    private final List<LayerDescriptor> orderedDescriptors;
    private final Map<String, IconSpec> declaredIcons;
    private List<PoiMarker> previousMarkers = List.of();
    private Map<WorldRef, Map<String, RenderedLayer>> previousResult = Map.of();

    public PoiFrameRenderer(PoiSettings settings) {
        this.settings = settings;
        var sorted = settings.types().values().stream()
                .sorted(Comparator.comparingInt(PoiType::layerSorting).thenComparing(PoiType::id))
                .toList();
        var descriptors = new LinkedHashMap<String, LayerDescriptor>();
        var ordered = new ArrayList<LayerDescriptor>(sorted.size());
        var icons = new LinkedHashMap<String, IconSpec>();
        for (PoiType type : sorted) {
            var descriptor = new LayerDescriptor(
                    type.layerId(),
                    SOURCE_ID,
                    "poi",
                    type.layerName(),
                    type.layerHidden(),
                    type.layerSorting(),
                    50 + type.layerSorting(),
                    type.layerLocales()
            );
            descriptors.put(type.id(), descriptor);
            ordered.add(descriptor);
            for (PoiIcon icon : type.icons().values()) {
                String iconKey = type.iconKey(icon);
                icons.put(iconKey, new IconSpec(iconKey, icon.path(), icon.anchorX(), icon.anchorY(),
                        icon.width(), icon.height()));
            }
        }
        this.descriptorsByType = Map.copyOf(descriptors);
        this.orderedDescriptors = List.copyOf(ordered);
        this.declaredIcons = Map.copyOf(icons);
    }

    public List<LayerDescriptor> declaredLayers() {
        return orderedDescriptors;
    }

    public Map<String, IconSpec> declaredIcons() {
        return declaredIcons;
    }

    public Map<WorldRef, Map<String, RenderedLayer>> render(List<PoiMarker> markers) {
        if (markers.equals(previousMarkers)) {
            return previousResult;
        }
        Map<WorldRef, Map<String, Map<String, PointMarkerData>>> grouped = new HashMap<>();
        for (PoiMarker marker : markers) {
            if (settings.ignoredWorlds().contains(marker.worldName().toLowerCase(Locale.ROOT))) {
                continue;
            }
            PoiType type = settings.types().get(marker.typeId().toLowerCase(Locale.ROOT));
            if (type == null || !type.isWorldAllowed(marker.worldName())) {
                continue;
            }
            var worldRef = new WorldRef(marker.worldUuid(), marker.worldName());
            var point = createPoint(type, marker);
            grouped.computeIfAbsent(worldRef, ignored -> new LinkedHashMap<>())
                    .computeIfAbsent(type.id(), ignored -> new LinkedHashMap<>())
                    .put(point.id(), point);
        }

        Map<WorldRef, Map<String, RenderedLayer>> result = new HashMap<>();
        grouped.forEach((worldRef, byType) -> {
            var layers = new LinkedHashMap<String, RenderedLayer>();
            byType.forEach((typeId, points) -> {
                LayerDescriptor descriptor = descriptorsByType.get(typeId);
                if (descriptor != null) {
                    layers.put(descriptor.id(), new RenderedLayer(descriptor, Map.of(), points));
                }
            });
            result.put(worldRef, Map.copyOf(layers));
        });
        previousMarkers = List.copyOf(markers);
        previousResult = Map.copyOf(result);
        return previousResult;
    }

    private PointMarkerData createPoint(PoiType type, PoiMarker marker) {
        PoiIcon icon = type.resolveIcon(marker.iconId());
        String iconKey = type.iconKey(icon);
        IconSpec spec = new IconSpec(iconKey, icon.path(), icon.anchorX(), icon.anchorY(),
                icon.width(), icon.height());
        String defaultName = marker.effectiveDefaultName(type);
        Map<String, String> defaultValues = buildValues(marker, icon, defaultName, type.defaultName());
        String detailHtml = templates.expand(type.popup(), defaultValues, true);
        String multiLocaleHtml = buildMultiLocaleHtml(type, marker, icon, defaultName, detailHtml);
        // Marker id format "<markerId>.<iconKey>.0" allows BlueMap's sizePoint JS hook to apply width/height.
        String pointId = marker.id() + "." + iconKey + ".0";
        return new PointMarkerData(
                pointId,
                marker.x(),
                marker.y(),
                marker.z(),
                spec,
                defaultName,
                detailHtml,
                multiLocaleHtml,
                type.minDistance(),
                type.maxDistance()
        );
    }

    private String buildMultiLocaleHtml(PoiType type, PoiMarker marker, PoiIcon icon,
                                        String defaultName, String fallbackHtml) {
        var locales = new TreeSet<String>();
        locales.addAll(type.locales().keySet());
        locales.addAll(type.popupLocales().keySet());
        locales.addAll(marker.locales().keySet());
        if (locales.isEmpty()) {
            return fallbackHtml;
        }
        var variants = new StringBuilder();
        boolean hasTranslation = false;
        boolean hasLabelTranslation = false;
        for (String locale : locales) {
            String localizedName = marker.effectiveLocaleName(type, locale);
            String localizedType = type.findLocaleName(locale);
            Map<String, String> values = buildValues(marker, icon, localizedName,
                    localizedType != null ? localizedType : type.defaultName());
            String popupTemplate = type.popupLocales().getOrDefault(locale, type.popup());
            String html = templates.expand(popupTemplate, values, true);
            boolean labelDiffers = !localizedName.isEmpty() && !localizedName.equals(defaultName);
            variants.append("<template data-cm-locale=\"").append(PopupTemplateRenderer.escapeHtml(locale)).append('\"');
            if (labelDiffers) {
                variants.append(" data-cm-label=\"").append(PopupTemplateRenderer.escapeHtml(localizedName)).append('\"');
                hasLabelTranslation = true;
            }
            if (html.equals(fallbackHtml)) {
                variants.append(" data-cm-fallback>");
            } else {
                variants.append('>').append(html);
                hasTranslation = true;
            }
            variants.append("</template>");
        }
        if (!hasTranslation && !hasLabelTranslation) {
            return fallbackHtml;
        }
        String defaultAttrs = !defaultName.isEmpty()
                ? " data-cm-default data-cm-label=\"" + PopupTemplateRenderer.escapeHtml(defaultName) + "\""
                : " data-cm-default";
        return "<div class=\"control-map-popup\"><div" + defaultAttrs + ">" + fallbackHtml
                + "</div><div data-cm-translated hidden></div>" + variants + "</div>";
    }

    private static Map<String, String> buildValues(PoiMarker marker, PoiIcon icon,
                                                   String displayName, String displayType) {
        Map<String, String> values = new HashMap<>();
        values.put("id", marker.id());
        values.put("name", displayName);
        values.put("description", marker.description() != null ? marker.description() : "");
        values.put("type", displayType);
        values.put("owner", marker.ownerName());
        values.put("world", marker.worldName());
        values.put("x", PoiMarker.formatCoord(marker.x()));
        values.put("y", PoiMarker.formatCoord(marker.y()));
        values.put("z", PoiMarker.formatCoord(marker.z()));
        values.put("icon", icon.id());
        return values;
    }
}
