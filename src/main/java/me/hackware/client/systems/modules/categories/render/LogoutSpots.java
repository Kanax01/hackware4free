package me.hackware.client.systems.modules.categories.render;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.GameJoinEvent;
import me.hackware.api.event.impl.network.GameLeftEvent;
import me.hackware.api.event.impl.player.PlayerJoinEvent;
import me.hackware.api.event.impl.player.PlayerLeaveEvent;
import me.hackware.api.event.impl.render.Render2DEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.api.util.fakeplayer.GhostPlayerEntity;
import me.hackware.client.render.EspWireframeRenderer;
import me.hackware.client.systems.TotemPopTracker;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.IRC;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.groups.BoxSettings;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3x2fStack;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks player logout positions and renders ghost markers at their last
 * known location. Supports fake-player chams, wireframe, and AABB hitbox modes.
 */
public class LogoutSpots extends Module {

    /* ─── singleton accessor ─── */
    private static LogoutSpots INSTANCE;
    public static LogoutSpots get() { return INSTANCE; }

    public enum Mode { HITBOX, WIREFRAME }

    // ─── Settings ───

    public final EnumSetting<Mode> mode = addSettings(new EnumSetting<>("Mode", "The rendering style of logout ghosts", Mode.WIREFRAME));
    private final BoxSettings box = addSettings(new BoxSettings());
    public final NumberSetting<Integer> range = addSettings(new NumberSetting<>("Range", "Maximum render distance (XZ blocks)", 100).min(1).max(128));
    public final BooleanSetting ignoreNaked = addSettings(new BooleanSetting("Ignore Nakeds", "Skip players wearing no armor", true));
    public final ColorSetting color = addSettings(new ColorSetting("Color", "The color of logout spot rendering", 0xFF5555));
    public final BooleanSetting notify = addSettings(new BooleanSetting("Notify", "Chat messages for logout and rejoin events", true));
    // ─── State ───

    /** Players currently in render distance — keyed by UUID. */
    private final Map<UUID, LogoutEntry> playerCache = new ConcurrentHashMap<>();
    /** Confirmed logout ghosts — keyed by UUID. */
    private final Map<UUID, LogoutEntry> logoutSpots = new ConcurrentHashMap<>();
    /** Players that rejoined and must remain online for 10 ticks before their spot is cleared. */
    private final Map<UUID, Integer> onlineTicks = new ConcurrentHashMap<>();
    /** Timestamp (millis) each cached player was last seen in render distance. */
    private final Map<UUID, Long> lastSeenTime = new ConcurrentHashMap<>();

    /** Max milliseconds since last seen to still count as "in visual range" when they log out. */
    private static final long VISUAL_RANGE_STALENESS_MS = 2_000;

    private static final Minecraft mc = Minecraft.getInstance();

    public LogoutSpots() {
        super("LogoutSpots", "Marks where players logged out", Category.RENDER);
        INSTANCE = this;
    }

    // ═══════════════════════════════════════════════════════════
    //  Lifecycle
    // ═══════════════════════════════════════════════════════════

    @Override
    protected void onEnable() {
        playerCache.clear();
        logoutSpots.clear();
        onlineTicks.clear();
        lastSeenTime.clear();
    }

    @Override
    protected void onDisable() {
        despawnAllGhosts();
        playerCache.clear();
        logoutSpots.clear();
        onlineTicks.clear();
        lastSeenTime.clear();
    }

    // ═══════════════════════════════════════════════════════════
    //  Events
    // ═══════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(TickEvent event) {
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;

        // Update cache for players in render distance.
        // Don't clear first — entries must survive until onPlayerLeave consumes them,
        // otherwise a race between entity removal and the leave event drops the spot.
        long now = System.currentTimeMillis();
        for (AbstractClientPlayer player : level.players()) {
            if (player == mc.player) continue;
            UUID uid = player.getUUID();
            playerCache.put(uid, new LogoutEntry(player, level.dimension()));
            lastSeenTime.put(uid, now);

            // Safety net: if a player is in render distance but still has a
            // logout spot (e.g. IRC spot added before we saw them), start the
            // removal timer.  This catches race conditions between IRC
            // broadcasts, the PlayerJoinEvent grace period, and entity spawns.
            if (logoutSpots.containsKey(uid) && !onlineTicks.containsKey(uid)) {
                onlineTicks.put(uid, 0);
            }
        }

