package org.misqzy.controlmap.source.skyblock;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.geometry.Footprint.Point;
import org.misqzy.controlmap.core.model.AreaMarkerData;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.PointMarkerData;
import org.misqzy.controlmap.core.model.ReferencePoint;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.util.ColorUtil;
import org.misqzy.controlmap.core.util.PopupTemplateRenderer;
import org.misqzy.controlmap.source.skyblock.SkyBlockSettings.ColorSource;

public final class SkyBlockFrameRenderer {
    public static final String SOURCE_ID = "skyblock";
    public static final String LAYER_ID = "skyblock.islands";
    public static final String ICON_KEY = "skyblock-island";

    private final SkyBlockSettings settings;
    private final PopupTemplateRenderer templates = new PopupTemplateRenderer();
    private final LayerDescriptor descriptor;
    private final IconSpec iconSpec;
    private List<SkyBlockIslandSnapshot> previous = List.of();
    private Map<WorldRef, Map<String, RenderedLayer>> previousResult = Map.of();

    public SkyBlockFrameRenderer(SkyBlockSettings settings) {
        this.settings = settings;
        this.descriptor = new LayerDescriptor(
                LAYER_ID, SOURCE_ID, "skyblock", settings.layerName(),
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
        return settings.centerIconEnabled() ? Map.of(ICON_KEY, iconSpec) : Map.of();
    }

    public Map<WorldRef, Map<String, RenderedLayer>> render(List<SkyBlockIslandSnapshot> islands) {
        List<SkyBlockIslandSnapshot> ordered = islands.stream()
                .sorted(Comparator.comparing(SkyBlockIslandSnapshot::id))
                .toList();
        if (ordered.equals(previous)) {
            return previousResult;
        }
        Map<WorldRef, Map<String, AreaMarkerData>> areasByWorld = new HashMap<>();
        Map<WorldRef, Map<String, PointMarkerData>> pointsByWorld = new HashMap<>();
        for (SkyBlockIslandSnapshot island : ordered) {
            if (settings.isWorldIgnored(island.world().name())) {
                continue;
            }
            if (island.maxX() <= island.minX() || island.maxZ() <= island.minZ()) {
                continue;
            }
            Map<String, String> values = buildValues(island);
            String label = templates.expand(settings.markerLabel(), values, false);
            String detail = templates.expand(settings.popup(), values, true);
            String multiLocale = templates.multiLocaleDetail(
                    settings.popup(), settings.popupTranslations(),
                    settings.markerLabel(), settings.markerLabelTranslations(),
                    label, values, ""
            );
            Integer rgb = resolveRgb(island);
            ColorRgba line = new ColorRgba(rgb == null ? settings.lineColor().rgb() : rgb, settings.lineColor().opacity());
            ColorRgba fill = new ColorRgba(rgb == null ? settings.fillColor().rgb() : rgb, settings.fillColor().opacity());
            Footprint footprint = new Footprint(List.of(
                    new Point(island.minX(), island.minZ()),
                    new Point(island.minX(), island.maxZ()),
                    new Point(island.maxX(), island.maxZ()),
                    new Point(island.maxX(), island.minZ())
            ), List.of());
            var ref = new ReferencePoint(island.centerX(), island.centerY(), island.centerZ());
            var area = new AreaMarkerData(
                    island.id(), label, detail, multiLocale, List.of(footprint),
                    line, settings.lineWidth(), fill, settings.heightMode(),
                    settings.yLevel(), settings.heightOffset(), settings.depthTest(),
                    true, List.of(ref)
            );
            areasByWorld.computeIfAbsent(island.world(), ignored -> new LinkedHashMap<>()).put(area.id(), area);

            if (settings.centerIconEnabled()) {
                double iconY = switch (settings.heightMode()) {
                    case FIXED -> settings.yLevel() + settings.heightOffset();
                    case SPAWN, EXTRUDE -> island.centerY() + settings.heightOffset();
                };
                String pointId = island.id() + "." + ICON_KEY + ".0";
                var point = new PointMarkerData(
                        pointId, island.centerX(), iconY, island.centerZ(),
                        iconSpec, label, detail, multiLocale, 0.0, 0.0, false
                );
                pointsByWorld.computeIfAbsent(island.world(), ignored -> new LinkedHashMap<>()).put(pointId, point);
            }
        }
        Map<WorldRef, Map<String, RenderedLayer>> result = new HashMap<>();
        areasByWorld.forEach((world, areas) -> {
            Map<String, PointMarkerData> points = pointsByWorld.getOrDefault(world, Map.of());
            result.put(world, Map.of(LAYER_ID, new RenderedLayer(descriptor, areas, points)));
        });
        previous = ordered;
        previousResult = Map.copyOf(result);
        return previousResult;
    }

    private @Nullable Integer resolveRgb(SkyBlockIslandSnapshot island) {
        return switch (settings.colorSource()) {
            case FIXED -> null;
            case ISLAND -> ColorUtil.ownerColor(island.id());
            case OWNER -> ColorUtil.ownerColor(island.owner());
        };
    }

    private Map<String, String> buildValues(SkyBlockIslandSnapshot island) {
        List<String> members = island.members();
        int limit = settings.memberListLimit();
        String membersText;
        if (limit > 0 && members.size() > limit) {
            membersText = String.join(", ", members.subList(0, limit)) + " (+" + (members.size() - limit) + ")";
        } else {
            membersText = String.join(", ", members);
        }
        return Map.ofEntries(
                Map.entry("id", island.id()),
                Map.entry("name", island.name()),
                Map.entry("owner", island.owner()),
                Map.entry("members", membersText),
                Map.entry("member-count", Integer.toString(members.size())),
                Map.entry("level", island.level() != null ? island.level() : ""),
                Map.entry("worth", island.worth() != null ? island.worth() : ""),
                Map.entry("provider", island.provider()),
                Map.entry("world", island.world().name())
        );
    }
}
