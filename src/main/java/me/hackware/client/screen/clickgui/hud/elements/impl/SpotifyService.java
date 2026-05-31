package me.hackware.client.screen.clickgui.hud.elements.impl;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.hackware.client.systems.config.ConfigManager;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Background service that polls Spotify's Web API for the currently playing track.
 * Requires a Client ID, Client Secret, and Refresh Token stored in HUD config.
 */
public final class SpotifyService {

    private static final SpotifyService INSTANCE = new SpotifyService();
    public static SpotifyService get() { return INSTANCE; }

    private static final String TOKEN_URL = "https://accounts.spotify.com/api/token";
    private static final String CURRENTLY_PLAYING_URL = "https://api.spotify.com/v1/me/player/currently-playing";
    private static final long POLL_INTERVAL_MS = 3000;

    private static final String CFG_CLIENT_ID = "hud.spotify.clientId";
    private static final String CFG_CLIENT_SECRET = "hud.spotify.clientSecret";
    private static final String CFG_REFRESH_TOKEN = "hud.spotify.refreshToken";

    private final AtomicReference<TrackInfo> currentTrack = new AtomicReference<>(null);
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private ScheduledExecutorService executor;
    private String accessToken;
    private long tokenExpiresAt;
    private boolean running;

    private SpotifyService() {}

    public record TrackInfo(String name, String artist, boolean isPlaying) {}

    public TrackInfo getCurrentTrack() {
        return currentTrack.get();
    }

    public synchronized void start() {
        if (running) return;
        if (!hasCredentials()) return;
        running = true;
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "Spotify-Poller");
            t.setDaemon(true);
            return t;
        });
        executor.scheduleWithFixedDelay(this::poll, 0, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    public synchronized void stop() {
        if (!running) return;
        running = false;
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        currentTrack.set(null);
        accessToken = null;
    }

    public boolean hasCredentials() {
        String clientId = getConfig(CFG_CLIENT_ID);
        String clientSecret = getConfig(CFG_CLIENT_SECRET);
        String refreshToken = getConfig(CFG_REFRESH_TOKEN);
        return clientId != null && !clientId.isBlank()
                && clientSecret != null && !clientSecret.isBlank()
                && refreshToken != null && !refreshToken.isBlank();
    }

    private void poll() {
        try {
            if (!ensureAccessToken()) {
                currentTrack.set(null);
                return;
            }
            fetchCurrentlyPlaying();
        } catch (Exception e) {
            // Swallow — non-critical HUD feature
        }
    }

    private boolean ensureAccessToken() {
        if (accessToken != null && System.currentTimeMillis() < tokenExpiresAt) {
            return true;
        }
        return refreshAccessToken();
    }

    private boolean refreshAccessToken() {
        try {
            String clientId = getConfig(CFG_CLIENT_ID);
            String clientSecret = getConfig(CFG_CLIENT_SECRET);
            String refreshToken = getConfig(CFG_REFRESH_TOKEN);
            if (clientId == null || clientSecret == null || refreshToken == null) return false;

            String auth = Base64.getEncoder().encodeToString(
                    (clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));

            String body = "grant_type=refresh_token&refresh_token="
                    + URLEncoder.encode(refreshToken, StandardCharsets.UTF_8);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(TOKEN_URL))
                    .header("Authorization", "Basic " + auth)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .timeout(Duration.ofSeconds(10))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                accessToken = null;
                return false;
            }

            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            accessToken = json.get("access_token").getAsString();
            int expiresIn = json.get("expires_in").getAsInt();
            tokenExpiresAt = System.currentTimeMillis() + (expiresIn - 60) * 1000L;

            // If a new refresh token is returned, persist it
            if (json.has("refresh_token")) {
                String newRefresh = json.get("refresh_token").getAsString();
                ConfigManager.get().setHudSetting(CFG_REFRESH_TOKEN, newRefresh);
                ConfigManager.get().saveHudSettings();
            }

            return true;
        } catch (Exception e) {
            accessToken = null;
            return false;
        }
    }

    private void fetchCurrentlyPlaying() {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(CURRENTLY_PLAYING_URL))
                    .header("Authorization", "Bearer " + accessToken)
                    .GET()
                    .timeout(Duration.ofSeconds(10))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 204 || response.statusCode() == 202) {
                // Nothing playing
                currentTrack.set(null);
                return;
            }

            if (response.statusCode() == 401) {
                // Token expired, force refresh next poll
                accessToken = null;
                return;
            }

            if (response.statusCode() != 200) {
                currentTrack.set(null);
                return;
            }

            String responseBody = response.body();
            if (responseBody == null || responseBody.isBlank()) {
                currentTrack.set(null);
                return;
            }

            JsonObject json = JsonParser.parseString(responseBody).getAsJsonObject();
            boolean isPlaying = json.has("is_playing") && json.get("is_playing").getAsBoolean();

            if (!json.has("item") || json.get("item").isJsonNull()) {
                currentTrack.set(null);
                return;
            }

            JsonObject item = json.getAsJsonObject("item");
            String trackName = item.has("name") ? item.get("name").getAsString() : "Unknown";

            StringBuilder artists = new StringBuilder();
            if (item.has("artists") && item.get("artists").isJsonArray()) {
                var artistsArr = item.getAsJsonArray("artists");
                for (int i = 0; i < artistsArr.size(); i++) {
                    if (i > 0) artists.append(", ");
                    artists.append(artistsArr.get(i).getAsJsonObject().get("name").getAsString());
                }
            }

            currentTrack.set(new TrackInfo(trackName, artists.toString(), isPlaying));
        } catch (Exception e) {
            // Non-critical
        }
    }

    private static String getConfig(String key) {
        Object val = ConfigManager.get().getHudSetting(key, null);
        return val instanceof String s ? s : null;
    }
}
