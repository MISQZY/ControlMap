package org.misqzy.controlmap.core.module;

/**
 * Base contract for all ControlMap modules (territory sources and map platforms).
 */
public interface ControlMapModule {
    /**
     * Stable lowercase identifier used in configuration and layer namespaces (e.g. {@code "towny"}, {@code "bluemap"}).
     */
    String id();

    /**
     * Human-readable display name for logs and status commands (e.g. {@code "Towny"}, {@code "BlueMap"}).
     */
    String displayName();
}
