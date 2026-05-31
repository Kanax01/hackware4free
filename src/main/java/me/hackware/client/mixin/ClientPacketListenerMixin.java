package me.hackware.client.mixin;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.mojang.authlib.GameProfile;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.local.InventoryEvent;
import me.hackware.api.event.impl.network.AddEntityEvent;
import me.hackware.api.event.impl.network.ChatReceiveEvent;
import me.hackware.api.event.impl.network.GameJoinEvent;
import me.hackware.api.event.impl.network.GameLeftEvent;
import me.hackware.api.event.impl.player.PlayerDeathEvent;
import me.hackware.api.event.impl.player.PlayerJoinEvent;
import me.hackware.api.event.impl.player.PlayerLeaveEvent;
import me.hackware.api.event.impl.player.PlayerTotemPopEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.screen.clickgui.hud.elements.TemplateTextHud;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.movement.Velocity;
import me.hackware.client.systems.modules.categories.player.NoRotate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSetHealthPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * Hooks into the client packet listener for:
 * <ul>
 *   <li>{@link me.hackware.api.event.impl.network.GameJoinEvent} — when joining a world</li>
 *   <li>{@link me.hackware.api.event.impl.player.PlayerJoinEvent} — when a player joins the tab list</li>
 *   <li>{@link me.hackware.api.event.impl.player.PlayerLeaveEvent} — when a player leaves the tab list</li>
 *   <li>{@link me.hackware.api.event.impl.network.ChatReceiveEvent} — when a chat message is received</li>
 *   <li>{@link me.hackware.api.event.impl.player.PlayerDeathEvent} — when the local player dies</li>
 *   <li>{@link me.hackware.api.event.impl.player.PlayerTotemPopEvent} — when any player pops a totem</li>
 *   <li>{@link me.hackware.api.event.impl.local.InventoryEvent} — when a container slot changes</li>
 *   <li>NoRotate rotation restore</li>
 * </ul>
 */
@Mixin(ClientPacketListener.class)
public class ClientPacketListenerMixin {

    @Shadow @Final private Map<UUID, PlayerInfo> playerInfoMap;
    @Shadow @Final private Set<PlayerInfo> listedPlayers;

    @Unique private float hackware$prevYaw;
    @Unique private float hackware$prevPitch;
    /** Saved player velocity before explosion handling, for Velocity module. */
    @Unique private Vec3 hackware$preExplosionVel = null;
    /** Saved player velocity before knockback handling, for Velocity Grim mode. */
    @Unique private Vec3 hackware$preKnockbackVel = null;
    /** Saved player velocity before position packet handling, for Velocity module. */
    @Unique private Vec3 hackware$preMovePlayerVel = null;
    /** Timestamp of the last handleLogin — used to suppress join/leave spam from initial player list. */
    @Unique private long hackware$loginTime = -1;
    /** Grace period (ms) after login during which join/leave events are suppressed. */
    @Unique private static final long HACKWARE$LOGIN_GRACE_MS = 3000;
    /** Tracks totem pop counts per player UUID (reset on death / disconnect). */
    @Unique private Map<UUID, Integer> hackware$popCounts = new HashMap<>();
    /** Temporarily holds the local player's PlayerInfo so it can be restored after a server-sent removal. */
    @Unique private PlayerInfo hackware$savedSelfInfo = null;

    @Inject(method = "handleMovePlayer", at = @At("HEAD"))
    private void hackware$beforeHandleMovePlayer(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        hackware$prevYaw = mc.player.getYRot();
        hackware$prevPitch = mc.player.getXRot();

        // Save velocity for Velocity module — position packets can carry server-set velocity
        Velocity v = Velocity.get();
        hackware$preMovePlayerVel = (v != null && v.isEnabled() && v.shouldCancelKnockback())
                ? mc.player.getDeltaMovement() : null;
    }

    @Inject(method = "handleMovePlayer", at = @At("TAIL"))
    private void hackware$afterHandleMovePlayer(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        // SmoothCamera: reset state on server teleport so camera snaps instantly (gated by setting).
        me.hackware.client.systems.modules.categories.render.SmoothCamera sc =
                me.hackware.client.systems.modules.categories.render.SmoothCamera.get();
        if (sc != null) sc.onTeleport();

        NoRotate noRotate = (NoRotate) ModuleManager.get()
                .getModule("NoRotate").orElse(null);
        if (noRotate != null && noRotate.isEnabled()) {
            mc.player.setYRot(hackware$prevYaw);
            mc.player.setXRot(hackware$prevPitch);
        }

        // Velocity: undo server-imposed velocity from position packet
        if (hackware$preMovePlayerVel != null) {
            Velocity v = Velocity.get();
            if (v != null) {
                Vec3 pre = hackware$preMovePlayerVel;
                Vec3 post = mc.player.getDeltaMovement();
                double hMul = v.getHorizontalMultiplier();
                double vMul = v.getVerticalMultiplier();

                double dx = (post.x - pre.x) * hMul;
                double dy = (post.y - pre.y) * vMul;
                double dz = (post.z - pre.z) * hMul;
                mc.player.setDeltaMovement(pre.x + dx, pre.y + dy, pre.z + dz);
            }
            hackware$preMovePlayerVel = null;
        }
    }

