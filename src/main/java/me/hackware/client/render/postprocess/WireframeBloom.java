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

/**
 * Post-process bloom pipeline for ESP wireframe lines.
 *
 * <p>Flow per frame:</p>
 * <ol>
 *   <li>{@link #begin()} — clears the bloom FBO, redirects MC's pipeline output to it.</li>
 *   <li>ESP wireframe issues its line draws as usual; they land in our FBO instead of main.</li>
 *   <li>{@link #end()} — restores the previous FBO override.</li>
 *   <li>{@link #requestComposite} — caches the bloom parameters to apply later.</li>
 *   <li>{@link #compositeDeferred()} — runs after hand rendering: copies crisp FBO contents
 *       onto main (alpha-blend), then runs a radial-sample bloom shader additively over main.</li>
 * </ol>
 */
public final class WireframeBloom {

    private static final WireframeBloom INSTANCE = new WireframeBloom();
    public static WireframeBloom get() { return INSTANCE; }

    // ── GLSL ──────────────────────────────────────────────────

    private static final String COMPOSITE_VERT = """
            #version 330 core
            out vec2 v_TexCoord;
            void main() {
                v_TexCoord = vec2((gl_VertexID & 1) * 2.0, (gl_VertexID >> 1) * 2.0);
                gl_Position = vec4(v_TexCoord * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private static final String COPY_FRAG = """
            #version 330 core
            uniform sampler2D u_Texture;
            in vec2 v_TexCoord;
            out vec4 FragColor;
            void main() {
                vec4 c = texture(u_Texture, v_TexCoord);
                if (c.a <= 0.0) discard;
                FragColor = c;
            }
            """;

    // Radial-sample bloom: for every pixel, accumulate weighted contributions
    // from neighbour pixels within `u_Radius` along multiple directions, with
    // a gaussian-like falloff. Produces a soft additive halo around any
    // pixel that has alpha in the source texture.
    private static final String BLOOM_FRAG = """
            #version 330 core
            uniform sampler2D u_Texture;
            uniform vec2 u_TexelSize;
            uniform float u_Radius;
            uniform float u_Intensity;
            uniform float u_Falloff;
            in vec2 v_TexCoord;
            out vec4 FragColor;

            const float TAU = 6.28318530718;
            const int DIRS = 16;
            const int STEPS = 8;

