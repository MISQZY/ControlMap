package org.misqzy.controlmap.map.bluemap;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.zip.CRC32;

import de.bluecolored.bluemap.api.BlueMapAPI;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.module.ModuleEnvironment;
import org.misqzy.controlmap.core.util.AtomicFiles;

/**
 * Installs ControlMap web controls (JS/CSS), settings manifest, and managed icons into BlueMap's webroot.
 */
public final class BlueMapWebControls {
    private static final String DIRECTORY = "control-map";
    private static final String SETTINGS_FILE = "controls-settings.txt";
    private static final String[] WEB_ASSETS = {
            "control-map.css",
            "layer-controls.js"
    };

    private static final Set<BlueMapAPI> REGISTERED_APIS =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private final Set<String> warnedIcons = ConcurrentHashMap.newKeySet();
    private final ModuleEnvironment environment;
    private final Runnable onApiEnabled;
    private volatile FrameMetadata metadata = FrameMetadata.EMPTY;
    private final Consumer<BlueMapAPI> enableListener = this::onBlueMapEnable;
    private boolean started;

    public BlueMapWebControls(ModuleEnvironment environment, Runnable onApiEnabled) {
        this.environment = environment;
        this.onApiEnabled = onApiEnabled;
    }

    public synchronized void start() {
        if (!started) {
            BlueMapAPI.onEnable(enableListener);
            started = true;
        }
    }

    public synchronized void stop() {
        if (started) {
            BlueMapAPI.unregisterListener(enableListener);
            started = false;
        }
    }

    public synchronized void setMetadata(FrameMetadata metadata) {
        this.metadata = metadata;
    }

    public synchronized void update(FrameMetadata metadata) throws IOException {
        this.metadata = metadata;
        var api = BlueMapAPI.getInstance();
        if (api.isPresent()) {
            Path webRoot = api.get().getWebApp().getWebRoot();
            installAssets(webRoot, metadata);
        }
    }

    private void onBlueMapEnable(BlueMapAPI api) {
        if (REGISTERED_APIS.contains(api)) {
            environment.runAsync(() -> {
                refreshInstalledAssets(api);
                onApiEnabled.run();
            });
            return;
        }
        registerAssets(api);
    }

    private synchronized void refreshInstalledAssets(BlueMapAPI api) {
        try {
            installAssets(api.getWebApp().getWebRoot(), metadata);
        } catch (IOException exception) {
            environment.logger().log(Level.WARNING, "Could not refresh BlueMap web controls", exception);
        }
    }

    private synchronized void registerAssets(BlueMapAPI api) {
        var webApp = api.getWebApp();
        Path webRoot = webApp.getWebRoot();
        Path directory = webRoot.resolve(DIRECTORY);
        try {
            installAssets(webRoot, metadata);
            if (REGISTERED_APIS.add(api)) {
                String version = "?v=" + environment.pluginVersion() + "-" + assetStamp(directory);
                webApp.registerStyle(DIRECTORY + "/control-map.css" + version);
                webApp.registerScript(DIRECTORY + "/layer-controls.js" + version);
            }
        } catch (IOException exception) {
            environment.logger().log(Level.WARNING, "Could not install BlueMap web controls", exception);
        } finally {
            onApiEnabled.run();
        }
    }

    static String assetStamp(Path directory) {
        try {
            var crc = new CRC32();
            for (String asset : WEB_ASSETS) {
                Path file = directory.resolve(asset);
                if (Files.isRegularFile(file)) {
                    crc.update(Files.readAllBytes(file));
                }
            }
            return Long.toHexString(crc.getValue());
        } catch (IOException exception) {
            return "0";
        }
    }

    private void installAssets(Path webRoot, FrameMetadata metadata) throws IOException {
        Path directory = webRoot.resolve(DIRECTORY);
        Files.createDirectories(directory);
        for (String asset : WEB_ASSETS) {
            copyWebAsset(directory, asset);
        }
        installIcons(webRoot, metadata);
        writeSettings(directory, metadata);
    }

