package me.hackware.client.systems.modules.categories.utility;

import com.mojang.authlib.GameProfile;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.player.PlayerJoinEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import me.hackware.client.systems.modules.settings.StringSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Instantly loads a pearl (closes a trapdoor) when a target player logs in.
 * Aim your crosshair at an open trapdoor with a pearl sitting on it,
 * and the module will interact with it as soon as the target joins.
 */
public class InstantPearl extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // ─── General ─────────────────────────────────────────────────

    private final StringSetting username = addSettings(new StringSetting("Username", mc.getUser() != null ? mc.getUser().getName() : "").description("Username of the player to trigger on."));

    // ─── Render ──────────────────────────────────────────────────
    private final SettingGroup render = addSettings(new SettingGroup("Render", "Renders a box on the targeted trapdoor indicating its status.").toggleable().defaultValue(true));
    private final ColorSetting pearlColor = render.addSettings(new ColorSetting("Pearl Selection Color", "Color when the trapdoor is open and a pearl is present.", 0x00c5b5));
    private final NumberSetting<Integer> fillAlpha = render.addSettings(new NumberSetting<>("Fill Opacity", "Alpha applied to side fill.", 80).min(0).max(255).step(1));
    private final NumberSetting<Integer> lineAlpha = render.addSettings(new NumberSetting<>("Line Opacity", "Alpha applied to line render.", 255).min(0).max(255).step(1));
    private final NumberSetting<Float> lineWidth = render.addSettings(new NumberSetting<>("Line Width", "Width of the outline.", 1.5f).min(0.5f).max(5.0f).step(0.5f));

    // ─── State ───────────────────────────────────────────────────

    private boolean targetOnline;

    public InstantPearl() {
        super("InstantPearl", "Instantly loads a pearl when a target logs in", Category.UTILITY);
    }

    @Override
    protected void onEnable() {
        targetOnline = false;
    }

    // ─── Tick: poll tab list for target ──────────────────────────

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        String target = getTargetName();
        if (target == null) return;
        if (mc.getConnection() == null) return;

        boolean online = isTargetOnline(target);
        if (online && !targetOnline) {
            targetOnline = true;
            info(target + " has joined!");
            attemptToLoad();
        } else if (!online) {
            targetOnline = false;
        }
    }

    // ─── Join event: react immediately ───────────────────────────

    @SubscribeEvent
    private void onPlayerJoin(PlayerJoinEvent event) {
        String target = getTargetName();
        if (target == null) return;

        String name = event.getName();
        if (name == null || !name.equalsIgnoreCase(target)) return;

        mc.execute(() -> {
            targetOnline = true;
            info(name + " has joined!");
            attemptToLoad();
        });
    }

    // ─── Render: highlight open trapdoor with pearl ──────────────

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (!render.get()) return;
        if (mc.level == null || mc.hitResult == null) return;
        if (!(mc.hitResult instanceof BlockHitResult bhr)) return;

        BlockPos pos = bhr.getBlockPos();
        BlockState state = mc.level.getBlockState(pos);
        if (!(state.getBlock() instanceof TrapDoorBlock)) return;
        if (!state.getValue(BlockStateProperties.OPEN)) return;

        boolean hasPearl = !mc.level.getEntitiesOfClass(
            ThrownEnderpearl.class, new AABB(pos), entity -> true).isEmpty();
        if (!hasPearl) return;

        int baseColor = pearlColor.get();
        int r = (baseColor >> 16) & 0xFF;
        int g = (baseColor >> 8) & 0xFF;
        int b = baseColor & 0xFF;

        AABB box = new AABB(pos);

        int fa = fillAlpha.get();
        if (fa > 0) {
            RenderUtils.drawBoxFill(box, RenderUtils.argb(r, g, b, fa));
        }

        int la = lineAlpha.get();
        if (la > 0) {
            RenderUtils.drawBoxOutline(box, RenderUtils.argb(r, g, b, la), lineWidth.get());
        }
    }

    // ─── Core logic ──────────────────────────────────────────────

    private void attemptToLoad() {
        if (mc.player == null || mc.level == null) return;
        if (!(mc.hitResult instanceof BlockHitResult bhr)) {
            info("Unable to load pearl! No trapdoor was targeted.");
            return;
        }

        BlockState state = mc.level.getBlockState(bhr.getBlockPos());
        if (!(state.getBlock() instanceof TrapDoorBlock)) {
            info("Unable to load pearl! No trapdoor was targeted.");
            return;
        }

        interact(bhr, InteractionHand.MAIN_HAND);
        info("Loaded pearl!");
    }

    private void interact(BlockHitResult blockHitResult, InteractionHand hand) {
        if (mc.player == null || mc.gameMode == null) return;

        // Temporarily release shift so the interaction opens/closes the trapdoor
        // rather than placing against it.
        boolean wasShift = mc.options.keyShift.isDown();
        mc.options.keyShift.setDown(false);

        mc.gameMode.useItemOn(mc.player, hand, blockHitResult);

        // Send a swing packet without playing the visual animation
        if (mc.getConnection() != null) {
            mc.getConnection().send(new ServerboundSwingPacket(hand));
        }

        mc.options.keyShift.setDown(wasShift);
    }

    // ─── Helpers ─────────────────────────────────────────────────

    private String getTargetName() {
        String name = username.get().trim();
        return name.isEmpty() ? null : name;
    }

    private boolean isTargetOnline(String name) {
        if (mc.getConnection() == null) return false;
        for (PlayerInfo entry : mc.getConnection().getOnlinePlayers()) {
            GameProfile profile = entry.getProfile();
            if (profile != null && profile.name() != null
                && profile.name().equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }
}
