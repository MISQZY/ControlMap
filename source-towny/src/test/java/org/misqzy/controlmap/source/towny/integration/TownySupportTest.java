package org.misqzy.controlmap.source.towny.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.misqzy.controlmap.source.towny.capture.TownyChanges;

class TownySupportTest {
    @Test
    void drainsMarkedTownsAndFullRescanFlagsCleanly() {
        var changes = new TownyChanges();
        var initial = changes.drain(false);
        assertTrue(initial.full());

        assertTrue(changes.drain(false).empty());

        UUID townA = UUID.randomUUID();
        UUID townB = UUID.randomUUID();
        changes.markTown(townA);
        changes.markTown(townB);
        changes.markTown(null);

        var delta = changes.drain(false);
        assertFalse(delta.full());
        assertFalse(delta.empty());
        assertEquals(2, delta.towns().size());
        assertTrue(delta.towns().contains(townA));
        assertTrue(delta.towns().contains(townB));

        changes.requestFull();
        assertTrue(changes.drain(false).full());
    }

    @Test
    void storesAndReplacesTownPlaceholderDataIncludingTownLevelAndType() {
        var data = new TownPlaceholderData();
        UUID residentA = UUID.randomUUID();
        UUID residentB = UUID.randomUUID();

        assertEquals("", data.get(residentA).town());
        assertFalse(data.get(residentA).atWar());

        var valuesA = new TownPlaceholderData.Values("Alpha", "Empire", "MayorA", "KingA", 12, 40, 2, 6, "City");
        var valuesB = new TownPlaceholderData.Values("Beta", "", "MayorB", "", 3, 5, 0, 1, "Settlement");
        data.put(residentA, valuesA);
        data.put(residentB, valuesB);

        assertEquals("Alpha", data.get(residentA).town());
        assertEquals(6, data.get(residentA).townLevel());
        assertEquals("City", data.get(residentA).townType());
        assertTrue(data.get(residentA).atWar());
        assertFalse(data.get(residentB).atWar());

        data.replaceAll(Map.of(residentA, valuesA));
        assertEquals("Alpha", data.get(residentA).town());
        assertEquals("", data.get(residentB).town());

        data.remove(residentA, valuesA);
        assertEquals("", data.get(residentA).town());
    }

    @Test
    void formatsWarSummariesAndHandlesDisabledState() {
        assertFalse(WarIntegrations.disabled().isEnabled());
        assertFalse(WarIntegrations.disabled().hasActiveFlags());
        assertTrue(WarIntegrations.disabled().activeSiegesByTown().isEmpty());

        assertEquals("War", WarIntegrations.formatSummary(null, 0));
        assertEquals("FlagWar (3)", WarIntegrations.formatSummary(null, 3));
        var siege = new WarIntegrations.SiegeInfo("Red", "Blue", 120, 80, "In Progress", 2, 4, "15m", null);
        assertEquals("Siege: Red vs Blue (120:80) · In Progress · 2/4 · 15m",
                WarIntegrations.formatSummary(siege, 0));
    }
}
