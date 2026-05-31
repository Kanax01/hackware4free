package me.hackware.api.util;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Utility methods for drawing 3D primitives and managing custom
 * {@link RenderType} instances for chams rendering.
 */
public final class RenderUtils {

    private RenderUtils() {}

    /* ═══════════════════════════════════════════════════════════
     *  Direct-draw render context
     *
     *  Replaces the old Gizmo-API approach that suffered from a
     *  progressive FPS drop.  Every setAlwaysOnTop() gizmo caused a
     *  full depth-buffer clear via GpuDevice.createCommandEncoder(),
     *  and those GPU command buffers accumulated driver-side state
     *  over the session, leading to steadily worsening frame times.
     *
     *  The new path draws lines / filled quads through the normal
     *  BufferSource batch system with custom NO_DEPTH_TEST pipelines,
     *  achieving the same through-walls visual without depth clears.
     * ═══════════════════════════════════════════════════════════ */

    /** Draw calls issued so far in the current frame. */
    private static int frameDrawCount;

    /** Soft cap – no more draws once reached. */
    private static final int MAX_DRAWS_PER_FRAME = 2048;

    // ── Per-frame render context (set by GameRendererMixin) ──

    private static MultiBufferSource.BufferSource activeBufferSource;
    private static PoseStack.Pose activePose;
    private static double camX, camY, camZ;

    /** Frustum for the current frame – set by {@link #beginRender}. */
    private static Frustum frustum;

    // ── No-depth-test pipelines & render types ──

    private static RenderPipeline noDepthLinesPipeline;
    private static RenderPipeline noDepthFilledPipeline;
    private static RenderType noDepthLinesType;
    private static RenderType noDepthFilledType;

