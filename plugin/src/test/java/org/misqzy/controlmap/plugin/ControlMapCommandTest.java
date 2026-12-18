package org.misqzy.controlmap.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.module.DebugInfo;
import org.misqzy.controlmap.plugin.config.CommandMessage;
import org.misqzy.controlmap.plugin.config.CoreSettings;

class ControlMapCommandTest {
    @TempDir
    Path directory;

    @Test
    void handlesModulesStatusDebugAndTabCompletion() throws Exception {
        CoreSettings settings = CoreSettings.load(directory);
        List<String> sent = new ArrayList<>();
        var context = new ControlMapCommand.ControlContext() {
            @Override public CoreSettings settings() { return settings; }
            @Override public void send(CommandSender sender, CommandMessage key) { sent.add(settings.commandMessages().get(key)); }
            @Override public void send(CommandSender sender, String message) { sent.add(message); }
            @Override public void reloadSettings(CommandSender sender) { sent.add("reloaded"); }
            @Override public boolean requestFullRescan() { return true; }
            @Override public ControlMapEngine.@Nullable Metrics lastUpdate() {
                return new ControlMapEngine.Metrics(true, 4, 10, 42, 2, 1_000_000, 2_000_000, 3_000_000, System.nanoTime());
            }
            @Override public @Nullable String lastError() { return null; }
            @Override public List<String> activeSourceNames() { return List.of("Towny"); }
            @Override public List<String> activeMapNames() { return List.of("BlueMap", "squaremap"); }
            @Override public List<String> debugCompletions() { return List.of("Alpha", "Beta"); }
            @Override public Optional<DebugInfo> inspectDebug(String query) {
                if (!query.equalsIgnoreCase("Alpha")) {
                    return Optional.empty();
                }
                var details = new LinkedHashMap<String, String>();
                details.put("type", "City (L6)");
                details.put("plots", "12");
                return Optional.of(new DebugInfo("Alpha", "towny", details));
            }
            @Override public void createBackup(CommandSender sender) { sent.add("backup-created"); }
            @Override public List<BackupManager.BackupSummary> listBackups() {
                return List.of(new BackupManager.BackupSummary("manual_20261216-050000",
                        directory.resolve("backups/manual_20261216-050000"), 12, 4096, Instant.now()));
            }
            @Override public void exportMarkers(CommandSender sender, String sourceId) {
                sent.add("exported:" + sourceId);
            }
            @Override public void importMarkers(CommandSender sender, String fileName, boolean replaceExisting) {
                sent.add("imported:" + fileName + ":" + replaceExisting);
            }
            @Override public List<String> transferableSourceIds() { return List.of("poi"); }
            @Override public List<String> listExportFiles() { return List.of("poi-20261218.json"); }
        };

        var command = new ControlMapCommand(context);
        var admin = senderWith(Set.of("controlmap.reload", "controlmap.rescan", "controlmap.status",
                "controlmap.modules", "controlmap.debug", "controlmap.backup"));
        Command dummy = new Command("controlmap") {
            @Override public boolean execute(CommandSender sender, String commandLabel, String[] args) { return true; }
        };

        command.onCommand(admin, dummy, "cm", new String[]{"modules"});
        assertTrue(sent.getLast().contains("Towny"));
        assertTrue(sent.getLast().contains("BlueMap, squaremap"));

        command.onCommand(admin, dummy, "cm", new String[]{"debug", "Alpha"});
        assertTrue(sent.getLast().contains("Alpha"));
        assertTrue(sent.getLast().contains("City (L6)"));

        command.onCommand(admin, dummy, "cm", new String[]{"status"});
        assertTrue(sent.getLast().contains("4/10"));

        assertEquals(List.of("Alpha"), command.onTabComplete(admin, dummy, "cm", new String[]{"debug", "al"}));
        assertEquals(List.of("modules"), command.onTabComplete(admin, dummy, "cm", new String[]{"mod"}));
        assertEquals(List.of("create", "list"), command.onTabComplete(admin, dummy, "cm", new String[]{"backup", ""}));

        command.onCommand(admin, dummy, "cm", new String[]{"backup"});
        assertEquals("backup-created", sent.getLast());
        command.onCommand(admin, dummy, "cm", new String[]{"backup", "list"});
        assertTrue(sent.getLast().contains("manual_20261216-050000"));

        command.onCommand(admin, dummy, "cm", new String[]{"export"});
        assertEquals("exported:poi", sent.getLast());
        command.onCommand(admin, dummy, "cm", new String[]{"import", "poi-20261218.json", "--replace"});
        assertEquals("imported:poi-20261218.json:true", sent.getLast());
        assertEquals(List.of("poi"), command.onTabComplete(admin, dummy, "cm", new String[]{"export", ""}));
        assertEquals(List.of("poi-20261218.json"), command.onTabComplete(admin, dummy, "cm", new String[]{"import", "poi"}));
        assertEquals(List.of("--replace"), command.onTabComplete(admin, dummy, "cm", new String[]{"import", "poi.json", "--"}));
        assertEquals("poi-export.json", ControlMapPlugin.normalizeSafeExportFileName("poi-export"));
        assertEquals(null, ControlMapPlugin.normalizeSafeExportFileName("../evil.json"));
        assertEquals(null, ControlMapPlugin.normalizeSafeExportFileName("dir/file.json"));
        assertEquals(null, ControlMapPlugin.normalizeSafeExportFileName("dir\\file.json"));

        command.onCommand(admin, dummy, "cm", new String[]{"reload"});
        assertEquals("reloaded", sent.getLast());
        command.onCommand(admin, dummy, "cm", new String[]{"rescan"});
        assertEquals(settings.commandMessages().get(CommandMessage.RESCAN_STARTED), sent.getLast());
        command.onCommand(admin, dummy, "cm", new String[]{"debug"});
        assertEquals(settings.commandMessages().get(CommandMessage.DEBUG_USAGE), sent.getLast());
        command.onCommand(admin, dummy, "cm", new String[]{"debug", "Missing", "Town"});
        assertTrue(sent.getLast().contains("Missing Town"));
        command.onCommand(admin, dummy, "cm", new String[]{"unknown"});
        assertEquals(settings.commandMessages().get(CommandMessage.USAGE), sent.getLast());

        var nobody = senderWith(Set.of());
        for (String sub : List.of("reload", "rescan", "status", "modules", "debug", "backup", "unknown", "")) {
            String[] cmdArgs = switch (sub) {
                case "debug" -> new String[]{"debug", "Alpha"};
                case "reload" -> new String[]{"reload", "extra"};
                case "" -> new String[0];
                default -> new String[]{sub};
            };
            command.onCommand(nobody, dummy, "cm", cmdArgs);
            assertEquals(settings.commandMessages().get(CommandMessage.NO_PERMISSION), sent.getLast());
        }
        assertEquals(List.of(), command.onTabComplete(nobody, dummy, "cm", new String[]{""}));

        // Dynamic target values escape MiniMessage tags and unescape cleanly in plain text.
        command.onCommand(admin, dummy, "cm", new String[]{"debug", "<red>Inject"});
        assertTrue(sent.getLast().contains("\\<red>Inject"));
        assertTrue(ChatText.plain(sent.getLast()).contains("<red>Inject"));
    }

