package me.hackware.api.manager;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.GameLeftEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.client.BuildConstants;
import me.hackware.client.mixin.MultiPlayerGameModeAccessor;
import me.hackware.dev.ManagerDebugFeed;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;

/**
 * Centralized inventory-swap manager supporting instant (sub-tick) and
 * multi-tick swaps with multiple swap strategies.
 * <p>
 * Modules call {@link #beginSwap} before using an item and {@link #endSwap}
 * when done to restore inventory state.
 */
public class SwapManager {

    private static final SwapManager INSTANCE = new SwapManager();
    private static final Minecraft mc = Minecraft.getInstance();

    public static SwapManager get() { return INSTANCE; }

    private SwapManager() {}

    /** Register tick handler. Call once during mod init. */
    public void init() {
        EventBus.get().register(this);
    }

    // ─── State ───────────────────────────────────────────────────

    private final Object swapLock = new Object();
    private final SwapState multiTickSwapState = new SwapState();
    private final SwapState instantSwapState = new SwapState();

    private SwapMode swapMode = SwapMode.Auto;

    public SwapMode getSwapMode() { return swapMode; }
    public void setSwapMode(SwapMode mode) { this.swapMode = mode; }

    // ─── Begin swap ──────────────────────────────────────────────

    /**
     * Finds the given item and swaps it into the main hand.
     *
     * @param item    the item to swap to
     * @param instant true for a single-tick swap (e.g. throw pearl), false for
     *                multi-tick (e.g. hold bow)
     * @return true if the swap succeeded and the item is now in the main hand
     */
    public boolean beginSwap(Item item, boolean instant) {
        FindItemResult result = InventoryUtil.findInHotbar(item);
        SwapMode mode = swapMode;

        if (mode == SwapMode.None && !result.isMainHand()) return false;
        if (mode == SwapMode.SilentHotbar && !result.found()) return false;

        if (!result.found()) result = InventoryUtil.find(item);
        if (!result.found()) return false;

        boolean success = beginSwap(result, instant);
        if (success && BuildConstants.DEV_BUILD) {
            ManagerDebugFeed.get().logSwapBegin(inferCaller(), item.toString(), swapMode.name(), instant);
        }
        return success;
    }

    /**
     * Swaps the item at the given result slot into the main hand.
     */
    public boolean beginSwap(FindItemResult result, boolean instant) {
        if (!result.found()) return false;
        if (swapMode == SwapMode.None && !result.isMainHand()) return false;

        if (!instant && mc.player != null && mc.player.isUsingItem()
                && mc.player.getUsedItemHand() == InteractionHand.MAIN_HAND) {
            return false;
        }

        synchronized (swapLock) {
            if (instantSwapState.isSwapped) return false;
            if (multiTickSwapState.isSwapped && !instant) return false;
            getSwapState(instant).isSwapped = true;
        }

        SwapState swapState = getSwapState(instant);

        switch (swapMode) {
            case SilentHotbar -> {
                boolean eatingMainHand = mc.player != null && mc.player.isUsingItem()
                        && mc.player.getUsedItemHand() == InteractionHand.MAIN_HAND;

                if (eatingMainHand && result.isHotbar()) {
                    // Use container swap to avoid ServerboundSetCarriedItemPacket
                    // which would call stopUsingItem on the server and reset eating.
                    int containerSlotId = InventoryUtil.toContainerSlot(result.slot());

                    swapState.silentSwapInventorySlot = containerSlotId;
                    swapState.silentSwapSelectedSlot = selectedSlot();
                    swapState.didSilentSwap = true;

                    containerSwap(swapState.silentSwapSelectedSlot, containerSlotId);
                } else {
                    swapState.hotbarSelectedSlot = selectedSlot();
                    swapState.hotbarItemSlot = result.slot();
                    swapState.didSilentSwap = false;

                    setSelectedSlot(result.slot());
                    syncSelectedSlot();
                }
            }
            case Auto -> {
                boolean isEatingMainHand = mc.player != null && mc.player.isUsingItem()
                        && mc.player.getUsedItemHand() == InteractionHand.MAIN_HAND;
                boolean shouldSilentSwap = !result.isHotbar()
                        || (multiTickSwapState.isSwapped && instant)
                        || isEatingMainHand;

                if (shouldSilentSwap) {
                    if (result.isHotbar() && isEatingMainHand) {
                        // Use container swap instead of slot packet so the
                        // server doesn't call stopUsingItem (eating reset).
                        int containerSlotId = InventoryUtil.toContainerSlot(result.slot());

                        swapState.silentSwapInventorySlot = containerSlotId;
                        swapState.silentSwapSelectedSlot = selectedSlot();
                        swapState.didSilentSwap = true;

                        containerSwap(swapState.silentSwapSelectedSlot, containerSlotId);
                    } else if (result.isHotbar()) {
                            if (!spoofHotbarSlot(swapState, result.slot())) {
                            swapState.isSwapped = false;
                            return false;
                        }
                    } else {
                        int containerSlotId = InventoryUtil.toContainerSlot(result.slot());

                        swapState.silentSwapInventorySlot = containerSlotId;
                        swapState.silentSwapSelectedSlot = selectedSlot();
                        swapState.didSilentSwap = true;

                        containerSwap(swapState.silentSwapSelectedSlot, containerSlotId);
                    }
                } else {
                    swapState.hotbarSelectedSlot = selectedSlot();
                    swapState.hotbarItemSlot = result.slot();
                    swapState.didSilentSwap = false;

                    if (swapState.hotbarItemSlot != swapState.hotbarSelectedSlot) {
                        setSelectedSlot(result.slot());
                        syncSelectedSlot();
                    }
                }
            }
            case SilentSwap -> {
                // Hotbar items use slot spoofing (SetCarriedItemPacket).
                // This avoids ContainerClick stateId issues on anti-cheats
                // like GrimV3 that call broadcastFullState between clicks.
                // Callers must optimistically shrink the used item so the
                // count matches the server's decrement — preventing
                // remoteSlots drift at the next broadcastChanges.
                if (result.isHotbar()) {
                    if (!spoofHotbarSlot(swapState, result.slot())) {
                        swapState.isSwapped = false;
                        return false;
                    }
                } else {
                    int containerSlotId = InventoryUtil.toContainerSlot(result.slot());

                    swapState.silentSwapInventorySlot = containerSlotId;
                    swapState.silentSwapSelectedSlot = selectedSlot();
                    swapState.didSilentSwap = true;

                    containerSwap(swapState.silentSwapSelectedSlot, containerSlotId);
                }
            }
            case None -> { /* item is already in main hand */ }
        }

        return true;
    }

