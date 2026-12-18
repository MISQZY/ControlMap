package org.misqzy.controlmap.core.module;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Read-only access to the active server localization and all available locale bundles.
 */
public interface LocalizationBundle {
    String activeLocale();

    default Set<String> availableLocales() {
        return Set.of(activeLocale());
    }

    Optional<String> findText(String key);

    String text(String key, String fallback);

    Map<String, String> translations(String key);

    Map<String, String> section(String path);

    Map<String, Map<String, String>> sectionTranslations(String path);
}
