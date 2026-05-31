package me.hackware.client.systems.modules.categories.player;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.utility.AutoRename;
import me.hackware.client.systems.modules.categories.utility.AutoTrim;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;

/**
 * Various inventory-related utilities such as fast container output retrieval.
 */
public class InventoryTweaks extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // ─── Quick Container ─────────────────────────────────────────

    private final SettingGroup quickContainer = addSettings(
        new SettingGroup("Quick Container", "Instantly shift-click output slots in processing containers.")
            .toggleable()
            .defaultValue(false));

    private final BooleanSetting furnace = quickContainer.addSettings(
        new BooleanSetting("Furnace", "Apply to furnaces.").defaultValue(true));
    private final BooleanSetting blastFurnace = quickContainer.addSettings(
        new BooleanSetting("Blast Furnace", "Apply to blast furnaces.").defaultValue(true));
    private final BooleanSetting smoker = quickContainer.addSettings(
        new BooleanSetting("Smoker", "Apply to smokers.").defaultValue(true));
    private final BooleanSetting craftingTable = quickContainer.addSettings(
        new BooleanSetting("Crafting Table", "Apply to crafting tables.").defaultValue(true));
    private final BooleanSetting anvil = quickContainer.addSettings(
        new BooleanSetting("Anvil", "Apply to anvils.").defaultValue(true));
    private final BooleanSetting grindstone = quickContainer.addSettings(
        new BooleanSetting("Grindstone", "Apply to grindstones.").defaultValue(true));
    private final BooleanSetting stonecutter = quickContainer.addSettings(
        new BooleanSetting("Stonecutter", "Apply to stonecutters.").defaultValue(true));
    private final BooleanSetting smithingTable = quickContainer.addSettings(
        new BooleanSetting("Smithing Table", "Apply to smithing tables.").defaultValue(true));
    private final BooleanSetting loom = quickContainer.addSettings(
        new BooleanSetting("Loom", "Apply to looms.").defaultValue(false));
    private final BooleanSetting cartographyTable = quickContainer.addSettings(
        new BooleanSetting("Cartography Table", "Apply to cartography tables.").defaultValue(false));

    // ─── Constructor ─────────────────────────────────────────────

    public InventoryTweaks() {
        super("InventoryTweaks", "Various inventory-related utilities.", Category.UTILITY);
    }

    // ─── Quick Container Logic ───────────────────────────────────

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (!quickContainer.get()) return;
        if (!(mc.screen instanceof AbstractContainerScreen<?>)) return;

        AbstractContainerMenu menu = mc.player.containerMenu;
        int outputSlot = getOutputSlot(menu);
        if (outputSlot < 0 || outputSlot >= menu.slots.size()) return;

        Slot slot = menu.getSlot(outputSlot);
        if (slot.hasItem()) {
            mc.gameMode.handleInventoryMouseClick(
                menu.containerId, outputSlot, 0, ClickType.QUICK_MOVE, mc.player);
        }
    }

    /**
     * Returns the output slot index for the current container if its type is enabled,
     * or {@code -1} if it should not be quick-moved.
     */
    private int getOutputSlot(AbstractContainerMenu menu) {
        MenuType<?> type;
        try {
            type = menu.getType();
        } catch (UnsupportedOperationException e) {
            return -1;
        }

        if (type == MenuType.FURNACE && furnace.get()) return 2;
        if (type == MenuType.BLAST_FURNACE && blastFurnace.get()) return 2;
        if (type == MenuType.SMOKER && smoker.get()) return 2;
        if (type == MenuType.CRAFTING && craftingTable.get()) return 0;
        if (type == MenuType.ANVIL && anvil.get() && !isModuleEnabled(AutoRename.class)) return 2;
        if (type == MenuType.GRINDSTONE && grindstone.get()) return 2;
        if (type == MenuType.STONECUTTER && stonecutter.get()) return 1;
        if (type == MenuType.SMITHING && smithingTable.get() && !isModuleEnabled(AutoTrim.class)) return 3;
        if (type == MenuType.LOOM && loom.get()) return 3;
        if (type == MenuType.CARTOGRAPHY_TABLE && cartographyTable.get()) return 2;
        return -1;
    }

    private boolean isModuleEnabled(Class<? extends Module> clazz) {
        return ModuleManager.get().getModules().stream()
            .filter(clazz::isInstance)
            .findFirst()
            .map(Module::isEnabled)
            .orElse(false);
    }
}
