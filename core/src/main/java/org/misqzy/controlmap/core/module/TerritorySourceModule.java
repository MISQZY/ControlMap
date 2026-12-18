package org.misqzy.controlmap.core.module;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;

/**
 * SPI contract for a territory data source module (e.g. Towny, Lands, Factions, WorldGuard).
 * Implementations are discovered via {@link java.util.ServiceLoader} or registered programmatically.
 */
public interface TerritorySourceModule extends ControlMapModule {
    boolean isAvailable(ModuleEnvironment env);

    /**
     * Optional early hook invoked during plugin {@code onLoad} (e.g. WorldGuard custom flag registration).
     */
    default void onLoad(ModuleEnvironment env) {}

    void enable(SourceContext context) throws Exception;

    void disable();

    boolean isActive();

    boolean hasRenderableLayers();

    /**
     * Returns {@code true} if this source runs background features (e.g. PlaceholderAPI data)
     * even when no map platform is currently ready.
     */
    default boolean hasBackgroundFeatures() {
        return false;
    }

    List<LayerDescriptor> declaredLayers();

    Map<String, IconSpec> declaredIcons();

    default boolean toolbarButtonRequested() {
        return false;
    }

    void requestFullRescan();

    /**
     * Called on the main thread before polling for changes; can force a full rescan if needed.
     */
    default boolean requiresFullRescan() {
        return false;
    }

    /**
     * Called on the main thread at the start of a refresh cycle before {@link #beginCapture}.
     */
    default void beforeCapturePoll() {}

    /**
     * Starts a time-sliced capture on the main thread, or returns {@code null} if nothing needs updating.
     */
    @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue);

    /**
     * Processes captured data asynchronously into map-agnostic {@link SourceRenderResult}.
     */
    SourceRenderResult processCapture(CapturedData captured);

    default List<String> debugCompletions() {
        return List.of();
    }

    default Optional<DebugInfo> inspectDebug(String query) {
        return Optional.empty();
    }
}
