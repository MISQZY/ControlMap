package org.misqzy.controlmap.source.griefprevention;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.core.module.LocalizationBundle;

class GriefPreventionModuleTest {
    @TempDir
    Path tempDir;

    private static final LocalizationBundle STUB_LOC = new LocalizationBundle() {
        @Override public String activeLocale() { return "en"; }
        @Override public Optional<String> findText(String key) { return Optional.empty(); }
        @Override public String text(String key, String fallback) { return fallback; }
        @Override public Map<String, String> translations(String key) { return Map.of(); }
        @Override public Map<String, String> section(String path) { return Map.of(); }
        @Override public Map<String, Map<String, String>> sectionTranslations(String path) { return Map.of(); }
    };

    @Test
    void capturesReflectiveClaimsAndRendersPlayerAndAdminLayers() throws Exception {
        Files.writeString(tempDir.resolve("config.yaml"), """
                config-version: 1
                show-admin-claims: true
                show-subclaims: false
                min-claim-area: 100
                """);
        var settings = GriefPreventionSettings.load(tempDir, STUB_LOC, Set.of("world_the_end"));
        var renderer = new GriefPreventionFrameRenderer(settings);
        assertEquals(2, renderer.declaredLayers().size());

        UUID worldId = UUID.randomUUID();
        World worldProxy = (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getUID" -> worldId;
                    case "getName" -> "world";
                    default -> null;
                });

        Object fakeClaim = new Object() {
            public boolean inDataStore = true;
            public List<Object> children = List.of(new Object(), new Object());
            public Location getLesserBoundaryCorner() { return new Location(worldProxy, 0, 64, 0); }
            public Location getGreaterBoundaryCorner() { return new Location(worldProxy, 19, 64, 9); }
            public boolean isAdminClaim() { return false; }
            public String getOwnerName() { return "Alice"; }
            public Long getID() { return 42L; }
        };
        var captured = GriefPreventionSourceBackend.captureClaim(fakeClaim, false);
        assertNotNull(captured);
        assertEquals("gp-42", captured.id());
        assertEquals("Alice", captured.owner());
        assertEquals(20.0, captured.maxX());
        assertEquals(10.0, captured.maxZ());
        assertEquals(200, captured.area());
        assertEquals(2, captured.subclaimCount());

        var worldRef = new WorldRef(worldId, "world");
        var adminClaim = new GriefPreventionClaimSnapshot("gp-1", worldRef, "Administrator", true, false,
                100, 100, 120, 120, 70, 400, 0);
        var tinyClaim = new GriefPreventionClaimSnapshot("gp-2", worldRef, "Bob", false, false,
                50, 50, 55, 55, 64, 25, 0);
        var subclaim = new GriefPreventionClaimSnapshot("gp-sub-3", worldRef, "Alice", false, true,
                0, 0, 15, 15, 64, 225, 0);

        var rendered = renderer.render(List.of(captured, adminClaim, tinyClaim, subclaim));
        var worldLayers = rendered.get(worldRef);
        assertNotNull(worldLayers);

        var playerLayer = worldLayers.get(GriefPreventionFrameRenderer.CLAIMS_LAYER_ID);
        assertNotNull(playerLayer);
        assertEquals(1, playerLayer.areas().size());
        var playerArea = playerLayer.areas().get("gp-42");
        assertNotNull(playerArea);
        assertEquals("Alice", playerArea.label());
        assertTrue(playerArea.detailHtml().contains("200"));
        assertTrue(playerArea.detailHtml().contains("Subclaims: 2"));

        var adminLayer = worldLayers.get(GriefPreventionFrameRenderer.ADMIN_CLAIMS_LAYER_ID);
        assertNotNull(adminLayer);
        assertEquals(1, adminLayer.areas().size());
        assertFalse(playerLayer.areas().containsKey("gp-2")); // filtered by min-claim-area
        assertFalse(playerLayer.areas().containsKey("gp-sub-3")); // filtered by show-subclaims: false

        // Cache hits regardless of input order.
        assertSame(rendered, renderer.render(List.of(subclaim, tinyClaim, adminClaim, captured)));
    }
}
