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
    private volatile @Nullable BlueMapWebControls webControls;
    private volatile @Nullable MapPlatformContext context;
    private volatile boolean closed;

    void onLoad(MapPlatformContext context) {
        this.context = context;
        this.closed = false;
        if (webControls == null) {
            var controls = new BlueMapWebControls(context.environment(), () -> {
                if (!closed) {
                    generation.incrementAndGet();
                    context.requestRepublish().run();
                }
            });
            webControls = controls;
            controls.start();
        }
    }

    void enable(MapPlatformContext context, FrameMetadata metadata) {
        this.context = context;
        this.closed = false;
        this.adapter = new BlueMapFrameAdapter();
        publisher.open();
        publisher.setEmptyLayerSets(adapter.emptyLayerSets(metadata));
        var existing = webControls;
        if (existing == null) {
            var controls = new BlueMapWebControls(context.environment(), () -> {
                if (!closed) {
                    generation.incrementAndGet();
                    context.requestRepublish().run();
                }
            });
            webControls = controls;
            controls.setMetadata(metadata);
            controls.start();
        } else {
            updateMetadata(metadata);
        }
    }

    void updateMetadata(FrameMetadata metadata) {
        if (closed) {
            return;
        }
        publisher.setEmptyLayerSets(adapter.emptyLayerSets(metadata));
        BlueMapWebControls controls = webControls;
        MapPlatformContext currentContext = context;
        if (controls != null) {
            controls.setMetadata(metadata);
            Runnable task = () -> {
                if (closed) {
                    return;
                }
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
        if (closed) {
            return;
        }
        var adapted = adapter.adapt(frame);
        publisher.publish(adapted);
    }

    void disable() {
        closed = true;
        publisher.close();
        var controls = webControls;
        webControls = null;
        if (controls != null) {
            controls.stop();
        }
    }
}
