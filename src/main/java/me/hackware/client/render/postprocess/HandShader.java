package me.hackware.client.render.postprocess;

import com.mojang.blaze3d.opengl.GlDevice;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.opengl.GlTextureView;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import me.hackware.client.systems.modules.categories.render.Shaders;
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
 * Post-process hand shader.  Captures hand silhouettes into an offscreen
 * FBO via {@code renderItemInHand} re-invocation with pipeline overrides,
 * then composites a fill / outline effect onto MC's main framebuffer.
 *
 * <p>Uses the <b>same FBO capture pattern</b> as {@link EntityShader}:
 * {@link #beginFrame()} clears the offscreen target,
 * {@link #bindFbo()} redirects MC's pipeline (outputColorTextureOverride
 * + outputDepthTextureOverride + raw GL bind), and
 * {@link #unbindFbo()} restores the original FBO state.</p>
 *
 * <p>The capture is triggered by a HEAD injection in {@code renderItemInHand}
 * (GameRendererMixin) with a recursion guard.  Compositing happens AFTER
 * the normal {@code renderItemInHand} returns, at the same injection
 * point where {@link BlockOutlineShader} and {@link EntityShader}
 * already work with Iris.</p>
 */
public class HandShader {

    private static final HandShader INSTANCE = new HandShader();
    public static HandShader get() { return INSTANCE; }

    // ?????? GL resources ?????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????

    private TextureTarget handTarget;
    private TextureTarget effectTarget;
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

    // Per-mode programs and uniform locations (indexed by Shaders.Mode ordinal)
    private static final int MODE_COUNT = 33;
    private final int[] programs           = new int[MODE_COUNT];
    private final int[] textureLocs        = new int[MODE_COUNT];
    private final int[] texelSizeLocs      = new int[MODE_COUNT];
    private final int[] outlineWidthLocs   = new int[MODE_COUNT];
    private final int[] fillOpacityLocs    = new int[MODE_COUNT];
    private final int[] outlineOpacityLocs = new int[MODE_COUNT];
    private final int[] colorLocs          = new int[MODE_COUNT];
    private final int[] fillEnabledLocs    = new int[MODE_COUNT];
    private final int[] outlineEnabledLocs = new int[MODE_COUNT];
    private final int[] timeLocs           = new int[MODE_COUNT];
    private final int[] scaleLocs          = new int[MODE_COUNT];
    private final int[] contrastLocs       = new int[MODE_COUNT];
    private final int[] speedLocs          = new int[MODE_COUNT];
    private final int[] resolutionLocs     = new int[MODE_COUNT];
    private final int[] grayscaleLocs      = new int[MODE_COUNT];

    private int vao;

    private int glowProgram;
    private int glowTextureLoc, glowTexelSizeLoc, glowWidthLoc;
    private int glowOpacityLoc, glowFalloffLoc, glowColorLoc;
    private int glowModeLoc, glowInwardLoc, glowTimeLoc, glowSmoothLoc;
    private int glowAdditiveLoc, glowDirCountLoc, glowStepCountLoc, glowThresholdLoc;
    private int copyProgram, copyTextureLoc;

    private boolean initialized;
    private boolean initializationFailed;
    private int fbWidth, fbHeight;

    // Deferred composite state
    private boolean hasDeferredComposite;
    private float deferredOutlineWidth;
    private float deferredFillOpacity;
    private float deferredOutlineOpacity;
    private boolean deferredFillEnabled;
    private boolean deferredOutlineEnabled;
    private boolean deferredGlowEnabled;
    private float deferredGlowWidth;
    private float deferredGlowOpacity;
    private float deferredGlowFalloff;
    private int deferredGlowMode;
    private float deferredGlowInward;
    private boolean deferredGlowSmooth;
    private boolean deferredGlowAdditive;
    private int deferredGlowDirCount, deferredGlowStepCount;
    private float deferredGlowThreshold;
    private int deferredMode;
    private int deferredColorRGB;
    private boolean deferredGrayscale;

    // FBO bind/unbind state
    private int savedFboRead, savedFboWrite;
    private final int[] savedViewport = new int[4];

    private HandShader() {}

    // ?????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????
    //  Initialization
    // ?????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????

    public void ensureInitialized() {
        if (initialized || initializationFailed) return;

        Minecraft mc = Minecraft.getInstance();
        fbWidth  = mc.getWindow().getWidth();
        fbHeight = mc.getWindow().getHeight();
        if (fbWidth <= 0 || fbHeight <= 0) return;

        try {
            handTarget = new TextureTarget("hackware_hand_shader", fbWidth, fbHeight, true);
            effectTarget = new TextureTarget("hackware_hand_shader_effect", fbWidth, fbHeight, true);
            configureTargetSampling(handTarget);
            configureTargetSampling(effectTarget);

            // Compile per-mode programs (indexed 0..MODE_COUNT-1 matching Mode ordinal)
            String[] fragSources = {
                HandShaderSources.DEFAULT_FRAG,
                HandShaderSources.MARBLE_FRAG,
                HandShaderSources.GALAXY_FRAG,
                HandShaderSources.WHIRL_FRAG,
                HandShaderSources.TRIPPY_FRAG,
                HandShaderSources.FLOW_FRAG,
                HandShaderSources.SQUARES_FRAG,
                HandShaderSources.PIXEL_RAIN_FRAG,
                HandShaderSources.ZEBRA_FRAG,
                HandShaderSources.HIVE_FRAG,
                HandShaderSources.BLOCKS_FRAG,
                HandShaderSources.VORONOI_FRAG,
                HandShaderSources.STARS_FRAG,
                HandShaderSources.FIREWORKS_FRAG,
                HandShaderSources.SMOKE_FRAG,
                HandShaderSources.TRUCHET_FRAG,
                HandShaderSources.PLASMA_FRAG,
                HandShaderSources.WAVES_FRAG,
                HandShaderSources.VEINS_FRAG,
                HandShaderSources.WATER_FRAG,
                HandShaderSources.MARBLE2_FRAG,
                HandShaderSources.SMOKE2_FRAG,
                HandShaderSources.BALATRO_FRAG,
                HandShaderSources.FIBER_FRAG,
                HandShaderSources.PHANTOM_FRAG,
                HandShaderSources.RAYMARCH_FRAG,
                HandShaderSources.SIGMOIDS_FRAG,
                HandShaderSources.CONTOUR_FRAG,
                HandShaderSources.VORONOI2_FRAG,
                HandShaderSources.WEIRD_FRAG,
                HandShaderSources.WARP_FRAG,
                HandShaderSources.TILING_FRAG,
                HandShaderSources.NEBULA_FRAG
            };

            for (int i = 0; i < MODE_COUNT; i++) {
                programs[i] = BlockOutlineShader.createProgram(
                        HandShaderSources.HAND_VERT, fragSources[i]);
                textureLocs[i]        = GL20.glGetUniformLocation(programs[i], "u_Texture");
                texelSizeLocs[i]      = GL20.glGetUniformLocation(programs[i], "u_TexelSize");
                outlineWidthLocs[i]   = GL20.glGetUniformLocation(programs[i], "u_OutlineWidth");
                fillOpacityLocs[i]    = GL20.glGetUniformLocation(programs[i], "u_FillOpacity");
                outlineOpacityLocs[i] = GL20.glGetUniformLocation(programs[i], "u_OutlineOpacity");
                colorLocs[i]          = GL20.glGetUniformLocation(programs[i], "u_Color");
                fillEnabledLocs[i]    = GL20.glGetUniformLocation(programs[i], "u_FillEnabled");
                outlineEnabledLocs[i] = GL20.glGetUniformLocation(programs[i], "u_OutlineEnabled");
                timeLocs[i]           = GL20.glGetUniformLocation(programs[i], "u_Time");
                scaleLocs[i]          = GL20.glGetUniformLocation(programs[i], "u_Scale");
                contrastLocs[i]       = GL20.glGetUniformLocation(programs[i], "u_Contrast");
                speedLocs[i]          = GL20.glGetUniformLocation(programs[i], "u_Speed");
                resolutionLocs[i]     = GL20.glGetUniformLocation(programs[i], "u_Resolution");
                grayscaleLocs[i]      = GL20.glGetUniformLocation(programs[i], "u_Grayscale");
            }

            glowProgram = BlockOutlineShader.createProgram(HandShaderSources.HAND_VERT, HandShaderSources.GLOW_FRAG);
            glowTextureLoc = GL20.glGetUniformLocation(glowProgram, "u_Texture");
            glowTexelSizeLoc = GL20.glGetUniformLocation(glowProgram, "u_TexelSize");
            glowWidthLoc = GL20.glGetUniformLocation(glowProgram, "u_GlowWidth");
            glowOpacityLoc = GL20.glGetUniformLocation(glowProgram, "u_GlowOpacity");
            glowFalloffLoc = GL20.glGetUniformLocation(glowProgram, "u_GlowFalloff");
            glowColorLoc = GL20.glGetUniformLocation(glowProgram, "u_Color");
            glowModeLoc = GL20.glGetUniformLocation(glowProgram, "u_GlowMode");
            glowInwardLoc = GL20.glGetUniformLocation(glowProgram, "u_GlowInward");
            glowSmoothLoc = GL20.glGetUniformLocation(glowProgram, "u_GlowSmooth");
            glowAdditiveLoc  = GL20.glGetUniformLocation(glowProgram, "u_GlowAdditive");
            glowDirCountLoc  = GL20.glGetUniformLocation(glowProgram, "u_GlowDirCount");
            glowStepCountLoc = GL20.glGetUniformLocation(glowProgram, "u_GlowStepCount");
            glowThresholdLoc = GL20.glGetUniformLocation(glowProgram, "u_GlowThreshold");
            glowTimeLoc = GL20.glGetUniformLocation(glowProgram, "u_Time");

            copyProgram = BlockOutlineShader.createProgram(HandShaderSources.HAND_VERT, COPY_FRAG);
            copyTextureLoc = GL20.glGetUniformLocation(copyProgram, "u_Texture");

            vao = GL30.glGenVertexArrays();

            initialized = true;
            initializationFailed = false;
        } catch (Exception e) {
            initializationFailed = true;
            System.err.println("[Hackware] Failed to initialize HandShader: " + e.getMessage());
            e.printStackTrace();
            cleanup();
        }
    }

    public boolean isReady() {
        return initialized && handTarget != null && effectTarget != null
                && vao != 0 && programs[0] != 0 && glowProgram != 0 && copyProgram != 0;
    }

    // ?????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????
    //  Render-target helpers
    // ?????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????

    private int getHandFbo() {
        GlDevice device = (GlDevice) RenderSystem.getDevice();
        GlTextureView colorView = (GlTextureView) handTarget.getColorTextureView();
        return colorView.getFbo(device.directStateAccess(),
                handTarget.getDepthTextureView().texture());
    }

    private int getHandColorTextureId() {
        return ((GlTexture) handTarget.getColorTexture()).glId();
    }

    private int getEffectFbo() {
        GlDevice device = (GlDevice) RenderSystem.getDevice();
        GlTextureView colorView = (GlTextureView) effectTarget.getColorTextureView();
        return colorView.getFbo(device.directStateAccess(),
                effectTarget.getDepthTextureView().texture());
    }

    private int getEffectColorTextureId() {
        return ((GlTexture) effectTarget.getColorTexture()).glId();
    }

    private void configureTargetSampling(TextureTarget target) {
        if (target == null) return;

        int prevActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);

        try {
            GlStateManager._bindTexture(((GlTexture) target.getColorTexture()).glId());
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

    // ?????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????
    //  Frame lifecycle
    // ?????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????

    /**
     * Clears the offscreen FBO at the start of the frame.
     * Must be called before the hand silhouette capture.
     */
    public void beginFrame() {
        if (!isReady()) return;

        // Resize if window changed
        Minecraft mc = Minecraft.getInstance();
        int w = mc.getWindow().getWidth();
        int h = mc.getWindow().getHeight();
        if ((w != fbWidth || h != fbHeight) && w > 0 && h > 0) {
            fbWidth = w;
            fbHeight = h;
            handTarget.resize(w, h);
            effectTarget.resize(w, h);
            configureTargetSampling(handTarget);
            configureTargetSampling(effectTarget);
        }

        hasDeferredComposite = false;

        // Clear the FBO
        int fbo = getHandFbo();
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
     * Redirects MC's rendering pipeline to the offscreen FBO.
     * Call {@link #unbindFbo()} when done rendering hand silhouettes.
     */
    public void bindFbo() {
        if (!isReady()) return;

        savedFboRead = GlStateManager.getFrameBuffer(36008);
        savedFboWrite = GlStateManager.getFrameBuffer(36009);
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, savedViewport);

        // MC pipeline override ??? intercepts RenderType.draw()
        RenderSystem.outputColorTextureOverride = handTarget.getColorTextureView();
        RenderSystem.outputDepthTextureOverride = handTarget.getDepthTextureView();

        // Raw GL bind for any manual draw calls
        int fbo = getHandFbo();
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        GlStateManager._viewport(0, 0, fbWidth, fbHeight);
    }

    /** Clears the pipeline override and restores the previous FBO/viewport. */
    public void unbindFbo() {
        if (!isReady()) return;

        RenderSystem.outputColorTextureOverride = null;
        RenderSystem.outputDepthTextureOverride = null;

        GlStateManager._glBindFramebuffer(36008, savedFboRead);
        GlStateManager._glBindFramebuffer(36009, savedFboWrite);
        GlStateManager._viewport(savedViewport[0], savedViewport[1],
                savedViewport[2], savedViewport[3]);
    }

    /**
     * Stores composite parameters for deferred compositing.
     * Called after hand silhouettes have been rendered into the FBO.
     */
    public void requestComposite(float outlineWidth, float fillOpacity, float outlineOpacity,
                                  boolean fillEnabled, boolean outlineEnabled,
                                  int mode, double contrast, double scale, double speed,
                                  int colorRGB, boolean grayscale, boolean glowEnabled,
                                  float glowWidth, float glowOpacity,
                                  float glowFalloff, int glowMode, float glowInward,
                                  boolean glowSmooth,
                                  boolean glowAdditive, int glowDirCount, int glowStepCount,
                                  float glowThreshold) {
        if (!isReady()) return;

        deferredOutlineWidth = outlineWidth;
        deferredFillOpacity = fillOpacity;
        deferredOutlineOpacity = outlineOpacity;
        deferredFillEnabled = fillEnabled;
        deferredOutlineEnabled = outlineEnabled;
        deferredGlowEnabled = glowEnabled;
        deferredGlowWidth = glowWidth;
        deferredGlowOpacity = glowOpacity;
        deferredGlowFalloff = glowFalloff;
        deferredGlowMode = glowMode;
        deferredGlowInward = glowInward;
        deferredGlowSmooth = glowSmooth;
        deferredGlowAdditive = glowAdditive;
        deferredGlowDirCount = glowDirCount;
        deferredGlowStepCount = glowStepCount;
        deferredGlowThreshold = glowThreshold;
        deferredMode = mode;
        deferredColorRGB = colorRGB;
        deferredGrayscale = grayscale;
        hasDeferredComposite = true;
    }

    // ?????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????
    //  Composite (Phase 2) ??? after hand rendering
    // ?????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????

    /**
     * Composites the hand silhouette FBO onto MC's main render target.
     * Called after {@code renderItemInHand} so that held items appear
     * on top of the world but our effect applies on them.
     *
     * <p>Reads the hand silhouette color texture from the offscreen FBO
     * (unit 0, detected via alpha &gt; 0) ??? no depth-buffer dependency.
     * Same composite pattern as {@link EntityShader#compositeDeferred()}.
     * </p>
     */
    public void compositeDeferred() {
        if (!isReady() || !hasDeferredComposite) return;
        hasDeferredComposite = false;

        Minecraft mc = Minecraft.getInstance();
        fbWidth  = mc.getWindow().getWidth();
        fbHeight = mc.getWindow().getHeight();
        if (fbWidth <= 0 || fbHeight <= 0) return;

        // Gather settings from deferred state
        int colorRGB = deferredColorRGB;
        float r = ((colorRGB >> 16) & 0xFF) / 255.0f;
        float g = ((colorRGB >>  8) & 0xFF) / 255.0f;
        float b = (colorRGB & 0xFF) / 255.0f;

        boolean fillEnabled    = deferredFillEnabled;
        boolean outlineEnabled = deferredOutlineEnabled;
        boolean glowEnabled    = deferredGlowEnabled;
        if (!fillEnabled && !outlineEnabled && !glowEnabled) return;

        float fillOpacity    = fillEnabled    ? deferredFillOpacity : 0.0f;
        float outlineWidth   = outlineEnabled ? deferredOutlineWidth : 0.0f;
        float outlineOpacity = outlineEnabled ? deferredOutlineOpacity : 0.0f;
        float glowWidth      = glowEnabled    ? deferredGlowWidth : 0.0f;
        float glowOpacity    = glowEnabled    ? deferredGlowOpacity : 0.0f;
        float glowFalloff    = glowEnabled    ? deferredGlowFalloff : 1.0f;

        int modeOrdinal = deferredMode;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            // ?????? Save GL state ??????
            int prevFboRead  = GlStateManager.getFrameBuffer(36008);
            int prevFboWrite = GlStateManager.getFrameBuffer(36009);

            int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            int prevVao     = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);

            int prevActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            int prevTexUnit0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            GlStateManager._activeTexture(GL13.GL_TEXTURE1);
            int prevTexUnit1 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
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
                // ?????? Resolve MC's main FBO ??????
                RenderTarget mainTarget = mc.getMainRenderTarget();
                GlDevice glDevice = (GlDevice) RenderSystem.getDevice();
                GlTextureView colorView = (GlTextureView) mainTarget.getColorTextureView();
                int mainFbo = colorView.getFbo(
                        glDevice.directStateAccess(),
                        mainTarget.getDepthTextureView().texture());

                // ?????? Render selected shader mode into an intermediate colour texture ??????
                GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, getEffectFbo());
                GL11.glClearColor(0f, 0f, 0f, 0f);
                GlStateManager._clear(GL11.GL_COLOR_BUFFER_BIT);
                GlStateManager._viewport(prevViewport[0], prevViewport[1],
                        prevViewport[2], prevViewport[3]);

                GlStateManager._disableDepthTest();
                GlStateManager._disableScissorTest();
                GlStateManager._colorMask(true, true, true, true);
                GlStateManager._disableBlend();
                GlStateManager._blendFuncSeparate(
                        GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                        GL11.GL_ONE,       GL11.GL_ONE_MINUS_SRC_ALPHA);

                int idx = (modeOrdinal >= 0 && modeOrdinal < MODE_COUNT) ? modeOrdinal : 0;
                GL20.glUseProgram(programs[idx]);

                // Bind hand silhouette texture to unit 0
                GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                GlStateManager._bindTexture(getHandColorTextureId());
                int prevSampler0 = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);
                GL33.glBindSampler(0, 0);

                // Set per-mode uniforms
                float txW = 1.0f / fbWidth, txH = 1.0f / fbHeight;
                int fillInt = fillEnabled ? 1 : 0;
                int outInt  = outlineEnabled ? 1 : 0;

                GL20.glUniform1i(textureLocs[idx], 0);
                GL20.glUniform2f(texelSizeLocs[idx], txW, txH);
                GL20.glUniform1f(outlineWidthLocs[idx], outlineWidth);
                GL20.glUniform1f(fillOpacityLocs[idx], fillOpacity);
                GL20.glUniform1f(outlineOpacityLocs[idx], outlineOpacity);
                GL20.glUniform3f(colorLocs[idx], r, g, b);
                GL20.glUniform1i(fillEnabledLocs[idx], fillInt);
                GL20.glUniform1i(outlineEnabledLocs[idx], outInt);
                if (idx != 0) setAnimatedUniforms(idx, mc);

                // ?????? Draw fullscreen triangle ??????
                GL30.glBindVertexArray(vao);
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

                // ?????? Copy finished shader output to MC's main FBO ??????
                GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, mainFbo);
                GlStateManager._enableBlend();
                GlStateManager._blendFuncSeparate(
                    GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                    GL11.GL_ONE,       GL11.GL_ONE_MINUS_SRC_ALPHA);

                GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                GlStateManager._bindTexture(getEffectColorTextureId());
                GL33.glBindSampler(0, 0);

                GL20.glUseProgram(copyProgram);
                GL20.glUniform1i(copyTextureLoc, 0);

                GL30.glBindVertexArray(vao);
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

                if (glowEnabled && glowWidth > 0.0f && glowOpacity > 0.0f) {
                    GlStateManager._blendFuncSeparate(
                        GL11.GL_SRC_ALPHA, GL11.GL_ONE,
                        GL11.GL_ONE,       GL11.GL_ONE_MINUS_SRC_ALPHA);

                    GL20.glUseProgram(glowProgram);
                    GL20.glUniform1i(glowTextureLoc, 0);
                    GL20.glUniform2f(glowTexelSizeLoc, txW, txH);
                    GL20.glUniform1f(glowWidthLoc, glowWidth);
                    GL20.glUniform1f(glowOpacityLoc, glowOpacity);
                    GL20.glUniform1f(glowFalloffLoc, glowFalloff);
                    if (glowColorLoc >= 0) GL20.glUniform3f(glowColorLoc, r, g, b);
                    if (glowModeLoc >= 0)   GL20.glUniform1i(glowModeLoc, deferredGlowMode);
                    if (glowInwardLoc >= 0) GL20.glUniform1f(glowInwardLoc, deferredGlowInward);
                    if (glowSmoothLoc >= 0) GL20.glUniform1i(glowSmoothLoc, deferredGlowSmooth ? 1 : 0);
                    if (glowAdditiveLoc >= 0)  GL20.glUniform1i(glowAdditiveLoc, deferredGlowAdditive ? 1 : 0);
                    if (glowDirCountLoc >= 0)  GL20.glUniform1i(glowDirCountLoc, deferredGlowDirCount);
                    if (glowStepCountLoc >= 0) GL20.glUniform1i(glowStepCountLoc, deferredGlowStepCount);
                    if (glowThresholdLoc >= 0) GL20.glUniform1f(glowThresholdLoc, deferredGlowThreshold);
                    if (glowTimeLoc >= 0)   GL20.glUniform1f(glowTimeLoc, (float)(System.nanoTime() / 1_000_000_000.0));

                    GL30.glBindVertexArray(vao);
                    GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

                    GlStateManager._blendFuncSeparate(
                        GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                        GL11.GL_ONE,       GL11.GL_ONE_MINUS_SRC_ALPHA);
                }

                // Restore sampler
                GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                GL33.glBindSampler(0, prevSampler0);

            } finally {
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

    // ?????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????
    //  Cleanup
    // ?????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????????

    private void setAnimatedUniforms(int idx, Minecraft mc) {
        if (idx <= 0 || idx >= MODE_COUNT) return;
        Shaders module = Shaders.get();
        float time    = (float)(System.nanoTime() / 1_000_000_000.0);
        float scale   = (float) module.getScale();
        float contrast= (float) module.getContrast();
        float speed   = (float) module.getTimeScale();
        float resW    = mc.getWindow().getGuiScaledWidth();
        float resH    = mc.getWindow().getGuiScaledHeight();
        GL20.glUniform1f(timeLocs[idx], time);
        GL20.glUniform1f(scaleLocs[idx], scale);
        GL20.glUniform1f(contrastLocs[idx], contrast);
        GL20.glUniform1f(speedLocs[idx], speed);
        GL20.glUniform2f(resolutionLocs[idx], resW, resH);
        if (grayscaleLocs[idx] >= 0) {
            GL20.glUniform1i(grayscaleLocs[idx], deferredGrayscale ? 1 : 0);
        }
    }

    public void cleanup() {
        if (handTarget != null) { handTarget.destroyBuffers(); handTarget = null; }
        if (effectTarget != null) { effectTarget.destroyBuffers(); effectTarget = null; }
        for (int i = 0; i < MODE_COUNT; i++) {
            if (programs[i] != 0) { GL20.glDeleteProgram(programs[i]); programs[i] = 0; }
        }
        if (glowProgram != 0) { GL20.glDeleteProgram(glowProgram); glowProgram = 0; }
        if (copyProgram != 0) { GL20.glDeleteProgram(copyProgram); copyProgram = 0; }
        if (vao != 0)         { GL30.glDeleteVertexArrays(vao); vao = 0; }
        initialized = false;
    }
}
