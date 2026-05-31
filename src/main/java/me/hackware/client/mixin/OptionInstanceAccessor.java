package me.hackware.client.mixin;

import net.minecraft.client.OptionInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import com.mojang.serialization.Codec;

@Mixin(OptionInstance.class)
public interface OptionInstanceAccessor<T> {

    @Accessor("value")
    T hackware$getValue();

    @Accessor("value")
    void hackware$setValue(T value);

    @Accessor("values")
    OptionInstance.ValueSet<T> hackware$getValues();

    @Mutable
    @Accessor("values")
    void hackware$setValues(OptionInstance.ValueSet<T> values);

    @Mutable
    @Accessor("codec")
    void hackware$setCodec(Codec<T> codec);
}
