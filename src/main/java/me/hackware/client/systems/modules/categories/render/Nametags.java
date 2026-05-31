package me.hackware.client.systems.modules.categories.render;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Matrix3x2fStack;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render2DEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.api.util.fakeplayer.FakePlayerEntity;
import me.hackware.client.systems.TotemPopTracker;
import me.hackware.client.systems.cache.SkinCache;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.Colors;
import me.hackware.client.systems.modules.categories.client.IRC;
import me.hackware.client.systems.modules.categories.movement.Freecam;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.ClientAsset;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Team;

/**
 * Renders enhanced nametags with health, armor, items, IRC presence, pet owners,
 * pearl owners, and dropped item labels — all projected to 2D screen space.
 */
public class Nametags extends Module {

    /* ─── singleton accessor (used by mixin) ─── */

    private static Nametags INSTANCE;

    public static Nametags get() {
        return INSTANCE;
    }

    /**
     * Returns {@code true} when this module provides a custom nametag for
     * the given entity type, meaning the vanilla nametag should be suppressed.
     * <p>
     * This prevents item-frame labels, named armor-stands, and other
     * entities the module does not handle from losing their vanilla tags.
     */
    public boolean shouldCancelVanillaNametag(EntityType<?> type) {
        if (type == null) return false;
        if (type == EntityType.PLAYER) return players.get();
        // Tamable animals (wolf, cat, parrot, etc.) are handled by the Pets section
        if (type == EntityType.WOLF || type == EntityType.CAT || type == EntityType.PARROT) {
            return pets.get();
        }
        return false;
    }

    /* ─── enums ─── */

    enum InventoryDurabilityMode { NONE, BAR, PERCENTAGE }
    enum EnchantRenderPosition { ABOVE, BELOW, NONE }

    /* ─── settings ─── */

    private final NumberSetting<Float> minScale = addSettings(new NumberSetting<>("Min Scale", "Minimum nametag scale. Prevents nametags from becoming too small at distance.", 0.667f).min(0.0f).max(5.0f).step(0.001f));
    private final ColorSetting colorDefault = addSettings(new ColorSetting("Color", "Color for players without a specific color setting.", 0xFFFFFF));
    private final ColorSetting colorBackground = addSettings(new ColorSetting("Background", "Background color for nametags.", 0x000000).alpha().defaultAlpha(0x80).toggleable().defaultEnabled(true));

    private final SettingGroup outline = addSettings(new SettingGroup("Outline", "Draw a colored border around the nametag background.").toggleable().defaultValue(false));
    private final ColorSetting outlineColor = outline.addSettings(new ColorSetting("Color", "Outline color.", 0x000000).alpha().defaultAlpha(0xFF));
    private final NumberSetting<Float> outlineWidth = outline.addSettings(new NumberSetting<Float>("Width", "Outline thickness in text pixels.", 0.1f).min(0.1f).max(3.0f).step(0.1f));

    private final SettingGroup players = addSettings(new SettingGroup("Players", "Settings for player nametags.").toggleable().defaultValue(true));
    private final BooleanSetting playersHealth = players.addSettings(new BooleanSetting("Health", "Show health values on nametags.", true));
    private final BooleanSetting playersShowPops = players.addSettings(new BooleanSetting("Show Pops", "Show totem pop count for non-IRC players.", true));
    private final SettingGroup playersInventorys = players.addSettings(new SettingGroup("Inventory", "Settings for player inventory rendering.").toggleable().defaultValue(true));
    private final EnumSetting<InventoryDurabilityMode> playersInventorysMode = playersInventorys.addSettings(new EnumSetting<InventoryDurabilityMode>("Durability", "How to display item durability on nametags.", InventoryDurabilityMode.BAR));
    private final EnumSetting<EnchantRenderPosition> playersInventorysEnchantList = playersInventorys.addSettings(new EnumSetting<EnchantRenderPosition>("Enchant List", "When to show enchantment lists on nametags.", EnchantRenderPosition.BELOW));
    private final BooleanSetting playersHeads = players.addSettings(new BooleanSetting("Player Head", "Show player heads on nametags.", true));
    private final SettingGroup ircGroup = players.addSettings(new SettingGroup("IRC", "Show IRC presence info on the nametag.").toggleable().defaultValue(true));
    private final BooleanSetting ircShowTotems = ircGroup.addSettings(new BooleanSetting("Show Totems", "Display totem counts from IRC.", true));
    private final BooleanSetting ircShowLogo = ircGroup.addSettings(new BooleanSetting("Show Logo", "Display the IRC logo for players present in IRC.", true));

    private final SettingGroup pets = addSettings(new SettingGroup("Pets", "Show owners for pet nametags.").toggleable().defaultValue(true));

    private final BooleanSetting petsColorInheritPlayer = pets.addSettings(new BooleanSetting("Owner Color", "Use the same color for pet nametags as their owner's nametag.", true));
    private final BooleanSetting petsShowFace = pets.addSettings(new BooleanSetting("Show Face", "Shows the owner's face next to pet nametags.", true));

    private final SettingGroup pearls = addSettings(new SettingGroup("Pearls", "Show pearl owner labels.").toggleable().defaultValue(true));
    private final ColorSetting pearlsColorDefault = pearls.addSettings(new ColorSetting("Color", "Color for players without a specific color setting.", 0x00c5b5));
    private final BooleanSetting pearlsColorInheritPlayer = pearls.addSettings(new BooleanSetting("Owner Color", "Use the same color for pearl nametags as their owner's nametag.", true));
    private final BooleanSetting pearlShowIcon = pearls.addSettings(new BooleanSetting("Show Icon", "Renders an ender pearl icon on pearl nametags.", true));
    private final BooleanSetting pearlShowFace = pearls.addSettings(new BooleanSetting("Show Face", "Shows the owner's face next to pearl nametags.", true));
    private final BooleanSetting pearlOwnersSaveToFile = pearls.addSettings(new BooleanSetting("Save", "Save pearl owner names to a file for persistence across sessions.", true));

    private final SettingGroup items = addSettings(new SettingGroup("Items", "Show item nametags for dropped items.").toggleable().defaultValue(true));
    private final BooleanSetting itemsShowIcon = items.addSettings(new BooleanSetting("Show Icon", "Show the item icon next to the item name.", true));
    private final BooleanSetting itemsShowCount = items.addSettings(new BooleanSetting("Count", "Show the item count next to the item name.", true));

    /* ─── constants ─── */

    private static final Minecraft mc = Minecraft.getInstance();
    private static final int TEXT_HEIGHT = 9;
    private static final int PADDING_H = 2;
    private static final int PADDING_V = 1;
    private static final int ITEM_SIZE = 16;
    private static final int ITEM_GAP = 1;
    private static final int HEAD_SIZE = 8;
    private static final int HEAD_GAP = 2;
    private static final int IRC_GAP = 4;
    private static final Identifier ENDER_PEARL_ICON = Identifier.fromNamespaceAndPath("minecraft", "textures/item/ender_pearl.png");
    private static final int PEARL_ICON_SIZE = 8;
    private static final int PEARL_ICON_GAP = 0;
    private static final float PEARL_ICON_SCALE = 1.5f;
    private static final int ITEM_ICON_SIZE = 8;
    private static final int ITEM_ICON_GAP = 2;

    /* ─── pearl persistence ─── */

    private static final int PEARL_OWNER_CACHE_LIMIT = 200;
    private static final long PEARL_OWNER_MIN_SAVE_INTERVAL_MS = 30_000L;

    private final Map<UUID, PearlOwnerEntry> pearlOwnerCache = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> pearlOwnerHints = new ConcurrentHashMap<>();
    private String pearlOwnerWorld = "";
    private boolean pearlOwnerDirty;
    private long lastPearlOwnerSave;

    /* ─── constructor ─── */

    public Nametags() {
        super("Nametags", "Renders enhanced nametags with health, armor, and item info.", Category.RENDER);
        INSTANCE = this;
    }

