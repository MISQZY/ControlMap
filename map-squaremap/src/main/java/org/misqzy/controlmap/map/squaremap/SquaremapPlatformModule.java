package org.misqzy.controlmap.map.squaremap;

import java.util.Locale;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.RenderFrame;
import org.misqzy.controlmap.core.module.MapPlatformContext;
import org.misqzy.controlmap.core.module.MapPlatformModule;
import org.misqzy.controlmap.core.module.ModuleEnvironment;

/**
 * SPI facade for the squaremap platform module. Defers squaremap API class loading until squaremap is enabled.
 */
public final class SquaremapPlatformModule implements MapPlatformModule {
    public static final String ID = "squaremap";

    private @Nullable SquaremapBackend backend;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "squaremap";
    }

    @Override
    public boolean isAvailable(ModuleEnvironment env) {
        return env.isPluginEnabled("squaremap");
    }

    @Override
    public void enable(MapPlatformContext context, FrameMetadata metadata) {
        if (backend == null) {
            backend = new SquaremapBackend();
        }
        backend.enable(context, metadata);
    }

    @Override
    public void updateMetadata(FrameMetadata metadata) {
        if (backend != null) {
            backend.updateMetadata(metadata);
        }
    }

    @Override
    public boolean isReady() {
        return backend != null && backend.isReady();
    }

    @Override
    public long readinessGeneration() {
        return backend == null ? 0L : backend.readinessGeneration();
    }

    @Override
    public void publish(RenderFrame frame) {
        if (backend != null) {
            backend.publish(frame);
        }
    }

    @Override
    public void disable() {
        if (backend != null) {
            backend.disable();
            backend = null;
        }
    }

    static String sanitize(String raw) {
        String lower = raw.toLowerCase(Locale.ROOT);
        String normalized = lower.replaceAll("[^a-z0-9._-]", "_");
        if (normalized.isEmpty()) {
            return "item_" + Integer.toHexString(raw.hashCode());
        }
        if (!normalized.equals(lower)) {
            return normalized + "_" + Integer.toHexString(raw.hashCode());
        }
        return normalized;
    }
}
