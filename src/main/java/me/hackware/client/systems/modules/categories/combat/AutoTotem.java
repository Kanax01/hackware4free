package me.hackware.client.systems.modules.categories.combat;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import me.hackware.api.event.EventPriority;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.DamageUtil;
import me.hackware.api.util.EnchantUtil;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.HashedStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.HoneycombItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ShovelItem;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractChestBlock;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.BlastFurnaceBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DropperBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.FurnaceBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.SmithingTableBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.TrappedChestBlock;
import net.minecraft.world.level.block.WeatheringCopper;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

public class AutoTotem extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // ─── Constants ───────────────────────────────────────────────

    private static final int HOTBAR_SIZE = 9;
    private static final int INV_SIZE = 36;
    private static final int OFFHAND_SLOT = 40;
    private static final int OFFHAND_CONTAINER = 45;
    private static final int OFFHAND_SWAP_BUTTON = 40;

    // Mirrors vanilla axe/shovel interaction targets so tool mode doesn't fight player inputs.
    private static final Set<Block> AXE_STRIPPABLE_BLOCKS = Set.of(
        Blocks.OAK_WOOD,
        Blocks.OAK_LOG,
        Blocks.DARK_OAK_WOOD,
        Blocks.DARK_OAK_LOG,
        Blocks.ACACIA_WOOD,
        Blocks.ACACIA_LOG,
        Blocks.CHERRY_WOOD,
        Blocks.CHERRY_LOG,
        Blocks.BIRCH_WOOD,
        Blocks.BIRCH_LOG,
        Blocks.JUNGLE_WOOD,
        Blocks.JUNGLE_LOG,
        Blocks.SPRUCE_WOOD,
        Blocks.SPRUCE_LOG,
        Blocks.WARPED_STEM,
        Blocks.WARPED_HYPHAE,
        Blocks.CRIMSON_STEM,
        Blocks.CRIMSON_HYPHAE,
        Blocks.MANGROVE_WOOD,
        Blocks.MANGROVE_LOG,
        Blocks.BAMBOO_BLOCK
    );

    private static final Set<Block> SHOVEL_PATH_BLOCKS = Set.of(
        Blocks.GRASS_BLOCK,
        Blocks.DIRT,
        Blocks.PODZOL,
        Blocks.COARSE_DIRT,
        Blocks.MYCELIUM,
        Blocks.ROOTED_DIRT
    );

    private static final Set<Item> DEFAULT_FOOD_ITEMS = Set.of(
        Items.COOKED_BEEF,
        Items.COOKED_PORKCHOP,
        Items.GOLDEN_CARROT,
        Items.COOKED_MUTTON,
        Items.BAKED_POTATO
    );

    // ─── Hand enum ───────────────────────────────────────────────

    public enum Hand {
        LEFT,
        RIGHT
    }

    // ─── Settings ────────────────────────────────────────────────

    private final SettingGroup mainHand = addSettings(new SettingGroup("Main Hand", "Keeps a totem selected in your hotbar.").toggleable().defaultValue(false));
    private final NumberSetting<Integer> mainhandSlot = mainHand.addSettings(new NumberSetting<>("Slot", "Hotbar slot (1-9) to put the totem in.", 3).min(1).max(9));
    private final NumberSetting<Integer> mainhandHealth = mainHand.addSettings(new NumberSetting<>("Health", "Health threshold to force totem into both hands.", 6).min(0).max(20).step(1));

    private final SettingGroup safety = addSettings(new SettingGroup("Safety").toggleable().defaultValue(true));
    private final BooleanSetting lethalPrediction = safety.addSettings(new BooleanSetting("Predict Lethal", "Force a totem when predicted incoming damage would kill you.", true));
    private final BooleanSetting lethalSum = safety.addSettings(
        new BooleanSetting("Sum Damage", "Sum all nearby crystal damages instead of taking the single max. Use this on Folia (2b2t) where multiple crystals can deal damage in the same tick and double-pop.", true)
            .visible(lethalPrediction::get));
    private final BooleanSetting lethalIncludeFall = safety.addSettings(new BooleanSetting("Include Fall", "Consider fall damage in lethal predictions.", true));
    private final NumberSetting<Double> lethalBuffer = safety.addSettings(new NumberSetting<>("Buffer", "Extra hearts added as padding when comparing predicted damage.", 0.5).min(0.0).max(4.0).step(0.5));
    private final BooleanSetting predictiveRender = safety.addSettings(
        new BooleanSetting("Predict On Render", "Better at not killing you", true)
            .visible(lethalPrediction::get));
    private final BooleanSetting nettyFastPop = safety.addSettings(
        new BooleanSetting("Netty Fast Pop",
            "SuperFuckingFast™️",
            false));

    private final BooleanSetting lethalMainhand = safety.addSettings(
        new BooleanSetting("Mainhand On Lethal", "Also place a totem in your mainhand when lethal damage is predicted.", true)
            .visible(() -> lethalPrediction.get() && mainHand.get()));

    private final SettingGroup eatingGroup = addSettings(
        new SettingGroup("Eating", "Swaps to a food item when right clicking.").toggleable().defaultValue(false));

    private final ListSetting<Item> foodWhitelist = eatingGroup.addSettings(
        new ListSetting<Item>("Foods", "Food items allowed for the offhand swap.")
            .options(getConsumableItems())
            .nameMapper(item -> item.getName().getString())
            .idMapper(item -> BuiltInRegistries.ITEM.getKey(item).toString())
            .defaultValue(new LinkedHashSet<>(DEFAULT_FOOD_ITEMS)));

    private final EnumSetting<Hand> foodHand = eatingGroup.addSettings(
        new EnumSetting<>("Hand", "The hand to use for consuming food.", Hand.RIGHT));

    private final NumberSetting<Integer> gappleHealthThreshold = eatingGroup.addSettings(
        new NumberSetting<>("Gapple Health", "Health threshold to switch from food to a gapple.", 12)
            .min(0).max(20).step(1));

    private final SettingGroup gapGroup = addSettings(
        new SettingGroup("Gapping", "Eats a gapple in the offhand while holding a tool.").toggleable().defaultValue(false));

    private final EnumSetting<Hand> gapHand = gapGroup.addSettings(
        new EnumSetting<>("Hand", "Hand to hold the gapple in while gapping.", Hand.RIGHT));

    private final NumberSetting<Double> gapMinHealth = gapGroup.addSettings(
        new NumberSetting<>("Min Health", "Minimum health required before gapping can start.", 0.0)
            .min(0.0).max(20.0).step(0.5).visible(() -> gapHand.get() == Hand.LEFT));

    private final BooleanSetting gapOnlyPhased = gapGroup.addSettings(
        new BooleanSetting("Only Phased", "Only gap when phased inside a block.", false)
            .visible(() -> gapHand.get() == Hand.LEFT));

    private final BooleanSetting gapBedrockOnly = gapGroup.addSettings(
        new BooleanSetting("Bedrock Only", "Require phasing specifically inside bedrock before gapping.", false)
            .visible(() -> gapOnlyPhased.get() && gapHand.get() == Hand.LEFT));

    private final NumberSetting<Double> gapMaxBlockDamage = gapGroup.addSettings(
        new NumberSetting<>("Max Block Dmg", "Maximum break progress (0-1) of phased block before cancelling.", 0.65)
            .min(0.0).max(1.0).step(0.05)
            .visible(() -> gapOnlyPhased.get() && !gapBedrockOnly.get() && gapHand.get() == Hand.LEFT));

    private final SettingGroup crystalGroup = addSettings(
        new SettingGroup("Crystal", "Keeps an end crystal in your offhand. Swaps to totem when low health.").toggleable().defaultValue(false));
    private final NumberSetting<Integer> crystalHealthThreshold = crystalGroup.addSettings(
        new NumberSetting<>("Health", "Health threshold to swap to totem.", 8).min(1).max(20).step(1));

    private final SettingGroup debug = addSettings(new SettingGroup("Debug").toggleable());
    private final BooleanSetting debugTicksWithout = debug.addSettings(new BooleanSetting("Print No Totem", "Warn when you're missing totems for multiple ticks.", false));
    private final BooleanSetting debugSwapFailed = debug.addSettings(new BooleanSetting("Print Swap Reason", "Print why gapping or slot overrides happen.", false));

    // ─── State variables ─────────────────────────────────────────

    private int previousRightHandSlot = -1;
    private int pendingRestoreSlot = -1;
    private int noTotemStreak;
    private boolean suppressOffhandTotem;
    private final Deque<OffhandSwapRecord> offhandSwapHistory = new ArrayDeque<>();
    private boolean externalEatActive;
    private boolean externalEatSwapBack = true;
    private int externalEatPrevSlot = -1;
    private Hand externalEatHand = Hand.RIGHT;
    private boolean externalEatSuppressedTotem;
    private boolean overrideSlotLockForFood;
    private int skipFoodSwapTicks;
    private boolean suppressFoodSwapUntilRelease;
    private int emptyHandSuppressionTicks;
    private boolean waitingForUseKeyRelease;
    private ItemStack lastMainHandStack = ItemStack.EMPTY;
    private ItemStack lastOffHandStack = ItemStack.EMPTY;
    private int pendingPopRechamberTicks = 0;
    private boolean lastTickMainHandTotem;
    private int lastTickSelectedSlot = -1;
    private int priorityMainhandTicks;
    private int pendingMainhandRechamberDelay;
    private int pendingHotbarBackfillSlot = -1;
    private int pendingHotbarBackfillDelay;
    private int pendingHotbarBackfillAttempts;
    private int inventoryCloseGraceTicks = 0;
    private boolean wasInventoryOpen;

    // Leniency window so AutoTotem doesn't panic-restock the offhand while
    // another module (AutoCrystal OffhandSilent, SilentMine instant rebreak)
    // has an active silent swap. Counts ticks the swap is/was active and
    // suppresses non-emergency ensure*Totem* calls for a short grace afterwards.
    private int silentSwapGraceTicks = 0;
    private static final int SILENT_SWAP_GRACE_TICKS = 6;

    // Netty-thread fast-pop mirrors. Written on the main thread, read on the netty thread.
    private volatile int latestStateId = 0;
    private volatile int snapshotTotemContainerSlot = -1;
    private volatile int snapshotContainerId = 0;
    private volatile boolean snapshotOffhandTotem = false;
    private volatile boolean snapshotInventoryMenuOpen = false;
    private volatile long lastRawSendMs = 0L;
    private volatile long rawRejectionWindowStartMs = 0L;
    private volatile int rawRejectionStreak = 0;
    private volatile long rawDisabledUntilMs = 0L;

    // Track only hotbar slots we intentionally manage.
    private final boolean[] managedHotbarTotem = new boolean[HOTBAR_SIZE];
    // Track hotbar totem presence to detect losses and force backfill.
    private final boolean[] lastHotbarTotem = new boolean[HOTBAR_SIZE];

    // ─── Constructor ─────────────────────────────────────────────

    /** Returns all registered items that have a {@link DataComponents#FOOD} component (consumable). */
    private static List<Item> getConsumableItems() {
        List<Item> items = new ArrayList<>();
        for (Item item : BuiltInRegistries.ITEM) {
            if (item.components().get(DataComponents.FOOD) != null) {
                items.add(item);
            }
        }
        return items;
    }

    public AutoTotem() {
        super("AutoTotem", "Ensures you always have a totem in your hand.", Category.COMBAT);
    }

    // ─── Module lifecycle ────────────────────────────────────────

    @Override
    protected void onDisable() {
        endExternalEatAssist();
        suppressFoodSwapUntilRelease = false;
        waitingForUseKeyRelease = false;
        skipFoodSwapTicks = 0;
        emptyHandSuppressionTicks = 0;
        priorityMainhandTicks = 0;
        pendingRestoreSlot = -1;
        pendingMainhandRechamberDelay = 0;
        pendingHotbarBackfillSlot = -1;
        pendingHotbarBackfillDelay = 0;
        pendingHotbarBackfillAttempts = 0;
        pendingPopRechamberTicks = 0;
        for (int i = 0; i < managedHotbarTotem.length; i++) managedHotbarTotem[i] = false;
    }

    // ─── Public API (for future modules like AutoEat) ────────────

    public boolean canAssistAutoEat() {
        return eatingGroup.get();
    }

    public Hand getFoodHandPreference() {
        return foodHand.get();
    }

    public void suppressFoodSwapTick() {
        skipFoodSwapTicks = Math.max(skipFoodSwapTicks, 2);
    }

    public void suppressFoodSwapUntilUseRelease() {
        suppressFoodSwapUntilRelease = true;
        waitingForUseKeyRelease = true;
        suppressFoodSwapTick();
    }

    public void releaseFoodSwapSuppression() {
        suppressFoodSwapUntilRelease = false;
        waitingForUseKeyRelease = false;
        skipFoodSwapTicks = 0;
        emptyHandSuppressionTicks = 0;
    }

    public boolean beginExternalEatAssist(int slot, boolean swapBack) {
        if (!canAssistAutoEat()) return false;
        if (mc.player == null) return false;
        Hand requestedHand = foodHand.get();
        boolean slotIsOffhand = slot == OFFHAND_SLOT;
        if (slot < 0 && !slotIsOffhand) return false;
        if (slotIsOffhand && requestedHand != Hand.LEFT) return false;

        if (externalEatActive) {
            externalEatSwapBack = externalEatSwapBack && swapBack;
            return applyExternalEatSlot(slot);
        }

        externalEatActive = true;
        externalEatSwapBack = swapBack;
        externalEatPrevSlot = swapBack ? mc.player.getInventory().getSelectedSlot() : -1;
        externalEatHand = requestedHand;

        if (!suppressOffhandTotem) {
            suppressOffhandTotem = true;
            externalEatSuppressedTotem = true;
        }

        if (!applyExternalEatSlot(slot)) {
            externalEatActive = false;
            externalEatSwapBack = true;
            externalEatPrevSlot = -1;
            if (externalEatSuppressedTotem) {
                suppressOffhandTotem = false;
                externalEatSuppressedTotem = false;
            }
            return false;
        }

        return true;
    }

    public boolean updateExternalEatAssist(int slot) {
        if (!externalEatActive || mc.player == null) return false;
        boolean slotIsOffhand = slot == OFFHAND_SLOT;
        if (slot < 0 && !slotIsOffhand) return false;
        if (slotIsOffhand && externalEatHand != Hand.LEFT) return false;
        return applyExternalEatSlot(slot);
    }

    public void endExternalEatAssist() {
        if (!externalEatActive) return;

        if (mc.player != null && externalEatSwapBack && externalEatPrevSlot != -1 && !isSlotSwapLocked(externalEatPrevSlot)) {
            mc.player.getInventory().setSelectedSlot(externalEatPrevSlot);
        }

        externalEatActive = false;
        externalEatSwapBack = true;
        externalEatPrevSlot = -1;

        if (externalEatSuppressedTotem) {
            suppressOffhandTotem = false;
            externalEatSuppressedTotem = false;

            if (externalEatHand == Hand.LEFT) {
                if (!offhandSwapHistory.isEmpty()) {
                    restoreOffhandSwaps();
                } else {
                    ensureTotemInOffhand();
                }
            }
        }
    }

    private boolean applyExternalEatSlot(int slot) {
        if (mc.player == null) return false;

        if (externalEatHand == Hand.LEFT) {
            if (slot == OFFHAND_SLOT) {
                applyMainHand(Items.TOTEM_OF_UNDYING);
                suppressOffhandTotem = true;
                return true;
            }

            if (slot < 0 || slot >= INV_SIZE) return false;
            if (isSlotSwapLocked(slot)) return false;

            ItemStack sourceStack = mc.player.getInventory().getItem(slot);
            if (sourceStack.isEmpty()) return false;

            applyMainHand(Items.TOTEM_OF_UNDYING);
            applyOffHand(slot);
            rememberOffhandSwap(slot, sourceStack.getItem());
            suppressOffhandTotem = true;
            return true;
        }

        if (slot == OFFHAND_SLOT) return false;
        if (slot < 0 || slot >= INV_SIZE) return false;
        if (isSlotSwapLocked(slot)) return false;

        applyMainHand(slot);
        return true;
    }

    public void reselectTotemAfterExternalEat() {
        if (mc.player == null) return;
        applyMainHand(Items.TOTEM_OF_UNDYING);
    }

    public void clearHotbarTracking() {
        pendingHotbarBackfillSlot = -1;
        pendingHotbarBackfillDelay = 0;
        pendingHotbarBackfillAttempts = 0;
        for (int i = 0; i < lastHotbarTotem.length; i++) lastHotbarTotem[i] = false;
        for (int i = 0; i < managedHotbarTotem.length; i++) managedHotbarTotem[i] = false;
    }

    // ─── Totem pop handler (packet) ──────────────────────────────

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    private void onPacket(PacketEvent event) {
        if (!isEnabled()) return;
        if (!event.isReceive()) return;

        var raw = event.getPacket();

        // Mirror the latest container state id from netty so the raw fast-pop click
        // carries a fresh stateId. Also runs server-rejection detection for the
        // optional netty fast-pop path (Mitigation #6).
        if (raw instanceof ClientboundContainerSetSlotPacket setSlot) {
            if (setSlot.getContainerId() == 0) {
                latestStateId = setSlot.getStateId();
                if (nettyFastPop.get() && setSlot.getSlot() == OFFHAND_CONTAINER) {
                    long sinceSend = System.currentTimeMillis() - lastRawSendMs;
                    if (sinceSend > 0L && sinceSend < 200L
                        && !setSlot.getItem().is(Items.TOTEM_OF_UNDYING)) {
                        noteRawRejection();
                    }
                }
            }
            return;
        }
        if (raw instanceof ClientboundContainerSetContentPacket setContent) {
            if (setContent.containerId() == 0) {
                latestStateId = setContent.stateId();
                if (nettyFastPop.get()) {
                    long sinceSend = System.currentTimeMillis() - lastRawSendMs;
                    if (sinceSend > 0L && sinceSend < 200L) {
                        var items = setContent.items();
                        if (items.size() > OFFHAND_CONTAINER
                            && !items.get(OFFHAND_CONTAINER).is(Items.TOTEM_OF_UNDYING)) {
                            noteRawRejection();
                        }
                    }
                }
            }
            return;
        }

        if (!(raw instanceof ClientboundEntityEventPacket packet)) return;
        if (packet.getEventId() != 35) return;

        // Optional netty-thread fast-pop send. Always falls through to the
        // main-thread reconciliation path below so client state stays consistent
        // even if the raw send was rejected or skipped (Mitigation #5).
        tryRawFastPop(packet);

        // Process pop rechamber on the client thread to avoid race conditions.
        mc.execute(() -> handleTotemPop(packet));
    }

    /**
     * Sends a raw {@link ServerboundContainerClickPacket} from the netty I/O thread
     * the instant a totem-pop packet arrives, bypassing the {@code mc.execute} queue.
     *
     * Only reads volatile snapshots populated by the main thread — never touches
     * {@code mc.player.containerMenu}, the inventory, or the cursor directly.
     */
    private void tryRawFastPop(ClientboundEntityEventPacket packet) {
        if (!nettyFastPop.get()) return;

        long now = System.currentTimeMillis();
        if (now < rawDisabledUntilMs) return;
        if (now - lastRawSendMs < 50L) return;

        if (!snapshotInventoryMenuOpen) return;
        if (!snapshotOffhandTotem) return;

        int containerSlot = snapshotTotemContainerSlot;
        if (containerSlot < 0) return;

        Level lvl = mc.level;
        Player p = mc.player;
        if (lvl == null || p == null) return;

        // Verify the pop is OUR player. getEntity does a quick map lookup on
        // mc.level — for the local player entity this is benign from netty.
        Entity ent;
        try {
            ent = packet.getEntity(lvl);
        } catch (Throwable ignored) {
            return;
        }
        if (ent != p) return;

        PacketLimits limits = PacketLimits.get();
        if (limits == null || !limits.offhandLimiter.canConsume()) return;

        var conn = mc.getConnection();
        if (conn == null) return;

        // Empty changedSlots signals "client is not predicting" — server applies
        // the SWAP authoritatively and resyncs us via SetSlot/SetContent.
        Int2ObjectMap<HashedStack> changed = new Int2ObjectOpenHashMap<>();
        ServerboundContainerClickPacket clickPkt = new ServerboundContainerClickPacket(
            snapshotContainerId,
            latestStateId,
            (short) containerSlot,
            (byte) OFFHAND_SWAP_BUTTON,
            ClickType.SWAP,
            changed,
            HashedStack.EMPTY);

        lastRawSendMs = now;
        conn.send(clickPkt);
    }

    private void noteRawRejection() {
        long now = System.currentTimeMillis();
        if (now - rawRejectionWindowStartMs > 10_000L) {
            rawRejectionWindowStartMs = now;
            rawRejectionStreak = 0;
        }
        rawRejectionStreak++;
        if (rawRejectionStreak >= 3) {
            rawDisabledUntilMs = now + 30_000L;
            rawRejectionStreak = 0;
            info("Netty Fast Pop auto-disabled for 30s: server rejected raw clicks.");
        }
    }

    private int findTotemSourceContainerSlot() {
        if (mc.player == null) return -1;
        Inventory inv = mc.player.getInventory();
        int sel = inv.getSelectedSlot();
        for (int i = 0; i < HOTBAR_SIZE; i++) {
            if (i == sel) continue;
            if (inv.getItem(i).is(Items.TOTEM_OF_UNDYING)) return invToContainer(i);
        }
        for (int i = HOTBAR_SIZE; i < INV_SIZE; i++) {
            if (inv.getItem(i).is(Items.TOTEM_OF_UNDYING)) return invToContainer(i);
        }
        return -1;
    }

    private void handleTotemPop(ClientboundEntityEventPacket packet) {
        if (mc.player == null || mc.level == null) return;

        Entity entity = packet.getEntity(mc.level);
        if (entity == null || !entity.equals(mc.player)) return;

        boolean swapManagerBusy = SwapManager.get().isSilentSwapActive();

        boolean hadMainHandTotem = !lastMainHandStack.isEmpty() && lastMainHandStack.is(Items.TOTEM_OF_UNDYING);
        boolean hadOffHandTotem = !lastOffHandStack.isEmpty() && lastOffHandStack.is(Items.TOTEM_OF_UNDYING);

        boolean mainHandNeedsRechamber = hadMainHandTotem && !mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING);

        // Eat-progress protection: the server's LivingEntity.updatingUsingItem
        // resets use (and therefore eat progress) the instant the actively-used
        // hand's stack changes. Modifying the offhand while eating offhand, or
        // changing the selected slot / mainhand item while eating mainhand,
        // both produce that mismatch. We defer the affected work and let the
        // normal tick-loop pass pick it up once use ends — `suppressOffhandTotem`
        // and `ensureMainHandRechamberIfNeeded` already handle the catch-up.
        boolean usingItem = mc.player.isUsingItem();
        InteractionHand usedHand = usingItem ? mc.player.getUsedItemHand() : null;
        boolean usingOffhand = usingItem && usedHand == InteractionHand.OFF_HAND;
        boolean usingMainhand = usingItem && usedHand == InteractionHand.MAIN_HAND;

        // Offhand rechamber is the SURVIVAL path — must fire on the same tick
        // the server processed the pop or the next damage event kills us. A SWAP
        // click into the offhand button is independent of selected slot, so it
        // does NOT conflict with SilentMine's silent swap. Bypass the silent-swap
        // defer used by routine maintenance.
        if (!usingOffhand) {
            // Force rechamber on pop. The server has already consumed the offhand
            // totem even though the inventory sync packet may not have arrived
            // yet — so the client-visible offhand stack can lie. Skip the
            // "already has totem" guard and swap a fresh totem in immediately.
            // By the time our SWAP click reaches the server, the offhand slot
            // is empty and the swap delivers the new totem.
            if (hadOffHandTotem) {
                forceRechamberOffhandOnPop();
            } else if (!mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
                if (swapManagerBusy) {
                    // ensureOffhandTotem walks paths that DO compete with SilentMine
                    // (cursor pickup flows, displacement recovery). Drop straight
                    // into the single-click pop path which is safe.
                    forceRechamberOffhandOnPop();
                } else {
                    ensureOffhandTotem(true, true);
                }
            }
        }

        // Mainhand priority WOULD race SilentMine's selected-slot restore. Defer
        // it when SwapManager is busy — it's not survival-critical (offhand totem
        // is the next pop), and the tick loop drains pendingPopRechamberTicks
        // and calls ensureMainHandRechamberIfNeeded once SwapManager releases.
        if (mainHandNeedsRechamber && !isInventoryScreenOpen() && !usingMainhand && !swapManagerBusy) {
            // Emergency path: fire immediately AND flush the SetCarriedItem packet
            // so the server knows about the new mainhand totem before the next
            // damage tick. The vanilla LocalPlayer.tick path defers the packet
            // by up to 50ms which is enough to die to a follow-up hit.
            forceRechamberMainHandOnPop();
            priorityMainhandTicks = Math.max(priorityMainhandTicks, 10);
        } else if (mainHandNeedsRechamber && (usingMainhand || swapManagerBusy)) {
            // Defer until use ends / SwapManager releases.
            priorityMainhandTicks = Math.max(priorityMainhandTicks, 10);
            pendingPopRechamberTicks = Math.max(pendingPopRechamberTicks, 10);
        }

        // Only re-snapshot when SwapManager isn't busy — otherwise we'd cache
        // the spoofed layout. cacheHandStacks self-guards but be explicit.
        if (!swapManagerBusy) cacheHandStacks();
    }

    /**
     * Send a SWAP click to put a fresh totem into the offhand without waiting for
     * the client-side offhand to visibly empty. Used right after a pop packet so
     * we rechamber within the same tick the server processed the pop.
     *
     * Bypasses the SwapManager.isSilentSwapActive gate used by routine maintenance
     * because the offhand SWAP button is independent of the selected slot and
     * does not conflict with SilentMine's hotbar swap. Survival > inventory tidiness.
     */
    private void forceRechamberOffhandOnPop() {
        if (mc.player == null || mc.gameMode == null) return;
        if (!(mc.player.containerMenu instanceof InventoryMenu handler)) return;
        if (!handler.getCarried().isEmpty()) {
            // Cursor not empty — we'd risk dropping a stack into the offhand slot.
            // Fall back to the standard path which has cursor recovery logic.
            ensureOffhandTotem(true, true);
            return;
        }

        // Find a totem source that isn't the offhand itself.
        int totemSlot = find(Items.TOTEM_OF_UNDYING, true);
        if (totemSlot == -1) return;

        int handlerSlot = invToContainer(totemSlot);
        if (handlerSlot == -1) return;

        // SWAP click: move stack at totemSlot into the offhand. Vanilla server
        // applies this against the post-pop (empty) offhand, delivering a totem.
        mc.gameMode.handleInventoryMouseClick(handler.containerId, handlerSlot, OFFHAND_SWAP_BUTTON, ClickType.SWAP, mc.player);

        if (isHotbar(totemSlot)) markManagedHotbarSlot(totemSlot);
    }

    /**
     * Emergency mainhand rechamber after a pop. Fires on the same packet round-trip
     * as the pop acknowledgement so the server knows about the restored mainhand
     * totem before the next damage tick. The standard applyMainHand path only does
     * {@code setSelectedSlot}, whose ServerboundSetCarriedItemPacket is deferred
     * to the next {@code LocalPlayer.tick()} — a follow-up lethal hit in that
     * window finds an empty mainhand and kills the player.
     *
     * Safe to call while eating the OFFHAND: changing the mainhand item / selected
     * slot does not match the offhand-use slot check in updatingUsingItem, so the
     * server keeps eat progress alive. NEVER call this while eating MAINHAND.
     */
    private void forceRechamberMainHandOnPop() {
        if (mc.player == null || mc.gameMode == null) return;
        if (mc.getConnection() == null) return;
        if (!(mc.player.containerMenu instanceof InventoryMenu handler)) return;
        if (!handler.getCarried().isEmpty()) return;

        // Prefer a totem already in the hotbar — single packet, no inventory churn.
        int hotbarTotemSlot = -1;
        for (int i = 0; i < HOTBAR_SIZE; i++) {
            if (mc.player.getInventory().getItem(i).is(Items.TOTEM_OF_UNDYING)) {
                hotbarTotemSlot = i;
                break;
            }
        }

        if (hotbarTotemSlot != -1) {
            // setSelectedSlot updates the client state; flush the packet inline
            // so the server processes it before the next damage event.
            mc.player.getInventory().setSelectedSlot(hotbarTotemSlot);
            mc.getConnection().send(new ServerboundSetCarriedItemPacket(hotbarTotemSlot));
            markManagedHotbarSlot(hotbarTotemSlot);
            return;
        }

        // No hotbar totem — SWAP a main-inv totem into the currently-selected
        // hotbar slot. The SWAP click packet is sent inline, server applies it
        // immediately. Selected slot stays the same (no SetCarriedItem packet
        // needed), and the mainhand contents flip from empty to totem.
        int invSlot = findInMainInventory(Items.TOTEM_OF_UNDYING, true);
        if (invSlot == -1) return;

        int invSlotContainer = invToContainer(invSlot);
        if (invSlotContainer == -1) return;

        int currentSelected = mc.player.getInventory().getSelectedSlot();
        mc.gameMode.handleInventoryMouseClick(
            handler.containerId, invSlotContainer, currentSelected, ClickType.SWAP, mc.player);
        markManagedHotbarSlot(currentSelected);
    }

    // ─── Tick handler ────────────────────────────────────────────

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    private void onTick(PreTickEvent event) {

        // Reset per-tick slot lock override.
        overrideSlotLockForFood = false;

        boolean useKeyPressed = isUseKeyPressed();

        boolean skipFoodSwap = skipFoodSwapTicks > 0 || suppressFoodSwapUntilRelease;
        if (skipFoodSwapTicks > 0) skipFoodSwapTicks--;

        if (!isEnabled()) {
            cacheHandStacks();
            if (waitingForUseKeyRelease && !useKeyPressed) releaseFoodSwapSuppression();
            return;
        }

        try {
            boolean inventoryOpen = isInventoryScreenOpen();

            if (inventoryOpen) {
                wasInventoryOpen = true;
            } else if (wasInventoryOpen) {
                inventoryCloseGraceTicks = Math.max(inventoryCloseGraceTicks, 8);
                wasInventoryOpen = false;
            }

            if (inventoryCloseGraceTicks > 0 && !inventoryOpen) inventoryCloseGraceTicks--;

            boolean interactionLocked = inventoryOpen || inventoryCloseGraceTicks > 0;

            // Refresh silent-swap leniency.
            if (SwapManager.get().isSilentSwapActive()) {
                silentSwapGraceTicks = SILENT_SWAP_GRACE_TICKS;
            } else if (silentSwapGraceTicks > 0) {
                silentSwapGraceTicks--;
            }

            if (mc.player == null || mc.level == null) {
                suppressOffhandTotem = false;
                previousRightHandSlot = -1;
                pendingRestoreSlot = -1;
                if (waitingForUseKeyRelease && !useKeyPressed) releaseFoodSwapSuppression();
                return;
            }

            useKeyPressed = isUseKeyPressed();

            // Bail entirely while SwapManager has an active silent swap. Any
            // setSelectedSlot / inventory click we issue here would race the
            // restore packet that SwapManager queues at end of swap, scrambling
            // both the hotbar layout and the cached hand stacks. We will revisit
            // on the next idle tick \u2014 pendingPopRechamberTicks captures any
            // missed pop work, and the periodic tick passes ensure offhand/main.
            if (SwapManager.get().isSilentSwapActive()) {
                // Keep waitingForUseKeyRelease logic responsive even during swap.
                if (waitingForUseKeyRelease && !useKeyPressed) releaseFoodSwapSuppression();
                return;
            }

            if (pendingPopRechamberTicks > 0) {
                pendingPopRechamberTicks--;
                // Pretend a pop just happened so the tick pipeline below re-evaluates
                // mainhand / offhand rechamber against the now-real cached state.
                if (mc.player.getInventory().getItem(mc.player.getInventory().getSelectedSlot()).isEmpty()
                    || !mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) {
                    ensureMainHandRechamberIfNeeded();
                }
            }

            // Apply any deferred slot restore.
            if (pendingRestoreSlot != -1) {
                mc.player.getInventory().setSelectedSlot(pendingRestoreSlot);
                pendingRestoreSlot = -1;
            }

            if (waitingForUseKeyRelease && !useKeyPressed) {
                releaseFoodSwapSuppression();
                skipFoodSwap = skipFoodSwapTicks > 0;
            } else if (suppressFoodSwapUntilRelease && (!useKeyPressed || !mc.player.isUsingItem())) {
                suppressFoodSwapUntilRelease = false;
                waitingForUseKeyRelease = false;
                skipFoodSwap = skipFoodSwapTicks > 0;
            }

            if (suppressFoodSwapUntilRelease) {
                if (mc.player.getMainHandItem().isEmpty()) {
                    emptyHandSuppressionTicks++;
                    if (emptyHandSuppressionTicks > 5) {
                        releaseFoodSwapSuppression();
                        skipFoodSwap = skipFoodSwapTicks > 0;
                    }
                } else {
                    emptyHandSuppressionTicks = 0;
                }
            } else {
                emptyHandSuppressionTicks = 0;
            }

            // Avoid re-chambering the mainhand to a totem while actively trying to eat/gap.
            // Also suppress while the server-tracked use is still in progress on the
            // mainhand — `isUsingItem()` stays true after the key was released until
            // the chew completes, and swapping the selected slot mid-chew resets eat
            // progress on the server via LivingEntity.updatingUsingItem.
            boolean usingMainHandItem = mc.player.isUsingItem() && mc.player.getUsedItemHand() == InteractionHand.MAIN_HAND;
            boolean suppressRechamber = (useKeyPressed && (gapGroup.get() || eatingGroup.get()))
                || usingMainHandItem;

            if (!interactionLocked) {
                if (pendingHotbarBackfillSlot != -1) {
                    if (pendingHotbarBackfillDelay > 0) pendingHotbarBackfillDelay--;

                    if (pendingHotbarBackfillDelay == 0) {
                        boolean filled = forceBackfillHotbarTotem(pendingHotbarBackfillSlot, true);
                        if (filled || ++pendingHotbarBackfillAttempts > 12) {
                            pendingHotbarBackfillSlot = -1;
                            pendingHotbarBackfillDelay = 0;
                            pendingHotbarBackfillAttempts = 0;
                        } else {
                            pendingHotbarBackfillDelay = 1;
                        }
                    }
                }

                detectAndBackfillLostHotbarTotems();
            }

            if (!suppressRechamber && !interactionLocked && priorityMainhandTicks > 0) {
                applyMainHandPriority(Items.TOTEM_OF_UNDYING);
                priorityMainhandTicks--;
            }

            if (pendingMainhandRechamberDelay > 0 && !suppressRechamber && !interactionLocked) {
                pendingMainhandRechamberDelay--;
                if (pendingMainhandRechamberDelay == 0) {
                    restockSelectedSlotWithTotem(true);
                }
            }

            if (!suppressRechamber && !interactionLocked) {
                ensureMainHandRechamberIfNeeded();
            }

            if (suppressOffhandTotem) {
                if (!useKeyPressed || !mc.player.isUsingItem()) {
                    suppressOffhandTotem = false;
                }
            }

            if (previousRightHandSlot != -1 && !useKeyPressed) {
                int restoreSlot = resolvePostEatRestoreSlot(previousRightHandSlot);
                mc.player.getInventory().setSelectedSlot(restoreSlot);
                pendingRestoreSlot = restoreSlot;
                previousRightHandSlot = -1;
            }

            if (debug.get() && debugTicksWithout.get() && countTotems() > 0) {
                boolean mainHandHasTotem = mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING);
                boolean offHandHasTotem = mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
                if (!mainHandHasTotem && !offHandHasTotem && !inSilentSwapGrace()) {
                    noTotemStreak++;
                    MutableComponent message = Component.empty()
                        .append(Component.literal("[").withStyle(ChatFormatting.DARK_GRAY))
                        .append(Component.literal("\u26A0").withStyle(ChatFormatting.RED))
                        .append(Component.literal("] ").withStyle(ChatFormatting.DARK_GRAY))
                        .append(Component.literal("No Totem for "))
                        .append(Component.literal(Integer.toString(noTotemStreak)).withStyle(ChatFormatting.YELLOW))
                        .append(Component.literal(" consecutive ticks!"));
                    mc.player.displayClientMessage(message, true);
                } else {
                    noTotemStreak = 0;
                }
            } else {
                noTotemStreak = 0;
            }

            boolean lethalRisk = safety.get() && lethalPrediction.get() && isLethalDamageIncoming();
            if (lethalRisk) {
                suppressOffhandTotem = false;
                ensureTotemInOffhand();

                double currentHp = mc.player.getHealth() + mc.player.getAbsorptionAmount();
                if (mainHand.get() && lethalMainhand.get() && (currentHp <= mainhandHealth.get() || lethalRisk)) {
                    applyMainHand(Items.TOTEM_OF_UNDYING);
                    priorityMainhandTicks = Math.max(priorityMainhandTicks, 4);
                }
            }

            if (tryHandleFoodSwap(skipFoodSwap, useKeyPressed, lethalRisk)) return;

            Hand activeGapHand = gapHand.get();
            boolean gapLeftHand = activeGapHand == Hand.LEFT;
            double gapHealth = mc.player.getHealth() + mc.player.getAbsorptionAmount();

            if (gapGroup.get()
                && useKeyPressed
                && !willInteract()
                && isToolItem(mc.player.getMainHandItem())
                && (!gapLeftHand || gapHealth >= gapMinHealth.get())) {

                if (gapLeftHand && gapOnlyPhased.get()) {
                    BlockPos phasedBlock = getPhasedSolidBlock();
                    boolean phased = phasedBlock != null || isPlayerPhased();
                    if (!phased) {
                        handleGapFailure("Gap aborted: not phased inside a block anymore.");
                        return;
                    }

                    if (phasedBlock != null) {
                        if (gapBedrockOnly.get()) {
                            if (!mc.level.getBlockState(phasedBlock).is(Blocks.BEDROCK)) {
                                handleGapFailure("Gap aborted: phased block isn't bedrock.");
                                return;
                            }
                        } else if (!isPhasedBlockDamageSafe(phasedBlock)) {
                            double progress = getBlockDamageProgress(phasedBlock);
                            if (debug.get() && debugSwapFailed.get()) {
                                info("Gap aborted: phased block damage %.0f%% exceeds %.0f%% limit.", progress * 100.0, gapMaxBlockDamage.get() * 100.0);
                            }
                            handleGapFailure(null);
                            return;
                        }
                    } else if (gapBedrockOnly.get() || gapMaxBlockDamage.get() < 1.0) {
                        handleGapFailure("Gap aborted: unable to determine phased block.");
                        return;
                    }
                }

                overrideSlotLockForFood = true;

                int gapSlot = findGappleSlot();
                boolean offhandHasGapple = hasGappleInOffhand();

                if (activeGapHand == Hand.RIGHT) {
                    if (gapSlot != -1) {
                        if (previousRightHandSlot == -1) {
                            previousRightHandSlot = mc.player.getInventory().getSelectedSlot();
                        }

                        applyOffHand(Items.TOTEM_OF_UNDYING);
                        applyMainHand(gapSlot);
                        return;
                    }
                } else {
                    if (gapSlot != -1 || offhandHasGapple) {
                        if (!offhandHasGapple && gapSlot != -1) {
                            if (isSlotSwapLocked(gapSlot)) return;
                            ItemStack sourceStack = mc.player.getInventory().getItem(gapSlot);
                            if (!swapSlotIntoOffhand(gapSlot, sourceStack.getItem(), false)) return;
                            rememberOffhandSwap(gapSlot, sourceStack.getItem());
                            if (countTotems() == 1) applyMainHand(Items.TOTEM_OF_UNDYING);
                        }
                        suppressOffhandTotem = true;
                        return;
                    }
                }
            }

            if (isGapping()) {
                suppressOffhandTotem = true;
                return;
            }

            // Crystal mode: keep end crystal in offhand unless health is low
            if (crystalGroup.get()) {
                double crystalHp = mc.player.getHealth() + mc.player.getAbsorptionAmount();
                if (crystalHp <= crystalHealthThreshold.get() || lethalRisk) {
                    // Low health — force totem back into offhand
                    if (!mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
                        applyOffHand(Items.TOTEM_OF_UNDYING);
                    }
                } else {
                    // Healthy — keep crystal in offhand
                    if (!mc.player.getOffhandItem().is(Items.END_CRYSTAL)) {
                        applyOffHand(Items.END_CRYSTAL);
                    }
                    // Skip normal totem offhand logic since we want crystal
                    if (!mainHand.get()) return;
                    double mainHp = mc.player.getHealth() + mc.player.getAbsorptionAmount();
                    if (mainHp <= mainhandHealth.get()) {
                        applyMainHand(Items.TOTEM_OF_UNDYING);
                    }
                    return;
                }
            }

            // Always ensure totem in offhand — but never while the offhand is
            // the actively-used hand. Swapping the offhand stack mid-use causes
            // the server's updatingUsingItem to abort, resetting eat progress.
            boolean usingOffHandItem = mc.player.isUsingItem() && mc.player.getUsedItemHand() == InteractionHand.OFF_HAND;
            if (!suppressOffhandTotem && !usingOffHandItem) ensureTotemInOffhand();

            // If mainhand totem enabled
            if (!mainHand.get()) return;

            // If health is potentially lethal, ensure totem is in offhand and mainhand
            double currentHp = mc.player.getHealth() + mc.player.getAbsorptionAmount();
            if (currentHp > mainhandHealth.get()) return;

            // Ensure totem in main hand
            applyMainHand(Items.TOTEM_OF_UNDYING);

        } finally {
            overrideSlotLockForFood = false;
            cacheHandStacks();
            snapshotHotbarTotems();
        }
    }

    // ─── Render-time predictive pre-swap ─────────────────────────

    /**
     * Runs the lethal-damage projection every render frame (60-240Hz vs the 20Hz tick).
     * Reacts much faster to newly placed crystals — critical on Folia (2b2t) where
     * multiple crystals can detonate in the same server tick and double-pop.
     * Only fires when offhand isn't already a totem (avoids "double handing" / wasted
     * inventory clicks). Skips entirely if predictive checks are disabled or another
     * subsystem (SwapManager / inventory screen / external eat) owns the cursor.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    private void onRender3D(Render3DEvent event) {
        if (!isEnabled()) return;
        if (mc.player == null || mc.gameMode == null) return;
        if (!safety.get() || !lethalPrediction.get() || !predictiveRender.get()) return;
        if (suppressOffhandTotem || externalEatActive) return;
        if (isInventoryScreenOpen()) return;
        if (!canUseSwapPackets()) return;

        // Already safe → nothing to do. This is the key "no double handing" guard.
        if (mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
            if (!(mainHand.get() && lethalMainhand.get())) return;
        }

        if (!isLethalDamageIncoming()) return;

        // Pre-swap NOW rather than waiting for the next PreTick (up to ~50ms late).
        if (!mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
            ensureOffhandTotem(true, true);
        }

        if (mainHand.get() && lethalMainhand.get()
            && !mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) {
            applyMainHand(Items.TOTEM_OF_UNDYING);
            priorityMainhandTicks = Math.max(priorityMainhandTicks, 4);
        }
    }



    private boolean tryHandleFoodSwap(boolean skipFoodSwap, boolean useKeyPressed, boolean lethalRisk) {
        if (skipFoodSwap || !eatingGroup.get() || !useKeyPressed || willInteract()) {
            return false;
        }

        overrideSlotLockForFood = true;

        Hand eatHand = foodHand.get();
        ItemStack mainHandStack = mc.player.getMainHandItem();
        boolean mainHandReady = mainHandStack.isEmpty()
            || mainHandStack.is(Items.TOTEM_OF_UNDYING)
            || isToolItem(mainHandStack)
            || (eatHand == Hand.RIGHT && previousRightHandSlot != -1);

        if (!mainHandReady) return false;

        boolean hungerFull = mc.player.getFoodData().getFoodLevel() >= 20;
        double currentHp = mc.player.getHealth() + mc.player.getAbsorptionAmount();
        boolean lowHealth = currentHp <= gappleHealthThreshold.get();

        boolean forceGapForLethal = lethalRisk;
        boolean forceGapFirst = forceGapForLethal;
        boolean usingGapple = forceGapFirst || lowHealth || hungerFull;

        boolean satisfiedByOffhand = false;
        if (eatHand == Hand.LEFT) {
            satisfiedByOffhand = usingGapple ? hasGappleInOffhand() : hasWhitelistedFoodInOffhand();
        }

        boolean lockingOffhand = eatHand == Hand.LEFT
            && mc.player.isUsingItem()
            && mc.player.getUsedItemHand() == InteractionHand.OFF_HAND
            && satisfiedByOffhand;

        if (lockingOffhand) {
            if (!mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) {
                applyMainHand(Items.TOTEM_OF_UNDYING);
                if (!mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) return false;
            }
            suppressOffhandTotem = true;
            return true;
        }

        int targetSlot = -1;
        if (!satisfiedByOffhand) {
            if (usingGapple) {
                targetSlot = findGappleSlot();

                if (targetSlot == -1 && forceGapFirst && !lowHealth && !hungerFull && !forceGapForLethal) {
                    usingGapple = false;
                    targetSlot = findBestFoodSlot();
                }
            } else {
                targetSlot = findBestFoodSlot();
            }

            if (targetSlot == -1) {
                return false;
            }

            if (isSlotSwapLocked(targetSlot)) {
                return true;
            }
        }

        if (eatHand == Hand.RIGHT) {
            if (!mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
                applyOffHand(Items.TOTEM_OF_UNDYING);
                if (!mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) return false;
            }

            if (previousRightHandSlot == -1) previousRightHandSlot = mc.player.getInventory().getSelectedSlot();
            applyMainHand(targetSlot);
        } else {
            if (!mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) {
                applyMainHand(Items.TOTEM_OF_UNDYING);
                if (!mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) return false;
            }

            if (!satisfiedByOffhand) {
                ItemStack sourceStack = mc.player.getInventory().getItem(targetSlot);
                applyOffHand(targetSlot);
                rememberOffhandSwap(targetSlot, sourceStack.getItem());
            }

            if (countTotems() == 1) applyMainHand(Items.TOTEM_OF_UNDYING);
            suppressOffhandTotem = !mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
        }

        return true;
    }

    private int resolvePostEatRestoreSlot(int previousSlot) {
        if (mc.player == null) return previousSlot;
        if (!mainHand.get()) return previousSlot;

        ItemStack previousStack = mc.player.getInventory().getItem(previousSlot);
        if (!previousStack.isEmpty()) return previousSlot;

        int preferredMainhandSlot = Mth.clamp(mainhandSlot.get() - 1, 0, HOTBAR_SIZE - 1);
        return preferredMainhandSlot;
    }

    // ─── Block interaction checks ────────────────────────────────

    private boolean willInteract() {
        if (mc.player == null || mc.level == null) return false;
        if (mc.player.isShiftKeyDown()) return false;

        HitResult hit = mc.hitResult;
        if (hit == null || hit.getType() == HitResult.Type.MISS) {
            hit = mc.player.pick(5.0, 0.0f, false);
        }

        if (hit == null) return false;
        if (hit.getType() != HitResult.Type.BLOCK) return false;

        BlockHitResult blockHit = (BlockHitResult) hit;
        BlockState blockState = mc.level.getBlockState(blockHit.getBlockPos());
        Block block = blockState.getBlock();

        if (block instanceof AbstractChestBlock
            || block instanceof AbstractFurnaceBlock
            || block instanceof AnvilBlock
            || block instanceof BarrelBlock
            || block instanceof BlastFurnaceBlock
            || block instanceof DispenserBlock
            || block instanceof DoorBlock
            || block instanceof DropperBlock
            || block instanceof EnderChestBlock
            || block instanceof FurnaceBlock
            || block instanceof HopperBlock
            || block instanceof ShulkerBoxBlock
            || block instanceof SmithingTableBlock
            || block instanceof TrapDoorBlock
            || block instanceof TrappedChestBlock) {
            return true;
        }

        ItemStack mainHand = mc.player.getMainHandItem();
        if (mainHand.isEmpty()) return false;
        Item heldItem = mainHand.getItem();

        if (heldItem instanceof AxeItem) {
            if (axeWillInteract(blockState)) return true;
        }

        if (heldItem instanceof ShovelItem) {
            if (shovelWillInteract(blockState, blockHit)) return true;
        }

        return false;
    }

    private boolean axeWillInteract(BlockState state) {
        Block block = state.getBlock();
        if (AXE_STRIPPABLE_BLOCKS.contains(block)) return true;
        if (block instanceof WeatheringCopper) {
            return WeatheringCopper.getPrevious(state).isPresent();
        }
        return HoneycombItem.WAX_OFF_BY_BLOCK.get().containsKey(block);
    }

    private boolean shovelWillInteract(BlockState state, BlockHitResult hit) {
        if (mc.level == null) return false;
        if (hit.getDirection() == Direction.DOWN) return false;

        Block block = state.getBlock();
        BlockPos pos = hit.getBlockPos();

        if (SHOVEL_PATH_BLOCKS.contains(block) && mc.level.getBlockState(pos.above()).isAir()) {
            return true;
        }

        if (block instanceof CampfireBlock && state.hasProperty(CampfireBlock.LIT) && state.getValue(CampfireBlock.LIT)) {
            return true;
        }

        return false;
    }

    // ─── Item finding ────────────────────────────────────────────

    private boolean hasGappleInOffhand() {
        if (mc.player == null) return false;
        return isGapple(mc.player.getOffhandItem());
    }

    private boolean isGapple(ItemStack stack) {
        return stack.is(Items.ENCHANTED_GOLDEN_APPLE) || stack.is(Items.GOLDEN_APPLE);
    }

    private boolean hasWhitelistedFoodInOffhand() {
        if (mc.player == null) return false;
        ItemStack offhand = mc.player.getOffhandItem();
        if (offhand.isEmpty()) return false;
        return foodWhitelist.isSelected(offhand.getItem());
    }

    private int findGappleSlot() {
        if (mc.player == null) return -1;

        int selectedSlot = mc.player.getInventory().getSelectedSlot();
        if (selectedSlot >= 0 && selectedSlot < HOTBAR_SIZE) {
            ItemStack selectedStack = mc.player.getInventory().getItem(selectedSlot);
            if (isGapple(selectedStack) && !isSlotSwapLocked(selectedSlot)) {
                return selectedSlot;
            }
        }

        int slot = find(Items.ENCHANTED_GOLDEN_APPLE);
        if (slot == -1) slot = find(Items.GOLDEN_APPLE);
        return slot;
    }

    private int findBestFoodSlot() {
        if (mc.player == null) return -1;

        Inventory inventory = mc.player.getInventory();
        int bestSlot = -1;
        double bestSaturation = -1;
        int bestNutrition = -1;

        for (int i = 0; i < INV_SIZE; i++) {
            if (isSlotSwapLocked(i)) continue;
            ItemStack stack = inventory.getItem(i);
            if (stack.isEmpty()) continue;

            Item item = stack.getItem();
            if (!foodWhitelist.isSelected(item)) continue;

            FoodProperties food = item.components().get(DataComponents.FOOD);
            if (food == null) continue;

            double saturation = food.saturation();
            int nutrition = food.nutrition();

            if (saturation > bestSaturation || (saturation == bestSaturation && nutrition > bestNutrition)) {
                bestSaturation = saturation;
                bestNutrition = nutrition;
                bestSlot = i;
            }
        }

        return bestSlot;
    }

    private boolean isGapping() {
        if (mc.player == null) return false;
        if (!mc.options.keyUse.isDown() || !mc.player.isUsingItem()) return false;

        if (gapHand.get() == Hand.LEFT) {
            if (mc.player.getUsedItemHand() != InteractionHand.OFF_HAND) return false;
            return isGapple(mc.player.getOffhandItem()) && isToolItem(mc.player.getMainHandItem());
        }

        if (mc.player.getUsedItemHand() != InteractionHand.MAIN_HAND) return false;
        return isGapple(mc.player.getMainHandItem());
    }

    private boolean isToolItem(ItemStack stack) {
        if (stack.isEmpty()) return false;
        return stack.has(DataComponents.TOOL);
    }

    // ─── Lethal damage prediction ────────────────────────────────

    private boolean isLethalDamageIncoming() {
        if (mc.player == null) return false;

        double predicted = estimatePossibleDamage();
        if (predicted <= 0.0) return false;

        double currentHp = mc.player.getHealth() + mc.player.getAbsorptionAmount();
        return predicted + lethalBuffer.get() >= currentHp;
    }

    /**
     * Estimates the maximum possible incoming damage from all sources.
     * Crystal damage uses MAX (default) or SUM (when {@code lethalSum} is on, for Folia/2b2t double-pop).
     * Bed/melee/fall still use max — they don't cluster the way crystals do.
     */
    private double estimatePossibleDamage() {
        if (mc.player == null || mc.level == null) return 0.0;

        float maxDamage = 0f;

        // ── End crystal damage ──────────────────────────────────
        Vec3 playerPos = mc.player.position();
        AABB playerBox = mc.player.getBoundingBox();

        boolean sum = lethalSum.get();
        float crystalAccum = 0f;
        for (Entity entity : mc.level.getEntitiesOfClass(EndCrystal.class,
                mc.player.getBoundingBox().inflate(12.0))) {
            float crystalDmg = DamageUtil.crystalDamage(
                mc.player, playerPos, playerBox,
                entity.position(), DamageUtil.BLOCK_CHECK, false);
            if (sum) {
                crystalAccum += crystalDmg;
            } else if (crystalDmg > maxDamage) {
                maxDamage = crystalDmg;
            }
        }
        if (sum && crystalAccum > maxDamage) maxDamage = crystalAccum;

        // ── Bed damage (beds explode in the Nether and End) ─────
        if (mc.level.dimension() == Level.NETHER || mc.level.dimension() == Level.END) {
            BlockPos playerBlockPos = mc.player.blockPosition();
            int scanRange = 10;
            for (int x = -scanRange; x <= scanRange; x++) {
                for (int y = -scanRange; y <= scanRange; y++) {
                    for (int z = -scanRange; z <= scanRange; z++) {
                        BlockPos bp = playerBlockPos.offset(x, y, z);
                        BlockState state = mc.level.getBlockState(bp);
                        if (state.getBlock() instanceof BedBlock) {
                            Vec3 bedPos = Vec3.atCenterOf(bp);
                            float bedDmg = DamageUtil.bedDamage(
                                mc.player, playerPos, playerBox,
                                bedPos, DamageUtil.BLOCK_CHECK, false);
                            if (bedDmg > maxDamage) maxDamage = bedDmg;
                        }
                    }
                }
            }
        }

        // ── Melee damage from nearby players ────────────────────
        for (Entity entity : mc.level.getEntitiesOfClass(Player.class,
                mc.player.getBoundingBox().inflate(5.0))) {
            if (entity == mc.player) continue;
            if (!(entity instanceof Player player)) continue;
            if (RelationsConfig.get().isFriend(player)) continue;

            float meleeDmg = estimateAttackDamage(player, mc.player);
            if (meleeDmg > maxDamage) maxDamage = meleeDmg;
        }

        // ── Fall damage ─────────────────────────────────────────
        if (lethalIncludeFall.get()) {
            float fallDmg = estimateFallDamage();
            if (fallDmg > maxDamage) maxDamage = fallDmg;
        }

        return maxDamage;
    }

    // ─── Melee damage estimation ─────────────────────────────────

    /**
     * Estimates the damage an attacker would deal to a target with their current weapon.
     * Accounts for weapon base damage, enchantments (sharpness), attack charge, crits,
     * and the target's armor/resistance/protection reductions.
     */
    private float estimateAttackDamage(Player attacker, Entity target) {
        if (mc.level == null) return 0f;

        // Base attack damage from attribute (includes weapon modifiers)
        float baseDamage = (float) attacker.getAttributeValue(Attributes.ATTACK_DAMAGE);

        ItemStack weapon = attacker.getMainHandItem();

        // Enchantment bonus (sharpness)
        int sharpness = EnchantUtil.getLevel(weapon, Enchantments.SHARPNESS);
        float enchantBonus = sharpness > 0 ? 1f + 0.5f * (sharpness - 1) : 0f;

        // Attack charge (0.0 to 1.0)
        float charge = attacker.getAttackStrengthScale(0.5f);
        baseDamage *= 0.2f + charge * charge * 0.8f;
        enchantBonus *= charge;

        // Critical hit
        if (charge > 0.9f && attacker.fallDistance > 0f && !attacker.onGround()
                && !attacker.onClimbable() && !attacker.isInWater()
                && !attacker.hasEffect(MobEffects.BLINDNESS) && !attacker.isPassenger()) {
            baseDamage *= 1.5f;
        }

        float totalDamage = baseDamage + enchantBonus;

        // Apply target reductions (armor, resistance, protection)
        return DamageUtil.applyReductions(totalDamage, target,
            mc.level.damageSources().playerAttack(attacker), false);
    }

    // ─── Fall damage estimation ──────────────────────────────────

    /**
     * Estimates fall damage for the local player, accounting for:
     * - Current fall distance and height above ground
     * - Slow falling / levitation / flying status
     * - Jump boost effect
     * - Armor and feather falling reductions
     * - Landing in water
     */
    private float estimateFallDamage() {
        if (mc.player == null || mc.level == null) return 0f;
        if (mc.player.getAbilities().flying) return 0f;
        if (mc.player.hasEffect(MobEffects.SLOW_FALLING) || mc.player.hasEffect(MobEffects.LEVITATION)) return 0f;
        if (mc.player.fallDistance <= 3f) return 0f;

        // Calculate landing surface Y
        int surfaceY;
        BlockPos playerBlockPos = mc.player.blockPosition();
        int chunkLocalX = playerBlockPos.getX() & 15;
        int chunkLocalZ = playerBlockPos.getZ() & 15;
        int heightmapSurface = mc.level.getChunk(playerBlockPos)
            .getOrCreateHeightmapUnprimed(Heightmap.Types.MOTION_BLOCKING)
            .getFirstAvailable(chunkLocalX, chunkLocalZ);

        if (mc.player.getBlockY() >= heightmapSurface) {
            surfaceY = heightmapSurface;
        } else {
            // Below heightmap — raycast down to find landing block
            Vec3 start = mc.player.position();
            Vec3 end = new Vec3(mc.player.getX(), mc.level.getMinY(), mc.player.getZ());
            BlockHitResult raycast = mc.level.clip(new net.minecraft.world.level.ClipContext(
                start, end,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.WATER,
                mc.player));
            if (raycast.getType() == HitResult.Type.MISS) return 0f;
            surfaceY = raycast.getBlockPos().getY();
        }

        // Check if landing in water
        if (isAboveWater(mc.player)) return 0f;

        int fallHeight = (int) (mc.player.getY() - surfaceY + mc.player.fallDistance - 3.0);

        // Jump boost reduces effective fall distance
        MobEffectInstance jumpBoost = mc.player.getEffect(MobEffects.JUMP_BOOST);
        if (jumpBoost != null) fallHeight -= (jumpBoost.getAmplifier() + 1);

        if (fallHeight <= 0) return 0f;

        return DamageUtil.applyReductions(fallHeight, mc.player,
            mc.level.damageSources().fall(), false);
    }

    /**
     * Simple check: whether the player is directly above water (within a short vertical distance).
     */
    private boolean isAboveWater(Entity entity) {
        if (mc.level == null) return false;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(
            Mth.floor(entity.getX()),
            Mth.floor(entity.getY()),
            Mth.floor(entity.getZ()));
        // Check a few blocks below
        for (int i = 0; i < 8; i++) {
            BlockState state = mc.level.getBlockState(pos);
            if (!state.isAir() && !state.liquid()) return false;
            if (state.liquid()) return true;
            pos.move(Direction.DOWN);
        }
        return false;
    }

    // ─── Phase detection ─────────────────────────────────────────

    private boolean isPlayerPhased() {
        return getPhasedSolidBlock() != null;
    }

    private BlockPos getPhasedSolidBlock() {
        if (mc.player == null || mc.level == null) return null;

        AABB bb = mc.player.getBoundingBox().deflate(0.05, 0.0, 0.05);

        double sampleMinX = bb.minX + 0.05;
        double sampleMaxX = bb.maxX - 0.05;
        if (sampleMinX > sampleMaxX) {
            double mid = (bb.minX + bb.maxX) * 0.5;
            sampleMinX = mid;
            sampleMaxX = mid;
        }

        double sampleMinZ = bb.minZ + 0.05;
        double sampleMaxZ = bb.maxZ - 0.05;
        if (sampleMinZ > sampleMaxZ) {
            double mid = (bb.minZ + bb.maxZ) * 0.5;
            sampleMinZ = mid;
            sampleMaxZ = mid;
        }

        double sampleY = Math.min(bb.minY + 0.2, bb.maxY - 0.05);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        for (int xi = 0; xi < 3; xi++) {
            double xSample = Mth.lerp(xi / 2.0, sampleMinX, sampleMaxX);
            int blockX = Mth.floor(xSample);

            for (int zi = 0; zi < 3; zi++) {
                double zSample = Mth.lerp(zi / 2.0, sampleMinZ, sampleMaxZ);
                int blockZ = Mth.floor(zSample);

                int blockY = Mth.floor(sampleY);
                pos.set(blockX, blockY, blockZ);

                BlockState state = mc.level.getBlockState(pos);
                if (state.isAir()) continue;
                if (!state.getFluidState().isEmpty()) continue;

                VoxelShape shape = state.getCollisionShape(mc.level, pos);
                if (shape.isEmpty()) continue;

                double localX = xSample - blockX;
                double localY = sampleY - blockY;
                double localZ = zSample - blockZ;

                double epsilon = 1e-3;

                if (localX <= shape.min(Direction.Axis.X) + epsilon || localX >= shape.max(Direction.Axis.X) - epsilon) continue;
                if (localY <= shape.min(Direction.Axis.Y) + epsilon || localY >= shape.max(Direction.Axis.Y) - epsilon) continue;
                if (localZ <= shape.min(Direction.Axis.Z) + epsilon || localZ >= shape.max(Direction.Axis.Z) - epsilon) continue;

                return pos.immutable();
            }
        }

        return null;
    }

    private boolean isPhasedBlockDamageSafe(BlockPos blockPos) {
        double maxDamage = gapMaxBlockDamage.get();
        if (maxDamage >= 1.0) return true;
        double progress = getBlockDamageProgress(blockPos);
        return progress <= maxDamage;
    }

    private double getBlockDamageProgress(BlockPos blockPos) {
        // TODO: Integrate with BreakIndicators when available.
        return 0.0;
    }

    // ─── Offhand swap management ─────────────────────────────────

    private void rememberOffhandSwap(int slot, Item item) {
        if (mc.player == null) return;
        if (slot < 0 || slot >= INV_SIZE) return;
        if (item == Items.TOTEM_OF_UNDYING) return;
        if (isSlotSwapLocked(slot)) return;
        offhandSwapHistory.push(new OffhandSwapRecord(slot));
    }

    /**
     * True while another module owns a silent swap, or for a short grace
     * window after it ends. Used to keep AutoTotem from racing AutoCrystal's
     * offhand crystal swap or SilentMine's instant-rebreak tool swap.
     */
    private boolean inSilentSwapGrace() {
        return silentSwapGraceTicks > 0 || SwapManager.get().isSilentSwapActive();
    }

    private void ensureTotemInOffhand() {
        if (mc.player == null) return;

        // Silent swap leniency: if another module is mid-swap (e.g. AutoCrystal
        // OffhandSilent, SilentMine instant rebreak), do not race it.
        if (inSilentSwapGrace()) return;

        if (mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
            finalizeOffhandSwapHistory();
            return;
        }

        if (!offhandSwapHistory.isEmpty()) {
            restoreOffhandSwaps();
            return;
        }

        applyOffHand(Items.TOTEM_OF_UNDYING);
    }

    public boolean ensureOffhandTotem() {
        return ensureOffhandTotem(false, false);
    }

    private boolean ensureOffhandTotem(boolean bypassLocks, boolean minimizeMoves) {
        if (mc.player == null) return false;

        if (mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) return true;

        int totemSlot = find(Items.TOTEM_OF_UNDYING, bypassLocks);
        if (totemSlot == -1) return false;

        int selectedSlot = mc.player.getInventory().getSelectedSlot();
        ItemStack mainhandBefore = mc.player.getMainHandItem().copy();
        ItemStack sourceBefore = mc.player.getInventory().getItem(totemSlot).copy();

        if (!swapSlotIntoOffhand(totemSlot, Items.TOTEM_OF_UNDYING, bypassLocks)) return false;
        if (isHotbar(totemSlot)) markManagedHotbarSlot(totemSlot);
        restoreMainhandIfDisplaced(totemSlot, sourceBefore, selectedSlot, mainhandBefore);
        cleanupDonorIfMainhandParked(totemSlot, selectedSlot, mainhandBefore);

        if (isHotbar(totemSlot)) {
            if (!forceBackfillHotbarTotem(totemSlot, true)) {
                pendingHotbarBackfillSlot = totemSlot;
                pendingHotbarBackfillDelay = 1;
                pendingHotbarBackfillAttempts = 0;
            }

            if (!isInventoryScreenOpen()) {
                pendingMainhandRechamberDelay = Math.max(pendingMainhandRechamberDelay, 1);
                priorityMainhandTicks = Math.max(priorityMainhandTicks, 6);

                if (selectedSlot == totemSlot && mc.player.getInventory().getItem(selectedSlot).isEmpty()) {
                    restockSelectedSlotWithTotem(true);
                    pendingMainhandRechamberDelay = Math.max(pendingMainhandRechamberDelay, 1);
                    priorityMainhandTicks = Math.max(priorityMainhandTicks, 6);
                }
            }
        }

        int preferredMainhand = mainhandSlot.get() - 1;
        if (preferredMainhand >= 0 && preferredMainhand < HOTBAR_SIZE) {
            if (mc.player.getInventory().getSelectedSlot() == preferredMainhand
                && mc.player.getMainHandItem().isEmpty()
                && !isInventoryScreenOpen()) {
                restockSelectedSlotWithTotem(true);
                pendingMainhandRechamberDelay = Math.max(pendingMainhandRechamberDelay, 1);
                priorityMainhandTicks = Math.max(priorityMainhandTicks, 6);
            }
        }
        return true;
    }

    private void finalizeOffhandSwapHistory() {
        if (!offhandSwapHistory.isEmpty()
            && mc.player != null
            && mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
            offhandSwapHistory.clear();
        }
    }

    private void restoreOffhandSwaps() {
        if (mc.player == null) {
            offhandSwapHistory.clear();
            return;
        }

        while (!offhandSwapHistory.isEmpty()) {
            if (mc.player.getOffhandItem().isEmpty()) {
                offhandSwapHistory.pop();
                continue;
            }

            OffhandSwapRecord record = offhandSwapHistory.pop();
            if (record.slot < 0 || record.slot >= INV_SIZE) continue;

            if (isSlotSwapLocked(record.slot)) {
                offhandSwapHistory.push(record);
                break;
            }

            swapOffhandIntoSlot(record.slot);
        }

        if (!mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
            applyOffHand(Items.TOTEM_OF_UNDYING);
        }

        offhandSwapHistory.clear();
    }

    // ─── Gap failure handling ────────────────────────────────────

    private void handleGapFailure(String reason) {
        if (reason != null && debug.get() && debugSwapFailed.get()) info(reason);
        if (mc.player == null) return;
        if (!isGapping()) return;

        if (mc.player.isUsingItem()) mc.player.stopUsingItem();

        if (gapHand.get() == Hand.RIGHT) {
            if (previousRightHandSlot != -1) {
                mc.player.getInventory().setSelectedSlot(previousRightHandSlot);
                pendingRestoreSlot = previousRightHandSlot;
                previousRightHandSlot = -1;
            }
        } else {
            applyOffHand(Items.TOTEM_OF_UNDYING);
        }

        suppressOffhandTotem = false;
    }

    // ─── Offhand item placement ──────────────────────────────────

    private void applyOffHand(Item item) {
        ItemStack offHandStack = mc.player.getOffhandItem();
        if (offHandStack.getItem() == item) return;

        int itemSlot = find(item);
        if (itemSlot == -1) return;

        applyOffHand(itemSlot);
    }

    private void applyOffHand(int itemSlot) {
        if (itemSlot < 0) return;
        if (isSlotSwapLocked(itemSlot)) return;
        if (!hasCleanOffhandContext()) {
            cleanupCursor(itemSlot);
            if (!hasCleanOffhandContext()) return;
        }

        ItemStack offHandStack = mc.player.getOffhandItem();
        ItemStack itemStack = mc.player.getInventory().getItem(itemSlot);
        if (offHandStack.getItem() == itemStack.getItem()) return;

        boolean sourcedFromHotbar = isHotbar(itemSlot);

        if (swapSlotIntoOffhand(itemSlot, itemStack.getItem(), false)) {
            if (sourcedFromHotbar) {
                markManagedHotbarSlot(itemSlot);
                restockHotbarSlotIfEmpty(itemSlot, itemStack.getItem(), false, false);

                if (mc.player.getInventory().getSelectedSlot() == itemSlot
                    && mc.player.getInventory().getItem(itemSlot).isEmpty()
                    && !isInventoryScreenOpen()) {
                    restockSelectedSlotWithTotem(true);
                    pendingMainhandRechamberDelay = Math.max(pendingMainhandRechamberDelay, 1);
                    priorityMainhandTicks = Math.max(priorityMainhandTicks, 4);
                }
            }
            return;
        }

        // Fallback: force a vanilla hotbar/offhand swap packet.
        if (!mc.player.getOffhandItem().is(itemStack.getItem()) && sourcedFromHotbar && mc.getConnection() != null) {
            PacketLimits limits = PacketLimits.get();
            if (limits == null || !limits.offhandLimiter.canConsume()) return;
            int prevSel = mc.player.getInventory().getSelectedSlot();
            mc.player.getInventory().setSelectedSlot(itemSlot);
            mc.getConnection().send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN));
            mc.player.getInventory().setSelectedSlot(prevSel);
        }

        cleanupCursor(itemSlot);

        if (sourcedFromHotbar) {
            markManagedHotbarSlot(itemSlot);
            restockHotbarSlotIfEmpty(itemSlot, itemStack.getItem(), false, false);
        }
    }

    // ─── Mainhand item placement ─────────────────────────────────

    private void applyMainHand(Item item) {
        applyMainHand(item, false);
    }

    private void applyMainHandPriority(Item item) {
        applyMainHand(item, true);
    }

    private void applyMainHand(Item item, boolean bypassLocks) {
        if (isInventoryScreenOpen()) return;

        ItemStack mainHandStack = mc.player.getMainHandItem();
        if (mainHandStack.getItem() == item) return;

        // Prefer an existing copy in the hotbar
        for (int i = 0; i < HOTBAR_SIZE; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.getItem() == item) {
                applyMainHand(i, bypassLocks);
                return;
            }
        }

        int itemSlot = find(item);
        if (itemSlot != -1) applyMainHand(itemSlot, bypassLocks);
    }

    private void applyMainHand(int itemSlot) {
        applyMainHand(itemSlot, false);
    }

    private void applyMainHand(int itemSlot, boolean bypassLocks) {
        if (isInventoryScreenOpen()) return;
        if (itemSlot < 0) return;
        if (!bypassLocks && isSlotSwapLocked(itemSlot)) return;

        ItemStack sourceStack = mc.player.getInventory().getItem(itemSlot);
        if (sourceStack.isEmpty()) return;

        if (mc.player.getMainHandItem().getItem() == sourceStack.getItem()
            && mc.player.getInventory().getSelectedSlot() == itemSlot) {
            return;
        }

        // If the item is already in the hotbar, just select that slot
        if (itemSlot < HOTBAR_SIZE) {
            mc.player.getInventory().setSelectedSlot(itemSlot);
            return;
        }

        int targetSlot = mainhandSlot.get() - 1;
        ItemStack targetStack = mc.player.getInventory().getItem(targetSlot);

        if (targetStack.getItem() == sourceStack.getItem()) {
            mc.player.getInventory().setSelectedSlot(targetSlot);
            return;
        }

        // Try to reuse an empty hotbar slot; also avoid the preferred slot if it holds crystals.
        if (!targetStack.isEmpty() || targetStack.is(Items.END_CRYSTAL)) {
            for (int i = 0; i < HOTBAR_SIZE; i++) {
                ItemStack candidate = mc.player.getInventory().getItem(i);
                if (candidate.isEmpty() && !candidate.is(Items.END_CRYSTAL) && (bypassLocks || !isSlotSwapLocked(i))) {
                    targetSlot = i;
                    break;
                }
            }
        }

        // Never displace end crystals from any hotbar slot.
        if (mc.player.getInventory().getItem(targetSlot).is(Items.END_CRYSTAL)) return;

        if (!bypassLocks && isSlotSwapLocked(targetSlot)) return;

        if (!swapSlotIntoHotbar(itemSlot, targetSlot, sourceStack.getItem(), bypassLocks)) return;
        mc.player.getInventory().setSelectedSlot(targetSlot);
    }

    // ─── Inventory swap helpers ──────────────────────────────────

    private boolean hasCleanOffhandContext() {
        if (mc.player == null || mc.gameMode == null) return false;
        if (!(mc.player.containerMenu instanceof InventoryMenu handler)) return false;
        return handler.getCarried().isEmpty();
    }

    private boolean canUseSwapPackets() {
        if (mc.player == null || mc.gameMode == null) return false;
        if (!(mc.player.containerMenu instanceof InventoryMenu handler)) return false;
        if (!handler.getCarried().isEmpty()) return false;
        // Don't touch the inventory while SwapManager has an active silent swap
        // (e.g. AutoCrystal mid-place). Conflicting container clicks cause desync kicks.
        if (SwapManager.get().isSilentSwapActive()) return false;
        return true;
    }

    private boolean swapSlotIntoOffhand(int itemSlot, Item expectedItem, boolean bypassLocks) {
        if (!canUseSwapPackets()) return false;
        if (itemSlot < 0 || itemSlot >= INV_SIZE) return false;
        if (!bypassLocks && isSlotSwapLocked(itemSlot)) return false;

        int handlerSlot = invToContainer(itemSlot);
        if (handlerSlot == -1) return false;

        InventoryMenu handler = (InventoryMenu) mc.player.containerMenu;

        // Fast path: single SWAP click to move stack into offhand.
        mc.gameMode.handleInventoryMouseClick(handler.containerId, handlerSlot, OFFHAND_SWAP_BUTTON, ClickType.SWAP, mc.player);

        if (mc.player.getOffhandItem().is(expectedItem) && handler.getCarried().isEmpty()) return true;

        // Fallback: cursor-based three-click flow.
        if (!handler.getCarried().isEmpty()) {
            cleanupCursor(itemSlot);
            if (!handler.getCarried().isEmpty()) {
                int empty = findFirstEmptyMainInventorySlot(true);
                if (empty == -1) return false;
                int emptyId = invToContainer(empty);
                if (emptyId == -1 || emptyId >= handler.slots.size()) return false;
                mc.gameMode.handleInventoryMouseClick(handler.containerId, emptyId, 0, ClickType.PICKUP, mc.player);
                if (!handler.getCarried().isEmpty()) return false;
            }
        }

        mc.gameMode.handleInventoryMouseClick(handler.containerId, handlerSlot, 0, ClickType.PICKUP, mc.player);
        mc.gameMode.handleInventoryMouseClick(handler.containerId, OFFHAND_CONTAINER, 0, ClickType.PICKUP, mc.player);
        mc.gameMode.handleInventoryMouseClick(handler.containerId, handlerSlot, 0, ClickType.PICKUP, mc.player);

        return mc.player.getOffhandItem().is(expectedItem) && handler.getCarried().isEmpty();
    }

    private boolean swapOffhandIntoSlot(int targetSlot) {
        if (!canUseSwapPackets()) return false;
        if (targetSlot < 0 || targetSlot >= INV_SIZE) return false;

        int handlerSlot = invToContainer(targetSlot);
        if (handlerSlot == -1) return false;

        InventoryMenu handler = (InventoryMenu) mc.player.containerMenu;
        mc.gameMode.handleInventoryMouseClick(handler.containerId, handlerSlot, OFFHAND_SWAP_BUTTON, ClickType.SWAP, mc.player);

        return true;
    }

    private boolean swapSlotIntoHotbar(int sourceSlot, int hotbarSlot, Item expectedItem, boolean bypassLocks) {
        if (!canUseSwapPackets()) return false;
        if (!isHotbar(hotbarSlot)) return false;
        if (sourceSlot < 0 || sourceSlot >= INV_SIZE) return false;
        if (!bypassLocks && isSlotSwapLocked(hotbarSlot)) return false;

        int handlerSlot = invToContainer(sourceSlot);
        if (handlerSlot == -1) return false;

        InventoryMenu handler = (InventoryMenu) mc.player.containerMenu;
        mc.gameMode.handleInventoryMouseClick(handler.containerId, handlerSlot, hotbarSlot, ClickType.SWAP, mc.player);

        if (expectedItem == null) return true;
        return mc.player.getInventory().getItem(hotbarSlot).is(expectedItem);
    }

    private boolean moveTotemIntoHotbarPreservingHeldItem(int totemSlot, int hotbarSlot, boolean bypassLocks) {
        if (mc.player == null || mc.gameMode == null) return false;
        if (!(mc.player.containerMenu instanceof InventoryMenu handler)) return false;
        if (!handler.getCarried().isEmpty()) return false;
        if (!isHotbar(hotbarSlot)) return false;
        if (!bypassLocks && isSlotSwapLocked(hotbarSlot)) return false;

        int emptySlot = findFirstEmptyMainInventorySlot(bypassLocks);
        if (emptySlot == -1) return false;

        int totemId = invToContainer(totemSlot);
        int targetId = invToContainer(hotbarSlot);
        int emptyId = invToContainer(emptySlot);
        if (totemId == -1 || targetId == -1 || emptyId == -1) return false;

        mc.gameMode.handleInventoryMouseClick(handler.containerId, totemId, 0, ClickType.PICKUP, mc.player);
        mc.gameMode.handleInventoryMouseClick(handler.containerId, targetId, 0, ClickType.PICKUP, mc.player);

        if (!handler.getCarried().isEmpty()) {
            mc.gameMode.handleInventoryMouseClick(handler.containerId, emptyId, 0, ClickType.PICKUP, mc.player);
        }

        return mc.player.getInventory().getItem(hotbarSlot).is(Items.TOTEM_OF_UNDYING) && handler.getCarried().isEmpty();
    }

    private void cleanupCursor(int preferredSlot) {
        if (!(mc.player != null && mc.gameMode != null && mc.player.containerMenu instanceof InventoryMenu handler)) return;
        ItemStack cursor = handler.getCarried();
        if (cursor.isEmpty()) return;

        int slotId = invToContainer(preferredSlot);
        if (slotId == -1) slotId = invToContainer(mc.player.getInventory().getSelectedSlot());
        if (slotId == -1) return;
        if (slotId >= handler.slots.size()) return;

        Slot target = handler.getSlot(slotId);
        if (target.hasItem()) {
            int empty = findFirstEmptyMainInventorySlot(true);
            if (empty == -1) return;
            int emptyId = invToContainer(empty);
            if (emptyId == -1 || emptyId >= handler.slots.size()) return;
            target = handler.getSlot(emptyId);
            if (target.hasItem()) return;
            slotId = emptyId;
        }

        mc.gameMode.handleInventoryMouseClick(handler.containerId, slotId, 0, ClickType.PICKUP, mc.player);
    }

    private void restoreMainhandIfDisplaced(int sourceSlot, ItemStack sourceBefore, int mainhandSlot, ItemStack mainhandBefore) {
        if (mc.player == null || mc.gameMode == null) return;
        if (!(mc.player.containerMenu instanceof InventoryMenu handler)) return;
        if (mainhandBefore.isEmpty()) return;

        ItemStack sourceNow = mc.player.getInventory().getItem(sourceSlot);
        ItemStack mainNow = mc.player.getInventory().getItem(mainhandSlot);

        boolean mainhandLost = !ItemStack.isSameItem(mainNow, mainhandBefore);
        boolean mainhandParkedInSource = ItemStack.isSameItem(sourceNow, mainhandBefore) && !ItemStack.isSameItem(sourceBefore, mainhandBefore);

        if (!mainhandParkedInSource && !mainhandLost) return;

        int srcId = invToContainer(sourceSlot);
        int mainId = invToContainer(mainhandSlot);
        if (srcId == -1 || mainId == -1) return;

        mc.gameMode.handleInventoryMouseClick(handler.containerId, srcId, 0, ClickType.PICKUP, mc.player);
        mc.gameMode.handleInventoryMouseClick(handler.containerId, mainId, 0, ClickType.PICKUP, mc.player);
        if (!handler.getCarried().isEmpty()) {
            mc.gameMode.handleInventoryMouseClick(handler.containerId, srcId, 0, ClickType.PICKUP, mc.player);
        }
    }

    private void cleanupDonorIfMainhandParked(int donorSlot, int mainhandSlot, ItemStack mainhandBefore) {
        if (mc.player == null || mc.gameMode == null) return;
        if (!(mc.player.containerMenu instanceof InventoryMenu handler)) return;
        if (mainhandBefore.isEmpty()) return;

        ItemStack donor = mc.player.getInventory().getItem(donorSlot);
        ItemStack mainNow = mc.player.getInventory().getItem(mainhandSlot);

        if (donor.isEmpty()) return;
        if (!ItemStack.isSameItem(donor, mainhandBefore)) return;

        if (ItemStack.isSameItem(mainNow, mainhandBefore)) {
            int emptySlot = findFirstEmptyMainInventorySlot(false);
            if (emptySlot == -1) return;

            int donorId = invToContainer(donorSlot);
            int emptyId = invToContainer(emptySlot);
            if (donorId == -1 || emptyId == -1) return;

            mc.gameMode.handleInventoryMouseClick(handler.containerId, donorId, 0, ClickType.PICKUP, mc.player);
            mc.gameMode.handleInventoryMouseClick(handler.containerId, emptyId, 0, ClickType.PICKUP, mc.player);
            if (!handler.getCarried().isEmpty()) {
                mc.gameMode.handleInventoryMouseClick(handler.containerId, donorId, 0, ClickType.PICKUP, mc.player);
            }
        }
    }

    // ─── Item finding ────────────────────────────────────────────

    private int find(Item item) {
        return find(item, false);
    }

    private int find(Item item, boolean bypassLocks) {
        int selectedHotbarSlot = mc.player.getInventory().getSelectedSlot();
        for (int i = 0; i < HOTBAR_SIZE; i++) {
            if (i == selectedHotbarSlot) continue;
            if (!bypassLocks && isSlotSwapLocked(i)) continue;

            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.getItem() == item) return i;
        }

        int mainInvSlot = findInMainInventory(item, bypassLocks);
        if (mainInvSlot != -1) return mainInvSlot;

        ItemStack mainHandStack = mc.player.getMainHandItem();
        if (mainHandStack.getItem() == item && !isSlotSwapLocked(mc.player.getInventory().getSelectedSlot())) {
            return mc.player.getInventory().getSelectedSlot();
        }

        return -1;
    }

    private int findInMainInventory(Item item, boolean bypassLocks) {
        for (int i = HOTBAR_SIZE; i < INV_SIZE; i++) {
            if (!bypassLocks && isSlotSwapLocked(i)) continue;
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.getItem() == item) return i;
        }
        return -1;
    }

    private int countTotems() {
        if (mc.player == null) return 0;

        int count = 0;
        for (int i = 0; i < INV_SIZE; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.is(Items.TOTEM_OF_UNDYING)) count += stack.getCount();
        }

        ItemStack offhand = mc.player.getOffhandItem();
        if (offhand.is(Items.TOTEM_OF_UNDYING)) count += offhand.getCount();

        return count;
    }

    private int findFirstEmptyMainInventorySlot(boolean bypassLocks) {
        if (mc.player == null) return -1;
        for (int i = HOTBAR_SIZE; i < INV_SIZE; i++) {
            if (!mc.player.getInventory().getItem(i).isEmpty()) continue;
            if (!bypassLocks && isSlotSwapLocked(i)) continue;
            return i;
        }
        return -1;
    }

    // ─── Hotbar management ───────────────────────────────────────

    private void markManagedHotbarSlot(int slot) {
        if (!isHotbar(slot)) return;
        managedHotbarTotem[slot] = true;
    }

    private void detectAndBackfillLostHotbarTotems() {
        if (mc.player == null) return;
        for (int i = 0; i < HOTBAR_SIZE; i++) {
            if (!managedHotbarTotem[i]) continue;
            ItemStack stack = mc.player.getInventory().getItem(i);
            // If another module (e.g. AutoCrystal) placed a crystal here, stop managing this slot.
            if (stack.is(Items.END_CRYSTAL)) {
                managedHotbarTotem[i] = false;
                lastHotbarTotem[i] = false;
                continue;
            }
            boolean hasTotemNow = stack.is(Items.TOTEM_OF_UNDYING);
            if (lastHotbarTotem[i] && !hasTotemNow) {
                if (!forceBackfillHotbarTotem(i, true)) {
                    pendingHotbarBackfillSlot = i;
                    pendingHotbarBackfillDelay = 1;
                    pendingHotbarBackfillAttempts = 0;
                }
            }
        }
    }

    private void snapshotHotbarTotems() {
        if (mc.player == null) {
            for (int i = 0; i < lastHotbarTotem.length; i++) lastHotbarTotem[i] = false;
            return;
        }
        for (int i = 0; i < HOTBAR_SIZE; i++) {
            if (!managedHotbarTotem[i]) {
                lastHotbarTotem[i] = false;
                continue;
            }
            lastHotbarTotem[i] = mc.player.getInventory().getItem(i).is(Items.TOTEM_OF_UNDYING);
        }
    }

    private boolean restockSelectedSlotWithTotem(boolean bypassLocks) {
        if (mc.player == null) return false;
        if (isInventoryScreenOpen()) return false;

        int targetSlot = mc.player.getInventory().getSelectedSlot();
        if (targetSlot < 0 || targetSlot >= HOTBAR_SIZE) return false;
        if (mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) return true;
        // Don't displace end crystals from the selected slot.
        if (mc.player.getMainHandItem().is(Items.END_CRYSTAL)) return false;
        if (!bypassLocks && isSlotSwapLocked(targetSlot)) return false;

        int totemSlot = find(Items.TOTEM_OF_UNDYING);
        if (totemSlot == -1) return false;

        if (totemSlot == targetSlot) return true;

        if (isHotbar(totemSlot) && (bypassLocks || !isSlotSwapLocked(totemSlot))) {
            mc.player.getInventory().setSelectedSlot(totemSlot);
            return true;
        }

        if (moveTotemIntoHotbarPreservingHeldItem(totemSlot, targetSlot, bypassLocks)) {
            mc.player.getInventory().setSelectedSlot(targetSlot);
            return true;
        }

        return false;
    }

    private void restockHotbarSlotIfEmpty(int hotbarSlot, Item item, boolean bypassLocks, boolean minimizeMoves) {
        if (mc.player == null) return;
        if (!isHotbar(hotbarSlot)) return;
        if (!mc.player.getOffhandItem().is(item)) return;
        if (!mc.player.getInventory().getItem(hotbarSlot).isEmpty()) return;
        if (!bypassLocks && isSlotSwapLocked(hotbarSlot)) return;

        int refillSlot = findInMainInventory(item, bypassLocks);
        if (refillSlot == -1) return;

        int preferredMainhandSlot = Mth.clamp(mainhandSlot.get() - 1, 0, HOTBAR_SIZE - 1);
        boolean slotIsMainhand = hotbarSlot == preferredMainhandSlot;

        if (minimizeMoves && !slotIsMainhand) return;

        swapSlotIntoHotbar(refillSlot, hotbarSlot, item, bypassLocks);
    }

    private boolean forceBackfillHotbarTotem(int hotbarSlot, boolean bypassLocks) {
        if (mc.player == null) return false;
        if (!isHotbar(hotbarSlot)) return false;
        if (!bypassLocks && isSlotSwapLocked(hotbarSlot)) return false;
        ItemStack current = mc.player.getInventory().getItem(hotbarSlot);
        if (current.is(Items.TOTEM_OF_UNDYING)) return true;
        // Don't displace end crystals — another module may be using this slot.
        if (current.is(Items.END_CRYSTAL)) {
            managedHotbarTotem[hotbarSlot] = false;
            return false;
        }

        int refillSlot = findInMainInventory(Items.TOTEM_OF_UNDYING, bypassLocks);
        if (refillSlot == -1) return false;

        markManagedHotbarSlot(hotbarSlot);

        if (swapSlotIntoHotbar(refillSlot, hotbarSlot, Items.TOTEM_OF_UNDYING, bypassLocks)) return true;

        // Fallback: cursor-based flows.
        if (!(mc.player.containerMenu instanceof InventoryMenu handler)) return false;

        int hotbarId = invToContainer(hotbarSlot);
        int sourceId = invToContainer(refillSlot);
        if (sourceId == -1 || hotbarId == -1) return false;

        ItemStack cursorStack = handler.getCarried();

        if (!cursorStack.isEmpty() && cursorStack.is(Items.TOTEM_OF_UNDYING)) {
            mc.gameMode.handleInventoryMouseClick(handler.containerId, hotbarId, 0, ClickType.PICKUP, mc.player);

            if (!handler.getCarried().isEmpty()) {
                int emptySlot = findFirstEmptyMainInventorySlot(bypassLocks);
                int emptyId = invToContainer(emptySlot);
                if (emptySlot != -1 && emptyId != -1) {
                    mc.gameMode.handleInventoryMouseClick(handler.containerId, emptyId, 0, ClickType.PICKUP, mc.player);
                }
            }

            return mc.player.getInventory().getItem(hotbarSlot).is(Items.TOTEM_OF_UNDYING) && handler.getCarried().isEmpty();
        }

        if (!cursorStack.isEmpty()) {
            mc.gameMode.handleInventoryMouseClick(handler.containerId, sourceId, 0, ClickType.PICKUP, mc.player);
            cursorStack = handler.getCarried();

            if (cursorStack.isEmpty() || !cursorStack.is(Items.TOTEM_OF_UNDYING)) {
                pendingHotbarBackfillSlot = hotbarSlot;
                pendingHotbarBackfillDelay = 1;
                pendingHotbarBackfillAttempts = 0;
                return false;
            }

            mc.gameMode.handleInventoryMouseClick(handler.containerId, hotbarId, 0, ClickType.PICKUP, mc.player);
            if (!handler.getCarried().isEmpty()) {
                mc.gameMode.handleInventoryMouseClick(handler.containerId, sourceId, 0, ClickType.PICKUP, mc.player);
            }

            return mc.player.getInventory().getItem(hotbarSlot).is(Items.TOTEM_OF_UNDYING) && handler.getCarried().isEmpty();
        }

        // Cursor is clean: pull from main inventory.
        mc.gameMode.handleInventoryMouseClick(handler.containerId, sourceId, 0, ClickType.PICKUP, mc.player);
        mc.gameMode.handleInventoryMouseClick(handler.containerId, hotbarId, 0, ClickType.PICKUP, mc.player);
        if (!handler.getCarried().isEmpty()) {
            mc.gameMode.handleInventoryMouseClick(handler.containerId, sourceId, 0, ClickType.PICKUP, mc.player);
        }
        if (mc.player.getInventory().getItem(hotbarSlot).is(Items.TOTEM_OF_UNDYING) && handler.getCarried().isEmpty()) return true;

        if (placeMainInvTotemIntoHotbarAggressive(refillSlot, hotbarSlot, bypassLocks)) return true;

        pendingHotbarBackfillSlot = hotbarSlot;
        pendingHotbarBackfillDelay = 1;
        pendingHotbarBackfillAttempts = 0;
        return false;
    }

    private boolean placeMainInvTotemIntoHotbarAggressive(int refillSlot, int hotbarSlot, boolean bypassLocks) {
        if (!(mc.player.containerMenu instanceof InventoryMenu handler)) return false;
        int sourceId = invToContainer(refillSlot);
        int hotbarId = invToContainer(hotbarSlot);
        if (sourceId == -1 || hotbarId == -1) return false;

        ItemStack cursor = handler.getCarried();

        if (!cursor.isEmpty() && !cursor.is(Items.TOTEM_OF_UNDYING)) {
            int empty = findFirstEmptyMainInventorySlot(true);
            int emptyId = invToContainer(empty);
            if (empty != -1 && emptyId != -1) {
                mc.gameMode.handleInventoryMouseClick(handler.containerId, emptyId, 0, ClickType.PICKUP, mc.player);
            }
        }

        if (!handler.getCarried().isEmpty() && !handler.getCarried().is(Items.TOTEM_OF_UNDYING)) {
            mc.gameMode.handleInventoryMouseClick(handler.containerId, sourceId, 0, ClickType.PICKUP, mc.player);
        }

        if (!handler.getCarried().is(Items.TOTEM_OF_UNDYING)) {
            mc.gameMode.handleInventoryMouseClick(handler.containerId, sourceId, 0, ClickType.PICKUP, mc.player);
        }

        mc.gameMode.handleInventoryMouseClick(handler.containerId, hotbarId, 0, ClickType.PICKUP, mc.player);

        if (!handler.getCarried().isEmpty()) {
            mc.gameMode.handleInventoryMouseClick(handler.containerId, sourceId, 0, ClickType.PICKUP, mc.player);
            if (!handler.getCarried().isEmpty()) {
                int empty = findFirstEmptyMainInventorySlot(true);
                int emptyId = invToContainer(empty);
                if (empty != -1 && emptyId != -1) {
                    mc.gameMode.handleInventoryMouseClick(handler.containerId, emptyId, 0, ClickType.PICKUP, mc.player);
                }
            }
        }

        return mc.player.getInventory().getItem(hotbarSlot).is(Items.TOTEM_OF_UNDYING) && handler.getCarried().isEmpty();
    }

    // ─── Mainhand rechamber ──────────────────────────────────────

    private void ensureMainHandRechamberIfNeeded() {
        if (mc.player == null) return;
        if (!lastTickMainHandTotem) return;
        if (lastTickSelectedSlot == -1) return;
        if (mc.player.getInventory().getSelectedSlot() != lastTickSelectedSlot) return;
        if (mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) return;

        priorityMainhandTicks = Math.max(priorityMainhandTicks, 6);
        pendingMainhandRechamberDelay = Math.max(pendingMainhandRechamberDelay, 1);
    }

    // ─── State caching ──────────────────────────────────────────

    private void cacheHandStacks() {
        if (mc.player == null) {
            lastMainHandStack = ItemStack.EMPTY;
            lastOffHandStack = ItemStack.EMPTY;
            lastTickMainHandTotem = false;
            lastTickSelectedSlot = -1;
            return;
        }

        // Never snapshot while SwapManager is spoofing the inventory or selected
        // slot — the cached values would describe SilentMine's pickaxe / temp
        // layout instead of the real state, and downstream pop handling and
        // rechamber logic would misfire after the swap reverts.
        if (SwapManager.get().isSilentSwapActive()) return;

        lastMainHandStack = mc.player.getMainHandItem().copy();
        lastOffHandStack = mc.player.getOffhandItem().copy();
        lastTickMainHandTotem = mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING);
        lastTickSelectedSlot = mc.player.getInventory().getSelectedSlot();

        // Refresh netty-thread snapshots used by the raw fast-pop path.
        snapshotOffhandTotem = mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
        boolean invMenu = mc.player.containerMenu instanceof InventoryMenu;
        snapshotInventoryMenuOpen = invMenu && !SwapManager.get().isSilentSwapActive();
        snapshotContainerId = mc.player.containerMenu != null ? mc.player.containerMenu.containerId : 0;
        snapshotTotemContainerSlot = invMenu ? findTotemSourceContainerSlot() : -1;
    }

    // ─── Utility methods ─────────────────────────────────────────

    private boolean isUseKeyPressed() {
        if (mc == null || mc.options == null) return false;
        return mc.options.keyUse.isDown();
    }

    private boolean isInventoryScreenOpen() {
        if (mc == null) return false;
        return mc.screen instanceof AbstractContainerScreen<?>;
    }

    private boolean isSlotSwapLocked(int slot) {
        if (slot < 0) return false;
        SwapManager swap = SwapManager.get();
        if (swap == null) return false;

        boolean locked = swap.isSlotLocked(slot);
        if (overrideSlotLockForFood) locked = false;
        if (locked && shouldOverrideSlotLock()) {
            if (debug.get() && debugSwapFailed.get()) info("Overriding slot lock for slot %d because neither hand holds a totem.", slot);
            return false;
        }

        return locked;
    }

    private boolean shouldOverrideSlotLock() {
        if (mc.player == null) return false;
        boolean mainHandHasTotem = mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING);
        boolean offHandHasTotem = mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
        return !mainHandHasTotem && !offHandHasTotem;
    }

    private static boolean isHotbar(int slot) {
        return slot >= 0 && slot < HOTBAR_SIZE;
    }

    /**
     * Converts a player inventory slot index to the corresponding container slot ID
     * in the player's inventory menu.
     * Hotbar 0-8 → container 36-44
     * Main 9-35 → container 9-35
     * Offhand 40 → container 45
     */
    private static int invToContainer(int invSlot) {
        if (invSlot >= 0 && invSlot <= 8) return invSlot + 36;
        if (invSlot >= 9 && invSlot <= 35) return invSlot;
        if (invSlot == 40) return 45;
        return invSlot;
    }

    private void info(String message, Object... args) {
        if (mc.player != null) {
            String formatted = args.length > 0 ? String.format(message, args) : message;
            mc.player.displayClientMessage(Component.literal("[AutoTotem] " + formatted), false);
        }
    }

    // ─── Inner types ─────────────────────────────────────────────

    private static final class OffhandSwapRecord {
        final int slot;

        private OffhandSwapRecord(int slot) {
            this.slot = slot;
        }
    }
}
