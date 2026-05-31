package me.hackware.client.systems.modules.categories.utility;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.function.Predicate;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.EnumNames;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.SmithingScreen;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.SmithingMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SmithingTemplateItem;
import net.minecraft.world.item.equipment.trim.ArmorTrim;

/**
 * Automatically trims armor and upgrades diamond gear in a smithing table.
 * Builds a queue of inventory clicks and flushes them respecting the
 * global click-slot rate limiter.
 */
public class AutoTrim extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private static final int TEMPLATE_SLOT = 0;
    private static final int BASE_SLOT     = 1;
    private static final int ADDITION_SLOT = 2;
    private static final int OUTPUT_SLOT   = 3;

    private final SettingGroup customized = addSettings(new SettingGroup("Decorate", "Apply a custom trim to the armor.").toggleable());
    private final BooleanSetting overwrite = customized.addSettings(new BooleanSetting("Overwrite", "Overwrite existing trim.", true));
    private final EnumSetting<TrimMaterial> material = customized.addSettings(new EnumSetting<>("Material", "The material to use for the trim.", TrimMaterial.DIAMOND));
    private final EnumSetting<TrimPattern> template = customized.addSettings(new EnumSetting<>("Template", "The trim to apply to the armor.", TrimPattern.FLOW));
    private final BooleanSetting upgrade = addSettings(new BooleanSetting("Upgrade", "Upgrade from diamond to Netherite first.", true));

    private final Deque<QueuedClick> queue = new ArrayDeque<>();
    private int queuedSyncId = -1;

    public AutoTrim() {
        super("AutoTrim", "Automatically trims armor in a smithing table.", Category.UTILITY);
    }

    @Override
    protected void onDisable() {
        queue.clear();
        queuedSyncId = -1;
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;

        if (!(mc.screen instanceof SmithingScreen screen)) {
            queue.clear();
            queuedSyncId = -1;
            return;
        }

        SmithingMenu handler = screen.getMenu();

        // Rebuild queue whenever the container (re-)opens or the queue is empty
        if (handler.containerId != queuedSyncId || queue.isEmpty()) {
            queuedSyncId = handler.containerId;
            buildQueue(handler);
        }

        flushQueue(handler);
    }

    // ─── Queue building ──────────────────────────────────────────

    private void buildQueue(SmithingMenu handler) {
        queue.clear();
        if (handler.slots.size() <= OUTPUT_SLOT) return;

        // Take output first if there is one
        if (!handler.getSlot(OUTPUT_SLOT).getItem().isEmpty()) {
            queue.addLast(new QueuedClick(OUTPUT_SLOT, ClickType.QUICK_MOVE, 0));
            return;
        }

        // Clear base slot if occupied (leftover from interrupted operation)
        if (!handler.getSlot(BASE_SLOT).getItem().isEmpty()) {
            queue.addLast(new QueuedClick(BASE_SLOT, ClickType.QUICK_MOVE, 0));
            return;
        }

        if (upgrade.get()) {
            buildUpgradeQueue(handler);
            if (!queue.isEmpty()) return;
        }

        if (customized.get()) {
            buildTrimQueue(handler);
        }
    }

    private void buildUpgradeQueue(SmithingMenu handler) {
        // Check if any diamond items exist to upgrade
        boolean hasDiamondItems = false;
        int slotCount = handler.slots.size();
        for (int i = 0; i < slotCount; i++) {
            if (handler.getSlot(i).container != mc.player.getInventory()) continue;
            if (!handler.getSlot(i).getItem().isEmpty() && isUpgradable(handler.getSlot(i).getItem())) {
                hasDiamondItems = true;
                break;
            }
        }
        if (!hasDiamondItems) return;

        // Template slot: clear wrong item or place correct one
        if (!isSlotEmpty(handler, TEMPLATE_SLOT)) {
            if (!handler.getSlot(TEMPLATE_SLOT).getItem().is(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE)) {
                queue.addLast(new QueuedClick(TEMPLATE_SLOT, ClickType.QUICK_MOVE, 0));
                return;
            }
        } else {
            Integer slot = findItem(handler, Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE);
            if (slot == null) return;
            queue.addLast(new QueuedClick(slot, ClickType.QUICK_MOVE, 0));
        }

        // Addition slot: clear wrong item or place correct one
        if (!isSlotEmpty(handler, ADDITION_SLOT)) {
            if (!handler.getSlot(ADDITION_SLOT).getItem().is(Items.NETHERITE_INGOT)) {
                queue.addLast(new QueuedClick(ADDITION_SLOT, ClickType.QUICK_MOVE, 0));
                return;
            }
        } else {
            Integer slot = findItem(handler, Items.NETHERITE_INGOT);
            if (slot == null) return;
            queue.addLast(new QueuedClick(slot, ClickType.QUICK_MOVE, 0));
        }

        // Queue all diamond items: shift-click in, shift-click output
        // Setup is done so slot indices for player inventory items are stable
        for (int i = 0; i < slotCount; i++) {
            if (handler.getSlot(i).container != mc.player.getInventory()) continue;
            ItemStack stack = handler.getSlot(i).getItem();
            if (stack.isEmpty() || !isUpgradable(stack)) continue;

            queue.addLast(new QueuedClick(i, ClickType.QUICK_MOVE, 0));
            queue.addLast(new QueuedClick(OUTPUT_SLOT, ClickType.QUICK_MOVE, 0));
        }
    }

    private void buildTrimQueue(SmithingMenu handler) {
        String needle = EnumNames.of(template.get()).toLowerCase(Locale.ROOT);
        Item trimMaterial = getTrimMaterialItem();

        // Template slot: clear wrong item or place correct one
        if (!isSlotEmpty(handler, TEMPLATE_SLOT)) {
            ItemStack s0 = handler.getSlot(TEMPLATE_SLOT).getItem();
            if (!(s0.getItem() instanceof SmithingTemplateItem)
                    || !s0.getItem().getDescriptionId().toLowerCase(Locale.ROOT).contains(needle)) {
                queue.addLast(new QueuedClick(TEMPLATE_SLOT, ClickType.QUICK_MOVE, 0));
                return;
            }
        } else {
            Integer slot = findItem(handler, s -> s.getItem() instanceof SmithingTemplateItem
                    && s.getItem().getDescriptionId().toLowerCase(Locale.ROOT).contains(needle));
            if (slot == null) return;
            queue.addLast(new QueuedClick(slot, ClickType.QUICK_MOVE, 0));
        }

        // Addition slot: clear wrong item or place correct one
        if (!isSlotEmpty(handler, ADDITION_SLOT)) {
            if (!handler.getSlot(ADDITION_SLOT).getItem().is(trimMaterial)) {
                queue.addLast(new QueuedClick(ADDITION_SLOT, ClickType.QUICK_MOVE, 0));
                return;
            }
        } else {
            Integer slot = findItem(handler, trimMaterial);
            if (slot == null) return;
            queue.addLast(new QueuedClick(slot, ClickType.QUICK_MOVE, 0));
        }

        // Queue all trimmable armor pieces: shift-click in, shift-click output
        // Setup is done so slot indices for player inventory items are stable
        int slotCount = handler.slots.size();
        for (int i = 0; i < slotCount; i++) {
            if (handler.getSlot(i).container != mc.player.getInventory()) continue;
            ItemStack stack = handler.getSlot(i).getItem();
            if (stack.isEmpty() || !isTrimmable(stack)) continue;
            if (!shouldTrim(stack)) continue;

            queue.addLast(new QueuedClick(i, ClickType.QUICK_MOVE, 0));
            queue.addLast(new QueuedClick(OUTPUT_SLOT, ClickType.QUICK_MOVE, 0));
        }
    }

    // Max clicks to send in a single tick — prevents bursting the entire
    // window budget in one tick which gets you kicked for packet spam.
    private static final int MAX_PER_TICK = 2;

    // ─── Queue flushing ──────────────────────────────────────────

    private void flushQueue(SmithingMenu handler) {
        if (queue.isEmpty()) return;
        int budget = MAX_PER_TICK;

        while (!queue.isEmpty() && budget > 0) {
            if (!PacketLimits.canClickSlot(mc.player, handler.containerId)) {
                break;
            }

            QueuedClick click = queue.peekFirst();
            mc.gameMode.handleInventoryMouseClick(handler.containerId, click.slotId, click.button, click.clickType, mc.player);
            queue.removeFirst();
            budget--;
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────

    private boolean isSlotEmpty(SmithingMenu handler, int slot) {
        if (handler.slots.size() <= slot) return true;
        return handler.getSlot(slot).getItem().isEmpty();
    }

    private Integer findItem(SmithingMenu handler, Item item) {
        return findItem(handler, s -> s.is(item));
    }

    private Integer findItem(SmithingMenu handler, Predicate<ItemStack> predicate) {
        int max = handler.slots.size();
        for (int i = 4; i < max; i++) {
            if (handler.getSlot(i).container != mc.player.getInventory()) continue;
            if (predicate.test(handler.getSlot(i).getItem())) return i;
        }
        return null;
    }

    private Item getTrimMaterialItem() {
        return switch (material.get()) {
            case AMETHYST -> Items.AMETHYST_SHARD;
            case COPPER -> Items.COPPER_INGOT;
            case DIAMOND -> Items.DIAMOND;
            case EMERALD -> Items.EMERALD;
            case GOLD -> Items.GOLD_INGOT;
            case IRON -> Items.IRON_INGOT;
            case LAPIS -> Items.LAPIS_LAZULI;
            case NETHERITE -> Items.NETHERITE_INGOT;
            case QUARTZ -> Items.QUARTZ;
            case REDSTONE -> Items.REDSTONE;
            case RESIN -> Items.AIR;
        };
    }

    private static boolean isUpgradable(ItemStack stack) {
        return stack.is(Items.DIAMOND_BOOTS)
            || stack.is(Items.DIAMOND_LEGGINGS)
            || stack.is(Items.DIAMOND_CHESTPLATE)
            || stack.is(Items.DIAMOND_HELMET)
            || stack.is(Items.DIAMOND_AXE)
            || stack.is(Items.DIAMOND_HOE)
            || stack.is(Items.DIAMOND_PICKAXE)
            || stack.is(Items.DIAMOND_SHOVEL)
            || stack.is(Items.DIAMOND_SWORD);
    }

    private static boolean isTrimmable(ItemStack stack) {
        return stack.is(Items.NETHERITE_BOOTS)
            || stack.is(Items.NETHERITE_LEGGINGS)
            || stack.is(Items.NETHERITE_CHESTPLATE)
            || stack.is(Items.NETHERITE_HELMET);
    }

    // ─── Trim detection ──────────────────────────────────────────

    private boolean shouldTrim(ItemStack stack) {
        if (!overwrite.get() && stack.get(DataComponents.TRIM) != null) return false;

        ArmorTrim trim = stack.get(DataComponents.TRIM);
        if (trim == null) return true;

        try {
            String currentMaterial = normalizeTrimId(getRegistryPath(trim.material()));
            String currentPattern = normalizeTrimId(getRegistryPath(trim.pattern()));

            String desiredMaterial = EnumNames.of(material.get()).toLowerCase(Locale.ROOT);
            String desiredPattern = EnumNames.of(template.get()).toLowerCase(Locale.ROOT);

            boolean materialMatches = matchesMaterial(currentMaterial, material.get(), desiredMaterial);
            boolean patternMatches = matchesPattern(currentPattern, template.get(), desiredPattern);

            return !(materialMatches && patternMatches);
        } catch (Exception e) {
            return overwrite.get();
        }
    }

    private String getRegistryPath(Holder<?> entry) {
        if (entry == null) return "";
        return entry.unwrapKey().map(ResourceKey::identifier).map(Identifier::getPath).orElse("");
    }

    private String normalizeTrimId(String value) {
        if (value == null) return "";
        String normalized = value.toLowerCase(Locale.ROOT);
        int colon = normalized.indexOf(':');
        if (colon >= 0 && colon + 1 < normalized.length()) {
            normalized = normalized.substring(colon + 1);
        }
        if (normalized.contains("/")) {
            normalized = normalized.substring(normalized.lastIndexOf('/') + 1);
        }
        return stripNonIdChars(normalized);
    }

    private String stripNonIdChars(String value) {
        if (value == null || value.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-') {
                out.append(c);
            }
        }
        return out.toString();
    }

    private boolean matchesMaterial(String current, TrimMaterial desiredEnum, String desiredName) {
        if (current == null || current.isEmpty()) return false;
        if (current.equals(desiredName) || current.contains(desiredName)) return true;
        for (String candidate : candidateMaterialPaths(desiredEnum)) {
            if (current.equals(candidate) || current.contains(candidate)) return true;
        }
        return false;
    }

    private boolean matchesPattern(String current, TrimPattern desiredEnum, String desiredName) {
        if (current == null || current.isEmpty()) return false;
        if (current.equals(desiredName) || current.contains(desiredName)) return true;
        for (String candidate : candidatePatternPaths(desiredEnum)) {
            if (current.equals(candidate) || current.contains(candidate)) return true;
        }
        return false;
    }

    private String[] candidateMaterialPaths(TrimMaterial m) {
        return switch (m) {
            case AMETHYST -> new String[] { "amethyst", "amethyst_shard" };
            case COPPER -> new String[] { "copper" };
            case DIAMOND -> new String[] { "diamond" };
            case EMERALD -> new String[] { "emerald" };
            case GOLD -> new String[] { "gold" };
            case IRON -> new String[] { "iron" };
            case LAPIS -> new String[] { "lapis", "lapis_lazuli" };
            case NETHERITE -> new String[] { "netherite" };
            case QUARTZ -> new String[] { "quartz", "nether_quartz" };
            case REDSTONE -> new String[] { "redstone" };
            case RESIN -> new String[] { "resin" };
        };
    }

    private String[] candidatePatternPaths(TrimPattern p) {
        return switch (p) {
            case BOLT -> new String[] { "bolt" };
            case COAST -> new String[] { "coast" };
            case DUNE -> new String[] { "dune" };
            case EYE -> new String[] { "eye" };
            case FLOW -> new String[] { "flow" };
            case HOST -> new String[] { "host" };
            case RAISER -> new String[] { "raiser" };
            case RIB -> new String[] { "rib" };
            case SENTRY -> new String[] { "sentry" };
            case SHAPER -> new String[] { "shaper" };
            case SILENCE -> new String[] { "silence" };
            case SNOUT -> new String[] { "snout" };
            case SPIRE -> new String[] { "spire" };
            case TIDE -> new String[] { "tide" };
            case VEX -> new String[] { "vex" };
            case WARD -> new String[] { "ward" };
            case WAYFINDER -> new String[] { "wayfinder" };
            case WILD -> new String[] { "wild" };
        };
    }

    // ─── Queue entry ─────────────────────────────────────────────

    private static final class QueuedClick {
        final int slotId;
        final ClickType clickType;
        final int button;

        QueuedClick(int slotId, ClickType clickType, int button) {
            this.slotId = slotId;
            this.clickType = clickType;
            this.button = button;
        }
    }

    // ─── Enums ───────────────────────────────────────────────────

    public enum TrimMaterial {
        AMETHYST, COPPER, DIAMOND, EMERALD, GOLD, IRON, LAPIS, NETHERITE, QUARTZ, REDSTONE, RESIN
    }

    public enum TrimPattern {
        BOLT, COAST, DUNE, EYE, FLOW, HOST, RAISER, RIB, SENTRY, SHAPER, SILENCE, SNOUT,
        SPIRE, TIDE, VEX, WARD, WAYFINDER, WILD
    }
}
