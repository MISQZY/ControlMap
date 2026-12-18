package org.misqzy.controlmap.map.dynmap;

import java.util.Locale;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.RenderFrame;
import org.misqzy.controlmap.core.module.MapPlatformContext;
import org.misqzy.controlmap.core.module.MapPlatformModule;
import org.misqzy.controlmap.core.module.ModuleEnvironment;

/**
 * SPI facade for the Dynmap platform module. Defers Dynmap API class loading until Dynmap is enabled.
 */
public final class DynmapPlatformModule implements MapPlatformModule {
    public static final String ID = "dynmap";
    private static final String SET_PREFIX = "controlmap.";

    private volatile @Nullable DynmapBackend backend;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Dynmap";
    }

    @Override
    public boolean isAvailable(ModuleEnvironment env) {
        return env.isPluginEnabled("dynmap");
    }

    @Override
    public void enable(MapPlatformContext context, FrameMetadata metadata) {
        var current = backend;
        if (current == null) {
            current = new DynmapBackend();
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

    static String setId(String layerId) {
        return SET_PREFIX + layerId;
    }

    static String iconId(String key) {
        String lower = key.toLowerCase(Locale.ROOT);
        String normalized = lower.replaceAll("[^a-z0-9_-]", "_");
        if (normalized.isEmpty()) {
            return "cm_icon_" + Integer.toHexString(key.hashCode());
        }
        if (!normalized.equals(lower)) {
            return "cm_" + normalized + "_" + Integer.toHexString(key.hashCode());
        }
        return "cm_" + normalized;
    }
}
