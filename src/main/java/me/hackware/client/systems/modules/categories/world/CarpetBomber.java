package me.hackware.client.systems.modules.categories.world;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.BlockPlacementManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Air-places TNT beneath you and ignites it immediately.
 */
public class CarpetBomber extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // ── Settings ──────────────────────────────────────────────

    public final NumberSetting<Integer> delayMs = addSettings(
        new NumberSetting<>("Delay", "Delay between TNT placements (ms).", 150)
            .min(0).max(1000).step(50));

    public final BooleanSetting autoSwitch = addSettings(
        new BooleanSetting("AutoSwitch", "Automatically switch to TNT and flint & steel.", true));

    public final BooleanSetting rotate = addSettings(
        new BooleanSetting("Rotate", "Rotate to the TNT position for placement / ignite.", false));

    // ── State ─────────────────────────────────────────────────

    private long lastPlace = 0;

    public CarpetBomber() {
        super("CarpetBomber", "Air-places TNT beneath you and ignites it immediately.", Category.WORLD);
    }

    @Override
    protected void onEnable() {
        lastPlace = 0;
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null) return;

        long now = System.currentTimeMillis();
        if (now - lastPlace < delayMs.get()) return;

        BlockPos targetPos = mc.player.blockPosition().below();

        // ── Place TNT ─────────────────────────────────────────
        FindItemResult tnt = InventoryUtil.findInHotbar(Items.TNT);
        if (!tnt.found()) return;
        if (!tnt.isHotbar() && !autoSwitch.get()) return;

        BlockPlacementManager bpm = BlockPlacementManager.get();
        if (!bpm.beginPlacement(List.of(targetPos), Items.TNT)) return;
        boolean placed = bpm.placeBlock(Items.TNT, targetPos);
        bpm.endPlacement();
        if (!placed) return;

        // ── Ignite with flint & steel ─────────────────────────
        FindItemResult flint = InventoryUtil.findInHotbar(Items.FLINT_AND_STEEL);
        if (!flint.found()) { lastPlace = now; return; }
        if (!flint.isHotbar() && !autoSwitch.get()) { lastPlace = now; return; }

        SwapManager swap = SwapManager.get();
        if (swap.beginSwap(Items.FLINT_AND_STEEL, true)) {
            try {
                Vec3 hit = Vec3.atCenterOf(targetPos);
                BlockHitResult bhr = new BlockHitResult(hit, Direction.UP, targetPos, false);
                mc.gameMode.startPrediction(mc.level, id ->
                    new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, bhr, id));
            } finally {
                swap.endSwap(true);
            }
        }

        lastPlace = now;
    }
}
