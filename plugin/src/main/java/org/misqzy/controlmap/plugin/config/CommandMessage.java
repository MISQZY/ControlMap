package org.misqzy.controlmap.plugin.config;

import java.util.EnumMap;
import java.util.Map;

import org.bukkit.configuration.ConfigurationSection;

public enum CommandMessage {
    USAGE("usage"),
    NO_PERMISSION("no-permission"),
    RELOAD_STARTED("reload-started"),
    RELOAD_IN_PROGRESS("reload-in-progress"),
    RELOAD_SUCCESS("reload-success"),
    RELOAD_FAILED("reload-failed"),
    RESCAN_STARTED("rescan-started"),
    STATUS("status"),
    STATUS_WAITING("status-waiting"),
    STATUS_INACTIVE("status-inactive"),
    STATUS_ERROR("status-error"),
    STATUS_FULL("status-full"),
    STATUS_DELTA("status-delta"),
    MODULES("modules"),
    MODULES_NONE("modules-none"),
    DEBUG_USAGE("debug-usage"),
    DEBUG_NOT_FOUND("debug-not-found"),
    DEBUG_INFO("debug-info"),
    BACKUP_STARTED("backup-started"),
    BACKUP_SUCCESS("backup-success"),
    BACKUP_EMPTY("backup-empty"),
    BACKUP_FAILED("backup-failed"),
    BACKUP_LIST_HEADER("backup-list-header"),
    BACKUP_LIST_ENTRY("backup-list-entry"),
    BACKUP_LIST_EMPTY("backup-list-empty");

    private final String key;

    CommandMessage(String key) {
        this.key = "commands." + key;
    }

    public static Map<CommandMessage, String> load(ConfigurationSection messages) {
        var result = new EnumMap<CommandMessage, String>(CommandMessage.class);
        for (CommandMessage message : values()) {
            result.put(message, CoreYamlReader.string(messages, message.key));
        }
        return Map.copyOf(result);
    }
}
