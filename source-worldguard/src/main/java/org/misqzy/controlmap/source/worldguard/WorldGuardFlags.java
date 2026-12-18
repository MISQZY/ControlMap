package org.misqzy.controlmap.source.worldguard;

import java.util.logging.Level;
import java.util.logging.Logger;

import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.flags.Flag;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.flags.StringFlag;
import com.sk89q.worldguard.protection.flags.registry.FlagConflictException;
import com.sk89q.worldguard.protection.flags.registry.FlagRegistry;

/**
 * Registers custom WorldGuard region flags during plugin {@code onLoad} so administrators
 * can control map visibility, color, and label per region via {@code /rg flag}.
 */
final class WorldGuardFlags {
    static final String HIDDEN_FLAG = "controlmap-hidden";
    static final String COLOR_FLAG = "controlmap-color";
    static final String LABEL_FLAG = "controlmap-label";

    private WorldGuardFlags() {}

    static void register(Logger logger) {
        FlagRegistry registry = WorldGuard.getInstance().getFlagRegistry();
        registerFlag(registry, new StateFlag(HIDDEN_FLAG, false), StateFlag.class, logger);
        registerFlag(registry, new StringFlag(COLOR_FLAG), StringFlag.class, logger);
        registerFlag(registry, new StringFlag(LABEL_FLAG), StringFlag.class, logger);
    }

    private static <T extends Flag<?>> void registerFlag(FlagRegistry registry, T flag,
                                                         Class<T> expectedType, Logger logger) {
        try {
            registry.register(flag);
        } catch (FlagConflictException conflict) {
            Flag<?> existing = registry.get(flag.getName());
            if (!expectedType.isInstance(existing)) {
                logger.log(Level.WARNING, "WorldGuard flag '" + flag.getName()
                        + "' conflicts with an incompatible flag type");
            }
        } catch (IllegalStateException locked) {
            // FlagRegistry already locked (e.g. dynamic reload after WorldGuard enabled).
            logger.log(Level.FINE, "WorldGuard FlagRegistry already locked while registering '" + flag.getName() + "'");
        }
    }
}
