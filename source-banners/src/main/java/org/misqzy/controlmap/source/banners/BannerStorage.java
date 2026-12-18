package org.misqzy.controlmap.source.banners;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.config.SafeDataFile;
import org.misqzy.controlmap.core.model.WorldRef;

/**
 * Loads and atomically saves persistent banner and sign markers to {@code modules/banners/banners.yaml}
 * with {@code schema-version}, rolling {@code .bak} backups, and automatic corruption recovery.
 */
public final class BannerStorage implements BannerMarkerStore {
    public static final int SCHEMA_VERSION = 1;
    private static final String FILE_NAME = "banners.yaml";

    private final SafeDataFile safeFile;
    private final @Nullable Logger logger;

    public BannerStorage(Path moduleDirectory, @Nullable Logger logger) {
        this(moduleDirectory, null, logger);
    }

    public BannerStorage(Path moduleDirectory, @Nullable BackupManager backupManager, @Nullable Logger logger) {
        this.safeFile = new SafeDataFile(moduleDirectory.resolve(FILE_NAME), backupManager, logger);
        this.logger = logger;
    }

    public List<BannerMarker> load() throws IOException, InvalidConfigurationException {
        return safeFile.loadWithRecovery(this::readMarkers, List.<BannerMarker>of()).data();
    }

    private List<BannerMarker> readMarkers(Path source) throws IOException, InvalidConfigurationException {
        var yaml = new YamlConfiguration();
        yaml.options().pathSeparator('/');
        yaml.load(source.toFile());
        ConfigurationSection section = yaml.getConfigurationSection("markers");
        if (section == null) {
            return List.of();
        }
        List<BannerMarker> markers = new ArrayList<>();
        for (String id : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(id);
            if (entry == null) {
                continue;
            }
            try {
                var kind = BannerMarker.Kind.valueOf(entry.getString("kind", "BANNER").toUpperCase(java.util.Locale.ROOT));
                UUID worldUuid = UUID.fromString(entry.getString("world-uuid", ""));
                String worldName = entry.getString("world-name", "world");
                int x = entry.getInt("x");
                int y = entry.getInt("y");
                int z = entry.getInt("z");
                String label = entry.getString("label", id);
                String description = entry.getString("description");
                String color = entry.getString("color");
                UUID ownerUuid = UUID.fromString(entry.getString("owner-uuid", new UUID(0, 0).toString()));
                String ownerName = entry.getString("owner-name", "");
                markers.add(new BannerMarker(id, kind, new WorldRef(worldUuid, worldName),
                        x, y, z, label, description, color, ownerUuid, ownerName));
            } catch (IllegalArgumentException exception) {
                if (logger != null) {
                    logger.log(Level.WARNING, "Skipping malformed banner marker '" + id + "'", exception);
                }
            }
        }
        return List.copyOf(markers);
    }

    public synchronized void save(Collection<BannerMarker> markers) throws IOException {
        var yaml = new YamlConfiguration();
        yaml.options().pathSeparator('/');
        yaml.set(SafeDataFile.SCHEMA_VERSION_KEY, SCHEMA_VERSION);
        ConfigurationSection root = yaml.createSection("markers");
        for (BannerMarker marker : markers) {
            ConfigurationSection entry = root.createSection(marker.id());
            entry.set("kind", marker.kind().name());
            entry.set("world-uuid", marker.world().id().toString());
            entry.set("world-name", marker.world().name());
            entry.set("x", marker.x());
            entry.set("y", marker.y());
            entry.set("z", marker.z());
            entry.set("label", marker.label());
            if (marker.description() != null) {
                entry.set("description", marker.description());
            }
            if (marker.color() != null) {
                entry.set("color", marker.color());
            }
            entry.set("owner-uuid", marker.ownerUuid().toString());
            entry.set("owner-name", marker.ownerName());
        }
        safeFile.saveAtomically(yaml.saveToString());
    }
}
