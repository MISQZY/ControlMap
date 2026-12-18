package org.misqzy.controlmap.source.shops;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.PointMarkerData;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.util.PopupTemplateRenderer;

public final class ShopsFrameRenderer {
    public static final String SOURCE_ID = "shops";
    public static final String LAYER_ID = "shops.player-shops";
    public static final String ICON_KEY = "shops-player";

    private final ShopsSettings settings;
    private final PopupTemplateRenderer templates = new PopupTemplateRenderer();
    private final LayerDescriptor descriptor;
    private final IconSpec iconSpec;
    private List<ShopSnapshot> previous = List.of();
    private Map<WorldRef, Map<String, RenderedLayer>> previousResult = Map.of();

    public ShopsFrameRenderer(ShopsSettings settings) {
        this.settings = settings;
        this.descriptor = new LayerDescriptor(
                LAYER_ID, SOURCE_ID, "shops", settings.layerName(),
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

    public Map<WorldRef, Map<String, RenderedLayer>> render(List<ShopSnapshot> shops) {
        List<ShopSnapshot> ordered = shops.stream()
                .sorted(Comparator.comparing(ShopSnapshot::id))
                .toList();
        if (ordered.equals(previous)) {
            return previousResult;
        }
        Map<WorldRef, Map<String, PointMarkerData>> byWorld = new HashMap<>();
        for (ShopSnapshot shop : ordered) {
            if (settings.isWorldIgnored(shop.world().name())) {
                continue;
            }
            if (settings.hideUnlimited() && shop.unlimited()) {
                continue;
            }
            if (!settings.showOutOfStock() && !shop.unlimited() && shop.stock() == 0) {
                continue;
            }
            Map<String, String> values = buildValues(shop, null);
            String label = templates.expand(settings.markerLabel(), values, false);
            String detail = templates.expand(settings.popup(), values, true);
            String multiLocale = templates.multiLocaleDetail(
                    settings.popup(), settings.popupTranslations(),
                    settings.markerLabel(), settings.markerLabelTranslations(),
                    label, values,
                    settings.modeTranslations().keySet(),
                    locale -> buildValues(shop, locale)
            );
            String pointId = shop.id() + "." + ICON_KEY + ".0";
            var point = new PointMarkerData(
                    pointId, shop.x(), shop.y(), shop.z(), iconSpec,
                    label, detail, multiLocale, settings.minDistance(), settings.maxDistance()
            );
            byWorld.computeIfAbsent(shop.world(), ignored -> new LinkedHashMap<>()).put(pointId, point);
        }
        Map<WorldRef, Map<String, RenderedLayer>> result = new HashMap<>();
        byWorld.forEach((world, points) ->
                result.put(world, Map.of(LAYER_ID, new RenderedLayer(descriptor, Map.of(), points))));
        previous = ordered;
        previousResult = Map.copyOf(result);
        return previousResult;
    }

    private Map<String, String> buildValues(ShopSnapshot shop, @Nullable String locale) {
        String modeKey = shop.mode().name().toLowerCase(Locale.ROOT);
        Map<String, String> modeLabels = locale == null
                ? settings.modeLabels()
                : settings.modeTranslations().getOrDefault(locale, settings.modeLabels());
        String modeText = modeLabels.getOrDefault(modeKey,
                shop.mode() == ShopSnapshot.Mode.SELLING ? "Selling" : "Buying");
        String stockText = shop.unlimited() ? "∞" : (shop.stock() < 0 ? "?" : Integer.toString(shop.stock()));
        return Map.ofEntries(
                Map.entry("id", shop.id()),
                Map.entry("item", shop.itemName()),
                Map.entry("price", PopupTemplateRenderer.formatPrice(shop.price())),
                Map.entry("mode", modeText),
                Map.entry("stock", stockText),
                Map.entry("owner", shop.owner()),
                Map.entry("provider", shop.provider()),
                Map.entry("world", shop.world().name()),
                Map.entry("x", Long.toString(Math.round(shop.x()))),
                Map.entry("y", Long.toString(Math.round(shop.y()))),
                Map.entry("z", Long.toString(Math.round(shop.z())))
        );
    }
}
