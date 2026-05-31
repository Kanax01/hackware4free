package me.hackware.client.systems.modules.categories.client;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import javax.naming.NamingEnumeration;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.ChatSendEvent;
import me.hackware.api.event.impl.network.GameJoinEvent;
import me.hackware.api.event.impl.network.GameLeftEvent;
import me.hackware.api.event.impl.render.Render2DEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.render.postprocess.WireframeBloom;
import me.hackware.client.BuildConstants;
import me.hackware.client.HackwareClient;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.metadata.CustomValue;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.render.LogoutSpots;
import me.hackware.client.systems.modules.categories.render.Pings;
import me.hackware.client.systems.modules.categories.utility.Notifier;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import me.hackware.client.systems.modules.settings.StringSetting;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import net.minecraft.world.item.equipment.trim.TrimMaterial;
import net.minecraft.world.item.equipment.trim.TrimPattern;

import org.joml.Matrix3x2fStack;
import org.joml.Vector3f;

/**
 * IRC bridge — connects to the relay server via SSE (GET) and sends
 * health/inventory updates via POST.  Auth is the raw MC access-token
 * in the {@code Authorization} header on every request — exactly like v0.
 * <p>
 * There is <b>no</b> separate authorize / key-exchange step.
 */
public class IRC extends Module {

    /** Display size (px) for the brand icon when blitted into nametags / tab list. */
    public static final int IRC_ICON_SIZE = 8;
    /** Source PNG size served by the brand-icon endpoint. */
    public static final int BRAND_ICON_SOURCE_SIZE = 96;
    private static final String BRAND_ICON_URL_TEMPLATE = "https://auth.hackware.me/static/useragent/%s.png";

