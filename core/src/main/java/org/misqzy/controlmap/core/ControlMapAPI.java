package org.misqzy.controlmap.core;

import java.util.Objects;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.module.ControlMapRegistry;

/**
 * Public entry point for external plugins to register custom
 * {@link org.misqzy.controlmap.core.module.TerritorySourceModule} and
 * {@link org.misqzy.controlmap.core.module.MapPlatformModule} extensions.
 */
public final class ControlMapAPI {
    private static final Object LOCK = new Object();
    private static volatile @Nullable ControlMapRegistry registry;
    private static @Nullable Object ownerToken;
    private static volatile @Nullable Runnable refreshHook;
    private static volatile @Nullable Runnable rescanHook;

    private ControlMapAPI() {}

    public static void bind(ControlMapRegistry instance, Object owner) {
        bind(instance, owner, null, null);
    }

    public static void bind(ControlMapRegistry instance, Object owner,
                            @Nullable Runnable onRefresh, @Nullable Runnable onRescan) {
        Objects.requireNonNull(instance, "instance");
        Objects.requireNonNull(owner, "owner");
        synchronized (LOCK) {
            if (ownerToken != null && ownerToken != owner) {
                throw new IllegalStateException("ControlMapAPI is already bound by another owner");
            }
            registry = instance;
            ownerToken = owner;
            refreshHook = onRefresh;
            rescanHook = onRescan;
        }
    }

    public static void unbind(Object owner) {
        Objects.requireNonNull(owner, "owner");
        synchronized (LOCK) {
            if (ownerToken == owner) {
                registry = null;
                ownerToken = null;
                refreshHook = null;
                rescanHook = null;
            }
        }
    }

    public static Optional<ControlMapRegistry> registry() {
        return Optional.ofNullable(registry);
    }

    public static boolean requestRefresh() {
        Runnable hook = refreshHook;
        if (hook == null) {
            return false;
        }
        hook.run();
        return true;
    }

    public static boolean requestFullRescan() {
        Runnable hook = rescanHook;
        if (hook == null) {
            return false;
        }
        hook.run();
        return true;
    }
}
