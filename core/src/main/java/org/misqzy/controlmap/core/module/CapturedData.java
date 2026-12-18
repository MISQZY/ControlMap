package org.misqzy.controlmap.core.module;

/**
 * Immutable capture handoff created on the main thread and consumed asynchronously by its source module.
 */
public interface CapturedData {
    boolean full();

    int scannedEntities();
}
