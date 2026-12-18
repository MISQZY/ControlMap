package org.misqzy.controlmap.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.module.CaptureSession;
import org.misqzy.controlmap.core.module.CapturedData;
import org.misqzy.controlmap.core.module.ControlMapRegistry;
import org.misqzy.controlmap.core.module.ModuleEnvironment;
import org.misqzy.controlmap.core.module.SourceContext;
import org.misqzy.controlmap.core.module.SourceRenderResult;
import org.misqzy.controlmap.core.module.TerritorySourceModule;
import org.misqzy.controlmap.plugin.config.CommandMessage;
import org.misqzy.controlmap.plugin.config.CoreSettings;

class ControlMapPluginCoreTest {
    @TempDir
    Path directory;

    @Test
    void discoversBuiltInSourceAndMapModulesViaServiceLoader() {
        var registry = new ControlMapRegistry();
        registry.discoverServices(getClass().getClassLoader());

        assertEquals(Set.of("towny", "poi", "worldguard", "warps", "shops", "banners", "skyblock",
                        "griefprevention", "lands", "husktowns", "factions", "plotsquared"),
                registry.sourceFactories().keySet());
        assertEquals(Set.of("bluemap", "squaremap", "pl3xmap", "dynmap"), registry.mapPlatformFactories().keySet());
    }

    @Test
    void loadsCoreSettingsModuleTogglesAndLocalization() throws Exception {
        Files.writeString(directory.resolve("config.yaml"), """
                locale: ru
                refresh-ticks: 60
                ignored-worlds:
                  - world_the_end
                modules:
                  sources:
                    towny:
                      enabled: true
                  maps:
                    bluemap:
                      enabled: true
                    squaremap:
                      enabled: false
                """);

        CoreSettings settings = CoreSettings.load(directory);
        assertEquals(60, settings.refreshTicks());
        assertEquals("ru", settings.locale());
        assertEquals(Set.of("world_the_end"), settings.ignoredWorlds());
        assertTrue(settings.isSourceEnabled("towny"));
        assertTrue(settings.isMapEnabled("bluemap"));
        assertFalse(settings.isMapEnabled("squaremap"));
        assertTrue(settings.isMapEnabled("pl3xmap"));
        assertTrue(settings.commandMessages().get(CommandMessage.RELOAD_SUCCESS).contains("ControlMap"));
        assertEquals("Города", settings.localization().text("layers.towns.name", ""));
        assertEquals("Towns", settings.localization().translations("layers.towns.name").get("en"));
        assertEquals("Города", settings.localization().translations("layers.towns.name").get("ru"));
    }

    @Test
    void formatsChatTextAndStripsPulseTagsForPlainOutput() {
        assertEquals("ControlMap reloaded", ChatText.plain("<fcolor:2>ControlMap<fcolor:1> reloaded"));
        assertTrue(ChatText.withPulsePalette("Reloading ControlMap").contains("<fcolor:2>ControlMap<fcolor:1>"));
        assertEquals("<fcolor:1>Keep <fcolor:2>existing", ChatText.withPulsePalette("<fcolor:1>Keep <fcolor:2>existing"));
        // Escaped user-supplied <fcolor:N> stays intact in plain output and still receives palette wrapping.
        assertEquals("Target <fcolor:3>foo", ChatText.plain("Target \\<fcolor:3>foo"));
        assertTrue(ChatText.withPulsePalette("Target \\<fcolor:3>foo").startsWith("<fcolor:1>"));
        assertTrue(ChatText.withPulsePalette("Use /cm backup").contains("<fcolor:2>/cm backup<fcolor:1>"));
    }

    @Test
    void supportsShorthandModuleTogglesIgnoresBrokenExtraLocaleAndRejectsInvalidCoreConfig() throws Exception {
        Files.createDirectories(directory.resolve("localization"));
        Files.writeString(directory.resolve("localization/messages_de.yaml"), "broken: [unterminated");
        Files.writeString(directory.resolve("config.yaml"), """
                locale: en
                modules:
                  sources:
                    towny: false
                  maps:
                    dynmap: false
                """);
        CoreSettings loaded = CoreSettings.load(directory);
        assertFalse(loaded.isSourceEnabled("towny"));
        assertFalse(loaded.isMapEnabled("dynmap"));
        assertTrue(loaded.isMapEnabled("bluemap"));

        Files.writeString(directory.resolve("config.yaml"), "locale: 'not valid!'\n");
        assertThrows(IllegalArgumentException.class, () -> CoreSettings.load(directory));

        Files.writeString(directory.resolve("config.yaml"), "locale: en\nrefresh-ticks: 0\n");
        assertThrows(IllegalArgumentException.class, () -> CoreSettings.load(directory));
    }

