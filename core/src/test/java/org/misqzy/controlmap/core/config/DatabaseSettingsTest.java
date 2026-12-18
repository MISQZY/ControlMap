package org.misqzy.controlmap.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class DatabaseSettingsTest {
    @Test
    void parsesSettingsSanitizesPrefixAndBuildsJdbcUrls() throws Exception {
        var yaml = new YamlConfiguration();
        yaml.loadFromString("""
                database:
                  type: MariaDB
                  host: mariadb
                  port: 3306
                  database: controlmap
                  username: duck
                  password: secret
                  use-ssl: false
                  table-prefix: "cm_drop;--"
                  parameters: "autoReconnect=true"
                """);

        DatabaseSettings db = DatabaseSettings.fromSection(yaml.getConfigurationSection("database"));
        assertEquals("mariadb", db.type());
        assertTrue(db.isRemoteSql());
        assertFalse(db.isSqlite());
        assertEquals("mariadb", db.host());
        assertEquals(3306, db.port());
        assertEquals("controlmap", db.database());
        assertEquals("duck", db.username());
        assertEquals("cm_drop", db.tablePrefix());

        String mariaUrl = db.buildJdbcUrl(true);
        assertTrue(mariaUrl.startsWith("jdbc:mariadb://mariadb:3306/controlmap?"));
        assertTrue(mariaUrl.contains("sslMode=disable"));
        assertTrue(mariaUrl.contains("autoReconnect=true"));

        String mysqlUrl = db.buildJdbcUrl(false);
        assertTrue(mysqlUrl.startsWith("jdbc:mysql://mariadb:3306/controlmap?"));
        assertTrue(mysqlUrl.contains("useSSL=false"));
        assertTrue(mysqlUrl.contains("allowPublicKeyRetrieval=true"));
    }
}
