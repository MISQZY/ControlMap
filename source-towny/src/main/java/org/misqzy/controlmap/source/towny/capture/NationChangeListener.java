package org.misqzy.controlmap.source.towny.capture;

import java.util.function.Supplier;

import com.palmergames.bukkit.towny.event.DeleteNationEvent;
import com.palmergames.bukkit.towny.event.NationAddEnemyEvent;
import com.palmergames.bukkit.towny.event.NationAddTownEvent;
import com.palmergames.bukkit.towny.event.NationRemoveEnemyEvent;
import com.palmergames.bukkit.towny.event.NationRemoveTownEvent;
import com.palmergames.bukkit.towny.event.NewNationEvent;
import com.palmergames.bukkit.towny.event.RenameNationEvent;
import com.palmergames.bukkit.towny.event.nation.NationKingChangeEvent;
import com.palmergames.bukkit.towny.event.nation.NationMergeEvent;
import com.palmergames.bukkit.towny.event.nation.NationSetSpawnEvent;
import com.palmergames.bukkit.towny.event.nation.NationTownLeaveEvent;
import com.palmergames.bukkit.towny.event.nation.toggle.NationToggleNeutralEvent;
import com.palmergames.bukkit.towny.object.Nation;
import com.palmergames.bukkit.towny.object.Town;
import lombok.RequiredArgsConstructor;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.jspecify.annotations.Nullable;

@RequiredArgsConstructor
final class NationChangeListener implements Listener {
    private final TownyChanges changes;

    private void nation(Event event, Supplier<@Nullable Nation> supplier) {
        changes.record(event, () -> {
            Nation nation = supplier.get();
            return nation == null ? null : nation.getUUID();
        }, true);
    }

    private void town(Event event, Supplier<@Nullable Town> supplier) {
        changes.record(event, () -> {
            Town town = supplier.get();
            return town == null ? null : town.getUUID();
        }, false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNationAddEnemy(NationAddEnemyEvent event) {
        nation(event, event::getNation);
        nation(event, event::getEnemy);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNationRemoveEnemy(NationRemoveEnemyEvent event) {
        nation(event, event::getNation);
        nation(event, event::getEnemy);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNationToggleNeutral(NationToggleNeutralEvent event) {
        nation(event, event::getNation);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNationJoined(NationAddTownEvent event) {
        town(event, event::getTown);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNationRemoved(NationRemoveTownEvent event) {
        town(event, event::getTown);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNationLeft(NationTownLeaveEvent event) {
        town(event, event::getTown);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNationRenamed(RenameNationEvent event) {
        nation(event, event::getNation);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNationCreated(NewNationEvent event) {
        nation(event, event::getNation);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNationLeaderChanged(NationKingChangeEvent event) {
        nation(event, event::getNation);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNationSpawn(NationSetSpawnEvent event) {
        nation(event, event::getNation);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNationMerged(NationMergeEvent event) {
        nation(event, event::getNation);
        nation(event, event::getRemainingnation);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNationDeleted(DeleteNationEvent event) {
        changes.record(event, event::getNationUUID, true);
    }
}
