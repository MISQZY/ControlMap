package org.misqzy.controlmap.source.towny.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.misqzy.controlmap.core.geometry.Cell;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.source.towny.model.TownyProjection.Area;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Nation;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Owner;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Plot;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Spawn;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.SpawnType;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Town;

class TownyProjectionTest {
    @Test
    void groupsLayersByWorldOwnerTypeAndMergesNationFootprints() {
        var world = new WorldRef(UUID.randomUUID(), "world");
        var otherWorld = new WorldRef(UUID.randomUUID(), "world_nether");
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        Owner alex = new Owner(UUID.randomUUID(), "Alex");
        var nationSpawn = new Spawn(otherWorld, 8, 64, 8, SpawnType.NATION);
        var nation = new Nation(UUID.randomUUID(), "Empire", "Rex", 0x112233, nationSpawn, false, List.of("Rivals"));
        var townA = Town.builder()
                .id(a).name("Alpha").mayor("Alex").residents(List.of("Alex", "Sam"))
                .nation(nation).nationMapColor(0x112233).townLevel(4).townType("Large Town")
                .plots(Set.of(
                        new Plot(world, new Cell(0, 0), "bank", alex, 250.0),
                        new Plot(world, new Cell(1, 0), "default", null)))
                .build();
        var townB = Town.builder()
                .id(b).name("Beta").nation(nation).nationMapColor(0x112233)
                .plots(Set.of(new Plot(world, new Cell(2, 0), "farm", null)))
                .build();

        var forSale = new TownyLayer("for-sale", TownyLayer.Kind.FOR_SALE);
        var atWar = new TownyLayer("at-war", TownyLayer.Kind.AT_WAR);
        var projection = new TownyProjection(
                Set.of(TownyLayer.TOWNS, TownyLayer.NATIONS, TownyLayer.RESIDENTS, TownyLayer.TARGET_PLOTS, forSale, atWar),
                Map.of(TownyLayer.TARGET_PLOTS, Set.of("bank", "farm"), forSale, Set.of(), atWar, Set.of()));

        var snapshot = new TownySnapshot(16, Map.of(a, townA, b, townB));
        var worlds = projection.project(snapshot);
        var areas = worlds.get(world);

        var combinedNation = area(areas, TownyLayer.NATIONS);
        assertEquals(1, combinedNation.footprints().size());
        assertEquals(4, combinedNation.footprints().getFirst().outline().size());
        assertEquals(3, combinedNation.plotCount());

        var townArea = areas.stream()
                .filter(item -> item.layer().equals(TownyLayer.TOWNS) && item.town().equals("Alpha"))
                .findFirst().orElseThrow();
        assertEquals(4, townArea.townLevel());
        assertEquals("Large Town", townArea.townType());

        var saleArea = area(areas, forSale);
        assertEquals(250.0, saleArea.price());
        assertEquals(2, areas.stream().filter(item -> item.layer().equals(atWar)).count());
        assertEquals(nationSpawn, area(worlds.get(otherWorld), TownyLayer.NATIONS).nationSpawn());
        assertSame(combinedNation, area(projection.project(snapshot).get(world), TownyLayer.NATIONS));
        assertTrue(projection.project(new TownySnapshot(16, Map.of())).isEmpty());
    }

    private static Area area(List<Area> areas, TownyLayer layer) {
        return areas.stream().filter(area -> area.layer().equals(layer)).findFirst().orElseThrow();
    }
}
