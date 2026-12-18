package org.misqzy.controlmap.core.module;

import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.RenderFrame;

/**
 * SPI contract for a web-map rendering backend (e.g. BlueMap, Squaremap, Pl3xMap, Dynmap).
 * Implementations are discovered via {@link java.util.ServiceLoader} or registered programmatically.
 */
public interface MapPlatformModule extends ControlMapModule {
    boolean isAvailable(ModuleEnvironment env);

    /**
     * Optional early hook invoked during plugin {@code onLoad} (e.g. BlueMap web asset registration).
     */
    default void onLoad(MapPlatformContext context) {}

    void enable(MapPlatformContext context, FrameMetadata metadata) throws Exception;

    void updateMetadata(FrameMetadata metadata);

    boolean isReady();

    /**
     * Monotonically increasing counter bumped whenever the underlying map plugin restarts or reloads,
     * signaling the core engine to re-publish the current frame.
     */
    long readinessGeneration();

    void publish(RenderFrame frame);

    void disable();
}