    // ─── End swap ────────────────────────────────────────────────

    /**
     * Restores inventory state from a previous {@link #beginSwap}.
     */
    public void endSwap(boolean instant) {
        synchronized (swapLock) {
            SwapState swapState = getSwapState(instant);
            if (!swapState.isSwapped) return;

            if (BuildConstants.DEV_BUILD) {
                ManagerDebugFeed.get().logSwapEnd(inferCaller(), instant);
            }

            if (swapState.didSilentSwap) {
                containerSwap(swapState.silentSwapSelectedSlot, swapState.silentSwapInventorySlot);
            } else if (swapState.didSlotSpoof) {
                if (swapState.slotSpoofPreviousSlot != selectedSlot()) {
                    setSelectedSlot(swapState.slotSpoofPreviousSlot);
                    syncSelectedSlot();
                }
                if (swapState.slotSpoofPreviousSlot != swapState.slotSpoofTargetSlot) {
                    sendSlotPacket(swapState.slotSpoofPreviousSlot);
                }
            } else {
                if (swapState.hotbarSelectedSlot != selectedSlot()) {
                    setSelectedSlot(swapState.hotbarSelectedSlot);
                    syncSelectedSlot();
                }
            }

            swapState.isSwapped = false;
            swapState.didSlotSpoof = false;
        }
    }

    // ─── Queries ─────────────────────────────────────────────────

    /**
     * Swaps a specific hotbar slot into the main hand.
     * Use when the caller already knows the target slot (e.g. AutoTool).
     *
     * @param hotbarSlot the hotbar slot (0-8)
     * @param instant    true for sub-tick, false for multi-tick hold
     * @return true if the swap succeeded
     */
    public boolean beginSwapSlot(int hotbarSlot, boolean instant) {
        if (mc.player == null || hotbarSlot < 0 || hotbarSlot > 8) return false;
        FindItemResult result = new FindItemResult(hotbarSlot, mc.player.getInventory().getItem(hotbarSlot).getCount());
        boolean success = beginSwap(result, instant);
        if (success && BuildConstants.DEV_BUILD) {
            ManagerDebugFeed.get().logSwapBegin(inferCaller(),
                    mc.player.getInventory().getItem(hotbarSlot).getItem().toString(),
                    swapMode.name(), instant);
        }
        return success;
    }

    // ─── Offhand swap API ────────────────────────────────────────

    private static final int OFFHAND_SWAP_BUTTON = 40;

    /** Whether an offhand swap is currently active. */
    private boolean offhandSwapped = false;
    /** The container slot used for the active offhand swap, for restoration. */
    private int offhandSwapContainerSlot = -1;

