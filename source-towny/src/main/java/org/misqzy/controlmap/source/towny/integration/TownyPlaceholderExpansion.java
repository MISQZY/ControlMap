package org.misqzy.controlmap.source.towny.integration;

import java.util.Locale;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;

@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class TownyPlaceholderExpansion extends PlaceholderExpansion {
    private final JavaPlugin plugin;
    private final TownPlaceholderData data;

    public static @Nullable Runnable start(JavaPlugin plugin, TownPlaceholderData data) {
        var expansion = new TownyPlaceholderExpansion(plugin, data);
        if (!expansion.register()) {
            plugin.getLogger().warning("Could not register the controlmap PlaceholderAPI expansion");
            return null;
        }
        return expansion::unregister;
    }

    @Override
    public String getIdentifier() {
        return "controlmap";
    }

    @Override
    public String getAuthor() {
        return plugin.getName();
    }

    @Override
    @SuppressWarnings("deprecation") // Cross-server Bukkit API (Paper's getPluginMeta is Paper-only).
    public String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onRequest(@Nullable OfflinePlayer player, String parameter) {
        if (player == null) {
            return null;
        }
        var town = data.get(player.getUniqueId());
        return switch (parameter.toLowerCase(Locale.ROOT)) {
            case "town" -> town.town();
            case "nation" -> town.nation();
            case "mayor" -> town.mayor();
            case "king" -> town.king();
            case "resident_count" -> Integer.toString(town.residentCount());
            case "claimed_plots" -> Integer.toString(town.claimedPlots());
            case "enemies_count" -> Integer.toString(town.enemiesCount());
            case "at_war" -> Boolean.toString(town.atWar());
            case "town_level" -> Integer.toString(town.townLevel());
            case "town_type" -> town.townType();
            default -> null;
        };
    }
}
