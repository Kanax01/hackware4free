/*
 * Pipeline-level text batching utility.
 *
 * When building is active, the GuiGraphicsMixin redirects drawString calls
 * into this shared BufferSource via Font.drawInBatch(). The accumulated
 * geometry is flushed by GuiRendererMixin after the GUI orthographic
 * projection is set, ensuring correct rendering with O(1) flushes
 * instead of O(N) submitText/prepareText overhead per string.
 */
package me.hackware.api.util;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.CachedOrthoProjectionMatrixBuffer;
import net.minecraft.client.renderer.MultiBufferSource;

/**
 * Controls the text-batching pipeline flag and holds the shared buffer.
 * <p>
 * Module usage (minimal):
 * <pre>{@code
 * BatchedText.begin();
 * // ... call graphics.drawString() as normal ...
 * BatchedText.end();
 * // Actual GPU flush happens later in GuiRenderer.draw() via mixin.
 * }</pre>
 */
public final class BatchedText {

    private static final ByteBufferBuilder BUFFER = new ByteBufferBuilder(16384);
    static final MultiBufferSource.BufferSource IMMEDIATE = MultiBufferSource.immediate(BUFFER);

    private static CachedOrthoProjectionMatrixBuffer projection;

    private static boolean building;
    private static boolean pending;

    private BatchedText() {}

    public static void begin() {
        building = true;
    }

    public static void end() {
        building = false;
        pending = true;
    }

    public static boolean isBuilding() { return building; }

    public static boolean hasPending() { return pending; }

    public static MultiBufferSource.BufferSource getImmediate() { return IMMEDIATE; }

    /**
     * Flush accumulated text with the correct GUI orthographic projection.
     * Called from GuiRendererMixin after vanilla sets up projection.
     */
    public static void flush() {
        if (!pending) return;
        pending = false;
        // Set GUI orthographic projection matching vanilla's GuiRenderer.draw()
        var window = Minecraft.getInstance().getWindow();
        float w = (float) window.getWidth() / window.getGuiScale();
        float h = (float) window.getHeight() / window.getGuiScale();
        if (projection == null) {
            projection = new CachedOrthoProjectionMatrixBuffer("hackware-text", 1000.0f, 11000.0f, true);
        }
        RenderSystem.setProjectionMatrix(projection.getBuffer(w, h), ProjectionType.ORTHOGRAPHIC);
        IMMEDIATE.endBatch();
    }
}
