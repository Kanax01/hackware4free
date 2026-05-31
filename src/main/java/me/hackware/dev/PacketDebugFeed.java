package me.hackware.dev;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.client.BuildConstants;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.fabricmc.loader.api.FabricLoader;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Singleton ring buffer capturing all network packets for the Debug tab's live feed.
 * Only active in dev builds. Captures both sent and received packets with timestamps
 * and field-level detail for the Wireshark-like inspector.
 */
public final class PacketDebugFeed {

    private static final PacketDebugFeed INSTANCE = new PacketDebugFeed();
    public static PacketDebugFeed get() { return INSTANCE; }

    private PacketDebugFeed() {}

    // ─── Config ───
    private static final int RING_SIZE = 16384;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    // ─── Ring buffer (main-thread reads, netty writes via CAS queue) ───
    private final PacketEntry[] ring = new PacketEntry[RING_SIZE];
    private int writePos = 0;
    private int totalCount = 0;

    // ─── Netty→main queue ───
    private final ConcurrentLinkedQueue<PacketEntry> incoming = new ConcurrentLinkedQueue<>();

    // ─── Packet stats ───
    private final Map<String, int[]> packetCounts = new LinkedHashMap<>();
    private int totalSent = 0;
    private int totalReceived = 0;

    // ─── Rate tracking ───
    private long lastRateCalcMs = 0;
    private int sentSinceLastCalc = 0;
    private int recvSinceLastCalc = 0;
    private int sendRate = 0;
    private int recvRate = 0;

    // ─── Remapping ───
    private static final boolean NEEDS_REMAP;
    private static final Map<String, String> CLASS_MAP = new HashMap<>();
    private static final Map<String, String> SIMPLE_CLASS_MAP = new HashMap<>();

