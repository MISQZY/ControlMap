package org.misqzy.controlmap.source.poi.model;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;

public record PoiType(
        String id,
        String permission,
        Map<PoiAction, String> actionPermissions,
        Set<String> allowedWorlds,
        Set<String> ignoredWorlds,
        String defaultName,
        Map<String, String> locales,
        Map<String, PoiIcon> icons,
        String defaultIcon,
        String layerName,
        Map<String, String> layerLocales,
        boolean layerHidden,
        int layerSorting,
        double minDistance,
        double maxDistance,
        int maxPerPlayer,
        String popup,
        Map<String, String> popupLocales,
        double createCost,
        double moveCost
) {
    public PoiType(
            String id,
            String permission,
            Map<PoiAction, String> actionPermissions,
            Set<String> allowedWorlds,
            Set<String> ignoredWorlds,
            String defaultName,
            Map<String, String> locales,
            Map<String, PoiIcon> icons,
            String defaultIcon,
            String layerName,
            Map<String, String> layerLocales,
            boolean layerHidden,
            int layerSorting,
            double minDistance,
            double maxDistance,
            int maxPerPlayer,
            String popup,
            Map<String, String> popupLocales
    ) {
        this(id, permission, actionPermissions, allowedWorlds, ignoredWorlds, defaultName, locales, icons, defaultIcon,
                layerName, layerLocales, layerHidden, layerSorting, minDistance, maxDistance, maxPerPlayer,
                popup, popupLocales, 0.0, 0.0);
    }

    public PoiType {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(permission, "permission");
        Objects.requireNonNull(actionPermissions, "actionPermissions");
        Objects.requireNonNull(allowedWorlds, "allowedWorlds");
        Objects.requireNonNull(ignoredWorlds, "ignoredWorlds");
        Objects.requireNonNull(defaultName, "defaultName");
        Objects.requireNonNull(locales, "locales");
        Objects.requireNonNull(icons, "icons");
        Objects.requireNonNull(defaultIcon, "defaultIcon");
        Objects.requireNonNull(layerName, "layerName");
        Objects.requireNonNull(layerLocales, "layerLocales");
        Objects.requireNonNull(popup, "popup");
        Objects.requireNonNull(popupLocales, "popupLocales");

        if (id.isBlank()) {
            throw new IllegalArgumentException("POI type id cannot be blank");
        }
        if (icons.isEmpty()) {
            throw new IllegalArgumentException("POI type '" + id + "' must define at least one icon");
        }
        if (!icons.containsKey(defaultIcon)) {
            throw new IllegalArgumentException("POI type '" + id + "' default-icon '" + defaultIcon + "' is not in icons");
        }
        createCost = Double.isFinite(createCost) && createCost > 0.0 ? createCost : 0.0;
        moveCost = Double.isFinite(moveCost) && moveCost > 0.0 ? moveCost : 0.0;
        actionPermissions = actionPermissions.isEmpty()
                ? Map.of()
                : Collections.unmodifiableMap(new EnumMap<>(actionPermissions));
        allowedWorlds = Set.copyOf(allowedWorlds);
        ignoredWorlds = Set.copyOf(ignoredWorlds);
        locales = Map.copyOf(locales);
        icons = Collections.unmodifiableMap(new LinkedHashMap<>(icons));
        layerLocales = Map.copyOf(layerLocales);
        popupLocales = Map.copyOf(popupLocales);
    }

    public String layerId() {
        return "poi." + id;
    }

    public String iconKey(PoiIcon icon) {
        return "poi-" + id + "-" + icon.id();
    }

    public boolean isWorldAllowed(String worldName) {
        String normalized = worldName.toLowerCase(Locale.ROOT);
        if (!allowedWorlds.isEmpty() && !allowedWorlds.contains(normalized)) {
            return false;
        }
        return !ignoredWorlds.contains(normalized);
    }

    public String permissionFor(PoiAction action) {
        return actionPermissions.getOrDefault(action, permission);
    }

    public boolean supportsMultipleIcons() {
        return icons.size() > 1;
    }

    public PoiIcon resolveIcon(@Nullable String iconId) {
        if (iconId != null) {
            PoiIcon found = icons.get(iconId.toLowerCase(Locale.ROOT));
            if (found != null) {
                return found;
            }
            found = icons.get(iconId);
            if (found != null) {
                return found;
            }
        }
        return Objects.requireNonNull(icons.get(defaultIcon));
    }

    public @Nullable String findLocaleName(String locale) {
        return lookupLocale(locales, locale);
    }

    public static @Nullable String lookupLocale(Map<String, String> map, String locale) {
        String normalized = normalizeLocale(locale);
        String exact = map.get(normalized);
        if (exact != null) {
            return exact;
        }
        int underscore = normalized.indexOf('_');
        return underscore > 0 ? map.get(normalized.substring(0, underscore)) : null;
    }

    public static String normalizeLocale(String locale) {
        return locale.strip().replace('-', '_').toLowerCase(Locale.ROOT);
    }
}
