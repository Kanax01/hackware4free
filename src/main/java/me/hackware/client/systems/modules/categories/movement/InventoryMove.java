package me.hackware.client.systems.modules.categories.movement;

import com.mojang.blaze3d.platform.InputConstants;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.render.OpenScreenEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.*;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static org.lwjgl.glfw.GLFW.*;

/**
 * Allows performing various actions (movement, rotation, etc.) while inventory
 * GUIs are open. Ported from the master branch Meteor-based implementation and
 * adapted to Hackware's module/event API.
 */
public class InventoryMove extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final double MAX_CONTAINER_RANGE_SQ = 64.0;

    private final BooleanSetting inventory = addSettings(new BooleanSetting("Inventory", "Allows movement while in your inventory screens.", true));
    private final BooleanSetting containers = addSettings(new BooleanSetting("Containers", "Allows movement while in container screens such as crafting or smithing.", true));
    private final BooleanSetting clickGui = addSettings(new BooleanSetting("ClickGUI", "Allows movement while the ClickGUI is open.", false));
    private final BooleanSetting preventClose = addSettings(new BooleanSetting("Keep Open", "Prevents allowed inventory screens from closing unless you explicitly exit them.", true));

    private final SettingGroup actionsGroup =  new SettingGroup("Actions");
    private final BooleanSetting jump = actionsGroup.addSettings(new BooleanSetting("Jump", "Allows you to jump while in GUIs.", true));
    private final BooleanSetting sneak = actionsGroup.addSettings(new BooleanSetting("Sneak", "Allows you to sneak while in GUIs.", false));
    private final SettingGroup rotateEnabled = addSettings(new SettingGroup("Rotate", "Allows you to use your arrow keys to rotate while in GUIs.").toggleable().defaultValue(true));

    private final NumberSetting<Float> rotateSpeed = rotateEnabled.addSettings(new NumberSetting<>("Speed", "Rotation speed while in GUIs.", 3.0f).min(0f).max(8.0f).step(0.5f));

    private int allowCloseTicks;
    private Vec3 containerAnchor;
    private int containerAnchorEntityId = -1;

    private boolean hasStoredRotation;
    private float storedYaw;
    private float storedPitch;

    private volatile boolean serverClosePending;

    // ─── Constructor ─────────────────────────────────────────────

    public InventoryMove() {
        super("InventoryMove", "Allows you to perform various actions while in inventory GUIs.", Category.MOVEMENT);
    }

    // ─── Public API ──────────────────────────────────────────────

    /**
     * Allows the next GUI close action to succeed even if keep-open is enabled.
     * Useful for other modules (e.g., AutoRekit) that need to close a container
     * programmatically.
     */
    public void allowNextClose() {
        if (!preventClose.get()) return;
        allowCloseTicks = Math.max(allowCloseTicks, 10);
    }

    /**
     * Returns true if space should be suppressed from normal screen handling
     * (because jump is enabled and jump key is on its default binding).
     */
    public boolean disableSpace() {
        return isEnabled() && jump.get() && mc.options.keyJump.isDefault();
    }

    /**
     * Returns true if arrow keys should be suppressed from normal screen handling
     * (because rotation is enabled).
     */
    public boolean disableArrows() {
        return isEnabled() && rotateEnabled.get();
    }

    // ─── Lifecycle ───────────────────────────────────────────────

    @Override
    protected void onEnable() {
        allowCloseTicks = 0;
        resetAnchor();
        clearStoredRotation();
    }

    @Override
    protected void onDisable() {
        set(mc.options.keyUp, false);
        set(mc.options.keyDown, false);
        set(mc.options.keyLeft, false);
        set(mc.options.keyRight, false);

        if (jump.get()) set(mc.options.keyJump, false);
        if (sneak.get()) set(mc.options.keyShift, false);

        allowCloseTicks = 0;
        resetAnchor();
        clearStoredRotation();
    }

    // ─── Event: Tick (movement input + anchor validation) ────────

    @SubscribeEvent
    private void onTick(TickEvent event) {
        if (allowCloseTicks > 0) allowCloseTicks--;

        // Force-close if container is out of range
        if (preventClose.get() && mc.screen instanceof AbstractContainerScreen<?> handled) {
            if (shouldForceClose(handled)) closeContainer();
        }

        // Movement input
        if (!skipMovement()) {
            set(mc.options.keyUp, isKeyDown(mc.options.keyUp));
            set(mc.options.keyDown, isKeyDown(mc.options.keyDown));
            set(mc.options.keyLeft, isKeyDown(mc.options.keyLeft));
            set(mc.options.keyRight, isKeyDown(mc.options.keyRight));

            if (jump.get()) set(mc.options.keyJump, isKeyDown(mc.options.keyJump));
            if (sneak.get()) set(mc.options.keyShift, isKeyDown(mc.options.keyShift));
        }
    }

    // ─── Event: Render3D (arrow-key rotation) ────────────────────

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (skipRotation()) return;
        if (!rotateEnabled.get()) return;
        if (mc.player == null) return;

        // partialTick from DeltaTracker is the frame delta in ticks
        float rotationDelta = Math.min((float) (rotateSpeed.get() * event.getPartialTick()), 100);

        float yaw = mc.player.getYRot();
        float pitch = mc.player.getXRot();

        if (isGlfwKeyDown(GLFW_KEY_LEFT))  yaw -= rotationDelta;
        if (isGlfwKeyDown(GLFW_KEY_RIGHT)) yaw += rotationDelta;
        if (isGlfwKeyDown(GLFW_KEY_UP))    pitch -= rotationDelta;
        if (isGlfwKeyDown(GLFW_KEY_DOWN))  pitch += rotationDelta;

        pitch = Mth.clamp(pitch, -90, 90);

        mc.player.setYRot(yaw);
        mc.player.setXRot(pitch);
    }

    // ─── Event: OpenScreen (prevent-close + anchor management) ───

    @SubscribeEvent
    private void onOpenScreen(OpenScreenEvent event) {
        Screen current = mc.screen;

        // A new screen is being opened
        if (event.getScreen() != null) {
            serverClosePending = false;
            captureAnchor(event.getScreen());
            storeRotation();
            return;
        }

        // Screen is being closed (screen == null)

        // Server requested close
        if (serverClosePending) {
            serverClosePending = false;
            resetAnchor();
            clearStoredRotation();
            return;
        }

        // Anvil screens always close (don't block)
        if (current instanceof AnvilScreen) {
            resetAnchor();
            clearStoredRotation();
            return;
        }

        // If the anvil is empty, allow it to close even with keep-open
        if (current instanceof AnvilScreen anvil && isAnvilEmpty(anvil)) {
            resetAnchor();
            restoreRotation();
            return;
        }

        // Prevent forced closes while keep-open is enabled
        if (shouldPreventClosingScreen(current)) {
            if (current instanceof AbstractContainerScreen<?> handled) {
                if (!shouldForceClose(handled)) {
                    event.cancel();
                    return;
                }
            } else {
                event.cancel();
                return;
            }
        }

        resetAnchor();
        if (!shouldPreventClosing()) {
            clearStoredRotation();
            return;
        }

        // External/programmatic close — clear hold state
        allowCloseTicks = 0;
    }

    // ─── Event: Packet (server-side close interception) ──────────

    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        if (event.isReceive() && event.getPacket() instanceof ClientboundContainerClosePacket) {
            if (shouldPreventClosingAny()
                && mc.screen instanceof AbstractContainerScreen<?> handled
                && !shouldForceClose(handled)) {
                event.cancel();
                serverClosePending = false;
                return;
            }
            serverClosePending = true;
        }

        if (event.isSend() && event.getPacket() instanceof ServerboundContainerClosePacket) {
            allowCloseTicks = Math.max(allowCloseTicks, 6);
        }
    }

    // ─── Screen Key Handling ─────────────────────────────────────

    /**
     * Called from ScreenMixin when a key is pressed while a screen is open.
     * Handles Escape/Inventory key to explicitly close screens when keep-open
     * would otherwise block them.
     *
     * @return true if the key was consumed (caller should cancel further handling)
     */
    public boolean handleScreenKeyPress(int keyCode, int scanCode) {
        if (mc.player == null || mc.screen == null) return false;
        if (mc.level == null || mc.getConnection() == null) return false;
        if (mc.screen instanceof DisconnectedScreen) return false;
        if (mc.screen instanceof SignEditScreen || mc.screen instanceof HangingSignEditScreen) return false;
        if (isTyping()) return false;

        boolean escapePressed = keyCode == GLFW_KEY_ESCAPE;
        boolean inventoryPressed = mc.options.keyInventory.key.getValue() == keyCode;

        if (escapePressed || inventoryPressed) {
            allowCloseTicks = Math.max(allowCloseTicks, 6);
            Screen screen = mc.screen;

            if (screen instanceof AbstractContainerScreen<?>) {
                closeContainer();
            } else {
                mc.setScreen(null);
            }
            return true;
        }

        return false;
    }

    // ─── Internal: Key State Management ──────────────────────────

    private void set(KeyMapping bind, boolean pressed) {
        bind.setDown(pressed);
    }

    private boolean isKeyDown(KeyMapping bind) {
        if (mc.getWindow() == null) return false;
        InputConstants.Key key = bind.key;
        if (key.getValue() == GLFW_KEY_UNKNOWN) return false;
        return InputConstants.isKeyDown(mc.getWindow(), key.getValue());
    }

    private boolean isGlfwKeyDown(int keyCode) {
        if (mc.getWindow() == null) return false;
        return InputConstants.isKeyDown(mc.getWindow(), keyCode);
    }

    // ─── Internal: Screen Checks ─────────────────────────────────

    private boolean shouldPreventClosing() {
        return preventClose.get() && allowCloseTicks <= 0 && !skipRotation();
    }

    private boolean shouldPreventClosingAny() {
        return preventClose.get() && allowCloseTicks <= 0;
    }

    private boolean shouldPreventClosingScreen(Screen screen) {
        if (!shouldPreventClosingAny()) return false;
        if (screen instanceof AbstractContainerScreen<?>) return true;
        if (screen instanceof ClickGUIScreen) return clickGui.get();
        return false;
    }

    public boolean skipMovement() {
        if (mc.screen == null) return true;
        if (isTyping()) return true;
        return !canUseCurrentScreen();
    }

    public boolean skipRotation() {
        if (mc.screen == null) return true;
        return !canUseCurrentScreen();
    }

    private boolean canUseCurrentScreen() {
        return canUseScreen(mc.screen);
    }

    private boolean canUseScreen(Screen screen) {
        if (screen instanceof net.minecraft.client.gui.screens.ChatScreen) return false;
        if (screen instanceof SignEditScreen) return false;
        if (screen instanceof HangingSignEditScreen) return false;
        if (screen instanceof CommandBlockEditScreen) return false;
        if (screen instanceof MinecartCommandBlockEditScreen) return false;
        if (screen instanceof StructureBlockEditScreen) return false;

        if (screen instanceof ClickGUIScreen) return clickGui.get();

        if (screen instanceof CreativeModeInventoryScreen) return inventory.get();
        if (screen instanceof InventoryScreen) return inventory.get();

        if (screen instanceof AbstractContainerScreen<?>) return containers.get();

        return false;
    }

    private boolean isTyping() {
        if (mc.screen == null) return false;
        var focused = mc.screen.getFocused();
        return focused instanceof EditBox editBox && editBox.isFocused();
    }

    // ─── Internal: Anchor Management ─────────────────────────────

    private void resetAnchor() {
        containerAnchor = null;
        containerAnchorEntityId = -1;
    }

    private void captureAnchor(Screen screen) {
        resetAnchor();
        if (!(screen instanceof AbstractContainerScreen<?>)) return;
        if (mc.hitResult == null) return;

        HitResult hit = mc.hitResult;
        if (hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult blockHit) {
            containerAnchor = Vec3.atCenterOf(blockHit.getBlockPos());
            return;
        }

        if (hit.getType() == HitResult.Type.ENTITY && hit instanceof EntityHitResult entityHit && entityHit.getEntity() != null) {
            containerAnchorEntityId = entityHit.getEntity().getId();
        }
    }

    // ─── Internal: Rotation Storage ──────────────────────────────

    private void storeRotation() {
        if (hasStoredRotation) return;
        if (!rotateEnabled.get()) return;
        if (mc.player == null) return;

        storedYaw = mc.player.getYRot();
        storedPitch = mc.player.getXRot();
        hasStoredRotation = true;
    }

    private void restoreRotation() {
        if (!hasStoredRotation) return;
        if (mc.player == null) {
            clearStoredRotation();
            return;
        }

        mc.player.setYRot(storedYaw);
        mc.player.setXRot(storedPitch);
        clearStoredRotation();
    }

    private void clearStoredRotation() {
        hasStoredRotation = false;
        storedYaw = 0f;
        storedPitch = 0f;
    }

    // ─── Internal: Force-Close Logic ─────────────────────────────

    private boolean shouldForceClose(AbstractContainerScreen<?> handled) {
        if (mc.player == null) return false;

        if (handled instanceof AnvilScreen anvil && isTooExpensive(anvil)) return true;

        // Don't kick users out while elytra-flying
        if (mc.player.isFallFlying()) return false;

        if (handled.getMenu() != null && !handled.getMenu().stillValid(mc.player)) return true;
        if (containerAnchor != null && mc.player.distanceToSqr(containerAnchor) > MAX_CONTAINER_RANGE_SQ) return true;

        if (containerAnchorEntityId != -1 && mc.level != null) {
            Entity entity = mc.level.getEntity(containerAnchorEntityId);
            return entity != null && mc.player.distanceToSqr(entity) > MAX_CONTAINER_RANGE_SQ;
        }

        return false;
    }

    private boolean isAnvilEmpty(AnvilScreen anvil) {
        if (anvil == null) return true;
        var menu = anvil.getMenu();
        return menu.getSlot(0).getItem().isEmpty() && menu.getSlot(1).getItem().isEmpty();
    }

    private boolean isTooExpensive(AnvilScreen anvil) {
        if (anvil == null || mc.player == null) return false;
        return anvil.getMenu().getCost() >= 40 && !mc.player.getAbilities().instabuild;
    }

    private void closeContainer() {
        allowNextClose();
        if (mc.player == null) return;

        if (mc.player.containerMenu != null && !mc.player.containerMenu.getCarried().isEmpty()) {
            // Drop cursor stack to avoid ghost items when forcing a close
            mc.gameMode.handleInventoryMouseClick(
                mc.player.containerMenu.containerId,
                -999, 0,
                ClickType.THROW,
                mc.player
            );
        }

        mc.player.closeContainer();
    }
}
