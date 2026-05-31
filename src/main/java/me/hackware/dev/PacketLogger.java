package me.hackware.dev;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.ChatUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.Packet;

import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.regex.Pattern;

/**
 * Logs every packet the client sends or receives to a file under
 * {@code <gameDir>/hackware/packet-logs/}. Output uses Mojang-mapped class
 * and field names regardless of the runtime namespace (dev or production).
 *
 * <p>Capture happens on the netty thread via {@link PacketEvent}; the entry is
 * pushed to a lock-free queue and the file is written by the main thread on
 * {@link PreTickEvent} to keep network IO off the netty pipeline.</p>
 */
public class PacketLogger extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final DateTimeFormatter LINE_STAMP = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    private static final int MAX_FIELD_CHARS = 240;
    private static final int MAX_QUEUE_DRAIN_PER_TICK = 256;

    // ─── Mapping / remapping ────────────────────────────────────
    private static final boolean NEEDS_REMAP;

    static {
        NEEDS_REMAP = !"named".equals(FabricLoader.getInstance().getMappingResolver().getCurrentRuntimeNamespace());
    }

    private final SettingGroup sgDirection = addSettings(new SettingGroup("Direction", "Which packet flows to log."));
    private final BooleanSetting logIncoming = sgDirection.addSettings(
            new BooleanSetting("Log Incoming", "Log server-to-client (CLIENTBOUND) packets.", true));
    private final BooleanSetting logOutgoing = sgDirection.addSettings(
            new BooleanSetting("Log Outgoing", "Log client-to-server (SERVERBOUND) packets.", true));

    private final SettingGroup sgContent = addSettings(new SettingGroup("Content", "Per-packet content formatting."));
    private final BooleanSetting dumpFields = sgContent.addSettings(
            new BooleanSetting("Dump Fields", "Reflectively print each packet's declared fields.", true));

    private final SettingGroup sgFilters = addSettings(new SettingGroup("Filters", "Select packets to include/exclude."));
    private final ListSetting<String> includePackets = sgFilters.addSettings(
            new ListSetting<String>("Include", "Only log selected packets. Empty = all.")
                    .options(getPacketNames())
                    .nameMapper(s -> s)
                    .idMapper(s -> s));
    private final ListSetting<String> excludePackets = sgFilters.addSettings(
            new ListSetting<String>("Exclude", "Skip selected packets.")
                    .options(getPacketNames())
                    .nameMapper(s -> s)
                    .idMapper(s -> s)
                    .defaultValue(new LinkedHashSet<>(List.of(
                            "Pos", "PosRot", "Rot",
                            "ClientboundSetEntityMotionPacket",
                            "ClientboundRotateHeadPacket",
                            "ClientboundKeepAlivePacket",
                            "ServerboundKeepAlivePacket",
                            "ClientboundSoundPacket",
                            "ClientboundSoundEntityPacket",
                            "ClientboundLightUpdatePacket",
                            "ClientboundBlockUpdatePacket",
                            "ClientboundSectionBlocksUpdatePacket",
                            "ClientboundLevelChunkWithLightPacket",
                            "ServerboundMovePlayerPacket",
                            "ClientboundEntityPositionSyncPacket",
                            "ServerboundClientTickEndPacket"
                    ))));

    /** Queue of formatted log lines pending write. Producer: netty; consumer: main thread. */
    private final ConcurrentLinkedQueue<String> pending = new ConcurrentLinkedQueue<>();
    private volatile BufferedWriter writer;
    private volatile Path logFile;



    public PacketLogger() {
        super("PacketLogger", "Dumps remapped, readable packet logs to a file under hackware/packet-logs/.", Category.DEBUG);
    }

    @Override
    protected void onEnable() {
        pending.clear();
        try {
            Path dir = mc.gameDirectory.toPath().resolve("hackware").resolve("packet-logs");
            Files.createDirectories(dir);
            logFile = dir.resolve("packets-" + FILE_STAMP.format(LocalDateTime.now()) + ".log");
            writer = Files.newBufferedWriter(logFile, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            writer.write("# PacketLogger started " + LocalDateTime.now() + System.lineSeparator());
            writer.flush();
            ChatUtils.send("&aPacketLogger&7: writing to &f" + logFile.toAbsolutePath());
        } catch (IOException e) {
            ChatUtils.send("&cPacketLogger&7: failed to open log file &c" + e.getMessage());
            closeWriterQuiet();
            // Auto-disable so we don't spin on a broken writer.
            setEnabled(false);
        }
    }

    @Override
    protected void onDisable() {
        // Drain any remaining entries before closing so we don't lose the tail of the log.
        drainPending();
        closeWriterQuiet();
        pending.clear();
        logFile = null;
    }

    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        if (writer == null) return;
        if (event.isReceive() && !logIncoming.get()) return;
        if (event.isSend() && !logOutgoing.get()) return;

        Packet<?> packet = event.getPacket();
        if (packet == null) return;

        String simpleName = remapClassName(packet.getClass());
        if (simpleName.isEmpty()) simpleName = packet.getClass().getName();

        if (!passesFilters(simpleName)) return;

        String arrow = event.isSend() ? "C\u2192S" : "S\u2192C";
        String line = "[" + LINE_STAMP.format(LocalDateTime.now()) + "] [" + arrow + "] " + simpleName
                + (dumpFields.get() ? " " + formatFields(packet) : "");
        pending.offer(line);
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        drainPending();
    }

    // ─── Internals ──────────────────────────────────────────────

    private boolean passesFilters(String simpleName) {
        Set<String> inc = includePackets.get();
        Set<String> exc = excludePackets.get();
        if (inc != null && !inc.isEmpty() && !inc.contains(simpleName)) return false;
        if (exc != null && exc.contains(simpleName)) return false;
        return true;
    }

    private void drainPending() {
        BufferedWriter w = writer;
        if (w == null) return;
        int drained = 0;
        try {
            String line;
            while (drained < MAX_QUEUE_DRAIN_PER_TICK && (line = pending.poll()) != null) {
                w.write(line);
                w.write(System.lineSeparator());
                drained++;
            }
            if (drained > 0) w.flush();
        } catch (IOException e) {
            ChatUtils.send("&cPacketLogger&7: write failed \u2014 disabling (" + e.getMessage() + ")");
            closeWriterQuiet();
            setEnabled(false);
        }
    }

    /** Walks the packet's declared instance fields (and its superclasses up to Object) and prints them with remapped names. */
    private String formatFields(Packet<?> packet) {
        StringBuilder out = new StringBuilder("{ ");
        boolean first = true;
        Class<?> c = packet.getClass();
        while (c != null && c != Object.class) {
            Field[] fields = c.getDeclaredFields();
            for (Field f : fields) {
                int mods = f.getModifiers();
                if (Modifier.isStatic(mods)) continue;
                if (f.isSynthetic()) continue;
                Object value;
                try {
                    f.setAccessible(true);
                    value = f.get(packet);
                } catch (Throwable t) {
                    value = "<unreadable: " + t.getClass().getSimpleName() + ">";
                }
                if (!first) out.append(", ");
                first = false;
                String fieldName = remapFieldName(c, f);
                out.append(fieldName).append('=').append(truncate(stringify(value)));
            }
            c = c.getSuperclass();
        }
        out.append(" }");
        return out.toString();
    }

    private String stringify(Object value) {
        if (value == null) return "null";
        Class<?> type = value.getClass();
        if (type.isArray()) {
            return arrayString(value);
        }
        try {
            String s = String.valueOf(value);
            return remapToString(s);
        } catch (Throwable t) {
            return "<toString failed: " + t.getClass().getSimpleName() + ">";
        }
    }

    private String arrayString(Object array) {
        int len = java.lang.reflect.Array.getLength(array);
        if (len == 0) return "[]";
        StringBuilder sb = new StringBuilder("[");
        int show = Math.min(len, 16);
        for (int i = 0; i < show; i++) {
            if (i > 0) sb.append(", ");
            try {
                sb.append(stringify(java.lang.reflect.Array.get(array, i)));
            } catch (Throwable t) {
                sb.append("?");
            }
        }
        if (len > show) sb.append(", \u2026(+").append(len - show).append(')');
        sb.append(']');
        return sb.toString();
    }

    private String truncate(String s) {
        if (s.length() <= MAX_FIELD_CHARS) return s;
        return s.substring(0, MAX_FIELD_CHARS) + "\u2026(+" + (s.length() - MAX_FIELD_CHARS) + " chars)";
    }

    private void closeWriterQuiet() {
        BufferedWriter w = writer;
        writer = null;
        if (w == null) return;
        try {
            w.write("# PacketLogger stopped " + LocalDateTime.now() + System.lineSeparator());
            w.flush();
            w.close();
        } catch (IOException ignored) {
            // Closing the file is best-effort; nothing actionable to surface.
        }
    }

    @Override
    public String getInfoString() {
        Path f = logFile;
        if (f == null) return null;
        int queued = pending.size();
        return f.getFileName().toString() + (queued > 0 ? " (+" + queued + ")" : "");
    }

    // ─── Remapping ──────────────────────────────────────────────

    /** Bundled intermediary→named class map. Key: "net/minecraft/class_XXXX", Value: simple named. */
    private static final Map<String, String> CLASS_MAP = new java.util.HashMap<>();
    /** Reverse lookup by simple intermediary name: "class_XXXX" → named simple name. */
    private static final Map<String, String> SIMPLE_CLASS_MAP = new java.util.HashMap<>();
    /** Bundled intermediary→named field map. Key: "net/minecraft/class_XXXX.field_XXXX", Value: named field. */
    private static final Map<String, String> FIELD_MAP = new java.util.HashMap<>();
    /** Pattern matching intermediary class names in toString output. */
    private static final Pattern INTERMEDIARY_CLASS_PATTERN = Pattern.compile("class_\\d+");

    static {
        try (var is = PacketLogger.class.getResourceAsStream("/assets/hackware/intermediary-to-named.map")) {
            if (is != null) {
                try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(is))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("C ")) {
                            int eq = line.indexOf('=', 2);
                            if (eq > 2) {
                                String intermediary = line.substring(2, eq);
                                String named = line.substring(eq + 1);
                                CLASS_MAP.put(intermediary, named);
                                // Extract simple intermediary name for toString remapping
                                int lastSlash = intermediary.lastIndexOf('/');
                                String simple = lastSlash >= 0 ? intermediary.substring(lastSlash + 1) : intermediary;
                                // Only map class_XXXX patterns (skip inner class compound names)
                                if (simple.startsWith("class_")) {
                                    SIMPLE_CLASS_MAP.put(simple, named);
                                }
                            }
                        } else if (line.startsWith("F ")) {
                            int eq = line.indexOf('=', 2);
                            if (eq > 2) FIELD_MAP.put(line.substring(2, eq), line.substring(eq + 1));
                        }
                    }
                }
            }
        } catch (IOException ignored) {}
    }

    private static String remapClassName(Class<?> clazz) {
        if (!NEEDS_REMAP) return clazz.getSimpleName();
        String key = clazz.getName().replace('.', '/');
        String named = CLASS_MAP.get(key);
        return named != null ? named : clazz.getSimpleName();
    }

    private static String remapFieldName(Class<?> owner, Field field) {
        if (!NEEDS_REMAP) return field.getName();
        String key = owner.getName().replace('.', '/') + "." + field.getName();
        String named = FIELD_MAP.get(key);
        return named != null ? named : field.getName();
    }

    /** Replaces intermediary class names (class_XXXX) in toString output with named equivalents. */
    private static String remapToString(String value) {
        if (!NEEDS_REMAP || SIMPLE_CLASS_MAP.isEmpty()) return value;
        return INTERMEDIARY_CLASS_PATTERN.matcher(value).replaceAll(match -> {
            String replacement = SIMPLE_CLASS_MAP.get(match.group());
            return replacement != null ? replacement : match.group();
        });
    }

    /** Returns sorted list of all packet class names for the filter dropdowns. */
    private static List<String> getPacketNames() {
        List<String> names = new ArrayList<>();
        for (String name : CLASS_MAP.values()) {
            if (name.startsWith("Clientbound") || name.startsWith("Serverbound")) {
                names.add(name);
            }
        }
        // Also add inner-class packet names (Pos, PosRot, Rot, etc.)
        for (Map.Entry<String, String> entry : CLASS_MAP.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            // Inner classes of packet classes: key contains $
            if (key.contains("$") && !value.startsWith("Clientbound") && !value.startsWith("Serverbound")) {
                // Check if parent is a packet class
                String parent = key.substring(0, key.indexOf('$'));
                String parentName = CLASS_MAP.get(parent);
                if (parentName != null && (parentName.startsWith("Clientbound") || parentName.startsWith("Serverbound"))) {
                    names.add(value);
                }
            }
        }
        Collections.sort(names);
        return names;
    }
}
