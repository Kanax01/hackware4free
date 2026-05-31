package me.hackware.client.systems.modules.categories.player;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.movement.InventoryMove;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.rekit.RekitSystem;
import me.hackware.client.systems.rekit.RekitSystem.Kit;
import me.hackware.client.systems.rekit.RekitSystem.SavedStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.Equippable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class AutoRekit extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final String ENDER_CHEST_TRANSLATION_KEY = "container.enderchest";
    private static final int OFFHAND_SLOT_ID = 45;

    // ─── Settings ────────────────────────────────────────────────

    private final NumberSetting<Integer> delayMs = addSettings(
        new NumberSetting<>("Delay", "Delay per move (ms)", 55).min(0).max(500).step(5)
    );

    private final NumberSetting<Integer> kitId = addSettings(
        new NumberSetting<>("Kit", "Kit id to apply (1-32)", 1).min(1).max(32).step(1)
    );

    /** Programmatically set the selected kit id (used by the Kits tab "Load" action). */
    public void setKitId(int id) {
        kitId.setValue(id);
    }

    private enum Mode { Standard, Alternative }

    private final EnumSetting<Mode> mode = addSettings(
        new EnumSetting<>("Mode", "Item moving method. Alternative uses SWAP for hotbar.", Mode.Standard)
    );

    private final NumberSetting<Integer> stdMovesPerTick = addSettings(
        new NumberSetting<>("Standard Moves", "How many items Standard mode moves per tick.", 1)
            .min(1).max(37).step(1).visible(() -> mode.get() == Mode.Standard)
    );

    private final BooleanSetting closeShulkerOnDone = addSettings(
        new BooleanSetting("Close On Done", "Close the current container when rekitting finishes.", true)
    );

    private final BooleanSetting autoAutoRekit = addSettings(
        new BooleanSetting("AutoAutoRekit", "Auto-pick shulkers (gaps > totems > obsidian > pearls > crystals > other), auto-place/mine/open them, and loop until the kit is satisfied.", false)
    );

    private final NumberSetting<Integer> stackTolerance = addSettings(
        new NumberSetting<>("Stack Tolerance", "AutoAutoRekit: treat a kit slot as satisfied when current count >= this %% of the kit's count.", 80).min(0).max(100).step(5)
    );

    private final NumberSetting<Integer> altMovesPerTick = addSettings(
        new NumberSetting<>("Alt Moves", "How many items Alternative mode moves per tick.", 1)
            .min(1).max(8).step(1).visible(() -> mode.get() == Mode.Alternative)
    );

    // ─── State ───────────────────────────────────────────────────

    private long lastMoveAt = 0L;
    private final Deque<Move> queue = new ArrayDeque<>();
    private boolean working = false;
    private final AutoAutoRekitController autoAutoController = new AutoAutoRekitController(this);

    public AutoRekit() {
        super("AutoRekit", "Restores a saved inventory kit efficiently.", Category.PLAYER);
    }

    public int getKitId() {
        return kitId.get();
    }

    /** AutoAutoRekit: a kit slot is "satisfied" once current count >= want * (tolerance/100). */
    int getStackTolerancePercent() {
        return stackTolerance.get();
    }

    @Override
    protected void onEnable() {
        queue.clear();
        planMoves();
        setWorking(!queue.isEmpty());
        if (queue.isEmpty()) closeIfDone();
    }

    @Override
    protected void onDisable() {
        setWorking(false);
        queue.clear();
    }

    @SubscribeEvent
    private void onTick(PreTickEvent e) {
        if (autoAutoRekit.get()) {
            // Drive the auto-auto state machine; it returns true to consume the tick
            // (e.g. it just clicked something and wants AutoRekit to wait).
            if (autoAutoController.tick()) return;
        }
        processTick();
    }

    private void processTick() {
        if (mc.player == null || mc.gameMode == null) return;
        if (!isContainerOpen()) {
            setWorking(false);
            return;
        }

        if (queue.isEmpty()) {
            planMoves();
            setWorking(!queue.isEmpty());
            if (queue.isEmpty()) {
                closeIfDone();
                return;
            }
        }

        long now = System.currentTimeMillis();
        if (now - lastMoveAt < delayMs.get()) return;
        lastMoveAt = now;

        int moves = mode.get() == Mode.Alternative ? altMovesPerTick.get() : stdMovesPerTick.get();
        for (int i = 0; i < moves; i++) {
            if (queue.isEmpty()) {
                planMoves();
                setWorking(!queue.isEmpty());
                if (queue.isEmpty()) break;
            }
            Move m = queue.pollFirst();
            if (m == null) break;
            performMove(m);
        }

        if (queue.isEmpty()) {
            planMoves();
            setWorking(!queue.isEmpty());
            if (queue.isEmpty()) {
                closeIfDone();
            }
        }
    }

    // ─── Move record ─────────────────────────────────────────────

    private record Move(int fromSlotId, int toInvIndex, String desiredItemId, String desiredName) {}

    // ─── Planning ────────────────────────────────────────────────

    private void planMoves() {
        if (!isContainerOpen()) return;
        if (mode.get() == Mode.Alternative) planMovesAlternative();
        else planMovesStandard();
    }

    private void planMovesStandard() {
        Kit kit = RekitSystem.get().getKit(kitId.get());
        if (kit == null) {
            info("&eNo kit saved for id " + kitId.get() + ".");
            return;
        }
        AbstractContainerMenu h = mc.player.containerMenu;
        int total = h.slots.size();
        int containerCount = Math.max(0, total - 36);
        Inventory inv = mc.player.getInventory();

        ContainerUsageTracker containerUsage = new ContainerUsageTracker();

        // Phase 1: initial placement (match item id, ignore custom name)
        for (int target = 0; target < 36; target++) {
            SavedStack desired = kit.slots.get(target);
            if (desired == null) continue;
            Item desiredItem = resolveElytraSwap(getItemById(desired.itemId), h, containerCount, containerUsage);
            if (desiredItem == null) continue;

            ItemStack cur = inv.getItem(target);
            boolean curMatches = !cur.isEmpty() && cur.getItem() == desiredItem;
            if (!curMatches) {
                int src = findContainerSourceSlotAnyName(h, containerCount, desiredItem, containerUsage, desired.customName);
                if (src != -1) {
                    queue.addLast(new Move(src, target, desired.itemId, desired.customName));
                    containerUsage.consumeAll(h, src);
                }
            }
        }

        // Phase 2: fill stacks to max
        for (int target = 0; target < 36; target++) {
            SavedStack desired = kit.slots.get(target);
            if (desired == null) continue;
            Item desiredItem = resolveElytraSwap(getItemById(desired.itemId), h, containerCount, containerUsage);
            if (desiredItem == null) continue;

            ItemStack cur = inv.getItem(target);
            if (cur.isEmpty() || cur.getItem() != desiredItem) continue;
            if (!cur.isStackable()) continue;

            String effectiveName = resolveEffectiveName(desired, cur);
            if (!nameMatches(cur, effectiveName)) continue;

            int targetCount = cur.getMaxStackSize();
            int need = targetCount - cur.getCount();
            if (need <= 0) continue;

            List<Integer> sources = findAllContainerSourcesStrict(h, containerCount, desiredItem, effectiveName, containerUsage);
            for (int src : sources) {
                if (need <= 0) break;
                int available = containerUsage.getRemaining(h, src);
                if (available <= 0) continue;
                queue.addLast(new Move(src, target, desired.itemId, effectiveName));
                int used = Math.min(need, available);
                containerUsage.consume(h, src, used);
                need -= used;
            }

            if (need > 0) {
                int swapSrc = findLargestContainerSourceAnyName(h, containerCount, desiredItem, containerUsage);
                if (swapSrc != -1) {
                    queue.addLast(new Move(swapSrc, target, desired.itemId, desired.customName));
                    containerUsage.consumeAll(h, swapSrc);
                }
            }
        }
    }

    private void planMovesAlternative() {
        Kit kit = RekitSystem.get().getKit(kitId.get());
        if (kit == null) {
            info("&eNo kit saved for id " + kitId.get() + ".");
            return;
        }
        AbstractContainerMenu h = mc.player.containerMenu;
        int total = h.slots.size();
        int containerCount = Math.max(0, total - 36);
        Inventory inv = mc.player.getInventory();

        ContainerUsageTracker containerUsage = new ContainerUsageTracker();
        boolean offhandUsed = false;

        for (int target = 0; target < 36; target++) {
            SavedStack desired = kit.slots.get(target);
            if (desired == null) continue;
            Item desiredItem = resolveElytraSwap(getItemById(desired.itemId), h, containerCount, containerUsage);
            if (desiredItem == null) continue;

            ItemStack slotStack = inv.getItem(target);
            String effectiveName = resolveEffectiveName(desired, slotStack);
            boolean slotMatches = !slotStack.isEmpty() && slotStack.getItem() == desiredItem && nameMatches(slotStack, effectiveName);
            int targetCount = desiredItem.getDefaultMaxStackSize();
            int currentCount = slotMatches ? slotStack.getCount() : 0;
            int deficit = targetCount - currentCount;
            if (deficit <= 0) continue;

            ItemStack offhand = mc.player.getOffhandItem();

            // Prefer using offhand directly if it matches and isn't already taken
            if (!offhandUsed && offhand != null && !offhand.isEmpty() && offhand.getItem() == desiredItem && nameMatches(offhand, effectiveName)) {
                queue.addLast(new Move(OFFHAND_SLOT_ID, target, desired.itemId, effectiveName));
                offhandUsed = true;
                continue;
            }

            // Find first matching container source by id (ignore name) and enqueue a single quick move
            int src = findContainerSourceSlotAnyName(h, containerCount, desiredItem, containerUsage, effectiveName);
            if (src != -1) {
                queue.addLast(new Move(src, target, desired.itemId, effectiveName));
                containerUsage.consumeAll(h, src);
            }
        }
    }

    // ─── Elytra/chestplate swap logic ────────────────────────────

    private Item resolveElytraSwap(Item desiredItem, AbstractContainerMenu h, int containerCount, ContainerUsageTracker usage) {
        if (desiredItem != Items.ELYTRA) return desiredItem;
        ItemStack chestStack = mc.player.getItemBySlot(EquipmentSlot.CHEST);
        if (chestStack.is(Items.ELYTRA)) {
            // Elytra already equipped — find a chestplate in the container
            for (int i = 0; i < containerCount; i++) {
                if (!usage.hasRemaining(h, i)) continue;
                ItemStack s = h.getSlot(i).getItem();
                if (s.isEmpty()) continue;
                Equippable equippable = s.get(DataComponents.EQUIPPABLE);
                if (equippable != null && equippable.slot() == EquipmentSlot.CHEST) {
                    return s.getItem();
                }
            }
            return null;
        }
        return desiredItem;
    }

    // ─── Name matching ───────────────────────────────────────────

    private boolean nameMatches(ItemStack stack, String desiredName) {
        if (desiredName == null || desiredName.isEmpty()) return true;
        boolean custom = isCustomNamed(stack);
        return custom && stack.getHoverName().getString().equals(desiredName);
    }

    private String resolveEffectiveName(SavedStack desired, ItemStack current) {
        if (desired != null && desired.customName != null && !desired.customName.isEmpty()) return desired.customName;
        if (current != null && !current.isEmpty() && isCustomNamed(current)) return current.getHoverName().getString();
        return "";
    }

    private boolean isCustomNamed(ItemStack stack) {
        String display = stack.getHoverName().getString();
        String base = stack.getItem().getName().getString();
        return !display.equals(base);
    }

    // ─── Source finding (player inventory) ───────────────────────

    private int findSourceSlotStrict(Inventory inv, Item item, String desiredName, int skipIndex) {
        boolean requireNamed = desiredName != null && !desiredName.isEmpty();
        int fallback = -1;
        for (int i = 0; i < 36; i++) {
            if (i == skipIndex) continue;
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || s.getItem() != item) continue;
            if (requireNamed) {
                if (nameMatches(s, desiredName)) return i;
            } else {
                if (!isCustomNamed(s)) return i;
                if (fallback == -1) fallback = i;
            }
        }
        // offhand as a last resort
        ItemStack offhand = mc.player.getOffhandItem();
        if (offhand != null && !offhand.isEmpty() && offhand.getItem() == item) {
            if (!requireNamed || nameMatches(offhand, desiredName)) {
                return OFFHAND_SLOT_ID;
            }
        }
        return fallback;
    }

    private int findAlternativeInventorySource(Inventory inv, Item item, String desiredName, int targetIdx) {
        Kit kit = RekitSystem.get().getKit(kitId.get());
        if (kit != null) {
            for (int i = 0; i < 36; i++) {
                if (i == targetIdx) continue;
                ItemStack stack = inv.getItem(i);
                if (stack.isEmpty() || stack.getItem() != item) continue;
                if (!nameMatches(stack, desiredName)) continue;

                SavedStack planned = kit.slots.get(i);
                if (planned != null) {
                    Item plannedItem = getItemById(planned.itemId);
                    String plannedName = planned.customName != null ? planned.customName : "";
                    int plannedCount = Math.min(Math.max(planned.count, 0), stack.getMaxStackSize());
                    if (plannedItem == item && nameMatches(stack, plannedName) && stack.getCount() <= plannedCount) {
                        continue;
                    }
                }

                return i;
            }
        }

        return findSourceSlotStrict(inv, item, desiredName, targetIdx);
    }

    // ─── Source finding (container) ──────────────────────────────

    private int findContainerSourceSlotAnyName(AbstractContainerMenu h, int containerCount, Item item, ContainerUsageTracker usage, String desiredName) {
        boolean wantsNamed = desiredName != null && !desiredName.isEmpty();
        int bestPreferredSlot = -1;
        int bestPreferredCount = -1;
        int bestFallbackSlot = -1;
        int bestFallbackCount = -1;

        for (int i = 0; i < containerCount; i++) {
            if (!usage.hasRemaining(h, i)) continue;
            ItemStack s = h.getSlot(i).getItem();
            if (s.isEmpty() || s.getItem() != item) continue;
            int count = usage.getRemaining(h, i);

            if (wantsNamed) {
                if (nameMatches(s, desiredName) && count > bestPreferredCount) {
                    bestPreferredCount = count;
                    bestPreferredSlot = i;
                    continue;
                }
            } else {
                if (!isCustomNamed(s) && count > bestPreferredCount) {
                    bestPreferredCount = count;
                    bestPreferredSlot = i;
                    continue;
                }
            }

            if (count > bestFallbackCount) {
                bestFallbackCount = count;
                bestFallbackSlot = i;
            }
        }

        if (bestPreferredSlot != -1) return bestPreferredSlot;
        return bestFallbackSlot;
    }

    private List<Integer> findAllContainerSourcesStrict(AbstractContainerMenu h, int containerCount, Item item, String desiredName, ContainerUsageTracker usage) {
        boolean requireNamed = desiredName != null && !desiredName.isEmpty();
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < containerCount; i++) {
            if (!usage.hasRemaining(h, i)) continue;
            ItemStack s = h.getSlot(i).getItem();
            if (s.isEmpty() || s.getItem() != item) continue;
            if (requireNamed) {
                if (isCustomNamed(s) && s.getHoverName().getString().equals(desiredName)) out.add(i);
            } else {
                if (!isCustomNamed(s)) out.add(i);
            }
        }
        out.sort(Comparator.comparingInt((Integer idx) -> usage.getRemaining(h, idx)).reversed());
        return out;
    }

    private int findLargestContainerSourceAnyName(AbstractContainerMenu h, int containerCount, Item item, ContainerUsageTracker usage) {
        int bestSlot = -1;
        int bestCount = -1;
        for (int i = 0; i < containerCount; i++) {
            if (!usage.hasRemaining(h, i)) continue;
            ItemStack s = h.getSlot(i).getItem();
            if (s.isEmpty() || s.getItem() != item) continue;
            int count = usage.getRemaining(h, i);
            if (count > bestCount) {
                bestCount = count;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    // ─── Move execution ──────────────────────────────────────────

    private void performMove(Move m) {
        AbstractContainerMenu h = mc.player.containerMenu;
        if (h == null) return;
        int sid = h.containerId;
        int fromId = m.fromSlotId;
        int toId = m.toInvIndex >= 0 ? indexToHandlerSlot(m.toInvIndex) : -1;
        if (fromId == -1) return;
        ItemStack sourceStack = h.getSlot(fromId).getItem();
        if (sourceStack.isEmpty()) return;
        // Validate the source slot still contains the expected item type
        Item expectedItem = getItemById(m.desiredItemId);
        if (expectedItem != null && sourceStack.getItem() != expectedItem) return;

        if (mode.get() == Mode.Alternative) {
            // Shortcut: directly place from offhand if queued as source
            if (fromId == OFFHAND_SLOT_ID) {
                int invToId = indexToHandlerSlot(m.toInvIndex);
                if (invToId == -1) return;
                boolean targetEmpty = h.getSlot(invToId).getItem().isEmpty();
                click(sid, fromId, 0, ClickType.PICKUP);
                click(sid, invToId, 0, ClickType.PICKUP);
                if (!targetEmpty) click(sid, fromId, 0, ClickType.PICKUP);
                return;
            }

            // 1) Quick-move from container to inventory
            click(sid, fromId, 0, ClickType.QUICK_MOVE);

            // 2) Find the moved stack in inventory
            Item want = getItemById(m.desiredItemId);
            int haveIdx = findAlternativeInventorySource(mc.player.getInventory(), want, m.desiredName, m.toInvIndex);

            if (haveIdx == -1) return;
            if (m.toInvIndex < 0 || haveIdx == m.toInvIndex) return;

            // 3) Move within inventory to target
            int invFromId = haveIdx == OFFHAND_SLOT_ID ? OFFHAND_SLOT_ID : indexToHandlerSlot(haveIdx);
            int invToId = indexToHandlerSlot(m.toInvIndex);
            if (invFromId == -1 || invToId == -1) return;
            boolean targetEmpty = h.getSlot(invToId).getItem().isEmpty();
            click(sid, invFromId, 0, ClickType.PICKUP);
            click(sid, invToId, 0, ClickType.PICKUP);
            if (!targetEmpty) click(sid, invFromId, 0, ClickType.PICKUP);
        } else {
            // Standard: pickup and place directly from container to target
            boolean targetEmpty = h.getSlot(toId).getItem().isEmpty();
            click(sid, fromId, 0, ClickType.PICKUP);
            click(sid, toId, 0, ClickType.PICKUP);
            if (!targetEmpty) click(sid, fromId, 0, ClickType.PICKUP);
        }
    }

    private void click(int syncId, int slot, int button, ClickType type) {
        mc.gameMode.handleInventoryMouseClick(syncId, slot, button, type, mc.player);
    }

    // ─── Slot mapping ────────────────────────────────────────────

    /**
     * Converts a player inventory index (0-35) to the handler slot id
     * for the currently open container.
     * Hotbar 0-8  → containerCount + 27 + index
     * Main   9-35 → containerCount + (index - 9)
     */
    private int indexToHandlerSlot(int invIndex) {
        AbstractContainerMenu h = mc.player.containerMenu;
        int containerCount = Math.max(0, h.slots.size() - 36);
        if (invIndex >= 0 && invIndex <= 8) {
            return containerCount + 27 + invIndex;
        } else {
            return containerCount + (invIndex - 9);
        }
    }

    // ─── Container detection ─────────────────────────────────────

    private boolean isContainerOpen() {
        if (!(mc.screen instanceof AbstractContainerScreen<?>)) return false;
        if (mc.screen instanceof InventoryScreen) return false;
        AbstractContainerMenu h = mc.player.containerMenu;
        if (h == null || h.slots.size() <= 36) return false;

        // Ignore Ender Chest by title
        if (isEnderChestScreen(mc.screen.getTitle())) return false;

        return true;
    }

    /** Public view of {@link #isContainerOpen()} for the auto-auto controller. */
    boolean isShulkerScreenOpenPublic() {
        return isContainerOpen();
    }

    /** True iff a currently-open container is the player's ender chest. */
    boolean isEnderChestOpenPublic() {
        if (!(mc.screen instanceof AbstractContainerScreen<?>)) return false;
        if (mc.screen instanceof InventoryScreen) return false;
        AbstractContainerMenu h = mc.player.containerMenu;
        if (h == null || h.slots.size() <= 36) return false;
        return isEnderChestScreen(mc.screen.getTitle());
    }

    private boolean isEnderChestScreen(Component titleComponent) {
        if (titleComponent == null) return false;

        ComponentContents content = titleComponent.getContents();
        if (content instanceof TranslatableContents translatable && ENDER_CHEST_TRANSLATION_KEY.equals(translatable.getKey())) {
            return true;
        }

        String normalizedTitle = normalizeTitle(titleComponent.getString());
        String localizedDefault = normalizeTitle(Component.translatable(ENDER_CHEST_TRANSLATION_KEY).getString());
        return !localizedDefault.isEmpty() && normalizedTitle.equalsIgnoreCase(localizedDefault);
    }

    private String normalizeTitle(String input) {
        return input == null ? "" : input.strip();
    }

    // ─── Close on done ───────────────────────────────────────────

    private void closeIfDone() {
        if (!closeShulkerOnDone.get()) return;
        if (mc.player == null || mc.gameMode == null) return;
        if (!isContainerOpen()) return;

        ModuleManager.get().getModule("InventoryMove")
            .map(m -> (InventoryMove) m)
            .filter(Module::isEnabled)
            .ifPresent(InventoryMove::allowNextClose);

        mc.player.closeContainer();
    }

    // ─── Helpers ─────────────────────────────────────────────────

    private Item getItemById(String id) {
        return RekitSystem.getItemById(id);
    }

    private void setWorking(boolean value) {
        working = value;
    }

    public static boolean isRunning() {
        return ModuleManager.get().getModule("AutoRekit")
            .map(m -> (AutoRekit) m)
            .map(ar -> ar.working && ar.isContainerOpen())
            .orElse(false);
    }

    // ─── Container usage tracker ─────────────────────────────────

    private class ContainerUsageTracker {
        private final Map<Integer, Integer> remaining = new HashMap<>();

        private int initialCount(AbstractContainerMenu h, int slot) {
            ItemStack stack = h.getSlot(slot).getItem();
            return stack.isEmpty() ? 0 : stack.getCount();
        }

        int getRemaining(AbstractContainerMenu h, int slot) {
            return remaining.computeIfAbsent(slot, i -> initialCount(h, i));
        }

        boolean hasRemaining(AbstractContainerMenu h, int slot) {
            return getRemaining(h, slot) > 0;
        }

        void consume(AbstractContainerMenu h, int slot, int amount) {
            if (slot < 0 || amount <= 0) return;
            int updated = Math.max(0, getRemaining(h, slot) - amount);
            remaining.put(slot, updated);
        }

        void consumeAll(AbstractContainerMenu h, int slot) {
            if (slot < 0) return;
            remaining.put(slot, 0);
        }
    }
}
