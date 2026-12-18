package org.misqzy.controlmap.source.poi.event;

import java.util.UUID;

import org.bukkit.command.CommandSender;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.source.poi.model.PoiType;

/**
 * Fired before a player creates a ControlMap POI marker. Cancel to block creation.
 */
public final class PoiPreCreateEvent extends Event implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();

    private final CommandSender actor;
    private final PoiType type;
    private final UUID worldUuid;
    private final String worldName;
    private final double x;
    private final double y;
    private final double z;
    private final @Nullable String customName;
    private final @Nullable String description;
    private final @Nullable String iconId;
    private boolean cancelled;
    private @Nullable String cancelReason;

    public PoiPreCreateEvent(
            CommandSender actor,
            PoiType type,
            UUID worldUuid,
            String worldName,
            double x,
            double y,
            double z,
            @Nullable String customName,
            @Nullable String description,
            @Nullable String iconId
    ) {
        this.actor = actor;
        this.type = type;
        this.worldUuid = worldUuid;
        this.worldName = worldName;
        this.x = x;
        this.y = y;
        this.z = z;
        this.customName = customName;
        this.description = description;
        this.iconId = iconId;
    }

    public CommandSender actor() { return actor; }
    public PoiType type() { return type; }
    public UUID worldUuid() { return worldUuid; }
    public String worldName() { return worldName; }
    public double x() { return x; }
    public double y() { return y; }
    public double z() { return z; }
    public @Nullable String customName() { return customName; }
    public @Nullable String description() { return description; }
    public @Nullable String iconId() { return iconId; }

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