        if (!onlineTicks.isEmpty()) {
            for (Map.Entry<UUID, Integer> entry : new ArrayList<>(onlineTicks.entrySet())) {
                UUID uuid = entry.getKey();
                int ticksOnline = entry.getValue() + 1;

                if (ticksOnline <= 3) {
                    onlineTicks.put(uuid, ticksOnline);
                    continue;
                }

                onlineTicks.remove(uuid);
                LogoutEntry removed = logoutSpots.remove(uuid);
                if (removed == null) continue;

                if (removed.ghost != null) removed.ghost.despawn();

                // Broadcast login over IRC
                IRC irc = IRC.get();
                if (irc != null && irc.isEnabled()) {
                    irc.broadcastLogin(removed.name, removed.uuid.toString());
                }

                if (notify.get()) {
                    info(relationColor(removed.name, removed.uuid) + removed.name
                            + " &7logged back in (&f" + removed.getOfflineDuration() + "&7)");
                }
            }
        }
    }

    @SubscribeEvent
    private void onPlayerLeave(PlayerLeaveEvent event) {
        if (mc.level == null || mc.player == null) return;
        UUID uuid = event.getUuid();
        onlineTicks.remove(uuid);

        // Only create a logout spot if the player was in our render cache
        // AND was actually in visual range recently (not a stale cache entry)
        LogoutEntry cached = playerCache.remove(uuid);
        Long lastSeen = lastSeenTime.remove(uuid);
        if (cached == null) return;
        if (lastSeen == null || System.currentTimeMillis() - lastSeen > VISUAL_RANGE_STALENESS_MS) return;

        // Naked filter
        if (ignoreNaked.get() && !GhostPlayerEntity.hasArmor(cached.equipment)) return;

        cached.markLoggedOut();
        logoutSpots.put(uuid, cached);

        // Broadcast over IRC if within 50k of origin
        if (Math.hypot(cached.pos.x(), cached.pos.z()) < 50_000) {
            IRC irc = IRC.get();
            if (irc != null && irc.isEnabled()) {
                String dim = "overworld";
                if (Level.NETHER.equals(cached.dimension)) dim = "nether";
                else if (Level.END.equals(cached.dimension)) dim = "end";
                irc.broadcastLogout(cached.name, cached.uuid.toString(),
                        cached.pos.x(), cached.pos.y(), cached.pos.z(),
                        cached.yaw, cached.pitch, dim, cached.totemPops,
                        cached.health, 0f, cached.equipment, cached.pose);
            }
        }

        if (notify.get()) {
            info(relationColor(cached.name, cached.uuid) + cached.name + " &7logged out");
        }
    }

    @SubscribeEvent
    private void onPlayerJoin(PlayerJoinEvent event) {
        UUID uuid = event.getUuid();
        if (!logoutSpots.containsKey(uuid)) return;
        onlineTicks.put(uuid, 0);
    }

    @Override
    public java.util.List<String> getSubCommands() {
        return java.util.List.of("resend");
    }

    @Override
    public boolean handleSubCommand(String[] args) {
        if (args.length == 0) return false;
        if (!args[0].equalsIgnoreCase("resend")) return false;

        IRC irc = IRC.get();
        if (irc == null || !irc.isEnabled()) {
            me.hackware.api.util.ChatUtils.send("&8[&c\u26A0&8] &cIRC is not enabled.");
            return true;
        }

        int sent = 0;
        for (LogoutEntry e : logoutSpots.values()) {
            if (Math.hypot(e.pos.x(), e.pos.z()) >= 50_000) continue;
            String dim = "overworld";
            if (Level.NETHER.equals(e.dimension)) dim = "nether";
            else if (Level.END.equals(e.dimension)) dim = "end";
            irc.broadcastLogout(e.name, e.uuid.toString(),
                    e.pos.x(), e.pos.y(), e.pos.z(),
                    e.yaw, e.pitch, dim, e.totemPops,
                    e.health, 0f, e.equipment, e.pose);
            sent++;
        }
        info("&7Rebroadcasted &b" + sent + "&7 logout spot" + (sent == 1 ? "" : "s") + " to IRC.");
        return true;
    }

    @SubscribeEvent
    private void onGameJoin(GameJoinEvent event) {
        playerCache.clear();
        onlineTicks.clear();
        lastSeenTime.clear();

        // Remove our own logout spot if present
        if (mc.player != null) {
            LogoutEntry self = logoutSpots.remove(mc.player.getUUID());
            if (self != null && self.ghost != null) self.ghost.despawn();
        }

        // Rebuild ghost entities for persisted spots (old world refs are stale)
        for (LogoutEntry entry : logoutSpots.values()) {
            if (entry.ghost != null) entry.ghost.despawn();
            if (mc.level != null) {
                entry.ghost = new GhostPlayerEntity(
                        entry.name, entry.uuid, entry.pos,
                        entry.yaw, entry.pitch,
                        entry.health > 0 ? entry.health : 20,
                        entry.pose);
            } else {
                entry.ghost = null;
            }
        }
    }

    @SubscribeEvent
    private void onGameLeft(GameLeftEvent event) {
        despawnAllGhosts();
        // Null out stale ghost refs but keep the spots
        for (LogoutEntry entry : logoutSpots.values()) {
            entry.ghost = null;
        }
        playerCache.clear();
        onlineTicks.clear();
        lastSeenTime.clear();
    }
    // ═══════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (logoutSpots.isEmpty()) return;

        Camera camera = event.getCamera();
        Vec3 camPos = camera.position();
        double maxRangeSq = (double) range.get() * range.get();
        ResourceKey<Level> currentDim = mc.level != null ? mc.level.dimension() : null;

        Mode currentMode = mode.get();
        boolean wireframe = currentMode == Mode.WIREFRAME;
        float partialTick = event.getPartialTick();

        if (wireframe) {
            EspWireframeRenderer.beginFrame(box.lineWidth.get());
        }

        for (LogoutEntry entry : logoutSpots.values()) {
            if (!entry.dimension.equals(currentDim)) continue;
            double distSq = camPos.distanceToSqr(entry.pos);
            if (distSq > maxRangeSq) continue;

            switch (currentMode) {
                case WIREFRAME -> renderWireframe(entry, partialTick);
                case HITBOX -> renderHitbox(entry);
            }
        }

        if (wireframe) {
            EspWireframeRenderer.endFrame();
        }
    }

    @SubscribeEvent
    private void onRender2D(Render2DEvent event) {
        if (logoutSpots.isEmpty() || mc.level == null || mc.player == null) return;

        Nametags nametags = Nametags.get();
        if (nametags != null && nametags.isEnabled()) return;

        Camera camera = mc.gameRenderer.getMainCamera();
        Vec3 camPos = camera.position();
        double maxRangeSq = (double) range.get() * range.get();
        ResourceKey<Level> currentDim = mc.level.dimension();

        GuiGraphics graphics = event.getGraphics();
        Font font = mc.font;

        List<LogoutEntry> sortedSpots = new ArrayList<>(logoutSpots.values());
        sortedSpots.sort((a, b) -> Double.compare(
                b.pos.distanceToSqr(camPos), a.pos.distanceToSqr(camPos)));

        for (LogoutEntry entry : sortedSpots) {
            if (!entry.dimension.equals(currentDim)) continue;
            if (camPos.distanceToSqr(entry.pos) > maxRangeSq) continue;
            renderVanillaFallbackNametag(graphics, font, camera, entry);
        }
    }

    private void renderWireframe(LogoutEntry entry, float partialTick) {
        if (entry.ghost == null) return;
        entry.ghost.syncPositionForRender();

        AABB bb = entry.ghost.getBoundingBox();
        if (!RenderUtils.isInFrustum(bb)) return;

        int c = color.get();
        EspWireframeRenderer.render(entry.ghost, partialTick, c,
                box.boxFillAlpha.get(), box.boxLineAlpha.get());
    }

    private void renderHitbox(LogoutEntry entry) {
        // Prefer the ghost's pose-aware bounding box (crawling, swimming, etc).
        AABB bb;
        if (entry.ghost != null) {
            entry.ghost.syncPositionForRender();
            bb = entry.ghost.getBoundingBox();
        } else {
            double hw = 0.3;
            double h = 1.8;
            bb = new AABB(
                    entry.pos.x - hw, entry.pos.y, entry.pos.z - hw,
                    entry.pos.x + hw, entry.pos.y + h, entry.pos.z + hw);
        }

        if (!RenderUtils.isInFrustum(bb)) return;

        int fill = box.boxFillAlpha.get();
        int line = box.boxLineAlpha.get();
        int c = color.get();

        if (fill > 0) RenderUtils.drawBoxFill(bb, RenderUtils.withAlpha(c, fill));
        if (line > 0) RenderUtils.drawBoxOutline(bb, RenderUtils.withAlpha(c, line), box.lineWidth.get());
    }

    private void renderVanillaFallbackNametag(GuiGraphics graphics, Font font, Camera camera,
                                              LogoutEntry entry) {
        double headY = entry.pos.y + 1.8 + 0.3;
        Vector3f screen = RenderUtils.worldToScreen(entry.pos.x, headY, entry.pos.z, camera);
        if (screen == null) return;

        float scale = vanillaScale(-screen.z);
        String name = entry.name;
        String suffix = " " + entry.getOfflineDuration();

        int nameWidth = font.width(name);
        int suffixWidth = font.width(suffix);
        int totalWidth = nameWidth + suffixWidth;
        int drawX = -totalWidth / 2;
        int drawY = -font.lineHeight - 4;

        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(screen.x, screen.y);
        pose.scale(scale, scale);

        graphics.fill(drawX - 1, drawY - 1, drawX + totalWidth + 1, drawY + font.lineHeight, 0x40000000);

        pose.pushMatrix();
        pose.translate(0, -0.5f);
        graphics.drawString(font, name, drawX, drawY, 0xFFFFFFFF, true);
        graphics.drawString(font, suffix, drawX + nameWidth, drawY, 0xFFFF5555, true);
        pose.popMatrix();

        pose.popMatrix();
    }

    private float vanillaScale(float depth) {
        float halfFov = (float) Math.toRadians(RenderUtils.lastFov * 0.5);
        float tanHalf = (float) Math.tan(halfFov);
        int guiH = mc.getWindow().getGuiScaledHeight();
        return 0.025f * guiH / (2.0f * Math.max(depth, 0.1f) * tanHalf);
    }

    // ═══════════════════════════════════════════════════════════
    //  Helpers
    // ═══════════════════════════════════════════════════════════

    private void despawnAllGhosts() {
        for (LogoutEntry entry : logoutSpots.values()) {
            if (entry.ghost != null) entry.ghost.despawn();
        }
    }

    /** Accessor for other modules (e.g. Nametags) to query logout spots. */
    public Map<UUID, LogoutEntry> getLogoutSpots() {
        return logoutSpots;
    }

    /**
     * Add a logout spot received from an IRC broadcast.
     * If the player is already in our local cache or logout map, the local
     * data takes precedence (we saw them ourselves).
     */
    public void addIrcLogout(String name, UUID uuid, double x, double y, double z,
                             float yaw, float pitch, String dimension,
                             int pops, long timestamp, IRC.PresenceSnapshot ircSnapshot,
                             net.minecraft.world.entity.Pose pose) {
        // Don't overwrite a spot we saw locally
        if (logoutSpots.containsKey(uuid)) return;
        // Don't add if the player is currently in our render distance
        if (playerCache.containsKey(uuid)) return;
        // Don't add our own logout spot
        if (mc.player != null && mc.player.getUUID().equals(uuid)) return;
        // Don't add if the player is currently online (in tab list)
        ClientPacketListener conn = mc.getConnection();
        if (conn != null) {
            PlayerInfo info = conn.getPlayerInfo(uuid);
            if (info != null) return;
        }

        ResourceKey<Level> dim = switch (dimension) {
            case "nether" -> Level.NETHER;
            case "end" -> Level.END;
            default -> Level.OVERWORLD;
        };

        // Only show if same dimension
        if (mc.level != null && !mc.level.dimension().equals(dim)) return;

        LogoutEntry entry = new LogoutEntry(name, uuid, new Vec3(x, y, z), dim,
                yaw, pitch, pose, pops, timestamp, ircSnapshot);
        logoutSpots.put(uuid, entry);

        if (notify.get()) {
            info(relationColor(name, uuid) + name + " &7logged out &8(IRC)");
        }
    }

    /**
     * Called by the IRC module when a login payload is received from a peer.
     * Removes the logout spot for the given player if present.
     */
    public void removeIrcLogin(String name, UUID uuid) {
        LogoutEntry removed = logoutSpots.remove(uuid);
        if (removed == null) return;

        if (removed.ghost != null) removed.ghost.despawn();

        if (notify.get()) {
            info(relationColor(name, uuid) + name + " &7logged back in &8(IRC)");
        }
    }

    private static String relationColor(String name, UUID uuid) {
        RelationsConfig relations = RelationsConfig.get();
        RelationsConfig.RelationEntry entry = uuid != null ? relations.getByUuid(uuid) : null;
        if (entry == null && name != null && !name.isBlank()) entry = relations.get(name);
        if (entry == null) return "&f";

        int rgb = ConfigManager.get().getRelationColor(entry.getType()) & 0xFFFFFF;
        return "&#" + String.format("%06X", rgb);
    }

    // ═══════════════════════════════════════════════════════════
    //  LogoutEntry — snapshot of a player at logout
    // ═══════════════════════════════════════════════════════════

    public static class LogoutEntry {
        public final String name;
        public final UUID uuid;
        public final Vec3 pos;
        public final ResourceKey<Level> dimension;
        public final float health;
        public final int ping;
        public final int totemPops;
        public final ItemStack[] equipment;
        public final float yaw;
        public final float pitch;
        public final net.minecraft.world.entity.Pose pose;
        /** IRC presence snapshot captured at logout time — may be null. */
        public final IRC.PresenceSnapshot ircPresence;
        /** True when this entry was received from an IRC broadcast, not local tracking. */
        public final boolean fromIrc;
        public long logoutTime;
        public GhostPlayerEntity ghost;

        /** Create from an IRC logout broadcast (no live entity available). */
        LogoutEntry(String name, UUID uuid, Vec3 pos, ResourceKey<Level> dimension,
                    float yaw, float pitch, net.minecraft.world.entity.Pose pose,
                    int totemPops, long timestamp,
                    IRC.PresenceSnapshot ircPresence) {
            this.name = name;
            this.uuid = uuid;
            this.pos = pos;
            this.dimension = dimension;
            this.health = ircPresence != null ? ircPresence.totalHealth() : 0;
            this.ping = 0;
            this.totemPops = totemPops;
            this.equipment = ircPresence != null
                    ? ircPresence.getEquipmentStacks()
                    : new ItemStack[] {
                        ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY,
                        ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY
                    };
            this.yaw = yaw;
            this.pitch = pitch;
            this.pose = pose != null ? pose : net.minecraft.world.entity.Pose.STANDING;
            this.ircPresence = ircPresence;
            this.fromIrc = true;
            this.logoutTime = timestamp;

            // Create ghost entity for wireframe rendering
            if (Minecraft.getInstance().level != null) {
                this.ghost = new GhostPlayerEntity(name, uuid, pos, yaw, pitch,
                        this.health > 0 ? this.health : 20, this.pose);
                this.ghost.applyIrcEquipment(ircPresence);
            }
        }

        /** Create from a live player entity. */
        LogoutEntry(Player player, ResourceKey<Level> dimension) {
            this.name = player.getName().getString();
            this.uuid = player.getUUID();
            this.pos = player.position();
            this.dimension = dimension;
            this.health = player.getHealth() + player.getAbsorptionAmount();
            this.ping = getPing(player);
            this.totemPops = TotemPopTracker.get().getPops(player.getUUID());
            this.equipment = GhostPlayerEntity.snapshotEquipment(player);
            this.yaw = player.getYRot();
            this.pitch = player.getXRot();
            this.pose = player.getPose();
            IRC.PresenceSnapshot livePresence = IRC.getPresenceSnapshot(this.name);
            this.ircPresence = livePresence != null ? livePresence : IRC.getLastKnownPresenceSnapshot(this.name);
            this.fromIrc = false;
            this.logoutTime = 0; // not logged out yet

            // Create ghost entity immediately so it's ready when needed
            if (Minecraft.getInstance().level != null) {
                this.ghost = new GhostPlayerEntity(player);
            }
        }

        void markLoggedOut() {
            this.logoutTime = System.currentTimeMillis();
        }

        public String getOfflineDuration() {
            if (logoutTime <= 0) return "00:00";
            long elapsed = System.currentTimeMillis() - logoutTime;
            long totalSec = Math.max(0, elapsed / 1000L);
            long days = totalSec / 86400L;
            long hours = (totalSec % 86400L) / 3600L;
            long minutes = (totalSec % 3600L) / 60L;
            long seconds = totalSec % 60L;
            if (days > 0) return String.format(Locale.US, "%dd %02d:%02d:%02d", days, hours, minutes, seconds);
            return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds);
        }

        private static int getPing(Player player) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.getConnection() == null) return 0;
            var info = mc.getConnection().getPlayerInfo(player.getUUID());
            return info != null ? info.getLatency() : 0;
        }
    }
}
