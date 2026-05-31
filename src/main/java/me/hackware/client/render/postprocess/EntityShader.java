package me.hackware.client.render.postprocess;

import com.mojang.blaze3d.opengl.GlDevice;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.opengl.GlTextureView;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

/**
 * Post-process entity shader with independent channels for players / crystals / mobs.
 *
 * <p>Each {@link ChannelId} owns its own offscreen FBO so outline width and
 * fill opacity can be controlled independently per entity category.</p>
 *
 * <p>Uses a separate {@code compositeFbo} (colour-only, no depth attachment)
 * for the final blit so the main depth texture can be safely sampled on AMD
 * GPUs without creating an undefined depth-texture feedback loop.</p>
 */
public class EntityShader {

    private static final EntityShader INSTANCE = new EntityShader();
    public static EntityShader get() { return INSTANCE; }

    // ── Channel system ─────────────────────────────────────────

    public enum ChannelId { PLAYERS, CRYSTALS, MOBS }

    static final class Channel {
        final String name;
        TextureTarget target;
        TextureTarget effectTarget;
        boolean hasDeferredComposite;
        float outlineWidth, fillOpacity, outlineOpacity;
        boolean fillEnabled, outlineEnabled;
        boolean glowEnabled;
        float glowWidth, glowOpacity, glowFalloff;
        int glowMode;
        float glowInward;
        boolean glowSmooth;
        boolean glowAdditive;
        int glowDirCount, glowStepCount;
        float glowThreshold;
        int mode;
        double contrast, scale, speed;
        boolean grayscale;
        int savedFboRead, savedFboWrite;
        final int[] savedViewport = new int[4];
        Channel(String name) { this.name = name; }
    }

    private final Channel[] channels = {
        new Channel("hackware_entity_players"),
        new Channel("hackware_entity_crystals"),
        new Channel("hackware_entity_mobs")
    };

    // ── Shared GL resources ────────────────────────────────────

    private static final int MODE_COUNT = 34;
    private static final int MODE_GRADIENT = 33;
    private static final String COPY_FRAG = """
            #version 330 core
            uniform sampler2D u_Texture;
            in vec2 v_TexCoord;
            out vec4 FragColor;

            void main() {
                vec4 color = texture(u_Texture, v_TexCoord);
                if (color.a <= 0.0) discard;
                FragColor = color;
            }
            """;

    private final int[] programs          = new int[MODE_COUNT];
    private final int[] textureLocs       = new int[MODE_COUNT];
    private final int[] mainDepthLocs     = new int[MODE_COUNT];
    private final int[] texelSizeLocs     = new int[MODE_COUNT];
    private final int[] outlineWidthLocs  = new int[MODE_COUNT];
    private final int[] fillOpacityLocs   = new int[MODE_COUNT];
    private final int[] outlineOpacityLocs = new int[MODE_COUNT];
    private final int[] fillEnabledLocs   = new int[MODE_COUNT];
    private final int[] outlineEnabledLocs = new int[MODE_COUNT];
    private final int[] timeLocs          = new int[MODE_COUNT];
    private final int[] scaleLocs         = new int[MODE_COUNT];
    private final int[] contrastLocs      = new int[MODE_COUNT];
    private final int[] speedLocs         = new int[MODE_COUNT];
    private final int[] resolutionLocs    = new int[MODE_COUNT];
    private final int[] grayscaleLocs     = new int[MODE_COUNT];

    private int glowProgram;
    private int glowTextureLoc, glowMainDepthLoc, glowTexelSizeLoc;
    private int glowWidthLoc, glowOpacityLoc, glowFalloffLoc;
    private int glowModeLoc, glowInwardLoc, glowTimeLoc, glowSmoothLoc;
    private int glowAdditiveLoc, glowDirCountLoc, glowStepCountLoc, glowThresholdLoc;
    private int copyProgram, copyTextureLoc;

    // Gradient-specific uniforms (program slot MODE_GRADIENT)
    private int gradientColorALoc, gradientColorBLoc;
    private int gradientStepsLoc, gradientAngleLoc, gradientWavelengthLoc;

    private int vao;          // empty VAO for fullscreen triangle
    private int compositeFbo; // colour-only FBO for AMD-safe compositing
    private int fbWidth, fbHeight;

    private boolean initialized;
    private boolean initializationFailed;

    private EntityShader() {}

    // ═══════════════════════════════════════════════════════════
    //  Initialization
    // ═══════════════════════════════════════════════════════════

