package me.hackware.client.mixin;

import java.util.List;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.mojang.blaze3d.vertex.PoseStack;

import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.item.ItemDisplayContext;

/**
 * Intercepts geometry submission in {@link SubmitNodeCollection}
 * for client render feature hooks (nametag control, chams through-walls).
 * <p>
 * <b>Inline geometry cloning:</b> when {@link RenderUtils#chamsEntity} is set
 * (single-pass chams), every {@code submitModel} / {@code submitModelPart} /
 * {@code submitItem} call is cloned once into order bucket 100K with a
 * GREATER-depth {@link RenderType}. This keeps the effect to one extra
 * behind-walls geometry submission instead of a depth-seed + colour split.
 */
@Mixin(SubmitNodeCollection.class)
public class SubmitNodeCollectionMixin {

    @Shadow @Final private SubmitNodeStorage submitNodeStorage;

    /* ─── glint suppression (NoRender + chams consistency) ─── */

    /**
     * Cancels glint and decal {@code submitModel} calls during specific passes:
     * <ul>
     *   <li>{@link NoRender#noEnchantGlint()} — suppresses armour entity glint always.</li>
     *   <li>Glint during chams passes 1, 2a, 2b, 2c — suppressed to avoid
     *       double-brightness and pipeline conflicts.</li>
     *   <li>Decals during chams passes 2a and 2c — they use EQUAL depth test
     *       which can't be wrapped with GREATER or depth-override pipelines.</li>
     * </ul>
     */
    @Inject(method = "submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;IIILnet/minecraft/client/renderer/texture/TextureAtlasSprite;ILnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)V",
            at = @At("HEAD"), cancellable = true)
    private <S> void hackware$suppressModelGlint(Model<? super S> model, S state,
                                                  PoseStack poseStack, RenderType renderType,
                                                  int light, int overlay, int color,
                                                  TextureAtlasSprite sprite, int unused,
                                                  ModelFeatureRenderer.CrumblingOverlay crumbling,
                                                  CallbackInfo ci) {
        // During inline cloning, RenderTypes are already correct — skip all checks
        if (RenderUtils.chamsCloning) return;
        if (RenderUtils.isGlintType(renderType)) {
            NoRender nr = NoRender.get();
            if (nr != null && nr.noEnchantGlint()) { ci.cancel(); return; }
            if (RenderUtils.chamsEntity || RenderUtils.chamsRendering
                    || RenderUtils.chamsColorPass || RenderUtils.chamsDepthOverride) ci.cancel();
            return;
        }
        // Suppress decals during depth pre-pass (they can't be GREATER-wrapped
        // and would render with colour ON, causing unwanted writes)
        if ((RenderUtils.chamsRendering || RenderUtils.chamsDepthOverride)
                && RenderUtils.isDecalType(renderType)) {
            ci.cancel();
        }
    }

    /* ─── chams: wrap render types for through-walls rendering ─── */

