package org.misqzy.controlmap.source.poi;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.source.poi.PoiCommandService.PoiCommandContext;
import org.misqzy.controlmap.source.poi.PoiCommandService.SenderSnapshot;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.AfterAction;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.Backend;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.BodyElement;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.ButtonSpec;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.ConfirmScreen;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.InputField;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.ItemBody;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.MultiActionScreen;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.OptionChoice;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.OptionField;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.PlainBody;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.Screen;
import org.misqzy.controlmap.source.poi.PoiDialogSpec.TextField;
import org.misqzy.controlmap.source.poi.config.PoiCommandMessage;
import org.misqzy.controlmap.source.poi.config.PoiSettings;
import org.misqzy.controlmap.source.poi.model.PoiAction;
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.model.PoiType;

/**
 * Rich, player-localized Minecraft 1.21.6+ Dialog UI for creating, browsing, editing,
 * localizing, moving, teleporting, and deleting POI markers, with seamless fallback to text commands.
 */
final class PoiDialogUi {
    private static final int DIALOG_PAGE_SIZE = 8;
    private static final int FORM_INPUT_WIDTH = 300;
    private static final int PRIMARY_BUTTON = 220;
    private static final int GRID_BUTTON = 155;
    private static final int EXIT_BUTTON = 140;

    private final PoiCommandContext context;
    private final PoiCommandService service;
    private final List<Backend> backends;

    PoiDialogUi(PoiCommandContext context, PoiCommandService service, Logger logger) {
        this(context, service, createDefaultBackends(context, logger));
    }

    private static List<Backend> createDefaultBackends(PoiCommandContext context, Logger logger) {
        return List.of(new PaperPoiDialogBackend(logger, () -> context.settings().preferCommandDialogs()));
    }

    PoiDialogUi(PoiCommandContext context, PoiCommandService service, List<Backend> backends) {
        this.context = context;
        this.service = service;
        this.backends = List.copyOf(backends);
    }

    boolean isEnabledAndSupported(Player player) {
        if (!context.settings().effectiveDialogsEnabled()) {
            return false;
        }
        return backends.stream().anyMatch(backend -> backend.isSupported(player));
    }

    boolean openMainMenu(Player player) {
        return showScreen(player, buildMainMenu(player));
    }

    boolean openCreateTypePicker(Player player) {
        List<PoiType> creatable = creatableTypes(player);
        if (creatable.isEmpty()) {
            service.sendKey(player, PoiCommandMessage.NO_PERMISSION);
            return true;
        }
        if (creatable.size() == 1) {
            return openCreateForm(player, creatable.getFirst());
        }
        return showScreen(player, buildCreateTypePicker(player, creatable));
    }

    boolean openCreateForm(Player player, PoiType type) {
        if (!PoiPermissions.hasActionPermission(player, type, PoiAction.CREATE)) {
            service.sendKey(player, PoiCommandMessage.NO_PERMISSION);
            return true;
        }
        return showScreen(player, buildCreateForm(player, type));
    }

    boolean openList(Player player, int page) {
        return showScreen(player, buildListScreen(player, page));
    }

    boolean openMarkerMenu(Player player, String markerId) {
        PoiMarker marker = context.registry().find(markerId).orElse(null);
        if (marker == null) {
            service.sendPoiNotFound(player, markerId);
            return true;
        }
        PoiType type = context.settings().findType(marker.typeId()).orElse(null);
        if (!PoiPermissions.canManage(player, marker, type)) {
            service.sendKey(player, PoiCommandMessage.NO_PERMISSION);
            return true;
        }
        return showScreen(player, buildMarkerScreen(player, marker, type));
    }

    boolean openEditForm(Player player, String markerId) {
        PoiMarker marker = context.registry().find(markerId).orElse(null);
        if (marker == null) {
            return openList(player, 1);
        }
        PoiType type = context.settings().findType(marker.typeId()).orElse(null);
        if (!PoiPermissions.canManage(player, marker, type, PoiAction.RENAME)) {
            service.sendKey(player, PoiCommandMessage.NO_PERMISSION);
            return true;
        }
        return showScreen(player, buildEditScreen(player, marker));
    }

    boolean openIconForm(Player player, String markerId) {
        PoiMarker marker = context.registry().find(markerId).orElse(null);
        if (marker == null) {
            return openList(player, 1);
        }
        PoiType type = context.settings().findType(marker.typeId()).orElse(null);
        if (type == null || !type.supportsMultipleIcons()
                || !PoiPermissions.canManage(player, marker, type, PoiAction.ICON)) {
            return openMarkerMenu(player, markerId);
        }
        return showScreen(player, buildIconScreen(player, marker, type));
    }

    boolean openLocaleForm(Player player, String markerId) {
        PoiMarker marker = context.registry().find(markerId).orElse(null);
        if (marker == null) {
            return openList(player, 1);
        }
        PoiType type = context.settings().findType(marker.typeId()).orElse(null);
        if (!PoiPermissions.canManage(player, marker, type, PoiAction.RENAME)) {
            service.sendKey(player, PoiCommandMessage.NO_PERMISSION);
            return true;
        }
        return showScreen(player, buildLocaleScreen(player, marker));
    }

