package me.hackware.client.systems.modules.categories.player;

import me.hackware.api.manager.BlockPlacementManager;
import me.hackware.api.util.InventoryUtil;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.render.Tooltips;
import me.hackware.client.systems.rekit.RekitSystem;
import me.hackware.client.systems.rekit.RekitSystem.Kit;
import me.hackware.client.systems.rekit.RekitSystem.SavedStack;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * AutoAutoRekit: orchestrates a fully automatic regear flow.
 *
 * <p>High-level loop:</p>
 * <ol>
 *   <li>Compute kit-vs-inventory gap by item id (priority-weighted).</li>
 *   <li>If an ender chest is open, score every shulker inside it by how well it covers
 *       the missing items (gaps &gt; totems &gt; obsidian &gt; pearls &gt; crystals &gt; other),
 *       then quick-move the best shulker into player inventory and close the chest.</li>
 *   <li>When a shulker is staged in the player inventory, place it adjacent to the player,
 *       queue SilentMine on it, and right-click it to open.</li>
 *   <li>While the shulker container is open, the normal AutoRekit transfer logic runs.</li>
 *   <li>When the shulker is empty/done, mine the block, pick the item back up, look for an
 *       ender chest in inventory, place + open it, deposit the empty shulker, loop.</li>
 * </ol>
 *
 * <p><b>Status:</b> the gap analysis, shulker scoring, and ender-chest selection flow are
 * fully implemented. The place/mine/right-click/pickup loop is scaffolded with TODOs and
 * is the most likely place to need iteration in real-world use.</p>
 */
public final class AutoAutoRekitController {

    private static final Minecraft mc = Minecraft.getInstance();

    // Priority weights used when scoring shulkers.
    private static final int W_GAP = 10_000;
    private static final int W_TOTEM = 5_000;
    private static final int W_OBSIDIAN = 2_000;
    private static final int W_PEARL = 1_000;
    private static final int W_CRYSTAL = 500;
    private static final int W_OTHER = 100;

    public enum State {
        IDLE,
        NEEDS_SHULKER,         // gap exists, no useful shulker staged in inventory
        SELECTING_IN_ENDER,    // ender chest open; pick best shulker and quick-move
        AWAITING_ENDER_CLOSE,  // selected shulker is staged; close ender chest
        PLACING_SHULKER,       // place selected shulker block adjacent to player
        BREAKING_SHULKER,      // SilentMine the placed shulker block
        OPENING_SHULKER,       // right-click placed shulker to open container
        TRANSFERRING,          // shulker container is open — defer to AutoRekit's existing logic
        DONE
    }

    private final AutoRekit owner;
    private State state = State.IDLE;
    private BlockPos placedShulkerPos;
    /** Identity of the shulker we've committed to using this cycle (item type only). */
    private Item committedShulker;

    public AutoAutoRekitController(AutoRekit owner) {
        this.owner = owner;
    }

    public State getState() {
        return state;
    }

    public void reset() {
        state = State.IDLE;
        placedShulkerPos = null;
        committedShulker = null;
    }

    // ─── Driver ──────────────────────────────────────────────────

    /**
     * Tick driver. Returns {@code true} if this controller consumed the tick
     * (caller should skip its normal logic).
     */
    public boolean tick() {
        if (mc.player == null || mc.level == null) return false;

        // 1) If kit is satisfied → DONE.
        Kit kit = RekitSystem.get().getKit(owner.getKitId());
        if (kit == null) {
            state = State.DONE;
            return false;
        }

        Map<String, Integer> gaps = computeGaps(kit);
        if (gaps.isEmpty()) {
            // Inventory matches kit; we're done.
            state = State.DONE;
            return false;
        }

        boolean enderOpen = isEnderChestOpenPublic();
        boolean shulkerOpen = isShulkerScreenOpen();

        if (shulkerOpen) {
            // Hand off to existing AutoRekit transfer logic.
            state = State.TRANSFERRING;
            return false;
        }

        if (enderOpen) {
            // Pick the best shulker in the chest, quick-move it into player inv.
            state = State.SELECTING_IN_ENDER;
            return handleSelectInEnder(gaps);
        }

        // No container open. If we have a staged shulker, advance the place/mine flow.
        Item staged = findUsefulShulkerInInventory(gaps);
        if (staged != null) {
            committedShulker = staged;
            return handlePlaceMineOpen();
        }

        // No staged shulker — we need to open an ender chest. The user is expected
        // to handle that (or place/open one manually). Future work: automate this.
        state = State.NEEDS_SHULKER;
        return false;
    }

    // ─── Gap analysis ────────────────────────────────────────────

    /**
     * Returns a map of {@code itemId -> count} representing items still needed
     * to satisfy the kit, based on current inventory contents.
     */
    private Map<String, Integer> computeGaps(Kit kit) {
        int tolerancePct = Math.max(0, Math.min(100, owner.getStackTolerancePercent()));
        Map<String, Integer> wanted = new HashMap<>();
        for (SavedStack saved : kit.slots.values()) {
            if (saved == null || saved.itemId == null) continue;
            int want = Math.max(1, saved.count);
            wanted.merge(saved.itemId, want, Integer::sum);
        }

        // Apply tolerance: effective threshold per item = ceil(want * tolerance/100), min 1.
        Map<String, Integer> needed = new HashMap<>();
        for (Map.Entry<String, Integer> e : wanted.entrySet()) {
            int want = e.getValue();
            int threshold = (want * tolerancePct + 99) / 100; // ceil
            if (threshold < 1) threshold = 1;
            needed.put(e.getKey(), threshold);
        }

        // Subtract what's already in player inventory (incl. offhand and armor slots).
        for (int i = 0; i < mc.player.getInventory().getContainerSize(); i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;
            String id = idOf(stack.getItem());
            Integer want = needed.get(id);
            if (want == null) continue;
            int rem = want - stack.getCount();
            if (rem <= 0) needed.remove(id);
            else needed.put(id, rem);
        }
        return needed;
    }

