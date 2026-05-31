package me.hackware.api.util.fakeplayer;

import com.mojang.authlib.GameProfile;
import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.player.PlayerTotemPopEvent;
import me.hackware.api.util.DamageUtil;
import me.hackware.client.HackwareClient;
import me.hackware.client.systems.cache.Capes;
import me.hackware.client.systems.modules.categories.client.IRC;
import me.hackware.client.systems.modules.categories.render.PopEffects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.ClientAsset;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * A client-side fake player entity used for testing combat modules, etc.
 * Anchored to spawn position, has infinite totems, and accepts damage.
 */
public class FakePlayerEntity extends RemotePlayer {

    public boolean doNotPush;
    public boolean hideWhenInsideCamera;
    /** When true, all incoming damage is multiplied 100x (the {@code weak} variant). */
    public boolean weak;
    private PlayerInfo cachedPlayerListEntry;
    private volatile Supplier<PlayerSkin> skinSupplier;
    private volatile UUID resolvedUuid;
    private final Vec3 anchorPos;
    private final float anchorYaw;
    private final float anchorPitch;
    private int totemPops;

    private static final Minecraft mc = Minecraft.getInstance();

    public FakePlayerEntity(Player player, String name, float health, boolean copyInv) {
        super(mc.level, new GameProfile(UUID.randomUUID(), name));

        copyPosition(player);
        this.anchorPos = position();
        this.anchorYaw = getYRot();
        this.anchorPitch = getXRot();

        yRotO = getYRot();
        xRotO = getXRot();
        yHeadRot = player.yHeadRot;
        yHeadRotO = yHeadRot;
        yBodyRot = player.yBodyRot;
        yBodyRotO = yBodyRot;

        // Copy player model customisation layer flags
        Byte playerModel = player.getEntityData().get(Player.DATA_PLAYER_MODE_CUSTOMISATION);
        getEntityData().set(Player.DATA_PLAYER_MODE_CUSTOMISATION, playerModel);

        getAttributes().assignAllValues(player.getAttributes());
        setPose(player.getPose());

        // Force survival-like behavior
        getAbilities().mayfly = false;
        getAbilities().flying = false;
        getAbilities().invulnerable = false;
        setInvulnerable(false);
        noPhysics = false;

        if (health <= 20) {
            setHealth(health);
        } else {
            setHealth(health);
            setAbsorptionAmount(health - 20);
        }

        if (copyInv) getInventory().replaceWith(player.getInventory());
        this.doNotPush = true;
        setNoGravity(true);
        ensureInfiniteTotem();

        // Apply IRC presence equipment if available
        applyIrcEquipment();

        // Resolve the named player's skin (check online players, then Mojang API)
        resolveNamedPlayerSkin(name);
    }

    @Override
    public PlayerSkin getSkin() {
        Supplier<PlayerSkin> supplier = this.skinSupplier;
        PlayerSkin skin = supplier != null ? supplier.get() : null;
        if (skin == null) {
            PlayerInfo info = getPlayerInfo();
            skin = info != null ? info.getSkin() : null;
        }
        if (skin != null && skin.cape() == null) {
            UUID uid = this.resolvedUuid;
            if (uid != null) {
                ClientAsset.Texture cape = Capes.getCape(uid);
                if (cape != null) {
                    skin = new PlayerSkin(skin.body(), cape, skin.elytra(), skin.model(), skin.secure());
                }
            }
        }
        return skin;
    }

    public void spawn() {
        unsetRemoved();
        mc.level.addEntity(this);
    }

    public void despawn() {
        discard();
    }

    @Nullable
    @Override
    protected PlayerInfo getPlayerInfo() {
        if (cachedPlayerListEntry == null && mc.getConnection() != null && mc.player != null) {
            cachedPlayerListEntry = mc.getConnection().getPlayerInfo(mc.player.getUUID());
        }
        return cachedPlayerListEntry;
    }

    private boolean hasIrcEquipment;

    private void applyIrcEquipment() {
        IRC.PresenceSnapshot presence = IRC.getPresenceSnapshot(getName().getString());
        if (presence == null) { hasIrcEquipment = false; return; }
        hasIrcEquipment = true;
        ItemStack[] eq = presence.getEquipmentStacks();
        setItemSlot(EquipmentSlot.MAINHAND, eq[0]);
        setItemSlot(EquipmentSlot.HEAD, eq[1]);
        setItemSlot(EquipmentSlot.CHEST, eq[2]);
        setItemSlot(EquipmentSlot.LEGS, eq[3]);
        setItemSlot(EquipmentSlot.FEET, eq[4]);
        setItemSlot(EquipmentSlot.OFFHAND, eq[5]);
    }

    @Override
    public void tick() {
        super.tick();
        applyIrcEquipment();
        ensureInfiniteTotem();

        setNoGravity(true);
        setDeltaMovement(Vec3.ZERO);
        setPos(anchorPos.x, anchorPos.y, anchorPos.z);
        setYRot(anchorYaw);
        setXRot(anchorPitch);
        yRotO = anchorYaw;
        xRotO = anchorPitch;
        yHeadRot = anchorYaw;
        yBodyRot = anchorYaw;
    }

    @Override
    public boolean hurtClient(DamageSource source) {
        handleDamageEvent(source);
        return true;
    }

