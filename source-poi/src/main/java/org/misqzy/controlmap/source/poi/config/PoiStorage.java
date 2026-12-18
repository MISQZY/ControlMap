package org.misqzy.controlmap.source.poi.config;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.config.SafeDataFile;
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.model.PoiType;

/**
 * Loads and atomically saves persistent POI markers to {@code modules/poi/pois.yaml}
 * with {@code schema-version}, rolling {@code .bak} backups, and automatic corruption recovery.
 */
public final class PoiStorage implements PoiMarkerStore {
    public static final int SCHEMA_VERSION = 1;
    private static final String FILE_NAME = "pois.yaml";

    private final SafeDataFile safeFile;
    private final @Nullable Logger logger;

    public PoiStorage(Path moduleDirectory) {
        this(moduleDirectory, null, null);
    }

    public PoiStorage(Path moduleDirectory, @Nullable Logger logger) {
        this(moduleDirectory, null, logger);
    }

    public PoiStorage(Path moduleDirectory, @Nullable BackupManager backupManager, @Nullable Logger logger) {
        this.safeFile = new SafeDataFile(moduleDirectory.resolve(FILE_NAME), backupManager, logger);
        this.logger = logger;
    }

    public List<PoiMarker> load() throws IOException, InvalidConfigurationException {
        return safeFile.loadWithRecovery(this::readMarkers, List.<PoiMarker>of()).data();
    }

    private List<PoiMarker> readMarkers(Path source) throws IOException, InvalidConfigurationException {
        var yaml = new YamlConfiguration();
        yaml.options().pathSeparator('/');
        yaml.load(source.toFile());
        ConfigurationSection section = yaml.getConfigurationSection("pois");
        if (section == null) {
            return List.of();
        }
        List<PoiMarker> markers = new ArrayList<>();
        for (String id : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(id);
            if (entry == null) {
                continue;
            }
            try {
                String typeId = entry.getString("type", "");
                String ownerUuidRaw = entry.getString("owner-uuid", "");
                String worldUuidRaw = entry.getString("world-uuid", "");
                if (typeId.isBlank() || ownerUuidRaw.isBlank() || worldUuidRaw.isBlank()) {
                    continue;
                }
                UUID ownerUuid = UUID.fromString(ownerUuidRaw);
                String ownerName = entry.getString("owner-name", ownerUuid.toString());
                UUID worldUuid = UUID.fromString(worldUuidRaw);
                String worldName = entry.getString("world-name", worldUuid.toString());
                double x = entry.getDouble("x");
                double y = entry.getDouble("y");
                double z = entry.getDouble("z");
                String iconId = entry.getString("icon", "default");
                String customName = entry.getString("name");
                String description = entry.getString("description");
                Map<String, String> locales = localeMap(entry.getConfigurationSection("locales"));
                long createdAt = entry.getLong("created-at", 0L);

                markers.add(new PoiMarker(
                        id, typeId, ownerUuid, ownerName, worldUuid, worldName,
                        x, y, z, iconId, customName, description, locales, createdAt
                ));
            } catch (IllegalArgumentException exception) {
                if (logger != null) {
                    logger.log(Level.WARNING, "Skipping malformed POI entry '" + id + "' in pois.yaml", exception);
                }
            }
        }
        return List.copyOf(markers);
    }

    public synchronized void save(Collection<PoiMarker> markers) throws IOException {
        var yaml = new YamlConfiguration();
        yaml.options().pathSeparator('/');
        yaml.set(SafeDataFile.SCHEMA_VERSION_KEY, SCHEMA_VERSION);
        ConfigurationSection root = yaml.createSection("pois");
        for (PoiMarker marker : markers) {
            ConfigurationSection entry = root.createSection(marker.id());
            entry.set("type", marker.typeId());
            entry.set("owner-uuid", marker.ownerUuid().toString());
            entry.set("owner-name", marker.ownerName());
            entry.set("world-uuid", marker.worldUuid().toString());
            entry.set("world-name", marker.worldName());
            entry.set("x", marker.x());
            entry.set("y", marker.y());
            entry.set("z", marker.z());
            entry.set("icon", marker.iconId());
            if (marker.customName() != null) {
                entry.set("name", marker.customName());
            }
            if (marker.description() != null) {
                entry.set("description", marker.description());
            }
            if (!marker.locales().isEmpty()) {
                ConfigurationSection localesSec = entry.createSection("locales");
                marker.locales().forEach(localesSec::set);
            }
            entry.set("created-at", marker.createdAt());
        }
        safeFile.saveAtomically(yaml.saveToString());
    }

    private static Map<String, String> localeMap(@Nullable ConfigurationSection section) {
        if (section == null) {
            return Map.of();
        }
        Map<String, String> result = new TreeMap<>();
        for (String key : section.getKeys(false)) {
            String value = section.getString(key);
            if (value != null && !value.isBlank()) {
                result.put(PoiType.normalizeLocale(key), value.strip());
            }
        }
        return Map.copyOf(result);
    }
}
