package org.misqzy.controlmap.map.bluemap;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

import de.bluecolored.bluemap.api.BlueMapAPI;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.FrameMetadata;
import org.misqzy.controlmap.core.model.RenderFrame;
import org.misqzy.controlmap.core.module.MapPlatformContext;

final class BlueMapBackend {
    private final AtomicLong generation = new AtomicLong();
    private final BlueMapPublisher publisher = new BlueMapPublisher();
    private volatile BlueMapFrameAdapter adapter = new BlueMapFrameAdapter();
    private @Nullable BlueMapWebControls webControls;
    private volatile @Nullable MapPlatformContext context;

    void onLoad(MapPlatformContext context) {
        this.context = context;
        if (webControls == null) {
            webControls = new BlueMapWebControls(context.environment(), () -> {
                generation.incrementAndGet();
                context.requestRepublish().run();
            });
            webControls.start();
        }
    }

    void enable(MapPlatformContext context, FrameMetadata metadata) {
        this.context = context;
        this.adapter = new BlueMapFrameAdapter();
        publisher.open();
        publisher.setEmptyLayerSets(adapter.emptyLayerSets(metadata));
        if (webControls == null) {
            webControls = new BlueMapWebControls(context.environment(), () -> {
                generation.incrementAndGet();
                context.requestRepublish().run();
            });
            webControls.setMetadata(metadata);
            webControls.start();
        } else {
            updateMetadata(metadata);
        }
    }

    void updateMetadata(FrameMetadata metadata) {
        publisher.setEmptyLayerSets(adapter.emptyLayerSets(metadata));
        BlueMapWebControls controls = webControls;
        MapPlatformContext currentContext = context;
        if (controls != null) {
            controls.setMetadata(metadata);
            Runnable task = () -> {
                try {
                    controls.update(metadata);
                } catch (IOException exception) {
                    if (currentContext != null) {
                        currentContext.environment().logger().log(Level.WARNING, "Could not update BlueMap web controls", exception);
                    }
                }
            };
            if (currentContext != null) {
                currentContext.environment().runAsync(task);
            } else {
                task.run();
            }
        }
    }

    boolean isReady() {
        return BlueMapAPI.getInstance().isPresent();
    }

    long readinessGeneration() {
        return generation.get();
    }

    void publish(RenderFrame frame) {
        var adapted = adapter.adapt(frame);
        publisher.publish(adapted);
    }

    void disable() {
        publisher.close();
        if (webControls != null) {
            webControls.stop();
            webControls = null;
        }
    }
}