    /**
     * Replaces the {@link RenderType} passed to {@code submitModel}:
     * <ul>
     *   <li><b>Pass 2a</b>: GREATER depth-seed variant.</li>
     *   <li><b>Pass 2c</b>: depth-override variant (blocks water).</li>
     * </ul>
     * Pass 2b uses the original pipeline for correct self-occlusion.
     */
    @ModifyVariable(method = "submitModel", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private RenderType hackware$wrapChamsModel(RenderType original) {
        if (RenderUtils.chamsCloning) return original;
        if (RenderUtils.chamsRendering || RenderUtils.chamsCrystalRendering) {
            return RenderUtils.wrapForChams(original);
        }
        if (RenderUtils.chamsDepthOverride) {
            return RenderUtils.wrapForChamsDepthOverride(original);
        }
        return original;
    }

    /**
     * Same as above but for individual model parts (armor layers, etc.).
     */
    @ModifyVariable(method = "submitModelPart", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private RenderType hackware$wrapChamsModelPart(RenderType original) {
        if (RenderUtils.chamsCloning) return original;
        if (RenderUtils.chamsRendering || RenderUtils.chamsCrystalRendering) {
            return RenderUtils.wrapForChams(original);
        }
        if (RenderUtils.chamsDepthOverride) {
            return RenderUtils.wrapForChamsDepthOverride(original);
        }
        return original;
    }

    /* ─── held items: wrap RenderType + suppress foil in chams passes ─── */

    /**
     * Wraps the {@link RenderType} for held-item geometry:
     * <ul>
     *   <li><b>Pass 2a</b> ({@code chamsRendering}): GREATER depth-seed
     *       variant targeting {@code MAIN_TARGET}.</li>
     *   <li><b>Pass 2b</b> ({@code chamsColorPass}): colour-pass variant
     *       registered as {@code IrisProgram.ENTITIES} targeting
     *       {@code MAIN_TARGET}.</li>
     *   <li><b>Pass 2c</b> ({@code chamsDepthOverride}): depth-override
     *       variant with extreme bias targeting {@code MAIN_TARGET}.</li>
     * </ul>
     */
    @ModifyVariable(method = "submitItem", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private RenderType hackware$wrapChamsItem(RenderType original) {
        if (RenderUtils.chamsCloning) return original;
        if (RenderUtils.chamsRendering || RenderUtils.chamsCrystalRendering) {
            return RenderUtils.wrapForChams(original);
        }
        if (RenderUtils.chamsColorPass) {
            return RenderUtils.wrapForChamsColorPass(original);
        }
        if (RenderUtils.chamsDepthOverride) {
            return RenderUtils.wrapForChamsDepthOverride(original);
        }
        return original;
    }

    /**
     * Suppresses item foil/glint during all chams passes to avoid
     * double-brightness and depth-bias conflicts.
     */
    @ModifyVariable(method = "submitItem", at = @At("HEAD"), argsOnly = true)
    private ItemStackRenderState.FoilType hackware$handleItemFoil(ItemStackRenderState.FoilType original) {
        if (RenderUtils.chamsCloning) return original;
        if (RenderUtils.chamsEntity || RenderUtils.chamsRendering
                || RenderUtils.chamsColorPass || RenderUtils.chamsDepthOverride) {
            return ItemStackRenderState.FoilType.NONE;
        }
        return original;
    }

    /* ─── fullbright light override ─── */

    /** Max packed light (sky 15 + block 15) for fullbright rendering. */
    private static final int FULLBRIGHT_LIGHT = 15728880;

    /**
     * Overrides the light coordinate for {@code submitModel} to fullbright
     * when {@link RenderUtils#chamsFullbright} is set (lighting disabled
     * in Chams settings).
     */
    @ModifyVariable(method = "submitModel", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private int hackware$fullbrightModel(int light) {
        if (RenderUtils.chamsCloning) return light;
        return RenderUtils.chamsFullbright ? FULLBRIGHT_LIGHT : light;
    }

    /** Same as above for individual model parts. */
    @ModifyVariable(method = "submitModelPart", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private int hackware$fullbrightModelPart(int light) {
        if (RenderUtils.chamsCloning) return light;
        return RenderUtils.chamsFullbright ? FULLBRIGHT_LIGHT : light;
    }

    @Inject(method = "submitModelPart", at = @At("HEAD"))
    private void hackware$trackModelPartEntityType(ModelPart modelPart,
                                                   PoseStack poseStack,
                                                   RenderType renderType,
                                                   int light,
                                                   int overlay,
                                                   TextureAtlasSprite sprite,
                                                   boolean sheeted,
                                                   boolean hasFoil,
                                                   int tintedColor,
                                                   ModelFeatureRenderer.CrumblingOverlay crumbling,
                                                   int outlineColor,
                                                   CallbackInfo ci) {
        RenderUtils.trackModelPartEntityType(modelPart, RenderUtils.currentRenderingEntityType);
    }

    /** Same as above for held-item geometry. */
    @ModifyVariable(method = "submitItem", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private int hackware$fullbrightItem(int light) {
        if (RenderUtils.chamsCloning) return light;
        return RenderUtils.chamsFullbright ? FULLBRIGHT_LIGHT : light;
    }

    /* ─── nametag control ─── */

    @Inject(method = "submitNameTag", at = @At("HEAD"), cancellable = true)
    private void hackware$handleNameTagVisibility(CallbackInfo ci) {
        // Chams: suppress duplicate nametags in extra passes
        if (RenderUtils.chamsRendering || RenderUtils.chamsColorPass
                || RenderUtils.chamsDepthOverride) {
            ci.cancel(); return;
        }
        // NoRender: suppress nametags
        me.hackware.client.systems.modules.categories.render.NoRender nr =
                me.hackware.client.systems.modules.categories.render.NoRender.get();
        if (nr != null && nr.noNametags()) ci.cancel();
        // NoRender: suppress nametags for hidden entity types
        if (nr != null && RenderUtils.currentRenderingEntityType != null
                && nr.shouldHideEntity(RenderUtils.currentRenderingEntityType)) ci.cancel();
        // Nametags module: replace vanilla nametags with custom rendering,
        // but only for entity types the module actually provides tags for
        // (e.g. players, pets) — keeps item-frame / armor-stand labels intact.
        me.hackware.client.systems.modules.categories.render.Nametags nt =
                me.hackware.client.systems.modules.categories.render.Nametags.get();
        if (nt != null && nt.isEnabled()
                && nt.shouldCancelVanillaNametag(RenderUtils.currentRenderingEntityType)) ci.cancel();
    }

    /* ─── inline chams geometry cloning (single behind-walls pass) ─── */

    /**
     * After each {@code submitModel} during pass 1 ({@code chamsEntity=true}),
     * clones the geometry once into a behind-walls order bucket.
     * <p>
     * <b>Pass 2 (order 100K):</b> GREATER depth, depth write OFF, colour ON.
     * The scene depth remains intact, so only pixels hidden behind terrain draw.
     */
    @Inject(method = "submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;IIILnet/minecraft/client/renderer/texture/TextureAtlasSprite;ILnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)V",
            at = @At("RETURN"))
    private <S> void hackware$cloneModelForChams(Model<? super S> model, S state,
                                                  PoseStack poseStack, RenderType renderType,
                                                  int light, int overlay, int color,
                                                  TextureAtlasSprite sprite, int outlineColor,
                                                  ModelFeatureRenderer.CrumblingOverlay crumbling,
                                                  CallbackInfo ci) {
        if (!RenderUtils.chamsEntity || RenderUtils.chamsCloning) return;

        int chamsLight = RenderUtils.chamsCloneFullbright ? FULLBRIGHT_LIGHT : light;
        int subOrder = RenderUtils.chamsCloneSubOrder++;

        RenderUtils.chamsCloning = true;
        try {
            RenderType chamsType = RenderUtils.wrapForChamsSinglePass(renderType);
            submitNodeStorage.order(100_000 + subOrder).submitModel(
                    model, state, poseStack, chamsType, chamsLight, overlay, color,
                    sprite, outlineColor, crumbling);
        } finally {
            RenderUtils.chamsCloning = false;
        }
    }

    /**
     * Clones model-part geometry (armor layers, accessories) for the single
     * behind-walls pass.
     */
    @Inject(method = "submitModelPart", at = @At("RETURN"))
    private void hackware$cloneModelPartForChams(ModelPart modelPart,
                                                  PoseStack poseStack, RenderType renderType,
                                                  int light, int overlay,
                                                  TextureAtlasSprite sprite,
                                                  boolean sheeted, boolean hasFoil,
                                                  int tintedColor,
                                                  ModelFeatureRenderer.CrumblingOverlay crumbling,
                                                  int outlineColor,
                                                  CallbackInfo ci) {
        if (!RenderUtils.chamsEntity || RenderUtils.chamsCloning) return;

        int chamsLight = RenderUtils.chamsCloneFullbright ? FULLBRIGHT_LIGHT : light;
        int subOrder = RenderUtils.chamsCloneSubOrder++;

        RenderUtils.chamsCloning = true;
        try {
            RenderType chamsType = RenderUtils.wrapForChamsSinglePass(renderType);
            submitNodeStorage.order(100_000 + subOrder).submitModelPart(
                    modelPart, poseStack, chamsType, chamsLight, overlay, sprite,
                    sheeted, false, tintedColor, crumbling, outlineColor);
        } finally {
            RenderUtils.chamsCloning = false;
        }
    }


    /**
     * Clones held-item geometry for the single behind-walls pass. Items are
     * also redirected to the main target by the single-pass wrapper so they
     * test against the world depth buffer instead of the item target.
     */
    @Inject(method = "submitItem", at = @At("RETURN"))
    private void hackware$cloneItemForChams(PoseStack poseStack,
                                             ItemDisplayContext displayContext,
                                             int light, int overlay, int outlineColor,
                                             int[] tintLayers,
                                             List<BakedQuad> quads,
                                             RenderType renderType,
                                             ItemStackRenderState.FoilType foilType,
                                             CallbackInfo ci) {
        if (!RenderUtils.chamsEntity || RenderUtils.chamsCloning) return;

        int chamsLight = RenderUtils.chamsCloneFullbright ? FULLBRIGHT_LIGHT : light;
        int subOrder = RenderUtils.chamsCloneSubOrder++;

        RenderUtils.chamsCloning = true;
        try {
            RenderType chamsType = RenderUtils.wrapForChamsSinglePass(renderType);
            submitNodeStorage.order(100_000 + subOrder).submitItem(
                poseStack, displayContext, chamsLight, overlay, outlineColor,
                tintLayers, quads, chamsType, ItemStackRenderState.FoilType.NONE);
        } finally {
            RenderUtils.chamsCloning = false;
        }
    }
}
