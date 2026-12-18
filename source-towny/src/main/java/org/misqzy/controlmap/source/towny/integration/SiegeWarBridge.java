package org.misqzy.controlmap.source.towny.integration;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.palmergames.bukkit.towny.object.Town;
import org.bukkit.Location;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.source.towny.integration.WarIntegrations.SiegeFlag;
import org.misqzy.controlmap.source.towny.integration.WarIntegrations.SiegeInfo;

record SiegeWarBridge(Method getSieges, Method getTown, Method getStatus, Method isActive,
                      @Nullable Method getStatusName, Method getAttackerName, Method getDefenderName,
                      Method getAttackerPoints, Method getDefenderPoints,
                      @Nullable Method getSessionsCompleted, @Nullable Method getSessionsTotal,
                      @Nullable Method getTimeRemaining, @Nullable Method getFlagLocation) {
    static @Nullable SiegeWarBridge open(Logger logger) {
        try {
            Class<?> controller = Class.forName("com.gmail.goosius.siegewar.SiegeController");
            Class<?> siege = Class.forName("com.gmail.goosius.siegewar.objects.Siege");
            Class<?> status = Class.forName("com.gmail.goosius.siegewar.enums.SiegeStatus");
            return new SiegeWarBridge(
                    controller.getMethod("getSieges"),
                    siege.getMethod("getTown"),
                    siege.getMethod("getStatus"),
                    status.getMethod("isActive"),
                    optionalMethod(status, "getName"),
                    siege.getMethod("getAttackerName"),
                    siege.getMethod("getDefenderName"),
                    siege.getMethod("getAttackerBattlePoints"),
                    siege.getMethod("getDefenderBattlePoints"),
                    optionalMethod(siege, "getNumBattleSessionsCompleted"),
                    optionalClassMethod("com.gmail.goosius.siegewar.settings.SiegeWarSettings",
                            "getSiegeDurationBattleSessions"),
                    optionalMethod(siege, "getFormattedBattleTimeRemaining"),
                    optionalMethod(siege, "getFlagLocation"));
        } catch (ReflectiveOperationException exception) {
            logger.log(Level.WARNING, "Could not bind SiegeWar API", exception);
            return null;
        }
    }

    private static @Nullable Method optionalMethod(Class<?> type, String name) {
        try {
            return type.getMethod(name);
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    private static @Nullable Method optionalClassMethod(String className, String name) {
        try {
            return Class.forName(className).getMethod(name);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    Map<UUID, SiegeInfo> readActiveSieges() throws ReflectiveOperationException {
        Object raw = getSieges.invoke(null);
        if (!(raw instanceof Collection<?> list) || list.isEmpty()) {
            return Map.of();
        }
        int sessionsTotal = invokeInt(getSessionsTotal, null);
        Map<UUID, SiegeInfo> active = new HashMap<>();
        for (Object item : list) {
            if (item == null) {
                continue;
            }
            Object status = getStatus.invoke(item);
            if (status == null || !Boolean.TRUE.equals(isActive.invoke(status))) {
                continue;
            }
            Object townObj = getTown.invoke(item);
            if (townObj instanceof Town town) {
                String attacker = invokeString(getAttackerName, item);
                String defender = invokeString(getDefenderName, item);
                int attackerPoints = invokeInt(getAttackerPoints, item);
                int defenderPoints = invokeInt(getDefenderPoints, item);
                String statusName = invokeString(getStatusName, status);
                int sessionsCompleted = invokeInt(getSessionsCompleted, item);
                String timeRemaining = invokeString(getTimeRemaining, item);
                SiegeFlag flag = readFlagLocation(item);
                active.put(town.getUUID(), new SiegeInfo(attacker, defender, attackerPoints, defenderPoints,
                        statusName, sessionsCompleted, sessionsTotal, timeRemaining, flag));
            }
        }
        return active;
    }

    private static int invokeInt(@Nullable Method method, @Nullable Object target) throws ReflectiveOperationException {
        return method != null && method.invoke(target) instanceof Number number ? number.intValue() : 0;
    }

    private static String invokeString(@Nullable Method method, @Nullable Object target) throws ReflectiveOperationException {
        return method == null ? "" : Objects.toString(method.invoke(target), "");
    }

    private @Nullable SiegeFlag readFlagLocation(Object item) throws ReflectiveOperationException {
        if (getFlagLocation == null) {
            return null;
        }
        Object locObj = getFlagLocation.invoke(item);
        if (locObj instanceof Location loc && loc.isWorldLoaded() && loc.getWorld() != null) {
            var world = loc.getWorld();
            return new SiegeFlag(new WorldRef(world.getUID(), world.getName()), loc.getX(), loc.getY(), loc.getZ());
        }
        return null;
    }
}
