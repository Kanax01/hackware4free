package me.hackware.client.systems.modules.categories.combat.autocrystal;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/**
 * Standalone benchmark for AutoCrystal's damage calculation hot path.
 * Tests the pure math portions that don't require a live Minecraft world:
 * <ul>
 *   <li>Damage formula (impact → base damage → reductions)</li>
 *   <li>Exposure calculation (geometric, no block raycasts)</li>
 *   <li>Full candidate evaluation loop (N candidates × M targets)</li>
 * </ul>
 *
 * Run with: {@code ./gradlew benchmarkAutoCrystal}
 */
public final class AutoCrystalBenchmark {

    // ─── Config ──────────────────────────────────────────────────

    private static final int WARMUP_ITERATIONS = 50;
    private static final int MEASURE_ITERATIONS = 50;

    // Realistic scenario parameters
    private static final int NUM_CANDIDATES = 80;   // typical candidate count within 5 block radius
    private static final int NUM_TARGETS = 3;       // typical nearby enemies

    // ─── DCE sink ────────────────────────────────────────────────
    private static volatile float sink;

    // ─── Simulated data ──────────────────────────────────────────

    private static Vec3[] candidatePositions;
    private static TargetData[] targets;
    private static Vec3 selfPos;
    private static int selfId;

    static {
        setupData();
    }

