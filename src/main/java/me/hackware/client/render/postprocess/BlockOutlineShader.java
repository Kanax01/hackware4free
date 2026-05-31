package me.hackware.client.render.postprocess;

import com.mojang.blaze3d.opengl.GlDevice;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.opengl.GlTextureView;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import me.hackware.api.util.RenderUtils;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

/**
 * Renders storage container silhouettes to an offscreen FBO, then applies
 * a post-process outline/fill shader and composites the result onto the
 * main framebuffer.
 *
 * <p>Uses raw LWJGL OpenGL calls for maximum control. The lifecycle is:
 * {@link #beginRender()} → multiple {@link #addBox} calls →
 * {@link #endRender(float, float, float)}.</p>
 */
public class BlockOutlineShader {

    private static final BlockOutlineShader INSTANCE = new BlockOutlineShader();
    public static BlockOutlineShader get() { return INSTANCE; }

    // ── Embedded GLSL sources ──────────────────────────────────

    private static final String BOX_VERT = """
            #version 330 core
            layout(location = 0) in vec3 a_Position;
            layout(location = 1) in vec4 a_Color;
            uniform mat4 u_ViewProj;
            out vec4 v_Color;
            void main() {
                gl_Position = u_ViewProj * vec4(a_Position, 1.0);
                v_Color = a_Color;
            }
            """;

    private static final String BOX_FRAG = """
            #version 330 core
            in vec4 v_Color;
            out vec4 FragColor;
            void main() {
                FragColor = v_Color;
            }
            """;

    /** Fullscreen triangle via gl_VertexID (oversized-triangle trick). */
    private static final String OUTLINE_VERT = """
            #version 330 core
            out vec2 v_TexCoord;
            void main() {
                v_TexCoord = vec2((gl_VertexID & 1) * 2.0, (gl_VertexID >> 1) * 2.0);
                gl_Position = vec4(v_TexCoord * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private static final String OUTLINE_FRAG = """
            #version 330 core
            uniform sampler2D u_Texture;
            uniform sampler2D u_MainDepth;
            uniform vec2 u_TexelSize;
            uniform float u_Width;
            uniform float u_FillOpacity;
            uniform float u_OutlineOpacity;
            in vec2 v_TexCoord;
            out vec4 FragColor;