    public void ensureInitialized() {
        if (initialized || initializationFailed) return;

        Minecraft mc = Minecraft.getInstance();
        fbWidth = mc.getWindow().getWidth();
        fbHeight = mc.getWindow().getHeight();
        if (fbWidth <= 0 || fbHeight <= 0) return;

        try {
            // Create per-channel FBOs
            for (Channel ch : channels) {
                ch.target = new TextureTarget(ch.name, fbWidth, fbHeight, true);
                configureTargetSampling(ch.target);
                ch.effectTarget = new TextureTarget(ch.name + "_effect", fbWidth, fbHeight, true);
                configureTargetSampling(ch.effectTarget);
            }

            // Compile shared programs (indexed 0..14 matching Mode ordinal)
            String[] fragSources = {
                EntityShaderSources.DEFAULT_FRAG,
                EntityShaderSources.MARBLE_FRAG,
                EntityShaderSources.GALAXY_FRAG,
                EntityShaderSources.WHIRL_FRAG,
                EntityShaderSources.TRIPPY_FRAG,
                EntityShaderSources.FLOW_FRAG,
                EntityShaderSources.SQUARES_FRAG,
                EntityShaderSources.PIXEL_RAIN_FRAG,
                EntityShaderSources.ZEBRA_FRAG,
                EntityShaderSources.HIVE_FRAG,
                EntityShaderSources.BLOCKS_FRAG,
                EntityShaderSources.VORONOI_FRAG,
                EntityShaderSources.STARS_FRAG,
                EntityShaderSources.FIREWORKS_FRAG,
                EntityShaderSources.SMOKE_FRAG,
                EntityShaderSources.TRUCHET_FRAG,
                EntityShaderSources.PLASMA_FRAG,
                EntityShaderSources.WAVES_FRAG,
                EntityShaderSources.VEINS_FRAG,
                EntityShaderSources.WATER_FRAG,
                EntityShaderSources.MARBLE2_FRAG,
                EntityShaderSources.SMOKE2_FRAG,
                EntityShaderSources.BALATRO_FRAG,
                EntityShaderSources.FIBER_FRAG,
                EntityShaderSources.PHANTOM_FRAG,
                EntityShaderSources.RAYMARCH_FRAG,
                EntityShaderSources.SIGMOIDS_FRAG,
                EntityShaderSources.CONTOUR_FRAG,
                EntityShaderSources.VORONOI2_FRAG,
                EntityShaderSources.WEIRD_FRAG,
                EntityShaderSources.WARP_FRAG,
                EntityShaderSources.TILING_FRAG,
                EntityShaderSources.NEBULA_FRAG,
                EntityShaderSources.GRADIENT_FRAG
            };

            for (int i = 0; i < MODE_COUNT; i++) {
                programs[i] = BlockOutlineShader.createProgram(
                        EntityShaderSources.COMPOSITE_VERT, fragSources[i]);
                textureLocs[i]        = GL20.glGetUniformLocation(programs[i], "u_Texture");
                mainDepthLocs[i]      = GL20.glGetUniformLocation(programs[i], "u_MainDepth");
                texelSizeLocs[i]      = GL20.glGetUniformLocation(programs[i], "u_TexelSize");
                outlineWidthLocs[i]   = GL20.glGetUniformLocation(programs[i], "u_OutlineWidth");
                fillOpacityLocs[i]    = GL20.glGetUniformLocation(programs[i], "u_FillOpacity");
                outlineOpacityLocs[i] = GL20.glGetUniformLocation(programs[i], "u_OutlineOpacity");
                fillEnabledLocs[i]    = GL20.glGetUniformLocation(programs[i], "u_FillEnabled");
                outlineEnabledLocs[i] = GL20.glGetUniformLocation(programs[i], "u_OutlineEnabled");
                timeLocs[i]           = GL20.glGetUniformLocation(programs[i], "u_Time");
                scaleLocs[i]          = GL20.glGetUniformLocation(programs[i], "u_Scale");
                contrastLocs[i]       = GL20.glGetUniformLocation(programs[i], "u_Contrast");
                speedLocs[i]          = GL20.glGetUniformLocation(programs[i], "u_Speed");
                resolutionLocs[i]     = GL20.glGetUniformLocation(programs[i], "u_Resolution");
                grayscaleLocs[i]      = GL20.glGetUniformLocation(programs[i], "u_Grayscale");
            }

            glowProgram = BlockOutlineShader.createProgram(
                    EntityShaderSources.COMPOSITE_VERT,
                    EntityShaderSources.GLOW_FRAG);
            glowTextureLoc  = GL20.glGetUniformLocation(glowProgram, "u_Texture");
            glowMainDepthLoc= GL20.glGetUniformLocation(glowProgram, "u_MainDepth");
            glowTexelSizeLoc= GL20.glGetUniformLocation(glowProgram, "u_TexelSize");
            glowWidthLoc    = GL20.glGetUniformLocation(glowProgram, "u_GlowWidth");
            glowOpacityLoc  = GL20.glGetUniformLocation(glowProgram, "u_GlowOpacity");
            glowFalloffLoc  = GL20.glGetUniformLocation(glowProgram, "u_GlowFalloff");
            glowModeLoc     = GL20.glGetUniformLocation(glowProgram, "u_GlowMode");
            glowInwardLoc   = GL20.glGetUniformLocation(glowProgram, "u_GlowInward");
            glowSmoothLoc   = GL20.glGetUniformLocation(glowProgram, "u_GlowSmooth");
            glowAdditiveLoc = GL20.glGetUniformLocation(glowProgram, "u_GlowAdditive");
            glowDirCountLoc = GL20.glGetUniformLocation(glowProgram, "u_GlowDirCount");
            glowStepCountLoc= GL20.glGetUniformLocation(glowProgram, "u_GlowStepCount");
            glowThresholdLoc= GL20.glGetUniformLocation(glowProgram, "u_GlowThreshold");
            glowTimeLoc     = GL20.glGetUniformLocation(glowProgram, "u_Time");

            // Gradient extra uniforms
            gradientColorALoc      = GL20.glGetUniformLocation(programs[MODE_GRADIENT], "u_GradientColorA");
            gradientColorBLoc      = GL20.glGetUniformLocation(programs[MODE_GRADIENT], "u_GradientColorB");
            gradientStepsLoc       = GL20.glGetUniformLocation(programs[MODE_GRADIENT], "u_GradientSteps");
            gradientAngleLoc       = GL20.glGetUniformLocation(programs[MODE_GRADIENT], "u_GradientAngle");
            gradientWavelengthLoc  = GL20.glGetUniformLocation(programs[MODE_GRADIENT], "u_GradientWavelength");

                copyProgram = BlockOutlineShader.createProgram(
                    EntityShaderSources.COMPOSITE_VERT,
                    COPY_FRAG);
                copyTextureLoc = GL20.glGetUniformLocation(copyProgram, "u_Texture");

            vao = GL30.glGenVertexArrays();
            compositeFbo = GL30.glGenFramebuffers();

            initialized = true;
            initializationFailed = false;
        } catch (Exception e) {
            initializationFailed = true;
            System.err.println("[Hackware] Failed to initialize EntityShader: " + e.getMessage());
            e.printStackTrace();
            cleanup();
        }
    }

