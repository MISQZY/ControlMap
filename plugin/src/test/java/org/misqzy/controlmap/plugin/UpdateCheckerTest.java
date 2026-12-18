package org.misqzy.controlmap.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class UpdateCheckerTest {
    @Test
    void comparesSemanticVersionsAndSnapshotsCorrectly() {
        assertTrue(UpdateChecker.isNewerVersion("1.0.1", "1.0.0"));
        assertTrue(UpdateChecker.isNewerVersion("v1.1.0", "1.0.9"));
        assertTrue(UpdateChecker.isNewerVersion("2.0.0", "1.9.9"));
        assertTrue(UpdateChecker.isNewerVersion("1.0.0", "1.0.0-SNAPSHOT"));

        assertFalse(UpdateChecker.isNewerVersion("1.0.0", "1.0.0"));
        assertFalse(UpdateChecker.isNewerVersion("v1.0.0", "1.0.0"));
        assertFalse(UpdateChecker.isNewerVersion("0.9.9", "1.0.0"));
        assertFalse(UpdateChecker.isNewerVersion("1.0.0-SNAPSHOT", "1.0.0"));
        assertFalse(UpdateChecker.isNewerVersion("", "1.0.0"));
    }

    @Test
    void parsesGitHubReleaseJsonPayload() {
        String json = """
                {
                  "tag_name": "v1.2.0",
                  "html_url": "https://github.com/MISQZY/ControlMap/releases/tag/v1.2.0"
                }
                """;
        var parsed = UpdateChecker.parseReleaseJson(json).orElseThrow();
        assertEquals("1.2.0", parsed.version());
        assertEquals("https://github.com/MISQZY/ControlMap/releases/tag/v1.2.0", parsed.url());
        assertTrue(UpdateChecker.parseReleaseJson("{}").isEmpty());
    }
}
