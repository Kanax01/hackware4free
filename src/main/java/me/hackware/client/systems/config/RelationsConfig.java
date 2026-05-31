package me.hackware.client.systems.config;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.hackware.client.HackwareClient;
import com.mojang.util.UndashedUuid;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.entity.player.Player;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * YAML-backed storage for player relations (friends / enemies).
 * Saves to {@code <instance>/hackware/relations.yaml}.
 */
public class RelationsConfig {

    private static final RelationsConfig INSTANCE = new RelationsConfig();

    private static final ExecutorService RESOLVE_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "hackware-profile-resolve");
        t.setDaemon(true);
        return t;
    });

    private static final int BULK_BATCH_SIZE = 10; // Mojang bulk lookup accepts up to 10 names per request.

    private final Path configDir;
    private final Path configFile;
    private final List<RelationEntry> relations = new ArrayList<>();

    private RelationsConfig() {
        Path gameDir = Minecraft.getInstance().gameDirectory.toPath();
        this.configDir = gameDir.resolve("hackware");
        this.configFile = configDir.resolve("relations.yml");
    }

    public static RelationsConfig get() {
        return INSTANCE;
    }

    // ─── Relation type ───

    public enum RelationType {
        FRIEND, ENEMY
    }

    // ─── Relation entry ───

    public static class RelationEntry implements Comparable<RelationEntry> {
        private String name;
        private final List<String> usernames = new ArrayList<>();
        private UUID id;
        private RelationType type;

        public RelationEntry(String name, UUID id, RelationType type) {
            this.name = name != null ? name : "";
            this.id = id;
            this.type = type;
            if (name != null && !name.isBlank()) addUsername(name);
        }

        public RelationEntry(String name, RelationType type) {
            this(name, null, type);
        }

        public RelationEntry(Player player, RelationType type) {
            this(player.getName().getString(), player.getUUID(), type);
        }

        public String getName() { return name; }

        public List<String> getUsernames() { return usernames; }

        public void addUsername(String username) {
            if (username == null || username.isBlank()) return;
            for (String existing : usernames) {
                if (existing.equalsIgnoreCase(username)) {
                    name = existing;
                    return;
                }
            }
            usernames.add(username);
            name = username;
        }

        public UUID getId() { return id; }
        public void setId(UUID id) { this.id = id; }

        public RelationType getType() { return type; }
        public void setType(RelationType type) { this.type = type; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            RelationEntry that = (RelationEntry) o;
            if (id != null && that.id != null) return Objects.equals(id, that.id);
            return name.equalsIgnoreCase(that.name);
        }

        @Override
        public int hashCode() {
            return Objects.hash(id != null ? id : name.toLowerCase());
        }

        @Override
        public int compareTo(RelationEntry o) {
            return name.compareToIgnoreCase(o.name);
        }
    }

    // ─── Public API ───

    public boolean add(RelationEntry entry) {
        if (entry.getName().isEmpty() || entry.getName().contains(" ")) return false;

        RelationEntry existing = getByUuid(entry.getId());
        if (existing == null) existing = get(entry.getName());

        if (existing == null) {
            relations.add(entry);
            Collections.sort(relations);
            save();
            return true;
        } else {
            boolean changed = false;
            int beforeUsernames = existing.getUsernames().size();
            existing.addUsername(entry.getName());
            if (existing.getUsernames().size() != beforeUsernames) changed = true;

            if (entry.getId() != null && existing.getId() == null) {
                existing.setId(entry.getId());
                changed = true;
            }

            if (existing.getType() != entry.getType()) {
                existing.setType(entry.getType());
                save();
                return true;
            }

            if (changed) {
                save();
                return true;
            }
        }
        return false;
    }

    public boolean remove(RelationEntry entry) {
        if (relations.remove(entry)) {
            save();
            return true;
        }
        return false;
    }

    public RelationEntry get(String name) {
        for (RelationEntry entry : relations) {
            if (entry.name.equalsIgnoreCase(name)) return entry;
            for (String username : entry.getUsernames()) {
                if (username.equalsIgnoreCase(name)) return entry;
            }
        }
        return null;
    }

    public RelationEntry getByUuid(UUID uuid) {
        if (uuid == null) return null;
        for (RelationEntry entry : relations) {
            if (uuid.equals(entry.getId())) return entry;
        }
        return null;
    }

    public RelationEntry get(Player player) {
        if (player == null) return null;
        RelationEntry entry = getByUuid(player.getUUID());
        if (entry != null) {
            entry.addUsername(player.getName().getString());
            return entry;
        }
        entry = get(player.getName().getString());
        if (entry != null) {
            // Hydrate UUID when we encounter the player in-game
            if (entry.getId() == null) {
                entry.setId(player.getUUID());
                save();
            }
            entry.addUsername(player.getName().getString());
        }
        return entry;
    }

    public RelationEntry get(PlayerInfo player) {
        if (player == null || player.getProfile() == null) return null;
        RelationEntry entry = getByUuid(player.getProfile().id());
        if (entry != null) {
            entry.addUsername(player.getProfile().name());
            return entry;
        }
        entry = get(player.getProfile().name());
        if (entry != null) {
            // Hydrate UUID when we encounter the player in tab list
            if (entry.getId() == null && player.getProfile().id() != null) {
                entry.setId(player.getProfile().id());
                save();
            }
            entry.addUsername(player.getProfile().name());
        }
        return entry;
    }

    public boolean isFriend(Player player) {
        RelationEntry e = get(player);
        return e != null && e.getType() == RelationType.FRIEND;
    }

    public boolean isEnemy(Player player) {
        RelationEntry e = get(player);
        return e != null && e.getType() == RelationType.ENEMY;
    }

    public boolean shouldAttack(Player player) {
        return !isFriend(player) || isEnemy(player);
    }

    public int count() { return relations.size(); }
    public boolean isEmpty() { return relations.isEmpty(); }

    public List<RelationEntry> getAll() {
        return Collections.unmodifiableList(relations);
    }

    public Stream<RelationEntry> stream() { return relations.stream(); }

    public Stream<RelationEntry> friendStream() {
        return relations.stream().filter(e -> e.getType() == RelationType.FRIEND);
    }

    public Stream<RelationEntry> enemyStream() {
        return relations.stream().filter(e -> e.getType() == RelationType.ENEMY);
    }

    // ─── UUID Resolution (ported from v0 master) ───

    /**
     * Resolves UUIDs for all entries that are missing them, using the Mojang
     * bulk profile API. Also updates names for entries that already have UUIDs.
     * This runs synchronously — call {@link #resolveProfilesAsync()} for
     * non-blocking usage.
     */
    public void resolveProfiles() {
        List<RelationEntry> pending = relations.stream()
            .filter(Objects::nonNull)
            .filter(e -> e.getId() == null && !e.getName().isBlank())
            .distinct()
            .collect(Collectors.toList());

        if (pending.isEmpty()) return;

        for (int i = 0; i < pending.size(); i += BULK_BATCH_SIZE) {
            List<RelationEntry> batch = pending.subList(i, Math.min(pending.size(), i + BULK_BATCH_SIZE));
            List<String> names = batch.stream().map(RelationEntry::getName).collect(Collectors.toList());

            try {
                String jsonBody = names.stream()
                    .map(n -> "\"" + n.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
                    .collect(Collectors.joining(",", "[", "]"));

                HttpURLConnection conn = (HttpURLConnection) URI.create("https://api.mojang.com/profiles/minecraft")
                    .toURL().openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(5_000);
                conn.setReadTimeout(5_000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("Accept", "application/json");
                conn.getOutputStream().write(jsonBody.getBytes(java.nio.charset.StandardCharsets.UTF_8));

                int code = conn.getResponseCode();
                if (code == 200) {
                    String body;
                    try (InputStream is = conn.getInputStream()) {
                        body = new String(is.readAllBytes());
                    }
                    conn.disconnect();

                    // Parse JSON array of {"id":"...","name":"..."} objects
                    Map<String, UUID> resolved = new HashMap<>();
                    Map<String, String> resolvedNames = new HashMap<>();
                    com.google.gson.JsonArray arr = JsonParser.parseString(body).getAsJsonArray();
                    for (com.google.gson.JsonElement el : arr) {
                        JsonObject obj = el.getAsJsonObject();
                        String resName = obj.get("name").getAsString();
                        String resId = obj.get("id").getAsString();
                        UUID uuid = UndashedUuid.fromStringLenient(resId);
                        resolved.put(resName.toLowerCase(Locale.ROOT), uuid);
                        resolvedNames.put(resName.toLowerCase(Locale.ROOT), resName);
                    }

                    for (RelationEntry entry : batch) {
                        String key = entry.getName().toLowerCase(Locale.ROOT);
                        UUID uuid = resolved.get(key);
                        if (uuid != null) {
                            entry.setId(uuid);
                            String correctName = resolvedNames.get(key);
                            if (correctName != null) entry.addUsername(correctName);
                        }
                    }
                } else {
                    conn.disconnect();
                    HackwareClient.LOGGER.warn("Mojang bulk profile lookup returned HTTP {}", code);
                }
            } catch (Exception e) {
                HackwareClient.LOGGER.warn("Could not refresh Mojang profiles: {}", e.getMessage());
            }
        }

        // Persist any newly resolved UUIDs
        boolean anyResolved = pending.stream().anyMatch(e -> e.getId() != null);
        if (anyResolved) save();
    }

    /**
     * Resolves profiles asynchronously on a background thread.
     * Call after loading relations from disk.
     */
    public void resolveProfilesAsync() {
        resolveProfilesAsync(null);
    }

    /**
     * Resolves profiles asynchronously, then runs the callback (if any) on the
     * same background thread.
     */
    public void resolveProfilesAsync(Runnable onComplete) {
        CompletableFuture.runAsync(() -> {
            resolveProfiles();
            if (onComplete != null) onComplete.run();
        }, RESOLVE_EXECUTOR);
    }

    /**
     * Attempts to resolve a UUID for the given entry by checking online players.
     * Returns the UUID if found, null otherwise. Does not modify the entry.
     */
    public static UUID resolveOnlineUuid(RelationEntry entry) {
        if (entry == null) return null;
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener connection = mc.getConnection();
        if (connection == null) return null;

        Set<String> names = new LinkedHashSet<>();
        if (entry.getName() != null && !entry.getName().isBlank()) {
            names.add(entry.getName().toLowerCase(Locale.ROOT));
        }
        for (String username : entry.getUsernames()) {
            if (username != null && !username.isBlank()) {
                names.add(username.toLowerCase(Locale.ROOT));
            }
        }

        for (PlayerInfo info : connection.getOnlinePlayers()) {
            String onlineName = info.getProfile().name();
            UUID onlineId = info.getProfile().id();
            if (onlineName == null || onlineId == null) continue;
            if (names.contains(onlineName.toLowerCase(Locale.ROOT))) {
                return onlineId;
            }
        }

        return null;
    }

    // ─── YAML serialization ───

    private List<Map<String, Object>> serialize() {
        List<Map<String, Object>> list = new ArrayList<>();

        for (RelationEntry entry : relations) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("type", entry.getType() == RelationType.ENEMY ? "enemy" : "friend");

            if (entry.getId() != null) {
                map.put("uuid", entry.getId().toString());
            }

            List<String> usernames = new ArrayList<>(entry.getUsernames());
            if (usernames.isEmpty() && !entry.getName().isBlank()) {
                usernames.add(entry.getName());
            }
            map.put("usernames", usernames);

            list.add(map);
        }

        return list;
    }

    @SuppressWarnings("unchecked")
    private void deserialize(List<Map<String, Object>> list) {
        relations.clear();
        if (list == null) return;

        for (Map<String, Object> map : list) {
            String typeName = (String) map.getOrDefault("type", "friend");
            RelationType type = "enemy".equalsIgnoreCase(typeName) ? RelationType.ENEMY : RelationType.FRIEND;

            String uuidStr = (String) map.get("uuid");
            UUID id = null;
            if (uuidStr != null && !uuidStr.isBlank()) {
                try {
                    id = UndashedUuid.fromStringLenient(uuidStr);
                } catch (IllegalArgumentException ignored) {}
            }

            List<String> usernames = (List<String>) map.get("usernames");
            RelationEntry entry = null;
            if (usernames != null) {
                for (String name : usernames) {
                    if (entry == null) entry = new RelationEntry(name, id, type);
                    else entry.addUsername(name);
                }
            }

            if (entry == null) entry = new RelationEntry("", id, type);

            // Dedup
            if (id != null && getByUuid(id) != null) continue;
            if (!entry.getName().isBlank() && get(entry.getName()) != null) continue;

            relations.add(entry);
        }

        Collections.sort(relations);

        // Resolve UUIDs for any entries missing them (ported from v0)
        resolveProfilesAsync();
    }

    // ─── YAML helpers ───

    private Yaml createYaml() {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        options.setIndent(2);
        return new Yaml(options);
    }

    // ─── File I/O ───

    public void save() {
        try {
            Files.createDirectories(configDir);

            Map<String, Object> root = new LinkedHashMap<>();
            root.put("relations", serialize());

            Path tempFile = Files.createTempFile(configDir, "relations", ".yaml.tmp");
            try (Writer writer = Files.newBufferedWriter(tempFile)) {
                createYaml().dump(root, writer);
            }

            try {
                Files.move(tempFile, configFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tempFile, configFile, StandardCopyOption.REPLACE_EXISTING);
            }

            HackwareClient.LOGGER.debug("Saved {} relation(s) to {}", relations.size(), configFile);
        } catch (IOException e) {
            HackwareClient.LOGGER.error("Failed to save relations config", e);
        }
    }

    @SuppressWarnings("unchecked")
    public void load() {
        if (!Files.exists(configFile)) {
            HackwareClient.LOGGER.debug("No relations config found at {}, starting fresh", configFile);
            return;
        }
        try (Reader reader = Files.newBufferedReader(configFile)) {
            Map<String, Object> root = createYaml().load(reader);
            if (root != null) {
                List<Map<String, Object>> list = (List<Map<String, Object>>) root.get("relations");
                deserialize(list);
                HackwareClient.LOGGER.info("Loaded {} relation(s) from {}", relations.size(), configFile);
            }
        } catch (Exception e) {
            HackwareClient.LOGGER.error("Failed to load relations config from {}", configFile, e);
        }
    }
}
