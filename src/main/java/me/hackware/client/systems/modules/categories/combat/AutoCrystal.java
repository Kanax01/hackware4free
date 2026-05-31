package me.hackware.client.systems.modules.categories.combat;

import me.hackware.api.event.EventBus;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.combat.autocrystal.AutoCrystalFeature;
import me.hackware.client.systems.modules.settings.*;
import net.minecraft.core.BlockPos;

public class AutoCrystal extends Module {

    /* ΓöÇΓöÇΓöÇ singleton accessor ΓöÇΓöÇΓöÇ */
    private static AutoCrystal INSTANCE;
    public static AutoCrystal get() { return INSTANCE; }

    /* ΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉ
     *  Enums
     * ΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉ */

    public enum Sequential { NONE, FULL }
    public enum TargetMode { LowestHealth, Closest, HighestDamage }
    public enum RenderMode { FADE, SLIDE, NONE }
    public enum CrystalSwapMode { Silent, SilentAlt, Normal, OffhandSilent, None }

    /* ΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉ
     *  Settings
     * ΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉΓòÉ */

    // ΓöÇΓöÇΓöÇ General ΓöÇΓöÇΓöÇ
    public final SettingGroup general = addSettings(new SettingGroup("General", "General settings"));
    public final BooleanSetting pauseOnEat = general.addSettings(new BooleanSetting("Pause on Eat", "Pauses all actions while eating", true));
    public final EnumSetting<TargetMode> targetMode = general.addSettings(new EnumSetting<>("Target Mode", "How targets are prioritized", TargetMode.LowestHealth));

    // ΓöÇΓöÇΓöÇ Place ΓöÇΓöÇΓöÇ
    public final SettingGroup place = addSettings(new SettingGroup("Place", "Crystal placement settings"));
    public final NumberSetting<Integer> placeDelay = place.addSettings(new NumberSetting<>("Delay", "Tick delay between placements", 0).min(0).max(20));
    public final BooleanSetting placeRotate = place.addSettings(new BooleanSetting("Rotate", "Rotates for placing", true));
    public final BooleanSetting placeSwing = place.addSettings(new BooleanSetting("Swing", "Swing hand when placing", true));
    public final BooleanSetting placeIgnoreItems = place.addSettings(new BooleanSetting("Ignore Items", "Ignores item entities for placement", true));
    public final BooleanSetting placeStrictDirection = place.addSettings(new BooleanSetting("Strict Direction", "Strict direction check for placement", false));
    public final BooleanSetting placeMultitask = place.addSettings(new BooleanSetting("Multitask", "Allows placing while using items", false));
    public final EnumSetting<CrystalSwapMode> placeSwapMode = place.addSettings(new EnumSetting<>("Swap Mode", "How crystals are swapped to for placing", CrystalSwapMode.Silent));
    public final BooleanSetting autoRestockHotbar = place.addSettings(new BooleanSetting("Auto Restock", "Automatically refills the hotbar with end crystals from inventory", true));
    public final BooleanSetting placeIgnoreTerrain = place.addSettings(new BooleanSetting("Ignore Terrain", "Ignores non-blast-resistant blocks for damage calc", true));
    public final BooleanSetting placeAntiFeetTrap = place.addSettings(new BooleanSetting("Anti Surround", "Treats AutoMine/SilentMine target blocks as damage-only passthrough for AntiSurround crystal prediction", true));
    public final NumberSetting<Float> placeAntiFeetTrapFactor = place.addSettings(
            new NumberSetting<>("Mine Threshold", "Required SilentMine progress before mined blocks enter the damage ignore set", 0.80f)
                    .min(0.1f).max(1.0f).step(0.1f)
                    .visible(() -> placeAntiFeetTrap.get()));
    public final NumberSetting<Float> placeAntiFeetTrapDmgThreshold = place.addSettings(
            new NumberSetting<>("Rebreak Dmg Threshold", "If the best placement does this much more damage than the rebreak placement, use the best instead", 6.0f)
                    .min(0.0f).max(20.0f).step(0.5f)
                    .visible(() -> placeAntiFeetTrap.get()));

    // ΓöÇΓöÇΓöÇ Break ΓöÇΓöÇΓöÇ
    public final SettingGroup breakGroup = addSettings(new SettingGroup("Break", "Crystal break settings"));
    public final NumberSetting<Integer> breakInhibit = breakGroup.addSettings(new NumberSetting<>("Inhibit", "Max early hits before waiting for crystal age", 4).min(1).max(20));
    public final NumberSetting<Integer> breakDelay = breakGroup.addSettings(new NumberSetting<>("Delay", "Tick delay between breaks", 0).min(0).max(20));
    public final BooleanSetting breakMultitask = breakGroup.addSettings(new BooleanSetting("Multitask", "Break while using items", false));
    public final NumberSetting<Integer> breakAge = breakGroup.addSettings(new NumberSetting<>("Age", "Minimum crystal age in ticks", 0).min(0).max(20));
    public final BooleanSetting breakSwing = breakGroup.addSettings(new BooleanSetting("Swing", "Swing hand when breaking", true));
    public final BooleanSetting breakRotate = breakGroup.addSettings(new BooleanSetting("Rotate", "Rotate to crystals before breaking", true));
    public final EnumSetting<Sequential> breakSequential = breakGroup.addSettings(new EnumSetting<>("Sequential", "Sequential break mode", Sequential.NONE));

