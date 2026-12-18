package org.misqzy.controlmap.source.poi;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.IconSpec;
import org.misqzy.controlmap.core.model.LayerDescriptor;
import org.misqzy.controlmap.core.module.CaptureSession;
import org.misqzy.controlmap.core.module.CapturedData;
import org.misqzy.controlmap.core.module.DebugInfo;
import org.misqzy.controlmap.core.module.MarkerTransferCapable;
import org.misqzy.controlmap.core.module.ModuleEnvironment;
import org.misqzy.controlmap.core.module.SourceContext;
import org.misqzy.controlmap.core.module.SourceRenderResult;
import org.misqzy.controlmap.core.module.TerritorySourceModule;

/**
 * Built-in POI Marker Manager source module (integrated from BlueMap-POIControlMap).
 * Works across all connected map platforms without requiring any external territory plugin.
 */
public final class PoiSourceModule implements TerritorySourceModule, MarkerTransferCapable {
    public static final String ID = "poi";

    private volatile @Nullable PoiSourceBackend backend;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "POI";
    }

    @Override
    public boolean isAvailable(ModuleEnvironment env) {
        return true;
    }

    @Override
    public void enable(SourceContext context) throws Exception {
        var instance = new PoiSourceBackend();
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
        PoiSourceBackend current = backend;
        backend = null;
        if (current != null) {
            current.disable();
        }
    }

    @Override
    public boolean isActive() {
        PoiSourceBackend current = backend;
        return current != null && current.isActive();
    }

    @Override
    public boolean hasRenderableLayers() {
        PoiSourceBackend current = backend;
        return current != null && current.hasRenderableLayers();
    }

    @Override
    public List<LayerDescriptor> declaredLayers() {
        PoiSourceBackend current = backend;
        return current == null ? List.of() : current.declaredLayers();
    }

    @Override
    public Map<String, IconSpec> declaredIcons() {
        PoiSourceBackend current = backend;
        return current == null ? Map.of() : current.declaredIcons();
    }

    @Override
    public boolean toolbarButtonRequested() {
        PoiSourceBackend current = backend;
        return current != null && current.toolbarButtonRequested();
    }

    @Override
    public void requestFullRescan() {
        PoiSourceBackend current = backend;
        if (current != null) {
            current.requestFullRescan();
        }
    }

    @Override
    public @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        PoiSourceBackend current = backend;
        return current == null ? null : current.beginCapture(includeMapData, fullDue);
    }

    @Override
    public SourceRenderResult processCapture(CapturedData captured) {
        PoiSourceBackend current = backend;
        return current == null ? new SourceRenderResult(Map.of(), 0, 0) : current.processCapture(captured);
    }

    @Override
    public List<String> debugCompletions() {
        PoiSourceBackend current = backend;
        return current == null ? List.of() : current.debugCompletions();
    }

    @Override
    public Optional<DebugInfo> inspectDebug(String query) {
        PoiSourceBackend current = backend;
        return current == null ? Optional.empty() : current.inspectDebug(query);
    }

    @Override
    public String exportJson() {
        PoiSourceBackend current = backend;
        if (current == null || !current.isActive()) {
            throw new IllegalStateException("POI module is not active");
        }
        return current.exportJson();
    }

    @Override
    public ImportReport importJson(String json, boolean replaceExisting) {
        PoiSourceBackend current = backend;
        if (current == null || !current.isActive()) {
            throw new IllegalStateException("POI module is not active");
        }
        return current.importJson(json, replaceExisting);
    }
}
