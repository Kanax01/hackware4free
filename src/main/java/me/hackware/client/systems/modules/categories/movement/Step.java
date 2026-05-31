package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.TimerUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * Step — allows the player to instantly climb over blocks.
 */
public class Step extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private static Step INSTANCE;
    public static Step get() { return INSTANCE; }

    public enum Mode { Vanilla, NCP }

    private final EnumSetting<Mode> mode = addSettings(
            new EnumSetting<>("Mode", "Method used to climb blocks.", Mode.Vanilla)
    );

    private final NumberSetting<Float> height = addSettings(
            new NumberSetting<>("Height", "Maximum step height in blocks.", 2.0f)
                    .min(0.5f).max(12.0f).step(0.5f)
    );

    private final BooleanSetting useTimer = addSettings(
            new BooleanSetting("UseTimer", "Slows you down while climbing (NCP).", true)
                    .visible(() -> mode.get() == Mode.NCP)
    );

    private boolean resetTimer = false;

    public Step() {
        super("Step", "Instantly climb over blocks", Category.MOVEMENT);
        INSTANCE = this;
    }

    @Override
    protected void onDisable() {
        TimerUtils.reset();
        if (mc.player != null) {
            mc.player.getAttribute(Attributes.STEP_HEIGHT).setBaseValue(0.6);
        }
    }

    @SubscribeEvent
    private void onPreTick(PreTickEvent event) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;

        if (resetTimer) {
            TimerUtils.reset();
            resetTimer = false;
        }

        if (mode.get() == Mode.Vanilla) {
            player.getAttribute(Attributes.STEP_HEIGHT).setBaseValue(height.get());
        } else {
            player.getAttribute(Attributes.STEP_HEIGHT).setBaseValue(0.6);
            handleNCP(player);
        }
    }

    @Override
    protected void onEnable() {
        resetTimer = false;
    }

    private void handleNCP(LocalPlayer player) {
        double stepHeight = player.getY() - player.yOld;
        if (stepHeight <= 0.75 || stepHeight > height.get())
            return;

        double[] offsets = getOffset(stepHeight);
        if (offsets != null && offsets.length > 1) {
            if (useTimer.get()) {
                TimerUtils.setMultiplier(1.0f / offsets.length);
                resetTimer = true;
            }

            for (double offset : offsets) {
                mc.player.connection.send(new ServerboundMovePlayerPacket.Pos(
                        player.xOld, player.yOld + offset, player.zOld,
                        false, player.horizontalCollision
                ));
            }
        }
    }

    private double[] getOffset(double height) {
        return switch ((int) (height * 10000)) {
            case 7500, 10000 -> new double[]{0.42, 0.753};
            case 8125, 8750 -> new double[]{0.39, 0.7};
            case 15000 -> new double[]{0.42, 0.75, 1.0, 1.16, 1.23, 1.2};
            case 20000 -> new double[]{0.42, 0.78, 0.63, 0.51, 0.9, 1.21, 1.45, 1.43};
            case 250000 -> new double[]{0.425, 0.821, 0.699, 0.599, 1.022, 1.372, 1.652, 1.869, 2.019, 1.907};
            default -> null;
        };
    }
}
