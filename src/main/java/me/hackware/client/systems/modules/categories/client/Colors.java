package me.hackware.client.systems.modules.categories.client;

import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.MapSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;

import java.util.ArrayList;

/**
 * Default color palette used across the client.
 * <p>
 * Always enabled — other modules can reference {@code Colors.get()} to
 * obtain the user-configured colors for players, friends, enemies, etc.
 */
public class Colors extends Module {

    private static Colors INSTANCE;

    public static Colors get() {
        return INSTANCE;
    }

    private final SettingGroup entityColors = addSettings(new SettingGroup("Entities", "Colors for players, friends, and enemies."));

    private final SettingGroup playerColors = entityColors.addSettings(new SettingGroup("Players", "Colors for players, friends, and enemies."));
    public final ColorSetting playerColor = playerColors.addSettings(new ColorSetting("Default", "Color for other players", 0xFFFFFF));
    public final ColorSetting enemyColor = playerColors.addSettings(new ColorSetting("Enemies", "Color for enemies", 0xFF0000));
    public final ColorSetting friendColor = playerColors.addSettings(new ColorSetting("Friends", "Color for friends", 0x00FFFF));
    public final ColorSetting selfColor = playerColors.addSettings(new ColorSetting("Self", "Color for the local player", 0xFF55FF));

    private final SettingGroup mobsColors = entityColors.addSettings(new SettingGroup("Mobs", "Colors for mobs."));
    public final ColorSetting hostileMobColor = mobsColors.addSettings(new ColorSetting("Hostile", "Color for hostile mobs", 0xFF5555));
    public final ColorSetting neutralMobColor = mobsColors.addSettings(new ColorSetting("Neutral", "Color for neutral mobs", 0xFFFFFF));
    public final ColorSetting passiveMobColor = mobsColors.addSettings(new ColorSetting("Passive", "Color for passive mobs", 0xFFFFFF));

    public final ColorSetting crystalColor = entityColors.addSettings(new ColorSetting("Crystals", "Color for end crystals", 0xFF0080));
    public final ColorSetting itemColor = entityColors.addSettings(new ColorSetting("Items", "Color for dropped items", 0x00AAFF));
    public final ColorSetting vehicleColor = entityColors.addSettings(new ColorSetting("Other", "Color for boats, minecarts, and other non-living entities", 0xFFFFFF));

    public final MapSetting<EntityType<?>, Integer> entityTypeOverrides = entityColors.addSettings(new MapSetting<EntityType<?>, Integer>("Overrides", "Per-entity-type color overrides.")
        .options(new ArrayList<>(BuiltInRegistries.ENTITY_TYPE.stream().toList()))
        .nameMapper(entityType -> entityType.getDescription().getString())
        .idMapper(entityType -> BuiltInRegistries.ENTITY_TYPE.getKey(entityType).toString())
        .valueType(MapSetting.MapValueType.COLOR));

    private final SettingGroup storageColors = addSettings(new SettingGroup("Storage", "Colors for storage containers."));
    public final ColorSetting barrelColor = storageColors.addSettings(new ColorSetting("Barrels", "Color for barrels", 0x966432));
    public final ColorSetting chestColor = storageColors.addSettings(new ColorSetting("Chests", "Color for chests", 0xFFB200));
    public final ColorSetting enderChestColor = storageColors.addSettings(new ColorSetting("Ender Chest", "Color for shulker boxes", 0x3900FF));
    public final ColorSetting shulkerColor = storageColors.addSettings(new ColorSetting("Shulkers", "Color for shulker boxes", 0xFF00E3));
    public final ColorSetting trappedChestColor = storageColors.addSettings(new ColorSetting("Trapped Chests", "Color for trapped chests", 0xFFB200));
    public final ColorSetting otherStorageColor = storageColors.addSettings(new ColorSetting("Other", "Color for other types of containers like dispensers, droppers, etc.", 0x8C8C8C));

    // ─── Block Placement (global render defaults for modules using BlockPlacementManager) ───
    private final SettingGroup blockPlacement = addSettings(new SettingGroup("Block Placement", "Global render settings for block-placement modules (Surround, AutoTrap, etc)."));
    public final ColorSetting placementFillColor = blockPlacement.addSettings(new ColorSetting("Fill Color", "Default fill color for placed blocks", 0x5500FF).alpha().defaultAlpha(40));
    public final ColorSetting placementLineColor = blockPlacement.addSettings(new ColorSetting("Line Color", "Default outline color for placed blocks", 0xFFFFFF).alpha().defaultAlpha(60));
    public final NumberSetting<Float> placementLineWidth = blockPlacement.addSettings(
            new NumberSetting<>("Line Width", "Default outline width", 1.5f).min(0.5f).max(5.0f).step(0.5f));
    public final NumberSetting<Float> placementFadeTime = blockPlacement.addSettings(
            new NumberSetting<>("Fade Time", "Default fade duration in seconds", 0.3f).min(0f).max(1.5f).step(0.05f));

    public Colors() {
        super("Colors", "Default color palette for the client", Category.CLIENT);
        INSTANCE = this;
    }

    @Override
    public boolean isAlwaysEnabled() {
        return true;
    }
}
