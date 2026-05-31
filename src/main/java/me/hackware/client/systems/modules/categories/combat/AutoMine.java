package me.hackware.client.systems.modules.categories.combat;

import me.hackware.api.event.EventPriority;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.DamageUtil;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.player.SilentMine;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Native Hackware port of the newer AutoMine logic.
 * <p>
 * The noisy donor-client options are intentionally collapsed into a small user-facing config while
 * the requested defaults remain hard-coded below:
 * ignore nakeds off, closest-target priority, mine-under off, anti-surround auto,
 * inner/outer snap on.
 */
public class AutoMine extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private static final double INVALID_SCORE = -1000.0;

    private static final boolean IGNORE_NAKEDS = false;
    private static final boolean MINE_UNDER = false;


    private static final long EXTEND_INNER_DELAY_MS = 0L;

    public enum TargetMode {
        Normal,
        Hitbox,
        DamageSync,
        Air
    }

    public enum ExtendBreakMode {
        None,
        Long,
        Corner,
        Vertical
    }

    private enum CandidateType {
        FEET,
        SURROUND,
        EXTEND,
        FACE_PLACE,
        HEAD,
        BELOW,
        BELOW_SURROUND,
        PHASE
    }

    // ─── Simple public config ───────────────────────────────────

    private final SettingGroup general = addSettings(new SettingGroup("General", "AutoMine targeting settings."));
    private final NumberSetting<Double> range = general.addSettings(
            new NumberSetting<Double>("Range", "Maximum enemy and block range.", 6.5)
                    .min(0.0).max(7.0).step(0.1));
    private final EnumSetting<TargetMode> targetMode = general.addSettings(
            new EnumSetting<>("TargetMode", "How AutoMine scores target blocks.", TargetMode.Normal));
    private final EnumSetting<ExtendBreakMode> extendBreakMode = general.addSettings(
            new EnumSetting<>("Extend Break Mode", "Which outside surround geometry to mine.", ExtendBreakMode.Long));
    private final BooleanSetting mineUnder = general.addSettings(
            new BooleanSetting("Mine Under", "Mine below projected surround positions when no high-priority target exists.", false));
    private final BooleanSetting place = general.addSettings(
            new BooleanSetting("Place", "sonnetica mode", false));



    // ─── State ──────────────────────────────────────────────────

    private Player targetPlayer;
    private CityBlock target1;
    private CityBlock target2;
    private BlockPos ignorePos;

    private final List<ScheduledBreak> scheduledBreaks = new ArrayList<>();

    public AutoMine() {
        super("AutoMine", "Manages which blocks SilentMine should mine.", Category.COMBAT);
    }

    public static AutoMine get() {
        return ModuleManager.get().getModule(AutoMine.class);
    }

    public Player getTargetPlayer() {
        return hasValidTarget() ? targetPlayer : null;
    }

    public boolean hasValidTarget() {
        return isEnabled() && isValidTarget(targetPlayer);
    }

    @Override
    protected void onEnable() {
        targetPlayer = null;
        target1 = null;
        target2 = null;
        ignorePos = null;
        scheduledBreaks.clear();
    }

    @Override
    protected void onDisable() {
        targetPlayer = null;
        target1 = null;
        target2 = null;
        ignorePos = null;
        scheduledBreaks.clear();
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    private void onTick(PreTickEvent event) {
        if (mc.level == null || mc.player == null) return;

        SilentMine silentMine = SilentMine.get();
        if (silentMine == null || !silentMine.isEnabled()) {
            targetPlayer = null;
            scheduledBreaks.clear();
            return;
        }

        targetPlayer = findTarget();
        if (targetPlayer == null) {
            target1 = null;
            target2 = null;
            ignorePos = null;
            scheduledBreaks.clear();
            return;
        }

        processScheduledBreaks(silentMine);
        updateMining(silentMine);
    }

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (!place.get()) return;
        if (mc.level == null || mc.player == null) return;
        if (!hasValidTarget()) return;

        SilentMine silentMine = SilentMine.get();
        if (silentMine == null || !silentMine.isEnabled()) return;

        BlockPos rebreakPos = silentMine.getRebreakPos();
        if (rebreakPos == null) return;

        AutoCrystal autoCrystal = AutoCrystal.get();
        if (autoCrystal == null || !autoCrystal.isEnabled()) return;

        autoCrystal.preplaceCrystal(rebreakPos, true);
    }



    // ─── Mining update ──────────────────────────────────────────

    private void updateMining(SilentMine silentMine) {
        if (targetPlayer == null) return;

        BlockState selfFeetBlock = mc.level.getBlockState(mc.player.blockPosition());
        BlockState selfHeadBlock = mc.level.getBlockState(mc.player.blockPosition().above());
        if (selfFeetBlock.isAir()
                && (selfHeadBlock.is(Blocks.OBSIDIAN) || selfHeadBlock.is(Blocks.CRYING_OBSIDIAN))
                && mc.player.blockPosition().above().equals(silentMine.getRebreakPos())) {
            return;
        }

        List<CityBlock> blocks = getScoreRankedBlocks(targetPlayer);
        target1 = blocks.size() > 0 ? blocks.get(0) : null;
        target2 = blocks.size() > 1 ? blocks.get(1) : null;
        if (blocks.isEmpty()) return;

        // Donor parity: if one of our top targets IS the existing rebreak block and we're not
        // targeting a feet block, leave SilentMine's slots alone. This preserves the invariant
        // that the rebreak stays as the "inner" rebreak (instant break on re-placement) instead
        // of being overwritten into the delayed-destroy slot as an outer.
        BlockPos rebreakPos = silentMine.getRebreakPos();
        boolean isTargetingFeetBlock = (target1 != null && target1.isFeetBlock)
                || (target2 != null && target2.isFeetBlock);
        if (!isTargetingFeetBlock && rebreakPos != null
                && ((target1 != null && target1.blockPos.equals(rebreakPos))
                || (target2 != null && target2.blockPos.equals(rebreakPos)))) {
            return;
        }

        // Donor parity: when delayed is filled AND the rebreak slot is occupied but NOT yet
        // "ready" (i.e. still double-mining the rebreak block), both slots are saturated and
        // nothing else can be queued. Rebreak-ready (getRebreakPos() != null) means the block
        // has already gone to air and is just waiting on a replace, so the slot can still be
        // overwritten by a new target.
        BlockPos delayedPos = silentMine.getDelayedDestroyPos();
        BlockPos doubleMinePos = silentMine.getDoubleMinePos();
        boolean rebreakReady = rebreakPos != null; // see SilentMine.getRebreakPos()
        if (delayedPos != null && doubleMinePos != null && !rebreakReady) {
            return;
        }

        List<BlockPos> queue = buildMiningQueue(blocks);
        if (queue.isEmpty()) return;

        // Donor parity (meteor AutoMine.update): try to push the first queue entry to the
        // primary slot, then the second queue entry to the rebreak slot. We don't return
        // after the first send — if delayed was empty we still want to fill the rebreak/
        // double-mine slot the same tick so both targets are progressing at once.
        if (!queue.isEmpty()) {
            BlockPos primary = queue.remove(0);
            if (!primary.equals(delayedPos) && !isRebreaking(silentMine, primary)) {
                sendToSilentMine(silentMine, primary, 200.0);
            }
        }

        if (!queue.isEmpty()) {
            BlockPos secondary = queue.remove(0);
            if (!secondary.equals(silentMine.getDelayedDestroyPos())
                    && !isRebreaking(silentMine, secondary)) {
                sendToSilentMine(silentMine, secondary, 190.0);
            }
        }
    }

    private List<BlockPos> buildMiningQueue(List<CityBlock> blocks) {
        List<BlockPos> queue = new ArrayList<>(3);
        Set<BlockPos> seen = new HashSet<>();

        CityBlock outerExtend = null;
        for (CityBlock block : blocks) {
            if (block != null && block.type == CandidateType.EXTEND) {
                outerExtend = block;
                break;
            }
        }

        if (outerExtend != null && targetPlayer != null) {
            BlockPos inner = getInnerBlockForExtend(outerExtend.blockPos, targetPlayer.blockPosition());
            if (isBreakCandidateValid(inner)) {
                // Old AutoMine routes inner into the rebreak slot (instant-break on re-place) and
                // outer into the delayed-destroy slot. updateMining dispatches the queue as
                // [primary→delayedDestroy, secondary→rebreak], so outer comes first and inner
                // second. Don't schedule outer separately — that races silentBreakBlock and
                // ends up with delayed=inner / rebreak=outer (the inverted behavior).
                if (seen.add(outerExtend.blockPos)) queue.add(outerExtend.blockPos);
                if (seen.add(inner)) queue.add(inner);
                queue.removeIf(pos -> !isBreakCandidateValid(pos));
                return queue;
            }

            if (seen.add(outerExtend.blockPos)) queue.add(outerExtend.blockPos);
            for (CityBlock block : blocks) {
                if (block == null || block.blockPos == null || block.blockPos.equals(outerExtend.blockPos)) continue;
                if (seen.add(block.blockPos)) queue.add(block.blockPos);
            }

            queue.removeIf(pos -> !isBreakCandidateValid(pos));
            return queue;
        }

        for (CityBlock block : blocks) {
            if (block == null || block.blockPos == null) continue;
            if (seen.add(block.blockPos)) queue.add(block.blockPos);
        }

        queue.removeIf(pos -> !isBreakCandidateValid(pos));
        return queue;
    }

    private void sendToSilentMine(SilentMine silentMine, BlockPos pos, double priority) {
        if (silentMine == null || pos == null) return;
        silentMine.silentBreakBlock(pos, Direction.UP, priority);
    }

    private boolean isRebreaking(SilentMine silentMine, BlockPos pos) {
        if (silentMine == null || pos == null) return false;
        // Donor parity: treat both "rebreak ready" (block broken, awaiting replace) and
        // "double-mining" (rebreak slot occupied, block not yet air) as the same slot. Hackware
        // splits them into two accessors but SilentMineTwo's hasRebreakBlock() / alreadyBreaking()
        // collapses both, which is what meteor's update() actually checks against.
        BlockPos rebreakPos = silentMine.getRebreakPos();
        if (rebreakPos != null && rebreakPos.equals(pos)) return true;
        BlockPos doubleMinePos = silentMine.getDoubleMinePos();
        return doubleMinePos != null && doubleMinePos.equals(pos);
    }

    private void scheduleBreak(BlockPos blockPos, long delayMs, double priority) {
        if (blockPos == null || isBreakScheduled(blockPos)) return;
        scheduledBreaks.add(new ScheduledBreak(blockPos.immutable(), System.currentTimeMillis() + Math.max(0L, delayMs), priority));
    }

    private boolean isBreakScheduled(BlockPos blockPos) {
        if (blockPos == null) return false;
        for (ScheduledBreak scheduled : scheduledBreaks) {
            if (scheduled.blockPos.equals(blockPos)) return true;
        }
        return false;
    }

    private void processScheduledBreaks(SilentMine silentMine) {
        if (scheduledBreaks.isEmpty()) return;
        long now = System.currentTimeMillis();
        Iterator<ScheduledBreak> it = scheduledBreaks.iterator();
        while (it.hasNext()) {
            ScheduledBreak scheduled = it.next();
            if (scheduled.atMs > now) continue;
            if (isBreakCandidateValid(scheduled.blockPos)) {
                sendToSilentMine(silentMine, scheduled.blockPos, scheduled.priority);
            }
            it.remove();
        }
    }

    private boolean isBreakCandidateValid(BlockPos pos) {
        if (pos == null || mc.level == null || mc.player == null) return false;
        if (!inBreakRange(pos)) return false;
        return canBreak(pos);
    }

    // ─── Target block scoring ───────────────────────────────────

    private record Candidate(BlockPos pos, CandidateType type) {}

    private List<CityBlock> getScoreRankedBlocks(Player target) {
        Set<Candidate> raw = new LinkedHashSet<>();

        int feetY = Mth.floor(target.getY());
        AABB feetBox = feetBox(target);
        List<BlockPos> feetBlocks = getInsideBlocks(feetBox, feetY);
        boolean inBedrock = feetBlocks.stream()
                .anyMatch(pos -> mc.level.getBlockState(pos).is(Blocks.BEDROCK));

        ignorePos = null;

        if (inBedrock) addBedrockCandidates(target, raw);
        else addNormalCandidates(target, raw);

        List<CityBlock> result = new ArrayList<>(2);
        CityBlock first = bestScoredCandidate(target, raw, inBedrock, null);
        if (first == null) return result;

        result.add(first);
        ignorePos = first.blockPos;

        CityBlock second = bestScoredCandidate(target, raw, inBedrock, first.blockPos);
        if (second != null) result.add(second);
        return result;
    }

    private CityBlock bestScoredCandidate(Player target, Set<Candidate> raw, boolean inBedrock, BlockPos exclude) {
        CityBlock best = null;
        for (Candidate candidate : raw) {
            if (candidate == null || candidate.pos == null) continue;
            if (exclude != null && exclude.equals(candidate.pos)) continue;

            CityBlock scored = scoreCandidate(target, candidate, inBedrock);
            if (scored == null || scored.score == INVALID_SCORE) continue;
            if (best == null || scored.score > best.score
                    || (scored.score == best.score
                    && mc.player.distanceToSqr(Vec3.atCenterOf(scored.blockPos)) < mc.player.distanceToSqr(Vec3.atCenterOf(best.blockPos)))) {
                best = scored;
            }
        }
        return best;
    }

    private void addNormalCandidates(Player target, Set<Candidate> candidates) {
        AABB feetBox = feetBox(target);
        int feetY = Mth.floor(target.getY());
        List<BlockPos> inside = getInsideBlocks(feetBox, feetY);

        if (targetMode.get() != TargetMode.Normal) {
            addPhaseCandidates(target, candidates);
        }

        for (BlockPos pos : inside) {
            candidates.add(new Candidate(pos, CandidateType.FEET));
        }

        for (BlockPos pos : inside) {
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                candidates.add(new Candidate(pos.relative(dir), CandidateType.SURROUND));
                if (mineUnder.get()) {
                    candidates.add(new Candidate(pos.relative(dir).below(), CandidateType.BELOW_SURROUND));
                }
            }
        }

        BlockPos feetPos = target.blockPosition();
        candidates.add(new Candidate(feetPos, CandidateType.FEET));

        boolean inMultipleBlocks = inside.size() > 1;
        if (inMultipleBlocks) return;

        ExtendBreakMode mode = extendBreakMode.get();
        boolean useLong = mode == ExtendBreakMode.Long;
        boolean useCorner = mode == ExtendBreakMode.Corner;
        boolean useVertical = mode == ExtendBreakMode.Vertical;
        if (!useLong && !useCorner && !useVertical) return;

        for (Direction dir : Direction.Plane.HORIZONTAL) {
            if (useLong) {
                candidates.add(new Candidate(feetPos.relative(dir, 2), CandidateType.EXTEND));
            }

            if (useCorner) {
                candidates.add(new Candidate(feetPos.relative(dir).relative(dir.getClockWise()), CandidateType.EXTEND));
                candidates.add(new Candidate(feetPos.relative(dir).relative(dir.getCounterClockWise()), CandidateType.EXTEND));
            }

            if (useVertical) {
                addVerticalExtendCandidates(candidates, feetPos, dir);
            }
        }
    }

    private void addVerticalExtendCandidates(Set<Candidate> candidates, BlockPos feetPos, Direction dir) {
        List<BlockPos> basePositions = new ArrayList<>();

        BlockState feetState = getBlockStateIgnore(feetPos);
        if (feetState != null && !feetState.isAir()) {
            basePositions.add(feetPos);
        } else {
            BlockPos surroundPos = feetPos.relative(dir);
            BlockState surroundState = getBlockStateIgnore(surroundPos);
            if (surroundState != null && !surroundState.isAir()) {
                basePositions.add(surroundPos);
            }

            BlockPos surroundBelow = surroundPos.below();
            BlockState surroundBelowState = getBlockStateIgnore(surroundBelow);
            if (surroundBelowState != null && !surroundBelowState.isAir()) {
                basePositions.add(surroundBelow);
            }
        }

        if (basePositions.isEmpty()) {
            candidates.add(new Candidate(feetPos.relative(dir, 2), CandidateType.EXTEND));
            return;
        }

        for (BlockPos base : basePositions) {
            candidates.add(new Candidate(base.above(), CandidateType.EXTEND));
            candidates.add(new Candidate(base, CandidateType.EXTEND));
            if (base.getY() >= feetPos.getY()) {
                candidates.add(new Candidate(base.below(), CandidateType.EXTEND));
            }
        }
    }

    private void addBedrockCandidates(Player target, Set<Candidate> candidates) {
        AABB feetBox = feetBox(target);
        int feetY = Mth.floor(target.getY());
        List<BlockPos> inside = getInsideBlocks(feetBox, feetY);

        if (targetMode.get() == TargetMode.Hitbox) {
            addPhaseCandidates(target, candidates);

            AABB bodyBox = new AABB(feetBox.minX, feetY + 1.0, feetBox.minZ,
                    feetBox.maxX, feetY + 1.1, feetBox.maxZ);
            for (BlockPos pos : iterateBox(bodyBox)) {
                BlockState bodyState = mc.level.getBlockState(pos);
                if (!bodyState.isAir() && canBreak(pos)) {
                    candidates.add(new Candidate(pos, CandidateType.PHASE));
                }
            }
        }

        boolean canFallDown = inside.stream().allMatch(pos -> !mc.level.getBlockState(pos.below()).is(Blocks.BEDROCK));
        boolean canBeHitUp = inside.stream().allMatch(pos -> !mc.level.getBlockState(pos.above(2)).is(Blocks.BEDROCK));

        for (BlockPos pos : inside) {
            if (canFallDown) candidates.add(new Candidate(pos.below(), CandidateType.BELOW));
            if (canBeHitUp) candidates.add(new Candidate(pos.above(2), CandidateType.HEAD));

            candidates.add(new Candidate(pos.above(), CandidateType.FACE_PLACE));
            candidates.add(new Candidate(pos, CandidateType.SURROUND));

            for (Direction dir : Direction.Plane.HORIZONTAL) {
                candidates.add(new Candidate(pos.above().relative(dir), CandidateType.FACE_PLACE));
                candidates.add(new Candidate(pos.relative(dir), CandidateType.SURROUND));
            }
        }
    }

    private void addPhaseCandidates(Player target, Set<Candidate> candidates) {
        AABB box = target.getBoundingBox().inflate(-0.01, -0.01, -0.01);
        for (BlockPos pos : iterateBox(box)) {
            candidates.add(new Candidate(pos, CandidateType.PHASE));
        }
    }

    private CityBlock scoreCandidate(Player target, Candidate candidate, boolean inBedrock) {
        if (candidate == null || candidate.pos == null) return null;
        BlockPos pos = candidate.pos;
        if (!inBreakRange(pos)) return null;

        BlockState state = mc.level.getBlockState(pos);
        boolean goodRebreak = isGoodRebreak(pos, target, inBedrock);
        if (state.isAir() && !goodRebreak) return null;
        if (!canBreak(pos) && !goodRebreak) return null;
        if (isSelfTrapRisk(pos)) return null;

        double score = inBedrock
                ? scoreBedrockCandidate(target, pos, candidate.type)
                : scoreNormalCandidate(target, pos, candidate.type, state);

        if (score == INVALID_SCORE) return null;

        if (goodRebreak) score += 40.0;

        double distance = Math.max(target.position().distanceTo(Vec3.atCenterOf(pos)), 0.1);
        score += 10.0 / distance;

        CityBlock block = new CityBlock();
        block.blockPos = pos.immutable();
        block.score = score;
        block.isFeetBlock = isBlockInFeet(pos, target);
        block.type = candidate.type;
        return block;
    }

    private double scoreNormalCandidate(Player target, BlockPos pos, CandidateType type, BlockState state) {
        double score = 0.0;

        if (targetMode.get() == TargetMode.Air) {
            int airCount = countAdjacentAir(pos);
            if (airCount <= 0) return INVALID_SCORE;
            score += 30.0 * airCount;
        }

        if (targetMode.get() == TargetMode.DamageSync) {
            score += 8.0 * simulateBestCrystalDamage(target, pos);
        }

        if (targetMode.get() != TargetMode.Normal && hasCrystalBaseBelow(pos)) score += 15.0;
        if (type == CandidateType.PHASE && targetMode.get() != TargetMode.Normal) score += 150.0;

        if (type == CandidateType.FEET && pos.equals(target.blockPosition())) {
            BlockState headBlock = mc.level.getBlockState(pos.above());
            if (headBlock.is(Blocks.OBSIDIAN)) {
                score += 100.0;
            } else {
                if (state.is(Blocks.COBWEB)) return INVALID_SCORE;
                score += 50.0;
            }

            if (MINE_UNDER && hasAirPocketBelow(pos, 2)) score += 120.0;
            return score;
        }

        if (type == CandidateType.SURROUND) {
            score += 3.0;
            if (isAntiSurroundMiningPos(pos, target)) score += 25.0;
        }

        if (type == CandidateType.BELOW_SURROUND) {
            score += 35.0;
            if (hasCrystalBaseBelow(pos)) score += 10.0;
        }

        if (type == CandidateType.EXTEND) {
            score += 20.0;
            if (extendBreakMode.get() == ExtendBreakMode.Long) score += 10.0;
        }

        return score;
    }

    private double scoreBedrockCandidate(Player target, BlockPos pos, CandidateType type) {
        double score = 0.0;

        if (targetMode.get() == TargetMode.Air) {
            int airCount = countAdjacentAir(pos);
            if (airCount <= 0) return INVALID_SCORE;
            score += 30.0 * airCount;
        }

        if (targetMode.get() == TargetMode.DamageSync) {
            score += 8.0 * simulateBestCrystalDamage(target, pos);
        }

        if (targetMode.get() != TargetMode.Normal && hasCrystalBaseBelow(pos)) score += 15.0;
        if (type == CandidateType.PHASE && targetMode.get() != TargetMode.Normal) score += 150.0;

        if (pos.getY() == target.getBlockY() + 2 || pos.getY() == target.getBlockY() - 1) {
            score += 10.0;
        }

        if (isSingleFeetBlock(target)) {
            boolean canMineFaceBlock = !mc.level.getBlockState(target.blockPosition().above()).is(Blocks.BEDROCK);
            if (canMineFaceBlock) {
                if (pos.equals(target.blockPosition().above())) {
                    score += 20.0;
                } else {
                    for (Direction dir : Direction.Plane.HORIZONTAL) {
                        if (target.blockPosition().above().relative(dir).equals(pos)) {
                            score += 7.5;
                            break;
                        }
                    }
                }
            }
        }
        if (hasCrystalBaseBelow(pos)) score += 15.0;

        return score;
    }

    private double simulateBestCrystalDamage(Player target, BlockPos mineBlock) {
        if (target == null || mineBlock == null || mc.player == null || mc.level == null) return 0.0;

        Set<BlockPos> ignored = new HashSet<>();
        ignored.add(mineBlock.immutable());

        SilentMine silentMine = SilentMine.get();
        if (silentMine != null && silentMine.isEnabled()) {
            BlockPos delayed = silentMine.getDelayedDestroyPos();
            if (delayed != null) ignored.add(delayed.immutable());
            BlockPos doubled = silentMine.getDoubleMinePos();
            if (doubled != null) ignored.add(doubled.immutable());
            BlockPos rebreak = silentMine.getRebreakPos();
            if (rebreak != null) ignored.add(rebreak.immutable());
        }

        AutoCrystal autoCrystal = AutoCrystal.get();
        double maxSelfDamage = autoCrystal != null ? autoCrystal.maxSelfDamage.get() : 12.0;
        double selfHealth = mc.player.getHealth() + mc.player.getAbsorptionAmount();
        double bestDamage = 0.0;
        BlockPos feet = target.blockPosition();

        for (int x = -5; x <= 5; x++) {
            for (int y = -1; y <= 2; y++) {
                for (int z = -5; z <= 5; z++) {
                    BlockPos placePos = feet.offset(x, y, z);
                    BlockPos base = placePos.below();
                    BlockState baseState = mc.level.getBlockState(base);
                    if (!baseState.is(Blocks.OBSIDIAN) && !baseState.is(Blocks.BEDROCK)) continue;

                    BlockState placeState = mc.level.getBlockState(placePos);
                    if (!placeState.isAir()
                            && !placeState.is(Blocks.FIRE)
                            && !placeState.is(Blocks.SOUL_FIRE)
                            && !placePos.equals(mineBlock)) continue;

                    Vec3 crystalPos = new Vec3(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 0.5);
                    float damage = DamageUtil.crystalDamage(
                            target,
                            target.position(),
                            target.getBoundingBox(),
                            crystalPos,
                            DamageUtil.BLOCK_CHECK,
                            false,
                            ignored);
                    if (damage <= 1.0f) continue;

                    float selfDamage = DamageUtil.crystalDamage(
                            mc.player,
                            mc.player.position(),
                            mc.player.getBoundingBox(),
                            crystalPos,
                            DamageUtil.BLOCK_CHECK,
                            false,
                            ignored);
                    if (selfDamage > maxSelfDamage) continue;
                    if (selfDamage + 4.0f >= selfHealth) continue;

                    if (damage > bestDamage) bestDamage = damage;
                }
            }
        }

        return bestDamage;
    }

    private boolean isGoodRebreak(BlockPos pos, Player target, boolean inBedrock) {
        SilentMine silentMine = SilentMine.get();
        if (silentMine == null || !silentMine.isEnabled()) return false;
        BlockPos rebreakPos = silentMine.getRebreakPos();
        if (rebreakPos == null || !rebreakPos.equals(pos)) return false;

        if (inBedrock) {
            if (!isSingleFeetBlock(target)) return false;
            if (pos.equals(target.blockPosition().above(2))) return true;
            if (!mc.level.getBlockState(target.blockPosition().above()).isAir()) return false;
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                if (target.blockPosition().above().relative(dir).equals(pos)) return true;
            }
            return false;
        }

        if (pos.equals(target.blockPosition()) || isBlockInFeet(pos, target)) return false;
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos surround = target.blockPosition().relative(dir);
            if (surround.equals(pos) && hasCrystalBaseBelow(surround)) return true;
        }
        return false;
    }



    private BlockPos getInnerBlockForExtend(BlockPos extendPos, BlockPos targetFeet) {
        if (extendPos == null || targetFeet == null || extendPos.getY() != targetFeet.getY()) return null;

        int dx = extendPos.getX() - targetFeet.getX();
        int dz = extendPos.getZ() - targetFeet.getZ();
        int adx = Math.abs(dx);
        int adz = Math.abs(dz);

        if (adx == 2 && adz == 0) return targetFeet.offset(Integer.signum(dx), 0, 0);
        if (adz == 2 && adx == 0) return targetFeet.offset(0, 0, Integer.signum(dz));
        if (adx == 1 && adz == 1) {
            BlockPos a = targetFeet.offset(Integer.signum(dx), 0, 0);
            BlockPos b = targetFeet.offset(0, 0, Integer.signum(dz));
            boolean aValid = isBreakCandidateValid(a);
            boolean bValid = isBreakCandidateValid(b);
            if (aValid && bValid) {
                return mc.player.distanceToSqr(Vec3.atCenterOf(a)) <= mc.player.distanceToSqr(Vec3.atCenterOf(b)) ? a : b;
            }
            if (aValid) return a;
            if (bValid) return b;
        }
        return null;
    }

    // ─── Target finding ─────────────────────────────────────────

    private Player findTarget() {
        if (mc.player == null || mc.level == null) return null;

        Player closest = null;
        double closestDistSq = Double.MAX_VALUE;

        for (Player player : mc.level.players()) {
            if (!isValidTarget(player)) continue;
            double distSq = mc.player.distanceToSqr(player);
            if (distSq < closestDistSq) {
                closestDistSq = distSq;
                closest = player;
            }
        }
        return closest;
    }

    private boolean isValidTarget(Player player) {
        if (mc.player == null || mc.level == null || player == null) return false;
        if (player == mc.player) return false;
        if (player.isDeadOrDying() || player.getHealth() <= 0.0f) return false;
        if (!RelationsConfig.get().shouldAttack(player)) return false;

        GameType gameMode = getPlayerGameMode(player);
        if (gameMode != null && gameMode != GameType.SURVIVAL) return false;

        if (IGNORE_NAKEDS && isNaked(player)) return false;

        double maxRange = range.get();
        return mc.player.distanceToSqr(player) <= maxRange * maxRange;
    }

    private boolean isNaked(Player player) {
        return player.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
                && player.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
                && player.getItemBySlot(EquipmentSlot.LEGS).isEmpty()
                && player.getItemBySlot(EquipmentSlot.FEET).isEmpty();
    }

    private GameType getPlayerGameMode(Player player) {
        if (mc.getConnection() == null) return null;
        PlayerInfo info = mc.getConnection().getPlayerInfo(player.getUUID());
        return info != null ? info.getGameMode() : null;
    }

    // ─── Geometry helpers ───────────────────────────────────────

    private AABB feetBox(Player player) {
        AABB box = player.getBoundingBox().inflate(-0.01, -0.1, -0.01);
        double feetY = player.getY();
        return new AABB(box.minX, feetY, box.minZ, box.maxX, feetY + 0.1, box.maxZ);
    }

    private List<BlockPos> getInsideBlocks(AABB box, int y) {
        List<BlockPos> inside = new ArrayList<>();
        for (int x = Mth.floor(box.minX); x < Mth.ceil(box.maxX); x++) {
            for (int z = Mth.floor(box.minZ); z < Mth.ceil(box.maxZ); z++) {
                inside.add(new BlockPos(x, y, z));
            }
        }
        return inside;
    }

    private Iterable<BlockPos> iterateBox(AABB box) {
        List<BlockPos> positions = new ArrayList<>();
        int minX = Mth.floor(box.minX);
        int minY = Mth.floor(box.minY);
        int minZ = Mth.floor(box.minZ);
        int maxX = Mth.floor(box.maxX);
        int maxY = Mth.floor(box.maxY);
        int maxZ = Mth.floor(box.maxZ);

        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    positions.add(new BlockPos(x, y, z));
                }
            }
        }
        return positions;
    }

    private boolean isSingleFeetBlock(Player target) {
        return getInsideBlocks(feetBox(target), Mth.floor(target.getY())).size() == 1;
    }

    private boolean isBlockInFeet(BlockPos pos, Player target) {
        if (pos == null || target == null) return false;
        return getInsideBlocks(feetBox(target), Mth.floor(target.getY())).contains(pos);
    }

    private boolean isSurroundBlock(BlockPos pos, Entity target) {
        if (pos == null || target == null || mc.level == null) return false;

        BlockState state = mc.level.getBlockState(pos);
        if (!isEntityPhased(target) && state.canBeReplaced()) return false;

        if (state.getBlock().getExplosionResistance() >= 600.0f && !state.is(Blocks.BEDROCK)) return true;

        if (state.isAir()) {
            return getPossibleSurround(target, 0).contains(pos);
        }

        return false;
    }

    private List<BlockPos> getPossibleSurround(Entity player, int yOffset) {
        Set<BlockPos> positions = new LinkedHashSet<>();
        AABB box = player.getBoundingBox();
        int y = Mth.floor(player.getY()) + yOffset;

        for (BlockPos base : getInsideBlocks(box, y)) {
            if (mc.level.getBlockState(base).canBeReplaced()) continue;
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                positions.add(base.relative(dir));
            }
        }
        return new ArrayList<>(positions);
    }

    private boolean isEntityPhased(Entity entity) {
        return entity != null && mc.level != null && !mc.level.getBlockState(entity.blockPosition()).canBeReplaced();
    }

    private boolean isAntiSurroundMiningPos(BlockPos pos, Player target) {
        if (target == null || pos == null) return false;

        BlockPos feetPos = target.blockPosition();
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            if (!feetPos.relative(dir).equals(pos)) continue;

            BlockPos longPos = feetPos.relative(dir, 2);
            BlockState longState = getBlockStateIgnore(longPos);
            if (longState != null && longState.isAir() && hasCrystalBaseBelow(longPos)) return true;

            BlockPos cornerA = feetPos.relative(dir).relative(dir.getClockWise());
            BlockState cornerAState = getBlockStateIgnore(cornerA);
            if (cornerAState != null && cornerAState.isAir() && hasCrystalBaseBelow(cornerA)) return true;

            BlockPos cornerB = feetPos.relative(dir).relative(dir.getCounterClockWise());
            BlockState cornerBState = getBlockStateIgnore(cornerB);
            if (cornerBState != null && cornerBState.isAir() && hasCrystalBaseBelow(cornerB)) return true;
        }
        return false;
    }

    private BlockState getBlockStateIgnore(BlockPos pos) {
        if (pos == null || mc.level == null) return null;
        if (ignorePos != null && ignorePos.equals(pos)) return Blocks.AIR.defaultBlockState();
        return mc.level.getBlockState(pos);
    }

    private boolean hasCrystalBaseBelow(BlockPos pos) {
        if (pos == null || mc.level == null) return false;
        BlockState below = mc.level.getBlockState(pos.below());
        return below.is(Blocks.OBSIDIAN) || below.is(Blocks.BEDROCK);
    }

    private int countAdjacentAir(BlockPos pos) {
        int count = 0;
        for (Direction dir : Direction.values()) {
            if (mc.level.getBlockState(pos.relative(dir)).isAir()) count++;
        }
        return count;
    }

    private boolean hasAirPocketBelow(BlockPos pos, int depth) {
        if (pos == null || mc.level == null) return false;
        for (int i = 1; i <= depth; i++) {
            if (!mc.level.getBlockState(pos.below(i)).isAir()) return false;
        }
        return true;
    }

    private boolean isSelfTrapRisk(BlockPos pos) {
        if (pos == null || mc.player == null || mc.level == null) return false;
        if (!pos.equals(mc.player.blockPosition())) return false;
        BlockState selfHead = mc.level.getBlockState(mc.player.blockPosition().above());
        return selfHead.is(Blocks.OBSIDIAN) || selfHead.is(Blocks.BEDROCK);
    }

    private boolean inBreakRange(BlockPos pos) {
        if (pos == null || mc.player == null) return false;
        double maxRange = range.get();
        return new AABB(pos).distanceToSqr(mc.player.getEyePosition()) <= maxRange * maxRange;
    }

    private boolean canBreak(BlockPos pos) {
        if (pos == null || mc.level == null) return false;
        BlockState state = mc.level.getBlockState(pos);
        if (state.isAir()) return false;
        return state.getDestroySpeed(mc.level, pos) >= 0.0f;
    }

    public boolean isTargetedPos(BlockPos pos) {
        return pos != null
                && ((target1 != null && pos.equals(target1.blockPos))
                || (target2 != null && pos.equals(target2.blockPos)));
    }

    /** Current AutoMine target blocks. AutoCrystal treats these as damage-only passthrough, not placement air. */
    public Set<BlockPos> getTargetedPositions() {
        Set<BlockPos> positions = new LinkedHashSet<>();
        if (target1 != null && target1.blockPos != null) positions.add(target1.blockPos.immutable());
        if (target2 != null && target2.blockPos != null) positions.add(target2.blockPos.immutable());
        return positions;
    }

    @Override
    public String getInfoString() {
        return targetPlayer != null ? targetPlayer.getName().getString() : null;
    }

    private static class CityBlock {
        private BlockPos blockPos;
        private double score;
        private boolean isFeetBlock;
        private CandidateType type;
    }


    private record ScheduledBreak(BlockPos blockPos, long atMs, double priority) {}
}