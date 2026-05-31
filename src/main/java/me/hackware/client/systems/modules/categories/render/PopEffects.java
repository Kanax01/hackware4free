package me.hackware.client.systems.modules.categories.render;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.local.PlaySoundEvent;
import me.hackware.api.event.impl.player.PlayerTotemPopEvent;
import me.hackware.api.util.NotificationSound;
import me.hackware.api.util.fakeplayer.FakePlayerEntity;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/**
 * Customizes totem-of-undying pop particles: color (yellow / green branches),
 * size, amount, and an optional replacement with the {@code sped.png} texture.
 * Also handles totem pop notifications (message + sound).
 */
public class PopEffects extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private static PopEffects INSTANCE;

    public static PopEffects get() {
        return INSTANCE;
    }

    // ═══════════════════════════════════════════════════════════
    //  Enums
    // ═══════════════════════════════════════════════════════════

    public enum ParticleMode {
        DEFAULT,
        SPED,
        TRANS
    }

    public enum Message {
        CHAT(true, false),
        HOTBAR(false, true),
        BOTH(true, true);

        private final boolean chat;
        private final boolean hotbar;

        Message(boolean chat, boolean hotbar) {
            this.chat = chat;
            this.hotbar = hotbar;
        }

        public boolean sendsChat() { return chat; }
        public boolean sendsHotbar() { return hotbar; }
    }

    // ═══════════════════════════════════════════════════════════
    //  Root-level settings
    // ═══════════════════════════════════════════════════════════

    private final EnumSetting<NotificationSound> sound = addSettings(new EnumSetting<NotificationSound>("Sound", "Sound to play when someone pops a totem.").defaultValue(NotificationSound.TOTEM));

    // ═══════════════════════════════════════════════════════════
    //  Notification
    // ═══════════════════════════════════════════════════════════

    private final SettingGroup notification = addSettings(new SettingGroup("Notification", "Totem pop notification settings.").toggleable().defaultValue(true));

    private final EnumSetting<Message> message = notification.addSettings(new EnumSetting<Message>("Message", "Where to display totem pop notifications.").defaultValue(Message.BOTH));

    private final BooleanSetting includeSelf = notification.addSettings(
        new BooleanSetting("Include Self", "Send notifications for your own pops.", true));

    private final BooleanSetting includeFriends = notification.addSettings(
        new BooleanSetting("Include Friends", "Send notifications when friends pop.", true));

    private final BooleanSetting includeOthers = notification.addSettings(
        new BooleanSetting("Include Others", "Send notifications for everyone else.", true));

    // ═══════════════════════════════════════════════════════════
    //  Particles
    // ═══════════════════════════════════════════════════════════

    private final SettingGroup particles = addSettings(new SettingGroup("Particles", "Customize pop particle effects.").toggleable().defaultValue(true));
    private final ColorSetting primaryColor = particles.addSettings(new ColorSetting("Primary", "Color for the primary totem particle", 0xE8FF55));
    private final ColorSetting accentColor = particles.addSettings(new ColorSetting("Accent", "Color for the accent totem particle", 0x55FF55));
    private final EnumSetting<ParticleMode> particle = particles.addSettings(new EnumSetting<>("Particle", "Which particle to use for totem effects", ParticleMode.DEFAULT));
    private final NumberSetting<Float> scale = particles.addSettings(new NumberSetting<Float>("Scale", "Totem particle size multiplier", 1.0f).min(0.1f).max(5.0f).step(0.1f));
    private final NumberSetting<Integer> amount = particles.addSettings(new NumberSetting<Integer>("Count", "How many totem particles to spawn", 128).min(0).max(512).step(1));

    // ═══════════════════════════════════════════════════════════
    //  Constructor
    // ═══════════════════════════════════════════════════════════

    public PopEffects() {
        super("PopEffects", "Customize totem pop effects", Category.RENDER);
        INSTANCE = this;
    }

    // ═══════════════════════════════════════════════════════════
    //  Totem Pop Notifications
    // ═══════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTotemPop(PlayerTotemPopEvent event) {
        if (!isEnabled()) return;
        Player player = event.getPlayer();
        if (!shouldNotifyPlayer(player)) return;

        if (notification.get()) {
            Message dest = message.get();
            int pops = event.getPopCount();
            String pluralizedTotem = pops == 1 ? " totem." : " totems.";
            boolean selfPop = player == mc.player;

            MutableComponent msg = Component.empty()
                .append(Component.literal("[").withStyle(ChatFormatting.DARK_GRAY))
                .append(Component.literal("⚠").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal("] ").withStyle(ChatFormatting.DARK_GRAY));

            if (selfPop) {
                msg.append(Component.literal("You").withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(" popped ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(String.valueOf(pops)).withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal(pluralizedTotem).withStyle(ChatFormatting.GRAY));
            } else {
                msg.append(formatRelationName(player))
                    .append(Component.literal(" popped ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(String.valueOf(pops)).withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal(pluralizedTotem).withStyle(ChatFormatting.GRAY));
            }

            dispatchNotification(dest, msg);
        }

        // Totem preset == vanilla sound — already played by the game, don't double-play.
        if (sound.get() != NotificationSound.TOTEM) {
            playNotificationSound(sound.get());
        }
    }

    @SubscribeEvent
    private void onPlaySound(PlaySoundEvent event) {
        if (!isEnabled()) return;
        if (event.getSound() == null) return;
        // Totem preset == vanilla sound — let it play untouched.
        if (sound.get() == NotificationSound.TOTEM) return;

        if (event.getSound().location().equals(SoundEvents.TOTEM_USE.location())) {
            event.cancel();
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Particle API
    // ═══════════════════════════════════════════════════════════

    /** Whether totem particle customization should replace vanilla particles. */
    public boolean shouldCustomize(ParticleType<?> type) {
        return isEnabled() && particles.get() && type == ParticleTypes.TOTEM_OF_UNDYING;
    }

    /** Totem particle color as RGB, preserving vanilla's yellow/green color branches. */
    public int getRgb(boolean yellowVariant) {
        ColorSetting color = yellowVariant ? primaryColor : accentColor;
        return (color.getRed() << 16)
                | (color.getGreen() << 8)
                | color.getBlue();
    }

    /** Per-mode base scale multiplier (DEFAULT=1x, SPED/TRANS=2x, etc.). */
    private static float modeMultiplier(ParticleMode mode) {
        return switch (mode) {
            case SPED -> 4.0f;
            case TRANS -> 4.0f;
            default -> 1.0f;
        };
    }

    /** Totem particle size multiplier, incorporating the per-mode base scale. */
    public float getScale(ParticleMode mode) {
        return Math.max(0.1f, scale.get() * modeMultiplier(mode));
    }

    /** Get the selected particle mode. */
    public ParticleMode getParticle() {
        return particle.get();
    }

    /** Whether the selected mode uses a custom hackware particle. */
    public boolean isCustomParticle() {
        return isEnabled() && particles.get() && particle.get() != ParticleMode.DEFAULT;
    }

    /** Emit a custom one-shot totem burst using the configured settings. */
    public void emitTotemParticles(Entity entity, ParticleOptions options) {
        if (mc.level == null || entity == null || !shouldCustomize(options.getType())) return;

        int amt = Math.max(0, amount.get());
        if (amt <= 0) return;

        RandomSource random = entity.getRandom();
        float width = Math.max(0.1f, entity.getBbWidth());
        float height = Math.max(0.1f, entity.getBbHeight());
        int spawned = 0;
        int attempts = 0;
        int maxAttempts = Math.max(amt * 8, 32);

        while (spawned < amt && attempts++ < maxAttempts) {
            double dx = random.nextFloat() * 2.0 - 1.0;
            double dy = random.nextFloat() * 2.0 - 1.0;
            double dz = random.nextFloat() * 2.0 - 1.0;
            if (dx * dx + dy * dy + dz * dz > 1.0) continue;

            double x = entity.getX() + dx * width * 0.25;
            double y = entity.getY() + height * (0.5 + dy * 0.25);
            double z = entity.getZ() + dz * width * 0.25;
            mc.level.addParticle(options, x, y, z, dx, dy + 0.2, dz);
            spawned++;
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Helpers — Notification
    // ═══════════════════════════════════════════════════════════

    private boolean shouldNotifyPlayer(Player player) {
        if (player == null) return false;
        if (player == mc.player) return includeSelf.get();
        if (RelationsConfig.get().isFriend(player)) return includeFriends.get();
        return includeOthers.get();
    }

    private void dispatchNotification(Message destination, MutableComponent msg) {
        if (destination.sendsChat() && mc.player != null) {
            mc.player.displayClientMessage(msg, false);
        }
        if (destination.sendsHotbar() && mc.gui != null) {
            mc.gui.setOverlayMessage(msg, false);
        }
    }

    private void playNotificationSound(NotificationSound preset) {
        if (mc.player == null) return;
        preset.play(mc.player);
    }

    private MutableComponent formatRelationName(Player player) {
        MutableComponent baseText = player != null ? player.getDisplayName().copy() : Component.literal("Unknown");
        int color = player != null ? resolvePlayerColor(player) : 0xFFFFFF;
        boolean italic = player instanceof FakePlayerEntity;
        return baseText.withStyle(style -> style.withColor(TextColor.fromRgb(color & 0xFFFFFF)).withItalic(italic ? true : null));
    }

    private int resolvePlayerColor(Player player) {
        if (player == mc.player) return 0xFFFFFF;

        RelationsConfig rc = RelationsConfig.get();
        ConfigManager cfg = ConfigManager.get();

        if (rc.isFriend(player)) return cfg.getFriendColor() & 0xFFFFFF;
        if (rc.isEnemy(player)) return cfg.getEnemyColor() & 0xFFFFFF;
        return 0xFFFFFF;
    }
}
