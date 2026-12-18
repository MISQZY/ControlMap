package org.misqzy.controlmap.source.towny.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.misqzy.controlmap.core.geometry.Cell;
import org.misqzy.controlmap.core.model.ColorRgba;
import org.misqzy.controlmap.core.model.HeightMode;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.source.towny.config.TownySettings;
import org.misqzy.controlmap.source.towny.config.TownySettings.ColorSource;
import org.misqzy.controlmap.source.towny.config.TownySettings.LayerStyle;
import org.misqzy.controlmap.source.towny.config.TownySettings.PointStyle;
import org.misqzy.controlmap.source.towny.model.TownyLayer;
import org.misqzy.controlmap.source.towny.model.TownySnapshot;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Nation;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Plot;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Spawn;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.SpawnType;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Town;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.TownDetails;

class TownyFrameRendererTest {
    @Test
    void selectsIconsByPriorityIncludingTownSizeLevelsAndFallbacks() {
        var world = new WorldRef(UUID.randomUUID(), "world");
        UUID settlementId = UUID.randomUUID();
        UUID cityId = UUID.randomUUID();
        UUID numericLevelId = UUID.randomUUID();
        UUID capitalId = UUID.randomUUID();
        UUID warId = UUID.randomUUID();
        UUID ruinedId = UUID.randomUUID();

        var style = new LayerStyle("Towns", false, 10, 10, HeightMode.FIXED, 64, 0, false,
                new ColorRgba(0xFFFFFF, 1), 2, new ColorRgba(0xFFFFFF, 0.2f), "{town}",
                "<b>{town}</b><br>Type: {town-type} (L{town-level})", Map.of(), ColorSource.FIXED);
        var settings = TownySettings.builder()
                .residentListLimit(10)
                .layers(Map.of(TownyLayer.TOWNS, style))
                .spawnPoints(Map.of(
                        SpawnType.TOWN, new PointStyle("control-map/town-spawn.png", 16, 29, "Town · {town}", Map.of()),
                        SpawnType.CAPITAL, new PointStyle("control-map/capital.png", 16, 29, "Capital · {town}", Map.of()),
                        SpawnType.WAR, new PointStyle("control-map/war.png", 16, 29, "War · {town}", Map.of()),
                        SpawnType.RUINED, new PointStyle("control-map/ruined.png", 16, 29, "Ruined · {town}", Map.of())
                ))
                .townLevelPoints(Map.of(
                        "city", new PointStyle("control-map/city.png", 16, 32, 24, 24, "City · {town}", Map.of()),
                        "3", new PointStyle("control-map/village.png", 16, 29, "Village · {town}", Map.of())
                ))
                .build();

        var renderer = new TownyFrameRenderer(settings);
        assertTrue(renderer.declaredIcons().containsKey("town-level-city"));
        assertTrue(renderer.declaredIcons().containsKey("town-level-3"));

        var capitalDetails = new TownDetails("", "", "", "", List.of(), List.of(),
                true, false, false, false, false, false, false);

        var settlement = Town.builder().id(settlementId).name("Tiny").townLevel(1).townType("Settlement")
                .plots(Set.of(new Plot(world, new Cell(0, 0), "default", null)))
                .spawns(List.of(new Spawn(world, 8, 64, 8, SpawnType.TOWN))).build();
        var city = Town.builder().id(cityId).name("Metros").townLevel(6).townType("City")
                .plots(Set.of(new Plot(world, new Cell(2, 0), "default", null)))
                .spawns(List.of(new Spawn(world, 40, 64, 8, SpawnType.TOWN))).build();
        var byNumber = Town.builder().id(numericLevelId).name("Oakwood").townLevel(3).townType("CustomTier")
                .plots(Set.of(new Plot(world, new Cell(4, 0), "default", null)))
                .spawns(List.of(new Spawn(world, 72, 64, 8, SpawnType.TOWN))).build();
        var capital = Town.builder().id(capitalId).name("Crown").townLevel(6).townType("City").details(capitalDetails)
                .plots(Set.of(new Plot(world, new Cell(6, 0), "default", null)))
                .spawns(List.of(new Spawn(world, 104, 64, 8, SpawnType.TOWN))).build();
        var warring = Town.builder().id(warId).name("Frontline").townLevel(6).townType("City").details(capitalDetails)
                .underAttack(true).warStatus("Siege")
                .plots(Set.of(new Plot(world, new Cell(8, 0), "default", null)))
                .spawns(List.of(new Spawn(world, 136, 64, 8, SpawnType.TOWN))).build();
        var ruined = Town.builder().id(ruinedId).name("Ashes").townLevel(6).townType("City").details(capitalDetails)
                .ruined(true).underAttack(true).warStatus("War")
                .plots(Set.of(new Plot(world, new Cell(10, 0), "default", null)))
                .spawns(List.of(new Spawn(world, 168, 64, 8, SpawnType.TOWN))).build();

        var snapshot = new TownySnapshot(16, Map.of(
                settlementId, settlement, cityId, city, numericLevelId, byNumber,
                capitalId, capital, warId, warring, ruinedId, ruined));
        var rendered = renderer.render(snapshot);
        var layer = rendered.get(world).get(TownyLayer.TOWNS.layerId());
        assertNotNull(layer);

        // Fallback to town-spawn when town level has no configured icon.
        var settlementPoint = layer.points().get(settlementId + ".town-spawn.0");
        assertNotNull(settlementPoint);
        assertEquals("control-map/town-spawn.png", settlementPoint.icon().path());

        // Matched by Towny level name ("City").
        var cityPoint = layer.points().get(cityId + ".town-level-city.0");
        assertNotNull(cityPoint);
        assertEquals("control-map/city.png", cityPoint.icon().path());
        assertEquals(24, cityPoint.icon().width());
        assertEquals("City · Metros", cityPoint.label());
        assertEquals("<b>Metros</b><br>Type: City (L6)", layer.areas().get(cityId.toString()).detailHtml());

        // Matched by numeric Towny level ("3") — key matches declaredIcons() ("town-level-3").
        var numberPoint = layer.points().get(numericLevelId + ".town-level-3.0");
        assertNotNull(numberPoint);
        assertEquals("town-level-3", numberPoint.icon().key());
        assertEquals("control-map/village.png", numberPoint.icon().path());

        // Priority: capital beats town-level; war beats capital; ruined beats war.
        assertEquals("control-map/capital.png", layer.points().get(capitalId + ".capital-spawn.0").icon().path());
        assertEquals("control-map/war.png", layer.points().get(warId + ".war-spawn.0").icon().path());
        assertEquals("control-map/ruined.png", layer.points().get(ruinedId + ".ruined-spawn.0").icon().path());

        // Cached reference reuse on identical snapshot.
        assertSame(rendered, renderer.render(snapshot));
    }

