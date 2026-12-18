package org.misqzy.controlmap.plugin;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.Consumer;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;

interface PluginScheduler {
    ScheduledTask runGlobal(Runnable task);

    ScheduledTask runGlobalTimer(Runnable task, long delayTicks, long periodTicks);

    ScheduledTask runAsync(Runnable task);

    default ScheduledTask runAtLocation(World world, int chunkX, int chunkZ, Runnable task) {
        return runGlobal(task);
    }

    @FunctionalInterface
    interface ScheduledTask {
        void cancel();
    }

    static PluginScheduler create(JavaPlugin plugin) {
        try {
            Method globalGetter = Bukkit.class.getMethod("getGlobalRegionScheduler");
            Method asyncGetter = Bukkit.class.getMethod("getAsyncScheduler");
            Object global = globalGetter.invoke(null);
            Object async = asyncGetter.invoke(null);
            Object region = null;
            Class<?> regionType = null;
            try {
                Method regionGetter = Bukkit.class.getMethod("getRegionScheduler");
                region = regionGetter.invoke(null);
                regionType = regionGetter.getReturnType();
            } catch (ReflectiveOperationException ignored) {
            }
            return new FoliaScheduler(plugin, global, globalGetter.getReturnType(),
                    async, asyncGetter.getReturnType(), region, regionType);
        } catch (ReflectiveOperationException exception) {
            return new BukkitFallbackScheduler(plugin);
        }
    }

    final class BukkitFallbackScheduler implements PluginScheduler {
        private final JavaPlugin plugin;

        private BukkitFallbackScheduler(JavaPlugin plugin) {
            this.plugin = plugin;
        }

        @Override
        public ScheduledTask runGlobal(Runnable task) {
            return plugin.getServer().getScheduler().runTask(plugin, task)::cancel;
        }

        @Override
        public ScheduledTask runGlobalTimer(Runnable task, long delayTicks, long periodTicks) {
            return plugin.getServer().getScheduler().runTaskTimer(plugin, task, delayTicks, periodTicks)::cancel;
        }

        @Override
        public ScheduledTask runAsync(Runnable task) {
            return plugin.getServer().getScheduler().runTaskAsynchronously(plugin, task)::cancel;
        }
    }

    final class FoliaScheduler implements PluginScheduler {
        private final Plugin plugin;
        private final Object global;
        private final Object async;
        private final @Nullable Object region;
        private final Method runGlobal;
        private final Method runGlobalTimer;
        private final Method runAsync;
        private final @Nullable Method runRegion;
        private final Method cancelGlobal;
        private final Method cancelGlobalTimer;
        private final Method cancelAsync;
        private final @Nullable Method cancelRegion;

        FoliaScheduler(Plugin plugin, Object global, Class<?> globalType, Object async, Class<?> asyncType)
                throws NoSuchMethodException {
            this(plugin, global, globalType, async, asyncType, null, null);
        }

        FoliaScheduler(Plugin plugin, Object global, Class<?> globalType, Object async, Class<?> asyncType,
                       @Nullable Object region, @Nullable Class<?> regionType)
                throws NoSuchMethodException {
            this.plugin = plugin;
            this.global = global;
            this.async = async;
            this.region = region;
            this.runGlobal = globalType.getMethod("run", Plugin.class, Consumer.class);
            this.runGlobalTimer = globalType.getMethod("runAtFixedRate", Plugin.class, Consumer.class, long.class, long.class);
            this.runAsync = asyncType.getMethod("runNow", Plugin.class, Consumer.class);
            this.cancelGlobal = runGlobal.getReturnType().getMethod("cancel");
            this.cancelGlobalTimer = runGlobalTimer.getReturnType().getMethod("cancel");
            this.cancelAsync = runAsync.getReturnType().getMethod("cancel");
            Method regionRun = null;
            Method regionCancel = null;
            if (region != null && regionType != null) {
                try {
                    regionRun = regionType.getMethod("run", Plugin.class, World.class, int.class, int.class, Consumer.class);
                    regionCancel = regionRun.getReturnType().getMethod("cancel");
                } catch (NoSuchMethodException ignored) {
                }
            }
            this.runRegion = regionRun;
            this.cancelRegion = regionCancel;
        }

        @Override
        public ScheduledTask runGlobal(Runnable task) {
            return invoke(runGlobal, cancelGlobal, global, plugin, (Consumer<Object>) ignored -> task.run());
        }

        @Override
        public ScheduledTask runGlobalTimer(Runnable task, long delayTicks, long periodTicks) {
            return invoke(runGlobalTimer, cancelGlobalTimer, global, plugin, (Consumer<Object>) ignored -> task.run(),
                    Math.max(1L, delayTicks), Math.max(1L, periodTicks));
        }

        @Override
        public ScheduledTask runAsync(Runnable task) {
            return invoke(runAsync, cancelAsync, async, plugin, (Consumer<Object>) ignored -> task.run());
        }

        @Override
        public ScheduledTask runAtLocation(World world, int chunkX, int chunkZ, Runnable task) {
            if (region != null && runRegion != null && cancelRegion != null) {
                return invoke(runRegion, cancelRegion, region, plugin, world, chunkX, chunkZ,
                        (Consumer<Object>) ignored -> task.run());
            }
            return runGlobal(task);
        }

        private static ScheduledTask invoke(Method method, Method cancelMethod, Object target, Object... args) {
            try {
                Object handle = method.invoke(target, args);
                return () -> {
                    try {
                        cancelMethod.invoke(handle);
                    } catch (ReflectiveOperationException ignored) {
                    }
                };
            } catch (IllegalAccessException | InvocationTargetException exception) {
                throw new IllegalStateException("Could not schedule Folia task", exception);
            }
        }
    }
}
