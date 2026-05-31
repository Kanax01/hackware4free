package me.hackware.client.systems.modules.categories.combat;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

/**
 * KeyPotion — throws a splash/lingering potion straight down on a keybind.
 * <p>
 * Two modes:
 * <ul>
 *   <li><b>Cycle</b> — one bind cycles through every splash-potion type held in
 *       inventory; another bind throws the currently selected potion. The
 *       selected potion name is exposed via {@link #getInfoString()} so the
 *       ArrayList HUD shows it as a suffix (no on-screen chat/action-bar spam).</li>
 *   <li><b>Bind</b> — dedicated binds for Strength and Turtle Master potions.</li>
 * </ul>
 */
public class KeyPotion extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final String ROTATION_ID = "key-potion";

    // ─── Settings ────────────────────────────────────────────────

    private final EnumSetting<Mode> mode = addSettings(new EnumSetting<>(
            "Mode", "How KeyPotion selects what to throw.", Mode.Cycle));

    private final KeybindSetting cycleBind = addSettings(
            new KeybindSetting("Cycle Bind", "Cycle to the next potion type in inventory.")
                    .visible(() -> mode.get() == Mode.Cycle));

    private final KeybindSetting throwSelectedBind = addSettings(
            new KeybindSetting("Throw Bind", "Throw the currently selected potion in cycle mode.")
                    .visible(() -> mode.get() == Mode.Cycle));

    private final KeybindSetting strengthBind = addSettings(
            new KeybindSetting("Strength Bind", "Throw a Strength potion.")
                    .visible(() -> mode.get() == Mode.Bind));

    private final KeybindSetting turtleMasterBind = addSettings(
            new KeybindSetting("Turtle Master Bind", "Throw a Turtle Master potion.")
                    .visible(() -> mode.get() == Mode.Bind));

    // ─── State ───────────────────────────────────────────────────

    private boolean cycleKeyReleased = true;
    private boolean throwSelectedKeyReleased = true;
    private boolean strengthKeyReleased = true;
    private boolean turtleMasterKeyReleased = true;

    /** Stable identifier for the currently selected potion type in Cycle mode. */
    private String selectedPotionKey;
    /** Cached display name for the selected potion (so {@link #getInfoString} is cheap). */
    private String selectedPotionName;
    private int selectedPotionIndex;
    private int lastPotionItemCount = -1;

    // ─── Constructor ─────────────────────────────────────────────

    public KeyPotion() {
        super("KeyPotion", "Throws a splash potion straight down on a keybind.", Category.COMBAT);
    }

    @Override
    protected void onDisable() {
        cycleKeyReleased = throwSelectedKeyReleased = strengthKeyReleased = turtleMasterKeyReleased = true;
        RotationManager.get().release(ROTATION_ID);
    }

    @Override
    public String getInfoString() {
        if (mode.get() != Mode.Cycle) return null;
        return selectedPotionName;
    }

    // ─── Event handler ───────────────────────────────────────────

    @SubscribeEvent
    private void onRender(Render3DEvent event) {
        if (mc.screen != null || mc.player == null) return;

        if (mode.get() == Mode.Cycle) {
            handleCycleMode();
        } else {
            handleBindMode();
        }
    }

    // ─── Cycle mode ──────────────────────────────────────────────

    private void handleCycleMode() {
        List<PotionTypeEntry> types = getPotionTypesInInventory();
        syncSelectionFromInventory(types);

        long window = mc.getWindow().handle();

        boolean cyclePressed = cycleBind.isBound() && cycleBind.isDown(window);
        if (!cyclePressed) {
            cycleKeyReleased = true;
        } else if (cycleKeyReleased) {
            cycleKeyReleased = false;
            if (!types.isEmpty()) {
                selectedPotionIndex = (selectedPotionIndex + 1) % types.size();
                PotionTypeEntry selected = types.get(selectedPotionIndex);
                selectedPotionKey = selected.key;
                selectedPotionName = selected.name;
            }
        }

        boolean throwPressed = throwSelectedBind.isBound() && throwSelectedBind.isDown(window);
        if (!throwPressed) {
            throwSelectedKeyReleased = true;
            return;
        }
        if (!throwSelectedKeyReleased) return;
        throwSelectedKeyReleased = false;

        FindItemResult result = findSelectedPotion(types);
        if (result != null && result.found()) throwPotion(result);
    }

    private void syncSelectionFromInventory(List<PotionTypeEntry> types) {
        int currentPotionCount = getThrowablePotionItemCount();
        boolean inventoryIncreased = lastPotionItemCount != -1 && currentPotionCount > lastPotionItemCount;
        lastPotionItemCount = currentPotionCount;

        if (types.isEmpty()) {
            selectedPotionKey = null;
            selectedPotionName = null;
            selectedPotionIndex = 0;
            return;
        }

        int index = findIndexByKey(types, selectedPotionKey);
        if (inventoryIncreased || index == -1) {
            selectedPotionIndex = 0;
            PotionTypeEntry first = types.get(0);
            selectedPotionKey = first.key;
            selectedPotionName = first.name;
            return;
        }

        selectedPotionIndex = index;
        PotionTypeEntry current = types.get(index);
        selectedPotionKey = current.key;
        selectedPotionName = current.name;
    }

    private FindItemResult findSelectedPotion(List<PotionTypeEntry> types) {
        if (types.isEmpty()) return null;

        if (selectedPotionKey == null) {
            selectedPotionIndex = 0;
            PotionTypeEntry first = types.get(0);
            selectedPotionKey = first.key;
            selectedPotionName = first.name;
        }

        final String key = selectedPotionKey;
        FindItemResult selected = InventoryUtil.find(stack ->
                isThrowablePotion(stack) && Objects.equals(getPotionTypeKey(stack), key));
        if (selected.found()) return selected;

        PotionTypeEntry fallback = types.get(0);
        selectedPotionKey = fallback.key;
        selectedPotionName = fallback.name;
        selectedPotionIndex = 0;
        final String fallbackKey = fallback.key;
        return InventoryUtil.find(stack ->
                isThrowablePotion(stack) && Objects.equals(getPotionTypeKey(stack), fallbackKey));
    }

    // ─── Bind mode ───────────────────────────────────────────────

    private void handleBindMode() {
        long window = mc.getWindow().handle();

        boolean strengthPressed = strengthBind.isBound() && strengthBind.isDown(window);
        if (!strengthPressed) {
            strengthKeyReleased = true;
        } else if (strengthKeyReleased) {
            strengthKeyReleased = false;
            FindItemResult result = InventoryUtil.find(KeyPotion::isStrengthPotion);
            if (result.found()) throwPotion(result);
        }

        boolean turtlePressed = turtleMasterBind.isBound() && turtleMasterBind.isDown(window);
        if (!turtlePressed) {
            turtleMasterKeyReleased = true;
        } else if (turtleMasterKeyReleased) {
            turtleMasterKeyReleased = false;
            FindItemResult result = InventoryUtil.find(KeyPotion::isTurtleMasterPotion);
            if (result.found()) throwPotion(result);
        }
    }

    // ─── Throw logic ─────────────────────────────────────────────

    private void throwPotion(FindItemResult result) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (SwapManager.get().isSlotLocked(result.slot())) return;

        // Aim straight down to drop the potion at the player's feet.
        float yaw = mc.player.getYRot();
        float pitch = 90.0f;
        RotationManager.get().requestSilentRotation(ROTATION_ID, 100, yaw, pitch);

        if (result.isOffhand()) {
            sendUseItem(InteractionHand.OFF_HAND, yaw, pitch);
            return;
        }

        if (result.isMainHand()) {
            sendUseItem(InteractionHand.MAIN_HAND, yaw, pitch);
            return;
        }

        // Hotbar (non-main) or inventory — silent offhand swap, throw, swap back.
        int containerSlot = InventoryUtil.toContainerSlot(result.slot());
        int syncId = mc.player.inventoryMenu.containerId;
        mc.gameMode.handleInventoryMouseClick(syncId, containerSlot, 40, ClickType.SWAP, mc.player);
        sendUseItem(InteractionHand.OFF_HAND, yaw, pitch);
        mc.gameMode.handleInventoryMouseClick(syncId, containerSlot, 40, ClickType.SWAP, mc.player);
    }

    private void sendUseItem(InteractionHand hand, float yaw, float pitch) {
        mc.gameMode.startPrediction(mc.level, id ->
                new ServerboundUseItemPacket(hand, id, yaw, pitch));
    }

    // ─── Inventory scan ──────────────────────────────────────────

    private List<PotionTypeEntry> getPotionTypesInInventory() {
        List<PotionTypeEntry> types = new ArrayList<>();
        if (mc.player == null) return types;

        int size = mc.player.getInventory().getContainerSize();
        for (int i = 0; i < size; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (!isThrowablePotion(stack)) continue;

            PotionTypeEntry entry = makePotionTypeEntry(stack);
            if (entry == null) continue;

            boolean exists = false;
            for (PotionTypeEntry existing : types) {
                if (existing.key.equals(entry.key)) { exists = true; break; }
            }
            if (!exists) types.add(entry);
        }

        return types;
    }

    private static PotionTypeEntry makePotionTypeEntry(ItemStack stack) {
        String key = getPotionTypeKey(stack);
        if (key == null) return null;
        String name = stack.getHoverName().getString();
        return new PotionTypeEntry(key, name);
    }

    private static int findIndexByKey(List<PotionTypeEntry> types, String key) {
        if (key == null) return -1;
        for (int i = 0; i < types.size(); i++) {
            if (types.get(i).key.equals(key)) return i;
        }
        return -1;
    }

    private int getThrowablePotionItemCount() {
        if (mc.player == null) return 0;
        int total = 0;
        int size = mc.player.getInventory().getContainerSize();
        for (int i = 0; i < size; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (isThrowablePotion(stack)) total += stack.getCount();
        }
        return total;
    }

    // ─── Potion predicates ───────────────────────────────────────

    private static boolean isStrengthPotion(ItemStack stack) {
        if (!isThrowablePotion(stack)) return false;
        PotionContents pc = stack.get(DataComponents.POTION_CONTENTS);
        if (pc == null) return false;
        return pc.is(Potions.STRENGTH) || pc.is(Potions.LONG_STRENGTH) || pc.is(Potions.STRONG_STRENGTH);
    }

    private static boolean isTurtleMasterPotion(ItemStack stack) {
        if (!isThrowablePotion(stack)) return false;
        PotionContents pc = stack.get(DataComponents.POTION_CONTENTS);
        if (pc == null) return false;
        return pc.is(Potions.TURTLE_MASTER)
                || pc.is(Potions.LONG_TURTLE_MASTER)
                || pc.is(Potions.STRONG_TURTLE_MASTER);
    }

    private static boolean isThrowablePotion(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return stack.is(Items.SPLASH_POTION) || stack.is(Items.LINGERING_POTION);
    }

    /**
     * Stable identifier for a potion's "type", combining the registered Potion
     * holder (Strength, Long Strength, etc) with the item kind (splash vs lingering)
     * so identical potions of different throw types are bucketed separately.
     */
    private static String getPotionTypeKey(ItemStack stack) {
        PotionContents pc = stack.get(DataComponents.POTION_CONTENTS);
        if (pc == null) return null;

        String itemKind = stack.is(Items.LINGERING_POTION) ? "lingering" : "splash";

        Optional<Holder<Potion>> potion = pc.potion();
        if (potion.isPresent()) {
            Holder<Potion> holder = potion.get();
            String id = holder.unwrapKey()
                    .<String>map(k -> k.identifier().toString())
                    .orElseGet(() -> holder.value().toString());
            return itemKind + ":" + id;
        }

        // Fallback: custom-effect potion — key on the stack's display name so
        // visually distinct potions still bucket separately.
        return itemKind + ":custom:" + stack.getHoverName().getString();
    }

    // ─── Inner types ─────────────────────────────────────────────

    private enum Mode { Cycle, Bind }

    private record PotionTypeEntry(String key, String name) {}
}
