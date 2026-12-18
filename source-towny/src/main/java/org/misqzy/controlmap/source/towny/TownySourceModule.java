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

    private volatile @Nullable TownySourceBackend backend;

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
        try {
            instance.enable(context);
            backend = instance;
        } catch (Throwable failure) {
            try {
                instance.disable();
            } catch (Throwable ignored) {
            }
            throw failure;
        }
    }

    @Override
    public void disable() {
        TownySourceBackend current = backend;
        backend = null;
        if (current != null) {
            current.disable();
        }
    }

    @Override
    public boolean isActive() {
        TownySourceBackend current = backend;
        return current != null && current.isActive();
    }

    @Override
    public boolean hasRenderableLayers() {
        TownySourceBackend current = backend;
        return current != null && current.hasRenderableLayers();
    }

    @Override
    public boolean hasBackgroundFeatures() {
        TownySourceBackend current = backend;
        return current != null && current.hasBackgroundFeatures();
    }

    @Override
    public List<LayerDescriptor> declaredLayers() {
        TownySourceBackend current = backend;
        return current == null ? List.of() : current.declaredLayers();
    }

    @Override
    public Map<String, IconSpec> declaredIcons() {
        TownySourceBackend current = backend;
        return current == null ? Map.of() : current.declaredIcons();
    }

    @Override
    public boolean toolbarButtonRequested() {
        TownySourceBackend current = backend;
        return current != null && current.toolbarButtonRequested();
    }

    @Override
    public void requestFullRescan() {
        TownySourceBackend current = backend;
        if (current != null) {
            current.requestFullRescan();
        }
    }

    @Override
    public boolean requiresFullRescan() {
        TownySourceBackend current = backend;
        return current != null && current.requiresFullRescan();
    }

    @Override
    public void beforeCapturePoll() {
        TownySourceBackend current = backend;
        if (current != null) {
            current.beforeCapturePoll();
        }
    }

    @Override
    public @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        TownySourceBackend current = backend;
        return current == null ? null : current.beginCapture(includeMapData, fullDue);
    }

    @Override
    public SourceRenderResult processCapture(CapturedData captured) {
        TownySourceBackend current = backend;
        return current == null ? new SourceRenderResult(Map.of(), 0, 0) : current.processCapture(captured);
    }

    @Override
    public List<String> debugCompletions() {
        TownySourceBackend current = backend;
        return current == null ? List.of() : current.debugCompletions();
    }

    @Override
    public Optional<DebugInfo> inspectDebug(String query) {
        TownySourceBackend current = backend;
        return current == null ? Optional.empty() : current.inspectDebug(query);
    }
}