    boolean openDeleteConfirm(Player player, String markerId) {
        PoiMarker marker = context.registry().find(markerId).orElse(null);
        if (marker == null) {
            return openList(player, 1);
        }
        PoiType type = context.settings().findType(marker.typeId()).orElse(null);
        if (!PoiPermissions.canManage(player, marker, type, PoiAction.DELETE)) {
            service.sendKey(player, PoiCommandMessage.NO_PERMISSION);
            return true;
        }
        return showScreen(player, buildDeleteConfirm(player, marker, type));
    }

    boolean openTypesView(Player player) {
        return showScreen(player, buildTypesScreen(player));
    }

    MultiActionScreen buildMainMenu(Player player) {
        List<PoiMarker> manageable = manageableMarkers(player);
        List<PoiType> creatable = creatableTypes(player);
        String posText = formatPlayerPosition(player);

        String headerDesc = "<gold><bold>" + esc(t(player, "main-title", "ControlMap · POI Manager")) + "</bold></gold>\n"
                + "<gray>" + esc(t(player, "main-subtitle", "Create, organize, and edit custom markers on the web map.")) + "</gray>\n"
                + "<dark_gray>" + esc(t(player, "field-location", "Location")) + ":</dark_gray> <aqua>" + esc(posText) + "</aqua>"
                + " <dark_gray>·</dark_gray> <dark_gray>" + esc(t(player, "btn-list", "My POIs")) + ":</dark_gray> <yellow>" + manageable.size() + "</yellow>";

        List<ButtonSpec> actions = new ArrayList<>();
        if (!creatable.isEmpty()) {
            String tip = "<green>" + esc(t(player, "tip-create", "Place a new POI marker at your current location")) + "</green>"
                    + "\n<gray>" + esc(posText) + "</gray>";
            actions.add(ButtonSpec.command(
                    "<green><bold>✚ " + esc(t(player, "btn-create", "Create POI")) + "</bold></green>",
                    tip,
                    GRID_BUTTON,
                    "poi menu create",
                    (p, inputs) -> openCreateTypePicker(p)
            ));
        }
        actions.add(ButtonSpec.command(
                "<aqua><bold>☰ " + esc(t(player, "btn-list", "My POIs")) + "</bold></aqua> <gray>(" + manageable.size() + ")</gray>",
                "<aqua>" + esc(t(player, "tip-list", "Browse, edit, move, teleport, or delete markers")) + "</aqua>",
                GRID_BUTTON,
                "poi menu list 1",
                (p, inputs) -> openList(p, 1)
        ));
        actions.add(ButtonSpec.command(
                "<yellow>★ " + esc(t(player, "btn-types", "Available types")) + "</yellow>",
                "<gray>" + esc(t(player, "tip-types", "View available POI types, icons, limits, and fees")) + "</gray>",
                GRID_BUTTON,
                "poi menu types",
                (p, inputs) -> openTypesView(p)
        ));
        actions.add(ButtonSpec.command(
                "<gray>⌘ " + esc(t(player, "btn-text-help", "Text commands")) + "</gray>",
                "<gray>" + esc(t(player, "tip-text-help", "Show classic /poi chat commands")) + "</gray>",
                GRID_BUTTON,
                "poi text",
                (p, inputs) -> {
                    closeDialogSafely(p);
                    service.sendKey(p, PoiCommandMessage.USAGE);
                }
        ));

        return new MultiActionScreen(
                "<gold><bold>" + esc(t(player, "main-title", "ControlMap · POI Manager")) + "</bold></gold>",
                List.of(new ItemBody(Material.COMPASS, headerDesc, 300)),
                List.of(),
                actions,
                2,
                null,
                AfterAction.NONE
        );
    }

    MultiActionScreen buildCreateTypePicker(Player player, List<PoiType> creatable) {
        String posText = formatPlayerPosition(player);
        String headerDesc = "<green><bold>" + esc(t(player, "create-pick-title", "Choose POI type")) + "</bold></green>\n"
                + "<gray>" + esc(t(player, "create-pick-body", "Select which type of POI marker to place at your current location:")) + "</gray>\n"
                + "<dark_gray>" + esc(t(player, "field-location", "Location")) + ":</dark_gray> <aqua>" + esc(posText) + "</aqua>";

        List<ButtonSpec> actions = new ArrayList<>();
        for (PoiType type : creatable) {
            int ownedCount = countOwnedOfType(player, type.id());
            boolean hasCost = context.isEconomyAvailable() && type.createCost() > 0 && !PoiPermissions.canBypassCost(player);
            String typeLabel = localizedTypeName(player, type);
            String label = "<gold><bold>" + esc(typeLabel) + "</bold></gold>"
                    + (hasCost ? " <yellow>· " + esc(context.formatMoney(type.createCost())) + "</yellow>" : "");
            StringBuilder tip = new StringBuilder();
            tip.append("<gold>").append(esc(typeLabel)).append("</gold> <dark_gray>[").append(esc(type.id())).append("]</dark_gray>");
            tip.append("\n<gray>").append(esc(t(player, "field-icon", "Icon"))).append(":</gray> <aqua>")
                    .append(esc(String.join(", ", type.icons().keySet()))).append("</aqua>");
            if (type.maxPerPlayer() > 0 && !PoiPermissions.canBypassLimit(player)) {
                tip.append("\n<gray>").append(esc(t(player, "field-limit", "Limit"))).append(":</gray> <yellow>")
                        .append(ownedCount).append("/").append(type.maxPerPlayer()).append("</yellow>");
            }
            if (hasCost) {
                tip.append("\n<gray>").append(esc(t(player, "field-cost", "Cost"))).append(":</gray> <yellow>")
                        .append(esc(context.formatMoney(type.createCost()))).append("</yellow>");
            }
            actions.add(ButtonSpec.command(
                    label,
                    tip.toString(),
                    GRID_BUTTON,
                    "poi menu create " + type.id(),
                    (p, inputs) -> openCreateForm(p, type)
            ));
        }
        return new MultiActionScreen(
                "<green><bold>" + esc(t(player, "create-pick-title", "Choose POI type")) + "</bold></green>",
                List.of(new ItemBody(Material.EMERALD, headerDesc, 300)),
                List.of(),
                actions,
                Math.min(2, Math.max(1, actions.size())),
                backButton(player, "poi menu", (p, inputs) -> openMainMenu(p)),
                AfterAction.NONE
        );
    }

