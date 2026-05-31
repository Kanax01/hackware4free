package me.hackware.client.screen.clickgui.hud.elements.impl;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import me.hackware.api.util.EnumNames;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.screen.clickgui.hud.HudManager;
import me.hackware.client.screen.clickgui.hud.elements.HudElement;
import me.hackware.client.systems.config.ConfigManager;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * HUD element that displays WTHIT-style information about the block or entity
 * the player is looking at.
 */
public class TargetInfoHud extends HudElement {

    // ─── Enums ───

    public enum IconAlignment {
        TOP("TOP"), MIDDLE("MIDDLE"), BOTTOM("BOTTOM");
        private final String displayName;
        IconAlignment(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }

    // ─── Settings ───

    private double iconScale = 1.0;
    private int iconPadding = 3;
    private int contentPaddingX = 1;
    private int contentPaddingY = 1;
    private int sectionSpacing = 2;
    private boolean showEntities = true;
    private IconAlignment iconAlignment = IconAlignment.MIDDLE;
    private int backgroundColor = 0xCC100010;
    private int borderColor = 0xCC5000FF;

    // ─── State ───

    private boolean inEditor = false;

    // Cached layout state (computed in updateSize, used in renderContent)
    private final List<Line> cachedLines = new ArrayList<>();
    private TargetInfo cachedInfo = null;
    private int cachedMaxKeyWidth = 0;
    private int cachedMaxValueWidth = 0;
    private int cachedMaxLineWidth = 0;
    private int cachedLineHeight = 0;

    // ─── Constants ───

    private static final int PADDING = 3;
    private static final int LINE_SPACING = 2;
    private static final float ICON_SCALE = 1.0f;

    // Colors (ARGB)
    private static final int TITLE_COLOR = 0xFFFFFFFF;
    private static final int TEXT_COLOR = 0xFF555555;
    private static final int MOD_COLOR = 0xFF5555FF;
    private static final int PROP_COLOR = 0xFFAAAAAA;
    private static final int VALUE_TRUE_COLOR = 0xFF55FF55;
    private static final int VALUE_FALSE_COLOR = 0xFFFF5555;
    private static final int VALUE_NUMBER_COLOR = 0xFFFFFF55;

    // Heart/icon textures
    private static final Identifier HEART_FULL_TEXTURE = Identifier.withDefaultNamespace("hud/heart/full");
    private static final Identifier HEART_HALF_TEXTURE = Identifier.withDefaultNamespace("hud/heart/half");
    private static final Identifier ABSORPTION_FULL_TEXTURE = Identifier.withDefaultNamespace("hud/heart/absorbing_full");
    private static final Identifier ABSORPTION_HALF_TEXTURE = Identifier.withDefaultNamespace("hud/heart/absorbing_half");
    private static final Identifier ARMOR_FULL_TEXTURE = Identifier.withDefaultNamespace("hud/armor_full");
    private static final Identifier ARMOR_HALF_TEXTURE = Identifier.withDefaultNamespace("hud/armor_half");

    private static final int HEART_SIZE = 9;
    private static final int HEART_GAP = 1;
    private static final float HEART_SCALE = 1.0f;
    private static final int HEARTS_PER_ROW = 10;
    private static final int HEART_ROW_GAP = 1;

    // WTHIT tooltip
    private static final int WTHIT_BORDER_SIZE = 1;
    private static final int WTHIT_BORDER_OFFSET = 1;

    public TargetInfoHud() {
        super("target-info", 200, 200);
        loadSettings();
    }

    public TargetInfoHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
        loadSettings();
    }

    // ─── Settings persistence ───

    private String key(String name) { return "hud." + id + "." + name; }

    private void loadSettings() {
        ConfigManager cfg = ConfigManager.get();
        iconScale = loadDouble(cfg, "iconScale", 1.0);
        iconPadding = loadInt(cfg, "iconPadding", 3);
        contentPaddingX = loadInt(cfg, "contentPaddingX", 1);
        contentPaddingY = loadInt(cfg, "contentPaddingY", 1);
        sectionSpacing = loadInt(cfg, "sectionSpacing", 2);
        showEntities = loadBool(cfg, "showEntities", true);
        iconAlignment = loadEnum(cfg, "iconAlignment", IconAlignment.class, IconAlignment.MIDDLE);
        backgroundColor = loadInt(cfg, "backgroundColor", 0xCC100010);
        borderColor = loadInt(cfg, "borderColor", 0xCC5000FF);
    }

