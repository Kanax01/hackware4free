package me.hackware.client.systems.modules.categories.player;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.input.MouseClickEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.InventoryUtil;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.config.RelationsConfig.RelationEntry;
import me.hackware.client.systems.config.RelationsConfig.RelationType;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import static org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_MIDDLE;

public class MiddleClick extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final EnumSetting<Mode> mode = addSettings(
        new EnumSetting<>("Mode", "Which item to use when you middle click.", Mode.Pearl)
    );

    private final BooleanSetting message = addSettings(
        new BooleanSetting("Message", "Sends a message to the player when you add them as a friend.", false)
            .visible(() -> mode.get() == Mode.AddFriend)
    );

    private final BooleanSetting notify = addSettings(
        new BooleanSetting("Notify", "Notifies you when you do not have the specified item in your hotbar.", true)
            .visible(() -> mode.get() != Mode.AddFriend)
    );

    private final BooleanSetting rocketInAir = addSettings(
        new BooleanSetting("Rocket In Air", "Uses a rocket when flying.", true)
    );

    public MiddleClick() {
        super("MiddleClick", "Perform various actions when you middle click.", Category.PLAYER);
    }

    private boolean isUsing;
    /** The hotbar slot the target item ended up in after beginSwap. */
    private int swappedSlot = -1;

    // ─── Item-use tracking ───────────────────────────────────────

    private Item trackedItem;
    private int trackedSlot = -1;
    private int trackedCount = -1;
    private int trackedTotalCount = -1;
    private boolean pendingImmediateLog;
    private boolean pendingHoldLog;
    private Mode trackedMode;

    private void resetTracking() {
        trackedItem = null;
        trackedSlot = -1;
        trackedCount = -1;
        trackedTotalCount = -1;
        pendingImmediateLog = false;
        pendingHoldLog = false;
        trackedMode = null;
    }

    // ─── Fallback / no-action ────────────────────────────────────

    private void fallbackPickBlock(MouseClickEvent event) {
        if (mc.player == null || mc.level == null || mc.options == null) return;

        boolean picked = false;

        if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            var state = mc.level.getBlockState(hit.getBlockPos());
            ItemStack pickStack = state.getBlock().getCloneItemStack(mc.level, hit.getBlockPos(), state, false);
            if (!pickStack.isEmpty()) {
                int foundSlot = -1;
                for (int slot = 0; slot < mc.player.getInventory().getContainerSize(); slot++) {
                    ItemStack stack = mc.player.getInventory().getItem(slot);
                    if (ItemStack.matches(stack, pickStack)) {
                        foundSlot = slot;
                        break;
                    }
                }

                if (foundSlot != -1) {
                    int selected = mc.player.getInventory().getSelectedSlot();
                    if (foundSlot >= 0 && foundSlot < 9) {
                        if (selected != foundSlot) InventoryUtil.swap(foundSlot);
                    } else {
                        mc.gameMode.handleInventoryMouseClick(
                            mc.player.inventoryMenu.containerId,
                            InventoryUtil.toContainerSlot(foundSlot),
                            selected,
                            net.minecraft.world.inventory.ClickType.SWAP,
                            mc.player
                        );
                    }
                    picked = true;
                }
            }
        }

        if (!picked) {
            KeyMapping.click(mc.options.keyPickItem.getDefaultKey());
            mc.options.keyPickItem.setDown(false);
        }

        if (event != null) event.cancel();
    }

    private void handleNoAction(MouseClickEvent event) {
        handleNoAction(event, true);
    }

    private void handleNoAction(MouseClickEvent event, boolean allowPickBlock) {
        if (allowPickBlock) {
            fallbackPickBlock(event);
        } else {
            if (event != null) event.cancel();
        }
    }

    // ─── Item use ────────────────────────────────────────────────

    private void throwItemWithRotation() {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        float yaw = mc.player.getYRot();
        float pitch = mc.player.getXRot();
        mc.gameMode.startPrediction(mc.level, id -> new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, id, yaw, pitch));
    }

    @Override
    protected void onDisable() {
        stopIfUsing();
    }

    @SubscribeEvent
    private void onMouseButton(MouseClickEvent event) {
        if (!event.isPress() || event.getButton() != GLFW_MOUSE_BUTTON_MIDDLE || mc.screen != null)
            return;
        if (mc.player == null || mc.level == null) return;

        Mode currentMode = mode.get();
        SwapManager swap = SwapManager.get();

        // Rocket mode only works while flying
        if (currentMode == Mode.Rocket && !mc.player.isFallFlying()) {
            handleNoAction(event);
            return;
        }

        // Rocket override when flying (regardless of mode)
        if (rocketInAir.get() && mc.player.isFallFlying()) {
            if (!swap.beginSwap(Items.FIREWORK_ROCKET, true)) {
                if (notify.get()) {
                    // TODO: warning toast/chat
                }
                handleNoAction(event);
                return;
            }

            throwItemWithRotation();
            swap.endSwap(true);

            event.cancel();
            setupTracking(Items.FIREWORK_ROCKET, true, currentMode);
            return;
        }

        // Add friend mode
        if (currentMode == Mode.AddFriend) {
            if (mc.crosshairPickEntity == null) return;
            if (!(mc.crosshairPickEntity instanceof Player player)) return;

            RelationsConfig relations = RelationsConfig.get();
            RelationEntry existing = relations.get(player);

            if (existing == null || existing.getType() != RelationType.FRIEND) {
                relations.add(new RelationEntry(player, RelationType.FRIEND));
                // TODO: info message
                if (message.get() && mc.player != null) {
                    mc.player.connection.sendChat("/msg " + player.getName().getString() + " I just friended you on Meteor.");
                }
            } else {
                relations.remove(existing);
                // TODO: info message
            }

            event.cancel();
            return;
        }

        // Normal item use
        Item targetItem = currentMode.item;
        boolean instant = currentMode.immediate;

        if (!swap.beginSwap(targetItem, instant)) {
            if (notify.get()) {
                // TODO: warning notification
            }
            handleNoAction(event);
            return;
        }

        if (instant) {
            throwItemWithRotation();
            swap.endSwap(true);
        } else {
            mc.options.keyUse.setDown(true);
            isUsing = true;
            swappedSlot = mc.player.getInventory().getSelectedSlot();
        }

        event.cancel();
        setupTracking(targetItem, instant, currentMode);
    }

    private void setupTracking(Item item, boolean immediate, Mode trackMode) {
        trackedItem = item;
        trackedSlot = mc.player.getInventory().getSelectedSlot();
        trackedCount = getCountAtSlot(trackedSlot, trackedItem);
        trackedTotalCount = getTotalCount(trackedItem);
        pendingImmediateLog = immediate;
        pendingHoldLog = !immediate;
        trackedMode = trackMode;
    }

    private int getCountAtSlot(int slot, Item expected) {
        if (mc.player == null || slot < 0 || slot >= mc.player.getInventory().getContainerSize()) return -1;
        ItemStack stack = mc.player.getInventory().getItem(slot);
        return stack.getItem() == expected ? stack.getCount() : 0;
    }

    private int getTotalCount(Item item) {
        if (mc.player == null) return -1;
        int total = 0;
        for (int i = 0; i < mc.player.getInventory().getContainerSize(); i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.getItem() == item) total += stack.getCount();
        }
        return total;
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (!isUsing) {
            // Check immediate log on next tick
            if (pendingImmediateLog) {
                if (mc.player == null) {
                    resetTracking();
                    return;
                }
                int current = getCountAtSlot(trackedSlot, trackedItem);
                int total = getTotalCount(trackedItem);
                boolean consumed = (current >= 0 && trackedCount >= 0 && current < trackedCount)
                    || (total >= 0 && trackedTotalCount >= 0 && total < trackedTotalCount);
                if (!consumed) {
                    boolean allowPick = !(trackedMode == Mode.Rocket && mc.player != null && mc.player.isFallFlying());
                    handleNoAction(null, allowPick);
                }
                resetTracking();
            }
            return;
        }

        boolean pressed = true;
        if (mc.player.getMainHandItem().getItem() instanceof BowItem) {
            pressed = BowItem.getPowerForTime(mc.player.getTicksUsingItem()) < 1;
        }
        mc.options.keyUse.setDown(pressed);
    }

    @SubscribeEvent
    private void onPacketSend(PacketEvent event) {
        if (!isUsing) return;
        if (!event.isSend()) return;
        if (event.getPacket() instanceof ServerboundSetCarriedItemPacket packet) {
            if (packet.getSlot() != swappedSlot) {
                stopIfUsing();
            }
        }
    }

    private void stopIfUsing() {
        if (!isUsing) return;
        isUsing = false; // clear first to prevent re-entrant packet handler
        mc.options.keyUse.setDown(false);
        SwapManager.get().endSwap(false);

        if (pendingHoldLog) {
            int current = getCountAtSlot(trackedSlot, trackedItem);
            int total = getTotalCount(trackedItem);
            boolean consumed = (current >= 0 && trackedCount >= 0 && current < trackedCount)
                || (total >= 0 && trackedTotalCount >= 0 && total < trackedTotalCount);
            if (!consumed) {
                boolean allowPick = !(trackedMode == Mode.Rocket && mc.player != null && mc.player.isFallFlying());
                handleNoAction(null, allowPick);
            }
            resetTracking();
        }
    }

    public enum Mode {
        Pearl(Items.ENDER_PEARL, true),
        XP(Items.EXPERIENCE_BOTTLE, true),
        Rocket(Items.FIREWORK_ROCKET, true),
        Bow(Items.BOW, false),
        Gap(Items.GOLDEN_APPLE, false),
        EGap(Items.ENCHANTED_GOLDEN_APPLE, false),
        Chorus(Items.CHORUS_FRUIT, false),
        AddFriend(null, true);

        final Item item;
        final boolean immediate;

        Mode(Item item, boolean immediate) {
            this.item = item;
            this.immediate = immediate;
        }
    }
}