    private static RenderPipeline getOrCreateNoDepthLinesPipeline() {
        if (noDepthLinesPipeline != null) return noDepthLinesPipeline;
        RenderPipeline base = RenderPipelines.LINES;
        RenderPipeline.Builder b = RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("hackware", "no_depth_lines"))
                .withVertexShader(base.getVertexShader())
                .withFragmentShader(base.getFragmentShader())
                .withVertexFormat(base.getVertexFormat(), base.getVertexFormatMode())
                .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(false)
                .withCull(false)
                .withBlend(BlendFunction.TRANSLUCENT);
        for (String s : base.getSamplers()) b.withSampler(s);
        for (RenderPipeline.UniformDescription u : base.getUniforms()) b.withUniform(u.name(), u.type());
        noDepthLinesPipeline = b.build();
        registerIrisPipeline(noDepthLinesPipeline, IrisCompat.programLines());
        return noDepthLinesPipeline;
    }

    private static RenderPipeline getOrCreateNoDepthFilledPipeline() {
        if (noDepthFilledPipeline != null) return noDepthFilledPipeline;
        RenderPipeline base = RenderPipelines.DEBUG_FILLED_BOX;
        RenderPipeline.Builder b = RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("hackware", "no_depth_filled"))
                .withVertexShader(base.getVertexShader())
                .withFragmentShader(base.getFragmentShader())
                .withVertexFormat(base.getVertexFormat(), base.getVertexFormatMode())
                .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(false)
                .withCull(false)
                .withBlend(BlendFunction.TRANSLUCENT);
        for (String s : base.getSamplers()) b.withSampler(s);
        for (RenderPipeline.UniformDescription u : base.getUniforms()) b.withUniform(u.name(), u.type());
        noDepthFilledPipeline = b.build();
        registerIrisPipeline(noDepthFilledPipeline, IrisCompat.programBasic());
        return noDepthFilledPipeline;
    }

    private static RenderType getNoDepthLinesType() {
        if (noDepthLinesType != null) return noDepthLinesType;
        noDepthLinesType = RenderType.create("hackware_no_depth_lines",
                RenderSetup.builder(getOrCreateNoDepthLinesPipeline()).createRenderSetup());
        return noDepthLinesType;
    }

    private static RenderType getNoDepthFilledType() {
        if (noDepthFilledType != null) return noDepthFilledType;
        noDepthFilledType = RenderType.create("hackware_no_depth_filled",
                RenderSetup.builder(getOrCreateNoDepthFilledPipeline())
                        .sortOnUpload()
                        .createRenderSetup());
        return noDepthFilledType;
    }

    /**
     * Called once per frame from {@code GameRendererMixin} <b>before</b>
     * {@link me.hackware.api.event.impl.render.Render3DEvent} is posted.
     * Resets the draw budget and detects post-loading conditions,
     * and registers Iris pipelines on first use.
     */
    public static void beginFrame() {
        frameDrawCount = 0;

        // Lazily register vanilla gizmo pipelines with Iris on first frame.
        registerVanillaGizmoPipelines();
    }

    /**
     * Returns {@code true} when draw calls should be skipped this frame.
     */
    public static boolean isGizmosSuppressed() {
        if (Minecraft.getInstance().screen instanceof LevelLoadingScreen) return true;
        if (frameDrawCount >= MAX_DRAWS_PER_FRAME) return true;
        return false;
    }

    /**
     * Begins the per-frame direct-draw context.  Must be called before
     * posting {@code Render3DEvent} and paired with {@link #endRender()}.
     */
    public static void beginRender(MultiBufferSource.BufferSource bufferSource,
                                    PoseStack poseStack, Camera camera,
                                    Frustum frameFrustum) {
        activeBufferSource = bufferSource;
        activePose = poseStack.last();
        Vec3 pos = camera.position();
        camX = pos.x;
        camY = pos.y;
        camZ = pos.z;
        frustum = frameFrustum;
    }

    /**
     * Returns {@code true} if the given world-space AABB is inside (or intersects)
     * the current view frustum.  Always returns {@code true} when no frustum is set.
     */
    public static boolean isInFrustum(AABB box) {
        return frustum == null || frustum.isVisible(box);
    }

    /**
     * Flushes any pending draw batches and clears the render context.
     */
    public static void endRender() {
        if (activeBufferSource != null) {
            if (noDepthLinesType != null) {
                GL11.glEnable(GL11.GL_LINE_SMOOTH);
                GL11.glHint(GL11.GL_LINE_SMOOTH_HINT, GL11.GL_NICEST);
                activeBufferSource.endBatch(noDepthLinesType);
                GL11.glDisable(GL11.GL_LINE_SMOOTH);
            }
            if (noDepthFilledType != null) activeBufferSource.endBatch(noDepthFilledType);
            activeBufferSource = null;
        }
        activePose = null;
    }

    /**
     * Immediately flushes the pending no-depth lines + filled batches without
     * tearing down the render context. Used by post-process pipelines that
     * need draws to materialise against a specific FBO that's only bound for
     * a short window.
     */
    public static void flushPendingBatches() {
        if (activeBufferSource == null) return;
        if (noDepthLinesType != null) {
            GL11.glEnable(GL11.GL_LINE_SMOOTH);
            GL11.glHint(GL11.GL_LINE_SMOOTH_HINT, GL11.GL_NICEST);
            activeBufferSource.endBatch(noDepthLinesType);
            GL11.glDisable(GL11.GL_LINE_SMOOTH);
        }
        if (noDepthFilledType != null) activeBufferSource.endBatch(noDepthFilledType);
    }

    /* ═══════════════════════════════════════════════════════════
     *  Direct-draw helpers (no Gizmo API, no depth-buffer clear)
     * ═══════════════════════════════════════════════════════════ */

    public static void drawBoxOutline(AABB box, int color, float lineWidth) {
        if (isGizmosSuppressed() || activeBufferSource == null) return;
        frameDrawCount++;

        double x1 = box.minX, y1 = box.minY, z1 = box.minZ;
        double x2 = box.maxX, y2 = box.maxY, z2 = box.maxZ;

        // 12 edges of a cuboid (same order as vanilla CuboidGizmo)
        emitLine(x1, y1, z1, x2, y1, z1, color, lineWidth);
        emitLine(x1, y1, z1, x1, y2, z1, color, lineWidth);
        emitLine(x1, y1, z1, x1, y1, z2, color, lineWidth);
        emitLine(x2, y1, z1, x2, y2, z1, color, lineWidth);
        emitLine(x2, y2, z1, x1, y2, z1, color, lineWidth);
        emitLine(x1, y2, z1, x1, y2, z2, color, lineWidth);
        emitLine(x1, y2, z2, x1, y1, z2, color, lineWidth);
        emitLine(x1, y1, z2, x2, y1, z2, color, lineWidth);
        emitLine(x2, y1, z2, x2, y1, z1, color, lineWidth);
        emitLine(x1, y2, z2, x2, y2, z2, color, lineWidth);
        emitLine(x2, y1, z2, x2, y2, z2, color, lineWidth);
        emitLine(x2, y2, z1, x2, y2, z2, color, lineWidth);
    }

    public static void drawBoxFill(AABB box, int color) {
        if (isGizmosSuppressed() || activeBufferSource == null) return;
        frameDrawCount++;

        VertexConsumer vc = activeBufferSource.getBuffer(getNoDepthFilledType());
        float x1 = (float)(box.minX - camX), y1 = (float)(box.minY - camY), z1 = (float)(box.minZ - camZ);
        float x2 = (float)(box.maxX - camX), y2 = (float)(box.maxY - camY), z2 = (float)(box.maxZ - camZ);

        // 6 faces (same winding as vanilla CuboidGizmo)
        vc.addVertex(activePose, x2, y1, z1).setColor(color);
        vc.addVertex(activePose, x2, y2, z1).setColor(color);
        vc.addVertex(activePose, x2, y2, z2).setColor(color);
        vc.addVertex(activePose, x2, y1, z2).setColor(color);

        vc.addVertex(activePose, x1, y1, z1).setColor(color);
        vc.addVertex(activePose, x1, y1, z2).setColor(color);
        vc.addVertex(activePose, x1, y2, z2).setColor(color);
        vc.addVertex(activePose, x1, y2, z1).setColor(color);

        vc.addVertex(activePose, x1, y1, z1).setColor(color);
        vc.addVertex(activePose, x1, y2, z1).setColor(color);
        vc.addVertex(activePose, x2, y2, z1).setColor(color);
        vc.addVertex(activePose, x2, y1, z1).setColor(color);

        vc.addVertex(activePose, x1, y1, z2).setColor(color);
        vc.addVertex(activePose, x2, y1, z2).setColor(color);
        vc.addVertex(activePose, x2, y2, z2).setColor(color);
        vc.addVertex(activePose, x1, y2, z2).setColor(color);

        vc.addVertex(activePose, x1, y2, z1).setColor(color);
        vc.addVertex(activePose, x1, y2, z2).setColor(color);
        vc.addVertex(activePose, x2, y2, z2).setColor(color);
        vc.addVertex(activePose, x2, y2, z1).setColor(color);

        vc.addVertex(activePose, x1, y1, z1).setColor(color);
        vc.addVertex(activePose, x2, y1, z1).setColor(color);
        vc.addVertex(activePose, x2, y1, z2).setColor(color);
        vc.addVertex(activePose, x1, y1, z2).setColor(color);
    }

    public static void drawLine(Vec3 from, Vec3 to, int color, float lineWidth) {
        if (isGizmosSuppressed() || activeBufferSource == null) return;
        frameDrawCount++;
        emitLine(from.x, from.y, from.z, to.x, to.y, to.z, color, lineWidth);
    }

    /** Returns the camera X position set by {@link #beginRender}. */
    public static double getCamX() { return camX; }
    /** Returns the camera Y position set by {@link #beginRender}. */
    public static double getCamY() { return camY; }
    /** Returns the camera Z position set by {@link #beginRender}. */
    public static double getCamZ() { return camZ; }

    /** Emits a single filled quad into the no-depth-test filled batch. */
    public static void emitFillQuad(double x0, double y0, double z0,
                                     double x1, double y1, double z1,
                                     double x2, double y2, double z2,
                                     double x3, double y3, double z3,
                                     int color) {
        if (activeBufferSource == null) return;
        VertexConsumer vc = activeBufferSource.getBuffer(getNoDepthFilledType());
        vc.addVertex(activePose, (float)(x0 - camX), (float)(y0 - camY), (float)(z0 - camZ)).setColor(color);
        vc.addVertex(activePose, (float)(x1 - camX), (float)(y1 - camY), (float)(z1 - camZ)).setColor(color);
        vc.addVertex(activePose, (float)(x2 - camX), (float)(y2 - camY), (float)(z2 - camZ)).setColor(color);
        vc.addVertex(activePose, (float)(x3 - camX), (float)(y3 - camY), (float)(z3 - camZ)).setColor(color);
    }

    /**
     * Emits a filled quad using <b>camera-relative</b> float coordinates.
     * Use this when positions were already computed as {@code (world - cam)}
     * in doubles and then cast to float, avoiding double precision loss.
     */
    public static void emitFillQuadRelative(float x0, float y0, float z0,
                                             float x1, float y1, float z1,
                                             float x2, float y2, float z2,
                                             float x3, float y3, float z3,
                                             int color) {
        if (activeBufferSource == null) return;
        VertexConsumer vc = activeBufferSource.getBuffer(getNoDepthFilledType());
        vc.addVertex(activePose, x0, y0, z0).setColor(color);
        vc.addVertex(activePose, x1, y1, z1).setColor(color);
        vc.addVertex(activePose, x2, y2, z2).setColor(color);
        vc.addVertex(activePose, x3, y3, z3).setColor(color);
    }

    /** Emits a single line segment into the no-depth-test line batch. */
    public static void emitLine(double sx, double sy, double sz,
                                  double ex, double ey, double ez,
                                  int color, float lineWidth) {
        VertexConsumer vc = activeBufferSource.getBuffer(getNoDepthLinesType());
        float dx = (float)(ex - sx), dy = (float)(ey - sy), dz = (float)(ez - sz);
        float fsx = (float)(sx - camX), fsy = (float)(sy - camY), fsz = (float)(sz - camZ);
        float fex = (float)(ex - camX), fey = (float)(ey - camY), fez = (float)(ez - camZ);

        vc.addVertex(activePose, fsx, fsy, fsz)
          .setNormal(activePose, dx, dy, dz)
          .setColor(color)
          .setLineWidth(lineWidth);
        vc.addVertex(activePose, fex, fey, fez)
          .setNormal(activePose, dx, dy, dz)
          .setColor(color)
          .setLineWidth(lineWidth);
    }

    /**
     * Emits a line segment using <b>camera-relative</b> float coordinates.
     * Use this when positions were already computed as {@code (world - cam)}
     * in doubles and then cast to float, avoiding double precision loss.
     */
    public static void emitLineRelative(float sx, float sy, float sz,
                                         float ex, float ey, float ez,
                                         int color, float lineWidth) {
        if (activeBufferSource == null) return;
        VertexConsumer vc = activeBufferSource.getBuffer(getNoDepthLinesType());
        float dx = ex - sx, dy = ey - sy, dz = ez - sz;

        vc.addVertex(activePose, sx, sy, sz)
          .setNormal(activePose, dx, dy, dz)
          .setColor(color)
          .setLineWidth(lineWidth);
        vc.addVertex(activePose, ex, ey, ez)
          .setNormal(activePose, dx, dy, dz)
          .setColor(color)
          .setLineWidth(lineWidth);
    }

    /* ═══════════════════════════════════════════════════════════
     *  Color helpers
     * ═══════════════════════════════════════════════════════════ */

    public static int argb(int r, int g, int b, int a) {
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    public static int withAlpha(int argb, int alpha) {
        return (argb & 0x00FFFFFF) | (alpha << 24);
    }

    /* ═══════════════════════════════════════════════════════════
     *  World-to-screen projection
     * ═══════════════════════════════════════════════════════════ */

    /** Last FOV captured from GameRenderer.renderLevel (degrees). */
    public static float lastFov = 70f;

    /** View-projection matrix for the current frame (proj * bob * view). Set by GameRendererMixin. */
    public static final Matrix4f viewProjMatrix = new Matrix4f();

    /**
     * The combined bobHurt + bobView transform for the current frame.
     * Applied to the projection matrix by vanilla so that the world
     * "bobs" when walking.  Custom renderers that bypass the GPU
     * projection (e.g. {@link #worldToScreen}) must account for this
     * matrix to stay aligned with the bobbed world.
     * <p>Identity when view bobbing is disabled or suppressed.</p>
     */
    public static final Matrix4f bobMatrix = new Matrix4f();

    /** When {@code true}, the GuiRenderer mixin forces NEAREST filtering for item blits. */
    public static boolean forceNearestItems = false;

    /** When {@code true}, items bypass the atlas and render directly at screen resolution. */
    public static boolean forceDirectRenderItems = false;

    /**
     * Project a world position to GUI-scaled screen coordinates.
     *
     * @return a {@link Vector3f} with (screenX, screenY, cameraSpaceZ) or
     *         {@code null} if the point is behind the camera.
     */
    public static Vector3f worldToScreen(double x, double y, double z, Camera camera) {
        Minecraft mc = Minecraft.getInstance();
        int guiW = mc.getWindow().getGuiScaledWidth();
        int guiH = mc.getWindow().getGuiScaledHeight();

        Vec3 camPos = camera.position();
        float dx = (float) (x - camPos.x);
        float dy = (float) (y - camPos.y);
        float dz = (float) (z - camPos.z);

        // Transform to camera space (invRot * delta)
        Vector3f pos = new Vector3f(dx, dy, dz);
        Quaternionf invRot = camera.rotation().conjugate(new Quaternionf());
        pos.rotate(invRot);

        // Apply the same bobHurt + bobView transform that vanilla bakes
        // into the projection matrix.  Without this, projected positions
        // drift relative to the bobbed world when the player walks.
        bobMatrix.transformPosition(pos);

        // In camera space: +X right, +Y up, -Z forward
        if (pos.z >= 0) return null; // behind camera

        float halfFov = (float) Math.toRadians(lastFov * 0.5);
        float tanHalf = (float) Math.tan(halfFov);
        float aspect = (float) mc.getWindow().getWidth() / (float) mc.getWindow().getHeight();

        float ndcX = pos.x / (-pos.z * tanHalf * aspect);
        float ndcY = pos.y / (-pos.z * tanHalf);

        float screenX = (1.0f + ndcX) * 0.5f * guiW;
        float screenY = (1.0f - ndcY) * 0.5f * guiH;

        return new Vector3f(screenX, screenY, pos.z);
    }

    /* ═══════════════════════════════════════════════════════════
     *  Chams RenderTypes
     * ═══════════════════════════════════════════════════════════ */

    /** {@code true} while a chams-targeted entity's {@code submit()} is executing (pass 2a). */
    public static boolean chamsRendering;

    /** {@code true} specifically while a chams-targeted crystal's {@code submit()} is executing. */
    public static boolean chamsCrystalRendering;

    /**
     * {@code true} during pass 1 of a chams-targeted entity's rendering.
     * Used to suppress glint/foil in pass 1 so it only renders once in pass 2b,
     * avoiding double-brightness from additive/translucent blending.
     */
    public static boolean chamsEntity;

    /**
     * {@code true} during pass 2b (colour pass) of a chams-targeted entity.
     * Used to suppress duplicate nametags, glint, and other features that
     * already rendered in pass&nbsp;1.
     */
    public static boolean chamsColorPass;

    /**
     * {@code true} during pass 2b when the Chams lighting setting is OFF.
     * {@code SubmitNodeCollectionMixin} reads this to override the light
     * parameter to fullbright (15728880).
     */
    public static boolean chamsFullbright;

    /**
     * {@code true} during pass 2c (depth override) of a chams-targeted entity.
     * All geometry is re-rendered with depth write ON, colour write OFF,
     * and extreme negative depth bias to push depth to the near plane.
     * This prevents translucent terrain (water) from rendering on top.
     */
    public static boolean chamsDepthOverride;

    /**
     * {@code true} during chams submit-phase extra passes (2a, 2b, 2c).
     * When set, {@code ModelMixin} cancels {@link Model#resetPose()} to
     * avoid redundant bone-animation resets — pass&nbsp;1 already put
     * the model into the correct pose.
     */
    public static boolean chamsSkipResetPose;

    /**
     * {@code true} while {@code SubmitNodeCollectionMixin} is replaying
     * geometry into passes&nbsp;2a/2b/2c order buckets.  Prevents all
     * chams {@code @ModifyVariable} / {@code @Inject} hooks from
     * re-wrapping the already-wrapped {@code RenderType} or cancelling
     * the cloned submission.
     */
    public static boolean chamsCloning;

    /**
     * Whether inline chams clones for pass&nbsp;2b should use fullbright
     * lighting.  Set by {@code EntityRenderDispatcherMixin} before the
     * single-pass {@code renderer.submit()} call when the Chams lighting
     * setting is OFF.
     */
    public static boolean chamsCloneFullbright;

    /**
     * Monotonically increasing sub-order offset for inline chams cloning.
     * <p>
     * Reset to 0 before each entity's {@code renderer.submit()} call.
     * {@code SubmitNodeCollectionMixin} increments this for every cloned
     * geometry submission and adds it to the pass base order (100K, 200K,
     * 300K).  This gives each cloned layer its own
     * {@code SubmitNodeCollection}, preserving the original chronological
     * ordering (skin &rarr; armor &rarr; trim) within each behind-walls pass.
     */
    public static int chamsCloneSubOrder;

    /**
     * {@code true} during the chams particle GREATER pass.
     * When set, {@code QuadParticleRenderStateMixin} swaps particle
     * pipelines to GREATER depth-test variants so that occluded
     * particles are visible through terrain.
     */
    public static boolean chamsParticleRendering;

    /**
     * The {@link QuadParticleRenderState} containing only chams-eligible
     * particles for the current frame.  Populated by
     * {@code QuadParticleGroupMixin} during extraction, consumed by
     * {@code ParticleFeatureRendererMixin} during the GREATER render pass.
     */
    public static QuadParticleRenderState chamsParticleRenderState;

    /**
    * Order offset applied to {@code SubmitNodeStorage.order(int)} calls
    * during chams extra passes.  This moves behind-walls geometry
    * into higher-numbered order buckets so they render strictly
     * after pass&nbsp;1, overcoming the non-deterministic {@code HashMap}
     * iteration order within a single {@code SubmitNodeCollection}.
     * <ul>
     *   <li>{@code 0} &mdash; pass 1 (no offset, vanilla ordering)</li>
        *   <li>{@code 100_000} &mdash; single behind-walls pass</li>
        *   <li>{@code 200_000}+ &mdash; legacy multi-pass offsets</li>
     * </ul>
     */
    public static int chamsOrderOffset;

    /**
     * The {@link EntityType} of the entity currently being submitted by
     * {@code LivingEntityRenderer.submit()}.  {@code null} when no living
     * entity is being rendered (e.g. item frames, block entities).
     * <p>
     * Set/cleared by {@code LivingEntityRendererMixin} so that downstream
     * hooks (like the nametag cancel in {@code SubmitNodeCollectionMixin})
     * can make entity-type-aware decisions.
     */
    public static EntityType<?> currentRenderingEntityType;

    /** World-space render position of the currently submitted living entity. */
    public static Vec3 currentRenderingEntityPos;

    /** EntityType owner mapping for model parts queued during submit(). */
    private static final Map<ModelPart, EntityType<?>> MODEL_PART_ENTITY_TYPES =
            Collections.synchronizedMap(new WeakHashMap<>());

    public static void trackModelPartEntityType(ModelPart modelPart, EntityType<?> entityType) {
        if (modelPart == null || entityType == null) return;
        MODEL_PART_ENTITY_TYPES.put(modelPart, entityType);
    }

    public static EntityType<?> getTrackedModelPartEntityType(ModelPart modelPart) {
        if (modelPart == null) return null;
        return MODEL_PART_ENTITY_TYPES.get(modelPart);
    }

    private static final Map<RenderPipeline, RenderPipeline> PIPELINE_NO_DEPTH_CACHE = new IdentityHashMap<>();
    private static final Map<RenderPipeline, RenderPipeline> SINGLE_PASS_PIPELINE_CACHE = new IdentityHashMap<>();
    private static final Map<RenderPipeline, RenderPipeline> COLOR_PASS_PIPELINE_CACHE = new IdentityHashMap<>();
    private static final Map<RenderPipeline, RenderPipeline> DEPTH_OVERRIDE_PIPELINE_CACHE = new IdentityHashMap<>();
    private static final Map<Identifier, RenderType> CHAMS_BODY_CACHE = new HashMap<>();
    private static final Map<RenderType, RenderType> CHAMS_WRAP_CACHE = new HashMap<>();
    private static final Map<RenderType, RenderType> CHAMS_SINGLE_PASS_CACHE = new HashMap<>();
    private static final Map<RenderType, RenderType> CHAMS_COLOR_PASS_CACHE = new HashMap<>();
    private static final Map<RenderType, RenderType> CHAMS_DEPTH_OVERRIDE_CACHE = new HashMap<>();
    private static final Set<RenderType> CHAMS_TYPES = new HashSet<>();
    private static final AtomicInteger CHAMS_WRAP_COUNTER = new AtomicInteger();

    private static final Identifier WHITE_TEXTURE =
            Identifier.fromNamespaceAndPath("hackware", "dynamic/white");
    private static boolean whiteTextureRegistered;
    private static RenderType crystalChamsType;

    /* ─── Per-pipeline no-depth variant creation ─── */

    /**
     * Returns a <b>single-pass behind-walls</b> variant of the given pipeline:
     * {@code GREATER} depth test, depth write <b>OFF</b>, colour write <b>ON</b>.
     * <p>
     * With depth write OFF, the depth buffer retains the scene (walls) depth.
     * Every entity fragment behind walls passes GREATER, and later submissions
     * overwrite earlier ones (painter's order).  Since Minecraft submits
     * body → armor → trim → cape in that order, layering is naturally correct.
     * <p>
     * This eliminates the need for the 3-pass behind-walls split
     * (depth seed → colour pass → depth override), cutting extra draw calls
     * by 66&percnt;.  The minor tradeoff is that overlapping limbs won't
     * self-occlude behind walls — an acceptable artifact.
     */
    private static RenderPipeline getSinglePassBehindWallsVariant(RenderPipeline original) {
        return SINGLE_PASS_PIPELINE_CACHE.computeIfAbsent(original, p -> {
            String basePath = p.getLocation().getPath();
            RenderPipeline.Builder b = RenderPipeline.builder()
                    .withLocation(Identifier.fromNamespaceAndPath("hackware",
                            "chams_single/" + basePath))
                    .withVertexShader(p.getVertexShader())
                    .withFragmentShader(p.getFragmentShader())
                    .withVertexFormat(p.getVertexFormat(), p.getVertexFormatMode())
                    .withDepthTestFunction(DepthTestFunction.GREATER_DEPTH_TEST)
                    .withDepthWrite(false)
                    .withCull(true);

            // Preserve blend function
            p.getBlendFunction().ifPresent(b::withBlend);

            // Copy samplers and uniforms
            for (String s : p.getSamplers()) b.withSampler(s);
            // Ensure overlay sampler for Iris compatibility (item pipelines
            // omit Sampler1 but Iris entity shaders read it).
            if (!p.getSamplers().contains("Sampler1")) b.withSampler("Sampler1");
            for (RenderPipeline.UniformDescription u : p.getUniforms())
                b.withUniform(u.name(), u.type());

            applyKnownShaderDefines(p, b);

            RenderPipeline result = b.build();
            registerIrisPipeline(result, IrisCompat.programEntities());
            return result;
        });
    }

    /**
     * Returns a <b>depth pre-pass</b> variant of the given pipeline: it uses
     * {@code GREATER} depth test with depth write <b>ON</b> and colour write
     * <b>OFF</b>.  This is used as pass&nbsp;2a in the three-pass chams system
     * (see {@code EntityRenderDispatcherMixin}):
     * <ol>
     *   <li><b>Pass 1</b> — normal render (LEQUAL, depth write, colour).</li>
     *   <li><b>Pass 2a</b> — this variant: GREATER writes entity depth at
     *       behind-wall pixels (farthest fragment wins).</li>
     *   <li><b>Pass 2b</b> — normal render again: LEQUAL uses 2a's depth for
     *       correct intra-entity front-to-back ordering.</li>
     * </ol>
     * Colour write is disabled because 2a only seeds the depth buffer;
     * the actual colour comes from pass&nbsp;2b.
     * <p>
     * Backface culling is forced ON to prevent inside-out depth writes.
     */
    private static RenderPipeline getBehindWallsVariant(RenderPipeline original) {
        return PIPELINE_NO_DEPTH_CACHE.computeIfAbsent(original, p -> {
            String basePath = p.getLocation().getPath();
            RenderPipeline.Builder b = RenderPipeline.builder()
                    .withLocation(Identifier.fromNamespaceAndPath("hackware",
                            "chams_behind_walls/" + basePath))
                    .withVertexShader(p.getVertexShader())
                    .withFragmentShader(p.getFragmentShader())
                    .withVertexFormat(p.getVertexFormat(), p.getVertexFormatMode())
                    .withDepthTestFunction(DepthTestFunction.GREATER_DEPTH_TEST)
                    .withDepthWrite(true)
                    .withCull(true)
                    .withColorWrite(false, false);

            // Preserve blend function
            p.getBlendFunction().ifPresent(b::withBlend);

            // Copy samplers and uniforms
            for (String s : p.getSamplers()) b.withSampler(s);
            for (RenderPipeline.UniformDescription u : p.getUniforms())
                b.withUniform(u.name(), u.type());

            // Explicitly copy shader defines for known vanilla entity pipelines.
            // The Builder API does not support copying ShaderDefines directly,
            // so we use an identity-based table of the exact defines each
            // vanilla pipeline was built with.
            applyKnownShaderDefines(p, b);

            RenderPipeline result = b.build();
            registerIrisPipeline(result, IrisCompat.programEntities());
            return result;
        });
    }

    /**
     * Applies the correct shader defines to the builder based on the
     * identity of the original vanilla pipeline.  For unknown pipelines,
     * falls back to copying the {@code shaderDefines} field directly
     * (access-widened via the access widener).
     */
    private static void applyKnownShaderDefines(RenderPipeline p, RenderPipeline.Builder b) {
        // ─── Entity body types ───
        if (p == RenderPipelines.ENTITY_CUTOUT_NO_CULL
                || p == RenderPipelines.ENTITY_CUTOUT_NO_CULL_Z_OFFSET) {
            b.withShaderDefine("ALPHA_CUTOUT", 0.1f)
             .withShaderDefine("PER_FACE_LIGHTING");
        }
        // ─── Armor ───
        else if (p == RenderPipelines.ARMOR_CUTOUT_NO_CULL
                || p == RenderPipelines.ARMOR_DECAL_CUTOUT_NO_CULL
                || p == RenderPipelines.ARMOR_TRANSLUCENT) {
            b.withShaderDefine("ALPHA_CUTOUT", 0.1f)
             .withShaderDefine("NO_OVERLAY")
             .withShaderDefine("PER_FACE_LIGHTING");
        }
        // ─── Entity translucent (capes, overlays) ───
        else if (p == RenderPipelines.ENTITY_TRANSLUCENT) {
            b.withShaderDefine("ALPHA_CUTOUT", 0.1f)
             .withShaderDefine("PER_FACE_LIGHTING");
        }
        // ─── Entity translucent emissive (glow layers) ───
        else if (p == RenderPipelines.ENTITY_TRANSLUCENT_EMISSIVE) {
            b.withShaderDefine("ALPHA_CUTOUT", 0.1f)
             .withShaderDefine("EMISSIVE")
             .withShaderDefine("PER_FACE_LIGHTING");
        }
        // ─── Entity cutout (with cull) ───
        else if (p == RenderPipelines.ENTITY_CUTOUT) {
            b.withShaderDefine("ALPHA_CUTOUT", 0.1f);
        }
        // ─── Entity solid (no defines) ───
        else if (p == RenderPipelines.ENTITY_SOLID
                || p == RenderPipelines.ENTITY_SOLID_Z_OFFSET_FORWARD) {
            // no shader defines
        }
        // ─── Entity smooth cutout ───
        else if (p == RenderPipelines.ENTITY_SMOOTH_CUTOUT) {
            b.withShaderDefine("ALPHA_CUTOUT", 0.1f);
        }
        // ─── Entity no-outline ───
        else if (p == RenderPipelines.ENTITY_NO_OUTLINE) {
            b.withShaderDefine("NO_OVERLAY")
             .withShaderDefine("PER_FACE_LIGHTING");
        }
        // ─── Eyes (enderman, spider, phantom) ───
        else if (p == RenderPipelines.EYES) {
            b.withShaderDefine("EMISSIVE")
             .withShaderDefine("NO_OVERLAY")
             .withShaderDefine("NO_CARDINAL_LIGHTING");
        }
        // ─── Energy swirl (charged creeper, wither) ───
        else if (p == RenderPipelines.ENERGY_SWIRL) {
            b.withShaderDefine("ALPHA_CUTOUT", 0.1f)
             .withShaderDefine("EMISSIVE")
             .withShaderDefine("NO_OVERLAY")
             .withShaderDefine("NO_CARDINAL_LIGHTING")
             .withShaderDefine("APPLY_TEXTURE_MATRIX");
        }
        // ─── Breeze wind ───
        else if (p == RenderPipelines.BREEZE_WIND) {
            b.withShaderDefine("ALPHA_CUTOUT", 0.1f)
             .withShaderDefine("APPLY_TEXTURE_MATRIX")
             .withShaderDefine("NO_OVERLAY")
             .withShaderDefine("NO_CARDINAL_LIGHTING");
        }
        // ─── Item entity translucent (held items, item displays) ───
        else if (p == RenderPipelines.ITEM_ENTITY_TRANSLUCENT_CULL) {
            // This pipeline has NO shader defines in vanilla — its dedicated
            // shaders (rendertype_item_entity_translucent_cull) don't use
            // ALPHA_CUTOUT / PER_FACE_LIGHTING / etc.
        }
        // ─── Unknown pipeline: try field-level copy as fallback ───
        else {
            // Try to copy via access-widened shaderDefines field — may
            // not work for all pipelines, but better than empty defines.
        }
    }

    /* ─── Convenience type for body / crystal ─── */

    public static RenderType chamsEntityNoDepth(Identifier texture) {
        return CHAMS_BODY_CACHE.computeIfAbsent(texture, t -> {
            RenderPipeline behindWallsPipeline = getBehindWallsVariant(RenderPipelines.ENTITY_CUTOUT_NO_CULL);
            RenderType rt = RenderType.create("hackware_chams_body",
                    RenderSetup.builder(behindWallsPipeline)
                            .withTexture("Sampler0", t)
                            .useLightmap()
                            .useOverlay()
                            .createRenderSetup());
            CHAMS_TYPES.add(rt);
            return rt;
        });
    }

    public static RenderType crystalChams() {
        if (!whiteTextureRegistered) {
            whiteTextureRegistered = true;
            NativeImage img = new NativeImage(1, 1, false);
            img.setPixel(0, 0, 0xFFFFFFFF);
            Minecraft.getInstance().getTextureManager()
                    .register(WHITE_TEXTURE, new DynamicTexture(WHITE_TEXTURE::toString, img));
        }
        if (crystalChamsType == null) crystalChamsType = chamsEntityNoDepth(WHITE_TEXTURE);
        return crystalChamsType;
    }

    /* ─── RenderType wrapping (preserves original pipeline's shaders) ─── */

    /**
     * Wraps a {@link RenderType} for the chams depth pre-pass (pass&nbsp;2a).
     * Creates a variant with {@code GREATER} depth test, depth write ON,
     * and colour write OFF — preserving the correct shaders and textures
     * (needed for alpha-cutout discard) from the original pipeline.
     */
    public static RenderType wrapForChams(RenderType original) {
        if (shouldSkipChamsWrap(original)) return original;
        if (CHAMS_TYPES.contains(original)) return original;
        return CHAMS_WRAP_CACHE.computeIfAbsent(original, rt -> {
            RenderPipeline behindWallsPipeline = getBehindWallsVariant(rt.pipeline());
            RenderSetup originalSetup = rt.state;

            var builder = RenderSetup.builder(behindWallsPipeline);

            // Copy all texture bindings from the original type
            for (Map.Entry<String, RenderSetup.TextureBinding> entry
                    : originalSetup.textures.entrySet()) {
                builder.withTexture(entry.getKey(), entry.getValue().location());
            }

            // Entity types always use lightmap + overlay
            builder.useLightmap().useOverlay();

            // Always target MAIN_TARGET (the default) so that GREATER depth
            // writes go to the main depth buffer.  Items that normally target
            // ITEM_ENTITY_TARGET must seed MAIN_TARGET so that compositing
            // (or direct LEQUAL in pass 2b) can succeed at behind-wall pixels.

            RenderType chams = RenderType.create(
                    "hackware_chams_wrap_" + CHAMS_WRAP_COUNTER.getAndIncrement(),
                    builder.createRenderSetup());
            CHAMS_TYPES.add(chams);
            return chams;
        });
    }

    /**
     * Wraps a {@link RenderType} for chams without changing its pipeline or
     * vertex format.  The returned type keeps the original appearance and is
     * tracked in {@link #CHAMS_TYPES}.
     * <p>
     * Use this for geometry submitted via {@code submitItem} /
     * {@code submitCustomGeometry}, whose vertex formats may differ from the
     * entity pipeline used by the main chams type.
     */
    public static RenderType wrapForChamsKeepPipeline(RenderType original) {
        if (shouldSkipChamsWrap(original)) return original;
        if (CHAMS_TYPES.contains(original)) return original;
        return CHAMS_WRAP_CACHE.computeIfAbsent(original, rt -> {
            RenderType chams = RenderType.create(
                    "hackware_chams_keep_" + CHAMS_WRAP_COUNTER.getAndIncrement(), rt.state);
            CHAMS_TYPES.add(chams);
            return chams;
        });
    }

    /* ─── Single-pass behind-walls wrapping ─── */

    /**
     * Wraps a {@link RenderType} for the single-pass behind-walls system.
     * <p>
     * The returned type uses {@code GREATER} depth test with depth write
     * <b>OFF</b> and colour write <b>ON</b>.  With depth write OFF, the
     * scene depth (walls) is preserved, so every entity fragment behind
     * walls passes GREATER.  Later submissions (armor, trim, cape) naturally
     * overwrite earlier ones (body) via painter's order.
     * <p>
     * Unlike the multi-pass wrapping, this does <b>not</b> skip decal types.
     * Since depth write is OFF, decals rendered after their base layer
     * overwrite it at the correct pixels.
     * <p>
     * Items targeting {@code ITEM_ENTITY_TARGET} are redirected to
     * {@code MAIN_TARGET} (the default) so they render against the main
     * depth buffer where walls are.
     */
    public static RenderType wrapForChamsSinglePass(RenderType original) {
        if (original == null || isGlintType(original)) return original;
        if (CHAMS_TYPES.contains(original)) return original;
        return CHAMS_SINGLE_PASS_CACHE.computeIfAbsent(original, rt -> {
            RenderPipeline singlePassPipeline = getSinglePassBehindWallsVariant(rt.pipeline());
            RenderSetup originalSetup = rt.state;

            var builder = RenderSetup.builder(singlePassPipeline);

            // Copy all texture bindings from the original type
            for (Map.Entry<String, RenderSetup.TextureBinding> entry
                    : originalSetup.textures.entrySet()) {
                builder.withTexture(entry.getKey(), entry.getValue().location());
            }

            builder.useLightmap().useOverlay();

            // Target defaults to MAIN_TARGET — items that normally target
            // ITEM_ENTITY_TARGET are redirected to the main depth buffer.

            RenderType chams = RenderType.create(
                    "hackware_chams_single_" + CHAMS_WRAP_COUNTER.getAndIncrement(),
                    builder.createRenderSetup());
            CHAMS_TYPES.add(chams);
            return chams;
        });
    }

    /* ─── Colour-pass wrapping (pass 2b — all geometry) ─── */

    /**
     * Returns a colour-pass variant of the given pipeline, registered with
     * {@link IrisCompat#programEntities()} and using an extreme negative
     * depth bias ({@code glPolygonOffset(0, -100000000)}).
     * <p>
     * <b>Iris routing:</b> the vanilla item pipeline
     * ({@code ITEM_ENTITY_TRANSLUCENT_CULL}) may be assigned by Iris to a
     * different gbuffer program.  By registering as {@code ENTITIES}, all
     * pass&nbsp;2b geometry uses the same depth buffer as body geometry.
     * <p>
     * The colour-pass pipeline is used <em>only</em> for held-item geometry
     * (which normally targets {@code ITEM_ENTITY_TARGET}).  Body models and
     * model parts render with their original vanilla pipelines in pass&nbsp;2b,
     * preserving correct intra-entity self-occlusion (armor over skin, trim
     * over armor, etc.).
     */
    private static RenderPipeline getColorPassPipeline(RenderPipeline original) {
        return COLOR_PASS_PIPELINE_CACHE.computeIfAbsent(original, p -> {
            String basePath = p.getLocation().getPath();
            RenderPipeline.Builder b = RenderPipeline.builder()
                    .withLocation(Identifier.fromNamespaceAndPath("hackware",
                            "chams_color_pass/" + basePath))
                    .withVertexShader(p.getVertexShader())
                    .withFragmentShader(p.getFragmentShader())
                    .withVertexFormat(p.getVertexFormat(), p.getVertexFormatMode())
                    .withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
                    .withDepthWrite(true)
                    .withCull(true);

            // Preserve blend function
            p.getBlendFunction().ifPresent(b::withBlend);

            // Copy samplers and uniforms
            for (String s : p.getSamplers()) b.withSampler(s);
            for (RenderPipeline.UniformDescription u : p.getUniforms())
                b.withUniform(u.name(), u.type());

            applyKnownShaderDefines(p, b);

            RenderPipeline result = b.build();
            registerIrisPipeline(result, IrisCompat.programEntities());
            return result;
        });
    }

    /**
     * Wraps a {@link RenderType} for the chams colour pass (pass&nbsp;2b).
     * <p>
     * Used for held-item geometry that normally targets
     * {@code ITEM_ENTITY_TARGET}.  The returned type uses a pipeline
     * registered as {@code IrisProgram.ENTITIES} and always targets
     * {@code MAIN_TARGET}, so items share the same depth buffer as body
     * geometry.
     */
    public static RenderType wrapForChamsColorPass(RenderType original) {
        if (shouldSkipChamsWrap(original)) return original;
        if (CHAMS_TYPES.contains(original)) return original;
        return CHAMS_COLOR_PASS_CACHE.computeIfAbsent(original, rt -> {
            RenderPipeline colorPipeline = getColorPassPipeline(rt.pipeline());
            RenderSetup originalSetup = rt.state;

            var builder = RenderSetup.builder(colorPipeline);

            // Copy all texture bindings from the original type
            for (Map.Entry<String, RenderSetup.TextureBinding> entry
                    : originalSetup.textures.entrySet()) {
                builder.withTexture(entry.getKey(), entry.getValue().location());
            }

            // Entity types always use lightmap + overlay
            builder.useLightmap().useOverlay();

            // Output target defaults to MAIN_TARGET — all geometry renders
            // directly to the main framebuffer, sharing depth with body.

            RenderType chams = RenderType.create(
                    "hackware_chams_color_pass_" + CHAMS_WRAP_COUNTER.getAndIncrement(),
                    builder.createRenderSetup());
            CHAMS_TYPES.add(chams);
            return chams;
        });
    }

    /* ─── Depth-override wrapping (pass 2c — water fix) ─── */

    /**
     * Returns a <b>depth-override</b> variant of the given pipeline:
     * {@code LEQUAL} depth test, depth write <b>ON</b>, colour write
     * <b>OFF</b>, and extreme negative depth bias
     * ({@code glPolygonOffset(0, -100000000)}).
     * <p>
     * The extreme bias pushes written depth values to the near plane
     * (≈&nbsp;0).  This prevents translucent terrain (water) from
     * rendering on top of chams entities, since water's {@code LEQUAL}
     * test fails against near-zero depth.
     * <p>
     * Colour write is OFF because pass&nbsp;2c only overwrites depth;
     * the visible colour comes from pass&nbsp;2b.
     */
    private static RenderPipeline getDepthOverridePipeline(RenderPipeline original) {
        return DEPTH_OVERRIDE_PIPELINE_CACHE.computeIfAbsent(original, p -> {
            String basePath = p.getLocation().getPath();
            RenderPipeline.Builder b = RenderPipeline.builder()
                    .withLocation(Identifier.fromNamespaceAndPath("hackware",
                            "chams_depth_override/" + basePath))
                    .withVertexShader(p.getVertexShader())
                    .withFragmentShader(p.getFragmentShader())
                    .withVertexFormat(p.getVertexFormat(), p.getVertexFormatMode())
                    .withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
                    .withDepthWrite(true)
                    .withCull(true)
                    .withColorWrite(false, false)
                    .withDepthBias(0.0f, -100_000_000.0f);

            p.getBlendFunction().ifPresent(b::withBlend);
            for (String s : p.getSamplers()) b.withSampler(s);
            for (RenderPipeline.UniformDescription u : p.getUniforms())
                b.withUniform(u.name(), u.type());

            applyKnownShaderDefines(p, b);

            RenderPipeline result = b.build();
            registerIrisPipeline(result, IrisCompat.programEntities());
            return result;
        });
    }

    /**
     * Wraps a {@link RenderType} for the chams depth-override pass
     * (pass&nbsp;2c).  The returned type has depth write ON, colour write
     * OFF, and extreme negative depth bias, targeting {@code MAIN_TARGET}.
     */
    public static RenderType wrapForChamsDepthOverride(RenderType original) {
        if (shouldSkipChamsWrap(original)) return original;
        if (CHAMS_TYPES.contains(original)) return original;
        return CHAMS_DEPTH_OVERRIDE_CACHE.computeIfAbsent(original, rt -> {
            RenderPipeline depthPipeline = getDepthOverridePipeline(rt.pipeline());
            RenderSetup originalSetup = rt.state;

            var builder = RenderSetup.builder(depthPipeline);

            for (Map.Entry<String, RenderSetup.TextureBinding> entry
                    : originalSetup.textures.entrySet()) {
                builder.withTexture(entry.getKey(), entry.getValue().location());
            }

            builder.useLightmap().useOverlay();

            RenderType chams = RenderType.create(
                    "hackware_chams_depth_override_" + CHAMS_WRAP_COUNTER.getAndIncrement(),
                    builder.createRenderSetup());
            CHAMS_TYPES.add(chams);
            return chams;
        });
    }

    /* ─── Simple chams wrapping (2-pass mode for distant entities) ─── */

    /**
     * Returns {@code true} if the given {@link RenderType} is a glint/foil type.
     * Used to suppress glint rendering during specific chams passes and for NoRender.
     */
    public static boolean isGlintType(RenderType type) {
        if (type == null) return false;
        String name = type.toString().toLowerCase(Locale.ROOT);
        return name.contains("glint") || name.contains("foil");
    }

    /**
     * Returns {@code true} if the given {@link RenderType} uses a decal pipeline
     * ({@code EQUAL} depth test).  Decals cannot be wrapped with {@code GREATER}
     * and should be suppressed in the depth pre-pass.
     */
    public static boolean isDecalType(RenderType type) {
        if (type == null) return false;
        RenderPipeline p = type.pipeline();
        return p == RenderPipelines.ARMOR_DECAL_CUTOUT_NO_CULL
                || p == RenderPipelines.ENTITY_DECAL;
    }

    private static boolean shouldSkipChamsWrap(RenderType type) {
        if (type == null) return true;
        if (isGlintType(type)) return true;
        // Decal types (armor trims, entity overlays) use EQUAL depth test to match
        // the underlying surface.  Replacing EQUAL with GREATER breaks them.
        RenderPipeline p = type.pipeline();
        if (p == RenderPipelines.ARMOR_DECAL_CUTOUT_NO_CULL
                || p == RenderPipelines.ENTITY_DECAL) {
            return true;
        }
        return false;
    }

    public static boolean isChamsType(RenderType type) {
        return CHAMS_TYPES.contains(type);
    }

    /* ─── Particle GREATER pipeline variants ─── */

    private static RenderPipeline GREATER_OPAQUE_PARTICLE;
    private static RenderPipeline GREATER_TRANSLUCENT_PARTICLE;

    /**
     * Returns a GREATER depth-test variant of the given particle pipeline.
     * Used by {@code QuadParticleRenderStateMixin} during the chams
     * particle pass to render occluded particles through walls.
     * <ul>
     *   <li>Depth test: {@code GREATER}</li>
     *   <li>Depth write: {@code OFF} — avoids corrupting the scene depth buffer</li>
     *   <li>Colour write: {@code ON}</li>
     * </ul>
     */
    public static RenderPipeline getGreaterParticlePipeline(RenderPipeline original) {
        if (original == RenderPipelines.OPAQUE_PARTICLE) {
            if (GREATER_OPAQUE_PARTICLE == null) {
                GREATER_OPAQUE_PARTICLE = createGreaterParticlePipeline(
                        RenderPipelines.OPAQUE_PARTICLE, "opaque", false);
            }
            return GREATER_OPAQUE_PARTICLE;
        }
        if (original == RenderPipelines.TRANSLUCENT_PARTICLE) {
            if (GREATER_TRANSLUCENT_PARTICLE == null) {
                GREATER_TRANSLUCENT_PARTICLE = createGreaterParticlePipeline(
                        RenderPipelines.TRANSLUCENT_PARTICLE, "translucent", true);
            }
            return GREATER_TRANSLUCENT_PARTICLE;
        }
        return original; // unknown particle pipeline, pass through unchanged
    }

    private static RenderPipeline createGreaterParticlePipeline(
            RenderPipeline original, String name, boolean translucent) {
        RenderPipeline.Builder b = RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("hackware",
                        "chams_particle_greater/" + name))
                .withVertexShader(original.getVertexShader())
                .withFragmentShader(original.getFragmentShader())
                .withVertexFormat(original.getVertexFormat(), original.getVertexFormatMode())
                .withDepthTestFunction(DepthTestFunction.GREATER_DEPTH_TEST)
                .withDepthWrite(false)
                .withCull(false);

        if (translucent) {
            original.getBlendFunction().ifPresent(b::withBlend);
        } else {
            b.withoutBlend();
        }

        for (String s : original.getSamplers()) b.withSampler(s);
        for (RenderPipeline.UniformDescription u : original.getUniforms())
            b.withUniform(u.name(), u.type());

        RenderPipeline result = b.build();
        registerIrisPipeline(result, translucent
                ? IrisCompat.programParticlesTranslucent()
                : IrisCompat.programParticles());
        return result;
    }

    public static void clearChamsCache() {
        PIPELINE_NO_DEPTH_CACHE.clear();
        SINGLE_PASS_PIPELINE_CACHE.clear();
        COLOR_PASS_PIPELINE_CACHE.clear();
        DEPTH_OVERRIDE_PIPELINE_CACHE.clear();
        CHAMS_BODY_CACHE.clear();
        CHAMS_WRAP_CACHE.clear();
        CHAMS_SINGLE_PASS_CACHE.clear();
        CHAMS_COLOR_PASS_CACHE.clear();
        CHAMS_DEPTH_OVERRIDE_CACHE.clear();
        CHAMS_TYPES.clear();
        crystalChamsType = null;
        GREATER_OPAQUE_PARTICLE = null;
        GREATER_TRANSLUCENT_PARTICLE = null;
    }

    /** Clears all render type caches including direct-draw pipelines. */
    public static void clearAllCaches() {
        clearChamsCache();
        noDepthLinesPipeline = null;
        noDepthFilledPipeline = null;
        noDepthLinesType = null;
        noDepthFilledType = null;
    }

    /* ═══════════════════════════════════════════════════════════
     *  Iris Shaders compatibility
     * ═══════════════════════════════════════════════════════════ */

    /** Whether vanilla gizmo pipelines have been registered with Iris. */
    private static boolean vanillaGizmoPipelinesRegistered;

    /**
     * Registers the vanilla debug/gizmo render pipelines with Iris so that
     * fill quads and outlines survive the shader pipeline.  Called lazily
     * on the first frame — the static {@code RenderPipelines} fields must
     * already be initialised before we reference them.
     */
    private static void registerVanillaGizmoPipelines() {
        if (vanillaGizmoPipelinesRegistered) return;
        vanillaGizmoPipelinesRegistered = true;
        if (!IrisCompat.isIrisLoaded()) return;

        // Fill quads use core/position_color (BASIC program)
        registerIrisPipeline(RenderPipelines.DEBUG_FILLED_BOX, IrisCompat.programBasic());
        registerIrisPipeline(RenderPipelines.DEBUG_QUADS,      IrisCompat.programBasic());
        registerIrisPipeline(RenderPipelines.DEBUG_TRIANGLE_FAN, IrisCompat.programBasic());

        // Lines use core/rendertype_lines (LINES program)
        registerIrisPipeline(RenderPipelines.LINES,             IrisCompat.programLines());
        registerIrisPipeline(RenderPipelines.LINES_TRANSLUCENT, IrisCompat.programLines());
    }

    /**
     * Registers a custom pipeline with Iris so it routes through the correct
     * gbuffer shader program.  No-op when Iris is absent or the program is null.
     */
    private static void registerIrisPipeline(RenderPipeline pipeline, Object irisProgram) {
        if (pipeline == null || irisProgram == null) return;
        IrisCompat.assignPipeline(pipeline, irisProgram);
    }

    /**
     * Returns {@code true} when Iris is performing its shadow-map render pass.
    * Chams effects should be skipped during shadow rendering to
     * avoid visual artefacts in the shadow map.
     */
    public static boolean isIrisShadowPass() {
        return IrisCompat.isRenderingShadowPass();
    }
}
