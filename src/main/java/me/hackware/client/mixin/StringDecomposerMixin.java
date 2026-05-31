package me.hackware.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import me.hackware.client.systems.modules.categories.player.NameProtect;
import net.minecraft.util.StringDecomposer;

@Mixin(StringDecomposer.class)
public abstract class StringDecomposerMixin {

    @ModifyArg(
        method = "iterateFormatted(Ljava/lang/String;ILnet/minecraft/network/chat/Style;Lnet/minecraft/util/FormattedCharSink;)Z",
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/StringDecomposer;iterateFormatted(Ljava/lang/String;ILnet/minecraft/network/chat/Style;Lnet/minecraft/network/chat/Style;Lnet/minecraft/util/FormattedCharSink;)Z",
            ordinal = 0),
        index = 0)
    private static String hackware$replacePlayerName(String text) {
        NameProtect nameProtect = NameProtect.get();
        if (nameProtect != null) return nameProtect.replaceName(text);
        return text;
    }
}
