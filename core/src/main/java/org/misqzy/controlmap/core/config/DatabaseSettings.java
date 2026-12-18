package org.misqzy.controlmap.core.config;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Properties;

import org.bukkit.configuration.ConfigurationSection;
import org.jspecify.annotations.Nullable;

/**
 * Shared persistence configuration for ControlMap modules ({@code yaml}, {@code sqlite}, {@code mysql}, {@code mariadb}).
 * Uses {@link Driver#connect(String, Properties)} directly so JDBC drivers loaded via Bukkit/Paper
 * {@code libraries:} classloaders work reliably without {@code DriverManager} classloader visibility issues.
 */
public record DatabaseSettings(
        String type,
        String host,
        int port,
        String database,
        String username,
        String password,
        boolean useSsl,
        String tablePrefix,
        String parameters
) {
    public static final DatabaseSettings YAML_DEFAULT = new DatabaseSettings(
            "yaml", "localhost", 3306, "controlmap", "root", "", false, "cm_", ""
    );

    public DatabaseSettings {
        type = normalizeType(type);
        host = (host == null || host.isBlank()) ? "localhost" : host.strip();
        port = (port <= 0 || port > 65535) ? 3306 : port;
        database = (database == null || database.isBlank()) ? "controlmap" : database.strip();
        username = username == null ? "" : username.strip();
        password = password == null ? "" : password;
        tablePrefix = sanitizePrefix(tablePrefix);
        parameters = parameters == null ? "" : parameters.strip();
    }

    public boolean isRemoteSql() {
        return "mysql".equals(type) || "mariadb".equals(type);
    }

    public boolean isSqlite() {
        return "sqlite".equals(type);
    }

    public static String normalizeType(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "yaml";
        }
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "sqlite", "sqlite3", "db" -> "sqlite";
            case "mysql" -> "mysql";
            case "mariadb" -> "mariadb";
            default -> "yaml";
        };
    }

    public static String sanitizePrefix(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "cm_";
        }
        String cleaned = raw.strip().replaceAll("[^a-zA-Z0-9_]", "");
        if (cleaned.isEmpty() || cleaned.length() > 32) {
            return "cm_";
        }
        return cleaned;
    }

    public static DatabaseSettings fromSection(@Nullable ConfigurationSection section) {
        if (section == null) {
            return YAML_DEFAULT;
        }
        return new DatabaseSettings(
                section.getString("type", "yaml"),
                section.getString("host", "localhost"),
                section.getInt("port", 3306),
                section.getString("database", "controlmap"),
                section.getString("username", section.getString("user", "root")),
                section.getString("password", ""),
                section.getBoolean("use-ssl", false),
                section.getString("table-prefix", "cm_"),
                section.getString("parameters", "")
        );
    }

    public boolean isRemoteDriverAvailable() {
        return resolveDriver() != null;
    }

    public Connection openRemoteConnection() throws SQLException {
        ResolvedDriver resolved = resolveDriver();
        if (resolved == null) {
            throw new SQLException("No MariaDB or MySQL JDBC driver found on the classpath");
        }
        String url = buildJdbcUrl(resolved.mariadb());
        var props = new Properties();
        if (!username.isEmpty()) {
            props.setProperty("user", username);
        }
        if (!password.isEmpty()) {
            props.setProperty("password", password);
        }
        Connection conn = resolved.driver().connect(url, props);
        if (conn == null) {
            throw new SQLException("JDBC driver rejected connection URL: " + url);
        }
        return conn;
    }

    String buildJdbcUrl(boolean mariadbDriver) {
        String scheme = mariadbDriver ? "jdbc:mariadb://" : "jdbc:mysql://";
        var sb = new StringBuilder(scheme)
                .append(host).append(':').append(port).append('/').append(database)
                .append("?useUnicode=true&characterEncoding=utf8&connectTimeout=5000&socketTimeout=10000");
        if (mariadbDriver) {
            sb.append(useSsl ? "&sslMode=trust" : "&sslMode=disable");
        } else {
            sb.append("&useSSL=").append(useSsl).append("&allowPublicKeyRetrieval=true");
        }
        if (!parameters.isEmpty()) {
            String extra = parameters.startsWith("&") || parameters.startsWith("?")
                    ? parameters.substring(1) : parameters;
            if (!extra.isEmpty()) {
                sb.append('&').append(extra);
            }
        }
        return sb.toString();
    }

    private record ResolvedDriver(Driver driver, boolean mariadb) {}

    private @Nullable ResolvedDriver resolveDriver() {
        // Prefer MariaDB driver for mariadb (and as universal fallback), MySQL driver for mysql.
        if ("mysql".equals(type)) {
            Driver mysql = tryInstantiateDriver("com.mysql.cj.jdbc.Driver");
            if (mysql != null) {
                return new ResolvedDriver(mysql, false);
            }
            Driver mariadb = tryInstantiateDriver("org.mariadb.jdbc.Driver");
            if (mariadb != null) {
                return new ResolvedDriver(mariadb, true);
            }
            return null;
        }
        Driver mariadb = tryInstantiateDriver("org.mariadb.jdbc.Driver");
        if (mariadb != null) {
            return new ResolvedDriver(mariadb, true);
        }
        Driver mysql = tryInstantiateDriver("com.mysql.cj.jdbc.Driver");
        if (mysql != null) {
            return new ResolvedDriver(mysql, false);
        }
        return null;
    }

    private static @Nullable Driver tryInstantiateDriver(String className) {
        ClassLoader[] loaders = new ClassLoader[]{
                DatabaseSettings.class.getClassLoader(),
                Thread.currentThread().getContextClassLoader(),
                ClassLoader.getSystemClassLoader()
        };
        for (ClassLoader loader : loaders) {
            if (loader == null) {
                continue;
            }
            try {
                Class<?> raw = Class.forName(className, true, loader);
                if (Driver.class.isAssignableFrom(raw)) {
                    return (Driver) raw.getDeclaredConstructor().newInstance();
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }
}
