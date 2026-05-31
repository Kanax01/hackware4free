package me.hackware.api.util.fakeplayer;

import com.mojang.authlib.GameProfile;
import me.hackware.client.systems.cache.Capes;
import me.hackware.client.systems.cache.SkinCache;
import me.hackware.client.systems.modules.categories.client.IRC;
import net.minecraft.core.ClientAsset;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * A lightweight client-side fake player used for rendering logout spot ghosts.
 * Unlike {@link FakePlayerEntity}, this does not anchor to spawn, has no
 * totem logic, and is not designed for combat testing. It simply holds a
 * frozen snapshot of a player's appearance at their logout position.
 */
public class GhostPlayerEntity extends RemotePlayer {

    private static final Minecraft mc = Minecraft.getInstance();

    private PlayerInfo cachedPlayerInfo;
    private volatile Supplier<PlayerSkin> skinSupplier;
    private IRC.PresenceSnapshot ircPresence;
    private final Vec3 frozenPos;
    private final float frozenYaw;
    private final float frozenPitch;
    private final net.minecraft.world.entity.Pose frozenPose;

    /**
     * Create a ghost from a live player entity (seen in render distance).
     * Copies position, rotation, skin layers, pose, and inventory snapshot.
     */
    public GhostPlayerEntity(Player player) {
        super(mc.level, player.getGameProfile());

        copyPosition(player);
        this.frozenPos = position();
        this.frozenYaw = getYRot();
        this.frozenPitch = getXRot();
        this.frozenPose = player.getPose();

        yRotO = getYRot();
        xRotO = getXRot();
        yHeadRot = player.yHeadRot;
        yHeadRotO = yHeadRot;
        yBodyRot = player.yBodyRot;
        yBodyRotO = yBodyRot;

        // Copy skin layer flags
        Byte playerModel = player.getEntityData().get(Player.DATA_PLAYER_MODE_CUSTOMISATION);
        getEntityData().set(Player.DATA_PLAYER_MODE_CUSTOMISATION, playerModel);

        getAttributes().assignAllValues(player.getAttributes());
        setPose(player.getPose());

        float hp = player.getHealth();
        float abs = player.getAbsorptionAmount();
        if (hp + abs <= 20) {
            setHealth(hp + abs);
        } else {
            setHealth(Math.min(hp, 20));
            setAbsorptionAmount(abs);
        }

        // Copy inventory snapshot
        getInventory().replaceWith(player.getInventory());

        // Cache IRC presence if available
        this.ircPresence = IRC.getPresenceSnapshot(player.getName().getString());

        // Resolve the player's skin (use their real profile)
        resolveSkin(player.getGameProfile());

        setNoGravity(true);
        noPhysics = true;
    }

    /**
     * Create a ghost from serialized data (e.g. IRC broadcast) where no live
     * entity is available. Uses a random UUID-based profile and default look.
     */
    public GhostPlayerEntity(String name, UUID uuid, Vec3 pos, float yaw, float pitch, float health) {
        this(name, uuid, pos, yaw, pitch, health, net.minecraft.world.entity.Pose.STANDING);
    }

    /**
     * Variant that preserves a player's pose (e.g. crawling/swimming) when
     * reconstructed from an IRC broadcast.
     */
    public GhostPlayerEntity(String name, UUID uuid, Vec3 pos, float yaw, float pitch, float health,
                             net.minecraft.world.entity.Pose pose) {
        super(mc.level, new GameProfile(uuid != null ? uuid : UUID.randomUUID(), name != null ? name : "Logout"));

        setPos(pos.x, pos.y, pos.z);
        this.frozenPos = pos;
        this.frozenYaw = yaw;
        this.frozenPitch = pitch;
        this.frozenPose = pose != null ? pose : net.minecraft.world.entity.Pose.STANDING;

        setYRot(yaw);
        setXRot(pitch);
        yRotO = yaw;
        xRotO = pitch;
        yHeadRot = yaw;
        yBodyRot = yaw;

        setPose(this.frozenPose);

        if (health <= 20) {
            setHealth(health);
        } else {
            setHealth(20);
            setAbsorptionAmount(health - 20);
        }

        // Resolve the player's skin
        resolveSkin(getGameProfile());

        setNoGravity(true);
        noPhysics = true;
    }

