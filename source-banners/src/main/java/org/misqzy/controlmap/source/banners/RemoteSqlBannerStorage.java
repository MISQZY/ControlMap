package org.misqzy.controlmap.source.banners;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.configuration.InvalidConfigurationException;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.config.DatabaseSettings;
import org.misqzy.controlmap.core.model.WorldRef;

/**
 * MariaDB / MySQL persistence backend for banner and sign map markers.
 * Automatically creates {@code <prefix>banner_markers} and imports existing {@code banners.yaml}
 * markers on first startup when the remote table is empty.
 */
public final class RemoteSqlBannerStorage implements BannerMarkerStore {
    private final Path moduleDirectory;
    private final DatabaseSettings database;
    private final @Nullable BackupManager backupManager;
    private final @Nullable Logger logger;
    private final String tableName;

    public RemoteSqlBannerStorage(Path moduleDirectory, DatabaseSettings database,
                                  @Nullable BackupManager backupManager, @Nullable Logger logger) {
        this.moduleDirectory = moduleDirectory;
        this.database = database;
        this.backupManager = backupManager;
        this.logger = logger;
        this.tableName = database.tablePrefix() + "banner_markers";
    }

    @Override
    public String displayTarget() {
        return database.type() + "://" + database.host() + ":" + database.port() + "/" + database.database();
    }

    @Override
    public synchronized List<BannerMarker> load() throws IOException, InvalidConfigurationException {
        List<BannerMarker> markers;
        try (Connection conn = database.openRemoteConnection()) {
            ensureSchema(conn);
            markers = readAll(conn);
        } catch (SQLException exception) {
            throw new IOException("Could not load banner markers from " + displayTarget(), exception);
        }
        if (markers.isEmpty() && Files.isRegularFile(moduleDirectory.resolve("banners.yaml"))) {
            var yamlFallback = new BannerStorage(moduleDirectory, backupManager, logger);
            List<BannerMarker> imported = yamlFallback.load();
            if (!imported.isEmpty()) {
                save(imported);
                if (logger != null) {
                    logger.info("Imported " + imported.size() + " banner/sign marker(s) from banners.yaml into " + displayTarget());
                }
                return imported;
            }
        }
        return markers;
    }

    @Override
    public synchronized void save(Collection<BannerMarker> markers) throws IOException {
        try (Connection conn = database.openRemoteConnection()) {
            ensureSchema(conn);
            conn.setAutoCommit(false);
            try {
                try (Statement clear = conn.createStatement()) {
                    clear.executeUpdate("DELETE FROM " + tableName);
                }
                try (PreparedStatement insert = conn.prepareStatement(
                        "INSERT INTO " + tableName + " ("
                                + "id, kind, world_uuid, world_name, x, y, z, "
                                + "label, description, color, owner_uuid, owner_name"
                                + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    for (BannerMarker marker : markers) {
                        insert.setString(1, marker.id());
                        insert.setString(2, marker.kind().name());
                        insert.setString(3, marker.world().id().toString());
                        insert.setString(4, marker.world().name());
                        insert.setInt(5, marker.x());
                        insert.setInt(6, marker.y());
                        insert.setInt(7, marker.z());
                        insert.setString(8, marker.label());
                        setNullableString(insert, 9, marker.description());
                        setNullableString(insert, 10, marker.color());
                        insert.setString(11, marker.ownerUuid().toString());
                        insert.setString(12, marker.ownerName());
                        insert.addBatch();
                    }
                    insert.executeBatch();
                }
                conn.commit();
            } catch (SQLException exception) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackError) {
                    exception.addSuppressed(rollbackError);
                }
                throw exception;
            }
        } catch (SQLException exception) {
            throw new IOException("Could not save banner markers to " + displayTarget(), exception);
        }
    }

    private void ensureSchema(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE IF NOT EXISTS " + tableName + " ("
                    + "id VARCHAR(191) NOT NULL PRIMARY KEY, "
                    + "kind VARCHAR(16) NOT NULL, "
                    + "world_uuid VARCHAR(36) NOT NULL, "
                    + "world_name VARCHAR(128) NOT NULL, "
                    + "x INT NOT NULL, "
                    + "y INT NOT NULL, "
                    + "z INT NOT NULL, "
                    + "label VARCHAR(128) NOT NULL, "
                    + "description TEXT NULL, "
                    + "color VARCHAR(32) NULL, "
                    + "owner_uuid VARCHAR(36) NOT NULL, "
                    + "owner_name VARCHAR(64) NOT NULL"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci");
        }
    }

    private List<BannerMarker> readAll(Connection conn) throws SQLException {
        List<BannerMarker> markers = new ArrayList<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT id, kind, world_uuid, world_name, x, y, z, "
                             + "label, description, color, owner_uuid, owner_name "
                             + "FROM " + tableName + " ORDER BY id ASC")) {
            while (rs.next()) {
                String id = rs.getString(1);
                try {
                    var kind = BannerMarker.Kind.valueOf(rs.getString(2).toUpperCase(Locale.ROOT));
                    UUID worldUuid = UUID.fromString(rs.getString(3));
                    String worldName = rs.getString(4);
                    int x = rs.getInt(5);
                    int y = rs.getInt(6);
                    int z = rs.getInt(7);
                    String label = rs.getString(8);
                    String description = rs.getString(9);
                    String color = rs.getString(10);
                    UUID ownerUuid = UUID.fromString(rs.getString(11));
                    String ownerName = rs.getString(12);
                    markers.add(new BannerMarker(id, kind, new WorldRef(worldUuid, worldName),
                            x, y, z, label, description, color, ownerUuid, ownerName));
                } catch (IllegalArgumentException exception) {
                    if (logger != null) {
                        logger.log(Level.WARNING, "Skipping malformed banner marker '" + id + "' in " + tableName, exception);
                    }
                }
            }
        }
        return List.copyOf(markers);
    }

    private static void setNullableString(PreparedStatement stmt, int index, @Nullable String value) throws SQLException {
        if (value == null) {
            stmt.setNull(index, Types.VARCHAR);
        } else {
            stmt.setString(index, value);
        }
    }
}
