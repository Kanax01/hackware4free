package me.hackware.client.systems.modules.categories.render;

import java.util.ArrayList;
import java.util.List;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public class PhaseESP extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private static PhaseESP INSTANCE;
    public static PhaseESP get() { return INSTANCE; }

    // Settings
    private final SettingGroup safeBedrock = addSettings(new SettingGroup("Safe Bedrock", "Bedrock with a safe block below it").toggleable());
    private final ColorSetting safeBedrockColor = safeBedrock.addSettings(new ColorSetting("Color", "Color of safe bedrock", 0x9600FF));
    private final NumberSetting<Integer> safeBedrockAlpha = safeBedrock.addSettings(new NumberSetting<>("Opacity", "Opacity of safe bedrock", 50).min(0).max(255));

    private final SettingGroup unsafeBedrock = addSettings(new SettingGroup("Unsafe Bedrock", "Bedrock without a safe block below it").toggleable());
    private final ColorSetting unsafeBedrockColor = unsafeBedrock.addSettings(new ColorSetting("Color", "Color of unsafe bedrock", 0xFF0000));
    private final NumberSetting<Integer> unsafeBedrockAlpha = unsafeBedrock.addSettings(new NumberSetting<>("Opacity", "Opacity of unsafe bedrock", 70).min(0).max(255));

    private final SettingGroup safeOpenHeadBedrock = addSettings(new SettingGroup("Safe Open Head Bedrock", "Safe bedrock with an open head").toggleable());
    private final ColorSetting safeOpenHeadBedrockColor = safeOpenHeadBedrock.addSettings(new ColorSetting("Color", "Color of safe open head bedrock", 0x87A014));
    private final NumberSetting<Integer> safeOpenHeadAlpha = safeOpenHeadBedrock.addSettings(new NumberSetting<>("Opacity", "Opacity of safe open head bedrock", 50).min(0).max(255));

    private final SettingGroup safeObsidian = addSettings(new SettingGroup("Safe Obsidian", "Obsidian with a safe block below it").toggleable());
    private final ColorSetting safeObsidianColor = safeObsidian.addSettings(new ColorSetting("Color", "Color of safe obsidian", 0x8C00FF));
    private final NumberSetting<Integer> safeObsidianAlpha = safeObsidian.addSettings(new NumberSetting<>("Opacity", "Opacity of safe obsidian", 10).min(0).max(255));

    private final SettingGroup unsafeObsidian = addSettings(new SettingGroup("Unsafe Obsidian", "Obsidian without a safe block below it").toggleable());
    private final ColorSetting unsafeObsidianColor = unsafeObsidian.addSettings(new ColorSetting("Color", "Color of unsafe obsidian", 0xFF0000));
    private final NumberSetting<Integer> unsafeObsidianAlpha = unsafeObsidian.addSettings(new NumberSetting<>("Opacity", "Opacity of unsafe obsidian", 30).min(0).max(255));

    private final SettingGroup openHead = addSettings(new SettingGroup("Open Head", "A block where the head is open").toggleable());
    private final ColorSetting openHeadColor = openHead.addSettings(new ColorSetting("Color", "Color of open head blocks", 0xFF00F0));
    private final NumberSetting<Integer> openHeadAlpha = openHead.addSettings(new NumberSetting<>("Opacity", "Opacity of open head blocks", 30).min(0).max(255));

    private final ColorSetting lineColor = addSettings(new ColorSetting("Line Color", "The outline color", 0xFFFFFF));
    private final NumberSetting<Integer> lineAlpha = addSettings(new NumberSetting<>("Line Alpha", "Opacity of the outline", 40).min(0).max(255));
    private final NumberSetting<Float> lineWidth = addSettings(new NumberSetting<>("Line Width", "Width of the outline", 1.0f).min(0.5f).max(5.0f).step(0.5f));

    private final List<PhaseBlock> phaseBlocks = new ArrayList<>();

    public PhaseESP() {
        super("PhaseESP", "Shows you where it's safe to phase.", Category.RENDER);
        INSTANCE = this;
    }

    @SubscribeEvent
    private void onPreTick(PreTickEvent event) {
        phaseBlocks.clear();
        if (mc.player == null || mc.level == null) return;

        BlockPos playerPos = mc.player.blockPosition();
        AABB boundingBox = mc.player.getBoundingBox().inflate(0.999, 0.0, 0.999);
        double feetY = mc.player.getY();
        AABB feetBox = new AABB(boundingBox.minX, feetY, boundingBox.minZ, boundingBox.maxX, feetY + 0.1, boundingBox.maxZ);

        boolean acrossMultipleBlocks = (int) Math.floor(feetBox.maxX) - (int) Math.floor(feetBox.minX) >= 1
                || (int) Math.floor(feetBox.maxZ) - (int) Math.floor(feetBox.minZ) >= 1;

        for (int x = (int) Math.floor(feetBox.minX); x <= (int) Math.floor(feetBox.maxX); x++) {
            for (int z = (int) Math.floor(feetBox.minZ); z <= (int) Math.floor(feetBox.maxZ); z++) {
                BlockPos blockPos = new BlockPos(x, playerPos.getY(), z);

                if (!acrossMultipleBlocks && playerPos.getX() == x && playerPos.getZ() == z) {
                    continue;
                }

                Vec3 start = mc.player.position().add(0, 0.05, 0);
                Vec3 end = Vec3.atBottomCenterOf(blockPos).add(0, 0.05, 0);

                BlockHitResult result = mc.level.clip(new ClipContext(start, end,
                        ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));

                if (result == null || result.getType() == HitResult.Type.BLOCK) {
                    checkBlock(blockPos);
                }
            }
        }
    }

    private void checkBlock(BlockPos pos) {
        BlockState block = mc.level.getBlockState(pos);
        BlockState downBlock = mc.level.getBlockState(pos.below());
        BlockState upBlock = mc.level.getBlockState(pos.above());

        if (downBlock == null || block == null) return;

        boolean obsidian = block.is(Blocks.OBSIDIAN) || block.is(Blocks.CRYING_OBSIDIAN);
        boolean bedrock = block.is(Blocks.BEDROCK);

        boolean bedrockDown = downBlock.is(Blocks.BEDROCK);

        boolean airUp = upBlock.isAir();
        boolean obsidianUp = upBlock.is(Blocks.OBSIDIAN) || upBlock.is(Blocks.CRYING_OBSIDIAN);
        boolean obsidianDown = downBlock.is(Blocks.OBSIDIAN) || downBlock.is(Blocks.CRYING_OBSIDIAN);
        boolean bedrockUp = upBlock.is(Blocks.BEDROCK);

        if (bedrock) {
            if (bedrockDown) {
                if (bedrockUp) {
                    phaseBlocks.add(new PhaseBlock(pos, Type.SAFE_BEDROCK));
                } else {
                    phaseBlocks.add(new PhaseBlock(pos, Type.SAFE_BEDROCK_OPEN_HEAD));
                }
            } else {
                phaseBlocks.add(new PhaseBlock(pos, Type.UNSAFE_BEDROCK));
            }
        } else if (obsidian) {
            if (obsidianDown || bedrockDown) {
                if (airUp) {
                    phaseBlocks.add(new PhaseBlock(pos, Type.OPEN_HEAD));
                } else {
                    phaseBlocks.add(new PhaseBlock(pos, Type.SAFE_OBSIDIAN));
                }
            } else {
                phaseBlocks.add(new PhaseBlock(pos, Type.UNSAFE_OBSIDIAN));
            }
        } else if (obsidianUp) {
            phaseBlocks.add(new PhaseBlock(pos, Type.UNSAFE_OBSIDIAN));
        } else if (airUp) {
            if (obsidianDown || bedrockDown) {
                phaseBlocks.add(new PhaseBlock(pos, Type.OPEN_HEAD));
            }
        }
    }

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        int lc = RenderUtils.withAlpha(lineColor.get(), lineAlpha.get());
        float lw = lineWidth.get();

        for (PhaseBlock pb : phaseBlocks) {
            SettingGroup group = switch (pb.type) {
                case SAFE_BEDROCK -> safeBedrock;
                case UNSAFE_BEDROCK -> unsafeBedrock;
                case SAFE_BEDROCK_OPEN_HEAD -> safeOpenHeadBedrock;
                case SAFE_OBSIDIAN -> safeObsidian;
                case UNSAFE_OBSIDIAN -> unsafeObsidian;
                case OPEN_HEAD -> openHead;
            };
            if (!group.get()) continue;

            int fillColor = switch (pb.type) {
                case SAFE_BEDROCK -> RenderUtils.withAlpha(safeBedrockColor.get(), safeBedrockAlpha.get());
                case UNSAFE_BEDROCK -> RenderUtils.withAlpha(unsafeBedrockColor.get(), unsafeBedrockAlpha.get());
                case SAFE_BEDROCK_OPEN_HEAD -> RenderUtils.withAlpha(safeOpenHeadBedrockColor.get(), safeOpenHeadAlpha.get());
                case SAFE_OBSIDIAN -> RenderUtils.withAlpha(safeObsidianColor.get(), safeObsidianAlpha.get());
                case UNSAFE_OBSIDIAN -> RenderUtils.withAlpha(unsafeObsidianColor.get(), unsafeObsidianAlpha.get());
                case OPEN_HEAD -> RenderUtils.withAlpha(openHeadColor.get(), openHeadAlpha.get());
            };

            int x1 = pb.pos.getX();
            int y1 = pb.pos.getY();
            int z1 = pb.pos.getZ();
            int x2 = x1 + 1;
            int z2 = z1 + 1;

            // Horizontal top face fill
            if ((fillColor >>> 24) > 0) {
                RenderUtils.emitFillQuad(x1, y1, z1, x2, y1, z1, x2, y1, z2, x1, y1, z2, fillColor);
            }

            // Horizontal top face outline
            if ((lc >>> 24) > 0) {
                RenderUtils.emitLine(x1, y1, z1, x2, y1, z1, lc, lw);
                RenderUtils.emitLine(x2, y1, z1, x2, y1, z2, lc, lw);
                RenderUtils.emitLine(x2, y1, z2, x1, y1, z2, lc, lw);
                RenderUtils.emitLine(x1, y1, z2, x1, y1, z1, lc, lw);
            }
        }
    }

    private enum Type {
        SAFE_BEDROCK, SAFE_OBSIDIAN, UNSAFE_BEDROCK, UNSAFE_OBSIDIAN, SAFE_BEDROCK_OPEN_HEAD, OPEN_HEAD
    }

    private static class PhaseBlock {
        final BlockPos pos;
        final Type type;

        PhaseBlock(BlockPos pos, Type type) {
            this.pos = pos.immutable();
            this.type = type;
        }
    }
}
