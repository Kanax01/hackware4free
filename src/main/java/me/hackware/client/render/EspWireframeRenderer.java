package me.hackware.client.render;

import org.joml.Vector3f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import me.hackware.api.util.RenderUtils;
import me.hackware.client.HackwareClient;
import me.hackware.client.mixin.EndCrystalRendererAccessor;
import me.hackware.client.mixin.PufferfishRendererAccessor;
import me.hackware.client.mixin.SalmonRendererAccessor;
import me.hackware.client.mixin.TropicalFishRendererAccessor;
import me.hackware.client.render.postprocess.BlockOutlineShader;
import me.hackware.client.systems.modules.categories.render.Chams;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.object.crystal.EndCrystalModel;
import net.minecraft.client.renderer.entity.EndCrystalRenderer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.PufferfishRenderer;
import net.minecraft.client.renderer.entity.SalmonRenderer;
import net.minecraft.client.renderer.entity.TropicalFishRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EndCrystalRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.entity.state.PufferfishRenderState;
import net.minecraft.client.renderer.entity.state.SalmonRenderState;
import net.minecraft.client.renderer.entity.state.SquidRenderState;
import net.minecraft.client.renderer.entity.state.TropicalFishRenderState;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.animal.fish.AbstractFish;
import net.minecraft.world.entity.animal.fish.Cod;
import net.minecraft.world.entity.animal.fish.Pufferfish;
import net.minecraft.world.entity.animal.fish.Salmon;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.entity.monster.zombie.Drowned;
import net.minecraft.world.phys.Vec3;

/**
 * High-performance wireframe ESP renderer that bypasses MC's entire
 * deferred rendering pipeline ({@code renderer.submit()},
 * {@code model.renderToBuffer()}, {@code VertexConsumer} chain).
 *
 * <p>Instead, reads model geometry directly via {@link ModelPart#visit}
 * and buffers ALL entities' quads into a single global buffer per frame.
 * Flush happens once at end-of-frame with exactly 2 RenderType switches
 * (fills, then lines).</p>
 *
 * <p>Only the base body model cubes are rendered — overlay skin layers
 * (hat, jacket, sleeves, pants) are filtered by name in the visitor.</p>
 *
 * <h3>Why this is fast</h3>
 * <ul>
 *   <li>No {@code renderer.submit()} — avoids the entire
 *       LivingEntityRenderer pose chain, RenderType creation,
 *       and eliminates JIT deoptimization from exception throwing</li>
 *   <li>No {@code model.renderToBuffer()} — skips MC's VertexConsumer
 *       chain and the UV/normal/overlay attribute computation in
 *       {@code Cube.compile()} that wireframe discards anyway</li>
 *   <li>Global per-frame buffer — all entities batch into 2 total
 *       GPU draw calls (fills + lines) instead of 2 per entity</li>
 *   <li>Direct cube geometry read via {@code visit()} — simple
 *       recursive tree walk with matrix transforms</li>
 * </ul>
 */
public final class EspWireframeRenderer {

    private static final Minecraft mc = Minecraft.getInstance();

    /* ═══ Global per-frame quad buffer ═══ */

    /** Max quads across ALL entities in one frame. */
    private static final int MAX_QUADS = 8192;

    /** Flat position buffer: 12 floats per quad (4 verts × 3 coords). */
    private static final float[] posBuf = new float[MAX_QUADS * 12];

    /** Per-quad ARGB colours. */
    private static final int[] lineColorBuf = new int[MAX_QUADS];
    private static final int[] fillColorBuf = new int[MAX_QUADS];

    /** Number of quads buffered so far this frame. */
    private static int quadCount;

    /** Line width for the current frame (same for all entities). */
    private static float frameLineWidth;

    /* ═══ Temp vector — reused to avoid allocation in hot loop ═══ */

    private static final Vector3f tmpVec = new Vector3f();

    /** Temp buffer for shader-mode quad submission (4 vertices × 3 coords). */
    private static final float[] tmpQuad = new float[12];

