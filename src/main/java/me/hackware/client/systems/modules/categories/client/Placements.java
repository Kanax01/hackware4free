package me.hackware.client.systems.modules.categories.client;

import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;

/**
 * Configures the {@link me.hackware.api.manager.BlockPlacementManager} behaviour:
 * placement rate-limiting, per-block cooldowns, air-place, rotation, and sounds.
 */
public class Placements extends Module {

    private static Placements INSTANCE;
    public static Placements get() { return INSTANCE; }

    public final NumberSetting<Integer> blockPlacePerBlockCooldown = addSettings(new NumberSetting<>("Block Retry Delay", "Milliseconds before placing in the same position", 100).min(0).max(1000).step(25));

    public final SettingGroup blockAirPlace = addSettings(new SettingGroup("Air Place", "Allow placing blocks in mid-air").toggleable().defaultValue(true));
    public final BooleanSetting blockAirPlaceForce = blockAirPlace.addSettings(new BooleanSetting("Force", "Force air place", true));
    public final BooleanSetting blockAirPlaceGrimV2 = blockAirPlace.addSettings(new BooleanSetting("GrimV2", "For 2bpractice and other servers with shitty Grim cracks", false));
    public final BooleanSetting blockAirPlacePlaySounds = blockAirPlace.addSettings(new BooleanSetting("Play Sounds", "Play sounds when placed", true));
    public final NumberSetting<Integer> blocksPerTick = addSettings(new NumberSetting<>("BPT", "Blocks Per Tick — caps how many blocks can be placed in a single tick", 2).min(1).max(20).step(1).visible(PacketLimits::isNcp));
    public final BooleanSetting blockRotatePlace = addSettings(new BooleanSetting("Rotate", "Rotate to the block face before placing", false));
    public final BooleanSetting simulatePlace = addSettings(new BooleanSetting("Simulate", "Use gameMode.useItemOn instead of raw packets. Avoids Grim flags but lets the client handle prediction.", true));
    public final BooleanSetting renderPlace = addSettings(new BooleanSetting("Render Place", "Places blocks on the render thread instead of the ticking thread", false));

    public Placements() {
        super("Placements", "Configures block placement behavior", Category.CLIENT);
        INSTANCE = this;
    }

    @Override
    public boolean isAlwaysEnabled() { return true; }
}
