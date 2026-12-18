package org.misqzy.controlmap.source.griefprevention;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.misqzy.controlmap.core.geometry.Footprint;
import org.misqzy.controlmap.core.geometry.Footprint.Point;
import org.misqzy.controlmap.core.model.AreaMarkerData;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.model.ReferencePoint;
import org.misqzy.controlmap.core.model.RenderedLayer;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.util.ColorUtil;
import org.misqzy.controlmap.core.util.PopupTemplateRenderer;
import org.misqzy.controlmap.source.griefprevention.GriefPreventionSettings.ColorSource;
import org.misqzy.controlmap.source.griefprevention.GriefPreventionSettings.LayerStyle;

public final class GriefPreventionFrameRenderer {
    public static final String SOURCE_ID = "griefprevention";
    public static final String CLAIMS_LAYER_ID = "griefprevention.claims";
    public static final String ADMIN_CLAIMS_LAYER_ID = "griefprevention.admin-claims";

    private final GriefPreventionSettings settings;
    private final PopupTemplateRenderer templates = new PopupTemplateRenderer();
    private final LayerDescriptor claimsDescriptor;
    private final LayerDescriptor adminDescriptor;
    private List<GriefPreventionClaimSnapshot> previous = List.of();
    private Map<WorldRef, Map<String, RenderedLayer>> previousResult = Map.of();

    public GriefPreventionFrameRenderer(GriefPreventionSettings settings) {
        this.settings = settings;
        LayerStyle player = settings.playerClaims();
        this.claimsDescriptor = new LayerDescriptor(
                CLAIMS_LAYER_ID, SOURCE_ID, "griefprevention", player.name(),
                player.hiddenByDefault(), player.sorting(), player.renderOrder(),
                player.nameTranslations()
        );
        LayerStyle admin = settings.adminClaims();
        this.adminDescriptor = new LayerDescriptor(
                ADMIN_CLAIMS_LAYER_ID, SOURCE_ID, "griefprevention", admin.name(),
                admin.hiddenByDefault(), admin.sorting(), admin.renderOrder(),
                admin.nameTranslations()
        );
    }

    public List<LayerDescriptor> declaredLayers() {
        return settings.showAdminClaims()
                ? List.of(claimsDescriptor, adminDescriptor)
                : List.of(claimsDescriptor);
    }

    public Map<String, IconSpec> declaredIcons() {
        return Map.of();
    }

    public Map<WorldRef, Map<String, RenderedLayer>> render(List<GriefPreventionClaimSnapshot> claims) {
        List<GriefPreventionClaimSnapshot> ordered = claims.stream()
                .sorted(Comparator.comparing(GriefPreventionClaimSnapshot::id))
                .toList();
        if (ordered.equals(previous)) {
            return previousResult;
        }
        Map<WorldRef, Map<String, AreaMarkerData>> playerAreasByWorld = new HashMap<>();
        Map<WorldRef, Map<String, AreaMarkerData>> adminAreasByWorld = new HashMap<>();

        for (GriefPreventionClaimSnapshot claim : ordered) {
            if (settings.isWorldIgnored(claim.world().name())) {
                continue;
            }
            if (claim.adminClaim() && !settings.showAdminClaims()) {
                continue;
            }
            if (claim.subclaim() && !settings.showSubclaims()) {
                continue;
            }
            if (settings.minClaimArea() > 0 && claim.area() < settings.minClaimArea()) {
                continue;
            }
            if (claim.maxX() <= claim.minX() || claim.maxZ() <= claim.minZ()) {
                continue;
            }
            LayerStyle style = claim.adminClaim() ? settings.adminClaims() : settings.playerClaims();
            Map<String, String> values = buildValues(claim);
            String label = templates.expand(style.markerLabel(), values, false);
            String detail = templates.expand(style.popup(), values, true);
            String multiLocale = templates.multiLocaleDetail(
                    style.popup(), style.popupTranslations(),
                    style.markerLabel(), style.markerLabelTranslations(),
                    label, values, ""
            );
            Integer ownerRgb = style.colorSource() == ColorSource.OWNER
                    ? ColorUtil.ownerColor(claim.owner())
                    : null;
            ColorRgba line = new ColorRgba(ownerRgb != null ? ownerRgb : style.lineColor().rgb(), style.lineColor().opacity());
            ColorRgba fill = new ColorRgba(ownerRgb != null ? ownerRgb : style.fillColor().rgb(), style.fillColor().opacity());
            Footprint footprint = new Footprint(List.of(
                    new Point(claim.minX(), claim.minZ()),
                    new Point(claim.minX(), claim.maxZ()),
                    new Point(claim.maxX(), claim.maxZ()),
                    new Point(claim.maxX(), claim.minZ())
            ), List.of());
            var ref = new ReferencePoint(
                    (claim.minX() + claim.maxX()) * 0.5,
                    claim.referenceY(),
                    (claim.minZ() + claim.maxZ()) * 0.5
            );
            var area = new AreaMarkerData(
                    claim.id(), label, detail, multiLocale, List.of(footprint),
                    line, style.lineWidth(), fill, style.heightMode(),
                    style.yLevel(), style.heightOffset(), style.depthTest(),
                    true, List.of(ref)
            );
            var target = claim.adminClaim() ? adminAreasByWorld : playerAreasByWorld;
            target.computeIfAbsent(claim.world(), ignored -> new LinkedHashMap<>()).put(area.id(), area);
        }

        Map<WorldRef, Map<String, RenderedLayer>> result = new HashMap<>();
        playerAreasByWorld.forEach((world, areas) -> result
                .computeIfAbsent(world, ignored -> new LinkedHashMap<>())
                .put(CLAIMS_LAYER_ID, new RenderedLayer(claimsDescriptor, areas, Map.of())));
        adminAreasByWorld.forEach((world, areas) -> result
                .computeIfAbsent(world, ignored -> new LinkedHashMap<>())
                .put(ADMIN_CLAIMS_LAYER_ID, new RenderedLayer(adminDescriptor, areas, Map.of())));

        Map<WorldRef, Map<String, RenderedLayer>> immutable = new HashMap<>();
        result.forEach((world, layers) -> immutable.put(world, Map.copyOf(layers)));
        previous = ordered;
        previousResult = Map.copyOf(immutable);
        return previousResult;
    }

    private static Map<String, String> buildValues(GriefPreventionClaimSnapshot claim) {
        long width = Math.round(claim.maxX() - claim.minX());
        long length = Math.round(claim.maxZ() - claim.minZ());
        return Map.ofEntries(
                Map.entry("id", claim.id()),
                Map.entry("owner", claim.owner()),
                Map.entry("area", Integer.toString(claim.area())),
                Map.entry("width", Long.toString(width)),
                Map.entry("length", Long.toString(length)),
                Map.entry("subclaims", claim.subclaimCount() > 0 ? Integer.toString(claim.subclaimCount()) : ""),
                Map.entry("world", claim.world().name()),
                Map.entry("min-x", Long.toString(Math.round(claim.minX()))),
                Map.entry("max-x", Long.toString(Math.round(claim.maxX()))),
                Map.entry("min-z", Long.toString(Math.round(claim.minZ()))),
                Map.entry("max-z", Long.toString(Math.round(claim.maxZ())))
        );
    }
}
