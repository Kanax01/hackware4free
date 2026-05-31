package me.hackware.client.systems.config;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import me.hackware.client.HackwareClient;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;

/**
 * YAML-backed profile storage. Each profile is a snapshot of all module states
 * and settings, saved to {@code hackware/profiles/<slug>.yml}.
 */
public class ProfileConfig {

    private static final ProfileConfig INSTANCE = new ProfileConfig();
    private static final Pattern SAFE_NAME = Pattern.compile("^[\\w\\s\\-]{1,32}$");

    private Path profilesDir;
    private final List<Profile> profiles = new ArrayList<>();
    private String activeProfileName = null;

    private ProfileConfig() {}

    public static ProfileConfig get() {
        return INSTANCE;
    }

    // ─── Profile record ───

    public static class Profile {
        private String name;
        private long created;
        private int enabledCount;
        private int totalCount;

        public Profile(String name, long created, int enabledCount, int totalCount) {
            this.name = name;
            this.created = created;
            this.enabledCount = enabledCount;
            this.totalCount = totalCount;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public long getCreated() { return created; }
        public int getEnabledCount() { return enabledCount; }
        public int getTotalCount() { return totalCount; }
    }

    // ─── Initialization ───

    private void ensureInit() {
        if (profilesDir == null) {
            profilesDir = ConfigManager.get().getConfigDir().resolve("profiles");
        }
    }

    // ─── Public API ───

    public List<Profile> getProfiles() {
        return Collections.unmodifiableList(profiles);
    }

    public String getActiveProfileName() {
        return activeProfileName;
    }

    /**
     * Scans the profiles directory and rebuilds the in-memory profile list.
     */
    public void refresh() {
        ensureInit();
        profiles.clear();
        if (!Files.isDirectory(profilesDir)) return;

        try (var stream = Files.list(profilesDir)) {
            stream.filter(p -> p.getFileName().toString().endsWith(".yml"))
                  .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                  .forEach(path -> {
                      Map<String, Object> data = readYaml(path);
                      if (data == null) return;
                      String name = data.get("name") instanceof String s ? s : pathToName(path);
                      long created = data.get("created") instanceof Number n ? n.longValue() : 0L;
                      int enabled = countEnabled(data);
                      int total = ModuleManager.get().getModules().size();
                      profiles.add(new Profile(name, created, enabled, total));
                  });
        } catch (IOException e) {
            HackwareClient.LOGGER.error("[ProfileConfig] Failed to list profiles", e);
        }
    }

    /**
     * Creates a new profile from the current module configuration.
     *
     * @param name human-readable profile name
     * @return true if created successfully
     */
    public boolean createProfile(String name) {
        if (name == null || name.isBlank() || !SAFE_NAME.matcher(name).matches()) return false;
        ensureInit();

        String slug = ConfigManager.slug(name);
        Path file = profilesDir.resolve(slug + ".yml");
        if (Files.exists(file)) return false;

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", name);
        data.put("created", System.currentTimeMillis());
        data.putAll(ConfigManager.get().createProfileSnapshot());

        try {
            writeYaml(file, data);
            refresh();
            activeProfileName = name;
            HackwareClient.LOGGER.info("[ProfileConfig] Created profile '{}'", name);
            return true;
        } catch (IOException e) {
            HackwareClient.LOGGER.error("[ProfileConfig] Failed to create profile '{}'", name, e);
            return false;
        }
    }

    /**
     * Loads a profile, restoring all module states and settings.
     *
     * @param profile the profile to load
     * @return true if loaded successfully
     */
    public boolean loadProfile(Profile profile) {
        ensureInit();
        Path file = profilesDir.resolve(ConfigManager.slug(profile.getName()) + ".yml");
        Map<String, Object> data = readYaml(file);
        if (data == null) return false;

        ConfigManager.get().loadProfileSnapshot(data);
        activeProfileName = profile.getName();
        refresh();
        HackwareClient.LOGGER.info("[ProfileConfig] Loaded profile '{}'", profile.getName());
        return true;
    }

