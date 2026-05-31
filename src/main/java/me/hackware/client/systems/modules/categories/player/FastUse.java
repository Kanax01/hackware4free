package me.hackware.client.systems.modules.categories.player;

import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Set;

/**
 * Reduces the right-click cooldown so items (or blocks) can be used at very
 * high speeds. Ported from the Meteor master branch and adapted to the
 * Hackware settings API.
 */
public class FastUse extends Module {

    public enum Mode {
        All,
        Some
    }

    private static FastUse INSTANCE;

    public static FastUse get() { return INSTANCE; }

    // ─── Settings ──────────────────────────────────────────────

    private final EnumSetting<Mode> mode = addSettings(
        new EnumSetting<>("Mode", Mode.All)
            .description("Which items to fast-use."));

    private final ListSetting<Item> items = addSettings(
        new ListSetting<Item>("Items", "Which items should fast-use work on in \"Some\" mode.")
            .options(new ArrayList<>(BuiltInRegistries.ITEM.stream().toList()))
            .nameMapper(item -> item.getName().getString())
            .idMapper(item -> BuiltInRegistries.ITEM.getKey(item).toString())
            .visible(() -> mode.get() == Mode.Some));

    private final BooleanSetting blocks = addSettings(
        new BooleanSetting("Blocks", "Fast-places blocks when mode is \"Some\".", false)
            .visible(() -> mode.get() == Mode.Some));

    private final NumberSetting<Integer> cooldown = addSettings(
        new NumberSetting<>("Cooldown", "Fast-use cooldown in ticks.", 0)
            .min(0).max(4));

    // ─── Constructor ───────────────────────────────────────────

    public FastUse() {
        super("FastUse", "Allows you to use items at very high speeds.", Category.PLAYER);
        INSTANCE = this;
    }

    // ─── Public API (called from mixin) ────────────────────────

    /**
     * Returns the desired right-click delay for the held item stack.
     * The vanilla default is 4 ticks.
     */
    public int getItemUseCooldown(ItemStack itemStack) {
        if (mode.get() == Mode.All || shouldWorkSome(itemStack)) {
            return cooldown.get();
        }
        return 4; // vanilla default
    }

    private boolean shouldWorkSome(ItemStack itemStack) {
        Set<Item> selected = items.get();
        return (blocks.get() && itemStack.getItem() instanceof BlockItem)
            || (selected != null && selected.contains(itemStack.getItem()));
    }
}
