package org.misqzy.controlmap.source.towny.capture;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.palmergames.bukkit.towny.TownyEconomyHandler;
import com.palmergames.bukkit.towny.TownySettings;
import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;
import com.palmergames.bukkit.towny.object.TownyObject;
import lombok.experimental.UtilityClass;
import org.bukkit.Location;
import org.jspecify.annotations.Nullable;
import org.misqzy.controlmap.core.model.WorldRef;
import org.misqzy.controlmap.source.towny.model.TownLevelMatcher;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Nation;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Owner;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.Spawn;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.SpawnType;
import org.misqzy.controlmap.source.towny.model.TownySnapshot.TownDetails;

@UtilityClass
public final class TownSnapshotFactory {
    private static final Pattern MAP_COLOR = Pattern.compile("#?[0-9a-fA-F]{6}");
    private static final DateTimeFormatter REGISTERED_FORMAT =
            DateTimeFormatter.ofPattern("MMM d yyyy", Locale.ENGLISH).withZone(ZoneId.systemDefault());

    public static int townLevelNumber(Town live) {
        try {
            return live.getLevelNumber();
        } catch (RuntimeException exception) {
            return 0;
        }
    }

    public static String townType(Town live) {
        try {
            var level = live.getTownLevel();
            if (level == null) {
                return "";
            }
            return TownLevelMatcher.extractTownType(level.namePostfix(), level.namePrefix());
        } catch (RuntimeException exception) {
            return "";
        }
    }

    static TownDetails createDetails(Town live) {
        String bank = "";
        String tax = "";
        if (TownySettings.isUsingEconomy() && TownyEconomyHandler.isActive()) {
            tax = live.isTaxPercentage()
                    ? live.getTaxes() + "%"
                    : TownyEconomyHandler.getFormattedBalance(live.getTaxes());
            var account = live.getAccount();
            if (account != null) {
                bank = TownyEconomyHandler.getFormattedBalance(account.getCachedBalance());
            }
        }
        String founded = live.getRegistered() != 0
                ? REGISTERED_FORMAT.format(Instant.ofEpochMilli(live.getRegistered()))
                : "";
        String board = live.getBoard() == null ? "" : live.getBoard();
        List<String> assistants = live.getRank("assistant").stream()
                .map(TownyObject::getName)
                .sorted()
                .toList();
        List<String> trusted = live.getTrustedResidents().stream()
                .map(TownyObject::getName)
                .sorted()
                .toList();
        return new TownDetails(bank, tax, founded, board, assistants, trusted, live.isCapital(),
                live.isPVP(), live.hasMobs(), live.isExplosion(), live.isFire(), live.isPublic(), live.hasUpkeep());
    }

    static Nation createNation(com.palmergames.bukkit.towny.object.Nation liveNation, Set<String> ignoredWorlds) {
        String king = liveNation.hasKing() ? liveNation.getKing().getName() : "";
        List<String> enemies = liveNation.getEnemies().stream()
                .map(com.palmergames.bukkit.towny.object.Nation::getName)
                .toList();
        return new Nation(liveNation.getUUID(), liveNation.getName(), king,
                mapColor(liveNation.getMapColorHexCode()),
                createSpawn(liveNation.getSpawnOrNull(), SpawnType.NATION, ignoredWorlds),
                liveNation.isNeutral(), enemies);
    }

    static @Nullable Integer mapColor(@Nullable String value) {
        return value != null && MAP_COLOR.matcher(value).matches()
                ? Integer.parseInt(value.startsWith("#") ? value.substring(1) : value, 16) : null;
    }

    static void addSpawn(List<Spawn> spawns, @Nullable Location location, SpawnType type, Set<String> ignoredWorlds) {
        Spawn spawn = createSpawn(location, type, ignoredWorlds);
        if (spawn != null) {
            spawns.add(spawn);
        }
    }

    static @Nullable Spawn createSpawn(@Nullable Location location, SpawnType type, Set<String> ignoredWorlds) {
        if (location != null && location.isWorldLoaded()) {
            var world = location.getWorld();
            if (world != null && !ignoredWorlds.contains(world.getName().toLowerCase(Locale.ROOT))) {
                return new Spawn(new WorldRef(world.getUID(), world.getName()),
                        location.getX(), location.getY(), location.getZ(), type);
            }
        }
        return null;
    }

    static Owner createOwner(Resident resident) {
        String name = resident.getName();
        UUID id = resident.getUUID();
        if (id == null) {
            byte[] key = ("towny:" + name.toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8);
            id = UUID.nameUUIDFromBytes(key);
        }
        return new Owner(id, name);
    }
}
