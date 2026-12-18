package org.misqzy.controlmap.core.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record FrameMetadata(List<LayerDescriptor> layers,
                            Map<String, IconSpec> icons,
                            Map<String, Map<String, String>> groupTranslations,
                            Map<String, Map<String, String>> moduleTranslations,
                            Map<String, Map<String, String>> toolbarTranslations,
                            boolean toolbarButtonEnabled) {
    public static final FrameMetadata EMPTY = new FrameMetadata(List.of(), Map.of(), Map.of(), Map.of(), Map.of(), false);

    public FrameMetadata {
        layers = layers == null ? List.of() : List.copyOf(layers);
        icons = icons == null ? Map.of() : Map.copyOf(icons);
        groupTranslations = copyNested(groupTranslations);
        moduleTranslations = copyNested(moduleTranslations);
        toolbarTranslations = copyNested(toolbarTranslations);
    }

    private static Map<String, Map<String, String>> copyNested(Map<String, Map<String, String>> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        var copy = new LinkedHashMap<String, Map<String, String>>(source.size());
        source.forEach((key, value) -> copy.put(key, value == null ? Map.of() : Map.copyOf(value)));
        return Map.copyOf(copy);
    }

    public FrameMetadata(List<LayerDescriptor> layers,
                         Map<String, IconSpec> icons,
                         Map<String, Map<String, String>> groupTranslations,
                         Map<String, Map<String, String>> toolbarTranslations,
                         boolean toolbarButtonEnabled) {
        this(layers, icons, groupTranslations, Map.of(), toolbarTranslations, toolbarButtonEnabled);
    }
}
