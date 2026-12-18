package org.misqzy.controlmap.source.griefprevention;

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
 * SPI facade for the GriefPrevention claims source module.
 */
public final class GriefPreventionSourceModule implements TerritorySourceModule {
    public static final String ID = "griefprevention";

    private volatile @Nullable GriefPreventionSourceBackend backend;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "GriefPrevention";
    }

    @Override
    public boolean isAvailable(ModuleEnvironment env) {
        return env.isPluginEnabled("GriefPrevention");
    }

    @Override
    public void enable(SourceContext context) throws Exception {
        var instance = new GriefPreventionSourceBackend();
        try {
            instance.enable(context);
        } catch (Exception | Error failure) {
            try {
                instance.disable();
            } catch (RuntimeException ignored) {
            }
            throw failure;
        }
        backend = instance;
    }

    @Override
    public void disable() {
        var current = backend;
        backend = null;
        if (current != null) {
            current.disable();
        }
    }

    @Override
    public boolean isActive() {
        var current = backend;
        return current != null && current.isActive();
    }

    @Override
    public boolean hasRenderableLayers() {
        var current = backend;
        return current != null && current.hasRenderableLayers();
    }

    @Override
    public List<LayerDescriptor> declaredLayers() {
        var current = backend;
        return current == null ? List.of() : current.declaredLayers();
    }

    @Override
    public Map<String, IconSpec> declaredIcons() {
        var current = backend;
        return current == null ? Map.of() : current.declaredIcons();
    }

    @Override
    public boolean toolbarButtonRequested() {
        var current = backend;
        return current != null && current.toolbarButtonRequested();
    }

    @Override
    public void requestFullRescan() {
        var current = backend;
        if (current != null) {
            current.requestFullRescan();
        }
    }

    @Override
    public @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        var current = backend;
        return current == null ? null : current.beginCapture(includeMapData, fullDue);
    }

    @Override
    public SourceRenderResult processCapture(CapturedData captured) {
        var current = backend;
        return current == null ? new SourceRenderResult(Map.of(), 0, 0) : current.processCapture(captured);
    }

    @Override
    public List<String> debugCompletions() {
        var current = backend;
        return current == null ? List.of() : current.debugCompletions();
    }

    @Override
    public Optional<DebugInfo> inspectDebug(String query) {
        var current = backend;
        return current == null ? Optional.empty() : current.inspectDebug(query);
    }
}
