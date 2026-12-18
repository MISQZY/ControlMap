package org.misqzy.controlmap.core.util;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

/**
 * Shared safe reflection helpers for optional third-party plugin bridges.
 * Caches resolved methods and prefers accessible methods declared on public interfaces/superclasses.
 */
public final class ReflectiveAccess {
    private static final int MAX_CACHE_ENTRIES = 512;
    private static final ConcurrentHashMap<MethodKey, Optional<Method>> METHOD_CACHE = new ConcurrentHashMap<>();

    private record MethodKey(Class<?> owner, String name, @Nullable Class<?> argType) {}

    private ReflectiveAccess() {}

    public static @Nullable Object invokeNoArg(@Nullable Object target, String method) {
        if (target == null) {
            return null;
        }
        Method resolved = resolveMethod(target.getClass(), method, null);
        if (resolved == null) {
            return null;
        }
        try {
            return resolved.invoke(target);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    public static @Nullable Object invokeWithArg(@Nullable Object target, String method, Class<?> argType, @Nullable Object arg) {
        if (target == null) {
            return null;
        }
        Method resolved = resolveMethod(target.getClass(), method, argType);
        if (resolved == null) {
            return null;
        }
        try {
            return resolved.invoke(target, arg);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    private static @Nullable Method resolveMethod(Class<?> type, String name, @Nullable Class<?> argType) {
        MethodKey key = new MethodKey(type, name, argType);
        Optional<Method> cached = METHOD_CACHE.get(key);
        if (cached != null) {
            return cached.orElse(null);
        }
        Method found = findAccessibleMethod(type, name, argType);
        if (METHOD_CACHE.size() >= MAX_CACHE_ENTRIES) {
            METHOD_CACHE.clear();
        }
        METHOD_CACHE.putIfAbsent(key, Optional.ofNullable(found));
        return found;
    }

    private static @Nullable Method findAccessibleMethod(Class<?> type, String name, @Nullable Class<?> argType) {
        Class<?>[] params = argType == null ? new Class<?>[0] : new Class<?>[]{argType};
        // First try directly if declaring class is public.
        try {
            Method direct = type.getMethod(name, params);
            if (Modifier.isPublic(direct.getDeclaringClass().getModifiers())) {
                return direct;
            }
            // Otherwise search public interfaces and superclasses to avoid IllegalAccessException on non-public impls.
            Method publicSuper = findInPublicHierarchy(type, name, params);
            if (publicSuper != null) {
                return publicSuper;
            }
            try {
                direct.setAccessible(true);
                return direct;
            } catch (RuntimeException ignored) {
                return null;
            }
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    private static @Nullable Method findInPublicHierarchy(Class<?> type, String name, Class<?>[] params) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            if (Modifier.isPublic(current.getModifiers())) {
                try {
                    return current.getMethod(name, params);
                } catch (NoSuchMethodException ignored) {
                }
            }
            for (Class<?> iface : current.getInterfaces()) {
                Method fromIface = findInPublicInterface(iface, name, params);
                if (fromIface != null) {
                    return fromIface;
                }
            }
        }
        return null;
    }

    private static @Nullable Method findInPublicInterface(Class<?> iface, String name, Class<?>[] params) {
        if (Modifier.isPublic(iface.getModifiers())) {
            try {
                return iface.getMethod(name, params);
            } catch (NoSuchMethodException ignored) {
            }
        }
        for (Class<?> parent : iface.getInterfaces()) {
            Method found = findInPublicInterface(parent, name, params);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    public static @Nullable String stringOrNull(@Nullable Object value) {
        return value instanceof String s ? s : null;
    }

    public static String stringOrFallback(@Nullable Object value, String fallback) {
        return value instanceof String s && !s.isBlank() ? s : fallback;
    }

    public static double numberOrZero(@Nullable Object value) {
        return value instanceof Number n ? n.doubleValue() : 0.0;
    }
}