    void installIcons(Path webRoot, FrameMetadata metadata) throws IOException {
        Path normalizedRoot = webRoot.toAbsolutePath().normalize();
        for (IconSpec icon : metadata.icons().values()) {
            String rawPath = icon.path();
            if (rawPath == null || rawPath.isBlank()
                    || rawPath.startsWith("http://") || rawPath.startsWith("https://")) {
                continue;
            }
            Path target;
            try {
                target = normalizedRoot.resolve(rawPath).normalize();
            } catch (InvalidPathException exception) {
                if (warnedIcons.add(rawPath)) {
                    environment.logger().warning("BlueMap: invalid icon path '" + rawPath + "'");
                }
                continue;
            }
            if (!target.startsWith(normalizedRoot) || target.equals(normalizedRoot)) {
                continue;
            }
            // Never overwrite user-managed custom icons outside control-map/ if they already exist in BlueMap webroot.
            boolean managedNamespace = rawPath.startsWith(DIRECTORY + "/");
            if (!managedNamespace && Files.isRegularFile(target)) {
                continue;
            }
            var bytes = environment.loadIconBytes(rawPath);
            if (bytes.isEmpty()) {
                if (!Files.isRegularFile(target) && warnedIcons.add(rawPath)) {
                    environment.logger().warning("BlueMap: icon image not found for path '" + rawPath + "'");
                }
                continue;
            }
            byte[] content = bytes.get();
            if (Files.isRegularFile(target) && Files.size(target) == content.length
                    && Arrays.equals(Files.readAllBytes(target), content)) {
                continue;
            }
            AtomicFiles.writeBytes(target, content, true);
            ensureWorldReadable(target);
        }
    }

    public static void writeSettings(Path directory, FrameMetadata metadata) throws IOException {
        Files.createDirectories(directory);
        var script = new StringBuilder();
        if (metadata.toolbarButtonEnabled()) {
            script.append("&toolbar=true");
        }
        metadata.toolbarTranslations().forEach((action, translations) ->
                new TreeMap<>(translations).forEach((locale, label) ->
                        script.append("&toolbar.").append(encodeKey(action)).append('.').append(encodeLocale(locale))
                                .append('=').append(encodeLabel(label))));
        for (LayerDescriptor layer : metadata.layers()) {
            String id = encodeKey(BlueMapPublisher.setId(layer.id()));
            script.append("&layer.").append(id).append('=').append(encodeLabel(layer.name()));
            script.append("&group-of.").append(id).append('=').append(encodeLabel(layer.group()));
            script.append("&module-of.").append(id).append('=').append(encodeLabel(layer.sourceId()));
            script.append("&render-order.").append(id).append('=').append(layer.renderOrder());
            var translations = new TreeMap<>(layer.nameTranslations());
            translations.forEach((locale, label) ->
                    script.append("&label.").append(id).append('.').append(encodeLocale(locale))
                            .append('=').append(encodeLabel(label)));
        }
        metadata.groupTranslations().forEach((group, translations) ->
                new TreeMap<>(translations).forEach((locale, label) ->
                        script.append("&group.").append(encodeKey(group)).append('.').append(encodeLocale(locale))
                                .append('=').append(encodeLabel(label))));
        metadata.moduleTranslations().forEach((module, translations) ->
                new TreeMap<>(translations).forEach((locale, label) ->
                        script.append("&module.").append(encodeKey(module)).append('.').append(encodeLocale(locale))
                                .append('=').append(encodeLabel(label))));
        metadata.icons().forEach((key, icon) -> {
            String encodedKey = encodeKey(key);
            String encodedPath = encodeKey(icon.path());
            if (icon.width() > 0) {
                script.append("&point-width.").append(encodedKey).append('=').append(icon.width());
                script.append("&point-path-width.").append(encodedPath).append('=').append(icon.width());
            }
            if (icon.height() > 0) {
                script.append("&point-height.").append(encodedKey).append('=').append(icon.height());
                script.append("&point-path-height.").append(encodedPath).append('=').append(icon.height());
            }
        });
        Path settingsFile = directory.resolve(SETTINGS_FILE);
        AtomicFiles.writeString(settingsFile, script, true);
        ensureWorldReadable(settingsFile);
    }

    private static String encodeLocale(String locale) {
        return encodeKey(locale.toLowerCase(Locale.ROOT).replace('-', '_'));
    }

    private static String encodeKey(String key) {
        return URLEncoder.encode(key, StandardCharsets.UTF_8);
    }

    private static String encodeLabel(String label) {
        return URLEncoder.encode(label, StandardCharsets.UTF_8);
    }

    private void copyWebAsset(Path directory, String name) throws IOException {
        byte[] content;
        Path override = environment.dataDirectory().resolve("web").resolve(name);
        if (Files.isRegularFile(override)) {
            content = Files.readAllBytes(override);
        } else {
            try (var source = BlueMapWebControls.class.getResourceAsStream("/web/" + name)) {
                if (source == null) {
                    throw new IOException("Missing bundled resource web/" + name);
                }
                content = source.readAllBytes();
            }
        }
        Path target = directory.resolve(name);
        if (Files.isRegularFile(target) && Files.size(target) == content.length
                && Arrays.equals(Files.readAllBytes(target), content)) {
            return;
        }
        AtomicFiles.writeBytes(target, content, true);
        ensureWorldReadable(target);
    }

    private static void ensureWorldReadable(Path file) {
        try {
            Files.setPosixFilePermissions(file,
                    java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Non-POSIX filesystem (e.g. Windows) or restricted permissions.
        }
    }
}
