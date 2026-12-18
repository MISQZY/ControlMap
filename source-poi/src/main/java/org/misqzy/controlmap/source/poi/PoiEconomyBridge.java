package org.misqzy.controlmap.source.poi;

import java.lang.reflect.Method;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.jspecify.annotations.Nullable;

/**
 * Optional reflective bridge to Vault {@code net.milkbowl.vault.economy.Economy}
 * with lazy re-resolution so economy providers registered after ControlMap enables are discovered automatically.
 */
final class PoiEconomyBridge {
    private volatile @Nullable Object economy;
    private volatile @Nullable Method hasMethod;
    private volatile @Nullable Method withdrawMethod;
    private volatile @Nullable Method depositMethod;
    private volatile @Nullable Method formatMethod;
    private volatile @Nullable Method responseSuccessMethod;
    private final Logger logger;

    private PoiEconomyBridge(Logger logger) {
        this.logger = logger;
    }

    static PoiEconomyBridge disabled(Logger logger) {
        return new PoiEconomyBridge(logger);
    }

    static PoiEconomyBridge open(Logger logger) {
        PoiEconomyBridge bridge = new PoiEconomyBridge(logger);
        bridge.tryBind();
        return bridge;
    }

    private void tryBind() {
        if (economy != null) {
            return;
        }
        try {
            if (Bukkit.getServer() == null || !Bukkit.getPluginManager().isPluginEnabled("Vault")) {
                return;
            }
            Class<?> economyClass = Class.forName("net.milkbowl.vault.economy.Economy");
            RegisteredServiceProvider<?> rsp = Bukkit.getServicesManager().getRegistration(economyClass);
            if (rsp == null || rsp.getProvider() == null) {
                return;
            }
            Object provider = rsp.getProvider();
            Method has = economyClass.getMethod("has", OfflinePlayer.class, double.class);
            Method withdraw = economyClass.getMethod("withdrawPlayer", OfflinePlayer.class, double.class);
            Method deposit = economyClass.getMethod("depositPlayer", OfflinePlayer.class, double.class);
            Method format = economyClass.getMethod("format", double.class);
            Class<?> responseClass = withdraw.getReturnType();
            Method success = responseClass.getMethod("transactionSuccess");
            this.hasMethod = has;
            this.withdrawMethod = withdraw;
            this.depositMethod = deposit;
            this.formatMethod = format;
            this.responseSuccessMethod = success;
            this.economy = provider;
        } catch (ClassNotFoundException | NoSuchMethodException | LinkageError ignored) {
        } catch (RuntimeException exception) {
            logger.log(Level.WARNING, "Could not bind Vault economy bridge for POI module", exception);
        }
    }

    boolean isAvailable() {
        if (economy == null) {
            tryBind();
        }
        return economy != null;
    }

    String format(double amount) {
        if (isAvailable() && formatMethod != null) {
            try {
                Object result = formatMethod.invoke(economy, amount);
                if (result instanceof String formatted && !formatted.isBlank()) {
                    return formatted;
                }
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return String.format(Locale.ROOT, "%.2f", amount);
    }

    boolean has(OfflinePlayer player, double amount) {
        if (amount <= 0.0 || !isAvailable() || hasMethod == null) {
            return true;
        }
        try {
            return Boolean.TRUE.equals(hasMethod.invoke(economy, player, amount));
        } catch (ReflectiveOperationException exception) {
            logger.log(Level.WARNING, "Vault economy balance check failed", exception);
            return false;
        }
    }

    boolean withdraw(OfflinePlayer player, double amount) {
        if (amount <= 0.0 || !isAvailable() || withdrawMethod == null || responseSuccessMethod == null) {
            return true;
        }
        try {
            Object response = withdrawMethod.invoke(economy, player, amount);
            return response != null && Boolean.TRUE.equals(responseSuccessMethod.invoke(response));
        } catch (ReflectiveOperationException exception) {
            logger.log(Level.WARNING, "Vault economy withdrawal failed", exception);
            return false;
        }
    }

    void deposit(OfflinePlayer player, double amount) {
        if (amount <= 0.0 || !isAvailable() || depositMethod == null) {
            return;
        }
        try {
            Object response = depositMethod.invoke(economy, player, amount);
            if (response != null && responseSuccessMethod != null
                    && !Boolean.TRUE.equals(responseSuccessMethod.invoke(response))) {
                logger.log(Level.WARNING, "Vault economy refund returned unsuccessful response for " + player.getName());
            }
        } catch (ReflectiveOperationException exception) {
            logger.log(Level.WARNING, "Vault economy refund failed", exception);
        }
    }
}
