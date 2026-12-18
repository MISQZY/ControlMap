package org.misqzy.controlmap.source.poi.model;

public enum PoiAction {
    CREATE("create"),
    MOVE("move"),
    RENAME("rename"),
    ICON("icon"),
    DELETE("delete");

    private final String key;

    PoiAction(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }
}
