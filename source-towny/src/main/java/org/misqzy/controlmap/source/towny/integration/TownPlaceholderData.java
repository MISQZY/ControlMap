package org.misqzy.controlmap.source.towny.integration;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class TownPlaceholderData {
    private final ConcurrentHashMap<UUID, Values> residents = new ConcurrentHashMap<>();

    public Values get(UUID resident) {
        return residents.getOrDefault(resident, Values.EMPTY);
    }

    public void replaceAll(Map<UUID, Values> next) {
        residents.keySet().retainAll(next.keySet());
        residents.putAll(next);
    }

    public void remove(UUID id, Values expected) {
        residents.remove(id, expected);
    }

    public void put(UUID id, Values values) {
        residents.put(id, values);
    }

    public record Values(String town, String nation, String mayor, String king,
                         int residentCount, int claimedPlots, int enemiesCount,
                         int townLevel, String townType, boolean underAttack) {
        private static final Values EMPTY = new Values("", "", "", "", 0, 0, 0, 0, "", false);

        public Values(String town, String nation, String mayor, String king,
                      int residentCount, int claimedPlots, int enemiesCount,
                      int townLevel, String townType) {
            this(town, nation, mayor, king, residentCount, claimedPlots, enemiesCount, townLevel, townType, false);
        }

        public Values(String town, String nation, String mayor, String king,
                      int residentCount, int claimedPlots, int enemiesCount) {
            this(town, nation, mayor, king, residentCount, claimedPlots, enemiesCount, 0, "", false);
        }

        public boolean atWar() {
            return enemiesCount > 0 || underAttack;
        }
    }
}
