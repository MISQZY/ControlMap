package org.misqzy.controlmap.source.poi.event;

import java.util.UUID;

import org.bukkit.command.CommandSender;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.source.poi.model.PoiMarker;

/**
 * Fired before a ControlMap POI marker is moved. Cancel to block the move.
 */
public final class PoiPreMoveEvent extends Event implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();

    private final CommandSender actor;
    private final PoiMarker marker;
    private final UUID targetWorldUuid;
    private final String targetWorldName;
    private final double targetX;
    private final double targetY;
    private final double targetZ;
    private boolean cancelled;
    private @Nullable String cancelReason;

    public PoiPreMoveEvent(
            CommandSender actor,
            PoiMarker marker,
            UUID targetWorldUuid,
            String targetWorldName,
            double targetX,
            double targetY,
            double targetZ
    ) {
        this.actor = actor;
        this.marker = marker;
        this.targetWorldUuid = targetWorldUuid;
        this.targetWorldName = targetWorldName;
        this.targetX = targetX;
        this.targetY = targetY;
        this.targetZ = targetZ;
    }

    public CommandSender actor() { return actor; }
    public PoiMarker marker() { return marker; }
    public UUID targetWorldUuid() { return targetWorldUuid; }
    public String targetWorldName() { return targetWorldName; }
    public double targetX() { return targetX; }
    public double targetY() { return targetY; }
    public double targetZ() { return targetZ; }

    public @Nullable String cancelReason() { return cancelReason; }
    public void setCancelReason(@Nullable String cancelReason) { this.cancelReason = cancelReason; }

    @Override
    public boolean isCancelled() { return cancelled; }

    @Override
    public void setCancelled(boolean cancel) { this.cancelled = cancel; }

    @Override
    public HandlerList getHandlers() { return HANDLERS; }

    public static HandlerList getHandlerList() { return HANDLERS; }
}
