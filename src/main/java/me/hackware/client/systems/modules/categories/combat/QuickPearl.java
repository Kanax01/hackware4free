package me.hackware.client.systems.modules.categories.combat;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.RotationUtils;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.Rotations;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Instantly throws a pearl on key press with optional rotation and velocity preservation.
 */
public class QuickPearl extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final String ROTATION_ID = "quick-pearl";

    // ═══════════════════════════════════════════════════════════════
    //  Settings
    // ═══════════════════════════════════════════════════════════════

    private final KeybindSetting throwBind = addSettings(
            new KeybindSetting("Throw Bind", "Press to throw a pearl instantly."));

    private final BooleanSetting rotate = addSettings(
            new BooleanSetting("Rotate To Crosshair", "Rotate to current crosshair before throwing.", true));

    private final BooleanSetting requireReady = addSettings(
            new BooleanSetting("Require Ready", "Only throw if pearl cooldown is ready.", true));

    private final BooleanSetting keepVelocity = addSettings(
            new BooleanSetting("Keep Velocity", "Preserve velocity after throw.", true));

    private final BooleanSetting ignoreWhileFlying = addSettings(
            new BooleanSetting("Ignore While Flying", "Do not throw while elytra flying.", false));

    private final BooleanSetting blockWhileFalling = addSettings(
            new BooleanSetting("Block While Falling", "Do not throw while falling (prevents accidental drops).", true));

    // ─── State ───────────────────────────────────────────────────

    private boolean keyReleased = true;

    // ─── Constructor ─────────────────────────────────────────────

    public QuickPearl() {
        super("QuickPearl", "Throws a pearl instantly on a keybind.", Category.COMBAT);
    }

    // ─── Lifecycle ───────────────────────────────────────────────

    @Override
    protected void onDisable() {
        keyReleased = true;
        RotationManager.get().release(ROTATION_ID);
    }

    // ─── Event handler ───────────────────────────────────────────

    @SubscribeEvent
    private void onRender(Render3DEvent event) {
        if (mc.screen != null) return;
        if (!throwBind.isBound()) return;

        boolean pressed = throwBind.isDown(mc.getWindow().handle());
        if (!pressed) keyReleased = true;
        if (pressed && keyReleased) {
            keyReleased = false;
            throwPearl();
        }
    }

    // ─── Core throw logic ────────────────────────────────────────

    private void throwPearl() {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (ignoreWhileFlying.get() && mc.player.isFallFlying()) return;
        if (requireReady.get() && mc.player.getCooldowns().isOnCooldown(new ItemStack(Items.ENDER_PEARL))) return;
        if (blockWhileFalling.get() && mc.player.getDeltaMovement().y < -0.08) return;

        float yaw = mc.player.getYRot();
        float pitch = mc.player.getXRot();

        if (rotate.get()) {
            Float cornerYaw = tryCornerYawSnap();
            if (cornerYaw != null) {
                yaw = cornerYaw;
            }
        }

        performSilentRotation(yaw, pitch);

        Vec3 vel = mc.player.getDeltaMovement();

        boolean used = shouldUseOffhand() && throwOffhandPearl(yaw, pitch);

        if (!used && SwapManager.get().beginSwap(Items.ENDER_PEARL, true)) {
            sendUseItem(InteractionHand.MAIN_HAND, yaw, pitch);
            SwapManager.get().endSwap(true);
            used = true;
        }

        if (used && keepVelocity.get()) mc.player.setDeltaMovement(vel);
    }

    // ─── Offhand throw ───────────────────────────────────────────

    private boolean shouldUseOffhand() {
        return mc.player != null
                && mc.player.isUsingItem()
                && mc.player.getUsedItemHand() == InteractionHand.MAIN_HAND
                && !mc.player.getMainHandItem().is(Items.ENDER_PEARL);
    }

    private boolean throwOffhandPearl(float yaw, float pitch) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return false;

        // Pearl already in offhand — just use it
        if (mc.player.getOffhandItem().is(Items.ENDER_PEARL)) {
            sendUseItem(InteractionHand.OFF_HAND, yaw, pitch);
            return true;
        }

        // Silent swap into offhand
        FindItemResult result = InventoryUtil.find(Items.ENDER_PEARL);
        if (!result.found()) return false;
        if (SwapManager.get().isSlotLocked(result.slot())) return false;

        int slot = result.slot();
        int containerSlot = InventoryUtil.toContainerSlot(slot);
        int syncId = mc.player.inventoryMenu.containerId;

        // Move pearl → offhand
        mc.gameMode.handleInventoryMouseClick(syncId, containerSlot, 40, ClickType.SWAP, mc.player);

        // Throw from offhand
        sendUseItem(InteractionHand.OFF_HAND, yaw, pitch);

        // Move back: offhand → original slot
        mc.gameMode.handleInventoryMouseClick(syncId, containerSlot, 40, ClickType.SWAP, mc.player);

        return true;
    }

    // ─── Rotation helpers ────────────────────────────────────────

    private void performSilentRotation(float yaw, float pitch) {
        RotationManager.get().requestSilentRotation(ROTATION_ID, 100, yaw, pitch);
    }

    /**
     * Attempts to copy only the yaw toward a nearby block corner. Only runs when
     * the player's crosshair is close to a block to avoid affecting long-range throws.
     */
    private Float tryCornerYawSnap() {
        if (mc.player == null || mc.level == null) return null;
        if (!(mc.hitResult instanceof BlockHitResult hit)) return null;
        if (hit.getType() != HitResult.Type.BLOCK) return null;

        Vec3 eye = mc.player.getEyePosition();
        if (eye.distanceToSqr(hit.getLocation()) > 1.0) return null;

        Vec3 target = calculateCornerTarget();
        return RotationUtils.getYRotToVec(eye, target);
    }

    private Vec3 calculateCornerTarget() {
        final double X_OFFSET = Math.PI / 13;
        final double Z_OFFSET = Math.PI / 4;

        double playerX = mc.player.getX();
        double playerZ = mc.player.getZ();

        double x = playerX + Mth.clamp(
                toClosest(playerX, Math.floor(playerX) + X_OFFSET, Math.floor(playerX) + Z_OFFSET) - playerX,
                -0.2, 0.2);

        double z = playerZ + Mth.clamp(
                toClosest(playerZ, Math.floor(playerZ) + X_OFFSET, Math.floor(playerZ) + Z_OFFSET) - playerZ,
                -0.2, 0.2);

        return new Vec3(x, mc.player.getY() - 0.5, z);
    }

    private static double toClosest(double num, double min, double max) {
        double dmin = num - min;
        double dmax = max - num;
        return (dmax > dmin) ? min : max;
    }

    // ─── Packet helper ───────────────────────────────────────────

    private void sendUseItem(InteractionHand hand, float yaw, float pitch) {
        mc.gameMode.startPrediction(mc.level, id ->
                new ServerboundUseItemPacket(hand, id, yaw, pitch));
    }
}
