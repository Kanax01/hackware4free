package me.hackware.client.mixin.sodium;

import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Skips every mixin in {@code mixins/sodium.json} when Sodium isn't loaded.
 * <p>
 * Without this, Mixin tries to resolve the {@code @Mixin(targets = "...")}
 * string at apply time and crashes with {@code ClassNotFoundException} on
 * vanilla installs even though the mixin config is marked optional.
 */
public class SodiumMixinPlugin implements IMixinConfigPlugin {

    private boolean sodiumLoaded;

    @Override
    public void onLoad(String mixinPackage) {
        this.sodiumLoaded = FabricLoader.getInstance().isModLoaded("sodium");
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return sodiumLoaded;
    }

    @Override public String getRefMapperConfig() { return null; }
    @Override public List<String> getMixins() { return null; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public void preApply(String targetClassName, ClassNode targetClass,
                                   String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode targetClass,
                                    String mixinClassName, IMixinInfo mixinInfo) {}
}
