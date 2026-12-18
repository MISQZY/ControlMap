package org.misqzy.controlmap.source.poi;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;

/**
 * Zero-dependency reflective protection checker for WorldGuard, Towny, and GriefPrevention.
 * Fails open when a protection plugin is not installed or its API version does not match.
 */
final class PoiProtectionBridge {
    private PoiProtectionBridge() {}

    static boolean canBuild(Player player, Location location) {
        if (location.getWorld() == null) {
            return false;
        }
        return checkWorldGuard(player, location)
                && checkTowny(player, location)
                && checkGriefPrevention(player, location);
    }

    private static boolean checkWorldGuard(Player player, Location location) {
        if (!isPluginEnabled("WorldGuard")) {
            return true;
        }
        try {
            Class<?> wgClass = Class.forName("com.sk89q.worldguard.WorldGuard");
            Object wg = wgClass.getMethod("getInstance").invoke(null);
            Object platform = wg.getClass().getMethod("getPlatform").invoke(wg);
            Object container = platform.getClass().getMethod("getRegionContainer").invoke(platform);
            Object query = container.getClass().getMethod("createQuery").invoke(container);

            Class<?> adapterClass = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter");
            Object adaptedLoc = adapterClass.getMethod("adapt", Location.class).invoke(null, location);

            Class<?> wgPluginClass = Class.forName("com.sk89q.worldguard.bukkit.WorldGuardPlugin");
            Object wgPlugin = wgPluginClass.getMethod("inst").invoke(null);
            Object localPlayer = wgPluginClass.getMethod("wrapPlayer", Player.class).invoke(wgPlugin, player);

            Class<?> weLocationClass = Class.forName("com.sk89q.worldedit.util.Location");
            Class<?> localPlayerClass = Class.forName("com.sk89q.worldguard.LocalPlayer");
            Method testBuild = query.getClass().getMethod("testBuild", weLocationClass, localPlayerClass);
            Object allowed = testBuild.invoke(query, adaptedLoc, localPlayer);
            return !(allowed instanceof Boolean b) || b;
        } catch (Throwable ignored) {
            return true;
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean checkTowny(Player player, Location location) {
        if (!isPluginEnabled("Towny")) {
            return true;
        }
        try {
            Class<?> actionTypeClass = Class.forName("com.palmergames.bukkit.towny.object.TownyPermission$ActionType");
            Object buildAction = Enum.valueOf((Class<Enum>) actionTypeClass, "BUILD");
            Class<?> utilClass = Class.forName("com.palmergames.bukkit.towny.utils.PlayerCacheUtil");
            Method getCache = utilClass.getMethod("getCachePermission",
                    Player.class, Location.class, Material.class, actionTypeClass);
            Object allowed = getCache.invoke(null, player, location, Material.STONE, buildAction);
            return !(allowed instanceof Boolean b) || b;
        } catch (Throwable ignored) {
            return true;
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean checkGriefPrevention(Player player, Location location) {
        if (!isPluginEnabled("GriefPrevention")) {
            return true;
        }
        try {
            Class<?> gpClass = Class.forName("me.ryanhamshire.GriefPrevention.GriefPrevention");
            Field instanceField = gpClass.getField("instance");
            Object gp = instanceField.get(null);
            if (gp == null) {
                return true;
            }
            Object dataStore = gpClass.getField("dataStore").get(gp);
            if (dataStore == null) {
                return true;
            }
            Class<?> claimClass = Class.forName("me.ryanhamshire.GriefPrevention.Claim");
            Method getClaimAt = dataStore.getClass().getMethod("getClaimAt", Location.class, boolean.class, claimClass);
            Object claim = getClaimAt.invoke(dataStore, location, true, null);
            if (claim == null) {
                return true;
            }
            try {
                Class<?> permEnum = Class.forName("me.ryanhamshire.GriefPrevention.ClaimPermission");
                Object buildPerm = Enum.valueOf((Class<Enum>) permEnum, "Build");
                Method checkPerm = claimClass.getMethod("checkPermission", Player.class, permEnum, Event.class);
                Object denial = checkPerm.invoke(claim, player, buildPerm, null);
                return denial == null;
            } catch (NoSuchMethodException | ClassNotFoundException ignored) {
                Method allowBuild = claimClass.getMethod("allowBuild", Player.class, Material.class);
                Object denial = allowBuild.invoke(claim, player, Material.STONE);
                return denial == null;
            }
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static boolean isPluginEnabled(String name) {
        try {
            return Bukkit.getPluginManager().isPluginEnabled(name);
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }
}