    public boolean isReady() {
        return initialized && vao != 0 && compositeFbo != 0 && glowProgram != 0 && copyProgram != 0;
    }

    // ═══════════════════════════════════════════════════════════
    //  Render-target helpers
    // ═══════════════════════════════════════════════════════════

    private int getChannelFbo(Channel ch) {
        GlDevice device = (GlDevice) RenderSystem.getDevice();
        GlTextureView colorView = (GlTextureView) ch.target.getColorTextureView();
        return colorView.getFbo(device.directStateAccess(),
                ch.target.getDepthTextureView().texture());
    }

    private int getChannelColorTextureId(Channel ch) {
        return ((GlTexture) ch.target.getColorTexture()).glId();
    }

    private int getEffectFbo(Channel ch) {
        GlDevice device = (GlDevice) RenderSystem.getDevice();
        GlTextureView colorView = (GlTextureView) ch.effectTarget.getColorTextureView();
        return colorView.getFbo(device.directStateAccess(),
                ch.effectTarget.getDepthTextureView().texture());
    }

    private int getEffectColorTextureId(Channel ch) {
        return ((GlTexture) ch.effectTarget.getColorTexture()).glId();
    }

    private void configureTargetSampling(TextureTarget target) {
        if (target == null) return;

        int prevActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);

        try {
            int colorTexId = ((GlTexture) target.getColorTexture()).glId();
            GlStateManager._bindTexture(colorTexId);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);

