package org.misqzy.controlmap.source.poi;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.source.poi.config.PoiSettings;
import org.misqzy.controlmap.source.poi.model.PoiAction;
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.model.PoiType;

final class PoiPermissions {
    static final String ADMIN = "controlmap.poi.admin";
    static final String MANAGE_OTHERS = "controlmap.poi.manage.others";
    static final String BYPASS_LIMIT = "controlmap.poi.bypass.limit";
    static final String BYPASS_COOLDOWN = "controlmap.poi.bypass.cooldown";
    static final String BYPASS_COST = "controlmap.poi.bypass.cost";
    static final String BYPASS_PROTECTION = "controlmap.poi.bypass.protection";
    static final String TELEPORT = "controlmap.poi.tp";
    static final String TYPE_WILDCARD = "controlmap.poi.type.*";

    private PoiPermissions() {}

    static boolean isAdmin(CommandSender sender) {
        return sender.hasPermission(ADMIN);
    }

    static boolean canBypassLimit(CommandSender sender) {
        return isAdmin(sender) || sender.hasPermission(BYPASS_LIMIT);
    }

    static boolean canBypassCooldown(CommandSender sender) {
        return isAdmin(sender) || sender.hasPermission(BYPASS_COOLDOWN);
    }

    static boolean canBypassCost(CommandSender sender) {
        return isAdmin(sender) || sender.hasPermission(BYPASS_COST);
    }

    static boolean canBypassProtection(CommandSender sender) {
        return isAdmin(sender) || sender.hasPermission(BYPASS_PROTECTION);
    }

    static boolean canTeleport(CommandSender sender) {
        return isAdmin(sender) || sender.hasPermission(TELEPORT);
    }

    record RegisteredPermissions(Set<String> registeredNodes, Set<String> wildcardChildren) {
        static final RegisteredPermissions EMPTY = new RegisteredPermissions(Set.of(), Set.of());
    }

    static RegisteredPermissions registerDynamicPermissions(PluginManager pluginManager, PoiSettings settings) {
        Set<String> registered = new LinkedHashSet<>();
        Set<String> wildcardChildren = new LinkedHashSet<>();
        Permission wildcard = pluginManager.getPermission(TYPE_WILDCARD);
        boolean wildcardChanged = false;
        for (PoiType type : settings.types().values()) {
            wildcardChanged |= registerNode(pluginManager, wildcard, type.permission(),
                    "Manage POI markers of type " + type.id(), registered, wildcardChildren);
            for (PoiAction action : PoiAction.values()) {
                String actionPerm = type.permissionFor(action);
                if (!actionPerm.equals(type.permission())) {
                    wildcardChanged |= registerNode(pluginManager, wildcard, actionPerm,
                            "Action '" + action.key() + "' for POI type " + type.id(), registered, wildcardChildren);
                }
            }
        }
        if (wildcard != null && wildcardChanged) {
            wildcard.recalculatePermissibles();
        }
        return new RegisteredPermissions(Set.copyOf(registered), Set.copyOf(wildcardChildren));
    }

    static void unregisterDynamicPermissions(PluginManager pluginManager, RegisteredPermissions registered) {
        if (registered.registeredNodes().isEmpty() && registered.wildcardChildren().isEmpty()) {
            return;
        }
        Permission wildcard = pluginManager.getPermission(TYPE_WILDCARD);
        boolean wildcardChanged = false;
        for (String name : registered.registeredNodes()) {
            pluginManager.removePermission(name);
        }
        if (wildcard != null) {
            for (String child : registered.wildcardChildren()) {
                if (wildcard.getChildren().remove(child) != null) {
                    wildcardChanged = true;
                }
            }
            if (wildcardChanged) {
                wildcard.recalculatePermissibles();
            }
        }
    }

    private static boolean registerNode(PluginManager pluginManager, @Nullable Permission wildcard,
                                        String name, String description,
                                        Set<String> registered, Set<String> wildcardChildren) {
        if (pluginManager.getPermission(name) == null) {
            pluginManager.addPermission(new Permission(name, description, PermissionDefault.OP, Map.of()));
            registered.add(name);
        }
        if (wildcard != null && !wildcard.getChildren().containsKey(name)) {
            wildcard.getChildren().put(name, true);
            wildcardChildren.add(name);
            return true;
        }
        return false;
    }

    static boolean hasTypePermission(CommandSender sender, PoiType type) {
        return isAdmin(sender)
                || sender.hasPermission(TYPE_WILDCARD)
                || sender.hasPermission(type.permission());
    }

    static boolean hasAnyTypeAccess(CommandSender sender, PoiType type) {
        if (hasTypePermission(sender, type)) {
            return true;
        }
        for (PoiAction action : PoiAction.values()) {
            if (sender.hasPermission(type.permissionFor(action))) {
                return true;
            }
        }
        return false;
    }

    static boolean hasActionPermission(CommandSender sender, PoiType type, PoiAction action) {
        return isAdmin(sender)
                || sender.hasPermission(TYPE_WILDCARD)
                || sender.hasPermission(type.permissionFor(action));
    }

    static boolean canManage(CommandSender sender, PoiMarker marker, @Nullable PoiType type) {
        return canManage(sender, marker, type, null);
    }

    static boolean canManage(CommandSender sender, PoiMarker marker, @Nullable PoiType type, @Nullable PoiAction action) {
        if (isAdmin(sender)) {
            return true;
        }
        if (type == null) {
            // Orphaned markers (type removed from config) can only be inspected or deleted by owners/managers.
            if (action != null && action != PoiAction.DELETE) {
                return false;
            }
        } else {
            boolean allowed = action == null
                    ? hasAnyTypeAccess(sender, type)
                    : hasActionPermission(sender, type, action);
            if (!allowed) {
                return false;
            }
        }
        UUID playerUuid = sender instanceof Player player ? player.getUniqueId() : null;
        if (playerUuid != null && playerUuid.equals(marker.ownerUuid())) {
            return true;
        }
        return sender.hasPermission(MANAGE_OTHERS);
    }
}
