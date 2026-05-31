package me.hackware.client.systems.modules.categories.player;

import me.hackware.api.event.EventPriority;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.player.StartBreakingBlockEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.EnchantUtil;
import me.hackware.api.util.InventoryUtil;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.component.Tool;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;
import java.util.function.Predicate;

/**
 * Automatically switches to the most effective tool when breaking a block.
 */
public class AutoTool extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // Blocks that benefit from Fortune (ores + crops).
    // This replaces Meteor's Xray.ORES — we maintain our own list.
    private static final Set<Block> FORTUNE_ORES = Set.of(
        Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE,
        Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE,
        Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE,
        Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE,
        Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE,
        Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE,
        Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE,
        Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE,
        Blocks.NETHER_GOLD_ORE, Blocks.NETHER_QUARTZ_ORE
    );

    // ─── Settings ────────────────────────────────────────────────
    private final EnumSetting<EnchantPreference> prefer = addSettings(new EnumSetting<>("Prefer", "Prefer Silk Touch, Fortune, or neither.", EnchantPreference.Fortune));
    private final BooleanSetting silkTouchForEnderChest = addSettings(new BooleanSetting("Silk Touch Ender Chest", "Only mine ender chests with Silk Touch.", true));
    private final BooleanSetting fortuneForOresCrops = addSettings(new BooleanSetting("Fortune Ores & Crops", "Only mine ores and crops with Fortune.", false));
    private final BooleanSetting antiBreak = addSettings(new BooleanSetting("Anti Break", "Stops you from breaking your tool.", false));
    private final NumberSetting<Integer> breakDurability = addSettings(new NumberSetting<>("Anti Break %", "Durability percentage to stop using a tool.", 10).min(1).max(100).step(1).visible(antiBreak::get));
    private final BooleanSetting switchBack = addSettings(new BooleanSetting("Switch Back", "Switches back to your previous slot when you release attack.", false));
    private final NumberSetting<Integer> switchDelay = addSettings(new NumberSetting<>("Switch Delay", "Delay in ticks before switching tools.", 0).min(0).max(20).step(1));

    // ─── State ───────────────────────────────────────────────────

    private boolean wasPressed;
    private boolean shouldSwitch;
    private int ticks;
    private int bestSlot;
    private boolean swapActive;

    // ─── Constructor ─────────────────────────────────────────────

    public AutoTool() {
        super("AutoTool", "Automatically switches to the most effective tool when performing an action.", Category.PLAYER);
    }

    // ─── Lifecycle ───────────────────────────────────────────────

    @Override
    protected void onDisable() {
        wasPressed = false;
        shouldSwitch = false;
        ticks = 0;
        bestSlot = -1;
        if (swapActive) {
            SwapManager.get().endSwap(false);
            swapActive = false;
        }
    }

    // ─── Tick handler ────────────────────────────────────────────

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null) return;

        // Switch back when attack key is released
        if (switchBack.get() && !mc.options.keyAttack.isDown() && wasPressed && swapActive) {
            SwapManager.get().endSwap(false);
            swapActive = false;
            wasPressed = false;
            return;
        }

        // Delayed switch
        if (ticks <= 0 && shouldSwitch && bestSlot != -1) {
            if (swapActive) {
                SwapManager.get().endSwap(false);
                swapActive = false;
            }
            if (SwapManager.get().beginSwapSlot(bestSlot, false)) {
                swapActive = true;
            }
            shouldSwitch = false;
        } else {
            ticks--;
        }

        wasPressed = mc.options.keyAttack.isDown();
    }

    // ─── Block break handler ─────────────────────────────────────

    @SubscribeEvent(priority = EventPriority.HIGH)
    private void onStartBreakingBlock(StartBreakingBlockEvent event) {
        if (mc.player == null || mc.level == null) return;

        BlockState blockState = mc.level.getBlockState(event.getBlockPos());

        // Check if we should switch to a better tool
        ItemStack currentStack = mc.player.getMainHandItem();

        double bestScore = -1;
        bestSlot = -1;

        for (int i = 0; i < 9; i++) {
            ItemStack itemStack = mc.player.getInventory().getItem(i);

            double score = getScore(itemStack, blockState, silkTouchForEnderChest.get(),
                fortuneForOresCrops.get(), prefer.get(), stack -> !shouldStopUsing(stack));
            if (score < 0) continue;

            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }

        double currentScore = getScore(currentStack, blockState, silkTouchForEnderChest.get(),
            fortuneForOresCrops.get(), prefer.get(), stack -> !shouldStopUsing(stack));

        if (bestSlot != -1 && (bestScore > currentScore || shouldStopUsing(currentStack) || !isTool(currentStack))) {
            ticks = switchDelay.get();

            if (ticks == 0) {
                if (swapActive) {
                    SwapManager.get().endSwap(false);
                    swapActive = false;
                }
                if (SwapManager.get().beginSwapSlot(bestSlot, false)) {
                    swapActive = true;
                }
            } else {
                shouldSwitch = true;
            }
        }

        // Anti break — stop mining with a nearly-broken tool
        currentStack = mc.player.getMainHandItem();
        if (shouldStopUsing(currentStack) && isTool(currentStack)) {
            mc.options.keyAttack.setDown(false);
            event.cancel();
        }
    }

    // ─── Scoring ─────────────────────────────────────────────────

    private boolean shouldStopUsing(ItemStack itemStack) {
        if (!antiBreak.get()) return false;
        int maxDamage = itemStack.getMaxDamage();
        if (maxDamage == 0) return false;
        return (maxDamage - itemStack.getDamageValue()) < (maxDamage * breakDurability.get() / 100);
    }

    /**
     * Scores a tool for breaking a given block state.
     * Higher score = better tool. Returns -1 if the tool is unsuitable.
     */
    public static double getScore(ItemStack itemStack, BlockState state, boolean silkTouchEnderChest,
                                  boolean fortuneOre, EnchantPreference enchantPreference,
                                  Predicate<ItemStack> good) {
        if (!good.test(itemStack) || !isTool(itemStack)) return -1;

        Block block = state.getBlock();

        // Check if this tool is effective against the block
        boolean effective = itemStack.isCorrectToolForDrops(state);

        // Special cases: shears on leaves/wool, swords on bamboo
        if (!effective) {
            if (itemStack.getItem() instanceof ShearsItem
                && (block instanceof LeavesBlock || state.is(BlockTags.WOOL))) {
                effective = true;
            } else if (hasWeaponComponent(itemStack)
                && (block instanceof BambooStalkBlock || block instanceof BambooSaplingBlock)) {
                effective = true;
            }
        }

        if (!effective) return -1;

        // Silk Touch requirement for ender chests
        if (silkTouchEnderChest && block == Blocks.ENDER_CHEST
            && !EnchantUtil.has(itemStack, Enchantments.SILK_TOUCH)) {
            return -1;
        }

        // Fortune requirement for ores/crops
        if (fortuneOre && isFortunable(block)
            && !EnchantUtil.has(itemStack, Enchantments.FORTUNE)) {
            return -1;
        }

        double score = 0;

        // Mining speed is the primary factor
        score += itemStack.getDestroySpeed(state) * 1000;

        // Enchantment bonuses
        score += EnchantUtil.getLevel(itemStack, Enchantments.UNBREAKING);
        score += EnchantUtil.getLevel(itemStack, Enchantments.EFFICIENCY);
        score += EnchantUtil.getLevel(itemStack, Enchantments.MENDING);

        if (enchantPreference == EnchantPreference.Fortune) {
            score += EnchantUtil.getLevel(itemStack, Enchantments.FORTUNE);
        }
        if (enchantPreference == EnchantPreference.SilkTouch) {
            score += EnchantUtil.getLevel(itemStack, Enchantments.SILK_TOUCH);
        }

        // Bamboo bonus for weapons (swords instant-mine bamboo)
        if (hasWeaponComponent(itemStack)
            && (block instanceof BambooStalkBlock || block instanceof BambooSaplingBlock)) {
            Tool tool = itemStack.get(DataComponents.TOOL);
            float toolSpeed = tool != null ? tool.getMiningSpeed(state) : 1.0f;
            score += 9000 + (toolSpeed * 1000);
        }

        return score;
    }

    /**
     * Whether the item is a tool (has the TOOL data component).
     */
    public static boolean isTool(ItemStack itemStack) {
        if (itemStack.isEmpty()) return false;
        return itemStack.has(DataComponents.TOOL);
    }

    /**
     * Whether the item has a weapon component (swords, axes, maces etc.).
     */
    private static boolean hasWeaponComponent(ItemStack itemStack) {
        return itemStack.has(DataComponents.WEAPON);
    }

    /**
     * Whether this block benefits from Fortune (ores and crops).
     * Ancient Debris is excluded (drops itself, Fortune doesn't help).
     */
    private static boolean isFortunable(Block block) {
        if (block == Blocks.ANCIENT_DEBRIS) return false;
        return FORTUNE_ORES.contains(block) || block instanceof CropBlock;
    }

    // ─── Enums ───────────────────────────────────────────────────

    public enum EnchantPreference {
        None,
        Fortune,
        SilkTouch
    }
}
