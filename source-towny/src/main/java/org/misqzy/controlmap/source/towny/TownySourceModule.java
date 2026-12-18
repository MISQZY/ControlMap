package org.misqzy.controlmap.source.towny;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.module.CaptureSession;
import org.misqzy.controlmap.core.module.CapturedData;
import org.misqzy.controlmap.core.module.DebugInfo;
import org.misqzy.controlmap.core.module.ModuleEnvironment;
import org.misqzy.controlmap.core.module.SourceContext;
import org.misqzy.controlmap.core.module.SourceRenderResult;
import org.misqzy.controlmap.core.module.TerritorySourceModule;

/**
 * SPI facade for the Towny source module. Loads Towny classes lazily only when Towny is enabled.
 */
public final class TownySourceModule implements TerritorySourceModule {
    public static final String ID = "towny";

    private @Nullable TownySourceBackend backend;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Towny";
    }

    @Override
    public boolean isAvailable(ModuleEnvironment env) {
        return env.isPluginEnabled("Towny");
    }

    @Override
    public void enable(SourceContext context) throws Exception {
        TownySourceBackend instance = new TownySourceBackend();
        instance.enable(context);
        backend = instance;
    }

    @Override
    public void disable() {
        if (backend != null) {
            backend.disable();
            backend = null;
        }
    }

    @Override
    public boolean isActive() {
        return backend != null && backend.isActive();
    }

    @Override
    public boolean hasRenderableLayers() {
        return backend != null && backend.hasRenderableLayers();
    }

    @Override
    public boolean hasBackgroundFeatures() {
        return backend != null && backend.hasBackgroundFeatures();
    }

    @Override
    public List<LayerDescriptor> declaredLayers() {
        return backend == null ? List.of() : backend.declaredLayers();
    }

    @Override
    public Map<String, IconSpec> declaredIcons() {
        return backend == null ? Map.of() : backend.declaredIcons();
    }

    @Override
    public boolean toolbarButtonRequested() {
        return backend != null && backend.toolbarButtonRequested();
    }

    @Override
    public void requestFullRescan() {
        if (backend != null) {
            backend.requestFullRescan();
        }
    }

    @Override
    public boolean requiresFullRescan() {
        return backend != null && backend.requiresFullRescan();
    }

    @Override
    public void beforeCapturePoll() {
        if (backend != null) {
            backend.beforeCapturePoll();
        }
    }

    @Override
    public @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        return backend == null ? null : backend.beginCapture(includeMapData, fullDue);
    }

    @Override
    public SourceRenderResult processCapture(CapturedData captured) {
        return backend == null ? new SourceRenderResult(Map.of(), 0, 0) : backend.processCapture(captured);
    }

    @Override
    public List<String> debugCompletions() {
        return backend == null ? List.of() : backend.debugCompletions();
    }

    @Override
    public Optional<DebugInfo> inspectDebug(String query) {
        return backend == null ? Optional.empty() : backend.inspectDebug(query);
    }
}
