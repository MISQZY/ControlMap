package org.misqzy.controlmap.source.worldguard;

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
 * SPI facade for the WorldGuard source module. Loads WorldGuard classes lazily only when WorldGuard is enabled.
 */
public final class WorldGuardSourceModule implements TerritorySourceModule {
    public static final String ID = "worldguard";

    private volatile @Nullable WorldGuardSourceBackend backend;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "WorldGuard";
    }

    @Override
    public boolean isAvailable(ModuleEnvironment env) {
        return env.isPluginEnabled("WorldGuard");
    }

    @Override
    public void onLoad(ModuleEnvironment env) {
        if (env.isPluginPresent("WorldGuard")) {
            WorldGuardFlags.register(env.logger());
        }
    }

    @Override
    public void enable(SourceContext context) throws Exception {
        var instance = new WorldGuardSourceBackend();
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
        WorldGuardSourceBackend current = backend;
        backend = null;
        if (current != null) {
            current.disable();
        }
    }

    @Override
    public boolean isActive() {
        WorldGuardSourceBackend current = backend;
        return current != null && current.isActive();
    }

    @Override
    public boolean hasRenderableLayers() {
        WorldGuardSourceBackend current = backend;
        return current != null && current.hasRenderableLayers();
    }

    @Override
    public List<LayerDescriptor> declaredLayers() {
        WorldGuardSourceBackend current = backend;
        return current == null ? List.of() : current.declaredLayers();
    }

    @Override
    public Map<String, IconSpec> declaredIcons() {
        WorldGuardSourceBackend current = backend;
        return current == null ? Map.of() : current.declaredIcons();
    }

    @Override
    public boolean toolbarButtonRequested() {
        WorldGuardSourceBackend current = backend;
        return current != null && current.toolbarButtonRequested();
    }

    @Override
    public void requestFullRescan() {
        WorldGuardSourceBackend current = backend;
        if (current != null) {
            current.requestFullRescan();
        }
    }

    @Override
    public @Nullable CaptureSession beginCapture(boolean includeMapData, boolean fullDue) {
        WorldGuardSourceBackend current = backend;
        return current == null ? null : current.beginCapture(includeMapData, fullDue);
    }

    @Override
    public SourceRenderResult processCapture(CapturedData captured) {
        WorldGuardSourceBackend current = backend;
        return current == null ? new SourceRenderResult(Map.of(), 0, 0) : current.processCapture(captured);
    }

    @Override
    public List<String> debugCompletions() {
        WorldGuardSourceBackend current = backend;
        return current == null ? List.of() : current.debugCompletions();
    }

    @Override
    public Optional<DebugInfo> inspectDebug(String query) {
        WorldGuardSourceBackend current = backend;
        return current == null ? Optional.empty() : current.inspectDebug(query);
    }
}
