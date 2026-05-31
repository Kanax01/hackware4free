package me.hackware.client.systems.modules.categories.client;

import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.google.common.collect.MapMaker;

import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/**
 * ViaTweaks — corrects the visual representation of items that ViaFabric
 * (or any ViaVersion derivative) has rewritten when translating between
 * protocol versions.
 *
 * <p>Detection: ViaBackwards' {@code BackwardsStructuredItemRewriter}
 * stores the original numeric item id under a flat custom_data key of the
 * form {@code VB|<ProtocolClassSimpleName>|id} (an {@code IntTag}) — only
 * when the item is <em>actually</em> rewritten. Other Via keys (such as
 * the per-protocol custom_data backup compound or
 * {@code VV|original_hashes}) are added to <em>any</em> item that had
 * custom_data, so they are not safe to gate on.</p>
 *
 * <p>Once we know an item was rewritten, we look up the placeholder in
 * {@link ViaTweaksMappings} (auto-generated at build time from the
 * upstream ViaVersion/Mappings diff JSONs) to pick the upstream item.
 * We can't decode the numeric id directly because it's keyed against the
 * spoofed protocol's item registry, not the native one.</p>
 */
public class ViaTweaks extends Module {

    private static ViaTweaks INSTANCE;
    public static ViaTweaks get() { return INSTANCE; }

    /**
     * Matches the per-protocol "original item id" backup key written by
     * {@code BackwardsStructuredItemRewriter#backupInconvertibleData}.
     * Presence of <em>any</em> such key on a stack means Via actually
     * rewrote the item (not just touched its data).
     */
    private static final Pattern VB_ID_KEY = Pattern.compile("VB\\|[A-Za-z0-9_]+\\|id");

    /**
     * Matches any per-protocol marker ViaVersion/ViaBackwards stamps onto
     * custom_data (both {@code VV|Protocol...} and {@code VB|Protocol...}
     * variants, with or without a {@code |subkey} suffix). Used as the
     * weaker gate for trim restoration: presence of <em>any</em> Via
     * protocol marker means the stack crossed a rewriter, even when the
     * item identity wasn't substituted.
     */
    private static final Pattern VIA_PROTOCOL_KEY =
        Pattern.compile("V[BV]\\|Protocol[A-Za-z0-9_]+(?:\\|.*)?");

    /**
     * Matches the per-protocol "added_custom_name" flag Via sets when it
     * gives the placeholder a synthetic CUSTOM_NAME (e.g. "1.21 Ominous
     * Bottle"). Via only adds it when the user hadn't already named the
     * item, so it's always safe to strip when present.
     */
    private static final Pattern VB_ADDED_NAME_KEY = Pattern.compile("VB\\|[A-Za-z0-9_]+\\|added_custom_name");

    /**
     * ViaBackwards prefixes synthetic names with "1.<major>" or
     * "1.<major>.<minor>(.<patch>)" followed by a space, then the item's
     * natural display name (e.g. "1.21 Waxed Oxidized Copper Grate" or
     * "1.21.4 Bogged Spawn Egg"). Strip that prefix to recover the bare
     * display name we can normalise into a registry id.
     */
    private static final Pattern VB_NAME_PREFIX = Pattern.compile("^1(?:\\.\\d+)+\\s+(.+)$");

    /**
     * Snapshot of the bits of an {@link ItemStack} we mutate when swapping
     * the placeholder out for the upstream item — kept so we can fully
     * revert when the module is disabled, instead of forcing a relog.
     *
     * <p>Identity-keyed via {@link MapMaker#weakKeys()} so dead stacks are
     * collected automatically; we never resurrect strong references to
     * stacks that already left the inventory.</p>
     */
    private record SwapRecord(
        Item placeholder,
        boolean hadItemModel,
        Identifier prevItemModel,
        boolean hadCustomName,
        Component prevCustomName,
        boolean hadItemName,
        Component prevItemName,
        boolean hadTrim,
        net.minecraft.world.item.equipment.trim.ArmorTrim prevTrim
    ) {}

    private static final Map<ItemStack, SwapRecord> SWAPPED =
        new MapMaker().weakKeys().makeMap();

    /**
     * Negative cache: identity set of stacks we've already inspected and
     * found nothing to swap on. Without this, the {@code getComponents}
     * mixin runs the full {@link #maybeSwapItem} pipeline (including a
     * CUSTOM_DATA {@code copyTag()}) on <em>every</em> component read for
     * <em>every</em> stack on screen — that's millions of calls per
     * second and crushes FPS to single digits. Weak-keyed so dead stacks
     * are reaped automatically.
     */
    private static final Set<ItemStack> CHECKED =
        java.util.Collections.newSetFromMap(new MapMaker().weakKeys().<ItemStack, Boolean>makeMap());

    /**
     * Re-entry guard. {@link #maybeSwapItem} reads several data components
     * via {@link ItemStack#get(net.minecraft.core.component.DataComponentType)}
     * — and our component-read mixin re-invokes {@code maybeSwapItem} so
     * Via's per-tick freshly-decoded stacks get patched up <em>before</em>
     * {@link net.minecraft.client.renderer.item.ItemModelResolver} reads
     * {@code ITEM_MODEL} (otherwise the renderer briefly draws the Via
     * placeholder model on the first frame after each inventory packet,
     * causing a per-tick flicker). The guard prevents that mixin from
     * trampolining back into us recursively.
     */
    private static final ThreadLocal<Boolean> IN_SWAP = ThreadLocal.withInitial(() -> Boolean.FALSE);