    // ΓöÇΓöÇΓöÇ Damages ΓöÇΓöÇΓöÇ
    public final SettingGroup damages = addSettings(new SettingGroup("Damages", "Damage calculation settings"));
    public final BooleanSetting assumeBestArmor = damages.addSettings(new BooleanSetting("Assume Best Armor", "Assumes best possible armor values", true));
    public final BooleanSetting hypotheticalDamage = damages.addSettings(new BooleanSetting("Hypothetical Damage", "Treat SilentMine targets as already air for damage raycasts, regardless of progress threshold", true));
    public final BooleanSetting noSelfPop = damages.addSettings(new BooleanSetting("No Self Pop", "Rejects placements that would pop you", true));
    public final NumberSetting<Float> minDamage = damages.addSettings(new NumberSetting<>("Min Damage", "Minimum damage required", 4.0f).min(0.0f).max(36.0f).step(0.25f));
    public final NumberSetting<Float> maxSelfDamage = damages.addSettings(new NumberSetting<>("Max Self Damage", "Maximum allowed self damage", 12.0f).min(0.0f).max(36.0f).step(0.25f));
    public final NumberSetting<Integer> balance = damages.addSettings(new NumberSetting<>("Balance", "Dynamic minimum damage divider", 4).min(2).max(6));
    public final NumberSetting<Float> healthBalance = damages.addSettings(new NumberSetting<>("Health Balance", "Health percent threshold for dynamic damage", 0.20f).min(0.0f).max(1.0f).step(0.05f));
    public final BooleanSetting prediction = damages.addSettings(new BooleanSetting("Prediction", "Predicts target movement for damage accuracy", false));
    public final NumberSetting<Integer> predictionTicks = damages.addSettings(
            new NumberSetting<>("Prediction Ticks", "How many ticks ahead to predict", 2)
                    .min(1).max(10)
                    .visible(() -> prediction.get()));
    public final BooleanSetting antiSuicide = damages.addSettings(new BooleanSetting("Anti Suicide", "Prevents actions that would kill you", true));

    // ΓöÇΓöÇΓöÇ Range ΓöÇΓöÇΓöÇ
    public final SettingGroup range = addSettings(new SettingGroup("Range", "Distance settings"));
    public final NumberSetting<Float> placeRange = range.addSettings(new NumberSetting<>("Place Range", "Maximum range for crystal placement", 6.0f).min(1.0f).max(6.0f).step(0.5f));
    public final NumberSetting<Float> breakRange = range.addSettings(new NumberSetting<>("Break Range", "Maximum range for crystal breaking", 3.0f).min(1.0f).max(7.0f).step(0.5f));
    public final NumberSetting<Float> targetRange = range.addSettings(new NumberSetting<>("Target Range", "Maximum range for target selection", 12.0f).min(0.0f).max(16.0f).step(0.5f));

    // ΓöÇΓöÇΓöÇ Misc ΓöÇΓöÇΓöÇ
    public final SettingGroup misc = addSettings(new SettingGroup("Misc", "Miscellaneous settings"));
    public final BooleanSetting debug = misc.addSettings(new BooleanSetting("Debug", "Prints async calculation debug info", false));
    public final NumberSetting<Integer> maxTargets = misc.addSettings(new NumberSetting<>("Max Targets", "Maximum number of tracked targets", 1).min(1).max(5));

    // ΓöÇΓöÇΓöÇ Render ΓöÇΓöÇΓöÇ
    public final SettingGroup render = addSettings(new SettingGroup("Render", "Visuals"));
    public final EnumSetting<RenderMode> renderMode = render.addSettings(new EnumSetting<>("Mode", "Render animation mode", RenderMode.FADE));

    public final NumberSetting<Float> renderFadeTime = render.addSettings(
            new NumberSetting<>("Fade Time", "Duration of fade animation in seconds", 1.0f)
                    .min(0.0f).max(2.5f).step(0.25f)
                    .visible(() -> renderMode.get() == RenderMode.FADE));

    public final NumberSetting<Integer> renderSlideSteps = render.addSettings(
            new NumberSetting<>("Slide Steps", "Number of interpolation steps for slide", 10)
                    .min(0).max(30)
                    .visible(() -> renderMode.get() == RenderMode.SLIDE));

    // ΓöÇΓöÇΓöÇ Render > Box ΓöÇΓöÇΓöÇ
    public final SettingGroup renderBox = render.addSettings(new SettingGroup("Box", "Box rendering settings"));
    public final NumberSetting<Float> renderLineWidth = renderBox.addSettings(new NumberSetting<>("Line Width", "Width of the box outline", 1.5f).min(0.5f).max(5.0f).step(0.5f));
    public final NumberSetting<Integer> renderLineOpacity = renderBox.addSettings(new NumberSetting<>("Line Opacity", "Transparency of the box outline", 255).min(0).max(255));
    public final NumberSetting<Integer> renderFillOpacity = renderBox.addSettings(new NumberSetting<>("Fill Opacity", "Transparency of the box fill", 60).min(0).max(255));
    public final ColorSetting renderColor = renderBox.addSettings(new ColorSetting("Color", "Box color", 0xFF0080));

    public final BooleanSetting renderDamage = render.addSettings(new BooleanSetting("Damage Render", "Render damage text on placements", true));


    public AutoCrystal() {
        super("AutoCrystal", "Automatically places and breaks end crystals", Category.COMBAT);
        INSTANCE = this;
    }


    private final AutoCrystalFeature feature = new AutoCrystalFeature();

    @Override
    protected void onEnable() {
        feature.onEnable();
        EventBus.get().register(feature);
    }

    @Override
    protected void onDisable() {
        feature.onDisable();
        EventBus.get().unregister(feature);
    }
    public void featureInfo(String key, String message) {
        info(key, message);
    }
    public boolean preplaceCrystal(BlockPos pos, boolean snap) {
        return isEnabled() && feature.preplaceCrystal(pos, snap);
    }

    @Override
    public String getInfoString() {
        return feature.getInfoString();
    }

    //so we know
    public boolean isActivelyCombating() {
        return isEnabled() && feature.isCombatActive();
    }
}
