package org.misqzy.controlmap.core.model;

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
        groupTranslations = groupTranslations == null ? Map.of() : Map.copyOf(groupTranslations);
        moduleTranslations = moduleTranslations == null ? Map.of() : Map.copyOf(moduleTranslations);
        toolbarTranslations = toolbarTranslations == null ? Map.of() : Map.copyOf(toolbarTranslations);
    }

    public FrameMetadata(List<LayerDescriptor> layers,
                         Map<String, IconSpec> icons,
                         Map<String, Map<String, String>> groupTranslations,
                         Map<String, Map<String, String>> toolbarTranslations,
                         boolean toolbarButtonEnabled) {
        this(layers, icons, groupTranslations, Map.of(), toolbarTranslations, toolbarButtonEnabled);
    }
}