            int depthTexId = ((GlTextureView) target.getDepthTextureView()).texture().glId();
            GlStateManager._bindTexture(depthTexId);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        } finally {
            GlStateManager._bindTexture(prevTex);
            GlStateManager._activeTexture(prevActiveTexture);
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Frame lifecycle
    // ═══════════════════════════════════════════════════════════

    /**
     * Clears a channel's offscreen FBO at the start of the frame.
     * Must be called before any entity silhouette rendering for that channel.
     */
    public void beginFrame(ChannelId channelId) {
        if (!isReady()) return;

        // Resize all channels if window changed
        Minecraft mc = Minecraft.getInstance();
        int w = mc.getWindow().getWidth();
        int h = mc.getWindow().getHeight();
        if ((w != fbWidth || h != fbHeight) && w > 0 && h > 0) {
            fbWidth = w;
            fbHeight = h;
            for (Channel c : channels) {
                c.target.resize(w, h);
                configureTargetSampling(c.target);
                c.effectTarget.resize(w, h);
                configureTargetSampling(c.effectTarget);
            }
        }

        Channel ch = channels[channelId.ordinal()];
        ch.hasDeferredComposite = false;

        // Clear the channel's FBO
        int fbo = getChannelFbo(ch);
        int prevFboRead = GlStateManager.getFrameBuffer(36008);
        int prevFboWrite = GlStateManager.getFrameBuffer(36009);
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        GlStateManager._colorMask(true, true, true, true);
        GlStateManager._depthMask(true);
        GL11.glClearColor(0f, 0f, 0f, 0f);
        GlStateManager._clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GlStateManager._glBindFramebuffer(36008, prevFboRead);
        GlStateManager._glBindFramebuffer(36009, prevFboWrite);
    }

    /**
     * Redirects MC's rendering pipeline to a channel's offscreen FBO.
     * Call {@link #unbindFbo(ChannelId)} when done rendering silhouettes.
     */
    public void bindFbo(ChannelId channelId) {
        if (!isReady()) return;
        Channel ch = channels[channelId.ordinal()];

        ch.savedFboRead = GlStateManager.getFrameBuffer(36008);
        ch.savedFboWrite = GlStateManager.getFrameBuffer(36009);
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, ch.savedViewport);

        // MC pipeline override — intercepts RenderType.draw()
        RenderSystem.outputColorTextureOverride = ch.target.getColorTextureView();
        RenderSystem.outputDepthTextureOverride = ch.target.getDepthTextureView();

        // Raw GL bind for any manual draw calls
        int fbo = getChannelFbo(ch);
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        GlStateManager._viewport(0, 0, fbWidth, fbHeight);
    }

    /** Clears the pipeline override and restores the previous FBO/viewport. */
    public void unbindFbo(ChannelId channelId) {
        if (!isReady()) return;
        Channel ch = channels[channelId.ordinal()];

        RenderSystem.outputColorTextureOverride = null;
        RenderSystem.outputDepthTextureOverride = null;

        GlStateManager._glBindFramebuffer(36008, ch.savedFboRead);
        GlStateManager._glBindFramebuffer(36009, ch.savedFboWrite);
        GlStateManager._viewport(ch.savedViewport[0], ch.savedViewport[1],
                ch.savedViewport[2], ch.savedViewport[3]);
    }

    /**
     * Stores composite parameters for deferred compositing of a specific channel.
     */
    public void requestComposite(ChannelId channelId,
                                  float outlineWidth, float fillOpacity, float outlineOpacity,
                                  boolean fillEnabled, boolean outlineEnabled,
                                  int mode, double contrast, double scale, double speed,
                                  boolean grayscale,
                                  boolean glowEnabled, float glowWidth, float glowOpacity,
                                  float glowFalloff, int glowMode, float glowInward,
                                  boolean glowSmooth,
                                  boolean glowAdditive, int glowDirCount, int glowStepCount,
                                  float glowThreshold) {
        if (!isReady()) return;

        Channel ch = channels[channelId.ordinal()];
        ch.outlineWidth = outlineWidth;
        ch.fillOpacity = fillOpacity;
        ch.outlineOpacity = outlineOpacity;
        ch.fillEnabled = fillEnabled;
        ch.outlineEnabled = outlineEnabled;
        ch.glowEnabled = glowEnabled;
        ch.glowWidth = glowWidth;
        ch.glowOpacity = glowOpacity;
        ch.glowFalloff = glowFalloff;
        ch.glowMode = glowMode;
        ch.glowInward = glowInward;
        ch.glowSmooth = glowSmooth;
        ch.glowAdditive = glowAdditive;
        ch.glowDirCount = glowDirCount;
        ch.glowStepCount = glowStepCount;
        ch.glowThreshold = glowThreshold;
        ch.mode = mode;
        ch.contrast = contrast;
        ch.scale = scale;
        ch.speed = speed;
        ch.grayscale = grayscale;
        ch.hasDeferredComposite = true;
    }

    // ═══════════════════════════════════════════════════════════
    //  Composite (Phase 2) — after hand rendering
    // ═══════════════════════════════════════════════════════════

    /**
     * Composites all channels with pending deferred state onto MC's main
     * render target.  Called after hand rendering so held items appear on top.
     *
     * <p>Uses a colour-only {@code compositeFbo} to avoid the depth-texture
     * feedback loop that crashes AMD GPUs.</p>
     */
    public void compositeDeferred() {
        if (!isReady()) return;

        boolean anyPending = false;
        for (Channel ch : channels) {
            if (ch.hasDeferredComposite) { anyPending = true; break; }
        }
        if (!anyPending) return;

        Minecraft mc = Minecraft.getInstance();

        try (MemoryStack stack = MemoryStack.stackPush()) {
            // ── Save GL state ──
            int prevFboRead  = GlStateManager.getFrameBuffer(36008);
            int prevFboWrite = GlStateManager.getFrameBuffer(36009);
            int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            int prevVao     = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);

            int prevActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            int prevTexUnit0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            int prevSampler0 = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);
            GlStateManager._activeTexture(GL13.GL_TEXTURE1);
            int prevTexUnit1 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            int prevSampler1 = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);
            GlStateManager._activeTexture(prevActiveTexture);

            boolean prevBlend     = GL11.glIsEnabled(GL11.GL_BLEND);
            boolean prevDepthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
            boolean prevScissor   = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);

            int prevSrcRgb   = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
            int prevDstRgb   = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
            int prevSrcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
            int prevDstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);

            ByteBuffer cmBuf = stack.malloc(4);
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, cmBuf);
            boolean prevCmR = cmBuf.get(0) != 0, prevCmG = cmBuf.get(1) != 0;
            boolean prevCmB = cmBuf.get(2) != 0, prevCmA = cmBuf.get(3) != 0;

            int[] prevViewport = new int[4];
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, prevViewport);

            try {
                // ── Resolve MC's main target textures ──
                RenderTarget mainTarget = mc.getMainRenderTarget();
                int mainColorTexId = ((GlTexture) mainTarget.getColorTexture()).glId();
                int mainDepthTexId = ((GlTextureView) mainTarget.getDepthTextureView())
                        .texture().glId();

                // ── Bind colour-only composite FBO (AMD-safe: no depth attachment) ──
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, compositeFbo);
                GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                        GL11.GL_TEXTURE_2D, mainColorTexId, 0);
                GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT,
                        GL11.GL_TEXTURE_2D, 0, 0);

                GlStateManager._viewport(prevViewport[0], prevViewport[1],
                        prevViewport[2], prevViewport[3]);
                GlStateManager._disableDepthTest();
                GlStateManager._disableScissorTest();
                GlStateManager._colorMask(true, true, true, true);
                GlStateManager._enableBlend();
                GlStateManager._blendFuncSeparate(
                        GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                        GL11.GL_ONE,       GL11.GL_ONE_MINUS_SRC_ALPHA);

                // Bind main depth texture to unit 1 (shared across channel composites)
                GlStateManager._activeTexture(GL13.GL_TEXTURE1);
                GlStateManager._bindTexture(mainDepthTexId);
                int prevCompareMode = GL11.glGetTexParameteri(
                        GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D,
                        GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
                GL33.glBindSampler(1, 0);

                // ── Composite each pending channel ──
                for (Channel ch : channels) {
                    if (!ch.hasDeferredComposite) continue;
                    ch.hasDeferredComposite = false;

                    int m = ch.mode;

                    // First render the selected shader mode into a colour-only
                    // intermediate texture. Glow samples this finished shader
                    // result, so animated/custom shader colours extend into the glow.
                    GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, getEffectFbo(ch));
                    GL11.glClearColor(0f, 0f, 0f, 0f);
                    GlStateManager._clear(GL11.GL_COLOR_BUFFER_BIT);
                    GlStateManager._disableBlend();

                    GL20.glUseProgram(programs[m]);

                    // Bind channel silhouette texture to unit 0
                    GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                    GlStateManager._bindTexture(getChannelColorTextureId(ch));
                    GL33.glBindSampler(0, 0);

                    // Set uniforms for this channel
                    setUniforms(m, ch, mc);

                    // Draw fullscreen triangle
                    GL30.glBindVertexArray(vao);
                    GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

                    // Then composite the finished shader texture onto main.
                    GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, compositeFbo);
                    GlStateManager._enableBlend();
                    GlStateManager._blendFuncSeparate(
                            GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                            GL11.GL_ONE,       GL11.GL_ONE_MINUS_SRC_ALPHA);

                    GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                    GlStateManager._bindTexture(getEffectColorTextureId(ch));
                    GL33.glBindSampler(0, 0);

                    GL20.glUseProgram(copyProgram);
                    GL20.glUniform1i(copyTextureLoc, 0);

                    GL30.glBindVertexArray(vao);
                    GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

                    if (ch.glowEnabled && ch.glowWidth > 0.0f && ch.glowOpacity > 0.0f) {
                        GlStateManager._blendFuncSeparate(
                                GL11.GL_SRC_ALPHA, GL11.GL_ONE,
                                GL11.GL_ONE,       GL11.GL_ONE_MINUS_SRC_ALPHA);

                        GL20.glUseProgram(glowProgram);
                        setGlowUniforms(ch);

                        GL30.glBindVertexArray(vao);
                        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

                        GlStateManager._blendFuncSeparate(
                                GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                                GL11.GL_ONE,       GL11.GL_ONE_MINUS_SRC_ALPHA);
                    }
                }

                // Restore depth texture compare mode and samplers
                GlStateManager._activeTexture(GL13.GL_TEXTURE1);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D,
                        GL14.GL_TEXTURE_COMPARE_MODE, prevCompareMode);
                GL33.glBindSampler(1, prevSampler1);
                GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                GL33.glBindSampler(0, prevSampler0);

            } finally {
                // ── Restore ALL state ──
                GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                GlStateManager._bindTexture(prevTexUnit0);
                GlStateManager._activeTexture(GL13.GL_TEXTURE1);
                GlStateManager._bindTexture(prevTexUnit1);
                GlStateManager._activeTexture(prevActiveTexture);

                GL30.glBindVertexArray(prevVao);
                GL20.glUseProgram(prevProgram);

                GlStateManager._glBindFramebuffer(36008, prevFboRead);
                GlStateManager._glBindFramebuffer(36009, prevFboWrite);
                GlStateManager._viewport(prevViewport[0], prevViewport[1],
                        prevViewport[2], prevViewport[3]);
                GlStateManager._colorMask(prevCmR, prevCmG, prevCmB, prevCmA);

                GlStateManager._blendFuncSeparate(prevSrcRgb, prevDstRgb,
                        prevSrcAlpha, prevDstAlpha);

                if (prevScissor)   GlStateManager._enableScissorTest();
                else               GlStateManager._disableScissorTest();
                if (prevDepthTest) GlStateManager._enableDepthTest();
                else               GlStateManager._disableDepthTest();
                if (prevBlend)     GlStateManager._enableBlend();
                else               GlStateManager._disableBlend();
            }
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Uniform helpers
    // ═══════════════════════════════════════════════════════════

    private void setUniforms(int mode, Channel ch, Minecraft mc) {
        GL20.glUniform1i(textureLocs[mode], 0);
        GL20.glUniform1i(mainDepthLocs[mode], 1);
        GL20.glUniform2f(texelSizeLocs[mode], 1.0f / fbWidth, 1.0f / fbHeight);
        GL20.glUniform1f(outlineWidthLocs[mode], ch.outlineWidth);
        GL20.glUniform1f(fillOpacityLocs[mode], ch.fillOpacity);
        GL20.glUniform1f(outlineOpacityLocs[mode], ch.outlineOpacity);
        GL20.glUniform1i(fillEnabledLocs[mode], ch.fillEnabled ? 1 : 0);
        GL20.glUniform1i(outlineEnabledLocs[mode], ch.outlineEnabled ? 1 : 0);

        if (mode > 0) { // animated modes have extra uniforms
            float time = (float)(System.nanoTime() / 1_000_000_000.0);
            GL20.glUniform1f(timeLocs[mode], time);
            GL20.glUniform1f(scaleLocs[mode], (float) ch.scale);
            GL20.glUniform1f(contrastLocs[mode], (float) ch.contrast);
            GL20.glUniform1f(speedLocs[mode], (float) ch.speed);
            GL20.glUniform2f(resolutionLocs[mode],
                    mc.getWindow().getGuiScaledWidth(),
                    mc.getWindow().getGuiScaledHeight());
            if (grayscaleLocs[mode] >= 0) {
                GL20.glUniform1i(grayscaleLocs[mode], ch.grayscale ? 1 : 0);
            }
        }

        if (mode == MODE_GRADIENT) {
            me.hackware.client.systems.modules.categories.render.Shaders s =
                    me.hackware.client.systems.modules.categories.render.Shaders.get();
            if (s != null) {
                int colorA = s.getGradientColorA();
                int colorB = s.getGradientColorB();
                GL20.glUniform3f(gradientColorALoc,
                        ((colorA >> 16) & 0xFF) / 255.0f,
                        ((colorA >> 8)  & 0xFF) / 255.0f,
                        ( colorA        & 0xFF) / 255.0f);
                GL20.glUniform3f(gradientColorBLoc,
                        ((colorB >> 16) & 0xFF) / 255.0f,
                        ((colorB >> 8)  & 0xFF) / 255.0f,
                        ( colorB        & 0xFF) / 255.0f);
                GL20.glUniform1f(gradientStepsLoc, (float) s.getGradientSteps());
                GL20.glUniform1f(gradientAngleLoc, (float) s.getGradientAngle());
                GL20.glUniform1f(gradientWavelengthLoc, (float) s.getGradientWavelength());
            }
        }
    }

    private void setGlowUniforms(Channel ch) {
        GL20.glUniform1i(glowTextureLoc, 0);
        GL20.glUniform1i(glowMainDepthLoc, 1);
        GL20.glUniform2f(glowTexelSizeLoc, 1.0f / fbWidth, 1.0f / fbHeight);
        GL20.glUniform1f(glowWidthLoc, ch.glowWidth);
        GL20.glUniform1f(glowOpacityLoc, ch.glowOpacity);
        GL20.glUniform1f(glowFalloffLoc, ch.glowFalloff);
        if (glowModeLoc >= 0)   GL20.glUniform1i(glowModeLoc, ch.glowMode);
        if (glowInwardLoc >= 0) GL20.glUniform1f(glowInwardLoc, ch.glowInward);
        if (glowSmoothLoc >= 0) GL20.glUniform1i(glowSmoothLoc, ch.glowSmooth ? 1 : 0);
        if (glowAdditiveLoc >= 0) GL20.glUniform1i(glowAdditiveLoc, ch.glowAdditive ? 1 : 0);
        if (glowDirCountLoc >= 0) GL20.glUniform1i(glowDirCountLoc, ch.glowDirCount);
        if (glowStepCountLoc >= 0) GL20.glUniform1i(glowStepCountLoc, ch.glowStepCount);
        if (glowThresholdLoc >= 0) GL20.glUniform1f(glowThresholdLoc, ch.glowThreshold);
        if (glowTimeLoc >= 0)   GL20.glUniform1f(glowTimeLoc, (float)(System.nanoTime() / 1_000_000_000.0));
    }

    // ═══════════════════════════════════════════════════════════
    //  Cleanup
    // ═══════════════════════════════════════════════════════════

    public void cleanup() {
        for (int i = 0; i < MODE_COUNT; i++) {
            if (programs[i] != 0) { GL20.glDeleteProgram(programs[i]); programs[i] = 0; }
        }
        if (glowProgram != 0) { GL20.glDeleteProgram(glowProgram); glowProgram = 0; }
        if (copyProgram != 0) { GL20.glDeleteProgram(copyProgram); copyProgram = 0; }
        if (vao != 0)          { GL30.glDeleteVertexArrays(vao);     vao = 0; }
        if (compositeFbo != 0) { GL30.glDeleteFramebuffers(compositeFbo); compositeFbo = 0; }
        for (Channel ch : channels) {
            if (ch.target != null) { ch.target.destroyBuffers(); ch.target = null; }
            if (ch.effectTarget != null) { ch.effectTarget.destroyBuffers(); ch.effectTarget = null; }
        }
        initialized = false;
    }
}