    @Override
    protected void onDisable() {
        savePearlOwnerCache(true);
    }

    /* ═══════════════════════════════════════════════════════════
     *  Main render event
     * ═══════════════════════════════════════════════════════════ */

    @SubscribeEvent
    private void onRender2D(Render2DEvent event) {
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;

        Camera camera = mc.gameRenderer.getMainCamera();
        Vec3 camPos = camera.position();
        GuiGraphics graphics = event.getGraphics();
        Font font = mc.font;
        float partialTick = event.getPartialTick();

        updatePearlWorldIfNeeded();

        // Sort entities farthest-first so closer nametags render on top
        List<Entity> entities = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            entities.add(entity);
        }
        entities.sort((a, b) -> Double.compare(b.distanceToSqr(camPos), a.distanceToSqr(camPos)));

        for (Entity entity : entities) {
            if (entity instanceof ArmorStand) continue;
            if (entity.isInvisible() && entity != mc.player) continue;

            if (entity instanceof Player player) {
                if (!players.get()) continue;
                // Skip self in first person unless freecam or third person
                if (player == mc.player) {
                    Freecam freecam = Freecam.get();
                    boolean inFreecam = freecam != null && freecam.isActive();
                    boolean inThirdPerson = mc.options.getCameraType() != CameraType.FIRST_PERSON;
                    if (!inFreecam && !inThirdPerson) continue;
                }
                // Respect scoreboard team nametag visibility rules (always show self)
                if (player != mc.player && isNametagHiddenByTeam(player)) continue;
                renderPlayerNametag(graphics, font, camera, camPos, partialTick, player);
            } else if (entity instanceof TamableAnimal tamable) {
                if (!pets.get()) continue;
                renderPetNametag(graphics, font, camera, camPos, partialTick, tamable);
            } else if (entity instanceof ThrownEnderpearl pearl) {
                if (!pearls.get()) continue;
                renderPearlNametag(graphics, font, camera, camPos, partialTick, pearl);
            } else if (entity instanceof ItemEntity itemEntity) {
                if (!items.get()) continue;
                renderItemNametag(graphics, font, camera, camPos, partialTick, itemEntity);
            }
        }

