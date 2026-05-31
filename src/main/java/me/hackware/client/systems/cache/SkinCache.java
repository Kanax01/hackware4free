package me.hackware.client.systems.cache;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.blaze3d.platform.NativeImage;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.hackware.client.HackwareClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Disk-backed player skin and head cache. Persists skins to:
 * <ul>
 *   <li>{@code <gameDir>/hackware/.cache/skins/<uuid>.png} — full skin texture</li>
 *   <li>{@code <gameDir>/hackware/.cache/heads/<uuid>.png} — 8×8 face crop</li>
 *   <li>{@code <gameDir>/hackware/.cache/skins/<uuid>.model} — "slim" or "default"</li>
 * </ul>
 * <p>
 * Two integration paths:
 * <ol>
 *   <li><b>Our menus</b> ({@link #lookup}): Fetches the full profile from Mojang's session
 *       API, downloads the skin, saves to disk + memory, returns a supplier that shows
 *       disk cache → then fresh skin. Vanilla's {@code SkinManager.createLookup} only
 *       reads textures already present on the GameProfile; it does NOT fetch from Mojang.
 *       Bare profiles (uuid + name only) always resolve to defaults through vanilla.</li>
 *   <li><b>Vanilla code paths</b> (tab list, in-game): The companion {@code SkinManagerMixin}
 *       intercepts {@code SkinManager.createLookup}, provides disk cache while loading,
 *       and saves resolved skins. Server-provided profiles already have textures baked in,
 *       so vanilla's path works normally for those.</li>
 * </ol>
 */
public class SkinCache {

    private static final SkinCache INSTANCE = new SkinCache();

    private Path skinsDir;
    private Path headsDir;
    private boolean initialized = false;

    /** UUID → PlayerSkin loaded from disk/fetch (texture registered in TextureManager). */
    private final ConcurrentHashMap<UUID, PlayerSkin> memoryCache = new ConcurrentHashMap<>();

    /** UUIDs currently being fetched from Mojang (prevents duplicate fetches). */
    private final Set<UUID> fetchInProgress = ConcurrentHashMap.newKeySet();

    /** UUIDs whose disk cache has already been checked this session. */
    private final Set<UUID> diskChecked = ConcurrentHashMap.newKeySet();

    /** UUIDs whose skins have been saved to disk this session. */
    private final Set<UUID> savedToDisk = ConcurrentHashMap.newKeySet();

    /** UUIDs that received a 429 rate-limit — skip retries for the rest of the session. */
    private final Set<UUID> rateLimited = ConcurrentHashMap.newKeySet();

    /**
     * Dedicated thread pool for skin IO (Mojang fetches + disk saves).
     * Bounded to 2 threads with a capped queue so we never starve
     * {@code ForkJoinPool.commonPool()} which Minecraft uses for chunks, etc.
     */
    private final ExecutorService skinExecutor = new ThreadPoolExecutor(
        2, 2, 60L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(64),
        r -> { Thread t = new Thread(r, "hackware-skin-io"); t.setDaemon(true); return t; },
        new ThreadPoolExecutor.AbortPolicy() // reject explicitly so callers can clear per-UUID state and retry
    );

    private SkinCache() {}

    public static SkinCache get() {
        return INSTANCE;
    }

    public boolean isInitialized() {
        return initialized;
    }

    // ─── Lifecycle ───

    public void init() {
        Path gameDir = Minecraft.getInstance().gameDirectory.toPath();
        Path cacheRoot = gameDir.resolve("hackware").resolve(".cache");
        this.skinsDir = cacheRoot.resolve("skins");
        this.headsDir = cacheRoot.resolve("heads");

        try {
            Files.createDirectories(skinsDir);
            Files.createDirectories(headsDir);
            initialized = true;
            HackwareClient.LOGGER.info("Skin cache initialized at {}", cacheRoot);
        } catch (IOException e) {
            HackwareClient.LOGGER.error("Failed to create skin cache directories", e);
        }
    }

    // ─── Primary API: for our menus (bare profiles without textures property) ───

    /**
     * Look up a player skin by UUID. Returns a supplier that:
     * <ol>
     *   <li>Immediately returns disk-cached skin if available</li>
     *   <li>Falls back to default skin while fetching</li>
     *   <li>Switches to the fetched skin once available</li>
     * </ol>
     * <p>
     * This fetches the full profile from Mojang's session API in the background.
     * Use this for our custom screens where we only have UUID + username.
     */
    public Supplier<PlayerSkin> lookup(UUID uuid, String username) {
        if (!initialized || uuid == null) {
            return () -> DefaultPlayerSkin.get(uuid != null ? uuid : new UUID(0, 0));
        }

        // Load from disk into memory if not already done (async to avoid render-thread IO)
        if (!memoryCache.containsKey(uuid) && diskChecked.add(uuid)) {
            submitSkinTask(() -> loadFromDisk(uuid), () -> diskChecked.remove(uuid), "load cached skin", uuid);
        }

        // Kick off background Mojang fetch if not already running (skip if rate-limited)
        if (!rateLimited.contains(uuid) && fetchInProgress.add(uuid)) {
            fetchFromMojang(uuid, username);
        }

        // Return a supplier that reads the latest state each frame
        return () -> memoryCache.getOrDefault(uuid, DefaultPlayerSkin.get(uuid));
    }

    /**
     * Convenience lookup from a {@link GameProfile}.
     */
    public Supplier<PlayerSkin> lookup(GameProfile profile) {
        return lookup(profile.id(), profile.name());
    }

    // ─── API for SkinManagerMixin (server-provided profiles with textures) ───

    /**
     * Get the disk-cached skin for a UUID without triggering a Mojang fetch.
     * Returns {@code null} if no cached skin exists on disk.
     */
    public PlayerSkin getCached(UUID uuid) {
        if (!initialized || uuid == null) return null;

        if (!memoryCache.containsKey(uuid) && diskChecked.add(uuid)) {
            submitSkinTask(() -> loadFromDisk(uuid), () -> diskChecked.remove(uuid), "load cached skin", uuid);
        }

        return memoryCache.get(uuid);
    }

    /**
     * Called by {@code SkinManagerMixin} when vanilla resolves a real skin
     * (non-default, i.e. from a server-provided profile with textures).
     * Downloads the skin PNG and saves to disk for future launches.
     */
    public void cacheResolved(UUID uuid, PlayerSkin skin) {
        if (!initialized || uuid == null) return;
        if (!savedToDisk.add(uuid)) return;

        if (skin.body() instanceof ClientAsset.DownloadedTexture dt
                && dt.url() != null && !dt.url().isEmpty()) {
            saveSkinToDisk(uuid, dt.url(), skin.model());
        }
    }

    /**
     * Invalidate a UUID so it re-fetches on next lookup. Used after account switch.
     */
    public void invalidate(UUID uuid) {
        if (uuid == null) return;
        savedToDisk.remove(uuid);
        diskChecked.remove(uuid);
        fetchInProgress.remove(uuid);
        memoryCache.remove(uuid);
    }

    // ─── Disk Cache Loading ───

    private void loadFromDisk(UUID uuid) {
        Path skinFile = skinsDir.resolve(uuid + ".png");
        Path modelFile = skinsDir.resolve(uuid + ".model");
        Path headFile = headsDir.resolve(uuid + ".png");

        if (!Files.exists(skinFile)) {
            if (Files.exists(headFile)) {
                loadHeadAsSyntheticSkin(uuid, headFile);
            }
            return;
        }

        try {
            byte[] data = Files.readAllBytes(skinFile);
            NativeImage image = NativeImage.read(new ByteArrayInputStream(data));

            PlayerModelType model = PlayerModelType.WIDE;
            if (Files.exists(modelFile)) {
                String modelStr = Files.readString(modelFile).trim();
                if ("slim".equalsIgnoreCase(modelStr)) {
                    model = PlayerModelType.SLIM;
                }
            }

            Identifier location = skinIdentifier(uuid);
            PlayerModelType finalModel = model;

            // Schedule texture registration between frames (never mid-render)
            Minecraft.getInstance().execute(() -> {
                Minecraft.getInstance().getTextureManager()
                    .register(location, new DynamicTexture(location::toString, image));
                memoryCache.put(uuid, new PlayerSkin(
                    new ClientAsset.DownloadedTexture(location, ""),
                    null, null, finalModel, false
                ));
                HackwareClient.LOGGER.debug("Loaded cached skin for {} from disk", uuid);
            });
        } catch (IOException e) {
            HackwareClient.LOGGER.warn("Failed to load cached skin for {}", uuid, e);
        }
    }

    private void loadHeadAsSyntheticSkin(UUID uuid, Path headFile) {
        try {
            byte[] data = Files.readAllBytes(headFile);
            NativeImage head = NativeImage.read(new ByteArrayInputStream(data));
            if (head.getWidth() < 8 || head.getHeight() < 8) {
                head.close();
                return;
            }

            NativeImage synthetic = new NativeImage(64, 64, true);
            for (int x = 0; x < 8; x++) {
                for (int y = 0; y < 8; y++) {
                    synthetic.setPixel(8 + x, 8 + y, head.getPixel(x, y));
                }
            }
            head.close();

            Identifier location = skinIdentifier(uuid);

            Minecraft.getInstance().execute(() -> {
                Minecraft.getInstance().getTextureManager()
                    .register(location, new DynamicTexture(location::toString, synthetic));
                memoryCache.put(uuid, new PlayerSkin(
                    new ClientAsset.DownloadedTexture(location, ""),
                    null, null, PlayerModelType.WIDE, false
                ));
                HackwareClient.LOGGER.debug("Loaded cached head fallback for {} from disk", uuid);
            });
        } catch (IOException e) {
            HackwareClient.LOGGER.warn("Failed to load cached head fallback for {}", uuid, e);
        }
    }

    // ─── Mojang Profile Fetch (for bare profiles) ───

    /**
     * Fetches the full profile from Mojang's session API, extracts the skin URL,
     * downloads the skin texture, saves to disk, and registers the texture on the
     * render thread.
     */
    private void fetchFromMojang(UUID uuid, String username) {
        submitSkinTask(() -> {
            try {
                Minecraft mc = Minecraft.getInstance();

                var profileResult = mc.services().sessionService().fetchProfile(uuid, true);
                if (profileResult == null) {
                    HackwareClient.LOGGER.debug("No profile found for {} ({})", username, uuid);
                    fetchInProgress.remove(uuid); // Allow retry
                    return;
                }

                GameProfile profile = profileResult.profile();
                String skinUrl = null;
                String modelType = "default";

                for (Property prop : profile.properties().get("textures")) {
                    String decoded = new String(Base64.getDecoder().decode(prop.value()));
                    JsonObject json = JsonParser.parseString(decoded).getAsJsonObject();
                    JsonObject textures = json.getAsJsonObject("textures");

                    if (textures != null && textures.has("SKIN")) {
                        JsonObject skinObj = textures.getAsJsonObject("SKIN");
                        skinUrl = skinObj.get("url").getAsString();

                        if (skinObj.has("metadata")) {
                            JsonObject meta = skinObj.getAsJsonObject("metadata");
                            if (meta.has("model")) {
                                modelType = meta.get("model").getAsString();
                            }
                        }
                    }
                }

                if (skinUrl == null) {
                    HackwareClient.LOGGER.debug("No skin URL in profile for {} ({})", username, uuid);
                    fetchInProgress.remove(uuid);
                    return;
                }

                PlayerModelType model = "slim".equals(modelType)
                    ? PlayerModelType.SLIM
                    : PlayerModelType.WIDE;

                downloadRegisterAndSave(uuid, skinUrl, model);

            } catch (Exception e) {
                // If Mojang returned 429, remember it and don't retry this session
                if (e.toString().contains("429") || (e.getCause() != null && e.getCause().toString().contains("429"))) {
                    rateLimited.add(uuid);
                    HackwareClient.LOGGER.debug("Rate-limited fetching skin for {} ({}), skipping", username, uuid);
                } else {
                    HackwareClient.LOGGER.warn("Failed to fetch skin for {} ({})", username, uuid, e);
                }
                fetchInProgress.remove(uuid);
            }
        }, () -> fetchInProgress.remove(uuid), "fetch Mojang skin profile", uuid);
    }

    /**
     * Downloads a skin PNG, registers it as a GPU texture, updates memoryCache,
     * and saves to disk (full skin + model + head crop).
     */
    private void downloadRegisterAndSave(UUID uuid, String skinUrl, PlayerModelType model) {
        submitSkinTask(() -> {
            try {
                byte[] imageData = downloadImage(skinUrl);
                if (imageData == null) {
                    fetchInProgress.remove(uuid);
                    return;
                }

                // Parse image off render thread
                NativeImage image = NativeImage.read(new ByteArrayInputStream(imageData));
                Identifier location = skinIdentifier(uuid);

                // Register texture + update cache on the render thread (between frames)
                Minecraft.getInstance().execute(() -> {
                    Minecraft.getInstance().getTextureManager()
                        .register(location, new DynamicTexture(location::toString, image));
                    memoryCache.put(uuid, new PlayerSkin(
                        new ClientAsset.DownloadedTexture(location, skinUrl),
                        null, null, model, false
                    ));
                });

                // Save to disk in parallel
                saveToDiskFiles(uuid, imageData, skinUrl, model);

            } catch (Exception e) {
                HackwareClient.LOGGER.warn("Failed to download skin for {}", uuid, e);
                fetchInProgress.remove(uuid);
            }
        }, () -> fetchInProgress.remove(uuid), "download skin image", uuid);
    }

    // ─── Disk Saving (called from mixin path via cacheResolved) ───

    private void saveSkinToDisk(UUID uuid, String skinUrl, PlayerModelType model) {
        submitSkinTask(() -> {
            try {
                byte[] imageData = downloadImage(skinUrl);
                if (imageData == null) {
                    savedToDisk.remove(uuid);
                    return;
                }
                saveToDiskFiles(uuid, imageData, skinUrl, model);
            } catch (Exception e) {
                HackwareClient.LOGGER.warn("Failed to save skin for {}", uuid, e);
                savedToDisk.remove(uuid);
            }
        }, () -> savedToDisk.remove(uuid), "save resolved skin", uuid);
    }

    // ─── Shared helpers ───

    private void submitSkinTask(Runnable task, Runnable onRejected, String action, UUID uuid) {
        try {
            CompletableFuture.runAsync(task, skinExecutor);
        } catch (RejectedExecutionException e) {
            if (onRejected != null) {
                onRejected.run();
            }
            HackwareClient.LOGGER.debug("Skin cache queue full; will retry {} for {}", action, uuid);
        }
    }

    private byte[] downloadImage(String url) {
        try {
            HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(10_000);

            if (conn.getResponseCode() != 200) {
                HackwareClient.LOGGER.warn("Skin download HTTP {}: {}", conn.getResponseCode(), url);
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
            HackwareClient.LOGGER.warn("Skin download failed: {}", url, e);
            return null;
        }
    }

    private void saveToDiskFiles(UUID uuid, byte[] imageData, String skinUrl, PlayerModelType model) {
        try {
            Files.write(skinsDir.resolve(uuid + ".png"), imageData,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            Files.writeString(skinsDir.resolve(uuid + ".model"),
                model == PlayerModelType.SLIM ? "slim" : "default",
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            saveHeadCrop(uuid, imageData);
            savedToDisk.add(uuid);
            HackwareClient.LOGGER.debug("Saved skin to disk for {}", uuid);
        } catch (IOException e) {
            HackwareClient.LOGGER.warn("Failed to write skin files for {}", uuid, e);
        }
    }

    private void saveHeadCrop(UUID uuid, byte[] fullSkinData) throws IOException {
        try (InputStream is = new ByteArrayInputStream(fullSkinData)) {
            NativeImage skin = NativeImage.read(is);
            NativeImage head = new NativeImage(8, 8, true);

            for (int x = 0; x < 8; x++) {
                for (int y = 0; y < 8; y++) {
                    head.setPixel(x, y, skin.getPixel(8 + x, 8 + y));
                    int hat = skin.getPixel(40 + x, 8 + y);
                    if (((hat >>> 24) & 0xFF) > 0) {
                        head.setPixel(x, y, hat);
                    }
                }
            }

            head.writeToFile(headsDir.resolve(uuid + ".png"));
            head.close();
            skin.close();
        }
    }

    private static Identifier skinIdentifier(UUID uuid) {
        return Identifier.fromNamespaceAndPath(
            "hackware", "cache/skins/" + uuid.toString().replace("-", "")
        );
    }
}
