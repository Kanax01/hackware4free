package me.hackware.client.systems.modules.categories.utility;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Optional;
import java.util.Set;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.client.mixin.AnvilScreenAccessor;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import me.hackware.client.systems.modules.categories.client.Rotations;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import me.hackware.client.systems.modules.settings.StringSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundRenameItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Automatically renames items in an anvil.
 */
public class AutoRename extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final String ROTATION_ID = "AutoRename";

    private final Deque<QueuedClick> queue = new ArrayDeque<>();
    private int queuedSyncId = -1;
    private BlockPos lastAnvilPos;

    private enum XpState { NONE, CLEARING_SLOT, ROTATING, THROWING }
    private XpState xpState = XpState.NONE;

    enum ItemMode { SHULKERS, SELECTIVE }

    private final StringSetting renameText = addSettings(new StringSetting("Name").description("Name to apply in the anvil."));
    private final EnumSetting<ItemMode> items = addSettings(new EnumSetting<>("Mode", "Which items to apply the rename to.", ItemMode.SHULKERS));
    private final ListSetting<Item> itemList = addSettings(
        new ListSetting<Item>("Items", "Items to rename when in selective mode.")
            .options(new ArrayList<>(BuiltInRegistries.ITEM.stream().toList()))
            .nameMapper(item -> item.getName().getString())
            .idMapper(item -> BuiltInRegistries.ITEM.getKey(item).toString())
            .visible(() -> items.get() == ItemMode.SELECTIVE));
    private final BooleanSetting onlyRenamed = addSettings(new BooleanSetting("Renamed Only", "Only rename items that already have a custom name.", false));

    private final SettingGroup autoXp = addSettings(new SettingGroup("Auto XP", "Automatically use XP bottles if you cannot afford the rename.").toggleable());
    private final BooleanSetting rotate = autoXp.addSettings(new BooleanSetting("Rotate", "Rotate to the anvil when renaming.", true));

    public AutoRename() {
        super("AutoRename", "Automatically renames items in an anvil.", Category.UTILITY);
    }

    @Override
    protected void onDisable() {
        queue.clear();
        queuedSyncId = -1;
        lastAnvilPos = null;
        xpState = XpState.NONE;
        RotationManager.get().release(ROTATION_ID);
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;

        if (!(mc.screen instanceof AnvilScreen screen)) {
            queue.clear();
            queuedSyncId = -1;
            RotationManager.get().release(ROTATION_ID);

            // Try to re-open an anvil at the last known position
            if (lastAnvilPos != null && mc.level.getBlockState(lastAnvilPos).getBlock() instanceof AnvilBlock) {
                BlockHitResult hit = new BlockHitResult(
                    Vec3.atCenterOf(lastAnvilPos).add(0, 0.5, 0),
                    Direction.UP, lastAnvilPos, false);
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
            }
            return;
        }
        AnvilMenu handler = screen.getMenu();

        // Track the anvil position
        Optional<BlockPos> anvilPos = handler.access.evaluate((level, pos) -> pos);
        if (anvilPos.isPresent()) {
            BlockPos pos = anvilPos.get();
            lastAnvilPos = pos;

            if (!(mc.level.getBlockState(pos).getBlock() instanceof AnvilBlock)) {
                mc.player.closeContainer();
                RotationManager.get().release(ROTATION_ID);
                return;
            }
        }

        // Handle XP state machine after queue is drained
        if (!queue.isEmpty()) return;
        tickXpState(handler);

        // Don't build new queue actions while XP state machine is active
        if (xpState != XpState.NONE) return;

        // Rebuild queue whenever the container (re-)opens or the queue is empty
        if (handler.containerId != queuedSyncId || queue.isEmpty()) {
            queuedSyncId = handler.containerId;
            buildQueue(handler, screen);
        }

        flushQueue(handler);
    }

    // ─── Auto XP state machine ───────────────────────────────────

    private void tickXpState(AnvilMenu handler) {
        if (xpState == XpState.NONE) return;

        switch (xpState) {
            case CLEARING_SLOT -> {
                // Wait for input slot to be empty
                if (!handler.getSlot(0).getItem().isEmpty()) return;
                xpState = rotate.get() ? XpState.ROTATING : XpState.THROWING;
            }
            case ROTATING -> {
                RotationManager.get().requestSilentRotation(ROTATION_ID, 0, mc.player.getYRot(), 90f);
                xpState = XpState.THROWING;
            }
            case THROWING -> {
                useXpBottle();
                xpState = XpState.NONE;
            }
            default -> {}
        }
    }

    // ─── Queue building ──────────────────────────────────────────

    private void buildQueue(AnvilMenu handler, AnvilScreen screen) {
        queue.clear();
        if (!clearCursor(handler)) return;

        String desiredName = renameText.get();
        ItemStack output = handler.getSlot(2).getItem();
        ItemStack input = handler.getSlot(0).getItem();
        ItemStack inputExtra = handler.getSlot(1).getItem();
        String outputName = output.isEmpty() ? "" : output.getHoverName().getString();

        // Take output first if there is one
        if (!output.isEmpty()) {
            boolean nameMatches = desiredName.isEmpty() || outputName.equals(desiredName);
            if (nameMatches) {
                if (mc.player.getAbilities().instabuild || mc.player.experienceLevel >= handler.getCost()) {
                    queue.addLast(new QueuedClick(2, ClickType.QUICK_MOVE, 0));
                }
                // Not enough XP — clear the input slot first, then throw XP
                else if (autoXp.get() && xpState == XpState.NONE) {
                    queue.addLast(new QueuedClick(0, ClickType.QUICK_MOVE, 0));
                    xpState = XpState.CLEARING_SLOT;
                }
            }
            return;
        }

        // Clear extra slot if occupied (leftover from interrupted operation)
        if (!inputExtra.isEmpty()) {
            queue.addLast(new QueuedClick(1, ClickType.QUICK_MOVE, 0));
            return;
        }

        // If input has item, send rename and wait for output to appear
        if (!input.isEmpty()) {
            if (needsRename(input, outputName, desiredName)) {
                setAnvilName(screen, desiredName);
            }
            return;
        }

        // Both empty — set rename text and queue the next target item only.
        // We can't pre-queue all items because the anvil output isn't instant;
        // the output slot must be populated before we can take it.
        setAnvilName(screen, desiredName);

        int slotCount = handler.slots.size();
        for (int i = 3; i < slotCount; i++) {
            ItemStack stack = handler.getSlot(i).getItem();
            if (stack.isEmpty()) continue;
            if (!isRenameTarget(stack, desiredName)) continue;

            queue.addLast(new QueuedClick(i, ClickType.QUICK_MOVE, 0));
            return;
        }
    }

    private boolean needsRename(ItemStack input, String outputName, String desiredName) {
        if (desiredName.isEmpty()) return input.get(DataComponents.CUSTOM_NAME) != null;
        return !outputName.equals(desiredName);
    }

    private void setAnvilName(AnvilScreen screen, String name) {
        if (mc.getConnection() != null) {
            mc.getConnection().send(new ServerboundRenameItemPacket(name));
        }

        EditBox field = ((AnvilScreenAccessor) screen).getNameField();
        if (field != null && !field.getValue().equals(name)) {
            field.setValue(name);
        }
    }

    private void useXpBottle() {
        if (mc.player == null || mc.gameMode == null) return;

        // Find XP bottle in hotbar
        int xpSlot = -1;
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getItem(i).is(Items.EXPERIENCE_BOTTLE)) {
                xpSlot = i;
                break;
            }
        }
        if (xpSlot == -1) return;

        InteractionHand hand;
        if (mc.player.getMainHandItem().is(Items.EXPERIENCE_BOTTLE)) {
            hand = InteractionHand.MAIN_HAND;
        } else if (mc.player.getOffhandItem().is(Items.EXPERIENCE_BOTTLE)) {
            hand = InteractionHand.OFF_HAND;
        } else {
            mc.player.getInventory().setSelectedSlot(xpSlot);
            hand = InteractionHand.MAIN_HAND;
        }

        mc.gameMode.useItem(mc.player, hand);
    }

    private boolean isRenameTarget(ItemStack stack, String desiredName) {
        if (onlyRenamed.get() && stack.get(DataComponents.CUSTOM_NAME) == null) return false;
        if (items.get() == ItemMode.SHULKERS && !isShulker(stack)) return false;
        if (items.get() == ItemMode.SELECTIVE) {
            Set<Item> selected = itemList.get();
            if (selected.isEmpty() || !selected.contains(stack.getItem())) return false;
        }
        if (!desiredName.isEmpty() && stack.getHoverName().getString().equals(desiredName)) return false;
        return true;
    }

    // ─── Queue flushing ──────────────────────────────────────────

    private static final int MAX_PER_TICK = 2;

    private void flushQueue(AnvilMenu handler) {
        if (queue.isEmpty()) return;
        int budget = MAX_PER_TICK;

        while (!queue.isEmpty() && budget > 0) {
            if (!PacketLimits.canClickSlot(mc.player, handler.containerId)) {
                break;
            }

            QueuedClick click = queue.removeFirst();
            mc.gameMode.handleInventoryMouseClick(handler.containerId, click.slotId, click.button, click.clickType, mc.player);
            budget--;
        }
    }

    // ─── Inventory helpers ───────────────────────────────────────

    private boolean clearCursor(AbstractContainerMenu handler) {
        if (handler.getCarried().isEmpty()) return true;

        int emptySlot = findEmptySlot(handler);
        if (emptySlot != -1) {
            mc.gameMode.handleInventoryMouseClick(handler.containerId, emptySlot, 0, ClickType.PICKUP, mc.player);
            if (handler.getCarried().isEmpty()) return true;
        }

        mc.gameMode.handleInventoryMouseClick(handler.containerId,
            AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, 0, ClickType.THROW, mc.player);
        return handler.getCarried().isEmpty();
    }

    private int findEmptySlot(AbstractContainerMenu handler) {
        for (int i = 3; i < handler.slots.size(); i++) {
            if (!handler.getSlot(i).getItem().isEmpty()) continue;
            return i;
        }
        return -1;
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

    private boolean isShulker(ItemStack stack) {
        if (!(stack.getItem() instanceof BlockItem blockItem)) return false;
        return blockItem.getBlock() instanceof ShulkerBoxBlock;
    }
}