    private <E extends Enum<E>> E loadEnum(ConfigManager cfg, String name, Class<E> cls, E def) {
        Object val = cfg.getHudSetting(key(name), null);
        if (val instanceof String s) {
            E result = EnumNames.fromName(cls, s);
            if (result != null) return result;
        }
        return def;
    }

    private boolean loadBool(ConfigManager cfg, String name, boolean def) {
        Object val = cfg.getHudSetting(key(name), null);
        return val instanceof Boolean b ? b : def;
    }

    private int loadInt(ConfigManager cfg, String name, int def) {
        Object val = cfg.getHudSetting(key(name), null);
        return val instanceof Number n ? n.intValue() : def;
    }

    private double loadDouble(ConfigManager cfg, String name, double def) {
        Object val = cfg.getHudSetting(key(name), null);
        return val instanceof Number n ? n.doubleValue() : def;
    }

    private void save(String name, Object value) {
        ConfigManager cfg = ConfigManager.get();
        cfg.setHudSetting(key(name), value instanceof Enum<?> e ? EnumNames.of(e) : value);
        cfg.saveHudSettings();
    }

    // ─── Public getters/setters ───

    public double getIconScale() { return iconScale; }
    public void setIconScale(double v) { iconScale = Math.max(0, Math.min(v, 4)); save("iconScale", iconScale); }

    public int getIconPadding() { return iconPadding; }
    public void setIconPadding(int v) { iconPadding = Math.max(0, Math.min(v, 20)); save("iconPadding", iconPadding); }

    public int getContentPaddingX() { return contentPaddingX; }
    public void setContentPaddingX(int v) { contentPaddingX = Math.max(0, Math.min(v, 20)); save("contentPaddingX", contentPaddingX); }

    public int getContentPaddingY() { return contentPaddingY; }
    public void setContentPaddingY(int v) { contentPaddingY = Math.max(0, Math.min(v, 20)); save("contentPaddingY", contentPaddingY); }

    public int getSectionSpacing() { return sectionSpacing; }
    public void setSectionSpacing(int v) { sectionSpacing = Math.max(0, Math.min(v, 20)); save("sectionSpacing", sectionSpacing); }

    public boolean isShowEntities() { return showEntities; }
    public void setShowEntities(boolean v) { showEntities = v; save("showEntities", v); }

    public IconAlignment getIconAlignment() { return iconAlignment; }
    public void setIconAlignment(IconAlignment v) { iconAlignment = v; save("iconAlignment", v); }

    public int getBackgroundColor() { return backgroundColor; }
    public void setBackgroundColor(int v) { backgroundColor = v; save("backgroundColor", v); }

    public int getBorderColor() { return borderColor; }
    public void setBorderColor(int v) { borderColor = v; save("borderColor", v); }

    @Override
    public void renderEditor(GuiGraphics graphics, Font font, float textScale) {
        inEditor = true;
        super.renderEditor(graphics, font, textScale);
        inEditor = false;
    }

    @Override
    public void render(GuiGraphics graphics, Font font, float textScale) {
        inEditor = false;
        super.render(graphics, font, textScale);
    }

    @Override
    public void updateEditorSize(Font font) {
        inEditor = true;
        updateSize(font);
        inEditor = false;
    }

    // ─── Layout ───

    @Override
    protected void updateSize(Font font) {
        Minecraft mc = Minecraft.getInstance();
        cachedLines.clear();
        cachedInfo = null;

        if (mc.level == null || mc.player == null) {
            if (inEditor) {
                computePlaceholderLayout(font);
            } else {
                width = 0;
                height = 0;
            }
            return;
        }

        TargetInfo info = getTargetInfo(mc);
        if (info == null) {
            if (inEditor) {
                computePlaceholderLayout(font);
            } else {
                width = 0;
                height = 0;
            }
            return;
        }

        cachedInfo = info;
        List<Line> lines = buildLines(info, mc);
        if (lines.isEmpty()) {
            if (inEditor) {
                computePlaceholderLayout(font);
            } else {
                width = 0;
                height = 0;
            }
            return;
        }

        cachedLines.addAll(lines);
        computeLayout(font, lines, info);
    }

