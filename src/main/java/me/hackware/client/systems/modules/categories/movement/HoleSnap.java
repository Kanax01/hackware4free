package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.player.PlayerMoveEvent;
import me.hackware.api.util.HoleUtils;
import me.hackware.api.util.MovementUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * HoleSnap — pulls the player toward the nearest hole.
 */
public class HoleSnap extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private static HoleSnap INSTANCE;
    public static HoleSnap get() { return INSTANCE; }

    private final NumberSetting<Integer> range = addSettings(
            new NumberSetting<>("Range", "Search range for holes.", 5).min(1).max(8).step(1)
    );

    private final BooleanSetting doubleHoles = addSettings(
            new BooleanSetting("DoubleHoles", "Snap to double holes.", true)
    );

    private final BooleanSetting quadHoles = addSettings(
            new BooleanSetting("QuadHoles", "Snap to quad holes.", true)
    );

    private AABB hole = null;

    public HoleSnap() {
        super("HoleSnap", "Pulls you toward your nearest hole", Category.MOVEMENT);
        INSTANCE = this;
    }

    @Override
    protected void onEnable() {
        hole = null;
    }

    /** Whether the module is currently snapping to a hole. */
    public boolean isSnapping() {
        return hole != null;
    }

    @SubscribeEvent
    private void onPlayerMove(PlayerMoveEvent event) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || player.fallDistance >= 5.0f) return;

        List<HoleUtils.Hole> holes = getHoles();
        if (holes.isEmpty()) {
            hole = null;
            return;
        }

        hole = holes.get(0).box();

        Vec3 center = hole.getCenter();
        if (player.getX() == center.x && player.getY() == hole.minY && player.getZ() == center.z) {
            // Arrived — disable related modules
            Step step = Step.get();
            if (step != null && step.isEnabled()) step.setEnabled(false);
            Speed speed = Speed.get();
            if (speed != null && speed.isEnabled()) speed.setEnabled(false);
            setEnabled(false);
            return;
        }

        MovementUtils.moveTowards(event, center, MovementUtils.getPotionSpeed(MovementUtils.DEFAULT_SPEED));
    }

    private List<HoleUtils.Hole> getHoles() {
        LocalPlayer player = mc.player;
        List<HoleUtils.Hole> holes = new ArrayList<>();
        int r = range.get();

        BlockPos origin = player.blockPosition();
        for (int x = -r; x <= r; x++) {
            for (int y = -r; y <= 0; y++) {
                for (int z = -r; z <= r; z++) {
                    BlockPos pos = origin.offset(x, y, z);
                    if (pos.getY() > player.getY()) continue;

                    HoleUtils.Hole single = HoleUtils.getSingleHole(pos, 1);
                    if (single != null) { holes.add(single); continue; }

                    if (doubleHoles.get()) {
                        HoleUtils.Hole dbl = HoleUtils.getDoubleHole(pos, 1);
                        if (dbl != null) { holes.add(dbl); continue; }
                    }

                    if (quadHoles.get()) {
                        HoleUtils.Hole quad = HoleUtils.getQuadHole(pos, 1);
                        if (quad != null) { holes.add(quad); }
                    }
                }
            }
        }

        return holes.stream()
                .sorted(Comparator.comparingDouble(h -> player.distanceToSqr(
                        h.box().getCenter().x, h.box().getCenter().y, h.box().getCenter().z)))
                .toList();
    }
}
