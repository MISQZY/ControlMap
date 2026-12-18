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
        if (backend == null) {
            backend = new BlueMapBackend();
        }
        backend.onLoad(context);
    }

    @Override
    public void enable(MapPlatformContext context, FrameMetadata metadata) {
        if (backend == null) {
            backend = new BlueMapBackend();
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
}