    /**
     * When non-null, entity quads are submitted to this shader's FBO
     * instead of the wireframe buffer. Set by ESP shader-mode before
     * the entity loop and cleared afterwards.
     */
    public static BlockOutlineShader shaderOutput;

    private EspWireframeRenderer() {}

    /* ─────────────────────────────────────────────────────────
     *  Overlay filter — skip second-layer skin parts by name.
     *  visit() provides path names like "head/hat", "body/jacket".
     * ───────────────────────────────────────────────────────── */

    private static boolean isOverlayPart(String name) {
        return name.endsWith("/hat") || name.endsWith("/jacket")
            || name.endsWith("/right_sleeve") || name.endsWith("/left_sleeve")
            || name.endsWith("/right_pants")  || name.endsWith("/left_pants");
    }

    /** Replicates LivingEntityRenderer.sleepDirectionToRotation(). */
    private static float sleepDirectionToRotation(Direction dir) {
        return switch (dir) {
            case SOUTH -> 90.0f;
            case WEST  -> 0.0f;
            case NORTH -> 270.0f;
            case EAST  -> 180.0f;
            default    -> 0.0f;
        };
    }

    /**
     * Select the correct model variant for renderers that swap models in submit().
     * Salmon, Pufferfish, and TropicalFish each have multiple model variants
     * selected by render state fields; since we bypass submit(), we replicate
     * the selection here.
     */
    @SuppressWarnings("rawtypes")
    private static Model resolveModel(LivingEntityRenderer livingRenderer,
                                       EntityRenderer renderer, EntityRenderState state) {
        if (renderer instanceof SalmonRenderer sr && state instanceof SalmonRenderState srs) {
            SalmonRendererAccessor acc = (SalmonRendererAccessor) sr;
            return switch (srs.variant) {
                case SMALL  -> acc.hackware$getSmallModel();
                case MEDIUM -> acc.hackware$getMediumModel();
                case LARGE  -> acc.hackware$getLargeModel();
            };
        }
        if (renderer instanceof PufferfishRenderer pr && state instanceof PufferfishRenderState prs) {
            PufferfishRendererAccessor acc = (PufferfishRendererAccessor) pr;
            return switch (prs.puffState) {
                case 0  -> acc.hackware$getSmallModel();
                case 1  -> acc.hackware$getMidModel();
                default -> acc.hackware$getBigModel();
            };
        }
        if (renderer instanceof TropicalFishRenderer tr && state instanceof TropicalFishRenderState trs) {
            TropicalFishRendererAccessor acc = (TropicalFishRendererAccessor) tr;
            return switch (trs.pattern.base()) {
                case SMALL -> acc.hackware$getSmallModel();
                case LARGE -> acc.hackware$getLargeModel();
            };
        }
        return livingRenderer.getModel();
    }

    /* ═══ Public API ═══ */

    /**
     * Reset the global quad buffer.  Call once before the entity loop.
     *
     * @param lineWidth line width in pixels (same for all entities)
     */
    public static void beginFrame(float lineWidth) {
        quadCount = 0;
        frameLineWidth = lineWidth;
    }

