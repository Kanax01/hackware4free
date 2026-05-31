package me.hackware.api.event.impl.render;

import com.mojang.blaze3d.vertex.PoseStack;
import me.hackware.api.event.Event;
import net.minecraft.client.Camera;

/**
 * Fired during 3D world rendering.
 * Use this for drawing in-world overlays (ESP boxes, tracers, etc.).
 */
public class Render3DEvent extends Event {

    private final PoseStack poseStack;
    private final float partialTick;
    private final Camera camera;

    public Render3DEvent(PoseStack poseStack, float partialTick, Camera camera) {
        this.poseStack = poseStack;
        this.partialTick = partialTick;
        this.camera = camera;
    }

    public PoseStack getPoseStack() { return poseStack; }
    public float getPartialTick() { return partialTick; }
    public Camera getCamera() { return camera; }
}