    MultiActionScreen buildCreateForm(Player player, PoiType type) {
        PoiSettings settings = context.settings();
        List<InputField> inputs = new ArrayList<>();
        if (type.supportsMultipleIcons()) {
            List<OptionChoice> iconOptions = type.icons().keySet().stream()
                    .map(iconId -> new OptionChoice(iconId, "<aqua>" + esc(iconId) + "</aqua>", iconId.equals(type.defaultIcon())))
                    .toList();
            inputs.add(new OptionField("icon", "<aqua>" + esc(t(player, "field-icon", "Icon")) + "</aqua>",
                    iconOptions, FORM_INPUT_WIDTH));
        }
        boolean commandActionMode = settings.preferCommandDialogs() || !hasPaperBackend(player);
        inputs.add(new TextField("name", "<gold>" + esc(t(player, "field-name", "Name")) + "</gold> <gray>(" + esc(t(player, "optional", "optional")) + ")</gray>",
                "", settings.maxNameLength() > 0 ? settings.maxNameLength() : 64, FORM_INPUT_WIDTH));
        if (!commandActionMode) {
            inputs.add(new TextField("description", "<gold>" + esc(t(player, "field-description", "Description")) + "</gold> <gray>(" + esc(t(player, "optional", "optional")) + ")</gray>",
                    "", settings.maxDescriptionLength() > 0 ? settings.maxDescriptionLength() : 160,
                    FORM_INPUT_WIDTH, 3, 52));
        }

        String typeLabel = localizedTypeName(player, type);
        StringBuilder header = new StringBuilder();
        header.append("<green><bold>").append(esc(t(player, "create-title", "Create POI")))
                .append(":</bold></green> <gold>").append(esc(typeLabel)).append("</gold> <dark_gray>[")
                .append(esc(type.id())).append("]</dark_gray>");
        header.append("\n<gray>").append(esc(t(player, "field-location", "Location"))).append(":</gray> <aqua>")
                .append(esc(formatPlayerPosition(player))).append("</aqua>");
        if (context.isEconomyAvailable() && type.createCost() > 0 && !PoiPermissions.canBypassCost(player)) {
            header.append("\n<gray>").append(esc(t(player, "field-cost", "Cost"))).append(":</gray> <yellow>")
                    .append(esc(context.formatMoney(type.createCost()))).append("</yellow>");
        }
        if (type.maxPerPlayer() > 0 && !PoiPermissions.canBypassLimit(player)) {
            int ownedCount = countOwnedOfType(player, type.id());
            header.append(" <dark_gray>·</dark_gray> <gray>").append(esc(t(player, "field-limit", "Limit")))
                    .append(":</gray> <yellow>").append(ownedCount).append("/").append(type.maxPerPlayer()).append("</yellow>");
        }

        String commandTemplate = type.supportsMultipleIcons()
                ? "poi create " + type.id() + " icon:$(icon) $(name)"
                : "poi create " + type.id() + " $(name)";
        ButtonSpec createBtn = ButtonSpec.template(
                "<green><bold>✔ " + esc(t(player, "btn-confirm-create", "Create here")) + "</bold></green>",
                "<green>" + esc(t(player, "tip-create", "Place a new POI marker at your current location")) + "</green>",
                PRIMARY_BUTTON,
                commandTemplate,
                (p, values) -> {
                    String icon = values.get("icon");
                    String name = values.get("name");
                    String desc = values.get("description");
                    service.create(SenderSnapshot.capture(p), type.id(), icon,
                            name == null || name.isBlank() ? null : name,
                            desc == null || desc.isBlank() ? null : desc);
                }
        );
        return new MultiActionScreen(
                "<green><bold>" + esc(t(player, "create-title", "Create POI")) + "</bold></green> <dark_gray>·</dark_gray> <gold>" + esc(typeLabel) + "</gold>",
                List.of(new ItemBody(materialForType(type.id()), header.toString(), 300)),
                inputs,
                List.of(createBtn),
                1,
                backButton(player, "poi menu", (p, values) -> openMainMenu(p)),
                AfterAction.CLOSE
        );
    }