            void main() {
                vec2 uvMin = u_TexelSize * 0.5;
                vec2 uvMax = vec2(1.0) - uvMin;
                vec2 uv = clamp(v_TexCoord, uvMin, uvMax);

                float radius = max(u_Radius, 0.001);
                vec3 accumColor = vec3(0.0);
                float accumWeight = 0.0;

                for (int s = 1; s <= STEPS; s++) {
                    float t = float(s) / float(STEPS);
                    float dist = radius * t;
                    // Gaussian-ish weight: exp(-falloff * t^2)
                    float w = exp(-u_Falloff * t * t);

                    for (int d = 0; d < DIRS; d++) {
                        float angle = TAU * float(d) / float(DIRS);
                        vec2 off = vec2(cos(angle), sin(angle)) * dist * u_TexelSize;
                        vec2 sampleUv = clamp(uv + off, uvMin, uvMax);
                        vec4 c = texture(u_Texture, sampleUv);
                        if (c.a <= 0.0) continue;
                        accumColor += c.rgb * c.a * w;
                        accumWeight += w;
                    }
                }

                if (accumWeight <= 0.0001) discard;

                vec3 col = accumColor / accumWeight;
                // Energy normalized by max possible weight so brighter neighbourhoods bloom stronger.
                float alpha = clamp(accumWeight / float(DIRS * STEPS), 0.0, 1.0);
                FragColor = vec4(col, alpha * u_Intensity);
            }
            """;

    // ── State ─────────────────────────────────────────────────

    private TextureTarget target;
    private int compositeFbo;
    private int vao;

    private int copyProgram, copyTextureLoc;
    private int bloomProgram;
    private int bloomTextureLoc, bloomTexelSizeLoc, bloomRadiusLoc, bloomIntensityLoc, bloomFalloffLoc;

    private int fbWidth, fbHeight;
    private boolean initialized, initializationFailed;

    private boolean bound;
    private int savedFboRead, savedFboWrite;
    private final int[] savedViewport = new int[4];

    private boolean hasDeferredComposite;
    private float pendingRadius, pendingIntensity, pendingFalloff;

    private WireframeBloom() {}

    // ── Init ──────────────────────────────────────────────────

    public void ensureInitialized() {
        if (initialized || initializationFailed) return;

        Minecraft mc = Minecraft.getInstance();
        fbWidth = mc.getWindow().getWidth();
        fbHeight = mc.getWindow().getHeight();
        if (fbWidth <= 0 || fbHeight <= 0) return;

        try {
            target = new TextureTarget("hackware_wireframe_bloom", fbWidth, fbHeight, true);
            configureTargetSampling(target);

            copyProgram = BlockOutlineShader.createProgram(COMPOSITE_VERT, COPY_FRAG);
            copyTextureLoc = GL20.glGetUniformLocation(copyProgram, "u_Texture");

            bloomProgram = BlockOutlineShader.createProgram(COMPOSITE_VERT, BLOOM_FRAG);
            bloomTextureLoc   = GL20.glGetUniformLocation(bloomProgram, "u_Texture");
            bloomTexelSizeLoc = GL20.glGetUniformLocation(bloomProgram, "u_TexelSize");
            bloomRadiusLoc    = GL20.glGetUniformLocation(bloomProgram, "u_Radius");
            bloomIntensityLoc = GL20.glGetUniformLocation(bloomProgram, "u_Intensity");
            bloomFalloffLoc   = GL20.glGetUniformLocation(bloomProgram, "u_Falloff");

            vao = GL30.glGenVertexArrays();
            compositeFbo = GL30.glGenFramebuffers();

            initialized = true;
        } catch (Exception e) {
            initializationFailed = true;
            System.err.println("[Hackware] Failed to init WireframeBloom: " + e.getMessage());
            e.printStackTrace();
        }
    }

    public boolean isReady() {
        return initialized && vao != 0 && compositeFbo != 0 && copyProgram != 0 && bloomProgram != 0;
    }

    private void configureTargetSampling(TextureTarget t) {
        if (t == null) return;
        int prevActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            int colorTexId = ((GlTexture) t.getColorTexture()).glId();
            GlStateManager._bindTexture(colorTexId);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        } finally {
            GlStateManager._bindTexture(prevTex);
            GlStateManager._activeTexture(prevActiveTexture);
        }
    }

    private int getFbo() {
        GlDevice device = (GlDevice) RenderSystem.getDevice();
        GlTextureView colorView = (GlTextureView) target.getColorTextureView();
        return colorView.getFbo(device.directStateAccess(), target.getDepthTextureView().texture());
    }

    private int getColorTextureId() {
        return ((GlTexture) target.getColorTexture()).glId();
    }

    // ── Capture phase (called from ESP wireframe pass) ──

    /** Clears the FBO and redirects MC pipeline output to it. Pair with {@link #end()}. */
    public void begin() {
        ensureInitialized();
        if (!isReady()) return;

        Minecraft mc = Minecraft.getInstance();
        int w = mc.getWindow().getWidth();
        int h = mc.getWindow().getHeight();
        if ((w != fbWidth || h != fbHeight) && w > 0 && h > 0) {
            fbWidth = w; fbHeight = h;
            target.resize(w, h);
            configureTargetSampling(target);
        }

        savedFboRead = GlStateManager.getFrameBuffer(36008);
        savedFboWrite = GlStateManager.getFrameBuffer(36009);
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, savedViewport);

        // Copy main depth into our FBO's depth so lines depth-test naturally
        // against the world that's already been rendered.
        RenderTarget mainTarget = mc.getMainRenderTarget();
        int mainFbo = ((GlTextureView) mainTarget.getColorTextureView())
                .getFbo(((GlDevice) RenderSystem.getDevice()).directStateAccess(),
                        mainTarget.getDepthTextureView().texture());
        int ourFbo = getFbo();

        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, ourFbo);
        GlStateManager._colorMask(true, true, true, true);
        GlStateManager._depthMask(true);
        GL11.glClearColor(0f, 0f, 0f, 0f);
        GlStateManager._clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);

        // Copy depth from main FBO so wireframe respects world occlusion as
        // it normally would (lines without depth would still work either way).
        GlStateManager._glBindFramebuffer(36008, mainFbo);
        GlStateManager._glBindFramebuffer(36009, ourFbo);
        GL30.glBlitFramebuffer(0, 0, fbWidth, fbHeight, 0, 0, fbWidth, fbHeight,
                GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);

        // Redirect MC pipeline output and bind FBO for raw GL draws too
        RenderSystem.outputColorTextureOverride = target.getColorTextureView();
        RenderSystem.outputDepthTextureOverride = target.getDepthTextureView();
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, ourFbo);
        GlStateManager._viewport(0, 0, fbWidth, fbHeight);
        bound = true;
    }

    /** Restores the previous FBO/viewport bindings. */
    public void end() {
        if (!isReady() || !bound) return;
        bound = false;
        RenderSystem.outputColorTextureOverride = null;
        RenderSystem.outputDepthTextureOverride = null;
        GlStateManager._glBindFramebuffer(36008, savedFboRead);
        GlStateManager._glBindFramebuffer(36009, savedFboWrite);
        GlStateManager._viewport(savedViewport[0], savedViewport[1], savedViewport[2], savedViewport[3]);
    }

    /**
     * Request that this frame's captured wireframe be composited onto main
     * after hand rendering, with a bloom halo around every visible line.
     *
     * @param radius     halo radius in screen pixels
     * @param intensity  multiplier on halo brightness (0..2 typical)
     * @param falloff    gaussian falloff sharpness (1..6 typical; higher = tighter halo)
     */
    public void requestComposite(float radius, float intensity, float falloff) {
        if (!isReady()) return;
        pendingRadius = radius;
        pendingIntensity = intensity;
        pendingFalloff = falloff;
        hasDeferredComposite = true;
    }

    // ── Composite (called from GameRendererMixin after hand) ──

    public void compositeDeferred() {
        if (!isReady() || !hasDeferredComposite) return;
        hasDeferredComposite = false;

        Minecraft mc = Minecraft.getInstance();

        int prevFboRead  = GlStateManager.getFrameBuffer(36008);
        int prevFboWrite = GlStateManager.getFrameBuffer(36009);
        int prevProgram  = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao      = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);

        int prevActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        int prevTexUnit0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevSampler0 = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);

        boolean prevBlend     = GL11.glIsEnabled(GL11.GL_BLEND);
        boolean prevDepthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean prevScissor   = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);

        int prevSrcRgb   = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
        int prevDstRgb   = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        int prevSrcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
        int prevDstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);

        int[] prevViewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, prevViewport);

        try {
            RenderTarget mainTarget = mc.getMainRenderTarget();
            int mainColorTexId = ((GlTexture) mainTarget.getColorTexture()).glId();

            // Colour-only composite FBO (AMD-safe — no depth attachment).
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, compositeFbo);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D, mainColorTexId, 0);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT,
                    GL11.GL_TEXTURE_2D, 0, 0);

            GlStateManager._viewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3]);
            GlStateManager._disableDepthTest();
            GlStateManager._disableScissorTest();
            GlStateManager._colorMask(true, true, true, true);
            GlStateManager._enableBlend();

            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(getColorTextureId());
            GL33.glBindSampler(0, 0);
            GL30.glBindVertexArray(vao);

            // Pass 1: additive bloom halo (drawn first so crisp lines sit on top).
            if (pendingIntensity > 0.0f && pendingRadius > 0.0f) {
                GlStateManager._blendFuncSeparate(
                        GL11.GL_SRC_ALPHA, GL11.GL_ONE,
                        GL11.GL_ONE,       GL11.GL_ONE_MINUS_SRC_ALPHA);
                GL20.glUseProgram(bloomProgram);
                GL20.glUniform1i(bloomTextureLoc, 0);
                GL20.glUniform2f(bloomTexelSizeLoc, 1.0f / fbWidth, 1.0f / fbHeight);
                GL20.glUniform1f(bloomRadiusLoc, pendingRadius);
                GL20.glUniform1f(bloomIntensityLoc, pendingIntensity);
                GL20.glUniform1f(bloomFalloffLoc, pendingFalloff);
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            }

            // Pass 2: alpha-blend the crisp captured lines.
            GlStateManager._blendFuncSeparate(
                    GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                    GL11.GL_ONE,       GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL20.glUseProgram(copyProgram);
            GL20.glUniform1i(copyTextureLoc, 0);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally {
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(prevTexUnit0);
            GL33.glBindSampler(0, prevSampler0);
            GlStateManager._activeTexture(prevActiveTexture);

            GL30.glBindVertexArray(prevVao);
            GL20.glUseProgram(prevProgram);

            GlStateManager._glBindFramebuffer(36008, prevFboRead);
            GlStateManager._glBindFramebuffer(36009, prevFboWrite);
            GlStateManager._viewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3]);

            GlStateManager._blendFuncSeparate(prevSrcRgb, prevDstRgb, prevSrcAlpha, prevDstAlpha);
            if (prevScissor)   GlStateManager._enableScissorTest();   else GlStateManager._disableScissorTest();
            if (prevDepthTest) GlStateManager._enableDepthTest();     else GlStateManager._disableDepthTest();
            if (prevBlend)     GlStateManager._enableBlend();         else GlStateManager._disableBlend();
        }
    }
}