    @Test
    void reportsInactiveEngineWaitingStateAndLastErrorInStatusAndRescan() throws Exception {
        CoreSettings settings = CoreSettings.load(directory);
        List<String> sent = new ArrayList<>();
        var inactiveContext = new ControlMapCommand.ControlContext() {
            @Override public CoreSettings settings() { return settings; }
            @Override public void send(CommandSender sender, CommandMessage key) { sent.add(settings.commandMessages().get(key)); }
            @Override public void send(CommandSender sender, String message) { sent.add(message); }
            @Override public void reloadSettings(CommandSender sender) {}
            @Override public boolean requestFullRescan() { return false; }
            @Override public boolean isEngineActive() { return false; }
            @Override public ControlMapEngine.@Nullable Metrics lastUpdate() { return null; }
            @Override public @Nullable String lastError() { return "BlueMap: timeout"; }
            @Override public List<String> activeSourceNames() { return List.of(); }
            @Override public List<String> activeMapNames() { return List.of(); }
            @Override public List<String> debugCompletions() { return List.of(); }
            @Override public Optional<DebugInfo> inspectDebug(String query) { return Optional.empty(); }
        };
        var command = new ControlMapCommand(inactiveContext);
        var admin = senderWith(Set.of("controlmap.rescan", "controlmap.status", "controlmap.modules"));
        Command dummy = new Command("controlmap") {
            @Override public boolean execute(CommandSender sender, String commandLabel, String[] args) { return true; }
        };

        command.onCommand(admin, dummy, "cm", new String[]{"rescan"});
        assertEquals(settings.commandMessages().get(CommandMessage.STATUS_INACTIVE), sent.getLast());

        sent.clear();
        command.onCommand(admin, dummy, "cm", new String[]{"status"});
        assertEquals(2, sent.size());
        assertEquals(settings.commandMessages().get(CommandMessage.STATUS_INACTIVE), sent.get(0));
        assertTrue(sent.get(1).contains("BlueMap: timeout"));

        command.onCommand(admin, dummy, "cm", new String[]{"modules"});
        assertTrue(sent.getLast().contains(settings.commandMessages().get(CommandMessage.MODULES_NONE)));
    }

