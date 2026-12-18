package org.misqzy.controlmap.source.poi.config;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.configuration.InvalidConfigurationException;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.config.DatabaseSettings;
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.model.PoiType;

/**
 * MariaDB / MySQL persistence backend for custom POI markers.
 * Automatically creates tables ({@code <prefix>poi_markers}, {@code <prefix>poi_locales}) and
 * migrates existing {@code pois.yaml} markers on first startup when the remote tables are empty.
 */
public final class RemoteSqlPoiStorage implements PoiMarkerStore {
    private final Path moduleDirectory;
    private final DatabaseSettings database;
    private final @Nullable BackupManager backupManager;
    private final @Nullable Logger logger;
    private final String markersTable;
    private final String localesTable;

    public RemoteSqlPoiStorage(Path moduleDirectory, DatabaseSettings database,
                               @Nullable BackupManager backupManager, @Nullable Logger logger) {
        this.moduleDirectory = moduleDirectory;
        this.database = database;
        this.backupManager = backupManager;
        this.logger = logger;
        String prefix = database.tablePrefix();
        this.markersTable = prefix + "poi_markers";
        this.localesTable = prefix + "poi_locales";
    }

    @Override
    public String displayTarget() {
        return database.type() + "://" + database.host() + ":" + database.port() + "/" + database.database();
    }

    @Override
    public synchronized List<PoiMarker> load() throws IOException, InvalidConfigurationException {
        List<PoiMarker> markers;
        try (Connection conn = database.openRemoteConnection()) {
            ensureSchema(conn);
            markers = readAll(conn);
        } catch (SQLException exception) {
            throw new IOException("Could not load POI markers from " + displayTarget(), exception);
        }
        if (markers.isEmpty() && Files.isRegularFile(moduleDirectory.resolve("pois.yaml"))) {
            var yamlFallback = new PoiStorage(moduleDirectory, backupManager, logger);
            List<PoiMarker> imported = yamlFallback.load();
            if (!imported.isEmpty()) {
                save(imported);
                if (logger != null) {
                    logger.info("Imported " + imported.size() + " POI marker(s) from pois.yaml into " + displayTarget());
                }
                return imported;
            }
        }
        return markers;
    }