    MultiActionScreen buildListScreen(Player player, int requestedPage) {
        List<PoiMarker> all = manageableMarkers(player);
        int totalPages = Math.max(1, (all.size() + DIALOG_PAGE_SIZE - 1) / DIALOG_PAGE_SIZE);
        int page = Math.clamp(requestedPage, 1, totalPages);
        int from = (page - 1) * DIALOG_PAGE_SIZE;
        int to = Math.min(all.size(), from + DIALOG_PAGE_SIZE);

        List<ButtonSpec> actions = new ArrayList<>();
        PoiSettings settings = context.settings();
        for (int i = from; i < to; i++) {
            PoiMarker marker = all.get(i);
            PoiType type = settings.findType(marker.typeId()).orElse(null);
            String name = type != null ? marker.effectiveDefaultName(type) : marker.id();
            String typeLabel = type != null ? localizedTypeName(player, type) : marker.typeId();
            String coords = marker.worldName() + " (" + PoiMarker.formatCoord(marker.x()) + ", "
                    + PoiMarker.formatCoord(marker.y()) + ", " + PoiMarker.formatCoord(marker.z()) + ")";
            StringBuilder tooltip = new StringBuilder();
            tooltip.append("<gold><bold>").append(esc(name)).append("</bold></gold> <dark_gray>[").append(esc(marker.id())).append("]</dark_gray>");
            tooltip.append("\n<gray>").append(esc(t(player, "field-type", "Type"))).append(":</gray> <white>").append(esc(typeLabel)).append("</white>")
                    .append(" <dark_gray>·</dark_gray> <gray>").append(esc(t(player, "field-icon", "Icon"))).append(":</gray> <aqua>").append(esc(marker.iconId())).append("</aqua>");
            tooltip.append("\n<gray>").append(esc(t(player, "field-location", "Location"))).append(":</gray> <aqua>").append(esc(coords)).append("</aqua>");
            if (marker.description() != null && !marker.description().isBlank()) {
                tooltip.append("\n<italic><gray>").append(esc(marker.description())).append("</gray></italic>");
            }
            actions.add(ButtonSpec.command(
                    "<gold>" + esc(truncate(name, 18)) + "</gold> <dark_gray>#" + esc(marker.id()) + "</dark_gray>",
                    tooltip.toString(),
                    GRID_BUTTON,
                    "poi menu " + marker.id(),
                    (p, values) -> openMarkerMenu(p, marker.id())
            ));
        }
        if (page > 1) {
            int prev = page - 1;
            actions.add(ButtonSpec.command("<yellow>◀ " + esc(t(player, "btn-prev", "Previous")) + "</yellow>", null, GRID_BUTTON,
                    "poi menu list " + prev, (p, values) -> openList(p, prev)));
        }
        if (page < totalPages) {
            int next = page + 1;
            actions.add(ButtonSpec.command("<yellow>" + esc(t(player, "btn-next", "Next")) + " ▶</yellow>", null, GRID_BUTTON,
                    "poi menu list " + next, (p, values) -> openList(p, next)));
        }
        boolean fallbackBackOnly = false;
        if (actions.isEmpty()) {
            if (!creatableTypes(player).isEmpty()) {
                actions.add(ButtonSpec.command(
                        "<green><bold>✚ " + esc(t(player, "btn-create", "Create POI")) + "</bold></green>",
                        null,
                        PRIMARY_BUTTON,
                        "poi menu create",
                        (p, values) -> openCreateTypePicker(p)
                ));
            } else {
                actions.add(backButton(player, "poi menu", (p, values) -> openMainMenu(p)));
                fallbackBackOnly = true;
            }
        }

        String headerDesc = "<aqua><bold>" + esc(t(player, "list-title", "Manage POIs")) + "</bold></aqua>\n"
                + (all.isEmpty()
                ? "<gray>" + esc(t(player, "list-empty", "You do not have any manageable POI markers yet.")) + "</gray>"
                : "<gray>" + esc(t(player, "list-summary", "Page")) + " <white>" + page + "/" + totalPages
                + "</white> · <yellow>" + all.size() + "</yellow>. " + esc(t(player, "list-hint", "Click a marker to inspect or edit it.")) + "</gray>");

        return new MultiActionScreen(
                "<aqua><bold>" + esc(t(player, "list-title", "Manage POIs")) + "</bold></aqua>",
                List.of(new ItemBody(Material.FILLED_MAP, headerDesc, 300)),
                List.of(),
                actions,
                actions.size() == 1 ? 1 : 2,
                fallbackBackOnly ? null : backButton(player, "poi menu", (p, values) -> openMainMenu(p)),
                AfterAction.NONE
        );
    }

