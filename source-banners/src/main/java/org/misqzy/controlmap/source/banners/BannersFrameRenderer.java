package org.misqzy.controlmap.source.banners;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.PointMarkerData;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.util.PopupTemplateRenderer;

public final class BannersFrameRenderer {
    public static final String SOURCE_ID = "banners";
    public static final String LAYER_ID = "banners.markers";
    public static final String BANNER_ICON_KEY = "banners-flag";
    public static final String SIGN_ICON_KEY = "banners-sign";

    private final BannersSettings settings;
    private final PopupTemplateRenderer templates = new PopupTemplateRenderer();
    private final LayerDescriptor descriptor;
    private final IconSpec bannerIcon;
    private final IconSpec signIcon;
    private List<BannerMarker> previous = List.of();
    private Map<WorldRef, Map<String, RenderedLayer>> previousResult = Map.of();

    public BannersFrameRenderer(BannersSettings settings) {
        this.settings = settings;
        this.descriptor = new LayerDescriptor(
                LAYER_ID, SOURCE_ID, "banners", settings.layerName(),
                settings.hiddenByDefault(), settings.sorting(), settings.renderOrder(),
                settings.layerNameTranslations()
        );
        this.bannerIcon = new IconSpec(
                BANNER_ICON_KEY, settings.bannerIconPath(), settings.bannerAnchorX(),
                settings.bannerAnchorY(), settings.bannerWidth(), settings.bannerHeight()
        );
        this.signIcon = new IconSpec(
                SIGN_ICON_KEY, settings.signIconPath(), settings.signAnchorX(),
                settings.signAnchorY(), settings.signWidth(), settings.signHeight()
        );
    }

    public List<LayerDescriptor> declaredLayers() {
        return List.of(descriptor);
    }

    public Map<String, IconSpec> declaredIcons() {
        return Map.of(BANNER_ICON_KEY, bannerIcon, SIGN_ICON_KEY, signIcon);
    }

    public Map<WorldRef, Map<String, RenderedLayer>> render(List<BannerMarker> markers) {
        List<BannerMarker> ordered = markers.stream()
                .sorted(Comparator.comparing(BannerMarker::id))
                .toList();
        if (ordered.equals(previous)) {
            return previousResult;
        }
        Map<WorldRef, Map<String, PointMarkerData>> byWorld = new HashMap<>();
        for (BannerMarker marker : ordered) {
            if (settings.isWorldIgnored(marker.world().name())) {
                continue;
            }
            Map<String, String> values = buildValues(marker, null);
            String label = templates.expand(settings.markerLabel(), values, false);
            String detail = templates.expand(settings.popup(), values, true);
            String multiLocale = templates.multiLocaleDetail(
                    settings.popup(), settings.popupTranslations(),
                    settings.markerLabel(), settings.markerLabelTranslations(),
                    label, values, availableLocales(),
                    locale -> buildValues(marker, locale)
            );
            IconSpec icon = marker.kind() == BannerMarker.Kind.SIGN ? signIcon : bannerIcon;
            String pointId = marker.id() + "." + icon.key() + ".0";
            var point = new PointMarkerData(
                    pointId, marker.x() + 0.5, marker.y() + 1.0, marker.z() + 0.5, icon,
                    label, detail, multiLocale, settings.minDistance(), settings.maxDistance()
            );
            byWorld.computeIfAbsent(marker.world(), ignored -> new LinkedHashMap<>()).put(pointId, point);
        }
        Map<WorldRef, Map<String, RenderedLayer>> result = new HashMap<>();
        byWorld.forEach((world, points) ->
                result.put(world, Map.of(LAYER_ID, new RenderedLayer(descriptor, Map.of(), points))));
        previous = ordered;
        previousResult = Map.copyOf(result);
        return previousResult;
    }

    private Set<String> availableLocales() {
        var locales = new TreeSet<String>();
        locales.addAll(settings.kindTranslations().keySet());
        locales.addAll(settings.colorTranslations().keySet());
        return locales;
    }

    private Map<String, String> buildValues(BannerMarker marker, @Nullable String locale) {
        String kindKey = marker.kind().name().toLowerCase(Locale.ROOT);
        Map<String, String> kindLabels = locale == null
                ? settings.kindLabels()
                : settings.kindTranslations().getOrDefault(locale, settings.kindLabels());
        Map<String, String> colorLabels = locale == null
                ? settings.colorLabels()
                : settings.colorTranslations().getOrDefault(locale, settings.colorLabels());
        String kindText = kindLabels.getOrDefault(kindKey,
                marker.kind() == BannerMarker.Kind.SIGN ? "Sign" : "Banner");
        String colorText = marker.color() == null ? "" : colorLabels.getOrDefault(marker.color(), marker.color());
        return Map.of(
                "id", marker.id(),
                "name", marker.label(),
                "description", marker.description() != null ? marker.description() : "",
                "kind", kindText,
                "color", colorText,
                "owner", marker.ownerName(),
                "world", marker.world().name(),
                "x", Integer.toString(marker.x()),
                "y", Integer.toString(marker.y()),
                "z", Integer.toString(marker.z())
        );
    }
}
