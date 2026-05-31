package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.api.util.TimerUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * TickShift — charges ticks while stationary and boosts timer speed when moving.
 */
public class TickShift extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final NumberSetting<Integer> maxTicks = addSettings(
            new NumberSetting<>("MaxTicks", "Maximum ticks to charge.", 20).min(1).max(40).step(1)
    );

    private final NumberSetting<Integer> delay = addSettings(
            new NumberSetting<>("Delay", "Delay between charging each tick.", 4).min(1).max(10).step(1)
    );

    private final NumberSetting<Float> speed = addSettings(
            new NumberSetting<>("Speed", "Timer speed when discharging.", 2.0f).min(1.0f).max(10.0f).step(0.1f)
    );

    private int ticks = 0;
    private int wait = 0;

    public TickShift() {
        super("TickShift", "Charges ticks while idle for a speed boost", Category.MOVEMENT);
    }

    @Override
    protected void onEnable() {
        reset();
    }

    @Override
    protected void onDisable() {
        reset();
    }

    @SubscribeEvent
    private void onTick(TickEvent event) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;

        if (player.fallDistance >= 5.0f) return;

        boolean idle = player.input.moveVector.y == 0.0f
                && player.input.moveVector.x == 0.0f
                && player.fallDistance == 0.0f;

        if (idle || getPlayerSpeed(player) <= 5) {
            TimerUtils.setMultiplier(1.0f);
            if (wait >= delay.get()) {
                if (ticks < maxTicks.get()) {
                    ticks++;
                }
                wait = 0;
            }
            wait++;
        } else {
            if (ticks > 0) {
                Speed spd = Speed.get();
                boolean speedOff = spd == null || !spd.isEnabled();
                if (speedOff && !mc.options.keyJump.isDown()) {
                    TimerUtils.setMultiplier(speed.get());
                }
                ticks--;
            } else {
                reset();
            }
        }
    }

    private void reset() {
        TimerUtils.reset();
        ticks = 0;
        wait = 0;
    }

    private double getPlayerSpeed(LocalPlayer player) {
        double dx = player.getX() - player.xOld;
        double dz = player.getZ() - player.zOld;
        double blocksPerTick = Math.sqrt(dx * dx + dz * dz);
        return blocksPerTick * 72.0; // ~km/h
    }
}
