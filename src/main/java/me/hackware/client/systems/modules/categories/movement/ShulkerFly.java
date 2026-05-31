package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.InventoryUtil;
import me.hackware.client.mixin.MultiPlayerGameModeAccessor;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public class ShulkerFly extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    public enum FlyMode { Normal, Dynamic }

    private final EnumSetting<FlyMode> mode = addSettings(new EnumSetting<>("Mode", "Flight speed mode.", FlyMode.Normal));

    private final NumberSetting<Double> speed = addSettings(new NumberSetting<>("Speed", "Fly speed", 0.5).min(0.1).max(2.0).step(0.1));
    private final NumberSetting<Integer> antiKickInterval = addSettings(new NumberSetting<>("AntiKick", "Ticks between anti-kick drops", 40).min(10).max(80).step(5));
    private final NumberSetting<Integer> openTicks = addSettings(new NumberSetting<>("OpenTicks", "Ticks before closing shulker", 6).min(2).max(12).step(1));
    private final NumberSetting<Integer> closeTicks = addSettings(new NumberSetting<>("CloseTicks", "Ticks to wait before reopening", 13).min(8).max(20).step(1));
    private final BooleanSetting lockY = addSettings(new BooleanSetting("LockY", "Lock Y when not pressing jump/sneak", false));

    // ─── Auto fly upwards settings ──────────────────────────────

    private final SettingGroup autoFlyUpGroup = addSettings(
            new SettingGroup("AutoFlyUp", "Automatically fly upwards to a target Y height.")
                    .toggleable().defaultValue(false));

    private final NumberSetting<Integer> autoFlyUpY = autoFlyUpGroup.addSettings(
            new NumberSetting<>("StartY", "Start auto-flying upwards once above this Y height.", 365)
                    .min(0).max(500).step(1));

    // ─── Dynamic mode settings ───────────────────────────────────

    private final NumberSetting<Double> dynamicBase = addSettings(
            new NumberSetting<>("DynBase", "Base speed for dynamic mode.", 0.42)
                    .min(0.1).max(1.5).step(0.01)
                    .visible(() -> mode.get() == FlyMode.Dynamic));

    private final NumberSetting<Double> dynamicMultiplier = addSettings(
            new NumberSetting<>("DynMultiplier", "Speed multiplier applied every interval.", 1.42)
                    .min(1.01).max(3.0).step(0.01)
                    .visible(() -> mode.get() == FlyMode.Dynamic));

    private final NumberSetting<Integer> dynamicJumpTime = addSettings(
            new NumberSetting<>("DynJumpTime", "Total jump time in ticks (interval = jumpTime / 2 / multiplier).", 12)
                    .min(4).max(40).step(1)
                    .visible(() -> mode.get() == FlyMode.Dynamic));

    private final NumberSetting<Double> dynamicCap = addSettings(
            new NumberSetting<>("DynCap", "Maximum speed cap (0 = uncapped).", 0.0)
                    .min(0.0).max(50.0).step(0.5)
                    .visible(() -> mode.get() == FlyMode.Dynamic));

    private enum State { IDLE, OPENING, CLOSING }

    private State state = State.IDLE;
    private BlockPos shulkerPos = null;
    private int tickCounter = 0;
    private int savedSlot = -1;
    private int shulkerContainerId = -1;
    private int antiKickCounter = 0;
    private boolean swappedChestplate = false;

    // ─── Dynamic mode state ──────────────────────────────────────
    private double dynamicSpeed = 0;
    private int dynamicTickCounter = 0;

    public ShulkerFly() {
        super("ShulkerFly", "Fly using shulker box lid cycling to bypass anti-cheat.", Category.MOVEMENT);
    }

    @Override
    protected void onEnable() {
        state = State.IDLE;
        shulkerPos = null;
        tickCounter = 0;
        savedSlot = -1;
        shulkerContainerId = -1;
        antiKickCounter = 0;
        swappedChestplate = false;
        dynamicSpeed = 0;
        dynamicTickCounter = 0;

        // Swap elytra for chestplate to prevent durability drain
        if (mc.player != null) {
            swappedChestplate = InventoryUtil.silentSwapEquipChestplate();
        }
    }

    @SubscribeEvent
    private void onPreTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null || mc.getConnection() == null || mc.gameMode == null) return;

        // --- Shulker lid cycling ---
        if (state == State.IDLE) {
            shulkerPos = findShulkerBelow();
            if (shulkerPos == null) return;
            swapToSafeSlot();
            openShulker();
            state = State.OPENING;
            tickCounter = 0;
            return;
        }

        tickCounter++;

        if (state == State.OPENING) {
            if (tickCounter >= openTicks.get()) {
                closeShulker();
                state = State.CLOSING;
                tickCounter = 0;
            }
        } else if (state == State.CLOSING) {
            if (tickCounter >= closeTicks.get()) {
                openShulker();
                state = State.OPENING;
                tickCounter = 0;
            }
        }

        // --- Flight velocity ---
        mc.player.fallDistance = 0;
        mc.player.setNoGravity(true);

        double vx = 0, vy = 0, vz = 0;
        double s = getEffectiveSpeed();

        // Vertical movement
        if (autoFlyUpGroup.get() && mc.player.getY() >= autoFlyUpY.get()) {
            vy = s;
        } else if (mc.options.keyJump.isDown()) {
            vy = s;
        } else if (mc.options.keyShift.isDown()) {
            vy = -s;
        }

        // Horizontal movement (based on player yaw)
        float yaw = mc.player.getYRot();
        double forward = 0, strafe = 0;
        if (mc.options.keyUp.isDown()) forward++;
        if (mc.options.keyDown.isDown()) forward--;
        if (mc.options.keyLeft.isDown()) strafe++;
        if (mc.options.keyRight.isDown()) strafe--;

        if (forward != 0 || strafe != 0) {
            double angle = Math.toRadians(yaw);
            double dist = Math.sqrt(forward * forward + strafe * strafe);
            forward /= dist;
            strafe /= dist;
            vx = (strafe * Math.cos(angle) - forward * Math.sin(angle)) * s;
            vz = (forward * Math.cos(angle) + strafe * Math.sin(angle)) * s;
        }

        // Lock Y option: hold altitude when not pressing jump/sneak
        if (lockY.get() && !mc.options.keyJump.isDown() && !mc.options.keyShift.isDown()) {
            vy = 0;
        }

        // Anti-kick: small periodic downward drop to avoid "flying is not enabled" kick
        antiKickCounter++;
        if (antiKickCounter >= antiKickInterval.get()) {
            vy = -0.04;
            antiKickCounter = 0;
        }

        mc.player.setDeltaMovement(vx, vy, vz);
    }

    // ─── Dynamic speed calculation ─────────────────────────────────

    /**
     * Returns the effective speed for this tick.
     * <p>
     * In Dynamic mode, speed increases exponentially: every {@code interval} ticks,
     * the speed is multiplied by {@code dynamicMultiplier}. The interval is derived
     * from the jump time setting: {@code interval = jumpTime / 2 / multiplier}.
     * This mirrors the YBoost concept — the speed ramps up at a rate tied to the
     * jump cadence, creating exponential acceleration until capped or until the
     * server kicks.
     */
    private double getEffectiveSpeed() {
        if (mode.get() == FlyMode.Normal) {
            return speed.get();
        }

        // Dynamic mode: exponential ramp
        dynamicTickCounter++;

        // Interval = jumpTime / 2 / multiplier (factored the same way as YBoost)
        double mult = dynamicMultiplier.get();
        int interval = Math.max(1, (int) (dynamicJumpTime.get() / 2.0 / mult));

        if (dynamicTickCounter >= interval) {
            dynamicTickCounter = 0;
            if (dynamicSpeed == 0) {
                dynamicSpeed = dynamicBase.get();
            } else {
                dynamicSpeed *= mult;
            }

            // Cap if configured
            double cap = dynamicCap.get();
            if (cap > 0 && dynamicSpeed > cap) {
                dynamicSpeed = cap;
            }
        }

        // First tick before any ramp has happened
        if (dynamicSpeed == 0) {
            dynamicSpeed = dynamicBase.get();
        }

        return dynamicSpeed;
    }

    @Override
    public String getInfoString() {
        if (mode.get() == FlyMode.Dynamic) {
            return String.format("%.2f b/t", dynamicSpeed);
        }
        return null;
    }

    private void openShulker() {
        Vec3 hitVec = Vec3.atCenterOf(shulkerPos).add(0, 0.5, 0);
        BlockHitResult hit = new BlockHitResult(hitVec, Direction.UP, shulkerPos, false);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
    }

    private void closeShulker() {
        if (shulkerContainerId >= 0) {
            mc.getConnection().send(new ServerboundContainerClosePacket(shulkerContainerId));
            shulkerContainerId = -1;
        }
    }

    private void swapToSafeSlot() {
        savedSlot = mc.player.getInventory().getSelectedSlot();
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getItem(i).isEmpty()) {
                switchSlot(i);
                return;
            }
        }
        for (int i = 0; i < 9; i++) {
            if (!(mc.player.getInventory().getItem(i).getItem() instanceof BlockItem)) {
                switchSlot(i);
                return;
            }
        }
    }

    private void switchSlot(int slot) {
        mc.player.getInventory().setSelectedSlot(slot);
        mc.getConnection().send(new ServerboundSetCarriedItemPacket(slot));
        if (mc.gameMode instanceof MultiPlayerGameModeAccessor accessor) {
            accessor.hackware$setCarriedIndex(slot);
        }
    }

    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        if (state == State.IDLE) return;
        if (!event.isReceive()) return;

        if (event.getPacket() instanceof ClientboundOpenScreenPacket openPacket) {
            shulkerContainerId = openPacket.getContainerId();
            event.cancel();
        } else if (event.getPacket() instanceof ClientboundContainerSetContentPacket
                || event.getPacket() instanceof ClientboundContainerSetSlotPacket
                || event.getPacket() instanceof ClientboundContainerClosePacket) {
            event.cancel();
        }
    }

    @Override
    protected void onDisable() {
        if (mc.player != null) {
            mc.player.setNoGravity(false);
            mc.player.setDeltaMovement(Vec3.ZERO);

            // Restore elytra if we swapped it out
            if (swappedChestplate) {
                InventoryUtil.silentSwapEquipElytra();
                swappedChestplate = false;
            }
        }
        if (state != State.IDLE && mc.player != null && mc.getConnection() != null) {
            closeShulker();
            if (savedSlot >= 0) {
                switchSlot(savedSlot);
            }
        }
        state = State.IDLE;
        shulkerPos = null;
        tickCounter = 0;
        savedSlot = -1;
        shulkerContainerId = -1;
        antiKickCounter = 0;
    }

    private BlockPos findShulkerBelow() {
        BlockPos playerPos = mc.player.blockPosition();
        for (int dy = 0; dy >= -2; dy--) {
            BlockPos check = playerPos.offset(0, dy, 0);
            BlockState blockState = mc.level.getBlockState(check);
            if (blockState.getBlock() instanceof ShulkerBoxBlock) {
                return check;
            }
        }
        return null;
    }
}
