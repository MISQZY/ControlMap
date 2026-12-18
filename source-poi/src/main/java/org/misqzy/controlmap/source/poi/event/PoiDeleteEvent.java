package org.misqzy.controlmap.source.poi.event;

import org.bukkit.command.CommandSender;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.misqzy.controlmap.source.poi.model.PoiMarker;

/**
 * Fired after a ControlMap POI marker has been deleted.
 */
public final class PoiDeleteEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();

    private final CommandSender actor;
    private final PoiMarker marker;

    public PoiDeleteEvent(CommandSender actor, PoiMarker marker) {
        this.actor = actor;
        this.marker = marker;
    }

    public CommandSender actor() { return actor; }
    public PoiMarker marker() { return marker; }

    @Override
    public HandlerList getHandlers() { return HANDLERS; }

    public static HandlerList getHandlerList() { return HANDLERS; }
}
