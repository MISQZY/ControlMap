package org.misqzy.controlmap.source.poi;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.source.poi.config.PoiCommandMessage;
import org.misqzy.controlmap.source.poi.config.PoiSettings;
import org.misqzy.controlmap.source.poi.model.PoiAction;
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.model.PoiRegistry;
import org.misqzy.controlmap.source.poi.model.PoiType;

final class PoiCommandService {
    private static final int COOLDOWN_PRUNE_THRESHOLD = 256;
    private static final double MAX_HORIZONTAL_COORD = 30_000_000.0;
    private static final double MIN_VERTICAL_COORD = -2048.0;
    private static final double MAX_VERTICAL_COORD = 2048.0;
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-z0-9-]+)}");
    static final int LIST_PAGE_SIZE = 8;

    private final PoiCommandContext context;
    private final ConcurrentHashMap<UUID, Long> lastMutationMillis = new ConcurrentHashMap<>();

    PoiCommandService(PoiCommandContext context) {
        this.context = context;
    }

    interface PoiCommandContext {
        PoiSettings settings();

        PoiRegistry registry();

        void send(CommandSender sender, String message);

        void persistAndPublish();

        @Nullable WorldRef findWorld(String name);

        default @Nullable WorldRef findWorld(UUID uuid, String name) {
            return findWorld(name);
        }

        boolean teleport(Player player, UUID worldUuid, String worldName, double x, double y, double z);

        default CompletableFuture<Boolean> teleportAsync(Player player, UUID worldUuid, String worldName,
                                                         double x, double y, double z) {
            return CompletableFuture.completedFuture(teleport(player, worldUuid, worldName, x, y, z));
        }

        default boolean isEconomyAvailable() {
            return true;
        }

        default boolean hasFunds(Player player, double amount) {
            return true;
        }

        default boolean chargePlayer(Player player, double amount) {
            return true;
        }

        default void refundPlayer(Player player, double amount) {}

        default String formatMoney(double amount) {
            return String.format(Locale.ROOT, "%.2f", amount);
        }

        default boolean isActive() {
            return true;
        }

        default String dialogText(String key, String fallback) {
            return fallback;
        }

        default String dialogText(Player player, String key, String fallback) {
            return dialogText(key, fallback);
        }

        default String playerLocale(Player player) {
            return "";
        }

        default boolean canPlaceAt(Player player, UUID worldUuid, String worldName, double x, double y, double z) {
            return true;
        }

        default @Nullable String firePreCreate(CommandSender actor, PoiType type, UUID worldUuid, String worldName,
                                               double x, double y, double z, @Nullable String customName,
                                               @Nullable String description, @Nullable String iconId) {
            return null;
        }

        default void fireCreated(CommandSender actor, PoiMarker marker, PoiType type) {}

        default @Nullable String firePreMove(CommandSender actor, PoiMarker marker, UUID targetWorldUuid,
                                             String targetWorldName, double x, double y, double z) {
            return null;
        }

        default void fireMoved(CommandSender actor, PoiMarker previous, PoiMarker updated) {}

        default void fireDeleted(CommandSender actor, PoiMarker marker) {}
    }

    record SenderSnapshot(
            CommandSender sender,
            @Nullable UUID playerUuid,
            @Nullable String playerName,
            @Nullable UUID worldUuid,
            @Nullable String worldName,
            double x,
            double y,
            double z
    ) {
        static SenderSnapshot capture(CommandSender sender) {
            if (sender instanceof Player player) {
                Location loc = player.getLocation();
                World world = loc.getWorld();
                return new SenderSnapshot(
                        sender,
                        player.getUniqueId(),
                        player.getName(),
                        world != null ? world.getUID() : null,
                        world != null ? world.getName() : null,
                        loc.getX(),
                        loc.getY(),
                        loc.getZ()
                );
            }
            return new SenderSnapshot(sender, null, null, null, null, 0, 0, 0);
        }

        boolean isPlayer() {
            return playerUuid != null && playerName != null && worldUuid != null && worldName != null;
        }
    }

    private record ManagedTarget(PoiMarker marker, @Nullable PoiType type) {}

    void create(SenderSnapshot actor, String typeArg, @Nullable String iconArg, @Nullable String customName) {
        create(actor, typeArg, iconArg, customName, null);
    }

    void create(SenderSnapshot actor, String typeArg, @Nullable String iconArg,
                @Nullable String customName, @Nullable String description) {
        if (!actor.isPlayer()) {
            sendKey(actor.sender(), PoiCommandMessage.PLAYER_ONLY);
            return;
        }
        PoiSettings settings = context.settings();
        PoiType type = settings.findType(typeArg).orElse(null);
        if (type == null) {
            sendReplaced(actor.sender(), PoiCommandMessage.TYPE_NOT_FOUND, "{type}", typeArg);
            return;
        }
        if (!PoiPermissions.hasActionPermission(actor.sender(), type, PoiAction.CREATE)) {
            sendKey(actor.sender(), PoiCommandMessage.NO_PERMISSION);
            return;
        }
        String resolvedIcon = null;
        if (iconArg != null && !iconArg.isBlank()) {
            String normalizedIcon = iconArg.strip().toLowerCase(Locale.ROOT);
            if (!type.icons().containsKey(normalizedIcon)) {
                sendIconNotFound(actor.sender(), type, iconArg);
                return;
            }
            resolvedIcon = normalizedIcon;
        }
        context.registry().refreshOwnerName(actor.playerUuid(), actor.playerName());
        String worldName = actor.worldName();
        if (!checkWorldAllowed(actor.sender(), type, worldName)
                || !checkNameLength(actor.sender(), customName)
                || !checkDescriptionLength(actor.sender(), description)) {
            return;
        }
        boolean bypassLimit = PoiPermissions.canBypassLimit(actor.sender());
        if (type.maxPerPlayer() > 0 && !bypassLimit
                && context.registry().countByOwnerAndType(actor.playerUuid(), type.id()) >= type.maxPerPlayer()) {
            sendLimitReached(actor.sender(), type);
            return;
        }
        if (!checkCooldown(actor)) {
            return;
        }
        Player player = actor.sender() instanceof Player p ? p : null;
        if (player != null && settings.respectProtections() && !PoiPermissions.canBypassProtection(player)
                && !context.canPlaceAt(player, actor.worldUuid(), worldName, actor.x(), actor.y(), actor.z())) {
            sendKey(actor.sender(), PoiCommandMessage.PROTECTED_AREA);
            return;
        }
        String cancelReason = context.firePreCreate(actor.sender(), type, actor.worldUuid(), worldName,
                actor.x(), actor.y(), actor.z(), customName, description, resolvedIcon);
        if (cancelReason != null) {
            if (!cancelReason.isBlank()) {
                context.send(actor.sender(), cancelReason);
            } else {
                sendKey(actor.sender(), PoiCommandMessage.PROTECTED_AREA);
            }
            return;
        }
        double fee = resolveFee(actor.sender(), type.createCost());
        boolean charged = false;
        if (fee > 0.0 && player != null) {
            if (!chargeOrNotify(player, fee)) {
                return;
            }
            charged = true;
        }
        PoiMarker created;
        try {
            created = context.registry().tryCreate(
                    type, actor.playerUuid(), actor.playerName(),
                    actor.worldUuid(), worldName, actor.x(), actor.y(), actor.z(),
                    customName, description, resolvedIcon, bypassLimit
            ).orElse(null);
        } catch (RuntimeException exception) {
            if (charged && player != null) {
                context.refundPlayer(player, fee);
            }
            throw exception;
        }
        if (created == null) {
            if (charged && player != null) {
                context.refundPlayer(player, fee);
            }
            sendLimitReached(actor.sender(), type);
            return;
        }
        recordCooldown(actor);
        context.persistAndPublish();
        context.fireCreated(actor.sender(), created, type);
        if (charged) {
            sendReplaced(actor.sender(), PoiCommandMessage.CHARGED, "{cost}", context.formatMoney(fee));
        }
        sendRendered(actor.sender(), PoiCommandMessage.CREATED, Map.of(
                "id", created.id(),
                "name", created.effectiveDefaultName(type),
                "type", type.id(),
                "x", PoiMarker.formatCoord(created.x()),
                "y", PoiMarker.formatCoord(created.y()),
                "z", PoiMarker.formatCoord(created.z())
        ));
    }

    void moveToSender(SenderSnapshot actor, String id) {
        ManagedTarget target = requireManageable(actor.sender(), id, PoiAction.MOVE);
        if (target == null) {
            return;
        }
        if (!actor.isPlayer()) {
            sendKey(actor.sender(), PoiCommandMessage.PLAYER_ONLY);
            return;
        }
        applyMove(actor, target, actor.worldUuid(), actor.worldName(), actor.x(), actor.y(), actor.z());
    }

    void moveToCoords(SenderSnapshot actor, String id, double x, double y, double z, @Nullable String worldArg) {
        if (!isValidCoordinate(x, y, z)) {
            sendKey(actor.sender(), PoiCommandMessage.USAGE);
            return;
        }
        ManagedTarget target = requireManageable(actor.sender(), id, PoiAction.MOVE);
        if (target == null) {
            return;
        }
        UUID worldUuid;
        String worldName;
        if (worldArg != null && !worldArg.isBlank()) {
            WorldRef world = context.findWorld(worldArg);
            if (world == null) {
                sendReplaced(actor.sender(), PoiCommandMessage.WORLD_NOT_FOUND, "{world}", worldArg);
                return;
            }
            worldUuid = world.id();
            worldName = world.name();
        } else {
            worldUuid = actor.isPlayer() ? actor.worldUuid() : target.marker().worldUuid();
            worldName = actor.isPlayer() ? actor.worldName() : target.marker().worldName();
        }
        applyMove(actor, target, worldUuid, worldName, x, y, z);
    }

    private static boolean isValidCoordinate(double x, double y, double z) {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Math.abs(x) <= MAX_HORIZONTAL_COORD
                && Math.abs(z) <= MAX_HORIZONTAL_COORD
                && y >= MIN_VERTICAL_COORD && y <= MAX_VERTICAL_COORD;
    }

    private void applyMove(SenderSnapshot actor, ManagedTarget target,
                           UUID worldUuid, String worldName, double x, double y, double z) {
        if (!checkWorldAllowed(actor.sender(), target.type(), worldName) || !checkCooldown(actor)) {
            return;
        }
        Player player = actor.sender() instanceof Player p ? p : null;
        if (player != null && context.settings().respectProtections() && !PoiPermissions.canBypassProtection(player)
                && !context.canPlaceAt(player, worldUuid, worldName, x, y, z)) {
            sendKey(actor.sender(), PoiCommandMessage.PROTECTED_AREA);
            return;
        }
        String cancelReason = context.firePreMove(actor.sender(), target.marker(), worldUuid, worldName, x, y, z);
        if (cancelReason != null) {
            if (!cancelReason.isBlank()) {
                context.send(actor.sender(), cancelReason);
            } else {
                sendKey(actor.sender(), PoiCommandMessage.PROTECTED_AREA);
            }
            return;
        }
        double fee = target.type() != null ? resolveFee(actor.sender(), target.type().moveCost()) : 0.0;
        boolean charged = false;
        if (fee > 0.0 && player != null) {
            if (!chargeOrNotify(player, fee)) {
                return;
            }
            charged = true;
        }
        PoiMarker updated;
        try {
            updated = context.registry().move(target.marker().id(), worldUuid, worldName, x, y, z).orElse(null);
        } catch (RuntimeException exception) {
            if (charged && player != null) {
                context.refundPlayer(player, fee);
            }
            throw exception;
        }
        if (updated == null) {
            if (charged && player != null) {
                context.refundPlayer(player, fee);
            }
            sendReplaced(actor.sender(), PoiCommandMessage.POI_NOT_FOUND, "{id}", target.marker().id());
            return;
        }
        recordCooldown(actor);
        context.persistAndPublish();
        context.fireMoved(actor.sender(), target.marker(), updated);
        if (charged) {
            sendReplaced(actor.sender(), PoiCommandMessage.CHARGED, "{cost}", context.formatMoney(fee));
        }
        sendRendered(actor.sender(), PoiCommandMessage.MOVED, Map.of(
                "id", updated.id(),
                "world", updated.worldName(),
                "x", PoiMarker.formatCoord(updated.x()),
                "y", PoiMarker.formatCoord(updated.y()),
                "z", PoiMarker.formatCoord(updated.z())
        ));
    }

    void setDescription(CommandSender sender, String id, @Nullable String rawDescription) {
        ManagedTarget target = requireManageable(sender, id, PoiAction.RENAME);
        if (target == null) {
            return;
        }
        String trimmed = rawDescription == null ? "" : rawDescription.strip();
        boolean clear = trimmed.isEmpty() || trimmed.equalsIgnoreCase("clear");
        if (!clear && !checkDescriptionLength(sender, trimmed)) {
            return;
        }
        PoiMarker updated = context.registry().setDescription(target.marker().id(), clear ? null : trimmed).orElse(null);
        if (updated == null) {
            sendReplaced(sender, PoiCommandMessage.POI_NOT_FOUND, "{id}", target.marker().id());
            return;
        }
        context.persistAndPublish();
        sendReplaced(sender, clear ? PoiCommandMessage.DESC_CLEARED : PoiCommandMessage.DESC_SET, "{id}", updated.id());
    }

    void rename(CommandSender sender, String id, String rawName) {
        ManagedTarget target = requireManageable(sender, id, PoiAction.RENAME);
        if (target == null) {
            return;
        }
        String nextName = rawName.strip();
        boolean reset = nextName.isEmpty();
        if (!reset && !checkNameLength(sender, nextName)) {
            return;
        }
        PoiMarker updated = context.registry().rename(target.marker().id(), reset ? null : nextName).orElse(null);
        if (updated == null) {
            sendReplaced(sender, PoiCommandMessage.POI_NOT_FOUND, "{id}", target.marker().id());
            return;
        }
        context.persistAndPublish();
        String displayName = target.type() != null ? updated.effectiveDefaultName(target.type()) : (reset ? "" : nextName);
        sendRendered(sender, reset ? PoiCommandMessage.NAME_RESET : PoiCommandMessage.RENAMED, Map.of(
                "id", updated.id(),
                "name", displayName
        ));
    }

    void locale(CommandSender sender, String id, String rawLocale, String rawValue) {
        ManagedTarget target = requireManageable(sender, id, PoiAction.RENAME);
        if (target == null) {
            return;
        }
        String value = rawValue.strip();
        boolean clear = value.equalsIgnoreCase("clear");
        if (!clear && !checkNameLength(sender, value)) {
            return;
        }
        if (rawLocale.equalsIgnoreCase("default")) {
            PoiMarker updated = context.registry().rename(target.marker().id(), clear ? null : value).orElse(null);
            if (updated == null) {
                sendReplaced(sender, PoiCommandMessage.POI_NOT_FOUND, "{id}", target.marker().id());
                return;
            }
            context.persistAndPublish();
            String displayName = target.type() != null ? updated.effectiveDefaultName(target.type()) : (clear ? "" : value);
            PoiCommandMessage key = clear ? PoiCommandMessage.NAME_RESET : PoiCommandMessage.RENAMED;
            sendRendered(sender, key, Map.of("id", updated.id(), "name", displayName));
            return;
        }
        if (!PoiSettings.isValidLocaleCode(rawLocale)) {
            sendReplaced(sender, PoiCommandMessage.INVALID_LOCALE, "{locale}", rawLocale);
            return;
        }
        String normalizedLocale = PoiType.normalizeLocale(rawLocale);
        PoiMarker updated = context.registry().setLocale(target.marker().id(), normalizedLocale, clear ? null : value)
                .orElse(null);
        if (updated == null) {
            sendReplaced(sender, PoiCommandMessage.POI_NOT_FOUND, "{id}", target.marker().id());
            return;
        }
        context.persistAndPublish();
        if (clear) {
            sendRendered(sender, PoiCommandMessage.LOCALE_CLEARED, Map.of(
                    "id", updated.id(),
                    "locale", normalizedLocale
            ));
        } else {
            sendRendered(sender, PoiCommandMessage.LOCALE_SET, Map.of(
                    "id", updated.id(),
                    "locale", normalizedLocale,
                    "name", value
            ));
        }
    }

    void icon(CommandSender sender, String id, String iconArg) {
        ManagedTarget target = requireManageable(sender, id, PoiAction.ICON);
        if (target == null) {
            return;
        }
        PoiType type = target.type();
        if (type == null || !type.supportsMultipleIcons()) {
            sendReplaced(sender, PoiCommandMessage.ICON_NOT_MULTIPLE, "{type}", target.marker().typeId());
            return;
        }
        String iconId = iconArg.strip().toLowerCase(Locale.ROOT);
        if (!type.icons().containsKey(iconId)) {
            sendIconNotFound(sender, type, iconArg);
            return;
        }
        PoiMarker updated = context.registry().changeIcon(target.marker().id(), iconId).orElse(null);
        if (updated == null) {
            sendReplaced(sender, PoiCommandMessage.POI_NOT_FOUND, "{id}", target.marker().id());
            return;
        }
        context.persistAndPublish();
        context.send(sender, msg(PoiCommandMessage.ICON_CHANGED)
                .replace("{id}", updated.id())
                .replace("{icon}", updated.iconId()));
    }

    void delete(CommandSender sender, String id) {
        ManagedTarget target = requireManageable(sender, id, PoiAction.DELETE);
        if (target == null) {
            return;
        }
        var deleted = context.registry().delete(target.marker().id());
        if (deleted.isEmpty()) {
            sendReplaced(sender, PoiCommandMessage.POI_NOT_FOUND, "{id}", target.marker().id());
            return;
        }
        context.persistAndPublish();
        context.fireDeleted(sender, deleted.get());
        sendReplaced(sender, PoiCommandMessage.DELETED, "{id}", target.marker().id());
    }

    void list(CommandSender sender, @Nullable String rawTypeFilter) {
        list(sender, rawTypeFilter, null, 1);
    }

    void list(CommandSender sender, @Nullable String rawTypeFilter, @Nullable String rawOwnerFilter, int requestedPage) {
        String typeFilter = rawTypeFilter != null && !rawTypeFilter.isBlank()
                ? rawTypeFilter.strip().toLowerCase(Locale.ROOT) : null;
        String ownerFilter = rawOwnerFilter != null && !rawOwnerFilter.isBlank()
                ? rawOwnerFilter.strip().toLowerCase(Locale.ROOT) : null;
        PoiSettings settings = context.settings();
        List<PoiMarker> visible = context.registry().all().stream()
                .filter(marker -> typeFilter == null || marker.typeId().equalsIgnoreCase(typeFilter))
                .filter(marker -> ownerFilter == null || marker.ownerName().equalsIgnoreCase(ownerFilter))
                .filter(marker -> PoiPermissions.canManage(sender, marker, settings.findType(marker.typeId()).orElse(null)))
                .toList();
        if (visible.isEmpty()) {
            sendKey(sender, PoiCommandMessage.LIST_EMPTY);
            return;
        }
        int totalPages = Math.max(1, (visible.size() + LIST_PAGE_SIZE - 1) / LIST_PAGE_SIZE);
        int page = Math.clamp(requestedPage, 1, totalPages);
        int from = (page - 1) * LIST_PAGE_SIZE;
        int to = Math.min(visible.size(), from + LIST_PAGE_SIZE);

        context.send(sender, msg(PoiCommandMessage.LIST_HEADER)
                .replace("{count}", Integer.toString(visible.size()))
                .replace("{page}", Integer.toString(page))
                .replace("{pages}", Integer.toString(totalPages)));
        for (int i = from; i < to; i++) {
            PoiMarker marker = visible.get(i);
            PoiType type = settings.findType(marker.typeId()).orElse(null);
            String name = type != null ? marker.effectiveDefaultName(type) : marker.id();
            sendRendered(sender, PoiCommandMessage.LIST_ENTRY, Map.of(
                    "id", marker.id(),
                    "type", marker.typeId(),
                    "name", name,
                    "world", marker.worldName(),
                    "owner", marker.ownerName(),
                    "x", PoiMarker.formatCoord(marker.x()),
                    "y", PoiMarker.formatCoord(marker.y()),
                    "z", PoiMarker.formatCoord(marker.z())
            ));
        }
        if (page < totalPages) {
            var nextArgs = new StringBuilder();
            if (typeFilter != null) {
                nextArgs.append(typeFilter).append(' ');
            }
            if (ownerFilter != null) {
                nextArgs.append("owner:").append(ownerFilter).append(' ');
            }
            nextArgs.append(page + 1);
            sendReplaced(sender, PoiCommandMessage.LIST_PAGE_HINT, "{next}", nextArgs.toString());
        }
    }

    void info(CommandSender sender, String id) {
        ManagedTarget target = requireManageable(sender, id, null);
        if (target == null) {
            return;
        }
        PoiMarker marker = target.marker();
        String name = target.type() != null ? marker.effectiveDefaultName(target.type()) : marker.id();
        String descText = marker.description() == null ? "-" : marker.description();
        String localesText = marker.locales().isEmpty() ? "-" : marker.locales().toString();
        sendRendered(sender, PoiCommandMessage.INFO, Map.ofEntries(
                Map.entry("id", marker.id()),
                Map.entry("type", marker.typeId()),
                Map.entry("name", name),
                Map.entry("description", descText),
                Map.entry("icon", marker.iconId()),
                Map.entry("owner", marker.ownerName()),
                Map.entry("world", marker.worldName()),
                Map.entry("locales", localesText),
                Map.entry("x", PoiMarker.formatCoord(marker.x())),
                Map.entry("y", PoiMarker.formatCoord(marker.y())),
                Map.entry("z", PoiMarker.formatCoord(marker.z()))
        ));
    }

    void types(CommandSender sender) {
        List<PoiType> available = context.settings().types().values().stream()
                .filter(type -> PoiPermissions.hasAnyTypeAccess(sender, type))
                .toList();
        if (available.isEmpty()) {
            sendKey(sender, PoiCommandMessage.TYPES_EMPTY);
            return;
        }
        context.send(sender, msg(PoiCommandMessage.TYPES_HEADER).replace("{count}", Integer.toString(available.size())));
        for (PoiType type : available) {
            sendRendered(sender, PoiCommandMessage.TYPES_ENTRY, Map.of(
                    "id", type.id(),
                    "name", type.defaultName(),
                    "icons", String.join(", ", type.icons().keySet())
            ));
        }
    }

    void teleport(SenderSnapshot actor, String id) {
        if (!(actor.sender() instanceof Player player)) {
            sendKey(actor.sender(), PoiCommandMessage.PLAYER_ONLY);
            return;
        }
        if (!PoiPermissions.canTeleport(actor.sender())) {
            sendKey(actor.sender(), PoiCommandMessage.NO_PERMISSION);
            return;
        }
        PoiMarker marker = context.registry().find(id).orElse(null);
        if (marker == null) {
            sendReplaced(actor.sender(), PoiCommandMessage.POI_NOT_FOUND, "{id}", id);
            return;
        }
        if (context.findWorld(marker.worldUuid(), marker.worldName()) == null) {
            sendReplaced(actor.sender(), PoiCommandMessage.WORLD_NOT_FOUND, "{world}", marker.worldName());
            return;
        }
        context.teleportAsync(player, marker.worldUuid(), marker.worldName(), marker.x(), marker.y(), marker.z())
                .whenComplete((teleported, error) -> {
                    if (!context.isActive()) {
                        return;
                    }
                    try {
                        if (error != null || !Boolean.TRUE.equals(teleported)) {
                            sendReplaced(actor.sender(), PoiCommandMessage.TELEPORT_FAILED, "{id}", marker.id());
                            return;
                        }
                        sendRendered(actor.sender(), PoiCommandMessage.TELEPORTED, Map.of(
                                "id", marker.id(),
                                "world", marker.worldName(),
                                "x", PoiMarker.formatCoord(marker.x()),
                                "y", PoiMarker.formatCoord(marker.y()),
                                "z", PoiMarker.formatCoord(marker.z())
                        ));
                    } catch (IllegalStateException ignored) {
                        // Module disabled concurrently during async teleport completion.
                    }
                });
    }

    void sendTypeNotFound(CommandSender sender, String typeArg) {
        sendReplaced(sender, PoiCommandMessage.TYPE_NOT_FOUND, "{type}", typeArg);
    }

    void sendPoiNotFound(CommandSender sender, String markerId) {
        sendReplaced(sender, PoiCommandMessage.POI_NOT_FOUND, "{id}", markerId);
    }

    private boolean checkWorldAllowed(CommandSender sender, @Nullable PoiType type, String worldName) {
        if (context.settings().ignoredWorlds().contains(worldName.toLowerCase(Locale.ROOT))) {
            sendReplaced(sender, PoiCommandMessage.WORLD_IGNORED, "{world}", worldName);
            return false;
        }
        if (type != null && !type.isWorldAllowed(worldName)) {
            context.send(sender, msg(PoiCommandMessage.TYPE_WORLD_DISALLOWED)
                    .replace("{type}", type.id())
                    .replace("{world}", worldName));
            return false;
        }
        return true;
    }

    private boolean checkNameLength(CommandSender sender, @Nullable String name) {
        int max = context.settings().maxNameLength();
        if (max > 0 && name != null && name.strip().length() > max) {
            context.send(sender, msg(PoiCommandMessage.NAME_TOO_LONG).replace("{max}", Integer.toString(max)));
            return false;
        }
        return true;
    }

    private boolean checkDescriptionLength(CommandSender sender, @Nullable String description) {
        int max = context.settings().maxDescriptionLength();
        if (max > 0 && description != null && description.strip().length() > max) {
            context.send(sender, msg(PoiCommandMessage.DESC_TOO_LONG).replace("{max}", Integer.toString(max)));
            return false;
        }
        return true;
    }

    private double resolveFee(CommandSender sender, double configuredCost) {
        if (configuredCost <= 0.0 || !context.isEconomyAvailable() || PoiPermissions.canBypassCost(sender)) {
            return 0.0;
        }
        return configuredCost;
    }

    private boolean chargeOrNotify(Player player, double amount) {
        if (!context.hasFunds(player, amount) || !context.chargePlayer(player, amount)) {
            sendReplaced(player, PoiCommandMessage.INSUFFICIENT_FUNDS, "{cost}", context.formatMoney(amount));
            return false;
        }
        return true;
    }

    private boolean checkCooldown(SenderSnapshot actor) {
        int cooldownSeconds = context.settings().cooldownSeconds();
        if (cooldownSeconds <= 0 || actor.playerUuid() == null || PoiPermissions.canBypassCooldown(actor.sender())) {
            return true;
        }
        long now = System.currentTimeMillis();
        long cooldownMillis = cooldownSeconds * 1000L;
        if (lastMutationMillis.size() > COOLDOWN_PRUNE_THRESHOLD) {
            lastMutationMillis.entrySet().removeIf(entry -> now - entry.getValue() >= cooldownMillis);
        }
        Long previous = lastMutationMillis.get(actor.playerUuid());
        if (previous != null && now - previous < cooldownMillis) {
            long remainingMillis = cooldownMillis - (now - previous);
            long remainingSeconds = Math.max(1L, (remainingMillis + 999L) / 1000L);
            context.send(actor.sender(), msg(PoiCommandMessage.COOLDOWN_ACTIVE)
                    .replace("{seconds}", Long.toString(remainingSeconds)));
            return false;
        }
        return true;
    }

    private void recordCooldown(SenderSnapshot actor) {
        int cooldownSeconds = context.settings().cooldownSeconds();
        if (cooldownSeconds <= 0 || actor.playerUuid() == null || PoiPermissions.canBypassCooldown(actor.sender())) {
            return;
        }
        lastMutationMillis.put(actor.playerUuid(), System.currentTimeMillis());
    }

    private @Nullable ManagedTarget requireManageable(CommandSender sender, String id, @Nullable PoiAction action) {
        PoiMarker marker = context.registry().find(id).orElse(null);
        if (marker == null) {
            sendReplaced(sender, PoiCommandMessage.POI_NOT_FOUND, "{id}", id);
            return null;
        }
        PoiType type = context.settings().findType(marker.typeId()).orElse(null);
        if (!PoiPermissions.canManage(sender, marker, type, action)) {
            sendKey(sender, PoiCommandMessage.NO_PERMISSION);
            return null;
        }
        if (sender instanceof Player player && player.getUniqueId().equals(marker.ownerUuid())
                && !marker.ownerName().equals(player.getName())) {
            context.registry().refreshOwnerName(player.getUniqueId(), player.getName());
            marker = context.registry().find(marker.id()).orElse(marker);
            context.persistAndPublish();
        }
        return new ManagedTarget(marker, type);
    }

    private void sendIconNotFound(CommandSender sender, PoiType type, String iconArg) {
        sendRendered(sender, PoiCommandMessage.ICON_NOT_FOUND, Map.of(
                "icon", iconArg,
                "type", type.id(),
                "icons", String.join(", ", type.icons().keySet())
        ));
    }

    private void sendLimitReached(CommandSender sender, PoiType type) {
        sendRendered(sender, PoiCommandMessage.LIMIT_REACHED, Map.of(
                "limit", Integer.toString(type.maxPerPlayer()),
                "type", type.id()
        ));
    }

    void sendKey(CommandSender sender, PoiCommandMessage key) {
        context.send(sender, msg(key));
    }

    private String msg(PoiCommandMessage key) {
        return context.settings().commandMessages().getOrDefault(key, key.fallback());
    }

    private void sendReplaced(CommandSender sender, PoiCommandMessage key, String placeholder, String value) {
        String bareKey = placeholder.startsWith("{") && placeholder.endsWith("}")
                ? placeholder.substring(1, placeholder.length() - 1) : placeholder;
        sendRendered(sender, key, Map.of(bareKey, value));
    }

    private void sendRendered(CommandSender sender, PoiCommandMessage key, Map<String, String> values) {
        context.send(sender, renderTemplate(msg(key), values));
    }

    private static String renderTemplate(String template, Map<String, String> values) {
        return PLACEHOLDER.matcher(template).replaceAll(match -> {
            String replacement = values.get(match.group(1));
            if (replacement == null) {
                return Matcher.quoteReplacement(match.group());
            }
            return Matcher.quoteReplacement(escapeTags(replacement));
        });
    }

    private static String escapeTags(String text) {
        return text.replace("<", "\\<");
    }
}