    private static final Minecraft mc = Minecraft.getInstance();
    private static final long PRESENCE_STALE_MS = 30_000L;
    private static final long CHANNEL_HOST_CACHE_MS = 10 * 60 * 1000L;
    /** Raw JSON presence strings keyed by lowercase IGN, with receive timestamps. */
    private static final Map<String, PresenceEntry> PRESENCE = new ConcurrentHashMap<>();
    /** Last-known presence snapshots that persist until the player logs back in. */
    private static final Map<String, PresenceSnapshot> LAST_KNOWN_PRESENCE = new ConcurrentHashMap<>();
    private static final Map<String, CachedChannelHost> CHANNEL_HOST_CACHE = new ConcurrentHashMap<>();
    private static final ExecutorService DNS_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "hackware-irc-dns");
        t.setDaemon(true);
        return t;
    });

    /** Timestamped presence cache entry with eagerly-parsed snapshot. */
    private static final class PresenceEntry {
        final String json;
        final long receivedAt;
        final PresenceSnapshot snapshot;
        PresenceEntry(String json, long receivedAt) {
            this.json = json;
            this.receivedAt = receivedAt;
            this.snapshot = parsePresenceSnapshot(json);
        }
    }

    private static final class CachedChannelHost {
        final String host;
        final long expiresAt;
        CachedChannelHost(String host, long expiresAt) {
            this.host = host;
            this.expiresAt = expiresAt;
        }
    }

    public static final class PresenceSnapshot {
        private final float health;
        private final float absorption;
        private final int totems;
        private final int selectedSlot;
        private final Map<Integer, PresenceItemSnapshot> inventory;

        private PresenceSnapshot(float health, float absorption, int totems, int selectedSlot, Map<Integer, PresenceItemSnapshot> inventory) {
            this.health = health;
            this.absorption = absorption;
            this.totems = totems;
            this.selectedSlot = selectedSlot;
            this.inventory = inventory;
        }

        public float health() { return health; }

        public float absorption() { return absorption; }

        public float totalHealth() { return health + absorption; }

        public int totems() { return totems; }

        /**
         * Build a 6-slot equipment array from the IRC inventory data.
         * Layout: [0]=mainhand, [1]=head, [2]=chest, [3]=legs, [4]=feet, [5]=offhand.
         */
        public ItemStack[] getEquipmentStacks() {
            ItemStack[] eq = new ItemStack[6];
            // Mainhand: use the selected hotbar slot
            PresenceItemSnapshot mainhand = inventory.get(selectedSlot);
            eq[0] = mainhand != null ? mainhand.toItemStack() : ItemStack.EMPTY;
            // Armor: head=39, chest=38, legs=37, feet=36
            PresenceItemSnapshot head = inventory.get(39);
            PresenceItemSnapshot chest = inventory.get(38);
            PresenceItemSnapshot legs = inventory.get(37);
            PresenceItemSnapshot feet = inventory.get(36);
            eq[1] = head != null ? head.toItemStack() : ItemStack.EMPTY;
            eq[2] = chest != null ? chest.toItemStack() : ItemStack.EMPTY;
            eq[3] = legs != null ? legs.toItemStack() : ItemStack.EMPTY;
            eq[4] = feet != null ? feet.toItemStack() : ItemStack.EMPTY;
            // Offhand: slot 40
            PresenceItemSnapshot offhand = inventory.get(40);
            eq[5] = offhand != null ? offhand.toItemStack() : ItemStack.EMPTY;
            return eq;
        }

        public int[] getRenderedDurability(int renderIndex, ItemStack renderedStack) {
            PresenceItemSnapshot item = switch (renderIndex) {
                case 0 -> inventory.get(40); // offhand
                case 1 -> inventory.get(39); // head
                case 2 -> inventory.get(38); // chest
                case 3 -> inventory.get(37); // legs
                case 4 -> inventory.get(36); // feet
                case 5 -> findMainhandSnapshot(renderedStack);
                default -> null;
            };

            if (item == null || item.damage == null || item.maxDamage == null) return null;
            return new int[] { item.damage, item.maxDamage };
        }

        public List<PresenceEnchantmentSnapshot> getRenderedEnchantments(int renderIndex, ItemStack renderedStack) {
            PresenceItemSnapshot item = switch (renderIndex) {
                case 0 -> inventory.get(40);
                case 1 -> inventory.get(39);
                case 2 -> inventory.get(38);
                case 3 -> inventory.get(37);
                case 4 -> inventory.get(36);
                case 5 -> findMainhandSnapshot(renderedStack);
                default -> null;
            };

            if (item == null || item.enchantments == null || item.enchantments.isEmpty()) return List.of();
            return item.enchantments;
        }

        private PresenceItemSnapshot findMainhandSnapshot(ItemStack renderedStack) {
            if (renderedStack == null || renderedStack.isEmpty()) return null;

            PresenceItemSnapshot best = null;
            int bestScore = Integer.MIN_VALUE;
            for (Map.Entry<Integer, PresenceItemSnapshot> entry : inventory.entrySet()) {
                int slot = entry.getKey();
                if (slot < 0 || slot > 8) continue;

                PresenceItemSnapshot candidate = entry.getValue();
                int score = candidate.matchScore(renderedStack);
                if (score > bestScore) {
                    bestScore = score;
                    best = candidate;
                }
            }
            return bestScore > 0 ? best : null;
        }
    }

    public static final class PresenceEnchantmentSnapshot {
        private final String id;
        private final int level;

        private PresenceEnchantmentSnapshot(String id, int level) {
            this.id = id;
            this.level = level;
        }

        public String id() { return id; }

        public int level() { return level; }
    }

    private static final class PresenceItemSnapshot {
        final String id;
        final Integer count;
        final Integer damage;
        final Integer maxDamage;
        final String name;
        final List<PresenceEnchantmentSnapshot> enchantments;
        final String trimMaterial;
        final String trimPattern;

        private PresenceItemSnapshot(String id, Integer count, Integer damage, Integer maxDamage, String name, List<PresenceEnchantmentSnapshot> enchantments, String trimMaterial, String trimPattern) {
            this.id = id;
            this.count = count;
            this.damage = damage;
            this.maxDamage = maxDamage;
            this.name = name;
            this.enchantments = enchantments;
            this.trimMaterial = trimMaterial;
            this.trimPattern = trimPattern;
        }

        private int matchScore(ItemStack stack) {
            Identifier itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
            String stackId = itemId != null ? itemId.toString() : "";
            if (!stackId.equals(id)) return Integer.MIN_VALUE;

            int score = 100;
            if (count != null && count == stack.getCount()) score += 10;

            String hoverName = stack.getHoverName().getString();
            if (name != null && !name.isBlank() && name.equals(hoverName)) score += 5;

            if (damage != null && maxDamage != null && stack.getMaxDamage() > 0) {
                score -= Math.abs(damage - stack.getDamageValue());
                if (maxDamage == stack.getMaxDamage()) score += 2;
            }
            return score;
        }

        /** Convert this snapshot to an ItemStack with trim data if available. */
        ItemStack toItemStack() {
            if (id == null || id.isEmpty()) return ItemStack.EMPTY;
            net.minecraft.world.item.Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(id));
            if (item == null) return ItemStack.EMPTY;
            ItemStack stack = new ItemStack(item, count != null ? count : 1);
            if (trimMaterial != null && trimPattern != null && mc.level != null) {
                try {
                    Registry<TrimMaterial> matReg = mc.level.registryAccess().lookupOrThrow(Registries.TRIM_MATERIAL);
                    Registry<TrimPattern> patReg = mc.level.registryAccess().lookupOrThrow(Registries.TRIM_PATTERN);
                    Holder.Reference<TrimMaterial> mat = matReg.get(Identifier.parse(trimMaterial)).orElse(null);
                    Holder.Reference<TrimPattern> pat = patReg.get(Identifier.parse(trimPattern)).orElse(null);
                    if (mat != null && pat != null) {
                        stack.set(DataComponents.TRIM, new ArmorTrim(mat, pat));
                    }
                } catch (Exception ignored) {}
            }
            return stack;
        }
    }

    private static IRC INSTANCE;

    public static IRC get() { return INSTANCE; }

    // ─── Settings ────────────────────────────────────────────────

    private final SettingGroup connection = addSettings(new SettingGroup("Connection", "Configure the IRC relay server connection."));
    private final StringSetting host = connection.addSettings(new StringSetting("Host", "https://irc.hackware.me").description("IRC relay server URL."));

    private final SettingGroup send = connection.addSettings(new SettingGroup("Presence", "Configure presence update sending behavior.").toggleable().defaultValue(true));
    private final NumberSetting<Integer> maxPresenceRate = send.addSettings(new NumberSetting<Integer>("Max Per Second", "Maximum IRC presence updates sent per second.", 2).range(1, 5).step(1));
    private final NumberSetting<Integer> keepaliveDuration = send.addSettings(new NumberSetting<Integer>("Keepalive Duration", "Maximum seconds between presence POST messages when the payload is unchanged.", 15).range(1, 15).step(1));

    private final SettingGroup chatGroup = addSettings(new SettingGroup("Chat", "Send and receive IRC chat messages.").toggleable().defaultValue(true));
    private final StringSetting chatPrefix = chatGroup.addSettings(new StringSetting("Prefix", "!irc ").description("Chat prefix to send a message to the server IRC channel."));
    private final KeybindSetting chatKeybind = chatGroup.addSettings(new KeybindSetting("Keybind", "Press this key to open chat with the IRC prefix pre-filled."));

    private final StringSetting globalPrefix = chatGroup.addSettings(new StringSetting("Global Prefix", "!girc ").description("Chat prefix to send a message to the global IRC channel.").visible(false));

    // ─── Pings settings ──────────────────────────────────────────

    private final SettingGroup pingsGroup = addSettings(new SettingGroup("Pings", "Broadcast location beacons to your team.").toggleable().defaultValue(true));
    private final KeybindSetting pingKeybind = pingsGroup.addSettings(new KeybindSetting("Keybind", "Press to ping your current position to teammates."));
    private final BooleanSetting pingSoundAlert = pingsGroup.addSettings(new BooleanSetting("Sound Alert", "Play sound on ping received.", true));
    private final BooleanSetting pingChatNotify = pingsGroup.addSettings(new BooleanSetting("Chat Notify", "Chat message on ping received.", true));

    // ─── Connection state ────────────────────────────────────────

    public enum ConnectionState { DISCONNECTED, CONNECTED }

    private volatile ConnectionState state = ConnectionState.DISCONNECTED;
    private volatile String activeHost;
    private volatile String activeChannel;
    private volatile long connectedAtMillis;

    // Rate tracking
    private volatile long totalInBytes;
    private volatile long totalOutBytes;
    private volatile long lastRateSampleMillis;
    private volatile long lastInBytes;
    private volatile long lastOutBytes;
    private volatile long inBytesPerSec;
    private volatile long outBytesPerSec;

    // Presence scheduling
    private volatile String lastPresencePayload;
    private volatile long lastPresenceBuildMillis;
    private volatile long lastPresencePostMillis;
    private volatile boolean presencePostInFlight;

    // SSE
    private final AtomicLong sseGeneration = new AtomicLong();
    private volatile HttpURLConnection sseConn;
    private volatile Thread sseThread;

    // Per-peer user agents keyed by authoritativeSender.id (UUID string).
    private static final Map<String, String> PEER_USER_AGENTS = new ConcurrentHashMap<>();
    // Per-peer user agents keyed by lowercase username (for renderer lookups).
    private static final Map<String, String> PEER_USER_AGENTS_BY_NAME = new ConcurrentHashMap<>();
    // Cached brand icon textures keyed by lowercase brand (first segment of UA before '/').
    private static final Map<String, BrandIcon> BRAND_ICONS = new ConcurrentHashMap<>();
    // Most-recently received meta event, consumed by the next data event in the same SSE stream.
    private volatile String pendingMetaUserAgent;
    private volatile String pendingMetaSenderId;
    private volatile String pendingMetaSenderName;

    private static final class BrandIcon {
        final Identifier identifier;
        volatile boolean ready;
        volatile boolean failed;
        BrandIcon(Identifier identifier) { this.identifier = identifier; }
    }

    // ─── Constructor ─────────────────────────────────────────────

    public IRC() {
        super("IRC", "IRC bridge — relay chat over a remote server", Category.CLIENT);
        INSTANCE = this;
    }

    @Override
    public boolean isAlwaysEnabled() {
        return true;
    }

    // ─── Lifecycle ───────────────────────────────────────────────

    @Override
    protected void onEnable() {
        if (!shouldConnectNow()) {
            disconnect();
            return;
        }
        activeHost = getServerUrl();
        activeChannel = getChannelHeaderValue();
        chatInfo("Connecting to " + activeHost + "...");
        startSse();
    }

    @Override
    protected void onDisable() {
        disconnect();
    }

    public void reconnect() {
        disconnect();
        if (!isEnabled() || !shouldConnectNow()) return;
        activeHost = getServerUrl();
        activeChannel = getChannelHeaderValue();
        startSse();
    }

    public void disconnect() {
        disconnectSse();
        state = ConnectionState.DISCONNECTED;
        activeHost = null;
        activeChannel = null;
        connectedAtMillis = 0L;
        totalInBytes = 0L;
        totalOutBytes = 0L;
        lastRateSampleMillis = 0L;
        lastInBytes = 0L;
        lastOutBytes = 0L;
        inBytesPerSec = 0L;
        outBytesPerSec = 0L;
        lastPresencePayload = null;
        lastPresenceBuildMillis = 0L;
        lastPresencePostMillis = 0L;
        presencePostInFlight = false;
        PRESENCE.clear();
        LAST_KNOWN_PRESENCE.clear();
        PEER_USER_AGENTS.clear();
        PEER_USER_AGENTS_BY_NAME.clear();
        pendingMetaUserAgent = null;
        pendingMetaSenderId = null;
        pendingMetaSenderName = null;
    }

    // ─── Public status accessors ─────────────────────────────────

    public ConnectionState getState() { return state; }

    public boolean isRenewing() { return false; }

    public String getStatusText() {
        return switch (state) {
            case CONNECTED -> "Status: Connected";
            default        -> "Status: Disconnected";
        };
    }

    public String getRateText() {
        if (state != ConnectionState.CONNECTED) return "";
        long now = System.currentTimeMillis();
        long uptime = Math.max(0L, now - connectedAtMillis);
        return formatDuration(uptime)
            + " | \u2191 " + formatBytes(outBytesPerSec) + "/s"
            + " | \u2193 " + formatBytes(inBytesPerSec) + "/s";
    }

    // ─── Tick ────────────────────────────────────────────────────

    @SubscribeEvent
    private void onTick(TickEvent event) {
        updateRates();
        handleHostChange();
        maybeBroadcastHealth();
        handleChatKeybind();
        handlePingKeybind();
        Pings.expireOld();
    }

    @SubscribeEvent
    private void onGameJoin(GameJoinEvent event) {
        if (!isEnabled() || !shouldConnectNow()) return;
        reconnect();
    }

    @SubscribeEvent
    private void onGameLeft(GameLeftEvent event) {
        if (!isEnabled()) return;
        disconnect();
    }

    /** Opens the chat screen with the IRC prefix pre-filled when the keybind is pressed. */
    private void handleChatKeybind() {
        if (!chatGroup.get()) return;
        if (!chatKeybind.isBound()) return;
        if (mc.screen != null || mc.getWindow() == null) return;

        boolean down = chatKeybind.isDown(mc.getWindow().handle());
        if (down && !chatKeybind.wasDown()) {
            mc.execute(() -> mc.setScreen(new ChatScreen(chatPrefix.get(), false)));
        }
        chatKeybind.setWasDown(down);
    }

    /** Sends a ping at the player's current position when the keybind is pressed. */
    private void handlePingKeybind() {
        if (!pingsGroup.get()) return;
        if (!pingKeybind.isBound()) return;
        if (mc.screen != null || mc.getWindow() == null || mc.player == null) return;

        boolean down = pingKeybind.isDown(mc.getWindow().handle());
        if (down && !pingKeybind.wasDown()) {
            sendPing(mc.player.getX(), mc.player.getY(), mc.player.getZ());
        }
        pingKeybind.setWasDown(down);
    }

    /** Broadcast a location ping to all connected IRC peers. */
    public void sendPing(double x, double y, double z) {
        if (mc.player == null || mc.level == null) return;

        // Client-side range check — don't send if over 100k in any axis
        if (Math.abs(x) > 100_000 || Math.abs(z) > 100_000) {
            chatInfo(Component.literal("§cPing blocked — position exceeds 100k."));
            return;
        }

        if (state != ConnectionState.CONNECTED) {
            chatInfo(Component.literal("§cIRC not connected — cannot send ping."));
            return;
        }

        String ign = mc.getUser() != null ? mc.getUser().getName() : "player";
        String uuid = mc.getUser() != null && mc.getUser().getProfileId() != null
            ? mc.getUser().getProfileId().toString()
            : "00000000-0000-0000-0000-000000000000";
        String dimension = getPingDimension();

        JsonObject payload = new JsonObject();
        payload.addProperty("type", "ping");
        payload.addProperty("timestamp", System.currentTimeMillis());

        JsonObject player = new JsonObject();
        player.addProperty("name", ign);
        player.addProperty("uuid", uuid);
        payload.add("player", player);

        JsonObject position = new JsonObject();
        position.addProperty("x", x);
        position.addProperty("y", y);
        position.addProperty("z", z);
        position.addProperty("dimension", dimension);
        payload.add("position", position);

        sendAsync(payload.toString());

        // Show locally (no coordinate conversion for own pings)
        Pings.addPing(x, y, z, ign + " (you)", dimension, 10);
        chatInfo(Component.literal("§a§l⚠ §r§aPing sent at §f" + (int) x + " " + (int) y + " " + (int) z));
    }

    private String getPingDimension() {
        if (mc.level == null) return "overworld";
        if (Level.NETHER.equals(mc.level.dimension())) return "nether";
        if (Level.END.equals(mc.level.dimension())) return "end";
        return "overworld";
    }

    // ─── Pings accessors (for renderer) ──────────────────────────

    public boolean isPingsEnabled() { return pingsGroup.get(); }

    // ─── Pings rendering ─────────────────────────────────────────

    private static final Identifier WARNING_TEXTURE =
            Identifier.fromNamespaceAndPath("hackware", "textures/misc/warning.png");
    private static final int WARNING_ICON_SIZE = 32;
    private static final int WARNING_SRC_SIZE = 300;

    private static final double CYL_Y_MIN = -100;
    private static final double CYL_Y_MAX = 350;
    private static final double CYL_RADIUS = 1.2;
    private static final int CYL_SEGMENTS = 24;
    private static final int CYL_VERTICAL_SLICES = 16;

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (mc.player == null || mc.level == null) return;
        if (!pingsGroup.get()) return;
        java.util.List<Pings.PingEntry> pings = Pings.getActivePings();
        if (pings.isEmpty()) return;

        for (Pings.PingEntry ping : pings) {
            float fade = ping.getFade();
            if (fade <= 0) continue;
            renderSolidCylinder(ping.x, ping.z, fade);
        }
    }

    private void renderSolidCylinder(double cx, double cz, float fade) {
        // Translucent light-blue forcefield-like cylinder
        int baseAlpha = (int)(80 * fade);
        int color = (baseAlpha << 24) | 0x55DDFF; // translucent light blue

        // Pulsing shimmer effect
        long time = System.currentTimeMillis();
        float pulse = 0.7f + 0.3f * (float) Math.sin(time * 0.003);
        int pulseAlpha = (int)(baseAlpha * pulse);
        int pulseColor = (pulseAlpha << 24) | 0x66EEFF;

        double yStep = (CYL_Y_MAX - CYL_Y_MIN) / CYL_VERTICAL_SLICES;
        double angleStep = (2 * Math.PI) / CYL_SEGMENTS;

        // Build the solid cylinder as filled quads (vertical strips)
        for (int i = 0; i < CYL_SEGMENTS; i++) {
            double a0 = angleStep * i;
            double a1 = angleStep * (i + 1);

            double x0 = cx + Math.cos(a0) * CYL_RADIUS;
            double z0 = cz + Math.sin(a0) * CYL_RADIUS;
            double x1 = cx + Math.cos(a1) * CYL_RADIUS;
            double z1 = cz + Math.sin(a1) * CYL_RADIUS;

            for (int j = 0; j < CYL_VERTICAL_SLICES; j++) {
                double yBot = CYL_Y_MIN + yStep * j;
                double yTop = CYL_Y_MIN + yStep * (j + 1);

                // Alternate shimmer between strips for forcefield pattern
                int c = ((i + j) % 2 == 0) ? color : pulseColor;

                RenderUtils.emitFillQuad(
                        (float) x0, (float) yBot, (float) z0,
                        (float) x1, (float) yBot, (float) z1,
                        (float) x1, (float) yTop, (float) z1,
                        (float) x0, (float) yTop, (float) z0,
                        c
                );
            }
        }

        // Semi-bloom: flush, then bloom the cylinder
        RenderUtils.flushPendingBatches();
        WireframeBloom.get().begin();

        // Re-draw a brighter version inside the bloom pass
        int bloomAlpha = (int)(40 * fade * pulse);
        int bloomColor = (bloomAlpha << 24) | 0x88EEFF;
        for (int i = 0; i < CYL_SEGMENTS; i++) {
            double a0 = angleStep * i;
            double a1 = angleStep * (i + 1);

            double x0 = cx + Math.cos(a0) * CYL_RADIUS;
            double z0 = cz + Math.sin(a0) * CYL_RADIUS;
            double x1 = cx + Math.cos(a1) * CYL_RADIUS;
            double z1 = cz + Math.sin(a1) * CYL_RADIUS;

            for (int j = 0; j < CYL_VERTICAL_SLICES; j++) {
                double yBot = CYL_Y_MIN + yStep * j;
                double yTop = CYL_Y_MIN + yStep * (j + 1);

                RenderUtils.emitFillQuad(
                        (float) x0, (float) yBot, (float) z0,
                        (float) x1, (float) yBot, (float) z1,
                        (float) x1, (float) yTop, (float) z1,
                        (float) x0, (float) yTop, (float) z0,
                        bloomColor
                );
            }
        }

        RenderUtils.flushPendingBatches();
        WireframeBloom.get().end();
        WireframeBloom.get().requestComposite(6.0f, 0.8f, 2.0f);
    }

    @SubscribeEvent
    private void onRender2D(Render2DEvent event) {
        if (mc.player == null || mc.level == null) return;
        if (!pingsGroup.get()) return;
        java.util.List<Pings.PingEntry> pings = Pings.getActivePings();
        if (pings.isEmpty()) return;

        Camera camera = mc.gameRenderer.getMainCamera();
        if (camera == null) return;
        GuiGraphics graphics = event.getGraphics();
        Matrix3x2fStack pose = graphics.pose();

        for (Pings.PingEntry ping : pings) {
            float fade = ping.getFade();
            if (fade <= 0) continue;

            // Project the midpoint of the cylinder to screen
            double midY = (CYL_Y_MIN + CYL_Y_MAX) / 2.0;
            Vector3f screen = RenderUtils.worldToScreen(ping.x, midY, ping.z, camera);
            if (screen == null) continue;

            float alpha = fade;
            int tint = (((int)(alpha * 255)) << 24) | 0xFFFFFF;

            float iconSize = WARNING_ICON_SIZE;
            float half = iconSize / 2f;

            pose.pushMatrix();
            pose.translate(screen.x - half, screen.y - half);
            graphics.blit(RenderPipelines.GUI_TEXTURED, WARNING_TEXTURE,
                    0, 0, 0f, 0f,
                    WARNING_ICON_SIZE, WARNING_ICON_SIZE,
                    WARNING_SRC_SIZE, WARNING_SRC_SIZE,
                    WARNING_SRC_SIZE, WARNING_SRC_SIZE, tint);
            pose.popMatrix();
        }
    }

    // ─── Chat send ───────────────────────────────────────────────

    @SubscribeEvent
    private void onChatSend(ChatSendEvent event) {
        if (!isEnabled()) return;
        if (!chatGroup.get()) return; // Chat group disabled — bypass send
        String msg = event.getMessage();
        if (msg == null) return;

        // Check global prefix first (may be a substring of the regular prefix)
        String gPfx = globalPrefix.get();
        String cPfx = chatPrefix.get();

        if (gPfx != null && !gPfx.isEmpty() && msg.toLowerCase(Locale.ROOT).startsWith(gPfx.toLowerCase(Locale.ROOT))) {
            event.cancel();
            String payload = msg.substring(gPfx.length()).stripLeading();
            if (payload.isBlank()) {
                chatInfo("Type a message after the global IRC prefix to send it.");
                return;
            }
            sendChatMessage(payload, "__global__");
            return;
        }

        if (cPfx != null && !cPfx.isEmpty() && msg.toLowerCase(Locale.ROOT).startsWith(cPfx.toLowerCase(Locale.ROOT))) {
            event.cancel();
            String payload = msg.substring(cPfx.length()).stripLeading();
            if (payload.isBlank()) {
                chatInfo("Type a message after the IRC prefix to send it.");
                return;
            }
            sendChatMessage(payload, getChannelHeaderValue());
            return;
        }
    }

    private void sendChatMessage(String text, String channelOverride) {
        JsonElement messageComponent = buildChatMessageComponent(text);
        String plainText = extractChatComponentText(messageComponent).trim();
        if (plainText.isBlank()) return;

        String ign = mc.getUser() != null ? mc.getUser().getName() : "player";
        String uuid = mc.getUser() != null && mc.getUser().getProfileId() != null
            ? mc.getUser().getProfileId().toString()
            : "00000000-0000-0000-0000-000000000000";

        JsonObject player = new JsonObject();
        player.addProperty("name", ign);
        player.addProperty("uuid", uuid);

        JsonObject payload = new JsonObject();
        payload.addProperty("type", "message");
        payload.addProperty("timestamp", (int) (System.currentTimeMillis() / 1000L));
        payload.add("message", messageComponent);
        payload.add("player", player);

        Thread t = new Thread(() -> postMessageToChannel(payload.toString(), channelOverride), "IRC-CHAT");
        t.setDaemon(true);
        try { t.setPriority(Thread.MIN_PRIORITY); } catch (Throwable ignored) {}
        t.start();
    }

    private void handleHostChange() {
        if (!isEnabled() || !shouldConnectNow()) {
            disconnect();
            return;
        }

        String desiredHost = getServerUrl();
        String desiredChannel = getChannelHeaderValue();
        boolean hostSame = activeHost != null && activeHost.equals(desiredHost);
        boolean channelSame = activeChannel != null && activeChannel.equals(desiredChannel);

        boolean needsReconnect = !hostSame || !channelSame;
        if (!needsReconnect) {
            Thread t = sseThread;
            if (t == null || !t.isAlive()) {
                needsReconnect = true;
            }
        }
        if (!needsReconnect) return;

        boolean shouldConnect = isEnabled();
        disconnect();
        if (shouldConnect) {
            activeHost = desiredHost;
            activeChannel = desiredChannel;
            startSse();
        }
    }

    private boolean shouldConnectNow() {
        return mc.getCurrentServer() != null && !mc.isLocalServer() && getChannelHeaderValue() != null;
    }

    private void updateRates() {
        long now = System.currentTimeMillis();
        if (now - lastRateSampleMillis < 1000) return;
        long deltaMs = Math.max(1L, now - lastRateSampleMillis);
        long inDelta = totalInBytes - lastInBytes;
        long outDelta = totalOutBytes - lastOutBytes;
        inBytesPerSec = (inDelta * 1000L) / deltaMs;
        outBytesPerSec = (outDelta * 1000L) / deltaMs;
        lastInBytes = totalInBytes;
        lastOutBytes = totalOutBytes;
        lastRateSampleMillis = now;
    }

    // ─── Health / inventory broadcast ────────────────────────────

    private void maybeBroadcastHealth() {
        if (mc.player == null) return;
        if (!send.get() || state != ConnectionState.CONNECTED) return;

        long now = System.currentTimeMillis();
        long minIntervalMs = Math.max(200L, 1000L / Math.max(1, maxPresenceRate.get()));
        if (lastPresenceBuildMillis > 0L && now - lastPresenceBuildMillis < minIntervalMs) return;
        lastPresenceBuildMillis = now;

        JsonObject payload = buildPresence();
        if (payload == null) return;

        String json = payload.toString();
        long keepaliveMs = Math.max(minIntervalMs, keepaliveDuration.get() * 1000L);

        // Always keep our own presence fresh locally so tablist/nametags never go stale
        String ign = mc.getUser() != null ? mc.getUser().getName() : null;
        if (ign != null) {
            PRESENCE.put(ign.toLowerCase(Locale.ROOT), new PresenceEntry(json, now));
        }

        boolean changed = !json.equals(lastPresencePayload);
        boolean neverSent = lastPresencePostMillis <= 0L;
        boolean keepaliveDue = neverSent || now - lastPresencePostMillis >= keepaliveMs;

        if (!changed && !keepaliveDue) return;
        if (presencePostInFlight) return;

        sendPresenceAsync(json);
    }

    private JsonObject buildPresence() {
        JsonObject payload = new JsonObject();
        payload.addProperty("type", "presence");

        JsonObject player = new JsonObject();
        String ign = mc.getUser() != null ? mc.getUser().getName() : "player";
        String uuid = mc.getUser() != null && mc.getUser().getProfileId() != null
            ? mc.getUser().getProfileId().toString()
            : "00000000-0000-0000-0000-000000000000";
        player.addProperty("uuid", uuid);
        player.addProperty("name", ign);
        payload.add("player", player);

        JsonObject attributes = new JsonObject();
        FoodData food = mc.player != null ? mc.player.getFoodData() : null;
        attributes.addProperty("absorption", mc.player != null ? mc.player.getAbsorptionAmount() : 0.0f);
        attributes.addProperty("health", mc.player != null ? mc.player.getHealth() : 0.0f);
        attributes.addProperty("hunger", food != null ? food.getFoodLevel() : 0);
        attributes.addProperty("oxygen", mc.player != null ? Math.max(0, mc.player.getAirSupply()) : 0);
        attributes.addProperty("saturation", food != null ? Math.max(0.0f, food.getSaturationLevel()) : 0.0f);
        payload.add("attributes", attributes);

        if (mc.player != null) {
            payload.addProperty("selectedSlot", mc.player.getInventory().getSelectedSlot());
        }

        JsonArray inventory = new JsonArray();
        if (mc.player != null) {
            for (int slot = 0; slot < mc.player.getInventory().getContainerSize(); slot++) {
                ItemStack stack = mc.player.getInventory().getItem(slot);
                if (stack.isEmpty()) continue;
                JsonObject inventorySlot = new JsonObject();
                inventorySlot.addProperty("slot", slot);
                inventorySlot.add("item", serializePresenceItemStack(stack));
                inventory.add(inventorySlot);
            }
        }
        payload.add("inventory", inventory);
        return payload;
    }

    private JsonObject serializePresenceItemStack(ItemStack stack) {
        JsonObject item = new JsonObject();
        Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        item.addProperty("id", id != null ? id.toString() : "minecraft:air");
        item.addProperty("count", stack.getCount());
        if (stack.getMaxDamage() > 0) {
            item.addProperty("damage", stack.getDamageValue());
            item.addProperty("maxDamage", stack.getMaxDamage());
        }

        String displayName = stack.getHoverName().getString();
        if (displayName != null && !displayName.isBlank()) {
            item.addProperty("name", displayName);
        }

        JsonArray serializedEnchantments = new JsonArray();
        serializeEnchantmentComponent(stack, DataComponents.ENCHANTMENTS, serializedEnchantments);
        serializeEnchantmentComponent(stack, DataComponents.STORED_ENCHANTMENTS, serializedEnchantments);
        if (!serializedEnchantments.isEmpty()) {
            item.add("enchantments", serializedEnchantments);
        }

        ArmorTrim trim = stack.get(DataComponents.TRIM);
        if (trim != null) {
            JsonObject trimObj = new JsonObject();
            trim.material().unwrapKey().ifPresent(k -> trimObj.addProperty("material", k.identifier().toString()));
            trim.pattern().unwrapKey().ifPresent(k -> trimObj.addProperty("pattern", k.identifier().toString()));
            if (trimObj.has("material") && trimObj.has("pattern")) {
                item.add("trim", trimObj);
            }
        }
        return item;
    }

    private static void serializeEnchantmentComponent(ItemStack stack, net.minecraft.core.component.DataComponentType<ItemEnchantments> component, JsonArray out) {
        ItemEnchantments enchantments = stack.getOrDefault(component, ItemEnchantments.EMPTY);
        if (enchantments.isEmpty()) return;
        for (var entry : enchantments.entrySet()) {
            String enchId = entry.getKey().unwrapKey()
                .map(key -> key.identifier().toString())
                .orElse(null);
            if (enchId == null) continue;
            int level = entry.getIntValue();
            JsonObject enchantment = new JsonObject();
            enchantment.addProperty("id", enchId);
            enchantment.addProperty("level", level);
            out.add(enchantment);
        }
    }

    // ─── Async POST (send messages) ──────────────────────────────

    private void sendPresenceAsync(String message) {
        if (state != ConnectionState.CONNECTED || presencePostInFlight) return;
        presencePostInFlight = true;
        Thread t = new Thread(() -> {
            try {
                if (postMessage(message)) {
                    lastPresencePayload = message;
                    lastPresencePostMillis = System.currentTimeMillis();
                }
            } finally {
                presencePostInFlight = false;
            }
        }, "IRC-PRESENCE-POST");
        t.setDaemon(true);
        try { t.setPriority(Thread.MIN_PRIORITY); } catch (Throwable ignored) {}
        t.start();
    }

    private void sendAsync(String message) {
        if (state != ConnectionState.CONNECTED) return;
        Thread t = new Thread(() -> postMessage(message), "IRC-POST");
        t.setDaemon(true);
        try { t.setPriority(Thread.MIN_PRIORITY); } catch (Throwable ignored) {}
        t.start();
    }

    /** Broadcast a pre-built JSON payload to all connected IRC peers. */
    public void broadcastRaw(String jsonPayload) {
        sendAsync(jsonPayload);
    }

    /** Broadcast a logout spot to connected IRC peers. */
    public void broadcastLogout(String name, String uuid, double x, double y, double z,
                                float yaw, float pitch, String dimension, int pops,
                                float health, float absorption, ItemStack[] equipment) {
        broadcastLogout(name, uuid, x, y, z, yaw, pitch, dimension, pops,
                health, absorption, equipment, net.minecraft.world.entity.Pose.STANDING);
    }

    /** Broadcast a logout spot to connected IRC peers, preserving pose. */
    public void broadcastLogout(String name, String uuid, double x, double y, double z,
                                float yaw, float pitch, String dimension, int pops,
                                float health, float absorption, ItemStack[] equipment,
                                net.minecraft.world.entity.Pose pose) {
        JsonObject payload = new JsonObject();
        payload.addProperty("type", "logout");

        JsonObject player = new JsonObject();
        player.addProperty("name", name);
        player.addProperty("uuid", uuid);
        payload.add("player", player);

        JsonObject position = new JsonObject();
        position.addProperty("x", x);
        position.addProperty("y", y);
        position.addProperty("z", z);
        position.addProperty("yaw", yaw);
        position.addProperty("pitch", pitch);
        position.addProperty("dimension", dimension);
        payload.add("position", position);

        payload.addProperty("pose", (pose != null ? pose : net.minecraft.world.entity.Pose.STANDING).name());
        payload.addProperty("pops", pops);
        payload.addProperty("timestamp", System.currentTimeMillis());

        payload.addProperty("health", health);
        payload.addProperty("absorption", absorption);

        // Serialize equipment: [0]=mainhand, [1]=head, [2]=chest, [3]=legs, [4]=feet, [5]=offhand
        // Map to inventory slot indices matching the presence format.
        if (equipment != null) {
            JsonArray inventory = new JsonArray();
            int[] slotMap = {0, 39, 38, 37, 36, 40}; // mainhand→hotbar 0, armor, offhand
            for (int i = 0; i < equipment.length && i < slotMap.length; i++) {
                ItemStack stack = equipment[i];
                if (stack == null || stack.isEmpty()) continue;
                JsonObject slotObj = new JsonObject();
                slotObj.addProperty("slot", slotMap[i]);
                slotObj.add("item", serializePresenceItemStack(stack));
                inventory.add(slotObj);
            }
            payload.add("inventory", inventory);
            payload.addProperty("selectedSlot", 0);
        }

        sendAsync(payload.toString());
    }

    /** Broadcast a death event to connected IRC peers. */
    public void broadcastDeath(String name, String uuid, double x, double y, double z,
                               String dimension, int pops) {
        JsonObject payload = new JsonObject();
        payload.addProperty("type", "death");

        JsonObject player = new JsonObject();
        player.addProperty("name", name);
        player.addProperty("uuid", uuid);
        payload.add("player", player);

        JsonObject position = new JsonObject();
        position.addProperty("x", x);
        position.addProperty("y", y);
        position.addProperty("z", z);
        position.addProperty("dimension", dimension);
        payload.add("position", position);

        payload.addProperty("pops", pops);
        payload.addProperty("timestamp", System.currentTimeMillis());

        sendAsync(payload.toString());
    }

    /** Broadcast a login event (player with a logout spot rejoined) to connected IRC peers. */
    public void broadcastLogin(String name, String uuid) {
        JsonObject payload = new JsonObject();
        payload.addProperty("type", "login");

        JsonObject player = new JsonObject();
        player.addProperty("name", name);
        player.addProperty("uuid", uuid);
        payload.add("player", player);

        payload.addProperty("timestamp", System.currentTimeMillis());

        sendAsync(payload.toString());
    }

    private boolean postMessage(String message) {
        return postMessageToChannel(message, null);
    }

    /**
     * POST a JSON message to the IRC relay.
     * @param message        JSON body
     * @param channelOverride if non-null, use this as the Channel header instead of activeChannel
     */
    private boolean postMessageToChannel(String message, String channelOverride) {
        HttpURLConnection conn = null;
        try {
            URL url = URI.create(getServerUrl() + "/irc").toURL();
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Connection", "close");
            applyIrcHeaders(conn);
            if (channelOverride != null) {
                conn.setRequestProperty("Channel", channelOverride);
            }
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(5000);
            conn.setDoOutput(true);
            try (BufferedWriter w = new BufferedWriter(new OutputStreamWriter(conn.getOutputStream(), StandardCharsets.UTF_8))) {
                w.write(message);
            }
            totalOutBytes += message.getBytes(StandardCharsets.UTF_8).length;
            int status = conn.getResponseCode();
            try (InputStream drain = (status < 400) ? conn.getInputStream() : conn.getErrorStream()) {
                if (drain != null) while (drain.read() != -1) {}
            } catch (IOException ignored) {}
            return status >= 200 && status < 300;
        } catch (IOException e) {
            HackwareClient.LOGGER.debug("IRC postMessage failed", e);
            return false;
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
    }

    // ─── SSE connection (receive) ────────────────────────────────

    private void startSse() {
        long gen = sseGeneration.incrementAndGet();
        stopOldSse();

        Thread t = new Thread(() -> runSse(gen), "IRC-SSE");
        t.setDaemon(true);
        try { t.setPriority(Thread.MIN_PRIORITY); } catch (Throwable ignored) {}
        sseThread = t;
        t.start();
    }

    /** Tear down the current SSE connection/thread without changing the generation. */
    private void stopOldSse() {
        // Capture references before nulling fields — prevents races with new threads
        HttpURLConnection connToClose = sseConn;
        Thread threadToStop = sseThread;
        sseConn = null;
        sseThread = null;

        if (connToClose == null && threadToStop == null) return;

        Thread t = new Thread(() -> {
            if (connToClose != null) {
                try { connToClose.disconnect(); } catch (Throwable ignored) {}
            }
            if (threadToStop != null) {
                threadToStop.interrupt();
            }
        }, "IRC-SSE-Stop");
        t.setDaemon(true);
        try { t.setPriority(Thread.MIN_PRIORITY); } catch (Throwable ignored) {}
        t.start();
    }

    private void disconnectSse() {
        sseGeneration.incrementAndGet(); // causes any running SSE loop to exit
        stopOldSse();
    }

    private void runSse(long generation) {
        try { Thread.currentThread().setPriority(Thread.MIN_PRIORITY); } catch (Throwable ignored) {}
        long backoff = 0;
        while (sseGeneration.get() == generation) {
            if (backoff > 0) {
                try { Thread.sleep(backoff); } catch (InterruptedException ignored) { break; }
            }

            HttpURLConnection conn = null;
            long connectedAt = 0;
            boolean sawData = false;
            try {
                URL url = URI.create(getServerUrl() + "/irc").toURL();
                conn = (HttpURLConnection) url.openConnection();
                sseConn = conn;
                conn.setRequestMethod("GET");
                conn.setRequestProperty("Accept", "text/event-stream");
                conn.setRequestProperty("Cache-Control", "no-cache");
                conn.setRequestProperty("Connection", "keep-alive");
                conn.setRequestProperty("Accept-Encoding", "identity");
                applyIrcHeaders(conn);
                conn.setDoInput(true);
                conn.setConnectTimeout(2500);
                conn.setReadTimeout(0);
                conn.setInstanceFollowRedirects(true);

                int responseCode = conn.getResponseCode();
                if (responseCode < 200 || responseCode >= 300) {
                    InputStream errStream = conn.getErrorStream();
                    if (errStream != null) {
                        String errBody = readFully(errStream).trim();
                        String cleanMsg = errBody.replaceAll("<[^>]*>", "").replaceAll("&nbsp;", " ").trim();
                        if (cleanMsg.length() > 200) cleanMsg = cleanMsg.substring(0, 200) + "...";
                        chatError("SSE HTTP " + responseCode + ": " + cleanMsg);
                    } else {
                        chatError("SSE HTTP " + responseCode);
                    }
                    throw new IOException("HTTP " + responseCode);
                }

                state = ConnectionState.CONNECTED;
                connectedAt = System.currentTimeMillis();
                connectedAtMillis = connectedAt;

                try (InputStream in = conn.getInputStream();
                     BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    StringBuilder data = new StringBuilder();
                    String eventType = null;
                    while (sseGeneration.get() == generation && (line = reader.readLine()) != null) {
                        if (line.isEmpty()) {
                            if (data.length() > 0) {
                                String payload = data.toString().trim();
                                data.setLength(0);
                                String et = eventType;
                                eventType = null;
                                if (!payload.isBlank()) dispatchSseEvent(et, payload);
                            } else {
                                eventType = null;
                            }
                            continue;
                        }
                        if (line.startsWith("event:")) {
                            eventType = line.substring(6).trim();
                            continue;
                        }
                        if (line.startsWith("data:")) {
                            sawData = true;
                            String chunk = line.substring(5).trim();
                            data.append(chunk);
                            totalInBytes += chunk.getBytes(StandardCharsets.UTF_8).length;
                        }
                    }
                }
            } catch (IOException e) {
                if (connectedAt > 0) {
                    long uptime = System.currentTimeMillis() - connectedAt;
                    String reason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    chatError("Disconnected after " + formatDuration(uptime) + " (" + reason + "), reconnecting...");
                }
            } finally {
                if (conn != null) {
                    try { conn.disconnect(); } catch (Throwable ignored) {}
                }
                if (sseConn == conn) sseConn = null;
                state = ConnectionState.DISCONNECTED;
            }

            if (sseGeneration.get() != generation) break;

            if (sawData || connectedAt > 0) {
                backoff = 0;
            } else {
                backoff = backoff <= 0 ? 1000 : Math.min(backoff * 2, 10_000);
            }
        }
    }

    // ─── Common auth headers (v0 style) ──────────────────────────

    private void applyIrcHeaders(HttpURLConnection conn) {
        String accessToken = mc.getUser() != null ? mc.getUser().getAccessToken() : "";
        conn.setRequestProperty("Authorization", accessToken == null ? "" : accessToken);
        conn.setRequestProperty("User-Agent", getUserAgent());
        String multiplayerHost = getMultiplayerHost();
        if (multiplayerHost != null) conn.setRequestProperty("X-IRC-Multiplayer-Server", multiplayerHost);
        String session = getHackwareSession();
        if (session != null && !session.isEmpty()) conn.setRequestProperty("X-Hackware-Session", session);
    }

    private String hackwareSession;

    private String getHackwareSession() {
        if (hackwareSession == null) {
            try {
                CustomValue hackware = FabricLoader.getInstance()
                    .getModContainer("hackware").orElseThrow()
                    .getMetadata().getCustomValue("hackware");
                hackwareSession = hackware.getAsObject().get("session").getAsString();
            } catch (Exception e) {
                hackwareSession = "";
            }
        }
        return hackwareSession;
    }

    private String getMultiplayerHost() {
        if (mc.isLocalServer()) return null;
        ServerData entry = mc.getCurrentServer();
        if (entry != null && entry.ip != null && !entry.ip.isBlank()) {
            String normalizedAddress = normalizeAddress(entry.ip);
            return canonicalizeChannelHost(normalizedAddress, entry.ip);
        }
        return null;
    }

    // ─── Incoming message handling ───────────────────────────────

    private void dispatchSseEvent(String eventType, String payload) {
        if ("meta".equals(eventType)) {
            handleMetaPayload(payload);
            return;
        }
        try {
            displayIncoming(payload);
        } finally {
            consumePendingMeta();
        }
    }

    private void handleMetaPayload(String payload) {
        try {
            JsonElement element = JsonParser.parseString(payload);
            if (!element.isJsonObject()) return;
            JsonObject obj = element.getAsJsonObject();

            String userAgent = obj.has("userAgent") && obj.get("userAgent").isJsonPrimitive()
                ? obj.get("userAgent").getAsString() : null;

            String senderId = null;
            String senderName = null;
            if (obj.has("authoritativeSender") && obj.get("authoritativeSender").isJsonObject()) {
                JsonObject sender = obj.getAsJsonObject("authoritativeSender");
                if (sender.has("id") && sender.get("id").isJsonPrimitive()) {
                    senderId = sender.get("id").getAsString();
                }
                if (sender.has("username") && sender.get("username").isJsonPrimitive()) {
                    senderName = sender.get("username").getAsString();
                }
            }

            pendingMetaUserAgent = userAgent;
            pendingMetaSenderId = senderId;
            pendingMetaSenderName = senderName;
        } catch (Exception ignored) {
        }
    }

    private void consumePendingMeta() {
        String senderId = pendingMetaSenderId;
        String userAgent = pendingMetaUserAgent;
        String senderName = pendingMetaSenderName;
        pendingMetaSenderId = null;
        pendingMetaUserAgent = null;
        pendingMetaSenderName = null;

        if (userAgent == null || userAgent.isBlank()) return;

        if (senderId != null && !senderId.isBlank()) {
            PEER_USER_AGENTS.put(senderId, userAgent);
        }
        if (senderName != null && !senderName.isBlank()) {
            String prev = PEER_USER_AGENTS_BY_NAME.put(senderName.toLowerCase(Locale.ROOT), userAgent);
            if (prev == null || !prev.equals(userAgent)) {
                // Eagerly kick off the brand-icon download so the icon is ready by the time we render.
                String brand = brandOfUserAgent(userAgent);
                if (brand != null) getOrLoadBrandIcon(brand);
            }
        }
    }

    // ─── Brand / user-agent icon resolution ──────────────────────

    /** First slash-delimited segment of a user agent, lowercased. {@code null} if blank. */
    private static String brandOfUserAgent(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) return null;
        int slash = userAgent.indexOf('/');
        String first = slash < 0 ? userAgent : userAgent.substring(0, slash);
        first = first.trim().toLowerCase(Locale.ROOT);
        return first.isEmpty() ? null : first;
    }

    /** Look up the recorded user agent for a player by IGN. {@code null} if none. */
    public static String getPeerUserAgent(String name) {
        if (name == null) return null;
        return PEER_USER_AGENTS_BY_NAME.get(name.toLowerCase(Locale.ROOT));
    }

    /**
     * Resolve (and lazily download) the brand icon Identifier for a player IGN.
     * Returns {@code null} when the player has no recorded brand, the texture is
     * still loading, or the remote endpoint returned 404 / failed.
     */
    public static Identifier getBrandIcon(String name) {
        String userAgent = getPeerUserAgent(name);
        if (userAgent == null) return null;
        String brand = brandOfUserAgent(userAgent);
        if (brand == null) return null;
        BrandIcon icon = getOrLoadBrandIcon(brand);
        return (icon != null && icon.ready && !icon.failed) ? icon.identifier : null;
    }

    private static BrandIcon getOrLoadBrandIcon(String brand) {
        return BRAND_ICONS.computeIfAbsent(brand, IRC::startBrandIconLoad);
    }

    private static BrandIcon startBrandIconLoad(String brand) {
        Identifier id = Identifier.fromNamespaceAndPath("hackware", "dynamic/irc_brand/" + sanitizeBrandForIdentifier(brand));
        BrandIcon icon = new BrandIcon(id);
        Thread t = new Thread(() -> downloadBrandIcon(brand, icon), "IRC-BRAND-ICON");
        t.setDaemon(true);
        try { t.setPriority(Thread.MIN_PRIORITY); } catch (Throwable ignored) {}
        t.start();
        return icon;
    }

    private static String sanitizeBrandForIdentifier(String brand) {
        StringBuilder sb = new StringBuilder(brand.length());
        for (int i = 0; i < brand.length(); i++) {
            char c = brand.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        return sb.length() == 0 ? "unknown" : sb.toString();
    }

    private static void downloadBrandIcon(String brand, BrandIcon icon) {
        HttpURLConnection conn = null;
        try {
            URL url = URI.create(String.format(BRAND_ICON_URL_TEMPLATE, brand)).toURL();
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(10_000);
            conn.setInstanceFollowRedirects(true);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                icon.failed = true;
                return;
            }
            byte[] data;
            try (InputStream is = conn.getInputStream()) {
                data = is.readAllBytes();
            }
            if (data.length == 0) {
                icon.failed = true;
                return;
            }
            NativeImage image = NativeImage.read(new ByteArrayInputStream(data));
            mc.execute(() -> {
                try {
                    mc.getTextureManager().register(icon.identifier, new DynamicTexture(icon.identifier::toString, image));
                    icon.ready = true;
                } catch (Throwable t) {
                    icon.failed = true;
                    try { image.close(); } catch (Throwable ignored) {}
                    HackwareClient.LOGGER.debug("IRC brand icon registration failed for {}", brand, t);
                }
            });
        } catch (Exception e) {
            icon.failed = true;
            HackwareClient.LOGGER.debug("IRC brand icon download failed for {}", brand, e);
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
    }

    private static boolean shouldPrintUnknownPayloads() {
        String v = System.getenv("HACKWARE_IRC_DEBUG_PRINT_UNKNOWN");
        return v != null && !v.isBlank()
            && !v.equalsIgnoreCase("0")
            && !v.equalsIgnoreCase("false");
    }

    private void displayIncoming(String payload) {
        if (payload == null || payload.isBlank()) return;

        try {
            JsonElement element = JsonParser.parseString(payload);
            if (!element.isJsonObject()) {
                if (shouldPrintUnknownPayloads()) chatInfo(element.toString());
                return;
            }

            JsonObject obj = element.getAsJsonObject();
            String type = obj.has("type") ? obj.get("type").getAsString() : null;
            if ("message".equals(type)) {
                handleChatPayload(obj);
                return;
            }
            if ("presence".equals(type)) {
                handleHealthPayload(obj, payload);
                return;
            }
            if ("logout".equals(type)) {
                handleLogoutPayload(obj);
                return;
            }
            if ("death".equals(type)) {
                handleDeathPayload(obj);
                return;
            }
            if ("login".equals(type)) {
                handleLoginPayload(obj);
                return;
            }
            if ("ping".equals(type)) {
                handlePingPayload(obj);
                return;
            }
            if (shouldPrintUnknownPayloads()) chatInfo(obj.toString());
        } catch (Exception ignored) {
        }
    }

    private void handleChatPayload(JsonObject obj) {
        if (!chatGroup.get()) return;
        if (!obj.has("player") || !obj.get("player").isJsonObject()) return;
        if (!obj.has("message")) return;

        JsonObject player = obj.getAsJsonObject("player");
        String authorName = player.has("name") ? player.get("name").getAsString() : "?";
        MutableComponent content = buildRenderedChatComponent(obj.get("message"));
        if (content.getString().isBlank()) return;

        MutableComponent line = Component.empty()
            .append(Component.literal("[").withColor(0xAAAAAA))
            .append(Component.literal(sanitizePlainText(authorName)).withColor(0xAAAAAA))
            .append(Component.literal("] ").withColor(0xAAAAAA))
            .append(content);
        chatInfo(line);
    }

    private void handleHealthPayload(JsonObject obj, String rawJson) {
        if (!obj.has("player") || !obj.get("player").isJsonObject()) return;
        JsonObject player = obj.getAsJsonObject("player");
        String name = player.has("name") ? player.get("name").getAsString() : null;
        if (name == null || name.isBlank()) return;
        // Ignore presence echoes for ourselves — our local client state is always fresher.
        String selfName = mc.getUser() != null ? mc.getUser().getName() : null;
        if (selfName != null && selfName.equalsIgnoreCase(name)) return;
        String key = name.toLowerCase(Locale.ROOT);
        PresenceEntry entry = new PresenceEntry(rawJson, System.currentTimeMillis());
        PRESENCE.put(key, entry);
        if (entry.snapshot != null) LAST_KNOWN_PRESENCE.put(key, entry.snapshot);
    }

    private void handleLogoutPayload(JsonObject obj) {
        if (!obj.has("player") || !obj.get("player").isJsonObject()) return;
        if (!obj.has("position") || !obj.get("position").isJsonObject()) return;

        JsonObject player = obj.getAsJsonObject("player");
        String name = player.has("name") ? player.get("name").getAsString() : null;
        String uuidStr = player.has("uuid") ? player.get("uuid").getAsString() : null;
        if (name == null || name.isBlank() || uuidStr == null) return;

        UUID uuid;
        try {
            uuid = UUID.fromString(uuidStr);
        } catch (IllegalArgumentException e) {
            return;
        }

        JsonObject pos = obj.getAsJsonObject("position");
        double x = pos.has("x") ? pos.get("x").getAsDouble() : 0;
        double y = pos.has("y") ? pos.get("y").getAsDouble() : 0;
        double z = pos.has("z") ? pos.get("z").getAsDouble() : 0;
        float yaw = pos.has("yaw") ? pos.get("yaw").getAsFloat() : 0;
        float pitch = pos.has("pitch") ? pos.get("pitch").getAsFloat() : 0;
        String dimension = pos.has("dimension") ? pos.get("dimension").getAsString() : "overworld";

        int pops = obj.has("pops") ? obj.get("pops").getAsInt() : 0;
        long timestamp = obj.has("timestamp") ? obj.get("timestamp").getAsLong() : System.currentTimeMillis();

        net.minecraft.world.entity.Pose pose = net.minecraft.world.entity.Pose.STANDING;
        if (obj.has("pose")) {
            try {
                pose = net.minecraft.world.entity.Pose.valueOf(obj.get("pose").getAsString());
            } catch (IllegalArgumentException ignored) {}
        }

        PresenceSnapshot ircSnapshot = null;
        if (obj.has("inventory") && obj.get("inventory").isJsonArray()) {
            float health = obj.has("health") ? obj.get("health").getAsFloat() : 0;
            float absorption = obj.has("absorption") ? obj.get("absorption").getAsFloat() : 0;
            int selectedSlot = obj.has("selectedSlot") ? obj.get("selectedSlot").getAsInt() : 0;
            ircSnapshot = parseInventoryToSnapshot(obj.getAsJsonArray("inventory"), health, absorption, selectedSlot);
        }

        LogoutSpots logoutSpots = LogoutSpots.get();
        if (logoutSpots != null && logoutSpots.isEnabled()) {
            logoutSpots.addIrcLogout(name, uuid, x, y, z, yaw, pitch, dimension, pops, timestamp, ircSnapshot, pose);
        }
    }

    private void handleDeathPayload(JsonObject obj) {
        if (!obj.has("player") || !obj.get("player").isJsonObject()) return;

        JsonObject player = obj.getAsJsonObject("player");
        String name = player.has("name") ? player.get("name").getAsString() : null;
        String uuidStr = player.has("uuid") ? player.get("uuid").getAsString() : null;
        if (name == null || name.isBlank() || uuidStr == null) return;

        UUID uuid;
        try {
            uuid = UUID.fromString(uuidStr);
        } catch (IllegalArgumentException e) {
            return;
        }

        int pops = obj.has("pops") ? obj.get("pops").getAsInt() : 0;

        // Clear pop count in the global tracker
        me.hackware.client.systems.TotemPopTracker.get().clearPops(uuid);

        // Dispatch notification through Notifier if enabled
        Notifier notifier = me.hackware.client.systems.modules.ModuleManager.get().getModule(Notifier.class);
        if (notifier != null && notifier.isEnabled()) {
            notifier.handleIrcDeath(name, uuid, pops);
        }
    }

    private void handleLoginPayload(JsonObject obj) {
        if (!obj.has("player") || !obj.get("player").isJsonObject()) return;

        JsonObject player = obj.getAsJsonObject("player");
        String name = player.has("name") ? player.get("name").getAsString() : null;
        String uuidStr = player.has("uuid") ? player.get("uuid").getAsString() : null;
        if (name == null || name.isBlank() || uuidStr == null) return;

        UUID uuid;
        try {
            uuid = UUID.fromString(uuidStr);
        } catch (IllegalArgumentException e) {
            return;
        }

        // Remove the logout spot if present
        LogoutSpots logoutSpots = LogoutSpots.get();
        if (logoutSpots != null && logoutSpots.isEnabled()) {
            logoutSpots.removeIrcLogin(name, uuid);
        }
    }

    private void handlePingPayload(JsonObject obj) {
        if (!pingsGroup.get()) return;
        if (mc.level == null) return;

        String sender = "?";
        if (obj.has("player") && obj.get("player").isJsonObject()) {
            JsonObject player = obj.getAsJsonObject("player");
            if (player.has("name")) sender = player.get("name").getAsString();
        }

        if (!obj.has("position") || !obj.get("position").isJsonObject()) return;
        JsonObject pos = obj.getAsJsonObject("position");
        double x = pos.has("x") ? pos.get("x").getAsDouble() : 0;
        double y = pos.has("y") ? pos.get("y").getAsDouble() : 0;
        double z = pos.has("z") ? pos.get("z").getAsDouble() : 0;
        String sourceDim = pos.has("dimension") ? pos.get("dimension").getAsString() : "overworld";
        String currentDim = getPingDimension();

        // End pings only visible in the End
        if ("end".equals(sourceDim) || "end".equals(currentDim)) {
            if (!sourceDim.equals(currentDim)) return;
        }

        // Dimension coordinate conversion (nether <-> overworld)
        double displayX = x;
        double displayZ = z;
        if ("nether".equals(sourceDim) && "overworld".equals(currentDim)) {
            // Nether coords → Overworld: multiply by 8
            displayX = x * 8;
            displayZ = z * 8;
        } else if ("overworld".equals(sourceDim) && "nether".equals(currentDim)) {
            // Overworld coords → Nether: divide by 8
            displayX = x / 8;
            displayZ = z / 8;
        }

        Pings.addPing(displayX, y, displayZ, sender, sourceDim, 10);

        // Notifications
        if (pingChatNotify.get()) {
            chatInfo(Component.literal("§c§l⚠ §r§cPing from §f" + sender
                + " §cat §f" + (int) displayX + " " + (int) y + " " + (int) displayZ
                + (sourceDim.equals(currentDim) ? "" : " §7(" + sourceDim + ")")));
        }
        if (pingSoundAlert.get() && mc.player != null) {
            mc.player.playSound(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BELL.value(), 1.0f, 1.5f);
        }
    }

    /**
     * Parse an inventory JSON array into a {@link PresenceSnapshot} with zero
     * health/absorption. Used for logout payloads that carry equipment but no
     * health attributes.
     */
    public static PresenceSnapshot parseInventoryToSnapshot(JsonArray inventoryArray) {
        return parseInventoryToSnapshot(inventoryArray, 0, 0, 0);
    }

    public static PresenceSnapshot parseInventoryToSnapshot(JsonArray inventoryArray,
                                                            float health, float absorption,
                                                            int selectedSlot) {
        Map<Integer, PresenceItemSnapshot> inventory = new HashMap<>();
        int totems = 0;
        for (JsonElement el : inventoryArray) {
            if (!el.isJsonObject()) continue;
            JsonObject slot = el.getAsJsonObject();
            int slotIndex = slot.has("slot") ? slot.get("slot").getAsInt() : -1;
            if (!slot.has("item") || !slot.get("item").isJsonObject()) continue;
            JsonObject item = slot.getAsJsonObject("item");
            String id = item.has("id") ? item.get("id").getAsString() : "";
            Integer count = item.has("count") ? item.get("count").getAsInt() : null;
            Integer damage = item.has("damage") ? item.get("damage").getAsInt() : null;
            Integer maxDamage = item.has("maxDamage") ? item.get("maxDamage").getAsInt() : null;
            String itemName = item.has("name") ? item.get("name").getAsString() : null;
            List<PresenceEnchantmentSnapshot> enchantments = List.of();

            if (item.has("enchantments") && item.get("enchantments").isJsonArray()) {
                List<PresenceEnchantmentSnapshot> parsed = new ArrayList<>();
                for (JsonElement enchEl : item.getAsJsonArray("enchantments")) {
                    if (!enchEl.isJsonObject()) continue;
                    JsonObject ench = enchEl.getAsJsonObject();
                    if (!ench.has("id") || !ench.has("level")) continue;
                    parsed.add(new PresenceEnchantmentSnapshot(ench.get("id").getAsString(), ench.get("level").getAsInt()));
                }
                enchantments = parsed;
            }

            String trimMaterial = null;
            String trimPattern = null;
            if (item.has("trim") && item.get("trim").isJsonObject()) {
                JsonObject trimObj = item.getAsJsonObject("trim");
                if (trimObj.has("material")) trimMaterial = trimObj.get("material").getAsString();
                if (trimObj.has("pattern")) trimPattern = trimObj.get("pattern").getAsString();
            }

            if (slotIndex >= 0) {
                inventory.put(slotIndex, new PresenceItemSnapshot(id, count, damage, maxDamage, itemName, enchantments, trimMaterial, trimPattern));
            }
            if ("minecraft:totem_of_undying".equals(id)) totems += count != null ? count : 0;
        }
        return new PresenceSnapshot(health, absorption, totems, selectedSlot, inventory);
    }

    // ─── Presence cache ──────────────────────────────────────────

    /**
     * Return the raw JSON presence string for the given player name,
     * or {@code null} if absent / older than 10 seconds.
     */
    public static String getRawPresence(String name) {
        if (name == null) return null;
        String key = name.toLowerCase(Locale.ROOT);
        PresenceEntry e = PRESENCE.get(key);
        if (e == null) return null;
        if (System.currentTimeMillis() - e.receivedAt > PRESENCE_STALE_MS) {
            PRESENCE.remove(key, e);
            return null;
        }
        return e.json;
    }

    /** Check if any presence exists for the player (non-expired). */
    public static boolean hasPresence(String name) {
        return getRawPresence(name) != null;
    }

    public static PresenceSnapshot getPresenceSnapshot(String name) {
        if (name == null) return null;
        String key = name.toLowerCase(Locale.ROOT);
        PresenceEntry e = PRESENCE.get(key);
        if (e == null) return null;
        if (System.currentTimeMillis() - e.receivedAt > PRESENCE_STALE_MS) {
            PRESENCE.remove(key, e);
            return null;
        }
        return e.snapshot;
    }

    /**
     * Returns the last-known presence snapshot for a player, regardless of
     * staleness. Useful for rendering logout-spot nametags / HUD entries
     * after the live presence has expired.
     */
    public static PresenceSnapshot getLastKnownPresenceSnapshot(String name) {
        if (name == null) return null;
        return LAST_KNOWN_PRESENCE.get(name.toLowerCase(Locale.ROOT));
    }

    /** Remove a player's last-known presence (e.g. when they log back in). */
    public static void clearLastKnownPresence(String name) {
        if (name != null) LAST_KNOWN_PRESENCE.remove(name.toLowerCase(Locale.ROOT));
    }

    private static PresenceSnapshot parsePresenceSnapshot(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) return null;

        try {
            JsonObject obj = JsonParser.parseString(rawJson).getAsJsonObject();
            if (!obj.has("type") || !"presence".equals(obj.get("type").getAsString())) return null;

            float health = 0.0f;
            float absorption = 0.0f;
            Map<Integer, PresenceItemSnapshot> inventory = new HashMap<>();
            if (obj.has("attributes") && obj.get("attributes").isJsonObject()) {
                JsonObject attributes = obj.getAsJsonObject("attributes");
                if (attributes.has("health")) health = attributes.get("health").getAsFloat();
                if (attributes.has("absorption")) absorption = attributes.get("absorption").getAsFloat();
            }

            int totems = 0;
            if (obj.has("inventory") && obj.get("inventory").isJsonArray()) {
                for (JsonElement el : obj.getAsJsonArray("inventory")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject slot = el.getAsJsonObject();
                    int slotIndex = slot.has("slot") ? slot.get("slot").getAsInt() : -1;
                    if (!slot.has("item") || !slot.get("item").isJsonObject()) continue;
                    JsonObject item = slot.getAsJsonObject("item");
                    String id = item.has("id") ? item.get("id").getAsString() : "";
                    Integer count = item.has("count") ? item.get("count").getAsInt() : null;
                    Integer damage = item.has("damage") ? item.get("damage").getAsInt() : null;
                    Integer maxDamage = item.has("maxDamage") ? item.get("maxDamage").getAsInt() : null;
                    String name = item.has("name") ? item.get("name").getAsString() : null;
                    List<PresenceEnchantmentSnapshot> enchantments = List.of();

                    if (item.has("enchantments") && item.get("enchantments").isJsonArray()) {
                        List<PresenceEnchantmentSnapshot> parsedEnchantments = new ArrayList<>();
                        for (JsonElement enchantmentElement : item.getAsJsonArray("enchantments")) {
                            if (!enchantmentElement.isJsonObject()) continue;
                            JsonObject enchantment = enchantmentElement.getAsJsonObject();
                            if (!enchantment.has("id") || !enchantment.has("level")) continue;

                            String enchantmentId = enchantment.get("id").getAsString();
                            int level = enchantment.get("level").getAsInt();
                            parsedEnchantments.add(new PresenceEnchantmentSnapshot(enchantmentId, level));
                        }
                        enchantments = parsedEnchantments;
                    }

                    String trimMaterial = null;
                    String trimPattern = null;
                    if (item.has("trim") && item.get("trim").isJsonObject()) {
                        JsonObject trimObj = item.getAsJsonObject("trim");
                        if (trimObj.has("material")) trimMaterial = trimObj.get("material").getAsString();
                        if (trimObj.has("pattern")) trimPattern = trimObj.get("pattern").getAsString();
                    }

                    if (slotIndex >= 0) {
                        inventory.put(slotIndex, new PresenceItemSnapshot(id, count, damage, maxDamage, name, enchantments, trimMaterial, trimPattern));
                    }

                    if (!"minecraft:totem_of_undying".equals(id)) continue;
                    totems += count != null ? count : 0;
                }
            }

            int selectedSlot = obj.has("selectedSlot") ? obj.get("selectedSlot").getAsInt() : 0;

            return new PresenceSnapshot(health, absorption, totems, selectedSlot, inventory);
        } catch (Exception ignored) {
            return null;
        }
    }

    // ─── Utilities ───────────────────────────────────────────────

    private String getServerUrl() {
        String h = host.get();
        if (h == null || h.isBlank()) return "";
        String trimmed = h.trim();
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            trimmed = "https://" + trimmed;
        }
        if (trimmed.endsWith("/")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        return trimmed;
    }

    // ─── Channel derivation (v0 compatible) ──────────────────────

    private String getChannelHeaderValue() {
        return getChannelSeed();
    }

    private String getChannelSeed() {
        String launcherSeed = firstNonBlank(
            System.getProperty("hackware.server.id"),
            System.getProperty("hackware.serverId"),
            System.getenv("HACKWARE_SERVER_ID"),
            System.getenv("HACKWARE_SERVERID")
        );
        if (launcherSeed != null) return "launcher:" + launcherSeed;

        if (mc.isLocalServer()) return "singleplayer";

        ServerData entry = mc.getCurrentServer();
        if (entry != null && entry.ip != null && !entry.ip.isBlank()) {
            String normalizedAddress = normalizeAddress(entry.ip);
            String canonicalAddress = canonicalizeChannelHost(normalizedAddress, entry.ip);
            if (canonicalAddress == null) return null; // SRV lookup still pending
            return "address:" + canonicalAddress;
        }

        return "global";
    }

    private String normalizeAddress(String address) {
        String value = address.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) return "unknown";

        int slash = value.indexOf('/');
        if (slash >= 0) value = value.substring(0, slash);

        if (value.startsWith("[")) {
            int end = value.indexOf(']');
            if (end > 0) return value.substring(0, end + 1);
        }

        int colon = value.lastIndexOf(':');
        if (colon > 0) value = value.substring(0, colon);

        while (value.endsWith(".")) value = value.substring(0, value.length() - 1);
        return value.isEmpty() ? "unknown" : value;
    }

    private String canonicalizeChannelHost(String normalizedHost, String originalAddress) {
        if (normalizedHost == null || normalizedHost.isBlank()) return "unknown";
        if ("unknown".equals(normalizedHost)) return normalizedHost;
        if (isIpLiteral(normalizedHost)) return normalizedHost;
        if (hasExplicitPort(originalAddress)) return normalizedHost;

        long now = System.currentTimeMillis();
        CachedChannelHost cached = CHANNEL_HOST_CACHE.get(normalizedHost);
        if (cached != null) {
            // null host means lookup is still in-flight
            if (cached.host == null) {
                if (cached.expiresAt > now) return null;
            } else {
                if (cached.expiresAt > now) return cached.host;

                // Keep using the last resolved host while refreshing in the background.
                CHANNEL_HOST_CACHE.put(normalizedHost, new CachedChannelHost(cached.host, now + CHANNEL_HOST_CACHE_MS));
                refreshCanonicalChannelHost(normalizedHost);
                return cached.host;
            }
        }

        // Mark as pending (null host) so callers know the lookup isn't done yet
        CHANNEL_HOST_CACHE.put(normalizedHost, new CachedChannelHost(null, now + CHANNEL_HOST_CACHE_MS));
        refreshCanonicalChannelHost(normalizedHost);

        return null;
    }

    private void refreshCanonicalChannelHost(String normalizedHost) {
        final String hostCopy = normalizedHost;
        CompletableFuture.runAsync(() -> {
            String resolved = resolveMinecraftSrvTarget(hostCopy);
            String canonical = (resolved == null || resolved.isBlank()) ? hostCopy : resolved;
            canonical = canonical.toLowerCase(Locale.ROOT);
            while (canonical.endsWith(".")) canonical = canonical.substring(0, canonical.length() - 1);
            if (canonical.isBlank()) canonical = hostCopy;
            CHANNEL_HOST_CACHE.put(hostCopy, new CachedChannelHost(canonical, System.currentTimeMillis() + CHANNEL_HOST_CACHE_MS));
        }, DNS_EXECUTOR);
    }

    private boolean hasExplicitPort(String address) {
        if (address == null) return false;
        String value = address.trim();
        if (value.isEmpty()) return false;

        int slash = value.indexOf('/');
        if (slash >= 0) value = value.substring(0, slash);

        if (value.startsWith("[")) {
            int end = value.indexOf(']');
            if (end < 0) return false;
            return end + 1 < value.length() && value.charAt(end + 1) == ':';
        }

        int colon = value.lastIndexOf(':');
        if (colon <= 0) return false;
        if (value.indexOf(':') != colon) return false;
        for (int i = colon + 1; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) return false;
        }
        return colon + 1 < value.length();
    }

    private boolean isIpLiteral(String host) {
        if (host == null || host.isBlank()) return false;
        if (host.startsWith("[") && host.endsWith("]")) return true;
        if (host.chars().filter(ch -> ch == '.').count() == 3) {
            for (int i = 0; i < host.length(); i++) {
                char c = host.charAt(i);
                if (!(Character.isDigit(c) || c == '.')) return false;
            }
            return true;
        }
        return host.indexOf(':') >= 0;
    }

    private String resolveMinecraftSrvTarget(String host) {
        DirContext context = null;
        try {
            Hashtable<String, String> env = new Hashtable<>();
            env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
            env.put("java.naming.provider.url", "dns:");

            context = new InitialDirContext(env);
            Attributes attrs = context.getAttributes("_minecraft._tcp." + host, new String[] { "SRV" });
            Attribute srv = attrs.get("SRV");
            if (srv == null || srv.size() == 0) return null;

            String bestTarget = null;
            int bestPriority = Integer.MAX_VALUE;
            int bestWeight = Integer.MIN_VALUE;

            NamingEnumeration<?> records = srv.getAll();
            while (records.hasMore()) {
                Object raw = records.next();
                if (!(raw instanceof String line)) continue;

                String[] parts = line.trim().split("\\s+");
                if (parts.length < 4) continue;

                int priority;
                int weight;
                try {
                    priority = Integer.parseInt(parts[0]);
                    weight = Integer.parseInt(parts[1]);
                } catch (NumberFormatException ignored) {
                    continue;
                }

                String target = parts[3].toLowerCase(Locale.ROOT);
                while (target.endsWith(".")) target = target.substring(0, target.length() - 1);
                if (target.isBlank()) continue;

                boolean better = priority < bestPriority || (priority == bestPriority && weight > bestWeight);
                if (better) {
                    bestPriority = priority;
                    bestWeight = weight;
                    bestTarget = target;
                }
            }

            return bestTarget;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (context != null) {
                try { context.close(); } catch (Exception ignored) { }
            }
        }
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null) {
                String trimmed = value.trim();
                if (!trimmed.isEmpty()) return trimmed;
            }
        }
        return null;
    }


    private String getUserAgent() {
        return "hackware/" + BuildConstants.MOD_VERSION + "+" + BuildConstants.GIT_FULL_HASH;
    }

    private String readFully(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
        }
        totalInBytes += sb.toString().getBytes(StandardCharsets.UTF_8).length;
        return sb.toString();
    }

    private static JsonElement buildChatMessageComponent(String input) {
        if (input == null || input.isEmpty()) {
            JsonObject empty = new JsonObject();
            empty.addProperty("text", "");
            return empty;
        }

        JsonArray segments = new JsonArray();
        JsonObject style = new JsonObject();
        StringBuilder buffer = new StringBuilder();

        int i = 0;
        while (i < input.length()) {
            char c = input.charAt(i);
            if (c == '&' && i + 1 < input.length()) {
                char next = input.charAt(i + 1);

                if (next == '#' && i + 8 <= input.length()) {
                    String hex = input.substring(i + 2, i + 8);
                    if (isValidHex(hex)) {
                        flushChatSegment(segments, buffer, style);
                        style = new JsonObject();
                        style.addProperty("color", "#" + hex.toLowerCase(Locale.ROOT));
                        i += 8;
                        continue;
                    }
                }

                String namedColor = mapLegacyColor(next);
                if (namedColor != null) {
                    flushChatSegment(segments, buffer, style);
                    style = new JsonObject();
                    style.addProperty("color", namedColor);
                    i += 2;
                    continue;
                }

                if (next == 'r' || next == 'R') {
                    flushChatSegment(segments, buffer, style);
                    style = new JsonObject();
                    i += 2;
                    continue;
                }

                String formatKey = mapFormatKey(next);
                if (formatKey != null) {
                    flushChatSegment(segments, buffer, style);
                    style.addProperty(formatKey, true);
                    i += 2;
                    continue;
                }
            }

            if (c >= 32 && c != 127) {
                buffer.append(c);
            }
            i++;
        }

        flushChatSegment(segments, buffer, style);

        if (segments.isEmpty()) {
            JsonObject empty = new JsonObject();
            empty.addProperty("text", "");
            return empty;
        }
        if (segments.size() == 1) {
            return segments.get(0).getAsJsonObject();
        }
        return segments;
    }

    private static void flushChatSegment(JsonArray segments, StringBuilder buffer, JsonObject style) {
        if (buffer.isEmpty()) return;
        JsonObject segment = new JsonObject();
        segment.addProperty("text", buffer.toString());
        for (Map.Entry<String, JsonElement> entry : style.entrySet()) {
            segment.add(entry.getKey(), entry.getValue().deepCopy());
        }
        segments.add(segment);
        buffer.setLength(0);
    }

    private static String mapLegacyColor(char code) {
        return switch (Character.toLowerCase(code)) {
            case '0' -> "black";
            case '1' -> "dark_blue";
            case '2' -> "dark_green";
            case '3' -> "dark_aqua";
            case '4' -> "dark_red";
            case '5' -> "dark_purple";
            case '6' -> "gold";
            case '7' -> "gray";
            case '8' -> "dark_gray";
            case '9' -> "blue";
            case 'a' -> "green";
            case 'b' -> "aqua";
            case 'c' -> "red";
            case 'd' -> "light_purple";
            case 'e' -> "yellow";
            case 'f' -> "white";
            default -> null;
        };
    }

    private static String mapFormatKey(char code) {
        return switch (Character.toLowerCase(code)) {
            case 'l' -> "bold";
            case 'o' -> "italic";
            case 'n' -> "underlined";
            case 'm' -> "strikethrough";
            case 'k' -> "obfuscated";
            default -> null;
        };
    }

    private static boolean isValidHex(String s) {
        if (s == null || s.length() != 6) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F'))) {
                return false;
            }
        }
        return true;
    }

    private static MutableComponent buildRenderedChatComponent(JsonElement element) {
        if (element == null || element.isJsonNull()) return Component.empty();

        if (element.isJsonPrimitive()) {
            if (!element.getAsJsonPrimitive().isString()) return Component.empty();
            return Component.literal(element.getAsString());
        }

        if (element.isJsonArray()) {
            MutableComponent result = Component.empty();
            for (JsonElement child : element.getAsJsonArray()) {
                result.append(buildRenderedChatComponent(child));
            }
            return result;
        }

        if (!element.isJsonObject()) return Component.empty();

        JsonObject obj = element.getAsJsonObject();
        MutableComponent result = Component.empty();

        if (obj.has("text") && obj.get("text").isJsonPrimitive()) {
            result.append(Component.literal(obj.get("text").getAsString()));
        } else if (obj.has("fallback") && obj.get("fallback").isJsonPrimitive()) {
            result.append(Component.literal(obj.get("fallback").getAsString()));
        } else if (obj.has("translate") && obj.get("translate").isJsonPrimitive()) {
            result.append(Component.literal(obj.get("translate").getAsString()));
        } else if (obj.has("keybind") && obj.get("keybind").isJsonPrimitive()) {
            result.append(Component.literal(obj.get("keybind").getAsString()));
        } else if (obj.has("selector") && obj.get("selector").isJsonPrimitive()) {
            result.append(Component.literal(obj.get("selector").getAsString()));
        } else if (obj.has("nbt") && obj.get("nbt").isJsonPrimitive()) {
            result.append(Component.literal(obj.get("nbt").getAsString()));
        } else if (obj.has("score") && obj.get("score").isJsonObject()) {
            JsonObject score = obj.getAsJsonObject("score");
            if (score.has("name") && score.get("name").isJsonPrimitive()) {
                result.append(Component.literal(score.get("name").getAsString()));
            }
        } else if (obj.has("sprite") && obj.get("sprite").isJsonPrimitive()) {
            result.append(Component.literal(obj.get("sprite").getAsString()));
        }

        if (obj.has("with") && obj.get("with").isJsonArray()) {
            for (JsonElement child : obj.getAsJsonArray("with")) {
                result.append(buildRenderedChatComponent(child));
            }
        }

        if (obj.has("separator")) {
            result.append(buildRenderedChatComponent(obj.get("separator")));
        }

        if (obj.has("extra") && obj.get("extra").isJsonArray()) {
            for (JsonElement child : obj.getAsJsonArray("extra")) {
                result.append(buildRenderedChatComponent(child));
            }
        }

        Style style = Style.EMPTY;
        TextColor color = getSchemaColor(obj);
        if (color != null) style = style.withColor(color);
        if (getBoolean(obj, "bold")) style = style.withBold(true);
        if (getBoolean(obj, "italic")) style = style.withItalic(true);
        if (getBoolean(obj, "underlined")) style = style.withUnderlined(true);
        if (getBoolean(obj, "strikethrough")) style = style.withStrikethrough(true);
        if (getBoolean(obj, "obfuscated")) style = style.withObfuscated(true);
        if (obj.has("insertion") && obj.get("insertion").isJsonPrimitive()) {
            style = style.withInsertion(obj.get("insertion").getAsString());
        }
        return result.withStyle(style);
    }

    private static boolean getBoolean(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() && obj.get(key).getAsBoolean();
    }

    private static TextColor getSchemaColor(JsonObject obj) {
        if (!obj.has("color") || !obj.get("color").isJsonPrimitive()) return null;

        String color = obj.get("color").getAsString();
        if (color == null || color.isBlank()) return null;
        if (color.startsWith("#")) {
            String hex = color.substring(1);
            if (isValidHex(hex)) {
                return TextColor.fromRgb(Integer.parseInt(hex, 16));
            }
            return null;
        }

        Integer rgb = switch (color.toLowerCase(Locale.ROOT)) {
            case "black" -> 0x000000;
            case "dark_blue" -> 0x0000AA;
            case "dark_green" -> 0x00AA00;
            case "dark_aqua" -> 0x00AAAA;
            case "dark_red" -> 0xAA0000;
            case "dark_purple" -> 0xAA00AA;
            case "gold" -> 0xFFAA00;
            case "gray" -> 0xAAAAAA;
            case "dark_gray" -> 0x555555;
            case "blue" -> 0x5555FF;
            case "green" -> 0x55FF55;
            case "aqua" -> 0x55FFFF;
            case "red" -> 0xFF5555;
            case "light_purple" -> 0xFF55FF;
            case "yellow" -> 0xFFFF55;
            case "white" -> 0xFFFFFF;
            default -> null;
        };
        return rgb != null ? TextColor.fromRgb(rgb) : null;
    }

    private static String extractChatComponentText(JsonElement element) {
        if (element == null || element.isJsonNull()) return "";

        if (element.isJsonPrimitive()) {
            return element.getAsJsonPrimitive().isString() ? element.getAsString() : String.valueOf(element);
        }

        if (element.isJsonArray()) {
            StringBuilder out = new StringBuilder();
            for (JsonElement child : element.getAsJsonArray()) {
                out.append(extractChatComponentText(child));
            }
            return out.toString();
        }

        if (!element.isJsonObject()) return "";

        JsonObject obj = element.getAsJsonObject();
        StringBuilder out = new StringBuilder();

        if (obj.has("text") && obj.get("text").isJsonPrimitive()) {
            out.append(obj.get("text").getAsString());
        } else if (obj.has("fallback") && obj.get("fallback").isJsonPrimitive()) {
            out.append(obj.get("fallback").getAsString());
        } else if (obj.has("translate") && obj.get("translate").isJsonPrimitive()) {
            out.append(obj.get("translate").getAsString());
        } else if (obj.has("keybind") && obj.get("keybind").isJsonPrimitive()) {
            out.append(obj.get("keybind").getAsString());
        } else if (obj.has("selector") && obj.get("selector").isJsonPrimitive()) {
            out.append(obj.get("selector").getAsString());
        } else if (obj.has("nbt") && obj.get("nbt").isJsonPrimitive()) {
            out.append(obj.get("nbt").getAsString());
        } else if (obj.has("score") && obj.get("score").isJsonObject()) {
            JsonObject score = obj.getAsJsonObject("score");
            if (score.has("name") && score.get("name").isJsonPrimitive()) {
                out.append(score.get("name").getAsString());
            }
        } else if (obj.has("sprite") && obj.get("sprite").isJsonPrimitive()) {
            out.append(obj.get("sprite").getAsString());
        }

        if (obj.has("with") && obj.get("with").isJsonArray()) {
            for (JsonElement child : obj.getAsJsonArray("with")) {
                out.append(extractChatComponentText(child));
            }
        }

        if (obj.has("separator")) {
            out.append(extractChatComponentText(obj.get("separator")));
        }

        if (obj.has("extra") && obj.get("extra").isJsonArray()) {
            for (JsonElement child : obj.getAsJsonArray("extra")) {
                out.append(extractChatComponentText(child));
            }
        }

        return out.toString();
    }

    /** Strip §-codes (and &-codes) and control chars — for outgoing plain-text payloads. */
    private static String sanitizePlainText(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u00A7' || c == '&') {
                // Skip the formatting character that follows
                if (i + 1 < s.length()) i++;
                continue;
            }
            if (c >= 32 && c != 127) out.append(c);
        }
        return out.toString();
    }

    private static String formatDuration(long ms) {
        long seconds = ms / 1000;
        long minutes = seconds / 60;
        long hours = minutes / 60;
        seconds %= 60;
        minutes %= 60;
        if (hours > 0) return hours + "h " + minutes + "m";
        if (minutes > 0) return minutes + "m " + seconds + "s";
        return seconds + "s";
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kib = bytes / 1024.0;
        if (kib < 1024) return String.format("%.1f KiB", kib);
        double mib = kib / 1024.0;
        if (mib < 1024) return String.format("%.1f MiB", mib);
        double gib = mib / 1024.0;
        return String.format("%.1f GiB", gib);
    }

    // ─── Chat feedback ───────────────────────────────────────────

    private static final String PREFIX = "\u00A77[\u00A7bIRC\u00A77] \u00A7r";

    private void chatInfo(String msg) {
        mc.execute(() -> {
            if (mc.player != null) {
                mc.player.displayClientMessage(Component.literal(PREFIX + msg), false);
            }
        });
    }

    private void chatInfo(Component msg) {
        mc.execute(() -> {
            if (mc.player != null) {
                MutableComponent line = Component.empty()
                    .append(Component.literal("[").withColor(0xAAAAAA))
                    .append(Component.literal("IRC").withColor(0x55FFFF))
                    .append(Component.literal("] ").withColor(0xAAAAAA))
                    .append(msg);
                mc.player.displayClientMessage(line, false);
            }
        });
    }

    private void chatError(String msg) {
        mc.execute(() -> {
            if (mc.player != null) {
                mc.player.displayClientMessage(Component.literal(PREFIX + "\u00A7c" + msg), false);
            }
        });
    }
}
