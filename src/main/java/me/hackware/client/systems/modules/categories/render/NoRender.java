package me.hackware.client.systems.modules.categories.render;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.GameJoinEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;

import java.util.ArrayList;

/**
 * Disables certain animations, overlays, or rendering effects.
 * <p>
 * Ported from the master branch Meteor-based NoRender module, adapted to
 * Hackware's module/event/settings API. Accessor methods are public so that
 * mixins can query them directly via the static {@link #get()} singleton.
 * <p>
 * <b>Note:</b> Many settings only take effect once the corresponding mixin
 * hooks are implemented. The master branch used custom events (ParticleEvent,
 * PlaySoundEvent, RenderBlockEntityEvent, etc.) that are not yet present on
 * this branch — those event handlers are omitted for now and can be added
 * when the events are ported.
 */
public class NoRender extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // ─── Singleton (for mixin access) ────────────────────────────

    private static NoRender INSTANCE;
    /** true from GameJoin until the first tick completes, allowing initial light updates through. */
    private boolean skylightGrace;

    public static NoRender get() {
        return INSTANCE;
    }

    private final EnumSetting<BannerRenderMode> bannerRender = addSettings(new EnumSetting<>("Banners", "Changes rendering of banners.", BannerRenderMode.Default));
    private final EnumSetting<BossBarMode> bossBarMode = addSettings(new EnumSetting<>("Boss Bars", "Controls how boss bars are rendered.", BossBarMode.Default));

    private final ListSetting<EntityType<?>> entities = addSettings(new ListSetting<EntityType<?>>("Entities", "Entity types to not render.")
        .options(new ArrayList<>(BuiltInRegistries.ENTITY_TYPE.stream().toList()))
        .nameMapper(entityType -> entityType.getDescription().getString())
        .idMapper(entityType -> BuiltInRegistries.ENTITY_TYPE.getKey(entityType).toString()));

    private final ListSetting<ParticleType<?>> particleList = addSettings(new ListSetting<ParticleType<?>>("Particles", "Which particle types to not render.")
        .options(new ArrayList<>(BuiltInRegistries.PARTICLE_TYPE.stream().toList()))
        .nameMapper(particleType -> BuiltInRegistries.PARTICLE_TYPE.getKey(particleType).getPath().replace('_', ' '))
        .idMapper(particleType -> BuiltInRegistries.PARTICLE_TYPE.getKey(particleType).toString()));

    private final SettingGroup hud = addSettings(new SettingGroup("HUD", "Disables rendering of certain HUD elements."));
    private final SettingGroup actionBar = hud.addSettings(new SettingGroup("Actionbar", "Disables rendering of the action bar and subtitle text.").toggleable());
    private final BooleanSetting actionBar2b2tOnly = actionBar.addSettings(new BooleanSetting("Only 2b2t", "Ignores action bar text which is exactly 2b2t.org."));
    private final BooleanSetting armorBar = hud.addSettings(new BooleanSetting("Armor Bar", "Disables rendering of the armor bar."));
    private final BooleanSetting crosshair = hud.addSettings(new BooleanSetting("Crosshair", "Disables rendering of the crosshair."));
    private final BooleanSetting experience = hud.addSettings(new BooleanSetting("Experience Bar", "Disables rendering of the experience bar and level."));
    private final BooleanSetting hearts = hud.addSettings(new BooleanSetting("Hearts", "Disables rendering of the player health hearts."));
    private final BooleanSetting heldItemName = hud.addSettings(new BooleanSetting("Held Item Name", "Disables rendering of the held item name."));
    private final BooleanSetting hotbar = hud.addSettings(new BooleanSetting("Hotbar", "Disables rendering of the hotbar."));
    private final BooleanSetting hunger = hud.addSettings(new BooleanSetting("Hunger", "Disables rendering of the hunger bar."));
    private final BooleanSetting mountHearts = hud.addSettings(new BooleanSetting("Mount Hearts", "Disables rendering of mount health hearts."));
    private final BooleanSetting noTitle = hud.addSettings(new BooleanSetting("Title", "Disables rendering of the title."));
    private final BooleanSetting obfuscation = hud.addSettings(new BooleanSetting("Obfuscation", "Disables obfuscation styling of characters."));
    private final BooleanSetting oxygen = hud.addSettings(new BooleanSetting("Oxygen Bar", "Disables rendering of the oxygen bar."));
    private final BooleanSetting potionIcons = hud.addSettings(new BooleanSetting("Potion Icons", "Disables rendering of status effect icons."));
    private final BooleanSetting scoreboard = hud.addSettings(new BooleanSetting("Scoreboard", "Disables rendering of the scoreboard."));
    private final BooleanSetting toastNotifications = hud.addSettings(new BooleanSetting("Toast Notifications", "Disables rendering of toast notifications."));

    private final SettingGroup overlay = addSettings(new SettingGroup("Overlay", "Disables rendering of certain screen overlays."));
    private final BooleanSetting blindnessOverlay = overlay.addSettings(new BooleanSetting("Blindness", "Disables rendering of the blindness overlay."));
    private final BooleanSetting darkness = overlay.addSettings(new BooleanSetting("Darkness", "Disables rendering of darkness."));
    private final BooleanSetting fireOverlay = overlay.addSettings(new BooleanSetting("Fire Overlay", "Disables rendering of the fire overlay."));
    private final BooleanSetting guiBackground = overlay.addSettings(new BooleanSetting("GUI Background", "Disables rendering of the GUI background overlay."));
    private final BooleanSetting inWallOverlay = overlay.addSettings(new BooleanSetting("In Wall Overlay", "Disables rendering of the overlay when inside blocks."));
    private final BooleanSetting liquidOverlay = overlay.addSettings(new BooleanSetting("Liquid Overlay", "Disables rendering of the liquid overlay."));
    private final BooleanSetting loadingTerrainScreen = overlay.addSettings(new BooleanSetting("Loading Terrain Overlay", "Hides the loading terrain screen."));
    private final BooleanSetting messageSignatureIndicator = hud.addSettings(new BooleanSetting("Message Signature Indicator", "Disables chat message signature indicators on the left of messages."));
    private final BooleanSetting nauseaOverlay = overlay.addSettings(new BooleanSetting("Nausea", "Disables rendering of the nausea overlay."));
    private final BooleanSetting portalOverlay = overlay.addSettings(new BooleanSetting("Portal Overlay", "Disables rendering of the nether portal overlay."));
    private final BooleanSetting powderedSnowOverlay = overlay.addSettings(new BooleanSetting("Powdered Snow Overlay", "Disables rendering of the powdered snow overlay."));
    private final BooleanSetting pumpkinOverlay = overlay.addSettings(new BooleanSetting("Pumpkin Overlay", "Disables rendering of the pumpkin head overlay."));
    private final BooleanSetting spyglassOverlay = overlay.addSettings(new BooleanSetting("Spyglass Overlay", "Disables rendering of the spyglass overlay."));
    private final BooleanSetting vignetteOverlay = overlay.addSettings(new BooleanSetting("Vignette", "Disables rendering of the vignette overlay."));

    private final SettingGroup player = addSettings(new SettingGroup("Player", "Disables rendering of certain player-related effects."));
    private final BooleanSetting armor = player.addSettings(new BooleanSetting("Armor", "Disables rendering of armor on entities."));
    private final BooleanSetting eatParticles = player.addSettings(new BooleanSetting("Eating Particles", "Disables rendering of eating particles."));
    private final BooleanSetting enchantGlint = player.addSettings(new BooleanSetting("Enchantment Glint", "Disables rendering of the enchantment glint."));
    private final BooleanSetting hurtcam = player.addSettings(new BooleanSetting("Hurtcam", "Disables the camera tilt when taking damage."));
    private final BooleanSetting nametags = player.addSettings(new BooleanSetting("Nametags", "Disables rendering of vanilla entity nametags."));
    private final BooleanSetting totemAnimation = player.addSettings(new BooleanSetting("Totem Animation", "Disables rendering of the totem animation when you pop a totem."));

    private final SettingGroup world = addSettings(new SettingGroup("World", "Disables rendering of certain world-related effects."));
    private final BooleanSetting beaconBeams = world.addSettings(new BooleanSetting("Beacon Beams", "Disables rendering of beacon beams."));
    private final BooleanSetting blockBreakOverlay = world.addSettings(new BooleanSetting("Block Break Overlay", "Disables rendering of block-break overlay."));
    private final BooleanSetting blockBreakParticles = world.addSettings(new BooleanSetting("Block Break Particles", "Disables rendering of block-break particles."));
    private final BooleanSetting caveCulling = world.addSettings(new BooleanSetting("Cave Culling", "Disables Minecraft's cave culling algorithm.").onChanged(this::reloadChunksIfEnabled));
    private final BooleanSetting enchTableBook = world.addSettings(new BooleanSetting("Enchantment Table Book", "Disables rendering of books above enchanting tables."));
    private final BooleanSetting endCrystalFire = world.addSettings(new BooleanSetting("End Crystal Fire", "Disables rendering of fire placed beneath end crystals.").onChanged(this::reloadChunksIfEnabled));
    private final BooleanSetting fallingBlocks = world.addSettings(new BooleanSetting("Falling Blocks", "Disables rendering of falling blocks."));
    private final BooleanSetting fireworkExplosions = world.addSettings(new BooleanSetting("Firework Explosions", "Disables rendering of firework explosions."));
    private final BooleanSetting fog = world.addSettings(new BooleanSetting("Fog", "Disables rendering of fog."));
    private final BooleanSetting glowing = world.addSettings(new BooleanSetting("Glowing", "Disables rendering of the glowing effect."));
    private final BooleanSetting invisibility = world.addSettings(new BooleanSetting("Invisibility", "Shows invisible entities."));
    private final BooleanSetting mapContents = world.addSettings(new BooleanSetting("Map Contents", "Disable rendering of maps."));
    private final BooleanSetting mapMarkers = world.addSettings(new BooleanSetting("Map Markers", "Disables markers on maps."));
    private final BooleanSetting signText = world.addSettings(new BooleanSetting("Sign Text", "Disables rendering of text on signs."));
    private final BooleanSetting skylightUpdates = world.addSettings(new BooleanSetting("Skylight Updates", "Disables rendering of skylight updates."));
    private final BooleanSetting spawnerEntity = world.addSettings(new BooleanSetting("Spawner Entities", "Disables rendering of spinning mobs inside of mob spawners."));
    private final BooleanSetting textureRotations = world.addSettings(new BooleanSetting("Texture Rotations", "Changes texture rotations and model offsets to use a constant value instead of the block position.").onChanged(this::reloadChunksIfEnabled));
    private final BooleanSetting weather = world.addSettings(new BooleanSetting("Weather", "Forces the client to stay in clear weather."));



    // ═══════════════════════════════════════════════════════════════
    //  Constructor / lifecycle
    // ═══════════════════════════════════════════════════════════════

    public NoRender() {
        super("NoRender", "Disables certain animations or overlays from rendering.", Category.RENDER);
        INSTANCE = this;
    }

    /**
     * Called when a setting that affects chunk geometry changes.
     * If the module is enabled, triggers a full chunk reload.
     */
    private void reloadChunksIfEnabled() {
        if (isEnabled() && mc.levelRenderer != null) {
            mc.levelRenderer.allChanged();
        }
    }

    @SubscribeEvent
    private void onGameJoin(GameJoinEvent event) {
        skylightGrace = true;
    }

    @SubscribeEvent
    private void onTick(TickEvent event) {
        skylightGrace = false;
    }

    @Override
    protected void onEnable() {
        if (mc.levelRenderer == null) return;
        if (caveCulling.get() || textureRotations.get() || endCrystalFire.get()) {
            mc.levelRenderer.allChanged();
        }
    }

    @Override
    protected void onDisable() {
        if (mc.levelRenderer == null) return;
        if (caveCulling.get() || textureRotations.get() || endCrystalFire.get()) {
            mc.levelRenderer.allChanged();
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Public accessors — called from mixins
    // ═══════════════════════════════════════════════════════════════

    // ─── General ─────────────────────────────────────────────────

    public boolean noArmor()          { return isEnabled() && armor.get(); }
    public boolean noEatParticles()   { return isEnabled() && eatParticles.get(); }
    public boolean noEnchantGlint()   { return isEnabled() && enchantGlint.get(); }
    public boolean noGlowing()        { return isEnabled() && glowing.get(); }
    public boolean noGuiBackground()  { return isEnabled() && guiBackground.get(); }
    public boolean noHurtCam()        { return isEnabled() && hurtcam.get(); }
    public boolean noInvisibility()   { return isEnabled() && invisibility.get(); }
    public boolean noNametags()       { return isEnabled() && nametags.get(); }
    public boolean noMobInSpawner()   { return isEnabled() && spawnerEntity.get(); }
    public boolean noTotemAnimation() { return isEnabled() && totemAnimation.get(); }

    // ─── Overlay ─────────────────────────────────────────────────

    public boolean noBlindnessOverlay()     { return isEnabled() && blindnessOverlay.get(); }
    public boolean noFireOverlay()          { return isEnabled() && fireOverlay.get(); }
    public boolean noInWallOverlay()        { return isEnabled() && inWallOverlay.get(); }
    public boolean noLoadingTerrainScreen() { return isEnabled() && loadingTerrainScreen.get(); }
    public boolean noLiquidOverlay()        { return isEnabled() && liquidOverlay.get(); }
    public boolean noNauseaOverlay()        { return isEnabled() && nauseaOverlay.get(); }
    public boolean noPortalOverlay()        { return isEnabled() && portalOverlay.get(); }
    public boolean noPowderedSnowOverlay()  { return isEnabled() && powderedSnowOverlay.get(); }
    public boolean noPumpkinOverlay()       { return isEnabled() && pumpkinOverlay.get(); }
    public boolean noSpyglassOverlay()      { return isEnabled() && spyglassOverlay.get(); }
    public boolean noVignetteOverlay()      { return isEnabled() && vignetteOverlay.get(); }

    // ─── HUD ─────────────────────────────────────────────────────

    public boolean noActionBar()                { return isEnabled() && actionBar.get() && !actionBar2b2tOnly.get(); }
    public boolean no2b2tActionText()           { return isEnabled() && actionBar2b2tOnly.get() && actionBar2b2tOnly.get(); }
    public boolean noBossBar()                  { return isEnabled() && bossBarMode.get() == BossBarMode.Hidden; }
    public boolean shouldStackBossBars()        { return isEnabled() && bossBarMode.get() == BossBarMode.Stacked; }
    public boolean noArmorHud()                 { return isEnabled() && armorBar.get(); }
    public boolean noCrosshair()                { return isEnabled() && crosshair.get(); }
    public boolean noExperience()               { return isEnabled() && experience.get(); }
    public boolean noHearts()                   { return isEnabled() && hearts.get(); }
    public boolean noHeldItemName()             { return isEnabled() && heldItemName.get(); }
    public boolean noHotbarHud()                { return isEnabled() && hotbar.get(); }
    public boolean noHunger()                   { return isEnabled() && hunger.get(); }
    public boolean noMessageSignatureIndicator() { return isEnabled() && messageSignatureIndicator.get(); }
    public boolean noMountHearts()              { return isEnabled() && mountHearts.get(); }
    public boolean noObfuscation()              { return isEnabled() && obfuscation.get(); }
    public boolean noOxygenBar()                { return isEnabled() && oxygen.get(); }
    public boolean noPotionIcons()              { return isEnabled() && potionIcons.get(); }
    public boolean noScoreboard()               { return isEnabled() && scoreboard.get(); }
    public boolean noTitle()                    { return isEnabled() && noTitle.get(); }
    public boolean noToastNotifications()       { return isEnabled() && toastNotifications.get(); }

    // ─── World ───────────────────────────────────────────────────

    public boolean noBeaconBeams()        { return isEnabled() && beaconBeams.get(); }
    public boolean noBlockBreakOverlay()  { return isEnabled() && blockBreakOverlay.get(); }
    public boolean noBlockBreakParticles() { return isEnabled() && blockBreakParticles.get(); }
    public boolean caveCulling()        { return isEnabled() && caveCulling.get(); }
    public boolean noDarkness()           { return isEnabled() && darkness.get(); }
    public boolean noEnchTableBook()      { return isEnabled() && enchTableBook.get(); }
    public boolean noEndCrystalFire()     { return isEnabled() && endCrystalFire.get(); }
    public boolean noFallingBlocks()      { return isEnabled() && fallingBlocks.get(); }
    public boolean noFireworkExplosions() { return isEnabled() && fireworkExplosions.get(); }
    public boolean noFog()                { return isEnabled() && fog.get(); }
    public boolean noMapContents()        { return isEnabled() && mapContents.get(); }
    public boolean noMapMarkers()         { return isEnabled() && mapMarkers.get(); }
    public boolean noSignText()           { return isEnabled() && signText.get(); }
    public boolean noSkylightUpdates() {
        return isEnabled() && skylightUpdates.get() && !skylightGrace;
    }
    public boolean textureRotations()   { return isEnabled() && textureRotations.get(); }
    public boolean noWeather()            { return isEnabled() && weather.get(); }

    public boolean shouldHideEntity(EntityType<?> type) {
        return isEnabled() && entities.isSelected(type);
    }

    public boolean shouldCancelParticle(ParticleType<?> type) {
        return isEnabled() && particleList.isSelected(type);
    }

    public BannerRenderMode getBannerRenderMode() {
        if (!isEnabled()) return BannerRenderMode.Default;
        return bannerRender.get();
    }

    // ═══════════════════════════════════════════════════════════════
    //  Enums
    // ═══════════════════════════════════════════════════════════════

    public enum BannerRenderMode {
        Default,
        BackgroundOnly,
        None
    }

    public enum BossBarMode {
        Default,
        Stacked,
        Hidden
    }
}
