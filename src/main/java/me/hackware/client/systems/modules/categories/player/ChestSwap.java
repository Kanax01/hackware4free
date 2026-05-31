package me.hackware.client.systems.modules.categories.player;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.EventPriority;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.OpenScreenEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.InventoryUtil;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.combat.AutoArmor;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.effect.MobEffects;

public class ChestSwap extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final KeybindSetting swapBind = addSettings(new KeybindSetting("Swap", "Swaps on this key press."));
    private final SettingGroup autoSwap = addSettings(new SettingGroup("Automatic", "Automatic elytra/chestplate swapping.").toggleable());
    private final BooleanSetting autoSwapContainerSyncFix = autoSwap.addSettings(new BooleanSetting("Container Fix","Automatically re-sync chestplate/elytra swaps when closing GUIs.", true));
    private final BooleanSetting autoSwapFirework = autoSwap.addSettings(new BooleanSetting("Firework Boost",
            "After auto-equipping the elytra & start-flying, silent-swap a firework rocket to offhand and use it.", false));

    public ChestSwap() {
        super("ChestSwap", "Automatically swaps between a chestplate and an elytra.", Category.PLAYER);
    }

    // ─── Always listen for swap keybind events ───────────────────

    @Override
    public void toggle() {
        super.toggle();
        // Re-register on EventBus when disabled so the swap keybind still works
        if (!isEnabled()) {
            EventBus.get().register(this);
        }
    }

    @Override
    public void activateFromConfig() {
        super.activateFromConfig();
        // Ensure we're always listening even if module starts disabled
        if (!isEnabled()) {
            EventBus.get().register(this);
        }
    }

    private boolean keyUnpressed = false;
    private Screen lastScreen;

    /**
     * Keybind check — runs every render frame at highest priority.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    private void onRender(Render3DEvent event) {
        if (mc.player == null) return;

        // Ignore keypresses while any GUI is open (except chat or inventories)
        if (mc.screen != null && !(mc.screen instanceof ChatScreen) && !(mc.screen instanceof AbstractContainerScreen<?>)) {
            keyUnpressed = false;
            return;
        }

        // Avoid activating the module while typing
        if (mc.screen instanceof ChatScreen) {
            keyUnpressed = false;
            return;
        }

        // Swap key logic
        if (!swapBind.isBound()) return;
        boolean pressed = swapBind.isDown(mc.getWindow().handle());
        if (!pressed) keyUnpressed = true;
        else if (keyUnpressed) {
            keyUnpressed = false;
            swap();
        }
    }

    /**
     * Handles container GUI screen change events.
     */
    @SubscribeEvent
    private void onOpenScreen(OpenScreenEvent event) {
        if (mc.screen instanceof AbstractContainerScreen<?> && !(event.getScreen() instanceof AbstractContainerScreen<?>)) {
            onContainerGuiClosed();
        } else {
            lastScreen = event.getScreen();
        }
    }

    /**
     * Called when a container GUI is closed.
     */
    private void onContainerGuiClosed() {
        if (!isEnabled()) return;
        if (!isAutoSwapEnabled()) return;
        if (!autoSwapContainerSyncFix.get()) return;

        // If the last screen is our own inventory, do nothing
        if (lastScreen instanceof AbstractContainerScreen<?> handledScreen) {
            AbstractContainerMenu screenHandler = handledScreen.getMenu();
            if (screenHandler == mc.player.inventoryMenu) return;
        }

        AbstractContainerMenu container = mc.player.inventoryMenu;
        mc.gameMode.handleInventoryMouseClick(container.containerId, 1, 0, ClickType.SWAP, mc.player);
        mc.gameMode.handleInventoryMouseClick(container.containerId, 2, 0, ClickType.SWAP, mc.player);
        mc.gameMode.handleInventoryMouseClick(container.containerId, 1, 0, ClickType.SWAP, mc.player);
    }

    public boolean isAutoSwapEnabled() {
        return autoSwap.get();
    }

    /**
     * Called from mixin when checking if the player can start fall flying.
     * (LocalPlayerMixin → aiStep, before tryToStartFallFlying())
     */
    public void onFallFlyingCheckChestSlot() {
        if (!this.isEnabled()) return;
        if (!isAutoSwapEnabled()) return;
        if (mc.screen != null) return;
        if (mc.player.hasEffect(MobEffects.LEVITATION)) return;
        if (mc.player.isFallFlying()) return;
        if (mc.player.isInWater() || mc.player.isInLava()) return;
        if (mc.player.onGround()) return;

        // Equip elytra unless we're already wearing a healthy one.
        ItemStack chest = mc.player.getItemBySlot(EquipmentSlot.CHEST);
        boolean alreadyElytra = chest.is(Items.ELYTRA) && chest.getDamageValue() <= chest.getMaxDamage() - 1;
        if (!alreadyElytra) {
            toggleElytra();
        }

        // Arm firework boost — fires next tick once fall-flying has actually started
        // (vanilla's tryToStartFallFlying runs right after this hook and sends the
        // ServerboundPlayerCommandPacket.START_FALL_FLYING packet).
        if (autoSwapFirework.get()) {
            pendingFirework = true;
            pendingFireworkTicks = 0;
        }
    }

    /**
     * Called from mixin when the player stops flying.
     * (LocalPlayerMixin → onSyncedDataUpdated, when FLAGS change while wasFallFlying)
     */
    public void onStopFlying() {
        if (!this.isEnabled()) return;
        if (!isAutoSwapEnabled()) return;
        if (!mc.player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) return;
        if (mc.player.isFallFlying()) return;
        if (mc.player.isInWater()) return;
        if (mc.player.onClimbable()) return; // Don't swap when brushing through vines/ladders mid-flight
        notifyAutoArmorChestplate();
        toggleChestplate();
    }

    /**
     * Toggles between elytra and chestplate.
     */
    public void swap() {
        if (mc.player == null) return;
        Item currentItem = mc.player.getItemBySlot(EquipmentSlot.CHEST).getItem();
        if (currentItem == Items.ELYTRA) {
            notifyAutoArmorChestplate();
            toggleChestplate();
        } else {
            toggleElytra();
        }
    }

    /**
     * Equips a chestplate.
     */
    public void toggleChestplate() {
        InventoryUtil.silentSwapEquipChestplate();
    }

    /**
     * Equips an elytra.
     */
    public void toggleElytra() {
        ItemStack chestStack = mc.player.getItemBySlot(EquipmentSlot.CHEST);
        Equippable equippable = chestStack.get(DataComponents.EQUIPPABLE);
        if (equippable != null && equippable.slot() == EquipmentSlot.CHEST && !chestStack.is(Items.ELYTRA)) {
            InventoryUtil.silentSwapEquipElytra();
        } else if (!InventoryUtil.silentSwapEquipChestplate()) {
            InventoryUtil.silentSwapEquipElytra();
        }
    }

    private void notifyAutoArmorChestplate() {
        AutoArmor autoArmor = ModuleManager.get().getModule(AutoArmor.class);
        if (autoArmor != null) autoArmor.onChestSwapToChestplate();
    }

    // ─── Firework boost ──────────────────────────────────────────

    /** Max ticks to wait for fall-flying state to confirm before giving up. */
    private static final int FIREWORK_WAIT_TICKS = 5;

    private boolean pendingFirework;
    private int pendingFireworkTicks;

    @SubscribeEvent
    private void onTick(TickEvent event) {
        if (!pendingFirework) return;
        if (mc.player == null || mc.gameMode == null || mc.getConnection() == null) {
            pendingFirework = false;
            return;
        }
        if (!mc.player.isFallFlying()) {
            if (++pendingFireworkTicks > FIREWORK_WAIT_TICKS) pendingFirework = false;
            return;
        }
        pendingFirework = false;
        useFireworkSilently(mc.player);
    }

    /**
     * Silent-swaps a firework rocket from the inventory into the offhand,
     * sends a use-item packet, then swaps back. Uses SwapManager's offhand API.
     */
    private void useFireworkSilently(LocalPlayer player) {
        int invSlot = findFireworkSlot(player);
        if (invSlot < 0) return;

        SwapManager sm = SwapManager.get();
        if (!sm.beginOffhandSwap(invSlot)) return;
        // use offhand
        mc.getConnection().send(new ServerboundUseItemPacket(InteractionHand.OFF_HAND, 0, player.getYRot(), player.getXRot()));
        // swap back
        sm.endOffhandSwap();
    }

    private static int findFireworkSlot(LocalPlayer player) {
        var inv = player.getInventory();
        for (int i = 0; i < 9; i++) {
            if (inv.getItem(i).is(Items.FIREWORK_ROCKET)) return i;
        }
        for (int i = 9; i < 36; i++) {
            if (inv.getItem(i).is(Items.FIREWORK_ROCKET)) return i;
        }
        return -1;
    }
}