        // ─── Logout spot nametags ───
        LogoutSpots logoutSpots = LogoutSpots.get();
        if (logoutSpots != null && logoutSpots.isEnabled() && players.get()) {
            var spots = logoutSpots.getLogoutSpots();
            if (!spots.isEmpty()) {
                double maxRange = logoutSpots.range.get();
                double maxRangeSq = maxRange * maxRange;
                net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> currentDim =
                        mc.level != null ? mc.level.dimension() : null;

                // Sort farthest-first (consistent with entity nametags)
                List<LogoutSpots.LogoutEntry> sortedSpots = new ArrayList<>(spots.values());
                sortedSpots.sort((a, b) -> Double.compare(
                        b.pos.distanceToSqr(camPos), a.pos.distanceToSqr(camPos)));

                for (LogoutSpots.LogoutEntry entry : sortedSpots) {
                    if (!entry.dimension.equals(currentDim)) continue;
                    if (camPos.distanceToSqr(entry.pos) > maxRangeSq) continue;
                    renderLogoutSpotNametag(graphics, font, camera, camPos, entry);
                }
            }
        }
    }

    /* ═══════════════════════════════════════════════════════════
     *  Player nametag
     * ═══════════════════════════════════════════════════════════ */

    /**
     * Returns {@code true} if the entity's scoreboard team has configured nametag
     * visibility in a way that would hide it from the local player.
     */
    private boolean isNametagHiddenByTeam(Entity entity) {
        PlayerTeam team = entity.getTeam();
        if (team == null) return false;
        Team.Visibility vis = team.getNameTagVisibility();
        return switch (vis) {
            case NEVER -> true;
            case HIDE_FOR_OTHER_TEAMS -> mc.player == null || mc.player.getTeam() != team;
            case HIDE_FOR_OWN_TEAM   -> mc.player != null && mc.player.getTeam() == team;
            default -> false; // ALWAYS
        };
    }

    private void renderPlayerNametag(GuiGraphics graphics, Font font, Camera camera,
                                     Vec3 camPos, float partialTick, Player player) {
        // Project the entity's head position to screen
        double interpX = player.xOld + (player.getX() - player.xOld) * partialTick;
        double interpY = player.yOld + (player.getY() - player.yOld) * partialTick;
        double interpZ = player.zOld + (player.getZ() - player.zOld) * partialTick;
        double headY = interpY + player.getBbHeight() + 0.3;

        Vector3f screen = RenderUtils.worldToScreen(interpX, headY, interpZ, camera);
        if (screen == null) return;

        float scale = vanillaScale(-screen.z);

        // Resolve name color
        int nameColor = resolvePlayerColor(player);

        // Build name text
        String name = player.getName().getString();

        // Health — use IRC data if available (more accurate for remote players)
        float totalHealth = player.getHealth() + player.getAbsorptionAmount();
        IRC.PresenceSnapshot presence = IRC.getPresenceSnapshot(name);
        int ircTotems = 0;
        IRC.PresenceSnapshot ircPresence = presence;
        boolean hasIrc = presence != null;
        if (presence != null) {
            totalHealth = presence.totalHealth();
            ircTotems = presence.totems();
        }

        String healthText = "";
        int healthColor = 0xFFFFFFFF;
        if (playersHealth.get()) {
            healthText = String.format(Locale.ROOT, " %.0f", totalHealth);
            healthColor = healthColor(totalHealth);
        }

        // Measure text line
        int nameWidth = font.width(name);
        int healthWidth = playersHealth.get() ? font.width(healthText) : 0;

        // Totem pops (non-IRC players only)
        int popCount = !hasIrc ? TotemPopTracker.get().getPops(player.getUUID()) : 0;
        boolean showPops = playersShowPops.get() && !hasIrc && popCount > 0;
        String popsText = showPops ? " -" + popCount : "";
        int popsWidth = showPops ? font.width(popsText) : 0;

        // IRC info width
        int ircWidth = 0;
        Identifier ircBrandIcon = (ircGroup.get() && ircShowLogo.get() && hasIrc) ? IRC.getBrandIcon(name) : null;
        boolean showIrcLogo = ircBrandIcon != null;
        boolean showIrcTotems = ircGroup.get() && ircShowTotems.get() && ircTotems > 0;
        String totemText = showIrcTotems ? String.valueOf(ircTotems) : "";
        if (showIrcTotems) ircWidth += IRC_GAP + font.width(totemText);
        if (showIrcLogo) ircWidth += IRC_GAP + IRC.IRC_ICON_SIZE;

        // Player head width
        int headWidth = playersHeads.get() ? HEAD_SIZE + HEAD_GAP : 0;

        int textLineWidth = headWidth + nameWidth + healthWidth + popsWidth + ircWidth;
        int totalWidth = textLineWidth + PADDING_H * 2;

        // Build inventory items — always include all 6 slots so that
        // empty equipment slots keep their positional gap (centered row).
        List<ItemStack> invItems = new ArrayList<>();
        boolean hasAnyItems = false;
        if (playersInventorys.get()) {
            invItems.add(player.getItemBySlot(EquipmentSlot.OFFHAND));
            invItems.add(player.getItemBySlot(EquipmentSlot.HEAD));
            invItems.add(player.getItemBySlot(EquipmentSlot.CHEST));
            invItems.add(player.getItemBySlot(EquipmentSlot.LEGS));
            invItems.add(player.getItemBySlot(EquipmentSlot.FEET));
            invItems.add(player.getItemBySlot(EquipmentSlot.MAINHAND));
            for (ItemStack s : invItems) {
                if (!s.isEmpty()) { hasAnyItems = true; break; }
            }
        }

        int itemsRowWidth = !hasAnyItems ? 0 : invItems.size() * ITEM_SIZE + (invItems.size() - 1) * ITEM_GAP;

        // Enchant text
        List<List<String>> enchantColumns = new ArrayList<>();
        boolean showEnchants = playersInventorys.get() && playersInventorysEnchantList.get() != EnchantRenderPosition.NONE;
        int maxEnchantLines = 0;
        if (showEnchants && hasAnyItems) {
            for (int index = 0; index < invItems.size(); index++) {
                ItemStack stack = invItems.get(index);
                List<String> col = getEnchantShortNames(stack, ircPresence, index);
                enchantColumns.add(col);
                maxEnchantLines = Math.max(maxEnchantLines, col.size());
            }
        }

        // Calculate heights
        int textLineHeight = TEXT_HEIGHT + PADDING_V * 2;
        int itemsRowHeight = !hasAnyItems ? 0 : ITEM_SIZE;
        float enchScale = 0.5f;
        int enchantLineH = (int)(TEXT_HEIGHT * enchScale);
        int enchantHeight = maxEnchantLines > 0 ? maxEnchantLines * enchantLineH : 0;
        boolean enchantAbove = playersInventorysEnchantList.get() == EnchantRenderPosition.ABOVE;

        // Durability % goes on the opposite side from enchant text;
        // when NONE, put it above items so it doesn't overlap the name line
        boolean durabilityAbove = (playersInventorysEnchantList.get() != EnchantRenderPosition.ABOVE);

        // When durability % is BELOW items (enchant ABOVE mode), account for its height
        float durPctScale = 0.5f;
        int durBelowExtra = 0;
        if (!durabilityAbove && playersInventorysMode.get() == InventoryDurabilityMode.PERCENTAGE && hasAnyItems) {
            durBelowExtra = (int)(TEXT_HEIGHT * durPctScale); // durability text height
        }

        int totalHeight = textLineHeight;
        if (hasAnyItems) {
            totalHeight += itemsRowHeight + durBelowExtra;
            if (enchantHeight > 0) totalHeight += 1 + enchantHeight; // 1px gap between items & enchants
            totalHeight += (enchantHeight > 0 || durBelowExtra > 0) ? 2 : 1; // gap before name line
        }

        // Draw — apply scale via pose matrix (vanilla-matching perspective scale)
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(screen.x, screen.y);
        pose.scale(scale, scale);

        int curY = -totalHeight - 4;

        // --- Enchant text (ABOVE items) ---
        if (enchantAbove && enchantHeight > 0 && hasAnyItems) {
            renderEnchantText(graphics, font, invItems, enchantColumns, curY, itemsRowWidth);
            curY += enchantHeight + 1; // 1px gap to items
        }

        // --- Items row ---
        if (hasAnyItems) {
            int itemStartX = -itemsRowWidth / 2;
            renderItemsRow(graphics, font, invItems, itemStartX, curY, durabilityAbove, scale, ircPresence);
            curY += itemsRowHeight + durBelowExtra;
        }

        // --- Enchant text (BELOW items) ---
        if (!enchantAbove && enchantHeight > 0 && hasAnyItems) {
            curY += 1; // 1px gap items -> enchants
            renderEnchantText(graphics, font, invItems, enchantColumns, curY, itemsRowWidth);
            curY += enchantHeight;
        }

        // --- Gap before name line ---
        if (hasAnyItems) {
            curY += (enchantHeight > 0 || durBelowExtra > 0) ? 2 : 1;
        }

        // --- Background (sized to text line width, centered independently) ---
        int bgX = -totalWidth / 2;
        if (colorBackground.isEnabled()) {
            graphics.fill(bgX, curY, bgX + totalWidth, curY + textLineHeight, colorBackground.toARGB());
        }
        drawBackgroundOutline(graphics, bgX, curY, bgX + totalWidth, curY + textLineHeight);

        // --- Player head (vertically centered in textLineHeight) ---
        int textX = bgX + PADDING_H;
        if (playersHeads.get()) {
            PlayerSkin headSkin = ((net.minecraft.client.player.AbstractClientPlayer) player).getSkin();
            if (headSkin != null) {
                pose.pushMatrix();
                pose.translate(0, 0.5f);
                int headDrawY = curY + (textLineHeight - HEAD_SIZE) / 2;
                PlayerFaceRenderer.draw(graphics, headSkin, textX, headDrawY, HEAD_SIZE);
                pose.popMatrix();
            }
            textX += headWidth;
        }

        // --- Name (vertically centered, nudged up 0.5px) ---
        boolean isFakePlayer = player instanceof FakePlayerEntity;
        pose.pushMatrix();
        pose.translate(0, -0.5f);
        int nameDrawY = curY + (textLineHeight - TEXT_HEIGHT) / 2 + 1;
        if (isFakePlayer) {
            drawOutlinedText(graphics, font, Component.literal(name).withStyle(Style.EMPTY.withItalic(true)), textX, nameDrawY, nameColor | 0xFF000000);
        } else {
            drawOutlinedText(graphics, font, name, textX, nameDrawY, nameColor | 0xFF000000);
        }
        textX += nameWidth;

        // --- Health ---
        if (playersHealth.get()) {
            drawOutlinedText(graphics, font, healthText, textX, nameDrawY, healthColor);
            textX += healthWidth;
        }

        // --- Totem pops (non-IRC only) ---
        if (showPops) {
            drawOutlinedText(graphics, font, popsText, textX, nameDrawY, 0xFFFF5555);
            textX += popsWidth;
        }

        // --- IRC info ---
        if (showIrcTotems) {
            textX += IRC_GAP;
            drawOutlinedText(graphics, font, totemText, textX, nameDrawY, 0xFFFFFF55);
            textX += font.width(totemText);
        }
        if (showIrcLogo) {
            textX += IRC_GAP;
            int iconDrawY = curY + (textLineHeight - IRC.IRC_ICON_SIZE) / 2;
            pose.pushMatrix();
            pose.translate(0, 0.5f);
            graphics.blit(RenderPipelines.GUI_TEXTURED, ircBrandIcon,
                    textX, iconDrawY, 0f, 0f,
                    IRC.IRC_ICON_SIZE, IRC.IRC_ICON_SIZE,
                    IRC.BRAND_ICON_SOURCE_SIZE, IRC.BRAND_ICON_SOURCE_SIZE,
                    IRC.BRAND_ICON_SOURCE_SIZE, IRC.BRAND_ICON_SOURCE_SIZE, -1);
            pose.popMatrix();
        }
        pose.popMatrix(); // end text nudge

        pose.popMatrix();
    }

    /* ═══════════════════════════════════════════════════════════
     *  Logout spot nametag
     * ═══════════════════════════════════════════════════════════ */

    private void renderLogoutSpotNametag(GuiGraphics graphics, Font font, Camera camera,
                                         Vec3 camPos, LogoutSpots.LogoutEntry entry) {
        // Project the logout position to screen (add player height + small offset)
        double headY = entry.pos.y + 1.8 + 0.3;
        Vector3f screen = RenderUtils.worldToScreen(entry.pos.x, headY, entry.pos.z, camera);
        if (screen == null) return;

        float scale = vanillaScale(-screen.z);

        // Resolve name color by UUID (player is offline, no entity available)
        int nameColor = resolveColorByUuid(entry.uuid, colorDefault.toARGB() & 0x00FFFFFF);

        String name = entry.name;

        // Health from cached data (use IRC snapshot for any entry that has one)
        float totalHealth = entry.health;
        IRC.PresenceSnapshot ircPresence = entry.ircPresence;
        if (ircPresence != null) {
            totalHealth = ircPresence.totalHealth();
        }

        String healthText = "";
        int healthColor = 0xFFFFFFFF;
        if (playersHealth.get()) {
            healthText = String.format(Locale.ROOT, " %.0f", totalHealth);
            healthColor = healthColor(totalHealth);
        }

        // Totem pops / IRC totems — only use ircPresence totems when the player
        // is actually an IRC user (not when the entry was received from IRC).
        boolean ircUser = !entry.fromIrc && ircPresence != null;
        int ircTotems = ircUser ? ircPresence.totems() : 0;
        int popCount = !ircUser ? entry.totemPops : 0;
        boolean showIrcTotems = ircTotems > 0;
        boolean showPops = popCount > 0;
        String popsText = showIrcTotems ? String.valueOf(ircTotems) : (showPops ? "-" + popCount : "");
        int popsColor = showIrcTotems ? 0xFFFFFF55 : 0xFFFF5555;
        int popsWidth = (showIrcTotems || showPops) ? IRC_GAP + font.width(popsText) : 0;

        // IRC logo — only show when the logged-out player is an IRC user, not when
        // the entry was merely received from an IRC peer's broadcast.
        boolean hasIrc = !entry.fromIrc && ircPresence != null;
        Identifier ircBrandIcon = (ircGroup.get() && ircShowLogo.get() && hasIrc) ? IRC.getBrandIcon(entry.name) : null;
        boolean showIrcLogo = ircBrandIcon != null;
        int ircLogoWidth = showIrcLogo ? IRC_GAP + IRC.IRC_ICON_SIZE : 0;

        // Measure text line
        int nameWidth = font.width(name);
        int healthWidth = playersHealth.get() ? font.width(healthText) : 0;
        int headWidth = playersHeads.get() ? HEAD_SIZE + HEAD_GAP : 0;
        int textLineWidth = headWidth + nameWidth + healthWidth + popsWidth + ircLogoWidth;

        // "Offline" status line
        String offlineLabel = "Offline ";
        String offlineDuration = entry.getOfflineDuration();
        int offlineLineWidth = font.width(offlineLabel) + font.width(offlineDuration);

        int maxLineWidth = Math.max(textLineWidth, offlineLineWidth);
        int totalWidth = maxLineWidth + PADDING_H * 2;

        // Build inventory items from cached equipment
        // Equipment array: [0]=mainhand, [1]=head, [2]=chest, [3]=legs, [4]=feet, [5]=offhand
        // Render order: offhand, head, chest, legs, feet, mainhand (indices 5,1,2,3,4,0)
        List<ItemStack> invItems = new ArrayList<>();
        boolean hasAnyItems = false;
        if (playersInventorys.get()) {
            invItems.add(entry.equipment[5]); // offhand
            invItems.add(entry.equipment[1]); // head
            invItems.add(entry.equipment[2]); // chest
            invItems.add(entry.equipment[3]); // legs
            invItems.add(entry.equipment[4]); // feet
            invItems.add(entry.equipment[0]); // mainhand
            for (ItemStack s : invItems) {
                if (!s.isEmpty()) { hasAnyItems = true; break; }
            }
        }

        int itemsRowWidth = !hasAnyItems ? 0 : invItems.size() * ITEM_SIZE + (invItems.size() - 1) * ITEM_GAP;

        // Enchant text
        List<List<String>> enchantColumns = new ArrayList<>();
        boolean showEnchants = playersInventorys.get() && playersInventorysEnchantList.get() != EnchantRenderPosition.NONE;
        int maxEnchantLines = 0;
        if (showEnchants && hasAnyItems) {
            for (int index = 0; index < invItems.size(); index++) {
                ItemStack stack = invItems.get(index);
                List<String> col = getEnchantShortNames(stack, ircPresence, index);
                enchantColumns.add(col);
                maxEnchantLines = Math.max(maxEnchantLines, col.size());
            }
        }

        // Calculate heights
        int textLineHeight = TEXT_HEIGHT + PADDING_V * 2;
        int offlineLineHeight = TEXT_HEIGHT + PADDING_V * 2;
        int itemsRowHeight = !hasAnyItems ? 0 : ITEM_SIZE;
        float enchScale = 0.5f;
        int enchantLineH = (int)(TEXT_HEIGHT * enchScale);
        int enchantHeight = maxEnchantLines > 0 ? maxEnchantLines * enchantLineH : 0;
        boolean enchantAbove = playersInventorysEnchantList.get() == EnchantRenderPosition.ABOVE;

        boolean durabilityAbove = (playersInventorysEnchantList.get() != EnchantRenderPosition.ABOVE);
        float durPctScale = 0.5f;
        int durBelowExtra = 0;
        if (!durabilityAbove && playersInventorysMode.get() == InventoryDurabilityMode.PERCENTAGE && hasAnyItems) {
            durBelowExtra = (int)(TEXT_HEIGHT * durPctScale);
        }

        int totalHeight = textLineHeight + offlineLineHeight;
        if (hasAnyItems) {
            totalHeight += itemsRowHeight + durBelowExtra;
            if (enchantHeight > 0) totalHeight += 1 + enchantHeight;
            totalHeight += (enchantHeight > 0 || durBelowExtra > 0) ? 2 : 1;
        }

        // Draw
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(screen.x, screen.y);
        pose.scale(scale, scale);

        int curY = -totalHeight - 4;

        // --- Enchant text (ABOVE items) ---
        if (enchantAbove && enchantHeight > 0 && hasAnyItems) {
            renderEnchantText(graphics, font, invItems, enchantColumns, curY, itemsRowWidth);
            curY += enchantHeight + 1;
        }

        // --- Items row ---
        if (hasAnyItems) {
            int itemStartX = -itemsRowWidth / 2;
            renderItemsRow(graphics, font, invItems, itemStartX, curY, durabilityAbove, scale, ircPresence);
            curY += itemsRowHeight + durBelowExtra;
        }

        // --- Enchant text (BELOW items) ---
        if (!enchantAbove && enchantHeight > 0 && hasAnyItems) {
            curY += 1;
            renderEnchantText(graphics, font, invItems, enchantColumns, curY, itemsRowWidth);
            curY += enchantHeight;
        }

        // --- Gap before name line ---
        if (hasAnyItems) {
            curY += (enchantHeight > 0 || durBelowExtra > 0) ? 2 : 1;
        }

        // --- Background (sized to widest content, centered) ---
        int bgX = -totalWidth / 2;
        if (colorBackground.isEnabled()) {
            graphics.fill(bgX, curY, bgX + totalWidth, curY + textLineHeight + offlineLineHeight, colorBackground.toARGB());
        }
        drawBackgroundOutline(graphics, bgX, curY, bgX + totalWidth, curY + textLineHeight + offlineLineHeight);

        // --- Player head (vertically centered in name line) ---
        int textX = -textLineWidth / 2;

        if (playersHeads.get()) {
            PlayerSkin headSkin = resolvePreferredSkin(entry.uuid, entry.name);
            if (headSkin != null) {
                pose.pushMatrix();
                pose.translate(0, 0.5f);
                int headDrawY = curY + (textLineHeight - HEAD_SIZE) / 2;
                PlayerFaceRenderer.draw(graphics, headSkin, textX, headDrawY, HEAD_SIZE);
                pose.popMatrix();
            }
            textX += headWidth;
        }

        // --- Name + health + pops ---
        pose.pushMatrix();
        pose.translate(0, -0.5f);
        int nameDrawY = curY + (textLineHeight - TEXT_HEIGHT) / 2 + 1;
        drawOutlinedText(graphics, font, Component.literal(name).withStyle(Style.EMPTY.withItalic(true)), textX, nameDrawY, nameColor | 0xFF000000);
        textX += nameWidth;

        if (playersHealth.get()) {
            drawOutlinedText(graphics, font, healthText, textX, nameDrawY, healthColor);
            textX += healthWidth;
        }

        if (showIrcTotems || showPops) {
            textX += IRC_GAP;
            drawOutlinedText(graphics, font, popsText, textX, nameDrawY, popsColor);
            textX += font.width(popsText);
        }
        if (showIrcLogo) {
            textX += IRC_GAP;
            int iconDrawY = curY + (textLineHeight - IRC.IRC_ICON_SIZE) / 2;
            pose.pushMatrix();
            pose.translate(0, 0.5f);
            graphics.blit(RenderPipelines.GUI_TEXTURED, ircBrandIcon,
                    textX, iconDrawY, 0f, 0f,
                    IRC.IRC_ICON_SIZE, IRC.IRC_ICON_SIZE,
                    IRC.BRAND_ICON_SOURCE_SIZE, IRC.BRAND_ICON_SOURCE_SIZE,
                    IRC.BRAND_ICON_SOURCE_SIZE, IRC.BRAND_ICON_SOURCE_SIZE, -1);
            pose.popMatrix();
        }
        pose.popMatrix();

        // --- "Offline" status line ---
        curY += textLineHeight;
        int offlineX = -offlineLineWidth / 2;
        int offlineDrawY = curY + (offlineLineHeight - TEXT_HEIGHT) / 2 + 1;
        pose.pushMatrix();
        pose.translate(0, -0.5f);
        drawOutlinedText(graphics, font, offlineLabel, offlineX, offlineDrawY, 0xFFFF5555);
        drawOutlinedText(graphics, font, offlineDuration, offlineX + font.width(offlineLabel), offlineDrawY, 0xFFAAAAAA);
        pose.popMatrix();

        pose.popMatrix();
    }

    /* ═══════════════════════════════════════════════════════════
     *  Items row rendering
     * ═══════════════════════════════════════════════════════════ */

    private void renderItemsRow(GuiGraphics graphics, Font font,
                                List<ItemStack> items, int startX, int startY,
                                boolean durabilityAbove, float outerScale,
                                IRC.PresenceSnapshot ircPresence) {
        int x = startX;
        float pctScale = 0.5f;
        Matrix3x2fStack pose = graphics.pose();
        for (int idx = 0; idx < items.size(); idx++) {
            ItemStack stack = items.get(idx);

            // Skip rendering for empty slots but still advance x to preserve spacing
            if (stack.isEmpty()) {
                x += ITEM_SIZE + ITEM_GAP;
                continue;
            }

            // Render item in nametag coordinate space (scales with distance like text)
            RenderUtils.forceDirectRenderItems = true;
            graphics.renderItem(stack, x, startY);
            RenderUtils.forceDirectRenderItems = false;

            // Item count — bottom-right corner, matching vanilla overlay style
            int count = stack.getCount();
            if (count > 1) {
                String countText = String.valueOf(count);
                float countScale = 1.0f;
                int ctw = (int) (font.width(countText) * countScale);
                int cx = x + ITEM_SIZE - ctw;
                int cy = startY + ITEM_SIZE - (int) (TEXT_HEIGHT * countScale);
                pose.pushMatrix();
                pose.translate(cx, cy);
                pose.scale(countScale, countScale);
                drawOutlinedText(graphics, font, countText, 0, 0, 0xFFFFFFFF);
                pose.popMatrix();
            }

            // Resolve durability — prefer IRC data, fall back to server ItemStack
            int maxDmg = -1;
            int damage = -1;
            int[] ircDurability = ircPresence != null ? ircPresence.getRenderedDurability(idx, stack) : null;
            if (ircDurability != null) {
                damage = ircDurability[0];
                maxDmg = ircDurability[1];
            } else if (stack.getMaxDamage() > 0) {
                maxDmg = stack.getMaxDamage();
                damage = stack.getDamageValue();
            }

            if (maxDmg > 0 && damage > 0) {
                int remaining = maxDmg - damage;
                if (playersInventorysMode.get() == InventoryDurabilityMode.BAR) {
                    renderDurabilityBar(graphics, remaining, maxDmg, x, startY);
                } else if (playersInventorysMode.get() == InventoryDurabilityMode.PERCENTAGE) {
                    int pct = (int) ((float) remaining / maxDmg * 100);
                    String pctText = pct + "%";
                    int tw = (int) (font.width(pctText) * pctScale);
                    int px = x + ITEM_SIZE / 2 - tw / 2;
                    int py = durabilityAbove
                            ? startY - (int) (TEXT_HEIGHT * pctScale) - 1
                            : startY + ITEM_SIZE;
                    pose.pushMatrix();
                    pose.translate(px, py);
                    pose.scale(pctScale, pctScale);
                    drawOutlinedText(graphics, font, pctText, 0, 0, durabilityColor(remaining, maxDmg));
                    pose.popMatrix();
                }
            }
            x += ITEM_SIZE + ITEM_GAP;
        }
    }

    private void renderDurabilityBar(GuiGraphics graphics, int remaining, int maxDmg, int x, int y) {
        float ratio = (float) remaining / maxDmg;
        int barWidth = Math.round(13 * ratio);
        if (barWidth == 0 && remaining > 0) barWidth = 1;

        int barX = x + 2;
        int barY = y + 13;
        graphics.fill(barX, barY, barX + 13, barY + 2, 0xFF000000);
        graphics.fill(barX, barY, barX + barWidth, barY + 1, durabilityColor(remaining, maxDmg));
    }

    private static int durabilityColor(int remaining, int max) {
        float ratio = (float) remaining / max;
        // Piecewise through yellow: red(0) → yellow(0.5) → green(1)
        int r, g;
        if (ratio <= 0.5f) {
            r = 255;
            g = (int) (255 * ratio * 2f);
        } else {
            r = (int) (255 * (1f - ratio) * 2f);
            g = 255;
        }
        return 0xFF000000 | (r << 16) | (g << 8);
    }

    /* ═══════════════════════════════════════════════════════════
     *  Enchantment text rendering
     * ═══════════════════════════════════════════════════════════ */

    private void renderEnchantText(GuiGraphics graphics, Font font,
                                   List<ItemStack> items, List<List<String>> enchantColumns,
                                   int curY, int totalItemsWidth) {
        if (enchantColumns.isEmpty()) return;
        int itemStartX = -totalItemsWidth / 2;
        float enchScale = 0.5f;
        int enchLineH = (int)(TEXT_HEIGHT * enchScale);
        Matrix3x2fStack pose = graphics.pose();

        for (int col = 0; col < enchantColumns.size(); col++) {
            List<String> ench = enchantColumns.get(col);
            int itemCenterX = itemStartX + col * (ITEM_SIZE + ITEM_GAP) + ITEM_SIZE / 2;

            for (int row = 0; row < ench.size(); row++) {
                String text = ench.get(row);
                int tw = (int) (font.width(text) * enchScale);
                int tx = itemCenterX - tw / 2;
                int ty = curY + row * enchLineH;

                pose.pushMatrix();
                pose.translate(tx, ty);
                pose.scale(enchScale, enchScale);
                drawOutlinedText(graphics, font, text, 0, 0, 0xFFFFFFFF);
                pose.popMatrix();
            }
        }
    }

    private static final java.util.Set<String> PROTECTION_ENCHANTS = java.util.Set.of(
            "protection", "fire_protection", "blast_protection", "projectile_protection"
    );

    private List<String> getEnchantShortNames(ItemStack stack, IRC.PresenceSnapshot ircPresence, int renderIndex) {
        if (ircPresence != null) {
            List<IRC.PresenceEnchantmentSnapshot> remoteEnchantments = ircPresence.getRenderedEnchantments(renderIndex, stack);
            if (!remoteEnchantments.isEmpty()) {
                List<String> result = new ArrayList<>();
                for (IRC.PresenceEnchantmentSnapshot enchantment : remoteEnchantments) {
                    String key = enchantment.id();
                    String shortKey = key;
                    int colon = shortKey.indexOf(':');
                    if (colon >= 0) shortKey = shortKey.substring(colon + 1);
                    if (!PROTECTION_ENCHANTS.contains(shortKey)) continue;
                    result.add(abbreviateEnchant(key) + enchantment.level());
                }
                if (!result.isEmpty()) return result;
                // IRC data had enchantments but none were protection — fall through to local
            }
        }

        List<String> result = new ArrayList<>();
        if (stack.isEmpty() || mc.level == null) return result;

        ItemEnchantments enchantments = stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        if (enchantments.isEmpty()) return result;

        for (var entry : enchantments.entrySet()) {
            int level = entry.getIntValue();
            String key = entry.getKey().unwrapKey()
                .map(k -> k.identifier().toString())
                .orElse(entry.getKey().getRegisteredName());
            String shortKey = key;
            int colon = shortKey.indexOf(':');
            if (colon >= 0) shortKey = shortKey.substring(colon + 1);
            if (!PROTECTION_ENCHANTS.contains(shortKey)) continue;
            result.add(abbreviateEnchant(key) + level);
        }

        return result;
    }

    @SuppressWarnings("java:S131") // switch default
    private static String abbreviateEnchant(String fullKey) {
        String name = fullKey;
        int colon = name.indexOf(':');
        if (colon >= 0) name = name.substring(colon + 1);

        return switch (name) {
            case "protection" -> "Pro";
            case "fire_protection" -> "Fire";
            case "blast_protection" -> "Bla";
            case "projectile_protection" -> "Proj";
            default -> {
                String clean = name.replace("_", "");
                yield clean.length() >= 3
                        ? clean.substring(0, 1).toUpperCase() + clean.substring(1, 3)
                        : clean.toUpperCase();
            }
        };
    }

    /* ═══════════════════════════════════════════════════════════
     *  Pet nametag
     * ═══════════════════════════════════════════════════════════ */

    private void renderPetNametag(GuiGraphics graphics, Font font, Camera camera,
                                  Vec3 camPos, float partialTick, TamableAnimal tamable) {
        if (!tamable.isTame()) return;

        double interpX = tamable.xOld + (tamable.getX() - tamable.xOld) * partialTick;
        double interpY = tamable.yOld + (tamable.getY() - tamable.yOld) * partialTick;
        double interpZ = tamable.zOld + (tamable.getZ() - tamable.zOld) * partialTick;
        double headY = interpY + tamable.getBbHeight() + 0.3;

        Vector3f screen = RenderUtils.worldToScreen(interpX, headY, interpZ, camera);
        if (screen == null) return;

        float scale = vanillaScale(-screen.z);

        String petName = tamable.hasCustomName() ? tamable.getCustomName().getString() :
                tamable.getType().getDescription().getString();

        LivingEntity owner = tamable.getOwner();
        String ownerName = owner != null ? owner.getName().getString() : "???";
        String displayText = petName + " (" + ownerName + ")";

        int color;
        if (petsColorInheritPlayer.get() && owner instanceof Player ownerPlayer) {
            color = resolvePlayerColor(ownerPlayer);
        } else {
            color = Colors.get().playerColor.toARGB() & 0x00FFFFFF;
        }

        // Resolve face skin using online info first, then SkinCache fallback
        PlayerSkin faceSkin = null;
        if (petsShowFace.get()) {
            UUID faceUuid = owner != null ? owner.getUUID() : null;
            if (faceUuid == null) {
                @Nullable EntityReference<LivingEntity> ownerRef = tamable.getOwnerReference();
                if (ownerRef != null) faceUuid = ownerRef.getUUID();
            }
            if (faceUuid != null) faceSkin = resolvePreferredSkin(faceUuid, ownerName);
        }

        boolean showFace = faceSkin != null;
        int faceWidth = showFace ? HEAD_SIZE + HEAD_GAP : 0;
        int textWidth = font.width(displayText);
        int totalWidth = faceWidth + textWidth + PADDING_H * 2;
        int totalHeight = TEXT_HEIGHT + PADDING_V * 2;

        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(screen.x, screen.y);
        pose.scale(scale, scale);

        int drawX = -totalWidth / 2;
        int drawY = -totalHeight - 4;

        if (colorBackground.isEnabled()) {
            graphics.fill(drawX, drawY, drawX + totalWidth, drawY + totalHeight, colorBackground.toARGB());
        }

        int cx = drawX + PADDING_H;
        int cy = drawY + PADDING_V;

        // Owner face
        if (showFace) {
            pose.pushMatrix();
            pose.translate(0, 0.5f);
            PlayerFaceRenderer.draw(graphics, faceSkin, cx, cy, HEAD_SIZE);
            pose.popMatrix();
            cx += HEAD_SIZE + HEAD_GAP;
        }

        // Pet display text
        pose.pushMatrix();
        pose.translate(0, -0.5f);
        drawOutlinedText(graphics, font, displayText, cx, cy + 1, color | 0xFF000000);
        pose.popMatrix();

        pose.popMatrix();
    }

    /* ═══════════════════════════════════════════════════════════
     *  Pearl nametag
     * ═══════════════════════════════════════════════════════════ */

    private void renderPearlNametag(GuiGraphics graphics, Font font, Camera camera,
                                    Vec3 camPos, float partialTick, ThrownEnderpearl pearl) {
        double interpX = pearl.xOld + (pearl.getX() - pearl.xOld) * partialTick;
        double interpY = pearl.yOld + (pearl.getY() - pearl.yOld) * partialTick;
        double interpZ = pearl.zOld + (pearl.getZ() - pearl.zOld) * partialTick;
        double headY = interpY + pearl.getBbHeight() + 0.3;

        Vector3f screen = RenderUtils.worldToScreen(interpX, headY, interpZ, camera);
        if (screen == null) return;

        float scale = vanillaScale(-screen.z);

        // Resolve owner — live entity first, then cache
        Entity ownerEntity = pearl.getOwner();
        Player ownerPlayer = null;
        String ownerName;
        if (ownerEntity != null) {
            ownerName = ownerEntity.getName().getString();
            cachePearlOwner(pearl.getUUID(), ownerEntity.getUUID(), ownerName);
            if (ownerEntity instanceof Player p) ownerPlayer = p;
        } else {
            PearlOwnerEntry cached = pearlOwnerCache.get(pearl.getUUID());
            if (cached != null) {
                ownerName = cached.ownerName;
                // Try to resolve player from world by UUID
                if (cached.ownerUuid != null && mc.level != null) {
                    Player found = mc.level.getPlayerByUUID(cached.ownerUuid);
                    if (found != null) ownerPlayer = found;
                }
            } else {
                ownerName = "Unknown";
            }
        }

        int nameColor;
        if (pearlsColorInheritPlayer.get()) {
            if (ownerPlayer != null) {
                nameColor = resolvePlayerColor(ownerPlayer);
            } else {
                // Fallback: resolve friend/enemy by cached UUID
                PearlOwnerEntry colorEntry = pearlOwnerCache.get(pearl.getUUID());
                UUID colorUuid = colorEntry != null ? colorEntry.ownerUuid : null;
                nameColor = resolveColorByUuid(colorUuid, pearlsColorDefault.toARGB() & 0x00FFFFFF);
            }
        } else {
            nameColor = pearlsColorDefault.toARGB() & 0x00FFFFFF;
        }

        // Resolve face skin using online info first, then SkinCache fallback
        PlayerSkin faceSkin = null;
        if (pearlShowFace.get()) {
            UUID faceUuid = ownerPlayer != null ? ownerPlayer.getUUID() : null;
            if (faceUuid == null) {
                PearlOwnerEntry faceEntry = pearlOwnerCache.get(pearl.getUUID());
                if (faceEntry != null) faceUuid = faceEntry.ownerUuid;
            }
            if (faceUuid != null) faceSkin = resolvePreferredSkin(faceUuid, ownerName);
        }

        // Layout: [pearl_icon] [face] OwnerName
        boolean showIcon = pearlShowIcon.get();
        boolean showFace = faceSkin != null;
        int iconWidth = showIcon ? (int)(PEARL_ICON_SIZE * PEARL_ICON_SCALE) + PEARL_ICON_GAP : 0;
        int faceWidth = showFace ? HEAD_SIZE + HEAD_GAP : 0;
        int textWidth = font.width(ownerName);
        int totalWidth = iconWidth + faceWidth + textWidth + PADDING_H * 2;
        int totalHeight = TEXT_HEIGHT + PADDING_V * 2;

        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(screen.x, screen.y);
        pose.scale(scale, scale);

        int drawX = -totalWidth / 2;
        int drawY = -totalHeight - 4;

        if (colorBackground.isEnabled()) {
            graphics.fill(drawX, drawY, drawX + totalWidth, drawY + totalHeight, colorBackground.toARGB());
        }

        int cx = drawX + PADDING_H;
        int cy = drawY + PADDING_V;

        // Pearl icon (1.5x scaled from center, vertically centered)
        int pearlVisualSize = (int)(PEARL_ICON_SIZE * PEARL_ICON_SCALE);
        if (showIcon) {
            int pearlCenterX = cx + PEARL_ICON_SIZE / 2;
            int pearlCenterY = drawY + totalHeight / 2;
            pose.pushMatrix();
            pose.translate(pearlCenterX, pearlCenterY);
            pose.scale(PEARL_ICON_SCALE, PEARL_ICON_SCALE);
            graphics.blit(RenderPipelines.GUI_TEXTURED, ENDER_PEARL_ICON,
                    -PEARL_ICON_SIZE / 2, -PEARL_ICON_SIZE / 2, 0f, 0f,
                    PEARL_ICON_SIZE, PEARL_ICON_SIZE,
                    PEARL_ICON_SIZE, PEARL_ICON_SIZE);
            pose.popMatrix();
            cx += pearlVisualSize + PEARL_ICON_GAP;
        }

        // Player face
        if (showFace) {
            pose.pushMatrix();
            pose.translate(0, 0.5f);
            PlayerFaceRenderer.draw(graphics, faceSkin, cx, cy, HEAD_SIZE);
            pose.popMatrix();
            cx += HEAD_SIZE + HEAD_GAP;
        }

        // Owner name
        pose.pushMatrix();
        pose.translate(0, -0.5f);
        drawOutlinedText(graphics, font, ownerName, cx, cy + 1, nameColor | 0xFF000000);
        pose.popMatrix();

        pose.popMatrix();
    }

    private PlayerSkin resolvePreferredSkin(UUID uuid, String nameHint) {
        PlayerSkin onlineSkin = null;
        if (mc.player != null && mc.player.connection != null) {
            PlayerInfo info = mc.player.connection.getPlayerInfo(uuid);
            if (info != null) {
                onlineSkin = info.getSkin();
                if (onlineSkin != null && onlineSkin.body() instanceof ClientAsset.DownloadedTexture) {
                    return onlineSkin;
                }
            }
        }

        PlayerSkin cached = SkinCache.get().getCached(uuid);
        if (cached != null) return cached;

        if (nameHint != null && !nameHint.isBlank() && !"???".equals(nameHint) && !"Unknown".equalsIgnoreCase(nameHint)) {
            return SkinCache.get().lookup(uuid, nameHint).get();
        }

        return onlineSkin;
    }

    /* ═══════════════════════════════════════════════════════════
     *  Item nametag
     * ═══════════════════════════════════════════════════════════ */

    private void renderItemNametag(GuiGraphics graphics, Font font, Camera camera,
                                   Vec3 camPos, float partialTick, ItemEntity itemEntity) {
        double interpX = itemEntity.xOld + (itemEntity.getX() - itemEntity.xOld) * partialTick;
        double interpY = itemEntity.yOld + (itemEntity.getY() - itemEntity.yOld) * partialTick;
        double interpZ = itemEntity.zOld + (itemEntity.getZ() - itemEntity.zOld) * partialTick;
        double headY = interpY + itemEntity.getBbHeight() + 0.3;

        Vector3f screen = RenderUtils.worldToScreen(interpX, headY, interpZ, camera);
        if (screen == null) return;

        float scale = vanillaScale(-screen.z);

        ItemStack stack = itemEntity.getItem();
        String itemName = stack.getHoverName().getString();
        int count = stack.getCount();

        int nameColor = Colors.get().itemColor.toARGB() | 0xFF000000;
        boolean showCount = itemsShowCount.get() && count > 1;
        String countText = showCount ? " x" + count : "";
        int countColor = nameColor;

        boolean showIcon = itemsShowIcon.get();
        int iconWidth = showIcon ? ITEM_ICON_SIZE + ITEM_ICON_GAP : 0;
        int textWidth = font.width(itemName) + (showCount ? font.width(countText) : 0);
        int totalWidth = iconWidth + textWidth + PADDING_H * 2;
        int totalHeight = TEXT_HEIGHT + PADDING_V * 2;

        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(screen.x, screen.y);
        pose.scale(scale, scale);

        int drawX = -totalWidth / 2;
        int drawY = -totalHeight - 4;

        if (colorBackground.isEnabled()) {
            graphics.fill(drawX, drawY, drawX + totalWidth, drawY + totalHeight, colorBackground.toARGB());
        }

        int cx = drawX + PADDING_H;
        int cy = drawY + PADDING_V;

        if (showIcon) {
            float iconScale = ITEM_ICON_SIZE / 16.0f;
            int iconY = cy + (TEXT_HEIGHT - ITEM_ICON_SIZE) / 2;
            // Render item icon scaled to ITEM_ICON_SIZE in nametag coordinate space
            pose.pushMatrix();
            pose.translate(cx, iconY);
            pose.scale(iconScale, iconScale);
            RenderUtils.forceDirectRenderItems = true;
            graphics.renderItem(stack, 0, 0);
            RenderUtils.forceDirectRenderItems = false;
            pose.popMatrix();
            cx += ITEM_ICON_SIZE + ITEM_ICON_GAP;
        }

        pose.pushMatrix();
        pose.translate(0, -0.5f);
        drawOutlinedText(graphics, font, itemName, cx, cy + 1, nameColor);
        if (showCount) {
            cx += font.width(itemName);
            drawOutlinedText(graphics, font, countText, cx, cy + 1, countColor);
        }
        pose.popMatrix();

        pose.popMatrix();
    }

    /* ═══════════════════════════════════════════════════════════
     *  Outline helpers — text draws stay vanilla; outline is drawn
     *  as a rectangle border around the nametag background.
     * ═══════════════════════════════════════════════════════════ */

    private void drawOutlinedText(GuiGraphics graphics, Font font, String text, int x, int y, int color) {
        graphics.drawString(font, text, x, y, color, true);
    }

    private void drawOutlinedText(GuiGraphics graphics, Font font, Component text, int x, int y, int color) {
        graphics.drawString(font, text, x, y, color, true);
    }

    /** Draw a rectangular outline of the given thickness OUTSIDE the rect [x1,y1)-(x2,y2). */
    private void drawBackgroundOutline(GuiGraphics graphics, int x1, int y1, int x2, int y2) {
        if (!outline.get()) return;
        int w = outlineWidth.get().intValue();
        int color = outlineColor.toARGB();
        // top
        graphics.fill(x1 - w, y1 - w, x2 + w, y1, color);
        // bottom
        graphics.fill(x1 - w, y2, x2 + w, y2 + w, color);
        // left
        graphics.fill(x1 - w, y1, x1, y2, color);
        // right
        graphics.fill(x2, y1, x2 + w, y2, color);
    }

    /* ═══════════════════════════════════════════════════════════
     *  Color resolution
     * ═══════════════════════════════════════════════════════════ */

    private int resolvePlayerColor(Player player) {
        Colors colors = Colors.get();
        if (player == mc.player) {
            return colors.selfColor.toARGB() & 0x00FFFFFF;
        }
        RelationsConfig rc = RelationsConfig.get();
        if (rc.isFriend(player)) {
            return colors.friendColor.toARGB() & 0x00FFFFFF;
        }
        if (rc.isEnemy(player)) {
            return colors.enemyColor.toARGB() & 0x00FFFFFF;
        }
        return colors.playerColor.toARGB() & 0x00FFFFFF;
    }

    /**
     * Resolve friend/enemy color by UUID when no Player object is available.
     */
    private int resolveColorByUuid(UUID uuid, int fallback) {
        if (uuid == null) return fallback;
        RelationsConfig rc = RelationsConfig.get();
        RelationsConfig.RelationEntry entry = rc.getByUuid(uuid);
        if (entry != null) {
            if (entry.getType() == RelationsConfig.RelationType.FRIEND) {
                return Colors.get().friendColor.toARGB() & 0x00FFFFFF;
            }
            if (entry.getType() == RelationsConfig.RelationType.ENEMY) {
                return Colors.get().enemyColor.toARGB() & 0x00FFFFFF;
            }
        }
        return fallback;
    }

    /* ═══════════════════════════════════════════════════════════
     *  Utility methods
     * ═══════════════════════════════════════════════════════════ */

    /**
     * Compute a GUI-space scale that exactly matches vanilla's 0.025-world-unit
     * nametag size after perspective projection.  The nametag shrinks naturally
     * with distance just like a vanilla name plate.
     *
     * @param depth positive distance along the camera's forward axis (i.e. {@code -cameraSpaceZ})
     */
    private float vanillaScale(float depth) {
        float halfFov = (float) Math.toRadians(RenderUtils.lastFov * 0.5);
        float tanHalf = (float) Math.tan(halfFov);
        int guiH = mc.getWindow().getGuiScaledHeight();
        float scale = 0.025f * guiH / (2.0f * Math.max(depth, 0.1f) * tanHalf);
        return Math.max(scale, minScale.get());
    }

    private static int healthColor(float health) {
        float t = Math.max(0f, Math.min(1f, health / 20f));
        int rgb = java.awt.Color.HSBtoRGB(t / 3f, 1f, 1f);
        return 0xFF000000 | (rgb & 0x00FFFFFF);
    }

    /* ═══════════════════════════════════════════════════════════
     *  Pearl owner persistence (v0-compatible per-world JSON)
     * ═══════════════════════════════════════════════════════════ */

    private void cachePearlOwner(UUID pearlUuid, UUID ownerUuid, String ownerName) {
        if (ownerName == null || ownerName.isBlank()) ownerName = ownerUuid.toString();
        PearlOwnerEntry existing = pearlOwnerCache.get(pearlUuid);
        if (existing != null && ownerUuid.equals(existing.ownerUuid) && ownerName.equals(existing.ownerName)) return;
        pearlOwnerCache.put(pearlUuid, new PearlOwnerEntry(ownerUuid, ownerName, System.currentTimeMillis()));
        pearlOwnerDirty = true;
        trimPearlOwnerCache();
        savePearlOwnerCache(false);
    }

    private void trimPearlOwnerCache() {
        int overflow = pearlOwnerCache.size() - PEARL_OWNER_CACHE_LIMIT;
        if (overflow <= 0) return;
        List<Map.Entry<UUID, PearlOwnerEntry>> entries = new ArrayList<>(pearlOwnerCache.entrySet());
        entries.sort(Comparator.comparingLong(e -> e.getValue().lastSeen));
        for (int i = 0; i < overflow && i < entries.size(); i++) {
            pearlOwnerCache.remove(entries.get(i).getKey());
        }
    }

    private void updatePearlWorldIfNeeded() {
        String newWorld = getFileWorldName();
        if (Objects.equals(newWorld, pearlOwnerWorld)) return;

        if (!pearlOwnerWorld.isEmpty()) savePearlOwnerCache(true);

        pearlOwnerCache.clear();
        pearlOwnerHints.clear();
        pearlOwnerDirty = false;
        pearlOwnerWorld = newWorld;
        lastPearlOwnerSave = 0L;

        if (!pearlOwnerWorld.isEmpty()) loadPearlOwnerCache();
    }

    private void loadPearlOwnerCache() {
        if (!pearlOwnersSaveToFile.get()) return;
        Path file = getPearlOwnerCacheFile();
        if (file == null || !Files.exists(file)) return;

        try {
            CompoundTag root = NbtIo.read(file);
            pearlOwnerCache.clear();
            if (root != null) {
                ListTag list = root.getListOrEmpty("pearls");
                for (int i = 0; i < list.size(); i++) {
                    CompoundTag tag = list.getCompoundOrEmpty(i);
                    String pearlStr = tag.getStringOr("pearlUuid", null);
                    String ownerStr = tag.getStringOr("ownerUuid", null);
                    String ownerName = tag.getStringOr("ownerName", null);
                    long lastSeen = tag.getLong("lastSeen").orElse(0L);
                    if (pearlStr == null || ownerStr == null || ownerName == null) continue;
                    try {
                        pearlOwnerCache.put(UUID.fromString(pearlStr), new PearlOwnerEntry(UUID.fromString(ownerStr), ownerName, lastSeen));
                    } catch (IllegalArgumentException ignored) {}
                }
            }
            pearlOwnerDirty = false;
            lastPearlOwnerSave = System.currentTimeMillis();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private volatile boolean pearlSaveInProgress;

    private void savePearlOwnerCache(boolean force) {
        if (!pearlOwnersSaveToFile.get() || !pearlOwnerDirty || pearlOwnerWorld.isEmpty()) return;

        long now = System.currentTimeMillis();
        if (!force && now - lastPearlOwnerSave < PEARL_OWNER_MIN_SAVE_INTERVAL_MS) return;
        if (pearlSaveInProgress) return;

        Path file = getPearlOwnerCacheFile();
        if (file == null) return;

        // Mark saved early to prevent re-entry; next cachePearlOwner will re-dirty if needed
        pearlOwnerDirty = false;
        lastPearlOwnerSave = now;

        // Snapshot the cache (ConcurrentHashMap iteration is safe)
        Map<UUID, PearlOwnerEntry> snapshot = new HashMap<>(pearlOwnerCache);

        Runnable writeTask = () -> {
            pearlSaveInProgress = true;
            try {
                Files.createDirectories(file.getParent());

                CompoundTag root = new CompoundTag();
                ListTag list = new ListTag();
                for (Map.Entry<UUID, PearlOwnerEntry> entry : snapshot.entrySet()) {
                    PearlOwnerEntry poe = entry.getValue();
                    if (poe == null || poe.ownerUuid == null) continue;
                    CompoundTag tag = new CompoundTag();
                    tag.putString("pearlUuid", entry.getKey().toString());
                    tag.putString("ownerUuid", poe.ownerUuid.toString());
                    tag.putString("ownerName", poe.ownerName != null ? poe.ownerName : "Unknown");
                    tag.putLong("lastSeen", poe.lastSeen);
                    list.add(tag);
                }
                root.put("pearls", list);

                NbtIo.write(root, file);
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                pearlSaveInProgress = false;
            }
        };

        if (force) {
            writeTask.run(); // synchronous on module disable so data is not lost
        } else {
            CompletableFuture.runAsync(writeTask);
        }
    }

    private Path getPearlOwnerCacheFile() {
        if (pearlOwnerWorld.isEmpty()) return null;
        return mc.gameDirectory.toPath().resolve("hackware").resolve("servers").resolve(pearlOwnerWorld).resolve("pearls.nbt");
    }

    private static String getFileWorldName() {
        if (mc.isLocalServer() && mc.getSingleplayerServer() != null) {
            return mc.getSingleplayerServer().getWorldData().getLevelName();
        }
        if (mc.getCurrentServer() != null) {
            return mc.getCurrentServer().ip.replace(':', '_');
        }
        return "";
    }

    /* ─── pearl persistence inner classes ─── */

    private static class PearlOwnerEntry {
        final UUID ownerUuid;
        final String ownerName;
        final long lastSeen;

        PearlOwnerEntry(UUID ownerUuid, String ownerName, long lastSeen) {
            this.ownerUuid = ownerUuid;
            this.ownerName = ownerName;
            this.lastSeen = lastSeen;
        }
    }

}
