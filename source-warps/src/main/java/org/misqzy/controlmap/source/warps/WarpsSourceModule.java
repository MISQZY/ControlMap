package org.misqzy.controlmap.source.warps;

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
 * SPI facade for the Server Warps source module (EssentialsX, HuskHomes, CMI).
 */
public final class WarpsSourceModule implements TerritorySourceModule {
    public static final String ID = "warps";

    private @Nullable WarpsSourceBackend backend;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Warps";
    }

    @Override
    public boolean isAvailable(ModuleEnvironment env) {
        return env.isPluginEnabled("Essentials")
                || env.isPluginEnabled("HuskHomes")
                || env.isPluginEnabled("CMI");
    }

    @Override
    public void enable(SourceContext context) throws Exception {
        var instance = new WarpsSourceBackend();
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
