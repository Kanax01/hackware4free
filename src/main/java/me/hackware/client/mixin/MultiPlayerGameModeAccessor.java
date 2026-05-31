package me.hackware.client.mixin;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Accessor for {@link MultiPlayerGameMode#carriedIndex} so that
 * {@link me.hackware.api.manager.SwapManager} can keep it in-sync when
 * changing the selected slot, preventing {@code ensureHasSentCarriedItem()}
 * from sending duplicate / rogue {@code ServerboundSetCarriedItemPacket}s.
 */
@Mixin(MultiPlayerGameMode.class)
public interface MultiPlayerGameModeAccessor {

    @Accessor("carriedIndex")
    int hackware$getCarriedIndex();

    @Accessor("carriedIndex")
    void hackware$setCarriedIndex(int index);
}
