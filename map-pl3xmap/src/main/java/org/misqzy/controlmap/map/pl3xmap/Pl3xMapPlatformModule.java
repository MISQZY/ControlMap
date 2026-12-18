package org.misqzy.controlmap.map.pl3xmap;

import java.util.Locale;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.RenderFrame;
import org.misqzy.controlmap.core.module.MapPlatformContext;
import org.misqzy.controlmap.core.module.MapPlatformModule;
import org.misqzy.controlmap.core.module.ModuleEnvironment;

/**
 * SPI facade for the Pl3xMap v3 platform module. Defers Pl3xMap API class loading until Pl3xMap is enabled.
 */
public final class Pl3xMapPlatformModule implements MapPlatformModule {
    public static final String ID = "pl3xmap";

    private volatile @Nullable Pl3xMapBackend backend;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Pl3xMap";
    }

    @Override
    public boolean isAvailable(ModuleEnvironment env) {
        return env.isPluginEnabled("Pl3xMap");
    }

    @Override
    public void enable(MapPlatformContext context, FrameMetadata metadata) {
        var current = backend;
        if (current == null) {
            current = new Pl3xMapBackend();
            backend = current;
        }
        current.enable(context, metadata);
    }

    @Override
    public void updateMetadata(FrameMetadata metadata) {
        var current = backend;
        if (current != null) {
            current.updateMetadata(metadata);
        }
    }

    @Override
    public boolean isReady() {
        var current = backend;
        return current != null && current.isReady();
    }

    @Override
    public long readinessGeneration() {
        var current = backend;
        return current == null ? 0L : current.readinessGeneration();
    }

    @Override
    public void publish(RenderFrame frame) {
        var current = backend;
        if (current != null) {
            current.publish(frame);
        }
    }

    @Override
    public void disable() {
        var current = backend;
        backend = null;
        if (current != null) {
            current.disable();
        }
    }

    static String layerKey(String layerId) {
        return "controlmap_" + sanitize(layerId);
    }

    static String iconKey(String key) {
        return "controlmap_icon_" + sanitize(key);
    }

    static String sanitize(String raw) {
        String lower = raw.toLowerCase(Locale.ROOT);
        String normalized = lower.replaceAll("[^a-z0-9._-]", "_");
        if (normalized.isEmpty()) {
            return "item_" + Integer.toHexString(raw.hashCode());
        }
        if (!normalized.equals(raw)) {
            return normalized + "_" + Integer.toHexString(raw.hashCode());
        }
        return normalized;
    }
}