    /**
     * Overwrites an existing profile with the current module configuration.
     */
    public boolean saveProfile(Profile profile) {
        ensureInit();
        String slug = ConfigManager.slug(profile.getName());
        Path file = profilesDir.resolve(slug + ".yml");

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", profile.getName());
        data.put("created", profile.getCreated());
        data.putAll(ConfigManager.get().createProfileSnapshot());

        try {
            writeYaml(file, data);
            refresh();
            activeProfileName = profile.getName();
            HackwareClient.LOGGER.info("[ProfileConfig] Saved profile '{}'", profile.getName());
            return true;
        } catch (IOException e) {
            HackwareClient.LOGGER.error("[ProfileConfig] Failed to save profile '{}'", profile.getName(), e);
            return false;
        }
    }

    /**
     * Deletes a profile.
     */
    public boolean deleteProfile(Profile profile) {
        ensureInit();
        String slug = ConfigManager.slug(profile.getName());
        Path file = profilesDir.resolve(slug + ".yml");

        try {
            Files.deleteIfExists(file);
            if (profile.getName().equals(activeProfileName)) {
                activeProfileName = null;
            }
            refresh();
            HackwareClient.LOGGER.info("[ProfileConfig] Deleted profile '{}'", profile.getName());
            return true;
        } catch (IOException e) {
            HackwareClient.LOGGER.error("[ProfileConfig] Failed to delete profile '{}'", profile.getName(), e);
            return false;
        }
    }

    /**
     * Renames an existing profile.
     */
    public boolean renameProfile(Profile profile, String newName) {
        if (newName == null || newName.isBlank() || !SAFE_NAME.matcher(newName).matches()) return false;
        ensureInit();

        String oldSlug = ConfigManager.slug(profile.getName());
        String newSlug = ConfigManager.slug(newName);
        Path oldFile = profilesDir.resolve(oldSlug + ".yml");
        Path newFile = profilesDir.resolve(newSlug + ".yml");

        if (!oldSlug.equals(newSlug) && Files.exists(newFile)) return false;

        Map<String, Object> data = readYaml(oldFile);
        if (data == null) return false;

        data.put("name", newName);
        try {
            writeYaml(newFile, data);
            if (!oldSlug.equals(newSlug)) {
                Files.deleteIfExists(oldFile);
            }
            if (profile.getName().equals(activeProfileName)) {
                activeProfileName = newName;
            }
            refresh();
            HackwareClient.LOGGER.info("[ProfileConfig] Renamed profile '{}' → '{}'", profile.getName(), newName);
            return true;
        } catch (IOException e) {
            HackwareClient.LOGGER.error("[ProfileConfig] Failed to rename profile '{}'", profile.getName(), e);
            return false;
        }
    }

    /**
     * Exports a profile's data as a Base64-encoded YAML string (for clipboard).
     */
    public String exportProfile(Profile profile) {
        ensureInit();
        Path file = profilesDir.resolve(ConfigManager.slug(profile.getName()) + ".yml");

        try {
            byte[] bytes = Files.readAllBytes(file);
            return Base64.getEncoder().encodeToString(bytes);
        } catch (IOException e) {
            HackwareClient.LOGGER.error("[ProfileConfig] Failed to export profile '{}'", profile.getName(), e);
            return null;
        }
    }

    /**
     * Exports just one category's modules (states + settings) as a Base64-encoded YAML string.
     * The export carries a {@code scope: category} marker so import can route it correctly.
     */
    public String exportCategory(Category category) {
        return encodeSnapshot(ConfigManager.get().createCategorySnapshot(category));
    }

    /**
     * Exports a single module's state + settings as a Base64-encoded YAML string.
     */
    public String exportModule(Module module) {
        return encodeSnapshot(ConfigManager.get().createModuleSnapshot(module));
    }

    private String encodeSnapshot(Map<String, Object> snapshot) {
        try {
            java.io.StringWriter writer = new java.io.StringWriter();
            createYaml().dump(snapshot, writer);
            byte[] bytes = writer.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return Base64.getEncoder().encodeToString(bytes);
        } catch (Exception e) {
            HackwareClient.LOGGER.error("[ProfileConfig] Failed to encode snapshot", e);
            return null;
        }
    }

    /**
     * Result of {@link #importSmart(String)}: a tag describing how the clipboard payload was
     * applied (full profile, category, or module).
     */
    public static class ImportResult {
        public final String scope;   // "profile", "category", "module", or null on failure
        public final String name;    // profile name or target display name
        public final int touched;    // number of modules merged (partial scopes only)

        public ImportResult(String scope, String name, int touched) {
            this.scope = scope;
            this.name = name;
            this.touched = touched;
        }
    }

