package org.misqzy.controlmap.source.poi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.source.poi.PoiCommandService.PoiCommandContext;
import org.misqzy.controlmap.source.poi.PoiCommandService.SenderSnapshot;
import org.misqzy.controlmap.source.poi.config.PoiCommandMessage;
import org.misqzy.controlmap.source.poi.model.PoiAction;
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.model.PoiType;

final class PoiCommandHandler implements CommandExecutor, TabCompleter {
    private static final List<String> SUBCOMMANDS = List.of(
            "menu", "gui", "text", "create", "move", "movehere", "rename", "desc",
            "locale", "icon", "delete", "list", "info", "types", "tp"
    );

    private static final List<String> MENU_SUBCOMMANDS = List.of(
            "create", "list", "edit", "icon", "locale", "delete", "types"
    );

    private final PoiCommandContext context;
    private final PoiCommandService service;
    private final PoiDialogUi dialogUi;

    PoiCommandHandler(PoiCommandContext context) {
        this(context, Logger.getLogger("ControlMap-POI"));
    }

    PoiCommandHandler(PoiCommandContext context, Logger logger) {
        this.context = context;
        this.service = new PoiCommandService(context);
        this.dialogUi = new PoiDialogUi(context, service, logger);
    }

    PoiCommandHandler(PoiCommandContext context, PoiDialogUi dialogUi) {
        this.context = context;
        this.service = new PoiCommandService(context);
        this.dialogUi = dialogUi;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String alias, String[] args) {
        if (!context.isActive()) {
            return true;
        }
        if (args.length == 0) {
            if (sender instanceof Player player && dialogUi.openMainMenu(player)) {
                return true;
            }
            service.sendKey(sender, PoiCommandMessage.USAGE);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "menu", "gui" -> handleMenu(sender, args);
            case "text", "help" -> service.sendKey(sender, PoiCommandMessage.USAGE);
            case "create" -> handleCreate(sender, args);
            case "move" -> handleMove(sender, args);
            case "movehere" -> {
                if (args.length != 2) {
                    service.sendKey(sender, PoiCommandMessage.USAGE);
                } else {
                    service.moveToSender(SenderSnapshot.capture(sender), args[1]);
                }
            }
            case "rename" -> {
                if (args.length < 2) {
                    service.sendKey(sender, PoiCommandMessage.USAGE);
                } else if (args.length == 2) {
                    service.rename(sender, args[1], "");
                } else {
                    service.rename(sender, args[1], String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
                }
            }
            case "desc", "description" -> {
                if (args.length < 2) {
                    service.sendKey(sender, PoiCommandMessage.USAGE);
                } else if (args.length == 2) {
                    service.setDescription(sender, args[1], "clear");
                } else {
                    service.setDescription(sender, args[1], String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
                }
            }
            case "locale" -> {
                if (args.length < 3) {
                    service.sendKey(sender, PoiCommandMessage.USAGE);
                } else if (args.length == 3) {
                    service.locale(sender, args[1], args[2], "clear");
                } else {
                    service.locale(sender, args[1], args[2], String.join(" ", Arrays.copyOfRange(args, 3, args.length)));
                }
            }
            case "icon" -> {
                if (args.length != 3) {
                    service.sendKey(sender, PoiCommandMessage.USAGE);
                } else {
                    service.icon(sender, args[1], args[2]);
                }
            }
            case "delete" -> {
                if (args.length != 2) {
                    service.sendKey(sender, PoiCommandMessage.USAGE);
                } else {
                    service.delete(sender, args[1]);
                }
            }
            case "list" -> handleList(sender, args);
            case "info" -> {
                if (args.length != 2) {
                    service.sendKey(sender, PoiCommandMessage.USAGE);
                } else {
                    service.info(sender, args[1]);
                }
            }
            case "types" -> service.types(sender);
            case "tp" -> {
                if (args.length != 2) {
                    service.sendKey(sender, PoiCommandMessage.USAGE);
                } else {
                    service.teleport(SenderSnapshot.capture(sender), args[1]);
                }
            }
            default -> service.sendKey(sender, PoiCommandMessage.USAGE);
        }
        return true;
    }

    private void handleMenu(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            service.sendKey(sender, PoiCommandMessage.USAGE);
            return;
        }
        boolean opened;
        if (args.length == 1) {
            opened = dialogUi.openMainMenu(player);
        } else {
            String target = args[1].toLowerCase(Locale.ROOT);
            opened = switch (target) {
                case "create" -> {
                    if (args.length >= 3) {
                        PoiType type = context.settings().findType(args[2]).orElse(null);
                        if (type == null) {
                            service.sendTypeNotFound(player, args[2]);
                            yield true;
                        }
                        yield dialogUi.openCreateForm(player, type);
                    }
                    yield dialogUi.openCreateTypePicker(player);
                }
                case "list" -> dialogUi.openList(player, args.length >= 3 ? parsePage(args[2]) : 1);
                case "edit" -> {
                    if (args.length < 3) {
                        service.sendKey(player, PoiCommandMessage.USAGE);
                        yield true;
                    }
                    yield dialogUi.openEditForm(player, args[2]);
                }
                case "icon" -> {
                    if (args.length < 3) {
                        service.sendKey(player, PoiCommandMessage.USAGE);
                        yield true;
                    }
                    yield dialogUi.openIconForm(player, args[2]);
                }
                case "locale" -> {
                    if (args.length < 3) {
                        service.sendKey(player, PoiCommandMessage.USAGE);
                        yield true;
                    }
                    yield dialogUi.openLocaleForm(player, args[2]);
                }
                case "delete" -> {
                    if (args.length < 3) {
                        service.sendKey(player, PoiCommandMessage.USAGE);
                        yield true;
                    }
                    yield dialogUi.openDeleteConfirm(player, args[2]);
                }
                case "types" -> dialogUi.openTypesView(player);
                default -> dialogUi.openMarkerMenu(player, args[1]);
            };
        }
        if (!opened) {
            service.sendKey(player, PoiCommandMessage.DIALOG_UNAVAILABLE);
            if (args.length >= 2 && args[1].equalsIgnoreCase("list")) {
                service.list(player, null, null, args.length >= 3 ? parsePage(args[2]) : 1);
            } else if (args.length == 2 && context.registry().find(args[1]).isPresent()) {
                service.info(player, args[1]);
            } else {
                service.sendKey(player, PoiCommandMessage.USAGE);
            }
        }
    }

    private void handleList(CommandSender sender, String[] args) {
        String typeFilter = null;
        String ownerFilter = null;
        int page = 1;
        for (int i = 1; i < args.length; i++) {
            String token = args[i];
            if (token.toLowerCase(Locale.ROOT).startsWith("owner:") && token.length() > "owner:".length()) {
                ownerFilter = token.substring("owner:".length());
            } else if (isPositiveInteger(token)) {
                page = parsePage(token);
            } else if (typeFilter == null) {
                typeFilter = token;
            }
        }
        service.list(sender, typeFilter, ownerFilter, page);
    }

    private static boolean isPositiveInteger(String raw) {
        if (raw.isEmpty()) {
            return false;
        }
        for (int i = 0; i < raw.length(); i++) {
            if (!Character.isDigit(raw.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static int parsePage(String raw) {
        try {
            return Math.max(1, Integer.parseInt(raw));
        } catch (NumberFormatException ignored) {
            return 1;
        }
    }

    private void handleCreate(CommandSender sender, String[] args) {
        if (args.length < 2) {
            service.sendKey(sender, PoiCommandMessage.USAGE);
            return;
        }
        String typeArg = args[1];
        String iconArg = null;
        int nameStart = 2;
        if (args.length >= 3 && args[2].toLowerCase(Locale.ROOT).startsWith("icon:")) {
            iconArg = args[2].substring("icon:".length());
            nameStart = 3;
        }
        String customName = args.length > nameStart
                ? String.join(" ", Arrays.copyOfRange(args, nameStart, args.length))
                : null;
        service.create(SenderSnapshot.capture(sender), typeArg, iconArg, customName);
    }

    private void handleMove(CommandSender sender, String[] args) {
        if (args.length == 2) {
            service.moveToSender(SenderSnapshot.capture(sender), args[1]);
            return;
        }
        if (args.length == 5 || args.length == 6) {
            try {
                double x = Double.parseDouble(args[2]);
                double y = Double.parseDouble(args[3]);
                double z = Double.parseDouble(args[4]);
                String worldArg = args.length == 6 ? args[5] : null;
                service.moveToCoords(SenderSnapshot.capture(sender), args[1], x, y, z, worldArg);
            } catch (NumberFormatException exception) {
                service.sendKey(sender, PoiCommandMessage.USAGE);
            }
            return;
        }
        service.sendKey(sender, PoiCommandMessage.USAGE);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!context.isActive()) {
            return List.of();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return SUBCOMMANDS.stream()
                    .filter(sub -> sub.startsWith(prefix))
                    .filter(sub -> !sub.equals("tp") || PoiPermissions.canTeleport(sender))
                    .toList();
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            return switch (sub) {
                case "create" -> context.settings().types().values().stream()
                        .filter(type -> PoiPermissions.hasActionPermission(sender, type, PoiAction.CREATE))
                        .map(PoiType::id)
                        .filter(id -> id.startsWith(prefix))
                        .sorted()
                        .toList();
                case "list" -> context.settings().types().values().stream()
                        .filter(type -> PoiPermissions.hasAnyTypeAccess(sender, type))
                        .map(PoiType::id)
                        .filter(id -> id.startsWith(prefix))
                        .sorted()
                        .toList();
                case "move", "movehere" -> manageableMarkerIds(sender, PoiAction.MOVE, prefix);
                case "rename", "desc", "description", "locale" -> manageableMarkerIds(sender, PoiAction.RENAME, prefix);
                case "icon" -> manageableMarkerIds(sender, PoiAction.ICON, prefix);
                case "delete" -> manageableMarkerIds(sender, PoiAction.DELETE, prefix);
                case "info" -> manageableMarkerIds(sender, null, prefix);
                case "menu", "gui" -> {
                    var options = new java.util.ArrayList<String>();
                    for (String menuSub : MENU_SUBCOMMANDS) {
                        if (menuSub.startsWith(prefix)) {
                            options.add(menuSub);
                        }
                    }
                    options.addAll(manageableMarkerIds(sender, null, prefix));
                    yield options;
                }
                case "tp" -> PoiPermissions.canTeleport(sender)
                        ? context.registry().all().stream().map(PoiMarker::id)
                        .filter(id -> id.toLowerCase(Locale.ROOT).startsWith(prefix)).sorted().toList()
                        : List.of();
                default -> List.of();
            };
        }
        if (args.length == 3) {
            if (sub.equals("create")) {
                return context.settings().findType(args[1])
                        .filter(type -> PoiPermissions.hasActionPermission(sender, type, PoiAction.CREATE))
                        .filter(PoiType::supportsMultipleIcons)
                        .map(type -> type.icons().keySet().stream()
                                .map(id -> "icon:" + id)
                                .filter(opt -> opt.startsWith(prefix))
                                .sorted()
                                .toList())
                        .orElse(List.of());
            }
            if (sub.equals("icon")) {
                return context.registry().find(args[1])
                        .flatMap(marker -> context.settings().findType(marker.typeId())
                                .filter(type -> PoiPermissions.canManage(sender, marker, type, PoiAction.ICON)))
                        .map(type -> type.icons().keySet().stream()
                                .filter(id -> id.startsWith(prefix))
                                .sorted()
                                .toList())
                        .orElse(List.of());
            }
            if (sub.equals("locale")) {
                if (context.registry().find(args[1]).filter(marker -> PoiPermissions.canManage(
                        sender, marker, context.settings().findType(marker.typeId()).orElse(null), PoiAction.RENAME)).isEmpty()) {
                    return List.of();
                }
                List<String> locales = new ArrayList<>();
                locales.add("default");
                locales.addAll(context.settings().availableLocales());
                return locales.stream().filter(l -> l.startsWith(prefix)).sorted().toList();
            }
            if (sub.equals("menu") || sub.equals("gui")) {
                String menuSub = args[1].toLowerCase(Locale.ROOT);
                return switch (menuSub) {
                    case "create" -> context.settings().types().values().stream()
                            .filter(type -> PoiPermissions.hasActionPermission(sender, type, PoiAction.CREATE))
                            .map(PoiType::id)
                            .filter(id -> id.startsWith(prefix))
                            .sorted()
                            .toList();
                    case "edit", "locale" -> manageableMarkerIds(sender, PoiAction.RENAME, prefix);
                    case "icon" -> manageableMarkerIds(sender, PoiAction.ICON, prefix);
                    case "delete" -> manageableMarkerIds(sender, PoiAction.DELETE, prefix);
                    default -> List.of();
                };
            }
        }
        if (args.length == 6 && sub.equals("move")) {
            PoiMarker marker = context.registry().find(args[1]).orElse(null);
            PoiType type = marker == null ? null : context.settings().findType(marker.typeId()).orElse(null);
            if (marker == null || !PoiPermissions.canManage(sender, marker, type, PoiAction.MOVE)) {
                return List.of();
            }
            return Bukkit.getWorlds().stream()
                    .map(World::getName)
                    .filter(name -> !context.settings().ignoredWorlds().contains(name.toLowerCase(Locale.ROOT)))
                    .filter(name -> type == null || type.isWorldAllowed(name))
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .sorted()
                    .toList();
        }
        return List.of();
    }

    private List<String> manageableMarkerIds(CommandSender sender, @Nullable PoiAction action, String prefix) {
        return context.registry().all().stream()
                .filter(marker -> PoiPermissions.canManage(sender, marker,
                        context.settings().findType(marker.typeId()).orElse(null), action))
                .map(PoiMarker::id)
                .filter(id -> id.toLowerCase(Locale.ROOT).startsWith(prefix))
                .sorted()
                .toList();
    }
}
