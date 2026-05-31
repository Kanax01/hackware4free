package me.hackware.client.systems.modules.categories.render;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.Colors;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * Breadcrumbs — draws a fading polyline behind players showing their recent path.
 *
 * <p>Trail points are sampled in {@link Render3DEvent} (per-frame) when a player
 * moves at least {@code Interval} blocks from their last sampled point. Points
 * expire after {@code Lifetime} milliseconds. Each segment fades by its newer
 * endpoint's age so the trail tail looks smooth without per-vertex alpha
 * popping.</p>
 */
public class Breadcrumbs extends Module {

    private static Breadcrumbs INSTANCE;
    public static Breadcrumbs get() { return INSTANCE; }

    // ─── Settings ────────────────────────────────────────────────

    private final BooleanSetting self = addSettings(new BooleanSetting(
            "Self", "Trail your own path.", true));
    private final BooleanSetting others = addSettings(new BooleanSetting(
            "Others", "Trail other players.", true));
    private final ColorSetting color = addSettings(new ColorSetting(
            "Color", "Fallback color when no Colors module override is available.", 0x55FFAA));
    private final NumberSetting<Integer> maxAgeMs = addSettings(new NumberSetting<Integer>(
            "Lifetime", "How long each point stays visible (ms).", 6000).min(500).max(60000).step(250));
    private final NumberSetting<Integer> opacity = addSettings(new NumberSetting<Integer>(
            "Opacity", "Newest-point alpha (0–255).", 200).min(0).max(255));
    private final NumberSetting<Integer> range = addSettings(new NumberSetting<Integer>(
            "Range", "Cull segments beyond this distance from camera (blocks).", 96).min(8).max(256));

    // ─── State ───────────────────────────────────────────────────

    private static final class TrailPoint {
        final double x, y, z;
        final long t;
        TrailPoint(double x, double y, double z, long t) { this.x = x; this.y = y; this.z = z; this.t = t; }
    }

    private final Map<UUID, Deque<TrailPoint>> trails = new HashMap<>();

    public Breadcrumbs() {
        super("Breadcrumbs", "Draws fading trails behind players showing their recent path.", Category.RENDER);
        INSTANCE = this;
    }

    @Override
    protected void onDisable() {
        trails.clear();
    }

    // ─── Render hook ─────────────────────────────────────────────

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;

        long now = System.currentTimeMillis();
        int lifetime = maxAgeMs.get();
        final float interval = 0.05f;
        final float intervalSq = interval * interval;
        final float yOff = 0f;

        // ─── Sample new points ───
        Set<UUID> alive = new HashSet<>();
        if (self.get()) sample(mc.player, now, intervalSq, alive);
        if (others.get()) {
            for (Player p : mc.level.players()) {
                if (p == mc.player) continue;
                sample(p, now, intervalSq, alive);
            }
        }
        // Drop trails for players we no longer track
        trails.keySet().removeIf(uuid -> !alive.contains(uuid));

        // ─── Render ───
        Vec3 cam = mc.gameRenderer.getMainCamera().position();
        double rangeSq = (double) range.get() * range.get();
        int rgbDefault = color.get() & 0xFFFFFF;
        int alphaMax = opacity.get();
        final float lw = 1f;

        Colors colors = Colors.get();
        RelationsConfig relations = RelationsConfig.get();

        for (Map.Entry<UUID, Deque<TrailPoint>> entry : trails.entrySet()) {
            Deque<TrailPoint> pts = entry.getValue();
            // Expire old points
            while (!pts.isEmpty() && now - pts.peekFirst().t > lifetime) pts.pollFirst();
            if (pts.size() < 2) continue;

            int rgb = rgbDefault;
            if (colors != null) {
                Player p = mc.level.getPlayerByUUID(entry.getKey());
                if (p != null) rgb = playerColorRgb(p, mc.player, colors, relations);
            }

            TrailPoint prev = null;
            for (TrailPoint pt : pts) {
                if (prev != null) {
                    double midX = (prev.x + pt.x) * 0.5 - cam.x;
                    double midY = (prev.y + pt.y) * 0.5 - cam.y;
                    double midZ = (prev.z + pt.z) * 0.5 - cam.z;
                    if (midX * midX + midY * midY + midZ * midZ <= rangeSq) {
                        float ageT = 1f - (now - pt.t) / (float) lifetime;
                        int a = Math.max(0, Math.min(255, Math.round(alphaMax * ageT)));
                        if (a > 0) {
                            RenderUtils.emitLine(
                                    prev.x, prev.y + yOff, prev.z,
                                    pt.x,   pt.y   + yOff, pt.z,
                                    (a << 24) | rgb, lw);
                        }
                    }
                }
                prev = pt;
            }
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────

    private void sample(Player p, long now, float intervalSq, Set<UUID> alive) {
        alive.add(p.getUUID());
        Deque<TrailPoint> q = trails.computeIfAbsent(p.getUUID(), k -> new ArrayDeque<>());
        double x = p.getX();
        double y = p.getY();
        double z = p.getZ();
        if (q.isEmpty()) {
            q.add(new TrailPoint(x, y, z, now));
            return;
        }
        TrailPoint last = q.peekLast();
        double dx = x - last.x, dy = y - last.y, dz = z - last.z;
        if (dx * dx + dy * dy + dz * dz >= intervalSq) {
            q.add(new TrailPoint(x, y, z, now));
        }
    }

    private static int playerColorRgb(Player p, Player viewer, Colors colors, RelationsConfig relations) {
        int argb;
        if (viewer != null && p.getUUID().equals(viewer.getUUID())) {
            argb = colors.selfColor.toARGB();
        } else if (relations != null && p instanceof AbstractClientPlayer && relations.isFriend(p)) {
            argb = colors.friendColor.toARGB();
        } else if (relations != null && relations.isEnemy(p)) {
            argb = colors.enemyColor.toARGB();
        } else {
            argb = colors.playerColor.toARGB();
        }
        return argb & 0xFFFFFF;
    }
}
