package org.misqzy.controlmap.plugin;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.module.DebugInfo;
import org.misqzy.controlmap.plugin.config.CommandMessage;
import org.misqzy.controlmap.plugin.config.CoreSettings;

final class ControlMapCommand implements CommandExecutor, TabCompleter {
    private static final String RELOAD_PERMISSION = "controlmap.reload";
    private static final String RESCAN_PERMISSION = "controlmap.rescan";
    private static final String STATUS_PERMISSION = "controlmap.status";
    private static final String MODULES_PERMISSION = "controlmap.modules";
    private static final String DEBUG_PERMISSION = "controlmap.debug";
    private static final String BACKUP_PERMISSION = "controlmap.backup";

    private final ControlContext context;

    ControlMapCommand(ControlMapPlugin plugin) {
        this(new PluginControlContext(plugin));
    }

    ControlMapCommand(ControlContext context) {
        this.context = context;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String alias, String[] args) {
        String action = args.length >= 1 ? args[0].toLowerCase(Locale.ROOT) : "";
        switch (action) {
            case "status" -> {
                if (!sender.hasPermission(STATUS_PERMISSION)) {
                    context.send(sender, CommandMessage.NO_PERMISSION);
                } else if (args.length != 1) {
                    context.send(sender, CommandMessage.USAGE);
                } else {
                    sendStatus(sender);
                }
            }
            case "modules" -> {
                if (!sender.hasPermission(MODULES_PERMISSION)) {
                    context.send(sender, CommandMessage.NO_PERMISSION);
                } else if (args.length != 1) {
                    context.send(sender, CommandMessage.USAGE);
                } else {
                    sendModules(sender);
                }
            }
            case "reload" -> {
                if (!sender.hasPermission(RELOAD_PERMISSION)) {
                    context.send(sender, CommandMessage.NO_PERMISSION);
                } else if (args.length != 1) {
                    context.send(sender, CommandMessage.USAGE);
                } else {
                    context.reloadSettings(sender);
                }
            }
            case "rescan" -> {
                if (!sender.hasPermission(RESCAN_PERMISSION)) {
                    context.send(sender, CommandMessage.NO_PERMISSION);
                } else if (args.length != 1) {
                    context.send(sender, CommandMessage.USAGE);
                } else if (context.requestFullRescan()) {
                    context.send(sender, CommandMessage.RESCAN_STARTED);
                } else {
                    context.send(sender, CommandMessage.STATUS_INACTIVE);
                }
            }
            case "debug" -> {
                if (!sender.hasPermission(DEBUG_PERMISSION)) {
                    context.send(sender, CommandMessage.NO_PERMISSION);
                } else if (args.length < 2) {
                    context.send(sender, CommandMessage.DEBUG_USAGE);
                } else {
                    sendDebug(sender, String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
                }
            }
            case "backup" -> {
                if (!sender.hasPermission(BACKUP_PERMISSION)) {
                    context.send(sender, CommandMessage.NO_PERMISSION);
                } else if (args.length == 1 || (args.length == 2 && args[1].equalsIgnoreCase("create"))) {
                    context.createBackup(sender);
                } else if (args.length == 2 && args[1].equalsIgnoreCase("list")) {
                    sendBackupList(sender);
                } else {
                    context.send(sender, CommandMessage.USAGE);
                }
            }
            case "export" -> {
                if (!sender.hasPermission(BACKUP_PERMISSION)) {
                    context.send(sender, CommandMessage.NO_PERMISSION);
                } else if (args.length == 1) {
                    context.exportMarkers(sender, "poi");
                } else if (args.length == 2) {
                    context.exportMarkers(sender, args[1]);
                } else {
                    context.send(sender, CommandMessage.EXPORT_USAGE);
                }
            }
            case "import" -> {
                if (!sender.hasPermission(BACKUP_PERMISSION)) {
                    context.send(sender, CommandMessage.NO_PERMISSION);
                } else if (args.length == 2) {
                    context.importMarkers(sender, args[1], false);
                } else if (args.length == 3 && args[2].equalsIgnoreCase("--replace")) {
                    context.importMarkers(sender, args[1], true);
                } else {
                    context.send(sender, CommandMessage.IMPORT_USAGE);
                }
            }
            default -> {
                if (hasAnyPermission(sender)) {
                    context.send(sender, CommandMessage.USAGE);
                } else {
                    context.send(sender, CommandMessage.NO_PERMISSION);
                }
            }
        }
        return true;
    }

    private static boolean hasAnyPermission(CommandSender sender) {
        return sender.hasPermission(STATUS_PERMISSION)
                || sender.hasPermission(MODULES_PERMISSION)
                || sender.hasPermission(RELOAD_PERMISSION)
                || sender.hasPermission(RESCAN_PERMISSION)
                || sender.hasPermission(DEBUG_PERMISSION)
                || sender.hasPermission(BACKUP_PERMISSION);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return List.of("reload", "rescan", "status", "modules", "debug", "backup", "export", "import").stream()
                    .filter(action -> action.startsWith(prefix))
                    .filter(action -> sender.hasPermission(switch (action) {
                        case "reload" -> RELOAD_PERMISSION;
                        case "rescan" -> RESCAN_PERMISSION;
                        case "modules" -> MODULES_PERMISSION;
                        case "debug" -> DEBUG_PERMISSION;
                        case "backup", "export", "import" -> BACKUP_PERMISSION;
                        default -> STATUS_PERMISSION;
                    }))
                    .toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("backup") && sender.hasPermission(BACKUP_PERMISSION)) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return List.of("create", "list").stream()
                    .filter(sub -> sub.startsWith(prefix))
                    .toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("export") && sender.hasPermission(BACKUP_PERMISSION)) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return context.transferableSourceIds().stream()
                    .filter(id -> id.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("import") && sender.hasPermission(BACKUP_PERMISSION)) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return context.listExportFiles().stream()
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .toList();
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("import") && sender.hasPermission(BACKUP_PERMISSION)) {
            String prefix = args[2].toLowerCase(Locale.ROOT);
            return "--replace".startsWith(prefix) ? List.of("--replace") : List.of();
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("debug") && sender.hasPermission(DEBUG_PERMISSION)) {
            String joined = String.join(" ", Arrays.copyOfRange(args, 1, args.length)).toLowerCase(Locale.ROOT);
            int prefixLen = args.length == 2 ? 0 : joined.length() - args[args.length - 1].length();
            return context.debugCompletions().stream()
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(joined))
                    .map(name -> prefixLen > 0 && name.length() > prefixLen ? name.substring(prefixLen) : name)
                    .distinct()
                    .sorted()
                    .toList();
        }
        return List.of();
    }

    private void sendStatus(CommandSender sender) {
        var settings = context.settings();
        var stats = context.lastUpdate();
        String lastError = context.lastError();
        if (!context.isEngineActive()) {
            context.send(sender, CommandMessage.STATUS_INACTIVE);
        } else if (stats == null) {
            context.send(sender, CommandMessage.STATUS_WAITING);
        } else {
            String message = settings.commandMessages().get(CommandMessage.STATUS)
                    .replace("{mode}", settings.commandMessages().get(stats.full() ? CommandMessage.STATUS_FULL : CommandMessage.STATUS_DELTA))
                    .replace("{age}", Long.toString(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - stats.completedAt())))
                    .replace("{scanned}", Integer.toString(stats.scannedEntities()))
                    .replace("{entities}", Integer.toString(stats.totalEntities()))
                    .replace("{plots}", Long.toString(stats.totalClaims()))
                    .replace("{ticks}", Integer.toString(stats.captureTicks()))
                    .replace("{capture}", milliseconds(stats.captureNanos()))
                    .replace("{process}", milliseconds(stats.processNanos()))
                    .replace("{publish}", milliseconds(stats.publishNanos()));
            context.send(sender, message);
        }
        if (lastError != null) {
            context.send(sender, settings.commandMessages().get(CommandMessage.STATUS_ERROR)
                    .replace("{error}", escapeTags(lastError)));
        }
        UpdateChecker.UpdateStatus updateStatus = context.updateStatus();
        if (updateStatus != null) {
            switch (updateStatus.state()) {
                case UPDATE_AVAILABLE -> {
                    UpdateChecker.ReleaseInfo release = updateStatus.availableUpdate();
                    if (release != null) {
                        context.send(sender, settings.commandMessages().get(CommandMessage.STATUS_UPDATE_AVAILABLE)
                                .replace("{latest}", escapeTags(release.version()))
                                .replace("{current}", escapeTags(updateStatus.currentVersion()))
                                .replace("{url}", escapeTags(release.url())));
                    }
                }
                case UP_TO_DATE -> context.send(sender, settings.commandMessages().get(CommandMessage.STATUS_UPDATE_UP_TO_DATE)
                        .replace("{current}", escapeTags(updateStatus.currentVersion())));
                case CHECKING -> context.send(sender, settings.commandMessages().get(CommandMessage.STATUS_UPDATE_CHECKING)
                        .replace("{current}", escapeTags(updateStatus.currentVersion())));
                case DISABLED, FAILED -> {
                }
            }
        }
    }

    private void sendModules(CommandSender sender) {
        var settings = context.settings();
        String none = settings.commandMessages().get(CommandMessage.MODULES_NONE);
        List<String> sources = context.activeSourceNames();
        List<String> maps = context.activeMapNames();
        String message = settings.commandMessages().get(CommandMessage.MODULES)
                .replace("{sources}", sources.isEmpty() ? none : escapeTags(String.join(", ", sources)))
                .replace("{maps}", maps.isEmpty() ? none : escapeTags(String.join(", ", maps)));
        context.send(sender, message);
    }

    private void sendDebug(CommandSender sender, String target) {
        var settings = context.settings();
        var infoOpt = context.inspectDebug(target);
        if (infoOpt.isEmpty()) {
            context.send(sender, settings.commandMessages().get(CommandMessage.DEBUG_NOT_FOUND)
                    .replace("{target}", escapeTags(target)));
            return;
        }
        DebugInfo info = infoOpt.get();
        String details = info.details().entrySet().stream()
                .map(entry -> escapeTags(entry.getKey()) + ": " + escapeTags(entry.getValue()))
                .collect(Collectors.joining(", "));
        String message = settings.commandMessages().get(CommandMessage.DEBUG_INFO)
                .replace("{name}", escapeTags(info.name()))
                .replace("{source}", escapeTags(info.sourceId()))
                .replace("{details}", details);
        context.send(sender, message);
    }

    private void sendBackupList(CommandSender sender) {
        context.listBackupsAsync(backups -> {
            var settings = context.settings();
            if (backups.isEmpty()) {
                context.send(sender, CommandMessage.BACKUP_LIST_EMPTY);
                return;
            }
            context.send(sender, settings.commandMessages().get(CommandMessage.BACKUP_LIST_HEADER)
                    .replace("{count}", Integer.toString(backups.size())));
            int limit = Math.min(10, backups.size());
            for (int i = 0; i < limit; i++) {
                BackupManager.BackupSummary summary = backups.get(i);
                String entry = settings.commandMessages().get(CommandMessage.BACKUP_LIST_ENTRY)
                        .replace("{name}", escapeTags(summary.name()))
                        .replace("{files}", Integer.toString(summary.fileCount()))
                        .replace("{size}", ControlMapPlugin.formatBytes(summary.totalBytes()));
                context.send(sender, entry);
            }
        });
    }

    static String escapeTags(String text) {
        return text.replace("<", "\\<");
    }

    private static String milliseconds(long nanos) {
        return String.format(Locale.ROOT, "%.2f", nanos / 1_000_000.0);
    }

    interface ControlContext {
        CoreSettings settings();

        void send(CommandSender sender, CommandMessage key);

        void send(CommandSender sender, String message);

        void reloadSettings(CommandSender sender);

        boolean requestFullRescan();

        default boolean isEngineActive() {
            return true;
        }

        ControlMapEngine.@Nullable Metrics lastUpdate();

        @Nullable String lastError();

        List<String> activeSourceNames();

        List<String> activeMapNames();

        List<String> debugCompletions();

        Optional<DebugInfo> inspectDebug(String query);

        default void createBackup(CommandSender sender) {}

        default List<BackupManager.BackupSummary> listBackups() {
            return List.of();
        }

        default void listBackupsAsync(java.util.function.Consumer<List<BackupManager.BackupSummary>> callback) {
            callback.accept(listBackups());
        }

        default void exportMarkers(CommandSender sender, String sourceId) {}

        default void importMarkers(CommandSender sender, String fileName, boolean replaceExisting) {}

        default List<String> transferableSourceIds() {
            return List.of();
        }

        default List<String> listExportFiles() {
            return List.of();
        }

        default UpdateChecker.@Nullable UpdateStatus updateStatus() {
            return null;
        }
    }

    private record PluginControlContext(ControlMapPlugin plugin) implements ControlContext {
        @Override
        public CoreSettings settings() {
            return Objects.requireNonNull(plugin.settings());
        }

        @Override
        public boolean isEngineActive() {
            return plugin.engine() != null;
        }

        @Override
        public void send(CommandSender sender, CommandMessage key) {
            plugin.send(sender, key);
        }

        @Override
        public void send(CommandSender sender, String message) {
            plugin.send(sender, message);
        }

        @Override
        public void reloadSettings(CommandSender sender) {
            plugin.reloadSettings(sender);
        }

        @Override
        public boolean requestFullRescan() {
            var engine = plugin.engine();
            if (engine == null) {
                return false;
            }
            engine.requestFullRescan();
            return true;
        }

        @Override
        public ControlMapEngine.@Nullable Metrics lastUpdate() {
            var engine = plugin.engine();
            return engine == null ? null : engine.lastUpdate();
        }

        @Override
        public @Nullable String lastError() {
            var engine = plugin.engine();
            return engine == null ? null : engine.lastError();
        }

        @Override
        public List<String> activeSourceNames() {
            return plugin.activeSourceNames();
        }

        @Override
        public List<String> activeMapNames() {
            return plugin.activeMapNames();
        }

        @Override
        public List<String> debugCompletions() {
            return plugin.debugCompletions();
        }

        @Override
        public Optional<DebugInfo> inspectDebug(String query) {
            return plugin.inspectDebug(query);
        }

        @Override
        public void createBackup(CommandSender sender) {
            plugin.createManualBackup(sender);
        }

        @Override
        public List<BackupManager.BackupSummary> listBackups() {
            return plugin.listBackups();
        }

        @Override
        public void listBackupsAsync(java.util.function.Consumer<List<BackupManager.BackupSummary>> callback) {
            plugin.listBackupsAsync(callback);
        }

        @Override
        public void exportMarkers(CommandSender sender, String sourceId) {
            plugin.exportMarkers(sender, sourceId);
        }

        @Override
        public void importMarkers(CommandSender sender, String fileName, boolean replaceExisting) {
            plugin.importMarkers(sender, fileName, replaceExisting);
        }

        @Override
        public List<String> transferableSourceIds() {
            return plugin.transferableSourceIds();
        }

        @Override
        public List<String> listExportFiles() {
            return plugin.listExportFiles();
        }

        @Override
        public UpdateChecker.UpdateStatus updateStatus() {
            return plugin.updateStatus();
        }
    }
}
