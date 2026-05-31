package me.hackware.client.systems.modules.categories.player;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.player.AttackEntityEvent;
import me.hackware.api.event.impl.render.OpenScreenEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;

/**
 * Automatically replenishes the held item stack when it runs low or empties.
 * <p>
 * Tracks what you were holding and restocks from the main inventory when
 * the stack depletes. Also supports pre-restocking (topping off before empty)
 * and an "always replenish" mode that continuously fills hotbar stacks.
 */
public class Replenish extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final int OFFHAND_INV_SLOT = 40;    // Inventory.SLOT_OFFHAND
    private static final int OFFHAND_CONTAINER = 45;    // Container slot
    private static final int OFFHAND_SWAP_BUTTON = 40;

    // ─── Suppression (used by AutoRekit to pause restocking) ─────

    private static int globalSuppressionTicks = 0;

    public static void suppressForTicks(int ticks) {
        globalSuppressionTicks = Math.max(globalSuppressionTicks, ticks);
    }

    // ─── Settings ────────────────────────────────────────────────

    private final BooleanSetting allowHotbarSources = addSettings(
        new BooleanSetting("Allow Hotbar", "Allow taking replacements from other hotbar slots.", true)
    );

    private final BooleanSetting includeUnstackables = addSettings(
        new BooleanSetting("Allow Unstackables", "Allow restocking unstackable items (totems, tools, etc.).", true)
    );

    private final BooleanSetting activeMode = addSettings(
        new BooleanSetting("Always Replenish", "Continuously top off hotbar stacks from the main inventory.", false)
    );

    private final NumberSetting<Integer> preThreshold = addSettings(
        new NumberSetting<>("Threshold", "Minimum stack size before pre-restock triggers.", 12)
            .min(1).max(64).step(1)
    );

    // ─── State ───────────────────────────────────────────────────

    /** Maximum inventory click packets allowed per tick (SWAP = 1, PICKUP pair = 2). */
    private static final int MAX_CLICKS_PER_TICK = 4;
    private int clickBudget;

    private final ItemStack[] cachedStacks = { ItemStack.EMPTY, ItemStack.EMPTY };
    private final int[] emptySinceTick = { -1, -1 };
    private final int[] cachedSelectedSlots = { -1, -1 };
    private final boolean[] instantUnstackableSwap = { false, false };

    public Replenish() {
        super("Replenish", "Refills the held stack automatically.", Category.PLAYER);
    }

    // ─── Lifecycle ───────────────────────────────────────────────

    @Override
    protected void onEnable() {
        resetCaches();
    }

    @Override
    protected void onDisable() {
        resetCaches();
    }

    // ─── Events ──────────────────────────────────────────────────

    @SubscribeEvent
    private void onAttack(AttackEntityEvent event) {
        cacheStack(InteractionHand.MAIN_HAND);
    }

    @SubscribeEvent
    private void onOpenScreen(OpenScreenEvent event) {
        if (event.getScreen() instanceof AbstractContainerScreen<?>) resetCaches();
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        Player player = mc.player;
        if (player == null) return;

        clickBudget = MAX_CLICKS_PER_TICK;

        if (globalSuppressionTicks > 0) {
            globalSuppressionTicks--;
            return;
        }

        // Avoid pulling items while AutoRekit is actively moving items
        if (AutoRekit.isRunning()) return;

        if (mc.screen instanceof AbstractContainerScreen) return;

        // Cache the current held stacks each tick (since we have no interact events)
        cacheIfNew(player, InteractionHand.MAIN_HAND);
        cacheIfNew(player, InteractionHand.OFF_HAND);

        maybePreRestock(player, InteractionHand.MAIN_HAND);
        maybePreRestock(player, InteractionHand.OFF_HAND);

        tryRestock(player, InteractionHand.MAIN_HAND);
        tryRestock(player, InteractionHand.OFF_HAND);

        if (activeMode.get()) runActiveRestock(player);
    }

    // ─── Cache tracking ──────────────────────────────────────────

    /**
     * Cache the held item if we haven't cached anything yet for this hand,
     * or if the held item has changed (new item selected).
     * Since we don't have InteractBlockEvent/InteractItemEvent,
     * we track these each tick instead.
     */
    private void cacheIfNew(Player player, InteractionHand hand) {
        int idx = hand.ordinal();
        ItemStack inHand = player.getItemInHand(hand);

        if (inHand.isEmpty()) return;

        // If we have no cached item, or the cached item changed to a different type,
        // update the cache
        if (cachedStacks[idx].isEmpty()) {
            cacheStack(hand);
        } else if (!ItemStack.isSameItem(inHand, cachedStacks[idx])) {
            // Unstackable item transformed on use (e.g. water bucket → empty bucket).
            // Don't overwrite the cache — let tryRestock handle the replacement.
            if (includeUnstackables.get() && cachedStacks[idx].getMaxStackSize() <= 1) {
                return;
            }
            cacheStack(hand);
        }
    }

    private void cacheStack(InteractionHand hand) {
        Player player = mc.player;
        if (player == null) return;

        ItemStack inHand = player.getItemInHand(hand);
        if (inHand.isEmpty()) return;

        int idx = hand.ordinal();

        if (!includeUnstackables.get() && inHand.getMaxStackSize() <= 1) {
            cachedStacks[idx] = ItemStack.EMPTY;
            cachedSelectedSlots[idx] = -1;
            instantUnstackableSwap[idx] = false;
            return;
        }

        cachedStacks[idx] = inHand.copy();
        emptySinceTick[idx] = -1;
        cachedSelectedSlots[idx] = player.getInventory().getSelectedSlot();
    }

    // ─── Active restocking (always-replenish mode) ───────────────

    private void runActiveRestock(Player player) {
        int threshold = preThreshold.get();

        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (stack.isEmpty() || !stack.isStackable()) continue;
            if (!includeUnstackables.get() && stack.getMaxStackSize() <= 1) continue;

            int effectiveThreshold = Math.min(threshold, stack.getMaxStackSize());
            if (stack.getCount() >= effectiveThreshold) continue;

            mergeStacks(player, slot, stack, false);
        }
    }

    // ─── Pre-restocking (top off before empty) ───────────────────

    private void maybePreRestock(Player player, InteractionHand hand) {
        int idx = hand.ordinal();
        ItemStack cached = cachedStacks[idx];
        if (cached.isEmpty()) return;

        ItemStack stack = player.getItemInHand(hand);
        if (stack.isEmpty()) return;

        // Only pre-restock stackable items
        if (cached.getMaxStackSize() <= 1) return;

        if (!ItemStack.isSameItem(stack, cached)) {
            cachedStacks[idx] = ItemStack.EMPTY;
            cachedSelectedSlots[idx] = -1;
            return;
        }

        if (stack.getCount() >= cached.getCount()) return;
        if (stack.getCount() > preThreshold.get()) return;
        if (stack.getMaxStackSize() <= stack.getCount()) return;

        mergeStacks(player, hand, stack);
        cachedStacks[idx] = player.getItemInHand(hand).copy();
    }

    // ─── Restock on empty ────────────────────────────────────────

    private void tryRestock(Player player, InteractionHand hand) {
        int idx = hand.ordinal();
        ItemStack cached = cachedStacks[idx];

        if (cached.isEmpty()) {
            emptySinceTick[idx] = -1;
            return;
        }

        // If selected slot changed (main hand), stop tracking
        if (hand == InteractionHand.MAIN_HAND) {
            int expectedSlot = cachedSelectedSlots[idx];
            if (expectedSlot != -1 && player.getInventory().getSelectedSlot() != expectedSlot) {
                emptySinceTick[idx] = -1;
                cachedStacks[idx] = ItemStack.EMPTY;
                cachedSelectedSlots[idx] = -1;
                instantUnstackableSwap[idx] = false;
                return;
            }
        }

        ItemStack current = player.getItemInHand(hand);

        if (!current.isEmpty()) {
            instantUnstackableSwap[idx] = false;
            emptySinceTick[idx] = -1;

            if (ItemStack.isSameItemSameComponents(current, cached)) return;

            // Item changed (e.g., tool broke, replaced with different item)
            if (shouldReplaceChangedItem(current, cached) && replaceChangedStack(player, hand, cached)) {
                cacheStack(hand);
            } else {
                cachedStacks[idx] = ItemStack.EMPTY;
                cachedSelectedSlots[idx] = -1;
                instantUnstackableSwap[idx] = false;
            }
            return;
        }

        // Hand is empty — start the restock delay
        int lastEmptyTick = emptySinceTick[idx];
        int currentTick = player.tickCount;
        boolean instant = instantUnstackableSwap[idx];
        if (instant) instantUnstackableSwap[idx] = false;

        if (lastEmptyTick == -1 && !instant) {
            emptySinceTick[idx] = currentTick;
            return;
        }

        // Wait 2 ticks before restocking (prevents fighting with the server)
        if (!instant && currentTick - lastEmptyTick < 2) return;

        emptySinceTick[idx] = -1;

        boolean restocked = restockNewStack(player, hand, cached);
        if (!restocked) {
            cachedStacks[idx] = ItemStack.EMPTY;
            cachedSelectedSlots[idx] = -1;
            instantUnstackableSwap[idx] = false;
            emptySinceTick[idx] = -1;
        }
    }

    private boolean restockNewStack(Player player, InteractionHand hand, ItemStack reference) {
        int slotWithItem = findSlotWithItem(player, reference, allowHotbarSources.get());
        if (slotWithItem == -1) return false;

        boolean moved;
        if (hand == InteractionHand.MAIN_HAND && isHotbar(slotWithItem)) {
            moved = selectHotbarSlot(slotWithItem);
        } else if (hand == InteractionHand.MAIN_HAND) {
            moved = moveStack(slotWithItem, player.getInventory().getSelectedSlot());
        } else {
            moved = moveStack(slotWithItem, OFFHAND_INV_SLOT);
        }

        if (moved) {
            ItemStack handStack = player.getItemInHand(hand);
            ItemStack mergeRef = handStack.isEmpty() ? reference : handStack;
            if (!mergeRef.isEmpty()) mergeStacks(player, hand, mergeRef);
            cachedStacks[hand.ordinal()] = ItemStack.EMPTY;
            emptySinceTick[hand.ordinal()] = -1;
            cachedSelectedSlots[hand.ordinal()] = -1;
        }
        return moved;
    }

    // ─── Stack merging (topping off) ─────────────────────────────

    private void mergeStacks(Player player, InteractionHand hand, ItemStack reference) {
        int targetIndex = hand == InteractionHand.MAIN_HAND
            ? player.getInventory().getSelectedSlot()
            : OFFHAND_INV_SLOT;
        mergeStacks(player, targetIndex, reference, allowHotbarSources.get());
    }

    private void mergeStacks(Player player, int targetIndex, ItemStack reference, boolean includeHotbar) {
        if (reference.isEmpty() || !reference.isStackable()) return;

        int startIndex = includeHotbar ? 0 : 9;
        for (int moves = 0; moves < 4; moves++) {
            ItemStack targetStack = getStack(player, targetIndex);
            if (!targetStack.isEmpty() && targetStack.getCount() >= targetStack.getMaxStackSize()) break;

            int sourceIndex = findMergeSource(player, reference, targetIndex, startIndex);
            if (sourceIndex == -1) break;

            // Must use PICKUP-based merge — SWAP only exchanges whole stacks
            // and can never combine partial stacks, causing infinite ping-pong.
            if (!mergeViaPickup(sourceIndex, targetIndex)) break;
        }
    }

    /**
     * Merges items from {@code fromIndex} into {@code toIndex} using PICKUP
     * clicks (pick up → click target → put back remainder).
     * <p>
     * Unlike SWAP, this actually combines partial stacks. Uses 2 clicks
     * minimum, 3 if there is a remainder that needs to go back.
     */
    private boolean mergeViaPickup(int fromIndex, int toIndex) {
        if (mc.player == null || mc.gameMode == null) return false;
        if (clickBudget < 2) return false;

        int fromSlot = toContainerSlot(fromIndex);
        int toSlot = toContainerSlot(toIndex);
        if (fromSlot == -1 || toSlot == -1) return false;

        int syncId = mc.player.inventoryMenu.containerId;

        // 1) Pick up source stack onto cursor
        mc.gameMode.handleInventoryMouseClick(syncId, fromSlot, 0, ClickType.PICKUP, mc.player);
        clickBudget--;

        // 2) Click target — merges cursor into target (up to max stack size)
        mc.gameMode.handleInventoryMouseClick(syncId, toSlot, 0, ClickType.PICKUP, mc.player);
        clickBudget--;

        // 3) Put back any remainder (always allowed to avoid items stuck on cursor)
        if (!mc.player.inventoryMenu.getCarried().isEmpty()) {
            mc.gameMode.handleInventoryMouseClick(syncId, fromSlot, 0, ClickType.PICKUP, mc.player);
            clickBudget--;  // may go negative — that's fine, prevents further ops this tick
        }

        return true;
    }

    // ─── Item replacement (unstackables) ─────────────────────────

    private boolean shouldReplaceChangedItem(ItemStack current, ItemStack cached) {
        if (!includeUnstackables.get()) return false;
        if (cached.isEmpty()) return false;
        if (cached.getMaxStackSize() > 1) return false;
        return !ItemStack.isSameItem(current, cached);
    }

    private boolean replaceChangedStack(Player player, InteractionHand hand, ItemStack reference) {
        int sourceIndex = findSlotWithItem(player, reference, allowHotbarSources.get());
        if (sourceIndex == -1) return false;

        if (hand == InteractionHand.MAIN_HAND && isHotbar(sourceIndex) && reference.getMaxStackSize() <= 1) {
            return selectHotbarSlot(sourceIndex);
        }

        int targetIndex = hand == InteractionHand.MAIN_HAND
            ? player.getInventory().getSelectedSlot()
            : OFFHAND_INV_SLOT;
        return moveStack(sourceIndex, targetIndex);
    }

    // ─── Search helpers ──────────────────────────────────────────

    private int findMergeSource(Player player, ItemStack reference, int targetIndex, int startIndex) {
        for (int i = startIndex; i < 36; i++) {
            if (i == targetIndex) continue;
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;
            if (canCombine(stack, reference)) return i;
        }
        return -1;
    }

    private int findSlotWithItem(Player player, ItemStack reference, boolean includeHotbar) {
        int start = includeHotbar ? 0 : 9;
        for (int i = start; i < 36; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;
            if (canCombine(stack, reference)) return i;
        }
        return -1;
    }

    private ItemStack getStack(Player player, int index) {
        if (index == OFFHAND_INV_SLOT) return player.getOffhandItem();
        return player.getInventory().getItem(index);
    }

    // ─── Inventory manipulation ──────────────────────────────────

    private boolean selectHotbarSlot(int slot) {
        if (!isHotbar(slot) || mc.player == null) return false;
        if (clickBudget <= 0) return false;
        clickBudget--;
        mc.player.getInventory().setSelectedSlot(slot);
        return true;
    }

    private boolean moveStack(int fromIndex, int toIndex) {
        if (mc.player == null || mc.gameMode == null) return false;

        int fromContainerSlot = toContainerSlot(fromIndex);
        int toContainerSlot = toContainerSlot(toIndex);
        if (fromContainerSlot == -1 || toContainerSlot == -1) return false;

        int syncId = mc.player.inventoryMenu.containerId;

        // For hotbar targets, use SWAP to place directly into the hotbar slot
        if (isHotbar(toIndex)) {
            if (clickBudget <= 0) return false;
            clickBudget--;
            mc.gameMode.handleInventoryMouseClick(syncId, fromContainerSlot, toIndex, ClickType.SWAP, mc.player);
        } else if (toIndex == OFFHAND_INV_SLOT) {
            // Offhand: SWAP with button 40
            if (clickBudget <= 0) return false;
            clickBudget--;
            mc.gameMode.handleInventoryMouseClick(syncId, fromContainerSlot, OFFHAND_SWAP_BUTTON, ClickType.SWAP, mc.player);
        } else {
            // Generic: pick up from source, place in target (costs 2 clicks)
            if (clickBudget < 2) return false;
            clickBudget -= 2;
            mc.gameMode.handleInventoryMouseClick(syncId, fromContainerSlot, 0, ClickType.PICKUP, mc.player);
            mc.gameMode.handleInventoryMouseClick(syncId, toContainerSlot, 0, ClickType.PICKUP, mc.player);
        }
        return true;
    }

    // ─── Utility ─────────────────────────────────────────────────

    private static boolean canCombine(ItemStack first, ItemStack second) {
        if (first.isEmpty() || second.isEmpty()) return false;
        return ItemStack.isSameItemSameComponents(first, second);
    }

    private static boolean isHotbar(int slot) {
        return slot >= 0 && slot <= 8;
    }

    /**
     * Converts inventory slot to player-inventory container slot.
     * Hotbar 0-8 → 36-44, Main 9-35 → 9-35, Offhand 40 → 45.
     */
    private static int toContainerSlot(int invSlot) {
        if (invSlot == OFFHAND_INV_SLOT) return OFFHAND_CONTAINER;
        if (invSlot >= 0 && invSlot <= 8) return invSlot + 36;
        if (invSlot >= 9 && invSlot <= 35) return invSlot;
        return -1;
    }

    private void resetCaches() {
        cachedStacks[0] = ItemStack.EMPTY;
        cachedStacks[1] = ItemStack.EMPTY;
        emptySinceTick[0] = -1;
        emptySinceTick[1] = -1;
        cachedSelectedSlots[0] = -1;
        cachedSelectedSlots[1] = -1;
        instantUnstackableSwap[0] = false;
        instantUnstackableSwap[1] = false;
    }

    /**
     * Resets all cached state. Called externally when inventory is
     * manipulated by another system (e.g. AutoRekit).
     */
    public void clearCachedState() {
        resetCaches();
    }
}