    /**
     * Swaps an item from the given inventory slot into the offhand.
     * Uses container SWAP with button 40 (offhand slot).
     *
     * @param invSlot the inventory slot index (0-35)
     * @return true if the swap was performed
     */
    public boolean beginOffhandSwap(int invSlot) {
        if (mc.player == null || mc.gameMode == null) return false;
        if (offhandSwapped) return false;

        int containerSlot = InventoryUtil.toContainerSlot(invSlot);
        int syncId = mc.player.inventoryMenu.containerId;
        mc.gameMode.handleInventoryMouseClick(syncId, containerSlot, OFFHAND_SWAP_BUTTON, ClickType.SWAP, mc.player);
        offhandSwapped = true;
        offhandSwapContainerSlot = containerSlot;

        if (BuildConstants.DEV_BUILD) {
            ManagerDebugFeed.get().logSwapBegin(inferCaller(),
                    mc.player.getOffhandItem().getItem().toString(),
                    "Offhand", true);
        }
        return true;
    }

    /**
     * Restores the offhand by swapping back.
     */
    public void endOffhandSwap() {
        if (!offhandSwapped || mc.player == null || mc.gameMode == null) return;

        int syncId = mc.player.inventoryMenu.containerId;
        mc.gameMode.handleInventoryMouseClick(syncId, offhandSwapContainerSlot, OFFHAND_SWAP_BUTTON, ClickType.SWAP, mc.player);

        if (BuildConstants.DEV_BUILD) {
            ManagerDebugFeed.get().logSwapEnd(inferCaller(), true);
        }
        offhandSwapped = false;
        offhandSwapContainerSlot = -1;
    }

    /** Returns true if an offhand swap is currently active. */
    public boolean isOffhandSwapped() { return offhandSwapped; }

    // ─── Existing queries ────────────────────────────────────────

    /** Returns true if the given item can be swapped to under the current mode. */
    public boolean canSwap(Item item) {
        return getSlot(item).found();
    }

    /** Returns the best slot for the given item under the current swap mode. */
    public FindItemResult getSlot(Item item) {
        FindItemResult result = InventoryUtil.findInHotbar(item);
        SwapMode mode = swapMode;

        if (mode == SwapMode.None && !result.isMainHand()) return new FindItemResult(-1, 0);
        if (mode == SwapMode.SilentHotbar && !result.found()) return new FindItemResult(-1, 0);

        if (!result.found()) result = InventoryUtil.find(item);
        return result;
    }

    /** Returns true if any silent swap (container or slot spoof) is currently active. */
    public boolean isSilentSwapActive() {
        synchronized (swapLock) {
            return (instantSwapState.isSwapped && (instantSwapState.didSilentSwap || instantSwapState.didSlotSpoof))
                || (multiTickSwapState.isSwapped && (multiTickSwapState.didSilentSwap || multiTickSwapState.didSlotSpoof));
        }
    }

    /**
     * Returns true if the current instant swap used a container click
     * (as opposed to hotbar slot spoofing).  Callers that consume items
     * (e.g. block placement, crystal placement) should bump the client
     * stateId after {@link #endSwap} when this returns true; the server's
     * {@code broadcastChanges} will send a count correction that increments
     * the server stateId, and without a matching client bump the next
     * container click would carry a stale id → full inventory resync →
     * ghost items.
     */
    public boolean isInstantSwapContainerBased() {
        synchronized (swapLock) {
            return instantSwapState.isSwapped && instantSwapState.didSilentSwap;
        }
    }

    /** Returns true if the given inventory slot is currently locked by a silent swap. */
    public boolean isSlotLocked(int slotIndex) {
        int containerSlotId = InventoryUtil.toContainerSlot(slotIndex);
        synchronized (swapLock) {
            return isContainerSlotLocked(containerSlotId);
        }
    }

    // ─── Reset on disconnect ─────────────────────────────────────

    /**
     * Clears all swap state. Called on disconnect so stale locks don't
     * persist across server reconnects and block all future swaps.
     */
    public void reset() {
        synchronized (swapLock) {
            resetState(instantSwapState);
            resetState(multiTickSwapState);
            offhandSwapped = false;
            offhandSwapContainerSlot = -1;
        }
    }

    private void resetState(SwapState state) {
        state.isSwapped = false;
        state.didSilentSwap = false;
        state.didSlotSpoof = false;
    }

    @SubscribeEvent
    private void onGameLeft(GameLeftEvent event) {
        reset();
    }

    // NOTE: We intentionally do NOT reset swap state on
    // ClientboundContainerSetContentPacket.  That handler ran on the Netty
    // IO thread and could race with beginSwap/endSwap on the main thread,
    // clearing isSwapped mid-swap and causing endSwap to skip the slot
    // restore — leaving the player on the wrong hotbar slot (ghost items).

