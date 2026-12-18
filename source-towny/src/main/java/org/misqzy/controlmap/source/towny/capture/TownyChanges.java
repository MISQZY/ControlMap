package org.misqzy.controlmap.source.towny.capture;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import com.palmergames.bukkit.towny.event.TownyLoadedDatabaseEvent;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

public final class TownyChanges implements Listener {
    private final TownChangeListener townListener = new TownChangeListener(this);
    private final NationChangeListener nationListener = new NationChangeListener(this);
    private final Listener dynamicListener = new Listener() {};
    private Set<UUID> towns = new HashSet<>();
    private Set<UUID> nations = new HashSet<>();
    private List<DeferredChange> deferred = new ArrayList<>();
    private boolean fullScan = true;

    private record DeferredChange(Supplier<@Nullable UUID> id, boolean nation) {}

    public record Batch(boolean full, Set<UUID> towns, Set<UUID> nations) {
        public boolean empty() {
            return !full && towns.isEmpty() && nations.isEmpty();
        }
    }

    public void register(Plugin plugin) {
        register(plugin, true);
    }

    public void register(Plugin plugin, boolean trackBankTransactions) {
        var manager = plugin.getServer().getPluginManager();
        manager.registerEvents(this, plugin);
        manager.registerEvents(townListener, plugin);
        manager.registerEvents(nationListener, plugin);
        if (trackBankTransactions) {
            registerDynamicTownEvent(plugin, "com.palmergames.bukkit.towny.event.economy.TownTransactionEvent", "getTown", false);
        }
        registerDynamicTownEvent(plugin, "com.palmergames.bukkit.towny.event.town.TownConqueredEvent", "getTown", false);
        registerDynamicTownEvent(plugin, "com.palmergames.bukkit.towny.event.town.TownUnconquerEvent", "getTown", false);
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
        HandlerList.unregisterAll(townListener);
        HandlerList.unregisterAll(nationListener);
        HandlerList.unregisterAll(dynamicListener);
    }

    @SuppressWarnings("unchecked")
    private void registerDynamicTownEvent(Plugin plugin, String eventClassName, String getterName, boolean isNation) {
        try {
            Class<? extends Event> eventClass = (Class<? extends Event>) Class.forName(eventClassName);
            var getter = eventClass.getMethod(getterName);
            plugin.getServer().getPluginManager().registerEvent(eventClass, dynamicListener, EventPriority.MONITOR,
                    (listener, event) -> {
                        if (!eventClass.isInstance(event)) {
                            return;
                        }
                        record(event, () -> {
                            try {
                                Object target = getter.invoke(event);
                                if (target instanceof com.palmergames.bukkit.towny.object.Town town) {
                                    return town.getUUID();
                                }
                                if (target instanceof com.palmergames.bukkit.towny.object.Nation nation) {
                                    return nation.getUUID();
                                }
                            } catch (ReflectiveOperationException ignored) {
                            }
                            return null;
                        }, isNation);
                    }, plugin, true);
        } catch (Throwable ignored) {
            // Optional event class not available in this Towny version.
        }
    }

    public Batch drain(boolean fullDue) {
        Batch batch;
        List<DeferredChange> pending;
        synchronized (this) {
            batch = new Batch(fullScan || fullDue, towns, nations);
            pending = deferred;
            towns = new HashSet<>();
            nations = new HashSet<>();
            deferred = new ArrayList<>();
            fullScan = false;
        }
        if (!batch.full()) {
            for (DeferredChange change : pending) {
                try {
                    add(change.id().get(), change.nation() ? batch.nations() : batch.towns());
                } catch (RuntimeException ignored) {
                }
            }
        }
        return batch;
    }

    public synchronized void requestFull() {
        fullScan = true;
    }

    public synchronized void markTown(@Nullable UUID id) {
        add(id, towns);
    }

    synchronized void record(Event event, Supplier<@Nullable UUID> id, boolean nation) {
        if (event.isAsynchronous()) {
            deferred.add(new DeferredChange(id, nation));
        } else {
            add(id.get(), nation ? nations : towns);
        }
    }

    private static void add(@Nullable UUID id, Set<UUID> entries) {
        if (id != null) {
            entries.add(id);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDatabaseLoaded(TownyLoadedDatabaseEvent event) { requestFull(); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldLoaded(WorldLoadEvent event) { requestFull(); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldUnloaded(WorldUnloadEvent event) { requestFull(); }
}
