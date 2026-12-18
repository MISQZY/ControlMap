package org.misqzy.controlmap.source.poi.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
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
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.model.PoiType;

/**
 * Optional SQLite persistence backend for POI markers ({@code modules/poi/pois.db}).
 * Uses the server-bundled {@code org.sqlite.JDBC} driver via standard {@code java.sql.*} APIs.
 * Automatically imports existing markers from {@code pois.yaml} when the database is initially empty.
 */
public final class SqlitePoiStorage implements PoiMarkerStore {
    public static final String FILE_NAME = "pois.db";

    private final Path moduleDirectory;
    private final Path dbPath;
    private final @Nullable BackupManager backupManager;
    private final @Nullable Logger logger;

    public SqlitePoiStorage(Path moduleDirectory) {
        this(moduleDirectory, null, null);
    }

    public SqlitePoiStorage(Path moduleDirectory, @Nullable BackupManager backupManager, @Nullable Logger logger) {
        this.moduleDirectory = moduleDirectory;
        this.dbPath = moduleDirectory.resolve(FILE_NAME);
        this.backupManager = backupManager;
        this.logger = logger;
    }

    public static boolean isDriverAvailable() {
        try {
            Class.forName("org.sqlite.JDBC");
            return true;
        } catch (ClassNotFoundException | LinkageError ignored) {
            return false;
        }
    }

    @Override
    public String displayTarget() {
        return FILE_NAME;
    }

    @Override
    public synchronized List<PoiMarker> load() throws IOException, InvalidConfigurationException {
        Files.createDirectories(moduleDirectory);
        boolean dbExisted = Files.isRegularFile(dbPath);
        List<PoiMarker> markers;
        try (Connection conn = openConnection()) {
            ensureSchema(conn);
            markers = readAll(conn);
        } catch (SQLException exception) {
            throw new IOException("Could not load POI markers from " + dbPath, exception);
        }
        if (markers.isEmpty() && !dbExisted && Files.isRegularFile(moduleDirectory.resolve("pois.yaml"))) {
            var yamlFallback = new PoiStorage(moduleDirectory, backupManager, logger);
            List<PoiMarker> imported = yamlFallback.load();
            if (!imported.isEmpty()) {
                save(imported);
                if (logger != null) {
                    logger.info("Imported " + imported.size() + " POI marker(s) from pois.yaml into " + FILE_NAME);
                }
                return imported;
            }
        }
        return markers;
    }

    @Override
    public synchronized void save(Collection<PoiMarker> markers) throws IOException {
        Files.createDirectories(moduleDirectory);
        try (Connection conn = openConnection()) {
            ensureSchema(conn);
            conn.setAutoCommit(false);
            try {
                try (Statement clear = conn.createStatement()) {
                    clear.executeUpdate("DELETE FROM poi_locales");
                    clear.executeUpdate("DELETE FROM poi_markers");
                }
                try (PreparedStatement insertMarker = conn.prepareStatement("""
                                INSERT INTO poi_markers (
                                    id, type_id, owner_uuid, owner_name, world_uuid, world_name,
                                    x, y, z, icon_id, custom_name, description, created_at
                                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                                """);
                     PreparedStatement insertLocale = conn.prepareStatement(
                             "INSERT INTO poi_locales (marker_id, locale, localized_name) VALUES (?, ?, ?)")) {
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
            throw new IOException("Could not save POI markers to " + dbPath, exception);
        }
    }

    private Connection openConnection() throws SQLException {
        Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbPath.toAbsolutePath());
        try (Statement pragma = conn.createStatement()) {
            pragma.execute("PRAGMA journal_mode=WAL");
            pragma.execute("PRAGMA synchronous=NORMAL");
            pragma.execute("PRAGMA foreign_keys=ON");
            pragma.execute("PRAGMA busy_timeout=5000");
        }
        return conn;
    }

    private static void ensureSchema(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS poi_markers (
                        id TEXT PRIMARY KEY,
                        type_id TEXT NOT NULL,
                        owner_uuid TEXT NOT NULL,
                        owner_name TEXT NOT NULL,
                        world_uuid TEXT NOT NULL,
                        world_name TEXT NOT NULL,
                        x REAL NOT NULL,
                        y REAL NOT NULL,
                        z REAL NOT NULL,
                        icon_id TEXT NOT NULL,
                        custom_name TEXT,
                        description TEXT,
                        created_at INTEGER NOT NULL
                    )
                    """);
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS poi_locales (
                        marker_id TEXT NOT NULL,
                        locale TEXT NOT NULL,
                        localized_name TEXT NOT NULL,
                        PRIMARY KEY (marker_id, locale),
                        FOREIGN KEY (marker_id) REFERENCES poi_markers(id) ON DELETE CASCADE
                    )
                    """);
        }
    }

    private List<PoiMarker> readAll(Connection conn) throws SQLException {
        Map<String, Map<String, String>> localesById = new LinkedHashMap<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT marker_id, locale, localized_name FROM poi_locales")) {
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
             ResultSet rs = stmt.executeQuery("""
                     SELECT id, type_id, owner_uuid, owner_name, world_uuid, world_name,
                            x, y, z, icon_id, custom_name, description, created_at
                     FROM poi_markers
                     ORDER BY id ASC
                     """)) {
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
                        logger.log(Level.WARNING, "Skipping malformed POI entry '" + id + "' in " + FILE_NAME, exception);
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
