package org.misqzy.controlmap.core.module;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.jspecify.annotations.Nullable;

/**
 * Thread-safe registry for {@link TerritorySourceModule} and {@link MapPlatformModule} providers.
 * Supports automatic {@link ServiceLoader} discovery and programmatic registration by external plugins.
 */
public final class ControlMapRegistry {
    private final Map<String, Supplier<TerritorySourceModule>> sources = new LinkedHashMap<>();
    private final Map<String, Supplier<MapPlatformModule>> maps = new LinkedHashMap<>();
    private volatile @Nullable Runnable changeListener;

    public void setChangeListener(@Nullable Runnable changeListener) {
        this.changeListener = changeListener;
    }

    public synchronized void discoverServices(ClassLoader classLoader) {
        discoverServices(classLoader, null);
    }

    public synchronized void discoverServices(ClassLoader classLoader, @Nullable Logger logger) {
        discover(TerritorySourceModule.class, classLoader, logger, (id, factory) -> sources.put(normalizeId(id), factory));
        discover(MapPlatformModule.class, classLoader, logger, (id, factory) -> maps.put(normalizeId(id), factory));
    }

    private static <T extends ControlMapModule> void discover(Class<T> serviceType, ClassLoader classLoader,
                                                              @Nullable Logger logger, Registration<T> registrar) {
        ServiceLoader<T> loader = ServiceLoader.load(serviceType, classLoader);
        var iterator = loader.stream().iterator();
        while (true) {
            try {
                if (!iterator.hasNext()) {
                    break;
                }
                ServiceLoader.Provider<T> provider = iterator.next();
                T instance = provider.get();
                registrar.register(instance.id(), provider::get);
            } catch (ServiceConfigurationError | LinkageError error) {
                if (logger != null) {
                    logger.log(Level.FINE, "Skipped optional ControlMap service provider for " + serviceType.getSimpleName(), error);
                }
            } catch (RuntimeException error) {
                if (logger != null) {
                    logger.log(Level.WARNING, "Failed to load ControlMap service provider for " + serviceType.getSimpleName(), error);
                }
            }
        }
    }

    public void registerSource(String id, Supplier<TerritorySourceModule> factory) {
        Objects.requireNonNull(factory, "factory");
        synchronized (this) {
            sources.put(normalizeId(id), factory);
        }
        notifyChanged();
    }

    public void registerMapPlatform(String id, Supplier<MapPlatformModule> factory) {
        Objects.requireNonNull(factory, "factory");
        synchronized (this) {
            maps.put(normalizeId(id), factory);
        }
        notifyChanged();
    }

    public boolean unregisterSource(String id) {
        boolean removed;
        synchronized (this) {
            removed = sources.remove(normalizeId(id)) != null;
        }
        if (removed) {
            notifyChanged();
        }
        return removed;
    }

    public boolean unregisterMapPlatform(String id) {
        boolean removed;
        synchronized (this) {
            removed = maps.remove(normalizeId(id)) != null;
        }
        if (removed) {
            notifyChanged();
        }
        return removed;
    }

    public Collection<TerritorySourceModule> createSources() {
        Collection<Supplier<TerritorySourceModule>> factories;
        synchronized (this) {
            factories = java.util.List.copyOf(sources.values());
        }
        return factories.stream().map(Supplier::get).toList();
    }

    public Collection<MapPlatformModule> createMapPlatforms() {
        Collection<Supplier<MapPlatformModule>> factories;
        synchronized (this) {
            factories = java.util.List.copyOf(maps.values());
        }
        return factories.stream().map(Supplier::get).toList();
    }

    public synchronized Map<String, Supplier<TerritorySourceModule>> sourceFactories() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(sources));
    }

    public synchronized Map<String, Supplier<MapPlatformModule>> mapPlatformFactories() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(maps));
    }

    private void notifyChanged() {
        Runnable listener = changeListener;
        if (listener != null) {
            listener.run();
        }
    }

    private static String normalizeId(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Module id must not be blank");
        }
        return id.strip().toLowerCase(Locale.ROOT);
    }

    @FunctionalInterface
    private interface Registration<T extends ControlMapModule> {
        void register(String id, Supplier<T> factory);
    }
}