    MultiActionScreen buildMarkerScreen(Player player, PoiMarker marker, @Nullable PoiType type) {
        String displayName = type != null ? marker.effectiveDefaultName(type) : marker.id();
        String typeLabel = type != null ? localizedTypeName(player, type) : marker.typeId();
        String coords = marker.worldName() + " ("
                + PoiMarker.formatCoord(marker.x()) + ", "
                + PoiMarker.formatCoord(marker.y()) + ", "
                + PoiMarker.formatCoord(marker.z()) + ")";

        StringBuilder card = new StringBuilder();
        card.append("<gold><bold>").append(esc(displayName)).append("</bold></gold> <dark_gray>[")
                .append(esc(marker.id())).append("]</dark_gray>");
        card.append("\n<gray>").append(esc(t(player, "field-type", "Type"))).append(":</gray> <white>")
                .append(esc(typeLabel)).append("</white> <dark_gray>·</dark_gray> <gray>")
                .append(esc(t(player, "field-icon", "Icon"))).append(":</gray> <aqua>").append(esc(marker.iconId())).append("</aqua>");
        card.append("\n<gray>").append(esc(t(player, "field-location", "Location"))).append(":</gray> <aqua>")
                .append(esc(coords)).append("</aqua>");
        card.append("\n<gray>").append(esc(t(player, "field-owner", "Owner"))).append(":</gray> <white>")
                .append(esc(marker.ownerName())).append("</white>");
        if (marker.description() != null && !marker.description().isBlank()) {
            card.append("\n<gray>").append(esc(t(player, "field-description", "Description"))).append(":</gray> <italic><white>")
                    .append(esc(marker.description())).append("</white></italic>");
        }
        if (!marker.locales().isEmpty()) {
            card.append("\n<gray>").append(esc(t(player, "field-locale", "Locales"))).append(":</gray> <blue>")
                    .append(esc(String.join(", ", marker.locales().keySet()))).append("</blue>");
        }

        List<ButtonSpec> actions = new ArrayList<>();
        if (PoiPermissions.canManage(player, marker, type, PoiAction.RENAME)) {
            actions.add(ButtonSpec.command(
                    "<gold>✎ " + esc(t(player, "btn-edit", "Edit name / desc")) + "</gold>",
                    "<gray>" + esc(t(player, "edit-body", "Update name and popup description")) + "</gray>",
                    GRID_BUTTON,
                    "poi menu edit " + marker.id(),
                    (p, values) -> openEditForm(p, marker.id())
            ));
            actions.add(ButtonSpec.command(
                    "<blue>⚑ " + esc(t(player, "btn-locale", "Translations")) + "</blue>",
                    "<gray>" + esc(t(player, "locale-body", "Configure per-language marker names")) + "</gray>",
                    GRID_BUTTON,
                    "poi menu locale " + marker.id(),
                    (p, values) -> openLocaleForm(p, marker.id())
            ));
        }
        if (type != null && type.supportsMultipleIcons()
                && PoiPermissions.canManage(player, marker, type, PoiAction.ICON)) {
            actions.add(ButtonSpec.command(
                    "<aqua>✦ " + esc(t(player, "btn-icon", "Change icon")) + "</aqua>",
                    "<gray>" + esc(t(player, "tip-icon", "Choose a new icon for this POI marker")) + "</gray>",
                    GRID_BUTTON,
                    "poi menu icon " + marker.id(),
                    (p, values) -> openIconForm(p, marker.id())
            ));
        }
        if (PoiPermissions.canManage(player, marker, type, PoiAction.MOVE)) {
            String moveTip = "<yellow>" + esc(t(player, "tip-move-here", "Move this marker to your current location")) + "</yellow>"
                    + "\n<gray>" + esc(formatPlayerPosition(player)) + "</gray>";
            if (context.isEconomyAvailable() && type != null && type.moveCost() > 0 && !PoiPermissions.canBypassCost(player)) {
                moveTip += "\n<gray>" + esc(t(player, "field-cost", "Cost")) + ":</gray> <yellow>"
                        + esc(context.formatMoney(type.moveCost())) + "</yellow>";
            }
            actions.add(ButtonSpec.command(
                    "<yellow>◎ " + esc(t(player, "btn-move-here", "Move here")) + "</yellow>",
                    moveTip,
                    GRID_BUTTON,
                    "poi movehere " + marker.id(),
                    (p, values) -> {
                        service.moveToSender(SenderSnapshot.capture(p), marker.id());
                        openMarkerMenu(p, marker.id());
                    }
            ));
        }
        if (PoiPermissions.canTeleport(player)) {
            actions.add(ButtonSpec.command(
                    "<light_purple>➤ " + esc(t(player, "btn-tp", "Teleport")) + "</light_purple>",
                    "<light_purple>" + esc(coords) + "</light_purple>",
                    GRID_BUTTON,
                    "poi tp " + marker.id(),
                    (p, values) -> {
                        closeDialogSafely(p);
                        service.teleport(SenderSnapshot.capture(p), marker.id());
                    }
            ));
        }
        if (PoiPermissions.canManage(player, marker, type, PoiAction.DELETE)) {
            actions.add(ButtonSpec.command(
                    "<red>✖ " + esc(t(player, "btn-delete", "Delete POI")) + "</red>",
                    "<red>" + esc(t(player, "delete-title", "Delete POI?")) + "</red>",
                    GRID_BUTTON,
                    "poi menu delete " + marker.id(),
                    (p, values) -> openDeleteConfirm(p, marker.id())
            ));
        }
        boolean fallbackBackOnly = false;
        if (actions.isEmpty()) {
            actions.add(backButton(player, "poi menu list 1", (p, values) -> openList(p, 1)));
            fallbackBackOnly = true;
        }

        return new MultiActionScreen(
                "<gold><bold>" + esc(displayName) + "</bold></gold> <dark_gray>[" + esc(marker.id()) + "]</dark_gray>",
                List.of(new ItemBody(Material.LODESTONE, card.toString(), 310)),
                List.of(),
                actions,
                actions.size() == 1 ? 1 : 2,
                fallbackBackOnly ? null : backButton(player, "poi menu list 1", (p, values) -> openList(p, 1)),
                AfterAction.NONE
        );
    }