    // ─── Velocity: knockback packet cancellation ─────────────────

    @Inject(method = "handleSetEntityMotion", at = @At("HEAD"), cancellable = true)
    private void hackware$cancelKnockback(ClientboundSetEntityMotionPacket packet, CallbackInfo ci) {
        Velocity v = Velocity.get();
        Minecraft mc = Minecraft.getInstance();
        if (v == null || !v.isEnabled() || mc.player == null || packet.getId() != mc.player.getId()) {
            hackware$preKnockbackVel = null;
            return;
        }

        Velocity.VelocityMode m = v.mode.get();
        // Good mode has its own phase gating; for the others, defer to shouldCancelKnockback().
        if (m != Velocity.VelocityMode.Good && !v.shouldCancelKnockback()) {
            hackware$preKnockbackVel = null;
            return;
        }

        if (m == Velocity.VelocityMode.Good) {
            if (!v.isKnockbackEnabled()) { hackware$preKnockbackVel = null; return; }
            net.minecraft.client.player.LocalPlayer player = mc.player;
            boolean phaseOnly = v.isKnockbackPhaseOnly();
            if (phaseOnly) {
                if (v.isKnockbackPhaseInAir() && !player.onGround()) { hackware$preKnockbackVel = null; return; }
                if (!v.isPlayerPhased()) { hackware$preKnockbackVel = null; return; }
                if (v.isCancelPhasedKnockback()) {
                    ci.cancel();
                    player.setDeltaMovement(0.0, 0.0, 0.0);
                    hackware$preKnockbackVel = null;
                    return;
                }
            }
            Vec3 cur = player.getDeltaMovement();
            if (player.isVisuallyCrawling()) {
                // Preserve current motion while crawling \u2014 prevents the server's knockback
                // from clobbering the small crawl velocity and locking us in place.
                ((ClientboundSetEntityMotionPacketAccessor) packet).setMovement(cur);
            } else {
                Vec3 orig = packet.getMovement();
                double hMul = v.getHorizontalMultiplier();
                double vMul = v.getVerticalMultiplier();
                double vx = (orig.x - cur.x) * hMul + cur.x;
                double vy = (orig.y - cur.y) * vMul + cur.y;
                double vz = (orig.z - cur.z) * hMul + cur.z;
                ((ClientboundSetEntityMotionPacketAccessor) packet).setMovement(new Vec3(vx, vy, vz));
            }
            hackware$preKnockbackVel = null;
            return;
        }

        if (m == Velocity.VelocityMode.Cancel) {
            if (v.isFullCancel()) {
                ci.cancel();
            } else {
                // Modify the packet's velocity in-place via accessor before vanilla processes it.
                Vec3 orig = packet.getMovement();
                double hMul = v.getHorizontalMultiplier();
                double vMul = v.getVerticalMultiplier();
                ((ClientboundSetEntityMotionPacketAccessor) packet).setMovement(
                        new Vec3(orig.x * hMul, orig.y * vMul, orig.z * hMul));
            }
            hackware$preKnockbackVel = null;
        } else if (m == Velocity.VelocityMode.Grim) {
            if (v.isGrimCooldownReady()) {
                // Let the packet handler run (so transaction is accepted),
                // then fix velocity in TAIL.
                hackware$preKnockbackVel = mc.player.getDeltaMovement();
                v.stampGrimCancel();
            } else {
                // Cooldown not elapsed — let knockback through unmodified to avoid flagging.
                hackware$preKnockbackVel = null;
            }
        } else if (m == Velocity.VelocityMode.GrimV3) {
            // Cancel packet if player is phased or colliding with entities.
            if (v.isPlayerPhased() || v.isCollidingWithEntities()) {
                ci.cancel();
            }
            hackware$preKnockbackVel = null;
        } else {
            // NCP: drop the packet entirely.
            hackware$preKnockbackVel = null;
            ci.cancel();
            v.flagNcpPending();
        }
    }

