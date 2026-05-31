package me.hackware.client.systems.modules.categories.fun;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.InventoryUtil;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * BoatFly — Grim bypass via legitimate elytra+firework velocity transfer.
 *
 * The previous approach just sent START_FALL_FLYING without actually being
 * airborne or having firework velocity, causing massive desync. Grim checks
 * that elytra flight is REAL — you need to be falling + have firework boost.
 *
 * Correct cycle (each hop):
 * 1. JUMP    — Dismount from boat, become airborne (falling)
 * 2. SWAP    — Equip elytra to chest slot (if not already wearing)
 * 3. FALLFLY — Send START_FALL_FLYING (valid because we're falling + elytra)
 * 4. FIREWORK— Use firework rocket → legitimate elytra velocity, Grim exempts
 * 5. GLIDE   — Move freely during exempt phase (Grim skips prediction)
 * 6. MOUNT   — Remount boat → wasVehicleSwitch=true (next tick also exempt)
 *
 * This creates REAL elytra flight that Grim legitimately exempts, then
 * transfers that exempt state into the boat via remount.
 */
public class BoatFly extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // Cycle phases
    private static final int PHASE_MOUNTED   = 0;
    private static final int PHASE_JUMP      = 1;
    private static final int PHASE_SWAP      = 2;
    private static final int PHASE_FALLFLY   = 3;
    private static final int PHASE_FIREWORK  = 4;
    private static final int PHASE_GLIDE     = 5;
    private static final int PHASE_MOUNT     = 6;

    private final NumberSetting<Double> speed = addSettings(
        new NumberSetting<>("Speed", "Horizontal speed (blocks/tick).", 1.5)
            .min(0.1).max(5.0).step(0.1));

    private final NumberSetting<Double> verticalSpeed = addSettings(
        new NumberSetting<>("V-Speed", "Vertical speed.", 0.5)
            .min(0.05).max(2.0).step(0.05));

    private final NumberSetting<Integer> mountedTicks = addSettings(
        new NumberSetting<>("Mounted Ticks", "Ticks to stay mounted between hops.", 5)
            .min(2).max(20).step(1));

    private final NumberSetting<Integer> glideTicks = addSettings(
        new NumberSetting<>("Glide Ticks", "Ticks to fly per hop.", 4)
            .min(1).max(15).step(1));

    private final BooleanSetting antiKick = addSettings(
        new BooleanSetting("Anti Kick", "Periodic small drops to prevent fly-kick.", true));

    private final NumberSetting<Integer> antiKickInterval = addSettings(
        new NumberSetting<>("AK Interval", "Ticks between anti-kick drops.", 30)
            .min(10).max(80).step(5));

    private final BooleanSetting swapBack = addSettings(
        new BooleanSetting("Swap Back", "Swap chestplate back after mounting.", true));

    // State
    private int tickCounter = 0;
    private int phase = PHASE_MOUNTED;
    private int phaseTimer = 0;
    private Entity boatEntity = null;

    public BoatFly() {
        super("BoatFly", "Elytra+firework velocity transfer to boat — legitimate Grim exempt.", Category.FUN);
    }

    @Override
    protected void onEnable() {
        tickCounter = 0;
        phase = PHASE_MOUNTED;
        phaseTimer = 0;
        boatEntity = null;
    }

    @Override
    public String getInfoString() {
        if (mc.player == null) return null;
        return switch (phase) {
            case PHASE_MOUNTED -> "mounted";
            case PHASE_JUMP -> "jump";
            case PHASE_SWAP -> "swap";
            case PHASE_FALLFLY -> "fallfly";
            case PHASE_FIREWORK -> "firework";
            case PHASE_GLIDE -> "glide";
            case PHASE_MOUNT -> "mount";
            default -> null;
        };
    }

    @SubscribeEvent
    private void onPacketReceive(PacketEvent event) {
        if (!event.isReceive() || mc.player == null) return;

        // Suppress setbacks during cycle
        if (event.getPacket() instanceof ClientboundPlayerPositionPacket tp) {
            if (phase != PHASE_MOUNTED) {
                event.cancel();
                mc.getConnection().send(new ServerboundAcceptTeleportationPacket(tp.id()));
                mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
                    mc.player.getX(), mc.player.getY(), mc.player.getZ(),
                    mc.player.getYRot(), mc.player.getXRot(), true, false));
            }
        }
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.getConnection() == null) return;

        tickCounter++;

        switch (phase) {
            case PHASE_MOUNTED -> tickMounted();
            case PHASE_JUMP -> tickJump();
            case PHASE_SWAP -> tickSwap();
            case PHASE_FALLFLY -> tickFallFly();
            case PHASE_FIREWORK -> tickFirework();
            case PHASE_GLIDE -> tickGlide();
            case PHASE_MOUNT -> tickMount();
        }
    }

    /**
     * MOUNTED: In boat, moving via vehicle packets. After mountedTicks, dismount.
     */
    private void tickMounted() {
        Entity vehicle = mc.player.getVehicle();
        if (vehicle == null) {
            // Not in boat yet — try to find and mount one
            if (boatEntity != null && boatEntity.isAlive() &&
                mc.player.distanceTo(boatEntity) < 5) {
                mc.getConnection().send(ServerboundInteractPacket.createInteractionPacket(
                    boatEntity, false, InteractionHand.MAIN_HAND));
                mc.player.startRiding(boatEntity, true, false);
            }
            return;
        }

        boatEntity = vehicle;
        phaseTimer++;

        // Move vehicle while mounted
        Vec3 desired = calculateDesiredMovement();
        Vec3 newPos = vehicle.position().add(desired);
        mc.getConnection().send(new ServerboundMoveVehiclePacket(
            newPos, mc.player.getYRot(), 0, true));
        vehicle.setPos(newPos.x, newPos.y, newPos.z);
        vehicle.setDeltaMovement(Vec3.ZERO);
        vehicle.setNoGravity(true);

        // After enough ticks, start the hop cycle
        if (phaseTimer >= mountedTicks.get()) {
            // Dismount (jump out of boat)
            mc.getConnection().send(new ServerboundPlayerInputPacket(
                new Input(false, false, false, false, true, true, false)));
            mc.player.stopRiding();

            phase = PHASE_JUMP;
            phaseTimer = 0;
        }
    }

    /**
     * JUMP: We just dismounted. Wait 1 tick to be airborne (falling).
     * Elytra activation requires !onGround.
     */
    private void tickJump() {
        // Send a position packet showing we're falling (not on ground)
        Vec3 pos = mc.player.position();
        mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
            pos.x, pos.y - 0.1, pos.z,
            mc.player.getYRot(), mc.player.getXRot(), false, false));
        mc.player.setPos(pos.x, pos.y - 0.1, pos.z);

        phase = PHASE_SWAP;
    }

    /**
     * SWAP: Equip elytra to chest slot via inventory manipulation.
     */
    private void tickSwap() {
        if (!mc.player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            boolean swapped = InventoryUtil.silentSwapEquipElytra();
            if (!swapped) {
                // No elytra available — abort cycle, remount
                phase = PHASE_MOUNT;
                return;
            }
        }

        phase = PHASE_FALLFLY;
    }

    /**
     * FALLFLY: Send START_FALL_FLYING. Now legitimate because we're
     * airborne with elytra equipped.
     */
    private void tickFallFly() {
        mc.getConnection().send(new ServerboundPlayerCommandPacket(
            mc.player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));

        phase = PHASE_FIREWORK;
    }

    /**
     * FIREWORK: Use a firework rocket to get legitimate elytra velocity.
     * This is what makes Grim actually accept the elytra flight as real.
     */
    private void tickFirework() {
        fireRocket();

        phase = PHASE_GLIDE;
        phaseTimer = 0;
    }

    /**
     * GLIDE: Elytra flight with firework velocity — Grim fully exempts.
     * Move freely for glideTicks, then remount.
     */
    private void tickGlide() {
        phaseTimer++;

        Vec3 desired = calculateDesiredMovement();
        Vec3 currentPos = mc.player.position();
        Vec3 newPos = currentPos.add(desired);

        // Send movement (Grim exempt because legitimate elytra+firework)
        mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
            newPos.x, newPos.y, newPos.z,
            mc.player.getYRot(), mc.player.getXRot(), false, false));
        mc.player.setPos(newPos.x, newPos.y, newPos.z);

        // Move boat to follow us
        if (boatEntity != null && boatEntity.isAlive()) {
            boatEntity.setPos(newPos.x, newPos.y, newPos.z);
        }

        // Anti-kick
        if (antiKick.get() && tickCounter % antiKickInterval.get() == 0) {
            mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
                newPos.x, newPos.y - 0.04, newPos.z,
                mc.player.getYRot(), mc.player.getXRot(), false, false));
        }

        if (phaseTimer >= glideTicks.get()) {
            phase = PHASE_MOUNT;
        }
    }

    /**
     * MOUNT: Remount boat. This triggers wasVehicleSwitch in Grim,
     * giving teleport treatment for next tick. If swapBack, re-equip chestplate.
     */
    private void tickMount() {
        if (boatEntity != null && boatEntity.isAlive()) {
            mc.getConnection().send(ServerboundInteractPacket.createInteractionPacket(
                boatEntity, false, InteractionHand.MAIN_HAND));
            mc.player.startRiding(boatEntity, true, false);
        }

        // Swap chestplate back for protection
        if (swapBack.get() && mc.player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            InventoryUtil.silentSwapEquipChestplate();
        }

        phase = PHASE_MOUNTED;
        phaseTimer = 0;
    }

    /**
     * Fires a firework rocket. Checks offhand first, then hotbar, then inventory.
     */
    private void fireRocket() {
        if (mc.player.getOffhandItem().is(Items.FIREWORK_ROCKET)) {
            mc.getConnection().send(new ServerboundUseItemPacket(
                InteractionHand.OFF_HAND, 0, mc.player.getYRot(), mc.player.getXRot()));
            return;
        }

        // Find firework in hotbar
        int src = -1;
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getItem(i).is(Items.FIREWORK_ROCKET)) {
                src = i;
                break;
            }
        }
        if (src == -1) {
            InventoryUtil.FindItemResult inv = InventoryUtil.find(Items.FIREWORK_ROCKET);
            if (inv.found()) src = inv.slot();
        }
        if (src == -1) return; // No fireworks available

        // Swap to offhand, use, swap back
        int containerSrc = InventoryUtil.toContainerSlot(src);
        int syncId = mc.player.inventoryMenu.containerId;
        mc.gameMode.handleInventoryMouseClick(syncId, containerSrc, 40, ClickType.SWAP, mc.player);
        mc.getConnection().send(new ServerboundUseItemPacket(
            InteractionHand.OFF_HAND, 0, mc.player.getYRot(), mc.player.getXRot()));
        mc.gameMode.handleInventoryMouseClick(syncId, containerSrc, 40, ClickType.SWAP, mc.player);
    }

    private Vec3 calculateDesiredMovement() {
        float yaw = mc.player.getYRot();
        double motionX = 0, motionZ = 0, motionY = 0;

        boolean forward = mc.options.keyUp.isDown();
        boolean backward = mc.options.keyDown.isDown();
        boolean left = mc.options.keyLeft.isDown();
        boolean right = mc.options.keyRight.isDown();
        boolean up = mc.options.keyJump.isDown();
        boolean down = mc.options.keyShift.isDown();

        double rad = Math.toRadians(yaw);
        double sin = Math.sin(rad);
        double cos = Math.cos(rad);

        if (forward) { motionX -= sin * speed.get(); motionZ += cos * speed.get(); }
        if (backward) { motionX += sin * speed.get(); motionZ -= cos * speed.get(); }
        if (left) { motionX += cos * speed.get(); motionZ += sin * speed.get(); }
        if (right) { motionX -= cos * speed.get(); motionZ -= sin * speed.get(); }
        if (up) motionY = verticalSpeed.get();
        else if (down) motionY = -verticalSpeed.get();
        else motionY = -0.04;

        return new Vec3(motionX, motionY, motionZ);
    }

    @Override
    protected void onDisable() {
        if (mc.player != null && mc.player.isPassenger()) {
            Entity vehicle = mc.player.getVehicle();
            if (vehicle != null) {
                vehicle.setNoGravity(false);
            }
        }
        phase = PHASE_MOUNTED;
        boatEntity = null;
    }
}