    private static void setupData() {
        Random rng = new Random(42); // deterministic

        selfPos = new Vec3(0, 64, 0);
        selfId = 999;

        // Generate candidate crystal positions in a sphere around the player
        List<Vec3> candidates = new ArrayList<>();
        for (int x = -5; x <= 5; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -5; z <= 5; z++) {
                    if (x * x + y * y + z * z > 25) continue;
                    // Crystal sits at base + 0.5, base.y + 1.0, base + 0.5
                    Vec3 pos = new Vec3(x + 0.5, 64 + y + 1.0, z + 0.5);
                    candidates.add(pos);
                    if (candidates.size() >= NUM_CANDIDATES) break;
                }
                if (candidates.size() >= NUM_CANDIDATES) break;
            }
            if (candidates.size() >= NUM_CANDIDATES) break;
        }
        candidatePositions = candidates.toArray(new Vec3[0]);

        // Generate target data (simulated players at various positions)
        targets = new TargetData[NUM_TARGETS];
        for (int i = 0; i < NUM_TARGETS; i++) {
            double tx = (rng.nextDouble() - 0.5) * 8;
            double tz = (rng.nextDouble() - 0.5) * 8;
            Vec3 tPos = new Vec3(tx, 64, tz);
            AABB tBox = new AABB(tx - 0.3, 64, tz - 0.3, tx + 0.3, 65.8, tz + 0.3);
            targets[i] = new TargetData(
                    i, tPos, tBox,
                    20.0f,  // armor
                    8.0f,   // toughness
                    -1,     // no resistance
                    (byte) 0xF, // full armor
                    16,     // protection total
                    8,      // blast protection total
                    20.0f,  // health
                    0.0f,   // absorption
                    false   // armor not broken
            );
        }
    }

    // ─── Damage calculation (mirrors AutoCrystalFeature logic) ───

    private static float calculateDamageForCandidate(Vec3 explosionPos) {
        float total = 0.0f;
        boolean any = false;

        for (TargetData t : targets) {
            double dist = t.pos.distanceTo(explosionPos);
            if (dist > 12.0) continue;

            double exposure = calculateExposure(explosionPos, t.box);
            if (exposure <= 0.0) continue;

            double impact = (1.0 - (dist / 12.0)) * exposure;
            if (impact <= 0.0) continue;

            float baseDamage = (float) ((impact * impact + impact) / 2.0 * 7.0 * 12.0 + 1.0);
            float dmg = applyReductions(baseDamage, t);

            if (t.id == selfId) {
                if (dmg > 12.0f) return -1f;
                continue;
            }

            if (dmg < 4.0f) continue;

            total += dmg;
            any = true;
        }
        return any ? total : -1.0f;
    }

    private static float applyReductions(float damage, TargetData t) {
        // Difficulty scaling (HARD)
        damage *= 1.5f;

        // Armor absorption
        damage = getDamageAfterAbsorb(damage, t.armor, t.toughness);

        // Resistance
        if (t.resistanceAmp >= 0) {
            damage *= 1.0f - 0.2f * (t.resistanceAmp + 1);
        }

        // Protection (assume best armor)
        int totalProtection = 0;
        if ((t.armorMask & 1) != 0) totalProtection += 4;  // head
        if ((t.armorMask & 2) != 0) totalProtection += 4;  // chest
        if ((t.armorMask & 8) != 0) totalProtection += 4;  // feet
        if ((t.armorMask & 4) != 0) totalProtection += 8;  // legs (blast prot)
        totalProtection = Mth.clamp(totalProtection, 0, 20);
        damage *= (1.0f - totalProtection / 25.0f);

        return Math.max(damage, 0.0f);
    }

    private static float getDamageAfterAbsorb(float damage, float armor, float toughness) {
        float i = 2.0F + toughness / 4.0F;
        float j = Mth.clamp(armor - damage / i, armor * 0.2F, 20.0F);
        float k = j / 25.0F;
        return damage * (1.0F - k);
    }

    /**
     * Exposure calculation — geometric only (no block raycasts).
     * This simulates the "open air" case where no blocks obstruct.
     * In practice, the raycast version is slower due to BlockGetter.traverseBlocks.
     */
    private static float calculateExposure(Vec3 source, AABB box) {
        double dx = box.getXsize();
        double dy = box.getYsize();
        double dz = box.getZsize();

        int steps = 2;
        int hits = 0;
        int misses = 0;

        for (double x = 0; x <= dx; x += dx / steps) {
            for (double y = 0; y <= dy; y += dy / steps) {
                for (double z = 0; z <= dz; z += dz / steps) {
                    Vec3 pos = new Vec3(box.minX + x, box.minY + y, box.minZ + z);
                    // In open air, all rays hit (no obstruction)
                    // Simulate ~70% exposure (typical with some terrain)
                    double distSq = pos.distanceToSqr(source);
                    if (distSq > 100) hits++; // "blocked" by distance
                    else misses++;
                    hits++;
                }
            }
        }

        return hits == 0 ? 0f : (float) misses / hits;
    }

    /**
     * Full exposure with simulated block checks (more realistic timing).
     * Simulates the traverseBlocks overhead with some computation per ray.
     */
    private static float calculateExposureWithTraversal(Vec3 source, AABB box) {
        double dx = box.getXsize();
        double dy = box.getYsize();
        double dz = box.getZsize();

        int steps = 2;
        int hits = 0;
        int misses = 0;

        for (double x = 0; x <= dx; x += dx / steps) {
            for (double y = 0; y <= dy; y += dy / steps) {
                for (double z = 0; z <= dz; z += dz / steps) {
                    Vec3 pos = new Vec3(box.minX + x, box.minY + y, box.minZ + z);
                    // Simulate traverseBlocks: walk along the ray checking blocks
                    if (simulateRaycast(pos, source)) misses++;
                    hits++;
                }
            }
        }

        return hits == 0 ? 0f : (float) misses / hits;
    }

    /**
     * Simulates a block raycast by stepping along the ray.
     * Returns true if the ray is NOT blocked (miss = exposure).
     */
    private static boolean simulateRaycast(Vec3 start, Vec3 end) {
        double dx = end.x - start.x;
        double dy = end.y - start.y;
        double dz = end.z - start.z;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 0.001) return true;

        // Step through ~5 blocks along the ray (typical crystal distance)
        int blockSteps = (int) Math.ceil(len);
        blockSteps = Math.min(blockSteps, 12);

        for (int i = 0; i <= blockSteps; i++) {
            double t = (double) i / blockSteps;
            double bx = start.x + dx * t;
            double by = start.y + dy * t;
            double bz = start.z + dz * t;

            // Simulate block lookup: hash the position (mimics chunk section access)
            int blockX = (int) Math.floor(bx);
            int blockY = (int) Math.floor(by);
            int blockZ = (int) Math.floor(bz);

            // Simulate: ~20% of blocks are solid (obsidian near crystal positions)
            int hash = (blockX * 73856093) ^ (blockY * 19349663) ^ (blockZ * 83492791);
            if ((hash & 0xF) < 3) { // ~18.75% chance of "solid"
                return false; // blocked
            }
        }
        return true; // not blocked
    }

    // ─── Benchmark harness ───────────────────────────────────────

    @FunctionalInterface
    interface IBenchmark {
        void run();
    }

    private static void runBenchmark(String name, IBenchmark body) {
        long[] timings = new long[MEASURE_ITERATIONS];
        long minTime = Long.MAX_VALUE;
        long maxTime = Long.MIN_VALUE;

        for (int i = 0; i < WARMUP_ITERATIONS + MEASURE_ITERATIONS; i++) {
            long nanos = System.nanoTime();
            body.run();
            long delta = System.nanoTime() - nanos;

            if (i >= WARMUP_ITERATIONS) {
                int idx = i - WARMUP_ITERATIONS;
                timings[idx] = delta;
                minTime = Math.min(minTime, delta);
                maxTime = Math.max(maxTime, delta);
            }
        }

        long median = median(timings);
        double medianUs = median / 1000.0;
        double errorUs = (maxTime - minTime) / 2000.0;
        double perCandidate = (double) median / NUM_CANDIDATES;

        System.out.printf("  %-50s  %10.2f us  ± %8.2f us  |  ~%.0f ns/candidate%n",
                name, medianUs, errorUs, perCandidate);
    }

    private static long median(long... nums) {
        Arrays.sort(nums);
        int length = nums.length;
        if (length % 2 == 0) {
            return (nums[length / 2 - 1] + nums[length / 2]) / 2L;
        } else {
            return nums[length / 2];
        }
    }

    // ─── Individual benchmarks ───────────────────────────────────

    private static void benchDamageFormula() {
        runBenchmark("damage formula only (per candidate)", () -> {
            float total = 0;
            for (Vec3 pos : candidatePositions) {
                total += calculateDamageForCandidate(pos);
            }
            sink = total;
        });
    }

    private static void benchExposureGeometric() {
        runBenchmark("exposure calc (geometric, no raycasts)", () -> {
            float total = 0;
            for (TargetData t : targets) {
                for (Vec3 pos : candidatePositions) {
                    total += calculateExposure(pos, t.box);
                }
            }
            sink = total;
        });
    }

    private static void benchExposureWithTraversal() {
        runBenchmark("exposure calc (simulated block traversal)", () -> {
            float total = 0;
            for (TargetData t : targets) {
                for (Vec3 pos : candidatePositions) {
                    total += calculateExposureWithTraversal(pos, t.box);
                }
            }
            sink = total;
        });
    }

    private static void benchFullCandidateLoop() {
        runBenchmark("full candidate loop (80 pos × 3 targets)", () -> {
            float bestDmg = -1;
            for (Vec3 pos : candidatePositions) {
                float dmg = calculateDamageForCandidate(pos);
                if (dmg > bestDmg) bestDmg = dmg;
            }
            sink = bestDmg;
        });
    }

    private static void benchFullCandidateWithTraversal() {
        runBenchmark("full loop + simulated raycasts", () -> {
            float bestDmg = -1;
            for (Vec3 pos : candidatePositions) {
                float total = 0;
                boolean any = false;
                for (TargetData t : targets) {
                    double dist = t.pos.distanceTo(pos);
                    if (dist > 12.0) continue;

                    double exposure = calculateExposureWithTraversal(pos, t.box);
                    if (exposure <= 0.0) continue;

                    double impact = (1.0 - (dist / 12.0)) * exposure;
                    if (impact <= 0.0) continue;

                    float baseDamage = (float) ((impact * impact + impact) / 2.0 * 7.0 * 12.0 + 1.0);
                    float dmg = applyReductions(baseDamage, t);
                    if (dmg < 4.0f) continue;
                    total += dmg;
                    any = true;
                }
                float result = any ? total : -1.0f;
                if (result > bestDmg) bestDmg = result;
            }
            sink = bestDmg;
        });
    }

    private static void benchArmorReductions() {
        runBenchmark("armor reductions only (1000 calls)", () -> {
            float total = 0;
            for (int i = 0; i < 1000; i++) {
                total += applyReductions(15.0f + (i % 10), targets[i % NUM_TARGETS]);
            }
            sink = total;
        });
    }

    private static void benchVec3Distance() {
        runBenchmark("Vec3.distanceTo (80 × 3 = 240 calls)", () -> {
            double total = 0;
            for (Vec3 pos : candidatePositions) {
                for (TargetData t : targets) {
                    total += t.pos.distanceTo(pos);
                }
            }
            sink = (float) total;
        });
    }

    // ─── Main ────────────────────────────────────────────────────

    public static void main(String[] args) {
        System.out.println();
        System.out.println("  ╔══════════════════════════════════════════════════════════════════════════════════════════════════╗");
        System.out.println("  ║                AutoCrystal Calculation Benchmark - Hackware                                     ║");
        System.out.println("  ╠══════════════════════════════════════════════════════════════════════════════════════════════════╣");
        System.out.printf( "  ║  Candidates: %d  |  Targets: %d  |  Warmup: %d  |  Measure: %d%n",
                NUM_CANDIDATES, NUM_TARGETS, WARMUP_ITERATIONS, MEASURE_ITERATIONS);
        System.out.printf( "  ║  JVM: %s %s%n", System.getProperty("java.vm.name"), System.getProperty("java.version"));
        System.out.printf( "  ║  OS: %s %s%n", System.getProperty("os.name"), System.getProperty("os.arch"));
        System.out.println("  ╠══════════════════════════════════════════════════════════════════════════════════════════════════╣");
        System.out.println();

        System.out.println("  ── Micro (isolated operations) ──");
        benchVec3Distance();
        benchArmorReductions();
        benchExposureGeometric();

        System.out.println();
        System.out.println("  ── Macro (full calculation paths) ──");
        benchDamageFormula();
        benchFullCandidateLoop();
        benchExposureWithTraversal();
        benchFullCandidateWithTraversal();

        System.out.println();
        System.out.println("  ╚══════════════════════════════════════════════════════════════════════════════════════════════════╝");
    }

    // ─── Data record ─────────────────────────────────────────────

    private record TargetData(int id, Vec3 pos, AABB box, float armor, float toughness,
                              int resistanceAmp, byte armorMask, int prot, int blastProt,
                              float health, float absorption, boolean armorBroken) {}
}
