package org.misqzy.controlmap.core.module;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public record DebugInfo(String name, String sourceId, Map<String, String> details) {
    public DebugInfo {
        details = details == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(details));
    }
}