    // ─── Tick ────────────────────────────────────────────────────

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.level == null || mc.player == null) return;

        // Enforce selected slot for active multi-tick swaps
        if (multiTickSwapState.isSwapped) {
            if (multiTickSwapState.didSilentSwap) {
                if (multiTickSwapState.silentSwapSelectedSlot != selectedSlot()) {
                    setSelectedSlot(multiTickSwapState.silentSwapSelectedSlot);
                    syncSelectedSlot();
                }
            } else if (!multiTickSwapState.didSlotSpoof) {
                if (multiTickSwapState.hotbarItemSlot != selectedSlot()) {
                    setSelectedSlot(multiTickSwapState.hotbarItemSlot);
                    syncSelectedSlot();
                }
            }
        }
    }

    // ─── Internals ───────────────────────────────────────────────

    private SwapState getSwapState(boolean instant) {
        return instant ? instantSwapState : multiTickSwapState;
    }

    private boolean spoofHotbarSlot(SwapState swapState, int targetSlot) {
        if (mc.player == null || mc.gameMode == null) return false;
        if (targetSlot < 0 || targetSlot > 8) return false;

        int previous = selectedSlot();
        swapState.slotSpoofPreviousSlot = previous;
        swapState.slotSpoofTargetSlot = targetSlot;

        if (previous == targetSlot) {
            swapState.didSlotSpoof = false;
            return true;
        }

        setSelectedSlot(targetSlot);
        syncSelectedSlot();
        sendSlotPacket(targetSlot);
        swapState.didSlotSpoof = true;
        return true;
    }

    /** Performs a container SWAP click between a hotbar button and a container slot. */
    private void containerSwap(int hotbarButton, int containerSlotId) {
        if (mc.player == null || mc.gameMode == null) return;
        int syncId = mc.player.inventoryMenu.containerId;
        mc.gameMode.handleInventoryMouseClick(syncId, containerSlotId, hotbarButton, ClickType.SWAP, mc.player);
    }

    private int selectedSlot() {
        return mc.player != null ? mc.player.getInventory().getSelectedSlot() : 0;
    }

    private void setSelectedSlot(int slot) {
        if (mc.player != null) mc.player.getInventory().setSelectedSlot(slot);
    }

    private void syncSelectedSlot() {
        if (mc.player == null || mc.getConnection() == null) return;
        int slot = mc.player.getInventory().getSelectedSlot();
        mc.getConnection().send(new ServerboundSetCarriedItemPacket(slot));
        syncCarriedIndex(slot);
    }

    private void sendSlotPacket(int slot) {
        if (mc.getConnection() == null) return;
        mc.getConnection().send(new ServerboundSetCarriedItemPacket(slot));
        syncCarriedIndex(slot);
    }

    /**
     * Keeps {@code MultiPlayerGameMode.carriedIndex} in sync with our sent
     * slot so that {@code ensureHasSentCarriedItem()} never sees a mismatch
     * and never sends duplicate / rogue slot packets.
     */
    private void syncCarriedIndex(int slot) {
        if (mc.gameMode instanceof MultiPlayerGameModeAccessor accessor) {
            accessor.hackware$setCarriedIndex(slot);
        }
    }

    private boolean isContainerSlotLocked(int containerSlotId) {
        if (instantSwapState.isSwapped && instantSwapState.didSilentSwap
            && instantSwapState.silentSwapInventorySlot == containerSlotId) return true;
        if (multiTickSwapState.isSwapped && multiTickSwapState.didSilentSwap
            && multiTickSwapState.silentSwapInventorySlot == containerSlotId) return true;
        return false;
    }

    private static String inferCaller() {
        return StackWalker.getInstance().walk(frames -> frames
                .map(StackWalker.StackFrame::getClassName)
                .filter(name -> name.startsWith("me.hackware.client.systems.modules.")
                        || name.startsWith("me.hackware.api.manager."))
                .filter(name -> !name.equals(SwapManager.class.getName()))
                .findFirst()
                .map(name -> {
                    int last = name.lastIndexOf('.');
                    return last >= 0 ? name.substring(last + 1) : name;
                })
                .orElse("unknown"));
    }

    // ─── Types ───────────────────────────────────────────────────

    public enum SwapMode {
        None, Auto, SilentHotbar, SilentSwap
    }

    private static class SwapState {
        boolean isSwapped;
        boolean didSilentSwap;
        boolean didSlotSpoof;

        int hotbarSelectedSlot;
        int hotbarItemSlot;

        int silentSwapSelectedSlot;
        int silentSwapInventorySlot;

        int slotSpoofPreviousSlot;
        int slotSpoofTargetSlot;
    }

}
