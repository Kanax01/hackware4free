package me.hackware.client.systems.cache;

import com.mojang.blaze3d.platform.NativeImage;
import me.hackware.client.HackwareClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;

import java.io.ByteArrayInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Fetches and caches Meteor Client donator capes so they are visible in-game.
 * <p>
 * Data is loaded from two plain-text API endpoints:
 * <ul>
 *   <li>{@code /api/capeowners} — maps player UUID → cape name</li>
 *   <li>{@code /api/capes} — maps cape name → texture URL</li>
 * </ul>
 * Cape textures are downloaded eagerly after the API data is fetched and
 * registered as {@link DynamicTexture}s on the render thread.
 */
public final class Capes {

    private static final String OWNERS_URL = "https://meteorclient.com/api/capeowners";
    private static final String CAPES_URL  = "https://meteorclient.com/api/capes";

    /** UUID → cape name (e.g. "donator", "moderator"). */
    private static final Map<UUID, String> OWNERS = new ConcurrentHashMap<>();

    /** Cape name → texture download URL. */
    private static final Map<String, String> URLS = new ConcurrentHashMap<>();

    /** Cape name → registered Cape entry. */
    private static final Map<String, Cape> TEXTURES = new ConcurrentHashMap<>();

    private static final AtomicInteger ID_COUNTER = new AtomicInteger();

    private static volatile boolean initialized;

    private Capes() {}

    // ─── Public API ──────────────────────────────────────────────

    /**
     * Kick off async fetch of cape data. Safe to call from any thread;
     * the actual HTTP work runs on a daemon thread.
     */
    public static void init() {
        Thread t = new Thread(Capes::fetchAll, "Hackware-CapesFetch");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Returns the cape texture for a player, or {@code null} if they have none
     * (or it hasn't finished downloading yet).
     */
    public static ClientAsset.Texture getCape(UUID uuid) {
        if (!initialized || uuid == null) return null;
        String capeName = OWNERS.get(uuid);
        if (capeName == null) return null;

        Cape cape = TEXTURES.get(capeName);
        if (cape == null) return null;

        if (cape.isReady()) return cape.texture;
        return null;
    }

    // ─── Internals ───────────────────────────────────────────────

    private static void fetchAll() {
        try {
            fetchOwners();
            fetchCapeUrls();

            // Eagerly download all cape textures
            for (Map.Entry<String, String> entry : URLS.entrySet()) {
                String capeName = entry.getKey();
                Cape cape = TEXTURES.get(capeName);
                if (cape != null) {
                    cape.downloadSync(entry.getValue());
                }
            }

            initialized = true;
            // silent
        } catch (Exception e) {
            // silent
        }
    }

    private static void fetchOwners() throws IOException {
        try (BufferedReader reader = openReader(OWNERS_URL)) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                int space = line.indexOf(' ');
                if (space == -1) continue;
                String uuidStr = line.substring(0, space);
                String capeName = line.substring(space + 1).trim();
                try {
                    UUID uuid = parseUuid(uuidStr);
                    OWNERS.put(uuid, capeName);
                    TEXTURES.putIfAbsent(capeName, new Cape(capeName));
                } catch (IllegalArgumentException ignored) {}
            }
        }
    }

    private static void fetchCapeUrls() throws IOException {
        try (BufferedReader reader = openReader(CAPES_URL)) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                int space = line.indexOf(' ');
                if (space == -1) continue;
                String capeName = line.substring(0, space);
                String url = line.substring(space + 1).trim();
                URLS.put(capeName, url);
            }
        }
    }

    private static BufferedReader openReader(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(10_000);
        if (conn.getResponseCode() != 200) {
            conn.disconnect();
            throw new IOException("HTTP " + conn.getResponseCode() + " from " + url);
        }
        return new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
    }

    private static UUID parseUuid(String s) {
        // API returns UUIDs with dashes already
        if (s.contains("-")) return UUID.fromString(s);
        // Fallback: insert dashes for dashless UUIDs
        return UUID.fromString(
                s.substring(0, 8) + "-" + s.substring(8, 12) + "-" +
                s.substring(12, 16) + "-" + s.substring(16, 20) + "-" +
                s.substring(20));
    }

    // ─── Cape entry ──────────────────────────────────────────────

    private static final class Cape {
        private final String name;
        private final Identifier id;
        volatile ClientAsset.DownloadedTexture texture;

        Cape(String name) {
            this.name = name;
            this.id = Identifier.fromNamespaceAndPath("hackware",
                    "capes/" + ID_COUNTER.getAndIncrement());
        }

        boolean isReady() {
            return texture != null;
        }

        /** Download the PNG and schedule texture registration on the render thread. */
        void downloadSync(String url) {
            try {
                byte[] data = downloadImage(url);
                if (data == null) {
                    // silent
                    return;
                }
                NativeImage image = NativeImage.read(new ByteArrayInputStream(data));

                // Schedule texture + field assignment on the render thread
                Minecraft.getInstance().execute(() -> {
                    Minecraft.getInstance().getTextureManager()
                            .register(id, new DynamicTexture(id::toString, image));
                    texture = new ClientAsset.DownloadedTexture(id, "");
                    // silent
                });
            } catch (Exception e) {
                // silent
            }
        }
    }

    private static byte[] downloadImage(String url) {
        try {
            HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(10_000);
            if (conn.getResponseCode() != 200) {
                conn.disconnect();
                return null;
            }
            byte[] data;
            try (InputStream is = conn.getInputStream()) {
                data = is.readAllBytes();
            }
            conn.disconnect();
            return data;
        } catch (IOException e) {
            return null;
        }
    }
}