    @Override
    public synchronized void save(Collection<PoiMarker> markers) throws IOException {
        try (Connection conn = database.openRemoteConnection()) {
            ensureSchema(conn);
            conn.setAutoCommit(false);
            try {
                try (Statement clear = conn.createStatement()) {
                    clear.executeUpdate("DELETE FROM " + localesTable);
                    clear.executeUpdate("DELETE FROM " + markersTable);
                }
                try (PreparedStatement insertMarker = conn.prepareStatement(
                        "INSERT INTO " + markersTable + " ("
                                + "id, type_id, owner_uuid, owner_name, world_uuid, world_name, "
                                + "x, y, z, icon_id, custom_name, description, created_at"
                                + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)");
                     PreparedStatement insertLocale = conn.prepareStatement(
                             "INSERT INTO " + localesTable + " (marker_id, locale, localized_name) VALUES (?, ?, ?)")) {
                    for (PoiMarker marker : markers) {
                        insertMarker.setString(1, marker.id());
                        insertMarker.setString(2, marker.typeId());
                        insertMarker.setString(3, marker.ownerUuid().toString());
                        insertMarker.setString(4, marker.ownerName());
                        insertMarker.setString(5, marker.worldUuid().toString());
                        insertMarker.setString(6, marker.worldName());
                        insertMarker.setDouble(7, marker.x());
                        insertMarker.setDouble(8, marker.y());
                        insertMarker.setDouble(9, marker.z());
                        insertMarker.setString(10, marker.iconId());
                        setNullableString(insertMarker, 11, marker.customName());
                        setNullableString(insertMarker, 12, marker.description());
                        insertMarker.setLong(13, marker.createdAt());
                        insertMarker.addBatch();

                        for (var localeEntry : marker.locales().entrySet()) {
                            insertLocale.setString(1, marker.id());
                            insertLocale.setString(2, PoiType.normalizeLocale(localeEntry.getKey()));
                            insertLocale.setString(3, localeEntry.getValue());
                            insertLocale.addBatch();
                        }
                    }
                    insertMarker.executeBatch();
                    insertLocale.executeBatch();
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
            throw new IOException("Could not save POI markers to " + displayTarget(), exception);
        }
    }

    private void ensureSchema(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE IF NOT EXISTS " + markersTable + " ("
                    + "id VARCHAR(128) NOT NULL PRIMARY KEY, "
                    + "type_id VARCHAR(64) NOT NULL, "
                    + "owner_uuid VARCHAR(36) NOT NULL, "
                    + "owner_name VARCHAR(64) NOT NULL, "
                    + "world_uuid VARCHAR(36) NOT NULL, "
                    + "world_name VARCHAR(128) NOT NULL, "
                    + "x DOUBLE NOT NULL, "
                    + "y DOUBLE NOT NULL, "
                    + "z DOUBLE NOT NULL, "
                    + "icon_id VARCHAR(64) NOT NULL, "
                    + "custom_name VARCHAR(255) NULL, "
                    + "description TEXT NULL, "
                    + "created_at BIGINT NOT NULL"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci");
            stmt.execute("CREATE TABLE IF NOT EXISTS " + localesTable + " ("
                    + "marker_id VARCHAR(128) NOT NULL, "
                    + "locale VARCHAR(32) NOT NULL, "
                    + "localized_name VARCHAR(255) NOT NULL, "
                    + "PRIMARY KEY (marker_id, locale), "
                    + "CONSTRAINT fk_" + localesTable + "_marker FOREIGN KEY (marker_id) "
                    + "REFERENCES " + markersTable + " (id) ON DELETE CASCADE"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci");
        }
    }

    private List<PoiMarker> readAll(Connection conn) throws SQLException {
        Map<String, Map<String, String>> localesById = new LinkedHashMap<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT marker_id, locale, localized_name FROM " + localesTable)) {
            while (rs.next()) {
                String markerId = rs.getString(1);
                String locale = rs.getString(2);
                String value = rs.getString(3);
                if (markerId != null && locale != null && value != null && !value.isBlank()) {
                    localesById.computeIfAbsent(markerId, ignored -> new TreeMap<>())
                            .put(PoiType.normalizeLocale(locale), value.strip());
                }
            }
        }

        List<PoiMarker> markers = new ArrayList<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT id, type_id, owner_uuid, owner_name, world_uuid, world_name, "
                             + "x, y, z, icon_id, custom_name, description, created_at "
                             + "FROM " + markersTable + " ORDER BY id ASC")) {
            while (rs.next()) {
                String id = rs.getString(1);
                try {
                    String typeId = rs.getString(2);
                    UUID ownerUuid = UUID.fromString(rs.getString(3));
                    String ownerName = rs.getString(4);
                    UUID worldUuid = UUID.fromString(rs.getString(5));
                    String worldName = rs.getString(6);
                    double x = rs.getDouble(7);
                    double y = rs.getDouble(8);
                    double z = rs.getDouble(9);
                    String iconId = rs.getString(10);
                    String customName = rs.getString(11);
                    String description = rs.getString(12);
                    long createdAt = rs.getLong(13);
                    Map<String, String> locales = localesById.getOrDefault(id, Map.of());
                    markers.add(new PoiMarker(
                            id, typeId, ownerUuid, ownerName, worldUuid, worldName,
                            x, y, z, iconId, customName, description, Map.copyOf(locales), createdAt
                    ));
                } catch (IllegalArgumentException exception) {
                    if (logger != null) {
                        logger.log(Level.WARNING, "Skipping malformed POI entry '" + id + "' in " + markersTable, exception);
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