    @Test
    void cancelsPrivateInnerFoliaScheduledTasksViaPublicInterface() throws Exception {
        var cancelled = new AtomicBoolean();
        var ran = new AtomicBoolean();
        FakeGlobalScheduler global = new FakeGlobalSchedulerImpl(cancelled);
        FakeAsyncScheduler async = new FakeAsyncSchedulerImpl(cancelled);
        Plugin plugin = (Plugin) Proxy.newProxyInstance(
                Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class}, (proxy, method, args) -> null);

        var scheduler = new PluginScheduler.FoliaScheduler(
                plugin, global, FakeGlobalScheduler.class, async, FakeAsyncScheduler.class);
        var task = scheduler.runGlobalTimer(() -> ran.set(true), 1L, 1L);
        assertTrue(ran.get());
        task.cancel();
        assertTrue(cancelled.get());
    }

    @Test
    void buildsMetadataWithContiguousGroupOrderingAndCustomGroupTranslations() throws Exception {
        Files.createDirectories(directory.resolve("localization"));
        Files.writeString(directory.resolve("localization/messages_en.yaml"), """
                groups:
                  custom_addon: Addon Group
                """);
        CoreSettings settings = CoreSettings.load(directory);
        var customLayer = new LayerDescriptor("addon.zones", "addon", "custom_addon", "Zones", false, 5, 10, Map.of());
        var wgLayer = new LayerDescriptor("worldguard.regions", "worldguard", "worldguard", "WG", false, 60, 15, Map.of());
        var poiLayer = new LayerDescriptor("poi.statue", "poi", "poi", "Statues", false, 50, 100, Map.of());
        var basicLayer = new LayerDescriptor("towny.towns", "towny", "basic", "Towns", false, 10, 10, Map.of());

        TerritorySourceModule stub = new TerritorySourceModule() {
            @Override public String id() { return "stub"; }
            @Override public String displayName() { return "Stub"; }
            @Override public boolean isAvailable(ModuleEnvironment env) { return true; }
            @Override public void enable(SourceContext context) {}
            @Override public void disable() {}
            @Override public boolean isActive() { return true; }
            @Override public boolean hasRenderableLayers() { return true; }
            @Override public List<LayerDescriptor> declaredLayers() { return List.of(customLayer, wgLayer, poiLayer, basicLayer); }
            @Override public Map<String, IconSpec> declaredIcons() { return Map.of(); }
            @Override public void requestFullRescan() {}
            @Override public CaptureSession beginCapture(boolean includeMapData, boolean fullDue) { return null; }
            @Override public SourceRenderResult processCapture(CapturedData captured) { return new SourceRenderResult(Map.of(), 0, 0); }
        };

        FrameMetadata metadata = ControlMapPlugin.buildMetadata(settings, List.of(stub));
        assertEquals(List.of("towny.towns", "poi.statue", "worldguard.regions", "addon.zones"),
                metadata.layers().stream().map(LayerDescriptor::id).toList());
        assertEquals("Addon Group", metadata.groupTranslations().get("custom_addon").get("en"));
    }

    public interface FakeScheduledTask {
        void cancel();
    }

    public interface FakeGlobalScheduler {
        FakeScheduledTask run(Plugin plugin, Consumer<FakeScheduledTask> task);

        FakeScheduledTask runAtFixedRate(Plugin plugin, Consumer<FakeScheduledTask> task, long delay, long period);
    }

    public interface FakeAsyncScheduler {
        FakeScheduledTask runNow(Plugin plugin, Consumer<FakeScheduledTask> task);
    }

    private static final class FakeGlobalSchedulerImpl implements FakeGlobalScheduler {
        private final AtomicBoolean cancelled;

        private FakeGlobalSchedulerImpl(AtomicBoolean cancelled) {
            this.cancelled = cancelled;
        }

        private final class PrivateTask implements FakeScheduledTask {
            @Override public void cancel() { cancelled.set(true); }
        }

        @Override
        public FakeScheduledTask run(Plugin plugin, Consumer<FakeScheduledTask> task) {
            var handle = new PrivateTask();
            task.accept(handle);
            return handle;
        }

        @Override
        public FakeScheduledTask runAtFixedRate(Plugin plugin, Consumer<FakeScheduledTask> task, long delay, long period) {
            var handle = new PrivateTask();
            task.accept(handle);
            return handle;
        }
    }

    private static final class FakeAsyncSchedulerImpl implements FakeAsyncScheduler {
        private final AtomicBoolean cancelled;

        private FakeAsyncSchedulerImpl(AtomicBoolean cancelled) {
            this.cancelled = cancelled;
        }

        private final class PrivateTask implements FakeScheduledTask {
            @Override public void cancel() { cancelled.set(true); }
        }

        @Override
        public FakeScheduledTask runNow(Plugin plugin, Consumer<FakeScheduledTask> task) {
            var handle = new PrivateTask();
            task.accept(handle);
            return handle;
        }
    }
}
