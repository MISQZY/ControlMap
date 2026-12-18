package org.misqzy.controlmap.core.module;

/**
 * Optional capability interface implemented by {@link TerritorySourceModule}s that support
 * exporting and importing their persistent markers in JSON format (via {@code /cm export} and {@code /cm import}).
 */
public interface MarkerTransferCapable {
    /**
     * Serializes the module's current persistent markers to a JSON string.
     */
    String exportJson();

    /**
     * Imports markers from a JSON payload previously produced by {@link #exportJson()}.
     *
     * @param json            raw JSON document
     * @param replaceExisting whether markers whose ID already exists should be overwritten
     * @return summary of imported, replaced, and skipped markers
     * @throws IllegalArgumentException if the JSON payload is syntactically invalid or has an unsupported format
     */
    ImportReport importJson(String json, boolean replaceExisting) throws IllegalArgumentException;

    record ImportReport(int imported, int replaced, int skipped) {
        public int totalApplied() {
            return imported + replaced;
        }
    }
}