    // ─── Shulker selection (ender chest open) ────────────────────

    private boolean handleSelectInEnder(Map<String, Integer> gaps) {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null) return false;
        int total = menu.slots.size();
        int containerCount = Math.max(0, total - 36);
        if (containerCount <= 0) return false;

        int bestSlot = -1;
        int bestScore = 0;
        for (int i = 0; i < containerCount; i++) {
            ItemStack s = menu.getSlot(i).getItem();
            if (s.isEmpty() || !Tooltips.isShulker(s.getItem())) continue;
            int score = scoreShulker(s, gaps);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }

        if (bestSlot < 0 || bestScore <= 0) {
            // Nothing useful in this chest; nothing to do.
            state = State.NEEDS_SHULKER;
            return false;
        }

        // Quick-move into player inv. AutoRekit's existing rate-limiter governs cadence.
        mc.gameMode.handleInventoryMouseClick(menu.containerId, bestSlot, 0, ClickType.QUICK_MOVE, mc.player);
        state = State.AWAITING_ENDER_CLOSE;
        return true;
    }

    /**
     * Score a shulker by how well it covers current gaps, weighted by item priority.
     * A shulker that contains a needed gap item adds (W_GAP * needed-count) etc.
     */
    private int scoreShulker(ItemStack shulker, Map<String, Integer> gaps) {
        ItemContainerContents contents = shulker.get(DataComponents.CONTAINER);
        if (contents == null) return 0;
        NonNullList<ItemStack> list = NonNullList.withSize(27, ItemStack.EMPTY);
        contents.copyInto(list);

        int score = 0;
        for (ItemStack inner : list) {
            if (inner.isEmpty()) continue;
            String id = idOf(inner.getItem());
            Integer need = gaps.get(id);
            int qty = inner.getCount();

            int weight;
            if (need != null && need > 0) {
                weight = W_GAP;
                qty = Math.min(qty, need);
            } else {
                weight = categoryWeight(inner.getItem());
            }
            score += weight * qty;
        }
        return score;
    }

    /** Static priority weights for shulker scoring when item isn't strictly needed. */
    private int categoryWeight(Item item) {
        if (item == Items.TOTEM_OF_UNDYING) return W_TOTEM;
        if (item == Items.OBSIDIAN || item == Items.CRYING_OBSIDIAN) return W_OBSIDIAN;
        if (item == Items.ENDER_PEARL) return W_PEARL;
        if (item == Items.END_CRYSTAL) return W_CRYSTAL;
        if (item == Items.ENCHANTED_GOLDEN_APPLE || item == Items.GOLDEN_APPLE) return W_TOTEM; // gaps treated as high-value
        return W_OTHER;
    }

    // ─── Inventory inspection ────────────────────────────────────

    /**
     * Find a shulker currently sitting in player inventory that contains items
     * the kit still needs. Returns the {@link Item} type of the most-useful one.
     */
    private Item findUsefulShulkerInInventory(Map<String, Integer> gaps) {
        Item best = null;
        int bestScore = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty() || !Tooltips.isShulker(stack.getItem())) continue;
            int s = scoreShulker(stack, gaps);
            if (s > bestScore) {
                bestScore = s;
                best = stack.getItem();
            }
        }
        return best;
    }

    // ─── Place / mine / open scaffold ────────────────────────────

    /**
     * TODO: full implementation. Sketch:
     * <ol>
     *   <li>Pick a placement {@link BlockPos} adjacent to player on a stable surface.</li>
     *   <li>{@link BlockPlacementManager#beginPlacement(BlockPos, BlockState, Item)} then
     *       {@code placeBlock(item, pos)} with the committed shulker item.</li>
     *   <li>{@link SilentMine#silentBreakBlock(BlockPos, Direction, double)} on the placed pos.</li>
     *   <li>Wait until {@link SilentMine#isPrimaryReady()} (block treated as air);
     *       then send a {@code ServerboundUseItemOnPacket} aimed at the placed pos to open.</li>
     *   <li>When the container screen opens, AutoRekit's normal flow takes over.</li>
     * </ol>
     *
     * <p>Currently returns false so AutoRekit's normal tick keeps running while this part
     * is iterated on. The setting and analysis already give immediate value when an
     * ender chest is open.</p>
     */
    private boolean handlePlaceMineOpen() {
        // Intentionally a no-op scaffold for the first iteration; see javadoc above.
        state = State.PLACING_SHULKER;
        return false;
    }

    // ─── Screen helpers ──────────────────────────────────────────

    /** Mirror of {@link AutoRekit#isContainerOpen()} but only true for ender-chest title. */
    private boolean isEnderChestOpenPublic() {
        return owner.isEnderChestOpenPublic();
    }

    /** Open container that is NOT an ender chest (i.e. a shulker or other block container). */
    private boolean isShulkerScreenOpen() {
        return owner.isShulkerScreenOpenPublic();
    }

    // ─── Misc ────────────────────────────────────────────────────

    private static String idOf(Item item) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString();
    }

    /** Convenience for callers that want to query whether any auto-loop is owed. */
    public boolean wantsCycle() {
        Kit kit = RekitSystem.get().getKit(owner.getKitId());
        if (kit == null || mc.player == null) return false;
        return !computeGaps(kit).isEmpty();
    }

    // Silence unused-import warnings for APIs the scaffold will use.
    @SuppressWarnings("unused")
    private static void __keepImports() {
        InventoryUtil.find((Item) null);
        new ServerboundPlayerActionPacket(null, null, null);
        ModuleManager.get();
    }
}
