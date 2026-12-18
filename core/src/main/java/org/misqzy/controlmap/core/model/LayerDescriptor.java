package org.misqzy.controlmap.core.model;

import java.util.Map;

public record LayerDescriptor(String id, String sourceId, String group, String name,
                              boolean hiddenByDefault, int sorting, int renderOrder,
                              Map<String, String> nameTranslations) {
    public LayerDescriptor {
        nameTranslations = nameTranslations == null ? Map.of() : Map.copyOf(nameTranslations);
    }

    public boolean basic() {
        return "basic".equals(group);
    }
}
