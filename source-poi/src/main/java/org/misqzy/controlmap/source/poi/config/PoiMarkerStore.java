package org.misqzy.controlmap.source.poi.config;

import java.io.IOException;
import java.util.Collection;
import java.util.List;

import org.bukkit.configuration.InvalidConfigurationException;
import org.misqzy.controlmap.source.poi.model.PoiMarker;

/**
 * Persistence backend contract for custom POI markers.
 */
public interface PoiMarkerStore {
    List<PoiMarker> load() throws IOException, InvalidConfigurationException;

    void save(Collection<PoiMarker> markers) throws IOException;

    default void close() {
    }

    default String displayTarget() {
        return "pois.yaml";
    }
}
