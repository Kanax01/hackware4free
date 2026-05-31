package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.EnchantUtil;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.api.util.MovementUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;

/**
 * LongJump — sprint-jumps and lunges with a spear for extended distance.
 * Uses the vanilla jufmp + server-applied lunge velocity. Auto-disables on landing.
 */
public class LongJump extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final BooleanSetting spear = addSettings(
            new BooleanSetting("Spear", "Use a spear with the Lunge enchantment for the long jump.", true)
    );

    private boolean jumped;

    public LongJump() {
        super("LongJump", "Strafe jump with a lunge spear for maximum distance.", Category.MOVEMENT);
    }

    @Override
    protected void onEnable() {
        jumped = false;

        if (mc.player == null || mc.level == null) {
            setEnabled(false);
            return;
        }

        if (spear.get() && findLungeSpearSlot() == -1) {
            setEnabled(false);
        }
    }

    @Override
    protected void onDisable() {
        jumped = false;
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.getConnection() == null) {
            setEnabled(false);
            return;
        }

        // Auto-disable once we've jumped and landed
        if (jumped && player.onGround()) {
            setEnabled(false);
            return;
        }

        // Wait until on ground and moving to perform the jump
        if (!jumped && player.onGround() && MovementUtils.isMoving()) {
            // Sprint
            mc.getConnection().send(new ServerboundPlayerCommandPacket(
                    player, ServerboundPlayerCommandPacket.Action.START_SPRINTING));
            player.setSprinting(true);

            // Vanilla jump
            player.jumpFromGround();
            jumped = true;

            // Lunge with spear
            if (spear.get()) {
                performLunge(player);
            }
        }
    }

    private void performLunge(LocalPlayer player) {
        int spearSlot = findLungeSpearSlot();
        if (spearSlot == -1) return;

        FindItemResult result = new FindItemResult(spearSlot, 1);
        boolean swapBegan = SwapManager.get().beginSwap(result, true);
        if (!swapBegan) return;

        // Send STAB action (triggers the lunge)
        mc.getConnection().send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.STAB, BlockPos.ZERO, Direction.DOWN));
        mc.getConnection().send(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));

        SwapManager.get().endSwap(true);
    }

    private int findLungeSpearSlot() {
        if (mc.player == null) return -1;

        for (int i = 0; i <= 8; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;
            if (!stack.is(ItemTags.SPEARS)) continue;
            if (EnchantUtil.has(stack, Enchantments.LUNGE)) return i;
        }
        return -1;
    }
}
