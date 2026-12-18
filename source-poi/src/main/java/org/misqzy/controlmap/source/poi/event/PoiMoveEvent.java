package org.misqzy.controlmap.source.poi.event;

import org.bukkit.command.CommandSender;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.misqzy.controlmap.source.poi.model.PoiMarker;

/**
 * Fired after a ControlMap POI marker has been moved.
 */
public final class PoiMoveEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();

    private final CommandSender actor;
    private final PoiMarker previous;
    private final PoiMarker updated;

    public PoiMoveEvent(CommandSender actor, PoiMarker previous, PoiMarker updated) {
        this.actor = actor;
        this.previous = previous;
        this.updated = updated;
    }

    public CommandSender actor() { return actor; }
    public PoiMarker previous() { return previous; }
    public PoiMarker updated() { return updated; }

    @Override
    public HandlerList getHandlers() { return HANDLERS; }

    public static HandlerList getHandlerList() { return HANDLERS; }
}
