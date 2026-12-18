package org.misqzy.controlmap.source.towny.capture;

import java.util.function.Supplier;

import com.palmergames.bukkit.towny.event.DeleteTownEvent;
import com.palmergames.bukkit.towny.event.NewTownEvent;
import com.palmergames.bukkit.towny.event.PlotChangeTypeEvent;
import com.palmergames.bukkit.towny.event.PlotClearEvent;
import com.palmergames.bukkit.towny.event.RenameResidentEvent;
import com.palmergames.bukkit.towny.event.RenameTownEvent;
import com.palmergames.bukkit.towny.event.TownAddResidentEvent;
import com.palmergames.bukkit.towny.event.TownAddResidentRankEvent;
import com.palmergames.bukkit.towny.event.TownClaimEvent;
import com.palmergames.bukkit.towny.event.TownRemoveResidentEvent;
import com.palmergames.bukkit.towny.event.TownRemoveResidentRankEvent;
import com.palmergames.bukkit.towny.event.plot.PlotNotForSaleEvent;
import com.palmergames.bukkit.towny.event.plot.PlotSetForSaleEvent;
import com.palmergames.bukkit.towny.event.plot.changeowner.PlotChangeOwnerEvent;
import com.palmergames.bukkit.towny.event.town.TownCedePlotEvent;
import com.palmergames.bukkit.towny.event.town.TownLevelDecreaseEvent;
import com.palmergames.bukkit.towny.event.town.TownLevelIncreaseEvent;
import com.palmergames.bukkit.towny.event.town.TownMayorChangedEvent;
import com.palmergames.bukkit.towny.event.town.TownMergeEvent;
import com.palmergames.bukkit.towny.event.town.TownReclaimedEvent;
import com.palmergames.bukkit.towny.event.town.TownRuinedEvent;
import com.palmergames.bukkit.towny.event.town.TownSetOutpostSpawnEvent;
import com.palmergames.bukkit.towny.event.town.TownSetSpawnEvent;
import com.palmergames.bukkit.towny.event.town.TownTrustAddEvent;
import com.palmergames.bukkit.towny.event.town.TownTrustRemoveEvent;
import com.palmergames.bukkit.towny.event.town.TownUnclaimEvent;
import com.palmergames.bukkit.towny.event.town.toggle.TownToggleExplosionEvent;
import com.palmergames.bukkit.towny.event.town.toggle.TownToggleFireEvent;
import com.palmergames.bukkit.towny.event.town.toggle.TownToggleMobsEvent;
import com.palmergames.bukkit.towny.event.town.toggle.TownToggleNeutralEvent;
import com.palmergames.bukkit.towny.event.town.toggle.TownTogglePVPEvent;
import com.palmergames.bukkit.towny.event.town.toggle.TownTogglePublicEvent;
import com.palmergames.bukkit.towny.event.town.toggle.TownToggleTaxPercentEvent;
import com.palmergames.bukkit.towny.object.Town;
import lombok.RequiredArgsConstructor;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.jspecify.annotations.Nullable;

@RequiredArgsConstructor
final class TownChangeListener implements Listener {
    private final TownyChanges changes;

    private void town(Event event, Supplier<@Nullable Town> supplier) {
        changes.record(event, () -> {
            Town town = supplier.get();
            return town == null ? null : town.getUUID();
        }, false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onClaim(TownClaimEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onUnclaim(TownUnclaimEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOwner(PlotChangeOwnerEvent event) {
        town(event, () -> event.getTownBlock() == null ? null : event.getTownBlock().getTownOrNull());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onType(PlotChangeTypeEvent event) {
        town(event, () -> event.getTownBlock() == null ? null : event.getTownBlock().getTownOrNull());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlotCleared(PlotClearEvent event) {
        town(event, () -> event.getTownBlock() == null ? null : event.getTownBlock().getTownOrNull());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlotSetForSale(PlotSetForSaleEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlotNotForSale(PlotNotForSaleEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onMayorChanged(TownMayorChangedEvent event) {
        town(event, event::getTown);
        if (event.isKingChange()) {
            changes.record(event, () -> {
                var town = event.getTown();
                var nation = town == null ? null : town.getNationOrNull();
                return nation == null ? null : nation.getUUID();
            }, true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTownLevelIncreased(TownLevelIncreaseEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTownLevelDecreased(TownLevelDecreaseEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTownRuined(TownRuinedEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTownReclaimed(TownReclaimedEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownTogglePvp(TownTogglePVPEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownToggleMobs(TownToggleMobsEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownToggleExplosion(TownToggleExplosionEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownToggleFire(TownToggleFireEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownTogglePublic(TownTogglePublicEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownToggleTaxPercent(TownToggleTaxPercentEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownTrustAdd(TownTrustAddEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownTrustRemove(TownTrustRemoveEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownRankAdd(TownAddResidentRankEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownRankRemove(TownRemoveResidentRankEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownToggleNeutral(TownToggleNeutralEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCede(TownCedePlotEvent event) {
        town(event, event::getTownGivingPlot);
        town(event, event::getTownReceivingPlot);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownCreated(NewTownEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownDeleted(DeleteTownEvent event) { changes.record(event, event::getTownUUID, false); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownMerged(TownMergeEvent event) {
        changes.record(event, event::getSuccumbingTownUUID, false);
        town(event, event::getRemainingTown);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownRenamed(RenameTownEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onResidentRenamed(RenameResidentEvent event) {
        town(event, () -> event.getResident() == null ? null : event.getResident().getTownOrNull());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onResidentJoined(TownAddResidentEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onResidentLeft(TownRemoveResidentEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTownSpawn(TownSetSpawnEvent event) { town(event, event::getTown); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOutpostSpawn(TownSetOutpostSpawnEvent event) { town(event, event::getTown); }
}
