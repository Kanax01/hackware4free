package me.hackware.client.mixin;

import me.hackware.api.util.RenderUtils;
import net.minecraft.client.renderer.SubmitNodeStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Intercepts {@link SubmitNodeStorage#order(int)} to offset the order key
 * during chams extra passes.
 * <p>
 * {@code SubmitNodeStorage} stores geometry in an
 * {@code Int2ObjectAVLTreeMap<SubmitNodeCollection>} keyed by order value.
 * Within each order bucket, opaque models are grouped by {@code RenderType}
 * in a {@code HashMap} — whose iteration order is <b>non-deterministic</b>.
 * <p>
 * By adding a large offset to the order key during passes 2a and 2b, we
 * place their geometry into <em>separate</em> order buckets that render
 * strictly after pass&nbsp;1's buckets — guaranteeing that the depth
 * pre-pass (2a) executes before the colour pass (2b).
 */
@Mixin(SubmitNodeStorage.class)
public class SubmitNodeStorageMixin {

    @ModifyVariable(method = "order(I)Lnet/minecraft/client/renderer/SubmitNodeCollection;",
                    at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private int hackware$offsetOrder(int original) {
        int offset = RenderUtils.chamsOrderOffset;
        return offset != 0 ? original + offset : original;
    }
}
