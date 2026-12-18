package org.misqzy.controlmap.source.shops;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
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
 * Persists discovered ChestShop signs across server restarts in {@code modules/shops/chestshops.yaml}
 * with {@code schema-version}, rolling {@code .bak} backups, and automatic corruption recovery.
 */
public final class ChestShopStorage {
    public static final int SCHEMA_VERSION = 1;
    private static final String FILE_NAME = "chestshops.yaml";

    private final SafeDataFile safeFile;
    private final @Nullable Logger logger;

    public ChestShopStorage(Path moduleDirectory, @Nullable Logger logger) {
        this(moduleDirectory, null, logger);
    }

    public ChestShopStorage(Path moduleDirectory, @Nullable BackupManager backupManager, @Nullable Logger logger) {
        this.safeFile = new SafeDataFile(moduleDirectory.resolve(FILE_NAME), backupManager, logger);
        this.logger = logger;
    }

    public List<ShopSnapshot> load() throws IOException, InvalidConfigurationException {
        return safeFile.loadWithRecovery(this::readShops, List.<ShopSnapshot>of()).data();
    }

    private List<ShopSnapshot> readShops(Path source) throws IOException, InvalidConfigurationException {
        var yaml = new YamlConfiguration();
        yaml.options().pathSeparator('/');
        yaml.load(source.toFile());
        ConfigurationSection section = yaml.getConfigurationSection("shops");
        if (section == null) {
            return List.of();
        }
        List<ShopSnapshot> loaded = new ArrayList<>();
        for (String id : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(id);
            if (entry == null) {
                continue;
            }
            try {
                UUID worldUuid = UUID.fromString(entry.getString("world-uuid", ""));
                String worldName = entry.getString("world-name", "world");
                double x = entry.getDouble("x");
                double y = entry.getDouble("y");
                double z = entry.getDouble("z");
                String owner = entry.getString("owner", "Shop");
                String item = entry.getString("item", "Item");
                double price = entry.getDouble("price", 0.0);
                ShopSnapshot.Mode mode = ShopSnapshot.Mode.valueOf(
                        entry.getString("mode", "SELLING").toUpperCase(Locale.ROOT));
                int stock = entry.getInt("stock", -1);
                boolean unlimited = entry.getBoolean("unlimited", false);
                if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                        || !Double.isFinite(price) || price < 0.0) {
                    throw new IllegalArgumentException("Non-finite coordinates or invalid price");
                }
                loaded.add(new ShopSnapshot(id, "ChestShop", new WorldRef(worldUuid, worldName),
                        x, y, z, owner, item, price, mode, stock, unlimited));
            } catch (IllegalArgumentException exception) {
                if (logger != null) {
                    logger.log(Level.WARNING, "Skipping malformed ChestShop entry '" + id + "'", exception);
                }
            }
        }
        return List.copyOf(loaded);
    }

    public synchronized void save(Collection<ShopSnapshot> shops) throws IOException {
        var yaml = new YamlConfiguration();
        yaml.options().pathSeparator('/');
        yaml.set(SafeDataFile.SCHEMA_VERSION_KEY, SCHEMA_VERSION);
        ConfigurationSection root = yaml.createSection("shops");
        for (ShopSnapshot shop : shops) {
            ConfigurationSection entry = root.createSection(shop.id());
            entry.set("world-uuid", shop.world().id().toString());
            entry.set("world-name", shop.world().name());
            entry.set("x", shop.x());
            entry.set("y", shop.y());
            entry.set("z", shop.z());
            entry.set("owner", shop.owner());
            entry.set("item", shop.itemName());
            entry.set("price", shop.price());
            entry.set("mode", shop.mode().name());
            entry.set("stock", shop.stock());
            entry.set("unlimited", shop.unlimited());
        }
        safeFile.saveAtomically(yaml.saveToString());
    }
}