    /**
     * Identity set of patterns we've successfully (re-)registered into the
     * current world's {@code TRIM_PATTERN} registry. ViaFabricPlus strips
     * future-version patterns from the synced dynamic registry, which
     * leaves {@code SelectItemModel}'s component=trim cases unable to
     * resolve their pattern Holder — the case gets silently dropped from
     * the runtime swap map and our restored trim falls through to the
     * pack's material-only fallback model. Registering the pattern back
     * into the live {@link net.minecraft.core.MappedRegistry} gives us a
     * proper {@link net.minecraft.core.Holder.Reference} that equals the
     * one the pack's case codec produces after registration, so the
     * inner select matches and the correct nested model is picked.
     *
     * <p>Cleared in {@link #onDisable}. Keyed by identifier so each
     * pattern is registered at most once per session.</p>
     */
    private static final Set<Identifier> REGISTERED_PATTERNS =
        java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    /** Reflective handle to {@link net.minecraft.core.MappedRegistry}.frozen. */
    private static volatile java.lang.reflect.Field MAPPED_REGISTRY_FROZEN;
    /** Reflective handle to {@code ClientPacketListener.cacheSlots}. */
    private static volatile java.lang.reflect.Field CONNECTION_CACHE_SLOTS;

    /**
     * Called from the component-read mixin. Hot path — must be cheap.
     * Fast-fails on re-entry, on the negative cache, when the module is
     * disabled, and on stacks without any custom_data (the only signal
     * Via leaves on rewritten items). Only otherwise does it run the
     * full swap pipeline; afterwards the stack is recorded in either
     * {@link #SWAPPED} or {@link #CHECKED} so subsequent component reads
     * are O(1) weak-map lookups.
     */
    public static void ensureSwapped(ItemStack stack) {
        if (IN_SWAP.get()) return;
        if (stack == null || stack.isEmpty()) return;
        if (CHECKED.contains(stack) || SWAPPED.containsKey(stack)) return;
        ViaTweaks self = INSTANCE;
        if (self == null || !self.isEnabled()) return;
        // Set the guard before any DataComponentHolder read — stack.has
        // and stack.get both funnel through getComponents(), which would
        // re-enter this mixin recursively otherwise.
        IN_SWAP.set(Boolean.TRUE);
        try {
            if (!stack.has(DataComponents.CUSTOM_DATA)) {
                CHECKED.add(stack);
                return;
            }
            doMaybeSwapItem(stack);
        } finally {
            IN_SWAP.set(Boolean.FALSE);
        }
        if (!SWAPPED.containsKey(stack)) CHECKED.add(stack);
    }

    /**
     * Returns the "1.X(.Y)" version label that ViaBackwards prefixed onto
     * the stack's synthetic CUSTOM_NAME, or {@code null} if the stack
     * wasn't rewritten or never carried a usable synthetic name.
     *
     * <p>Looks at the live CUSTOM_NAME first (works for stacks we haven't
     * swapped, e.g. when the module is disabled), and falls back to the
     * pre-swap snapshot we recorded so swapped stacks still report their
     * origin version.</p>
     */
    public static String getViaVersionLabel(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;

        // Only label stacks where Via actually had to alter something we
        // care about:
        //  - VB|*|id marker → item identity was rewritten
        //  - SWAPPED record → we restored an item identity or trim
        //  - Trim backup in custom_data alongside a VIA_PROTOCOL_KEY →
        //    Via stripped a trim the spoofed protocol couldn't represent
        // The broader VV/VB protocol markers alone are NOT enough — they
        // get stamped onto any stack that crossed a protocol boundary
        // (e.g. a vanilla iron-trimmed netherite chestplate on a 1.20.5
        // connection), which would otherwise mis-label perfectly native
        // items.
        CompoundTag tag = readCustomDataTag(stack);
        boolean hasIdMarker = tag != null && hasKeyMatching(tag, VB_ID_KEY);
        SwapRecord rec = SWAPPED.get(stack);
        boolean hasTrimBackup = tag != null && hasKeyMatching(tag, VIA_PROTOCOL_KEY)
            && tag.getCompound("Trim").map(t -> !t.isEmpty()).orElse(false);
        if (!hasIdMarker && rec == null && !hasTrimBackup) return null;

        Component live = stack.get(DataComponents.CUSTOM_NAME);
        String fromLive = extractVersionPrefix(live);
        if (fromLive != null) return fromLive;

        // Authoritative: if the item identity was rewritten and the module
        // is active (so rawItem is the resolved original, not the
        // placeholder), use the build-time version from the itemnames
        // section — it has correct retail versions (e.g. "1.21" for mace)
        // unlike VB's synthetic CUSTOM_NAME which uses protocol step names
        // (e.g. "1.20.5 Mace"). Must come BEFORE the snapshot check since
        // the snapshot carries the less-accurate protocol step version.
        if (hasIdMarker && INSTANCE != null && INSTANCE.isEnabled()) {
            String mappedVersion = ViaTweaksMappings.getOriginVersion(rawItem(stack));
            if (mappedVersion != null) return mappedVersion;
        }

        String fromSnapshot = rec != null ? extractVersionPrefix(rec.prevCustomName()) : null;
        if (fromSnapshot != null) return fromSnapshot;

        // Last resort: parse the protocol class names from the VB|*|id /
        // VV|Protocol* keys themselves (e.g. "VB|Protocol1_20_5To1_20_3|id"
        // or "VV|Protocol1_20_3To1_20_5"). For trim-only restorations
        // there's never a synthetic CUSTOM_NAME, so this is the primary
        // path.
        return tag != null ? extractVersionFromProtocolKeys(tag) : null;
    }