    MultiActionScreen buildEditScreen(Player player, PoiMarker marker) {
        PoiSettings settings = context.settings();
        List<InputField> inputs = List.of(
                new TextField("name", "<gold>" + esc(t(player, "field-name", "Name")) + "</gold>",
                        marker.customName() != null ? marker.customName() : "",
                        settings.maxNameLength() > 0 ? settings.maxNameLength() : 64, FORM_INPUT_WIDTH),
                new TextField("description", "<gold>" + esc(t(player, "field-description", "Description")) + "</gold>",
                        marker.description() != null ? marker.description() : "",
                        settings.maxDescriptionLength() > 0 ? settings.maxDescriptionLength() : 160,
                        FORM_INPUT_WIDTH, 3, 52)
        );

        String headerDesc = "<gold><bold>" + esc(t(player, "edit-title", "Edit POI")) + "</bold></gold> <dark_gray>[" + esc(marker.id()) + "]</dark_gray>\n"
                + "<gray>" + esc(t(player, "edit-body", "Update name and popup description. Leave description blank to clear it.")) + "</gray>";

        List<ButtonSpec> actions = new ArrayList<>();
        actions.add(ButtonSpec.template(
                "<green><bold>✔ " + esc(t(player, "btn-save", "Save changes")) + "</bold></green>",
                null,
                PRIMARY_BUTTON,
                "poi rename " + marker.id() + " $(name)",
                (p, values) -> {
                    String nextName = values.getOrDefault("name", "").strip();
                    String nextDesc = values.getOrDefault("description", "").strip();
                    String nextNameOrNull = nextName.isEmpty() ? null : nextName;
                    String nextDescOrNull = nextDesc.isEmpty() ? null : nextDesc;
                    if (!java.util.Objects.equals(nextNameOrNull, marker.customName())) {
                        service.rename(p, marker.id(), nextName);
                    }
                    if (!java.util.Objects.equals(nextDescOrNull, marker.description())) {
                        service.setDescription(p, marker.id(), nextDescOrNull);
                    }
                    openMarkerMenu(p, marker.id());
                }
        ));
        if (settings.preferCommandDialogs() || !hasPaperBackend(player)) {
            actions.add(ButtonSpec.template(
                    "<aqua>✔ " + esc(t(player, "btn-save-desc", "Save description")) + "</aqua>",
                    null,
                    PRIMARY_BUTTON,
                    "poi desc " + marker.id() + " $(description)",
                    (p, values) -> {
                        String nextDesc = values.getOrDefault("description", "").strip();
                        service.setDescription(p, marker.id(), nextDesc.isEmpty() ? null : nextDesc);
                        openMarkerMenu(p, marker.id());
                    }
            ));
        }

        return new MultiActionScreen(
                "<gold><bold>" + esc(t(player, "edit-title", "Edit POI")) + "</bold></gold> <dark_gray>·</dark_gray> <white>" + esc(marker.id()) + "</white>",
                List.of(new ItemBody(Material.NAME_TAG, headerDesc, 300)),
                inputs,
                actions,
                1,
                backButton(player, "poi menu " + marker.id(), (p, values) -> openMarkerMenu(p, marker.id())),
                AfterAction.NONE
        );
    }

    MultiActionScreen buildIconScreen(Player player, PoiMarker marker, PoiType type) {
        List<OptionChoice> options = type.icons().keySet().stream()
                .map(iconId -> new OptionChoice(iconId, "<aqua>" + esc(iconId) + "</aqua>",
                        iconId.equalsIgnoreCase(marker.iconId())))
                .toList();
        String headerDesc = "<aqua><bold>" + esc(t(player, "icon-title", "Change Icon")) + "</bold></aqua> <dark_gray>[" + esc(marker.id()) + "]</dark_gray>\n"
                + "<gray>" + esc(t(player, "icon-body", "Choose an icon for this POI:")) + " <white>" + esc(marker.iconId()) + "</white></gray>";

        ButtonSpec applyBtn = ButtonSpec.template(
                "<green><bold>✔ " + esc(t(player, "btn-apply", "Apply icon")) + "</bold></green>",
                null,
                PRIMARY_BUTTON,
                "poi icon " + marker.id() + " $(icon)",
                (p, values) -> {
                    String icon = values.get("icon");
                    if (icon != null && !icon.isBlank()) {
                        service.icon(p, marker.id(), icon);
                    }
                    openMarkerMenu(p, marker.id());
                }
        );
        return new MultiActionScreen(
                "<aqua><bold>" + esc(t(player, "icon-title", "Change Icon")) + "</bold></aqua>",
                List.of(new ItemBody(Material.PAINTING, headerDesc, 300)),
                List.of(new OptionField("icon", "<aqua>" + esc(t(player, "field-icon", "Icon")) + "</aqua>",
                        options, FORM_INPUT_WIDTH)),
                List.of(applyBtn),
                1,
                backButton(player, "poi menu " + marker.id(), (p, values) -> openMarkerMenu(p, marker.id())),
                AfterAction.NONE
        );
    }