            void main() {
                vec2 uvMin = u_TexelSize * 0.5;
                vec2 uvMax = vec2(1.0) - uvMin;
                vec2 sampleUv = clamp(v_TexCoord, uvMin, uvMax);

                // After hand rendering the depth buffer was cleared to 1.0
                // and only hand/arm geometry wrote depth < 1.0.
                // Skip ESP overlay where hands exist so held items
                // render OVER the storage ESP.
                float mainDepth = texture(u_MainDepth, sampleUv).r;
                if (mainDepth < 0.999) discard;

                vec4 center = texture(u_Texture, sampleUv);

                // Inside a shape — fill
                if (center.a > 0.0) {
                    FragColor = vec4(center.rgb, u_FillOpacity);
                    return;
                }

                // Check neighbors for outline detection
                float maxAlpha = 0.0;
                vec3 outlineColor = vec3(0.0);
                int iWidth = int(ceil(u_Width));

                for (int ix = -iWidth; ix <= iWidth; ix++) {
                    for (int iy = -iWidth; iy <= iWidth; iy++) {
                        if (ix == 0 && iy == 0) continue;
                        if (length(vec2(float(ix), float(iy))) > u_Width) continue;
                        vec2 neighborUv = clamp(
                            sampleUv + vec2(float(ix), float(iy)) * u_TexelSize,
                            uvMin,
                            uvMax);
                        vec4 s = texture(u_Texture,
                            neighborUv);
                        if (s.a > maxAlpha) {
                            maxAlpha = s.a;
                            outlineColor = s.rgb;
                        }
                    }
                }

                if (maxAlpha > 0.0) {
                    FragColor = vec4(outlineColor, u_OutlineOpacity);
                } else {
                    discard;
                }
            }
            """;

    // ── GL resources ───────────────────────────────────────────

    // Offscreen render target (MC-managed TextureTarget)
    private TextureTarget espTarget;
    private int fbWidth, fbHeight;

    // Box-drawing shader
    private int boxProgram;
    private int boxViewProjLoc;
    private int boxVao, boxVbo;

    // Outline post-process shader
    private int outlineProgram;
    private int outlineTextureLoc;
    private int outlineTexelSizeLoc;
    private int outlineWidthLoc;
    private int outlineFillOpacityLoc;
    private int outlineOutlineOpacityLoc;
    private int outlineMainDepthLoc;
    private int outlineVao; // empty VAO for the fullscreen triangle
    private int compositeFbo; // colour-only FBO for AMD-safe compositing

    // Dynamic vertex buffer
    private ByteBuffer vertexData;
    private int vertexCount;
    private static final int BYTES_PER_VERTEX = 16; // 3 floats (12) + 4 bytes RGBA (4)
    private static final int VERTS_PER_BOX = 36;    // 6 faces × 2 tris × 3 verts
    private static final int INITIAL_CAPACITY = 262144;
    private int vertexCapacity = INITIAL_CAPACITY;

    // State
    private boolean initialized;
    private boolean hasPendingDraw;

    // Deferred composite state — Phase 1 (silhouettes) runs during Render3DEvent,
    // Phase 2 (composite) runs after hand rendering to avoid overdrawing held items.
    private boolean hasDeferredComposite;
    private float deferredOutlineWidth;
    private float deferredFillOpacity;
    private float deferredOutlineOpacity;

    private BlockOutlineShader() {}

    // ═══════════════════════════════════════════════════════════
    //  Initialization
    // ═══════════════════════════════════════════════════════════

    public void ensureInitialized() {
        if (initialized) return;

        Minecraft mc = Minecraft.getInstance();
        fbWidth = mc.getWindow().getWidth();
        fbHeight = mc.getWindow().getHeight();
        if (fbWidth <= 0 || fbHeight <= 0) return;

        try {
            espTarget = new TextureTarget("hackware_esp", fbWidth, fbHeight, true);
            configureEspTargetSampling();

            boxProgram = createProgram(BOX_VERT, BOX_FRAG);
            boxViewProjLoc = GL20.glGetUniformLocation(boxProgram, "u_ViewProj");

            createBoxVAO();

            outlineProgram = createProgram(OUTLINE_VERT, OUTLINE_FRAG);
            outlineTextureLoc = GL20.glGetUniformLocation(outlineProgram, "u_Texture");
            outlineTexelSizeLoc = GL20.glGetUniformLocation(outlineProgram, "u_TexelSize");
            outlineWidthLoc = GL20.glGetUniformLocation(outlineProgram, "u_Width");
            outlineFillOpacityLoc = GL20.glGetUniformLocation(outlineProgram, "u_FillOpacity");
            outlineOutlineOpacityLoc = GL20.glGetUniformLocation(outlineProgram, "u_OutlineOpacity");
            outlineMainDepthLoc = GL20.glGetUniformLocation(outlineProgram, "u_MainDepth");

            outlineVao = GL30.glGenVertexArrays(); // empty — vertex data from gl_VertexID
            compositeFbo = GL30.glGenFramebuffers();

            vertexCapacity = INITIAL_CAPACITY;
            vertexData = MemoryUtil.memAlloc(vertexCapacity * BYTES_PER_VERTEX);

            initialized = true;
        } catch (Exception e) {
            System.err.println("[Hackware] Failed to initialize StorageOutlineShader: " + e.getMessage());
            e.printStackTrace();
            cleanup();
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Render-target helpers
    // ═══════════════════════════════════════════════════════════

    /** Resolve the underlying GL FBO id from the managed TextureTarget. */
    private int getEspFbo() {
        GlDevice device = (GlDevice) RenderSystem.getDevice();
        GlTextureView colorView = (GlTextureView) espTarget.getColorTextureView();
        return colorView.getFbo(device.directStateAccess(),
                espTarget.getDepthTextureView().texture());
    }

    /** Resolve the GL color-texture id from the managed TextureTarget. */
    private int getEspColorTextureId() {
        return ((GlTexture) espTarget.getColorTexture()).glId();
    }

    /** Force the offscreen render target textures to clamp instead of repeat. */
    private void configureEspTargetSampling() {
        if (espTarget == null) return;

        int prevActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);

        try {
            GlStateManager._bindTexture(getEspColorTextureId());
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);

            int depthTexId = ((GlTextureView) espTarget.getDepthTextureView()).texture().glId();
            GlStateManager._bindTexture(depthTexId);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        } finally {
            GlStateManager._bindTexture(prevTex);
            GlStateManager._activeTexture(prevActiveTexture);
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Shader compilation
    // ═══════════════════════════════════════════════════════════

    static int createProgram(String vertSrc, String fragSrc) {
        int vert = compileShader(GL20.GL_VERTEX_SHADER, vertSrc);
        int frag = compileShader(GL20.GL_FRAGMENT_SHADER, fragSrc);

        int program = GL20.glCreateProgram();
        GL20.glAttachShader(program, vert);
        GL20.glAttachShader(program, frag);
        GL20.glLinkProgram(program);

        if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetProgramInfoLog(program);
            GL20.glDeleteProgram(program);
            GL20.glDeleteShader(vert);
            GL20.glDeleteShader(frag);
            throw new RuntimeException("Shader link error: " + log);
        }

        GL20.glDeleteShader(vert);
        GL20.glDeleteShader(frag);
        return program;
    }

    static int compileShader(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);

        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetShaderInfoLog(shader);
            GL20.glDeleteShader(shader);
            throw new RuntimeException("Shader compile error (" +
                    (type == GL20.GL_VERTEX_SHADER ? "vert" : "frag") + "): " + log);
        }

        return shader;
    }

    // ═══════════════════════════════════════════════════════════
    //  Box VAO / VBO
    // ═══════════════════════════════════════════════════════════

    private void createBoxVAO() {
        boxVao = GL30.glGenVertexArrays();
        GL30.glBindVertexArray(boxVao);

        boxVbo = GL15.glGenBuffers();
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, boxVbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER,
                (long) vertexCapacity * BYTES_PER_VERTEX, GL15.GL_DYNAMIC_DRAW);

        // Attribute 0: vec3 position – 3 floats, offset 0, stride 16
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, BYTES_PER_VERTEX, 0L);

        // Attribute 1: vec4 color – 4 unsigned bytes normalized, offset 12, stride 16
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 4, GL11.GL_UNSIGNED_BYTE, true, BYTES_PER_VERTEX, 12L);

        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    // ═══════════════════════════════════════════════════════════
    //  Per-frame rendering API
    // ═══════════════════════════════════════════════════════════

    // Frame-level coordination — multiple modules can share the same
    // begin/end cycle by calling beginFrame() (idempotent) + addBox()
    // + requestRender(), then finishFrame() flushes once at end.
    private boolean frameBegun;
    private boolean hasRenderRequest;
    private float pendingOutlineWidth;
    private float pendingFillOpacity;
    private float pendingOutlineOpacity;

    /**
     * Idempotent per-frame begin. First call resets the vertex buffer;
     * subsequent calls within the same frame are no-ops. Paired with
     * {@link #finishFrame()} which must be called once after all modules
     * have added their geometry.
     */
    public void beginFrame() {
        if (frameBegun) return;
        frameBegun = true;
        hasRenderRequest = false;
        pendingOutlineWidth = 0;
        pendingFillOpacity = 0;
        pendingOutlineOpacity = 0;
        beginRender();
    }

    /**
     * Records desired post-process parameters. When multiple modules
     * contribute geometry in the same frame, the maximum of each
     * parameter is used.
     */
    public void requestRender(float outlineWidth, float fillOpacity, float outlineOpacity) {
        pendingOutlineWidth = Math.max(pendingOutlineWidth, outlineWidth);
        pendingFillOpacity = Math.max(pendingFillOpacity, fillOpacity);
        pendingOutlineOpacity = Math.max(pendingOutlineOpacity, outlineOpacity);
        hasRenderRequest = true;
    }

    /**
     * Ends the frame: flushes silhouettes to the FBO using the merged
     * parameters from all {@link #requestRender} calls this frame.
     * Called once per frame from the render pipeline (GameRendererMixin).
     */
    public void finishFrame() {
        if (!frameBegun) return;
        frameBegun = false;
        if (hasRenderRequest) {
            endRender(pendingOutlineWidth, pendingFillOpacity, pendingOutlineOpacity);
        }
        hasRenderRequest = false;
    }

    /**
     * Begin collecting boxes for this frame. Resets the vertex buffer.
     * Call this once per frame before any {@link #addBox} calls.
     *
     * <p>Prefer {@link #beginFrame()} for multi-module coordination.</p>
     */
    public void beginRender() {
        if (!initialized) return;

        // Resize TextureTarget if window size changed
        Minecraft mc = Minecraft.getInstance();
        int w = mc.getWindow().getWidth();
        int h = mc.getWindow().getHeight();
        if ((w != fbWidth || h != fbHeight) && w > 0 && h > 0) {
            fbWidth = w;
            fbHeight = h;
            espTarget.resize(w, h);
            configureEspTargetSampling();
        }

        vertexData.clear();
        vertexCount = 0;
        hasPendingDraw = false;
        hasDeferredComposite = false;
        deferredOutlineWidth = 0;
        deferredFillOpacity = 0;
        deferredOutlineOpacity = 0;

        // Clear the managed FBO once at the start of the frame so that
        // both the vertex-buffer path (StorageESP boxes) and the
        // OutlineBufferSource path (ESP entity silhouettes) accumulate
        // into the same clean render target.
        int espFbo = getEspFbo();
        int prevFboRead  = GlStateManager.getFrameBuffer(36008);
        int prevFboWrite = GlStateManager.getFrameBuffer(36009);
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, espFbo);
        GlStateManager._colorMask(true, true, true, true);
        GlStateManager._depthMask(true);
        GL11.glClearColor(0f, 0f, 0f, 0f);
        GlStateManager._clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GlStateManager._glBindFramebuffer(36008, prevFboRead);
        GlStateManager._glBindFramebuffer(36009, prevFboWrite);
    }

    // ═══════════════════════════════════════════════════════════
    //  External FBO access (for OutlineBufferSource rendering)
    // ═══════════════════════════════════════════════════════════

    private int savedFboRead, savedFboWrite;
    private final int[] savedViewport = new int[4];

    /**
     * Redirect MC's rendering pipeline to our offscreen TextureTarget.
     * This sets the {@code RenderSystem.outputColorTextureOverride} and
     * {@code outputDepthTextureOverride} so that any {@link net.minecraft.client.renderer.RenderType#draw}
     * calls (triggered by {@code OutlineBufferSource.endOutlineBatch()}) render into
     * our managed target instead of the default {@code OutputTarget}.
     * Also binds the raw GL FBO for any legacy GL draw calls.
     * Call {@link #unbindFbo()} when done.
     */
    public void bindFbo() {
        savedFboRead  = GlStateManager.getFrameBuffer(36008);
        savedFboWrite = GlStateManager.getFrameBuffer(36009);
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, savedViewport);

        // MC pipeline override — intercepts RenderType.draw()
        RenderSystem.outputColorTextureOverride = espTarget.getColorTextureView();
        RenderSystem.outputDepthTextureOverride = espTarget.getDepthTextureView();

        // Raw GL bind for any manual draw calls
        int espFbo = getEspFbo();
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, espFbo);
        GlStateManager._viewport(0, 0, fbWidth, fbHeight);
    }

    /** Clear the pipeline override and restore the previous FBO/viewport. */
    public void unbindFbo() {
        RenderSystem.outputColorTextureOverride = null;
        RenderSystem.outputDepthTextureOverride = null;

        GlStateManager._glBindFramebuffer(36008, savedFboRead);
        GlStateManager._glBindFramebuffer(36009, savedFboWrite);
        GlStateManager._viewport(savedViewport[0], savedViewport[1],
                savedViewport[2], savedViewport[3]);
    }

    private void ensureCapacity(int requiredVerts) {
        if (requiredVerts <= vertexCapacity) return;
        int newCapacity = vertexCapacity;
        while (newCapacity < requiredVerts) newCapacity *= 2;
        ByteBuffer newData = MemoryUtil.memAlloc(newCapacity * BYTES_PER_VERTEX);
        vertexData.flip();
        newData.put(vertexData);
        MemoryUtil.memFree(vertexData);
        vertexData = newData;
        vertexCapacity = newCapacity;
        // Resize GPU buffer
        GL30.glBindVertexArray(boxVao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, boxVbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, (long) newCapacity * BYTES_PER_VERTEX, GL15.GL_DYNAMIC_DRAW);
        GL30.glBindVertexArray(0);
    }

    /**
     * Adds a camera-relative box to the vertex buffer.
     * Coordinates must already be {@code (worldPos - cameraPos)}.
     *
     * @param argbColor ARGB color (alpha channel is ignored; silhouettes are opaque)
     */
    public void addBox(float x1, float y1, float z1,
                       float x2, float y2, float z2,
                       int argbColor) {
        if (!initialized) return;
        ensureCapacity(vertexCount + VERTS_PER_BOX);

        byte r = (byte) ((argbColor >> 16) & 0xFF);
        byte g = (byte) ((argbColor >> 8) & 0xFF);
        byte b = (byte) (argbColor & 0xFF);
        byte a = (byte) 0xFF; // fully opaque silhouette

        // 6 faces × 2 triangles each = 12 triangles = 36 vertices
        // +X face
        tri(x2,y1,z1, x2,y2,z1, x2,y2,z2, r,g,b,a);
        tri(x2,y1,z1, x2,y2,z2, x2,y1,z2, r,g,b,a);
        // -X face
        tri(x1,y1,z1, x1,y2,z2, x1,y2,z1, r,g,b,a);
        tri(x1,y1,z1, x1,y1,z2, x1,y2,z2, r,g,b,a);
        // +Y face
        tri(x1,y2,z1, x1,y2,z2, x2,y2,z2, r,g,b,a);
        tri(x1,y2,z1, x2,y2,z2, x2,y2,z1, r,g,b,a);
        // -Y face
        tri(x1,y1,z1, x2,y1,z2, x1,y1,z2, r,g,b,a);
        tri(x1,y1,z1, x2,y1,z1, x2,y1,z2, r,g,b,a);
        // +Z face
        tri(x1,y1,z2, x2,y1,z2, x2,y2,z2, r,g,b,a);
        tri(x1,y1,z2, x2,y2,z2, x1,y2,z2, r,g,b,a);
        // -Z face
        tri(x1,y1,z1, x1,y2,z1, x2,y2,z1, r,g,b,a);
        tri(x1,y1,z1, x2,y2,z1, x2,y1,z1, r,g,b,a);

        vertexCount += VERTS_PER_BOX;
        hasPendingDraw = true;
    }

    /**
     * Adds a camera-relative quad to the vertex buffer as 2 triangles (6 vertices).
     * Coordinates must already be {@code (worldPos - cameraPos)}.
     * Winding order: v0→v1→v2 and v0→v2→v3.
     *
     * @param argbColor ARGB color (alpha channel is ignored; silhouettes are opaque)
     */
    public void addQuad(float x0, float y0, float z0,
                        float x1, float y1, float z1,
                        float x2, float y2, float z2,
                        float x3, float y3, float z3,
                        int argbColor) {
        if (!initialized) return;
        ensureCapacity(vertexCount + 6);

        byte r = (byte) ((argbColor >> 16) & 0xFF);
        byte g = (byte) ((argbColor >> 8) & 0xFF);
        byte b = (byte) (argbColor & 0xFF);
        byte a = (byte) 0xFF;

        tri(x0,y0,z0, x1,y1,z1, x2,y2,z2, r,g,b,a);
        tri(x0,y0,z0, x2,y2,z2, x3,y3,z3, r,g,b,a);

        vertexCount += 6;
        hasPendingDraw = true;
    }

    private void tri(float x0, float y0, float z0,
                     float x1, float y1, float z1,
                     float x2, float y2, float z2,
                     byte r, byte g, byte b, byte a) {
        vtx(x0, y0, z0, r, g, b, a);
        vtx(x1, y1, z1, r, g, b, a);
        vtx(x2, y2, z2, r, g, b, a);
    }

    private void vtx(float x, float y, float z, byte r, byte g, byte b, byte a) {
        vertexData.putFloat(x).putFloat(y).putFloat(z);
        vertexData.put(r).put(g).put(b).put(a);
    }

    /**
     * Immediately flushes any accumulated box vertex data to the offscreen
     * FBO. Call this after adding all boxes for a module's pass so that
     * later modules (e.g. entity ESP) can render on top.
     *
     * <p>Resets the vertex buffer so the same frame can accumulate more
     * geometry if needed.</p>
     */
    public void flushBoxes() {
        if (!initialized || !hasPendingDraw || vertexCount == 0) return;
        drawBoxesToFbo();
    }

    /**
     * Renders solid-colour silhouettes to the offscreen FBO (Phase 1).
     * The actual composite onto the main framebuffer is deferred to
     * {@link #compositeDeferred()}, which runs after hand rendering so
     * that held items correctly appear on top of the StorageESP overlay.
     *
     * <p>ALL state changes go through {@code GlStateManager} methods so
     * that MC's internal state caches stay perfectly in sync.</p>
     *
     * @param outlineWidth   outline width in pixels (matches the setting)
     * @param fillOpacity    fill alpha in [0,1]
     * @param outlineOpacity outline alpha in [0,1]
     */
    public void endRender(float outlineWidth, float fillOpacity, float outlineOpacity) {
        if (!initialized) return;

        // Always store composite params — the FBO may already contain
        // content from OutlineBufferSource even if no vertex-buffer data.
        deferredOutlineWidth = Math.max(deferredOutlineWidth, outlineWidth);
        deferredFillOpacity  = Math.max(deferredFillOpacity,  fillOpacity);
        deferredOutlineOpacity = Math.max(deferredOutlineOpacity, outlineOpacity);
        hasDeferredComposite = true;

        if (!hasPendingDraw || vertexCount == 0) return;
        drawBoxesToFbo();
    }

    /**
     * Internal: draws the accumulated vertex buffer to the offscreen FBO,
     * then resets the vertex state.
     */
    private void drawBoxesToFbo() {
        vertexData.flip();

        try (MemoryStack stack = MemoryStack.stackPush()) {
            // ── Save GL state for Phase 1 ──
            int prevFboRead  = GlStateManager.getFrameBuffer(36008);
            int prevFboWrite = GlStateManager.getFrameBuffer(36009);
            int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            int prevVao     = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);

            boolean prevBlend     = GL11.glIsEnabled(GL11.GL_BLEND);
            boolean prevDepthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
            boolean prevCullFace  = GL11.glIsEnabled(GL11.GL_CULL_FACE);
            boolean prevScissor   = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
            boolean prevDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
            int prevDepthFunc     = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);

            ByteBuffer cmBuf = stack.malloc(4);
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, cmBuf);
            boolean prevCmR = cmBuf.get(0) != 0, prevCmG = cmBuf.get(1) != 0;
            boolean prevCmB = cmBuf.get(2) != 0, prevCmA = cmBuf.get(3) != 0;

            int[] prevViewport = new int[4];
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, prevViewport);

            try {
                // ════════════════════════════════════════════════════
                //  Phase 1 — render vertex-buffer silhouettes to FBO
                //  (FBO was already cleared in beginRender)
                // ════════════════════════════════════════════════════

                int espFboId = getEspFbo();
                GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, espFboId);
                GlStateManager._viewport(0, 0, fbWidth, fbHeight);
                GlStateManager._disableScissorTest();
                GlStateManager._colorMask(true, true, true, true);
                GlStateManager._depthMask(true);

                GlStateManager._enableDepthTest();
                GlStateManager._depthFunc(GL11.GL_LEQUAL);
                GlStateManager._disableBlend();
                GlStateManager._disableCull();

                GL20.glUseProgram(boxProgram);

                FloatBuffer matBuf = stack.mallocFloat(16);
                RenderUtils.viewProjMatrix.get(matBuf);
                GL20.glUniformMatrix4fv(boxViewProjLoc, false, matBuf);

                GL30.glBindVertexArray(boxVao);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, boxVbo);
                GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0, vertexData);
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, vertexCount);
            } finally {
                // ── Restore Phase 1 state ──
                GL30.glBindVertexArray(prevVao);
                GL20.glUseProgram(prevProgram);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);

                GlStateManager._glBindFramebuffer(36008, prevFboRead);
                GlStateManager._glBindFramebuffer(36009, prevFboWrite);
                GlStateManager._viewport(prevViewport[0], prevViewport[1],
                        prevViewport[2], prevViewport[3]);
                GlStateManager._colorMask(prevCmR, prevCmG, prevCmB, prevCmA);
                GlStateManager._depthMask(prevDepthMask);
                GlStateManager._depthFunc(prevDepthFunc);

                if (prevScissor) GlStateManager._enableScissorTest();
                else GlStateManager._disableScissorTest();
                if (prevDepthTest) GlStateManager._enableDepthTest();
                else GlStateManager._disableDepthTest();
                if (prevBlend) GlStateManager._enableBlend();
                else GlStateManager._disableBlend();
                if (prevCullFace) GlStateManager._enableCull();
                else GlStateManager._disableCull();
            }
        }

        // Reset vertex state so the buffer can be reused this frame
        vertexData.clear();
        vertexCount = 0;
        hasPendingDraw = false;
    }

    /**
     * Phase 2 — composites the offscreen silhouette FBO onto MC's main
     * render target. Called after {@code renderItemInHand} so that held
     * items appear on top of the StorageESP overlay.
     *
     * <p>The outline fragment shader samples the main depth buffer.
     * Before hand rendering, MC clears the depth buffer to 1.0 and only
     * hand/arm geometry writes depth &lt; 1.0. The shader discards any
     * pixel where depth &lt; 0.999, preventing the ESP from drawing over
     * the player's held items.</p>
     */
    public void compositeDeferred() {
        if (!initialized || !hasDeferredComposite) return;
        hasDeferredComposite = false;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            // ── Save GL state for Phase 2 ──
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
                // ════════════════════════════════════════════════════
                //  Composite onto MC's main render target
                //
                //  Resolve the main target's internal FBO directly
                //  via GlTextureView.getFbo() — the same method that
                //  createRenderPass uses internally — then bind it
                //  ourselves via GlStateManager.
                // ════════════════════════════════════════════════════

                RenderTarget mainTarget = Minecraft.getInstance().getMainRenderTarget();
                int mainColorTexId = ((GlTexture) mainTarget.getColorTexture()).glId();

                // Get depth texture GL ID for hand-masking
                int mainDepthTexId = ((GlTextureView) mainTarget.getDepthTextureView())
                        .texture().glId();

                // Bind colour-only composite FBO (AMD-safe: no depth attachment
                // so sampling mainDepthTexId on unit 1 is NOT a feedback loop)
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
                        GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);

                GL20.glUseProgram(outlineProgram);

                // Bind offscreen colour texture to unit 0
                GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                GlStateManager._bindTexture(getEspColorTextureId());
                GL20.glUniform1i(outlineTextureLoc, 0);

                // Unbind any sampler object MC left on unit 0.
                // MC's pipeline binds GlSampler objects per texture
                // unit during executeDraw; these override our texture's
                // own sampling parameters and can cause the outline
                // shader to read incorrect values.
                int prevSampler0 = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);
                GL33.glBindSampler(0, 0);

                // Bind main depth texture to unit 1 for hand-masking
                GlStateManager._activeTexture(GL13.GL_TEXTURE1);
                GlStateManager._bindTexture(mainDepthTexId);
                GL20.glUniform1i(outlineMainDepthLoc, 1);

                // Ensure depth texture reads as raw depth, not shadow comparison
                int prevCompareMode = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D,
                        GL14.GL_TEXTURE_COMPARE_MODE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D,
                        GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
                GL33.glBindSampler(1, 0);

                // Uniforms
                GL20.glUniform2f(outlineTexelSizeLoc, 1.0f / fbWidth, 1.0f / fbHeight);
                GL20.glUniform1f(outlineWidthLoc, deferredOutlineWidth);
                GL20.glUniform1f(outlineFillOpacityLoc, deferredFillOpacity);
                GL20.glUniform1f(outlineOutlineOpacityLoc, deferredOutlineOpacity);

                // Fullscreen triangle (3 vertices generated by gl_VertexID)
                GL30.glBindVertexArray(outlineVao);
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

                // Restore depth texture compare mode and samplers
                GlStateManager._activeTexture(GL13.GL_TEXTURE1);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D,
                        GL14.GL_TEXTURE_COMPARE_MODE, prevCompareMode);
                GL33.glBindSampler(1, 0);
                GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                GL33.glBindSampler(0, prevSampler0);

            } finally {
                // ════════════════════════════════════════════════════
                //  Restore ALL state via GlStateManager
                // ════════════════════════════════════════════════════

                // Textures: restore bindings on units 0 and 1, then active unit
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

                if (prevScissor) GlStateManager._enableScissorTest();
                else GlStateManager._disableScissorTest();
                if (prevDepthTest) GlStateManager._enableDepthTest();
                else GlStateManager._disableDepthTest();
                if (prevBlend) GlStateManager._enableBlend();
                else GlStateManager._disableBlend();
            }
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Cleanup
    // ═══════════════════════════════════════════════════════════

    public void cleanup() {
        if (boxProgram != 0)        { GL20.glDeleteProgram(boxProgram);      boxProgram = 0; }
        if (outlineProgram != 0)    { GL20.glDeleteProgram(outlineProgram);  outlineProgram = 0; }
        if (boxVao != 0)            { GL30.glDeleteVertexArrays(boxVao);     boxVao = 0; }
        if (boxVbo != 0)            { GL15.glDeleteBuffers(boxVbo);          boxVbo = 0; }
        if (outlineVao != 0)        { GL30.glDeleteVertexArrays(outlineVao); outlineVao = 0; }
        if (compositeFbo != 0)      { GL30.glDeleteFramebuffers(compositeFbo); compositeFbo = 0; }
        if (espTarget != null)      { espTarget.destroyBuffers();            espTarget = null; }
        if (vertexData != null)     { MemoryUtil.memFree(vertexData);        vertexData = null; }
        initialized = false;
    }
}