    private void computePlaceholderLayout(Font font) {
        cachedLines.clear();
        cachedLines.add(Line.text("Targeted Block", TITLE_COLOR, Section.TITLE));
        cachedLines.add(Line.property("axis", "y", PROP_COLOR, PROP_COLOR));
        cachedLines.add(Line.text("minecraft:stone", TEXT_COLOR, Section.DETAILS));
        cachedLines.add(Line.text("Minecraft", MOD_COLOR, Section.DETAILS));
        cachedInfo = null;
        computeLayout(font, cachedLines, null);
    }

    private void computeLayout(Font font, List<Line> lines, TargetInfo info) {
        int lineHeight = font.lineHeight;
        cachedLineHeight = lineHeight;

        int maxKeyWidth = 0;
        int maxValueWidth = 0;
        int valueGapWidth = font.width(" ");
        int colonWidth = font.width(":");
        int maxLineWidth = 0;

        for (Line line : lines) {
            if (line.isIcons() && !line.showKey) {
                maxLineWidth = Math.max(maxLineWidth, getHeartsWidth(line.iconMax));
                continue;
            }
            if (!line.isProperty()) {
                maxLineWidth = Math.max(maxLineWidth, font.width(line.text));
                continue;
            }
            maxKeyWidth = Math.max(maxKeyWidth, font.width(line.key));
            if (line.isIcons()) maxValueWidth = Math.max(maxValueWidth, getHeartsWidth(line.iconMax));
            else maxValueWidth = Math.max(maxValueWidth, font.width(line.valuePlain));
        }

        maxLineWidth = Math.max(maxLineWidth, maxKeyWidth + valueGapWidth + colonWidth + valueGapWidth + maxValueWidth);

        cachedMaxKeyWidth = maxKeyWidth;
        cachedMaxValueWidth = maxValueWidth;
        cachedMaxLineWidth = maxLineWidth;

        boolean drawEntityIcon = info != null && info.kind == TargetKind.ENTITY && info.entity instanceof LivingEntity;
        ItemStack iconStack = info != null ? info.iconStack : new ItemStack(Items.STONE);
        boolean drawIcon = drawEntityIcon || (iconStack != null && !iconStack.isEmpty());
        if (info == null) drawIcon = true; // placeholder

        double iconScaleValue = iconScale;
        float hs = hudScale();
        float ts = HudManager.get().getTextScale();
        double iconSize = 16 * ICON_SCALE * iconScaleValue / (hs * ts);
        double entityPadding = drawEntityIcon ? 4 : 0;
        double iconBoxSize = drawEntityIcon ? iconSize + entityPadding * 2 : iconSize;
        double iconGap = drawIcon ? iconPadding : 0;

        int textHeight = calculateTextHeight(lines, lineHeight);
        int scaledPaddingX = PADDING + contentPaddingX;
        int scaledPaddingY = PADDING + contentPaddingY;
        int totalHeight = (int) Math.max(textHeight, iconSize) + scaledPaddingY * 2;
        int totalWidth = maxLineWidth + scaledPaddingX * 2 + (int) iconBoxSize + (int) iconGap;

        this.width = totalWidth;
        this.height = totalHeight;
    }

    // ─── Rendering ───

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        if (cachedLines.isEmpty()) return;

        TargetInfo info = cachedInfo;
        List<Line> lines = cachedLines;
        int lineHeight = cachedLineHeight;
        int maxKeyWidth = cachedMaxKeyWidth;
        int maxValueWidth = cachedMaxValueWidth;
        int maxLineWidth = cachedMaxLineWidth;
        int valueGapWidth = font.width(" ");
        int colonWidth = font.width(":");

        boolean drawEntityIcon = info != null && info.kind == TargetKind.ENTITY && info.entity instanceof LivingEntity;
        ItemStack iconStack = info != null ? info.iconStack : new ItemStack(Items.STONE);
        boolean drawIcon = drawEntityIcon || (iconStack != null && !iconStack.isEmpty());
        if (info == null) drawIcon = true; // placeholder