    /**
     * Applies client-side damage with vanilla-style armor/enchant reductions,
     * absorption handling, hurt animation, and infinite totem pops.
     *
     * <p>Minecraft's client-only {@code hurtClient(DamageSource)} callback does
     * not receive the damage amount, so mixins call this method from
     * {@code Entity.hurtOrSimulate(DamageSource, float)} before vanilla drops
     * the float.</p>
     */
    public boolean simulateDamage(DamageSource source, float amount) {
        return simulateDamage(source, amount, false);
    }

    public boolean simulateDamage(DamageSource source, float amount, boolean alreadyReduced) {
        if (source == null || amount <= 0.0f || isRemoved()) return false;

        float damage = amount;
        if (!alreadyReduced && mc.level != null) {
            damage = DamageUtil.applyReductions(amount, this, source, false);
        }
        if (weak) {
            damage *= 100.0f;
        }
        if (damage <= 0.0f) return false;

        float remaining = damage;
        float absorption = getAbsorptionAmount();
        if (absorption > 0.0f) {
            float absorbed = Math.min(absorption, remaining);
            setAbsorptionAmount(Math.max(0.0f, absorption - absorbed));
            remaining -= absorbed;
        }

        handleDamageEvent(source);

        if (remaining <= 0.0f) return true;

        float newHealth = getHealth() - remaining;
        if (newHealth <= 0.0f) {
            popTotem();
        } else {
            setHealth(newHealth);
        }

        ensureInfiniteTotem();
        return true;
    }

    public int getTotemPops() {
        return totemPops;
    }

    @Override
    public void lerpMotion(Vec3 delta) {
        setDeltaMovement(delta);
    }

    @Override
    public void push(double x, double y, double z) {
        setDeltaMovement(getDeltaMovement().add(x, y, z));
    }

    private void ensureInfiniteTotem() {
        ItemStack offhand = getOffhandItem();
        if (!offhand.is(Items.TOTEM_OF_UNDYING) || offhand.isEmpty()) {
            setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        }
    }

    private void popTotem() {
        totemPops++;

        removeAllEffects();
        setHealth(1.0f);
        setAbsorptionAmount(Math.max(getAbsorptionAmount(), 8.0f));
        addEffect(new MobEffectInstance(MobEffects.REGENERATION, 900, 1));
        addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 100, 1));
        addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 800, 0));

        ensureInfiniteTotem();
        emitTotemEffects();
        EventBus.get().post(new PlayerTotemPopEvent(this, totemPops));
    }

    private void emitTotemEffects() {
        playSound(SoundEvents.TOTEM_USE, 1.0f, 1.0f);

        if (mc.particleEngine == null) return;
        PopEffects tp = PopEffects.get();
        if (tp != null && tp.shouldCustomize(ParticleTypes.TOTEM_OF_UNDYING)) {
            tp.emitTotemParticles(this, ParticleTypes.TOTEM_OF_UNDYING);
            return;
        }

        mc.particleEngine.createTrackingEmitter(this, ParticleTypes.TOTEM_OF_UNDYING, 30);
    }

    // ─── Skin resolution ─────────────────────────────────────────

    private void resolveNamedPlayerSkin(String name) {
        // 1) Check if the player is on the current server
        if (mc.getConnection() != null) {
            for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
                if (info.getProfile().name().equalsIgnoreCase(name)) {
                    this.resolvedUuid = info.getProfile().id();
                    this.skinSupplier = mc.getSkinManager()
                            .createLookup(info.getProfile(), false);
                    return;
                }
            }
        }

        // 2) Resolve via Mojang API on a background thread
        Thread t = new Thread(() -> {
            GameProfile profile = resolveMojangProfile(name);
            if (profile != null) {
                this.resolvedUuid = profile.id();
                this.skinSupplier = mc.getSkinManager()
                        .createLookup(profile, false);
            }
        }, "Hackware-FPSkin-" + name);
        t.setDaemon(true);
        t.start();
    }

    @Nullable
    private static GameProfile resolveMojangProfile(String name) {
        try {
            HttpURLConnection conn = (HttpURLConnection) URI.create(
                    "https://api.mojang.com/users/profiles/minecraft/" + name)
                    .toURL().openConnection();
            conn.setConnectTimeout(5_000);
            conn.setReadTimeout(5_000);
            try {
                if (conn.getResponseCode() != 200) return null;
                String json;
                try (InputStream is = conn.getInputStream()) {
                    json = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                }
                // Parse the "id" field (dashless hex UUID)
                int idx = json.indexOf("\"id\"");
                if (idx == -1) return null;
                int start = json.indexOf('"', idx + 4) + 1;
                int end = json.indexOf('"', start);
                String hex = json.substring(start, end);
                UUID uuid = parseDashlessUuid(hex);
                return new GameProfile(uuid, name);
            } finally {
                conn.disconnect();
            }
        } catch (IOException e) {
            HackwareClient.LOGGER.debug("Failed to resolve Mojang profile for {}", name, e);
            return null;
        }
    }

    private static UUID parseDashlessUuid(String hex) {
        return UUID.fromString(
                hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" +
                hex.substring(12, 16) + "-" + hex.substring(16, 20) + "-" +
                hex.substring(20));
    }
}
