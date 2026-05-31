package me.hackware.client.systems.modules.categories.utility;

import com.google.common.reflect.TypeToken;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.NotificationSound;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.ActionSetting;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import me.hackware.client.systems.modules.settings.StringSetting;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public class StashNotifier extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Logger LOG = LoggerFactory.getLogger("Hackware/StashNotifier");
    private static final String WAYPOINT_PREFIX = "Stash-Found";

    public List<Chunk> chunks = new ArrayList<>();
    private final Set<Long> scannedChunks = new HashSet<>();
    private final Set<Long> notifiedChunks = new HashSet<>();
    private final Set<Long> notifiedStasis = new HashSet<>();
    private Vec3 lastPosition = null;
    private boolean pendingSound = false;

    // ─── General ─────────────────────────────────────────────────

    private final NumberSetting<Integer> minimumStorageCount = addSettings(
        new NumberSetting<>("Minimum Storage Count", "The minimum amount of storage blocks in a chunk to record the chunk.", 4)
            .min(1).max(64).step(1));

    private final BooleanSetting shulkerInstantHit = addSettings(
        new BooleanSetting("Shulker Instant Hit", "If a single shulker counts as a stash.", false));

    private final BooleanSetting ignoreTrialChambers = addSettings(
        new BooleanSetting("Ignore Trial Chambers", "Attempts to ignore trial chambers, but may cause false negatives.", true));

    private final NumberSetting<Integer> minimumDistance = addSettings(
        new NumberSetting<>("Minimum Distance", "The minimum distance from spawn to record a chunk.", 0)
            .min(0).max(10000).step(100));

    private final BooleanSetting disableOnTeleport = addSettings(
        new BooleanSetting("Disable On Teleport", "Disables the module when teleporting or dying to prevent coord leaks.", false));

    // ─── Storage Filters ─────────────────────────────────────────

    private final SettingGroup sgFilters = addSettings(new SettingGroup("Storage Filters", "Which storage blocks to scan for.")
        .toggleable().defaultValue(true));

    private final BooleanSetting scanChests = sgFilters.addSettings(
        new BooleanSetting("Chests", "Scan for chests.", true));

    private final BooleanSetting scanBarrels = sgFilters.addSettings(
        new BooleanSetting("Barrels", "Scan for barrels.", true));

    private final BooleanSetting scanShulkers = sgFilters.addSettings(
        new BooleanSetting("Shulkers", "Scan for shulker boxes.", true));

    private final BooleanSetting scanEnderChests = sgFilters.addSettings(
        new BooleanSetting("Ender Chests", "Scan for ender chests.", true));

    private final BooleanSetting scanFurnaces = sgFilters.addSettings(
        new BooleanSetting("Furnaces", "Scan for furnaces.", true));

    private final BooleanSetting scanDispensers = sgFilters.addSettings(
        new BooleanSetting("Dispensers/Droppers", "Scan for dispensers and droppers.", true));

    private final BooleanSetting scanHoppers = sgFilters.addSettings(
        new BooleanSetting("Hoppers", "Scan for hoppers.", true));

    // ─── Stasis Detector ──────────────────────────────────────────

    private final BooleanSetting stasisDetector = addSettings(
        new BooleanSetting("Stasis Detector", "Detects stasis chambers by finding thrown ender pearls above soul sand.", false));

    // ─── Notifications ───────────────────────────────────────────

    private final SettingGroup sgNotifications = addSettings(new SettingGroup("Notifications", "Notification settings.")
        .toggleable().defaultValue(true));

    private final BooleanSetting showCoords = sgNotifications.addSettings(
        new BooleanSetting("Show Coords", "Shows coordinates in the chat notification.", true));

    private final BooleanSetting showDirection = sgNotifications.addSettings(
        new BooleanSetting("Show Direction", "Shows the direction to the stash in chat.", false));

    private final EnumSetting<NotificationSound> soundPreset = sgNotifications.addSettings(
        new EnumSetting<NotificationSound>("Sound", "Sound to play when a new stash is found.")
            .defaultValue(NotificationSound.EXPERIENCE));

    // ─── Xaero Waypoints ─────────────────────────────────────────

    private final SettingGroup sgWaypoints = addSettings(
        new SettingGroup("Xaero Waypoints", "Automatically create Xaero's Minimap waypoints for stash finds.")
            .toggleable().defaultValue(false));

    @SuppressWarnings("unused")
    private final ActionSetting clearWaypointsBtn = sgWaypoints.addSettings(
        new ActionSetting("Clear Waypoints", "Remove all Stash-Found waypoints from Xaero's Minimap.", () -> {
            int removed = removeAllStashWaypoints();
            if (removed >= 0) info("Removed &b" + removed + "&7 stash waypoints.");
            else info("Xaero's Minimap is not available.");
        }));

    // ─── Discord Webhook ─────────────────────────────────────────

    private final SettingGroup sgWebhook = addSettings(
        new SettingGroup("Discord Webhook", "Send stash notifications to a Discord webhook.")
            .toggleable().defaultValue(false));

    private final StringSetting webhookUrl = sgWebhook.addSettings(
        new StringSetting("Webhook URL", "Discord webhook URL.")
            .description("https://discord.com/api/webhooks/..."));

    private final BooleanSetting advancedLogging = sgWebhook.addSettings(
        new BooleanSetting("Advanced Logging", "Logs the amount of each container type in the webhook embed.", false));

    private final BooleanSetting pingOnFind = sgWebhook.addSettings(
        new BooleanSetting("Ping On Find", "Pings your Discord user when a stash is found.", false));

    private final StringSetting discordId = sgWebhook.addSettings(
        new StringSetting("Discord ID", "Your Discord user ID for pinging.")
            .description("Your numeric Discord ID")
            .visible(pingOnFind::get));

    // ─── Constructor ─────────────────────────────────────────────

    public StashNotifier() {
        super("StashNotifier", "Searches loaded chunks for storage blocks to find stashes.", Category.UTILITY);
    }

    // ─── Sub-commands ────────────────────────────────────────────

    @Override
    public List<String> getSubCommands() {
        return List.of("clear", "clearwaypoints");
    }

    @Override
    public boolean handleSubCommand(String[] args) {
        if (args.length < 1) return false;
        String verb = args[0].toLowerCase(Locale.ROOT);

        if ("clear".equals(verb)) {
            int count = chunks.size();
            chunks.clear();
            saveJson();
            saveCsv();
            info("Cleared &b" + count + "&7 stash entries.");
            return true;
        }

        if ("clearwaypoints".equals(verb)) {
            int removed = removeAllStashWaypoints();
            if (removed >= 0) {
                info("Removed &b" + removed + "&7 stash waypoints.");
            } else {
                info("Xaero's Minimap is not available.");
            }
            return true;
        }

        return false;
    }

    // ─── Lifecycle ───────────────────────────────────────────────

    @Override
    protected void onEnable() {
        lastPosition = null;
        scannedChunks.clear();
        notifiedChunks.clear();
        notifiedStasis.clear();
        pendingSound = false;
        load();
    }

    @Override
    protected void onDisable() {
        scannedChunks.clear();
        notifiedChunks.clear();
        notifiedStasis.clear();
        pendingSound = false;
    }

    // ─── Tick ────────────────────────────────────────────────────

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.level == null || mc.player == null) return;

        if (disableOnTeleport.get()) {
            if (lastPosition != null && mc.player.distanceToSqr(lastPosition) > 16 * 16) {
                toggle();
                return;
            }
            lastPosition = mc.player.position();
        }

        int renderDist = mc.options.renderDistance().get();
        int playerChunkX = mc.player.blockPosition().getX() >> 4;
        int playerChunkZ = mc.player.blockPosition().getZ() >> 4;

        boolean scannedAny = false;
        boolean allDone = true;

        for (int dx = -renderDist; dx <= renderDist; dx++) {
            for (int dz = -renderDist; dz <= renderDist; dz++) {
                int cx = playerChunkX + dx;
                int cz = playerChunkZ + dz;
                long key = net.minecraft.world.level.ChunkPos.asLong(cx, cz);
                if (scannedChunks.contains(key)) continue;

                if (mc.level.hasChunk(cx, cz)) {
                    scannedChunks.add(key);
                    scannedAny = true;
                    if (sgFilters.get()) {
                        try {
                            LevelChunk chunk = mc.level.getChunk(cx, cz);
                            processChunk(chunk);
                        } catch (Exception ignored) {}
                    }
                } else {
                    allDone = false;
                }
            }
        }

        if (!scannedAny && allDone) {
            scannedChunks.clear();
        }

        if (stasisDetector.get()) {
            scanForStasis();
        }

        if (pendingSound) {
            pendingSound = false;
            NotificationSound sound = soundPreset.get();
            if (sound != NotificationSound.NONE && mc.player != null) {
                sound.play(mc.player);
            }
        }
    }

    // ─── Core chunk processing ───────────────────────────────────

    private void processChunk(LevelChunk levelChunk) {
        if (mc.level == null) return;

        net.minecraft.world.level.ChunkPos chunkPos = levelChunk.getPos();

        double chunkXAbs = Math.abs(chunkPos.x * 16);
        double chunkZAbs = Math.abs(chunkPos.z * 16);
        if (Math.sqrt(chunkXAbs * chunkXAbs + chunkZAbs * chunkZAbs) < minimumDistance.get()) return;

        Chunk chunk = new Chunk(chunkPos.x, chunkPos.z);

        for (BlockEntity blockEntity : levelChunk.getBlockEntities().values()) {
            BlockPos pos = blockEntity.getBlockPos();

            if (ignoreTrialChambers.get()) {
                net.minecraft.world.level.block.Block blockUnder = mc.level.getBlockState(pos.below()).getBlock();
                if (blockUnder == Blocks.WAXED_OXIDIZED_CUT_COPPER
                    || blockUnder == Blocks.TUFF_BRICKS
                    || blockUnder == Blocks.WAXED_COPPER_BLOCK
                    || blockUnder == Blocks.WAXED_OXIDIZED_COPPER) {
                    continue;
                }
            }

            if (blockEntity instanceof ChestBlockEntity && scanChests.get()) chunk.chests++;
            else if (blockEntity instanceof BarrelBlockEntity && scanBarrels.get()) chunk.barrels++;
            else if (blockEntity instanceof ShulkerBoxBlockEntity && scanShulkers.get()) chunk.shulkers++;
            else if (blockEntity instanceof EnderChestBlockEntity && scanEnderChests.get()) chunk.enderChests++;
            else if (blockEntity instanceof net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity && scanFurnaces.get()) chunk.furnaces++;
            else if (blockEntity instanceof DispenserBlockEntity && scanDispensers.get()) chunk.dispensersDroppers++;
            else if (blockEntity instanceof HopperBlockEntity && scanHoppers.get()) chunk.hoppers++;
        }

        boolean isStash = chunk.getTotal() >= minimumStorageCount.get()
            || (shulkerInstantHit.get() && chunk.shulkers > 0);

        if (!isStash) return;

        long chunkKey = net.minecraft.world.level.ChunkPos.asLong(chunkPos.x, chunkPos.z);
        if (notifiedChunks.contains(chunkKey)) return;
        notifiedChunks.add(chunkKey);

        int i = chunks.indexOf(chunk);
        if (i < 0) chunks.add(chunk);
        else chunks.set(i, chunk);

        saveJson();
        saveCsv();

        if (sgNotifications.get()) {
            sendStashNotification(chunk);
            pendingSound = true;
        }

        if (sgWaypoints.get()) {
            addXaeroWaypoint(chunk);
        }

        if (sgWebhook.get()) {
            sendWebhookNotification(chunk);
        }
    }

    // ─── Stasis Detection ─────────────────────────────────────────

    private void scanForStasis() {
        if (mc.level == null || mc.player == null) return;

        int range = mc.options.renderDistance().get() * 16;
        AABB searchBox = mc.player.getBoundingBox().inflate(range, 256, range);
        List<ThrownEnderpearl> pearls = mc.level.getEntitiesOfClass(ThrownEnderpearl.class, searchBox);

        for (ThrownEnderpearl pearl : pearls) {
            if (!pearl.isAlive()) continue;

            BlockPos pearlPos = pearl.blockPosition();
            long key = BlockPos.asLong(pearlPos.getX(), pearlPos.getY(), pearlPos.getZ());
            if (notifiedStasis.contains(key)) continue;

            // Check if the pearl is in a stasis setup: waterlogged trapdoor,
            // bubble column, or flowing water at or near the pearl position.
            boolean isStasis = false;
            for (int dy = 0; dy <= 1; dy++) {
                BlockPos checkPos = pearlPos.below(dy);
                net.minecraft.world.level.block.state.BlockState state = mc.level.getBlockState(checkPos);

                if (state.is(Blocks.BUBBLE_COLUMN)) {
                    isStasis = true;
                    break;
                }

                if (state.getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock
                    && state.getFluidState().is(net.minecraft.tags.FluidTags.WATER)) {
                    isStasis = true;
                    break;
                }

                if (state.is(Blocks.WATER) || state.getFluidState().is(net.minecraft.tags.FluidTags.WATER)) {
                    isStasis = true;
                    break;
                }
            }

            if (!isStasis) continue;

            notifiedStasis.add(key);

            int x = pearlPos.getX();
            int y = pearlPos.getY();
            int z = pearlPos.getZ();

            if (sgNotifications.get()) {
                StringBuilder msg = new StringBuilder("Stasis chamber detected");
                if (showCoords.get()) {
                    msg.append(" at &b").append(x).append("&7, &b").append(y).append("&7, &b").append(z).append("&7");
                }
                if (showDirection.get()) {
                    double dx = x - mc.player.getX();
                    double dz = z - mc.player.getZ();
                    String dir = getCardinalDirection(dx, dz);
                    double dist = Math.sqrt(dx * dx + dz * dz);
                    msg.append(" &7(").append("&e").append(dir);
                    msg.append("&7, &e").append(String.format("%.0f", dist)).append("m&7)");
                }
                msg.append(".");
                info(msg.toString());

                pendingSound = true;
            }

            if (sgWaypoints.get()) {
                addXaeroWaypointAt(x, y, z, "Stasis-Found" + randomSuffix());
            }

            if (sgWebhook.get()) {
                sendStasisWebhook(x, y, z);
            }
        }
    }

    // ─── Notification formatting ─────────────────────────────────

    private void sendStashNotification(Chunk chunk) {
        StringBuilder msg = new StringBuilder("Found stash");

        if (showCoords.get()) {
            msg.append(" at &b").append(chunk.x).append("&7, &b").append(chunk.z).append("&7");
        }

        if (showDirection.get() && mc.player != null) {
            double dx = chunk.x - mc.player.getX();
            double dz = chunk.z - mc.player.getZ();
            String dir = getCardinalDirection(dx, dz);
            double dist = Math.sqrt(dx * dx + dz * dz);
            msg.append(" &7(").append("&e").append(dir);
            msg.append("&7, &e").append(String.format("%.0f", dist)).append("m&7)");
        }

        msg.append(".");
        info(msg.toString());
    }

    private static String getCardinalDirection(double dx, double dz) {
        double angle = Math.toDegrees(Math.atan2(-dx, dz));
        angle = (angle + 360) % 360;
        if (angle >= 337.5 || angle < 22.5) return "N";
        if (angle < 67.5) return "NE";
        if (angle < 112.5) return "E";
        if (angle < 157.5) return "SE";
        if (angle < 202.5) return "S";
        if (angle < 247.5) return "SW";
        if (angle < 292.5) return "W";
        return "NW";
    }

    // ─── Discord Webhook ─────────────────────────────────────────

    private void sendWebhookNotification(Chunk chunk) {
        String url = webhookUrl.get().trim();
        if (url.isEmpty()) return;

        String playerName = mc.player != null ? mc.player.getGameProfile().name() : "Unknown";
        String pingPrefix = pingOnFind.get() && !discordId.get().trim().isEmpty()
            ? "<@" + discordId.get().trim() + "> "
            : "";

        String json;
        if (advancedLogging.get()) {
            json = "{\"content\":" + escapeJson(pingPrefix) + ",\"embeds\":[{"
                + "\"title\":\"Stash Found!\","
                + "\"color\":2154012,"
                + "\"description\":\"Coordinates: || X: " + chunk.x + " Z: " + chunk.z + " ||\","
                + "\"fields\":["
                + "{\"name\":\"Chests\",\"value\":\"" + chunk.chests + "\",\"inline\":true},"
                + "{\"name\":\"Barrels\",\"value\":\"" + chunk.barrels + "\",\"inline\":true},"
                + "{\"name\":\"Shulkers\",\"value\":\"" + chunk.shulkers + "\",\"inline\":true},"
                + "{\"name\":\"Ender Chests\",\"value\":\"" + chunk.enderChests + "\",\"inline\":true},"
                + "{\"name\":\"Hoppers\",\"value\":\"" + chunk.hoppers + "\",\"inline\":true},"
                + "{\"name\":\"Dispensers/Droppers\",\"value\":\"" + chunk.dispensersDroppers + "\",\"inline\":true},"
                + "{\"name\":\"Furnaces\",\"value\":\"" + chunk.furnaces + "\",\"inline\":true},"
                + "{\"name\":\"Stasis Chambers\",\"value\":\"" + notifiedStasis.size() + "\",\"inline\":true}"
                + "],"
                + "\"footer\":{\"text\":\"" + escapeJsonValue(playerName) + "\"}"
                + "}]}";
        } else {
            String message = pingPrefix + "Found stash at " + chunk.x + ", " + chunk.z + ".";
            json = "{\"embeds\":[{"
                + "\"title\":\"Stash Notifier\","
                + "\"color\":2154012,"
                + "\"description\":" + escapeJson(message) + ","
                + "\"footer\":{\"text\":\"" + escapeJsonValue(playerName) + "\"}"
                + "}]}";
        }

        String payload = json;
        new Thread(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setDoOutput(true);
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(10_000);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(payload.getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    LOG.warn("[StashNotifier] Webhook returned HTTP {}", code);
                }
                conn.disconnect();
            } catch (Exception e) {
                LOG.error("[StashNotifier] Webhook failed: {}", e.getMessage());
            }
        }, "StashNotifier-Webhook").start();
    }

    private void sendStasisWebhook(int x, int y, int z) {
        String url = webhookUrl.get().trim();
        if (url.isEmpty()) return;

        String playerName = mc.player != null ? mc.player.getGameProfile().name() : "Unknown";
        String pingPrefix = pingOnFind.get() && !discordId.get().trim().isEmpty()
            ? "<@" + discordId.get().trim() + "> "
            : "";

        String message = pingPrefix + "Stasis chamber detected at " + x + ", " + y + ", " + z + ".";
        String json = "{\"embeds\":[{"
            + "\"title\":\"Stasis Chamber Detected!\","
            + "\"color\":16744448,"
            + "\"description\":" + escapeJson(message) + ","
            + "\"footer\":{\"text\":\"" + escapeJsonValue(playerName) + "\"}"
            + "}]}";

        String payload = json;
        new Thread(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setDoOutput(true);
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(10_000);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(payload.getBytes(StandardCharsets.UTF_8));
                }
                conn.getResponseCode();
                conn.disconnect();
            } catch (Exception e) {
                LOG.error("[StashNotifier] Stasis webhook failed: {}", e.getMessage());
            }
        }, "StashNotifier-StasisWebhook").start();
    }

    private static String escapeJson(String s) {
        return "\"" + escapeJsonValue(s) + "\"";
    }

    private static String escapeJsonValue(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "");
    }

    // ─── Xaero Waypoint Integration (reflection) ─────────────────
    //
    // API path (Xaero Minimap 25.x / xaero.hud namespace):
    //   XaeroMinimapSession.getCurrentSession()
    //     .getSession(BuiltInHudModules.MINIMAP)  → MinimapSession
    //     .getWorldManager().getCurrentWorld()     → MinimapWorld
    //     .getCurrentWaypointSet()                 → WaypointSet
    //     .add(new Waypoint(x, y, z, name, symbol, color))

    private static volatile Boolean xaeroAvailable;
    private static Object minimapHudModule;
    private static Method xmGetCurrentSession;
    private static Method hudSessionGetSession;
    private static Method minimapSessionGetWorldManager;
    private static Method worldManagerGetCurrentWorld;
    private static Method worldGetCurrentWaypointSet;
    private static Method waypointSetAdd;
    private static Method waypointSetGetWaypoints;
    private static Method waypointSetRemove;
    private static Method waypointGetName;
    private static Constructor<?> waypointCtor;

    private static boolean initXaeroReflection() {
        if (xaeroAvailable != null) return xaeroAvailable;
        synchronized (StashNotifier.class) {
            if (xaeroAvailable != null) return xaeroAvailable;
            xaeroAvailable = tryInitXaero();
            return xaeroAvailable;
        }
    }

    private static boolean tryInitXaero() {
        if (!FabricLoader.getInstance().isModLoaded("xaerominimap")) return false;
        try {
            // Get BuiltInHudModules.MINIMAP
            Class<?> builtInCls = Class.forName("xaero.hud.minimap.BuiltInHudModules");
            minimapHudModule = builtInCls.getField("MINIMAP").get(null);

            // XaeroMinimapSession.getCurrentSession()
            Class<?> xmSessionCls = Class.forName("xaero.common.XaeroMinimapSession");
            xmGetCurrentSession = xmSessionCls.getMethod("getCurrentSession");

            // HudSession.getSession(HudModule) → MinimapSession
            Class<?> hudSessionCls = Class.forName("xaero.hud.HudSession");
            Class<?> hudModuleCls = Class.forName("xaero.hud.module.HudModule");
            hudSessionGetSession = hudSessionCls.getMethod("getSession", hudModuleCls);

            // MinimapSession.getWorldManager()
            Class<?> minimapSessionCls = Class.forName("xaero.hud.minimap.module.MinimapSession");
            minimapSessionGetWorldManager = minimapSessionCls.getMethod("getWorldManager");

            // MinimapWorldManager.getCurrentWorld()
            Class<?> worldManagerCls = Class.forName("xaero.hud.minimap.world.MinimapWorldManager");
            worldManagerGetCurrentWorld = worldManagerCls.getMethod("getCurrentWorld");

            // MinimapWorld.getCurrentWaypointSet()
            Class<?> worldCls = Class.forName("xaero.hud.minimap.world.MinimapWorld");
            worldGetCurrentWaypointSet = worldCls.getMethod("getCurrentWaypointSet");

            // WaypointSet.add(Waypoint), .getWaypoints(), .remove(Waypoint)
            Class<?> waypointCls = Class.forName("xaero.common.minimap.waypoints.Waypoint");
            Class<?> waypointSetCls = Class.forName("xaero.hud.minimap.waypoint.set.WaypointSet");
            waypointSetAdd = waypointSetCls.getMethod("add", waypointCls);
            waypointSetGetWaypoints = waypointSetCls.getMethod("getWaypoints");
            waypointSetRemove = waypointSetCls.getMethod("remove", waypointCls);
            waypointGetName = waypointCls.getMethod("getName");

            // Waypoint(int x, int y, int z, String name, String symbol, int color)
            waypointCtor = waypointCls.getConstructor(int.class, int.class, int.class,
                String.class, String.class, int.class);

            return true;
        } catch (Throwable t) {
            LOG.error("[StashNotifier] Xaero reflection init failed: {}", t.getMessage());
            return false;
        }
    }

    private static String randomSuffix() {
        return Integer.toHexString(ThreadLocalRandom.current().nextInt(0, 0xFFFF));
    }

    private Object getWaypointSet() {
        try {
            Object xmSession = xmGetCurrentSession.invoke(null);
            if (xmSession == null) return null;
            Object minimapSession = hudSessionGetSession.invoke(xmSession, minimapHudModule);
            if (minimapSession == null) return null;
            Object worldManager = minimapSessionGetWorldManager.invoke(minimapSession);
            if (worldManager == null) return null;
            Object currentWorld = worldManagerGetCurrentWorld.invoke(worldManager);
            if (currentWorld == null) return null;
            return worldGetCurrentWaypointSet.invoke(currentWorld);
        } catch (Exception e) {
            LOG.error("[StashNotifier] Failed to get Xaero waypoint set: {}", e.getMessage());
            return null;
        }
    }

    private void addXaeroWaypoint(Chunk chunk) {
        addXaeroWaypointAt(chunk.x, 64, chunk.z, WAYPOINT_PREFIX + randomSuffix());
    }

    private void addXaeroWaypointAt(int x, int y, int z, String name) {
        if (!initXaeroReflection()) return;
        try {
            Object waypointSet = getWaypointSet();
            if (waypointSet == null) return;

            Object waypoint = waypointCtor.newInstance(x, y, z, name, "S", 0);
            waypointSetAdd.invoke(waypointSet, waypoint);
        } catch (Exception e) {
            LOG.error("[StashNotifier] Failed to add Xaero waypoint: {}", e.getMessage());
        }
    }

    private int removeAllStashWaypoints() {
        if (!initXaeroReflection()) return -1;
        int removed = 0;
        try {
            Object waypointSet = getWaypointSet();
            if (waypointSet == null) return 0;

            @SuppressWarnings("unchecked")
            Iterable<Object> waypoints = (Iterable<Object>) waypointSetGetWaypoints.invoke(waypointSet);

            List<Object> toRemove = new ArrayList<>();
            for (Object wp : waypoints) {
                String wpName = (String) waypointGetName.invoke(wp);
                if (wpName != null && wpName.startsWith(WAYPOINT_PREFIX)) {
                    toRemove.add(wp);
                }
            }

            for (Object wp : toRemove) {
                waypointSetRemove.invoke(waypointSet, wp);
                removed++;
            }
        } catch (Exception e) {
            LOG.error("[StashNotifier] Failed to clear Xaero waypoints: {}", e.getMessage());
            return -1;
        }
        return removed;
    }

    // ─── Persistence ─────────────────────────────────────────────

    private void load() {
        File file = getJsonFile();
        if (file.exists()) {
            try (FileReader reader = new FileReader(file)) {
                chunks = GSON.fromJson(reader, new TypeToken<List<Chunk>>() {}.getType());
                if (chunks == null) chunks = new ArrayList<>();
                for (Chunk chunk : chunks) chunk.calculatePos();
                return;
            } catch (Exception ignored) {
                if (chunks == null) chunks = new ArrayList<>();
            }
        }

        file = getCsvFile();
        if (file.exists()) {
            try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
                reader.readLine();
                String line;
                while ((line = reader.readLine()) != null) {
                    String[] values = line.split(",");
                    if (values.length < 7) continue;
                    Chunk chunk = new Chunk(
                        Integer.parseInt(values[0].trim()),
                        Integer.parseInt(values[1].trim()),
                        true
                    );
                    chunk.chests = Integer.parseInt(values[2].trim());
                    chunk.barrels = values.length > 3 ? Integer.parseInt(values[3].trim()) : 0;
                    chunk.shulkers = values.length > 4 ? Integer.parseInt(values[4].trim()) : 0;
                    chunk.enderChests = values.length > 5 ? Integer.parseInt(values[5].trim()) : 0;
                    chunk.furnaces = values.length > 6 ? Integer.parseInt(values[6].trim()) : 0;
                    chunk.dispensersDroppers = values.length > 7 ? Integer.parseInt(values[7].trim()) : 0;
                    chunk.hoppers = values.length > 8 ? Integer.parseInt(values[8].trim()) : 0;
                    chunks.add(chunk);
                }
            } catch (Exception ignored) {
                if (chunks == null) chunks = new ArrayList<>();
            }
        }
    }

    private void saveCsv() {
        try {
            File file = getCsvFile();
            file.getParentFile().mkdirs();
            try (Writer writer = new FileWriter(file)) {
                writer.write("X,Z,Chests,Barrels,Shulkers,EnderChests,Furnaces,DispensersDroppers,Hoppers\n");
                for (Chunk chunk : chunks) chunk.write(writer);
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private void saveJson() {
        try {
            File file = getJsonFile();
            file.getParentFile().mkdirs();
            try (Writer writer = new FileWriter(file)) {
                GSON.toJson(chunks, writer);
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private File getJsonFile() {
        String worldName = mc.isLocalServer() && mc.getSingleplayerServer() != null
            ? mc.getSingleplayerServer().getWorldData().getLevelName()
            : mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "unknown";
        return new File(new File(new File("hackware", "stash-notifier"), worldName), "stashes.json");
    }

    private File getCsvFile() {
        String worldName = mc.isLocalServer() && mc.getSingleplayerServer() != null
            ? mc.getSingleplayerServer().getWorldData().getLevelName()
            : mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "unknown";
        return new File(new File(new File("hackware", "stash-notifier"), worldName), "stashes.csv");
    }

    // ─── Chunk data ──────────────────────────────────────────────

    public static class Chunk {
        public int chunkX, chunkZ;
        public transient int x, z;
        public int chests, barrels, shulkers, enderChests, furnaces, dispensersDroppers, hoppers;

        public Chunk(int chunkX, int chunkZ) {
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            calculatePos();
        }

        public Chunk(int x, int z, boolean worldCoords) {
            if (worldCoords) {
                this.x = x;
                this.z = z;
                this.chunkX = x >> 4;
                this.chunkZ = z >> 4;
            } else {
                this.chunkX = x;
                this.chunkZ = z;
                calculatePos();
            }
        }

        public void calculatePos() {
            x = chunkX * 16 + 8;
            z = chunkZ * 16 + 8;
        }

        public int getTotal() {
            return chests + barrels + shulkers + enderChests + furnaces + dispensersDroppers + hoppers;
        }

        public void write(Writer writer) throws IOException {
            writer.write(x + "," + z + ","
                + chests + "," + barrels + "," + shulkers + ","
                + enderChests + "," + furnaces + "," + dispensersDroppers + ","
                + hoppers + "\n");
        }

        public boolean countsEqual(Chunk c) {
            if (c == null) return false;
            return chests == c.chests && barrels == c.barrels && shulkers == c.shulkers
                && enderChests == c.enderChests && furnaces == c.furnaces
                && dispensersDroppers == c.dispensersDroppers && hoppers == c.hoppers;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            Chunk chunk = (Chunk) o;
            return chunkX == chunk.chunkX && chunkZ == chunk.chunkZ;
        }

        @Override
        public int hashCode() {
            return Objects.hash(chunkX, chunkZ);
        }
    }
}
