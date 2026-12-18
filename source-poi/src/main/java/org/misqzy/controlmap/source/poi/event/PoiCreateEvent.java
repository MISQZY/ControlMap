package org.misqzy.controlmap.source.poi.event;

import org.bukkit.command.CommandSender;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.misqzy.controlmap.source.poi.model.PoiMarker;
import org.misqzy.controlmap.source.poi.model.PoiType;

/**
 * Fired after a ControlMap POI marker has been created.
 */
public final class PoiCreateEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();

    private final CommandSender actor;
    private final PoiMarker marker;
    private final PoiType type;

    public PoiCreateEvent(CommandSender actor, PoiMarker marker, PoiType type) {
        this.actor = actor;
        this.marker = marker;
        this.type = type;
    }

    public CommandSender actor() { return actor; }
    public PoiMarker marker() { return marker; }
    public PoiType type() { return type; }

    @Override
    public HandlerList getHandlers() { return HANDLERS; }

    public static HandlerList getHandlerList() { return HANDLERS; }
}
