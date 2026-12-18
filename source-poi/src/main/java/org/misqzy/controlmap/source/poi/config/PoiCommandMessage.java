package org.misqzy.controlmap.source.poi.config;

public enum PoiCommandMessage {
    USAGE("usage", "Usage: /poi [menu|text] | create|move|movehere|rename|desc|locale|icon|delete|list|info|types|tp"),
    NO_PERMISSION("no-permission", "You do not have permission to use this ControlMap POI command."),
    PLAYER_ONLY("player-only", "This command can only be used by a player, or specify coordinates explicitly."),
    TYPE_NOT_FOUND("type-not-found", "POI type {type} not found."),
    POI_NOT_FOUND("poi-not-found", "POI {id} not found."),
    WORLD_NOT_FOUND("world-not-found", "World {world} not found."),
    WORLD_IGNORED("world-ignored", "World {world} is excluded from ControlMap publishing."),
    TYPE_WORLD_DISALLOWED("type-world-disallowed", "POI type {type} is not allowed in world {world}."),
    PROTECTED_AREA("protected-area", "You cannot place or move a POI inside this protected area."),
    NAME_TOO_LONG("name-too-long", "POI name cannot exceed {max} characters."),
    DESC_TOO_LONG("desc-too-long", "POI description cannot exceed {max} characters."),
    DESC_SET("desc-set", "Updated description for POI {id}."),
    DESC_CLEARED("desc-cleared", "Cleared description for POI {id}."),
    INSUFFICIENT_FUNDS("insufficient-funds", "You need {cost} to perform this POI action."),
    CHARGED("charged", "Charged {cost}."),
    TELEPORTED("teleported", "Teleported to POI {id} ({world}: {x}, {y}, {z})."),
    TELEPORT_FAILED("teleport-failed", "Teleport to POI {id} was cancelled."),
    LIMIT_REACHED("limit-reached", "You have reached the limit of {limit} POIs for type {type}."),
    COOLDOWN_ACTIVE("cooldown-active", "Please wait {seconds}s before creating or moving another POI."),
    CREATED("created", "Created POI {id} ({name}, type {type}) at {x}, {y}, {z}."),
    MOVED("moved", "Moved POI {id} to {world} ({x}, {y}, {z})."),
    RENAMED("renamed", "Renamed POI {id} to {name}."),
    NAME_RESET("name-reset", "Reset POI {id} name to type fallback ({name})."),
    LOCALE_SET("locale-set", "Set {locale} name for POI {id} to {name}."),
    LOCALE_CLEARED("locale-cleared", "Cleared {locale} name for POI {id}."),
    INVALID_LOCALE("invalid-locale", "Invalid locale code: {locale}."),
    ICON_NOT_MULTIPLE("icon-not-multiple", "POI type {type} only has a single icon configured."),
    ICON_NOT_FOUND("icon-not-found", "Icon {icon} is not configured for type {type}. Available: {icons}."),
    ICON_CHANGED("icon-changed", "Changed icon for POI {id} to {icon}."),
    DELETED("deleted", "Deleted POI {id}."),
    LIST_EMPTY("list-empty", "No POIs found."),
    LIST_HEADER("list-header", "POIs ({count}, page {page}/{pages}):"),
    LIST_ENTRY("list-entry", "{id} [{type}] {name} · {world} ({x}, {y}, {z}) · {owner}"),
    LIST_PAGE_HINT("list-page-hint", "Use /poi list {next} for the next page."),
    INFO("info", "{id} · type: {type}, name: {name}, desc: {description}, icon: {icon}, owner: {owner}, world: {world} ({x}, {y}, {z}), locales: {locales}."),
    TYPES_EMPTY("types-empty", "No POI types available for you."),
    TYPES_HEADER("types-header", "Available POI types ({count}):"),
    TYPES_ENTRY("types-entry", "{id} ({name}) · icons: {icons}"),
    DIALOG_UNAVAILABLE("dialog-unavailable", "Native Dialog UI is not available on this server/client; falling back to text commands.");

    private final String key;
    private final String fallback;

    PoiCommandMessage(String key, String fallback) {
        this.key = "poi.commands." + key;
        this.fallback = fallback;
    }

    public String localizationKey() {
        return key;
    }

    public String fallback() {
        return fallback;
    }
}
