package me.hackware.client.mixin;

import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Extends the FOV slider range from the vanilla 30–110 to 30–175.
 */
@Mixin(Options.class)
public class OptionsMixin {

    @Shadow @Final private OptionInstance<Integer> fov;

    @SuppressWarnings("unchecked")
    @Inject(method = "<init>", at = @At("RETURN"))
    private void hackware$extendFovRange(CallbackInfo ci) {
        OptionInstance.IntRange extendedRange = new OptionInstance.IntRange(30, 175);
        OptionInstanceAccessor<Integer> accessor =
                (OptionInstanceAccessor<Integer>) (Object) this.fov;
        accessor.hackware$setValues(extendedRange);
        accessor.hackware$setCodec(extendedRange.codec());

        // Vanilla load() already ran with the old 30-110 range, clamping any saved
        // value >110 back to 110.  Re-read the raw value from options.txt and restore it.
        Options self = (Options) (Object) this;
        Path optionsPath = self.getFile().toPath();
        if (Files.exists(optionsPath)) {
            try (BufferedReader reader = Files.newBufferedReader(optionsPath, StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int sep = line.indexOf(':');
                    if (sep < 0) continue;
                    if (line.substring(0, sep).equals("fov")) {
                        int saved = Integer.parseInt(line.substring(sep + 1).trim());
                        if (saved >= 30 && saved <= 175) {
                            accessor.hackware$setValue(saved);
                        }
                        break;
                    }
                }
            } catch (Exception ignored) {}
        }
    }
}