    /**
     * Buffer wireframe geometry for a single entity.
     * <p>Bypasses {@code renderer.submit()} entirely — creates a
     * render state for animation, sets up a minimal PoseStack, then
     * reads cube geometry via {@code model.root().visit()}.</p>
     *
     * @param entity    the entity to wireframe
     * @param tickDelta partial tick for interpolation
     * @param color     base RGB colour (alpha is ignored)
     * @param fillAlpha 0-255 fill opacity
     * @param lineAlpha 0-255 line opacity
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void render(Entity entity, float tickDelta,
                               int color, int fillAlpha, int lineAlpha) {
        render(entity, tickDelta, color, fillAlpha, lineAlpha, 1.0f);
    }

    /**
     * Buffer wireframe geometry for a single entity with an additional model scale.
     * Used by transient effects like PopChams without mutating the entity itself.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void render(Entity entity, float tickDelta,
                               int color, int fillAlpha, int lineAlpha,
                               float scaleMultiplier) {
        if (mc.level == null || RenderUtils.isGizmosSuppressed()) return;
        if (!(entity instanceof LivingEntity living)) return;

        EntityRenderer renderer = mc.getEntityRenderDispatcher().getRenderer(entity);
        if (!(renderer instanceof LivingEntityRenderer livingRenderer)) return;

        // ── Create render state first (needed to select correct model variant) ──
        EntityRenderState state;
        try {
            state = (EntityRenderState) renderer.createRenderState(entity, tickDelta);
        } catch (Exception e) { return; }

        // ── Get model and root ──
        // Fish renderers swap between differently-sized models in submit(),
        // which we bypass. Select the correct variant based on render state.
        Model model = resolveModel(livingRenderer, renderer, state);
        ModelPart root;
        try { root = model.root(); } catch (Exception e) { return; }

        // ── Apply animation ──
        try {
            model.setupAnim(state);
        } catch (Exception e) { return; }

        // ── Per-entity colours ──
        int lc = RenderUtils.withAlpha(color, lineAlpha);
        int fc = RenderUtils.withAlpha(color, fillAlpha);

        // ── Camera-relative entity position (computed in doubles for precision) ──
        double ox = Mth.lerp(tickDelta, entity.xOld, entity.getX()) - RenderUtils.getCamX();
        double oy = Mth.lerp(tickDelta, entity.yOld, entity.getY()) - RenderUtils.getCamY();
        double oz = Mth.lerp(tickDelta, entity.zOld, entity.getZ()) - RenderUtils.getCamZ();

        // Render offset (e.g. shulker peek) — uses the state we just created.
        try {
            Vec3 off = renderer.getRenderOffset(state);
            ox += off.x;
            oy += off.y;
            oz += off.z;
        } catch (Exception e) { HackwareClient.LOGGER.trace("Wireframe render offset failed", e); }

        // ── Build PoseStack (replicates LivingEntityRenderer.submit() + setupRotations()) ──
        PoseStack ps = new PoseStack();

        // Cast render state for pose-dependent transforms
        LivingEntityRenderState lrs = state instanceof LivingEntityRenderState s ? s : null;
        HumanoidRenderState hrs = state instanceof HumanoidRenderState s ? s : null;
        AvatarRenderState ars = state instanceof AvatarRenderState s ? s : null;

        float bodyRot = lrs != null ? lrs.bodyRot
                : Mth.rotLerp(tickDelta, living.yBodyRotO, living.yBodyRot);
        float xRot = lrs != null ? lrs.xRot
                : Mth.lerp(tickDelta, living.xRotO, living.getXRot());
        float entityScale = (lrs != null ? lrs.scale : living.getScale())
            * Math.max(0.05f, scaleMultiplier);

        // Entity scale
        ps.scale(entityScale, entityScale, entityScale);

        if (state instanceof SquidRenderState squidState) {
            // ── Squid: completely custom setupRotations (no super call) ──
            boolean isBaby = lrs != null && lrs.isBaby;
            ps.translate(0.0f, isBaby ? 0.25f : 0.5f, 0.0f);
            ps.mulPose(Axis.YP.rotationDegrees(180.0f - bodyRot));
            ps.mulPose(Axis.XP.rotationDegrees(squidState.xBodyRot));
            ps.mulPose(Axis.YP.rotationDegrees(squidState.zBodyRot));
            ps.translate(0.0f, isBaby ? -0.6f : -1.2f, 0.0f);

            // Y-axis flip + standard offset
            ps.scale(-1.0f, -1.0f, 1.0f);
            ps.translate(0.0f, -1.501f, 0.0f);
        } else {
            // Sleeping: translate toward bed
            if (lrs != null && lrs.hasPose(Pose.SLEEPING) && lrs.bedOrientation != null) {
                float f = lrs.eyeHeight - 0.1f;
                ps.translate(-lrs.bedOrientation.getStepX() * f, 0.0f, -lrs.bedOrientation.getStepZ() * f);
            }

            // Pufferfish bob (applied before base setupRotations)
            if (living instanceof Pufferfish && lrs != null) {
                ps.translate(0.0f, Mth.cos(lrs.ageInTicks * 0.05f) * 0.08f, 0.0f);
            }

            // ── setupRotations() logic ──
            boolean isSleeping = lrs != null && lrs.hasPose(Pose.SLEEPING);

            // Player elytra flying
            if (ars != null && hrs.isFallFlying) {
                // Base rotation (skip if sleeping — handled below)
                if (!isSleeping) ps.mulPose(Axis.YP.rotationDegrees(180.0f - bodyRot));
                // Elytra forward lean
                boolean isAutoSpinAttack = lrs.isAutoSpinAttack;
                if (!isAutoSpinAttack) {
                    float fallScale = ars.fallFlyingScale();
                    ps.mulPose(Axis.XP.rotationDegrees(fallScale * (-90.0f - xRot)));
                }
                // Banking yaw
                if (ars.shouldApplyFlyingYRot) {
                    ps.mulPose(Axis.YP.rotation(ars.flyingYRot));
                }
            }
            // Player swimming (AvatarRenderer only — -90° forward tilt)
            else if (ars != null && hrs != null && hrs.swimAmount > 0.0f) {
                if (!isSleeping) ps.mulPose(Axis.YP.rotationDegrees(180.0f - bodyRot));
                float swimAngle = lrs.isInWater ? -90.0f - xRot : -90.0f;
                float blended = Mth.lerp(hrs.swimAmount, 0.0f, swimAngle);
                ps.mulPose(Axis.XP.rotationDegrees(blended));
                if (hrs.isVisuallySwimming) {
                    ps.translate(0.0f, -1.0f, 0.3f);
                }
            } else {
                // Default base rotation (skip if sleeping)
                if (!isSleeping) ps.mulPose(Axis.YP.rotationDegrees(180.0f - bodyRot));

                // Phantom pitch tilt (PhantomRenderer.setupRotations override)
                if (living instanceof Phantom) {
                    ps.mulPose(Axis.XP.rotationDegrees(xRot));
                }

                // Drowned swim tilt (DrownedRenderer.setupRotations override)
                // Uses rotateAround at bounding box center — subtle -10° tilt,
                // unlike the player's -90° forward dive.
                if (living instanceof Drowned && hrs != null && hrs.swimAmount > 0.0f) {
                    float swimTilt = Mth.lerp(hrs.swimAmount, 0.0f, -10.0f - xRot);
                    float pivot = lrs.boundingBoxHeight / 2.0f / entityScale;
                    ps.translate(0.0f, pivot, 0.0f);
                    ps.mulPose(Axis.XP.rotationDegrees(swimTilt));
                    ps.translate(0.0f, -pivot, 0.0f);
                }
            }

            // Pose-specific overrides (applied after base rotation)
            if (lrs != null) {
                if (lrs.deathTime > 0.0f) {
                    // Death tilt
                    float h = (lrs.deathTime - 1.0f) / 20.0f * 1.6f;
                    h = Mth.sqrt(h);
                    if (h > 1.0f) h = 1.0f;
                    ps.mulPose(Axis.ZP.rotationDegrees(h * 90.0f));
                } else if (lrs.isAutoSpinAttack) {
                    // Riptide spin
                    ps.mulPose(Axis.XP.rotationDegrees(-90.0f - xRot));
                    ps.mulPose(Axis.YP.rotationDegrees(lrs.ageInTicks * -75.0f));
                } else if (isSleeping) {
                    // Sleeping
                    Direction dir = lrs.bedOrientation;
                    float bedRot = dir != null ? sleepDirectionToRotation(dir) : bodyRot;
                    ps.mulPose(Axis.YP.rotationDegrees(bedRot));
                    ps.mulPose(Axis.ZP.rotationDegrees(90.0f));
                    ps.mulPose(Axis.YP.rotationDegrees(270.0f));
                } else if (lrs.isUpsideDown) {
                    // Dinnerbone / Grumm
                    ps.translate(0.0f, (lrs.boundingBoxHeight + 0.1f) / entityScale, 0.0f);
                    ps.mulPose(Axis.ZP.rotationDegrees(180.0f));
                }
            }

            // Fish post-transforms (after base setupRotations, before Y-flip)
            if (living instanceof AbstractFish && lrs != null) {
                float ageInTicks = lrs.ageInTicks;
                if (living instanceof Salmon) {
                    // Salmon: amplitude & frequency scale up out of water
                    float h = lrs.isInWater ? 1.0f : 1.3f;
                    float i = lrs.isInWater ? 1.0f : 1.7f;
                    ps.mulPose(Axis.YP.rotationDegrees(h * 4.3f * Mth.sin(i * 0.6f * ageInTicks)));
                } else if (!(living instanceof Pufferfish)) {
                    // Cod, TropicalFish: standard wiggle
                    ps.mulPose(Axis.YP.rotationDegrees(4.3f * Mth.sin(0.6f * ageInTicks)));
                }
                // Out-of-water flop
                if (!lrs.isInWater) {
                    if (living instanceof Cod) {
                        ps.translate(0.1f, 0.1f, -0.1f);
                    } else if (living instanceof Salmon || living instanceof Pufferfish) {
                        ps.translate(0.2f, 0.1f, 0.0f);
                    } else {
                        // TropicalFish and others
                        ps.translate(0.2f, 0.1f, 0.0f);
                    }
                    ps.mulPose(Axis.ZP.rotationDegrees(90.0f));
                }
            }

            // Y-axis flip
            ps.scale(-1.0f, -1.0f, 1.0f);

            // Per-renderer scale() override — runs between Y-flip and -1.501 translate
            if (living instanceof Phantom phantom) {
                float f = 1.0f + 0.15f * phantom.getPhantomSize();
                ps.scale(f, f, f);
                ps.translate(0.0f, 1.3125f, 0.1875f);
            }

            // AvatarRenderer.scale() — player models are rendered at 15/16 size
            // so armour (inflated cubes) fits snugly over the skin layer.
            if (ars != null) {
                ps.scale(0.9375f, 0.9375f, 0.9375f);
            }

            // Standard MC offset from entity feet to model origin
            ps.translate(0.0f, -1.501f, 0.0f);
        }

        // ── Walk model tree and buffer quads ──
        final double wx = ox, wy = oy, wz = oz;
        final int lineCol = lc, fillCol = fc;

        root.visit(ps, (pose, name, cubeIndex, cube) -> {
            if (isOverlayPart(name)) return;

            BlockOutlineShader so = shaderOutput;
            for (ModelPart.Polygon polygon : cube.polygons) {
                ModelPart.Vertex[] verts = polygon.vertices();

                if (so != null) {
                    // Shader mode: submit quad as 2 triangles to StorageOutlineShader
                    if (verts.length < 4) continue;
                    for (int i = 0; i < 4; i++) {
                        pose.pose().transformPosition(
                            verts[i].worldX(), verts[i].worldY(), verts[i].worldZ(), tmpVec);
                        tmpQuad[i * 3]     = (float)(wx + tmpVec.x);
                        tmpQuad[i * 3 + 1] = (float)(wy + tmpVec.y);
                        tmpQuad[i * 3 + 2] = (float)(wz + tmpVec.z);
                    }
                    so.addQuad(tmpQuad[0], tmpQuad[1], tmpQuad[2],
                               tmpQuad[3], tmpQuad[4], tmpQuad[5],
                               tmpQuad[6], tmpQuad[7], tmpQuad[8],
                               tmpQuad[9], tmpQuad[10], tmpQuad[11], fillCol);
                } else {
                    // Wireframe mode: buffer for later batch flush
                    if (quadCount >= MAX_QUADS) return;
                    int off = quadCount * 12;
                    for (int i = 0; i < 4 && i < verts.length; i++) {
                        pose.pose().transformPosition(
                            verts[i].worldX(), verts[i].worldY(), verts[i].worldZ(),
                            tmpVec
                        );
                        posBuf[off + i * 3]     = (float)(wx + tmpVec.x);
                        posBuf[off + i * 3 + 1] = (float)(wy + tmpVec.y);
                        posBuf[off + i * 3 + 2] = (float)(wz + tmpVec.z);
                    }
                    lineColorBuf[quadCount] = lineCol;
                    fillColorBuf[quadCount] = fillCol;
                    quadCount++;
                }
            }
        });
    }

    /**
     * Buffer wireframe geometry for an end crystal.
     * <p>End crystals are not {@link LivingEntity}, so they need their own
     * transform setup (scale 2×, translate 0/−0.5/0, no body rotation or
     * Y-axis flip).</p>
     *
     * @param entity    the end crystal entity
     * @param tickDelta partial tick for interpolation
     * @param color     base RGB colour (alpha is ignored)
     * @param fillAlpha 0-255 fill opacity
     * @param lineAlpha 0-255 line opacity
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void renderCrystal(Entity entity, float tickDelta,
                                      int color, int fillAlpha, int lineAlpha) {
        if (mc.level == null || RenderUtils.isGizmosSuppressed()) return;
        if (!(entity instanceof EndCrystal crystal)) return;

        // When Chams selects a custom crystal shape, emit that shape instead of
        // walking the vanilla model. This runs inside ESP's wireframe pass so
        // it picks up the bloom wrap automatically.
        Chams chamsForModel = Chams.get();
        if (chamsForModel != null
                && chamsForModel.getActiveCrystalModel() != Chams.CrystalModel.Vanilla) {
            chamsForModel.emitCustomCrystal(crystal, tickDelta,
                    RenderUtils.withAlpha(color, lineAlpha));
            return;
        }

        EntityRenderer renderer = mc.getEntityRenderDispatcher().getRenderer(entity);
        if (!(renderer instanceof EndCrystalRenderer crystalRenderer)) return;

        // ── Get model and root via accessor ──
        EndCrystalModel model = ((EndCrystalRendererAccessor) crystalRenderer).hackware$getModel();
        ModelPart root;
        try { root = model.root(); } catch (Exception e) { return; }

        // ── Create render state & apply animation ──
        EndCrystalRenderState state;
        try {
            state = (EndCrystalRenderState) renderer.createRenderState(entity, tickDelta);
        } catch (Exception e) { return; }

        try {
            model.setupAnim(state);
        } catch (Exception e) { return; }

        // ── Per-entity colours ──
        int lc = RenderUtils.withAlpha(color, lineAlpha);
        int fc = RenderUtils.withAlpha(color, fillAlpha);

        // ── Camera-relative entity position (computed in doubles for precision) ──
        double ox = Mth.lerp(tickDelta, entity.xOld, entity.getX()) - RenderUtils.getCamX();
        double oy = Mth.lerp(tickDelta, entity.yOld, entity.getY()) - RenderUtils.getCamY();
        double oz = Mth.lerp(tickDelta, entity.zOld, entity.getZ()) - RenderUtils.getCamZ();

        // Render offset
        try {
            Vec3 off = renderer.getRenderOffset(state);
            ox += off.x;
            oy += off.y;
            oz += off.z;
        } catch (Exception e) { HackwareClient.LOGGER.trace("Wireframe render offset failed", e); }

        // ── Build PoseStack (replicates EndCrystalRenderer.submit() transforms) ──
        PoseStack ps = new PoseStack();

        // EndCrystalRenderer scales by 2.0; Chams may override
        Chams chams = Chams.get();
        float crystalScale = 2.0f;
        if (chams != null && chams.shouldModifyCrystal()) {
            crystalScale = 2.0f * chams.crystalScale.get();
        }
        ps.scale(crystalScale, crystalScale, crystalScale);

        // EndCrystalRenderer translates (0, -0.5, 0)
        ps.translate(0.0f, -0.5f, 0.0f);

        // ── Walk model tree and buffer quads ──
        final double wx = ox, wy = oy, wz = oz;
        final int lineCol = lc, fillCol = fc;

        root.visit(ps, (pose, name, cubeIndex, cube) -> {
            // Skip the bedrock base plate
            if (name.endsWith("/base") || name.equals("base")) return;

            BlockOutlineShader so = shaderOutput;
            for (ModelPart.Polygon polygon : cube.polygons) {
                ModelPart.Vertex[] verts = polygon.vertices();

                if (so != null) {
                    if (verts.length < 4) continue;
                    for (int i = 0; i < 4; i++) {
                        pose.pose().transformPosition(
                            verts[i].worldX(), verts[i].worldY(), verts[i].worldZ(), tmpVec);
                        tmpQuad[i * 3]     = (float)(wx + tmpVec.x);
                        tmpQuad[i * 3 + 1] = (float)(wy + tmpVec.y);
                        tmpQuad[i * 3 + 2] = (float)(wz + tmpVec.z);
                    }
                    so.addQuad(tmpQuad[0], tmpQuad[1], tmpQuad[2],
                               tmpQuad[3], tmpQuad[4], tmpQuad[5],
                               tmpQuad[6], tmpQuad[7], tmpQuad[8],
                               tmpQuad[9], tmpQuad[10], tmpQuad[11], fillCol);
                } else {
                    if (quadCount >= MAX_QUADS) return;
                    int off = quadCount * 12;
                    for (int i = 0; i < 4 && i < verts.length; i++) {
                        pose.pose().transformPosition(
                            verts[i].worldX(), verts[i].worldY(), verts[i].worldZ(),
                            tmpVec
                        );
                        posBuf[off + i * 3]     = (float)(wx + tmpVec.x);
                        posBuf[off + i * 3 + 1] = (float)(wy + tmpVec.y);
                        posBuf[off + i * 3 + 2] = (float)(wz + tmpVec.z);
                    }
                    lineColorBuf[quadCount] = lineCol;
                    fillColorBuf[quadCount] = fillCol;
                    quadCount++;
                }
            }
        });
    }

    /**
     * Flush all buffered quads to the GPU.  Call once after the entity loop.
     * <p>Emits all fills in one pass (single RenderType), then all lines
     * in a second pass — exactly 2 GPU batch flushes per frame total.</p>
     */
    public static void endFrame() {
        if (quadCount == 0) return;

        // ── Pass 1: all filled faces (camera-relative floats) ──
        for (int q = 0; q < quadCount; q++) {
            if (((fillColorBuf[q] >> 24) & 0xFF) == 0) continue;
            int off = q * 12;
            RenderUtils.emitFillQuadRelative(
                posBuf[off],      posBuf[off + 1],  posBuf[off + 2],
                posBuf[off + 3],  posBuf[off + 4],  posBuf[off + 5],
                posBuf[off + 6],  posBuf[off + 7],  posBuf[off + 8],
                posBuf[off + 9],  posBuf[off + 10], posBuf[off + 11],
                fillColorBuf[q]
            );
        }

        // ── Pass 2: all wireframe edges (camera-relative floats) ──
        for (int q = 0; q < quadCount; q++) {
            if (((lineColorBuf[q] >> 24) & 0xFF) == 0) continue;
            int off = q * 12;
            int col = lineColorBuf[q];
            float lw = frameLineWidth;

            for (int e = 0; e < 4; e++) {
                int i0 = off + e * 3;
                int i1 = off + ((e + 1) % 4) * 3;
                RenderUtils.emitLineRelative(
                    posBuf[i0], posBuf[i0 + 1], posBuf[i0 + 2],
                    posBuf[i1], posBuf[i1 + 1], posBuf[i1 + 2],
                    col, lw
                );
            }
        }
    }

}