    MultiActionScreen buildLocaleScreen(Player player, PoiMarker marker) {
        PoiSettings settings = context.settings();
        List<OptionChoice> localeChoices = new ArrayList<>();
        localeChoices.add(new OptionChoice("default", "<yellow>default</yellow>", true));
        for (String loc : settings.availableLocales()) {
            String existing = marker.locales().get(loc);
            String label = existing != null
                    ? "<blue>" + esc(loc) + "</blue> <gray>(" + esc(truncate(existing, 20)) + ")</gray>"
                    : "<blue>" + esc(loc) + "</blue>";
            localeChoices.add(new OptionChoice(loc, label, false));
        }

        StringBuilder headerDesc = new StringBuilder();
        headerDesc.append("<blue><bold>").append(esc(t(player, "locale-title", "Localized Name")))
                .append("</bold></blue> <dark_gray>[").append(esc(marker.id())).append("]</dark_gray>\n");
        headerDesc.append("<gray>").append(esc(t(player, "locale-body",
                "Select locale and enter name (leave blank or 'clear' to remove):"))).append("</gray>");
        if (!marker.locales().isEmpty()) {
            headerDesc.append("\n<dark_gray>");
            boolean first = true;
            for (var entry : marker.locales().entrySet()) {
                if (!first) {
                    headerDesc.append(" · ");
                }
                first = false;
                headerDesc.append(esc(entry.getKey())).append("=</dark_gray><white>").append(esc(entry.getValue())).append("</white><dark_gray>");
            }
            headerDesc.append("</dark_gray>");
        }

        ButtonSpec applyBtn = ButtonSpec.template(
                "<green><bold>✔ " + esc(t(player, "btn-save", "Save")) + "</bold></green>",
                null,
                PRIMARY_BUTTON,
                "poi locale " + marker.id() + " $(locale) $(value)",
                (p, values) -> {
                    String loc = values.getOrDefault("locale", "default");
                    String val = values.getOrDefault("value", "").strip();
                    service.locale(p, marker.id(), loc, val.isEmpty() ? "clear" : val);
                    openMarkerMenu(p, marker.id());
                }
        );
        return new MultiActionScreen(
                "<blue><bold>" + esc(t(player, "locale-title", "Localized Name")) + "</bold></blue>",
                List.of(new ItemBody(Material.WRITABLE_BOOK, headerDesc.toString(), 300)),
                List.of(
                        new OptionField("locale", "<blue>" + esc(t(player, "field-locale", "Locale")) + "</blue>",
                                localeChoices, FORM_INPUT_WIDTH),
                        new TextField("value", "<gold>" + esc(t(player, "field-name", "Name")) + "</gold>", "",
                                settings.maxNameLength() > 0 ? settings.maxNameLength() : 64, FORM_INPUT_WIDTH)
                ),
                List.of(applyBtn),
                1,
                backButton(player, "poi menu " + marker.id(), (p, values) -> openMarkerMenu(p, marker.id())),
                AfterAction.NONE
        );
    }

    ConfirmScreen buildDeleteConfirm(Player player, PoiMarker marker, @Nullable PoiType type) {
        String displayName = type != null ? marker.effectiveDefaultName(type) : marker.id();
        String warning = "<red><bold>" + esc(t(player, "delete-title", "Delete POI?")) + "</bold></red>\n"
                + "<gray>" + esc(t(player, "delete-body", "Are you sure you want to delete"))
                + "</gray> <gold><bold>" + esc(displayName) + "</bold></gold> <dark_gray>[" + esc(marker.id()) + "]</dark_gray><gray>?</gray>";
        return new ConfirmScreen(
                "<red><bold>" + esc(t(player, "delete-title", "Delete POI?")) + "</bold></red>",
                List.of(new ItemBody(Material.BARRIER, warning, 300)),
                List.of(),
                ButtonSpec.command(
                        "<red><bold>✖ " + esc(t(player, "btn-confirm-delete", "Yes, delete")) + "</bold></red>",
                        null,
                        EXIT_BUTTON,
                        "poi delete " + marker.id(),
                        (p, values) -> {
                            service.delete(p, marker.id());
                            openList(p, 1);
                        }
                ),
                ButtonSpec.command(
                        "<gray>" + esc(t(player, "btn-cancel", "Cancel")) + "</gray>",
                        null,
                        EXIT_BUTTON,
                        "poi menu " + marker.id(),
                        (p, values) -> openMarkerMenu(p, marker.id())
                ),
                AfterAction.NONE
        );
    }