    /**
     * Auto-detects whether the clipboard payload is a full profile or a partial export
     * (category/module) and applies it appropriately. Partial exports are MERGED into the
     * current config; full profiles are saved as new profile files.
     *
     * @return result describing what happened, or null on parse failure
     */
    public ImportResult importSmart(String base64) {
        if (base64 == null || base64.isBlank()) return null;
        ensureInit();
        try {
            byte[] bytes = Base64.getDecoder().decode(base64.trim());
            String yamlStr = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            Map<String, Object> data = createYaml().load(yamlStr);
            if (data == null) return null;

            Object scopeObj = data.get("scope");
            if ("category".equals(scopeObj) || "module".equals(scopeObj)) {
                int touched = ConfigManager.get().loadPartialSnapshot(data);
                String target = data.get("target") instanceof String s ? s : String.valueOf(scopeObj);
                HackwareClient.LOGGER.info("[ProfileConfig] Imported {} '{}' ({} modules)", scopeObj, target, touched);
                return new ImportResult((String) scopeObj, target, touched);
            }

            // Otherwise treat as a full profile.
            String name = importProfile(base64);
            return name == null ? null : new ImportResult("profile", name, 0);
        } catch (IllegalArgumentException e) {
            HackwareClient.LOGGER.warn("[ProfileConfig] Invalid Base64 for import");
            return null;
        } catch (Exception e) {
            HackwareClient.LOGGER.error("[ProfileConfig] Failed to import", e);
            return null;
        }
    }

    /**
     * Imports a profile from a Base64-encoded YAML string.
     *
     * @return the name of the imported profile, or null on failure
     */
    public String importProfile(String base64) {
        if (base64 == null || base64.isBlank()) return null;
        ensureInit();

        try {
            byte[] bytes = Base64.getDecoder().decode(base64.trim());
            String yamlStr = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);

            Yaml yaml = createYaml();
            Map<String, Object> data = yaml.load(yamlStr);
            if (data == null || !(data.get("name") instanceof String name)) return null;
            if (!(data.containsKey("states"))) return null;

            // Deduplicate name if needed
            String baseName = name;
            int counter = 1;
            String slug = ConfigManager.slug(name);
            Path file = profilesDir.resolve(slug + ".yml");
            while (Files.exists(file)) {
                name = baseName + " " + (++counter);
                slug = ConfigManager.slug(name);
                file = profilesDir.resolve(slug + ".yml");
            }
            data.put("name", name);

            writeYaml(file, data);
            refresh();
            HackwareClient.LOGGER.info("[ProfileConfig] Imported profile '{}'", name);
            return name;
        } catch (IllegalArgumentException e) {
            HackwareClient.LOGGER.warn("[ProfileConfig] Invalid Base64 for profile import");
            return null;
        } catch (Exception e) {
            HackwareClient.LOGGER.error("[ProfileConfig] Failed to import profile", e);
            return null;
        }
    }

    // ─── Helpers ───

    private int countEnabled(Map<String, Object> data) {
        Object statesObj = data.get("states");
        if (!(statesObj instanceof Map<?, ?> statesMap)) return 0;
        int count = 0;
        for (Object val : statesMap.values()) {
            if (val instanceof Map<?, ?> entry) {
                Object enabled = entry.get("enabled");
                if (enabled instanceof Boolean b && b) count++;
            }
        }
        return count;
    }

    private String pathToName(Path path) {
        String fileName = path.getFileName().toString();
        return fileName.endsWith(".yml") ? fileName.substring(0, fileName.length() - 4) : fileName;
    }

    private Yaml createYaml() {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        options.setIndent(2);
        return new Yaml(options);
    }

    private void writeYaml(Path target, Map<String, Object> data) throws IOException {
        Path dir = target.getParent();
        Files.createDirectories(dir);
        Path temp = Files.createTempFile(dir, target.getFileName().toString(), ".tmp");
        try (Writer writer = Files.newBufferedWriter(temp)) {
            createYaml().dump(data, writer);
        }
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private Map<String, Object> readYaml(Path file) {
        if (!Files.exists(file)) return null;
        try (Reader reader = Files.newBufferedReader(file)) {
            return createYaml().load(reader);
        } catch (Exception e) {
            HackwareClient.LOGGER.error("[ProfileConfig] Failed to read {}", file, e);
            return null;
        }
    }
}
