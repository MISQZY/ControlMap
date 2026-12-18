package org.misqzy.controlmap.source.towny.integration;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.palmergames.bukkit.towny.object.Town;
import org.jspecify.annotations.Nullable;

record FlagWarBridge(Method isUnderAttack, Method getCellsUnderAttack, Method getAllCellsUnderAttack) {
    static @Nullable FlagWarBridge open(Logger logger) {
        try {
            Class<?> api = Class.forName("io.github.townyadvanced.flagwar.FlagWarAPI");
            return new FlagWarBridge(
                    api.getMethod("isUnderAttack", Town.class),
                    api.getMethod("getCellsUnderAttack", Town.class),
                    api.getMethod("getCellsUnderAttack"));
        } catch (ReflectiveOperationException exception) {
            logger.log(Level.WARNING, "Could not bind FlagWar API", exception);
            return null;
        }
    }

    boolean hasAnyFlags() throws ReflectiveOperationException {
        Object raw = getAllCellsUnderAttack.invoke(null);
        return raw instanceof Collection<?> collection && !collection.isEmpty();
    }

    int activeFlags(Town town) throws ReflectiveOperationException {
        if (!Boolean.TRUE.equals(isUnderAttack.invoke(null, town))) {
            return 0;
        }
        Object raw = getCellsUnderAttack.invoke(null, town);
        return raw instanceof Collection<?> collection ? collection.size() : 1;
    }
}
