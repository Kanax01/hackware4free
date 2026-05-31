package me.hackware.client.systems.modules.categories.render;

import com.mojang.serialization.DataResult;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.state.MapRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.util.Mth;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3x2fStack;

import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class Thumbnails extends Module {

    private static Thumbnails INSTANCE;

    public static @Nullable Thumbnails get() {
        return INSTANCE;
    }

    public enum DisplayIcon { None, First, Most }
    public enum CapacityMode { Never, Partial, Always }

    public final SettingGroup shulkersEnabled = addSettings(new SettingGroup("Shulkers", "Enables shulker thumbnails.").toggleable());
    public final EnumSetting<DisplayIcon> displayIcon = shulkersEnabled.addSettings(new EnumSetting<>("Display Icon", "Selects which stack becomes the thumbnail overlay.", DisplayIcon.Most));
    public final EnumSetting<CapacityMode> showCapacity = shulkersEnabled.addSettings(new EnumSetting<>("Show Capacity", "Controls when the capacity bar renders.", CapacityMode.Partial));
    public final ColorSetting capacityColor = shulkersEnabled.addSettings(new ColorSetting("Capacity Color", "Color used for the shulker thumbnail fill bar.", 0x5555FF).visible(() -> showCapacity.get() != CapacityMode.Never));
    public final NumberSetting<Double> iconScale = shulkersEnabled.addSettings(new NumberSetting<>("Icon Scale", "Scales the thumbnail icon. Values above 1.5 act as pixel sizes; smaller values use the legacy ratio.", 12.0).min(0.25).max(24.0));
    public final NumberSetting<Double> iconX = shulkersEnabled.addSettings(new NumberSetting<>("Icon X", "Horizontal center of the thumbnail icon.", 8.0).min(0.0).max(16.0));
    public final NumberSetting<Double> iconY = shulkersEnabled.addSettings(new NumberSetting<>("Icon Y", "Vertical center of the thumbnail icon.", 8.0).min(0.0).max(16.0));
    public final SettingGroup mapsEnabled = addSettings(new SettingGroup("Maps", "Displays explored map contents inside filled map stacks.").toggleable());
    public final BooleanSetting mapPersistence = mapsEnabled.addSettings(new BooleanSetting("Save", "Caches map colors so previews survive remapped IDs.", true));

    private final ItemStack[] scratch = new ItemStack[27];
    private static final ThreadLocal<Integer> overlaySuppressionDepth = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Integer> tooltipBypassDepth = ThreadLocal.withInitial(() -> 0);
    private static volatile TooltipMask activeTooltipMask;
    private final Map<String, byte[]> savedMapData = new ConcurrentHashMap<>();

    public Thumbnails() {
        super("Thumbnails", "Displays thumbnails on items with NBT.", Category.RENDER);
        INSTANCE = this;
    }

    public void drawOverlay(GuiGraphics graphics, ItemStack containerStack, int slotX, int slotY) {
        drawOverlay(graphics, containerStack, slotX, slotY, false);
    }

    public void drawOverlay(GuiGraphics graphics, ItemStack containerStack, int slotX, int slotY, boolean forceForeground) {
        if (!isEnabled() || !shulkersEnabled.get()) return;
        if (containerStack == null || containerStack.isEmpty()) return;
        if (!isShulker(containerStack)) return;
        if (displayIcon.get() == DisplayIcon.None && showCapacity.get() == CapacityMode.Never) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (shouldMaskSlot(slotX, slotY, forceForeground)) return;

        getItemsInContainerItem(containerStack, scratch);

        ItemStack icon = ItemStack.EMPTY;
        IconPlacement placement = null;
        boolean mapIcon = false;
        if (displayIcon.get() != DisplayIcon.None) {
            icon = selectStack();
            if (!icon.isEmpty()) {
                mapIcon = shouldRenderMapPreview(icon);
                placement = iconPlacement(slotX, slotY);
                if (!mapIcon) drawIcon(graphics, icon, placement);
            }
        }

        double fill = computeFillRatio();
        if (shouldRenderCapacity(fill)) drawCapacityBar(graphics, slotX, slotY, fill, forceForeground);

        if (!icon.isEmpty()) {
            if (placement == null) placement = iconPlacement(slotX, slotY);
            drawIconOverlay(graphics, icon, placement);
        }
    }

    private ItemStack selectStack() {
        DisplayIcon mode = displayIcon.get();
        ItemStack firstMatch = ItemStack.EMPTY;
        ItemStack bestMatch = ItemStack.EMPTY;
        int highestCount = -1;

        for (ItemStack stack : scratch) {
            if (stack == null || stack.isEmpty()) continue;
            if (shouldRenderMapPreview(stack)) return stack;
            if (firstMatch.isEmpty()) firstMatch = stack;
            if (stack.getCount() > highestCount) {
                highestCount = stack.getCount();
                bestMatch = stack;
            }
            if (mode == DisplayIcon.First) return stack;
        }
        return mode == DisplayIcon.First ? firstMatch : bestMatch;
    }

    private double computeFillRatio() {
        double filledUnits = 0.0;
        for (ItemStack stack : scratch) {
            if (stack == null || stack.isEmpty()) continue;
            int maxCount = Math.max(1, stack.getMaxStackSize());
            filledUnits += Math.min(1.0, (double) stack.getCount() / maxCount);
        }
        return Mth.clamp(filledUnits / scratch.length, 0.0, 1.0);
    }

    private boolean shouldRenderCapacity(double fill) {
        return switch (showCapacity.get()) {
            case Never -> false;
            case Partial -> fill > 0.0 && fill < 0.999;
            case Always -> true;
        };
    }

    private void drawIcon(GuiGraphics graphics, ItemStack icon, IconPlacement placement) {
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate((float) placement.renderX(), (float) placement.renderY());
        pose.scale((float) placement.scale(), (float) placement.scale());
        graphics.renderItem(icon, 0, 0);
        pose.popMatrix();
    }

    private void drawIconOverlay(GuiGraphics graphics, ItemStack icon, IconPlacement placement) {
        drawMapIcon(graphics, icon, placement.renderX(), placement.renderY(), placement.pixelSize());
    }

    private IconPlacement iconPlacement(int slotX, int slotY) {
        double pixelSize = resolveIconPixelSize();
        double centerX = Mth.clamp(iconX.get(), 0.0, 16);
        double centerY = Mth.clamp(iconY.get(), 0.0, 16);
        double renderX = slotX + centerX - pixelSize / 2.0;
        double renderY = slotY + centerY - pixelSize / 2.0;
        double scale = pixelSize / 16;
        return new IconPlacement(renderX, renderY, scale, pixelSize);
    }

    private double resolveIconPixelSize() {
        double configured = Mth.clamp(iconScale.get(), 0.25, 24.0);
        double pixelSize = configured <= 1.5 ? 16 * configured : configured;
        double minPixels = 16 * 0.25;
        double maxPixels = configured <= 1.5 ? 16 * 1.5 : 24.0;
        return Mth.clamp(pixelSize, minPixels, maxPixels);
    }

    private record IconPlacement(double renderX, double renderY, double scale, double pixelSize) {}

    private boolean drawMapIcon(GuiGraphics graphics, ItemStack stack, double renderX, double renderY, double iconSize) {
        if (!mapsEnabled.get()) return false;
        if (stack == null || stack.isEmpty() || !stack.is(Items.FILLED_MAP)) return false;

        MapId mapId = stack.get(DataComponents.MAP_ID);
        if (mapId == null) return false;

        MapItemSavedData state = getOrRestoreMapState(stack);
        if (state == null) return false;

        MapRenderState renderState = new MapRenderState();
        Minecraft.getInstance().getMapRenderer().extractRenderState(mapId, state, renderState);

        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate((float) renderX, (float) renderY);
        float mapScale = (float) (iconSize / 128.0);
        pose.scale(mapScale, mapScale);
        graphics.submitMapRenderState(renderState);
        pose.popMatrix();
        return true;
    }

    private void drawCapacityBar(GuiGraphics graphics, int slotX, int slotY, double fill, boolean forceForeground) {
        if (shouldMaskSlot(slotX, slotY, forceForeground)) return;
        int barX = slotX + 2;
        int barY = slotY + 13;
        int filled = Mth.clamp((int) Math.round(fill * 13), 0, 13);
        if (filled == 0 && fill > 0.0) filled = 1;

        int baseBottom = barY + 2;
        int fillBottom = Math.min(barY + Math.max(1, 1), baseBottom);

        boolean drawBase = filled > 0 || showCapacity.get() == CapacityMode.Always;
        if (drawBase) {
            graphics.fill(barX, barY, barX + 13, baseBottom, 0xFF000000);
        }

        if (filled > 0) {
            int rgb = capacityColor.get();
            int argb = 0xFF000000 | (rgb & 0x00FFFFFF);
            graphics.fill(barX, barY, barX + filled, fillBottom, argb);
        }
    }

    public boolean shouldRenderMapPreview(ItemStack stack) {
        if (!isEnabled() || !mapsEnabled.get()) return false;
        return stack != null && !stack.isEmpty() && stack.is(Items.FILLED_MAP);
    }

    public void drawMapPreview(GuiGraphics graphics, ItemStack stack, double slotX, double slotY) {
        if (!shouldRenderMapPreview(stack)) return;
        int maskX = (int) Math.round(slotX);
        int maskY = (int) Math.round(slotY);
        if (shouldMaskSlot(maskX, maskY, false)) return;

        MapId mapId = stack.get(DataComponents.MAP_ID);
        if (mapId == null) return;

        MapItemSavedData mapState = getOrRestoreMapState(stack);
        if (mapState == null) return;

        MapRenderState renderState = new MapRenderState();
        Minecraft.getInstance().getMapRenderer().extractRenderState(mapId, mapState, renderState);

        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate((float) slotX, (float) slotY);
        pose.scale(0.125f, 0.125f); // 16/128 to fit in slot
        graphics.submitMapRenderState(renderState);
        pose.popMatrix();
    }

    public @Nullable MapItemSavedData getOrRestoreMapState(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null && mc.player == null) return null;

        MapId mapId = stack.get(DataComponents.MAP_ID);
        if (mapId == null) return null;

        return resolveMapState(stack, mapId);
    }

    private @Nullable MapItemSavedData resolveMapState(ItemStack stack, MapId mapId) {
        MapItemSavedData saved = tryRestoreMapState(stack);
        Minecraft mc = Minecraft.getInstance();
        MapItemSavedData live = mc.level != null ? MapItem.getSavedData(mapId, mc.level) : null;
        if (live != null) persistMapState(stack, live);
        return saved != null ? saved : live;
    }

    private void persistMapState(ItemStack stack, MapItemSavedData mapData) {
        if (!mapPersistence.get()) return;
        RegistryAccess registry = getRegistryAccess();
        if (registry == null) return;
        File dir = getMapStorageDir();
        if (dir == null) return;
        String fp = computeMapFingerprint(stack, registry);
        if (fp == null) return;

        try {
            RegistryOps<Tag> ops = RegistryOps.create(NbtOps.INSTANCE, registry);
            DataResult<Tag> result = MapItemSavedData.CODEC.encodeStart(ops, mapData);
            Tag tag = result.result().orElse(null);
            if (!(tag instanceof CompoundTag compound)) return;

            byte[] serialized = serializeCompound(compound);
            byte[] cached = savedMapData.get(fp);
            if (cached != null && Arrays.equals(cached, serialized)) return;

            if (!dir.exists() && !dir.mkdirs()) return;
            NbtIo.write(compound, new File(dir, fp + ".nbt").toPath());
            savedMapData.put(fp, serialized);
        } catch (IOException ignored) {}
    }

    private @Nullable MapItemSavedData tryRestoreMapState(ItemStack stack) {
        if (!mapPersistence.get()) return null;
        RegistryAccess registry = getRegistryAccess();
        if (registry == null) return null;
        File dir = getMapStorageDir();
        if (dir == null) return null;
        String fp = computeMapFingerprint(stack, registry);
        if (fp == null) return null;

        byte[] cached = savedMapData.get(fp);
        if (cached != null) return decodeMapState(cached, registry);

        File file = new File(dir, fp + ".nbt");
        if (!file.exists()) return null;

        try {
            CompoundTag compound = NbtIo.read(file.toPath());
            if (compound == null) return null;
            byte[] serialized = serializeCompound(compound);
            savedMapData.put(fp, serialized);

            RegistryOps<Tag> ops = RegistryOps.create(NbtOps.INSTANCE, registry);
            return MapItemSavedData.CODEC.parse(ops, compound).result().orElse(null);
        } catch (IOException ignored) {
            return null;
        }
    }

    private @Nullable String computeMapFingerprint(ItemStack stack, RegistryAccess registry) {
        try {
            if (stack.get(DataComponents.CUSTOM_NAME) == null) {
                MapId mapId = stack.get(DataComponents.MAP_ID);
                if (mapId != null) return "id-" + mapId.id();
            }

            ItemStack sanitized = stack.copy();
            if (sanitized.getCount() < 1 || sanitized.getCount() > 99) sanitized.setCount(1);
            sanitized.remove(DataComponents.MAP_ID);

            RegistryOps<Tag> ops = RegistryOps.create(NbtOps.INSTANCE, registry);
            DataResult<Tag> result = ItemStack.CODEC.encodeStart(ops, sanitized);
            Tag tag = result.result().orElse(null);
            if (!(tag instanceof CompoundTag compound)) return null;

            byte[] serialized = serializeCompound(compound);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(serialized));
        } catch (IOException | NoSuchAlgorithmException | IllegalStateException ignored) {
            return null;
        }
    }

    private @Nullable MapItemSavedData decodeMapState(byte[] data, RegistryAccess registry) {
        try (DataInputStream stream = new DataInputStream(new ByteArrayInputStream(data))) {
            CompoundTag compound = NbtIo.read(stream, NbtAccounter.unlimitedHeap());
            RegistryOps<Tag> ops = RegistryOps.create(NbtOps.INSTANCE, registry);
            return MapItemSavedData.CODEC.parse(ops, compound).result().orElse(null);
        } catch (IOException ignored) {
            return null;
        }
    }

    public static void pushOverlaySuppression() {
        overlaySuppressionDepth.set(overlaySuppressionDepth.get() + 1);
    }

    public static void popOverlaySuppression() {
        overlaySuppressionDepth.set(Math.max(0, overlaySuppressionDepth.get() - 1));
    }

    public static boolean areOverlaysSuppressed() {
        return overlaySuppressionDepth.get() > 0;
    }

    public static void runWithOverlaySuppressed(Runnable action) {
        pushOverlaySuppression();
        try {
            action.run();
        } finally {
            popOverlaySuppression();
        }
    }

    public static void pushTooltipBypass() {
        tooltipBypassDepth.set(tooltipBypassDepth.get() + 1);
    }

    public static void popTooltipBypass() {
        tooltipBypassDepth.set(Math.max(0, tooltipBypassDepth.get() - 1));
    }

    public static void runWithTooltipBypass(Runnable action) {
        pushTooltipBypass();
        try {
            action.run();
        } finally {
            popTooltipBypass();
        }
    }

    public static void recordTooltipMask(int x, int y, int width, int height) {
        if (width <= 0 || height <= 0) {
            activeTooltipMask = null;
            return;
        }
        activeTooltipMask = new TooltipMask(x, y, width, height, System.nanoTime());
    }

    public static void clearTooltipMask() {
        activeTooltipMask = null;
    }

    private static boolean shouldMaskSlot(int slotX, int slotY, boolean forceForeground) {
        if (forceForeground || tooltipBypassDepth.get() > 0) return false;

        TooltipMask mask = activeTooltipMask;
        if (mask == null) return false;

        long now = System.nanoTime();
        if (now - mask.timestamp > TimeUnit.MILLISECONDS.toNanos(125)) {
            if (mask == activeTooltipMask) activeTooltipMask = null;
            return false;
        }
        return mask.intersects(slotX, slotY, 16, 16);
    }

    private static boolean isShulker(ItemStack stack) {
        return stack.getItem() instanceof BlockItem blockItem
            && blockItem.getBlock() instanceof ShulkerBoxBlock;
    }

    private static void getItemsInContainerItem(ItemStack containerStack, ItemStack[] result) {
        Arrays.fill(result, ItemStack.EMPTY);
        ItemContainerContents contents = containerStack.get(DataComponents.CONTAINER);
        if (contents == null) return;
        int i = 0;
        for (ItemStack stack : contents.nonEmptyItems()) {
            if (i >= result.length) break;
            result[i++] = stack;
        }
    }

    private static boolean canUpdate() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null && mc.player != null;
    }

    private static @Nullable String getFileWorldName() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isLocalServer() && mc.getSingleplayerServer() != null) {
            return mc.getSingleplayerServer().getWorldData().getLevelName();
        }
        if (mc.getCurrentServer() != null) {
            return mc.getCurrentServer().ip;
        }
        return null;
    }

    private static File getHackwareFolder() {
        return new File(Minecraft.getInstance().gameDirectory, "hackware");
    }

    private @Nullable File getMapStorageDir() {
        if (!canUpdate()) return null;
        String worldName = getFileWorldName();
        if (worldName == null || worldName.isBlank()) return null;
        return new File(getHackwareFolder(), "servers/" + worldName + "/maps");
    }

    private @Nullable RegistryAccess getRegistryAccess() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) return mc.level.registryAccess();
        return mc.player != null ? mc.player.registryAccess() : null;
    }

    private static byte[] serializeCompound(CompoundTag compound) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (DataOutputStream stream = new DataOutputStream(output)) {
            NbtIo.write(compound, stream);
        }
        return output.toByteArray();
    }

    private record TooltipMask(int x, int y, int width, int height, long timestamp) {
        boolean intersects(int otherX, int otherY, int otherWidth, int otherHeight) {
            int ax2 = x + width;
            int ay2 = y + height;
            int bx2 = otherX + otherWidth;
            int by2 = otherY + otherHeight;
            return x < bx2 && ax2 > otherX && y < by2 && ay2 > otherY;
        }
    }
}
