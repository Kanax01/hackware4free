package me.hackware.client.mixin;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.player.AttackEntityEvent;
import me.hackware.api.event.impl.player.StartBreakingBlockEvent;
import me.hackware.api.util.fakeplayer.FakePlayerEntity;
import me.hackware.client.BuildConstants;
import me.hackware.dev.ManagerDebugFeed;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import me.hackware.client.systems.modules.categories.player.AirPlace;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Fires {@link StartBreakingBlockEvent} and {@link AttackEntityEvent}.
 */
@Mixin(MultiPlayerGameMode.class)
public class MultiPlayerGameModeMixin {

    @Inject(method = "startDestroyBlock", at = @At("HEAD"), cancellable = true)
    private void hackware$onStartDestroyBlock(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
        StartBreakingBlockEvent event = EventBus.get().post(new StartBreakingBlockEvent(pos, direction));
        if (event.isCancelled()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "attack", at = @At("HEAD"), cancellable = true)
    private void hackware$onAttack(Player player, Entity target, CallbackInfo ci) {
        AttackEntityEvent event = EventBus.get().post(new AttackEntityEvent(target));
        if (event.isCancelled()) {
            ci.cancel();
            return;
        }

        if (target instanceof FakePlayerEntity && !player.isSpectator()) {
            player.attack(target);
            player.resetAttackStrengthTicker();
            ci.cancel();
        }
    }

    @Inject(method = "useItemOn", at = @At("HEAD"), cancellable = true)
    private void hackware$cancelContainerInteraction(LocalPlayer player, InteractionHand hand, BlockHitResult hitResult, CallbackInfoReturnable<InteractionResult> cir) {
        AirPlace ap = AirPlace.get();
        if (ap != null && ap.shouldCancelInteraction(player, hitResult)) {
            cir.setReturnValue(InteractionResult.PASS);
        }

        if (BuildConstants.DEV_BUILD && player != null) {
            ItemStack stack = player.getItemInHand(hand);
            BlockPos pos = hitResult.getBlockPos();
            List<String> details = new ArrayList<>();
            details.add("hand: " + hand.name());
            details.add("item: " + stack.getItem().toString());
            details.add(String.format(Locale.US, "pos: %d, %d, %d", pos.getX(), pos.getY(), pos.getZ()));
            details.add("side: " + hitResult.getDirection().name());
            details.add(String.format(Locale.US, "hitVec: %.2f, %.2f, %.2f",
                    hitResult.getLocation().x, hitResult.getLocation().y, hitResult.getLocation().z));
            details.add("caller: " + hackware$inferCaller());
            ManagerDebugFeed.get().logInteraction("useItemOn", hackware$inferCaller(), details);
        }
    }

    @Inject(method = "useItem", at = @At("HEAD"))
    private void hackware$logUseItem(Player player, InteractionHand hand, CallbackInfoReturnable<?> cir) {
        if (BuildConstants.DEV_BUILD && player != null) {
            ItemStack stack = player.getItemInHand(hand);
            List<String> details = new ArrayList<>();
            details.add("hand: " + hand.name());
            details.add("item: " + stack.getItem().toString());
            details.add("caller: " + hackware$inferCaller());
            ManagerDebugFeed.get().logInteraction("useItem", hackware$inferCaller(), details);
        }
    }

    @Inject(method = "attack", at = @At("TAIL"))
    private void hackware$logAttack(Player player, Entity target, CallbackInfo ci) {
        if (BuildConstants.DEV_BUILD && player != null) {
            List<String> details = new ArrayList<>();
            details.add("target: " + target.getType().toShortString());
            details.add(String.format(Locale.US, "targetId: %d", target.getId()));
            details.add(String.format(Locale.US, "dist: %.2f", player.distanceTo(target)));
            details.add("caller: " + hackware$inferCaller());
            ManagerDebugFeed.get().logInteraction("attack", hackware$inferCaller(), details);
        }
    }

    private static String hackware$inferCaller() {
        return StackWalker.getInstance().walk(frames -> frames
                .map(StackWalker.StackFrame::getClassName)
                .filter(name -> name.startsWith("me.hackware.client.systems.modules.")
                        || name.startsWith("me.hackware.api.manager."))
                .findFirst()
                .map(name -> {
                    int last = name.lastIndexOf('.');
                    return last >= 0 ? name.substring(last + 1) : name;
                })
                .orElse("vanilla"));
    }

    @Inject(method = "handleInventoryMouseClick", at = @At("HEAD"), cancellable = true)
    private void hackware$onHandleInventoryMouseClick(int containerId, int slotId, int button, ClickType clickType, Player player, CallbackInfo ci) {
        if (PacketLimits.limitClickSlot(player, containerId)) {
            ci.cancel();
        }
    }
}