        double iconScaleValue = iconScale;
        double iconSize = 16 * ICON_SCALE * iconScaleValue / (hudScale() * HudManager.get().getTextScale());
        double entityPadding = drawEntityIcon ? 4 : 0;
        double iconBoxSize = drawEntityIcon ? iconSize + entityPadding * 2 : iconSize;
        double iconGap = drawIcon ? iconPadding : 0;

        int scaledPaddingX = PADDING + contentPaddingX;
        int scaledPaddingY = PADDING + contentPaddingY;

        // Tooltip background
        renderTooltipBackground(graphics, x, y, width, height);

        int contentTop = y + scaledPaddingY;
        int contentHeight = height - scaledPaddingY * 2;
        int textX = x + scaledPaddingX + (int) iconBoxSize + (int) iconGap;

        // Text lines
        int lineY = contentTop;
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            int currentLineHeight = getLineHeight(line, lineHeight);
            renderLine(graphics, font, line, textX, lineY, currentLineHeight,
                maxLineWidth, maxKeyWidth, maxValueWidth, valueGapWidth, colonWidth);
            if (i < lines.size() - 1) {
                Line next = lines.get(i + 1);
                lineY += currentLineHeight + LINE_SPACING;
                if (line.section != next.section) lineY += sectionSpacing;
            }
        }

        // Icon
        if (drawIcon) {
            double iconX = x + scaledPaddingX;
            double iconY = switch (iconAlignment) {
                case TOP -> contentTop;
                case BOTTOM -> contentTop + Math.max(0, contentHeight - (int) iconBoxSize);
                case MIDDLE -> contentTop + (contentHeight - (int) iconBoxSize) / 2.0;
            };

            if (drawEntityIcon && info.entity instanceof LivingEntity living) {
                int ix1 = (int) Math.round(iconX);
                int iy1 = (int) Math.round(iconY);
                int ix2 = ix1 + (int) Math.round(iconBoxSize);
                int iy2 = iy1 + (int) Math.round(iconBoxSize);
                int scale = (int) Math.round(iconSize * 0.85 * 0.95);
                float cx = (ix1 + ix2) / 2f;
                float cy = (iy1 + iy2) / 2f;
                InventoryScreen.renderEntityInInventoryFollowsMouse(
                    graphics, ix1, iy1, ix2, iy2, scale, 0.0625f, cx - 40, cy + 20, living);
            } else if (iconStack != null && !iconStack.isEmpty()) {
                var pose = graphics.pose();
                pose.pushMatrix();
                float hs = hudScale();
                float ts = HudManager.get().getTextScale();
                float combined = hs * ts;
                float s = (float) (ICON_SCALE * iconScaleValue);
                // Undo both hudScale and textScale so the item renders at native atlas resolution
                pose.scale(1.0f / combined, 1.0f / combined);
                pose.translate((float) (iconX * combined), (float) (iconY * combined));
                pose.scale(s, s);
                RenderUtils.forceNearestItems = true;
                graphics.renderItem(iconStack, 0, 0);
                RenderUtils.forceNearestItems = false;
                pose.popMatrix();
            }
        }
    }

    // ─── Target info gathering ───

    private TargetInfo getTargetInfo(Minecraft mc) {
        if (mc.hitResult == null) return null;

        if (showEntities && mc.hitResult.getType() == HitResult.Type.ENTITY && mc.hitResult instanceof EntityHitResult hit) {
            Entity entity = hit.getEntity();
            if (entity != null && !entity.isRemoved()) {
                Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
                return new TargetInfo(TargetKind.ENTITY, null, null, entity, id, ItemStack.EMPTY);
            }
        }

        if (mc.hitResult.getType() != HitResult.Type.BLOCK) return null;
        if (!(mc.hitResult instanceof BlockHitResult hit)) return null;

        BlockPos pos = hit.getBlockPos();
        BlockState state = mc.level.getBlockState(pos);
        if (state == null || state.isAir()) return null;

        Block block = state.getBlock();
        Identifier id = BuiltInRegistries.BLOCK.getKey(block);
        ItemStack stack = block.asItem() == Items.AIR ? ItemStack.EMPTY : new ItemStack(block);

        return new TargetInfo(TargetKind.BLOCK, state, pos, null, id, stack);
    }

    // ─── Line building ───

    private List<Line> buildLines(TargetInfo info, Minecraft mc) {
        List<Line> lines = new ArrayList<>();

        if (info.kind == TargetKind.BLOCK) {
            String name = info.state.getBlock().getName().getString();
            if (name == null || name.isEmpty()) name = info.id.getPath();
            lines.add(Line.text(name, TITLE_COLOR, Section.TITLE));

            List<PropertyEntry> properties = buildPropertyEntries(info.state);
            for (PropertyEntry entry : properties) {
                lines.add(Line.property(entry.key, entry.valuePlain, PROP_COLOR, entry.valueColor));
            }
        } else if (info.kind == TargetKind.ENTITY && info.entity != null) {
            String name = info.entity.getName().getString();
            if (name == null || name.isEmpty()) name = info.entity.getType().getDescription().getString();
            if (name == null || name.isEmpty()) name = info.id.getPath();
            lines.add(Line.text(name, TITLE_COLOR, Section.TITLE));

            if (info.entity instanceof LivingEntity living) {
                if (living.getAbsorptionAmount() > 0) {
                    lines.add(Line.icons(living.getAbsorptionAmount(), living.getAbsorptionAmount(),
                        null, ABSORPTION_HALF_TEXTURE, ABSORPTION_FULL_TEXTURE, false));
                }
                lines.add(Line.icons(living.getHealth(), living.getMaxHealth(),
                    null, HEART_HALF_TEXTURE, HEART_FULL_TEXTURE, false));
                if (living.getArmorValue() > 0) {
                    lines.add(Line.icons(living.getArmorValue(), 20,
                        null, ARMOR_HALF_TEXTURE, ARMOR_FULL_TEXTURE, false));
                }
            }
        }

        if (isAdvancedTooltipsEnabled(mc)) {
            lines.add(Line.text(info.id.toString(), TEXT_COLOR, Section.DETAILS));
        }

        String modName = resolveModName(info.id);
        lines.add(Line.text(modName, MOD_COLOR, Section.DETAILS));

        return lines;
    }

    private List<PropertyEntry> buildPropertyEntries(BlockState state) {
        Collection<Property<?>> properties = state.getProperties();
        if (properties.isEmpty()) return List.of();

        List<PropertyEntry> entries = new ArrayList<>(properties.size());
        for (Property<?> property : properties) {
            String key = property.getName();
            String value = formatPropertyValue(state, property);
            int valueColor = getValueColor(value);
            entries.add(new PropertyEntry(key, value, valueColor));
        }
        return entries;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private String formatPropertyValue(BlockState state, Property<?> property) {
        Comparable<?> value = state.getValue(property);
        if (value == null) return "";
        if (value instanceof Enum<?> enumValue) return enumValue.name().toUpperCase();
        String valueString = ((Property) property).getName((Comparable) value);
        return valueString == null ? "" : valueString;
    }

    private int getValueColor(String value) {
        if ("true".equalsIgnoreCase(value)) return VALUE_TRUE_COLOR;
        if ("false".equalsIgnoreCase(value)) return VALUE_FALSE_COLOR;
        if (isNumber(value)) return VALUE_NUMBER_COLOR;
        return PROP_COLOR;
    }

    private boolean isNumber(String value) {
        if (value == null) return false;
        try {
            Double.parseDouble(value);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private String resolveModName(Identifier id) {
        String namespace = id.getNamespace();
        Optional<String> modName = FabricLoader.getInstance()
            .getModContainer(namespace)
            .map(container -> container.getMetadata().getName());
        return modName.orElse(namespace);
    }

    private boolean isAdvancedTooltipsEnabled(Minecraft mc) {
        return mc.options != null && mc.options.advancedItemTooltips;
    }

    // ─── Line rendering ───

    private void renderLine(GuiGraphics graphics, Font font, Line line, int lx, int ly,
                            int lineHeight, int maxLineWidth, int maxKeyWidth,
                            int maxValueWidth, int valueGapWidth, int colonWidth) {
        if (line.isIcons() && !line.showKey) {
            renderIcons(graphics, lx, ly, lineHeight, line.iconValue, line.iconMax,
                line.iconEmpty, line.iconHalf, line.iconFull);
        } else if (line.isProperty()) {
            int keyX = lx;
            int colonX = lx + maxKeyWidth + valueGapWidth;
            int minValueX = colonX + colonWidth + valueGapWidth;
            int valueWidth = line.isIcons() ? maxValueWidth : font.width(line.valuePlain);
            int valueX = Math.max(minValueX, lx + maxLineWidth - valueWidth);

            graphics.drawString(font, line.key, keyX, ly, line.color, true);
            graphics.drawString(font, ":", colonX, ly, TEXT_COLOR, true);

            if (line.isIcons()) {
                renderIcons(graphics, valueX, ly, lineHeight, line.iconValue, line.iconMax,
                    line.iconEmpty, line.iconHalf, line.iconFull);
            } else {
                graphics.drawString(font, line.valuePlain, valueX, ly, line.valueColor, true);
            }
        } else {
            graphics.drawString(font, line.text, lx, ly, line.color, true);
        }
    }

    // ─── Icon rendering (hearts, armor, absorption) ───

    private void renderIcons(GuiGraphics graphics, int ix, int iy, int lineHeight,
                             double value, double maxValue, Identifier empty,
                             Identifier half, Identifier full) {
        int iconCount = getHeartsCount(maxValue);
        if (iconCount <= 0) return;

        int rows = getHeartsRows(iconCount);
        int iconsHeight = getHeartsHeight(rows);
        int iconsY = iy + (lineHeight - iconsHeight) / 2;
        double clampedValue = Math.max(0, Math.min(value, maxValue));
        int iconSize = Math.round(HEART_SIZE * HEART_SCALE);
        int iconGap = Math.round(HEART_GAP * HEART_SCALE);
        int rowGap = Math.round(HEART_ROW_GAP * HEART_SCALE);

        var pose = graphics.pose();
        pose.pushMatrix();
        // Z offset not needed with 2D pose

        for (int i = 0; i < iconCount; i++) {
            int row = i / HEARTS_PER_ROW;
            int col = i % HEARTS_PER_ROW;
            int iconX = ix + col * (iconSize + iconGap);
            int iconRowY = iconsY + row * (iconSize + rowGap);

            if (empty != null) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, empty, iconX, iconRowY, iconSize, iconSize);
            }

            double remaining = clampedValue - i * 2.0;
            if (remaining >= 2.0) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, full, iconX, iconRowY, iconSize, iconSize);
            } else if (remaining >= 1.0) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, half, iconX, iconRowY, iconSize, iconSize);
            }
        }

        pose.popMatrix();
    }

    // ─── Tooltip background (WTHIT style) ───

    private void renderTooltipBackground(GuiGraphics graphics, int bx, int by, int bw, int bh) {
        int borderSize = WTHIT_BORDER_SIZE;
        int bo = WTHIT_BORDER_OFFSET;
        int bo2 = bo * 2;

        // Background fill (with corner cutouts)
        graphics.fill(bx + bo, by, bx + Math.max(bo, bw - bo), by + bh, backgroundColor);
        graphics.fill(bx, by + bo, bx + bo, by + Math.max(bo, bh - bo), backgroundColor);
        graphics.fill(bx + bw - bo, by + bo, bx + bw, by + Math.max(bo, bh - bo), backgroundColor);

        // Border (inset by offset, creating exterior frame)
        renderRectBorder(graphics, bx + bo, by + bo, Math.max(0, bw - bo2), Math.max(0, bh - bo2), borderSize);
    }

    private void renderRectBorder(GuiGraphics graphics, int rx, int ry, int rw, int rh, int size) {
        if (size <= 0 || rw <= 0 || rh <= 0) return;
        // Top
        graphics.fill(rx, ry, rx + rw, ry + size, borderColor);
        // Bottom
        graphics.fill(rx, ry + rh - size, rx + rw, ry + rh, borderColor);
        // Left
        graphics.fill(rx, ry + size, rx + size, ry + Math.max(size, rh - size), borderColor);
        // Right
        graphics.fill(rx + rw - size, ry + size, rx + rw, ry + Math.max(size, rh - size), borderColor);
    }

    // ─── Utility ───

    private int getHeartsCount(double maxHealth) {
        if (maxHealth <= 0) return 0;
        return (int) Math.ceil(maxHealth / 2.0);
    }

    private int getHeartsRows(int heartCount) {
        if (heartCount <= 0) return 0;
        return (int) Math.ceil(heartCount / (double) HEARTS_PER_ROW);
    }

    private int getHeartsHeight(int rows) {
        if (rows <= 0) return 0;
        return (int) (rows * HEART_SIZE * HEART_SCALE + (rows - 1) * HEART_ROW_GAP * HEART_SCALE);
    }

    private int getHeartsWidth(double maxHealth) {
        int heartCount = getHeartsCount(maxHealth);
        if (heartCount <= 0) return 0;
        int rowCount = Math.min(HEARTS_PER_ROW, heartCount);
        return (int) (rowCount * HEART_SIZE * HEART_SCALE + (rowCount - 1) * HEART_GAP * HEART_SCALE);
    }

    private int getLineHeight(Line line, int baseLineHeight) {
        if (line.isIcons()) {
            int iconCount = getHeartsCount(line.iconMax);
            int rows = getHeartsRows(iconCount);
            return getHeartsHeight(rows);
        }
        return baseLineHeight;
    }

    private int calculateTextHeight(List<Line> lines, int lineHeight) {
        if (lines.isEmpty()) return 0;
        int h = 0;
        for (int i = 0; i < lines.size(); i++) {
            Line current = lines.get(i);
            h += getLineHeight(current, lineHeight);
            if (i > 0) {
                Line prev = lines.get(i - 1);
                h += LINE_SPACING;
                if (prev.section != current.section) h += sectionSpacing;
            }
        }
        return h;
    }

    // ─── Inner types ───

    private enum Section { TITLE, PROPERTIES, DETAILS }
    private enum TargetKind { BLOCK, ENTITY }

    private static class Line {
        final String text;
        final String key;
        final String valuePlain;
        final int valueColor;
        final double iconValue;
        final double iconMax;
        final Identifier iconEmpty;
        final Identifier iconHalf;
        final Identifier iconFull;
        final boolean icons;
        final boolean showKey;
        final int color;
        final Section section;

        // Text line
        private Line(String text, int color, Section section) {
            this.text = text; this.key = null; this.valuePlain = null; this.valueColor = 0;
            this.iconValue = 0; this.iconMax = 0;
            this.iconEmpty = null; this.iconHalf = null; this.iconFull = null;
            this.icons = false; this.showKey = false;
            this.color = color; this.section = section;
        }

        // Property line (key: value)
        private Line(String key, String valuePlain, int color, int valueColor) {
            this.text = null; this.key = key; this.valuePlain = valuePlain; this.valueColor = valueColor;
            this.iconValue = 0; this.iconMax = 0;
            this.iconEmpty = null; this.iconHalf = null; this.iconFull = null;
            this.icons = false; this.showKey = true;
            this.color = color; this.section = Section.PROPERTIES;
        }

        // Icons line (hearts/armor)
        private Line(String key, double iconValue, double iconMax,
                     Identifier iconEmpty, Identifier iconHalf, Identifier iconFull, boolean showKey) {
            this.text = null; this.key = key; this.valuePlain = ""; this.valueColor = 0;
            this.iconValue = iconValue; this.iconMax = iconMax;
            this.iconEmpty = iconEmpty; this.iconHalf = iconHalf; this.iconFull = iconFull;
            this.icons = true; this.showKey = showKey;
            this.color = PROP_COLOR; this.section = Section.PROPERTIES;
        }

        static Line text(String text, int color, Section section) {
            return new Line(text, color, section);
        }

        static Line property(String key, String valuePlain, int color, int valueColor) {
            return new Line(key, valuePlain, color, valueColor);
        }

        static Line icons(double iconValue, double iconMax, Identifier iconEmpty,
                          Identifier iconHalf, Identifier iconFull, boolean showKey) {
            return new Line(showKey ? "" : null, iconValue, iconMax, iconEmpty, iconHalf, iconFull, showKey);
        }

        boolean isProperty() { return key != null; }
        boolean isIcons() { return icons; }
    }

    private record TargetInfo(TargetKind kind, BlockState state, BlockPos pos,
                              Entity entity, Identifier id, ItemStack iconStack) {}
    private record PropertyEntry(String key, String valuePlain, int valueColor) {}
}
