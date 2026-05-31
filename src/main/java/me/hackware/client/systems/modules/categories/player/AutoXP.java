package me.hackware.client.systems.modules.categories.player;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.EnchantUtil;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.RotationUtils;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.client.Rotations;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;

public class AutoXP extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final String ROTATION_ID = "auto-xp";

    /** Bottles thrown per batch (every interval). */
    private static final int THROWS_PER_BATCH = 9;
    /** Milliseconds between each batch of throws. */
    private static final long THROW_INTERVAL_MS = 300;

    private static final EquipmentSlot[] ARMOR_SLOTS = {
        EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    // ─── Settings ────────────────────────────────────────────────

    private final KeybindSetting throwBind = addSettings(
        new KeybindSetting("Throw", "Toggle to throw experience bottles until fully mended."));

    private final EnumSetting<Mode> mode = addSettings(
        new EnumSetting<>("Mode", "How experience bottles are thrown.", Mode.STREAM));

    private final NumberSetting<Integer> preferredSlot = addSettings(
        new NumberSetting<>("PreferredSlot", "Hotbar slot to use when moving XP bottles.", 7)
            .min(1).max(9).step(1));

    private final SettingGroup autoRepairGroup = addSettings(
        new SettingGroup("AutoRepair", "Repairs armor and hand items using experience bottles.")
            .toggleable().defaultValue(true));

    private final NumberSetting<Integer> minThreshold = autoRepairGroup.addSettings(
        new NumberSetting<>("MinThreshold", "Begin repairing when durability falls below this %.", 30)
            .min(1).max(100).step(1));

    private final NumberSetting<Integer> maxThreshold = autoRepairGroup.addSettings(
        new NumberSetting<>("MaxThreshold", "Stop repairing when durability exceeds this %.", 80)
            .min(1).max(100).step(1));

    // ─── State ───────────────────────────────────────────────────

    private int repairingSlot;
    private boolean throwToggled = false;
    private boolean throwKeyWasPressed = false;
    private long lastThrowMs = 0;
    private int relocatedDisplacedSlot = -1;
    private int relocatedSourceSlot = -1;
    private int relocatedToHotbar = -1;

    public AutoXP() {
        super("AutoXP", "Automatically repairs your armor and tools in pvp.", Category.PLAYER);
    }

    @Override
    protected void onEnable() {
        repairingSlot = -1;
        throwToggled = false;
        throwKeyWasPressed = false;
        lastThrowMs = 0;
        relocatedDisplacedSlot = -1;
        relocatedSourceSlot = -1;
        relocatedToHotbar = -1;
    }

    @Override
    protected void onDisable() {
        if (throwToggled) {
            throwToggled = false;
        }
        restoreRelocatedStack();
    }

    @Override
    public String getInfoString() {
        if (!throwToggled) return null;
        return calculateTotalXpNeeded() + " XP";
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null) return;

        handleThrowToggleBind();

        // Manual throw toggle takes priority
        if (throwToggled) {
            tickThrowToggle();
            return;
        }

        // Auto-repair
        if (!autoRepairGroup.get()) {
            repairingSlot = -1;
            return;
        }

        if (repairingSlot == -1) findRepairTarget();
        if (repairingSlot == -1) return;

        ItemStack repairing = getStackByRepairSlot(repairingSlot);
        if (!needsRepair(repairing, maxThreshold.get())) {
            repairingSlot = -1;
            return;
        }

        if (!shouldThrowNow()) return;
        throwXpBottles(getThrowAmount(), false);
    }

    // ─── Toggle throw ────────────────────────────────────────

    private void handleThrowToggleBind() {
        if (mc.screen != null) {
            throwKeyWasPressed = false;
            return;
        }

        boolean pressed = throwBind.isBound() && throwBind.isDown(mc.getWindow().handle());

        // Edge detect: fire on press, not release
        if (pressed && !throwKeyWasPressed) {
            throwToggled = !throwToggled;

            if (throwToggled) {
                lastThrowMs = 0; // throw immediately on first batch
                int xpNeeded = calculateTotalXpNeeded();
                info("autoxp", "Mending... &7(&a" + xpNeeded + " XP&7 required)");
            } else {
                restoreRelocatedStack();
                info("autoxp", "Throw disabled&7.");
            }
        }

        throwKeyWasPressed = pressed;
    }

    private void tickThrowToggle() {
        // Auto-stop: all mending items fully repaired
        int xpNeeded = calculateTotalXpNeeded();
        if (xpNeeded <= 0) {
            throwToggled = false;
            restoreRelocatedStack();
            info("autoxp", "&aMending complete&7.");
            return;
        }

        // Auto-stop: no bottles left
        FindItemResult bottles = InventoryUtil.find(Items.EXPERIENCE_BOTTLE);
        if (!bottles.found()) {
            throwToggled = false;
            restoreRelocatedStack();
            info("autoxp", "&cNo XP bottles remaining&7.");
            return;
        }

        if (!shouldThrowNow()) return;
        throwXpBottles(getThrowAmount(), true);
    }

    // ─── XP calculation ──────────────────────────────────────────

    /**
     * Calculates total XP points needed to fully mend all equipped mending items.
     * Mending converts 1 XP → 2 durability, so XP needed = ceil(damage / 2).
     */
    private int calculateTotalXpNeeded() {
        if (mc.player == null) return 0;
        int total = 0;

        for (EquipmentSlot slot : ARMOR_SLOTS) {
            total += xpForItem(mc.player.getItemBySlot(slot));
        }
        total += xpForItem(mc.player.getMainHandItem());
        total += xpForItem(mc.player.getOffhandItem());

        return total;
    }

    private int xpForItem(ItemStack stack) {
        if (stack.isEmpty() || !stack.isDamageableItem()) return 0;
        if (!EnchantUtil.has(stack, Enchantments.MENDING)) return 0;
        int damage = stack.getDamageValue();
        if (damage <= 0) return 0;
        return (int) Math.ceil(damage / 2.0);
    }

    // ─── Repair detection ────────────────────────────────────────

    private boolean needsRepair(ItemStack itemStack, double threshold) {
        if (itemStack.isEmpty() || !EnchantUtil.has(itemStack, Enchantments.MENDING)) return false;
        double durabilityPct = (itemStack.getMaxDamage() - itemStack.getDamageValue())
            / (double) itemStack.getMaxDamage() * 100;
        return durabilityPct <= threshold;
    }

    /**
     * Scans armor slots, main hand, then offhand for a mending item below minThreshold.
     * Sets repairingSlot to:
     *   0-3 → armor index (HEAD, CHEST, LEGS, FEET)
     *   100 → main hand
     *   101 → offhand
     */
    private void findRepairTarget() {
        for (int i = 0; i < ARMOR_SLOTS.length; i++) {
            if (needsRepair(mc.player.getItemBySlot(ARMOR_SLOTS[i]), minThreshold.get())) {
                repairingSlot = i;
                return;
            }
        }

        if (needsRepair(mc.player.getMainHandItem(), minThreshold.get())) {
            repairingSlot = 100;
            return;
        }

        if (needsRepair(mc.player.getOffhandItem(), minThreshold.get())) {
            repairingSlot = 101;
            return;
        }
    }

    private ItemStack getStackByRepairSlot(int slot) {
        if (mc.player == null) return ItemStack.EMPTY;
        if (slot >= 0 && slot < ARMOR_SLOTS.length) return mc.player.getItemBySlot(ARMOR_SLOTS[slot]);
        if (slot == 100) return mc.player.getMainHandItem();
        if (slot == 101) return mc.player.getOffhandItem();
        return ItemStack.EMPTY;
    }

    // ─── Throwing ────────────────────────────────────────────────

    private boolean shouldThrowNow() {
        if (mode.get() == Mode.STREAM) {
            return true;
        }

        long now = System.currentTimeMillis();
        if (now - lastThrowMs < THROW_INTERVAL_MS) {
            return false;
        }

        lastThrowMs = now;
        return true;
    }

    private int getThrowAmount() {
        return mode.get() == Mode.STREAM ? 1 : THROWS_PER_BATCH;
    }

    private boolean throwXpBottles(int amount, boolean keepRelocated) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return false;
        if (mc.player.isUsingItem()) return false;

        FindItemResult bottles = InventoryUtil.find(Items.EXPERIENCE_BOTTLE);
        if (!bottles.found()) return false;

        // Offhand path — just throw directly
        if (bottles.isOffhand()) {
            float yaw = mc.player.getYRot();
            float pitch = getFeetPitch();
            RotationManager.get().requestSilentRotation(ROTATION_ID, 100, yaw, pitch);
            for (int i = 0; i < amount; i++) {
                mc.gameMode.startPrediction(mc.level, id ->
                    new ServerboundUseItemPacket(InteractionHand.OFF_HAND, id, yaw, pitch));
            }
            return true;
        }

        int tempFrom = -1;
        int tempHotbar = -1;

        // Move bottles to hotbar if needed
        if (!bottles.isHotbar()) {
            int hotbarSlot = keepRelocated && relocatedToHotbar != -1
                ? relocatedToHotbar : pickHotbarSlot();
            if (hotbarSlot == -1) return false;

            if (keepRelocated) {
                if (relocatedDisplacedSlot == -1) relocatedDisplacedSlot = bottles.slot();
                relocatedSourceSlot = bottles.slot();
                relocatedToHotbar = hotbarSlot;
            } else {
                tempFrom = bottles.slot();
                tempHotbar = hotbarSlot;
            }

            InventoryUtil.moveToHotbar(bottles.slot(), hotbarSlot);
            ItemStack stack = mc.player.getInventory().getItem(hotbarSlot);
            bottles = new FindItemResult(hotbarSlot, stack.getCount());
        }

        // Swap + throw
        if (!SwapManager.get().beginSwap(bottles, true)) {
            if (tempFrom != -1) InventoryUtil.moveBackFromHotbar(tempFrom, tempHotbar);
            return false;
        }

        float yaw = mc.player.getYRot();
        float pitch = getFeetPitch();
        try {
            RotationManager.get().requestSilentRotation(ROTATION_ID, 100, yaw, pitch);
            for (int i = 0; i < amount; i++) {
                mc.gameMode.startPrediction(mc.level, id ->
                    new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, id, yaw, pitch));
            }
        } finally {
            SwapManager.get().endSwap(true);
        }

        if (tempFrom != -1) InventoryUtil.moveBackFromHotbar(tempFrom, tempHotbar);
        return true;
    }

    // ─── Hotbar helpers ──────────────────────────────────────────

    private int pickHotbarSlot() {
        if (mc.player == null) return -1;

        int empty = findEmptyHotbarSlot();
        if (empty != -1) return empty;

        int preferredIndex = preferredSlot.get() - 1;
        if (isHotbarSlotUsable(preferredIndex)) return preferredIndex;

        for (int i = 0; i < 9; i++) {
            if (isHotbarSlotUsable(i)) return i;
        }

        return -1;
    }

    private int findEmptyHotbarSlot() {
        int selected = mc.player.getInventory().getSelectedSlot();
        for (int i = 0; i < 9; i++) {
            if (i == selected) continue;
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.is(Items.TOTEM_OF_UNDYING)) continue;
            if (stack.isEmpty()) return i;
        }
        return -1;
    }

    private boolean isHotbarSlotUsable(int slot) {
        if (slot < 0 || slot > 8) return false;
        if (slot == mc.player.getInventory().getSelectedSlot()) return false;
        ItemStack stack = mc.player.getInventory().getItem(slot);
        return !stack.is(Items.TOTEM_OF_UNDYING);
    }

    private void restoreRelocatedStack() {
        if (mc.player == null) return;
        if (relocatedDisplacedSlot == -1 || relocatedToHotbar == -1) return;
        InventoryUtil.moveBackFromHotbar(relocatedDisplacedSlot, relocatedToHotbar);
        if (relocatedSourceSlot != -1 && relocatedSourceSlot != relocatedDisplacedSlot) {
            InventoryUtil.moveBackFromHotbar(relocatedDisplacedSlot, relocatedSourceSlot);
        }
        relocatedDisplacedSlot = -1;
        relocatedSourceSlot = -1;
        relocatedToHotbar = -1;
    }

    private float getFeetPitch() {
        if (mc.player == null) return 90.0f;
        Vec3 eye = mc.player.getEyePosition();
        Vec3 feet = mc.player.position();
        return RotationUtils.getXRotToVec(eye, feet);
    }

    public static AutoXP get() {
        return ModuleManager.get().getModule("AutoXP").map(m -> (AutoXP) m).orElse(null);
    }

    public enum Mode {
        GROUP,
        STREAM
    }
}
