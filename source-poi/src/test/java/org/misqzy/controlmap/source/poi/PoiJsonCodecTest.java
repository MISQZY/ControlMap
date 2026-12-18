package org.misqzy.controlmap.source.poi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.misqzy.controlmap.source.poi.config.PoiJsonCodec;
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.model.PoiRegistry;

class PoiJsonCodecTest {
    @Test
    void roundTripsMarkersWithEscapesUnicodeAndNullFields() {
        UUID owner = UUID.randomUUID();
        UUID world = UUID.randomUUID();
        var m1 = new PoiMarker(
                "statue-1", "statue", owner, "Alex", world, "world",
                12.5, 64.0, -30.25, "golden", "Hero \"Prime\"\nLine 2 \\ slash",
                "Monument & plaza", Map.of("ru", "Статуя «Героя»", "ja", "英雄像"), 1_700_000_000_000L
        );
        var m2 = new PoiMarker(
                "landmark-2", "landmark", owner, "Steve", world, "world_nether",
                -100.0, 128.0, 0.0, "default", null, null, Map.of(), 1_700_000_001_000L
        );

        String json = PoiJsonCodec.encode(List.of(m1, m2));
        PoiJsonCodec.ParseResult parsed = PoiJsonCodec.decode(json);
        assertEquals(0, parsed.invalidEntries());
        assertEquals(2, parsed.markers().size());

        PoiMarker restored1 = parsed.markers().stream().filter(m -> m.id().equals("statue-1")).findFirst().orElseThrow();
        assertEquals(m1.customName(), restored1.customName());
        assertEquals(m1.description(), restored1.description());
        assertEquals(m1.locales(), restored1.locales());
        assertEquals(-30.25, restored1.z());
        assertEquals(1_700_000_000_000L, restored1.createdAt());

        PoiMarker restored2 = parsed.markers().stream().filter(m -> m.id().equals("landmark-2")).findFirst().orElseThrow();
        assertNull(restored2.customName());
        assertNull(restored2.description());
        assertTrue(restored2.locales().isEmpty());
    }

    @Test
    void mergesImportedMarkersWithSkipAndReplaceModes() {
        UUID owner = UUID.randomUUID();
        UUID world = UUID.randomUUID();
        var existing = new PoiMarker("statue-1", "statue", owner, "Alex", world, "world",
                1, 64, 2, "default", "Old Name", null, Map.of(), 100L);
        var updated = new PoiMarker("statue-1", "statue", owner, "Alex", world, "world",
                10, 70, 20, "golden", "New Name", null, Map.of(), 200L);
        var added = new PoiMarker("statue-2", "statue", owner, "Alex", world, "world",
                30, 64, 40, "default", "Second", null, Map.of(), 300L);

        var registry = new PoiRegistry();
        registry.load(List.of(existing));

        var skipReport = registry.mergeAll(List.of(updated, added), false, 1);
        assertEquals(1, skipReport.imported());
        assertEquals(0, skipReport.replaced());
        assertEquals(2, skipReport.skipped()); // 1 duplicate + 1 invalid
        assertEquals("Old Name", registry.find("statue-1").orElseThrow().customName());
        assertTrue(registry.find("statue-2").isPresent());

        var replaceReport = registry.mergeAll(List.of(updated), true, 0);
        assertEquals(0, replaceReport.imported());
        assertEquals(1, replaceReport.replaced());
        assertEquals(0, replaceReport.skipped());
        assertEquals("New Name", registry.find("statue-1").orElseThrow().customName());
    }

    @Test
    void rejectsMalformedOrUnsupportedJsonAndSkipsInvalidEntries() {
        assertThrows(IllegalArgumentException.class, () -> PoiJsonCodec.decode(""));
        assertThrows(IllegalArgumentException.class, () -> PoiJsonCodec.decode("{broken"));
        assertThrows(IllegalArgumentException.class, () -> PoiJsonCodec.decode("{\"format\":\"other\",\"markers\":[]}"));
        assertThrows(IllegalArgumentException.class, () -> PoiJsonCodec.decode("{\"format\":\"controlmap-poi\"}"));

        UUID owner = UUID.randomUUID();
        UUID world = UUID.randomUUID();
        String mixed = """
                {
                  "format": "controlmap-poi",
                  "version": 1,
                  "markers": [
                    {"id": "../bad", "type": "statue", "ownerUuid": "%s", "worldUuid": "%s", "x": 1, "y": 2, "z": 3},
                    {"id": "statue-9", "type": "statue", "ownerUuid": "%s", "worldUuid": "%s", "x": 1.5, "y": 64, "z": -2.5}
                  ]
                }
                """.formatted(owner, world, owner, world);
        var result = PoiJsonCodec.decode(mixed);
        assertEquals(1, result.invalidEntries());
        assertEquals(1, result.markers().size());
        assertEquals("statue-9", result.markers().getFirst().id());

        // Windows editors (e.g. Notepad / PowerShell Set-Content) often prepend UTF-8 BOM.
        var withBom = PoiJsonCodec.decode("\uFEFF" + mixed);
        assertEquals(1, withBom.markers().size());
        assertEquals("statue-9", withBom.markers().getFirst().id());
    }
}
