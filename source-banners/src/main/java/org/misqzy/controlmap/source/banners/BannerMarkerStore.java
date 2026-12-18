package org.misqzy.controlmap.source.banners;

import java.io.IOException;
import java.util.Collection;
import java.util.List;

import org.bukkit.configuration.InvalidConfigurationException;

/**
 * Persistence backend contract for banner and sign map markers.
 */
public interface BannerMarkerStore {
    List<BannerMarker> load() throws IOException, InvalidConfigurationException;

    void save(Collection<BannerMarker> markers) throws IOException;

    default void close() {
    }

    default String displayTarget() {
        return "banners.yaml";
    }
}