    static {
        NEEDS_REMAP = !"named".equals(FabricLoader.getInstance().getMappingResolver().getCurrentRuntimeNamespace());
        if (BuildConstants.DEV_BUILD) {
            try (var is = PacketDebugFeed.class.getResourceAsStream("/assets/hackware/intermediary-to-named.map")) {
                if (is != null) {
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(is))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            if (line.startsWith("C ")) {
                                int eq = line.indexOf('=', 2);
                                if (eq > 2) {
                                    String intermediary = line.substring(2, eq);
                                    String named = line.substring(eq + 1);
                                    CLASS_MAP.put(intermediary, named);
                                    int lastSlash = intermediary.lastIndexOf('/');
                                    String simple = lastSlash >= 0 ? intermediary.substring(lastSlash + 1) : intermediary;
                                    if (simple.startsWith("class_")) {
                                        SIMPLE_CLASS_MAP.put(simple, named);
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (IOException ignored) {}
        }
    }

    // ─── Init ───

    public void init() {
        if (!BuildConstants.DEV_BUILD) return;
        EventBus.get().register(this);
    }

    // ─── Event ───

    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        Packet<?> pkt = event.getPacket();
        if (pkt == null) return;
        String name = remapClassName(pkt.getClass());
        boolean send = event.isSend();
        List<String> details = extractPacketDetails(pkt);
        String category = categorizePacket(name, send);
        incoming.offer(new PacketEntry(name, send, System.currentTimeMillis(), details, category));
    }

    @SubscribeEvent
    private void onTick(TickEvent event) {
        drain();
    }

    // ─── Drain (call from render thread or tick) ───

    public void drain() {
        PacketEntry entry;
        while ((entry = incoming.poll()) != null) {
            ring[writePos] = entry;
            writePos = (writePos + 1) % RING_SIZE;
            totalCount++;

            if (entry.send) { totalSent++; sentSinceLastCalc++; }
            else { totalReceived++; recvSinceLastCalc++; }
            packetCounts.computeIfAbsent(entry.name, k -> new int[2]);
            int[] counts = packetCounts.get(entry.name);
            if (entry.send) counts[0]++;
            else counts[1]++;
        }

        long now = System.currentTimeMillis();
        if (now - lastRateCalcMs >= 1000) {
            sendRate = sentSinceLastCalc;
            recvRate = recvSinceLastCalc;
            sentSinceLastCalc = 0;
            recvSinceLastCalc = 0;
            lastRateCalcMs = now;
        }
    }

    // ─── Accessors ───

    public List<PacketEntry> getEntries() {
        int count = Math.min(totalCount, RING_SIZE);
        List<PacketEntry> result = new ArrayList<>(count);
        int start = totalCount >= RING_SIZE ? writePos : 0;
        for (int i = 0; i < count; i++) {
            PacketEntry e = ring[(start + i) % RING_SIZE];
            if (e != null) result.add(e);
        }
        return result;
    }

    public List<PacketEntry> getRecentEntries(int max) {
        int count = Math.min(Math.min(totalCount, RING_SIZE), max);
        List<PacketEntry> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int idx = (writePos - 1 - i + RING_SIZE) % RING_SIZE;
            PacketEntry e = ring[idx];
            if (e != null) result.add(e);
        }
        return result;
    }

    public int getTotalSent() { return totalSent; }
    public int getTotalReceived() { return totalReceived; }
    public int getQueueSize() { return incoming.size(); }
    public int getSendRate() { return sendRate; }
    public int getRecvRate() { return recvRate; }
    public Map<String, int[]> getPacketCounts() { return Collections.unmodifiableMap(packetCounts); }

    public void clear() {
        Arrays.fill(ring, null);
        writePos = 0;
        totalCount = 0;
        totalSent = 0;
        totalReceived = 0;
        packetCounts.clear();
        incoming.clear();
        sendRate = 0;
        recvRate = 0;
    }

    // ─── Packet detail extraction ───

    private List<String> extractPacketDetails(Packet<?> pkt) {
        List<String> details = new ArrayList<>();
        try {
            if (pkt instanceof ServerboundMovePlayerPacket move) {
                details.add("onGround: " + move.isOnGround());
                if (move.hasPosition()) {
                    details.add("x: " + String.format(Locale.US, "%.3f", move.getX(0)));
                    details.add("y: " + String.format(Locale.US, "%.3f", move.getY(0)));
                    details.add("z: " + String.format(Locale.US, "%.3f", move.getZ(0)));
                }
                if (move.hasRotation()) {
                    details.add("yaw: " + String.format(Locale.US, "%.2f", move.getYRot(0)));
                    details.add("pitch: " + String.format(Locale.US, "%.2f", move.getXRot(0)));
                }
            } else if (pkt instanceof ServerboundSetCarriedItemPacket slot) {
                details.add("slot: " + slot.getSlot());
            } else if (pkt instanceof ServerboundPlayerActionPacket action) {
                details.add("action: " + action.getAction().name());
                details.add("pos: " + action.getPos().toShortString());
                details.add("direction: " + action.getDirection().name());
            } else if (pkt instanceof ServerboundChatPacket chat) {
                details.add("message: " + chat.message());
            } else if (pkt instanceof ServerboundUseItemOnPacket useItem) {
                details.add("pos: " + useItem.getHitResult().getBlockPos().toShortString());
                details.add("direction: " + useItem.getHitResult().getDirection().name());
                details.add("hand: " + useItem.getHand().name());
            } else if (pkt instanceof ServerboundSwingPacket swing) {
                details.add("hand: " + swing.getHand().name());
            } else if (pkt instanceof ClientboundAddEntityPacket spawn) {
                details.add("entityId: " + spawn.getId());
                details.add("type: " + spawn.getType().toString());
                details.add("pos: " + String.format(Locale.US, "%.1f, %.1f, %.1f", spawn.getX(), spawn.getY(), spawn.getZ()));
            } else if (pkt instanceof ClientboundExplodePacket explode) {
                details.add("pos: " + String.format(Locale.US, "%.1f, %.1f, %.1f", explode.center().x, explode.center().y, explode.center().z));
                details.add("radius: " + String.format(Locale.US, "%.1f", explode.radius()));
            } else if (pkt instanceof ClientboundRemoveEntitiesPacket remove) {
                details.add("count: " + remove.getEntityIds().size());
            } else if (pkt instanceof ClientboundSetHealthPacket health) {
                details.add("health: " + String.format(Locale.US, "%.1f", health.getHealth()));
                details.add("food: " + health.getFood());
                details.add("saturation: " + String.format(Locale.US, "%.1f", health.getSaturation()));
            }
        } catch (Exception ignored) {}
        return details;
    }

    private String categorizePacket(String name, boolean send) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.contains("move") || lower.contains("position") || lower.contains("teleport")) return "Movement";
        if (lower.contains("interact") || lower.contains("attack") || lower.contains("swing")) return "Combat";
        if (lower.contains("action") || lower.contains("mine") || lower.contains("destroy")) return "Action";
        if (lower.contains("chat") || lower.contains("command")) return "Chat";
        if (lower.contains("container") || lower.contains("slot") || lower.contains("item") || lower.contains("carried")) return "Inventory";
        if (lower.contains("entity") || lower.contains("spawn") || lower.contains("remove")) return "Entity";
        if (lower.contains("block") || lower.contains("chunk") || lower.contains("level")) return "World";
        if (lower.contains("keepalive") || lower.contains("ping") || lower.contains("pong")) return "Keepalive";
        return "Other";
    }

    // ─── Remapping ───

    static String remapClassName(Class<?> clazz) {
        if (!NEEDS_REMAP) return clazz.getSimpleName();
        String key = clazz.getName().replace('.', '/');
        String named = CLASS_MAP.get(key);
        return named != null ? named : clazz.getSimpleName();
    }

    // ─── Entry record ───

    public static final class PacketEntry {
        public final String name;
        public final boolean send;
        public final long timestampMs;
        public final List<String> details;
        public final String category;
        private final int id;
        private static int nextId = 0;

        public PacketEntry(String name, boolean send, long timestampMs, List<String> details, String category) {
            this.name = name;
            this.send = send;
            this.timestampMs = timestampMs;
            this.details = details != null ? details : Collections.emptyList();
            this.category = category;
            this.id = nextId++;
        }

        public int getId() { return id; }

        public String getTimeString() {
            return TIME_FMT.format(LocalDateTime.ofInstant(
                    Instant.ofEpochMilli(timestampMs), ZoneId.systemDefault()));
        }

        public String getDirectionArrow() {
            return send ? "C\u2192S" : "S\u2192C";
        }

        public String getShortName() {
            String n = name;
            if (n.startsWith("Serverbound")) n = n.substring(11);
            else if (n.startsWith("Clientbound")) n = n.substring(11);
            if (n.endsWith("Packet")) n = n.substring(0, n.length() - 6);
            return n;
        }
    }
}
