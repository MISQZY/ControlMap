package org.misqzy.controlmap.map.bluemap;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.RenderFrame;
import org.misqzy.controlmap.core.module.MapPlatformContext;
import org.misqzy.controlmap.core.module.MapPlatformModule;
import org.misqzy.controlmap.core.module.ModuleEnvironment;

/**
 * SPI facade for the BlueMap platform module. Defers BlueMap API class loading until BlueMap is present.
 */
public final class BlueMapPlatformModule implements MapPlatformModule {
    public static final String ID = "bluemap";

    private volatile @Nullable BlueMapBackend backend;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "BlueMap";
    }

    @Override
    public boolean isAvailable(ModuleEnvironment env) {
        return env.isPluginEnabled("BlueMap");
    }

    @Override
    public void onLoad(MapPlatformContext context) {
        if (!context.environment().isPluginPresent("BlueMap")) {
            return;
        }
        var current = backend;
        if (current == null) {
            current = new BlueMapBackend();
            backend = current;
        }
        current.onLoad(context);
    }

    @Override
    public void enable(MapPlatformContext context, FrameMetadata metadata) {
        var current = backend;
        if (current == null) {
            current = new BlueMapBackend();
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
}