    @Test
    void appliesConfigurableTownAndNationNameReplacementsIndependently() {
        var world = new WorldRef(UUID.randomUUID(), "world");
        UUID townId = UUID.randomUUID();
        var style = new LayerStyle("Towns", false, 10, 10, HeightMode.FIXED, 64, 0, false,
                new ColorRgba(0xFFFFFF, 1), 2, new ColorRgba(0xFFFFFF, 0.2f), "{town}",
                "<b>{town}</b> | {nation} | {enemies}", Map.of(), ColorSource.FIXED);
        var nationStyle = new LayerStyle("Nations", false, 10, 10, HeightMode.FIXED, 64, 0, false,
                new ColorRgba(0xFFFFFF, 1), 2, new ColorRgba(0xFFFFFF, 0.2f), "{nation}",
                "<b>{nation}</b> | {enemies}", Map.of(), ColorSource.FIXED);
        var settings = TownySettings.builder()
                .townNameReplacements(List.of(new TownySettings.NameReplacement("_", " ")))
                .nationNameReplacements(List.of(new TownySettings.NameReplacement("_", " "),
                        new TownySettings.NameReplacement("Нация ", "")))
                .layers(Map.of(TownyLayer.TOWNS, style, TownyLayer.NATIONS, nationStyle))
                .build();

        var nation = new Nation(UUID.randomUUID(), "Нация_Тест_1", "King", null, null, false, List.of("Нация_Враг_2"));
        var town = Town.builder().id(townId).name("Город_Тест_1").nation(nation)
                .plots(Set.of(new Plot(world, new Cell(0, 0), "default", null)))
                .build();
        var renderer = new TownyFrameRenderer(settings);
        var rendered = renderer.render(new TownySnapshot(16, Map.of(townId, town)));

        var townArea = rendered.get(world).get(TownyLayer.TOWNS.layerId()).areas().get(townId.toString());
        assertEquals("Город Тест 1", townArea.label());
        assertEquals("<b>Город Тест 1</b> | Тест 1 | Враг 2", townArea.detailHtml());

        var nationArea = rendered.get(world).get(TownyLayer.NATIONS.layerId()).areas().values().iterator().next();
        assertEquals("Тест 1", nationArea.label());
        assertEquals("<b>Тест 1</b> | Враг 2", nationArea.detailHtml());
    }

