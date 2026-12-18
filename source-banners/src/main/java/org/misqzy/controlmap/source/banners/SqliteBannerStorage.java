package org.misqzy.controlmap.source.banners;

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
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.configuration.InvalidConfigurationException;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.config.BackupManager;
import org.misqzy.controlmap.core.model.WorldRef;

/**
 * Optional SQLite persistence backend for banner and sign markers ({@code modules/banners/banners.db}).
 * Uses the server-bundled {@code org.sqlite.JDBC} driver via standard {@code java.sql.*} APIs.
 * Automatically imports existing markers from {@code banners.yaml} when the database is initially empty.
 */
public final class SqliteBannerStorage implements BannerMarkerStore {
    public static final String FILE_NAME = "banners.db";

    private final Path moduleDirectory;
    private final Path dbPath;
    private final @Nullable BackupManager backupManager;
    private final @Nullable Logger logger;

    public SqliteBannerStorage(Path moduleDirectory, @Nullable Logger logger) {
        this(moduleDirectory, null, logger);
    }

    public SqliteBannerStorage(Path moduleDirectory, @Nullable BackupManager backupManager, @Nullable Logger logger) {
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
    public synchronized List<BannerMarker> load() throws IOException, InvalidConfigurationException {
        Files.createDirectories(moduleDirectory);
        boolean dbExisted = Files.isRegularFile(dbPath);
        List<BannerMarker> markers;
        try (Connection conn = openConnection()) {
            ensureSchema(conn);
            markers = readAll(conn);
        } catch (SQLException exception) {
            throw new IOException("Could not load banner markers from " + dbPath, exception);
        }
        if (markers.isEmpty() && !dbExisted && Files.isRegularFile(moduleDirectory.resolve("banners.yaml"))) {
            var yamlFallback = new BannerStorage(moduleDirectory, backupManager, logger);
            List<BannerMarker> imported = yamlFallback.load();
            if (!imported.isEmpty()) {
                save(imported);
                if (logger != null) {
                    logger.info("Imported " + imported.size() + " banner/sign marker(s) from banners.yaml into " + FILE_NAME);
                }
                return imported;
            }
        }
        return markers;
    }

    @Override
    public synchronized void save(Collection<BannerMarker> markers) throws IOException {
        Files.createDirectories(moduleDirectory);
        try (Connection conn = openConnection()) {
            ensureSchema(conn);
            conn.setAutoCommit(false);
            try {
                try (Statement clear = conn.createStatement()) {
                    clear.executeUpdate("DELETE FROM banner_markers");
                }
                try (PreparedStatement insert = conn.prepareStatement("""
                        INSERT INTO banner_markers (
                            id, kind, world_uuid, world_name, x, y, z,
                            label, description, color, owner_uuid, owner_name
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)) {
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
            throw new IOException("Could not save banner markers to " + dbPath, exception);
        }
    }

    private Connection openConnection() throws SQLException {
        Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbPath.toAbsolutePath());
        try (Statement pragma = conn.createStatement()) {
            pragma.execute("PRAGMA journal_mode=WAL");
            pragma.execute("PRAGMA synchronous=NORMAL");
            pragma.execute("PRAGMA busy_timeout=5000");
        }
        return conn;
    }

    private static void ensureSchema(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS banner_markers (
                        id TEXT PRIMARY KEY,
                        kind TEXT NOT NULL,
                        world_uuid TEXT NOT NULL,
                        world_name TEXT NOT NULL,
                        x INTEGER NOT NULL,
                        y INTEGER NOT NULL,
                        z INTEGER NOT NULL,
                        label TEXT NOT NULL,
                        description TEXT,
                        color TEXT,
                        owner_uuid TEXT NOT NULL,
                        owner_name TEXT NOT NULL
                    )
                    """);
        }
    }

    private List<BannerMarker> readAll(Connection conn) throws SQLException {
        List<BannerMarker> markers = new ArrayList<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("""
                     SELECT id, kind, world_uuid, world_name, x, y, z,
                            label, description, color, owner_uuid, owner_name
                     FROM banner_markers
                     ORDER BY id ASC
                     """)) {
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
                        logger.log(Level.WARNING, "Skipping malformed banner marker '" + id + "' in " + FILE_NAME, exception);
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
