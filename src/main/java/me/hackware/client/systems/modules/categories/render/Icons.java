package me.hackware.client.systems.modules.categories.render;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.local.PlaySoundEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.render.Render2DEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrowableItemProjectile;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix3x2fStack;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Renders item-icon markers in world for notable events: ender-pearl throws,
 * chorus-fruit teleports, and firework rocket launches. Each icon shows the
 * pack-styled item icon over a colored circular background, fades out over
 * its configured duration, and stays anchored at the event position.
 *
 * Detection:
 *   - Pearls & fireworks: ClientboundAddEntityPacket (initial spawn position).
 *   - Chorus / enderman teleport: PlaySoundEvent.
 */
public class Icons extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    /* ─── settings ─── */

    private final NumberSetting<Float> scale = addSettings(new NumberSetting<Float>("Scale", "Overall icon scale multiplier.", 1.0f).min(0.25f).max(4.0f).step(0.05f));
    private final BooleanSetting dynamicSize = addSettings(new BooleanSetting("Dynamic Size", "Scale icons by distance so further icons appear smaller.", true));
    private final NumberSetting<Float> dynamicReference = addSettings(new NumberSetting<Float>("Reference Distance", "Distance (blocks) at which icons are full size when Dynamic Size is on.", 16.0f).min(2.0f).max(64.0f).step(1.0f)
        .visible(dynamicSize::get));
    private final NumberSetting<Float> dynamicMin = addSettings(new NumberSetting<Float>("Min Scale", "Smallest scale multiplier applied to far-away icons.", 0.25f).min(0.05f).max(1.0f).step(0.05f)
        .visible(dynamicSize::get));
    private final NumberSetting<Float> dynamicMax = addSettings(new NumberSetting<Float>("Max Scale", "Largest scale multiplier applied to close-up icons.", 2.5f).min(1.0f).max(5.0f).step(0.05f)
        .visible(dynamicSize::get));

    private final SettingGroup pearls = addSettings(new SettingGroup("Pearls", "Show an ender-pearl icon when a pearl is thrown.").toggleable().defaultValue(true));
    private final ColorSetting pearlColor = pearls.addSettings(new ColorSetting("Color", "Pearl icon background color.", 0x1E8359).alpha().defaultAlpha(0xFF));
    private final NumberSetting<Integer> pearlDuration = pearls.addSettings(new NumberSetting<Integer>("Duration", "How long the pearl icon stays visible (ms).", 1500).min(250).max(10_000).step(50));

    private final SettingGroup chorus = addSettings(new SettingGroup("Chorus", "Show a chorus-fruit icon when a chorus teleport happens nearby.").toggleable().defaultValue(true));
    private final ColorSetting chorusColor = chorus.addSettings(new ColorSetting("Color", "Chorus icon background color.", 0xC093D4).alpha().defaultAlpha(0xFF));
    private final NumberSetting<Integer> chorusDuration = chorus.addSettings(new NumberSetting<Integer>("Duration", "How long the chorus icon stays visible (ms).", 1500).min(250).max(10_000).step(50));

    private final SettingGroup fireworks = addSettings(new SettingGroup("Fireworks", "Show a firework-rocket icon when a rocket is used.").toggleable().defaultValue(true));
    private final ColorSetting fireworkColor = fireworks.addSettings(new ColorSetting("Color", "Firework icon background color.", 0xE05A3A).alpha().defaultAlpha(0xFF));
    private final NumberSetting<Integer> fireworkDuration = fireworks.addSettings(new NumberSetting<Integer>("Duration", "How long the firework icon stays visible (ms).", 2000).min(250).max(10_000).step(50));

    private final SettingGroup splash = addSettings(new SettingGroup("Splash", "Show a splash-potion icon (tinted with the potion's color) when one is thrown.").toggleable().defaultValue(true));
    private final BooleanSetting splashIncludeLingering = splash.addSettings(new BooleanSetting("Include Lingering", "Also show icons for lingering potions.", true));
    private final ColorSetting splashFallbackColor = splash.addSettings(new ColorSetting("Fallback Color", "Background color used when the potion's liquid color can't be resolved.", 0x375DC6).alpha().defaultAlpha(0xFF));
    private final NumberSetting<Integer> splashDuration = splash.addSettings(new NumberSetting<Integer>("Duration", "How long the splash icon stays visible (ms).", 1500).min(250).max(10_000).step(50));

    private final SettingGroup regear = addSettings(new SettingGroup("Regear", "Show an icon when a non-friend player opens an ender chest or places a shulker box.").toggleable().defaultValue(true));
    private final ColorSetting enderChestColor = regear.addSettings(new ColorSetting("Ender Chest Color", "Background color for ender-chest regear icons.", 0x2C2540).alpha().defaultAlpha(0xFF));
    private final ColorSetting shulkerColor = regear.addSettings(new ColorSetting("Shulker Color", "Background color for shulker regear icons.", 0x976DAB).alpha().defaultAlpha(0xFF));
    private final NumberSetting<Integer> regearDuration = regear.addSettings(new NumberSetting<Integer>("Duration", "How long the regear icon stays visible (ms).", 2500).min(250).max(10_000).step(50));
    private final NumberSetting<Float> regearRadius = regear.addSettings(new NumberSetting<Float>("Attribution Radius", "Maximum distance (blocks) from the sound to attribute it to a player.", 5.0f).min(1.0f).max(16.0f).step(0.5f));

    /* ─── state ─── */

    private final List<Icon> icons = new ArrayList<>();
    // Tracks the last time we emitted an ender-chest icon at a given block pos
    // to suppress duplicate viewer-count packets (open+immediate-close, etc).
    private final java.util.Map<Long, Long> recentEnderChestOpens = new java.util.HashMap<>();

    public Icons() {
        super("Icons", "Renders texture-pack item icons in world for pearls, chorus teleports and firework launches.", Category.RENDER);
    }

    @Override
    protected void onEnable() {
        icons.clear();
        recentEnderChestOpens.clear();
    }

    @Override
    protected void onDisable() {
        icons.clear();
        recentEnderChestOpens.clear();
    }

    /* ─── detection ─── */

    @SubscribeEvent
    public void onTick(TickEvent event) {
        long now = System.currentTimeMillis();
        Iterator<Icon> it = icons.iterator();
        while (it.hasNext()) {
            Icon icon = it.next();
            if (icon.isExpired(now)) {
                it.remove();
                continue;
            }
            if (icon.needsResolve() && mc.level != null) {
                Entity entity = mc.level.getEntity(icon.entityId);
                if (entity instanceof ThrowableItemProjectile proj) {
                    ItemStack actual = proj.getItem();
                    if (!actual.isEmpty()) {
                        icon.customStack = actual;
                        PotionContents pc = actual.get(DataComponents.POTION_CONTENTS);
                        if (pc != null) {
                            icon.colorOverride = pc.getColor() | 0xFF000000;
                        }
                    }
                    icon.entityId = -1;
                }
            }
        }
    }

    @SubscribeEvent
    public void onPacket(PacketEvent event) {
        if (!event.isReceive()) return;
        long now = System.currentTimeMillis();

        if (event.getPacket() instanceof ClientboundAddEntityPacket packet) {
            EntityType<?> type = packet.getType();
            if (type == EntityType.ENDER_PEARL && pearls.get()) {
                icons.add(new Icon(IconKind.PEARL, packet.getX(), packet.getY(), packet.getZ(), now, pearlDuration.get()));
            } else if (type == EntityType.FIREWORK_ROCKET && fireworks.get()) {
                icons.add(new Icon(IconKind.FIREWORK, packet.getX(), packet.getY(), packet.getZ(), now, fireworkDuration.get()));
            } else if (type == EntityType.SPLASH_POTION && splash.get()) {
                // Use a placeholder splash-potion stack now; the actual stack with
                // potion contents resolves a tick later from the spawned entity.
                ItemStack placeholder = new ItemStack(Items.SPLASH_POTION);
                icons.add(new Icon(IconKind.SPLASH_POTION, packet.getX(), packet.getY(), packet.getZ(),
                        now, splashDuration.get(), placeholder, 0, packet.getId()));
            } else if (type == EntityType.LINGERING_POTION && splash.get() && splashIncludeLingering.get()) {
                ItemStack placeholder = new ItemStack(Items.LINGERING_POTION);
                icons.add(new Icon(IconKind.LINGERING_POTION, packet.getX(), packet.getY(), packet.getZ(),
                        now, splashDuration.get(), placeholder, 0, packet.getId()));
            }
            return;
        }

        if (!regear.get()) return;

        // Shulker appearing — placement signal.
        if (event.getPacket() instanceof ClientboundBlockUpdatePacket bup) {
            BlockState state = bup.getBlockState();
            if (state.getBlock() instanceof ShulkerBoxBlock shulker) {
                BlockPos pos = bup.getPos();
                Player attributed = nearestEligiblePlayer(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, regearRadius.get());
                if (attributed == null) return;
                ItemStack stack = new ItemStack(shulker.asItem());
                DyeColor dye = shulker.getColor();
                int color = (dye != null)
                    ? (dye.getTextureDiffuseColor() | 0xFF000000)
                    : shulkerColor.toARGB();
                icons.add(new Icon(IconKind.SHULKER, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                        now, regearDuration.get(), stack, color));
            }
            return;
        }

        // Ender chest opening — viewer-count block event.
        if (event.getPacket() instanceof ClientboundBlockEventPacket bep) {
            Block block = bep.getBlock();
            if (block != Blocks.ENDER_CHEST) return;
            // Type 1 = viewer count, data 0 = closing; ignore closes.
            if (bep.getB0() != 1 || bep.getB1() <= 0) return;
            // Suppress duplicate events for the same open.
            BlockPos pos = bep.getPos();
            long key = pos.asLong();
            Long last = recentEnderChestOpens.get(key);
            if (last != null && now - last < 750) return;
            recentEnderChestOpens.put(key, now);
            if (recentEnderChestOpens.size() > 64) {
                recentEnderChestOpens.entrySet().removeIf(e -> now - e.getValue() > 5_000);
            }

            Player attributed = nearestEligiblePlayer(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, regearRadius.get());
            if (attributed == null) return;
            icons.add(new Icon(IconKind.ENDER_CHEST, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                    now, regearDuration.get()));
        }
    }

    @SubscribeEvent
    public void onSound(PlaySoundEvent event) {
        if (!chorus.get()) return;
        SoundEvent sound = event.getSound();
        if (sound == null) return;
        Identifier loc = BuiltInRegistries.SOUND_EVENT.getKey(sound);
        if (loc == null) return;
        String path = loc.getPath();
        if (!path.contains("chorus_fruit.teleport") && !path.contains("enderman.teleport")) return;
        icons.add(new Icon(IconKind.CHORUS, event.getX(), event.getY(), event.getZ(), System.currentTimeMillis(), chorusDuration.get()));
    }

    /**
     * Find the closest non-self, non-friend player within {@code maxDist} blocks
     * of the given world position. Returns {@code null} if no such player exists.
     */
    private static Player nearestEligiblePlayer(double x, double y, double z, double maxDist) {
        if (mc.level == null || mc.player == null) return null;
        RelationsConfig relations = RelationsConfig.get();
        double bestSq = maxDist * maxDist;
        Player best = null;
        for (Player p : mc.level.players()) {
            if (p == mc.player) continue;
            if (relations != null && relations.isFriend(p)) continue;
            double dx = p.getX() - x;
            double dy = p.getY() - y;
            double dz = p.getZ() - z;
            double d = dx * dx + dy * dy + dz * dz;
            if (d <= bestSq) {
                bestSq = d;
                best = p;
            }
        }
        return best;
    }

    /* ─── render ─── */

    @SubscribeEvent
    public void onRender2D(Render2DEvent event) {
        if (mc.level == null || icons.isEmpty()) return;
        Camera camera = mc.gameRenderer.getMainCamera();
        if (camera == null) return;
        GuiGraphics graphics = event.getGraphics();
        Matrix3x2fStack pose = graphics.pose();
        long now = System.currentTimeMillis();
        float base = scale.get();

        for (Icon icon : icons) {
            Vector3f screen = RenderUtils.worldToScreen(icon.x, icon.y, icon.z, camera);
            if (screen == null) continue;

            float life = icon.life(now);
            if (life <= 0f) continue;

            // Pop-in over first 10% of life, ease-out over last 30%.
            float age = (now - icon.spawnedAt) / (float) icon.durationMs;
            float popIn = Math.min(1f, age * 10f);
            float holdLerp = Math.min(1f, life / 0.30f);
            float anim = popIn * holdLerp;
            if (anim <= 0.001f) continue;

            // Optional distance-based sizing — full size at `dynamicReference` blocks,
            // shrinks beyond that, grows closer, clamped to [min, max].
            float distMul = 1f;
            if (dynamicSize.get()) {
                double dx = icon.x - camera.position().x;
                double dy = icon.y - camera.position().y;
                double dz = icon.z - camera.position().z;
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (dist < 0.01) dist = 0.01;
                distMul = (float) (dynamicReference.get() / dist);
                distMul = Math.max(dynamicMin.get(), Math.min(dynamicMax.get(), distMul));
            }

            // Fixed-size icons in screen space; `base` setting acts as a direct multiplier.
            // 1.0 base ≈ 12-pixel inner / 14-pixel outer radius.
            float s = base * distMul * anim;
            if (s <= 0.001f) continue;

            int bgARGB = 0x64000000;
            int colorARGB = icon.colorOverride != 0 ? icon.colorOverride : colorFor(icon.kind);

            float bgR = 12f * s;
            float fgR = 10f * s;

            pose.pushMatrix();
            pose.translate(screen.x, screen.y);
            drawSmoothCircle(graphics, bgR, bgARGB);
            drawSmoothCircle(graphics, fgR, colorARGB);

            // Item icon sized to fit inside the colored circle.
            float iconPx = fgR * 1.6f;
            float iconScale = iconPx / 16f;
            pose.pushMatrix();
            pose.scale(iconScale, iconScale);
            RenderUtils.forceDirectRenderItems = true;
            graphics.renderItem(icon.stack(), -8, -8);
            RenderUtils.forceDirectRenderItems = false;
            pose.popMatrix();

            pose.popMatrix();
        }
    }

    private int colorFor(IconKind kind) {
        return switch (kind) {
            case PEARL       -> pearlColor.toARGB();
            case CHORUS      -> chorusColor.toARGB();
            case FIREWORK    -> fireworkColor.toARGB();
            case ENDER_CHEST -> enderChestColor.toARGB();
            case SHULKER     -> shulkerColor.toARGB();
            case SPLASH_POTION,
                 LINGERING_POTION -> splashFallbackColor.toARGB();
        };
    }

    /**
     * Smooth filled circle centered at (0,0) in the current pose. Oversamples at
     * physical-pixel resolution so the edge stays clean at any GUI scale —
     * equivalent in spirit to a triangle-fan circle but works through the
     * existing {@code GuiGraphics.fill} pipeline (which auto-batches via the
     * GUI pipeline & blend state, no manual RenderSystem juggling required).
     */
    private static void drawSmoothCircle(GuiGraphics graphics, float radius, int color) {
        if (radius < 0.25f) return;
        float guiScale = (float) mc.getWindow().getGuiScale();
        if (guiScale < 1f) guiScale = 1f;
        Matrix3x2fStack pose = graphics.pose();
        float inv = 1f / guiScale;
        pose.pushMatrix();
        pose.scale(inv, inv);

        float pr = radius * guiScale;
        int ipr = (int) Math.ceil(pr);
        float r2 = pr * pr;
        for (int dy = -ipr; dy <= ipr; dy++) {
            float d2 = r2 - (float) dy * dy;
            if (d2 <= 0) continue;
            int dx = (int) Math.round(Math.sqrt(d2));
            if (dx > 0) graphics.fill(-dx, dy, dx, dy + 1, color);
        }
        pose.popMatrix();
    }

    /* ─── inner types ─── */

    private enum IconKind {
        PEARL, CHORUS, FIREWORK, ENDER_CHEST, SHULKER, SPLASH_POTION, LINGERING_POTION;
        ItemStack stack() {
            return switch (this) {
                case PEARL            -> new ItemStack(Items.ENDER_PEARL);
                case CHORUS           -> new ItemStack(Items.CHORUS_FRUIT);
                case FIREWORK         -> new ItemStack(Items.FIREWORK_ROCKET);
                case ENDER_CHEST      -> new ItemStack(Items.ENDER_CHEST);
                case SHULKER          -> new ItemStack(Items.SHULKER_BOX);
                case SPLASH_POTION    -> new ItemStack(Items.SPLASH_POTION);
                case LINGERING_POTION -> new ItemStack(Items.LINGERING_POTION);
            };
        }
    }

    private static final class Icon {
        final IconKind kind;
        final double x, y, z;
        final long spawnedAt;
        final int durationMs;
        /** Optional explicit ItemStack (used for dyed shulker variants); null = use kind default. */
        ItemStack customStack;
        /** Optional explicit ARGB color; 0 = use kind default. */
        int colorOverride;
        /** Entity id used to resolve {@code customStack}/{@code colorOverride} on the next tick (-1 = nothing to resolve). */
        int entityId = -1;

        Icon(IconKind kind, double x, double y, double z, long spawnedAt, int durationMs) {
            this(kind, x, y, z, spawnedAt, durationMs, null, 0, -1);
        }

        Icon(IconKind kind, double x, double y, double z, long spawnedAt, int durationMs,
             ItemStack customStack, int colorOverride) {
            this(kind, x, y, z, spawnedAt, durationMs, customStack, colorOverride, -1);
        }

        Icon(IconKind kind, double x, double y, double z, long spawnedAt, int durationMs,
             ItemStack customStack, int colorOverride, int entityId) {
            this.kind = kind;
            this.x = x;
            this.y = y;
            this.z = z;
            this.spawnedAt = spawnedAt;
            this.durationMs = Math.max(1, durationMs);
            this.customStack = customStack;
            this.colorOverride = colorOverride;
            this.entityId = entityId;
        }

        boolean isExpired(long now) {
            return now - spawnedAt >= durationMs;
        }

        boolean needsResolve() {
            return entityId >= 0;
        }

        /** Remaining life in [0..1]. 1 = just spawned, 0 = expired. */
        float life(long now) {
            float t = (now - spawnedAt) / (float) durationMs;
            return 1f - Math.max(0f, Math.min(1f, t));
        }

        ItemStack stack() {
            return customStack != null ? customStack : kind.stack();
        }
    }
}
