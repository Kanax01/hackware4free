// Here lies this abomination of a AutoCrystal. I have spent countless hours of my life trying to make it actually good, but it is what is is. 

package me.hackware.client.systems.modules.categories.combat.autocrystal;

import me.hackware.api.event.EventPriority;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.player.PlayerDeathEvent;
import me.hackware.api.event.impl.render.Render2DEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.DamageUtil;
import me.hackware.api.util.EnchantUtil;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.mixin.MultiPlayerGameModeAccessor;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import me.hackware.client.systems.modules.categories.combat.AutoMine;
import me.hackware.client.systems.modules.categories.combat.AutoCrystal;
import me.hackware.client.systems.modules.categories.player.SilentMine;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.*;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.phys.*;
import org.joml.Matrix3x2fStack;
import org.joml.Vector3f;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.StreamSupport;

import static me.hackware.api.util.RotationUtils.*;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;

/**
 * Core AutoCrystal logic ΓÇö placement, breaking, damage calculation.
 * Ported from master branch AutoCrystalRewrite, adapted to Hackware APIs.
 * <p>
 * Settings live in {@link AutoCrystal}; this class reads them via
 * {@code AutoCrystal.get()}.
 */
public class AutoCrystalFeature {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final String ROTATION_ID = "AutoCrystal";
    private static final long SWORD_AURA_SUPPRESS_GRACE_TICKS = 2L;
    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };
    private static final double ARMOR_BALANCE = 0.20;

    // ΓöÇΓöÇΓöÇ Async calculation ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ
    private final ExecutorService calcExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "auto-crystal-calc");
        thread.setDaemon(true);
        return thread;
    });
    private Future<?> runningTask;
    private final AtomicReference<PlaceTarget> asyncBest = new AtomicReference<>();

    // ΓöÇΓöÇΓöÇ State ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ
    private final Map<Integer, Integer> crystalHits = new ConcurrentHashMap<>();
    private final Long2IntOpenHashMap crystalPlaces = new Long2IntOpenHashMap();
    /**
     * Players the server has signalled as dead via {@link PlayerDeathEvent} (entity event 3 for
     * remotes, set-health &le; 0 for local). Used as a fast-path dead check so calc/place loops
     * skip them <em>immediately</em> on the kill packet, instead of waiting for the client's
     * cached {@link Player#getHealth()} / {@link Player#isDeadOrDying()} state to reflect the
     * kill &mdash; which is what made AutoCrystal happily detonate the corpse and blow up its
     * loot. Lookup is O(1) and the set is concurrent so the async calc thread can read it safely.
     */
    private final Set<UUID> recentlyDeadPlayers = ConcurrentHashMap.newKeySet();
    private PlaceTarget bestPlace;
    private PlaceTarget lastPlaceTarget;
    public float lastTotalDamage;
    float lastCalcTimeMs;
    private int breakTimer;
    private int placeTimer;
    private final Counter cpsCounter = new Counter();

    /** Sticky: last hotbar slot we placed a crystal from, so restock targets it. */
    private int lastCrystalHotbarSlot = -1;
    /** Tick of last container click for restock ΓÇö debounce to avoid stateId spam. */
    private int lastRestockTick = Integer.MIN_VALUE;

    /** NCP hold: tracks whether a rotation was submitted this tick. */
    private boolean ncpRotatedThisTick;

    /** Per-source throttles so tick and render can each try once per game tick. */
    private long lastTickThreadRebreakPlaceAttemptTick = Long.MIN_VALUE;
    private long lastRenderThreadRebreakPlaceAttemptTick = Long.MIN_VALUE;
    private long lastSuccessfulRebreakPlaceTick = Long.MIN_VALUE;
    private BlockPos lastSuccessfulRebreakPlacePos;
    /** Last game tick where AutoCrystal had a valid target/action to own attack cooldown. */
    private long lastCombatActivityTick = Long.MIN_VALUE;

    // ΓöÇΓöÇΓöÇ Block cache ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ
    private int cachedChunkX = Integer.MIN_VALUE;
    private int cachedChunkZ = Integer.MIN_VALUE;
    private ChunkAccess cachedChunk;

    // ΓöÇΓöÇΓöÇ Lifecycle ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    public void onEnable() {
        breakTimer = 0;
        placeTimer = 0;
        lastTotalDamage = 0;
        lastCalcTimeMs = 0;
        lastPlaceTarget = null;
        lastCrystalHotbarSlot = -1;
        lastRestockTick = Integer.MIN_VALUE;
        crystalPlaces.clear();
        crystalHits.clear();
        cpsCounter.reset();
        lastTickThreadRebreakPlaceAttemptTick = Long.MIN_VALUE;
        lastRenderThreadRebreakPlaceAttemptTick = Long.MIN_VALUE;
        lastSuccessfulRebreakPlaceTick = Long.MIN_VALUE;
        lastSuccessfulRebreakPlacePos = null;
        lastCombatActivityTick = Long.MIN_VALUE;
        recentlyDeadPlayers.clear();
    }

    public void onDisable() {
        RotationManager.get().release(ROTATION_ID);
        RotationManager.get().release(ROTATION_ID + "_PLACE");
        lastPlaceTarget = null;
        bestPlace = null;
        lastTotalDamage = 0;
        lastCombatActivityTick = Long.MIN_VALUE;
        recentlyDeadPlayers.clear();
    }

    public String getInfoString() {
        return String.format(Locale.US, "%.2f, %d CPS", lastTotalDamage, cpsCounter.getPerSecond());
    }

    /**
     * True for a short window after AutoCrystal found or executed a valid
     * crystal action. SwordAura uses this to avoid wasting the shared attack
     * cooldown while crystal combat is already doing useful work.
     */
    public boolean isCombatActive() {
        if (mc.level == null || lastCombatActivityTick == Long.MIN_VALUE) return false;
        return mc.level.getGameTime() - lastCombatActivityTick <= SWORD_AURA_SUPPRESS_GRACE_TICKS;
    }

    private void markCombatActivity() {
        if (mc.level != null) lastCombatActivityTick = mc.level.getGameTime();
    }

    // ΓöÇΓöÇΓöÇ Events ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    /**
     * Mark a player as dead the instant the server's kill packet arrives, rather than
     * waiting for the client to refresh its cached {@link Player#getHealth()} /
     * {@link Player#isDeadOrDying()} state on the next tick. Without this, the calc loop
     * would happily plan a final crystal on the dying body and detonate it on top of the
     * loot drops.
     *
     * <p>Cleanup is lazy and free: {@link #isMarkedDead(Player)} drops the entry when
     * the same UUID shows back up with {@code getHealth() &gt; 0} (i.e. respawn), and the
     * whole set is cleared on enable/disable.</p>
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player p = event.getPlayer();
        if (p == null || p == mc.player) return;
        recentlyDeadPlayers.add(p.getUUID());
    }

    /**
     * Fast O(1) dead check. If the player is in the recently-dead set but has come back
     * with positive health, treat it as a respawn and drop them from the set so we stop
     * ignoring them. Safe to call from the async calc thread.
     */
    private boolean isMarkedDead(Player p) {
        if (p == null) return false;
        UUID id = p.getUUID();
        if (!recentlyDeadPlayers.contains(id)) return false;
        if (p.getHealth() > 0.0f && !p.isDeadOrDying()) {
            recentlyDeadPlayers.remove(id);
            return false;
        }
        return true;
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public void onTick(PreTickEvent event) {
        if (mc.player == null || mc.player.isDeadOrDying()) return;
        AutoCrystal cfg = AutoCrystal.get();
        if (cfg == null) return;
        if (mc.level == null) return;

        long start = System.nanoTime();

        // NCP hold: reset flag each tick; set by performSilentAt when a
        // rotation is submitted. Cleared at end of tick if nothing rotated.
        ncpRotatedThisTick = false;

        // Pause on eat
        if (cfg.pauseOnEat.get() && mc.player.isUsingItem()) return;

        update();

        long tickId = mc.level.getGameTime();

        // Submit async calculation if previous is done
        if (runningTask == null || runningTask.isDone()) {
            AutoCrystalSnapshot.DebugInfo dbg = new AutoCrystalSnapshot.DebugInfo(tickId);
            AutoCrystalSnapshot snap = doSnapshot(tickId, dbg, cfg);
            runningTask = calcExecutor.submit(() -> {
                PlaceTarget best = findNextPlaceTargetForSnapshot(snap, dbg, cfg);
                asyncBest.set(best);

                if (cfg.debug.get()) {
                    float ms = (System.nanoTime() - dbg.startNs) / 1_000_000f;
                    mc.execute(() -> cfg.featureInfo("ac-debug", dbg.buildMessage(ms)));
                }
            });
        }

        // Read async result and re-validate on main thread
        PlaceTarget asyncResult = asyncBest.get();
        if (asyncResult != null) {
            BlockPos pos = asyncResult.pos();
            BlockPos base = pos.below();
            Vec3 crystalPos = new Vec3(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 0.5);

            float realDamage = calculateDamage(crystalPos, cfg);
            if (realDamage > 0.0f) {
                bestPlace = new PlaceTarget(pos, realDamage);
                lastTotalDamage = realDamage;
                markCombatActivity();
            } else {
                bestPlace = null;
            }
        } else {
            bestPlace = null;
        }

        // Break
        if (breakTimer > 0) breakTimer--;
        else doBreak(cfg);

        // Hotbar restock (top off / refill empty crystal slots from inventory)
        if (cfg.autoRestockHotbar.get()) maybeRestockHotbar(cfg);

        // Place
        if (placeTimer > 0) placeTimer--;
        else if (!tryPlaceSilentMineRebreak(cfg, RebreakPlaceThread.TICK) && bestPlace != null) doPlace(bestPlace, cfg);

        // NCP hold: clear rotation when no action submitted this tick
        // (target died, went out of range, or no valid target found).
        if (PacketLimits.isNcp() && !ncpRotatedThisTick) {
            RotationManager.get().release(ROTATION_ID);
        }

        lastCalcTimeMs = (System.nanoTime() - start) / 1_000_000f;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onPacket(PacketEvent event) {
        if (!event.isReceive()) return;

        // Sequential break on crystal spawn
        if (event.getPacket() instanceof ClientboundAddEntityPacket packet) {
            AutoCrystal cfg = AutoCrystal.get();
            if (cfg == null) return;
            if (mc.level == null) return;
            if (packet.getType() != EntityType.END_CRYSTAL) return;

            BlockPos crystalBlockPos = BlockPos.containing(packet.getX(), packet.getY(), packet.getZ()).immutable();
            long posKey = crystalBlockPos.asLong();

            crystalPlaces.put(posKey, 0);

            if (cfg.breakSequential.get() == AutoCrystal.Sequential.FULL) {
                EndCrystal fake = new EndCrystal(EntityType.END_CRYSTAL, mc.level);
                fake.setPos(packet.getX(), packet.getY(), packet.getZ());
                fake.setId(packet.getId());
                doBreakSequential(fake, cfg);
            }
        }

        // Clean up crystal hits on removal
        if (event.getPacket() instanceof ClientboundRemoveEntitiesPacket packet) {
            for (int id : packet.getEntityIds()) {
                crystalHits.remove(id);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.NORMAL)
    public void onRender3D(Render3DEvent event) {
        if (mc.level == null || mc.player == null) return;

        AutoCrystal cfg = AutoCrystal.get();
        if (cfg == null) return;

        tryPlaceSilentMineRebreak(cfg, RebreakPlaceThread.RENDER);

        PlaceTarget renderTarget = getRenderTarget(cfg);
        if (renderTarget == null) return;

        BlockPos pos = renderTarget.pos().below();
        AABB box = new AABB(pos.getX(), pos.getY(), pos.getZ(),
                pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1);

        int color = cfg.renderColor.get();
        int lineAlpha = cfg.renderLineOpacity.get();
        int fillAlpha = cfg.renderFillOpacity.get();
        float lineWidth = cfg.renderLineWidth.get();

        RenderUtils.drawBoxOutline(box, RenderUtils.withAlpha(color, lineAlpha), lineWidth);
        if (fillAlpha > 0)
            RenderUtils.drawBoxFill(box, RenderUtils.withAlpha(color, fillAlpha));
    }

    @SubscribeEvent(priority = EventPriority.NORMAL)
    public void onRender2D(Render2DEvent event) {
        if (mc.level == null || mc.player == null) return;

        AutoCrystal cfg = AutoCrystal.get();
        if (cfg == null || !cfg.renderDamage.get()) return;

        PlaceTarget renderTarget = getRenderTarget(cfg);
        if (renderTarget == null) return;

        BlockPos boxPos = renderTarget.pos().below();
        double x = boxPos.getX() + 0.5;
        double y = boxPos.getY() + 0.5;
        double z = boxPos.getZ() + 0.5;

        Vector3f screen = RenderUtils.worldToScreen(x, y, z, mc.gameRenderer.getMainCamera());
        if (screen == null) return;

        String text = String.format(Locale.US, "%.1f", Math.max(0.0f, renderTarget.totalDamage()));
        var graphics = event.getGraphics();
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(screen.x, screen.y);

        int textWidth = mc.font.width(text);
        graphics.drawString(mc.font, text, -textWidth / 2, -mc.font.lineHeight / 2, 0xFFFFFFFF, true);

        pose.popMatrix();
    }

    private PlaceTarget getRenderTarget(AutoCrystal cfg) {
        if (cfg == null || cfg.renderMode.get() == AutoCrystal.RenderMode.NONE) return null;
        return lastPlaceTarget;
    }

    // ΓöÇΓöÇΓöÇ Break ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    private void doBreakSequential(EndCrystal crystal, AutoCrystal cfg) {
        if (mc.player == null) return;
        if (!cfg.breakMultitask.get() && mc.player.isUsingItem()) return;

        if (!isInBreakRangeNow(crystal, cfg)) return;

        // Sequential (break-on-netty) intentionally skips the silent rotation PosRot.
        // canBreak still validates against the current server yaw when breakRotate is on,
        // so misaligned breaks are dropped instead of being forced through with a spoof.

        if (!canBreak(crystal, cfg)) return;

        markCombatActivity();

        mc.player.connection.send(ServerboundInteractPacket.createAttackPacket(crystal, mc.player.isShiftKeyDown()));
        if (cfg.breakSwing.get())
            mc.player.connection.send(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
        cpsCounter.updateCounter();
    }

    private void doBreak(AutoCrystal cfg) {
        BreakTarget target = bestCrystal(cfg);
        if (target == null) return;
        if (mc.player == null) return;
        if (!cfg.breakMultitask.get() && mc.player.isUsingItem()) return;
        if (!isInBreakRangeNow(target.crystal(), cfg)) return;

        if (cfg.breakRotate.get()) {
            Vec3 pos = PacketLimits.isNcp()
                    ? target.crystal().position()
                    : getClosestPointToEye(mc.player.getEyePosition(), target.crystal().getBoundingBox());
            performSilentAt(pos);
        }

        if (!canBreak(target.crystal(), cfg)) return;

        markCombatActivity();

        int id = target.crystal().getId();
        int hits = crystalHits.getOrDefault(id, 0);
        if (hits >= cfg.breakInhibit.get() && target.crystal().tickCount < 20) return;

        if (mc.gameMode == null) return;
        mc.gameMode.attack(mc.player, target.crystal());
        if (cfg.breakSwing.get()) mc.player.swing(InteractionHand.MAIN_HAND);

        if (cfg.breakSequential.get() != AutoCrystal.Sequential.FULL) cpsCounter.updateCounter();
        crystalHits.put(id, hits + 1);
        breakTimer = cfg.breakDelay.get();
    }

    private BreakTarget bestCrystal(AutoCrystal cfg) {
        if (mc.player == null || mc.level == null) return null;

        BreakTarget best = null;

        for (Entity e : getEndCrystals()) {
            if (!(e instanceof EndCrystal crystal)) continue;
            if (crystal.tickCount < cfg.breakAge.get()) continue;

            long posKey = crystal.blockPosition().asLong();
            if (crystal.tickCount < 20 && !crystalPlaces.containsKey(posKey)) continue;

            if (!isInBreakRangeNow(crystal, cfg)) continue;

            Vec3 pos = getClosestPointToEye(mc.player.getEyePosition(), crystal.getBoundingBox());
            boolean insideBox = crystal.getBoundingBox().contains(mc.player.getEyePosition());
            float yaw = getYRotToVec(mc.player.getEyePosition(), pos);
            float pitch = getXRotToVec(mc.player.getEyePosition(), pos);
            var perfect = raycastTarget(mc.player, crystal, cfg.breakRange.get(), yaw, pitch);
            if (!insideBox && perfect == null) continue;

            float totalDamage = calculateDamage(crystal.position(), cfg);
            if (totalDamage <= -0.9f) continue;

            if (best == null || totalDamage > best.totalDamage())
                best = new BreakTarget(crystal, totalDamage);
        }

        if (best != null && best.totalDamage() <= 0.0f) return null;
        return best;
    }

    private boolean canBreak(EndCrystal crystal, AutoCrystal cfg) {
        if (mc.player == null || mc.level == null) return false;
        if (crystal == null || !crystal.isAlive()) return false;
        if (!cfg.breakRotate.get()) return true;

        boolean insideBox = crystal.getBoundingBox().contains(mc.player.getEyePosition());
        RotationManager rm = RotationManager.get();
        var serverCheck = raycastTarget(mc.player, crystal, cfg.breakRange.get(),
            rm.getServerYaw(), rm.getServerPitch());
        return serverCheck != null || insideBox;
    }

    // ΓöÇΓöÇΓöÇ Place ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    private boolean doPlace(PlaceTarget target, AutoCrystal cfg) {
        return doPlace(target, cfg, false);
    }

    private boolean doPlace(PlaceTarget target, AutoCrystal cfg, boolean forceRotate) {
        if (target == null || target.totalDamage() < 0) return false;
        if (mc.player == null || mc.level == null) return false;
        if (mc.getConnection() == null) return false;
        if (mc.gameMode == null) return false;
        if (!cfg.placeMultitask.get() && mc.player.isUsingItem()) return false;
        if (!isInPlaceRangeNow(target.pos(), cfg)) return false;

        BlockPos base = target.pos().below();
        BlockHitResult hit;
        Vec3 rotTarget;

        if (cfg.placeStrictDirection.get()) {
            hit = getStrictPlaceHitResult(base);
            if (hit == null) return false;
            rotTarget = hit.getLocation();
        } else {
            // Non-strict: normally send the packet on UP and rotate to the
            // closest face. When the base is at or above eye level, the UP
            // face is geometrically unreachable from the gaze ray ΓÇö Grim
            // would reject it (and the failed place leaves a ghost-item
            // hotbar desync from the silent swap). Fall back to the strict
            // raycast for those positions: it picks the actually visible
            // face and rotates at the same hit point, so Grim accepts it.
            Vec3 eye = mc.player.getEyePosition();
            if (eye.y <= base.getY() + 1.0) {
                hit = getStrictPlaceHitResult(base);
                if (hit == null) return false;
                rotTarget = hit.getLocation();
            } else {
                Direction closest = getPlaceDirection(base);
                if (closest == null) return false;
                rotTarget = getPlaceVector(base, closest);
                hit = new BlockHitResult(getPlaceVector(base, Direction.UP), Direction.UP, base, true);
            }
        }

        if (forceRotate || cfg.placeRotate.get()) {
            rotatePlace(rotTarget);
        }

        // Budget: only the UseItemOn packet counts as an interaction.
        // Slot packets and container clicks are separate rate-limit categories.
        if (!reserveInteractionBudget(1)) return false;

        InventoryUtil.FindItemResult hotbar = InventoryUtil.findInHotbar(Items.END_CRYSTAL);
        boolean isOffhand = mc.player.getOffhandItem().is(Items.END_CRYSTAL);

        if (cfg.placeSwapMode.get() == AutoCrystal.CrystalSwapMode.OffhandSilent) {
            if (!placeOffhandSilent(hit, hotbar, isOffhand, cfg)) return false;
            lastPlaceTarget = target;
            lastTotalDamage = target.totalDamage();
            markCombatActivity();
            crystalPlaces.put(target.pos().asLong(), 0);
            placeTimer = cfg.placeDelay.get();
            return true;
        }

        if (isOffhand) {
            // ΓöÇΓöÇ Crystal in offhand ΓÇö use directly ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ
            sendPlacePacket(hit, InteractionHand.OFF_HAND);
            if (cfg.placeSwing.get()) mc.player.swing(InteractionHand.OFF_HAND);
        } else if (hotbar.found() && hotbar.isMainHand()) {
            // ΓöÇΓöÇ Crystal in main hand ΓÇö use vanilla prediction ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ
            // gameMode.startPrediction handles client-side simulation
            // (entity spawn prediction + stack shrink) so the count and
            // crystal entity stay perfectly in sync without manual shrink.
            mc.gameMode.startPrediction(mc.level, id ->
                    new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, id));
            if (cfg.placeSwing.get()) mc.player.swing(InteractionHand.MAIN_HAND);
            lastCrystalHotbarSlot = hotbar.slot();
        } else if (hotbar.found()) {
            // ΓöÇΓöÇ Crystal in hotbar (different slot) ΓÇö packet-only spoof ΓöÇ
            // Mirrors EntityInteractUtil's swapBack hotbar path exactly:
            // send SetCarriedItem ΓåÆ UseItemOn ΓåÆ SetCarriedItem.  Never
            // touches the client selectedSlot ΓåÆ zero visual flicker.
            if (SwapManager.get().getSwapMode() == SwapManager.SwapMode.None) return false;
            if (SwapManager.get().isSilentSwapActive()) return false;

            int selectedSlot = mc.player.getInventory().getSelectedSlot();
            int targetSlot = hotbar.slot();
            boolean spoofed = targetSlot != selectedSlot;

            if (spoofed) sendCarriedItemPacket(targetSlot);
            try {
                sendPlacePacket(hit, InteractionHand.MAIN_HAND);
                // Do NOT shrink the target slot client-side.  At high CPS many
                // placements fail server-side (position already occupied, etc.)
                // so the server never decrements those ΓÇö but we would have,
                // causing a progressive count desync.  The client would think
                // the slot is empty ΓåÆ fall through to container swap ΓåÆ ghost
                // items + Replenish interference.  Let the server's
                // broadcastChanges be the authoritative source for counts.
                if (cfg.placeSwing.get()) mc.player.swing(InteractionHand.MAIN_HAND);
            } finally {
                if (spoofed) sendCarriedItemPacket(selectedSlot);
            }
            lastCrystalHotbarSlot = targetSlot;
        } else {
            // ΓöÇΓöÇ Crystal not in hotbar ΓåÆ SwapManager container swap ΓöÇΓöÇΓöÇΓöÇ
            InventoryUtil.FindItemResult crystal = InventoryUtil.find(Items.END_CRYSTAL);
            if (!crystal.found()) return false;
            if (SwapManager.get().isSlotLocked(crystal.slot())) return false;

            if (!SwapManager.get().beginSwap(crystal, true)) return false;
            boolean wasContainerSwap = SwapManager.get().isInstantSwapContainerBased();
            try {
                sendPlacePacket(hit, InteractionHand.MAIN_HAND);
                if (wasContainerSwap && !mc.player.getAbilities().instabuild) {
                    ItemStack held = mc.player.getMainHandItem();
                    if (!held.isEmpty()) held.shrink(1);
                }
                if (cfg.placeSwing.get()) mc.player.swing(InteractionHand.MAIN_HAND);
            } finally {
                SwapManager.get().endSwap(true);
                if (wasContainerSwap && mc.player != null) {
                    mc.player.inventoryMenu.incrementStateId();
                }
            }
        }

        lastPlaceTarget = target;
        lastTotalDamage = target.totalDamage();
        markCombatActivity();
        crystalPlaces.put(target.pos().asLong(), 0);
        placeTimer = cfg.placeDelay.get();
        return true;
    }

    /**
     * OffhandSilent: spoof a hotbar crystal server-side, hotkey it into the offhand,
     * place with OFF_HAND, then hotkey/silent-slot back in the same tick.
     */
    private boolean placeOffhandSilent(BlockHitResult hit, InventoryUtil.FindItemResult hotbar,
                                       boolean isOffhand, AutoCrystal cfg) {
        if (mc.player == null || mc.getConnection() == null) return false;

        if (isOffhand) {
            sendPlacePacket(hit, InteractionHand.OFF_HAND);
            if (cfg.placeSwing.get()) mc.player.swing(InteractionHand.OFF_HAND);
            return true;
        }

        if (!hotbar.found()) return false;
        if (!canSendOffhandSwapPair()) return false;

        int selectedSlot = mc.player.getInventory().getSelectedSlot();
        int targetSlot = hotbar.slot();
        boolean spoofed = targetSlot != selectedSlot;
        boolean swappedToOffhand = false;

        if (spoofed) sendCarriedItemPacket(targetSlot);
        try {
            sendOffhandSwapPacket();
            swappedToOffhand = true;

            sendPlacePacket(hit, InteractionHand.OFF_HAND);
            if (cfg.placeSwing.get()) mc.player.swing(InteractionHand.OFF_HAND);

            lastCrystalHotbarSlot = targetSlot;
            return true;
        } finally {
            if (swappedToOffhand) sendOffhandSwapPacket();
            if (spoofed) sendCarriedItemPacket(selectedSlot);
        }
    }

    private boolean tryPlaceSilentMineRebreak(AutoCrystal cfg, RebreakPlaceThread thread) {
        if (mc.player == null || mc.level == null) return false;
        if (!cfg.placeAntiFeetTrap.get()) return false;
        if (cfg.pauseOnEat.get() && mc.player.isUsingItem()) return false;
        if (placeTimer > 0) return false;

        AutoMine autoMine = AutoMine.get();
        if (autoMine == null || !autoMine.hasValidTarget()) return false;

        Player autoMineTarget = autoMine.getTargetPlayer();
        if (!isValidAutoCrystalTarget(autoMineTarget, cfg)) return false;

        SilentMine sm = SilentMine.get();
        if (sm == null || !sm.isEnabled()) return false;

        BlockPos rebreakPos = sm.getRebreakPos();
        if (rebreakPos == null) return false;
        if (wasRebreakPlacedThisTick(rebreakPos)) return false;
        if (!canUseSilentMineRebreakPlace(rebreakPos, cfg)) return false;
        if (!markRebreakPlaceAttempt(thread)) return false;

        BlockPos base = rebreakPos.below();
        Vec3 crystalPos = new Vec3(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 0.5);
        float damage = calculateDamage(crystalPos, cfg);
        if (damage <= 0.0f) return false;
        markCombatActivity();

        boolean placed = doPlace(new PlaceTarget(rebreakPos.immutable(), damage), cfg);
        if (placed) {
            lastSuccessfulRebreakPlaceTick = mc.level.getGameTime();
            lastSuccessfulRebreakPlacePos = rebreakPos.immutable();
        }
        return placed;
    }

    /**
     * External pre-place hook used by AutoMine for anti-surround sync and extend denial.
     * The position is the crystal cell above an obsidian/bedrock base, not the base block.
     */
    public boolean preplaceCrystal(BlockPos pos, boolean snap) {
        AutoCrystal cfg = AutoCrystal.get();
        if (cfg == null || !cfg.isEnabled()) return false;
        if (mc.player == null || mc.level == null || pos == null) return false;
        if (!canUseSilentMineRebreakPlace(pos, cfg)) return false;

        // Display the actual damage this preplace would do so the HUD doesn't lie with 0.0.
        // We deliberately bypass the min-damage / no-self-pop gates that calculateDamage()
        // applies ΓÇö the preplace is a denial action that must fire regardless of damage,
        // but the operator still wants to see what it's hitting for.
        return doPlace(new PlaceTarget(pos.immutable(), estimatePreplaceDamage(pos, cfg)), cfg, snap);
    }

    /**
     * Returns the highest crystal damage this preplace would deal to any non-friend player
     * inside {@link AutoCrystal#targetRange}. Purely for HUD/feedback accuracy ΓÇö does not
     * gate placement.
     */
    private float estimatePreplaceDamage(BlockPos pos, AutoCrystal cfg) {
        if (mc.player == null || mc.level == null) return 0f;
        BlockPos base = pos.below();
        Vec3 crystalPos = new Vec3(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 0.5);
        Set<BlockPos> ignored = ignoredBlocks(cfg);
        double rangeSq = cfg.targetRange.get() * cfg.targetRange.get();
        float best = 0f;
        for (Player player : mc.level.players()) {
            if (player == mc.player) continue;
            if (RelationsConfig.get().isFriend(player)) continue;
            if (player.distanceToSqr(mc.player) > rangeSq) continue;
            float dmg = DamageUtil.crystalDamage(
                    player, player.position(), player.getBoundingBox(),
                    crystalPos, DamageUtil.BLOCK_CHECK,
                    cfg.assumeBestArmor.get(), ignored);
            if (dmg > best) best = dmg;
        }
        return best;
    }

    private boolean wasRebreakPlacedThisTick(BlockPos pos) {
        return mc.level != null
                && lastSuccessfulRebreakPlaceTick == mc.level.getGameTime()
                && pos.equals(lastSuccessfulRebreakPlacePos);
    }

    private boolean canUseSilentMineRebreakPlace(BlockPos pos, AutoCrystal cfg) {
        if (!isInPlaceRangeNow(pos, cfg)) return false;
        if (!isAntiSurroundPlacementPos(pos)) return false;

        AABB checkIntersects = new AABB(
                pos.getX(), pos.getY(), pos.getZ(),
                pos.getX() + 1.0, pos.getY() + 2.0, pos.getZ() + 1.0);
        for (Entity entity : mc.level.getEntities(null, checkIntersects)) {
            if (cfg.placeIgnoreItems.get() && entity instanceof ItemEntity item && item.tickCount <= 5) continue;
            if (entity instanceof EndCrystal crystal
                    && (crystal.tickCount < 5 || crystal.blockPosition().equals(pos))) continue;
            return false;
        }

        return true;
    }

    private boolean isValidAutoCrystalTarget(Player target, AutoCrystal cfg) {
        if (mc.player == null || mc.level == null || target == null) return false;
        if (target == mc.player) return false;
        if (isMarkedDead(target)) return false;
        if (target.isDeadOrDying() || target.getHealth() <= 0) return false;
        if (!RelationsConfig.get().shouldAttack(target)) return false;

        double maxRange = cfg.targetRange.get();
        return mc.player.distanceToSqr(target) <= maxRange * maxRange;
    }

    private boolean markRebreakPlaceAttempt(RebreakPlaceThread thread) {
        if (mc.level == null) return false;

        long tick = mc.level.getGameTime();
        if (thread == RebreakPlaceThread.TICK) {
            if (lastTickThreadRebreakPlaceAttemptTick == tick) return false;
            lastTickThreadRebreakPlaceAttemptTick = tick;
            return true;
        }

        if (lastRenderThreadRebreakPlaceAttemptTick == tick) return false;
        lastRenderThreadRebreakPlaceAttemptTick = tick;
        return true;
    }

    // ΓöÇΓöÇΓöÇ Snapshot-based damage calculation (async) ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    private AutoCrystalSnapshot doSnapshot(long tickId, AutoCrystalSnapshot.DebugInfo dbg, AutoCrystal cfg) {
        Vec3 eyePos = mc.player.getEyePosition();
        BlockPos playerPos = mc.player.blockPosition();

        double pr = cfg.placeRange.get();
        double br = cfg.breakRange.get();
        double minDmg = cfg.minDamage.get();

        List<? extends Player> entities = mc.level.players().stream()
                .filter(e -> e.distanceToSqr(mc.player) <= cfg.targetRange.get() * cfg.targetRange.get())
                .toList();
        dbg.targetsTotal = entities.size();

        ArrayList<AutoCrystalSnapshot.TargetData> targets = new ArrayList<>();

        for (Player e : entities) {
            if (e.isDeadOrDying()) continue;
            if (isMarkedDead(e)) continue;
            if (RelationsConfig.get().isFriend(e)) continue;

            dbg.targetsValid++;

            int resistanceAmp = -1;
            MobEffectInstance eff = e.getEffect(MobEffects.RESISTANCE);
            if (eff != null) resistanceAmp = eff.getAmplifier();

            byte mask = 0;
            if (!e.getItemBySlot(EquipmentSlot.HEAD).isEmpty()) mask |= 1;
            if (!e.getItemBySlot(EquipmentSlot.CHEST).isEmpty()) mask |= 2;
            if (!e.getItemBySlot(EquipmentSlot.LEGS).isEmpty()) mask |= 4;
            if (!e.getItemBySlot(EquipmentSlot.FEET).isEmpty()) mask |= 8;

            int prot = 0;
            int blastProt = 0;

            if (!cfg.assumeBestArmor.get()) {
                for (EquipmentSlot slot : ARMOR_SLOTS) {
                    ItemStack stack = e.getItemBySlot(slot);
                    if (stack.isEmpty()) continue;
                    prot += EnchantUtil.getLevel(stack, Enchantments.PROTECTION);
                    blastProt += EnchantUtil.getLevel(stack, Enchantments.BLAST_PROTECTION);
                }
            }

            boolean broken = false;
            int threshold = (int) (ARMOR_BALANCE * 100.0);
            for (EquipmentSlot slot : ARMOR_SLOTS) {
                ItemStack stack = e.getItemBySlot(slot);
                if (stack.isEmpty()) continue;
                if (DamageUtil.isBroken(stack, threshold)) {
                    broken = true;
                    break;
                }
            }

            Vec3 targetPos = e.position();
            AABB targetBox = e.getBoundingBox();

            if (cfg.prediction.get() && e.getId() != mc.player.getId()) {
                int ticks = cfg.predictionTicks.get();
                PredictMovementUtils.PredictedEntity predicted = PredictMovementUtils.predict(
                        PredictMovementUtils.toPredicted(e), ticks, t -> Vec3.ZERO
                );
                targetPos = predicted.pos;
                Vec3 delta = targetPos.subtract(e.position());
                targetBox = e.getBoundingBox().move(delta);
            }

            targets.add(new AutoCrystalSnapshot.TargetData(
                    e.getId(), targetPos, targetBox,
                    (float) Math.floor(e.getAttributeValue(Attributes.ARMOR)),
                    (float) e.getAttributeValue(Attributes.ARMOR_TOUGHNESS),
                    resistanceAmp, mask, prot, blastProt,
                    e.getHealth(), e.getAbsorptionAmount(), broken));
        }

        int r = (int) Math.ceil(pr);
        int rr = r * r;

        ArrayList<BlockPos> candidates = new ArrayList<>();
        Set<BlockPos> damagePassthroughBlocks = silentMineDamagePassthroughBlocks(cfg);
        Set<BlockPos> ignored = ignoredBlocks(cfg, damagePassthroughBlocks);

        for (int x = -r; x <= r; x++) {
            for (int y = -r; y <= r; y++) {
                for (int z = -r; z <= r; z++) {
                    if (x * x + y * y + z * z > rr) continue;

                    BlockPos pos = playerPos.offset(x, y, z);
                    BlockPos base = pos.below();

                    BlockState baseState = mc.level.getBlockState(base);
                    if (!baseState.is(Blocks.OBSIDIAN) && !baseState.is(Blocks.BEDROCK)) {
                        dbg.candidatesBadBase++;
                        continue;
                    }

                    BlockState posState = mc.level.getBlockState(pos);
                    if (!posState.isAir() && !posState.is(Blocks.FIRE) && !posState.is(Blocks.SOUL_FIRE)) {
                        dbg.candidatesNotAir++;
                        continue;
                    }

                    AABB blockBox = new AABB(pos);
                    if (eyePos.distanceTo(getClampClosestPoint(eyePos, blockBox)) > pr) {
                        dbg.candidatesOutPlaceRange++;
                        continue;
                    }

                    Vec3 crystalPos = new Vec3(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 0.5);
                    AABB crystalBox = new AABB(
                            crystalPos.x - 1, crystalPos.y, crystalPos.z - 1,
                            crystalPos.x + 1, crystalPos.y + 2.0, crystalPos.z + 1);

                    if (eyePos.distanceTo(getClampClosestPoint(eyePos, crystalBox)) > br) {
                        dbg.candidatesOutBreakRange++;
                        continue;
                    }

                    AABB checkIntersects = new AABB(
                            base.getX(), base.getY() + 1, base.getZ(),
                            base.getX() + 1, base.getY() + 2, base.getZ() + 1);

                    boolean blocked = false;
                    for (Entity e2 : mc.level.getEntities(null, checkIntersects)) {
                        if (cfg.placeIgnoreItems.get() && e2 instanceof ItemEntity item && item.tickCount <= 5) continue;
                        if (e2 instanceof EndCrystal crystal && crystal.tickCount < 5) continue;
                        if (e2 instanceof EndCrystal crystal && crystal.blockPosition().equals(pos)) continue;
                        blocked = true;
                        break;
                    }

                    if (blocked) {
                        dbg.candidatesBlocked++;
                        continue;
                    }
                    dbg.candidatesTotal++;
                    candidates.add(pos);
                }
            }
        }

        return new AutoCrystalSnapshot(
                tickId, mc.player.getId(), eyePos, playerPos, pr, br, minDmg,
                cfg.assumeBestArmor.get(), mc.level.getDifficulty(), true, mc.level,
                targets.toArray(new AutoCrystalSnapshot.TargetData[0]),
                candidates.toArray(new BlockPos[0]), ignored,
                preferredAntiFeetTrapPositions(cfg));
    }

    private PlaceTarget findNextPlaceTargetForSnapshot(AutoCrystalSnapshot snap,
                                                       AutoCrystalSnapshot.DebugInfo dbg,
                                                       AutoCrystal cfg) {
        // Evaluate preferred positions (anti-surround / rebreak)
        PlaceTarget preferred = null;
        Set<BlockPos> preferredPos = snap.preferredPos();
        if (preferredPos != null && !preferredPos.isEmpty()) {
            for (BlockPos pos : snap.candidatePos()) {
                if (!preferredPos.contains(pos)) continue;
                BlockPos base = pos.below();
                Vec3 crystalPos = new Vec3(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 0.5);
                float dmg = calculateDamageForSnapshot(crystalPos, snap, dbg, cfg);
                if (dmg < 0) continue;
                if (preferred == null || dmg > preferred.totalDamage())
                    preferred = new PlaceTarget(pos, dmg);
            }
        }

        // Always evaluate all candidates to find the global best
        PlaceTarget best = null;
        for (BlockPos pos : snap.candidatePos()) {
            BlockPos base = pos.below();
            Vec3 crystalPos = new Vec3(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 0.5);
            float dmg = calculateDamageForSnapshot(crystalPos, snap, dbg, cfg);
            if (dmg < 0) continue;
            if (best == null || dmg > best.totalDamage())
                best = new PlaceTarget(pos, dmg);
        }

        // If a preferred (rebreak) placement exists, use it unless the best
        // option deals significantly more damage than the threshold allows.
        if (preferred != null) {
            float threshold = cfg.placeAntiFeetTrapDmgThreshold.get();
            if (best == null || best.totalDamage() - preferred.totalDamage() <= threshold) {
                dbg.bestFound = 1;
                return preferred;
            }
        }

        if (best != null) dbg.bestFound = 1;
        return best;
    }

    private float calculateDamageForSnapshot(Vec3 explosionPos, AutoCrystalSnapshot snap,
                                             AutoCrystalSnapshot.DebugInfo dbg, AutoCrystal cfg) {
        float total = 0.0f;
        boolean any = false;

        for (var t : snap.targets()) {
            double dist = t.pos().distanceTo(explosionPos);
            if (dist > 12.0) continue;

            double exposure = calculateExposureForSnapshot(explosionPos, t.box(), snap);
            if (exposure <= 0.0) continue;

            double impact = (1.0 - (dist / 12.0)) * exposure;
            if (impact <= 0.0) continue;

            float baseDamage = (float) ((impact * impact + impact) / 2.0 * 7.0 * 12.0 + 1.0);
            float dmg = applyReductionsForSnapshot(baseDamage, t, snap);

            if (t.id() == snap.selfId()) {
                if (dmg > cfg.maxSelfDamage.get()) {
                    dbg.dmgRejectedSelf++;
                    return -1f;
                }
                if (cfg.noSelfPop.get() && dmg + 1.5f >= t.health() + t.absorption()) {
                    dbg.dmgRejectedNoSelfPop++;
                    return -1f;
                }
                continue;
            }

            double dynMin = getMinDamage(t.health(), t.absorption(), t.armorBroken(), cfg);
            if (dmg < dynMin) {
                dbg.dmgRejectedMin++;
                continue;
            }

            total += dmg;
            any = true;
        }
        return any ? total : -1.0f;
    }

    private float applyReductionsForSnapshot(float damage, AutoCrystalSnapshot.TargetData t,
                                             AutoCrystalSnapshot snap) {
        if (snap.scalesWithDifficulty()) {
            switch (snap.difficulty()) {
                case EASY -> damage = Math.min(damage / 2f + 1f, damage);
                case HARD -> damage *= 1.5f;
            }
        }

        damage = getDamageAfterAbsorbForSnapshot(damage, t.armor(), t.toughness());
        if (t.resistanceAmp() >= 0) {
            damage *= 1.0f - 0.2f * (t.resistanceAmp() + 1);
        }
        // Never optimistically assume best armor for self ΓÇö always use real values.
        boolean assumeBest = snap.assumeBestArmor() && t.id() != snap.selfId();
        damage = reduceByProtectionForSnapshot(damage, t, assumeBest);
        return Math.max(damage, 0.0f);
    }

    private float reduceByProtectionForSnapshot(float damage, AutoCrystalSnapshot.TargetData t,
                                                boolean assumeBestArmor) {
        int totalProtection = 0;
        if (assumeBestArmor) {
            if ((t.armorMask() & 1) != 0) totalProtection += 4;  // head
            if ((t.armorMask() & 2) != 0) totalProtection += 4;  // chest
            if ((t.armorMask() & 8) != 0) totalProtection += 4;  // feet
            if ((t.armorMask() & 4) != 0) totalProtection += 8;  // legs (blast prot)
        } else {
            totalProtection += t.prot();
            totalProtection += 2 * t.blastProt();
        }

        totalProtection = Mth.clamp(totalProtection, 0, 20);
        return damage * (1.0f - totalProtection / 25.0f);
    }

    private float calculateExposureForSnapshot(Vec3 source, AABB box, AutoCrystalSnapshot snap) {
        double dx = box.getXsize();
        double dy = box.getYsize();
        double dz = box.getZsize();

        int steps = 2;
        int hits = 0;
        int misses = 0;

        DamageUtil.ExposureContext ctx = new DamageUtil.ExposureContext(Vec3.ZERO, Vec3.ZERO);

        for (double x = 0; x <= dx; x += dx / steps) {
            for (double y = 0; y <= dy; y += dy / steps) {
                for (double z = 0; z <= dz; z += dz / steps) {
                    Vec3 pos = new Vec3(box.minX + x, box.minY + y, box.minZ + z);
                    ctx.set(pos, source);
                    if (raycastForSnapshot(ctx, snap) == null) misses++;
                    hits++;
                }
            }
        }

        return hits == 0 ? 0f : (float) misses / hits;
    }

    private BlockHitResult raycastForSnapshot(DamageUtil.ExposureContext ctx,
                                              AutoCrystalSnapshot snap) {
        return BlockGetter.traverseBlocks(
                ctx.start(), ctx.end(), ctx,
                (context, pos) -> {
                    if (snap.ignoredBlocks() != null && snap.ignoredBlocks().contains(pos))
                        return null;
                    BlockState state = getBlockFast(snap.level(), pos);
                    return state.getCollisionShape(snap.level(), pos)
                            .clip(context.start(), context.end(), pos);
                },
                context -> null
        );
    }

    public static float getDamageAfterAbsorbForSnapshot(float damage, float armor, float toughness) {
        float i = 2.0F + toughness / 4.0F;
        float j = Mth.clamp(armor - damage / i, armor * 0.2F, 20.0F);
        float k = j / 25.0F;
        return damage * (1.0F - k);
    }

    // ΓöÇΓöÇΓöÇ Live damage (for break target selection & re-validation) ΓöÇ

    /** Explosion radius of an end crystal ΓÇö other crystals within this range will chain. */
    private static final double CRYSTAL_EXPLOSION_RADIUS = 6.0;

    /**
     * Worst-case self damage from breaking the crystal at {@code crystalPos}: includes
     * potential chain damage from any other live end crystal within explosion radius.
     */
    private float computeSelfDamageWithChain(Vec3 crystalPos, AutoCrystal cfg, Set<BlockPos> ignored) {
        if (mc.player == null) return 0f;

        float total = DamageUtil.crystalDamage(
                mc.player, mc.player.position(), mc.player.getBoundingBox(),
                crystalPos, DamageUtil.BLOCK_CHECK,
                false, ignored);

        // Add chain damage from other live crystals within explosion radius
        for (Entity e : getEndCrystals()) {
            if (!(e instanceof EndCrystal other)) continue;
            if (!other.isAlive()) continue;
            Vec3 otherPos = other.position();
            if (otherPos.distanceToSqr(crystalPos) > CRYSTAL_EXPLOSION_RADIUS * CRYSTAL_EXPLOSION_RADIUS) continue;
            if (otherPos.distanceToSqr(crystalPos) < 1.0e-4) continue; // same crystal
            total += DamageUtil.crystalDamage(
                    mc.player, mc.player.position(), mc.player.getBoundingBox(),
                    otherPos, DamageUtil.BLOCK_CHECK,
                    false, ignored);
        }
        return total;
    }

    private float calculateDamage(Vec3 crystalPos, AutoCrystal cfg) {
        if (mc.player == null || mc.level == null) return 0f;

        float total = -1f;
        boolean any = false;
        Set<BlockPos> ignored = ignoredBlocks(cfg);

        // Self-damage check first (with chain aggregation)
        float selfDmg = computeSelfDamageWithChain(crystalPos, cfg, ignored);
        if (selfDmg > cfg.maxSelfDamage.get()) return -1f;
        if (cfg.noSelfPop.get() && selfDmg + 1.5f >= mc.player.getHealth() + mc.player.getAbsorptionAmount())
            return -1f;
        if (cfg.antiSuicide.get() && selfDmg >= mc.player.getHealth() + mc.player.getAbsorptionAmount())
            return -1f;

        for (Player player : mc.level.players()) {
            if (player == mc.player) continue;
            if (player.distanceToSqr(mc.player) > cfg.targetRange.get() * cfg.targetRange.get()) continue;

            float dmg = DamageUtil.crystalDamage(
                    player, player.position(), player.getBoundingBox(),
                    crystalPos, DamageUtil.BLOCK_CHECK,
                    cfg.assumeBestArmor.get(), ignored);

            if (RelationsConfig.get().isFriend(player)) continue;

            boolean armorBroken = isAnyArmorBroken(player);
            double dynMin = getMinDamage(player.getHealth(), player.getAbsorptionAmount(),
                    armorBroken, cfg);
            if (dmg < dynMin) continue;

            total += dmg;
            any = true;
        }

        return any ? total : -1.0f;
    }

    // ΓöÇΓöÇΓöÇ Ignored blocks (terrain) ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    private Set<BlockPos> ignoredBlocks(AutoCrystal cfg) {
        return ignoredBlocks(cfg, silentMineDamagePassthroughBlocks(cfg));
    }

    private Set<BlockPos> ignoredBlocks(AutoCrystal cfg, Set<BlockPos> damagePassthroughBlocks) {
        Set<BlockPos> ignored = new HashSet<>();

        if (mc.player == null || mc.level == null) return ignored;

        if (cfg.placeIgnoreTerrain.get()) {
            int r = cfg.placeRange.get().intValue() + 2;
            BlockPos center = mc.player.blockPosition();

            for (int x = -r; x <= r; x++) {
                for (int y = -r; y <= r; y++) {
                    for (int z = -r; z <= r; z++) {
                        BlockPos pos = center.offset(x, y, z);
                        BlockState state = mc.level.getBlockState(pos);
                        if (state.isAir()) continue;
                        if (state.getBlock().getExplosionResistance() < 600) {
                            ignored.add(pos.immutable());
                        }
                    }
                }
            }
        }

        if (damagePassthroughBlocks != null && !damagePassthroughBlocks.isEmpty()) {
            ignored.addAll(damagePassthroughBlocks);
        }

        return ignored;
    }

    private Set<BlockPos> silentMineDamagePassthroughBlocks(AutoCrystal cfg) {
        Set<BlockPos> passthrough = new HashSet<>();

        SilentMine sm = SilentMine.get();
        if (sm == null || !sm.isEnabled()) return passthrough;

        // Always treat SilentMine targets as transparent for damage raycasts once
        // they reach the configured mining threshold, regardless of anti-surround.
        // hypotheticalDamage bypasses the threshold entirely (treats targets as already air).
        double mineThreshold = cfg.placeAntiFeetTrapFactor.get();
        boolean hypothetical = cfg.hypotheticalDamage.get();
        if (!hypothetical && mineThreshold <= 0.0) return passthrough;

        addDamagePassthroughBlock(passthrough, sm.getDelayedDestroyPos(), sm.getPrimaryProgress(), mineThreshold, hypothetical);
        addDamagePassthroughBlock(passthrough, sm.getDoubleMinePos(), sm.getDoubleMineProgress(), mineThreshold, hypothetical);
        addDamagePassthroughBlock(passthrough, sm.getRebreakPos(), sm.getRebreakProgress(), mineThreshold, hypothetical);

        return passthrough;
    }

    private void addDamagePassthroughBlock(Set<BlockPos> passthrough, BlockPos pos, double progress, double threshold, boolean hypothetical) {
        if (pos == null || mc.level == null) return;
        if (!hypothetical && progress < threshold) return;
        passthrough.add(pos.immutable());
    }

    private Set<BlockPos> preferredAntiFeetTrapPositions(AutoCrystal cfg) {
        if (!cfg.placeAntiFeetTrap.get()) return Set.of();

        SilentMine sm = SilentMine.get();
        if (sm == null || !sm.isEnabled()) return Set.of();

        Set<BlockPos> preferred = new LinkedHashSet<>();

        // Crystal candidate cells are AIR cells sitting ON TOP of a solid base.
        // SilentMine's *Pos accessors return the block being mined (currently still
        // obsidian/bedrock ΓÇö solid for the duration of the mine). The candidate to
        // "prefer" is therefore minePos.above(): the cell one above the mining block,
        // because clicking the still-solid mining block's TOP face spawns the crystal
        // at that cell.
        //
        // Gate by in-flight progress (0 < p < 1) ΓÇö matches meteor reference.
        // No actual world-block check: we trust the SilentMine state machine.
        addPreferredAboveMineBlock(preferred, sm.getDelayedDestroyPos(), sm.getPrimaryProgress());
        addPreferredAboveMineBlock(preferred, sm.getDoubleMinePos(), sm.getDoubleMineProgress());
        addPreferredAboveMineBlock(preferred, sm.getRebreakPos(), sm.getRebreakProgress());

        return preferred;
    }

    private void addPreferredAboveMineBlock(Set<BlockPos> preferred, BlockPos minePos, double progress) {
        if (minePos == null || mc.level == null) return;
        if (progress <= 0.0 || progress >= 1.0) return;
        preferred.add(minePos.above().immutable());
    }

    private void addPreferredAntiSurroundPosition(Set<BlockPos> preferred, BlockPos pos) {
        if (pos == null || mc.level == null) return;
        if (!isAntiSurroundPlacementPos(pos)) return;
        preferred.add(pos.immutable());
    }

    private boolean isAntiSurroundPlacementPos(BlockPos pos) {
        BlockState baseState = mc.level.getBlockState(pos.below());
        if (!baseState.is(Blocks.OBSIDIAN) && !baseState.is(Blocks.BEDROCK)) return false;

        BlockState placeState = mc.level.getBlockState(pos);
        return placeState.isAir()
            || placeState.is(Blocks.FIRE)
            || placeState.is(Blocks.SOUL_FIRE);
    }

    // ΓöÇΓöÇΓöÇ Helpers ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    private void update() {
        lastPlaceTarget = null;
        lastTotalDamage = 0;
        lastCalcTimeMs = 0;

        LongIterator it = crystalPlaces.keySet().iterator();
        while (it.hasNext()) {
            long key = it.nextLong();
            int age = crystalPlaces.get(key) + 1;
            if (age > 35) it.remove();
            else crystalPlaces.put(key, age);
        }
    }

    private double getMinDamage(float health, float absorption, boolean armorBroken,
                                AutoCrystal cfg) {
        double min = cfg.minDamage.get();
        int div = Math.max(1, cfg.balance.get());

        float hp = health + absorption;
        float hpPercent = hp / 36.0f;

        if (hpPercent <= cfg.healthBalance.get()) min /= div;
        if (armorBroken) min /= div;

        return min;
    }

    private boolean isAnyArmorBroken(Player p) {
        int threshold = (int) (ARMOR_BALANCE * 100.0);
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            ItemStack stack = p.getItemBySlot(slot);
            if (stack.isEmpty()) continue;
            if (DamageUtil.isBroken(stack, threshold)) return true;
        }
        return false;
    }

    private boolean isInPlaceRangeNow(BlockPos crystalPos, AutoCrystal cfg) {
        if (mc.player == null) return false;
        Vec3 eye = mc.player.getEyePosition();
        return eye.distanceTo(getClampClosestPoint(eye, new AABB(crystalPos))) <= cfg.placeRange.get();
    }

    private boolean isInBreakRangeNow(EndCrystal crystal, AutoCrystal cfg) {
        if (mc.player == null || crystal == null || !crystal.isAlive()) return false;
        Vec3 eye = mc.player.getEyePosition();
        return eye.distanceTo(getClampClosestPoint(eye, crystal.getBoundingBox())) <= cfg.breakRange.get();
    }

    private void rotatePlace(Vec3 target) {
        performSilentAt(target);
    }

    private void performSilentAt(Vec3 target) {
        if (mc.player == null) return;
        Vec3 eye = mc.player.getEyePosition();
        float yaw = getYRotToVec(eye, target);
        float pitch = getXRotToVec(eye, target);
        RotationManager.get().requestSilentRotation(ROTATION_ID, 9, yaw, pitch);
        ncpRotatedThisTick = true;
    }

    /** Sends a raw UseItemOn packet with block state prediction sequence. */
    private void sendPlacePacket(BlockHitResult hit, InteractionHand hand) {
        var handler = mc.level.getBlockStatePredictionHandler();
        int seq = handler.startPredicting().currentSequence();
        handler.close();
        mc.getConnection().send(new ServerboundUseItemOnPacket(hand, hit, seq));
    }

    /**
     * Sends a {@link ServerboundSetCarriedItemPacket} and syncs
     * {@code MultiPlayerGameMode.carriedIndex} without changing the
     * actual client selected slot ΓÇö a true silent spoof.
     */
    private void sendCarriedItemPacket(int slot) {
        mc.getConnection().send(new ServerboundSetCarriedItemPacket(slot));
        if (mc.gameMode instanceof MultiPlayerGameModeAccessor accessor) {
            accessor.hackware$setCarriedIndex(slot);
        }
    }

    private boolean canSendOffhandSwapPair() {
        PacketLimits limits = PacketLimits.get();
        return limits == null || limits.offhandLimiter.getRemaining() >= 2;
    }

    private void sendOffhandSwapPacket() {
        mc.getConnection().send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN));
    }

    private boolean reserveInteractionBudget(int totalCost) {
        PacketLimits limits = PacketLimits.get();
        if (limits == null) return true;
        if (totalCost <= 0) return true;
        if (limits.interactionLimiter.getRemaining() < totalCost) return false;
        for (int i = 1; i < totalCost; i++) {
            if (!limits.interactionLimiter.tryConsume()) return false;
        }
        return true;
    }

    /**
     * Refills a hotbar slot with end crystals from the main inventory.
     * Picks a sticky target slot (last one we placed from), else first empty
     * hotbar slot, else displaces a non-crystal hotbar slot. Skips if any
     * hotbar slot already holds crystals ΓÇö vanilla doesn't shuffle stacks.
     */
    private void maybeRestockHotbar(AutoCrystal cfg) {
        if (mc.player == null || mc.gameMode == null) return;
        if (mc.player.containerMenu != mc.player.inventoryMenu) return;
        if (SwapManager.get().isSilentSwapActive()) return;

        // Already have crystals on hand? nothing to do.
        if (mc.player.getOffhandItem().is(Items.END_CRYSTAL)) return;
        InventoryUtil.FindItemResult hotbar = InventoryUtil.findInHotbar(Items.END_CRYSTAL);
        if (hotbar.found()) {
            // Cache the slot in case it's been moved by the user.
            lastCrystalHotbarSlot = hotbar.slot();
            return;
        }

        // Find a stash in the main inventory (slots 9..35).
        int sourceInvSlot = findCrystalInMainInventory();
        if (sourceInvSlot == -1) return;
        if (SwapManager.get().isSlotLocked(sourceInvSlot)) return;

        int targetHotbar = pickRestockHotbarSlot();
        if (targetHotbar == -1) return;
        if (SwapManager.get().isSlotLocked(targetHotbar)) return;

        // Don't restock into the currently held slot ΓÇö that would change what
        // the player is holding and interfere with mainhand-using modules.
        if (targetHotbar == mc.player.getInventory().getSelectedSlot()) {
            int alt = pickRestockHotbarSlotExcluding(targetHotbar);
            if (alt == -1) return;
            targetHotbar = alt;
        }

        // Debounce: one restock click per ~5 ticks max.
        int tick = mc.player.tickCount;
        if (tick - lastRestockTick < 5) return;

        // Respect global click-slot rate limit.
        PacketLimits limits = PacketLimits.get();
        if (limits != null && !limits.clickSlotLimiter.tryConsume()) return;

        InventoryUtil.moveToHotbar(sourceInvSlot, targetHotbar);
        mc.player.inventoryMenu.incrementStateId();
        lastRestockTick = tick;
        lastCrystalHotbarSlot = targetHotbar;
    }

    private int findCrystalInMainInventory() {
        if (mc.player == null) return -1;
        for (int i = 9; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.is(Items.END_CRYSTAL)) return i;
        }
        return -1;
    }

    private int pickRestockHotbarSlot() {
        if (mc.player == null) return -1;
        // Prefer sticky slot if it's empty.
        if (lastCrystalHotbarSlot >= 0 && lastCrystalHotbarSlot <= 8
                && mc.player.getInventory().getItem(lastCrystalHotbarSlot).isEmpty()) {
            return lastCrystalHotbarSlot;
        }
        // Else first empty hotbar slot (excluding selected).
        int selected = mc.player.getInventory().getSelectedSlot();
        for (int i = 0; i < 9; i++) {
            if (i == selected) continue;
            if (mc.player.getInventory().getItem(i).isEmpty()) return i;
        }
        // Else fall back to sticky slot (displaces what's there).
        if (lastCrystalHotbarSlot >= 0 && lastCrystalHotbarSlot <= 8
                && lastCrystalHotbarSlot != selected) {
            return lastCrystalHotbarSlot;
        }
        // Else any non-selected hotbar slot.
        for (int i = 0; i < 9; i++) {
            if (i == selected) continue;
            return i;
        }
        return -1;
    }

    private int pickRestockHotbarSlotExcluding(int exclude) {
        if (mc.player == null) return -1;
        int selected = mc.player.getInventory().getSelectedSlot();
        for (int i = 0; i < 9; i++) {
            if (i == exclude || i == selected) continue;
            if (mc.player.getInventory().getItem(i).isEmpty()) return i;
        }
        for (int i = 0; i < 9; i++) {
            if (i == exclude || i == selected) continue;
            return i;
        }
        return -1;
    }

    /**
     * Strict direction: raycast from eye toward the block to find the actually visible face.
     */
    private BlockHitResult getStrictPlaceHitResult(BlockPos base) {
        if (mc.player == null) return null;
        Vec3 eye = mc.player.getEyePosition();
        Vec3 center = Vec3.atCenterOf(base);
        Vec3 dir = center.subtract(eye).normalize();
        Vec3 end = eye.add(dir.scale(eye.distanceTo(center) + 1.0));

        AABB blockBox = new AABB(base);
        Optional<Vec3> clip = blockBox.clip(eye, end);
        if (clip.isEmpty()) return null;

        Vec3 hitPos = clip.get();
        Vec3 relative = hitPos.subtract(Vec3.atCenterOf(base));
        double ax = Math.abs(relative.x), ay = Math.abs(relative.y), az = Math.abs(relative.z);
        Direction face;
        if (ax >= ay && ax >= az) {
            face = relative.x > 0 ? Direction.EAST : Direction.WEST;
        } else if (ay >= ax && ay >= az) {
            face = relative.y > 0 ? Direction.UP : Direction.DOWN;
        } else {
            face = relative.z > 0 ? Direction.SOUTH : Direction.NORTH;
        }
        return new BlockHitResult(hitPos, face, base, true);
    }

    private Direction getPlaceDirection(BlockPos base) {
        if (mc.player == null) return null;

        Direction bestDirection = null;
        double bestDistance = Double.MAX_VALUE;
        Vec3 eye = mc.player.getEyePosition();

        for (Direction direction : Direction.values()) {
            Vec3 point = getPlaceVector(base, direction);
            double distance = eye.distanceToSqr(point);
            if (distance < bestDistance) {
                bestDistance = distance;
                bestDirection = direction;
            }
        }

        return bestDirection;
    }

    private Vec3 getPlaceVector(BlockPos base, Direction direction) {
        return Vec3.atCenterOf(base).add(
                direction.getStepX() * 0.5,
                direction.getStepY() * 0.5,
                direction.getStepZ() * 0.5
        );
    }

    private BlockState getBlockFast(Level level, BlockPos pos) {
        if (level.isOutsideBuildHeight(pos.getY()))
            return Blocks.VOID_AIR.defaultBlockState();

        int chunkX = pos.getX() >> 4;
        int chunkZ = pos.getZ() >> 4;

        if (cachedChunkX != chunkX || cachedChunkZ != chunkZ) {
            cachedChunk = level.getChunk(chunkX, chunkZ);
            cachedChunkX = chunkX;
            cachedChunkZ = chunkZ;
        }

        var chunk = cachedChunk;
        if (chunk != null) {
            var section = chunk.getSections()[level.getSectionIndex(pos.getY())];
            if (section != null && !section.hasOnlyAir()) {
                return section.getBlockState(
                        pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
            }
        }
        return Blocks.AIR.defaultBlockState();
    }

    // ΓöÇΓöÇΓöÇ Entity queries ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    private static List<Entity> getEndCrystals() {
        if (mc.level == null || mc.player == null) return List.of();
        return StreamSupport.stream(mc.level.entitiesForRendering().spliterator(), false)
                .filter(e -> e instanceof EndCrystal)
                .filter(e -> e.distanceToSqr(mc.player) <= 144)
                .toList();
    }

    // ΓöÇΓöÇΓöÇ Records ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    private enum RebreakPlaceThread { TICK, RENDER }

    record PlaceTarget(BlockPos pos, float totalDamage) {}
    record BreakTarget(EndCrystal crystal, float totalDamage) {}
}
