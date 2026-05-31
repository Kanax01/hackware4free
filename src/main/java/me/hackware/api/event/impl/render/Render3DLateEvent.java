package me.hackware.api.event.impl.render;

import com.mojang.blaze3d.vertex.PoseStack;
import me.hackware.api.event.Event;
import net.minecraft.client.Camera;

/**
 * Fired AFTER shader ESP compositing and hand rendering, so overlays
 * drawn here appear on top of everything (including shader-mode ESP).
 * Use this for tracers or any overlay that must not be occluded by
 * post-process effects.
 */
public class Render3DLateEvent extends Event {

    private final PoseStack poseStack;
    private final float partialTick;
    private final Camera camera;

    public Render3DLateEvent(PoseStack poseStack, float partialTick, Camera camera) {
        this.poseStack = poseStack;
        this.partialTick = partialTick;
        this.camera = camera;
    }

    public PoseStack getPoseStack() { return poseStack; }
    public float getPartialTick() { return partialTick; }
    public Camera getCamera() { return camera; }
}