    @Test
    void showsUpdateCheckerStatusInStatusCommand() throws Exception {
        CoreSettings settings = CoreSettings.load(directory);
        List<String> sent = new ArrayList<>();
        var update = new UpdateChecker.UpdateStatus(
                UpdateChecker.CheckState.UPDATE_AVAILABLE,
                "1.0.0",
                new UpdateChecker.ReleaseInfo("1.2.0", "https://github.com/MISQZY/ControlMap/releases/tag/v1.2.0")
        );
        var ctx = new ControlMapCommand.ControlContext() {
            @Override public CoreSettings settings() { return settings; }
            @Override public void send(CommandSender sender, CommandMessage key) { sent.add(settings.commandMessages().get(key)); }
            @Override public void send(CommandSender sender, String message) { sent.add(message); }
            @Override public void reloadSettings(CommandSender sender) {}
            @Override public boolean requestFullRescan() { return true; }
            @Override public ControlMapEngine.@Nullable Metrics lastUpdate() { return null; }
            @Override public @Nullable String lastError() { return null; }
            @Override public List<String> activeSourceNames() { return List.of(); }
            @Override public List<String> activeMapNames() { return List.of(); }
            @Override public List<String> debugCompletions() { return List.of(); }
            @Override public Optional<DebugInfo> inspectDebug(String query) { return Optional.empty(); }
            @Override public UpdateChecker.UpdateStatus updateStatus() { return update; }
        };
        var command = new ControlMapCommand(ctx);
        var admin = senderWith(Set.of("controlmap.status"));
        Command dummy = new Command("controlmap") {
            @Override public boolean execute(CommandSender sender, String commandLabel, String[] args) { return true; }
        };

        command.onCommand(admin, dummy, "cm", new String[]{"status"});
        assertEquals(2, sent.size());
        assertTrue(sent.get(1).contains("1.2.0"));
        assertTrue(sent.get(1).contains("1.0.0"));
    }

    private static CommandSender senderWith(Set<String> permissions) {
        return (CommandSender) Proxy.newProxyInstance(
                CommandSender.class.getClassLoader(),
                new Class<?>[]{CommandSender.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "hasPermission" -> args != null && args.length == 1 && permissions.contains(String.valueOf(args[0]));
                    case "getName" -> "Tester";
                    default -> null;
                });
    }
}
