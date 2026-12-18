package org.misqzy.controlmap.plugin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;

/**
 * Lightweight asynchronous GitHub Releases update checker using JDK 21 {@link HttpClient}.
 * Completely silent on network errors so offline/firewalled servers experience zero log noise.
 */
final class UpdateChecker implements Listener {
    static final String RELEASES_API_URL = "https://api.github.com/repos/MISQZY/ControlMap/releases/latest";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Pattern TAG_NAME_PATTERN = Pattern.compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern HTML_URL_PATTERN = Pattern.compile("\"html_url\"\\s*:\\s*\"([^\"]+)\"");

    enum CheckState {
        DISABLED,
        CHECKING,
        UP_TO_DATE,
        UPDATE_AVAILABLE,
        FAILED
    }

    record ReleaseInfo(String version, String url) {}

    record UpdateStatus(CheckState state, String currentVersion, @Nullable ReleaseInfo availableUpdate) {
        static UpdateStatus disabled(String currentVersion) {
            return new UpdateStatus(CheckState.DISABLED, normalizeVersion(currentVersion), null);
        }
    }

    private final JavaPlugin plugin;
    private final BukkitModuleEnvironment environment;
    private final String currentVersion;
    private final Set<UUID> notifiedAdmins = ConcurrentHashMap.newKeySet();
    private volatile @Nullable ReleaseInfo availableUpdate;
    private volatile CheckState state = CheckState.DISABLED;
    private volatile boolean active;

    UpdateChecker(JavaPlugin plugin, BukkitModuleEnvironment environment, String currentVersion) {
        this.plugin = plugin;
        this.environment = environment;
        this.currentVersion = currentVersion;
    }

    void start(PluginScheduler scheduler) {
        active = true;
        state = CheckState.CHECKING;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        scheduler.runAsync(this::checkNow);
    }

    void stop() {
        active = false;
        HandlerList.unregisterAll(this);
        availableUpdate = null;
        state = CheckState.DISABLED;
        notifiedAdmins.clear();
    }

    UpdateStatus status() {
        return new UpdateStatus(state, normalizeVersion(currentVersion), availableUpdate);
    }

    private void checkNow() {
        if (!active) {
            return;
        }
        Logger logger = plugin.getLogger();
        try {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(TIMEOUT)
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(RELEASES_API_URL))
                    .timeout(TIMEOUT)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "ControlMap/" + currentVersion)
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (!active) {
                return;
            }
            if (response.statusCode() != 200) {
                state = CheckState.FAILED;
                return;
            }
            Optional<ReleaseInfo> parsed = parseReleaseJson(response.body());
            if (parsed.isEmpty()) {
                state = CheckState.FAILED;
                return;
            }
            ReleaseInfo release = parsed.get();
            if (!active) {
                return;
            }
            if (isNewerVersion(release.version(), currentVersion)) {
                availableUpdate = release;
                state = CheckState.UPDATE_AVAILABLE;
                logger.info("A new ControlMap version is available: " + release.version()
                        + " (current: " + currentVersion + ") -> " + release.url());
            } else {
                state = CheckState.UP_TO_DATE;
            }
        } catch (Exception exception) {
            if (active) {
                state = CheckState.FAILED;
            }
            logger.log(Level.FINE, "Update check skipped or failed", exception);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        ReleaseInfo update = availableUpdate;
        if (!active || update == null) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.hasPermission("controlmap.admin") || !notifiedAdmins.add(player.getUniqueId())) {
            return;
        }
        environment.sendMessage(player, "<fcolor:1>New <fcolor:2>ControlMap <fcolor:1>update available: <fcolor:2>"
                + update.version() + " <fcolor:1>(current: " + currentVersion + ") · " + update.url());
    }

    static Optional<ReleaseInfo> parseReleaseJson(@Nullable String json) {
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        Matcher tagMatcher = TAG_NAME_PATTERN.matcher(json);
        if (!tagMatcher.find()) {
            return Optional.empty();
        }
        String rawTag = tagMatcher.group(1).strip();
        String version = normalizeVersion(rawTag);
        if (version.isEmpty()) {
            return Optional.empty();
        }
        Matcher urlMatcher = HTML_URL_PATTERN.matcher(json);
        String url = urlMatcher.find()
                ? urlMatcher.group(1).replace("\\/", "/")
                : "https://github.com/MISQZY/ControlMap/releases";
        return Optional.of(new ReleaseInfo(version, url));
    }

    static String normalizeVersion(@Nullable String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.strip();
        if ((trimmed.startsWith("v") || trimmed.startsWith("V")) && trimmed.length() > 1) {
            trimmed = trimmed.substring(1);
        }
        return trimmed;
    }

    static boolean isNewerVersion(String candidateRaw, String currentRaw) {
        String candidate = normalizeVersion(candidateRaw);
        String current = normalizeVersion(currentRaw);
        if (candidate.isEmpty() || current.isEmpty() || candidate.equalsIgnoreCase(current)) {
            return false;
        }
        String[] candSplit = candidate.split("-", 2);
        String[] currSplit = current.split("-", 2);
        int[] candNums = parseNumericParts(candSplit[0]);
        int[] currNums = parseNumericParts(currSplit[0]);
        int max = Math.max(candNums.length, currNums.length);
        for (int i = 0; i < max; i++) {
            int c = i < candNums.length ? candNums[i] : 0;
            int cur = i < currNums.length ? currNums[i] : 0;
            if (c != cur) {
                return c > cur;
            }
        }
        // Same numeric version: stable release is newer than a pre-release (-SNAPSHOT, -RC1, etc.).
        boolean candPre = candSplit.length > 1;
        boolean currPre = currSplit.length > 1;
        return !candPre && currPre;
    }

    private static int[] parseNumericParts(String coreVersion) {
        String[] segments = coreVersion.split("\\.");
        int[] result = new int[segments.length];
        for (int i = 0; i < segments.length; i++) {
            String digits = segments[i].replaceAll("[^0-9]", "");
            if (!digits.isEmpty()) {
                try {
                    result[i] = Integer.parseInt(digits);
                } catch (NumberFormatException ignored) {
                    result[i] = 0;
                }
            }
        }
        return result;
    }
}