    /**
     * Pull the "from" version out of every {@code VB|Protocol<FROM>To<TO>|id}
     * key on the stack and return the highest one. The rewriter that
     * downgrades the item (so {@code 1.20.5 → 1.20.3} for a heavy_core)
     * stamps the FROM-version marker — i.e. the version the item was
     * added in — which is exactly what we want to display.
     */
    private static String extractVersionFromProtocolKeys(CompoundTag tag) {
        int[] best = null;
        java.util.regex.Pattern protoNamePattern =
            java.util.regex.Pattern.compile("Protocol(\\d+(?:_\\d+){1,3})To(\\d+(?:_\\d+){1,3})");
        for (String key : tag.keySet()) {
            // Accept both forms:
            //  - "VB|Protocol<FROM>To<TO>|id"  (id-rewrite marker; FROM is
            //    the version the item was added in)
            //  - "VV|Protocol<FROM>To<TO>"    (forward-direction marker;
            //    TO is the version the new feature lives in)
            // For tooltip purposes we want whichever mention is highest —
            // it's the version the item's feature originates from.
            if (!VIA_PROTOCOL_KEY.matcher(key).matches() && !VB_ID_KEY.matcher(key).matches()) continue;
            int firstPipe = key.indexOf('|');
            int secondPipe = key.indexOf('|', firstPipe + 1);
            String protoClass = (secondPipe < 0)
                ? key.substring(firstPipe + 1)
                : key.substring(firstPipe + 1, secondPipe);
            java.util.regex.Matcher m = protoNamePattern.matcher(protoClass);
            if (!m.matches()) continue;
            int[] from = parseUnderscoreVersion(m.group(1));
            int[] to = parseUnderscoreVersion(m.group(2));
            int[] candidate = (from != null && (to == null || compareVersionParts(from, to) >= 0)) ? from : to;
            if (candidate == null) continue;
            if (best == null || compareVersionParts(candidate, best) > 0) best = candidate;
        }
        if (best == null) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < best.length; i++) {
            if (i > 0) sb.append('.');
            sb.append(best[i]);
        }
        return sb.toString();
    }

    private static int[] parseUnderscoreVersion(String raw) {
        String[] tokens = raw.split("_");
        int[] out = new int[tokens.length];
        try {
            for (int i = 0; i < tokens.length; i++) out[i] = Integer.parseInt(tokens[i]);
        } catch (NumberFormatException e) {
            return null;
        }
        return out;
    }

    private static int compareVersionParts(int[] a, int[] b) {
        int len = Math.max(a.length, b.length);
        for (int i = 0; i < len; i++) {
            int av = i < a.length ? a[i] : 0;
            int bv = i < b.length ? b[i] : 0;
            if (av != bv) return Integer.compare(av, bv);
        }
        return 0;
    }

    private static String extractVersionPrefix(Component component) {
        if (component == null) return null;
        String s = component.getString();
        if (s == null || s.isEmpty()) return null;
        java.util.regex.Matcher m = VB_NAME_PREFIX.matcher(s);
        if (!m.matches()) return null;
        int sp = s.indexOf(' ');
        return sp > 0 ? s.substring(0, sp) : null;
    }

    public ViaTweaks() {
        super("ViaTweaks", "Corrects items that ViaFabric rewrites between protocol versions.", Category.UTILITY);
        INSTANCE = this;
    }

    @Override
    protected void onDisable() {
        // Revert every stack we mutated so the user sees the original
        // server-side representation again without needing to relog.
        for (Map.Entry<ItemStack, SwapRecord> entry : SWAPPED.entrySet()) {
            ItemStack stack = entry.getKey();
            SwapRecord rec = entry.getValue();
            if (stack == null || rec == null) continue;

            ((me.hackware.client.mixin.ItemStackAccessor) (Object) stack).hackware$setItemField(rec.placeholder());

            if (rec.hadItemModel()) {
                stack.set(DataComponents.ITEM_MODEL, rec.prevItemModel());
            } else {
                stack.remove(DataComponents.ITEM_MODEL);
            }
            if (rec.hadCustomName()) {
                stack.set(DataComponents.CUSTOM_NAME, rec.prevCustomName());
            }
            if (rec.hadItemName()) {
                stack.set(DataComponents.ITEM_NAME, rec.prevItemName());
            } else {
                stack.remove(DataComponents.ITEM_NAME);
            }
            if (rec.hadTrim()) {
                stack.set(DataComponents.TRIM, rec.prevTrim());
            } else {
                stack.remove(DataComponents.TRIM);
            }
        }
        SWAPPED.clear();
        CHECKED.clear();
        REGISTERED_PATTERNS.clear();
    }

    /**
     * Item-side identity swap. When ViaBackwards has rewritten a stack
     * (detected via the {@code VB|*|id} custom_data marker) and we know
     * the upstream item for the placeholder, rewrite the stack's
     * underlying {@code item} field to the upstream item and return it,
     * so subsequent reads (advanced tooltips, model resolution, render
     * state caches) see the real id natively. Returns {@code null} when
     * no swap is needed so the mixin can leave vanilla behaviour intact.
     *
     * <p>The rewrite is idempotent — once the field has been set to the
     * upstream item, {@code ViaTweaksMappings.placeholderToOriginal} on
     * the upstream returns {@code null}, so subsequent calls short-circuit
     * and reuse the stored value.</p>
     *
     * <p>ViaVersion's outbound item rewriter re-maps any upstream id back
     * to the protocol's placeholder before it reaches the server, so
     * mutating the field is safe for inventory interactions.</p>
     */
    public static Item maybeSwapItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        if (IN_SWAP.get()) return null;
        // Short-circuit on either cache: if we already inspected this stack
        // and either swapped its item field or proved it doesn't need a
        // swap, skip the pipeline. Without the SWAPPED check, every
        // subsequent getItem() call would re-run resolveOriginal against
        // the already-swapped item, and chain-composed mapping entries
        // (e.g. trial_key↔ominous_trial_key being valid placeholder
        // entries on different protocol steps) would toggle the field
        // back and forth every frame, producing a per-tick flicker.
        if (CHECKED.contains(stack) || SWAPPED.containsKey(stack)) return null;
        ViaTweaks self = INSTANCE;
        if (self == null || !self.isEnabled()) return null;
        IN_SWAP.set(Boolean.TRUE);
        Item result;
        try {
            if (!stack.has(DataComponents.CUSTOM_DATA)) {
                CHECKED.add(stack);
                return null;
            }
            result = doMaybeSwapItem(stack);
        } finally {
            IN_SWAP.set(Boolean.FALSE);
        }
        if (!SWAPPED.containsKey(stack)) CHECKED.add(stack);
        return result;
    }

    private static Item doMaybeSwapItem(ItemStack stack) {
        Item placeholder = rawItem(stack);

        CompoundTag customDataTag = readCustomDataTag(stack);
        if (customDataTag == null) return null;

        // Item-identity swap path: only when ViaBackwards stamped the
        // strict "VB|*|id" marker, which signals an actual id rewrite.
        Item original = null;
        if (hasKeyMatching(customDataTag, VB_ID_KEY)) {
            Item resolved = resolveOriginal(stack, placeholder, customDataTag);
            if (resolved != null && resolved != placeholder) original = resolved;
        }

        // Fallback for container-internal items: ViaBackwards sometimes
        // omits the strict VB|*|id marker on items nested inside a
        // minecraft:container component, but still stamps a VV/VB
        // protocol key and a synthetic "1.X.Y <Name>" CUSTOM_NAME.
        // Attempt resolution from the name when the strict path didn't
        // fire. Uses isViaSyntheticName to reject player anvil renames.
        if (original == null && hasKeyMatching(customDataTag, VIA_PROTOCOL_KEY)) {
            Component cn = stack.get(DataComponents.CUSTOM_NAME);
            if (isViaSyntheticName(cn, customDataTag)) {
                Item byName = lookupByDisplayName(cn.getString());
                if (byName != null && byName != placeholder) original = byName;
            }
        }

        // Trim restore path: stuff a future-version trim back onto the
        // armor when Via parked it in custom_data because the spoofed
        // protocol can't represent the new pattern. Gates on any
        // VV/VB protocol marker so we never invent a TRIM component for
        // unrelated stacks that happen to carry a "Trim" subkey.
        net.minecraft.world.item.equipment.trim.ArmorTrim newTrim = null;
        if (hasKeyMatching(customDataTag, VIA_PROTOCOL_KEY) && !stack.has(DataComponents.TRIM)) {
            CompoundTag trimSub = customDataTag.getCompound("Trim").orElse(null);
            if (trimSub != null && !trimSub.isEmpty()) {
                newTrim = buildTrimFromTag(trimSub);
            }
        }

        if (original == null && newTrim == null) return null;

        // Snapshot the bits we're about to mutate so onDisable can revert
        // without a relog. Once recorded, we never overwrite the entry —
        // subsequent calls into this method short-circuit because the
        // ITEM_MODEL/TRIM components already reflect our changes.
        if (!SWAPPED.containsKey(stack)) {
            boolean hadItemModel = stack.has(DataComponents.ITEM_MODEL);
            Identifier prevItemModel = hadItemModel ? stack.get(DataComponents.ITEM_MODEL) : null;
            boolean hadCustomName = stack.has(DataComponents.CUSTOM_NAME);
            Component prevCustomName = hadCustomName ? stack.get(DataComponents.CUSTOM_NAME) : null;
            boolean hadItemName = stack.has(DataComponents.ITEM_NAME);
            Component prevItemName = hadItemName ? stack.get(DataComponents.ITEM_NAME) : null;
            boolean hadTrim = stack.has(DataComponents.TRIM);
            net.minecraft.world.item.equipment.trim.ArmorTrim prevTrim =
                hadTrim ? stack.get(DataComponents.TRIM) : null;
            SWAPPED.put(stack, new SwapRecord(
                placeholder, hadItemModel, prevItemModel,
                hadCustomName, prevCustomName,
                hadItemName, prevItemName,
                hadTrim, prevTrim
            ));
        }

        if (original != null) {
            // Persist the swap so the very next read sees the upstream item
            // directly — prevents single-frame flashes when render-state
            // caches re-read the field rather than calling getItem().
            ((me.hackware.client.mixin.ItemStackAccessor) (Object) stack).hackware$setItemField(original);

            // ViaBackwards also writes a `minecraft:item_model` data component
            // pointing at the placeholder's model (e.g. wither_skeleton_skull)
            // so the downgraded client still renders the placeholder visual.
            // Now that we've swapped to the upstream item, point that override
            // at the upstream id (which matches the upstream item's default
            // model) so both component-driven and item-driven render paths
            // agree — otherwise removing the patch sets a *removal* override
            // that hides even the upstream item's base model.
            net.minecraft.resources.Identifier upstreamId =
                net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(original);
            if (upstreamId != null) {
                stack.set(DataComponents.ITEM_MODEL, upstreamId);
            }
            // Strip the synthetic CUSTOM_NAME: only when confirmed as
            // Via-injected (VB_ADDED_NAME_KEY or non-empty style).
            // Never strip player anvil renames.
            Component cn = stack.get(DataComponents.CUSTOM_NAME);
            if (isViaSyntheticName(cn, customDataTag)) {
                stack.remove(DataComponents.CUSTOM_NAME);
            }

            // Override ITEM_NAME on the stack so code reading directly
            // from the component map (e.g. Item.getName(ItemStack)) sees
            // the upstream item's name instead of the placeholder's.
            // Without this, the PatchedDataComponentMap prototype still
            // references the placeholder's defaults after a field swap.
            stack.set(DataComponents.ITEM_NAME, original.getName());
        }

        if (newTrim != null) {
            stack.set(DataComponents.TRIM, newTrim);
        }

        return original;
    }

    /**
     * Reconstruct an {@link net.minecraft.world.item.equipment.trim.ArmorTrim}
     * from the {@code Trim:{material,pattern}} compound Via parks in
     * custom_data when the spoofed protocol predates the trim variant.
     *
     * <p>For the pattern we deliberately bypass the registry lookup when
     * it fails: ViaFabricPlus filters newer patterns (e.g. {@code flow},
     * {@code bolt}) out of the network-synced {@code TRIM_PATTERN} registry
     * because the spoofed protocol can't represent them, but the client
     * still has the texture assets baked in. The renderer only reads
     * {@code pattern().value().assetId()} and {@code decal()}, so a direct
     * holder constructed from the asset id renders correctly without ever
     * needing a registry entry.</p>
     */
    private static net.minecraft.world.item.equipment.trim.ArmorTrim buildTrimFromTag(CompoundTag trimTag) {
        String materialId = trimTag.getStringOr("material", "");
        String patternId = trimTag.getStringOr("pattern", "");
        if (materialId.isEmpty() || patternId.isEmpty()) return null;

        Identifier matIdent = parseId(materialId);
        Identifier patIdent = parseId(patternId);
        if (matIdent == null || patIdent == null) return null;

        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        net.minecraft.core.RegistryAccess access = mc.level != null ? mc.level.registryAccess() : null;
        if (access == null) return null;

        // Material lookup: in practice the materials Via parks here
        // (amethyst, diamond, etc.) are always present in the registry,
        // because they predate the spoofed protocol. Construct one
        // synthetically only if the registry surprisingly lacks it.
        net.minecraft.core.Holder<net.minecraft.world.item.equipment.trim.TrimMaterial> matHolder = null;
        net.minecraft.core.Registry<net.minecraft.world.item.equipment.trim.TrimMaterial> matReg =
            access.lookup(net.minecraft.core.registries.Registries.TRIM_MATERIAL).orElse(null);
        if (matReg != null) {
            matHolder = matReg.get(matIdent).orElse(null);
        }
        if (matHolder == null) return null;

        // Pattern lookup: prefer the registry, but fall back to a direct
        // holder so future-version patterns still render visually even
        // when ViaFabricPlus stripped them from the registry sync.
        net.minecraft.core.Holder<net.minecraft.world.item.equipment.trim.TrimPattern> patHolder = null;
        net.minecraft.core.Registry<net.minecraft.world.item.equipment.trim.TrimPattern> patReg =
            access.lookup(net.minecraft.core.registries.Registries.TRIM_PATTERN).orElse(null);
        if (patReg != null) {
            patHolder = patReg.get(patIdent).orElse(null);
        }
        if (patHolder == null) {
            // Mirror the description vanilla uses for registered patterns
            // (`trim_pattern.<namespace>.<path>`) so the tooltip's pattern
            // line still renders. decal=false is correct for every
            // post-1.20.5 pattern Via currently downgrades.
            String descKey = "trim_pattern." + patIdent.getNamespace() + "." + patIdent.getPath();
            net.minecraft.world.item.equipment.trim.TrimPattern value =
                new net.minecraft.world.item.equipment.trim.TrimPattern(
                    patIdent, net.minecraft.network.chat.Component.translatable(descKey), false
                );

            // Try to register the pattern back into the world's
            // TRIM_PATTERN registry so the pack's `select component=trim`
            // case map resolves to the same Holder.Reference we hand the
            // stack. Holder.direct works for the worn-armor renderer
            // (which only reads pattern.value().assetId()) but the
            // inventory model select compares via Holder.equals, and
            // Holder.Direct never equals a Holder.Reference.
            net.minecraft.core.Holder.Reference<net.minecraft.world.item.equipment.trim.TrimPattern> registered =
                tryRegisterPattern(patReg, patIdent, value);
            if (registered != null) {
                patHolder = registered;
            } else {
                patHolder = net.minecraft.core.Holder.direct(value);
            }
        }

        return new net.minecraft.world.item.equipment.trim.ArmorTrim(matHolder, patHolder);
    }

    /**
     * Unfreeze the world's {@code TRIM_PATTERN} registry just long enough
     * to inject a missing pattern, then refreeze and invalidate the
     * connection's {@code CacheSlot} list so the renderer's baked
     * select-map gets rebuilt with the new case included. Returns the
     * registered {@link net.minecraft.core.Holder.Reference} on success,
     * or {@code null} if the registry isn't a {@code MappedRegistry}
     * (e.g. wrapped by another mod) or reflection blew up.
     */
    private static net.minecraft.core.Holder.Reference<net.minecraft.world.item.equipment.trim.TrimPattern>
    tryRegisterPattern(
        net.minecraft.core.Registry<net.minecraft.world.item.equipment.trim.TrimPattern> registry,
        Identifier patIdent,
        net.minecraft.world.item.equipment.trim.TrimPattern value
    ) {
        if (!(registry instanceof net.minecraft.core.MappedRegistry<?> mapped)) {
            return null;
        }
        if (!REGISTERED_PATTERNS.add(patIdent)) {
            // Already registered this session — just re-read the holder.
            net.minecraft.core.Holder.Reference<net.minecraft.world.item.equipment.trim.TrimPattern> reread =
                (net.minecraft.core.Holder.Reference<net.minecraft.world.item.equipment.trim.TrimPattern>)
                    registry.get(patIdent).orElse(null);
            return reread;
        }
        try {
            java.lang.reflect.Field frozenField = MAPPED_REGISTRY_FROZEN;
            if (frozenField == null) {
                frozenField = findBooleanField(mapped.getClass(), "frozen");
                if (frozenField == null) {
                    throw new NoSuchFieldException(
                        "no boolean instance field on " + mapped.getClass().getName());
                }
                frozenField.setAccessible(true);
                MAPPED_REGISTRY_FROZEN = frozenField;
            }

            boolean wasFrozen = frozenField.getBoolean(mapped);
            frozenField.setBoolean(mapped, false);
            try {
                @SuppressWarnings("unchecked")
                net.minecraft.core.MappedRegistry<net.minecraft.world.item.equipment.trim.TrimPattern> typedReg =
                    (net.minecraft.core.MappedRegistry<net.minecraft.world.item.equipment.trim.TrimPattern>) mapped;
                net.minecraft.resources.ResourceKey<net.minecraft.world.item.equipment.trim.TrimPattern> key =
                    net.minecraft.resources.ResourceKey.create(
                        net.minecraft.core.registries.Registries.TRIM_PATTERN, patIdent);
                net.minecraft.core.Holder.Reference<net.minecraft.world.item.equipment.trim.TrimPattern> ref =
                    typedReg.register(key, value, net.minecraft.core.RegistrationInfo.BUILT_IN);
                invalidateSelectModelCaches();
                return ref;
            } finally {
                frozenField.setBoolean(mapped, wasFrozen);
            }
        } catch (Throwable t) {
            REGISTERED_PATTERNS.remove(patIdent);
            return null;
        }
    }

    /**
     * Wipe the connection's {@code cacheSlots} so any
     * {@link net.minecraft.client.renderer.item.SelectItemModel} that has
     * already baked its case map re-bakes it with the newly-registered
     * pattern included. Without this the renderer keeps using the stale
     * map that omits the case we just added.
     */
    private static void invalidateSelectModelCaches() {
        try {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            net.minecraft.client.multiplayer.ClientPacketListener connection = mc.getConnection();
            if (connection == null) return;

            java.lang.reflect.Field slotsField = CONNECTION_CACHE_SLOTS;
            if (slotsField == null) {
                slotsField = findFieldByType(connection.getClass(), java.util.List.class, "cacheSlots");
                if (slotsField == null) return;
                slotsField.setAccessible(true);
                CONNECTION_CACHE_SLOTS = slotsField;
            }

            Object raw = slotsField.get(connection);
            if (!(raw instanceof java.util.List<?> slots)) return;
            for (Object weakRef : slots) {
                if (!(weakRef instanceof java.lang.ref.WeakReference<?> wr)) continue;
                Object slot = wr.get();
                if (slot instanceof net.minecraft.client.multiplayer.CacheSlot<?, ?> cs) {
                    cs.clear();
                }
            }
        } catch (Throwable t) {
            // silently ignore
        }
    }

    /** Find a single boolean instance field on the given class, walking up
     *  the class hierarchy. Tries {@code preferredName} first (works under
     *  Mojang mappings); falls back to the only declared boolean instance
     *  field on each class in the chain (works under intermediary mappings
     *  where the field name is {@code field_XXXXX}). Returns {@code null}
     *  if there are zero or multiple candidates and the preferred name
     *  doesn't resolve. */
    private static java.lang.reflect.Field findBooleanField(Class<?> cls, String preferredName) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(preferredName);
                if (f.getType() == boolean.class
                    && !java.lang.reflect.Modifier.isStatic(f.getModifiers())) return f;
            } catch (NoSuchFieldException ignored) {}

            java.lang.reflect.Field only = null;
            int matches = 0;
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                if (f.getType() != boolean.class) continue;
                only = f;
                matches++;
            }
            if (matches == 1) return only;
        }
        return null;
    }

    /** Find a field of {@code rawType} on the class hierarchy. Tries
     *  {@code preferredName} first; if absent, falls back to the only
     *  declared instance field with that raw type on each class in the
     *  chain. Returns {@code null} if ambiguous or missing. */
    private static java.lang.reflect.Field findFieldByType(Class<?> cls, Class<?> rawType, String preferredName) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(preferredName);
                if (rawType.isAssignableFrom(f.getType())
                    && !java.lang.reflect.Modifier.isStatic(f.getModifiers())) return f;
            } catch (NoSuchFieldException ignored) {}

            java.lang.reflect.Field only = null;
            int matches = 0;
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                if (!rawType.isAssignableFrom(f.getType())) continue;
                // Prefer fields whose generic parameter mentions CacheSlot.
                String generic = f.getGenericType().toString();
                if (generic.contains("CacheSlot") || generic.contains("class_9988")) return f;
                only = f;
                matches++;
            }
            if (matches == 1) return only;
        }
        return null;
    }

    /** Parse a registry id, defaulting to the {@code minecraft} namespace. */
    private static Identifier parseId(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        Identifier parsed = Identifier.tryParse(raw);
        if (parsed != null) return parsed;
        try {
            return Identifier.fromNamespaceAndPath("minecraft", raw);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Reads the underlying {@code item} field directly without going through
     * {@link ItemStack#getItem()} — necessary inside {@link #maybeSwapItem}
     * to avoid re-entering our own override.
     */
    private static Item rawItem(ItemStack stack) {
        return ((me.hackware.client.mixin.ItemStackAccessor) (Object) stack).hackware$getItemField();
    }

    /**
     * Static entry point called from the item-render mixin. Returns the
     * stack to actually use for model resolution: the original if the
     * module is off / the stack wasn't rewritten by Via, or a transmuted
     * copy pointing at the upstream item if a rewrite is detected.
     */
    public static ItemStack maybeRestoreDisplayStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return stack;
        ViaTweaks self = INSTANCE;
        if (self == null || !self.isEnabled()) return stack;

        Item placeholder = rawItem(stack);
        CompoundTag customDataTag = readCustomDataTag(stack);
        if (customDataTag == null) return stack;
        // Accept either the strict VB|*|id marker or the weaker
        // VIA_PROTOCOL_KEY (container-internal items).
        if (!hasKeyMatching(customDataTag, VB_ID_KEY) && !hasKeyMatching(customDataTag, VIA_PROTOCOL_KEY)) return stack;

        // Try strict resolution first; fall back to name-based for
        // container-internal items that lack the VB|*|id marker.
        Item original = resolveOriginal(stack, placeholder, customDataTag);
        if (original == null || original == placeholder) {
            Component cn = stack.get(DataComponents.CUSTOM_NAME);
            if (isViaSyntheticName(cn, customDataTag)) {
                Item byName = lookupByDisplayName(cn.getString());
                if (byName != null && byName != placeholder) original = byName;
            }
        }
        if (original == null || original == placeholder) return stack;

        // transmuteCopy preserves the CustomData (so downstream code that
        // inspects the VB marker still sees it) and every other component;
        // only the item identity changes.
        ItemStack restored = stack.transmuteCopy(original, stack.getCount());

        // Strip the synthetic CUSTOM_NAME only when confirmed Via-injected.
        Component cn = restored.get(DataComponents.CUSTOM_NAME);
        if (isViaSyntheticName(cn, customDataTag)) {
            restored.remove(DataComponents.CUSTOM_NAME);
        }
        // Override ITEM_NAME so the transmuted copy's component map reports
        // the upstream name (transmuteCopy inherits the original prototype).
        restored.set(DataComponents.ITEM_NAME, original.getName());
        return restored;
    }

    /**
     * Tooltip-side counterpart to {@link #maybeRestoreDisplayStack}. The
     * model swap only fixes the icon; the tooltip's first line still
     * reads {@code stack.getHoverName()}, which returns the synthetic
     * {@code CUSTOM_NAME} Via injected (e.g. "1.21 Ominous Bottle"). If
     * the {@code added_custom_name} marker is present we tell callers to
     * fall back to {@code getItemName()} — the native translation key of
     * the upstream item (after resolving the placeholder).
     *
     * <p>Returns {@code null} when no override is needed, so the mixin
     * can leave vanilla behaviour intact.</p>
     */
    public static Component maybeOverrideHoverName(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        ViaTweaks self = INSTANCE;
        if (self == null || !self.isEnabled()) return null;

        CompoundTag customDataTag = readCustomDataTag(stack);
        if (customDataTag == null) return null;
        // Gate on either the strict VB|*|id marker or the weaker
        // VIA_PROTOCOL_KEY (for container-internal items that lack the
        // strict marker but still carry a synthetic name).
        boolean hasIdKey = hasKeyMatching(customDataTag, VB_ID_KEY);
        if (!hasIdKey && !hasKeyMatching(customDataTag, VIA_PROTOCOL_KEY)) return null;

        Item placeholder = rawItem(stack);

        // Path 1: stack was already swapped by maybeSwapItem.
        // rawItem is now the upstream item and the synthetic CUSTOM_NAME
        // has been wiped — but Via also writes an ITEM_NAME component
        // pointing at the placeholder, which vanilla picks up via
        // Item#getName(ItemStack). Override to the upstream display name
        // so e.g. heavy_core doesn't render as "Wither Skeleton Skull".
        //
        // Exception: if a live CUSTOM_NAME is still present and is NOT
        // Via's "1.X(.Y) Foo" synthetic shape, it's the player's anvil
        // rename — let vanilla pick it up so user-given names take
        // precedence over the upstream display name.
        if (SWAPPED.containsKey(stack)) {
            Component liveName = stack.get(DataComponents.CUSTOM_NAME);
            if (liveName != null && extractVersionPrefix(liveName) == null) return null;
            return placeholder.getName();
        }

        // Path 2: not yet swapped, or swap failed. Only override when the
        // live CUSTOM_NAME is Via's synthetic "1.X(.Y) <Name>" form AND
        // confirmed as Via-set (not a player anvil rename).
        Component liveName = stack.get(DataComponents.CUSTOM_NAME);
        if (!isViaSyntheticName(liveName, customDataTag)) return null;

        // Use the upstream item's name where possible; otherwise the
        // placeholder's own name is still better than the "1.21 X" prefix.
        Item original = resolveOriginal(stack, placeholder, customDataTag);
        // Fallback: resolve from the synthetic display name directly
        // (container-internal items whose placeholder isn't in the table).
        if (original == null || original == placeholder) {
            original = lookupByDisplayName(liveName.getString());
        }
        Item display = (original != null && original != placeholder) ? original : placeholder;
        return display.getName();
    }

    private static CompoundTag readCustomDataTag(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        // copyTag() is the only public read path on this mapping; we've
        // already gated on the item being a known placeholder so this only
        // runs for a tiny set of items.
        CompoundTag tag = data.copyTag();
        return tag.isEmpty() ? null : tag;
    }

    /**
     * Centralised placeholder → upstream resolution. Caller must have
     * already verified the stack carries a {@code VB|*|id} marker.
     *
     * <p>Strategy: the synthetic CUSTOM_NAME ViaBackwards injects (e.g.
     * "1.21 Waxed Oxidized Copper Grate") encodes the actual upstream
     * identifier in human-readable form. Normalise it back into a registry
     * id and look it up directly — this works even for items that aren't
     * present in our auto-generated mapping table because ViaBackwards has
     * fallback logic outside the public diff JSONs. Falls back to the
     * generated table when no synthetic name is available.</p>
     */
    private static Item resolveOriginal(ItemStack stack, Item placeholder, CompoundTag customDataTag) {
        // Only consider a swap if the current rawItem is actually a known
        // placeholder in our mapping table. Without this gate, items that
        // already carry their upstream id (because Via's upgrade chain
        // restored them, but a synthetic CUSTOM_NAME like "1.21 Trial Key"
        // lingers from an older protocol step) would get re-swapped to a
        // sibling registry entry — e.g. a real ominous_trial_key would be
        // mis-resolved to trial_key just because the synthetic name says
        // "Trial Key", flickering the icon every render frame.
        if (ViaTweaksMappings.candidateCount(placeholder) == 0) return null;

        // The synthetic CUSTOM_NAME (e.g. "1.21 Waxed Oxidized Copper Grate")
        // encodes the upstream id directly. Gate on isViaSyntheticName so
        // we never trust player anvil renames (a user-renamed netherite_axe
        // to "1.21 Mace" would otherwise cause a false swap).
        Component cn = stack.get(DataComponents.CUSTOM_NAME);
        if (cn != null && isViaSyntheticName(cn, customDataTag)) {
            Item byName = lookupByDisplayName(cn.getString());
            if (byName != null && byName != placeholder) return byName;
        }
        // No usable synthetic name (player anvil-renamed, or Via never set
        // one). Fall back to the generated mapping table — but ONLY when
        // there's a single unambiguous candidate AND the VB_ID_KEY numeric
        // value confirms the item's identity was actually changed (stored
        // ID != placeholder's expected ID in that protocol version's
        // registry). This prevents false positives on items that Via
        // merely renumbered without changing identity (skeleton_skull,
        // yellow_shulker_box, etc.).
        if (!isConfirmedIdentityChange(customDataTag, placeholder)) return null;
        Item tableGuess = ViaTweaksMappings.placeholderToOriginal(placeholder, null);
        if (tableGuess != null && tableGuess != placeholder
            && ViaTweaksMappings.candidateCount(placeholder) == 1) {
            return tableGuess;
        }
        return null;
    }

    /**
     * Returns {@code true} if the given CUSTOM_NAME component was
     * injected by ViaBackwards (synthetic), not set by a player on an
     * anvil. ViaBackwards always marks its synthetic names with one of:
     * <ul>
     *   <li>A {@code VB|*|added_custom_name} key in custom_data</li>
     *   <li>Explicit style overrides (italic=false, often color=white)
     *       — vanilla anvil renames use {@code Style.EMPTY}</li>
     * </ul>
     */
    private static boolean isViaSyntheticName(Component cn, CompoundTag customDataTag) {
        if (cn == null) return false;
        // Must match the version-prefix pattern at all
        if (!VB_NAME_PREFIX.matcher(cn.getString()).matches()) return false;
        // Definitive: Via explicitly marked it
        if (hasKeyMatching(customDataTag, VB_ADDED_NAME_KEY)) return true;
        // Heuristic: Via sets explicit styling (italic=false); anvil
        // renames have Style.EMPTY (italic is applied externally by
        // getStyledHoverName). A non-empty style means Via touched it.
        return !cn.getStyle().isEmpty();
    }

    /**
     * Strip the "1.X " / "1.X.Y " version prefix Via prepends, normalise
     * the remainder into snake_case, and look up the matching item in the
     * vanilla registry. Returns {@code null} if the synthetic prefix is
     * absent or the resulting id doesn't resolve.
     */
    private static Item lookupByDisplayName(String synthetic) {
        if (synthetic == null) return null;
        java.util.regex.Matcher m = VB_NAME_PREFIX.matcher(synthetic);
        if (!m.matches()) return null;
        String body = m.group(1);
        StringBuilder sb = new StringBuilder(body.length());
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c >= 'A' && c <= 'Z') sb.append((char) (c + 32));
            else if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) sb.append(c);
            else if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '_') sb.append('_');
        }
        // Trim trailing underscore left by punctuation at the end.
        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == '_') sb.deleteCharAt(sb.length() - 1);
        if (sb.length() == 0) return null;
        try {
            Identifier id = Identifier.fromNamespaceAndPath("minecraft", sb.toString());
            Item item = net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(id);
            return (item == null || item == net.minecraft.world.item.Items.AIR) ? null : item;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean hasKeyMatching(CompoundTag tag, Pattern pattern) {
        Set<String> keys = tag.keySet();
        for (String key : keys) {
            if (pattern.matcher(key).matches()) return true;
        }
        return false;
    }

    /**
     * Confirms an identity change by comparing VB_ID_KEY numeric values
     * against the placeholder's expected ID in each protocol step's FROM
     * version registry. If any stored ID differs from the expected value,
     * the item is NOT genuinely the placeholder — it underwent an identity
     * change. Returns {@code false} if no conclusive mismatch is found.
     */
    private static boolean isConfirmedIdentityChange(CompoundTag customDataTag, Item placeholder) {
        for (String key : customDataTag.keySet()) {
            if (!VB_ID_KEY.matcher(key).matches()) continue;
            // Extract protocol tag: "VB|Protocol1_20_5To1_20_3|id" → "Protocol1_20_5To1_20_3"
            int firstPipe = key.indexOf('|');
            int secondPipe = key.indexOf('|', firstPipe + 1);
            if (firstPipe < 0 || secondPipe < 0) continue;
            String protocolTag = key.substring(firstPipe + 1, secondPipe);
            int expectedId = ViaTweaksMappings.getExpectedPlaceholderId(placeholder, protocolTag);
            if (expectedId < 0) continue; // no data for this step
            int storedId = customDataTag.getInt(key).orElse(-1);
            if (storedId != expectedId) return true;
        }
        return false;
    }
}