    @Inject(method = "handleSetEntityMotion", at = @At("TAIL"))
    private void hackware$afterKnockback(ClientboundSetEntityMotionPacket packet, CallbackInfo ci) {
        Vec3 pre = hackware$preKnockbackVel;
        hackware$preKnockbackVel = null;
        if (pre == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        Velocity v = Velocity.get();
        if (v == null) return;

        Vec3 post = mc.player.getDeltaMovement();
        double hMul = v.getHorizontalMultiplier();
        double vMul = v.getVerticalMultiplier();

        double dx = (post.x - pre.x) * hMul;
        double dy = (post.y - pre.y) * vMul;
        double dz = (post.z - pre.z) * hMul;
        mc.player.setDeltaMovement(pre.x + dx, pre.y + dy, pre.z + dz);
    }

    // ─── Velocity: explosion knockback cancellation ──────────────

    @Inject(method = "handleExplosion", at = @At("HEAD"))
    private void hackware$explosionPre(ClientboundExplodePacket packet, CallbackInfo ci) {
        Velocity v = Velocity.get();
        Minecraft mc = Minecraft.getInstance();
        hackware$preExplosionVel = (v != null && v.isEnabled() && v.shouldCancelExplosions() && mc.player != null)
                ? mc.player.getDeltaMovement() : null;
    }

    @Inject(method = "handleExplosion", at = @At("TAIL"))
    private void hackware$explosionPost(ClientboundExplodePacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (hackware$preExplosionVel != null && mc.player != null) {
            Velocity v = Velocity.get();
            Vec3 pre = hackware$preExplosionVel;
            Vec3 post = mc.player.getDeltaMovement();
            hackware$preExplosionVel = null;

            double hMul = v != null ? v.getHorizontalMultiplier() : 0;
            double vMul = v != null ? v.getVerticalMultiplier() : 0;

            double dx = (post.x - pre.x) * hMul;
            double dy = (post.y - pre.y) * vMul;
            double dz = (post.z - pre.z) * hMul;
            mc.player.setDeltaMovement(pre.x + dx, pre.y + dy, pre.z + dz);

            if (v != null && v.isEnabled() && v.mode.get() == Velocity.VelocityMode.NCP) {
                v.flagNcpPending();
            }
        }
    }

    // ─── Velocity: GrimV3 hurt animation hook ────────────────────

    @Inject(method = "handleHurtAnimation", at = @At("HEAD"))
    private void hackware$onHurtAnimation(ClientboundHurtAnimationPacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || packet.id() != mc.player.getId()) return;

        Velocity v = Velocity.get();
        if (v != null && v.isEnabled()) {
            v.onHurtAnimation();
        }
    }

    // ─── GameJoinEvent ───────────────────────────────────────────

    @Inject(method = "handleLogin", at = @At("TAIL"))
    private void hackware$onGameJoin(ClientboundLoginPacket packet, CallbackInfo ci) {
        hackware$loginTime = System.currentTimeMillis();
        if (hackware$popCounts == null) hackware$popCounts = new HashMap<>();
        else hackware$popCounts.clear();
        EventBus.get().post(new GameJoinEvent());
    }

    // ─── GameLeftEvent ────────────────────────────────────────────

    @Inject(method = "clearLevel", at = @At("HEAD"))
    private void hackware$onClearLevel(CallbackInfo ci) {
        hackware$loginTime = -1;
        RenderUtils.clearAllCaches();
        TemplateTextHud.clearSmoothValues();
        EventBus.get().post(new GameLeftEvent());
    }

    // ─── PlayerJoinEvent ─────────────────────────────────────────

