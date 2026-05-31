import java.net.URI
import org.gradle.api.tasks.SourceSetContainer

val viaGenDir = layout.buildDirectory.dir("generated/sources/via-mappings")
val viaCacheDir = layout.buildDirectory.dir("via-mappings-cache")

the<SourceSetContainer>()["main"].java.srcDir(viaGenDir)

tasks.register("generateViaMappings") {
	val steps = listOf(
		"mapping-1.21.11to1.21.9.json",
		"mapping-1.21.9to1.21.7.json",
		"mapping-1.21.7to1.21.6.json",
		"mapping-1.21.6to1.21.5.json",
		"mapping-1.21.5to1.21.4.json",
		"mapping-1.21.4to1.21.2.json",
		"mapping-1.21.2to1.21.json",
		"mapping-1.21to1.20.5.json",
		"mapping-1.20.5to1.20.3.json",
		"mapping-1.20.3to1.20.2.json",
		"mapping-1.20.2to1.20.json",
		"mapping-1.20to1.19.4.json",
		"mapping-1.19.4to1.19.3.json",
		"mapping-1.19.3to1.19.json",
		"mapping-1.19to1.18.json",
		"mapping-1.18to1.17.json",
		"mapping-1.17to1.16.2.json",
		"mapping-1.16.2to1.16.json",
		"mapping-1.16to1.15.json",
		"mapping-1.15to1.14.json",
		"mapping-1.14to1.13.2.json",
		"mapping-1.13.2to1.13.json",
		"mapping-1.13to1.12.json",
	)
	val baseUrl = "https://raw.githubusercontent.com/ViaVersion/Mappings/main/mappings/diff/"
	val fullBaseUrl = "https://raw.githubusercontent.com/ViaVersion/Mappings/main/mappings/"

	inputs.property("steps", steps.joinToString(","))
	inputs.property("schema", "v2")
	outputs.dir(viaGenDir)

	doLast {
		val cacheDir = viaCacheDir.get().asFile
		cacheDir.mkdirs()

		val slurper = groovy.json.JsonSlurper()
		val loaded = mutableMapOf<String, Map<*, *>>()
		steps.forEach { name ->
			val f = File(cacheDir, name)
			if (!f.exists() || f.length() == 0L) {
				println("Fetching ${name}")
				f.writeBytes(URI(baseUrl + name).toURL().readBytes())
			}
			@Suppress("UNCHECKED_CAST")
			loaded[name] = slurper.parse(f) as Map<*, *>
		}

		// Download full registry files for each FROM version (for numeric ID lookup)
		val fromVersions = steps.map { Regex("mapping-(.+?)to.+\\.json").find(it)!!.groupValues[1] }.distinct()
		val fullRegistries = mutableMapOf<String, List<*>>() // version -> items array
		fromVersions.forEach { ver ->
			val fullName = "mapping-${ver}.json"
			val f = File(cacheDir, fullName)
			if (!f.exists() || f.length() == 0L) {
				println("Fetching full registry: ${fullName}")
				f.writeBytes(URI(fullBaseUrl + fullName).toURL().readBytes())
			}
			@Suppress("UNCHECKED_CAST")
			val data = slurper.parse(f) as Map<*, *>
			@Suppress("UNCHECKED_CAST")
			val items = data["items"] as? List<*>
			if (items != null) fullRegistries[ver] = items
		}

		val composed = LinkedHashMap<String, String>()
		val composedVersions = LinkedHashMap<String, String>()
		val allPairs = mutableListOf<Array<String>>()

		steps.forEach { name ->
			val stepData = loaded[name] ?: emptyMap<Any, Any>()
			@Suppress("UNCHECKED_CAST")
			val items = (stepData["items"] as? Map<String, String>) ?: emptyMap()
			@Suppress("UNCHECKED_CAST")
			val itemNames = (stepData["itemnames"] as? Map<String, String>) ?: emptyMap()
			val fallbackVersion = Regex("mapping-(.+?)to.+\\.json").find(name)!!.groupValues[1]

			// Re-target existing entries and record new intermediate pairs
			composed.forEach { (k, v) ->
				if (items.containsKey(v)) {
					composed[k] = items[v]!!
					allPairs.add(arrayOf(k, items[v]!!, composedVersions[k] ?: ""))
				}
			}
			// Add new items from this step
			items.forEach { (k, v) ->
				if (!composed.containsKey(k)) {
					val target = if (items.containsKey(v)) items[v]!! else v
					composed[k] = target
					val displayName = itemNames[k]
					var ver = fallbackVersion
					if (displayName != null) {
						val m = Regex("^(1(?:\\.\\d+)+)\\s+").find(displayName)
						if (m != null) ver = m.groupValues[1]
					}
					composedVersions[k] = ver
					allPairs.add(arrayOf(k, v, ver))
					if (target != v) allPairs.add(arrayOf(k, target, ver))
				}
			}
		}

		// Deduplicate, filter identity mappings, sort
		val seen = HashSet<String>()
		val deduped = mutableListOf<Array<String>>()
		allPairs.forEach { entry ->
			val key = "${entry[0]}|${entry[1]}"
			if (entry[1].isNotEmpty() && entry[0] != entry[1] && seen.add(key)) {
				deduped.add(entry)
			}
		}
		deduped.sortWith(compareBy({ it[0] }, { it[1] }))

		// Build placeholder ID lookup: for each unique placeholder, record its
		// numeric ID in each FROM version's registry. This lets us confirm identity
		// changes at runtime by comparing VB_ID_KEY values.
		val uniquePlaceholders = deduped.map { it[1] }.distinct().sorted()
		// Each entry: [placeholder, protocolTag, expectedId]
		val placeholderIdEntries = mutableListOf<Array<Any>>()
		for (step in steps) {
			val match = Regex("mapping-(.+?)to(.+?)\\.json").find(step) ?: continue
			val fromVer = match.groupValues[1]
			val toVer = match.groupValues[2]
			val fromUnderscore = fromVer.replace('.', '_')
			val toUnderscore = toVer.replace('.', '_')
			val protocolTag = "Protocol${fromUnderscore}To${toUnderscore}"
			val registry = fullRegistries[fromVer] ?: continue
			for (placeholder in uniquePlaceholders) {
				val idx = registry.indexOf(placeholder)
				if (idx >= 0) {
					placeholderIdEntries.add(arrayOf(placeholder, protocolTag, idx))
				}
			}
		}
		// Deduplicate (shouldn't be needed but safety)
		val pidSeen = HashSet<String>()
		val pidDeduped = placeholderIdEntries.filter { pidSeen.add("${it[0]}|${it[1]}") }

		val pkg = "me.hackware.client.systems.modules.categories.client"
		val javaPath = viaGenDir.get().asFile.toPath().resolve(pkg.replace('.', '/'))
		javaPath.toFile().mkdirs()

		// Split large arrays into chunks to avoid Java's 64KB method bytecode limit.
		val rawChunkSize = 400
		val pidChunkSize = 400

		val rawChunks = deduped.chunked(rawChunkSize)
		val pidChunks = pidDeduped.chunked(pidChunkSize)

		fun rawChunkMethod(idx: Int, chunk: List<Array<String>>): String {
			val body = chunk.joinToString(",\n") { "            { \"${it[0]}\", \"${it[1]}\", \"${it[2]}\" }" }
			return """
    private static String[][] rawChunk${idx}() {
        return new String[][] {
${body}
        };
    }"""
		}

		fun pidChunkMethod(idx: Int, chunk: List<Array<Any>>): String {
			val body = chunk.joinToString(",\n") { "            { \"${it[0]}\", \"${it[1]}\", ${it[2]} }" }
			return """
    private static Object[][] pidChunk${idx}() {
        return new Object[][] {
${body}
        };
    }"""
		}

		val rawMethods = rawChunks.mapIndexed { idx, chunk -> rawChunkMethod(idx, chunk) }.joinToString("\n")
		val pidMethods = pidChunks.mapIndexed { idx, chunk -> pidChunkMethod(idx, chunk) }.joinToString("\n")

		val rawMerge = (0 until rawChunks.size).joinToString(", ") { "rawChunk${it}()" }
		val pidMerge = (0 until pidChunks.size).joinToString(", ") { "pidChunk${it}()" }

		javaPath.resolve("ViaTweaksMappings.java").toFile().writeText("""
package ${pkg};

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * Auto-generated from ViaVersion/Mappings diff JSONs. Maps each placeholder
 * identifier that Via picks on older protocols back to the original 1.21.11+
 * item identifier it stood in for. Built by walking the chain
 * 1.21.11 → 1.21.9 → 1.21.7 → … → 1.12.
 *
 * Do not edit manually — regenerate via the {@code generateViaMappings}
 * Gradle task (delete {@code build/via-mappings-cache/} to force-refresh).
 */
public final class ViaTweaksMappings {

    // [original_id, placeholder_id, source_version] — split across helper methods
    private static final String[][] RAW = mergeRaw(${rawMerge});

    /**
     * Many upstream items collapse onto the same placeholder (e.g. both
     * {@code bolt_armor_trim_smithing_template} and
     * {@code flow_armor_trim_smithing_template} fall back to
     * {@code vex_armor_trim_smithing_template}). We keep all candidates
     * and disambiguate at lookup time using the synthetic CUSTOM_NAME
     * Via injects (e.g. "1.21 Bolt Armor Trim Smithing Template").
     */
    private static final Map<Item, Item[]> CANDIDATES = buildCandidates();

    /**
     * Maps each original item to the version it was introduced in (e.g.
     * mace → "1.21"). Derived from the step filename at generation time.
     */
    private static final Map<Item, String> ORIGIN_VERSIONS = buildOriginVersions();

    /** Single-arg form: returns the first candidate (chain order). */
    public static Item placeholderToOriginal(Item placeholder) {
        Item[] cands = CANDIDATES.get(placeholder);
        return cands == null ? null : cands[0];
    }

    /**
     * Disambiguating form. {@code customNameHint} should be the synthetic
     * CUSTOM_NAME Via injected (only trustworthy when the
     * {@code added_custom_name} marker is present); pass {@code null}
     * otherwise. When multiple originals share this placeholder we pick
     * the candidate whose registry path appears inside the normalised
     * hint, falling back to the first candidate.
     */
    public static Item placeholderToOriginal(Item placeholder, String customNameHint) {
        Item[] cands = CANDIDATES.get(placeholder);
        if (cands == null) return null;
        if (cands.length == 1 || customNameHint == null || customNameHint.isEmpty()) return cands[0];
        String norm = normalize(customNameHint);
        for (Item cand : cands) {
            Identifier id = BuiltInRegistries.ITEM.getKey(cand);
            if (id != null && norm.contains(id.getPath())) return cand;
        }
        return cands[0];
    }

    public static int size() {
        return CANDIDATES.size();
    }

    /** Number of upstream candidates registered for this placeholder. */
    public static int candidateCount(Item placeholder) {
        Item[] cands = CANDIDATES.get(placeholder);
        return cands == null ? 0 : cands.length;
    }

    /**
     * Returns the version string an item was introduced in (e.g. "1.21"
     * for mace), or {@code null} if the item isn't in our mapping table.
     */
    public static String getOriginVersion(Item original) {
        return ORIGIN_VERSIONS.get(original);
    }

    private static String normalize(String name) {
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) sb.append(c);
            else if (c >= 'A' && c <= 'Z') sb.append((char) (c + 32));
            else sb.append('_');
        }
        return sb.toString();
    }

    private static Map<Item, Item[]> buildCandidates() {
        Map<Item, List<Item>> tmp = new LinkedHashMap<>();
        for (String[] pair : RAW) {
            Item original    = lookup(pair[0]);
            Item placeholder = lookup(pair[1]);
            if (original == null || placeholder == null || original == placeholder) continue;
            tmp.computeIfAbsent(placeholder, k -> new ArrayList<>()).add(original);
        }
        Map<Item, Item[]> out = new HashMap<>();
        tmp.forEach((k, v) -> out.put(k, v.toArray(new Item[0])));
        return out;
    }

    private static Map<Item, String> buildOriginVersions() {
        Map<Item, String> map = new HashMap<>();
        for (String[] entry : RAW) {
            if (entry.length < 3 || entry[2].isEmpty()) continue;
            Item original = lookup(entry[0]);
            if (original != null) map.putIfAbsent(original, entry[2]);
        }
        return map;
    }

    private static Item lookup(String path) {
        try {
            Item item = BuiltInRegistries.ITEM.getValue(Identifier.fromNamespaceAndPath("minecraft", path));
            return (item == null || item == Items.AIR) ? null : item;
        } catch (Throwable t) {
            return null;
        }
    }

    // [placeholder_id, protocol_tag, expected_numeric_id] — split across helper methods
    private static final Object[][] PLACEHOLDER_ID_RAW = mergePid(${pidMerge});

    /**
     * Maps placeholder item → (protocolTag → expectedNumericId).
     * When VB_ID_KEY stores a value != expectedId, it confirms the item
     * underwent an identity change at that protocol step.
     */
    private static final Map<Item, Map<String, Integer>> PLACEHOLDER_IDS = buildPlaceholderIds();

    /**
     * Returns the expected numeric ID for a placeholder in the FROM version
     * of the given protocol step, or -1 if unknown.
     */
    public static int getExpectedPlaceholderId(Item placeholder, String protocolTag) {
        Map<String, Integer> stepIds = PLACEHOLDER_IDS.get(placeholder);
        if (stepIds == null) return -1;
        Integer id = stepIds.get(protocolTag);
        return id == null ? -1 : id;
    }

    private static Map<Item, Map<String, Integer>> buildPlaceholderIds() {
        Map<Item, Map<String, Integer>> map = new HashMap<>();
        for (Object[] row : PLACEHOLDER_ID_RAW) {
            Item placeholder = lookup((String) row[0]);
            if (placeholder == null) continue;
            String protocolTag = (String) row[1];
            int expectedId = (Integer) row[2];
            map.computeIfAbsent(placeholder, k -> new HashMap<>()).put(protocolTag, expectedId);
        }
        return map;
    }

    private static String[][] mergeRaw(String[][]... chunks) {
        int total = 0;
        for (String[][] c : chunks) total += c.length;
        String[][] out = new String[total][];
        int pos = 0;
        for (String[][] c : chunks) { System.arraycopy(c, 0, out, pos, c.length); pos += c.length; }
        return out;
    }

    private static Object[][] mergePid(Object[][]... chunks) {
        int total = 0;
        for (Object[][] c : chunks) total += c.length;
        Object[][] out = new Object[total][];
        int pos = 0;
        for (Object[][] c : chunks) { System.arraycopy(c, 0, out, pos, c.length); pos += c.length; }
        return out;
    }
${rawMethods}
${pidMethods}

    private ViaTweaksMappings() {}
}
""".trimStart())
		println("Generated ViaTweaksMappings.java (${deduped.size} entries, ${pidDeduped.size} placeholder IDs)")
	}
}
