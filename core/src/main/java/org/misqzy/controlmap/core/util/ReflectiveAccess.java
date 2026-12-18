package org.misqzy.controlmap.core.util;

import org.jspecify.annotations.Nullable;

/**
 * Shared safe reflection helpers for optional third-party plugin bridges.
 */
public final class ReflectiveAccess {
    private ReflectiveAccess() {}

    public static @Nullable Object invokeNoArg(@Nullable Object target, String method) {
        if (target == null) {
            return null;
        }
        try {
            return target.getClass().getMethod(method).invoke(target);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    public static @Nullable Object invokeWithArg(@Nullable Object target, String method, Class<?> argType, Object arg) {
        if (target == null) {
            return null;
        }
        try {
            return target.getClass().getMethod(method, argType).invoke(target, arg);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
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