    /**
     * Apply equipment from an IRC presence snapshot to this ghost entity.
     * Should be called after construction for IRC-sourced ghosts.
     */
    public void applyIrcEquipment(IRC.PresenceSnapshot presence) {
        if (presence == null) return;
        this.ircPresence = presence;
        net.minecraft.world.item.ItemStack[] eq = presence.getEquipmentStacks();
        setItemSlot(EquipmentSlot.MAINHAND, eq[0]);
        setItemSlot(EquipmentSlot.HEAD, eq[1]);
        setItemSlot(EquipmentSlot.CHEST, eq[2]);
        setItemSlot(EquipmentSlot.LEGS, eq[3]);
        setItemSlot(EquipmentSlot.FEET, eq[4]);
        setItemSlot(EquipmentSlot.OFFHAND, eq[5]);
    }

    @Override
    public PlayerSkin getSkin() {
        Supplier<PlayerSkin> supplier = this.skinSupplier;
        PlayerSkin skin = supplier != null ? supplier.get() : null;
        if (skin == null) skin = super.getSkin();
        if (skin != null && skin.cape() == null) {
            ClientAsset.Texture cape = Capes.getCape(getUUID());
            if (cape != null) {
                skin = new PlayerSkin(skin.body(), cape, skin.elytra(), skin.model(), skin.secure());
            }
        }
        return skin;
    }

    private void resolveSkin(GameProfile profile) {
        // Try online player list first
        if (mc.getConnection() != null) {
            PlayerInfo info = mc.getConnection().getPlayerInfo(profile.id());
            if (info != null) {
                this.skinSupplier = info::getSkin;
                return;
            }
        }
        // Fall back to SkinCache (disk cache + Mojang API)
        if (SkinCache.get().isInitialized()) {
            this.skinSupplier = SkinCache.get().lookup(profile);
        }
    }

    /** Add this entity into the client world so renderers can see it. */
    public void spawn() {
        unsetRemoved();
        if (mc.level != null) mc.level.addEntity(this);
    }

    /** Remove this entity from the client world. */
    public void despawn() {
        discard();
    }

    @Nullable
    @Override
    protected PlayerInfo getPlayerInfo() {
        if (cachedPlayerInfo == null && mc.getConnection() != null) {
            // Try to resolve from tab list first (may still have data even if "left")
            cachedPlayerInfo = mc.getConnection().getPlayerInfo(getUUID());
        }
        return cachedPlayerInfo;
    }

    @Override
    public void tick() {
        // Freeze in place — no physics, no movement
        setNoGravity(true);
        setDeltaMovement(Vec3.ZERO);
        setPos(frozenPos.x, frozenPos.y, frozenPos.z);
        xOld = frozenPos.x;
        yOld = frozenPos.y;
        zOld = frozenPos.z;
        setYRot(frozenYaw);
        setXRot(frozenPitch);
        yRotO = frozenYaw;
        xRotO = frozenPitch;
        yHeadRot = frozenYaw;
        yBodyRot = frozenYaw;
        if (getPose() != frozenPose) setPose(frozenPose);
    }

    /**
     * Sync all position/rotation fields so the entity renderer does not
     * interpolate to some stale value. Call before each render frame.
     */
    public void syncPositionForRender() {
        setDeltaMovement(Vec3.ZERO);
        setPos(frozenPos.x, frozenPos.y, frozenPos.z);
        setYRot(frozenYaw);
        setXRot(frozenPitch);
        yRotO = frozenYaw;
        xRotO = frozenPitch;
        yHeadRot = frozenYaw;
        yHeadRotO = frozenYaw;
        yBodyRot = frozenYaw;
        yBodyRotO = frozenYaw;

        xOld = frozenPos.x;
        yOld = frozenPos.y;
        zOld = frozenPos.z;
        if (getPose() != frozenPose) setPose(frozenPose);
    }

    /** Returns the IRC presence snapshot cached at creation time, or {@code null}. */
    @Nullable
    public IRC.PresenceSnapshot getIrcPresence() {
        return ircPresence;
    }

    /** Snapshot the 6 visible equipment slots (mainhand, armor head-to-feet, offhand). */
    public static ItemStack[] snapshotEquipment(Player player) {
        ItemStack[] items = new ItemStack[6];
        items[0] = copy(player.getMainHandItem());
        items[1] = copy(player.getItemBySlot(EquipmentSlot.HEAD));
        items[2] = copy(player.getItemBySlot(EquipmentSlot.CHEST));
        items[3] = copy(player.getItemBySlot(EquipmentSlot.LEGS));
        items[4] = copy(player.getItemBySlot(EquipmentSlot.FEET));
        items[5] = copy(player.getOffhandItem());
        return items;
    }

    /** Check if any armor slots (indices 1-4) have items. */
    public static boolean hasArmor(ItemStack[] equipment) {
        for (int i = 1; i <= 4; i++) {
            if (equipment[i] != null && !equipment[i].isEmpty()) return true;
        }
        return false;
    }

    private static ItemStack copy(ItemStack stack) {
        return stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
    }
}