    @Inject(method = "handlePlayerInfoUpdate", at = @At("TAIL"))
    private void hackware$onPlayerInfoUpdate(ClientboundPlayerInfoUpdatePacket packet, CallbackInfo ci) {
        if (!packet.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER)) return;
        // Suppress the initial tab-list population that fires for every online player right after login
        if (hackware$loginTime >= 0 && System.currentTimeMillis() - hackware$loginTime < HACKWARE$LOGIN_GRACE_MS) return;
        Minecraft mc = Minecraft.getInstance();
        for (ClientboundPlayerInfoUpdatePacket.Entry entry : packet.entries()) {
            // Skip the local player
            if (mc.player != null && entry.profileId().equals(mc.player.getUUID())) continue;
            GameProfile profile = entry.profile();
            String name = profile != null ? profile.name() : null;
            EventBus.get().post(new PlayerJoinEvent(name, entry.profileId()));
        }
    }

    // ─── Prevent self removal from player info ──────────────────

    @Inject(method = "handlePlayerInfoRemove", at = @At("HEAD"))
    private void hackware$saveSelfInfoBeforeRemove(ClientboundPlayerInfoRemovePacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && packet.profileIds().contains(mc.player.getUUID())) {
            hackware$savedSelfInfo = playerInfoMap.get(mc.player.getUUID());
        } else {
            hackware$savedSelfInfo = null;
        }
    }

    @Inject(method = "handlePlayerInfoRemove", at = @At("TAIL"))
    private void hackware$restoreSelfInfoAfterRemove(ClientboundPlayerInfoRemovePacket packet, CallbackInfo ci) {
        if (hackware$savedSelfInfo != null) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) {
                playerInfoMap.put(mc.player.getUUID(), hackware$savedSelfInfo);
                listedPlayers.add(hackware$savedSelfInfo);
            }
            hackware$savedSelfInfo = null;
        }
    }

    // ─── PlayerLeaveEvent ────────────────────────────────────────

    @Inject(method = "handlePlayerInfoRemove", at = @At("HEAD"))
    private void hackware$onPlayerInfoRemove(ClientboundPlayerInfoRemovePacket packet, CallbackInfo ci) {
        // Only fire on the main thread — this method is called twice (Netty IO + scheduled render thread)
        if (!Minecraft.getInstance().isSameThread()) return;
        // Suppress leave events during the login grace period (e.g. server restarts/kicks)
        if (hackware$loginTime >= 0 && System.currentTimeMillis() - hackware$loginTime < HACKWARE$LOGIN_GRACE_MS) return;
        for (UUID uuid : packet.profileIds()) {
            PlayerInfo info = ((ClientPacketListener) (Object) this).getPlayerInfo(uuid);
            String name = info != null ? info.getProfile().name() : null;
            EventBus.get().post(new PlayerLeaveEvent(name, uuid));
        }
    }

    // ─── PlayerTotemPopEvent ──────────────────────────────────────

    @Inject(method = "handleEntityEvent", at = @At("TAIL"))
    private void hackware$onEntityEvent(ClientboundEntityEventPacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;

        Entity entity = packet.getEntity(mc.level);
        if (!(entity instanceof Player player)) return;

        byte eventId = packet.getEventId();
        UUID uuid = player.getUUID();

        if (eventId == 35) {
            // Totem pop — increment count and post event
            if (hackware$popCounts == null) hackware$popCounts = new HashMap<>();
            int pops = hackware$popCounts.merge(uuid, 1, Integer::sum);
            EventBus.get().post(new PlayerTotemPopEvent(player, pops));
        } else if (eventId == 3) {
            // Death — reset pop count and notify listeners
            if (hackware$popCounts != null) hackware$popCounts.remove(uuid);
            EventBus.get().post(new PlayerDeathEvent(player));
        }
    }

    // ─── ChatReceiveEvent ────────────────────────────────────────

    @Inject(method = "handleSystemChat", at = @At("HEAD"), cancellable = true)
    private void hackware$onSystemChat(ClientboundSystemChatPacket packet, CallbackInfo ci) {
        ChatReceiveEvent event = EventBus.get().post(new ChatReceiveEvent(packet.content()));
        if (event.isCancelled()) ci.cancel();
    }

    @Inject(method = "handleDisguisedChat", at = @At("HEAD"), cancellable = true)
    private void hackware$onDisguisedChat(ClientboundDisguisedChatPacket packet, CallbackInfo ci) {
        ChatReceiveEvent event = EventBus.get().post(new ChatReceiveEvent(packet.message()));
        if (event.isCancelled()) ci.cancel();
    }

    // ─── PlayerDeathEvent (local player) ─────────────────────────

    @Inject(method = "handleSetHealth", at = @At("TAIL"))
    private void hackware$onSetHealth(ClientboundSetHealthPacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && packet.getHealth() <= 0) {
            EventBus.get().post(new PlayerDeathEvent(mc.player));
        }
    }

    // ─── InventoryEvent ──────────────────────────────────────────

    @Inject(method = "handleContainerSetSlot", at = @At("TAIL"))
    private void hackware$onContainerSetSlot(ClientboundContainerSetSlotPacket packet, CallbackInfo ci) {
        EventBus.get().post(new InventoryEvent(packet.getContainerId(), packet.getSlot(), packet.getItem()));
    }

    // ─── AddEntityEvent (main-thread entity-spawn hook) ──────────

    @Inject(method = "handleAddEntity", at = @At("TAIL"))
    private void hackware$onAddEntity(ClientboundAddEntityPacket packet, CallbackInfo ci) {
        EventBus.get().post(new AddEntityEvent(packet));
    }
}
