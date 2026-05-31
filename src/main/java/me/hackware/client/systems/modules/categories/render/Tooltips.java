package me.hackware.client.systems.modules.categories.render;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.GameJoinEvent;
import me.hackware.api.event.impl.network.GameLeftEvent;
import me.hackware.api.event.impl.render.ItemStackTooltipEvent;
import me.hackware.api.event.impl.render.TooltipDataEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.api.util.ByteCountDataOutput;
import me.hackware.api.util.EChestMemory;
import me.hackware.api.util.tooltip.ContainerTooltipComponent;
import me.hackware.api.util.tooltip.FoodNutritionTooltipLine;
import me.hackware.api.util.tooltip.InlineEffectIconsTooltipLine;
import me.hackware.api.util.tooltip.BannerTooltipComponent;
import me.hackware.api.util.tooltip.MapTooltipComponent;
import me.hackware.api.util.tooltip.SaturationTooltipLine;
import me.hackware.api.util.tooltip.StatusEffectTooltipLine;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.ViaTweaks;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.BannerItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BundleItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.OminousBottleAmplifier;
import net.minecraft.world.item.component.SuspiciousStewEffects;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;
import net.minecraft.world.item.consume_effects.ConsumeEffect;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class Tooltips extends Module {

    public enum DisplayWhen { KEYBIND, ALWAYS }
    public enum TooltipPosition { INSIDE, ABOVE, BELOW }
    public enum StatusEffectIconPosition { BEFORE, AFTER, INLINE }

    // General
    public final EnumSetting<DisplayWhen> displayWhen = addSettings(new EnumSetting<>("Previews", "When to display previews", DisplayWhen.ALWAYS));
    public final KeybindSetting previewKeybind = addSettings(new KeybindSetting("Preview Keybind", "The bind for keybind mode", GLFW.GLFW_KEY_LEFT_ALT).visible(() -> displayWhen.get() == DisplayWhen.KEYBIND));
    public final KeybindSetting lockKey = addSettings(new KeybindSetting("Lock Previews", "Locks the current preview tooltip in place so you can inspect it", GLFW.GLFW_KEY_TAB));

    // Advanced
    public final SettingGroup advanced = addSettings(new SettingGroup("Advanced", "Advanced tooltip options").toggleable());
    public final BooleanSetting componentCount = advanced.addSettings(new BooleanSetting("Component Count", "Shows the advanced tooltip component count line", true));
    public final BooleanSetting componentSize = advanced.addSettings(new BooleanSetting("Component Size", "Displays an item's NBT size in bytes in the tooltip", true));
    public final BooleanSetting viaVersion = advanced.addSettings(new BooleanSetting("Via Version", "Shows the Minecraft version a Via-rewritten item was added", true));
    public final BooleanSetting resourceId = advanced.addSettings(new BooleanSetting("Resource Identifier", "Shows the item's registry identifier line (minecraft:example)", true));
    public final BooleanSetting ignoreHiddenFlags = advanced.addSettings(new BooleanSetting("Show Hidden", "Shows tooltip data even when hide flags attempt to hide it", true));

    // Banners
    public final SettingGroup sgBanners = addSettings(new SettingGroup("Banners", "Preview banner patterns").toggleable().defaultValue(true));
    public final EnumSetting<TooltipPosition> bannersTooltipPosition = sgBanners.addSettings(new EnumSetting<>("Position", "Where to display banner previews relative to the tooltip", TooltipPosition.BELOW));
    public final NumberSetting<Double> bannersScale = sgBanners.addSettings(new NumberSetting<>("Scale", "Scales the banner preview", 1.0).min(0.25).max(2.0).step(0.01));

    // Bundles
    public final SettingGroup bundles = addSettings(new SettingGroup("Bundles", "Preview bundle contents").toggleable().defaultValue(true));
    public final BooleanSetting bundleColored = bundles.addSettings(new BooleanSetting("Colors", "Matches the tooltip preview background to the bundle's color", true));
    public final BooleanSetting bundleCapacity = bundles.addSettings(new BooleanSetting("Capacity", "Displays the bundle's used and total capacity", true));
    public final EnumSetting<TooltipPosition> bundleTooltipPosition = bundles.addSettings(new EnumSetting<>("Position", "Where to display bundle previews relative to the tooltip", TooltipPosition.BELOW));

    // Ender Chest
    public final SettingGroup enderchest = addSettings(new SettingGroup("Ender Chest", "Preview ender chest contents").toggleable().defaultValue(true));
    public final BooleanSetting echestSave = enderchest.addSettings(new BooleanSetting("Save", "Save the last known ender chest contents to disk so previews persist between launches", true));
    public final ColorSetting echestColor = enderchest.addSettings(new ColorSetting("Color", "Background color for the ender chest preview window", 0x122436));
    public final EnumSetting<TooltipPosition> echestTooltipPosition = enderchest.addSettings(new EnumSetting<>("Position", "Where to display ender chest previews relative to the tooltip", TooltipPosition.BELOW));

    // Maps
    public final SettingGroup maps = addSettings(new SettingGroup("Maps", "Preview map contents").toggleable().defaultValue(true));
    public final EnumSetting<TooltipPosition> mapsTooltipPosition = maps.addSettings(new EnumSetting<>("Position", "Where to display map previews relative to the tooltip", TooltipPosition.BELOW));
    public final NumberSetting<Double> mapsScale = maps.addSettings(new NumberSetting<>("Scale", "The scale of the map preview", 1.0).min(0.25).max(2.0).step(0.01));

    // Shulkers
    public final SettingGroup shulkers = addSettings(new SettingGroup("Shulkers", "Preview shulker box contents").toggleable().defaultValue(true));
    public final BooleanSetting shulkerTooltipColored = shulkers.addSettings(new BooleanSetting("Colors", "Matches the tooltip preview background to the shulker's color", true));
    public final EnumSetting<TooltipPosition> shulkerTooltipPosition = shulkers.addSettings(new EnumSetting<>("Position", "Where to display shulker previews relative to the tooltip", TooltipPosition.BELOW));

    // Status Effects
    public final SettingGroup statusEffects = addSettings(new SettingGroup("Status Effects", "Status effect details on food and stew tooltips").toggleable().defaultValue(true));
    public final BooleanSetting statusEffectIcons = statusEffects.addSettings(new BooleanSetting("Show Icons", "Prefixes each effect entry with its potion HUD icon", true));
    public final EnumSetting<StatusEffectIconPosition> statusEffectIconPosition = statusEffects.addSettings(new EnumSetting<>("Icon Position", "Controls where the potion icons render relative to the text entries", StatusEffectIconPosition.BEFORE).visible(() -> statusEffectIcons.get()));

    // Other
    public final SettingGroup other = addSettings(new SettingGroup("Other", "Miscellaneous tooltip previews"));
    public final BooleanSetting hungerIcons = other.addSettings(new BooleanSetting("Food", "Shows hunger shank icons on food item tooltips", true));
    public final BooleanSetting saturationIcons = other.addSettings(new BooleanSetting("Saturation", "Shows saturation icons below hunger shanks on food item tooltips", true));
    // public final BooleanSetting entitiesInBuckets = sgOther.addSettings(new BooleanSetting("Entities in Buckets", "Shows entities in buckets when hovering over it in an inventory", true));
    // public final BooleanSetting beehive = sgOther.addSettings(new BooleanSetting("Beehive", "Displays information about a beehive or bee nest", true));

    // ─── Pending custom tooltip components (filled during ItemStackTooltipEvent, consumed in GuiGraphicsMixin) ───
    public static List<net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent> sPendingEffectComponents = new ArrayList<>();
    public static int sPendingInsertIndex = -1;
    /** Index where the INSIDE map preview should be inserted (between map details and advanced lines). */
    public static int sMapComponentInsertIndex = -1;

    /** Tracks the last synced advanced-tooltips state so we know which side changed. */
    private boolean lastKnownAdvanced;
    /** Tracks the echestSave setting so we detect changes and forward to EChestMemory. */
    private boolean lastEchestSave;

    // ─── Tooltip lock state (managed here, read by AbstractContainerScreenMixin) ───
    private boolean tooltipLocked;
    private ItemStack lockedStack = ItemStack.EMPTY;
    private int lockedMouseX, lockedMouseY;
    private boolean lockedFixedY; // true if lockedMouseY is an absolute Y, not a cursor position
    private final java.util.List<LockedTooltipLayer> tooltipLayers = new java.util.ArrayList<>();

    public Tooltips() {
        super("Tooltips", "Displays more useful tooltips for certain items", Category.RENDER);
        lastKnownAdvanced = advanced.get();
        lastEchestSave = echestSave.get();
        EChestMemory.setSaveToDisk(lastEchestSave);
    }

    @Override
    public void onEnable() {
        // Seed from MC's current state when the module is first enabled
        Minecraft mc = Minecraft.getInstance();
        if (mc.options != null) {
            boolean mcState = mc.options.advancedItemTooltips;
            advanced.setValue(mcState);
            lastKnownAdvanced = mcState;
        }

        // Sync save-to-disk state and load ender chest contents if enabled
        lastEchestSave = echestSave.get();
        EChestMemory.setSaveToDisk(lastEchestSave);
        if (lastEchestSave) EChestMemory.ensureDiskCacheLoaded();
    }

    @Override
    public void onDisable() {
        EChestMemory.onGameLeft();
        unlockTooltip();
    }

    // ═══════════════════════════════════════════════════════════════
    // Event handlers
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(TickEvent event) {
        syncAdvancedTooltips();

        // Auto-unlock when lock key is released
        if (!isLockKeyHeld() && tooltipLocked) unlockTooltip();

        // Forward echestSave setting changes to EChestMemory
        boolean currentEchestSave = echestSave.get();
        if (currentEchestSave != lastEchestSave) {
            lastEchestSave = currentEchestSave;
            EChestMemory.setSaveToDisk(currentEchestSave);
        }

        // Poll for ender chest screen to capture contents
        if (enderchest.get()) EChestMemory.tick();
    }

    @SubscribeEvent
    private void onGameLeft(GameLeftEvent event) {
        EChestMemory.onGameLeft();
    }

    @SubscribeEvent
    private void onGameJoin(GameJoinEvent event) {
        if (enderchest.get() && echestSave.get()) EChestMemory.ensureDiskCacheLoaded();
    }

    @SubscribeEvent
    private void onTooltip(ItemStackTooltipEvent event) {
        // Unknown ender chest contents message
        if (event.itemStack().getItem() == Items.ENDER_CHEST && enderchest.get() && isPressed() && !EChestMemory.isKnown()) {
            event.appendEnd(Component.literal("Unknown ender chest inventory.").withStyle(ChatFormatting.DARK_RED));
        }

        boolean advancedEnabled = isAdvancedTooltipsEnabled();
        boolean showComponentCount = componentCount.get();
        boolean showResourceId = resourceId.get();

        // Remove vanilla container item listing when our shulker preview is active
        if (previewShulkers() && isShulker(event.itemStack().getItem()) && hasItems(event.itemStack())) {
            removeContainerContentLines(event.list());
        }

        // Remove vanilla banner pattern lines when banner preview is active
        if (previewBanners() && isBanner(event.itemStack())) {
            removeBannerPatternLines(event.list());
        }

        // Status effect details on food and stew items
        if (statusEffects.get()) {
            addStatusEffectLines(event);
        }

        // Bundle capacity line (e.g. "27/64")
        if (bundles.get() && bundleCapacity.get() && isBundle(event.itemStack())) {
            BundleContents contents = event.itemStack().get(DataComponents.BUNDLE_CONTENTS);
            if (contents != null) {
                insertBundleCapacityLine(event.list(), contents);
            }
        }

        // Byte size (only when advanced tooltips are active)
        if (componentSize.get() && advancedEnabled) {
            try {
                int bytes = calculateByteSize(event.itemStack());
                if (bytes > 0) {
                    String viaLabel = viaVersion.get() ? ViaTweaks.getViaVersionLabel(event.itemStack()) : null;
                    boolean appended = false;
                    if (showComponentCount) appended = appendBytesToComponentLine(event, bytes, viaLabel);
                    if (!appended) event.appendEnd(createByteSizeText(bytes, viaLabel));
                }
            } catch (Exception ignored) {
                // Silently skip — don't break the tooltip
            }
        }
        else if (viaVersion.get() && advancedEnabled) {
            // Component-size disabled but Via label still wanted —
            // emit it on its own line so the user still sees the version.
            String label = ViaTweaks.getViaVersionLabel(event.itemStack());
            if (label != null) {
                event.appendEnd(Component.literal("via " + label).withStyle(ChatFormatting.DARK_GRAY));
            }
        }

        // Selectively hide advanced tooltip lines the user turned off
        if (advancedEnabled) {
            if (!showComponentCount) removeComponentCountLine(event.list());
            if (!showResourceId) removeResourceIdentifierLine(event.itemStack(), event.list());
        }

        // Compute insertion index for INSIDE map preview (between map details and advanced lines)
        sMapComponentInsertIndex = -1;
        if (previewMaps() && event.itemStack().is(Items.FILLED_MAP)) {
            sMapComponentInsertIndex = findEffectInsertionPoint(event.list());
        }
    }

    @SubscribeEvent
    private void onTooltipData(TooltipDataEvent event) {
        // Shulker box preview
        if (previewShulkers() && hasItems(event.itemStack)) {
            ItemStack[] items = extractContainerItems(event.itemStack);
            int color = shulkerTooltipColored.get() ? getShulkerColor(event.itemStack) : DEFAULT_SHULKER_COLOR;
            ContainerTooltipComponent.Position pos = convertPosition(shulkerTooltipPosition.get());
            event.tooltipData = new ContainerTooltipComponent(items, color, pos);
        }
        // Bundle preview
        else if (previewBundles() && isBundle(event.itemStack) && hasBundleContents(event.itemStack)) {
            BundleContents contents = event.itemStack.get(DataComponents.BUNDLE_CONTENTS);
            if (contents != null && !contents.isEmpty()) {
                ItemStack[] items = extractBundleItems(contents);
                int[] grid = calculateBundleGrid(contents.size());
                int color = bundleColored.get() ? getBundleColor(event.itemStack) : DEFAULT_BUNDLE_COLOR;
                ContainerTooltipComponent.Position pos = convertPosition(bundleTooltipPosition.get());
                event.tooltipData = new ContainerTooltipComponent(items, color, grid[0], grid[1], pos, true);
            }
        }
        // Ender chest preview
        else if (event.itemStack.getItem() == Items.ENDER_CHEST && previewEChest()) {
            ItemStack[] items = new ItemStack[27];
            for (int i = 0; i < items.length; i++) {
                ItemStack stack = EChestMemory.ITEMS.get(i);
                items[i] = stack == null ? ItemStack.EMPTY : stack;
            }
            // Convert RGB 0xRRGGBB to ARGB 0xFFRRGGBB
            int color = echestColor.get() | 0xFF000000;
            ContainerTooltipComponent.Position pos = convertPosition(echestTooltipPosition.get());
            event.tooltipData = new ContainerTooltipComponent(items, color, pos);
        }
        // Filled map preview
        else if (previewMaps() && event.itemStack.is(Items.FILLED_MAP)) {
            MapTooltipComponent.Position pos = convertMapPosition(mapsTooltipPosition.get());
            event.tooltipData = new MapTooltipComponent(event.itemStack, mapsScale.get(), pos);
        }
        // Banner preview
        else if (previewBanners() && isBanner(event.itemStack)) {
            BannerTooltipComponent.Position pos = convertBannerPosition(bannersTooltipPosition.get());
            event.tooltipData = new BannerTooltipComponent(event.itemStack, bannersScale.get(), pos);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    // Preview visibility helpers
    // ═══════════════════════════════════════════════════════════════

    private static ContainerTooltipComponent.Position convertPosition(TooltipPosition pos) {
        return switch (pos) {
            case INSIDE -> ContainerTooltipComponent.Position.INSIDE;
            case ABOVE -> ContainerTooltipComponent.Position.ABOVE;
            case BELOW -> ContainerTooltipComponent.Position.BELOW;
        };
    }

    /** Removes vanilla container content text lines (item names and "and X more..."). */
    private void removeContainerContentLines(List<Component> tooltip) {
        tooltip.removeIf(line -> {
            ComponentContents contents = line.getContents();
            if (contents instanceof TranslatableContents tc) {
                String key = tc.getKey();
                return "item.container.item_count".equals(key) || "item.container.more_items".equals(key);
            }
            return false;
        });
    }

    private boolean isPressed() {
        if (tooltipLocked) return true;
        if (displayWhen.get() == DisplayWhen.ALWAYS) return true;
        Minecraft mc = Minecraft.getInstance();
        if (mc.getWindow() == null || !previewKeybind.isBound()) return false;
        return previewKeybind.isDown(mc.getWindow().handle());
    }

    // ─── Tooltip lock API (used by AbstractContainerScreenMixin) ───

    public boolean isLockKeyHeld() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getWindow() == null || !lockKey.isBound()) return false;
        return lockKey.isDown(mc.getWindow().handle());
    }
    public boolean isTooltipLocked() { return tooltipLocked; }
    public ItemStack getLockedStack() { return lockedStack; }
    public int getLockedMouseX() { return lockedMouseX; }
    public int getLockedMouseY() { return lockedMouseY; }
    public boolean isLockedFixedY() { return lockedFixedY; }
    public java.util.List<LockedTooltipLayer> getTooltipLayers() { return java.util.Collections.unmodifiableList(tooltipLayers); }

    public void lockTooltip(ItemStack stack, int mouseX, int mouseY) {
        this.tooltipLocked = true;
        this.lockedStack = stack.copy();
        this.lockedMouseX = mouseX;
        this.lockedMouseY = mouseY;
        this.lockedFixedY = false;
    }

    /** Pushes the current locked tooltip onto the layer stack and sets a new locked item. */
    public void pushTooltipLayer(ItemStack newStack, int mouseX, int mouseY, boolean fixedY, int clickedSlotIndex) {
        if (!lockedStack.isEmpty()) {
            tooltipLayers.add(new LockedTooltipLayer(lockedStack, lockedMouseX, lockedMouseY, lockedFixedY, clickedSlotIndex));
        }
        this.lockedStack = newStack.copy();
        this.lockedMouseX = mouseX;
        this.lockedMouseY = mouseY;
        this.lockedFixedY = fixedY;
    }

    /** Replaces the topmost locked tooltip without adding a new layer (sibling swap). */
    public void replaceTopmostStack(ItemStack newStack, int mouseX, int mouseY, boolean fixedY) {
        this.lockedStack = newStack.copy();
        this.lockedMouseX = mouseX;
        this.lockedMouseY = mouseY;
        this.lockedFixedY = fixedY;
    }

    public void unlockTooltip() {
        this.tooltipLocked = false;
        this.lockedStack = ItemStack.EMPTY;
        this.lockedFixedY = false;
        this.tooltipLayers.clear();
        ContainerTooltipComponent.clearLockState();
    }

    /** A frozen tooltip layer in the stack (background layers rendered behind the current locked tooltip). */
    public static class LockedTooltipLayer {
        public final ItemStack stack;
        public final int mouseX, mouseY;
        public final boolean fixedY;
        public final int clickedSlotIndex;

        public LockedTooltipLayer(ItemStack stack, int mouseX, int mouseY, boolean fixedY, int clickedSlotIndex) {
            this.stack = stack.copy();
            this.mouseX = mouseX;
            this.mouseY = mouseY;
            this.fixedY = fixedY;
            this.clickedSlotIndex = clickedSlotIndex;
        }
    }

    private boolean previewShulkers() {
        return isPressed() && shulkers.get();
    }

    /** Returns true if the given item would produce a container preview (shulker with items, bundle with contents, or known ender chest). */
    public boolean hasContainerPreview(ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (shulkers.get() && hasItems(stack)) return true;
        if (bundles.get() && isBundle(stack) && hasBundleContents(stack)) return true;
        if (enderchest.get() && stack.getItem() == Items.ENDER_CHEST && EChestMemory.isKnown()) return true;
        return false;
    }

    private boolean previewBundles() {
        return isPressed() && bundles.get();
    }

    private boolean previewMaps() {
        return isPressed() && maps.get();
    }

    private boolean previewBanners() {
        return isPressed() && sgBanners.get();
    }

    /** Checks whether the given item stack is a banner. */
    public static boolean isBanner(ItemStack stack) {
        return stack.getItem() instanceof BannerItem;
    }

    private static MapTooltipComponent.Position convertMapPosition(TooltipPosition pos) {
        return switch (pos) {
            case INSIDE -> MapTooltipComponent.Position.INSIDE;
            case ABOVE -> MapTooltipComponent.Position.ABOVE;
            case BELOW -> MapTooltipComponent.Position.BELOW;
        };
    }

    private static BannerTooltipComponent.Position convertBannerPosition(TooltipPosition pos) {
        return switch (pos) {
            case INSIDE -> BannerTooltipComponent.Position.INSIDE;
            case ABOVE -> BannerTooltipComponent.Position.ABOVE;
            case BELOW -> BannerTooltipComponent.Position.BELOW;
        };
    }

    /** Removes vanilla banner pattern description lines from the tooltip. */
    private void removeBannerPatternLines(List<Component> tooltip) {
        tooltip.removeIf(line -> {
            ComponentContents contents = line.getContents();
            if (contents instanceof TranslatableContents tc) {
                String key = tc.getKey();
                return key.startsWith("block.minecraft.banner.") || key.startsWith("item.minecraft.banner.");
            }
            return false;
        });
    }

    private boolean previewEChest() {
        if (!isPressed() || !enderchest.get()) return false;
        // Try loading disk cache if needed
        if (echestSave.get() && !EChestMemory.isKnown()) {
            EChestMemory.ensureDiskCacheLoaded();
        }
        return EChestMemory.isKnown();
    }

    // ═══════════════════════════════════════════════════════════════
    // Container item utilities
    // ═══════════════════════════════════════════════════════════════

    /** Checks whether the given item is any variant of shulker box. */
    public static boolean isShulker(Item item) {
        return item == Items.SHULKER_BOX
            || item == Items.WHITE_SHULKER_BOX || item == Items.ORANGE_SHULKER_BOX
            || item == Items.MAGENTA_SHULKER_BOX || item == Items.LIGHT_BLUE_SHULKER_BOX
            || item == Items.YELLOW_SHULKER_BOX || item == Items.LIME_SHULKER_BOX
            || item == Items.PINK_SHULKER_BOX || item == Items.GRAY_SHULKER_BOX
            || item == Items.LIGHT_GRAY_SHULKER_BOX || item == Items.CYAN_SHULKER_BOX
            || item == Items.PURPLE_SHULKER_BOX || item == Items.BLUE_SHULKER_BOX
            || item == Items.BROWN_SHULKER_BOX || item == Items.GREEN_SHULKER_BOX
            || item == Items.RED_SHULKER_BOX || item == Items.BLACK_SHULKER_BOX;
    }

    /** Returns true if the stack contains container items (e.g. shulker box contents). */
    private static boolean hasItems(ItemStack stack) {
        if (!isShulker(stack.getItem())) return false;
        ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
        return contents != null && contents.nonEmptyStream().findAny().isPresent();
    }

    /** Extracts items from a container item stack into an array. */
    private static ItemStack[] extractContainerItems(ItemStack containerStack) {
        ItemStack[] items = new ItemStack[27];
        java.util.Arrays.fill(items, ItemStack.EMPTY);

        ItemContainerContents contents = containerStack.get(DataComponents.CONTAINER);
        if (contents != null) {
            net.minecraft.core.NonNullList<ItemStack> list = net.minecraft.core.NonNullList.withSize(27, ItemStack.EMPTY);
            contents.copyInto(list);
            for (int i = 0; i < Math.min(list.size(), items.length); i++) {
                items[i] = list.get(i);
            }
        }

        return items;
    }

    /** The default purple tint used for undyed shulker boxes (matches vanilla shulker entity color). */
    private static final int DEFAULT_SHULKER_COLOR = 0xFF976797;

    /** The default brown tint used for undyed bundles. */
    private static final int DEFAULT_BUNDLE_COLOR = 0xFF754b3c;

    // ═══════════════════════════════════════════════════════════════
    // Bundle item utilities
    // ═══════════════════════════════════════════════════════════════

    /** Checks whether the given item stack is any variant of bundle. */
    public static boolean isBundle(ItemStack stack) {
        return stack.getItem() instanceof BundleItem;
    }

    /** Returns true if the bundle has any contents. */
    private static boolean hasBundleContents(ItemStack stack) {
        BundleContents contents = stack.get(DataComponents.BUNDLE_CONTENTS);
        return contents != null && !contents.isEmpty();
    }

    /** Extracts items from a bundle into an array sized for the grid. */
    private static ItemStack[] extractBundleItems(BundleContents contents) {
        List<ItemStack> list = new ArrayList<>();
        for (ItemStack item : contents.items()) {
            if (item != null && !item.isEmpty()) {
                list.add(item.copy());
            }
        }
        int[] grid = calculateBundleGrid(list.size());
        int slotCount = grid[0] * grid[1];
        ItemStack[] items = new ItemStack[slotCount];
        java.util.Arrays.fill(items, ItemStack.EMPTY);
        for (int i = 0; i < Math.min(list.size(), slotCount); i++) {
            items[i] = list.get(i);
        }
        return items;
    }

    /** Calculates [columns, rows] for a bundle grid based on item count. */
    private static int[] calculateBundleGrid(int itemCount) {
        int columns = Math.min(Math.max(itemCount, 1), 8);
        int rows = (int) Math.ceil(Math.max(1, itemCount) / (double) columns);
        rows = Math.max(1, Math.min(8, rows));
        return new int[] { columns, rows };
    }

    /**
     * Resolves the ARGB tint color for a bundle item.
     * Each bundle variant is a distinct item, so we check against the colored variants.
     */
    private static int getBundleColor(ItemStack bundleStack) {
        Item item = bundleStack.getItem();
        for (DyeColor dye : DyeColor.values()) {
            if (item == BundleItem.getByColor(dye)) {
                return dye.getTextureDiffuseColor() | 0xFF000000;
            }
        }
        return DEFAULT_BUNDLE_COLOR;
    }

    /**
     * Inserts a bundle capacity line (e.g. "27/64") above the resource identifier line,
     * or above the component count line, or at the end of the tooltip.
     */
    private void insertBundleCapacityLine(List<Component> tooltip, BundleContents contents) {
        org.apache.commons.lang3.math.Fraction weight = contents.weight();
        int used = Math.round(weight.floatValue() * 64);
        int max = 64;
        Component capacityLine = Component.literal(used + "/" + max).withStyle(ChatFormatting.GRAY);

        // Try to insert above the resource identifier line
        for (int i = tooltip.size() - 1; i >= 0; i--) {
            if (isResourceIdLine(tooltip.get(i))) {
                tooltip.add(i, capacityLine);
                return;
            }
        }
        // Fall back: above the component count line
        for (int i = tooltip.size() - 1; i >= 0; i--) {
            if (isComponentCountLine(tooltip.get(i))) {
                tooltip.add(i, capacityLine);
                return;
            }
        }
        // Last resort: append at end
        tooltip.add(capacityLine);
    }

    /** Checks if the given component is a resource identifier line (gray plain text matching a registry ID pattern). */
    private static boolean isResourceIdLine(Component text) {
        String str = text.getString();
        return str.contains(":") && !str.contains(" ");
    }

    /**
     * Resolves the ARGB tint color for a shulker box item.
     * Returns the default shulker purple for undyed boxes.
     */
    private static int getShulkerColor(ItemStack shulkerItem) {
        Item item = shulkerItem.getItem();
        if (item instanceof BlockItem blockItem && blockItem.getBlock() instanceof ShulkerBoxBlock shulkerBlock) {
            DyeColor dyeColor = shulkerBlock.getColor();
            if (dyeColor != null) {
                return dyeColor.getTextureDiffuseColor() | 0xFF000000;
            }
        }
        return DEFAULT_SHULKER_COLOR;
    }

    // ═══════════════════════════════════════════════════════════════
    // Status effect utilities
    // ═══════════════════════════════════════════════════════════════

    private record EffectEntry(MobEffectInstance effect, float probability) {}

    /**
     * Adds enhanced status effect lines to the tooltip, replacing vanilla's
     * default effect lines for food items and suspicious stew.
     * <p>
     * When icons are enabled, plain-text placeholder lines are inserted into
     * the tooltip (so the tooltip is sized correctly), and matching custom
     * {@link StatusEffectTooltipLine} / {@link FoodNutritionTooltipLine}
     * components are stashed in {@link #sPendingEffectComponents} for injection
     * by {@code GuiGraphicsMixin}.
     */
    private void addStatusEffectLines(ItemStackTooltipEvent event) {
        ItemStack stack = event.itemStack();
        List<EffectEntry> effects = collectStatusEffects(stack);

        // Reset pending state
        sPendingEffectComponents.clear();
        sPendingInsertIndex = -1;

        boolean hasFood = hungerIcons.get() && stack.getItem().components().get(DataComponents.FOOD) != null;
        boolean hasEffects = !effects.isEmpty();
        if (!hasEffects && !hasFood) return;

        List<Component> tooltip = event.list();
        Minecraft mc = Minecraft.getInstance();

        // Find and remove vanilla effect lines, tracking insertion point
        int insertIndex = -1;
        for (int i = tooltip.size() - 1; i >= 0; i--) {
            if (isVanillaEffectLine(tooltip.get(i))) {
                insertIndex = i;
                tooltip.remove(i);
            }
        }

        // If no vanilla lines were found (e.g. hidden by HIDE_ADDITIONAL_TOOLTIP), pick a good spot
        if (insertIndex == -1) {
            insertIndex = findEffectInsertionPoint(tooltip);
        }

        // Determine icon mode
        boolean showIcons = statusEffectIcons.get();
        boolean inlineMode = showIcons && statusEffectIconPosition.get() == StatusEffectIconPosition.INLINE;
        StatusEffectTooltipLine.IconPosition iconPos = StatusEffectTooltipLine.IconPosition.NONE;
        if (showIcons && !inlineMode) {
            iconPos = switch (statusEffectIconPosition.get()) {
                case BEFORE -> StatusEffectTooltipLine.IconPosition.BEFORE;
                case AFTER -> StatusEffectTooltipLine.IconPosition.AFTER;
                default -> StatusEffectTooltipLine.IconPosition.NONE;
            };
        }

        List<net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent> pending = new ArrayList<>();
        int placeholderCount = 0;

        // Food nutrition line (hunger shanks)
        if (hasFood) {
            FoodProperties food = stack.get(DataComponents.FOOD);
            if (food != null && food.nutrition() > 0) {
                pending.add(new FoodNutritionTooltipLine(food.nutrition()));
                tooltip.add(insertIndex + placeholderCount, Component.empty());
                placeholderCount++;

                // Saturation line (separate row below hunger)
                if (saturationIcons.get()) {
                    pending.add(new SaturationTooltipLine(food.nutrition(), food.saturation()));
                    tooltip.add(insertIndex + placeholderCount, Component.empty());
                    placeholderCount++;
                }
            }
        }

        // Status effect lines
        if (inlineMode && hasEffects) {
            // Inline mode: all effect icons on a single row, no text
            List<MobEffectInstance> instances = effects.stream()
                .map(EffectEntry::effect).collect(java.util.stream.Collectors.toList());
            pending.add(new InlineEffectIconsTooltipLine(instances));
            tooltip.add(insertIndex + placeholderCount, Component.empty());
            placeholderCount++;
        } else {
            for (EffectEntry entry : effects) {
                StatusEffectTooltipLine effectLine = new StatusEffectTooltipLine(
                    entry.effect, entry.probability, iconPos, mc.font);
                pending.add(effectLine);
                tooltip.add(insertIndex + placeholderCount, Component.empty());
                placeholderCount++;
            }
        }

        // Stash custom components for GuiGraphicsMixin to inject
        if (!pending.isEmpty()) {
            sPendingEffectComponents = pending;
            sPendingInsertIndex = insertIndex;
        }
    }

    /** Collects all status effects from the given item stack. */
    private List<EffectEntry> collectStatusEffects(ItemStack stack) {
        List<EffectEntry> effects = new ArrayList<>();

        // Consumable effects (food items: golden apple, pufferfish, etc.)
        Consumable consumable = stack.get(DataComponents.CONSUMABLE);
        if (consumable != null) {
            for (ConsumeEffect consumeEffect : consumable.onConsumeEffects()) {
                if (consumeEffect instanceof ApplyStatusEffectsConsumeEffect apply) {
                    for (MobEffectInstance inst : apply.effects()) {
                        effects.add(new EffectEntry(inst, apply.probability()));
                    }
                }
            }
        }

        // Potion contents (potions, splash potions, lingering potions, tipped arrows)
        PotionContents potionContents = stack.get(DataComponents.POTION_CONTENTS);
        if (potionContents != null) {
            for (MobEffectInstance inst : potionContents.getAllEffects()) {
                effects.add(new EffectEntry(inst, 1.0f));
            }
        }

        // Ominous bottle (Bad Omen with amplifier from OMINOUS_BOTTLE_AMPLIFIER component)
        OminousBottleAmplifier ominous = stack.get(DataComponents.OMINOUS_BOTTLE_AMPLIFIER);
        if (ominous != null) {
            effects.add(new EffectEntry(
                new MobEffectInstance(net.minecraft.world.effect.MobEffects.BAD_OMEN,
                    OminousBottleAmplifier.EFFECT_DURATION, ominous.value(), false, false, true),
                1.0f));
        }

        // Suspicious stew effects (always reveal actual durations)
        SuspiciousStewEffects stewEffects = stack.get(DataComponents.SUSPICIOUS_STEW_EFFECTS);
        if (stewEffects != null) {
            for (SuspiciousStewEffects.Entry entry : stewEffects.effects()) {
                effects.add(new EffectEntry(
                    new MobEffectInstance(entry.effect(), entry.duration()), 1.0f));
            }
        }

        return effects;
    }

    /** Checks if a tooltip line is a vanilla status effect description. */
    private static boolean isVanillaEffectLine(Component line) {
        return containsEffectTranslation(line);
    }

    /** Recursively checks if a component tree contains effect-related translation keys. */
    private static boolean containsEffectTranslation(Component component) {
        ComponentContents contents = component.getContents();
        if (contents instanceof TranslatableContents tc) {
            String key = tc.getKey();
            if (key.startsWith("effect.") || key.equals("potion.withDuration") || key.equals("potion.withAmplifier")) {
                return true;
            }
            for (Object arg : tc.getArgs()) {
                if (arg instanceof Component argComp && containsEffectTranslation(argComp)) {
                    return true;
                }
            }
        }
        for (Component sibling : component.getSiblings()) {
            if (containsEffectTranslation(sibling)) return true;
        }
        return false;
    }

    /** Finds the best tooltip index to insert effect lines when vanilla didn't add any. */
    private int findEffectInsertionPoint(List<Component> tooltip) {
        // Walk backward, skipping advanced metadata lines (resource ID, component count)
        int insertBefore = tooltip.size();
        for (int i = tooltip.size() - 1; i >= 0; i--) {
            Component line = tooltip.get(i);
            if (isResourceIdLine(line) || isComponentCountLine(line)) {
                insertBefore = i;
            } else {
                break;
            }
        }
        return insertBefore;
    }

    // ═══════════════════════════════════════════════════════════════
    // Advanced tooltips ↔ Minecraft F3+H sync
    // ═══════════════════════════════════════════════════════════════

    /**
     * Keeps our "Advanced" toggle and Minecraft's F3+H state in sync.
     * Whichever side changed since the last tick wins.
     */
    private void syncAdvancedTooltips() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options == null) return;

        boolean ourState = advanced.get();
        boolean mcState = mc.options.advancedItemTooltips;

        if (ourState != lastKnownAdvanced) {
            // Our setting was toggled — push to MC
            mc.options.advancedItemTooltips = ourState;
            lastKnownAdvanced = ourState;
        } else if (mcState != lastKnownAdvanced) {
            // MC side changed (e.g. F3+H) — pull into our setting
            advanced.setValue(mcState);
            lastKnownAdvanced = mcState;
        }
    }

    private boolean isAdvancedTooltipsEnabled() {
        Minecraft mc = Minecraft.getInstance();
        return mc.options != null && mc.options.advancedItemTooltips;
    }

    // ═══════════════════════════════════════════════════════════════
    // Byte-size calculation
    // ═══════════════════════════════════════════════════════════════

    private int calculateByteSize(ItemStack stack) throws IOException {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return 0;

        RegistryOps<Tag> ops = mc.player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        Tag encoded = ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
        if (!(encoded instanceof CompoundTag compound)) return 0;

        return measureBytes(() -> NbtIo.write(compound, ByteCountDataOutput.INSTANCE));
    }

    private int measureBytes(IORunnable writer) throws IOException {
        ByteCountDataOutput.INSTANCE.reset();
        try {
            writer.run();
            return ByteCountDataOutput.INSTANCE.getCount();
        } finally {
            ByteCountDataOutput.INSTANCE.reset();
        }
    }

    @FunctionalInterface
    private interface IORunnable {
        void run() throws IOException;
    }

    // ═══════════════════════════════════════════════════════════════
    // Byte-size formatting & tooltip insertion
    // ═══════════════════════════════════════════════════════════════

    private String formatByteCount(int bytes) {
        return bytes >= 1024
            ? String.format("%.2f kb", bytes / 1024f)
            : String.format("%d bytes", bytes);
    }

    /**
     * Tries to append the byte count to the existing "item.components" line.
     * Returns {@code true} if it found and modified that line.
     */
    private boolean appendBytesToComponentLine(ItemStackTooltipEvent event, int bytes, String viaLabel) {
        List<Component> tooltip = event.list();
        for (int i = tooltip.size() - 1; i >= 0; i--) {
            Component text = tooltip.get(i);
            if (isComponentCountLine(text)) {
                MutableComponent updated = text.copy();
                updated.append(Component.literal(" " + formatByteCount(bytes))
                    .withStyle(ChatFormatting.DARK_GRAY));
                if (viaLabel != null) {
                    updated.append(Component.literal(" via " + viaLabel)
                        .withStyle(ChatFormatting.DARK_GRAY));
                }
                event.set(i, updated);
                return true;
            }
        }
        return false;
    }

    private Component createByteSizeText(int bytes, String viaLabel) {
        MutableComponent c = Component.literal(formatByteCount(bytes)).withStyle(ChatFormatting.GRAY);
        if (viaLabel != null) {
            c.append(Component.literal(" via " + viaLabel).withStyle(ChatFormatting.DARK_GRAY));
        }
        return c;
    }

    // ═══════════════════════════════════════════════════════════════
    // Advanced line removal helpers
    // ═══════════════════════════════════════════════════════════════

    /** Remove the "X components" line added by vanilla advanced tooltips. */
    private void removeComponentCountLine(List<Component> tooltip) {
        for (int i = tooltip.size() - 1; i >= 0; i--) {
            if (isComponentCountLine(tooltip.get(i))) {
                tooltip.remove(i);
                return;
            }
        }
    }

    private static boolean isComponentCountLine(Component text) {
        if (text == null) return false;
        ComponentContents contents = text.getContents();
        return contents instanceof TranslatableContents tc
            && "item.components".equals(tc.getKey());
    }

    /** Remove the resource identifier line (e.g. "minecraft:diamond_sword"). */
    private void removeResourceIdentifierLine(ItemStack stack, List<Component> tooltip) {
        if (stack.isEmpty() || tooltip.isEmpty()) return;
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        for (int i = tooltip.size() - 1; i >= 0; i--) {
            if (tooltip.get(i).getString().equals(id)) {
                tooltip.remove(i);
                return;
            }
        }
    }
}