    @Test
    void territorySourcePreservesTerritoriesAcrossPlaceholderOnlyCapturesAndAvoidsDoubleFormatting() {
        var world = new WorldRef(UUID.randomUUID(), "world");
        UUID townId = UUID.randomUUID();
        UUID residentId = UUID.randomUUID();
        var placeholders = new org.misqzy.controlmap.source.towny.integration.TownPlaceholderData();
        var source = new org.misqzy.controlmap.source.towny.capture.TownyTerritorySource(
                placeholders,
                name -> "[Town] " + name,
                name -> "[Nation] " + name,
                Set.of("ignored"),
                Set.of(),
                org.misqzy.controlmap.source.towny.integration.WarIntegrations.disabled(),
                true, 0, 0);

        var plot = new Plot(world, new Cell(0, 0), "default", null);
        var townWithPlots = new org.misqzy.controlmap.source.towny.capture.TownyCaptureSession.TownData(
                townId, "Alpha", "Mayor", "", false, false, false, "", 1, "Settlement",
                1, 1, List.of("Mayor"), List.of(residentId), List.of(plot), List.of(), null, null, null, TownDetails.EMPTY);
        var initial = source.prepare(new org.misqzy.controlmap.source.towny.capture.TownyCaptureSession.Captured(
                16, true, true, Set.of(), List.of(townWithPlots)));
        assertNotNull(initial.snapshot());
        // Raw name preserved in snapshot (no double formatting when passed to TownyFrameRenderer).
        assertEquals("Alpha", initial.snapshot().towns().get(townId).name());
        // Placeholder gets formatted once.
        assertEquals("[Town] Alpha", placeholders.get(residentId).town());

        // Placeholder-only delta capture (includeTerritories=false, plots=empty) marks territories stale without wiping cache.
        var papiOnly = new org.misqzy.controlmap.source.towny.capture.TownyCaptureSession.TownData(
                townId, "Alpha", "Mayor", "", false, false, false, "", 1, "Settlement",
                2, 1, List.of(), List.of(residentId), List.of(), List.of(), null, null, null, TownDetails.EMPTY);
        source.prepare(new org.misqzy.controlmap.source.towny.capture.TownyCaptureSession.Captured(
                16, false, false, Set.of(townId), List.of(papiOnly)));
        assertTrue(source.consumeTerritoriesStale());
        assertEquals(2, placeholders.get(residentId).residentCount());

        // Next map capture still retains previously cached town territory even if another town changed.
        var afterReturn = source.prepare(new org.misqzy.controlmap.source.towny.capture.TownyCaptureSession.Captured(
                16, true, false, Set.of(), List.of()));
        assertNotNull(afterReturn.snapshot());
        assertTrue(afterReturn.snapshot().towns().containsKey(townId));
    }
}