    MultiActionScreen buildTypesScreen(Player player) {
        List<PoiType> visible = context.settings().types().values().stream()
                .filter(type -> PoiPermissions.hasAnyTypeAccess(player, type))
                .toList();
        List<BodyElement> body = new ArrayList<>();
        body.add(new ItemBody(Material.BOOK,
                "<yellow><bold>" + esc(t(player, "types-title", "Available POI Types")) + "</bold></yellow>\n"
                        + "<gray>" + esc(t(player, "tip-types", "Available POI types, icons, limits, and fees.")) + "</gray>",
                300));
        if (visible.isEmpty()) {
            body.add(new PlainBody("<gray>" + esc(t(player, "types-empty", "No POI types available for you.")) + "</gray>", 320));
        } else {
            for (PoiType type : visible) {
                StringBuilder line = new StringBuilder();
                line.append("<gold><bold>").append(esc(localizedTypeName(player, type))).append("</bold></gold>")
                        .append(" <dark_gray>[").append(esc(type.id())).append("]</dark_gray>")
                        .append(" <gray>·</gray> <aqua>").append(esc(String.join(", ", type.icons().keySet()))).append("</aqua>");
                if (type.maxPerPlayer() > 0) {
                    line.append(" <gray>· ").append(esc(t(player, "field-limit", "Limit"))).append(":</gray> <yellow>")
                            .append(countOwnedOfType(player, type.id())).append("/").append(type.maxPerPlayer()).append("</yellow>");
                }
                if (context.isEconomyAvailable() && type.createCost() > 0) {
                    line.append(" <gray>· ").append(esc(t(player, "field-cost", "Cost"))).append(":</gray> <yellow>")
                            .append(esc(context.formatMoney(type.createCost()))).append("</yellow>");
                }
                body.add(new PlainBody(line.toString(), 320));
            }
        }
        List<ButtonSpec> actions = new ArrayList<>();
        for (PoiType type : creatableTypes(player)) {
            actions.add(ButtonSpec.command(
                    "<green>✚ " + esc(t(player, "btn-create-type", "Create")) + " " + esc(localizedTypeName(player, type)) + "</green>",
                    null,
                    GRID_BUTTON,
                    "poi menu create " + type.id(),
                    (p, values) -> openCreateForm(p, type)
            ));
        }
        boolean fallbackBackOnly = false;
        if (actions.isEmpty()) {
            actions.add(backButton(player, "poi menu", (p, values) -> openMainMenu(p)));
            fallbackBackOnly = true;
        }
        return new MultiActionScreen(
                "<yellow><bold>" + esc(t(player, "types-title", "Available POI Types")) + "</bold></yellow>",
                body,
                List.of(),
                actions,
                actions.size() == 1 ? 1 : 2,
                fallbackBackOnly ? null : backButton(player, "poi menu", (p, values) -> openMainMenu(p)),
                AfterAction.NONE
        );
    }

    private boolean hasPaperBackend(Player player) {
        return backends.stream().anyMatch(b -> b.name().equals("paper-dialog") && b.isSupported(player));
    }

    private boolean showScreen(Player player, Screen screen) {
        if (!context.isActive() || !context.settings().effectiveDialogsEnabled()) {
            return false;
        }
        for (Backend backend : backends) {
            if (backend.isSupported(player) && backend.show(player, screen)) {
                return true;
            }
        }
        return false;
    }

    private String localizedTypeName(Player player, PoiType type) {
        String locale = context.playerLocale(player);
        if (locale != null && !locale.isBlank()) {
            String localized = type.findLocaleName(locale);
            if (localized != null && !localized.isBlank()) {
                return localized;
            }
        }
        return type.defaultName();
    }

    private static void closeDialogSafely(Player player) {
        try {
            player.getClass().getMethod("closeDialog").invoke(player);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
    }

    private List<PoiType> creatableTypes(Player player) {
        return context.settings().types().values().stream()
                .filter(type -> PoiPermissions.hasActionPermission(player, type, PoiAction.CREATE))
                .toList();
    }

    private List<PoiMarker> manageableMarkers(Player player) {
        PoiSettings settings = context.settings();
        return context.registry().all().stream()
                .filter(marker -> PoiPermissions.canManage(player, marker, settings.findType(marker.typeId()).orElse(null)))
                .toList();
    }

    private int countOwnedOfType(Player player, String typeId) {
        int count = 0;
        for (PoiMarker marker : context.registry().all()) {
            if (marker.typeId().equalsIgnoreCase(typeId) && player.getUniqueId().equals(marker.ownerUuid())) {
                count++;
            }
        }
        return count;
    }

    private ButtonSpec backButton(Player player, String command,
                                  java.util.function.BiConsumer<Player, Map<String, String>> callback) {
        return ButtonSpec.command("<gray>← " + esc(t(player, "btn-back", "Back")) + "</gray>",
                null, EXIT_BUTTON, command, callback);
    }

    private String t(Player player, String key, String fallback) {
        return context.dialogText(player, key, fallback);
    }

    private static String esc(@Nullable String text) {
        return PoiDialogSpec.escapeMiniMessage(text);
    }

    private static String truncate(String value, int maxChars) {
        return value.length() <= maxChars ? value : value.substring(0, Math.max(1, maxChars - 1)) + "…";
    }

    private static String formatPlayerPosition(Player player) {
        try {
            Location loc = player.getLocation();
            if (loc != null) {
                World world = loc.getWorld();
                String worldName = world != null ? world.getName() : "world";
                return worldName + " (" + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ")";
            }
        } catch (Throwable ignored) {
        }
        return "—";
    }

    private static Material materialForType(String typeId) {
        return switch (typeId.toLowerCase(Locale.ROOT)) {
            case "statue" -> Material.ARMOR_STAND;
            case "landmark" -> Material.BEACON;
            case "shop", "market" -> Material.EMERALD;
            case "arena", "pvp" -> Material.DIAMOND_SWORD;
            case "port", "harbor" -> Material.OAK_BOAT;
            default -> Material.LODESTONE;
        };
    }
}
